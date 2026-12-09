package dev.veldar.petrel;

import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.ToLongFunction;

import org.jspecify.annotations.Nullable;

import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.DustParticleOptions;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.level.Level;

import net.fabricmc.fabric.api.entity.event.v1.ServerEntityLevelChangeEvents;
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.entity.event.v1.ServerPlayerEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;

import dev.veldar.Veldar;
import dev.veldar.artifact.ArtifactData;
import dev.veldar.artifact.Artifacts;
import dev.veldar.artifact.Grant;
import dev.veldar.mana.DripService;
import dev.veldar.mana.ManaService;
import dev.veldar.power.LoadoutEntry;
import dev.veldar.power.LoadoutService;
import dev.veldar.scheduler.VeldarScheduler;

/**
 * Торная дорога, stage 1 of the Буревестник leggings (docs/powers/storm_petrel.md, docs/dev/powers/storm_petrel.md), a
 * passive of class П: on your own trodden paths you run faster.
 * <ul>
 * <li><b>The memory</b> is RouteData, keyed by the leggings' instance. A cell gains +1 when an on-foot wearer enters it
 * (the cell under the feet changes), at most once in ten seconds per cell. On foot is on the ground and not carried: not a
 * passenger (boat, minecart, mount), not gliding, not flying in creative, not swimming, not a spectator. Standing still and
 * jumping in place never count: the cell is only compared on the ground, and a jump that lands in the same cell enters
 * nothing. A ride, a glide, a flight or a swim forgets the cell the walker stood in, so the first step off it only marks the
 * place. The first look at a wearer marks the place too. A step of more than JUMP_BLOCKS cells between two looks, or into
 * another world, is a teleport, a pearl, a portal or a riptide and not a walk: it only marks the new place.</li>
 * <li><b>The bonus</b> is +5% per count of the best cell of the 3x3x3 block round the cell under the feet, at most +30% at
 * count 6. One pass over the wearers every 5 ticks moves the applied bonus toward it, linear, from 0 to +30% in 20 ticks. It
 * is a transient MOVEMENT_SPEED modifier veldar:beaten_path, ADD_MULTIPLIED_TOTAL, never a vanilla effect. A jump or a fall
 * keeps the bonus the ground gave. Speed stays in the combat hours (no silencing).</li>
 * <li><b>The Speed effect</b> (a potion or a beacon, +20% per level) does not stack: the strongest works. When the effect
 * gives as much as the road or more, the road modifier is 0 and the road costs nothing; otherwise the modifier tops the
 * total up to the road's bonus, (1 + road) / (1 + effect) - 1, and the road pays on its own bonus.</li>
 * <li><b>The payment</b>: the first +10% is free; once a second, DripService.perSecond on the applied bonus, for a wearer who
 * walked (the path, not the net distance: strafing pays) at least runBlocks over the second. A wearer who is carried (a boat,
 * a minecart, a mount, a glide, a creative flight, a swim) pays nothing: the bonus does nothing for him. When the answer is WEAK (under the line, or not yet back at line plus wake share) the
 * bonus is capped at +10% and nothing is taken (вполсилы); the full bonus comes back when the core's flag says full again.
 * Creative and spectator pay nothing (the core's rule).</li>
 * <li><b>Where it ends</b>: the modifier is removed when the power leaves the loadout (leggings off, another player's, stage),
 * on death, logout and in spectator (within the 5 ticks of a pass, at once on death and logout). A change of world keeps
 * the personal bonus until the ground is checked again and sheds the shared bonus immediately.</li>
 * <li><b>Given away</b> (giveAway, for the Вешки of 0.3.11 and the Перекладные of 0.6.9): until a server tick the personal bonus is
 * zero and the road costs nothing; the memory goes on counting.</li>
 * <li><b>Sparks</b>: entering a cell of count 5 or 6 sends one burst of dust in the Буревестник colour 0xBFF2EA at the feet to
 * every player in range.</li>
 * </ul>
 * The sign «Дорога» (0.2.5) reads signCount. The memory counter «минуты в пути» is not bumped (no 0.2 step bumps counters
 * yet). The clocks are seams for tests: the route clock is the overworld's game time (what RouteData stores and what stops
 * while the server is off), the tick clock the server tick counter (the give-away). Server thread only.
 */
