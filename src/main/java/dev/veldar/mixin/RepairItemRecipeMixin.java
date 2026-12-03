package dev.veldar.mixin;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.RepairItemRecipe;

import dev.veldar.protect.Protection;

/**
 * The crafting repair (grid and crafter) builds its result as a new stack of the item: both instances would be erased
 * (§9.3, FT-C2). No result when either input is an artifact, or a protected stack (a blank master is no artifact, but
 * two of them must not merge either).
 */
@Mixin(RepairItemRecipe.class)
public abstract class RepairItemRecipeMixin {
	@ModifyReturnValue(method = "canCombine", at = @At("RETURN"))
	private static boolean veldar$noInstanceMerge(boolean original, ItemStack first, ItemStack second) {
		return original && !swallowed(first) && !swallowed(second);
	}

	private static boolean swallowed(ItemStack stack) {
		return Protection.isArtifact(stack) || Protection.isProtected(stack);
	}
}
