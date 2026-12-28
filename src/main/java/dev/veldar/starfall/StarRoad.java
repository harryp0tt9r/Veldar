package dev.veldar.starfall;

import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Stream;

import org.jspecify.annotations.Nullable;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.GlobalPos;
import net.minecraft.network.protocol.game.ClientboundSetEntityMotionPacket;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.entity.PositionMoveRotation;
import net.minecraft.world.entity.Relative;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.SupportType;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;

import dev.veldar.fx.Mote;
import dev.veldar.Veldar;
import dev.veldar.combat.CombatClock;
import dev.veldar.data.MasterEntry;
import dev.veldar.data.MasterRegistry;
import dev.veldar.trail.TrailMemory;
import dev.veldar.net.StarRoadStepPayload;
import dev.veldar.petrel.BeatenPath;
import dev.veldar.power.EffectResult;
import dev.veldar.power.LoadoutEntry;
import dev.veldar.power.LoadoutService;
import dev.veldar.power.PowerContext;
import dev.veldar.power.PowerEffect;
import dev.veldar.power.PowerEffects;
import dev.veldar.scheduler.VeldarScheduler;
import dev.veldar.sign.SignService;
import dev.veldar.upgrade.Upgrades;

public final class StarRoad implements PowerEffect {
	public static final Identifier POWER = Veldar.id("star_road");
	private static final Identifier BOUNCE = POWER.withSuffix("_bounce");
	private static final Identifier SECOND_LINK = POWER.withSuffix("_second_link");
	private static final Identifier MASTER = Veldar.id("starfall");
	private static final Identifier STARS = POWER.withSuffix("_stars");
	private static final double REACH = 24;
	static final int FLIGHT_TICKS = 24;
	private static final Set<Relative> KEEP_LOOK = Set.of(Relative.Y_ROT, Relative.X_ROT);
	private static final Mote GOLD = Mote.Shape.STAR.of(0xFFC04A, .62F);
	private static final Mote BRIGHT = Mote.Shape.STAR.of(0xFFF4CD, 1.05F);
	private static final Map<UUID, Route> PREVIEWS = new HashMap<>();
	private static final Map<UUID, Flight> FLIGHTS = new HashMap<>();

	private record Route(UUID owner, GlobalPos source, GlobalPos destination, UUID boots, boolean bounce) {
	}

	private static final class Flight {
		final Route route;
		final Vec3 from;
		int age;
		boolean advancing;
		final boolean secondLink;
		Vec3 lastPosition;

		Flight(Route route, Vec3 from, boolean secondLink) {
			this.route = route;
			this.secondLink = secondLink;
			this.from = from;
			this.lastPosition = from;
		}
	}

	private StarRoad() {
	}

	public static void init() {
		PowerEffects.register(POWER, new StarRoad());
		VeldarScheduler.every(1, "star_road_flight", StarRoad::tick);
		ServerPlayConnectionEvents.DISCONNECT.register((handler, server) -> clear(handler.player));
		ServerLifecycleEvents.SERVER_STOPPED.register(server -> {
			PREVIEWS.clear();
			FLIGHTS.clear();
		});
	}

	@Override
	public boolean showsPressSign() {
		return true;
	}

	@Override
	public boolean freeUse(PowerContext ctx) {
		return ctx.player().isShiftKeyDown();
	}

	@Override
	public EffectResult apply(PowerContext ctx) {
		ServerPlayer player = ctx.player();
		ServerLevel level = player.level();
		StarRoadData data = StarRoadData.get(level.getServer());
		UUID owner = player.getUUID();
		if (freeUse(ctx)) {
			GlobalPos selected = aimed(player, data.stars(owner), null);
			if (selected == null || !data.remove(owner, selected)) return EffectResult.refused();
		} else {
			Vec3 from = player.getEyePosition();
			Vec3 to = from.add(player.getLookAngle().scale(REACH));
			if (!loaded(level, new AABB(from, to))) return EffectResult.refused();
			BlockHitResult hit = level.clip(new ClipContext(from, to, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, player));
			BlockPos block = hit.getBlockPos();
			if (hit.getType() == HitResult.Type.MISS || hit.getDirection() != Direction.UP || !level.mayInteract(player, block)) {
				return EffectResult.refused();
			}
			GlobalPos position = GlobalPos.of(level.dimension(), block);
			boolean timed = ctx.power().param("star_road_timed_pins", 0) > 0;
			if (!landing(player, position) || !data.add(owner, position, level.getServer().overworld().getGameTime(), timed)) {
				return EffectResult.refused();
			}
		}
		SignService.set(player, STARS, 60, 60, data.stars(owner).size());
		return EffectResult.success();
	}

