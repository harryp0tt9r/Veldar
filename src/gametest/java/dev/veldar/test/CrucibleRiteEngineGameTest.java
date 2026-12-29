package dev.veldar.test;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.players.NameAndId;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import net.fabricmc.fabric.api.entity.FakePlayer;
import net.fabricmc.fabric.api.entity.event.v1.ServerPlayerEvents;
import net.fabricmc.fabric.api.gametest.v1.GameTest;

import dev.veldar.accessory.Accessories;
import dev.veldar.accessory.AccessorySlots;
import dev.veldar.artifact.Artifacts;
import dev.veldar.artifact.OpalData;
import dev.veldar.crucible.CrucibleBlockEntity;
import dev.veldar.crucible.CrucibleItemPose;
import dev.veldar.crucible.CrucibleLayout;
import dev.veldar.crucible.CrucibleLighting;
import dev.veldar.crucible.PedestalBlockEntity;
import dev.veldar.crystal.CrystalKind;
import dev.veldar.data.ManaGrowth;
import dev.veldar.data.MasterEntry;
import dev.veldar.data.VeldarAttachments;
import dev.veldar.item.VeldarBlocks;
import dev.veldar.item.VeldarComponents;
import dev.veldar.item.VeldarItems;
import dev.veldar.izbornik.BookMenu;
import dev.veldar.izbornik.Izbornik;
import dev.veldar.izbornik.Journal;
import dev.veldar.izbornik.Knowledge;
import dev.veldar.izbornik.ResearchTableBlock;
import dev.veldar.izbornik.ResearchTableMenu;
import dev.veldar.mana.ManaRules;
import dev.veldar.mana.ManaService;
import dev.veldar.mana.reserve.CampId;
import dev.veldar.mana.reserve.ReserveCredit;
import dev.veldar.mana.reserve.ReserveSources;
import dev.veldar.rite.crucible.CrucibleRiteCatalog;
import dev.veldar.rite.crucible.CrucibleRiteReserve;
import dev.veldar.rite.crucible.CrucibleRiteRules;
import dev.veldar.rite.crucible.CrucibleRiteService;
import dev.veldar.sensitive.RitualRisen;
import dev.veldar.sensitive.SensitiveKind;
import dev.veldar.sensitive.SensitiveMob;
import dev.veldar.upgrade.UpgradeStep;
import dev.veldar.upgrade.UpgradeTable;
import dev.veldar.upgrade.Upgrades;

public final class CrucibleRiteEngineGameTest {
	private static final BlockPos CENTRE = new BlockPos(5, 1, 5);
	private static final List<String> MASTERS = List.of("iron_heart", "night_hag", "storm_petrel", "starfall", "dry_wind",
		"snake_tongue", "great_serpent", "windfall", "earth_rumble", "lodestar");

