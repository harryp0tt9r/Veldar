package dev.veldar.test;

import java.util.List;

import net.fabricmc.fabric.api.gametest.v1.GameTest;

import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.TagKey;
import net.minecraft.world.MenuProvider;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.ItemContainerContents;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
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
	private static final int BENCH_OUTPUT = 3;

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
	public void workbenchChargesOnceAndReturnsPersonalItems(GameTestHelper helper) {
		helper.setBlock(STATION, VeldarBlocks.MAGICAL_WORKBENCH);
		var first = TestUtil.connect(helper);
		var second = TestUtil.connect(helper);
		try {
			var one = openWorkbench(helper, first.player());
			var two = openWorkbench(helper, second.player());
			one.getSlot(2).set(new ItemStack(Items.AMETHYST_SHARD, 4));
			helper.assertTrue(two.getSlot(2).getItem().isEmpty(), "second player has independent inputs");

			ManaService.set(first.player(), 174);
			boolean crafted = one.clickMenuButton(first.player(), WorkbenchMenu.CRAFT_BUTTON);
			helper.assertFalse(crafted, "one hundredth short is insufficient");
			helper.assertValueEqual(ManaService.centi(first.player()), 174, "failed craft keeps ether");
			helper.assertValueEqual(one.getSlot(2).getItem().getCount(), 4, "failed craft keeps shards");
			helper.assertTrue(one.getSlot(BENCH_OUTPUT).getItem().isEmpty(), "failed craft keeps output empty");

			ManaService.set(first.player(), 175);
			helper.assertTrue(one.clickMenuButton(first.player(), WorkbenchMenu.CRAFT_BUTTON), "exact amount crafts");
			helper.assertValueEqual(ManaService.centi(first.player()), 0, "configured ether paid exactly once");
			helper.assertValueEqual(one.getSlot(2).getItem().getCount(), 2, "configured ingredient count consumed");
			helper.assertTrue(one.getSlot(BENCH_OUTPUT).getItem().is(VeldarItems.CRYSTAL_POWDER), "powder in output");
			helper.assertFalse(one.clickMenuButton(first.player(), WorkbenchMenu.CRAFT_BUTTON), "repeated packet cannot craft for free");
			helper.assertFalse(one.clickMenuButton(second.player(), WorkbenchMenu.CRAFT_BUTTON), "other viewer cannot use the first menu");

			ManaService.set(first.player(), 175);
			one.getSlot(BENCH_OUTPUT).set(new ItemStack(VeldarItems.CRYSTAL_POWDER, 64));
			helper.assertFalse(one.clickMenuButton(first.player(), WorkbenchMenu.CRAFT_BUTTON), "full result refuses the craft");
			helper.assertValueEqual(ManaService.centi(first.player()), 175, "blocked result keeps ether");
			helper.assertValueEqual(one.getSlot(2).getItem().getCount(), 2, "blocked result keeps ingredients");
			helper.assertTrue(one.quickMoveStack(first.player(), BENCH_OUTPUT).is(VeldarItems.CRYSTAL_POWDER), "shift-click removes powder");
			helper.assertTrue(one.clickMenuButton(first.player(), WorkbenchMenu.CRAFT_BUTTON), "a free output allows the next craft");

			one.getSlot(0).set(new ItemStack(Items.AMETHYST_SHARD, 2));
			ManaService.set(first.player(), 175);
			helper.setBlock(STATION, Blocks.AIR);
			helper.setBlock(STATION, VeldarBlocks.MAGICAL_WORKBENCH);
			helper.assertFalse(one.clickMenuButton(first.player(), WorkbenchMenu.CRAFT_BUTTON), "stale menu cannot craft");
			helper.assertValueEqual(ManaService.centi(first.player()), 175, "stale menu cannot charge");
			first.player().closeContainer();
			helper.assertValueEqual(first.player().getInventory().countItem(Items.AMETHYST_SHARD), 2, "close returns unspent shards");
			helper.assertValueEqual(first.player().getInventory().countItem(VeldarItems.CRYSTAL_POWDER), 65, "close returns paid output once");
		} finally {
			second.leave();
			first.leave();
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
			menu.getSlot(0).set(new ItemStack(Items.DIAMOND, 64));
			helper.assertFalse(menu.clickMenuButton(player, WorkbenchMenu.CRAFT_BUTTON), "ordinary vanilla minerals cannot craft powder");

			var tag = TagKey.create(Registries.ITEM, Veldar.id("crystal_shards"));
			var shards = level.registryAccess().lookupOrThrow(Registries.ITEM).get(tag).stream().flatMap(holders -> holders.stream()).toList();
			for (var shard : shards) {
				menu.getSlot(0).set(new ItemStack(shard, 2));
				helper.assertTrue(menu.clickMenuButton(player, WorkbenchMenu.CRAFT_BUTTON), "each world shard can be ground");
				helper.assertTrue(menu.quickMoveStack(player, BENCH_OUTPUT).is(VeldarItems.CRYSTAL_POWDER), "world ingredient produces powder");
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
