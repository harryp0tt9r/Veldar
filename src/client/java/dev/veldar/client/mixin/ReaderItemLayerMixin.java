package dev.veldar.client.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.entity.layers.ItemInHandLayer;
import net.minecraft.client.renderer.entity.state.ArmedEntityRenderState;

import dev.veldar.izbornik.ReadingPose;

@Mixin(ItemInHandLayer.class)
abstract class ReaderItemLayerMixin {
	@Inject(method = "submit(Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/SubmitNodeCollector;ILnet/minecraft/client/renderer/entity/state/ArmedEntityRenderState;FF)V",
		at = @At("HEAD"), cancellable = true)
	private void veldar$reading(PoseStack stack, SubmitNodeCollector nodes, int light, ArmedEntityRenderState state,
			float yaw, float pitch, CallbackInfo ci) {
		ReadingPose pose = ReadingPose.from(state);
		if (pose == null) return;
		pose.thirdPerson(stack, nodes, light);
		ci.cancel();
	}
}
