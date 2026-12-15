package dev.veldar.grave;

import java.util.EnumMap;
import java.util.Map;

import org.joml.Vector3f;

import eu.pb4.graves.registry.GraveAppearance;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;

import net.minecraft.client.model.Model;
import net.minecraft.client.model.geom.PartPose;
import net.minecraft.client.model.geom.builders.CubeListBuilder;
import net.minecraft.client.model.geom.builders.LayerDefinition;
import net.minecraft.client.model.geom.builders.MeshDefinition;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.core.Direction;
import net.minecraft.resources.Identifier;
import net.minecraft.util.LightCoordsUtil;
import net.minecraft.util.Unit;
import net.minecraft.world.phys.Vec3;

final class ObeliskDetails {
	private record Details(RenderType stone, RenderType crystal, RenderType crystalLight, RenderType shaft,
			Model.Simple peaks, Model.Simple raisedCore, Model.Simple recessedCore,
			int sparks, int highlights) {}

	private static final Map<GraveAppearance, Details> APPEARANCES = appearances();
	static final RenderType ENERGY = RenderTypes.entityTranslucentEmissive(
		Identifier.fromNamespaceAndPath("veldar_graves", "textures/block/obelisk/energy.png"));
	private static final float SHAFT_INSET = 1.5F / 16;
	private static final float SURFACE_OFFSET = 1 / 1024F;
	private static final float SHAFT_BOTTOM = 3 / 16F;
	private static final float SHAFT_TOP = 29 / 16F;
	private static final Direction[] SIDES = {Direction.NORTH, Direction.EAST, Direction.SOUTH, Direction.WEST};

	private static Map<GraveAppearance, Details> appearances() {
		var variants = new EnumMap<GraveAppearance, Details>(GraveAppearance.class);
		variants.put(GraveAppearance.STONE, details(GraveAppearance.STONE, 0xA0A864, 0xD5DD99,
			peaks(5, 6, 5, 5), crystal(3, 5)));
		variants.put(GraveAppearance.OVERGROWN, details(GraveAppearance.OVERGROWN, 0x9DB83A, 0xD7F370,
			peaks(6, 8, 4, 5), crystal(4, 6)));
		variants.put(GraveAppearance.DRY, details(GraveAppearance.DRY, 0xC39F64, 0xE9D0A0,
			peaks(2, 6, 5, 0), crystal(2, 3)));
		variants.put(GraveAppearance.SWAMP, details(GraveAppearance.SWAMP, 0x7E9146, 0xBED36B,
			peaks(2, 5, 4, 2), crystal(3, 3)));
		variants.put(GraveAppearance.BLOOD, details(GraveAppearance.BLOOD, 0xB23B58, 0xF68099,
			peaks(5, 8, 6, 4), crystal(3, 7)));
		variants.put(GraveAppearance.DEEP, details(GraveAppearance.DEEP, 0x4B9CAE, 0xAEF3FB,
			peaks(5, 8, 4, 6), crystal(3, 8)));
		variants.put(GraveAppearance.SPLIT, details(GraveAppearance.SPLIT, 0xBBD248, 0xF2FD9C,
			peaks(5, 8, 7, 2), crystal(3, 8)));
		return Map.copyOf(variants);
	}

	private static Details details(GraveAppearance appearance, int sparks, int highlights,
			Model.Simple peaks, Model.Simple raisedCore) {
		CubeListBuilder recessed = CubeListBuilder.create().addBox(6, 29, 6, 4, 3, 4);
		if (appearance == GraveAppearance.SPLIT) {
			// The exposed seam runs down the open front and back of the shaft.
			recessed.texOffs(0, 12).addBox(7.5F, 6, 6.5F, 1.5F, 9, 3)
				.texOffs(10, 12).addBox(7, 14, 6, 1.5F, 9, 4)
				.texOffs(23, 12).addBox(7.75F, 22, 5.5F, 2, 8, 5);
		}
		return new Details(RenderTypes.entityCutout(texture(appearance, "masonry")),
			RenderTypes.entityCutout(texture(appearance, "core")),
			RenderTypes.entityTranslucentEmissive(texture(appearance, "core_light")),
			RenderTypes.entityTranslucentEmissive(texture(appearance, "glow")),
			peaks, raisedCore, model(recessed), sparks | 0xFF000000, highlights | 0xFF000000);
	}

