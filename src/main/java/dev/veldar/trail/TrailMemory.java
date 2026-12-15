package dev.veldar.trail;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.DoubleSupplier;
import java.util.function.Predicate;
import java.util.function.ToLongFunction;

import org.jspecify.annotations.Nullable;

import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;

import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;

import dev.veldar.Veldar;
import dev.veldar.power.table.PowerRules;
import dev.veldar.power.table.PowerTables;
import dev.veldar.scheduler.VeldarScheduler;

/**
 * Trail memory, the shared node for the short marks of the powers (docs/MASTER_POWERS.md «Следы в мире», docs/dev/powers/
 * starfall.md «Common»): the Падучие of Звездопад now, the smoke of Дымокур, the Вешки and the roads later. A mark is a
 * point in server memory (Mark): not a block, not an entity, never written to disk, so a crash erases them all and so does
 * the end of a run (SERVER_STOPPED, with SERVER_STARTING as the fallback). It lives its own time through a /reload, its
 * owner's leaving, death or taking the boots off: nothing here looks at the owner after the mark is placed.
 * <p>
 * <b>Limits.</b> 64 marks per player and 256 per server (marks.per_player, marks.per_server of power_rules.json). A mark
 * that goes over a limit makes the oldest one of that scope fade: the oldest of the player's own marks, then the oldest
 * of the whole server (decision to review: the server cap can take another player's mark). The caps of a single power
 * (3 ordinary Падучие) are the power's own business: it asks marksOf and fades what it must before it places.
 * <p>
 * <b>Cost.</b> No work per tick: the clock is read when a mark is looked at, and the sweep of the dead and the particles
 * run in one pass every 10 ticks (DRAW_PERIOD). The marks sit in a map by level and chunk, so a lookup near a point
 * (nearest, which the Падучая asks for every falling player every tick) touches only the chunks it can reach and is a plain
 * hash read when there is nothing near. Particles go to the players of the same level within DRAW_RADIUS of the mark
 * (32 blocks by default); when more than marks.crowd players are within that radius the painter is
 * told to thin its density.
 * <p>
 * How a mark looks is its power's painter (painter). The clock is the server tick counter, like the combat clock (a seam for
 * tests). Server thread only.
 */
public final class TrailMemory {
	public static final int DRAW_PERIOD = 10;
	// The reach of ServerLevel.sendParticles without the override flag
	public static final double DRAW_RADIUS = 32.0;

	/** Draws one mark for the players near it; crowded asks for a thinner picture (more than marks.crowd viewers). */
	@FunctionalInterface
	public interface Painter {
		void paint(ServerLevel level, Mark mark, boolean crowded);
	}

	private record Drawing(DoubleSupplier radius, Painter painter, boolean decoration) {
	}

	// Every mark by id, oldest first (insertion order is age order: ids only grow)
	private static final Map<Long, Mark> ALL = new LinkedHashMap<>();
	private static final Map<UUID, Map<Long, Mark>> BY_OWNER = new HashMap<>();
	// Level -> chunk -> marks standing in it
	private static final Map<ResourceKey<Level>, Map<Long, List<Mark>>> CELLS = new HashMap<>();
	private static final Map<Identifier, Drawing> PAINTERS = new HashMap<>();
	private static long nextId = 1;
	private static volatile ToLongFunction<MinecraftServer> clock = MinecraftServer::getTickCount;

	private TrailMemory() {
	}

	public static void init() {
		VeldarScheduler.every(DRAW_PERIOD, "trail", TrailMemory::pass);
		ServerLifecycleEvents.SERVER_STOPPED.register(TrailMemory::onServerStopped);
		ServerLifecycleEvents.SERVER_STARTING.register(TrailMemory::onServerStarting);
	}

	// Replaces the clock (the server tick counter by default), for tests; returns the one that was there
	public static ToLongFunction<MinecraftServer> setClock(@Nullable ToLongFunction<MinecraftServer> replacement) {
		ToLongFunction<MinecraftServer> before = clock;
		clock = replacement != null ? replacement : MinecraftServer::getTickCount;
		return before;
	}

	public static long now(MinecraftServer server) {
		return clock.applyAsLong(server);
	}

	// How the marks of this power are drawn; a power with no painter has invisible marks, and null takes the painter away.
	// Returns the one replaced
	public static @Nullable Painter painter(Identifier power, @Nullable Painter painter) {
		Drawing old = painter == null ? PAINTERS.remove(power) : PAINTERS.put(power, new Drawing(() -> DRAW_RADIUS, painter, false));
		return old == null ? null : old.painter();
	}

	/** Registers visual-only marks. They give way to marks that affect play when the budget is full. */
	public static void decorator(Identifier power, DoubleSupplier radius, Painter painter) {
		PAINTERS.put(power, new Drawing(radius, painter, true));
	}

