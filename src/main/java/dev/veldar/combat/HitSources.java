package dev.veldar.combat;

import org.jspecify.annotations.Nullable;

import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.DamageTypeTags;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.damagesource.DamageTypes;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.TraceableEntity;
import net.minecraft.world.entity.player.Player;

/**
 * Who stands behind a hit, for the powers that treat a player's hit differently from a mob's (docs/MASTER_POWERS.md «PvP»):
 * the Набат edge (a lethal hit from a player is a short edge) and the heavy-hit rider of the Железное Сердце (a player's
 * hit is never softened). The reading is of the damage source alone: a player's hit is one whose attacker or direct entity
 * is a player (a melee blow, an own arrow or trident through the owner, a thrown potion, TNT he lit). The type never
 * decides: player_explosion is what vanilla calls every explosion that has an entity behind it, a creeper's included
 * (death.attack.explosion.player), and the player attacks (player_attack, spear, mace_smash) are the types of any wielder,
 * since a zombie, a piglin or a skeleton strikes with its spear under the type spear. A real player's blow always carries
 * him as the entity. A tamed pet is a mob, as for the combat clock (CombatEvents): its bite is a mob's hit even when its
 * owner is a player.
 */
public final class HitSources {
	private HitSources() {
	}

	// The hit is a player's: his own blow, his projectile, his explosion
	public static boolean byPlayer(DamageSource source) {
		return source.getEntity() instanceof Player || source.getDirectEntity() instanceof Player;
	}

	// The hit is a player's other than the victim: a thrown own pearl or a self-inflicted blast is nobody's PvP
	public static boolean byOtherPlayer(DamageSource source, ServerPlayer victim) {
		Entity attacker = source.getEntity() != null ? source.getEntity() : source.getDirectEntity();
		return byPlayer(source) && attacker != victim;
	}

	/**
	 * A hit the heavy-hit rider may weaken: a mob's blow (mob_attack, or the spear or mace of a mob under its own weapon
	 * type), a projectile a mob shot (an arrow, a trident, a fireball, a shulker bullet: the owner is a mob) or an explosion
	 * nobody on the player side caused. Not a fall, fire burning, lava, drowning, poison, wither, thorns, starvation, a block
	 * or any hit of a player. An explosion counts whether or not an entity is behind it (a creeper, a crystal, a lit block of
	 * TNT of nobody's).
	 */
	public static boolean mobSourced(DamageSource source) {
		if (byPlayer(source)) return false;
		Entity cause = source.getEntity();
		if (source.is(DamageTypes.MOB_ATTACK) || source.is(DamageTypes.MOB_ATTACK_NO_AGGRO) || source.is(DamageTypeTags.IS_PLAYER_ATTACK)) {
			return cause instanceof LivingEntity;
		}
		if (source.is(DamageTypeTags.IS_PROJECTILE)) return cause instanceof Mob;
		return source.is(DamageTypes.EXPLOSION) || source.is(DamageTypes.PLAYER_EXPLOSION);
	}

	public static boolean directMelee(DamageSource source, ServerPlayer player) {
		return source.getEntity() == player && source.getDirectEntity() == player && source.is(DamageTypeTags.IS_PLAYER_ATTACK);
	}

	public static boolean byPlayerOrOwned(DamageSource source) {
		return byPlayer(source) || owner(source.getDirectEntity()) instanceof Player || owner(source.getEntity()) instanceof Player;
	}

	private static @Nullable Entity owner(@Nullable Entity entity) {
		return entity instanceof TraceableEntity traceable ? traceable.getOwner() : null;
	}

	/** Bulwark needs a mob behind the hit, even for an explosion. */
	static @Nullable Mob bulwarkAttacker(DamageSource source) {
		if (byPlayerOrOwned(source)) return null;
		Entity cause = source.getEntity();
		Entity direct = source.getDirectEntity();
		Entity owner = owner(direct);
		if (source.is(DamageTypeTags.IS_PROJECTILE) || source.is(DamageTypeTags.IS_EXPLOSION)) {
			if (cause instanceof Mob mob) return mob;
			if (owner instanceof Mob mob) return mob;
			return direct instanceof Mob mob ? mob : null;
		}
		if (source.is(DamageTypes.MOB_ATTACK) || source.is(DamageTypes.MOB_ATTACK_NO_AGGRO) || source.is(DamageTypeTags.IS_PLAYER_ATTACK)) {
			return cause instanceof Mob mob ? mob : null;
		}
		return null;
	}

}
