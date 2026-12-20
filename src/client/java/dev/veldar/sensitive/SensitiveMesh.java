package dev.veldar.sensitive;

import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.model.geom.PartPose;
import net.minecraft.client.model.geom.builders.CubeListBuilder;
import net.minecraft.client.model.geom.builders.LayerDefinition;
import net.minecraft.client.model.geom.builders.MeshDefinition;
import net.minecraft.client.model.geom.builders.PartDefinition;

/** Material swatches in tools/gen_sensitive_textures.py. Boxes are anchored at top centre. */
final class SensitiveMesh {
	private static final int VOID = 0, DARK = 1, PLUM = 2, HIDE = 3, LINEN = 4, HEM = 5, WOOL = 6, APRON = 7;
	private static final int IRON = 8, PLATE = 9, STEEL = 10, BRASS = 11, SHAWL = 12, WOOD = 13, SLATE = 14, GLOW = 15;
	private static final int[] SIDES = {-1, 1};
	private final CubeListBuilder boxes = CubeListBuilder.create();

	private SensitiveMesh box(int material, float x, float y, float z, float width, float height, float depth) {
		int u = material % 4 * 64 + Math.floorMod((int)(x * 7 + y * 3), 17);
		int v = material / 4 * 32 + Math.floorMod((int)(z * 3 + x * 5), 6);
		boxes.texOffs(u, v).addBox(x - width / 2, y, z - depth / 2, width, height, depth);
		return this;
	}

	private PartDefinition at(PartDefinition parent, String name, float x, float y, float z) {
		return at(parent, name, x, y, z, 0, 0);
	}

	private PartDefinition at(PartDefinition parent, String name, float x, float y, float z, float pitch, float roll) {
		return parent.addOrReplaceChild(name, boxes, PartPose.offsetAndRotation(x, y, z, pitch, 0, roll));
	}

	static ModelPart bake(SensitiveKind kind) {
		MeshDefinition mesh = new MeshDefinition();
		var root = mesh.getRoot();
		switch (kind) {
			case WATCHMAN -> watchman(root);
			case CRAWLER -> crawler(root);
			case FACELESS, FOLDER, LOST -> wanderer(root, kind);
		}
		return LayerDefinition.create(mesh, 256, 128).bakeRoot();
	}

