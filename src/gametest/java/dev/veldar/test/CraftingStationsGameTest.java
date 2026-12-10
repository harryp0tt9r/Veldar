package dev.veldar.test;

import java.util.List;

import net.fabricmc.fabric.api.gametest.v1.GameTest;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.StringTag;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.TagKey;
import net.minecraft.world.Container;
import net.minecraft.world.MenuProvider;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.player.StackedItemContents;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.inventory.RecipeBookType;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.ItemContainerContents;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.Vec3;

import dev.veldar.Veldar;
import dev.veldar.crafting.FoundryBlock;
import dev.veldar.crafting.FoundryBlockEntity;
import dev.veldar.crafting.FoundryMenu;
import dev.veldar.crafting.WorkbenchMenu;
import dev.veldar.item.VeldarBlocks;
import dev.veldar.item.VeldarComponents;
import dev.veldar.item.VeldarItems;
import dev.veldar.mana.ManaService;

public final class CraftingStationsGameTest {
	private static final BlockPos STATION = new BlockPos(3, 1, 3);
	private static final int FUEL = 3;
	private static final int FOUNDRY_OUTPUT = 4;

	@GameTest(maxTicks = 230)
	public void foundryResumesAndSharesAfterRelog(GameTestHelper helper) {
		FoundryBlockEntity foundry = foundry(helper);
		ingredients(foundry, 2);
		foundry.setItem(FUEL, new ItemStack(Items.COAL));

		helper.runAfterDelay(34, () -> {
			var connection = TestUtil.connect(helper);
			FoundryMenu before = openFoundry(connection.player(), foundry);
			TestUtil.Connected back = null;
			try {
				helper.assertTrue(before.progressFraction() > 0.1F && before.heatFraction() > 0.0F, "first menu sees an active melt");
				helper.assertTrue(foundry.getItem(FOUNDRY_OUTPUT).isEmpty(), "progress has not produced an early result");
				back = ManaTestUtil.relog(helper, connection);
				moveNear(helper, back.player());
				FoundryMenu after = openFoundry(back.player(), foundry);
				helper.assertValueEqual(after.progressFraction(), before.progressFraction(), "reopened menu retains progress");
				helper.assertTrue(after.getSlot(1).getItem().is(Items.IRON_INGOT), "reopened menu gets the shared input");

				CompoundTag data = foundry.saveWithFullMetadata(TestUtil.regs(helper));
				var loaded = (FoundryBlockEntity) BlockEntity.loadStatic(foundry.getBlockPos(), foundry.getBlockState(), data, TestUtil.regs(helper));
				helper.assertTrue(loaded != null, "foundry deserializes");
				helper.getLevel().setBlockEntity(loaded);
				helper.assertFalse(after.stillValid(back.player()), "menu bound to a replaced entity becomes stale");
				FoundryMenu reloaded = openFoundry(back.player(), loaded);
				helper.assertValueEqual(reloaded.progressFraction(), before.progressFraction(), "NBT retains progress");
				helper.assertValueEqual(reloaded.heatFraction(), before.heatFraction(), "NBT retains heat");
				helper.assertValueEqual(loaded.getItem(0).getCount(), 2, "NBT retains every input stack");
			} finally {
				if (back != null) back.leave();
				else connection.leave();
			}
		});

		helper.runAfterDelay(208, () -> {
			var loaded = helper.getBlockEntity(STATION, FoundryBlockEntity.class);
			helper.assertTrue(ItemStack.matches(loaded.getItem(FOUNDRY_OUTPUT), new ItemStack(VeldarItems.VELADIUM_INGOT)),
				"loaded foundry completes its original melt");
			for (int index = 0; index < 3; index++) helper.assertValueEqual(loaded.getItem(index).getCount(), 1, "one of each input consumed");

			var first = TestUtil.connect(helper);
			var second = TestUtil.connect(helper);
			try {
				FoundryMenu one = openFoundry(first.player(), loaded);
				FoundryMenu two = openFoundry(second.player(), loaded);
				helper.assertTrue(one.getSlot(FOUNDRY_OUTPUT).hasItem() && two.getSlot(FOUNDRY_OUTPUT).hasItem(), "two viewers see one result");
				helper.assertTrue(one.quickMoveStack(first.player(), -999).isEmpty(), "outside-slot request is ignored");
				helper.assertTrue(one.quickMoveStack(first.player(), FOUNDRY_OUTPUT).is(VeldarItems.VELADIUM_INGOT), "shift-click takes the result");
				helper.assertTrue(two.quickMoveStack(second.player(), FOUNDRY_OUTPUT).isEmpty(), "second viewer cannot take the same result");
				helper.assertValueEqual(first.player().getInventory().countItem(VeldarItems.VELADIUM_INGOT), 1, "exactly one output transferred");
			} finally {
				second.leave();
				first.leave();
			}
			helper.succeed();
		});
	}

