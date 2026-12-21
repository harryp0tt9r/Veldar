package dev.veldar.test;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import net.minecraft.core.BlockPos;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.inventory.AnvilMenu;
import net.minecraft.world.level.GameType;
import net.minecraft.world.phys.Vec3;
import net.minecraft.core.component.DataComponents;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ServerboundPlayerLoadedPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.inventory.ContainerLevelAccess;
import net.minecraft.world.inventory.CraftingMenu;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.ItemAttributeModifiers;
import net.minecraft.world.level.block.Blocks;

import net.fabricmc.fabric.api.entity.FakePlayer;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerEntityEvents;
import net.fabricmc.fabric.api.gametest.v1.GameTest;

import dev.veldar.access.AccessResult;
import dev.veldar.access.AccessService;
import dev.veldar.artifact.ArtifactData;
import dev.veldar.artifact.ArtifactSchema;
import dev.veldar.artifact.Artifacts;
import dev.veldar.artifact.Grant;
import dev.veldar.artifact.Notch;
import dev.veldar.artifact.VeldarSeason;
import dev.veldar.item.VeldarBlocks;
import dev.veldar.item.VeldarComponents;
import dev.veldar.sensitive.FolderBoltTestDriver;
import dev.veldar.sensitive.SensitiveKind;
import dev.veldar.item.VeldarItems;
import dev.veldar.mana.DripService;
import dev.veldar.mana.ManaRules;
import dev.veldar.mana.ManaService;
import dev.veldar.mana.reserve.ReserveSource;
import dev.veldar.mana.reserve.ReserveSources;
import dev.veldar.master.MasterService;

public class VeladiumArmorGameTest {
	private record Piece(Item item, EquipmentSlot slot, Item iron, Item diamond, double defence, List<String> pattern) {
	}

	private static final List<Piece> PIECES = List.of(
		new Piece(VeldarItems.VELADIUM_HELMET, EquipmentSlot.HEAD, Items.IRON_HELMET, Items.DIAMOND_HELMET, 2, List.of("VVV", "V V")),
		new Piece(VeldarItems.VELADIUM_CHESTPLATE, EquipmentSlot.CHEST, Items.IRON_CHESTPLATE, Items.DIAMOND_CHESTPLATE, 7, List.of("V V", "VVV", "VVV")),
		new Piece(VeldarItems.VELADIUM_LEGGINGS, EquipmentSlot.LEGS, Items.IRON_LEGGINGS, Items.DIAMOND_LEGGINGS, 5, List.of("VVV", "V V", "V V")),
		new Piece(VeldarItems.VELADIUM_BOOTS, EquipmentSlot.FEET, Items.IRON_BOOTS, Items.DIAMOND_BOOTS, 2, List.of("V V", "V V"))
	);

