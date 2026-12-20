package dev.veldar.test;

import java.util.Arrays;
import java.util.List;
import java.util.stream.Collectors;

import it.unimi.dsi.fastutil.ints.Int2ObjectMaps;

import net.fabricmc.fabric.api.gametest.v1.GameTest;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.StringTag;
import net.minecraft.network.HashedStack;
import net.minecraft.network.protocol.game.ClientboundContainerSetContentPacket;
import net.minecraft.network.protocol.game.ClientboundSoundPacket;
import net.minecraft.network.protocol.game.ServerboundContainerClickPacket;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.TagKey;
import net.minecraft.world.Container;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.MenuProvider;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.player.StackedItemContents;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.inventory.RecipeBookType;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.ItemContainerContents;
import net.minecraft.world.item.crafting.CraftingInput;
import net.minecraft.world.item.crafting.RecipeType;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.Vec3;

import dev.veldar.Veldar;
import dev.veldar.artifact.Artifacts;
import dev.veldar.artifact.Notch;
import dev.veldar.crafting.FoundryBlock;
import dev.veldar.crafting.FoundryBlockEntity;
import dev.veldar.crafting.FoundryMenu;
import dev.veldar.crafting.WorkbenchMenu;
import dev.veldar.crystal.CrystalKind;
import dev.veldar.fx.VeldarSound;
import dev.veldar.item.Svetets;
import dev.veldar.item.VeldarBlocks;
import dev.veldar.item.VeldarComponents;
import dev.veldar.item.VeldarItems;
import dev.veldar.izbornik.Knowledge;
import dev.veldar.mana.ManaService;

public final class CraftingStationsGameTest {
	private static final BlockPos STATION = new BlockPos(3, 1, 3);
	private static final int FUEL = 3;
	private static final int FOUNDRY_OUTPUT = 4;
	private static final int RESULT = WorkbenchMenu.RESULT;
	private static final int MAGIC_RESULT = WorkbenchMenu.MAGIC_RESULT;
	private static final int GRID = WorkbenchMenu.CRAFTING_START;
	private static final int CRYSTAL = WorkbenchMenu.CRYSTAL_START;
	private static final int LEGACY_OUTPUT = 12;

	@GameTest
	public void svetetsDropsSameColorAndEmitsFullLight(GameTestHelper helper) {
		for (Svetets lamp : Svetets.values()) {
			helper.setBlock(STATION, lamp.block());
			BlockPos pos = helper.absolutePos(STATION);
			BlockState state = helper.getLevel().getBlockState(pos);
			helper.assertTrue(state.is(Svetets.BLOCKS), lamp + " belongs to the well's block tag");
			helper.assertValueEqual(state.getLightEmission(), 15, lamp + " emits full light");
			helper.assertTrue(lamp.block().asItem() == lamp.item(), lamp + " has its own block item");
			helper.assertTrue(helper.getLevel().destroyBlock(pos, true), lamp + " breaks");
			helper.assertItemEntityCountIs(lamp.item(), STATION, 2, 1);
		}
		helper.succeed();
	}

	@GameTest
	public void svetetsCraftingUsesMatchingShardAndReturnsFour(GameTestHelper helper) {
		helper.setBlock(STATION, VeldarBlocks.MAGICAL_WORKBENCH);
		var connection = TestUtil.connect(helper);
		try {
			var player = connection.player();
			var menu = openWorkbench(helper, player);
			ManaService.set(player, ManaService.maxCenti(player));
			menu.getSlot(GRID).set(new ItemStack(VeldarItems.VELADIUM_INGOT));
			menu.getSlot(GRID + 4).set(new ItemStack(Items.STICK));
			menu.broadcastChanges();
			helper.assertValueEqual(menu.status(), WorkbenchMenu.MISSING_CRYSTALS, "lamp needs a shard");
			helper.assertTrue(menu.quickMoveStack(player, MAGIC_RESULT).isEmpty(), "materials alone cannot craft any lamp");
			helper.assertTrue(menu.getSlot(GRID).hasItem() && menu.getSlot(GRID + 4).hasItem(), "failed craft preserves both materials");

			menu.getSlot(CRYSTAL + 4).set(new ItemStack(Items.REDSTONE));
			menu.broadcastChanges();
			helper.assertTrue(menu.quickMoveStack(player, MAGIC_RESULT).isEmpty(), "a vanilla substitute cannot make a Svetets");
			menu.getSlot(CRYSTAL + 4).set(ItemStack.EMPTY);
			craftSvetets(helper, player, menu, Svetets.JACINTH, CrystalKind.JACINTH.shard());
			craftSvetets(helper, player, menu, Svetets.SERPENTINE, CrystalKind.SERPENTINE.shard());
			craftSvetets(helper, player, menu, Svetets.ROCK_CRYSTAL, CrystalKind.ROCK_CRYSTAL.shard());
			craftSvetets(helper, player, menu, Svetets.MORION, CrystalKind.MORION.shard());
			craftSvetets(helper, player, menu, Svetets.AMBER, CrystalKind.AMBER.shard());
		} finally {
			connection.leave();
		}
		helper.succeed();
	}

	private static void craftSvetets(GameTestHelper helper, ServerPlayer player, WorkbenchMenu menu,
			Svetets lamp, Item shard) {
		menu.getSlot(GRID).set(new ItemStack(VeldarItems.VELADIUM_INGOT));
		menu.getSlot(GRID + 4).set(new ItemStack(Items.STICK));
		ItemStack crystal = new ItemStack(shard);
		helper.assertTrue(menu.getSlot(CRYSTAL + 4).mayPlace(crystal), "matching shard fits a socket");
		menu.getSlot(CRYSTAL + 4).set(crystal);
		menu.broadcastChanges();
		int price = menu.priceCenti();
		helper.assertTrue(price > 0, "magic recipe publishes a positive Ether price");
		ManaService.set(player, price);
		menu.broadcastChanges();
		helper.assertValueEqual(menu.status(), WorkbenchMenu.READY, lamp + " can be crafted");
		helper.assertTrue(ItemStack.matches(menu.quickMoveStack(player, MAGIC_RESULT), new ItemStack(lamp.item(), 4)),
			"the shard crafts four lamps of exactly its color");
		helper.assertValueEqual(ManaService.centi(player), 0, "taking the result charges the published Ether price");
		helper.assertFalse(menu.getSlot(GRID).hasItem() || menu.getSlot(GRID + 4).hasItem()
			|| menu.getSlot(CRYSTAL + 4).hasItem(), "the craft consumes one of each ingredient");
	}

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

	private static long knocks(TestUtil.Connected viewer) {
		return TestUtil.Connected.only(viewer.sent(), ClientboundSoundPacket.class).stream()
			.filter(packet -> packet.getSound().value() == VeldarSound.STATION_WEAVE.event()).count();
	}

