package me.apika.apikaprobe.command;

import com.mojang.brigadier.Command;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.context.CommandContext;
import me.apika.apikaprobe.bridge.Ferrite;
import me.apika.apikaprobe.monitor.FerriteDispatcherProbe;
import me.apika.apikaprobe.monitor.ChunkStageTiming;
import me.apika.apikaprobe.monitor.FeatureTiming;
import me.apika.apikaprobe.monitor.TrackerTiming;
import net.minecraft.commands.CommandSourceStack;

import static me.apika.apikaprobe.command.FerriteCommand.sendFeedback;

final class ProbeCommands {

	private ProbeCommands() {}


	static int ffmBench(CommandContext<CommandSourceStack> ctx) {
		sendFeedback(ctx, "[ffm-bench] running JNI vs java.lang.foreign boundary bench (takes a few seconds)", false);
		try {
			for (me.apika.apikaprobe.bench.FfmBoundaryBench.Line line
					: me.apika.apikaprobe.bench.FfmBoundaryBench.run()) {
				sendFeedback(ctx, line.format(), false);
				Ferrite.LOGGER.info(line.format());
			}
		} catch (Throwable t) {
			String msg = "[ffm-bench] failed: " + t;
			sendFeedback(ctx, msg, false);
			Ferrite.LOGGER.error(msg, t);
			return 0;
		}
		return 1;
	}

	static int dispatcherProbeOn(
			CommandContext<CommandSourceStack> ctx) {
		FerriteDispatcherProbe.ENABLED = true;
		FerriteDispatcherProbe.resetDiag();
		String msg = "[ferrite/dispatcher-probe] enabled (samples reset; status with /ferrite probe dispatcher status)";
		sendFeedback(ctx, msg, true);
		Ferrite.LOGGER.info(msg);
		return Command.SINGLE_SUCCESS;
	}

	static int dispatcherProbeOff(
			CommandContext<CommandSourceStack> ctx) {
		FerriteDispatcherProbe.ENABLED = false;
		String msg = "[ferrite/dispatcher-probe] disabled";
		sendFeedback(ctx, msg, true);
		Ferrite.LOGGER.info(msg);
		return Command.SINGLE_SUCCESS;
	}

	static int dispatcherProbeStatus(
			CommandContext<CommandSourceStack> ctx) {
		String msg = FerriteDispatcherProbe.diagSummary();
		sendFeedback(ctx, msg, false);
		Ferrite.LOGGER.info(msg);
		return Command.SINGLE_SUCCESS;
	}

	static int stageProbeOn(
			CommandContext<CommandSourceStack> ctx) {
		ChunkStageTiming.ENABLED = true;
		ChunkStageTiming.reset();
		String msg = "[ferrite/stage-probe] enabled (samples reset; report with /ferrite probe stages report)";
		sendFeedback(ctx, msg, true);
		Ferrite.LOGGER.info(msg);
		return Command.SINGLE_SUCCESS;
	}

	static int stageProbeOff(
			CommandContext<CommandSourceStack> ctx) {
		ChunkStageTiming.ENABLED = false;
		String msg = "[ferrite/stage-probe] disabled";
		sendFeedback(ctx, msg, true);
		Ferrite.LOGGER.info(msg);
		return Command.SINGLE_SUCCESS;
	}

	static int stageProbeReport(
			CommandContext<CommandSourceStack> ctx) {
		String msg = ChunkStageTiming.report();
		sendFeedback(ctx, msg, false);
		Ferrite.LOGGER.info(msg);
		return Command.SINGLE_SUCCESS;
	}

	static int stageProbeReset(
			CommandContext<CommandSourceStack> ctx) {
		ChunkStageTiming.reset();
		String msg = "[ferrite/stage-probe] reset";
		sendFeedback(ctx, msg, true);
		Ferrite.LOGGER.info(msg);
		return Command.SINGLE_SUCCESS;
	}

