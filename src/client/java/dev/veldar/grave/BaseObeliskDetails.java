package dev.veldar.grave;

import org.joml.Vector3f;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;

import eu.pb4.graves.registry.GraveAppearance;
import net.minecraft.client.model.Model;
import net.minecraft.client.model.geom.builders.CubeListBuilder;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.core.Direction;
import net.minecraft.util.LightCoordsUtil;
import net.minecraft.util.Unit;
import net.minecraft.world.phys.Vec3;

import static dev.veldar.grave.ObeliskDetails.band;
import static dev.veldar.grave.ObeliskDetails.energyVertex;
import static dev.veldar.grave.ObeliskDetails.model;
import static dev.veldar.grave.ObeliskDetails.texture;
import static dev.veldar.grave.ObeliskDetails.tint;
import static dev.veldar.grave.ObeliskDetails.vertex;

/** The authored silhouette and visual phases of the base stone. */
final class BaseObeliskDetails {
	private static final int OLIVE = 0x465514;
	private static final int ACID = 0x91B62A;
	private static final int HOT = 0xD0FF39;
	private static final int WHITE = 0xECFF82;
	private static final RenderType CRYSTAL = RenderTypes.entityCutout(texture(GraveAppearance.BASE, "core"));
	private static final RenderType CRYSTAL_LIGHT = RenderTypes.entityTranslucentEmissive(texture(GraveAppearance.BASE, "core_light"));
	private static final RenderType SHAFT_LIGHT = RenderTypes.entityTranslucentEmissive(texture(GraveAppearance.BASE, "glow"));
	private static final RenderType GROUND = RenderTypes.entityTranslucentEmissive(texture(GraveAppearance.BASE, "ground"));

	// The same plain prism stops at the top of the upper cell under a low ceiling.
	private static final Model.Simple RECESSED_CRYSTAL = crystalModel(4);
	private static final Model.Simple RAISED_CRYSTAL = crystalModel(6);

	private static Model.Simple crystalModel(int height) {
		return model(CubeListBuilder.create().addBox(6, 28, 6, 4, height, 4), 32, 32);
	}

	private enum Phase {
		REST(0, 0, 0, 0, 0),
		WAKING(.45F, .17F, .28F, .18F, 2),
		ACTIVE(.83F, .61F, .80F, .67F, 4),
		BLOOM(1F, .87F, .91F, 1F, 6),
		FADING(.18F, .27F, .23F, .19F, 1);

		final float core;
		final float scar;
		final float rune;
		final float flow;
		final int motes;

		Phase(float core, float scar, float rune, float flow, int motes) {
			this.core = core;
			this.scar = scar;
			this.rune = rune;
			this.flow = flow;
			this.motes = motes;
		}
	}

	private BaseObeliskDetails() {}

	private static Phase phase(ObeliskRenderer.State state) {
		return switch (state.life) {
			case OPEN, MEMORIAL -> Phase.REST;
			case FRESH -> Phase.WAKING;
			case ROOTED -> state.power >= .67F ? Phase.BLOOM : state.power >= .34F ? Phase.ACTIVE : Phase.FADING;
		};
	}

