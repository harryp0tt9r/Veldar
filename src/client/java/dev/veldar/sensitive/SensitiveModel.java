package dev.veldar.sensitive;

import net.minecraft.client.model.EntityModel;
import net.minecraft.client.model.geom.ModelPart;

/** Same articulated mesh in both passes. The server owns the turn, jump and wave timing. */
final class SensitiveModel extends EntityModel<SensitiveRenderer.State> {
	private final SensitiveKind kind;
	private final ModelPart body;
	private final ModelPart[] firstStage;
	private final ModelPart[] secondStage;

	SensitiveModel(SensitiveKind kind) {
		super(SensitiveMesh.bake(kind));
		this.kind = kind;
		body = root.getChild("body");
		firstStage = growths("blight1");
		secondStage = growths("blight2");
	}

	// Collect only the roots of the extra branches once, including those on moving parts.
	private ModelPart[] growths(String name) {
		return allParts().stream().filter(part -> part.hasChild(name))
			.map(part -> part.getChild(name)).toArray(ModelPart[]::new);
	}

	@Override
	public void setupAnim(SensitiveRenderer.State state) {
		super.setupAnim(state);
		for (var part : firstStage) part.visible = state.infection >= 1;
		for (var part : secondStage) part.visible = state.infection >= 2;
		float elapsed = SensitiveMob.REACTION_DURATION - state.reaction;
		float speed = Math.min(1, state.walkAnimationSpeed);
		float step = (float)Math.cos(state.walkAnimationPos * .68f) * speed;
		if (kind == SensitiveKind.CRAWLER) {
			crawl(state, step, speed);
			return;
		}

		float look = (float)Math.toRadians(state.yRot);
		var head = body.getChild("head");
		head.yRot = look;
		head.xRot += (float)Math.toRadians(state.xRot);
		if (kind == SensitiveKind.FACELESS) {
			body.getChild("trader").visible = state.trader;
			body.getChild("smith").visible = !state.trader;
			if (state.reaction > 0) {
				step = 0;
				head.xRot -= .16f*state.flash;
				head.zRot += .18f*state.flash;
			} else if (state.knock > 0) {
				step = 0;
				knock(state.knock);
			}
		}
		if (kind == SensitiveKind.FOLDER) unfold(windup(elapsed, SensitiveMob.REACTION_DURATION - SensitiveMob.WAVE_TICK));
		if (kind == SensitiveKind.LOST || kind == SensitiveKind.FOLDER) {
			body.getChild("cape").xRot += Math.abs(step) * .24f;
		}
		for (int s = -1; s <= 1; s += 2) {
			root.getChild("leg" + s).xRot += step*s*.72f;
			var arm = body.getChild("arm" + s);
			if (kind == SensitiveKind.LOST && s == 1) {
				arm.xRot -= step*.14f;
				arm.getChild("hand").getChild("lamp").xRot += step*.24f + .05f*(float)Math.sin(state.ageInTicks*.13f);
			} else {
				arm.xRot -= step*s*.55f;
			}
			if (kind == SensitiveKind.WATCHMAN) {
				var plate = body.getChild("plate" + s);
				float lift = windup(elapsed, 10);
				plate.zRot += s*.4f*lift;
				plate.yRot = look*lift;
				plate.xRot += .28f*lift;
			}
		}
		if (kind == SensitiveKind.FACELESS && state.swing > 0 && state.reaction == 0 && state.knock == 0) {
			strike(state.swing);
		}
	}

	private void strike(float progress) {
		// Vanilla starts the swing on the hit tick. Drive forward quickly, then recover through the stride.
		float reach = smooth(progress / .24f) * smooth((1 - progress) / .6f);
		float bend = smooth(progress / .14f) * smooth((1 - progress) / .84f);
		body.yRot -= .36f*reach;
		body.getChild("head").yRot += .36f*reach;
		var arm = body.getChild("arm-1");
		arm.xRot += (-1.25f - arm.xRot)*reach;
		arm.getChild("hand").xRot -= .64f*bend;
		body.getChild("arm1").xRot += .44f*reach;
	}

