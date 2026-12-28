package me.apika.apikaprobe.mixin;

import java.util.Collection;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import net.minecraft.core.BlockPos;
import net.minecraft.util.AbortableIterationConsumer;
import net.minecraft.util.Continuation;
import net.minecraft.util.ClassInstanceMultiMap;
import net.minecraft.world.level.entity.EntityAccess;
import net.minecraft.world.level.entity.EntitySection;
import net.minecraft.world.level.entity.EntityTypeTest;
import net.minecraft.world.phys.AABB;

import me.apika.apikaprobe.bridge.Ferrite;
import me.apika.apikaprobe.spatial.CellHolder;
import me.apika.apikaprobe.spatial.EntityCellIndex;
import me.apika.apikaprobe.spatial.SectionExtents;

/**
 * Position filter for EntitySection.getEntities (both overloads), gated
 * by {@link EntityCellIndex#ENABLED}. Replicates vanilla's loop exactly
 * (same list, same order, same abort semantics) but skips entities whose
 * cached position cannot put their box inside the query box, padded by
 * the section's largest box reach plus one block of floor slack. Entities with an unset cache (Long.MIN_VALUE) always pass.
 */
@Mixin(EntitySection.class)
public abstract class EntitySectionMixin implements SectionExtents {
	@Shadow private ClassInstanceMultiMap<EntityAccess> storage;

	// How far member boxes reach from their positions.
	@Unique private double ferrite$reachXZ;
	@Unique private double ferrite$reachUp;
	@Unique private double ferrite$reachDown;
	@Unique private int ferrite$originX;
	@Unique private int ferrite$originY;
	@Unique private int ferrite$originZ;
	@Unique private me.apika.apikaprobe.spatial.SectionGrid ferrite$grid;

	/** Sections at or above this many entities get a bitset grid. */
	@Unique private static final int GRID_MIN = 32;

	@Override
	public void ferrite$setOrigin(int x, int y, int z) {
		ferrite$originX = x;
		ferrite$originY = y;
		ferrite$originZ = z;
	}

	@Override
	public int ferrite$originX() {
		return ferrite$originX;
	}

	@Override
	public int ferrite$originY() {
		return ferrite$originY;
	}

	@Override
	public int ferrite$originZ() {
		return ferrite$originZ;
	}

	@Override
	public me.apika.apikaprobe.spatial.SectionGrid ferrite$grid() {
		return ferrite$grid;
	}

	@Override
	public void ferrite$setGrid(me.apika.apikaprobe.spatial.SectionGrid grid) {
		ferrite$grid = grid;
	}

	@Override
	public void ferrite$growReach(AABB bb, double x, double y, double z) {
		ferrite$reachXZ = Math.max(ferrite$reachXZ,
				Math.max(Math.max(bb.maxX - x, x - bb.minX), Math.max(bb.maxZ - z, z - bb.minZ)));
		ferrite$reachUp = Math.max(ferrite$reachUp, bb.maxY - y);
		ferrite$reachDown = Math.max(ferrite$reachDown, y - bb.minY);
	}

	@Inject(method = "add", at = @At("HEAD"))
	private void ferrite$onAdd(EntityAccess entity, org.spongepowered.asm.mixin.injection.callback.CallbackInfo ci) {
		long packed = entity.blockPosition().asLong();
		if (entity instanceof CellHolder holder) {
			holder.ferrite$setPackedPos(packed);
			holder.ferrite$setSection(this);
		}
		// An entity that jumped here still has the box of its old position; its setBoundingBox call follows and counts.
		AABB bb = entity.getBoundingBox();
		if (entity instanceof net.minecraft.world.entity.Entity e && bb.inflate(0.5).contains(e.position())) {
			ferrite$growReach(bb, e.getX(), e.getY(), e.getZ());
		} else {
			ferrite$reachXZ = Math.max(ferrite$reachXZ, Math.max(bb.getXsize(), bb.getZsize()) * 0.5);
			ferrite$reachUp = Math.max(ferrite$reachUp, bb.getYsize());
		}
		if (ferrite$grid != null) {
			// Appended at list tail: index = size before this add.
			ferrite$grid.onAdd(entity, ferrite$list().size(), packed);
		}
	}

	@Inject(method = "remove", at = @At("HEAD"))
	private void ferrite$onRemove(EntityAccess entity, CallbackInfoReturnable<Boolean> cir) {
		if (entity instanceof CellHolder holder) holder.ferrite$setSection(null);
		if (ferrite$grid != null) {
			// List indices shift; rebuild lazily on next query.
			ferrite$grid.markDirty();
		}
	}

	@SuppressWarnings("unchecked")
	@Unique
	private java.util.List<EntityAccess> ferrite$list() {
		return ((ClassInstanceMultiMapAccessor<EntityAccess>) (Object) storage).ferrite$allInstances();
	}

