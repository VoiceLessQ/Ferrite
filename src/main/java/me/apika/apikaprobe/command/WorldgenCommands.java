package me.apika.apikaprobe.command;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import com.mojang.brigadier.Command;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.context.CommandContext;
import me.apika.apikaprobe.worldgen.BeardRegions;
import me.apika.apikaprobe.worldgen.BiomeParity;
import me.apika.apikaprobe.worldgen.BlendScan;
import me.apika.apikaprobe.worldgen.CellFill;
import me.apika.apikaprobe.worldgen.chunk.ChunkPrewarmer;
import me.apika.apikaprobe.worldgen.DensityParity;
import me.apika.apikaprobe.worldgen.NoiseKernel;
import me.apika.apikaprobe.worldgen.OreKernel;
import me.apika.apikaprobe.worldgen.RuleCompiler;
import me.apika.apikaprobe.bridge.Ferrite;
import me.apika.apikaprobe.worldgen.RustAquiferDispatch;
import me.apika.apikaprobe.worldgen.RustBiomeRouter;
import me.apika.apikaprobe.RustBridge;
import me.apika.apikaprobe.worldgen.WorldgenParity;
import me.apika.apikaprobe.worldgen.WorldgenStateBootstrap;
import net.minecraft.commands.CommandSourceStack;

import static me.apika.apikaprobe.command.FerriteCommand.sendFeedback;
import static me.apika.apikaprobe.command.FerriteCommand.nativeMissing;

final class WorldgenCommands {

	private WorldgenCommands() {}


	static int densityKernel(CommandContext<CommandSourceStack> ctx) {
		sendFeedback(ctx, "[df-kernel] racing the 26.3 noise volume kernels (takes several seconds)", false);
		try {
			for (String line : me.apika.apikaprobe.bench.DfKernelBench.run(ctx.getSource().getServer())) {
				sendFeedback(ctx, line, false);
				Ferrite.LOGGER.info(line);
			}
		} catch (Throwable t) {
			String msg = "[df-kernel] failed: " + t;
			sendFeedback(ctx, msg, false);
			Ferrite.LOGGER.error(msg, t);
			return 0;
		}
		return Command.SINGLE_SUCCESS;
	}

	static int worldgenStatus(CommandContext<CommandSourceStack> ctx) {
		if (!RustBridge.NATIVE_AVAILABLE) {
			sendFeedback(ctx, "[worldgen] native unavailable — Rust state will never finalize", false);
			return Command.SINGLE_SUCCESS;
		}
		int count = RustBridge.worldgenNoiseCount();
		String line = count < 0
				? "[worldgen] Rust state NOT finalized (bootstrap didn't run, or failed)"
				: "[worldgen] Rust state finalized — " + count + " noises registered";
		sendFeedback(ctx, line, false);
		Ferrite.LOGGER.info(line);
		return Command.SINGLE_SUCCESS;
	}

	static int worldgenSample(CommandContext<CommandSourceStack> ctx) {
		if (!RustBridge.NATIVE_AVAILABLE) {
			sendFeedback(ctx, "[worldgen] native unavailable", false);
			return Command.SINGLE_SUCCESS;
		}
		// The Rust noise state is built once, for the first world of the session.
		if (ctx.getSource().getServer().overworld().getSeed() != WorldgenStateBootstrap.capturedWorldSeed()) {
			sendFeedback(ctx, "[worldgen] sample only works in the first world opened after starting the game", false);
			return 0;
		}
		String rawName = StringArgumentType.getString(ctx, "name").trim();
		// Be forgiving about the namespace: if the user typed `temperature`
		// (no colon), treat it as `minecraft:temperature`. Rust hashes the
		// full `Identifier.toString()` form, so the colon must be present.
		String name = rawName.contains(":") ? rawName : "minecraft:" + rawName;
		var source = ctx.getSource();
		var pos = source.getPosition();
		// Use INTEGER block coords (matching how DensityFunction.Noise
		// samples). Helps catch off-by-fraction noise mismatches.
		double x = (int) pos.x();
		double y = (int) pos.y;
		double z = (int) pos.z();

		byte[] nameBytes = name.getBytes(StandardCharsets.UTF_8);
		ByteBuffer nameBuf = ByteBuffer.allocateDirect(nameBytes.length).order(ByteOrder.nativeOrder());
		nameBuf.put(nameBytes);
		nameBuf.flip();

		double value = RustBridge.sampleWorldgenNoise(nameBuf, nameBytes.length, x, y, z);
		String line;
		if (Double.isNaN(value)) {
			line = String.format("[worldgen] sample(%s, %.2f, %.2f, %.2f) = NaN (not finalized or name unknown)",
					name, x, y, z);
		} else {
			line = String.format("[worldgen] sample(%s, %.2f, %.2f, %.2f) = %.6f", name, x, y, z, value);
		}
		sendFeedback(ctx, line, false);
		Ferrite.LOGGER.info(line);
		return Command.SINGLE_SUCCESS;
	}

	static int worldgenValidate(CommandContext<CommandSourceStack> ctx, int samples) {
		String result = WorldgenParity.runParityCheck(samples, 10000);
		sendFeedback(ctx, result, false);
		return Command.SINGLE_SUCCESS;
	}

