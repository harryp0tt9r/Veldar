package dev.veldar.sensitive;

import com.mojang.blaze3d.vertex.PoseStack;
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
		if (kind == SensitiveKind.WATCHMAN) {
			watchman(state, elapsed, speed);
			return;
		}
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
		if (kind == SensitiveKind.FOLDER) {
			unfold(state.folderOpen ? 1 : 0);
			if (state.folderBacking) {
				float phase = -state.walkAnimationPos * 1.15f;
				step = (float)Math.sin(phase) * speed;
				float lift = (float)Math.cos(phase) * speed;
				for (int s = -1; s <= 1; s += 2) {
					root.getChild("leg" + s).y -= 1.1f * Math.max(0, s * lift);
				}
			}
		}
		if (kind == SensitiveKind.LOST) {
			lost(state, step, speed);
			return;
		}
		if (kind == SensitiveKind.FOLDER) {
			body.getChild("cape").xRot += Math.abs(step) * .24f;
		}
		for (int s = -1; s <= 1; s += 2) {
			root.getChild("leg" + s).xRot += step*s*.72f;
			body.getChild("arm" + s).xRot -= step*s*.55f;
		}
		if (kind == SensitiveKind.FOLDER && state.folderMelee > 0) {
			float punch = smooth((state.folderMelee - 3) / 5) * smooth((FolderCombat.MELEE_TICKS + 1 - state.folderMelee) / 10);
			float draw = smooth(state.folderMelee / 4) * (1 - punch);
			body.getChild("arm1").xRot += .45f * draw - 1.37f * punch;
			body.getChild("arm-1").xRot -= .48f * punch;
		}
		if (kind == SensitiveKind.FACELESS && state.swing > 0 && state.reaction == 0 && state.knock == 0) {
			strike(state.swing);
		}
	}

	void transformToLantern(PoseStack stack) {
		root.translateAndRotate(stack);
		body.translateAndRotate(stack);
		var arm = body.getChild("arm1");
		arm.translateAndRotate(stack);
		var hand = arm.getChild("hand");
		hand.translateAndRotate(stack);
		hand.getChild("lamp").translateAndRotate(stack);
	}

	private void lost(SensitiveRenderer.State state, float step, float speed) {
		float t = state.lostTicks;
		float door = 0, curious = 0, recoil = 0, call = 0, run = 0;
		switch (state.lostPhase) {
			case DOOR -> door = smooth(t / 8) * smooth((30 - t) / 7);
			case CURIOUS -> curious = smooth(t / 7) * smooth((45 - t) / 10);
			case STARTLED -> recoil = smooth(t / 2) * smooth((10 - t) / 6);
			case CALL -> call = smooth(t / 3) * smooth((12 - t) / 5);
			case FLEE -> run = smooth(t / 4) * speed;
			default -> { }
		}

		float stride = state.walkAnimationPos * .68f;
		float swing = (float)Math.sin(stride) * speed;
		for (int s = -1; s <= 1; s += 2) {
			var leg = root.getChild("leg" + s);
			leg.xRot += s * step * (.72f + .23f * run);
			leg.y -= Math.max(0, s * swing) * (1 + run);
		}
		// Pitch from the hips even though the robe's pivot is at the shoulders.
		body.xRot += .20f * run + .12f * curious - .22f * recoil - .08f * call;
		body.z -= 12 * (float)Math.sin(body.xRot);
		body.y += 12 * (1 - (float)Math.cos(body.xRot)) - .6f * Math.abs(step);
		body.getChild("cape").xRot += .24f * Math.abs(step) + .22f * run;
		var head = body.getChild("head");
		head.zRot += .32f * curious - .19f * recoil;
		head.xRot -= .23f * curious + .15f * door + .38f * call + .14f * run;

		var free = body.getChild("arm-1");
		free.xRot += step * (.55f + .33f * run) - .74f * recoil + .28f * call;
		free.zRot += .5f * recoil + .37f * call;
		free.getChild("hand").xRot -= .61f * run + .8f * recoil;

		var arm = body.getChild("arm1");
		var hand = arm.getChild("hand");
		var lamp = hand.getChild("lamp");
		arm.xRot -= .14f * step + .94f * door + .36f * curious + 1.52f * call;
		arm.yRot -= .25f * door + .49f * call + .35f * recoil;
		hand.xRot += .35f * door + .57f * call - .46f * recoil - .18f * run;
		// Counter-rotate the handle. The lantern trails the step, even as the elbow rises.
		lamp.xRot = -(body.xRot + arm.xRot + hand.xRot) + .14f * swing
			+ .04f * (float)Math.sin(state.ageInTicks * .13f) + .23f * recoil;
	}

	private void watchman(SensitiveRenderer.State state, float elapsed, float speed) {
		float ticks = state.watchmanTicks;
		float impact = SensitiveMob.WATCHMAN_IMPACT_TICK;
		float recover = smooth((SensitiveMob.WATCHMAN_ATTACK_DURATION + 1 - ticks)
			/ (SensitiveMob.WATCHMAN_ATTACK_DURATION - impact));
		float drive = smooth((ticks - impact + 4)/4);
		float draw = smooth((ticks - 1)/(impact - 7)) * (1 - drive);
		float hit = drive * recover;
		// A new pulse can turn the plates mid-swing, but the free arm must keep its counterweight.
		float salute = ticks > 0 || state.dischargeTicks > 0 ? 0 : smooth(elapsed/4)
			* smooth((SensitiveMob.WATCHMAN_GESTURE_DURATION - elapsed)/3);
		float listen = smooth(elapsed/3) * smooth(state.reaction/5);
		float aim = smooth(state.dischargeTicks/5)
			* smooth((SensitiveMob.WATCHMAN_DISCHARGE_FIRE + 9 - state.dischargeTicks)/5);

		// Vanilla advances the walk cycle by four units per block and sounds a step every 1/.6 blocks.
		float phase = state.walkAnimationPos * (float)(Math.PI * .6 / 4);
		float walk = speed * (1 - salute) * (1 - draw - hit) * (1 - aim);
		float stride = (float)Math.cos(phase) * walk;
		float lift = (float)Math.sin(phase) * walk;

		// Turn around the waist, keeping the feet planted while the right fist crosses the centreline.
		body.yRot = .35f*draw - .41f*hit - .14f*stride;
		body.xRot = -.10f*draw + .26f*hit;
		float lean = 14 * (float)Math.sin(body.xRot);
		body.x -= lean * (float)Math.sin(body.yRot);
		body.z -= lean * (float)Math.cos(body.yRot);
		body.y += 14 * (1 - (float)Math.cos(body.xRot)) + .65f*stride*stride;
		var head = body.getChild("head");
		// Face along the locked discharge and clear the crest as the plates turn inward.
		head.yRot = (1 - aim)*Math.clamp((float)Math.toRadians(state.yRot) - body.yRot, -.76f, .76f);
		head.xRot = (1 - aim)*Math.clamp((float)Math.toRadians(state.xRot) - body.xRot, -.21f, .21f);

		for (int s = -1; s <= 1; s += 2) {
			var leg = root.getChild("leg" + s);
			leg.xRot = .58f*s*stride;
			// Keep the outer sole edge grounded on the supporting half of the stride.
			float sole = leg.xRot > 0 ? 4.5f : 2.5f;
			leg.y += 18*(1 - (float)Math.cos(leg.xRot)) - sole*Math.abs((float)Math.sin(leg.xRot))
				- 1.35f*Math.max(0, s*lift);
			var arm = body.getChild("arm" + s);
			arm.xRot -= .29f*s*stride;
			if (s == 1) {
				arm.xRot += -1.33f*salute - .52f*draw + .49f*hit;
			} else {
				arm.xRot += .91f*draw - 1.29f*hit;
				arm.zRot += .43f*draw;
				arm.yRot -= .43f*draw;
			}

			// The plates track the pulse independently of the gaze and the twist of the torso.
			var plate = body.getChild("plate" + s);
			plate.yRot = ((float)Math.toRadians(state.watchmanYaw) - body.yRot) * listen;
			// Clear the crest on one side and leave room for the striking shoulder on the other.
			float forward = (float)Math.cos(plate.yRot);
			if (s == 1) {
				plate.zRot += .24f * (1 - forward) + .19f * Math.abs((float)Math.sin(plate.yRot));
			} else {
				plate.zRot *= 1 - listen;
			}
			plate.xRot += .30f*listen*forward;
			// Brace the shoulders and converge the two inlays on the locked lane.
			arm.xRot += .18f*aim;
			plate.xRot += (.30f - plate.xRot)*aim;
			plate.yRot += (.07f*s - plate.yRot)*aim;
			// Retain clearance until a rear-facing spur has passed the crest.
			plate.zRot *= 1 - aim*aim;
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
