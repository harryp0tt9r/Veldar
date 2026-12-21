package dev.veldar.petrel;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundSource;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.level.Level;
import net.minecraft.world.entity.projectile.ProjectileUtil;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.shapes.CollisionContext;

import net.fabricmc.fabric.api.event.Event;
import net.fabricmc.fabric.api.event.EventFactory;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;

import dev.veldar.fx.VeldarSound;
import dev.veldar.fx.Mote;
import dev.veldar.Veldar;
import dev.veldar.artifact.ArtifactData;
import dev.veldar.artifact.Artifacts;
import dev.veldar.combat.CombatClock;
import dev.veldar.combat.Bulwark;
import dev.veldar.patrol.Wicket;
import dev.veldar.power.EffectResult;
import dev.veldar.power.LoadoutEntry;
import dev.veldar.power.LoadoutService;
import dev.veldar.power.Notice;
import dev.veldar.power.PowerContext;
import dev.veldar.power.PowerDef;
import dev.veldar.power.PowerEffect;
import dev.veldar.power.PowerEffects;
import dev.veldar.power.Powers;
import dev.veldar.scheduler.VeldarScheduler;
import dev.veldar.sign.Sign;
import dev.veldar.sign.SignIds;
import dev.veldar.sign.SignService;
import dev.veldar.starfall.CatchFall;
import dev.veldar.text.Cues.Cue;
import dev.veldar.trail.Mark;
import dev.veldar.trail.TrailMemory;

/** A short personal run records a shared road. Both are server memory, independent of the leggings' saved RouteData. */
public final class Waymarks {
	public static final Identifier POWER = Veldar.id("waymarks");
	private static final Identifier RELAY = Veldar.id("relay");
	private static final int SOLO_RELAY_TICKS = 100;
	private static final int ALLY_RELAY_TICKS = 1200;
	private static final int RELAY_REACH = 8;
	private static final Map<UUID, Relay> RELAYS = new HashMap<>();
	private static final Identifier STEP_MODIFIER = Veldar.id("waymarks_step");
	private static final int MAX_CELLS = 250;
	private static final int NOISE_RADIUS = 48;
	private static final String START = "start";
	private static final double CONTACT_DEPTH = 1.0E-5;
	private static final double EPS = 1.0E-9;
	private static final Mote ROAD_DUST = Mote.Shape.FEATHER.of(BeatenPath.DUST, 1.30F);
	private static final Mote TIP_DUST = Mote.Shape.FEATHER.of(0xDB8A3D, 1.40F);
	private static final Mote START_DUST = Mote.Shape.FEATHER.of(0xFFD37C, 1.35F);
	private static final Map<UUID, Run> RUNS = new HashMap<>();
	private static final Map<UUID, Road> ROADS = new HashMap<>();
	private static final Map<UUID, Ride> RIDERS = new HashMap<>();
	private static final Map<ResourceKey<Level>, Long2ObjectOpenHashMap<List<Road>>> CELLS = new HashMap<>();

	@FunctionalInterface
	public interface HornNoise {
		void sound(ServerPlayer caster, Vec3 origin, int radius);
	}

	public static final Event<HornNoise> HORN_NOISE = EventFactory.createArrayBacked(HornNoise.class, listeners -> (caster, origin, radius) -> {
		for (HornNoise listener : listeners) listener.sound(caster, origin, radius);
	});

	private record Rules(int runTicks, double runBonus, double stepHeight, int cells, int duration, double bonus,
			double cap, int exitRamp, int markerSpacing) {
		static Rules read(PowerDef def) {
			return new Rules(Math.max(1, Math.round(def.param("run_ticks", 100))), exact(def, "run_bonus", .40F),
				Math.clamp(exact(def, "step_height", 1F), 0.0, 1.0),
				Math.clamp(Math.round(def.param("cells", MAX_CELLS)), 2, MAX_CELLS),
				Math.max(1, Math.round(def.param("duration_ticks", 24_000))), exact(def, "bonus", .25F),
				exact(def, "stack_cap", .40F), Math.max(0, Math.round(def.param("exit_ramp_ticks", 20))),
				Math.max(4, Math.round(def.param("marker_spacing", 5))));
		}
	}

