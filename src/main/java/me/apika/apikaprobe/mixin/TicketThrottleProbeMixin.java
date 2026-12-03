package me.apika.apikaprobe.mixin;

import me.apika.apikaprobe.monitor.TicketThrottleProbe;
import net.minecraft.server.level.ThrottlingChunkTaskDispatcher;
import org.objectweb.asm.Opcodes;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

@Mixin(ThrottlingChunkTaskDispatcher.class)
public class TicketThrottleProbeMixin {
	@Redirect(method = "popTasks", at = @At(value = "FIELD", opcode = Opcodes.GETFIELD,
			target = "Lnet/minecraft/server/level/ThrottlingChunkTaskDispatcher;maxChunksInExecution:I"))
	private int ferrite$limit(ThrottlingChunkTaskDispatcher self) {
		int limit = TicketThrottleProbe.limit;
		return limit > 0 ? limit : 4;
	}
}
