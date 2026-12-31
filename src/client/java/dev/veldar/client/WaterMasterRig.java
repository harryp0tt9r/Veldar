package dev.veldar.client;

import static dev.veldar.client.DryWindModel.ease;

import dev.veldar.shrine.DryWindSpirit.Phase;
import dev.veldar.shrine.WaterShrineAttacks;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.model.geom.PartPose;
import net.minecraft.client.model.geom.builders.CubeListBuilder;
import net.minecraft.client.model.geom.builders.PartDefinition;

/** The archer's bow and the guide's compass are rigged independently of the face. */
final class WaterMasterRig {
	// 32×24 tiles in tools/gen_water_masters.py. The last row is reserved for the wake and lights.
	private static final int SCALES = 1, BRONZE = 2, GOLD = 3, GLOW = 4, WOOD = 5,
		BONE = 6, HIDE = 7, MASK = 8, VEST = 9, HEM = 10, SILK = 11, HOOD = 12,
		SLEEVE = 13, FAN = 14, STAR = 15, CAPE = 16, THREAD = 17;

	static boolean handles(String id) {
		return id.equals("snake_tongue") || id.equals("lodestar");
	}

	private static CubeListBuilder box(int tile, float x, float y, float z, int w, int h, int d) {
		return add(CubeListBuilder.create(), tile, x, y, z, w, h, d);
	}

	private static CubeListBuilder add(CubeListBuilder cubes, int tile, float x, float y, float z, int w, int h, int d) {
		return cubes.texOffs(tile % 4 * 32, tile / 4 * 24).addBox(x, y, z, w, h, d);
	}

	private static PartDefinition joint(PartDefinition parent, String name, float x, float y, float z, CubeListBuilder cubes) {
		return parent.addOrReplaceChild(name, cubes, PartPose.offset(x, y, z));
	}

	static void build(PartDefinition root, String id) {
		boolean snake = id.equals("snake_tongue");
		var coat = box(VEST, -4, -10, -2.5F, 8, 11, 5);
		add(coat, HIDE, -4.5F, -1, -3, 9, 2, 6);
		add(coat, GOLD, -1.5F, -1, -3.4F, 3, 2, 1);
		add(coat, SCALES, -5, -11, -3, 10, 3, 6);
		var body = joint(root, id, 0, 10, 0, coat);
		var mask = box(MASK, -3.5F, -7, -3.5F, 7, 7, 7);
		add(mask, HOOD, -4, -8, -4, 8, 3, 8);
		for (int s : new int[]{-1, 1}) {
			add(mask, SCALES, s*3.5F-.5F, -5, -4, 1, 6, 8);
			add(mask, GLOW, s*1.5F-1, -4.25F, -3.8F, 2, 1, 1);
			var sleeve = box(SLEEVE, -2, -1, -2, 4, 8, 4);
			add(sleeve, snake ? SCALES : BRONZE, -2.5F, -1.5F, -2.5F, 5, 3, 5);
			add(sleeve, HIDE, -1.5F, 7, -1.5F, 3, 4, 3);
			add(sleeve, GOLD, -2, 7, -2, 4, 1, 4);
			joint(body, "arm"+s, s*5.75F, -9, 0, sleeve);
			var skirt = box(HEM, -2, 0, -2, 4, snake ? 8 : 11, 4);
			if (snake) add(skirt, HIDE, -1.5F, 8, -2.5F, 3, 4, 4);
			joint(body, "skirt"+s, s*2.15F, .75F, 0, skirt);
			joint(body, "tie"+s, s*3.75F, 0, 2, box(SILK, -1, 0, 0, 2, s < 0 ? 13 : 10, 1));
		}
		if (snake) archer(body, mask);
		else guide(body, mask);
		joint(body, "head", 0, -10, 0, mask);
	}