	private static boolean canRide(ServerPlayer player) {
		return player.isAlive() && !player.isSpectator() && !player.isPassenger() && !player.isInLiquid()
			&& !player.onClimbable() && !player.isFallFlying() && !player.getAbilities().flying && !CombatClock.inCombat(player);
	}

	private static void tick(MinecraftServer server) {
		StarRoadData data = StarRoadData.get(server);
		for (ServerPlayer player : server.getPlayerList().getPlayers()) {
			Flight flight = FLIGHTS.get(player.getUUID());
			if (flight != null) advance(player, data, flight);
			else if (server.getTickCount() % 5 == 0) preview(player, data.stars(player.getUUID()));
		}
		if (server.getTickCount() % 5 != 0) return;
		for (GlobalPos point : data.positions()) {
			ServerLevel level = server.getLevel(point.dimension());
			if (level == null || !level.hasChunkAt(point.pos())) continue;
			Vec3 at = center(point);
			for (int i = 0; i < 5; i++) {
				double angle = i * Math.PI * 2 / 5;
				level.sendParticles(BRIGHT, at.x + Math.cos(angle) * .23, at.y + .25,
					at.z + Math.sin(angle) * .23, 1, 0, 0, 0, 0);
			}
		}
	}

	private static boolean bounceEnabled(@Nullable MasterEntry boots) {
		return boots != null && boots.stage() >= 3 && Upgrades.table().hasTuning(MASTER, boots, BOUNCE);
	}

	static boolean extendsPads(ServerPlayer player) {
		LoadoutEntry worn = LoadoutService.sounding(player, POWER);
		return worn != null && bounceEnabled(MasterRegistry.get(player.level().getServer()).entry(MASTER, worn.instance()));
	}

	private static @Nullable LoadoutEntry boots(ServerPlayer player) {
		if (!canRide(player)) return null;
		LoadoutEntry entry = LoadoutService.sounding(player, POWER);
		return entry != null && entry.slot().equipmentSlot() == EquipmentSlot.FEET ? entry : null;
	}

	private static void preview(ServerPlayer player, List<GlobalPos> points) {
		UUID owner = player.getUUID();
		PREVIEWS.remove(owner);
		if (points.size() < 2 || !player.onGround() || CatchFall.leapPending(player)) return;
		LoadoutEntry entry = boots(player);
		if (entry == null) return;
		GlobalPos source = points.stream().filter(point -> point.dimension().equals(player.level().dimension())
			&& center(point).distanceToSqr(player.position()) < .65 * .65).findFirst().orElse(null);
		if (source == null || !landing(player, source)) return;
		GlobalPos destination = aimed(player, points, source);
		if (destination == null || !landing(player, destination) || !pathClear(player, player.position(), center(destination))) return;
		PREVIEWS.put(owner, new Route(owner, source, destination, entry.instance(), false));
		Vec3 end = center(destination);
		Vec3 along = end.subtract(player.position());
		Vec3 across = new Vec3(-along.z, 0, along.x).normalize().scale(.24);
		for (int i = 2; i < 16; i++) {
			Vec3 at = arc(player.position(), end, i / 16.0).add(0, .45, 0);
			mote(player, GOLD, at.add(across));
			mote(player, GOLD, at.subtract(across));
		}
		for (int i = 0; i < 10; i++) {
			double angle = i * Math.PI / 5;
			mote(player, BRIGHT, end.add(Math.cos(angle) * .53, .13, Math.sin(angle) * .53));
		}
	}

	private static void mote(ServerPlayer player, Mote dust, Vec3 at) {
		player.level().sendParticles(player, dust, false, false, at.x, at.y, at.z, 1, 0, 0, 0, 0);
	}

