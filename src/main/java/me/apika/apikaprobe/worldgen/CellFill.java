package me.apika.apikaprobe.worldgen;

import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.LongAdder;

import me.apika.apikaprobe.RustBridge;
import me.apika.apikaprobe.bridge.Ferrite;
import me.apika.apikaprobe.mixin.DensityBufferAccessor;
import me.apika.apikaprobe.mixin.InterpolatedSamplerInvoker;
import me.apika.apikaprobe.monitor.ChunkStageTiming;

import net.minecraft.world.level.levelgen.densityfunction.DensityBuffer;
import net.minecraft.world.level.levelgen.densityfunction.DensitySampler;
import net.minecraft.world.level.levelgen.densityfunction.DensityVolume;
import net.minecraft.world.level.levelgen.densityfunction.SamplerContext;
import net.minecraft.world.level.levelgen.densityfunction.ScopedDensityBuffer;

// Interpolated nodes' block-step fill in Rust with a cell's columns side by side, same floats; default auto (-Dferrite.cellfill=off|on|auto).
public final class CellFill {

	private CellFill() {}

	// Set by FerriteMixinPlugin when another mod mixes into InterpolatedFunction; auto then stays off.
	private static final String YIELD = System.getProperty("ferrite.cellfill.yield");
	private static final String MODE = System.getProperty("ferrite.cellfill", "auto");

	public static volatile boolean enabled = RustBridge.NATIVE_AVAILABLE
			&& ("on".equals(MODE) || ("auto".equals(MODE) && YIELD == null));

	// 1 in N fills also replay vanilla's own fill into a scratch buffer and compare every float; 0 disables.
	public static volatile int oracleRate = Integer.getInteger("ferrite.cellfill.oracle", 64);

	private static final ThreadLocal<int[]> DIMS = ThreadLocal.withInitial(() -> new int[23]);
	// Set while the oracle runs vanilla's fill, so that call and the nodes nested in it stay vanilla.
	private static final ThreadLocal<boolean[]> REPLAYING = ThreadLocal.withInitial(() -> new boolean[1]);

	private static final LongAdder fills = new LongAdder();
	private static final LongAdder points = new LongAdder();
	private static final LongAdder fallbacks = new LongAdder();
	private static final LongAdder oracleFills = new LongAdder();
	private static final LongAdder mismatches = new LongAdder();
	private static final AtomicLong callCount = new AtomicLong();
	private static final AtomicInteger logged = new AtomicInteger();

	public static boolean sampleWithBlockStep(Object sampler, DensitySampler input, int cellSizeXz, int cellSizeY, float invXz, float invY,
			SamplerContext context, DensityBuffer out, DensityVolume volume) {
		if (!enabled || REPLAYING.get()[0]) return false;
		// InterpolatedFunction.Sampler.sampleWithBlockStep's cell volume, as vanilla builds it.
		int minCellX = Math.floorDiv(volume.minBlockX(), cellSizeXz);
		int minCellY = Math.floorDiv(volume.minBlockY(), cellSizeY);
		int minCellZ = Math.floorDiv(volume.minBlockZ(), cellSizeXz);
		int cellCountX = Math.floorDiv(volume.maxBlockX(), cellSizeXz) - minCellX + 1;
		int cellCountY = Math.floorDiv(volume.maxBlockY(), cellSizeY) - minCellY + 1;
		int cellCountZ = Math.floorDiv(volume.maxBlockZ(), cellSizeXz) - minCellZ + 1;
		DensityVolume cellVolume = new DensityVolume(
				Math.floorMod(volume.maxBlockX(), cellSizeXz) == 0 ? cellCountX : cellCountX + 1,
				Math.floorMod(volume.maxBlockY(), cellSizeY) == 0 ? cellCountY : cellCountY + 1,
				Math.floorMod(volume.maxBlockZ(), cellSizeXz) == 0 ? cellCountZ : cellCountZ + 1,
				minCellX * cellSizeXz, minCellY * cellSizeY, minCellZ * cellSizeXz, cellSizeXz, cellSizeY, cellSizeXz);
		int rc;
		try (ScopedDensityBuffer cellBuffer = context.acquireBuffer(cellVolume)) {
			input.sampleVolume(context, cellBuffer, cellVolume);
			// Filled after the input, since nodes nested in it reuse this thread's array.
			int[] d = DIMS.get();
			put(d, 0, cellVolume);
			d[9] = cellCountX;
			d[10] = cellCountY;
			d[11] = cellCountZ;
			put(d, 12, volume);
			d[21] = cellSizeXz;
			d[22] = cellSizeY;
			ChunkStageTiming.begin();
			try {
				rc = RustBridge.cellFill(((DensityBufferAccessor) cellBuffer).ferrite$values(), ((DensityBufferAccessor) out).ferrite$values(),
						d, invXz, invY);
			} catch (IllegalStateException e) {
				nativeFailed(e);
				rc = -1;
			} finally {
				ChunkStageTiming.end("rust.cellFill");
			}
		}
		if (rc != 0) {
			fallbacks.increment();
			return false;
		}
		fills.increment();
		points.add(volume.size());
		int rate = oracleRate;
		if (rate > 0 && callCount.incrementAndGet() % rate == 0) {
			check(sampler, context, out, volume);
		}
		return true;
	}