public final class BeatenPath {
	public static final Identifier POWER = Veldar.id("beaten_path");
	// The modifier has the id of the power
	public static final Identifier MODIFIER = POWER;
	// One pass over the wearers every 5 ticks; the road is paid for every 20
	public static final int PERIOD = 5;
	public static final int CHARGE_PERIOD = 20;
	// The data is marked dirty every minute
	public static final int SAVE_PERIOD = 1200;
	// The colour of the Буревестник (docs/MASTER_POWERS.md): pale teal
	public static final int DUST = 0xBFF2EA;

	// What the Speed effect gives for each level (an amplifier of a is level a + 1): vanilla's amount is the float 0.2, and the
	// total only comes out at exactly the road's bonus when this is the same number
	private static final double SPEED_PER_LEVEL = 0.2F;
	private static final double EPS = 1.0E-9;
	private static final int SPARKS = 6;
	// A step longer than this between two looks (5 ticks: even a sprint under Speed II makes about 3 blocks) is no walking
	private static final int JUMP_BLOCKS = 8;
	private static final DustParticleOptions SPARK = new DustParticleOptions(DUST, 1.0F);

	/** What is known of one wearer: where he stood, the bonus now and where it is heading. Server memory only. */
	private static final class Walker {
		@Nullable UUID instance;
		// The cell last stood in on the ground; none after a ride, a glide, a flight or a swim
		boolean hasCell;
		@Nullable ResourceKey<Level> recentLevel;
		long recentCell;
		@Nullable ResourceKey<Level> cellLevel;
		long cell;
		// The bonus the ground last gave (kept in the air), the bonus applied now, and the best count behind it
		double target;
		double applied;
		int best;
		// Passes since the road was last paid
		int passes;
		// Where he was at the last look, and how far he has walked since the road was last looked at for payment
		@Nullable ResourceKey<Level> lookLevel;
		double lookX;
		double lookZ;
		double ran;

		Walker(ServerPlayer player) {
			restart(player);
		}

		// One look: the path from the last one is added to what he has walked (nothing across worlds, for a teleport or while carried)
		void look(ServerPlayer player, boolean carried) {
			ResourceKey<Level> level = player.level().dimension();
			if (!carried && level.equals(lookLevel)) {
				double step = Math.hypot(player.getX() - lookX, player.getZ() - lookZ);
				if (step <= JUMP_BLOCKS) ran += step;
			}
			lookLevel = level;
			lookX = player.getX();
			lookZ = player.getZ();
		}

		// The second that is paid for starts again from here
		void restart(ServerPlayer player) {
			lookLevel = player.level().dimension();
			lookX = player.getX();
			lookZ = player.getZ();
			ran = 0.0;
		}
	}

	private static final Map<UUID, Walker> WALKERS = new HashMap<>();
	// The server tick until which the road is given away, by player
	private static final Map<UUID, Long> GIVEN_AWAY = new HashMap<>();
	private static volatile ToLongFunction<MinecraftServer> routeClock = server -> server.overworld().getGameTime();
	private static volatile ToLongFunction<MinecraftServer> tickClock = MinecraftServer::getTickCount;

	private BeatenPath() {
	}

	public static void init() {
		VeldarScheduler.every(1, "waymarks_walk", BeatenPath::recordWalks);
		VeldarScheduler.every(PERIOD, "beaten_path", BeatenPath::pass);
		VeldarScheduler.every(SAVE_PERIOD, "beaten_path_save", BeatenPath::flush);
		ServerLivingEntityEvents.AFTER_DEATH.register((entity, source) -> {
			if (entity instanceof ServerPlayer player) release(player);
		});
		ServerPlayerEvents.LEAVE.register(BeatenPath::release);
		ServerEntityLevelChangeEvents.AFTER_PLAYER_CHANGE_LEVEL.register((player, origin, destination) -> onTeleport(player));
		// The data is marked dirty on the way out, so the last minute is saved with the world
		ServerLifecycleEvents.SERVER_STOPPING.register(BeatenPath::flush);
		ServerLifecycleEvents.SERVER_STOPPED.register(server -> forgetAll());
		ServerLifecycleEvents.SERVER_STARTING.register(server -> forgetAll());
	}

	// Replaces the clock of the memory (the overworld's game time by default), for tests; returns the one that was there
	public static ToLongFunction<MinecraftServer> setRouteClock(@Nullable ToLongFunction<MinecraftServer> replacement) {
		ToLongFunction<MinecraftServer> before = routeClock;
		routeClock = replacement != null ? replacement : server -> server.overworld().getGameTime();
		return before;
	}

