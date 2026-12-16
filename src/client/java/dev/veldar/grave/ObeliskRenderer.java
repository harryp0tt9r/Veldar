package dev.veldar.grave;

import com.mojang.blaze3d.vertex.PoseStack;

import net.fabricmc.fabric.api.client.rendering.v1.level.LevelExtractionEvents;

import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderer;
import net.minecraft.client.renderer.blockentity.state.BlockEntityRenderState;
import net.minecraft.client.renderer.feature.ModelFeatureRenderer;
import net.minecraft.client.renderer.state.level.BlockOutlineRenderState;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;

import eu.pb4.graves.registry.GraveAppearance;
import eu.pb4.graves.registry.GraveBlock;
import eu.pb4.graves.registry.GraveBlockEntity;

/** Chunk models carry the stone and dormant seal. Only the shadow is animated. */
public final class ObeliskRenderer implements BlockEntityRenderer<GraveBlockEntity, ObeliskRenderer.State> {
	private static final VoxelShape COLUMN = Shapes.box(0, 0, 0, 1, 2, 1);
	private static final VoxelShape FROM_TOP = COLUMN.move(0, -1, 0);

	/** Keep the actual hit cell for use, ray casts and debug geometry. Only the visible outline spans both halves. */
	public static void registerOutline() {
		LevelExtractionEvents.AFTER_BLOCK_OUTLINE_EXTRACTION.register((context, hit) -> {
			var frame = context.levelState();
			var outline = frame.blockOutlineRenderState;
			if (outline == null) return;
			var pos = outline.pos();
			var state = context.level().getBlockState(pos);
			if (!(state.getBlock() instanceof GraveBlock)) return;
			boolean upper = state.getValue(GraveBlock.HALF) == DoubleBlockHalf.UPPER;
			var other = context.level().getBlockState(upper ? pos.below() : pos.above());
			if (!other.is(state.getBlock()) || other.getValue(GraveBlock.HALF) == state.getValue(GraveBlock.HALF)) return;
			frame.blockOutlineRenderState = new BlockOutlineRenderState(pos, outline.isTranslucent(), outline.highContrast(),
				upper ? FROM_TOP : COLUMN, outline.collisionShape(), outline.occlusionShape(), outline.interactionShape());
		});
	}

	public static final class State extends BlockEntityRenderState {
		VoidObeliskDetails.Seal seal;
		long seed;
		double ticks;
		float strength;
		boolean nearby;
		boolean floor;
		boolean legacyCrown;
		private boolean raisedCrown;

		public boolean raisedCrown() {
			return raisedCrown;
		}
	}

	@Override
	public State createRenderState() {
		return new State();
	}

	@Override
	public void extractRenderState(GraveBlockEntity entity, State state, float partialTicks, Vec3 cameraPos,
			ModelFeatureRenderer.CrumblingOverlay crumbling) {
		BlockEntityRenderState.extractBase(entity, state, crumbling);
		var level = entity.getLevel();
		var lower = entity.getBlockPos();
		var appearance = entity.getBlockState().getValue(GraveBlock.APPEARANCE);
		state.seal = VoidObeliskDetails.seal(appearance);
		state.legacyCrown = appearance == GraveAppearance.BASE;
		state.raisedCrown = false;
		if (state.legacyCrown) {
			var upper = level.getBlockState(lower.above());
			var above = lower.above(2);
			state.raisedCrown = upper.is(entity.getBlockState().getBlock())
				&& upper.getValue(GraveBlock.HALF) == DoubleBlockHalf.UPPER
				&& level.isInsideBuildHeight(above.getY()) && level.isEmptyBlock(above);
		}
		state.seed = lower.asLong();
		state.ticks = level.getGameTime() + (double) partialTicks + Math.floorMod(state.seed, 137);
		float power = Math.clamp(entity.getPower(), 0, 100) / 100F;
		state.strength = power == 0 ? 0 : switch (entity.getGraveState()) {
			case FRESH -> .46F;
			case ROOTED -> .18F + .82F * power;
			case OPEN, MEMORIAL -> 0;
		};
		state.nearby = lower.distToCenterSqr(cameraPos.x, cameraPos.y, cameraPos.z) <= 18 * 18;
		var below = lower.below();
		state.floor = state.nearby && state.strength > 0 && level.getBlockState(below).isFaceSturdy(level, below, Direction.UP);
	}

	@Override
	public void submit(State state, PoseStack stack, SubmitNodeCollector collector, CameraRenderState camera) {
		VoidObeliskDetails.submit(state, stack, collector, camera);
	}

	@Override
	public int getViewDistance() {
		return 32;
	}
}
