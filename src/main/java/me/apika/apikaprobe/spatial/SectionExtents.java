package me.apika.apikaprobe.spatial;

import net.minecraft.world.phys.AABB;

/**
 * Duck interface mixed into EntitySection: tracks how far the bounding
 * boxes of its members reach from their positions, sideways, up and
 * down, so the position filter can pad the query box. Monotonic per section
 * lifetime; sections are discarded when empty, which resets naturally.
 */
public interface SectionExtents {
	/** Widens the padding to cover this box of an entity at this position. */
	void ferrite$growReach(AABB bb, double x, double y, double z);

	/** Section min block corner, stamped at creation by the storage hook. */
	void ferrite$setOrigin(int x, int y, int z);

	int ferrite$originX();

	int ferrite$originY();

	int ferrite$originZ();

	SectionGrid ferrite$grid();

	void ferrite$setGrid(SectionGrid grid);
}
