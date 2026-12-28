package dev.veldar.izbornik;

import java.util.ArrayList;
import java.util.List;

import org.joml.Quaternionf;
import org.joml.Vector3f;
import org.joml.Vector3fc;

import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.renderpearl.api.pipeline.ColorTargetState;
import com.mojang.renderpearl.api.pipeline.DepthStencilState;
import com.mojang.renderpearl.api.pipeline.PrimitiveTopology;
import com.mojang.renderpearl.api.pipeline.RenderPipeline;
import dev.veldar.Veldar;
import dev.veldar.client.mixin.BookGraphicsAccessor;
import net.fabricmc.fabric.api.client.rendering.v1.PictureInPictureRendererRegistry;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.navigation.ScreenRectangle;
import net.minecraft.client.gui.render.pip.PictureInPictureRenderer;
import net.minecraft.client.renderer.BindGroupLayouts;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.rendertype.RenderSetup;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.client.renderer.state.gui.pip.PictureInPictureRenderState;
import net.minecraft.util.ARGB;

/** The seated ceramic figure, rendered with the GUI's orthographic camera and depth buffer. */
final class FriendPortrait extends PictureInPictureRenderer<FriendPortrait.Frame> {
	private static final RenderType CERAMIC = RenderType.create("veldar_izbornik_friend",
		RenderSetup.builder(RenderPipeline.builder()
			.withLocation(Veldar.id("pipeline/izbornik_friend"))
			.withVertexShader("core/position_tex_color")
			.withFragmentShader(Veldar.id("core/izbornik_glaze"))
			.withBindGroupLayout(BindGroupLayouts.GLOBALS)
			.withBindGroupLayout(BindGroupLayouts.PROJECTION)
			.withBindGroupLayout(BindGroupLayouts.DYNAMIC_TRANSFORMS)
			.withVertexBinding(0, DefaultVertexFormat.POSITION_TEX_COLOR)
			.withPrimitiveTopology(PrimitiveTopology.QUADS)
			.withColorTargetState(ColorTargetState.DEFAULT)
			.withDepthStencilState(DepthStencilState.DEFAULT)
			.withCull(false)
			.build()).createRenderSetup());
	private static final int HONEY = 0xffce8d45;
	private static final int LIGHT_EDGE = 0xfff7cb8b;
	private static final int SHADOW = 0xff854627;
	private static final int RECESS = 0xff3f2420;
	private static final int EYE = 0xff172b30;
	private static final int MAGIC = 0xff529ea7;
	private static final int SLATE = 0xff475667;
	private static final int RIM = 0xff8eb6cb;
	private static final Vector3fc LIGHT = new Vector3f(-.64f, -.90f, .68f).normalize();

