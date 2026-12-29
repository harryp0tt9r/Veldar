package dev.veldar.test;

import java.util.ArrayList;
import java.util.List;

import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.CraftingInput;
import net.minecraft.world.item.crafting.CraftingRecipe;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.item.ItemStack;

import net.fabricmc.fabric.api.event.player.UseEntityCallback;
import net.fabricmc.fabric.api.gametest.v1.GameTest;

import dev.veldar.accessory.Accessories;
import dev.veldar.accessory.AccessorySlots;
import dev.veldar.combat.CombatClock;
import dev.veldar.item.VeldarItems;
import dev.veldar.mana.ManaRules;
import dev.veldar.mana.ManaService;
import dev.veldar.net.ManaPayload;
import dev.veldar.mana.PriceQuotes;
import dev.veldar.net.PriceQuotePayload;
import dev.veldar.sign.Feedback;
import dev.veldar.sign.SignService;

public final class AccessoryManaGameTest {
	@GameTest
	public void bothSlotsApplyAndRemovalClamps(GameTestHelper helper) {
		var player = ManaTestUtil.survivor(helper);
		try (var rig = new ManaTestUtil.Rig()) {
			int reserve = ManaRules.reserve(player);
			ManaService.fill(player);
			var menu = player.inventoryMenu;
			var belt = menu.getSlot(AccessorySlots.BELT);
			var amulet = menu.getSlot(AccessorySlots.AMULET);
			belt.set(new ItemStack(Accessories.BELT));
			amulet.set(new ItemStack(Accessories.ACCUMULATION_AMULET));
			int capacity = (reserve + 20) * 100;
			helper.assertValueEqual(ManaService.centi(player), reserve * 100, "putting on a belt grants capacity");
			helper.assertValueEqual(ManaRules.reserve(player), reserve, "the ritual reserve ignores the belt");
			var equipped = TestUtil.streamRoundTrip(ManaPayload.STREAM_CODEC, rig.payloads().getLast());
			helper.assertValueEqual(equipped.maxCenti(), capacity, "the owner sees the increased flask capacity immediately");
			helper.assertValueEqual(equipped.personalReserveCenti(), reserve * 100, "the same packet preserves the personal reserve");

			CombatClock.start(player);
			ManaService.set(player, capacity - 3);
			rig.second(player);
			int overflow = ManaRules.rateTenths(player) / 10 - 3;
			helper.assertValueEqual(ManaService.centi(player), capacity, "the main flask fills first");
			helper.assertValueEqual(Accessories.accumulation(player), overflow, "the surplus reaches the amulet");
			Accessories.setAccumulation(player, 1999);
			rig.second(player);
			helper.assertValueEqual(Accessories.accumulation(player), 2000, "the amulet stops at 20 Ether");

			belt.set(ItemStack.EMPTY);
			helper.assertValueEqual(ManaService.centi(player), reserve * 100, "removal trims the flask immediately");
			var unequipped = rig.payloads().getLast();
			helper.assertValueEqual(unequipped.maxCenti(), reserve * 100, "removal updates the client capacity immediately");
			helper.assertValueEqual(unequipped.personalReserveCenti(), reserve * 100, "removal clears the belt flag");
			helper.assertValueEqual(Accessories.accumulation(player), 2000, "belt removal keeps the amulet's charge");
			belt.set(new ItemStack(Accessories.BELT));
			helper.assertValueEqual(ManaService.centi(player), reserve * 100, "putting the belt back recovers only capacity");
			amulet.set(ItemStack.EMPTY);
			amulet.set(new ItemStack(Accessories.ACCUMULATION_AMULET));
			helper.assertValueEqual(Accessories.accumulation(player), 0, "putting the amulet back starts empty");
		} finally {
			CombatClock.clear(player);
			ManaTestUtil.done(player);
		}
		helper.succeed();
	}

