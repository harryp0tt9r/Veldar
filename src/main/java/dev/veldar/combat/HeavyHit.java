package dev.veldar.combat;

import java.util.function.ToLongFunction;

import org.jspecify.annotations.Nullable;

import net.minecraft.core.particles.DustParticleOptions;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.LivingEntity;

import dev.veldar.Veldar;
import dev.veldar.data.RuntimeState;
import dev.veldar.data.VeldarAttachments;
import dev.veldar.mana.DripService;
import dev.veldar.mana.ManaService;
import dev.veldar.power.Ambience;
import dev.veldar.power.LoadoutEntry;
import dev.veldar.power.LoadoutService;

/**
 * «Тяжёлый удар слабее» (docs/powers/iron_heart.md, stage 1 of the Железное Сердце chestplate, class П): a blow of a mob (a
 * zombie's spear included), a projectile a mob shot or an explosion nobody on the player side caused, that does 3 or more
 * after armor, is weaker by a quarter, at most 3 health. Its numbers are the params of heavy_hit.json (min_damage, cut,
 * max_cut, lock_ticks).
 * <p>
 * It is a hook of the damage chain (DamageHooks, AFTER_ARMOR at ORDER_HEAVY_HIT), so the threshold and the cap are measured
 * on the damage after armor, Resistance and enchantments, which is what the health would lose, and it comes before the
 * edge of Набат (ORDER_EDGE): a lethal heavy hit is cut first, and the edge applies only if the cut hit is still lethal.
 * <p>
 * Every cut costs a drop, ManaService.drip(player, heavy_hit, "hit_taken"): paid, the hit is cut; weak (the Ether is under
 * the line), the hit goes as it is and nothing is taken. A hit under the threshold, one inside the lock (30 ticks per wearer
 * after a cut), one of a source that is not on the list (a fall, fire, lava, drowning, poison, wither, thorns, hunger, a
 * block, anything of a player: directly, by his projectile or his explosion; a tamed pet is a mob) and one on a player
 * in creative or spectator mode ask for nothing. It works only while the chest piece sounds (granted, stage 1 or more).
 * Seen and heard: rust-red dust on the chest and a quiet chain (volume 0.5, about 8 blocks); the rider posts no noise.
 * The clock is the server tick counter (a seam for tests). Server thread only.
 */
public final class HeavyHit {
	public static final Identifier POWER = Veldar.id("heavy_hit");
	public static final String TRIGGER = "hit_taken";
	// The dust colour of the Железное Сердце (docs/MASTER_POWERS.md): rust red; the Набат ring uses it too
	public static final int DUST_COLOR = 0xB8472A;
	// The quiet chain is sent to the players within this many blocks only
	public static final double HEARD_RADIUS = 8.0;

	private static volatile ToLongFunction<MinecraftServer> clock = MinecraftServer::getTickCount;

	private HeavyHit() {
	}

	public static void init() {
		DamageHooks.register(DamageHooks.Stage.AFTER_ARMOR, DamageHooks.ORDER_HEAVY_HIT, "heavy_hit", HeavyHit::apply);
	}

	// Replaces the clock of the lock (the server tick counter by default), for tests; returns the one that was there
	public static ToLongFunction<MinecraftServer> setClock(@Nullable ToLongFunction<MinecraftServer> replacement) {
		ToLongFunction<MinecraftServer> before = clock;
		clock = replacement != null ? replacement : MinecraftServer::getTickCount;
		return before;
	}

	static float apply(LivingEntity victim, DamageSource source, float amount) {
		if (!(victim instanceof ServerPlayer player) || amount <= 0.0F || player.isCreative() || player.isSpectator()) return amount;
		if (!(source instanceof OathDamage) && !HitSources.mobSourced(source)) return amount;
		LoadoutEntry entry = LoadoutService.sounding(player, POWER);
		if (entry == null) return amount;
		if (amount < entry.power().param("min_damage", 3.0F)) return amount;
		long now = clock.applyAsLong(player.level().getServer());
		RuntimeState state = VeldarAttachments.runtime(player);
		int lock = Math.round(entry.power().param("lock_ticks", 30.0F));
		// A lock end in the future by more than a lock is a clock that started over: long past
		if (state.heavyHitLockEnd() > now && state.heavyHitLockEnd() - now <= lock) return amount;
		if (ManaService.drip(player, POWER, TRIGGER) != DripService.Result.PAID) return amount;
		state.lockHeavyHit(now + lock);
		float cut = Math.min(entry.power().param("cut", 0.25F) * amount, entry.power().param("max_cut", 3.0F));
		spark(player);
		return amount - cut;
	}

	// Rust-red dust on the chest and a chain clink, quiet (heard within HEARD_RADIUS blocks only: a sound packet's own range is 16); no noise event
	private static void spark(ServerPlayer player) {
		ServerLevel level = player.level();
		level.sendParticles(new DustParticleOptions(DUST_COLOR, 1.0F), player.getX(), player.getY(0.7), player.getZ(), 8, 0.25, 0.2, 0.25, 0.0);
		Ambience.HEAVY_HIT.playWithin(level, player.position(), HEARD_RADIUS);
	}
}