	@GameTest(maxTicks = 265)
	public void foundryWaitsForOutputAndDropsInventory(GameTestHelper helper) {
		FoundryBlockEntity foundry = foundry(helper);
		ingredients(foundry, 2);
		foundry.setItem(FUEL, new ItemStack(Items.LAVA_BUCKET));
		foundry.setItem(FOUNDRY_OUTPUT, new ItemStack(VeldarItems.VELADIUM_INGOT, 64));
		helper.runAfterDelay(30, () -> {
			helper.assertBlockProperty(STATION, FoundryBlock.LIT, false);
			helper.assertTrue(foundry.getItem(FUEL).is(Items.LAVA_BUCKET), "blocked output leaves fuel untouched");
			helper.assertValueEqual(foundry.getItem(0).getCount(), 2, "blocked output leaves ingredients untouched");
			foundry.removeItem(FOUNDRY_OUTPUT, 1);
		});
		helper.runAfterDelay(242, () -> {
			helper.assertTrue(foundry.getItem(FUEL).is(Items.BUCKET), "lava fuel returns a bucket");
			helper.assertValueEqual(foundry.getItem(FOUNDRY_OUTPUT).getCount(), 64, "one ingot fills the last space");
			for (int index = 0; index < 3; index++) helper.assertValueEqual(foundry.getItem(index).getCount(), 1, "second melt waits for output");

			var viewer = TestUtil.connect(helper);
			try {
				var oldMenu = openFoundry(viewer.player(), foundry);
				helper.destroyBlock(STATION);
				helper.setBlock(STATION, VeldarBlocks.SMALL_FOUNDRY);
				helper.assertFalse(oldMenu.stillValid(viewer.player()), "new block at the same position invalidates the first menu");
				helper.assertTrue(oldMenu.quickMoveStack(viewer.player(), FOUNDRY_OUTPUT).isEmpty(), "stale menu cannot take dropped items");
				helper.assertItemEntityCountIs(Items.IRON_INGOT, STATION, 2, 1);
				helper.assertItemEntityCountIs(Items.GOLD_INGOT, STATION, 2, 1);
				helper.assertItemEntityCountIs(VeldarItems.CRYSTAL_POWDER, STATION, 2, 1);
				helper.assertItemEntityCountIs(Items.BUCKET, STATION, 2, 1);
				helper.assertItemEntityCountIs(VeldarItems.VELADIUM_INGOT, STATION, 2, 64);
			} finally {
				viewer.leave();
			}
			helper.succeed();
		});
	}

