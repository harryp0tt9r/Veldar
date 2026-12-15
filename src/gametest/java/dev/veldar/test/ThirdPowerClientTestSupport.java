package dev.veldar.test;

import java.nio.file.Files;

import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;

import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;

import dev.veldar.Veldar;
import dev.veldar.artifact.Artifacts;
import dev.veldar.cooldown.CooldownService;

@SuppressWarnings("UnstableApiUsage")
final class ThirdPowerClientTestSupport {
	private ThirdPowerClientTestSupport() {
	}

	static void give(TestSingleplayerContext world, Item item, String name, EquipmentSlot slot) {
		var player = world.getConnection().getServerPlayer();
		var server = player.level().getServer();
		String command = "veldar give " + name + " 3 " + player.getPlainTextName();
		var reply = TestUtil.command(server, server.createCommandSourceStack(), command);
		check(reply.succeeded(), command + " failed: " + reply.lines());
		var inventory = player.getInventory();
		for (int index = 0; index < inventory.getContainerSize(); index++) {
			ItemStack stack = inventory.getItem(index);
			if (stack.is(item)) {
				check(Artifacts.data(stack).stage() == 3, "the issued master carries stage III");
				inventory.setItem(index, ItemStack.EMPTY);
				player.setItemSlot(slot, stack);
				return;
			}
		}
		throw new AssertionError("The command did not deliver " + name);
	}

	static void awaitCooldown(ClientGameTestContext context, TestSingleplayerContext world, String power) {
		for (int poll = 0; poll < 20; poll++) {
			if (world.getServer().computeOnServer(server -> CooldownService.remainingTicks(
				world.getConnection().getServerPlayer(), Veldar.id(power))) > 0) return;
			context.waitTicks(2);
		}
		throw new AssertionError("The real H press did not start the cooldown for " + power);
	}

	static void stand(ClientGameTestContext context, TestSingleplayerContext world, BlockPos feet) {
		world.getServer().runOnServer(server -> {
			Vec3 at = Vec3.atBottomCenterOf(feet);
			world.getConnection().getServerPlayer().teleportTo(at.x, at.y, at.z);
		});
		context.waitFor(mc -> mc.player.blockPosition().equals(feet) && mc.player.onGround(), 80);
	}

	static void shot(ClientGameTestContext context, String name) {
		context.runOnClient(mc -> {
			mc.gui.hud.getChat().clearMessages(false);
			mc.gui.hud.setOverlayMessage(Component.empty(), false);
			mc.gui.toastManager().clear();
		});
		check(Files.isRegularFile(context.takeScreenshot(name)), "missing screenshot " + name);
	}

	static void check(boolean condition, String detail) {
		if (!condition) throw new AssertionError(detail);
	}
}
