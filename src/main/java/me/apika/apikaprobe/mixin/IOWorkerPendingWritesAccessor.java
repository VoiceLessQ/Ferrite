package me.apika.apikaprobe.mixin;

import java.util.SequencedMap;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.chunk.storage.IOWorker;

@Mixin(IOWorker.class)
public interface IOWorkerPendingWritesAccessor {

	@Accessor("pendingWrites")
	SequencedMap<ChunkPos, ?> ferrite$pendingWrites();
}
