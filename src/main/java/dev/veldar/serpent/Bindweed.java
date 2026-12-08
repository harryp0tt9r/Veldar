package dev.veldar.serpent;

import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

import org.jspecify.annotations.Nullable;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.tags.ItemTags;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.EmptyBlockGetter;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;

import net.fabricmc.fabric.api.entity.event.v1.ServerEntityLevelChangeEvents;
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.entity.event.v1.ServerPlayerEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.player.PlayerBlockBreakEvents;

import dev.veldar.Veldar;
import dev.veldar.artifact.ArtifactData;
import dev.veldar.artifact.Artifacts;
import dev.veldar.cooldown.CooldownService;
import dev.veldar.data.MasterRegistry;
import dev.veldar.data.VeldarAttachments;
import dev.veldar.mana.ManaHooks;
import dev.veldar.mana.ManaService;
import dev.veldar.net.BindweedRoadPayload;
import dev.veldar.path.PathCrawler;
import dev.veldar.power.EffectResult;
import dev.veldar.power.LoadoutService;
import dev.veldar.power.Notice;
import dev.veldar.power.PowerContext;
import dev.veldar.power.PowerEffect;
import dev.veldar.power.PowerEffects;
import dev.veldar.scheduler.VeldarScheduler;
import dev.veldar.serpent.BindweedSearch.Endpoint;
import dev.veldar.sign.Sign;
import dev.veldar.sign.SignIds;
import dev.veldar.sign.SignService;
import dev.veldar.text.Cues.Cue;

/** The Great Serpent's trail to a vein or its enclosing wall. The search is paid up front, and the trail is paid in half-second passes. */
public final class Bindweed {
	public static final Identifier POWER = Veldar.id("bindweed");
	private static final int PERIOD = 10;
	private static final int FEEDBACK_TICKS = 40;
	private static final int LIFETIME = 1200;
	private static final int IDLE_LIMIT = 300;
	private static final int NO_PICKAXE_LIMIT = 100;
	private static final double MAX_WANDER = 64;
	private static final double ARRIVAL = 3.5;
	private static final double WALL_ARRIVAL = 1.8;
	private static final double WALK_SPEED = 4.3;
	private static final double WALK_MARGIN = 1.2;
	private static final Set<ServerPlayer> ACTIVE = new LinkedHashSet<>();
	private static final Map<ServerPlayer, BindweedVisual> DIGGING = new HashMap<>();

	public static final class Session {
		private final PowerContext context;
		private final Item pickaxe;
		private final ServerLevel level;
		private final Vec3 origin;
		private final PathCrawler.Route<Endpoint> route;
		private final int started;
		private final BindweedVisual visual;
		private final double baseDrain;
		private int lastProgress;
		private int lastPickaxe;
		private double progressDistance;
		private double drainRemainder;
		private int forecast = -1;
		private int nextCell;
		private boolean brokeMarkedWall;

		private Session(PowerContext context, PathCrawler.Route<Endpoint> route, int started, double drain) {
			this.context = context;
			this.pickaxe = context.stack().getItem();
			this.level = context.player().level();
			this.origin = context.player().position();
			this.route = route;
			this.started = started;
			this.visual = new BindweedVisual(level, route);
			this.baseDrain = drain;
			this.lastProgress = started;
			this.lastPickaxe = started;
			this.progressDistance = endpointDistance(context.player(), route.target());
		}
	}

	private record Rules(int stage, Map<String, Float> upgrades, Map<String, BindweedOres.Ore> ores) {
		static Rules read(PowerContext ctx) {
			ArtifactData data = Artifacts.data(ctx.stack());
			MasterRegistry registry = MasterRegistry.get(ctx.player().level().getServer());
			// LoadoutService has already applied the cumulative stage and tuning parameters to the definition.
			return new Rules(LoadoutService.stage(data, registry), ctx.power().params(), BindweedOres.all());
		}

		float parameter(PowerContext ctx, String name, float fallback) {
			return upgrades.getOrDefault("bindweed." + name, ctx.power().param(name, fallback));
		}

		boolean knows(String name, BindweedOres.Ore ore) {
			return !ore.blocks().isEmpty() && (ore.known() || upgrades.getOrDefault("bindweed.ore." + name, 0F) > 0);
		}

