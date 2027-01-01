package dev.veldar.client;

import static dev.veldar.client.DryWindModel.ease;
import static dev.veldar.client.MasterRig.*;

import dev.veldar.shrine.CaveMasterAttacks;
import dev.veldar.shrine.DryWindSpirit.Phase;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.model.geom.builders.CubeListBuilder;
import net.minecraft.client.model.geom.builders.PartDefinition;

/** Keep the action on the lantern, apron and tools, below a two-block lintel. */
final class CaveMasterRig {
	private static final int PATINA = 8;

	static boolean handles(String id) {
		return id.equals("great_serpent") || id.equals("earth_rumble") || id.equals("night_hag");
	}

	static void build(PartDefinition root, String id) {
		boolean watch = id.equals("night_hag");
		boolean digger = id.equals("earth_rumble");
		int width = digger ? 10 : watch ? 6 : 8;
		var coat = box(BROCADE, -width/2, -10, -2.5F, width, 11, 5);
		more(coat, LEATHER, -width/2-.5F, -1, -3, width+1, 2, 6);
		more(coat, BRASS, -1.5F, -1, -3.4F, 3, 2, 1);
		var body = part(root, id, 0, 10, 0, coat);
		var mask = box(SHADE, -3.5F, -7, -3.5F, 7, 7, 7);
		var tool = CubeListBuilder.create();
		var awakened = CubeListBuilder.create();
		for (int s : new int[]{-1, 1}) {
			more(mask, FIRE, s*2-1, -4.5F, -3.9F, 2, 1, 1);
			var sleeve = box(CLOTH, -2, -1, -2, 4, 8, 4);
			more(sleeve, LEATHER, -1.5F, 7, -1.5F, 3, 3, 3);
			more(sleeve, TRIM, -2.5F, 5, -2.5F, 5, 1, 5);
			part(body, s < 0 ? "right" : "left", s*(width/2+1.6F), -9, 0, sleeve);
			if (!watch) {
				var leg = box(COAT, -2, 0, -2, 4, 10, 4);
				more(leg, LEATHER, -2, 9, -3, 4, 4, 5);
				more(leg, TRIM, -2.25F, 8, -2.5F, 4, 1, 5);
				part(body, s < 0 ? "rightLeg" : "leftLeg", s*2.35F, -.5F, 0, leg);
			}
		}
		switch (id) {
			case "great_serpent" -> prospector(body, mask, tool, awakened);
			case "earth_rumble" -> digger(body, mask, tool, awakened);
			case "night_hag" -> watch(body, mask, tool, awakened);
		}
		part(body, "head", 0, -10, 0, mask);
		part(body, "awakened", 0, 0, 0, awakened);
		var held = part(body.getChild("right"), "tool", 0, 8.5F, 0, tool);
		if (watch) addFlame(held);
	}

	private static void prospector(PartDefinition body, CubeListBuilder mask, CubeListBuilder tool, CubeListBuilder awakened) {
		// Bronze lamp over one eye. The three overlapping plates echo the three ore strikes.
		more(mask, IRON, -4, -8, -4, 8, 3, 8);
		more(mask, STEEL, -3, -9, -3, 6, 1, 6);
		more(mask, BRASS, -5, -6.5F, -5, 10, 1, 9);
		more(mask, BRASS, .5F, -7, -5.5F, 3, 4, 2);
		more(mask, FIRE, 1, -6, -6, 2, 2, 1);
		more(mask, WHITE, 1, -6, -6.2F, 1, 1, 1);
		more(mask, STEEL, -3, -3, -4, 6, 3, 2);
		for (int s : new int[]{-1, 1}) {
			more(mask, EDGE, s*2-.5F, -3.5F, -4.5F, 1, 3, 1);
			more(mask, IRON, s*4-1, -5, -2, 2, 4, 4);
		}
		var plates = CubeListBuilder.create();
		var seams = CubeListBuilder.create();
		for (int i = 0; i < 3; i++) {
			more(plates, i == 1 ? PATINA : STEEL, -2+.5F*i, -2+2*i, -3.5F, 5, 2, 7);
			more(plates, BRASS, -2+.5F*i, -.5F+2*i, -3.7F, 5, 1, 1);
			more(awakened, FIRE, -3+i*1.5F, -9+i*2, -4.1F, 2, 1, 1);
			more(seams, FIRE, -2+.5F*i, -.5F+2*i, -3.9F, 5, 1, 1);
			more(seams, FIRE, 2.2F+.5F*i, -.5F+2*i, -3.5F, 1, 1, 7);
		}
		part(body.getChild("left"), "awakened", 0, 0, 0, seams);
		part(body.getChild("left"), "plates", 0, 0, 0, plates);
		var strap = CubeListBuilder.create();
		for (int i = 0; i < 5; i++)
			more(strap, i == 2 ? BRASS : LEATHER, -4+i*1.5F, -10+i*2, -3.6F, 3, 2, 1);
		more(strap, FIRE, -1, -6, -4, 2, 2, 1);
		more(strap, BARK, -4, -9, 2, 8, 10, 5);
		more(strap, BRASS, -4.5F, -8, 2.5F, 9, 1, 5);
		more(strap, LEATHER, 1, 0, -4, 5, 5, 4);
		more(strap, TRIM, 1, .5F, -4.25F, 5, 1, 1);
		more(strap, PATINA, 2, -1, -4.5F, 2, 2, 2);
		part(body, "satchel", 0, 0, 0, strap);
		more(tool, WOOD, -1, -12, -1, 2, 17, 2);
		more(tool, LEATHER, -1.5F, 3, -1.5F, 3, 2, 3);
		more(tool, IRON, -5, -13, -1.5F, 10, 3, 3);
		more(tool, BRASS, -1.5F, -13.5F, -2, 3, 4, 4);
		more(tool, FIRE, -1, -12.5F, -2.3F, 2, 2, 1);
		for (int s : new int[]{-1, 1}) {
			more(tool, STEEL, s*5.5F-1.5F, -12, -1, 3, 3, 2);
			more(tool, EDGE, s*7-1, -10, -1, 2, 3, 2);
			more(tool, FIRE, s*7.5F-.5F, -8, -.5F, 1, 3, 1);
		}
	}

