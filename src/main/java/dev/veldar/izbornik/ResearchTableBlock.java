package dev.veldar.izbornik;

import java.util.Map;

import org.jspecify.annotations.Nullable;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.StringRepresentable;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.MenuProvider;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Mirror;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.EnumProperty;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;

public final class ResearchTableBlock extends Block {
	public enum Part implements StringRepresentable {
		LEGACY("legacy"), LEFT("left"), RIGHT("right");

		private final String name;

		Part(String name) {
			this.name = name;
		}

		@Override
		public String getSerializedName() {
			return name;
		}

		Part opposite() {
			return switch (this) {
				case LEFT -> RIGHT;
				case RIGHT -> LEFT;
				case LEGACY -> LEGACY;
			};
		}
	}

	private static final EnumProperty<Direction> FACING = BlockStateProperties.HORIZONTAL_FACING;
	private static final EnumProperty<Part> PART = EnumProperty.create("part", Part.class);
	private static final VoxelShape LEGACY_SHAPE = Shapes.or(
		box(0, 10, 0, 16, 13, 16),
		box(1, 0, 1, 4, 10, 4), box(12, 0, 1, 15, 10, 4),
		box(1, 0, 12, 4, 10, 15), box(12, 0, 12, 15, 10, 15),
		box(3, 13, 4, 13, 15, 12));
	private static final Map<Direction, VoxelShape> LEFT_SHAPES = Shapes.rotateHorizontal(Shapes.or(
		box(0, 9, 1, 16, 13, 15), box(1, 0, 2, 4, 9, 5), box(1, 0, 11, 4, 9, 14),
		box(4, 3, 12, 16, 5, 13)));
	private static final Map<Direction, VoxelShape> RIGHT_SHAPES = Shapes.rotateHorizontal(Shapes.or(
		box(0, 9, 1, 16, 13, 15), box(12, 0, 2, 15, 9, 5), box(12, 0, 11, 15, 9, 14),
		box(0, 3, 12, 12, 5, 13), box(10.5, 13, 10, 14.5, 15.5, 13.5)));

	ResearchTableBlock(Properties properties) {
		super(properties);
		// Previously serialized states lack these properties and retain a usable standalone desk.
		registerDefaultState(defaultBlockState().setValue(FACING, Direction.NORTH).setValue(PART, Part.LEGACY));
	}

	public static BlockState state(Direction facing, Part part) {
		return Izbornik.TABLE.defaultBlockState().setValue(FACING, facing).setValue(PART, part);
	}

	@Override
	protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
		builder.add(FACING, PART);
	}

	@Override
	public @Nullable BlockState getStateForPlacement(BlockPlaceContext context) {
		Direction facing = context.getHorizontalDirection().getOpposite();
		BlockPos right = context.getClickedPos().relative(facing.getClockWise());
		Level level = context.getLevel();
		if (!level.getWorldBorder().isWithinBounds(right) || !level.getBlockState(right).canBeReplaced(context)
				|| !level.isUnobstructed(state(facing, Part.RIGHT), right, context.getPlayer() == null ? CollisionContext.empty() : CollisionContext.of(context.getPlayer()))) {
			return null;
		}
		return state(facing, Part.LEFT);
	}

	@Override
	public void setPlacedBy(Level level, BlockPos pos, BlockState state, @Nullable LivingEntity placer, ItemStack stack) {
		if (level instanceof ServerLevel && state.getValue(PART) == Part.LEFT) {
			level.setBlockAndUpdate(counterpart(state, pos), state.setValue(PART, Part.RIGHT));
		}
	}

	private static BlockPos counterpart(BlockState state, BlockPos pos) {
		Direction clockwise = state.getValue(FACING).getClockWise();
		return pos.relative(state.getValue(PART) == Part.LEFT ? clockwise : clockwise.getOpposite());
	}

	@Override
	protected void affectNeighborsAfterRemoval(BlockState state, ServerLevel level, BlockPos pos, boolean moved) {
		super.affectNeighborsAfterRemoval(state, level, pos, moved);
		Part part = state.getValue(PART);
		if (part == Part.LEGACY || level.getBlockState(pos).is(this)) return;
		BlockPos otherPos = counterpart(state, pos);
		BlockState otherState = level.getBlockState(otherPos);
		if (otherState.is(this) && otherState.getValue(PART) == part.opposite()
				&& otherState.getValue(FACING) == state.getValue(FACING)) {
			// The initiating block break owns the loot, regardless of which side was hit.
			level.removeBlock(otherPos, moved);
		}
	}

	static boolean intact(BlockGetter level, BlockPos pos) {
		BlockState state = level.getBlockState(pos);
		if (!state.is(Izbornik.TABLE)) return false;
		Part part = state.getValue(PART);
		if (part == Part.LEGACY) return true;
		BlockState other = level.getBlockState(counterpart(state, pos));
		return other.is(Izbornik.TABLE) && other.getValue(PART) == part.opposite()
			&& other.getValue(FACING) == state.getValue(FACING);
	}

	@Override
	protected BlockState rotate(BlockState state, Rotation rotation) {
		return state.setValue(FACING, rotation.rotate(state.getValue(FACING)));
	}

	@Override
	protected BlockState mirror(BlockState state, Mirror mirror) {
		if (mirror == Mirror.NONE) return state;
		return state.setValue(FACING, mirror.mirror(state.getValue(FACING)))
			.setValue(PART, state.getValue(PART).opposite());
	}

	@Override
	protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
		return switch (state.getValue(PART)) {
			case LEGACY -> LEGACY_SHAPE;
			case LEFT -> LEFT_SHAPES.get(state.getValue(FACING));
			case RIGHT -> RIGHT_SHAPES.get(state.getValue(FACING));
		};
	}

	@Override
	protected MenuProvider getMenuProvider(BlockState state, Level level, BlockPos pos) {
		return Izbornik.menu(Component.translatable("block.veldar.research_table"), pos,
			(id, inventory, player) -> new ResearchTableMenu(id, inventory, pos));
	}

	@Override
	protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos, Player player, BlockHitResult hit) {
		if (player instanceof ServerPlayer actor) actor.openMenu(getMenuProvider(state, level, pos));
		return InteractionResult.SUCCESS;
	}
}