	private void knock(float remaining) {
		float elapsed = SensitiveMob.KNOCK_DURATION - remaining;
		// Reach the door at 10 and 5 ticks remaining, drawing the forearm back between taps.
		float lift = smooth(Math.min(elapsed / 4, remaining / 5));
		float recoil = smooth(Math.min(10 - remaining, remaining - 5) / 2);
		var arm = body.getChild("arm-1");
		arm.zRot += .18f*lift;
		arm.xRot -= 1.07f*lift - .23f*recoil;
		arm.getChild("hand").xRot -= .67f*lift + 1.21f*recoil;
	}

	private static float smooth(float value) {
		float t = Math.clamp(value, 0, 1);
		return t*t*(3 - 2*t);
	}

	private static float windup(float elapsed, int release) {
		return Math.clamp(Math.min(elapsed / (release * .65f), (release + 8 - elapsed) / 8), 0, 1);
	}

	private void unfold(float open) {
		var seal = body.getChild("seal");
		seal.visible = open < .95f;
		seal.xScale = seal.yScale = 1 - open;
		var core = body.getChild("core");
		core.visible = open > .1f;
		core.z -= 2.6f*open;
		core.xScale = core.yScale = core.zScale = open;
		for (int i = 0; i < 5; i++) {
			var pivot = body.getChild("pivot" + i);
			pivot.zRot += open*.32f;
			var petal = pivot.getChild("petal");
			petal.y += open*1.5f;
			petal.xRot -= open*1.32f;
		}
	}

	static float crawlerOpening(SensitiveRenderer.State state, boolean stunned) {
		if (state.crawlerRecovery > 0) {
			// A precise hit catches the shell already open. Only a miss reopens it.
			float elapsed = SensitiveMob.CRAWLER_RECOVERY_DURATION - state.crawlerRecovery;
			// The core can already be hit on the first recovery tick.
			return (stunned ? 1 : smooth((elapsed + 2)/3)) * smooth(state.crawlerRecovery/1.5f);
		}
		float ticks = state.crawlerTicks;
		return smooth((ticks - 1)/(SensitiveMob.CRAWLER_EXPOSURE_TICK - 1))
			* smooth((SensitiveMob.CRAWLER_LAUNCH_TICK + 3 - ticks)/3);
	}

	private void crawl(SensitiveRenderer.State state, float step, float speed) {
		float ticks = state.crawlerTicks;
		float launch = ticks - SensitiveMob.CRAWLER_LAUNCH_TICK;
		float open = state.flash;
		float brace = smooth((launch + 10)/7) * smooth(-launch/2);
		float leap = state.crawlerAirborne ? smooth(launch/2) * smooth((14 - launch)/4) : 0;
		float settle = state.crawlerAirborne ? 0 : smooth(launch/3) * smooth((18 - launch)/6);
		float crouch = state.crawlerRecovery > 0 ? .7f*smooth(state.crawlerRecovery/4) : brace + .55f*settle;
		body.y += .7f*crouch - .4f*leap;
		body.getChild("heart").y -= 2.3f*smooth((open - .35f)/.65f);

		// Alternate two tripods. Move feet forward (-Z) on the lifted half-cycle.
		float walk = state.crawlerRecovery > 0 ? 0 : 1 - smooth(ticks/4)*smooth((32 - ticks)/4);
		float lift = (float)Math.sin(state.walkAnimationPos*.68f)*speed*walk;
		for (int s = -1; s <= 1; s += 2) {
			body.getChild("shell" + s).zRot += s*1.08f*open;
			for (int i = -1; i <= 1; i++) {
				var knee = body.getChild("knee" + s + "_" + i);
				int tripod = s*(i == 0 ? -1 : 1);
				float raise = Math.max(0, -lift*tripod);
				knee.yRot = s*(-.54f*i + step*walk*tripod*.22f - .18f*i*leap);
				knee.y -= .28f*crouch + .47f*raise + .45f*leap;
				knee.getChild("foot").zRot -= s*(.23f*crouch + .19f*raise + .41f*leap);
			}
		}
	}
}
