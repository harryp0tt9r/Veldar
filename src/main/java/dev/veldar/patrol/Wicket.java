package dev.veldar.patrol;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.ToLongFunction;

import org.jspecify.annotations.Nullable;

import net.minecraft.core.particles.DustParticleOptions;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.memory.MemoryModuleType;
import net.minecraft.world.entity.monster.hoglin.Hoglin;
import net.minecraft.world.entity.monster.piglin.Piglin;
import net.minecraft.world.entity.projectile.ProjectileUtil;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.HitResult;

import net.fabricmc.fabric.api.entity.event.v1.ServerEntityCombatEvents;
import net.fabricmc.fabric.api.entity.event.v1.ServerEntityLevelChangeEvents;
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;

import dev.veldar.Veldar;
import dev.veldar.combat.CanAffect;
import dev.veldar.power.Ambience;
import dev.veldar.power.EffectResult;
import dev.veldar.power.Notice;
import dev.veldar.power.PowerContext;
import dev.veldar.power.PowerDef;
import dev.veldar.power.PowerEffects;
import dev.veldar.power.PowerKind;
import dev.veldar.power.Powers;
import dev.veldar.scheduler.VeldarScheduler;
import dev.veldar.sign.Sign;
import dev.veldar.sign.SignService;
import dev.veldar.text.Cues.Cue;

public final class Wicket {
	public static final Identifier POWER = Veldar.id("wicket");
	public static final Identifier WICKET_SIGN = POWER;
	public static final Identifier OTSVET_SIGN = Veldar.id("otsvet");

	private record State(ResourceKey<Level> level, long start, long end) {
	}

	private static final Map<UUID, State> WICKETS = new HashMap<>();
	private static final Map<UUID, State> OTSVETS = new HashMap<>();
	private static volatile ToLongFunction<MinecraftServer> clock = MinecraftServer::getTickCount;

	private Wicket() {
	}

	public static void init() {
		PowerEffects.register(POWER, Wicket::press);
		VeldarScheduler.every(1, "wicket", Wicket::pass);
		ServerLivingEntityEvents.AFTER_DAMAGE.register(Wicket::afterDamage);
		ServerEntityCombatEvents.AFTER_KILLED_OTHER_ENTITY.register(Wicket::afterKilled);
		ServerLivingEntityEvents.AFTER_DEATH.register((entity, source) -> {
			if (entity instanceof ServerPlayer player) endBoth(player.level().getServer(), player.getUUID());
		});
		net.fabricmc.fabric.api.entity.event.v1.ServerPlayerEvents.LEAVE.register(player -> endBoth(player.level().getServer(), player.getUUID()));
		ServerEntityLevelChangeEvents.AFTER_PLAYER_CHANGE_LEVEL.register((player, origin, destination) -> endBoth(player.level().getServer(), player.getUUID()));
		ServerLifecycleEvents.SERVER_STOPPED.register(server -> forgetAll());
		ServerLifecycleEvents.SERVER_STARTING.register(server -> forgetAll());
	}

	private static EffectResult press(PowerContext ctx) {
		start(ctx.player());
		return EffectResult.success(Notice.cue(Cue.ACK));
	}

	public static ServerPlayer start(ServerPlayer activator) {
		WicketRules rules = rules();
		ServerPlayer target = target(activator, rules.targetRange());
		MinecraftServer server = activator.level().getServer();
		long now = now(server);
		WICKETS.put(target.getUUID(), new State(target.level().dimension(), now, now + rules.selfTicks()));
		OTSVETS.put(activator.getUUID(), new State(activator.level().dimension(), now, now + rules.otsvetTicks()));
		SignService.set(target, WICKET_SIGN, rules.selfTicks(), rules.selfTicks(), Sign.NO_NUMBER);
		SignService.set(activator, OTSVET_SIGN, rules.otsvetTicks(), rules.otsvetTicks(), Sign.NO_NUMBER);
		loseTargets(target, rules.loseTargetRadius());
		tell(target);
		Ambience.WICKET_CREAK.playAt(target.level(), target.position());
		if (activator != target) Ambience.WICKET_CREAK.playAt(activator.level(), activator.position());
		return target;
	}

	public static ServerPlayer target(ServerPlayer activator, double range) {
		HitResult hit = ProjectileUtil.getHitResultOnViewVector(activator,
			entity -> entity instanceof ServerPlayer player && player != activator && player.isAlive() && !player.isSpectator(), range);
		if (hit instanceof EntityHitResult entity && entity.getEntity() instanceof ServerPlayer player) return player;
		return activator;
	}

	private static void loseTargets(ServerPlayer target, double radius) {
		double radiusSqr = radius * radius;
		for (Mob mob : target.level().getEntitiesOfClass(Mob.class, target.getBoundingBox().inflate(radius),
			mob -> CanAffect.enemy(mob) && mob.distanceToSqr(target) <= radiusSqr)) {
			boolean brainTarget = mob instanceof Piglin || mob instanceof Hoglin;
			boolean targeting = mob.getTarget() == target || brainTarget
				&& mob.getBrain().getMemory(MemoryModuleType.ATTACK_TARGET).filter(target::equals).isPresent();
			if (!targeting) continue;
			mob.setTarget(null);
			if (brainTarget) mob.getBrain().eraseMemory(MemoryModuleType.ATTACK_TARGET);
		}
	}

