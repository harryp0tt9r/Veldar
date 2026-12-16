package dev.veldar.grave;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;

import org.joml.Vector3f;

import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.resources.Identifier;
import net.minecraft.util.LightCoordsUtil;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;

import eu.pb4.graves.grave.GraveState;
import eu.pb4.graves.registry.GraveAppearance;
import eu.pb4.graves.registry.GraveBlockEntity;

/** Adds intermittent cold pixels and inward-moving debris to the baked, two-block stone. */
final class VoidObeliskDetails {
	private static final Identifier MOTE_TEXTURE = Identifier.fromNamespaceAndPath("veldar_graves", "textures/block/void/mote.png");
	private static final int INK = 0xFF151819;
	private static final int ASH = 0xFF4C5651;
	private static final int RIM = 0xFF626D67;
	private static final int ACCENT = 0xFFA5AEA7;

	static final class State {
		private long seed;
		private double ticks;
		private Vec3 accent;
		private Vec3 rune;
		private int motes;
		private boolean eroding;
		private int pulse;
	}

	static void extract(GraveBlockEntity entity, State state, float partialTicks, Vec3 cameraPos, GraveAppearance form) {
		var pos = entity.getBlockPos();
		long time = entity.getLevel().getGameTime();
		state.seed = pos.asLong();
		state.ticks = time + (double) partialTicks;
		GraveState life = entity.getGraveState();
		int power = entity.getPower();
		boolean near = pos.distToCenterSqr(cameraPos.x, cameraPos.y, cameraPos.z) <= 18 * 18;
		state.motes = !near || power <= 0 ? 0 : switch (life) {
			case FRESH -> 2;
			case ROOTED -> power >= 67 ? 5 : power >= 34 ? 3 : 1;
			default -> 0;
		};
		state.eroding = near && life == GraveState.ROOTED && power >= 67;
		state.accent = accent(form);
		state.rune = rune(form);
		long window = Math.floorDiv(time, 47);
		int pattern = mix(state.seed ^ window);
		int onset = 6 + Math.floorMod(pattern, 27);
		int age = Math.floorMod(time, 47) - onset;
		int length = 3 + Math.floorMod(pattern >>> 8, 4);
		state.pulse = !near || life == GraveState.MEMORIAL || power <= 0 || age < 0 || age >= length
			? 0 : age == 1 && life != GraveState.OPEN ? ACCENT : RIM;
	}

	private static Vec3 accent(GraveAppearance form) {
		return switch (form) {
			case ROOT_CAGE -> pixels(8, 28.8, 12.02);
			case SPLIT_CROWN -> pixels(7.5, 22, 12.02);
			case FRAGMENTS -> pixels(14.5, 21, 7.02);
			case WINDOW -> pixels(7.5, 19.5, 12.02);
			case SLABS -> pixels(6.5, 31, 9.02);
			default -> pixels(7, 26.5, 12.02);
		};
	}

	private static Vec3 rune(GraveAppearance form) {
		return switch (form) {
			case ROOT_CAGE -> pixels(8, 24, 13.02);
			case SPLIT_CROWN -> pixels(8, 11.5, 13.02);
			case FRAGMENTS -> pixels(7, 22, 13.02);
			case WINDOW -> pixels(8, 9.5, 14.02);
			case SLABS -> pixels(10, 19.5, 14.02);
			default -> pixels(8, 23, 12.02);
		};
	}

	private static Vec3 pixels(double x, double y, double z) {
		return new Vec3(x / 16, y / 16, z / 16);
	}

	static void submit(State state, int light, PoseStack stack, SubmitNodeCollector collector, CameraRenderState camera) {
		if (state.motes == 0 && state.pulse == 0) return;
		Vec3 right = new Vec3(new Vector3f(1, 0, 0).rotate(camera.orientation));
		Vec3 up = new Vec3(new Vector3f(0, 1, 0).rotate(camera.orientation));
		Vec3 accent = state.accent;
		Vec3 rune = state.rune;
		int pulse = state.pulse;
		int motes = state.motes;
		boolean eroding = state.eroding;
		double time = state.ticks;
		long seed = state.seed;

		collector.submitCustomGeometry(stack, RenderTypes.entityCutout(MOTE_TEXTURE), (pose, out) -> {
			if (pulse != 0) {
				pixel(pose, out, accent, new Vec3(.023, 0, 0), new Vec3(0, .020, 0), pulse, LightCoordsUtil.FULL_BRIGHT);
				pixel(pose, out, rune, new Vec3(.016, 0, 0), new Vec3(0, .016, 0), RIM, LightCoordsUtil.FULL_BRIGHT);
			}
			for (int i = 0; i < motes; i++) {
				double clock = time + 11 * i + Math.floorMod(seed, 53);
				double period = 31 + i * 7;
				double travel = (clock % period) / period;
				int sample = mix(seed ^ (long) (clock / period) ^ (101L * i));
				double angle = Math.TAU * Math.floorMod(sample, 256) / 256;
				double radius = .62 + Math.floorMod(sample >> 8, 12) / 28.0;
				Vec3 start = new Vec3(.5 + Math.cos(angle) * radius, .25 + Math.floorMod(sample >> 16, 16) / 16.0,
					.5 + Math.sin(angle) * radius);
				Vec3 at = start.lerp(accent, travel);
				double size = (i % 3 == 0 ? .023 : .015) * (1 - .65 * travel);
				pixel(pose, out, at, right.scale(size), up.scale(size), i % 3 == 0 ? ASH : INK, light);
			}
			if (eroding) {
				double age = (time + Math.floorMod(seed, 67)) % 67;
				if (age < 14) {
					Vec3 start = new Vec3(.72, .10, 1.02);
					Vec3 at = start.add(age * .018, age * .022, age * .014);
					pixel(pose, out, at, right.scale(.024), up.scale(.024), ASH, light);
				}
			}
		});
	}

	private static int mix(long seed) {
		return Mth.murmurHash3Mixer(Long.hashCode(seed));
	}

	private static void pixel(PoseStack.Pose pose, VertexConsumer out, Vec3 at, Vec3 right, Vec3 up, int color, int light) {
		Vec3 normal = right.cross(up).normalize();
		vertex(pose, out, at.subtract(right).subtract(up), normal, color, light);
		vertex(pose, out, at.add(right).subtract(up), normal, color, light);
		vertex(pose, out, at.add(right).add(up), normal, color, light);
		vertex(pose, out, at.subtract(right).add(up), normal, color, light);
	}

	private static void vertex(PoseStack.Pose pose, VertexConsumer out, Vec3 p, Vec3 normal, int color, int light) {
		out.addVertex(pose, (float) p.x, (float) p.y, (float) p.z).setColor(color).setUv(.5F, .5F)
			.setOverlay(OverlayTexture.NO_OVERLAY).setLight(light)
			.setNormal(pose, (float) normal.x, (float) normal.y, (float) normal.z);
	}
}
