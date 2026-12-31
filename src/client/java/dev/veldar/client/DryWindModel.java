package dev.veldar.client;

import net.minecraft.client.model.EntityModel;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.model.geom.PartPose;
import net.minecraft.client.model.geom.builders.CubeListBuilder;
import net.minecraft.client.model.geom.builders.LayerDefinition;
import net.minecraft.client.model.geom.builders.MeshDefinition;

import dev.veldar.shrine.DryWindSpirit.Phase;

/** The mask, mantle and blade hang on separate joints, leaving the space below the coat empty. */
final class DryWindModel extends EntityModel<DryWindRenderer.State> {
	private final ModelPart body = root.getChild("body");
	private final ModelPart head = body.getChild("mask");
	private final ModelPart right = body.getChild("right");
	private final ModelPart left = body.getChild("left");
	private final ModelPart sword = right.getChild("sword");
	private final ModelPart streamer = body.getChild("streamer");
	private final ModelPart tail = streamer.getChild("tail");
	private final ModelPart[] strips = {body.getChild("hem0"), body.getChild("hem1"), body.getChild("hem2")};

	DryWindModel() {
		super(mesh().bakeRoot());
	}

	private static LayerDefinition mesh() {
		var mesh = new MeshDefinition();
		var body = mesh.getRoot().addOrReplaceChild("body", CubeListBuilder.create()
			.texOffs(0, 20).addBox(-4, -6, -2.5F, 8, 11, 5)
			.texOffs(30, 20).addBox(-4.5F, 3, -3, 9, 3, 6)
			.texOffs(64, 20).addBox(-5.5F, -7, -3.5F, 11, 3, 7),
			PartPose.offset(0, 5, 0));
		body.addOrReplaceChild("mask", CubeListBuilder.create()
			.texOffs(0, 0).addBox(-4, -8, -4, 8, 8, 8)
			.texOffs(36, 0).addBox(-3, -7, -5, 6, 8, 2)
			.texOffs(54, 0).addBox(-5, -9, -3, 2, 6, 4)
			.texOffs(54, 0).mirror().addBox(3, -9, -3, 2, 6, 4),
			PartPose.offset(0, -6, -0.5F));
		var right = body.addOrReplaceChild("right", CubeListBuilder.create()
			.texOffs(0, 40).addBox(-2, -1, -2, 4, 12, 4)
			.texOffs(20, 40).addBox(-3, -2, -3, 6, 4, 6),
			PartPose.offset(-6, -4, 0));
		body.addOrReplaceChild("left", CubeListBuilder.create()
			.texOffs(0, 40).mirror().addBox(-2, -1, -2, 4, 12, 4)
			.texOffs(48, 40).addBox(-3.5F, -3, -3.5F, 7, 5, 7)
			.texOffs(80, 40).addBox(-2.5F, 1, -3, 6, 3, 6),
			PartPose.offset(6, -4, 0));
		right.addOrReplaceChild("sword", CubeListBuilder.create()
			.texOffs(0, 64).addBox(-1, -4, -1, 2, 8, 2)
			.texOffs(12, 64).addBox(-5, -5, -1.5F, 10, 2, 3)
			.texOffs(42, 64).addBox(-2.5F, -21, -1, 5, 16, 2)
			.texOffs(60, 64).addBox(-2.5F, -24, -1, 3, 3, 2)
			.texOffs(72, 64).addBox(-2.5F, -26, -1, 1, 2, 2),
			PartPose.offset(0, 9, -1));
		var streamer = body.addOrReplaceChild("streamer", CubeListBuilder.create()
			.texOffs(0, 88).addBox(0, -2, 0, 10, 4, 1), PartPose.offset(3, -5, 3));
		streamer.addOrReplaceChild("tail", CubeListBuilder.create()
			.texOffs(26, 88).addBox(0, -2, 0, 8, 3, 1), PartPose.offset(10, 0, 0));
		for (int i = 0; i < 3; i++) {
			body.addOrReplaceChild("hem" + i, CubeListBuilder.create()
				.texOffs(20 * i, 100).addBox(-2, 0, -2, 4, i == 1 ? 10 : 12, 4),
				PartPose.offset(3.5F * (i - 1), 5, i == 1 ? -1 : 0));
		}
		body.addOrReplaceChild("cloak", CubeListBuilder.create()
			.texOffs(64, 96).addBox(-5, 0, 0, 10, 21, 1),
			PartPose.offsetAndRotation(0, -5, 3, 0.28F, 0, 0));
		for (String id : MasterRig.NAMES) MasterRig.build(mesh.getRoot(), id);
		return LayerDefinition.create(mesh, 128, 128);
	}

