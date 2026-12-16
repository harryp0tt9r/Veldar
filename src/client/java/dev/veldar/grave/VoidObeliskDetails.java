package dev.veldar.grave;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;

import org.joml.Vector3f;

import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.resources.Identifier;
import net.minecraft.util.LightCoordsUtil;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;

import eu.pb4.graves.registry.GraveAppearance;

final class VoidObeliskDetails {
	private static final RenderType INK = RenderTypes.entityTranslucentEmissive(texture("shroud"));
	private static final RenderType KNOT = RenderTypes.entityTranslucentEmissive(texture("knot"));
	private static final RenderType EDGE = RenderTypes.entityTranslucentEmissive(texture("wake"));
	private static final RenderType DUST = RenderTypes.entityCutout(texture("mote"));
	private static final RenderType FLAKE = RenderTypes.entityTranslucentEmissive(
		Identifier.fromNamespaceAndPath("veldar", "textures/particle/ink.png"));
	private static final Vec3 EAST = new Vec3(1, 0, 0);
	private static final Vec3 UP = new Vec3(0, 1, 0);

	// UV order and contact planes of the six seals in tools/gen_obelisk_art.py, in model pixels.
	enum Seal {
		ROOT(19, 4.5, 8, 11), CROWN(17, 4, 9, 14), WATCHER(19, 4.5, 8, 10),
		VORTEX(19, 2, 10, 10), ECLIPSE(18, .25, 7, 7), CUTS(17, 5, 9, 11);

		final Vec3 front;
		final Vec3 back;
		final Vec3 horizontal;
		final Vec3 vertical;
		final float u;
		final float v;
		final float width;
		final float height;

		Seal(double y, double depth, int width, int height) {
			front = new Vec3(.5, y / 16, .5 + (depth + .08) / 16);
			back = new Vec3(.5, y / 16, 1 - front.z);
			horizontal = EAST.scale(width / 32.0);
			vertical = UP.scale(height / 32.0);
			this.width = width / 64F;
			this.height = height / 32F;
			u = (ordinal() % 4) * .25F;
			v = (ordinal() / 4) * .5F;
		}
	}

	// Keep legacy palettes intact. Their blockstate variants resolve to these same six shapes.
	static Seal seal(GraveAppearance form) {
		return switch (form) {
			case ROOT_CAGE, OVERGROWN -> Seal.ROOT;
			case SPLIT_CROWN, BLOOD, SPLIT -> Seal.CROWN;
			case BOUNDARY, BASE, DRY -> Seal.WATCHER;
			case FRAGMENTS, DEEP -> Seal.VORTEX;
			case WINDOW, SWAMP -> Seal.ECLIPSE;
			case SLABS, STONE -> Seal.CUTS;
		};
	}

	private static Identifier texture(String name) {
		return Identifier.fromNamespaceAndPath("veldar_graves", "textures/block/void/" + name + ".png");
	}