	static int featureProbeOn(
			CommandContext<CommandSourceStack> ctx) {
		FeatureTiming.ENABLED = true;
		FeatureTiming.reset();
		String msg = "[ferrite/feature-probe] enabled (samples reset; report with /ferrite probe features report)";
		sendFeedback(ctx, msg, true);
		Ferrite.LOGGER.info(msg);
		return Command.SINGLE_SUCCESS;
	}

	static int featureProbeOff(
			CommandContext<CommandSourceStack> ctx) {
		FeatureTiming.ENABLED = false;
		String msg = "[ferrite/feature-probe] disabled";
		sendFeedback(ctx, msg, true);
		Ferrite.LOGGER.info(msg);
		return Command.SINGLE_SUCCESS;
	}

	static int featureProbeReport(
			CommandContext<CommandSourceStack> ctx) {
		var registry = ctx.getSource().getServer().registryAccess()
				.lookupOrThrow(net.minecraft.core.registries.Registries.PLACED_FEATURE);
		String msg = FeatureTiming.report(registry, 40);
		sendFeedback(ctx, msg, false);
		Ferrite.LOGGER.info(msg);
		return Command.SINGLE_SUCCESS;
	}

	static int featureProbeReset(
			CommandContext<CommandSourceStack> ctx) {
		FeatureTiming.reset();
		String msg = "[ferrite/feature-probe] reset";
		sendFeedback(ctx, msg, true);
		Ferrite.LOGGER.info(msg);
		return Command.SINGLE_SUCCESS;
	}

	static int trackerProbeOn(
			CommandContext<CommandSourceStack> ctx) {
		TrackerTiming.reset(ctx.getSource().getServer());
		TrackerTiming.ENABLED = true;
		String msg = "[ferrite/tracker-probe] enabled (samples reset; report with /ferrite probe tracker report)";
		sendFeedback(ctx, msg, true);
		Ferrite.LOGGER.info(msg);
		return Command.SINGLE_SUCCESS;
	}

	static int trackerProbeOff(
			CommandContext<CommandSourceStack> ctx) {
		TrackerTiming.ENABLED = false;
		String msg = "[ferrite/tracker-probe] disabled";
		sendFeedback(ctx, msg, true);
		Ferrite.LOGGER.info(msg);
		return Command.SINGLE_SUCCESS;
	}

	static int trackerProbeReport(
			CommandContext<CommandSourceStack> ctx) {
		String msg = TrackerTiming.report(ctx.getSource().getServer());
		sendFeedback(ctx, msg, false);
		Ferrite.LOGGER.info(msg);
		return Command.SINGLE_SUCCESS;
	}

	static int trackerProbeReset(
			CommandContext<CommandSourceStack> ctx) {
		TrackerTiming.reset(ctx.getSource().getServer());
		String msg = "[ferrite/tracker-probe] reset";
		sendFeedback(ctx, msg, true);
		Ferrite.LOGGER.info(msg);
		return Command.SINGLE_SUCCESS;
	}

	static int dispatcherProbeReset(
			CommandContext<CommandSourceStack> ctx) {
		FerriteDispatcherProbe.resetDiag();
		String msg = "[ferrite/dispatcher-probe] reset";
		sendFeedback(ctx, msg, true);
		Ferrite.LOGGER.info(msg);
		return Command.SINGLE_SUCCESS;
	}

	/**
	 * Toggle the periodic monitor log lines (`[entity-tick]`, `[chunkgen]`,
	 * `[redstone-phase]`, etc.).  All ~24 monitors route through
	 * {@link me.apika.apikaprobe.monitor.MonitorLog}; flipping ENABLED off
	 * silences them without touching one-shot bootstrap logs or command
	 * output.  Counters in each monitor still tick normally so re-enabling
	 * picks up cleanly from the next 5s window.  JVM-arg equivalent:
	 * {@code -Dferrite.log.monitors.off=true}.
	 */
	static int logMonitorsOn(CommandContext<CommandSourceStack> ctx) {
		me.apika.apikaprobe.monitor.MonitorLog.ENABLED = true;
		me.apika.apikaprobe.config.FerriteConfig.setString(
				me.apika.apikaprobe.config.FerriteConfig.KEY_LOG_MONITORS, "true");
		String msg = "[log] monitor reports ENABLED";
		sendFeedback(ctx, msg, true);
		Ferrite.LOGGER.info(msg);
		return Command.SINGLE_SUCCESS;
	}

