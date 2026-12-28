package me.apika.apikaprobe.command;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.context.CommandContext;

import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;

import me.apika.apikaprobe.RustBridge;
import me.apika.apikaprobe.worldgen.OreKernel;

import net.minecraft.commands.Commands;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.network.chat.Component;

/**
 * /ferrite command — runtime toggles for Ferrite's optional paths.
 *
 * Current surface:
 *   /ferrite redstone rust on     — route wire cascades through Rust BFS
 *   /ferrite redstone rust off    — back to vanilla cascade
 *   /ferrite redstone rust status — report current flag + native availability
 *
 *   /ferrite redstone ac on       — route wire cascades through the
 *                                   Alternate-Current-derived Java algorithm
 *   /ferrite redstone ac off      — back to vanilla cascade
 *   /ferrite redstone ac status   — report current flag + update order
 *
 * rust and ac are independent: rust takes effect via the per-cascade
 * Rust BFS mixin, ac takes effect via FerriteRedstoneController.
 * Don't enable both at the same time — the Rust path expects to see
 * DefaultRedstoneWireEvaluator's behavior underneath, not AC's.
 *
 * All subcommands require op-level 2. Logs to both the command feedback
 * channel (visible in chat) and the [ferrite] logger (visible in
 * latest.log alongside the phase monitor lines) so comparative runs
 * are easy to correlate after the fact.
 */
public final class FerriteCommand {

	private FerriteCommand() {}

	public static void register() {
		CommandRegistrationCallback.EVENT.register(
				(dispatcher, registryAccess, environment) -> registerRoot(dispatcher));
	}

