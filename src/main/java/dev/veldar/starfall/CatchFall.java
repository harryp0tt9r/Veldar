package dev.veldar.starfall;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.ToLongFunction;

import org.jspecify.annotations.Nullable;

import net.minecraft.core.registries.Registries;
import net.minecraft.network.protocol.common.ClientboundPingPacket;
import net.minecraft.network.protocol.game.ClientboundBundlePacket;
import net.minecraft.network.protocol.game.ClientboundSetEntityMotionPacket;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.damagesource.DamageType;
import net.minecraft.world.damagesource.DamageTypes;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.entity.event.v1.ServerPlayerEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;

import dev.veldar.fx.Mote;
import dev.veldar.Veldar;
import dev.veldar.combat.CanAffect;
import dev.veldar.mana.DripService;
import dev.veldar.memory.MemoryHooks;
import dev.veldar.mana.ManaService;
import dev.veldar.petrel.BeatenPath;
import dev.veldar.power.Ambience;
import dev.veldar.power.LoadoutEntry;
import dev.veldar.power.LoadoutService;
import dev.veldar.power.PowerDef;
import dev.veldar.power.PowerKind;
import dev.veldar.power.Powers;
import dev.veldar.scheduler.VeldarScheduler;
import dev.veldar.sign.SignIds;
import dev.veldar.sign.SignService;
import dev.veldar.trail.Mark;
import dev.veldar.trail.TrailMemory;

/**
 * Подхват, stage 1 of the Звездопад boots (docs/powers/starfall.md, docs/dev/powers/starfall.md), a passive of class П:
 * <ul>
 * <li><b>A painless fall.</b> A wearer (the boots sound: worn, granted, stage 1 or more) takes no damage of the types
 * minecraft:fall and minecraft:stalagmite, always: with an empty flask, under the line, in combat, in any game mode.
 * Ender pearl damage (a member of the vanilla tag is_fall: the type key is matched, not the tag), flying into a wall and
 * everything else stay vanilla.</li>
 * <li><b>Landing.</b> The fall height is measured here every tick (Fall: the highest y since the last ground contact),
 * because vanilla's fallDistance is not enough: the tossed mark zeroes it, and some landings deal no damage (a jump boost, a
 * hay bale, a bed, slime). A landing is the look at which vanilla's own count of the fall went down with the player on the
 * ground (the client reported the ground and Entity.checkFallDamage reset the count), or, when a lag spike bunched the
 * packets and the way down was never seen, a drop of 2.5 blocks or more between two looks on the ground. The server's own
 * step of a player can say «on the ground» a tick before that, with the feet still over it (the count not yet reset), so such
 * a look is measured on like one in the air. A tossed player's count is zeroed by the pass every tick, so its drop proves
 * nothing for him (a tick with no move packet, or with two, looks like a reset): his landing is the first look on the ground
 * after the air. A teleport of the server (a command, an ender pearl, a warp) is no fall: ServerGamePacketListenerImplMixin
 * tells teleported, and the fall measured starts again from the new place. A landing on the ground (not in water or lava,
 * not climbing, not gliding, not riding) of a wearer from 5 blocks asks for a drop (ManaService.drip, landing_small up to 10 blocks, landing_big from 10);
 * when it is paid there is a ring and a Падучая. Under the line (weak) there is only the painless landing, and nothing is
 * taken.</li>
 * <li><b>The ring</b> is centred on the landing point, radius 1.0 + 0.2 per block (at most 5); every enemy mob in it
 * (CanAffect.offensive: never a boss of #veldar:bosses, a villager, an animal, a pet, a golem or a player) is thrown back
 * 0.4 and takes 0.4 per block of the fall over 4, at most 6, as damage of the type veldar:star_ring that names the owner as
 * its cause, so a kill is his. Damage to a mob never touches the combat clock (CombatEvents reads player victims only).</li>
 * <li><b>The Падучая</b> is a mark of TrailMemory at the landing point, 2 minutes for a small landing, 4 for a big one,
 * at most 3 ordinary ones per owner (the oldest fades). The owner wears «Падучих: N», a sign of the row with N on it
 * and no ring, for as long as he has one; it follows the marks that fade (a pass every second).</li>
 * <li><b>The bounce.</b> Any player (the owner, a friend, an enemy player; not a mob) who falls onto a live Падучая from 3
 * blocks or more (his own measured height) is thrown up before he hits the ground: the server resets the fall, sets the
 * upward speed min(1.1, 0.5 + 0.03 per block) and sends it to the client (a ClientboundSetEntityMotionPacket straight to
 * him), and gives him the tossed mark: for the flight and 20 ticks more (at most 120) his fallDistance is zeroed every tick
 * and fall and stalagmite damage cancelled. At most one bounce per player per 20 ticks. A bounce is free for everyone and
 * makes no ring, no Падучая and no drop. The chain ends by itself: 20 blocks, then 7.02, 3.21, 2.34 (under 3 there is no
 * bounce and the landing is painless because the mark still lives).</li>
 * <li><b>Lag.</b> The bounce is found by a lookahead: a falling player whose feet will pass the surface of a Падучая (within
 * its padRadius across) in the next tick is bounced now (the client, which is a tick or more behind, is on the pad by the
 * time it hears, so the throw starts from the pad as the docs' numbers need). A client that landed on a live Падучая before
 * the lookahead could act takes no fall damage from that landing (ALLOW_DAMAGE asks the store) and is bounced from the
 * ground once, if the pause allows.</li>
 * </ul>
 * Скок (0.3.11) lands softly and places a small Падучая with place(owner, at, false), which asks for no drop: its star is
 * inside the 6 Ether of the jump. A fall the boots cancel counts toward the memory of the boots (FALLS_ABSORBED, MemoryHooks). The clock is the server tick counter (a seam for tests). Server thread only.
 */