	@GameTest(maxTicks = 20)
	public void foundryRoutesShiftClicksAndRejectsProtectedInputs(GameTestHelper helper) {
		FoundryBlockEntity foundry = foundry(helper);
		var viewer = TestUtil.connect(helper);
		try {
			FoundryMenu menu = openFoundry(viewer.player(), foundry);
			viewer.player().getInventory().setItem(9, new ItemStack(Items.COAL, 4));
			viewer.player().getInventory().setItem(10, new ItemStack(Items.IRON_INGOT, 3));
			helper.assertTrue(menu.quickMoveStack(viewer.player(), 5).is(Items.COAL), "shift-click moves coal");
			helper.assertTrue(menu.quickMoveStack(viewer.player(), 6).is(Items.IRON_INGOT), "shift-click moves an ingredient");
			helper.assertValueEqual(foundry.getItem(FUEL).getCount(), 4, "coal in fuel slot");
			helper.assertValueEqual(foundry.getItem(0).getCount(), 3, "iron in ingredient slot");
			ItemStack artifact = TestUtil.framed(helper, Items.DIAMOND_SWORD, viewer.player().nameAndId());
			ItemStack markedIron = new ItemStack(Items.IRON_INGOT);
			markedIron.set(VeldarComponents.ARTIFACT, artifact.get(VeldarComponents.ARTIFACT));
			ItemStack holdingMaster = new ItemStack(Items.COAL);
			holdingMaster.set(DataComponents.CONTAINER, ItemContainerContents.fromItems(List.of(new ItemStack(VeldarItems.IRON_HEART))));
			helper.assertFalse(menu.getSlot(1).mayPlace(markedIron), "ingredient rejects artifacts");
			helper.assertFalse(menu.getSlot(FUEL).mayPlace(holdingMaster), "fuel cannot destroy contained master items");
			helper.assertFalse(menu.getSlot(FOUNDRY_OUTPUT).mayPlace(new ItemStack(VeldarItems.VELADIUM_INGOT)), "output refuses insertion");
		} finally {
			viewer.leave();
		}
		helper.succeed();
	}

	@GameTest
	public void workbenchChargesOnceForSharedIngredients(GameTestHelper helper) {
		helper.setBlock(STATION, VeldarBlocks.MAGICAL_WORKBENCH);
		var first = TestUtil.connect(helper);
		var second = TestUtil.connect(helper);
		try {
			var one = openWorkbench(helper, first.player());
			var two = openWorkbench(helper, second.player());
			one.getSlot(WorkbenchMenu.MAGIC_START).set(new ItemStack(Items.AMETHYST_SHARD, 2));
			helper.assertValueEqual(two.getSlot(WorkbenchMenu.MAGIC_START).getItem().getCount(), 2, "both viewers see the shared shards");

			ManaService.set(first.player(), 174);
			boolean crafted = one.clickMenuButton(first.player(), WorkbenchMenu.CRAFT_BUTTON);
			helper.assertFalse(crafted, "one hundredth short is insufficient");
			helper.assertValueEqual(ManaService.centi(first.player()), 174, "failed craft keeps ether");
			helper.assertValueEqual(one.getSlot(WorkbenchMenu.MAGIC_START).getItem().getCount(), 2, "failed craft keeps shards");
			helper.assertTrue(one.getSlot(WorkbenchMenu.MAGIC_RESULT).getItem().isEmpty(), "failed craft keeps output empty");

			ManaService.set(first.player(), 175);
			ManaService.set(second.player(), 175);
			helper.assertTrue(one.clickMenuButton(first.player(), WorkbenchMenu.CRAFT_BUTTON), "exact amount crafts");
			helper.assertValueEqual(ManaService.centi(first.player()), 0, "configured ether paid exactly once");
			helper.assertTrue(two.getSlot(WorkbenchMenu.MAGIC_START).getItem().isEmpty(), "configured ingredient count consumed");
			helper.assertTrue(two.getSlot(WorkbenchMenu.MAGIC_RESULT).getItem().is(VeldarItems.CRYSTAL_POWDER), "other viewer sees paid output");
			helper.assertFalse(one.clickMenuButton(first.player(), WorkbenchMenu.CRAFT_BUTTON), "repeated packet cannot craft for free");
			helper.assertFalse(two.clickMenuButton(second.player(), WorkbenchMenu.CRAFT_BUTTON), "other viewer cannot spend the same shards");
			helper.assertFalse(one.clickMenuButton(second.player(), WorkbenchMenu.CRAFT_BUTTON), "viewer cannot use the other menu");
			helper.assertValueEqual(ManaService.centi(second.player()), 175, "other viewer was never charged");

			two.getSlot(WorkbenchMenu.MAGIC_START + 2).set(new ItemStack(Items.AMETHYST_SHARD, 2));
			two.getSlot(WorkbenchMenu.MAGIC_RESULT).set(new ItemStack(VeldarItems.CRYSTAL_POWDER, 64));
			helper.assertFalse(two.clickMenuButton(second.player(), WorkbenchMenu.CRAFT_BUTTON), "full result refuses the craft");
			helper.assertValueEqual(ManaService.centi(second.player()), 175, "blocked result keeps ether");
			helper.assertValueEqual(two.getSlot(WorkbenchMenu.MAGIC_START + 2).getItem().getCount(), 2, "blocked result keeps ingredients");
			helper.assertTrue(one.quickMoveStack(first.player(), WorkbenchMenu.MAGIC_RESULT).is(VeldarItems.CRYSTAL_POWDER),
				"shift-click removes the physical powder");
			helper.assertTrue(two.quickMoveStack(second.player(), WorkbenchMenu.MAGIC_RESULT).isEmpty(), "output cannot be collected twice");
			helper.assertTrue(two.clickMenuButton(second.player(), WorkbenchMenu.CRAFT_BUTTON), "a free output allows the next craft");
			helper.assertValueEqual(ManaService.centi(second.player()), 0, "only the successful second craft pays");
		} finally {
			second.leave();
			first.leave();
		}
		helper.succeed();
	}