	// Cuts through the clay in thousandths of a model unit. Each triple is a vertex (x right, y up, z forward).
	// The perimeter follows the form from crown to chin, shoulder to fingertips or knee to sole.
	// The eye planes meet at the front ridge, z = 552 - 0.2 |x|. The arcs sit just above the clay.
	private static final List<Face> HEAD = carve(
		new int[]{18, 1058, 186,  177, 1049, 138,  238, 1038, 44,  216, 1041, -81,
			117, 1053, -152,  -38, 1061, -198,  -189, 1050, -147,  -252, 1041, -75,
			-256, 1042, 23,  -194, 1052, 139},
		new int[]{21, 944, 419,  372, 921, 347,  515, 888, 191,  542, 869, -107,
			351, 895, -327,  -6, 952, -420,  -361, 901, -341,  -561, 876, -155,
			-544, 886, 188,  -370, 927, 364},
		new int[]{0, 661, 552,  481, 662, 456,  690, 626, 247,  700, 589, -149,
			438, 630, -420,  38, 654, -516,  -443, 607, -426,  -722, 607, -161,
			-695, 661, 239,  -486, 654, 455},
		new int[]{0, 312, 552,  490, 303, 454,  709, 374, 208,  692, 342, -127,
			489, 308, -383,  2, 297, -492,  -452, 333, -414,  -703, 378, -196,
			-729, 363, 165,  -505, 338, 451},
		new int[]{-36, 84, 388,  373, 115, 334,  557, 132, 149,  520, 123, -170,
			316, 72, -330,  -23, 86, -382,  -381, 98, -331,  -552, 102, -129,
			-568, 126, 100,  -377, 96, 310},
		new int[]{8, 0, 179,  179, 0, 127,  240, 0, 51,  231, 0, -64,
			144, 0, -150,  -29, 0, -168,  -178, 0, -126,  -242, 0, -57,
			-258, 0, 63,  -184, 0, 139});
	// The three lower cuts widen the belly by 17% below the shoulders. The flat seat meets the slab at y = 425.
	private static final List<Face> BODY = carve(
		new int[]{-16, 1360, 112,  180, 1360, 65,  231, 1360, -21,
			189, 1360, -163,  105, 1360, -216,  -50, 1360, -226,
			-180, 1360, -172,  -243, 1360, -78,  -219, 1360, 30},
		new int[]{10, 1117, 426,  351, 1129, 276,  520, 1112, 45,
			442, 1118, -214,  250, 1169, -351,  -73, 1194, -418,
			-335, 1146, -353,  -494, 1120, -121,  -414, 1123, 221},
		new int[]{21, 775, 650,  580, 856, 466,  882, 786, 79,
			807, 810, -281,  408, 827, -494,  -70, 840, -562,
			-583, 809, -469,  -890, 792, -113,  -672, 845, 377},
		new int[]{34, 592, 553,  562, 601, 422,  831, 625, 52,
			751, 614, -310,  439, 586, -512,  -73, 567, -569,
			-604, 598, -479,  -851, 606, -106,  -583, 592, 348},
		new int[]{7, 425, 211,  351, 425, 162,  564, 425, -36,
			522, 425, -235,  285, 425, -370,  -42, 425, -425,
			-405, 425, -330,  -579, 425, -112,  -408, 425, 121});
	// On each arm the last four cuts shape the palm. The near mitten rests on the belly.
	private static final List<Face> RESTING_ARM = carve(
		new int[]{-489, 1133, 91,  -447, 1080, 69,  -435, 1058, -15,  -479, 1088, -111,
			-571, 1140, -103,  -594, 1173, -1,  -548, 1163, 83},
		new int[]{-632, 1097, 227,  -519, 1008, 178,  -502, 970, 51,  -612, 945, -127,
			-769, 1017, -94,  -792, 1113, 46,  -730, 1133, 161},
		new int[]{-714, 1013, 323,  -604, 900, 260,  -648, 727, 191,  -772, 678, 96,
			-895, 732, 97,  -941, 857, 187,  -867, 980, 280},
		new int[]{-642, 992, 427,  -551, 915, 327,  -554, 780, 336,  -644, 672, 434,
			-769, 713, 511,  -841, 829, 561,  -786, 953, 508},
		new int[]{-465, 1059, 608,  -406, 952, 456,  -425, 797, 430,  -501, 711, 608,
			-562, 749, 724,  -617, 885, 795,  -571, 1040, 728},
		new int[]{-260, 1193, 631,  -273, 1042, 465,  -263, 794, 508,  -299, 735, 691,
			-326, 741, 842,  -330, 911, 923,  -318, 1136, 795},
		new int[]{-150, 1095, 685,  -133, 1018, 499,  -118, 842, 540,  -133, 775, 713,
			-151, 802, 842,  -171, 948, 901,  -187, 1056, 823},
		new int[]{0, 1077, 717,  2, 1001, 532,  2, 873, 572,  2, 854, 746,
			2, 883, 816,  2, 1014, 838,  2, 1065, 792});
	// The far palm turns up and cups towards the tips. Its thumb is part of the near edge.
	private static final List<Face> OPEN_ARM = carve(
		new int[]{547, 1166, -19,  562, 1142, -95,  546, 1078, -115,  511, 1038, -58,
			510, 1037, 19,  523, 1074, 69,  506, 1124, 80},
		new int[]{737, 1153, 67,  770, 1056, -81,  722, 943, -144,  658, 889, -56,
			582, 937, 94,  603, 1056, 189,  645, 1155, 190},
		new int[]{877, 962, 138,  947, 827, 54,  890, 670, 11,  804, 643, 127,
			709, 750, 185,  706, 897, 285,  773, 985, 279},
		new int[]{1025, 917, 198,  1052, 793, 151,  1041, 684, 185,  961, 660, 322,
			900, 779, 433,  896, 899, 432,  941, 954, 342},
		new int[]{1165, 1003, 244,  1221, 799, 183,  1202, 663, 237,  1093, 649, 460,
			1009, 812, 713,  1005, 1044, 700,  1090, 1014, 471},
		new int[]{1336, 1041, 302,  1403, 925, 226,  1379, 714, 334,  1285, 654, 570,
			1213, 802, 777,  1121, 1150, 823,  1273, 1005, 576},
		new int[]{1507, 1080, 442,  1554, 989, 356,  1537, 792, 434,  1454, 773, 609,
			1377, 821, 807,  1362, 1012, 817,  1441, 1027, 638},
		new int[]{1619, 1114, 548,  1637, 1057, 485,  1633, 926, 521,  1591, 890, 675,
			1550, 947, 790,  1548, 1068, 821,  1580, 1108, 693});
	// The knee reaches back into the hips. Below the seat, both heels swing in front of the slab (z = 310).
	private static final List<Face> LEG = carve(
		new int[]{-111, 239, -49,  96, 239, -56,  130, 239, -120,  99, 239, -240,
			-53, 239, -278,  -128, 239, -174,  -141, 239, -100},
		new int[]{-149, 85, 139,  142, 72, 127,  209, 80, 42,  180, 62, -169,
			-68, 60, -217,  -194, 64, -124,  -207, 79, 49},
		new int[]{-136, -256, 121,  107, -291, 125,  196, -274, 13,  181, -294, -147,
			-50, -286, -192,  -181, -280, -125,  -186, -268, 28},
		new int[]{-144, -428, 268,  99, -410, 270,  206, -413, 119,  183, -437, -146,
			-19, -446, -204,  -191, -446, -135,  -212, -402, 95},
		new int[]{-128, -522, 320,  137, -519, 296,  218, -527, 155,  189, -535, -141,
			-43, -539, -198,  -186, -530, -124,  -218, -515, 120},
		new int[]{-105, -577, 255,  114, -577, 229,  169, -577, 131,  156, -577, -88,
			-69, -577, -129,  -146, -577, -82,  -158, -577, 88});
	// Short traces tucked into the gaps under the chin and between the shoulders and torso.
	private static final List<Face> TRACES = List.of(
		new Face(new Vector3f(-.149f, 1.359f, .016f), new Vector3f(-.115f, 1.393f, .034f),
			new Vector3f(.036f, 1.404f, .040f), new Vector3f(.003f, 1.358f, .035f)),
		new Face(new Vector3f(.062f, 1.363f, .029f), new Vector3f(.086f, 1.393f, .031f),
			new Vector3f(.135f, 1.387f, .019f), new Vector3f(.122f, 1.372f, .020f)),
		new Face(new Vector3f(-.457f, 1.145f, .072f), new Vector3f(-.480f, 1.138f, .076f),
			new Vector3f(-.512f, 1.033f, .081f), new Vector3f(-.493f, 1.047f, .074f)),
		new Face(new Vector3f(.488f, 1.141f, .072f), new Vector3f(.516f, 1.135f, .078f),
			new Vector3f(.559f, 1.035f, .076f), new Vector3f(.537f, 1.045f, .069f)));

