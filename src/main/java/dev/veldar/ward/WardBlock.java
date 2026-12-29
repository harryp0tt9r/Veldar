package dev.veldar.ward;

import org.jspecify.annotations.Nullable;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.StringRepresentable;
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
import net.minecraft.world.level.block.state.properties.EnumProperty;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;

public final class WardBlock extends BaseEntityBlock {
	public enum Part implements StringRepresentable {
		BASE("base", 0, Shapes.or(box(1, 0, 1, 15, 4, 15), box(3, 4, 3, 13, 16, 13))),
		MIDDLE("middle", 1, Shapes.or(box(3, 0, 3, 13, 14, 13), box(2, 14, 2, 14, 16, 14))),
		EYE("eye", 2, Shapes.or(box(2, 0, 2, 14, 3, 14), box(0, 3, 6, 16, 16, 10), box(4, 5, 4, 12, 13, 12)));

		private final String name;
		final int height;
		private final VoxelShape shape;

		Part(String name, int height, VoxelShape shape) {
			this.name = name;
			this.height = height;
			this.shape = shape;
		}

		@Override
		public String getSerializedName() {
			return name;
		}

		BlockPos at(BlockPos base) {
			return base.above(height);
		}
	}

	public static final EnumProperty<Part> PART = EnumProperty.create("part", Part.class);
	private static final Part[] UPPER_PARTS = {Part.MIDDLE, Part.EYE};

	public WardBlock(Properties properties) {
		super(properties);
		registerDefaultState(defaultBlockState().setValue(PART, Part.BASE));
	}

	@Override
	protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
		builder.add(PART);
	}

	@Override
	protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
		return state.getValue(PART).shape;
	}

	@Override
	protected RenderShape getRenderShape(BlockState state) {
		return RenderShape.MODEL;
	}

	@Override
	public @Nullable BlockState getStateForPlacement(BlockPlaceContext context) {
		var level = context.getLevel();
		var base = context.getClickedPos();
		for (Part part : UPPER_PARTS) {
			BlockPos pos = part.at(base);
			if (level.isOutsideBuildHeight(pos) || !level.getBlockState(pos).canBeReplaced(context)
					|| !level.isUnobstructed(defaultBlockState().setValue(PART, part), pos, CollisionContext.empty())) return null;
		}
		return defaultBlockState();
	}

	@Override
	public @Nullable BlockEntity newBlockEntity(BlockPos pos, BlockState state) {
		return state.getValue(PART) == Part.BASE ? new WardBlockEntity(pos, state) : null;
	}

	@Override
	public <T extends BlockEntity> @Nullable BlockEntityTicker<T> getTicker(Level level, BlockState state, BlockEntityType<T> type) {
		if (!(level instanceof ServerLevel server) || state.getValue(PART) != Part.BASE) return null;
		return createTickerHelper(type, Ward.ENTITY, (world, pos, current, ward) -> ward.tick(server));
	}

	@Override
	public void setPlacedBy(Level level, BlockPos pos, BlockState state, @Nullable LivingEntity placer, ItemStack stack) {
		if (!(level instanceof ServerLevel)) return;
		level.setBlockAndUpdate(Part.MIDDLE.at(pos), state.setValue(PART, Part.MIDDLE));
		level.setBlockAndUpdate(Part.EYE.at(pos), state.setValue(PART, Part.EYE));
		if (level.getBlockEntity(pos) instanceof WardBlockEntity ward) {
			ward.initializePlacement(placer instanceof ServerPlayer player ? player.getUUID() : null);
		}
	}

	@Override
	protected void affectNeighborsAfterRemoval(BlockState state, ServerLevel level, BlockPos pos, boolean moved) {
		super.affectNeighborsAfterRemoval(state, level, pos, moved);
		if (level.getBlockState(pos).is(this)) return;
		Part removed = state.getValue(PART);
		BlockPos base = pos.below(removed.height);
		// The initial break owns the Ward item drop. Removing the base releases its inventory once.
		for (Part part : Part.values()) {
			if (part == removed) continue;
			BlockPos otherPos = part.at(base);
			if (isPart(level.getBlockState(otherPos), part)) level.removeBlock(otherPos, false);
		}
	}

	static boolean isPart(BlockState state, Part part) {
		return state.getBlock() instanceof WardBlock && state.getValue(PART) == part;
	}

	@Override
	protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos, Player player, BlockHitResult hit) {
		if (player.isSpectator()) return InteractionResult.PASS;
		var base = pos.below(state.getValue(PART).height);
		if (player instanceof ServerPlayer serverPlayer && level.getBlockEntity(base) instanceof WardBlockEntity ward) {
			serverPlayer.openMenu(ward);
		}
		return InteractionResult.SUCCESS;
	}
}
