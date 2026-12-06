package dev.veldar.client;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;

import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderEvents;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;

import dev.veldar.net.BindweedVisualPayload;

import org.jspecify.annotations.Nullable;

/** Keeps fixed sparks and the surface marker in the world renderer until the server ends the route. */
public final class ClientBindweed {
	private static final int PATINA = 0xFF7CE3CE;
	private static final int AMBER = 0xFFFFBB55;
	private static final int BRIGHT = 0xFFC8FFF1;
	private static final double REVEAL_SPEED = 0.42;
	private static final double VIEW_RANGE_SQUARED = 32 * 32;
	private static final Vec3 EAST = new Vec3(1, 0, 0);
	private static final Vec3 UP = new Vec3(0, 1, 0);
	private static final Vec3 SOUTH = new Vec3(0, 0, 1);
	private static final Map<UUID, Trail> TRAILS = new HashMap<>();
	private static @Nullable ClientLevel level;

	private static final class Trail {
		final List<BlockPos> cells;
		final BindweedVisualPayload.Marker marker;
		int ticksLeft;
		int elapsed;
		int progress;
		double previous;
		double front;

		Trail(BindweedVisualPayload state) {
			cells = state.cells();
			marker = state.marker();
			update(state);
			previous = front = firstWave();
			if (elapsed >= BindweedVisualPayload.REVEAL_TICKS) previous = front = goal();
		}

		void update(BindweedVisualPayload state) {
			ticksLeft = state.ticksLeft();
			elapsed = Math.max(elapsed, state.elapsed());
			progress = Math.max(progress, state.progress());
		}

		void tick() {
			ticksLeft--;
			elapsed++;
			previous = front;
			front = Math.max(front, Math.min(goal(), front + REVEAL_SPEED));
		}

		double goal() {
			if (elapsed < BindweedVisualPayload.REVEAL_TICKS) return firstWave();
			return Math.min(cells.size() - 1, progress + BindweedVisualPayload.WINDOW - 1);
		}

		double firstWave() {
			int start = Math.min(2, cells.size() - 1);
			int end = Math.min(BindweedVisualPayload.WINDOW - 1, cells.size() - 1);
			double fraction = Math.min(1.0, elapsed / (double) BindweedVisualPayload.REVEAL_TICKS);
			return start + (end - start) * fraction * fraction * (3 - 2 * fraction);
		}

		double visibleFront(float partial) {
			return previous + (front - previous) * Math.clamp(partial, 0, 1);
		}
	}

	private ClientBindweed() {
	}

