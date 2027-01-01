package dev.veldar.client;

import static dev.veldar.client.DryWindModel.ease;

import dev.veldar.shrine.DryWindSpirit.Phase;
import dev.veldar.shrine.TowerSpiritAttacks;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.model.geom.PartPose;
import net.minecraft.client.model.geom.builders.CubeListBuilder;
import net.minecraft.client.model.geom.builders.PartDefinition;

/** The watch captain carries a hinged pavise. Its leaves lock together for the second thrust. */
final class IronHeartModel {
	static void build(PartDefinition root) {
		var body = root.addOrReplaceChild("iron_heart", CubeListBuilder.create()
			.texOffs(36, 0).addBox(-5.5F, -10, -3.5F, 11, 10, 7)
			.texOffs(40, 68).addBox(-6, -1, -4, 12, 2, 8)
			.texOffs(0, 44).addBox(-2, -1.5F, -4.5F, 4, 3, 1)
			.texOffs(80, 44).addBox(-3, 1, -3.75F, 6, 7, 1)
			.texOffs(0, 44).addBox(-3, 7, -3.9F, 6, 1, 1), PartPose.offset(0, 11, 0));
		body.addOrReplaceChild("helm", CubeListBuilder.create()
			.texOffs(74, 0).addBox(-4.5F, -8, -4, 9, 8, 8)
			.texOffs(40, 44).addBox(-5.5F, -6.5F, -5, 11, 1, 9)
			.texOffs(0, 44).addBox(-3.5F, -9, -3, 7, 1, 6)
			.texOffs(40, 44).addBox(-2.5F, -10, -2, 5, 1, 4)
			.texOffs(0, 44).addBox(-.5F, -11, -1, 1, 2, 2)
			.texOffs(80, 44).addBox(-1, -11, 1, 2, 2, 6), PartPose.offset(0, -10, 0));
		body.addOrReplaceChild("cloak", CubeListBuilder.create()
			.texOffs(86, 22).addBox(-5, 0, 0, 10, 18, 1), PartPose.offset(0, -9, 3.6F));
		// Independent waist pivot keeps the broad front normal aligned with the damage sector.
		var shield = body.addOrReplaceChild("pavise", CubeListBuilder.create()
			.texOffs(0, 0).addBox(-7, -8, -2, 14, 17, 3)
			.texOffs(0, 44).addBox(-6, -9, -2, 12, 1, 3)
			.texOffs(40, 44).addBox(-4, -10, -2, 8, 1, 3)
			.texOffs(0, 44).addBox(-5, 9, -2, 10, 1, 3)
			.texOffs(40, 68).addBox(-4, -1, 1, 8, 2, 2), PartPose.offset(7, 0, -8));
		for (int side : new int[]{-1, 1}) {
			body.addOrReplaceChild("arm" + side, CubeListBuilder.create()
				.texOffs(0, 22).addBox(-3, -2, -3.5F, 6, 6, 7)
				.texOffs(28, 22).addBox(-2.5F, 4, -2.5F, 5, 6, 5)
				.texOffs(40, 68).addBox(-2, 10, -2, 4, 2, 4), PartPose.offset(side * 7.5F, -9, 0));
			body.addOrReplaceChild("leg" + side, CubeListBuilder.create()
				.texOffs(50, 22).addBox(-2.5F, 0, -2.5F, 5, 9, 5)
				.texOffs(40, 44).addBox(-2.5F, 9, -4, 5, 3, 7), PartPose.offset(side * 2.8F, 0, 0));
			shield.addOrReplaceChild("leaf" + side, CubeListBuilder.create()
				.texOffs(72, 22).addBox(side > 0 ? 0 : -5, -6, 0, 5, 13, 1)
				.texOffs(0, 44).addBox(side > 0 ? 4 : -5, -7, -.25F, 1, 15, 2),
				PartPose.offset(side * 7, 0, -1.5F));
		}
	}

	static void animate(ModelPart body, DryWindRenderer.State state, float bow, float guard, float impact) {
		float t = state.elapsed;
		float wave = (float) Math.sin(state.ageInTicks * .11F);
		float step = (float) Math.sin(state.walkAnimationPos * .72F) * state.walkAnimationSpeed;
		float open = state.secondPhase ? 1 : 0;
		float jab = 0;
		if (state.phase == Phase.TRANSITION) {
			open = ease(t / state.duration);
			guard = (float) Math.sin(Math.PI * open);
		}
		// Draw back behind the shield, then drive it forward on the last two ticks before contact.
		if (state.phase == Phase.TECHNIQUE) {
			impact = ease((t - state.duration + 4) / 4);
			guard = ease(t / 8) * (1 - impact);
			jab = impact;
		} else if (state.phase == Phase.WINDUP) {
			impact = ease((t - state.duration + 2) / 2);
			guard *= 1 - impact;
		} else if (state.phase == Phase.STRIKE) {
			float echo = t - TowerSpiritAttacks.SHIELD_ECHO_TICK;
			guard = open * (ease((t - 3) / 5) - ease((echo + 2) / 2));
			impact = 1 - guard;
			jab = open * ease((echo + 3) / 3);
		} else if (state.phase == Phase.RECOVER) {
			jab = open * impact;
		}
		float brace = guard + impact;
		body.y += .18F * wave + .55F * guard + .65F * bow;
		body.xRot = .25F * bow - .09F * guard + .2F * impact;
		body.z -= 2 * impact;
		body.getChild("helm").xRot = .36F * bow - body.xRot + .12F * guard;
		body.getChild("cloak").xRot = .18F + .08F * wave + .35F * impact;
		var shield = body.getChild("pavise");
		shield.x -= 7 * brace + 2 * bow;
		shield.y -= 4 * guard + 2 * impact;
		shield.z -= 2 * guard + 5 * impact + 2 * jab;
		shield.yRot = -.38F * (1 - brace);
		shield.xRot = -body.xRot;
		shield.zRot = .14F * (1 - brace);
		body.getChild("arm1").xRot = -.77F - .4F * guard - .63F * impact;
		body.getChild("arm1").yRot = .46F * brace;
		body.getChild("arm-1").xRot = -.24F - .92F * brace - .72F * bow;
		body.getChild("arm-1").yRot = -.45F * brace - .55F * bow;
		body.getChild("leg1").xRot = -.2F - .34F * brace + step * .4F;
		body.getChild("leg-1").xRot = .15F + .22F * guard - step * .4F;
		float fold = 1.52F - open * (1.14F - .85F * jab);
		shield.getChild("leaf1").yRot = -fold;
		shield.getChild("leaf-1").yRot = fold;
	}
}
