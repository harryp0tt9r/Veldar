package dev.veldar.rite;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.jspecify.annotations.Nullable;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.world.level.block.LiquidBlock;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.CampfireBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.lighting.LightEngine;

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
		TOPPER, RING, RING_TOP, SKY, HEIGHT, LIGHT, SPIRE, SPIRE_HEIGHT
	}

	/** The first part that is wrong: its kind, and the corner (an index into the pattern's corners) for a pillar and a topper. */
	public record Missing(Kind kind, int corner) {
	}

	private RiteStructure() {
	}

	// Null when the structure stands; else the first part that is wrong
	public static @Nullable Missing check(ServerLevel level, BlockPos centre, RitePattern pattern) {
		BlockState middle = level.getBlockState(centre);
		if (!middle.is(pattern.centre()) || (pattern.lit() && !lit(middle))
			|| (pattern.waterSource() && (!middle.hasProperty(LiquidBlock.LEVEL) || !middle.getFluidState().isSource()))) {
			return new Missing(Kind.CENTRE, -1);
		}
		if (pattern.belowY().isPresent() && centre.getY() >= pattern.belowY().get()) return new Missing(Kind.HEIGHT, -1);
		if (pattern.openSky() && (!level.dimensionType().hasSkyLight()
			|| level.getHeight(Heightmap.Types.MOTION_BLOCKING, centre.getX(), centre.getZ()) > centre.getY() + 1)) {
			return new Missing(Kind.SKY, -1);
		}
		if (pattern.maxLight().isPresent() && tooBright(level, centre, middle, pattern.maxLight().get())) {
			return new Missing(Kind.LIGHT, -1);
		}
		if (pattern.spire().isPresent()) return checkSpire(level, centre, pattern.spire().get());
		if (pattern.ring().isPresent()) return checkRing(level, centre, pattern.ring().get());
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

	private static @Nullable Missing checkSpire(ServerLevel level, BlockPos candle, RitePattern.Spire spire) {
		if (candle.getY() - spire.height() <= spire.aboveY()) return new Missing(Kind.SPIRE_HEIGHT, -1);
		for (int down = 1; down <= spire.height(); down++) {
			if (!level.getBlockState(candle.below(down)).is(spire.blocks())) return new Missing(Kind.SPIRE, -1);
		}
		return null;
	}

	// Measure light reaching the centre without counting its own block (a sculk catalyst emits 6).
	private static boolean tooBright(ServerLevel level, BlockPos centre, BlockState middle, int limit) {
		BlockState air = Blocks.AIR.defaultBlockState();
		Map<BlockPos, Integer> seen = new HashMap<>();
		for (Direction direction : Direction.values()) {
			BlockPos source = centre.relative(direction);
			BlockState state = level.getBlockState(source);
			int fade = LightEngine.getLightDampeningInto(state, air, direction.getOpposite(), 1);
			if (externalBlockLight(level, centre, source, state, middle.getLightEmission(), limit + fade, seen)) return true;
			// Direct downward skylight does not fade through an air cell.
			int skyFade = direction == Direction.UP && fade == 1 ? 0 : fade;
			if (level.getBrightness(LightLayer.SKY, source) - level.getSkyDarken() - skyFade > limit) return true;
		}
		return false;
	}

	private static boolean externalBlockLight(ServerLevel level, BlockPos centre, BlockPos pos, BlockState state,
			int centreEmission, int limit, Map<BlockPos, Integer> seen) {
		if (seen.getOrDefault(pos, Integer.MAX_VALUE) <= limit) return false;
		seen.put(pos, limit);
		int light = level.getBrightness(LightLayer.BLOCK, pos);
		if (light <= limit) return false;
		if (state.getLightEmission() > limit || light > centreEmission - pos.distManhattan(centre)) return true;
		// The stored value could be from the centre. Follow only paths that can still exceed the limit.
		for (Direction direction : Direction.values()) {
			BlockPos source = pos.relative(direction);
			if (source.equals(centre)) continue;
			BlockState sourceState = level.getBlockState(source);
			int fade = LightEngine.getLightDampeningInto(sourceState, state, direction.getOpposite(), Math.max(1, state.getLightDampening()));
			if (externalBlockLight(level, centre, source, sourceState, centreEmission, limit + fade, seen)) return true;
		}
		return false;
	}

	// A fluid hit is only a fallback for an ordinary block click. Leave natural water clicks alone.
	static boolean hasRim(ServerLevel level, BlockPos centre, RitePattern.Ring ring) {
		int radius = ring.radius();
		for (BlockPos pos : BlockPos.betweenClosed(centre.offset(-radius, 0, -radius), centre.offset(radius, 0, radius))) {
			int x = pos.getX() - centre.getX();
			int z = pos.getZ() - centre.getZ();
			if (Math.max(Math.abs(x), Math.abs(z)) == radius && level.getBlockState(pos).is(ring.blocks())) return true;
		}
		return false;
	}

	private static @Nullable Missing checkRing(ServerLevel level, BlockPos centre, RitePattern.Ring ring) {
		int radius = ring.radius();
		for (int x = -radius; x <= radius; x++) {
			for (int z = -radius; z <= radius; z++) {
				if (Math.max(Math.abs(x), Math.abs(z)) != radius) continue;
				BlockPos edge = centre.offset(x, 0, z);
				if (!level.getBlockState(edge).is(ring.blocks())) return new Missing(Kind.RING, -1);
				if (Math.abs(x) == radius && Math.abs(z) == radius && ring.cornerTop().isPresent()
					&& !level.getBlockState(edge.above()).is(ring.cornerTop().get())) {
					return new Missing(Kind.RING_TOP, -1);
				}
			}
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
		if (pattern.spire().isPresent()) {
			var spire = pattern.spire().get();
			lines.add(Component.translatable(RiteTexts.SPIRE_PLAN, spire.height(), spire.aboveY()));
			lines.add(Component.translatable(RiteTexts.OPEN_SKY));
		} else if (pattern.ring().isPresent()) {
			lines.add(Component.translatable(pattern.waterSource() ? RiteTexts.WELL_PLAN : RiteTexts.PIT_PLAN, pattern.field(), pattern.field()));
			if (pattern.ring().get().cornerTop().isPresent()) lines.add(Component.translatable(RiteTexts.WELL_TOPS));
			if (pattern.openSky()) lines.add(Component.translatable(RiteTexts.OPEN_SKY));
			pattern.belowY().ifPresent(y -> lines.add(Component.translatable(RiteTexts.BELOW_Y, y)));
			pattern.maxLight().ifPresent(light -> lines.add(Component.translatable(RiteTexts.MAX_LIGHT, light)));
		} else {
			lines.add(Component.translatable(RiteTexts.PLAN_HEADER));
			lines.add(Component.translatable(RiteTexts.PLAN_CENTRE));
			lines.add(Component.translatable(RiteTexts.PLAN_PILLARS, pattern.field(), pattern.field(), pattern.pillarHeight()));
			lines.add(Component.translatable(RiteTexts.PLAN_TOPPERS));
		}
		if (missing != null) lines.add(missingLine(pattern, missing));
		return lines;
	}

	public static Component missingLine(RitePattern pattern, Missing missing) {
		return switch (missing.kind()) {
			case SPIRE, SPIRE_HEIGHT -> Component.translatable(RiteTexts.SPIRE_PLAN,
				pattern.spire().orElseThrow().height(), pattern.spire().orElseThrow().aboveY());
			case CENTRE -> Component.translatable(pattern.spire().isPresent() ? RiteTexts.SPIRE_CANDLE
				: pattern.ring().isEmpty() ? RiteTexts.MISSING_CENTRE
				: pattern.waterSource() ? RiteTexts.WATER_REQUIRED : RiteTexts.CATALYST_REQUIRED);
			case RING -> Component.translatable(RiteTexts.RING_REQUIRED, pattern.field(), pattern.field());
			case RING_TOP -> Component.translatable(RiteTexts.WELL_TOPS);
			case SKY -> Component.translatable(RiteTexts.OPEN_SKY);
			case HEIGHT -> Component.translatable(RiteTexts.BELOW_Y, pattern.belowY().orElseThrow());
			case LIGHT -> Component.translatable(RiteTexts.MAX_LIGHT, pattern.maxLight().orElseThrow());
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
