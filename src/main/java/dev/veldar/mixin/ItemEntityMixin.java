package dev.veldar.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import net.minecraft.world.entity.item.ItemEntity;

import dev.veldar.protect.Protection;

@Mixin(ItemEntity.class)
public abstract class ItemEntityMixin {
	@Inject(method = "makeFakeItem", at = @At("TAIL"))
	private void veldar$markGivePreview(CallbackInfo ci) {
		Protection.markGivePreview((ItemEntity) (Object) this);
	}

	// The second discard in tick is the 6000-tick expiry. The first is for empty stacks.
	@Inject(method = "tick", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/item/ItemEntity;discard()V", ordinal = 1))
	private void veldar$recordDespawn(CallbackInfo ci) {
		Protection.recordLostDrop((ItemEntity) (Object) this, true);
	}

	@Inject(method = "hurtServer", at = @At(value = "INVOKE",
		target = "Lnet/minecraft/world/item/ItemStack;onDestroyed(Lnet/minecraft/world/entity/item/ItemEntity;)V"))
	private void veldar$recordDestruction(CallbackInfoReturnable<Boolean> cir) {
		Protection.recordLostDrop((ItemEntity) (Object) this, false);
	}
}
