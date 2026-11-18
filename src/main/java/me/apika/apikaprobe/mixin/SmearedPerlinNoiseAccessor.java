package me.apika.apikaprobe.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

import net.minecraft.world.level.levelgen.synth.SmearedPerlinNoise;

@Mixin(SmearedPerlinNoise.class)
public interface SmearedPerlinNoiseAccessor {

	@Accessor("fudgeYScale")
	double ferrite$fudgeYScale();
}
