package dev.veldar.crucible;

import org.jspecify.annotations.Nullable;

import net.minecraft.core.BlockPos;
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

import dev.veldar.sign.Feedback;
import dev.veldar.VeldarPermissions;
import dev.veldar.crystal.CrystalKind;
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
		if (CrystalKind.isShard(held.getItem())) return InteractionResult.FAIL;
		boolean ordinary = SmallCrucibleRecipe.isOrdinary(crucible.getItem());
		if (player.isSecondaryUseActive() && held.isEmpty()) {
			if (ordinary || CrucibleRiteService.isClaimedBySmallRite(crucible)) {
				return SmallCrucibleRites.toggle((ServerPlayer) player, crucible) ? InteractionResult.SUCCESS : InteractionResult.FAIL;
			}
			ServerPlayer owner = (ServerPlayer) player;
			if (CrucibleRiteService.shiftCancel(owner, crucible)) return InteractionResult.SUCCESS;
			if (crucible.getItem().isEmpty() && !CrucibleRiteService.isClaimed(crucible)) {
				CrucibleBlockEntity.LegacyRecovery recovery = crucible.recoverLegacyStock(owner);
				if (recovery == CrucibleBlockEntity.LegacyRecovery.RETURNED) {
					Feedback.DONE.show(player);
					return InteractionResult.SUCCESS;
				}
				if (recovery == CrucibleBlockEntity.LegacyRecovery.INVENTORY_FULL) {
					Feedback.WAIT.show(player);
					return InteractionResult.FAIL;
				}
			}
			InteractionResult repair = CrucibleRiteService.repairFromPedestals(owner, crucible);
			if (repair != InteractionResult.PASS) return repair;
			InteractionResult tuning = CrucibleRiteService.tuneFromPedestals(owner, crucible);
			if (tuning != InteractionResult.PASS) return tuning;
			crucible.sendOfferingBeams(serverLevel);
			return InteractionResult.SUCCESS;
		}
		if (!crucible.getItem().isEmpty()) {
			if (CrucibleRiteService.isClaimed(crucible)) {
				if (ordinary && !held.isEmpty()) return InteractionResult.CONSUME;
				if (!CrucibleRiteService.isClaimedBySmallRite(crucible)) {
					Feedback.WAIT.show(player);
				}
				return InteractionResult.FAIL;
			}
			if (player instanceof ServerPlayer owner && !held.isEmpty()) {
				InteractionResult upgrade = GearUpgrades.apply(owner, crucible, held);
				if (upgrade != InteractionResult.PASS) return upgrade;
				InteractionResult tuning = CrucibleRiteService.tuneFromHand(owner, crucible, held);
				if (tuning != InteractionResult.PASS) return tuning;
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

	@Override
	protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos, Player player, BlockHitResult hit) {
		return useItemOn(ItemStack.EMPTY, state, level, pos, player, InteractionHand.MAIN_HAND, hit);
	}
}
