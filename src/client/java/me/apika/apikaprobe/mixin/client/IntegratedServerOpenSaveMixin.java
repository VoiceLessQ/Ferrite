package me.apika.apikaprobe.mixin.client;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArg;

import net.minecraft.client.server.IntegratedServer;

@Mixin(IntegratedServer.class)
public class IntegratedServerOpenSaveMixin {

	// -Dferrite.openSave=queued: the save at world open is queued like an autosave, not waited on.
	private static final boolean FERRITE_QUEUED = "queued".equals(System.getProperty("ferrite.openSave", "vanilla"));

	@ModifyArg(method = "initServer",
			at = @At(value = "INVOKE", target = "Lnet/minecraft/client/server/IntegratedServer;saveEverything(ZZZ)Z"),
			index = 1)
	private boolean ferrite$openSaveFlush(boolean flush) {
		return FERRITE_QUEUED ? false : flush;
	}
}