	private static void wanderer(PartDefinition root, SensitiveKind kind) {
		boolean mage = kind == SensitiveKind.FOLDER;
		boolean lost = kind == SensitiveKind.LOST;
		// Keep overlapping cloth, trim and backing faces at distinct depths.
		float seam = .08f;
		float shoulder = mage ? -2 : lost ? 1 : 2;
		int robe = mage ? PLUM : WOOL;
		int hood = mage ? PLATE : LINEN;
		var body = new SensitiveMesh().box(DARK, 0, seam, 0, 6, 11, 4)
			.box(robe, 0, 0, 0, kind == SensitiveKind.FACELESS ? 7.2f : 6.5f, 3, 4.5f)
			.box(HIDE, 0, 8, 0, 7, 1.5f, 5)
			.box(BRASS, .6f, 8 - seam, -2.6f, 1.5f, 1.5f + 2*seam, .5f)
			.box(robe, 0, 10, 0, 7, 7, 4.8f)
			.at(root, "body", 0, shoulder, 0);

		var head = new SensitiveMesh().box(VOID, 0, -6.8f, -1, 5, 6, 5)
			.box(hood, 0, -8, -.4f, 6, 1.5f, 8)
			.box(mage ? HIDE : HEM, 0, -7.9f, -4.5f, 4.6f, 1.1f, 1.3f)
			.box(HIDE, 0, -7 + seam, 2, 7, 6, 3)
			.box(DARK, 0, -1, -1, 4, 2, 4);
		for (int s : SIDES) {
			head.box(hood, 3*s, -7, -.5f, 1.5f, 6, 7)
				.box(mage ? HIDE : HEM, 2*s, -7.2f, -4.3f, 1, 1.3f, 1.2f)
				.box(hood, 2.8f*s, -6.6f, -4.1f, 1.2f, 5, 1.1f)
				.box(HIDE, 3.45f*s, -4.8f, 1.2f, 1, 3.1f, 4.4f)
				.box(HIDE, 2.6f*s, -1.4f, -3 - seam, 1.5f, 1.2f, 2)
				.box(GLOW, s, -5, -3.56f, .58f, 2.35f, .3f);
			new SensitiveMesh().box(IRON, 0, seam, 0, 2.5f, 11 - 2*seam, 3)
				.box(HIDE, 0, 8, -.5f + seam, 2.7f, 3, 4)
				.box(LINEN, 0, 9.4f, -2.6f, 2.6f, 1.55f, 1)
				.box(robe, 0, 0, 0, 3.2f, s == 1 ? 5 - (lost ? seam : 0) : 7, 4.1f)
				.at(root, "leg" + s, s*1.8f, 13, 0);

			new SensitiveMesh().box(robe, 0, 0, 0, 1.25f, s == 1 ? 4 : 5, 3.5f)
				.box(mage ? DARK : HIDE, -.55f*s, -3, -2.7f, 1.1f, s == 1 ? 8 : 6, .88f)
				.at(body, "hem" + s, 3*s, 13.5f, .4f, 0, -.14f*s);
			boolean carrying = lost && s == 1;
			var arm = new SensitiveMesh().box(DARK, 0, seam, 0, 2.4f, 7, 3)
				.box(robe, 0, 0, 0, 2.7f, 1.5f, 3.4f)
				.box(hood, 0, 5.7f, 0, 2.9f, 1.8f, 3.5f)
				.at(body, "arm" + s, s*(kind == SensitiveKind.FACELESS ? 4.8f : 4.5f), .1f, 0, 0, -.09f*s);
			var hand = new SensitiveMesh().box(LINEN, 0, 0, 0, 1.8f, 6, 2)
				.box(HEM, 0, 5, 0, 2, 1.6f, 2.3f)
				.at(arm, "hand", 0, 7, 0, carrying ? -1.57f : -.08f, 0);
			if (carrying) lantern(hand);
			if (s == -1 && !mage) {
				new SensitiveMesh().box(SLATE, -.8f, 0, 0, 1.6f, 3, 2.5f)
					.box(GLOW, -1, .25f, -1.28f, .5f, 1.7f, .3f)
					.at(hand, "blight1", 0, .4f, 0, 0, .1f);
				new SensitiveMesh().box(IRON, -1, -.7f, 0, 1.7f, 5, 2)
					.box(SLATE, -1.5f, 3.8f, -.4f, 1.1f, 3.5f, 1.4f)
					.box(VOID, -.25f, 5, -.6f, .85f, 3.5f, 1)
					.at(hand, "blight2", 0, .5f, -.1f, -.18f, .09f);
			}
			if (mage || lost) {
				new SensitiveMesh().box(robe, 0, 0, 0, 5, 2, 6)
					.box(mage ? HIDE : LINEN, .5f*s, -.4f, -.4f, 3.9f, 1.2f, 6.3f)
					.box(mage ? PLUM : HIDE, 1.4f*s, .8f + seam, -2.5f, 1.4f, mage ? 5 : 3, 1.3f)
					.box(SHAWL, s*1.9f, .8f, 0, 1.6f, 3, 5)
					.box(robe, s*1.9f, 2, 1 + seam, 1.2f, 4, 3)
					.at(body, "mantle" + s, 3.5f*s, -.5f, .3f, 0, s*.24f);
			}
		}
		head.box(HIDE, 0, -5, 3.5f, 6 + 2*seam, 4 - seam, 1.5f)
			.box(hood, 0, -3, 4.4f, 6, 1.4f, 1.5f);
		var hoodPart = head.at(body, "head", 0, 0, mage || lost ? -2 : -.8f, mage || lost ? .27f : .05f, 0);
		fracturedHood(hoodPart, kind);
		if (mage || lost) {
			var cape = new SensitiveMesh().box(DARK, 0, 0, 0, 9 - 2*seam, 16, 1.5f);
			for (int i = -4; i <= 4; i++) {
				cape.box(i % 3 == 0 ? DARK : robe, i, .2f, 1, 1, 16 + Math.floorMod(i * 5, 7), 1);
			}
			var drape = cape.at(body, "cape", 0, 0, 3, .16f, 0);
			for (int s : SIDES) {
				new SensitiveMesh().box(robe, 0, 0, 0, 2, s == 1 ? 16 : 18, 1.4f)
					.at(drape, "fold" + s, s*3.5f, 1, .5f, .08f, s*(mage ? -.22f : -.12f));
			}
			new SensitiveMesh().box(HIDE, 0, 0, 0, 2.5f, 11, 1)
				.box(BRASS, 0, 3, -.6f, .7f, 4, .4f)
				.box(BRASS, 0, 4, -.62f, 2, .8f, .5f)
				.at(body, "stole", 0, 9.6f, -3);
			if (mage) focus(body);
			else pack(body);
		} else professions(body);
	}

