package dev.veldar.crafting;

import org.jspecify.annotations.Nullable;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.RandomSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.BaseEntityBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityTicker;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.level.block.state.properties.EnumProperty;
import net.minecraft.world.level.redstone.Orientation;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;

public final class CrystalChargerBlock extends BaseEntityBlock {
	public static final BooleanProperty LIT = BlockStateProperties.LIT;
	public static final EnumProperty<DoubleBlockHalf> HALF = BlockStateProperties.DOUBLE_BLOCK_HALF;
	private static final VoxelShape LOWER_SHAPE = Shapes.or(
		Block.box(0.75, 0, 0.75, 15.25, 2.5, 15.25),
		Block.box(1.5, 2.5, 1.5, 14.5, 5.5, 14.5),
		Block.box(3.75, 5.5, 3.75, 12.25, 16, 12.25)
	);
	private static final VoxelShape UPPER_SHAPE = Shapes.or(
		Block.box(3.75, 0, 3.75, 12.25, 10.5, 12.25),
		Block.box(1.5, 10.5, 1.5, 14.5, 16, 14.5)
	);

	public CrystalChargerBlock(Properties properties) {
		super(properties);
		registerDefaultState(defaultBlockState().setValue(LIT, false).setValue(HALF, DoubleBlockHalf.LOWER));
	}

	@Override
	protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
		builder.add(LIT, HALF);
	}

	@Override
	protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
		return state.getValue(HALF) == DoubleBlockHalf.LOWER ? LOWER_SHAPE : UPPER_SHAPE;
	}

	@Override
	protected RenderShape getRenderShape(BlockState state) {
		return RenderShape.MODEL;
	}

	@Override
	public @Nullable BlockState getStateForPlacement(BlockPlaceContext context) {
		Level level = context.getLevel();
		BlockPos above = context.getClickedPos().above();
		if (level.isOutsideBuildHeight(above) || !level.getBlockState(above).canBeReplaced(context)) return null;
		return defaultBlockState();
	}

	@Override
	public void setPlacedBy(Level level, BlockPos pos, BlockState state, @Nullable LivingEntity placer, ItemStack stack) {
		if (level instanceof ServerLevel) {
			level.setBlockAndUpdate(pos.above(), state.setValue(HALF, DoubleBlockHalf.UPPER));
		}
	}

	@Override
	public @Nullable BlockEntity newBlockEntity(BlockPos pos, BlockState state) {
		return state.getValue(HALF) == DoubleBlockHalf.LOWER ? new CrystalChargerBlockEntity(pos, state) : null;
	}

	@Override
	public <T extends BlockEntity> @Nullable BlockEntityTicker<T> getTicker(Level level, BlockState state, BlockEntityType<T> type) {
		if (!(level instanceof ServerLevel) || state.getValue(HALF) != DoubleBlockHalf.LOWER) return null;
		return createTickerHelper(type, CraftingStations.CHARGER_ENTITY, (world, pos, current, charger) -> charger.tick());
	}

	static void completeLegacyCharger(ServerLevel level, BlockPos pos, BlockState lower) {
		BlockPos above = pos.above();
		if (!level.isOutsideBuildHeight(above) && level.getBlockState(above).isAir()) {
			level.setBlockAndUpdate(above, lower.setValue(HALF, DoubleBlockHalf.UPPER));
		}
	}

	@Override
	protected void neighborChanged(BlockState state, Level level, BlockPos pos, Block block,
			@Nullable Orientation orientation, boolean moved) {
		super.neighborChanged(state, level, pos, block, orientation, moved);
		if (level instanceof ServerLevel && state.getValue(HALF) == DoubleBlockHalf.LOWER
				&& level.getBlockState(pos.above()).isAir() && !level.isOutsideBuildHeight(pos.above())) {
			level.scheduleTick(pos, this, 1);
		}
	}

	@Override
	protected void tick(BlockState state, ServerLevel level, BlockPos pos, RandomSource random) {
		if (state.getValue(HALF) == DoubleBlockHalf.LOWER) completeLegacyCharger(level, pos, state);
	}

	@Override
	protected void affectNeighborsAfterRemoval(BlockState state, ServerLevel level, BlockPos pos, boolean moved) {
		super.affectNeighborsAfterRemoval(state, level, pos, moved);
		if (level.getBlockState(pos).is(this)) return;
		boolean lower = state.getValue(HALF) == DoubleBlockHalf.LOWER;
		BlockPos counterpart = lower ? pos.above() : pos.below();
		DoubleBlockHalf otherHalf = lower ? DoubleBlockHalf.UPPER : DoubleBlockHalf.LOWER;
		// The initiating break owns the block drop. Removing the other half still releases its stored crystal.
		if (isHalf(level.getBlockState(counterpart), otherHalf)) level.removeBlock(counterpart, false);
	}

	private boolean isHalf(BlockState state, DoubleBlockHalf half) {
		return state.is(this) && state.getValue(HALF) == half;
	}

	private static BlockPos basePos(BlockState state, BlockPos pos) {
		return state.getValue(HALF) == DoubleBlockHalf.UPPER ? pos.below() : pos;
	}

	@Override
	protected InteractionResult useItemOn(ItemStack stack, BlockState state, Level level, BlockPos pos, Player player,
			InteractionHand hand, BlockHitResult hit) {
		if (stack.isEmpty()) return InteractionResult.TRY_WITH_EMPTY_HAND;
		if (!stack.is(CrystalChargerBlockEntity.CHARGEABLE) || player.isSpectator()) return InteractionResult.PASS;
		if (level.isClientSide()) return InteractionResult.SUCCESS;
		if (!(player instanceof ServerPlayer actor) || !(level.getBlockEntity(basePos(state, pos)) instanceof CrystalChargerBlockEntity charger)) {
			return InteractionResult.FAIL;
		}
		if (charger.insert(actor, stack)) return InteractionResult.SUCCESS;
		return InteractionResult.FAIL;
	}

	@Override
	protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos, Player player, BlockHitResult hit) {
		if (!player.getMainHandItem().isEmpty() || player.isSpectator()) return InteractionResult.PASS;
		if (level.isClientSide()) return InteractionResult.SUCCESS;
		if (!(player instanceof ServerPlayer actor) || !(level.getBlockEntity(basePos(state, pos)) instanceof CrystalChargerBlockEntity charger)) {
			return InteractionResult.FAIL;
		}
		ItemStack taken = charger.take();
		if (taken.isEmpty()) return InteractionResult.PASS;
		actor.setItemInHand(InteractionHand.MAIN_HAND, taken);
		return InteractionResult.SUCCESS;
	}
}
