package me.apika.apikaprobe.command;

import java.nio.charset.StandardCharsets;
import com.mojang.brigadier.Command;
import com.mojang.brigadier.context.CommandContext;
import me.apika.apikaprobe.bridge.Ferrite;
import me.apika.apikaprobe.surface.CompiledRuleTree;
import me.apika.apikaprobe.surface.SurfaceDispatcher;
import me.apika.apikaprobe.surface.SurfaceRuleAccess;
import me.apika.apikaprobe.surface.SurfaceRuleCompiler;
import me.apika.apikaprobe.surface.SurfaceBatchHandoff;
import me.apika.apikaprobe.surface.SurfaceRuleDisassembler;
import me.apika.apikaprobe.surface.ColumnContext;
import me.apika.apikaprobe.surface.SurfaceRuleEvaluator;
import me.apika.apikaprobe.surface.SurfaceValidator;
import net.minecraft.commands.CommandSourceStack;

import static me.apika.apikaprobe.command.FerriteCommand.sendFeedback;

final class SurfaceCommands {

	private SurfaceCommands() {}


	/**
	 * /ferrite surface compile — extract the active world's surface
	 * rule, compile it through {@link SurfaceRuleCompiler}, and report
	 * opcode count, byte length, and fallback verdict. The fallback
	 * verdict is the headline number — until every condition node in
	 * the default tree has operand extraction, this will be true.
	 */
	static int surfaceCompile(CommandContext<CommandSourceStack> ctx) {
		SurfaceRuleAccess.Result extracted = SurfaceRuleAccess.extract(ctx.getSource().getLevel());
		if (!extracted.ok()) {
			String msg = "[surface] compile failed: " + extracted.error();
			sendFeedback(ctx, msg, false);
			Ferrite.LOGGER.warn(msg);
			return 0;
		}
		CompiledRuleTree tree = SurfaceRuleCompiler.compile(extracted.surfaceRule());
		String msg = String.format(
			"[surface] compiled: opcodes=%d bytes=%d blockstates=%d biomeSets=%d noiseChannels=%d hasFallback=%s generator=%s",
			tree.opcodeCount(),
			tree.bytecode().length,
			tree.blockstateTable().length,
			tree.biomeSetTable().length,
			tree.noiseChannelTable().length,
			tree.hasFallback(),
			extracted.generatorClass());
		sendFeedback(ctx, msg, false);
		Ferrite.LOGGER.info(msg);
		return Command.SINGLE_SUCCESS;
	}

	/**
	 * /ferrite surface stats — walks the active world's surface rule
	 * tree and reports a count per node simple-name. Unknown nodes
	 * appear as "_UNKNOWN:Foo" entries — those are what the operand
	 * extractor pass needs to handle next. Answers spec open-item #1.
	 */
	static int surfaceStats(CommandContext<CommandSourceStack> ctx) {
		SurfaceRuleAccess.Result extracted = SurfaceRuleAccess.extract(ctx.getSource().getLevel());
		if (!extracted.ok()) {
			String msg = "[surface] stats failed: " + extracted.error();
			sendFeedback(ctx, msg, false);
			Ferrite.LOGGER.warn(msg);
			return 0;
		}
		java.util.Map<String, Integer> stats = SurfaceRuleCompiler.collectStats(extracted.surfaceRule());
		int total = stats.values().stream().mapToInt(Integer::intValue).sum();
		long unknown = stats.keySet().stream().filter(k -> k.startsWith("_UNKNOWN:")).count();
		String summary = String.format(
			"[surface] stats: %d total nodes, %d distinct types, %d unknown types",
			total, stats.size(), unknown);
		sendFeedback(ctx, summary, false);
		Ferrite.LOGGER.info(summary);
		// Per-type breakdown — log only (chat would spam)
		Ferrite.LOGGER.info("[surface] node type counts:");
		stats.forEach((name, count) -> Ferrite.LOGGER.info("[surface]   {} = {}", name, count));
		sendFeedback(ctx, "[surface] full breakdown in latest.log under [surface]", false);
		return Command.SINGLE_SUCCESS;
	}

