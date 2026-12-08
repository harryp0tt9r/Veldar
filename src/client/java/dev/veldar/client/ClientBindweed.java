package dev.veldar.client;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.SplittableRandom;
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

import org.joml.Vector3f;
import org.jspecify.annotations.Nullable;

/** Keeps fixed sparks and the surface marker in the world renderer until the server ends the route. */
public final class ClientBindweed {
	private static final int PATINA = 0x7CE3CE;
	private static final int AMBER = 0xFFBB55;
	private static final int FADE_TICKS = 10;
	private static final int SPARKS_PER_CELL = 3;
	private static final int GLOW_SIDES = 8;
	private static final double REVEAL_SPEED = 0.42;
	private static final double VIEW_RANGE_SQUARED = 32 * 32;
	private static final Vec3 UP = new Vec3(0, 1, 0);
	private static final Vec3 SOUTH = new Vec3(0, 0, 1);
	private static final List<MarkerSpark> FACE_SPARKS = List.of(
		new MarkerSpark(-0.15, 0.04, 0.049, 0.93),
		new MarkerSpark(-0.10, 0.11, 0.030, 0.81),
		new MarkerSpark(-0.19, 0.12, 0.022, 0.62),
		new MarkerSpark(-0.03, 0.16, 0.026, 0.69),
		new MarkerSpark(0.10, 0.11, 0.034, 0.84),
		new MarkerSpark(0.16, 0.03, 0.047, 0.98),
		new MarkerSpark(0.11, -0.08, 0.033, 0.77),
		new MarkerSpark(0.06, -0.15, 0.023, 0.65),
		new MarkerSpark(-0.08, -0.12, 0.037, 0.86)
	);
	private static final List<MarkerSpark> DIRECTION_SPARKS = List.of(
		new MarkerSpark(-0.16, -0.12, 0.026, 0.69),
		new MarkerSpark(-0.12, -0.04, 0.037, 0.84),
		new MarkerSpark(-0.07, 0.04, 0.028, 0.78),
		new MarkerSpark(0.16, -0.10, 0.032, 0.75),
		new MarkerSpark(0.10, -0.03, 0.042, 0.88),
		new MarkerSpark(0.08, 0.06, 0.026, 0.78),
		new MarkerSpark(0.00, 0.14, 0.050, 1.00),
		new MarkerSpark(0.04, 0.21, 0.021, 0.65)
	);
	private static final Map<UUID, Trail> TRAILS = new HashMap<>();
	private static @Nullable ClientLevel level;

	private record Spark(int cell, double along, Vec3 point, double radius, double brightness) {
	}

	private record MarkerSpark(double right, double up, double radius, double brightness) {
	}

	private record Fade(int start, double front) {
	}

	private static final class Trail {
		final List<BlockPos> cells;
		final BindweedVisualPayload.Marker marker;
		final List<Spark> sparks;
		final @Nullable Fade[] fades;
		int ticksLeft;
		int age;
		int passedCells;
		boolean arrived;
		int elapsed;
		int progress;
		double previous;
		double front;

		Trail(BindweedVisualPayload state) {
			cells = state.cells();
			marker = state.marker();
			sparks = placeSparks(cells);
			fades = new Fade[cells.size()];
			arrived = cells.isEmpty();
			ticksLeft = state.ticksLeft();
			elapsed = state.elapsed();
			progress = state.progress();
			if (progress > 0) fadeBefore(progress + 1, -FADE_TICKS);
			previous = front = goal();
		}

		void update(BindweedVisualPayload state) {
			ticksLeft = state.ticksLeft();
			elapsed = Math.max(elapsed, state.elapsed());
			if (state.progress() > progress) {
				progress = state.progress();
				fadeBefore(progress + 1, age);
				// Keep a cue ahead when the player catches up to the reveal.
				int last = cells.size() - 1;
				if (front < Math.min(last, progress + 1)) previous = front = Math.min(last, progress + 2);
			}
		}

		void arrive(int markerTicks) {
			arrived = true;
			ticksLeft = markerTicks;
			fadeBefore(cells.size(), age);
		}

		void fadeBefore(int end, int tick) {
			int limit = Math.min(end, cells.size());
			if (limit <= passedCells) return;
			// A skipped part of the route must stay dark even when the front catches up.
			Arrays.fill(fades, passedCells, limit, new Fade(tick, front));
			passedCells = limit;
		}

