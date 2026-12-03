package dev.veldar.rite;

import java.util.List;

import org.jspecify.annotations.Nullable;

import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.CampfireBlock;
import net.minecraft.world.level.block.state.BlockState;

/**
 * The check of a rite's structure and its plan for the chat, both read from one RitePattern. The check reports the first
 * part that is wrong, in the order the plan lists them: the centre, then for each corner its pillar, then its topper.
 */
public final class RiteStructure {
	public enum Kind {
		// No block of the centre's tag at the centre, or it is not lit when the pattern asks for it
		CENTRE,
		// The pillar at a corner is lower than it should be or not of the right stone
		PILLAR,
		// Nothing of the topper's tag on top of the pillar
		TOPPER
	}

	/** The first part that is wrong: its kind, and the corner (an index into the pattern's corners) for a pillar and a topper. */
	public record Missing(Kind kind, int corner) {
	}

	private RiteStructure() {
	}

	// Null when the structure stands; else the first part that is wrong
	public static @Nullable Missing check(ServerLevel level, BlockPos centre, RitePattern pattern) {
		BlockState middle = level.getBlockState(centre);
		if (!middle.is(pattern.centre()) || (pattern.lit() && !lit(middle))) return new Missing(Kind.CENTRE, -1);
		List<RitePattern.Corner> corners = pattern.corners();
		for (int i = 0; i < corners.size(); i++) {
			RitePattern.Corner corner = corners.get(i);
			for (int up = 0; up < pattern.pillarHeight(); up++) {
				if (!level.getBlockState(centre.offset(corner.x(), up, corner.z())).is(pattern.pillar())) return new Missing(Kind.PILLAR, i);
			}
			if (!level.getBlockState(centre.offset(corner.x(), pattern.pillarHeight(), corner.z())).is(pattern.topper())) return new Missing(Kind.TOPPER, i);
		}
		return null;
	}

	// A campfire or a soul campfire that burns
	private static boolean lit(BlockState state) {
		return state.hasProperty(CampfireBlock.LIT) && state.getValue(CampfireBlock.LIT);
	}

	/**
	 * The plan for the chat, a few lines: what to build (numbers from the pattern), then the first missing part named when
	 * there is one. Plain components of the lang file (RiteTexts); the caller adds the prefix to the first line.
	 */
	public static List<Component> plan(RitePattern pattern, @Nullable Missing missing) {
		List<Component> lines = new java.util.ArrayList<>();
		lines.add(Component.translatable(RiteTexts.PLAN_HEADER));
		lines.add(Component.translatable(RiteTexts.PLAN_CENTRE));
		lines.add(Component.translatable(RiteTexts.PLAN_PILLARS, pattern.field(), pattern.field(), pattern.pillarHeight()));
		lines.add(Component.translatable(RiteTexts.PLAN_TOPPERS));
		if (missing != null) lines.add(missingLine(pattern, missing));
		return lines;
	}

	public static Component missingLine(RitePattern pattern, Missing missing) {
		return switch (missing.kind()) {
			case CENTRE -> Component.translatable(RiteTexts.MISSING_CENTRE);
			case PILLAR -> Component.translatable(RiteTexts.MISSING_PILLAR, pattern.pillarHeight(), cornerName(pattern.corners().get(missing.corner())));
			case TOPPER -> Component.translatable(RiteTexts.MISSING_TOPPER, cornerName(pattern.corners().get(missing.corner())));
		};
	}

	// «северо-восточный угол» by the signs of the offset (east is +x, south is +z); any other corner by its place
	private static Component cornerName(RitePattern.Corner corner) {
		if (corner.x() == 0 || corner.z() == 0) return Component.translatable(RiteTexts.CORNER_OTHER, corner.x(), corner.z());
		String key = corner.z() < 0 ? (corner.x() > 0 ? RiteTexts.CORNER_NE : RiteTexts.CORNER_NW) : (corner.x() > 0 ? RiteTexts.CORNER_SE : RiteTexts.CORNER_SW);
		return Component.translatable(key);
	}
}