	static int logMonitorsOff(CommandContext<CommandSourceStack> ctx) {
		me.apika.apikaprobe.monitor.MonitorLog.ENABLED = false;
		me.apika.apikaprobe.config.FerriteConfig.setString(
				me.apika.apikaprobe.config.FerriteConfig.KEY_LOG_MONITORS, "false");
		String msg = "[log] monitor reports DISABLED (hot per-mob collection paused too; '/ferrite log monitors on' to resume)";
		sendFeedback(ctx, msg, true);
		Ferrite.LOGGER.info(msg);
		return Command.SINGLE_SUCCESS;
	}

	static int logMonitorsStatus(CommandContext<CommandSourceStack> ctx) {
		String msg = String.format("[log] monitors=%s",
				me.apika.apikaprobe.monitor.MonitorLog.ENABLED ? "ENABLED" : "DISABLED");
		sendFeedback(ctx, msg, false);
		Ferrite.LOGGER.info(msg);
		return Command.SINGLE_SUCCESS;
	}

	/**
	 * Per-category mute for periodic monitor lines, e.g.
	 * {@code /ferrite log cramming-dispatch off}.  The category is the
	 * bracket tag each line starts with, without the brackets.  Only
	 * affects lines routed through MonitorLog; one-shot bootstrap logs
	 * and command output are untouched.  Persisted via FerriteConfig (#13).
	 */
	static int logCategoryOff(CommandContext<CommandSourceStack> ctx) {
		String cat = StringArgumentType.getString(ctx, "category");
		me.apika.apikaprobe.monitor.MonitorLog.mute(cat);
		saveMutedCategories();
		String msg = "[log] category [" + cat + "] MUTED (counters still tick; '/ferrite log " + cat + " on' to resume)";
		sendFeedback(ctx, msg, true);
		Ferrite.LOGGER.info(msg);
		return Command.SINGLE_SUCCESS;
	}

	static int logCategoryOn(CommandContext<CommandSourceStack> ctx) {
		String cat = StringArgumentType.getString(ctx, "category");
		boolean was = me.apika.apikaprobe.monitor.MonitorLog.unmute(cat);
		if (was) saveMutedCategories();
		String msg = was
				? "[log] category [" + cat + "] unmuted"
				: "[log] category [" + cat + "] was not muted (check spelling against the bracket tag in latest.log)";
		sendFeedback(ctx, msg, true);
		Ferrite.LOGGER.info(msg);
		return Command.SINGLE_SUCCESS;
	}

	static void saveMutedCategories() {
		me.apika.apikaprobe.config.FerriteConfig.setString(
				me.apika.apikaprobe.config.FerriteConfig.KEY_LOG_MUTED,
				String.join(",", me.apika.apikaprobe.monitor.MonitorLog.mutedCategories()));
	}

	static int logCategoryStatus(CommandContext<CommandSourceStack> ctx) {
		java.util.List<String> muted = me.apika.apikaprobe.monitor.MonitorLog.mutedCategories();
		String msg = String.format("[log] monitors=%s muted=%s",
				me.apika.apikaprobe.monitor.MonitorLog.ENABLED ? "ENABLED" : "DISABLED",
				muted.isEmpty() ? "(none)" : String.join(", ", muted));
		sendFeedback(ctx, msg, false);
		Ferrite.LOGGER.info(msg);
		return Command.SINGLE_SUCCESS;
	}
}