	static int biomeValidate(CommandContext<CommandSourceStack> ctx, int samples) {
		String result = BiomeParity.runParityCheck(samples);
		sendFeedback(ctx, result, false);
		return Command.SINGLE_SUCCESS;
	}

	static int densityValidate(CommandContext<CommandSourceStack> ctx, int samples) {
		String result = DensityParity.runAll(ctx.getSource().getServer(), samples);
		sendFeedback(ctx, result, false);
		return Command.SINGLE_SUCCESS;
	}

	/** Microbench Rust bulk-region sampling vs Java per-cell vanilla
	 *  compute, both over a chunk-sized region of ferrite:terrain/
	 *  final_density. Reports per-cell µs and total ms each side.
	 *  Sanity-checks Rust output against Java at a few sample cells. */
	/** Phase 2 bench: time the bulk per-chunk density buffer JNI. The
	 *  output should match what vanilla's per-block compute would
	 *  produce; we sample-check 16 random positions for parity. */
	static int densityBenchBuffer(CommandContext<CommandSourceStack> ctx) {
		if (nativeMissing(ctx, "[density]")) return 0;
		final String name = "ferrite:terrain/final_density";
		final int chunkMinX = 0;
		final int chunkMinZ = 0;
		final int chunkSize = 16;
		final int height = 384;
		final int total = chunkSize * height * chunkSize;

		byte[] nameBytes = name.getBytes(java.nio.charset.StandardCharsets.UTF_8);
		java.nio.ByteBuffer nameBuf = java.nio.ByteBuffer.allocateDirect(nameBytes.length)
				.order(java.nio.ByteOrder.nativeOrder());
		nameBuf.put(nameBytes); nameBuf.flip();
		java.nio.ByteBuffer outBuf = java.nio.ByteBuffer.allocateDirect(total * 8)
				.order(java.nio.ByteOrder.nativeOrder());

		// Warmup
		int written = RustBridge.populateNoiseBufferRust(
				nameBuf, nameBytes.length, chunkMinX, chunkMinZ, outBuf);
		if (written != total) {
			sendFeedback(ctx, "[noise-buffer] Rust returned " + written + ", expected " + total
					+ " (state finalized? name registered?)", false);
			return Command.SINGLE_SUCCESS;
		}

		int iters = 5;
		long rustNs = 0;
		for (int i = 0; i < iters; i++) {
			outBuf.position(0);
			long t0 = System.nanoTime();
			RustBridge.populateNoiseBufferRust(
					nameBuf, nameBytes.length, chunkMinX, chunkMinZ, outBuf);
			rustNs += System.nanoTime() - t0;
		}

		// Sample-check 16 random block positions for parity with vanilla
		// computeVanilla(finalDensity). At cell-corner-aligned positions
		// the lerp degenerates; at sub-cell positions Rust does the lerp
		// matching vanilla's NoiseInterpolator pattern.
		outBuf.position(0);
		java.nio.DoubleBuffer rustDoubles = outBuf.asDoubleBuffer();
		java.util.Random rng = new java.util.Random(0xCAFEBABEL);
		int mismatch = 0;
		double maxDiff = 0.0;
		StringBuilder worst = new StringBuilder();
		for (int s = 0; s < 16; s++) {
			int bx = rng.nextInt(16);
			int by = rng.nextInt(384);
			int bz = rng.nextInt(16);
			int idx = (by * 16 + bz) * 16 + bx;
			double rust = rustDoubles.get(idx);
			Double yarn = DensityParity.sampleVanilla(
					ctx.getSource().getServer(), name,
					chunkMinX + bx, -64 + by, chunkMinZ + bz);
			if (yarn == null || Double.isNaN(yarn)) continue;
			double d = Math.abs(rust - yarn);
			if (d > maxDiff) {
				maxDiff = d;
				worst.setLength(0);
				worst.append("(").append(bx).append(",").append(by - 64).append(",").append(bz)
						.append(") rust=").append(String.format("%.6f", rust))
						.append(" yarn=").append(String.format("%.6f", yarn));
			}
			if (d > 1.0e-9) mismatch++;
		}

		double rustMs = rustNs / iters / 1_000_000.0;
		double rustUsCell = rustNs / (double) iters / total / 1_000.0;
		String line = String.format(
				"[noise-buffer] %s, %d cells: rust=%.2fms (%.2fµs/cell, avg of %d) "
						+ "mismatch=%d/16 maxDiff=%.3e %s",
				name, total, rustMs, rustUsCell, iters, mismatch, maxDiff,
				maxDiff > 1.0e-9 ? "worst=" + worst : "");
		Ferrite.LOGGER.info(line);
		sendFeedback(ctx, line, false);
		return Command.SINGLE_SUCCESS;
	}

