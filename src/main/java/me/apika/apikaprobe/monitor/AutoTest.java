package me.apika.apikaprobe.monitor;

import me.apika.apikaprobe.RustBridge;
import me.apika.apikaprobe.bridge.FailSafe;
import me.apika.apikaprobe.bridge.Ferrite;
import me.apika.apikaprobe.worldgen.BeardRegions;
import me.apika.apikaprobe.worldgen.BlendScan;
import me.apika.apikaprobe.worldgen.CellFill;
import me.apika.apikaprobe.worldgen.NoiseKernel;

import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

import java.io.IOException;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * Unattended client test, started with -Dferrite.autotest=speed,seconds,runsPerArm[,swap].
 * Flies fresh strips with the blend scan and the three density kernels off and on in turn,
 * records frame times per run, then flies one strip with every oracle at 1/1.
 */
public final class AutoTest {
	private AutoTest() {}

	private static final String SPEC = System.getProperty("ferrite.autotest");
	// When set, the arms switch the ticket throttle probe instead of the features.
	private static final int[] LIMITS = parseLimits(System.getProperty("ferrite.autotest.throttle"));
	// Keeps the blend scan and kernels on in the throttle arms too.
	private static final boolean FEATURES_ON = "on".equals(System.getProperty("ferrite.autotest.features"));
	private static final int ARMS = LIMITS == null ? 2 : LIMITS.length;

	// "32" compares vanilla against 32; a list such as "4,8,16,32" sweeps every value (0 or 4 = vanilla).
	private static int[] parseLimits(String spec) {
		if (spec == null || spec.isBlank()) return null;
		String[] p = spec.split(",");
		if (p.length == 1) return new int[] { 0, Integer.parseInt(p[0].trim()) };
		int[] out = new int[p.length];
		for (int i = 0; i < p.length; i++) out[i] = Integer.parseInt(p[i].trim());
		return out;
	}
	public static final boolean REQUESTED = SPEC != null;

	public static volatile boolean finished = false;
	public static volatile int unfocusedTicks = 0;
	public static volatile String clientSettings = "unknown";

	private static final int STRIP_SPACING = 3000;
	private static final int SETTLE_TICKS = 200;
	private static final int WARMUP_CAP_TICKS = 1200;
	private static final int ORACLE_SECONDS = 30;
	private static final double FLY_Y = 200.0;
	private static final float PITCH = 20.0f;
	// Runs once per generated chunk on the serial lane.
	private static final String CHUNK_DONE_STAGE = "generateFeatures";

	private enum Phase { WAIT, SETTLE, WARMUP, FLY, DONE }

	private static Phase phase = Phase.WAIT;
	private static int speed = 100;
	private static int seconds = 60;
	private static int runsPerArm = 2;
	private static boolean swap = false;
	private static int runIndex = 0;
	private static int wait = 100;
	private static int ticksLeft;
	private static volatile boolean flying = false;
	private static long deficitSum;
	private static long deficitMax;
	private static long sampled;
	private static double fillSeconds;
	private static long flyStartNanos;
	private static long flyStartCpu;
	private static long flyStartChunks;
	private static final String[] stageReports = new String[ARMS];
	private static final String[] featureReports = new String[ARMS];
	private static final String[] threadReports = new String[ARMS];
	private static java.util.Map<Long, Long> flyStartThreads;
	private static String abortReason = null;
	private static final List<Run> runs = new ArrayList<>();

	private record Run(String arm, int strip, FrameStats.Summary frames, double deficitAvg, long deficitMax, double fillSeconds, double doFillMs, double chunksPerSec, double coresBusy) {}

	public static void register() {
		if (!REQUESTED) return;
		ServerTickEvents.END_SERVER_TICK.register(AutoTest::onTick);
	}

	public static boolean recording() {
		return flying;
	}

	public static void abort(String reason) {
		abortReason = reason;
		writeResult();
		finished = true;
	}

	private static int totalRuns() {
		return ARMS * runsPerArm + 1;
	}