	/**
	 * /ferrite surface validate — compile the active world's surface
	 * rule and install it as the validator's active tree. The mixin
	 * picks up subsequent tryApply calls and diffs against vanilla.
	 * Mismatches log to [surface-validate]; rate-limited to first 50.
	 */
	/**
	 * Toggle the surface-rule dispatch swap. When ON, the validator
	 * mixin's tryApply redirect routes through Ferrite's bytecode
	 * evaluator instead of vanilla's MaterialRule tree walk; eval-
	 * returns-null falls through to vanilla as a safety net. Requires
	 * a compiled tree installed first via /ferrite surface validate.
	 *
	 * <p>Watch [surface-phase] in latest.log for the per-phase timing
	 * delta (the tryApply slot specifically) when toggling on/off.
	 * That's the perf signal for whether the bytecode evaluator beats
	 * vanilla's tree walk on the same workload.
	 */
	static int enableSurfaceDispatch(CommandContext<CommandSourceStack> ctx) {
		SurfaceDispatcher.ENABLED = true;
		String msg = SurfaceValidator.isEnabled()
				? "[surface-dispatch] enabled — tryApply now routes through bytecode evaluator (validator tree present)"
				: "[surface-dispatch] enabled BUT no tree installed — run /ferrite surface validate first or all calls fall through to vanilla";
		sendFeedback(ctx, msg, true);
		Ferrite.LOGGER.info(msg);
		return Command.SINGLE_SUCCESS;
	}

	static int disableSurfaceDispatch(CommandContext<CommandSourceStack> ctx) {
		SurfaceDispatcher.ENABLED = false;
		String msg = "[surface-dispatch] disabled — tryApply runs vanilla (validator behavior restored if /ferrite surface validate is on)";
		sendFeedback(ctx, msg, true);
		Ferrite.LOGGER.info(msg);
		return Command.SINGLE_SUCCESS;
	}

	static int statusSurfaceDispatch(CommandContext<CommandSourceStack> ctx) {
		String msg = String.format(
			"[surface-dispatch] ENABLED=%s treeInstalled=%s  (watch [surface-phase] tryApply slot for perf delta)",
			SurfaceDispatcher.ENABLED, SurfaceValidator.isEnabled());
		sendFeedback(ctx, msg, false);
		Ferrite.LOGGER.info(msg);
		return Command.SINGLE_SUCCESS;
	}

	static int heightmapParityOn(CommandContext<CommandSourceStack> ctx) {
		me.apika.apikaprobe.surface.SurfaceHeightmapValidator.ENABLED = true;
		String msg = "[surface-heightmap-parity] ENABLED — diffing path-A (vanilla per-write trackUpdate) vs path-B (per-column batched) per chunk; requires /ferrite surface dispatch on";
		sendFeedback(ctx, msg, true);
		Ferrite.LOGGER.info(msg);
		return Command.SINGLE_SUCCESS;
	}

	static int heightmapParityOff(CommandContext<CommandSourceStack> ctx) {
		me.apika.apikaprobe.surface.SurfaceHeightmapValidator.ENABLED = false;
		String msg = "[surface-heightmap-parity] disabled";
		sendFeedback(ctx, msg, true);
		Ferrite.LOGGER.info(msg);
		return Command.SINGLE_SUCCESS;
	}

	static int heightmapParityStats(CommandContext<CommandSourceStack> ctx) {
		String msg = me.apika.apikaprobe.surface.SurfaceHeightmapValidator.statsLine();
		sendFeedback(ctx, msg, false);
		Ferrite.LOGGER.info(msg);
		return Command.SINGLE_SUCCESS;
	}

	static int heightmapParityReset(CommandContext<CommandSourceStack> ctx) {
		me.apika.apikaprobe.surface.SurfaceHeightmapValidator.resetCounters();
		String msg = "[surface-heightmap-parity] counters reset";
		sendFeedback(ctx, msg, true);
		Ferrite.LOGGER.info(msg);
		return Command.SINGLE_SUCCESS;
	}

	static int surfaceValidate(CommandContext<CommandSourceStack> ctx) {
		SurfaceRuleAccess.Result extracted = SurfaceRuleAccess.extract(ctx.getSource().getLevel());
		if (!extracted.ok()) {
			String msg = "[surface-validate] install failed: " + extracted.error();
			sendFeedback(ctx, msg, false);
			Ferrite.LOGGER.warn(msg);
			return 0;
		}
		CompiledRuleTree tree = SurfaceRuleCompiler.compile(extracted.surfaceRule());
		SurfaceValidator.install(tree);
		String msg = String.format(
			"[surface-validate] enabled (bytes=%d hasFallback=%s) — load chunks to generate samples",
			tree.bytecode().length, tree.hasFallback());
		sendFeedback(ctx, msg, false);
		Ferrite.LOGGER.info(msg);
		return Command.SINGLE_SUCCESS;
	}

	static int surfaceValidateOff(CommandContext<CommandSourceStack> ctx) {
		String finalStats = SurfaceValidator.statsLine();
		SurfaceValidator.uninstall();
		sendFeedback(ctx, "[surface-validate] disabled — final stats: " + finalStats, false);
		return Command.SINGLE_SUCCESS;
	}