	@GameTest
	public void ordinaryGridUsesVanillaRemaindersWithoutEther(GameTestHelper helper) {
		helper.setBlock(STATION, VeldarBlocks.MAGICAL_WORKBENCH);
		var connection = TestUtil.connect(helper);
		try {
			var player = connection.player();
			var menu = openWorkbench(helper, player);
			ManaService.set(player, 0);
			ItemStack[] cake = {
				new ItemStack(Items.MILK_BUCKET), new ItemStack(Items.MILK_BUCKET), new ItemStack(Items.MILK_BUCKET),
				new ItemStack(Items.SUGAR), new ItemStack(Items.EGG), new ItemStack(Items.SUGAR),
				new ItemStack(Items.WHEAT), new ItemStack(Items.WHEAT), new ItemStack(Items.WHEAT)
			};
			for (int index = 0; index < cake.length; index++) menu.getSlot(WorkbenchMenu.CRAFTING_START + index).set(cake[index]);
			menu.getSlot(WorkbenchMenu.MAGIC_START).set(new ItemStack(Items.AMETHYST_SHARD, 2));
			menu.broadcastChanges();
			helper.assertTrue(menu.getResultSlot().getItem().is(Items.CAKE), "a vanilla three-row recipe has its own output");
			helper.assertTrue(menu.getSlot(WorkbenchMenu.MAGIC_RESULT).getItem().isEmpty(), "ordinary preview does not populate paid output");
			helper.assertFalse(menu.canTakeItemForPickAll(new ItemStack(Items.CAKE), menu.getResultSlot()), "double-click cannot gather virtual output");
			helper.assertTrue(menu.quickMoveStack(player, WorkbenchMenu.CRAFTING_RESULT).is(Items.CAKE), "shift-click crafts ordinary result");
			helper.assertValueEqual(player.getInventory().countItem(Items.CAKE), 1, "one cake moved to player");
			for (int index = 0; index < 3; index++) {
				helper.assertTrue(menu.getSlot(WorkbenchMenu.CRAFTING_START + index).getItem().is(Items.BUCKET), "milk bucket returned");
			}
			helper.assertTrue(menu.getResultSlot().getItem().isEmpty(), "ordinary result recomputes after crafting");
			helper.assertValueEqual(menu.getSlot(WorkbenchMenu.MAGIC_START).getItem().getCount(), 2, "ordinary craft leaves magic input alone");
			helper.assertValueEqual(ManaService.centi(player), 0, "ordinary crafting is free");
		} finally {
			connection.leave();
		}
		helper.succeed();
	}