	public static void jump(ServerPlayer player) {
		UUID owner = player.getUUID();
		Route route = PREVIEWS.remove(owner);
		LoadoutEntry entry = route == null ? null : boots(player);
		if (entry == null || !entry.instance().equals(route.boots()) || FLIGHTS.containsKey(owner) || !player.onGround()
			|| CatchFall.leapPending(player) || !route.source().dimension().equals(player.level().dimension())
			|| center(route.source()).distanceToSqr(player.position()) >= .65 * .65) return;
		StarRoadData data = StarRoadData.get(player.level().getServer());
		if (!data.stars(owner).containsAll(List.of(route.source(), route.destination()))
			|| !route.destination().equals(aimed(player, data.stars(owner), route.source()))
			|| !landing(player, route.destination()) || !pathClear(player, player.position(), center(route.destination()))) return;
		start(player, route, false);
	}

	static boolean flying(ServerPlayer player) {
		return FLIGHTS.containsKey(player.getUUID());
	}

	/** Called once by the ordinary bounce, before committing its vertical impulse. */
	static boolean launch(ServerPlayer rider, Vec3 pad, @Nullable UUID ordinaryOwner) {
		if (!canRide(rider) || flying(rider)) return false;
		ServerLevel level = rider.level();
		MinecraftServer server = level.getServer();
		StarRoadData data = StarRoadData.get(server);
		GlobalPos source = GlobalPos.of(level.dimension(), floor(pad));
		if (!landing(rider, source)) return false;
		List<MasterEntry> candidates = MasterRegistry.get(server).instances(MASTER).stream()
			.filter(entry -> bounceEnabled(entry) && entry.grants(rider.getUUID())).toList();
		if (ordinaryOwner != null) return launchFromNetwork(rider, data, source, ordinaryOwner, candidates);
		if (data.stars(rider.getUUID()).contains(source) && launchFromNetwork(rider, data, source, rider.getUUID(), candidates)) return true;
		List<UUID> owners = candidates.stream()
			.flatMap(entry -> Stream.concat(entry.owner().stream(), entry.allowed().stream()))
			.map(grant -> grant.id()).filter(id -> !id.equals(rider.getUUID()) && data.stars(id).contains(source)).distinct().toList();
		return owners.stream().anyMatch(owner -> launchFromNetwork(rider, data, source, owner, candidates));
	}

	private static boolean launchFromNetwork(ServerPlayer rider, StarRoadData data, GlobalPos source, UUID owner,
			List<MasterEntry> candidates) {
		MasterEntry boots = candidates.stream().filter(entry -> entry.grants(owner)).findFirst().orElse(null);
		if (boots == null) return false;
		GlobalPos destination = nearest(points(data, rider.level(), owner, true), source);
		if (destination == null || !landing(rider, destination) || !arcClear(rider, rider.position(), center(destination))) return false;
		start(rider, new Route(owner, source, destination, boots.instance(), true), false);
		return true;
	}

	private static @Nullable GlobalPos nearest(Stream<GlobalPos> points, GlobalPos source) {
		Vec3 at = center(source);
		return points.filter(point -> point.dimension().equals(source.dimension()) && !point.equals(source))
			.filter(point -> center(point).distanceToSqr(at) <= REACH * REACH)
			.min(Comparator.comparingDouble(point -> center(point).distanceToSqr(at))).orElse(null);
	}

	private static void start(ServerPlayer player, Route route, boolean secondLink) {
		FLIGHTS.put(player.getUUID(), new Flight(route, player.position(), secondLink));
		BeatenPath.breakSteps(player);
	}

	private static BlockPos floor(Vec3 feet) {
		return BlockPos.containing(feet.add(0, -.01, 0));
	}

	private static Stream<GlobalPos> points(StarRoadData data, ServerLevel level, UUID owner, boolean bounce) {
		Stream<GlobalPos> pins = data.stars(owner).stream();
		if (!bounce) return pins;
		return Stream.concat(pins, TrailMemory.marksOf(level.getServer(), owner).stream()
			.filter(CatchFall::ordinary).map(mark -> GlobalPos.of(mark.level(), floor(mark.pos()))));
	}

