package dev.veldar.test;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.permissions.LevelBasedPermissionSet;
import net.minecraft.server.players.NameAndId;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.CraftingInput;
import net.minecraft.world.item.crafting.RecipeHolder;
import net.minecraft.world.item.crafting.RecipeType;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;

import net.fabricmc.fabric.api.entity.FakePlayer;
import net.fabricmc.fabric.api.gametest.v1.GameTest;

import dev.veldar.crucible.CrucibleBlockEntity;
import dev.veldar.crucible.PedestalBlockEntity;
import dev.veldar.crystal.CrystalKind;
import dev.veldar.item.VeldarBlocks;
import dev.veldar.item.VeldarComponents;
import dev.veldar.item.VeldarItems;

public class CrucibleGameTest {
	private static final BlockPos CENTRE = new BlockPos(5, 1, 5);

	@GameTest
	public void nbtDefaultsRoundTripAndMalformed(GameTestHelper helper) {
		helper.setBlock(CENTRE, VeldarBlocks.CRUCIBLE);
		CrucibleBlockEntity crucible = CrucibleTestUtil.crucible(helper, CENTRE);
		UUID a = UUID.fromString("00000000-0000-0000-0000-000000000002");
		UUID b = UUID.fromString("00000000-0000-0000-0000-000000000001");
		ItemStack stock = new ItemStack(Items.DIAMOND, 3);
		stock.set(net.minecraft.core.component.DataComponents.CUSTOM_NAME, net.minecraft.network.chat.Component.literal("stock"));
		crucible.setStock(a, List.of(stock));
		crucible.setStock(b, List.of(new ItemStack(Items.EMERALD, 2)));
		CompoundTag first = crucible.saveWithFullMetadata(TestUtil.regs(helper));
		CompoundTag second = crucible.saveWithFullMetadata(TestUtil.regs(helper));
		helper.assertValueEqual(first, second, net.minecraft.network.chat.Component.literal("deterministic NBT"));
		ListTag stocks = first.getListOrEmpty("stocks");
		helper.assertValueEqual(stocks.size(), 2, net.minecraft.network.chat.Component.literal("two stocks"));
		UUID firstPlayer = ((CompoundTag) stocks.get(0)).read("player", net.minecraft.core.UUIDUtil.CODEC).orElseThrow();
		helper.assertValueEqual(firstPlayer, b, net.minecraft.network.chat.Component.literal("canonical UUID order"));
		CrucibleBlockEntity loaded = CrucibleTestUtil.freshCrucible(helper, crucible, first);
		helper.assertTrue(ItemStack.matches(stock, loaded.getStock(a).getFirst()), "full component stack restored");
		helper.assertValueEqual(loaded.saveWithFullMetadata(TestUtil.regs(helper)), first,
			net.minecraft.network.chat.Component.literal("decode encode round trip"));

		CompoundTag defaults = first.copy();
		defaults.remove("item");
		defaults.remove("stocks");
		CrucibleBlockEntity empty = CrucibleTestUtil.freshCrucible(helper, crucible, defaults);
		helper.assertTrue(empty.getItem().isEmpty() && empty.getStock(a).isEmpty(), "missing fields default to empty");

		CompoundTag duplicate = first.copy();
		duplicate.getListOrEmpty("stocks").add(duplicate.getListOrEmpty("stocks").get(0).copy());
		assertMalformed(helper, () -> CrucibleTestUtil.freshCrucible(helper, crucible, duplicate), "duplicate UUID");
		CompoundTag badItem = first.copy();
		badItem.putString("item", "not-an-item-stack");
		assertMalformed(helper, () -> CrucibleTestUtil.freshCrucible(helper, crucible, badItem), "bad stack");
		CompoundTag badUuid = first.copy();
		((CompoundTag) badUuid.getListOrEmpty("stocks").get(0)).putString("player", "bad");
		assertMalformed(helper, () -> CrucibleTestUtil.freshCrucible(helper, crucible, badUuid), "bad UUID");
		CompoundTag numericItem = first.copy();
		numericItem.putInt("item", 7);
		assertMalformed(helper, () -> CrucibleTestUtil.freshCrucible(helper, crucible, numericItem), "numeric item");
		CompoundTag scalarStocks = first.copy();
		scalarStocks.putInt("stocks", 7);
		assertMalformed(helper, () -> CrucibleTestUtil.freshCrucible(helper, crucible, scalarStocks), "scalar stocks");
		CompoundTag partialItem = first.copy();
		CompoundTag unknownItem = new CompoundTag();
		unknownItem.putString("id", "veldar:not_an_item");
		unknownItem.putInt("count", 1);
		partialItem.put("item", unknownItem);
		assertMalformed(helper, () -> CrucibleTestUtil.freshCrucible(helper, crucible, partialItem), "partial item error");
		helper.succeed();
	}

