package dev.veldar.crafting;

import com.mojang.blaze3d.vertex.PoseStack;

import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderer;
import net.minecraft.client.renderer.blockentity.state.BlockEntityRenderState;
import net.minecraft.client.renderer.feature.ModelFeatureRenderer;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.phys.Vec3;

public final class CrystalChargerRenderer implements BlockEntityRenderer<CrystalChargerBlockEntity, CrystalChargerRenderer.State> {
	public static final class State extends BlockEntityRenderState {
		int color;
		boolean charging;
		boolean complete;
		float spark;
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
		state.complete = above.is(entity.getBlockState().getBlock())
			&& above.getValue(CrystalChargerBlock.HALF) == DoubleBlockHalf.UPPER;
		state.spark = level == null ? 0 : (level.getGameTime() % 12 + partialTicks) / 12;
	}

	@Override
	public boolean shouldRenderOffScreen() {
		return true; // The crystal reaches into the upper block above this renderer's origin.
	}

	@Override
	public void submit(State state, PoseStack stack, SubmitNodeCollector collector, CameraRenderState camera) {
		if (state.color == 0) return;
		// The lamp stays lit until extraction. Only the moving sparks track the charge timer.
		int color = state.color;
		boolean complete = state.complete;
		float spark = state.charging ? state.spark : -1;
		collector.submitCustomGeometry(stack, StationCrystalMesh.MATERIAL, (pose, out) ->
			StationCrystalMesh.lantern(pose, out, color, complete, spark));
		collector.submitCustomGeometry(stack, StationCrystalMesh.GLOW, (pose, out) ->
			StationCrystalMesh.glow(pose, out, color, complete));
	}
}
