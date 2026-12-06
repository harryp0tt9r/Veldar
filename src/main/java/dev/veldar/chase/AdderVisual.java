package dev.veldar.chase;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import net.fabricmc.fabric.api.networking.v1.PlayerLookup;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;

import dev.veldar.net.AdderVisualPayload;

/** Keeps the recent arc through the crawler's actual waypoints for both current and newly nearby viewers. */
final class AdderVisual {
	private static final double VIEW_RANGE_SQUARED = 32 * 32;
	private static final double HISTORY_LENGTH = AdderVisualPayload.BODY_LENGTH + 1;
	private final ServerLevel level;
	private final UUID id = UUID.randomUUID();
	private final Deque<Vec3> trail = new ArrayDeque<>();
	private Set<ServerPlayer> viewers = Set.of();
	private double trailLength;
	private double progress;

	AdderVisual(ServerLevel level) {
		this.level = level;
	}

	void append(Vec3 point) {
		Vec3 previous = trail.peekFirst();
		if (previous == null) {
			trail.addFirst(point);
			return;
		}
		if (previous.equals(point)) return;
		Vec3 leg = point.subtract(previous);
		double length = leg.length();
		progress += length;
		trailLength += length;
		if (trail.size() > 1) {
			trail.removeFirst();
			Vec3 previousLeg = previous.subtract(trail.getFirst());
			// Collapse consecutive samples along one leg, but retain turns and reversals at their exact positions.
			if (previousLeg.dot(leg) <= 0 || previousLeg.cross(leg).lengthSqr() > 1E-12) trail.addFirst(previous);
		}
		trail.addFirst(point);
		while (trail.size() > 2 && (trailLength > HISTORY_LENGTH || trail.size() > AdderVisualPayload.MAX_POINTS)) {
			Vec3 oldest = trail.removeLast();
			double lengthWithoutOldest = trailLength - trail.getLast().distanceTo(oldest);
			if (lengthWithoutOldest < HISTORY_LENGTH && trail.size() < AdderVisualPayload.MAX_POINTS) {
				trail.addLast(oldest);
				break;
			}
			trailLength = lengthWithoutOldest;
		}
	}

	void publish(double travel, boolean striking, boolean ending) {
		if (trail.size() < 2) return;
		Vec3 head = trail.getFirst();
		var frame = new AdderVisualPayload(id, level.dimension().identifier(), List.copyOf(trail),
			(float) travel, (float) progress, striking, ending);
		Set<ServerPlayer> nearby = new HashSet<>();
		for (ServerPlayer viewer : PlayerLookup.tracking(level, BlockPos.containing(head))) {
			if (viewer.distanceToSqr(head) <= VIEW_RANGE_SQUARED && canSend(viewer)) {
				ServerPlayNetworking.send(viewer, frame);
				nearby.add(viewer);
			}
		}
		for (ServerPlayer viewer : viewers) {
			if (!nearby.contains(viewer)) stop(viewer);
		}
		viewers = nearby;
	}

	void stop() {
		for (ServerPlayer viewer : viewers) stop(viewer);
		viewers = Set.of();
	}

	private void stop(ServerPlayer viewer) {
		if (canSend(viewer)) {
			ServerPlayNetworking.send(viewer, new AdderVisualPayload(id, level.dimension().identifier(), List.of(),
				0, 0, false, true));
		}
	}

	private boolean canSend(ServerPlayer viewer) {
		return viewer.level() == level && !viewer.hasDisconnected() && ServerPlayNetworking.canSend(viewer, AdderVisualPayload.TYPE);
	}
}
