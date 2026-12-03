package me.apika.apikaprobe.tools;

import me.apika.apikaprobe.bridge.Ferrite;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtIo;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;

/** -Dferrite.atomicSave=on, or the queued open save: saved data goes to a temp file and is renamed over the old one. */
public final class AtomicSave {
	private AtomicSave() {}

	// The queued open save needs this: without it a kill in the first second left world_gen_settings.dat empty.
	private static final String DEFAULT = "queued".equals(System.getProperty("ferrite.openSave")) ? "on" : "off";
	public static volatile boolean on = "on".equals(System.getProperty("ferrite.atomicSave", DEFAULT));

	public static void write(CompoundTag tag, Path path) throws IOException {
		if (!on) {
			NbtIo.writeCompressed(tag, path);
			return;
		}
		Path temp = path.resolveSibling(path.getFileName() + ".tmp");
		NbtIo.writeCompressed(tag, temp);
		try {
			Files.move(temp, path, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
		} catch (IOException e) {
			// No atomic rename here: write in place as vanilla does and stop trying.
			on = false;
			Ferrite.LOGGER.warn("[ferrite] atomic save is off for this session, rename failed for {}", path.getFileName(), e);
			Files.deleteIfExists(temp);
			NbtIo.writeCompressed(tag, path);
		}
	}
}
