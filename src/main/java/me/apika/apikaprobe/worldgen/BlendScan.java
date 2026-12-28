package me.apika.apikaprobe.worldgen;

import java.util.BitSet;
import java.util.SequencedMap;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.LongAdder;
import java.util.function.Predicate;

import me.apika.apikaprobe.bridge.Ferrite;
import me.apika.apikaprobe.mixin.IOWorkerPendingStoreAccessor;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.IntTag;
import net.minecraft.nbt.visitors.CollectFields;
import net.minecraft.nbt.visitors.FieldSelector;
import net.minecraft.util.Util;
import net.minecraft.util.thread.PriorityConsecutiveExecutor;
import net.minecraft.util.thread.StrictQueue;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.chunk.storage.IOWorker;
import net.minecraft.world.level.chunk.storage.RegionFileStorage;

// The blending scan of a region's 1024 slots as 32 row tasks on the IO thread, not 1024 joined ones; auto by default.
public final class BlendScan {

	private BlendScan() {}

	// Set by FerriteMixinPlugin when another mod mixes into IOWorker; auto then stays off. Fabric API mixes into its neighbours.
	private static final String YIELD = System.getProperty("ferrite.blendscan.yield");
	private static final String MODE = System.getProperty("ferrite.blendscan", "auto");

	public static volatile boolean enabled = "on".equals(MODE) || ("auto".equals(MODE) && YIELD == null);

	// 1 in N regions also replay vanilla's per-slot scan off the lane and compare; 0 disables.
	public static volatile int oracleRate = Integer.getInteger("ferrite.blendscan.oracle", 16);

	// IOWorker.Priority.FOREGROUND, a private enum.
	private static final int FOREGROUND = 0;

	private static final LongAdder regions = new LongAdder();
	private static final LongAdder nanos = new LongAdder();
	private static final AtomicLong maxNanos = new AtomicLong();
	private static final LongAdder oldSlots = new LongAdder();
	private static final LongAdder vanillaRegions = new LongAdder();
	private static final LongAdder vanillaNanos = new LongAdder();
	private static final AtomicLong vanillaMaxNanos = new AtomicLong();
	private static final LongAdder oracleRegions = new LongAdder();
	private static final LongAdder mismatches = new LongAdder();
	private static final LongAdder replayErrors = new LongAdder();
	private static final AtomicInteger sampleCounter = new AtomicInteger();

	public static CompletableFuture<BitSet> scan(IOWorker worker, PriorityConsecutiveExecutor executor,
			SequencedMap<ChunkPos, ?> pending, RegionFileStorage storage, AtomicBoolean shutdown,
			Predicate<CompoundTag> old, int regionX, int regionZ) {
		long start = System.nanoTime();
		CompletableFuture<BitSet> result = new CompletableFuture<>();
		scheduleRow(executor, pending, storage, shutdown, old, ChunkPos.minFromRegion(regionX, regionZ), 0,
				new BitSet(), result);
		result.thenAccept(set -> {
			long took = System.nanoTime() - start;
			regions.increment();
			nanos.add(took);
			maxNanos.accumulateAndGet(took, Math::max);
			oldSlots.add(set.cardinality());
			int rate = oracleRate;
			if (rate > 0 && sampleCounter.incrementAndGet() % rate == 0) replay(worker, shutdown, old, regionX, regionZ, set);
		});
		return result;
	}

	// Rows chain at FOREGROUND, so queued chunk writes wait for the scan while loads still slot in between rows.
	private static void scheduleRow(PriorityConsecutiveExecutor executor, SequencedMap<ChunkPos, ?> pending,
			RegionFileStorage storage, AtomicBoolean shutdown, Predicate<CompoundTag> old, ChunkPos min, int row,
			BitSet set, CompletableFuture<BitSet> result) {
		executor.schedule(new StrictQueue.RunnableWithPriority(FOREGROUND, () -> {
			if (shutdown.get()) {
				result.complete(set);
				return;
			}
			try {
				for (int x = 0; x < 32; x++) {
					ChunkPos pos = new ChunkPos(min.x() + x, min.z() + row);
					CollectFields fields = new CollectFields(new FieldSelector(IntTag.TYPE, "DataVersion"),
							new FieldSelector(CompoundTag.TYPE, "blending_data"));
					try {
						Object store = pending.get(pos);
						if (store != null) {
							CompoundTag data = ((IOWorkerPendingStoreAccessor) store).ferrite$data();
							if (data != null) data.acceptAsRoot(fields);
						} else {
							storage.scanChunk(pos, fields);
						}
					} catch (Exception e) {
						Ferrite.LOGGER.warn("Failed to scan chunk {}", pos, e);
						continue;
					}
					if (fields.getResult() instanceof CompoundTag tag && old.test(tag)) {
						set.set(pos.getRegionLocalZ() * 32 + pos.getRegionLocalX());
					}
				}
			} catch (RuntimeException e) {
				result.completeExceptionally(e);
				return;
			}
			if (row == 31) {
				result.complete(set);
			} else {
				scheduleRow(executor, pending, storage, shutdown, old, min, row + 1, set, result);
			}
		}));
	}

