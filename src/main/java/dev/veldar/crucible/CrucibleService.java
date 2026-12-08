package dev.veldar.crucible;

import java.util.UUID;

import org.jspecify.annotations.Nullable;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;

import net.fabricmc.fabric.api.event.player.PlayerBlockBreakEvents;

import dev.veldar.VeldarPermissions;
import dev.veldar.hearth.HearthService;
import dev.veldar.item.VeldarBlocks;
import dev.veldar.rite.crucible.CrucibleRiteService;

public final class CrucibleService {
	private CrucibleService() {
	}

	public static void init() {
		PlayerBlockBreakEvents.BEFORE.register(HearthService.GATE, CrucibleService::beforeBreak);
	}

	private static boolean beforeBreak(Level level, Player player, BlockPos pos, BlockState state, @Nullable BlockEntity blockEntity) {
		if (!state.is(VeldarBlocks.CRUCIBLE) && !state.is(VeldarBlocks.PEDESTAL) || !(level instanceof ServerLevel)) return true;
		if (blockEntity != null && CrucibleRiteService.isClaimed(blockEntity)) {
			return player instanceof ServerPlayer serverPlayer && VeldarPermissions.isAdmin(serverPlayer);
		}
		if (state.is(VeldarBlocks.PEDESTAL)) return true;
		if (!(blockEntity instanceof CrucibleBlockEntity crucible) || crucible.getItem().isEmpty()) return true;
		boolean admin = player instanceof ServerPlayer serverPlayer && VeldarPermissions.isAdmin(serverPlayer);
		return crucible.canTakeItem(player.getUUID(), admin);
	}

	static boolean transferToPlayer(Player player, ItemStack stack) {
		Inventory inventory = player.getInventory();
		int remaining = stack.getCount() - mergeSpace(inventory, player.getOffhandItem(), stack);
		for (ItemStack slot : inventory.getNonEquipmentItems()) {
			remaining -= slot.isEmpty() ? inventory.getMaxStackSize(stack) : mergeSpace(inventory, slot, stack);
			if (remaining <= 0) return inventory.add(stack.copy());
		}
		return false;
	}

	private static int mergeSpace(Inventory inventory, ItemStack slot, ItemStack stack) {
		if (!slot.isStackable() || !ItemStack.isSameItemSameComponents(slot, stack)) return 0;
		return Math.max(0, inventory.getMaxStackSize(slot) - slot.getCount());
	}

	static void dropContents(ServerLevel level, CrucibleBlockEntity crucible) {
		for (CrucibleBlockEntity.Content content : crucible.drainContents()) drop(level, crucible.getBlockPos(), content.stack(), content.owner());
	}

	static void dropContents(ServerLevel level, PedestalBlockEntity pedestal) {
		drop(level, pedestal.getBlockPos(), pedestal.drainItem(), null);
	}

	private static void drop(ServerLevel level, BlockPos pos, ItemStack stack, @Nullable UUID owner) {
		if (stack.isEmpty()) return;
		ItemEntity drop = new ItemEntity(level, pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5, stack);
		drop.setDefaultPickUpDelay();
		if (owner != null) drop.setTarget(owner);
		level.addFreshEntity(drop);
	}
}
