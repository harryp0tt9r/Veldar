package dev.veldar.test;

import com.mojang.blaze3d.platform.InputConstants;

import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.inventory.CreativeModeInventoryScreen;
import net.minecraft.client.gui.components.ImageButton;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.gui.screens.inventory.ContainerScreen;
import net.minecraft.client.gui.screens.inventory.InventoryScreen;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.input.MouseButtonInfo;
import net.minecraft.commands.arguments.EntityAnchorArgument;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ServerboundPlayerInputPacket;
import net.minecraft.network.protocol.game.ServerboundPlayerLoadedPacket;
import net.minecraft.world.SimpleMenuProvider;
import net.minecraft.world.entity.player.Input;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.inventory.InventoryMenu;
import net.minecraft.world.item.CreativeModeTab;
import net.minecraft.world.item.CreativeModeTabs;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.Vec3;

import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.fabricmc.fabric.api.client.gametest.v1.screenshot.TestScreenshotOptions;
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;

import dev.veldar.accessory.Accessories;
import dev.veldar.accessory.AccessoryInventory;
import dev.veldar.accessory.AccessorySlots;
import dev.veldar.accessory.AccessoryToggleButton;
import dev.veldar.client.ClientMana;
import dev.veldar.client.VeldarKeys;
import dev.veldar.mana.ManaService;
import dev.veldar.net.AccessoriesExpandedPayload;

@SuppressWarnings("UnstableApiUsage")
public final class AccessoryClientGameTest implements FabricClientGameTest {
	@Override
	public void runTest(ClientGameTestContext context) {
		var original = context.computeOnClient(mc -> new int[]{mc.getWindow().getScreenWidth(),
			mc.getWindow().getScreenHeight(), mc.options.guiScale().get()});
		try (TestSingleplayerContext world = context.worldBuilder().create()) {
			world.getConnection().waitForChunksRender();
			world.getServer().runOnServer(server -> world.getConnection().getServerPlayer().setGameMode(GameType.SURVIVAL));
			context.waitFor(mc -> !mc.player.hasInfiniteMaterials(), 60);
			context.getInput().pressKey(options -> options.keyHotbarSlots[8]);

			context.getInput().holdKey(VeldarKeys.ACCESSORIES);
			try {
				context.waitForScreen(InventoryScreen.class);
				context.waitTicks(8);
				check(context.computeOnClient(mc -> mc.gui.screen() instanceof InventoryScreen && menu(mc).getSlot(AccessorySlots.AMULET).isActive()), "holding B leaves the menu open");
			} finally {
				context.getInput().releaseKey(VeldarKeys.ACCESSORIES);
			}
			context.waitTicks(2);
			context.getInput().holdKeyFor(VeldarKeys.ACCESSORIES, 8);
			context.waitFor(mc -> mc.gui.screen() == null, 60);
			context.waitTicks(4);
			check(context.computeOnClient(mc -> mc.gui.screen() == null), "the key closes once without reopening");
			checkReboundShortcut(context);

			exerciseScale(context, world, 1, 640, 480);
			exerciseScale(context, world, 2, 960, 600);
			exerciseScale(context, world, 3, 1080, 720);

			context.waitFor(mc -> ClientMana.get() != null && ClientMana.get().maxCenti() - ClientMana.get().personalReserveCenti()
				== Accessories.BELT_CAPACITY_BONUS * 100, 60);
			transferWithRightClick(context, world);
			checkBlockedRequests(context, world);
			checkCreativeInventory(context, world);
		} finally {
			context.getInput().resizeWindow(original[0], original[1]);
			context.runOnClient(mc -> mc.options.guiScale().set(original[2]));
		}
	}

