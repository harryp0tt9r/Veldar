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
import net.minecraft.core.BlockPos;
import net.minecraft.util.LightCoordsUtil;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.phys.Vec3;

import org.jspecify.annotations.Nullable;

public final class CrucibleRenderer implements BlockEntityRenderer<CrucibleBlockEntity, CrucibleRenderer.State> {
	public static final class State extends BlockEntityRenderState {
		public ItemStackRenderState item = new ItemStackRenderState();
		public int itemLightCoords;
		public int floorLines;
		public @Nullable BlockPos pulseOffset;
		public double pulseProgress;
		public int pulseColor;
		public float itemRise;
		public Vec3 itemAnchor = CrucibleItemPose.center(-1, 0);
		float itemRotation;
		float runeBrightness;
		float wellBrightness;
		int particleDetail;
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
		SmallCrucibleAnimation small = entity.getSmallAnimation();
		double progress = small == null ? -1 : small.progress(level.getGameTime(), partialTicks);
		double effectsProgress = small == null ? -1 : small.effectsProgress(progress);
		state.smallProgress = effectsProgress;
		CrucibleFloor.extract(level, pos, state, small);
		state.itemRise = CrucibleItemPose.centerRise(progress, entity.getRiteRise());
		state.itemAnchor = CrucibleItemPose.center(progress, entity.getRiteRise());
		state.itemRotation = CrucibleItemPose.centerYaw(progress);
		boolean legacyLit = small == null && CrucibleLighting.isLit(entity.getBlockState());
		float glow = legacyLit ? 0.75F : SmallCrucibleEffects.centerRune(effectsProgress);
		state.runeBrightness = CrucibleRunes.CENTER.interpolate(entity, small != null || legacyLit,
			level.getGameTime() + (double) partialTicks, glow);
		state.wellBrightness = legacyLit ? state.runeBrightness * 0.6F : SmallCrucibleEffects.wellBrightness(effectsProgress);
		state.particleDetail = 0;
		state.particleAnimation = null;
		if (small != null && progress < 1 && cameraPos != null
				&& SmallCrucibleEffects.withinParticleBudget(level, pos, cameraPos)) {
			state.particleDetail = SmallCrucibleEffects.particleDetail();
			if (state.particleDetail != 0) state.particleAnimation = small;
		}
		this.itemModelResolver.updateForTopItem(state.item, entity.getItemForRender(), ItemDisplayContext.FIXED,
			level, null, pos.hashCode());
	}

	@Override
	public void submit(State state, PoseStack poseStack, SubmitNodeCollector collector, CameraRenderState camera) {
		CrucibleFloor.submit(poseStack, collector, state);
		CrucibleRunes.CENTER.submit(poseStack, collector, state.runeBrightness, state.wellBrightness);
		if (state.particleAnimation != null) {
			SmallCrucibleEffects.submit(poseStack, collector, camera, state.blockPos,
				state.particleAnimation, state.smallProgress, state.itemAnchor, state.particleDetail);
		}
		if (state.item.isEmpty()) return;
		poseStack.pushPose();
		poseStack.translate(state.itemAnchor.x, state.itemAnchor.y, state.itemAnchor.z);
		if (state.itemRotation != 0) poseStack.rotateDegrees(Axis.YP, state.itemRotation);
		poseStack.scale(0.65F, 0.65F, 0.65F);
		state.item.submit(poseStack, collector, state.itemLightCoords, OverlayTexture.NO_OVERLAY, 0);
		poseStack.popPose();
	}
}
