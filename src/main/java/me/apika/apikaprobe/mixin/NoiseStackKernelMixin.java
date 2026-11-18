package me.apika.apikaprobe.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

import net.minecraft.world.level.levelgen.densityfunction.DensityBuffer;
import net.minecraft.world.level.levelgen.densityfunction.DensityVolume;
import net.minecraft.world.level.levelgen.synth.Noise;

import me.apika.apikaprobe.worldgen.NoiseKernel;

// Each NoiseStack layer's volume fill goes through NoiseKernel, which hands exact Perlin layers to Rust; require 0.
@Mixin(targets = {
		"net.minecraft.world.level.levelgen.synth.NoiseStack",
		"net.minecraft.world.level.levelgen.synth.NoiseStack$Perlin",
		"net.minecraft.world.level.levelgen.synth.NoiseStack$SmearedPerlin" })
public abstract class NoiseStackKernelMixin {

	@Redirect(method = "addToVolume", require = 0, at = @At(value = "INVOKE",
			target = "Lnet/minecraft/world/level/levelgen/synth/Noise;addToVolume(Lnet/minecraft/world/level/levelgen/densityfunction/DensityBuffer;Lnet/minecraft/world/level/levelgen/densityfunction/DensityVolume;DDF)V"))
	private void ferrite$layer(Noise noise, DensityBuffer buffer, DensityVolume volume, double xzScale, double yScale, float amplitude) {
		NoiseKernel.addToVolume(noise, buffer, volume, xzScale, yScale, amplitude);
	}
}
