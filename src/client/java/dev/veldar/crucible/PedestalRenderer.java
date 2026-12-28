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
		Vec3 itemAnchor = CrucibleItemPose.pedestal(-1, -1, 0);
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
		SmallCrucibleAnimation small = entity.getSmallAnimation();
		boolean participating = small != null && small.offeringIndex() >= 0;
		double progress = participating ? small.effectsProgress(small.progress(level.getGameTime(), partialTicks)) : -1;
		int index = participating ? small.offeringIndex() : -1;
		int count = participating ? small.offerings().size() : 0;
		state.itemAnchor = CrucibleItemPose.pedestal(progress, index, count);
		state.itemScale = ITEM_SCALE;
		boolean legacyLit = small == null && CrucibleLighting.isLit(entity.getBlockState());
		float glow = legacyLit ? 0.70F : 0;
		if (participating) {
			double time = CrucibleItemPose.offeringTime(progress, index, count);
			state.itemScale *= (float) (1 - CrucibleItemPose.ease((time - 0.62) / 0.38));
			glow = SmallCrucibleEffects.pedestalRune(progress, time);
		}
		state.runeBrightness = CrucibleRunes.PEDESTAL.interpolate(entity, participating || legacyLit,
			level.getGameTime() + (double) partialTicks, glow);
		this.itemModelResolver.updateForTopItem(state.item, entity.getItemForRender(), ItemDisplayContext.FIXED,
			level, null, pos.hashCode());
	}

	@Override
	public void submit(State state, PoseStack poseStack, SubmitNodeCollector collector, CameraRenderState camera) {
		CrucibleRunes.PEDESTAL.submit(poseStack, collector, state.runeBrightness, state.runeBrightness * 0.8F);
		if (state.item.isEmpty() || state.itemScale <= 0) return;
		poseStack.pushPose();
		poseStack.translate(state.itemAnchor.x, state.itemAnchor.y, state.itemAnchor.z);
		poseStack.scale(state.itemScale, state.itemScale, state.itemScale);
		state.item.submit(poseStack, collector, state.itemLightCoords, OverlayTexture.NO_OVERLAY, 0);
		poseStack.popPose();
	}
}