	/** Negative local Y points towards the tip. The dark outer edge leaves a narrow bright fissure. */
	private static SensitiveMesh spur(float height) {
		return new SensitiveMesh().box(IRON, 0, -height*.55f, 0, 2, height*.55f, 2)
			.box(SLATE, .25f, -height*.8f, .15f, 1.35f, height*.5f, 1.3f)
			.box(VOID, .48f, -height, .2f, .78f, height*.32f, .8f)
			.box(GLOW, .2f, -height*.48f, -1, .45f, height*.3f, .3f);
	}

	private static void fracturedHood(PartDefinition head, SensitiveKind kind) {
		int side = kind == SensitiveKind.LOST ? -1 : 1;
		var scar = new SensitiveMesh().box(SLATE, side*2.8f, -5.6f, -4.45f, 1.55f, 2.6f, 1.3f)
			.box(IRON, side*2.1f, -4, -4.15f, 1.2f, 2.5f, 1.3f)
			.box(GLOW, side*2.7f, -5.1f, -5.1f, .5f, 1.6f, .24f)
			.box(GLOW, side*2.25f, -3.65f, -4.9f, .55f, .9f, .3f)
			.at(head, "blight1", 0, 0, 0);
		new SensitiveMesh().box(DARK, 0, -.75f, 0, 3, 1.3f, 1)
			.at(scar, "brow", side*1.46f, -5, -3.95f, 0, -side*.46f);
		spur(3).at(scar, "splinter", side*3.55f, -4, -.9f, .19f, side*1.04f);

		var mask = new SensitiveMesh().box(VOID, 0, -2.35f, -3.8f, 4.4f, 2.1f, 1.5f)
			.box(SLATE, side*1.75f, -2.7f, -4.4f, 1.5f, 2.6f, 1.2f)
			.box(GLOW, side*.65f, -1.65f, -4.6f, 1.2f, .45f, .3f)
			.box(GLOW, -side*.6f, -1.98f, -4.68f, 1.4f, .43f, .3f)
			.at(head, "blight2", 0, 0, 0);
		new SensitiveMesh().box(IRON, 0, -.7f, 0, 3.1f, 1.45f, 1)
			.box(GLOW, 0, .75f, -.25f, 1.9f, .4f, .4f)
			.at(mask, "snarl", -side*1.55f, -5.15f, -4.12f, 0, side*.5f);
		if (kind == SensitiveKind.FOLDER) {
			for (int s : SIDES) spur(s == 1 ? 5 : 4).at(mask, "crown" + s, 2.9f*s, -5.6f, 1, -.4f, s*.6f);
		} else if (kind == SensitiveKind.LOST) {
			spur(5).at(mask, "brokenAntler", -3, -5.8f, .6f, -.36f, -.68f);
			spur(3.6f).at(mask, "fork", -3.3f, -6.3f, 1, -.6f, -.1f);
		} else {
			spur(5.6f).at(mask, "thorn", 3, -5.8f, 0, -.44f, .7f);
			spur(3).at(mask, "barb", -3.1f, -4, .3f, -.3f, -1.17f);
		}
	}

