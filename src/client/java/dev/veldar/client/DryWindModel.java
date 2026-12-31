package dev.veldar.client;

import net.minecraft.client.model.EntityModel;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.model.geom.PartPose;
import net.minecraft.client.model.geom.builders.CubeListBuilder;
import net.minecraft.client.model.geom.builders.LayerDefinition;
import net.minecraft.client.model.geom.builders.MeshDefinition;

import dev.veldar.shrine.DryWindSpirit;
import dev.veldar.shrine.DryWindSpirit.Attack;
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
		// Split cinders on the mantle share the hot diamond UV of the chest.
		var cinders = body.addOrReplaceChild("cinders", CubeListBuilder.create(), PartPose.offset(0, -6, 1));
		var wisps = body.addOrReplaceChild("wisps", CubeListBuilder.create(), PartPose.ZERO);
		for (int side : new int[]{-1, 1}) {
			for (int i = 0; i < 3; i++) {
				var shard = CubeListBuilder.create()
					.texOffs(6, 27).addBox(-1, -3, -1, 2, 3, 2)
					.texOffs(7, 27).addBox(-.5F, -5, -.5F, 1, 2, 1)
					.texOffs(7, 28).addBox(-.5F, -7, -.5F, 1, 1, 1);
				cinders.addOrReplaceChild("shard" + side + i, shard, PartPose.offsetAndRotation(
					side * (5F + i), i * 1.1F, 0, -.2F, 0, side * (.29F + i * .38F)));
			}
			wisps.addOrReplaceChild("crest" + side, CubeListBuilder.create()
				.texOffs(94, 66).addBox(-1, -8, -1, 2, 8, 2),
				PartPose.offsetAndRotation(4 * side, -10, 0, -.6F, 0, side * .56F));
			wisps.addOrReplaceChild("trail" + side, CubeListBuilder.create()
				.texOffs(94, 66).addBox(-1, -8, -1, 2, 8, 2),
				PartPose.offsetAndRotation(3 * side, 6, 0, 2.46F, 0, side * .48F));
		}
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
		var cinders = body.getChild("cinders");
		cinders.visible = state.secondPhase && !state.summoned;
		body.getChild("wisps").visible = state.summoned;
		if (state.phase == Phase.TRANSITION) {
			float progress = t / state.duration;
			cinders.yScale = ease((progress - .32F) / .32F);
			cinders.visible &= cinders.yScale > 0;
			plantBlade(progress);
		} else if (!state.summoned && (raised > 0 || cut > 0)) {
			attackPose(state, drift);
		}
		if (state.summoned) {
			sword.yScale = .68F;
			sword.zRot = .36F;
			body.xRot += .24F;
			head.xRot -= .24F;
			if (state.phase == Phase.CHANNEL) {
				float focus = ease(t / 4);
				body.xRot += .11F * focus;
				right.xRot -= 1.16F * focus;
				left.xRot -= 1.40F * focus;
				left.zRot *= 1 - focus;
				sword.xRot += .85F * focus;
			}
		}
		for (int i = 0; i < strips.length; i++) {
			strips[i].visible = !state.summoned || i == 1;
			strips[i].xRot = 0.17F + 0.24F * state.walkAnimationSpeed + (float) Math.sin(wind + i * 2) * 0.16F;
			strips[i].zRot = (1 - i) * (0.17F + 0.23F * raised);
		}
	}

	// Draw the hilt up, drive the point into the floor, then stay braced until the release.
	private void plantBlade(float progress) {
		float grip = ease(progress / .22F) * ease((1 - progress) / .2F);
		float drive = ease((progress - .22F) / .13F) * ease((1 - progress) / .21F);
		body.y += (2 - body.y) * grip + drive * 4;
		body.xRot += (.32F - body.xRot) * drive;
		head.xRot += (.46F - head.xRot) * drive;
		right.x += 5 * grip;
		left.x -= 5 * grip;
		right.zRot *= 1 - grip;
		left.zRot *= 1 - grip;
		float arms = -1.57F - body.xRot - .52F * (1 - drive);
		right.xRot += (arms - right.xRot) * grip;
		left.xRot += (arms - left.xRot) * grip;
		sword.xRot += (4.71F - sword.xRot) * grip;
		sword.yRot *= 1 - grip;
		streamer.zRot -= .8F * drive;
	}

	private void attackPose(DryWindRenderer.State state, float drift) {
		float t = state.elapsed / state.duration;
		boolean recovering = state.phase == Phase.RECOVER;
		float weight = switch (state.phase) {
			case WINDUP -> ease(t / .62F);
			case RECOVER -> 1 - ease(t);
			default -> 1;
		};
		float stroke = recovering ? 1 : state.phase == Phase.STRIKE ? ease(t) : 0;
		// Reset to the idle joints first so each style blends back without reversing the stroke.
		body.y = 5 + .65F * drift;
		body.xRot = .05F;
		body.yRot = 0;
		right.zRot = .22F * (1 - weight);
		right.xRot = (-.35F + drift * .05F) * (1 - weight);
		sword.xRot = 2.25F * (1 - weight);
		sword.yRot = .61F * (1 - weight);
		switch (state.attack) {
			case SWEEP -> {
				body.yRot = (.46F - .98F * stroke) * weight;
				right.yRot = (.81F - 1.68F * stroke) * weight;
				right.xRot += (-2.32F + 1.3F * stroke) * weight;
				sword.xRot += (2.79F + .13F * stroke) * weight;
				body.xRot += (.25F * stroke - .13F) * weight;
			}
			case SPIN -> {
				// Start each turn three ticks before impact. Finish in the same stance
				// before the next turn, changing the height of the cut between waves.
				float ticks = switch (state.phase) {
					case WINDUP -> state.elapsed - state.duration;
					case STRIKE -> t * DryWindSpirit.SPIN_STRIKE_TICKS;
					default -> DryWindSpirit.SPIN_STRIKE_TICKS;
				};
				float interval = DryWindSpirit.SPIN_WAVE_INTERVAL;
				float turns = 0;
				for (int wave = 0; wave < 3; wave++) {
					turns += ease((ticks - wave * interval + 3) / 11);
				}
				float lift = ease((ticks - 4) / 6) - ease((ticks - interval - 4) / 6);
				float finish = ease((ticks - interval - 4) / 6);
				body.y += (1.9F - 2 * lift + finish) * weight;
				body.yRot = .84F * weight - (float) (2 * Math.PI * turns);
				right.yRot = 1.32F * weight;
				right.xRot -= (1.5F + .29F * lift - .24F * finish) * weight;
				sword.xRot += 3.14F * weight;
				left.zRot += (-1.52F - left.zRot) * weight;
				left.xRot *= 1 - weight;
				streamer.yRot += 1.23F * weight;
			}
			case THRUST -> {
				if (state.phase == Phase.STRIKE) stroke = ease(t / .34F);
				body.y += (4.8F - 2.8F * stroke) * weight;
				body.z += (2 - 9 * stroke) * weight;
				body.xRot += (.42F + .29F * stroke) * weight;
				right.xRot += (-.82F - 1.05F * stroke) * weight;
				sword.xRot += (2.89F + .44F * stroke) * weight;
				left.xRot += (-1.61F + 2.35F * stroke - left.xRot) * weight;
				left.zRot *= 1 - weight;
				right.x += 2 * weight;
			}
		}
		head.xRot = (float) Math.toRadians(state.xRot) - body.xRot;
		head.yRot = (float) Math.toRadians(state.yRot) - (state.attack == Attack.SPIN ? .84F * weight : body.yRot);
	}
}