	private record Support(BlockPos cell, Vec3 feet) {
		Vec3 surface() {
			return new Vec3(cell.getX() + 0.5, feet.y + 0.12, cell.getZ() + 0.5);
		}
	}

	private static final class Run {
		final ServerPlayer player;
		final UUID instance;
		final ResourceKey<Level> level;
		final Rules rules;
		final int stage;
		final long end;
		@Nullable Support previous;
		@Nullable Road road;
		boolean recordStart;

		Run(ServerPlayer player, UUID instance, Support start, Rules rules, int stage, long now) {
			this.player = player;
			this.instance = instance;
			this.level = player.level().dimension();
			this.rules = rules;
			this.stage = stage;
			this.end = now + rules.runTicks();
			this.previous = start;
			this.recordStart = true;
		}
	}

	private record Road(UUID owner, UUID instance, ResourceKey<Level> level, LongOpenHashSet cells, List<Mark> marks,
			long end, Rules rules, RelayStock stock) {
	}

	private static final class RelayStock {
		boolean spent;
	}

	private record Relay(Road road, long end, double bonus, boolean solo, boolean tuned) {
	}

	private record Ride(Road road, long leftAt) {
	}

	private Waymarks() {
	}

	public static void init() {
		PowerEffects.register(POWER, new PowerEffect() {
			@Override
			public EffectResult precheck(PowerContext ctx) {
				return canStart(ctx.player()) ? EffectResult.PROCEED : refuse();
			}

			@Override
			public EffectResult apply(PowerContext ctx) {
				return press(ctx);
			}

			@Override
			public boolean showsPressSign() {
				return true;
			}
		});
		PowerEffects.register(RELAY, new PowerEffect() {
			@Override
			public EffectResult apply(PowerContext ctx) {
				return relay(ctx);
			}

			@Override
			public boolean showsPressSign() {
				return true;
			}
		});
		TrailMemory.decorator(POWER, Waymarks::viewRadius, Waymarks::paint);
		VeldarScheduler.every(1, "waymarks_run", Waymarks::tick);
		VeldarScheduler.every(BeatenPath.PERIOD, "waymarks", Waymarks::expire);
		ServerLifecycleEvents.SERVER_STARTING.register(server -> clear());
		ServerLifecycleEvents.SERVER_STOPPED.register(server -> clear());
	}

	private static boolean canStart(ServerPlayer player) {
		return player.isAlive() && !player.isSpectator() && !CombatClock.inCombat(player)
			&& !CatchFall.leapPending(player) && footing(player) != null;
	}

	private static EffectResult press(PowerContext ctx) {
		ServerPlayer player = ctx.player();
		ArtifactData artifact = Artifacts.data(ctx.stack());
		Support start = footing(player);
		if (artifact == null || start == null) return refuse();
		UUID owner = player.getUUID();
		ServerLevel level = player.level();
		PowerDef def = ctx.power();
		Rules rules = Rules.read(def);
		RUNS.put(owner, new Run(player, artifact.instance(), start, rules, ctx.grant().minStage(), now(level.getServer())));
		applyStep(player, rules.stepHeight());
		int giveAway = Math.max(0, Math.round(def.param("give_away_ticks", 400)));
		if (giveAway > 0) BeatenPath.giveAway(player, BeatenPath.now(level.getServer()) + giveAway);
		else BeatenPath.refreshSpeed(player);
		SignService.set(player, SignIds.WAYMARKS_RUN, rules.runTicks(), rules.runTicks(), Sign.NO_NUMBER);
		Vec3 origin = player.position();
		level.playSound(null, origin.x, origin.y, origin.z, VeldarSound.WIND_WAYMARKS.event(),
			SoundSource.PLAYERS, Math.max(0F, def.param("horn_volume", 3F)), 1F);
		if (!player.isSleeping() && !Wicket.wicketActive(owner)) {
			try {
				HORN_NOISE.invoker().sound(player, origin, NOISE_RADIUS);
			} catch (RuntimeException e) {
				Veldar.LOGGER.error("[Veldar] шум рога Вешек", e);
			}
		}
		return EffectResult.success();
	}

