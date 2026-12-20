package dev.veldar.mixin;

import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.projectile.arrow.AbstractArrow;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.Vec3;

import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import dev.veldar.chase.Adder;
import dev.veldar.chase.Atonement;
import dev.veldar.chase.ChaseSteer;

@Mixin(AbstractArrow.class)
abstract class AbstractArrowMixin {
	@Unique
	private @Nullable Vec3 veldar$trailStart;

	@Inject(method = "tick", at = @At("HEAD"))
	private void veldar$startTrail(CallbackInfo ci) {
		AbstractArrow arrow = (AbstractArrow) (Object) this;
		if (ChaseSteer.leavesTrail(arrow)) veldar$trailStart = arrow.position();
	}

	@Inject(method = "tick", at = @At("RETURN"))
	private void veldar$endTrail(CallbackInfo ci) {
		if (veldar$trailStart != null) {
			ChaseSteer.trail((AbstractArrow) (Object) this, veldar$trailStart);
			veldar$trailStart = null;
		}
	}

	@Inject(method = "canHitEntity", at = @At("HEAD"), cancellable = true)
	private void veldar$passThrough(Entity target, CallbackInfoReturnable<Boolean> cir) {
		if (Atonement.passesThrough((AbstractArrow) (Object) this, target)) cir.setReturnValue(false);
	}

	@Inject(method = "onHitBlock", at = @At("HEAD"))
	private void veldar$adderBlock(BlockHitResult hit, CallbackInfo ci) {
		Vec3 at = hit.getLocation().relative(hit.getDirection(), 1E-4);
		Adder.impact((AbstractArrow) (Object) this, at);
		Atonement.impact((AbstractArrow) (Object) this, at, null);
	}

	@Inject(method = "onHitEntity", at = @At("HEAD"))
	private void veldar$adderEntity(EntityHitResult hit, CallbackInfo ci) {
		Adder.impact((AbstractArrow) (Object) this, hit.getLocation(), hit.getEntity() instanceof Mob mob ? mob : null);
		Atonement.impact((AbstractArrow) (Object) this, hit.getLocation(), hit.getEntity());
	}
}