	private static void digger(PartDefinition body, CubeListBuilder mask, CubeListBuilder tool, CubeListBuilder awakened) {
		more(mask, BARK, -6, -6, -5, 12, 1, 8);
		more(mask, LEATHER, -4.5F, -9, -4, 9, 3, 8);
		more(mask, TRIM, -4.5F, -7.5F, -4.2F, 9, 1, 1);
		more(mask, COAT, -4, -3, -4, 8, 4, 8);
		var mantle = box(COAT, -6, -11, -4, 12, 4, 8);
		more(mantle, BARK, -4, -7, -3.5F, 8, 16, 1);
		more(mantle, TRIM, -4, 7, -3.8F, 8, 1, 1);
		more(mantle, IRON, -3, -8, -4.3F, 6, 6, 1);
		more(mantle, FIRE, -1, -6, -4.7F, 2, 2, 1);
		for (int s : new int[]{-1, 1}) {
			more(mask, WOOD, s*6.5F-1.5F, -5.75F, -4, 3, 1, 7);
			more(mantle, TRIM, -2, -5.5F+s*2, -4.6F, 4, 1, 1);
			more(mantle, TRIM, s*2-.5F, -7, -4.65F, 1, 4, 1);
			more(awakened, FIRE, -2, -5.5F+s*2, -4.8F, 4, 1, 1);
			more(awakened, FIRE, s*2-.5F, -7, -4.85F, 1, 4, 1);
			more(awakened, FIRE, s*2-.5F, -1, -3.9F, 1, 6, 1);
			var folds = box(COAT, -3, -1, -3, 6, 3, 6);
			more(folds, CLOTH, -3.5F, 1, -3.5F, 7, 2, 7);
			more(folds, TRIM, -3.5F, 3, -3.5F, 7, 1, 7);
			part(body.getChild(s < 0 ? "right" : "left"), "folds", 0, 0, 0, folds);
		}
		part(body, "apron", 0, 0, 0, mantle);
		more(tool, WOOD, -1, -10, -1, 2, 17, 2);
		more(tool, BRASS, -3, -13, -1, 6, 1, 2);
		for (int s : new int[]{-1, 1})
			more(tool, IRON, s*2-.5F, -12, -.5F, 1, 3, 1);
		more(tool, BRASS, -2, -10, -1.5F, 4, 1, 3);
		more(tool, IRON, -4, 5, -1, 8, 6, 2);
		more(tool, STEEL, -3, 6, -1.25F, 6, 6, 2);
		more(tool, EDGE, -2, 12, -1, 4, 1, 2);
		more(tool, BRASS, -1, 4, -1.6F, 2, 5, 1);
		more(tool, FIRE, -2, 9, -1.7F, 4, 1, 1);
		more(tool, FIRE, -1, 10, -1.7F, 2, 1, 1);
	}

