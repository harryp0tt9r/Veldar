package dev.veldar.petrel;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;

import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.DustParticleOptions;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;

import net.fabricmc.fabric.api.event.Event;
import net.fabricmc.fabric.api.event.EventFactory;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;

import dev.veldar.Veldar;
import dev.veldar.artifact.ArtifactData;
import dev.veldar.artifact.Artifacts;
import dev.veldar.combat.CombatClock;
import dev.veldar.patrol.Wicket;
import dev.veldar.power.EffectResult;
import dev.veldar.power.Notice;
import dev.veldar.power.PowerContext;
import dev.veldar.power.PowerDef;
import dev.veldar.power.PowerEffect;
import dev.veldar.power.PowerEffects;
import dev.veldar.power.Powers;
import dev.veldar.scheduler.VeldarScheduler;
import dev.veldar.sign.Sign;
import dev.veldar.sign.SignService;
import dev.veldar.text.Cues.Cue;
import dev.veldar.trail.Mark;
import dev.veldar.trail.TrailMemory;

/**
 * Вешки. Recent on-foot cells and shared roads live in server memory. The persistent RouteData counts still belong to
 * the leggings. The gameplay index is independent of TrailMemory, whose shared particle budget can evict decorations.
 */
public final class Waymarks {
	public static final Identifier POWER = Veldar.id("waymarks");
	private static final int MAX_RECENT = 250;
	private static final int NOISE_RADIUS = 48;
	private static final String POST = "post";
	private static final String GROUND = "ground";
	private static final DustParticleOptions PALE_DUST = new DustParticleOptions(BeatenPath.DUST, 0.9F);
	private static final Map<UUID, Recent> RECENT = new HashMap<>();
	private static final Map<UUID, Road> ROADS = new HashMap<>();
	private static final Map<UUID, Ride> RIDERS = new HashMap<>();
	private static final Map<ResourceKey<Level>, Long2ObjectOpenHashMap<List<Road>>> CELLS = new HashMap<>();

	@FunctionalInterface
	public interface HornNoise {
		void sound(ServerPlayer caster, Vec3 origin, int radius);
	}

	/** Ищейка uses the caster's location for the noise, even though the audible horn is at the start of the road. */
	public static final Event<HornNoise> HORN_NOISE = EventFactory.createArrayBacked(HornNoise.class, listeners -> (caster, origin, radius) -> {
		for (HornNoise listener : listeners) listener.sound(caster, origin, radius);
	});

	private record Cell(ResourceKey<Level> level, long position) {
	}

	private record Recent(UUID instance, LinkedHashSet<Cell> cells) {
	}

	private record Road(UUID owner, ResourceKey<Level> level, List<Long> cells, List<Mark> marks, long end, int duration,
			double bonus, double cap, int exitRamp) {
	}

	private record Ride(Road road, long leftAt) {
	}

	private Waymarks() {
	}

	public static void init() {
		PowerEffects.register(POWER, new PowerEffect() {
			@Override
			public EffectResult apply(PowerContext ctx) {
				return press(ctx);
			}

			@Override
			public boolean showsPressSign() {
				return true;
			}
		});
		TrailMemory.decorator(POWER, Waymarks::viewRadius, Waymarks::paint);
		VeldarScheduler.every(BeatenPath.PERIOD, "waymarks", Waymarks::expire);
		ServerLifecycleEvents.SERVER_STARTING.register(server -> clear());
		ServerLifecycleEvents.SERVER_STOPPED.register(server -> clear());
	}

	/** A cell entered on foot, including visits that hit the persistent count's ten-second gate. */
	static void entered(ServerPlayer player, UUID instance, ResourceKey<Level> level, long position) {
		Recent recent = RECENT.get(player.getUUID());
		if (recent == null || !recent.instance().equals(instance)) {
			recent = new Recent(instance, new LinkedHashSet<>());
			RECENT.put(player.getUUID(), recent);
		}
		Cell cell = new Cell(level, position);
		recent.cells().remove(cell);
		recent.cells().add(cell);
		if (recent.cells().size() > MAX_RECENT) recent.cells().removeFirst();
	}