	@Inject(method = "getEntities(Lnet/minecraft/world/phys/AABB;Lnet/minecraft/util/AbortableIterationConsumer;)Lnet/minecraft/util/Continuation;",
			at = @At("HEAD"), cancellable = true)
	private void ferrite$filteredPlain(AABB bb, AbortableIterationConsumer<EntityAccess> consumer,
			CallbackInfoReturnable<Continuation> cir) {
		if (!EntityCellIndex.ENABLED) return;
		java.util.List<EntityAccess> list = ferrite$list();
		if (ferrite$grid == null && list.size() >= GRID_MIN) {
			ferrite$grid = new me.apika.apikaprobe.spatial.SectionGrid(
					list.size() + 64, ferrite$originX, ferrite$originY, ferrite$originZ);
			ferrite$grid.rebuild(list);
		}
		if (ferrite$grid != null) {
			if (ferrite$grid.dirty()) {
				if (list.size() < GRID_MIN / 2) {
					ferrite$grid = null;
					cir.setReturnValue(ferrite$run(storage, null, bb, consumer));
					return;
				}
				if (list.size() > ferrite$grid.capacity()) {
					// Section outgrew the bitset; reallocate before rebuild.
					ferrite$grid = new me.apika.apikaprobe.spatial.SectionGrid(
							list.size() + 64, ferrite$originX, ferrite$originY, ferrite$originZ);
				}
				ferrite$grid.rebuild(list);
			}
			if (ferrite$grid.dirty()) {
				// Still dirty after rebuild: never trust a dirty grid.
				cir.setReturnValue(ferrite$run(storage, null, bb, consumer));
				return;
			}
			cir.setReturnValue(ferrite$gridRun(list, bb, consumer));
			return;
		}
		cir.setReturnValue(ferrite$run(storage, null, bb, consumer));
	}

	/** Grid-backed plain query: visit only candidate indices, vanilla order. */
	@SuppressWarnings({"unchecked", "rawtypes"})
	@Unique
	private Continuation ferrite$gridRun(java.util.List<EntityAccess> list,
			AABB bb, AbortableIterationConsumer consumer) {
		boolean oracle = EntityCellIndex.ORACLE_RATE > 0
				&& ++EntityCellIndex.queryCounter % EntityCellIndex.ORACLE_RATE == 0;
		int minX = EntityCellIndex.blockBound(bb.minX - ferrite$reachXZ) - 1 - ferrite$originX;
		int maxX = EntityCellIndex.blockBound(bb.maxX + ferrite$reachXZ) + 1 - ferrite$originX;
		int minZ = EntityCellIndex.blockBound(bb.minZ - ferrite$reachXZ) - 1 - ferrite$originZ;
		int maxZ = EntityCellIndex.blockBound(bb.maxZ + ferrite$reachXZ) + 1 - ferrite$originZ;
		int minY = EntityCellIndex.blockBound(bb.minY - ferrite$reachUp) - 1 - ferrite$originY;
		int maxY = EntityCellIndex.blockBound(bb.maxY + ferrite$reachDown) + 1 - ferrite$originY;

		if (oracle) {
			// Collect candidates from the grid, compare against a full
			// vanilla walk, log divergence, then deliver the vanilla truth.
			java.util.ArrayList<EntityAccess> actual = new java.util.ArrayList<>();
			ferrite$grid.query(minX, minY, minZ, maxX, maxY, maxZ, idx -> {
				EntityAccess e = list.get(idx);
				if (e.getBoundingBox().intersects(bb)) actual.add(e);
				return true;
			});
			java.util.ArrayList<EntityAccess> expected = new java.util.ArrayList<>();
			for (EntityAccess e : list) {
				if (e.getBoundingBox().intersects(bb)) expected.add(e);
			}
			EntityCellIndex.oracleChecks++;
			if (!expected.equals(actual)) {
				// Cap log spam; the 5 s counter line carries the running total.
				if (EntityCellIndex.oracleMismatches.incrementAndGet() <= 8) {
					Ferrite.LOGGER.warn(
							"[entity-query-cache] GRID MISMATCH: expected {} actual {} box={}",
							expected.size(), actual.size(), bb);
				}
				EntityCellIndex.tripOff("oracle mismatch");
			}
			for (EntityAccess e : expected) {
				EntityCellIndex.delivered++;
				if (consumer.accept(e).shouldAbort()) {
					return Continuation.ABORT;
				}
			}
			return Continuation.CONTINUE;
		}

		boolean completed = ferrite$grid.query(minX, minY, minZ, maxX, maxY, maxZ, idx -> {
			EntityAccess e = list.get(idx);
			EntityCellIndex.scanned++;
			if (e.getBoundingBox().intersects(bb)) {
				EntityCellIndex.delivered++;
				return !consumer.accept(e).shouldAbort();
			}
			return true;
		});
		return completed
				? Continuation.CONTINUE
				: Continuation.ABORT;
	}