	private static void advance(ServerPlayer player, StarRoadData data, Flight flight) {
		Route route = flight.route;
		ServerLevel level = player.level();
		if (!canRide(player) || CatchFall.leapPending(player) || !validRider(player, route)
			|| !route.source().dimension().equals(level.dimension())
			|| points(data, level, route.owner(), route.bounce()).noneMatch(route.source()::equals)
			|| points(data, level, route.owner(), route.bounce()).noneMatch(route.destination()::equals)
			|| !landing(player, route.destination())) {
			clear(player);
			return;
		}
		Vec3 next = arc(flight.from, center(route.destination()), ++flight.age / (double) FLIGHT_TICKS);
		if (!clearSegment(player, player.position(), next) || !clearSegment(player, flight.lastPosition, next)) {
			clear(player);
			return;
		}
		flight.advancing = true;
		try {
			if (ServerPlayNetworking.canSend(player, StarRoadStepPayload.TYPE)) {
				ServerPlayNetworking.send(player, new StarRoadStepPayload(flight.lastPosition, next));
			}
			player.connection.teleport(new PositionMoveRotation(next, Vec3.ZERO, 0, 0), KEEP_LOOK);
			flight.lastPosition = next;
			level.sendParticles(GOLD, next.x, next.y + .35, next.z, 3, .12, .09, .12, 0);
			player.resetFallDistance();
			player.setOnGround(flight.age == FLIGHT_TICKS);
		} finally {
			flight.advancing = false;
		}
		if (flight.age == FLIGHT_TICKS && !continueFlight(player, data, flight)) clear(player);
	}

	private static boolean continueFlight(ServerPlayer player, StarRoadData data, Flight flight) {
		if (flight.secondLink) return false;
		MasterEntry boots = MasterRegistry.get(player.level().getServer()).entry(MASTER, flight.route.boots());
		if (boots == null
			|| !Upgrades.table().hasTuning(MASTER, boots, SECOND_LINK)) return false;
		Route route = flight.route;
		Stream<GlobalPos> remaining = points(data, player.level(), route.owner(), route.bounce())
			.filter(point -> !point.equals(route.source()));
		GlobalPos destination = route.bounce() ? nearest(remaining, route.destination())
			: aimed(player, remaining.toList(), route.destination());
		if (destination == null || !landing(player, destination)
			|| !arcClear(player, player.position(), center(destination))) return false;
		if (route.bounce()) CatchFall.protectRoadContinuation(player);
		start(player, new Route(route.owner(), route.destination(), destination, route.boots(), route.bounce()), true);
		return true;
	}

	private static boolean validRider(ServerPlayer player, Route route) {
		if (!route.bounce()) {
			LoadoutEntry entry = boots(player);
			return entry != null && entry.instance().equals(route.boots());
		}
		MasterEntry boots = MasterRegistry.get(player.level().getServer()).entry(MASTER, route.boots());
		return bounceEnabled(boots)
			&& boots.grants(player.getUUID()) && boots.grants(route.owner());
	}

	public static void teleported(ServerPlayer player) {
		Flight flight = FLIGHTS.get(player.getUUID());
		if (flight != null && flight.advancing) return;
		clear(player);
	}

	private static void clear(ServerPlayer player) {
		PREVIEWS.remove(player.getUUID());
		if (FLIGHTS.remove(player.getUUID()) == null) return;
		player.resetFallDistance();
		player.setDeltaMovement(Vec3.ZERO);
		player.connection.send(new ClientboundSetEntityMotionPacket(player));
	}

	private static @Nullable GlobalPos aimed(ServerPlayer player, List<GlobalPos> points, @Nullable GlobalPos exclude) {
		Vec3 eye = player.getEyePosition();
		Vec3 look = player.getLookAngle();
		ServerLevel level = player.level();
		return points.stream().filter(point -> !point.equals(exclude) && point.dimension().equals(level.dimension()))
			.filter(point -> {
				Vec3 at = center(point).add(0, .3, 0);
				Vec3 offset = at.subtract(eye);
				double forward = offset.dot(look);
				return forward > 0 && offset.lengthSqr() <= REACH * REACH
					&& offset.subtract(look.scale(forward)).lengthSqr() <= .85 * .85
					&& loaded(level, new AABB(eye, at))
					&& level.clip(new ClipContext(eye, at, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, player))
						.getType() == HitResult.Type.MISS;
			}).min(Comparator.comparingDouble(point -> center(point).distanceToSqr(eye))).orElse(null);
	}

