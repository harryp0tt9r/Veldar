package dev.veldar.combat;

import org.jspecify.annotations.Nullable;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.damagesource.DamageTypes;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;

import net.fabricmc.fabric.api.entity.event.v1.ServerEntityCombatEvents;
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;

import dev.veldar.channel.ChannelService;
import dev.veldar.memory.MemoryHooks;
import dev.veldar.petrel.BeatenPath;

/**
 * The router of the damage and kill events (KB 93 §4.7): one listener per Fabric event, a fixed order inside, so the
 * later steps add their hooks to these methods after the clock and not as listeners of their own. Today it feeds the
 * combat clock: a player who damages another player (melee, an own arrow or other projectile, a thrown potion: the
 * damage source names the owner as its entity) or kills one starts, or starts over, his own clock (CombatClock). After the
 * clock, a player who took damage loses his channel (0.2.13, ChannelService).
 * <p>
 * AFTER_DAMAGE does not fire for a killing blow, hence AFTER_KILLED_OTHER_ENTITY (Fabric also fires it for a player
 * victim). Nothing here is reached when the hit is refused earlier: PvP off (the pvp game rule), friendly fire in a
 * team, a creative or not yet loaded victim, a stranger's master that cancels the swing (StrangerGuard, a different
 * event). Thorns are the victim's reflection, not a hit of his: they start nothing.
 */
public final class CombatEvents {
	private CombatEvents() {
	}

	public static void init() {
		ServerLivingEntityEvents.AFTER_DAMAGE.register(CombatEvents::afterDamage);
		ServerEntityCombatEvents.AFTER_KILLED_OTHER_ENTITY.register(CombatEvents::afterKilled);
	}

	/**
	 * baseDamage is the damage before the shield and the other cuts: a hit a shield stopped still struck the player, one of
	 * 0 (a snowball, an egg, a fishing hook) struck nothing.
	 */
	private static void afterDamage(LivingEntity victim, DamageSource source, float baseDamage, float damage, boolean blocked) {
		// 1. The clock (KB 93 §4.7)
		if (baseDamage > 0 && victim instanceof ServerPlayer target) startClock(source.getEntity(), target, source);
		// 2. The channel interrupt: damage is what Fabric reports as taken after the shield, before armor and absorbers (a hit the
		// shield stopped, or of 0, interrupts nothing; one taken on the Набат edge does). The attacker's and the victim's hooks
		// come after it
		if (damage > 0.0F && victim instanceof ServerPlayer player) ChannelService.end(player, ChannelService.Reason.DAMAGE);
		// 3. Memory (0.2.14): the hit the chest took, the arrow that landed
		if (victim instanceof ServerPlayer player) MemoryHooks.damageTaken(player, source, damage);
		MemoryHooks.damageDealt(victim, source, damage);
	}

	private static void afterKilled(ServerLevel level, Entity killer, LivingEntity killed, DamageSource source) {
		if (killed instanceof ServerPlayer target) startClock(killer, target, source);
		MemoryHooks.killed(killer, killed, source);
	}

	// The clock of the attacker when it is another player and the damage is not a thorns reflection
	private static void startClock(@Nullable Entity attacker, ServerPlayer target, DamageSource source) {
		if (attacker instanceof ServerPlayer player && player != target && !source.is(DamageTypes.THORNS)) {
			CombatClock.start(player);
			BeatenPath.onCombatStarted(player);
			Bulwark.notePlayerHit(player, target);
		}
	}
}
