package me.apika.apikaprobe.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import net.minecraft.world.level.levelgen.Beardifier;
import net.minecraft.world.level.levelgen.densityfunction.DensityBuffer;
import net.minecraft.world.level.levelgen.densityfunction.DensityVolume;
import net.minecraft.world.level.levelgen.densityfunction.SamplerContext;

import me.apika.apikaprobe.worldgen.BeardRegions;

// Hands the Beardifier volume fill to BeardRegions when it is on; one call per chunk volume, require 0.
@Mixin(Beardifier.class)
public abstract class BeardifierRegionMixin {

	@Inject(method = "sampleVolume", at = @At("HEAD"), cancellable = true, require = 0)
	private void ferrite$walk(SamplerContext context, DensityBuffer outputBuffer, DensityVolume volume, CallbackInfo ci) {
		if (BeardRegions.sampleVolume((Beardifier) (Object) this, outputBuffer, volume)) {
			ci.cancel();
		}
	}
}
