package me.apika.apikaprobe.mixin.client;

import me.apika.apikaprobe.OpenSave;
import net.minecraft.client.Minecraft;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Minecraft.class)
public class MinecraftOpenSaveMixin {
	// The level.dat write before the server starts goes behind when the save is queued.
	@Inject(method = "doWorldLoad", at = @At(value = "INVOKE",
			target = "Lnet/minecraft/world/level/storage/LevelStorageSource$LevelStorageAccess;saveDataTag(Lnet/minecraft/world/level/storage/WorldData;)V"))
	private void ferrite$deferFirstLevelData(CallbackInfo ci) {
		OpenSave.deferNextWrite();
	}
}