		int pathLimit(PowerContext ctx) {
			int limit = stage >= 3 ? 48 : 32;
			String key = stage >= 3 ? "max_path_stage_3" : "max_path";
			return Math.clamp((int) parameter(ctx, key, limit), 1, limit);
		}

		int searchRadius(PowerContext ctx) {
			int limit = stage >= 3 ? 48 : 32;
			String key = stage >= 3 ? "search_radius_stage_3" : "search_radius";
			return Math.clamp((int) parameter(ctx, key, limit), 1, limit);
		}

		double drain(PowerContext ctx) {
			return Math.clamp(stage >= 3 ? parameter(ctx, "drain_per_s_stage_3", 0.375F)
				: parameter(ctx, "drain_per_s", 0.5F), 0F, 100F);
		}

		int searchPrice(PowerContext ctx, BindweedOres.@Nullable Ore requested, double multiplier) {
			String tier = requested == null ? "low" : requested.tier();
			int fallback = switch (tier) {
				case "mid" -> 8;
				case "high" -> 12;
				default -> 6;
			};
			double units = Math.clamp(parameter(ctx, "search_cost_" + tier, fallback), 1F, 100F);
			return (int) Math.clamp(Math.round(units * multiplier), 1, 1000);
		}
	}

	private Bindweed() {
	}

	public static void init() {
		BindweedOres.init();
		PowerEffects.register(POWER, new PowerEffect() {
			@Override
			public boolean managesPrice() {
				return true;
			}

			@Override
			public EffectResult precheck(PowerContext ctx) {
				Rules rules = Rules.read(ctx);
				String name = BindweedOres.oreFor(ctx.player().getOffhandItem(), rules.ores());
				if (name == null || rules.knows(name, rules.ores().get(name))) return EffectResult.PROCEED;
				showFeedback(ctx.player(), SignIds.BINDWEED_UNAVAILABLE);
				return EffectResult.refused();
			}

			@Override
			public EffectResult apply(PowerContext ctx) {
				return start(ctx, Rules.read(ctx));
			}
		});
		VeldarScheduler.every(1, "bindweed", Bindweed::tick);
		PlayerBlockBreakEvents.AFTER.register((world, player, pos, state, blockEntity) -> {
			if (!(player instanceof ServerPlayer miner)) return;
			Session road = session(miner);
			if (road != null && road.level == world && road.visual.isMarkedWall(pos)) road.brokeMarkedWall = true;
		});
		ServerLivingEntityEvents.AFTER_DEATH.register((entity, damage) -> {
			if (entity instanceof ServerPlayer player) clear(player);
		});
		ServerPlayerEvents.LEAVE.register(Bindweed::leaveLevel);
		ServerPlayerEvents.AFTER_RESPAWN.register((oldPlayer, player, alive) -> {
			leaveLevel(oldPlayer);
			forgetViewer(player);
		});
		ServerEntityLevelChangeEvents.AFTER_PLAYER_CHANGE_LEVEL.register((player, origin, destination) -> leaveLevel(player));
		ServerLifecycleEvents.SERVER_STOPPED.register(server -> {
			ACTIVE.removeIf(player -> {
				Session road = session(player);
				if (road == null || road.level.getServer() != server) return false;
				VeldarAttachments.runtime(player).bindweed(null);
				return true;
			});
			DIGGING.values().removeIf(visual -> visual.belongsTo(server));
		});
	}

	public static boolean active(ServerPlayer player) {
		return session(player) != null;
	}

	private static @Nullable Session session(ServerPlayer player) {
		return VeldarAttachments.runtime(player).bindweed();
	}

	/** X releases the running trail even when the item that started it has left the hand. */
	public static boolean cancel(ServerPlayer player) {
		if (!finish(player, 0)) return false;
		showFeedback(player, SignIds.BINDWEED_STOPPED);
		return true;
	}

	public static void waitSign(ServerPlayer player) {
		showFeedback(player, SignIds.BINDWEED_WAIT);
	}

