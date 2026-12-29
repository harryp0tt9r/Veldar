package dev.veldar.rumble;

import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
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
import dev.veldar.mana.ManaRules;
import dev.veldar.mana.ManaService;
import dev.veldar.power.LoadoutEntry;
import dev.veldar.power.LoadoutService;
import dev.veldar.scheduler.VeldarScheduler;
import dev.veldar.sign.Sign;
import dev.veldar.sign.SignIds;
import dev.veldar.sign.SignService;

/** Each light represents an absorption the wearer can afford, up to two visible lights. */
public final class Radunitsa {
	public static final Identifier POWER = Veldar.id("radunitsa_guard");
	private static final int LIGHTS = 2;
	private static final int SHORTFALL_TICKS = 16;
	private static final Mote LIGHT = Mote.Shape.STAR.of(0xd5f3ff, 0.75F);
	private Radunitsa() {
	}

	public static void init() {
		DamageHooks.register(DamageHooks.Stage.AFTER_ARMOR, DamageHooks.ORDER_RADUNITSA, "radunitsa_guard", Radunitsa::absorb);
		VeldarScheduler.every(5, "radunitsa_guard", Radunitsa::tick);
		ServerLivingEntityEvents.AFTER_DEATH.register((entity, source) -> {
			if (entity instanceof ServerPlayer player) {
				SignService.remove(player, SignIds.RADUNITSA_LIGHTS);
				SignService.remove(player, SignIds.RADUNITSA_SHORTFALL);
			}
		});
	}

	private static boolean active(ServerPlayer player) {
		return player.isAlive() && !player.isCreative() && !player.isSpectator();
	}

	private static float absorb(LivingEntity victim, DamageSource source, float amount) {
		if (!(victim instanceof ServerPlayer player) || !active(player) || amount <= 0 || !eligible(source)) return amount;
		var entry = LoadoutService.sounding(player, POWER);
		if (entry == null || amount < entry.power().param("min_damage", 3)) return amount;

		int cost = cost(entry);
		int floor = floor(player);
		if (ManaService.powerCenti(player) - cost < floor || !ManaService.spend(player, cost, POWER)) {
			SignService.set(player, SignIds.RADUNITSA_SHORTFALL, SHORTFALL_TICKS, SHORTFALL_TICKS, Sign.NO_NUMBER);
			return amount;
		}

		SignService.remove(player, SignIds.RADUNITSA_SHORTFALL);
		showLights(player, ready(player, entry));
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

	private static int cost(LoadoutEntry entry) {
		return (entry.grant().mana() > 0 ? entry.grant().mana() : 8) * 100;
	}

	private static int floor(ServerPlayer player) {
		return ManaRules.reserve(player) * 10;
	}

	private static int ready(ServerPlayer player, LoadoutEntry entry) {
		return Math.clamp((ManaService.powerCenti(player) - floor(player)) / cost(entry), 0, LIGHTS);
	}

	private static void showLights(ServerPlayer player, int count) {
		if (SignService.has(player, SignIds.RADUNITSA_LIGHTS)) {
			SignService.number(player, SignIds.RADUNITSA_LIGHTS, count);
		} else {
			SignService.set(player, SignIds.RADUNITSA_LIGHTS, count);
		}
	}

	private static void tick(MinecraftServer server) {
		long now = server.getTickCount();
		for (ServerPlayer player : server.getPlayerList().getPlayers()) {
			var entry = LoadoutService.sounding(player, POWER);
			if (!active(player) || entry == null) {
				SignService.remove(player, SignIds.RADUNITSA_LIGHTS);
				SignService.remove(player, SignIds.RADUNITSA_SHORTFALL);
				continue;
			}
			int ready = ready(player, entry);
			showLights(player, ready);
			for (int light = 0; light < ready; light++) {
				double angle = now * .11 + light * Math.PI;
				player.level().sendParticles(LIGHT, player.getX() + .44 * Math.cos(angle), player.getEyeY() + .25,
					player.getZ() + .44 * Math.sin(angle), 1, 0, 0, 0, 0);
			}
		}
	}
}
