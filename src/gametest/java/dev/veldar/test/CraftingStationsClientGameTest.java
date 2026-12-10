package dev.veldar.test;

import java.util.List;

import com.mojang.blaze3d.platform.InputConstants;

import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;

import net.minecraft.client.gui.components.Button;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

import dev.veldar.crafting.FoundryScreen;
import dev.veldar.crafting.WorkbenchMenu;
import dev.veldar.crafting.WorkbenchScreen;
import dev.veldar.item.VeldarBlocks;
import dev.veldar.item.VeldarItems;
import dev.veldar.mana.ManaService;

@SuppressWarnings("UnstableApiUsage")
public final class CraftingStationsClientGameTest implements FabricClientGameTest {
	@Override
	public void runTest(ClientGameTestContext context) {
		try (TestSingleplayerContext singleplayer = context.worldBuilder().create()) {
			singleplayer.getConnection().waitForChunksRender();
			BlockPos workbench = singleplayer.getServer().computeOnServer(server -> {
				var player = singleplayer.getConnection().getServerPlayer();
				player.setGameMode(GameType.SURVIVAL);
				var pos = player.blockPosition().north(2);
				server.overworld().setBlockAndUpdate(pos, VeldarBlocks.MAGICAL_WORKBENCH.defaultBlockState());
				server.overworld().setBlockAndUpdate(pos.east(), VeldarBlocks.SMALL_FOUNDRY.defaultBlockState());
				player.getInventory().setItem(9, new ItemStack(Items.AMETHYST_SHARD, 2));
				player.getInventory().setItem(10, new ItemStack(Items.IRON_INGOT));
				player.getInventory().setItem(11, new ItemStack(Items.GOLD_INGOT));
				player.getInventory().setItem(12, new ItemStack(Items.COAL));
				ManaService.set(player, 0);
				return pos;
			});
			context.waitFor(mc -> mc.level.getBlockState(workbench).is(VeldarBlocks.MAGICAL_WORKBENCH), 60);
			useStation(context, workbench);
			context.waitFor(mc -> mc.gui.screen() instanceof WorkbenchScreen, 60);
			context.waitFor(mc -> ((WorkbenchScreen) mc.gui.screen()).getMenu().getSlot(4).getItem().is(Items.AMETHYST_SHARD), 60);
			context.runOnClient(mc -> mc.gameMode.handleContainerInput(((WorkbenchScreen) mc.gui.screen()).getMenu().containerId,
				4, 0, ContainerInput.QUICK_MOVE, mc.player));
			context.waitFor(mc -> ((WorkbenchScreen) mc.gui.screen()).getMenu().priceCenti() == 175, 60);
			check(context.computeOnClient(mc -> !craftButton((WorkbenchScreen) mc.gui.screen()).active), "craft disabled without ether");
			screenshot(context, "crafting_044_workbench_insufficient");

			singleplayer.getServer().computeOnServer(server -> ManaService.fill(singleplayer.getConnection().getServerPlayer()));
			context.waitFor(mc -> craftButton((WorkbenchScreen) mc.gui.screen()).active, 60);
			clickCraftButton(context);
			context.waitFor(mc -> ((WorkbenchScreen) mc.gui.screen()).getMenu().getSlot(3).getItem().is(VeldarItems.CRYSTAL_POWDER), 60);
			check(singleplayer.getServer().computeOnServer(server -> {
				var player = singleplayer.getConnection().getServerPlayer();
				return player.containerMenu instanceof WorkbenchMenu menu
					&& menu.getSlot(0).getItem().isEmpty() && menu.getSlot(3).getItem().is(VeldarItems.CRYSTAL_POWDER);
			}), "the real button packet consumed the shards and filled the server output");
			context.waitFor(mc -> !craftButton((WorkbenchScreen) mc.gui.screen()).active, 20);
			screenshot(context, "crafting_044_workbench_powder");
			context.runOnClient(mc -> mc.player.closeContainer());
			context.waitFor(mc -> mc.gui.screen() == null && mc.player.getInventory().countItem(VeldarItems.CRYSTAL_POWDER) == 1, 60);

			useStation(context, workbench.east());
			context.waitFor(mc -> mc.gui.screen() instanceof FoundryScreen, 60);
			context.waitFor(mc -> ((FoundryScreen) mc.gui.screen()).getMenu().slots.stream()
				.anyMatch(slot -> slot.getItem().is(VeldarItems.CRYSTAL_POWDER)), 60);
			context.runOnClient(mc -> {
				var menu = ((FoundryScreen) mc.gui.screen()).getMenu();
				for (var item : List.of(Items.COAL, Items.IRON_INGOT, Items.GOLD_INGOT, VeldarItems.CRYSTAL_POWDER)) {
					int index = menu.slots.stream().filter(slot -> slot.getItem().is(item)).findFirst().orElseThrow().index;
					mc.gameMode.handleContainerInput(menu.containerId, index, 0, ContainerInput.QUICK_MOVE, mc.player);
				}
			});
			context.waitFor(mc -> ((FoundryScreen) mc.gui.screen()).getMenu().progressFraction() > 0.1F, 60);
			screenshot(context, "crafting_044_foundry_progress");
			context.waitFor(mc -> ((FoundryScreen) mc.gui.screen()).getMenu().getSlot(4).getItem().is(VeldarItems.VELADIUM_INGOT), 240);
			context.runOnClient(mc -> mc.gameMode.handleContainerInput(((FoundryScreen) mc.gui.screen()).getMenu().containerId,
				4, 0, ContainerInput.QUICK_MOVE, mc.player));
			context.waitFor(mc -> mc.player.getInventory().countItem(VeldarItems.VELADIUM_INGOT) == 1, 60);
		}
	}

	private static void screenshot(ClientGameTestContext context, String name) {
		context.runOnClient(mc -> mc.gui.toastManager().clear());
		context.takeScreenshot(name);
	}

	private static void clickCraftButton(ClientGameTestContext context) {
		double[] position = context.computeOnClient(mc -> {
			Button button = craftButton((WorkbenchScreen) mc.gui.screen());
			var window = mc.getWindow();
			double scaleX = (double) window.getScreenWidth() / window.getGuiScaledWidth();
			double scaleY = (double) window.getScreenHeight() / window.getGuiScaledHeight();
			return new double[] {
				(button.getX() + button.getWidth() * 0.5) * scaleX,
				(button.getY() + button.getHeight() * 0.5) * scaleY
			};
		});
		context.getInput().setCursorPos(position[0], position[1]);
		context.getInput().pressMouse(InputConstants.MOUSE_BUTTON_LEFT);
	}

	private static void useStation(ClientGameTestContext context, BlockPos pos) {
		context.runOnClient(mc -> mc.gameMode.useItemOn(mc.player, InteractionHand.MAIN_HAND,
			new BlockHitResult(Vec3.atCenterOf(pos).add(0.0, 0.0, 0.5), Direction.SOUTH, pos, false)));
	}

	private static Button craftButton(WorkbenchScreen screen) {
		return screen.children().stream().filter(Button.class::isInstance).map(Button.class::cast).findFirst().orElseThrow();
	}

	private static void check(boolean passed, String what) {
		if (!passed) throw new AssertionError(what);
	}
}
