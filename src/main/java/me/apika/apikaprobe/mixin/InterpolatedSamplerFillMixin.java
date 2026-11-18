package me.apika.apikaprobe.mixin;

import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import net.minecraft.world.level.levelgen.densityfunction.DensityBuffer;
import net.minecraft.world.level.levelgen.densityfunction.DensitySampler;
import net.minecraft.world.level.levelgen.densityfunction.DensityVolume;
import net.minecraft.world.level.levelgen.densityfunction.SamplerContext;

import me.apika.apikaprobe.worldgen.CellFill;

// Hands an interpolated node's block-step fill to CellFill when it is on; a few calls per chunk, require 0.
@Mixin(targets = "net.minecraft.world.level.levelgen.densityfunction.op.InterpolatedFunction$Sampler")
public abstract class InterpolatedSamplerFillMixin {

	@Shadow @Final private DensitySampler input;
	@Shadow @Final private int cellSizeXz;
	@Shadow @Final private int cellSizeY;
	@Shadow @Final private float cellSizeXzInv;
	@Shadow @Final private float cellSizeYInv;

	@Inject(method = "sampleWithBlockStep", at = @At("HEAD"), cancellable = true, require = 0)
	private void ferrite$fill(SamplerContext context, DensityBuffer outputBuffer, DensityVolume volume, CallbackInfo ci) {
		if (CellFill.sampleWithBlockStep(this, this.input, this.cellSizeXz, this.cellSizeY, this.cellSizeXzInv, this.cellSizeYInv,
				context, outputBuffer, volume)) {
			ci.cancel();
		}
	}
}
