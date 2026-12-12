package dev.veldar.combat;

import java.util.function.DoublePredicate;

import net.minecraft.core.registries.Registries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.DamageTypeTags;
import net.minecraft.tags.TagKey;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.damagesource.DamageType;
import net.minecraft.world.entity.Mob;

import dev.veldar.rescue.DebtDamage;

/** One handoff. Preserve the mob and protection categories, while applying the transferred hit as its own type. */
public final class OathDamage extends DamageSource {
	private final DamageSource original;
	private final DoublePredicate spend;
	private boolean accepted;
	private float armorWear;
	private int resistedStat;

	OathDamage(ServerLevel level, DamageSource original, Mob attacker, DoublePredicate spend) {
		super(level.registryAccess().lookupOrThrow(Registries.DAMAGE_TYPE).getOrThrow(DebtDamage.OATH), original.getDirectEntity(), attacker);
		this.original = original;
		this.spend = spend;
	}

	@Override
	public boolean is(TagKey<DamageType> tag) {
		return tag == DamageTypeTags.BYPASSES_COOLDOWN
			|| (tag == DamageTypeTags.IS_PROJECTILE || tag == DamageTypeTags.IS_EXPLOSION || tag == DamageTypeTags.IS_FIRE) && original.is(tag)
			|| super.is(tag);
	}

	public DamageSource originalSource() {
		return original;
	}

	public void deferArmorWear(float amount) {
		armorWear = amount;
	}

	public float armorWear() {
		return armorWear;
	}

	public void deferResistedStat(int amount) {
		resistedStat = amount;
	}

	public int resistedStat() {
		return resistedStat;
	}

	/** Accept the full vanilla-adjusted amount once, before the chest's own Heavy Hit, absorption and Tocsin. */
	public boolean accept(float amount) {
		if (accepted || amount <= 0 || !Float.isFinite(amount)) return false;
		accepted = spend.test(amount);
		return accepted;
	}

	public boolean accepted() {
		return accepted;
	}
}
