package dev.veldar.grave;

import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

import eu.pb4.graves.GravesApi;
import eu.pb4.graves.grave.Grave;
import eu.pb4.graves.grave.GraveState;

import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.memory.MemoryModuleType;
import net.minecraft.world.entity.ai.memory.MemoryStatus;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;

import dev.veldar.fx.VeldarSound;
import dev.veldar.fx.Mote;
import dev.veldar.Veldar;
import dev.veldar.combat.Bulwark;
import dev.veldar.combat.CanAffect;
import dev.veldar.mana.ManaService;
import dev.veldar.power.EffectResult;
import dev.veldar.power.LoadoutEntry;
import dev.veldar.power.LoadoutService;
import dev.veldar.power.PowerContext;
import dev.veldar.power.PowerDef;
import dev.veldar.power.PowerEffect;
import dev.veldar.power.PowerEffects;
import dev.veldar.power.PowerGrant;
import dev.veldar.scheduler.VeldarScheduler;
import dev.veldar.sign.Sign;
import dev.veldar.sign.SignService;

public final class Candle implements PowerEffect {
	public static final Identifier POWER = Veldar.id("candle");
	private static final Identifier THREAD = POWER.withSuffix("_thread");
	private static final int DURATION = 3600;
	private static final int THREAD_TICKS = 36_000;
	private static final int LIMIT = 3;
	private static final int THREAD_LIMIT = 6;
	private static final double THREAD_REACH = 160;
	private static final double RADIUS = 8;
	private static final double RADIUS_SQR = RADIUS * RADIUS;
	private static final Mote MOON = Mote.Shape.FEATHER.of(0xB9C6F2, 1.3F);
	private static final LinkedHashMap<Long, Grave> RECENT = new LinkedHashMap<>();
	private static final Map<Long, Circle> LIT = new LinkedHashMap<>();
	private static final Map<Long, Long> FINISHED_THREADS = new LinkedHashMap<>();

	private record Circle(UUID keeper, UUID fallen, Identifier world, long id, long end) {
	}

	private Candle() {
	}

	public static void init() {
		PowerEffects.register(POWER, new Candle());
		GravesApi.CREATED.register(grave -> {
			if (!suitable(grave)) return;
			if (RECENT.size() >= 256) RECENT.pollFirstEntry();
			RECENT.put(grave.getId(), grave);
		});
		GravesApi.REMOVED.register((grave, reason) -> forget(grave));
		GravesApi.TAKEN.register((grave, player, stack) -> {
			if (!suitable(grave)) forget(grave);
		});
		GravesApi.OBELISK_TICK.register((grave, level) -> {
			if (!suitable(grave)) forget(grave);
		});
		ObeliskDrain.addExemption(Candle::exempt);
		VeldarScheduler.every(1, "candle_circle", Candle::tick);
		ServerLifecycleEvents.SERVER_STOPPED.register(server -> {
			RECENT.clear();
			LIT.clear();
			FINISHED_THREADS.clear();
		});
	}

	@Override
	public boolean showsPressSign() {
		return true;
	}

	@Override
	public boolean managesPrice() {
		return true;
	}

	@Override
	public EffectResult apply(PowerContext ctx) {
		ServerPlayer keeper = ctx.player();
		ServerLevel level = keeper.level();
		if (LIT.values().stream().filter(circle -> circle.keeper().equals(keeper.getUUID())).count() >= LIMIT) return EffectResult.refused();
		Grave grave = select(keeper, threadReachSquared(ctx.power()));
		if (grave == null) return EffectResult.refused();

		PowerGrant grant = ctx.grant();
		int distance = (int) (Math.sqrt(ObeliskCorruption.distanceSquared(grave, keeper.position())) / 20);
		int extra = Math.round(ctx.power().param("per_20_blocks", 1) * Math.min(8, distance));
		PowerGrant priced = new PowerGrant(grant.power(), grant.source(), grant.key(), grant.priority(), grant.conditions(),
			grant.minStage(), grant.cooldownTicks(), grant.params(), Math.max(0, grant.mana() + extra), grant.manaClass(), grant.requiresTuning());
		int price = ManaService.cost(keeper, priced);
		if (ManaService.shortfall(keeper, priced, price) != null || !ManaService.spend(keeper, price * 100, POWER)) {
			return EffectResult.refused();
		}

		Circle circle = new Circle(keeper.getUUID(), grave.getOwnerId(), level.dimension().identifier(), grave.getId(),
			level.getGameTime() + DURATION);
		LIT.put(grave.getId(), circle);
		RECENT.remove(grave.getId());
		long threadEnd = grave.getGameCreationTime() + THREAD_TICKS;
		if (threadEnd > level.getGameTime()) FINISHED_THREADS.put(grave.getId(), threadEnd);
		Vec3 center = center(grave);
		calm(level, center);
		paint(level, center);
		level.playSound(null, center.x, center.y, center.z, VeldarSound.GRAVE_CANDLE.event(), SoundSource.PLAYERS, .7F, 1.25F);
		refreshCircleSign(keeper);
		ServerPlayer fallen = level.getServer().getPlayerList().getPlayer(grave.getOwnerId());
		if (fallen != null && fallen != keeper && fallen.level() == level) {
			refreshCircleSign(fallen);
		}
		return EffectResult.success();
	}