	@GameTest
	public void ordinaryBatchSoundsOnceAtTheWorkbench(GameTestHelper helper) {
		helper.setBlock(STATION, VeldarBlocks.MAGICAL_WORKBENCH);
		var connection = TestUtil.connect(helper);
		try {
			var player = connection.player();
			var menu = openWorkbench(helper, player);
			setVertical(menu, Items.BIRCH_PLANKS, 4);
			menu.broadcastChanges();
			helper.assertValueEqual(knocks(connection), 0L, "the preview is silent");
			menu.clicked(RESULT, 0, ContainerInput.QUICK_MOVE, player);
			helper.assertValueEqual(player.getInventory().countItem(Items.STICK), 16, "four ordinary recipes");
			helper.assertValueEqual(knocks(connection), 1L, "one workbench sound for the whole batch");
		} finally {
			connection.leave();
		}
		helper.succeed();
	}

	@GameTest
	public void workbenchChargesOnlyTheViewerTakingTheSharedResult(GameTestHelper helper) {
		helper.setBlock(STATION, VeldarBlocks.MAGICAL_WORKBENCH);
		var first = TestUtil.connect(helper);
		var second = TestUtil.connect(helper);
		try {
			var one = openWorkbench(helper, first.player());
			var two = openWorkbench(helper, second.player());
			helper.assertValueEqual(one.priceCenti(), 0, "an empty workbench has no powder quote");
			one.getSlot(CRYSTAL).set(new ItemStack(Items.AMETHYST_SHARD, 2));
			ManaService.set(first.player(), 174);
			ManaService.set(second.player(), 500);
			one.broadcastChanges();
			two.broadcastChanges();
			helper.assertTrue(one.hasMagicPreview() && two.hasMagicPreview(), "the legacy powder recipe still decodes");
			helper.assertValueEqual(one.status(), WorkbenchMenu.NO_ETHER, "one hundredth short is insufficient");
			helper.assertValueEqual(one.priceCenti(), 175, "powder quote from data");
			helper.assertValueEqual(one.etherCenti(), 174, "first viewer has personal Ether");
			helper.assertValueEqual(two.etherCenti(), 500, "second viewer has different Ether");
			helper.assertValueEqual(one.maxEtherCenti(), ManaService.maxCenti(first.player()), "reserve synced from actual player");
			one.clicked(MAGIC_RESULT, 0, ContainerInput.PICKUP, first.player());
			helper.assertTrue(one.getCarried().isEmpty(), "insufficient Ether transfers nothing");
			helper.assertValueEqual(knocks(first), 0L, "no crafting sound on failed payment");
			helper.assertValueEqual(two.getSlot(CRYSTAL).getItem().getCount(), 2, "failed craft keeps shared shards");

			ManaService.add(first.player(), 1);
			one.broadcastChanges();
			helper.assertValueEqual(one.status(), WorkbenchMenu.READY, "regeneration updates the same menu");
			one.clicked(MAGIC_RESULT, 1, ContainerInput.PICKUP, first.player());
			helper.assertTrue(one.getCarried().is(VeldarItems.CRYSTAL_POWDER), "right-click takes the full magic result");
			helper.assertValueEqual(ManaService.centi(first.player()), 0, "the viewer who takes the result pays once");
			helper.assertValueEqual(one.etherCenti(), 0, "the quote updates after payment");
			helper.assertTrue(two.getSlot(MAGIC_RESULT).getItem().is(VeldarItems.CRYSTAL_POWDER), "the other viewer still has a stale preview");
			helper.assertTrue(two.quickMoveStack(second.player(), MAGIC_RESULT).isEmpty(), "the other viewer cannot spend shared shards twice");
			helper.assertTrue(two.getSlot(CRYSTAL).getItem().isEmpty(), "exactly two shards were consumed");
			helper.assertValueEqual(ManaService.centi(second.player()), 500, "the other viewer never paid");
			helper.assertValueEqual(knocks(first), 1L, "one sound on the successful magic craft");
			helper.assertValueEqual(knocks(second), 1L, "a nearby viewer hears it once, with no duplicate from stale preview");
		} finally {
			second.leave();
			first.leave();
		}
		helper.succeed();
	}

	@GameTest
	public void joinedMagicRecipeUsesGridAndSocketsAndChecksDestination(GameTestHelper helper) {
		helper.setBlock(STATION, VeldarBlocks.MAGICAL_WORKBENCH);
		var connection = TestUtil.connect(helper);
		try {
			var player = connection.player();
			var menu = openWorkbench(helper, player);
			var inventory = player.getInventory();
			ManaService.set(player, 600);
			menu.getSlot(GRID).set(new ItemStack(Items.OAK_PLANKS));
			menu.getSlot(GRID + 4).set(new ItemStack(Items.OAK_PLANKS));
			menu.broadcastChanges();
			helper.assertTrue(menu.hasMagicPreview() && menu.getSlot(RESULT).getItem().isEmpty(), "diagonal planks match the magic materials only");
			helper.assertValueEqual(menu.status(), WorkbenchMenu.MISSING_CRYSTALS, "materials without sockets report missing crystals");

			menu.getSlot(CRYSTAL + 4).set(new ItemStack(Items.AMETHYST_SHARD));
			helper.assertFalse(menu.getSlot(CRYSTAL).mayPlace(new ItemStack(Items.AMETHYST_SHARD)), "duplicate shard IDs cannot occupy two sockets");
			helper.assertFalse(menu.getSlot(CRYSTAL).mayPlace(new ItemStack(Items.DIAMOND)), "ordinary ingredients cannot enter a socket");
			helper.assertFalse(menu.canDragTo(menu.getSlot(CRYSTAL)), "dragging cannot split one shard ID across sockets");
			menu.getSlot(CRYSTAL + 2).set(new ItemStack(Items.PRISMARINE_CRYSTALS));
			menu.broadcastChanges();
			helper.assertValueEqual(menu.status(), WorkbenchMenu.READY, "two different shards work in arbitrary positions");
			helper.assertTrue(ItemStack.matches(menu.getSlot(MAGIC_RESULT).getItem(), new ItemStack(Items.SPECTRAL_ARROW, 2)), "combined recipe's preview");
			helper.assertValueEqual(menu.priceCenti(), 600, "combined recipe's cost from data");

			menu.setCarried(new ItemStack(Items.DIRT));
			menu.clicked(MAGIC_RESULT, 0, ContainerInput.PICKUP, player);
			helper.assertTrue(menu.getCarried().is(Items.DIRT), "an incompatible cursor refuses the result");
			menu.setCarried(new ItemStack(Items.SPECTRAL_ARROW, 63));
			menu.clicked(MAGIC_RESULT, 1, ContainerInput.PICKUP, player);
			helper.assertValueEqual(menu.getCarried().getCount(), 63, "right-click cannot partially transfer a paid recipe");
			menu.setCarried(ItemStack.EMPTY);
			menu.clicked(MAGIC_RESULT, 0, ContainerInput.SWAP, player);
			menu.clicked(MAGIC_RESULT, 1, ContainerInput.THROW, player);
			menu.clicked(MAGIC_RESULT, 0, ContainerInput.QUICK_CRAFT, player);
			helper.assertFalse(menu.canDragTo(menu.getSlot(MAGIC_RESULT)), "drag cannot target a virtual result");
			helper.assertValueEqual(inventory.countItem(Items.SPECTRAL_ARROW), 0, "unsupported gestures transfer nothing");
			helper.assertItemEntityNotPresent(Items.SPECTRAL_ARROW, STATION, 3);

			for (int index = 0; index < 36; index++) inventory.setItem(index, new ItemStack(Items.DIRT, 64));
			inventory.setItem(0, new ItemStack(Items.SPECTRAL_ARROW, 63));
			helper.assertTrue(menu.quickMoveStack(player, MAGIC_RESULT).isEmpty(), "partial inventory room refuses the whole transfer");
			helper.assertValueEqual(inventory.getItem(0).getCount(), 63, "failed shift-click inserts no partial output");
			helper.assertValueEqual(ManaService.centi(player), 600, "every refused gesture preserves Ether");
			helper.assertTrue(menu.getSlot(GRID).hasItem() && menu.getSlot(CRYSTAL + 2).hasItem() && menu.getSlot(CRYSTAL + 4).hasItem(),
				"every refused gesture preserves both groups of ingredients");

			inventory.setItem(0, ItemStack.EMPTY);
			helper.assertTrue(ItemStack.matches(menu.quickMoveStack(player, MAGIC_RESULT), new ItemStack(Items.SPECTRAL_ARROW, 2)),
				"shift-click transfers the full result when room exists");
			helper.assertValueEqual(ManaService.centi(player), 0, "only the successful transfer costs Ether");
			helper.assertTrue(menu.getSlot(GRID).getItem().isEmpty() && menu.getSlot(GRID + 4).getItem().isEmpty()
				&& menu.getSlot(CRYSTAL + 2).getItem().isEmpty() && menu.getSlot(CRYSTAL + 4).getItem().isEmpty(),
				"combined recipe consumes both materials and sockets");
		} finally {
			connection.leave();
		}
		helper.succeed();
	}

