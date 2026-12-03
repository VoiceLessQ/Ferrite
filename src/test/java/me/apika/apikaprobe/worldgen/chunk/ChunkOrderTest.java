package me.apika.apikaprobe.worldgen.chunk;

import net.minecraft.world.level.ChunkPos;

import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ChunkOrderTest {

	@Test
	void everyOrderVisitsEachChunkOnce() {
		for (ChunkOrder order : ChunkOrder.values()) {
			for (int radius : new int[] { 0, 1, 15, 16, 40, 77 }) {
				ConcentricChunkIterator it = new ConcentricChunkIterator(-3, 9, radius, order);
				Set<Long> seen = new HashSet<>();
				while (it.hasNext()) {
					ChunkPos p = it.next();
					assertTrue(Math.abs(p.x() + 3) <= radius && Math.abs(p.z() - 9) <= radius, order + " left the square at radius " + radius);
					assertTrue(seen.add(ChunkPos.pack(p.x(), p.z())), order + " repeated a chunk at radius " + radius);
				}
				assertEquals((2 * radius + 1) * (2 * radius + 1), seen.size(), order + " radius " + radius);
			}
		}
	}

	@Test
	void blockOrderStartsAtTheCentre() {
		ChunkPos first = new ConcentricChunkIterator(0, 0, 100, ChunkOrder.BLOCK).next();
		assertTrue(Math.abs(first.x()) <= ChunkOrder.BLOCK_SIDE && Math.abs(first.z()) <= ChunkOrder.BLOCK_SIDE, "first chunk " + first);
	}

	@Test
	void resumedRunsCoverTheRest() {
		for (ChunkOrder order : new ChunkOrder[] { ChunkOrder.RING, ChunkOrder.BLOCK }) {
			ConcentricChunkIterator it = new ConcentricChunkIterator(0, 0, 60, order);
			Set<Long> seen = new HashSet<>();
			for (int i = 0; i < 5000; i++) {
				ChunkPos p = it.next();
				seen.add(ChunkPos.pack(p.x(), p.z()));
			}
			ConcentricChunkIterator resumed = new ConcentricChunkIterator(0, 0, 60, it.snapshot());
			while (resumed.hasNext()) {
				ChunkPos p = resumed.next();
				seen.add(ChunkPos.pack(p.x(), p.z()));
			}
			assertEquals(121 * 121, seen.size(), order + " lost chunks across a resume");
		}
	}
}
