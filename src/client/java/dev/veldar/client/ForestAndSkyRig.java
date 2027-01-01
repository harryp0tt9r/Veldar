package dev.veldar.client;

import static dev.veldar.client.DryWindModel.ease;
import static dev.veldar.client.MasterRig.box;
import static dev.veldar.client.MasterRig.more;
import static dev.veldar.client.MasterRig.part;

import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.model.geom.builders.CubeListBuilder;
import net.minecraft.client.model.geom.builders.PartDefinition;

import dev.veldar.shrine.DryWindSpirit.Phase;

/** The forester and the courier. Their skins share the MasterRig grid but reserve
 * individual cells for the face, chest, boots, mantle, and axe or waymark. */
final class ForestAndSkyRig {
	private static final int FACE = 0, CLOTH = 1, STEEL = 2, TRIM = 3, LIGHT = 4, WOOD = 5, EDGE = 6,
		LEATHER = 7, CREST = 8, TRAIN = 9, IRON = 10, BOOT = 11, BARK = 12, CHEST = 13, WHITE = 14;

	static void build(PartDefinition root, String id) {
		boolean forest = id.equals("windfall");
		int w = forest ? 10 : 8;
		var tunic = box(CHEST, -w/2, -10, -3, w, 11, 6);
		more(tunic, LEATHER, -w/2-.5F, -1, -3.5F, w+1, 2, 7);
		more(tunic, TRIM, -1.5F, -1, -4, 3, 2, 1);
		if (!forest) {
			more(tunic, CLOTH, -5, -11, -4, 10, 3, 8);
			more(tunic, TRIM, -5, -10, -4.5F, 3, 3, 2);
		}
		var torso = part(root, id, 0, 10, 0, tunic);
		var mask = box(FACE, -4, -8, -4, 8, 8, 8);
		var flare = part(torso, "flare", 0, -9, 3.5F, CubeListBuilder.create());
		for (int s : new int[]{-1, 1}) {
			var sleeve = box(forest ? BARK : CLOTH, -2, -1, -2, 4, 9, 4);
			more(sleeve, LEATHER, -1.5F, 8, -1.5F, 3, 3, 3);
			more(sleeve, TRIM, -2.5F, 6, -2.5F, 5, 1, 5);
			var arm = part(torso, s < 0 ? "right" : "left", s * (w/2+1.5F), -9, 0, sleeve);
			var leg = box(BOOT, -2, 0, -2, 4, 11, 4);
			more(leg, LEATHER, -2, 10, -3.5F, 4, 3, 6);
			more(leg, forest ? IRON : EDGE, -2.5F, 9, -2.5F, 5, 2, 5);
			if (forest) {
				// A broken crown of stumps. The cut ends and the high fork are deliberately uneven.
				more(mask, BARK, s*4.5F-1, -10, -1, 2, 6, 2);
				more(mask, WOOD, s*6-2, -10, -1, 4, 2, 2);
				more(mask, TRIM, s*7-1, -11, -1, 2, 1, 2);
				more(mask, BARK, s*7-.5F, -13, -1, 1, 2, 2);
				more(mask, IRON, s*3-1, -4, -4.4F, 2, 5, 1);
				var bark = box(BARK, -3.5F, -2, -3.5F, 7, 5, 7);
				more(bark, CLOTH, -4, -3, -4, 8, 2, 8);
				more(bark, WOOD, -3, -1, -4, 6, 1, 1);
				more(bark, TRIM, -1, -2, -4.2F, 2, 3, 1);
				part(arm, "bark", 0, 0, 0, bark);
				var branch = box(BARK, -1, -8, -1, 2, 9, 2);
				more(branch, TRIM, -1, -8, -1.1F, 2, 1, 2);
				more(branch, LIGHT, -.5F, -7, -1.2F, 1, 4, 1);
				more(branch, WOOD, -s*1.5F-1.5F, -8, -.5F, 3, 1, 1);
				more(branch, LIGHT, -s*2.5F-.5F, -10, -.5F, 1, 2, 1);
				more(branch, LIGHT, -.5F, -11, -.5F, 1, 5, 1);
				more(branch, TRIM, s*1.5F-1.5F, -6, -.5F, 3, 1, 1);
				more(branch, LIGHT, s*2.5F-.5F, -8, -.5F, 1, 2, 1);
				part(flare, s < 0 ? "r" : "l", s*5, 0, 0, branch);
			} else {
				// Swept temple feathers, spurs and a pair of articulated messenger pennants.
				more(mask, STEEL, s*4.5F-.5F, -7, -3, 1, 3, 9);
				more(mask, EDGE, s*5-.5F, -8, 1, 1, 2, 8);
				more(mask, WHITE, s*5-.5F, -9, 5, 1, 1, 6);
				more(leg, CREST, -2, 3, -2.75F, 4, 5, 1);
				more(leg, TRIM, s*2.5F-.5F, 7, 0, 1, 2, 5);
				more(leg, LIGHT, s*2.5F-.5F, 6, 3, 1, 1, 4);
				var ribbon = box(TRAIN, -1.5F, 0, 0, 3, 10, 1);
				var train = part(torso, s < 0 ? "ribbonR" : "ribbonL", s*2, -9, 4, ribbon);
				part(train, "tip", 0, 10, 0, box(TRAIN, -1.5F, 0, 0, 3, s < 0 ? 11 : 7, 1));
				var wing = box(EDGE, -1, -12, 0, 2, 13, 1);
				more(wing, WHITE, s*2-1, -9, 0, 2, 9, 1);
				more(wing, LIGHT, s*3.5F-.5F, -7, 0, 1, 6, 1);
				more(wing, LIGHT, -.5F, -15, 0, 1, 3, 1);
				part(flare, s < 0 ? "r" : "l", s*3, 0, 1, wing);
			}
			part(torso, s < 0 ? "rightLeg" : "leftLeg", s*2.25F, .5F, 0, leg);
		}
		if (forest) {
			more(mask, TRIM, 4, -12, -1, 1, 2, 2);
			more(mask, BARK, -1, -3, -4.25F, 2, 5, 1);
			more(mask, CLOTH, -4.5F, -8.5F, -4.5F, 9, 3, 9);
			part(torso, "train", 0, -9, 3.5F, box(TRAIN, -5, 0, 0, 10, 17, 1));
			var axe = box(WOOD, -1, -18, -1, 2, 22, 2);
			more(axe, LEATHER, -1.25F, -6, -1.25F, 2, 5, 2);
			more(axe, TRIM, -1.5F, 3, -1.5F, 3, 2, 3);
			more(axe, CREST, -7, -18, -1.5F, 10, 6, 3);
			more(axe, IRON, -2, -19, -2, 4, 8, 4);
			more(axe, TRIM, -1, -17, -2.4F, 2, 4, 1);
			more(axe, STEEL, -10, -19, -1, 4, 9, 2);
			more(axe, EDGE, -11, -19, -.5F, 2, 11, 1);
			more(axe, STEEL, -9, -10, -1, 2, 2, 2);
			part(torso.getChild("right"), "tool", 0, 9, 0, axe);
		} else {
			more(mask, STEEL, -4.5F, -8.5F, -4.5F, 9, 3, 9);
			more(mask, EDGE, -1.5F, -6, -5, 3, 2, 2);
			more(mask, TRIM, -1, -5, -6.5F, 2, 2, 2);
			more(mask, WHITE, -.5F, -4, -7.5F, 1, 2, 2);
		}
		part(torso, "head", 0, -10, 0, mask);
	}

