package dev.veldar.crucible;

import com.mojang.blaze3d.vertex.PoseStack;

import org.joml.Matrix4fc;
import org.joml.Vector3f;
import org.joml.Vector3fc;

import net.minecraft.client.model.geom.builders.UVPair;
import net.minecraft.client.renderer.item.ItemStackRenderState;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.resources.model.geometry.BakedQuad;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import dev.veldar.client.mixin.ItemRenderLayerAccessor;
import dev.veldar.client.mixin.ItemStackRenderStateAccessor;

/** Tests the resolved model and its texture on the attack ray, independently of the server's envelope. */
final class CrucibleItemHit {
	private static final double TRIANGLE_EPSILON = 1e-8;

	private CrucibleItemHit() {
	}

	static boolean intersects(ItemStackRenderState state, Vec3 start, Vec3 end) {
		var layers = (ItemStackRenderStateAccessor) state;
		var ray = new Ray(start, end.subtract(start));
		var pose = new PoseStack.Pose();
		boolean special = false;
		for (int i = 0; i < layers.veldar$activeLayerCount(); i++) {
			var layer = (ItemRenderLayerAccessor) layers.veldar$layers()[i];
			if (layer.veldar$specialRenderer() != null) {
				special = true;
				continue;
			}
			pose.setIdentity();
			layer.veldar$applyTransform(pose);
			for (BakedQuad quad : layer.veldar$quads().all()) {
				if (ray.hits(quad, pose.pose())) return true;
			}
		}

		// Special model renderers do not provide baked quads. Use their declared model extents.
		if (!special) return false;
		AABB extents = state.getModelBoundingBox();
		return extents.contains(start) || extents.clip(start, end).isPresent();
	}

	private record Ray(Vec3 start, Vec3 delta) {
		boolean hits(BakedQuad quad, Matrix4fc transform) {
			Vec3 a = transform(quad.position0(), transform);
			Vec3 b = transform(quad.position1(), transform);
			Vec3 c = transform(quad.position2(), transform);
			return hitsTriangle(quad, a, b, c, 1, 2)
				|| hitsTriangle(quad, a, c, transform(quad.position3(), transform), 2, 3);
		}

		private boolean hitsTriangle(BakedQuad quad, Vec3 a, Vec3 b, Vec3 c, int indexB, int indexC) {
			// A ray-triangle intersection yields barycentric weights for the baked texture coordinates.
			Vec3 edgeB = b.subtract(a);
			Vec3 edgeC = c.subtract(a);
			Vec3 rayCrossEdge = delta.cross(edgeC);
			double denominator = edgeB.dot(rayCrossEdge);
			if (Math.abs(denominator) < TRIANGLE_EPSILON) return false;
			Vec3 offset = start.subtract(a);
			double u = offset.dot(rayCrossEdge) / denominator;
			if (u < -TRIANGLE_EPSILON || u > 1 + TRIANGLE_EPSILON) return false;
			Vec3 offsetCrossEdge = offset.cross(edgeB);
			double v = delta.dot(offsetCrossEdge) / denominator;
			if (v < -TRIANGLE_EPSILON || u + v > 1 + TRIANGLE_EPSILON) return false;
			double fraction = edgeC.dot(offsetCrossEdge) / denominator;
			return fraction >= 0 && fraction < 1 && visibleTexel(quad, indexB, indexC, u, v);
		}
	}

	private static Vec3 transform(Vector3fc pos, Matrix4fc transform) {
		var vertex = new Vector3f(pos).mulPosition(transform);
		return new Vec3(vertex.x, vertex.y, vertex.z);
	}

	private static boolean visibleTexel(BakedQuad quad, int indexB, int indexC, double u, double v) {
		TextureAtlasSprite sprite = quad.materialInfo().sprite();
		if (!sprite.transparency().hasTransparent()) return true;
		long uvA = quad.packedUV0();
		long uvB = quad.packedUV(indexB);
		long uvC = quad.packedUV(indexC);
		double w = 1 - u - v;
		double atlasU = w * UVPair.unpackU(uvA) + u * UVPair.unpackU(uvB) + v * UVPair.unpackU(uvC);
		double atlasV = w * UVPair.unpackV(uvA) + u * UVPair.unpackV(uvB) + v * UVPair.unpackV(uvC);
		var contents = sprite.contents();
		int x = texel(atlasU, sprite.getU0(), sprite.getU1(), contents.width());
		int y = texel(atlasV, sprite.getV0(), sprite.getV1(), contents.height());
		// Like vanilla generated edge quads, use the union of animation frames.
		for (int frame : contents.getUniqueFrames()) {
			if (!contents.isTransparent(frame, x, y)) return true;
		}
		return false;
	}

	private static int texel(double coordinate, float minimum, float maximum, int size) {
		return Math.clamp(Mth.floor((coordinate - minimum) / (maximum - minimum) * size), 0, size - 1);
	}
}
