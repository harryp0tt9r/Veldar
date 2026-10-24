package dev.veldar.combat;

import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.damagesource.DamageTypes;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;

import dev.veldar.power.table.PowerTables;

/**
 * The mace ceiling (docs/MASTER_POWERS.md «PvP», «Булава»): a mace hit does a player at most mace_player_cap damage
 * (power_rules.json, 10), whoever strikes. Звездопад cancels fall damage and Падучая throws any player upward, so a
 * smash from a high fall (about 26 from seven blocks in vanilla against 20 health) would otherwise be a one-hit kill.
 * <p>
 * The whole smash attack carries the damage type minecraft:mace_smash (MaceItem.getItemDamageSource returns
 * DamageSources.mace(attacker) whenever the wielder's fall distance is above 1.5 and he is not gliding; the bonus is
 * added to that one hit), so the type is the rule. A mace blow that is not a smash is player_attack and is not touched,
 * and so is every victim that is not a player (mobs keep the full smash).
 * <p>
 * The cap sits in AFTER_ARMOR, last (ORDER_CAP), on the damage the player actually takes: the ceiling is on what the
 * hit does to him, and armor, Resistance and protection still reduce a hit under it as they always do. Put before the
 * armor step it would cap the raw number and then cut it again, so a player in diamond armor would take a fraction of
 * the 10 the rule promises everyone, and a mace would be useless against armor. Last, so no bonus can lift it.
 */
public final class MaceCap {
	private MaceCap() {
	}

	public static void init() {
		DamageHooks.register(DamageHooks.Stage.AFTER_ARMOR, DamageHooks.ORDER_CAP, "mace_cap", MaceCap::apply);
	}

	// The amount a hit on this victim does under the cap
	static float apply(LivingEntity victim, DamageSource source, float amount) {
		if (!(victim instanceof Player) || !source.is(DamageTypes.MACE_SMASH)) return amount;
		return Math.min(amount, PowerTables.server().rules().macePlayerCap());
	}
}
