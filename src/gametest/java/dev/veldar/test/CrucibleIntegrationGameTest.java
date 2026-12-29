package dev.veldar.test;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.players.NameAndId;
import net.minecraft.util.ProblemReporter;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.CraftingInput;
import net.minecraft.world.item.crafting.CraftingRecipe;
import net.minecraft.world.item.crafting.RecipeHolder;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraft.world.level.storage.SavedDataStorage;
import net.minecraft.world.level.storage.TagValueInput;
import net.minecraft.world.level.storage.TagValueOutput;

import net.fabricmc.fabric.api.entity.FakePlayer;
import net.fabricmc.fabric.api.gametest.v1.GameTest;

import dev.veldar.artifact.ArtifactData;
import dev.veldar.artifact.ArtifactSchema;
import dev.veldar.artifact.Artifacts;
import dev.veldar.artifact.Grant;
import dev.veldar.artifact.VeldarSeason;
import dev.veldar.crucible.CrucibleBlockEntity;
import dev.veldar.crucible.CrucibleLayout;
import dev.veldar.crucible.PedestalBlockEntity;
import dev.veldar.data.MasterEntry;
import dev.veldar.data.MasterRegistry;
import dev.veldar.crystal.CrystalKind;
import dev.veldar.item.VeldarBlocks;
import dev.veldar.item.VeldarItems;
import dev.veldar.master.MasterItems;
import dev.veldar.rite.crucible.CrucibleRiteService;
import dev.veldar.rite.crucible.SmallCrucibleRites;
import dev.veldar.upgrade.UpgradeAdditions;
import dev.veldar.upgrade.UpgradeTable;

public final class CrucibleIntegrationGameTest {
	private static final BlockPos CENTRE = new BlockPos(5, 1, 5);
	private static final Identifier MASTER = TestUtil.id("dry_wind");

	@GameTest
	public void pedestalTuningSpendsOnlyACompleteOfferingFromTheOwner(GameTestHelper helper) {
		BlockPos north = CENTRE.north(2);
		BlockPos east = CENTRE.east(2);
		BlockPos south = CENTRE.south(2);
		helper.setBlock(CENTRE, VeldarBlocks.CRUCIBLE);
		for (BlockPos at : List.of(north, east, south, CENTRE.south(3))) helper.setBlock(at, VeldarBlocks.PEDESTAL);
		FakePlayer owner = TestUtil.fakePlayer(helper, GameType.SURVIVAL);
		FakePlayer visitor = TestUtil.fakePlayer(helper, GameType.SURVIVAL);
		CrucibleBlockEntity crucible = CrucibleTestUtil.crucible(helper, CENTRE);
		PedestalBlockEntity northern = CrucibleTestUtil.pedestal(helper, north);
		PedestalBlockEntity eastern = CrucibleTestUtil.pedestal(helper, east);
		PedestalBlockEntity southern = CrucibleTestUtil.pedestal(helper, CENTRE.south(3));
		var gap = CrucibleTestUtil.pedestal(helper, south);
		TestUtil.withMasters(helper, () -> {
			ItemStack original = TestUtil.master(helper, "great_serpent", owner.nameAndId(), 2);
			var instance = Artifacts.data(original).instance();
			owner.setItemInHand(InteractionHand.MAIN_HAND, original);
			helper.assertTrue(CrucibleTestUtil.click(helper, owner, CENTRE).consumesAction(), "the owner places the original in the centre");
			CrucibleTestUtil.loadLegacyStack(eastern, TestUtil.regs(helper), new ItemStack(VeldarItems.VELADIUM_INGOT, 2));
			CrucibleTestUtil.loadLegacyStack(northern, TestUtil.regs(helper), new ItemStack(CrystalKind.SERPENTINE.shard(), 5));
			southern.placeItem(new ItemStack(Items.EMERALD));
			crucible.setStock(owner.getUUID(), List.of(new ItemStack(CrystalKind.SERPENTINE.shard(), 10)));
			owner.setShiftKeyDown(true);
			visitor.setShiftKeyDown(true);
			helper.assertFalse(CrucibleTestUtil.click(helper, owner, CENTRE).consumesAction(), "five shards are refused despite the stocked crucible");
			helper.assertValueEqual(eastern.getItem().getCount(), 2, "the ingots remain after refusal");
			helper.assertValueEqual(northern.getItem().getCount(), 5, "the shards remain after refusal");
			CrucibleTestUtil.loadLegacyStack(northern, TestUtil.regs(helper), new ItemStack(CrystalKind.SERPENTINE.shard(), 12));
			helper.assertFalse(CrucibleTestUtil.click(helper, visitor, CENTRE).consumesAction(), "a visitor cannot install the tuning");
			helper.assertValueEqual(northern.getItem().getCount(), 12, "the visitor spends no shards");
			gap.placeItem(new ItemStack(Items.EMERALD));
			helper.assertFalse(CrucibleTestUtil.click(helper, owner, CENTRE).consumesAction(), "unused active positions must be empty");
			helper.assertTrue(gap.takeItem().is(Items.EMERALD), "a rejected extra is returned intact");
			CrucibleTestUtil.loadLegacyStack(gap, TestUtil.regs(helper), northern.takeItem());
			helper.assertFalse(CrucibleTestUtil.click(helper, owner, CENTRE).consumesAction(), "mirror is rejected");
			CrucibleTestUtil.loadLegacyStack(northern, TestUtil.regs(helper), eastern.takeItem());
			CrucibleTestUtil.loadLegacyStack(eastern, TestUtil.regs(helper), gap.takeItem());
			helper.assertFalse(CrucibleTestUtil.click(helper, owner, CENTRE).consumesAction(), "swapping the two ingredients cannot tune");
			CrucibleTestUtil.loadLegacyStack(gap, TestUtil.regs(helper), northern.takeItem());
			helper.assertTrue(CrucibleTestUtil.click(helper, owner, CENTRE).consumesAction(), "rotated offerings install Tunnel");
			helper.assertValueEqual(Artifacts.data(crucible.getItem()).instance(), instance, "the same original remains in the centre");
			helper.assertValueEqual(Artifacts.data(crucible.getItem()).upgrades(), List.of(TestUtil.id("tunnel")), "the tuning is on the original");
			helper.assertFalse(CrucibleTestUtil.click(helper, owner, CENTRE).consumesAction(), "the full leftover cost cannot buy the same tuning twice");
			helper.assertValueEqual(gap.getItem().getCount(), 1, "exactly one ingot was spent");
			helper.assertValueEqual(eastern.getItem().getCount(), 6, "exactly six shards were spent");
			helper.assertValueEqual(crucible.getStock(owner.getUUID()).getFirst().getCount(), 10, "the private stock was untouched");
			helper.assertTrue(southern.getItem().is(Items.EMERALD), "the unrelated pedestal was untouched");
		}, "great_serpent");
		helper.succeed();
	}