	private static void registerRoot(CommandDispatcher<CommandSourceStack> dispatcher) {
		dispatcher.register(Commands.literal("ferrite")
				.requires(Commands.hasPermission(Commands.LEVEL_GAMEMASTERS))
				.then(Commands.literal("cramming")
						.then(Commands.literal("on").executes(SimulationCommands::enableCramming))
						.then(Commands.literal("off").executes(SimulationCommands::disableCramming))
						.then(Commands.literal("status").executes(SimulationCommands::statusCramming)))
				.then(Commands.literal("redstone")
						.then(Commands.literal("ac")
								.then(Commands.literal("on").executes(SimulationCommands::enableAc))
								.then(Commands.literal("off").executes(SimulationCommands::disableAc))
								.then(Commands.literal("status").executes(SimulationCommands::statusAc)))
						.then(Commands.literal("bench").executes(SimulationCommands::redstoneBench))
						.then(Commands.literal("bfs")
								.then(Commands.literal("on").executes(SimulationCommands::enableBfs))
								.then(Commands.literal("off").executes(SimulationCommands::disableBfs))
								.then(Commands.literal("status").executes(SimulationCommands::statusBfs)))
						.then(Commands.literal("ac-rust")
								.then(Commands.literal("on").executes(SimulationCommands::enableAcRust))
								.then(Commands.literal("off").executes(SimulationCommands::disableAcRust))
								.then(Commands.literal("status").executes(SimulationCommands::statusAcRust)))
						.then(Commands.literal("bfs-min")
								.then(Commands.argument("n", IntegerArgumentType.integer(1, 4096))
										.executes(SimulationCommands::setBfsMin))))
				.then(Commands.literal("ffm")
						.then(Commands.literal("bench").executes(ProbeCommands::ffmBench)))
				.then(Commands.literal("worldgen")
						.then(Commands.literal("status").executes(WorldgenCommands::worldgenStatus))
						.then(Commands.literal("sample")
								.then(Commands.argument("name", StringArgumentType.greedyString())
										.executes(WorldgenCommands::worldgenSample)))
						.then(Commands.literal("validate")
								.executes(ctx -> WorldgenCommands.worldgenValidate(ctx, 100))
								.then(Commands.argument("samples", IntegerArgumentType.integer(1, 100000))
										.executes(ctx -> WorldgenCommands.worldgenValidate(ctx,
												IntegerArgumentType.getInteger(ctx, "samples"))))))
				.then(Commands.literal("density")
						.then(Commands.literal("validate")
								.executes(ctx -> WorldgenCommands.densityValidate(ctx, 200))
								.then(Commands.argument("samples", IntegerArgumentType.integer(1, 100000))
										.executes(ctx -> WorldgenCommands.densityValidate(ctx,
												IntegerArgumentType.getInteger(ctx, "samples")))))
						.then(Commands.literal("sample")
								.then(Commands.argument("name", StringArgumentType.greedyString())
										.executes(WorldgenCommands::densitySample)))
						.then(Commands.literal("dump")
								.then(Commands.argument("name", StringArgumentType.greedyString())
										.executes(WorldgenCommands::densityDump)))
						.then(Commands.literal("bench-region")
								.executes(WorldgenCommands::densityBenchRegion))
						.then(Commands.literal("bench-buffer")
								.executes(WorldgenCommands::densityBenchBuffer))
						.then(Commands.literal("kernel")
								.executes(WorldgenCommands::densityKernel)))
				.then(Commands.literal("biome")
						.then(Commands.literal("validate")
								.executes(ctx -> WorldgenCommands.biomeValidate(ctx, 1000))
								.then(Commands.argument("samples", IntegerArgumentType.integer(1, 1000000))
										.executes(ctx -> WorldgenCommands.biomeValidate(ctx,
												IntegerArgumentType.getInteger(ctx, "samples")))))
						.then(Commands.literal("at")
								.executes(WorldgenCommands::biomeAtPlayer)
								.then(Commands.argument("x", IntegerArgumentType.integer())
										.then(Commands.argument("y", IntegerArgumentType.integer())
												.then(Commands.argument("z", IntegerArgumentType.integer())
														.executes(WorldgenCommands::biomeAtCoords)))))
						.then(Commands.literal("chunk")
								.then(Commands.argument("cx", IntegerArgumentType.integer())
										.then(Commands.argument("cz", IntegerArgumentType.integer())
												.executes(WorldgenCommands::biomeAtChunk))))
						.then(Commands.literal("actual")
								.then(Commands.argument("x", IntegerArgumentType.integer())
										.then(Commands.argument("y", IntegerArgumentType.integer())
												.then(Commands.argument("z", IntegerArgumentType.integer())
														.executes(WorldgenCommands::biomeActual)))))
						.then(Commands.literal("compare")
								.then(Commands.argument("x", IntegerArgumentType.integer())
										.then(Commands.argument("y", IntegerArgumentType.integer())
												.then(Commands.argument("z", IntegerArgumentType.integer())
														.executes(WorldgenCommands::biomeCompare)))))
						.then(Commands.literal("rust")
								.executes(WorldgenCommands::biomeRustAtPlayer)
								.then(Commands.argument("x", IntegerArgumentType.integer())
										.then(Commands.argument("y", IntegerArgumentType.integer())
												.then(Commands.argument("z", IntegerArgumentType.integer())
														.executes(WorldgenCommands::biomeRustAtCoords)))))
						.then(Commands.literal("predict")
								.executes(ctx -> WorldgenCommands.biomePredict(ctx, 256))
								.then(Commands.argument("radius", IntegerArgumentType.integer(16, 8192))
										.executes(ctx -> WorldgenCommands.biomePredict(ctx,
												IntegerArgumentType.getInteger(ctx, "radius")))))
						.then(Commands.literal("route")
								.then(Commands.literal("on").executes(WorldgenCommands::biomeRouteGated))
								.then(Commands.literal("off").executes(WorldgenCommands::biomeRouteGated))
								.then(Commands.literal("status").executes(WorldgenCommands::biomeRouteGated))))
				.then(Commands.literal("prewarm")
						.then(Commands.literal("on").executes(WorldgenCommands::prewarmOn))
						.then(Commands.literal("off").executes(WorldgenCommands::prewarmOff))
						.then(Commands.literal("status").executes(WorldgenCommands::prewarmStatus))
						.then(Commands.literal("clear").executes(WorldgenCommands::prewarmClear)))
				.then(Commands.literal("ore")
						.then(Commands.literal("off").executes(ctx -> WorldgenCommands.oreMode(ctx, OreKernel.OFF)))
						.then(Commands.literal("scan").executes(ctx -> WorldgenCommands.oreMode(ctx, OreKernel.SCAN)))
						.then(Commands.literal("full").executes(ctx -> WorldgenCommands.oreMode(ctx, OreKernel.FULL)))
						.then(Commands.literal("oracle")
								.then(Commands.argument("n", IntegerArgumentType.integer(0, 1000000))
										.executes(WorldgenCommands::oreOracle)))
						.then(Commands.literal("report").executes(WorldgenCommands::oreReport))
						.then(Commands.literal("reset").executes(WorldgenCommands::oreReset)))
				.then(Commands.literal("rules")
						.then(Commands.literal("on").executes(ctx -> WorldgenCommands.rulesMode(ctx, true)))
						.then(Commands.literal("off").executes(ctx -> WorldgenCommands.rulesMode(ctx, false)))
						.then(Commands.literal("oracle")
								.then(Commands.argument("n", IntegerArgumentType.integer(0, 1000000))
										.executes(WorldgenCommands::rulesOracle)))
						.then(Commands.literal("report").executes(WorldgenCommands::rulesReport))
						.then(Commands.literal("reset").executes(WorldgenCommands::rulesReset)))
				.then(Commands.literal("blend")
						.then(Commands.literal("on").executes(ctx -> WorldgenCommands.blendMode(ctx, true)))
						.then(Commands.literal("off").executes(ctx -> WorldgenCommands.blendMode(ctx, false)))
						.then(Commands.literal("oracle")
								.then(Commands.argument("n", IntegerArgumentType.integer(0, 1000000))
										.executes(WorldgenCommands::blendOracle)))
						.then(Commands.literal("report").executes(WorldgenCommands::blendReport))
						.then(Commands.literal("reset").executes(WorldgenCommands::blendReset)))
				.then(Commands.literal("beard")
						.then(Commands.literal("on").executes(ctx -> WorldgenCommands.beardMode(ctx, true)))
						.then(Commands.literal("off").executes(ctx -> WorldgenCommands.beardMode(ctx, false)))
						.then(Commands.literal("oracle")
								.then(Commands.argument("n", IntegerArgumentType.integer(0, 1000000))
										.executes(WorldgenCommands::beardOracle)))
						.then(Commands.literal("report").executes(WorldgenCommands::beardReport))
						.then(Commands.literal("reset").executes(WorldgenCommands::beardReset)))
				.then(Commands.literal("cellfill")
						.then(Commands.literal("on").executes(ctx -> WorldgenCommands.cellFillMode(ctx, true)))
						.then(Commands.literal("off").executes(ctx -> WorldgenCommands.cellFillMode(ctx, false)))
						.then(Commands.literal("oracle")
								.then(Commands.argument("n", IntegerArgumentType.integer(0, 1000000))
										.executes(WorldgenCommands::cellFillOracle)))
						.then(Commands.literal("report").executes(WorldgenCommands::cellFillReport))
						.then(Commands.literal("reset").executes(WorldgenCommands::cellFillReset)))
				.then(Commands.literal("chunkforce")
						.then(Commands.literal("on").executes(ChunkCommands::chunkForceOn))
						.then(Commands.literal("off").executes(ChunkCommands::chunkForceOff))
						.then(Commands.literal("status").executes(ChunkCommands::chunkForceStatus))
						.then(Commands.literal("auto")
								.then(Commands.literal("on").executes(ChunkCommands::chunkForceAutoOn))
								.then(Commands.literal("off").executes(ChunkCommands::chunkForceAutoOff))))
				.then(Commands.literal("arrival")
						.then(Commands.literal("on").executes(ChunkCommands::arrivalOn))
						.then(Commands.literal("off").executes(ChunkCommands::arrivalOff))
						.then(Commands.literal("status").executes(ChunkCommands::arrivalStatus))
						.then(Commands.literal("bench")
								.then(Commands.literal("stop").executes(ChunkCommands::arrivalBenchStop))
								.then(Commands.argument("blocksPerSec", IntegerArgumentType.integer(5, 300))
										.then(Commands.argument("seconds", IntegerArgumentType.integer(5, 600))
												.executes(ChunkCommands::arrivalBenchStart))))
						.then(Commands.literal("suite")
								.then(Commands.argument("blocksPerSec", IntegerArgumentType.integer(5, 300))
										.then(Commands.argument("seconds", IntegerArgumentType.integer(5, 600))
												.then(Commands.argument("runsPerArm", IntegerArgumentType.integer(1, 10))
														.executes(ChunkCommands::arrivalSuiteStart))))))
				.then(Commands.literal("pregen")
						.then(Commands.argument("radius", IntegerArgumentType.integer(1, 500))
								.executes(ChunkCommands::pregenStart))
						.then(Commands.literal("at")
								.then(Commands.argument("cx", IntegerArgumentType.integer())
										.then(Commands.argument("cz", IntegerArgumentType.integer())
												.then(Commands.argument("radius", IntegerArgumentType.integer(1, 500))
														.executes(ChunkCommands::pregenStartAt)))))
						.then(Commands.literal("cancel").executes(ChunkCommands::pregenCancel))
						.then(Commands.literal("status").executes(ChunkCommands::pregenStatus))
						.then(Commands.literal("inflight")
								.then(Commands.argument("n", IntegerArgumentType.integer(1, 1000))
										.executes(ChunkCommands::pregenInflight)))
						.then(Commands.literal("order")
								.then(Commands.argument("order", StringArgumentType.word())
										.executes(ChunkCommands::pregenOrder))))
				.then(Commands.literal("noise")
						.then(Commands.literal("kernel")
								.then(Commands.literal("on").executes(ctx -> WorldgenCommands.noiseKernelMode(ctx, true)))
								.then(Commands.literal("off").executes(ctx -> WorldgenCommands.noiseKernelMode(ctx, false)))
								.then(Commands.literal("oracle")
										.then(Commands.argument("n", IntegerArgumentType.integer(0, 1000000))
												.executes(WorldgenCommands::noiseKernelOracle)))
								.then(Commands.literal("report").executes(WorldgenCommands::noiseKernelReport))
								.then(Commands.literal("reset").executes(WorldgenCommands::noiseKernelReset)))
						.then(Commands.literal("rust")
								.then(Commands.literal("on").executes(WorldgenCommands::noiseRustGated))
								.then(Commands.literal("off").executes(WorldgenCommands::noiseRustGated))
								.then(Commands.literal("status").executes(WorldgenCommands::noiseRustGated))
								.then(Commands.literal("diag").executes(WorldgenCommands::noiseRustGated))
								.then(Commands.literal("reset").executes(WorldgenCommands::noiseRustGated))))
				.then(Commands.literal("surface")
						.then(Commands.literal("compile").executes(SurfaceCommands::surfaceCompile))
						.then(Commands.literal("stats").executes(SurfaceCommands::surfaceStats))
						.then(Commands.literal("validate").executes(SurfaceCommands::surfaceValidate))
						.then(Commands.literal("validate-off").executes(SurfaceCommands::surfaceValidateOff))
						.then(Commands.literal("validate-stats").executes(SurfaceCommands::surfaceValidateStats))
						.then(Commands.literal("batch-test").executes(SurfaceCommands::surfaceBatchTest))
						.then(Commands.literal("trace-next").executes(SurfaceCommands::surfaceTraceNext))
						.then(Commands.literal("dump-biomes").executes(SurfaceCommands::surfaceDumpBiomes))
						.then(Commands.literal("dump").executes(SurfaceCommands::surfaceDump))
						.then(Commands.literal("dispatch")
								.then(Commands.literal("on").executes(SurfaceCommands::surfaceGated))
								.then(Commands.literal("off").executes(SurfaceCommands::surfaceGated))
								.then(Commands.literal("status").executes(SurfaceCommands::surfaceGated)))
						.then(Commands.literal("heightmap-parity")
								.then(Commands.literal("on").executes(SurfaceCommands::heightmapParityOn))
								.then(Commands.literal("off").executes(SurfaceCommands::heightmapParityOff))
								.then(Commands.literal("stats").executes(SurfaceCommands::heightmapParityStats))
								.then(Commands.literal("reset").executes(SurfaceCommands::heightmapParityReset))))
				.then(Commands.literal("aquifer")
						.then(Commands.literal("rust")
								.then(Commands.literal("on").executes(WorldgenCommands::aquiferGated))
								.then(Commands.literal("off").executes(WorldgenCommands::aquiferGated))
								.then(Commands.literal("status").executes(WorldgenCommands::aquiferGated)))
						.then(Commands.literal("parity")
								.then(Commands.literal("on").executes(WorldgenCommands::aquiferGated))
								.then(Commands.literal("off").executes(WorldgenCommands::aquiferGated))
								.then(Commands.literal("reset").executes(WorldgenCommands::aquiferGated))))
				.then(Commands.literal("probe")
						.then(Commands.literal("dispatcher")
								.then(Commands.literal("on").executes(ProbeCommands::dispatcherProbeOn))
								.then(Commands.literal("off").executes(ProbeCommands::dispatcherProbeOff))
								.then(Commands.literal("status").executes(ProbeCommands::dispatcherProbeStatus))
								.then(Commands.literal("reset").executes(ProbeCommands::dispatcherProbeReset)))
						.then(Commands.literal("stages")
								.then(Commands.literal("on").executes(ProbeCommands::stageProbeOn))
								.then(Commands.literal("off").executes(ProbeCommands::stageProbeOff))
								.then(Commands.literal("report").executes(ProbeCommands::stageProbeReport))
								.then(Commands.literal("reset").executes(ProbeCommands::stageProbeReset)))
						.then(Commands.literal("features")
								.then(Commands.literal("on").executes(ProbeCommands::featureProbeOn))
								.then(Commands.literal("off").executes(ProbeCommands::featureProbeOff))
								.then(Commands.literal("report").executes(ProbeCommands::featureProbeReport))
								.then(Commands.literal("reset").executes(ProbeCommands::featureProbeReset)))
						.then(Commands.literal("tracker")
								.then(Commands.literal("on").executes(ProbeCommands::trackerProbeOn))
								.then(Commands.literal("off").executes(ProbeCommands::trackerProbeOff))
								.then(Commands.literal("report").executes(ProbeCommands::trackerProbeReport))
								.then(Commands.literal("reset").executes(ProbeCommands::trackerProbeReset))))
				.then(Commands.literal("log")
						.then(Commands.literal("monitors")
								.then(Commands.literal("on").executes(ProbeCommands::logMonitorsOn))
								.then(Commands.literal("off").executes(ProbeCommands::logMonitorsOff))
								.then(Commands.literal("status").executes(ProbeCommands::logMonitorsStatus)))
						.then(Commands.literal("status").executes(ProbeCommands::logCategoryStatus))
						.then(Commands.argument("category", StringArgumentType.word())
								.then(Commands.literal("on").executes(ProbeCommands::logCategoryOn))
								.then(Commands.literal("off").executes(ProbeCommands::logCategoryOff)))));
	}

	/** Commands that call the native library directly must check this first. */
	static boolean nativeMissing(CommandContext<CommandSourceStack> ctx, String tag) {
		if (RustBridge.NATIVE_AVAILABLE) return false;
		sendFeedback(ctx, tag + " native library not loaded", false);
		return true;
	}

	static void sendFeedback(
			CommandContext<CommandSourceStack> ctx,
			String message, boolean broadcast) {
		ctx.getSource().sendSuccess(() -> Component.literal(message), broadcast);
	}
}
