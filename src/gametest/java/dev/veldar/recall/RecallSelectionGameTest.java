package dev.veldar.recall;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.ChestBlockEntity;

import net.fabricmc.fabric.api.gametest.v1.GameTest;

import dev.veldar.artifact.Artifacts;
import dev.veldar.data.ManaGrowth;
import dev.veldar.data.VeldarAttachments;
import dev.veldar.mana.ManaService;
import dev.veldar.master.MasterService;
import dev.veldar.net.RecallMenuViewPayload;
import dev.veldar.test.ManaTestUtil;
import dev.veldar.test.TestUtil;

public final class RecallSelectionGameTest {
	@GameTest
	public void recallUsesTheSavedExactIssuanceAndRejectsAnOldOwnersMenu(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			var connection = TestUtil.connect(helper);
			var recipient = TestUtil.connect(helper);
			var level = helper.getLevel();
			var registry = TestUtil.registry(helper);
			var def = TestUtil.def("earth_rumble");
			ItemStack first = TestUtil.master(helper, def.path(), connection.player().nameAndId(), 2);
			var extra = MasterService.issueAdditional(level.getServer(), def, connection.player().nameAndId(), 2);
			var firstKey = new RecallSelection.Key(def.id(), Artifacts.data(first).instance());
			var secondKey = new RecallSelection.Key(def.id(), extra.entry().instance());
			try {
				BlockPos pos = helper.absolutePos(new BlockPos(2, 2, 3));
				level.setBlockAndUpdate(pos, Blocks.CHEST.defaultBlockState());
				var chest = (ChestBlockEntity) level.getBlockEntity(pos);
				first.set(DataComponents.CUSTOM_NAME, Component.literal("Same name"));
				extra.stack().set(DataComponents.CUSTOM_NAME, Component.literal("Same name"));
				chest.setItem(0, first);
				chest.setItem(1, extra.stack());
				var owner = connection.player();
				var rows = RecallSelection.view(owner, UUID.randomUUID(), 0).entries();
				helper.assertValueEqual(rows.stream().map(RecallMenuViewPayload.Entry::key).toList(), List.of(firstKey, secondKey),
					"same artifact kind, two exact keys");
				helper.assertTrue(rows.stream().allMatch(row -> row.name().equals(Optional.of("Same name"))), "same visible name");
				helper.assertTrue(rows.getFirst().primary() && !rows.getLast().primary(), "old players receive a deterministic primary");
				helper.assertTrue(RecallSelection.assign(owner, secondKey), "assign the second exact issuance");
				helper.assertTrue(RecallSelection.rename(owner, secondKey, "Second seal"), "rename the second exact issuance");
				helper.assertValueEqual(RecallSelection.view(owner, UUID.randomUUID(), 0).entries().getLast().name(), Optional.of("Second seal"),
					"server name overrides the legacy name");
				connection = ManaTestUtil.relog(helper, connection);
				owner = connection.player();
				helper.assertValueEqual(owner.getAttached(RecallSelection.PRIMARY), secondKey, "selection persists in player data");
				owner.setGameMode(GameType.SURVIVAL);
				owner.setAttached(VeldarAttachments.MANA_GROWTH, new ManaGrowth(true, true, true, true));
				ManaService.fill(owner);
				Recall.handlePress(owner);
				helper.assertTrue(owner.getMainHandItem() == extra.stack() && chest.getItem(1).isEmpty() && chest.getItem(0) == first,
					"V moves exactly the assigned original");
				helper.assertTrue(MasterService.transfer(owner, recipient.player()) == MasterService.TransferResult.TRANSFERRED,
					"assigned item can be transferred normally after Recall completes");
				helper.assertFalse(Recall.pressExact(owner, secondKey), "a stale menu cannot withdraw the transferred item");
				helper.assertFalse(RecallSelection.assign(owner, secondKey), "a stale menu cannot assign the transferred item");
				helper.assertFalse(RecallSelection.rename(owner, secondKey, "stale"), "a stale menu cannot rename the transferred item");
				helper.assertValueEqual(RecallSelection.candidates(owner), List.of(firstKey), "transfer removes the row from the old owner's menu");
				var received = RecallSelection.view(recipient.player(), UUID.randomUUID(), 0).entries().getFirst();
				helper.assertValueEqual(received.key(), secondKey, "recipient gets the same instance key");
				helper.assertValueEqual(received.name(), Optional.of("Second seal"), "recipient gets the exact instance name");
				helper.assertTrue(recipient.player().getMainHandItem() == extra.stack(), "one original remains with the new owner");
			} finally {
				registry.discardAdditional(def.id(), secondKey.instance());
				connection.leave();
				recipient.leave();
			}
		}, "earth_rumble");
		helper.succeed();
	}
	@GameTest
	public void confirmedLossClearsOnlyItsEscrowAndOmitsTheInstance(GameTestHelper helper) {
		var connection = TestUtil.connect(helper);
		var owner = connection.player();
		var server = helper.getLevel().getServer();
		var registry = TestUtil.registry(helper);
		var def = TestUtil.def("earth_rumble");
		var issued = MasterService.issueAdditional(server, def, owner.nameAndId(), 2);
		var key = new RecallSelection.Key(def.id(), issued.entry().instance());
		var ledger = Recall.journal();
		RecallJournal.Move move = null;
		try {
			helper.assertTrue(RecallSelection.assign(owner, key), "the owner originally assigned the item");
			int slot = owner.getInventory().getSelectedSlot();
			owner.getInventory().setItem(slot, issued.stack());
			var source = RecallSource.find(owner.level(), key.instance()).getFirst();
			move = new RecallJournal.Move(UUID.randomUUID(), owner.getUUID(), key.master(), key.instance(),
				source.address(), source.path(), slot, issued.stack().copy());
			helper.assertTrue(ledger.prepare(move), "recovery data exists before the loss is recorded");
			var unrelated = new ItemStack(Items.STICK);
			owner.getInventory().setItem(slot, unrelated);
			helper.assertTrue(registry.markLost(key.master(), key.instance()), "confirmed destruction marks the exact issuance lost");
			helper.assertFalse(RecallSource.isOriginal(move.stack(), key.master(), key.instance(), registry),
				"an escrow snapshot is no longer an original");
			helper.assertTrue(RecallSelection.view(owner, UUID.randomUUID(), 0).entries().isEmpty(),
				"a destroyed item disappears even while it remains assigned");
			helper.assertFalse(Recall.pressExact(owner, key), "a stale menu cannot return a destroyed item");
			Recall.recover(server, ledger);
			helper.assertFalse(Recall.pending(key.master(), key.instance()), "confirmed loss releases the stale escrow");
			helper.assertTrue(owner.getInventory().getItem(slot) == unrelated, "recovery leaves the unrelated item in the old slot");
		} finally {
			if (move != null && Recall.pending(key.master(), key.instance())) ledger.complete(move);
			registry.discardAdditional(key.master(), key.instance());
			connection.leave();
		}
		helper.succeed();
	}

}
