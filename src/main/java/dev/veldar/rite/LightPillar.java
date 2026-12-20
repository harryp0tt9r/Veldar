package dev.veldar.rite;

import java.util.ArrayList;
import java.util.List;
import java.util.function.ToLongFunction;

import org.jspecify.annotations.Nullable;

import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;

import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;

import dev.veldar.fx.Mote;
import dev.veldar.scheduler.VeldarScheduler;

/**
 * The light pillar of a finished rite (docs/MANA_CORE.md, «Обряды Эфира»): for about three seconds a column of dust in the
 * colours of the five crystals (Яхонт red, Змеевик green, Хрусталь clear, Морион smoky black, Янтарь honey) climbs in a
 * slow spiral over the centre of the structure, with white sparks at its head, seen by everyone who is near. Server memory
 * only; a stop of the server ends it. The clock is the server tick counter (a seam for tests).
 */
public final class LightPillar {
	// The dust colours of the five crystals, in the order of the docs' table
	public static final int[] COLORS = {0xD2362B, 0x4BAE55, 0xEAF6FF, 0x3A3640, 0xE2A532};
	public static final int LIFETIME = 60;
	public static final int PERIOD = 2;
	// How fast the head climbs, blocks per tick, and the radius of the spiral
	private static final double CLIMB = 0.4;
	private static final double RADIUS = 0.55;

	private record Pillar(ResourceKey<Level> level, Vec3 base, long start) {
	}

	private static final List<Pillar> ACTIVE = new ArrayList<>();
	private static volatile ToLongFunction<MinecraftServer> clock = MinecraftServer::getTickCount;

	private LightPillar() {
	}

	public static void init() {
		VeldarScheduler.every(PERIOD, "rite_pillar", LightPillar::pass);
		ServerLifecycleEvents.SERVER_STOPPED.register(server -> ACTIVE.clear());
		ServerLifecycleEvents.SERVER_STARTING.register(server -> ACTIVE.clear());
	}

	// Replaces the clock (the server tick counter by default), for tests; returns the one that was there
	public static ToLongFunction<MinecraftServer> setClock(@Nullable ToLongFunction<MinecraftServer> replacement) {
		ToLongFunction<MinecraftServer> before = clock;
		clock = replacement != null ? replacement : MinecraftServer::getTickCount;
		return before;
	}

	// A pillar over the block's centre, starting now
	public static void start(ServerLevel level, Vec3 base) {
		ACTIVE.add(new Pillar(level.dimension(), base, clock.applyAsLong(level.getServer())));
	}

	// How many pillars burn at this rite's centre (tests)
	public static long activeAt(ServerLevel level, Vec3 base) {
		return ACTIVE.stream().filter(pillar -> pillar.level().equals(level.dimension()) && pillar.base().equals(base)).count();
	}

	public static void clear() {
		ACTIVE.clear();
	}

	public static void pass(MinecraftServer server) {
		if (ACTIVE.isEmpty()) return;
		long now = clock.applyAsLong(server);
		ACTIVE.removeIf(pillar -> now - pillar.start() > LIFETIME || now < pillar.start());
		for (Pillar pillar : ACTIVE) {
			ServerLevel level = server.getLevel(pillar.level());
			if (level != null) paint(level, pillar.base(), (int) (now - pillar.start()));
		}
	}

	// One look at the column at this age: the head of the spiral is at the height the age gives
	public static void paint(ServerLevel level, Vec3 base, int age) {
		double y = base.y + 0.4 + age * CLIMB;
		for (int i = 0; i < COLORS.length; i++) {
			double angle = Math.PI * 2.0 * i / COLORS.length + age * 0.2;
			level.sendParticles(Mote.Shape.FACET.of(COLORS[i], 1.4F), base.x + Math.cos(angle) * RADIUS, y, base.z + Math.sin(angle) * RADIUS,
				2, 0.04, 0.12, 0.04, 0.0);
		}
		level.sendParticles(Mote.GLINT, base.x, y, base.z, 1, 0.1, 0.1, 0.1, 0.01);
	}
}
