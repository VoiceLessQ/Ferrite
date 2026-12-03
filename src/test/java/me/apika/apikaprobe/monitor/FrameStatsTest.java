package me.apika.apikaprobe.monitor;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

class FrameStatsTest {
	@Test
	void steadyFramesHaveNoStutter() {
		int[] micros = new int[600];
		java.util.Arrays.fill(micros, 10_000);
		FrameStats.Summary s = FrameStats.summarize(micros);
		assertEquals(600, s.frames());
		assertEquals(100.0, s.avgFps(), 0.01);
		assertEquals(100.0, s.low1Fps(), 0.01);
		assertEquals(0, s.stutters());
		assertEquals(0, s.hitches());
	}

	@Test
	void spikesCountAsStuttersAndHitches() {
		int[] micros = new int[1000];
		java.util.Arrays.fill(micros, 10_000);
		micros[10] = 25_000;
		micros[500] = 80_000;
		micros[900] = 19_000;
		FrameStats.Summary s = FrameStats.summarize(micros);
		assertEquals(2, s.stutters());
		assertEquals(1, s.hitches());
		assertEquals(80.0, s.maxMs(), 0.001);
		assertEquals(10.0, s.medianMs(), 0.001);
	}

	@Test
	void emptyRunIsAllZero() {
		assertEquals(0, FrameStats.summarize(new int[0]).frames());
	}
}