	static void forgetWalk(ServerPlayer player) {
		RECENT.remove(player.getUUID());
	}

	private static EffectResult press(PowerContext ctx) {
		ServerPlayer player = ctx.player();
		ArtifactData artifact = Artifacts.data(ctx.stack());
		Recent recent = RECENT.get(player.getUUID());
		if (artifact == null || recent == null || !recent.instance().equals(artifact.instance())) return refuse();

		ServerLevel level = player.level();
		ResourceKey<Level> dimension = level.dimension();
		PowerDef def = ctx.power();
		int maxCells = Math.clamp(Math.round(def.param("cells", MAX_RECENT)), 1, MAX_RECENT);
		int minCells = Math.clamp(Math.round(def.param("min_cells", 24)), 1, MAX_RECENT);
		List<Long> path = new ArrayList<>();
		for (Cell cell : recent.cells()) {
			if (dimension.equals(cell.level())) path.add(cell.position());
		}
		path = List.copyOf(path.subList(Math.max(0, path.size() - maxCells), path.size()));
		if (path.size() < minCells) return refuse();

		int duration = Math.max(1, Math.round(def.param("duration_ticks", 24_000)));
		int spacing = Math.max(1, Math.round(def.param("marker_spacing", 8)));
		double bonus = exact(def, "bonus", 0.25F);
		double cap = exact(def, "stack_cap", 0.40F);
		UUID owner = player.getUUID();
		removeRoad(owner);
		List<Mark> marks = decorate(level, owner, path, duration, spacing);
		int exitRamp = Math.max(0, Math.round(def.param("exit_ramp_ticks", 20)));
		Road road = new Road(owner, dimension, path, marks, now(level.getServer()) + duration, duration, bonus, cap, exitRamp);
		ROADS.put(owner, road);
		Long2ObjectOpenHashMap<List<Road>> cells = CELLS.computeIfAbsent(dimension, ignored -> new Long2ObjectOpenHashMap<>());
		for (long cell : path) cells.computeIfAbsent(cell, ignored -> new ArrayList<>()).add(road);

		int giveAway = Math.max(0, Math.round(def.param("give_away_ticks", 400)));
		if (giveAway > 0) BeatenPath.giveAway(player, BeatenPath.now(level.getServer()) + giveAway);
		else BeatenPath.refreshSpeed(player);
		Vec3 start = surface(path.getFirst());
		level.playSound(null, start.x, start.y, start.z, SoundEvents.GOAT_HORN_SOUND_VARIANTS.getFirst().value(),
			SoundSource.PLAYERS, Math.max(0F, def.param("horn_volume", 3F)), 1F);
		if (!player.isSleeping() && !Wicket.wicketActive(owner)) {
			try {
				HORN_NOISE.invoker().sound(player, player.position(), NOISE_RADIUS);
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

	private static void expire(MinecraftServer server) {
		if (ROADS.isEmpty()) return;
		long now = now(server);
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
		RECENT.clear();
	}

	static void clearRider(ServerPlayer player) {
		RIDERS.remove(player.getUUID());
		SignService.remove(player, POWER);
	}

	/** Samples the actual block supporting the player, with a single dimension and cell lookup. */
	static double combine(ServerPlayer player, double personal) {
		if (ROADS.isEmpty() && RIDERS.isEmpty()) return personal;
		UUID id = player.getUUID();
		if (BeatenPath.offFoot(player) || CombatClock.inCombat(player)) {
			clearRider(player);
			return personal;
		}
		long now = now(player.level().getServer());
		Road road = roadAt(player, now);
		Ride ride = RIDERS.get(id);
		if (road != null) {
			if (ride == null || ride.road() != road || ride.leftAt() >= 0) RIDERS.put(id, new Ride(road, -1));
			SignService.set(player, POWER, road.duration(), (int) (road.end() - now), Sign.NO_NUMBER);
			return stack(personal, road.bonus(), road.cap());
		}
		if (ride == null) return personal;
		road = ride.road();
		if (!road.level().equals(player.level().dimension()) || road.end() <= now || ROADS.get(road.owner()) != road
			|| road.exitRamp() == 0) {
			clearRider(player);
			return personal;
		}
		if (ride.leftAt() < 0) {
			SignService.remove(player, POWER);
			ride = new Ride(road, now);
			RIDERS.put(id, ride);
		}
		double fraction = (double) (now - ride.leftAt() + BeatenPath.PERIOD) / road.exitRamp();
		if (fraction >= 1.0) {
			clearRider(player);
			return personal;
		}
		return stack(personal, road.bonus() * (1.0 - fraction), road.cap());
	}

	private static double stack(double personal, double shared, double cap) {
		return Math.max(personal, Math.min(cap, Math.max(personal, shared) + Math.min(personal, shared) / 2.0));
	}

	private static @Nullable Road roadAt(ServerPlayer player, long now) {
		Long2ObjectOpenHashMap<List<Road>> index = CELLS.get(player.level().dimension());
		if (index == null || !player.onGround()) return null;
		List<Road> roads = index.get(footCell(player).asLong());
		if (roads == null) return null;
		Road best = null;
		for (Road road : roads) {
			if (road.end() <= now) continue;
			if (best == null || road.bonus() > best.bonus() || (road.bonus() == best.bonus() && road.end() > best.end())) best = road;
		}
		return best;
	}

	// A server teleport can leave Minecraft's supporting block cached until a fresh ground movement is accepted.
	static BlockPos footCell(ServerPlayer player) {
		BlockPos support = player.getOnPos();
		var feet = player.getBoundingBox();
		if (feet.maxX > support.getX() && feet.minX < support.getX() + 1
			&& feet.maxZ > support.getZ() && feet.minZ < support.getZ() + 1
			&& feet.minY >= support.getY() && feet.minY <= support.getY() + 1.5) return support;
		return BlockPos.containing(player.getX(), player.getY() - 1.0E-5, player.getZ());
	}

	private static List<Mark> decorate(ServerLevel level, UUID owner, List<Long> path, int duration, int spacing) {
		List<Mark> marks = new ArrayList<>();
		for (int i = 0; i < path.size(); i++) {
			int offset = (i + 1) % spacing;
			String kind = offset == 0 ? POST : offset == spacing / 2 ? GROUND : null;
			if (kind == null) continue;
			Mark mark = TrailMemory.decorate(level, owner, POWER, kind, surface(path.get(i)), duration);
			if (mark != null) marks.add(mark);
		}
		return List.copyOf(marks);
	}

	private static Vec3 surface(long cell) {
		return Vec3.atBottomCenterOf(BlockPos.of(cell)).add(0.0, 1.07, 0.0);
	}

	private static double viewRadius() {
		return Math.clamp(Powers.def(POWER).map(def -> (double) def.param("view_radius", 48F)).orElse(48.0), 0.0, 128.0);
	}

	private static void paint(ServerLevel level, Mark mark, boolean crowded) {
		Vec3 at = mark.pos();
		if (!level.hasChunkAt(BlockPos.containing(at))) return;
		double radius = viewRadius();
		for (ServerPlayer viewer : level.players()) {
			if (viewer.distanceToSqr(at) > radius * radius) continue;
			level.sendParticles(viewer, PALE_DUST, true, false, at.x, at.y, at.z, crowded ? 1 : 3, 0.30, 0.03, 0.30, 0.0);
			if (POST.equals(mark.kind())) {
				level.sendParticles(viewer, PALE_DUST, true, false, at.x, at.y + 1.0, at.z,
					crowded ? 3 : 7, 0.035, 0.50, 0.035, 0.0);
			}
		}
	}

	private static double exact(PowerDef def, String key, float fallback) {
		return Math.max(0.0, Double.parseDouble(Float.toString(def.param(key, fallback))));
	}
}
