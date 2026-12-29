package dev.veldar.test;

import java.util.List;

import net.minecraft.commands.arguments.EntityAnchorArgument;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.ItemContainerContents;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.VoxelShape;

import net.fabricmc.fabric.api.entity.event.v1.ServerPlayerEvents;
import net.fabricmc.fabric.api.gametest.v1.GameTest;

import dev.veldar.accessory.Accessories;
import dev.veldar.accessory.AccessorySlots;
import dev.veldar.Veldar;
import dev.veldar.artifact.Artifacts;
import dev.veldar.crucible.CrucibleBlockEntity;
import dev.veldar.crucible.CrucibleItemStrike;
import dev.veldar.crucible.CrucibleLayout;
import dev.veldar.crucible.PedestalBlockEntity;
import dev.veldar.data.ManaGrowth;
import dev.veldar.data.VeldarAttachments;
import dev.veldar.item.Svetets;
import dev.veldar.item.VeldarBlocks;
import dev.veldar.item.VeldarItems;
import dev.veldar.mana.ManaService;
import dev.veldar.mana.reserve.CampId;
import dev.veldar.master.Masters;
import dev.veldar.rite.crucible.CrucibleRiteService;
import dev.veldar.rite.crucible.SmallCrucibleRites;

public class SmallCrucibleGameTest {
	private static final BlockPos CENTER = new BlockPos(5, 1, 5);
	private static final List<Direction> SIDES = List.of(Direction.NORTH, Direction.EAST, Direction.SOUTH, Direction.WEST);

	@GameTest
	public void centreRayHitsTheRecessAndRimAtTheirVisibleHeights(GameTestHelper helper) {
		CrucibleBlockEntity crucible = build(helper, CENTER);
		BlockPos pos = crucible.getBlockPos();
		var level = helper.getLevel();
		var state = crucible.getBlockState();
		Vec3 recess = Vec3.atBottomCenterOf(pos);
		Vec3 rim = recess.add(-7 / 16.0, 0, 0);
		for (VoxelShape shape : List.of(state.getShape(level, pos), state.getCollisionShape(level, pos))) {
			var recessHit = shape.clip(recess.add(0, 2, 0), recess, pos);
			var rimHit = shape.clip(rim.add(0, 2, 0), rim, pos);
			helper.assertTrue(recessHit != null && recessHit.getLocation().y == pos.getY() + 15 / 16.0,
				"the middle of the insert is one model unit below the rim");
			helper.assertTrue(rimHit != null && rimHit.getLocation().y == pos.getY() + 1,
				"the full-width rim reaches the top of the block");
		}
		helper.succeed();
	}

