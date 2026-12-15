package dev.veldar.test;

import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

import com.mojang.blaze3d.platform.InputConstants;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.renderer.state.gui.ColoredRectangleRenderState;
import net.minecraft.client.renderer.state.gui.GuiRenderState;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.input.MouseButtonInfo;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.world.Difficulty;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;

import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.fabricmc.fabric.api.client.gametest.v1.world.TestWorldSave;

import dev.veldar.client.AbilityScreen;
import dev.veldar.client.BindweedTargetScreen;
import dev.veldar.client.ClientSigns;
import dev.veldar.client.VeldarKeys;
import dev.veldar.cooldown.CooldownService;
import dev.veldar.data.VeldarAttachments;
import dev.veldar.item.VeldarItems;
import dev.veldar.mana.ManaService;
import dev.veldar.mana.ManaStats;
import dev.veldar.master.MasterService;
import dev.veldar.master.Masters;
import dev.veldar.serpent.Bindweed;
import dev.veldar.sign.SignIds;

@SuppressWarnings("UnstableApiUsage")
public final class BindweedTargetClientGameTest implements FabricClientGameTest {
	private static final Component ORE_BUTTON = Component.translatable("veldar.abilities.ore");

	private record Point(int x, int y) {
	}

	private record Display(int width, int height, int scale) {
	}

	@Override
	public void runTest(ClientGameTestContext context) {
		Display original = context.computeOnClient(mc -> new Display(mc.getWindow().getScreenWidth(),
			mc.getWindow().getScreenHeight(), mc.options.guiScale().get()));
		try {
			context.getInput().resizeWindow(1280, 720);
			setScale(context, 3);
			testWheel(context);
		} finally {
			context.getInput().resizeWindow(original.width(), original.height());
			context.runOnClient(mc -> mc.options.guiScale().set(original.scale()));
		}
	}

