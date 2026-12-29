package dev.veldar.shrine;

import java.util.Set;

import org.jspecify.annotations.Nullable;

import dev.veldar.Veldar;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.block.BaseEntityBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityTicker;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;
import net.minecraft.world.phys.AABB;

final class ShrineShutter extends BaseEntityBlock {
	private static final Identifier ID = Veldar.id("shrine_shutter");
	private static final Block CONTROLLER = Registry.register(BuiltInRegistries.BLOCK, ID,
		new ShrineShutter(BlockBehaviour.Properties.ofFullCopy(Blocks.STONE)
			.setId(ResourceKey.create(Registries.BLOCK, ID)).strength(-1, 3_600_000)));
	private static final BlockEntityType<Controller> ENTITY = Registry.register(BuiltInRegistries.BLOCK_ENTITY_TYPE,
		ID, new BlockEntityType<>(Controller::new, Set.of(CONTROLLER)));

	private ShrineShutter(Properties properties) {
		super(properties);
	}

	static void init() {
	}

	static void place(WorldGenLevel level, BlockPos pos, ShrinePiece.Links links) {
		BlockState offState = level.getBlockState(links.port());
		level.setBlock(pos, CONTROLLER.defaultBlockState(), Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE);
		if (level.getBlockEntity(pos) instanceof Controller controller) {
			controller.links = links;
			controller.offState = offState;
			controller.setChanged();
		}
	}

	@Override
	protected RenderShape getRenderShape(BlockState state) {
		return RenderShape.MODEL;
	}

	@Override
	public BlockEntity newBlockEntity(BlockPos pos, BlockState state) {
		return new Controller(pos, state);
	}

	@Override
	public <T extends BlockEntity> @Nullable BlockEntityTicker<T> getTicker(Level level, BlockState state, BlockEntityType<T> type) {
		if (!(level instanceof ServerLevel serverLevel)) {
			return null;
		}
		return createTickerHelper(type, ENTITY, (world, pos, current, controller) -> controller.tick(serverLevel));
	}

	private static final class Controller extends BlockEntity {
		private ShrinePiece.@Nullable Links links;
		private BlockState offState = Blocks.STONE.defaultBlockState();
		private long readyAt;

		private Controller(BlockPos pos, BlockState state) {
			super(ENTITY, pos, state);
		}

		private void tick(ServerLevel level) {
			if (links == null || level.getGameTime() < readyAt
					|| !level.hasChunkAt(links.leverA()) || !level.hasChunkAt(links.leverB())
					|| !level.hasChunkAt(links.gate())) {
				return;
			}
			boolean open = level.getBlockState(links.port()).is(Blocks.REDSTONE_BLOCK);
			boolean requested = powered(level, links.leverA()) ^ powered(level, links.leverB());
			if (open == requested || (requested && !ShrineTrials.completed(level, links.starter()))) {
				return;
			}
			if (!requested && level.getPlayers(player -> !player.isSpectator()
					&& player.getBoundingBox().intersects(new AABB(links.gate()).inflate(2, 1, 2))).size() > 0) {
				return;
			}
			level.setBlock(links.port(), requested ? Blocks.REDSTONE_BLOCK.defaultBlockState() : offState, Block.UPDATE_ALL);
			readyAt = level.getGameTime() + 48;
			setChanged();
		}

		private static boolean powered(ServerLevel level, BlockPos pos) {
			BlockState state = level.getBlockState(pos);
			return state.is(Blocks.LEVER) && state.getValue(BlockStateProperties.POWERED);
		}

		@Override
		protected void loadAdditional(ValueInput input) {
			super.loadAdditional(input);
			links = input.read("Links", ShrinePiece.Links.CODEC).orElse(null);
			offState = input.read("Off", BlockState.CODEC).orElse(Blocks.STONE.defaultBlockState());
			readyAt = input.getLongOr("ReadyAt", 0);
		}

		@Override
		protected void saveAdditional(ValueOutput output) {
			super.saveAdditional(output);
			if (links != null) {
				output.store("Links", ShrinePiece.Links.CODEC, links);
			}
			output.store("Off", BlockState.CODEC, offState);
			output.putLong("ReadyAt", readyAt);
		}
	}
}
