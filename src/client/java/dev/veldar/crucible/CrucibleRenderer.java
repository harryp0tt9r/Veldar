package dev.veldar.crucible;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;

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

import org.jspecify.annotations.Nullable;

public final class CrucibleRenderer implements BlockEntityRenderer<CrucibleBlockEntity, CrucibleRenderer.State> {
	public static final class State extends BlockEntityRenderState {
		public ItemStackRenderState item = new ItemStackRenderState();
		public int itemLightCoords;
		public float itemRise;
		float itemRotation;
		float runeBrightness;
		double smallProgress;
		@Nullable SmallCrucibleAnimation particleAnimation;
	}

	private final ItemModelResolver itemModelResolver;

	public CrucibleRenderer(BlockEntityRendererProvider.Context context) {
		this.itemModelResolver = context.itemModelResolver();
	}

	@Override
	public State createRenderState() {
		return new State();
	}

	@Override
	public void extractRenderState(CrucibleBlockEntity entity, State state, float partialTicks, Vec3 cameraPos,
			ModelFeatureRenderer.CrumblingOverlay crumbling) {
		BlockEntityRenderState.extractBase(entity, state, crumbling);
		var level = entity.getLevel();
		var pos = entity.getBlockPos();
		var above = pos.above();
		state.itemLightCoords = LightCoordsUtil.pack(level.getBrightness(LightLayer.BLOCK, above),
			level.getBrightness(LightLayer.SKY, above));
		state.itemRise = entity.getRiteRise() / 40.0F;
		state.itemRotation = 0;
		state.runeBrightness = 0;
		state.particleAnimation = null;
		SmallCrucibleAnimation small = entity.getSmallAnimation();
		if (small != null) {
			double progress = small.progress(level.getGameTime(), partialTicks);
			double ignition = SmallCrucibleEffects.ease(progress / SmallCrucibleAnimation.ACTIVATION_END);
			double transform = Math.clamp((progress - SmallCrucibleAnimation.ABSORPTION_END)
				/ (1 - SmallCrucibleAnimation.ABSORPTION_END), 0, 1);
			state.smallProgress = progress;
			state.itemRise = (float) (0.32 * ignition + transform * 0.06);
			state.itemRotation = (float) (360 * SmallCrucibleEffects.ease(transform));
			state.runeBrightness = SmallCrucibleEffects.runeBrightness(progress);
			if (progress >= SmallCrucibleAnimation.ACTIVATION_END && progress < 1
					&& SmallCrucibleEffects.withinParticleBudget(level, pos, cameraPos)) {
				state.particleAnimation = small;
			}
		}
		this.itemModelResolver.updateForTopItem(state.item, entity.getItemForRender(), ItemDisplayContext.FIXED,
			level, null, pos.hashCode());
	}

	@Override
	public void submit(State state, PoseStack poseStack, SubmitNodeCollector collector, CameraRenderState camera) {
		CrucibleRunes.CENTER.submit(poseStack, collector, state.runeBrightness);
		if (state.particleAnimation != null) {
			SmallCrucibleEffects.submit(poseStack, collector, camera, state.blockPos,
				state.particleAnimation, state.smallProgress);
		}
		if (state.item.isEmpty()) return;
		poseStack.pushPose();
		poseStack.translate(0.5F, 1.21F + state.itemRise, 0.5F);
		if (state.itemRotation != 0) poseStack.rotateDegrees(Axis.YP, state.itemRotation);
		poseStack.scale(0.65F, 0.65F, 0.65F);
		state.item.submit(poseStack, collector, state.itemLightCoords, OverlayTexture.NO_OVERLAY, 0);
		poseStack.popPose();
	}
}