	private static void watch(PartDefinition body, CubeListBuilder mask, CubeListBuilder tool, CubeListBuilder awakened) {
		more(mask, STEEL, -4, -8, -4, 8, 3, 8);
		more(mask, TRIM, -.5F, -9, -4.5F, 1, 8, 6);
		more(mask, IRON, -3, -3, -4, 6, 3, 1);
		more(mask, WHITE, -.5F, -6.5F, -4.8F, 1, 2, 1);
		var cloak = box(COAT, -4, -2, -3, 8, 8, 6);
		more(cloak, CLOTH, -5, 5, -3.5F, 10, 4, 7);
		more(cloak, TRIM, -5, 9, -3.5F, 10, 1, 7);
		more(cloak, BROCADE, -2, -8, -3.25F, 4, 20, 1);
		more(cloak, BRASS, -1.5F, -8, -4, 3, 3, 1);
		more(cloak, FIRE, -.5F, -7, -4.2F, 1, 3, 1);
		part(body, "cloak", 0, 0, 0, cloak);
		for (int s : new int[]{-1, 1}) {
			more(mask, IRON, s*3.5F-1, -6, -4.3F, 2, 7, 6);
			more(mask, TRIM, s*4-.5F, -9, -3, 1, 6, 5);
			more(mask, EDGE, s*5-.5F, -10, -1, 1, 4, 5);
			more(mask, FIRE, s*4-.5F, -3, -4.6F, 1, 3, 1);
			var veil = box(BROCADE, -2.5F, -1, -2, 5, 14, 3);
			more(veil, TRIM, s*2-.5F, -1, -2.2F, 1, 14, 1);
			var wing = part(body, s < 0 ? "rightVeil" : "leftVeil", s*4, -10, 3, veil);
			var hem = box(COAT, -2.5F, 0, -2, 5, 7, 3);
			more(hem, BROCADE, -1.5F, 7, -2, 3, 3, 3);
			more(hem, FIRE, -.5F, 8, -2.2F, 1, 2, 1);
			part(wing, "hem", 0, 13, 0, hem);
			more(awakened, FIRE, s*1.5F-.5F, -4, -3.8F, 1, 14, 1);
			more(awakened, WHITE, s*1.5F-.5F, 10, -3.8F, 1, 2, 1);
			more(tool, BRASS, s*2-.5F, -6, -.5F, 1, 6, 1);
		}
		more(tool, BRASS, -3, -1, -3, 6, 1, 6);
		more(tool, IRON, -2, 0, -2, 4, 2, 4);
		more(tool, EDGE, -1, -5, -1, 2, 4, 2);
	}

	private static void addFlame(PartDefinition held) {
		var flame = box(FIRE, -1.5F, -3, -1.5F, 3, 3, 3);
		more(flame, WHITE, -.5F, -4, -1.7F, 1, 3, 1);
		part(held, "flame", 0, -5, 0, flame);
	}