	private static void professions(PartDefinition body) {
		var smith = new SensitiveMesh().box(APRON, 0, 3, -2.5f, 5, 5, .8f)
			.box(APRON, 0, 9.6f, -2.9f, 5, 8, .8f)
			.box(HIDE, 1.6f, 12, -3.4f, 1.6f, 3, .4f)
			.box(HIDE, .6f, 13, -3.48f, .6f, 1, .4f)
			.box(STEEL, -1.35f, 6.7f, -3.7f, .6f, 2.5f, .7f)
			.box(HEM, -1.35f, 6.35f, -3.7f, 1.55f, .7f, 1)
			.box(APRON, -2, 9.25f, -3.8f, 3.3f, 3.25f, 2)
			.box(WOOD, -2, 9, -3.9f, 3.5f, .8f, 2.3f);
		for (int s : SIDES) {
			smith.box(HIDE, 1.9f*s, -.1f, -2.55f, .9f, 4, 1)
				.box(BRASS, 1.9f*s, 3.5f, -3.1f, .6f, .6f, .3f)
				.box(HEM, -1.35f+s*.55f, 5.7f, -3.7f, .45f, .65f, 1);
		}
		var apron = smith.at(body, "smith", 0, 0, 0);
		new SensitiveMesh().box(IRON, 0, 0, 0, 1.8f, 4.6f, 1.5f)
			.box(GLOW, 0, .45f, -.8f, .52f, 2.9f, .3f)
			.at(apron, "blight1", 2, .4f, -3, 0, .36f);
		var forge = new SensitiveMesh().box(SLATE, 2.1f, .1f, 0, 4, 2.5f, 5.2f)
			.box(IRON, 1.1f, 2, -1.4f, 2.2f, 3, 2.7f)
			.at(apron, "blight2", 2.7f, -.9f, 0);
		spur(5.7f).at(forge, "anvil", 2.8f, 1, -1.2f, -.15f, .95f);
		spur(3.8f).at(forge, "slag", 2.1f, 1, 1.1f, -.55f, .36f);
		new SensitiveMesh().box(STEEL, 0, 0, 0, .6f, 2.4f, .8f)
			.box(LINEN, 0, -.5f, 0, 1.4f, .8f, 1)
			.at(apron, "hammer", -2.95f, 7, -3.8f, 0, -.24f);
		var trader = new SensitiveMesh().box(SHAWL, 0, -.1f, 0, 7.4f, 2, 5.6f)
			.box(APRON, -2.25f, 9.25f, -3, 3.7f, 3.75f, 2)
			.box(WOOD, 2, 8.15f, -2.9f, .7f, 5.35f, 1.1f)
			.box(HEM, 2, 13, -3.2f, 1.7f, 2.4f, .65f)
			.box(HIDE, 2, 13.5f, -3.55f, .55f, 1.2f, .3f)
			.box(HIDE, -2.25f, 9, -3.2f, 3.9f, 1.6f, 2.2f)
			.box(BRASS, -2.25f, 10.5f, -4.2f, 1, .8f, .5f)
			.at(body, "trader", 0, 0, 0);
		new SensitiveMesh().box(SLATE, 0, -1.4f, 0, 2.8f, 2.8f, 1.3f)
			.box(GLOW, 0, -.65f, -.7f, 1.3f, 1.3f, .4f)
			.at(trader, "blight1", 2.2f, 3.55f, -4.22f, 0, .78f);
		var clasp = new SensitiveMesh().box(IRON, 0, -.9f, 0, 3.35f, 1.65f, 1.8f)
			.at(trader, "blight2", -1.55f, 1.75f, -3.75f, 0, .32f);
		for (int i = 0; i < 3; i++) {
			spur(4.6f-i).at(clasp, "fang" + i, -.85f + i*.98f, 0, -.3f, -.18f, -3.32f - i*.22f);
		}
		new SensitiveMesh().box(SHAWL, .67f, 0, 0, 6.96f, 3, 1)
			.box(PLUM, .67f, -.08f, -.6f, 7.16f, .85f, .75f)
			.box(WOOD, 3, .4f, -.7f, 2, 2, .65f)
			.box(SHAWL, 3, 1, -1, 1, 1, .4f)
			.at(trader, "shawl", 0, 1.3f, -3.1f, 0, .39f);
		for (int i = -1; i <= 1; i++) {
			new SensitiveMesh().box(WOOD, 0, 0, 0, .4f, 1.6f, .5f)
				.box(HEM, 0, 1.4f, 0, 1.2f, 1.8f, .6f)
				.box(HIDE, 0, 1.9f, -.3f, .45f, .8f, .3f)
				.at(trader, "charm" + i, 2.6f*i, 3.6f+i, -3.6f);
		}
	}

