package dev.veldar.izbornik;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.math.Axis;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.util.LightCoordsUtil;
import dev.veldar.Veldar;

import static dev.veldar.izbornik.BookShape.*;

/** Each half of the physical item has its own hinge, sharing the baked inventory model's atlas. */
final class HeldBook {
	private HeldBook() {}

	static void submit(PoseStack stack, SubmitNodeCollector nodes, int light, float open, float age) {
		var texture = RenderTypes.entityCutout(Veldar.id("textures/item/izbornik.png"));
		var sky = RenderTypes.entityTranslucentCull(SKY);
		float rotation = age * .006f;
		float cos = (float) Math.cos(rotation);
		float sin = (float) Math.sin(rotation);
		for (Part part : Part.values()) {
			stack.pushPose();
			float angle = switch (part) {
				case BACK -> 10;
				case SPINE -> 90;
				case FRONT -> 170;
			};
			stack.rotateDegrees(Axis.YP, -angle*open);
			nodes.submitCustomGeometry(stack, texture, (pose, vertices) -> {
				for (Box b : PARTS) if (b.part() == part) box(pose, vertices, b, light);
			});
			if (skyAlpha(open, 0) > 0 && part != Part.SPINE) {
				nodes.submitCustomGeometry(stack, sky, (pose, vertices) -> {
					for (Box box : PARTS) {
						if (box.part() == part && box.material() == Material.PAPER) {
							sky(pose, vertices, box, open, cos, sin);
						}
					}
				});
			}
			stack.popPose();
		}
	}

	private static void box(PoseStack.Pose p, VertexConsumer out, Box box, int light) {
		float x = box.x(), y = 16-box.y()-box.h(), z = box.z()-4;
		int w = box.w(), h = box.h(), d = box.d();
		Material m = box.material();
		if (m == Material.OPAL) light = LightCoordsUtil.FULL_BRIGHT;
		boolean paper = m == Material.PAPER;
		Material side = paper ? Material.CUT : m;
		Material backInside = paper && box.part() == Part.BACK ? Material.LEATHER : m;
		Material frontInside = paper && box.part() == Part.FRONT ? Material.LEATHER : m;
		quad(p,out,light,backInside,x,y,z+d,w,0,0,0,h,0);
		quad(p,out,light,frontInside,x+w,y,z,-w,0,0,0,h,0);
		quad(p,out,light,side,x+w,y,z+d,0,0,-d,0,h,0);
		quad(p,out,light,paper ? Material.LEATHER : side,x,y,z,0,0,d,0,h,0);
		quad(p,out,light,side,x,y+h,z+d,w,0,0,0,0,-d);
		quad(p,out,light,side,x,y,z,w,0,0,0,0,d);
	}

	/** The two inside faces sample opposite halves of a single rotating star field. */
	private static void sky(PoseStack.Pose pose, VertexConsumer out, Box page, float open, float cos, float sin) {
		boolean right = page.part() == Part.BACK;
		int normal = right ? 1 : -1;
		float near = page.x();
		float width = page.w() - PAGE_MARGIN;
		float low = 16 - page.y() - page.h() + PAGE_MARGIN;
		float high = low + page.h() - 2 * PAGE_MARGIN;
		// Keep the sky just above the paper to avoid two surfaces competing for the same pixel.
		float z = page.z() - 4 + (right ? page.d() : 0) + normal * .02f;
		// Interpolate alpha between fixed columns. Both leaves share the same UV at the spine.
		for (int i = 0; i < 4; i++) {
			float left = (right ? i : -i - 1) * .25f;
			float end = left + .25f;
			float x0 = near + normal * left * width, x1 = near + normal * end * width;
			int a0 = skyAlpha(open, Math.abs(left)), a1 = skyAlpha(open, Math.abs(end));
			if (a0 == 0 && a1 == 0) break;
			starVertex(pose, out, x0, low, z, left, 1, normal, cos, sin, a0);
			starVertex(pose, out, x1, low, z, end, 1, normal, cos, sin, a1);
			starVertex(pose, out, x1, high, z, end, -1, normal, cos, sin, a1);
			starVertex(pose, out, x0, high, z, left, -1, normal, cos, sin, a0);
		}
	}

	private static void starVertex(PoseStack.Pose pose, VertexConsumer out, float x, float y, float z, float u, float v,
			int normal, float cos, float sin, int alpha) {
		out.addVertex(pose, x, y, z).setColor(alpha << 24 | 0xffffff)
			.setUv(.5f + SKY_RADIUS * (u * cos - v * sin), .5f + SKY_RADIUS * (u * sin + v * cos))
			.setOverlay(OverlayTexture.NO_OVERLAY).setLight(LightCoordsUtil.FULL_BRIGHT).setNormal(pose, 0, 0, normal);
	}

	// Local horizontal and vertical vectors define winding, UV size and the outward normal.
	private static void quad(PoseStack.Pose p, VertexConsumer out, int light, Material m, float x, float y, float z,
			int ax, int ay, int az, int bx, int by, int bz) {
		float u = m.u/64f, v = m.v/64f;
		float endU = u + Math.abs(ax+ay+az)/64f, endV = v + Math.abs(bx+by+bz)/64f;
		int nx = Integer.signum(ay*bz-az*by), ny = Integer.signum(az*bx-ax*bz), nz = Integer.signum(ax*by-ay*bx);
		vertex(p,out,x,y,z,u,endV,nx,ny,nz,light);
		vertex(p,out,x+ax,y+ay,z+az,endU,endV,nx,ny,nz,light);
		vertex(p,out,x+ax+bx,y+ay+by,z+az+bz,endU,v,nx,ny,nz,light);
		vertex(p,out,x+bx,y+by,z+bz,u,v,nx,ny,nz,light);
	}

	private static void vertex(PoseStack.Pose p, VertexConsumer out, float x, float y, float z,
			float u, float v, int nx, int ny, int nz, int light) {
		out.addVertex(p,x,y,z).setColor(0xffffffff).setUv(u,v).setOverlay(OverlayTexture.NO_OVERLAY)
			.setLight(light).setNormal(p,nx,ny,nz);
	}
}
