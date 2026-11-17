package me.apika.apikaprobe.command;

import com.mojang.brigadier.Command;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.context.CommandContext;
import me.apika.apikaprobe.entity.CrammingDispatcher;
import me.apika.apikaprobe.bridge.Ferrite;
import me.apika.apikaprobe.RustBridge;
import me.apika.apikaprobe.redstone.FerriteWireConfig;
import me.apika.apikaprobe.redstone.RedstoneQueueBench;
import net.minecraft.commands.CommandSourceStack;

import static me.apika.apikaprobe.command.FerriteCommand.sendFeedback;

final class SimulationCommands {

	private SimulationCommands() {}


	/**
	 * Toggle Ferrite's batched mob-vs-mob cramming dispatcher. When OFF,
	 * the cancel mixin no-ops and vanilla LivingEntity.tickCramming runs
	 * unmodified — including vanilla cramming damage. Lets users A/B
	 * the perf claim ("stable TPS at 1000+ mobs") in their own world.
	 * Persisted via FerriteConfig (#13).
	 */
	static int enableCramming(CommandContext<CommandSourceStack> ctx) {
		CrammingDispatcher.ENABLED = true;
		me.apika.apikaprobe.config.FerriteConfig.set(
				me.apika.apikaprobe.config.FerriteConfig.KEY_CRAMMING, true, true);
		String msg = "[cramming] Ferrite cramming enabled — batched Rust path active (vanilla cramming damage NOT applied)";
		sendFeedback(ctx, msg, true);
		Ferrite.LOGGER.info(msg);
		return Command.SINGLE_SUCCESS;
	}

	static int disableCramming(CommandContext<CommandSourceStack> ctx) {
		CrammingDispatcher.ENABLED = false;
		me.apika.apikaprobe.config.FerriteConfig.set(
				me.apika.apikaprobe.config.FerriteConfig.KEY_CRAMMING, false, true);
		String msg = "[cramming] Ferrite cramming disabled — vanilla path active (cramming damage will fire per maxEntityCramming gamerule)";
		sendFeedback(ctx, msg, true);
		Ferrite.LOGGER.info(msg);
		return Command.SINGLE_SUCCESS;
	}

	static int statusCramming(CommandContext<CommandSourceStack> ctx) {
		String msg = String.format(
			"[cramming] ENABLED=%s native=%s  (watch [cramming-dispatch] in latest.log for batch counts)",
			CrammingDispatcher.ENABLED,
			RustBridge.NATIVE_AVAILABLE ? "available" : "MISSING");
		sendFeedback(ctx, msg, false);
		Ferrite.LOGGER.info(msg);
		return Command.SINGLE_SUCCESS;
	}

	static int enableHopper(CommandContext<CommandSourceStack> ctx) {
		me.apika.apikaprobe.monitor.HopperHintMonitor.USE_HINT = true;
		me.apika.apikaprobe.hopper.PerSlotFireConfig.ENABLE = true;
		me.apika.apikaprobe.hopper.HopperLaneRouteConfig.ENABLE = true;
		me.apika.apikaprobe.config.FerriteConfig.setString(
				me.apika.apikaprobe.config.FerriteConfig.KEY_HOPPER, "true");
		String msg = "[hopper] Ferrite hopper layer ENABLED (extract hint + per-slot fire + lane routing)";
		sendFeedback(ctx, msg, true);
		Ferrite.LOGGER.info(msg);
		return Command.SINGLE_SUCCESS;
	}

	static int disableHopper(CommandContext<CommandSourceStack> ctx) {
		me.apika.apikaprobe.monitor.HopperHintMonitor.USE_HINT = false;
		me.apika.apikaprobe.hopper.PerSlotFireConfig.ENABLE = false;
		me.apika.apikaprobe.hopper.HopperLaneRouteConfig.ENABLE = false;
		me.apika.apikaprobe.config.FerriteConfig.setString(
				me.apika.apikaprobe.config.FerriteConfig.KEY_HOPPER, "false");
		String msg = "[hopper] Ferrite hopper layer DISABLED, vanilla hopper paths active";
		sendFeedback(ctx, msg, true);
		Ferrite.LOGGER.info(msg);
		return Command.SINGLE_SUCCESS;
	}