	private static void lantern(PartDefinition hand) {
		var frame = new SensitiveMesh().box(IRON, 0, 0, 0, .8f, 2, .8f)
			.box(HIDE, 0, 1.4f, 0, 2.5f, .7f, 2.5f)
			.box(IRON, 0, 2, 0, 3.8f, .8f, 3.8f)
			.box(WOOD, 0, 5.8f, 0, 3.5f, .45f, 3.5f)
			.box(GLOW, 0, 2.8f, 0, 2.6f, 3.4f, 2.6f)
			.box(IRON, 0, 6.2f, 0, 3.8f, .8f, 3.8f);
		for (int x : SIDES) for (int z : SIDES) frame.box(HIDE, x*1.4f, 2.7f, z*1.4f, .55f, 3.6f, .55f);
		var lamp = frame.at(hand, "lamp", 0, 5.8f, 1, 1.57f, .09f);
		new SensitiveMesh().box(IRON, 0, 0, 0, .8f, 4.1f, 1)
			.at(lamp, "blight1", 1.35f, 2.4f, -1.48f, 0, .52f);
		var cage = new SensitiveMesh().box(SLATE, 0, 0, 0, 3, 1.5f, 3)
			.box(GLOW, 0, 1.5f, 0, .84f, 1.6f, .84f)
			.at(lamp, "blight2", 0, 6.6f, 0);
		for (int s : SIDES) spur(3.4f).at(cage, "root" + s, s*1.25f, .4f, 0, 0, s*2.78f);
	}

	private static void pack(PartDefinition body) {
		var pack = new SensitiveMesh().box(APRON, 0, 3, 5.7f, 6, 6, 3)
			.box(LINEN, 0, 1, 6, 8, 3, 3.4f);
		for (int s : SIDES) {
			pack.box(HIDE, 2*s, .8f, 6, 1.16f, 9, 3.7f)
				.box(BRASS, 2*s, 6, 8, .9f, 1, .5f);
			new SensitiveMesh().box(SHAWL, 0, 0, 0, 2, 6, 1)
				.box(PLUM, .7f*s, .1f, -.4f, .9f, 6.9f, .8f)
				.at(body, "collar" + s, s*3, 0, -2.8f - s*.06f, 0, s*.52f);
		}
		var straps = pack.at(body, "pack", 0, 0, 0);
		spur(4).at(straps, "blight1", -4.5f, 1, 1.5f, -.3f, -1.18f);
		var burden = new SensitiveMesh().box(SLATE, 0, 0, 0, 3.3f, 4, 4.4f)
			.at(straps, "blight2", -4.4f, -1.08f, 2.2f);
		spur(7).at(burden, "snag", -.8f, 2, .4f, -.42f, -.56f);
		spur(5).at(burden, "hook", -.55f, 2, 1.7f, -.62f, -1.4f);
	}

	private static void focus(PartDefinition body) {
		new SensitiveMesh().box(GLOW, 0, -1.6f, 0, 3.2f, 3.2f, 3.2f)
			.at(body, "core", 0, 6, -4, 0, .78f);
		for (int i = 0; i < 5; i++) {
			var pivot = new SensitiveMesh().at(body, "pivot" + i, 0, 6, -5.8f, 0, i * 1.256637f);
			var petal = new SensitiveMesh().box(HIDE, 0, 0, 0, 2, 4.62f, 1.6f)
				.box(IRON, 0, .2f, -.8f, 1.7f, 3.3f, .3f)
				.box(BRASS, 0, 3.4f, 0, 2.6f, 1.3f, 2)
				.box(HIDE, 0, 3.65f, -1, 1.4f, .8f, .5f)
				.box(GLOW, 0, .4f, -.85f, .55f, 2.6f, .35f)
				.box(GLOW, 0, 1.9f, -.93f, 1.55f, .5f, .35f)
				.at(pivot, "petal", 0, .6f, 0, 1.05f, 0);
			if (i == 1 || i == 3) spur(3.6f).at(petal, "blight1", 0, 4, 0, 1.12f, 2.7f);
			new SensitiveMesh().box(IRON, 0, 0, 0, 1.2f, 2.4f, 1.5f)
				.box(SLATE, .33f, 2.1f, 0, .7f, 1.5f, .9f)
				.box(GLOW, 0, .3f, -.8f, .4f, 1.7f, .3f)
				.at(petal, "blight2", .7f, 4.1f, -.5f, -.74f, -.38f);
		}
		new SensitiveMesh().box(BRASS, 0, -1.4f, 0, 2.8f, 2.8f, 1)
			.box(IRON, 0, -.8f, -.6f, 1.6f, 1.6f, .8f)
			.at(body, "seal", 0, 6, -6.5f, 0, .785f);
	}

