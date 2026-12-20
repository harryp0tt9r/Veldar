package dev.veldar.sensitive;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.renderpearl.api.pipeline.BlendFunction;
import com.mojang.renderpearl.api.pipeline.ColorTargetState;
import com.mojang.renderpearl.api.pipeline.DepthStencilState;
import com.mojang.renderpearl.api.pipeline.RenderPipeline;
import dev.veldar.Veldar;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.rendertype.RenderSetup;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.core.BlockPos;
import net.minecraft.util.Mth;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.CollisionContext;
import org.joml.Matrix4f;
import org.joml.Vector3f;

final class LostLanternLighting {
	private static final RenderType LIGHT = RenderType.create("veldar_lost_lantern",
		RenderSetup.builder(RenderPipelines.register(RenderPipeline.builder(RenderPipelines.LIGHTNING_SNIPPET)
			.withLocation(Veldar.id("pipeline/lost_lantern"))
			.withCull(false)
			.withColorTargetState(new ColorTargetState(BlendFunction.LIGHTNING))
			.withDepthStencilState(new DepthStencilState(DepthStencilState.DEFAULT.depthTest(), false))
			.build())).setOitPipelines(RenderPipelines.OIT_LIGHTNING).createRenderSetup());
	private static final int SEGMENTS = 20;
	private static final float[] RINGS = {0, .18f, .43f, .72f, 1};
	private static final float[] OPACITY = {1, .70f, .27f, .07f, 0};
	private static final int COLOR = 0x9ff9ed;
	private static final double GROUND_RADIUS = 3.4;
	private static final Map<SensitiveMob, GroundCache> GROUND_CACHE = new WeakHashMap<>();
	private static int intensity = 14;

	private LostLanternLighting() {
	}

	static int intensity() {
		return intensity;
	}

	static void setIntensity(int value) {
		intensity = Math.clamp(value, 0, 15);
	}

	static GroundCache groundCache(SensitiveMob mob) {
		return GROUND_CACHE.computeIfAbsent(mob, ignored -> new GroundCache());
	}

	static void submit(PoseStack modelPose, SubmitNodeCollector collector, SensitiveModel model,
			SensitiveRenderer.State state) {
		ClientLevel level = Minecraft.getInstance().level;
		if (intensity == 0 || state.camera == null || level == null) return;
		float strength = intensity / 15f;
		float distance = Mth.sqrt((float)state.distanceToCameraSq);

		// The layer pose already includes the mob's render offset, scale, yaw and current animation.
		modelPose.pushPose();
		model.transformToLantern(modelPose);
		Vector3f center = modelPose.last().pose().transformPosition(0, 4.5f / 16, 0, new Vector3f());
		modelPose.popPose();

		Vec3 camera = state.camera.pos;
		Vec3 lantern = camera.add(center.x, center.y, center.z);
		// An enlarged billboard can wrap past a nearby wall edge even with depth testing.
		// Require the actual light source to be visible before submitting either effect.
		if (!clear(level, camera, lantern, ClipContext.Block.VISUAL)) return;
		int ambient = level.getMaxLocalRawBrightness(BlockPos.containing(lantern));
		float daylight = Math.clamp((ambient - 5) / 10f, 0, 1);
		float haloStrength = strength * Mth.lerp(daylight, 1, .35f);
		PoseStack billboard = new PoseStack();
		billboard.translate(center.x, center.y, center.z);
		billboard.mulPose(new Matrix4f().rotation(state.camera.orientation));
		float radius = Math.clamp(distance * .015f, .23f, 1.1f);
		collector.order(2).submitCustomGeometry(billboard, LIGHT,
			(pose, out) -> halo(pose, out, radius, haloStrength));

		if (distance >= 24) return;
		float groundStrength = strength * .42f * Math.clamp((24 - distance) / 8, 0, 1)
			* Mth.lerp(daylight, 1, .04f);
		if (groundStrength < .008f) return;
		List<Patch> patches = state.lanternGround.patches(level, lantern);
		if (!patches.isEmpty()) {
			collector.order(2).submitCustomGeometry(new PoseStack(), LIGHT, (pose, out) -> {
				for (Patch patch : patches) patch.draw(pose, out, camera, lantern, groundStrength);
			});
		}
	}

	private static void halo(PoseStack.Pose pose, VertexConsumer out, float radius, float strength) {
		for (int sector = 0; sector < SEGMENTS; sector++) {
			double start = 2 * Math.PI * sector / SEGMENTS;
			double end = 2 * Math.PI * (sector + 1) / SEGMENTS;
			for (int ring = 1; ring < RINGS.length; ring++) {
				haloVertex(pose, out, start, ring - 1, radius, strength);
				haloVertex(pose, out, start, ring, radius, strength);
				haloVertex(pose, out, end, ring, radius, strength);
				haloVertex(pose, out, end, ring - 1, radius, strength);
			}
		}
	}

	private static void haloVertex(PoseStack.Pose pose, VertexConsumer out, double angle, int ring,
			float radius, float strength) {
		float r = radius * RINGS[ring];
		out.addVertex(pose, (float)Math.cos(angle) * r, (float)Math.sin(angle) * r, 0)
			.setColor(argb(strength * OPACITY[ring]));
	}