	static int statusHopper(CommandContext<CommandSourceStack> ctx) {
		String msg = String.format(
			"[hopper] hint=%s perslot=%s lane=%s  (validate flags: hint=%s perslot=%s)",
			me.apika.apikaprobe.monitor.HopperHintMonitor.USE_HINT,
			me.apika.apikaprobe.hopper.PerSlotFireConfig.ENABLE,
			me.apika.apikaprobe.hopper.HopperLaneRouteConfig.ENABLE,
			me.apika.apikaprobe.monitor.HopperHintMonitor.VALIDATE,
			me.apika.apikaprobe.hopper.PerSlotFireConfig.VALIDATE);
		sendFeedback(ctx, msg, false);
		Ferrite.LOGGER.info(msg);
		return Command.SINGLE_SUCCESS;
	}

	/**
	 * Enables the Alternate-Current wire algorithm. Persisted via
	 * FerriteConfig (#13), so it survives server restarts.
	 */
	static int enableAc(CommandContext<CommandSourceStack> ctx) {
		FerriteWireConfig.ENABLED = true;
		me.apika.apikaprobe.config.FerriteConfig.set(
				me.apika.apikaprobe.config.FerriteConfig.KEY_REDSTONE_AC, true, false);
		sendFeedback(ctx, "[redstone] Alternate-Current wire algorithm enabled (persisted)", true);
		Ferrite.LOGGER.info("[redstone] AC wire algorithm enabled (via /ferrite, persisted)");
		return Command.SINGLE_SUCCESS;
	}

	static int disableAc(CommandContext<CommandSourceStack> ctx) {
		FerriteWireConfig.ENABLED = false;
		me.apika.apikaprobe.config.FerriteConfig.set(
				me.apika.apikaprobe.config.FerriteConfig.KEY_REDSTONE_AC, false, false);
		sendFeedback(ctx, "[redstone] Alternate-Current wire algorithm disabled (vanilla path)", true);
		Ferrite.LOGGER.info("[redstone] AC wire algorithm disabled (via /ferrite)");
		return Command.SINGLE_SUCCESS;
	}

	/**
	 * /ferrite redstone bench — Phase 1 of the AC Rust core port
	 * (docs/REDSTONE_PORT_PLAN.md). Micro-benchmarks the Rust priority
	 * queue against Ferrite's Java {@link me.apika.apikaprobe.redstone.PriorityQueue}
	 * on workloads of N = 100, 1000, 10000.
	 *
	 * <p>Gate question: does Rust beat Java by ≥2× on 1000+ nodes
	 * after JNI overhead is counted? If yes → Phase 2 is green-lit.
	 * If no → stop, document, AC-Java is good enough.
	 */
	/**
	 * /ferrite redstone bfs on — enables Phase 2 of the AC Rust core
	 * port. Cascades with ≥{@link FerriteWireConfig#RUST_BFS_MIN_NODES}
	 * wires run their power propagation in one batched JNI call to
	 * the Rust kernel instead of Java's queue-based loop. Java's
	 * emission path (block updates, shape updates) still runs unchanged.
	 *
	 * <p>Default off — enable explicitly after validating against
	 * vanilla in your world. Requires AC also enabled
	 * ({@code /ferrite redstone ac on}); the BFS path runs inside
	 * {@code FerriteRedstoneController}.
	 */
	static int enableBfs(CommandContext<CommandSourceStack> ctx) {
		if (!RustBridge.NATIVE_AVAILABLE) {
			sendFeedback(ctx, "Rust native unavailable — flag set but no batch will run.", false);
		}
		FerriteWireConfig.RUST_BFS = true;
		String msg = "[redstone] Rust BFS Phase 2 enabled (this session only)";
		sendFeedback(ctx, msg, true);
		Ferrite.LOGGER.info(msg);
		return Command.SINGLE_SUCCESS;
	}

	static int disableBfs(CommandContext<CommandSourceStack> ctx) {
		FerriteWireConfig.RUST_BFS = false;
		String msg = "[redstone] Rust BFS Phase 2 disabled (Java path)";
		sendFeedback(ctx, msg, true);
		Ferrite.LOGGER.info(msg);
		return Command.SINGLE_SUCCESS;
	}

	/**
	 * /ferrite redstone bfs-min &lt;n&gt; — set the minimum cascade size
	 * (in wires) at which the Rust BFS path activates. Default 32. Setting
	 * to 1 forces Rust on every cascade, useful for forcing per-bucket
	 * timing data on small cascades that the production gate would skip.
	 * Volatile, not persisted.
	 */
	static int setBfsMin(CommandContext<CommandSourceStack> ctx) {
		int n = IntegerArgumentType.getInteger(ctx, "n");
		FerriteWireConfig.RUST_BFS_MIN_NODES = n;
		String msg = "[redstone] bfs-min set to " + n + " (production default is 1)";
		sendFeedback(ctx, msg, true);
		Ferrite.LOGGER.info(msg);
		return Command.SINGLE_SUCCESS;
	}

