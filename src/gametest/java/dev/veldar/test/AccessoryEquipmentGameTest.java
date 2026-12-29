package dev.veldar.test;

import net.minecraft.core.component.DataComponents;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.ProblemReporter;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.inventory.InventoryMenu;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.level.storage.TagValueInput;
import net.minecraft.world.level.storage.TagValueOutput;

import net.fabricmc.fabric.api.gametest.v1.GameTest;

import dev.veldar.accessory.Accessories;
import dev.veldar.accessory.AccessoryInventory;
import dev.veldar.accessory.AccessorySlots;
import dev.veldar.mana.ManaRules;
import dev.veldar.mana.ManaService;
import eu.pb4.graves.GravesApi;

public final class AccessoryEquipmentGameTest {
	@GameTest
	public void slotsApplyTypeQuantityAndOwnership(GameTestHelper helper) {
		var player = TestUtil.fakePlayer(helper, GameType.SURVIVAL);
		var other = TestUtil.fakePlayer(helper, GameType.SURVIVAL);
		var menu = open(player);
		AccessoryInventory.of(menu).veldar$setAccessoriesExpanded(false);
		menu.setCarried(new ItemStack(Accessories.BELT));
		menu.clicked(AccessorySlots.BELT, 0, ContainerInput.PICKUP, player);
		helper.assertFalse(Accessories.hasBelt(player), "a collapsed slot refuses an accessory");
		helper.assertTrue(menu.getCarried().is(Accessories.BELT), "a collapsed slot keeps the cursor untouched");
		AccessoryInventory.of(menu).veldar$setAccessoriesExpanded(true);
		menu.setCarried(new ItemStack(Items.DIAMOND));
		menu.clicked(AccessorySlots.BELT, 0, ContainerInput.PICKUP, player);
		helper.assertTrue(menu.getSlot(AccessorySlots.BELT).getItem().isEmpty(), "a diamond does not fit on the belt");
		helper.assertTrue(menu.getCarried().is(Items.DIAMOND), "the diamond stays on the cursor");

		menu.setCarried(new ItemStack(Accessories.BELT, 2));
		menu.clicked(AccessorySlots.BELT, 0, ContainerInput.PICKUP, other);
		helper.assertFalse(Accessories.hasBelt(player), "a different player cannot operate this menu");
		menu.clicked(AccessorySlots.BELT, 0, ContainerInput.PICKUP, player);
		helper.assertValueEqual(menu.getCarried().getCount(), 1, "the cursor keeps the excess");
		helper.assertValueEqual(menu.getSlot(AccessorySlots.BELT).getItem().getCount(), 1, "the belt slot accepts one");
		menu.setCarried(ItemStack.EMPTY);

		player.getInventory().setItem(0, new ItemStack(Accessories.ACCUMULATION_AMULET));
		menu.clicked(InventoryMenu.USE_ROW_SLOT_START, 0, ContainerInput.QUICK_MOVE, player);
		helper.assertTrue(Accessories.hasBelt(player) && Accessories.hasAccumulation(player), "the two items equip together");
		helper.assertTrue(player.getInventory().getItem(0).isEmpty(), "shift-click moves the one amulet");
		Accessories.setAccumulation(player, 600);
		menu.setCarried(new ItemStack(Items.DIAMOND));
		menu.clicked(AccessorySlots.AMULET, 0, ContainerInput.PICKUP, player);
		helper.assertValueEqual(Accessories.accumulation(player), 600, "a rejected click keeps the charge");
		menu.setCarried(ItemStack.EMPTY);

		for (int slot = 0; slot < 36; slot++) player.getInventory().setItem(slot, new ItemStack(Items.DIAMOND, 64));
		menu.clicked(AccessorySlots.AMULET, 0, ContainerInput.QUICK_MOVE, player);
		helper.assertValueEqual(Accessories.accumulation(player), 600, "a full inventory prevents unequipping");
		player.getInventory().setItem(0, ItemStack.EMPTY);
		menu.clicked(AccessorySlots.AMULET, 0, ContainerInput.QUICK_MOVE, player);
		helper.assertTrue(player.getInventory().getItem(0).is(Accessories.ACCUMULATION_AMULET), "shift-click returns it to inventory");
		helper.assertValueEqual(Accessories.accumulation(player), 0, "unequipping clears the charge");

		player.containerMenu = ChestMenu.oneRow(1, player.getInventory());
		menu.clicked(AccessorySlots.BELT, 0, ContainerInput.PICKUP, player);
		helper.assertTrue(Accessories.hasBelt(player), "a stale menu cannot take equipment");
		player.containerMenu = menu;
		player.setHealth(0);
		menu.clicked(AccessorySlots.BELT, 0, ContainerInput.PICKUP, player);
		helper.assertTrue(Accessories.hasBelt(player), "a dead player cannot use the menu");
		helper.succeed();
	}

