package me.apika.apikaprobe.monitor;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class PreChunkDispatcherTest {
	@Test
	void requestsFromTheLastWorldDoNotBlockTheNext() {
		PreChunkDispatcher.reset();
		assertFalse(PreChunkDispatcher.submittedRecently(7L, 50_000L));
		assertTrue(PreChunkDispatcher.submittedRecently(7L, 50_019L));
		assertFalse(PreChunkDispatcher.submittedRecently(7L, 50_020L));
		PreChunkDispatcher.reset();
		assertFalse(PreChunkDispatcher.submittedRecently(7L, 100L));
	}
}