	@GameTest
	public void ordinaryRecipeBookPlacesDatapackRecipeAndKeepsMagicSeparate(GameTestHelper helper) {
		helper.setBlock(STATION, VeldarBlocks.MAGICAL_WORKBENCH);
		var connection = TestUtil.connect(helper);
		try {
			var player = connection.player();
			var menu = openWorkbench(helper, player);
			var key = ResourceKey.create(Registries.RECIPE, Identifier.fromNamespaceAndPath("veldar-test", "workbench_ordinary"));
			var recipe = helper.getLevel().recipeAccess().byKey(key).orElseThrow();
			var inventory = player.getInventory();
			helper.assertValueEqual(menu.getRecipeBookType(), RecipeBookType.CRAFTING, "vanilla crafting recipe book type");
			helper.assertValueEqual(menu.getInputGridSlots().size(), 9, "book sees only the ordinary grid");
			menu.getSlot(WorkbenchMenu.CRAFTING_START).set(new ItemStack(Items.STONE));
			menu.getSlot(WorkbenchMenu.MAGIC_START).set(new ItemStack(Items.AMETHYST_SHARD, 2));
			menu.getSlot(WorkbenchMenu.MAGIC_START + 1).set(new ItemStack(Items.STRING, 4));
			inventory.setItem(9, new ItemStack(Items.COPPER_INGOT));

			menu.handlePlacement(false, false, recipe, helper.getLevel(), inventory);
			helper.assertTrue(menu.getResultSlot().getItem().isEmpty(), "magical slots do not account for ordinary placement");
			helper.assertValueEqual(menu.getSlot(WorkbenchMenu.MAGIC_START + 1).getItem().getCount(), 4, "failed placement leaves magical slots intact");

			inventory.setItem(10, new ItemStack(Items.STRING));
			menu.getSlot(WorkbenchMenu.CRAFTING_START).set(new ItemStack(Items.STONE));
			menu.handlePlacement(false, false, recipe, helper.getLevel(), inventory);
			helper.assertTrue(menu.getResultSlot().getItem().is(Items.RABBIT_HIDE), "vanilla book places datapack ingredients and computes result");
			helper.assertValueEqual(inventory.countItem(Items.STONE), 2, "native placement returns the prior grid contents");
			var stacked = new StackedItemContents();
			menu.fillCraftSlotsStackedContents(stacked);
			helper.assertTrue(stacked.canCraft(recipe.value(), null), "the book counts the persistent ordinary grid");
			menu.clicked(WorkbenchMenu.CRAFTING_RESULT, 0, ContainerInput.PICKUP, player);
			helper.assertTrue(ItemStack.matches(menu.getCarried(), new ItemStack(Items.RABBIT_HIDE, 2)), "normal click takes the datapack result");
			helper.assertTrue(menu.getResultSlot().getItem().isEmpty(), "datapack ingredients were consumed");
		} finally {
			connection.leave();
		}
		helper.succeed();
	}

	@GameTest
	public void staleOrdinaryPreviewCannotBeTakenTwice(GameTestHelper helper) {
		helper.setBlock(STATION, VeldarBlocks.MAGICAL_WORKBENCH);
		var first = TestUtil.connect(helper);
		var second = TestUtil.connect(helper);
		try {
			var one = openWorkbench(helper, first.player());
			var two = openWorkbench(helper, second.player());
			one.getSlot(WorkbenchMenu.CRAFTING_START).set(new ItemStack(Items.OAK_PLANKS));
			one.getSlot(WorkbenchMenu.CRAFTING_START + 3).set(new ItemStack(Items.OAK_PLANKS));
			one.broadcastChanges();
			two.broadcastChanges();
			helper.assertTrue(one.getResultSlot().getItem().is(Items.STICK) && two.getResultSlot().getItem().is(Items.STICK),
				"both viewers see the ordinary preview");
			one.clicked(WorkbenchMenu.CRAFTING_RESULT, 0, ContainerInput.PICKUP, first.player());
			helper.assertTrue(ItemStack.matches(one.getCarried(), new ItemStack(Items.STICK, 4)), "first viewer receives the crafted sticks");
			helper.assertTrue(two.getResultSlot().getItem().is(Items.STICK), "second menu still holds a stale preview before sync");
			two.clicked(WorkbenchMenu.CRAFTING_RESULT, 0, ContainerInput.PICKUP, second.player());
			helper.assertTrue(two.getCarried().isEmpty(), "stale preview cannot be picked up");
			helper.assertTrue(two.getResultSlot().getItem().isEmpty(), "stale preview is invalidated immediately");
			helper.assertTrue(two.quickMoveStack(second.player(), WorkbenchMenu.CRAFTING_RESULT).isEmpty(), "stale output cannot be shift-clicked");
		} finally {
			second.leave();
			first.leave();
		}
		helper.succeed();
	}