	@GameTest
	public void itemStrikeChecksReachViewOcclusionAndSlotRevision(GameTestHelper helper) {
		CrucibleBlockEntity crucible = build(helper, CENTER);
		BlockPos pos = crucible.getBlockPos();
		ServerLevel level = helper.getLevel();
		ServerPlayer player = player(helper);
		for (int offset = 0; offset <= 3; offset++) {
			level.setBlockAndUpdate(pos.south(offset).above(), Blocks.AIR.defaultBlockState());
		}
		putPrimary(helper, crucible, Items.COBBLED_DEEPSLATE);
		var revision = crucible.strikeRevision();
		Vec3 anchor = CrucibleItemStrike.anchor(crucible, level.getGameTime(), 0);
		Vec3 feet = anchor.add(0, -player.getEyeHeight(), 3);
		player.snapTo(feet.x, feet.y, feet.z + 5);
		player.lookAt(EntityAnchorArgument.Anchor.EYES, anchor);
		helper.assertFalse(CrucibleItemStrike.strike(player, pos, revision), "out of real interaction reach");

		player.snapTo(feet.x, feet.y, feet.z);
		player.lookAt(EntityAnchorArgument.Anchor.EYES, Vec3.atCenterOf(pos));
		helper.assertFalse(CrucibleItemStrike.strike(player, pos, revision), "casing reticle is outside the item's visible ray");
		player.lookAt(EntityAnchorArgument.Anchor.EYES, anchor);
		BlockPos wall = pos.south().above();
		level.setBlockAndUpdate(wall, Blocks.GLASS.defaultBlockState());
		helper.assertFalse(CrucibleItemStrike.strike(player, pos, revision), "glass occludes the displayed item");
		level.setBlockAndUpdate(wall, Blocks.AIR.defaultBlockState());

		PedestalBlockEntity offering = CrucibleTestUtil.pedestal(helper, CENTER.north(2));
		put(helper, offering, Items.AMETHYST_SHARD, 1);
		helper.assertTrue(SmallCrucibleRites.start(player, crucible), "start ritual");
		helper.assertFalse(CrucibleItemStrike.strike(player, pos, crucible.strikeRevision()), "a live claim locks the slot");
		ServerPlayerEvents.LEAVE.invoker().onLeave(player);
		helper.assertFalse(CrucibleItemStrike.strike(player, pos, revision), "pre-rite click is stale after cancellation");

		var idleRevision = crucible.strikeRevision();
		Item blankMaster = Masters.byId(Veldar.id("dry_wind")).orElseThrow().item();
		player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(blankMaster));
		helper.assertFalse(CrucibleItemStrike.strike(player, pos, idleRevision), "a held master that does not answer cannot attack");
		player.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
		helper.assertTrue(CrucibleItemStrike.strike(player, pos, idleRevision), "working strike above the block");
		helper.assertTrue(crucible.getItem().isEmpty() && level.getBlockState(pos).is(VeldarBlocks.CRUCIBLE), "slot empties and the casing remains");
		helper.assertFalse(CrucibleItemStrike.strike(player, pos, idleRevision), "duplicate packet cannot drop twice");
		putPrimary(helper, crucible, Items.COBBLED_DEEPSLATE);
		helper.assertFalse(CrucibleItemStrike.strike(player, pos, idleRevision), "a replacement has a new revision");
		helper.assertValueEqual(CrucibleTestUtil.countNearby(helper, CENTER, new ItemStack(Items.COBBLED_DEEPSLATE)), 1,
			Component.literal("exactly one original item dropped"));
		helper.succeed();
	}

	@GameTest(maxTicks = 400)
	public void realClicksAndDefaultDuration(GameTestHelper helper) {
		CrucibleBlockEntity crucible = build(helper, CENTER);
		PedestalBlockEntity north = CrucibleTestUtil.pedestal(helper, CENTER.north(2));
		ServerPlayer player = player(helper);
		ManaService.set(player, 1234);
		int etherBefore = ManaService.centi(player);

		player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.COBBLED_DEEPSLATE, 3));
		helper.assertTrue(CrucibleTestUtil.click(helper, player, CENTER).consumesAction(), "place the center by right click");
		helper.assertValueEqual(player.getMainHandItem().getCount(), 2, Component.literal("one primary leaves the hand"));
		CrucibleTestUtil.click(helper, player, CENTER);
		helper.assertTrue(crucible.getItem().getCount() == 1 && player.getMainHandItem().getCount() == 2,
			"repeated placement affects neither occupied slot nor held blocks");

		player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.AMETHYST_SHARD, 4));
		helper.assertTrue(CrucibleTestUtil.click(helper, player, CENTER.north(2)).consumesAction(), "place the offering by right click");
		helper.assertValueEqual(north.getItem().getCount(), 1, Component.literal("ordinary pedestal stores one item"));
		helper.assertValueEqual(player.getMainHandItem().getCount(), 3, Component.literal("ordinary pedestal only moves one item"));
		CrucibleTestUtil.click(helper, player, CENTER.north(2));
		helper.assertTrue(north.getItem().getCount() == 1 && player.getMainHandItem().getCount() == 3,
			"repeated offering click does not refill an ordinary slot");

		player.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
		player.setShiftKeyDown(true);
		helper.assertTrue(CrucibleTestUtil.click(helper, player, CENTER).consumesAction(), "crouch right click starts the rite");
		helper.assertTrue(CrucibleTestUtil.click(helper, player, CENTER).consumesAction(), "duplicate activation in the same tick is idempotent");
		player.setShiftKeyDown(false);
		helper.assertTrue(CrucibleRiteService.isClaimedBySmallRite(crucible), "shared center claim acquired");
		helper.assertTrue(crucible.getBlockState().getLightEmission() == 11 && north.getBlockState().getLightEmission() == 0,
			"activation lights the center before the offerings");
		helper.assertTrue(CrucibleRiteService.isClaimed(CrucibleTestUtil.pedestal(helper, CENTER.east(2))), "empty positions are claimed too");
		helper.assertFalse(CrucibleTestUtil.click(helper, player, CENTER.north(2)).consumesAction(), "claimed offering stays locked");
		helper.assertFalse(CrucibleTestUtil.click(helper, player, CENTER).consumesAction(), "claimed primary stays locked");

		helper.runAfterDelay(45, () -> {
			helper.assertTrue(north.getBlockState().getLightEmission() == 5
				&& CrucibleTestUtil.pedestal(helper, CENTER.east(2)).getBlockState().getLightEmission() == 0,
				"only participating pedestals light in the transfer phase");
		});
		helper.runAfterDelay(160, () -> {
			helper.assertTrue(crucible.getBlockState().getLightEmission() == 11 && north.getBlockState().getLightEmission() == 0,
				"absorbed offering goes dark before the center");
			helper.assertTrue(north.getItem().is(Items.AMETHYST_SHARD), "visually absorbed offering has not been consumed");
			helper.assertTrue(crucible.getItem().is(Items.COBBLED_DEEPSLATE), "output does not appear before commit");
			helper.assertValueEqual(crucible.getSmallAnimation().duration(), 200, Component.literal("default duration"));
			helper.assertTrue(crucible.getUpdateTag(TestUtil.regs(helper)).contains("small_animation"), "late tracking includes phase state");
		});
		helper.runAfterDelay(210, () -> {
			helper.assertTrue(ItemStack.matches(crucible.getItem(), new ItemStack(Items.POLISHED_DEEPSLATE)), "only the ordinary result is issued");
			helper.assertFalse(Artifacts.isArtifact(crucible.getItem()), "the result carries no artifact identity");
			helper.assertValueEqual(crucible.getBlockState().getLightEmission(), 0, Component.literal("success switches off the center"));
			helper.assertValueEqual(ManaService.centi(player), etherBefore, Component.literal("ordinary crafting makes no ether transaction"));
			helper.assertTrue(north.getItem().isEmpty(), "one offering consumed");
			helper.assertFalse(SmallCrucibleRites.start(player, crucible), "cannot repeat completion with the output");
			CrucibleRiteService.tick(crucible);
			helper.assertTrue(CrucibleTestUtil.click(helper, player, CENTER).consumesAction(), "take with an empty hand");
			helper.assertTrue(crucible.getItem().isEmpty() && player.getMainHandItem().is(Items.POLISHED_DEEPSLATE), "result moves to the player");
			player.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
			helper.assertFalse(CrucibleTestUtil.click(helper, player, CENTER.north(2)).consumesAction(), "empty pedestal cannot return an offering twice");
			helper.succeed();
		});
	}

	@GameTest(maxTicks = 180)
	public void unorderedTwoThreeAndFourOfferings(GameTestHelper helper) {
		CrucibleBlockEntity crucible = build(helper, CENTER);
		ServerPlayer player = player(helper);
		PedestalBlockEntity north = CrucibleTestUtil.pedestal(helper, CENTER.north(2));
		PedestalBlockEntity east = CrucibleTestUtil.pedestal(helper, CENTER.east(2));
		PedestalBlockEntity south = CrucibleTestUtil.pedestal(helper, CENTER.south(2));
		PedestalBlockEntity west = CrucibleTestUtil.pedestal(helper, CENTER.west(2));
		putPrimary(helper, crucible, Items.ANDESITE);
		put(helper, east, Items.STICK, 3);
		helper.assertFalse(SmallCrucibleRites.start(player, crucible), "two required sticks occupy two pedestals");
		put(helper, west, Items.STICK, 1);
		helper.assertTrue(SmallCrucibleRites.start(player, crucible), "two repeated ingredients match");
		helper.runAfterDelay(32, () -> {
			helper.assertTrue(ItemStack.matches(crucible.getItem(), new ItemStack(Items.POLISHED_ANDESITE, 2)), "configured output count and duration");
			helper.assertTrue(ItemStack.matches(east.getItem(), new ItemStack(Items.STICK, 2)), "legacy pedestal stack loses exactly one");
			helper.assertTrue(west.getItem().isEmpty(), "second stick was consumed");
			crucible.takeItem(player.getUUID(), false);
			putPrimary(helper, crucible, Items.DIORITE);
			put(helper, north, Items.FLINT, 1);
			put(helper, south, Items.CLAY_BALL, 1);
			put(helper, west, Items.FEATHER, 1);
			helper.assertTrue(SmallCrucibleRites.start(player, crucible), "overlapping selector finds a complete assignment");
		});
		helper.runAfterDelay(65, () -> {
			helper.assertTrue(crucible.getItem().is(Items.POLISHED_DIORITE), "three required offerings complete");
			helper.assertTrue(south.getItem().is(Items.CLAY_BALL), "explicitly permitted extra remains");
			helper.assertTrue(north.getItem().isEmpty() && east.getItem().is(Items.STICK) && west.getItem().isEmpty(), "only matched units consumed");
			crucible.takeItem(player.getUUID(), false);
			south.takeItem();
			putPrimary(helper, crucible, Items.GRANITE);
			put(helper, north, Items.FEATHER, 1);
			put(helper, south, Items.STICK, 1);
			put(helper, west, Items.FLINT, 1);
			helper.assertTrue(SmallCrucibleRites.start(player, crucible), "four unordered offerings match");
		});
		helper.runAfterDelay(100, () -> {
			helper.assertTrue(crucible.getItem().is(Items.POLISHED_GRANITE), "four required offerings complete");
			crucible.takeItem(player.getUUID(), false);
			putPrimary(helper, crucible, Items.GRANITE);
			put(helper, north, Items.STICK, 1);
			put(helper, east, Items.FLINT, 1);
			put(helper, south, Items.FEATHER, 1);
			put(helper, west, Items.STICK, 1);
			helper.assertTrue(SmallCrucibleRites.start(player, crucible), "permuted four-offering recipe matches");
		});
		helper.runAfterDelay(135, () -> {
			helper.assertTrue(crucible.getItem().is(Items.POLISHED_GRANITE), "permutation produces the same output");
			helper.assertTrue(List.of(north, east, south, west).stream().allMatch(pedestal -> pedestal.getItem().isEmpty()), "both duplicate units consumed");
			helper.succeed();
		});
	}

	@GameTest
	public void rejectsWrongGeometryAndExtras(GameTestHelper helper) {
		CrucibleBlockEntity crucible = build(helper, CENTER);
		ServerPlayer player = player(helper);
		putPrimary(helper, crucible, Items.COBBLED_DEEPSLATE);
		PedestalBlockEntity north = CrucibleTestUtil.pedestal(helper, CENTER.north(2));
		put(helper, north, Items.AMETHYST_SHARD, 1);
		BlockPos exact = CENTER.east(2);
		helper.setBlock(exact, Blocks.AIR);
		helper.assertFalse(SmallCrucibleRites.start(player, crucible), "missing pedestal rejects");
		helper.setBlock(exact.east(), VeldarBlocks.PEDESTAL);
		helper.assertFalse(SmallCrucibleRites.start(player, crucible), "distance three rejects");
		helper.setBlock(exact.north(), VeldarBlocks.PEDESTAL);
		helper.setBlock(exact.above(), VeldarBlocks.PEDESTAL);
		helper.assertFalse(SmallCrucibleRites.start(player, crucible), "diagonal and vertical shifts reject");
		helper.setBlock(exact, VeldarBlocks.PEDESTAL);
		PedestalBlockEntity east = CrucibleTestUtil.pedestal(helper, exact);
		put(helper, east, Items.AMETHYST_SHARD, 1);
		helper.assertFalse(SmallCrucibleRites.start(player, crucible), "an extra matching pedestal also rejects");
		east.takeItem();
		north.takeItem();
		put(helper, north, Items.QUARTZ, 1);
		helper.assertFalse(SmallCrucibleRites.start(player, crucible), "wrong offering rejects");
		north.takeItem();
		put(helper, north, Items.AMETHYST_SHARD, 1);
		helper.setBlock(CENTER.east(), Blocks.OBSIDIAN);
		helper.setBlock(CENTER.below(), Blocks.AIR);
		helper.assertTrue(SmallCrucibleRites.start(player, crucible), "only exact pedestal positions are inspected");
		helper.succeed();
	}

	@GameTest(maxTicks = 250)
	public void occupiedCenterAndFullInventoryAreSafe(GameTestHelper helper) {
		CrucibleBlockEntity crucible = build(helper, CENTER);
		PedestalBlockEntity north = CrucibleTestUtil.pedestal(helper, CENTER.north(2));
		PedestalBlockEntity east = CrucibleTestUtil.pedestal(helper, CENTER.east(2));
		ServerPlayer player = player(helper);
		putPrimary(helper, crucible, Items.ANDESITE);
		put(helper, north, Items.STICK, 2);
		put(helper, east, Items.STICK, 1);
		helper.assertTrue(SmallCrucibleRites.start(player, crucible), "first craft starts");
		helper.runAfterDelay(29, () -> crucible.getItem().grow(1));
		helper.runAfterDelay(32, () -> {
			helper.assertTrue(ItemStack.matches(crucible.getItem(), new ItemStack(Items.ANDESITE, 2)), "changed center cannot be overwritten by commit");
			helper.assertTrue(north.getItem().getCount() == 2 && east.getItem().getCount() == 1, "failed preflight has not spent either offering");
			helper.assertFalse(SmallCrucibleRites.start(player, crucible), "overfull center is not a valid input");
			crucible.takeItem(player.getUUID(), false);
			putPrimary(helper, crucible, Items.ANDESITE);
			helper.assertTrue(SmallCrucibleRites.start(player, crucible), "craft starts after clearing the center");
		});
		helper.runAfterDelay(66, () -> {
			helper.assertFalse(CrucibleRiteService.isClaimed(crucible), "the successful result has no leftover claim");
			for (int i = 0; i < player.getInventory().getNonEquipmentItems().size(); i++) {
				player.getInventory().setItem(i, new ItemStack(Items.DIRT, 64));
			}
			player.getInventory().setItem(1, new ItemStack(Items.POLISHED_ANDESITE, 63));
			CrucibleTestUtil.click(helper, player, CENTER);
			helper.assertTrue(crucible.getItem().getCount() == 2 && player.getMainHandItem().getCount() == 64,
				"nonempty hand cannot take an ordinary result");
			// A click with a held item cannot transfer part of an old pedestal stack into a mergeable slot.
			player.getInventory().setItem(1, new ItemStack(Items.STICK, 63));
			player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.BLAZE_ROD, 64));
			east.takeItem();
			put(helper, east, Items.STICK, 3);
			CrucibleTestUtil.click(helper, player, CENTER.east(2));
			helper.assertTrue(east.getItem().getCount() == 3 && player.getInventory().getItem(1).getCount() == 63,
				"an occupied hand leaves the whole stack on the pedestal");
			player.setItemInHand(InteractionHand.OFF_HAND, ItemStack.EMPTY);
			helper.assertFalse(CrucibleTestUtil.click(helper, player, CENTER.east(2), InteractionHand.OFF_HAND).consumesAction(),
				"an empty off-hand cannot retrieve the stack with only one item of storage capacity");
			helper.assertTrue(east.getItem().getCount() == 3 && player.getInventory().getItem(1).getCount() == 63,
				"an unsuccessful pickup does not insert a partial copy");
			player.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
			helper.assertTrue(CrucibleTestUtil.click(helper, player, CENTER.east(2)).consumesAction(), "an empty main hand retrieves the legacy stack");
			helper.assertTrue(east.getItem().isEmpty() && player.getInventory().countItem(Items.STICK) == 66,
				"retrieving returns all three items exactly once");
			player.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
			helper.assertTrue(CrucibleTestUtil.click(helper, player, CENTER).consumesAction(), "output is available after freeing the hand");
			helper.assertTrue(ItemStack.matches(player.getMainHandItem(), new ItemStack(Items.POLISHED_ANDESITE, 2)), "output is delivered once");
			helper.succeed();
		});
	}

	@GameTest
	public void recipesPreserveProtectedItemsAndTheirContainers(GameTestHelper helper) {
		CrucibleBlockEntity crucible = build(helper, CENTER);
		PedestalBlockEntity offering = CrucibleTestUtil.pedestal(helper, CENTER.north(2));
		ServerPlayer player = player(helper);
		Item master = Masters.byId(Veldar.id("dry_wind")).orElseThrow().item();
		ItemStack shulker = new ItemStack(Items.SHULKER_BOX);
		shulker.set(DataComponents.CONTAINER, ItemContainerContents.fromItems(List.of(new ItemStack(master))));
		ItemStack held = shulker.copy();
		helper.assertTrue(crucible.placeOrdinaryItem(held), "the shulker fits the regular slot");
		put(helper, offering, Items.AMETHYST_SHARD, 1);
		helper.assertFalse(SmallCrucibleRites.start(player, crucible), "a matching shulker cannot consume a protected master");
		helper.assertTrue(ItemStack.matches(crucible.takeItem(player.getUUID(), false).orElseThrow(), shulker),
			"the shulker and its master are available for pickup");
		putPrimary(helper, crucible, Items.CLAY_BALL);
		helper.assertFalse(SmallCrucibleRites.start(player, crucible), "a recipe cannot issue the unique Hearth item");
		helper.assertTrue(offering.getItem().is(Items.AMETHYST_SHARD) && crucible.getItem().is(Items.CLAY_BALL),
			"protected recipe refusal preserves the inputs");
		helper.succeed();
	}

	@GameTest(maxTicks = 70)
	public void editingCenterNbtCancelsAndReleasesClaims(GameTestHelper helper) {
		CrucibleBlockEntity crucible = build(helper, CENTER);
		PedestalBlockEntity offering = CrucibleTestUtil.pedestal(helper, CENTER.north(2));
		ServerPlayer player = player(helper);
		putPrimary(helper, crucible, Items.COBBLED_DEEPSLATE);
		put(helper, offering, Items.AMETHYST_SHARD, 1);
		helper.assertTrue(SmallCrucibleRites.start(player, crucible), "rite starts before center mutation");
		helper.runAfterDelay(5, () -> {
			BlockPos absolute = helper.absolutePos(CENTER);
			var server = helper.getLevel().getServer();
			server.getCommands().performPrefixedCommand(server.createCommandSourceStack(),
				"data remove block " + absolute.getX() + " " + absolute.getY() + " " + absolute.getZ() + " item");
			helper.assertTrue(crucible.getItem().isEmpty(), "data command cleared the original block entity");
		});
		helper.runAfterDelay(30, () -> {
			helper.assertFalse(CrucibleRiteService.isClaimed(crucible), "all claims release after changing center NBT");
			helper.assertTrue(crucible.getItem().isEmpty(), "ritual does not recreate a removed input or place a result");
			helper.assertTrue(offering.getItem().is(Items.AMETHYST_SHARD), "the offering is preserved");
			helper.assertTrue(crucible.getSmallAnimation() == null && offering.getSmallAnimation() == null, "client projection resets");
			putPrimary(helper, crucible, Items.COBBLED_DEEPSLATE);
			helper.assertTrue(SmallCrucibleRites.start(player, crucible), "the released layout can be claimed again");
			helper.succeed();
		});
	}

	@GameTest(maxTicks = 260)
	public void cancellationAndSharedPedestal(GameTestHelper helper) {
		CrucibleBlockEntity first = build(helper, CENTER);
		BlockPos otherCenter = CENTER.east(4);
		CrucibleBlockEntity second = build(helper, otherCenter);
		PedestalBlockEntity shared = CrucibleTestUtil.pedestal(helper, CENTER.east(2));
		ServerPlayer player = player(helper);
		ServerPlayer stranger = player(helper);
		putPrimary(helper, first, Items.COBBLED_DEEPSLATE);
		putPrimary(helper, second, Items.COBBLED_DEEPSLATE);
		put(helper, shared, Items.AMETHYST_SHARD, 1);
		helper.assertTrue(SmallCrucibleRites.start(player, first), "first rite claims the shared slot");
		helper.assertTrue(SmallCrucibleRites.start(player, first), "repeat start cannot schedule another commit");
		helper.assertFalse(SmallCrucibleRites.start(stranger, first), "a foreign player cannot adopt the rite");
		helper.assertFalse(SmallCrucibleRites.start(stranger, second), "second rite cannot claim the shared pedestal");
		helper.runAfterDelay(170, () -> {
			helper.assertFalse(SmallCrucibleRites.toggle(stranger, first), "stranger cannot cancel the rite");
			player.setShiftKeyDown(true);
			helper.assertTrue(CrucibleTestUtil.click(helper, player, CENTER).consumesAction(), "owner can cancel after visual absorption");
			player.setShiftKeyDown(false);
			helper.assertTrue(first.getItem().is(Items.COBBLED_DEEPSLATE) && shared.getItem().is(Items.AMETHYST_SHARD), "cancellation preserves inputs");
			helper.assertTrue(first.getSmallAnimation() == null && shared.getSmallAnimation() == null, "cancellation clears display state");
			helper.assertTrue(first.getBlockState().getLightEmission() == 0 && shared.getBlockState().getLightEmission() == 0,
				"cancellation clears light");
			helper.assertTrue(SmallCrucibleRites.start(stranger, second), "second rite can acquire the released pedestal");
			helper.assertFalse(CrucibleRiteService.start(player, first), "stage II cannot use the ordinary primary");
			helper.succeed();
		});
	}

	@GameTest
	public void legacyCenterUsesSinglePlacementOnSharedPosition(GameTestHelper helper) {
		CrucibleBlockEntity ordinary = build(helper, CENTER);
		putPrimary(helper, ordinary, Items.COBBLED_DEEPSLATE);
		BlockPos shared = CENTER.east(2);
		BlockPos legacyCenter = shared.east(3);
		helper.setBlock(legacyCenter, VeldarBlocks.CRUCIBLE);
		CrucibleBlockEntity legacy = CrucibleTestUtil.crucible(helper, legacyCenter);
		var owner = TestUtil.player();
		TestUtil.withMasters(helper, () -> {
			ItemStack artifact = TestUtil.master(helper, "dry_wind", owner);
			helper.assertTrue(legacy.placeItem(helper.getLevel(), owner.id(), artifact), "legacy center accepts the owner's artifact");
			ServerPlayer player = player(helper);
			player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.IRON_INGOT, 4));
			helper.assertTrue(CrucibleTestUtil.click(helper, player, shared).consumesAction(), "the shared pedestal accepts one item");
			helper.assertValueEqual(player.getMainHandItem().getCount(), 3, "the rest stays in hand beside a legacy centre");
			PedestalBlockEntity pedestal = CrucibleTestUtil.pedestal(helper, shared);
			helper.assertValueEqual(pedestal.getItem().getCount(), 1, "shared placement uses one item");
			legacy.takeItem(owner.id(), false);
		}, "dry_wind");
		helper.succeed();
	}

	@GameTest
	public void playerDepartureCancelsAndUnlocks(GameTestHelper helper) {
		CrucibleBlockEntity crucible = build(helper, CENTER);
		PedestalBlockEntity offering = CrucibleTestUtil.pedestal(helper, CENTER.west(2));
		ServerPlayer player = player(helper);
		putPrimary(helper, crucible, Items.COBBLED_DEEPSLATE);
		put(helper, offering, Items.AMETHYST_SHARD, 1);
		helper.assertTrue(SmallCrucibleRites.start(player, crucible), "rite starts before player departure");
		ServerPlayerEvents.LEAVE.invoker().onLeave(player);
		helper.assertTrue(crucible.getSmallAnimation() == null && offering.getSmallAnimation() == null, "departure clears client projections");
		helper.assertTrue(crucible.getItem().is(Items.COBBLED_DEEPSLATE) && offering.getItem().is(Items.AMETHYST_SHARD), "departure does not spend either slot");
		helper.assertTrue(SmallCrucibleRites.start(player(helper), crucible), "another player can activate after departure");
		helper.succeed();
	}

	@GameTest(maxTicks = 220)
	public void destructionDuringActivation(GameTestHelper helper) {
		destroyDuring(helper, 12, false);
	}

	@GameTest(maxTicks = 220)
	public void destructionDuringAbsorption(GameTestHelper helper) {
		destroyDuring(helper, 85, true);
	}

	@GameTest(maxTicks = 230)
	public void destructionDuringFinishingAccent(GameTestHelper helper) {
		destroyDuring(helper, 195, false);
	}

	private static void destroyDuring(GameTestHelper helper, int tick, boolean center) {
		CrucibleBlockEntity crucible = build(helper, CENTER);
		PedestalBlockEntity north = CrucibleTestUtil.pedestal(helper, CENTER.north(2));
		putPrimary(helper, crucible, Items.COBBLED_DEEPSLATE);
		put(helper, north, Items.AMETHYST_SHARD, 1);
		helper.assertTrue(SmallCrucibleRites.start(player(helper), crucible), "fixture starts");
		helper.runAfterDelay(tick, () -> {
			BlockPos broken = center ? CENTER : CENTER.north(2);
			ItemStack dropped = new ItemStack(center ? Items.COBBLED_DEEPSLATE : Items.AMETHYST_SHARD);
			helper.getLevel().destroyBlock(helper.absolutePos(broken), true);
			helper.getLevel().destroyBlock(helper.absolutePos(broken), true);
			helper.assertValueEqual(CrucibleTestUtil.countNearby(helper, broken, dropped), 1, Component.literal("one input drop"));
			helper.assertFalse(CrucibleRiteService.isClaimed(crucible) || CrucibleRiteService.isClaimed(north), "destruction releases every claim");
			helper.assertTrue(crucible.getSmallAnimation() == null && north.getSmallAnimation() == null, "destruction clears animations");
			helper.assertTrue(helper.getLevel().getBlockState(crucible.getBlockPos()).getLightEmission() == 0
				&& helper.getLevel().getBlockState(north.getBlockPos()).getLightEmission() == 0, "destruction clears surviving blocks' light");
			helper.assertTrue(center ? north.getItem().is(Items.AMETHYST_SHARD) : crucible.getItem().is(Items.COBBLED_DEEPSLATE),
				"remaining input stays in its original slot");
			CrucibleTestUtil.clearDrops(helper, broken);
			helper.succeed();
		});
	}

	@GameTest(maxTicks = 550)
	public void actualChunkUnloadCancelsWithoutLosingStacks(GameTestHelper helper) {
		unloadWithoutLosingStacks(helper, CrucibleLayout.SMALL, 88);
	}

	@GameTest(maxTicks = 550)
	public void largeChunkUnloadCancelsWithoutLosingStacks(GameTestHelper helper) {
		unloadWithoutLosingStacks(helper, CrucibleLayout.LARGE, 89);
	}

	private static void unloadWithoutLosingStacks(GameTestHelper helper, CrucibleLayout layout, int location) {
		ServerLevel level = helper.getLevel();
		BlockPos far = ObeliskTestUtil.far(location);
		ChunkPos chunk = ChunkPos.containing(far);
		BlockPos center = new BlockPos(chunk.getMinBlockX() + 8, far.getY(), chunk.getMinBlockZ() + 8);
		level.setChunkForced(chunk.x(), chunk.z(), true);
		level.getChunk(chunk.x(), chunk.z());
		level.setBlock(center, Blocks.AIR.defaultBlockState(), 3);
		level.setBlock(center, VeldarBlocks.CRUCIBLE.defaultBlockState(), 3);
		CrucibleBlockEntity crucible = (CrucibleBlockEntity) level.getBlockEntity(center);
		for (BlockPos offset : layout.pedestals()) {
			BlockPos pos = center.offset(offset);
			level.setBlock(pos, Blocks.AIR.defaultBlockState(), 3);
			level.setBlock(pos, VeldarBlocks.PEDESTAL.defaultBlockState(), 3);
		}
		level.getEntitiesOfClass(net.minecraft.world.entity.item.ItemEntity.class, new net.minecraft.world.phys.AABB(center).inflate(8))
			.forEach(net.minecraft.world.entity.Entity::discard);
		boolean large = layout == CrucibleLayout.LARGE;
		BlockPos northPos = center.north(large ? 3 : 2);
		PedestalBlockEntity north = (PedestalBlockEntity) level.getBlockEntity(northPos);
		ServerPlayer player = large ? playerWithReserve(helper) : player(helper);
		int ether = ManaService.centi(player);
		putPrimary(helper, crucible, large ? Svetets.JACINTH.item() : Items.COBBLED_DEEPSLATE);
		put(helper, north, large ? VeldarItems.VELADIUM_INGOT : Items.AMETHYST_SHARD, 4);
		if (large) put(helper, (PedestalBlockEntity) level.getBlockEntity(center.south(3)), Items.REDSTONE, 1);
		helper.assertTrue(SmallCrucibleRites.start(player, crucible), "far rite starts with only loaded chunks");
		var centerBefore = crucible.saveWithFullMetadata(TestUtil.regs(helper));
		var northBefore = north.saveWithFullMetadata(TestUtil.regs(helper));
		helper.assertFalse(centerBefore.contains("small_animation") || northBefore.contains("small_animation"), "transient effects are not saved");
		level.getChunkSource().save(true);
		level.setChunkForced(chunk.x(), chunk.z(), false);
		helper.onEachTick(() -> {
			if (level.getChunkSource().getChunkNow(chunk.x(), chunk.z()) != null || !crucible.isRemoved() || !north.isRemoved()) return;
			helper.assertFalse(CrucibleRiteService.isClaimed(crucible) || CrucibleRiteService.isClaimed(north), "unload clears claims and does not reload the chunk");
			level.getChunk(chunk.x(), chunk.z());
			CrucibleBlockEntity loadedCenter = (CrucibleBlockEntity) level.getBlockEntity(center);
			PedestalBlockEntity loadedNorth = (PedestalBlockEntity) level.getBlockEntity(northPos);
			helper.assertValueEqual(loadedCenter.saveWithFullMetadata(TestUtil.regs(helper)), centerBefore, Component.literal("center contents survive unchanged"));
			helper.assertValueEqual(loadedNorth.saveWithFullMetadata(TestUtil.regs(helper)), northBefore, Component.literal("stack survives unchanged"));
			helper.assertValueEqual(ManaService.centi(player), ether, "unload preserves the player's Ether");
			helper.assertTrue(loadedCenter.getSmallAnimation() == null && loadedNorth.getSmallAnimation() == null, "fresh instances have no stale effects");
			helper.assertTrue(loadedCenter.getBlockState().getLightEmission() == 0 && loadedNorth.getBlockState().getLightEmission() == 0,
				"reloaded blocks clear saved emissions");
			helper.succeed();
		});
	}

	@GameTest(maxTicks = 230)
	public void paidSmallStabilizerChecksReserveAndPreservesInputsOnCancel(GameTestHelper helper) {
		CrucibleBlockEntity center = build(helper, CENTER);
		ServerPlayer player = player(helper);
		putStabilizerInputs(helper, center, CENTER.north(2), CENTER.south(2));
		player.setShiftKeyDown(true);
		ManaService.set(player, 900);
		helper.assertFalse(CrucibleTestUtil.click(helper, player, CENTER).consumesAction(), "reserve below twenty");
		var belt = player.inventoryMenu.getSlot(AccessorySlots.BELT);
		belt.set(new ItemStack(Accessories.BELT));
		ManaService.fill(player);
		helper.assertTrue(ManaService.centi(player) >= 2000, "the equipped belt raises the flask above twenty");
		helper.assertFalse(CrucibleTestUtil.click(helper, player, CENTER).consumesAction(), "the belt cannot open the reserve gate");
		belt.set(ItemStack.EMPTY);
		player.setAttached(VeldarAttachments.MANA_GROWTH, new ManaGrowth(true, true, true, true));
		ManaService.set(player, 799);
		helper.assertFalse(CrucibleTestUtil.click(helper, player, CENTER).consumesAction(), "current Ether below eight");
		ManaService.set(player, 1900);
		helper.assertTrue(CrucibleTestUtil.click(helper, player, CENTER).consumesAction(), "small stabilizer rite starts");
		helper.assertTrue(!center.getSmallAnimation().large(), "small layout selected");
		helper.runAfterDelay(3, () -> {
			helper.assertTrue(CrucibleTestUtil.click(helper, player, CENTER).consumesAction(), "cancel by the same real click");
			helper.assertTrue(center.getItem().is(Svetets.JACINTH.item()) && ManaService.centi(player) == 1900,
				"cancel preserves the primary and Ether");
			helper.assertTrue(CrucibleTestUtil.pedestal(helper, CENTER.north(2)).getItem().is(VeldarItems.VELADIUM_INGOT)
				&& CrucibleTestUtil.pedestal(helper, CENTER.south(2)).getItem().is(Items.REDSTONE),
				"cancel preserves the offerings");
			helper.assertTrue(CrucibleTestUtil.click(helper, player, CENTER).consumesAction(), "restart uses original inputs");
		});
		helper.runAfterDelay(210, () -> {
			assertStabilizerCompleted(helper, center, player, CENTER.north(2), CENTER.south(2));
			helper.succeed();
		});
	}

	@GameTest(maxTicks = 430)
	public void largeStabilizerRiteRunsWithTenEmptySlotsAndNoStabilizers(GameTestHelper helper) {
		CrucibleBlockEntity center = buildLarge(helper, CENTER);
		BlockPos northWest = CENTER.offset(-1, 0, -3);
		BlockPos southEast = CENTER.offset(1, 0, 3);
		putStabilizerInputs(helper, center, northWest, southEast);
		ServerPlayer player = playerWithReserve(helper);
		player.setShiftKeyDown(true);
		helper.assertTrue(CrucibleTestUtil.click(helper, player, CENTER).consumesAction(), "large stabilizer rite starts");
		var animation = center.getSmallAnimation();
		helper.assertTrue(animation.large() && animation.stability() == 60 && animation.duration() == 400,
			"balanced offerings with no stabilizers give 60 stability and double time");
		helper.assertValueEqual(animation.offerings().size(), 2, "only occupied positions animate");
		for (BlockPos offset : CrucibleLayout.LARGE.pedestals()) {
			helper.assertTrue(CrucibleRiteService.isClaimed(CrucibleTestUtil.pedestal(helper, CENTER.offset(offset))),
				"all twelve pedestals, including the ten empty positions, are claimed");
		}
		helper.runAfterDelay(210, () -> helper.assertTrue(center.getItem().is(Svetets.JACINTH.item()) && ManaService.centi(player) == 1900,
			"without stabilizers time exceeds the base duration and payment is pending"));
		helper.runAfterDelay(410, () -> {
			assertStabilizerCompleted(helper, center, player, northWest, southEast);
			helper.succeed();
		});
	}

	@GameTest(maxTicks = 230)
	public void fourStabilizersSpeedUpLargeRiteWithAsymmetricOfferings(GameTestHelper helper) {
		CrucibleBlockEntity center = buildLarge(helper, CENTER);
		for (BlockPos offset : CrucibleLayout.LARGE.corners()) {
			helper.setBlock(CENTER.offset(offset), VeldarBlocks.CRUCIBLE_STABILIZER);
		}
		BlockPos east = CENTER.east(3);
		BlockPos north = CENTER.north(3);
		putStabilizerInputs(helper, center, east, north);
		ServerPlayer player = playerWithReserve(helper);
		helper.assertTrue(SmallCrucibleRites.start(player, center), "same ingredients can be rearranged freely");
		var animation = center.getSmallAnimation();
		helper.assertTrue(animation.large() && animation.stability() == 40 && animation.duration() == 200,
			"four corners supply 40 stability and restore base time with an asymmetric layout");
		helper.runAfterDelay(205, () -> {
			assertStabilizerCompleted(helper, center, player, east, north);
			for (BlockPos offset : CrucibleLayout.LARGE.corners()) {
				helper.assertBlockPresent(VeldarBlocks.CRUCIBLE_STABILIZER, CENTER.offset(offset));
			}
			helper.succeed();
		});
	}

	@GameTest(maxTicks = 430)
	public void wardRequiresLargeCrucibleAndItsFullPrice(GameTestHelper helper) {
		CrucibleBlockEntity center = build(helper, CENTER);
		ServerPlayer player = player(helper);
		putPrimary(helper, center, VeldarItems.VELADIUM_BLOCK);
		for (Direction side : SIDES) {
			put(helper, CrucibleTestUtil.pedestal(helper, CENTER.relative(side, 2)), VeldarItems.CUT_ROCK_CRYSTAL, 1);
		}
		helper.assertFalse(SmallCrucibleRites.start(player, center), "the four-pedestal layout cannot make a ward");
		var offsets = CrucibleLayout.LARGE.pedestals();
		for (BlockPos offset : offsets) helper.setBlock(CENTER.offset(offset), VeldarBlocks.PEDESTAL);
		var positions = offsets.stream().map(offset -> CrucibleTestUtil.pedestal(helper, CENTER.offset(offset))).toList();
		for (int i = 0; i < positions.size(); i += 3) {
			put(helper, positions.get(i), VeldarItems.VELADIUM_INGOT, 1);
			put(helper, positions.get(i + 1), VeldarItems.CUT_ROCK_CRYSTAL, 1);
		}
		var camps = java.util.stream.IntStream.range(0, 4)
			.mapToObj(x -> new CampId(Level.OVERWORLD, new ChunkPos(x, 0))).toList();
		var enough = new ManaGrowth(true, false, false, false, camps, false, List.of());
		var low = new ManaGrowth(true, false, false, false);
		player.setAttached(VeldarAttachments.MANA_GROWTH, enough);
		helper.assertValueEqual(ManaService.maxCenti(player), 3000, "the admitted fixture has exactly 30 reserve");
		ManaService.set(player, 1200);
		helper.assertFalse(SmallCrucibleRites.start(player, center), "the Tear is required");
		put(helper, positions.get(2), VeldarItems.TEAR, 1);
		player.setAttached(VeldarAttachments.MANA_GROWTH, low);
		helper.assertFalse(SmallCrucibleRites.start(player, center), "12 Ether without 30 reserve is refused");
		player.setAttached(VeldarAttachments.MANA_GROWTH, enough);
		ManaService.set(player, 1199);
		helper.assertFalse(SmallCrucibleRites.start(player, center), "30 reserve without 12 current Ether is refused");
		ManaService.set(player, 1200);
		player.setShiftKeyDown(true);
		helper.assertTrue(CrucibleTestUtil.click(helper, player, CENTER).consumesAction(), "large layout starts the ward rite");
		helper.runAfterDelay(center.getSmallAnimation().duration() + 5, () -> {
			helper.assertTrue(center.getItem().is(VeldarItems.WARD) && center.getItem().getCount() == 1, "one ward produced");
			helper.assertTrue(positions.stream().allMatch(pedestal -> pedestal.getItem().isEmpty()), "all nine offerings consumed");
			helper.assertValueEqual(ManaService.centi(player), 0, "the rite spends exactly 12 Ether");
			helper.assertFalse(CrucibleRiteService.isClaimed(center), "completion releases claims");
			helper.succeed();
		});
	}

	@GameTest(maxTicks = 110)
	public void largeOnlyRecipeRejectsElevenPedestalsAndRejectsAnExtraOffering(GameTestHelper helper) {
		CrucibleBlockEntity center = buildLarge(helper, CENTER);
		BlockPos flank = CENTER.offset(-1, 0, -3);
		helper.setBlock(flank, Blocks.AIR);
		putPrimary(helper, center, Items.SMOOTH_STONE);
		put(helper, CrucibleTestUtil.pedestal(helper, CENTER.north(3)), Items.LAPIS_LAZULI, 1);
		put(helper, CrucibleTestUtil.pedestal(helper, CENTER.south(3)), Items.LAPIS_LAZULI, 1);
		ServerPlayer player = player(helper);
		helper.assertFalse(SmallCrucibleRites.start(player, center), "eleven pedestals cannot substitute for twelve");
		helper.setBlock(flank, VeldarBlocks.PEDESTAL);
		PedestalBlockEntity surplus = CrucibleTestUtil.pedestal(helper, flank);
		put(helper, surplus, Items.IRON_INGOT, 1);
		helper.assertFalse(SmallCrucibleRites.start(player, center), "extra offering prevents the exact match");
		helper.assertFalse(CrucibleRiteService.isClaimed(surplus), "failed start leaves no claims");
		helper.assertTrue(surplus.takeItem().is(Items.IRON_INGOT), "surplus stays on its pedestal after refusal");
		helper.setBlock(CENTER.offset(-2, 0, -2), VeldarBlocks.CRUCIBLE_STABILIZER);
		helper.assertTrue(SmallCrucibleRites.start(player, center), "complete large layout with exactly two offerings matches");
		var animation = center.getSmallAnimation();
		helper.assertTrue(animation.large() && animation.stability() == 70 && animation.duration() == 70,
			"one stabilizer adds ten stability and gives 1.75 times base duration");
		helper.runAfterDelay(75, () -> {
			helper.assertTrue(center.getItem().is(Items.CHISELED_STONE_BRICKS), "large-only recipe completes");
			helper.succeed();
		});
	}

	@GameTest
	public void neighboringLargeCentersCannotClaimEvenASharedEmptyPedestal(GameTestHelper helper) {
		CrucibleBlockEntity first = buildLarge(helper, CENTER);
		BlockPos neighbor = CENTER.east(6);
		CrucibleBlockEntity second = buildLarge(helper, neighbor);
		putStabilizerInputs(helper, first, CENTER.north(3), CENTER.south(3));
		putStabilizerInputs(helper, second, neighbor.north(3), neighbor.south(3));
		ServerPlayer player = playerWithReserve(helper);
		helper.assertTrue(SmallCrucibleRites.start(player, first), "first center acquires the shared row");
		helper.assertFalse(SmallCrucibleRites.start(player, second), "a neighboring center cannot borrow claimed empty positions");
		helper.assertTrue(second.getItem().is(Svetets.JACINTH.item()) && !CrucibleRiteService.isClaimed(second)
			&& ManaService.centi(player) == 1900, "neighbor refusal preserves all its inputs and Ether");
		ServerPlayerEvents.LEAVE.invoker().onLeave(player);
		helper.assertTrue(SmallCrucibleRites.start(playerWithReserve(helper), second), "released empty positions are reusable");
		helper.succeed();
	}

	private static CrucibleBlockEntity buildLarge(GameTestHelper helper, BlockPos center) {
		CrucibleBlockEntity crucible = build(helper, center);
		for (BlockPos offset : CrucibleLayout.LARGE.pedestals()) {
			helper.setBlock(center.offset(offset), VeldarBlocks.PEDESTAL);
		}
		return crucible;
	}

	private static ServerPlayer playerWithReserve(GameTestHelper helper) {
		ServerPlayer player = player(helper);
		player.setAttached(VeldarAttachments.MANA_GROWTH, new ManaGrowth(true, true, true, true));
		ManaService.set(player, 1900);
		return player;
	}

	private static void putStabilizerInputs(GameTestHelper helper, CrucibleBlockEntity center, BlockPos alloy, BlockPos dust) {
		putPrimary(helper, center, Svetets.JACINTH.item());
		put(helper, CrucibleTestUtil.pedestal(helper, alloy), VeldarItems.VELADIUM_INGOT, 1);
		put(helper, CrucibleTestUtil.pedestal(helper, dust), Items.REDSTONE, 1);
	}

	private static void assertStabilizerCompleted(GameTestHelper helper, CrucibleBlockEntity center, ServerPlayer player,
			BlockPos alloy, BlockPos dust) {
		helper.assertTrue(center.getItem().is(VeldarItems.CRUCIBLE_STABILIZER) && center.getItem().getCount() == 1, "one stabilizer produced");
		helper.assertTrue(CrucibleTestUtil.pedestal(helper, alloy).getItem().isEmpty()
			&& CrucibleTestUtil.pedestal(helper, dust).getItem().isEmpty(), "recipe consumes both offerings at completion");
		helper.assertValueEqual(ManaService.centi(player), 1100, "exactly eight Ether paid");
		helper.assertFalse(CrucibleRiteService.isClaimed(center), "completion releases claims");
	}

	private static CrucibleBlockEntity build(GameTestHelper helper, BlockPos center) {
		helper.setBlock(center, VeldarBlocks.CRUCIBLE);
		for (Direction side : SIDES) {
			BlockPos pos = center.relative(side, 2);
			if (!helper.getLevel().getBlockState(helper.absolutePos(pos)).is(VeldarBlocks.PEDESTAL)) {
				helper.setBlock(pos, VeldarBlocks.PEDESTAL);
			}
		}
		return CrucibleTestUtil.crucible(helper, center);
	}

	private static ServerPlayer player(GameTestHelper helper) {
		ServerPlayer player = TestUtil.fakePlayer(helper, GameType.SURVIVAL);
		BlockPos stand = helper.absolutePos(CENTER.south());
		player.snapTo(stand.getX() + .5, stand.getY() + .5, stand.getZ() + .5);
		return player;
	}

	private static void putPrimary(GameTestHelper helper, CrucibleBlockEntity crucible, Item item) {
		helper.assertTrue(crucible.placeOrdinaryItem(new ItemStack(item)), "fixture primary placed");
	}

	private static void put(GameTestHelper helper, PedestalBlockEntity pedestal, Item item, int count) {
		helper.assertTrue(pedestal.getItem().isEmpty(), "fixture pedestal is empty");
		if (count > 1) CrucibleTestUtil.loadLegacyStack(pedestal, TestUtil.regs(helper), new ItemStack(item, count));
		else helper.assertTrue(pedestal.placeItem(new ItemStack(item)), "fixture offering placed");
	}
}
