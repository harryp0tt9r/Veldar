package dev.veldar.sensitive;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.CollisionContext;

/** The tell follows the moving inlays. The flash follows the same fixed lanes as the hit. */
final class WatchmanArc {
	private static final int FIRE = SensitiveMob.WATCHMAN_DISCHARGE_FIRE;

	private WatchmanArc() {}

	static float brightness(float tick) {
		if (tick <= 0) return 0;
		return Math.clamp(Math.min(.2f + .8f*tick/FIRE, (FIRE + 5 - tick)/4), 0, 1);
	}

	static void submit(PoseStack stack, SubmitNodeCollector collector, SensitiveModel model,
			SensitiveRenderer.State state) {
		var level = Minecraft.getInstance().level;
		if (level == null || state.camera == null) return;
		float flash = state.plateFlash;
		float age = state.dischargeTicks - FIRE;
		model.setupAnim(state);
		var body = model.root().getChild("body");
		for (int side = -1; side <= 1; side += 2) {
			stack.pushPose();
			model.root().translateAndRotate(stack);
			body.translateAndRotate(stack);
			body.getChild("plate" + side).translateAndRotate(stack);
			stack.translate(0, -6.7f/16, -1.51f/16);
			collector.order(2).submitCustomGeometry(stack, SensitiveLight.ADDITIVE, (pose, out) -> {
				strip(pose, out, .020f, .114f, flash, 0xeaffff);
				strip(pose, out, .022f + .032f*flash, .126f, flash*.48f, 0x78ffeb);
				strip(pose, out, .035f + .065f*flash, .15f, flash*.19f, 0x68fbdc);
			});
			stack.popPose();
			if (age < 0 || age >= 4) continue;

			var feet = new Vec3(state.x, state.y, state.z);
			var from = WatchmanDischarge.start(feet, state.bodyRot, side);
			var to = WatchmanDischarge.end(feet, state.bodyRot, side);
			var stop = level.clipIncludingBorder(new ClipContext(from, to, ClipContext.Block.COLLIDER,
				ClipContext.Fluid.NONE, CollisionContext.empty())).getLocation();
			var delta = stop.subtract(from);
			if (delta.lengthSqr() < .0001) continue;
			var local = from.subtract(state.camera.pos);
			PoseStack beam = new PoseStack();
			beam.translate(local.x, local.y, local.z);
			int sign = side;
			collector.order(2).submitCustomGeometry(beam, SensitiveLight.ADDITIVE,
				(pose, out) -> arc(pose, out, delta, sign, age));
		}
	}

	private static void strip(PoseStack.Pose pose, VertexConsumer out, float w, float h, float alpha, int rgb) {
		int color = (int)(alpha*255) << 24 | rgb;
		out.addVertex(pose, -w, -h, 0).setColor(color);
		out.addVertex(pose, -w, h, 0).setColor(color);
		out.addVertex(pose, w, h, 0).setColor(color);
		out.addVertex(pose, w, -h, 0).setColor(color);
	}

	private static void arc(PoseStack.Pose pose, VertexConsumer out, Vec3 delta, int side, float age) {
		var right = new Vec3(delta.z, 0, -delta.x).normalize();
		var up = delta.cross(right).normalize();
		float strength = Math.min(1, (4 - age)/3);
		var a = Vec3.ZERO;
		int count = Math.max(1, (int)Math.ceil(delta.length()*3));
		for (int i = 1; i <= count; i++) {
			var b = delta.scale((double)i/count);
			if (i < count) {
				double phase = i*2.37 + side*1.2 + (int)age;
				b = b.add(right.scale(.042*Math.sin(phase))).add(up.scale(.05*Math.cos(phase*1.43)));
			}
			for (int axis = 0; axis < 2; axis++) {
				var normal = axis == 0 ? right : up;
				ribbon(pose, out, a, b, normal.scale(.074*strength), (int)(80*strength) << 24 | 0x65f7dc);
				ribbon(pose, out, a, b, normal.scale(.024*strength), (int)(245*strength) << 24 | 0xeaffff);
			}
			a = b;
		}
	}

	private static void ribbon(PoseStack.Pose pose, VertexConsumer out, Vec3 a, Vec3 b, Vec3 width, int color) {
		vertex(pose, out, a.subtract(width), color);
		vertex(pose, out, a.add(width), color);
		vertex(pose, out, b.add(width), color);
		vertex(pose, out, b.subtract(width), color);
	}

	private static void vertex(PoseStack.Pose pose, VertexConsumer out, Vec3 p, int color) {
		out.addVertex(pose, (float)p.x, (float)p.y, (float)p.z).setColor(color);
	}
}