	@GameTest
	public void paymentsUseChargeFirstAndRefundToTheirSources(GameTestHelper helper) {
		var player = ManaTestUtil.survivor(helper);
		try (var rig = new ManaTestUtil.Rig()) {
			var amulet = player.inventoryMenu.getSlot(AccessorySlots.AMULET);
			amulet.set(new ItemStack(Accessories.ACCUMULATION_AMULET));
			var power = TestUtil.id("hearth_path");
			ManaService.set(player, 500);
			Accessories.setAccumulation(player, 700);
			helper.assertFalse(ManaService.spend(player, 600, null), "a rite cannot spend the charge");
			helper.assertFalse(ManaService.spendFlask(player, 600, power), "recall can only spend the flask");
			helper.assertFalse(ManaService.spend(player, 1201, power), "the power refuses a partial payment");
			helper.assertValueEqual(ManaService.centi(player), 500, "refusal leaves the flask intact");
			helper.assertValueEqual(Accessories.accumulation(player), 700, "refusal leaves the amulet intact");

			var payment = ManaService.payPower(player, 900, power);
			if (payment == null) throw new AssertionError("the two balances cover the price");
			helper.assertValueEqual(ManaService.centi(player), 300, "the flask pays only the balance");
			helper.assertValueEqual(Accessories.accumulation(player), 0, "the amulet paid first");
			ManaService.refund(player, payment, power);
			helper.assertValueEqual(ManaService.centi(player), 500, "a refund restores the flask share");
			helper.assertValueEqual(Accessories.accumulation(player), 700, "a refund restores the amulet share");

			var cancelled = ManaService.payPower(player, 900, power);
			if (cancelled == null) throw new AssertionError("the restored balances cover the second price");
			amulet.set(new ItemStack(Accessories.ACCUMULATION_AMULET));
			ManaService.refund(player, cancelled, power);
			helper.assertValueEqual(ManaService.centi(player), 500, "a late refund still restores the flask share");
			helper.assertValueEqual(Accessories.accumulation(player), 0, "a late refund cannot charge a replacement with identical components");
		} finally {
			ManaTestUtil.done(player);
		}
		helper.succeed();
	}
	@GameTest
	public void flaskPriceQuotesAccountForAmuletCoverage(GameTestHelper helper) {
		var player = ManaTestUtil.survivor(helper);
		var quotes = new ArrayList<PriceQuotePayload>();
		var before = PriceQuotes.setSender((owner, quote) -> quotes.add(quote));
		try {
			var amulet = player.inventoryMenu.getSlot(AccessorySlots.AMULET);
			amulet.set(new ItemStack(Accessories.ACCUMULATION_AMULET));
			Accessories.setAccumulation(player, 700);
			PriceQuotes.cooldown(player, 6);
			helper.assertTrue(quotes.isEmpty(), "an amulet-only payment puts no price on the flask");
			PriceQuotes.cooldown(player, 9);
			PriceQuotes.refused(player, 9);
			helper.assertValueEqual(quotes, List.of(new PriceQuotePayload(200, PriceQuotePayload.COOLDOWN),
				new PriceQuotePayload(200, PriceQuotePayload.REFUSED)), "the flask shows only its share of a power price");
		} finally {
			PriceQuotes.setSender(before);
			ManaTestUtil.done(player);
		}
		helper.succeed();
	}

	@GameTest
	public void renewalAcceleratesEvenAboveSecondWindCutoff(GameTestHelper helper) {
		var player = ManaTestUtil.survivor(helper);
		try (var rig = new ManaTestUtil.Rig()) {
			CombatClock.start(player);
			var amulet = player.inventoryMenu.getSlot(AccessorySlots.AMULET);
			ManaService.set(player, 950);
			int baseline = ManaRules.rateTenths(player);
			amulet.set(new ItemStack(Accessories.RENEWAL_AMULET));
			helper.assertValueEqual(ManaRules.rateTenths(player), (int) Math.round(baseline * 1.25), "works above 90 percent full");
			rig.second(player);
			helper.assertTrue(ManaService.centi(player) - 950 > baseline / 10, "Renewal yields more Ether on the next pass");
			ManaService.fill(player);
			rig.second(player);
			helper.assertValueEqual(Accessories.accumulation(player), 0, "Renewal does not collect overflow");

			ChillTestUtil.credits(player, 50);
			ManaService.set(player, 3000);
			helper.assertTrue(ManaRules.secondWindActive(player), "Second Wind is active with a high enough personal reserve");
			amulet.set(ItemStack.EMPTY);
			int secondWind = ManaRules.rateTenths(player);
			amulet.set(new ItemStack(Accessories.RENEWAL_AMULET));
			helper.assertValueEqual(ManaRules.rateTenths(player), (int) Math.round(secondWind * 1.25), "Renewal multiplies the Second Wind rate");
			amulet.set(ItemStack.EMPTY);
			helper.assertValueEqual(ManaRules.rateTenths(player), secondWind, "the equipment bonus ends immediately");
		} finally {
			CombatClock.clear(player);
			ManaTestUtil.done(player);
		}
		helper.succeed();
	}

