package dev.veldar.recall;

import java.util.List;
import java.util.UUID;

import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.item.ItemEntity;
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

import dev.veldar.access.Reconciler;
import dev.veldar.artifact.ArtifactSchema;
import dev.veldar.artifact.Artifacts;
import dev.veldar.artifact.Grant;
import dev.veldar.artifact.Socket;
import dev.veldar.channel.PersonalAnchor;
import dev.veldar.data.ManaGrowth;
import dev.veldar.data.MasterRegistry;
import dev.veldar.item.VeldarComponents;
import dev.veldar.data.VeldarAttachments;
import dev.veldar.mana.ManaService;
import dev.veldar.test.TestUtil;

public final class RecallWitnessGameTest {
	@GameTest
	public void emptySourceWithoutAWitnessCannotMintTheEscrowCopy(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			try (Scene scene = new Scene(helper)) {
				ChestBlockEntity source = scene.chest();
				source.setItem(0, scene.original);
				RecallJournal.Move move = scene.prepare();
				try {
					ItemStack movedAway = source.removeItemNoUpdate(0);
					scene.server().saveEverything(true, true, true);
					var afterRestart = new RecallJournal(scene.server());
					var before = ManaService.centi(scene.player());
					Recall.recover(scene.server(), afterRestart);
					helper.assertTrue(movedAway == scene.original && scene.player().getMainHandItem().isEmpty(), "empty source is not proof of withdrawal");
					helper.assertValueEqual(ManaService.centi(scene.player()), before, Component.literal("no debit"));
					helper.assertTrue(afterRestart.entries().stream().anyMatch(entry -> entry.transaction().equals(move.transaction())), "unresolved escrow stays pending");
				} finally {
					scene.ledger.complete(move);
				}
			}
		}, "lodestar");
		helper.succeed();
	}

	@GameTest
	public void pendingLegacyJournalRecoversTheProjectedOriginalButRejectsChangedSockets(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			try (Scene scene = new Scene(helper)) {
				var registry = MasterRegistry.get(scene.server());
				registry.addTuning(PersonalAnchor.LODESTAR, PersonalAnchor.TUNING);
				var legacy = Artifacts.data(scene.original).withSchema(1).withSockets(List.of(Socket.crystal(TestUtil.id("amber"))));
				scene.original.set(VeldarComponents.ARTIFACT, legacy);
				var source = scene.chest();
				source.setItem(0, scene.original);
				var move = scene.prepare();
				try {
					helper.assertTrue(Artifacts.data(move.stack()).schema() == 1, "the durable journal contains schema 1");
					ItemStack live = scene.original.copy();
					Reconciler.reconcile(live, scene.player(), registry);
					var projected = Artifacts.data(live);
					helper.assertValueEqual(projected.schema(), ArtifactSchema.CURRENT, Component.literal("the live original migrated"));
					Grant allowed = Grant.of(TestUtil.player());
					registry.allow(PersonalAnchor.LODESTAR, allowed);
					live.set(VeldarComponents.ARTIFACT, projected.withSockets(List.of(Socket.EMPTY)));
					source.setItem(0, live);
					int before = ManaService.centi(scene.player());
					var reopened = new RecallJournal(scene.server());
					Recall.recover(scene.server(), reopened);
					helper.assertTrue(source.getItem(0) == live && scene.player().getMainHandItem().isEmpty(), "a socket change blocks recovery");
					helper.assertValueEqual(ManaService.centi(scene.player()), before, Component.literal("no debit for the mismatch"));

					live.set(VeldarComponents.ARTIFACT, projected);
					Recall.recover(scene.server(), reopened);
					helper.assertTrue(source.getItem(0).isEmpty(), "the original is removed");
					var latest = registry.entry(PersonalAnchor.LODESTAR);
					var current = projected.withRegistry(latest.owner(), List.of(allowed), latest.stage(), latest.revision());
					helper.assertValueEqual(Artifacts.data(scene.player().getMainHandItem()), current,
						Component.literal("legacy journal transfers the installed tuning, crystal and latest access"));
					helper.assertTrue(reopened.entries().stream().noneMatch(entry -> entry.transaction().equals(move.transaction())), "recovery committed");
				} finally {
					scene.ledger.complete(move);
				}
			}
		}, "lodestar");
		helper.succeed();
	}

	@GameTest
	public void aReceiptWithACounterfeitDestinationCannotRemoveTheOriginal(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			try (Scene scene = new Scene(helper)) {
				var source = scene.chest();
				var player = scene.player();
				source.setItem(0, scene.original);
				var move = scene.prepare();
				try {
					int before = ManaService.centi(player);
					helper.assertTrue(Recall.deliver(player, move, scene.original.copy(), move.targetSlot()), "the receipt was issued");
					ItemStack fake = new ItemStack(Items.COMPASS);
					fake.set(VeldarComponents.ARTIFACT, Artifacts.data(scene.original));
					player.getInventory().setItem(move.targetSlot(), fake);
					scene.server().saveEverything(true, true, true);
					var reopened = new RecallJournal(scene.server());
					Recall.recover(scene.server(), reopened);
					helper.assertTrue(source.getItem(0) == scene.original, "a counterfeit in the received slot cannot authorize withdrawal");
					helper.assertTrue(player.getInventory().getItem(move.targetSlot()) == fake, "recovery did not replace the counterfeit either");
					helper.assertValueEqual(ManaService.centi(player), before - Recall.ETHER, Component.literal("no repeat debit"));
					helper.assertTrue(reopened.entries().stream().anyMatch(entry -> entry.transaction().equals(move.transaction())), "receipt stays unresolved");
				} finally {
					scene.ledger.complete(move);
				}
			}
		}, "lodestar");
		helper.succeed();
	}

	@GameTest
	public void recallRejectsACounterfeitSourceAndAnExactCounterfeitJournalStack(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			try (Scene scene = new Scene(helper)) {
				var source = scene.chest();
				var player = scene.player();
				ItemStack fake = new ItemStack(Items.COMPASS);
				fake.set(VeldarComponents.ARTIFACT, Artifacts.data(scene.original));
				source.setItem(0, fake);
				int before = ManaService.centi(player);
				helper.assertFalse(Recall.press(player), "a wrong item with the original UUID is not a source");
				var move = scene.prepare();
				try {
					var counterfeit = new RecallJournal.Move(move.transaction(), move.owner(), move.master(), move.instance(),
						move.source(), move.sourcePath(), move.targetSlot(), fake.copy());
					helper.assertFalse(Recall.deliver(player, counterfeit, fake.copy(), move.targetSlot()), "an exact counterfeit match is not deliverable");
				} finally {
					scene.ledger.complete(move);
				}
				helper.assertTrue(source.getItem(0) == fake && player.getMainHandItem().isEmpty(), "no stack moved");
				helper.assertValueEqual(ManaService.centi(player), before, Component.literal("refusals cost nothing"));
			}
		}, "lodestar");
		helper.succeed();
	}

	@GameTest
	public void aDeliveredArtifactReturnedToItsOldSlotIsNeverRemoved(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			try (Scene scene = new Scene(helper)) {
				ChestBlockEntity source = scene.chest();
				source.setItem(0, scene.original);
				RecallJournal.Move move = scene.prepare();
				try {
					int before = ManaService.centi(scene.player());
					helper.assertTrue(Recall.deliver(scene.player(), move, source.removeItemNoUpdate(0), move.targetSlot()), "recipient receives the original");
					source.setItem(0, scene.player().getInventory().removeItemNoUpdate(move.targetSlot()));
					scene.server().saveEverything(true, true, true);
					var afterRestart = new RecallJournal(scene.server());
					Recall.recover(scene.server(), afterRestart);
					helper.assertTrue(source.getItem(0) == scene.original, "the only copy in its previous slot is still there");
					helper.assertValueEqual(ManaService.centi(scene.player()), before - Recall.ETHER, Component.literal("no second debit"));
					helper.assertTrue(afterRestart.entries().stream().anyMatch(entry -> entry.transaction().equals(move.transaction())), "without proof of two copies this older transaction remains unresolved");
				} finally {
					scene.ledger.complete(move);
				}
			}
		}, "lodestar");
		helper.succeed();
	}

	@GameTest
	public void groundWitnessAndRemovalShareTheEntityRegion(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			try (Scene scene = new Scene(helper)) {
				var level = helper.getLevel();
				var pos = scene.player().position().add(0.25, 0, 0.25);
				var dropped = new ItemEntity(level, pos.x, pos.y, pos.z, scene.original);
				helper.assertTrue(level.addFreshEntity(dropped), "source entity exists");
				helper.assertTrue(Recall.press(scene.player()), "the live withdrawal and marker checkpoint both complete");
				helper.assertTrue(dropped.isRemoved() && scene.player().getMainHandItem() == scene.original, "same stack moved");
				helper.assertTrue(new RecallJournal(scene.server()).entries().isEmpty(), "both stores were confirmed");
			}
		}, "lodestar");
		helper.succeed();
	}

	@GameTest
	public void withdrawalWitnessSurvivesRemovalOfAnEmptyGrave(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			try (Scene scene = new Scene(helper)) {
				var level = helper.getLevel();
				BlockPos pos = helper.absolutePos(new BlockPos(2, 2, 4));
				var contents = List.of(new PositionedItemStack(scene.original, 0, VanillaInventoryMask.INSTANCE, null));
				Grave grave = Grave.create(GraveManager.INSTANCE, scene.player(), new Location(level.dimension().identifier(), pos), 0,
					Component.empty(), false, contents, level.getGameTime());
				GraveManager.INSTANCE.add(grave);
				helper.assertTrue(grave.placeBlocks(level), "source grave placed");
				helper.assertTrue(Recall.press(scene.player()), "the grave receipt survives the record's disappearance");
				helper.assertTrue(grave.isRemoved() && scene.player().getMainHandItem() == scene.original, "same stack moved");
				helper.assertTrue(new RecallJournal(scene.server()).entries().isEmpty(), "both stores were confirmed");
			}
		}, "lodestar");
		helper.succeed();
	}

	@GameTest
	public void witnessedOnlineEnderChestUsesTheHoldersPlayerFile(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			try (Scene scene = new Scene(helper)) {
				var holder = TestUtil.connect(helper);
				try {
					holder.player().getEnderChestInventory().setItem(0, scene.original);
					helper.assertTrue(Recall.press(scene.player()), "the source player's save confirms withdrawal");
					helper.assertTrue(holder.player().getEnderChestInventory().getItem(0).isEmpty() && scene.player().getMainHandItem() == scene.original, "same stack moved");
					helper.assertTrue(new RecallJournal(scene.server()).entries().isEmpty(), "both stores were confirmed");
				} finally {
					holder.leave();
				}
			}
		}, "lodestar");
		helper.succeed();
	}

	@GameTest
	public void aRiddenChestBoatWithdrawalIsSavedWithItsPassenger(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			try (Scene scene = new Scene(helper)) {
				var level = helper.getLevel();
				var rider = TestUtil.connect(helper);
				try {
					var boat = EntityTypes.OAK_CHEST_BOAT.create(level, EntitySpawnReason.COMMAND);
					boat.setPos(rider.player().position());
					helper.assertTrue(level.addFreshEntity(boat) && rider.player().startRiding(boat, true, false), "player riding chest boat");
					boat.setItem(0, scene.original);
					helper.assertTrue(Recall.press(scene.player()), "the vehicle and its witness were confirmed in the rider's player file");
					helper.assertTrue(boat.getItem(0).isEmpty() && scene.player().getMainHandItem() == scene.original, "same stack moved");
					helper.assertTrue(new RecallJournal(scene.server()).entries().isEmpty(), "both stores were confirmed");
					rider.player().stopRiding();
					boat.discard();
				} finally {
					rider.leave();
				}
			}
		}, "lodestar");
		helper.succeed();
	}

	private static final class Scene implements AutoCloseable {
		final GameTestHelper helper;
		final TestUtil.Connected connection;
		final ItemStack original;
		final RecallJournal ledger;

		Scene(GameTestHelper helper) {
			this.helper = helper;
			connection = TestUtil.connect(helper);
			player().setGameMode(GameType.SURVIVAL);
			player().setAttached(VeldarAttachments.MANA_GROWTH, new ManaGrowth(true, true, true, true));
			ManaService.fill(player());
			original = TestUtil.master(helper, "lodestar", player().nameAndId(), 2);
			ledger = new RecallJournal(server());
		}

		ServerPlayer player() {
			return connection.player();
		}

		net.minecraft.server.MinecraftServer server() {
			return helper.getLevel().getServer();
		}

		ChestBlockEntity chest() {
			BlockPos pos = helper.absolutePos(new BlockPos(2, 2, 3));
			helper.getLevel().setBlockAndUpdate(pos, Blocks.CHEST.defaultBlockState());
			return (ChestBlockEntity) helper.getLevel().getBlockEntity(pos);
		}

		RecallJournal.Move prepare() {
			var data = Artifacts.data(original);
			var live = RecallSource.find(helper.getLevel(), data.instance()).getFirst();
			var move = new RecallJournal.Move(UUID.randomUUID(), player().getUUID(), data.master().orElseThrow(), data.instance(),
				live.address(), live.path(), player().getInventory().getSelectedSlot(), original.copy());
			helper.assertTrue(ledger.prepare(move), "escrow prepared");
			return move;
		}

		@Override
		public void close() {
			connection.leave();
		}
	}
}
