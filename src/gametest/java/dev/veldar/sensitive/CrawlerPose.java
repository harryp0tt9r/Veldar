package dev.veldar.sensitive;

import net.minecraft.client.Minecraft;

/** Exercise the registered renderer and its actual articulated model on the client thread. */
public record CrawlerPose(float left, float right, float heart, float body) {
	/** Compare both halves of a stride. The raised tripod must travel toward model front (-Z). */
	public static void checkWalk(Minecraft client, SensitiveMob mob) {
		var renderer = (SensitiveRenderer) client.getEntityRenderDispatcher().getRenderer(mob);
		var state = renderer.createRenderState();
		renderer.extractRenderState(mob, state, 0);
		var model = renderer.getModel();
		var body = model.root().getChild("body");
		state.walkAnimationSpeed = 1;
		for (int side : new int[] {-1, 1}) {
			for (int leg = -1; leg <= 1; leg++) {
				var knee = body.getChild("knee" + side + "_" + leg);
				float middle = side * (leg == 0 ? -1 : 1) > 0 ? 1.5f : .5f;
				state.walkAnimationPos = (float) ((middle - .25) * Math.PI / .68);
				model.setupAnim(state);
				float startZ = -side * (float) Math.sin(knee.yRot);
				float liftedY = knee.y;
				state.walkAnimationPos = (float) ((middle + .25) * Math.PI / .68);
				model.setupAnim(state);
				if (-side * Math.sin(knee.yRot) >= startZ) throw new AssertionError("backwards stride");
				state.walkAnimationPos = (float) ((middle + 1) * Math.PI / .68);
				model.setupAnim(state);
				if (knee.y <= liftedY) throw new AssertionError("leg did not lift on forward stride");
			}
		}
	}

	public static CrawlerPose read(Minecraft client, SensitiveMob mob) {
		var renderer = (SensitiveRenderer) client.getEntityRenderDispatcher().getRenderer(mob);
		var state = renderer.createRenderState();
		renderer.extractRenderState(mob, state, 0);
		var model = renderer.getModel();
		model.setupAnim(state);
		var body = model.root().getChild("body");
		return new CrawlerPose(body.getChild("shell-1").zRot, body.getChild("shell1").zRot,
			body.getChild("heart").y, body.y);
	}
}