	@GameTest
	public void modernFirstTuningIgnoresMemoryOnTheOldContour(GameTestHelper helper) {
		helper.setBlock(CENTRE, VeldarBlocks.CRUCIBLE);
		var crucible = CrucibleTestUtil.crucible(helper, CENTRE);
		FakePlayer owner = TestUtil.fakePlayer(helper, GameType.SURVIVAL);
		TestUtil.withMasters(helper, () -> {
			ItemStack original = TestUtil.master(helper, "great_serpent", owner.nameAndId(), 3);
			helper.assertTrue(crucible.placeItem(helper.getLevel(), owner.getUUID(), original), "owned III master");
			var oldPosition = CENTRE.south(2);
			helper.setBlock(oldPosition, VeldarBlocks.PEDESTAL);
			var oldMemory = CrucibleTestUtil.pedestal(helper, oldPosition);
			helper.assertTrue(oldMemory.placeItem(new ItemStack(VeldarItems.CHIME)), "old contour still holds memory");

			var modern = CrucibleLayout.LARGE.pedestals().stream().map(offset -> {
				var relative = CENTRE.offset(offset);
				helper.setBlock(relative, VeldarBlocks.PEDESTAL);
				return CrucibleTestUtil.pedestal(helper, relative);
			}).toList();
			helper.assertTrue(modern.getFirst().placeItem(new ItemStack(VeldarItems.VELADIUM_INGOT)), "one alloy on the active contour");
			for (int i = 1; i <= 6; i++) {
				helper.assertTrue(modern.get(i).placeItem(new ItemStack(CrystalKind.SERPENTINE.shard())),
					"one of six physical shards on the active contour");
			}
			var extra = modern.get(7);
			helper.assertTrue(extra.placeItem(new ItemStack(VeldarItems.CHIME)), "an extra item on the active contour");
			owner.setShiftKeyDown(true);
			try {
				helper.assertFalse(CrucibleTestUtil.click(helper, owner, CENTRE).consumesAction(),
					"an extra gift on the active contour refuses first tuning");
				helper.assertTrue(extra.takeItem().is(VeldarItems.CHIME), "the refusal preserves the extra gift");
				helper.assertTrue(CrucibleTestUtil.click(helper, owner, CENTRE).consumesAction(),
					"memory on the inactive old contour does not select second tuning");
				helper.assertValueEqual(Artifacts.data(crucible.getItem()).upgrades(), List.of(TestUtil.id("tunnel")), "first tuning installed");
				helper.assertTrue(modern.stream().allMatch(at -> at.getItem().isEmpty()), "all seven active gifts paid");
				helper.assertTrue(oldMemory.getItem().is(VeldarItems.CHIME), "legacy memory remains untouched");
			} finally {
				owner.setShiftKeyDown(false);
			}
		}, "great_serpent");
		helper.succeed();
	}

