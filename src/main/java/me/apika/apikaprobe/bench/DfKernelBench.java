package me.apika.apikaprobe.bench;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import net.minecraft.core.Registry;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.util.Mth;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.levelgen.Noises;
import net.minecraft.world.level.levelgen.densityfunction.DensityBuffer;
import net.minecraft.world.level.levelgen.densityfunction.DensityVolume;
import net.minecraft.world.level.levelgen.synth.BlendedNoise;
import net.minecraft.world.level.levelgen.synth.GradientNoise;
import net.minecraft.world.level.levelgen.synth.Noise;
import net.minecraft.world.level.levelgen.synth.NoiseStack;
import net.minecraft.world.level.levelgen.synth.NormalNoise;
import net.minecraft.world.level.levelgen.synth.SmearedPerlinNoise;

import me.apika.apikaprobe.RustBridge;

// Races vanilla's 26.3 noise volume kernels against Rust and a hoisted Java twin on the same stacks, and diffs every float.
public final class DfKernelBench {

	private static final long SEED = 20260923L;
	// Chunk (100, -150) cell corners, the volume InterpolatedFunction hands its input in a 384-high overworld chunk.
	private static final DensityVolume CELLS = new DensityVolume(5, 49, 5, 1600, -64, -2400, 4, 8, 4);
	private static final double HALF_ROUND_OFF = Math.nextDown(1.6777216E7);
	// GradientNoise.GRADIENT, split by axis.
	private static final int[] GX = {1, -1, 1, -1, 1, -1, 1, -1, 0, 0, 0, 0, 1, 0, -1, 0};
	private static final int[] GY = {1, 1, -1, -1, 0, 0, 0, 0, 1, -1, 1, -1, 1, -1, 1, -1};
	private static final int[] GZ = {0, 0, 0, 0, 1, 1, -1, -1, 1, 1, -1, -1, 0, 1, 0, -1};

	private DfKernelBench() {}

	// A live NoiseStack, its layers copied out flat, and the scales its sampler passes.
	private record Case(String name, NoiseStack stack, double xzScale, double yScale,
			byte[] perms, double[] offsets, double[] frequencies, float[] amplitudes, double[] fudge) {
		int layers() {
			return frequencies.length;
		}
	}

	public static List<String> run(MinecraftServer server) throws ReflectiveOperationException {
		if (RustBridge.nativePath() == null) {
			throw new IllegalStateException("rust_mod native not loaded");
		}
		Registry<NormalNoise> noises = server.registryAccess().lookupOrThrow(Registries.NOISE);
		BlendedNoise.FbmSet fbms = new BlendedNoise(0.25, 0.125, 80.0, 160.0, 8.0).createFbmSet(RandomSource.create(SEED));
		// BlendedNoise.xzMultiplier and yMultiplier for the overworld settings above.
		double xzMul = 684.412 * 0.25;
		double yMul = 684.412 * 0.125;
		List<Case> cases = List.of(
				normal(noises, Noises.CAVE_CHEESE, 1.0, 0.6666666666666666),
				normal(noises, Noises.CAVE_ENTRANCE, 0.75, 0.5),
				normal(noises, Noises.NOODLE_RIDGE_A, 2.6666666666666665, 2.6666666666666665),
				normal(noises, Noises.PILLAR, 25.0, 0.3),
				copy("base_3d min_limit", fbms.minLimitNoise(), xzMul, yMul),
				copy("base_3d main", fbms.mainNoise(), xzMul / 80.0, yMul / 160.0));

		RustBridge.dfClearNoiseStacks();
		List<String> out = new ArrayList<>();
		int points = CELLS.size();
		for (Case c : cases) {
			int id = RustBridge.dfRegisterNoiseStack(c.perms, c.offsets, c.frequencies, c.amplitudes, c.fudge);
			if (id < 0) {
				out.add("[df-kernel] " + c.name + ": Rust rejected the stack");
				continue;
			}
			DensityBuffer vanilla = DensityBuffer.createUnpooled(points);
			float[] java = new float[points];
			float[] rust = new float[points];
			HoistScratch scratch = new HoistScratch(CELLS);
			Runnable runVanilla = () -> {
				vanilla.fill(0.0F);
				c.stack.addToVolume(vanilla, CELLS, c.xzScale, c.yScale, 1.0F);
			};
			Runnable runJava = () -> {
				Arrays.fill(java, 0.0F);
				for (int l = 0; l < c.layers(); l++) {
					double f = c.frequencies[l];
					addHoisted(c, l, java, CELLS, c.xzScale * f, c.yScale * f, 1.0F * c.amplitudes[l], scratch);
				}
			};
			Runnable runRustMirror = () -> rustCall(id, 0, rust, c);
			Runnable runRustHoisted = () -> rustCall(id, 1, rust, c);
			Runnable runEmpty = () -> rustCall(id, 2, rust, c);

			runVanilla.run();
			runJava.run();
			int javaDiff = diff(vanilla, java);
			runRustMirror.run();
			int mirrorDiff = diff(vanilla, rust);
			runRustHoisted.run();
			int hoistedDiff = diff(vanilla, rust);

			double tVanilla = time(runVanilla);
			double tJava = time(runJava);
			double tMirror = time(runRustMirror);
			double tHoisted = time(runRustHoisted);
			double tEmpty = time(runEmpty);
			double perPointLayer = (double) points * c.layers();
			out.add(String.format(
					"[df-kernel] %-17s %2d layers x %d pts: vanilla %7.1f us (%.2f ns/pt-layer) | java-hoisted %7.1f us %d diff"
							+ " | rust-mirror %7.1f us %d diff | rust-hoisted %7.1f us %d diff | jni-empty %.2f us",
					c.name, c.layers(), points, tVanilla / 1000.0, tVanilla / perPointLayer, tJava / 1000.0, javaDiff,
					tMirror / 1000.0, mirrorDiff, tHoisted / 1000.0, hoistedDiff, tEmpty / 1000.0));
		}
		RustBridge.dfClearNoiseStacks();
		return out;
	}