	private static void archer(PartDefinition body, CubeListBuilder mask) {
		add(mask, BRONZE, -3, -3, -5, 6, 2, 2);
		add(mask, GOLD, -1, -6, -4.5F, 2, 2, 1);
		for (int s : new int[]{-1, 1}) {
			add(mask, BONE, s*2-.5F, -1, -4.9F, 1, 3, 1);
			var fin = box(FAN, -2.5F, -10, -1, 5, 12, 2);
			add(fin, GOLD, -2, -11, -.75F, 4, 1, 2);
			add(fin, GLOW, -.5F, -13, -.5F, 1, 2, 1);
			joint(body, "fin"+s, s*4, -9, 3.5F, fin);
		}
		var basket = box(WOOD, -2, -10, -2, 4, 13, 4);
		add(basket, BRONZE, -2.5F, -10, -2.5F, 5, 2, 5);
		for (int i = -1; i <= 1; i++) {
			add(basket, BONE, i-.5F, -14+i, i-.5F, 1, 4-i, 1);
			add(basket, GLOW, i-1, -15+i, i-.5F, 2, 2, 1);
		}
		joint(body, "quiver", 1, -2, 5, basket);
		var bow = joint(body, "bow", 0, 0, 0, box(HIDE, -1, -3, -1, 2, 6, 2));
		for (int s : new int[]{-1, 1}) {
			var limb = box(WOOD, -1, s*6-3, -1, 2, 6, 2);
			add(limb, GOLD, -1.5F, s*8-1, -1.5F, 3, 2, 3);
			add(limb, SCALES, -1, s*10-2, 0, 2, 4, 2);
			add(limb, BRONZE, -1.5F, s*12-1.5F, 1, 3, 3, 3);
			add(limb, GLOW, -1, s*12-1, .6F, 2, 2, 1);
			add(limb, BONE, -.5F, s*14-1, 3, 1, 2, 1);
			joint(bow, "limb"+s, 0, 0, 0, limb);
			joint(bow, "string"+s, 0, 12*s, 3.5F, box(THREAD, -.5F, s < 0 ? 0 : -12, -.5F, 1, 12, 1));
		}
		var arrow = box(GLOW, -.5F, -.5F, -16, 1, 1, 16);
		add(arrow, STAR, -1, -1, -16, 2, 2, 2);
		joint(bow, "arrow", 0, 0, 0, arrow);
	}

	private static void guide(PartDefinition body, CubeListBuilder mask) {
		add(mask, GOLD, -4.5F, -6, -4.5F, 9, 1, 7);
		add(mask, STAR, -.5F, -7, -5, 1, 3, 1);
		add(mask, BRONZE, -2, -2.5F, -4, 4, 3, 1);
		var pendant = box(GOLD, -2, -2, -.5F, 4, 4, 1);
		add(pendant, GLOW, -1, -1, -1, 2, 2, 1);
		joint(body, "pendant", 0, -7, -3.5F, pendant);
		joint(body, "cape", 0, -9, 3, box(CAPE, -5, 0, 0, 10, 21, 1));
		var rose = joint(body, "rose", 0, -13, 5, CubeListBuilder.create());
		for (int i = 0; i < 8; i++) {
			var needle = box(BRONZE, -1.5F, -12, -.5F, 3, 7, 1);
			add(needle, GOLD, -3, -9, -.25F, 6, 1, 1);
			add(needle, GOLD, -1, -14, -.6F, 2, 3, 1);
			add(needle, STAR, -.5F, -16, -.75F, 1, 4, 1);
			add(needle, GLOW, -.5F, -11, -.7F, 1, 4, 1);
			joint(rose, "ray"+i, 0, 0, 0, needle);
		}
		var lantern = box(WOOD, -.5F, -8, -.5F, 1, 17, 1);
		add(lantern, GLOW, -2, -14, -2, 4, 6, 4);
		add(lantern, STAR, -1, -13, -2.5F, 2, 4, 1);
		for (int s : new int[]{-1, 1}) {
			add(lantern, GOLD, -3, -11+s*3.5F-.5F, -3, 6, 1, 6);
			for (int t : new int[]{-1, 1})
				add(lantern, BRONZE, s*2.5F-.5F, -14, t*2.5F-.5F, 1, 6, 1);
		}
		add(lantern, BRONZE, -2, -16, -2, 4, 1, 4);
		add(lantern, STAR, -.5F, -19, -.5F, 1, 3, 1);
		joint(body, "lantern", 0, 0, 0, lantern);
	}

