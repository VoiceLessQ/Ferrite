package me.apika.apikaprobe;

import me.apika.apikaprobe.bridge.Ferrite;
import me.apika.apikaprobe.monitor.AutoTest;
import me.apika.apikaprobe.monitor.ChunkStageTiming;

import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import me.apika.apikaprobe.worldgen.CreateWarmup;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.worldselection.CreateWorldScreen;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.LevelSettings;
import net.minecraft.world.level.WorldDataConfiguration;
import net.minecraft.world.level.levelgen.WorldOptions;
import net.minecraft.world.level.levelgen.presets.WorldPresets;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.stream.Stream;

/** Client half of the auto test: makes the fresh world, keeps the fps throttles away, quits at the end. */
public final class AutoTestClient {
	private AutoTestClient() {}

	private static final String WORLD = "ferrite-autotest";
	private static final long SEED = 26031202L;

	private static boolean created = false;
	// Test only: after the run, make the same world again in the warm process.
	private static final String TWICE_MODE = System.getProperty("ferrite.autotest.twice", "");
	private static final boolean TWICE = !TWICE_MODE.isEmpty();
	private static final boolean EARLY = "early".equals(TWICE_MODE);
	private static int second = 0;
	private static final int VIA_SCREEN = Integer.getInteger("ferrite.autotest.viaScreen", 0);
	private static int screenTicks = -1;

	public static void register() {
		if (!AutoTest.REQUESTED) return;
		ClientTickEvents.END_CLIENT_TICK.register(AutoTestClient::onTick);
	}

	private static void onTick(Minecraft client) {
		if (AutoTest.finished || (EARLY && (second > 0 || (client.level != null && client.gui.screen() == null)))) {
			if (!TWICE) {
				client.stop();
			} else if (second == 0) {
				second = 1;
				Ferrite.LOGGER.info("[autotest] first creation stages\n{}", ChunkStageTiming.report());
				ChunkStageTiming.reset();
				client.disconnectFromWorld(ClientLevel.DEFAULT_QUIT_MESSAGE);
			} else if (second == 1) {
				if (client.level != null || client.gui.overlay() != null || client.gui.screen() == null) return;
				second = 2;
				Ferrite.LOGGER.info("[autotest] second creation starts");
				create(client, WORLD + "2");
			} else if (client.level != null && client.gui.screen() == null) {
				Ferrite.LOGGER.info("[autotest] second creation playable\n{}", ChunkStageTiming.report());
				client.stop();
			}
			return;
		}
		// Unfocused windows would pause the integrated server; idle ones drop to 30 fps after a minute.
		client.options.pauseOnLostFocus = false;
		client.getFramerateLimitTracker().onInputReceived();
		if (client.level != null) {
			if (AutoTest.recording() && (!client.getWindow().isFocused() || client.getWindow().isIconified())) AutoTest.unfocusedTicks++;
			AutoTest.clientSettings = "renderDistance=" + client.options.renderDistance().get()
					+ " fpsLimit=" + client.options.framerateLimit().get() + " vsync=" + client.options.enableVsync().get();
			return;
		}
		if (created || client.gui.overlay() != null || client.gui.screen() == null) return;
		// Test only: sit on the Create World screen first, as a player would.
		if (VIA_SCREEN > 0) {
			if (screenTicks < 0) {
				screenTicks = 0;
				CreateWorldScreen.openFresh(client, () -> {});
				return;
			}
			if (!(client.gui.screen() instanceof CreateWorldScreen) || ++screenTicks < VIA_SCREEN * 20) return;
			Ferrite.LOGGER.info("[autotest] warm-up stages\n{}", ChunkStageTiming.report());
			ChunkStageTiming.reset();
			Ferrite.LOGGER.info("[autotest] left the Create World screen after {} ticks, warm-up done={}", screenTicks, CreateWarmup.done);
		}
		created = true;
		create(client, WORLD);
	}

	private static void create(Minecraft client, String world) {
		try {
			deleteOldWorld(client.getLevelSource().getBaseDir().resolve(world));
		} catch (IOException e) {
			Ferrite.LOGGER.error("[autotest] could not clear the old test world", e);
			AutoTest.abort("could not delete saves/" + world + ": " + e);
			return;
		}
		LevelSettings settings = new LevelSettings(world, GameType.SPECTATOR, LevelSettings.DifficultySettings.DEFAULT, true, WorldDataConfiguration.DEFAULT);
		client.createWorldOpenFlows().createFreshLevel(world, settings, new WorldOptions(world.equals(WORLD) ? SEED : SEED + Long.getLong("ferrite.autotest.twice.seedOffset", 0L), true, false),
				WorldPresets::createNormalWorldDimensions, client.gui.screen());
	}

	private static void deleteOldWorld(Path dir) throws IOException {
		if (!Files.isDirectory(dir) || !dir.getFileName().toString().startsWith(WORLD)) return;
		try (Stream<Path> walk = Files.walk(dir)) {
			for (Path p : walk.sorted(Comparator.reverseOrder()).toList()) Files.delete(p);
		}
	}
}
