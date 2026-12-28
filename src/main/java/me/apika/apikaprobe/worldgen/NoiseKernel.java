package me.apika.apikaprobe.worldgen;

import java.util.Arrays;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.LongAdder;

import me.apika.apikaprobe.RustBridge;
import me.apika.apikaprobe.bridge.Ferrite;
import me.apika.apikaprobe.mixin.DensityBufferAccessor;
import me.apika.apikaprobe.mixin.GradientNoiseAccessor;
import me.apika.apikaprobe.mixin.SmearedPerlinNoiseAccessor;
import me.apika.apikaprobe.monitor.ChunkStageTiming;

import net.minecraft.world.level.levelgen.densityfunction.DensityBuffer;
import net.minecraft.world.level.levelgen.densityfunction.DensityVolume;
import net.minecraft.world.level.levelgen.synth.Noise;
import net.minecraft.world.level.levelgen.synth.PerlinNoise;
import net.minecraft.world.level.levelgen.synth.SmearedPerlinNoise;

// Vanilla's Perlin volume layers through the Rust hoisted kernel, same floats; default auto (-Dferrite.noisekernel=off|on|auto).
public final class NoiseKernel {

	private NoiseKernel() {}

	// Set by FerriteMixinPlugin when another mod mixes into levelgen.synth; auto then stays off.
	private static final String YIELD = System.getProperty("ferrite.noisekernel.yield");
	private static final String MODE = System.getProperty("ferrite.noisekernel", "auto");

	public static volatile boolean enabled = RustBridge.NATIVE_AVAILABLE
			&& ("on".equals(MODE) || ("auto".equals(MODE) && YIELD == null));

	// 1 in N Rust layer calls also replay vanilla's kernel on a copy and compare every float; 0 disables.
	public static volatile int oracleRate = Integer.getInteger("ferrite.noisekernel.oracle", 64);

	// Below this many points the fixed JNI and table setup cost more than vanilla's whole fill.
	private static final int MIN_POINTS = 32;

	// Debug: every Nth small call records its size and callers; 0 is off.
	private static final int SMALL_TRACE = Integer.getInteger("ferrite.noisekernel.smallTrace", 0);
	private static final AtomicLong smallSeen = new AtomicLong();
	private static final java.util.concurrent.ConcurrentHashMap<String, LongAdder> smallTraces = new java.util.concurrent.ConcurrentHashMap<>();

	private static void traceSmall(DensityVolume volume) {
		java.util.List<String> all = StackWalker.getInstance().walk(st -> st
				.filter(f -> !f.getClassName().startsWith("java.") && !f.getMethodName().startsWith("sample"))
				.map(f -> f.getClassName().substring(f.getClassName().lastIndexOf('.') + 1) + "." + f.getMethodName())
				.collect(java.util.stream.Collectors.toList()));
		String frames = String.join(" < ", all.subList(Math.max(0, all.size() - 10), all.size()));
		String key = volume.sizeX() + "x" + volume.sizeY() + "x" + volume.sizeZ() + " | " + frames;
		smallTraces.computeIfAbsent(key, k -> new LongAdder()).increment();
	}

	public static String smallTraceReport() {
		StringBuilder sb = new StringBuilder("[ferrite/noise] small call traces (1 in " + SMALL_TRACE + ")");
		smallTraces.entrySet().stream().sorted((x, y) -> Long.compare(y.getValue().sum(), x.getValue().sum())).limit(12)
				.forEach(e -> sb.append("\n  ").append(e.getValue().sum()).append("  ").append(e.getKey()));
		return sb.toString();
	}

	private static final LongAdder rustCalls = new LongAdder();
	private static final LongAdder rustPoints = new LongAdder();
	private static final LongAdder smallCalls = new LongAdder();
	private static final LongAdder fallbacks = new LongAdder();
	private static final LongAdder oracleCalls = new LongAdder();
	private static final LongAdder mismatches = new LongAdder();
	private static final AtomicLong callCount = new AtomicLong();
	private static final AtomicInteger logged = new AtomicInteger();

