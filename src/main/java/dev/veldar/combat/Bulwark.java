package dev.veldar.combat;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.ToIntFunction;

import org.jspecify.annotations.Nullable;

import net.minecraft.core.particles.DustParticleOptions;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.resources.Identifier;
import net.minecraft.util.Mth;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.phys.Vec3;

import net.fabricmc.fabric.api.entity.event.v1.ServerEntityLevelChangeEvents;
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.entity.event.v1.ServerPlayerEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.networking.v1.PlayerLookup;

import dev.veldar.Veldar;
import dev.veldar.power.EffectResult;
import dev.veldar.power.LoadoutService;
import dev.veldar.power.PowerContext;
import dev.veldar.power.PowerDef;
import dev.veldar.power.PowerEffects;
import dev.veldar.rescue.DeathSaves;
import dev.veldar.rescue.DebtDamage;
import dev.veldar.scheduler.VeldarScheduler;
import dev.veldar.sign.SignIds;
import dev.veldar.sign.SignService;

public final class Bulwark {
	public static final Identifier POWER = Veldar.id("bulwark");
	private static final int RECENT_ATTACK_TICKS = 600;
	private static final int CHAIN_PERIOD = 4;
	private static final double CHAIN_SPACING = 0.62;
	private static final DustParticleOptions DARK_LINK = new DustParticleOptions(HeavyHit.DUST_COLOR, 0.95F);
	private static final DustParticleOptions LIGHT_LINK = new DustParticleOptions(0xD57C58, 0.85F);
	private static final Map<ServerPlayer, Window> OUTGOING = new HashMap<>();
	private static final Map<ServerPlayer, LinkedHashSet<Window>> INCOMING = new HashMap<>();
	private static final Map<HitPair, Integer> RECENT_ATTACKS = new HashMap<>();
	private static @Nullable ExplosionHit explosion;
	private static ToIntFunction<MinecraftServer> clock = MinecraftServer::getTickCount;

	private record HitPair(UUID attacker, UUID victim) {
	}

	private record Rules(int ticks, int maxAllies, double radius, double breakRadius, float share,
			float selfShare, float budget, float minHealth) {
		private Rules(PowerDef power) {
			this(Math.max(1, Math.round(power.param("window_ticks", 160))),
				Math.max(1, Math.round(power.param("max_allies", 4))),
				Math.max(0, power.param("radius", 8)),
				Math.max(0, power.param("break_radius", 10)),
				Math.clamp(power.param("raw_share", 0.5F), 0, 1),
				Math.clamp(power.param("self_share", 0.6F), 0, 1),
				Math.max(0, power.param("health_budget", 12)),
				Math.max(0, power.param("min_health", 6)));
		}
	}

	private static final class Window {
		final ServerPlayer owner;
		final ServerLevel level;
		final Rules rules;
		final int start;
		final Set<ServerPlayer> allies = new LinkedHashSet<>();
		float remaining;
		boolean handingOff;

		Window(ServerPlayer owner, Rules rules) {
			this.owner = owner;
			this.level = owner.level();
			this.rules = rules;
			this.start = now(level.getServer());
			this.remaining = rules.budget();
		}
	}

	private Bulwark() {
	}

	public static void init() {
		PowerEffects.register(POWER, Bulwark::press);
		DamageHooks.register(DamageHooks.Stage.AFTER_ARMOR, DamageHooks.ORDER_BULWARK, "bulwark", Bulwark::absorb);
		ServerLivingEntityEvents.AFTER_DAMAGE.register((entity, source, baseDamage, damageTaken, blocked) -> {
			if (entity instanceof ServerPlayer player) {
				Window window = OUTGOING.get(player);
				if (window != null && player.getHealth() < window.rules.minHealth()) end(window);
			}
		});
		ServerLivingEntityEvents.AFTER_DEATH.register((entity, source) -> {
			if (entity instanceof ServerPlayer player) clearPlayer(player);
		});
		ServerPlayerEvents.LEAVE.register(Bulwark::clearPlayer);
		ServerEntityLevelChangeEvents.AFTER_PLAYER_CHANGE_LEVEL.register((player, origin, destination) -> clearPlayer(player));
		ServerLifecycleEvents.SERVER_STARTING.register(server -> forget());
		ServerLifecycleEvents.SERVER_STOPPED.register(server -> forget());
		VeldarScheduler.every(1, "bulwark", Bulwark::pass);
	}

