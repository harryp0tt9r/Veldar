package dev.veldar.crucible;

import com.mojang.blaze3d.vertex.PoseStack;

import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderer;
import net.minecraft.client.renderer.blockentity.BlockEntityRendererProvider;
import net.minecraft.client.renderer.blockentity.state.BlockEntityRenderState;
import net.minecraft.client.renderer.feature.ModelFeatureRenderer;
import net.minecraft.client.renderer.item.ItemModelResolver;
import net.minecraft.client.renderer.item.ItemStackRenderState;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.util.LightCoordsUtil;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.phys.Vec3;

public final class PedestalRenderer implements BlockEntityRenderer<PedestalBlockEntity, PedestalRenderer.State> {
	private static final float ITEM_SCALE = 0.60F;

	public static final class State extends BlockEntityRenderState {
		public ItemStackRenderState item = new ItemStackRenderState();
		public int itemLightCoords;
		float itemRise;
		float itemScale;
		float runeBrightness;
	}

	private final ItemModelResolver itemModelResolver;

	public PedestalRenderer(BlockEntityRendererProvider.Context context) {
		this.itemModelResolver = context.itemModelResolver();
	}

	@Override
	public State createRenderState() {
		return new State();
	}

	@Override
	public void extractRenderState(PedestalBlockEntity entity, State state, float partialTicks, Vec3 cameraPos,
			ModelFeatureRenderer.CrumblingOverlay crumbling) {
		BlockEntityRenderState.extractBase(entity, state, crumbling);
		var level = entity.getLevel();
		var pos = entity.getBlockPos();
		var above = pos.above();
		state.itemLightCoords = LightCoordsUtil.pack(level.getBrightness(LightLayer.BLOCK, above),
			level.getBrightness(LightLayer.SKY, above));
		state.itemRise = 0;
		state.itemScale = ITEM_SCALE;
		state.runeBrightness = 0;
		SmallCrucibleAnimation small = entity.getSmallAnimation();
		if (small != null) {
			double progress = small.progress(level.getGameTime(), partialTicks);
			state.runeBrightness = SmallCrucibleEffects.runeBrightness(progress);
			if (small.offeringIndex() >= 0) {
				double time = SmallCrucibleEffects.offeringTime(progress, small.offeringIndex(), small.offerings().size());
				state.itemRise = (float) (0.25 * SmallCrucibleEffects.ease(time / 0.30));
				state.itemScale *= (float) (1 - SmallCrucibleEffects.ease((time - 0.62) / 0.38));
			}
		}
		this.itemModelResolver.updateForTopItem(state.item, entity.getItemForRender(), ItemDisplayContext.FIXED,
			level, null, pos.hashCode());
	}

	@Override
	public void submit(State state, PoseStack poseStack, SubmitNodeCollector collector, CameraRenderState camera) {
		CrucibleRunes.PEDESTAL.submit(poseStack, collector, state.runeBrightness);
		if (state.item.isEmpty() || state.itemScale <= 0) return;
		poseStack.pushPose();
		poseStack.translate(0.5F, 1.18F + state.itemRise, 0.5F);
		poseStack.scale(state.itemScale, state.itemScale, state.itemScale);
		state.item.submit(poseStack, collector, state.itemLightCoords, OverlayTexture.NO_OVERLAY, 0);
		poseStack.popPose();
	}
}