	@GameTest
	public void workbenchPersistsPhysicalSlotsAndDropsOnlyThoseSlots(GameTestHelper helper) {
		var legacyPalette = StringTag.valueOf("veldar:magical_workbench");
		var legacyState = BlockState.CODEC.parse(NbtOps.INSTANCE, legacyPalette).getOrThrow();
		helper.assertTrue(legacyState.is(VeldarBlocks.MAGICAL_WORKBENCH), "old palette still resolves the magical workbench");
		helper.assertValueEqual(legacyState.getValue(BlockStateProperties.HORIZONTAL_FACING), Direction.NORTH, "old palette defaults to north");
		helper.setBlock(STATION, legacyState);
		var connected = TestUtil.connect(helper);
		TestUtil.Connected back = null;
		try {
			var first = openWorkbench(helper, connected.player());
			var pos = helper.absolutePos(STATION);
			var block = helper.getLevel().getBlockEntity(pos);
			CompoundTag legacy = block.saveWithFullMetadata(TestUtil.regs(helper));
			legacy.remove("Items");
			var readLegacy = BlockEntity.loadStatic(pos, legacyState, legacy, TestUtil.regs(helper));
			helper.assertTrue(readLegacy instanceof Container container && container.isEmpty(), "older inventory-less workbench loads empty");

			first.getSlot(WorkbenchMenu.CRAFTING_START).set(new ItemStack(Items.OAK_PLANKS));
			first.getSlot(WorkbenchMenu.CRAFTING_START + 3).set(new ItemStack(Items.OAK_PLANKS));
			ItemStack shards = new ItemStack(Items.AMETHYST_SHARD, 4);
			shards.set(DataComponents.CUSTOM_NAME, net.minecraft.network.chat.Component.literal("shards to keep"));
			first.getSlot(WorkbenchMenu.MAGIC_START).set(shards);
			ManaService.set(connected.player(), 175);
			helper.assertTrue(first.clickMenuButton(connected.player(), WorkbenchMenu.CRAFT_BUTTON), "produce a physical output");
			first.broadcastChanges();
			helper.assertTrue(first.getResultSlot().getItem().is(Items.STICK), "virtual output exists at time of save");
			connected.player().closeContainer();
			helper.assertValueEqual(connected.player().getInventory().countItem(VeldarItems.CRYSTAL_POWDER), 0, "closing leaves paid powder in block");
			back = ManaTestUtil.relog(helper, connected);
			moveNear(helper, back.player());
			var reopened = openWorkbench(helper, back.player());
			helper.assertTrue(reopened.getSlot(WorkbenchMenu.MAGIC_RESULT).getItem().is(VeldarItems.CRYSTAL_POWDER), "paid output survives relog");

			CompoundTag data = block.saveWithFullMetadata(TestUtil.regs(helper));
			var restored = BlockEntity.loadStatic(pos, block.getBlockState(), data, TestUtil.regs(helper));
			helper.assertTrue(restored instanceof Container, "persistent container reloads");
			helper.getLevel().setBlockEntity(restored);
			helper.assertFalse(reopened.stillValid(back.player()), "menu of old entity is stale");
			helper.assertFalse(reopened.clickMenuButton(back.player(), WorkbenchMenu.CRAFT_BUTTON), "stale menu cannot consume saved shards");
			var loaded = openWorkbench(helper, back.player());
			helper.assertTrue(ItemStack.matches(loaded.getSlot(WorkbenchMenu.MAGIC_START).getItem(), shards.copyWithCount(2)), "magic ingredients retain components");
			helper.assertTrue(loaded.getSlot(WorkbenchMenu.MAGIC_RESULT).getItem().is(VeldarItems.CRYSTAL_POWDER), "NBT retains paid output");
			helper.assertTrue(loaded.getResultSlot().getItem().is(Items.STICK), "ordinary preview is rebuilt from saved inputs");
			helper.destroyBlock(STATION);
			helper.setBlock(STATION, VeldarBlocks.MAGICAL_WORKBENCH);
			helper.assertFalse(loaded.stillValid(back.player()), "replacement invalidates the loaded menu");
			helper.assertTrue(loaded.quickMoveStack(back.player(), WorkbenchMenu.MAGIC_RESULT).isEmpty(), "old paid output has become a drop only");
			helper.assertItemEntityCountIs(Items.OAK_PLANKS, STATION, 2, 2);
			helper.assertItemEntityCountIs(Items.AMETHYST_SHARD, STATION, 2, 2);
			helper.assertItemEntityCountIs(VeldarItems.CRYSTAL_POWDER, STATION, 2, 1);
			helper.assertItemEntityNotPresent(Items.STICK, STATION, 2);
		} finally {
			if (back != null) back.leave();
			else connected.leave();
		}
		helper.succeed();
	}