	private static EffectResult press(PowerContext ctx) {
		ServerPlayer owner = ctx.player();
		Rules rules = new Rules(ctx.power());
		if (!live(owner, owner.level()) || owner.getHealth() < rules.minHealth() || rules.budget() <= 0) return EffectResult.refused();
		List<ServerPlayer> allies = PlayerLookup.around(owner.level(), owner.position(), rules.radius()).stream()
			.filter(ally -> eligible(owner, ally))
			.sorted(Comparator.<ServerPlayer>comparingDouble(owner::distanceToSqr).thenComparing(ServerPlayer::getUUID))
			.limit(rules.maxAllies())
			.toList();

		Window window = new Window(owner, rules);
		Window previous = OUTGOING.get(owner);
		if (previous != null) end(previous);
		OUTGOING.put(owner, window);
		SignService.set(owner, SignIds.BULWARK, rules.ticks(), rules.ticks(), Mth.ceil(window.remaining));
		for (ServerPlayer ally : allies) {
			window.allies.add(ally);
			INCOMING.computeIfAbsent(ally, id -> new LinkedHashSet<>()).add(window);
			chain(window, ally, 0);
		}
		window.level.playSound(null, owner.getX(), owner.getY(), owner.getZ(), SoundEvents.CHAIN_PLACE, SoundSource.PLAYERS, 0.8F, 0.75F);
		return EffectResult.success();
	}

	private static float absorb(LivingEntity victim, DamageSource source, float amount) {
		if (!(victim instanceof ServerPlayer owner) || amount <= 0 || !Float.isFinite(amount)
				|| !ordinarySource(source) || HitSources.byPlayerOrOwned(source)) return amount;
		Window window = OUTGOING.get(owner);
		if (window == null) return amount;
		if (!valid(window, now(window.level.getServer()))) {
			end(window);
			return amount;
		}
		float absorbed = Math.min(window.remaining, amount * window.rules.selfShare());
		if (absorbed <= 0) return amount;
		window.remaining -= absorbed;
		Vec3 at = chest(owner);
		window.level.playSound(null, at.x, at.y, at.z, SoundEvents.IRON_HIT, SoundSource.PLAYERS, 0.9F, 1.4F);
		window.level.sendParticles(LIGHT_LINK, at.x, at.y, at.z, 12, 0.38, 0.25, 0.38, 0);
		afterSpend(window);
		return amount - absorbed;
	}

	private static boolean ordinarySource(DamageSource source) {
		return !(source instanceof OathDamage) && !source.is(DebtDamage.OATH) && DeathSaves.saveable(source);
	}

	private static void afterSpend(Window window) {
		if (window.remaining <= 0) {
			Vec3 at = chest(window.owner);
			window.level.playSound(null, at.x, at.y, at.z, SoundEvents.IRON_BREAK, SoundSource.PLAYERS, 1.0F, 0.95F);
			window.level.sendParticles(ParticleTypes.POOF, at.x, at.y, at.z, 10, 0.35, 0.3, 0.35, 0.08);
			end(window);
		} else if (!valid(window, now(window.level.getServer()))) {
			end(window);
		} else {
			SignService.number(window.owner, SignIds.BULWARK, Mth.ceil(window.remaining));
		}
	}

	// Called by the same PvP router and with the same exclusions as the combat clock.
	static void notePlayerHit(ServerPlayer attacker, ServerPlayer victim) {
		RECENT_ATTACKS.put(new HitPair(attacker.getUUID(), victim.getUUID()), now(attacker.level().getServer()));
	}

	/** Members of different assigned teams, or players who recently struck each other, cannot share a benefit. */
	public static boolean allies(ServerPlayer owner, ServerPlayer other) {
		return live(other, owner.level()) && friendly(owner, other);
	}

