package dev.veldar.mixin;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;

import org.objectweb.asm.Opcodes;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.DamageTypeTags;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;

import dev.veldar.combat.Bulwark;
import dev.veldar.combat.DamageHooks;
import dev.veldar.combat.OathDamage;
import dev.veldar.crucible.GearUpgrades;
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
	@Shadow
	public int damageCooldownTime;

	@Shadow
	protected float lastHurt;

	@ModifyVariable(method = "getDamageAfterArmorAbsorb", at = @At("HEAD"), argsOnly = true)
	private float veldar$beforeArmor(float amount, DamageSource source) {
		return DamageHooks.apply(DamageHooks.Stage.PRE_ARMOR, (LivingEntity) (Object) this, source, amount);
	}

	@ModifyReturnValue(method = "getDamageAfterMagicAbsorb", at = @At("RETURN"))
	private float veldar$afterArmor(float original, DamageSource source, float amount) {
		if (source instanceof OathDamage oath && !oath.accept(original)) return 0;
		return DamageHooks.apply(DamageHooks.Stage.AFTER_ARMOR, (LivingEntity) (Object) this, source, original);
	}

	// Vanilla enchantment predicates inspect the damage type holder directly, so give them the original type.
	@WrapOperation(method = "getDamageAfterMagicAbsorb", at = @At(value = "INVOKE",
		target = "Lnet/minecraft/world/item/enchantment/EnchantmentHelper;getDamageProtection(Lnet/minecraft/server/level/ServerLevel;Lnet/minecraft/world/entity/LivingEntity;Lnet/minecraft/world/damagesource/DamageSource;)F"))
	private float veldar$oathEnchantmentSource(ServerLevel level, LivingEntity victim, DamageSource source, Operation<Float> original) {
		return original.call(level, victim, source instanceof OathDamage oath ? oath.originalSource() : source);
	}

	// Fabric's ALLOW_DAMAGE fires before shields. Intercept here, after a shield and before vanilla commits a passing blow.
	@Inject(method = "hurtServer", at = @At(value = "FIELD", opcode = Opcodes.GETFIELD,
		target = "Lnet/minecraft/world/entity/LivingEntity;damageCooldownTime:I"), cancellable = true)
	private void veldar$interceptBulwark(ServerLevel level, DamageSource source, float amount, CallbackInfoReturnable<Boolean> callback) {
		if (!((Object) this instanceof ServerPlayer ally) || !Bulwark.couldIntercept(ally) || source instanceof OathDamage) return;
		boolean differential = damageCooldownTime > 10 && !source.is(DamageTypeTags.BYPASSES_COOLDOWN);
		float passing = differential ? amount - lastHurt : amount;
		if (Bulwark.intercept(ally, source, passing)) {
			// A repeated hit in this cooldown must see the share we just intercepted.
			if (differential) lastHurt = amount;
			callback.setReturnValue(false);
		}
	}

	@WrapOperation(method = "hurtServer", at = @At(value = "INVOKE",
		target = "Lnet/minecraft/world/entity/LivingEntity;applyItemBlocking(Lnet/minecraft/server/level/ServerLevel;Lnet/minecraft/world/damagesource/DamageSource;F)F"))
	private float veldar$oathBypassesShield(LivingEntity entity, ServerLevel level, DamageSource source, float amount, Operation<Float> original) {
		return source instanceof OathDamage ? 0 : original.call(entity, level, source, amount);
	}

	@WrapOperation(method = "hurtServer", at = @At(value = "INVOKE",
		target = "Lnet/minecraft/world/entity/LivingEntity;stopSleeping()V"))
	private void veldar$deferOathWake(LivingEntity entity, Operation<Void> original, ServerLevel level, DamageSource source, float amount) {
		if (source instanceof OathDamage oath) oath.defer(() -> original.call(entity));
		else original.call(entity);
	}

	@WrapOperation(method = "hurtServer", at = @At(value = "FIELD", opcode = Opcodes.PUTFIELD,
		target = "Lnet/minecraft/world/entity/LivingEntity;noActionTime:I"))
	private void veldar$deferOathActivity(LivingEntity entity, int ticks, Operation<Void> original,
			ServerLevel level, DamageSource source, float amount) {
		if (source instanceof OathDamage oath) oath.defer(() -> original.call(entity, ticks));
		else original.call(entity, ticks);
	}

	@WrapOperation(method = "getDamageAfterArmorAbsorb", at = @At(value = "INVOKE",
		target = "Lnet/minecraft/world/entity/LivingEntity;hurtArmor(Lnet/minecraft/world/damagesource/DamageSource;F)V"))
	private void veldar$deferOathArmorWear(LivingEntity entity, DamageSource source, float amount, Operation<Void> original) {
		if (source instanceof OathDamage oath) oath.defer(() -> original.call(entity, source, amount));
		else original.call(entity, source, amount);
	}

	@WrapOperation(method = "getDamageAfterMagicAbsorb", at = @At(value = "INVOKE",
		target = "Lnet/minecraft/server/level/ServerPlayer;awardStat(Lnet/minecraft/resources/Identifier;I)V", ordinal = 0))
	private void veldar$deferOathResistanceStat(ServerPlayer player, Identifier stat, int amount, Operation<Void> original,
			DamageSource source, float damage) {
		if (source instanceof OathDamage oath) oath.defer(() -> original.call(player, stat, amount));
		else original.call(player, stat, amount);
	}

	// A refused share leaves the original blow to the ally or the next wearer.
	@Inject(method = "hurtServer", at = @At(value = "INVOKE",
		target = "Lnet/minecraft/world/entity/LivingEntity;actuallyHurt(Lnet/minecraft/server/level/ServerLevel;Lnet/minecraft/world/damagesource/DamageSource;F)V",
		shift = At.Shift.AFTER), cancellable = true, require = 2)
	private void veldar$refuseOath(ServerLevel level, DamageSource source, float amount, CallbackInfoReturnable<Boolean> callback) {
		if (source instanceof OathDamage oath && !oath.accepted()) callback.setReturnValue(false);
	}

	// A transferred hit is independent of vanilla's ordinary hurt cooldown in both directions.
	@WrapOperation(method = "hurtServer", at = @At(value = "FIELD", opcode = Opcodes.PUTFIELD,
		target = "Lnet/minecraft/world/entity/LivingEntity;damageCooldownTime:I"))
	private void veldar$oathKeepsHurtCooldown(LivingEntity entity, int ticks, Operation<Void> original,
			ServerLevel level, DamageSource source, float amount) {
		if (!(source instanceof OathDamage)) original.call(entity, ticks);
	}

	@WrapOperation(method = "hurtServer", at = @At(value = "FIELD", opcode = Opcodes.PUTFIELD,
		target = "Lnet/minecraft/world/entity/LivingEntity;lastHurt:F"), require = 2)
	private void veldar$oathKeepsLastHurt(LivingEntity entity, float damage, Operation<Void> original,
			ServerLevel level, DamageSource source, float amount) {
		if (!(source instanceof OathDamage)) original.call(entity, damage);
	}

	@ModifyVariable(method = "knockback(DDDLnet/minecraft/world/damagesource/DamageSource;FZ)V",
		at = @At("HEAD"), argsOnly = true, ordinal = 0)
	private double veldar$guardBuckle(double strength) {
		LivingEntity victim = (LivingEntity) (Object) this;
		return GearUpgrades.groundKnockback(victim, strength);
	}

	@ModifyReturnValue(method = "getVisibilityPercent", at = @At("RETURN"))
	private double veldar$otsvetVisibility(double original, ServerLevel level, Entity observer) {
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