	static int densityBenchRegion(CommandContext<CommandSourceStack> ctx) {
		if (nativeMissing(ctx, "[density]")) return 0;
		final String name = "ferrite:terrain/final_density";
		// Cell-corner grid: 4 × 97 × 4. Y range -64..320 at step 4 = 97
		// inclusive cell-Y rows. Same shape NoiseChunk would corner-sample.
		final int sideX = 4, sideY = 97, sideZ = 4, step = 4;
		final int total = sideX * sideY * sideZ;
		final int originX = 0, originY = -64, originZ = 0;

		byte[] nameBytes = name.getBytes(java.nio.charset.StandardCharsets.UTF_8);
		java.nio.ByteBuffer nameBuf = java.nio.ByteBuffer.allocateDirect(nameBytes.length)
				.order(java.nio.ByteOrder.nativeOrder());
		nameBuf.put(nameBytes);
		nameBuf.flip();
		java.nio.ByteBuffer outBuf = java.nio.ByteBuffer.allocateDirect(total * 8)
				.order(java.nio.ByteOrder.nativeOrder());

		// Warm-up: one untimed call so JIT + Rust threadpool spin up.
		int written = RustBridge.sampleDensityRegion3DRust(
				nameBuf, nameBytes.length,
				originX, originY, originZ, sideX, sideY, sideZ, step, outBuf);
		if (written != total) {
			sendFeedback(ctx, "[density-bench] Rust returned " + written + ", expected " + total
					+ " (state finalized? name registered?)", false);
			return Command.SINGLE_SUCCESS;
		}
		int iters = 5;
		long rustNs = 0;
		for (int i = 0; i < iters; i++) {
			outBuf.position(0);
			long t0 = System.nanoTime();
			RustBridge.sampleDensityRegion3DRust(
					nameBuf, nameBytes.length,
					originX, originY, originZ, sideX, sideY, sideZ, step, outBuf);
			rustNs += System.nanoTime() - t0;
		}

		// Java side: vanilla per-cell compute via DensityParity.sampleVanilla
		// at every (originX + ix*step, originY + iy*step, originZ + iz*step).
		// One iter — Java is much slower; 5 iters would extend the bench.
		long javaNs;
		double[] javaVals = new double[total];
		{
			long t0 = System.nanoTime();
			for (int iy = 0; iy < sideY; iy++) {
				int by = originY + iy * step;
				for (int iz = 0; iz < sideZ; iz++) {
					int bz = originZ + iz * step;
					for (int ix = 0; ix < sideX; ix++) {
						int bx = originX + ix * step;
						Double v = DensityParity.sampleVanilla(
								ctx.getSource().getServer(), name, bx, by, bz);
						javaVals[(iy * sideZ + iz) * sideX + ix] =
								(v == null) ? Double.NaN : v;
					}
				}
			}
			javaNs = System.nanoTime() - t0;
		}

		// Sanity check 8 sample positions for parity.
		outBuf.position(0);
		java.nio.DoubleBuffer rustDoubles = outBuf.asDoubleBuffer();
		int mismatch = 0;
		double maxDiff = 0.0;
		for (int k = 0; k < total; k++) {
			double r = rustDoubles.get(k);
			double j = javaVals[k];
			if (Double.isNaN(r) || Double.isNaN(j)) continue;
			double d = Math.abs(r - j);
			if (d > maxDiff) maxDiff = d;
			if (d > 1.0e-9) mismatch++;
		}

		double rustMs = rustNs / iters / 1_000_000.0;
		double javaMs = javaNs / 1_000_000.0;
		double rustUsCell = rustNs / (double) iters / total / 1_000.0;
		double javaUsCell = javaNs / (double) total / 1_000.0;

		String line = String.format(
				"[density-bench] %s, %d cells: rust=%.2fms (%.2fµs/cell, avg of %d) java=%.2fms (%.2fµs/cell) speedup=%.1fx mismatch=%d/%d maxDiff=%.3e",
				name, total, rustMs, rustUsCell, iters, javaMs, javaUsCell,
				javaMs / Math.max(rustMs, 0.001), mismatch, total, maxDiff);
		Ferrite.LOGGER.info(line);
		sendFeedback(ctx, line, false);
		return Command.SINGLE_SUCCESS;
	}

	static int densityDump(CommandContext<CommandSourceStack> ctx) {
		if (nativeMissing(ctx, "[density]")) return 0;
		String name = StringArgumentType.getString(ctx, "name").trim();
		if (!name.contains(":")) name = "minecraft:" + name;
		byte[] nameBytes = name.getBytes(java.nio.charset.StandardCharsets.UTF_8);
		java.nio.ByteBuffer nameBuf = java.nio.ByteBuffer.allocateDirect(nameBytes.length)
				.order(java.nio.ByteOrder.nativeOrder());
		nameBuf.put(nameBytes);
		nameBuf.flip();
		String dump = RustBridge.dumpDensityFunction(nameBuf, nameBytes.length);
		if (dump == null) {
			sendFeedback(ctx, "[density] " + name + " — not registered", false);
		} else {
			Ferrite.LOGGER.info("[density-dump] {}\n{}", name, dump);
			sendFeedback(ctx, "[density] dumped " + name + " to log (" + dump.length() + " chars)", false);
		}
		return Command.SINGLE_SUCCESS;
	}

