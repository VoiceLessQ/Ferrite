package me.apika.apikaprobe.worldgen.chunk;

import me.apika.apikaprobe.bridge.Ferrite;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.Registry;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.nbt.visitors.CollectFields;
import net.minecraft.nbt.visitors.FieldSelector;
import net.minecraft.server.level.ChunkResult;
import net.minecraft.server.level.TicketType;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.resources.Identifier;
import net.minecraft.world.level.ChunkPos;

/**
 * Background chunk pre-generation via vanilla's public ticket API.
 *
 * <p>For each scheduled (cx,cz), submits an
 * {@code addChunkLoadingTicket} request — vanilla queues the chunk on
 * its own chunk-load executor, runs the full status pipeline (noise,
 * biome, surface, decoration, light), and writes it to .mca on next
 * auto-save. Persistence is automatic; a forced chunk survives a server
 * restart even if the player never visits.
 *
 * <p>Compounds with {@link ChunkPrewarmer}: prewarm provides ~99% biome
 * cache hits during the forced gen, so each chunk's biome step is a
 * memory read instead of fresh DF computation. On completion the
 * prediction cache for that chunk is evicted — vanilla now owns the
 * authoritative data and our prediction would just hog memory.
 *
 * <p>Toggle: {@code /ferrite chunkforce on|off}. Default OFF.
 */
public final class ChunkForcer {
	private ChunkForcer() {}

	public static volatile boolean ENABLED = false;

	/** Speed-gated auto mode. Default OFF: the 10-run interleaved bench
	 *  (2026-08-17, autobench, 90 b/s, vd 16) measured auto WORSE than
	 *  vanilla in all 5 pairs (mean deficit 8.1 vs 0.9); forced tickets
	 *  compete with vanilla's own better-prioritized urgent loads. The
	 *  earlier single-run manual win did not survive repetition. */
	public static volatile boolean AUTO = false;

	/** Set per tick by ChunkForceTrigger when auto mode has at least one
	 *  fast player; opens the submitOneShot gate without ENABLED. */
	static volatile boolean autoActive = false;

	private static TicketType ticketType;
	// Pre-gen tickets lapse as soon as the chunk is done, so a paused run unloads at once.
	private static TicketType pregenTicketType;

	/** Tracks chunks we've submitted that haven't completed yet. */
	private static final ConcurrentHashMap<Long, Boolean> inflight = new ConcurrentHashMap<>();

	private static final AtomicLong scheduled = new AtomicLong();
	private static final AtomicLong completed = new AtomicLong();
	private static final AtomicLong errored = new AtomicLong();
	private static final AtomicLong pregenRetries = new AtomicLong();
	private static final int PREGEN_RETRIES = 3;

	/** In-flight cap. 50 mirrors established pre-gen tooling defaults —
	 *  beyond that, vanilla's chunk-load executor just queues and the
	 *  extra inflight tracking burns memory with no throughput gain. */
	private static final int MAX_INFLIGHT = 50;

	public static void register() {
		ticketType = Registry.register(
				BuiltInRegistries.TICKET_TYPE,
				Identifier.fromNamespaceAndPath(Ferrite.MOD_ID, "chunkforce"),
				new TicketType(80L, TicketType.FLAG_LOADING));
		pregenTicketType = Registry.register(
				BuiltInRegistries.TICKET_TYPE,
				Identifier.fromNamespaceAndPath(Ferrite.MOD_ID, "pregen"),
				new TicketType(1L, TicketType.FLAG_LOADING));
		// Requests cut off by the stop may never complete and would fill the cap in the next world.
		net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents.SERVER_STOPPED.register(server -> inflight.clear());
	}

	/** On-demand single-chunk path. /ferrite chunkforce uses this.
	 *  Non-blocking cap + dedup via inflight map; returns true if newly
	 *  queued, false if disabled, capped, already inflight, or
	 *  registration didn't run. Caller must already be on server thread. */
	public static boolean submitOneShot(ServerLevel world, int cx, int cz) {
		if (!ENABLED && !autoActive) return false;
		if (ticketType == null) return false;
		if (inflight.size() >= MAX_INFLIGHT) return false;
		long key = ChunkPrewarmer.key(cx, cz);
		if (inflight.putIfAbsent(key, Boolean.TRUE) != null) return false;
		scheduled.incrementAndGet();
		ChunkPos pos = new ChunkPos(cx, cz);
		try {
			world.getChunkSource()
					.addTicketAndLoadWithRadius(ticketType, pos, 0)
					.whenComplete((res, err) -> {
						inflight.remove(key);
						if (err != null) errored.incrementAndGet();
						else completed.incrementAndGet();
						// Vanilla now owns this chunk's biome data —
						// prewarm prediction is dead weight.
						ChunkPrewarmer.evict(cx, cz);
					});
			return true;
		} catch (Throwable t) {
			inflight.remove(key);
			errored.incrementAndGet();
			return false;
		}
	}