	@GameTest
	public void crucibleGearUpgradesKeepOldGearAndCannotStack(GameTestHelper helper) {
		BlockPos centre = new BlockPos(3, 1, 3);
		helper.setBlock(centre, VeldarBlocks.CRUCIBLE);
		var crucible = CrucibleTestUtil.crucible(helper, centre);
		var connection = new TestUtil.Connected[] { TestUtil.connect(helper) };
		helper.runBeforeTestEnd(() -> connection[0].leave());
		var player = connection[0].player();
		readyForCombat(player);
		var old = TestUtil.roundTripNbt(helper, new ItemStack(VeldarItems.VELADIUM_CHESTPLATE));
		old.setDamageValue(42);
		old.set(DataComponents.CUSTOM_NAME, Component.literal("Pre-existing cuirass"));
		player.setItemSlot(EquipmentSlot.CHEST, old.copy());
		var folder = SensitiveKind.FOLDER.type().create(helper.getLevel(), EntitySpawnReason.COMMAND);
		Vec3 victim = helper.absoluteVec(new Vec3(4.5, 1, 4.5));
		double base = folderImpulse(helper, player, folder, victim, true);

		player.setItemInHand(InteractionHand.MAIN_HAND, old.copy());
		helper.assertTrue(CrucibleTestUtil.click(helper, player, centre).consumesAction(), "place the old armor");
		var buckles = new ItemStack(VeldarItems.GUARD_BUCKLE, 2);
		player.setItemInHand(InteractionHand.MAIN_HAND, buckles);
		helper.assertTrue(CrucibleTestUtil.click(helper, player, centre).consumesAction(), "install a buckle");
		helper.assertValueEqual(buckles.getCount(), 1, "one buckle spent");
		helper.assertFalse(CrucibleTestUtil.click(helper, player, centre).consumesAction(), "repeat installation refused");
		helper.assertValueEqual(buckles.getCount(), 1, "repeat takes nothing");
		var upgraded = TestUtil.roundTripNbt(helper, CrucibleTestUtil.freshCrucible(helper, crucible).getItem());
		helper.assertValueEqual(upgraded.getDamageValue(), 42, "damage is preserved");
		helper.assertValueEqual(upgraded.get(DataComponents.CUSTOM_NAME), old.get(DataComponents.CUSTOM_NAME), "name is preserved");
		player.setItemSlot(EquipmentSlot.CHEST, upgraded);
		connection[0] = ManaTestUtil.relogKeepingInventory(helper, connection[0]);
		player = connection[0].player();
		readyForCombat(player);
		helper.assertTrue(ItemStack.isSameItemSameComponents(upgraded, player.getItemBySlot(EquipmentSlot.CHEST)),
			"the fitted chestplate was restored from player data");
		double buckled = folderImpulse(helper, player, folder, victim, true);
		helper.assertTrue(base > 0 && Math.abs(buckled / base - .70) < .0001,
			"Folder melee on the ground applies 70% of the ordinary impulse: " + base + " vs " + buckled);
		double airBuckled = folderImpulse(helper, player, folder, victim, false);
		player.setItemSlot(EquipmentSlot.CHEST, old);
		double airOrdinary = folderImpulse(helper, player, folder, victim, false);
		helper.assertTrue(airOrdinary > 0 && Math.abs(airBuckled - airOrdinary) < .0001,
			"ordinary and upgraded armor receive the same airborne impulse");

		crucible.takeItem(player.getUUID(), false).orElseThrow();
		ItemStack shield = new ItemStack(Items.SHIELD);
		int vanilla = shield.getMaxDamage();
		shield.setDamageValue(56);
		player.setItemInHand(InteractionHand.MAIN_HAND, shield);
		helper.assertTrue(CrucibleTestUtil.click(helper, player, centre).consumesAction(), "place the shield");
		ItemStack shells = new ItemStack(VeldarItems.SHELL_FRAGMENT, 2);
		player.setItemInHand(InteractionHand.MAIN_HAND, shells);
		helper.assertTrue(CrucibleTestUtil.click(helper, player, centre).consumesAction(), "reinforce the shield");
		helper.assertFalse(CrucibleTestUtil.click(helper, player, centre).consumesAction(), "repeat reinforcement refused");
		helper.assertValueEqual(shells.getCount(), 1, "only one shell fragment spent");
		ItemStack reinforced = TestUtil.roundTripNbt(helper, crucible.getItem());
		helper.assertValueEqual(reinforced.getMaxDamage(), vanilla + 112, "reinforcement survives serialization");
		helper.assertValueEqual(reinforced.getDamageValue(), 56, "reinforcement preserves existing wear");
		helper.succeed();
	}

	private static void readyForCombat(ServerPlayer player) {
		player.setGameMode(GameType.SURVIVAL);
		player.connection.handleAcceptPlayerLoad(new ServerboundPlayerLoadedPacket());
	}

	private static double folderImpulse(GameTestHelper helper, ServerPlayer player,
			net.minecraft.world.entity.Mob folder, Vec3 victim, boolean grounded) {
		player.setPos(victim);
		player.setDeltaMovement(Vec3.ZERO);
		player.setOnGround(grounded);
		player.damageCooldownTime = 0;
		player.setHealth(player.getMaxHealth());
		folder.setPos(victim.add(-1, 0, 0));
		helper.assertTrue(folder.doHurtTarget(helper.getLevel(), player), "Folder melee must hit the player");
		return player.getDeltaMovement().horizontalDistance();
	}