	private static void testWheel(ClientGameTestContext context) {
		TestWorldSave save;
		try (TestSingleplayerContext world = context.worldBuilder().create()) {
			world.getConnection().waitForChunksRender();
			BlockPos start = prepare(world);
			context.waitFor(mc -> mc.player.getMainHandItem().is(VeldarItems.GREAT_SERPENT)
				&& mc.player.blockPosition().equals(start), 80);
			openAbilities(context);
			openWheel(context);
			context.waitFor(mc -> marked(mc, icons(mc).getFirst()), 40);
			long before = spent(world);
			int edges = context.computeOnClient(mc -> VeldarKeys.sent());
			context.getInput().pressKey(VeldarKeys.ABILITY);
			for (int step = 0; step < 3; step++) context.getInput().pressKey(InputConstants.KEY_RIGHT);
			context.getInput().pressKey(InputConstants.KEY_RETURN);
			context.waitFor(mc -> !marked(mc, icons(mc).getFirst()), 40);
			check(saved(world).equals("iron"), "three keyboard steps and Enter save iron");
			check(spent(world) == before, "the ring did not spend Ether");
			check(context.computeOnClient(mc -> VeldarKeys.sent()) == edges, "X in the ring was not sent to the server");
			world.getServer().runOnServer(server -> {
				var player = world.getConnection().getServerPlayer();
				check(!Bindweed.active(player) && CooldownService.ready(player, Bindweed.POWER), "selection did not activate or cool down X");
			});
			context.runOnClient(mc -> mc.gui.toastManager().clear());
			check(Files.isRegularFile(context.takeScreenshot("bindweed_ore_wheel")), "normal ore wheel frame");
			setScale(context, 2);
			context.getInput().resizeWindow(800, 480);
			context.waitFor(mc -> mc.getWindow().getGuiScaledHeight() <= 240, 40);
			check(context.computeOnClient(mc -> icons(mc).size()) == 5, "smaller GUI still draws all five choices");
			context.runOnClient(mc -> mc.gui.toastManager().clear());
			check(Files.isRegularFile(context.takeScreenshot("bindweed_ore_wheel_small")), "small ore wheel frame");

			closeWheel(context);
			context.getInput().pressKey(InputConstants.KEY_ESCAPE);
			context.waitFor(mc -> mc.gui.screen() == null, 40);
			context.getInput().pressKey(VeldarKeys.ABILITY);
			context.waitFor(mc -> ClientSigns.get().stream().map(entry -> entry.sign()).anyMatch(sign -> sign.id().equals(SignIds.BINDWEED) && sign.number() == 9), 60);
			check(spent(world) >= before + 600, "X used the saved iron route and paid its search price");

			world.getServer().runOnServer(server -> {
				var player = world.getConnection().getServerPlayer();
				player.getInventory().setItem(1, new ItemStack(Items.STICK));
			});
			context.getInput().pressKey(options -> options.keyHotbarSlots[1]);
			context.waitFor(mc -> mc.player.getMainHandItem().is(Items.STICK), 40);
			context.getInput().pressKey(VeldarKeys.ABILITY);
			context.waitFor(mc -> ClientSigns.get().stream().map(entry -> entry.sign()).anyMatch(sign -> sign.id().equals(SignIds.BINDWEED_STOPPED)), 60);
			context.getInput().pressKey(options -> options.keyHotbarSlots[0]);
			context.waitFor(mc -> mc.player.getMainHandItem().is(VeldarItems.GREAT_SERPENT), 40);
			for (int tick = 0; tick < 40 && !serverHasPickaxe(world); tick++) context.waitTick();
			check(serverHasPickaxe(world), "server received the hotbar selection before disconnect");
			save = world.getWorldSave();
		}
		try (TestSingleplayerContext world = save.open()) {
			world.getConnection().waitForChunksRender();
			check(saved(world).equals("iron"), "iron persists when the player joins again");
			context.waitFor(mc -> mc.gui.screen() == null && mc.player.getMainHandItem().is(VeldarItems.GREAT_SERPENT), 80);
			openAbilities(context);
			Button beforeRefresh = context.computeOnClient(mc -> {
				click(mc, oreButton(mc));
				mc.gui.screen().onClose();
				return oreButton(mc);
			});
			// Closing asks for a fresh abilities view on the same connection, after the ore request.
			// Its reply rebuilds the buttons, so the late ore reply has already been processed.
			context.waitFor(mc -> oreButton(mc) != null && oreButton(mc) != beforeRefresh, 60);

			openWheel(context);
			check(context.computeOnClient(mc -> !marked(mc, icons(mc).getFirst())), "the disk-saved ore is shown after reconnecting");
			long before = spent(world);
			world.getServer().runOnServer(server -> {
				var player = world.getConnection().getServerPlayer();
				player.setItemSlot(EquipmentSlot.OFFHAND, player.getMainHandItem());
				player.setItemSlot(EquipmentSlot.MAINHAND, new ItemStack(Items.STICK));
			});
			context.waitFor(mc -> mc.player.getMainHandItem().is(Items.STICK), 40);
			clickAuto(context);
			context.waitFor(mc -> icons(mc).isEmpty(), 40);
			check(saved(world).equals("iron"), "removing the axe made the server refuse Auto and preserve iron");

			world.getServer().runOnServer(server -> {
				var player = world.getConnection().getServerPlayer();
				player.setItemSlot(EquipmentSlot.MAINHAND, player.getOffhandItem());
				player.setItemSlot(EquipmentSlot.OFFHAND, new ItemStack(Items.RAW_IRON));
				CooldownService.resetAll(player);
				ManaService.fill(player);
			});
			context.waitFor(mc -> mc.player.getMainHandItem().is(VeldarItems.GREAT_SERPENT), 40);
			closeWheel(context);
			openWheel(context);
			clickAuto(context);
			context.waitFor(mc -> marked(mc, icons(mc).getFirst()), 40);
			check(saved(world).isEmpty(), "clicking Auto was confirmed by the server");
			check(spent(world) == before, "the refusal and Auto did not charge Ether");
			closeWheel(context);
			context.getInput().pressKey(InputConstants.KEY_ESCAPE);
			context.waitFor(mc -> mc.gui.screen() == null, 40);
			context.getInput().pressKey(VeldarKeys.ABILITY);
			context.waitFor(mc -> ClientSigns.get().stream().map(entry -> entry.sign()).anyMatch(sign -> sign.id().equals(SignIds.BINDWEED) && sign.number() == 4), 60);
		}
	}

	private static BlockPos prepare(TestSingleplayerContext world) {
		return world.getServer().computeOnServer(server -> {
			server.setDifficulty(Difficulty.PEACEFUL, true);
			var player = world.getConnection().getServerPlayer();
			player.setGameMode(GameType.SURVIVAL);
			BlockPos start = player.blockPosition().above(30);
			for (BlockPos cell : BlockPos.betweenClosed(start.offset(-2, -1, -2), start.offset(10, 3, 2))) {
				boolean corridor = cell.getX() >= start.getX() && cell.getX() < start.getX() + 8
					&& cell.getY() >= start.getY() && cell.getY() <= start.getY() + 1 && cell.getZ() == start.getZ();
				player.level().setBlockAndUpdate(cell, corridor ? Blocks.AIR.defaultBlockState() : Blocks.STONE.defaultBlockState());
			}
			player.level().setBlockAndUpdate(start.east(3).south(), Blocks.COAL_ORE.defaultBlockState());
			player.level().setBlockAndUpdate(start.east(8), Blocks.DEEPSLATE_IRON_ORE.defaultBlockState());
			player.setItemSlot(EquipmentSlot.MAINHAND, MasterService.reissue(server, Masters.byId(TestUtil.id("great_serpent")).orElseThrow(),
				player.nameAndId(), 2).stack());
			player.setItemSlot(EquipmentSlot.OFFHAND, new ItemStack(Items.COAL));
			player.teleportTo(start.getX() + 0.5, start.getY(), start.getZ() + 0.5);
			ManaService.fill(player);
			return start;
		});
	}

