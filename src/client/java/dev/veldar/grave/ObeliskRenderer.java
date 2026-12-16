package dev.veldar.grave;

import com.mojang.blaze3d.vertex.PoseStack;

import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderer;
import net.minecraft.client.renderer.blockentity.state.BlockEntityRenderState;
import net.minecraft.client.renderer.feature.ModelFeatureRenderer;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.util.LightCoordsUtil;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.phys.Vec3;

import dev.veldar.item.VeldarBlocks;
import eu.pb4.graves.grave.GraveState;
import eu.pb4.graves.registry.GraveAppearance;
import eu.pb4.graves.registry.GraveBlock;
import eu.pb4.graves.registry.GraveBlockEntity;

/** Renders the live crystal, luminous fractures and crown of the two-cell obelisk. */
public final class ObeliskRenderer implements BlockEntityRenderer<GraveBlockEntity, ObeliskRenderer.State> {
	public static final class State extends BlockEntityRenderState {
		private boolean raisedCrown;
		final VoidObeliskDetails.State voidDetails = new VoidObeliskDetails.State();
		GraveAppearance appearance;
		int crownLight;
		float magic;
		float spiral;
		double phase;
		boolean motes;
		int floor;
		int blackenedFloor;
		GraveState life;
		float power;
		double ticks;
		boolean nearby;

		public boolean raisedCrown() {
			return raisedCrown;
		}
	}

	@Override
	public State createRenderState() {
		return new State();
	}

	@Override
	public void extractRenderState(GraveBlockEntity entity, State state, float partialTicks, Vec3 cameraPos, ModelFeatureRenderer.CrumblingOverlay crumbling) {
		BlockEntityRenderState.extractBase(entity, state, crumbling);
		GraveState life = entity.getGraveState();
		state.life = life;
		state.appearance = entity.getBlockState().getValue(GraveBlock.APPEARANCE);
		if (GraveAppearance.VOID_FORMS.contains(state.appearance)) {
			state.raisedCrown = false;
			VoidObeliskDetails.extract(entity, state.voidDetails, partialTicks, cameraPos, state.appearance);
			return;
		}
		var level = entity.getLevel();
		BlockPos lower = entity.getBlockPos();
		BlockPos above = lower.above(2);
		var upper = level.getBlockState(lower.above());
		state.raisedCrown = upper.getBlock() == entity.getBlockState().getBlock()
			&& upper.getValue(GraveBlock.HALF) == DoubleBlockHalf.UPPER
			&& level.isInsideBuildHeight(above.getY()) && level.getBlockState(above).isAir();
		state.crownLight = LightCoordsUtil.getLightCoords(level, state.raisedCrown ? above : lower.above());
		long time = level.getGameTime() + lower.getX() * 17L + lower.getZ() * 31L;
		state.phase = (Math.floorMod(time, 180) + partialTicks) / 180;
		state.ticks = Math.floorMod(time, 720) + partialTicks;
		float power = Math.clamp(entity.getPower(), 0, 100) / 100F;
		state.power = power;
		state.magic = switch (life) {
			case FRESH -> .32F;
			case OPEN -> .19F;
			case ROOTED -> .26F + .74F * power;
			case MEMORIAL -> .08F;
		};
		boolean nearby = lower.distToCenterSqr(cameraPos.x, cameraPos.y, cameraPos.z) <= 20 * 20;
		state.nearby = nearby;
		state.motes = nearby && life == GraveState.ROOTED && power >= .34F;
		// The upper power band of an already rooted obelisk is the bloom from the concept.
		// Ease in across the top band as the first purifying pulses lower the power.
		state.spiral = nearby && life == GraveState.ROOTED ? Math.clamp((power - .66F) * 4, 0, 1) : 0;
		state.floor = 0;
		state.blackenedFloor = 0;
		if (nearby && state.magic >= .25F) {
			for (int z = -1; z <= 1; z++) {
				for (int x = -1; x <= 1; x++) {
					BlockPos cell = lower.offset(x, 0, z);
					BlockPos support = cell.below();
					var surface = level.getBlockState(support);
					if ((cell.equals(lower) || level.getBlockState(cell).isAir())
						&& surface.isFaceSturdy(level, support, Direction.UP)) {
						int bit = 1 << ((z + 1) * 3 + x + 1);
						state.floor |= bit;
						if (state.appearance == GraveAppearance.BASE
							&& (surface.is(VeldarBlocks.BLACKENED_EARTH) || surface.is(VeldarBlocks.BLACKENED_STONE))) {
							state.blackenedFloor |= bit;
						}
					}
				}
			}
		}
	}

	@Override
	public void submit(State state, PoseStack poseStack, SubmitNodeCollector collector, CameraRenderState camera) {
		if (GraveAppearance.VOID_FORMS.contains(state.appearance)) {
			VoidObeliskDetails.submit(state.voidDetails, state.lightCoords, poseStack, collector, camera);
		} else if (state.appearance == GraveAppearance.BASE) {
			BaseObeliskDetails.submit(state, poseStack, collector, camera);
		} else {
			ObeliskDetails.submit(state, poseStack, collector, camera);
		}
	}

	@Override
	public int getViewDistance() {
		return 32;
	}
}
