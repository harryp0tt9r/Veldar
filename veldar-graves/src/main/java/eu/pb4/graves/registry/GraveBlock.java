/*
 * Part of veldar-graves, a fork of Universal Graves 3.13.0+26.3 by Patbox (LGPL-3.0-only).
 * Modified by Veldar, 2026-10-26. See NOTICE and CHANGES.md.
 */
package eu.pb4.graves.registry;

import eu.pb4.graves.GravesMod;
import eu.pb4.graves.grave.Grave;
import eu.pb4.graves.grave.GraveManager;
import eu.pb4.graves.other.Location;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.EntityBlock;
import net.minecraft.world.level.block.SimpleWaterloggedBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.level.block.state.properties.EnumProperty;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.level.material.Fluid;
import net.minecraft.world.level.material.Fluids;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;
import net.minecraft.world.phys.BlockHitResult;
import org.jetbrains.annotations.Nullable;

import java.util.HashSet;
import java.util.Set;

/**
 * The obelisk: two blocks high. The lower half holds the block entity (the record id and the display fields); the upper
 * half forwards every use to it. The stacks live in the record (GraveManager), never in the block.
 */
public class GraveBlock extends Block implements EntityBlock, SimpleWaterloggedBlock {
    public static final EnumProperty<DoubleBlockHalf> HALF = BlockStateProperties.DOUBLE_BLOCK_HALF;
    public static final EnumProperty<GraveAppearance> APPEARANCE = EnumProperty.create("appearance", GraveAppearance.class);
    public static final BooleanProperty WATERLOGGED = BlockStateProperties.WATERLOGGED;

    // All appearances use the same collision for the two halves. The crown extension is decorative and lives entirely on the client.
    private static final VoxelShape LOWER_SHAPE = Shapes.or(Block.box(0, 0, 0, 16, 2, 16),
            Block.box(1, 2, 1, 15, 3, 15), Block.box(2, 3, 2, 14, 16, 14));
    private static final VoxelShape UPPER_SHAPE = Shapes.or(Block.box(2, 0, 2, 14, 11, 14),
            Block.box(1, 11, 1, 15, 13, 15), Block.box(2, 13, 2, 14, 14, 14),
            Block.box(2, 14, 2, 5, 16, 5), Block.box(11, 14, 2, 14, 16, 5),
            Block.box(2, 14, 11, 5, 16, 14), Block.box(11, 14, 11, 14, 16, 14));

    public GraveBlock(Properties settings) {
        super(settings);
        this.registerDefaultState(this.getStateDefinition().any().setValue(HALF, DoubleBlockHalf.LOWER).setValue(WATERLOGGED, false)
                .setValue(APPEARANCE, GraveAppearance.BASE));
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(HALF, WATERLOGGED, APPEARANCE);
    }

    @Override
    protected VoxelShape getShape(BlockState state, BlockGetter world, BlockPos pos, CollisionContext context) {
        return state.getValue(HALF) == DoubleBlockHalf.UPPER ? UPPER_SHAPE : LOWER_SHAPE;
    }

    @Override
    public boolean canBeReplaced(BlockState state, BlockPlaceContext context) {
        return false;
    }

    @Override
    public boolean canPlaceLiquid(@Nullable LivingEntity user, BlockGetter world, BlockPos pos, BlockState state, Fluid fluid) {
        return false;
    }

    @Override
    public ItemStack pickupBlock(@Nullable LivingEntity user, LevelAccessor world, BlockPos pos, BlockState state) {
        return ItemStack.EMPTY;
    }

    @Override
    public FluidState getFluidState(BlockState state) {
        return state.getValue(WATERLOGGED) ? Fluids.WATER.getSource(false) : super.getFluidState(state);
    }

    /** The lower cell of the column this half belongs to. */
    public static BlockPos lowerPos(BlockState state, BlockPos pos) {
        return state.getValue(HALF) == DoubleBlockHalf.UPPER ? pos.below() : pos;
    }

    @Nullable
    public static Grave graveAt(Level world, BlockState state, BlockPos pos) {
        BlockPos lower = lowerPos(state, pos);
        if (world.getBlockEntity(lower) instanceof GraveBlockEntity entity) {
            return entity.getGrave();
        }
        GraveManager manager = GraveManager.INSTANCE;
        return manager != null ? manager.getByLocation(world, lower) : null;
    }

    @Override
    public float getDestroyProgress(BlockState state, Player player, BlockGetter world, BlockPos pos) {
        // a live obelisk is never broken by a player; the record decides when it goes
        if (world instanceof Level level && graveAt(level, state, pos) == null) {
            return super.getDestroyProgress(state, player, world, pos);
        }
        return -1;
    }

    /**
     * The use gestures (both halves): the owner sneaking restores everything into its slots, the owner's plain use and
     * everyone else get the take-only view. Called from the UseBlockCallback seam first (it fires before vanilla's
     * hand and sneak checks); this is the net for any other path.
     */
    public static InteractionResult use(Player playerTemp, Level world, BlockPos pos, BlockState state) {
        if (!(playerTemp instanceof ServerPlayer player)) {
            return InteractionResult.SUCCESS;
        }
        if (player.isSpectator()) {
            return InteractionResult.PASS;
        }
        Grave grave = graveAt(world, state, pos);
        if (grave == null) {
            reportMissingRecord(world, lowerPos(state, pos));
            return InteractionResult.SUCCESS_SERVER;
        }
        try {
            if (grave.isOwner(player) && player.isShiftKeyDown()) {
                grave.quickEquip(player);
            } else {
                grave.openUi(player);
            }
        } catch (Exception e) {
            GravesMod.LOGGER.error("Exception occurred while using obelisk {}!", grave.getId(), e);
        }
        return InteractionResult.SUCCESS_SERVER;
    }

    /** Columns already reported as having no record, so the log has one line per column. */
    private static final Set<Location> REPORTED = new HashSet<>();

    /**
     * A block with no record (a lost graves.dat, an orphan half) is kept for an admin and does nothing: log it once per
     * column. Returns true the first time a column is reported.
     */
    public static boolean reportMissingRecord(Level world, BlockPos lower) {
        Location column = new Location(world.dimension().identifier(), lower.immutable());
        if (!REPORTED.add(column)) {
            return false;
        }
        GravesMod.LOGGER.warn("[Veldar Graves] the obelisk block at {} {} has no record: it stays untouched until an admin removes it",
                column.world(), lower.toShortString());
        return true;
    }

    @Override
    public InteractionResult useWithoutItem(BlockState state, Level world, BlockPos pos, Player player, BlockHitResult hit) {
        return use(player, world, pos, state);
    }

    @Nullable
    @Override
    public BlockEntity newBlockEntity(BlockPos pos, BlockState state) {
        return state.getValue(HALF) == DoubleBlockHalf.LOWER ? new GraveBlockEntity(pos, state) : null;
    }
}
