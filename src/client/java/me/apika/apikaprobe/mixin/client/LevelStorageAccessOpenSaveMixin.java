package me.apika.apikaprobe.mixin.client;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import me.apika.apikaprobe.OpenSave;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.level.storage.LevelStorageSource;
import org.spongepowered.asm.mixin.Mixin;

@Mixin(LevelStorageSource.LevelStorageAccess.class)
public class LevelStorageAccessOpenSaveMixin {
	@WrapMethod(method = "saveLevelData(Lnet/minecraft/nbt/CompoundTag;)V")
	private void ferrite$orderedLevelData(CompoundTag root, Operation<Void> original) {
		if (OpenSave.QUEUED) OpenSave.write(() -> original.call(root));
		else original.call(root);
	}
}
