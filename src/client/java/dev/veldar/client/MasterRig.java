package dev.veldar.client;

import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.model.geom.PartPose;
import net.minecraft.client.model.geom.builders.CubeListBuilder;
import net.minecraft.client.model.geom.builders.PartDefinition;

/** The origin of each rig is the waist. Tools pivot at the hand, boots at the hip. */
final class MasterRig {
	static final String[] NAMES = {"windfall", "storm_petrel", "earth_rumble", "great_serpent", "iron_heart",
		"night_hag", "lodestar", "snake_tongue", "starfall"};

	// Each swatch in the 128² skins is 40×24, including the unfolded sides of a cuboid.
	static final int SHADE = 0, CLOTH = 1, STEEL = 2, TRIM = 3, FIRE = 4, WOOD = 5, EDGE = 6,
		LEATHER = 7, COAT = 9, IRON = 10, BRASS = 11, BARK = 12, BROCADE = 13, WHITE = 14;

	static CubeListBuilder box(int swatch, float x, float y, float z, int w, int h, int d) {
		return more(CubeListBuilder.create(), swatch, x, y, z, w, h, d);
	}

	static CubeListBuilder more(CubeListBuilder cubes, int swatch, float x, float y, float z, int w, int h, int d) {
		return cubes.texOffs(swatch % 3 * 40, swatch / 3 * 24).addBox(x, y, z, w, h, d);
	}

	static PartDefinition part(PartDefinition parent, String name, float x, float y, float z, CubeListBuilder cubes) {
		return parent.addOrReplaceChild(name, cubes, PartPose.offset(x, y, z));
	}

	static void build(PartDefinition root, String id) {
		switch (id) {
			case "windfall", "storm_petrel" -> ForestAndSkyRig.build(root, id);
			case "earth_rumble", "great_serpent", "night_hag" -> CaveMasterRig.build(root, id);
			case "iron_heart" -> IronHeartModel.build(root);
			case "starfall" -> StarfallModel.build(root);
			case "lodestar", "snake_tongue" -> WaterMasterRig.build(root, id);
			default -> throw new IllegalArgumentException(id);
		}
	}

	static void animate(ModelPart torso, DryWindRenderer.State state, float rise, float ready, float hit) {
		switch (state.master) {
			case "windfall", "storm_petrel" -> ForestAndSkyRig.animate(torso, state, rise, ready);
			case "earth_rumble", "great_serpent", "night_hag" -> CaveMasterRig.animate(torso, state, rise);
			case "iron_heart" -> IronHeartModel.animate(torso, state, rise, ready, hit);
			case "starfall" -> StarfallModel.animate(torso, state, rise, ready, hit);
			case "lodestar", "snake_tongue" -> WaterMasterRig.animate(torso, state, rise, ready, hit);
			default -> throw new IllegalArgumentException(state.master);
		}
	}
}