	private static void checkReboundShortcut(ClientGameTestContext context) {
		var original = KeyMappingHelper.getBoundKeyOf(VeldarKeys.ACCESSORIES);
		context.runOnClient(mc -> {
			VeldarKeys.ACCESSORIES.setKey(InputConstants.Type.KEYBOARD.getOrCreate(InputConstants.KEY_U));
			KeyMapping.resetMapping();
		});
		try {
			context.getInput().pressKey(InputConstants.KEY_U);
			context.waitForScreen(InventoryScreen.class);
			context.waitFor(mc -> menu(mc).getSlot(AccessorySlots.AMULET).isActive(), 60);
			context.waitTicks(2);
			context.getInput().pressKey(InputConstants.KEY_U);
			context.waitFor(mc -> mc.gui.screen() == null, 60);
		} finally {
			context.runOnClient(mc -> {
				VeldarKeys.ACCESSORIES.setKey(original);
				KeyMapping.resetMapping();
			});
		}
	}

	private static void exerciseScale(ClientGameTestContext context, TestSingleplayerContext world, int scale, int width, int height) {
		context.getInput().resizeWindow(width, height);
		context.runOnClient(mc -> mc.options.guiScale().set(scale));
		context.waitFor(mc -> mc.getWindow().getGuiScale() == scale, 60);
		world.getServer().runOnServer(server -> {
			var player = world.getConnection().getServerPlayer();
			player.inventoryMenu.getSlot(AccessorySlots.BELT).set(ItemStack.EMPTY);
			player.inventoryMenu.getSlot(AccessorySlots.AMULET).set(ItemStack.EMPTY);
			player.getInventory().setItem(0, new ItemStack(Accessories.BELT));
			player.getInventory().setItem(1, new ItemStack(Accessories.ACCUMULATION_AMULET));
		});
		context.waitFor(mc -> mc.gui.screen() == null && mc.player.getInventory().getItem(1).is(Accessories.ACCUMULATION_AMULET), 60);
		if (scale == 3) {
			context.getInput().pressKey(VeldarKeys.ACCESSORIES);
			context.waitForScreen(InventoryScreen.class);
			context.waitFor(mc -> menu(mc).getSlot(AccessorySlots.AMULET).isActive(), 60);
			context.waitTicks(2);
			context.getInput().pressKey(VeldarKeys.ACCESSORIES);
			context.waitFor(mc -> mc.gui.screen() == null, 60);
		}
		context.getInput().pressKey(options -> options.keyInventory);
		context.waitForScreen(InventoryScreen.class);
		var inventoryScreen = context.computeOnClient(mc -> (InventoryScreen) mc.gui.screen());
		context.waitFor(mc -> !menu(mc).getSlot(AccessorySlots.BELT).isActive(), 60);

		if (scale == 2) {
			int oldX = context.computeOnClient(mc -> accessoriesButton(inventoryScreen).getX());
			clickWidget(context, true);
			context.waitFor(mc -> accessoriesButton(inventoryScreen).getX() > oldX, 60);
			clickWidget(context, false);
			assertLayout(context);
			clickWidget(context, false);
			clickWidget(context, true);
		}

		shiftClickSlot(context, InventoryMenu.USE_ROW_SLOT_START + 1);
		context.waitFor(mc -> menu(mc).getSlot(InventoryMenu.INV_SLOT_START).getItem().is(Accessories.ACCUMULATION_AMULET), 60);
		check(context.computeOnClient(mc -> !menu(mc).getSlot(AccessorySlots.AMULET).hasItem()),
			"shift-click follows vanilla inventory routing while collapsed");

		moveCursor(context, new int[]{5, 5});
		context.takeScreenshot(TestScreenshotOptions.of("accessories-collapsed-scale-" + scale).disableCounterPrefix());
		clickWidget(context, false);
		context.waitFor(mc -> mc.gui.screen() == inventoryScreen && menu(mc).getSlot(AccessorySlots.AMULET).isActive(), 60);
		if (scale == 2) {
			int oldX = context.computeOnClient(mc -> accessoriesButton(inventoryScreen).getX());
			context.getInput().resizeWindow(width + 60, height);
			context.waitFor(mc -> mc.gui.screen() == inventoryScreen && menu(mc).getSlot(AccessorySlots.AMULET).isActive()
				&& accessoriesButton(inventoryScreen).getX() > oldX, 60);
			context.getInput().resizeWindow(width, height);
			context.waitFor(mc -> accessoriesButton(inventoryScreen).getX() == oldX, 60);
		}
		assertLayout(context);
		if (scale == 3) {
			clickWidget(context, true);
			context.waitFor(mc -> !accessoriesButton(inventoryScreen).visible && !menu(mc).getSlot(AccessorySlots.BELT).isActive(), 60);
			moveCursor(context, new int[]{(inventoryScreen.width - 147) / 2 + 40, (inventoryScreen.height - 166) / 2 + 18});
			context.getInput().pressMouse(InputConstants.MOUSE_BUTTON_LEFT);
			context.waitFor(mc -> mc.gui.screen().isInputCaptured(), 60);
			context.getInput().holdKeyFor(VeldarKeys.ACCESSORIES, 4);
			check(context.computeOnClient(mc -> mc.gui.screen() == inventoryScreen && mc.gui.screen().isInputCaptured()),
				"the recipe search consumes the accessory key");
			context.getInput().pressKey(InputConstants.KEY_ESCAPE);
			context.waitFor(mc -> mc.gui.screen() == inventoryScreen && menu(mc).getSlot(AccessorySlots.BELT).isActive(), 60);
			context.getInput().pressKey(VeldarKeys.ACCESSORIES);
			context.waitFor(mc -> mc.gui.screen() == null, 60);
			context.waitTicks(2);
			context.getInput().pressKey(VeldarKeys.ACCESSORIES);
			context.waitForScreen(InventoryScreen.class);
			context.waitFor(mc -> menu(mc).getSlot(AccessorySlots.BELT).isActive(), 60);
			moveToSlot(context, AccessorySlots.AMULET);
			context.takeScreenshot(TestScreenshotOptions.of("accessories-empty-hints").disableCounterPrefix());
		}

		var equipmentScreen = context.computeOnClient(mc -> (InventoryScreen) mc.gui.screen());
		clickSlot(context, InventoryMenu.USE_ROW_SLOT_START);
		context.waitFor(mc -> menu(mc).getCarried().is(Accessories.BELT), 60);
		clickSlot(context, AccessorySlots.BELT);
		waitForItem(context, AccessorySlots.BELT, Accessories.BELT);

		shiftClickSlot(context, InventoryMenu.INV_SLOT_START);
		waitForItem(context, AccessorySlots.AMULET, Accessories.ACCUMULATION_AMULET);
		shiftClickSlot(context, AccessorySlots.AMULET);
		context.waitFor(mc -> !menu(mc).getSlot(AccessorySlots.AMULET).hasItem(), 60);
		int returnedAmulet = context.computeOnClient(mc -> menu(mc).slots.stream()
			.filter(slot -> slot.getItem().is(Accessories.ACCUMULATION_AMULET)).findFirst().orElseThrow().index);
		clickSlot(context, returnedAmulet);
		context.waitFor(mc -> menu(mc).getCarried().is(Accessories.ACCUMULATION_AMULET), 60);
		clickSlot(context, AccessorySlots.AMULET);
		waitForItem(context, AccessorySlots.AMULET, Accessories.ACCUMULATION_AMULET);
		moveCursor(context, new int[]{5, 5});
		context.takeScreenshot(TestScreenshotOptions.of("accessories-expanded-scale-" + scale).disableCounterPrefix());
		world.getServer().runOnServer(server -> {
			var player = world.getConnection().getServerPlayer();
			check(player.containerMenu == player.inventoryMenu && Accessories.hasBelt(player) && Accessories.hasAccumulation(player),
				"both through-screen moves reach the ordinary server inventory");
		});

		clickWidget(context, false);
		context.waitFor(mc -> mc.gui.screen() == equipmentScreen && !menu(mc).getSlot(AccessorySlots.AMULET).isActive(), 60);
		if (scale == 2) clickWidget(context, true);
		context.getInput().pressKey(options -> options.keyInventory);
		context.waitFor(mc -> mc.gui.screen() == null, 60);
	}

