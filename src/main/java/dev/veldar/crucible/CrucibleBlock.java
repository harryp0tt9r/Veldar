package dev.veldar.crucible;

import org.jspecify.annotations.Nullable;

import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.BaseEntityBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityTicker;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;

import dev.veldar.Veldar;
import dev.veldar.VeldarPermissions;
import dev.veldar.chase.Adder;
import dev.veldar.crystal.CrystalKind;
import dev.veldar.protect.Protection;
import dev.veldar.item.VeldarItems;
import dev.veldar.master.MasterService;
import dev.veldar.rumble.WideDig;
import dev.veldar.rite.crucible.CrucibleRiteService;
import dev.veldar.rite.crucible.SmallCrucibleRecipe;
import dev.veldar.rite.crucible.SmallCrucibleRites;

public final class CrucibleBlock extends BaseEntityBlock {
	public CrucibleBlock(Properties properties) {
		super(properties.lightLevel(state -> CrucibleLighting.isLit(state) ? 11 : 0));
		registerDefaultState(defaultBlockState().setValue(CrucibleLighting.RITUAL_LIT, false));
	}

	@Override
	protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
		builder.add(CrucibleLighting.RITUAL_LIT);
	}

	@Override
	public BlockEntity newBlockEntity(BlockPos pos, BlockState state) {
		return new CrucibleBlockEntity(pos, state);
	}

	@Override
	public <T extends BlockEntity> @Nullable BlockEntityTicker<T> getTicker(Level level, BlockState state,
			BlockEntityType<T> type) {
		if (level.isClientSide()) return null;
		return createTickerHelper(type, CrucibleBlockEntities.CRUCIBLE,
			(serverLevel, pos, blockState, crucible) -> CrucibleRiteService.tick(crucible));
	}

	@Override
	protected net.minecraft.world.level.block.RenderShape getRenderShape(BlockState state) {
		return net.minecraft.world.level.block.RenderShape.MODEL;
	}

	@Override
	protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
		return CrucibleShapes.CRUCIBLE;
	}

	@Override
	protected InteractionResult useItemOn(ItemStack held, BlockState state, Level level, BlockPos pos, Player player,
			InteractionHand hand, BlockHitResult hit) {
		if (!(level.getBlockEntity(pos) instanceof CrucibleBlockEntity crucible)) return InteractionResult.PASS;
		if (!(level instanceof ServerLevel serverLevel)) return InteractionResult.SUCCESS;
		if (CrystalKind.isShard(held.getItem())) {
			if (Protection.needsKeeping(held)) return InteractionResult.FAIL;
			if (crucible.depositShards(player.getUUID(), held)) return InteractionResult.SUCCESS;
			player.sendSystemMessage(Component.translatable("veldar.crucible.claim"));
			return InteractionResult.FAIL;
		}
		boolean ordinary = SmallCrucibleRecipe.isOrdinary(crucible.getItem());
		if (player.isSecondaryUseActive() && held.isEmpty()) {
			if (ordinary || CrucibleRiteService.isClaimedBySmallRite(crucible)) {
				return SmallCrucibleRites.toggle((ServerPlayer) player, crucible) ? InteractionResult.SUCCESS : InteractionResult.FAIL;
			}
			if (!CrucibleRiteService.shiftCancel((ServerPlayer) player, crucible)) crucible.sendOfferingBeams(serverLevel);
			return InteractionResult.SUCCESS;
		}
		if (!crucible.getItem().isEmpty()) {
			if (CrucibleRiteService.isClaimed(crucible)) {
				if (ordinary && !held.isEmpty()) return InteractionResult.CONSUME;
				if (!CrucibleRiteService.isClaimedBySmallRite(crucible)) {
					player.sendSystemMessage(Component.translatable("veldar.crucible.claim"));
				}
				return InteractionResult.FAIL;
			}
			if (held.is(VeldarItems.WIDE_DIG_UPGRADE) && crucible.getItem().is(VeldarItems.EARTH_RUMBLE)) {
				return WideDig.tune((ServerPlayer) player, crucible, held) ? InteractionResult.SUCCESS : InteractionResult.FAIL;
			}
			if (held.is(VeldarItems.VELADIUM_INGOT) && crucible.getItem().is(VeldarItems.SNAKE_TONGUE)) {
				return tuneSecondSnake((ServerPlayer) player, crucible, held) ? InteractionResult.SUCCESS : InteractionResult.FAIL;
			}
			if (ordinary && !held.isEmpty()) return InteractionResult.CONSUME;
			if (!ordinary && held.isEmpty() && player instanceof ServerPlayer serverPlayer) {
				return CrucibleRiteService.start(serverPlayer, crucible) ? InteractionResult.SUCCESS : InteractionResult.FAIL;
			}
			boolean admin = player instanceof ServerPlayer serverPlayer && VeldarPermissions.isAdmin(serverPlayer);
			if (!crucible.canTakeItem(player.getUUID(), admin) || !CrucibleService.transferToPlayer(player, crucible.getItem())) {
				return InteractionResult.FAIL;
			}
			crucible.takeItem(player.getUUID(), admin);
			return InteractionResult.SUCCESS;
		}
		boolean placed = SmallCrucibleRecipe.isOrdinary(held) ? crucible.placeOrdinaryItem(held)
			: crucible.placeItem(serverLevel, player.getUUID(), held);
		return placed ? InteractionResult.SUCCESS : InteractionResult.FAIL;
	}

	private static boolean tuneSecondSnake(ServerPlayer player, CrucibleBlockEntity crucible, ItemStack offering) {
		var owner = player.getUUID();
		if (!crucible.isMasterOwner(crucible.getItem(), owner)) return false;
		var stock = crucible.getStock(owner);
		int remaining = 6;
		for (ItemStack stack : stock) {
			if (!stack.is(CrystalKind.JACINTH.shard())) continue;
			int take = Math.min(remaining, stack.getCount());
			stack.shrink(take);
			remaining -= take;
			if (remaining == 0) break;
		}
		if (remaining > 0 || !MasterService.promote(player.level().getServer(), Veldar.id("snake_tongue"),
				Adder.SECOND_SNAKE, MasterService.PromoteSource.RITE, false).changed()) return false;
		crucible.setStock(owner, stock);
		offering.shrink(1);
		return true;
	}

	@Override
	protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos, Player player, BlockHitResult hit) {
		return useItemOn(ItemStack.EMPTY, state, level, pos, player, InteractionHand.MAIN_HAND, hit);
	}
}