	private static Model.Simple peaks(int northWest, int northEast, int southWest, int southEast) {
		var cubes = CubeListBuilder.create()
			.addBox(2, 32, 2, 3, northWest, 3)
			.texOffs(5, 2).addBox(11, 32, 2, 3, northEast - 1, 3)
			.texOffs(9, 2).addBox(11.5F, 31 + northEast, 2.5F, 2, 1, 2)
			.texOffs(12, 4).addBox(2, 32, 11, 3, southWest, 3);
		if (southEast > 0) {
			cubes.texOffs(2, 8).addBox(11, 32, 11, 3, southEast, 3);
		}
		return model(cubes, 32, 32);
	}

	private static Model.Simple crystal(int width, int height) {
		float edge = (16 - width) / 2F;
		return model(CubeListBuilder.create().addBox(edge, 32, edge, width, height - 2, width)
			.texOffs(16, 0).addBox(7, 32 + height - 2, 7, 2, 2, 2));
	}

	private ObeliskDetails() {
	}

	static void submit(ObeliskRenderer.State state, PoseStack stack, SubmitNodeCollector collector, CameraRenderState camera) {
		Details details = APPEARANCES.get(state.appearance);
		float corePulse = .82F + .18F * (float) Math.cos(Math.TAU * state.phase);
		float runePulse = .84F + .16F * (float) Math.cos(Math.TAU * (state.phase - .16));
		if (state.raisedCrown()) {
			collector.submitModel(details.peaks, Unit.INSTANCE, stack, details.stone, state.crownLight, OverlayTexture.NO_OVERLAY, 0);
			crystal(collector, stack, details, details.raisedCore, state.crownLight, state.magic * corePulse);
		}
		crystal(collector, stack, details, details.recessedCore, state.crownLight, state.magic * corePulse);

		float magic = state.magic;
		double phase = state.phase;
		collector.submitCustomGeometry(stack, details.shaft, (pose, out) -> {
			band(pose, out, 0, SHAFT_BOTTOM, SHAFT_TOP, magic * .88F, magic * .88F);
			band(pose, out, 2, SHAFT_BOTTOM, SHAFT_TOP, magic * runePulse, magic * runePulse);
			band(pose, out, 3, SHAFT_BOTTOM, SHAFT_TOP, magic, magic);
			float last = wave(SHAFT_BOTTOM, phase);
			for (float bottom = SHAFT_BOTTOM; bottom < SHAFT_TOP; bottom += .125F) {
				float top = Math.min(SHAFT_TOP, bottom + .125F);
				float next = wave(top, phase);
				band(pose, out, 1, bottom, top, magic * last, magic * next);
				last = next;
			}
		});
		int floor = state.floor;
		boolean dry = state.appearance == GraveAppearance.DRY;
		boolean solidCrown = state.appearance != GraveAppearance.SPLIT;
		collector.submitCustomGeometry(stack, ENERGY, (pose, out) -> {
			float strength = magic * corePulse * (dry ? .19F : .48F);
			for (int z = -1; z <= 1; z++) {
				for (int x = -1; x <= 1; x++) {
					if ((floor & 1 << ((z + 1) * 3 + x + 1)) != 0) {
						spill(pose, out, x, z, 1, SURFACE_OFFSET, 1.16F, strength, details.sparks);
					}
				}
			}
			if (solidCrown) {
				spill(pose, out, .125F, .125F, .75F, 30 / 16F + SURFACE_OFFSET, .38F,
					strength, details.sparks);
			}
		});
		if (state.motes || state.spiral > 0) {
			Vec3 right = new Vec3(new Vector3f(1, 0, 0).rotate(camera.orientation));
			Vec3 up = new Vec3(new Vector3f(0, 1, 0).rotate(camera.orientation));
			float top = state.raisedCrown() ? 2.35F : 1.91F;
			float bloom = state.spiral;
			boolean motes = state.motes;
			collector.submitCustomGeometry(stack, ENERGY, (pose, out) -> {
				if (bloom > 0) spiral(pose, out, details, top, phase, bloom);
				if (motes) motes(pose, out, details, right, up, top, phase, magic);
			});
		}
	}