	public static boolean friendly(ServerPlayer owner, ServerPlayer other) {
		int tick = now(owner.level().getServer());
		return other != owner && other.level() == owner.level() && !other.isRemoved() && !other.isCreative() && !other.isSpectator()
			&& (owner.getTeam() == null || other.getTeam() == null || owner.isAlliedTo(other))
			&& !recentAttack(owner, other, tick) && !recentAttack(other, owner, tick);
	}

	private static boolean eligible(ServerPlayer owner, ServerPlayer ally) {
		return ally != owner && live(ally, owner.level()) && !CombatClock.inCombat(ally)
			&& !recentAttack(owner, ally, now(owner.level().getServer()));
	}

	private static boolean recentAttack(ServerPlayer owner, ServerPlayer ally, int tick) {
		Integer last = RECENT_ATTACKS.get(new HitPair(ally.getUUID(), owner.getUUID()));
		return last != null && !elapsed(tick, last, RECENT_ATTACK_TICKS);
	}

	private static boolean live(ServerPlayer player, ServerLevel level) {
		return player.level() == level && player.isAlive() && !player.isRemoved() && !player.isCreative() && !player.isSpectator();
	}

	private static boolean elapsed(int now, int start, int duration) {
		long age = (long) now - start;
		return age < 0 || age >= duration;
	}

	private static int now(MinecraftServer server) {
		return clock.applyAsInt(server);
	}

	private static boolean valid(Window window, int tick) {
		return !elapsed(tick, window.start, window.rules.ticks()) && window.remaining > 0
			&& live(window.owner, window.level) && window.owner.getHealth() >= window.rules.minHealth()
			&& LoadoutService.sounding(window.owner, POWER) != null;
	}

	private static boolean linked(Window window, ServerPlayer ally) {
		double range = window.rules.breakRadius();
		return eligible(window.owner, ally) && ally.distanceToSqr(window.owner) <= range * range;
	}

	public static boolean protects(ServerPlayer owner, ServerPlayer ally) {
		Window window = OUTGOING.get(owner);
		return window != null && window.allies.contains(ally)
			&& valid(window, now(window.level.getServer())) && linked(window, ally);
	}

	public static boolean couldIntercept(ServerPlayer ally) {
		return INCOMING.containsKey(ally);
	}

	/** Called on a real passing blow after the ally's shield and i-frames, before armor and enchantments. */
	public static boolean intercept(ServerPlayer ally, DamageSource source, float raw) {
		if (raw <= 0 || !Float.isFinite(raw) || !ordinarySource(source)) return false;
		Set<Window> windows = INCOMING.get(ally);
		if (windows == null) return false;
		Mob attacker = HitSources.bulwarkAttacker(source);
		if (attacker == null) return false;

		int tick = now(ally.level().getServer());
		// In activation order. Refusal by the first owner leaves the next valid window a chance.
		for (Window window : new ArrayList<>(windows)) {
			if (!valid(window, tick)) {
				end(window);
			} else if (!linked(window, ally)) {
				detach(window, ally);
			} else if (handoff(window, ally, source, attacker, raw)) {
				return true;
			}
		}
		return false;
	}

	private static boolean handoff(Window window, ServerPlayer ally, DamageSource original, Mob attacker, float raw) {
		if (window.handingOff) return false;
		float share = raw * window.rules.share();
		if (share <= 0) return false;
		OathDamage oath = new OathDamage(window.level, original, attacker, amount -> {
			if (amount > window.remaining || OUTGOING.get(window.owner) != window
					|| !valid(window, now(window.level.getServer())) || !window.allies.contains(ally) || !linked(window, ally)) return false;
			window.remaining -= (float) amount;
			afterSpend(window);
			return true;
		});
		window.handingOff = true;
		boolean accepted;
		try {
			accepted = window.owner.hurtServer(window.level, oath, share);
		} finally {
			window.handingOff = false;
		}
		if (!accepted || !oath.accepted()) return false;
		if (explosion != null && explosion.target == ally && explosion.source == original) explosion.intercepted = true;
		Vec3 hit = ally.position().lerp(window.owner.position(), 0.5);
		window.level.playSound(null, hit.x, hit.y + 0.9, hit.z, SoundEvents.CHAIN_HIT, SoundSource.PLAYERS, 1.15F, 1.3F);
		sparks(window.level, ally);
		sparks(window.level, window.owner);
		if (window.remaining > 0 && !valid(window, now(window.level.getServer()))) end(window);
		return true;
	}