	static void animate(ModelPart body, DryWindRenderer.State state, float rise, float ready, float hit) {
		float time = state.ageInTicks * .12F;
		float wave = (float) Math.sin(time);
		float change = state.phase == Phase.TRANSITION ? ease(state.elapsed / state.duration) : 0;
		float flare = (float) Math.sin(change * Math.PI);
		float second = state.phase == Phase.TRANSITION ? change : state.secondPhase ? 1 : 0;
		float rest = state.phase == Phase.RECOVER ? (float) Math.sin(Math.PI * Math.min(1, state.elapsed / state.duration)) : 0;
		body.y += .55F * wave + rise * 2 + rest - 2 * flare;
		body.xRot = .05F + rise * .32F + rest * .23F;
		for (int s : new int[]{-1, 1}) {
			var skirt = body.getChild("skirt"+s);
			skirt.xRot = .08F - body.xRot + s * (float) Math.sin(state.walkAnimationPos * .72F) * state.walkAnimationSpeed * .44F;
			skirt.zRot = -s * (.08F + .15F * flare);
			var tie = body.getChild("tie"+s);
			tie.xRot = .38F + .14F * wave + .35F * state.walkAnimationSpeed;
			tie.zRot = -s * (.23F + .42F * (ready + flare) + .09F * wave);
		}
		if (state.master.equals("snake_tongue")) {
			if (state.phase == Phase.STRIKE) {
				ready = 1 - ease(state.elapsed / 2);
				float echo = state.elapsed - WaterShrineAttacks.SNAKE_ECHO_TICK;
				if (state.secondPhase) ready += ease((echo + 11) / 8) - ease(echo / 2);
				hit = 1 - ready;
			}
			draw(body, ready, hit, second, flare, wave);
		} else {
			if (state.phase == Phase.STRIKE) {
				float t = state.elapsed;
				hit = ease((t - WaterShrineAttacks.LODESTAR_COLLAPSE_TICK + 4) / 4);
				if (state.secondPhase) {
					float pulse = t - WaterShrineAttacks.LODESTAR_OUTER_PULSE_TICK;
					hit -= ease((pulse + 12) / 8) - ease((pulse + 4) / 4);
				}
				ready = 1 - hit;
			}
			beacon(body, ready, hit, second, flare, wave);
		}
		var head = body.getChild("head");
		head.xRot = (float) Math.toRadians(state.xRot) - body.xRot + .6F * rise + .42F * rest - .3F * flare;
		head.yRot = (float) Math.toRadians(state.yRot) - body.yRot;
	}

	// Position the grip at the end of the sleeve (X then Y rotation).
	private static void grip(ModelPart arm, ModelPart held, float pitch, float yaw) {
		arm.xRot = pitch;
		arm.yRot = yaw;
		float depth = 9.5F * (float) Math.sin(pitch);
		held.x = arm.x + depth * (float) Math.sin(yaw);
		held.y = arm.y + 9.5F * (float) Math.cos(pitch);
		held.z = arm.z + depth * (float) Math.cos(yaw);
	}

	private static void draw(ModelPart body, float ready, float hit, float second, float flare, float wave) {
		body.xRot += .15F * hit;
		body.yRot = -.25F * ready;
		body.getChild("quiver").zRot = .44F;
		var bow = body.getChild("bow");
		grip(body.getChild("arm-1"), bow, -.49F - 1.04F * ready - .89F * hit - .71F * flare,
			.43F - .58F * ready - .55F * hit);
		bow.zRot = -.87F * (1 - ready - hit) - .18F * hit;
		bow.yRot = .25F * ready;
		bow.xRot = -body.xRot;
		var hand = body.getChild("arm1");
		hand.xRot = -.38F - 1.18F * ready - .8F * hit;
		hand.yRot = 1.2F * ready - .49F * hit;
		hand.yScale = 1 - .06F * ready;
		hand.zRot = -.28F * (1 - ready) - .85F * flare;
		// Stop the nock in front of the breastplate, level with the drawing hand.
		float pull = 3 * ready;
		for (int s : new int[]{-1, 1}) {
			var string = bow.getChild("string"+s);
			string.xRot = -s * (float) Math.atan2(pull, 12);
			string.yScale = (float) Math.hypot(12, pull) / 12;
			string.xScale = string.zScale = .4F;
			var fin = body.getChild("fin"+s);
			fin.zRot = s * (.18F + .62F * second + .21F * flare + .1F * ready + .04F * wave);
			fin.yScale = .65F + .35F * second;
		}
		var arrow = bow.getChild("arrow");
		arrow.visible = ready > .35F;
		arrow.z = 3.5F + pull;
	}

	private static void beacon(ModelPart body, float ready, float hit, float second, float flare, float wave) {
		body.y -= 2 * ready;
		body.xRot += .19F * hit;
		var lamp = body.getChild("lantern");
		grip(body.getChild("arm-1"), lamp, -.61F - 1.68F * ready - .36F * hit - 1.03F * flare, .58F);
		lamp.xRot = -body.xRot + .51F * hit;
		lamp.zRot = -.13F + .27F * ready;
		var hand = body.getChild("arm1");
		hand.xRot = -.36F - .95F * ready - 1.24F * hit;
		hand.zRot = -.24F - .98F * (ready + flare);
		hand.yRot = .47F * hit;
		body.getChild("pendant").zRot = .7854F + .1F * wave;
		body.getChild("cape").xRot = .3F + .1F * wave + .32F * ready + .62F * flare;
		var rose = body.getChild("rose");
		rose.zRot = .08F * wave + .39F * ready - .18F * hit;
		for (int i = 0; i < 8; i++) {
			var ray = rose.getChild("ray"+i);
			ray.zRot = i * (float) Math.PI / 4;
			float length = i % 2 == 0 ? 1 : .95F * second;
			ray.visible = length > .04F;
			ray.yScale = length * (.91F + .16F * ready + .2F * flare - .14F * hit);
		}
	}
}