	static void animate(ModelPart torso, DryWindRenderer.State state, float rise, float ready) {
		boolean forest = state.master.equals("windfall");
		float t = state.elapsed;
		float wave = (float) Math.sin(state.ageInTicks * (forest ? .11F : .22F));
		float step = (float) Math.sin(state.walkAnimationPos * .7F) * state.walkAnimationSpeed;
		float flare = state.phase == Phase.TRANSITION ? ease(t / (.6F * state.duration)) : state.secondPhase ? 1 : 0;
		float burst = state.phase == Phase.TRANSITION ? (float) Math.sin(Math.PI * Math.min(1, t / state.duration)) : 0;
		float recovery = state.phase == Phase.RECOVER ? 1 - ease(t / state.duration) : 0;
		var fan = torso.getChild("flare");
		fan.visible = flare > 0;
		fan.yScale = flare * (forest ? 1.65F : 1);
		float spread = forest ? .65F + .15F * burst : 1.15F + .24F * wave + .35F * burst;
		var right = torso.getChild("right");
		var left = torso.getChild("left");
		var leg = torso.getChild("rightLeg");
		var other = torso.getChild("leftLeg");
		if (forest) fan.xScale = 1.32F;
		float turn = 0;
		if (forest) {
			// Start each downswing four ticks before contact. Turn only after the blade passes.
			float hit = recovery;
			if (state.phase == Phase.TECHNIQUE) {
				hit = ease((t - state.duration + 5) / 5);
				ready = ease(t / 9) * (1 - hit);
				turn = (float) (2 * Math.PI) * hit;
			} else if (state.phase == Phase.WINDUP) {
				hit = ease((t - state.duration + 4) / 4);
				ready *= 1 - hit;
			} else if (state.phase == Phase.STRIKE) {
				// Both tempos keep the second downswing six ticks before recovery.
				int secondContact = state.duration - 6;
				float strokeTick = t <= secondContact ? t * 17 / secondContact : t - secondContact + 17;
				ready = ease((strokeTick - 3) / 9) * (1 - ease((strokeTick - 13) / 4));
				hit = 1 - ready;
				turn = (float) Math.PI * (ease((strokeTick - 3) / 10) + ease((strokeTick - 18) / 5));
			}
			torso.y += wave * .32F + 1.3F * rise + 1.15F * hit - .8F * burst;
			torso.yRot = .66F * ready - .62F * hit;
			torso.xRot = .08F + .37F * rise - .12F * ready + .33F * hit - .3F * burst;
			right.xRot = -.45F - 1.64F * ready - 1.18F * hit - .75F * burst;
			right.zRot = .32F + .39F * ready - .47F * hit + .48F * burst;
			left.xRot = -.32F - .88F * ready + .58F * hit - .4F * rise;
			left.zRot = -.33F - .34F * hit - 1.12F * burst;
			var axe = right.getChild("tool");
			axe.xRot = -right.xRot - torso.xRot + .46F - .65F * ready + 1.25F * hit;
			axe.yRot = 1.17F * hit;
			axe.zRot = -.36F + .41F * hit - .15F * rise;
			leg.xRot = .08F + .48F * step + .28F * ready - .64F * hit;
			other.xRot = .08F - .48F * step - .48F * ready + .14F * hit;
			leg.zRot = .16F;
			other.zRot = -.16F;
			torso.getChild("train").xRot = .27F + .08F * wave + .48F * hit + .42F * burst;
		} else {
			float dash = state.phase == Phase.STRIKE ? 1 : recovery;
			if (state.phase == Phase.STRIKE) ready = 1 - ease(t / 2);
			float run = .94F * step + dash * (float) Math.sin(Math.min(t, 10) * Math.PI / 5);
			float lean = .16F + .62F * ready + .82F * dash * (1 - ready) + .28F * rise;
			torso.xRot = lean;
			torso.y += .68F * wave + 1.85F * ready - 2.8F * burst - 1.35F * dash - .55F * flare;
			torso.zRot = .07F * wave + .16F * ready;
			leg.xRot = run - ready - lean + .43F * dash - .88F * burst;
			other.xRot = -run + ready - lean + .43F * dash + .36F * burst;
			left.xRot = -.55F + run - 1.32F * ready + .83F * dash;
			right.xRot = -.55F - run + 1.05F * ready + .83F * dash;
			right.zRot = .24F + 1.03F * (rise + burst);
			left.zRot = -right.zRot;
			float fold = Math.max(ready, dash);
			fan.xRot = -lean - .42F - 1.04F * fold;
			spread *= 1 - .86F * fold;
			if (state.phase == Phase.TECHNIQUE) {
				float gathering = ease(t / 10);
				float gust = ease((t - state.duration + 4) / 4);
				fan.xRot = -.8F * gathering + .8F * gust;
				spread = .35F + .9F * (1 - gathering) + 1.5F * gust;
				right.zRot = .35F + .75F * gathering + .7F * gust;
				left.zRot = -right.zRot;
			}
			for (int s = -1; s <= 1; s += 2) {
				var ribbon = torso.getChild(s < 0 ? "ribbonR" : "ribbonL");
				ribbon.xRot = .81F + .7F * fold - lean;
				ribbon.zRot = s * (.73F - .55F * fold + .13F * wave);
				ribbon.getChild("tip").xRot = .3F * (float) Math.sin(state.ageInTicks * .24F + s);
				ribbon.getChild("tip").zRot = .31F * wave;
			}
		}
		fan.getChild("r").zRot = -spread;
		fan.getChild("l").zRot = spread;
		var head = torso.getChild("head");
		head.xRot = (float) Math.toRadians(state.xRot) - torso.xRot + .64F * rise - .39F * burst;
		head.yRot = (float) Math.toRadians(state.yRot) - torso.yRot;
		torso.yRot += turn;
	}
}
