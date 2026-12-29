package dev.veldar.mixin;

import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.damagesource.DamageSource;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import dev.veldar.accessory.Accessories;

@Mixin(ServerPlayer.class)
public abstract class ServerPlayerMixin {
	@Inject(method = "die", at = @At("TAIL"))
	private void veldar$dropUncapturedAccessories(DamageSource source, CallbackInfo ci) {
		Accessories.afterDeath((ServerPlayer) (Object) this);
	}
}