public final class CatchFall {
	public static final Identifier POWER = Veldar.id("catch_fall");
	public static final String SMALL = "small";
	public static final String BIG = "big";
	public static final String TRIGGER_SMALL = "landing_small";
	public static final String TRIGGER_BIG = "landing_big";
	// The dust colour of the Звездопад (docs/MASTER_POWERS.md): gold
	public static final int GOLD = 0xFFE7A0;
	// The damage type of the ring (data/veldar/damage_type/star_ring.json)
	public static final ResourceKey<DamageType> RING = ResourceKey.create(Registries.DAMAGE_TYPE, Veldar.id("star_ring"));

	// The sign of the marks is looked at this often (ticks)
	public static final int SIGN_PERIOD = 20;

	// A fall is "falling" when the feet went down by more than this since the last look (blocks per tick)
	private static final double FALLING = 0.05;
	// A drop this deep between two looks, both on the ground, is a landing the server did not see the fall of (lag)
	private static final double LAG_DROP = 2.5;
	// How far above a Падучая a falling player is looked for (the fall of a tick is at most about 3.9 blocks)
	private static final double LOOKAHEAD = 6.0;
	// A Падучая counts as under the feet of a landed player when its surface is within these heights of the feet
	private static final double UNDER_FEET = 0.6;
	private static final double OVER_FEET = 1.0;
	// Vanilla's fallDistance only goes down when something reset it: this much is noise
	private static final double RESET_EPSILON = 1.0E-6;
	// A bounce keeps the horizontal speed the client reported, at most this many blocks per tick
	private static final double MAX_DRIFT = 0.8;
	// Give the client time to receive the impulse and report take-off, even under latency.
	private static final int LEAP_TAKEOFF_TIMEOUT = 120;
	// The ring is looked for from a block under the landing point to 2.5 above it
	private static final double RING_BELOW = 1.0;
	private static final double RING_ABOVE = 2.5;

	/** What is known of one player's fall: where it began, how high, and the bounce state. Server memory only. */
	private static final class Fall {
		final ResourceKey<Level> level;
		// The highest y since the last ground contact, and the y of the last look
		double peak;
		double lastY;
		// Vanilla's fallDistance as the last look left it (a tossed player's was zeroed)
		double lastRaw;
		// How many looks in a row the player was on the ground
		int groundedRun;
		// True from the first look off the ground to the landing
		boolean airborne;
		// The tick the tossed mark runs until, and the tick of the last bounce; long ago at first, far enough that a
		// difference with now cannot overflow
		long tossedUntil = Long.MIN_VALUE / 4;
		long lastBounce = Long.MIN_VALUE / 4;
		@Nullable PendingLeap pendingLeap;

		Fall(ResourceKey<Level> level, double y) {
			this.level = level;
			this.peak = y;
			this.lastY = y;
		}