	private static void assertLayout(ClientGameTestContext context) {
		context.runOnClient(mc -> {
			var screen = (InventoryScreen) mc.gui.screen();
			var button = accessoriesButton(screen);
			int left = button.getX() - AccessoryToggleButton.X;
			int top = button.getY() - AccessoryToggleButton.Y;
			check(left >= 0 && top >= 0 && left + 176 <= screen.width && top + 166 <= screen.height,
				"the inventory is in the viewport");
			var slots = screen.getMenu().slots;
			for (int index : new int[]{AccessorySlots.AMULET, AccessorySlots.BELT}) {
				var slot = slots.get(index);
				check(slot.x - 1 >= 75 && slot.x + 17 <= 97 && slot.y + 17 < 62,
					"the accessory slot frame clears the portrait, crafting area and offhand");
				for (int otherIndex = 0; otherIndex < index; otherIndex++) {
					var other = slots.get(otherIndex);
					check(Math.abs(slot.x - other.x) >= 18 || Math.abs(slot.y - other.y) >= 18,
						"accessory slot mouse regions clear ordinary slots and each other");
				}
			}
			var belt = slots.get(AccessorySlots.BELT);
			var amulet = slots.get(AccessorySlots.AMULET);
			check(amulet.x == belt.x && belt.y - amulet.y == 18, "the slots form one compact amulet-then-belt column");
			check(button.getRight() - left <= 75 && button.getBottom() - top < belt.y,
				"the button is in the top-right corner of the portrait");
		});
	}