	private static String saved(TestSingleplayerContext world) {
		return world.getServer().computeOnServer(server -> world.getConnection().getServerPlayer()
			.getAttachedOrElse(VeldarAttachments.BINDWEED_TARGET, ""));
	}

	private static boolean serverHasPickaxe(TestSingleplayerContext world) {
		return world.getServer().computeOnServer(server -> world.getConnection().getServerPlayer()
			.getMainHandItem().is(VeldarItems.GREAT_SERPENT));
	}

	private static long spent(TestSingleplayerContext world) {
		return world.getServer().computeOnServer(server -> ManaStats.spentCenti(world.getConnection().getServerPlayer().getUUID(), Bindweed.POWER));
	}

	private static void setScale(ClientGameTestContext context, int scale) {
		context.runOnClient(mc -> mc.options.guiScale().set(scale));
		context.waitFor(mc -> mc.getWindow().getGuiScale() == scale, 60);
	}

	private static void openAbilities(ClientGameTestContext context) {
		context.runOnClient(mc -> check(AbilityScreen.open(), "the abilities channel is available"));
		context.waitFor(mc -> oreButton(mc) != null, 60);
	}

	private static void openWheel(ClientGameTestContext context) {
		context.runOnClient(mc -> click(mc, oreButton(mc)));
		context.waitFor(mc -> mc.gui.screen() instanceof BindweedTargetScreen && icons(mc).size() == 5, 60);
	}

	private static void closeWheel(ClientGameTestContext context) {
		context.getInput().pressKey(InputConstants.KEY_ESCAPE);
		context.waitFor(mc -> oreButton(mc) != null, 40);
	}

	private static Button oreButton(Minecraft client) {
		if (!(client.gui.screen() instanceof AbilityScreen screen)) return null;
		return screen.children().stream().filter(Button.class::isInstance).map(Button.class::cast)
			.filter(button -> button.getMessage().equals(ORE_BUTTON)).findFirst().orElse(null);
	}

	private static void clickAuto(ClientGameTestContext context) {
		context.runOnClient(mc -> {
			Point auto = icons(mc).getFirst();
			click(mc, auto.x(), auto.y());
		});
	}

	private static void click(Minecraft client, Button button) {
		check(button != null, "the Bindweed row has its own ore button");
		click(client, button.getX() + button.getWidth() / 2.0, button.getY() + button.getHeight() / 2.0);
	}

	private static void click(Minecraft client, double x, double y) {
		check(client.gui.screen().mouseClicked(new MouseButtonEvent(x, y,
			new MouseButtonInfo(InputConstants.MOUSE_BUTTON_LEFT, 0)), false), "the screen accepted the mouse click");
	}

	private static GuiRenderState extract(Minecraft mc) {
		var state = new GuiRenderState();
		mc.gui.screen().extractRenderState(new GuiGraphicsExtractor(mc, state, -1, -1), -1, -1, 1.0F);
		return state;
	}

	private static List<Point> icons(Minecraft mc) {
		var result = new ArrayList<Point>();
		extract(mc).forEachItem(item -> result.add(new Point(item.x() + 8, item.y() + 8)));
		return result.stream().sorted(Comparator.comparingInt(Point::y)).toList();
	}

	private static boolean marked(Minecraft mc, Point point) {
		boolean[] mark = {false};
		extract(mc).forEachElement(element -> {
			if (element instanceof ColoredRectangleRenderState rect && rect.col1() == 0xFF8EE6AE
				&& Math.abs((rect.x0() + rect.x1()) / 2 - point.x()) < 14
				&& Math.abs((rect.y0() + rect.y1()) / 2 - point.y()) < 14) mark[0] = true;
		}, GuiRenderState.TraverseRange.ALL);
		return mark[0];
	}

	private static void check(boolean condition, String detail) {
		if (!condition) throw new AssertionError(detail);
	}
}
