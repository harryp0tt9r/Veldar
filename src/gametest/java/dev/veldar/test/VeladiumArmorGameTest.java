package dev.veldar.test;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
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
import dev.veldar.item.VeldarComponents;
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
				ManaService.set(player, 420);
				var heavyHit = TestUtil.id("heavy_hit");
				helper.assertFalse(DripService.isWeak(player, heavyHit), "4.20 is above the line of 3.90");
				equip(player, EquipmentSlot.HEAD, new ItemStack(VeldarItems.VELADIUM_HELMET));
				helper.assertTrue(DripService.isWeak(player, heavyHit), "4.20 is now below the line of 4.80");
				helper.assertValueEqual(ManaService.centi(player), 420, "equipping the armor didn't change current Ether");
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
