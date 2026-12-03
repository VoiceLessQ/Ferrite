package me.apika.apikaprobe.command;

import com.mojang.brigadier.Command;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.context.CommandContext;
import me.apika.apikaprobe.worldgen.chunk.ChunkForcer;
import me.apika.apikaprobe.worldgen.chunk.PregenDriver;
import me.apika.apikaprobe.worldgen.chunk.PregenProgressListener;
import me.apika.apikaprobe.bridge.Ferrite;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.server.level.ServerLevel;
import java.util.concurrent.CompletableFuture;

import static me.apika.apikaprobe.command.FerriteCommand.sendFeedback;

final class ChunkCommands {

	private ChunkCommands() {}


	static int chunkForceOn(CommandContext<CommandSourceStack> ctx) {
		ChunkForcer.ENABLED = true;
		sendFeedback(ctx, "[chunkforce] ENABLED — vanilla chunkgen forced ahead in rings (viewDist+16)", false);
		return Command.SINGLE_SUCCESS;
	}

	static int chunkForceOff(CommandContext<CommandSourceStack> ctx) {
		ChunkForcer.ENABLED = false;
		sendFeedback(ctx, "[chunkforce] disabled (in-flight tickets allowed to complete naturally)", false);
		return Command.SINGLE_SUCCESS;
	}

	static int chunkForceAutoOn(CommandContext<CommandSourceStack> ctx) {
		ChunkForcer.AUTO = true;
		sendFeedback(ctx, "[chunkforce] auto mode ON (engages above ~40 blocks/s sustained)", false);
		return Command.SINGLE_SUCCESS;
	}

	static int chunkForceAutoOff(CommandContext<CommandSourceStack> ctx) {
		ChunkForcer.AUTO = false;
		sendFeedback(ctx, "[chunkforce] auto mode OFF (manual on/off only)", false);
		return Command.SINGLE_SUCCESS;
	}

	static int chunkForceStatus(CommandContext<CommandSourceStack> ctx) {
		String line = String.format(
				"[chunkforce] enabled=%s auto=%s inflight=%d scheduled=%d completed=%d errored=%d",
				ChunkForcer.ENABLED, ChunkForcer.AUTO, ChunkForcer.inflightCount(),
				ChunkForcer.scheduledCount(), ChunkForcer.completedCount(),
				ChunkForcer.erroredCount());
		sendFeedback(ctx, line, false);
		return Command.SINGLE_SUCCESS;
	}

	static int arrivalOn(CommandContext<CommandSourceStack> ctx) {
		me.apika.apikaprobe.monitor.ChunkArrivalMonitor.reset();
		me.apika.apikaprobe.monitor.ChunkArrivalMonitor.ENABLED = true;
		sendFeedback(ctx, "[chunk-arrival] ENABLED, deficit logged every 5 s", false);
		if (!me.apika.apikaprobe.monitor.MonitorLog.ENABLED) {
			sendFeedback(ctx, "[chunk-arrival] WARNING: monitor logging is OFF"
					+ " (small heap default); run /ferrite log monitors on"
					+ " or reports will be swallowed", false);
		}
		return Command.SINGLE_SUCCESS;
	}

	static int arrivalOff(CommandContext<CommandSourceStack> ctx) {
		me.apika.apikaprobe.monitor.ChunkArrivalMonitor.ENABLED = false;
		sendFeedback(ctx, "[chunk-arrival] disabled", false);
		return Command.SINGLE_SUCCESS;
	}

	static int arrivalStatus(CommandContext<CommandSourceStack> ctx) {
		sendFeedback(ctx, "[chunk-arrival] enabled="
				+ me.apika.apikaprobe.monitor.ChunkArrivalMonitor.ENABLED, false);
		return Command.SINGLE_SUCCESS;
	}

	static int arrivalBenchStart(CommandContext<CommandSourceStack> ctx) {
		net.minecraft.server.level.ServerPlayer player;
		try {
			player = ctx.getSource().getPlayerOrException();
		} catch (Exception e) {
			sendFeedback(ctx, "[arrival-bench] needs a player (heading comes from your look direction)", false);
			return 0;
		}
		int bps = IntegerArgumentType.getInteger(ctx, "blocksPerSec");
		int secs = IntegerArgumentType.getInteger(ctx, "seconds");
		if (!me.apika.apikaprobe.monitor.ArrivalFlightBench.start(player, bps, secs)) {
			sendFeedback(ctx, "[arrival-bench] already running; /ferrite arrival bench stop first", false);
			return 0;
		}
		sendFeedback(ctx, String.format(
				"[arrival-bench] flying %d b/s for %d s along your look heading; summary at the end",
				bps, secs), false);
		if (!me.apika.apikaprobe.monitor.MonitorLog.ENABLED) {
			sendFeedback(ctx, "[arrival-bench] note: per-5s report lines are muted"
					+ " (small heap); the end summary still prints", false);
		}
		return Command.SINGLE_SUCCESS;
	}

	static int arrivalSuiteStart(CommandContext<CommandSourceStack> ctx) {
		net.minecraft.server.level.ServerPlayer player;
		try {
			player = ctx.getSource().getPlayerOrException();
		} catch (Exception e) {
			sendFeedback(ctx, "[arrival-bench] needs a player (heading comes from your look direction)", false);
			return 0;
		}
		int bps = IntegerArgumentType.getInteger(ctx, "blocksPerSec");
		int secs = IntegerArgumentType.getInteger(ctx, "seconds");
		int runs = IntegerArgumentType.getInteger(ctx, "runsPerArm");
		if (!me.apika.apikaprobe.monitor.ArrivalFlightBench.startSuite(player, bps, secs, runs)) {
			sendFeedback(ctx, "[arrival-bench] already running; /ferrite arrival bench stop first", false);
			return 0;
		}
		sendFeedback(ctx, String.format(
				"[arrival-bench] suite: %d baseline + %d auto runs, %d b/s x %d s each,"
						+ " fresh strip per run; comparison prints at the end",
				runs, runs, bps, secs), false);
		return Command.SINGLE_SUCCESS;
	}