	static int densitySample(CommandContext<CommandSourceStack> ctx) {
		if (nativeMissing(ctx, "[density]")) return 0;
		String name = StringArgumentType.getString(ctx, "name").trim();
		if (!name.contains(":")) name = "minecraft:" + name;
		var pos = ctx.getSource().getPosition();
		int x = (int) pos.x();
		int y = (int) pos.y;
		int z = (int) pos.z();
		byte[] nameBytes = name.getBytes(java.nio.charset.StandardCharsets.UTF_8);
		java.nio.ByteBuffer nameBuf = java.nio.ByteBuffer.allocateDirect(nameBytes.length)
				.order(java.nio.ByteOrder.nativeOrder());
		nameBuf.put(nameBytes);
		nameBuf.flip();
		double rust = RustBridge.sampleDensityFunction(nameBuf, nameBytes.length, x, y, z);
		// Side-by-side: also call vanilla's DF at the same coord.
		Double yarn = DensityParity.sampleVanilla(ctx.getSource().getServer(), name, x, y, z);
		String line;
		if (Double.isNaN(rust)) {
			line = String.format("[density] %s @(%d,%d,%d) rust=NaN yarn=%s", name, x, y, z,
					yarn == null ? "?" : String.format("%.6f", yarn));
		} else if (yarn == null) {
			line = String.format("[density] %s @(%d,%d,%d) rust=%.6f yarn=?", name, x, y, z, rust);
		} else {
			double diff = Math.abs(rust - yarn);
			String status = diff < 1e-9 ? "MATCH" : String.format("DIFF=%.6e", diff);
			line = String.format("[density] %s @(%d,%d,%d) rust=%.6f yarn=%.6f [%s]",
					name, x, y, z, rust, yarn, status);
		}
		sendFeedback(ctx, line, false);
		return Command.SINGLE_SUCCESS;
	}

	static int biomeAtPlayer(CommandContext<CommandSourceStack> ctx) {
		var pos = ctx.getSource().getPosition();
		return reportBiomeAt(ctx, (int) pos.x(), (int) pos.y, (int) pos.z());
	}

	static int biomeAtCoords(CommandContext<CommandSourceStack> ctx) {
		int x = IntegerArgumentType.getInteger(ctx, "x");
		int y = IntegerArgumentType.getInteger(ctx, "y");
		int z = IntegerArgumentType.getInteger(ctx, "z");
		return reportBiomeAt(ctx, x, y, z);
	}

	static int biomeAtChunk(CommandContext<CommandSourceStack> ctx) {
		int cx = IntegerArgumentType.getInteger(ctx, "cx");
		int cz = IntegerArgumentType.getInteger(ctx, "cz");
		// Center of chunk; y=64 = a stable mid-range height. The biome
		// sampler uses quart coords so y matters less than (x, z) for most
		// surface biomes — y=64 gives a representative answer.
		return reportBiomeAt(ctx, (cx << 4) + 8, 64, (cz << 4) + 8);
	}

	static int reportBiomeAt(CommandContext<CommandSourceStack> ctx, int x, int y, int z) {
		String biome = BiomeParity.lookupBiomeAt(x, y, z);
		String line;
		if (biome == null) {
			line = String.format("[biome] (%d,%d,%d) — unavailable (sampler not captured or Rust state not finalized)", x, y, z);
		} else {
			line = String.format("[biome] (%d,%d,%d) → %s", x, y, z, biome);
		}
		sendFeedback(ctx, line, false);
		return Command.SINGLE_SUCCESS;
	}

	static int biomeActual(CommandContext<CommandSourceStack> ctx) {
		int x = IntegerArgumentType.getInteger(ctx, "x");
		int y = IntegerArgumentType.getInteger(ctx, "y");
		int z = IntegerArgumentType.getInteger(ctx, "z");
		String biome = BiomeParity.lookupActualBiomeAt(ctx.getSource().getLevel(), x, y, z);
		String line = String.format("[biome-actual] (%d,%d,%d) → %s", x, y, z, biome);
		sendFeedback(ctx, line, false);
		return Command.SINGLE_SUCCESS;
	}

	static int biomeRustAtPlayer(CommandContext<CommandSourceStack> ctx) {
		var pos = ctx.getSource().getPosition();
		return reportBiomeRust(ctx, (int) pos.x(), (int) pos.y, (int) pos.z());
	}

	static int biomeRustAtCoords(CommandContext<CommandSourceStack> ctx) {
		int x = IntegerArgumentType.getInteger(ctx, "x");
		int y = IntegerArgumentType.getInteger(ctx, "y");
		int z = IntegerArgumentType.getInteger(ctx, "z");
		return reportBiomeRust(ctx, x, y, z);
	}