	private static Case normal(Registry<NormalNoise> noises, ResourceKey<NormalNoise> key, double xzScale, double yScale)
			throws ReflectiveOperationException {
		Noise noise = noises.getValueOrThrow(key).create(RandomSource.create(SEED));
		return copy(key.identifier().getPath(), (NoiseStack) noise, xzScale, yScale);
	}

	// NoiseStack.Layer is a protected record, so its fields are read reflectively, once per case.
	private static Case copy(String name, NoiseStack stack, double xzScale, double yScale) throws ReflectiveOperationException {
		Field layersField = NoiseStack.class.getDeclaredField("layers");
		layersField.setAccessible(true);
		Object[] layers = (Object[]) layersField.get(stack);
		Class<?> layerClass = layers.getClass().getComponentType();
		Field noiseField = accessible(layerClass, "noise");
		Field frequencyField = accessible(layerClass, "frequency");
		Field amplitudeField = accessible(layerClass, "amplitude");
		Field permsField = accessible(GradientNoise.class, "perms");
		Field oxField = accessible(GradientNoise.class, "offsetX");
		Field oyField = accessible(GradientNoise.class, "offsetY");
		Field ozField = accessible(GradientNoise.class, "offsetZ");
		Field fudgeField = accessible(SmearedPerlinNoise.class, "fudgeYScale");
		int n = layers.length;
		byte[] perms = new byte[n * 256];
		double[] offsets = new double[n * 3];
		double[] frequencies = new double[n];
		float[] amplitudes = new float[n];
		double[] fudge = new double[n];
		for (int i = 0; i < n; i++) {
			Object noise = noiseField.get(layers[i]);
			System.arraycopy((byte[]) permsField.get(noise), 0, perms, i * 256, 256);
			offsets[i * 3] = oxField.getDouble(noise);
			offsets[i * 3 + 1] = oyField.getDouble(noise);
			offsets[i * 3 + 2] = ozField.getDouble(noise);
			frequencies[i] = frequencyField.getDouble(layers[i]);
			amplitudes[i] = amplitudeField.getFloat(layers[i]);
			fudge[i] = noise instanceof SmearedPerlinNoise ? fudgeField.getDouble(noise) : 0.0;
		}
		return new Case(name, stack, xzScale, yScale, perms, offsets, frequencies, amplitudes, fudge);
	}

