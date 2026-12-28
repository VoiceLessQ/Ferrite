package me.apika.apikaprobe.spatial;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class EntityCellIndexTest {
	@Test
	void hugeBoundsStayOnTheirOwnSideAfterPadding() {
		int origin = 30_000_000;
		for (double huge : new double[] {3.0e9, 1.0e300, Double.POSITIVE_INFINITY}) {
			assertTrue(EntityCellIndex.blockBound(huge) + 1 + origin > origin);
			assertTrue(EntityCellIndex.blockBound(-huge) - 1 - origin < -origin);
		}
		assertEquals(-3, EntityCellIndex.blockBound(-2.5));
	}
}