	private static int armIndex() {
		if (oracleRun()) return ARMS - 1;
		int i = runIndex % ARMS;
		return swap ? ARMS - 1 - i : i;
	}

	private static String armLabel(int arm) {
		if (ARMS == 2) return arm == 1 ? "on" : "off";
		return "L" + (LIMITS[arm] > 0 ? LIMITS[arm] : 4);
	}

	private static boolean oracleRun() {
		return runIndex == totalRuns() - 1;
	}

	private static boolean armOn() {
		return armIndex() == ARMS - 1;
	}

	private static void onTick(MinecraftServer server) {
		if (phase == Phase.DONE) return;
		List<ServerPlayer> players = server.getPlayerList().getPlayers();
		if (players.isEmpty()) return;
		ServerPlayer player = players.get(0);
		switch (phase) {
			case WAIT -> {
				if (--wait > 0) return;
				if (!parseSpec()) {
					abort("bad spec '" + SPEC + "' (want speed,seconds,runsPerArm[,swap])");
					phase = Phase.DONE;
					return;
				}
				if (server.isDedicatedServer()) clientSettings = "dedicated server, frame columns are server ticks, viewDistance=" + server.getPlayerList().getViewDistance();
				Ferrite.LOGGER.info("[autotest] {} b/s x {} s, {} runs per arm{}, then {} s with oracles at 1/1",
						speed, seconds, runsPerArm, swap ? " (arm order swapped)" : "", ORACLE_SECONDS);
				startStrip(server, player);
			}
			case WARMUP -> {
				if (ChunkArrivalMonitor.lastDeficit > 0 && --wait > 0) return;
				fillSeconds = (WARMUP_CAP_TICKS - wait) / 20.0;
				ticksLeft = (oracleRun() ? ORACLE_SECONDS : seconds) * 20;
				deficitSum = 0L;
				deficitMax = 0L;
				sampled = 0L;
				flyStartNanos = System.nanoTime();
				flyStartCpu = processCpuNanos();
				flyStartThreads = threadCpu();
				flyStartChunks = ChunkStageTiming.count(CHUNK_DONE_STAGE);
				FrameStats.begin();
				flying = true;
				phase = Phase.FLY;
			}
			case FLY -> {
				// No frames on a dedicated server: the frame columns hold server tick times instead.
				if (server.isDedicatedServer()) FrameStats.frame();
				long d = ChunkArrivalMonitor.lastDeficit;
				sampled++;
				deficitSum += d;
				if (d > deficitMax) deficitMax = d;
				if (ticksLeft-- > 0) {
					player.connection.teleport(player.getX(), FLY_Y, player.getZ() + speed / 20.0, 0.0f, PITCH);
					return;
				}
				flying = false;
				double wall = (System.nanoTime() - flyStartNanos) / 1e9;
				double chunksPerSec = (ChunkStageTiming.count(CHUNK_DONE_STAGE) - flyStartChunks) / wall;
				double coresBusy = (processCpuNanos() - flyStartCpu) / 1e9 / wall;
				if (!oracleRun()) {
					stageReports[armIndex()] = ChunkStageTiming.report();
					if (FeatureTiming.ENABLED) featureReports[armIndex()] = FeatureTiming.report(server.registryAccess().lookupOrThrow(net.minecraft.core.registries.Registries.PLACED_FEATURE), 30);
					threadReports[armIndex()] = busiestThreads(flyStartThreads, wall);
				}
				Run run = new Run(oracleRun() ? "oracle" : armLabel(armIndex()), runIndex, FrameStats.end(),
						sampled > 0 ? deficitSum / (double) sampled : 0.0, deficitMax, fillSeconds, ChunkStageTiming.meanMs("doFill"), chunksPerSec, coresBusy);
				runs.add(run);
				Ferrite.LOGGER.info("[autotest] run {}/{} {}: {} | {}", runIndex + 1, totalRuns(), run.arm, run.frames, speedText(run));
				runIndex++;
				wait = SETTLE_TICKS;
				phase = Phase.SETTLE;
			}
			case SETTLE -> {
				if (--wait > 0) return;
				if (runIndex < totalRuns()) {
					startStrip(server, player);
					return;
				}
				ChunkArrivalMonitor.ENABLED = false;
				ChunkStageTiming.ENABLED = false;
				phase = Phase.DONE;
				writeResult();
				finished = true;
			}
			default -> { }
		}
	}

