package dev.veldar.client;

import java.util.List;
import java.util.function.ToIntFunction;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;

import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext;

import net.minecraft.client.Minecraft;
import net.minecraft.client.model.Model;
import net.minecraft.client.model.geom.PartPose;
import net.minecraft.client.model.geom.builders.CubeDeformation;
import net.minecraft.client.model.geom.builders.CubeListBuilder;
import net.minecraft.client.model.geom.builders.LayerDefinition;
import net.minecraft.client.model.geom.builders.MeshDefinition;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.Identifier;
import net.minecraft.util.LightCoordsUtil;
import net.minecraft.util.Unit;
import net.minecraft.world.phys.Vec3;

import dev.veldar.Veldar;

/** Plains Snake geometry from Simply Snakes, with independently posed body joints for the spell. */
final class AdderRenderer {
	private static final Identifier TEXTURE = Veldar.id("textures/entity/snake_plains.png");
	private static final float SCALE = 0.75F;
	// Model-space Y is inverted. These are the original parts' center heights above the serpent's belly.
	private static final float[] HEIGHTS = {2, 2, 2, 2, 1.5F, 1.5F, 1, 1, 0.5F};
	private static final String[] SEGMENTS = {
		"body_01", "body_02", "body_03", "body_04", "tail_01", "tail_02", "tail_03", "tail_tip"
	};
	private static final LayerDefinition MESH = mesh();
	private static final Model.Simple HEAD = head(false);
	private static final Model.Simple STRIKE_HEAD = head(true);
	private static final Model.Simple[] BODY = body();

	private AdderRenderer() {
	}

	static void submit(LevelRenderContext context) {
		var level = Minecraft.getInstance().level;
		if (level == null) return;
		var poses = ClientAdder.poses(context.levelState().worldPartialTicks);
		if (poses.isEmpty()) return;
		Vec3 camera = context.levelState().cameraRenderState.pos;
		PoseStack stack = context.poseStack();
		for (var pose : poses) {
			submitBody(stack, context.submitNodeCollector(), pose.body(), pose.striking(), camera,
				anchor -> LightCoordsUtil.getLightCoords(level, BlockPos.containing(anchor.add(0, .1, 0))),
				OverlayTexture.NO_OVERLAY, 0, SCALE);
		}
	}

	static void submitBody(PoseStack stack, SubmitNodeCollector collector, List<Vec3> joints,
			boolean striking, Vec3 origin, ToIntFunction<Vec3> light, int overlay, int outline, float scale) {
		var type = RenderTypes.entityCutout(TEXTURE);
		for (int segment = 0; segment < HEIGHTS.length; segment++) {
			Vec3 front = joints.get(segment);
			Vec3 back = joints.get(segment + 1);
			Vec3 axis = back.subtract(front);
			double length = axis.length();
			if (length < 1E-5) continue;
			boolean head = segment == 0;
			Vec3 anchor = head ? back : front;
			stack.pushPose();
			stack.translate(anchor.x - origin.x, anchor.y - origin.y + HEIGHTS[segment] * scale / 16 + .004,
				anchor.z - origin.z);
			stack.rotate(Axis.YP, (float) Math.atan2(axis.x, axis.z));
			stack.rotate(Axis.XP, (float) -Math.atan2(axis.y, axis.horizontalDistance()));
			float stretch = (float) (length / ClientAdder.segmentLength(segment));
			stack.scale(-scale, -scale, SCALE * stretch);
			Model.Simple model = head ? (striking ? STRIKE_HEAD : HEAD) : BODY[segment - 1];
			collector.submitModel(model, Unit.INSTANCE, stack, type, light.applyAsInt(anchor), overlay, -1, null, outline);
			stack.popPose();
		}
	}

	static int jointCount() {
		return HEIGHTS.length + 1;
	}

	private static Model.Simple head(boolean striking) {
		var neck = MESH.bakeRoot().getChild("neck");
		var head = neck.getChild("head");
		head.getChild("lower_jaw").xRot = striking ? 0.45F : 0.14F;
		return new Model.Simple(neck, RenderTypes::entityCutout);
	}

