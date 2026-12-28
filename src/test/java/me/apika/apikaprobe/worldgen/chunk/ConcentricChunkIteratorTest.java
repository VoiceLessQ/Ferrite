package me.apika.apikaprobe.worldgen.chunk;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import net.minecraft.world.level.ChunkPos;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

class ConcentricChunkIteratorTest {
	private static final int RADIUS = 24;
	private static final int IN_FLIGHT = 200;

	// A stop can lose every request still in flight, so a resume has to hand those out again.
	@ParameterizedTest
	@EnumSource(ChunkOrder.class)
	void resumeRepeatsWhatWasInFlight(ChunkOrder order) {
		for (int stopAt : List.of(0, 1, 150, 1201, 1900, 2401)) {
			ConcentricChunkIterator first = new ConcentricChunkIterator(3, -7, RADIUS, order);
			Set<ChunkPos> finished = new HashSet<>();
			for (int i = 0; i < stopAt; i++) {
				ChunkPos pos = first.next();
				if (i < stopAt - IN_FLIGHT) finished.add(pos);
			}
			ConcentricChunkIterator second = new ConcentricChunkIterator(3, -7, RADIUS, first.snapshot());
			while (second.hasNext()) finished.add(second.next());
			assertEquals(first.totalChunks(), finished.size(), order + " stopped at " + stopAt);
			assertTrue(finished.stream().allMatch(p -> Math.abs(p.x() - 3) <= RADIUS && Math.abs(p.z() + 7) <= RADIUS));
		}
	}
}