	private static AccessoryToggleButton accessoriesButton(InventoryScreen screen) {
		return screen.children().stream().filter(AccessoryToggleButton.class::isInstance)
			.map(AccessoryToggleButton.class::cast).findFirst().orElseThrow();
	}

	private static void clickWidget(ClientGameTestContext context, boolean recipe) {
		var point = context.computeOnClient(mc -> {
			var screen = (InventoryScreen) mc.gui.screen();
			Button button = recipe ? screen.children().stream().filter(ImageButton.class::isInstance)
				.map(ImageButton.class::cast).findFirst().orElseThrow() : accessoriesButton(screen);
			return new int[]{button.getX() + button.getWidth() / 2, button.getY() + button.getHeight() / 2};
		});
		moveCursor(context, point);
		context.getInput().pressMouse(InputConstants.MOUSE_BUTTON_LEFT);
	}

	private static void clickSlot(ClientGameTestContext context, int index) {
		moveToSlot(context, index);
		context.getInput().pressMouse(InputConstants.MOUSE_BUTTON_LEFT);
	}

	private static void shiftClickSlot(ClientGameTestContext context, int index) {
		moveToSlot(context, index);
		shiftClickAtCursor(context);
	}

	private static void shiftClickAtCursor(ClientGameTestContext context) {
		context.runOnClient(mc -> {
			var window = mc.getWindow();
			double x = mc.mouseHandler.xpos() * window.getGuiScaledWidth() / window.getScreenWidth();
			double y = mc.mouseHandler.ypos() * window.getGuiScaledHeight() / window.getScreenHeight();
			// Fabric's synthetic mouse input always supplies zero modifiers. Supply SDL Shift to the real screen handler.
			var click = new MouseButtonEvent(x, y, new MouseButtonInfo(InputConstants.MOUSE_BUTTON_LEFT, InputConstants.MOD_SHIFT));
			var screen = mc.gui.screen();
			screen.mouseClicked(click, false);
			screen.mouseReleased(click);
		});
	}

	private static void moveToSlot(ClientGameTestContext context, int index) {
		var point = context.computeOnClient(mc -> {
			var screen = (InventoryScreen) mc.gui.screen();
			var slot = screen.getMenu().getSlot(index);
			var button = accessoriesButton(screen);
			return new int[]{button.getX() - AccessoryToggleButton.X + slot.x + 8,
				button.getY() - AccessoryToggleButton.Y + slot.y + 8};
		});
		moveCursor(context, point);
	}

