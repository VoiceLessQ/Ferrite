package me.apika.apikaprobe.mixin;

import net.minecraft.core.component.DataComponentGetter;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.entity.AbstractFurnaceBlockEntity;
import net.minecraft.world.level.block.entity.BaseContainerBlockEntity;
import net.minecraft.world.level.block.entity.BlockEntity;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Wakes a furnace placed from an item that carries contents. The container
 * component is copied straight into the slot list, past setItem and
 * loadAdditional, so FurnaceStackChangeMixin does not see it.
 */
@Mixin(BaseContainerBlockEntity.class)
public abstract class ContainerComponentsMixin {

	@Inject(method = "applyImplicitComponents", at = @At("RETURN"))
	private void ferrite$reevalFurnaceTicker(DataComponentGetter components, CallbackInfo ci) {
		BlockEntity self = (BlockEntity) (Object) this;
		if (!(self instanceof AbstractFurnaceBlockEntity) || self.isRemoved()
				|| !(self.getLevel() instanceof ServerLevel level)) {
			return;
		}
		((WorldChunkInvoker) level.getChunkAt(self.getBlockPos())).apikaprobe$updateBlockEntityTicker(self);
	}
}
