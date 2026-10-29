package dev.veldar.mixin;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.BundleContents;

import dev.veldar.protect.Protection;
import dev.veldar.protect.ProtectionNotice;

/**
 * A bundle (P13) takes no protected stack: canItemBeInBundle is asked by Mutable.tryInsert (a stack clicked onto a
 * bundle), tryTransfer (a bundle clicked onto a stack) and the slot writes of /item. As with shulker slots, the item's
 * canFitInsideContainerItems refuses the Hearth item only (the masters may lie in a shulker box since 0.2.14); this
 * refuses every protected stack, a master id on a vanilla item included, with the CONTAINER notice.
 */
@Mixin(BundleContents.class)
public abstract class BundleContentsMixin {
	@ModifyReturnValue(method = "canItemBeInBundle", at = @At("RETURN"))
	private static boolean veldar$refuseProtected(boolean original, ItemStack stack) {
		if (!Protection.isProtected(stack)) return original;
		ProtectionNotice.refuse(ProtectionNotice.Kind.CONTAINER);
		return false;
	}
}