	private static void crystal(SubmitNodeCollector collector, PoseStack stack, Details details, Model.Simple model,
			int light, float glow) {
		collector.submitModel(model, Unit.INSTANCE, stack, details.crystal, light, OverlayTexture.NO_OVERLAY, 0);
		collector.submitModel(model, Unit.INSTANCE, stack, details.crystalLight, LightCoordsUtil.FULL_BRIGHT,
			OverlayTexture.NO_OVERLAY, tint(0xFFFFFF, glow), null, 0);
	}

	private static float wave(float y, double phase) {
		float crest = Math.max(0, (float) Math.cos(Math.TAU * (y * .95 - phase * 2)));
		return .08F + .92F * crest * crest * crest;
	}

	static int tint(int rgb, float alpha) {
		return Math.round(255 * Math.clamp(alpha, 0, 1)) << 24 | rgb & 0xFFFFFF;
	}

	private static void band(PoseStack.Pose pose, VertexConsumer out, int layer, float low, float high,
			float lowAlpha, float highAlpha) {
		band(pose, out, SHAFT_INSET, layer, low, high, lowAlpha, highAlpha);
	}

	static void band(PoseStack.Pose pose, VertexConsumer out, float inset, int layer, float low, float high,
			float lowAlpha, float highAlpha) {
		float near = inset - SURFACE_OFFSET;
		float far = 1 - near;
		float inner = 1 - inset;
		int bottom = tint(0xFFFFFF, lowAlpha);
		int top = tint(0xFFFFFF, highAlpha);
		face(pose, out, 0, inner, near, inset, near, inset, layer, low, high, bottom, top);
		face(pose, out, 1, far, inner, far, inset, inset, layer, low, high, bottom, top);
		face(pose, out, 2, inset, far, inner, far, inset, layer, low, high, bottom, top);
		face(pose, out, 3, near, inset, near, inner, inset, layer, low, high, bottom, top);
	}

	private static void face(PoseStack.Pose pose, VertexConsumer out, int side, float leftX, float leftZ,
			float rightX, float rightZ, float inset, int layer, float low, float high, int bottom, int top) {
		float u0 = (side + inset) / 4;
		float u1 = (side + 1 - inset) / 4;
		float v0 = (layer + 1 - high / 2) / 4;
		float v1 = (layer + 1 - low / 2) / 4;
		Direction normal = SIDES[side];
		vertex(pose, out, normal, leftX, high, leftZ, u0, v0, top);
		vertex(pose, out, normal, leftX, low, leftZ, u0, v1, bottom);
		vertex(pose, out, normal, rightX, low, rightZ, u1, v1, bottom);
		vertex(pose, out, normal, rightX, high, rightZ, u1, v0, top);
	}

	private static void spill(PoseStack.Pose pose, VertexConsumer out, float startX, float startZ,
			float size, float y, float radius, float strength, int color) {
		float step = size / 4;
		for (int row = 0; row < 4; row++) {
			for (int column = 0; column < 4; column++) {
				float x = startX + column * step;
				float z = startZ + row * step;
				spillVertex(pose, out, x, y, z + step, radius, strength, color);
				spillVertex(pose, out, x + step, y, z + step, radius, strength, color);
				spillVertex(pose, out, x + step, y, z, radius, strength, color);
				spillVertex(pose, out, x, y, z, radius, strength, color);
			}
		}
	}

	private static void spillVertex(PoseStack.Pose pose, VertexConsumer out, float x, float y, float z,
			float radius, float strength, int color) {
		float dx = x - .5F;
		float dz = z - .5F;
		float falloff = Math.max(0, 1 - (dx * dx + dz * dz) / (radius * radius));
		vertex(pose, out, Direction.UP, x, y, z, .5F, .5F, tint(color, strength * falloff * falloff));
	}

