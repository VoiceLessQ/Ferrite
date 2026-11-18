package me.apika.apikaprobe.mixin;

import java.util.List;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;
import org.spongepowered.asm.mixin.gen.Invoker;

import net.minecraft.world.level.levelgen.Beardifier;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.level.levelgen.structure.pools.JigsawJunction;

@Mixin(Beardifier.class)
public interface BeardifierAccessor {

	@Accessor("pieces")
	List<Beardifier.Rigid> ferrite$pieces();

	@Accessor("junctions")
	List<JigsawJunction> ferrite$junctions();

	@Accessor("affectedBox")
	BoundingBox ferrite$affectedBox();

	@Invoker("sampleValueUnchecked")
	float ferrite$sampleValueUnchecked(int blockX, int blockY, int blockZ);

	@Invoker("getBuryContribution")
	static float ferrite$bury(float dx, float dy, float dz) {
		throw new AssertionError();
	}

	@Invoker("getBeardContribution")
	static float ferrite$beard(int dx, int dy, int dz, int yToGround) {
		throw new AssertionError();
	}
}