	static int arrivalBenchStop(CommandContext<CommandSourceStack> ctx) {
		boolean stopped = me.apika.apikaprobe.monitor.ArrivalFlightBench.stop();
		sendFeedback(ctx, stopped
				? "[arrival-bench] stopping, summary follows"
				: "[arrival-bench] no run active", false);
		return Command.SINGLE_SUCCESS;
	}

	static int pregenStart(CommandContext<CommandSourceStack> ctx) {
		int radius = IntegerArgumentType.getInteger(ctx, "radius");
		CommandSourceStack source = ctx.getSource();
		int blockX = (int) Math.floor(source.getPosition().x());
		int blockZ = (int) Math.floor(source.getPosition().z());
		return pregenLaunch(ctx, source.getLevel(), blockX >> 4, blockZ >> 4, radius);
	}

	static int pregenStartAt(CommandContext<CommandSourceStack> ctx) {
		int cx = IntegerArgumentType.getInteger(ctx, "cx");
		int cz = IntegerArgumentType.getInteger(ctx, "cz");
		int radius = IntegerArgumentType.getInteger(ctx, "radius");
		return pregenLaunch(ctx, ctx.getSource().getLevel(), cx, cz, radius);
	}

	static int pregenLaunch(CommandContext<CommandSourceStack> ctx, ServerLevel world,
			int cx, int cz, int radius) {
		PregenProgressListener listener = new PregenProgressListener() {
			@Override
			public void onProgress(int done, int total, double rate) {
				if (done % 100 == 0 || done == total) {
					double eta = rate > 0 ? (total - done) / rate : 0;
					Ferrite.LOGGER.info(String.format(
							"[ferrite-pregen] %d/%d chunks (%.1f/s, ETA %.0fs)",
							done, total, rate, eta));
				}
			}
			@Override
			public void onComplete(int total) {
				Ferrite.LOGGER.info("[ferrite-pregen] complete -- {} chunks", total);
			}
			@Override
			public void onCancelled(int done, int total) {
				Ferrite.LOGGER.info("[ferrite-pregen] cancelled -- {}/{} chunks", done, total);
			}
		};

		me.apika.apikaprobe.worldgen.chunk.ChunkOrder order = PregenDriver.order != null ? PregenDriver.order
				: me.apika.apikaprobe.worldgen.chunk.ChunkOrder.forRadius(radius);
		CompletableFuture<Void> f = PregenDriver.runOrdered(world, cx, cz, radius, order, listener);
		if (f.isCompletedExceptionally()) {
			sendFeedback(ctx, "[pregen] another pre-gen is already running -- /ferrite pregen cancel first", false);
			return 0;
		}
		int total = (2 * radius + 1) * (2 * radius + 1);
		String msg = String.format(
				"[pregen] started @ chunk (%d, %d) radius=%d (%d chunks) order=%s -- watch [ferrite-pregen] in latest.log",
				cx, cz, radius, total, order.name().toLowerCase());
		sendFeedback(ctx, msg, true);
		Ferrite.LOGGER.info(msg);
		return Command.SINGLE_SUCCESS;
	}

	static int pregenCancel(CommandContext<CommandSourceStack> ctx) {
		if (PregenDriver.cancelActive()) {
			sendFeedback(ctx, "[pregen] cancel requested -- waiting for inflight to drain", true);
			return Command.SINGLE_SUCCESS;
		}
		sendFeedback(ctx, "[pregen] no active pre-gen", false);
		return 0;
	}

	static int pregenInflight(CommandContext<CommandSourceStack> ctx) {
		int n = IntegerArgumentType.getInteger(ctx, "n");
		PregenDriver.maxInflight = n;
		sendFeedback(ctx, "[pregen] inflight cap set to " + n + " (applies to the next run)", false);
		return 1;
	}

	static int pregenOrder(CommandContext<CommandSourceStack> ctx) {
		String name = StringArgumentType.getString(ctx, "order");
		me.apika.apikaprobe.worldgen.chunk.ChunkOrder o =
				me.apika.apikaprobe.worldgen.chunk.ChunkOrder.parse(name);
		if (o == null && !name.equalsIgnoreCase("auto")) {
			sendFeedback(ctx, "[pregen] unknown order '" + name + "', use auto, ring, block, scan or diag", false);
			return 0;
		}
		PregenDriver.order = o;
		sendFeedback(ctx, "[pregen] request order set to " + name.toLowerCase()
				+ " (applies to the next /ferrite pregen run)", false);
		return 1;
	}

	static int pregenStatus(CommandContext<CommandSourceStack> ctx) {
		PregenDriver d = PregenDriver.active();
		if (d == null) {
			sendFeedback(ctx, "[pregen] idle", false);
		} else {
			String msg = String.format("[pregen] %d/%d (%.1f/s, %d skipped, %d unload pauses %.1f s, %d loaded, %d held)%s",
					d.doneCount(), d.totalCount(), d.chunksPerSecond(),
					d.skippedCount(), d.drainCount(), d.drainSeconds(),
					ctx.getSource().getServer().overworld().getChunkSource().chunkMap.size(),
					PregenDriver.heldChunks(ctx.getSource().getServer().overworld()),
					d.isCancelled() ? " [cancelling]" : "");
			sendFeedback(ctx, msg, false);
		}
		return Command.SINGLE_SUCCESS;
	}
}
