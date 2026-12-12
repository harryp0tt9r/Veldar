package dev.veldar.chase;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.damagesource.DamageType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.entity.projectile.arrow.AbstractArrow;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;

import net.fabricmc.fabric.api.attachment.v1.AttachmentRegistry;
import net.fabricmc.fabric.api.attachment.v1.AttachmentType;
import net.fabricmc.fabric.api.entity.event.v1.ServerEntityLevelChangeEvents;
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.entity.event.v1.ServerPlayerEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerEntityEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;

import dev.veldar.Veldar;
import dev.veldar.artifact.Artifacts;
import dev.veldar.combat.CanAffect;
import dev.veldar.data.VeldarAttachments;
import dev.veldar.path.PathCrawler;
import dev.veldar.power.EffectResult;
import dev.veldar.power.LoadoutService;
import dev.veldar.power.PowerDef;
import dev.veldar.power.PowerEffects;
import dev.veldar.power.PowerSlot;
import dev.veldar.power.Powers;
import dev.veldar.scheduler.VeldarScheduler;

import org.jspecify.annotations.Nullable;

/** Подколодная: one charged arrow, one ground crawler, a timed bite and an independent poison. */
public final class Adder {
	public static final Identifier POWER = Veldar.id("adder");
	public static final Identifier SECOND_SNAKE = Veldar.id("adder_second_snake");
	public static final Identifier HOLD = Veldar.id("snake_hold");
	private static final AttachmentType<ChargedShot> ARROW = AttachmentRegistry.create(Veldar.id("arrow_tag"));
	private record ChargedShot(UUID session, boolean secondSnake) {
	}

	private static final ResourceKey<DamageType> VENOM = ResourceKey.create(Registries.DAMAGE_TYPE, POWER);
	private static final Map<MinecraftServer, State> STATES = new IdentityHashMap<>();

	record Rules(double search, float bite, double speed, int crawlTicks, int stuckTicks, int holdTicks, double hold,
			float poisonDamage, int poisonPeriod, int poisonHits) {
		static Rules read(PowerDef def) {
			return new Rules(Math.clamp(def.param("search", 18F), 0F, 64F), Math.max(0F, def.param("bite", 18F)),
				Math.clamp(def.param("crawl_speed", 0.3F), 0.01F, 1F),
				Math.clamp(Math.round(def.param("crawl_ticks", 60F)), 1, 200),
				Math.clamp(Math.round(def.param("stuck_ticks", 5F)), 1, 200),
				Math.clamp(Math.round(def.param("hold_ticks", 60F)), 0, 1200),
				Math.clamp(def.param("hold_slow", 0.5F), 0F, 1F), Math.max(0F, def.param("poison_damage", 1F)),
				Math.clamp(Math.round(def.param("poison_period", 20F)), 1, 1200),
				Math.clamp(Math.round(def.param("poison_hits", 6F)), 0, 60));
		}
	}

	private static final class State {
		final Set<ServerPlayer> charged = new HashSet<>();
		final List<AdderCrawler> crawlers = new ArrayList<>();
		final List<AdderCrawler> newCrawlers = new ArrayList<>();
		final Map<Mob, Wound> wounds = new HashMap<>();
	}

	private static final class Wound {
		final ServerPlayer owner;
		final ServerLevel level;
		final UUID session;
		final int holdUntil;
		final int period;
		final float damage;
		int nextHit;
		int hitsLeft;

		Wound(ServerPlayer owner, ServerLevel level, UUID session, int now, Rules rules) {
			this.owner = owner;
			this.level = level;
			this.session = session;
			this.holdUntil = now + rules.holdTicks();
			this.period = rules.poisonPeriod();
			this.damage = rules.poisonDamage();
			this.nextHit = now + period;
			this.hitsLeft = rules.poisonHits();
		}
	}

	private Adder() {
	}

