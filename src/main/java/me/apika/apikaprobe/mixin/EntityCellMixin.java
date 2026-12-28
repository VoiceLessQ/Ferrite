package me.apika.apikaprobe.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import org.spongepowered.asm.mixin.Unique;

import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import me.apika.apikaprobe.spatial.CellHolder;
import me.apika.apikaprobe.spatial.SectionExtents;

/** Carries the cached packed block position for the spatial-query filter. */
@Mixin(Entity.class)
public abstract class EntityCellMixin implements CellHolder {
	@Unique private long ferrite$packedPos = Long.MIN_VALUE;
	@Unique private SectionExtents ferrite$section;

	@Shadow private Vec3 position;

	@Override
	public void ferrite$setSection(SectionExtents section) {
		ferrite$section = section;
	}

	// Every box change passes here, also resizing without a move; ModifyVariable allocates nothing.
	@ModifyVariable(method = "setBoundingBox", at = @At("HEAD"), argsOnly = true)
	private AABB ferrite$trackReach(AABB bb) {
		SectionExtents section = ferrite$section;
		if (section != null) section.ferrite$growReach(bb, position.x, position.y, position.z);
		return bb;
	}

	@Override
	public long ferrite$packedPos() {
		return ferrite$packedPos;
	}

	@Override
	public void ferrite$setPackedPos(long packed) {
		ferrite$packedPos = packed;
	}
}