	@GameTest
	public void sameStackStalePacketCannotChargeWhenRunicOfferBecomesAvailable(GameTestHelper helper) {
		helper.setBlock(STATION, VeldarBlocks.MAGICAL_WORKBENCH);
		var connection = TestUtil.connect(helper);
		try {
			var player = connection.player();
			var menu = openWorkbench(helper, player);
			setVertical(menu, Items.BIRCH_PLANKS, 3);
			menu.getSlot(CRYSTAL).set(new ItemStack(Items.PRISMARINE_CRYSTALS, 3));
			ManaService.set(player, 0);
			menu.broadcastChanges();
			helper.assertValueEqual(menu.status(), WorkbenchMenu.NO_ETHER, "only the runic offer is blocked");
			helper.assertTrue(menu.getSlot(RESULT).mayPickup(player) && !menu.getSlot(MAGIC_RESULT).mayPickup(player),
				"the ordinary slot remains usable while the runic one cannot be taken");
			ItemStack ordinaryResult = menu.getResultSlot().getItem().copy();
			helper.assertFalse(ordinaryResult.isEmpty(), "ordinary result is visible beside the parchment");
			helper.assertTrue(ItemStack.matches(menu.getSlot(MAGIC_RESULT).getItem(), ordinaryResult),
				"both slots display their identical result independently");
			int blockedState = menu.getStateId();
			ManaService.set(player, 1000);
			menu.broadcastChanges();
			helper.assertTrue(menu.getStateId() != blockedState, "availability advances the revision for the same visible item");
			helper.assertValueEqual(menu.priceCenti(), 300, "the parchment shows the runic price");
			connection.sent();

			resultPacket(player, menu, blockedState);
			helper.assertTrue(menu.getCarried().isEmpty(), "a stale packet cannot take the newly available offer");
			helper.assertValueEqual(ManaService.centi(player), 1000, "stale packet did not pay");
			helper.assertTrue(!TestUtil.Connected.only(connection.sent(), ClientboundContainerSetContentPacket.class).isEmpty(),
				"server sent a full resynchronization");

			int validState = menu.getStateId();
			resultPacket(player, menu, validState);
			resultPacket(player, menu, validState);
			helper.assertValueEqual(menu.getCarried().getCount(), 8, "two honest clicks can take the same unchanged offer");
			helper.assertValueEqual(ManaService.centi(player), 400, "each successful click pays once");
			helper.assertValueEqual(menu.getSlot(CRYSTAL).getItem().getCount(), 1, "two successful clicks consume two crystals");

			var sticksKey = ResourceKey.create(Registries.RECIPE, Identifier.withDefaultNamespace("stick"));
			var ordinaryRecipe = helper.getLevel().recipeAccess().byKey(sticksKey).orElseThrow();
			menu.handlePlacement(false, false, ordinaryRecipe, helper.getLevel(), player.getInventory());
			helper.assertTrue(menu.getSlot(RESULT).getItem().is(Items.STICK) && menu.getSlot(MAGIC_RESULT).getItem().is(Items.STICK),
				"the recipe book fills the grid without hiding either result");

			setVertical(menu, Items.OAK_PLANKS, 1);
			menu.getSlot(CRYSTAL + 2).set(new ItemStack(Items.AMETHYST_SHARD));
			menu.broadcastChanges();
			helper.assertTrue(menu.getSlot(RESULT).getItem().is(Items.STICK)
				&& menu.getSlot(MAGIC_RESULT).getItem().is(Items.SPECTRAL_ARROW), "a different recipe updates the runic slot");
			helper.assertValueEqual(menu.priceCenti(), 600, "no stale price survives a recipe change");
		} finally {
			connection.leave();
		}
		helper.succeed();
	}

	@GameTest
	public void ordinaryShiftClickDoesNotCrossIntoAnIdenticalPaidResult(GameTestHelper helper) {
		helper.setBlock(STATION, VeldarBlocks.MAGICAL_WORKBENCH);
		var connection = TestUtil.connect(helper);
		try {
			var player = connection.player();
			var menu = openWorkbench(helper, player);
			setVertical(menu, Items.BIRCH_PLANKS, 1);
			menu.getSlot(CRYSTAL).set(new ItemStack(Items.PRISMARINE_CRYSTALS, 2));
			ManaService.set(player, 500);
			menu.broadcastChanges();
			menu.clicked(RESULT, 0, ContainerInput.QUICK_MOVE, player);
			helper.assertValueEqual(player.getInventory().countItem(Items.STICK), 4, "ordinary shift-click ends at the ordinary recipe boundary");
			helper.assertTrue(menu.getResultSlot().getItem().isEmpty() && menu.getSlot(MAGIC_RESULT).getItem().is(Items.STICK), "only the separate runic result remains");
			helper.assertValueEqual(ManaService.centi(player), 500, "the ordinary action did not pay for the new magic result");
			helper.assertValueEqual(menu.getSlot(CRYSTAL).getItem().getCount(), 2, "no socket consumed by the ordinary action");
		} finally {
			connection.leave();
		}
		helper.succeed();
	}

