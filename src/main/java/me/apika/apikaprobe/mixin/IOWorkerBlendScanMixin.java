package me.apika.apikaprobe.mixin;

import java.util.BitSet;
import java.util.SequencedMap;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicBoolean;

import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import me.apika.apikaprobe.worldgen.BlendScan;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.util.thread.PriorityConsecutiveExecutor;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.chunk.storage.IOWorker;
import net.minecraft.world.level.chunk.storage.RegionFileStorage;

// Hands the once-per-region blending scan to BlendScan when it is on, and times vanilla's when it is off; require 0.
@Mixin(IOWorker.class)
public abstract class IOWorkerBlendScanMixin {

	@Shadow
	@Final
	private AtomicBoolean shutdownRequested;

	@Shadow
	@Final
	private PriorityConsecutiveExecutor consecutiveExecutor;

	@Shadow
	@Final
	private RegionFileStorage storage;

	@Shadow
	@Final
	private SequencedMap<ChunkPos, Object> pendingWrites;

	@Shadow
	private boolean isOldChunk(CompoundTag tag) {
		throw new AssertionError();
	}

	@Inject(method = "createOldDataForRegion", at = @At("HEAD"), cancellable = true, require = 0)
	private void ferrite$scanRows(int regionX, int regionZ, CallbackInfoReturnable<CompletableFuture<BitSet>> cir) {
		if (BlendScan.enabled) {
			cir.setReturnValue(BlendScan.scan((IOWorker) (Object) this, this.consecutiveExecutor, this.pendingWrites,
					this.storage, this.shutdownRequested, tag -> this.isOldChunk(tag), regionX, regionZ));
		}
	}

	@Inject(method = "createOldDataForRegion", at = @At("RETURN"), require = 0)
	private void ferrite$timeVanilla(int regionX, int regionZ, CallbackInfoReturnable<CompletableFuture<BitSet>> cir) {
		BlendScan.timeVanilla(cir.getReturnValue());
	}
}
