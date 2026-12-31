package dev.veldar.client;

import static dev.veldar.client.DryWindModel.ease;

import dev.veldar.shrine.DryWindSpirit.Phase;
import dev.veldar.shrine.TowerSpiritAttacks;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.model.geom.PartPose;
import net.minecraft.client.model.geom.builders.CubeListBuilder;
import net.minecraft.client.model.geom.builders.PartDefinition;

/** A ship jumper. The body pitches into the server's arc, the heel leads the landing. */
final class StarfallModel {
	static void build(PartDefinition root) {
		var body = root.addOrReplaceChild("starfall", CubeListBuilder.create()
			.texOffs(0, 0).addBox(-4, -10, -2.5F, 8, 11, 5)
			.texOffs(0, 44).addBox(-4.5F, -1, -3, 9, 1, 6)
			.texOffs(40, 44).addBox(-5, -11, -3, 10, 3, 6)
			.texOffs(0, 68).addBox(-1, -10.5F, -3.5F, 2, 2, 1), PartPose.offset(0, 9, 0));
		body.addOrReplaceChild("hood", CubeListBuilder.create()
			.texOffs(28, 0).addBox(-4, -8, -4, 8, 8, 8)
			.texOffs(40, 44).addBox(-3, -9, -3, 6, 1, 7)
			.texOffs(0, 44).addBox(-1, -10, -3, 2, 2, 6)
			.texOffs(80, 44).addBox(-1, -8, 4, 2, 3, 4), PartPose.offset(0, -10, -.5F));
		for (int side : new int[]{-1, 1}) {
			body.addOrReplaceChild("arm" + side, CubeListBuilder.create()
				.texOffs(62, 0).addBox(-1.5F, -1, -1.5F, 3, 11, 3)
				.texOffs(80, 44).addBox(-2, -1.5F, -2, 4, 3, 4)
				.texOffs(0, 44).addBox(-2, 7, -2, 4, 1, 4), PartPose.offset(5.5F * side, -9, 0));
			var leg = body.addOrReplaceChild("leg" + side, CubeListBuilder.create()
				.texOffs(76, 0).addBox(-1.5F, 0, -1.5F, 3, 10, 3)
				.texOffs(0, 20).addBox(-2, 6, -2, 4, 4, 5)
				.texOffs(20, 20).addBox(-2, 10, -5, 4, 4, 8)
				.texOffs(0, 44).addBox(-2.5F, 5, -2.5F, 5, 2, 6)
				.texOffs(0, 68).addBox(-2, 13, 3, 4, 1, 1), PartPose.offset(2.4F * side, 0, 0));
			leg.addOrReplaceChild("spur", CubeListBuilder.create()
				.texOffs(0, 44).addBox(-1, -7, 0, 2, 8, 2)
				.texOffs(0, 68).addBox(-.5F, -9, .5F, 1, 3, 1)
				.texOffs(0, 68).addBox(-2, -6, .5F, 4, 1, 1), PartPose.offset(1.6F * side, 10, 3));
			var sash = body.addOrReplaceChild("sash" + side, CubeListBuilder.create()
				.texOffs(46, 20).addBox(-2, 0, 0, 4, 12, 1), PartPose.offset(side * 2.5F, -10, 3));
			sash.addOrReplaceChild("tip", CubeListBuilder.create()
				.texOffs(58, 20).addBox(-1.5F, 0, 0, 3, 8, 1)
				.texOffs(0, 68).addBox(-.5F, 8, 0, 1, 2, 1), PartPose.offset(0, 12, 0));
		}
	}

	static void animate(ModelPart body, DryWindRenderer.State state, float bow, float crouch, float land) {
		float t = state.elapsed;
		float wave = (float) Math.sin(state.ageInTicks * .16F);
		float step = (float) Math.sin(state.walkAnimationPos * .72F) * state.walkAnimationSpeed;
		float flight = 0;
		float dive = 0;
		float echo = 0;
		float unfold = state.secondPhase ? 1 : 0;
		if (state.phase == Phase.TRANSITION) {
			unfold = ease(t / state.duration);
			bow = (float) Math.sin(Math.PI * unfold);
		}
		if (state.phase == Phase.STRIKE) {
			int ground = TowerSpiritAttacks.landingTick(state.secondPhase);
			crouch = 1 - ease(t / 3);
			land = ease((t - ground + 2) / 2);
			flight = 1 - crouch - land;
			dive = flight * ease((t - ground * .38F) / (ground * .4F));
			if (state.secondPhase && state.duration > TowerSpiritAttacks.TRAIL_TICK) {
				float trail = t - TowerSpiritAttacks.TRAIL_TICK;
				echo = ease((trail + 7) / 6) - ease(trail / 5);
			}
		}
		float bend = crouch + land;
		body.y += .28F * wave + 2.1F * crouch + .75F * land + .62F * bow;
		body.xRot = .12F + .44F * bend + .44F * flight - .73F * dive - .3F * echo;
		body.getChild("hood").xRot = .34F * bow - body.xRot + .46F * dive;
		body.getChild("arm-1").xRot = .38F * crouch - 1.53F * land - .6F * bow;
		body.getChild("arm1").xRot = .68F * crouch + .43F * land - 2.52F * echo;
		body.getChild("leg-1").xRot = -.18F - 1.24F * crouch - 1.47F * flight + .97F * dive - .97F * land + .44F * step;
		body.getChild("leg1").xRot = .14F + .2F * crouch + .58F * land + .45F * flight - .44F * step;
		for (int side = -1; side <= 1; side += 2) {
			body.getChild("arm" + side).zRot = -side * (.2F + .79F * bow + 1.3F * flight - .73F * dive + .18F * bend);
			var leg = body.getChild("leg" + side);
			leg.zRot = -side * (.12F + .17F * bend);
			var spur = leg.getChild("spur");
			spur.xRot = -.44F - .65F * flight;
			spur.zRot = side * unfold * (1.13F + .23F * wave);
			var sash = body.getChild("sash" + side);
			sash.xRot = .29F + .09F * wave + 1.1F * flight + .62F * dive + .24F * bend;
			sash.zRot = -side * (.24F + .12F * wave + .35F * unfold);
			sash.getChild("tip").xRot = -.18F + .21F * (float) Math.sin(state.ageInTicks * .16F - side) + .36F * dive;
		}
	}
}
