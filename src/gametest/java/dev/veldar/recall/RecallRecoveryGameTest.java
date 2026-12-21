package dev.veldar.recall;

import java.util.List;
import java.util.UUID;

import net.minecraft.core.BlockPos;
import net.minecraft.core.NonNullList;
import net.minecraft.core.component.DataComponents;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.ItemContainerContents;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.ChestBlockEntity;

import org.jspecify.annotations.Nullable;

import net.fabricmc.fabric.api.gametest.v1.GameTest;

import eu.pb4.graves.GravesApi;
import eu.pb4.graves.grave.Grave;
import eu.pb4.graves.grave.GraveManager;
import eu.pb4.graves.grave.PositionedItemStack;
import eu.pb4.graves.other.Location;
import eu.pb4.graves.other.VanillaInventoryMask;

import dev.veldar.artifact.Artifacts;
import dev.veldar.crucible.CrucibleBlockEntity;
import dev.veldar.data.ManaGrowth;
import dev.veldar.data.VeldarAttachments;
import dev.veldar.item.VeldarBlocks;
import dev.veldar.mana.ManaService;
import dev.veldar.test.TestUtil;

public final class RecallRecoveryGameTest {
	private record SourceChange(Grave trigger, ChestBlockEntity destination) {
		void move() {
			destination.setItem(1, destination.removeItemNoUpdate(0));
		}
	}

	private static @Nullable SourceChange sourceChange;

	static {
		GravesApi.TAKEN.register((grave, player, stack) -> {
			SourceChange change = sourceChange;
			if (change != null && change.trigger() == grave) change.move();
		});
	}