	private static EffectResult refuse() {
		return EffectResult.refused(Notice.cue(Cue.REFUSE));
	}

	private static long now(MinecraftServer server) {
		return TrailMemory.now(server);
	}

	private static void tick(MinecraftServer server) {
		long now = now(server);
		// Tuned transfers expire on their deadline, between the usual five-tick eligibility checks if needed.
		RELAYS.entrySet().removeIf(entry -> {
			Relay relay = entry.getValue();
			if (!relay.tuned() || relay.end() > now) return false;
			ServerPlayer target = server.getPlayerList().getPlayer(entry.getKey());
			if (target != null) {
				BeatenPath.refreshSpeed(target);
				SignService.remove(target, RELAY);
			}
			return true;
		});
		if (RUNS.isEmpty()) return;
		for (Run run : List.copyOf(RUNS.values())) {
			ServerPlayer player = run.player;
			if (!stillWearing(player, run) || !update(run, now)) {
				cancel(player);
				BeatenPath.refreshSpeed(player);
				continue;
			}
			BeatenPath.refreshSpeed(player);
		}
	}

	private static boolean stillWearing(ServerPlayer player, Run run) {
		LoadoutEntry entry = LoadoutService.sounding(player, POWER);
		return entry != null && entry.slot().equipmentSlot() == EquipmentSlot.LEGS && entry.instance().equals(run.instance);
	}

	/** Samples accepted movement, including ground changes when several packets arrive in one server tick. */
	public static void moved(ServerPlayer player) {
		Run run = RUNS.get(player.getUUID());
		if (run == null) return;
		if (!update(run, now(player.level().getServer()))) cancel(player);
		BeatenPath.refreshSpeed(player);
	}

	private static boolean update(Run run, long now) {
		ServerPlayer player = run.player;
		ArtifactData worn = Artifacts.data(player.getItemBySlot(EquipmentSlot.LEGS));
		if (now >= run.end || !player.isAlive() || player.isSpectator() || CombatClock.inCombat(player)
			|| !run.level.equals(player.level().dimension()) || worn == null || !run.instance.equals(worn.instance())
			|| worn.stage() < run.stage) return false;
		Support current = CatchFall.leapPending(player) ? null : footing(player);
		if (current == null) {
			pause(run);
			return true;
		}
		Support previous = run.previous;
		run.previous = current;
		applyStep(player, run.rules.stepHeight());
		if (previous == null || current.cell().equals(previous.cell())) return true;
		int dx = current.cell().getX() - previous.cell().getX();
		int dz = current.cell().getZ() - previous.cell().getZ();
		boolean moved = current.feet().x != previous.feet().x || current.feet().z != previous.feet().z;
		if (moved && (dx != 0 || dz != 0) && Math.abs(dx) <= 1 && Math.abs(dz) <= 1
			&& Math.abs(current.cell().getY() - previous.cell().getY()) <= 1) {
			record(run, previous, current, dx, dz, now);
		}
		run.recordStart = false;
		return true;
	}

	static void cancel(ServerPlayer player) {
		Run run = RUNS.remove(player.getUUID());
		if (run == null) return;
		applyStep(player, 0.0);
		SignService.remove(player, SignIds.WAYMARKS_RUN);
	}

	static void interrupt(ServerPlayer player) {
		Run run = RUNS.get(player.getUUID());
		if (run == null || run.previous == null) return;
		pause(run);
		BeatenPath.refreshSpeed(player);
	}

	private static void pause(Run run) {
		run.previous = null;
		run.recordStart = false;
		applyStep(run.player, 0.0);
	}

