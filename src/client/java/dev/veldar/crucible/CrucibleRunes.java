package dev.veldar.crucible;

import java.util.WeakHashMap;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;

import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.core.Direction;
import net.minecraft.resources.Identifier;
import net.minecraft.util.LightCoordsUtil;
import net.minecraft.world.level.block.entity.BlockEntity;

final class CrucibleRunes {
	static final CrucibleRunes CENTER = new CrucibleRunes("crucible", 2,
		CrucibleShapes.CRUCIBLE_WELL_INSET, CrucibleShapes.CRUCIBLE_WELL_Y, 0.5F);
	static final CrucibleRunes PEDESTAL = new CrucibleRunes("pedestal", 4, 2, 16, 0);

	private static final float PANEL_U = 16 / 32F;
	private static final float PANEL_V = 12 / 32F;
	private static final float PANEL_BOTTOM = 3 / 16F;
	private static final float PANEL_TOP = 12 / 16F;
	private static final float WELL_TEXTURE_SIZE = 16 / 32F;
	private static final float OFFSET = 1 / 1024F;
	private static final double FADE_TICKS = 6;

	private record Afterglow(double lastFrame, float brightness) {}

	private final WeakHashMap<BlockEntity, Afterglow> lastLit = new WeakHashMap<>();
	private final RenderType renderType;
	private final float inset;
	private final float wellInset;
	private final float wellY;
	private final float wellV;

	private CrucibleRunes(String block, float inset, float wellInset, float wellY, float wellV) {
		this.renderType = RenderTypes.entityTranslucentEmissive(
			Identifier.fromNamespaceAndPath("veldar", "textures/block/" + block + "_emissive.png"));
		this.inset = inset / 16F;
		this.wellInset = wellInset / 16F;
		this.wellY = wellY / 16F + OFFSET;
		this.wellV = wellV;
	}

	float interpolate(BlockEntity entity, boolean active, double frame, float brightness) {
		if (active) {
			lastLit.put(entity, new Afterglow(frame, brightness));
			return brightness;
		}
		Afterglow previous = lastLit.get(entity);
		if (previous == null) return 0;
		double elapsed = frame - previous.lastFrame();
		if (elapsed < 0 || elapsed >= FADE_TICKS) {
			lastLit.remove(entity);
			return 0;
		}
		return previous.brightness() * (float) (1 - CrucibleItemPose.ease(elapsed / FADE_TICKS));
	}

	void submit(PoseStack stack, SubmitNodeCollector collector, float brightness, float wellBrightness) {
		int panelAlpha = Math.round(brightness * 255);
		int wellAlpha = Math.round(wellBrightness * 255);
		if (panelAlpha == 0 && wellAlpha == 0) return;
		collector.submitCustomGeometry(stack, renderType, (pose, out) -> {
			if (panelAlpha > 0) {
				float lo = inset;
				float hi = 1 - inset;
				float near = lo - OFFSET;
				float far = hi + OFFSET;
				int color = (panelAlpha << 24) | 0xFFFFFF;
				face(pose, out, Direction.NORTH, hi, near, lo, near, color);
				face(pose, out, Direction.EAST, far, hi, far, lo, color);
				face(pose, out, Direction.SOUTH, lo, far, hi, far, color);
				face(pose, out, Direction.WEST, near, lo, near, hi, color);
			}
			if (wellAlpha > 0) {
				float hi = 1 - wellInset;
				float wellBottomV = wellV + WELL_TEXTURE_SIZE;
				int color = (wellAlpha << 24) | 0xFFFFFF;
				vertex(pose, out, Direction.UP, wellInset, wellY, wellInset, PANEL_U, wellV, color);
				vertex(pose, out, Direction.UP, wellInset, wellY, hi, PANEL_U, wellBottomV, color);
				vertex(pose, out, Direction.UP, hi, wellY, hi, 1, wellBottomV, color);
				vertex(pose, out, Direction.UP, hi, wellY, wellInset, 1, wellV, color);
			}
		});
	}

	private void face(PoseStack.Pose pose, VertexConsumer out, Direction normal,
			float leftX, float leftZ, float rightX, float rightZ, int color) {
		vertex(pose, out, normal, leftX, PANEL_TOP, leftZ, 0, 0, color);
		vertex(pose, out, normal, leftX, PANEL_BOTTOM, leftZ, 0, PANEL_V, color);
		vertex(pose, out, normal, rightX, PANEL_BOTTOM, rightZ, PANEL_U, PANEL_V, color);
		vertex(pose, out, normal, rightX, PANEL_TOP, rightZ, PANEL_U, 0, color);
	}

	private static void vertex(PoseStack.Pose pose, VertexConsumer out, Direction normal,
			float x, float y, float z, float u, float v, int color) {
		out.addVertex(pose, x, y, z).setColor(color).setUv(u, v)
			.setOverlay(OverlayTexture.NO_OVERLAY).setLight(LightCoordsUtil.FULL_BRIGHT)
			.setNormal(pose, normal.getStepX(), normal.getStepY(), normal.getStepZ());
	}
}