		void rebase(double y) {
			peak = y;
			airborne = false;
		}

		boolean tossed(long now) {
			return tossedUntil > now;
		}
	}

	private static final class PendingLeap {
		final Vec3 origin;
		final long takeoffDeadline;
		final int token;
		double lastY;
		boolean acknowledged;
		boolean departed;

		PendingLeap(Vec3 origin, long takeoffDeadline, int token) {
			this.origin = origin;
			this.takeoffDeadline = takeoffDeadline;
			this.token = token;
			this.lastY = origin.y;
		}
	}

	private static final Map<UUID, Fall> FALLS = new HashMap<>();
	private static int nextLeapToken = -1;
	private static volatile ToLongFunction<MinecraftServer> clock = MinecraftServer::getTickCount;

	private CatchFall() {
	}

	public static void init() {
		ServerLivingEntityEvents.ALLOW_DAMAGE.register(CatchFall::allowDamage);
		ServerPlayerEvents.LEAVE.register(CatchFall::forget);
		ServerPlayerEvents.AFTER_RESPAWN.register((oldPlayer, newPlayer, alive) -> forget(oldPlayer));
		ServerLifecycleEvents.SERVER_STOPPED.register(server -> FALLS.clear());
		ServerLifecycleEvents.SERVER_STARTING.register(server -> FALLS.clear());
		TrailMemory.painter(POWER, CatchFall::paint);
		VeldarScheduler.every(1, "catch_fall", CatchFall::pass);
		VeldarScheduler.every(SIGN_PERIOD, "catch_fall_sign", server -> {
			for (ServerPlayer player : List.copyOf(server.getPlayerList().getPlayers())) syncSign(player);
		});
	}

	// Replaces the clock (the server tick counter by default), for tests; returns the one that was there
	public static ToLongFunction<MinecraftServer> setClock(@Nullable ToLongFunction<MinecraftServer> replacement) {
		ToLongFunction<MinecraftServer> before = clock;
		clock = replacement != null ? replacement : MinecraftServer::getTickCount;
		return before;
	}

	private static long now(MinecraftServer server) {
		return clock.applyAsLong(server);
	}

	/** Clears the player's measured fall and any remaining leap impulse. */
	public static void forget(ServerPlayer player) {
		Fall fall = FALLS.remove(player.getUUID());
		if (fall != null) clearLeap(player, fall);
	}

	// Tests only: forgets every fall
	public static void forgetAll() {
		FALLS.clear();
	}

	// Tests only: whether a fall of this id is known (it is made at the first look at a player)
	public static boolean known(UUID id) {
		return FALLS.containsKey(id);
	}

	// Tests only: knows a fall of an id that is no player on the list (the leave hook cannot take it away)
	public static void remember(UUID id, ResourceKey<Level> level, double y) {
		FALLS.put(id, new Fall(level, y));
	}

	// Tests only: gives the player the tossed mark for this many ticks from now, as a bounce does
	public static void toss(ServerPlayer player, long ticks) {
		Fall fall = FALLS.computeIfAbsent(player.getUUID(), id -> new Fall(player.level().dimension(), player.getY()));
		fall.tossedUntil = now(player.level().getServer()) + ticks;
	}

	/**
	 * The server moved the player on its own (a command, an ender pearl, a warp: ServerGamePacketListenerImplMixin calls
	 * this after every teleport inside a world): he did not fall there, so the fall measured begins again at the new place,
	 * with vanilla's count as it stands. The tossed mark and the bounce pause stay. A change of world builds a new fall at
	 * the first look instead.
	 */
	public static void teleported(ServerPlayer player) {
		Fall fall = FALLS.get(player.getUUID());
		if (fall == null) return;
		clearLeap(player, fall);
		fall.rebase(player.getY());
		fall.lastY = player.getY();
		fall.lastRaw = player.fallDistance;
	}