		double visibility(Spark spark, double front, double partial) {
			Fade fade = fades[spark.cell()];
			double revealed = fade == null ? front : Math.min(front, fade.front());
			double alpha = smoothstep((revealed - spark.along()) / 0.26);
			return fade == null ? alpha : alpha * (1 - smoothstep((age + partial - fade.start()) / FADE_TICKS));
		}

		void tick() {
			ticksLeft--;
			age++;
			if (arrived) return;
			elapsed++;
			previous = front;
			front = Math.max(front, Math.min(goal(), front + REVEAL_SPEED));
		}

		double goal() {
			int last = cells.size() - 1;
			if (elapsed < BindweedVisualPayload.REVEAL_TICKS) {
				// Keep the initial reveal ahead of a player who starts walking immediately.
				return Math.max(firstWave(), Math.min(last, progress == 0 ? 2 : progress + 3));
			}
			return Math.min(last, progress + BindweedVisualPayload.WINDOW - 1);
		}

		double firstWave() {
			int start = Math.min(2, cells.size() - 1);
			int end = Math.min(BindweedVisualPayload.WINDOW - 1, cells.size() - 1);
			double fraction = elapsed / (double) BindweedVisualPayload.REVEAL_TICKS;
			return start + (end - start) * fraction * (2 - fraction);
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
			if (trail == null) TRAILS.put(state.id(), new Trail(state));
			else if (state.cells().isEmpty()) trail.arrive(state.ticksLeft());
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
		return TRAILS.values().stream().filter(trail -> !trail.arrived)
			.mapToDouble(trail -> trail.visibleFront(partialTick)).max().orElse(-1);
	}

	public static boolean hasArrivalMarker() {
		syncLevel(Minecraft.getInstance().level);
		return TRAILS.values().stream().anyMatch(trail -> trail.arrived);
	}

	public static boolean hasArrivalMarker(BlockPos face, boolean barrier) {
		syncLevel(Minecraft.getInstance().level);
		return TRAILS.values().stream().anyMatch(trail -> trail.arrived
			&& trail.marker.face().equals(face) && trail.marker.barrier() == barrier);
	}

	private static void submit(LevelRenderContext context) {
		syncLevel(Minecraft.getInstance().level);
		if (TRAILS.isEmpty()) return;
		var cameraState = context.levelState().cameraRenderState;
		Vec3 camera = cameraState.pos;
		Vec3 right = new Vec3(new Vector3f(1, 0, 0).rotate(cameraState.orientation));
		Vec3 up = new Vec3(new Vector3f(0, 1, 0).rotate(cameraState.orientation));
		float partial = Math.clamp(context.levelState().worldPartialTicks, 0, 1);
		for (Trail trail : TRAILS.values()) {
			double front = trail.arrived ? trail.front : trail.visibleFront(partial);
			// The position/color pass blends without a lightmap and tests against world depth.
			context.submitNodeCollector().submitCustomGeometry(context.poseStack(), RenderTypes.debugQuads(), (pose, consumer) -> {
				drawTrail(pose, consumer, trail, front, partial, camera, right, up);
				if (trail.arrived || front >= trail.cells.size() - 1) drawMarker(pose, consumer, trail.marker, camera);
			});
		}
	}

	private static List<Spark> placeSparks(List<BlockPos> cells) {
		List<Spark> sparks = new ArrayList<>();
		// The same route has the same scatter for every viewer and every frame.
		var random = new SplittableRandom(cells.hashCode());
		int first = cells.size() == 1 ? 0 : 1;
		for (int cell = first; cell < cells.size(); cell++) {
			Vec3 from = routePoint(cells.get(Math.max(0, cell - 1)));
			Vec3 to = routePoint(cells.get(cell));
			Vec3 elbow = to.y > from.y ? new Vec3(from.x, to.y, from.z) : new Vec3(to.x, from.y, to.z);
			for (int dot = 0; dot < SPARKS_PER_CELL; dot++) {
				double share = 0.08 + 0.84 * (dot + random.nextDouble(0.65)) / SPARKS_PER_CELL;
				Vec3 at = alongSegment(from, to, elbow, share)
					.add(random.nextDouble(-0.15, 0.15), random.nextDouble(-0.07, 0.08), random.nextDouble(-0.15, 0.15));
				sparks.add(new Spark(cell, cell - 1 + share, at, random.nextDouble(0.036, 0.090), random.nextDouble(0.68, 0.98)));
			}
		}
		return sparks;
	}

