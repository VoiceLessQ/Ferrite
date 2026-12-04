package me.apika.apikaprobe.mixin.client;

import me.apika.apikaprobe.worldgen.CreateWarmup;

import net.minecraft.client.gui.screens.worldselection.CreateWorldScreen;
import net.minecraft.client.gui.screens.worldselection.WorldCreationContext;
import net.minecraft.client.gui.screens.worldselection.WorldCreationUiState;

import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(CreateWorldScreen.class)
public abstract class CreateWorldScreenWarmupMixin {
	@Shadow
	@Final
	private WorldCreationUiState uiState;

	@Inject(method = "init", at = @At("RETURN"))
	private void ferrite$warmup(CallbackInfo ci) {
		if (!CreateWarmup.ENABLED) return;
		WorldCreationContext settings = uiState.getSettings();
		CreateWarmup.start(settings.worldgenLoadContext(), settings.selectedDimensions().overworld());
	}
}