	// Replaces the tick clock (the server tick counter by default), for tests; returns the one that was there
	public static ToLongFunction<MinecraftServer> setTickClock(@Nullable ToLongFunction<MinecraftServer> replacement) {
		ToLongFunction<MinecraftServer> before = tickClock;
		tickClock = replacement != null ? replacement : MinecraftServer::getTickCount;
		return before;
	}

	// Tests only: every wearer forgotten, every give-away ended
	public static void forgetAll() {
		WALKERS.clear();
		GIVEN_AWAY.clear();
	}

	// Tests only: forgets the wearer's state without touching his attribute
	public static void forget(ServerPlayer player) {
		WALKERS.remove(player.getUUID());
		GIVEN_AWAY.remove(player.getUUID());
		Waymarks.forgetWalk(player);
		Waymarks.clearRider(player);
	}

	// ----- What the sign and the seams read

	/**
	 * The count of the best cell round the wearer's feet while the road gives him a bonus, 0 when it gives none: not a
	 * wearer, no bonus yet or any more, the road given away. The sign «Дорога» of step 0.2.5 reads this.
	 */
	public static int signCount(ServerPlayer player) {
		Walker walker = WALKERS.get(player.getUUID());
		if (walker == null || givenAway(player)) return 0;
		return walker.applied > EPS ? walker.best : 0;
	}

	/** The road bonus applied now, a fraction (0.30 is +30%), before the Speed effect is taken into account; 0 when none. */
	public static double applied(ServerPlayer player) {
		Walker walker = WALKERS.get(player.getUUID());
		return walker == null ? 0.0 : walker.applied;
	}

	/**
	 * Suppresses the personal bonus and its payment until the given server tick. The personal bonus starts from zero
	 * when it ends. Any shared road beneath the player still works.
	 */
	public static void giveAway(ServerPlayer player, long untilTick) {
		long now = tickClock.applyAsLong(player.level().getServer());
		GIVEN_AWAY.values().removeIf(until -> until <= now);
		if (untilTick > now) GIVEN_AWAY.put(player.getUUID(), untilTick);
		else GIVEN_AWAY.remove(player.getUUID());
		if (untilTick <= now) return;
		Walker walker = WALKERS.get(player.getUUID());
		if (walker != null) {
			walker.applied = 0.0;
			walker.passes = 0;
			walker.restart(player);
		}
		refreshSpeed(player);
	}

	static long now(MinecraftServer server) {
		return tickClock.applyAsLong(server);
	}

	// Whether the road is given away now
	public static boolean givenAway(ServerPlayer player) {
		Long until = GIVEN_AWAY.get(player.getUUID());
		return until != null && until > tickClock.applyAsLong(player.level().getServer());
	}

	// ----- The pass

	static void pass(MinecraftServer server) {
		if (!GIVEN_AWAY.isEmpty()) {
			long now = tickClock.applyAsLong(server);
			GIVEN_AWAY.values().removeIf(until -> until <= now);
		}
		for (ServerPlayer player : server.getPlayerList().getPlayers()) {
			try {
				pass(player);
			} catch (RuntimeException e) {
				Veldar.LOGGER.error("[Veldar] Торная дорога игрока {}: проход упал", player.getPlainTextName(), e);
			}
		}
	}

