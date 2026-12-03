package me.apika.apikaprobe;

import me.apika.apikaprobe.bridge.Ferrite;
import me.apika.apikaprobe.monitor.AutoTest;

import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.client.Minecraft;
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

	public static void register() {
		if (!AutoTest.REQUESTED) return;
		ClientTickEvents.END_CLIENT_TICK.register(AutoTestClient::onTick);
	}

	private static void onTick(Minecraft client) {
		if (AutoTest.finished) {
			client.stop();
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
		created = true;
		try {
			deleteOldWorld(client.getLevelSource().getBaseDir().resolve(WORLD));
		} catch (IOException e) {
			Ferrite.LOGGER.error("[autotest] could not clear the old test world", e);
			AutoTest.abort("could not delete saves/" + WORLD + ": " + e);
			return;
		}
		LevelSettings settings = new LevelSettings(WORLD, GameType.SPECTATOR, LevelSettings.DifficultySettings.DEFAULT, true, WorldDataConfiguration.DEFAULT);
		client.createWorldOpenFlows().createFreshLevel(WORLD, settings, new WorldOptions(SEED, true, false),
				WorldPresets::createNormalWorldDimensions, client.gui.screen());
	}

	private static void deleteOldWorld(Path dir) throws IOException {
		if (!Files.isDirectory(dir) || !dir.getFileName().toString().equals(WORLD)) return;
		try (Stream<Path> walk = Files.walk(dir)) {
			for (Path p : walk.sorted(Comparator.reverseOrder()).toList()) Files.delete(p);
		}
	}
}
