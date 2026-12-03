/*
 * Part of veldar-graves, a fork of Universal Graves 3.13.0+26.3 by Patbox (LGPL-3.0-only).
 * Veldar addition, 2026-10-26: replaces upstream's position search. See NOTICE and CHANGES.md.
 */
package eu.pb4.graves.other;

import eu.pb4.graves.GraveSettings;
import eu.pb4.graves.GravesMod;
import eu.pb4.graves.event.GraveValidPosCheckEvent;
import eu.pb4.graves.grave.Grave;
import eu.pb4.graves.grave.GraveManager;
import eu.pb4.graves.registry.GravesRegistry;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.FluidTags;
import net.minecraft.tags.TagKey;
import net.minecraft.util.Mth;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.border.WorldBorder;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static eu.pb4.graves.GravesMod.id;

/**
 * Where a 2-block column goes. The ladder never drops and never shifts at random:
 * air under the death cell = the first floor below; water = at the spot; lava = the first fitting column above the
 * surface (never beyond a roof), then the nearest shore; a solid cell = the nearest fitting column within the radius,
 * then the wider radius; then the player's last ground; then a forced placement at the clamped cell. Nothing loads a chunk.
 */
public final class GravePlacement {
    public static final TagKey<Block> REPLACEABLE_TAG = TagKey.create(Registries.BLOCK, id("replaceable"));
    public static final TagKey<Block> UNREPLACEABLE_TAG = TagKey.create(Registries.BLOCK, id("unreplaceable"));

    private static final Map<Integer, List<int[]>> OFFSETS = new HashMap<>();

    private GravePlacement() {
    }

    /** The lower cell of the column; forced when nothing fitted and a block was replaced. */
    public record Spot(BlockPos pos, boolean forced) {
    }

    public static Spot find(ServerLevel level, BlockPos death, @Nullable BlockPos lastGround) {
        return find(level, death, lastGround, null);
    }

    /** own: the record being re-placed (its own halves do not block its column). */
    public static Spot find(ServerLevel level, BlockPos death, @Nullable BlockPos lastGround, @Nullable Grave own) {
        BlockPos origin = clamp(level, death);

        if (level.hasChunkAt(origin) && level.getFluidState(origin).is(FluidTags.LAVA)) {
            // Up through the lava and the open air above it. A roof ends the climb: the shore search below takes over,
            // so the obelisk never lands above a ceiling (the Nether roof included).
            for (int y = origin.getY(); y <= level.getMaxY() - 1; y++) {
                BlockPos cell = origin.atY(y);
                if (fits(level, cell, own)) {
                    return new Spot(cell, false);
                }
                if (!level.getFluidState(cell).is(FluidTags.LAVA) && !cellFree(level, cell, own)) {
                    break;
                }
            }
        } else if (fits(level, origin, own)) {
            if (level.getBlockState(origin).isAir()) {
                BlockPos settled = settle(level, origin, own);
                if (settled != null) {
                    return new Spot(settled, false);
                }
                // air all the way down to the bottom of the world
                return fallback(level, origin, lastGround, own);
            }
            return new Spot(origin, false);
        }

        BlockPos near = nearest(level, origin, GraveSettings.placement.maxPlacementDistance, own);
        if (near == null) {
            near = nearest(level, origin, GraveSettings.placement.widenedPlacementDistance, own);
        }
        if (near != null) {
            return new Spot(near, false);
        }
        return fallback(level, origin, lastGround, own);
    }

    private static Spot fallback(ServerLevel level, BlockPos origin, @Nullable BlockPos lastGround, @Nullable Grave own) {
        if (lastGround != null) {
            BlockPos ground = clamp(level, lastGround);
            if (fits(level, ground, own)) {
                return new Spot(ground, false);
            }
            BlockPos near = nearest(level, ground, GraveSettings.placement.maxPlacementDistance, own);
            if (near != null) {
                return new Spot(near, false);
            }
        }
        return force(level, origin);
    }

    /** Down through air to the first floor. Null when there is none (the void). A floor of water takes the column into the water. */
    @Nullable
    private static BlockPos settle(ServerLevel level, BlockPos origin, @Nullable Grave own) {
        BlockPos cur = origin;
        while (true) {
            BlockPos below = cur.below();
            if (below.getY() < level.getMinY()) {
                return null;
            }
            if (!level.hasChunkAt(below)) {
                return cur;
            }
            BlockState state = level.getBlockState(below);
            if (state.isAir()) {
                cur = below;
                continue;
            }
            if (level.getFluidState(below).is(FluidTags.WATER) && fits(level, below, own)) {
                return below;
            }
            return cur;
        }
    }

