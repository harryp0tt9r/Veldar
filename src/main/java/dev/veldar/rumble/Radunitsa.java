package dev.veldar.rumble;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.function.ToLongFunction;

import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.entity.event.v1.ServerPlayerEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.tags.DamageTypeTags;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.damagesource.DamageTypes;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;

import dev.veldar.Veldar;
import dev.veldar.combat.CanAffect;
import dev.veldar.combat.DamageHooks;
import dev.veldar.combat.HitSources;
import dev.veldar.fx.Mote;
import dev.veldar.mana.ManaService;
import dev.veldar.power.LoadoutService;
import dev.veldar.scheduler.VeldarScheduler;
import dev.veldar.sign.Sign;
import dev.veldar.sign.SignIds;
import dev.veldar.sign.SignService;

/** The two lights belong to the wearer for the session and recharge even while the shovel is put away. */
public final class Radunitsa {
	public static final Identifier POWER = Veldar.id("radunitsa_guard");
	private static final int LIGHTS = 2;
	private static final int SHORTFALL_TICKS = 16;
	private static final Mote LIGHT = Mote.Shape.STAR.of(0xd5f3ff, 0.75F);
	private static final Map<UUID, long[]> RETURN_AT = new HashMap<>();

	private static ToLongFunction<MinecraftServer> clock = MinecraftServer::getTickCount;

	private Radunitsa() {
	}

	public static void init() {
		DamageHooks.register(DamageHooks.Stage.AFTER_ARMOR, DamageHooks.ORDER_RADUNITSA, "radunitsa_guard", Radunitsa::absorb);
		VeldarScheduler.every(5, "radunitsa_guard", Radunitsa::tick);
		ServerPlayerEvents.LEAVE.register(player -> RETURN_AT.remove(player.getUUID()));
		ServerLifecycleEvents.SERVER_STOPPED.register(server -> RETURN_AT.clear());
		ServerLivingEntityEvents.AFTER_DEATH.register((entity, source) -> {
			if (entity instanceof ServerPlayer player) {
				SignService.remove(player, SignIds.RADUNITSA_LIGHTS);
				SignService.remove(player, SignIds.RADUNITSA_SHORTFALL);
			}
		});
	}

	// GameTests can advance the recharge without interleaving changes to the shared master registry.
	public static ToLongFunction<MinecraftServer> setClock(ToLongFunction<MinecraftServer> replacement) {
		var previous = clock;
		clock = replacement;
		return previous;
	}

	private static boolean active(ServerPlayer player) {
		return player.isAlive() && !player.isCreative() && !player.isSpectator();
	}

	private static float absorb(LivingEntity victim, DamageSource source, float amount) {
		if (!(victim instanceof ServerPlayer player) || !active(player) || amount <= 0 || !eligible(source)) return amount;
		var entry = LoadoutService.sounding(player, POWER);
		if (entry == null || amount < entry.power().param("min_damage", 3)) return amount;

		long now = clock.applyAsLong(player.level().getServer());
		long[] returns = RETURN_AT.computeIfAbsent(player.getUUID(), id -> new long[LIGHTS]);
		int light = returns[0] <= now ? 0 : 1;
		if (returns[light] > now) return amount;
		int cost = entry.grant().mana() * 100;
		int floor = (ManaService.maxCenti(player) + 9) / 10;
		if (ManaService.centi(player) - cost < floor || !ManaService.spend(player, cost, POWER)) {
			SignService.set(player, SignIds.RADUNITSA_SHORTFALL, SHORTFALL_TICKS, SHORTFALL_TICKS, Sign.NO_NUMBER);
			return amount;
		}

		returns[light] = now + Math.max(1, Math.round(entry.power().param("recharge_ticks", 400)));
		SignService.remove(player, SignIds.RADUNITSA_SHORTFALL);
		showLights(player, ready(returns, now));
		repel(player, source, entry.power().param("shooter_max", 6), entry.power().param("knockback", 0.52F));
		var level = player.level();
		level.sendParticles(LIGHT, player.getX(), player.getEyeY(), player.getZ(), 8, .32, .2, .32, .04);
		level.playSound(null, player.blockPosition(), SoundEvents.AMETHYST_BLOCK_CHIME, SoundSource.PLAYERS, .5F, 1.2F);
		return Math.max(0, amount - entry.power().param("max_absorb", 6));
	}

	private static boolean eligible(DamageSource source) {
		if (HitSources.byPlayerOrOwned(source) || source.is(DamageTypeTags.IS_FIRE)) return false;
		// Vanilla puts ordinary falls in BYPASSES_ARMOR too. Pearls and stalagmites are separate types.
		if (source.is(DamageTypes.FALL)) return true;
		if (source.is(DamageTypeTags.BYPASSES_ARMOR) || source.is(DamageTypes.BAD_RESPAWN_POINT)) return false;
		return HitSources.mobSourced(source) || source.is(DamageTypeTags.IS_EXPLOSION)
			|| (source.getEntity() instanceof Mob && (source.is(DamageTypes.STING) || source.is(DamageTypes.SPIT)));
	}

	private static void repel(ServerPlayer player, DamageSource source, float shooterMax, float strength) {
		if (source.is(DamageTypeTags.IS_EXPLOSION) || source.is(DamageTypes.FALL)) return;
		if (!(source.getEntity() instanceof LivingEntity attacker) || !attacker.isAlive()
			|| !CanAffect.offensive(player, attacker) || attacker.entityTags().contains("veldar:boss")) return;
		if (source.is(DamageTypeTags.IS_PROJECTILE) && attacker.distanceToSqr(player) > shooterMax * shooterMax) return;
		attacker.knockback(strength, player.getX() - attacker.getX(), player.getZ() - attacker.getZ(),
			player.damageSources().playerAttack(player), 0);
	}

	private static int ready(long[] returns, long now) {
		int count = 0;
		for (long deadline : returns) {
			if (deadline <= now) count++;
		}
		return count;
	}

	private static void showLights(ServerPlayer player, int count) {
		if (SignService.has(player, SignIds.RADUNITSA_LIGHTS)) {
			SignService.number(player, SignIds.RADUNITSA_LIGHTS, count);
		} else {
			SignService.set(player, SignIds.RADUNITSA_LIGHTS, count);
		}
	}

	private static void tick(MinecraftServer server) {
		long now = clock.applyAsLong(server);
		for (ServerPlayer player : server.getPlayerList().getPlayers()) {
			if (!active(player) || LoadoutService.sounding(player, POWER) == null) {
				SignService.remove(player, SignIds.RADUNITSA_LIGHTS);
				SignService.remove(player, SignIds.RADUNITSA_SHORTFALL);
				continue;
			}
			long[] returns = RETURN_AT.get(player.getUUID());
			showLights(player, returns == null ? LIGHTS : ready(returns, now));
			for (int light = 0; light < LIGHTS; light++) {
				if (returns != null && returns[light] > now) continue;
				double angle = now * .11 + light * Math.PI;
				player.level().sendParticles(LIGHT, player.getX() + .44 * Math.cos(angle), player.getEyeY() + .25,
					player.getZ() + .44 * Math.sin(angle), 1, 0, 0, 0, 0);
			}
		}
	}
}
