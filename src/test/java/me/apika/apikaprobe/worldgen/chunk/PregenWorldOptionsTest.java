package me.apika.apikaprobe.worldgen.chunk;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.util.OptionalInt;

import org.junit.jupiter.api.Test;

class PregenWorldOptionsTest {
	@Test
	void requestOnlyMatchesItsOwnFolder() {
		PregenWorldOptions.setRequest("New World (1)", 5);
		assertTrue(PregenWorldOptions.consumeRequestFor(
				PregenWorldOptions.folderName(Path.of("run/saves/New World/."))).isEmpty());
		String own = PregenWorldOptions.folderName(Path.of("run/saves/New World (1)/."));
		assertEquals(OptionalInt.of(5), PregenWorldOptions.consumeRequestFor(own));
		assertTrue(PregenWorldOptions.consumeRequestFor(own).isEmpty());
	}
}