	public static double visibility(LivingEntity target, @Nullable Entity observer, double original) {
		if (!(target instanceof ServerPlayer player) || !CanAffect.enemy(observer)) return original;
		MinecraftServer server = player.level().getServer();
		long now = now(server);
		State wicket = WICKETS.get(player.getUUID());
		if (wicket != null && wicket.end() > now) return original;
		State otsvet = OTSVETS.get(player.getUUID());
		return otsvet != null && otsvet.end() > now ? original * rules().otsvetMult() : original;
	}

	public static double limitTargetVisibility(LivingEntity target, LivingEntity observer, double original, double targetingRange) {
		if (!(target instanceof ServerPlayer player) || !CanAffect.enemy(observer)) return original;
		State wicket = WICKETS.get(player.getUUID());
		if (wicket == null || wicket.end() <= now(player.level().getServer())) return original;
		double limit = rules().visibilityRange();
		// TargetingConditions skips visibility at range zero and floors the resulting distance at two blocks.
		return targetingRange > limit && Double.isFinite(targetingRange)
			? Math.min(original, limit / targetingRange) : original;
	}

	public static void pass(MinecraftServer server) {
		long now = now(server);
		pass(server, WICKETS, WICKET_SIGN, now, true);
		pass(server, OTSVETS, OTSVET_SIGN, now, false);
	}

	private static void pass(MinecraftServer server, Map<UUID, State> states, Identifier sign, long now, boolean particles) {
		for (Map.Entry<UUID, State> entry : List.copyOf(states.entrySet())) {
			UUID id = entry.getKey();
			State state = entry.getValue();
			ServerPlayer player = server.getPlayerList().getPlayer(id);
			ServerLevel level = server.getLevel(state.level());
			if (player == null || level == null || player.level() != level || !player.isAlive() || now >= state.end()) {
				end(states, server, id, sign);
				continue;
			}
			if (particles && now > state.start() && (now - state.start()) % rules().particlePeriod() == 0) tell(player);
		}
	}

	private static void tell(ServerPlayer target) {
		ServerLevel level = target.level();
		level.sendParticles(new DustParticleOptions(Patrol.MOON, 0.9F), target.getX(), target.getY() + 0.15, target.getZ(),
			12, 0.45, 0.1, 0.45, 0.0);
		level.sendParticles(ParticleTypes.SOUL_FIRE_FLAME, target.getX(), target.getY() + 0.8, target.getZ(),
			2, 0.3, 0.4, 0.3, 0.0);
	}

	private static void afterDamage(LivingEntity victim, DamageSource source, float baseDamage, float damage, boolean blocked) {
		if (baseDamage <= 0.0F || !(victim.level() instanceof ServerLevel level)) return;
		Entity attacker = source.getEntity();
		if (victim instanceof Mob && attacker instanceof ServerPlayer player) endWicket(level.getServer(), player.getUUID());
		if (victim instanceof ServerPlayer player && attacker instanceof Mob) endWicket(level.getServer(), player.getUUID());
	}

	private static void afterKilled(ServerLevel level, Entity killer, LivingEntity killed, DamageSource source) {
		if (killed instanceof Mob && killer instanceof ServerPlayer player) endWicket(level.getServer(), player.getUUID());
		if (killed instanceof ServerPlayer player && killer instanceof Mob) endWicket(level.getServer(), player.getUUID());
	}

	private static void endWicket(MinecraftServer server, UUID player) {
		end(WICKETS, server, player, WICKET_SIGN);
	}

	private static void endBoth(MinecraftServer server, UUID player) {
		endWicket(server, player);
		end(OTSVETS, server, player, OTSVET_SIGN);
	}

	private static void end(Map<UUID, State> states, MinecraftServer server, UUID id, Identifier sign) {
		if (states.remove(id) == null) return;
		ServerPlayer player = server.getPlayerList().getPlayer(id);
		if (player != null) SignService.remove(player, sign);
	}

	private static WicketRules rules() {
		return WicketRules.of(Powers.def(POWER).orElseGet(() -> new PowerDef(POWER, PowerKind.ACTIVE, Map.of())));
	}

	private static long now(MinecraftServer server) {
		return clock.applyAsLong(server);
	}

	public static ToLongFunction<MinecraftServer> setClock(@Nullable ToLongFunction<MinecraftServer> replacement) {
		ToLongFunction<MinecraftServer> before = clock;
		clock = replacement != null ? replacement : MinecraftServer::getTickCount;
		return before;
	}

	public static boolean wicketActive(UUID player) {
		return WICKETS.containsKey(player);
	}

	public static boolean otsvetActive(UUID player) {
		return OTSVETS.containsKey(player);
	}

	public static long wicketEnd(UUID player) {
		State state = WICKETS.get(player);
		return state == null ? 0L : state.end();
	}

	public static long otsvetEnd(UUID player) {
		State state = OTSVETS.get(player);
		return state == null ? 0L : state.end();
	}

	public static int states() {
		return WICKETS.size() + OTSVETS.size();
	}

	public static void forgetAll() {
		WICKETS.clear();
		OTSVETS.clear();
	}
}
