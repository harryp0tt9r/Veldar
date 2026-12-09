package dev.veldar.combat;

import net.minecraft.core.registries.Registries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.DamageTypeTags;
import net.minecraft.tags.TagKey;
import net.minecraft.world.damagesource.CombatRules;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.damagesource.DamageType;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.item.enchantment.EnchantmentHelper;

import dev.veldar.rescue.DebtDamage;

/** One handoff. Preserve the mob and protection categories, while applying the transferred hit as its own type. */
public final class OathDamage extends DamageSource {
	private final DamageSource original;
	private final ServerLevel level;
	private final float remaining;
	private float beforeArmor;
	private float charged;
	private float armorWear;

	OathDamage(ServerLevel level, DamageSource original, Mob attacker, float remaining) {
		super(level.registryAccess().lookupOrThrow(Registries.DAMAGE_TYPE).getOrThrow(DebtDamage.OATH), original.getDirectEntity(), attacker);
		this.original = original;
		this.level = level;
		this.remaining = remaining;
	}

	@Override
	public boolean is(TagKey<DamageType> tag) {
		return tag == DamageTypeTags.BYPASSES_COOLDOWN
			|| (tag == DamageTypeTags.IS_PROJECTILE || tag == DamageTypeTags.IS_EXPLOSION || tag == DamageTypeTags.IS_FIRE) && original.is(tag)
			|| super.is(tag);
	}

	/**
	 * Use the same calculations as vanilla's armor and magic helpers without causing armor wear or statistics on refusal.
	 * The pre-armor chain (notably a dried mob's cut) runs once and its result is reused by the real hit.
	 */
	boolean canAccept(ServerPlayer wearer, float amount) {
		if (amount <= 0 || wearer.isInvulnerableTo(level, this)) return false;
		beforeArmor = DamageHooks.apply(DamageHooks.Stage.PRE_ARMOR, wearer, this, amount);
		float damage = beforeArmor;
		if (!is(DamageTypeTags.BYPASSES_ARMOR)) {
			damage = CombatRules.getDamageAfterAbsorb(wearer, damage, this, wearer.getArmorValue(),
				(float) wearer.getAttributeValue(Attributes.ARMOR_TOUGHNESS));
		}
		if (!is(DamageTypeTags.BYPASSES_EFFECTS)) {
			MobEffectInstance resistance = wearer.getEffect(MobEffects.RESISTANCE);
			if (resistance != null && !is(DamageTypeTags.BYPASSES_RESISTANCE)) {
				damage = Math.max(damage * (25 - (resistance.getAmplifier() + 1) * 5) / 25.0F, 0);
			}
			if (damage > 0 && !is(DamageTypeTags.BYPASSES_ENCHANTMENTS)) {
				float protection = EnchantmentHelper.getDamageProtection(level, wearer, original);
				if (protection > 0) damage = CombatRules.getDamageAfterMagicAbsorb(damage, protection);
			}
		}
		return damage > 0 && damage <= remaining;
	}

	public DamageSource originalSource() {
		return original;
	}

	public float beforeArmor() {
		return beforeArmor;
	}

	public void deferArmorWear(float amount) {
		armorWear = amount;
	}

	public float armorWear() {
		return armorWear;
	}

	float charged() {
		return charged;
	}

	// Charge the armor-adjusted hit before the chest's own heavy-hit cut, absorption and Tocsin.
	static float charge(LivingEntity victim, DamageSource source, float amount) {
		if (!(source instanceof OathDamage oath)) return amount;
		oath.charged = Math.min(amount, oath.remaining);
		return oath.charged;
	}
}