	private static Field accessible(Class<?> owner, String name) throws NoSuchFieldException {
		Field field = owner.getDeclaredField(name);
		field.setAccessible(true);
		return field;
	}

	private static void rustCall(int id, int mode, float[] out, Case c) {
		DensityVolume v = CELLS;
		RustBridge.dfStackAddToVolume(id, mode, out, v.sizeX(), v.sizeY(), v.sizeZ(), v.minBlockX(), v.minBlockY(), v.minBlockZ(),
				v.stepBlockX(), v.stepBlockY(), v.stepBlockZ(), c.xzScale, c.yScale, 1.0F);
	}

	private static int diff(DensityBuffer vanilla, float[] other) {
		int count = 0;
		for (int i = 0; i < other.length; i++) {
			if (Float.floatToRawIntBits(vanilla.get(i)) != Float.floatToRawIntBits(other[i])) {
				count++;
			}
		}
		return count;
	}

	// Best of five timed reps after a warmup, in ns per call.
	private static double time(Runnable body) {
		for (int i = 0; i < 400; i++) {
			body.run();
		}
		long t0 = System.nanoTime();
		for (int i = 0; i < 50; i++) {
			body.run();
		}
		int iters = (int) Math.max(20, Math.min(20_000, 100_000_000L / Math.max(1, (System.nanoTime() - t0) / 50)));
		long best = Long.MAX_VALUE;
		for (int rep = 0; rep < 5; rep++) {
			long start = System.nanoTime();
			for (int i = 0; i < iters; i++) {
				body.run();
			}
			best = Math.min(best, System.nanoTime() - start);
		}
		return (double) best / iters;
	}

	private static final class HoistScratch {
		final int[] floorY;
		final float[] alphaY;
		final float[] relY;
		final int[] runs;
		final float[] colRel;
		final float[] colAlpha;
		final int[] colX0;
		final int[] colX1;

		HoistScratch(DensityVolume v) {
			floorY = new int[v.sizeY()];
			alphaY = new float[v.sizeY()];
			relY = new float[v.sizeY()];
			runs = new int[v.sizeY() + 1];
			colRel = new float[v.sizeX()];
			colAlpha = new float[v.sizeX()];
			colX0 = new int[v.sizeX()];
			colX1 = new int[v.sizeX()];
		}
	}

	private static double wrap(double x) {
		return x >= -HALF_ROUND_OFF && x < HALF_ROUND_OFF ? x : x - Math.floor(x / 3.3554432E7 + 0.5) * 3.3554432E7;
	}

	// SmearedPerlinNoise.computeFudgeY.
	private static double fudgeY(double originalY, double relativeY, double fudgeYScale) {
		double limit = originalY >= 0.0 && originalY < relativeY ? originalY : relativeY;
		return Mth.floor(limit / fudgeYScale + 1.0E-7F) * fudgeYScale;
	}

