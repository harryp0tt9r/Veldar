package dev.veldar.mixin;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

import net.minecraft.world.inventory.ShulkerBoxSlot;
import net.minecraft.world.item.ItemStack;

import dev.veldar.protect.Protection;
import dev.veldar.protect.ProtectionNotice;

/**
 * A shulker box slot takes the masters since 0.2.14 (P13 relaxed) and refuses only the Hearth item (one per world; the
 * item refuses by canFitInsideContainerItems already, this adds the CONTAINER notice). Click, shift-click, number keys,
 * F and drags all ask Slot.mayPlace, on the client's prediction too.
 */
@Mixin(ShulkerBoxSlot.class)
public abstract class ShulkerBoxSlotMixin {
	@ModifyReturnValue(method = "mayPlace", at = @At("RETURN"))
	private boolean veldar$refuseProtected(boolean original, ItemStack stack) {
		if (!Protection.containerRefused(stack)) return original;
		ProtectionNotice.refuse(ProtectionNotice.Kind.CONTAINER);
		return false;
	}
}