	private static final List<Face> EYE_ARCH = eyeArch();
	private static final List<Face> STONE = shell(new float[][] {
		{-.77f, 1}, {.61f, 1}, {.94f, .56f}, {1, -.37f}, {.55f, -1}, {-.7f, -.86f},
		{-1, -.1f}, {-.93f, .68f}}, new float[][] {{1, .95f}, {.70f, 1}, {-.50f, .93f}, {-1, .72f}});

	private record Camera(float span, float centerX, float centerY, float pitch, float yaw) {}
	private static final Camera LUSHA = new Camera(3.08f, -.055f, 1.095f, .15f, -.365f);

	static void register() {
		PictureInPictureRendererRegistry.register(context -> new FriendPortrait());
	}

	static void draw(GuiGraphicsExtractor g, ScreenRectangle bounds, float time, float glance,
			float openingAge, float invitationAge) {
		var motion = new Motion(time, glance, openingAge, invitationAge);
		((BookGraphicsAccessor) g).veldar$bookGraphics().addPicturesInPictureState(new Frame(bounds, LUSHA, motion));
	}

	record Frame(ScreenRectangle bounds, Camera camera, Motion motion) implements PictureInPictureRenderState {
		@Override public int x0() { return bounds.left(); }
		@Override public int x1() { return bounds.right(); }
		@Override public int y0() { return bounds.top(); }
		@Override public int y1() { return bounds.bottom(); }
		@Override public float scale() { return Math.min(bounds.width(), bounds.height()) / camera.span; }
		@Override public ScreenRectangle scissorArea() { return bounds; }
	}

