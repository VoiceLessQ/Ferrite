package me.apika.apikaprobe.mixin;

import me.apika.apikaprobe.bridge.Ferrite;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.PlayerSpawnFinder;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(PlayerSpawnFinder.class)
public class PlayerSpawnFinderTimingMixin {
	@Unique
	private static final boolean ferrite$ON = "on".equals(System.getProperty("ferrite.createTiming", "off"));
	@Unique
	private static long ferrite$start;
	@Unique
	private static int ferrite$calls;

	@Inject(method = "getSpawnPosInChunk", at = @At("HEAD"))
	private static void ferrite$head(CallbackInfoReturnable<BlockPos> cir) {
		ferrite$start = System.nanoTime();
	}

	@Inject(method = "getSpawnPosInChunk", at = @At("RETURN"))
	private static void ferrite$ret(CallbackInfoReturnable<BlockPos> cir) {
		if (ferrite$ON && ferrite$calls++ < 130) {
			Ferrite.LOGGER.info("[createTiming] spawn chunk test {} took {} ms, found {}", ferrite$calls, (System.nanoTime() - ferrite$start) / 1_000_000, cir.getReturnValue() != null);
		}
	}
}
