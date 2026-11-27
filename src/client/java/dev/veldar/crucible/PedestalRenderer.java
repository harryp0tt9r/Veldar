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
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.phys.Vec3;

public final class PedestalRenderer implements BlockEntityRenderer<PedestalBlockEntity, PedestalRenderer.State> {
	public static final class State extends BlockEntityRenderState {
		public ItemStackRenderState item = new ItemStackRenderState();
		public int itemLightCoords;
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
		state.item = new ItemStackRenderState();
		state.itemLightCoords = entity.getLevel().getBrightness(net.minecraft.world.level.LightLayer.BLOCK, entity.getBlockPos().above()) << 4
			| entity.getLevel().getBrightness(net.minecraft.world.level.LightLayer.SKY, entity.getBlockPos().above()) << 20;
		this.itemModelResolver.updateForTopItem(state.item, entity.getItemForRender(), ItemDisplayContext.FIXED,
			entity.getLevel(), null, entity.getBlockPos().hashCode());
	}

	@Override
	public void submit(State state, PoseStack poseStack, SubmitNodeCollector collector, CameraRenderState camera) {
		if (state.item.isEmpty()) return;
		poseStack.pushPose();
		poseStack.translate(0.5F, 1.0F, 0.5F);
		poseStack.scale(0.6F, 0.6F, 0.6F);
		state.item.submit(poseStack, collector, state.itemLightCoords, 0, 0);
		poseStack.popPose();
	}
}