	/** Starts a fresh flight paid for by the active power. An earlier impulse cannot leave a second star. */
	static void launchLeap(ServerPlayer player, Vec3 velocity) {
		Vec3 origin = player.position();
		Fall fall = FALLS.get(player.getUUID());
		if (fall == null || !fall.level.equals(player.level().dimension())) {
			fall = new Fall(player.level().dimension(), origin.y);
			FALLS.put(player.getUUID(), fall);
		}
		fall.rebase(origin.y);
		fall.lastY = origin.y;
		fall.lastRaw = 0.0;
		fall.groundedRun = 0;
		fall.tossedUntil = Long.MIN_VALUE / 4;
		int token = nextLeapToken;
		nextLeapToken = token == Integer.MIN_VALUE ? -1 : token - 1;
		fall.pendingLeap = new PendingLeap(origin, now(player.level().getServer()) + LEAP_TAKEOFF_TIMEOUT, token);
		BeatenPath.breakSteps(player);
		player.resetFallDistance();
		player.setIgnoreFallDamageFromCurrentImpulse(true, origin);
		// In one client tick the motion is applied and the pong is sent before the client reports its next movement.
		player.connection.send(new ClientboundBundlePacket(List.of(impulse(player, velocity), new ClientboundPingPacket(token))));
	}

	/** The launch and powered flight cannot be sampled as a footstep, even before the client acknowledges takeoff. */
	public static boolean leapPending(ServerPlayer player) {
		Fall fall = FALLS.get(player.getUUID());
		return fall != null && fall.pendingLeap != null && fall.level.equals(player.level().dimension());
	}

	/** A pong for this flight comes after any movement the client sent before it received the launch. */
	public static void leapAcknowledged(ServerPlayer player, int token) {
		Fall fall = FALLS.get(player.getUUID());
		if (fall == null || !fall.level.equals(player.level().dimension())) return;
		PendingLeap leap = fall.pendingLeap;
		if (leap == null || leap.token != token || leap.acknowledged || now(player.level().getServer()) >= leap.takeoffDeadline) return;
		leap.acknowledged = true;
		leap.lastY = player.getY();
	}

	/**
	 * Called after the server accepts client movement. Returns true for powered flight and its landing, so neither counts
	 * as a step for Торная дорога or Вешки.
	 */
	public static boolean leapMoved(ServerPlayer player) {
		Fall fall = FALLS.get(player.getUUID());
		if (fall == null || fall.pendingLeap == null) return false;
		PendingLeap leap = fall.pendingLeap;
		long now = now(player.level().getServer());
		if (!player.isAlive() || player.isSpectator() || !fall.level.equals(player.level().dimension()) || adrift(player)
			|| (!leap.departed && now >= leap.takeoffDeadline)) {
			clearLeap(player, fall);
			return false;
		}
		if (!leap.acknowledged) return false;

		double y = player.getY();
		if (!leap.departed) {
			leap.departed = !player.onGround() && y > leap.lastY + RESET_EPSILON;
			leap.lastY = y;
			fall.peak = y;
		} else if (!player.onGround()) {
			fall.peak = Math.max(fall.peak, y);
		} else {
			clearLeap(player, fall);
			landing(player, fall, fall.peak - y, now, true);
			fall.rebase(y);
			fall.lastY = y;
			fall.lastRaw = player.fallDistance;
		}
		return leap.departed;
	}

	private static void clearLeap(ServerPlayer player, Fall fall) {
		PendingLeap leap = fall.pendingLeap;
		fall.pendingLeap = null;
		// The vanilla impulse context can have been replaced by an unrelated impulse during this flight.
		if (leap != null && player.currentImpulseImpactPos == leap.origin) player.resetCurrentImpulseContext();
	}

	/** Whether the player carries the «подброшен» mark now. */
	public static boolean tossed(ServerPlayer player) {
		Fall fall = FALLS.get(player.getUUID());
		return fall != null && fall.tossed(now(player.level().getServer()));
	}

	/** The ticks the tossed mark has left, 0 when the player has none. */
	public static long tossedLeft(ServerPlayer player) {
		Fall fall = FALLS.get(player.getUUID());
		return fall == null ? 0L : Math.max(0L, fall.tossedUntil - now(player.level().getServer()));
	}

	// The numbers of the power in the table now; the documented ones when the table has no file for it
	private static CatchFallRules rules() {
		return CatchFallRules.of(Powers.def(POWER).orElseGet(() -> new PowerDef(POWER, PowerKind.PASSIVE, Map.of())));
	}

	/** An ordinary Падучая: the small and the big ones of the power (a pinned one will be another kind). */
	public static boolean ordinary(Mark mark) {
		return mark.power().equals(POWER) && (SMALL.equals(mark.kind()) || BIG.equals(mark.kind()));
	}