	private static double threadReachSquared(PowerDef power) {
		double reach = power.param("candle_thread_reach", (float) THREAD_REACH);
		return reach * reach;
	}

	private static @Nullable Grave select(ServerPlayer keeper, double reachSquared) {
		Grave own = ownThread(keeper, reachSquared);
		List<Grave> threads = threads(keeper, reachSquared);
		if (own != null && (threads.isEmpty() || ObeliskCorruption.distanceSquared(own, keeper.position())
			<= ObeliskCorruption.distanceSquared(threads.getFirst(), keeper.position()))) return own;
		if (!threads.isEmpty()) return threads.getFirst();
		Vec3 origin = keeper.position();
		return GravesApi.getGravesNear(keeper.level().dimension().identifier(), origin.x, origin.y, origin.z, RADIUS).stream()
			.filter(grave -> available(keeper.level(), grave)).min(byDistance(keeper)).orElse(null);
	}

	private static @Nullable Grave ownThread(ServerPlayer keeper, double reachSquared) {
		return GravesApi.getLastGraveOf(keeper).filter(grave -> grave.isOwner(keeper) && available(keeper.level(), grave))
			.filter(grave -> !FINISHED_THREADS.containsKey(grave.getId()))
			.filter(grave -> keeper.level().getGameTime() - grave.getGameCreationTime() < THREAD_TICKS)
			.filter(grave -> ObeliskCorruption.distanceSquared(grave, keeper.position()) <= reachSquared).orElse(null);
	}

	private static List<Grave> threads(ServerPlayer keeper, double reachSquared) {
		ServerLevel level = keeper.level();
		MinecraftServer server = level.getServer();
		return RECENT.values().stream().filter(grave -> available(level, grave))
			.filter(grave -> level.getGameTime() - grave.getGameCreationTime() < THREAD_TICKS)
			.filter(grave -> ObeliskCorruption.distanceSquared(grave, keeper.position()) <= reachSquared)
			.filter(grave -> {
				ServerPlayer fallen = server.getPlayerList().getPlayer(grave.getOwnerId());
				return fallen != null && Bulwark.friendly(keeper, fallen);
			}).sorted(byDistance(keeper)).limit(THREAD_LIMIT).toList();
	}

	private static Comparator<Grave> byDistance(ServerPlayer keeper) {
		return Comparator.comparingDouble(grave -> ObeliskCorruption.distanceSquared(grave, keeper.position()));
	}

	private static boolean suitable(Grave grave) {
		return grave.isEngine() && !grave.isRemoved() && !grave.isKillerPlayer() && !grave.isEmpty()
			&& grave.getState() != GraveState.MEMORIAL && grave.getPower() > 0;
	}

	private static boolean available(ServerLevel level, Grave grave) {
		return suitable(grave) && !LIT.containsKey(grave.getId()) && placed(level, grave);
	}

	private static boolean placed(ServerLevel level, Grave grave) {
		return grave.getLocation().world().equals(level.dimension().identifier())
			&& level.hasChunkAt(grave.getLocation().blockPos()) && grave.hasBlocks(level);
	}

	private static boolean exempt(ServerPlayer target, Grave grave) {
		Circle circle = LIT.get(grave.getId());
		return circle != null && active(target.level(), grave, circle) && target.distanceToSqr(center(grave)) <= RADIUS_SQR;
	}

	private static boolean active(ServerLevel level, Grave grave, Circle circle) {
		return circle.world().equals(level.dimension().identifier()) && circle.end() > level.getGameTime()
			&& suitable(grave) && placed(level, grave);
	}

	/** Vanilla target tests use this in addition to clearing any already acquired target. */
	public static boolean conceals(ServerLevel level, @Nullable LivingEntity observer, LivingEntity target) {
		if (LIT.isEmpty() || !(observer instanceof Mob mob) || !CanAffect.enemy(mob) || !(target instanceof ServerPlayer)
			|| observer.distanceToSqr(target) <= 4) return false;
		for (Circle circle : LIT.values()) {
			if (!circle.world().equals(level.dimension().identifier())) continue;
			Grave grave = GravesApi.getGraveById(circle.id()).orElse(null);
			if (grave != null && active(level, grave, circle) && observer.distanceToSqr(center(grave)) <= RADIUS_SQR) return true;
		}
		return false;
	}

