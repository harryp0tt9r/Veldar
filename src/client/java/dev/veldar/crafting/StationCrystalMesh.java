package dev.veldar.crafting;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;

import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.core.Direction;

import dev.veldar.Veldar;

final class StationCrystalMesh {
	static final RenderType MATERIAL = RenderTypes.entityCutout(Veldar.id("textures/block/station_crystal.png"));
	private static final float UNIT = 1.0F / 16.0F;

	private StationCrystalMesh() {
	}

	static void prism(PoseStack.Pose pose, VertexConsumer out, float x, float z, float radius,
			float bottom, float shoulder, float top, float tipRadius, int rgb, int light) {
		int color = 0xff000000 | rgb;
		for (Direction side : Direction.Plane.HORIZONTAL) {
			float seam = shoulder == top ? 0 : 0.21F;
			face(pose, out, side, x, z, bottom, shoulder, radius, radius, seam, 1, color, light);
			if (seam != 0) {
				face(pose, out, side, x, z, shoulder, top, radius, tipRadius, 0, seam, color, light);
			}
		}

		vertex(pose, out, x - tipRadius, top, z - tipRadius, 0.25F, 0.12F, color, light, Direction.UP);
		vertex(pose, out, x - tipRadius, top, z + tipRadius, 0.25F, 0.25F, color, light, Direction.UP);
		vertex(pose, out, x + tipRadius, top, z + tipRadius, 0.75F, 0.25F, color, light, Direction.UP);
		vertex(pose, out, x + tipRadius, top, z - tipRadius, 0.75F, 0.12F, color, light, Direction.UP);
	}

	private static void face(PoseStack.Pose pose, VertexConsumer out, Direction side, float x, float z,
			float bottom, float top, float bottomRadius, float topRadius, float topV, float bottomV, int color, int light) {
		int normalX = side.getStepX();
		int normalZ = side.getStepZ();
		int leftX = normalX - normalZ;
		int leftZ = normalZ + normalX;
		int rightX = normalX + normalZ;
		int rightZ = normalZ - normalX;
		vertex(pose, out, x + leftX * topRadius, top, z + leftZ * topRadius, 0, topV, color, light, side);
		vertex(pose, out, x + leftX * bottomRadius, bottom, z + leftZ * bottomRadius, 0, bottomV, color, light, side);
		vertex(pose, out, x + rightX * bottomRadius, bottom, z + rightZ * bottomRadius, 1, bottomV, color, light, side);
		vertex(pose, out, x + rightX * topRadius, top, z + rightZ * topRadius, 1, topV, color, light, side);
	}

	private static void vertex(PoseStack.Pose pose, VertexConsumer out, float x, float y, float z, float u, float v,
			int color, int light, Direction normal) {
		out.addVertex(pose, x * UNIT, y * UNIT, z * UNIT).setColor(color).setUv(u, v)
			.setOverlay(OverlayTexture.NO_OVERLAY).setLight(light)
			.setNormal(pose, normal.getStepX(), normal.getStepY(), normal.getStepZ());
	}
}