	@GameTest
	public void survivalResearchAndTwoSensitiveVictoriesSupplyStageTwo(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			var connection = TestUtil.connect(helper);
			var owner = connection.player();
			owner.setGameMode(GameType.SURVIVAL);
			try {
				var book = new ItemStack(Izbornik.BOOK);
				var desk = new BlockPos(2, 1, 2);
				// Fixture supplies the crafted book, desk, and first research sample.
				helper.setBlock(desk, ResearchTableBlock.state(Direction.NORTH, ResearchTableBlock.Part.LEFT));
				helper.setBlock(desk.east(), ResearchTableBlock.state(Direction.NORTH, ResearchTableBlock.Part.RIGHT));
				var level = helper.getLevel();
				var deskPos = helper.absolutePos(desk);
				owner.openMenu(level.getBlockState(deskPos).getMenuProvider(level, deskPos)).orElseThrow();
				var research = (ResearchTableMenu) owner.containerMenu;
				research.getSlot(0).set(book);
				research.getSlot(ResearchTableMenu.FIRST_SAMPLE).set(new ItemStack(CrystalKind.ROCK_CRYSTAL.shard()));
				helper.assertTrue(research.clickMenuButton(owner, ResearchTableMenu.STUDY_BUTTON), "survival research commits");
				helper.assertValueEqual(Knowledge.samples(owner), Knowledge.CRYSTAL, "research is recorded");
				var studiedBook = research.getSlot(0).remove(1);
				owner.closeContainer();
				Vec3 combat = helper.absoluteVec(new Vec3(3.5, 1, 4.5));
				owner.snapTo(combat.x, combat.y, combat.z);
				owner.setItemInHand(InteractionHand.MAIN_HAND, studiedBook);
				studiedBook.use(level, owner, InteractionHand.MAIN_HAND);
				var journal = (BookMenu) owner.containerMenu;
				helper.assertFalse(journal.sensitive(), "field observation starts locked");
				helper.assertValueEqual(owner.getInventory().countItem(VeldarItems.RISEN_ASH), 0, "no ash issued by fixture");
				var spawn = helper.absoluteVec(new Vec3(4.5, 1, 4.5));
				for (int victory = 1; victory <= 2; victory++) {
					// The fixture stages mobs and a lethal player-credited blow. Loot uses the live death path.
					var mob = SensitiveKind.FACELESS.type().create(level, EntitySpawnReason.NATURAL);
					mob.setNoAi(true);
					mob.setPos(spawn);
					level.addFreshEntity(mob);
					try {
						mob.tickCount = 10;
						mob.tick();
						journal.broadcastChanges();
						helper.assertTrue(journal.sensitive(), "real encounter opens the field observation");
						helper.assertTrue(journal.clickMenuButton(owner, Journal.ENCOUNTER), "field observation is bookmarkable");
						helper.assertTrue(mob.hurtServer(level, level.damageSources().playerAttack(owner), 500)
							&& !mob.isAlive(), "player defeats the Sensitive mob");
						for (ItemEntity drop : level.getEntitiesOfClass(ItemEntity.class, new AABB(mob.blockPosition()).inflate(1))) {
							drop.setNoPickUpDelay();
							drop.playerTouch(owner);
						}
						helper.assertValueEqual(owner.getInventory().countItem(VeldarItems.RISEN_ASH), victory,
							"each victory is the sole source of one ash");
					} finally {
						mob.discard();
					}
				}
				owner.closeContainer();
				ItemStack earned = ItemStack.EMPTY;
				for (int slot = 0; slot < owner.getInventory().getContainerSize(); slot++) {
					if (owner.getInventory().getItem(slot).is(VeldarItems.RISEN_ASH)) {
						earned = owner.getInventory().removeItem(slot, 2);
						break;
					}
				}
				helper.assertValueEqual(earned.getCount(), 2, "the two looted ash form the ritual offering");
				// The fixture supplies the genuine first-stage item, ritual progress, armor and non-ash costs.
				try (Scene scene = new Scene(helper, "iron_heart", 30, 2, owner, null)) {
					scene.useShippedRite(earned);
					helper.assertValueEqual(scene.pedestals.stream().filter(at -> at.getItem().is(VeldarItems.RISEN_ASH)).count(), 2L, "two separate pedestals hold the looted ash");
					var instance = scene.entry().instance();
					owner.setAttached(VeldarAttachments.MANA_GROWTH, new ManaGrowth(true, false, false, false));
					owner.setItemSlot(EquipmentSlot.HEAD, new ItemStack(VeldarItems.VELADIUM_HELMET));
					owner.setItemSlot(EquipmentSlot.CHEST, new ItemStack(VeldarItems.VELADIUM_CHESTPLATE));
					owner.setItemSlot(EquipmentSlot.LEGS, new ItemStack(VeldarItems.VELADIUM_LEGGINGS));
					owner.setItemSlot(EquipmentSlot.FEET, new ItemStack(VeldarItems.VELADIUM_BOOTS));
					helper.assertValueEqual(ManaRules.reserve(owner), 30, "Awakening and four worn pieces open II with zero camps");
					ManaService.set(owner, 1200);
					scene.startAndComplete();
					helper.assertTrue(scene.pedestals.stream().noneMatch(at -> at.getItem().is(VeldarItems.RISEN_ASH)), "the rite consumes both looted ash");
					helper.assertValueEqual(scene.entry().stage(), 2, "the same player attains stage II");
					helper.assertValueEqual(scene.entry().instance(), instance, "promotion preserves the genuine instance");
					helper.assertValueEqual(ManaService.centi(owner), 0, "the solo rite spends exactly 12 Ether");
					helper.assertValueEqual(ManaRules.reserve(owner), 38, "stage II awards eight while the master is on the Crucible");
					var growth = VeldarAttachments.growth(owner);
					var camps = Scene.reserve30Growth().camps();
					for (int count = 0; count <= 2; count++) {
						owner.setAttached(VeldarAttachments.MANA_GROWTH,
							new ManaGrowth(true, true, true, false, camps.subList(0, count), true, growth.credits()));
						helper.assertValueEqual(ManaRules.reserve(owner), 55 + 3 * count, "reserve with four Veladium pieces and " + count + " camps");
					}
					owner.setItemSlot(EquipmentSlot.CHEST, ItemStack.EMPTY);
					helper.assertValueEqual(ManaRules.reserve(owner), 58, "a second camp is insufficient without the fourth worn piece");
				}
			} finally {
				connection.leave();
			}
		}, "iron_heart");
		helper.succeed();
	}

	@GameTest
	public void aFolderVictorySuppliesTheTearForSoloAndPairedAscension(GameTestHelper helper) {
		var master = TestUtil.id("dry_wind");
		var level = helper.getLevel();
		var server = level.getServer();
		var registry = TestUtil.registry(helper);
		for (boolean paired : new boolean[]{false, true}) {
			TestUtil.withMasters(helper, () -> {
				try (Scene scene = new Scene(helper, "dry_wind", 30, 2)) {
					scene.useShippedRite();
					ServerPlayer owner = scene.owner;
					ServerPlayer ally = paired ? scene.addHelpers(1).get(1) : owner;
					ally.setGameMode(GameType.SURVIVAL);
					var ownInstance = scene.entry().instance();
					var second = dev.veldar.master.MasterService.issueAdditional(server, TestUtil.def("dry_wind"), owner.nameAndId(), 1);
					var secondInstance = second.entry().instance();
					var opal = new dev.veldar.artifact.OpalData(Optional.of(TestUtil.id("sword")), List.of(), 37,
						Optional.of(Component.literal("Family Opal")));
					helper.assertTrue(registry.changeOpal(master, scene.entry(), Optional.of(opal)), "fixture installs a named Opal");
					try {
						int firstShare = paired ? 600 : 1200;
						ManaService.set(owner, firstShare);
						if (paired) ManaService.set(ally, firstShare);
						helper.assertTrue(CrucibleTestUtil.click(helper, owner, CENTRE).consumesAction(), "start stage II through the centre block");
						scene.tick(160);
						helper.assertValueEqual(Artifacts.data(scene.crucible.getItem()).stage(), 2, "the centre item immediately shows II");
						helper.assertValueEqual(ManaService.centi(owner), 0, "stage II exact owner share");
						if (paired) helper.assertValueEqual(ManaService.centi(ally), 0, "stage II exact helper share");
						var reserve = VeldarAttachments.growth(owner);
						helper.assertTrue(reserve.credits().contains(new ReserveCredit(CrucibleRiteReserve.STAGE_2.id(), ownInstance)),
							"stage II reserve credit belongs to the centre instance");

						// Stage the encounter and a lethal hit. The ordinary death table and inventory pickup supply the Tear.
						helper.assertValueEqual(owner.getInventory().countItem(VeldarItems.TEAR), 0, "no Tear has been supplied");
						var folder = SensitiveKind.FOLDER.type().create(level, EntitySpawnReason.NATURAL);
						folder.setNoAi(true);
						folder.setPos(owner.position().add(0.75, 0, 0));
						level.addFreshEntity(folder);
						ItemStack tear;
						try {
							helper.assertTrue(folder.hurtServer(level, level.damageSources().playerAttack(ally), 500)
								&& !folder.isAlive(), "the survival player defeats the existing Folder before III");
							var drops = level.getEntitiesOfClass(ItemEntity.class, new AABB(folder.blockPosition()).inflate(2),
								drop -> drop.getItem().is(VeldarItems.TEAR));
							helper.assertValueEqual(drops.size(), 1, "one shared Tear drops from the encounter");
							var drop = drops.getFirst();
							helper.assertValueEqual(drop.getItem().getCount(), 1, "the Tear stack has count one");
							drop.setNoPickUpDelay();
							drop.playerTouch(owner);
							helper.assertValueEqual(owner.getInventory().countItem(VeldarItems.TEAR), 1, "the owner picks up the dropped Tear");
							int slot = owner.getInventory().findSlotMatchingItem(VeldarItems.TEAR.getDefaultInstance());
							tear = owner.getInventory().removeItem(slot, 1);
						} finally {
							folder.discard();
							level.getEntitiesOfClass(ItemEntity.class, new AABB(folder.blockPosition()).inflate(2)).forEach(ItemEntity::discard);
						}

						scene.useShippedRite(dev.veldar.ritual.Rituals.stage3(master).orElseThrow(), tear);
						owner.setItemSlot(EquipmentSlot.HEAD, new ItemStack(VeldarItems.VELADIUM_HELMET));
						owner.setItemSlot(EquipmentSlot.CHEST, new ItemStack(VeldarItems.VELADIUM_CHESTPLATE));
						owner.setItemSlot(EquipmentSlot.LEGS, new ItemStack(VeldarItems.VELADIUM_LEGGINGS));
						owner.setItemSlot(EquipmentSlot.FEET, new ItemStack(VeldarItems.VELADIUM_BOOTS));
						owner.setAttached(VeldarAttachments.MANA_GROWTH, new ManaGrowth(true, true, true, false,
							reserve.camps().subList(0, 2), true, reserve.credits()));
						helper.assertValueEqual(ManaRules.reserve(owner), 61, "the genuine first ascension contributes to III eligibility");
						int secondShare = paired ? 1500 : 3000;
						ManaService.set(owner, secondShare);
						if (paired) ManaService.set(ally, secondShare);
						var memory = CrucibleTestUtil.pedestal(helper, CENTRE.south(3));
						helper.assertTrue(ItemStack.matches(memory.getItem(), VeldarItems.TEAR.getDefaultInstance()), "the looted Tear is the Memory offering");
						helper.assertTrue(CrucibleTestUtil.click(helper, owner, CENTRE).consumesAction(), "start stage III with the looted Tear");
						scene.tick(160);
						helper.assertTrue(memory.getItem().isEmpty(), "stage III consumes the only Tear");
						helper.assertValueEqual(Artifacts.data(scene.crucible.getItem()).stage(), 3, "the centre item immediately shows III");
						helper.assertValueEqual(scene.entry().instance(), ownInstance, "both rises use one item instance");
						helper.assertValueEqual(registry.entry(master, secondInstance), second.entry(), "the other instance is untouched");
						helper.assertValueEqual(scene.crucible.getItem().get(dev.veldar.item.VeldarComponents.OPAL), opal,
							"both rises preserve the installed named Opal and its charge");
						helper.assertValueEqual(ManaService.centi(owner), 0, "stage III exact owner share");
						if (paired) helper.assertValueEqual(ManaService.centi(ally), 0, "stage III exact helper share");
						helper.assertValueEqual(ManaRules.reserve(owner), 73, "stage III adds the previous twelve reserve");
					} finally {
						registry.discardAdditional(master, secondInstance);
					}
				}
			}, "dry_wind");
		}
		helper.succeed();
	}

	@GameTest
	public void allTenSoloStageTwoSmokeAndExactStacks(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			for (String master : MASTERS) {
				try (Scene scene = new Scene(helper, master, 30, 2)) {
					scene.useShippedRite();
					List<ItemStack> stock = scene.crucible.getStock(scene.owner.getUUID());
					int revision = scene.entry().revision();
					helper.assertValueEqual(scene.pedestals.stream().filter(at -> at.getItem().is(VeldarItems.RISEN_ASH)).count(),
						2L, master + " Memory occupies two pedestals");
					scene.setSidePedestals(false);
					helper.assertFalse(CrucibleTestUtil.click(helper, scene.owner, CENTRE).consumesAction(), master + " refuses the small layout");
					scene.setSidePedestals(true);
					scene.startAndComplete();
					helper.assertValueEqual(scene.entry().stage(), 2, Component.literal(master + " stage"));
					helper.assertValueEqual(scene.entry().peak(), 2, Component.literal(master + " peak"));
					helper.assertValueEqual(scene.entry().revision(), revision + 1, Component.literal(master + " one revision"));
					helper.assertValueEqual(dev.veldar.mana.ManaRules.reserve(scene.owner), 38, Component.literal(master + " +8 reserve"));
					helper.assertValueEqual(ManaService.centi(scene.owner), 1800, Component.literal(master + " exact price and empty depth"));
					scene.assertStock(stock);
					var receipt = new dev.veldar.mana.reserve.ReserveCredit(TestUtil.id("crucible_stage_2"), scene.entry().instance());
					helper.assertTrue(dev.veldar.data.VeldarAttachments.growth(scene.owner).credits().contains(receipt),
						master + " persistent genuine-instance receipt");
					for (PedestalBlockEntity pedestal : scene.pedestals) {
						helper.assertTrue(pedestal.getItem().isEmpty() && pedestal.getItemForRender().isEmpty(),
							master + " each required offering is consumed once");
					}
					helper.assertValueEqual(Artifacts.notches(scene.crucible.getItem()).entries().stream()
						.filter(notch -> notch.kind().equals("learned_hand")).count(), 1L, Component.literal("one pinned notch"));
				}
			}
		}, MASTERS.toArray(String[]::new));
		helper.succeed();
	}

	@GameTest
	public void largePromotionRequiresAllTwelveBlocksAndClaimsEmptyPedestals(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			try (Scene scene = new Scene(helper, "iron_heart", 30, 2)) {
				scene.useShippedRite();
				BlockPos side = CENTRE.offset(CrucibleLayout.LARGE.pedestals().getLast());
				helper.setBlock(side, Blocks.AIR);
				helper.assertFalse(CrucibleRiteService.start(scene.owner, scene.crucible), "an absent empty pedestal blocks ascent");
				helper.setBlock(side, VeldarBlocks.PEDESTAL);
				var empty = CrucibleTestUtil.pedestal(helper, side);
				helper.assertTrue(empty.placeItem(new ItemStack(Items.DIAMOND)), "place an unrelated extra");
				helper.assertFalse(CrucibleRiteService.start(scene.owner, scene.crucible), "the offering set rejects a surplus item");
				helper.assertTrue(empty.takeItem().is(Items.DIAMOND), "the rejected extra is intact");
				helper.assertTrue(CrucibleRiteService.start(scene.owner, scene.crucible), "the full layout with empty positions starts");
				helper.assertValueEqual(scene.state().claims().size(), 13, "the centre and all twelve pedestals are claimed");
				helper.assertTrue(CrucibleRiteService.isClaimed(empty), "the unused slot is claimed");
				helper.assertFalse(empty.placeItem(new ItemStack(Items.DIAMOND)), "cannot add an extra during the rite");
				helper.assertTrue(empty.getSmallAnimation() == null, "the empty pedestal receives no offering effects");
				helper.setBlock(side, Blocks.AIR);
				helper.assertTrue(scene.inactive(), "removing an empty pedestal aborts the rite");
				helper.assertValueEqual(ManaService.centi(scene.owner), 3000, "altering the structure charges no Ether");
				helper.assertValueEqual(scene.entry().stage(), 1, "altering the structure cannot promote");
			}
		}, "iron_heart");
		helper.succeed();
	}

	@GameTest
	public void promotionRejectsTheRightItemsCombinedInALegacyStack(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			try (Scene scene = new Scene(helper, "iron_heart", 30, 2)) {
				scene.useShippedRite();
				var ash = scene.pedestals.stream().filter(at -> at.getItem().is(VeldarItems.RISEN_ASH)).toList();
				helper.assertValueEqual(ash.size(), 2, "two distinct places hold the same kind of offering");
				ItemStack combined = ash.getFirst().takeItem();
				combined.grow(ash.getLast().takeItem().getCount());
				CrucibleTestUtil.loadLegacyStack(ash.getFirst(), TestUtil.regs(helper), combined);
				var stock = scene.crucible.getStock(scene.owner.getUUID());
				helper.assertFalse(CrucibleRiteService.start(scene.owner, scene.crucible), "an exact total combined on one pedestal fails");
				helper.assertTrue(ItemStack.matches(ash.getFirst().getItem(), combined), "failed start preserves the legacy stack");
				scene.assertStock(stock);
				helper.assertValueEqual(ManaService.centi(scene.owner), 3000, "failed start leaves Ether untouched");
				BlockPos first = CENTRE.south(3);
				BlockPos last = CENTRE.offset(CrucibleLayout.LARGE.pedestals().get(6));
				helper.assertTrue(CrucibleTestUtil.click(helper, scene.owner, first).consumesAction(), "take the combined stack");
				helper.assertTrue(ItemStack.matches(scene.owner.getMainHandItem(), combined), "retrieval preserves both ash");
				helper.assertTrue(CrucibleTestUtil.click(helper, scene.owner, first).consumesAction(), "place the first ash");
				helper.assertTrue(CrucibleTestUtil.click(helper, scene.owner, last).consumesAction(), "place the second ash separately");
				scene.startAndComplete();
				scene.assertStock(stock);
			}
		}, "iron_heart");
		helper.succeed();
	}

	@GameTest
	public void largePromotionIsUnorderedAndStabilizersScaleDuration(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			for (int count = 0; count <= 4; count++) {
				try (Scene scene = new Scene(helper, "great_serpent", 30, 2)) {
					scene.useShippedRite();
					scene.setStabilizers(count);
					var gifts = scene.pedestals.stream().map(PedestalBlockEntity::takeItem).toList();
					var offsets = CrucibleLayout.LARGE.pedestals();
					int[] positions = {0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10};
					helper.assertValueEqual(gifts.size(), positions.length, "Great Serpent offers eleven individual items");
					for (int i = 0; i < positions.length; i++) {
						var at = CrucibleTestUtil.pedestal(helper, CENTRE.offset(offsets.get(positions[i])));
						helper.assertTrue(at.placeItem(gifts.get((count + i) % gifts.size())), "place an offering on an arbitrary pedestal");
					}
					helper.assertTrue(CrucibleRiteService.start(scene.owner, scene.crucible), "arbitrary order starts with " + count + " stabilizers");
					var animation = scene.crucible.getSmallAnimation();
					int duration = animation.duration();
					helper.assertValueEqual(animation.stability(), 54 + count * 10, "five physical pairs plus the corners");
					helper.assertValueEqual(duration, 320 - count * 40, "the corners scale the duration separately from the offering set");
					helper.assertValueEqual(animation.offerings().size(), gifts.size(), "only the occupied positions animate");
					helper.assertTrue(animation.promotion(), "the synchronized animation uses the promotion schedule");
					var level = helper.getLevel();
					BlockPos first = animation.offerings().getFirst();
					BlockPos last = animation.offerings().getLast();
					int firstBoundary = (int) Math.ceil(duration * dev.veldar.crucible.SmallCrucibleAnimation.promotionOfferingBoundary(1, gifts.size()));
					scene.tick(firstBoundary - 1);
					helper.assertValueEqual(scene.state().phase(), "PULL_GIFT", "the first offering is still being pulled");
					helper.assertTrue(CrucibleLighting.isLit(level.getBlockState(first)), "first offering lights until its phase ends");
					scene.tick(1);
					helper.assertValueEqual(scene.state().phase(), "PULL_ALLOY", "the next offering starts at the boundary");
					helper.assertFalse(CrucibleLighting.isLit(level.getBlockState(first)), "first light goes out at the boundary");
					scene.tick(duration / 2 - firstBoundary - 1);
					helper.assertValueEqual(scene.state().phase(), "PULL_HAND", "the last pull lasts until the midpoint");
					helper.assertTrue(CrucibleLighting.isLit(level.getBlockState(last)), "the last offering is still lit");
					double justBefore = animation.effectsProgress((double) (duration / 2 - 1) / duration);
					helper.assertTrue(CrucibleItemPose.offeringTime(justBefore, gifts.size() - 1, gifts.size()) < 1,
						"the rendered last pull has not ended early");
					scene.tick(1);
					helper.assertValueEqual(scene.state().phase(), "ETHER", "Ether starts at the midpoint");
					helper.assertFalse(CrucibleLighting.isLit(level.getBlockState(last)), "all lights are out before the Ether phase");
					helper.assertValueEqual(CrucibleItemPose.offeringTime(animation.effectsProgress(.5), gifts.size() - 1, gifts.size()),
						1.0, "the client finishes the final offering at the same midpoint");
					helper.assertTrue(CrucibleRiteService.shiftCancel(scene.owner, scene.crucible), "shift use is handled at the midpoint");
					helper.assertFalse(scene.inactive(), "free cancellation closes exactly when the Ether phase starts");
					scene.tick(duration / 4);
					helper.assertValueEqual(scene.state().phase(), "RISE", "rise follows the Ether phase");
					scene.tick(duration / 4 - 1);
					helper.assertValueEqual(scene.entry().stage(), 1, "no early promotion");
					scene.tick(1);
					helper.assertTrue(scene.inactive() && scene.crucible.getSmallAnimation() == null, "finish clears the rite and projection");
					helper.assertValueEqual(scene.entry().stage(), 2, "promoted at the scaled duration");
					for (int i : positions) {
						var at = CrucibleTestUtil.pedestal(helper, CENTRE.offset(offsets.get(i)));
						helper.assertTrue(at.getItem().isEmpty(), "debit follows each matched item");
					}
				}
			}
		}, "great_serpent");
		helper.succeed();
	}

	@GameTest
	public void rotatedThirdStageSelectorKeepsItsPositionAfterTheMemory(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			try (Scene scene = new Scene(helper, "windfall", 61, 1)) {
				var master = TestUtil.id("windfall");
				TestUtil.registry(helper).setStage(master, 3);
				var addition = dev.veldar.rite.crucible.ThirdStageAdditions.recipes(master).getFirst();
				scene.useLegacyTuningPedestals();
				List<ItemStack> offerings = List.of(
					new ItemStack(CrystalKind.AMBER.shard(), 6),
					new ItemStack(VeldarItems.VELADIUM_INGOT, 3),
					new ItemStack(VeldarItems.SENSITIVE_THREAD, 5),
					new ItemStack(addition.selector().shard(), 2));
				for (int i = 0; i < offerings.size(); i++) {
					CrucibleTestUtil.loadLegacyStack(scene.pedestals.get((i + 2) % 4), TestUtil.regs(helper), offerings.get(i));
				}
				ManaService.set(scene.owner, 3000);
				scene.clickTuning();
				helper.assertFalse(scene.inactive(), "rotated selector starts the addition");
				scene.tick(CrucibleRiteService.DURATION_TICKS);
				helper.assertTrue(scene.entry().tuning().contains(addition.tuning()), "correct addition installed");
				for (var pedestal : scene.pedestals) helper.assertValueEqual(pedestal.getItem().getCount(), 1, "each rotated role pays its exact cost");
			}
		}, "windfall");
		helper.succeed();
	}

	@GameTest
	public void memoryRejectsOldFleshAndAshShortfall(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			try (Scene scene = new Scene(helper, "earth_rumble", 30, 2)) {
				scene.useShippedRite();
				var stock = scene.crucible.getStock(scene.owner.getUUID());
				PedestalBlockEntity memory = CrucibleTestUtil.pedestal(helper, CENTRE.south(3));
				for (ItemStack offering : List.of(new ItemStack(Items.ROTTEN_FLESH), ItemStack.EMPTY)) {
					memory.takeItem();
					if (!offering.isEmpty()) helper.assertTrue(memory.placeItem(offering.copy()), "Memory pedestal receives the wrong offer");
					helper.assertFalse(CrucibleRiteService.start(scene.owner, scene.crucible), "ritual rejects incorrectly supplied Memory");
					helper.assertTrue(ItemStack.matches(memory.getItem(), offering), "Memory stack is untouched on rejection");
					helper.assertTrue(scene.inactive(), "no rite starts");
					helper.assertValueEqual(scene.entry().stage(), 1, "stage is unchanged");
					helper.assertValueEqual(ManaService.centi(scene.owner), 3000, "Ether is unchanged");
					scene.assertStock(stock);
				}
			}
		}, "earth_rumble");
		helper.succeed();
	}

	@GameTest
	public void shippedDuplicateReserveReceiptFailsBeforeMutation(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			try (Scene scene = new Scene(helper, "dry_wind", 30, 2)) {
				scene.useShippedRite();
				var growth = dev.veldar.data.VeldarAttachments.growth(scene.owner);
				scene.owner.setAttached(dev.veldar.data.VeldarAttachments.MANA_GROWTH, growth.withCredit(
					new dev.veldar.mana.reserve.ReserveCredit(TestUtil.id("crucible_stage_2"), scene.entry().instance())));
				helper.assertFalse(CrucibleRiteService.start(scene.owner, scene.crucible), "UNCHANGED reward is not a new success");
				helper.assertValueEqual(scene.entry().stage(), 1, Component.literal("stage unchanged"));
				helper.assertValueEqual(ManaService.centi(scene.owner), 3000, Component.literal("Ether unchanged"));
				for (PedestalBlockEntity pedestal : scene.pedestals) {
					helper.assertValueEqual(pedestal.getItem().getCount(), 1, "every offering remains in its slot");
				}
			}
		}, "dry_wind");
		helper.succeed();
	}

	@GameTest
	public void crucibleRejectsNewStockWithoutChangingHandsOrCentre(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			try (Scene scene = new Scene(helper, "dry_wind", 30, 2)) {
				scene.useShippedRite();
				Item rockCrystal = CrystalKind.ROCK_CRYSTAL.shard();
				BlockPos emptyPos = CENTRE.south();
				helper.setBlock(emptyPos, VeldarBlocks.CRUCIBLE);
				CrucibleBlockEntity empty = CrucibleTestUtil.crucible(helper, emptyPos);
				var held = new ItemStack(rockCrystal, 60);
				scene.owner.setItemInHand(InteractionHand.MAIN_HAND, held);
				CrucibleTestUtil.click(helper, scene.owner, emptyPos);
				helper.assertTrue(empty.getItem().isEmpty(), "a shard never uses the empty centre slot");
				helper.assertTrue(empty.getStock(scene.owner.getUUID()).isEmpty(), "no personal stock can be created");
				helper.assertTrue(ItemStack.matches(scene.owner.getMainHandItem(), new ItemStack(rockCrystal, 60)),
					"refusal preserves the entire hand stack");

				ItemStack savedCentre = scene.crucible.getItem().copy();
				List<ItemStack> stock = scene.crucible.getStock(scene.owner.getUUID());
				CrucibleTestUtil.click(helper, scene.owner, CENTRE);
				helper.assertTrue(ItemStack.matches(scene.crucible.getItem(), savedCentre), "refusal leaves the master's item in place");
				helper.assertTrue(ItemStack.matches(scene.owner.getMainHandItem(), new ItemStack(rockCrystal, 60)),
					"the held shards are untouched beside an occupied centre");
				helper.assertTrue(CrucibleRiteService.start(scene.owner, scene.crucible), "rite claims the centre without using stock");
				CrucibleTestUtil.click(helper, scene.owner, CENTRE);
				helper.assertTrue(ItemStack.matches(scene.owner.getMainHandItem(), new ItemStack(rockCrystal, 60)),
					"the held shards are untouched during a rite");
				scene.assertStock(stock);
			}
		}, "dry_wind");
		helper.succeed();
	}

	@GameTest
	public void aShardCarryingAProtectedItemIsNotAnOffering(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			try (Scene scene = new Scene(helper, "dry_wind", 30, 2)) {
				scene.useShippedRite();
				Item rockCrystal = CrystalKind.ROCK_CRYSTAL.shard();
				ItemStack protectedShard = new ItemStack(rockCrystal);
				protectedShard.set(DataComponents.CONTAINER, net.minecraft.world.item.component.ItemContainerContents
					.fromItems(List.of(scene.crucible.getItem().copy())));
				scene.owner.setItemInHand(InteractionHand.MAIN_HAND, protectedShard.copy());
				helper.assertFalse(CrucibleTestUtil.click(helper, scene.owner, CENTRE).consumesAction(),
					"shards carrying protected items cannot be deposited");
				helper.assertTrue(ItemStack.matches(scene.owner.getMainHandItem(), protectedShard),
					"refusal keeps the protected contents in the hand");
				List<ItemStack> stock = List.of(protectedShard, new ItemStack(rockCrystal, 7),
					new ItemStack(CrystalKind.JACINTH.shard(), 8));
				scene.crucible.setStock(scene.owner.getUUID(), stock);
				scene.startAndComplete();
				scene.assertStock(stock);
				helper.assertValueEqual(ManaService.centi(scene.owner), 1800, "only Ether is spent");
			}
		}, "dry_wind");
		helper.succeed();
	}

	@GameTest
	public void legacyStockAndDuplicateNonceDoNotPartiallyPay(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			try (Scene scene = new Scene(helper, "dry_wind", 30, 2)) {
				scene.useShippedRite();
				ItemStack legacy = new ItemStack(Items.DIAMOND, 3);
				legacy.set(DataComponents.CUSTOM_NAME, Component.literal("old stock"));
				List<ItemStack> stock = List.of(legacy, new ItemStack(CrystalKind.JACINTH.shard(), 7));
				scene.crucible.setStock(scene.owner.getUUID(), stock);
				ServerPlayer assistant = scene.addHelpers(1).get(1);
				List<ItemStack> assistantStock = List.of(new ItemStack(CrystalKind.JACINTH.shard(), 12));
				scene.crucible.setStock(assistant.getUUID(), assistantStock);
				ManaService.set(scene.owner, 599);
				helper.assertFalse(CrucibleRiteService.start(scene.owner, scene.crucible), "insufficient owner Ether refuses the start");
				scene.assertUnchanged(599);
				scene.assertStock(stock);
				ManaService.set(scene.owner, 3000);
				helper.assertTrue(CrucibleRiteService.start(scene.owner, scene.crucible), "legacy stock shortfall never gates ascent");
				UUID expired = scene.state().nonce();
				scene.tick(159);
				ManaService.set(assistant, 0);
				scene.tick(1);
				scene.assertUnchanged(3000);
				scene.assertStock(stock);

				ManaService.set(assistant, 1800);
				helper.assertTrue(CrucibleRiteService.start(scene.owner, scene.crucible), "retry after Ether replenishment");
				UUID nonce = scene.state().nonce();
				helper.assertFalse(CrucibleRiteService.commitNonceForTest(helper.getLevel(), scene.crucible.getBlockPos(), expired),
					"old nonce cannot complete a new rite");
				scene.tick(160);
				scene.assertStock(stock);
				helper.assertFalse(CrucibleRiteService.commitNonceForTest(helper.getLevel(), scene.crucible.getBlockPos(), nonce),
					"replaying the completed nonce cannot debit resources");
				scene.assertStock(stock);
				helper.assertTrue(ItemStack.matches(scene.crucible.getStock(assistant.getUUID()).getFirst(), assistantStock.getFirst()),
					"assistant's shard stock stays separate");
				helper.assertValueEqual(scene.entry().stage(), 2, "the genuine retry completes");
			}
		}, "dry_wind");
		helper.succeed();
	}

	@GameTest
	public void penaltyChargesExactlyHalfEtherAndPreservesLegacyStock(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			for (String shortfall : List.of("none", "shards", "ether", "cancel")) {
				try (Scene scene = new Scene(helper, "dry_wind", 30, 2)) {
					scene.useShippedRite();
					helper.assertTrue(CrucibleRiteService.start(scene.owner, scene.crucible), "paid failure fixture starts");
					List<ItemStack> stock = scene.crucible.getStock(scene.owner.getUUID());
					if (shortfall.equals("shards")) {
						stock.getLast().setCount(3);
						scene.crucible.setStock(scene.owner.getUUID(), stock);
					}
					int beforeEther = shortfall.equals("ether") ? 500 : 3000;
					ManaService.set(scene.owner, beforeEther);
					List<ItemStack> offerings = scene.pedestals.stream().map(p -> p.getItem().copy()).toList();
					ItemStack centre = scene.crucible.getItem().copy();
					if (shortfall.equals("cancel")) {
						helper.assertTrue(CrucibleRiteService.shiftCancel(scene.owner, scene.crucible), "cancel during the beam");
					} else {
						scene.owner.snapTo(scene.owner.getX() + 6, scene.owner.getY(), scene.owner.getZ());
					}
					scene.tick(2);
					boolean charged = shortfall.equals("none") || shortfall.equals("shards");
					scene.assertUnchanged(charged ? beforeEther - 600 : beforeEther);
					scene.assertStock(stock);
					helper.assertTrue(ItemStack.matches(scene.crucible.getItem(), centre), "failure preserves the centre item");
					for (int i = 0; i < offerings.size(); i++) {
						helper.assertTrue(ItemStack.matches(offerings.get(i), scene.pedestals.get(i).getItem()),
							"failure preserves the offering");
					}
				}
			}
		}, "dry_wind");
		helper.succeed();
	}

	@GameTest
	public void gatesAndReservePrices(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			for (int refused : new int[] {27, 29}) {
				try (Scene scene = new Scene(helper, "dry_wind", refused, 2)) {
					helper.assertFalse(CrucibleRiteService.start(scene.owner, scene.crucible), "gate " + refused);
					scene.assertUnchanged(ManaService.centi(scene.owner));
				}
			}
			for (int reserve : new int[] {30, 32, 38, 49}) {
				try (Scene scene = new Scene(helper, "dry_wind", reserve, 2)) {
					scene.startAndComplete();
					helper.assertValueEqual(1800 - ManaService.centi(scene.owner), 1200,
						Component.literal("price at reserve " + reserve));
				}
			}
		}, "dry_wind");
		helper.succeed();
	}

	@GameTest
	public void oneTwoAndFourPayersWithExactShares(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			try (Scene scene = new Scene(helper, "dry_wind", 30, 2)) {
				scene.startAndComplete();
				helper.assertValueEqual(ManaService.centi(scene.owner), 600, Component.literal("solo pays twelve"));
			}
			for (int helpers : new int[] {1, 3}) {
				try (Scene scene = new Scene(helper, "dry_wind", 30, 2)) {
					List<ServerPlayer> ordered = orderedPayers(scene.addHelpers(helpers));
					if (helpers == 1) {
						CrucibleRiteRules.bindReserveForTest(player -> player.getUUID().equals(scene.owner.getUUID()) ? 30 : 27);
					}
					scene.startAndComplete();
					int total = 0;
					for (int i = 0; i < ordered.size(); i++) {
						int share = 12 / ordered.size();
						if (ordered.size() == 4) helper.assertValueEqual(share, List.of(3, 3, 3, 3).get(i),
							Component.literal("explicit four-payer share " + i));
						total += share;
						helper.assertValueEqual(ManaService.centi(ordered.get(i)), 1800 - share * 100,
							Component.literal("payer " + i + " of " + ordered.size()));
					}
					helper.assertValueEqual(total, 12, Component.literal("shares always sum to price"));
				}
			}
		}, "dry_wind");
		helper.succeed();
	}

	@GameTest
	public void fourToThreeTransfersDepartedShareOnlyToOwnerAndReplayIsNoOp(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			try (Scene scene = new Scene(helper, "dry_wind", 30, 2)) {
				List<ServerPlayer> ordered = orderedPayers(scene.addHelpers(3));
				helper.assertTrue(CrucibleRiteService.start(scene.owner, scene.crucible), "four-payer rite started");
				UUID nonce = scene.state().nonce();
				setCrouching(ordered.get(1), false);
				scene.tick(160);
				List<Integer> finalShares = List.of(6, 0, 3, 3);
				assertFinalShares(helper, ordered, finalShares);
				int revision = scene.entry().revision();
				List<Integer> balances = ordered.stream().map(ManaService::centi).toList();
				helper.assertFalse(CrucibleRiteService.commitNonceForTest(helper.getLevel(), helper.absolutePos(CENTRE), nonce),
					"completed four-to-three nonce cannot commit again");
				helper.assertValueEqual(scene.entry().revision(), revision, Component.literal("replay revision unchanged"));
				helper.assertValueEqual(ordered.stream().map(ManaService::centi).toList(), balances,
					Component.literal("replay changes no payer balance"));
			}
		}, "dry_wind");
		helper.succeed();
	}

	@GameTest
	public void lateHelpersCannotReplaceTheOriginalPayers(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			try (Scene scene = new Scene(helper, "dry_wind", 30, 2)) {
				List<ServerPlayer> players = orderedPayers(scene.addHelpers(4));
				ServerPlayer late = players.get(1);
				for (ServerPlayer player : players.subList(1, players.size())) {
					player.snapTo(scene.owner.getX() + 1, scene.owner.getY(), scene.owner.getZ());
				}
				setCrouching(late, false);
				helper.assertTrue(CrucibleRiteService.start(scene.owner, scene.crucible), "three original helpers join");
				setCrouching(late, true);
				scene.tick(160);
				helper.assertValueEqual(scene.entry().stage(), 2, "the original group completes");
				assertFinalShares(helper, players, List.of(3, 0, 3, 3, 3));
			}
		}, "dry_wind");
		helper.succeed();
	}

	@GameTest
	public void paidFailureTransfersDepartedHelpersShareAndIgnoresLateHelpers(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			try (Scene scene = new Scene(helper, "dry_wind", 30, 2)) {
				List<ServerPlayer> players = orderedPayers(scene.addHelpers(4));
				ServerPlayer late = players.get(1);
				ServerPlayer departed = players.get(2);
				for (ServerPlayer player : players.subList(1, players.size())) {
					player.snapTo(scene.owner.getX() + 1, scene.owner.getY(), scene.owner.getZ());
				}
				setCrouching(late, false);
				helper.assertTrue(CrucibleRiteService.start(scene.owner, scene.crucible), "three original helpers join");
				setCrouching(late, true);
				net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents.AFTER_DAMAGE.invoker().afterDamage(
					departed, helper.getLevel().damageSources().generic(), 1.0F, 1.0F, false);
				scene.owner.snapTo(scene.owner.getX() + 20, scene.owner.getY(), scene.owner.getZ());
				scene.tick(1);
				scene.assertUnchanged(1400);
				helper.assertValueEqual(players.stream().map(ManaService::centi).toList(),
					List.of(1400, 1800, 1800, 1700, 1700), "the original half-price split is 2+2+1+1 before transfer");
			}
		}, "dry_wind");
		helper.succeed();
	}

	@GameTest
	public void sequentialHelperDeparturesFourToOnePreserveTotal(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			for (int departed = 1; departed <= 3; departed++) {
				try (Scene scene = new Scene(helper, "dry_wind", 30, 2)) {
					List<ServerPlayer> ordered = orderedPayers(scene.addHelpers(3));
					helper.assertTrue(CrucibleRiteService.start(scene.owner, scene.crucible), "rite started before departure " + departed);
					for (int i = 1; i <= departed; i++) setCrouching(ordered.get(i), false);
					scene.tick(160);
					List<Integer> initialShares = List.of(3, 3, 3, 3);
					List<Integer> finalShares = new ArrayList<>(initialShares);
					int ownerShare = initialShares.getFirst();
					for (int i = 1; i <= departed; i++) {
						ownerShare += initialShares.get(i);
						finalShares.set(i, 0);
					}
					finalShares.set(0, ownerShare);
					assertFinalShares(helper, ordered, finalShares);
				}
			}
		}, "dry_wind");
		helper.succeed();
	}

	@GameTest
	public void ownerShortfallAfterAcceptingHelperShareAbortsWithoutAnyDebit(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			try (Scene scene = new Scene(helper, "dry_wind", 30, 2)) {
				List<ServerPlayer> ordered = orderedPayers(scene.addHelpers(3));
				helper.assertTrue(CrucibleRiteService.start(scene.owner, scene.crucible), "rite started with solvent owner");
				setCrouching(ordered.get(1), false);
				scene.tick(159);
				ManaService.set(scene.owner, 500);
				scene.tick(1);
				scene.assertUnchanged(500);
				for (int i = 1; i < ordered.size(); i++) {
					helper.assertValueEqual(ManaService.centi(ordered.get(i)), 1800,
						Component.literal("no partial debit for helper " + i));
				}
			}
		}, "dry_wind");
		helper.succeed();
	}

	private static List<ServerPlayer> orderedPayers(List<ServerPlayer> payers) {
		List<ServerPlayer> ordered = new ArrayList<>(payers);
		ServerPlayer owner = ordered.removeFirst();
		ordered.sort(Comparator.comparing(player -> player.getUUID().toString()));
		ordered.addFirst(owner);
		return ordered;
	}

	private static void assertFinalShares(GameTestHelper helper, List<ServerPlayer> ordered, List<Integer> shares) {
		int total = 0;
		for (int i = 0; i < ordered.size(); i++) {
			total += shares.get(i);
			helper.assertValueEqual(ManaService.centi(ordered.get(i)), 1800 - shares.get(i) * 100,
				Component.literal("final payer share " + i));
		}
		helper.assertValueEqual(total, 12, Component.literal("final shares sum to twelve"));
	}

	@GameTest
	public void doubleClickRepeatAndLastTickShortfallAreSafe(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			try (Scene scene = new Scene(helper, "dry_wind", 30, 2)) {
				helper.assertTrue(CrucibleRiteService.start(scene.owner, scene.crucible), "first click");
				UUID nonce = scene.state().nonce();
				helper.assertTrue(CrucibleRiteService.start(scene.owner, scene.crucible), "double click is idempotent");
				helper.assertValueEqual(scene.state().nonce(), nonce, Component.literal("same nonce"));
				scene.tick(159);
				ManaService.set(scene.owner, 0);
				scene.tick(1);
				helper.assertTrue(scene.inactive(), "last tick shortfall aborts");
				scene.assertUnchanged(0);
			}
			try (Scene scene = new Scene(helper, "dry_wind", 30, 2)) {
				ServerPlayer helperPlayer = scene.addHelpers(1).get(1);
				helper.assertTrue(CrucibleRiteService.start(scene.owner, scene.crucible), "helper shortfall rite started");
				scene.tick(159);
				ManaService.set(helperPlayer, 0);
				scene.tick(1);
				scene.assertUnchanged(1800);
				helper.assertValueEqual(ManaService.centi(helperPlayer), 0, Component.literal("no partial helper debit"));
			}
			try (Scene scene = new Scene(helper, "dry_wind", 30, 2)) {
				scene.startAndComplete();
				helper.assertFalse(CrucibleRiteService.start(scene.owner, scene.crucible), "stage two cannot repeat");
				helper.assertValueEqual(scene.awards, 1, Component.literal("repeat has no reserve award"));
				helper.assertValueEqual(ManaService.centi(scene.owner), 600, Component.literal("repeat spends nothing"));
			}
		}, "dry_wind");
		helper.succeed();
	}

	@GameTest
	public void fullPinnedNotchesAbortBeforeAnyCommitMutation(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			try (Scene scene = new Scene(helper, "dry_wind", 30, 2)) {
				helper.assertTrue(CrucibleRiteService.start(scene.owner, scene.crucible), "pinned notch rite started");
				scene.tick(159);
				List<dev.veldar.artifact.Notch> pinned = new ArrayList<>(16);
				for (int i = 0; i < 16; i++) {
					pinned.add(new dev.veldar.artifact.Notch("pinned_" + i, List.of(), 0, Optional.empty(), true));
				}
				dev.veldar.artifact.Notches full = new dev.veldar.artifact.Notches(pinned);
				scene.crucible.getItem().set(dev.veldar.item.VeldarComponents.NOTCHES, full);
				List<ItemStack> offerings = scene.pedestals.stream().map(p -> p.getItem().copy()).toList();
				int revision = scene.entry().revision();
				scene.tick(1);
				scene.assertUnchanged(1800);
				helper.assertValueEqual(scene.entry().revision(), revision, Component.literal("full pinned preflight changes no revision"));
				helper.assertValueEqual(Artifacts.notches(scene.crucible.getItem()), full,
					Component.literal("full pinned centre stack is untouched"));
				for (int i = 0; i < 4; i++) {
					helper.assertTrue(ItemStack.matches(offerings.get(i), scene.pedestals.get(i).getItem()),
						"full pinned preflight consumes no offering");
				}
			}
		}, "dry_wind");
		helper.succeed();
	}

	@GameTest
	public void pvpIsFreeAndWorldDamageDistanceDeathAndLogoutChargeOnce(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			try (Scene scene = new Scene(helper, "dry_wind", 30, 2)) {
				ServerPlayer attacker = scene.addHelpers(0).get(1);
				helper.assertTrue(CrucibleRiteService.start(scene.owner, scene.crucible), "pvp rite started");
				net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents.AFTER_DAMAGE.invoker().afterDamage(
					scene.owner, helper.getLevel().damageSources().playerAttack(attacker), 1.0F, 1.0F, false);
				scene.tick(1);
				scene.assertUnchanged(1800);
			}
			try (Scene scene = new Scene(helper, "dry_wind", 30, 2)) {
				helper.assertTrue(CrucibleRiteService.start(scene.owner, scene.crucible), "world damage rite started");
				net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents.AFTER_DAMAGE.invoker().afterDamage(
					scene.owner, helper.getLevel().damageSources().generic(), 1.0F, 1.0F, false);
				scene.tick(2);
				scene.assertUnchanged(1200);
			}
			try (Scene scene = new Scene(helper, "dry_wind", 30, 2)) {
				helper.assertTrue(CrucibleRiteService.start(scene.owner, scene.crucible), "mob damage rite started");
				net.minecraft.world.entity.monster.zombie.Zombie zombie = new net.minecraft.world.entity.monster.zombie.Zombie(helper.getLevel());
				net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents.AFTER_DAMAGE.invoker().afterDamage(
					scene.owner, helper.getLevel().damageSources().mobAttack(zombie), 1.0F, 1.0F, false);
				scene.tick(2);
				scene.assertUnchanged(1200);
			}
			try (Scene scene = new Scene(helper, "dry_wind", 30, 2)) {
				helper.assertTrue(CrucibleRiteService.start(scene.owner, scene.crucible), "distance rite started");
				scene.owner.snapTo(scene.owner.getX() + 20, scene.owner.getY(), scene.owner.getZ());
				scene.tick(2);
				scene.assertUnchanged(1200);
			}
			try (Scene scene = new Scene(helper, "dry_wind", 30, 2)) {
				helper.assertTrue(CrucibleRiteService.start(scene.owner, scene.crucible), "death rite started");
				net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents.AFTER_DEATH.invoker().afterDeath(
					scene.owner, helper.getLevel().damageSources().generic());
				scene.tick(2);
				helper.assertTrue(ManaService.centi(scene.owner) <= 1200, "death charges at most one penalty");
			}
			try (Scene scene = new Scene(helper, "dry_wind", 30, 2)) {
				helper.assertTrue(CrucibleRiteService.start(scene.owner, scene.crucible), "logout rite started");
				ServerPlayerEvents.LEAVE.invoker().onLeave(scene.owner);
				scene.tick(2);
				scene.assertUnchanged(1200);
			}
		}, "dry_wind");
		helper.succeed();
	}

	@GameTest
	public void playerLogoutPersistsTheirShareAndPvpRemainsFree(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			for (boolean pvp : new boolean[]{false, true}) {
				TestUtil.Connected connection = TestUtil.connect(helper);
				try (Scene scene = new Scene(helper, "dry_wind", 30, 2, connection.player(), null)) {
					scene.useShippedRite();
					ServerPlayer assistant = scene.addHelpers(1).get(1);
					ItemStack centre = scene.crucible.getItem().copy();
					List<ItemStack> gifts = scene.pedestals.stream().map(pedestal -> pedestal.getItem().copy()).toList();
					List<ItemStack> stock = scene.crucible.getStock(scene.owner.getUUID()).stream().map(ItemStack::copy).toList();
					helper.assertTrue(CrucibleRiteService.start(scene.owner, scene.crucible), "the connected owner starts a joint rite");
					scene.tick(25);
					if (pvp) {
						net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents.AFTER_DAMAGE.invoker().afterDamage(
							scene.owner, helper.getLevel().damageSources().playerAttack(assistant), 1.0F, 1.0F, false);
					}

					connection = ManaTestUtil.relog(helper, connection);
					helper.assertValueEqual(ManaService.centi(connection.player()), pvp ? 3000 : 2700,
						"the fresh login sees the owner's saved share");
					helper.assertValueEqual(ManaService.centi(assistant), pvp ? 1800 : 1500,
						"the helper's share is charged exactly once");
					scene.assertUnchanged(pvp ? 3000 : 2700);

					scene.assertStock(stock);
					helper.assertTrue(ItemStack.matches(centre, scene.crucible.getItem()), "the rite leaves the centre stack");
					helper.assertFalse(CrucibleRiteService.isClaimed(scene.crucible), "the centre claim is released");
					for (int i = 0; i < gifts.size(); i++) {
						PedestalBlockEntity pedestal = scene.pedestals.get(i);
						helper.assertTrue(ItemStack.matches(gifts.get(i), pedestal.getItemForRender()), "the offering is intact and visible");
						helper.assertFalse(CrucibleRiteService.isClaimed(pedestal), "the pedestal claim is released");
					}
				} finally {
					connection.leave();
				}
			}
		}, "dry_wind");
		helper.succeed();
	}

	@GameTest
	public void crossingDimensionsChargesOnlyWhenTheOriginalContourStillMatches(GameTestHelper helper) {
		var level = helper.getLevel();
		var nether = level.getServer().getLevel(Level.NETHER);
		helper.assertTrue(nether != null, "the Nether is available for the test");
		TestUtil.withMasters(helper, () -> {
			for (boolean changeCorner : new boolean[]{false, true}) {
				var connection = TestUtil.connect(helper);
				try (Scene scene = new Scene(helper, "dry_wind", 30, 2, connection.player(), null)) {
					scene.useShippedRite();
					var owner = scene.owner;
					var stock = scene.crucible.getStock(owner.getUUID());
					var centre = scene.crucible.getItem().copy();
					var start = owner.position();
					helper.assertTrue(CrucibleRiteService.start(owner, scene.crucible), "start the promotion in the original dimension");
					if (changeCorner) helper.setBlock(CENTRE.offset(CrucibleLayout.LARGE.corners().getFirst()), Blocks.AIR);
					try {
						helper.assertTrue(owner.teleportTo(nether, 0.5, 100, 0.5, Set.of(), 0, 0, true), "travel to the Nether");
						helper.assertTrue(owner.level() == nether, "the rite leader is in the other dimension");
						scene.tick(1);
						scene.assertUnchanged(changeCorner ? 3000 : 2400);

						scene.assertStock(stock);
						helper.assertTrue(ItemStack.matches(scene.crucible.getItem(), centre), "the master is preserved");
					} finally {
						owner.teleportTo(level, start.x, start.y, start.z, Set.of(), 0, 0, true);
					}
				} finally {
					connection.leave();
				}
			}
		}, "dry_wind");
		helper.succeed();
	}

	@GameTest
	public void structureSwapBreakClaimsAndRestartAreFree(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			try (Scene scene = new Scene(helper, "dry_wind", 30, 5)) {
				helper.assertTrue(CrucibleRiteService.start(scene.owner, scene.crucible), "structure rite started");
				helper.assertValueEqual(scene.state().claims().size(), 13, Component.literal("all claims acquired"));
				helper.assertTrue(scene.pedestals.getFirst().takeItem().isEmpty(), "claimed pedestal rejects manual take");
				helper.getLevel().removeBlock(helper.absolutePos(CENTRE.north(3)), false);
				scene.assertUnchanged(1800);
				helper.assertTrue(scene.crucible.getUpdateTag(TestUtil.regs(helper)).contains("item"), "centre survives");
			}
			try (Scene scene = new Scene(helper, "dry_wind", 30, 2)) {
				helper.assertTrue(CrucibleRiteService.start(scene.owner, scene.crucible), "restart rite started");
				scene.tick(25);
				var saved = scene.pedestals.getFirst().saveWithFullMetadata(TestUtil.regs(helper));
				PedestalBlockEntity fresh = CrucibleTestUtil.freshPedestal(helper, scene.pedestals.getFirst(), saved);
				helper.assertTrue(ItemStack.matches(scene.pedestals.getFirst().getItem(), fresh.getItemForRender()),
					"persistent read is never hidden");
				CrucibleRiteService.abort(helper.getLevel(), helper.absolutePos(CENTRE));
				scene.assertUnchanged(1800);
			}
		}, "dry_wind");
		helper.succeed();
	}

	@GameTest
	public void sharedPedestalClaimsAreAtomicAndReleased(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			try (Scene first = new Scene(helper, "dry_wind", 30, 2);
					Scene second = new Scene(helper, "windfall", 30, 2, null, null, CENTRE.north(6))) {
				CrucibleRiteCatalog.bindForTest(id -> id.equals(TestUtil.id("dry_wind")) || id.equals(TestUtil.id("windfall"))
					? Optional.of(Scene.definition(id)) : Optional.empty());
				CrucibleRiteRules.bindReserveForTest(player -> 30);
				helper.assertTrue(CrucibleRiteService.start(first.owner, first.crucible), "first crucible claims shared pedestal");
				helper.assertFalse(CrucibleRiteService.start(second.owner, second.crucible), "second crucible cannot share a claim");
				helper.assertValueEqual(first.state().claims().size(), 13, Component.literal("failed second claim changes nothing"));
				helper.assertTrue(second.inactive(), "second has no partial rite");
				CrucibleRiteService.abort(helper.getLevel(), helper.absolutePos(CENTRE));
				helper.assertTrue(CrucibleRiteService.start(second.owner, second.crucible), "released shared pedestal can be claimed");
				CrucibleRiteService.abort(helper.getLevel(), helper.absolutePos(CENTRE.north(6)));
			}
		}, "dry_wind", "windfall");
		helper.succeed();
	}

	@GameTest
	public void breakingCrucibleAndUsedPedestalDuringBeamsDropsOnceAndAbortsFree(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			for (boolean breakCrucible : new boolean[] {true, false}) {
				try (Scene scene = new Scene(helper, "dry_wind", 30, 5)) {
					helper.assertTrue(CrucibleRiteService.start(scene.owner, scene.crucible), "break rite started");
					scene.tick(25);
					ItemStack centreBefore = scene.crucible.getItem().copy();
					List<ItemStack> offeringsBefore = scene.pedestals.stream().map(p -> p.getItem().copy()).toList();
					BlockPos broken = breakCrucible ? CENTRE : CENTRE.north(3);
					helper.assertTrue(helper.getLevel().destroyBlock(helper.absolutePos(broken), true), "block destroyed during beams");
					scene.assertUnchanged(1800);
					if (breakCrucible) {
						helper.assertValueEqual(CrucibleTestUtil.countNearby(helper, CENTRE, centreBefore), 1,
							Component.literal("one centre master drop"));
						helper.assertValueEqual(CrucibleTestUtil.countNearby(helper, CENTRE, new ItemStack(dev.veldar.item.VeldarItems.CRUCIBLE)), 1,
							Component.literal("one crucible self drop"));
					} else {
						helper.assertValueEqual(CrucibleTestUtil.countNearby(helper, CENTRE.north(3), offeringsBefore.getFirst()), 1,
							Component.literal("whole offering stack dropped once"));
						helper.assertValueEqual(CrucibleTestUtil.countNearby(helper, CENTRE.north(3),
							new ItemStack(dev.veldar.item.VeldarItems.PEDESTAL)), 1, Component.literal("one pedestal self drop"));
						helper.assertTrue(ItemStack.matches(centreBefore, scene.crucible.getItem()), "centre stack survives pedestal break");
					}
					for (int i = 1; i < 4; i++) {
						helper.assertTrue(ItemStack.matches(offeringsBefore.get(i), scene.pedestals.get(i).getItem()),
							"untouched offering survives break");
					}
					CrucibleTestUtil.clearDrops(helper, CENTRE);
				}
			}
		}, "dry_wind");
		helper.succeed();
	}

	@GameTest
	public void shiftUseDuringBeamsCancelsWithoutSpendingOrHiding(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			try (Scene scene = new Scene(helper, "dry_wind", 30, 5)) {
				helper.assertTrue(CrucibleRiteService.start(scene.owner, scene.crucible), "shift rite started");
				scene.tick(25);
				List<ItemStack> before = scene.pedestals.stream().map(p -> p.getItem().copy()).toList();
				setCrouching(scene.owner, true);
				helper.assertTrue(CrucibleTestUtil.click(helper, scene.owner, CENTRE).consumesAction(), "shift empty-hand use");
				scene.assertUnchanged(1800);
				for (int i = 0; i < 4; i++) {
					helper.assertTrue(ItemStack.matches(before.get(i), scene.pedestals.get(i).getItem()), "shift preserves exact stack");
					helper.assertTrue(ItemStack.matches(before.get(i), scene.pedestals.get(i).getItemForRender()), "shift reveals every stack");
				}
				setCrouching(scene.owner, false);
			}
		}, "dry_wind");
		helper.succeed();
	}

	@GameTest
	public void stageThreePromotesEveryShippedMasterThroughTheBlock(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			for (String name : MASTERS) {
				try (Scene scene = new Scene(helper, name, 60, 2)) {
					var step = dev.veldar.ritual.Rituals.stage3(TestUtil.id(name)).orElseThrow();
					scene.prepareThirdRite(step);
					var original = scene.entry();
					var gifts = scene.pedestals.stream().map(pedestal -> pedestal.getItem().copy()).toList();
					var stock = scene.crucible.getStock(scene.owner.getUUID());
					int realReserve = ManaRules.reserve(scene.owner);

					CrucibleRiteRules.bindReserveForTest(player -> 59);
					helper.assertFalse(CrucibleTestUtil.click(helper, scene.owner, CENTRE).consumesAction(), name + " needs reserve 60");
					CrucibleRiteRules.bindReserveForTest(player -> 60);
					ManaService.set(scene.owner, 2900);
					CrucibleTestUtil.click(helper, scene.owner, CENTRE);
					helper.assertTrue(scene.inactive(), name + " refuses at 29 ether");
					scene.assertStock(stock);

					ManaService.set(scene.owner, 3000);
					scene.setSidePedestals(false);
					helper.assertFalse(CrucibleTestUtil.click(helper, scene.owner, CENTRE).consumesAction(), name + " refuses the small layout");
					scene.setSidePedestals(true);
					helper.assertTrue(CrucibleTestUtil.click(helper, scene.owner, CENTRE).consumesAction(), name + " starts at 30 ether");
					UUID nonce = scene.state().nonce();
					scene.tick(159);
					helper.assertValueEqual(scene.entry().stage(), 2, Component.literal(name + " remains II until commit"));
					scene.assertStock(stock);
					scene.tick(1);
					helper.assertTrue(scene.inactive(), name + " released all claims");
					helper.assertValueEqual(scene.entry().stage(), 3, Component.literal(name + " promoted"));
					helper.assertValueEqual(scene.entry().instance(), original.instance(), Component.literal(name + " original instance"));
					helper.assertValueEqual(scene.entry().allowed(), original.allowed(), Component.literal(name + " keeps access"));
					helper.assertValueEqual(scene.entry().tuning(), original.tuning(), Component.literal(name + " keeps tuning"));
					helper.assertTrue(Artifacts.notches(scene.crucible.getItem()).entries().stream()
						.anyMatch(notch -> notch.kind().equals("remembers")), name + " records remembers");
					helper.assertValueEqual(ManaService.centi(scene.owner), 0, Component.literal(name + " exact ether debit"));
					helper.assertValueEqual(ManaRules.reserve(scene.owner), realReserve + 12, Component.literal(name + " gains reserve"));

					scene.assertStock(stock);
					for (int i = 0; i < gifts.size(); i++) {
						ItemStack remainder = gifts.get(i);
						remainder.shrink(1);
						helper.assertTrue(ItemStack.matches(scene.pedestals.get(i).getItem(), remainder), name + " exact offering " + i);
					}
					helper.assertFalse(CrucibleRiteService.commitNonceForTest(helper.getLevel(), helper.absolutePos(CENTRE), nonce),
						name + " cannot award again");
				}
			}
		}, MASTERS.toArray(String[]::new));
		helper.succeed();
	}

	@GameTest
	public void stageThreeUsesOneMasterAndTheRealReserveCalculation(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			try (Scene scene = new Scene(helper, "dry_wind", 60, 2)) {
				scene.prepareThirdRite(dev.veldar.ritual.Rituals.stage3(TestUtil.id("dry_wind")).orElseThrow());
				CrucibleRiteRules.resetReserveForTest();
				ServerPlayer owner = scene.owner;
				owner.setItemSlot(EquipmentSlot.HEAD, new ItemStack(VeldarItems.VELADIUM_HELMET));
				owner.setItemSlot(EquipmentSlot.CHEST, new ItemStack(VeldarItems.VELADIUM_CHESTPLATE));
				owner.setItemSlot(EquipmentSlot.LEGS, new ItemStack(VeldarItems.VELADIUM_LEGGINGS));
				owner.setItemSlot(EquipmentSlot.FEET, new ItemStack(VeldarItems.VELADIUM_BOOTS));
				owner.setAttached(VeldarAttachments.MANA_GROWTH, new ManaGrowth(true, true, true, false)
					.withAnchor().withCredit(new ReserveCredit(CrucibleRiteReserve.STAGE_2.id(), scene.entry().instance())));
				ManaService.fill(owner);
				helper.assertValueEqual(ManaRules.reserve(owner), 55, "the three Ether rites, anchor, armor and stage II award");
				ReserveSources.awardCamp(owner, new CampId(Level.OVERWORLD, new ChunkPos(37, 0)));
				helper.assertValueEqual(ManaRules.reserve(owner), 58, "one camp leaves the reserve below the gate");
				helper.assertFalse(CrucibleRiteService.start(owner, scene.crucible), "58 cannot start the rite");
				var belt = owner.inventoryMenu.getSlot(AccessorySlots.BELT);
				belt.set(new ItemStack(Accessories.BELT));
				ManaService.fill(owner);
				helper.assertValueEqual(ManaService.centi(owner), 7800, "the flask holds 78 with the belt");
				helper.assertFalse(CrucibleRiteService.start(owner, scene.crucible), "raising flask capacity cannot open the rite");
				belt.set(ItemStack.EMPTY);
				ReserveSources.awardCamp(owner, new CampId(Level.OVERWORLD, new ChunkPos(74, 0)));
				helper.assertValueEqual(ManaRules.reserve(owner), 61, "a second camp opens the gate without the master's memory");
				ManaService.set(owner, 2999);
				helper.assertFalse(CrucibleRiteService.start(owner, scene.crucible), "below 30 current Ether is refused at reserve 61");
				ManaService.set(owner, 3000);
				helper.assertTrue(CrucibleRiteService.start(owner, scene.crucible), "30 Ether still suffices at reserve 61");
				scene.tick(160);
				helper.assertValueEqual(scene.entry().stage(), 3, "completed on the production reserve path");
				helper.assertValueEqual(ManaRules.reserve(owner), 73, "one 12-point award");
			}
		}, "dry_wind");
		helper.succeed();
	}

	@GameTest
	public void ascensionOpensStageThreeWithoutCamps(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			try (Scene scene = new Scene(helper, "dry_wind", 60, 2)) {
				scene.prepareThirdRite(dev.veldar.ritual.Rituals.stage3(TestUtil.id("dry_wind")).orElseThrow());
				CrucibleRiteRules.resetReserveForTest();
				ServerPlayer owner = scene.owner;
				owner.setItemSlot(EquipmentSlot.HEAD, new ItemStack(VeldarItems.VELADIUM_HELMET));
				owner.setItemSlot(EquipmentSlot.CHEST, new ItemStack(VeldarItems.VELADIUM_CHESTPLATE));
				owner.setItemSlot(EquipmentSlot.LEGS, new ItemStack(VeldarItems.VELADIUM_LEGGINGS));
				owner.setItemSlot(EquipmentSlot.FEET, new ItemStack(VeldarItems.VELADIUM_BOOTS));
				var growth = ManaGrowth.EMPTY.with(1).with(2).with(3).withAnchor()
					.withCredit(new ReserveCredit(CrucibleRiteReserve.STAGE_2.id(), scene.entry().instance()));
				owner.setAttached(VeldarAttachments.MANA_GROWTH, growth);
				ManaService.set(owner, 3000);
				helper.assertValueEqual(ManaRules.reserve(owner), 55, "reserve before ascension with one pledged master and no camps");
				helper.assertFalse(CrucibleRiteService.start(owner, scene.crucible), "cannot start at 55");
				owner.setAttached(VeldarAttachments.MANA_GROWTH, growth.with(4));
				helper.assertValueEqual(ManaRules.reserve(owner), 61, "six permanent points open the gate");
				helper.assertTrue(CrucibleRiteService.start(owner, scene.crucible), "the shipped promotion accepts reserve 61 and 30 Ether");
				scene.tick(160);
				helper.assertValueEqual(scene.entry().stage(), 3, "the same master reaches III");
				helper.assertValueEqual(ManaRules.reserve(owner), 73, "the ascent to III awards another twelve points");
			}
		}, "dry_wind");
		helper.succeed();
	}

	@GameTest
	public void stageThreeRisesWithoutLootOrPersistence(GameTestHelper helper) {
		var level = helper.getLevel();
		var server = level.getServer();
		var previousDifficulty = level.getDifficulty();
		var connection = TestUtil.connect(helper);
		try {
			TestUtil.withMasters(helper, () -> {
				try (Scene scene = new Scene(helper, "dry_wind", 60, 2, connection.player(), null)) {
					server.setDifficulty(net.minecraft.world.Difficulty.NORMAL, true);
					// Keep the arena small and within the test's loaded chunks.
					for (int x = -7; x <= 7; x++) {
						for (int z = -7; z <= 7; z++) {
							BlockPos floor = CENTRE.offset(x, -1, z);
							double distance = CENTRE.below().distSqr(floor);
							if (distance >= 25 && distance <= 49) helper.setBlock(floor, Blocks.STONE);
						}
					}
					scene.prepareThirdRite(dev.veldar.ritual.Rituals.stage3(TestUtil.id("dry_wind")).orElseThrow());
					ManaService.set(scene.owner, 3000);
					helper.assertTrue(CrucibleTestUtil.click(helper, scene.owner, CENTRE).consumesAction(), "the stage III trial starts");
					scene.tick(20);
					AABB arena = new AABB(helper.absolutePos(CENTRE)).inflate(9);
					var risen = level.getEntitiesOfClass(dev.veldar.sensitive.SensitiveMob.class, arena,
						dev.veldar.sensitive.SensitiveMob::isRitualRisen);
					helper.assertTrue(risen.size() >= 3 && risen.size() <= 6, "the open arena hosts three to six ritual attackers");
					for (var attacker : risen) {
						helper.assertTrue(attacker.getTarget() == scene.owner, "the attacker targets the rite leader");
						helper.assertFalse(attacker.shouldDropExperience(), "the attacker has no experience reward");
						helper.assertFalse(attacker.canUsePortal(false), "the attacker cannot leave through a portal");
						var save = net.minecraft.world.level.storage.TagValueOutput.createWithContext(
							net.minecraft.util.ProblemReporter.DISCARDING, level.registryAccess());
						helper.assertFalse(attacker.save(save), "the attacker is excluded from saves");
					}
					var attacker = risen.getFirst();
					helper.assertTrue(attacker.hurtServer(level, level.damageSources().playerAttack(scene.owner), 100),
						"the leader can defeat the attacker");
					helper.assertTrue(level.getEntitiesOfClass(ItemEntity.class, attacker.getBoundingBox().inflate(1)).isEmpty(),
						"the attacker has no item drops");
					helper.assertTrue(CrucibleRiteService.abort(level, helper.absolutePos(CENTRE)), "cancel the trial");
					helper.assertTrue(risen.stream().allMatch(dev.veldar.sensitive.SensitiveMob::isRemoved),
						"cancellation clears the temporary attackers");
				}
			}, "dry_wind");
		} finally {
			server.setDifficulty(previousDifficulty, true);
			connection.leave();
		}
		helper.succeed();
	}

	@GameTest
	public void stageThreeJointPaymentAndPaidAbort(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			try (Scene scene = new Scene(helper, "dry_wind", 60, 2)) {
				scene.prepareThirdRite(dev.veldar.ritual.Rituals.stage3(TestUtil.id("dry_wind")).orElseThrow());
				ServerPlayer ally = scene.addHelpers(1).get(1);
				var stock = scene.crucible.getStock(scene.owner.getUUID());
				var gifts = scene.pedestals.stream().map(pedestal -> pedestal.getItem().copy()).toList();
				ManaService.set(scene.owner, 1500);
				CrucibleRiteRules.bindReserveForTest(player -> player.equals(scene.owner) ? 59 : 100);
				helper.assertFalse(CrucibleTestUtil.click(helper, scene.owner, CENTRE).consumesAction(), "the helper cannot cover the owner's reserve gate");
				CrucibleRiteRules.bindReserveForTest(player -> 60);
				ManaService.set(scene.owner, 1499);
				helper.assertFalse(CrucibleTestUtil.click(helper, scene.owner, CENTRE).consumesAction(), "a payer needs their own current Ether share");
				ManaService.set(scene.owner, 1500);
				helper.assertTrue(CrucibleTestUtil.click(helper, scene.owner, CENTRE).consumesAction(), "joint stage III at the exact share");
				scene.tick(159);
				CrucibleRiteRules.bindReserveForTest(player -> player.equals(scene.owner) ? 59 : 100);
				scene.tick(1);
				helper.assertTrue(scene.inactive(), "the owner must still meet the reserve gate at completion");
				helper.assertValueEqual(ManaService.centi(scene.owner), 1500, "late reserve shortfall charges no Ether");
				helper.assertValueEqual(ManaService.centi(ally), 1800, "the helper pays nothing for refusal");
				scene.assertStock(stock);
				CrucibleRiteRules.bindReserveForTest(player -> 60);
				ManaService.set(scene.owner, 3000);
				helper.assertTrue(CrucibleTestUtil.click(helper, scene.owner, CENTRE).consumesAction(), "joint stage III can restart");
				helper.assertTrue(CrucibleRiteService.shiftCancel(ally, scene.crucible), "the helper receives a busy result");
				helper.assertFalse(scene.inactive(), "only the owner can cancel a shared rite");
				scene.owner.snapTo(scene.owner.getX() + 8, scene.owner.getY(), scene.owner.getZ());
				scene.tick(1);
				helper.assertTrue(scene.inactive(), "moving away interrupts the rite");
				helper.assertValueEqual(scene.entry().stage(), 2, Component.literal("stage unchanged after paid abort"));
				helper.assertValueEqual(ManaService.centi(scene.owner), 2200, Component.literal("owner pays 8 of the half price"));
				helper.assertValueEqual(ManaService.centi(ally), 1100, Component.literal("assistant pays 7 of the half price"));

				scene.assertStock(stock);
				for (int i = 0; i < gifts.size(); i++) {
					helper.assertTrue(ItemStack.matches(scene.pedestals.get(i).getItemForRender(), gifts.get(i)),
						"gifts intact and visible after failure");
				}
			}
		}, "dry_wind");
		helper.succeed();
	}

	@GameTest
	public void completedNonceReplayIsNoOp(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			try (Scene scene = new Scene(helper, "dry_wind", 30, 2)) {
				helper.assertTrue(CrucibleRiteService.start(scene.owner, scene.crucible), "nonce rite started");
				UUID nonce = scene.state().nonce();
				scene.tick(160);
				helper.assertValueEqual(scene.entry().stage(), 2, Component.literal("commit succeeded"));
				int revision = scene.entry().revision();
				helper.assertFalse(CrucibleRiteService.commitNonceForTest(helper.getLevel(), helper.absolutePos(CENTRE), nonce),
					"completed nonce cannot commit again");
				helper.assertValueEqual(scene.entry().revision(), revision, Component.literal("repeat revision unchanged"));
				helper.assertValueEqual(ManaService.centi(scene.owner), 600, Component.literal("repeat spends nothing"));
				helper.assertValueEqual(scene.awards, 1, Component.literal("repeat awards nothing"));
				for (PedestalBlockEntity pedestal : scene.pedestals) helper.assertTrue(pedestal.getItem().isEmpty(), "repeat consumes nothing");
			}
		}, "dry_wind");
		helper.succeed();
	}

	@GameTest(maxTicks = 80)
	public void realHopperAndDispenserCannotMoveCrucibleOrPedestalItems(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			CrucibleBlockEntity crucible;
			List<PedestalBlockEntity> pedestals;
			ItemStack centreBefore;
			List<ItemStack> offeringsBefore;
			// The hardware runs for 30 ticks. Only the synchronous setup needs the shared rite overrides.
			try (Scene setup = new Scene(helper, "dry_wind", 30, 5)) {
				crucible = setup.crucible;
				pedestals = List.copyOf(setup.pedestals);
				centreBefore = crucible.getItem().copy();
				offeringsBefore = pedestals.stream().map(p -> p.getItem().copy()).toList();
			}
			List<BlockPos> automated = List.of(CENTRE, CENTRE.north(3));
			List<net.minecraft.world.level.block.entity.HopperBlockEntity> extractionHoppers = new ArrayList<>();
			List<net.minecraft.world.level.block.entity.HopperBlockEntity> insertionHoppers = new ArrayList<>();
			for (BlockPos relative : automated) {
				BlockPos above = relative.above();
				helper.setBlock(above, Blocks.HOPPER);
				extractionHoppers.add(helper.getBlockEntity(above, net.minecraft.world.level.block.entity.HopperBlockEntity.class));
				BlockPos side = relative.west();
				helper.setBlock(side, Blocks.HOPPER.defaultBlockState().setValue(net.minecraft.world.level.block.HopperBlock.FACING,
					Direction.EAST));
				var hopper = helper.getBlockEntity(side, net.minecraft.world.level.block.entity.HopperBlockEntity.class);
				hopper.setItem(0, new ItemStack(Items.DIAMOND));
				insertionHoppers.add(hopper);
				BlockPos dispenserPos = relative.above(2);
				helper.setBlock(dispenserPos, Blocks.DISPENSER.defaultBlockState().setValue(net.minecraft.world.level.block.DispenserBlock.FACING,
					Direction.DOWN));
				helper.getBlockEntity(dispenserPos, net.minecraft.world.level.block.entity.DispenserBlockEntity.class)
					.setItem(0, new ItemStack(Items.DIAMOND));
				helper.setBlock(relative.above(3), Blocks.REDSTONE_BLOCK);
			}
			helper.runAfterDelay(30, () -> {
				helper.assertTrue(ItemStack.matches(centreBefore, crucible.getItem()), "hopper/dispenser centre unchanged");
				for (int i = 0; i < 4; i++) {
					helper.assertTrue(ItemStack.matches(offeringsBefore.get(i), pedestals.get(i).getItem()),
						"hopper/dispenser offering unchanged");
				}
				for (var hopper : extractionHoppers) helper.assertTrue(java.util.stream.IntStream.range(0, hopper.getContainerSize())
					.mapToObj(hopper::getItem).allMatch(stack -> stack.isEmpty() || stack.is(Items.DIAMOND)),
					"only dispensed diamonds are collected");
				for (var hopper : insertionHoppers) helper.assertValueEqual(hopper.getItem(0).getCount(), 1,
					Component.literal("nothing inserted from hopper"));
				helper.succeed();
			});
		}, "dry_wind");
	}

	@GameTest
	public void allowedPlayerAndAutomationCannotPromote(GameTestHelper helper) {
		NameAndId ownerId = TestUtil.player();
		FakePlayer owner = FakePlayer.get(helper.getLevel(), new com.mojang.authlib.GameProfile(ownerId.id(), ownerId.name()));
		owner.setGameMode(GameType.SURVIVAL);
		FakePlayer allowed = TestUtil.fakePlayer(helper, GameType.SURVIVAL);
		TestUtil.withMasters(helper, () -> {
			ItemStack genuine = TestUtil.master(helper, "dry_wind", ownerId);
			TestUtil.registry(helper).allow(TestUtil.id("dry_wind"), dev.veldar.artifact.Grant.of(allowed));
			try (Scene scene = new Scene(helper, "dry_wind", 30, 2, owner, genuine)) {
				helper.assertFalse(CrucibleRiteService.start(allowed, scene.crucible), "allowed player is not owner");
				helper.assertValueEqual(scene.entry().stage(), 1, Component.literal("allowed player gets no power"));
			}
			helper.setBlock(CENTRE.below(), Blocks.HOPPER);
			helper.setBlock(CENTRE.above(), Blocks.DISPENSER);
			helper.assertFalse(sceneClassIsContainer(), "no automation container API");
		}, "dry_wind");
		owner.getInventory().clearContent();
		allowed.getInventory().clearContent();
		helper.succeed();
	}

	@GameTest
	public void secondTuningConsumesOnlyOnceThroughCrouchedInteraction(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			try (Scene scene = new Scene(helper, "dry_wind", 60, 2)) {
				var master = TestUtil.id("dry_wind");
				TestUtil.registry(helper).setStage(master, 3);
				var original = scene.entry();
				var owner = scene.owner;
				var shard = CrystalKind.JACINTH.shard();
				scene.crucible.setStock(owner.getUUID(), List.of(new ItemStack(shard, 8)));

				var definition = dev.veldar.rite.crucible.SecondTuning.find(master).orElseThrow();
				scene.prepareTuning(definition, ItemStack.EMPTY);
				var legacyStock = scene.crucible.getStock(owner.getUUID());

				setCrouching(owner, true);
				ManaService.set(owner, 1199);
				CrucibleTestUtil.click(helper, owner, CENTRE);
				helper.assertTrue(scene.inactive(), "insufficient ether refuses the rite");
				ManaService.set(owner, 1800);
				helper.assertTrue(CrucibleTestUtil.click(helper, owner, CENTRE).consumesAction(), "the second tuning starts");
				helper.assertFalse(scene.inactive(), "second tuning runs on the altar");
				scene.tick(CrucibleRiteService.DURATION_TICKS - 1);
				helper.assertTrue(scene.entry().tuning().isEmpty(), "nothing is installed before commit");
				helper.assertValueEqual(ManaService.centi(owner), 1800, Component.literal("ether stays until commit"));
				scene.tick(1);

				helper.assertTrue(scene.inactive(), "second tuning committed and released claims");
				helper.assertValueEqual(scene.entry().stage(), 3, Component.literal("stage unchanged"));
				helper.assertValueEqual(scene.entry().instance(), original.instance(), Component.literal("instance unchanged"));
				helper.assertTrue(scene.entry().tuning().contains(TestUtil.id("census_radius")), "the shipped census upgrade is installed");
				helper.assertValueEqual(ManaService.centi(owner), 600, Component.literal("20 percent of 60 ether"));
				scene.assertStock(legacyStock);
				helper.assertTrue(scene.pedestals.stream().allMatch(at -> at.getItem().isEmpty()), "all eleven physical offerings spent");
				helper.assertValueEqual(scene.awards, 0, Component.literal("tuning awards no reserve"));

				ManaService.set(owner, 1800);
				scene.prepareTuning(definition, ItemStack.EMPTY);
				scene.clickTuning();
				helper.assertTrue(scene.inactive(), "the same tuning cannot be purchased again");
				helper.assertValueEqual(ManaService.centi(owner), 1800, Component.literal("repeat spends no ether"));
				scene.assertStock(legacyStock);
				helper.assertTrue(scene.pedestals.stream().allMatch(at -> at.getItem().getCount() == 1), "repeat spends no gifts");
			}
		}, "dry_wind");
		helper.succeed();
	}

	@GameTest
	public void everySecondTuningReferencesAStageThreeUpgrade(GameTestHelper helper) {
		var historicalShards = java.util.Map.of(
			"iron_heart", CrystalKind.MORION, "night_hag", CrystalKind.MORION, "storm_petrel", CrystalKind.AMBER,
			"starfall", CrystalKind.MORION, "dry_wind", CrystalKind.JACINTH, "snake_tongue", CrystalKind.SERPENTINE,
			"great_serpent", CrystalKind.AMBER, "windfall", CrystalKind.AMBER, "earth_rumble", CrystalKind.MORION,
			"lodestar", CrystalKind.SERPENTINE);
		for (String name : MASTERS) {
			var master = TestUtil.id(name);
			var definition = dev.veldar.rite.crucible.SecondTuning.find(master).orElseThrow();
			var step = dev.veldar.upgrade.Upgrades.table().tuning(master, definition.tuning()).orElseThrow();
			var shard = definition.offerings().get(Direction.NORTH);
			helper.assertValueEqual(dev.veldar.rite.crucible.SecondTuning.shard(master), historicalShards.get(name),
				Component.literal(name + " tuning keeps its original shard kind"));
			helper.assertValueEqual(shard.count(), 6, name + " tuning keeps its original shard price");
			helper.assertValueEqual(definition.offerings().values().stream().mapToInt(CrucibleRiteCatalog.Offering::count).sum(), 11,
				name + " second tuning fits eleven pedestals");
			helper.assertValueEqual(step.requiredStage(), 3, Component.literal(name + " tuning is stage III only"));
			helper.assertValueEqual(definition.price(72), 15, Component.literal(name + " rounded tuning price"));
		}
		helper.succeed();
	}

	@GameTest
	public void allTwentyTwoNodesCanBeLoadedIntoOpalsThroughTheCrucible(GameTestHelper helper) {
		for (String name : MASTERS) {
			TestUtil.withMasters(helper, () -> {
				try (Scene scene = new Scene(helper, name, 61, 1)) {
					var master = TestUtil.id(name);
					var second = dev.veldar.rite.crucible.SecondTuning.find(master).orElseThrow();
					var additions = dev.veldar.rite.crucible.ThirdStageAdditions.recipes(master);
					var registry = TestUtil.registry(helper);
					var original = scene.entry();
					registry.allow(master, new dev.veldar.artifact.Grant(TestUtil.player().id(), "Ally"));
					var grants = scene.entry().allowed();
					var memory = Artifacts.notches(scene.crucible.getItem());

					registry.setStage(master, 2);
					if (!additions.isEmpty()) {
						var addition = additions.getFirst();
						scene.prepareTuning(addition.definition(second), new ItemStack(addition.selector().shard()));
						scene.clickTuning();
						helper.assertTrue(scene.inactive() && scene.entry().tuning().isEmpty(), "III node refuses stage II");
					}
					registry.setStage(master, 3);
					if (name.equals("snake_tongue")) {
						var addition = additions.getFirst();
						scene.prepareTuning(addition.definition(second), new ItemStack(addition.selector().shard()));
						scene.pedestals.stream().filter(at -> at.getItem().is(VeldarItems.SENSITIVE_THREAD)).findFirst().orElseThrow().takeItem();
						scene.clickTuning();
						helper.assertTrue(scene.inactive() && scene.entry().tuning().isEmpty(),
							"selected III rite with missing memory cannot purchase the stage II tuning");
						helper.assertTrue(scene.pedestals.stream().anyMatch(at -> at.getItem().is(addition.selector().shard())),
							"a refusal leaves the selector in place");
					}
					if (name.equals("earth_rumble")) {
						scene.prepareTuning(second, ItemStack.EMPTY);
						scene.clickTuning();
						helper.assertTrue(scene.inactive() && scene.entry().tuning().isEmpty(), "absorption requires Repulse");
					}
					for (var addition : additions) {
						var definition = addition.definition(second);
						var selector = new ItemStack(addition.selector().shard());
						scene.prepareTuning(definition, selector);
						ManaService.set(scene.owner, 1599);
						scene.clickTuning();
						helper.assertTrue(scene.inactive(), "25 percent of 61 rounds up to 16 ether");
						scene.buyTuning(definition, selector);
					}
					helper.assertValueEqual(Artifacts.notches(scene.crucible.getItem()), memory,
						Component.literal("optional additions preserve artifact memory"));
					scene.prepareTuning(second, ItemStack.EMPTY);
					scene.buyTuning(second, ItemStack.EMPTY);
					var first = CrucibleRiteService.tuningFor(scene.crucible.getItem());
					if (first != null) {
						scene.prepareFirstTuning(first);
						scene.clickTuning();
					}
					var core = scene.entry().opal().orElseThrow();
					helper.assertValueEqual(core.type(), OpalData.typeOfMaster(master), "the first node binds the Opal by item type");
					var expected = Upgrades.availableTuning(master).stream().filter(id -> id.getNamespace().equals("veldar")).toList();
					helper.assertValueEqual(core.tuning(), expected, "every shipped node for this item is present in the same Opal");
					helper.assertValueEqual(scene.crucible.getItem().get(VeldarComponents.OPAL), core,
						"the physical item holds the updated Opal snapshot");
					helper.assertValueEqual(scene.entry().instance(), original.instance(), Component.literal("original instance"));
					helper.assertValueEqual(scene.entry().allowed(), grants, Component.literal("existing grants"));
					helper.assertValueEqual(scene.awards, 0, Component.literal("no reserve awards"));
					var ops = com.mojang.serialization.JsonOps.INSTANCE;
					var saved = MasterEntry.CODEC.encodeStart(ops, scene.entry()).getOrThrow();
					var restored = MasterEntry.CODEC.parse(ops, saved).getOrThrow();
					helper.assertValueEqual(restored, scene.entry(), Component.literal("purchased nodes survive serialization"));
				}
			}, name);
		}
		helper.succeed();
	}

	@GameTest
	public void incompatibleOpalNodesRefuseBothDirectionsWithoutPayment(GameTestHelper helper) {
		var master = TestUtil.id("snake_tongue");
		var snapshot = Upgrades.table();
		var additions = dev.veldar.rite.crucible.ThirdStageAdditions.recipes(master);
		var offhand = additions.get(0);
		var passThrough = additions.get(1);
		var pairs = new java.util.HashMap<>(snapshot.tuning());
		pairs.put(master, pairs.get(master).stream().map(step -> step.tuning().filter(offhand.tuning()::equals).isPresent()
			? new UpgradeStep(step.master(), step.stage(), step.tuning(), step.requiredStage(), step.adds(), step.params(),
				List.of(passThrough.tuning())) : step).toList());
		Upgrades.publish(new UpgradeTable(snapshot.stages(), pairs, 0));
		try {
			for (var first : additions) {
				var refused = first == offhand ? passThrough : offhand;
				TestUtil.withMasters(helper, () -> {
					try (Scene scene = new Scene(helper, "snake_tongue", 61, 1)) {
						var registry = TestUtil.registry(helper);
						registry.setStage(master, 3);
						var second = dev.veldar.rite.crucible.SecondTuning.find(master).orElseThrow();
						var firstSelector = new ItemStack(first.selector().shard());
						var firstRite = first.definition(second);
						scene.prepareTuning(firstRite, firstSelector);
						scene.buyTuning(firstRite, firstSelector);
						scene.prepareTuning(second, ItemStack.EMPTY);
						scene.buyTuning(second, ItemStack.EMPTY);

						var before = scene.entry();
						scene.prepareTuning(refused.definition(second), new ItemStack(refused.selector().shard()));
						ManaService.set(scene.owner, 3000);
						scene.clickTuning();
						helper.assertTrue(scene.inactive(), "the conflicting rite never starts");
						helper.assertValueEqual(ManaService.centi(scene.owner), 3000, "conflict costs no ether");
						helper.assertTrue(scene.pedestals.stream().allMatch(at -> at.getItem().getCount() == 1),
							"conflict spends no offerings");
						helper.assertValueEqual(scene.entry(), before, "conflict leaves every installed node intact");
					}
				}, "snake_tongue");
			}
		} finally {
			Upgrades.restore(snapshot);
		}
		helper.succeed();
	}

	@GameTest
	public void dataReloadDormancyPreservesPreviouslyCompatibleOpal(GameTestHelper helper) {
		var master = TestUtil.id("earth_rumble");
		TestUtil.withMasters(helper, () -> {
			try (Scene scene = new Scene(helper, "earth_rumble", 61, 1)) {
				var registry = TestUtil.registry(helper);
				registry.setStage(master, 3);
				var repulse = TestUtil.id("radunitsa_guard");
				var absorb = TestUtil.id("radunitsa_absorb");
				var wideDig = TestUtil.id("wide_dig");
				for (var node : List.of(repulse, absorb, wideDig)) registry.addTuning(master, node);
				var before = scene.entry();
				var core = new OpalData(OpalData.typeOfMaster(master), before.opal().orElseThrow().tuning(),
					37, Optional.of(Component.literal("Family Opal")));
				helper.assertTrue(registry.changeOpal(master, before, Optional.of(core)), "the saved core already holds all three nodes");
				var originalEntry = scene.entry();
				var originalTable = Upgrades.table();
				helper.assertValueEqual(originalTable.additions(master, originalEntry).params().get("max_absorb"), 8.0f,
					"the original dataset enables absorption");
				helper.assertTrue(originalTable.hasTuning(master, originalEntry, wideDig), "the original dataset enables wide dig");
				var tuning = new java.util.HashMap<>(originalTable.tuning());
				tuning.put(master, tuning.get(master).stream().map(step -> step.tuning().filter(absorb::equals).isPresent()
					? new UpgradeStep(step.master(), step.stage(), step.tuning(), step.requiredStage(), step.adds(), step.params(),
						List.of(wideDig)) : step).toList());
				Upgrades.publish(new UpgradeTable(originalTable.stages(), tuning, 0));
				try {
					var reloaded = Upgrades.table();
					var active = reloaded.additions(master, scene.entry());
					helper.assertFalse(reloaded.hasTuning(master, scene.entry(), wideDig), "wide dig sleeps after reload");
					helper.assertFalse(reloaded.hasTuning(master, scene.entry(), absorb), "absorption sleeps after reload");
					helper.assertTrue(reloaded.hasTuning(master, scene.entry(), repulse), "the unrelated node stays active");
					helper.assertFalse(active.params().containsKey("max_absorb"), "dormant parameters do not enter the loadout");
					helper.assertFalse(active.grants().stream().anyMatch(grant -> grant.power().equals(wideDig)),
						"dormant powers do not enter the loadout");
					helper.assertTrue(active.grants().stream().anyMatch(grant -> grant.power().equals(repulse)),
						"the compatible power still enters the loadout");
					helper.assertValueEqual(scene.entry(), originalEntry, "reload preserves both node IDs and all Opal data");
					helper.assertValueEqual(OpalData.fromItem(core.toItem()), core, "the sleeping nodes remain in a transferable item");
				} finally {
					Upgrades.restore(originalTable);
				}
			}
		}, "earth_rumble");
		helper.succeed();
	}

	@GameTest
	public void crucibleFlawDropsOneRecoverableGiftAndSettlesOnce(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			try (Scene scene = new Scene(helper, "dry_wind", 30, 2)) {
				scene.exposeStageTwoToFlaws();
				var level = helper.getLevel();
				var pos = scene.crucible.getBlockPos();
				var calls = new AtomicInteger();
				CrucibleRiteService.setFlawRollForTest(level, pos, () -> {
					calls.incrementAndGet();
					return 0;
				});
				ManaService.set(scene.owner, 1800);
				var before = scene.entry();
				helper.assertTrue(CrucibleRiteService.start(scene.owner, scene.crucible), "the unstable rite still starts");
				UUID nonce = scene.state().nonce();
				scene.tick(319);
				helper.assertValueEqual(calls.get(), 0, "the ritual does not roll during its animation");
				scene.tick(1);
				helper.assertTrue(scene.inactive(), "flaw releases the rite");
				helper.assertValueEqual(calls.get(), 1, "the final attempt rolls exactly once");
				helper.assertValueEqual(scene.entry(), before, "the flaw does not promote or alter the master");
				helper.assertValueEqual(ManaService.centi(scene.owner), 1200, "half the twelve ether is paid");
				var empty = scene.pedestals.stream().filter(at -> at.getItem().isEmpty()).toList();
				helper.assertValueEqual(empty.size(), 1, "one gift leaves one pedestal");
				var drops = scene.drops();
				helper.assertValueEqual(drops.size(), 1, "exactly one gift becomes recoverable");
				var recovered = drops.getFirst().getItem().copy();
				helper.assertTrue(recovered.is(Items.IRON_INGOT) && recovered.getCount() == 1, "the gift retains its exact stack");
				helper.assertFalse(CrucibleRiteService.commitNonceForTest(level, pos, nonce), "the flawed nonce cannot replay");
				helper.assertValueEqual(ManaService.centi(scene.owner), 1200, "replay charges nothing");
				helper.assertFalse(CrucibleRiteService.isClaimed(scene.crucible), "the centre is released");
				helper.assertTrue(scene.pedestals.stream().noneMatch(CrucibleRiteService::isClaimed), "all pedestals are released");
				CrucibleRiteService.setFlawRollForTest(level, pos, () -> 1500);
				drops.getFirst().discard();
				helper.assertTrue(empty.getFirst().placeItem(recovered), "the recovered gift can be put back");
				scene.startAndComplete();
				helper.assertValueEqual(scene.entry().stage(), 2, "a roll at the 15 percent boundary succeeds on retry");
			}
		}, "dry_wind");
		helper.succeed();
	}

	@GameTest
	public void crucibleFlawRespectsPreflightAndDoesNotEatBlockedDrops(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			try (Scene scene = new Scene(helper, "dry_wind", 30, 2)) {
				scene.exposeStageTwoToFlaws();
				var level = helper.getLevel();
				var calls = new AtomicInteger();
				CrucibleRiteService.setFlawRollForTest(level, scene.crucible.getBlockPos(), () -> {
					calls.incrementAndGet();
					return 0;
				});
				helper.assertTrue(CrucibleRiteService.start(scene.owner, scene.crucible), "the funding is initially sufficient");
				scene.tick(319);
				ManaService.set(scene.owner, 1199);
				scene.tick(1);
				helper.assertValueEqual(calls.get(), 0, "ordinary preflight refuses before a flaw roll");
				scene.assertUnchanged(1199);
				for (var pedestal : scene.pedestals) {
					level.setBlockAndUpdate(pedestal.getBlockPos().above(), Blocks.STONE.defaultBlockState());
				}
				ManaService.set(scene.owner, 1800);
				scene.startAndComplete();
				helper.assertValueEqual(calls.get(), 1, "the properly funded rite reaches the flaw roll");
				scene.assertUnchanged(1800);
				helper.assertTrue(scene.drops().isEmpty(), "an obstructed drop never deletes or duplicates a gift");
			}
		}, "dry_wind");
		helper.succeed();
	}

	@GameTest
	public void crucibleFlawSkipsGiftsUnderLavaOrFire(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			try (Scene scene = new Scene(helper, "dry_wind", 30, 2)) {
				scene.exposeStageTwoToFlaws();
				var level = helper.getLevel();
				CrucibleRiteService.setFlawRollForTest(level, scene.crucible.getBlockPos(), () -> 0);
				var lava = scene.pedestals.get(0);
				var fire = scene.pedestals.get(1);
				level.setBlock(lava.getBlockPos().above(), Blocks.LAVA.defaultBlockState(), 0);
				level.setBlock(fire.getBlockPos().above(), Blocks.FIRE.defaultBlockState(), 0);
				scene.startAndComplete();
				helper.assertValueEqual(lava.getItem().getCount(), 1, "the gift under lava stays on its pedestal");
				helper.assertValueEqual(fire.getItem().getCount(), 1, "the gift under fire stays on its pedestal");
				helper.assertValueEqual(scene.pedestals.stream().filter(at -> at.getItem().isEmpty()).count(), 1L,
					"the flaw selects one safe gift");
				var drops = scene.drops();
				helper.assertValueEqual(drops.size(), 1, "only the recoverable gift is spawned");
				var drop = drops.getFirst();
				helper.assertFalse(drop.blockPosition().equals(lava.getBlockPos().above())
					|| drop.blockPosition().equals(fire.getBlockPos().above()), "the dropped gift starts in a safe block");
				helper.assertValueEqual(ManaService.centi(scene.owner), 1200, "a safe alternative costs half the usual ether");
				drop.discard();
			}
		}, "dry_wind");
		helper.succeed();
	}

	@GameTest
	public void removingStabilizerBeforeHoningCommitCancelsWithoutPayment(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			try (Scene scene = new Scene(helper, "dry_wind", 61, 1)) {
				var master = TestUtil.id("dry_wind");
				TestUtil.registry(helper).setStage(master, 3);
				var tuning = dev.veldar.rite.crucible.SecondTuning.find(master).orElseThrow();
				scene.prepareTuning(tuning, ItemStack.EMPTY);
				ManaService.set(scene.owner, 3000);
				scene.clickTuning();
				helper.assertFalse(scene.inactive(), "the full stabilized ring starts honing");
				scene.tick(CrucibleRiteService.DURATION_TICKS - 1);
				scene.setStabilizers(3);
				scene.tick(1);
				helper.assertTrue(scene.inactive(), "changing the original stabilizer mask stops the commit");
				helper.assertTrue(scene.entry().tuning().isEmpty(), "the Opal gains no tuning");
				helper.assertTrue(scene.pedestals.stream().allMatch(at -> at.getItem().getCount() == 1), "the offerings remain");
				helper.assertValueEqual(ManaService.centi(scene.owner), 3000, "changing the stabilizers consumes no ether");
			}
		}, "dry_wind");
		helper.succeed();
	}

	@GameTest
	public void crucibleFlawSpawnsBoundedSensitivesOrFallsBackInPeaceful(GameTestHelper helper) {
		var level = helper.getLevel();
		var server = level.getServer();
		var previous = level.getDifficulty();
		var connection = TestUtil.connect(helper);
		try {
			TestUtil.withMasters(helper, () -> {
				try (Scene scene = new Scene(helper, "dry_wind", 30, 2, connection.player(), null)) {
					scene.exposeStageTwoToFlaws();
					var pos = scene.crucible.getBlockPos();
					CrucibleRiteService.setFlawRollForTest(level, pos, () -> 50);
					for (int x = -7; x <= 7; x++) {
						for (int z = -7; z <= 7; z++) {
							int distance = x * x + z * z;
							if (distance >= 25 && distance <= 49) helper.setBlock(CENTRE.offset(x, -1, z), Blocks.STONE);
						}
					}
					server.setDifficulty(net.minecraft.world.Difficulty.NORMAL, true);
					scene.startAndComplete();
					var attackers = level.getEntitiesOfClass(SensitiveMob.class, new AABB(pos).inflate(9),
						mob -> mob.entityTags().contains(RitualRisen.FLAW_TAG));
					helper.assertTrue(!attackers.isEmpty() && attackers.size() <= 2, "a distinct small group stays after the rite");
					for (var attacker : attackers) {
						helper.assertTrue(attacker.getTarget() == scene.owner, "only the leader is selected");
						helper.assertFalse(attacker.shouldDropExperience(), "the flaw group gives no experience");
						attacker.discard();
					}
					scene.assertUnchanged(1200);
					helper.assertTrue(scene.drops().isEmpty(), "successful spawn leaves gifts untouched");
					server.setDifficulty(net.minecraft.world.Difficulty.PEACEFUL, true);
					scene.startAndComplete();
					var drops = scene.drops();
					helper.assertValueEqual(drops.size(), 1, "when spawning is impossible, one recoverable gift is dropped");
					drops.forEach(ItemEntity::discard);
				}
			}, "dry_wind");
		} finally {
			server.setDifficulty(previous, true);
			connection.leave();
		}
		helper.succeed();
	}

	@GameTest
	public void crucibleFlawSpoilsOnlyTheOpalAndSplitsRoundedHalfPayment(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			try (Scene scene = new Scene(helper, "snake_tongue", 61, 1)) {
				var level = helper.getLevel();
				var master = TestUtil.id("snake_tongue");
				var registry = TestUtil.registry(helper);
				registry.setStage(master, 3);
				var first = TestUtil.id("adder_second_snake");
				registry.addTuning(master, first);
				var before = scene.entry();
				var named = new OpalData(OpalData.typeOfMaster(master), List.of(first), 40, Optional.of(Component.literal("Saved Opal")));
				helper.assertTrue(registry.changeOpal(master, before, Optional.of(named)), "the installed core has a name and stored charge");
				var stack = scene.crucible.getItem();
				stack.setDamageValue(17);
				var notches = Artifacts.notches(stack);
				var tuning = dev.veldar.rite.crucible.SecondTuning.find(master).orElseThrow();
				scene.prepareTuning(tuning, ItemStack.EMPTY);
				scene.setStabilizers(0);
				var payers = scene.addHelpers(1);
				ManaService.set(scene.owner, 3000);
				ManaService.set(payers.getLast(), 3000);
				CrucibleRiteService.setFlawRollForTest(level, scene.crucible.getBlockPos(), () -> 95);
				scene.clickTuning();
				helper.assertFalse(scene.inactive(), "the paid honing starts");
				scene.tick(CrucibleRiteService.DURATION_TICKS);
				helper.assertTrue(scene.inactive(), "the paid honing duration stays unchanged");
				helper.assertTrue(scene.entry().opal().isEmpty() && !stack.has(VeldarComponents.OPAL), "registry and stack both lose the core");
				helper.assertValueEqual(scene.entry().instance(), before.instance(), "the original issuance stays valid");
				helper.assertValueEqual(scene.entry().stage(), 3, "the stage is preserved");
				helper.assertValueEqual(stack.getDamageValue(), 17, "wear is preserved");
				helper.assertValueEqual(Artifacts.notches(stack), notches, "notches are preserved");
				helper.assertValueEqual(ManaService.centi(scene.owner), 2600, "the leader pays four of seven ether");
				helper.assertValueEqual(ManaService.centi(payers.getLast()), 2700, "the helper pays three of seven ether");
				helper.assertTrue(scene.pedestals.stream().allMatch(at -> at.getItem().getCount() == 1),
					"the spoiled core is the only lost resource besides ether");
				var drops = scene.drops();
				helper.assertValueEqual(drops.size(), 1, "one inert item is produced");
				var residue = drops.getFirst().getItem();
				helper.assertTrue(residue.is(VeldarItems.SPOILED_OPAL) && !residue.has(VeldarComponents.OPAL),
					"the residue cannot carry charge or upgrades");
				drops.getFirst().discard();
			}
		}, "snake_tongue");
		helper.succeed();
	}

	@GameTest
	public void crucibleFlawStainsGroundOnStageThree(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			try (Scene scene = new Scene(helper, "dry_wind", 60, 2)) {
				scene.prepareThirdRite(dev.veldar.ritual.Rituals.stage3(TestUtil.id("dry_wind")).orElseThrow());
				scene.setStabilizers(0);
				BlockPos floor = CENTRE.offset(2, -1, 1);
				helper.setBlock(floor, Blocks.GRASS_BLOCK);
				ManaService.set(scene.owner, 3000);
				CrucibleRiteService.setFlawRollForTest(helper.getLevel(), scene.crucible.getBlockPos(), () -> 67);
				scene.startAndComplete();
				helper.assertBlockPresent(VeldarBlocks.BLACKENED_EARTH, floor);
				helper.assertValueEqual(scene.entry().stage(), 2, "the rite does not promote while leaving a stain");
				helper.assertValueEqual(ManaService.centi(scene.owner), 1500, "stage III pays half of its thirty ether");
				helper.assertTrue(scene.pedestals.stream().allMatch(at -> at.getItem().getCount() == 1), "the stain consumes no gift");
			}
		}, "dry_wind");
		helper.succeed();
	}

	@GameTest
	public void crucibleFlawRiskRespectsFullStabilizersButLegacyHoningCanStillFail(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			var master = TestUtil.id("dry_wind");
			var tuning = dev.veldar.rite.crucible.SecondTuning.find(master).orElseThrow();
			var registry = TestUtil.registry(helper);
			for (boolean legacy : List.of(false, true)) {
				try (Scene scene = new Scene(helper, "dry_wind", 61, 1)) {
					registry.setStage(master, 3);
					var calls = new AtomicInteger();
					CrucibleRiteService.setFlawRollForTest(helper.getLevel(), scene.crucible.getBlockPos(), () -> {
						calls.incrementAndGet();
						return 0;
					});
					if (legacy) {
						scene.useLegacyTuningPedestals();
						var gifts = List.of(new ItemStack(CrystalKind.JACINTH.shard(), 6),
							new ItemStack(VeldarItems.VELADIUM_INGOT), new ItemStack(VeldarItems.SENSITIVE_THREAD, 4));
						for (int i = 0; i < gifts.size(); i++) {
							CrucibleTestUtil.loadLegacyStack(scene.pedestals.get(i), TestUtil.regs(helper), gifts.get(i));
						}
					} else {
						scene.prepareTuning(tuning, ItemStack.EMPTY);
					}
					ManaService.set(scene.owner, 3000);
					scene.clickTuning();
					helper.assertFalse(scene.inactive(), "both layouts can start the honing");
					scene.tick(CrucibleRiteService.DURATION_TICKS);
					helper.assertValueEqual(calls.get(), legacy ? 1 : 0, "only the layout below the risk threshold rolls");
					helper.assertValueEqual(scene.entry().tuning().contains(tuning.tuning()), !legacy,
						"the stabilized rite completes, the forced legacy flaw interrupts");
					helper.assertValueEqual(ManaService.centi(scene.owner), legacy ? 2300 : 1700,
						"the legacy flaw pays seven ether and the stable rite pays thirteen");
					scene.drops().forEach(ItemEntity::discard);
				}
			}
		}, "dry_wind");
		helper.succeed();
	}

	@GameTest
	public void repairFullyRestoresOriginalWithoutAlteringItsComponents(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			try (Scene scene = new Scene(helper, "snake_tongue", 0, 1)) {
				var master = TestUtil.id("snake_tongue");
				var registry = TestUtil.registry(helper);
				registry.setStage(master, 3);
				var tuning = TestUtil.id("adder_second_snake");
				registry.addTuning(master, tuning);
				var core = new OpalData(OpalData.typeOfMaster(master), List.of(tuning), 40,
					Optional.of(Component.literal("Family Opal")));
				helper.assertTrue(registry.changeOpal(master, scene.entry(), Optional.of(core)), "install named Opal");
				var ally = scene.addHelpers(1).getLast();
				ItemStack stack = scene.crucible.getItem();
				dev.veldar.access.Reconciler.reconcile(stack, scene.owner, registry);
				var entry = scene.entry();
				stack.set(DataComponents.CUSTOM_NAME, Component.literal("Named bow"));
				stack.set(DataComponents.LORE, new net.minecraft.world.item.component.ItemLore(List.of(Component.literal("Old story"))));
				Artifacts.addNotch(stack, new dev.veldar.artifact.Notch("repair_fixture", List.of(), 0, Optional.empty(), true));
				stack.setDamageValue(237);
				var repaired = stack.copy();
				repaired.setDamageValue(0);
				ManaService.set(scene.owner, 800);
				ManaService.set(ally, 1800);
				scene.prepareRepair();
				scene.setStabilizers(0);
				var flawRolls = new AtomicInteger();
				CrucibleRiteService.setFlawRollForTest(helper.getLevel(), scene.crucible.getBlockPos(), flawRolls::getAndIncrement);

				CrucibleTestUtil.click(helper, ally, CENTRE);
				helper.assertTrue(scene.inactive(), "granted access does not permit repair");
				helper.assertValueEqual(ManaService.centi(ally), 1800, "granted user pays nothing");
				scene.clickTuning();
				helper.assertValueEqual(scene.state().claims().size(), 13, "repair claims the centre and the twelve pedestals");
				helper.assertValueEqual(ManaService.centi(scene.owner), 800, "payment is deferred");
				scene.tick(CrucibleRiteService.DURATION_TICKS * 2);
				helper.assertTrue(scene.inactive(), "repair completes and releases claims");
				helper.assertTrue(scene.crucible.getItem() == stack && ItemStack.matches(stack, repaired),
					"only damage changes on the original stack");
				helper.assertTrue(ItemStack.matches(CrucibleTestUtil.freshCrucible(helper, scene.crucible).getItem(), repaired),
					"the repaired stack and its components survive storage and reload");
				helper.assertValueEqual(scene.entry(), entry, "registry preserves the original, stage, charge and tuning");
				helper.assertValueEqual(flawRolls.get(), 0, "repair cannot spoil an Opal");
				helper.assertValueEqual(ManaService.centi(ally), 1800, "helper balance is untouched");
				helper.assertValueEqual(ManaService.centi(scene.owner), 0, "owner alone pays eight ether");
				helper.assertTrue(scene.pedestals.stream().allMatch(at -> at.getItem().isEmpty()), "both offerings are consumed exactly once");
				helper.assertValueEqual(scene.awards, 0, "repair grants no reserve");
			}
		}, "snake_tongue");
		helper.succeed();
	}

	@GameTest
	public void invalidOrInterruptedRepairLeavesWearAndResourcesIntact(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			try (Scene scene = new Scene(helper, "iron_heart", 0, 1)) {
				scene.prepareRepair();
				scene.clickTuning();
				scene.assertUnchanged(1800);
				ItemStack stack = scene.crucible.getItem();
				stack.setDamageValue(19);
				scene.setSidePedestals(false);
				scene.clickTuning();
				scene.assertUnchanged(1800);
				scene.setSidePedestals(true);
				var gift = scene.pedestals.getFirst();
				ItemStack oneIngot = gift.getItem().copy();
				CrucibleTestUtil.loadLegacyStack(gift, TestUtil.regs(helper), oneIngot.copyWithCount(2));
				scene.clickTuning();
				helper.assertTrue(scene.inactive(), "two ingots on one legacy pedestal cannot pay for repair");
				helper.assertValueEqual(gift.getItem().getCount(), 2, "invalid offering is untouched");
				CrucibleTestUtil.loadLegacyStack(gift, TestUtil.regs(helper), oneIngot);
				ManaService.set(scene.owner, 799);
				scene.clickTuning();
				scene.assertUnchanged(799);

				ManaService.set(scene.owner, 800);
				scene.clickTuning();
				helper.assertFalse(scene.inactive(), "the full ring and current balance are valid");
				ManaService.set(scene.owner, 799);
				scene.tick(CrucibleRiteService.DURATION_TICKS);
				scene.assertUnchanged(799);
				helper.assertValueEqual(stack.getDamageValue(), 19, "insufficient ether at completion retains all wear");

				ManaService.set(scene.owner, 800);
				scene.clickTuning();
				helper.assertFalse(scene.inactive(), "repair can be retried");
				helper.assertTrue(scene.crucible.recall(scene.owner, stack.copy()) == stack, "Recall transfers the original stack");
				scene.assertUnchanged(800);
				helper.assertTrue(scene.crucible.getItem().isEmpty(), "Recall leaves no copy on the crucible");
				helper.assertValueEqual(stack.getDamageValue(), 19, "Recall interruption retains all wear");
			}
		}, "iron_heart");
		helper.succeed();
	}

	private static void setCrouching(ServerPlayer player, boolean crouching) {
		player.connection.handlePlayerInput(new net.minecraft.network.protocol.game.ServerboundPlayerInputPacket(
			new net.minecraft.world.entity.player.Input(false, false, false, false, false, crouching, false)));
		player.setPose(crouching ? net.minecraft.world.entity.Pose.CROUCHING : net.minecraft.world.entity.Pose.STANDING);
		player.setShiftKeyDown(crouching);
	}

	private static boolean sceneClassIsContainer() {
		return net.minecraft.world.Container.class.isAssignableFrom(CrucibleBlockEntity.class)
			|| net.minecraft.world.Container.class.isAssignableFrom(PedestalBlockEntity.class);
	}

	private static final class Scene implements AutoCloseable {
		private final GameTestHelper helper;
		private final CrucibleBlockEntity crucible;
		private final List<PedestalBlockEntity> pedestals = new ArrayList<>(4);
		private final List<TestUtil.Connected> connections = new ArrayList<>();
		private final ServerPlayer owner;
		private final String master;
		private final BlockPos centre;
		private int awards;

		private Scene(GameTestHelper helper, String master, int reserve, int stackCount) {
			this(helper, master, reserve, stackCount, null, null, CENTRE);
		}

		private Scene(GameTestHelper helper, String master, int reserve, int stackCount, @org.jspecify.annotations.Nullable ServerPlayer existing,
				@org.jspecify.annotations.Nullable ItemStack existingStack) {
			this(helper, master, reserve, stackCount, existing, existingStack, CENTRE);
		}

		private Scene(GameTestHelper helper, String master, int reserve, int stackCount, @org.jspecify.annotations.Nullable ServerPlayer existing,
				@org.jspecify.annotations.Nullable ItemStack existingStack, BlockPos centre) {
			this.helper = helper;
			this.master = master;
			this.centre = centre;
			NameAndId ownerId = existing == null ? TestUtil.player() : existing.nameAndId();
			owner = existing != null ? existing : FakePlayer.get(helper.getLevel(), new com.mojang.authlib.GameProfile(ownerId.id(), ownerId.name()));
			owner.setGameMode(GameType.SURVIVAL);
			BlockPos absolute = helper.absolutePos(centre);
			owner.snapTo(absolute.getX() + 0.5, absolute.getY() + 1, absolute.getZ() + 0.5);
			helper.setBlock(centre, VeldarBlocks.CRUCIBLE);
			crucible = CrucibleTestUtil.crucible(helper, centre);
			// Existing scenarios isolate successful settlement or cancellation; flaw tests specify their own draw.
			CrucibleRiteService.setFlawRollForTest(helper.getLevel(), absolute, () -> 9999);
			crucible.takeItem(owner.getUUID(), true);
			ItemStack genuine = existingStack != null ? existingStack.copy() : TestUtil.master(helper, master, ownerId);
			helper.assertTrue(crucible.placeItem(helper.getLevel(), owner.getUUID(), genuine), "genuine centre stack");
			for (BlockPos offset : CrucibleLayout.LARGE.pedestals()) {
				helper.setBlock(centre.offset(offset), VeldarBlocks.PEDESTAL);
				CrucibleTestUtil.pedestal(helper, centre.offset(offset)).takeItem();
			}
			setStabilizers(4);
			for (BlockPos offset : CrucibleLayout.SMALL.pedestals()) {
				helper.setBlock(centre.offset(offset), VeldarBlocks.PEDESTAL);
				CrucibleTestUtil.pedestal(helper, centre.offset(offset)).takeItem();
			}
			for (Direction direction : List.of(Direction.NORTH, Direction.EAST, Direction.SOUTH, Direction.WEST)) {
				BlockPos relative = centre.relative(direction, 3);
				PedestalBlockEntity pedestal = CrucibleTestUtil.pedestal(helper, relative);
				owner.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.IRON_INGOT, stackCount));
				helper.assertTrue(CrucibleTestUtil.click(helper, owner, relative).consumesAction(), "initial offering placed by hand");
				helper.assertValueEqual(owner.getMainHandItem().getCount(), stackCount - 1, "the hand spends exactly one");
				pedestals.add(pedestal);
			}
			owner.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
			owner.setAttached(dev.veldar.data.VeldarAttachments.MANA_GROWTH, reserve30Growth());
			ManaService.set(owner, 1800);
			CrucibleRiteRules.bindReserveForTest(player -> player.getUUID().equals(owner.getUUID()) ? reserve : 100);
			CrucibleRiteCatalog.bindForTest(id -> id.equals(TestUtil.id(master)) ? Optional.of(definition(id)) : Optional.empty());
			CrucibleRiteReserve.bindForTest(new CrucibleRiteReserve.Source() {
				@Override
				public boolean canAward(ServerPlayer player, UUID instance) {
					return true;
				}

				@Override
				public void award(ServerPlayer player, UUID instance) {
					awards++;
					ManaService.reserveChanged(player);
				}
			});
		}

		private void exposeStageTwoToFlaws() {
			setStabilizers(0);
			var gifts = pedestals.stream().map(PedestalBlockEntity::takeItem).toList();
			pedestals.clear();
			var offsets = CrucibleLayout.LARGE.pedestals();
			for (int i = 0; i < gifts.size(); i++) {
				var pedestal = CrucibleTestUtil.pedestal(helper, centre.offset(offsets.get(i)));
				helper.assertTrue(pedestal.placeItem(gifts.get(i)), "the four gifts have no opposite pairs");
				pedestals.add(pedestal);
			}
		}

		private List<ItemEntity> drops() {
			return helper.getLevel().getEntitiesOfClass(ItemEntity.class, new AABB(crucible.getBlockPos()).inflate(6));
		}

		private void setStabilizers(int count) {
			var corners = CrucibleLayout.LARGE.corners();
			for (int i = 0; i < corners.size(); i++) {
				helper.setBlock(centre.offset(corners.get(i)), i < count ? VeldarBlocks.CRUCIBLE_STABILIZER : Blocks.AIR);
			}
		}

		private void setSidePedestals(boolean present) {
			BlockPos last = centre.offset(CrucibleLayout.LARGE.pedestals().getLast());
			if (!present) {
				helper.assertTrue(CrucibleTestUtil.pedestal(helper, last).getItem().isEmpty(), "fixture leaves the last flank free");
				for (BlockPos offset : CrucibleLayout.LEGACY_LARGE.pedestals()) helper.setBlock(centre.offset(offset), VeldarBlocks.PEDESTAL);
			}
			helper.setBlock(last, present ? VeldarBlocks.PEDESTAL : Blocks.AIR);
		}

		private static CrucibleRiteCatalog.Definition definition(net.minecraft.resources.Identifier id) {
			List<CrucibleRiteCatalog.Offering> offerings = new ArrayList<>(4);
			for (int i = 0; i < 4; i++) offerings.add(new CrucibleRiteCatalog.Offering(1,
				(stack, ownerName) -> stack.is(Items.IRON_INGOT)));
			return new CrucibleRiteCatalog.Definition(id, 30, 12, offerings);
		}

		private static dev.veldar.data.ManaGrowth reserve30Growth() {
			List<dev.veldar.mana.reserve.CampId> camps = new ArrayList<>(4);
			for (int i = 0; i < 4; i++) {
				camps.add(new dev.veldar.mana.reserve.CampId(net.minecraft.world.level.Level.OVERWORLD,
					new net.minecraft.world.level.ChunkPos(i, 0)));
			}
			return new dev.veldar.data.ManaGrowth(true, false, false, false, camps, false, List.of());
		}

		private void useShippedRite() {
			useShippedRite(ItemStack.EMPTY);
		}

		private void useShippedRite(ItemStack earnedMemory) {
			useShippedRite(dev.veldar.ritual.Rituals.stage2(TestUtil.id(master)).orElseThrow(), earnedMemory);
		}

		private void prepareThirdRite(dev.veldar.ritual.RitualStep step) {
			TestUtil.registry(helper).setStage(step.master(), 2);
			useShippedRite(step, ItemStack.EMPTY);
			ManaGrowth growth = reserve30Growth().with(2).with(3).withAnchor().withCredit(
				new dev.veldar.mana.reserve.ReserveCredit(CrucibleRiteReserve.STAGE_2.id(), entry().instance()));
			owner.setAttached(VeldarAttachments.MANA_GROWTH, growth);
			ManaService.reserveChanged(owner);
			CrucibleRiteRules.bindReserveForTest(player -> 60);
		}

		private void useShippedRite(dev.veldar.ritual.RitualStep step, ItemStack earnedMemory) {
			List<BlockPos> offsets = CrucibleLayout.LARGE.pedestals();
			for (BlockPos offset : offsets) CrucibleTestUtil.pedestal(helper, centre.offset(offset)).takeItem();
			pedestals.clear();
			int[] extraPositions = {0, 6, 2, 8, 3, 9, 5, 11};
			int extra = 0;
			for (int role = 0; role < step.requirements().size(); role++) {
				var requirement = step.requirements().get(role);
				ItemStack offering = role == 2 && !earnedMemory.isEmpty() ? earnedMemory : shippedStack(requirement);
				for (int unit = 0; unit < requirement.count(); unit++) {
					BlockPos relative = centre.offset(offsets.get(unit == 0 ? 1 + 3 * role : extraPositions[extra++]));
					PedestalBlockEntity pedestal = CrucibleTestUtil.pedestal(helper, relative);
					owner.setItemInHand(InteractionHand.MAIN_HAND, offering);
					helper.assertTrue(CrucibleTestUtil.click(helper, owner, relative).consumesAction(), "shipped offering placed by hand");
					helper.assertValueEqual(pedestal.getItem().getCount(), 1, "one physical offering occupies this pedestal");
					pedestals.add(pedestal);
				}
				helper.assertTrue(owner.getMainHandItem().isEmpty(), "each required item occupies a separate pedestal");
			}
			owner.setAttached(dev.veldar.data.VeldarAttachments.MANA_GROWTH, reserve30Growth());
			CrucibleRiteCatalog.resetForTest();
			CrucibleRiteReserve.resetForTest();
			CrucibleRiteRules.resetReserveForTest();
			ManaService.set(owner, 3000);
			crucible.setStock(owner.getUUID(), CrucibleTestUtil.legacyDryWindStock());
		}

		private void assertStock(List<ItemStack> expected) {
			List<ItemStack> actual = crucible.getStock(owner.getUUID());
			helper.assertValueEqual(actual.size(), expected.size(), Component.literal("number of personal stock stacks"));
			for (int i = 0; i < expected.size(); i++) {
				helper.assertTrue(ItemStack.matches(actual.get(i), expected.get(i)), "exact personal stock stack " + i);
			}
		}

		private ItemStack shippedStack(dev.veldar.ritual.RitualRequirement requirement) {
			ItemStack stack = requirement.poison()
				? net.minecraft.world.item.alchemy.PotionContents.createItemStack(Items.TIPPED_ARROW,
					net.minecraft.world.item.alchemy.Potions.POISON)
				: new ItemStack(BuiltInRegistries.ITEM.get(requirement.item()).orElseThrow().value());
			if (requirement.weakness()) {
				stack = net.minecraft.world.item.alchemy.PotionContents.createItemStack(Items.SPLASH_POTION,
					net.minecraft.world.item.alchemy.Potions.WEAKNESS);
			}
			if (requirement.ominous()) {
				stack = net.minecraft.world.entity.raid.Raid.getOminousBannerInstance(owner.registryAccess()
					.lookupOrThrow(net.minecraft.core.registries.Registries.BANNER_PATTERN));
			}
			stack.setCount(requirement.count());
			if (requirement.signedByOwner()) {
				stack.set(DataComponents.WRITTEN_BOOK_CONTENT, new net.minecraft.world.item.component.WrittenBookContent(
					net.minecraft.server.network.Filterable.passThrough("Рука"), owner.getGameProfile().name(), 0, List.of(), true));
			}
			return stack;
		}

		private List<ServerPlayer> addHelpers(int count) {
			List<ServerPlayer> result = new ArrayList<>();
			result.add(owner);
			for (int i = 0; i < Math.max(1, count); i++) {
				TestUtil.Connected connected = TestUtil.connect(helper);
				connections.add(connected);
				ServerPlayer player = connected.player();
				player.snapTo(owner.getX() + 1 + i, owner.getY(), owner.getZ());
				setCrouching(player, count > 0);
				player.setAttached(dev.veldar.data.VeldarAttachments.MANA_GROWTH, reserve30Growth());
				ManaService.set(player, 1800);
				TestUtil.registry(helper).allow(TestUtil.id(master), dev.veldar.artifact.Grant.of(player));
				result.add(player);
			}
			return result;
		}

		private void useLegacyTuningPedestals() {
			for (var pedestal : pedestals) pedestal.takeItem();
			pedestals.clear();
			for (BlockPos offset : CrucibleLayout.SMALL.pedestals()) {
				pedestals.add(CrucibleTestUtil.pedestal(helper, centre.offset(offset)));
			}
		}

		private void prepareFirstTuning(CrucibleRiteService.TuningOffering recipe) {
			setCrouching(owner, false);
			for (var pedestal : pedestals) pedestal.takeItem();
			pedestals.clear();
			var offsets = CrucibleLayout.LARGE.pedestals();
			BlockPos gift = centre.offset(offsets.getFirst());
			owner.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(recipe.offering()));
			helper.assertTrue(CrucibleTestUtil.click(helper, owner, gift).consumesAction(), "place the first tuning gift");
			if (recipe.crystal() == null) return;
			int count = recipe.pattern().get(Direction.NORTH).count();
			for (int i = 1; i <= count; i++) {
				owner.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(recipe.crystal().shard()));
				helper.assertTrue(CrucibleTestUtil.click(helper, owner, centre.offset(offsets.get(i))).consumesAction(),
					"place one shard for the first tuning");
			}
		}

		private void prepareTuning(CrucibleRiteCatalog.Definition definition, ItemStack selector) {
			setCrouching(owner, false);
			for (var pedestal : pedestals) pedestal.takeItem();
			pedestals.clear();
			var offsets = CrucibleLayout.LARGE.pedestals();
			int next = 0;
			for (Direction direction : List.of(Direction.NORTH, Direction.EAST, Direction.SOUTH, Direction.WEST)) {
				var cost = definition.offerings().get(direction);
				if (cost == null) continue;
				Item item = switch (direction) {
					case NORTH -> dev.veldar.rite.crucible.SecondTuning.shard(definition.master()).shard();
					case EAST -> VeldarItems.VELADIUM_INGOT;
					case SOUTH -> VeldarItems.SENSITIVE_THREAD;
					case WEST -> selector.getItem();
					default -> throw new IllegalArgumentException(direction.name());
				};
				for (int i = 0; i < cost.count(); i++) {
					BlockPos relative = centre.offset(offsets.get(next++));
					owner.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(item));
					helper.assertTrue(CrucibleTestUtil.click(helper, owner, relative).consumesAction(), "place one physical tuning gift");
					pedestals.add(CrucibleTestUtil.pedestal(helper, relative));
				}
			}
			helper.assertValueEqual(pedestals.size(), selector.isEmpty() ? 11 : 12, "exact number of tuning gifts");
		}

		private void prepareRepair() {
			setCrouching(owner, false);
			for (var pedestal : pedestals) pedestal.takeItem();
			pedestals.clear();
			var offsets = CrucibleLayout.LARGE.pedestals();
			var offerings = List.of(VeldarItems.VELADIUM_INGOT, Items.DIAMOND);
			for (int i = 0; i < offerings.size(); i++) {
				var pos = centre.offset(offsets.get(i));
				owner.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(offerings.get(i)));
				helper.assertTrue(CrucibleTestUtil.click(helper, owner, pos).consumesAction(), "place one repair offering");
				pedestals.add(CrucibleTestUtil.pedestal(helper, pos));
			}
		}

		private void clickTuning() {
			owner.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
			setCrouching(owner, true);
			CrucibleTestUtil.click(helper, owner, centre);
		}

		private void buyTuning(CrucibleRiteCatalog.Definition definition, ItemStack selector) {
			String node = definition.tuning().toString();
			var before = dev.veldar.upgrade.Upgrades.additions(definition.master(), entry());
			var legacyStock = crucible.getStock(owner.getUUID());
			var step = dev.veldar.upgrade.Upgrades.table().tuning(definition.master(), definition.tuning()).orElseThrow();
			helper.assertFalse(entry().tuning().contains(definition.tuning()), node + " starts locked");
			ManaService.set(owner, 3000);
			clickTuning();
			helper.assertFalse(inactive(), node + " starts on the crucible");
			tick(CrucibleRiteService.DURATION_TICKS);
			helper.assertTrue(entry().tuning().contains(definition.tuning()), node + " purchased");
			helper.assertTrue(inactive(), node + " releases claims");
			int price = selector.isEmpty() ? 13 : 16;
			helper.assertValueEqual(ManaService.centi(owner), 3000 - 100 * price, Component.literal(node + " ether"));
			helper.assertTrue(pedestals.stream().allMatch(at -> at.getItem().isEmpty()), node + " consumes exactly the physical gifts");
			assertStock(legacyStock);
			var after = dev.veldar.upgrade.Upgrades.additions(definition.master(), entry());
			step.params().forEach((key, value) -> {
				helper.assertFalse(value.equals(before.params().get(key)), node + " parameter was gated");
				helper.assertValueEqual(after.params().get(key), value, Component.literal(node + " parameter enabled"));
			});
			for (var grant : step.adds()) {
				helper.assertFalse(before.grants().contains(grant), node + " power was gated");
				helper.assertTrue(after.grants().contains(grant), node + " power enabled");
			}
			prepareTuning(definition, selector);
			ManaService.set(owner, 3000);
			clickTuning();
			helper.assertTrue(inactive(), node + " cannot be purchased twice");
			helper.assertValueEqual(ManaService.centi(owner), 3000, Component.literal(node + " repeat costs nothing"));
		}

		private void startAndComplete() {
			helper.assertTrue(CrucibleRiteService.start(owner, crucible), "rite starts");
			tick(crucible.getSmallAnimation().duration());
			helper.assertTrue(inactive(), "rite completed and released claims");
		}

		private void tick(int count) {
			for (int i = 0; i < count && !inactive(); i++) CrucibleRiteService.tick(crucible);
		}

		private CrucibleRiteService.DebugState state() {
			return CrucibleRiteService.state(helper.getLevel(), helper.absolutePos(centre)).orElseThrow();
		}

		private boolean inactive() {
			return CrucibleRiteService.state(helper.getLevel(), helper.absolutePos(centre)).isEmpty();
		}

		private MasterEntry entry() {
			return TestUtil.registry(helper).entry(TestUtil.id(master));
		}

		private void assertUnchanged(int ownerCenti) {
			helper.assertTrue(inactive(), "rite is inactive");
			helper.assertValueEqual(ManaService.centi(owner), ownerCenti, Component.literal("owner balance"));
			helper.assertValueEqual(entry().stage(), 1, Component.literal("stage unchanged"));
			helper.assertValueEqual(awards, 0, Component.literal("no reserve award"));
			for (PedestalBlockEntity pedestal : pedestals) {
				if (!pedestal.isRemoved()) helper.assertTrue(pedestal.getItem().getCount() == 1, "offerings remain");
			}
		}

		@Override
		public void close() {
			CrucibleRiteService.abort(helper.getLevel(), helper.absolutePos(centre));
			CrucibleRiteService.setFlawRollForTest(helper.getLevel(), helper.absolutePos(centre), null);
			CrucibleRiteCatalog.resetForTest();
			CrucibleRiteReserve.resetForTest();
			CrucibleRiteRules.resetReserveForTest();
			connections.forEach(TestUtil.Connected::leave);
			owner.getInventory().clearContent();
		}
	}
}