	static void register() {
		ClientPlayNetworking.registerGlobalReceiver(BindweedVisualPayload.TYPE, (state, context) -> {
			ClientLevel world = context.client().level;
			syncLevel(world);
			if (world == null || !world.dimension().identifier().equals(state.dimension())) return;
			if (state.ticksLeft() <= 0) {
				TRAILS.remove(state.id());
				return;
			}
			Trail trail = TRAILS.get(state.id());
			if (trail == null || state.cells().isEmpty()) TRAILS.put(state.id(), new Trail(state));
			else trail.update(state);
		});
		ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> syncLevel(null));
		ClientTickEvents.END_LEVEL_TICK.register(world -> {
			syncLevel(world);
			TRAILS.values().forEach(Trail::tick);
			TRAILS.values().removeIf(trail -> trail.ticksLeft <= 0);
		});
		LevelRenderEvents.COLLECT_SUBMITS.register(ClientBindweed::submit);
	}

	private static void syncLevel(@Nullable ClientLevel current) {
		if (current == level) return;
		TRAILS.clear();
		level = current;
	}

	/** The furthest revealed cell along an active route, including the fractional cell of the moving front. */
	public static double revealed(float partialTick) {
		syncLevel(Minecraft.getInstance().level);
		return TRAILS.values().stream().filter(trail -> !trail.cells.isEmpty())
			.mapToDouble(trail -> trail.visibleFront(partialTick)).max().orElse(-1);
	}

	public static boolean hasArrivalMarker() {
		syncLevel(Minecraft.getInstance().level);
		return TRAILS.values().stream().anyMatch(trail -> trail.cells.isEmpty());
	}

	private static void submit(LevelRenderContext context) {
		syncLevel(Minecraft.getInstance().level);
		if (TRAILS.isEmpty()) return;
		Vec3 camera = context.levelState().cameraRenderState.pos;
		float partial = context.levelState().worldPartialTicks;
		for (Trail trail : TRAILS.values()) {
			List<BlockPos> cells = trail.cells;
			double front = trail.visibleFront(partial);
			var marker = trail.marker;
			context.submitNodeCollector().submitCustomGeometry(context.poseStack(), RenderTypes.debugQuads(), (pose, consumer) -> {
				if (!cells.isEmpty()) drawTrail(pose, consumer, cells, front, camera);
				if (cells.isEmpty() || front >= cells.size() - 1) drawMarker(pose, consumer, marker, camera);
			});
		}
	}

	private static void drawTrail(PoseStack.Pose pose, VertexConsumer consumer, List<BlockPos> cells, double front, Vec3 camera) {
		int last = Math.min(cells.size() - 1, (int) Math.floor(front));
		for (int index = Math.min(1, last); index <= last; index++) {
			Vec3 at = routePoint(cells.get(index));
			if (at.distanceToSqr(camera) > VIEW_RANGE_SQUARED) continue;
			spark(pose, consumer, at.subtract(camera), 0.055, PATINA);
		}
		if (front > 2 && last + 1 < cells.size()) {
			Vec3 from = routePoint(cells.get(last));
			Vec3 to = routePoint(cells.get(last + 1));
			Vec3 elbow = to.y > from.y ? new Vec3(from.x, to.y, from.z) : new Vec3(to.x, from.y, to.z);
			double share = front - last;
			Vec3 at = from.y == to.y ? from.lerp(to, share)
				: share < 0.5 ? from.lerp(elbow, share * 2) : elbow.lerp(to, share * 2 - 1);
			if (at.distanceToSqr(camera) <= VIEW_RANGE_SQUARED) spark(pose, consumer, at.subtract(camera), 0.078, BRIGHT);
		}
	}

	private static Vec3 routePoint(BlockPos cell) {
		return Vec3.atBottomCenterOf(cell).add(0, 0.25, 0);
	}

	private static void spark(PoseStack.Pose pose, VertexConsumer consumer, Vec3 at, double size, int color) {
		Vec3 vertical = UP.scale(size * 1.65);
		Vec3 east = EAST.scale(size);
		Vec3 south = SOUTH.scale(size);
		diamond(pose, consumer, at, east, vertical, color);
		diamond(pose, consumer, at, south, vertical, color);
		diamond(pose, consumer, at, east, south, color);
	}

	private static void drawMarker(PoseStack.Pose pose, VertexConsumer consumer, BindweedVisualPayload.Marker marker, Vec3 camera) {
		Vec3 normal = marker.outward().getUnitVec3();
		Vec3 center = Vec3.atCenterOf(marker.face()).add(normal.scale(0.52)).subtract(camera);
		if (center.lengthSqr() > VIEW_RANGE_SQUARED) return;
		Vec3 right = (normal.y == 0 ? UP : SOUTH).cross(normal);
		Vec3 up = normal.cross(right);
		int color = marker.barrier() ? AMBER : PATINA;
		for (int dot = 0; dot < 8; dot++) {
			double angle = dot * Math.TAU / 8;
			Vec3 at = center.add(right.scale(Math.cos(angle) * 0.31)).add(up.scale(Math.sin(angle) * 0.31));
			diamond(pose, consumer, at, right.scale(0.037), up.scale(0.037), color);
		}
		if (!marker.barrier()) return;
		Vec3 toward = marker.towardOre().getUnitVec3();
		Vec3 perpendicular = toward.cross(normal);
		if (perpendicular.lengthSqr() == 0) {
			diamond(pose, consumer, center, right.scale(0.105), up.scale(0.105), color);
		} else {
			diamond(pose, consumer, center.add(toward.scale(0.07)), perpendicular.scale(0.08), toward.scale(0.15), color);
			diamond(pose, consumer, center.subtract(toward.scale(0.10)), perpendicular.scale(0.034), toward.scale(0.09), color);
		}
	}

	private static void diamond(PoseStack.Pose pose, VertexConsumer out, Vec3 at, Vec3 side, Vec3 up, int color) {
		vertex(pose, out, at.add(up), color);
		vertex(pose, out, at.add(side), color);
		vertex(pose, out, at.subtract(up), color);
		vertex(pose, out, at.subtract(side), color);
	}

	private static void vertex(PoseStack.Pose pose, VertexConsumer out, Vec3 vertex, int color) {
		out.addVertex(pose, (float) vertex.x, (float) vertex.y, (float) vertex.z).setColor(color);
	}
}