	static int reportBiomeRust(CommandContext<CommandSourceStack> ctx, int x, int y, int z) {
		if (nativeMissing(ctx, "[biome-rust]")) return 0;
		int rustId = RustBridge.findBiomeAtBlockRust(x, y, z);
		java.util.List<String> names = WorldgenStateBootstrap.registeredBiomeNames();
		String rustName = (rustId < 0 || rustId >= names.size())
				? "<rust:invalid id=" + rustId + ">"
				: names.get(rustId);
		// Side-by-side with vanilla path (lookupBiomeAt uses vanilla's
		// Climate.Sampler then Rust's R-tree).
		String vanillaPath = BiomeParity.lookupBiomeAt(x, y, z);
		String status = (vanillaPath != null && vanillaPath.equals(rustName)) ? "MATCH" : "DIFF";
		String line = String.format("[biome-rust] (%d,%d,%d) rust=%s vanilla-climate=%s [%s]",
				x, y, z, rustName, vanillaPath == null ? "?" : vanillaPath, status);
		sendFeedback(ctx, line, false);
		// On DIFF, dump per-axis climate from both sides so we can see
		// which axis diverged. Vanilla's TargetPoint quantizes after
		// `(float)compute(...)`, so we un-quantize the vanilla side back
		// to ~float for direct comparison with rust.
		if (!"MATCH".equals(status)) {
			String[] axes = {"temperature", "vegetation", "continents", "erosion", "depth", "ridges"};
			int qx = (x >> 2) << 2, qy = (y >> 2) << 2, qz = (z >> 2) << 2;
			double[] vanillaClimate = BiomeParity.sampleVanillaClimate(x, y, z);
			for (int i = 0; i < axes.length; i++) {
				String axis = axes[i];
				String name = "ferrite:climate/" + axis;
				byte[] nb = name.getBytes(java.nio.charset.StandardCharsets.UTF_8);
				java.nio.ByteBuffer buf = java.nio.ByteBuffer.allocateDirect(nb.length)
						.order(java.nio.ByteOrder.nativeOrder());
				buf.put(nb); buf.flip();
				double rust = RustBridge.sampleDensityFunction(buf, nb.length, qx, qy, qz);
				double vanilla = (vanillaClimate == null) ? Double.NaN : vanillaClimate[i];
				double diff = Math.abs(rust - vanilla);
				Ferrite.LOGGER.info("[biome-rust-axis] {} rust={} vanilla={} diff={}",
						axis,
						String.format("%.6f", rust),
						String.format("%.6f", vanilla),
						String.format("%.6e", diff));
			}
		}
		return Command.SINGLE_SUCCESS;
	}

	/**
	 * Bulk biome prediction over an NxN region centered on the player.
	 * Samples on the 4-block quart grid (matching vanilla's biome cell
	 * size) at player Y. Outputs total cells, unique biomes, and the top
	 * 5 by count plus elapsed time. Works at unloaded coords because
	 * findBiomeAtBlockRust depends only on seed-derived climate noises,
	 * not chunk data.
	 */
	static int biomePredict(CommandContext<CommandSourceStack> ctx, int radiusBlocks) {
		if (nativeMissing(ctx, "[biome-predict]")) return 0;
		var pos = ctx.getSource().getPosition();
		int cx = (int) pos.x();
		int cy = (int) pos.y;
		int cz = (int) pos.z();
		int step = 4; // quart-pos cells
		int side = (radiusBlocks * 2) / step;
		java.util.List<String> names = WorldgenStateBootstrap.registeredBiomeNames();
		int[] counts = new int[names.size()];
		int unknown = 0;
		int total = side * side;
		// Batch path: one JNI call fills an int[] of biome IDs, replacing
		// `total` per-cell calls. Per-cell work in Rust is identical;
		// what we save is the JNI boundary cost per cell.
		java.nio.ByteBuffer out = java.nio.ByteBuffer.allocateDirect(total * 4)
				.order(java.nio.ByteOrder.nativeOrder());
		long t0 = System.nanoTime();
		int written = RustBridge.findBiomeRegionRust(
				cx - radiusBlocks, cy, cz - radiusBlocks,
				side, side, step, out);
		long elapsedNs = System.nanoTime() - t0;
		if (written != total) {
			String err = String.format(
					"[biome-predict] batch returned %d, expected %d — falling back",
					written, total);
			sendFeedback(ctx, err, false);
			return Command.SINGLE_SUCCESS;
		}
		java.nio.IntBuffer ids = out.asIntBuffer();
		for (int i = 0; i < total; i++) {
			int id = ids.get(i);
			if (id < 0 || id >= counts.length) unknown++;
			else counts[id]++;
		}

		// Top 5 by count.
		Integer[] order = new Integer[counts.length];
		for (int i = 0; i < order.length; i++) order[i] = i;
		java.util.Arrays.sort(order, (a, b) -> Integer.compare(counts[b], counts[a]));
		int distinct = 0;
		for (int c : counts) if (c > 0) distinct++;

		String header = String.format(
				"[biome-predict] center=(%d,%d) radius=%d cells=%d distinct=%d unknown=%d elapsed=%.2fms (%.0fns/cell)",
				cx, cz, radiusBlocks, total, distinct, unknown,
				elapsedNs / 1_000_000.0,
				(double) elapsedNs / Math.max(1, total));
		sendFeedback(ctx, header, false);
		Ferrite.LOGGER.info(header);
		int top = Math.min(5, distinct);
		for (int i = 0; i < top; i++) {
			int id = order[i];
			if (counts[id] == 0) break;
			double pct = 100.0 * counts[id] / total;
			String line = String.format("[biome-predict]   %s: %d (%.1f%%)",
					names.get(id), counts[id], pct);
			sendFeedback(ctx, line, false);
			Ferrite.LOGGER.info(line);
		}
		return Command.SINGLE_SUCCESS;
	}