	static void submit(ObeliskRenderer.State state, PoseStack stack, SubmitNodeCollector collector, CameraRenderState camera) {
		Phase phase = phase(state);
		double ticks = state.ticks;
		float core = phase.core * pulse(ticks, 144, .24F);
		crystal(stack, collector, state.raisedCrown() ? RAISED_CRYSTAL : RECESSED_CRYSTAL, state.crownLight, core);

		if (phase == Phase.REST) return;
		float rune = phase.rune * pulse(ticks + 46, 180, phase == Phase.WAKING ? .65F : .30F);
		collector.submitCustomGeometry(stack, SHAFT_LIGHT, (pose, out) -> {
			section(pose, out, 1, 2, 15, phase, ticks, rune);
			section(pose, out, 2, 15, 16, phase, ticks, rune);
			section(pose, out, 1, 16, 28, phase, ticks, rune);
		});
		collector.submitCustomGeometry(stack, ObeliskDetails.ENERGY, (pose, out) -> crownBounce(pose, out, core));
		if (!state.nearby) return;

		int ground = state.blackenedFloor;
		if (ground != 0) {
			collector.submitCustomGeometry(stack, GROUND, (pose, out) -> ground(pose, out, ground, phase.scar));
		}
		Vec3 right = new Vec3(new Vector3f(1, 0, 0).rotate(camera.orientation));
		Vec3 up = new Vec3(new Vector3f(0, 1, 0).rotate(camera.orientation));
		double top = state.raisedCrown() ? 2.13 : 1.86;
		collector.submitCustomGeometry(stack, ObeliskDetails.ENERGY, (pose, out) -> {
			motes(pose, out, right, up, ticks, phase, top);
			if (phase == Phase.BLOOM) spiral(pose, out, right, up, ticks, top);
			if (phase == Phase.BLOOM || phase == Phase.ACTIVE) burst(pose, out, right, up, ticks);
		});
	}

	private static float pulse(double ticks, int period, float depth) {
		return 1 - depth * (.5F + .5F * (float) Math.cos(Math.TAU * ticks / period));
	}

	private static void crystal(PoseStack stack, SubmitNodeCollector collector, Model.Simple mesh, int light, float glow) {
		collector.submitModel(mesh, Unit.INSTANCE, stack, CRYSTAL, light, OverlayTexture.NO_OVERLAY, 0);
		if (glow > 0) {
			collector.submitModel(mesh, Unit.INSTANCE, stack, CRYSTAL_LIGHT,
				LightCoordsUtil.FULL_BRIGHT, OverlayTexture.NO_OVERLAY, tint(0xFFFFFF, glow), null, 0);
		}
	}

	private static void section(PoseStack.Pose pose, VertexConsumer out, float inset, float from, float to,
			Phase phase, double ticks, float rune) {
		float low = from / 16;
		float high = to / 16;
		band(pose, out, inset / 16, 0, low, high, phase.scar, phase.scar);
		band(pose, out, inset / 16, 2, low, high, rune, rune);
		band(pose, out, inset / 16, 3, low, high, phase.scar * .85F, phase.scar * .85F);
		float bottom = wave(low, ticks) * phase.flow;
		for (float height = low; height < high; height += .125F) {
			float next = Math.min(height + .125F, high);
			float top = wave(next, ticks) * phase.flow;
			band(pose, out, inset / 16, 1, height, next, bottom, top);
			bottom = top;
		}
	}

	private static float wave(float height, double ticks) {
		float peak = Math.max(0, (float) Math.cos(Math.TAU * (height * .77 - ticks / 72)));
		return .11F + .89F * peak * peak * peak;
	}

	private static void crownBounce(PoseStack.Pose pose, VertexConsumer out, float intensity) {
		float y = 28 / 16F + 1 / 1024F;
		for (int z = 4; z < 12; z++) {
			for (int x = 4; x < 12; x++) {
				int shell = Math.max(Math.abs(2 * x - 15), Math.abs(2 * z - 15));
				float light = (8 - shell) / 18F * intensity;
				int color = tint(shell < 5 ? ACID : OLIVE, light);
				floorQuad(pose, out, x / 16F, z / 16F, y, 1 / 16F, .5F, .5F, .5F, .5F, color);
			}
		}
	}

	private static void ground(PoseStack.Pose pose, VertexConsumer out, int cells, float intensity) {
		int color = tint(0xFFFFFF, intensity * .88F);
		for (int z = -1; z <= 1; z++) {
			for (int x = -1; x <= 1; x++) {
				if ((cells & 1 << ((z + 1) * 3 + x + 1)) == 0) continue;
				floorQuad(pose, out, x, z, 1 / 1024F, 1, (x + 1) / 3F, (z + 1) / 3F,
					(x + 2) / 3F, (z + 2) / 3F, color);
			}
		}
	}

