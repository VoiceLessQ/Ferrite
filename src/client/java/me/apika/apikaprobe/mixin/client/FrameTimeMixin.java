package me.apika.apikaprobe.mixin.client;

import me.apika.apikaprobe.monitor.FrameStats;
import net.minecraft.client.Minecraft;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Minecraft.class)
public class FrameTimeMixin {
	// Once per rendered frame; a null check unless the auto test is recording.
	@Inject(method = "runTick", at = @At("HEAD"))
	private void ferrite$frame(boolean advanceGameTime, CallbackInfo ci) {
		FrameStats.frame();
	}
}
