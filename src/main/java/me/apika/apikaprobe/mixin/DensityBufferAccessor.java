package me.apika.apikaprobe.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

import net.minecraft.world.level.levelgen.densityfunction.DensityBuffer;

@Mixin(DensityBuffer.class)
public interface DensityBufferAccessor {

	@Accessor("values")
	float[] ferrite$values();
}
