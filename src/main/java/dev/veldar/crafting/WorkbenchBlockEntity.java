package dev.veldar.crafting;

import net.fabricmc.fabric.api.menu.v1.ExtendedMenuProvider;

import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;

final class WorkbenchBlockEntity extends BlockEntity implements ExtendedMenuProvider<BlockPos> {
	WorkbenchBlockEntity(BlockPos pos, BlockState state) {
		super(CraftingStations.WORKBENCH_ENTITY, pos, state);
	}

	@Override
	public BlockPos getScreenOpeningData(ServerPlayer player) {
		return getBlockPos();
	}

	@Override
	public Component getDisplayName() {
		return getBlockState().getBlock().getName();
	}

	@Override
	public WorkbenchMenu createMenu(int window, Inventory inventory, Player player) {
		return new WorkbenchMenu(window, inventory, this);
	}
}