	private static EffectResult start(PowerContext ctx, Rules rules) {
		ServerPlayer player = ctx.player();
		String requested = BindweedOres.oreFor(player.getOffhandItem(), rules.ores());
		double multiplier = multiplier(ctx);
		int basePrice = rules.searchPrice(ctx, requested == null ? null : rules.ores().get(requested), multiplier);
		if (ManaService.paidPowerSilent(player) || ManaService.centi(player) < basePrice * 100) return shortfall(player, basePrice * 100);

		boolean preferValuable = requested == null && rules.upgrades().getOrDefault("bindweed.prefer_valuable", 0F) > 0F;
		var ores = BindweedOres.matching(entry -> (requested == null || requested.equals(entry.getKey()))
			&& rules.knows(entry.getKey(), entry.getValue()));
		var discovery = new BindweedSearch(player.level(), player.position().add(0, 0.5, 0), rules.searchRadius(ctx), ores, preferValuable);
		var search = PathCrawler.search(player.level(), player.blockPosition(), rules.pathLimit(ctx),
			discovery::endpoints, Endpoint::routePriority, Endpoint::exposed);
		if (search.busy()) {
			waitSign(player);
			return EffectResult.refused();
		}

		PathCrawler.Route<Endpoint> route = search.route();
		if (route == null) {
			// A search without a usable trail is a separate, smaller charge.
			int emptyPrice = (basePrice + 3) / 4 * 100;
			if (!ManaService.spend(player, emptyPrice, POWER)) return shortfall(player, emptyPrice);
			showFeedback(player, SignIds.BINDWEED_EMPTY);
			return EffectResult.success();
		}

		Endpoint target = route.target();
		int searchCost = rules.searchPrice(ctx, target.vein().kind(), multiplier) * 100;
		double roadRate = rules.drain(ctx);
		int required = searchCost + (int) Math.ceil((player.isCreative() ? 0 : roadRate) * multiplier * 100 * WALK_MARGIN * route.length() / WALK_SPEED);
		if (ManaService.centi(player) < required || !ManaService.spend(player, searchCost, POWER)) return shortfall(player, required);
		Session created = new Session(ctx, route, player.level().getServer().getTickCount(), roadRate);
		stopDigging(player);
		VeldarAttachments.runtime(player).bindweed(created);
		ACTIVE.add(player);
		forecast(player, created, LIFETIME, roadRate * multiplier);
		clearFeedback(player, null);
		SignService.set(player, SignIds.BINDWEED, LIFETIME, LIFETIME, blocks(oreDistance(player, target)));
		chime(player, player.blockPosition(), false);
		created.visual.publish(player.position(), 0, LIFETIME, 0);
		return EffectResult.pending();
	}

	private static void tick(MinecraftServer server) {
		int now = server.getTickCount();
		DIGGING.entrySet().removeIf(entry -> {
			BindweedVisual visual = entry.getValue();
			if (!visual.belongsTo(server) || visual.tickDigging(entry.getKey(), now)) return false;
			visual.finish(0);
			return true;
		});
		if (ACTIVE.isEmpty()) return;
		for (ServerPlayer player : Set.copyOf(ACTIVE)) {
			Session road = session(player);
			if (road == null || road.level.getServer() != server) continue;
			int elapsed = now - road.started;
			if (elapsed >= PERIOD && elapsed % PERIOD == 0) pass(player, road, now);
		}
	}

	private static void pass(ServerPlayer player, Session road, int now) {
		if (player.level() != road.level || !player.isAlive() || player.isSpectator()) {
			clear(player);
			return;
		}
		Endpoint target = road.route.target();
		boolean brokeMarkedWall = road.brokeMarkedWall;
		road.brokeMarkedWall = false;
		Identifier end = outcome(player, road, now, target);
		if (end != null) {
			boolean reached = end.equals(SignIds.BINDWEED_ARRIVED) || end.equals(SignIds.BINDWEED_WALL);
			// An actual break by this caster can end the road before the arrival check.
			boolean openedWall = brokeMarkedWall && end.equals(SignIds.BINDWEED_STOPPED);
			finish(player, reached ? FEEDBACK_TICKS : 0, openedWall);
			showFeedback(player, end, end.equals(SignIds.BINDWEED_WALL) ? blocks(wallDistance(target)) : Sign.NO_NUMBER);
			return;
		}
		double rate = player.isCreative() ? 0 : road.baseDrain * multiplier(road.context);
		double due = road.drainRemainder + rate * 50;
		int cost = (int) Math.floor(due + 1.0E-9);
		road.drainRemainder = due - cost;
		if (!ManaService.drain(player, POWER, cost)) {
			finish(player, 0);
			refusalSign(player, (cost + 99) / 100);
			return;
		}

		SignService.number(player, SignIds.BINDWEED, blocks(oreDistance(player, target)));
		int elapsed = now - road.started;
		forecast(player, road, LIFETIME - elapsed, rate);
		road.visual.publish(player.position(), elapsed, LIFETIME - elapsed, road.nextCell);
	}

