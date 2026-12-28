package me.apika.apikaprobe.spatial;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import net.minecraft.SharedConstants;
import net.minecraft.server.Bootstrap;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.animal.happyghast.HappyGhast;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.monster.Shulker;
import net.minecraft.world.entity.monster.zombie.Zombie;
import net.minecraft.world.entity.projectile.hurtingprojectile.windcharge.WindCharge;
import net.minecraft.world.entity.vehicle.boat.Boat;
import net.minecraft.world.entity.vehicle.boat.ChestRaft;
import net.minecraft.world.entity.vehicle.minecart.Minecart;
import net.minecraft.world.level.Level;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

class ColliderSkipTest {
	@BeforeAll
	static void bootstrap() {
		SharedConstants.tryDetectVersion();
		Bootstrap.bootStrap();
	}

	// Stand-ins for entities of another mod.
	private static class SolidMob extends Zombie {
		SolidMob(EntityType<? extends Zombie> type, Level level) {
			super(type, level);
		}

		@Override
		public boolean canBeCollidedWith(Entity other) {
			return true;
		}
	}

	private static class SolidMobChild extends SolidMob {
		SolidMobChild(EntityType<? extends Zombie> type, Level level) {
			super(type, level);
		}
	}

	private static class PickyMob extends Zombie {
		PickyMob(EntityType<? extends Zombie> type, Level level) {
			super(type, level);
		}

		@Override
		public boolean canCollideWith(Entity entity) {
			return entity instanceof Zombie;
		}
	}

	@Test
	void solidEntities() {
		for (Class<?> c : List.of(Boat.class, ChestRaft.class, Shulker.class, HappyGhast.class, SolidMob.class, SolidMobChild.class)) {
			assertTrue(ColliderSkip.HARD.get(c), c.getName());
		}
		for (Class<?> c : List.of(Zombie.class, ItemEntity.class, Minecart.class, ServerPlayer.class, WindCharge.class, PickyMob.class)) {
			assertFalse(ColliderSkip.HARD.get(c), c.getName());
		}
	}

	@Test
	void sourcesThatAcceptMore() {
		for (Class<?> c : List.of(Boat.class, ChestRaft.class, Minecart.class, PickyMob.class)) {
			assertTrue(ColliderSkip.WIDENING.get(c), c.getName());
		}
		for (Class<?> c : List.of(Zombie.class, ItemEntity.class, Shulker.class, ServerPlayer.class, WindCharge.class, SolidMob.class)) {
			assertFalse(ColliderSkip.WIDENING.get(c), c.getName());
		}
	}
}