	@SuppressWarnings({"unchecked", "rawtypes"})
	@Inject(method = "getEntities(Lnet/minecraft/world/level/entity/EntityTypeTest;Lnet/minecraft/world/phys/AABB;Lnet/minecraft/util/AbortableIterationConsumer;)Lnet/minecraft/util/Continuation;",
			at = @At("HEAD"), cancellable = true)
	private void ferrite$filteredTyped(EntityTypeTest type, AABB bb, AbortableIterationConsumer consumer,
			CallbackInfoReturnable<Continuation> cir) {
		if (!EntityCellIndex.ENABLED) return;
		Collection<? extends EntityAccess> found = storage.find(type.getBaseClass());
		EntityCellIndex.typedQueries++;
		if (found.isEmpty()) {
			cir.setReturnValue(Continuation.CONTINUE);
			return;
		}
		EntityCellIndex.typedScanned += found.size();
		cir.setReturnValue(ferrite$run(found, type, bb, consumer));
	}

	/**
	 * One loop serving both overloads. type == null means the plain
	 * overload (no cast test). Oracle: on sampled queries, run the
	 * intersect test on filter-skipped entities too; a skipped entity
	 * that intersects is a MISMATCH (wrongly excluded).
	 */
	@SuppressWarnings({"unchecked", "rawtypes"})
	@Unique
	private Continuation ferrite$run(Collection<? extends EntityAccess> list,
			EntityTypeTest type, AABB bb, AbortableIterationConsumer consumer) {
		boolean oracle = EntityCellIndex.ORACLE_RATE > 0
				&& ++EntityCellIndex.queryCounter % EntityCellIndex.ORACLE_RATE == 0;

		// Filter bounds: query box padded by the largest box any member
		// could project from its feet position, plus 1 block floor slack.
		int minX = EntityCellIndex.blockBound(bb.minX - ferrite$reachXZ) - 1;
		int maxX = EntityCellIndex.blockBound(bb.maxX + ferrite$reachXZ) + 1;
		int minZ = EntityCellIndex.blockBound(bb.minZ - ferrite$reachXZ) - 1;
		int maxZ = EntityCellIndex.blockBound(bb.maxZ + ferrite$reachXZ) + 1;
		int minY = EntityCellIndex.blockBound(bb.minY - ferrite$reachUp) - 1;
		int maxY = EntityCellIndex.blockBound(bb.maxY + ferrite$reachDown) + 1;

		// A packed position holds 12 bits of y; sections past that range skip the height test.
		boolean packedY = ferrite$originY >= -2048 && ferrite$originY <= 2047;
		for (EntityAccess entity : list) {
			EntityCellIndex.scanned++;
			long packed = entity instanceof CellHolder holder ? holder.ferrite$packedPos() : Long.MIN_VALUE;
			boolean pass = true;
			if (packed != Long.MIN_VALUE) {
				int x = BlockPos.getX(packed);
				int y = BlockPos.getY(packed);
				int z = BlockPos.getZ(packed);
				pass = x >= minX && x <= maxX && z >= minZ && z <= maxZ && (!packedY || (y >= minY && y <= maxY));
			}
			if (!pass) {
				EntityCellIndex.filteredOut++;
				boolean wronglySkipped = false;
				if (oracle) {
					EntityCellIndex.oracleChecks++;
					if (entity.getBoundingBox().intersects(bb)
							&& (type == null || type.tryCast(entity) != null)) {
						EntityCellIndex.oracleMismatches.incrementAndGet();
						Ferrite.LOGGER.warn(
								"[entity-query-cache] MISMATCH: filter skipped intersecting entity {} pos={} box={}",
								entity, BlockPos.of(packed), bb);
						EntityCellIndex.tripOff("oracle mismatch");
						wronglySkipped = true;
					}
				}
				// A wrongly skipped entity still goes to the consumer, as vanilla would.
				if (!wronglySkipped) continue;
			}
			if (type != null) {
				Object cast = type.tryCast(entity);
				if (cast == null) continue;
				if (entity.getBoundingBox().intersects(bb)) {
					EntityCellIndex.delivered++;
					if (consumer.accept(cast).shouldAbort()) {
						return Continuation.ABORT;
					}
				}
			} else if (entity.getBoundingBox().intersects(bb)) {
				EntityCellIndex.delivered++;
				if (consumer.accept(entity).shouldAbort()) {
					return Continuation.ABORT;
				}
			}
		}
		return Continuation.CONTINUE;
	}
}