	private static boolean parseSpec() {
		if (SPEC.isBlank() || SPEC.equals("default") || SPEC.equals("true")) return true;
		try {
			String[] p = SPEC.split(",");
			speed = Integer.parseInt(p[0].trim());
			if (p.length > 1) seconds = Integer.parseInt(p[1].trim());
			if (p.length > 2) runsPerArm = Integer.parseInt(p[2].trim());
			if (p.length > 3) swap = p[3].trim().equals("swap");
			return speed > 0 && seconds > 0 && runsPerArm > 0;
		} catch (NumberFormatException e) {
			return false;
		}
	}

	private static void startStrip(MinecraftServer server, ServerPlayer player) {
		boolean on = armOn();
		if (LIMITS != null) {
			TicketThrottleProbe.limit = LIMITS[armIndex()];
			on = oracleRun() || FEATURES_ON;
		}
		BlendScan.enabled = on;
		BeardRegions.enabled = on;
		NoiseKernel.enabled = on && RustBridge.NATIVE_AVAILABLE;
		CellFill.enabled = on && RustBridge.NATIVE_AVAILABLE;
		if (oracleRun()) {
			BlendScan.oracleRate = 1;
			BeardRegions.oracleRate = 1;
			NoiseKernel.oracleRate = 1;
			CellFill.oracleRate = 1;
		}
		player.setGameMode(net.minecraft.world.level.GameType.SPECTATOR);
		player.teleportTo(server.overworld(), 2000.0 + (double) STRIP_SPACING * runIndex, FLY_Y, 1000.0, Set.of(), 0.0f, PITCH, false);
		ChunkStageTiming.reset();
		FeatureTiming.reset();
		ChunkStageTiming.ENABLED = true;
		ChunkArrivalMonitor.reset();
		ChunkArrivalMonitor.ENABLED = true;
		// Nonzero so warmup waits for the monitor to sample the new position.
		ChunkArrivalMonitor.lastDeficit = 1L;
		wait = WARMUP_CAP_TICKS;
		phase = Phase.WARMUP;
	}