	private static @Nullable Identifier outcome(ServerPlayer player, Session road, int now, Endpoint target) {
		if (now - road.started >= LIFETIME) return SignIds.BINDWEED_STOPPED;
		if (player.position().distanceToSqr(road.origin) > MAX_WANDER * MAX_WANDER) return SignIds.BINDWEED_STOPPED;
		if (!road.level.getWorldBorder().isWithinBounds(target.vein().pos())) return SignIds.BINDWEED_STOPPED;

		BlockState ore = PathCrawler.loadedBlock(road.level, target.vein().pos());
		if (ore == null) return SignIds.BINDWEED_STOPPED;
		if (!target.vein().kind().matches(ore)) return SignIds.BINDWEED_EMPTY;
		if (!routeOpen(road, target)) return SignIds.BINDWEED_STOPPED;

		double distance = endpointDistance(player, target);
		if (distance <= (target.exposed() ? ARRIVAL : WALL_ARRIVAL) && seesFace(player, target)) {
			chime(player, target.face(), true);
			if (target.exposed()) return SignIds.BINDWEED_ARRIVED;
			return SignIds.BINDWEED_WALL;
		}
		int previous = road.nextCell;
		advance(road, player.blockPosition());
		if (road.nextCell > previous || road.progressDistance - distance >= 2.0) {
			road.progressDistance = distance;
			road.lastProgress = now;
		}
		if (now - road.lastProgress >= IDLE_LIMIT) return SignIds.BINDWEED_STOPPED;

		if (player.getMainHandItem().is(ItemTags.PICKAXES) || player.getMainHandItem().is(road.pickaxe)
			|| player.getOffhandItem().is(ItemTags.PICKAXES) || player.getOffhandItem().is(road.pickaxe)) {
			road.lastPickaxe = now;
		}
		return now - road.lastPickaxe > NO_PICKAXE_LIMIT ? SignIds.BINDWEED_STOPPED : null;
	}

	private static boolean routeOpen(Session road, Endpoint target) {
		if (!PathCrawler.isAir(road.level, target.air())) return false;
		if (!target.exposed()) {
			BlockPos wall = target.face();
			BlockState state = PathCrawler.loadedBlock(road.level, wall);
			Direction face = Direction.getNearest(target.air().subtract(wall), Direction.NORTH);
			if (state == null || !state.isFaceSturdy(EmptyBlockGetter.INSTANCE, wall, face)) return false;
		}
		var cells = road.route.cells();
		for (int index = 0; index < cells.size(); index++) {
			BlockPos cell = cells.get(index);
			if (!PathCrawler.standable(road.level, cell)) return false;
			if (index > 0 && !PathCrawler.clearsStep(road.level, cells.get(index - 1), cell)) return false;
		}
		return true;
	}

	private static boolean seesFace(ServerPlayer player, Endpoint target) {
		return BlockGetter.traverseBlocks(player.getEyePosition(), faceSurface(target), player.level(), (level, cell) -> {
			if (cell.equals(target.face())) return Boolean.TRUE;
			return PathCrawler.isAir(level, cell) ? null : Boolean.FALSE;
		}, level -> Boolean.FALSE);
	}

	private static Vec3 faceSurface(Endpoint target) {
		BlockPos face = target.face();
		BlockPos normal = target.air().subtract(face);
		return Vec3.atCenterOf(face).add(normal.getX() * 0.49, normal.getY() * 0.49, normal.getZ() * 0.49);
	}

	private static double endpointDistance(ServerPlayer player, Endpoint target) {
		if (target.exposed()) return player.position().distanceTo(Vec3.atCenterOf(target.face()));
		return player.getBoundingBox().getCenter().distanceTo(faceSurface(target));
	}