	// All clips use the book clock in ticks. Reopening can immediately lead to an invitation.
	private record Motion(float time, float glance, float openingAge, float invitationAge) {
		float greeting() {
			return ease(openingAge / 10) * ease((29 - openingAge) / 12)
				* (1 - ease(invitationAge / 8));
		}

		float invitation() {
			return ease(invitationAge / 10) * ease((28 - invitationAge) / 12);
		}

		int glow() {
			return ARGB.scaleRGB(MAGIC, .79f + .044f * (float) Math.sin(time * .071f));
		}

		private static float ease(float age) {
			float t = Math.clamp(age, 0, 1);
			return t * t * (3 - 2 * t);
		}
	}

	@Override public Class<Frame> getRenderStateClass() { return Frame.class; }
	@Override protected String getTextureLabel() { return "Izbornik Friend"; }
	@Override protected float getTranslateY(int height, int guiScale) { return height * .5f; }

	@Override
	protected void renderToTexture(Frame state, PoseStack pose, SubmitNodeCollector nodes) {
		var camera = state.camera;
		var motion = state.motion;
		pose.pushPose();
		pose.scale(1, -1, -1);
		pose.translate(-camera.centerX, -camera.centerY, 0);
		pose.rotate(new Quaternionf().rotateX(camera.pitch).rotateY(camera.yaw));
		part(pose, nodes, STONE, -.096f, .17f, -.265f, 1.32f, .255f, .575f, SLATE);
		pose.translate(-.31f, 0, 0);
		leg(pose, nodes, motion, -1);
		leg(pose, nodes, motion, 1);
		// Turn on the flat seat without lifting the haunches.
		pose.rotate(new Quaternionf().rotateY(.012f * (float) Math.sin(motion.time * .039f)));
		part(pose, nodes, TRACES, 0, 0, 0, 1, 1, 1, motion.glow());
		part(pose, nodes, BODY, 0, 0, 0, 1, 1, 1, HONEY);
		part(pose, nodes, RESTING_ARM, 0, 0, 0, 1, 1, 1, HONEY);
		openArm(pose, nodes, motion);
		head(pose, nodes, motion);
		pose.popPose();
	}

	private static void leg(PoseStack pose, SubmitNodeCollector nodes, Motion motion, int side) {
		pose.pushPose();
		float swing = .068f * (float) Math.sin(motion.time * .052f + side * 1.15f);
		pose.translate(side * .266f, side < 0 ? .487f : .463f, side < 0 ? .609f : .646f);
		pose.rotate(new Quaternionf().rotateZ(side < 0 ? -.084f : .042f).rotateY(side < 0 ? -.11f : .145f).rotateX(swing));
		part(pose, nodes, LEG, 0, 0, 0, 1, 1, 1, HONEY);
		pose.popPose();
	}

