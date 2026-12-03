package me.apika.apikaprobe.mixin;

import me.apika.apikaprobe.tools.AtomicSave;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.level.storage.SavedDataStorage;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

import java.io.IOException;
import java.nio.file.Path;

@Mixin(SavedDataStorage.class)
public class SavedDataStorageAtomicMixin {
	@Redirect(method = "tryWrite",
			at = @At(value = "INVOKE", target = "Lnet/minecraft/nbt/NbtIo;writeCompressed(Lnet/minecraft/nbt/CompoundTag;Ljava/nio/file/Path;)V"))
	private void ferrite$atomicWrite(CompoundTag tag, Path path) throws IOException {
		AtomicSave.write(tag, path);
	}
}