	/** The owner's live ordinary Падучие, oldest first. */
	public static List<Mark> marksOf(ServerPlayer owner) {
		return TrailMemory.marksOf(owner.level().getServer(), owner.getUUID()).stream().filter(CatchFall::ordinary).toList();
	}

	// ----- The painless fall

	/**
	 * ALLOW_DAMAGE: fall and stalagmite damage is cancelled for a wearer (the boots sound), for a player with the tossed
	 * mark, and for a player who has just landed on a live Падучая (a client that did not wait for the bounce). The type
	 * key is matched, not the tag is_fall, which also holds the ender pearl.
	 */
	private static boolean allowDamage(LivingEntity entity, DamageSource source, float amount) {
		if (!(entity instanceof ServerPlayer player) || !(source.is(DamageTypes.FALL) || source.is(DamageTypes.STALAGMITE))) return true;
		if (LoadoutService.sounding(player, POWER) != null) {
			// The boots cut a fall that would have hurt: the Звездопад remembers it
			if (amount > 0.0F) MemoryHooks.fallAbsorbed(player);
			return false;
		}
		Fall fall = FALLS.get(player.getUUID());
		if (fall != null) {
			if (fall.tossed(now(player.level().getServer()))) return false;
			if (fall.level.equals(player.level().dimension()) && fall.pendingLeap != null && fall.pendingLeap.departed && !adrift(player)) return false;
		}
		return padUnder(player) == null;
	}

	// ----- The pass

	static void pass(MinecraftServer server) {
		List<ServerPlayer> players = server.getPlayerList().getPlayers();
		if (players.isEmpty()) return;
		for (ServerPlayer player : List.copyOf(players)) {
			try {
				tick(player);
			} catch (RuntimeException e) {
				Veldar.LOGGER.error("[Veldar] Подхват игрока {}: проход упал", player.getPlainTextName(), e);
			}
		}
	}

	/**
	 * One look at a player: measures the fall, finds a landing and a Падучая to bounce on, keeps the tossed mark. Called
	 * every tick for every player; a player who is not falling costs a few reads.
	 */
	public static void tick(ServerPlayer player) {
		UUID id = player.getUUID();
		if (!player.isAlive() || player.isSpectator()) {
			forget(player);
			return;
		}
		ServerLevel level = player.level();
		long now = now(level.getServer());
		double y = player.getY();
		Fall fall = FALLS.get(id);
		if (fall == null || fall.level != level.dimension()) {
			// The tossed mark and the bounce pause survive a change of world: a portal does not end a flight
			Fall before = fall;
			fall = new Fall(level.dimension(), y);
			if (before != null) {
				clearLeap(player, before);
				fall.tossedUntil = before.tossedUntil;
				fall.lastBounce = before.lastBounce;
			}
			fall.lastRaw = player.fallDistance;
			FALLS.put(id, fall);
		}
		if (StarRoad.flying(player)) return;
		boolean grounded = player.onGround();
		fall.groundedRun = grounded ? fall.groundedRun + 1 : 0;
		double dropped = fall.lastY - y;
		// What vanilla left in fallDistance since the last look, before this pass zeroes it for a tossed player. It only goes
		// down when something reset it: the landing the client reported (Entity.checkFallDamage runs fallOn and resets), or a
		// cobweb, a teleport, slow falling
		double raw = player.fallDistance;
		boolean reset = raw + RESET_EPSILON < fall.lastRaw;
		boolean tossed = fall.tossed(now);
		// In water, climbing, riding, gliding or flying nobody is falling
		PendingLeap leap = fall.pendingLeap;
		if (adrift(player)) {
			clearLeap(player, fall);
			fall.rebase(y);
		} else if (leap != null) {
			if (!leap.departed && now >= leap.takeoffDeadline) {
				clearLeap(player, fall);
				fall.rebase(y);
			} else if (leap.departed && dropped > FALLING) {
				lookahead(player, fall, dropped, now);
			}
		} else if (grounded && (reset || (tossed && fall.airborne))) {
			// Vanilla's own landing, with the client on the ground at y. A tossed player's count is zeroed here every tick, so for
			// him it is the first look on the ground after the air
			landing(player, fall, fall.peak - y, now, false);
			fall.rebase(y);
		} else if (!grounded && reset) {
			// Reset in the air: the fall begins again from here
			fall.rebase(y);
		} else if (grounded && !fall.airborne) {
			// Standing or walking. A drop this deep between two looks, both on the ground, is a fall whose way down the server never
			// saw (a lag spike bunches the movement packets): a landing too. Walking down never drops this far in a tick
			double height = fall.peak - y;
			if (height >= LAG_DROP) landing(player, fall, height, now, false);
			fall.rebase(y);
		} else if (grounded && fall.groundedRun > 2) {
			// On the ground for good with the fall never reset (nothing was counted): no landing to speak of
			fall.rebase(y);
		} else {
			// In the air. The server's own step of the player can report the ground a tick before the client's landing reaches it
			// (the fall is not yet reset and the feet are still over the ground), so a grounded look that is not a landing is
			// measured on like the others
			fall.airborne = true;
			if (y > fall.peak) fall.peak = y;
			if (dropped > FALLING) lookahead(player, fall, dropped, now);
		}
		fall.lastY = y;
		// The tossed mark zeroes the fall every tick (read again: a bounce just now gave it)
		if (fall.tossed(now) && player.fallDistance != 0.0) player.fallDistance = 0.0;
		// What is left after that, so the next look sees a drop only when something else reset it: the count a tossed player
		// had this tick must not make a tick with fewer move packets look like a reset
		fall.lastRaw = player.fallDistance;
	}

