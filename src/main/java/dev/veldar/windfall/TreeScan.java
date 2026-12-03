package dev.veldar.windfall;

import org.jspecify.annotations.Nullable;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.TagKey;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.RotatedPillarBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;

import dev.veldar.Veldar;
import dev.veldar.block.PlacedBlocks;

/**
 * What counts as a tree for the Подруб (docs/powers/windfall.md; the checks of the Skript original,
 * veldarHrodvarLeafTouches, veldarHrodvarHeight, veldarHrodvarRootNatural and veldarHrodvarHasForeignBlocks, narrowed to one
 * column). The broken block qualifies when:
 * <ul>
 * <li>it is a natural log: a block of #minecraft:logs with the axis Y that is not a stripped one, and no log of its column
 * is in the ring of the blocks players placed (PlacedBlocks);</li>
 * <li>the block under it is natural ground (#veldar:natural_ground: the overworld substrate, dirt, grass, podzol, mycelium,
 * mud, moss, and sand and red sand);</li>
 * <li>above it stands an unbroken column of the same block with the axis Y, from minHeight to maxLogs logs long;</li>
 * <li>no other log lies within one block (diagonals included) of the column, so a branched tree (acacia, dark oak 2x2,
 * cherry, mangrove, a spruce or jungle of 2x2, an oak with branches) and two trees that touch are chopped as usual;</li>
 * <li>at least minLeaves natural leaves (#minecraft:leaves not marked persistent: the leaves a player places are) stand
 * within leafRadius of the column;</li>
 * <li>at most maxForeign blocks next to the column are not on the list of #veldar:undercut_nearby (air, fluids, logs,
 * leaves, flowers, saplings, what trees replace, natural ground, grass, ferns, vines, moss carpet, snow, dead bush,
 * mushrooms, sugar cane, lily pads, seagrass).</li>
 * </ul>
 * Reads only, nothing changes. The scan stays within a few blocks of the block the player just broke, so it reads the chunks he
 * stands in (a read of a chunk that is not loaded would load it). Server thread only.
 */
public final class TreeScan {
	public static final TagKey<Block> NATURAL_GROUND = TagKey.create(Registries.BLOCK, Veldar.id("natural_ground"));
	public static final TagKey<Block> NEARBY = TagKey.create(Registries.BLOCK, Veldar.id("undercut_nearby"));

	/** The column that qualified: the bottom log, its block and how many logs stand in it. */
	public record Trunk(BlockPos base, Block log, int length) {
	}

	private TreeScan() {
	}

	// A log of #minecraft:logs standing upright that nobody stripped
	public static boolean naturalLog(BlockState state) {
		if (!state.is(BlockTags.LOGS) || !state.hasProperty(RotatedPillarBlock.AXIS) || state.getValue(RotatedPillarBlock.AXIS) != Direction.Axis.Y) return false;
		return !BuiltInRegistries.BLOCK.getKey(state.getBlock()).getPath().startsWith("stripped_");
	}

	// Leaves the world grew: the ones a player placed carry persistent
	public static boolean naturalLeaves(BlockState state) {
		return state.is(BlockTags.LEAVES) && state.hasProperty(BlockStateProperties.PERSISTENT) && !state.getValue(BlockStateProperties.PERSISTENT);
	}

	// A cell a falling log may take: air or a plant that is replaced, never a fluid, never a block with an entity
	static boolean free(BlockState state) {
		if (!state.getFluidState().isEmpty() || state.hasBlockEntity()) return false;
		return state.isAir() || state.canBeReplaced();
	}

	private static boolean allowedNearby(BlockState state) {
		return state.isAir() || !state.getFluidState().isEmpty() || state.is(NEARBY);
	}

	/** The trunk standing on the broken block, or null when the block is no tree of the Подруб. */
	public static @Nullable Trunk scan(ServerLevel level, BlockPos base, UndercutRules rules) {
		BlockState bottom = level.getBlockState(base);
		if (!naturalLog(bottom) || !level.getBlockState(base.below()).is(NATURAL_GROUND)) return null;
		// A log a player set himself (the ring of placed blocks, 0.2.10) is no tree the world grew
		if (PlacedBlocks.contains(level, base)) return null;
		Block log = bottom.getBlock();
		int length = 1;
		while (length <= rules.maxLogs()) {
			BlockState above = level.getBlockState(base.above(length));
			if (!above.is(log) || !above.hasProperty(RotatedPillarBlock.AXIS) || above.getValue(RotatedPillarBlock.AXIS) != Direction.Axis.Y) break;
			if (PlacedBlocks.contains(level, base.above(length))) return null;
			length++;
		}
		if (length < rules.minHeight() || length > rules.maxLogs()) return null;
		BlockPos.MutableBlockPos cursor = new BlockPos.MutableBlockPos();
		// One block round the column, a block under it and a block over it: no other log, and few foreign blocks
		int foreign = 0;
		for (int dy = -1; dy <= length; dy++) {
			for (int dx = -1; dx <= 1; dx++) {
				for (int dz = -1; dz <= 1; dz++) {
					if (dx == 0 && dz == 0 && dy >= 0 && dy < length) continue;
					BlockState state = level.getBlockState(cursor.set(base.getX() + dx, base.getY() + dy, base.getZ() + dz));
					if (state.is(BlockTags.LOGS)) return null;
					if (!allowedNearby(state) && ++foreign > rules.maxForeign()) return null;
				}
			}
		}
		// The crown: natural leaves within leafRadius of the column
		int radius = rules.leafRadius();
		int leaves = 0;
		for (int dy = -radius; dy < length + radius && leaves < rules.minLeaves(); dy++) {
			for (int dx = -radius; dx <= radius && leaves < rules.minLeaves(); dx++) {
				for (int dz = -radius; dz <= radius; dz++) {
					if (naturalLeaves(level.getBlockState(cursor.set(base.getX() + dx, base.getY() + dy, base.getZ() + dz))) && ++leaves >= rules.minLeaves()) break;
				}
			}
		}
		return leaves >= rules.minLeaves() ? new Trunk(base.immutable(), log, length) : null;
	}
}