	private static void writeResult() {
		List<String> out = new ArrayList<>();
		List<String> fails = new ArrayList<>();
		if (abortReason != null) fails.add("aborted: " + abortReason);
		if (!RustBridge.NATIVE_AVAILABLE) fails.add("native library not loaded, noise kernel and cell fill never ran");
		check(fails, "blend scan", BlendScan.oracleChecks(), BlendScan.mismatchCount(), BlendScan.enabled);
		check(fails, "beard walk", BeardRegions.oracleChecks(), BeardRegions.mismatchCount(), BeardRegions.enabled);
		check(fails, "noise kernel", NoiseKernel.oracleChecks(), NoiseKernel.mismatchCount(), NoiseKernel.enabled);
		check(fails, "cell fill", CellFill.oracleChecks(), CellFill.mismatchCount(), CellFill.enabled);
		if (FailSafe.trips() > 0) fails.add(FailSafe.trips() + " fail-safe trip(s), see the log");

		out.add("RESULT: " + (fails.isEmpty() ? "PASS" : "FAIL"));
		for (String f : fails) out.add("  fail: " + f);
		out.add("FRAMES: " + frameVerdict());
		out.add("SPEED: " + speedVerdict());
		out.add("");
		if (LIMITS != null) out.add("arms: ticket throttle " + java.util.Arrays.toString(LIMITS) + " (0 = vanilla 4); features " + (FEATURES_ON ? "on in every run" : "off outside the oracle run"));
		if (ARMS > 2) {
			out.add("by arm (mean): chunks/s | cores busy | first area fill s | chunk deficit | p99 ms | 1% low fps | stutters/min | hitches");
			for (int a = 0; a < ARMS; a++) out.add(armRow(armLabel(a)));
		}
		out.add(String.format("conditions: %d b/s, %d s per run, %d runs per arm%s, %s, unfocused ticks while recording=%d",
				speed, seconds, runsPerArm, swap ? ", swapped" : "", clientSettings, unfocusedTicks));
		for (Run r : runs) {
			out.add(String.format("run %d %-6s %s | %s", r.strip + 1, r.arm, r.frames, speedText(r)));
		}
		out.add("");
		out.add(BlendScan.report());
		out.add(BeardRegions.report());
		out.add(NoiseKernel.report());
		out.add(CellFill.report());
		out.add(me.apika.apikaprobe.worldgen.OreKernel.report());
		for (int a = 0; a < ARMS; a++) {
			if (stageReports[a] == null) continue;
			out.add("");
			out.add("stages, last " + armLabel(a) + " run:");
			out.add(stageReports[a]);
			if (featureReports[a] != null) out.add(featureReports[a]);
			out.add("busiest threads, share of one core: " + threadReports[a]);
		}
		for (String line : out) Ferrite.LOGGER.info("[autotest] {}", line);
		try {
			Files.write(FabricLoader.getInstance().getGameDir().resolve("autotest-result.txt"), out);
		} catch (IOException e) {
			Ferrite.LOGGER.error("[autotest] could not write autotest-result.txt", e);
		}
	}

	private static void check(List<String> fails, String name, long checks, long mismatches, boolean stillOn) {
		if (mismatches > 0) fails.add(name + ": " + mismatches + " oracle mismatch(es)");
		else if (abortReason == null && checks == 0) fails.add(name + ": oracle checked nothing, feature not exercised");
		else if (abortReason == null && !stillOn) fails.add(name + ": switched itself off");
	}

	private static String speedText(Run r) {
		return String.format("%.1f chunks/s, %.1f cores busy, first area filled in %.1f s%s, doFill %.3f ms/chunk, chunk deficit avg=%.1f max=%d",
				r.chunksPerSec, r.coresBusy, r.fillSeconds, r.fillSeconds >= WARMUP_CAP_TICKS / 20.0 ? " (cap)" : "", r.doFillMs, r.deficitAvg, r.deficitMax);
	}

	private static String armRow(String label) {
		double rate = 0, cores = 0, fill = 0, deficit = 0, p99 = 0, low = 0, stutter = 0;
		int hitches = 0;
		int n = 0;
		for (Run r : runs) {
			if (!r.arm.equals(label)) continue;
			rate += r.chunksPerSec;
			cores += r.coresBusy;
			fill += r.fillSeconds;
			deficit += r.deficitAvg;
			p99 += r.frames.p99Ms();
			low += r.frames.low1Fps();
			stutter += r.frames.stuttersPerMin();
			hitches += r.frames.hitches();
			n++;
		}
		if (n == 0) return label + " no runs";
		return String.format("  %-4s %6.1f | %4.1f | %4.1f | %6.1f | %5.2f | %5.1f | %5.1f | %d",
				label, rate / n, cores / n, fill / n, deficit / n, p99 / n, low / n, stutter / n, hitches);
	}

