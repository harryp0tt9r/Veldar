package dev.veldar.client;

import java.util.ArrayList;

import com.mojang.blaze3d.vertex.PoseStack;
import dev.veldar.shrine.ShrineSnake;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.entity.EntityRenderer;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.client.renderer.entity.state.EntityRenderState;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;

final class ShrineSnakeRenderer extends EntityRenderer<ShrineSnake, ShrineSnakeRenderer.State> {
	private static final float SCALE = .6F;

	static final class State extends EntityRenderState {
		float yaw;
		boolean biting;
		boolean hurt;
	}

	ShrineSnakeRenderer(EntityRendererProvider.Context context) {
		super(context);
		shadowRadius = .24F;
	}

	@Override
	public State createRenderState() {
		return new State();
	}

	@Override
	public void extractRenderState(ShrineSnake snake, State state, float partialTick) {
		super.extractRenderState(snake, state, partialTick);
		state.yaw = Mth.rotLerp(partialTick, snake.yRotO, snake.getYRot());
		state.biting = snake.biteWindingUp();
		state.hurt = snake.hurtTime > 0;
	}

	@Override
	public void submit(State state, PoseStack stack, SubmitNodeCollector collector, CameraRenderState camera) {
		super.submit(state, stack, collector, camera);
		if (state.isInvisible) return;
		var heading = Vec3.directionFromRotation(0, state.yaw);
		var sideways = new Vec3(-heading.z, 0, heading.x);
		var joints = new ArrayList<Vec3>(AdderRenderer.jointCount());
		double along = .34;
		for (int joint = 0; joint < AdderRenderer.jointCount(); joint++) {
			double sway = Math.sin(state.ageInTicks * .48 + joint * .7) * .075;
			double height = state.biting ? Math.max(0, 3 - joint) * .075 : 0;
			joints.add(heading.scale(along).add(sideways.scale(sway)).add(0, height, 0));
			if (joint + 1 < AdderRenderer.jointCount()) along -= ClientAdder.segmentLength(joint) * .38;
		}
		AdderRenderer.submitBody(stack, collector, joints, state.biting, Vec3.ZERO, point -> state.lightCoords,
			OverlayTexture.pack(0, OverlayTexture.v(state.hurt)), state.outlineColor, SCALE);
	}
}