	@GameTest
	public void pedestalPersistenceAndUpdateTags(GameTestHelper helper) {
		helper.setBlock(CENTRE, VeldarBlocks.PEDESTAL);
		PedestalBlockEntity pedestal = CrucibleTestUtil.pedestal(helper, CENTRE);
		FakePlayer player = TestUtil.fakePlayer(helper, GameType.SURVIVAL);
		player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.DIAMOND, 2));
		helper.assertTrue(CrucibleTestUtil.click(helper, player, CENTRE).consumesAction(), "place one item by hand");
		helper.assertValueEqual(player.getMainHandItem().getCount(), 1, "one diamond remains in hand");
		helper.assertTrue(CrucibleTestUtil.click(helper, player, CENTRE).consumesAction(), "occupied slot handles the interaction");
		helper.assertValueEqual(player.getMainHandItem().getCount(), 1, "an occupied pedestal cannot absorb another item");
		helper.assertValueEqual(pedestal.getItem().getCount(), 1, "the pedestal still has one diamond");
		ItemStack legacy = new ItemStack(Items.DIAMOND, 7);
		legacy.set(net.minecraft.core.component.DataComponents.CUSTOM_NAME, net.minecraft.network.chat.Component.literal("saved diamonds"));
		CrucibleTestUtil.loadLegacyStack(pedestal, TestUtil.regs(helper), legacy);
		player.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
		helper.assertTrue(CrucibleTestUtil.click(helper, player, CENTRE).consumesAction(), "take old stack by hand");
		helper.assertTrue(ItemStack.matches(player.getMainHandItem(), legacy), "the whole legacy stack and components are returned");
		helper.assertTrue(pedestal.getItem().isEmpty(), "retrieval empties the pedestal");
		pedestal.placeItem(new ItemStack(Items.EMERALD));
		PedestalBlockEntity loaded = CrucibleTestUtil.freshPedestal(helper, pedestal);
		helper.assertTrue(ItemStack.matches(new ItemStack(Items.EMERALD), loaded.getItem()), "new object has stack");
		helper.assertTrue(loaded.getUpdateTag(TestUtil.regs(helper)).contains("item"), "pedestal update item");
		helper.assertTrue(loaded.getUpdatePacket() != null, "pedestal vanilla update packet");
		CompoundTag pedestalTag = loaded.saveWithFullMetadata(TestUtil.regs(helper));
		CompoundTag defaults = pedestalTag.copy();
		defaults.remove("item");
		helper.assertTrue(CrucibleTestUtil.freshPedestal(helper, pedestal, defaults).getItem().isEmpty(), "pedestal missing item default");
		CompoundTag numeric = pedestalTag.copy();
		numeric.putInt("item", 7);
		assertMalformed(helper, () -> CrucibleTestUtil.freshPedestal(helper, pedestal, numeric), "pedestal numeric item");
		CompoundTag unknown = pedestalTag.copy();
		CompoundTag unknownItem = new CompoundTag();
		unknownItem.putString("id", "veldar:not_an_item");
		unknownItem.putInt("count", 1);
		unknown.put("item", unknownItem);
		assertMalformed(helper, () -> CrucibleTestUtil.freshPedestal(helper, pedestal, unknown), "pedestal partial item error");
		player.getInventory().clearContent();
		helper.succeed();
	}

	@GameTest
	public void ownershipDoubleClickAndRealSave(GameTestHelper helper) {
		NameAndId owner = TestUtil.player();
		FakePlayer master = TestUtil.fakePlayer(helper, GameType.SURVIVAL);
		FakePlayer stranger = TestUtil.fakePlayer(helper, GameType.SURVIVAL);
		FakePlayer allowed = TestUtil.fakePlayer(helper, GameType.SURVIVAL);
		helper.setBlock(CENTRE, VeldarBlocks.CRUCIBLE);
		CrucibleBlockEntity crucible = CrucibleTestUtil.crucible(helper, CENTRE);
		TestUtil.withMasters(helper, () -> {
			ItemStack genuine = TestUtil.master(helper, "dry_wind", owner);
			TestUtil.registry(helper).allow(TestUtil.id("dry_wind"), dev.veldar.artifact.Grant.of(allowed));
			master.setItemInHand(InteractionHand.MAIN_HAND, genuine.copy());
			master.getInventory().setItem(1, genuine.copy());
			stranger.setItemInHand(InteractionHand.MAIN_HAND, genuine.copy());
			allowed.setItemInHand(InteractionHand.MAIN_HAND, genuine.copy());
			helper.assertFalse(CrucibleTestUtil.click(helper, stranger, CENTRE).consumesAction(), "foreign owner refused");
			helper.assertFalse(CrucibleTestUtil.click(helper, allowed, CENTRE).consumesAction(), "allowed is not owner");
			helper.assertTrue(crucible.getItem().isEmpty(), "refusals do not place");

			// The registry owner can place a master stack.
			FakePlayer actualOwner = FakePlayer.get(helper.getLevel(), new com.mojang.authlib.GameProfile(owner.id(), owner.name()));
			actualOwner.setGameMode(GameType.SURVIVAL);
			actualOwner.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(TestUtil.def("dry_wind").item()));
			helper.assertFalse(CrucibleTestUtil.click(helper, actualOwner, CENTRE).consumesAction(), "owner cannot place a blank master");
			helper.assertTrue(crucible.getItem().isEmpty(), "the slot remains empty");
			helper.assertTrue(actualOwner.getMainHandItem().is(TestUtil.def("dry_wind").item()), "the blank stays in hand");
			actualOwner.setItemInHand(InteractionHand.MAIN_HAND, genuine.copy());
			helper.assertTrue(CrucibleTestUtil.click(helper, actualOwner, CENTRE).consumesAction(), "owner places");
			helper.assertTrue(actualOwner.getMainHandItem().isEmpty(), "single item consumed");
			helper.assertFalse(CrucibleTestUtil.click(helper, stranger, CENTRE).consumesAction(), "stranger cannot take");
			actualOwner.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.STICK));
			helper.assertTrue(CrucibleTestUtil.click(helper, actualOwner, CENTRE).consumesAction(), "owner takes with a non-empty hand");
			helper.assertTrue(crucible.getItem().isEmpty(), "one take empties slot");
			actualOwner.getInventory().setItem(2, genuine.copy());
			actualOwner.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
			helper.assertFalse(CrucibleTestUtil.click(helper, actualOwner, CENTRE).consumesAction(), "double click cannot duplicate");
			actualOwner.setItemInHand(InteractionHand.MAIN_HAND, actualOwner.getInventory().getItem(2).copy());
			actualOwner.getInventory().setItem(2, ItemStack.EMPTY);
			helper.assertValueEqual(actualOwner.getMainHandItem().getCount(), 1, net.minecraft.network.chat.Component.literal("one in hand"));
			crucible.placeItem(helper.getLevel(), owner.id(), actualOwner.getMainHandItem());
			crucible.setStock(owner.id(), List.of(new ItemStack(Items.DIAMOND, 2)));
			crucible.setStock(stranger.getUUID(), List.of(new ItemStack(Items.EMERALD)));
			helper.getLevel().getChunkSource().save(true);
			CrucibleBlockEntity loaded = CrucibleTestUtil.freshCrucible(helper, crucible);
			helper.assertTrue(ItemStack.matches(genuine, loaded.getItem()), "restart model centre");
			helper.assertValueEqual(loaded.getStock(owner.id()).getFirst().getCount(), 2, net.minecraft.network.chat.Component.literal("owner stock"));
			helper.assertTrue(ItemStack.matches(new ItemStack(Items.EMERALD), loaded.getStock(stranger.getUUID()).getFirst()), "separate UUID stock");
			helper.assertFalse(loaded.getUpdateTag(TestUtil.regs(helper)).contains("stocks"), "stocks absent from update tag");
			actualOwner.getInventory().clearContent();
		}, "dry_wind");
		master.getInventory().clearContent();
		stranger.getInventory().clearContent();
		allowed.getInventory().clearContent();
		helper.succeed();
	}

	@GameTest
	public void legacyStockReturnsToOwnerWithoutOverflowOrDuplicates(GameTestHelper helper) {
		helper.setBlock(CENTRE, VeldarBlocks.CRUCIBLE);
		CrucibleBlockEntity crucible = CrucibleTestUtil.crucible(helper, CENTRE);
		FakePlayer owner = TestUtil.fakePlayer(helper, GameType.SURVIVAL);
		FakePlayer stranger = TestUtil.fakePlayer(helper, GameType.SURVIVAL);
		ItemStack named = new ItemStack(CrystalKind.JACINTH.shard(), 3);
		named.set(net.minecraft.core.component.DataComponents.CUSTOM_NAME, net.minecraft.network.chat.Component.literal("saved shards"));
		ItemStack second = new ItemStack(CrystalKind.ROCK_CRYSTAL.shard(), 2);

		try {
			owner.setItemInHand(InteractionHand.MAIN_HAND, named.copy());
			helper.assertFalse(CrucibleTestUtil.click(helper, owner, CENTRE).consumesAction(), "new shards cannot be deposited");
			helper.assertTrue(ItemStack.matches(owner.getMainHandItem(), named), "new shards stay in the player's hand");
			helper.assertTrue(crucible.getStock(owner.getUUID()).isEmpty(), "new interaction creates no stock");
			owner.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);

			crucible.setStock(owner.getUUID(), List.of(named, second));
			CompoundTag oldSave = crucible.saveWithFullMetadata(TestUtil.regs(helper));
			crucible.loadWithComponents(net.minecraft.world.level.storage.TagValueInput.create(
				net.minecraft.util.ProblemReporter.DISCARDING, TestUtil.regs(helper), oldSave));

			stranger.setShiftKeyDown(true);
			CrucibleTestUtil.click(helper, stranger, CENTRE);
			helper.assertTrue(stranger.getInventory().isEmpty(), "a stranger cannot recover the owner's stock");
			helper.assertValueEqual(crucible.getStock(owner.getUUID()).size(), 2, "foreign click leaves both stacks saved");

			var inventory = owner.getInventory();
			for (int slot = 0; slot < inventory.getNonEquipmentItems().size(); slot++) {
				if (slot != inventory.getSelectedSlot()) inventory.setItem(slot, new ItemStack(Items.COBBLESTONE, 64));
			}
			owner.setShiftKeyDown(true);
			CrucibleTestUtil.click(helper, owner, CENTRE);
			helper.assertTrue(ItemStack.matches(owner.getMainHandItem(), named), "the fitting stack and its components are returned");
			helper.assertTrue(ItemStack.matches(crucible.getStock(owner.getUUID()).getFirst(), second), "overflow remains saved in full");
			helper.assertTrue(TestUtil.itemsNear(helper, CENTRE, 3).isEmpty(), "no overflow drops are created");

			inventory.setItem(1, owner.getMainHandItem().copy());
			owner.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
			helper.assertTrue(CrucibleTestUtil.click(helper, owner, CENTRE).consumesAction(), "retry retrieves the remaining stack");
			helper.assertTrue(ItemStack.matches(owner.getMainHandItem(), second), "retry returns the exact remaining stack");
			helper.assertTrue(CrucibleTestUtil.freshCrucible(helper, crucible).getStock(owner.getUUID()).isEmpty(), "removal persists");

			inventory.setItem(2, owner.getMainHandItem().copy());
			owner.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
			CrucibleTestUtil.click(helper, owner, CENTRE);
			helper.assertTrue(owner.getMainHandItem().isEmpty(), "repeat click cannot duplicate a recovered stack");
		} finally {
			owner.setShiftKeyDown(false);
			stranger.setShiftKeyDown(false);
			owner.getInventory().clearContent();
			stranger.getInventory().clearContent();
		}
		helper.succeed();
	}

	@GameTest
	public void breakProtectionAndSingleCustomDrops(GameTestHelper helper) {
		NameAndId owner = TestUtil.player();
		FakePlayer actualOwner = FakePlayer.get(helper.getLevel(), new com.mojang.authlib.GameProfile(owner.id(), owner.name()));
		FakePlayer stranger = TestUtil.fakePlayer(helper, GameType.SURVIVAL);
		actualOwner.setGameMode(GameType.SURVIVAL);
		helper.setBlock(CENTRE, VeldarBlocks.CRUCIBLE);
		CrucibleBlockEntity crucible = CrucibleTestUtil.crucible(helper, CENTRE);
		try {
			TestUtil.withMasters(helper, () -> {
				ItemStack genuine = TestUtil.master(helper, "dry_wind", owner);
				crucible.placeItem(helper.getLevel(), owner.id(), genuine.copy());
				crucible.setStock(owner.id(), List.of(new ItemStack(Items.DIAMOND, 2)));
				crucible.setStock(stranger.getUUID(), List.of(new ItemStack(Items.EMERALD, 3)));
				helper.assertFalse(stranger.gameMode.destroyBlock(helper.absolutePos(CENTRE)), "foreign break refused");
				helper.assertBlockPresent(VeldarBlocks.CRUCIBLE, CENTRE);
				helper.assertTrue(actualOwner.gameMode.destroyBlock(helper.absolutePos(CENTRE)), "owner break allowed");
				helper.assertValueEqual(CrucibleTestUtil.countNearby(helper, CENTRE, new ItemStack(VeldarItems.CRUCIBLE)), 1,
					net.minecraft.network.chat.Component.literal("one self loot"));
				helper.assertValueEqual(CrucibleTestUtil.countNearby(helper, CENTRE, genuine), 1,
					net.minecraft.network.chat.Component.literal("one centre item"));
				helper.assertValueEqual(CrucibleTestUtil.countNearby(helper, CENTRE, new ItemStack(Items.DIAMOND)), 2,
					net.minecraft.network.chat.Component.literal("owner stock once"));
				helper.assertValueEqual(CrucibleTestUtil.countNearby(helper, CENTRE, new ItemStack(Items.EMERALD)), 3,
					net.minecraft.network.chat.Component.literal("other stock once"));
				for (ItemEntity drop : TestUtil.itemsNear(helper, CENTRE, 3)) {
					if (drop.getItem().is(Items.DIAMOND) || drop.getItem().is(Items.EMERALD)) {
						net.minecraft.world.level.storage.TagValueOutput out = net.minecraft.world.level.storage.TagValueOutput.createWithContext(
							net.minecraft.util.ProblemReporter.DISCARDING, TestUtil.regs(helper));
						drop.saveWithoutId(out);
						CompoundTag tag = out.buildResult();
						helper.assertTrue(tag.contains("Owner"), "stock drop has persistent target");
					}
				}
				int dropsBeforeSecondBreak = TestUtil.itemsNear(helper, CENTRE, 3).size();
				actualOwner.gameMode.destroyBlock(helper.absolutePos(CENTRE));
				helper.assertFalse(TestUtil.itemsNear(helper, CENTRE, 3).size() != dropsBeforeSecondBreak, "second break has no contents");
			});
		} finally {
			CrucibleTestUtil.clearDrops(helper, CENTRE);
			actualOwner.getInventory().clearContent();
			stranger.getInventory().clearContent();
		}
		helper.succeed();
	}

	@GameTest
	public void pedestalBreakAndCreativeDrops(GameTestHelper helper) {
		helper.setBlock(CENTRE, VeldarBlocks.PEDESTAL);
		PedestalBlockEntity pedestal = CrucibleTestUtil.pedestal(helper, CENTRE);
		CrucibleTestUtil.loadLegacyStack(pedestal, TestUtil.regs(helper), new ItemStack(Items.DIAMOND, 2));
		FakePlayer creative = TestUtil.fakePlayer(helper, GameType.CREATIVE);
		helper.assertTrue(creative.gameMode.destroyBlock(helper.absolutePos(CENTRE)), "pedestal break");
		helper.assertValueEqual(CrucibleTestUtil.countNearby(helper, CENTRE, new ItemStack(Items.DIAMOND)), 2,
			net.minecraft.network.chat.Component.literal("creative custom drop"));
		helper.assertTrue(CrucibleTestUtil.countNearby(helper, CENTRE, new ItemStack(VeldarItems.PEDESTAL)) == 0,
			"creative has no vanilla self drop");
		CrucibleTestUtil.clearDrops(helper, CENTRE);
		helper.succeed();
	}

	@GameTest
	public void fixedLayoutAndBeamsDoNotConsume(GameTestHelper helper) {
		helper.setBlock(CENTRE, VeldarBlocks.CRUCIBLE);
		CrucibleBlockEntity crucible = CrucibleTestUtil.crucible(helper, CENTRE);
		for (Direction direction : List.of(Direction.NORTH, Direction.EAST, Direction.SOUTH, Direction.WEST)) {
			helper.setBlock(CENTRE.relative(direction, 1), VeldarBlocks.PEDESTAL);
			helper.setBlock(CENTRE.relative(direction, 4), VeldarBlocks.PEDESTAL);
			helper.setBlock(CENTRE.relative(direction, 3), VeldarBlocks.PEDESTAL);
			helper.setBlock(CENTRE.relative(direction, 5), VeldarBlocks.PEDESTAL);
			PedestalBlockEntity nearest = CrucibleTestUtil.pedestal(helper, CENTRE.relative(direction, 3));
			nearest.placeItem(new ItemStack(Items.DIAMOND));
		}
		helper.setBlock(CENTRE.north(2).above(), VeldarBlocks.PEDESTAL);
		List<CrucibleBlockEntity.PedestalAt> layout = crucible.pedestals(helper.getLevel());
		helper.assertValueEqual(layout.size(), 4, net.minecraft.network.chat.Component.literal("four cardinal nearest pedestals"));
		for (CrucibleBlockEntity.PedestalAt at : layout) helper.assertValueEqual(at.distance(), 3,
			net.minecraft.network.chat.Component.literal("nearest in distance 2..4"));
		CompoundTag before = crucible.saveWithFullMetadata(TestUtil.regs(helper));
		List<CompoundTag> pedestalBefore = layout.stream().map(at -> at.pedestal().saveWithFullMetadata(TestUtil.regs(helper))).toList();
		helper.assertValueEqual(crucible.sendOfferingBeams(helper.getLevel()), 4, net.minecraft.network.chat.Component.literal("four beams"));
		helper.assertValueEqual(crucible.saveWithFullMetadata(TestUtil.regs(helper)), before, net.minecraft.network.chat.Component.literal("centre unchanged"));
		for (int i = 0; i < layout.size(); i++) helper.assertValueEqual(layout.get(i).pedestal().saveWithFullMetadata(TestUtil.regs(helper)),
			pedestalBefore.get(i), net.minecraft.network.chat.Component.literal("offering unchanged"));
		helper.succeed();
	}

	@GameTest
	public void recipeAndLootDefinitions(GameTestHelper helper) {
		ResourceKey<net.minecraft.world.item.crafting.Recipe<?>> key = ResourceKey.create(Registries.RECIPE, TestUtil.id("crucible"));
		RecipeHolder<?> holder = helper.getLevel().getServer().getRecipeManager().byKey(key).orElseThrow();
		net.minecraft.world.item.crafting.CraftingRecipe recipe = (net.minecraft.world.item.crafting.CraftingRecipe) holder.value();
		List<ItemStack> ingredients = new ArrayList<>(List.of(
			new ItemStack(VeldarItems.VELADIUM_INGOT), new ItemStack(VeldarItems.VELADIUM_INGOT),
			new ItemStack(VeldarItems.VELADIUM_INGOT), new ItemStack(VeldarItems.VELADIUM_INGOT),
			new ItemStack(Items.BLAST_FURNACE), new ItemStack(CrystalKind.JACINTH.shard()),
			new ItemStack(CrystalKind.JACINTH.shard()), ItemStack.EMPTY, ItemStack.EMPTY));
		CraftingInput input = CraftingInput.of(3, 3, ingredients);
		helper.assertTrue(recipe.matches(input, helper.getLevel()), "crucible recipe accepts the exact seven ingredients");
		helper.assertTrue(ItemStack.matches(recipe.assemble(input), new ItemStack(VeldarItems.CRUCIBLE)), "crucible recipe produces one crucible");
		ingredients.set(6, ItemStack.EMPTY);
		helper.assertFalse(recipe.matches(CraftingInput.of(3, 3, ingredients), helper.getLevel()), "crucible recipe rejects a missing shard");
		ingredients.set(6, new ItemStack(CrystalKind.JACINTH.shard()));
		ingredients.set(7, new ItemStack(Items.DIRT));
		helper.assertFalse(recipe.matches(CraftingInput.of(3, 3, ingredients), helper.getLevel()), "crucible recipe rejects an extra ingredient");
		helper.succeed();
	}

	@GameTest
	public void stoneBricksCraftFourPedestals(GameTestHelper helper) {
		var level = helper.getLevel();
		var recipes = level.getServer().getRecipeManager();
		ItemStack brick = new ItemStack(Items.STONE_BRICKS);
		CraftingInput input = CraftingInput.of(3, 3, List.of(
			brick, brick, brick,
			ItemStack.EMPTY, brick, ItemStack.EMPTY,
			brick, brick, brick));
		var recipe = recipes.getRecipeFor(RecipeType.CRAFTING, input, level).orElseThrow();
		helper.assertTrue(recipe.id().identifier().equals(TestUtil.id("pedestal")), "crafting grid selects the pedestal recipe");
		helper.assertTrue(ItemStack.matches(recipe.value().assemble(input), new ItemStack(VeldarItems.PEDESTAL, 4)),
			"one craft supplies all four pedestals for the crucible");
		helper.succeed();
	}

	private static void assertMalformed(GameTestHelper helper, Runnable load, String what) {
		boolean failed = false;
		try {
			load.run();
		} catch (RuntimeException expected) {
			failed = true;
		}
		helper.assertTrue(failed, what + " rejected");
	}
}