	// Vanilla's per-slot scan through the public IOWorker.scanChunk, off the lane, compared bit for bit.
	static CompletableFuture<Void> replay(IOWorker worker, AtomicBoolean shutdown, Predicate<CompoundTag> old, int regionX,
			int regionZ, BitSet ours) {
		return CompletableFuture.runAsync(() -> {
			BitSet vanilla = new BitSet();
			ChunkPos min = ChunkPos.minFromRegion(regionX, regionZ);
			for (int i = 0; i < 1024; i++) {
				ChunkPos pos = new ChunkPos(min.x() + (i & 31), min.z() + (i >> 5));
				CollectFields fields = new CollectFields(new FieldSelector(IntTag.TYPE, "DataVersion"),
						new FieldSelector(CompoundTag.TYPE, "blending_data"));
				try {
					if (!await(worker.scanChunk(pos, fields), shutdown)) return;
				} catch (Exception e) {
					replayErrors.increment();
					continue;
				}
				if (fields.getResult() instanceof CompoundTag tag && old.test(tag)) vanilla.set(i);
			}
			oracleRegions.increment();
			if (!vanilla.equals(ours)) {
				mismatches.increment();
				if (enabled) {
					enabled = false;
					me.apika.apikaprobe.bridge.FailSafe.report("blending scan", "oracle mismatch");
				}
				Ferrite.LOGGER.warn("[ferrite/blend] MISMATCH region {} {}: ours={} vanilla={}", regionX, regionZ,
						ours, vanilla);
			}
		}, Util.backgroundExecutor());
	}

	// A closed worker never completes its futures, so give up once it shuts down.
	private static boolean await(CompletableFuture<Void> scan, AtomicBoolean shutdown) throws Exception {
		while (!shutdown.get()) {
			try {
				scan.get(1, TimeUnit.SECONDS);
				return true;
			} catch (TimeoutException e) {
				// Slow disk or a closing world; the loop condition tells which.
			}
		}
		return false;
	}

	// Times vanilla's scan from the returned future, so both modes report the same measure.
	public static void timeVanilla(CompletableFuture<BitSet> future) {
		long start = System.nanoTime();
		future.thenAccept(set -> {
			long took = System.nanoTime() - start;
			vanillaRegions.increment();
			vanillaNanos.add(took);
			vanillaMaxNanos.accumulateAndGet(took, Math::max);
		});
	}

	public static long oracleChecks() {
		return oracleRegions.sum();
	}

	public static long mismatchCount() {
		return mismatches.sum() + replayErrors.sum();
	}

	public static String report() {
		return String.format("[ferrite/blend] mode=%s%s oracle=1/%d | rows: regions=%d old=%d total=%.1fms max=%.1fms"
				+ " | vanilla: regions=%d total=%.1fms max=%.1fms | oracle: %d regions %d mismatch %d replay errors",
				enabled ? "on" : "off", YIELD == null ? "" : " (yields to a mixin in " + YIELD + ")", oracleRate, regions.sum(), oldSlots.sum(), nanos.sum() / 1e6,
				maxNanos.get() / 1e6, vanillaRegions.sum(), vanillaNanos.sum() / 1e6, vanillaMaxNanos.get() / 1e6,
				oracleRegions.sum(), mismatches.sum(), replayErrors.sum());
	}

	public static void reset() {
		regions.reset();
		nanos.reset();
		maxNanos.set(0);
		oldSlots.reset();
		vanillaRegions.reset();
		vanillaNanos.reset();
		vanillaMaxNanos.set(0);
		oracleRegions.reset();
		replayErrors.reset();
		mismatches.reset();
	}
}
