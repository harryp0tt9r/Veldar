package dev.veldar.client.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import com.mojang.blaze3d.platform.InputConstants;

import net.minecraft.client.KeyboardHandler;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;

import dev.veldar.client.VeldarKeys;

@Mixin(KeyboardHandler.class)
public abstract class AccessoryKeyboardMixin {
	// Inside a screen, the vanilla key handler never queues KeyMapping clicks.
	@WrapOperation(method = "keyPress", at = @At(value = "INVOKE",
		target = "Lnet/minecraft/client/gui/screens/Screen;keyPressed(Lnet/minecraft/client/input/KeyEvent;)Z"))
	private boolean veldar$closeInventoryOnKey(Screen screen, KeyEvent event, Operation<Boolean> original,
			@Local(argsOnly = true) int action) {
		if (action == InputConstants.PRESS && VeldarKeys.ACCESSORIES.matches(event) && VeldarKeys.closeAccessories(screen)) {
			return true;
		}
		return original.call(screen, event);
	}
}