	/**
	 * One look at a player (every 5 ticks): a wearer enters cells, the bonus moves a step toward what the best cell gives,
	 * the modifier follows, and once a second the personal road is paid. Players without the leggings use the same
	 * modifier when they stand on a shared road.
	 */
	public static void pass(ServerPlayer player) {
		if (!player.isAlive() || player.isSpectator()) {
			release(player);
			return;
		}
		LoadoutEntry entry = LoadoutService.sounding(player, POWER);
		if (entry == null) {
			WALKERS.remove(player.getUUID());
			refreshSpeed(player);
			return;
		}
		MinecraftServer server = player.level().getServer();
		BeatenPathRules rules = BeatenPathRules.current();
		long now = routeClock.applyAsLong(server);
		Walker walker = WALKERS.get(player.getUUID());
		if (walker == null) {
			walker = new Walker(player);
			WALKERS.put(player.getUUID(), walker);
		}
		if (!entry.instance().equals(walker.instance)) {
			walker.instance = entry.instance();
			walker.hasCell = false;
			walker.recentLevel = null;
		}
		boolean carried = carried(player);
		walker.look(player, carried);
		ArtifactData artifact = Artifacts.data(player.getItemBySlot(entry.slot().equipmentSlot()));
		Optional<UUID> owner = artifact == null ? Optional.empty() : artifact.owner().map(Grant::id);
		RouteData.Route route = RouteData.get(server).route(entry.instance(), owner, now, rules.decayTicks());

		ServerLevel level = player.level();
		ResourceKey<Level> dimension = level.dimension();
		BlockPos under = player.getOnPos();
		boolean grounded = player.onGround();
		recordWalk(player, walker, entry.instance());
		if (carried) {
			walker.hasCell = false;
		} else if (grounded) {
			long cell = under.asLong();
			// Entering is a step to the next cell on foot; a teleport or a portal only marks the place it lands in
			boolean entered = walker.hasCell && dimension.equals(walker.cellLevel) && walker.cell != cell && stepped(walker.cell, cell);
			walker.hasCell = true;
			walker.cellLevel = dimension;
			walker.cell = cell;
			if (entered) {
				RouteData.Pass entering = route.pass(dimension, cell, now, rules);
				if (entering.count() >= rules.sparkFrom()) sparks(level, player);
			}
		}

		// The ground gives the bonus; a jump or a fall in the air keeps what it gave, a ride, a glide or a flight reads the cells
		// under it like any other place
		if (carried || grounded) {
			walker.best = route.best(dimension, under.getX(), under.getY(), under.getZ(), now, rules.decayTicks());
			walker.target = rules.bonus(walker.best);
		}
		if (givenAway(player)) {
			// Nothing is paid for: the second that is paid for starts again, from here, when the road comes back
			walker.applied = 0.0;
			walker.passes = 0;
			walker.restart(player);
			refreshSpeed(player);
			return;
		}
		double target = walker.target;
		// Under the line the road is weak: at most the free part, and nothing is taken
		if (DripService.isWeak(player, POWER)) target = Math.min(target, DripService.ROAD_FREE_BONUS);
		double reach = rules.cap() / rules.rampTicks() * PERIOD;
		double gap = target - walker.applied;
		walker.applied = Math.abs(gap) <= reach ? target : walker.applied + Math.copySign(reach, gap);

		double effect = speedEffect(player);
		double combined = Waymarks.combine(player, walker.applied);
		applyAboveEffect(player, combined, effect);
		if (++walker.passes >= CHARGE_PERIOD / PERIOD) {
			walker.passes = 0;
			// Carried, the bonus does nothing (a boat, a mount and a glide do not run on his legs): the second is not paid for
			if (carried) walker.ran = 0.0;
			else pay(player, walker, rules, effect, combined);
		}
	}

	// Sample the recent walk every tick so a sprint does not leave holes between personal route passes.
	private static void recordWalks(MinecraftServer server) {
		WALKERS.forEach((id, walker) -> {
			ServerPlayer player = server.getPlayerList().getPlayer(id);
			if (player == null) return;
			ArtifactData leggings = Artifacts.data(player.getItemBySlot(EquipmentSlot.LEGS));
			if (!player.isAlive() || player.isSpectator() || leggings == null || !leggings.instance().equals(walker.instance)) {
				walker.recentLevel = null;
				return;
			}
			recordWalk(player, walker, leggings.instance());
		});
	}

	private static void recordWalk(ServerPlayer player, Walker walker, UUID instance) {
		if (offFoot(player)) {
			walker.recentLevel = null;
			return;
		}
		if (!player.onGround()) return;
		ResourceKey<Level> dimension = player.level().dimension();
		BlockPos under = Waymarks.footCell(player);
		long cell = under.asLong();
		if (dimension.equals(walker.recentLevel) && walker.recentCell != cell && stepped(walker.recentCell, cell)
			&& Math.abs(BlockPos.getY(walker.recentCell) - under.getY()) <= 1) {
			Waymarks.entered(player, instance, dimension, cell);
		}
		walker.recentLevel = dimension;
		walker.recentCell = cell;
	}

	// Whether the two cells (BlockPos.asLong) are a step apart on foot: at most JUMP_BLOCKS along each horizontal axis
	private static boolean stepped(long from, long to) {
		return Math.abs(BlockPos.getX(from) - BlockPos.getX(to)) <= JUMP_BLOCKS && Math.abs(BlockPos.getZ(from) - BlockPos.getZ(to)) <= JUMP_BLOCKS;
	}

	// A passenger, a glider, a creative flyer, a swimmer: nobody who walks (the ground is looked at separately)
	private static boolean carried(ServerPlayer player) {
		return player.isPassenger() || player.isFallFlying() || player.getAbilities().flying || player.isSwimming();
	}

