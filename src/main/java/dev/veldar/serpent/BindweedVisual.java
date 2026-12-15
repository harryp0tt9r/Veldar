package dev.veldar.serpent;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import net.fabricmc.fabric.api.networking.v1.PlayerLookup;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;

import dev.veldar.net.BindweedVisualPayload;
import dev.veldar.path.PathCrawler;
import dev.veldar.serpent.BindweedSearch.Endpoint;

/** Publishes a bounded route once per viewer and sends changes when its owner advances. */
final class BindweedVisual {
	private static final int RANGE = 48;
	private final UUID id = UUID.randomUUID();
	private final ServerLevel level;
	private final List<BlockPos> cells;
	private final BindweedVisualPayload.Marker marker;
	private final Map<ServerPlayer, Integer> viewers = new HashMap<>();

	BindweedVisual(ServerLevel level, PathCrawler.Route<Endpoint> route) {
		this.level = level;
		this.cells = route.cells();
		Endpoint end = route.target();
		BlockPos offset = end.vein().pos().subtract(end.air());
		Direction outward = Direction.getNearest(end.air().subtract(end.face()), Direction.NORTH);
		Direction toward = Direction.getApproximateNearest(offset.getX(), offset.getY(), offset.getZ());
		this.marker = new BindweedVisualPayload.Marker(end.face(), outward, toward, !end.exposed());
	}

	void publish(Vec3 around, int elapsed, int ticksLeft, int progress) {
		var state = new BindweedVisualPayload(id, level.dimension().identifier(), cells, marker, elapsed, ticksLeft, progress);
		for (ServerPlayer viewer : PlayerLookup.around(level, around, RANGE)) {
			if (!canSend(viewer) || viewers.getOrDefault(viewer, -1) == progress) continue;
			ServerPlayNetworking.send(viewer, state);
			viewers.put(viewer, progress);
		}
	}

	void forget(ServerPlayer viewer) {
		viewers.remove(viewer);
	}

	void finish(int markerTicks) {
		var remove = new BindweedVisualPayload(id, level.dimension().identifier(), List.of(), marker, 0, 0, 0);
		var arrived = new BindweedVisualPayload(id, level.dimension().identifier(), List.of(), marker, 0, markerTicks, 0);
		if (markerTicks > 0) {
			for (ServerPlayer viewer : PlayerLookup.around(level, Vec3.atCenterOf(marker.face()), RANGE)) viewers.putIfAbsent(viewer, 0);
		}
		for (ServerPlayer viewer : viewers.keySet()) {
			if (canSend(viewer)) ServerPlayNetworking.send(viewer, markerTicks > 0 ? arrived : remove);
		}
		viewers.clear();
	}

	private boolean canSend(ServerPlayer viewer) {
		return viewer.level() == level && !viewer.isRemoved() && !viewer.hasDisconnected() && ServerPlayNetworking.canSend(viewer, BindweedVisualPayload.TYPE);
	}
}
