package dev.veldar.client;

import static dev.veldar.client.DryWindModel.ease;

import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.model.geom.PartPose;
import net.minecraft.client.model.geom.builders.CubeListBuilder;
import net.minecraft.client.model.geom.builders.PartDefinition;

import dev.veldar.shrine.DryWindSpirit.Phase;

/** The origin of each rig is the waist. Tools pivot at the hand, boots at the hip. */
final class MasterRig {
	static final String[] NAMES = {"windfall", "storm_petrel", "earth_rumble", "great_serpent", "iron_heart",
		"night_hag", "lodestar", "snake_tongue", "starfall"};

	// Each swatch in the 128² skins is 40×24, including the unfolded sides of a cuboid.
	private static final int SHADE = 0, CLOTH = 1, STEEL = 2, TRIM = 3, FIRE = 4, WOOD = 5, EDGE = 6,
		LEATHER = 7, COAT = 9, IRON = 10, BRASS = 11, BARK = 12, BROCADE = 13, WHITE = 14;

	private static CubeListBuilder box(int swatch, float x, float y, float z, int w, int h, int d) {
		return more(CubeListBuilder.create(), swatch, x, y, z, w, h, d);
	}

	private static CubeListBuilder more(CubeListBuilder cubes, int swatch, float x, float y, float z, int w, int h, int d) {
		return cubes.texOffs(swatch % 3 * 40, swatch / 3 * 24).addBox(x, y, z, w, h, d);
	}

	private static PartDefinition part(PartDefinition parent, String name, float x, float y, float z, CubeListBuilder cubes) {
		return parent.addOrReplaceChild(name, cubes, PartPose.offset(x, y, z));
	}

