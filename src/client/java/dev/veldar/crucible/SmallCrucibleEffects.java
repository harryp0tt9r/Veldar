package dev.veldar.crucible;

import static dev.veldar.crucible.CrucibleItemPose.ease;
import static dev.veldar.crucible.CrucibleItemPose.offeringTime;
import static dev.veldar.crucible.SmallCrucibleAnimation.ABSORPTION_END;
import static dev.veldar.crucible.SmallCrucibleAnimation.ACTIVATION_END;
import static dev.veldar.crucible.SmallCrucibleAnimation.TRANSFORMATION_END;

import java.lang.ref.WeakReference;
import java.util.HashSet;
import java.util.Set;

import org.joml.Vector3f;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;

import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;

final class SmallCrucibleEffects {
	private static final int SHADE = 0x346460;
	private static final int MAGIC = 0x68B0A3;
	private static final int ACCENT = 0xBCE3D3;
	private static final double WELL_SPARK_START_Y = CrucibleShapes.CRUCIBLE_WELL_Y / 16.0 + 0.04;
	private static final int VIEW_DISTANCE_SQUARED = 24 * 24;
	private static final int MAX_VISIBLE_CENTERS = 12;
	private static final Set<BlockPos> VISIBLE_CENTERS = new HashSet<>();
	private static WeakReference<Level> budgetLevel = new WeakReference<>(null);
	private static long budgetTick;

	private SmallCrucibleEffects() {
	}

	static float centerRune(double progress) {
		double ignition = ease(progress / ACTIVATION_END);
		double charge = ease((progress - ACTIVATION_END) / (TRANSFORMATION_END - ACTIVATION_END));
		double release = 1 - ease((progress - 0.97) / 0.03);
		return (float) ((0.60 * ignition + 0.40 * charge) * release);
	}

	static float wellBrightness(double progress) {
		double ignition = ease(progress / ACTIVATION_END);
		double charge = ease((progress - ACTIVATION_END) / (ABSORPTION_END - ACTIVATION_END));
		double release = 1 - ease((progress - 0.97) / 0.03);
		return (float) ((0.26 * ignition + 0.52 * charge) * release);
	}

	static float pedestalRune(double progress, double time) {
		double ignition = ease((progress - 0.05) / (ACTIVATION_END - 0.05));
		double charge = ease(time / 0.25);
		double release = 1 - ease((time - 0.65) / 0.35);
		return (float) ((0.40 * ignition + 0.60 * charge) * release);
	}

	static int particleDetail() {
		return switch (Minecraft.getInstance().options.particles().get()) {
			case ALL -> 2;
			case DECREASED -> 1;
			case MINIMAL -> 0;
		};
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
			SmallCrucibleAnimation animation, double progress, Vec3 itemAnchor, int detail) {
		Vec3 right = new Vec3(new Vector3f(1, 0, 0).rotate(camera.orientation));
		Vec3 up = new Vec3(new Vector3f(0, 1, 0).rotate(camera.orientation));
		collector.submitCustomGeometry(stack, RenderTypes.debugQuads(), (pose, out) -> {
			drawWell(pose, out, progress, right, up, detail);
			if (progress >= ACTIVATION_END && progress < ABSORPTION_END) {
				drawOffering(pose, out, center, animation, progress, itemAnchor, right, up, detail);
			} else if (progress >= ABSORPTION_END && progress < TRANSFORMATION_END) {
				drawConvergence(pose, out, progress, itemAnchor, right, up, detail);
			} else if (progress >= TRANSFORMATION_END) {
				drawAccent(pose, out, progress, itemAnchor, right, up, detail);
			}
		});
	}

	private static void drawWell(PoseStack.Pose pose, VertexConsumer out, double progress,
			Vec3 right, Vec3 up, int detail) {
		double glow = wellBrightness(progress);
		for (int dot = 0; dot < detail + 1; dot++) {
			double cycle = (progress * 5 + dot / 3.0) % 1;
			double angle = progress * 12 + dot * 2.40;
			Vec3 at = new Vec3(0.5 + 0.15 * Math.cos(angle), WELL_SPARK_START_Y + 0.36 * cycle, 0.5 + 0.15 * Math.sin(angle));
			facet(pose, out, at, right, up, 0.018 + 0.006 * dot, dot == 0 ? MAGIC : SHADE,
				glow * ease(cycle * 4) * ease((1 - cycle) * 4));
		}
	}