	static int biomeRouteOn(CommandContext<CommandSourceStack> ctx) {
		RustBiomeRouter.ENABLED = true;
		String line = String.format("[biome-route] ENABLED (router has %d holders)",
				RustBiomeRouter.size());
		sendFeedback(ctx, line, false);
		Ferrite.LOGGER.info(line);
		return Command.SINGLE_SUCCESS;
	}

	static int biomeRouteOff(CommandContext<CommandSourceStack> ctx) {
		RustBiomeRouter.ENABLED = false;
		sendFeedback(ctx, "[biome-route] disabled", false);
		return Command.SINGLE_SUCCESS;
	}

	static int biomeRouteStatus(CommandContext<CommandSourceStack> ctx) {
		String line = String.format("[biome-route] enabled=%s holders=%d",
				RustBiomeRouter.ENABLED, RustBiomeRouter.size());
		sendFeedback(ctx, line, false);
		return Command.SINGLE_SUCCESS;
	}

	static int prewarmOn(CommandContext<CommandSourceStack> ctx) {
		ChunkPrewarmer.ENABLED = true;
		ChunkPrewarmer.start();
		// Auto-enable the router so cache hits actually short-circuit vanilla.
		RustBiomeRouter.ENABLED = true;
		String line = "[prewarm] ENABLED (router auto-enabled). "
				+ "Worker pool started; trigger fires per server tick.";
		sendFeedback(ctx, line, false);
		Ferrite.LOGGER.info(line);
		return Command.SINGLE_SUCCESS;
	}

	static int prewarmOff(CommandContext<CommandSourceStack> ctx) {
		ChunkPrewarmer.ENABLED = false;
		sendFeedback(ctx, "[prewarm] disabled (router untouched)", false);
		return Command.SINGLE_SUCCESS;
	}

	static int prewarmStatus(CommandContext<CommandSourceStack> ctx) {
		String line = String.format(
				"[prewarm] enabled=%s cached=%d inflight=%d warmed=%d hits=%d misses=%d avgWarm=%dus",
				ChunkPrewarmer.ENABLED, ChunkPrewarmer.cachedChunks(),
				ChunkPrewarmer.inflightCount(), ChunkPrewarmer.warmed(),
				ChunkPrewarmer.hits(), ChunkPrewarmer.misses(),
				ChunkPrewarmer.warmAvgUs());
		sendFeedback(ctx, line, false);
		return Command.SINGLE_SUCCESS;
	}

	static int prewarmClear(CommandContext<CommandSourceStack> ctx) {
		ChunkPrewarmer.clear();
		sendFeedback(ctx, "[prewarm] cache cleared, stats reset", false);
		return Command.SINGLE_SUCCESS;
	}

	static int aquiferGated(CommandContext<CommandSourceStack> ctx) {
		sendFeedback(ctx, "[aquifer-rust] unavailable on 26.3: the aquifer port is gated out with the density rewrite; vanilla aquifers run", false);
		return Command.SINGLE_SUCCESS;
	}

	static int biomeRouteGated(CommandContext<CommandSourceStack> ctx) {
		sendFeedback(ctx, "[biome-route] inactive on 26.3: the router mixin has no target in this build; vanilla biome lookup runs", false);
		return Command.SINGLE_SUCCESS;
	}

	static int noiseKernelMode(CommandContext<CommandSourceStack> ctx, boolean on) {
		NoiseKernel.enabled = on && RustBridge.NATIVE_AVAILABLE;
		String msg = "[ferrite/noise] kernel=" + (NoiseKernel.enabled ? "on" : "off") + " (oracle 1/" + NoiseKernel.oracleRate
				+ (on && !RustBridge.NATIVE_AVAILABLE ? ", native library not loaded" : "") + ")";
		sendFeedback(ctx, msg, true);
		Ferrite.LOGGER.info(msg);
		return Command.SINGLE_SUCCESS;
	}

	static int noiseKernelOracle(CommandContext<CommandSourceStack> ctx) {
		NoiseKernel.oracleRate = IntegerArgumentType.getInteger(ctx, "n");
		String msg = "[ferrite/noise] oracle 1/" + NoiseKernel.oracleRate + " layer calls (0 = off)";
		sendFeedback(ctx, msg, true);
		Ferrite.LOGGER.info(msg);
		return Command.SINGLE_SUCCESS;
	}

	static int noiseKernelReport(CommandContext<CommandSourceStack> ctx) {
		String msg = NoiseKernel.report();
		sendFeedback(ctx, msg, false);
		Ferrite.LOGGER.info(msg);
		return Command.SINGLE_SUCCESS;
	}

	static int noiseKernelReset(CommandContext<CommandSourceStack> ctx) {
		NoiseKernel.reset();
		String msg = "[ferrite/noise] counters reset";
		sendFeedback(ctx, msg, true);
		Ferrite.LOGGER.info(msg);
		return Command.SINGLE_SUCCESS;
	}

	static int noiseRustGated(CommandContext<CommandSourceStack> ctx) {
		sendFeedback(ctx, "[noise-rust] unavailable on 26.3: density function ports are gated pending the 26.3 rewrite port", false);
		return Command.SINGLE_SUCCESS;
	}