	private static void moveCursor(ClientGameTestContext context, int[] gui) {
		var point = context.computeOnClient(mc -> {
			var window = mc.getWindow();
			return new double[]{gui[0] * (double) window.getScreenWidth() / window.getGuiScaledWidth(),
				gui[1] * (double) window.getScreenHeight() / window.getGuiScaledHeight()};
		});
		context.getInput().setCursorPos(point[0], point[1]);
		context.waitTicks(1);
	}

	private static InventoryMenu menu(Minecraft client) {
		return ((InventoryScreen) client.gui.screen()).getMenu();
	}

	private static void waitForItem(ClientGameTestContext context, int slot, Item item) {
		context.waitFor(mc -> menu(mc).getSlot(slot).getItem().is(item), 60);
	}

	private static void check(boolean condition, String detail) {
		if (!condition) throw new AssertionError(detail);
	}

	private static void transferWithRightClick(ClientGameTestContext context, TestSingleplayerContext world) {
		var recipient = world.getServer().computeOnServer(server -> {
			var donor = world.getConnection().getServerPlayer();
			BlockPos start = donor.blockPosition().above(15);
			for (BlockPos floor : BlockPos.betweenClosed(start.offset(-2, -1, -2), start.offset(3, -1, 2))) {
				donor.level().setBlockAndUpdate(floor, Blocks.STONE.defaultBlockState());
			}
			Vec3 feet = Vec3.atBottomCenterOf(start);
			donor.closeContainer();
			donor.teleportTo(feet.x, feet.y, feet.z);
			var target = TestUtil.connect(donor.level(), feet.add(1.5, 0, 0), "EtherRecipient");
			target.player().setGameMode(GameType.SURVIVAL);
			target.player().connection.handleAcceptPlayerLoad(new ServerboundPlayerLoadedPacket());
			target.player().connection.handlePlayerInput(new ServerboundPlayerInputPacket(
				new Input(false, false, false, false, false, true, false)));
			return target;
		});
		try {
			var id = recipient.player().getUUID();
			context.waitFor(mc -> mc.gui.screen() == null && mc.level.getPlayerByUUID(id) != null
				&& mc.player.distanceToSqr(mc.level.getPlayerByUUID(id)) < 4, 80);
			context.getInput().holdShift();
			context.runOnClient(mc -> {
				var target = mc.level.getPlayerByUUID(id);
				mc.player.lookAt(EntityAnchorArgument.Anchor.EYES, target.position().add(0, 1, 0));
			});
			context.waitFor(mc -> mc.player.isShiftKeyDown() && mc.hitResult instanceof EntityHitResult hit
				&& hit.getEntity().getUUID().equals(id), 60);
			world.getServer().runOnServer(server -> {
				ManaService.set(recipient.player(), 0);
				Accessories.setAccumulation(world.getConnection().getServerPlayer(), 500);
			});
			context.getInput().pressKey(options -> options.keyUse);
			context.waitTicks(5);
			world.getServer().runOnServer(server -> {
				var donor = world.getConnection().getServerPlayer();
				if (Accessories.accumulation(donor) != 0 || ManaService.centi(recipient.player()) < 500) {
					throw new AssertionError("an ordinary crouching right-click transfers Ether between the two connected players");
				}
			});
		} finally {
			context.getInput().releaseShift();
			world.getServer().runOnServer(server -> recipient.leave());
		}
	}

