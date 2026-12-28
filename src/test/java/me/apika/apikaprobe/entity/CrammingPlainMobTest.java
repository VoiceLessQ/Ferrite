package me.apika.apikaprobe.entity;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import net.minecraft.SharedConstants;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.entity.ambient.Bat;
import net.minecraft.world.entity.animal.golem.IronGolem;
import net.minecraft.world.entity.animal.parrot.Parrot;
import net.minecraft.world.entity.monster.Creeper;
import net.minecraft.world.entity.monster.Shulker;
import net.minecraft.world.entity.monster.cubemob.Slime;
import net.minecraft.world.entity.monster.cubemob.SulfurCube;
import net.minecraft.world.entity.monster.warden.Warden;
import net.minecraft.world.entity.monster.zombie.Husk;
import net.minecraft.world.entity.monster.zombie.Zombie;
import net.minecraft.world.entity.npc.villager.Villager;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

class CrammingPlainMobTest {
	@BeforeAll
	static void bootstrap() {
		SharedConstants.tryDetectVersion();
		Bootstrap.bootStrap();
	}

	@Test
	void mobsWithTheirOwnContactRulesStayWithVanilla() {
		for (Class<?> c : List.of(Zombie.class, Husk.class, Creeper.class, Villager.class, Slime.class)) {
			assertTrue(CrammingDispatcher.PLAIN.get(c), c.getName());
		}
		for (Class<?> c : List.of(IronGolem.class, Warden.class, Parrot.class, SulfurCube.class, Shulker.class, Bat.class)) {
			assertFalse(CrammingDispatcher.PLAIN.get(c), c.getName());
		}
	}
}
