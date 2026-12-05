package dev.veldar.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.targeting.TargetingConditions;

import dev.veldar.patrol.Wicket;

@Mixin(TargetingConditions.class)
public abstract class TargetingConditionsMixin {
	@Shadow
	private double range;

	@ModifyExpressionValue(method = "test", at = @At(value = "INVOKE",
		target = "Lnet/minecraft/world/entity/LivingEntity;getVisibilityPercent(Lnet/minecraft/server/level/ServerLevel;Lnet/minecraft/world/entity/Entity;)D"))
	private double veldar$wicketVisibility(double original, ServerLevel level, LivingEntity observer, LivingEntity target) {
		return Wicket.limitTargetVisibility(target, observer, original, range);
	}
}
