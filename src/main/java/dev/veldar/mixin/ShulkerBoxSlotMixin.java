package dev.veldar.mixin;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

import net.minecraft.world.inventory.ShulkerBoxSlot;
import net.minecraft.world.item.ItemStack;

import dev.veldar.protect.Protection;
import dev.veldar.protect.ProtectionNotice;

/**
 * A shulker box slot (P13, P14) takes no protected stack. The master and Hearth items refuse already by their item
 * (canFitInsideContainerItems), so this adds a master id on a vanilla item and the CONTAINER notice. Click, shift-click,
 * number keys, F and drags all ask Slot.mayPlace, on the client's prediction too.
 */
@Mixin(ShulkerBoxSlot.class)
public abstract class ShulkerBoxSlotMixin {
	@ModifyReturnValue(method = "mayPlace", at = @At("RETURN"))
	private boolean veldar$refuseProtected(boolean original, ItemStack stack) {
		if (!Protection.isProtected(stack)) return original;
		ProtectionNotice.refuse(ProtectionNotice.Kind.CONTAINER, stack);
		return false;
	}
}