	static final class GroundCache {
		private long tick = Long.MIN_VALUE;
		private Vec3 origin = Vec3.ZERO;
		private List<Patch> patches = List.of();

		List<Patch> patches(ClientLevel level, Vec3 lantern) {
			long currentTick = level.getGameTime();
			if (tick != currentTick || origin.distanceToSqr(lantern) > .08 * .08) {
				patches = ground(level, lantern);
				tick = currentTick;
				origin = lantern;
			}
			return patches;
		}
	}

	private static boolean clear(ClientLevel level, Vec3 source, Vec3 target, ClipContext.Block shape) {
		return level.clip(new ClipContext(source, target, shape, ClipContext.Fluid.NONE,
			CollisionContext.empty())).getType() == HitResult.Type.MISS;
	}

	private static List<Patch> ground(ClientLevel level, Vec3 lantern) {
		List<Patch> patches = new ArrayList<>();
		int x0 = Mth.floor(lantern.x - GROUND_RADIUS);
		int x1 = Mth.floor(lantern.x + GROUND_RADIUS);
		int z0 = Mth.floor(lantern.z - GROUND_RADIUS);
		int z1 = Mth.floor(lantern.z + GROUND_RADIUS);
		// Every ray remains inside this rectangle. Avoid projecting against missing chunks.
		for (int cx = x0 >> 4; cx <= x1 >> 4; cx++) {
			for (int cz = z0 >> 4; cz <= z1 >> 4; cz++) {
				if (!level.getChunkSource().hasChunk(cx, cz)) return patches;
			}
		}
		BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
		int ceiling = Mth.floor(lantern.y);
		for (int x = x0; x <= x1; x++) {
			for (int z = z0; z <= z1; z++) {
				for (int y = ceiling; y >= ceiling - 3; y--) {
					pos.set(x, y, z);
					var shape = level.getBlockState(pos).getCollisionShape(level, pos);
					if (shape.isEmpty()) continue;
					for (var box : shape.toAabbs()) {
						double surface = y + box.maxY + .004;
						Patch patch = new Patch(x + box.minX, surface, z + box.minZ,
							x + box.maxX, z + box.maxZ);
						if (surface < lantern.y && patch.visible(level, lantern)) patches.add(patch);
					}
					break;
				}
			}
		}
		return patches;
	}

	private record Patch(double x0, double y, double z0, double x1, double z1) {
		boolean visible(ClientLevel level, Vec3 lantern) {
			double x = (x0 + x1) * .5;
			double z = (z0 + z1) * .5;
			double dx = (x1 - x0) * .49;
			double dz = (z1 - z0) * .49;
			if (falloff(lantern, Math.clamp(lantern.x, x0, x1), Math.clamp(lantern.z, z0, z1)) == 0) return false;
			return clear(level, lantern, x - dx, z - dz) && clear(level, lantern, x - dx, z + dz)
				&& clear(level, lantern, x + dx, z - dz) && clear(level, lantern, x + dx, z + dz);
		}

		private boolean clear(ClientLevel level, Vec3 source, double x, double z) {
			return LostLanternLighting.clear(level, source, new Vec3(x, y, z), ClipContext.Block.COLLIDER);
		}

		void draw(PoseStack.Pose pose, VertexConsumer out, Vec3 camera, Vec3 lantern, float strength) {
			// Split each face so the falloff still peaks when the lamp is directly over its center.
			double midX = (x0 + x1) * .5;
			double midZ = (z0 + z1) * .5;
			quad(pose, out, camera, lantern, strength, x0, z0, midX, midZ);
			quad(pose, out, camera, lantern, strength, midX, z0, x1, midZ);
			quad(pose, out, camera, lantern, strength, x0, midZ, midX, z1);
			quad(pose, out, camera, lantern, strength, midX, midZ, x1, z1);
		}

		private void quad(PoseStack.Pose pose, VertexConsumer out, Vec3 camera, Vec3 lantern, float strength,
				double left, double near, double right, double far) {
			vertex(pose, out, camera, lantern, strength, left, near);
			vertex(pose, out, camera, lantern, strength, left, far);
			vertex(pose, out, camera, lantern, strength, right, far);
			vertex(pose, out, camera, lantern, strength, right, near);
		}

		private void vertex(PoseStack.Pose pose, VertexConsumer out, Vec3 camera, Vec3 lantern, float strength,
				double x, double z) {
			out.addVertex(pose, (float)(x - camera.x), (float)(y - camera.y), (float)(z - camera.z))
				.setColor(argb(strength * falloff(lantern, x, z)));
		}

		private float falloff(Vec3 lantern, double x, double z) {
			double dx = x - lantern.x;
			double dz = z - lantern.z;
			double dy = y - lantern.y;
			double power = Math.max(0, 1 - (dx * dx + dz * dz + 1.5 * dy * dy) / (GROUND_RADIUS * GROUND_RADIUS));
			return (float)(power * power);
		}
	}

	private static int argb(float alpha) {
		return Math.round(alpha * 255) << 24 | COLOR;
	}
}