	private static double oreDistance(ServerPlayer player, Endpoint target) {
		return player.position().distanceTo(Vec3.atCenterOf(target.vein().pos()));
	}

	private static double wallDistance(Endpoint target) {
		return Vec3.atCenterOf(target.face()).distanceTo(Vec3.atCenterOf(target.vein().pos()));
	}

	private static int blocks(double distance) {
		return (int) Math.ceil(distance);
	}

	private static void advance(Session road, BlockPos player) {
		var cells = road.route.cells();
		for (int index = cells.size() - 1; index > road.nextCell; index--) {
			if (cells.get(index).equals(player)) {
				road.nextCell = index;
				return;
			}
		}
	}

	private static double multiplier(PowerContext ctx) {
		double value = ManaHooks.costMultiplier(ctx.player(), ctx.grant());
		return Double.isFinite(value) ? Math.clamp(value, 0, 10) : 1;
	}

	private static EffectResult shortfall(ServerPlayer player, int centi) {
		refusalSign(player, (centi + 99) / 100);
		return EffectResult.refused(Notice.cue(Cue.NOT_ENOUGH));
	}

	public static void refusalSign(ServerPlayer player, int price) {
		showFeedback(player, SignIds.BINDWEED_REFUSED, price);
	}

	private static void showFeedback(ServerPlayer player, Identifier sign) {
		showFeedback(player, sign, Sign.NO_NUMBER);
	}

	private static void showFeedback(ServerPlayer player, Identifier sign, int number) {
		clearFeedback(player, sign);
		SignService.set(player, sign, FEEDBACK_TICKS, FEEDBACK_TICKS, number);
	}

	private static void clearFeedback(ServerPlayer player, @Nullable Identifier keep) {
		for (Identifier sign : SignIds.BINDWEED_FEEDBACK) {
			if (!sign.equals(keep)) SignService.remove(player, sign);
		}
	}

	private static void leaveLevel(ServerPlayer player) {
		clear(player);
		forgetViewer(player);
	}

	private static void forgetViewer(ServerPlayer player) {
		for (ServerPlayer caster : ACTIVE) {
			Session road = session(caster);
			if (road != null) road.visual.forget(player);
		}
		for (BindweedVisual visual : DIGGING.values()) visual.forget(player);
	}

	private static void stopDigging(ServerPlayer player) {
		BindweedVisual visual = DIGGING.remove(player);
		if (visual != null) visual.finish(0);
	}

	private static void clear(ServerPlayer player) {
		finish(player, 0);
		stopDigging(player);
		clearFeedback(player, null);
	}

	private static boolean finish(ServerPlayer player, int markerTicks) {
		return finish(player, markerTicks, false);
	}

	private static boolean finish(ServerPlayer player, int markerTicks, boolean openedWall) {
		Session road = session(player);
		if (road == null) return false;
		VeldarAttachments.runtime(player).bindweed(null);
		ACTIVE.remove(player);
		if ((markerTicks > 0 || openedWall) && road.visual.beginDigging(road.level.getServer().getTickCount(), openedWall)) {
			DIGGING.put(player, road.visual);
		} else {
			road.visual.finish(markerTicks);
		}
		CooldownService.start(road.context);
		SignService.remove(player, SignIds.BINDWEED);
		BindweedRoadPayload.send(player, 0);
		return true;
	}

	private static void forecast(ServerPlayer player, Session road, int ticksLeft, double rate) {
		int cost = player.isCreative() ? 0
			: (int) Math.floor(road.drainRemainder + Math.min(20, ticksLeft / PERIOD) * rate * 50 + 1.0E-9);
		if (cost != road.forecast) {
			road.forecast = cost;
			BindweedRoadPayload.send(player, cost);
		}
	}

	private static void chime(ServerPlayer player, BlockPos at, boolean arriving) {
		player.level().playSound(null, at, SoundEvents.NOTE_BLOCK_BELL.value(), SoundSource.PLAYERS, 0.65F, arriving ? 1.35F : 1.10F);
		player.level().playSound(null, at, SoundEvents.COPPER_BULB_TURN_ON, SoundSource.PLAYERS, 0.45F, 1.2F);
	}

}