	private static boolean landing(ServerPlayer player, GlobalPos point) {
		ServerLevel level = player.level();
		BlockPos block = point.pos();
		return level.hasChunkAt(block) && block.getY() > level.getMinY() && level.isInWorldBounds(block.above(2))
			&& level.getBlockState(block).isFaceSturdy(level, block, Direction.UP, SupportType.FULL)
			&& !dangerous(player, block)
			&& clearSegment(player, center(point), center(point))
			&& hasGroundAround(level, block);
	}

	private static boolean hasGroundAround(ServerLevel level, BlockPos block) {
		for (Direction direction : Direction.Plane.HORIZONTAL) {
			BlockPos adjacent = block.relative(direction);
			if (level.getHeight(Heightmap.Types.MOTION_BLOCKING, adjacent.getX(), adjacent.getZ()) <= level.getMinY()) return false;
		}
		return true;
	}

	static @Nullable Vec3 nearestPad(ServerPlayer player, double radius, double minDy, double maxDy) {
		ServerLevel level = player.level();
		return StarRoadData.get(level.getServer()).nearestPad(level, player.position(), radius, minDy, maxDy,
			point -> landing(player, point));
	}

	private static boolean dangerous(ServerPlayer player, BlockPos block) {
		var state = player.level().getBlockState(block);
		return !state.getFluidState().isEmpty() || player.getType().isBlockDangerous(state);
	}

	private static Vec3 center(GlobalPos point) {
		return Vec3.atBottomCenterOf(point.pos().above());
	}

	private static Vec3 arc(Vec3 from, Vec3 to, double t) {
		double lift = Math.clamp(from.distanceTo(to) * .23, 1.8, 5.5);
		return from.lerp(to, t).add(0, 4 * lift * t * (1 - t), 0);
	}

	static boolean pathClear(ServerPlayer player, Vec3 from, Vec3 to) {
		return from.distanceToSqr(to) <= REACH * REACH && arcClear(player, from, to);
	}

	private static boolean arcClear(ServerPlayer player, Vec3 from, Vec3 to) {
		Vec3 prior = from;
		for (int i = 1; i <= FLIGHT_TICKS; i++) {
			Vec3 next = arc(from, to, i / (double) FLIGHT_TICKS);
			if (!clearSegment(player, prior, next)) return false;
			prior = next;
		}
		return true;
	}

	private static boolean clearSegment(ServerPlayer player, Vec3 from, Vec3 to) {
		ServerLevel level = player.level();
		AABB shape = player.getDimensions(Pose.STANDING).makeBoundingBox(Vec3.ZERO);
		int subdivisions = Math.max(1, (int) Math.ceil(from.distanceTo(to) / .2));
		AABB previous = shape.move(from);
		for (int i = 1; i <= subdivisions; i++) {
			AABB current = shape.move(from.lerp(to, i / (double) subdivisions));
			AABB swept = previous.minmax(current);
			if (!level.getWorldBorder().isWithinBounds(swept) || !loaded(level, swept.inflate(1))
				|| !level.noBlockCollision(player, swept)) return false;
			for (BlockPos block : BlockPos.betweenClosed(
				BlockPos.containing(swept.minX, swept.minY + 1e-6, swept.minZ),
				BlockPos.containing(swept.maxX, swept.maxY - 1e-6, swept.maxZ))) {
				if (dangerous(player, block)) return false;
			}
			previous = current;
		}
		return true;
	}

	private static boolean loaded(ServerLevel level, AABB box) {
		return level.hasChunksAt(BlockPos.containing(box.minX, box.minY, box.minZ), BlockPos.containing(box.maxX, box.maxY, box.maxZ));
	}

}
