package dev.veldar.mixin;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.Ingredient;

import dev.veldar.protect.Protection;

/**
 * No recipe takes a protected stack (P1, R1 re-scope). The master items are in no ingredient of the vanilla recipes
 * (the scan in ProtectionGameTest proves it), but a master id on a vanilla item matches by its item and can even be
 * the genuine instance (owner hand adopts it): shaped recipes, one-ingredient shapeless ones, transmute, dye, imbue,
 * smithing (base, template, addition), stonecutting, cooking and brewing all test their ingredients here. Multi-
 * ingredient shapeless recipes match by item counts instead (StackedItemContentsMixin).
 */
@Mixin(Ingredient.class)
public abstract class IngredientMixin {
	@ModifyReturnValue(method = "test(Lnet/minecraft/world/item/ItemStack;)Z", at = @At("RETURN"))
	private boolean veldar$neverProtected(boolean original, ItemStack stack) {
		return original && !Protection.isProtected(stack);
	}
}
