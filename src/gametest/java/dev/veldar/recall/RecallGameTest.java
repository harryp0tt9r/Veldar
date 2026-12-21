package dev.veldar.recall;

import java.util.UUID;

import net.minecraft.core.BlockPos;
import net.minecraft.core.NonNullList;
import net.minecraft.core.component.DataComponents;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ServerboundPlayerLoadedPacket;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.ItemContainerContents;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.ChestBlockEntity;

import net.fabricmc.fabric.api.gametest.v1.GameTest;

import dev.veldar.Veldar;
import dev.veldar.item.VeldarItems;
import dev.veldar.artifact.Artifacts;
import dev.veldar.combat.CombatClock;
import dev.veldar.crucible.CrucibleBlockEntity;
import dev.veldar.data.ManaGrowth;
import dev.veldar.data.MasterRegistry;
import dev.veldar.data.VeldarAttachments;
import dev.veldar.item.VeldarBlocks;
import dev.veldar.mana.ManaService;
import dev.veldar.test.ObeliskTestUtil;
import dev.veldar.test.TestUtil;

public final class RecallGameTest {
	@GameTest
	public void aLoadedSourceInAnotherDimensionRefusesForFree(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			var connected = owner(helper);
			var player = connected.player();
			var nether = helper.getLevel().getServer().getLevel(Level.NETHER);
			BlockPos at = new BlockPos(80, 120, 80);
			var before = nether.getBlockState(at);
			try {
				nether.setBlockAndUpdate(at, Blocks.CHEST.defaultBlockState());
				var chest = (ChestBlockEntity) nether.getBlockEntity(at);
				ItemStack original = TestUtil.master(helper, "lodestar", player.nameAndId(), 2);
				chest.setItem(0, original);
				int ether = ManaService.centi(player);
				helper.assertFalse(Recall.press(player), "the loaded chest is in another dimension");
				helper.assertTrue(chest.getItem(0) == original && player.getMainHandItem().isEmpty(), "the foreign source did not move");
				helper.assertTrue(ManaService.centi(player) == ether, "the refusal keeps Ether");
				chest.clearContent();
			} finally {
				nether.setBlockAndUpdate(at, before);
				connected.leave();
			}
		}, "lodestar");
		helper.succeed();
	}

	@GameTest
	public void recallWorksAgainAfterActualDeathAndRespawn(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			var connected = owner(helper);
			var player = connected.player();
			var server = helper.getLevel().getServer();
			var active = connected;
			try {
				ItemStack original = TestUtil.master(helper, "lodestar", player.nameAndId(), 2);
				chest(helper).setItem(0, original);
				helper.assertTrue(Recall.press(player), "the initial recall is successful");
				ObeliskTestUtil.optIn(player);
				player.connection.handleAcceptPlayerLoad(new ServerboundPlayerLoadedPacket());
				player.damageCooldownTime = 0;
				player.hurtServer(player.level(), player.level().damageSources().generic(), 1000.0F);
				helper.assertTrue(player.isDeadOrDying(), "the owner really died");
				var fresh = server.getPlayerList().respawn(player, false, Entity.RemovalReason.KILLED);
				active = new TestUtil.Connected(fresh, connected.channel());
				ManaService.fill(fresh);
				int ether = ManaService.centi(fresh);
				CombatClock.clear(fresh);
				helper.assertTrue(Recall.press(fresh), "the original can be recovered again immediately");
				helper.assertValueEqual(ManaService.centi(fresh), ether - Recall.ETHER, Component.literal("one debit per accepted batch"));
			} finally {
				active.leave();
			}
		}, "lodestar");
		helper.succeed();
	}

	@GameTest
	public void refusalsLeaveAnotherPlayersEnderChestUntouched(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			var connected = owner(helper);
			var player = connected.player();
			var holder = TestUtil.connect(helper);
			try {
				ItemStack original = TestUtil.master(helper, "lodestar", player.nameAndId(), 1);
				var source = holder.player().getEnderChestInventory();
				source.setItem(3, original);
				int before = ManaService.centi(player);
				helper.assertFalse(Recall.press(player), "stage I refuses the call");
				MasterRegistry.get(helper.getLevel().getServer()).setStage(Veldar.id("lodestar"), 2);
				helper.assertValueEqual(Artifacts.data(original).stage(), 1, Component.literal("the stored stack still has the old snapshot"));
				CombatClock.start(player);
				helper.assertFalse(Recall.press(player), "combat refuses the call");
				CombatClock.clear(player);
				for (int slot = 0; slot < Inventory.INVENTORY_SIZE; slot++) player.getInventory().setItem(slot, new ItemStack(Items.APPLE));
				helper.assertFalse(Recall.press(player), "a full inventory refuses the call");
				helper.assertTrue(source.getItem(3) == original, "both refusals preserve the source");
				helper.assertValueEqual(ManaService.centi(player), before, Component.literal("neither refusal spends Ether"));
				player.getInventory().clearContent();
				ManaService.set(player, 1100);
				helper.assertFalse(Recall.press(player), "eleven Ether is insufficient");
				helper.assertTrue(source.getItem(3) == original && ManaService.centi(player) == 1100,
					"insufficient Ether preserves the original");
				ManaService.fill(player);
				helper.assertTrue(Recall.press(player), "the available Ender Chest answers");
				helper.assertTrue(source.getItem(3).isEmpty() && player.getMainHandItem() == original, "the same stack moved to the selected slot");
			} finally {
				CombatClock.clear(player);
				holder.leave();
				connected.leave();
			}
		}, "lodestar");
		helper.succeed();
	}

	@GameTest
	public void takesTheOriginalStackFromTheCrucibleCentre(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			var connected = owner(helper);
			var player = connected.player();
			try {
				ItemStack master = TestUtil.master(helper, "lodestar", player.nameAndId(), 2);
				master.set(DataComponents.CUSTOM_NAME, Component.literal("Звезда на Горниле"));
				BlockPos centre = helper.absolutePos(new BlockPos(2, 2, 3));
				var level = helper.getLevel();
				level.setBlockAndUpdate(centre, VeldarBlocks.CRUCIBLE.defaultBlockState());
				var crucible = (CrucibleBlockEntity) level.getBlockEntity(centre);
				helper.assertTrue(crucible.placeItem(level, player.getUUID(), master), "the owner places the master in the centre");
				ItemStack original = crucible.getItem();
				helper.assertTrue(Recall.press(player), "the Crucible centre answers");
				helper.assertTrue(crucible.getItem().isEmpty() && player.getMainHandItem() == original, "the original centre stack moved to the selected slot");
			} finally {
				connected.leave();
			}
		}, "lodestar");
		helper.succeed();
	}
	@GameTest
	public void movesTheExactBoxedArtifactAndPreservesTheOtherContents(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			var connected = owner(helper);
			var player = connected.player();
			try {
				ItemStack original = TestUtil.master(helper, "lodestar", player.nameAndId(), 2);
				original.set(DataComponents.CUSTOM_NAME, Component.literal("Памятная Звезда"));
				ItemStack box = new ItemStack(Items.SHULKER_BOX);
				box.set(DataComponents.CONTAINER, ItemContainerContents.fromItems(java.util.List.of(new ItemStack(Items.APPLE), original)));
				ChestBlockEntity chest = chest(helper);
				chest.setItem(0, box);
				int before = ManaService.centi(player);

				helper.assertTrue(Recall.press(player), "call responds from a loaded chest");
				TestUtil.assertSame(helper, original, player.getMainHandItem(), "artifact keeps all components");
				var contents = NonNullList.withSize(2, ItemStack.EMPTY);
				chest.getItem(0).get(DataComponents.CONTAINER).copyInto(contents);
				helper.assertTrue(contents.get(0).is(Items.APPLE) && contents.get(1).isEmpty(), "box stays with only its other item");
				helper.assertValueEqual(ManaService.centi(player), before - Recall.ETHER, Component.literal("one price"));
				helper.assertFalse(Recall.press(player), "repeat leaves the artifact in hand");
				helper.assertValueEqual(ManaService.centi(player), before - Recall.ETHER, Component.literal("repeat has no price"));
			} finally {
				connected.leave();
			}
		}, "lodestar");
		helper.succeed();
	}

	@GameTest
	public void legacyRecallReceiptAllowsAnotherPaidBatch(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			var connected = owner(helper);
			var player = connected.player();
			try {
				ChestBlockEntity chest = chest(helper);
				chest.setItem(0, TestUtil.master(helper, "lodestar", player.nameAndId(), 2));
				helper.assertTrue(Recall.press(player), "the first batch arrived");
				int slot = player.getInventory().getSelectedSlot();
				chest.setItem(0, player.getInventory().removeItemNoUpdate(slot));
				ManaService.fill(player);

				var regs = player.level().registryAccess();
				var output = net.minecraft.world.level.storage.TagValueOutput.createWithContext(net.minecraft.util.ProblemReporter.DISCARDING, regs);
				player.saveWithoutId(output);
				var save = output.buildResult();
				var attachments = save.getCompoundOrEmpty("fabric:attachments");
				var receipt = attachments.getCompoundOrEmpty("veldar:recall");
				helper.assertTrue(receipt.contains("transaction"), "the durable receipt was written");
				receipt.putLong("ready_at", player.level().getGameTime() + 2400);
				player.load(net.minecraft.world.level.storage.TagValueInput.create(net.minecraft.util.ProblemReporter.DISCARDING, regs, save));

				int before = ManaService.centi(player);
				helper.assertTrue(Recall.press(player), "the old receipt's future ready_at does not gate another recall");
				helper.assertTrue(chest.getItem(0).isEmpty() && player.getMainHandItem().is(VeldarItems.LODESTAR), "the original moved once");
				helper.assertValueEqual(ManaService.centi(player), before - Recall.ETHER, "the new batch pays exactly once");
			} finally {
				connected.leave();
			}
		}, "lodestar");
		helper.succeed();
	}

	@GameTest
	public void recoversWhenTheSourceSavedFirst(GameTestHelper helper) {
		recovery(helper, false);
	}

	@GameTest
	public void recoversWhenTheRecipientSavedFirst(GameTestHelper helper) {
		recovery(helper, true);
	}

	@GameTest
	public void recoveryDoesNotTouchAMovedSourceOrACompetingCopy(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			var connected = owner(helper);
			var player = connected.player();
			var server = helper.getLevel().getServer();
			try {
				ItemStack original = TestUtil.master(helper, "lodestar", player.nameAndId(), 2);
				ChestBlockEntity chest = chest(helper);
				chest.setItem(0, original);
				var move = move(helper, player, original);
				var ledger = new RecallJournal(server);
				helper.assertTrue(ledger.prepare(move), "prepare before either store changes");
				try {
					chest.setItem(0, ItemStack.EMPTY);
					chest.setItem(1, original);
					int before = ManaService.centi(player);
					Recall.recover(server, new RecallJournal(server));
					helper.assertTrue(chest.getItem(1) == original && player.getMainHandItem().isEmpty(), "changed slot leaves escrow pending");
					helper.assertValueEqual(ManaService.centi(player), before, Component.literal("no charge"));
					chest.setItem(0, original.copy());
					Recall.recover(server, new RecallJournal(server));
					helper.assertTrue(!chest.getItem(0).isEmpty() && player.getMainHandItem().isEmpty(), "two matching sources make recovery wait");
				} finally {
					ledger.complete(move);
				}
			} finally {
				connected.leave();
			}
		}, "lodestar");
		helper.succeed();
	}

	private static void recovery(GameTestHelper helper, boolean recipientFirst) {
		TestUtil.withMasters(helper, () -> {
			var connected = owner(helper);
			var player = connected.player();
			var server = helper.getLevel().getServer();
			try {
				ItemStack original = TestUtil.master(helper, "lodestar", player.nameAndId(), 2);
				original.set(DataComponents.CUSTOM_NAME, Component.literal("Записанный экземпляр"));
				ChestBlockEntity chest = chest(helper);
				chest.setItem(0, original);
				var move = move(helper, player, original);
				var ledger = new RecallJournal(server);
				helper.assertTrue(ledger.prepare(move), "prepare and flush the original");
				int before = ManaService.centi(player);
				try {
					if (recipientFirst) {
						helper.assertTrue(Recall.deliver(player, move, move.stack().copy(), move.targetSlot()), "recipient data includes the item, debit and receipt");
						server.saveEverything(true, true, true);
					} else {
						var live = RecallSource.find(helper.getLevel(), move.instance()).getFirst();
						helper.assertTrue(Recall.withdraw(player, move, live) == original, "withdrawal and witness share the saved chest chunk");
					}
					var restarted = new RecallJournal(server);
					Recall.recover(server, restarted);
					helper.assertTrue(chest.getItem(0).isEmpty(), "source consumed");
					TestUtil.assertSame(helper, original, player.getMainHandItem(), "one exact artifact reaches the destination");
					helper.assertTrue(restarted.entries().isEmpty(), "escrow released after saving both stores");
					Recall.recover(server, new RecallJournal(server));
					helper.assertValueEqual(ManaService.centi(player), before - Recall.ETHER, Component.literal("recovery debits once"));
				} finally {
					ledger.complete(move);
				}
			} finally {
				connected.leave();
			}
		}, "lodestar");
		helper.succeed();
	}

	private static RecallJournal.Move move(GameTestHelper helper, net.minecraft.server.level.ServerPlayer player, ItemStack original) {
		var data = Artifacts.data(original);
		var source = RecallSource.find(helper.getLevel(), data.instance()).getFirst();
		return new RecallJournal.Move(UUID.randomUUID(), player.getUUID(), data.master().orElseThrow(), data.instance(), source.address(),
			source.path(), player.getInventory().getSelectedSlot(), original.copy());
	}

	private static ChestBlockEntity chest(GameTestHelper helper) {
		BlockPos at = helper.absolutePos(new BlockPos(2, 2, 3));
		helper.getLevel().setBlockAndUpdate(at, Blocks.CHEST.defaultBlockState());
		return (ChestBlockEntity) helper.getLevel().getBlockEntity(at);
	}

	private static TestUtil.Connected owner(GameTestHelper helper) {
		var connection = TestUtil.connect(helper);
		var player = connection.player();
		player.setGameMode(GameType.SURVIVAL);
		player.setAttached(VeldarAttachments.MANA_GROWTH, new ManaGrowth(true, true, true, true));
		ManaService.fill(player);
		return connection;
	}
}