	private static void applyStep(ServerPlayer player, double height) {
		AttributeInstance step = player.getAttribute(Attributes.STEP_HEIGHT);
		if (step == null) return;
		AttributeModifier current = step.getModifier(STEP_MODIFIER);
		if (height <= 0.0) {
			if (current != null) step.removeModifier(STEP_MODIFIER);
			return;
		}

		double effective = step.getValue();
		if (current != null && Math.abs(effective - height) < EPS) return;
		if (current == null && effective >= height) return;
		// STEP_HEIGHT is synced by vanilla. Account for other operations when targeting the final height with our additive term.
		double baseMultiplier = 1.0;
		double totalMultiplier = 1.0;
		for (AttributeModifier modifier : step.getModifiers()) {
			if (modifier.operation() == AttributeModifier.Operation.ADD_MULTIPLIED_BASE) baseMultiplier += modifier.amount();
			if (modifier.operation() == AttributeModifier.Operation.ADD_MULTIPLIED_TOTAL) totalMultiplier *= 1.0 + modifier.amount();
		}
		double scale = baseMultiplier * totalMultiplier;
		double present = current == null ? 0.0 : current.amount();
		double amount = scale > EPS ? (height - effective) / scale + present : 0.0;
		if (amount <= EPS) {
			if (current != null) step.removeModifier(STEP_MODIFIER);
		} else if (current == null || Math.abs(current.amount() - amount) >= EPS) {
			step.addOrUpdateTransientModifier(new AttributeModifier(STEP_MODIFIER, amount, AttributeModifier.Operation.ADD_VALUE));
		}
	}

	private static void record(Run run, Support previous, Support current, int dx, int dz, long now) {
		ServerLevel level = run.player.level();
		UUID owner = run.player.getUUID();
		Road road = run.road;
		String direction = Integer.toString((dz + 1) * 3 + dx + 1);
		if (road == null) {
			removeRoad(owner);
			road = new Road(owner, run.instance, run.level, new LongOpenHashSet(), new ArrayList<>(),
				now + run.rules.duration(), run.rules, new RelayStock());
			run.road = road;
			ROADS.put(owner, road);
			if (run.recordStart) addCell(level, road, previous, START, now);
			addCell(level, road, current, run.recordStart ? direction : START, now);
		} else if (road.end() > now && ROADS.get(owner) == road) {
			addCell(level, road, current, direction, now);
		}
	}

	private static void addCell(ServerLevel level, Road road, Support support, String kind, long now) {
		long cell = support.cell().asLong();
		if (road.cells().size() >= road.rules().cells() || !road.cells().add(cell)) return;
		CELLS.computeIfAbsent(road.level(), ignored -> new Long2ObjectOpenHashMap<>())
			.computeIfAbsent(cell, ignored -> new ArrayList<>()).add(road);
		if (!START.equals(kind) && (road.cells().size() - 1) % road.rules().markerSpacing() != 0) return;
		Mark mark = TrailMemory.decorate(level, road.owner(), POWER, kind, support.surface(), (int) (road.end() - now));
		if (mark != null) road.marks().add(mark);
	}

	private static void expire(MinecraftServer server) {
		long now = now(server);
		RELAYS.entrySet().removeIf(entry -> {
			ServerPlayer target = server.getPlayerList().getPlayer(entry.getKey());
			if (target != null && validRelay(target, entry.getValue(), now)) return false;
			if (target != null) SignService.remove(target, RELAY);
			return true;
		});
		ROADS.values().removeIf(road -> {
			if (road.end() > now) return false;
			unindex(road);
			return true;
		});
	}

	/** Removes an owner's active road and its visual marks. */
	public static void removeRoad(UUID owner) {
		Road old = ROADS.remove(owner);
		if (old != null) unindex(old);
	}

	private static void unindex(Road road) {
		Long2ObjectOpenHashMap<List<Road>> index = CELLS.get(road.level());
		if (index != null) {
			for (long cell : road.cells()) {
				List<Road> roads = index.get(cell);
				roads.remove(road);
				if (roads.isEmpty()) index.remove(cell);
			}
			if (index.isEmpty()) CELLS.remove(road.level());
		}
		road.marks().forEach(TrailMemory::fade);
	}

