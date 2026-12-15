package dev.veldar.combat;

import java.util.ArrayList;
import java.util.List;
import java.util.function.DoublePredicate;

import org.jspecify.annotations.Nullable;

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
	private final List<Runnable> deferred = new ArrayList<>();
	private @Nullable DoublePredicate spend;
	private boolean accepted;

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

	/** Vanilla side effects of trying the hit take place only if the share fits. */
	public void defer(Runnable action) {
		deferred.add(action);
	}

	/** Accept the full vanilla-adjusted amount once, before the chest's own Heavy Hit, absorption and Tocsin. */
	public boolean accept(float amount) {
		DoublePredicate payment = spend;
		if (payment == null) return false;
		spend = null;
		accepted = amount > 0 && Float.isFinite(amount) && payment.test(amount);
		if (accepted) deferred.forEach(Runnable::run);
		deferred.clear();
		return accepted;
	}

	public boolean accepted() {
		return accepted;
	}
}
