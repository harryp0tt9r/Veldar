package dev.veldar.shrine;

import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

final class ShrineRewardChecks {
	private ShrineRewardChecks() {
	}

	static boolean isKey(ItemStack stack, Identifier master) {
		return stack.is(MasterKey.ITEM) && master.equals(stack.get(MasterImprint.MASTER));
	}

	static boolean isImprint(ItemStack stack, Identifier master) {
		return stack.is(MasterImprint.ITEM) && master.equals(stack.get(MasterImprint.MASTER));
	}

	static ItemStack takeKey(ServerPlayer player, Identifier master) {
		var inventory = player.getInventory();
		for (int slot = 0; slot < inventory.getNonEquipmentItems().size(); slot++) {
			if (isKey(inventory.getItem(slot), master)) return inventory.removeItem(slot, 1);
		}
		throw new AssertionError("Missing victory key for " + master);
	}

	static InteractionResult interact(ServerPlayer player, BlockPos pos) {
		return player.gameMode.useItemOn(player, player.level(), player.getMainHandItem(), InteractionHand.MAIN_HAND,
			new BlockHitResult(Vec3.atCenterOf(pos), Direction.UP, pos, false));
	}

	static void collect(ClientGameTestContext context, BlockPos pos, Identifier master, String frame) {
		context.waitFor(mc -> mc.player.getInventory().contains(stack -> isKey(stack, master)), 80);
		context.runOnClient(mc -> {
			var player = mc.player;
			var slot = player.inventoryMenu.slots.stream().filter(s -> isKey(s.getItem(), master)).findFirst().orElseThrow();
			if (!isKey(player.getMainHandItem(), master)) {
				mc.gameMode.handleContainerInput(player.inventoryMenu.containerId, slot.index,
					player.getInventory().getSelectedSlot(), ContainerInput.SWAP, player);
			}
		});
		context.waitFor(mc -> isKey(mc.player.getMainHandItem(), master), 80);
		DryWindClientGameTest.lookAt(context, Vec3.atCenterOf(pos), true);
		context.waitTicks(45);
		context.takeScreenshot(frame + "_vault_locked");
		DryWindClientGameTest.useBlock(context, pos);
		context.waitFor(mc -> isImprint(mc.player.getMainHandItem(), master)
			&& mc.level.getBlockState(pos).getOptionalValue(BlockStateProperties.OPEN).orElse(false), 80);
		context.waitTicks(45);
		context.takeScreenshot(frame + "_vault_open");
	}

	static void awaitOpen(ClientGameTestContext context, BlockPos pos) {
		context.waitFor(mc -> mc.level.getBlockState(pos).getOptionalValue(BlockStateProperties.OPEN).orElse(false), 240);
	}

	static void assertSpent(ServerPlayer player, BlockPos pos, Identifier master) {
		var level = player.level();
		if (!level.getBlockState(pos).is(ShrineVault.BLOCK) || !level.getBlockState(pos).getValue(BlockStateProperties.OPEN)) {
			throw new AssertionError("Vault must still be spent after restart");
		}
		var held = player.getMainHandItem();
		var key = MasterKey.create(master);
		player.setItemInHand(InteractionHand.MAIN_HAND, key);
		try {
			if (interact(player, pos).consumesAction() || key.getCount() != 1
					|| !isKey(player.getMainHandItem(), master)) {
				throw new AssertionError("A spent vault must preserve the matching key and give nothing");
			}
		} finally {
			player.setItemInHand(InteractionHand.MAIN_HAND, held);
		}
	}
}