	@GameTest
	public void cuttingKnowledgeIsPersonalAndStaleOffersCannotCharge(GameTestHelper helper) {
		helper.setBlock(STATION, VeldarBlocks.MAGICAL_WORKBENCH);
		var first = TestUtil.connect(helper);
		var second = TestUtil.connect(helper);
		try {
			var learner = first.player();
			var novice = second.player();
			var menu = openWorkbench(helper, learner);
			var other = openWorkbench(helper, novice);
			int fourSamples = Knowledge.CUTTING & ~Knowledge.SERPENTINE;
			Knowledge.study(learner, fourSamples);
			Knowledge.study(novice, fourSamples);
			ManaService.set(learner, 500);
			ManaService.set(novice, 500);
			for (CrystalKind kind : CrystalKind.values()) {
				menu.getSlot(GRID).set(new ItemStack(kind.shard(), 2));
				menu.getSlot(CRYSTAL).set(new ItemStack(kind.shard(), 10));
				menu.broadcastChanges();
				helper.assertFalse(menu.hasMagicPreview(), kind + " stays locked at four samples");
				helper.assertTrue(menu.quickMoveStack(learner, MAGIC_RESULT).isEmpty(), kind + " cannot be shift-crafted");
				helper.assertValueEqual(menu.getSlot(GRID).getItem().getCount(), 2, "locked result preserves the grid");
				helper.assertValueEqual(menu.getSlot(CRYSTAL).getItem().getCount(), 10, "locked result preserves the socket");
			}

			menu.getSlot(GRID).set(new ItemStack(CrystalKind.AMBER.shard(), 2));
			menu.getSlot(CRYSTAL).set(new ItemStack(CrystalKind.AMBER.shard(), 10));
			menu.broadcastChanges();
			int lockedState = menu.getStateId();
			var level = helper.getLevel();
			var cutAmber = level.recipeAccess().byKey(ResourceKey.create(Registries.RECIPE, Veldar.id("cut_amber"))).orElseThrow();
			menu.handlePlacement(true, true, cutAmber, level, learner.getInventory());
			resultPacket(learner, menu, lockedState);
			helper.assertTrue(menu.getCarried().isEmpty(), "a packet targeting the hidden result cannot take it");
			helper.assertValueEqual(ManaService.centi(learner), 500, "all denied attempts are free");

			Knowledge.study(learner, Knowledge.SERPENTINE);
			resultPacket(learner, menu, lockedState);
			helper.assertTrue(menu.getSlot(MAGIC_RESULT).getItem().is(VeldarItems.CUT_AMBER), "the fifth sample publishes the offer");
			resultPacket(learner, menu, lockedState);
			helper.assertTrue(menu.getCarried().isEmpty(), "replaying the locked state cannot take the new offer");
			helper.assertValueEqual(ManaService.centi(learner), 500, "stale packets spend no Ether");
			helper.assertValueEqual(menu.getSlot(GRID).getItem().getCount(), 2, "denied placement and packets preserve the grid");
			helper.assertValueEqual(menu.getSlot(CRYSTAL).getItem().getCount(), 10, "denied placement and packets preserve the socket");

			other.broadcastChanges();
			helper.assertFalse(other.hasMagicPreview(), "the shared inventory does not share the learner's knowledge");
			helper.assertTrue(menu.quickMoveStack(novice, MAGIC_RESULT).isEmpty(), "another player cannot use the learner's menu");
			resultPacket(novice, other, other.getStateId());
			other.clicked(MAGIC_RESULT, 1, ContainerInput.PICKUP, novice);
			other.clicked(MAGIC_RESULT, 0, ContainerInput.SWAP, novice);
			other.clicked(MAGIC_RESULT, 1, ContainerInput.THROW, novice);
			helper.assertTrue(other.getCarried().isEmpty() && novice.getInventory().countItem(VeldarItems.CUT_AMBER) == 0,
				"the novice takes nothing by packet, right click, hotbar swap or throw");
			helper.assertValueEqual(ManaService.centi(novice), 500, "the novice spends no Ether");

			resultPacket(learner, menu, menu.getStateId());
			helper.assertTrue(ItemStack.matches(menu.getCarried(), new ItemStack(VeldarItems.CUT_AMBER)),
				"the current offer delivers the authentic cut crystal");
			helper.assertValueEqual(ManaService.centi(learner), 400, "only the successful attempt costs Ether");
			helper.assertValueEqual(menu.getSlot(GRID).getItem().getCount(), 1, "only the successful attempt consumed a grid shard");
			helper.assertValueEqual(menu.getSlot(CRYSTAL).getItem().getCount(), 5, "only the successful attempt consumed socket shards");
		} finally {
			second.leave();
			first.leave();
		}
		helper.succeed();
	}

	private static void resultPacket(ServerPlayer player, WorkbenchMenu menu, int state) {
		player.connection.handleContainerClick(new ServerboundContainerClickPacket(menu.containerId, state, (short) MAGIC_RESULT,
			(byte) 0, ContainerInput.PICKUP, Int2ObjectMaps.emptyMap(), HashedStack.EMPTY));
	}

