package dev.veldar.windfall;

import java.util.ArrayDeque;
import java.util.Comparator;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.phys.Vec3;

import net.fabricmc.fabric.api.entity.event.v1.ServerEntityLevelChangeEvents;
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.entity.event.v1.ServerPlayerEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerEntityEvents;

import dev.veldar.fx.VeldarSound;
import dev.veldar.fx.Mote;
import dev.veldar.Veldar;
import dev.veldar.combat.Bulwark;
import dev.veldar.combat.CanAffect;
import dev.veldar.combat.CombatClock;
import dev.veldar.combat.HitSources;
import dev.veldar.mana.ManaService;
import dev.veldar.data.VeldarAttachments;
import dev.veldar.artifact.Artifacts;
import dev.veldar.power.LoadoutEntry;
import dev.veldar.power.LoadoutService;
import dev.veldar.power.PowerSlot;
import dev.veldar.rescue.DeathSaves;
import dev.veldar.rescue.Surety;
import dev.veldar.scheduler.VeldarScheduler;
import dev.veldar.sign.Sign;
import dev.veldar.sign.SignService;

public final class OnceHuman {
	public static final Identifier POWER = Veldar.id("once_human");
	public static final String RITUAL_RISEN = "veldar:ritual_risen";
	public static final String VELDAR_BOSS = "veldar:boss";
	private static final Identifier MERCY = POWER.withSuffix("_mercy");
	private static final Identifier RETURN = POWER.withSuffix("_return");
	private static final int SOUL_TICKS = 1800;
	private static final int LIMIT = 3;
	private static final int MERCY_TICKS = 60;
	private static final int RETURN_TICKS = 12_000;
	private static final double RADIUS_SQR = 8 * 8;
	private static final Map<UUID, Pool> POOLS = new HashMap<>();
	private static final Map<UUID, Long> MERCY_LOCKS = new HashMap<>();

	private static final class Pool {
		final UUID axe;
		final ServerLevel level;
		final ArrayDeque<Long> expiry = new ArrayDeque<>(LIMIT);

		Pool(UUID axe, ServerLevel level) {
			this.axe = axe;
			this.level = level;
		}
	}

	private OnceHuman() {
	}

	public static void init() {
		ServerLivingEntityEvents.AFTER_DEATH.register(OnceHuman::killed);
		ServerEntityEvents.EQUIPMENT_CHANGE.register((entity, slot, previous, current) -> {
			if (!(entity instanceof ServerPlayer owner) || slot != EquipmentSlot.MAINHAND) return;
			Pool pool = POOLS.get(owner.getUUID());
			var artifact = Artifacts.data(current);
			if (pool != null && (artifact == null || !pool.axe.equals(artifact.instance()))) clearSouls(owner);
		});
		ServerEntityLevelChangeEvents.AFTER_PLAYER_CHANGE_LEVEL.register((player, origin, destination) -> clearSouls(player));
		DeathSaves.register(DeathSaves.ORDER_RETURN, "return", OnceHuman::rescue);
		VeldarScheduler.every(5, "once_human", OnceHuman::tick);
		ServerPlayerEvents.LEAVE.register(player -> POOLS.remove(player.getUUID()));
		ServerLifecycleEvents.SERVER_STOPPED.register(server -> {
			POOLS.clear();
			MERCY_LOCKS.clear();
		});
	}

	private static @Nullable LoadoutEntry axe(ServerPlayer player) {
		if (!player.isAlive() || player.isRemoved() || player.isSpectator() || player.isCreative()) return null;
		LoadoutEntry entry = LoadoutService.sounding(player, POWER);
		return entry != null && entry.slot() == PowerSlot.MAINHAND ? entry : null;
	}

	private static void killed(LivingEntity entity, DamageSource source) {
		if (entity instanceof ServerPlayer player) clearSouls(player);
		if (!(source.getEntity() instanceof ServerPlayer owner) || !(entity instanceof Mob mob)
			|| !CanAffect.risen(mob) || CanAffect.boss(mob) || mob.entityTags().contains(VELDAR_BOSS)
			|| mob.entityTags().contains(RITUAL_RISEN) || !HitSources.directMelee(source, owner)) return;
		LoadoutEntry entry = axe(owner);
		if (entry == null) return;
		if (!CombatClock.inCombat(owner) || entry.power().param("once_human_combat_souls", 0) > 0) {
			collectSoul(owner, mob, entry);
		}
		if (entry.power().param("once_human_apples", 0) > 0) OnceHumanApples.drop(owner, mob);
	}

	private static void collectSoul(ServerPlayer owner, Mob mob, LoadoutEntry entry) {
		Pool pool = POOLS.get(owner.getUUID());
		if (pool == null || !entry.instance().equals(pool.axe) || owner.level() != pool.level) {
			pool = new Pool(entry.instance(), owner.level());
			POOLS.put(owner.getUUID(), pool);
		}
		long now = pool.level.getGameTime();
		prune(pool, now);
		if (pool.expiry.size() >= LIMIT) pool.expiry.removeFirst();
		pool.expiry.addLast(now + SOUL_TICKS);
		status(owner, pool, now);
		Vec3 at = mob.position();
		pool.level.sendParticles(Mote.SOUL, at.x, at.y + .9, at.z, 8, .2, .35, .2, .015);
	}

	private static void clearSouls(ServerPlayer player) {
		if (POOLS.remove(player.getUUID()) != null) SignService.remove(player, POWER);
	}

