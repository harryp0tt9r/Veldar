package dev.veldar.recall;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ClientboundSoundPacket;
import net.minecraft.network.protocol.game.ClientboundSystemChatPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.ChestBlockEntity;

import net.fabricmc.fabric.api.gametest.v1.GameTest;

import eu.pb4.graves.grave.Grave;
import eu.pb4.graves.grave.GraveManager;
import eu.pb4.graves.grave.PositionedItemStack;
import eu.pb4.graves.other.Location;
import eu.pb4.graves.other.VanillaInventoryMask;

import dev.veldar.artifact.Artifacts;
import dev.veldar.data.ManaGrowth;
import dev.veldar.data.MasterRegistry;
import dev.veldar.data.VeldarAttachments;
import dev.veldar.fx.VeldarSound;
import dev.veldar.mana.ManaService;
import dev.veldar.master.MasterService;
import dev.veldar.sign.Sign;
import dev.veldar.sign.SignService;
import dev.veldar.test.TestUtil;

public final class RecallBatchGameTest {
	@GameTest
	public void onePressMovesEveryMasterThatFitsFromTheSameGrave(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			var connection = owner(helper);
			var player = connection.player();
			var level = helper.getLevel();
			try {
				var originals = List.of(
					TestUtil.master(helper, "lodestar", player.nameAndId(), 2),
					TestUtil.master(helper, "earth_rumble", player.nameAndId(), 2),
					TestUtil.master(helper, "night_hag", player.nameAndId(), 2));
				List<PositionedItemStack> positions = new ArrayList<>();
				for (int slot = 0; slot < originals.size(); slot++) {
					positions.add(new PositionedItemStack(originals.get(slot), slot, VanillaInventoryMask.INSTANCE, null));
				}
				BlockPos pos = helper.absolutePos(new BlockPos(2, 2, 4));
				var grave = Grave.create(GraveManager.INSTANCE, player, new Location(level.dimension().identifier(), pos), 0,
					Component.empty(), false, positions, level.getGameTime());
				GraveManager.INSTANCE.add(grave);
				helper.assertTrue(grave.placeBlocks(level), "source grave placed");

				var inventory = player.getInventory();
				int selected = inventory.getSelectedSlot();
				int spare = selected == 0 ? 1 : 0;
				for (int slot = 0; slot < Inventory.INVENTORY_SIZE; slot++) {
					if (slot != selected && slot != spare) inventory.setItem(slot, new ItemStack(Items.STONE, 64));
				}
				int before = ManaService.centi(player);
				connection.sent();
				helper.assertTrue(Recall.press(player), "one press recalls the artifacts that fit");
				var received = List.of(inventory.getItem(selected), inventory.getItem(spare));
				helper.assertTrue(received.getFirst() != received.getLast(), "the two positions hold distinct artifacts");
				helper.assertTrue(received.stream().allMatch(item -> originals.stream().anyMatch(original -> item == original)),
					"both original objects arrived");
				helper.assertTrue(grave.getItems().stream().filter(entry -> !entry.isEmpty()).count() == 1, "the third artifact stayed in the grave");
				helper.assertValueEqual(ManaService.centi(player), before - Recall.ETHER, Component.literal("one fee for the whole batch"));
				var sent = connection.sent();
				helper.assertTrue(TestUtil.Connected.only(sent, ClientboundSystemChatPacket.class).isEmpty(), "no overlay or chat on recall");
				var success = SignService.signs(player).stream().filter(sign -> sign.id().equals(Recall.POWER.withSuffix("_success"))).toList();
				helper.assertValueEqual(success, List.of(new Sign(Recall.POWER.withSuffix("_success"), 30, 30, 2)),
					Component.literal("one timed sign counts both returned originals"));
				var calls = TestUtil.Connected.only(sent, ClientboundSoundPacket.class).stream()
					.filter(packet -> packet.getSound().value() == VeldarSound.RECALL_CALL.event()).toList();
				helper.assertTrue(calls.size() == 2 && calls.getFirst().getY() != calls.getLast().getY(),
					"one call at the player and one at the grave for both originals");
				helper.assertFalse(Recall.press(player), "repeated press cannot take a third item");
				helper.assertValueEqual(ManaService.centi(player), before - Recall.ETHER, Component.literal("no repeat charge"));
				helper.assertTrue(TestUtil.Connected.only(connection.sent(), ClientboundSystemChatPacket.class).isEmpty(),
					"no overlay or chat on refusal");
			} finally {
				connection.leave();
			}
		}, "lodestar", "earth_rumble", "night_hag");
		helper.succeed();
	}

	@GameTest
	public void recoveryCompletesAPartiallySavedBatchWithNoSecondFee(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			var connection = owner(helper);
			var player = connection.player();
			var level = helper.getLevel();
			var server = level.getServer();
			var ledger = new RecallJournal(server);
			try {
				ItemStack first = TestUtil.master(helper, "lodestar", player.nameAndId(), 2);
				ItemStack second = TestUtil.master(helper, "earth_rumble", player.nameAndId(), 2);
				BlockPos pos = helper.absolutePos(new BlockPos(2, 2, 3));
				level.setBlockAndUpdate(pos, Blocks.CHEST.defaultBlockState());
				var chest = (ChestBlockEntity) level.getBlockEntity(pos);
				chest.setItem(0, first);
				chest.setItem(1, second);
				int selected = player.getInventory().getSelectedSlot();
				int spare = selected == 0 ? 1 : 0;
				UUID batch = UUID.randomUUID();
				var firstMove = move(player, first, selected, batch);
				var secondMove = move(player, second, spare, batch);
				helper.assertTrue(ledger.prepare(List.of(secondMove, firstMove)), "write the full batch before withdrawing anything");
				try {
					ItemStack firstTransfer = Recall.withdraw(player, firstMove, source(player, first));
					helper.assertTrue(firstTransfer == first && Recall.deliver(player, firstMove, firstTransfer, selected), "first item and batch debit saved");
					helper.assertTrue(Recall.withdraw(player, secondMove, source(player, second)) == second, "second source saved, recipient not yet delivered");
					ManaService.set(player, 0);
					server.saveEverything(true, true, true);
					var restarted = new RecallJournal(server);
					Recall.recover(server, restarted);
					helper.assertTrue(player.getInventory().getItem(selected) == first, "first delivery was not touched");
					TestUtil.assertSame(helper, second, player.getInventory().getItem(spare), "second recovered after the partial save");
					helper.assertTrue(restarted.entries().isEmpty(), "both receipts cleared their escrow entries");
					Recall.recover(server, new RecallJournal(server));
					helper.assertValueEqual(ManaService.centi(player), 0, Component.literal("the rest of a paid batch needs no Ether"));
				} finally {
					ledger.complete(List.of(firstMove, secondMove));
				}
			} finally {
				connection.leave();
			}
		}, "lodestar", "earth_rumble");
		helper.succeed();
	}

	@GameTest
	public void transferWaitsForItsEscrowAndRecallFollowsTheNewOwner(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			var giverConnection = owner(helper);
			var recipientConnection = owner(helper);
			var giver = giverConnection.player();
			var recipient = recipientConnection.player();
			var level = helper.getLevel();
			var server = level.getServer();
			var registry = MasterRegistry.get(server);
			var ledger = Objects.requireNonNull(Recall.journal());
			var master = TestUtil.def("earth_rumble");
			ItemStack own = TestUtil.master(helper, "earth_rumble", giver.nameAndId(), 2);
			var extra = MasterService.issueAdditional(server, master, giver.nameAndId(), 2);
			try {
				BlockPos pos = helper.absolutePos(new BlockPos(2, 2, 3));
				level.setBlockAndUpdate(pos, Blocks.CHEST.defaultBlockState());
				var chest = (ChestBlockEntity) level.getBlockEntity(pos);
				chest.setItem(0, own);
				chest.setItem(1, extra.stack());
				var pending = move(giver, extra.stack(), 0, UUID.randomUUID());
				var other = move(giver, own, 1, UUID.randomUUID());
				helper.assertTrue(ledger.prepare(List.of(pending, other)), "both receipts start pending");
				try {
					giver.setItemInHand(InteractionHand.MAIN_HAND, chest.removeItemNoUpdate(1));
					var before = registry.entry(master.id(), extra.entry().instance());
					var failed = TestUtil.command(server, giver.createCommandSourceStack(),
						"veldar transfer " + recipient.getPlainTextName());
					helper.assertTrue(!failed.succeeded() && failed.lines().stream()
						.anyMatch(line -> line.contains("Дождитесь завершения Призыва этой вещи.")), "transfer tells the sender to wait for Recall");
					helper.assertTrue(giver.getMainHandItem() == extra.stack() && recipient.getMainHandItem().isEmpty(),
						"the pending item stays in the giver's hand");
					helper.assertValueEqual(registry.entry(master.id(), extra.entry().instance()), before, Component.literal("no registry mutation"));

					helper.assertTrue(ledger.complete(pending), "confirm the selected instance");
					helper.assertValueEqual(MasterService.transfer(giver, recipient), MasterService.TransferResult.TRANSFERRED,
						Component.literal("another UUID of the same type does not block transfer"));
					helper.assertTrue(ledger.complete(other), "confirm the other instance");
					chest.setItem(1, recipient.getInventory().removeItemNoUpdate(recipient.getInventory().getSelectedSlot()));

					helper.assertTrue(Recall.press(giver), "the old owner can still recall the instance they own");
					helper.assertTrue(giver.getMainHandItem() == own && chest.getItem(0).isEmpty(), "the original owned item was returned");
					helper.assertTrue(chest.getItem(1) == extra.stack(), "the transferred instance stays in storage");
					helper.assertTrue(Recall.press(recipient), "the new owner can recall the transferred instance");
					helper.assertTrue(recipient.getMainHandItem() == extra.stack() && chest.getItem(1).isEmpty(), "the recipient gets the transferred item");
				} finally {
					ledger.complete(List.of(pending, other));
				}
			} finally {
				registry.discardAdditional(master.id(), extra.entry().instance());
				recipientConnection.leave();
				giverConnection.leave();
			}
		}, "earth_rumble");
		helper.succeed();
	}

	private static TestUtil.Connected owner(GameTestHelper helper) {
		var connection = TestUtil.connect(helper);
		var player = connection.player();
		player.setGameMode(GameType.SURVIVAL);
		player.setAttached(VeldarAttachments.MANA_GROWTH, new ManaGrowth(true, true, true, true));
		ManaService.fill(player);
		return connection;
	}

	private static RecallSource.Located source(ServerPlayer player, ItemStack stack) {
		return RecallSource.find(player.level(), Artifacts.data(stack).instance()).getFirst();
	}

	private static RecallJournal.Move move(ServerPlayer player, ItemStack stack, int destination, UUID batch) {
		var data = Artifacts.data(stack);
		var found = source(player, stack);
		return new RecallJournal.Move(UUID.randomUUID(), player.getUUID(), data.master().orElseThrow(), data.instance(), found.address(), found.path(),
			destination, stack.copy(), Optional.of(batch));
	}
}