	// ----- Placing and removing

	/**
	 * Places a mark that lives lifetime ticks (at least one) and makes room for it: if the owner now has more than
	 * marks.per_player marks a visual mark fades first, then the oldest remaining mark. The server cap uses the same order.
	 * Marks that ran out and were not swept yet do not count against the limits.
	 */
	public static Mark place(ServerLevel level, UUID owner, Identifier power, String kind, Vec3 pos, int lifetime) {
		long now = now(level.getServer());
		sweep(now);
		return insert(level, owner, power, kind, pos, lifetime, now);
	}

	/** Places a visual mark only if it can fit without displacing a functional mark. */
	public static @Nullable Mark decorate(ServerLevel level, UUID owner, Identifier power, String kind, Vec3 pos, int lifetime) {
		long now = now(level.getServer());
		sweep(now);
		PowerRules rules = PowerTables.server().rules();
		Map<Long, Mark> mine = BY_OWNER.get(owner);
		if (fullOfFunctionalMarks(mine, rules.marksPerPlayer()) || fullOfFunctionalMarks(ALL, rules.marksPerServer())) return null;
		return insert(level, owner, power, kind, pos, lifetime, now);
	}

	private static boolean fullOfFunctionalMarks(@Nullable Map<Long, Mark> marks, int limit) {
		if (marks == null || marks.size() < limit) return false;
		int functional = 0;
		for (Mark mark : marks.values()) {
			if (!decoration(mark) && ++functional >= limit) return true;
		}
		return false;
	}

	private static Mark insert(ServerLevel level, UUID owner, Identifier power, String kind, Vec3 pos, int lifetime, long now) {
		Mark mark = new Mark(nextId++, owner, power, kind, level.dimension(), pos, now, now + Math.max(1, lifetime));
		ALL.put(mark.id(), mark);
		BY_OWNER.computeIfAbsent(owner, id -> new LinkedHashMap<>()).put(mark.id(), mark);
		CELLS.computeIfAbsent(mark.level(), key -> new HashMap<>()).computeIfAbsent(cell(pos.x, pos.z), key -> new ArrayList<>()).add(mark);
		PowerRules rules = PowerTables.server().rules();
		Map<Long, Mark> mine = BY_OWNER.get(owner);
		while (mine.size() > rules.marksPerPlayer()) remove(firstToFade(mine));
		while (ALL.size() > rules.marksPerServer()) remove(firstToFade(ALL));
		return mark;
	}

	private static Mark firstToFade(Map<Long, Mark> marks) {
		for (Mark mark : marks.values()) {
			if (decoration(mark)) return mark;
		}
		return marks.values().iterator().next();
	}

	private static boolean decoration(Mark mark) {
		Drawing drawing = PAINTERS.get(mark.power());
		return drawing != null && drawing.decoration();
	}

	/** Makes the mark fade now; false when it was not there (already faded or swept). */
	public static boolean fade(Mark mark) {
		return remove(mark);
	}

	private static boolean remove(Mark mark) {
		if (ALL.remove(mark.id()) == null) return false;
		Map<Long, Mark> mine = BY_OWNER.get(mark.owner());
		if (mine != null) {
			mine.remove(mark.id());
			if (mine.isEmpty()) BY_OWNER.remove(mark.owner());
		}
		Map<Long, List<Mark>> cells = CELLS.get(mark.level());
		if (cells != null) {
			long cell = cell(mark.pos().x, mark.pos().z);
			List<Mark> inCell = cells.get(cell);
			if (inCell != null) {
				inCell.remove(mark);
				if (inCell.isEmpty()) cells.remove(cell);
			}
			if (cells.isEmpty()) CELLS.remove(mark.level());
		}
		return true;
	}

	// Drops every mark that ran out by now
	private static void sweep(long now) {
		for (Mark mark : new ArrayList<>(ALL.values())) {
			if (!mark.alive(now)) remove(mark);
		}
	}

	// ----- Looking

	/** Every live mark of the owner, oldest first. */
	public static List<Mark> marksOf(MinecraftServer server, UUID owner) {
		Map<Long, Mark> mine = BY_OWNER.get(owner);
		if (mine == null) return List.of();
		long now = now(server);
		return mine.values().stream().filter(mark -> mark.alive(now)).toList();
	}

	/** Every live mark of the server, oldest first. */
	public static List<Mark> all(MinecraftServer server) {
		long now = now(server);
		return ALL.values().stream().filter(mark -> mark.alive(now)).toList();
	}

	public static boolean isEmpty() {
		return ALL.isEmpty();
	}