	/** Driver-owned-backpressure path for pre-gen.
	 *  No internal cap, no dedup, no ENABLED gate — caller throttles
	 *  (see PregenDriver's Semaphore). Future completes when the chunk
	 *  reaches FULL status, or fails on registration miss / submit throw
	 *  / a chunk still dropped after PREGEN_RETRIES more requests.
	 *  Caller must already be on server thread. */
	public static CompletableFuture<Void> submitAsync(ServerLevel world, int cx, int cz) {
		if (pregenTicketType == null) {
			return CompletableFuture.failedFuture(
					new IllegalStateException("ChunkForcer.register() not called"));
		}
		return request(world, new ChunkPos(cx, cz), pregenTicketType, PREGEN_RETRIES)
				.thenRun(() -> ChunkPrewarmer.evict(cx, cz));
	}

	// A stopped server runs its tasks on the calling thread, so an executor hop alone does not prove the thread.
	private static boolean canRequest(ServerLevel world) {
		return world.getServer().isRunning() && world.getServer().isSameThread();
	}

	// Another mod can expire the short ticket mid-generation; ask again with the longer one.
	private static CompletableFuture<Void> request(ServerLevel world, ChunkPos pos, TicketType type, int retriesLeft) {
		if (!canRequest(world)) return CompletableFuture.failedFuture(new IllegalStateException("server is stopping"));
		try {
			return world.getChunkSource()
					.addTicketAndLoadWithRadius(type, pos, 0)
					.thenCompose(result -> {
						if (!(result instanceof ChunkResult<?> r) || r.isSuccess()) {
							return CompletableFuture.completedFuture(null);
						}
						if (retriesLeft == 0 || !world.getServer().isRunning()) {
							return CompletableFuture.failedFuture(
									new IllegalStateException("chunk dropped before it was finished: " + r.getError()));
						}
						pregenRetries.incrementAndGet();
						return CompletableFuture
								.supplyAsync(() -> request(world, pos, ticketType, retriesLeft - 1), world.getServer())
								.thenCompose(f -> f);
					});
		} catch (Throwable t) {
			return CompletableFuture.failedFuture(t);
		}
	}

	/** Skip-aware pre-gen path (Chunky-style). Checks whether the chunk
	 *  already reached FULL before paying ticket + load: first the live
	 *  holder via getChunkNow, then a streaming Status-only NBT scan of
	 *  the region file (no full chunk deserialize). Completes true if a
	 *  generation was submitted, false if skipped as already generated.
	 *  Caller must already be on server thread. */
	public static CompletableFuture<Boolean> submitIfMissingAsync(ServerLevel world, int cx, int cz) {
		if (!canRequest(world)) return CompletableFuture.failedFuture(new IllegalStateException("server is stopping"));
		if (world.getChunkSource().getChunkNow(cx, cz) != null) {
			return CompletableFuture.completedFuture(false);
		}
		ChunkPos pos = new ChunkPos(cx, cz);
		CollectFields statusCollector = new CollectFields(
				new FieldSelector(StringTag.TYPE, "Status"));
		CompletableFuture<Boolean> generated;
		try {
			generated = world.getChunkSource().chunkScanner()
					.scanChunk(pos, statusCollector)
					.thenApply(ignored -> {
						if (statusCollector.getResult() instanceof CompoundTag chunkNbt) {
							String status = chunkNbt.getString("Status").orElse("");
							return !("minecraft:full".equals(status) || "full".equals(status));
						}
						return true;
					})
					// Fail open: a scan error (corrupt/locked region, IO worker
					// shutdown) must not silently skip the chunk. Generate instead.
					.exceptionally(t -> {
						me.apika.apikaprobe.bridge.Ferrite.LOGGER.warn(
								"[pregen] status scan failed for chunk ({}, {}), generating anyway: {}",
								cx, cz, t.toString());
						return true;
					});
		} catch (Throwable t) {
			return CompletableFuture.failedFuture(t);
		}
		// scanChunk completes on an IO worker; ticket submission must
		// happen back on the server thread.
		return generated.thenComposeAsync(needsGen -> {
			if (!needsGen) return CompletableFuture.completedFuture(false);
			return submitAsync(world, cx, cz).thenApply(v -> true);
		}, world.getServer());
	}

	public static int inflightCount() { return inflight.size(); }
	public static long scheduledCount() { return scheduled.get(); }
	public static long completedCount() { return completed.get(); }
	public static long erroredCount() { return errored.get(); }
	public static long pregenRetryCount() { return pregenRetries.get(); }

	public static void resetStats() {
		scheduled.set(0);
		completed.set(0);
		errored.set(0);
	}
}