	@GameTest
	public void accessoriesRoundTripThroughPlayerSave(GameTestHelper helper) {
		var player = TestUtil.fakePlayer(helper, GameType.SURVIVAL);
		equip(player);
		TagValueOutput output = TagValueOutput.createWithContext(ProblemReporter.DISCARDING, TestUtil.regs(helper));
		player.saveWithoutId(output);
		var loaded = TestUtil.fakePlayer(helper, GameType.SURVIVAL);
		loaded.load(TagValueInput.create(ProblemReporter.DISCARDING, TestUtil.regs(helper), output.buildResult()));
		var menu = open(loaded);
		helper.assertTrue(Accessories.hasBelt(loaded) && Accessories.hasAccumulation(loaded), "both slots survive player serialization");
		helper.assertValueEqual(Accessories.accumulation(loaded), 875, "the stored charge survives player serialization");
		helper.assertValueEqual(menu.getSlot(AccessorySlots.BELT).getItem().getHoverName().getString(), "Test belt", "belt keeps its components");
		helper.succeed();
	}

	@GameTest
	public void obeliskCapturesAndRestoresAccessories(GameTestHelper helper) {
		var server = helper.getLevel().getServer();
		var connected = ObeliskTestUtil.survivor(helper, 3.5, 1, 3.5);
		ServerPlayer player = connected.player();
		try {
			equip(player);
			ObeliskTestUtil.die(player);
			var grave = ObeliskTestUtil.only(helper, player);
			helper.assertValueEqual(ManaService.maxCenti(player), ManaRules.reserve(player) * 100, "death removes the flask bonus");
			var counts = ObeliskTestUtil.counts(grave);
			helper.assertValueEqual(counts.getOrDefault(Accessories.BELT, 0), 1, "one belt in the obelisk");
			helper.assertValueEqual(counts.getOrDefault(Accessories.ACCUMULATION_AMULET, 0), 1, "one amulet in the obelisk");
			helper.assertFalse(Accessories.hasBelt(player) || Accessories.hasAccumulation(player), "both captured slots are empty");
			player = server.getPlayerList().respawn(player, false, Entity.RemovalReason.KILLED);
			helper.assertFalse(Accessories.hasBelt(player) || Accessories.hasAccumulation(player), "respawning does not clone grave equipment");
			int respawnEther = ManaService.centi(player);
			grave.quickEquip(player);
			helper.assertTrue(Accessories.hasBelt(player) && Accessories.hasAccumulation(player), "restore equips both accessories");
			helper.assertValueEqual(Accessories.accumulation(player), 0, "the returned amulet starts empty");
			helper.assertValueEqual(ManaService.maxCenti(player), (ManaRules.reserve(player) + 20) * 100, "restoring the belt restores capacity");
			helper.assertValueEqual(ManaService.centi(player), respawnEther, "restoring the belt adds no Ether");
			helper.assertTrue(grave.isRemoved(), "both stacks left the grave");
			helper.assertFalse(player.getInventory().hasAnyMatching(stack -> stack.is(Accessories.BELT)
				|| stack.is(Accessories.ACCUMULATION_AMULET)), "no copies return to the ordinary inventory");
		} finally {
			ObeliskTestUtil.dispose(server, player);
			server.getPlayerList().remove(player);
		}
		helper.succeed();
	}