	static int biomeCompare(CommandContext<CommandSourceStack> ctx) {
		int x = IntegerArgumentType.getInteger(ctx, "x");
		int y = IntegerArgumentType.getInteger(ctx, "y");
		int z = IntegerArgumentType.getInteger(ctx, "z");
		String predicted = BiomeParity.lookupBiomeAt(x, y, z);
		String actual = BiomeParity.lookupActualBiomeAt(ctx.getSource().getLevel(), x, y, z);
		String status;
		if (predicted == null) {
			status = "rust=<unavailable>";
		} else if (predicted.equals(actual)) {
			status = "MATCH";
		} else {
			status = "MISMATCH";
		}
		String line = String.format("[biome-compare] (%d,%d,%d) rust=%s vanilla=%s [%s]",
				x, y, z, predicted, actual, status);
		sendFeedback(ctx, line, false);
		return Command.SINGLE_SUCCESS;
	}

	static int aquiferRustOn(
			CommandContext<CommandSourceStack> ctx) {
		RustAquiferDispatch.ENABLED = true;
		String msg = "[aquifer-rust] enabled — wrappers will be constructed for newly-loaded chunks (existing chunks unchanged)";
		sendFeedback(ctx, msg, true);
		Ferrite.LOGGER.info(msg);
		return Command.SINGLE_SUCCESS;
	}

	static int aquiferRustOff(
			CommandContext<CommandSourceStack> ctx) {
		RustAquiferDispatch.ENABLED = false;
		String msg = "[aquifer-rust] disabled — vanilla Aquifer.Impl path active for newly-loaded chunks";
		sendFeedback(ctx, msg, true);
		Ferrite.LOGGER.info(msg);
		return Command.SINGLE_SUCCESS;
	}

	static int aquiferRustStatus(
			CommandContext<CommandSourceStack> ctx) {
		String msg = RustAquiferDispatch.diagSummary();
		sendFeedback(ctx, msg, false);
		Ferrite.LOGGER.info(msg);
		return Command.SINGLE_SUCCESS;
	}

	static int aquiferParityOn(
			CommandContext<CommandSourceStack> ctx) {
		RustAquiferDispatch.PARITY_MODE = true;
		String msg = "[aquifer-parity] enabled — every Rust apply will also call vanilla and compare (~2x cost). Mismatches log to [aquifer-parity] tag.";
		sendFeedback(ctx, msg, true);
		Ferrite.LOGGER.info(msg);
		return Command.SINGLE_SUCCESS;
	}

	static int aquiferParityOff(
			CommandContext<CommandSourceStack> ctx) {
		RustAquiferDispatch.PARITY_MODE = false;
		sendFeedback(ctx, "[aquifer-parity] disabled", true);
		return Command.SINGLE_SUCCESS;
	}

	static int aquiferParityReset(
			CommandContext<CommandSourceStack> ctx) {
		RustAquiferDispatch.parityCompared.set(0);
		RustAquiferDispatch.parityBlockMismatch.set(0);
		RustAquiferDispatch.parityTickMismatch.set(0);
		sendFeedback(ctx, "[aquifer-parity] counters reset", true);
		return Command.SINGLE_SUCCESS;
	}

	static int oreMode(
			CommandContext<CommandSourceStack> ctx, int mode) {
		OreKernel.mode = mode;
		String msg = "[ferrite/ore] mode=" + OreKernel.modeName(mode) + " (oracle 1/" + OreKernel.oracleRate + ")";
		sendFeedback(ctx, msg, true);
		Ferrite.LOGGER.info(msg);
		return Command.SINGLE_SUCCESS;
	}

	static int oreOracle(
			CommandContext<CommandSourceStack> ctx) {
		OreKernel.oracleRate = IntegerArgumentType.getInteger(ctx, "n");
		String msg = "[ferrite/ore] oracle 1/" + OreKernel.oracleRate + " (0 = off)";
		sendFeedback(ctx, msg, true);
		Ferrite.LOGGER.info(msg);
		return Command.SINGLE_SUCCESS;
	}

	static int oreReport(
			CommandContext<CommandSourceStack> ctx) {
		String msg = OreKernel.report();
		sendFeedback(ctx, msg, false);
		Ferrite.LOGGER.info(msg);
		return Command.SINGLE_SUCCESS;
	}

	static int oreReset(
			CommandContext<CommandSourceStack> ctx) {
		OreKernel.reset();
		String msg = "[ferrite/ore] counters reset";
		sendFeedback(ctx, msg, true);
		Ferrite.LOGGER.info(msg);
		return Command.SINGLE_SUCCESS;
	}

	static int rulesMode(
			CommandContext<CommandSourceStack> ctx, boolean on) {
		RuleCompiler.enabled = on;
		String msg = "[ferrite/rules] mode=" + (on ? "on" : "off") + " (oracle 1/" + RuleCompiler.oracleRate + ")";
		sendFeedback(ctx, msg, true);
		Ferrite.LOGGER.info(msg);
		return Command.SINGLE_SUCCESS;
	}

	static int rulesOracle(
			CommandContext<CommandSourceStack> ctx) {
		RuleCompiler.oracleRate = IntegerArgumentType.getInteger(ctx, "n");
		String msg = "[ferrite/rules] oracle 1/" + RuleCompiler.oracleRate + " chunks (0 = off)";
		sendFeedback(ctx, msg, true);
		Ferrite.LOGGER.info(msg);
		return Command.SINGLE_SUCCESS;
	}