	static void build(PartDefinition root, String id) {
		boolean heavy = id.equals("iron_heart") || id.equals("windfall");
		boolean runner = id.equals("storm_petrel") || id.equals("starfall");
		int width = heavy ? 10 : 8;
		var tunic = box(BROCADE, -width/2, -10, -2.5F, width, 11, 5);
		more(tunic, LEATHER, -width/2-.5F, -1, -3, width+1, 2, 6);
		more(tunic, TRIM, -1.5F, -1, -3.5F, 3, 2, 1);
		var torso = part(root, id, 0, 10, 0, tunic);
		var mask = box(SHADE, -3.5F, -7, -3.5F, 7, 7, 7);
		more(mask, COAT, -4, -8, -4, 8, 3, 8);
		more(mask, IRON, -3, -3, -4, 6, 3, 1);
		for (int side : new int[]{-1, 1}) {
			more(mask, FIRE, side*2-1, -4.8F, -4, 2, 1, 1);
			more(mask, CLOTH, side*3.5F-.5F, -6, -4, 1, 7, 8);
			var sleeve = box(heavy ? IRON : COAT, -2, -1, -2, 4, 9, 4);
			more(sleeve, LEATHER, -1.5F, 8, -1.5F, 3, 3, 3);
			more(sleeve, TRIM, -2.5F, 6, -2.5F, 5, 1, 5);
			part(torso, side < 0 ? "right" : "left", side * (width/2+1.5F), -9, 0, sleeve);
			var leg = box(runner ? IRON : BROCADE, -2, 0, -2, 4, runner ? 10 : 11, 4);
			if (runner) {
				more(leg, LEATHER, -2, 9, -4, 4, 3, 6);
				more(leg, TRIM, -2.5F, 8, -2.5F, 5, 2, 5);
				more(leg, FIRE, -2, 11, -4.2F, 4, 1, 1);
				if (id.equals("starfall")) {
					for (int i = 0; i < 3; i++)
						more(leg, i == 0 ? FIRE : EDGE, side*(2.5F+i)-1.5F, 7-i*2, 1+i, 3, 2, 5);
				} else {
					more(leg, STEEL, -2, 2, -3, 4, 4, 2);
					more(leg, FIRE, -1, 3, -3.2F, 2, 1, 1);
				}
			}
			part(torso, side < 0 ? "rightLeg" : "leftLeg", side*2.25F, .5F, 0, leg);
		}
		var head = part(torso, "head", 0, -10, 0, mask);
		var right = torso.getChild("right");
		var left = torso.getChild("left");
		var tool = CubeListBuilder.create();
		var crest = CubeListBuilder.create();
		var mantle = CubeListBuilder.create();
		var train = CubeListBuilder.create();
		switch (id) {
			case "windfall" -> {
				// Split antlers, layered bark pauldrons and a bearded axe.
				for (int s : new int[]{-1, 1}) {
					more(crest, BARK, s*4.5F-1, -10, -1, 2, 6, 2);
					more(crest, WOOD, s*6-2, -10, -1, 4, 2, 2);
					more(crest, TRIM, s*7-.5F, -13, -1, 1, 3, 2);
					more(mantle, BARK, s*6-3, -11, -3, 6, 4, 6);
					more(mantle, CLOTH, s*6-3.5F, -12, -3.5F, 7, 2, 7);
				}
				more(tool, WOOD, -1, -18, -1, 2, 21, 2);
				more(tool, IRON, -6, -18, -1.5F, 9, 5, 3);
				more(tool, STEEL, -9, -19, -1, 4, 8, 2);
				more(tool, EDGE, -10, -19, -.5F, 2, 10, 1);
				more(tool, TRIM, -1, -17, -2, 2, 3, 1);
				more(train, COAT, -5, 0, 0, 10, 16, 1);
			}
			case "storm_petrel" -> {
				more(crest, STEEL, -4.5F, -8.5F, -4.5F, 9, 3, 9);
				more(crest, TRIM, -1, -6, -6, 2, 3, 2);
				for (int s : new int[]{-1, 1}) {
					more(crest, TRIM, s*4.5F-.5F, -7, -2, 1, 3, 8);
					more(crest, EDGE, s*5.5F-1.5F, -9, 3, 3, 2, 6);
					more(train, s < 0 ? TRIM : CLOTH, s*1.5F-1.5F, 0, 0, 3, s < 0 ? 21 : 15, 1);
				}
				more(mantle, TRIM, -5, -11, -4, 10, 2, 8);
			}
			case "earth_rumble" -> {
				more(crest, BARK, -6, -6.5F, -5.5F, 12, 1, 8);
				more(crest, WOOD, -4.5F, -9, -4, 9, 3, 8);
				more(crest, TRIM, -4.5F, -8, -4.1F, 9, 1, 1);
				more(mantle, BARK, -3.5F, -8, -3.1F, 7, 16, 1);
				more(mantle, BRASS, -3.5F, 6, -3.2F, 7, 1, 1);
				more(mantle, TRIM, -2.5F, -5, -3.35F, 5, 1, 1);
				more(mantle, TRIM, -.5F, -7, -3.4F, 1, 5, 1);
				more(tool, WOOD, -1, -12, -1, 2, 21, 2);
				more(tool, BRASS, -2.5F, -13, -1, 5, 2, 2);
				more(tool, STEEL, -3.5F, 6, -1.5F, 7, 6, 2);
				more(tool, EDGE, -2.5F, 12, -1, 5, 1, 1);
				more(tool, TRIM, -1, 6, -2, 2, 4, 1);
			}
			case "great_serpent" -> {
				more(crest, IRON, -5, -7, -5, 10, 2, 9);
				more(crest, STEEL, -4, -9, -4, 8, 2, 8);
				more(crest, BRASS, -2, -9, -6, 4, 4, 2);
				more(crest, WHITE, -1, -8, -6.5F, 2, 2, 1);
				for (int i = 0; i < 5; i++)
					more(mantle, i == 2 ? FIRE : BRASS, i*1.5F-4, i*1.5F-9, -3.5F, 2, 2, 2);
				more(tool, BARK, -1, -16, -1, 2, 21, 2);
				more(tool, STEEL, -5, -16, -1.5F, 10, 3, 3);
				for (int s : new int[]{-1,1}) {
					more(tool, BRASS, s*6-1.5F, -15, -1, 3, 3, 2);
					more(tool, FIRE, s*7.5F-1, -13, -.5F, 2, 3, 1);
				}
				more(train, BARK, -4, 0, 0, 8, 9, 5);
			}
			case "iron_heart" -> {
				more(crest, STEEL, -4.5F, -8.5F, -4.5F, 9, 3, 9);
				more(crest, TRIM, -1, -6, -5, 2, 5, 2);
				more(crest, CLOTH, -1, -12, -3, 2, 4, 9);
				more(mantle, IRON, -5.5F, -10, -3.5F, 11, 8, 7);
				more(mantle, STEEL, -6, -10, -4, 12, 4, 8);
				for (int s : new int[]{-1, 1}) {
					more(mantle, STEEL, s*7-3, -11, -3.5F, 6, 5, 7);
					more(mantle, TRIM, s*7-3, -7, -3.6F, 6, 1, 1);
					more(mantle, FIRE, s*1.5F-1, -8, -4.5F, 2, 2, 1);
				}
				more(mantle, FIRE, -1.5F, -7, -4.5F, 3, 2, 1);
				more(mantle, FIRE, -.5F, -5, -4.5F, 1, 1, 1);
				var shield = box(IRON, -5.5F, -8, -2, 11, 15, 3);
				more(shield, STEEL, -4.5F, 7, -2, 9, 2, 3);
				more(shield, TRIM, -6, -8, -2.5F, 12, 1, 4);
				more(shield, TRIM, -1, -7, -2.5F, 2, 15, 1);
				more(shield, TRIM, -5.5F, -2, -2.5F, 11, 2, 1);
				more(shield, CLOTH, -2.5F, -3.5F, -3, 5, 5, 1);
				more(shield, FIRE, -1, -2, -3.5F, 2, 2, 1);
				part(left, "shield", 1, 8, -3, shield);
				more(train, CLOTH, -5, 0, 0, 10, 20, 1);
			}
			case "night_hag" -> {
				more(crest, IRON, -4.5F, -8.5F, -4.5F, 9, 3, 9);
				more(crest, STEEL, -.5F, -10, -5, 1, 9, 6);
				for (int s : new int[]{-1, 1}) {
					more(crest, TRIM, s*4.5F-.5F, -12, -3, 1, 7, 4);
					more(crest, IRON, s*4-1, -4, -4.5F, 2, 6, 6);
					more(train, COAT, s*4-2, 0, 0, 4, 21, 1);
				}
				more(mantle, CLOTH, -6, -11, -4, 12, 3, 8);
				more(tool, TRIM, -3, -1, -3, 6, 1, 6);
				more(tool, EDGE, -1, -6, -1, 2, 5, 2);
				more(tool, FIRE, -1, -8, -1, 2, 2, 2);
				more(tool, WHITE, -.5F, -9, -.5F, 1, 2, 1);
			}
			case "lodestar" -> {
				more(crest, CLOTH, -4.5F, -8.5F, -4.5F, 9, 3, 9);
				more(crest, TRIM, -5, -6, -5, 10, 1, 9);
				more(crest, WHITE, -1, -7, -5.5F, 2, 2, 1);
				more(mantle, TRIM, -6, -10, -3.5F, 12, 2, 7);
				more(mantle, TRIM, -2.5F, -8, -4, 5, 5, 2);
				more(mantle, FIRE, -1.5F, -7, -4.5F, 3, 3, 1);
				more(tool, WOOD, -1, -12, -1, 2, 22, 2);
				more(tool, BRASS, -2, -13, -2, 4, 2, 4);
				more(tool, TRIM, -1, -23, -1, 2, 10, 2);
				more(tool, TRIM, -5, -19, -1, 10, 2, 2);
				more(tool, FIRE, -2, -20, -2, 4, 4, 4);
				more(tool, WHITE, -1, -19, -2.5F, 2, 2, 1);
				more(train, BROCADE, -6, 0, 0, 12, 21, 1);
			}
			case "snake_tongue" -> {
				more(crest, CLOTH, -4.5F, -8.5F, -5, 9, 3, 9);
				more(crest, COAT, -3, -10, -3, 6, 2, 6);
				more(crest, TRIM, -1, -6, -6, 2, 2, 2);
				for (int s : new int[]{-1, 1}) {
					more(crest, EDGE, s*2-.5F, -3, -4.5F, 1, 3, 1);
					more(tool, WOOD, -1, s*6-3, -1, 2, 6, 2);
					more(tool, TRIM, -1, s*10-2, 0, 2, 4, 3);
					more(tool, WOOD, -1, s*13-2, 2, 2, 4, 3);
					more(tool, FIRE, -1, s*14-1, 5, 2, 2, 2);
				}
				more(tool, BARK, -1, -3, -1, 2, 6, 2);
				more(train, BARK, -2, 0, 0, 4, 12, 4);
				for (int i = 0; i < 3; i++)
					more(train, EDGE, i-1.5F, -6+i, 1, 1, 6, 1);
			}
			case "starfall" -> {
				more(crest, STEEL, -4.5F, -8.5F, -4.5F, 9, 3, 9);
				more(crest, TRIM, -4.5F, -6.5F, -4.6F, 9, 1, 9);
				more(crest, TRIM, -.5F, -10, -5, 1, 5, 1);
				for (int s : new int[]{-1, 1}) {
					more(mantle, IRON, s*5-2, -11, -3, 4, 4, 6);
					more(mantle, TRIM, s*5-2, -9, -3.2F, 4, 1, 1);
					more(train, STEEL, s*4-1, -4, 0, 2, 10, 3);
					more(train, FIRE, s*4-1, 6, 0, 2, 2, 3);
				}
			}
			default -> throw new IllegalArgumentException(id);
		}
		part(head, "crest", 0, 0, 0, crest);
		part(torso, "mantle", 0, 0, 0, mantle);
		part(torso, "train", 0, -9, 3, train);
		var grip = part(right, "tool", 0, 9, 0, tool);
		if (id.equals("snake_tongue")) {
			part(grip, "upper", 0, -14, 6, box(EDGE, -.25F, 0, -.25F, 1, 14, 1));
			part(grip, "lower", 0, 14, 6, box(EDGE, -.25F, -14, -.25F, 1, 14, 1));
			part(grip, "arrow", 0, 0, -7, box(FIRE, -.5F, -.5F, 0, 1, 1, 18));
		}
	}

