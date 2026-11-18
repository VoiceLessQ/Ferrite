package me.apika.apikaprobe.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

import net.minecraft.world.level.levelgen.synth.GradientNoise;

@Mixin(GradientNoise.class)
public interface GradientNoiseAccessor {

	@Accessor("perms")
	byte[] ferrite$perms();

	@Accessor("offsetX")
	double ferrite$offsetX();

	@Accessor("offsetY")
	double ferrite$offsetY();

	@Accessor("offsetZ")
	double ferrite$offsetZ();
}