	public static void init() {
		PowerEffects.register(POWER, ctx -> {
			ServerPlayer player = ctx.player();
			MinecraftServer server = player.level().getServer();
			int ticks = Math.clamp(Math.round(ctx.power().param("charge_ticks", 200F)), 1, 1200);
			VeldarAttachments.runtime(player).adderChargeEnd(server.getTickCount() + ticks);
			state(server).charged.add(player);
			AdderEffects.clearFeedback(player);
			AdderEffects.held(player, ticks);
			return EffectResult.success();
		});
		VeldarScheduler.every(1, "adder", Adder::tick);
		ServerLivingEntityEvents.AFTER_DEATH.register((entity, source) -> {
			if (entity instanceof ServerPlayer player) invalidateSession(player);
			if (entity instanceof Mob mob && mob.level() instanceof ServerLevel level) clearWound(mob, STATES.get(level.getServer()));
		});
		ServerPlayerEvents.LEAVE.register(Adder::invalidateSession);
		ServerPlayerEvents.AFTER_RESPAWN.register((oldPlayer, player, alive) -> {
			invalidateSession(oldPlayer);
			invalidateSession(player);
		});
		ServerEntityLevelChangeEvents.AFTER_PLAYER_CHANGE_LEVEL.register((player, origin, destination) -> invalidateSession(player));
		ServerEntityEvents.ENTITY_UNLOAD.register((entity, level) -> {
			if (entity instanceof Mob mob) clearWound(mob, STATES.get(level.getServer()));
		});
		ServerLifecycleEvents.SERVER_STOPPING.register(server -> {
			State state = STATES.remove(server);
			if (state != null) {
				state.charged.forEach(Adder::removeCharge);
				state.wounds.keySet().forEach(Adder::removeHold);
			}
		});
	}

	private static State state(MinecraftServer server) {
		return STATES.computeIfAbsent(server, unused -> new State());
	}

	public static int heldTicks(ServerPlayer player) {
		return Math.max(0, VeldarAttachments.runtime(player).adderChargeEnd() - player.level().getServer().getTickCount());
	}

	private static void clearCharge(ServerPlayer player) {
		State state = STATES.get(player.level().getServer());
		if (state != null && state.charged.remove(player)) removeCharge(player);
	}

	// Invalidates work already fired even when the shooter returns to this level before the next tick.
	private static void invalidateSession(ServerPlayer player) {
		clearCharge(player);
		AdderEffects.clearSearch(player);
		AdderEffects.clearFeedback(player);
		VeldarAttachments.runtime(player).invalidateAdderSession();
	}

	private static void removeCharge(ServerPlayer player) {
		VeldarAttachments.runtime(player).adderChargeEnd(0);
		AdderEffects.held(player, 0);
	}

	/** Shares the bow's projectile creation hook with Гон. */
	public static void tag(LivingEntity shooter, ItemStack weapon, Projectile projectile) {
		if (!(projectile instanceof AbstractArrow arrow) || !(shooter instanceof ServerPlayer player) || heldTicks(player) == 0) return;
		var entry = LoadoutService.sounding(player, POWER);
		var data = Artifacts.data(weapon);
		if (entry == null || entry.slot() != PowerSlot.MAINHAND || data == null || !entry.instance().equals(data.instance())) return;
		clearCharge(player);
		arrow.setAttached(ARROW, new ChargedShot(VeldarAttachments.runtime(player).getOrCreateAdderSession(),
			entry.power().param("adder_second_snake", 0F) > 0.5F));
	}

	/** The first block or entity hit consumes the attachment before any search work is enqueued. */
	public static void impact(AbstractArrow arrow, Vec3 point) {
		impact(arrow, point, null);
	}

	public static void impact(AbstractArrow arrow, Vec3 point, @Nullable Mob direct) {
		ChargedShot shot = arrow.getAttached(ARROW);
		if (shot == null || !(arrow.level() instanceof ServerLevel level)) return;
		arrow.removeAttached(ARROW);
		if (!(arrow.getOwner() instanceof ServerPlayer owner) || !ownerPresent(owner, level, shot.session())) return;
		// The crawler resolves the entity at its first scheduler tick, after vanilla has dealt the arrow damage.
		Powers.def(POWER).ifPresent(def -> {
			var reserved = new HashSet<UUID>();
			State state = state(level.getServer());
			state.crawlers.add(new AdderCrawler(owner, shot.session(), point, Rules.read(def), direct, reserved, shot.secondSnake(), false));
		});
	}

