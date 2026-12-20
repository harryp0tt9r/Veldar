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

	static void submit(PoseStack stack, SubmitNodeCollector nodes, int light, float open) {
		var texture = RenderTypes.entityCutout(Veldar.id("textures/item/izbornik.png"));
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
			stack.popPose();
		}
	}

	private static void box(PoseStack.Pose p, VertexConsumer out, Box box, int light) {
		float x = box.x(), y = 16-box.y()-box.h(), z = box.z()-4;
		int w = box.w(), h = box.h(), d = box.d();
		Material m = box.material();
		if (m == Material.OPAL) light = LightCoordsUtil.FULL_BRIGHT;
		Material side = m == Material.PAPER ? Material.CUT : m;
		if (m == Material.PAPER) m = Material.SEAL;
		quad(p,out,light,m,x,y,z+d,w,0,0,0,h,0);
		quad(p,out,light,m,x+w,y,z,-w,0,0,0,h,0);
		quad(p,out,light,side,x+w,y,z+d,0,0,-d,0,h,0);
		quad(p,out,light,side,x,y,z,0,0,d,0,h,0);
		quad(p,out,light,side,x,y+h,z+d,w,0,0,0,0,-d);
		quad(p,out,light,side,x,y,z,w,0,0,0,0,d);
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
