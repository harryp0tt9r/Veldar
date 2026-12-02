package dev.veldar.mixin;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;

import dev.veldar.combat.DamageHooks;
import dev.veldar.patrol.Wicket;
import dev.veldar.rescue.Tocsin;

/**
 * M3, the damage mixin: the two places inside actuallyHurt where the amount of a hit can be changed, both reached by
 * LivingEntity.actuallyHurt and by Player.actuallyHurt (which does not call super), and called by nothing else
 * (javap 26.3). The ordered chain they feed, its stages and what registers into it are DamageHooks.
 * getDamageAfterArmorAbsorb takes the amount as it enters the armor step (PRE_ARMOR); getDamageAfterMagicAbsorb returns
 * the amount after armor, Resistance and the protection enchantments, whichever of its returns is taken (AFTER_ARMOR).
 * Witch overrides getDamageAfterMagicAbsorb and cuts the amount after super, so on a witch the hook sees it before
 * that cut (see DamageHooks).
 */
@Mixin(LivingEntity.class)
public abstract class LivingEntityMixin {
	@ModifyVariable(method = "getDamageAfterArmorAbsorb", at = @At("HEAD"), argsOnly = true)
	private float veldar$beforeArmor(float amount, DamageSource source) {
		return DamageHooks.apply(DamageHooks.Stage.PRE_ARMOR, (LivingEntity) (Object) this, source, amount);
	}

	@ModifyReturnValue(method = "getDamageAfterMagicAbsorb", at = @At("RETURN"))
	private float veldar$afterArmor(float original, DamageSource source, float amount) {
		return DamageHooks.apply(DamageHooks.Stage.AFTER_ARMOR, (LivingEntity) (Object) this, source, original);
	}

	@ModifyReturnValue(method = "getVisibilityPercent", at = @At("RETURN"))
	private double veldar$wicketVisibility(double original, ServerLevel level, Entity observer) {
		return Wicket.visibility((LivingEntity) (Object) this, observer, original);
	}

	// Набат: on the edge every point healed pays the debt (heal is the one door of natural regeneration, Regeneration, potions and powers)
	@ModifyVariable(method = "heal", at = @At("HEAD"), argsOnly = true)
	private float veldar$healPaysDebt(float amount) {
		return Tocsin.payWithHeal((LivingEntity) (Object) this, amount);
	}

	// Набат: and every point of absorption gained
	@ModifyVariable(method = "setAbsorptionAmount", at = @At("HEAD"), argsOnly = true)
	private float veldar$absorptionPaysDebt(float amount) {
		return Tocsin.payWithAbsorption((LivingEntity) (Object) this, amount);
	}
}