	static void animate(ModelPart torso, DryWindRenderer.State state, float rise, float ready, float hit) {
		var head = torso.getChild("head");
		var right = torso.getChild("right");
		var left = torso.getChild("left");
		var tool = right.getChild("tool");
		var train = torso.getChild("train");
		var leg = torso.getChild("rightLeg");
		var other = torso.getChild("leftLeg");
		float time = state.ageInTicks * .14F;
		float wave = (float) Math.sin(time);
		float step = (float) Math.sin(state.walkAnimationPos * .7F) * state.walkAnimationSpeed;
		torso.y += wave * .55F + rise * 1.25F;
		torso.xRot = .04F + .15F * state.walkAnimationSpeed;
		right.zRot = .23F;
		left.zRot = -.23F;
		right.xRot = -.3F + .05F * wave;
		left.xRot = -.27F - .07F * wave;
		leg.xRot = .12F + step * .3F;
		other.xRot = .12F - step * .3F;
		train.xRot = .25F + .12F * wave + .35F * state.walkAnimationSpeed;

		// Match the long strikes in ShrineAttacks. The second axe cut lands behind the forester.
		float turn = 0;
		if (state.phase == Phase.STRIKE) {
			float t = state.elapsed;
			switch (state.master) {
				case "windfall" -> {
					turn = (float) Math.PI * (ease((t - 3) / 11) + ease((t - 17) / 6));
					ready = 1 - ease(t / 3) + ease((t - 5) / 8) * (1 - ease((t - 15) / 3));
				}
				case "great_serpent" -> ready = 1 - ease(t / 3)
					+ .55F * (ease((t - 3) / 3) - ease((t - 6) / 3) + ease((t - 10) / 3) - ease((t - 13) / 3));
				case "starfall" -> ready = 1 - ease((t - 6) / 5);
				default -> ready = 1 - ease(t / 3);
			}
			hit = 1 - ready;
		}
		switch (state.master) {
			case "windfall" -> {
				torso.yRot = .55F * ready - .62F * hit;
				torso.xRot += .36F * hit;
				right.xRot -= 1.94F * ready + .93F * hit;
				right.zRot += .52F * ready - .65F * hit;
				right.yRot = .82F * ready;
				left.xRot -= .8F * ready;
				tool.xRot = -right.xRot + .46F - .8F * ready + 1.16F * hit;
				tool.zRot = -.3F + .85F * hit;
			}
			case "storm_petrel" -> {
				float run = .9F * step + hit * (float) Math.sin(time*8);
				torso.xRot += .56F * ready + .66F * hit;
				torso.y += 2 * ready;
				leg.xRot = run - ready;
				other.xRot = -run + ready;
				left.xRot = -.6F + run - 1.2F * ready;
				right.xRot = -.6F - run + .97F * ready;
				train.xRot += .62F + .55F * (ready + hit);
				train.zRot = -1.08F + wave * .2F;
				train.yRot = .54F;
			}
			case "earth_rumble" -> {
				torso.y += 1.5F + 2 * hit - 2 * ready;
				torso.xRot += .12F + .2F * hit;
				right.xRot = -.5F - 1.48F * ready;
				tool.xRot = -right.xRot - torso.xRot - .5F * ready;
				tool.zRot = -.43F * ready - .12F;
				right.yRot = .5F * ready;
				left.xRot -= 1.1F * ready;
				left.zRot -= .8F * hit;
			}
			case "great_serpent" -> {
				torso.y += 1 + .68F * hit;
				torso.yRot = .5F * ready;
				right.xRot = -.82F - 1.5F * ready - .45F * hit;
				tool.xRot = -right.xRot + .38F - .93F * ready + 1.7F * hit;
				tool.zRot = -1.27F + .74F * ready;
				right.zRot = .48F;
				right.yRot = .46F * ready;
				left.xRot = -.62F - .7F * ready;
				train.xRot = .08F;
			}
			case "iron_heart" -> {
				torso.xRot = .18F * hit;
				torso.y += 1.2F * ready - .4F * wave;
				left.zRot = -.12F;
				left.xRot = -.84F - .45F * ready - .69F * hit;
				left.yRot = .6F * ready;
				var shield = left.getChild("shield");
				shield.xRot = -left.xRot - torso.xRot;
				shield.yRot = -left.yRot;
				shield.x -= 2 * ready;
				shield.y += 3.5F * (1 - ready);
				shield.zRot = .12F;
				right.xRot -= .7F * ready;
			}
			case "night_hag" -> {
				torso.y -= 2 * ready;
				torso.zRot = .09F * wave - .18F * hit;
				right.xRot = -1.24F - .77F * ready;
				tool.xRot = -right.xRot - torso.xRot;
				right.yRot = .26F;
				tool.zRot = -.25F + .04F * (float) Math.sin(time * 4);
				left.xRot -= 1.1F * hit;
				left.zRot -= 1.2F * ready;
				train.zRot = .3F * wave;
			}
			case "lodestar" -> {
				right.xRot = -.43F - 1.31F * ready;
				right.zRot += .25F * ready;
				tool.xRot = -right.xRot - torso.xRot;
				right.yRot = .34F * ready;
				tool.zRot = -.36F - .38F * ready;
				left.zRot -= 1.18F * ready;
				left.xRot -= 1.3F * hit;
				torso.y -= 1.1F * ready;
				train.xRot += .6F * ready;
			}
			case "snake_tongue" -> {
				right.xRot = -.68F - .89F * ready;
				right.yRot = -.17F * ready;
				tool.xRot = -right.xRot;
				tool.zRot = -.65F + .26F * ready;
				tool.yRot = -right.yRot - 1.15F * (1 - ready);
				left.xRot = -.63F - .94F * ready;
				left.yRot = .91F * ready;
				train.zRot = -.58F;
				train.x -= 3;
				tool.getChild("upper").xRot = .35F * ready;
				tool.getChild("lower").xRot = -.35F * ready;
				tool.getChild("arrow").visible = state.phase == Phase.WINDUP;
			}
			case "starfall" -> {
				torso.y -= 6 * ready - 2 * hit;
				leg.zRot = .12F;
				other.zRot = -.12F;
				leg.xRot -= .96F * ready;
				other.xRot += .56F * ready;
				right.zRot += 1.25F * ready;
				left.zRot -= 1.25F * ready;
				right.xRot -= .8F * hit;
				left.xRot -= .8F * hit;
				train.xRot = .1F;
			}
		}
		head.xRot = (float) Math.toRadians(state.xRot) - torso.xRot + .3F * rise;
		head.yRot = (float) Math.toRadians(state.yRot) - torso.yRot;
		torso.yRot += turn;
	}
}
