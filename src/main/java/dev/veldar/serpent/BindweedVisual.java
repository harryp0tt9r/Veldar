package dev.veldar.serpent;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

import net.fabricmc.fabric.api.networking.v1.PlayerLookup;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.EmptyBlockGetter;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;

import dev.veldar.net.BindweedVisualPayload;
import dev.veldar.path.PathCrawler;
import dev.veldar.serpent.BindweedSearch.Endpoint;
import dev.veldar.serpent.BindweedSearch.Vein;

/** Publishes a bounded route once per viewer and sends changes when its owner advances. */
final class BindweedVisual {
	private static final int RANGE = 48;
	private static final int DIG_IDLE_TICKS = 15 * 20;
	private UUID id = UUID.randomUUID();
	private final ServerLevel level;
	private final List<BlockPos> cells;
	private final Vein vein;
	private BindweedVisualPayload.Marker marker;
	private final Map<ServerPlayer, Integer> viewers = new HashMap<>();
	private int digDeadline;

	BindweedVisual(ServerLevel level, PathCrawler.Route<Endpoint> route) {
		this.level = level;
		this.cells = route.cells();
		Endpoint end = route.target();
		this.vein = end.vein();
		BlockPos offset = vein.pos().subtract(end.air());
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

	/** Keeps the arrival marker alive after the paid road has ended. */
	boolean beginDigging(int now, boolean openedWall) {
		if (!marker.barrier()) return false;
		if (openedWall) {
			BlockState wall = PathCrawler.loadedBlock(level, marker.face());
			return wall != null && !blocksDigging(wall, marker.face()) && hasTargetOre() && advanceDigMarker(now);
		}
		digDeadline = now + DIG_IDLE_TICKS;
		publishMarker(DIG_IDLE_TICKS);
		return true;
	}

	boolean isMarkedWall(BlockPos face) {
		return marker.barrier() && marker.face().equals(face);
	}

	boolean belongsTo(MinecraftServer server) {
		return level.getServer() == server;
	}

	boolean tickDigging(ServerPlayer owner, int now) {
		if (now >= digDeadline || owner.level() != level || !owner.isAlive() || owner.isSpectator()) return false;
		if (!hasTargetOre()) return false;
		BlockState block = PathCrawler.loadedBlock(level, marker.face());
		if (block == null) return false;
		return blocksDigging(block, marker.face()) || advanceDigMarker(now);
	}

	private boolean hasTargetOre() {
		BlockState ore = PathCrawler.loadedBlock(level, vein.pos());
		return ore != null && vein.kind().matches(ore) && level.getWorldBorder().isWithinBounds(vein.pos());
	}

	private boolean advanceDigMarker(int now) {
		var next = nextDigMarker();
		if (next == null) return false;
		// A fresh marker ID lets clients replace the old arrival marker using the same two payload forms.
		publishMarker(0);
		id = UUID.randomUUID();
		marker = next;
		digDeadline = now + DIG_IDLE_TICKS;
		publishMarker(DIG_IDLE_TICKS);
		return true;
	}

	private BindweedVisualPayload.@Nullable Marker nextDigMarker() {
		BlockPos pos = marker.face();
		while (!pos.equals(vein.pos())) {
			// Each step reduces the distance to the known ore on one axis.
			BlockPos offset = vein.pos().subtract(pos);
			Direction step = Direction.getApproximateNearest(offset.getX(), offset.getY(), offset.getZ());
			pos = pos.relative(step);
			BlockState block = PathCrawler.loadedBlock(level, pos);
			if (block == null || !level.getWorldBorder().isWithinBounds(pos)) return null;
			boolean barrier = !pos.equals(vein.pos());
			if (!barrier && !vein.kind().matches(block)) return null;
			if (!barrier || blocksDigging(block, pos)) {
				return new BindweedVisualPayload.Marker(pos, step.getOpposite(), step, barrier);
			}
		}
		return null;
	}

	private static boolean blocksDigging(BlockState block, BlockPos pos) {
		return !block.getCollisionShape(EmptyBlockGetter.INSTANCE, pos).isEmpty();
	}

	void finish(int markerTicks) {
		publishMarker(markerTicks);
		viewers.clear();
	}

	private void publishMarker(int markerTicks) {
		var state = new BindweedVisualPayload(id, level.dimension().identifier(), List.of(), marker, 0, markerTicks, 0);
		if (markerTicks > 0) {
			for (ServerPlayer viewer : PlayerLookup.around(level, Vec3.atCenterOf(marker.face()), RANGE)) viewers.putIfAbsent(viewer, 0);
		}
		for (ServerPlayer viewer : viewers.keySet()) {
			if (canSend(viewer)) ServerPlayNetworking.send(viewer, state);
		}
	}

	private boolean canSend(ServerPlayer viewer) {
		return viewer.level() == level && !viewer.isRemoved() && !viewer.hasDisconnected() && ServerPlayNetworking.canSend(viewer, BindweedVisualPayload.TYPE);
	}
}
