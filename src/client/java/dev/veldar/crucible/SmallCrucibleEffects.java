package dev.veldar.crucible;

import static dev.veldar.crucible.SmallCrucibleAnimation.ABSORPTION_END;
import static dev.veldar.crucible.SmallCrucibleAnimation.ACTIVATION_END;
import static dev.veldar.crucible.SmallCrucibleAnimation.TRANSFORMATION_END;

import java.lang.ref.WeakReference;
import java.util.HashSet;
import java.util.Set;

import org.joml.Vector3f;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;

import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;


final class SmallCrucibleEffects {
	private static final int MAGIC = 0xB05BFA;
	private static final int ACCENT = 0xE2B8FF;
	private static final int VIEW_DISTANCE_SQUARED = 24 * 24;
	private static final int MAX_VISIBLE_CENTERS = 12;
	private static final Set<BlockPos> VISIBLE_CENTERS = new HashSet<>();
	private static WeakReference<Level> budgetLevel = new WeakReference<>(null);
	private static long budgetTick;

	private SmallCrucibleEffects() {
	}

	static double ease(double fraction) {
		double t = Math.clamp(fraction, 0, 1);
		return t * t * (3 - 2 * t);
	}

	static float runeBrightness(double progress) {
		double ignition = ease(progress / ACTIVATION_END);
		double peak = ease((progress - TRANSFORMATION_END) / (1 - TRANSFORMATION_END));
		return (float) (0.82 * ignition + 0.18 * peak);
	}

	static double offeringTime(double progress, int index, int count) {
		return (progress - ACTIVATION_END) / (ABSORPTION_END - ACTIVATION_END) * count - index;
	}

	static boolean withinParticleBudget(Level level, BlockPos center, Vec3 cameraPos) {
		if (center.distToCenterSqr(cameraPos.x, cameraPos.y, cameraPos.z) > VIEW_DISTANCE_SQUARED) return false;
		if (level != budgetLevel.get() || budgetTick != level.getGameTime()) {
			budgetLevel = new WeakReference<>(level);
			budgetTick = level.getGameTime();
			VISIBLE_CENTERS.clear();
		}
		return VISIBLE_CENTERS.contains(center)
			|| (VISIBLE_CENTERS.size() < MAX_VISIBLE_CENTERS && VISIBLE_CENTERS.add(center.immutable()));
	}

	static void submit(PoseStack stack, SubmitNodeCollector collector, CameraRenderState camera, BlockPos center,
			SmallCrucibleAnimation animation, double progress) {
		if (progress < ACTIVATION_END || progress >= 1) return;
		Vec3 right = new Vec3(new Vector3f(1, 0, 0).rotate(camera.orientation));
		Vec3 up = new Vec3(new Vector3f(0, 1, 0).rotate(camera.orientation));
		collector.submitCustomGeometry(stack, RenderTypes.debugQuads(), (pose, out) -> {
			if (progress < ABSORPTION_END) {
				drawOffering(pose, out, center, animation, progress, right, up);
			} else if (progress < TRANSFORMATION_END) {
				drawConvergence(pose, out, progress, right, up);
			} else {
				drawAccent(pose, out, progress, right, up);
			}
		});
	}

	private static void drawOffering(PoseStack.Pose pose, VertexConsumer out, BlockPos center,
			SmallCrucibleAnimation animation, double progress, Vec3 right, Vec3 up) {
		int count = animation.offerings().size();
		double sequence = offeringTime(progress, 0, count);
		int index = (int) sequence;
		if (index < 0 || index >= count) return;
		BlockPos offering = animation.offerings().get(index);
		Vec3 from = new Vec3(offering.getX() - center.getX() + 0.5,
			offering.getY() - center.getY() + 1.44, offering.getZ() - center.getZ() + 0.5);
		Vec3 to = new Vec3(0.5, 0.98, 0.5);
		double flight = (sequence - index - 0.25) / 0.52;
		for (int dot = 0; dot < 5; dot++) {
			double t = flight - dot * 0.080;
			if (t <= 0 || t >= 1) continue;
			Vec3 at = from.lerp(to, t).add(0, 0.24 * Math.sin(t * Math.PI), 0);
			double fade = ease(t * 11) * ease((1 - t) * 9);
			square(pose, out, at, right, up, 0.048 - dot * 0.004,
				dot == 0 ? ACCENT : MAGIC, fade * (1 - dot * 0.10));
		}
	}

	private static void drawConvergence(PoseStack.Pose pose, VertexConsumer out, double progress, Vec3 right, Vec3 up) {
		double phase = (progress - ABSORPTION_END) / (TRANSFORMATION_END - ABSORPTION_END);
		for (int dot = 0; dot < 8; dot++) {
			double time = phase * 1.52 - dot * 0.075;
			if (time <= 0 || time >= 1) continue;
			double orbit = dot * 2.40 + time * 2.75;
			double radius = 0.56 * (1 - ease(time));
			Vec3 at = new Vec3(0.5 + radius * Math.cos(orbit), 1.76 - 0.78 * ease(time),
				0.5 + radius * Math.sin(orbit));
			square(pose, out, at, right, up, 0.036, dot % 3 == 0 ? ACCENT : MAGIC,
				ease(time * 10) * ease((1 - time) * 7));
		}
	}

	private static void drawAccent(PoseStack.Pose pose, VertexConsumer out, double progress, Vec3 right, Vec3 up) {
		double phase = (progress - TRANSFORMATION_END) / (1 - TRANSFORMATION_END);
		double spread = ease(phase);
		double opacity = ease(phase * 9) * (1 - spread);
		for (int dot = 0; dot < 9; dot++) {
			double angle = dot * Math.TAU / 9;
			double radius = 0.06 + spread * (0.52 + 0.10 * (dot % 3));
			Vec3 at = new Vec3(0.5 + radius * Math.cos(angle), 1.23 + spread * 0.42 + 0.07 * (dot % 3),
				0.5 + radius * Math.sin(angle));
			square(pose, out, at, right, up, 0.055 - spread * 0.029, dot % 2 == 0 ? ACCENT : MAGIC, opacity);
		}
	}

	private static void square(PoseStack.Pose pose, VertexConsumer out, Vec3 center, Vec3 right, Vec3 up,
			double radius, int rgb, double opacity) {
		Vec3 x = right.scale(radius);
		Vec3 y = up.scale(radius);
		int color = ((int) Math.round(opacity * 255) << 24) | rgb;
		vertex(pose, out, center.subtract(x).add(y), color);
		vertex(pose, out, center.subtract(x).subtract(y), color);
		vertex(pose, out, center.add(x).subtract(y), color);
		vertex(pose, out, center.add(x).add(y), color);
	}

	private static void vertex(PoseStack.Pose pose, VertexConsumer out, Vec3 at, int color) {
		out.addVertex(pose, (float) at.x, (float) at.y, (float) at.z).setColor(color);
	}
}