	/**
	 * /ferrite surface batch-test — exercises the batch JNI path against
	 * the per-call path on synthetic columns and reports agreement.
	 *
	 * <p>Generates N=256 synthetic ColumnContexts with varied inputs (Y,
	 * runDepth, biome rotated through all biome-set-pool entries),
	 * evaluates each via {@link SurfaceRuleEvaluator#evaluateViaRust}
	 * (per-call) AND via {@link SurfaceBatchHandoff} (one batched call),
	 * then asserts blockstate IDs match column-for-column.
	 *
	 * <p>This is the correctness gate before swapping the dispatcher to
	 * batched mode — if per-call ≡ batched on synthetic input, the
	 * batched path is safe to use against real chunks.
	 */
	static int surfaceBatchTest(CommandContext<CommandSourceStack> ctx) {
		SurfaceRuleAccess.Result extracted = SurfaceRuleAccess.extract(ctx.getSource().getLevel());
		if (!extracted.ok()) {
			sendFeedback(ctx, "[surface-batch] extract failed: " + extracted.error(), false);
			return 0;
		}
		CompiledRuleTree tree = SurfaceRuleCompiler.compile(extracted.surfaceRule());
		final int N = 256;
		// Synthetic context generator. Vary inputs to exercise different
		// branches: Y across full overworld range, runDepth bouncing,
		// biome name rotated through one of the entries in each pool set
		// (so we hit a real biome match rather than always "unknown").
		java.util.List<String>[] biomePool = tree.biomeSetTable();
		String[] sampledBiomes = new String[N];
		for (int i = 0; i < N; i++) {
			if (biomePool.length == 0) { sampledBiomes[i] = "unknown"; continue; }
			java.util.List<String> entry = biomePool[i % biomePool.length];
			sampledBiomes[i] = entry.isEmpty() ? "unknown" : entry.get(0);
		}

		ColumnContext[] inputs = new ColumnContext[N];
		double[] zeroNoise = new double[tree.noiseChannelTable().length];
		for (int i = 0; i < N; i++) {
			int blockY = -64 + (i % 384);                  // sweep full overworld Y range
			int runDepth = (i * 7) % 60 - 30;              // -30..29
			int sda = (i * 3) % 12;                        // 0..11
			int sdb = (i * 5) % 12;                        // 0..11
			inputs[i] = new ColumnContext(
					sampledBiomes[i], blockY, runDepth, sda, sdb,
					i % 80,                                 // fluidHeight 0..79
					(i & 1) != 0, (i & 2) != 0,             // isCold/isSteep alternating
					i % 100,                                // surfaceHeight 0..99
					((i % 21) - 10) / 10.0,                 // secondaryDepth -1.0..0.95
					zeroNoise);
		}

		// Per-call results.
		Object[] perCall = new Object[N];
		for (int i = 0; i < N; i++) {
			perCall[i] = SurfaceRuleEvaluator.evaluateViaRust(tree, inputs[i]);
		}

		// Batched results.
		SurfaceBatchHandoff handoff = new SurfaceBatchHandoff();
		handoff.setTree(tree);
		handoff.beginBatch(N);
		for (int i = 0; i < N; i++) {
			handoff.packColumn(i, inputs[i]);
		}
		long t0 = System.nanoTime();
		handoff.dispatch();
		long batchNanos = System.nanoTime() - t0;

		Object[] batched = new Object[N];
		for (int i = 0; i < N; i++) {
			batched[i] = handoff.readResult(i);
		}

		// Diff.
		int agree = 0;
		int divergeFirst = -1;
		for (int i = 0; i < N; i++) {
			boolean same = java.util.Objects.equals(
					perCall[i] == null ? null : perCall[i].toString(),
					batched[i] == null ? null : batched[i].toString());
			if (same) agree++;
			else if (divergeFirst < 0) divergeFirst = i;
		}

		String msg = String.format(
				"[surface-batch] N=%d agree=%d/%d batchDispatch=%.3f ms/N=%.0f ns per col",
				N, agree, N, batchNanos / 1_000_000.0, (double) batchNanos / N);
		sendFeedback(ctx, msg, false);
		Ferrite.LOGGER.info(msg);
		if (divergeFirst >= 0) {
			ColumnContext c = inputs[divergeFirst];
			String dmsg = String.format(
					"[surface-batch] first divergence at col %d: perCall=%s batched=%s (Y=%d runDepth=%d biome=%s)",
					divergeFirst,
					perCall[divergeFirst] == null ? "null" : perCall[divergeFirst].toString(),
					batched[divergeFirst] == null ? "null" : batched[divergeFirst].toString(),
					c.blockY(), c.runDepth(), c.biomeName());
			sendFeedback(ctx, dmsg, false);
			Ferrite.LOGGER.warn(dmsg);
		}
		return Command.SINGLE_SUCCESS;
	}

