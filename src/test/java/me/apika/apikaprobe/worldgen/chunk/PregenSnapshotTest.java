package me.apika.apikaprobe.worldgen.chunk;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class PregenSnapshotTest {
	@TempDir
	Path dir;

	@Test
	void readsBackWhatWasWritten() throws IOException {
		Path file = dir.resolve(PregenSnapshot.SNAPSHOT_FILE);
		PregenSnapshot snap = new PregenSnapshot("w", 3, -7, 60, new ConcentricChunkIterator.State(4, 1, 2, 5000, ChunkOrder.BLOCK));
		snap.writeTo(file);
		snap.writeTo(file);
		assertEquals(snap, PregenSnapshot.readFrom(file).orElseThrow());
		assertFalse(Files.exists(dir.resolve(PregenSnapshot.SNAPSHOT_FILE + ".tmp")));
	}

	@Test
	void cutOffFileIsIgnored() throws IOException {
		Path file = dir.resolve(PregenSnapshot.SNAPSHOT_FILE);
		Files.writeString(file, "worldName=w\ncenterX=3\n");
		assertTrue(PregenSnapshot.readFrom(file).isEmpty());
	}
}