	static void animate(ModelPart body, DryWindRenderer.State state, float rise) {
		var right = body.getChild("right");
		var left = body.getChild("left");
		var head = body.getChild("head");
		var tool = right.getChild("tool");
		float t = state.elapsed;
		float wave = (float) Math.sin(state.ageInTicks * .14F);
		float opening = state.phase == Phase.TRANSITION ? (float) Math.sin(Math.PI * Math.min(1, t / state.duration)) : 0;
		float windup = state.phase == Phase.WINDUP ? ease(t / (.6F * state.duration)) : 0;
		float release = state.phase == Phase.RECOVER ? 1 - ease(t / state.duration) : 0;
		boolean strike = state.phase == Phase.STRIKE;
		body.getChild("awakened").visible = state.secondPhase;
		body.y += .28F * wave + rise - .65F * opening;
		if (!state.master.equals("night_hag")) {
			float step = (float) Math.sin(state.walkAnimationPos * .7F) * state.walkAnimationSpeed;
			body.getChild("rightLeg").xRot = .48F * step;
			body.getChild("leftLeg").xRot = -.48F * step;
		}
		switch (state.master) {
			case "great_serpent" -> {
				left.getChild("awakened").visible = state.secondPhase;
				boolean side = state.phase == Phase.WINDUP && state.duration == CaveMasterAttacks.SIDE_WINDUP_TICKS
					|| strike && state.duration == CaveMasterAttacks.SIDE_STRIKE_TICKS;
				if (side) {
					float turn = strike ? 1 - 2 * ease(t / 3) : windup;
					body.yRot = .95F * turn;
					body.xRot = .18F;
					right.xRot = -.95F - .4F * windup;
					right.yRot = 1.15F * turn;
					right.zRot = .75F;
					left.xRot = -.62F;
					tool.xRot = -right.xRot + .6F;
					tool.zRot = -.65F * turn;
					break;
				}
				// Reload the pick between links, with a longer pause before the return chain.
				float raised = windup;
				float hit = release;
				if (strike) {
					float local = t >= 25 ? t - 25 : t;
					float last = local >= 14 ? 14 : local >= 7 ? 7 : 0;
					float stroke = local - last;
					raised = 1 - ease(stroke / 2);
					if (last < 14 || (state.secondPhase && t < 25))
						raised += ease((stroke - 2) / (last == 14 ? 8 : 4));
					hit = 1 - raised;
				}
				body.yRot = .48F * raised - .48F * hit;
				body.xRot = .1F + .37F * hit + .22F * rise;
				body.y += .8F * hit;
				right.xRot = -.82F - .58F * raised - .21F * hit;
				right.zRot = .26F + .23F * raised;
				left.xRot = -.51F - .98F * raised - .75F * rise;
				left.zRot = -.2F - .7F * opening - .29F * hit;
				tool.xRot = -right.xRot - body.xRot + .44F - .96F * raised + 2.34F * hit;
				tool.zRot = -.78F + .62F * raised + .7F * hit + .52F * rise;
				tool.yRot = .17F + .13F * hit;
			}
			case "earth_rumble" -> {
				boolean ridge = state.phase == Phase.WINDUP && state.duration == CaveMasterAttacks.RIDGE_WINDUP_TICKS
					|| strike && (state.duration == CaveMasterAttacks.RIDGE_STRIKE_TICKS
						|| state.duration == CaveMasterAttacks.LONG_RIDGE_STRIKE_TICKS);
				float lift = windup;
				if (strike) {
					lift = 1 - ease(t / 2);
					if (state.secondPhase && !ridge) lift += ease((t - 3) / 12) - ease((t - 19) / 2);
				}
				float press = strike ? 1 - lift : release;
				if (ridge && strike) press *= 1 - ease((t - 5) / 8);
				body.xRot = .05F + (ridge ? .55F : .23F) * press + .19F * rise;
				body.y += .54F * press - .65F * lift;
				right.xRot = -.48F - (ridge ? 1.65F : .9F) * lift - .35F * rise;
				right.zRot = .26F;
				left.xRot = -.43F - .89F * lift - .68F * rise;
				left.zRot = -.2F - .94F * press - .8F * opening;
				tool.xRot = -right.xRot - body.xRot - .38F * lift;
				tool.zRot = -.26F + .34F * lift;
				if (state.phase == Phase.TECHNIQUE) {
					float draw = ease(t / 8);
					float thrust = ease((t - state.duration + 4) / 4);
					body.xRot = -.11F * draw + .35F * thrust;
					body.yRot = .28F * draw * (1 - thrust);
					right.xRot = -.85F * draw - .63F * thrust;
					right.yRot = .18F * draw * (1 - thrust);
					right.zRot = .16F * (1 - thrust);
					right.z += 3.2F * draw - 7.5F * thrust;
					left.xRot = -.64F * draw - .43F * thrust;
					tool.xRot = (float) Math.PI / 2 - right.xRot - body.xRot;
					tool.zRot = -.15F * (1 - thrust);
				}
			}
			case "night_hag" -> {
				float cast = windup;
				if (strike) {
					cast = 1 - ease(t / 3);
					if (state.secondPhase) cast += ease((t - 3) / 10) - ease((t - 17) / 3);
				}
				float snap = strike ? 1 - cast : release;
				body.y += .35F * wave - .2F * cast;
				body.yRot = .34F * cast - .32F * snap;
				right.xRot = -1.17F - .33F * cast + .49F * snap;
				right.zRot = .13F + .08F * wave;
				right.yRot = .45F - .13F * snap;
				tool.xRot = -right.xRot;
				left.xRot = -.4F - 1.23F * snap - .83F * rise;
				left.zRot = -.25F - .99F * cast - .93F * opening;
				float spread = .14F + .39F * cast + .14F * rise + .36F * opening + .08F * wave;
				drape(body.getChild("leftVeil"), -spread, wave, snap);
				drape(body.getChild("rightVeil"), spread, wave, snap);
				tool.getChild("flame").yScale = 1 + .14F * (float) Math.sin(state.ageInTicks) + .36F * cast - .55F * snap;
			}
		}
		// Scale about the soles so the high points of the windups clear two blocks.
		body.xScale = body.yScale = body.zScale = .89F;
		body.y = 24 - (24 - body.y) * body.yScale;
		head.xRot = (float) Math.toRadians(state.xRot) - body.xRot + .31F * rise - .19F * opening;
		head.yRot = (float) Math.toRadians(state.yRot) - body.yRot;
	}

	private static void drape(ModelPart veil, float spread, float wave, float snap) {
		veil.zRot = spread;
		veil.xRot = .15F + .12F * wave + .36F * snap;
		veil.getChild("hem").xRot = .08F - .17F * wave + .21F * snap;
		veil.getChild("hem").zRot = -.55F * spread;
	}
}
