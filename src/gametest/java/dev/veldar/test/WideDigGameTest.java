package dev.veldar.test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import net.minecraft.commands.arguments.EntityAnchorArgument;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ClientboundSystemChatPacket;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;

import net.fabricmc.fabric.api.entity.FakePlayer;
import net.fabricmc.fabric.api.event.player.AttackBlockCallback;
import net.fabricmc.fabric.api.gametest.v1.GameTest;

import dev.veldar.artifact.Artifacts;
import dev.veldar.block.BlockBreaker;
import dev.veldar.block.BlockGuards;
import dev.veldar.crucible.CrucibleBlockEntity;
import dev.veldar.crucible.CrucibleItemStrike;
import dev.veldar.cooldown.CooldownService;
import dev.veldar.item.VeldarBlocks;
import dev.veldar.item.VeldarComponents;
import dev.veldar.item.VeldarItems;
import dev.veldar.mana.DripService;
import dev.veldar.mana.ManaService;
import dev.veldar.mana.ManaStats;
import dev.veldar.master.MasterService;
import dev.veldar.power.GrantSource;
import dev.veldar.power.KeyPressHandler;
import dev.veldar.power.LoadoutService;
import dev.veldar.power.ManaClass;
import dev.veldar.power.PowerGrant;
import dev.veldar.power.PowerKey;
import dev.veldar.rite.crucible.SmallCrucibleRecipe;
import dev.veldar.rumble.WideDig;
import dev.veldar.upgrade.UpgradeTable;
import dev.veldar.text.Cues.Cue;

/**
 * Копание 3x3 (0.2.10): a swing at the ground with the master shovel digs the 8 blocks round the one broken, in the plane across the
 * face he was mining. The scene is a cube of dirt 3 by 3 by 3 round the middle block (3, 3, 3), so the plane is told by which blocks
 * go: the face is told to the power the way the server is told it (AttackBlockCallback), the swing is a break of his own
 * (PlayerBlockBreakEvents.AFTER), and the node's job runs by hand (BlockBreaker.runPasses), with the master registry valid for the
 * whole step. Reserve 10: a swing costs 0.06 and the line is 3.00.
 */
public class WideDigGameTest {
	private static final Identifier POWER = TestUtil.id("wide_dig");
	private static final int SWING = 6;

	// The Копание 3x3 left the shipped table in 0.2.14 (the code stays for 0.3): the tests put its grant back, in front of the others
	private static final PowerGrant GRANT = new PowerGrant(POWER, GrantSource.MASTER, PowerKey.NONE, 10, List.of(), 1, 0, Map.of(), 0,
		Optional.of(ManaClass.DRIP));

	static void withDig(GameTestHelper helper, Runnable body) {
		TestUtil.withTable(table -> TestUtil.withMasterGrants(table, "earth_rumble", grants -> {
			if (grants.stream().anyMatch(g -> g.power().equals(POWER))) return grants;
			List<PowerGrant> out = new ArrayList<>(grants);
			out.add(GRANT);
			return out;
		}), () -> TestUtil.withMasters(helper, body, "earth_rumble"));
	}

	private static ItemStack inventoryItem(ServerPlayer player, Item item) {
		var inventory = player.getInventory();
		for (int slot = 0; slot < inventory.getContainerSize(); slot++) {
			if (inventory.getItem(slot).is(item)) return inventory.removeItemNoUpdate(slot);
		}
		throw new AssertionError("missing " + item);
	}

	private static FakePlayer digger(GameTestHelper helper, GameType mode) {
		FakePlayer p = TestUtil.fakePlayer(helper, mode);
		p.setItemSlot(EquipmentSlot.MAINHAND, TestUtil.master(helper, "earth_rumble", p.nameAndId()));
		ManaService.fill(p);
		return p;
	}

	private static void done(BlockScene scene, ServerPlayer... players) {
		scene.close();
		for (ServerPlayer p : players) {
			for (BlockBreaker.Job job : BlockBreaker.jobsOf(p)) job.cancel();
			WideDig.forget(p);
			ManaTestUtil.done(p);
		}
	}

	// The face he started mining, as the server hears it
	private static void face(ServerPlayer p, BlockPos pos, Direction face) {
		AttackBlockCallback.EVENT.invoker().interact(p, p.level(), InteractionHand.MAIN_HAND, pos, face);
	}

	private static void run(ServerPlayer p) {
		BlockBreaker.runPasses(List.of(p), 4);
	}

	// How many blocks of the cube are gone, and whether exactly those on the plane are
	private static boolean planeGone(BlockScene scene, List<BlockPos> cube, BlockPos centre, Direction.Axis axis) {
		for (BlockPos pos : cube) {
			boolean onPlane = switch (axis) {
				case X -> pos.getX() == centre.getX();
				case Y -> pos.getY() == centre.getY();
				case Z -> pos.getZ() == centre.getZ();
			};
			if (scene.air(pos) != onPlane) return false;
		}
		return true;
	}

