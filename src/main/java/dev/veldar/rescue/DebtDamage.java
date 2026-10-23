package dev.veldar.rescue;

import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.damagesource.DamageType;

import dev.veldar.Veldar;

/**
 * The two damage types of the Железное Сердце (data/veldar/damage_type, tags in data/minecraft/tags/damage_type).
 * <ul>
 * <li>veldar:debt is what the Lodge collects: it bypasses armor, enchantments, Resistance, a shield and the hurt cooldown
 * (the collection comes right after a blow and must not be swallowed by it), is never scaled by the difficulty and has no
 * knockback. Used by Набат now and by Порука later. Its death message is death.attack.veldar.debt.</li>
 * <li>veldar:oath is what the wearer of Заслон takes for his friends (0.3.10, not used yet): the wearer's armor counts,
 * no knockback.</li>
 * </ul>
 */
public final class DebtDamage {
	public static final ResourceKey<DamageType> DEBT = ResourceKey.create(Registries.DAMAGE_TYPE, Veldar.id("debt"));
	public static final ResourceKey<DamageType> OATH = ResourceKey.create(Registries.DAMAGE_TYPE, Veldar.id("oath"));

	private DebtDamage() {
	}

	// The debt as damage, from nobody
	public static DamageSource debt(ServerLevel level) {
		return new DamageSource(level.registryAccess().lookupOrThrow(Registries.DAMAGE_TYPE).getOrThrow(DEBT));
	}
}
