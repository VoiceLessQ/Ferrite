package me.apika.apikaprobe.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

import net.minecraft.nbt.CompoundTag;

@Mixin(targets = "net.minecraft.world.level.chunk.storage.IOWorker$PendingStore")
public interface IOWorkerPendingStoreAccessor {

	@Accessor("data")
	CompoundTag ferrite$data();
}
