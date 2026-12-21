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
	private static final float PAGE_MARGIN = 1.25f;
	private static final float SKY_START = .35f;
	private static final float SKY_RADIUS = .29f;

	private HeldBook() {}

	static void submit(PoseStack stack, SubmitNodeCollector nodes, int light, float open, boolean showSky, float age) {
		var texture = RenderTypes.entityCutout(Veldar.id("textures/item/izbornik.png"));
		var sky = RenderTypes.entityCutout(Veldar.id("textures/item/izbornik_sky.png"));
		float reveal = showSky ? Math.clamp((open - SKY_START) / .65f, 0, 1) : 0;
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
				for (Box b : PARTS) if (b.part() == part) box(pose, vertices, b, light, showSky);
			});
			if (reveal > 0 && part != Part.SPINE) {
				nodes.submitCustomGeometry(stack, sky, (pose, vertices) -> {
					for (Box box : PARTS) {
						if (box.part() == part && box.material() == Material.PAPER) {
							sky(pose, vertices, box, reveal, cos, sin);
						}
					}
				});
			}
			stack.popPose();
		}
	}

	private static void box(PoseStack.Pose p, VertexConsumer out, Box box, int light, boolean showSky) {
		float x = box.x(), y = 16-box.y()-box.h(), z = box.z()-4;
		int w = box.w(), h = box.h(), d = box.d();
		Material m = box.material();
		if (m == Material.OPAL) light = LightCoordsUtil.FULL_BRIGHT;
		Material side = m == Material.PAPER ? Material.CUT : m;
		if (m == Material.PAPER && !showSky) m = Material.SEAL;
		quad(p,out,light,m,x,y,z+d,w,0,0,0,h,0);
		quad(p,out,light,m,x+w,y,z,-w,0,0,0,h,0);
		quad(p,out,light,side,x+w,y,z+d,0,0,-d,0,h,0);
		quad(p,out,light,side,x,y,z,0,0,d,0,h,0);
		quad(p,out,light,side,x,y+h,z+d,w,0,0,0,0,-d);
		quad(p,out,light,side,x,y,z,w,0,0,0,0,d);
	}

	/** The two inside faces sample opposite halves of a single rotating star field. */
	private static void sky(PoseStack.Pose pose, VertexConsumer out, Box page, float reveal, float cos, float sin) {
		boolean right = page.part() == Part.BACK;
		int normal = right ? 1 : -1;
		float near = page.x() + PAGE_MARGIN;
		float width = (page.w() - 2 * PAGE_MARGIN) * reveal;
		float far = near + width;
		float low = 16 - page.y() - page.h() + PAGE_MARGIN;
		float high = low + page.h() - 2 * PAGE_MARGIN;
		// Keep the sky just above the paper to avoid two surfaces competing for the same pixel.
		float z = page.z() - 4 + (right ? page.d() : 0) + normal * .02f;
		float left = right ? near : far;
		float rightEdge = right ? far : near;
		float uLeft = right ? 0 : -SKY_RADIUS * reveal;
		float uRight = right ? SKY_RADIUS * reveal : 0;
		starVertex(pose, out, left, low, z, uLeft, SKY_RADIUS, normal, cos, sin);
		starVertex(pose, out, rightEdge, low, z, uRight, SKY_RADIUS, normal, cos, sin);
		starVertex(pose, out, rightEdge, high, z, uRight, -SKY_RADIUS, normal, cos, sin);
		starVertex(pose, out, left, high, z, uLeft, -SKY_RADIUS, normal, cos, sin);
	}

	private static void starVertex(PoseStack.Pose pose, VertexConsumer out, float x, float y, float z, float u, float v,
			int normal, float cos, float sin) {
		vertex(pose, out, x, y, z, .5f + u * cos - v * sin, .5f + u * sin + v * cos, 0, 0, normal,
			LightCoordsUtil.FULL_BRIGHT);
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
