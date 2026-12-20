package dev.veldar.test;

import dev.veldar.crystal.CrystalKind;
import dev.veldar.item.VeldarItems;
import dev.veldar.izbornik.Izbornik;
import dev.veldar.izbornik.Journal;
import dev.veldar.izbornik.Knowledge;
import dev.veldar.izbornik.ResearchTableBlock;
import dev.veldar.izbornik.ResearchTableMenu;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;

public final class ResearchTableGameTest {
	@GameTest
	public void recordsAdvancedSamplesBeforeCraftPrerequisites(GameTestHelper helper) {
		BlockPos relative = new BlockPos(1, 1, 1);
		helper.setBlock(relative, ResearchTableBlock.state(Direction.NORTH, ResearchTableBlock.Part.LEFT));
		helper.setBlock(relative.east(), ResearchTableBlock.state(Direction.NORTH, ResearchTableBlock.Part.RIGHT));
		BlockPos pos = helper.absolutePos(relative);
		var connection = TestUtil.connect(helper);
		try {
			var player = connection.player();
			player.snapTo(pos.getX() + 0.5, pos.getY() + 1, pos.getZ() + 0.5);
			player.openMenu(helper.getLevel().getBlockState(pos).getMenuProvider(helper.getLevel(), pos)).orElseThrow();
			ResearchTableMenu menu = (ResearchTableMenu) player.containerMenu;
			var samples = new Item[] {
				CrystalKind.MORION.shard(), CrystalKind.AMBER.shard(), CrystalKind.JACINTH.shard(),
				CrystalKind.SERPENTINE.shard(), VeldarItems.CRYSTAL_POWDER, VeldarItems.VELADIUM_INGOT, VeldarItems.CRUCIBLE
			};
			int[] bits = {Knowledge.MORION, Knowledge.AMBER, Knowledge.JACINTH, Knowledge.SERPENTINE,
				Knowledge.POWDER, Knowledge.VELADIUM, Knowledge.CRUCIBLE};
			menu.getSlot(ResearchTableMenu.BOOK_SLOT).set(new ItemStack(Izbornik.BOOK));
			int mask = 0;
			for (int index = 0; index < samples.length; index++) {
				var sample = new ItemStack(samples[index]);
				var slot = menu.getSlot(ResearchTableMenu.FIRST_SAMPLE + index);
				helper.assertTrue(slot.mayPlace(sample), "advanced sample is accepted");
				helper.assertValueEqual(Knowledge.sample(sample), bits[index], "advanced sample maps to its own bit");
				slot.set(sample);
				mask |= bits[index];
			}
			menu.broadcastChanges();
			helper.assertValueEqual(menu.preview(), mask, "preview includes advanced samples");
			helper.assertTrue(menu.clickMenuButton(player, ResearchTableMenu.STUDY_BUTTON), "advanced samples can be studied early");
			helper.assertValueEqual(Knowledge.samples(player), mask, "all advanced samples are recorded without prerequisites");
			helper.assertFalse(Knowledge.unlocked(mask, 3), "advanced samples cannot bypass the legacy crystal recipe prerequisites");
			helper.assertValueEqual(menu.studyRevision(), 1, "one animation for the whole batch");
			helper.assertFalse(Knowledge.canCut(Knowledge.samples(player)), "four other shards do not open cutting");
			helper.assertFalse(menu.clickMenuButton(player, ResearchTableMenu.STUDY_BUTTON), "request replay cannot advance cutting");
			int last = ResearchTableMenu.FIRST_SAMPLE + samples.length;
			var rock = CrystalKind.ROCK_CRYSTAL.shard();
			menu.getSlot(last).set(new ItemStack(rock));
			menu.broadcastChanges();
			helper.assertValueEqual(menu.preview(), Knowledge.CRYSTAL, "the same menu lists only the newly added shard");
			helper.assertTrue(menu.clickMenuButton(player, ResearchTableMenu.STUDY_BUTTON), "the fifth kind can be studied without reopening");
			helper.assertValueEqual(menu.studyRevision(), 2, "only the second real study plays another animation");
			helper.assertValueEqual(Knowledge.samples(player), mask | Knowledge.CRYSTAL, "all earlier study bits are retained");
			helper.assertTrue(Knowledge.canCut(Knowledge.samples(player)), "the fifth kind opens cutting in the same session");
			helper.assertFalse(Knowledge.unlocked(Knowledge.samples(player), 3), "cutting needs no wood samples");
			player.closeContainer();
			helper.assertValueEqual(player.getInventory().countItem(rock), 1, "the fifth shard is returned");
			for (var item : samples) {
				helper.assertValueEqual(player.getInventory().countItem(item), 1, "advanced sample is returned");
			}
			helper.succeed();
		} finally {
			connection.leave();
		}
	}