	// Vanilla refills the whole buffer, so a partly written one does no harm.
	private static synchronized void nativeFailed(IllegalStateException e) {
		if (!enabled) return;
		enabled = false;
		me.apika.apikaprobe.bridge.FailSafe.report("cell fill", e.getMessage());
	}

	private static void put(int[] d, int at, DensityVolume v) {
		d[at] = v.sizeX();
		d[at + 1] = v.sizeY();
		d[at + 2] = v.sizeZ();
		d[at + 3] = v.minBlockX();
		d[at + 4] = v.minBlockY();
		d[at + 5] = v.minBlockZ();
		d[at + 6] = v.stepBlockX();
		d[at + 7] = v.stepBlockY();
		d[at + 8] = v.stepBlockZ();
	}

	// Vanilla's own sampleWithBlockStep into a scratch buffer, compared bit for bit.
	private static void check(Object sampler, SamplerContext context, DensityBuffer out, DensityVolume volume) {
		int size = volume.size();
		DensityBuffer replay = DensityBuffer.createUnpooled(size);
		boolean[] replaying = REPLAYING.get();
		replaying[0] = true;
		try {
			((InterpolatedSamplerInvoker) sampler).ferrite$sampleWithBlockStep(context, replay, volume);
		} finally {
			replaying[0] = false;
		}
		oracleFills.increment();
		float[] ours = ((DensityBufferAccessor) out).ferrite$values();
		for (int i = 0; i < size; i++) {
			float vanilla = replay.get(i);
			if (Float.floatToRawIntBits(ours[i]) != Float.floatToRawIntBits(vanilla)) {
				mismatches.increment();
				if (enabled) {
					enabled = false;
					me.apika.apikaprobe.bridge.FailSafe.report("cell fill", "oracle mismatch");
				}
				if (logged.incrementAndGet() <= 20) {
					Ferrite.LOGGER.warn("[ferrite/cellfill] MISMATCH {} index {}: ours={} vanilla={}", volume, i, ours[i], vanilla);
				}
				return;
			}
		}
	}

	public static long oracleChecks() {
		return oracleFills.sum();
	}

	public static long mismatchCount() {
		return mismatches.sum();
	}

	public static String report() {
		return String.format("[ferrite/cellfill] mode=%s%s oracle=1/%d | fills=%d points=%d fallbacks=%d | oracle: %d fills %d mismatch",
				enabled ? "on" : "off", YIELD == null ? "" : " (yields to a mixin in " + YIELD + ")", oracleRate,
				fills.sum(), points.sum(), fallbacks.sum(), oracleFills.sum(), mismatches.sum());
	}

	public static void reset() {
		fills.reset();
		points.reset();
		fallbacks.reset();
		oracleFills.reset();
		mismatches.reset();
		logged.set(0);
	}
}
