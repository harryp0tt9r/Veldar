package dev.veldar.crafting;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;

import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderer;
import net.minecraft.client.renderer.blockentity.state.BlockEntityRenderState;
import net.minecraft.client.renderer.feature.ModelFeatureRenderer;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.core.BlockPos;
import net.minecraft.util.LightCoordsUtil;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.Vec3;

public final class WorkbenchRenderer implements BlockEntityRenderer<WorkbenchBlockEntity, WorkbenchRenderer.State> {
	// Slot order as viewed from the north-facing side of the table.
	private static final float[] SOCKET_X = {13.625F, 11.375F, 8, 4.625F, 2.375F};
	private static final float[] SOCKET_Z = {8.75F, 12.25F, 13.625F, 12.25F, 8.75F};

	public static final class State extends BlockEntityRenderState {
		final int[] colors = new int[SOCKET_X.length];
		boolean occupied;
		float rotation;
		int crystalLight;
	}

	@Override
	public State createRenderState() {
		return new State();
	}

	@Override
	public void extractRenderState(WorkbenchBlockEntity entity, State state, float partialTicks,
			Vec3 cameraPos, ModelFeatureRenderer.CrumblingOverlay crumbling) {
		BlockEntityRenderState.extractBase(entity, state, crumbling);
		state.occupied = false;
		for (int index = 0; index < state.colors.length; index++) {
			int color = entity.socketColor(index);
			state.colors[index] = color;
			state.occupied |= color != 0;
		}
		state.rotation = 180 - entity.getBlockState().getValue(BlockStateProperties.HORIZONTAL_FACING).toYRot();
		BlockPos above = entity.getBlockPos().above();
		var level = entity.getLevel();
		state.crystalLight = level == null ? state.lightCoords : LightCoordsUtil.pack(
			level.getBrightness(LightLayer.BLOCK, above), level.getBrightness(LightLayer.SKY, above));
	}

	@Override
	public void submit(State state, PoseStack stack, SubmitNodeCollector collector, CameraRenderState camera) {
		if (!state.occupied) return;
		stack.pushPose();
		stack.translate(0.5F, 0, 0.5F);
		stack.rotateDegrees(Axis.YP, state.rotation);
		stack.translate(-0.5F, 0, -0.5F);
		collector.submitCustomGeometry(stack, StationCrystalMesh.MATERIAL, (pose, out) -> {
			for (int index = 0; index < state.colors.length; index++) {
				int color = state.colors[index];
				if (color == 0) continue;
				float top = index == 2 ? 15.9F : 15.55F;
				StationCrystalMesh.prism(pose, out, SOCKET_X[index], SOCKET_Z[index], 0.72F,
					12.85F, top - 0.64F, top, 0.32F, color, state.crystalLight);
			}
		});
		stack.popPose();
	}
}