    /** Does a 2-high column with this lower cell fit: both cells free, in the border and under the build height. */
    public static boolean fits(ServerLevel level, BlockPos lower, @Nullable Grave own) {
        if (lower.getY() < level.getMinY() || lower.getY() + 1 > level.getMaxY()) {
            return false;
        }
        WorldBorder border = level.getWorldBorder();
        if (!border.isWithinBounds(lower)) {
            return false;
        }
        if (!cellFree(level, lower, own) || !cellFree(level, lower.above(), own)) {
            return false;
        }
        return GraveValidPosCheckEvent.EVENT.invoker().isValid(level, lower);
    }

    private static boolean cellFree(ServerLevel level, BlockPos pos, @Nullable Grave own) {
        if (!level.hasChunkAt(pos)) {
            return false;
        }
        BlockState state = level.getBlockState(pos);
        if (state.is(GravesRegistry.GRAVE_BLOCK)) {
            // only the record's own column may be reused, never another record's
            GraveManager manager = GraveManager.INSTANCE;
            return own != null && manager != null && manager.getAtCell(level.dimension().identifier(), pos) == own;
        }
        if (state.hasBlockEntity() || state.is(UNREPLACEABLE_TAG)) {
            return false;
        }
        if (level.getFluidState(pos).is(FluidTags.LAVA)) {
            return false;
        }
        return state.isAir() || state.is(REPLACEABLE_TAG);
    }

    @Nullable
    private static BlockPos nearest(ServerLevel level, BlockPos origin, int radius, @Nullable Grave own) {
        for (int[] offset : offsets(radius)) {
            BlockPos cand = origin.offset(offset[0], offset[1], offset[2]);
            if (fits(level, cand, own)) {
                return cand;
            }
        }
        return null;
    }

    private static List<int[]> offsets(int radius) {
        return OFFSETS.computeIfAbsent(radius, r -> {
            List<int[]> list = new ArrayList<>();
            for (int dx = -r; dx <= r; dx++) {
                for (int dy = -r; dy <= r; dy++) {
                    for (int dz = -r; dz <= r; dz++) {
                        list.add(new int[]{dx, dy, dz});
                    }
                }
            }
            list.sort(Comparator.<int[]>comparingInt(o -> o[0] * o[0] + o[1] * o[1] + o[2] * o[2])
                    .thenComparingInt(o -> Math.abs(o[1]))
                    .thenComparingInt(o -> o[1])
                    .thenComparingInt(o -> o[0])
                    .thenComparingInt(o -> o[2]));
            return list;
        });
    }

    /** The death position pulled into the world border and under the build height (the upper half needs the cell above). */
    public static BlockPos clamp(ServerLevel level, BlockPos pos) {
        int y = Mth.clamp(pos.getY(), level.getMinY(), level.getMaxY() - 1);
        if (GraveSettings.placement.moveInsideBorder) {
            WorldBorder border = level.getWorldBorder();
            return BlockPos.containing(
                    Mth.clamp(pos.getX(), border.getMinX() + 1, border.getMaxX() - 1), y,
                    Mth.clamp(pos.getZ(), border.getMinZ() + 1, border.getMaxZ() - 1));
        }
        return pos.atY(y);
    }

    /** Last resort: a plain block is replaced (lava included, not restored). Logged for the admins. */
    private static Spot force(ServerLevel level, BlockPos origin) {
        int maxLower = level.getMaxY() - 1;
        for (int step = 0; step <= level.getMaxY() - level.getMinY(); step++) {
            for (int dir = 0; dir < 2; dir++) {
                int y = dir == 0 ? origin.getY() + step : origin.getY() - step;
                if (y < level.getMinY() || y > maxLower) {
                    continue;
                }
                BlockPos cand = origin.atY(y);
                if (forceable(level, cand) && forceable(level, cand.above())) {
                    GravesMod.LOGGER.error("[Veldar Graves] no free column near {} in {}: replacing {} and {} by force",
                            origin.toShortString(), level.dimension().identifier(), level.getBlockState(cand), level.getBlockState(cand.above()));
                    return new Spot(cand, true);
                }
            }
        }
        GravesMod.LOGGER.error("[Veldar Graves] no replaceable column at all near {} in {}: forcing the clamped cell",
                origin.toShortString(), level.dimension().identifier());
        return new Spot(origin, true);
    }

    private static boolean forceable(ServerLevel level, BlockPos pos) {
        if (!level.hasChunkAt(pos)) {
            return false;
        }
        BlockState state = level.getBlockState(pos);
        return !state.hasBlockEntity() && !state.is(UNREPLACEABLE_TAG) && !state.is(Blocks.BEDROCK) && !state.is(GravesRegistry.GRAVE_BLOCK);
    }
}