	private static void watchman(PartDefinition root) {
		var body = new SensitiveMesh().box(IRON, 0, .08f, 0, 10, 14.92f, 7)
			.box(PLATE, 0, 0, 0, 12, 8, 8)
			.box(PLUM, 0, .2f, -4.3f, 7, 9, 1)
			.box(BRASS, 0, 2, -4.9f, .8f, 6, .4f)
			.box(BRASS, 0, 3.5f, -4.9f, 5, .7f, .5f)
			.box(HIDE, 0, 10, 0, 11, 1.6f, 8)
			.box(STEEL, 1, 9.92f, -4.1f, 2, 2.28f, .6f)
			.box(PLUM, 0, 11.7f, -4, 5, 9, 1)
			.box(LINEN, .5f, 11.8f, -4.6f, 1.6f, 8, .5f)
			.at(root, "body", 0, -9, 0);
		var helm = new SensitiveMesh().box(VOID, 0, -7, 0, 7, 7, 7)
			.box(PLATE, 0, -7.6f, 0, 8, 3, 8)
			.box(IRON, 0, -7.95f, 0, 6, 1, 6.2f)
			.box(STEEL, 0, -5.7f, -4, 7.6f, .95f, 1.4f)
			.box(GLOW, 0, -4.3f, -3.7f, 4.4f, .8f, .5f)
			.box(STEEL, 0, -3.2f, -3.9f, 5.5f, .8f, 1)
			.box(PLATE, 0, -2.4f, -3.9f, .8f, 2.6f, 1);
		for (int s : SIDES) {
			new SensitiveMesh().box(BRASS, 0, 0, 0, .6f, 2.5f, .5f)
				.at(body, "sigil" + s, 1.9f*s, 3.6f, -4.92f - s*.04f, 0, s*.79f);
			new SensitiveMesh().box(STEEL, 0, 0, 0, 1.3f, 6.5f, 2)
				.box(PLATE, -.2f*s, 1, -.9f, 1.3f, 5, 1)
				.at(body, "gorget" + s, 5.8f*s, -.5f, -3.8f, 0, .18f*s);
			helm.box(PLATE, 3*s, -5, -.3f, 1.5f, 4.6f, 7)
				.box(IRON, 3.6f*s, -6.8f, -2, 1.3f, 5, 2)
				.box(STEEL, 1.7f*s, -2.4f, -3.9f, .8f, 2.6f, 1);
			var plate = new SensitiveMesh().box(IRON, 0, -6.8f, 0, 1.4f, 7, 1.4f)
				.box(STEEL, 0, -10, 0, 2.6f, 7, 2.4f)
				.box(GLOW, 0, -8.5f, -1.3f, .6f, 3.6f, .4f)
				.at(body, "plate" + s, s*8, 0, 1, 0, .07f*s);
			if (s == 1) spur(4.3f).at(plate, "blight1", 1, -6, 0, -.24f, 1.05f);
			spur(s == 1 ? 5.8f : 4.5f).at(plate, "blight2", s*.6f, -7.8f, 0, -.28f, s*.55f);
			new SensitiveMesh().box(IRON, 0, .08f, 0, 4, 15.92f, 4.84f)
				.box(STEEL, 0, 7, -.6f, 4.5f, 3.4f, 5)
				.box(PLATE, 0, 10.5f, 0, 4.3f, 4.4f, 5.4f)
				.box(STEEL, 0, 14, -1, 4.6f, 4, 7)
				.box(PLUM, 0, 0, 0, 4.8f, 6, 6)
				.box(PLUM, -.7f*s, 5, -3, 1.7f, s == 1 ? 2 : 4, 1)
				.box(LINEN, .55f*s, 7.5f, -3.1f, 2.9f, 2.6f, 1)
				.box(DARK, 2*s, 1, 0, 1, 7, 6.5f)
				.at(root, "leg" + s, 3.4f*s, 6, 0);
			var arm = new SensitiveMesh().box(DARK, 0, 0, 0, 4, 21, 5)
				.box(PLUM, 0, 2, 0, 5, 6, 6)
				.box(PLUM, 1.5f*s, 6, -3, 1.2f, 3.6f, 1)
				.box(PLATE, 0, -1, 0, 5.3f, 1, 6.6f)
				.box(STEEL, 0, -.4f, 0, 6.6f, 3.8f, 8)
				.box(PLATE, 0, .4f, 0, 7, 2, 8.3f)
				.box(IRON, 0, 11, 0, 4.7f, 7.92f, 5.8f)
				.box(STEEL, s*1.9f, 10, 0, 1.5f, 7, 6)
				.box(STEEL, 0, 12, 0, 5, 1.6f, 6.16f)
				.box(STEEL, 0, 17, 0, 5.2f, 2, 6.2f)
				.box(IRON, 0, 19, -.5f, 4.1f, 4, 5.5f)
				.box(PLATE, -1.9f*s, 18.92f, -2.4f, 1.6f, 3.08f, 3)
				.at(body, "arm" + s, 8.4f*s, 0, 0, -.09f, -.13f*s);
			if (s == -1) {
				spur(5).at(arm, "blight1", -2.7f, 1.4f, -2.8f, .18f, -.83f);
				var pauldron = new SensitiveMesh().box(IRON, 0, 0, 0, 5.6f, 4, 5)
					.box(SLATE, -2.6f, 2, .3f, 2.1f, 4.5f, 3.8f)
					.box(GLOW, -.6f, .4f, -2.5f, .7f, 2.8f, .3f)
					.at(arm, "blight2", -.7f, -.6f, -2.1f, .06f, -.23f);
				spur(7).at(pauldron, "lance", -2, 1, 1, -.2f, -.94f);
				spur(5.8f).at(pauldron, "spur", -3, 3.5f, .3f, .11f, -1.32f);
			}
		}
		var visor = helm.at(body, "head", 0, 0, -1);
		new SensitiveMesh().box(IRON, 0, -1, 0, 4.2f, 1.7f, 1.5f)
			.box(GLOW, 0, .7f, -.6f, 3.3f, .48f, .4f)
			.at(visor, "blight1", -1.7f, -5, -4.5f, 0, .32f);
		var split = new SensitiveMesh().box(VOID, 0, -4.48f, -4.1f, 5, 1.3f, 1)
			.box(GLOW, -.4f, -3.9f, -4.6f, .65f, 2.5f, .35f)
			.box(GLOW, .1f, -1.65f, -4.68f, .6f, 1.3f, .35f)
			.at(visor, "blight2", 0, 0, 0);
		new SensitiveMesh().box(IRON, 0, -.8f, 0, 4.3f, 1.6f, 1.25f)
			.box(GLOW, 0, .8f, -.55f, 3.6f, .46f, .4f)
			.at(split, "glare", 1.75f, -5.1f, -4.45f, 0, -.36f);
		spur(5).at(split, "crest", 2.9f, -6.2f, -1.5f, -.45f, .57f);
		new SensitiveMesh().box(IRON, 0, 0, 0, 2.2f, 7.5f, 1.4f)
			.box(GLOW, -.45f, .5f, -.75f, .63f, 4, .4f)
			.box(GLOW, .12f, 4.2f, -.83f, .6f, 2.3f, .4f)
			.at(body, "blight1", -3.1f, 1, -5, 0, -.61f);
		new SensitiveMesh().box(SLATE, 0, -2, 0, 4, 4, 2)
			.box(VOID, 0, -1.6f, -1, 3, 3.2f, 1)
			.box(GLOW, 0, -1, -1.5f, 1.6f, 2, .4f)
			.at(body, "blight2", 0, 4, -5.5f, 0, .78f);
	}

