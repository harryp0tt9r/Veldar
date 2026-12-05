package dev.veldar.serpent;

import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

import org.jspecify.annotations.Nullable;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.particles.DustParticleOptions;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.tags.ItemTags;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;

import net.fabricmc.fabric.api.entity.event.v1.ServerEntityLevelChangeEvents;
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.entity.event.v1.ServerPlayerEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;

import dev.veldar.Veldar;
import dev.veldar.artifact.ArtifactData;
import dev.veldar.artifact.Artifacts;
import dev.veldar.cooldown.CooldownService;
import dev.veldar.data.MasterRegistry;
import dev.veldar.data.VeldarAttachments;
import dev.veldar.mana.ManaHooks;
import dev.veldar.mana.ManaService;
import dev.veldar.mana.PriceQuotes;
import dev.veldar.net.BindweedRoadPayload;
import dev.veldar.path.PathCrawler;
import dev.veldar.power.EffectResult;
import dev.veldar.power.LoadoutService;
import dev.veldar.power.Notice;
import dev.veldar.power.PowerContext;
import dev.veldar.power.PowerEffect;
import dev.veldar.power.PowerEffects;
import dev.veldar.scheduler.VeldarScheduler;
import dev.veldar.sign.Sign;
import dev.veldar.sign.SignIds;
import dev.veldar.sign.SignService;
import dev.veldar.text.Cues.Cue;

/** The Great Serpent's trail to exposed ore. The search is paid up front, and the trail is paid in half-second passes. */
public final class Bindweed {
	public static final Identifier POWER = Veldar.id("bindweed");
	private static final int PERIOD = 10;
	private static final int FEEDBACK_TICKS = 40;
	private static final int LIFETIME = 1200;
	private static final int IDLE_LIMIT = 300;
	private static final int NO_PICKAXE_LIMIT = 100;
	private static final double MAX_WANDER = 64;
	private static final double ARRIVAL = 3.5;
	private static final double WALK_SPEED = 4.3;
	private static final double WALK_MARGIN = 1.2;
	private static final DustParticleOptions PATINA = new DustParticleOptions(VeinHeart.PATINA, 0.9F);
	private static final Set<ServerPlayer> ACTIVE = new LinkedHashSet<>();

	private record Target(BlockPos ore, BlockPos air, BindweedOres.Ore kind) {
	}

	public static final class Session {
		private final PowerContext context;
		private final Item pickaxe;
		private final ServerLevel level;
		private final Vec3 origin;
		private final PathCrawler.Route<Target> route;
		private final int started;
		private final double baseDrain;
		private int lastProgress;
		private int lastPickaxe;
		private double progressDistance;
		private double drainRemainder;
		private int forecast = -1;
		private int nextCell;

		private Session(PowerContext context, PathCrawler.Route<Target> route, int started, double drain) {
			this.context = context;
			this.pickaxe = context.stack().getItem();
			this.level = context.player().level();
			this.origin = context.player().position();
			this.route = route;
			this.started = started;
			this.baseDrain = drain;
			this.lastProgress = started;
			this.lastPickaxe = started;
			this.progressDistance = distance(context.player(), route.target());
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
		ServerLivingEntityEvents.AFTER_DEATH.register((entity, damage) -> {
			if (entity instanceof ServerPlayer player) clear(player);
		});
		ServerPlayerEvents.LEAVE.register(Bindweed::clear);
		ServerPlayerEvents.AFTER_RESPAWN.register((oldPlayer, player, alive) -> clear(oldPlayer));
		ServerEntityLevelChangeEvents.AFTER_PLAYER_CHANGE_LEVEL.register((player, origin, destination) -> clear(player));
		ServerLifecycleEvents.SERVER_STOPPED.register(server -> ACTIVE.removeIf(player -> {
			Session road = session(player);
			if (road == null || road.level.getServer() != server) return false;
			VeldarAttachments.runtime(player).bindweed(null);
			return true;
		}));
	}

	public static boolean active(ServerPlayer player) {
		return session(player) != null;
	}

	private static @Nullable Session session(ServerPlayer player) {
		return VeldarAttachments.runtime(player).bindweed();
	}