	static int rulesReport(
			CommandContext<CommandSourceStack> ctx) {
		String msg = RuleCompiler.report();
		sendFeedback(ctx, msg, false);
		Ferrite.LOGGER.info(msg);
		return Command.SINGLE_SUCCESS;
	}

	static int rulesReset(
			CommandContext<CommandSourceStack> ctx) {
		RuleCompiler.reset();
		String msg = "[ferrite/rules] counters reset";
		sendFeedback(ctx, msg, true);
		Ferrite.LOGGER.info(msg);
		return Command.SINGLE_SUCCESS;
	}

	static int blendMode(
			CommandContext<CommandSourceStack> ctx, boolean on) {
		BlendScan.enabled = on;
		String msg = "[ferrite/blend] mode=" + (on ? "on" : "off") + " (oracle 1/" + BlendScan.oracleRate
				+ "; regions already scanned stay cached)";
		sendFeedback(ctx, msg, true);
		Ferrite.LOGGER.info(msg);
		return Command.SINGLE_SUCCESS;
	}

	static int blendOracle(
			CommandContext<CommandSourceStack> ctx) {
		BlendScan.oracleRate = IntegerArgumentType.getInteger(ctx, "n");
		String msg = "[ferrite/blend] oracle 1/" + BlendScan.oracleRate + " regions (0 = off)";
		sendFeedback(ctx, msg, true);
		Ferrite.LOGGER.info(msg);
		return Command.SINGLE_SUCCESS;
	}

	static int blendReport(
			CommandContext<CommandSourceStack> ctx) {
		String msg = BlendScan.report();
		sendFeedback(ctx, msg, false);
		Ferrite.LOGGER.info(msg);
		return Command.SINGLE_SUCCESS;
	}

	static int blendReset(
			CommandContext<CommandSourceStack> ctx) {
		BlendScan.reset();
		String msg = "[ferrite/blend] counters reset";
		sendFeedback(ctx, msg, true);
		Ferrite.LOGGER.info(msg);
		return Command.SINGLE_SUCCESS;
	}

	static int beardMode(CommandContext<CommandSourceStack> ctx, boolean on) {
		BeardRegions.enabled = on;
		String msg = "[ferrite/beard] mode=" + (on ? "on" : "off") + " (oracle 1/" + BeardRegions.oracleRate + ")";
		sendFeedback(ctx, msg, true);
		Ferrite.LOGGER.info(msg);
		return Command.SINGLE_SUCCESS;
	}

	static int beardOracle(CommandContext<CommandSourceStack> ctx) {
		BeardRegions.oracleRate = IntegerArgumentType.getInteger(ctx, "n");
		String msg = "[ferrite/beard] oracle 1/" + BeardRegions.oracleRate + " volumes (0 = off)";
		sendFeedback(ctx, msg, true);
		Ferrite.LOGGER.info(msg);
		return Command.SINGLE_SUCCESS;
	}

	static int beardReport(CommandContext<CommandSourceStack> ctx) {
		String msg = BeardRegions.report();
		sendFeedback(ctx, msg, false);
		Ferrite.LOGGER.info(msg);
		return Command.SINGLE_SUCCESS;
	}

	static int beardReset(CommandContext<CommandSourceStack> ctx) {
		BeardRegions.reset();
		String msg = "[ferrite/beard] counters reset";
		sendFeedback(ctx, msg, true);
		Ferrite.LOGGER.info(msg);
		return Command.SINGLE_SUCCESS;
	}

	static int cellFillMode(CommandContext<CommandSourceStack> ctx, boolean on) {
		CellFill.enabled = on && RustBridge.NATIVE_AVAILABLE;
		String msg = "[ferrite/cellfill] mode=" + (CellFill.enabled ? "on" : "off") + " (oracle 1/" + CellFill.oracleRate
				+ (on && !RustBridge.NATIVE_AVAILABLE ? ", native library not loaded" : "") + ")";
		sendFeedback(ctx, msg, true);
		Ferrite.LOGGER.info(msg);
		return Command.SINGLE_SUCCESS;
	}

	static int cellFillOracle(CommandContext<CommandSourceStack> ctx) {
		CellFill.oracleRate = IntegerArgumentType.getInteger(ctx, "n");
		String msg = "[ferrite/cellfill] oracle 1/" + CellFill.oracleRate + " fills (0 = off)";
		sendFeedback(ctx, msg, true);
		Ferrite.LOGGER.info(msg);
		return Command.SINGLE_SUCCESS;
	}

	static int cellFillReport(CommandContext<CommandSourceStack> ctx) {
		String msg = CellFill.report();
		sendFeedback(ctx, msg, false);
		Ferrite.LOGGER.info(msg);
		return Command.SINGLE_SUCCESS;
	}

	static int cellFillReset(CommandContext<CommandSourceStack> ctx) {
		CellFill.reset();
		String msg = "[ferrite/cellfill] counters reset";
		sendFeedback(ctx, msg, true);
		Ferrite.LOGGER.info(msg);
		return Command.SINGLE_SUCCESS;
	}
}