	private static void setVertical(WorkbenchMenu menu, Item plank, int count) {
		menu.getSlot(GRID).set(new ItemStack(plank, count));
		menu.getSlot(GRID + 3).set(new ItemStack(plank, count));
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
			menu.getSlot(CRYSTAL).set(new ItemStack(Items.AMETHYST_SHARD, 2));
			menu.broadcastChanges();
			helper.assertTrue(menu.getResultSlot().getItem().is(Items.CAKE), "a vanilla three-row recipe has its own output");
			helper.assertTrue(!menu.hasMagicPreview() && menu.priceCenti() == 0, "the ordinary result is free");
			helper.assertFalse(menu.canTakeItemForPickAll(new ItemStack(Items.CAKE), menu.getResultSlot()), "double-click cannot gather virtual output");
			helper.assertTrue(menu.quickMoveStack(player, WorkbenchMenu.CRAFTING_RESULT).is(Items.CAKE), "shift-click crafts ordinary result");
			helper.assertValueEqual(player.getInventory().countItem(Items.CAKE), 1, "one cake moved to player");
			for (int index = 0; index < 3; index++) {
				helper.assertTrue(menu.getSlot(WorkbenchMenu.CRAFTING_START + index).getItem().is(Items.BUCKET), "milk bucket returned");
			}
			helper.assertTrue(menu.getResultSlot().getItem().isEmpty(), "ordinary result recomputes after crafting");
			helper.assertValueEqual(menu.getSlot(CRYSTAL).getItem().getCount(), 2, "ordinary craft leaves magic input alone");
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
			menu.getSlot(CRYSTAL).set(new ItemStack(Items.AMETHYST_SHARD, 2));
			inventory.setItem(9, new ItemStack(Items.COPPER_INGOT));
			inventory.setItem(10, new ItemStack(Items.STRING));

			menu.handlePlacement(false, false, recipe, helper.getLevel(), inventory);
			helper.assertFalse(menu.getResultSlot().getItem().is(Items.RABBIT_HIDE), "the book cannot count the crystal in a socket");
			helper.assertValueEqual(menu.getSlot(CRYSTAL).getItem().getCount(), 2, "failed placement leaves sockets intact");

			inventory.setItem(11, new ItemStack(Items.AMETHYST_SHARD));
			menu.getSlot(WorkbenchMenu.CRAFTING_START).set(new ItemStack(Items.STONE));
			menu.handlePlacement(false, false, recipe, helper.getLevel(), inventory);
			helper.assertTrue(menu.getResultSlot().getItem().is(Items.RABBIT_HIDE), "vanilla book places datapack ingredients and computes result");
			helper.assertValueEqual(inventory.countItem(Items.STONE), 2, "native placement returns the prior grid contents");
			var stacked = new StackedItemContents();
			menu.fillCraftSlotsStackedContents(stacked);
			helper.assertTrue(stacked.canCraft(recipe.value(), null), "the book counts the persistent ordinary grid");
			menu.clicked(WorkbenchMenu.CRAFTING_RESULT, 0, ContainerInput.PICKUP, player);
			helper.assertTrue(ItemStack.matches(menu.getCarried(), new ItemStack(Items.RABBIT_HIDE, 2)), "normal click takes the datapack result");
			helper.assertFalse(menu.getResultSlot().getItem().is(Items.RABBIT_HIDE), "datapack ingredients were consumed");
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
	public void ordinaryArmorRecordsOnlyThePlayerWhoTakesIt(GameTestHelper helper) {
		helper.setBlock(STATION, VeldarBlocks.MAGICAL_WORKBENCH);
		var first = TestUtil.connect(helper);
		var second = TestUtil.connect(helper);
		try {
			ServerPlayer firstPlayer = first.player();
			ServerPlayer secondPlayer = second.player();
			firstPlayer.setGameMode(GameType.SURVIVAL);
			secondPlayer.setGameMode(GameType.SURVIVAL);
			var one = openWorkbench(helper, firstPlayer);
			var two = openWorkbench(helper, secondPlayer);
			for (int index : new int[]{0, 2, 3, 5}) {
				one.getSlot(GRID + index).set(new ItemStack(VeldarItems.VELADIUM_INGOT, 2));
			}
			one.broadcastChanges();
			two.broadcastChanges();
			helper.assertTrue(one.getResultSlot().getItem().is(VeldarItems.VELADIUM_BOOTS), "ordinary boots recipe is ready");

			for (int slot = 0; slot < Inventory.INVENTORY_SIZE; slot++) {
				firstPlayer.getInventory().setItem(slot, new ItemStack(Items.COBBLESTONE, 64));
			}
			one.clicked(RESULT, 0, ContainerInput.QUICK_MOVE, firstPlayer);
			helper.assertTrue(Artifacts.notches(one.getResultSlot().getItem()).isEmpty()
				&& Artifacts.notches(two.getResultSlot().getItem()).isEmpty(), "failed shift-click leaves both previews unmarked");
			helper.assertValueEqual(one.getSlot(GRID).getItem().getCount(), 2, "failed shift-click consumes no ingots");

			two.clicked(RESULT, 0, ContainerInput.PICKUP, secondPlayer);
			ItemStack pickedUp = two.getCarried();
			helper.assertTrue(pickedUp.is(VeldarItems.VELADIUM_BOOTS), "the second player takes one pair");
			int day = Notch.day(helper.getLevel().getServer());
			helper.assertValueEqual(Artifacts.notches(pickedUp).entries(), List.of(Notch.smith(secondPlayer.nameAndId(), day)),
				"the successful pickup names the second player");
			helper.assertValueEqual(two.getSlot(GRID).getItem().getCount(), 1, "exactly one craft was consumed");

			firstPlayer.getInventory().setItem(0, ItemStack.EMPTY);
			one.broadcastChanges();
			one.clicked(RESULT, 0, ContainerInput.QUICK_MOVE, firstPlayer);
			ItemStack delivered = firstPlayer.getInventory().getItem(0);
			helper.assertTrue(delivered.is(VeldarItems.VELADIUM_BOOTS), "shift-click delivers to the freed inventory slot");
			helper.assertValueEqual(Artifacts.notches(delivered).entries(), List.of(Notch.smith(firstPlayer.nameAndId(), day)),
				"shift-click marks the delivered output with its own smith");
			helper.assertTrue(one.getResultSlot().getItem().isEmpty(), "the two successful crafts consume the grid");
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

			setVertical(first, Items.OAK_PLANKS, 1);
			ItemStack shards = new ItemStack(Items.AMETHYST_SHARD, 4);
			shards.set(DataComponents.CUSTOM_NAME, net.minecraft.network.chat.Component.literal("shards to keep"));
			first.getSlot(CRYSTAL).set(shards);
			var physical = (Container) block;
			physical.setItem(9, new ItemStack(Items.DIAMOND, 3));
			physical.setItem(11, new ItemStack(Items.EMERALD));
			physical.setItem(LEGACY_OUTPUT, new ItemStack(VeldarItems.CRYSTAL_POWDER));
			first.broadcastChanges();
			helper.assertTrue(first.legacyOutput() && first.getResultSlot().getItem().is(VeldarItems.CRYSTAL_POWDER), "paid legacy output has first priority");
			connected.player().closeContainer();
			helper.assertValueEqual(connected.player().getInventory().countItem(VeldarItems.CRYSTAL_POWDER), 0, "closing leaves paid powder in block");
			back = ManaTestUtil.relog(helper, connected);
			moveNear(helper, back.player());
			var reopened = openWorkbench(helper, back.player());
			helper.assertTrue(reopened.getResultSlot().getItem().is(VeldarItems.CRYSTAL_POWDER), "paid legacy output survives relog");

			CompoundTag saved = block.saveWithFullMetadata(TestUtil.regs(helper));
			var restored = BlockEntity.loadStatic(pos, block.getBlockState(), saved, TestUtil.regs(helper));
			helper.assertTrue(restored instanceof Container, "persistent container reloads");
			helper.getLevel().setBlockEntity(restored);
			helper.assertFalse(reopened.stillValid(back.player()), "menu of old entity is stale");
			helper.assertTrue(reopened.quickMoveStack(back.player(), RESULT).isEmpty(), "stale menu cannot withdraw saved items");
			var loaded = openWorkbench(helper, back.player());
			helper.assertTrue(ItemStack.matches(loaded.getSlot(CRYSTAL).getItem(), shards), "new socket contents retain components");
			helper.assertTrue(loaded.getResultSlot().getItem().is(VeldarItems.CRYSTAL_POWDER), "NBT retains paid output");
			helper.destroyBlock(STATION);
			helper.setBlock(STATION, VeldarBlocks.MAGICAL_WORKBENCH);
			helper.assertFalse(loaded.stillValid(back.player()), "replacement invalidates the loaded menu");
			helper.assertTrue(loaded.quickMoveStack(back.player(), RESULT).isEmpty(), "old paid output has become a drop only");
			helper.assertItemEntityCountIs(Items.OAK_PLANKS, STATION, 2, 2);
			helper.assertItemEntityCountIs(Items.AMETHYST_SHARD, STATION, 2, 4);
			helper.assertItemEntityCountIs(Items.DIAMOND, STATION, 2, 3);
			helper.assertItemEntityCountIs(Items.EMERALD, STATION, 2, 1);
			helper.assertItemEntityCountIs(VeldarItems.CRYSTAL_POWDER, STATION, 2, 1);
			helper.assertItemEntityNotPresent(Items.STICK, STATION, 2);
		} finally {
			if (back != null) back.leave();
			else connected.leave();
		}
		helper.succeed();
	}

	@GameTest
	public void legacyOutputAndUnrecognizedInputsAreWithdrawnOnceForFree(GameTestHelper helper) {
		helper.setBlock(STATION, VeldarBlocks.MAGICAL_WORKBENCH);
		var physical = (Container) helper.getLevel().getBlockEntity(helper.absolutePos(STATION));
		physical.setItem(9, new ItemStack(Items.DIAMOND, 2));
		physical.setItem(LEGACY_OUTPUT, new ItemStack(VeldarItems.CRYSTAL_POWDER, 64));
		physical.getItem(LEGACY_OUTPUT).setCount(65); // Simulate a saved stack from an earlier stack-size limit.
		var first = TestUtil.connect(helper);
		var second = TestUtil.connect(helper);
		try {
			var one = openWorkbench(helper, first.player());
			var two = openWorkbench(helper, second.player());
			ManaService.set(first.player(), 0);
			ManaService.set(second.player(), 0);
			var inventory = first.player().getInventory();
			for (int index = 0; index < 36; index++) inventory.setItem(index, new ItemStack(Items.DIRT, 64));
			helper.assertTrue(one.quickMoveStack(first.player(), RESULT).isEmpty(), "old output cannot be taken into a full inventory");
			helper.assertValueEqual(physical.getItem(LEGACY_OUTPUT).getCount(), 65, "blocked destination leaves the entire old stack");
			inventory.setItem(0, ItemStack.EMPTY);
			helper.assertTrue(ItemStack.matches(one.quickMoveStack(first.player(), RESULT), new ItemStack(VeldarItems.CRYSTAL_POWDER, 64)),
				"previously paid powder is free to collect up to the current stack limit");
			helper.assertTrue(two.quickMoveStack(second.player(), RESULT).isEmpty(), "the other stale menu cannot take the same powder");
			helper.assertTrue(ItemStack.matches(two.quickMoveStack(second.player(), RESULT), new ItemStack(VeldarItems.CRYSTAL_POWDER)),
				"the excess above the current limit remains available");
			helper.assertTrue(two.getResultSlot().getItem().is(Items.DIAMOND), "the previous arbitrary input is returned next");
			helper.assertTrue(ItemStack.matches(two.quickMoveStack(second.player(), RESULT), new ItemStack(Items.DIAMOND, 2)),
				"unknown previous contents are available without payment or loss");
			helper.assertTrue(one.quickMoveStack(first.player(), RESULT).isEmpty(), "unknown previous contents cannot be collected twice");
			helper.assertValueEqual(ManaService.centi(first.player()), 0, "legacy powder costs nothing on collection");
			helper.assertValueEqual(ManaService.centi(second.player()), 0, "legacy materials cost nothing on collection");
		} finally {
			second.leave();
			first.leave();
		}
		helper.succeed();
	}

	@GameTest
	public void cleansingFlowerUsesOneRockCrystalAndOneBoneMeal(GameTestHelper helper) {
		var level = helper.getLevel();
		var recipes = level.getServer().getRecipeManager();
		var crystal = new ItemStack(CrystalKind.ROCK_CRYSTAL.shard());
		var meal = new ItemStack(Items.BONE_MEAL);
		var poppy = new ItemStack(Items.POPPY);
		for (var grid : List.of(List.of(poppy, meal, crystal, ItemStack.EMPTY),
				List.of(crystal, ItemStack.EMPTY, meal, new ItemStack(Items.DANDELION)))) {
			var input = CraftingInput.of(2, 2, grid);
			var recipe = recipes.getRecipeFor(RecipeType.CRAFTING, input, level).orElseThrow().value();
			helper.assertTrue(ItemStack.matches(recipe.assemble(input), new ItemStack(VeldarBlocks.CLEANSING_FLOWER)),
				"ordinary crafting gives one placeable cleansing flower");
		}
		for (var grid : List.of(List.of(poppy, meal, crystal, meal.copy()),
				List.of(poppy, meal, new ItemStack(Items.GOLD_INGOT), meal.copy()),
				List.of(poppy, meal, new ItemStack(Items.GOLD_INGOT), ItemStack.EMPTY),
				List.of(poppy, meal, new ItemStack(CrystalKind.JACINTH.shard()), ItemStack.EMPTY),
				List.of(poppy, crystal, ItemStack.EMPTY, ItemStack.EMPTY),
				List.of(new ItemStack(Items.SUNFLOWER), crystal, meal, ItemStack.EMPTY))) {
			helper.assertTrue(recipes.getRecipeFor(RecipeType.CRAFTING, CraftingInput.of(2, 2, grid), level).isEmpty(),
				"reject legacy or substituted flower ingredients " + grid);
		}
		helper.succeed();
	}

	@GameTest
	public void earlyLootRecipesCraftAndConsumeTheirInputs(GameTestHelper helper) {
		helper.setBlock(STATION, VeldarBlocks.MAGICAL_WORKBENCH);
		var connection = TestUtil.connect(helper);
		try {
			var player = connection.player();
			var menu = openWorkbench(helper, player);
			ManaService.set(player, 0);
			craftOrdinary(helper, player, menu, VeldarItems.CRYSTAL_CHARGER,
				Items.GLASS, VeldarItems.ETHER_LENS, Items.GLASS,
				Items.COPPER_INGOT, Items.REDSTONE, Items.COPPER_INGOT,
				Items.AIR, Items.COPPER_INGOT);
			craftOrdinary(helper, player, menu, VeldarItems.CRYSTAL_CHARGER,
				Items.AMETHYST_SHARD, Items.AMETHYST_SHARD, Items.AMETHYST_SHARD,
				Items.COPPER_INGOT, Items.REDSTONE, Items.COPPER_INGOT,
				Items.AIR, Items.COPPER_INGOT);
			craftOrdinary(helper, player, menu, VeldarItems.CLEANSING_FLOWER,
				Items.POPPY, Items.BONE_MEAL, VeldarItems.SMOLDERING_WICK);
			helper.assertValueEqual(ManaService.centi(player), 0, "ordinary recipes use no Ether");
		} finally {
			connection.leave();
		}
		helper.succeed();
	}

	private static void craftOrdinary(GameTestHelper helper, ServerPlayer player, WorkbenchMenu menu, Item result, Item... ingredients) {
		for (int index = 0; index < ingredients.length; index++) {
			menu.getSlot(GRID + index).set(new ItemStack(ingredients[index]));
		}
		menu.broadcastChanges();
		helper.assertTrue(ItemStack.matches(menu.getResultSlot().getItem(), new ItemStack(result)), "recipe previews one " + result);
		int before = player.getInventory().countItem(result);
		menu.clicked(RESULT, 0, ContainerInput.QUICK_MOVE, player);
		helper.assertValueEqual(player.getInventory().countItem(result), before + 1, "recipe delivers one " + result);
		for (int index = 0; index < ingredients.length; index++) {
			helper.assertTrue(menu.getSlot(GRID + index).getItem().isEmpty(), "recipe consumes slot " + index);
		}
	}

	@GameTest
	public void stationSurfacesRotateWithTheirFronts(GameTestHelper helper) {
		for (Direction facing : Direction.Plane.HORIZONTAL) {
			var forge = VeldarBlocks.SMALL_FOUNDRY.defaultBlockState().setValue(BlockStateProperties.HORIZONTAL_FACING, facing);
			var bench = VeldarBlocks.MAGICAL_WORKBENCH.defaultBlockState().setValue(BlockStateProperties.HORIZONTAL_FACING, facing);
			checkSurface(helper, forge, 0, 0, 13.375);
			checkSurface(helper, forge, 6, 0, 13);
			checkSurface(helper, forge, -6, 0, 16);
			checkSurface(helper, bench, 0, 0, 14);
			checkSurface(helper, bench, 0, -1.5, 14.875);
			checkSurface(helper, bench, 6, 4, 15.75);
		}
		helper.succeed();
	}

	private static void checkSurface(GameTestHelper helper, BlockState state, double forward, double right, double height) {
		var pos = helper.absolutePos(STATION);
		var facing = state.getValue(BlockStateProperties.HORIZONTAL_FACING);
		var point = Vec3.atBottomCenterOf(pos).relative(facing, forward / 16).relative(facing.getCounterClockWise(), right / 16);
		var level = helper.getLevel();
		for (var shape : List.of(state.getShape(level, pos), state.getCollisionShape(level, pos))) {
			var hit = shape.clip(point.add(0, 2, 0), point, pos);
			helper.assertTrue(hit != null && hit.getLocation().y == pos.getY() + height / 16,
				state + " expected surface height " + height + " at " + point);
		}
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
			helper.assertFalse(menu.getSlot(CRYSTAL).mayPlace(protectedCopper), "magic grid refuses an artifact");
			helper.assertFalse(menu.getResultSlot().mayPlace(new ItemStack(VeldarItems.CRYSTAL_POWDER)), "shared output rejects deposits");
			inventory.setItem(9, new ItemStack(Items.DIAMOND));
			helper.assertTrue(menu.quickMoveStack(player, WorkbenchMenu.PLAYER_START).is(Items.DIAMOND), "ordinary mineral shifts into crafting");
			helper.assertTrue(menu.getSlot(GRID).getItem().is(Items.DIAMOND), "ordinary ingredient lands in the shared grid");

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
	public void legacyWorldShardMigratesOnceAfterNbtLoad(GameTestHelper helper) {
		helper.setBlock(STATION, VeldarBlocks.MAGICAL_WORKBENCH);
		var level = helper.getLevel();
		var pos = helper.absolutePos(STATION);
		var original = level.getBlockEntity(pos);
		var shards = new ItemStack(CrystalKind.JACINTH.shard(), 2);
		shards.set(DataComponents.CUSTOM_NAME, net.minecraft.network.chat.Component.literal("saved world shards"));
		((Container) original).setItem(9, shards);
		var saved = original.saveWithFullMetadata(TestUtil.regs(helper));
		var restored = BlockEntity.loadStatic(pos, original.getBlockState(), saved, TestUtil.regs(helper));
		var inventory = (Container) restored;
		helper.assertTrue(ItemStack.matches(inventory.getItem(9), shards), "NBT restores the old input before migration");
		level.setBlockEntity(restored);
		var connection = TestUtil.connect(helper);
		try {
			var player = connection.player();
			var first = openWorkbench(helper, player);
			helper.assertTrue(ItemStack.matches(first.getSlot(CRYSTAL).getItem(), shards), "opening moves the world shard and retains its components");
			helper.assertTrue(inventory.getItem(9).isEmpty(), "migration clears the old slot");
			player.closeContainer();
			var reopened = openWorkbench(helper, player);
			helper.assertTrue(ItemStack.matches(reopened.getSlot(CRYSTAL).getItem(), shards), "reopening retains exactly the migrated stack");
			for (int index = 1; index < CrystalKind.values().length; index++) {
				helper.assertTrue(reopened.getSlot(CRYSTAL + index).getItem().isEmpty(), "no duplicate in another socket");
			}
			helper.assertTrue(inventory.getItem(9).isEmpty(), "reopening leaves the old slot empty");
			helper.assertValueEqual(player.getInventory().countItem(CrystalKind.JACINTH.shard()), 0, "opening does not duplicate shards into inventory");
		} finally {
			connection.leave();
		}
		helper.succeed();
	}

	@GameTest(maxTicks = 830)
	public void mineWorldShardsToCraftCrucible(GameTestHelper helper) {
		var level = helper.getLevel();
		var key = ResourceKey.create(Registries.RECIPE, Veldar.id("crystal_powder"));
		helper.assertTrue(level.recipeAccess().byKey(key).isPresent(), "the published powder recipe is loaded");
		var tag = TagKey.create(Registries.ITEM, Veldar.id("crystal_shards"));
		var tagged = TestUtil.regs(helper).lookupOrThrow(Registries.ITEM).getOrThrow(tag);
		helper.assertValueEqual(tagged.size(), CrystalKind.values().length, "the world shard tag contains only the five world shards");
		helper.setBlock(STATION, VeldarBlocks.MAGICAL_WORKBENCH);
		helper.setBlock(new BlockPos(2, 0, 2), Blocks.STONE);
		var connection = TestUtil.connect(helper);
		try {
			var player = connection.player();
			player.setGameMode(GameType.SURVIVAL);
			player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.IRON_PICKAXE));
			var menu = openWorkbench(helper, player);
			var socket = menu.getSlot(CRYSTAL);
			ManaService.set(player, 500);
			helper.assertFalse(socket.mayPlace(new ItemStack(Items.DIAMOND)), "a vanilla mineral is not a crystal");
			helper.assertTrue(menu.quickMoveStack(player, MAGIC_RESULT).isEmpty(), "an empty socket cannot craft powder");

			// The test datapack admits vanilla crystals into sockets at a different price.
			socket.set(new ItemStack(Items.AMETHYST_SHARD, 2));
			menu.broadcastChanges();
			helper.assertValueEqual(menu.priceCenti(), 175, "amethyst matches only the test recipe");
			socket.set(ItemStack.EMPTY);

			for (CrystalKind crystal : CrystalKind.values()) {
				ItemStack mined = mineDruse(helper, player, crystal);
				helper.assertTrue(mined.is(tag), "the mined " + crystal + " belongs to the world shard tag");
				player.getInventory().setItem(9, mined.split(2));
				helper.assertTrue(menu.quickMoveStack(player, WorkbenchMenu.PLAYER_START).is(crystal.shard()),
					"the mined shard enters a socket by shift-click");
				helper.assertTrue(socket.getItem().is(crystal.shard()), "the mined shard reaches the first socket");
				menu.broadcastChanges();
				int ether = ManaService.centi(player);
				helper.assertValueEqual(menu.priceCenti(), 100, "the published recipe costs one Ether");
				helper.assertTrue(ItemStack.matches(menu.quickMoveStack(player, MAGIC_RESULT), new ItemStack(VeldarItems.CRYSTAL_POWDER)),
					"each mined variety produces one powder");
				helper.assertValueEqual(ManaService.centi(player), ether - 100, "the crafter pays one personal Ether");
				helper.assertTrue(socket.getItem().isEmpty(), "the workbench consumes both shards");
			}
			helper.assertValueEqual(player.getInventory().countItem(VeldarItems.CRYSTAL_POWDER), 5, "all five powder batches reached the inventory");

			var firstShard = mineDruse(helper, player, CrystalKind.JACINTH).split(1);
			var secondShard = mineDruse(helper, player, CrystalKind.AMBER).split(1);
			player.closeContainer();
			var foundryPos = STATION.east(2);
			helper.setBlock(foundryPos, VeldarBlocks.SMALL_FOUNDRY);
			var foundry = helper.getBlockEntity(foundryPos, FoundryBlockEntity.class);
			int powderSlot = player.getInventory().findSlotMatchingItem(new ItemStack(VeldarItems.CRYSTAL_POWDER));
			foundry.setItem(0, player.getInventory().removeItem(powderSlot, 4));
			foundry.setItem(1, new ItemStack(Items.IRON_INGOT, 4));
			foundry.setItem(2, new ItemStack(Items.GOLD_INGOT, 4));
			foundry.setItem(FUEL, new ItemStack(Items.COAL));

			helper.runAfterDelay(810, () -> {
				try {
					finishWorldCrucible(helper, player, foundry, firstShard, secondShard);
					helper.succeed();
				} finally {
					connection.leave();
				}
			});
		} catch (RuntimeException | Error failure) {
			connection.leave();
			throw failure;
		}
	}