	// Scoped to the actual damage call in ServerExplosion, where vanilla applies knockback even to refused hits.
	public static final class ExplosionHit implements AutoCloseable {
		private final ServerPlayer target;
		private final DamageSource source;
		private final @Nullable ExplosionHit previous;
		private boolean intercepted;

		public ExplosionHit(ServerPlayer target, DamageSource source) {
			this.target = target;
			this.source = source;
			this.previous = explosion;
			explosion = this;
		}

		public boolean intercepted() {
			return intercepted;
		}

		@Override
		public void close() {
			explosion = previous;
		}
	}

	public static void pass(MinecraftServer server) {
		int tick = now(server);
		if (tick % 20 == 0) RECENT_ATTACKS.values().removeIf(last -> elapsed(tick, last, RECENT_ATTACK_TICKS));
		if (OUTGOING.isEmpty()) return;
		for (Window window : List.copyOf(OUTGOING.values())) {
			if (!valid(window, tick)) {
				end(window);
				continue;
			}
			int age = tick - window.start;
			boolean draw = age > 0 && age % CHAIN_PERIOD == 0;
			for (ServerPlayer ally : List.copyOf(window.allies)) {
				if (!linked(window, ally)) detach(window, ally);
				else if (draw) chain(window, ally, age);
			}
		}
	}

	private static void end(Window window) {
		if (OUTGOING.remove(window.owner, window)) SignService.remove(window.owner, SignIds.BULWARK);
		for (ServerPlayer ally : List.copyOf(window.allies)) detach(window, ally);
	}

	private static void detach(Window window, ServerPlayer ally) {
		if (!window.allies.remove(ally)) return;
		Set<Window> windows = INCOMING.get(ally);
		if (windows != null && windows.remove(window) && windows.isEmpty()) INCOMING.remove(ally);
		ServerPlayer at = ally.level() == window.level ? ally : window.owner;
		if (at.level() == window.level) {
			window.level.playSound(null, at.getX(), at.getY(), at.getZ(), SoundEvents.CHAIN_BREAK, SoundSource.PLAYERS, 0.8F, 1.55F);
		}
	}

	private static void clearPlayer(ServerPlayer player) {
		Window own = OUTGOING.get(player);
		if (own != null) end(own);
		Set<Window> linked = INCOMING.get(player);
		if (linked != null) {
			for (Window window : List.copyOf(linked)) detach(window, player);
		}
	}

	public static ToIntFunction<MinecraftServer> setClock(@Nullable ToIntFunction<MinecraftServer> replacement) {
		ToIntFunction<MinecraftServer> previous = clock;
		clock = replacement == null ? MinecraftServer::getTickCount : replacement;
		return previous;
	}

	private static void forget() {
		explosion = null;
		OUTGOING.clear();
		INCOMING.clear();
		RECENT_ATTACKS.clear();
	}

	private static void chain(Window window, ServerPlayer ally, int age) {
		Vec3 from = chest(window.owner);
		Vec3 to = chest(ally);
		int links = Math.clamp((int) Math.ceil(from.distanceTo(to) / CHAIN_SPACING), 2, 20);
		for (int index = 1; index < links; index++) {
			double t = (double) index / links;
			Vec3 point = from.lerp(to, t).add(0, -0.75 * t * (1 - t), 0);
			DustParticleOptions dust = (index + age / CHAIN_PERIOD) % 2 == 0 ? DARK_LINK : LIGHT_LINK;
			window.level.sendParticles(dust, point.x, point.y, point.z, 1, 0.02, 0.02, 0.02, 0);
		}
	}

	private static Vec3 chest(ServerPlayer player) {
		return new Vec3(player.getX(), player.getY(0.69), player.getZ());
	}

	private static void sparks(ServerLevel level, ServerPlayer player) {
		Vec3 at = chest(player);
		level.sendParticles(ParticleTypes.CRIT, at.x, at.y, at.z, 7, 0.2, 0.16, 0.2, 0.12);
	}
}