	private static void spiral(PoseStack.Pose pose, VertexConsumer out, Details details, float top, double phase, float bloom) {
		int segments = 42;
		Vec3 last = spiralPoint(0, top);
		for (int i = 1; i <= segments; i++) {
			float t = i / (float) segments;
			Vec3 next = spiralPoint(t, top);
			float crest = .48F + .52F * (float) Math.cos(Math.TAU * (t * 1.5 - phase * 2));
			float envelope = (float) Math.sin(Math.PI * t);
			float alpha = bloom * envelope * (.16F + .64F * Math.max(0, crest));
			float halfWidth = .012F + .025F * envelope * Math.max(0, crest);
			ribbon(pose, out, last, next, halfWidth * 1.8F, tint(details.sparks, alpha * .36F));
			if (i % 9 != 0 || crest > .48F) {
				ribbon(pose, out, last, next, halfWidth, tint(details.highlights, alpha));
			}
			last = next;
		}
	}

	private static Vec3 spiralPoint(float t, float top) {
		double angle = Math.TAU * (1.43 * t + .09);
		double radius = .94 - .20 * t;
		return new Vec3(.5 + Math.cos(angle) * radius, .20 + (top - .20) * t, .5 + Math.sin(angle) * radius);
	}

	private static void ribbon(PoseStack.Pose pose, VertexConsumer out, Vec3 a, Vec3 b, float width, int color) {
		energyVertex(pose, out, a.add(0, width, 0), color);
		energyVertex(pose, out, a.add(0, -width, 0), color);
		energyVertex(pose, out, b.add(0, -width, 0), color);
		energyVertex(pose, out, b.add(0, width, 0), color);
	}

	private static void motes(PoseStack.Pose pose, VertexConsumer out, Details details, Vec3 right, Vec3 up,
			float top, double phase, float magic) {
		for (int i = 0; i < 5; i++) {
			double cycle = (phase + i * .23) % 1;
			double angle = i * 2.4 + cycle * 1.8;
			double radius = .68 + i * .055;
			Vec3 at = new Vec3(.5 + Math.cos(angle) * radius, .13 + (top - .13) * cycle,
				.5 + Math.sin(angle) * radius);
			double flicker = Math.sin(Math.PI * cycle);
			double size = (.011 + .003 * (i % 3)) * flicker;
			int color = tint(i % 3 == 0 ? details.highlights : details.sparks, magic * (float) flicker);
			Vec3 r = right.scale(size);
			Vec3 u = up.scale(size);
			energyVertex(pose, out, at.subtract(r).subtract(u), color);
			energyVertex(pose, out, at.add(r).subtract(u), color);
			energyVertex(pose, out, at.add(r).add(u), color);
			energyVertex(pose, out, at.subtract(r).add(u), color);
		}
	}

	static void energyVertex(PoseStack.Pose pose, VertexConsumer out, Vec3 point, int color) {
		vertex(pose, out, Direction.UP, (float) point.x, (float) point.y, (float) point.z, .5F, .5F, color);
	}

	static void vertex(PoseStack.Pose pose, VertexConsumer out, Direction normal, float x, float y, float z,
			float u, float v, int color) {
		out.addVertex(pose, x, y, z).setColor(color).setUv(u, v)
			.setOverlay(OverlayTexture.NO_OVERLAY).setLight(LightCoordsUtil.FULL_BRIGHT)
			.setNormal(pose, normal.getStepX(), normal.getStepY(), normal.getStepZ());
	}

	static Identifier texture(GraveAppearance appearance, String part) {
		return Identifier.fromNamespaceAndPath("veldar_graves",
			"textures/block/obelisk/" + appearance.getSerializedName() + "/" + part + ".png");
	}

	private static Model.Simple model(CubeListBuilder cubes) {
		return model(cubes, 32, 64);
	}

	static Model.Simple model(CubeListBuilder cubes, int width, int height) {
		var mesh = new MeshDefinition();
		mesh.getRoot().addOrReplaceChild("crown", cubes, PartPose.ZERO);
		return new Model.Simple(LayerDefinition.create(mesh, width, height).bakeRoot(), RenderTypes::entityCutout);
	}
}