	@GameTest
	public void foundryDecodesPreviousPaletteOrientation(GameTestHelper helper) {
		CompoundTag legacyPalette = new CompoundTag();
		CompoundTag properties = new CompoundTag();
		legacyPalette.putString("id", "veldar:small_foundry");
		legacyPalette.put("properties", properties);
		for (Direction facing : Direction.Plane.HORIZONTAL) {
			properties.putString("facing", facing.getSerializedName());
			for (boolean lit : new boolean[] {false, true}) {
				properties.putString("lit", Boolean.toString(lit));
				var legacyState = BlockState.CODEC.parse(NbtOps.INSTANCE, legacyPalette).getOrThrow();
				helper.assertTrue(legacyState.is(VeldarBlocks.SMALL_FOUNDRY), "old palette still resolves the small foundry");
				helper.assertValueEqual(legacyState.getValue(BlockStateProperties.HORIZONTAL_FACING), facing, "foundry orientation preserved");
				helper.assertValueEqual(legacyState.getValue(FoundryBlock.LIT), lit, "foundry lit state preserved");
			}
		}
		helper.succeed();
	}

	@GameTest
	public void workbenchRoutesOrdinaryItemsAndProtectsRecipeBookInputs(GameTestHelper helper) {
		helper.setBlock(STATION, VeldarBlocks.MAGICAL_WORKBENCH);
		var connection = TestUtil.connect(helper);
		try {
			var player = connection.player();
			var menu = openWorkbench(helper, player);
			var inventory = player.getInventory();
			ItemStack artifact = TestUtil.framed(helper, Items.DIAMOND_SWORD, player.nameAndId());
			ItemStack protectedCopper = new ItemStack(Items.COPPER_INGOT);
			protectedCopper.set(VeldarComponents.ARTIFACT, artifact.get(VeldarComponents.ARTIFACT));
			helper.assertFalse(menu.getSlot(WorkbenchMenu.CRAFTING_START).mayPlace(protectedCopper), "ordinary grid refuses an artifact");
			helper.assertFalse(menu.getSlot(WorkbenchMenu.MAGIC_START).mayPlace(protectedCopper), "magic grid refuses an artifact");
			helper.assertFalse(menu.getSlot(WorkbenchMenu.MAGIC_RESULT).mayPlace(new ItemStack(VeldarItems.CRYSTAL_POWDER)),
				"paid output rejects deposits");
			inventory.setItem(9, new ItemStack(Items.AMETHYST_SHARD));
			helper.assertTrue(menu.quickMoveStack(player, WorkbenchMenu.PLAYER_START).is(Items.AMETHYST_SHARD), "test-only mineral shifts into ordinary crafting");
			helper.assertTrue(menu.getSlot(WorkbenchMenu.CRAFTING_START).getItem().is(Items.AMETHYST_SHARD), "stand-in is absent from the world tag");

			inventory.setItem(9, protectedCopper);
			inventory.setItem(10, new ItemStack(Items.STRING));
			var key = ResourceKey.create(Registries.RECIPE, Identifier.fromNamespaceAndPath("veldar-test", "workbench_ordinary"));
			var recipe = helper.getLevel().recipeAccess().byKey(key).orElseThrow();
			menu.handlePlacement(false, false, recipe, helper.getLevel(), inventory);
			helper.assertTrue(ItemStack.matches(inventory.getItem(9), protectedCopper), "native book cannot move a protected artifact into public slots");
			helper.assertTrue(menu.getResultSlot().getItem().isEmpty(), "protected resources cannot produce an ordinary result");
		} finally {
			connection.leave();
		}
		helper.succeed();
	}