	static float ease(float t) {
		t = Math.clamp(t, 0, 1);
		return t * t * (3 - 2 * t);
	}

	@Override
	public void setupAnim(DryWindRenderer.State state) {
		super.setupAnim(state);
		float t = state.elapsed;
		float rising = 0;
		if (state.phase == Phase.EMERGE) {
			// Only the summoned blades spawn underground. A waiting master bows before the fight.
			rising = state.summoned ? 1 - ease(t / state.duration)
				: (float) Math.sin(Math.PI * Math.min(1, t / state.duration));
		}
		float raised = switch (state.phase) {
			case WINDUP -> ease(t / (0.65F * state.duration));
			case STRIKE -> 1 - ease(t / (0.5F * state.duration));
			default -> 0;
		};
		float cut = switch (state.phase) {
			case STRIKE -> 1 - raised;
			case RECOVER -> 1 - ease(t / state.duration);
			default -> 0;
		};
		body.visible = state.master.equals("dry_wind");
		for (String id : MasterRig.NAMES) {
			var torso = root.getChild(id);
			torso.visible = id.equals(state.master);
			if (torso.visible) MasterRig.animate(torso, state, rising, raised, cut);
		}
		if (!body.visible) return;

		streamer.visible = !state.summoned;
		body.getChild("cloak").visible = !state.summoned;
		float wind = state.ageInTicks * (state.summoned ? .29F : .15F);
		float drift = (float) Math.sin(wind);
		body.y += (state.summoned ? 32 : 2) * rising + 0.65F * drift + 1.6F * cut - raised;
		body.xRot = 0.05F + 0.35F * rising - 0.12F * raised + 0.29F * cut;
		body.yRot = 0.28F * raised - 0.30F * cut;
		head.xRot = (float) Math.toRadians(state.xRot) - body.xRot + 0.65F * rising;
		head.yRot = (float) Math.toRadians(state.yRot) - body.yRot;
		right.zRot = 0.22F - 0.42F * raised;
		right.xRot = -0.35F - 1.85F * raised - 0.86F * cut + drift * 0.05F;
		sword.xRot = 2.25F - 0.34F * raised + 0.56F * cut;
		sword.yRot = 0.61F - 0.55F * raised - 1.3F * cut;
		left.zRot = -0.23F - 0.6F * raised;
		left.xRot = -0.29F - 0.81F * raised + 0.56F * cut - drift * 0.08F;
		streamer.yRot = -0.63F + drift * 0.19F;
		streamer.zRot = 0.2F - 0.55F * raised + (float) Math.sin(wind * 1.5F) * 0.18F;
		tail.zRot = 0.35F * (float) Math.sin(wind * 1.5F - 1.4F);
		if (state.phase == Phase.SUMMON) {
			// Open both arms and lift the mask. Lower them just as the two blades appear.
			float call = ease(t / (state.duration * .42F)) * ease((state.duration - t) / (state.duration * .22F));
			body.y -= 3 * call;
			head.xRot -= .8F * call;
			right.zRot += 1.63F * call;
			left.zRot -= 1.63F * call;
			sword.xRot -= 1.96F * call;
			sword.zRot -= 1.72F * call;
			streamer.zRot -= .8F * call;
		}
		if (state.summoned) {
			sword.yScale = .68F;
			sword.zRot = .36F;
			body.xRot += .24F;
			head.xRot -= .24F;
		}
		for (int i = 0; i < strips.length; i++) {
			strips[i].visible = !state.summoned || i == 1;
			strips[i].xRot = 0.17F + 0.24F * state.walkAnimationSpeed + (float) Math.sin(wind + i * 2) * 0.16F;
			strips[i].zRot = (1 - i) * (0.17F + 0.23F * raised);
		}
	}
}
