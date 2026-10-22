package dev.veldar.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import net.minecraft.world.entity.player.StackedItemContents;
import net.minecraft.world.item.ItemStack;

import dev.veldar.protect.Protection;

/**
 * Shapeless recipes with several ingredients match the grid's item counts (CraftingInput.stackedContents ->
 * accountStack, then Ingredient.acceptsItem by item, javap 26.3), and the recipe book fills the grid from the same
 * counts of the inventory. A protected stack is never counted, so it fills no ingredient (the companion of
 * IngredientMixin).
 */
@Mixin(StackedItemContents.class)
public abstract class StackedItemContentsMixin {
	@Inject(method = "accountStack(Lnet/minecraft/world/item/ItemStack;I)V", at = @At("HEAD"), cancellable = true)
	private void veldar$skipProtected(ItemStack stack, int max, CallbackInfo ci) {
		if (Protection.isProtected(stack)) ci.cancel();
	}
}