	private static void clear() {
		ROADS.values().forEach(Waymarks::unindex);
		ROADS.clear();
		RIDERS.clear();
		RUNS.clear();
		RELAYS.clear();
	}

	static void clearRider(ServerPlayer player) {
		RIDERS.remove(player.getUUID());
		SignService.remove(player, POWER);
	}

	static void clearRelays(ServerPlayer player) {
		UUID id = player.getUUID();
		MinecraftServer server = player.level().getServer();
		RELAYS.entrySet().removeIf(entry -> {
			if (!entry.getKey().equals(id) && !entry.getValue().road().owner().equals(id)) return false;
			ServerPlayer recipient = server.getPlayerList().getPlayer(entry.getKey());
			if (recipient != null) SignService.remove(recipient, RELAY);
			return true;
		});
		SignService.remove(player, RELAY);
	}

	static double combine(ServerPlayer player, double personal) {
		UUID id = player.getUUID();
		Run run = RUNS.get(id);
		if (run == null && ROADS.isEmpty() && RIDERS.isEmpty()) return personal;
		if (BeatenPath.offFoot(player) || CombatClock.inCombat(player)) {
			clearRider(player);
			return personal;
		}
		long now = now(player.level().getServer());
		boolean running = run != null && run.previous != null && run.end > now && run.level.equals(player.level().dimension())
			&& player.onGround() && !CatchFall.leapPending(player);
		double shared = sharedBonus(player, now);
		Relay relay = RELAYS.get(id);
		if (relay != null && validRelay(player, relay, now)) {
			return Math.max(personal, Math.max(shared, relay.bonus()));
		}
		Ride ride = RIDERS.get(id);
		if (running) return stack(personal, Math.max(run.rules.runBonus(), shared), run.rules.cap());
		return ride == null ? personal : stack(personal, shared, ride.road().rules().cap());
	}

	private static EffectResult relay(PowerContext ctx) {
		ServerPlayer owner = ctx.player();
		long now = now(owner.level().getServer());
		Road road = ROADS.get(owner.getUUID());
		ArtifactData leggings = Artifacts.data(ctx.stack());
		if (leggings == null || road == null || !leggings.instance().equals(road.instance()) || road.stock().spent
			|| !onRoad(owner, road) || road.end() <= now) return EffectResult.refused();

		Vec3 from = owner.getEyePosition();
		Vec3 delta = owner.getLookAngle().scale(RELAY_REACH);
		var wall = owner.level().clip(new ClipContext(from, from.add(delta), ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, owner));
		double limit = from.distanceToSqr(wall.getLocation());
		var hit = ProjectileUtil.getEntityHitResult(owner, from, wall.getLocation(), owner.getBoundingBox().expandTowards(delta).inflate(1),
			entity -> entity instanceof ServerPlayer other && other.isAlive() && !other.isSpectator(), limit);
		ServerPlayer target = hit == null ? owner : (ServerPlayer) hit.getEntity();
		boolean solo = target == owner;
		if (!solo && (!Bulwark.allies(owner, target) || CombatClock.inCombat(target) || RELAYS.containsKey(target.getUUID()))) {
			return EffectResult.refused();
		}
		int duration = solo ? SOLO_RELAY_TICKS : (int) ctx.power().param("relay_ally_ticks", ALLY_RELAY_TICKS);
		double bonus = Math.max(road.rules().runBonus(), Math.min(road.rules().cap(), BeatenPath.applied(owner)));
		road.stock().spent = true;
		RELAYS.put(target.getUUID(), new Relay(road, now + duration, bonus, solo, !solo && duration != ALLY_RELAY_TICKS));
		BeatenPath.giveAway(owner, BeatenPath.now(owner.level().getServer()) + (solo ? duration : 400));
		SignService.set(owner, RELAY, solo ? duration : 400, solo ? duration : 400, Sign.NO_NUMBER);
		if (!solo) SignService.set(target, RELAY, duration, duration, Sign.NO_NUMBER);
		BeatenPath.refreshSpeed(target);
		return EffectResult.success();
	}

