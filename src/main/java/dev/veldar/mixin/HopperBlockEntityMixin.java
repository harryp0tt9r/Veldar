package dev.veldar.mixin;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import net.minecraft.core.Direction;
import net.minecraft.world.Container;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.entity.HopperBlockEntity;

import dev.veldar.protect.Protection;

/**
 * Hoppers, hopper minecarts and droppers move a master since 0.2.14 and refuse only the Hearth item (P5, P6, FT-C1 relaxed). Every insert goes through
 * tryMoveInItem -> canPlaceItemInContainer (pushes, pulls into the hopper, pickups, a dropper into the container in
 * front, a hopper into a placed shulker box, whose own canPlaceItemThroughFace refuses only shulker boxes); pulls also
 * ask canTakeItemFromContainer first, and a pickup starts at addItem(Container, ItemEntity) (hopper minecarts suck
 * through the same statics). The refusal is per slot: the hopper skips the stack and keeps moving the others.
 */
@Mixin(HopperBlockEntity.class)
public abstract class HopperBlockEntityMixin {
	@ModifyReturnValue(method = "canPlaceItemInContainer", at = @At("RETURN"))
	private static boolean veldar$neverInto(boolean original, Container container, ItemStack stack, int slot, Direction direction) {
		return original && !Protection.containerRefused(stack);
	}

	@ModifyReturnValue(method = "canTakeItemFromContainer", at = @At("RETURN"))
	private static boolean veldar$neverOutOf(boolean original, Container into, Container from, ItemStack stack, int slot, Direction direction) {
		return original && !Protection.containerRefused(stack);
	}

	@Inject(method = "addItem(Lnet/minecraft/world/Container;Lnet/minecraft/world/entity/item/ItemEntity;)Z", at = @At("HEAD"), cancellable = true)
	private static void veldar$neverPickedUp(Container container, ItemEntity item, CallbackInfoReturnable<Boolean> cir) {
		if (Protection.containerRefused(item.getItem())) cir.setReturnValue(false);
	}
}