	private static boolean adrift(ServerPlayer player) {
		return player.isInWater() || player.isInLava() || player.onClimbable() || player.isPassenger() || player.isFallFlying()
			|| player.getAbilities().flying;
	}

	// ----- The bounce

	/**
	 * A falling player (dropped blocks since the last look) whose feet will pass the surface of a live Падучая in the next
	 * tick is bounced now, if his own measured height is enough and his pause is over. The next tick's fall is estimated with
	 * vanilla's gravity: (speed + 0.08) x 0.98.
	 */
	private static void lookahead(ServerPlayer player, Fall fall, double dropped, long now) {
		CatchFallRules rules = rules();
		Pad pad = nearestPad(player, rules.padRadius(), -LOOKAHEAD, OVER_FEET);
		if (pad == null) return;
		double gap = player.getY() - pad.position().y;
		double next = (dropped + 0.08) * 0.98;
		if (gap - next > 0.05) return;
		double height = fall.peak - pad.position().y;
		if (height < rules.bounceMin() || now - fall.lastBounce < rules.bouncePause()) return;
		bounce(player, fall, pad, height, now, rules);
	}

	// The marks of Подхват and Скок are independent of the pinned stars.
	private static boolean isPad(Mark mark) {
		return mark.power().equals(POWER);
	}

	// The live Падучая the player is standing on (or has just landed on), null when none
	private record Pad(Vec3 position, @Nullable UUID ordinaryOwner) {}

	private static @Nullable Pad padUnder(ServerPlayer player) {
		return nearestPad(player, rules().padRadius(), -UNDER_FEET, OVER_FEET);
	}

	private static @Nullable Pad nearestPad(ServerPlayer player, double radius, double minDy, double maxDy) {
		Mark mark = TrailMemory.nearest(player.level(), player.getX(), player.getY(), player.getZ(), radius, minDy, maxDy, CatchFall::isPad);
		Vec3 pinned = StarRoad.nearestPad(player, radius, minDy, maxDy);
		Vec3 feet = player.position();
		if (pinned != null && (mark == null
			|| pinned.subtract(feet).horizontalDistanceSqr() < mark.pos().subtract(feet).horizontalDistanceSqr())) {
			return new Pad(pinned, null);
		}
		return mark == null ? null : new Pad(mark.pos(), mark.owner());
	}