	@GameTest
	public void recoversFromTheWitnessAfterTheEnderChestHolderLogsOut(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			var connection = owner(helper);
			var player = connection.player();
			var server = helper.getLevel().getServer();
			var holder = TestUtil.connect(helper);
			boolean loggedOut = false;
			try {
				ItemStack original = TestUtil.master(helper, "lodestar", player.nameAndId(), 2);
				holder.player().getEnderChestInventory().setItem(0, original);
				var data = Artifacts.data(original);
				var source = RecallSource.find(player.level(), data.instance()).getFirst();
				var move = new RecallJournal.Move(UUID.randomUUID(), player.getUUID(), data.master().orElseThrow(), data.instance(),
					source.address(), source.path(), player.getInventory().getSelectedSlot(), original.copy());
				var ledger = new RecallJournal(server);
				helper.assertTrue(ledger.prepare(move), "persist escrow before withdrawal");
				try {
					helper.assertTrue(Recall.withdraw(player, move, source) == original, "withdraw from the online holder, then persist its proof");
					holder.leave();
					loggedOut = true;
					helper.assertFalse(RecallSource.visible(player.level(), move.source()), "the holder is now offline");

					int before = ManaService.centi(player);
					var afterRestart = new RecallJournal(server);
					Recall.recover(server, afterRestart);
					TestUtil.assertSame(helper, original, player.getMainHandItem(), "durable source proof permits one delivery");
					helper.assertTrue(afterRestart.entries().isEmpty(), "the move is finalized without the old holder");
					Recall.recover(server, new RecallJournal(server));
					helper.assertValueEqual(ManaService.centi(player), before - Recall.ETHER, Component.literal("recovery debits once"));
				} finally {
					ledger.complete(move);
				}
			} finally {
				if (!loggedOut) holder.leave();
				connection.leave();
			}
		}, "lodestar");
		helper.succeed();
	}

	@GameTest
	public void withdrawsFromABoxOnTheCrucibleAndKeepsItsOtherContents(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			var connection = owner(helper);
			var player = connection.player();
			var level = helper.getLevel();
			try {
				ItemStack original = TestUtil.master(helper, "lodestar", player.nameAndId(), 2);
				original.set(DataComponents.CUSTOM_NAME, Component.literal("Звезда в шалкере"));
				ItemStack box = new ItemStack(Items.SHULKER_BOX);
				box.set(DataComponents.CONTAINER, ItemContainerContents.fromItems(List.of(new ItemStack(Items.APPLE), original)));
				BlockPos pos = helper.absolutePos(new BlockPos(2, 2, 3));
				level.setBlockAndUpdate(pos, VeldarBlocks.CRUCIBLE.defaultBlockState());
				var crucible = (CrucibleBlockEntity) level.getBlockEntity(pos);
				helper.assertTrue(crucible.placeOrdinaryItem(box), "an ordinary shulker is allowed on the center");
				int before = ManaService.centi(player);
				helper.assertTrue(Recall.press(player), "recall transfers the nested master");
				TestUtil.assertSame(helper, original, player.getMainHandItem(), "all nested master components are preserved");
				var remainder = NonNullList.withSize(2, ItemStack.EMPTY);
				crucible.getItem().get(DataComponents.CONTAINER).copyInto(remainder);
				helper.assertTrue(crucible.getItem().is(Items.SHULKER_BOX) && remainder.get(0).is(Items.APPLE) && remainder.get(1).isEmpty(),
					"the center keeps the box and the other item");
				helper.assertTrue(new RecallJournal(level.getServer()).entries().isEmpty(), "the completed transfer releases the journal");
				helper.assertValueEqual(ManaService.centi(player), before - Recall.ETHER, Component.literal("one fee"));
			} finally {
				connection.leave();
			}
		}, "lodestar");
		helper.succeed();
	}

	@GameTest
	public void aMovedSecondSourceLeavesNoEscrowWhenTheAttemptTookNothing(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			var connection = owner(helper);
			var player = connection.player();
			var level = helper.getLevel();
			try {
				ItemStack first = TestUtil.master(helper, "lodestar", player.nameAndId(), 2);
				ItemStack second = TestUtil.master(helper, "earth_rumble", player.nameAndId(), 2);
				BlockPos gravePos = helper.absolutePos(new BlockPos(2, 2, 4));
				var contents = List.of(new PositionedItemStack(new ItemStack(Items.APPLE), 0, VanillaInventoryMask.INSTANCE, null),
					new PositionedItemStack(first, 1, VanillaInventoryMask.INSTANCE, null));
				var grave = Grave.create(GraveManager.INSTANCE, player, new Location(level.dimension().identifier(), gravePos), 0,
					Component.empty(), false, contents, level.getGameTime());
				GraveManager.INSTANCE.add(grave);
				helper.assertTrue(grave.placeBlocks(level), "source grave placed");

				BlockPos chestPos = helper.absolutePos(new BlockPos(2, 2, 3));
				level.setBlockAndUpdate(chestPos, Blocks.CHEST.defaultBlockState());
				var chest = (ChestBlockEntity) level.getBlockEntity(chestPos);
				chest.setItem(0, second);
				sourceChange = new SourceChange(grave, chest);

				int before = ManaService.centi(player);
				helper.assertTrue(Recall.press(player), "the first item still arrives");
				helper.assertTrue(chest.getItem(1) == second && chest.getItem(0).isEmpty(), "the changed slot is respected");
				helper.assertTrue(new RecallJournal(level.getServer()).entries().isEmpty(), "a clean source failure leaves no pending move");
				helper.assertValueEqual(ManaService.centi(player), before - Recall.ETHER, Component.literal("only the first move is paid"));
			} finally {
				sourceChange = null;
				connection.leave();
			}
		}, "lodestar", "earth_rumble");
		helper.succeed();
	}

	private static TestUtil.Connected owner(GameTestHelper helper) {
		var connection = TestUtil.connect(helper);
		ServerPlayer player = connection.player();
		player.setGameMode(GameType.SURVIVAL);
		player.setAttached(VeldarAttachments.MANA_GROWTH, new ManaGrowth(true, true, true, true));
		ManaService.fill(player);
		return connection;
	}
}