	/**
	 * /ferrite surface trace-next — arms a one-shot flag in the validator.
	 * The next mismatch the validator sees gets a full opcode trace dump
	 * to {@code [surface-validate]} log lines, then the flag clears
	 * itself. Workflow: arm, teleport into a chunk-gen-active area, hit
	 * a mismatch, read the trace from latest.log to pinpoint which
	 * condition diverged.
	 */
	/**
	 * /ferrite surface dump-biomes — compiles the active world's surface
	 * rule and dumps the entire biome-set-pool table to the [surface]
	 * log. Each entry shows the pool ID and the full list of biome
	 * names in that set. Lets us verify whether a given biome (e.g.
	 * warm_ocean) is actually present in the sets it should be in.
	 */
	/**
	 * /ferrite surface dump — disassembles the active world's compiled
	 * surface rule bytecode and writes it to {@code run/surface-dump.txt}
	 * (full ~3800 lines won't fit in chat). Each opcode line shows IP,
	 * mnemonic, immediates, and a brief decode (e.g. biome set contents
	 * for OP_BIOME, channel name for OP_NOISE_THRESH, then/else targets
	 * for OP_IF_ELSE).
	 *
	 * <p>Companion to /ferrite surface trace-next: trace identifies
	 * which IP range the eval skipped; dump reveals what's at those IPs
	 * so we can map "ip 58-429" to the rule structure that should fire
	 * but didn't.
	 */
	static int surfaceDump(CommandContext<CommandSourceStack> ctx) {
		SurfaceRuleAccess.Result extracted = SurfaceRuleAccess.extract(ctx.getSource().getLevel());
		if (!extracted.ok()) {
			sendFeedback(ctx, "[surface-dump] extract failed: " + extracted.error(), false);
			return 0;
		}
		CompiledRuleTree tree = SurfaceRuleCompiler.compile(extracted.surfaceRule());
		java.util.List<String> lines = SurfaceRuleDisassembler.disassemble(tree);
		java.nio.file.Path out = java.nio.file.Paths.get("surface-dump.txt").toAbsolutePath();
		try {
			java.nio.file.Files.write(out, lines, java.nio.charset.StandardCharsets.UTF_8);
		} catch (java.io.IOException e) {
			String msg = "[surface-dump] write failed: " + e.getMessage();
			sendFeedback(ctx, msg, false);
			Ferrite.LOGGER.warn(msg);
			return 0;
		}
		String msg = String.format(
			"[surface-dump] wrote %d lines (%d bytecode) to %s",
			lines.size(), tree.bytecode().length, out);
		sendFeedback(ctx, msg, false);
		Ferrite.LOGGER.info(msg);
		return Command.SINGLE_SUCCESS;
	}

	static int surfaceDumpBiomes(CommandContext<CommandSourceStack> ctx) {
		SurfaceRuleAccess.Result extracted = SurfaceRuleAccess.extract(ctx.getSource().getLevel());
		if (!extracted.ok()) {
			sendFeedback(ctx, "[surface-dump] extract failed: " + extracted.error(), false);
			return 0;
		}
		CompiledRuleTree tree = SurfaceRuleCompiler.compile(extracted.surfaceRule());
		java.util.List<String>[] table = tree.biomeSetTable();
		String summary = String.format("[surface-dump] biome set pool: %d entries", table.length);
		sendFeedback(ctx, summary, false);
		Ferrite.LOGGER.info(summary);
		for (int i = 0; i < table.length; i++) {
			java.util.List<String> entry = table[i];
			Ferrite.LOGGER.info("[surface-dump]   set #{} ({} biomes): {}", i, entry.size(), entry);
		}
		sendFeedback(ctx, "[surface-dump] full breakdown in latest.log under [surface-dump]", false);
		return Command.SINGLE_SUCCESS;
	}

	static int surfaceTraceNext(CommandContext<CommandSourceStack> ctx) {
		if (!SurfaceValidator.isEnabled()) {
			sendFeedback(ctx, "[surface-validate] not enabled — run /ferrite surface validate first", false);
			return 0;
		}
		SurfaceValidator.traceNextMismatch = true;
		String msg = "[surface-validate] armed: next mismatch will dump full opcode trace to latest.log";
		sendFeedback(ctx, msg, false);
		Ferrite.LOGGER.info(msg);
		return Command.SINGLE_SUCCESS;
	}

	static int surfaceValidateStats(CommandContext<CommandSourceStack> ctx) {
		String line = SurfaceValidator.statsLine();
		sendFeedback(ctx, line, false);
		Ferrite.LOGGER.info(line);
		return Command.SINGLE_SUCCESS;
	}

	// Bulk density ports are gated out until the 26.3 DF port lands.
	// 26.3 build: these toggles have no hook, so say so instead of flipping a dead flag.
	static int surfaceGated(CommandContext<CommandSourceStack> ctx) {
		sendFeedback(ctx, "[surface-dispatch] inactive on 26.x: the dispatcher lost its hooks in the 26.1 port (efae14b); vanilla surface rules run", false);
		return Command.SINGLE_SUCCESS;
	}
}
