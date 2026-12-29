package dev.veldar.mixin;

import java.util.List;
import java.util.Map;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Share;
import com.llamalad7.mixinextras.sugar.ref.LocalRef;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.ServerExplosion;
import net.minecraft.world.phys.Vec3;

import dev.veldar.combat.Bulwark;
import dev.veldar.shrine.ShrineTrials;

@Mixin(ServerExplosion.class)
public abstract class ServerExplosionMixin {
	@Inject(method = "interactWithBlocks", at = @At("HEAD"))
	private void veldar$preserveSealedShrineReward(List<BlockPos> blocks, CallbackInfo callback) {
		ServerLevel level = ((ServerExplosion)(Object)this).level();
		blocks.removeIf(pos -> ShrineTrials.protectReward(level.getBlockEntity(pos)));
	}

	@WrapOperation(method = "hurtEntities", at = @At(value = "INVOKE",
		target = "Lnet/minecraft/world/entity/Entity;hurtServer(Lnet/minecraft/server/level/ServerLevel;Lnet/minecraft/world/damagesource/DamageSource;F)Z"))
	private boolean veldar$captureInterception(Entity target, ServerLevel level, DamageSource source, float amount,
			Operation<Boolean> original, @Share("protectedPlayer") LocalRef<ServerPlayer> protectedPlayer) {
		if (!(target instanceof ServerPlayer player) || !Bulwark.couldIntercept(player)) {
			return original.call(target, level, source, amount);
		}
		try (Bulwark.ExplosionHit hit = new Bulwark.ExplosionHit(player, source)) {
			boolean result = original.call(target, level, source, amount);
			if (hit.intercepted()) protectedPlayer.set(player);
			return result;
		}
	}

	@WrapOperation(method = "hurtEntities", at = @At(value = "INVOKE",
		target = "Lnet/minecraft/world/entity/Entity;pushFromExplosion(Lnet/minecraft/world/phys/Vec3;)V"))
	private void veldar$skipInterceptedPush(Entity target, Vec3 push, Operation<Void> original,
			@Share("protectedPlayer") LocalRef<ServerPlayer> protectedPlayer) {
		if (protectedPlayer.get() != target) original.call(target, push);
	}

	@WrapOperation(method = "hurtEntities", at = @At(value = "INVOKE",
		target = "Ljava/util/Map;put(Ljava/lang/Object;Ljava/lang/Object;)Ljava/lang/Object;"))
	private Object veldar$skipInterceptedClientPush(Map<?, ?> hits, Object target, Object push, Operation<Object> original,
			@Share("protectedPlayer") LocalRef<ServerPlayer> protectedPlayer) {
		return protectedPlayer.get() == target ? null : original.call(hits, target, push);
	}
}
