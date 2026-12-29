package dev.veldar.client.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;

import net.minecraft.client.gui.screens.inventory.CreativeModeInventoryScreen;
import net.minecraft.core.NonNullList;

import dev.veldar.accessory.AccessorySlots;

@Mixin(CreativeModeInventoryScreen.class)
public abstract class CreativeInventoryAccessoriesMixin {
	// Creative's inventory tab wraps every player-menu slot and its shift-delete clears them directly.
	@WrapOperation(method = {"selectTab", "slotClicked"}, at = @At(value = "INVOKE",
		target = "Lnet/minecraft/core/NonNullList;size()I"))
	private int veldar$vanillaInventorySize(NonNullList<?> slots, Operation<Integer> size) {
		return Math.min(size.call(slots), AccessorySlots.AMULET);
	}
}
