package dev.veldar.izbornik;

import java.util.WeakHashMap;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import net.fabricmc.fabric.api.client.rendering.v1.RenderStateDataKey;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.entity.state.ArmedEntityRenderState;
import net.minecraft.client.renderer.entity.state.AvatarRenderState;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.player.Player;

/** Only extraction consults live players. Geometry and model submission use a single frame snapshot. */
public record ReadingPose(float progress, boolean crouching, float age) {
	private static final RenderStateDataKey<ReadingPose> KEY = RenderStateDataKey.create();
	private static final WeakHashMap<Player, Motion> MOTION = new WeakHashMap<>();
	private record Motion(float age, float progress) {}

	public static void extract(Player player, AvatarRenderState state, float partial) {
		var mc = Minecraft.getInstance();
		float progress;
		if (player == mc.player) {
			if (!(mc.gui.screen() instanceof BookScreen screen)) return;
			progress = screen.readingPose();
		} else {
			boolean reading = BookMenu.reading(player);
			Motion last = MOTION.get(player);
			if (!reading && last == null) return;
			if (!player.isAlive() || (!player.getMainHandItem().is(Izbornik.BOOK) && !player.getOffhandItem().is(Izbornik.BOOK))) {
				MOTION.remove(player);
				return;
			}
			float age = player.tickCount + partial;
			float elapsed = last == null ? 0 : Math.max(0, age-last.age);
			progress = Math.clamp((last == null ? 0 : last.progress) + elapsed *
				(reading ? 1f / BookAnimation.OPEN : -1f / BookAnimation.CLOSE), 0, 1);
			if (!reading && progress <= 0) {
				MOTION.remove(player);
				return;
			}
			MOTION.put(player, new Motion(age, progress));
		}
		state.setData(KEY, new ReadingPose(progress, state.isCrouching, state.ageInTicks));
	}

	public static ReadingPose from(ArmedEntityRenderState state) {
		return state instanceof AvatarRenderState avatar ? avatar.getData(KEY) : null;
	}

	private float lift() { return smooth(progress * 3.5f); }
	private float open() { return smooth((progress - .22f) / .72f); }
	private static float smooth(float t) {
		t = Math.clamp(t, 0, 1);
		return t*t*(3-2*t);
	}

	public void arms(ModelPart left, ModelPart right) {
		float lift = lift();
		float angle = -1.19f - .12f * open();
		float inward = .25f - .2f * open();
		for (ModelPart arm : new ModelPart[]{left, right}) {
			arm.xRot = Mth.lerp(lift, arm.xRot, angle);
			arm.yRot = Mth.lerp(lift, arm.yRot, (arm == left ? 1 : -1) * inward);
			arm.zRot *= 1-lift;
		}
	}

	public void thirdPerson(PoseStack stack, SubmitNodeCollector nodes, int light) {
		stack.pushPose();
		stack.translate(0, (crouching ? .48f : .26f) + .39f*(1-lift()), -.57f + .32f*(1-lift()));
		stack.rotateDegrees(Axis.XP, 53);
		stack.rotateDegrees(Axis.ZP, 180);
		book(stack, nodes, light, .0175f, true);
		stack.popPose();
	}

	public void positionHand(PoseStack stack, HumanoidArm arm) {
		int sign = arm == HumanoidArm.RIGHT ? 1 : -1;
		float width = .22f + .19f*open();
		if (arm == HumanoidArm.LEFT) width -= .095f * swing();
		stack.translate(sign*(width + .15f*(1-lift())), -.19f-.38f*(1-lift()), -.66f);
		stack.rotateDegrees(Axis.YP, sign*25);
		stack.rotateDegrees(Axis.XP, -58);
		stack.translate(sign*6f/16f, -11f/16f, 0);
	}

	// Make room for the free edge as it swings towards the camera.
	private float swing() {
		return (float) Math.sin(Math.PI * open());
	}

	public void firstPerson(PoseStack stack, SubmitNodeCollector nodes, int light) {
		stack.pushPose();
		stack.translate(0, -.025f - .32f*(1-lift()), -.82f - .14f*swing());
		stack.rotateDegrees(Axis.XP, -18);
		stack.rotateDegrees(Axis.ZP, (1-open()) * 9);
		book(stack, nodes, light, .0165f, false);
		stack.popPose();
	}

	private void book(PoseStack stack, SubmitNodeCollector nodes, int light, float unit, boolean showSky) {
		stack.scale(unit, unit, unit);
		stack.translate(-12*(1-open()), 0, 0);
		HeldBook.submit(stack, nodes, light, open(), showSky, age);
	}
}
