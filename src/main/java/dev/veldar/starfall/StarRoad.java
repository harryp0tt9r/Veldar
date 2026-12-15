package dev.veldar.starfall;

import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.GlobalPos;
import net.minecraft.core.particles.DustParticleOptions;
import net.minecraft.network.protocol.game.ClientboundSetEntityMotionPacket;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.PositionMoveRotation;
import net.minecraft.world.entity.Relative;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.SupportType;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;

import dev.veldar.Veldar;
import dev.veldar.combat.CombatClock;
import dev.veldar.net.StarRoadStepPayload;
import dev.veldar.petrel.BeatenPath;
import dev.veldar.power.EffectResult;
import dev.veldar.power.LoadoutEntry;
import dev.veldar.power.LoadoutService;
import dev.veldar.power.PowerContext;
import dev.veldar.power.PowerEffect;
import dev.veldar.power.PowerEffects;
import dev.veldar.scheduler.VeldarScheduler;
import dev.veldar.sign.Sign;
import dev.veldar.sign.SignService;

public final class StarRoad implements PowerEffect {
	public static final Identifier POWER = Veldar.id("star_road");
	private static final Identifier STARS = POWER.withSuffix("_stars");
	private static final double REACH = 24;
	private static final int FLIGHT_TICKS = 24;
	private static final Set<Relative> KEEP_LOOK = Set.of(Relative.Y_ROT, Relative.X_ROT);
	private static final DustParticleOptions GOLD = new DustParticleOptions(0xFFC04A, .62F);
	private static final DustParticleOptions BRIGHT = new DustParticleOptions(0xFFF4CD, 1.05F);
	private static final Map<UUID, Preview> PREVIEWS = new HashMap<>();
	private static final Map<UUID, Flight> FLIGHTS = new HashMap<>();

	private record Preview(GlobalPos source, GlobalPos destination, UUID boots) {
	}

	private static final class Flight {
		final Preview route;
		final Vec3 from;
		int age;
		boolean advancing;
		Vec3 lastPosition;

		Flight(Preview route, Vec3 from) {
			this.route = route;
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
			if (!landing(player, position) || !data.add(owner, position)) return EffectResult.refused();
		}
		SignService.set(player, STARS, 60, 60, data.stars(owner).size());
		return EffectResult.success();
	}

	private static @Nullable LoadoutEntry boots(ServerPlayer player) {
		if (!player.isAlive() || player.isSpectator() || player.isPassenger() || player.isInWater() || player.onClimbable()
			|| player.isFallFlying() || player.getAbilities().flying || CombatClock.inCombat(player)) return null;
		LoadoutEntry entry = LoadoutService.sounding(player, POWER);
		return entry != null && entry.slot().equipmentSlot() == EquipmentSlot.FEET ? entry : null;
	}

	private static void tick(MinecraftServer server) {
		StarRoadData data = StarRoadData.get(server);
		for (ServerPlayer player : server.getPlayerList().getPlayers()) {
			Flight flight = FLIGHTS.get(player.getUUID());
			if (flight != null) advance(player, data, flight);
			if (server.getTickCount() % 5 != 0) continue;
			List<GlobalPos> points = data.stars(player.getUUID());
			for (GlobalPos point : points) {
				if (point.dimension().equals(player.level().dimension()) && player.level().hasChunkAt(point.pos())) {
					Vec3 at = center(point);
					for (int i = 0; i < 5; i++) {
						double angle = i * Math.PI * 2 / 5;
						player.level().sendParticles(BRIGHT, at.x + Math.cos(angle) * .23, at.y + .25,
							at.z + Math.sin(angle) * .23, 1, 0, 0, 0, 0);
					}
				}
			}
			if (flight == null) preview(player, points);
		}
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
		PREVIEWS.put(owner, new Preview(source, destination, entry.instance()));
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

	private static void mote(ServerPlayer player, DustParticleOptions dust, Vec3 at) {
		player.level().sendParticles(player, dust, false, false, at.x, at.y, at.z, 1, 0, 0, 0, 0);
	}

	public static void jump(ServerPlayer player) {
		UUID owner = player.getUUID();
		Preview route = PREVIEWS.remove(owner);
		LoadoutEntry entry = route == null ? null : boots(player);
		if (entry == null || !entry.instance().equals(route.boots()) || FLIGHTS.containsKey(owner) || !player.onGround()
			|| CatchFall.leapPending(player) || !route.source().dimension().equals(player.level().dimension())
			|| center(route.source()).distanceToSqr(player.position()) >= .65 * .65) return;
		StarRoadData data = StarRoadData.get(player.level().getServer());
		if (!data.stars(owner).containsAll(List.of(route.source(), route.destination()))
			|| !route.destination().equals(aimed(player, data.stars(owner), route.source()))
			|| !landing(player, route.destination()) || !pathClear(player, player.position(), center(route.destination()))) return;
		FLIGHTS.put(owner, new Flight(route, player.position()));
		BeatenPath.breakSteps(player);
	}

	private static void advance(ServerPlayer player, StarRoadData data, Flight flight) {
		Preview route = flight.route;
		LoadoutEntry entry = boots(player);
		if (entry == null || !entry.instance().equals(route.boots()) || CatchFall.leapPending(player)
			|| !route.source().dimension().equals(player.level().dimension())
			|| !data.stars(player.getUUID()).contains(route.destination()) || !landing(player, route.destination())) {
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
			player.resetFallDistance();
			player.setOnGround(flight.age == FLIGHT_TICKS);
		} finally {
			flight.advancing = false;
		}
		if (flight.age == FLIGHT_TICKS) clear(player);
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
		return level.hasChunkAt(block) && level.isInWorldBounds(block.above())
			&& level.getBlockState(block).isFaceSturdy(level, block, Direction.UP, SupportType.FULL)
			&& !dangerous(player, block) && !dangerous(player, block.above()) && !dangerous(player, block.above(2))
			&& clearSegment(player, center(point), center(point));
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
		if (from.distanceToSqr(to) > REACH * REACH) return false;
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
			previous = current;
		}
		return true;
	}

	private static boolean loaded(ServerLevel level, AABB box) {
		return level.hasChunksAt(BlockPos.containing(box.minX, box.minY, box.minZ), BlockPos.containing(box.maxX, box.maxY, box.maxZ));
	}

}
