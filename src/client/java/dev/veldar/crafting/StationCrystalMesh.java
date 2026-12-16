package dev.veldar.crafting;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;

import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.core.Direction;
import net.minecraft.util.ARGB;
import net.minecraft.util.LightCoordsUtil;

import dev.veldar.Veldar;

final class StationCrystalMesh {
	static final RenderType MATERIAL = RenderTypes.entityTranslucentEmissive(Veldar.id("textures/block/station_crystal.png"));
	static final RenderType GLOW = RenderTypes.entityTranslucentEmissive(Veldar.id("textures/block/crystal_charger_glow.png"));
	private static final float UNIT = 1.0F / 16.0F;

	private StationCrystalMesh() {
	}

	static void lantern(PoseStack.Pose pose, VertexConsumer out, int rgb, boolean complete, float spark) {
		int color = 0xff000000 | rgb;
		int highlight = ARGB.srgbLerp(.48F, color, 0xffffffff);
		// Same 12 x 16 pixel pattern as the Blockbench preview, with a separate palette per stone.
		int tile = switch (rgb) {
			case StationCrystalColors.ROCK_CRYSTAL -> 0;
			case StationCrystalColors.JACINTH -> 1;
			case StationCrystalColors.SERPENTINE -> 2;
			case StationCrystalColors.MORION -> 3;
			case StationCrystalColors.AMBER -> 4;
			default -> 5;
		};
		int tint = tile == 5 ? color : 0xffffffff;
		// Scale around the middle of the available space for old single-block stations under a ceiling.
		float center = complete ? 16 : 11.75F;
		float scale = complete ? 1 : .55F;
		band(pose, out, center, 3.75F * scale, 2.75F * scale, tile, tint, 0);
		for (int i = 0; i < 4; i++) {
			float radius = (2.375F - i * .625F) * scale;
			float offset = (4.125F + i * .75F) * scale;
			band(pose, out, center + offset, .375F * scale, radius, tile, tint, i + 1);
			band(pose, out, center - offset, .375F * scale, radius, tile, tint, -i - 1);
		}
		for (Direction side : Direction.Plane.HORIZONTAL) {
			// One inset on each side of the plinth, directly in front of the dark bronze setting.
			square(pose, out, side, 7.4F, 3.75F, .75F, highlight);
			if (spark >= 0 && complete) {
				// Opposite faces feed the two tips in alternating pairs.
				float phase = (spark + (side.getAxis() == Direction.Axis.X ? .5F : 0F)) % 1;
				float y = 7.5F + phase * 2.1F;
				float size = .075F + .17F * (float) Math.sin(phase * Math.PI);
				square(pose, out, side, .18F, y, size, highlight);
				square(pose, out, side, .18F, 32 - y, size, highlight);
			}
		}
	}

	static void glow(PoseStack.Pose pose, VertexConsumer out, int rgb, boolean complete) {
		for (Direction side : Direction.Plane.HORIZONTAL) {
			// Tint the inside of the glass and let the light spill over the bronze rim.
			panel(pose, out, side, 4.65F, 4.25F, 6, complete ? 26 : 16, 0xcf000000 | rgb);
			panel(pose, out, side, 7.45F, 2.25F, 1.5F, 6, 0xbb000000 | rgb);
		}
	}

	private static void band(PoseStack.Pose pose, VertexConsumer out, float center, float halfHeight, float radius,
			int tile, int color, int step) {
		// Keep the pixels on each tip as large as on the body. Only sample two rows per step.
		int inset = Math.abs(step);
		float u = (tile % 4 * 16 + inset) / 64F;
		float right = u + (12 - 2 * inset) / 64F;
		float tileV = (tile / 4) * .5F;
		float v = tileV + (step > 0 ? 8 - 2 * inset : 2 * inset) / 32F;
		float endV = v + (step == 0 ? 16 : 2) / 32F;
		float bottom = center - halfHeight;
		float top = center + halfHeight;
		for (Direction side : Direction.Plane.HORIZONTAL) {
			vertex(pose, out, side, radius, -radius, top, u, v, color);
			vertex(pose, out, side, radius, -radius, bottom, u, endV, color);
			vertex(pose, out, side, radius, radius, bottom, right, endV, color);
			vertex(pose, out, side, radius, radius, top, right, v, color);
		}
		// Cover the exposed horizontal ledges of the stepped tips.
		for (Direction side : Direction.Plane.VERTICAL) {
			if (step * side.getStepY() < 0) continue;
			float capTop = tileV + (2 + inset) / 32F;
			float capBottom = tileV + (14 - inset) / 32F;
			float y = center + side.getStepY() * halfHeight;
			float z = radius * side.getStepY();
			point(pose, out, side, -radius, y, -z, u, capTop, color);
			point(pose, out, side, -radius, y, z, u, capBottom, color);
			point(pose, out, side, radius, y, z, right, capBottom, color);
			point(pose, out, side, radius, y, -z, right, capTop, color);
		}
	}

	private static void square(PoseStack.Pose pose, VertexConsumer out, Direction side, float depth, float y,
			float radius, int color) {
		vertex(pose, out, side, depth, -radius, y + radius, .7F, .7F, color);
		vertex(pose, out, side, depth, -radius, y - radius, .7F, .8F, color);
		vertex(pose, out, side, depth, radius, y - radius, .8F, .8F, color);
		vertex(pose, out, side, depth, radius, y + radius, .8F, .7F, color);
	}

	private static void panel(PoseStack.Pose pose, VertexConsumer out, Direction side, float depth, float width,
			float bottom, float top, int color) {
		vertex(pose, out, side, depth, -width, top, 0, 0, color);
		vertex(pose, out, side, depth, -width, bottom, 0, 1, color);
		vertex(pose, out, side, depth, width, bottom, 1, 1, color);
		vertex(pose, out, side, depth, width, top, 1, 0, color);
	}

	private static void vertex(PoseStack.Pose pose, VertexConsumer out, Direction side, float depth, float across,
			float y, float u, float v, int color) {
		float x = side.getStepX() * depth + side.getStepZ() * across;
		float z = side.getStepZ() * depth - side.getStepX() * across;
		point(pose, out, side, x, y, z, u, v, color);
	}

	private static void point(PoseStack.Pose pose, VertexConsumer out, Direction side, float x, float y, float z,
			float u, float v, int color) {
		out.addVertex(pose, (8 + x) * UNIT, y * UNIT, (8 + z) * UNIT).setColor(color).setUv(u, v)
			.setOverlay(OverlayTexture.NO_OVERLAY).setLight(LightCoordsUtil.FULL_BRIGHT)
			.setNormal(pose, side.getStepX(), side.getStepY(), side.getStepZ());
	}
}