	static int statusBfs(CommandContext<CommandSourceStack> ctx) {
		String msg = String.format(
			"[redstone] bfs RUST_BFS=%s minNodes=%d native=%s ac=%s",
			FerriteWireConfig.RUST_BFS,
			FerriteWireConfig.RUST_BFS_MIN_NODES,
			RustBridge.NATIVE_AVAILABLE ? "available" : "MISSING",
			FerriteWireConfig.ENABLED ? "on" : "off");
		sendFeedback(ctx, msg, false);
		Ferrite.LOGGER.info(msg);
		return Command.SINGLE_SUCCESS;
	}

	/**
	 * /ferrite redstone ac-rust on, enable the AC offer-based Rust
	 * propagation kernel for the current server session. Default OFF.
	 * When on AND a cascade is eligible, replaces both depowerNetwork
	 * and the per-cascade BFS relaxation with one offer-based Rust
	 * call that returns results in priority order. Java still does
	 * setBlockState + neighbor emission per result.
	 *
	 * <p>Requires AC also enabled ({@code /ferrite redstone ac on}).
	 * Falls back to BFS / Java if the AC kernel is unavailable or
	 * the cascade exceeds {@link RedstoneHandoff#MAX_NODES}.
	 */
	static int enableAcRust(CommandContext<CommandSourceStack> ctx) {
		if (!RustBridge.NATIVE_AVAILABLE) {
			sendFeedback(ctx, "Rust native unavailable, flag set but no batch will run.", false);
		}
		FerriteWireConfig.RUST_AC = true;
		String msg = "[redstone] Rust AC kernel enabled (this session only)";
		sendFeedback(ctx, msg, true);
		Ferrite.LOGGER.info(msg);
		return Command.SINGLE_SUCCESS;
	}

	static int disableAcRust(CommandContext<CommandSourceStack> ctx) {
		FerriteWireConfig.RUST_AC = false;
		String msg = "[redstone] Rust AC kernel disabled (back to BFS / Java)";
		sendFeedback(ctx, msg, true);
		Ferrite.LOGGER.info(msg);
		return Command.SINGLE_SUCCESS;
	}

	static int statusAcRust(CommandContext<CommandSourceStack> ctx) {
		String msg = String.format(
			"[redstone] ac-rust RUST_AC=%s native=%s ac=%s bfs=%s",
			FerriteWireConfig.RUST_AC,
			RustBridge.NATIVE_AVAILABLE ? "available" : "MISSING",
			FerriteWireConfig.ENABLED ? "on" : "off",
			FerriteWireConfig.RUST_BFS ? "on" : "off");
		sendFeedback(ctx, msg, false);
		Ferrite.LOGGER.info(msg);
		return Command.SINGLE_SUCCESS;
	}

	static int redstoneBench(CommandContext<CommandSourceStack> ctx) {
		int[] sizes = {100, 1000, 10000};
		sendFeedback(ctx, "[redstone-bench] running (see latest.log for full results)", false);
		Ferrite.LOGGER.info("[redstone-bench] Phase 1 priority queue bench — gate: Rust ≥2× Java at N≥1000");
		boolean gateMet = false;
		for (int n : sizes) {
			RedstoneQueueBench.Result r = RedstoneQueueBench.run(n);
			String line = String.format(
				"[redstone-bench] N=%d  java=%.3f ms  rust=%.3f ms  ratio=%.2fx  %s",
				r.n(), r.javaMedianMs(), r.rustMedianMs(), r.ratio(),
				r.rustWins2x() ? "✓ Rust wins ≥2×" : "· below 2× gate");
			sendFeedback(ctx, line, false);
			Ferrite.LOGGER.info(line);
			if (n >= 1000 && r.rustWins2x()) {
				gateMet = true;
			}
		}
		String verdict = gateMet
			? "[redstone-bench] VERDICT: gate met on 1000+ nodes → Phase 2 green-lit"
			: "[redstone-bench] VERDICT: gate not met on 1000+ nodes → STOP, AC-Java is good enough";
		sendFeedback(ctx, verdict, false);
		Ferrite.LOGGER.info(verdict);
		return Command.SINGLE_SUCCESS;
	}

	static int statusAc(CommandContext<CommandSourceStack> ctx) {
		String msg = String.format(
				"[redstone] ac ENABLED=%s update-order=%s  (watch latest.log for [redstone] phase numbers every 5s)",
				FerriteWireConfig.ENABLED,
				FerriteWireConfig.UPDATE_ORDER.id());
		sendFeedback(ctx, msg, false);
		Ferrite.LOGGER.info(msg);
		return Command.SINGLE_SUCCESS;
	}
}
