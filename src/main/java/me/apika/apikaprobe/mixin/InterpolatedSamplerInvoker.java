package me.apika.apikaprobe.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

import net.minecraft.world.level.levelgen.densityfunction.DensityBuffer;
import net.minecraft.world.level.levelgen.densityfunction.DensityVolume;
import net.minecraft.world.level.levelgen.densityfunction.SamplerContext;

@Mixin(targets = "net.minecraft.world.level.levelgen.densityfunction.op.InterpolatedFunction$Sampler")
public interface InterpolatedSamplerInvoker {

	@Invoker("sampleWithBlockStep")
	void ferrite$sampleWithBlockStep(SamplerContext context, DensityBuffer outputBuffer, DensityVolume volume);
}