	private static boolean rescue(ServerPlayer ward, DamageSource source, float amount) {
		if (CombatClock.inCombat(ward) || !Surety.eligibleSource(source) || Surety.protecting(ward)) return false;
		ServerLevel level = ward.level();
		long now = level.getGameTime();
		if (ward.getAttachedOrElse(VeldarAttachments.SOUL_RETURN_END, Long.MIN_VALUE) > now) return false;
		var candidates = level.players().stream()
			.filter(owner -> owner.distanceToSqr(ward) <= RADIUS_SQR && Bulwark.friendly(owner, ward))
			.sorted(Comparator.comparingDouble(ward::distanceToSqr)).toList();
		for (ServerPlayer owner : candidates) {
			Pool pool = POOLS.get(owner.getUUID());
			LoadoutEntry entry = axe(owner);
			if (!valid(owner, pool, entry) || CombatClock.inCombat(owner)) continue;
			prune(pool, now);
			if (!spend(owner, pool, 2, price(entry, "return", 8), now)) continue;
			ward.setAttached(VeldarAttachments.SOUL_RETURN_END, now + RETURN_TICKS);
			ward.setHealth(Math.min(2, ward.getMaxHealth()));
			Surety.grace(ward, source);
			SignService.set(ward, RETURN, 60, 60, Sign.NO_NUMBER);
			SignService.set(owner, RETURN, 60, 60, Sign.NO_NUMBER);
			transfer(level, owner, ward);
			return true;
		}
		return false;
	}

	private static boolean valid(ServerPlayer owner, @Nullable Pool pool, @Nullable LoadoutEntry entry) {
		return pool != null && entry != null && pool.axe.equals(entry.instance()) && pool.level == owner.level();
	}

	private static void tick(MinecraftServer server) {
		POOLS.entrySet().removeIf(item -> {
			ServerPlayer owner = server.getPlayerList().getPlayer(item.getKey());
			if (owner == null) return true;
			LoadoutEntry entry = axe(owner);
			Pool pool = item.getValue();
			if (!valid(owner, pool, entry)) {
				SignService.remove(owner, POWER);
				return true;
			}
			long now = pool.level.getGameTime();
			prune(pool, now);
			status(owner, pool, now);
			if (pool.expiry.isEmpty()) return true;
			if (now >= MERCY_LOCKS.getOrDefault(owner.getUUID(), Long.MIN_VALUE) && !CombatClock.inCombat(owner)) mercy(owner, pool, entry, now);
			return false;
		});
		long now = server.overworld().getGameTime();
		MERCY_LOCKS.values().removeIf(end -> end <= now);
	}

	private static void mercy(ServerPlayer owner, Pool pool, LoadoutEntry entry, long now) {
		ServerPlayer target = pool.level.players().stream().filter(other -> other == owner || Bulwark.allies(owner, other))
			.filter(other -> other.isAlive() && !CombatClock.inCombat(other) && other.distanceToSqr(owner) <= RADIUS_SQR)
			.filter(other -> other.getHealth() <= other.getMaxHealth() * .5F)
			.min(Comparator.comparingDouble(other -> other.getHealth() / other.getMaxHealth())).orElse(null);
		int price = price(entry, "mercy", 6);
		if (target == null) return;
		if (entry.power().param("once_human_mercy_reserve", 0) > 0
			&& (long) (ManaService.centi(owner) - price) * 10 < ManaService.maxCenti(owner)) return;
		if (!spend(owner, pool, 1, price, now)) return;
		MERCY_LOCKS.put(owner.getUUID(), now + MERCY_TICKS);
		target.heal(4);
		SignService.set(target, MERCY, 60, 60, Sign.NO_NUMBER);
		transfer(pool.level, owner, target);
	}

	private static int price(LoadoutEntry entry, String action, int fallback) {
		return Math.max(0, Math.round(entry.power().param(action, fallback) * 100));
	}

	private static boolean spend(ServerPlayer owner, Pool pool, int souls, int price, long now) {
		if (pool.expiry.size() < souls || !ManaService.spend(owner, price, POWER)) return false;
		for (int i = 0; i < souls; i++) pool.expiry.removeFirst();
		status(owner, pool, now);
		return true;
	}

	private static void prune(Pool pool, long now) {
		while (!pool.expiry.isEmpty() && pool.expiry.getFirst() <= now) pool.expiry.removeFirst();
	}

	private static void status(ServerPlayer owner, Pool pool, long now) {
		if (pool.expiry.isEmpty()) SignService.remove(owner, POWER);
		else SignService.set(owner, POWER, SOUL_TICKS, (int) (pool.expiry.getFirst() - now), pool.expiry.size());
	}

	private static void transfer(ServerLevel level, ServerPlayer owner, ServerPlayer target) {
		Vec3 to = target.position().add(0, .85, 0);
		if (owner == target) {
			for (int i = 0; i < 8; i++) {
				double angle = i * Math.PI / 4;
				level.sendParticles(Mote.SOUL, to.x + .65 * Math.cos(angle), to.y - .25,
					to.z + .65 * Math.sin(angle), 1, 0, 0, 0, 0);
			}
		} else {
			Vec3 from = owner.position().add(0, .85, 0);
			for (int i = 1; i <= 10; i++) {
				double step = i / 10.0;
				Vec3 at = from.lerp(to, step).add(0, 2 * step * (1 - step), 0);
				level.sendParticles(Mote.SOUL, at.x, at.y, at.z, 2, .08, .08, .08, .005);
			}
		}
		level.playSound(null, to.x, to.y, to.z, VeldarSound.RESIN_RELEASE.event(), SoundSource.PLAYERS, .8F, .9F);
	}
}