	private static void crawler(PartDefinition root) {
		var body = new SensitiveMesh().box(IRON, 0, -1.45f, 0, 10, 4.45f, 11)
			.box(SLATE, 0, -.35f, 0, 11, 1.4f, 12)
			.box(DARK, 0, 2.92f, .3f, 7.6f, .78f, 8)
			.box(PLATE, 0, -1.85f, 0, 7, .75f, 7)
			.at(root, "body", 0, 17.55f, 0);
		// The heart rises from its socket only after the two inner lips clear it.
		var heart = new SensitiveMesh().box(VOID, 0, -2.7f, 0, 5.3f, 4, 5.3f)
			.box(GLOW, 0, -3.55f, 0, 4.5f, 1.35f, 4.5f)
			.box(GLOW, 0, -4.15f, 0, 2.6f, .9f, 2.6f)
			.at(body, "heart", 0, 0, 0);
		for (int s : SIDES) {
			new SensitiveMesh().box(IRON, 0, -1.1f, 0, 2.2f, 2.35f, 7.75f)
				.at(body, "hinge" + s, 5.38f*s, -1.48f, 0);
			new SensitiveMesh().box(GLOW, 1.1f*s, -2.95f, 0, .53f, 3.1f, 5.58f)
				.box(GLOW, 2.64f*s, -2.85f, 0, .28f, 2.85f, .67f)
				.at(heart, "vein" + s, 0, 0, 0);
			// Keep the bottom edge near the hinge. Long skirts sweep through
			// the opposite valve and the knees as the plates swing upwards.
			var shell = new SensitiveMesh().box(PLATE, -2.85f*s, -4.95f, 0, 5.45f, 1.95f, 11)
				.box(STEEL, -3.65f*s, -5.52f, -.5f, 3.35f, 1, 8)
				.box(HIDE, -.9f*s, -4.55f, 0, 2.5f, 1.7f, 10)
				.box(STEEL, -.05f*s, -3.7f, -.4f, 2.25f, 2, 6)
				.box(SLATE, -.5f*s, -3.95f, 0, 2.6f, 4.25f, 11.7f)
				.box(PLATE, -2.78f*s, -4.1f, -5.8f, 5.1f, 4, 2)
				.box(STEEL, -3.5f*s, -4.65f, -5.8f, 2.5f, 1.2f, 2.3f)
				.box(SLATE, -4.3f*s, -3, -6.6f, 1.8f, 3.25f, 1.2f)
				.box(PLATE, -2.78f*s, -4.1f, 5.8f, 5.1f, 4, 2)
				.box(GLOW, -3*s, -5.65f, -1, .48f, .4f, 4)
				.box(GLOW, -4.2f*s, -2.8f, -7.22f, .54f, 1.7f, .32f)
				.at(body, "shell" + s, 5.7f*s, -1.55f, 0);
			var jaw = new SensitiveMesh().box(IRON, 0, -.7f, 0, 4.5f, 1.45f, 1.7f)
				.box(GLOW, 0, .66f, -.75f, 3, .5f, .45f)
				.at(shell, "blight1", -s*2.7f, -2.32f, -7.35f, 0, -s*.47f);
			if (s == -1) spur(4.8f).at(jaw, "hook", -1.4f, 0, 1, -.43f, -.58f);
			var ridge = new SensitiveMesh().box(SLATE, 0, -.8f, 0, 3.4f, 2.8f, 6.64f)
				.box(GLOW, .4f*s, -.93f, 0, .6f, .28f, 4.5f)
				.at(shell, "blight2", -s*1.7f, -5.45f, 0, 0, s*.29f);
			spur(s == 1 ? 6.6f : 5.2f).at(ridge, "spine", 0, .5f, 1.5f, -.63f, s*.34f);
			spur(4.5f).at(ridge, "barb", s, .58f, -1.2f, -.22f, s*.76f);
			for (int i = -1; i <= 1; i++) {
				var knee = new SensitiveMesh().box(IRON, s*2, -1, 0, 5, 2.2f, 2)
					.box(PLATE, s*4, -1.5f, 0, 2.5f, 3, 2.5f)
					.at(body, "knee" + s + "_" + i, s*4, 1.65f, i*4, 0, 0);
				new SensitiveMesh().box(DARK, 0, 0, 0, 1.6f, 4.9f, 1.9f)
					.box(STEEL, 0, -.4f, 0, 2.1f, 3.2f, 2.4f)
					.box(HIDE, .38f*s, -.8f, 0, 2.2f, 1.4f, 2.7f)
					.at(knee, "foot", s*4, 0, 0, 0, -.42f*s);
			}
		}
		var mouth = new SensitiveMesh().box(VOID, 0, 0, 0, 6.2f, 2.4f, 2.05f)
			.box(GLOW, 0, .64f, -1.4f, 4.8f, .6f, .4f)
			.at(body, "blight2", 0, -.1f, -6.43f);
		for (int s : SIDES) {
			new SensitiveMesh().box(SLATE, 0, -.7f, 0, 1.7f, 2, 3.4f)
				.box(IRON, -.4f*s, .3f, -2.1f, 1.25f, 2.6f, 2)
				.box(VOID, -.7f*s, 2.5f, -2.5f, .8f, 1.25f, 1)
				.at(mouth, "mandible" + s, 2.65f*s, .6f, -.68f, -.16f, s*.33f);
		}
	}
}