	@GameTest
	public void cuttingUsesOneBatchOrSeveralPrivateTableSessions(GameTestHelper helper) {
		BlockPos relative = new BlockPos(1, 1, 1);
		helper.setBlock(relative, ResearchTableBlock.state(Direction.NORTH, ResearchTableBlock.Part.LEFT));
		helper.setBlock(relative.east(), ResearchTableBlock.state(Direction.NORTH, ResearchTableBlock.Part.RIGHT));
		BlockPos pos = helper.absolutePos(relative);
		var firstConnection = TestUtil.connect(helper);
		var secondConnection = TestUtil.connect(helper);
		try {
			var first = firstConnection.player();
			var second = secondConnection.player();
			var firstMenu = openTable(helper, first, pos);
			var secondMenu = openTable(helper, second, pos);
			CrystalKind[] shuffled = {
				CrystalKind.JACINTH, CrystalKind.ROCK_CRYSTAL, CrystalKind.SERPENTINE, CrystalKind.MORION, CrystalKind.AMBER
			};
			int amberSlot = ResearchTableMenu.FIRST_SAMPLE + shuffled.length - 1;
			for (int index = 0; index < shuffled.length; index++) {
				int slot = ResearchTableMenu.FIRST_SAMPLE + index;
				var item = shuffled[index].shard();
				secondMenu.getSlot(slot).set(new ItemStack(item));
				if (slot != amberSlot) firstMenu.getSlot(slot).set(new ItemStack(item));
			}
			var duplicate = CrystalKind.JACINTH.shard();
			firstMenu.getSlot(amberSlot).set(new ItemStack(duplicate, 2));
			firstMenu.broadcastChanges();
			secondMenu.broadcastChanges();
			int four = Knowledge.CUTTING & ~Knowledge.AMBER;
			helper.assertValueEqual(firstMenu.preview(), four, "duplicate shards still count as one kind");
			helper.assertValueEqual(secondMenu.preview(), Knowledge.CUTTING, "all five kinds are listed in one private batch");
			helper.assertFalse(firstMenu.clickMenuButton(second, ResearchTableMenu.STUDY_BUTTON), "an observer cannot commit another player's inputs");
			helper.assertTrue(firstMenu.clickMenuButton(first, ResearchTableMenu.STUDY_BUTTON), "the first reader studies four kinds");
			helper.assertValueEqual(Knowledge.samples(first), four, "four studied kinds are recorded");
			helper.assertFalse(Journal.unlocked(25, Knowledge.samples(first), false, false), "cutting remains closed after four");
			helper.assertFalse(firstMenu.clickMenuButton(first, ResearchTableMenu.STUDY_BUTTON), "an unchanged batch cannot be studied twice");
			helper.assertValueEqual(firstMenu.studyRevision(), 1, "a repeat study gives no extra revision");
			helper.assertValueEqual(Knowledge.samples(second), 0, "study on the same table does not transfer");
			first.closeContainer();

			helper.assertTrue(secondMenu.clickMenuButton(second, ResearchTableMenu.STUDY_BUTTON), "five kinds can be studied with one click");
			helper.assertValueEqual(Knowledge.samples(second), Knowledge.CUTTING, "the second reader opens cutting after one batch");
			helper.assertTrue(Knowledge.canCut(Knowledge.samples(second)), "the second reader can cut immediately");
			helper.assertValueEqual(secondMenu.studyRevision(), 1, "all five are one study");
			helper.assertValueEqual(Knowledge.samples(first), four, "the first reader still has four kinds");

			var reopened = openTable(helper, first, pos);
			reopened.getSlot(ResearchTableMenu.FIRST_SAMPLE).set(new ItemStack(duplicate));
			reopened.getSlot(amberSlot).set(new ItemStack(CrystalKind.AMBER.shard()));
			reopened.broadcastChanges();
			helper.assertValueEqual(reopened.preview(), Knowledge.AMBER, "the reopened table remembers previous samples");
			helper.assertFalse(firstMenu.clickMenuButton(first, ResearchTableMenu.STUDY_BUTTON), "the closed session cannot submit a study");
			helper.assertTrue(reopened.clickMenuButton(first, ResearchTableMenu.STUDY_BUTTON), "one new kind completes the earlier study");
			helper.assertValueEqual(Knowledge.samples(first), Knowledge.CUTTING, "the five accumulated kinds are recorded");
			helper.assertTrue(Knowledge.canCut(Knowledge.samples(first)), "completing study after reopening grants the same knowledge");
			first.closeContainer();
			second.closeContainer();
			helper.assertValueEqual(first.getInventory().countItem(duplicate), 4, "all copies of the repeated shard are returned");
			for (CrystalKind kind : shuffled) {
				helper.assertValueEqual(second.getInventory().countItem(kind.shard()), 1, "each part of the full batch is returned");
			}
		} finally {
			secondConnection.leave();
			firstConnection.leave();
		}
		helper.succeed();
	}

	private static ResearchTableMenu openTable(GameTestHelper helper, ServerPlayer player, BlockPos pos) {
		player.snapTo(pos.getX() + 0.5, pos.getY() + 1, pos.getZ() + 0.5);
		player.openMenu(helper.getLevel().getBlockState(pos).getMenuProvider(helper.getLevel(), pos)).orElseThrow();
		var menu = (ResearchTableMenu) player.containerMenu;
		menu.getSlot(ResearchTableMenu.BOOK_SLOT).set(new ItemStack(Izbornik.BOOK));
		return menu;
	}