	static void secondCrawler(AdderCrawler crawler, ServerLevel level) {
		state(level.getServer()).newCrawlers.add(crawler);
	}

	static void refreshSearchSign(ServerPlayer owner, AdderCrawler completedSearch) {
		MinecraftServer server = owner.level().getServer();
		int now = server.getTickCount();
		int remaining = 0;
		for (AdderCrawler crawler : state(server).crawlers) {
			if (crawler != completedSearch) remaining = Math.max(remaining, crawler.searchRemaining(owner, now));
		}
		if (remaining > 0) AdderEffects.searching(owner, remaining);
		else AdderEffects.clearSearch(owner);
	}

	public static int activeCrawlers(MinecraftServer server) {
		State state = STATES.get(server);
		return state == null ? 0 : state.crawlers.size();
	}

	private static void tick(MinecraftServer server) {
		State state = STATES.get(server);
		if (state == null) return;
		state.charged.removeIf(player -> {
			if (heldTicks(player) > 0) return false;
			removeCharge(player);
			AdderEffects.ended(player, false);
			return true;
		});
		state.crawlers.removeIf(crawler -> !crawler.tick());
		state.crawlers.addAll(state.newCrawlers);
		state.newCrawlers.clear();
		for (Mob mob : List.copyOf(state.wounds.keySet())) {
			Wound wound = state.wounds.get(mob);
			if (wound != null) tickWound(mob, state, wound, server.getTickCount());
		}
	}

	static boolean ownerPresent(ServerPlayer player, ServerLevel level, UUID session) {
		return player.isAlive() && !player.isRemoved() && !player.hasDisconnected() && player.level() == level
			&& session.equals(VeldarAttachments.runtime(player).adderSession());
	}

	static boolean targetPresent(ServerLevel level, Mob mob) {
		BlockPos feet = mob.blockPosition();
		return mob.isAlive() && mob.level() == level && CanAffect.enemy(mob)
			&& PathCrawler.loadedBlock(level, feet) != null;
	}

	static boolean bite(ServerPlayer owner, ServerLevel level, UUID session, Mob mob, Rules rules) {
		if (!mob.hurtServer(level, venom(level, owner), rules.bite())) return false;
		AdderEffects.bite(level, mob);
		if (!mob.isAlive() || !ownerPresent(owner, level, session)) return true;
		Chase.lay(owner, mob);
		int now = level.getServer().getTickCount();
		state(level.getServer()).wounds.put(mob, new Wound(owner, level, session, now, rules));
		var speed = mob.getAttribute(Attributes.MOVEMENT_SPEED);
		if (rules.holdTicks() == 0 || rules.hold() == 0.0) {
			removeHold(mob);
		} else if (speed != null) {
			speed.addOrUpdateTransientModifier(new AttributeModifier(HOLD, -rules.hold(), AttributeModifier.Operation.ADD_MULTIPLIED_TOTAL));
		}
		return true;
	}

	private static void tickWound(Mob mob, State state, Wound wound, int now) {
		if (!targetPresent(wound.level, mob) || !ownerPresent(wound.owner, wound.level, wound.session)) {
			clearWound(mob, state);
			return;
		}
		if (now == wound.holdUntil) removeHold(mob);
		if (wound.hitsLeft > 0 && now >= wound.nextHit) {
			wound.hitsLeft--;
			wound.nextHit += wound.period;
			if (wound.damage > 0F) mob.hurtServer(wound.level, venom(wound.level, wound.owner), wound.damage);
		}
		if (wound.hitsLeft == 0 && now >= wound.holdUntil) clearWound(mob, state);
	}

	private static DamageSource venom(ServerLevel level, ServerPlayer owner) {
		return new DamageSource(level.registryAccess().lookupOrThrow(Registries.DAMAGE_TYPE).getOrThrow(VENOM), null, owner);
	}

	private static void clearWound(Mob mob, @Nullable State state) {
		if (state != null && state.wounds.remove(mob) != null) removeHold(mob);
	}

	private static void removeHold(Mob mob) {
		var speed = mob.getAttribute(Attributes.MOVEMENT_SPEED);
		if (speed != null) speed.removeModifier(HOLD);
	}
}