	private static void openArm(PoseStack pose, SubmitNodeCollector nodes, Motion motion) {
		float wave = motion.greeting();
		float invite = motion.invitation();
		float salute = (float) Math.sin((motion.openingAge - 10) * .39f);
		float lift = wave * (.82f + .084f * salute) - invite * .105f;
		float sweep = .024f * (float) Math.sin(motion.time * .047f);
		pose.pushPose();
		pose.translate(.495f, 1.070f, 0);
		pose.rotate(new Quaternionf().rotateZ(lift + sweep)
			.rotateY(-.19f * wave + .12f * invite).rotateX(-.16f * wave + .09f * invite));
		part(pose, nodes, OPEN_ARM, -.495f, -1.070f, 0, 1, 1, 1, HONEY);
		pose.popPose();
	}

	private static void head(PoseStack pose, SubmitNodeCollector nodes, Motion motion) {
		pose.pushPose();
		float tilt = Motion.ease(((float) Math.sin(motion.time * .038f) - .32f) / .68f);
		float greeting = motion.greeting();
		float turn = -.16f * (1 - Motion.ease(motion.openingAge / 12)) + .14f * greeting;
		pose.translate(-.026f, 1.410f + .012f * motion.glance, -.035f);
		pose.rotate(new Quaternionf().rotateY(turn - .25f * motion.glance)
			.rotateX(-.04f - .10f * motion.glance).rotateZ(.134f + .038f * tilt + .015f * greeting));
		part(pose, nodes, HEAD, 0, 0, 0, 1, 1, 1, HONEY);
		for (int side = -1; side <= 1; side += 2) {
			pose.pushPose();
			pose.translate(side * .258f, .461f, .504f);
			pose.rotate(new Quaternionf().rotateY(side * (float) Math.atan(.2)));
			part(pose, nodes, EYE_ARCH, 0, 0, 0, .162f, .126f, 1, EYE);
			pose.popPose();
		}
		pose.popPose();
	}

	private static void part(PoseStack pose, SubmitNodeCollector nodes, List<Face> mesh, float x, float y, float z,
			float sx, float sy, float sz, int material) {
		pose.pushPose();
		pose.translate(x, y, z);
		pose.scale(sx, sy, sz);
		nodes.submitCustomGeometry(pose, CERAMIC, (part, vertices) -> {
			var normal = new Vector3f();
			for (Face face : mesh) {
				part.transformNormal(face.normal, normal);
				int color = shade(material, normal);
				vertex(vertices, part, face.a, color, material, sx, sy, sz);
				vertex(vertices, part, face.b, color, material, sx, sy, sz);
				vertex(vertices, part, face.c, color, material, sx, sy, sz);
				vertex(vertices, part, face.d, color, material, sx, sy, sz);
			}
		});
		pose.popPose();
	}

	private static int shade(int material, Vector3fc normal) {
		float light = normal.dot(LIGHT);
		if (material == SLATE) return ARGB.scaleRGB(SLATE, .68f + .61f * light);
		if (material != HONEY) return material;
		int clay;
		if (light < -.30f) clay = ARGB.linearLerp((light + 1) / .70f, RECESS, SHADOW);
		else if (light < .56f) clay = ARGB.linearLerp((light + .30f) / .86f, SHADOW, HONEY);
		else clay = ARGB.linearLerp(Math.min(1, (light - .56f) / .44f), HONEY, LIGHT_EDGE);
		// Keep the cool reflection on grazing facets along the right silhouette.
		float rim = Math.max(0, normal.x() - .68f) * Math.max(0, 1 - 2 * Math.abs(normal.z()));
		return ARGB.linearLerp(.30f * rim, clay, RIM);
	}

	private static void vertex(VertexConsumer vertices, PoseStack.Pose pose, Vector3fc point, int color, int material,
			float sx, float sy, float sz) {
		// Project in local space so coarse marks stay anchored to each ceramic piece.
		float u = material == HONEY ? 1 + point.x() * sx + .41f * point.z() * sz : -1;
		float v = point.y() * sy + .35f * point.z() * sz;
		vertices.addVertex(pose, point).setUv(u, v).setColor(color);
	}