	/** X releases the running trail even when the item that started it has left the hand. */
	public static boolean cancel(ServerPlayer player) {
		if (!finish(player)) return false;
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
		PathCrawler.Search<Target> search = PathCrawler.search(player.level(), player.blockPosition(), rules.pathLimit(ctx),
			cell -> oreBeside(player.level(), cell, rules, requested, preferValuable),
			preferValuable ? target -> target.kind().value() : null);
		if (search.busy()) {
			waitSign(player);
			return EffectResult.refused();
		}

		PathCrawler.Route<Target> route = search.route();
		if (route == null) {
			// A search with no open ore is a separate, smaller charge.
			int emptyPrice = (basePrice + 3) / 4 * 100;
			if (!ManaService.spend(player, emptyPrice, POWER)) return shortfall(player, emptyPrice);
			showFeedback(player, SignIds.BINDWEED_EMPTY);
			return EffectResult.success();
		}

		Target target = route.target();
		int searchCost = rules.searchPrice(ctx, target.kind(), multiplier) * 100;
		double roadRate = rules.drain(ctx);
		int required = searchCost + (int) Math.ceil((player.isCreative() ? 0 : roadRate) * multiplier * 100 * WALK_MARGIN * route.length() / WALK_SPEED);
		if (ManaService.centi(player) < required || !ManaService.spend(player, searchCost, POWER)) return shortfall(player, required);
		Session created = new Session(ctx, route, player.level().getServer().getTickCount(), roadRate);
		VeldarAttachments.runtime(player).bindweed(created);
		ACTIVE.add(player);
		forecast(player, created, LIFETIME, roadRate * multiplier);
		clearFeedback(player, null);
		SignService.set(player, SignIds.BINDWEED, LIFETIME, LIFETIME, blocks(created.progressDistance));
		chime(player, player.blockPosition(), false);
		draw(created);
		return EffectResult.pending();
	}

	private static @Nullable Target oreBeside(ServerLevel level, BlockPos cell, Rules rules, @Nullable String request, boolean preferValuable) {
		Target best = null;
		// Both air blocks are traversable; an ore's face must touch one of them along a cardinal direction.
		for (int height = 0; height <= 1; height++) {
			BlockPos air = cell.above(height);
			for (Direction direction : Direction.values()) {
				BlockPos orePos = air.relative(direction);
				BlockState block = PathCrawler.loadedBlock(level, orePos);
				if (block == null || block.isAir()) continue;
				var entry = BindweedOres.at(block);
				if (entry == null || !level.getWorldBorder().isWithinBounds(orePos)) continue;
				String name = entry.getKey();
				BindweedOres.Ore ore = entry.getValue();
				if ((request != null && !name.equals(request)) || !rules.knows(name, ore)) continue;
				Target target = new Target(orePos, air, ore);
				if (!preferValuable) return target;
				if (best == null || ore.value() > best.kind().value()) best = target;
			}
		}
		return best;
	}

	private static void tick(MinecraftServer server) {
		if (ACTIVE.isEmpty()) return;
		int now = server.getTickCount();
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
		Target target = road.route.target();
		Identifier end = outcome(player, road, now, target);
		if (end != null) {
			finish(player);
			showFeedback(player, end);
			return;
		}
		double rate = player.isCreative() ? 0 : road.baseDrain * multiplier(road.context);
		double due = road.drainRemainder + rate * 50;
		int cost = (int) Math.floor(due + 1.0E-9);
		road.drainRemainder = due - cost;
		if (!ManaService.drain(player, POWER, cost)) {
			finish(player);
			PriceQuotes.refusedCenti(player, cost);
			return;
		}

		advance(road, player.blockPosition());
		SignService.number(player, SignIds.BINDWEED, blocks(distance(player, target)));
		forecast(player, road, LIFETIME - (now - road.started), rate);
		draw(road);
	}

