package me.apika.apikaprobe.tools;

import java.io.IOException;
import java.nio.file.DirectoryIteratorException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.time.Duration;
import java.time.Instant;

/** Clears unpacked native libraries of earlier launches: Windows cannot delete a loaded one at exit, and a killed game never tries. */
public final class NativeTemp {
	private NativeTemp() {}

	public static final String PREFIX = "ferrite_rust_mod_";
	// Younger files may belong to a game that is still running.
	private static final Duration MIN_AGE = Duration.ofDays(1);

	public static int sweep(Path dir) {
		FileTime cutoff = FileTime.from(Instant.now().minus(MIN_AGE));
		int deleted = 0;
		try (DirectoryStream<Path> files = Files.newDirectoryStream(dir, PREFIX + "*")) {
			for (Path file : files) {
				try {
					if (Files.isRegularFile(file) && Files.getLastModifiedTime(file).compareTo(cutoff) < 0) {
						Files.delete(file);
						deleted++;
					}
				} catch (IOException e) {
					// Still loaded by another game, or not ours to delete.
				}
			}
		} catch (IOException | DirectoryIteratorException | SecurityException e) {
			// Leftovers cost disk space only.
		}
		return deleted;
	}
}