	private record Face(Vector3fc a, Vector3fc b, Vector3fc c, Vector3fc d, Vector3fc normal) {
		Face(Vector3fc a, Vector3fc b, Vector3fc c, Vector3fc d) {
			this(a, b, c, d, new Vector3f(b).sub(a).cross(new Vector3f(c).sub(a)).normalize());
		}
	}

	// Bake once. Split each non-planar panel along its shorter diagonal, with a flat normal per triangle.
	private static List<Face> carve(int[]... cuts) {
		var faces = new ArrayList<Face>();
		int count = cuts[0].length / 3;
		var rings = new Vector3f[cuts.length][count];
		for (int row = 0; row < cuts.length; row++) {
			int[] cut = cuts[row];
			for (int i = 0; i < count; i++) {
				rings[row][i] = new Vector3f(cut[3 * i], cut[3 * i + 1], cut[3 * i + 2]).mul(.001f);
			}
			if (row == 0) continue;
			for (int i = 0; i < count; i++) {
				int next = (i + 1) % count;
				var a = rings[row - 1][i];
				var b = rings[row][i];
				var c = rings[row][next];
				var d = rings[row - 1][next];
				if (a.distanceSquared(c) < b.distanceSquared(d)) {
					faces.add(new Face(a, b, c, c));
					faces.add(new Face(a, c, d, d));
				} else {
					faces.add(new Face(a, b, d, d));
					faces.add(new Face(b, c, d, d));
				}
			}
		}
		var first = rings[0];
		var last = rings[rings.length - 1];
		for (int i = 2; i < count; i++) {
			faces.add(new Face(first[0], first[i - 1], first[i], first[i]));
			faces.add(new Face(last[0], last[i], last[i - 1], last[i - 1]));
		}
		return List.copyOf(faces);
	}

	// Vertices meet at hard edges. Compute one outward normal per face when baking the mesh.
	private static List<Face> shell(float[][] rim, float[][] profile) {
		var faces = new ArrayList<Face>();
		var grid = new Vector3f[profile.length][rim.length];
		int last = profile.length - 1;
		for (int row = 0; row <= last; row++) {
			float radius = profile[row][1];
			for (int i = 0; i < rim.length; i++) {
				grid[row][i] = new Vector3f(radius * rim[i][0], profile[row][0], radius * rim[i][1]);
			}
		}
		var top = new Vector3f(0, 1, 0);
		var bottom = new Vector3f(0, -1, 0);
		for (int i = 0; i < rim.length; i++) {
			int next = (i + 1) % rim.length;
			faces.add(new Face(top, grid[0][i], grid[0][next], top));
			for (int row = 1; row <= last; row++) {
				faces.add(new Face(grid[row - 1][i], grid[row][i], grid[row][next], grid[row - 1][next]));
			}
			faces.add(new Face(bottom, grid[last][next], grid[last][i], bottom));
		}
		return List.copyOf(faces);
	}

	private static List<Face> eyeArch() {
		var faces = new ArrayList<Face>();
		var outside = new Vector3f[]{new Vector3f(-1, -.46f, 0), new Vector3f(-.57f, .55f, 0),
			new Vector3f(0, .86f, 0), new Vector3f(.57f, .55f, 0), new Vector3f(1, -.46f, 0)};
		var inside = new Vector3f[]{outside[0], new Vector3f(-.57f, -.17f, 0),
			new Vector3f(0, -.03f, 0), new Vector3f(.57f, -.17f, 0), outside[4]};
		for (int i = 1; i < outside.length; i++) {
			faces.add(i == outside.length - 1
				? new Face(outside[i], inside[i - 1], outside[i - 1], outside[i], new Vector3f(0, 0, 1))
				: new Face(outside[i - 1], outside[i], inside[i], inside[i - 1], new Vector3f(0, 0, 1)));
		}
		return List.copyOf(faces);
	}
}