	private static Model.Simple[] body() {
		var root = MESH.bakeRoot();
		var pieces = new Model.Simple[SEGMENTS.length];
		for (int i = 0; i < pieces.length; i++) {
			pieces[i] = new Model.Simple(root.getChild(SEGMENTS[i]), RenderTypes::entityCutout);
		}
		return pieces;
	}

	// Adapted from PrairieSnakeModel in Simply Snakes 1.0.2. Cuboids, deformations, and UVs are upstream.
	// Keep the head assembly attached locally; the torso and tail are sibling parts placed on the traveled arc.
	private static LayerDefinition mesh() {
		var mesh = new MeshDefinition();
		var root = mesh.getRoot();
		var neck = root.addOrReplaceChild("neck",
			CubeListBuilder.create().texOffs(52, 41).addBox(-2, -2.5F, -4.5F, 4, 3, 5),
			PartPose.offsetAndRotation(0, 0, -0.5F, -0.3491F, 0, 0));
		var head = neck.addOrReplaceChild("head", CubeListBuilder.create(),
			PartPose.offsetAndRotation(0, -2, -4, 0.3142F, 0, 0));
		head.addOrReplaceChild("upper_jaw", CubeListBuilder.create()
			.texOffs(30, 24).addBox(-3, -2.5F, -4.5F, 6, 3, 5)
			.texOffs(90, 2).addBox(-2, -1.5F, -7.5F, 4, 2, 3)
			.texOffs(74, 55).addBox(2.2F, -2.7F, -4, 1, 1, 3)
			.texOffs(86, 55).addBox(-3.2F, -2.7F, -4, 1, 1, 3)
			.texOffs(52, 58).addBox(1, 0.5F, -6.7F, 1, 2, 1)
			.texOffs(60, 58).addBox(-2, 0.5F, -6.7F, 1, 2, 1), PartPose.ZERO);
		var jaw = head.addOrReplaceChild("lower_jaw",
			CubeListBuilder.create().texOffs(2, 46).addBox(-2, 0, -7, 4, 1, 7), PartPose.offset(0, 0.5F, 0));
		jaw.addOrReplaceChild("tongue",
			CubeListBuilder.create().texOffs(108, 2).addBox(-1, 0, -10.5F, 2, 0, 4), PartPose.ZERO);
		root.addOrReplaceChild("body_01",
			CubeListBuilder.create().texOffs(2, 2).addBox(-2.5F, -2, -1, 5, 4, 7), PartPose.ZERO);
		root.addOrReplaceChild("body_02",
			CubeListBuilder.create().texOffs(2, 24).addBox(-2.5F, -2, -0.5F, 5, 4, 7, new CubeDeformation(-0.125F)), PartPose.ZERO);
		root.addOrReplaceChild("body_03",
			CubeListBuilder.create().texOffs(30, 2).addBox(-2.5F, -2, -0.5F, 5, 4, 7, new CubeDeformation(-0.25F)), PartPose.ZERO);
		root.addOrReplaceChild("body_04",
			CubeListBuilder.create().texOffs(28, 46).addBox(-2, -1.5F, -0.5F, 4, 3, 6), PartPose.ZERO);
		root.addOrReplaceChild("tail_01",
			CubeListBuilder.create().texOffs(56, 24).addBox(-1.5F, -1.5F, -0.5F, 3, 3, 5), PartPose.ZERO);
		root.addOrReplaceChild("tail_02",
			CubeListBuilder.create().texOffs(58, 2).addBox(-1, -1, -0.5F, 2, 2, 5), PartPose.ZERO);
		root.addOrReplaceChild("tail_03",
			CubeListBuilder.create().texOffs(74, 41).addBox(-1, -1, -0.5F, 2, 2, 4), PartPose.ZERO);
		root.addOrReplaceChild("tail_tip",
			CubeListBuilder.create().texOffs(76, 2).addBox(-0.5F, -0.5F, 0, 1, 1, 4), PartPose.ZERO);
		return LayerDefinition.create(mesh, 128, 64);
	}
}
