package dev.veldar.client.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;

import net.minecraft.client.Camera;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.entity.Entity;

import dev.veldar.client.ClientStarRoad;

@Mixin(Camera.class)
public abstract class StarRoadCameraMixin {
	@Shadow
	private Entity entity;

	@WrapOperation(method = "alignWithEntity", at = @At(value = "INVOKE",
		target = "Lnet/minecraft/client/Camera;setPosition(DDD)V"))
	private void veldar$smoothStarRoad(Camera camera, double x, double y, double z, Operation<Void> original, float partialTick) {
		if (entity instanceof LocalPlayer player) {
			var feet = ClientStarRoad.cameraFeet(player);
			if (feet != null) {
				double renderedFeetY = player.yo + (player.getY() - player.yo) * partialTick;
				original.call(camera, feet.x, y + feet.y - renderedFeetY, feet.z);
				return;
			}
		}
		original.call(camera, x, y, z);
	}
}