	// Mean per arm of the teleport fill time and the noise fill cost; lower is faster.
	private static String speedVerdict() {
		double[] fill = new double[2];
		double[] doFill = new double[2];
		double[] rate = new double[2];
		int[] n = new int[2];
		for (Run r : runs) {
			if (r.arm.equals("oracle")) continue;
			int a = r.arm.equals("on") ? 1 : 0;
			rate[a] += r.chunksPerSec;
			fill[a] += r.fillSeconds;
			doFill[a] += r.doFillMs;
			n[a]++;
		}
		if (ARMS > 2) return "see the by-arm table";
		if (n[0] == 0 || n[1] == 0) return "NO DATA";
		for (int a = 0; a < 2; a++) {
			fill[a] /= n[a];
			doFill[a] /= n[a];
			rate[a] /= n[a];
		}
		return String.format("chunks/s off=%.1f on=%.1f (%+.0f%%) | first area fill off=%.1f s on=%.1f s (%+.0f%%) | doFill off=%.3f on=%.3f ms/chunk (%+.0f%%)",
				rate[0], rate[1], pct(rate[0], rate[1]), fill[0], fill[1], pct(fill[0], fill[1]), doFill[0], doFill[1], pct(doFill[0], doFill[1]));
	}

	private static java.util.Map<Long, Long> threadCpu() {
		java.lang.management.ThreadMXBean bean = java.lang.management.ManagementFactory.getThreadMXBean();
		java.util.Map<Long, Long> cpu = new java.util.HashMap<>();
		for (long id : bean.getAllThreadIds()) cpu.put(id, bean.getThreadCpuTime(id));
		return cpu;
	}

	private static String busiestThreads(java.util.Map<Long, Long> start, double wallSeconds) {
		java.lang.management.ThreadMXBean bean = java.lang.management.ManagementFactory.getThreadMXBean();
		List<String> rows = new ArrayList<>();
		for (long id : bean.getAllThreadIds()) {
			java.lang.management.ThreadInfo info = bean.getThreadInfo(id);
			long now = bean.getThreadCpuTime(id);
			if (info == null || now < 0) continue;
			double share = (now - start.getOrDefault(id, 0L)) / 1e9 / wallSeconds;
			if (share >= 0.05) rows.add(String.format("%3.0f%% %s", share * 100.0, info.getThreadName()));
		}
		rows.sort(java.util.Comparator.reverseOrder());
		return String.join(", ", rows.subList(0, Math.min(14, rows.size())));
	}

	private static long processCpuNanos() {
		return ((com.sun.management.OperatingSystemMXBean) java.lang.management.ManagementFactory.getOperatingSystemMXBean()).getProcessCpuTime();
	}

	private static double pct(double off, double on) {
		return off > 0 ? 100.0 * (on - off) / off : 0.0;
	}

	private static String frameVerdict() {
		double[] p99 = new double[2];
		double[] low = new double[2];
		double[] stutter = new double[2];
		int[] hitches = new int[2];
		int[] n = new int[2];
		for (Run r : runs) {
			if (r.arm.equals("oracle") || r.frames.frames() == 0) continue;
			int a = r.arm.equals("on") ? 1 : 0;
			p99[a] += r.frames.p99Ms();
			low[a] += r.frames.low1Fps();
			stutter[a] += r.frames.stuttersPerMin();
			hitches[a] += r.frames.hitches();
			n[a]++;
		}
		if (ARMS > 2) return unfocusedTicks > 0 ? "UNRELIABLE (window lost focus)" : "see the by-arm table";
		if (n[0] == 0 || n[1] == 0) return "NO DATA (no frames recorded in one arm)";
		for (int a = 0; a < 2; a++) {
			p99[a] /= n[a];
			low[a] /= n[a];
			stutter[a] /= n[a];
		}
		boolean worse = (p99[1] > p99[0] * 1.2 && p99[1] - p99[0] > 2.0) || (stutter[1] > stutter[0] * 1.5 && stutter[1] - stutter[0] > 3.0)
				|| hitches[1] > hitches[0] + 2;
		String verdict = unfocusedTicks > 0 ? "UNRELIABLE (window lost focus)" : worse ? "WORSE in the on arm" : "OK";
		return String.format("%s | off: p99=%.2f ms 1%%low=%.1f fps stutters=%.1f/min hitches=%d | on: p99=%.2f ms 1%%low=%.1f fps stutters=%.1f/min hitches=%d",
				verdict, p99[0], low[0], stutter[0], hitches[0], p99[1], low[1], stutter[1], hitches[1]);
	}
}
