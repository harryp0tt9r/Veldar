package dev.veldar.crucible;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;

import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.core.Direction;
import net.minecraft.resources.Identifier;
import net.minecraft.util.LightCoordsUtil;

final class CrucibleRunes {
	static final CrucibleRunes CENTER = new CrucibleRunes("crucible", 2);
	static final CrucibleRunes PEDESTAL = new CrucibleRunes("pedestal", 4);

	private static final float BOTTOM = 3 / 16F;
	private static final float TOP = 12 / 16F;
	private static final float UV_RIGHT = 16 / 32F;
	private static final float UV_BOTTOM = 12 / 32F;
	private static final float OFFSET = 1 / 1024F;

	private final RenderType renderType;
	private final float inset;

	private CrucibleRunes(String block, int inset) {
		this.renderType = RenderTypes.entityTranslucentEmissive(
			Identifier.fromNamespaceAndPath("veldar", "textures/block/" + block + "_emissive.png"));
		this.inset = inset / 16F;
	}

	void submit(PoseStack stack, SubmitNodeCollector collector, float brightness) {
		int alpha = Math.round(brightness * 255);
		if (alpha == 0) return;
		int color = (alpha << 24) | 0xFFFFFF;
		collector.submitCustomGeometry(stack, renderType, (pose, out) -> {
			float lo = inset;
			float hi = 1 - inset;
			float near = lo - OFFSET;
			float far = hi + OFFSET;
			face(pose, out, Direction.NORTH, hi, near, lo, near, color);
			face(pose, out, Direction.EAST, far, hi, far, lo, color);
			face(pose, out, Direction.SOUTH, lo, far, hi, far, color);
			face(pose, out, Direction.WEST, near, lo, near, hi, color);
		});
	}

	private static void face(PoseStack.Pose pose, VertexConsumer out, Direction normal,
			float leftX, float leftZ, float rightX, float rightZ, int color) {
		vertex(pose, out, normal, leftX, TOP, leftZ, 0, 0, color);
		vertex(pose, out, normal, leftX, BOTTOM, leftZ, 0, UV_BOTTOM, color);
		vertex(pose, out, normal, rightX, BOTTOM, rightZ, UV_RIGHT, UV_BOTTOM, color);
		vertex(pose, out, normal, rightX, TOP, rightZ, UV_RIGHT, 0, color);
	}

	private static void vertex(PoseStack.Pose pose, VertexConsumer out, Direction normal,
			float x, float y, float z, float u, float v, int color) {
		out.addVertex(pose, x, y, z).setColor(color).setUv(u, v)
			.setOverlay(OverlayTexture.NO_OVERLAY).setLight(LightCoordsUtil.FULL_BRIGHT)
			.setNormal(pose, normal.getStepX(), 0, normal.getStepZ());
	}
}