	/**
	 * Throws the player up: the fall is reset in advance (so the client's landing a tick later adds nothing worth a hurt),
	 * the upward speed is set with the horizontal speed the client last reported, and sent to him; the tossed mark runs for
	 * the flight and tossExtra ticks more, at most tossMax. The measuring starts again from here.
	 */
	private static void bounce(ServerPlayer player, Fall fall, Pad pad, double height, long now, CatchFallRules rules) {
		double speed = rules.bounceSpeed(height);
		boolean road = !fall.tossed(now) && fall.pendingLeap == null && StarRoad.launch(player, pad.position(), pad.ordinaryOwner());
		clearLeap(player, fall);
		player.resetFallDistance();
		if (road) {
			fall.tossedUntil = now + StarRoad.FLIGHT_TICKS + rules.tossExtra();
		} else {
			Vec3 known = player.getKnownMovement();
			double drift = Math.sqrt(known.x * known.x + known.z * known.z);
			double scale = drift > MAX_DRIFT ? MAX_DRIFT / drift : 1.0;
			player.connection.send(impulse(player, new Vec3(known.x * scale, speed, known.z * scale)));
			fall.tossedUntil = now + Math.min(rules.tossMax(), flightTicks(speed) + rules.tossExtra());
		}
		fall.lastBounce = now;
		fall.peak = player.getY();
		fall.airborne = true;
		chime(player.level(), pad.position(), height);
	}

	private static ClientboundSetEntityMotionPacket impulse(ServerPlayer player, Vec3 velocity) {
		player.setDeltaMovement(velocity);
		return new ClientboundSetEntityMotionPacket(player);
	}

	/**
	 * The ticks a throw at this upward speed (blocks per tick) stays in the air before the feet are back at the height they
	 * left, by vanilla's player gravity: each tick moves by the speed, then the speed becomes (speed - 0.08) x 0.98. The
	 * flight of 1.1 is 22 ticks; capped at 200 for a speed nobody would set.
	 */
	static int flightTicks(double speed) {
		double y = 0.0;
		double v = speed;
		int ticks = 0;
		do {
			y += v;
			v = (v - 0.08) * 0.98;
			ticks++;
		} while (y > 0.0 && ticks < 200);
		return ticks;
	}

	// ----- The landing

	/**
	 * The player came down onto the ground from this height. On a live Падучая it is a bounce that the lookahead did not
	 * get in time (the client was ahead of the server): the player is thrown from the ground once, if the height is enough
	 * and his pause is over; no ring, no Падучая, no drop. While the tossed mark runs the flight is ending: nothing.
	 * A leap already paid for its small Падучая, with a ring from 5 blocks.
	 * Otherwise a wearer from 5 blocks asks for a drop; paid, there is the ring and a Падучая.
	 */
	private static void landing(ServerPlayer player, Fall fall, double height, long now, boolean leap) {
		CatchFallRules rules = rules();
		if (!leap && height < Math.min(rules.bounceMin(), rules.landingSmall())) return;
		Pad pad = padUnder(player);
		if (pad != null && height >= rules.bounceMin() && now - fall.lastBounce >= rules.bouncePause()) {
			bounce(player, fall, pad, height, now, rules);
			return;
		}
		if (leap) {
			if (height >= rules.landingSmall()) smash(player, height, rules);
			place(player, player.position(), false);
			return;
		}
		if (pad != null || fall.tossed(now) || height < rules.landingSmall()) return;
		LoadoutEntry entry = LoadoutService.sounding(player, POWER);
		if (entry == null) return;
		boolean big = height >= rules.landingBig();
		if (ManaService.drip(player, POWER, big ? TRIGGER_BIG : TRIGGER_SMALL) != DripService.Result.PAID) return;
		smash(player, height, rules);
		place(player, player.position(), big);
	}

	// ----- The ring