	private static boolean validRelay(ServerPlayer target, Relay relay, long now) {
		Road road = relay.road();
		ServerPlayer owner = target.level().getServer().getPlayerList().getPlayer(road.owner());
		if (owner == null || !owner.isAlive() || owner.isRemoved() || owner.isSpectator()
			|| !target.isAlive() || target.isRemoved() || target.isSpectator() || CombatClock.inCombat(owner) || CombatClock.inCombat(target)
			|| !road.level().equals(owner.level().dimension()) || !road.level().equals(target.level().dimension())
			|| relay.end() <= now || road.end() <= now || ROADS.get(road.owner()) != road) return false;
		LoadoutEntry leggings = LoadoutService.sounding(owner, RELAY);
		return leggings != null && leggings.instance().equals(road.instance())
			&& (relay.solo() ? onRoad(target, road) : Bulwark.allies(owner, target));
	}

	private static boolean onRoad(ServerPlayer player, Road road) {
		Support support = footing(player);
		return support != null && player.level().dimension().equals(road.level()) && road.cells().contains(support.cell().asLong());
	}

	private static double sharedBonus(ServerPlayer player, long now) {
		UUID id = player.getUUID();
		Road road = roadAt(player, now);
		Ride ride = RIDERS.get(id);
		if (road != null) {
			if (ride == null || ride.road() != road || ride.leftAt() >= 0) {
				RIDERS.put(id, new Ride(road, -1));
				SignService.set(player, POWER, road.rules().duration(), (int) (road.end() - now), Sign.NO_NUMBER);
			}
			return road.rules().bonus();
		}
		if (ride == null) return 0.0;
		road = ride.road();
		if (!road.level().equals(player.level().dimension()) || road.end() <= now || ROADS.get(road.owner()) != road
			|| road.rules().exitRamp() == 0) {
			clearRider(player);
			return 0.0;
		}
		if (ride.leftAt() < 0) {
			SignService.remove(player, POWER);
			ride = new Ride(road, now);
			RIDERS.put(id, ride);
		}
		double fraction = (double) (now - ride.leftAt() + BeatenPath.PERIOD) / road.rules().exitRamp();
		if (fraction >= 1.0) {
			clearRider(player);
			return 0.0;
		}
		return road.rules().bonus() * (1.0 - fraction);
	}

	private static double stack(double personal, double shared, double cap) {
		return Math.max(personal, Math.min(cap, Math.max(personal, shared) + Math.min(personal, shared) / 2.0));
	}

	private static @Nullable Road roadAt(ServerPlayer player, long now) {
		Long2ObjectOpenHashMap<List<Road>> index = CELLS.get(player.level().dimension());
		if (index == null || !player.onGround()) return null;
		BlockPos center = underCenter(player);
		if (!index.containsKey(player.getOnPos().asLong()) && !index.containsKey(center.asLong())
			&& !index.containsKey(center.below().asLong())) return null;
		Support support = footing(player);
		if (support == null) return null;
		List<Road> roads = index.get(support.cell().asLong());
		if (roads == null) return null;
		Road best = null;
		for (Road road : roads) {
			if (road.end() <= now) continue;
			if (best == null || road.rules().bonus() > best.rules().bonus()
				|| (road.rules().bonus() == best.rules().bonus() && road.end() > best.end())) best = road;
		}
		return best;
	}

