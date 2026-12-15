package dev.veldar.crafting;

import com.mojang.blaze3d.vertex.PoseStack;

import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderer;
import net.minecraft.client.renderer.blockentity.state.BlockEntityRenderState;
import net.minecraft.client.renderer.feature.ModelFeatureRenderer;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.util.LightCoordsUtil;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.phys.Vec3;

public final class CrystalChargerRenderer implements BlockEntityRenderer<CrystalChargerBlockEntity, CrystalChargerRenderer.State> {
	public static final class State extends BlockEntityRenderState {
		int color;
		boolean charging;
		float top;
	}

	@Override
	public State createRenderState() {
		return new State();
	}

	@Override
	public void extractRenderState(CrystalChargerBlockEntity entity, State state, float partialTicks,
			Vec3 cameraPos, ModelFeatureRenderer.CrumblingOverlay crumbling) {
		BlockEntityRenderState.extractBase(entity, state, crumbling);
		state.color = entity.crystalColor();
		state.charging = entity.getBlockState().getValue(CrystalChargerBlock.LIT);
		var level = entity.getLevel();
		var above = level == null ? entity.getBlockState() : level.getBlockState(entity.getBlockPos().above());
		boolean complete = above.is(entity.getBlockState().getBlock())
			&& above.getValue(CrystalChargerBlock.HALF) == DoubleBlockHalf.UPPER;
		state.top = complete ? 26.5F : 16;
	}

	@Override
	public boolean shouldRenderOffScreen() {
		return true; // The crystal reaches into the upper block above this renderer's origin.
	}

	@Override
	public void submit(State state, PoseStack stack, SubmitNodeCollector collector, CameraRenderState camera) {
		if (state.color == 0) return;
		int color = state.color;
		int light = state.charging ? LightCoordsUtil.FULL_BRIGHT : state.lightCoords;
		collector.submitCustomGeometry(stack, StationCrystalMesh.MATERIAL, (pose, out) ->
			StationCrystalMesh.prism(pose, out, 8, 8, 3.25F, 5.5F, state.top, state.top, 3.25F, color, light));
	}
}
