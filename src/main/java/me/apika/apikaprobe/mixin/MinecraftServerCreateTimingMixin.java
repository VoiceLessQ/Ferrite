package me.apika.apikaprobe.mixin;

import me.apika.apikaprobe.bridge.Ferrite;
import net.minecraft.server.MinecraftServer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(MinecraftServer.class)
public class MinecraftServerCreateTimingMixin {
	@Unique
	private static final boolean ferrite$ON = "on".equals(System.getProperty("ferrite.createTiming", "off"));
	@Unique
	private static long ferrite$spawnStart;
	@Unique
	private static long ferrite$cpuStart;
	@Unique
	private long ferrite$stageStart;

	@Inject(method = "setInitialSpawn", at = @At("HEAD"))
	private static void ferrite$spawnHead(CallbackInfo ci) {
		ferrite$cpuStart = ferrite$cpu();
		ferrite$spawnStart = System.nanoTime();
	}

	@Inject(method = "setInitialSpawn", at = @At("RETURN"))
	private static void ferrite$spawnReturn(CallbackInfo ci) {
		if (!ferrite$ON) return;
		ferrite$log("setInitialSpawn", ferrite$spawnStart);
		Ferrite.LOGGER.info("[createTiming] setInitialSpawn process cpu {} ms", (ferrite$cpu() - ferrite$cpuStart) / 1_000_000);
	}

	@Inject(method = "createLevels", at = @At("HEAD"))
	private void ferrite$createHead(CallbackInfo ci) {
		ferrite$stageStart = System.nanoTime();
	}

	@Inject(method = "createLevels", at = @At("RETURN"))
	private void ferrite$createReturn(CallbackInfo ci) {
		if (ferrite$ON) ferrite$log("createLevels", ferrite$stageStart);
	}

	@Inject(method = "prepareLevels", at = @At("HEAD"))
	private void ferrite$prepareHead(CallbackInfo ci) {
		ferrite$stageStart = System.nanoTime();
	}

	@Inject(method = "prepareLevels", at = @At("RETURN"))
	private void ferrite$prepareReturn(CallbackInfo ci) {
		if (ferrite$ON) ferrite$log("prepareLevels", ferrite$stageStart);
	}

	@Unique
	private static long ferrite$cpu() {
		return ((com.sun.management.OperatingSystemMXBean) java.lang.management.ManagementFactory.getOperatingSystemMXBean()).getProcessCpuTime();
	}

	@Unique
	private static void ferrite$log(String stage, long start) {
		Ferrite.LOGGER.info("[createTiming] {} {} ms", stage, (System.nanoTime() - start) / 1_000_000);
	}
}
