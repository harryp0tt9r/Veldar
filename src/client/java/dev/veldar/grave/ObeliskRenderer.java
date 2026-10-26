package dev.veldar.grave;

import java.util.List;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;

import net.minecraft.client.gui.Font;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderer;
import net.minecraft.client.renderer.blockentity.BlockEntityRendererProvider;
import net.minecraft.client.renderer.blockentity.state.BlockEntityRenderState;
import net.minecraft.client.renderer.feature.ModelFeatureRenderer;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.world.phys.Vec3;

import eu.pb4.graves.grave.GraveState;
import eu.pb4.graves.registry.GraveBlockEntity;

/**
 * What the death obelisk shows (docs/dev/MASTER_POWERS.md «Obelisk block»): the owner's name and the cause of his death carved on
 * the four faces of the shaft, in the lower half's block entity. While the obelisk is FRESH or OPEN (every obelisk of 0.2) the
 * letters glow: they are drawn at full brightness whatever the light round them, which is the emissive look. The model and the
 * texture are the block's own (assets/veldar_graves); the stacks inside are never sent to the client, only the name, the cause,
 * the state and the power band (the block entity's display fields).
 */
public final class ObeliskRenderer implements BlockEntityRenderer<GraveBlockEntity, ObeliskRenderer.State> {
	// Sky 15, block 15
	private static final int FULL_BRIGHT = 0xF000F0;
	// The shaft's faces are 12 pixels wide, 6 from the centre of the block: the letters lie just in front of them
	private static final float FACE = 0.375F + 0.004F;
	// The room for the letters across the face, in blocks
	private static final float TEXT_WIDTH = 0.66F;
	// The size of a letter pixel, in blocks: the name is as large as it fits, the cause is smaller
	private static final float NAME_SCALE = 0.014F;
	private static final float CAUSE_SCALE = 0.0085F;
	private static final float TOP = 0.93F;
	private static final float GAP = 0.03F;
	private static final int MAX_CAUSE_LINES = 5;
	private static final int NAME_COLOR = 0xFFC4F1FF;
	private static final int CAUSE_COLOR = 0xFFA3BBD1;
	private static final int DIM_COLOR = 0xFF55585F;

	/** The lines, already cut to the face, and the look the state gives them. */
	public static final class State extends BlockEntityRenderState {
		List<FormattedCharSequence> name = List.of();
		float nameScale = NAME_SCALE;
		List<FormattedCharSequence> cause = List.of();
		boolean glow;
	}

	private final Font font;

	public ObeliskRenderer(BlockEntityRendererProvider.Context context) {
		this.font = context.font();
	}

	@Override
	public State createRenderState() {
		return new State();
	}

	@Override
	public void extractRenderState(GraveBlockEntity entity, State state, float partialTicks, Vec3 cameraPos, ModelFeatureRenderer.CrumblingOverlay crumbling) {
		BlockEntityRenderState.extractBase(entity, state, crumbling);
		state.glow = entity.getGraveState() == GraveState.FRESH || entity.getGraveState() == GraveState.OPEN;
		FormattedCharSequence name = Component.literal(entity.getOwnerName()).getVisualOrderText();
		int width = this.font.width(name);
		state.nameScale = width <= 0 ? NAME_SCALE : Math.min(NAME_SCALE, TEXT_WIDTH / width);
		state.name = List.of(name);
		List<FormattedCharSequence> lines = this.font.split(entity.getDeathCause(), (int) (TEXT_WIDTH / CAUSE_SCALE));
		state.cause = lines.size() > MAX_CAUSE_LINES ? lines.subList(0, MAX_CAUSE_LINES) : lines;
	}

	@Override
	public void submit(State state, PoseStack poseStack, SubmitNodeCollector collector, CameraRenderState camera) {
		int light = state.glow ? FULL_BRIGHT : state.lightCoords;
		for (int side = 0; side < 4; side++) {
			poseStack.pushPose();
			poseStack.translate(0.5F, 0.0F, 0.5F);
			poseStack.rotateDegrees(Axis.YP, 90.0F * side);
			poseStack.translate(0.0F, 0.0F, FACE);
			carve(state, poseStack, collector, light);
			poseStack.popPose();
		}
	}

	// The name, then the cause under it, from the top of the lower half down; centred on the face
	private void carve(State state, PoseStack poseStack, SubmitNodeCollector collector, int light) {
		float y = TOP;
		int nameColor = state.glow ? NAME_COLOR : DIM_COLOR;
		int causeColor = state.glow ? CAUSE_COLOR : DIM_COLOR;
		for (FormattedCharSequence line : state.name) {
			line(poseStack, collector, line, y, state.nameScale, nameColor, light);
			y -= this.font.lineHeight * state.nameScale + GAP;
		}
		for (FormattedCharSequence line : state.cause) {
			line(poseStack, collector, line, y, CAUSE_SCALE, causeColor, light);
			y -= this.font.lineHeight * CAUSE_SCALE + 0.004F;
		}
	}

	private void line(PoseStack poseStack, SubmitNodeCollector collector, FormattedCharSequence line, float y, float scale, int color, int light) {
		poseStack.pushPose();
		poseStack.translate(0.0F, y, 0.0F);
		// Text space is x to the right and y down, one unit a pixel
		poseStack.scale(scale, -scale, scale);
		collector.submitText(poseStack, -this.font.width(line) / 2.0F, 0.0F, line, false, Font.DisplayMode.POLYGON_OFFSET, light, color, 0, 0);
		poseStack.popPose();
	}

	@Override
	public int getViewDistance() {
		return 32;
	}
}
