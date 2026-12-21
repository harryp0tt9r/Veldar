package dev.veldar.test;

import java.nio.file.Files;

import net.minecraft.client.KeyMapping;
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
import dev.veldar.data.VeldarAttachments;
import dev.veldar.power.DispatchReport;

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

	static void pressAndExpect(ClientGameTestContext context, TestSingleplayerContext world, KeyMapping key, String power) {
		var report = pressPower(context, world, key);
		check(report.fired().contains(Veldar.id(power)), "the bound key did not fire " + power + ": " + report.steps());
	}

	static DispatchReport pressPower(ClientGameTestContext context, TestSingleplayerContext world, KeyMapping key) {
		var previous = world.getServer().computeOnServer(server ->
			VeldarAttachments.runtime(world.getConnection().getServerPlayer()).lastReport());
		context.getInput().pressKey(key);
		for (int poll = 0; poll < 20; poll++) {
			var current = world.getServer().computeOnServer(server ->
				VeldarAttachments.runtime(world.getConnection().getServerPlayer()).lastReport());
			if (current != null && current != previous) return current;
			context.waitTicks(2);
		}
		throw new AssertionError("The bound key did not reach the power dispatcher");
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