	static void submit(ObeliskRenderer.State state, PoseStack stack, SubmitNodeCollector collector, CameraRenderState camera) {
		Seal seal = state.seal;
		double time = state.ticks;
		float strength = state.strength;
		boolean near = state.nearby;
		boolean floor = state.floor;
		if (strength > 0) {
			double breath = .5 + .5 * Math.sin(time * Math.TAU / 94);
			int edge = tint(Math.sqrt(strength) * (.82 + .18 * breath));
			if (floor) {
				collector.submitCustomGeometry(stack, INK, (pose, out) -> {
					double radius = .83 + .15 * strength - .06 * breath;
					quad(pose, out, new Vec3(.5, .004, .5), new Vec3(radius, 0, 0), new Vec3(0, 0, -radius),
						tint(strength), 0, 0, 1, 1);
				});
			}
			if (near) {
				// Taper the three hooks as the seal inhales. The soot under the base has its own plane.
				collector.submitCustomGeometry(stack, KNOT, (pose, out) -> {
					double angle = time * .021;
					double radius = .40 + .18 * strength - .06 * breath;
					double x = Math.cos(angle) * radius;
					double y = Math.sin(angle) * radius;
					Vec3 right = new Vec3(x, y, 0);
					Vec3 up = new Vec3(-y, x, 0);
					int ink = tint(strength * (.86 + .14 * breath));
					quad(pose, out, seal.front.add(0, 0, -.002), right, up, ink, 0, 0, 1, 1);
					quad(pose, out, seal.back.add(0, 0, .002), right.reverse(), up, ink, 0, 0, 1, 1);
				});
			}
			collector.submitCustomGeometry(stack, EDGE, (pose, out) -> {
				quad(pose, out, seal.front, seal.horizontal, seal.vertical, edge, seal.u, seal.v, seal.width, seal.height);
				quad(pose, out, seal.back, seal.horizontal.reverse(), seal.vertical, edge, seal.u, seal.v, seal.width, seal.height);
			});
		}
		if (!state.legacyCrown && (!near || strength == 0)) return;
		Vec3 right = new Vec3(new Vector3f(1, 0, 0).rotate(camera.orientation));
		Vec3 up = new Vec3(new Vector3f(0, 1, 0).rotate(camera.orientation));
		boolean crown = state.legacyCrown;
		boolean raised = state.raisedCrown();
		long seed = state.seed;
		if (crown) {
			collector.submitCustomGeometry(stack, DUST, (pose, out) -> {
				// Pre-appearance obelisks still retract their crown under a ceiling.
				double y = raised ? 2.12 + .02 * Math.sin(time * .07) : 1.9;
				Vec3 at = new Vec3(.5, y, .5);
				Vec3 x = EAST.scale(.09375);
				Vec3 z = new Vec3(0, 0, .09375);
				Vec3 h = UP.scale(.09375);
				quad(pose, out, at.add(z), x, h, 0xff34343a, 0, 0, 1, 1);
				quad(pose, out, at.subtract(z), x.reverse(), h, 0xff34343a, 0, 0, 1, 1);
				quad(pose, out, at.add(x), z.reverse(), h, 0xff24242b, 0, 0, 1, 1);
				quad(pose, out, at.subtract(x), z, h, 0xff24242b, 0, 0, 1, 1);
				quad(pose, out, at.add(h), x, z.reverse(), 0xff58585e, 0, 0, 1, 1);
				quad(pose, out, at.subtract(h), x, z, 0xff121218, 0, 0, 1, 1);
			});
		}
		if (!near || strength == 0) return;
		int count = switch (Minecraft.getInstance().options.particles().get()) {
			case ALL -> 2 + Math.round(5 * strength);
			case DECREASED -> 1 + Math.round(2 * strength);
			case MINIMAL -> 0;
		};
		if (count == 0) return;
		collector.submitCustomGeometry(stack, FLAKE, (pose, out) -> {
			for (int i = 0; i < count; i++) {
				int sample = Mth.murmurHash3Mixer(Long.hashCode(seed) + 101 * i);
				double travel = ((time + Math.floorMod(sample, 97)) % 71) / 71;
				double angle = Math.TAU * Math.floorMod(sample >> 8, 256) / 256 + travel * 2.9;
				double radius = (1 - travel * travel) * (.66 + .24 * strength);
				double height = (Math.floorMod(sample >> 16, 32) - 16) / 16.0;
				Vec3 target = (i & 1) == 0 ? seal.front : seal.back;
				Vec3 at = target.add(Math.cos(angle) * radius, height * (1 - travel), Math.sin(angle) * radius);
				double size = (.043 + .026 * strength) * Math.sin(travel * Math.PI);
				Vec3 across = right.scale(Math.cos(angle)).add(up.scale(Math.sin(angle)));
				Vec3 along = up.scale(Math.cos(angle)).subtract(right.scale(Math.sin(angle)));
				quad(pose, out, at, across.scale(size), along.scale(size * 1.35),
					i % 5 == 0 ? 0xff9881ae : 0xff191320, 0, 0, 1, 1);
			}
		});
	}

	private static int tint(double alpha) {
		return ((int) Math.round(alpha * 255) << 24) | 0xffffff;
	}

	private static void quad(PoseStack.Pose pose, VertexConsumer out, Vec3 centre, Vec3 right, Vec3 up,
			int color, float u, float v, float w, float h) {
		Vec3 normal = right.cross(up).normalize();
		vertex(pose, out, centre.subtract(right).subtract(up), normal, color, u, v+h);
		vertex(pose, out, centre.add(right).subtract(up), normal, color, u+w, v+h);
		vertex(pose, out, centre.add(right).add(up), normal, color, u+w, v);
		vertex(pose, out, centre.subtract(right).add(up), normal, color, u, v);
	}

	private static void vertex(PoseStack.Pose pose, VertexConsumer out, Vec3 p, Vec3 normal, int color, float u, float v) {
		out.addVertex(pose, (float) p.x, (float) p.y, (float) p.z).setColor(color).setUv(u, v)
			.setOverlay(OverlayTexture.NO_OVERLAY).setLight(LightCoordsUtil.FULL_BRIGHT)
			.setNormal(pose, (float) normal.x, (float) normal.y, (float) normal.z);
	}
}