	@GameTest
	public void mutualCrouchTransfersOnlyToFlask(GameTestHelper helper) {
		var donor = ManaTestUtil.survivor(helper);
		var recipient = ManaTestUtil.survivor(helper);
		try (var rig = new ManaTestUtil.Rig()) {
			var pos = Vec3.atCenterOf(helper.absolutePos(BlockPos.ZERO)).add(0, 3, 0);
			donor.setPos(pos);
			recipient.setPos(pos.add(1.5, 0, 0));
			var donorMenu = donor.inventoryMenu;
			donorMenu.getSlot(AccessorySlots.AMULET).set(new ItemStack(Accessories.ACCUMULATION_AMULET));
			var recipientMenu = recipient.inventoryMenu;
			recipientMenu.getSlot(AccessorySlots.AMULET).set(new ItemStack(Accessories.ACCUMULATION_AMULET));
			recipientMenu.getSlot(AccessorySlots.BELT).set(new ItemStack(Accessories.BELT));
			ManaService.set(donor, 400);
			ManaService.set(recipient, 2500);
			Accessories.setAccumulation(donor, 2000);
			Accessories.setAccumulation(recipient, 200);
			donor.setShiftKeyDown(true);
			var gesture = UseEntityCallback.EVENT.invoker();
			var hit = new EntityHitResult(recipient);
			var level = helper.getLevel();
			helper.assertValueEqual(gesture.interact(donor, level, InteractionHand.MAIN_HAND, recipient, hit),
				InteractionResult.PASS, "the recipient must crouch too");
			recipient.setShiftKeyDown(true);
			recipient.setPos(pos.add(2.5, 0, 0));
			helper.assertValueEqual(gesture.interact(donor, level, InteractionHand.MAIN_HAND, recipient, hit),
				InteractionResult.PASS, "the transfer has a two-block range");
			recipient.setPos(pos.add(1.5, 0, 0));
			donor.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.STICK));
			helper.assertValueEqual(gesture.interact(donor, level, InteractionHand.MAIN_HAND, recipient, hit),
				InteractionResult.PASS, "the donor must use an empty hand");
			donor.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
			CombatClock.start(recipient);
			gesture.interact(donor, level, InteractionHand.MAIN_HAND, recipient, hit);
			helper.assertValueEqual(ManaService.centi(recipient), 2500, "the combat clock blocks the transfer");
			helper.assertValueEqual(Accessories.accumulation(donor), 2000, "refusal costs no Ether");
			CombatClock.clear(recipient);
			helper.assertValueEqual(gesture.interact(donor, level, InteractionHand.MAIN_HAND, recipient, hit),
				InteractionResult.CONSUME, "a valid transfer uses the interaction");
			helper.assertValueEqual(ManaService.centi(recipient), 3000, "the recipient's belt gives headroom");
			helper.assertValueEqual(Accessories.accumulation(donor), 1500, "the donor pays exactly what fits");
			helper.assertValueEqual(ManaService.centi(donor), 400, "the transfer only spends the donor's amulet");
			helper.assertValueEqual(Accessories.accumulation(recipient), 200, "the recipient's amulet is untouched");
			helper.assertTrue(SignService.has(donor, Feedback.DONE.id) && SignService.has(recipient, Feedback.DONE.id),
				"both players get the existing success icon");

			ManaService.set(recipient, 0);
			Accessories.setAccumulation(donor, 2000);
			gesture.interact(donor, level, InteractionHand.MAIN_HAND, recipient, hit);
			helper.assertValueEqual(ManaService.centi(recipient), 2000, "a second transfer can send up to 20 immediately");
			helper.assertValueEqual(Accessories.accumulation(donor), 0, "the full charge moved from one balance to the other");
		} finally {
			CombatClock.clear(recipient);
			SignService.clear(donor);
			SignService.clear(recipient);
			ManaTestUtil.done(donor);
			ManaTestUtil.done(recipient);
		}
		helper.succeed();
	}

	@GameTest
	public void accessoryRecipesUseApprovedIngredients(GameTestHelper helper) {
		var leather = new ItemStack(Items.LEATHER);
		var ingot = new ItemStack(VeldarItems.VELADIUM_INGOT);
		var bottle = new ItemStack(Items.GLASS_BOTTLE);
		var empty = ItemStack.EMPTY;
		assertRecipe(helper, "ether_belt", Accessories.BELT, CraftingInput.of(3, 2, List.of(leather, ingot, leather, empty, bottle, empty)));
		assertRecipe(helper, "accumulation_amulet", Accessories.ACCUMULATION_AMULET, CraftingInput.of(3, 3,
			List.of(empty, new ItemStack(VeldarItems.CUT_AMBER), empty, leather, ingot, leather, empty, bottle, empty)));
		assertRecipe(helper, "renewal_amulet", Accessories.RENEWAL_AMULET, CraftingInput.of(3, 3,
			List.of(empty, new ItemStack(VeldarItems.CUT_SERPENTINE), empty, leather, ingot, leather, empty, bottle, empty)));
		helper.succeed();
	}

	private static void assertRecipe(GameTestHelper helper, String id, Item item, CraftingInput input) {
		var key = ResourceKey.create(Registries.RECIPE, TestUtil.id(id));
		var recipe = (CraftingRecipe) helper.getLevel().getServer().getRecipeManager().byKey(key).orElseThrow().value();
		helper.assertTrue(recipe.matches(input, helper.getLevel()), "the approved ingredients match " + id);
		var result = recipe.assemble(input);
		helper.assertTrue(result.is(item) && result.getCount() == 1, "the recipe makes one " + id);
	}

}