	private static void tick(MinecraftServer server) {
		long now = server.overworld().getGameTime();
		for (Circle circle : List.copyOf(LIT.values())) {
			Grave grave = GravesApi.getGraveById(circle.id()).orElse(null);
			ServerLevel level = grave == null ? null : server.getLevel(grave.getLocation().asGlobalPos().dimension());
			if (level == null || circle.end() <= level.getGameTime() || !suitable(grave)
				|| !circle.world().equals(level.dimension().identifier())) {
				LIT.remove(circle.id());
				continue;
			}
			if (!placed(level, grave)) continue;
			Vec3 center = center(grave);
			calm(level, center);
			if (server.getTickCount() % 10 == 0) paint(level, center);
		}
		if (server.getTickCount() % 10 != 0) return;
		RECENT.values().removeIf(grave -> !suitable(grave) || now - grave.getGameCreationTime() >= THREAD_TICKS);
		FINISHED_THREADS.values().removeIf(end -> now >= end);
		for (ServerPlayer keeper : server.getPlayerList().getPlayers()) {
			refreshCircleSign(keeper);
			LoadoutEntry entry = LoadoutService.sounding(keeper, POWER);
			if (!keeper.isAlive() || keeper.isSpectator() || entry == null) {
				SignService.remove(keeper, THREAD);
				continue;
			}
			double reachSquared = threadReachSquared(entry.power());
			List<Grave> threads = threads(keeper, reachSquared);
			Grave own = ownThread(keeper, reachSquared);
			int count = threads.size();
			for (Grave grave : threads) thread(keeper, center(grave));
			if (own != null && count < THREAD_LIMIT) {
				thread(keeper, center(own));
				count++;
			}
			if (count == 0) SignService.remove(keeper, THREAD);
			else SignService.set(keeper, THREAD, 0, 0, count);
		}
	}

	private static void forget(Grave grave) {
		LIT.remove(grave.getId());
		RECENT.remove(grave.getId());
		FINISHED_THREADS.remove(grave.getId());
	}

	private static void refreshCircleSign(ServerPlayer player) {
		ServerLevel level = player.level();
		UUID id = player.getUUID();
		int lit = 0;
		int remaining = 0;
		for (Circle circle : LIT.values()) {
			boolean keeper = circle.keeper().equals(id);
			if (!keeper && !circle.fallen().equals(id)) continue;
			Grave grave = GravesApi.getGraveById(circle.id()).orElse(null);
			if (grave == null || !active(level, grave, circle)) continue;
			if (keeper) lit++;
			remaining = Math.max(remaining, (int) (circle.end() - level.getGameTime()));
		}
		if (remaining == 0 || !player.isAlive() || player.isSpectator()) SignService.remove(player, POWER);
		else SignService.set(player, POWER, DURATION, remaining, lit == 0 ? Sign.NO_NUMBER : lit);
	}

	private static Vec3 center(Grave grave) {
		return Vec3.atCenterOf(grave.getLocation().blockPos());
	}

	private static void calm(ServerLevel level, Vec3 center) {
		for (Mob mob : level.getEntitiesOfClass(Mob.class, AABB.ofSize(center, 2 * RADIUS, 2 * RADIUS, 2 * RADIUS),
			entity -> CanAffect.enemy(entity) && entity.distanceToSqr(center) <= RADIUS_SQR)) {
			if (mob.getTarget() instanceof ServerPlayer target && target.distanceToSqr(mob) > 4) {
				mob.setTarget(null);
				mob.getNavigation().stop();
			}
			if (mob.getBrain().checkMemory(MemoryModuleType.ATTACK_TARGET, MemoryStatus.VALUE_PRESENT)
				&& mob.getBrain().getMemory(MemoryModuleType.ATTACK_TARGET)
					.filter(target -> target instanceof ServerPlayer && target.distanceToSqr(mob) > 4).isPresent()) {
				mob.getBrain().eraseMemory(MemoryModuleType.ATTACK_TARGET);
			}
		}
	}

	private static void paint(ServerLevel level, Vec3 at) {
		for (int i = 0; i < 24; i++) {
			double angle = i * Math.PI / 12;
			level.sendParticles(MOON, at.x + RADIUS * Math.cos(angle), at.y, at.z + RADIUS * Math.sin(angle), 1, 0, .1, 0, 0);
		}
		level.sendParticles(Mote.Shape.CINDER.of(0xffcf89, 1.2F), at.x, at.y + 2, at.z, 4, .1, .1, .1, 0);
	}

	private static void thread(ServerPlayer keeper, Vec3 at) {
		for (int i = 1; i <= 12; i++) {
			keeper.level().sendParticles(keeper, MOON, true, false, at.x, at.y + i, at.z, 1, 0, 0, 0, 0);
		}
	}
}
