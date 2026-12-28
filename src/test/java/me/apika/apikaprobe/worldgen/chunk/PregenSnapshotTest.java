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

	private Path write(int emitted) throws IOException {
		Path file = dir.resolve(PregenSnapshot.SNAPSHOT_FILE);
		new PregenSnapshot("w", 3, -7, 60, new ConcentricChunkIterator.State(4, 1, 2, emitted, ChunkOrder.BLOCK)).writeTo(file);
		return file;
	}

	private static int emitted(Path file) {
		return PregenSnapshot.readFrom(file).orElseThrow().iteratorState().emitted();
	}

	@Test
	void crashWalksTheAreaAgain() throws IOException {
		assertEquals(0, emitted(write(5000)));
	}

	@Test
	void savedStopKeepsThePosition() throws IOException {
		Path file = write(5000);
		PregenSnapshot.markSaved(file);
		PregenSnapshot snap = PregenSnapshot.readFrom(file).orElseThrow();
		assertEquals(new ConcentricChunkIterator.State(4, 1, 2, 5000, ChunkOrder.BLOCK), snap.iteratorState());
		assertEquals(60, snap.radius());
	}

	@Test
	void nextCheckpointDropsTheSavedMark() throws IOException {
		PregenSnapshot.markSaved(write(5000));
		assertEquals(0, emitted(write(5100)));
	}

	@Test
	void markSavedWithoutSnapshotCreatesNothing() throws IOException {
		Path file = dir.resolve(PregenSnapshot.SNAPSHOT_FILE);
		PregenSnapshot.markSaved(file);
		assertFalse(Files.exists(file));
		assertTrue(PregenSnapshot.readFrom(file).isEmpty());
	}
}