	private static void finishWorldCrucible(GameTestHelper helper, ServerPlayer player, FoundryBlockEntity foundry,
			ItemStack firstShard, ItemStack secondShard) {
		var ingots = new ItemStack(VeldarItems.VELADIUM_INGOT, 4);
		helper.assertTrue(ItemStack.matches(foundry.getItem(FOUNDRY_OUTPUT), ingots),
			"four batches of mined crystal powder smelt into four veladium ingots");
		for (int index = 0; index < 3; index++) helper.assertTrue(foundry.getItem(index).isEmpty(), "the melt consumed each ingredient");
		helper.assertTrue(ItemStack.matches(openFoundry(player, foundry).quickMoveStack(player, FOUNDRY_OUTPUT), ingots),
			"the player takes all four smelted ingots from the foundry");
		player.closeContainer();

		var menu = openWorkbench(helper, player);
		for (int index = 0; index < 4; index++) menu.getSlot(GRID + index).set(new ItemStack(Items.IRON_INGOT));
		menu.getSlot(GRID + 4).set(new ItemStack(Items.BLAST_FURNACE));
		menu.broadcastChanges();
		helper.assertTrue(menu.getResultSlot().getItem().isEmpty(), "the old iron path is gone");

		var inventory = player.getInventory();
		int ingotSlot = inventory.findSlotMatchingItem(ingots);
		for (int index = 0; index < 3; index++) menu.getSlot(GRID + index).set(inventory.removeItem(ingotSlot, 1));
		menu.getSlot(GRID + 5).set(firstShard);
		menu.getSlot(GRID + 6).set(secondShard);
		menu.broadcastChanges();
		helper.assertTrue(menu.getResultSlot().getItem().isEmpty(), "iron cannot replace the fourth veladium ingot");

		menu.getSlot(GRID + 3).set(inventory.removeItem(ingotSlot, 1));
		menu.getSlot(GRID + 4).set(ItemStack.EMPTY);
		menu.broadcastChanges();
		helper.assertTrue(menu.getResultSlot().getItem().isEmpty(), "the blast furnace is required");

		menu.getSlot(GRID + 4).set(new ItemStack(Items.BLAST_FURNACE));
		menu.getSlot(GRID + 6).set(ItemStack.EMPTY);
		menu.broadcastChanges();
		helper.assertTrue(menu.getResultSlot().getItem().isEmpty(), "one shard is insufficient");

		menu.getSlot(GRID + 6).set(secondShard);
		menu.broadcastChanges();
		int ether = ManaService.centi(player);
		helper.assertTrue(ItemStack.matches(menu.quickMoveStack(player, RESULT), new ItemStack(VeldarItems.CRUCIBLE)),
			"four smelted ingots, a blast furnace and two different mined shards craft the crucible");
		helper.assertValueEqual(inventory.countItem(VeldarItems.CRUCIBLE), 1, "one crucible reached the player's inventory");
		helper.assertValueEqual(ManaService.centi(player), ether, "ordinary crucible crafting costs no Ether");
		for (int index = 0; index < 7; index++) helper.assertTrue(menu.getSlot(GRID + index).getItem().isEmpty(), "all seven inputs were consumed");
	}