	static double flight(double time) {
		return (time - 0.25) / 0.52;
	}

	private static void drawOffering(PoseStack.Pose pose, VertexConsumer out, BlockPos center,
			SmallCrucibleAnimation animation, double progress, Vec3 target, Vec3 right, Vec3 up, int detail) {
		int count = animation.offerings().size();
		double sequence = offeringTime(progress, 0, count);
		int index = (int) sequence;
		if (index < 0 || index >= count) return;
		BlockPos offering = animation.offerings().get(index);
		Vec3 from = CrucibleItemPose.pedestal(progress, index, count)
			.add(offering.getX() - center.getX(), offering.getY() - center.getY(), offering.getZ() - center.getZ());
		double flight = flight(sequence - index);
		int dots = detail == 2 ? 5 : 3;
		for (int dot = 0; dot < dots; dot++) {
			double t = flight - dot * (detail == 2 ? 0.080 : 0.14);
			if (t <= 0 || t >= 1) continue;
			Vec3 at = from.lerp(target, t).add(0, 0.17 * Math.sin(t * Math.PI), 0);
			double fade = ease(t * 11) * ease((1 - t) * 16);
			facet(pose, out, at, right, up, 0.048 - dot * 0.004,
				dot == 0 ? ACCENT : dot % 2 == 0 ? MAGIC : SHADE, fade * (1 - dot * 0.10));
		}
	}

	private static void drawConvergence(PoseStack.Pose pose, VertexConsumer out, double progress,
			Vec3 target, Vec3 right, Vec3 up, int detail) {
		double phase = (progress - ABSORPTION_END) / (TRANSFORMATION_END - ABSORPTION_END);
		int dots = detail == 2 ? 8 : 4;
		for (int dot = 0; dot < dots; dot++) {
			double time = phase * 1.52 - dot * (detail == 2 ? 0.075 : 0.15);
			if (time <= 0 || time >= 1) continue;
			double orbit = dot * 2.40 + time * 2.75;
			double distance = 1 - ease(time);
			double radius = 0.56 * distance;
			Vec3 at = target.add(radius * Math.cos(orbit), -(dot % 2 == 0 ? 0.42 : 0.16) * distance,
				radius * Math.sin(orbit));
			facet(pose, out, at, right, up, 0.036, dot % 3 == 0 ? ACCENT : MAGIC,
				ease(time * 10) * ease((1 - time) * 13));
		}
	}

	private static void drawAccent(PoseStack.Pose pose, VertexConsumer out, double progress,
			Vec3 target, Vec3 right, Vec3 up, int detail) {
		double phase = (progress - TRANSFORMATION_END) / (1 - TRANSFORMATION_END);
		double spread = ease(phase);
		double opacity = ease(phase * 9) * (1 - spread);
		int dots = detail == 2 ? 9 : 5;
		for (int dot = 0; dot < dots; dot++) {
			double angle = dot * Math.TAU / dots;
			double radius = spread * (0.50 + 0.11 * (dot % 3));
			Vec3 at = target.add(radius * Math.cos(angle), spread * (0.12 + 0.18 * (dot % 3)),
				radius * Math.sin(angle));
			facet(pose, out, at, right, up, 0.055 - spread * 0.029, dot % 2 == 0 ? ACCENT : MAGIC, opacity);
		}
	}

	private static void facet(PoseStack.Pose pose, VertexConsumer out, Vec3 center, Vec3 right, Vec3 up,
			double radius, int rgb, double opacity) {
		Vec3 x = right.scale(radius * .8);
		Vec3 y = up.scale(radius * 1.32);
		int color = ((int) Math.round(opacity * 255) << 24) | rgb;
		vertex(pose, out, center.add(y), color);
		vertex(pose, out, center.subtract(x), color);
		vertex(pose, out, center.subtract(y), color);
		vertex(pose, out, center.add(x), color);
	}

	private static void vertex(PoseStack.Pose pose, VertexConsumer out, Vec3 at, int color) {
		out.addVertex(pose, (float) at.x, (float) at.y, (float) at.z).setColor(color);
	}
}