	/**
	 * The live mark nearest to (x, z) among those that pass the filter, within radius blocks across (the horizontal
	 * distance from the mark's point) and whose height over the given y is between minDy and maxDy (mark y minus y). Only the
	 * chunks the radius can reach are read. Null when none.
	 */
	public static @Nullable Mark nearest(ServerLevel level, double x, double y, double z, double radius, double minDy, double maxDy, Predicate<Mark> filter) {
		if (ALL.isEmpty()) return null;
		Map<Long, List<Mark>> cells = CELLS.get(level.dimension());
		if (cells == null) return null;
		long now = now(level.getServer());
		Mark best = null;
		double bestDistance = radius * radius;
		int minCx = Mth.floor(x - radius) >> 4;
		int maxCx = Mth.floor(x + radius) >> 4;
		int minCz = Mth.floor(z - radius) >> 4;
		int maxCz = Mth.floor(z + radius) >> 4;
		for (int cx = minCx; cx <= maxCx; cx++) {
			for (int cz = minCz; cz <= maxCz; cz++) {
				List<Mark> inCell = cells.get(ChunkPos.pack(cx, cz));
				if (inCell == null) continue;
				for (Mark mark : inCell) {
					if (!mark.alive(now)) continue;
					double dy = mark.pos().y - y;
					if (dy < minDy || dy > maxDy) continue;
					double dx = mark.pos().x - x;
					double dz = mark.pos().z - z;
					double distance = dx * dx + dz * dz;
					if (distance <= bestDistance && filter.test(mark)) {
						best = mark;
						bestDistance = distance;
					}
				}
			}
		}
		return best;
	}

	private static long cell(double x, double z) {
		return ChunkPos.pack(Mth.floor(x) >> 4, Mth.floor(z) >> 4);
	}

	// ----- The pass: sweep the dead, draw the living

	/** The scheduled pass (every DRAW_PERIOD ticks): sweeps the dead, draws the living. */
	public static void pass(MinecraftServer server) {
		if (ALL.isEmpty()) return;
		sweep(now(server));
		if (ALL.isEmpty() || PAINTERS.isEmpty()) return;
		int crowd = PowerTables.server().rules().marksCrowd();
		Map<Identifier, Double> ranges = new HashMap<>();
		Map<ResourceKey<Level>, List<ServerPlayer>> players = new HashMap<>();
		for (Mark mark : List.copyOf(ALL.values())) {
			Drawing drawing = PAINTERS.get(mark.power());
			if (drawing == null) continue;
			double reach = ranges.computeIfAbsent(mark.power(), id -> {
				double radius = drawing.radius().getAsDouble();
				return radius * radius;
			});
			ServerLevel level = server.getLevel(mark.level());
			if (level == null) continue;
			List<ServerPlayer> there = players.computeIfAbsent(mark.level(), key -> level.players());
			int viewers = 0;
			for (ServerPlayer player : there) {
				if (player.distanceToSqr(mark.pos()) <= reach) viewers++;
			}
			if (viewers == 0) continue;
			try {
				drawing.painter().paint(level, mark, viewers > crowd);
			} catch (RuntimeException e) {
				Veldar.LOGGER.error("[Veldar] метка {} ({}) не нарисовалась", mark.id(), mark.power(), e);
			}
		}
	}

	// ----- The end of a run, and the seams of the tests

	// Registered on SERVER_STOPPED: nothing of this run survives into the next
	public static void onServerStopped(MinecraftServer server) {
		if (!ALL.isEmpty()) Veldar.LOGGER.info("[Veldar] метки забыты: сервер остановлен ({})", ALL.size());
		clear();
	}

	// The fallback if stopServer threw before its end: a server starts with no marks
	public static void onServerStarting(MinecraftServer server) {
		clear();
	}

	/** Forgets every mark (the server stops or starts; tests). */
	public static void clear() {
		ALL.clear();
		BY_OWNER.clear();
		CELLS.clear();
	}

	// Tests only: the whole store, to put back with restore after a step that fills or clears it
	public static List<Mark> snapshot() {
		return List.copyOf(ALL.values());
	}

	public static void restore(List<Mark> saved) {
		clear();
		for (Mark mark : saved) {
			ALL.put(mark.id(), mark);
			BY_OWNER.computeIfAbsent(mark.owner(), id -> new LinkedHashMap<>()).put(mark.id(), mark);
			CELLS.computeIfAbsent(mark.level(), key -> new HashMap<>()).computeIfAbsent(cell(mark.pos().x, mark.pos().z), key -> new ArrayList<>()).add(mark);
			nextId = Math.max(nextId, mark.id() + 1);
		}
	}

	// How many marks the store holds, the dead not yet swept included (tests)
	public static int size() {
		return ALL.size();
	}
}