	@GameTest
	public void mixedBatchKeepsInputsAndReturnsThem(GameTestHelper helper) {
		BlockPos relative = new BlockPos(1, 1, 1);
		helper.setBlock(relative, ResearchTableBlock.state(Direction.NORTH, ResearchTableBlock.Part.LEFT));
		helper.setBlock(relative.east(), ResearchTableBlock.state(Direction.NORTH, ResearchTableBlock.Part.RIGHT));
		BlockPos pos = helper.absolutePos(relative);
		var connection = TestUtil.connect(helper);
		try {
			var player = connection.player();
			player.snapTo(pos.getX() + 0.5, pos.getY() + 1, pos.getZ() + 0.5);
			player.openMenu(helper.getLevel().getBlockState(pos).getMenuProvider(helper.getLevel(), pos)).orElseThrow();
			ResearchTableMenu menu = (ResearchTableMenu) player.containerMenu;

			menu.getSlot(1).set(new ItemStack(Items.OAK_LEAVES, 3));
			menu.getSlot(2).set(new ItemStack(Items.BIRCH_LOG, 2));
			menu.getSlot(3).set(new ItemStack(Items.DARK_OAK_LEAVES));
			menu.getSlot(4).set(new ItemStack(Items.SPRUCE_LOG));
			menu.getSlot(5).set(new ItemStack(Items.BIRCH_LEAVES));
			menu.getSlot(6).set(new ItemStack(Items.OAK_PLANKS));
			menu.getSlot(7).set(new ItemStack(Items.SPRUCE_PLANKS));
			menu.getSlot(8).set(new ItemStack(Items.BIRCH_PLANKS));
			int lastSample = ResearchTableMenu.INPUT_COUNT - 1;
			helper.assertValueEqual(lastSample - ResearchTableMenu.FIRST_SAMPLE + 1, 9, "the table has nine sample slots");
			var shard = CrystalKind.ROCK_CRYSTAL.shard();
			player.getInventory().setItem(9, new ItemStack(shard));
			helper.assertTrue(menu.quickMoveStack(player, ResearchTableMenu.INPUT_COUNT).is(shard), "shift-click puts the shard into the matrix");
			helper.assertTrue(menu.getSlot(lastSample).getItem().is(shard), "shift-click reaches the ninth sample slot");
			helper.assertFalse(menu.clickMenuButton(player, ResearchTableMenu.STUDY_BUTTON), "the book is required");
			player.getInventory().setItem(9, new ItemStack(Izbornik.BOOK));
			helper.assertTrue(menu.quickMoveStack(player, ResearchTableMenu.INPUT_COUNT).is(Izbornik.BOOK), "shift-click routes the book to its dedicated slot");
			helper.assertTrue(menu.hasBook(), "the book is in the stand");
			menu.broadcastChanges();
			int mask = Knowledge.LEAVES | Knowledge.LOGS | Knowledge.PLANKS | Knowledge.CRYSTAL;
			helper.assertValueEqual(menu.preview(), mask, "preview deduplicates the mixed batch");
			helper.assertTrue(menu.clickMenuButton(player, ResearchTableMenu.STUDY_BUTTON), "the mixed batch commits");
			helper.assertValueEqual(Knowledge.samples(player), mask, "all four families are recorded");
			helper.assertValueEqual(menu.preview(), 0, "studied families leave the preview");
			helper.assertValueEqual(menu.studyRevision(), 1, "one animation for the whole batch");
			helper.assertFalse(menu.clickMenuButton(player, ResearchTableMenu.STUDY_BUTTON), "replaying the same batch does nothing");
			helper.assertValueEqual(menu.studyRevision(), 1, "repeating a batch starts no additional animation");

			helper.setBlock(relative.east(), Blocks.AIR);
			helper.assertFalse(menu.stillValid(player), "removing the other half invalidates the menu");
			player.closeContainer();
			helper.assertValueEqual(player.getInventory().countItem(Izbornik.BOOK), 1, "the book is returned");
			helper.assertValueEqual(player.getInventory().countItem(Items.OAK_LEAVES), 3, "all oak leaves are returned");
			helper.assertValueEqual(player.getInventory().countItem(Items.DARK_OAK_LEAVES), 1, "the duplicate family is returned");
			helper.assertValueEqual(player.getInventory().countItem(Items.BIRCH_LOG), 2, "both logs are returned");
			helper.assertValueEqual(player.getInventory().countItem(shard), 1, "the ninth sample is returned");
			for (var item : new Item[] {
					Items.SPRUCE_LOG, Items.BIRCH_LEAVES, Items.OAK_PLANKS, Items.SPRUCE_PLANKS, Items.BIRCH_PLANKS}) {
				helper.assertValueEqual(player.getInventory().countItem(item), 1, "the remaining sample is returned");
			}
			helper.succeed();
		} finally {
			connection.leave();
		}
	}
}