	private static void smash(ServerPlayer owner, double height, CatchFallRules rules) {
		ServerLevel level = owner.level();
		Vec3 centre = owner.position();
		double radius = rules.ringRadius(height);
		float damage = rules.ringDamage(height);
		DamageSource source = new DamageSource(level.registryAccess().lookupOrThrow(Registries.DAMAGE_TYPE).getOrThrow(RING), null, owner);
		AABB box = new AABB(centre.x - radius, centre.y - RING_BELOW, centre.z - radius, centre.x + radius, centre.y + RING_ABOVE, centre.z + radius);
		for (LivingEntity target : level.getEntitiesOfClass(LivingEntity.class, box, entity -> CanAffect.offensive(owner, entity))) {
			double dx = target.getX() - centre.x;
			double dz = target.getZ() - centre.z;
			if (dx * dx + dz * dz > radius * radius) continue;
			if (damage > 0.0F) target.hurtServer(level, source, damage);
			// Away from the centre: knockback takes the direction the blow came from
			if (target.isAlive()) target.knockback(rules.ringKnockback(), -dx, -dz, source, damage);
		}
		// Gold dust round the ring on the ground, a flash, and the landing louder the higher the fall
		Mote dust = Mote.Shape.FACET.of(GOLD, 1.2F);
		int points = Mth.clamp((int) Math.round(radius * 8.0), 8, 40);
		for (int i = 0; i < points; i++) {
			double angle = Math.PI * 2.0 * i / points;
			level.sendParticles(dust, centre.x + Math.cos(angle) * radius, centre.y + 0.1, centre.z + Math.sin(angle) * radius, 2, 0.1, 0.02, 0.1, 0.0);
		}
		level.sendParticles(Mote.Shape.SEAL.of(GOLD, 1F), centre.x, centre.y + 0.4, centre.z, 1, 0.0, 0.0, 0.0, 0.0);
		float volume = (float) Mth.clamp(0.4 + 0.12 * height, 0.5, 3.0);
		(height >= rules.landingBig() ? Ambience.CATCH_FALL_LAND_HEAVY : Ambience.CATCH_FALL_LAND).playAt(level, centre, volume, 1.0F);
	}

	// ----- The Падучая

	/**
	 * Places a Падучая of the owner at the point: a small one (2 minutes) or a big one (4), and keeps his ordinary ones to
	 * three (the oldest fades). It asks for no drop: the landing asks before it calls this, and Скок (0.3.11) calls it for
	 * its soft landing, whose star is inside the 6 Ether of the jump. The owner's «Падучих: N» is a sign of the row (syncSign).
	 */
	public static Mark place(ServerPlayer owner, Vec3 at, boolean big) {
		CatchFallRules rules = rules();
		ServerLevel level = owner.level();
		List<Mark> mine = marksOf(owner);
		// Room for one more: the oldest fade
		for (int i = 0; i <= mine.size() - rules.maxMarks(); i++) TrailMemory.fade(mine.get(i));
		Mark mark = TrailMemory.place(level, owner.getUUID(), POWER, big ? BIG : SMALL, at,
			LoadoutService.sounding(owner, StarRoad.POWER) != null ? StarRoadData.LIFETIME : big ? rules.bigTicks() : rules.smallTicks());
		syncSign(owner);
		return mark;
	}

	/**
	 * The sign «Падучих: N» of the owner: N ordinary Падучие he has, off when he has none. Set when one is placed and looked at
	 * once a second, since the marks fade by themselves (and a full server pushes the oldest of the whole server out).
	 */
	public static void syncSign(ServerPlayer owner) {
		int n = marksOf(owner).size();
		if (n > 0) {
			SignService.set(owner, SignIds.CATCH_FALL, n);
		} else {
			SignService.remove(owner, SignIds.CATCH_FALL);
		}
	}

	// A flicker of gold dust and a few sparks over the point; fewer when the place is crowded
	private static void paint(ServerLevel level, Mark mark, boolean crowded) {
		boolean big = BIG.equals(mark.kind());
		int dust = big ? 12 : 8;
		int sparks = big ? 3 : 2;
		if (crowded) {
			dust = Math.max(1, dust / 2);
			sparks = Math.max(1, sparks / 2);
		}
		double spread = rules().padRadius() * 0.45;
		Vec3 at = mark.pos();
		level.sendParticles(Mote.Shape.FACET.of(GOLD, big ? 1.3F : 1.0F), at.x, at.y + 0.5, at.z, dust, spread, 0.3, spread, 0.0);
		level.sendParticles(Mote.GLINT, at.x, at.y + 0.3, at.z, sparks, 0.25, 0.1, 0.25, 0.02);
	}

	// The amethyst chime of a bounce: higher the higher the fall, and a burst of gold from the pad
	private static void chime(ServerLevel level, Vec3 at, double height) {
		float pitch = (float) Mth.clamp(0.8 + 0.04 * height, 0.8, 2.0);
		Ambience.CATCH_FALL_CHIME.playAt(level, at, 1.0F, pitch);
		level.sendParticles(Mote.Shape.FACET.of(GOLD, 1.2F), at.x, at.y + 0.3, at.z, 14, 0.4, 0.1, 0.4, 0.0);
		level.sendParticles(Mote.GLINT, at.x, at.y + 0.3, at.z, 8, 0.3, 0.1, 0.3, 0.12);
	}
}