	private static @Nullable Support footing(ServerPlayer player) {
		if (!player.onGround() || BeatenPath.offFoot(player)) return null;
		ServerLevel level = player.level();
		BlockPos feet = player.blockPosition();
		if (!level.hasChunkAt(feet)) return null;
		// Fluid flags can lag behind a movement packet. Check the fluid at the new feet before accepting the step.
		var fluid = level.getFluidState(feet);
		if ((fluid.is(FluidTags.WATER) || fluid.is(FluidTags.LAVA)) && player.getY() < feet.getY() + fluid.getOwnHeight()) return null;
		BlockPos cached = player.getOnPos();
		if (supports(player, cached)) return new Support(cached, player.position());
		BlockPos center = underCenter(player);
		// Teleports and scripted moves can leave the cached support stale. Verify the collision at the destination.
		if (!center.equals(cached) && supports(player, center)) return new Support(center, player.position());
		BlockPos below = center.below();
		return !below.equals(cached) && supports(player, below) ? new Support(below, player.position()) : null;
	}

	private static BlockPos underCenter(ServerPlayer player) {
		return BlockPos.containing(player.getX(), player.getY() - CONTACT_DEPTH, player.getZ());
	}

	private static boolean supports(ServerPlayer player, BlockPos pos) {
		ServerLevel level = player.level();
		if (!level.hasChunkAt(pos)) return false;
		var feet = player.getBoundingBox();
		if (feet.maxX <= pos.getX() || feet.minX >= pos.getX() + 1 || feet.maxZ <= pos.getZ() || feet.minZ >= pos.getZ() + 1
			|| feet.minY <= pos.getY() || feet.minY > pos.getY() + 1.5 + CONTACT_DEPTH) return false;
		var shape = level.getBlockState(pos).getCollisionShape(level, pos, CollisionContext.of(player));
		return shape.collide(Direction.Axis.Y, feet.move(-pos.getX(), CONTACT_DEPTH - pos.getY(), -pos.getZ()),
			-2.0 * CONTACT_DEPTH) > -2.0 * CONTACT_DEPTH;
	}

	private static double viewRadius() {
		return Math.clamp(Powers.def(POWER).map(def -> (double) def.param("view_radius", 48F)).orElse(48.0), 0.0, 128.0);
	}

	private static void paint(ServerLevel level, Mark mark, boolean crowded) {
		Vec3 at = mark.pos();
		if (!level.hasChunkAt(BlockPos.containing(at))) return;
		double radius = viewRadius();
		boolean start = START.equals(mark.kind());
		Vec3 forward = Vec3.ZERO;
		if (!start) {
			if (mark.kind().length() != 1) return;
			int heading = mark.kind().charAt(0) - '0';
			if (heading < 0 || heading > 8 || heading == 4) return;
			forward = new Vec3(heading % 3 - 1, 0, heading / 3 - 1).normalize();
		}
		for (ServerPlayer viewer : level.players()) {
			if (viewer.distanceToSqr(at) > radius * radius) continue;
			if (start) {
				dust(level, viewer, START_DUST, at.add(0, 0.53, 0), crowded ? 3 : 7, .07, .48, .07);
				if (!crowded) dust(level, viewer, ROAD_DUST, at, 4, .21, .03, .21);
			} else {
				dust(level, viewer, TIP_DUST, at.add(forward.scale(.22)), crowded ? 1 : 2, .025, .02, .025);
				Vec3 tail = at.add(forward.scale(-.20));
				if (crowded) {
					dust(level, viewer, ROAD_DUST, tail, 1, .025, .02, .025);
				} else {
					Vec3 wing = new Vec3(-forward.z, 0, forward.x).scale(.27);
					dust(level, viewer, ROAD_DUST, tail.add(wing), 2, .025, .02, .025);
					dust(level, viewer, ROAD_DUST, tail.subtract(wing), 2, .025, .02, .025);
				}
			}
		}
	}

	private static void dust(ServerLevel level, ServerPlayer viewer, Mote particle, Vec3 at,
			int count, double dx, double dy, double dz) {
		level.sendParticles(viewer, particle, true, false, at.x, at.y, at.z, count, dx, dy, dz, 0.0);
	}

	private static double exact(PowerDef def, String key, float fallback) {
		return Math.max(0.0, Double.parseDouble(Float.toString(def.param(key, fallback))));
	}
}