	private static ItemStack mineDruse(GameTestHelper helper, ServerPlayer player, CrystalKind crystal) {
		var druse = STATION.west(2);
		helper.setBlock(druse.below(), Blocks.STONE);
		helper.setBlock(druse, crystal.druse());
		helper.assertTrue(player.gameMode.destroyBlock(helper.absolutePos(druse)), "the player mines " + crystal);
		var drops = TestUtil.itemsNear(helper, druse, 1);
		helper.assertValueEqual(drops.size(), 1, "the druse drops one stack");
		var drop = drops.getFirst();
		var mined = drop.getItem().copy();
		drop.discard();
		helper.assertTrue(mined.is(crystal.shard()) && mined.getCount() >= 2, "the pickaxe yields this druse's shards");
		return mined;
	}

	@GameTest
	public void publishedPowderRequiresWorldShards(GameTestHelper helper) {
		var level = helper.getLevel();
		var key = ResourceKey.create(Registries.RECIPE, Veldar.id("crystal_powder"));
		helper.assertTrue(level.recipeAccess().byKey(key).isPresent(), "the powder recipe loads with its original ID");
		helper.setBlock(STATION, VeldarBlocks.MAGICAL_WORKBENCH);
		var connection = TestUtil.connect(helper);
		try {
			var menu = openWorkbench(helper, connection.player());
			var player = connection.player();
			ManaService.fill(player);
			helper.assertFalse(menu.getSlot(CRYSTAL).mayPlace(new ItemStack(Items.DIAMOND)), "a vanilla mineral is not a crystal");
			helper.assertTrue(menu.quickMoveStack(player, MAGIC_RESULT).isEmpty(), "an empty socket cannot craft powder");

			var tag = TagKey.create(Registries.ITEM, Veldar.id("crystal_shards"));
			var shards = level.registryAccess().lookupOrThrow(Registries.ITEM).get(tag).stream().flatMap(holders -> holders.stream()).toList();
			helper.assertValueEqual(shards.stream().map(holder -> holder.value()).collect(Collectors.toSet()),
				Arrays.stream(CrystalKind.values()).map(CrystalKind::shard).collect(Collectors.toSet()),
				"the published tag contains exactly the five registered shard types");
			for (var shard : shards) {
				player.getInventory().setItem(9, new ItemStack(shard, 2));
				helper.assertTrue(menu.quickMoveStack(player, WorkbenchMenu.PLAYER_START).is(shard), "tagged world shard moves by shift-click");
				helper.assertTrue(menu.getSlot(CRYSTAL).getItem().is(shard), "tagged world shard lands in the first magic slot");
				menu.broadcastChanges();
				helper.assertTrue(menu.quickMoveStack(player, MAGIC_RESULT).is(VeldarItems.CRYSTAL_POWDER), "each world ingredient produces powder");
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
