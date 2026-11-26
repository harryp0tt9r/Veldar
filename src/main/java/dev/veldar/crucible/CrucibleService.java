package dev.veldar.crucible;

import java.util.List;

import org.jspecify.annotations.Nullable;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;

import net.fabricmc.fabric.api.event.player.PlayerBlockBreakEvents;

import dev.veldar.VeldarPermissions;
import dev.veldar.hearth.HearthService;
import dev.veldar.item.VeldarBlocks;

public final class CrucibleService {
	private CrucibleService() {
	}

	public static void init() {
		PlayerBlockBreakEvents.BEFORE.register(HearthService.GATE, CrucibleService::beforeBreak);
		PlayerBlockBreakEvents.AFTER.register(CrucibleService::afterBreak);
	}

	private static boolean beforeBreak(Level level, Player player, BlockPos pos, BlockState state, @Nullable BlockEntity blockEntity) {
		if (!state.is(VeldarBlocks.CRUCIBLE) && !state.is(VeldarBlocks.PEDESTAL) || !(level instanceof ServerLevel)) return true;
		if (state.is(VeldarBlocks.PEDESTAL)) return true;
		if (!(blockEntity instanceof CrucibleBlockEntity crucible) || crucible.getItem().isEmpty()) return true;
		boolean owner = crucible.isGenuineOwner(crucible.getItem(), player.getUUID());
		return owner || player instanceof ServerPlayer serverPlayer && VeldarPermissions.isAdmin(serverPlayer);
	}

	private static void afterBreak(Level level, Player player, BlockPos pos, BlockState state, @Nullable BlockEntity blockEntity) {
		if (!(level instanceof ServerLevel serverLevel)) return;
		if (state.is(VeldarBlocks.CRUCIBLE) && blockEntity instanceof CrucibleBlockEntity crucible) {
			for (CrucibleBlockEntity.Content content : crucible.drainContents()) drop(serverLevel, pos, content.stack(), content.owner());
		} else if (state.is(VeldarBlocks.PEDESTAL) && blockEntity instanceof PedestalBlockEntity pedestal) {
			drop(serverLevel, pos, pedestal.drainItem(), null);
		}
	}

	private static void drop(ServerLevel level, BlockPos pos, ItemStack stack, java.util.@Nullable UUID owner) {
		if (stack.isEmpty()) return;
		ItemEntity drop = new ItemEntity(level, pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5, stack);
		drop.setDefaultPickUpDelay();
		if (owner != null) drop.setTarget(owner);
		level.addFreshEntity(drop);
	}
}
