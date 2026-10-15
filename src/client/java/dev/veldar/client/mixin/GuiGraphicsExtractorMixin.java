package dev.veldar.client.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.world.item.ItemCooldowns;
import net.minecraft.world.item.ItemStack;

import dev.veldar.client.CooldownProbes;

/**
 * The cooldown sweep of every drawn stack (hotbar, inventory screens, HUD icons) comes from the single
 * getCooldownPercent call in the private itemCooldown(ItemStack, int, int) (javap 26.3); a stack that carries powers
 * also shows their cooldowns there.
 */
@Mixin(GuiGraphicsExtractor.class)
public abstract class GuiGraphicsExtractorMixin {
	@WrapOperation(method = "itemCooldown",
		at = @At(value = "INVOKE", target = "Lnet/minecraft/world/item/ItemCooldowns;getCooldownPercent(Lnet/minecraft/world/item/ItemStack;F)F"))
	private float veldar$powerCooldowns(ItemCooldowns cooldowns, ItemStack stack, float partialTick, Operation<Float> original) {
		return CooldownProbes.percent(cooldowns, stack, partialTick, original.call(cooldowns, stack, partialTick));
	}
}
