package dev.veldar.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;

import org.objectweb.asm.Opcodes;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.player.Player;

import dev.veldar.combat.OathDamage;

@Mixin(Player.class)
public abstract class PlayerMixin {
	@WrapOperation(method = "hurtServer", at = @At(value = "FIELD", opcode = Opcodes.PUTFIELD,
		target = "Lnet/minecraft/world/entity/player/Player;noActionTime:I"))
	private void veldar$deferOathActivity(Player player, int ticks, Operation<Void> original,
			ServerLevel level, DamageSource source, float amount) {
		if (source instanceof OathDamage oath) oath.defer(() -> original.call(player, ticks));
		else original.call(player, ticks);
	}

	@WrapOperation(method = "hurtServer", at = @At(value = "INVOKE",
		target = "Lnet/minecraft/world/entity/player/Player;removeEntitiesOnShoulder()V"))
	private void veldar$deferOathShoulderRelease(Player player, Operation<Void> original,
			ServerLevel level, DamageSource source, float amount) {
		if (source instanceof OathDamage oath) oath.defer(() -> original.call(player));
		else original.call(player);
	}
}