	/** The shipped table (0.2.14) does not grant the Копание 3x3: a stage-1 master shovel breaks the one block, not nine. */
	@GameTest
	public void theShippedShovelBreaksOneBlock(GameTestHelper helper) {
		helper.assertTrue(TestUtil.grantsOf(POWER).isEmpty(), "no master grants the Копание 3x3");
		TestUtil.withMasters(helper, () -> {
			BlockScene scene = new BlockScene(helper);
			FakePlayer p = digger(helper, GameType.SURVIVAL);
			try {
				List<BlockPos> cube = scene.cube(2, 2, 2, 3, 3, 3, Blocks.DIRT);
				BlockPos centre = scene.abs(3, 3, 3);
				face(p, centre, Direction.WEST);
				helper.assertTrue(p.gameMode.destroyBlock(centre), "the swing breaks the middle block");
				run(p);
				helper.assertValueEqual(BlockBreaker.jobsOf(p).size(), 0, Component.literal("no job of neighbours"));
				helper.assertValueEqual(scene.count(cube, Blocks.DIRT), 26, Component.literal("only the one block is gone"));
				helper.assertValueEqual(ManaService.centi(p), 1000, Component.literal("and nothing is paid"));
			} finally {
				done(scene, p);
			}
		}, "earth_rumble");
		helper.succeed();
	}