	private static void floorQuad(PoseStack.Pose pose, VertexConsumer out, float x, float z, float y, float size,
			float u0, float v0, float u1, float v1, int color) {
		vertex(pose, out, Direction.UP, x, y, z + size, u0, v1, color);
		vertex(pose, out, Direction.UP, x + size, y, z + size, u1, v1, color);
		vertex(pose, out, Direction.UP, x + size, y, z, u1, v0, color);
		vertex(pose, out, Direction.UP, x, y, z, u0, v0, color);
	}

	private static void motes(PoseStack.Pose pose, VertexConsumer out, Vec3 right, Vec3 up, double ticks,
			Phase phase, double top) {
		for (int i = 0; i < phase.motes; i++) {
			double t = (ticks / 120 + i * .23) % 1;
			if (t < .14 || t > .89) continue;
			double angle = i * 2.4 + t * 1.2;
			double radius = .70 + (i % 3) * .084;
			double altitude = phase == Phase.FADING ? 1.16 - t : .14 + t * top;
			Vec3 p = new Vec3(.5 + Math.cos(angle) * radius, altitude, .5 + Math.sin(angle) * radius);
			float alpha = (float) Math.sin(Math.PI * t) * Math.min(1, phase.core * 1.4F);
			int color = phase == Phase.FADING ? OLIVE : i % 3 == 0 ? HOT : ACID;
			square(pose, out, right, up, p, .026 + i % 3 * .005, tint(color, alpha));
		}
	}

	private static void spiral(PoseStack.Pose pose, VertexConsumer out, Vec3 right, Vec3 up, double ticks, double top) {
		Vec3 last = null;
		for (int i = 1; i < 90; i++) {
			double t = i / 90.0;
			double angle = Math.TAU * (t * 1.48 + .09);
			double radius = .93 - .20 * t;
			Vec3 p = new Vec3(snap(.5 + Math.cos(angle) * radius), snap(.16 + t * (top - .16)),
				snap(.5 + Math.sin(angle) * radius));
			if (p.equals(last)) continue;
			last = p;
			double packet = (t * 2.2 - ticks / 120 + 7) % 1;
			if (packet > .72 || (i / 3 % 9 == 5 && packet > .25)) continue;
			float alpha = (float) Math.sin(Math.PI * t) * (packet < .29 ? .92F : .48F);
			int color = packet < .16 ? WHITE : packet < .38 ? HOT : ACID;
			square(pose, out, right, up, p, packet < .32 ? .047 : .034, tint(color, alpha));
		}
	}

	private static double snap(double value) {
		return Math.rint(value * 16) / 16;
	}

	private static void burst(PoseStack.Pose pose, VertexConsumer out, Vec3 right, Vec3 up, double ticks) {
		double age = (ticks + 55) % 360;
		if (age >= 20) return;
		for (int i = 0; i < 7; i++) {
			double angle = i * Math.TAU / 7;
			double radius = .62 + age * .037;
			Vec3 p = new Vec3(.5 + Math.cos(angle) * radius, .2 + age * .041, .5 + Math.sin(angle) * radius);
			square(pose, out, right, up, p, .036, tint(i % 2 == 0 ? HOT : ACID, .8F * (1F - (float) age / 20)));
		}
	}

	private static void square(PoseStack.Pose pose, VertexConsumer out, Vec3 right, Vec3 up, Vec3 center,
			double size, int color) {
		Vec3 r = right.scale(size);
		Vec3 u = up.scale(size);
		energyVertex(pose, out, center.subtract(r).subtract(u), color);
		energyVertex(pose, out, center.add(r).subtract(u), color);
		energyVertex(pose, out, center.add(r).add(u), color);
		energyVertex(pose, out, center.subtract(r).add(u), color);
	}
}