	@GameTest
	public void publishedPowderRequiresWorldShards(GameTestHelper helper) {
		var level = helper.getLevel();
		var key = ResourceKey.create(Registries.RECIPE, Veldar.id("crystal_powder"));
		helper.assertTrue(level.recipeAccess().byKey(key).isPresent(), "the powder recipe loads even before world materials do");
		helper.setBlock(STATION, VeldarBlocks.MAGICAL_WORKBENCH);
		var connection = TestUtil.connect(helper);
		try {
			var menu = openWorkbench(helper, connection.player());
			var player = connection.player();
			ManaService.fill(player);
			menu.getSlot(WorkbenchMenu.MAGIC_START).set(new ItemStack(Items.DIAMOND, 64));
			helper.assertFalse(menu.clickMenuButton(player, WorkbenchMenu.CRAFT_BUTTON), "ordinary vanilla minerals cannot craft powder");
			menu.getSlot(WorkbenchMenu.MAGIC_START).set(ItemStack.EMPTY);

			var tag = TagKey.create(Registries.ITEM, Veldar.id("crystal_shards"));
			var shards = level.registryAccess().lookupOrThrow(Registries.ITEM).get(tag).stream().flatMap(holders -> holders.stream()).toList();
			for (var shard : shards) {
				player.getInventory().setItem(9, new ItemStack(shard, 2));
				helper.assertTrue(menu.quickMoveStack(player, WorkbenchMenu.PLAYER_START).is(shard), "tagged world shard moves by shift-click");
				helper.assertTrue(menu.getSlot(WorkbenchMenu.MAGIC_START).getItem().is(shard), "tagged world shard lands in the first magic slot");
				helper.assertTrue(menu.clickMenuButton(player, WorkbenchMenu.CRAFT_BUTTON), "each world shard can be ground");
				helper.assertTrue(menu.quickMoveStack(player, WorkbenchMenu.MAGIC_RESULT).is(VeldarItems.CRYSTAL_POWDER), "world ingredient produces powder");
			}
		} finally {
			connection.leave();
		}
		helper.succeed();
	}

	private static FoundryBlockEntity foundry(GameTestHelper helper) {
		helper.setBlock(STATION, VeldarBlocks.SMALL_FOUNDRY);
		return helper.getBlockEntity(STATION, FoundryBlockEntity.class);
	}

	private static void ingredients(FoundryBlockEntity foundry, int count) {
		foundry.setItem(0, new ItemStack(VeldarItems.CRYSTAL_POWDER, count));
		foundry.setItem(1, new ItemStack(Items.IRON_INGOT, count));
		foundry.setItem(2, new ItemStack(Items.GOLD_INGOT, count));
	}

	private static void moveNear(GameTestHelper helper, Player player) {
		Vec3 pos = helper.absoluteVec(new Vec3(2.5, 1, 2.5));
		player.snapTo(pos.x, pos.y, pos.z);
	}

	private static FoundryMenu openFoundry(ServerPlayer player, FoundryBlockEntity foundry) {
		player.openMenu(foundry).orElseThrow();
		return (FoundryMenu) player.containerMenu;
	}

	private static WorkbenchMenu openWorkbench(GameTestHelper helper, ServerPlayer player) {
		player.openMenu((MenuProvider) helper.getLevel().getBlockEntity(helper.absolutePos(STATION))).orElseThrow();
		return (WorkbenchMenu) player.containerMenu;
	}
}