	@GameTest(maxTicks = 230)
	public void earnedUpgradeFitsTheExistingShovelAndKeepsTrench(GameTestHelper helper) {
		BlockPos center = new BlockPos(4, 1, 4);
		helper.setBlock(center, VeldarBlocks.CRUCIBLE);
		for (Direction side : Direction.Plane.HORIZONTAL) helper.setBlock(center.relative(side, 2), VeldarBlocks.PEDESTAL);
		CrucibleBlockEntity crucible = CrucibleTestUtil.crucible(helper, center);
		FakePlayer p = TestUtil.fakePlayer(helper, GameType.SURVIVAL);
		p.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.IRON_INGOT));
		helper.assertTrue(CrucibleTestUtil.click(helper, p, center).consumesAction(), "iron ingot at the center");
		p.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.AMETHYST_SHARD));
		helper.assertTrue(CrucibleTestUtil.click(helper, p, center.north(2)).consumesAction(), "amethyst offering");
		p.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.FLINT));
		helper.assertTrue(CrucibleTestUtil.click(helper, p, center.east(2)).consumesAction(), "flint offering");
		p.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
		p.setShiftKeyDown(true);
		var first = CrucibleTestUtil.pedestal(helper, center.north(2));
		var next = CrucibleTestUtil.pedestal(helper, center.east(2));
		var opposite = CrucibleTestUtil.pedestal(helper, center.south(2));
		opposite.placeItem(next.takeItem());
		helper.assertFalse(CrucibleTestUtil.click(helper, p, center).consumesAction(), "gap between ingredients is refused");
		next.placeItem(first.takeItem());
		first.placeItem(opposite.takeItem());
		helper.assertFalse(CrucibleTestUtil.click(helper, p, center).consumesAction(), "mirrored small rite is refused");
		opposite.placeItem(first.takeItem());
		helper.assertTrue(CrucibleTestUtil.click(helper, p, center).consumesAction(), "start the rotated shipped recipe");
		p.setShiftKeyDown(false);

		helper.runAfterDelay(SmallCrucibleRecipe.DEFAULT_DURATION + 2, () -> {
			TestUtil.withMasters(helper, () -> {
				BlockScene scene = new BlockScene(helper);
				try {
					helper.assertTrue(crucible.getItem().is(VeldarItems.WIDE_DIG_UPGRADE), "the actual recipe produced the upgrade");
					helper.assertTrue(CrucibleTestUtil.click(helper, p, center).consumesAction(), "collect the upgrade");
					ItemStack upgrade = inventoryItem(p, VeldarItems.WIDE_DIG_UPGRADE);
					ItemStack shovel = TestUtil.master(helper, "earth_rumble", p.nameAndId());
					var instance = BlockScene.instance(shovel);
					p.setItemInHand(InteractionHand.MAIN_HAND, shovel);
					helper.assertTrue(CrucibleTestUtil.click(helper, p, center).consumesAction(), "put the issued shovel in the crucible");
					p.setItemInHand(InteractionHand.MAIN_HAND, upgrade);
					helper.assertTrue(CrucibleTestUtil.click(helper, p, center.east(2)).consumesAction(), "put the upgrade on the east pedestal");
					p.setShiftKeyDown(true);
					helper.assertTrue(CrucibleTestUtil.click(helper, p, center).consumesAction(), "fit the upgrade from the pedestal");
					p.setShiftKeyDown(false);
					helper.assertTrue(CrucibleTestUtil.pedestal(helper, center.east(2)).getItem().isEmpty(), "one ready upgrade was consumed");
					helper.assertValueEqual(Artifacts.data(crucible.getItem()).upgrades(), List.of(WideDig.POWER),
						"the installed ID is already on the center stack");
					helper.assertValueEqual(BlockScene.instance(crucible.getItem()), instance, "the same shovel stayed in the slot");
					Vec3 display = CrucibleItemStrike.anchor(crucible, scene.level.getGameTime(), 0);
					p.snapTo(display.x, display.y - p.getEyeHeight() + 0.6, display.z + 2.4);
					p.lookAt(EntityAnchorArgument.Anchor.EYES, display);
					helper.assertTrue(CrucibleItemStrike.strike(p, crucible.getBlockPos(), crucible.strikeRevision()),
						"strike the displayed shovel to remove it");
					var drop = TestUtil.itemsNear(helper, center, 3).stream()
						.filter(entity -> entity.getItem().is(VeldarItems.EARTH_RUMBLE)).findFirst().orElseThrow();
					p.setItemInHand(InteractionHand.MAIN_HAND, drop.getItem());
					drop.discard();
					ManaService.fill(p);
					List<BlockPos> cube = scene.cube(0, 2, 0, 3, 3, 3, Blocks.DIRT);
					BlockPos middle = scene.abs(1, 3, 1);
					face(p, middle, Direction.UP);
					p.gameMode.destroyBlock(middle);
					run(p);
					helper.assertTrue(planeGone(scene, cube, middle, Direction.Axis.Y), "the earned upgrade digs the nine-block plane");
					helper.assertTrue(LoadoutService.sounding(p, TestUtil.id("trench")) != null,
						"the upgraded shovel still has Trench on X");

					scene.cube(0, 0, 3, 13, 1, 4, Blocks.STONE);
					List<BlockPos> field = scene.cube(0, 1, 3, 13, 2, 4, Blocks.DIRT);
					scene.cube(0, 3, 3, 13, 3, 4, Blocks.AIR);
					Vec3 feet = Vec3.atBottomCenterOf(scene.abs(1, 3, 3));
					p.snapTo(feet.x, feet.y, feet.z);
					p.lookAt(EntityAnchorArgument.Anchor.EYES, Vec3.atBottomCenterOf(scene.abs(3, 3, 3)));
					var trench = KeyPressHandler.handle(p, PowerKey.X);
					helper.assertTrue(trench != null && trench.fired().equals(List.of(TestUtil.id("trench"))), "X still starts the trench");
					BlockBreaker.runPasses(List.of(p), 12);
					helper.assertValueEqual(scene.count(field, Blocks.DIRT), field.size() - 32, "the trench never triggered extra 3x3 swings");
					helper.assertTrue(scene.air(scene.abs(3, 2, 3)) && scene.air(scene.abs(10, 1, 4)), "both ends of the trench were dug");
				} finally {
					CooldownService.resetAll(p);
					done(scene, p);
				}
			}, "earth_rumble");
			helper.succeed();
		});
	}

	/**
	 * A wall dug from the side: the face is a west one, the plane across the x axis: the nine blocks of the plane x = 3 go and the
	 * eighteen on either side stay, one drop of the Ether for the swing (0.06, not eight times), one dirt for each block, and the
	 * neighbours' own breaks start no 3x3 again.
	 */
	@GameTest
	public void aWallDugFromTheSideTakesNine(GameTestHelper helper) {
		withDig(helper, () -> {
			BlockScene scene = new BlockScene(helper);
			FakePlayer p = digger(helper, GameType.SURVIVAL);
			try {
				List<BlockPos> cube = scene.cube(2, 2, 2, 3, 3, 3, Blocks.DIRT);
				BlockPos centre = scene.abs(3, 3, 3);
				face(p, centre, Direction.WEST);
				helper.assertTrue(p.gameMode.destroyBlock(centre), "the swing breaks the middle block");
				helper.assertValueEqual(BlockBreaker.jobsOf(p).size(), 1, Component.literal("the eight are queued, not broken inside the event"));
				helper.assertValueEqual(scene.count(cube, Blocks.DIRT), 26, Component.literal("nothing else broke yet: the node waits for the end of the tick"));
				run(p);
				helper.assertTrue(planeGone(scene, cube, centre, Direction.Axis.X), "exactly the plane across the x axis is gone: " + scene.count(cube, Blocks.DIRT) + " left");
				helper.assertValueEqual(scene.count(cube, Blocks.DIRT), 18, Component.literal("eighteen stand"));
				helper.assertValueEqual(ManaService.centi(p), 1000 - SWING, Component.literal("one drop for the swing"));
				helper.assertValueEqual(ManaStats.spentCenti(p.getUUID(), POWER), (long) SWING, Component.literal("accounted once"));
				helper.assertValueEqual(scene.items(centre, 6.0), 9, Component.literal("a dirt for each block of the nine"));
			} finally {
				done(scene, p);
			}
		});
		helper.succeed();
	}

	@GameTest
	public void queuedWideDigRequiresTheCurrentTunedOriginal(GameTestHelper helper) {
		var master = TestUtil.id("earth_rumble");
		TestUtil.withMasters(helper, () -> {
			BlockScene scene = new BlockScene(helper);
			FakePlayer player = digger(helper, GameType.SURVIVAL);
			ItemStack original = player.getMainHandItem();
			try {
				var server = helper.getLevel().getServer();
				helper.assertTrue(MasterService.promote(server, master, POWER, MasterService.PromoteSource.ADMIN, false).changed(),
					"install the shipped tuning");
				var cube = queueTunedSwing(helper, scene, player);
				ItemStack fake = new ItemStack(Items.NETHERITE_SHOVEL);
				fake.set(VeldarComponents.ARTIFACT, Artifacts.data(original));
				player.setItemInHand(InteractionHand.MAIN_HAND, fake);
				run(player);
				assertRefundedSwing(helper, scene, player, cube);

				player.setItemInHand(InteractionHand.MAIN_HAND, original);
				cube = queueTunedSwing(helper, scene, player);
				TestUtil.withUpgrades(UpgradeTable.EMPTY, () -> run(player));
				assertRefundedSwing(helper, scene, player, cube);

				cube = queueTunedSwing(helper, scene, player);
				MasterService.reissue(server, TestUtil.def("earth_rumble"), player.nameAndId());
				helper.assertTrue(MasterService.promote(server, master, POWER, MasterService.PromoteSource.ADMIN, false).changed(),
					"the replacement has the tuning while the prior item stays in hand");
				run(player);
				assertRefundedSwing(helper, scene, player, cube);
			} finally {
				done(scene, player);
			}
		}, "earth_rumble");
		helper.succeed();
	}

	private static List<BlockPos> queueTunedSwing(GameTestHelper helper, BlockScene scene, ServerPlayer player) {
		var cube = scene.cube(2, 2, 2, 3, 3, 3, Blocks.DIRT);
		BlockPos centre = scene.abs(3, 3, 3);
		face(player, centre, Direction.WEST);
		helper.assertTrue(player.gameMode.destroyBlock(centre), "the player's break starts a swing");
		helper.assertValueEqual(BlockBreaker.jobsOf(player).size(), 1, "the neighbours are queued");
		helper.assertValueEqual(ManaService.centi(player), 1000 - SWING, "the swing debit has happened");
		return cube;
	}

	private static void assertRefundedSwing(GameTestHelper helper, BlockScene scene, ServerPlayer player, List<BlockPos> cube) {
		helper.assertValueEqual(BlockBreaker.jobsOf(player).size(), 0, "the invalid swing stopped");
		helper.assertValueEqual(scene.count(cube, Blocks.DIRT), 26, "only the centre broke");
		helper.assertValueEqual(ManaService.centi(player), 1000, "the debit was refunded");
	}

	/** A floor dug from above: the face is the top one, the plane across the y axis. */
	@GameTest
	public void aFloorDugFromAboveTakesNine(GameTestHelper helper) {
		withDig(helper, () -> {
			BlockScene scene = new BlockScene(helper);
			FakePlayer p = digger(helper, GameType.SURVIVAL);
			try {
				List<BlockPos> cube = scene.cube(2, 2, 2, 3, 3, 3, Blocks.DIRT);
				BlockPos centre = scene.abs(3, 3, 3);
				face(p, centre, Direction.UP);
				p.gameMode.destroyBlock(centre);
				run(p);
				helper.assertTrue(planeGone(scene, cube, centre, Direction.Axis.Y), "exactly the plane across the y axis is gone: " + scene.count(cube, Blocks.DIRT) + " left");
				helper.assertValueEqual(ManaService.centi(p), 1000 - SWING, Component.literal("one drop"));
				// And from the south: the plane across z
				for (BlockPos pos : cube) scene.setAbs(pos, Blocks.DIRT.defaultBlockState());
				ManaService.fill(p);
				WideDig.forget(p);
				face(p, centre, Direction.SOUTH);
				p.gameMode.destroyBlock(centre);
				run(p);
				helper.assertTrue(planeGone(scene, cube, centre, Direction.Axis.Z), "exactly the plane across the z axis is gone");
			} finally {
				done(scene, p);
			}
		});
		helper.succeed();
	}

	/**
	 * Without a face recorded for that block the plane comes from the way he looks: more than 45 degrees up or down, the horizontal one;
	 * otherwise across the way he faces. A face recorded for another block does not count.
	 */
	@GameTest
	public void withoutAFaceThePlaneComesFromTheLook(GameTestHelper helper) {
		withDig(helper, () -> {
			BlockScene scene = new BlockScene(helper);
			FakePlayer p = digger(helper, GameType.SURVIVAL);
			try {
				List<BlockPos> cube = scene.cube(2, 2, 2, 3, 3, 3, Blocks.DIRT);
				BlockPos centre = scene.abs(3, 3, 3);
				// Looking down steeply: the horizontal plane
				p.setXRot(60.0F);
				p.setYRot(-90.0F);
				p.gameMode.destroyBlock(centre);
				run(p);
				helper.assertTrue(planeGone(scene, cube, centre, Direction.Axis.Y), "looking down: the horizontal plane");
				// Level, facing east (yaw -90): across the x axis
				for (BlockPos pos : cube) scene.setAbs(pos, Blocks.DIRT.defaultBlockState());
				WideDig.forget(p);
				p.setXRot(0.0F);
				p.setYRot(-90.0F);
				p.gameMode.destroyBlock(centre);
				run(p);
				helper.assertTrue(planeGone(scene, cube, centre, Direction.Axis.X), "facing east: across the x axis");
				// Facing south: across the z axis; a face of another block is not this block's face
				for (BlockPos pos : cube) scene.setAbs(pos, Blocks.DIRT.defaultBlockState());
				ManaService.fill(p);
				p.setYRot(0.0F);
				face(p, centre.offset(9, 0, 0), Direction.UP);
				p.gameMode.destroyBlock(centre);
				run(p);
				helper.assertTrue(planeGone(scene, cube, centre, Direction.Axis.Z), "facing south, a stale face of another block: across the z axis");
				// Exactly 45 degrees is not steeper
				for (BlockPos pos : cube) scene.setAbs(pos, Blocks.DIRT.defaultBlockState());
				WideDig.forget(p);
				p.setXRot(45.0F);
				p.setYRot(-90.0F);
				p.gameMode.destroyBlock(centre);
				run(p);
				helper.assertTrue(planeGone(scene, cube, centre, Direction.Axis.X), "45 degrees: still by the facing");
			} finally {
				done(scene, p);
			}
		});
		helper.succeed();
	}

	/**
	 * One passing neighbour is dug for nothing (the price is for two or more), none is no swing at all; a lone block is only itself.
	 */
	@GameTest
	public void oneNeighbourIsFreeAndNoneIsNothing(GameTestHelper helper) {
		withDig(helper, () -> {
			BlockScene scene = new BlockScene(helper);
			FakePlayer p = digger(helper, GameType.SURVIVAL);
			try {
				BlockPos centre = scene.set(3, 3, 3, Blocks.DIRT);
				BlockPos one = scene.set(3, 4, 3, Blocks.DIRT);
				face(p, centre, Direction.WEST);
				p.gameMode.destroyBlock(centre);
				run(p);
				helper.assertTrue(scene.air(one), "the one neighbour went");
				helper.assertValueEqual(ManaService.centi(p), 1000, Component.literal("for nothing"));
				// Two: the price
				BlockPos c2 = scene.set(3, 3, 5, Blocks.DIRT);
				BlockPos a = scene.set(3, 4, 5, Blocks.DIRT);
				BlockPos b = scene.set(3, 2, 5, Blocks.DIRT);
				face(p, c2, Direction.WEST);
				p.gameMode.destroyBlock(c2);
				run(p);
				helper.assertTrue(scene.air(a) && scene.air(b), "both went");
				helper.assertValueEqual(ManaService.centi(p), 1000 - SWING, Component.literal("the price of two neighbours"));
				// None
				ManaService.fill(p);
				BlockPos alone = scene.set(3, 3, 7, Blocks.DIRT);
				face(p, alone, Direction.WEST);
				p.gameMode.destroyBlock(alone);
				helper.assertValueEqual(BlockBreaker.jobsOf(p).size(), 0, Component.literal("no job"));
				helper.assertValueEqual(ManaService.centi(p), 1000, Component.literal("and no price"));
			} finally {
				done(scene, p);
			}
		});
		helper.succeed();
	}

	/**
	 * Under the line the swing is the one block (weak): 3.05 cannot pay 0.06 and stay at 3.00, so nothing is dug but the middle block and
	 * nothing is taken; the player reads the hourly line once. Back over the line plus 10% it digs again.
	 */
	@GameTest
	public void weakDigsOnlyTheCentre(GameTestHelper helper) {
		withDig(helper, () -> {
			BlockScene scene = new BlockScene(helper);
			TestUtil.Connected c = TestUtil.connect(helper);
			ServerPlayer p = c.player();
			p.setGameMode(GameType.SURVIVAL);
			p.setItemSlot(EquipmentSlot.MAINHAND, TestUtil.master(helper, "earth_rumble", p.nameAndId()));
			try {
				List<BlockPos> cube = scene.cube(2, 2, 2, 3, 3, 3, Blocks.DIRT);
				BlockPos centre = scene.abs(3, 3, 3);
				ManaService.set(p, 305);
				c.sent();
				CueLog.heard(p);
				face(p, centre, Direction.WEST);
				p.gameMode.destroyBlock(centre);
				helper.assertValueEqual(BlockBreaker.jobsOf(p).size(), 0, Component.literal("no job"));
				run(p);
				helper.assertValueEqual(scene.count(cube, Blocks.DIRT), 26, Component.literal("only the centre"));
				helper.assertValueEqual(ManaService.centi(p), 305, Component.literal("nothing taken"));
				helper.assertTrue(DripService.isWeak(p, POWER), "weak");
				helper.assertTrue(TestUtil.Connected.only(c.sent(), ClientboundSystemChatPacket.class).stream().noneMatch(ClientboundSystemChatPacket::overlay),
					"no line on the action bar");
				helper.assertValueEqual(CueLog.heard(p), List.of(Cue.NOT_ENOUGH), Component.literal("the hourly cue"));
				// 3.99 is still weak, 4.00 is not
				BlockPos second = scene.abs(3, 3, 3);
				scene.setAbs(second, Blocks.DIRT.defaultBlockState());
				ManaService.set(p, 399);
				face(p, second, Direction.WEST);
				p.gameMode.destroyBlock(second);
				run(p);
				helper.assertValueEqual(scene.count(cube, Blocks.DIRT), 26, Component.literal("still only the centre at 3.99"));
				scene.setAbs(second, Blocks.DIRT.defaultBlockState());
				ManaService.set(p, 400);
				face(p, second, Direction.WEST);
				p.gameMode.destroyBlock(second);
				run(p);
				helper.assertValueEqual(scene.count(cube, Blocks.DIRT), 18, Component.literal("at 4.00 the plane is dug"));
				helper.assertValueEqual(ManaService.centi(p), 400 - SWING, Component.literal("and paid"));
			} finally {
				done(scene, p);
				c.leave();
			}
		});
		helper.succeed();
	}

	/** On his knees the swing is the one block and costs nothing. */
	@GameTest
	public void sneakingDigsOneBlockForFree(GameTestHelper helper) {
		withDig(helper, () -> {
			BlockScene scene = new BlockScene(helper);
			FakePlayer p = digger(helper, GameType.SURVIVAL);
			try {
				List<BlockPos> cube = scene.cube(2, 2, 2, 3, 3, 3, Blocks.DIRT);
				p.setShiftKeyDown(true);
				face(p, scene.abs(3, 3, 3), Direction.WEST);
				p.gameMode.destroyBlock(scene.abs(3, 3, 3));
				helper.assertValueEqual(BlockBreaker.jobsOf(p).size(), 0, Component.literal("no job"));
				run(p);
				helper.assertValueEqual(scene.count(cube, Blocks.DIRT), 26, Component.literal("one block"));
				helper.assertValueEqual(ManaService.centi(p), 1000, Component.literal("free"));
			} finally {
				done(scene, p);
			}
		});
		helper.succeed();
	}

	/**
	 * What the shovel does not dig: suspicious sand (it keeps a block entity and is no ground of the tag) and a chest are skipped, the
	 * six of dirt go and are paid for as a swing; the rule for a block that is taken for ground but has a block entity, or cannot be
	 * broken, is no too.
	 */
	@GameTest
	public void whatTheShovelDoesNotDigIsSkipped(GameTestHelper helper) {
		withDig(helper, () -> {
			BlockScene scene = new BlockScene(helper);
			FakePlayer p = digger(helper, GameType.SURVIVAL);
			try {
				List<BlockPos> cube = scene.cube(2, 2, 2, 3, 3, 3, Blocks.DIRT);
				BlockPos centre = scene.abs(3, 3, 3);
				// The plane across x: y and z vary
				BlockPos sand = scene.set(3, 4, 3, Blocks.SUSPICIOUS_SAND);
				BlockPos chest = scene.set(3, 2, 3, Blocks.CHEST);
				BlockPos powder = scene.set(3, 3, 2, Blocks.CONCRETE_POWDER.white());
				BlockPos farmland = scene.set(3, 3, 4, Blocks.FARMLAND);
				face(p, centre, Direction.WEST);
				p.gameMode.destroyBlock(centre);
				run(p);
				helper.assertTrue(scene.is(sand, Blocks.SUSPICIOUS_SAND) && scene.is(chest, Blocks.CHEST) && scene.is(powder, Blocks.CONCRETE_POWDER.white())
					&& scene.is(farmland, Blocks.FARMLAND), "suspicious sand, a chest, concrete powder and farmland stand");
				int dirtOnPlane = 0;
				for (BlockPos pos : cube) {
					if (pos.getX() == centre.getX() && scene.air(pos)) dirtOnPlane++;
				}
				helper.assertValueEqual(dirtOnPlane, 5, Component.literal("the centre and the four corners that were dirt: five on the plane gone"));
				helper.assertValueEqual(ManaService.centi(p), 1000 - SWING, Component.literal("paid as a swing"));

				// The rules, put to blocks the tag does not hold
				BlockPos spot = scene.abs(6, 3, 3);
				BlockState chestState = Blocks.CHEST.defaultBlockState();
				helper.assertFalse(WideDig.digs(scene.level, p, spot, chestState, true), "a block with a block entity is not dug even if it were ground");
				helper.assertFalse(WideDig.digs(scene.level, p, spot, Blocks.BEDROCK.defaultBlockState(), true), "nor one that cannot be broken");
				helper.assertFalse(WideDig.digs(scene.level, p, spot, Blocks.AIR.defaultBlockState(), true), "nor air");
				helper.assertFalse(WideDig.digs(scene.level, p, spot, Blocks.DIRT.defaultBlockState(), false), "nor what is no ground");
				helper.assertTrue(WideDig.digs(scene.level, p, spot, Blocks.DIRT.defaultBlockState(), true), "but dirt is");
			} finally {
				done(scene, p);
			}
		});
		helper.succeed();
	}

	/** The seams of the node: a guard that closes a block (the obelisk of 0.2.7 will) keeps the 3x3 off it. */
	@GameTest
	public void aGuardClosesABlockToTheNode(GameTestHelper helper) {
		withDig(helper, () -> {
			BlockScene scene = new BlockScene(helper);
			FakePlayer p = digger(helper, GameType.SURVIVAL);
			BlockPos closed = scene.abs(3, 4, 3);
			BlockGuards.Guard guard = (level, player, pos, state) -> pos.equals(closed) ? "veldar.trench.reason.stone" : null;
			BlockGuards.register(BlockGuards.Scope.ALL, guard);
			try {
				List<BlockPos> cube = scene.cube(2, 2, 2, 3, 3, 3, Blocks.DIRT);
				face(p, scene.abs(3, 3, 3), Direction.WEST);
				p.gameMode.destroyBlock(scene.abs(3, 3, 3));
				run(p);
				helper.assertTrue(scene.is(closed, Blocks.DIRT), "the closed block stands");
				helper.assertValueEqual(scene.count(cube, Blocks.DIRT), 19, Component.literal("the other seven of the plane went (the plane is 9: the centre, seven, the closed one)"));
			} finally {
				BlockGuards.unregister(guard);
				done(scene, p);
			}
		});
		helper.succeed();
	}

	/**
	 * A swing whose neighbours a claim mod refuses (its BEFORE listener says no) is not paid for if it dug none of them: the drop taken at the
	 * swing comes back when the job ends. A swing that dug even one neighbour stays paid.
	 */
	@GameTest
	public void aSwingThatDugNothingGivesItsDropBack(GameTestHelper helper) {
		withDig(helper, () -> {
			BlockScene scene = new BlockScene(helper);
			FakePlayer p = digger(helper, GameType.SURVIVAL);
			try {
				List<BlockPos> cube = scene.cube(2, 2, 2, 3, 3, 3, Blocks.DIRT);
				BlockPos centre = scene.abs(3, 3, 3);
				for (BlockPos pos : cube) {
					if (pos.getX() == centre.getX() && !pos.equals(centre)) scene.refuse(pos);
				}
				face(p, centre, Direction.WEST);
				helper.assertTrue(p.gameMode.destroyBlock(centre), "the centre breaks");
				helper.assertValueEqual(ManaService.centi(p), 1000 - SWING, Component.literal("paid at the swing"));
				run(p);
				helper.assertValueEqual(scene.count(cube, Blocks.DIRT), 26, Component.literal("only the centre is gone: the eight were refused"));
				helper.assertValueEqual(ManaService.centi(p), 1000, Component.literal("and the drop came back"));
				helper.assertValueEqual(ManaStats.spentCenti(p.getUUID(), POWER), 0L, Component.literal("accounted as nothing"));

				// Seven refused, one dug: the swing is paid for
				List<BlockPos> second = scene.cube(5, 2, 2, 3, 3, 3, Blocks.DIRT);
				BlockPos centre2 = scene.abs(6, 3, 3);
				BlockPos allowed = scene.abs(6, 4, 3);
				for (BlockPos pos : second) {
					if (pos.getX() == centre2.getX() && !pos.equals(centre2) && !pos.equals(allowed)) scene.refuse(pos);
				}
				WideDig.forget(p);
				face(p, centre2, Direction.WEST);
				p.gameMode.destroyBlock(centre2);
				run(p);
				helper.assertTrue(scene.air(allowed), "the one neighbour that was let through went");
				helper.assertValueEqual(scene.count(second, Blocks.DIRT), 25, Component.literal("the centre and that one are gone"));
				helper.assertValueEqual(ManaService.centi(p), 1000 - SWING, Component.literal("and the swing is paid"));
			} finally {
				done(scene, p);
			}
		});
		helper.succeed();
	}

	/**
	 * The faces are kept per player: Боря, an ordinary player, starts on the same block after Аня has (she from the west, he from above),
	 * and her swing still digs the plane of her own face (across x), not of the last face the server heard (across y); both look south,
	 * which would give the plane across z.
	 */
	@GameTest
	public void eachPlayersFaceIsHisOwn(GameTestHelper helper) {
		withDig(helper, () -> {
			BlockScene scene = new BlockScene(helper);
			FakePlayer anya = digger(helper, GameType.SURVIVAL);
			FakePlayer borya = TestUtil.fakePlayer(helper, GameType.SURVIVAL);
			try {
				List<BlockPos> cube = scene.cube(2, 2, 2, 3, 3, 3, Blocks.DIRT);
				BlockPos centre = scene.abs(3, 3, 3);
				for (FakePlayer p : List.of(anya, borya)) {
					p.setXRot(0.0F);
					p.setYRot(0.0F);
				}
				face(anya, centre, Direction.WEST);
				face(borya, centre, Direction.UP);
				helper.assertTrue(anya.gameMode.destroyBlock(centre), "Аня's swing breaks the middle block");
				run(anya);
				helper.assertTrue(planeGone(scene, cube, centre, Direction.Axis.X), "Аня's plane is across the x axis: " + scene.count(cube, Blocks.DIRT) + " left");
				// Without a face of her own for the block, the look decides (south: across z), though Боря's UP is still the last the server heard
				for (BlockPos pos : cube) scene.setAbs(pos, Blocks.DIRT.defaultBlockState());
				ManaService.fill(anya);
				anya.gameMode.destroyBlock(centre);
				run(anya);
				helper.assertTrue(planeGone(scene, cube, centre, Direction.Axis.Z), "her face is used up: south, across the z axis: " + scene.count(cube, Blocks.DIRT) + " left");
			} finally {
				WideDig.forget(borya);
				done(scene, anya, borya);
			}
		});
		helper.succeed();
	}

	/**
	 * What the world lets the player do counts when the swing is priced, not only when the node breaks a block: with the world border closed
	 * round the middle block alone, none of the eight neighbours is dug, so no job is made and nothing is paid (destroyBlock itself would not
	 * ask the border for the middle block, and the node would skip the others one by one, after the price).
	 */
	@GameTest
	public void theWorldBorderKeepsNeighboursOutOfThePrice(GameTestHelper helper) {
		withDig(helper, () -> {
			BlockScene scene = new BlockScene(helper);
			FakePlayer p = digger(helper, GameType.SURVIVAL);
			try {
				List<BlockPos> cube = scene.cube(2, 2, 2, 3, 3, 3, Blocks.DIRT);
				BlockPos centre = scene.abs(3, 3, 3);
				scene.withBorder(centre.getX() + 0.5, centre.getZ() + 0.5, 1.0, () -> {
					helper.assertTrue(scene.level.mayInteract(p, centre) && !scene.level.mayInteract(p, centre.east()), "the border holds the middle column alone");
					face(p, centre, Direction.UP);
					helper.assertTrue(p.gameMode.destroyBlock(centre), "the middle block breaks");
					helper.assertValueEqual(BlockBreaker.jobsOf(p).size(), 0, Component.literal("no job: no neighbour may be dug"));
					run(p);
					helper.assertValueEqual(scene.count(cube, Blocks.DIRT), 26, Component.literal("only the centre"));
					helper.assertValueEqual(ManaService.centi(p), 1000, Component.literal("and nothing paid"));
				});
			} finally {
				done(scene, p);
			}
		});
		helper.succeed();
	}

	/** Creative and spectator pay nothing: the plane is dug in full and the Ether stays, even under the line. */
	@GameTest
	public void creativePaysNothing(GameTestHelper helper) {
		withDig(helper, () -> {
			BlockScene scene = new BlockScene(helper);
			FakePlayer p = digger(helper, GameType.CREATIVE);
			try {
				List<BlockPos> cube = scene.cube(2, 2, 2, 3, 3, 3, Blocks.DIRT);
				ManaService.set(p, 305);
				face(p, scene.abs(3, 3, 3), Direction.WEST);
				p.gameMode.destroyBlock(scene.abs(3, 3, 3));
				run(p);
				helper.assertValueEqual(scene.count(cube, Blocks.DIRT), 18, Component.literal("the plane is gone"));
				helper.assertValueEqual(ManaService.centi(p), 305, Component.literal("for nothing"));
				helper.assertFalse(DripService.isWeak(p, POWER), "and never weak");
			} finally {
				done(scene, p);
			}
		});
		helper.succeed();
	}

	/** Only the master shovel in the main hand: an ordinary shovel, or the master in the off hand or the bag, digs the one block. */
	@GameTest
	public void onlyTheMasterShovelInTheMainHandDigs(GameTestHelper helper) {
		withDig(helper, () -> {
			BlockScene scene = new BlockScene(helper);
			FakePlayer p = digger(helper, GameType.SURVIVAL);
			try {
				ItemStack master = p.getMainHandItem();
				List<BlockPos> cube = scene.cube(2, 2, 2, 3, 3, 3, Blocks.DIRT);
				p.setItemSlot(EquipmentSlot.MAINHAND, new ItemStack(Items.DIAMOND_SHOVEL));
				p.setItemSlot(EquipmentSlot.OFFHAND, master);
				face(p, scene.abs(3, 3, 3), Direction.WEST);
				p.gameMode.destroyBlock(scene.abs(3, 3, 3));
				run(p);
				helper.assertValueEqual(scene.count(cube, Blocks.DIRT), 26, Component.literal("a diamond shovel, the master in the off hand: one block"));
				p.setItemSlot(EquipmentSlot.OFFHAND, ItemStack.EMPTY);
				p.getInventory().setItem(20, master);
				scene.setAbs(scene.abs(3, 3, 3), Blocks.DIRT.defaultBlockState());
				face(p, scene.abs(3, 3, 3), Direction.WEST);
				p.gameMode.destroyBlock(scene.abs(3, 3, 3));
				run(p);
				helper.assertValueEqual(scene.count(cube, Blocks.DIRT), 26, Component.literal("the master in the bag: one block"));
				helper.assertValueEqual(ManaService.centi(p), 1000, Component.literal("nothing paid"));
			} finally {
				done(scene, p);
			}
		});
		helper.succeed();
	}

	/**
	 * Wear is the vanilla one, one for each block: the master shovel is unbreakable, so it takes none; with that taken off the stack, the
	 * swing wears it by nine (the broken block and the eight, each through destroyBlock), not by anything the power adds.
	 */
	@GameTest
	public void everyBlockWearsTheShovelByOneAsVanillaDoes(GameTestHelper helper) {
		withDig(helper, () -> {
			BlockScene scene = new BlockScene(helper);
			FakePlayer p = digger(helper, GameType.SURVIVAL);
			try {
				scene.cube(2, 2, 2, 3, 3, 3, Blocks.DIRT);
				ItemStack shovel = p.getMainHandItem();
				face(p, scene.abs(3, 3, 3), Direction.WEST);
				p.gameMode.destroyBlock(scene.abs(3, 3, 3));
				run(p);
				helper.assertValueEqual(shovel.getDamageValue(), 0, Component.literal("the master shovel is unbreakable: no wear"));
				shovel.remove(DataComponents.UNBREAKABLE);
				helper.assertTrue(shovel.isDamageableItem(), "damageable once the mark is off");
				scene.cube(2, 2, 2, 3, 3, 3, Blocks.DIRT);
				ManaService.fill(p);
				WideDig.forget(p);
				face(p, scene.abs(3, 3, 3), Direction.WEST);
				p.gameMode.destroyBlock(scene.abs(3, 3, 3));
				run(p);
				helper.assertValueEqual(shovel.getDamageValue(), 9, Component.literal("nine blocks, one wear each"));
			} finally {
				done(scene, p);
			}
		});
		helper.succeed();
	}
}