	private static @Nullable Identifier outcome(ServerPlayer player, Session road, int now, Target target) {
		if (now - road.started >= LIFETIME) return SignIds.BINDWEED_STOPPED;
		if (player.position().distanceToSqr(road.origin) > MAX_WANDER * MAX_WANDER) return SignIds.BINDWEED_STOPPED;
		if (!road.level.getWorldBorder().isWithinBounds(target.ore())) return SignIds.BINDWEED_STOPPED;

		BlockState ore = PathCrawler.loadedBlock(road.level, target.ore());
		if (ore == null) return SignIds.BINDWEED_STOPPED;
		if (!target.kind().matches(ore)) return SignIds.BINDWEED_EMPTY;
		if (!routeOpen(road, target)) return SignIds.BINDWEED_STOPPED;

		double distance = distance(player, target);
		if (distance <= ARRIVAL && seesOre(player, target)) {
			chime(player, target.ore(), true);
			ring(road.level, target);
			return SignIds.BINDWEED_ARRIVED;
		}
		if (road.progressDistance - distance >= 2.0) {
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

	private static boolean routeOpen(Session road, Target target) {
		if (!PathCrawler.isAir(road.level, target.air())) return false;
		var cells = road.route.cells();
		for (int index = 0; index < cells.size(); index++) {
			BlockPos cell = cells.get(index);
			if (!PathCrawler.standable(road.level, cell)) return false;
			if (index > 0 && !PathCrawler.clearsStep(road.level, cells.get(index - 1), cell)) return false;
		}
		return true;
	}

	private static boolean seesOre(ServerPlayer player, Target target) {
		// This short ray uses only loaded air checks, so a nearby ore behind a wall cannot end the trail.
		return BlockGetter.traverseBlocks(player.getEyePosition(), Vec3.atCenterOf(target.ore()), player.level(), (level, cell) -> {
			if (cell.equals(target.ore())) return Boolean.TRUE;
			return PathCrawler.isAir(level, cell) ? null : Boolean.FALSE;
		}, level -> Boolean.FALSE);
	}

	private static double distance(ServerPlayer player, Target target) {
		return player.position().distanceTo(Vec3.atCenterOf(target.ore()));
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
		clearFeedback(player, null);
		PriceQuotes.refused(player, (centi + 99) / 100);
		return EffectResult.refused(Notice.cue(Cue.NOT_ENOUGH));
	}

	private static void showFeedback(ServerPlayer player, Identifier sign) {
		clearFeedback(player, sign);
		SignService.set(player, sign, FEEDBACK_TICKS, FEEDBACK_TICKS, Sign.NO_NUMBER);
	}

	private static void clearFeedback(ServerPlayer player, @Nullable Identifier keep) {
		for (Identifier sign : SignIds.BINDWEED_FEEDBACK) {
			if (!sign.equals(keep)) SignService.remove(player, sign);
		}
	}

	private static void clear(ServerPlayer player) {
		finish(player);
		clearFeedback(player, null);
	}

	private static boolean finish(ServerPlayer player) {
		Session road = session(player);
		if (road == null) return false;
		VeldarAttachments.runtime(player).bindweed(null);
		ACTIVE.remove(player);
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

	private static void draw(Session road) {
		var cells = road.route.cells();
		int edge = Math.min(cells.size(), road.nextCell + (int) Math.ceil(2 * WALK_SPEED));
		for (int index = road.nextCell; index < edge; index++) {
			Vec3 at = Vec3.atBottomCenterOf(cells.get(index));
			road.level.sendParticles(PATINA, at.x, at.y + 0.25, at.z, 3, 0.13, 0.06, 0.13, 0.0);
		}
		ring(road.level, road.route.target());
	}

	private static void ring(ServerLevel level, Target target) {
		BlockPos ore = target.ore();
		BlockPos air = target.air();
		int dx = air.getX() - ore.getX();
		int dy = air.getY() - ore.getY();
		int dz = air.getZ() - ore.getZ();
		Vec3 center = Vec3.atCenterOf(ore).add(dx * 0.54, dy * 0.54, dz * 0.54);
		for (int dot = 0; dot < 8; dot++) {
			double angle = dot * Math.PI / 4;
			double along = Math.cos(angle) * 0.33;
			double across = Math.sin(angle) * 0.33;
			double x = center.x + (dx != 0 ? 0 : along);
			double y = center.y + (dy != 0 ? 0 : dx != 0 ? along : across);
			double z = center.z + (dz != 0 ? 0 : across);
			level.sendParticles(PATINA, x, y, z, 1, 0, 0, 0, 0);
		}
	}
}