	@GameTest
	public void guardBuckleReducesTheActualFolderBolt(GameTestHelper helper) {
		BlockPos centre = new BlockPos(3, 1, 3);
		helper.setBlock(centre, VeldarBlocks.CRUCIBLE);
		var smith = TestUtil.fakePlayer(helper, GameType.SURVIVAL);
		var crucible = CrucibleTestUtil.crucible(helper, centre);
		var plain = new ItemStack(VeldarItems.VELADIUM_CHESTPLATE);
		smith.setItemInHand(InteractionHand.MAIN_HAND, plain.copy());
		helper.assertTrue(CrucibleTestUtil.click(helper, smith, centre).consumesAction(), "place chestplate");
		smith.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(VeldarItems.GUARD_BUCKLE));
		helper.assertTrue(CrucibleTestUtil.click(helper, smith, centre).consumesAction(), "install buckle");

		var normal = TestUtil.connect(helper);
		var treated = TestUtil.connect(helper);
		helper.runBeforeTestEnd(normal::leave);
		helper.runBeforeTestEnd(treated::leave);
		var folder = SensitiveKind.FOLDER.type().create(helper.getLevel(), EntitySpawnReason.COMMAND);
		folder.setPos(helper.absoluteVec(new Vec3(1.5, 1, 1.5)));
		var players = List.of(normal.player(), treated.player());
		var armor = List.of(plain, TestUtil.roundTripNbt(helper, crucible.getItem()));
		for (int i = 0; i < players.size(); i++) {
			var player = players.get(i);
			BlockPos floor = new BlockPos(4, 0, 1 + 3 * i);
			helper.setBlock(floor, Blocks.STONE);
			readyForCombat(player);
			player.setPos(helper.absoluteVec(Vec3.atBottomCenterOf(floor.above())));
			player.setDeltaMovement(Vec3.ZERO);
			player.setOnGround(true);
			player.setItemSlot(EquipmentSlot.CHEST, armor.get(i));
			FolderBoltTestDriver.launchAcross(helper.getLevel(), folder, player.position().add(0, 1, 0));
		}
		helper.succeedWhen(() -> {
			var a = normal.player();
			var b = treated.player();
			helper.assertTrue(a.getHealth() < 20 && b.getHealth() < 20, "both projectiles hit");
			double base = a.getDeltaMovement().horizontalDistance();
			double buckled = b.getDeltaMovement().horizontalDistance();
			helper.assertTrue(base > 0 && Math.abs(buckled / base - .70) < .03,
				"Folder projectile on the ground has 70% of the ordinary impulse: " + base + " vs " + buckled);
		});
	}

	@GameTest
	public void sensitiveThreadRepairsOrdinaryVeladiumInAnvil(GameTestHelper helper) {
		var player = TestUtil.fakePlayer(helper, GameType.SURVIVAL);
		for (Piece piece : PIECES) {
			ItemStack oldArmor = TestUtil.roundTripNbt(helper, new ItemStack(piece.item()));
			oldArmor.setDamageValue(100);
			var menu = new AnvilMenu(0, player.getInventory());
			menu.getSlot(AnvilMenu.INPUT_SLOT).set(oldArmor);
			menu.getSlot(AnvilMenu.ADDITIONAL_SLOT).set(new ItemStack(VeldarItems.SENSITIVE_THREAD));
			var result = menu.getSlot(AnvilMenu.RESULT_SLOT).getItem();
			helper.assertTrue(result.is(piece.item()), "anvil repairs " + piece.item());
			helper.assertValueEqual(result.getDamageValue(), Math.max(0, 100 - oldArmor.getMaxDamage() / 4),
				"one thread restores up to one quarter of maximum durability");
		}
		helper.succeed();
	}

	@GameTest
	public void craftAndUnpackVeladiumBlocks(GameTestHelper helper) {
		TestUtil.Connected connection = TestUtil.connect(helper);
		try {
			var player = connection.player();
			BlockPos table = new BlockPos(1, 1, 1);
			helper.setBlock(table, Blocks.CRAFTING_TABLE);
			CraftingMenu menu = new CraftingMenu(1, player.getInventory(),
				ContainerLevelAccess.create(helper.getLevel(), helper.absolutePos(table)));
			for (var slot : menu.getInputGridSlots()) slot.set(new ItemStack(VeldarItems.VELADIUM_INGOT, 3));
			for (int batch = 0; batch < 3; batch++) {
				helper.assertTrue(menu.quickMoveStack(player, CraftingMenu.RESULT_SLOT).is(VeldarItems.VELADIUM_BLOCK),
					"the vanilla table crafts the spire material");
			}
			helper.assertValueEqual(player.getInventory().countItem(VeldarItems.VELADIUM_BLOCK), 3, "27 ingots make three blocks");
			helper.assertTrue(menu.getInputGridSlots().stream().allMatch(slot -> slot.getItem().isEmpty()), "no ingots remain in the grid");
			int slot = player.getInventory().findSlotMatchingItem(new ItemStack(VeldarItems.VELADIUM_BLOCK));
			menu.getInputGridSlots().getFirst().set(player.getInventory().removeItem(slot, 1));
			menu.quickMoveStack(player, CraftingMenu.RESULT_SLOT);
			helper.assertValueEqual(player.getInventory().countItem(VeldarItems.VELADIUM_INGOT), 9, "one block returns nine ingots");
		} finally {
			connection.leave();
		}
		helper.succeed();
	}

	@GameTest
	public void craftEachPieceOnACraftingTable(GameTestHelper helper) {
		TestUtil.Connected connection = TestUtil.connect(helper);
		var player = connection.player();
		try {
			BlockPos table = new BlockPos(1, 1, 1);
			helper.setBlock(table, Blocks.CRAFTING_TABLE);
			CraftingMenu menu = new CraftingMenu(1, player.getInventory(),
				ContainerLevelAccess.create(helper.getLevel(), helper.absolutePos(table)));
			for (Piece piece : PIECES) {
				setGrid(menu, piece.pattern(), Items.IRON_INGOT);
				helper.assertTrue(menu.getResultSlot().getItem().is(piece.iron()), "same pattern with iron makes iron armor");
				setGrid(menu, piece.pattern(), VeldarItems.VELADIUM_INGOT);
				helper.assertTrue(menu.getResultSlot().getItem().is(piece.item()), "veladium result in the ordinary crafting menu");
				ItemStack output = menu.quickMoveStack(player, CraftingMenu.RESULT_SLOT);
				helper.assertTrue(output.is(piece.item()) && VeldarItems.isVeladiumArmor(output), "take the craftable armor piece");
				helper.assertValueEqual(player.getInventory().countItem(piece.item()), 1, "one output was delivered");
				ItemStack delivered = player.getInventory().getNonEquipmentItems().stream()
					.filter(stack -> stack.is(piece.item())).findFirst().orElseThrow();
				var smith = Notch.smith(player.nameAndId(), Notch.day(helper.getLevel().getServer()));
				helper.assertValueEqual(Artifacts.notches(delivered).entries(), List.of(smith),
					"the delivered vanilla shift-click output carries its smith");
				helper.assertValueEqual(Artifacts.notches(TestUtil.roundTripNbt(helper, delivered)).entries(), List.of(smith),
					"the crafted smith survives inventory serialization");
				helper.assertTrue(menu.getInputGridSlots().stream().allMatch(slot -> slot.getItem().isEmpty()), "all ingots consumed");
				helper.assertFalse(output.has(VeldarComponents.ARTIFACT), "ordinary armor output");

				helper.assertValueEqual(output.get(DataComponents.EQUIPPABLE).slot(), piece.slot(), "correct equipment slot");
				ItemAttributeModifiers stats = output.get(DataComponents.ATTRIBUTE_MODIFIERS);
				helper.assertValueEqual(stats.compute(Attributes.ARMOR, 0, piece.slot()), piece.defence(), "armor points");
				helper.assertValueEqual(stats.compute(Attributes.ARMOR_TOUGHNESS, 0, piece.slot()), 1.0, "armor toughness");
				int durability = output.getMaxDamage();
				helper.assertTrue(durability > new ItemStack(piece.iron()).getMaxDamage()
					&& durability < new ItemStack(piece.diamond()).getMaxDamage(), "durability between iron and diamond");
				helper.assertTrue(output.isValidRepairItem(new ItemStack(VeldarItems.VELADIUM_INGOT)), "the alloy repairs its armor");
			}
		} finally {
			connection.leave();
		}
		helper.succeed();
	}

	@GameTest
	public void reserveCountsEachWornSlotAndTrimsOnReplacement(GameTestHelper helper) {
		FakePlayer player = ManaTestUtil.survivor(helper);
		try (ManaTestUtil.Rig rig = new ManaTestUtil.Rig()) {
			ManaService.fill(player);
			player.setItemSlot(EquipmentSlot.MAINHAND, new ItemStack(VeldarItems.VELADIUM_CHESTPLATE));
			player.setItemSlot(EquipmentSlot.HEAD, new ItemStack(VeldarItems.VELADIUM_BOOTS));
			helper.assertValueEqual(ManaRules.reserve(player), 10, "held and mis-slotted armor gives no reserve");

			int equipped = 0;
			for (Piece piece : PIECES) {
				equip(player, piece.slot(), new ItemStack(piece.item()));
				helper.assertValueEqual(ManaRules.reserve(player), 10 + 3 * ++equipped, "three per equipped piece");
			}
			helper.assertValueEqual(rig.payloads().getLast().maxCenti(), 2200, "four slots, not the held extra");
			helper.assertValueEqual(ManaService.centi(player), 1000, "equipping the set kept the old balance");

			ManaService.fill(player);
			equip(player, EquipmentSlot.HEAD, new ItemStack(Items.DIAMOND_HELMET));
			helper.assertValueEqual(ManaService.centi(player), 1900, "replacing a piece clips the balance");
			equip(player, EquipmentSlot.FEET, ItemStack.EMPTY);
			helper.assertValueEqual(rig.payloads().getLast().centi(), 1600, "removal clips and sends the balance");
			equip(player, EquipmentSlot.HEAD, new ItemStack(VeldarItems.VELADIUM_HELMET));
			helper.assertValueEqual(rig.payloads().getLast().maxCenti(), 1900, "equipping a piece sends the new maximum");
			helper.assertValueEqual(rig.payloads().getLast().centi(), 1600, "equipping again adds no Ether");
		} finally {
			ManaTestUtil.done(player);
		}
		helper.succeed();
	}

	@GameTest
	public void mastersFollowLiveOwnershipAndUseTheirArmorSlot(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			FakePlayer player = ManaTestUtil.survivor(helper);
			var server = helper.getLevel().getServer();
			try {
				var other = TestUtil.player();
				ItemStack chest = ManaTestUtil.tiered(helper, "iron_heart", player.nameAndId(), 1, 2);
				ItemStack head = ManaTestUtil.tiered(helper, "night_hag", player.nameAndId(), 1, 3);
				ItemStack guestBoots = ManaTestUtil.tiered(helper, "starfall", other, 1, 3);
				MasterService.allow(server, TestUtil.id("starfall"), player.nameAndId());
				helper.assertValueEqual(AccessService.check(player, guestBoots), AccessResult.GRANTED, "the guest can use the boots");
				player.setItemSlot(EquipmentSlot.MAINHAND, head);
				player.setItemSlot(EquipmentSlot.CHEST, chest);
				player.setItemSlot(EquipmentSlot.LEGS, new ItemStack(VeldarItems.VELADIUM_LEGGINGS));
				player.setItemSlot(EquipmentSlot.FEET, guestBoots);
				helper.assertValueEqual(ManaRules.items(player), 9, "only the best carried memory counts");
				helper.assertValueEqual(ManaRules.reserve(player), 25, "one owned master and one crafted piece");

				player.setItemSlot(EquipmentSlot.MAINHAND, ItemStack.EMPTY);
				player.setItemSlot(EquipmentSlot.HEAD, head);
				helper.assertValueEqual(ManaRules.reserve(player), 28, "both worn masters count with only the best memory");
				TestUtil.master(helper, "night_hag", player.nameAndId());
				helper.assertValueEqual(ManaRules.reserve(player), 28, "a reissued master's older stack still counts");
				MasterService.setOwner(server, TestUtil.id("night_hag"), other);
				helper.assertValueEqual(ManaRules.reserve(player), 22, "the registry overrides the former owner's stale snapshot");

				player.setItemSlot(EquipmentSlot.HEAD, new ItemStack(VeldarItems.NIGHT_HAG));
				helper.assertValueEqual(ManaRules.veladiumPieces(player), 2, "a blank master gives nothing");
				TestUtil.registry(helper).restore(TestUtil.id("iron_heart"), null);
				helper.assertValueEqual(ManaRules.reserve(player), 13, "an unissued master gives neither armor nor memory reserve");
			} finally {
				ManaTestUtil.done(player);
			}
		}, "iron_heart", "night_hag", "starfall");
		helper.succeed();
	}

	@GameTest
	public void framedArmorUsesItsOwnerAndTheReserveStillHasACap(GameTestHelper helper) {
		FakePlayer player = ManaTestUtil.survivor(helper);
		try {
			ItemStack helmet = new ItemStack(VeldarItems.VELADIUM_HELMET);
			ArtifactData framed = new ArtifactData(ArtifactSchema.CURRENT, UUID.randomUUID(), Optional.empty(), 0, List.of(),
				Optional.of(Grant.of(TestUtil.player())), List.of(Grant.of(player.nameAndId())), 1, VeldarSeason.CURRENT);
			helmet.set(VeldarComponents.ARTIFACT, framed);
			player.setItemSlot(EquipmentSlot.HEAD, helmet);
			helper.assertValueEqual(AccessService.check(player, helmet), AccessResult.GRANTED, "guest access");
			helper.assertValueEqual(ManaRules.reserve(player), 10, "guest receives no armor reserve from the framed helmet");
			helmet.set(VeldarComponents.ARTIFACT, framed.withAccess(Optional.of(Grant.of(player.nameAndId())), List.of(), 2));
			helper.assertValueEqual(ManaRules.reserve(player), 13, "the owner's framed helmet still counts");

			ReserveSource growth = new ReserveSource(TestUtil.id("veladium_test_growth"), 88);
			ReserveSources.register(growth);
			ReserveSources.award(player, growth, UUID.randomUUID());
			helper.assertValueEqual(ManaService.fill(player), 10000, "98 plus 3 stops at 100");
			equip(player, EquipmentSlot.HEAD, ItemStack.EMPTY);
			helper.assertValueEqual(ManaService.centi(player), 9800, "taking off the piece crosses back below the cap");
		} finally {
			ManaTestUtil.done(player);
		}
		helper.succeed();
	}

	@GameTest
	public void armorChangeRecomputesPassiveAgainstTheNewLine(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			FakePlayer player = ManaTestUtil.survivor(helper);
			try {
				player.setItemSlot(EquipmentSlot.CHEST, TestUtil.master(helper, "iron_heart", player.nameAndId(), 1));
				ChillTestUtil.credits(player, 40);
				ManaService.set(player, 1630);
				var heavyHit = TestUtil.id("heavy_hit");
				helper.assertFalse(DripService.isWeak(player, heavyHit), "16.30 is above the line of 15.90");
				equip(player, EquipmentSlot.HEAD, new ItemStack(VeldarItems.VELADIUM_HELMET));
				helper.assertTrue(DripService.isWeak(player, heavyHit), "16.30 is now below the line of 16.80");
				helper.assertValueEqual(ManaService.centi(player), 1630, "equipping the armor didn't change current Ether");
				equip(player, EquipmentSlot.HEAD, ItemStack.EMPTY);
				helper.assertFalse(DripService.isWeak(player, heavyHit), "the lower line applies after removal");
			} finally {
				ManaTestUtil.done(player);
			}
		}, "iron_heart");
		helper.succeed();
	}

	private static void setGrid(CraftingMenu menu, List<String> pattern, Item ingot) {
		List<ItemStack> grid = new ArrayList<>();
		for (String row : pattern) {
			for (int cell = 0; cell < 3; cell++) {
				grid.add(row.charAt(cell) == 'V' ? new ItemStack(ingot) : ItemStack.EMPTY);
			}
		}
		List<Slot> slots = menu.getInputGridSlots();
		for (int index = 0; index < slots.size(); index++) {
			slots.get(index).set(index < grid.size() ? grid.get(index) : ItemStack.EMPTY);
		}
	}

	private static void equip(FakePlayer player, EquipmentSlot slot, ItemStack stack) {
		ItemStack previous = player.getItemBySlot(slot);
		player.setItemSlot(slot, stack);
		ServerEntityEvents.EQUIPMENT_CHANGE.invoker().onChange(player, slot, previous, stack);
	}
}