	@GameTest
	public void wideDigTuningNeedsOneGiftAndWaitsForSharedPedestal(GameTestHelper helper) {
		// Share the gift alone. At distance two the neighbour's feather also fills a required gap.
		BlockPos east = CENTRE.east(3);
		BlockPos otherCentre = east.south(2);
		helper.setBlock(CENTRE, VeldarBlocks.CRUCIBLE);
		helper.setBlock(otherCentre, VeldarBlocks.CRUCIBLE);
		for (BlockPos at : List.of(east, otherCentre.west(2), otherCentre.east(2), otherCentre.south(2))) {
			helper.setBlock(at, VeldarBlocks.PEDESTAL);
		}
		FakePlayer owner = TestUtil.fakePlayer(helper, GameType.SURVIVAL);
		FakePlayer neighbour = TestUtil.fakePlayer(helper, GameType.SURVIVAL);
		CrucibleBlockEntity crucible = CrucibleTestUtil.crucible(helper, CENTRE);
		PedestalBlockEntity shared = CrucibleTestUtil.pedestal(helper, east);
		var stand = helper.absolutePos(otherCentre.south());
		neighbour.snapTo(stand.getX() + .5, stand.getY() + .5, stand.getZ() + .5);
		helper.assertTrue(shared.placeItem(new ItemStack(VeldarItems.WIDE_DIG_UPGRADE)), "the exact gift is on the east pedestal");
		CrucibleBlockEntity adjacent = CrucibleTestUtil.crucible(helper, otherCentre);
		helper.assertTrue(adjacent.placeOrdinaryItem(new ItemStack(Items.DIORITE)), "the adjacent crucible holds an ordinary primary");
		helper.assertTrue(CrucibleTestUtil.pedestal(helper, otherCentre.west(2)).placeItem(new ItemStack(Items.FEATHER)), "the first small rite input is placed");
		helper.assertTrue(CrucibleTestUtil.pedestal(helper, otherCentre.east(2)).placeItem(new ItemStack(Items.STICK)), "the second small rite input is placed");
		helper.assertTrue(CrucibleTestUtil.pedestal(helper, otherCentre.south(2)).placeItem(new ItemStack(Items.FLINT)), "the third small rite input is placed");
		helper.assertTrue(SmallCrucibleRites.start(neighbour, adjacent), "the small rite starts with the gift as an extra");

		helper.runAfterDelay(1, () -> TestUtil.withMasters(helper, () -> {
			ItemStack original = TestUtil.master(helper, "earth_rumble", owner.nameAndId(), 1);
			var instance = Artifacts.data(original).instance();
			owner.setItemInHand(InteractionHand.MAIN_HAND, original);
			helper.assertTrue(CrucibleTestUtil.click(helper, owner, CENTRE).consumesAction(), "the original is placed in the centre");
			helper.assertTrue(CrucibleRiteService.isClaimed(shared), "the gift pedestal is reserved by the adjacent rite");
			neighbour.setShiftKeyDown(true);
			owner.setShiftKeyDown(true);
			helper.assertFalse(CrucibleTestUtil.click(helper, owner, CENTRE).consumesAction(), "the complete gift is refused while reserved");
			helper.assertTrue(Artifacts.data(crucible.getItem()).upgrades().isEmpty(), "the blocked attempt does not tune the original");
			helper.assertTrue(shared.getItem().is(VeldarItems.WIDE_DIG_UPGRADE) && shared.getItem().getCount() == 1,
				"the blocked attempt keeps the gift");

			helper.assertTrue(CrucibleTestUtil.click(helper, neighbour, otherCentre).consumesAction(), "the neighbour cancels the small rite");
			helper.assertFalse(CrucibleRiteService.isClaimed(shared), "cancellation releases the shared pedestal");
			helper.assertTrue(CrucibleTestUtil.click(helper, owner, CENTRE).consumesAction(), "the east gift alone installs Wide Dig after release");
			helper.assertTrue(shared.getItem().isEmpty(), "the gift is spent");
			helper.assertValueEqual(Artifacts.data(crucible.getItem()).instance(), instance, "the same original stays in the centre");
			helper.assertValueEqual(Artifacts.data(crucible.getItem()).upgrades(), List.of(TestUtil.id("wide_dig")), "the original has Wide Dig");
			helper.assertValueEqual(Artifacts.data(crucible.getItem()).stage(), 1, "the tuning preserves stage one");
			helper.succeed();
		}, "earth_rumble"));
	}