	// PerlinNoise.addToVolume's floats, with the row and column work done once per call and the lattice work once per run.
	private static void addHoisted(Case c, int layer, float[] out, DensityVolume v, double xzScale, double yScale, float amplitude,
			HoistScratch s) {
		byte[] perms = c.perms;
		int pb = layer * 256;
		double ox = c.offsets[layer * 3];
		double oy = c.offsets[layer * 3 + 1];
		double oz = c.offsets[layer * 3 + 2];
		double fudge = c.fudge[layer];
		int sx = v.sizeX();
		int sy = v.sizeY();
		int sz = v.sizeZ();
		for (int iy = 0; iy < sy; iy++) {
			double originalY = v.blockY(iy) * yScale;
			double y = wrap(originalY) + oy;
			int floorY = Mth.floor(y);
			if (fudge > 0.0) {
				double rel = y - floorY;
				s.alphaY[iy] = Mth.smoothstep((float) rel);
				s.relY[iy] = (float) (rel - fudgeY(originalY, rel, fudge));
			} else {
				float rel = (float) (y - floorY);
				s.alphaY[iy] = Mth.smoothstep(rel);
				s.relY[iy] = rel;
			}
			s.floorY[iy] = floorY;
		}
		int runCount = 0;
		s.runs[runCount++] = 0;
		for (int iy = 1; iy < sy; iy++) {
			if (s.floorY[iy] != s.floorY[iy - 1]) {
				s.runs[runCount++] = iy;
			}
		}
		s.runs[runCount] = sy;
		for (int ix = 0; ix < sx; ix++) {
			double x = wrap(v.blockX(ix) * xzScale) + ox;
			int floorX = Mth.floor(x);
			float rx = (float) (x - floorX);
			s.colRel[ix] = rx;
			s.colAlpha[ix] = Mth.smoothstep(rx);
			s.colX0[ix] = perms[pb + (floorX & 0xFF)] & 0xFF;
			s.colX1[ix] = perms[pb + (floorX + 1 & 0xFF)] & 0xFF;
		}
		for (int iz = 0; iz < sz; iz++) {
			double z = wrap(v.blockZ(iz) * xzScale) + oz;
			int floorZ = Mth.floor(z);
			float rz = (float) (z - floorZ);
			float az = Mth.smoothstep(rz);
			float rz1 = rz - 1.0F;
			for (int ix = 0; ix < sx; ix++) {
				float rx = s.colRel[ix];
				float ax = s.colAlpha[ix];
				float rx1 = rx - 1.0F;
				int x0 = s.colX0[ix];
				int x1 = s.colX1[ix];
				int base = (ix + iz * sx) * sy;
				for (int r = 0; r < runCount; r++) {
					int lo = s.runs[r];
					int hi = s.runs[r + 1];
					int floorY = s.floorY[lo];
					int xy00 = perms[pb + (x0 + floorY & 0xFF)] & 0xFF;
					int xy01 = perms[pb + (x0 + floorY + 1 & 0xFF)] & 0xFF;
					int xy10 = perms[pb + (x1 + floorY & 0xFF)] & 0xFF;
					int xy11 = perms[pb + (x1 + floorY + 1 & 0xFF)] & 0xFF;
					int h000 = (perms[pb + (xy00 + floorZ & 0xFF)] & 0xFF) & 15;
					int h100 = (perms[pb + (xy10 + floorZ & 0xFF)] & 0xFF) & 15;
					int h010 = (perms[pb + (xy01 + floorZ & 0xFF)] & 0xFF) & 15;
					int h110 = (perms[pb + (xy11 + floorZ & 0xFF)] & 0xFF) & 15;
					int h001 = (perms[pb + (xy00 + floorZ + 1 & 0xFF)] & 0xFF) & 15;
					int h101 = (perms[pb + (xy10 + floorZ + 1 & 0xFF)] & 0xFF) & 15;
					int h011 = (perms[pb + (xy01 + floorZ + 1 & 0xFF)] & 0xFF) & 15;
					int h111 = (perms[pb + (xy11 + floorZ + 1 & 0xFF)] & 0xFF) & 15;
					float d000 = GX[h000] * rx + GZ[h000] * rz;
					float d100 = GX[h100] * rx1 + GZ[h100] * rz;
					float d010 = GX[h010] * rx + GZ[h010] * rz;
					float d110 = GX[h110] * rx1 + GZ[h110] * rz;
					float d001 = GX[h001] * rx + GZ[h001] * rz1;
					float d101 = GX[h101] * rx1 + GZ[h101] * rz1;
					float d011 = GX[h011] * rx + GZ[h011] * rz1;
					float d111 = GX[h111] * rx1 + GZ[h111] * rz1;
					float g000 = GY[h000];
					float g100 = GY[h100];
					float g010 = GY[h010];
					float g110 = GY[h110];
					float g001 = GY[h001];
					float g101 = GY[h101];
					float g011 = GY[h011];
					float g111 = GY[h111];
					for (int iy = lo; iy < hi; iy++) {
						float ry = s.relY[iy];
						float ry1 = ry - 1.0F;
						out[base + iy] = out[base + iy] + amplitude * Mth.lerp3(ax, s.alphaY[iy], az,
								d000 + g000 * ry, d100 + g100 * ry, d010 + g010 * ry1, d110 + g110 * ry1,
								d001 + g001 * ry, d101 + g101 * ry, d011 + g011 * ry1, d111 + g111 * ry1);
					}
				}
			}
		}
	}
}