	public static void addToVolume(Noise noise, DensityBuffer buffer, DensityVolume volume, double xzScale, double yScale, float amplitude) {
		if (!enabled) {
			noise.addToVolume(buffer, volume, xzScale, yScale, amplitude);
			return;
		}
		if (volume.size() < MIN_POINTS) {
			smallCalls.increment();
			if (SMALL_TRACE > 0 && smallSeen.incrementAndGet() % SMALL_TRACE == 0) traceSmall(volume);
			noise.addToVolume(buffer, volume, xzScale, yScale, amplitude);
			return;
		}
		// Exact classes only: a subclass from another mod keeps its own kernel.
		Class<?> type = noise.getClass();
		boolean smeared = type == SmearedPerlinNoise.class;
		if (!smeared && type != PerlinNoise.class) {
			fallbacks.increment();
			noise.addToVolume(buffer, volume, xzScale, yScale, amplitude);
			return;
		}
		float[] values = ((DensityBufferAccessor) buffer).ferrite$values();
		int rate = oracleRate;
		float[] before = rate > 0 && callCount.incrementAndGet() % rate == 0 ? Arrays.copyOf(values, volume.size()) : null;
		GradientNoiseAccessor state = (GradientNoiseAccessor) noise;
		double fudge = smeared ? ((SmearedPerlinNoiseAccessor) noise).ferrite$fudgeYScale() : 0.0;
		ChunkStageTiming.begin();
		int rc;
		try {
			rc = RustBridge.noiseAddToVolume(state.ferrite$perms(), state.ferrite$offsetX(), state.ferrite$offsetY(), state.ferrite$offsetZ(),
				smeared, fudge, values, volume.sizeX(), volume.sizeY(), volume.sizeZ(), volume.minBlockX(), volume.minBlockY(),
				volume.minBlockZ(), volume.stepBlockX(), volume.stepBlockY(), volume.stepBlockZ(), xzScale, yScale, amplitude);
		} catch (IllegalStateException e) {
			nativeFailed(e);
			// This layer adds in place: a half-done sum must not go on into the terrain.
			if (before != null) System.arraycopy(before, 0, values, 0, before.length);
			else if (!RustBridge.skippedByGuard(e)) throw e;
			rc = -1;
		} finally {
			ChunkStageTiming.end("rust.addToVolume");
		}
		if (rc != 0) {
			fallbacks.increment();
			noise.addToVolume(buffer, volume, xzScale, yScale, amplitude);
			return;
		}
		rustCalls.increment();
		rustPoints.add(volume.size());
		if (before != null) {
			check(noise, before, values, volume, xzScale, yScale, amplitude);
		}
	}

	private static synchronized void nativeFailed(IllegalStateException e) {
		if (!enabled) return;
		enabled = false;
		me.apika.apikaprobe.bridge.FailSafe.report("noise kernel", e.getMessage());
	}

	// Replays vanilla's kernel from the pre-call contents and compares the floats bit for bit.
	private static void check(Noise noise, float[] before, float[] values, DensityVolume volume, double xzScale, double yScale, float amplitude) {
		int size = before.length;
		DensityBuffer replay = DensityBuffer.createUnpooled(size);
		System.arraycopy(before, 0, ((DensityBufferAccessor) replay).ferrite$values(), 0, size);
		noise.addToVolume(replay, volume, xzScale, yScale, amplitude);
		oracleCalls.increment();
		for (int i = 0; i < size; i++) {
			float vanilla = replay.get(i);
			if (Float.floatToRawIntBits(vanilla) != Float.floatToRawIntBits(values[i])) {
				mismatches.increment();
				if (enabled) {
					enabled = false;
					me.apika.apikaprobe.bridge.FailSafe.report("noise kernel", "oracle mismatch");
				}
				if (logged.incrementAndGet() <= 20) {
					Ferrite.LOGGER.warn("[ferrite/noise] MISMATCH {} {} xz={} y={} amp={} index {}: rust={} vanilla={}",
							noise.getClass().getSimpleName(), volume, xzScale, yScale, amplitude, i, values[i], vanilla);
				}
				return;
			}
		}
	}

	public static long oracleChecks() {
		return oracleCalls.sum();
	}

	public static long mismatchCount() {
		return mismatches.sum();
	}

	public static String report() {
		return String.format("[ferrite/noise] kernel=%s%s oracle=1/%d | rust: %d layer calls, %d points | small to vanilla: %d"
				+ " | fallbacks=%d | oracle: %d calls %d mismatch",
				enabled ? "on" : "off", YIELD == null ? "" : " (yields to a mixin in " + YIELD + ")", oracleRate,
				rustCalls.sum(), rustPoints.sum(), smallCalls.sum(), fallbacks.sum(), oracleCalls.sum(), mismatches.sum())
				+ (SMALL_TRACE > 0 ? "\n" + smallTraceReport() : "");
	}

	public static void reset() {
		rustCalls.reset();
		rustPoints.reset();
		smallCalls.reset();
		fallbacks.reset();
		oracleCalls.reset();
		mismatches.reset();
		logged.set(0);
	}
}
