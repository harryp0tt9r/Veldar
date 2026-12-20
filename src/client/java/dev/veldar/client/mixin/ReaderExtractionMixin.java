package dev.veldar.client.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import net.minecraft.client.renderer.entity.player.AvatarRenderer;
import net.minecraft.client.renderer.entity.state.AvatarRenderState;
import net.minecraft.world.entity.Avatar;
import net.minecraft.world.entity.player.Player;

import dev.veldar.izbornik.ReadingPose;

@Mixin(AvatarRenderer.class)
abstract class ReaderExtractionMixin {
	@Inject(method = "extractRenderState(Lnet/minecraft/world/entity/Avatar;Lnet/minecraft/client/renderer/entity/state/AvatarRenderState;F)V", at = @At("TAIL"))
	private void veldar$extractReading(Avatar entity, AvatarRenderState state, float partial, CallbackInfo ci) {
		if (entity instanceof Player player) ReadingPose.extract(player, state, partial);
	}
}
