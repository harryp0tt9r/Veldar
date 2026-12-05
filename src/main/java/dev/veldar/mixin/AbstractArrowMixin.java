package dev.veldar.mixin;

import net.minecraft.world.entity.projectile.arrow.AbstractArrow;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.EntityHitResult;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import dev.veldar.chase.Adder;

@Mixin(AbstractArrow.class)
abstract class AbstractArrowMixin {
	@Inject(method = "onHitBlock", at = @At("HEAD"))
	private void veldar$adderBlock(BlockHitResult hit, CallbackInfo ci) {
		Adder.impact((AbstractArrow) (Object) this, hit.getLocation().relative(hit.getDirection(), 1E-4));
	}

	@Inject(method = "onHitEntity", at = @At("HEAD"))
	private void veldar$adderEntity(EntityHitResult hit, CallbackInfo ci) {
		Adder.impact((AbstractArrow) (Object) this, hit.getLocation());
	}
}