	@GameTest
	public void obeliskLeavesAnEquippedReplacementInItsSlot(GameTestHelper helper) {
		var server = helper.getLevel().getServer();
		var connected = ObeliskTestUtil.survivor(helper, 3.5, 1, 3.5);
		ServerPlayer player = connected.player();
		try {
			equip(player);
			ObeliskTestUtil.die(player);
			var grave = ObeliskTestUtil.only(helper, player);
			player = server.getPlayerList().respawn(player, false, Entity.RemovalReason.KILLED);
			var replacement = player.inventoryMenu.getSlot(AccessorySlots.AMULET);
			replacement.set(new ItemStack(Accessories.ACCUMULATION_AMULET));
			Accessories.setAccumulation(player, 400);

			grave.quickEquip(player);
			helper.assertTrue(Accessories.hasBelt(player), "the free belt slot is restored");
			helper.assertValueEqual(Accessories.accumulation(player), 400, "return leaves the equipped amulet and its charge intact");
			helper.assertTrue(player.getInventory().hasAnyMatching(stack -> stack.is(Accessories.ACCUMULATION_AMULET)),
				"the recovered amulet goes to ordinary inventory");
			helper.assertTrue(grave.isRemoved(), "both accessories left the only obelisk");
		} finally {
			ObeliskTestUtil.dispose(server, player);
			server.getPlayerList().remove(player);
		}
		helper.succeed();
	}

	@GameTest
	@SuppressWarnings("removal")
	public void aliveRespawnKeepsChargeAndKeepInventoryDeathClearsIt(GameTestHelper helper) {
		var server = helper.getLevel().getServer();
		var connected = ObeliskTestUtil.survivor(helper, 3.5, 1, 3.5);
		ServerPlayer player = connected.player();
		var rules = server.getGameRules();
		boolean before = rules.get(GameRules.KEEP_INVENTORY);
		try {
			equip(player);
			player = server.getPlayerList().respawn(player, true, Entity.RemovalReason.CHANGED_DIMENSION);
			helper.assertTrue(Accessories.hasBelt(player) && Accessories.hasAccumulation(player), "a living player keeps the equipment");
			helper.assertValueEqual(Accessories.accumulation(player), 875, "an alive respawn preserves charge");

			rules.set(GameRules.KEEP_INVENTORY, true, server);
			player.connection.handleAcceptPlayerLoad(new net.minecraft.network.protocol.game.ServerboundPlayerLoadedPacket());
			ObeliskTestUtil.die(player);
			player = server.getPlayerList().respawn(player, false, Entity.RemovalReason.KILLED);
			helper.assertTrue(Accessories.hasBelt(player) && Accessories.hasAccumulation(player), "keepInventory preserves both items");
			helper.assertValueEqual(Accessories.accumulation(player), 0, "death clears the charge");
			helper.assertTrue(GravesApi.getGravesOf(player.getUUID()).isEmpty(), "no obelisk with keepInventory");
		} finally {
			rules.set(GameRules.KEEP_INVENTORY, before, server);
			ObeliskTestUtil.dispose(server, player);
			server.getPlayerList().remove(player);
		}
		helper.succeed();
	}

	private static InventoryMenu open(ServerPlayer player) {
		InventoryMenu menu = player.inventoryMenu;
		AccessoryInventory.of(menu).veldar$setAccessoriesExpanded(true);
		return menu;
	}

	private static void equip(ServerPlayer player) {
		InventoryMenu menu = open(player);
		ItemStack belt = new ItemStack(Accessories.BELT);
		belt.set(DataComponents.CUSTOM_NAME, Component.literal("Test belt"));
		menu.getSlot(AccessorySlots.BELT).set(belt);
		menu.getSlot(AccessorySlots.AMULET).set(new ItemStack(Accessories.ACCUMULATION_AMULET));
		Accessories.setAccumulation(player, 875);
	}
}
