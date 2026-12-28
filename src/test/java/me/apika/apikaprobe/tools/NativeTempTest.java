package me.apika.apikaprobe.tools;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.time.Duration;
import java.time.Instant;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class NativeTempTest {

	private static Path file(Path dir, String name, Duration age) throws IOException {
		Path p = Files.writeString(dir.resolve(name), "x");
		Files.setLastModifiedTime(p, FileTime.from(Instant.now().minus(age)));
		return p;
	}

	@Test
	void removesOnlyOldLibrariesOfOurs(@TempDir Path dir) throws IOException {
		Path old = file(dir, NativeTemp.PREFIX + "1.dll", Duration.ofDays(2));
		Path running = file(dir, NativeTemp.PREFIX + "2.dll", Duration.ofHours(3));
		Path other = file(dir, "rust_mod_3.dll", Duration.ofDays(30));
		assertEquals(1, NativeTemp.sweep(dir));
		assertFalse(Files.exists(old));
		assertTrue(Files.exists(running));
		assertTrue(Files.exists(other));
	}

	@Test
	void missingFolderIsIgnored(@TempDir Path dir) {
		assertEquals(0, NativeTemp.sweep(dir.resolve("gone")));
	}
}