	static boolean offFoot(ServerPlayer player) {
		return carried(player) || player.isInWater() || player.isInLava();
	}

	/** Breaks the walk at a real teleport, including teleports shorter than the walk-distance guard. */
	public static void onTeleport(ServerPlayer player) {
		breakSteps(player);
		removeSharedSpeed(player);
	}

	/** A launch or landing powered by Скок is not a step towards a road. */
	public static void breakSteps(ServerPlayer player) {
		Walker walker = WALKERS.get(player.getUUID());
		if (walker == null) return;
		walker.hasCell = false;
		walker.recentLevel = null;
		walker.restart(player);
	}

	/** The hit that starts the combat clock removes any shared bonus immediately. */
	public static void onCombatStarted(ServerPlayer player) {
		removeSharedSpeed(player);
	}

	private static void removeSharedSpeed(ServerPlayer player) {
		Waymarks.clearRider(player);
		applyAboveEffect(player, applied(player), speedEffect(player));
	}

	static void refreshSpeed(ServerPlayer player) {
		applyAboveEffect(player, Waymarks.combine(player, applied(player)), speedEffect(player));
	}

	private static void applyAboveEffect(ServerPlayer player, double road, double effect) {
		apply(player, effect <= 0.0 ? road : effect + EPS >= road ? 0.0 : (1.0 + road) / (1.0 + effect) - 1.0);
	}

	/**
	 * The second's payment: the road pays on its own applied bonus above +10%, and only when the Speed effect gives less than
	 * the combined road bonus and the wearer walked at least runBlocks over the second (the path he took, so that going back and forth pays). The
	 * core decides whether he can pay (WEAK is the weak flag, read by the next pass).
	 */
	private static void pay(ServerPlayer player, Walker walker, BeatenPathRules rules, double effect, double combined) {
		boolean moved = walker.ran + EPS >= rules.runBlocks();
		walker.ran = 0.0;
		if (!moved || effect + EPS >= combined || walker.applied <= DripService.ROAD_FREE_BONUS + EPS) return;
		ManaService.dripPerSecond(player, POWER, walker.applied);
	}

	// What the Speed effect gives the player (+20% per level), 0 without it; the effect is only read, never applied
	private static double speedEffect(ServerPlayer player) {
		MobEffectInstance effect = player.getEffect(MobEffects.SPEED);
		return effect == null ? 0.0 : SPEED_PER_LEVEL * (effect.getAmplifier() + 1);
	}

	// The modifier at this amount, or none at 0; an unchanged amount is not written again (every write is a packet)
	private static void apply(ServerPlayer player, double amount) {
		AttributeInstance speed = player.getAttribute(Attributes.MOVEMENT_SPEED);
		if (speed == null) return;
		if (amount <= EPS) {
			if (speed.hasModifier(MODIFIER)) speed.removeModifier(MODIFIER);
			return;
		}
		AttributeModifier present = speed.getModifier(MODIFIER);
		if (present != null && present.amount() == amount && present.operation() == AttributeModifier.Operation.ADD_MULTIPLIED_TOTAL) return;
		speed.addOrUpdateTransientModifier(new AttributeModifier(MODIFIER, amount, AttributeModifier.Operation.ADD_MULTIPLIED_TOTAL));
	}

	// Not a wearer any more (or dead, gone, a spectator): the modifier and what is remembered of the walk are dropped
	private static void release(ServerPlayer player) {
		WALKERS.remove(player.getUUID());
		AttributeInstance speed = player.getAttribute(Attributes.MOVEMENT_SPEED);
		if (speed != null && speed.hasModifier(MODIFIER)) speed.removeModifier(MODIFIER);
		Waymarks.clearRider(player);
		Waymarks.forgetWalk(player);
	}

	// One burst of dust in the colour of the Буревестник at the feet, to every player in range of the world's particles
	private static void sparks(ServerLevel level, ServerPlayer player) {
		level.sendParticles(SPARK, player.getX(), player.getY() + 0.1, player.getZ(), SPARKS, 0.3, 0.05, 0.3, 0.0);
	}

	// ----- Saving

	// The minute's flush and the one at the end of a run: the cells that decayed are swept and the data is marked dirty
	public static void flush(MinecraftServer server) {
		RouteData data = RouteData.peek(server);
		if (data != null) data.flush(routeClock.applyAsLong(server), BeatenPathRules.current().decayTicks());
	}
}
