package me.apika.apikaprobe.mixin;

import it.unimi.dsi.fastutil.longs.Long2ObjectLinkedOpenHashMap;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

import net.minecraft.server.level.ChunkHolder;
import net.minecraft.server.level.ChunkMap;

@Mixin(ChunkMap.class)
public interface ChunkMapPendingUnloadsAccessor {

	@Accessor("pendingUnloads")
	Long2ObjectLinkedOpenHashMap<ChunkHolder> ferrite$pendingUnloads();
}