	@GameTest
	public void wideDigTuningAcceptsOneGiftOnAnExpandedFlank(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			helper.setBlock(CENTRE, VeldarBlocks.CRUCIBLE);
			for (BlockPos offset : CrucibleLayout.LARGE.pedestals()) {
				helper.setBlock(CENTRE.offset(offset), VeldarBlocks.PEDESTAL);
			}
			BlockPos flank = CENTRE.offset(-1, 0, -3);
			BlockPos last = CENTRE.offset(CrucibleLayout.LARGE.pedestals().getLast());
			helper.setBlock(last, Blocks.AIR);
			FakePlayer owner = TestUtil.fakePlayer(helper, GameType.SURVIVAL);
			var stand = helper.absolutePos(CENTRE.north());
			owner.snapTo(stand.getX() + .5, stand.getY(), stand.getZ() + .5);
			ItemStack original = TestUtil.master(helper, "earth_rumble", owner.nameAndId());
			var instance = Artifacts.data(original).instance();
			owner.setItemInHand(InteractionHand.MAIN_HAND, original);
			helper.assertTrue(CrucibleTestUtil.click(helper, owner, CENTRE).consumesAction(), "place the genuine shovel");
			owner.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(VeldarItems.WIDE_DIG_UPGRADE));
			helper.assertTrue(CrucibleTestUtil.click(helper, owner, flank).consumesAction(), "place the one upgrade on a flank");
			helper.assertTrue(owner.getMainHandItem().isEmpty(), "the gift left the owner's hand");
			owner.setShiftKeyDown(true);
			var crucible = CrucibleTestUtil.crucible(helper, CENTRE);
			CrucibleTestUtil.click(helper, owner, CENTRE);
			var before = Artifacts.data(crucible.getItem());
			helper.assertValueEqual(before.instance(), instance, "the incomplete contour keeps the original shovel");
			helper.assertTrue(before.upgrades().isEmpty(), "the incomplete contour cannot install Wide Dig");
			var offering = CrucibleTestUtil.pedestal(helper, flank);
			helper.assertTrue(ItemStack.matches(offering.getItem(), new ItemStack(VeldarItems.WIDE_DIG_UPGRADE)),
				"the incomplete contour preserves the gift");
			helper.setBlock(last, VeldarBlocks.PEDESTAL);
			helper.assertTrue(CrucibleTestUtil.click(helper, owner, CENTRE).consumesAction(), "the completed contour accepts one flank gift");
			var tuned = Artifacts.data(crucible.getItem());
			helper.assertValueEqual(tuned.instance(), instance, "the original shovel is tuned in place");
			helper.assertValueEqual(tuned.upgrades(), List.of(TestUtil.id("wide_dig")), "Wide Dig is applied exactly once");
			helper.assertTrue(offering.getItem().isEmpty(), "exactly one gift was spent");
			owner.setShiftKeyDown(false);
		}, "earth_rumble");
		helper.succeed();
	}

	@GameTest(maxTicks = 600)
	public void chunkUnloadReloadsAllPersistentContents(GameTestHelper helper) {
		ServerLevel level = helper.getLevel();
		BlockPos centre = ObeliskTestUtil.far(23);
		BlockPos pedestalPos = centre.north(2);
		ChunkPos chunk = ChunkPos.containing(centre);
		helper.assertFalse(level.hasChunkAt(centre), "the isolated chunk starts unloaded");
		level.getChunk(chunk.x(), chunk.z());
		level.setChunkForced(chunk.x(), chunk.z(), true);
		level.setBlock(centre, net.minecraft.world.level.block.Blocks.AIR.defaultBlockState(), 3);
		level.setBlock(pedestalPos, net.minecraft.world.level.block.Blocks.AIR.defaultBlockState(), 3);
		level.setBlock(centre, VeldarBlocks.CRUCIBLE.defaultBlockState(), 3);
		level.setBlock(pedestalPos, VeldarBlocks.PEDESTAL.defaultBlockState(), 3);
		CrucibleBlockEntity original = (CrucibleBlockEntity) level.getBlockEntity(centre);
		PedestalBlockEntity originalPedestal = (PedestalBlockEntity) level.getBlockEntity(pedestalPos);
		NameAndId owner = TestUtil.player();
		UUID other = UUID.randomUUID();
		ItemStack stock = new ItemStack(Items.DIAMOND, 3);
		stock.set(net.minecraft.core.component.DataComponents.CUSTOM_NAME, Component.literal("persistent stock"));
		original.setStock(owner.id(), List.of(stock));
		original.setStock(other, List.of(new ItemStack(Items.EMERALD, 2)));
		originalPedestal.placeItem(new ItemStack(Items.IRON_INGOT));
		TestUtil.withMasters(helper, () -> {
			ItemStack genuine = TestUtil.master(helper, "dry_wind", owner);
			helper.assertTrue(original.placeItem(level, owner.id(), genuine), "the genuine centre item is stored");
		}, "dry_wind");
		CompoundTag savedCrucible = original.saveWithFullMetadata(TestUtil.regs(helper));
		CompoundTag savedPedestal = originalPedestal.saveWithFullMetadata(TestUtil.regs(helper));
		level.getChunkSource().save(true);
		level.setChunkForced(chunk.x(), chunk.z(), false);
		boolean[] done = {false};
		helper.onEachTick(() -> {
			if (done[0] || level.getChunkSource().getChunkNow(chunk.x(), chunk.z()) != null
				|| !original.isRemoved() || !originalPedestal.isRemoved()) return;
			try {
				level.getChunk(chunk.x(), chunk.z());
				level.setChunkForced(chunk.x(), chunk.z(), true);
				BlockEntity loadedEntity = level.getBlockEntity(centre);
				BlockEntity loadedPedestalEntity = level.getBlockEntity(pedestalPos);
				helper.assertTrue(loadedEntity instanceof CrucibleBlockEntity loaded && loaded != original,
					"the chunk read creates a new crucible object");
				helper.assertTrue(loadedPedestalEntity instanceof PedestalBlockEntity loadedPedestal && loadedPedestal != originalPedestal,
					"the chunk read creates a new pedestal object");
				CrucibleBlockEntity loaded = (CrucibleBlockEntity) loadedEntity;
				PedestalBlockEntity loadedPedestal = (PedestalBlockEntity) loadedPedestalEntity;
				helper.assertValueEqual(loaded.saveWithFullMetadata(TestUtil.regs(helper)), savedCrucible,
					Component.literal("centre item and both UUID stocks survive a real chunk reload"));
				helper.assertValueEqual(loadedPedestal.saveWithFullMetadata(TestUtil.regs(helper)), savedPedestal,
					Component.literal("pedestal item survives a real chunk reload"));
				helper.assertTrue(ItemStack.matches(stock, loaded.getStock(owner.id()).getFirst()), "owner stock components survive");
				helper.assertTrue(ItemStack.matches(new ItemStack(Items.EMERALD, 2), loaded.getStock(other).getFirst()),
					"the other UUID stock remains separate");
				level.setChunkForced(chunk.x(), chunk.z(), false);
				done[0] = true;
				helper.succeed();
			} catch (RuntimeException | Error error) {
				level.setChunkForced(chunk.x(), chunk.z(), false);
				done[0] = true;
				throw error;
			}
		});
		helper.runAtTickTime(595, () -> {
			if (!done[0]) {
				level.setChunkForced(chunk.x(), chunk.z(), false);
				helper.fail("the isolated chunk did not unload and reload");
			}
		});
	}

	@GameTest(maxTicks = 600)
	public void activeRiteChunkUnloadHasNoResumeHiddenOrDuplicatedItems(GameTestHelper helper) {
		ServerLevel level = helper.getLevel();
		BlockPos far = ObeliskTestUtil.far(71);
		ChunkPos chunk = ChunkPos.containing(far);
		BlockPos centre = new BlockPos(chunk.getMinBlockX() + 8, far.getY(), chunk.getMinBlockZ() + 8);
		level.getChunk(chunk.x(), chunk.z());
		level.setChunkForced(chunk.x(), chunk.z(), true);
		level.setBlock(centre, net.minecraft.world.level.block.Blocks.AIR.defaultBlockState(), 3);
		level.setBlock(centre, VeldarBlocks.CRUCIBLE.defaultBlockState(), 3);
		CrucibleBlockEntity original = (CrucibleBlockEntity) level.getBlockEntity(centre);
		NameAndId ownerId = TestUtil.player();
		FakePlayer owner = FakePlayer.get(level, new com.mojang.authlib.GameProfile(ownerId.id(), ownerId.name()));
		owner.setGameMode(GameType.SURVIVAL);
		owner.snapTo(centre.getX() + 0.5, centre.getY() + 1, centre.getZ() + 0.5);
		Identifier master = TestUtil.id("storm_petrel");
		MasterEntry previous = TestUtil.registry(helper).entry(master);
		ItemStack genuine = dev.veldar.master.MasterService.reissue(level.getServer(), TestUtil.def("storm_petrel"), ownerId).stack();
		helper.assertTrue(original.placeItem(level, ownerId.id(), genuine), "active rite centre stored");
		ItemStack centreBeforeUnload = original.getItem().copy();
		var step = dev.veldar.ritual.Rituals.stage2(master).orElseThrow();
		List<ItemStack> stock = CrucibleTestUtil.legacyDryWindStock();
		original.setStock(owner.getUUID(), stock);
		for (BlockPos offset : CrucibleLayout.LARGE.pedestals()) {
			BlockPos pos = centre.offset(offset);
			level.setBlock(pos, net.minecraft.world.level.block.Blocks.AIR.defaultBlockState(), 3);
			level.setBlock(pos, VeldarBlocks.PEDESTAL.defaultBlockState(), 3);
		}
		List<PedestalBlockEntity> originalPedestals = new java.util.ArrayList<>(4);
		var offeringPositions = CrucibleLayout.LARGE.pedestals();
		int slot = 0;
		for (var requirement : step.requirements()) {
			owner.setItemInHand(InteractionHand.MAIN_HAND, shippedStack(requirement, owner));
			for (int unit = 0; unit < requirement.count(); unit++) {
				BlockPos pos = centre.offset(offeringPositions.get(slot++));
				PedestalBlockEntity pedestal = (PedestalBlockEntity) level.getBlockEntity(pos);
				var hit = new net.minecraft.world.phys.BlockHitResult(net.minecraft.world.phys.Vec3.atCenterOf(pos),
					net.minecraft.core.Direction.UP, pos, false);
				helper.assertTrue(owner.gameMode.useItemOn(owner, level, owner.getMainHandItem(),
					InteractionHand.MAIN_HAND, hit).consumesAction(), "active rite offering placed by hand");
				helper.assertValueEqual(pedestal.getItem().getCount(), 1, "one item goes onto each pedestal");
				originalPedestals.add(pedestal);
			}
			helper.assertTrue(owner.getMainHandItem().isEmpty(), "all required offerings leave the hand exactly once");
		}
		level.getEntitiesOfClass(net.minecraft.world.entity.item.ItemEntity.class,
			new net.minecraft.world.phys.AABB(centre).inflate(8)).forEach(net.minecraft.world.entity.Entity::discard);
		owner.setAttached(dev.veldar.data.VeldarAttachments.MANA_GROWTH, reserve30Growth());
		dev.veldar.mana.ManaService.set(owner, 3000);
		helper.assertTrue(dev.veldar.rite.crucible.CrucibleRiteService.start(owner, original), "active rite starts in isolated chunk");
		for (int i = 0; i < 25; i++) dev.veldar.rite.crucible.CrucibleRiteService.tick(original);
		helper.assertTrue(originalPedestals.stream().allMatch(at -> at.getSmallAnimation() != null),
			"each occupied pedestal has a live transient projection before unload");
		CompoundTag savedCrucible = original.saveWithFullMetadata(TestUtil.regs(helper));
		List<CompoundTag> savedPedestals = originalPedestals.stream().map(p -> p.saveWithFullMetadata(TestUtil.regs(helper))).toList();
		level.getChunkSource().save(true);
		level.setChunkForced(chunk.x(), chunk.z(), false);
		boolean[] done = {false};
		Runnable cleanup = () -> {
			TestUtil.registry(helper).restore(master, previous);
			level.setChunkForced(chunk.x(), chunk.z(), false);
			owner.getInventory().clearContent();
			owner.removeAttached(dev.veldar.data.VeldarAttachments.MANA_GROWTH);
		};
		helper.onEachTick(() -> {
			if (done[0] || level.getChunkSource().getChunkNow(chunk.x(), chunk.z()) != null
				|| !original.isRemoved() || originalPedestals.stream().anyMatch(p -> !p.isRemoved())) return;
			try {
				helper.assertTrue(dev.veldar.rite.crucible.CrucibleRiteService.state(level, centre).isEmpty(),
					"unload clears rite state and all claims before reload");
				level.getChunk(chunk.x(), chunk.z());
				level.setChunkForced(chunk.x(), chunk.z(), true);
				CrucibleBlockEntity loaded = (CrucibleBlockEntity) level.getBlockEntity(centre);
				helper.assertTrue(loaded != original, "reload creates a fresh crucible");
				helper.assertTrue(loaded.getSmallAnimation() == null, "reload clears the centre projection");
				helper.assertValueEqual(loaded.saveWithFullMetadata(TestUtil.regs(helper)), savedCrucible,
					Component.literal("centre stack and shard stock survive exactly once"));
				helper.assertTrue(ItemStack.matches(centreBeforeUnload, loaded.getItemForRender()), "centre is visible after reload");
				for (int i = 0; i < originalPedestals.size(); i++) {
					PedestalBlockEntity loadedPedestal = (PedestalBlockEntity) level.getBlockEntity(centre.offset(offeringPositions.get(i)));
					helper.assertTrue(loadedPedestal != originalPedestals.get(i), "reload creates a fresh used pedestal");
					helper.assertValueEqual(loadedPedestal.saveWithFullMetadata(TestUtil.regs(helper)), savedPedestals.get(i),
						Component.literal("offering stack survives exactly once"));
					helper.assertTrue(loadedPedestal.getSmallAnimation() == null, "reload clears the offering projection");
					helper.assertTrue(ItemStack.matches(loadedPedestal.getItem(), loadedPedestal.getItemForRender()),
						"no hidden display state survives reload");
				}
				helper.assertTrue(dev.veldar.rite.crucible.CrucibleRiteService.state(level, centre).isEmpty(), "no rite resumes after reload");
				for (int i = 0; i < 320; i++) dev.veldar.rite.crucible.CrucibleRiteService.tick(loaded);
				helper.assertValueEqual(TestUtil.registry(helper).entry(master).stage(), 1, Component.literal("no resumed promotion"));
				helper.assertValueEqual(dev.veldar.mana.ManaService.centi(owner), 3000, Component.literal("no resumed payment"));
				List<ItemStack> loadedStock = loaded.getStock(owner.getUUID());
				helper.assertValueEqual(loadedStock.size(), stock.size(), Component.literal("no stock lost to unload"));
				for (int i = 0; i < stock.size(); i++) {
					helper.assertTrue(ItemStack.matches(loadedStock.get(i), stock.get(i)), "unload spends no shards");
				}
				helper.assertTrue(level.getEntitiesOfClass(net.minecraft.world.entity.item.ItemEntity.class,
					new net.minecraft.world.phys.AABB(centre).inflate(8)).isEmpty(), "unload and reload create no item entities");
				cleanup.run();
				done[0] = true;
				helper.succeed();
			} catch (RuntimeException | Error error) {
				cleanup.run();
				done[0] = true;
				throw error;
			}
		});
		helper.runAtTickTime(595, () -> {
			if (!done[0]) {
				cleanup.run();
				helper.fail("active rite chunk did not unload and reload");
			}
		});
	}

	@GameTest(maxTicks = 400, environment = "veldar-test:crucible_reload")
	public void realReloadKeepsContentsAndRecipe(GameTestHelper helper) {
		MinecraftServer server = helper.getLevel().getServer();
		helper.setBlock(CENTRE, VeldarBlocks.CRUCIBLE);
		BlockPos pedestalPos = CENTRE.north(2);
		helper.setBlock(pedestalPos, VeldarBlocks.PEDESTAL);
		CrucibleBlockEntity crucible = CrucibleTestUtil.crucible(helper, CENTRE);
		PedestalBlockEntity pedestal = CrucibleTestUtil.pedestal(helper, pedestalPos);
		NameAndId owner = TestUtil.player();
		UUID other = UUID.randomUUID();
		crucible.setStock(owner.id(), List.of(new ItemStack(Items.DIAMOND, 3)));
		crucible.setStock(other, List.of(new ItemStack(Items.EMERALD, 2)));
		pedestal.placeItem(new ItemStack(Items.IRON_INGOT));
		TestUtil.withMasters(helper, () -> {
			ItemStack genuine = TestUtil.master(helper, "dry_wind", owner);
			helper.assertTrue(crucible.placeItem(helper.getLevel(), owner.id(), genuine), "centre item stored before reload");
		}, "dry_wind");
		CompoundTag before = crucible.saveWithFullMetadata(TestUtil.regs(helper));
		CompoundTag pedestalBefore = pedestal.saveWithFullMetadata(TestUtil.regs(helper));
		Object oldResources = server.getRecipeManager();
		boolean[] accepted = {false};
		server.getCommands().performPrefixedCommand(server.createCommandSourceStack().withCallback((success, result) ->
			accepted[0] = success), "reload");
		boolean[] done = {false};
		helper.onEachTick(() -> {
			if (done[0] || server.getRecipeManager() == oldResources) return;
			try {
				helper.assertTrue(accepted[0], "real /reload accepted");
				CrucibleBlockEntity after = CrucibleTestUtil.crucible(helper, CENTRE);
				PedestalBlockEntity pedestalAfter = CrucibleTestUtil.pedestal(helper, pedestalPos);
				helper.assertValueEqual(after.saveWithFullMetadata(TestUtil.regs(helper)), before,
					Component.literal("/reload preserves centre item and both stocks"));
				helper.assertValueEqual(pedestalAfter.saveWithFullMetadata(TestUtil.regs(helper)), pedestalBefore,
					Component.literal("/reload preserves pedestal item"));
				assertRecipe(helper);
				done[0] = true;
				helper.succeed();
			} catch (RuntimeException | Error error) {
				done[0] = true;
				throw error;
			}
		});
		helper.runAtTickTime(395, () -> {
			if (!done[0]) helper.fail("real /reload did not publish new server resources");
		});
	}

	@GameTest
	public void legacy032StorageAndInventorySurviveFreshReads(GameTestHelper helper) throws Exception {
		MinecraftServer server = helper.getLevel().getServer();
		NameAndId owner = TestUtil.player();
		UUID instance = UUID.randomUUID();
		Identifier tuning = Identifier.parse("veldar-test:alpha");
		Identifier unknown = Identifier.parse("veldar-test:retired_0_3_2");
		MasterEntry entry = new MasterEntry(instance, Optional.of(Grant.of(owner)), List.of(), 2, 3, Set.of(tuning), 9, 1234L,
			Optional.empty());
		MasterEntry unknownEntry = new MasterEntry(UUID.randomUUID(), Optional.empty(), List.of(), 1, 1, Set.of(), 4, 55L,
			Optional.empty());
		UpgradeTable upgrades = UpgradeTestUtil.table(
			UpgradeTestUtil.stage(MASTER, 2, 10, UpgradeTestUtil.grant("thirst", "legacy-stage")),
			UpgradeTestUtil.tuning(MASTER, tuning.toString(), 2, 20, UpgradeTestUtil.grant("census", "legacy-tuning")));
		UpgradeAdditions expectedUpgrade = upgrades.additions(MASTER, entry);
		helper.assertValueEqual(expectedUpgrade.params().get("shared"), 20.0F, Component.literal("legacy fixture has a real upgrade result"));

		Path storagePath = server.getWorldPath(LevelResource.ROOT).resolve("data").resolve("crucible-032-" + UUID.randomUUID());
		try (SavedDataStorage storage = new SavedDataStorage(storagePath, server.getFixerUpper(), server.registryAccess())) {
			MasterRegistry legacy = storage.computeIfAbsent(MasterRegistry.TYPE);
			legacy.restore(MASTER, entry);
			legacy.restore(unknown, unknownEntry);
			storage.saveAndJoin();
		}
		try (SavedDataStorage reopened = new SavedDataStorage(storagePath, server.getFixerUpper(), server.registryAccess())) {
			MasterRegistry loaded = reopened.computeIfAbsent(MasterRegistry.TYPE);
			helper.assertValueEqual(loaded.entry(MASTER), entry, Component.literal("fresh 0.3.2-format storage read keeps peak and tuning"));
			helper.assertValueEqual(loaded.entry(unknown), unknownEntry, Component.literal("unknown master id survives fresh storage read"));
			helper.assertValueEqual(upgrades.additions(MASTER, loaded.entry(MASTER)), expectedUpgrade,
				Component.literal("freshly read legacy entry gives the same upgrade result"));
			reopened.saveAndJoin();
		}
		try (SavedDataStorage reread = new SavedDataStorage(storagePath, server.getFixerUpper(), server.registryAccess())) {
			MasterRegistry loadedAgain = reread.computeIfAbsent(MasterRegistry.TYPE);
			helper.assertValueEqual(loadedAgain.entry(MASTER), entry, Component.literal("re-saving preserves legacy master semantics"));
			helper.assertValueEqual(loadedAgain.entry(unknown), unknownEntry, Component.literal("re-saving preserves unknown id"));
			helper.assertValueEqual(upgrades.additions(MASTER, loadedAgain.entry(MASTER)), expectedUpgrade,
				Component.literal("re-saving preserves the upgrade result"));
		}

		ArtifactData artifactData = new ArtifactData(ArtifactSchema.CURRENT, instance, Optional.of(MASTER), 2, List.of(),
			Optional.of(Grant.of(owner)), List.of(), entry.revision(), VeldarSeason.CURRENT);
		ItemStack artifact = MasterItems.create(TestUtil.def("dry_wind"), server.registryAccess(), artifactData);
		FakePlayer legacyPlayer = TestUtil.fakePlayer(helper, GameType.SURVIVAL);
		legacyPlayer.getInventory().setItem(0, artifact);
		legacyPlayer.getInventory().setItem(1, new ItemStack(Items.DIAMOND, 7));
		TagValueOutput output = TagValueOutput.createWithContext(ProblemReporter.DISCARDING, TestUtil.regs(helper));
		legacyPlayer.saveWithoutId(output);
		FakePlayer loadedPlayer = TestUtil.fakePlayer(helper, GameType.SURVIVAL);
		loadedPlayer.load(TagValueInput.create(ProblemReporter.DISCARDING, TestUtil.regs(helper), output.buildResult()));
		TestUtil.assertSame(helper, artifact, loadedPlayer.getInventory().getItem(0), "legacy inventory artifact after fresh read");
		helper.assertTrue(ItemStack.matches(new ItemStack(Items.DIAMOND, 7), loadedPlayer.getInventory().getItem(1)),
			"neighbouring inventory stack survives");
		helper.assertValueEqual(Artifacts.data(loadedPlayer.getInventory().getItem(0)), artifactData,
			Component.literal("ArtifactData is unchanged before any crucible interaction"));
		legacyPlayer.getInventory().clearContent();
		loadedPlayer.getInventory().clearContent();
		helper.succeed();
	}

	private static dev.veldar.data.ManaGrowth reserve30Growth() {
		List<dev.veldar.mana.reserve.CampId> camps = new java.util.ArrayList<>(4);
		for (int i = 0; i < 4; i++) {
			camps.add(new dev.veldar.mana.reserve.CampId(
				net.minecraft.world.level.Level.OVERWORLD,
				new net.minecraft.world.level.ChunkPos(i, 0)));
		}
		return new dev.veldar.data.ManaGrowth(true, false, false, false, camps, false, List.of());
	}

	private static ItemStack shippedStack(dev.veldar.ritual.RitualRequirement requirement,
		net.minecraft.server.level.ServerPlayer owner) {
		ItemStack stack = requirement.poison()
			? net.minecraft.world.item.alchemy.PotionContents.createItemStack(
				Items.TIPPED_ARROW, net.minecraft.world.item.alchemy.Potions.POISON)
			: new ItemStack(net.minecraft.core.registries.BuiltInRegistries.ITEM
				.get(requirement.item()).orElseThrow().value());
		stack.setCount(requirement.count());
		if (requirement.signedByOwner()) {
			stack.set(net.minecraft.core.component.DataComponents.WRITTEN_BOOK_CONTENT,
				new net.minecraft.world.item.component.WrittenBookContent(
					net.minecraft.server.network.Filterable.passThrough("Рука"),
					owner.getGameProfile().name(), 0, List.of(), true));
		}
		return stack;
	}

	private static void assertRecipe(GameTestHelper helper) {
		ResourceKey<net.minecraft.world.item.crafting.Recipe<?>> key = ResourceKey.create(Registries.RECIPE, TestUtil.id("crucible"));
		RecipeHolder<?> holder = helper.getLevel().getServer().getRecipeManager().byKey(key).orElseThrow();
		CraftingRecipe recipe = (CraftingRecipe) holder.value();
		List<ItemStack> ingredients = new ArrayList<>(List.of(
			new ItemStack(VeldarItems.VELADIUM_INGOT), new ItemStack(VeldarItems.VELADIUM_INGOT),
			new ItemStack(VeldarItems.VELADIUM_INGOT), new ItemStack(VeldarItems.VELADIUM_INGOT),
			new ItemStack(Items.BLAST_FURNACE), new ItemStack(CrystalKind.JACINTH.shard()),
			new ItemStack(CrystalKind.AMBER.shard()), ItemStack.EMPTY, ItemStack.EMPTY));
		CraftingInput input = CraftingInput.of(3, 3, ingredients);
		helper.assertTrue(recipe.matches(input, helper.getLevel()), "reloaded recipe accepts the exact seven ingredients");
		helper.assertTrue(ItemStack.matches(recipe.assemble(input), new ItemStack(VeldarItems.CRUCIBLE)), "reloaded recipe produces one crucible");
		ingredients.set(6, ItemStack.EMPTY);
		helper.assertFalse(recipe.matches(CraftingInput.of(3, 3, ingredients), helper.getLevel()), "reloaded recipe rejects a missing shard");
		ingredients.set(6, new ItemStack(CrystalKind.AMBER.shard()));
		ingredients.set(7, new ItemStack(Items.DIRT));
		helper.assertFalse(recipe.matches(CraftingInput.of(3, 3, ingredients), helper.getLevel()), "reloaded recipe rejects an extra ingredient");
	}
}
