package dev.veldar.client.mixin;

import dev.veldar.izbornik.BookScreen;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Hud;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Hud.class)
abstract class ReaderHudMixin {
	@Inject(method = {"extractCrosshair", "extractSelectedItemName"}, at = @At("HEAD"), cancellable = true)
	private void veldar$clearReadingArea(CallbackInfo ci) {
		if (Minecraft.getInstance().gui.screen() instanceof BookScreen) ci.cancel();
	}
}