	private static Vec3 routePoint(BlockPos cell) {
		return Vec3.atBottomCenterOf(cell).add(0, 0.25, 0);
	}

	private static Vec3 alongSegment(Vec3 from, Vec3 to, Vec3 elbow, double share) {
		if (from.y == to.y) return from.lerp(to, share);
		return share < 0.5 ? from.lerp(elbow, share * 2) : elbow.lerp(to, share * 2 - 1);
	}

	private static void drawTrail(PoseStack.Pose pose, VertexConsumer out, Trail trail, double front,
			double partial, Vec3 camera, Vec3 right, Vec3 up) {
		for (Spark spark : trail.sparks) {
			if (spark.along() >= front) break;
			double brightness = trail.visibility(spark, front, partial) * spark.brightness();
			if (brightness < 1 / 255.0 || spark.point().distanceToSqr(camera) > VIEW_RANGE_SQUARED) continue;
			drawSpark(pose, out, spark.point().subtract(camera), right.scale(spark.radius()), up.scale(spark.radius()), PATINA, brightness);
		}
	}

	private static void drawSpark(PoseStack.Pose pose, VertexConsumer out, Vec3 at, Vec3 right, Vec3 up, int rgb, double brightness) {
		int core = color(rgb, brightness);
		int halo = color(rgb, brightness * 0.32);
		Vec3 previous = right;
		for (int side = 1; side <= GLOW_SIDES; side++) {
			Vec3 next = radial(right, up, side * Math.TAU / GLOW_SIDES);
			Vec3 innerStart = at.add(previous.scale(0.35));
			Vec3 innerEnd = at.add(next.scale(0.35));
			// A fan of feathered sectors gives each spark a soft core and a transparent rim.
			quad(pose, out, at, core, innerStart, halo, innerEnd, halo, at, core);
			quad(pose, out, innerStart, halo, at.add(previous), rgb, at.add(next), rgb, innerEnd, halo);
			previous = next;
		}
	}

	private static void drawMarker(PoseStack.Pose pose, VertexConsumer out, BindweedVisualPayload.Marker marker, Vec3 camera) {
		Vec3 normal = marker.outward().getUnitVec3();
		Vec3 center = Vec3.atCenterOf(marker.face()).add(normal.scale(0.508)).subtract(camera);
		double distanceSquared = center.lengthSqr();
		if (distanceSquared > VIEW_RANGE_SQUARED || center.dot(normal) >= 0) return;
		Vec3 toward = marker.towardOre().getUnitVec3();
		boolean alongFace = marker.barrier() && toward.dot(normal) == 0;
		Vec3 referenceUp = normal.y == 0 ? UP : SOUTH;
		Vec3 right = (alongFace ? toward : referenceUp).cross(normal);
		Vec3 up = normal.cross(right);
		double approach = smoothstep((Math.sqrt(distanceSquared) - 0.35) / 1.15);
		double scale = 0.44 + 0.56 * approach;
		double brightness = 0.50 + 0.40 * approach;
		int rgb = marker.barrier() ? AMBER : PATINA;
		for (MarkerSpark spark : alongFace ? DIRECTION_SPARKS : FACE_SPARKS) {
			Vec3 at = center.add(right.scale(spark.right() * scale)).add(up.scale(spark.up() * scale));
			double radius = spark.radius() * scale;
			drawSpark(pose, out, at, right.scale(radius), up.scale(radius), rgb, brightness * spark.brightness());
		}
	}

	private static Vec3 radial(Vec3 right, Vec3 up, double angle) {
		return right.scale(Math.cos(angle)).add(up.scale(Math.sin(angle)));
	}

	private static double smoothstep(double fraction) {
		double t = Math.clamp(fraction, 0, 1);
		return t * t * (3 - 2 * t);
	}

	private static int color(int rgb, double opacity) {
		return (int) Math.round(opacity * 255) << 24 | rgb;
	}

	private static void quad(PoseStack.Pose pose, VertexConsumer out, Vec3 a, int colorA, Vec3 b, int colorB,
			Vec3 c, int colorC, Vec3 d, int colorD) {
		vertex(pose, out, a, colorA);
		vertex(pose, out, b, colorB);
		vertex(pose, out, c, colorC);
		vertex(pose, out, d, colorD);
	}

	private static void vertex(PoseStack.Pose pose, VertexConsumer out, Vec3 vertex, int color) {
		out.addVertex(pose, (float) vertex.x, (float) vertex.y, (float) vertex.z).setColor(color);
	}
}
