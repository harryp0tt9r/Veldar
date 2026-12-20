package dev.veldar.client.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.renderer.FirstPersonHandsAndItemsRenderer;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.state.level.FirstPersonHandsAndItemsRenderState;
import net.minecraft.client.renderer.state.level.PlayerRenderState;
import net.minecraft.world.entity.HumanoidArm;

import dev.veldar.izbornik.ReadingPose;

@Mixin(FirstPersonHandsAndItemsRenderer.class)
abstract class ReaderHandsMixin {
	@Shadow
	protected abstract void renderPlayerHand(PoseStack stack, SubmitNodeCollector nodes, int light, HumanoidArm side, PlayerRenderState player);

	@Inject(method = "submitHandsWithItems", at = @At("HEAD"), cancellable = true)
	private void veldar$read(float partial, PoseStack stack, SubmitNodeCollector nodes, PlayerRenderState player,
			FirstPersonHandsAndItemsRenderState hands, CallbackInfo ci) {
		var avatar = player.avatarRenderState;
		if (avatar == null) return;
		ReadingPose pose = ReadingPose.from(avatar);
		if (pose == null) return;
		if (!avatar.isInvisible) {
			for (HumanoidArm arm : HumanoidArm.values()) {
				stack.pushPose();
				pose.positionHand(stack, arm);
				renderPlayerHand(stack, nodes, avatar.lightCoords, arm, player);
				stack.popPose();
			}
		}
		pose.firstPerson(stack, nodes, avatar.lightCoords);
		ci.cancel();
	}
}
