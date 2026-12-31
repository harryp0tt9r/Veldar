package dev.veldar.shrine;

import java.util.Set;

import dev.veldar.Veldar;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Prediction;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.block.BaseEntityBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.material.PushReaction;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;
import net.minecraft.world.phys.BlockHitResult;
import org.jspecify.annotations.Nullable;

final class ShrineVault extends BaseEntityBlock {
	private static final Identifier ID = Veldar.id("shrine_vault");
	static final Block BLOCK = Registry.register(BuiltInRegistries.BLOCK, ID, new ShrineVault(
		Properties.of().setId(ResourceKey.create(Registries.BLOCK, ID))
			.strength(-1, 3_600_000).pushReaction(PushReaction.IMMOVEABLE).noLootTable()
			.lightLevel(state -> state.getValue(BlockStateProperties.OPEN) ? 0 : 6)));
	private static final BlockEntityType<Vault> ENTITY = Registry.register(BuiltInRegistries.BLOCK_ENTITY_TYPE,
		ID, new BlockEntityType<>(Vault::new, Set.of(BLOCK)));

	private ShrineVault(Properties properties) {
		super(properties);
		registerDefaultState(defaultBlockState().setValue(BlockStateProperties.OPEN, false));
	}

	static void init() {
	}

	static void place(WorldGenLevel level, BlockPos pos, Identifier master, boolean spent) {
		level.setBlock(pos, BLOCK.defaultBlockState().setValue(BlockStateProperties.OPEN, spent),
			Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE);
		if (level.getBlockEntity(pos) instanceof Vault vault) {
			vault.master = master;
			vault.setChanged();
		}
	}

	@Override
	protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
		builder.add(BlockStateProperties.OPEN);
	}

	@Override
	protected RenderShape getRenderShape(BlockState state) {
		return RenderShape.MODEL;
	}

	@Override
	public BlockEntity newBlockEntity(BlockPos pos, BlockState state) {
		return new Vault(pos, state);
	}

	@Override
	protected InteractionResult useItemOn(ItemStack held, BlockState state, Level level, BlockPos pos, Player player,
			InteractionHand hand, BlockHitResult hit) {
		if (player.isSpectator()) return InteractionResult.PASS;
		return player instanceof ServerPlayer serverPlayer ? redeem(serverPlayer, pos, hand) : InteractionResult.SUCCESS;
	}

	@Override
	protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos, Player player, BlockHitResult hit) {
		return useItemOn(ItemStack.EMPTY, state, level, pos, player, InteractionHand.MAIN_HAND, hit);
	}

	static InteractionResult redeem(ServerPlayer player, BlockPos pos, InteractionHand hand) {
		var level = player.level();
		var state = level.getBlockState(pos);
		var held = player.getItemInHand(hand);
		if (!(level.getBlockEntity(pos) instanceof Vault vault) || state.getValue(BlockStateProperties.OPEN)
				|| vault.master == null || !held.is(MasterKey.ITEM) || !vault.master.equals(held.get(MasterImprint.MASTER))) {
			ShrineTrials.waitCue(player);
			return InteractionResult.FAIL;
		}
		var imprint = MasterImprint.create(vault.master);
		if (!level.setBlockAndUpdate(pos, state.setValue(BlockStateProperties.OPEN, true))) return InteractionResult.FAIL;
		held.shrink(1);
		if (held.isEmpty()) player.setItemInHand(hand, imprint);
		else player.getInventory().placeItemBackInInventory(imprint, Prediction.SERVER_ONLY);
		ShrineTrials.rewardCue(player);
		return InteractionResult.SUCCESS;
	}

	static final class Vault extends BlockEntity {
		private @Nullable Identifier master;

		private Vault(BlockPos pos, BlockState state) {
			super(ENTITY, pos, state);
		}

		@Nullable Identifier master() {
			return master;
		}

		@Override
		protected void loadAdditional(ValueInput input) {
			super.loadAdditional(input);
			master = input.read("master", Identifier.CODEC).orElse(null);
		}

		@Override
		protected void saveAdditional(ValueOutput output) {
			super.saveAdditional(output);
			if (master != null) output.store("master", Identifier.CODEC, master);
		}
	}
}
