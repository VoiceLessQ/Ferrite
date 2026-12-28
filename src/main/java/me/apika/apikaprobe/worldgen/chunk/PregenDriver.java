package me.apika.apikaprobe.worldgen.chunk;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Semaphore;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Driver loop for radius pre-generation.
 *
 * <p>Walks a {@link ConcentricChunkIterator} in expanding rings around
 * (centerX, centerZ) and feeds each chunk to {@link ChunkForcer#submitAsync}
 * with a {@link Semaphore}-bounded inflight cap. Per-chunk submissions are
 * bounced onto the server thread to satisfy ChunkForcer's contract; the
 * iterator loop itself runs on a dedicated daemon thread so the server
 * thread stays free to tick and to service chunk-system housekeeping.
 *
 * <p>Only one driver may be active at a time; concurrent {@code run}
 * calls return a failed future. Cancel via {@link #cancelActive()}; the
 * driver finishes draining in-flight chunks then fires
 * {@link PregenProgressListener#onCancelled}.
 *
 * <p>An optional {@link PregenCheckpointer} is invoked every
 * {@value #CHECKPOINT_INTERVAL} submissions and once at the end (with
 * {@code completedNormally} reflecting cancel vs full completion). The
 * lifecycle uses this to persist a resume snapshot.
 */
public final class PregenDriver {
	// Runtime-tunable via /ferrite pregen inflight <n>, boot-settable via
	// -Dferrite.pregen.inflight=<n>. Measured 2026-07-12 on 26.1.2, four
	// 3721-chunk virgin runs: cap 50 = 90-96 chunks/s, cap 200 = 114-118/s,
	// cap 400 = no further gain. TPS 20 held at all.
	public static volatile int maxInflight =
			Integer.getInteger("ferrite.pregen.inflight", 200);
	public static final int CHECKPOINT_INTERVAL = 100;
	// Vanilla unloads nothing while generation stays saturated, so past this many chunks held in memory
	// (loaded, unloading or queued for the disk) the run pauses until they are saved. Default: half the heap at about 250 KB a chunk.
	public static volatile int loadedBudget = Integer.getInteger("ferrite.pregen.loaded",
			(int) Math.max(2000L, Math.min(50000L, Runtime.getRuntime().maxMemory() / 2 / 250_000L)));
	private static final long LOADED_STALL_NANOS = 5_000_000_000L;
	private static final long UNSAVED_STALL_NANOS = 60_000_000_000L;
	private static final long DISK_HINT_NANOS = 30_000_000_000L;
	private static final long STOP_WAIT_MILLIS = 3_000L;
	// Manual override for the next /ferrite pregen run; null picks by radius.
	public static volatile ChunkOrder order = null;

	private static final AtomicReference<PregenDriver> ACTIVE = new AtomicReference<>();

	private final ServerLevel world;
	private final int centerX;
	private final int centerZ;
	private final int radius;
	private final PregenProgressListener progress;
	private final PregenCheckpointer checkpointer;
	private final ConcentricChunkIterator iterator;
	private final int total;
	// Snapshot at construction so the end-of-run drain acquires exactly
	// what this run's semaphore was built with, even if the tunable moves.
	private final int inflightCap = maxInflight;
	private final Semaphore inflight = new Semaphore(inflightCap);
	private final SlidingWindowRate rate = new SlidingWindowRate();
	private final AtomicInteger done = new AtomicInteger();
	private final AtomicInteger skipped = new AtomicInteger();
	private final AtomicInteger failed = new AtomicInteger();
	private final CompletableFuture<Void> completion = new CompletableFuture<>();
	private volatile boolean cancelled = false;
	private volatile boolean stopping = false;
	private volatile Thread thread;
	private volatile int drains;
	private volatile long drainNanos;

	private PregenDriver(ServerLevel world, int centerX, int centerZ, int radius,
			ConcentricChunkIterator iterator, PregenProgressListener progress,
			PregenCheckpointer checkpointer) {
		this.world = world;
		this.centerX = centerX;
		this.centerZ = centerZ;
		this.radius = radius;
		this.iterator = iterator;
		this.progress = progress;
		this.checkpointer = checkpointer;
		this.total = iterator.totalChunks();
		// Resume case: 'done' starts at the iterator's already-emitted
		// count so progress / ETA reflect overall world progress, not
		// just this resume session.
		this.done.set(iterator.snapshot().emitted());
	}

	public static CompletableFuture<Void> run(ServerLevel world, int centerX, int centerZ,
			int radius, PregenProgressListener progress) {
		return run(world, centerX, centerZ, radius, progress, null);
	}

	public static CompletableFuture<Void> runOrdered(ServerLevel world, int centerX, int centerZ,
			int radius, ChunkOrder order, PregenProgressListener progress) {
		ConcentricChunkIterator iter = new ConcentricChunkIterator(centerX, centerZ, radius, order);
		return start(new PregenDriver(world, centerX, centerZ, radius, iter, progress, null));
	}

	public static CompletableFuture<Void> run(ServerLevel world, int centerX, int centerZ,
			int radius, PregenProgressListener progress, PregenCheckpointer checkpointer) {
		ConcentricChunkIterator iter = new ConcentricChunkIterator(centerX, centerZ, radius, ChunkOrder.forRadius(radius));
		return start(new PregenDriver(world, centerX, centerZ, radius, iter, progress, checkpointer));
	}

	public static CompletableFuture<Void> runFromSnapshot(ServerLevel world,
			PregenSnapshot snap, PregenProgressListener progress,
			PregenCheckpointer checkpointer) {
		ConcentricChunkIterator iter = new ConcentricChunkIterator(
				snap.centerX(), snap.centerZ(), snap.radius(), snap.iteratorState());
		return start(new PregenDriver(world, snap.centerX(), snap.centerZ(),
				snap.radius(), iter, progress, checkpointer));
	}

	private static CompletableFuture<Void> start(PregenDriver driver) {
		if (!ACTIVE.compareAndSet(null, driver)) {
			return CompletableFuture.failedFuture(
					new IllegalStateException("pre-gen already in progress"));
		}
		Thread t = new Thread(driver::loop, "ferrite-pregen-driver");
		t.setDaemon(true);
		driver.thread = t;
		t.start();
		return driver.completion;
	}

	// Server stop: ends the run and gives it a moment to write its resume point before the world is saved.
	public static void stopForShutdown() {
		PregenDriver d = ACTIVE.get();
		if (d == null) return;
		d.stopping = true;
		d.cancelled = true;
		try {
			d.thread.join(STOP_WAIT_MILLIS);
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
		}
	}

	// The running flag drops before SERVER_STOPPING fires, and requests already fail in between.
	private boolean serverStopping() {
		if (!stopping && !world.getServer().isRunning()) {
			cancelled = true;
			stopping = true;
		}
		return stopping;
	}

	// False when the server stops: requests still open may never complete then, and resume redoes them.
	private boolean awaitSlots(int n) {
		boolean interrupted = false;
		try {
			while (!serverStopping()) {
				try {
					if (inflight.tryAcquire(n, 100L, java.util.concurrent.TimeUnit.MILLISECONDS)) return true;
				} catch (InterruptedException e) {
					interrupted = true;
				}
			}
			return false;
		} finally {
			if (interrupted) Thread.currentThread().interrupt();
		}
	}

	public static boolean cancelActive() {
		PregenDriver d = ACTIVE.get();
		if (d == null) return false;
		d.cancelled = true;
		return true;
	}

	public static PregenDriver active() {
		return ACTIVE.get();
	}

	public int doneCount() { return done.get(); }
	public int skippedCount() { return skipped.get(); }
	public int totalCount() { return total; }
	public double chunksPerSecond() { return rate.chunksPerSecond(); }
	public boolean isCancelled() { return cancelled; }
	public int drainCount() { return drains; }
	public double drainSeconds() { return drainNanos / 1e9; }

	// Chunks of this world that have left the loaded set but still sit in memory until the disk has them.
	public static int unsavedChunks(ServerLevel world) {
		net.minecraft.server.level.ChunkMap map = world.getChunkSource().chunkMap;
		// Racy size reads from another thread; the count only steers the pause.
		var writes = ((me.apika.apikaprobe.mixin.IOWorkerPendingWritesAccessor) ((me.apika.apikaprobe.mixin.SimpleRegionStorageAccessor) map).ferrite$worker())
				.ferrite$pendingWrites();
		// Null when another mod replaces the storage worker's queue.
		return ((me.apika.apikaprobe.mixin.ChunkMapPendingUnloadsAccessor) map).ferrite$pendingUnloads().size()
				+ (writes == null ? 0 : writes.size());
	}

	public static int heldChunks(ServerLevel world) {
		return world.getChunkSource().chunkMap.size() + unsavedChunks(world);
	}

	// Lets in-flight chunks finish, waits for the disk queue, and for loaded chunks while they keep dropping.
	// Returns the loaded level to count from next.
	private int drain(int settled) {
		long start = System.nanoTime();
		if (!awaitSlots(inflightCap)) return settled;
		try {
			int quarter = loadedBudget / 4;
			int bestLoaded = Integer.MAX_VALUE;
			int bestUnsaved = Integer.MAX_VALUE;
			long loadedProgress = start;
			long unsavedProgress = start;
			boolean hinted = false;
			while (!cancelled) {
				int loaded = world.getChunkSource().chunkMap.size();
				int unsaved = unsavedChunks(world);
				long now = System.nanoTime();
				if (loaded < bestLoaded) {
					bestLoaded = loaded;
					loadedProgress = now;
				}
				if (unsaved < bestUnsaved) {
					bestUnsaved = unsaved;
					unsavedProgress = now;
				}
				// Loaded chunks that stop dropping belong to players or other tickets.
				boolean loadedDone = loaded <= settled + quarter || now - loadedProgress > LOADED_STALL_NANOS;
				if (loadedDone && unsaved <= quarter) {
					return Math.max(settled, loaded - quarter);
				}
				if (loadedDone && now - unsavedProgress > UNSAVED_STALL_NANOS) {
					me.apika.apikaprobe.bridge.Ferrite.LOGGER.warn("[pregen] {} chunks wait for the disk and none was saved for {} s, continuing",
							unsaved, UNSAVED_STALL_NANOS / 1_000_000_000L);
					return Math.max(settled, loaded - quarter);
				}
				if (loadedDone && !hinted && now - start > DISK_HINT_NANOS) {
					hinted = true;
					me.apika.apikaprobe.bridge.Ferrite.LOGGER.info("[pregen] waiting for the disk, {} chunks queued{}", unsaved,
							world.getServer().forceSynchronousWrites() ? " (sync-chunk-writes=true: every chunk write waits for the disk)" : "");
				}
				try {
					Thread.sleep(50L);
				} catch (InterruptedException e) {
					Thread.currentThread().interrupt();
					break;
				}
			}
			return settled;
		} finally {
			inflight.release(inflightCap);
			drains++;
			drainNanos += System.nanoTime() - start;
		}
	}

	private void loop() {
		try {
			// Replaces the resume point of the last session, whose saved mark no longer holds.
			if (checkpointer != null) checkpointer.onCheckpoint(iterator.snapshot());
			int sinceLastCheckpoint = 0;
			int sinceLoadCheck = 0;
			int settled = world.getChunkSource().chunkMap.size();
			long retriesBefore = ChunkForcer.pregenRetryCount();
			while (iterator.hasNext() && !cancelled) {
				final ChunkPos pos = iterator.next();
				if (!awaitSlots(1)) break;
				if (cancelled) {
					inflight.release();
					break;
				}
				CompletableFuture
						.supplyAsync(() -> ChunkForcer.submitIfMissingAsync(world, pos.x(), pos.z()),
								world.getServer())
						.thenCompose(f -> f)
						.whenComplete((generated, err) -> {
							if (serverStopping()) {
								inflight.release();
								return;
							}
							if (err != null) {
								if (failed.incrementAndGet() <= 8) {
									me.apika.apikaprobe.bridge.Ferrite.LOGGER.warn(
											"[pregen] chunk ({}, {}) failed: {}",
											pos.x(), pos.z(), err.toString());
								}
							} else if (Boolean.FALSE.equals(generated)) {
								skipped.incrementAndGet();
							}
							inflight.release();
							int n = done.incrementAndGet();
							rate.record(n);
							progress.onProgress(n, total, rate.chunksPerSecond());
						});
				if (++sinceLoadCheck >= 64) {
					sinceLoadCheck = 0;
					if (heldChunks(world) - settled > loadedBudget) settled = drain(settled);
				}
				if (++sinceLastCheckpoint >= CHECKPOINT_INTERVAL) {
					sinceLastCheckpoint = 0;
					if (checkpointer != null) {
						checkpointer.onCheckpoint(iterator.snapshot());
					}
				}
			}
			awaitSlots(inflightCap);
			long retries = ChunkForcer.pregenRetryCount() - retriesBefore;
			if (failed.get() > 0) {
				me.apika.apikaprobe.bridge.Ferrite.LOGGER.warn(
						"[ferrite-pregen] {} chunks not finished after {} retries; run the same area again to fill them", failed.get(), retries);
			} else if (retries > 0) {
				me.apika.apikaprobe.bridge.Ferrite.LOGGER.info("[ferrite-pregen] {} dropped chunk requests retried, none left unfinished", retries);
			}
			if (cancelled) {
				if (checkpointer != null) {
					checkpointer.onCheckpoint(iterator.snapshot());
					checkpointer.onFinalize(false);
				}
				progress.onCancelled(done.get(), total);
			} else {
				if (checkpointer != null) {
					checkpointer.onFinalize(true);
				}
				progress.onComplete(total);
			}
			completion.complete(null);
		} catch (Throwable t) {
			me.apika.apikaprobe.bridge.Ferrite.LOGGER.error("[ferrite-pregen] stopped by an error at {}/{} chunks", done.get(), total, t);
			completion.completeExceptionally(t);
			progress.onCancelled(done.get(), total);
		} finally {
			ACTIVE.compareAndSet(this, null);
		}
	}
}