	private static void checkBlockedRequests(ClientGameTestContext context, TestSingleplayerContext world) {
		world.getServer().runOnServer(server -> {
			var player = world.getConnection().getServerPlayer();
			player.openMenu(new SimpleMenuProvider((id, inventory, owner) -> ChestMenu.oneRow(id, inventory),
				Component.literal("Test chest")));
		});
		context.waitForScreen(ContainerScreen.class);
		context.runOnClient(mc -> ClientPlayNetworking.send(new AccessoriesExpandedPayload(true)));
		context.waitTicks(5);
		world.getServer().runOnServer(server -> {
			var player = world.getConnection().getServerPlayer();
			check(player.containerMenu instanceof ChestMenu, "the expansion request cannot replace an open container");
			check(!AccessoryInventory.of(player.inventoryMenu).veldar$accessoriesActive(), "an open chest disables accessory actions");
			player.closeContainer();
			player.setGameMode(GameType.SPECTATOR);
		});
		context.waitFor(mc -> mc.player.isSpectator() && mc.gui.screen() == null, 60);
		context.runOnClient(mc -> ClientPlayNetworking.send(new AccessoriesExpandedPayload(true)));
		context.waitTicks(5);
		world.getServer().runOnServer(server -> {
			var player = world.getConnection().getServerPlayer();
			check(!AccessoryInventory.of(player.inventoryMenu).veldar$accessoriesActive(), "a spectator cannot activate accessory slots");
			check(player.containerMenu == player.inventoryMenu, "a spectator cannot open an accessory container");
		});
	}

	private static void checkCreativeInventory(ClientGameTestContext context, TestSingleplayerContext world) {
		world.getServer().runOnServer(server -> {
			var player = world.getConnection().getServerPlayer();
			player.getInventory().setItem(0, new ItemStack(Items.DIAMOND));
			player.setGameMode(GameType.CREATIVE);
		});
		context.waitFor(mc -> mc.player.hasInfiniteMaterials() && mc.player.getInventory().getItem(0).is(Items.DIAMOND), 60);
		context.getInput().pressKey(options -> options.keyInventory);
		context.waitForScreen(CreativeModeInventoryScreen.class);
		var inventoryTab = CreativeModeTabs.tabs().stream()
			.filter(tab -> tab.getType() == CreativeModeTab.Type.INVENTORY).findFirst().orElseThrow();
		var destroy = context.computeOnClient(mc -> {
			var screen = (CreativeModeInventoryScreen) mc.gui.screen();
			int left = (screen.width - 195) / 2;
			int top = (screen.height - 136) / 2;
			int column = inventoryTab.column();
			int x = inventoryTab.isAlignedRight() ? 196 - 27 * (7 - column) : 27 * column;
			int y = inventoryTab.row() == CreativeModeTab.Row.TOP ? -32 : 136;
			return new int[]{left + x + 12, top + y + 15};
		});
		moveCursor(context, destroy);
		context.getInput().pressMouse(InputConstants.MOUSE_BUTTON_LEFT);
		context.waitFor(mc -> ((AbstractContainerScreen<?>) mc.gui.screen()).getMenu().slots.size() == AccessorySlots.AMULET + 1, 60);
		var trashSlot = context.computeOnClient(mc -> {
			var screen = (AbstractContainerScreen<?>) mc.gui.screen();
			var slot = screen.getMenu().getSlot(AccessorySlots.AMULET);
			return new int[]{(screen.width - 195) / 2 + slot.x + 8, (screen.height - 136) / 2 + slot.y + 8};
		});
		moveCursor(context, trashSlot);
		shiftClickAtCursor(context);
		context.waitFor(mc -> mc.player.getInventory().getItem(0).isEmpty(), 60);
		check(context.computeOnClient(mc -> mc.player.inventoryMenu.getSlot(AccessorySlots.AMULET).getItem()
			.is(Accessories.ACCUMULATION_AMULET)), "creative shift-delete leaves accessory slots intact on the client");
		context.getInput().pressKey(options -> options.keyInventory);
		context.waitFor(mc -> mc.gui.screen() == null, 60);
		world.getServer().runOnServer(server -> {
			var player = world.getConnection().getServerPlayer();
			check(Accessories.hasBelt(player) && Accessories.hasAccumulation(player), "creative inventory preserves equipment");
		});
	}
}
