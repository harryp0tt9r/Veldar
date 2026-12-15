package dev.veldar.test;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import com.mojang.authlib.GameProfile;

import net.minecraft.commands.CommandSourceStack;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.GlobalPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ClientboundContainerSetContentPacket;
import net.minecraft.network.protocol.game.ClientboundSoundPacket;
import net.minecraft.network.protocol.game.ClientboundSystemChatPacket;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.permissions.LevelBasedPermissionSet;
import net.minecraft.server.players.NameAndId;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.boss.enderdragon.EnderDragon;
import net.minecraft.world.entity.boss.wither.WitherBoss;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.projectile.hurtingprojectile.WitherSkull;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.LodestoneTracker;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.EndPortalBlock;
import net.minecraft.world.level.block.piston.PistonBaseBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.border.WorldBorder;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

import net.fabricmc.fabric.api.entity.FakePlayer;
import net.fabricmc.fabric.api.event.player.PlayerBlockBreakEvents;
import net.fabricmc.fabric.api.gametest.v1.GameTest;

import dev.veldar.access.AccessService;
import dev.veldar.access.Reconciler;
import dev.veldar.artifact.Grant;
import dev.veldar.data.HearthData;
import dev.veldar.hearth.HearthService;
import dev.veldar.hearth.HearthStatus;
import dev.veldar.item.VeldarBlocks;
import dev.veldar.item.VeldarItems;
import dev.veldar.text.AdminChannel;
import dev.veldar.text.Cues.Cue;
import dev.veldar.text.Texts;

/**
 * Последний Очаг (§10, A54, design §11 rows of 0.1.13): one lit Hearth per server, lit by anyone holding the item where
 * none burns, put out only by its keeper or an admin, and exactly one item whatever the game mode and the drop rule;
 * explosions, pistons, withers and the dragon; status, /veldar hearth and the lodestar's pointer. The Hearth data is
 * shared by every test: each test mutates, asserts and restores it in one step (TestUtil.withHearth).
 */
public class HearthGameTest {
	// Places in the test area, away from where test players stand (2.5, 1, 2.5)
	private static final BlockPos A = new BlockPos(5, 1, 5);
	private static final BlockPos B = new BlockPos(5, 1, 1);
	private static final BlockPos C = new BlockPos(1, 1, 5);

	// Hearth breaks a default-phase BEFORE listener saw, and Hearth breaks that were cancelled: the gate runs ahead of the
	// default phase (VLD-027), so a refused break reaches no other listener
	private static final Set<BlockPos> SEEN_BY_DEFAULT = ConcurrentHashMap.newKeySet();
	private static final Set<BlockPos> CANCELLED = ConcurrentHashMap.newKeySet();

	static {
		PlayerBlockBreakEvents.BEFORE.register((level, player, pos, state, blockEntity) -> {
			if (state.is(VeldarBlocks.LAST_HEARTH)) SEEN_BY_DEFAULT.add(pos.immutable());
			return true;
		});
		PlayerBlockBreakEvents.CANCELED.register((level, player, pos, state, blockEntity) -> {
			if (state.is(VeldarBlocks.LAST_HEARTH)) CANCELLED.add(pos.immutable());
		});
	}

	/**
	 * A SURVIVAL player lights the Hearth: the point and the keeper are kept, the item is used up, admins and the log are
	 * told. A connected player hears the bind sound and reads no line.
	 */
	@GameTest
	public void placeBinds(GameTestHelper helper) {
		ServerLevel level = helper.getLevel();
		MinecraftServer server = level.getServer();
		FakePlayer keeper = TestUtil.fakePlayer(helper, GameType.SURVIVAL);
		TestUtil.Connected b = TestUtil.connect(helper);
		try {
			TestUtil.withHearth(helper, () -> {
				HearthService.clear(server);
				helper.assertValueEqual(HearthService.status(server), HearthStatus.NONE, Component.literal("no Hearth before"));
				keeper.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(VeldarItems.LAST_HEARTH));
				InteractionResult result = place(helper, keeper, A);
				helper.assertTrue(result.consumesAction(), "placed: " + result);
				helper.assertBlockPresent(VeldarBlocks.LAST_HEARTH, A);
				GlobalPos point = point(helper, A);
				helper.assertValueEqual(HearthData.get(server).point(), Optional.of(point), Component.literal("point"));
				helper.assertValueEqual(HearthService.keeper(server), Optional.of(Grant.of(keeper)), Component.literal("keeper"));
				helper.assertValueEqual(HearthService.status(server), new HearthStatus.Valid(point), Component.literal("status"));
				helper.assertTrue(keeper.getMainHandItem().isEmpty(), "the item is used up in survival: " + keeper.getMainHandItem());
				helper.assertTrue(AdminChannel.recent().contains("Последний Очаг: разожжён, " + where(helper, A) + ", хранитель - "
					+ keeper.getPlainTextName() + "."), "admins and the log told: " + AdminChannel.recent());

				// Put out by its keeper, then lit by another (connected, survival) player: chat and sound
				helper.assertTrue(keeper.gameMode.destroyBlock(helper.absolutePos(A)), "the keeper puts it out");
				discardHearthItems(helper, A);
				ServerPlayer player = b.player();
				player.setGameMode(GameType.SURVIVAL);
				player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(VeldarItems.LAST_HEARTH));
				b.sent();
				helper.assertTrue(place(helper, player, B).consumesAction(), "the second player lights it where none burns");
				List<Object> sent = b.sent();
				helper.assertValueEqual(chats(sent), List.of(), Component.literal("no line: the bind sound is the confirmation"));
				helper.assertTrue(sounds(sent).contains("minecraft:block.respawn_anchor.set_spawn 0.7 1.0"), "the bind sound: " + sounds(sent));
				helper.assertValueEqual(HearthService.point(server), Optional.of(point(helper, B)), Component.literal("new point"));
				helper.assertValueEqual(HearthService.keeper(server), Optional.of(Grant.of(player)), Component.literal("new keeper"));
			});
		} finally {
			discardHearthItems(helper, A);
			b.leave();
			keeper.getInventory().clearContent();
		}
		helper.succeed();
	}

	/**
	 * While a Hearth is Valid a second one is refused, for anyone (a creative admin too): FAIL, the block is not placed,
	 * the item stays, the point is unchanged; the player reads where it burns and gets the slots sent again (the client
	 * predicted the placement).
	 */
	@GameTest
	public void secondPlacementRefused(GameTestHelper helper) {
		MinecraftServer server = helper.getLevel().getServer();
		FakePlayer first = TestUtil.fakePlayer(helper, GameType.SURVIVAL);
		FakePlayer admin = TestUtil.fakePlayer(helper, GameType.CREATIVE);
		TestUtil.Connected b = TestUtil.connect(helper);
		TestUtil.op(server, admin.nameAndId(), LevelBasedPermissionSet.GAMEMASTER);
		try {
			TestUtil.withHearth(helper, () -> {
				HearthService.clear(server);
				first.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(VeldarItems.LAST_HEARTH));
				helper.assertTrue(place(helper, first, A).consumesAction(), "the first is lit");

				ServerPlayer player = b.player();
				player.setGameMode(GameType.SURVIVAL);
				player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(VeldarItems.LAST_HEARTH));
				b.sent();
				InteractionResult refused = place(helper, player, B);
				helper.assertFalse(refused.consumesAction(), "a second one is refused: " + refused);
				helper.assertBlockPresent(Blocks.AIR, B);
				helper.assertTrue(player.getMainHandItem().is(VeldarItems.LAST_HEARTH) && player.getMainHandItem().getCount() == 1,
					"the item stays: " + player.getMainHandItem());
				List<Object> sent = b.sent();
				helper.assertValueEqual(chats(sent), List.of(), Component.literal("no line: the refusal is a sound"));
				helper.assertTrue(sounds(sent).contains("minecraft:block.note_block.bass 0.8 0.6"), "the REFUSE cue: " + sounds(sent));
				helper.assertFalse(TestUtil.Connected.only(sent, ClientboundContainerSetContentPacket.class).isEmpty(), "slots sent again");

				admin.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(VeldarItems.LAST_HEARTH));
				helper.assertFalse(place(helper, admin, C).consumesAction(), "an admin in creative is refused as well");
				helper.assertBlockPresent(Blocks.AIR, C);
				helper.assertValueEqual(HearthService.point(server), Optional.of(point(helper, A)), Component.literal("the point stays"));
				helper.assertValueEqual(HearthService.keeper(server), Optional.of(Grant.of(first)), Component.literal("the keeper stays"));
			});
		} finally {
			TestUtil.deop(server, admin.nameAndId());
			b.leave();
			first.getInventory().clearContent();
			admin.getInventory().clearContent();
		}
		helper.succeed();
	}

	/**
	 * /setblock air deletes the lit Hearth (an admin's act, no item): the point stays and is Missing, and then anyone may
	 * light a new one, which takes the point and the keeper.
	 */
	@GameTest
	public void missingAllowsNewPlacement(GameTestHelper helper) {
		MinecraftServer server = helper.getLevel().getServer();
		FakePlayer first = TestUtil.fakePlayer(helper, GameType.SURVIVAL);
		FakePlayer second = TestUtil.fakePlayer(helper, GameType.SURVIVAL);
		try {
			TestUtil.withHearth(helper, () -> {
				HearthService.clear(server);
				first.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(VeldarItems.LAST_HEARTH));
				helper.assertTrue(place(helper, first, A).consumesAction(), "lit");
				BlockPos at = helper.absolutePos(A);
				TestUtil.Reply setblock = TestUtil.command(server, server.createCommandSourceStack(),
					"setblock " + at.getX() + " " + at.getY() + " " + at.getZ() + " air");
				helper.assertTrue(setblock.succeeded(), "setblock: " + setblock);
				helper.assertBlockPresent(Blocks.AIR, A);
				helper.assertValueEqual(HearthService.status(server), new HearthStatus.Missing(point(helper, A)), Component.literal("Missing"));
				helper.assertTrue(hearthItems(helper, A).isEmpty(), "setblock deletes it, no item");

				second.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(VeldarItems.LAST_HEARTH));
				helper.assertTrue(place(helper, second, B).consumesAction(), "a new one is lit where the old is missing");
				helper.assertValueEqual(HearthService.status(server), new HearthStatus.Valid(point(helper, B)), Component.literal("the new point"));
				helper.assertValueEqual(HearthService.keeper(server), Optional.of(Grant.of(second)), Component.literal("the new keeper"));
			});
		} finally {
			first.getInventory().clearContent();
			second.getInventory().clearContent();
		}
		helper.succeed();
	}

	/**
	 * Any dimension (an assumption of 0.1.13, the user may narrow it): a SURVIVAL player lights the Hearth in the nether,
	 * online lodestars point there, and one per server holds across dimensions: a placement in the overworld is refused
	 * with the nether point named. The nether blocks are put back in the same step.
	 */
	@GameTest
	public void anyDimension(GameTestHelper helper) {
		MinecraftServer server = helper.getLevel().getServer();
		ServerLevel nether = server.getLevel(Level.NETHER);
		BlockPos at = new BlockPos(-40, 100, 40);
		BlockState atBefore = nether.getBlockState(at);
		BlockState belowBefore = nether.getBlockState(at.below());
		NameAndId who = TestUtil.player();
		FakePlayer keeper = FakePlayer.get(nether, new GameProfile(who.id(), who.name()));
		keeper.setGameMode(GameType.SURVIVAL);
		TestUtil.Connected b = TestUtil.connect(helper);
		try {
			TestUtil.withHearth(helper, () -> {
				HearthService.clear(server);
				ServerPlayer player = b.player();
				player.setGameMode(GameType.SURVIVAL);
				player.getInventory().setItem(10, new ItemStack(VeldarItems.LODESTAR));
				nether.setBlockAndUpdate(at.below(), Blocks.NETHERRACK.defaultBlockState());
				nether.setBlockAndUpdate(at, Blocks.AIR.defaultBlockState());
				keeper.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(VeldarItems.LAST_HEARTH));
				BlockHitResult hit = new BlockHitResult(Vec3.atCenterOf(at.below()).add(0, 0.5, 0), Direction.UP, at.below(), false);
				InteractionResult result = keeper.gameMode.useItemOn(keeper, nether, keeper.getMainHandItem(), InteractionHand.MAIN_HAND, hit);
				helper.assertTrue(result.consumesAction(), "lit in the nether: " + result);
				GlobalPos point = GlobalPos.of(Level.NETHER, at);
				helper.assertValueEqual(HearthService.status(server), new HearthStatus.Valid(point), Component.literal("valid in the nether"));
				helper.assertValueEqual(HearthService.keeper(server), Optional.of(Grant.of(keeper)), Component.literal("keeper"));
				assertTracker(helper, new LodestoneTracker(Optional.of(point), false), player.getInventory().getItem(10), "pointed at the nether");

				player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(VeldarItems.LAST_HEARTH));
				b.sent();
				InteractionResult refused = place(helper, player, B);
				helper.assertFalse(refused.consumesAction(), "a second one in another dimension is refused: " + refused);
				helper.assertBlockPresent(Blocks.AIR, B);
				helper.assertTrue(player.getMainHandItem().is(VeldarItems.LAST_HEARTH), "the item stays: " + player.getMainHandItem());
				List<Object> refusedSent = b.sent();
				helper.assertValueEqual(chats(refusedSent), List.of(), Component.literal("no line: the refusal is a sound"));
				helper.assertTrue(sounds(refusedSent).contains("minecraft:block.note_block.bass 0.8 0.6"), "the REFUSE cue: " + sounds(refusedSent));
				helper.assertValueEqual(HearthService.status(server), new HearthStatus.Valid(point), Component.literal("the nether one burns on"));
			});
		} finally {
			nether.setBlockAndUpdate(at, atBefore);
			nether.setBlockAndUpdate(at.below(), belowBefore);
			b.player().getInventory().clearContent();
			b.leave();
			keeper.getInventory().clearContent();
		}
		helper.succeed();
	}

	/**
	 * Not in the End (assumption 17.10: the dragon respawn and the exit podium remove blocks there without any event): a
	 * SURVIVAL player is refused with the End line, the item stays, nothing is lit. The Hearth block counts in the
	 * motion-blocking heightmaps (it is in #minecraft:blocks_motion_no_leaves), so the surface above it is its top.
	 */
	@GameTest
	public void endRefusedAndHeightmap(GameTestHelper helper) {
		MinecraftServer server = helper.getLevel().getServer();
		ServerLevel end = server.getLevel(Level.END);
		helper.assertTrue(end != null, "the end exists");
		BlockPos at = new BlockPos(700, 90, 700);
		BlockState atBefore = end.getBlockState(at);
		BlockState belowBefore = end.getBlockState(at.below());
		TestUtil.Connected b = TestUtil.connect(helper);
		try {
			TestUtil.withHearth(helper, () -> {
				HearthService.clear(server);
				ServerPlayer player = b.player();
				player.setGameMode(GameType.SURVIVAL);
				player.teleportTo(end, at.getX() + 0.5, at.getY() + 1, at.getZ() + 2.5, java.util.Set.of(), 0F, 0F, false);
				end.setBlockAndUpdate(at.below(), Blocks.END_STONE.defaultBlockState());
				end.setBlockAndUpdate(at, Blocks.AIR.defaultBlockState());
				player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(VeldarItems.LAST_HEARTH));
				b.sent();
				CueLog.heard(player);
				BlockHitResult hit = new BlockHitResult(Vec3.atCenterOf(at.below()).add(0, 0.5, 0), Direction.UP, at.below(), false);
				InteractionResult result = player.gameMode.useItemOn(player, end, player.getMainHandItem(), InteractionHand.MAIN_HAND, hit);
				helper.assertFalse(result.consumesAction(), "refused in the end: " + result);
				helper.assertTrue(end.getBlockState(at).isAir(), "no block in the end");
				helper.assertTrue(player.getMainHandItem().is(VeldarItems.LAST_HEARTH), "the item stays: " + player.getMainHandItem());
				helper.assertValueEqual(chats(b.sent()), List.of(), Component.literal("no line"));
				helper.assertValueEqual(CueLog.heard(player), List.of(Cue.REFUSE), Component.literal("the refusal sounds in the End"));
				helper.assertValueEqual(HearthService.status(server), HearthStatus.NONE, Component.literal("nothing lit"));

				// Heightmap: a Hearth block set on top of the end stone is the motion-blocking surface
				end.setBlockAndUpdate(at, VeldarBlocks.LAST_HEARTH.defaultBlockState());
				helper.assertValueEqual(end.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, at.getX(), at.getZ()), at.getY() + 1,
					Component.literal("surface above the Hearth"));
			});
		} finally {
			end.setBlockAndUpdate(at, atBefore);
			end.setBlockAndUpdate(at.below(), belowBefore);
			b.player().getInventory().clearContent();
			b.leave();
		}
		helper.succeed();
	}

	/**
	 * A nether portal the game builds for a traveller (PortalForcer.createPortal) never writes over a Hearth block: a
	 * spot whose frame floor holds one is passed over for the next one, and the fallback platform, built where no spot
	 * is found, leaves the Hearth blocks standing (the lit point and an unlit block in the opening). In the end, far from
	 * its island, with the border closed round each scene so the forcer looks nowhere else; the blocks and the border
	 * are put back in the same step.
	 */
	@GameTest
	public void portalSparesHearth(GameTestHelper helper) {
		MinecraftServer server = helper.getLevel().getServer();
		ServerLevel end = server.getLevel(Level.END);
		helper.assertTrue(end != null, "the end exists");
		WorldBorder border = end.getWorldBorder();
		double centerX = border.getCenterX();
		double centerZ = border.getCenterZ();
		double size = border.getSize();
		BlockPos floor = new BlockPos(500, 99, 500);
		BlockPos platform = new BlockPos(520, 100, 500);
		Map<BlockPos, BlockState> before = new HashMap<>();
		for (BlockPos pos : BlockPos.betweenClosed(floor.offset(-2, -1, -2), floor.offset(8, 6, 7))) before.put(pos.immutable(), end.getBlockState(pos));
		for (BlockPos pos : BlockPos.betweenClosed(platform.offset(-2, -2, -2), platform.offset(3, 4, 2))) before.put(pos.immutable(), end.getBlockState(pos));
		BlockState hearth = VeldarBlocks.LAST_HEARTH.defaultBlockState();
		try {
			TestUtil.withHearth(helper, () -> {
				// A stone floor 6 by 5 in the void, the lit Hearth in it: the nearest spots would lay the frame's floor row on the
				// Hearth; the forcer takes the nearest spot whose floor is all stone instead
				for (BlockPos pos : BlockPos.betweenClosed(floor, floor.offset(5, 0, 4))) end.setBlockAndUpdate(pos, Blocks.STONE.defaultBlockState());
				BlockPos lit = floor.offset(1, 0, 2);
				end.setBlockAndUpdate(lit, hearth);
				GlobalPos point = GlobalPos.of(Level.END, lit);
				HearthService.bind(server, point, Grant.of(TestUtil.player()));
				border.setCenter(floor.getX() + 3, floor.getZ() + 3);
				border.setSize(6);
				Optional<BlockPos> found = end.getPortalForcer().createPortal(lit.above(), Direction.Axis.X).map(rectangle -> rectangle.minCorner);
				helper.assertValueEqual(found, Optional.of(floor.offset(3, 1, 2)), Component.literal("the spot past the Hearth"));
				helper.assertTrue(end.getBlockState(lit).is(VeldarBlocks.LAST_HEARTH), "the Hearth stays: " + end.getBlockState(lit));
				helper.assertTrue(end.getBlockState(floor.offset(2, 0, 2)).is(Blocks.OBSIDIAN), "control: the frame's floor is obsidian");
				helper.assertValueEqual(HearthService.status(server), new HearthStatus.Valid(point), Component.literal("valid after the portal"));

				// A border one column wide: no spot at all, so the forcer builds its platform (obsidian under, air over, three
				// wide) and the frame where the traveller comes out; the lit Hearth is in its floor, an unlit one in the opening
				BlockPos under = platform.below();
				BlockPos opening = platform.east();
				end.setBlockAndUpdate(under, hearth);
				end.setBlockAndUpdate(opening, hearth);
				GlobalPos underPoint = GlobalPos.of(Level.END, under);
				HearthService.bind(server, underPoint, Grant.of(TestUtil.player()));
				border.setCenter(platform.getX() + 0.5, platform.getZ() + 0.5);
				border.setSize(1);
				Optional<BlockPos> fallback = end.getPortalForcer().createPortal(platform, Direction.Axis.X).map(rectangle -> rectangle.minCorner);
				helper.assertValueEqual(fallback, Optional.of(platform), Component.literal("the platform where the traveller comes out"));
				helper.assertTrue(end.getBlockState(under).is(VeldarBlocks.LAST_HEARTH), "the lit Hearth under the platform stays: " + end.getBlockState(under));
				helper.assertTrue(end.getBlockState(opening).is(VeldarBlocks.LAST_HEARTH), "the Hearth in the opening stays: " + end.getBlockState(opening));
				helper.assertTrue(end.getBlockState(platform.west()).is(Blocks.OBSIDIAN), "control: the frame stands");
				helper.assertTrue(end.getBlockState(under.north()).is(Blocks.OBSIDIAN), "control: the platform stands");
				helper.assertValueEqual(HearthService.status(server), new HearthStatus.Valid(underPoint), Component.literal("valid after the platform"));
			});
		} finally {
			border.setCenter(centerX, centerZ);
			border.setSize(size);
			before.forEach((pos, state) -> end.setBlock(pos, state, Block.UPDATE_CLIENTS));
		}
		helper.succeed();
	}

	/**
	 * The end's arrival platform (EndPlatformFeature.createEndPlatform), built round END_SPAWN_POINT for anything that
	 * enters an end portal, destroys every other block in its box: here an item tossed into a portal in the overworld. The
	 * lit Hearth in the air of the box and an unlit one in its floor stay, no Hearth item drops, the status stays Valid;
	 * the platform itself is built (control: a stone in the box is gone, the floor is obsidian). The blocks are put back
	 * and the dropped items removed in the same step.
	 */
	@GameTest
	public void endPlatformSparesHearth(GameTestHelper helper) {
		MinecraftServer server = helper.getLevel().getServer();
		ServerLevel end = server.getLevel(Level.END);
		helper.assertTrue(end != null, "the end exists");
		BlockPos center = ServerLevel.END_SPAWN_POINT.below();
		AABB box = new AABB(center).inflate(4);
		Map<BlockPos, BlockState> before = new HashMap<>();
		for (BlockPos pos : BlockPos.betweenClosed(center.offset(-3, -2, -3), center.offset(3, 3, 3))) before.put(pos.immutable(), end.getBlockState(pos));
		BlockState hearth = VeldarBlocks.LAST_HEARTH.defaultBlockState();
		try {
			TestUtil.withHearth(helper, () -> {
				BlockPos lit = center.offset(1, 0, 1);
				BlockPos floor = center.offset(-1, -1, -1);
				BlockPos stone = center.offset(2, 1, 2);
				end.setBlockAndUpdate(lit, hearth);
				end.setBlockAndUpdate(floor, hearth);
				end.setBlockAndUpdate(stone, Blocks.STONE.defaultBlockState());
				end.setBlockAndUpdate(center.below(), Blocks.AIR.defaultBlockState());
				GlobalPos point = GlobalPos.of(Level.END, lit);
				HearthService.bind(server, point, Grant.of(TestUtil.player()));
				helper.assertValueEqual(HearthService.status(server), new HearthStatus.Valid(point), Component.literal("valid before the portal"));

				ServerLevel overworld = server.overworld();
				ItemEntity traveller = new ItemEntity(overworld, 0.5, 64, 0.5, new ItemStack(Items.DIRT));
				((EndPortalBlock) Blocks.END_PORTAL).getPortalDestination(overworld, traveller, BlockPos.ZERO.above(64));

				helper.assertTrue(end.getBlockState(lit).is(VeldarBlocks.LAST_HEARTH), "the lit Hearth in the box stays: " + end.getBlockState(lit));
				helper.assertTrue(end.getBlockState(floor).is(VeldarBlocks.LAST_HEARTH), "the Hearth in the floor stays: " + end.getBlockState(floor));
				helper.assertTrue(end.getBlockState(stone).isAir(), "control: the platform clears its box: " + end.getBlockState(stone));
				helper.assertTrue(end.getBlockState(center.below()).is(Blocks.OBSIDIAN), "control: the platform's floor is obsidian");
				List<ItemEntity> hearthItems = end.getEntitiesOfClass(ItemEntity.class, box, item -> item.getItem().is(VeldarItems.LAST_HEARTH));
				helper.assertTrue(hearthItems.isEmpty(), "no Hearth item drops: " + hearthItems);
				helper.assertValueEqual(HearthService.status(server), new HearthStatus.Valid(point), Component.literal("valid after the platform"));
			});
		} finally {
			before.forEach((pos, state) -> end.setBlock(pos, state, Block.UPDATE_CLIENTS));
			end.getEntitiesOfClass(ItemEntity.class, box, item -> true).forEach(ItemEntity::discard);
		}
		helper.succeed();
	}

	/**
	 * The break gate: a stranger cannot put the lit Hearth out, in survival or creative (the block stays, the break is
	 * cancelled before any default listener sees it, the stranger is told); the keeper can, and the loot gives exactly
	 * one item; a creative admin can, and the handler gives exactly one item; the keeper is told when an admin did it,
	 * and only the breaker's line when he did it himself. An unlit Hearth block (left by clear) is an admin's to break:
	 * a stranger and a keeper of another lit Hearth are refused, a creative admin gets exactly one item.
	 */
	@GameTest
	public void breakGate(GameTestHelper helper) {
		MinecraftServer server = helper.getLevel().getServer();
		TestUtil.Connected k = TestUtil.connect(helper);
		TestUtil.Connected s = TestUtil.connect(helper);
		FakePlayer admin = TestUtil.fakePlayer(helper, GameType.CREATIVE);
		TestUtil.op(server, admin.nameAndId(), LevelBasedPermissionSet.GAMEMASTER);
		try {
			TestUtil.withHearth(helper, () -> {
				HearthService.clear(server);
				ServerPlayer keeper = k.player();
				ServerPlayer stranger = s.player();
				keeper.setGameMode(GameType.SURVIVAL);
				stranger.setGameMode(GameType.SURVIVAL);
				BlockPos at = helper.absolutePos(A);
				light(helper, keeper, A);

				s.sent();
				CueLog.heard(stranger);
				helper.assertFalse(stranger.gameMode.destroyBlock(at), "a stranger cannot put it out");
				helper.assertBlockPresent(VeldarBlocks.LAST_HEARTH, A);
				helper.assertValueEqual(HearthService.point(server), Optional.of(point(helper, A)), Component.literal("the point stays"));
				helper.assertValueEqual(chats(s.sent()), List.of(), Component.literal("no line"));
				helper.assertValueEqual(CueLog.heard(stranger), List.of(Cue.REFUSE), Component.literal("the refusal sounds"));
				helper.assertTrue(CANCELLED.contains(at), "the break was cancelled");
				helper.assertFalse(SEEN_BY_DEFAULT.contains(at), "no default-phase listener saw the refused break");
				// Holding a master that is not theirs: StrangerGuard (default phase, registered before the gate) would refuse the
				// break with its own cue; the gate's phase runs first, so the stranger hears the Hearth's refusal once
				TestUtil.withMasters(helper, () -> {
					stranger.setItemInHand(InteractionHand.MAIN_HAND, TestUtil.master(helper, "great_serpent", TestUtil.player()));
					s.sent();
					CueLog.heard(stranger);
					helper.assertFalse(stranger.gameMode.destroyBlock(at), "a stranger with a foreign master cannot put it out");
					List<Object> sent = s.sent();
					helper.assertValueEqual(chats(sent), List.of(), Component.literal("no line"));
					helper.assertValueEqual(CueLog.heard(stranger), List.of(Cue.REFUSE), Component.literal("the gate's refusal, once: the stranger guard never ran"));
					helper.assertTrue(overlays(sent).isEmpty(), "and no line from the guard: " + overlays(sent));
					stranger.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
				}, "great_serpent");
				stranger.setGameMode(GameType.CREATIVE);
				helper.assertFalse(stranger.gameMode.destroyBlock(at), "creative is no exception");
				helper.assertBlockPresent(VeldarBlocks.LAST_HEARTH, A);
				helper.assertTrue(hearthItems(helper, A).isEmpty(), "no item from refused breaks");

				k.sent();
				CueLog.heard(keeper);
				helper.assertTrue(keeper.gameMode.destroyBlock(at), "the keeper puts it out");
				helper.assertValueEqual(chats(k.sent()), List.of(), Component.literal("no line"));
				helper.assertValueEqual(CueLog.heard(keeper), List.of(Cue.ACK), Component.literal("the keeper's own break: one soft cue"));
				helper.assertBlockPresent(Blocks.AIR, A);
				helper.assertTrue(HearthService.point(server).isEmpty() && HearthService.keeper(server).isEmpty(), "point and keeper forgotten");
				helper.assertValueEqual(HearthService.status(server), HearthStatus.NONE, Component.literal("none burns"));
				helper.assertValueEqual(count(hearthItems(helper, A)), 1, Component.literal("one item from the loot"));
				helper.assertTrue(SEEN_BY_DEFAULT.contains(at), "an allowed break goes on to the default phase");
				helper.assertTrue(AdminChannel.recent().contains("Последний Очаг: погашен, " + where(helper, A) + ", игрок - "
					+ keeper.getPlainTextName() + "."), "admins and the log told: " + AdminChannel.recent());
				discardHearthItems(helper, A);

				// A creative admin: vanilla drops nothing, the handler puts exactly one item; the keeper is told
				light(helper, keeper, A);
				k.sent();
				CueLog.heard(keeper);
				helper.assertTrue(admin.gameMode.destroyBlock(at), "an admin puts it out");
				helper.assertTrue(HearthService.point(server).isEmpty(), "point forgotten");
				helper.assertValueEqual(count(hearthItems(helper, A)), 1, Component.literal("one item from the handler"));
				helper.assertValueEqual(chats(k.sent()), List.of(), Component.literal("no line"));
				helper.assertValueEqual(CueLog.heard(keeper), List.of(Cue.INTERRUPT), Component.literal("the keeper hears it go out"));
				discardHearthItems(helper, A);

				// Clear leaves the block unlit, and no one's to put out but an admin's: a stranger is refused, so is the former
				// keeper while he keeps another lit Hearth; a creative admin breaks it, and the handler gives exactly one item
				light(helper, keeper, A);
				helper.assertTrue(TestUtil.command(server, server.createCommandSourceStack(), "veldar hearth clear").succeeded(), "clear");
				stranger.setGameMode(GameType.SURVIVAL);
				s.sent();
				CueLog.heard(stranger);
				helper.assertFalse(stranger.gameMode.destroyBlock(at), "a stranger cannot break the unlit block");
				helper.assertValueEqual(chats(s.sent()), List.of(), Component.literal("no line"));
				helper.assertValueEqual(CueLog.heard(stranger), List.of(Cue.REFUSE), Component.literal("unlit: the refusal sounds"));
				light(helper, keeper, B);
				helper.assertFalse(keeper.gameMode.destroyBlock(at), "the keeper of another Hearth cannot break the unlit block");
				helper.assertBlockPresent(VeldarBlocks.LAST_HEARTH, A);
				helper.assertTrue(hearthItems(helper, A).isEmpty(), "no item from refused breaks of the unlit block");
				helper.assertTrue(admin.gameMode.destroyBlock(at), "an admin breaks the unlit block");
				helper.assertBlockPresent(Blocks.AIR, A);
				helper.assertValueEqual(count(hearthItems(helper, A)), 1, Component.literal("one item from the unlit block"));
				helper.assertValueEqual(HearthService.status(server), new HearthStatus.Valid(point(helper, B)), Component.literal("the lit one burns on"));
				discardHearthItems(helper, A);
			});
		} finally {
			TestUtil.deop(server, admin.nameAndId());
			discardHearthItems(helper, A);
			discardHearthItems(helper, B);
			k.leave();
			s.leave();
			admin.getInventory().clearContent();
		}
		helper.succeed();
	}

	/**
	 * With block drops turned off the loot drops nothing: the handler still leaves exactly one item, in survival and
	 * creative, for the lit Hearth and for an unlit block (set by a command) an admin breaks.
	 */
	@GameTest
	public void blockDropsOffStillOne(GameTestHelper helper) {
		ServerLevel level = helper.getLevel();
		MinecraftServer server = level.getServer();
		FakePlayer keeper = TestUtil.fakePlayer(helper, GameType.SURVIVAL);
		FakePlayer admin = TestUtil.fakePlayer(helper, GameType.SURVIVAL);
		TestUtil.op(server, admin.nameAndId(), LevelBasedPermissionSet.GAMEMASTER);
		GameRules rules = level.getGameRules();
		boolean drops = rules.get(GameRules.BLOCK_DROPS);
		try {
			TestUtil.withHearth(helper, () -> {
				HearthService.clear(server);
				rules.set(GameRules.BLOCK_DROPS, false, server);
				light(helper, keeper, A);
				helper.assertTrue(keeper.gameMode.destroyBlock(helper.absolutePos(A)), "the keeper puts it out");
				helper.assertValueEqual(count(hearthItems(helper, A)), 1, Component.literal("one item in survival"));
				discardHearthItems(helper, A);
				light(helper, keeper, A);
				keeper.setGameMode(GameType.CREATIVE);
				helper.assertTrue(keeper.gameMode.destroyBlock(helper.absolutePos(A)), "the keeper in creative");
				helper.assertValueEqual(count(hearthItems(helper, A)), 1, Component.literal("one item in creative"));
				helper.assertTrue(HearthService.point(server).isEmpty(), "point forgotten");

				helper.setBlock(C, VeldarBlocks.LAST_HEARTH);
				helper.assertTrue(admin.gameMode.destroyBlock(helper.absolutePos(C)), "an admin breaks an unlit block");
				helper.assertValueEqual(count(hearthItems(helper, C)), 1, Component.literal("one item from the unlit block"));
			});
		} finally {
			rules.set(GameRules.BLOCK_DROPS, drops, server);
			TestUtil.deop(server, admin.nameAndId());
			discardHearthItems(helper, A);
			discardHearthItems(helper, C);
			keeper.getInventory().clearContent();
		}
		helper.succeed();
	}

	/**
	 * The block's properties and tags, checked by the real thing: a TNT explosion and a dangerous wither skull (which
	 * caps resistance to 0.8 for what withers may break) leave the Hearth and break the controls next to it; the
	 * dragon's wall check removes stone, not the Hearth; a piston does not move it while it pushes stone.
	 */
	@GameTest(maxTicks = 20)
	public void explosionAndPiston(GameTestHelper helper) {
		ServerLevel level = helper.getLevel();
		MinecraftServer server = level.getServer();
		helper.setBlock(new BlockPos(1, 1, 1), VeldarBlocks.LAST_HEARTH);
		helper.setBlock(new BlockPos(3, 1, 1), Blocks.DIRT);
		Vec3 tnt = helper.absoluteVec(new Vec3(2.5, 1.5, 1.5));
		level.explode(null, tnt.x, tnt.y, tnt.z, 2F, Level.ExplosionInteraction.TNT);
		helper.assertBlockPresent(VeldarBlocks.LAST_HEARTH, new BlockPos(1, 1, 1));
		helper.assertBlockPresent(Blocks.AIR, new BlockPos(3, 1, 1));

		BlockState hearth = VeldarBlocks.LAST_HEARTH.defaultBlockState();
		helper.assertFalse(WitherBoss.canDestroy(hearth), "withers cannot break it");
		helper.assertTrue(WitherBoss.canDestroy(Blocks.OBSIDIAN.defaultBlockState()), "control: withers break obsidian");
		helper.setBlock(new BlockPos(5, 1, 1), VeldarBlocks.LAST_HEARTH);
		helper.setBlock(new BlockPos(7, 1, 1), Blocks.OBSIDIAN);
		WitherSkull skull = new WitherSkull(EntityTypes.WITHER_SKULL, level);
		skull.setDangerous(true);
		Vec3 blue = helper.absoluteVec(new Vec3(6.5, 1.5, 1.5));
		skull.setPos(blue);
		level.explode(skull, blue.x, blue.y, blue.z, 2F, Level.ExplosionInteraction.TNT);
		helper.assertBlockPresent(VeldarBlocks.LAST_HEARTH, new BlockPos(5, 1, 1));
		helper.assertBlockPresent(Blocks.AIR, new BlockPos(7, 1, 1));

		// The dragon's wall check (private EnderDragon.checkWalls), with mob griefing on as by default
		GameRules rules = level.getGameRules();
		boolean griefing = rules.get(GameRules.MOB_GRIEFING);
		helper.setBlock(new BlockPos(5, 1, 3), VeldarBlocks.LAST_HEARTH);
		helper.setBlock(new BlockPos(6, 1, 3), Blocks.STONE);
		try {
			rules.set(GameRules.MOB_GRIEFING, true, server);
			EnderDragon dragon = EntityTypes.ENDER_DRAGON.create(level, EntitySpawnReason.COMMAND);
			Method checkWalls = EnderDragon.class.getDeclaredMethod("checkWalls", ServerLevel.class, AABB.class);
			checkWalls.setAccessible(true);
			checkWalls.invoke(dragon, level, new AABB(helper.absoluteVec(new Vec3(5.1, 1.1, 3.1)), helper.absoluteVec(new Vec3(6.9, 1.9, 3.9))));
		} catch (ReflectiveOperationException e) {
			throw new IllegalStateException(e);
		} finally {
			rules.set(GameRules.MOB_GRIEFING, griefing, server);
		}
		helper.assertBlockPresent(VeldarBlocks.LAST_HEARTH, new BlockPos(5, 1, 3));
		helper.assertBlockPresent(Blocks.AIR, new BlockPos(6, 1, 3));

		// Two pistons facing east, one redstone block between them: one pushes the Hearth, the other stone
		BlockState piston = Blocks.PISTON.defaultBlockState().setValue(PistonBaseBlock.FACING, Direction.EAST);
		helper.setBlock(new BlockPos(1, 1, 5), piston);
		helper.setBlock(new BlockPos(2, 1, 5), VeldarBlocks.LAST_HEARTH);
		helper.setBlock(new BlockPos(1, 1, 7), piston);
		helper.setBlock(new BlockPos(2, 1, 7), Blocks.STONE);
		helper.setBlock(new BlockPos(1, 1, 6), Blocks.REDSTONE_BLOCK);
		helper.runAfterDelay(6, () -> {
			helper.assertBlockPresent(VeldarBlocks.LAST_HEARTH, new BlockPos(2, 1, 5));
			helper.assertFalse(helper.getBlockState(new BlockPos(1, 1, 5)).getValue(PistonBaseBlock.EXTENDED), "the piston did not extend");
			helper.assertBlockPresent(Blocks.STONE, new BlockPos(3, 1, 7));
			helper.assertTrue(helper.getBlockState(new BlockPos(1, 1, 7)).getValue(PistonBaseBlock.EXTENDED), "control: the other one pushed stone");
			helper.succeed();
		});
	}

	/**
	 * status: None without a point; Valid with the block there (in the nether too: any dimension); Missing without the
	 * block, in a level that does not exist, or in a chunk that is not loaded (read by loading that chunk).
	 */
	@GameTest
	public void status(GameTestHelper helper) {
		ServerLevel level = helper.getLevel();
		MinecraftServer server = level.getServer();
		Grant keeper = Grant.of(TestUtil.player());
		ServerLevel nether = server.getLevel(Level.NETHER);
		BlockPos netherPos = new BlockPos(3, 100, 3);
		BlockState netherBefore = nether.getBlockState(netherPos);
		try {
			TestUtil.withHearth(helper, () -> {
				HearthService.clear(server);
				helper.assertValueEqual(HearthService.status(server), HearthStatus.NONE, Component.literal("none"));
				GlobalPos here = point(helper, A);
				helper.setBlock(A, VeldarBlocks.LAST_HEARTH);
				HearthService.bind(server, here, keeper);
				helper.assertValueEqual(HearthService.status(server), new HearthStatus.Valid(here), Component.literal("valid"));
				helper.setBlock(A, Blocks.AIR);
				helper.assertValueEqual(HearthService.status(server), new HearthStatus.Missing(here), Component.literal("block gone"));
				helper.setBlock(A, Blocks.STONE);
				helper.assertValueEqual(HearthService.status(server), new HearthStatus.Missing(here), Component.literal("another block there"));

				GlobalPos inNether = GlobalPos.of(Level.NETHER, netherPos);
				nether.setBlockAndUpdate(netherPos, VeldarBlocks.LAST_HEARTH.defaultBlockState());
				HearthService.bind(server, inNether, keeper);
				helper.assertValueEqual(HearthService.status(server), new HearthStatus.Valid(inNether), Component.literal("valid in the nether"));

				GlobalPos nowhere = GlobalPos.of(ResourceKey.create(Registries.DIMENSION, TestUtil.id("nowhere")), BlockPos.ZERO);
				HearthService.bind(server, nowhere, keeper);
				helper.assertValueEqual(HearthService.status(server), new HearthStatus.Missing(nowhere), Component.literal("no such level"));

				// Far from every player: the chunk is read by loading it
				BlockPos far = new BlockPos(48_000 + level.getRandom().nextInt(1024) * 16, 64, 48_000);
				helper.assertTrue(level.getChunkSource().getChunkNow(far.getX() >> 4, far.getZ() >> 4) == null, "the far chunk is not loaded");
				GlobalPos farPoint = GlobalPos.of(level.dimension(), far);
				HearthService.bind(server, farPoint, keeper);
				helper.assertValueEqual(HearthService.status(server), new HearthStatus.Missing(farPoint), Component.literal("far and empty"));
				helper.assertTrue(level.getChunkSource().getChunkNow(far.getX() >> 4, far.getZ() >> 4) != null, "status loaded the chunk to look");
			});
		} finally {
			nether.setBlockAndUpdate(netherPos, netherBefore);
		}
		helper.succeed();
	}

	/**
	 * /veldar hearth (admin only): the status in its three forms, give through Delivery (self from a player, a nick
	 * from the console, a dead target refused), clear (reported, the keeper told, refused when nothing burns).
	 */
	@GameTest
	public void hearthCommand(GameTestHelper helper) {
		MinecraftServer server = helper.getLevel().getServer();
		TestUtil.Connected t = TestUtil.connect(helper);
		FakePlayer admin = TestUtil.fakePlayer(helper, GameType.SURVIVAL);
		FakePlayer plain = TestUtil.fakePlayer(helper, GameType.SURVIVAL);
		try {
			TestUtil.withHearth(helper, () -> {
				HearthService.clear(server);
				CommandSourceStack console = server.createCommandSourceStack();
				ServerPlayer target = t.player();
				String name = target.getPlainTextName();
				target.setGameMode(GameType.SURVIVAL);
				expect(helper, server, console, "veldar hearth", "[Наследие] Последний Очаг не разожжён.");
				expectFailure(helper, server, console, "veldar hearth clear", "Последний Очаг не разожжён.");

				light(helper, target, A);
				expect(helper, server, console, "veldar hearth", "[Наследие] Последний Очаг: " + where(helper, A) + ", на месте, хранитель - " + name + ".");
				BlockPos at = helper.absolutePos(A);
				TestUtil.command(server, console, "setblock " + at.getX() + " " + at.getY() + " " + at.getZ() + " air");
				expect(helper, server, console, "veldar hearth", "[Наследие] Последний Очаг: " + where(helper, A) + ", блока нет, хранитель - " + name + ".");

				t.sent();
				CueLog.heard(target);
				expect(helper, server, console, "veldar hearth clear", "[Наследие] Точка Последнего Очага сброшена.");
				helper.assertTrue(HearthService.point(server).isEmpty() && HearthService.keeper(server).isEmpty(), "forgotten");
				helper.assertValueEqual(AdminChannel.recent().getLast(), "Точка Последнего Очага сброшена.", Component.literal("reported to admins and the log"));
				helper.assertValueEqual(chats(t.sent()), List.of(), Component.literal("no line"));
				helper.assertValueEqual(CueLog.heard(target), List.of(Cue.INTERRUPT), Component.literal("the keeper hears it go out"));
				expect(helper, server, console, "veldar hearth", "[Наследие] Последний Очаг не разожжён.");

				target.getInventory().clearContent();
				expect(helper, server, console, "veldar hearth give " + name, "[Наследие] Последний Очаг вручён игроку " + name + ".");
				helper.assertValueEqual(countOf(target, VeldarItems.LAST_HEARTH), 1, Component.literal("given to the target"));
				helper.assertTrue(AdminChannel.recent().contains("Последний Очаг вручён игроку " + name + "."), "reported");
				expect(helper, server, admin(admin), "veldar hearth give", "[Наследие] Последний Очаг вручён игроку " + admin.getPlainTextName() + ".");
				helper.assertValueEqual(countOf(admin, VeldarItems.LAST_HEARTH), 1, Component.literal("given to the sender"));
				expectFailure(helper, server, console, "veldar hearth give", "Из консоли укажи ник: /veldar hearth give <ник>");
				target.setHealth(0);
				expectFailure(helper, server, console, "veldar hearth give " + name, "Игрок " + name + " сейчас мёртв: выдай после возрождения.");
				target.setHealth(target.getMaxHealth());
				helper.assertValueEqual(countOf(target, VeldarItems.LAST_HEARTH), 1, Component.literal("nothing given to the dead"));

				// Not for players: refused and missing from their tree
				CommandSourceStack player = plain.createCommandSourceStack();
				for (String command : List.of("veldar hearth", "veldar hearth give", "veldar hearth give " + name, "veldar hearth clear")) {
					helper.assertFalse(TestUtil.command(server, player, command).succeeded(), command + " must be refused");
					helper.assertFalse(TestUtil.parses(server, player, command), command + " must not parse");
				}
			});
		} finally {
			t.player().setHealth(t.player().getMaxHealth());
			t.leave();
			admin.getInventory().clearContent();
		}
		helper.succeed();
	}

	/**
	 * The lodestar's pointer (R2): lighting aims every lodestar of online players at once (main hand, inventory, cursor);
	 * a stack that comes later or points elsewhere is aimed when swept or touched; clear and putting out take the pointer
	 * away at once from online players, and the sweep or a touch from a stack they missed (no point, no pointer). Other
	 * stacks (a lodestone compass) are left alone. A point in another dimension is pointed at too.
	 */
	@GameTest
	public void lodestarPointer(GameTestHelper helper) {
		ServerLevel level = helper.getLevel();
		MinecraftServer server = level.getServer();
		TestUtil.Connected l = TestUtil.connect(helper);
		FakePlayer keeper = TestUtil.fakePlayer(helper, GameType.SURVIVAL);
		FakePlayer offline = TestUtil.fakePlayer(helper, GameType.SURVIVAL);
		try {
			TestUtil.withHearth(helper, () -> {
				HearthService.clear(server);
				ServerPlayer player = l.player();
				player.setGameMode(GameType.SURVIVAL);
				Inventory inventory = player.getInventory();
				inventory.setItem(inventory.getSelectedSlot(), new ItemStack(VeldarItems.LODESTAR));
				inventory.setItem(10, new ItemStack(VeldarItems.LODESTAR));
				player.containerMenu.setCarried(new ItemStack(VeldarItems.LODESTAR));
				LodestoneTracker compassTracker = new LodestoneTracker(Optional.of(GlobalPos.of(level.dimension(), BlockPos.ZERO)), true);
				ItemStack compass = new ItemStack(Items.COMPASS);
				compass.set(DataComponents.LODESTONE_TRACKER, compassTracker);
				inventory.setItem(11, compass);
				// A pointer left from a Hearth that burned once (the stack lay in a chest when it went out)
				LodestoneTracker gone = new LodestoneTracker(Optional.of(point(helper, C)), false);
				ItemStack stored = new ItemStack(VeldarItems.LODESTAR);
				stored.set(DataComponents.LODESTONE_TRACKER, gone);
				inventory.setItem(12, stored);
				Reconciler.refreshInventory(player);
				helper.assertTrue(lodestars(player).stream().noneMatch(stack -> stack.has(DataComponents.LODESTONE_TRACKER)), "no point, no pointer");
				inventory.setItem(12, ItemStack.EMPTY);
				ItemStack held = new ItemStack(VeldarItems.LODESTAR);
				held.set(DataComponents.LODESTONE_TRACKER, gone);
				offline.setItemInHand(InteractionHand.MAIN_HAND, held);
				AccessService.canUse(offline, held);
				helper.assertFalse(held.has(DataComponents.LODESTONE_TRACKER), "no point: a touch takes the pointer away");

				light(helper, keeper, A);
				LodestoneTracker home = new LodestoneTracker(Optional.of(point(helper, A)), false);
				for (ItemStack stack : lodestars(player)) assertTracker(helper, home, stack, "aimed at once");
				helper.assertValueEqual(lodestars(player).size(), 3, Component.literal("main hand, inventory, cursor"));
				assertTracker(helper, compassTracker, inventory.getItem(11), "the compass untouched");

				// Later and stale stacks: the sweep aims them; an offline holder's stack when touched (the access check)
				inventory.setItem(12, new ItemStack(VeldarItems.LODESTAR));
				ItemStack stale = new ItemStack(VeldarItems.LODESTAR);
				stale.set(DataComponents.LODESTONE_TRACKER, new LodestoneTracker(Optional.of(GlobalPos.of(level.dimension(), BlockPos.ZERO)), true));
				inventory.setItem(13, stale);
				helper.assertFalse(inventory.getItem(12).has(DataComponents.LODESTONE_TRACKER), "not yet");
				Reconciler.refreshInventory(player);
				assertTracker(helper, home, inventory.getItem(12), "swept");
				assertTracker(helper, home, inventory.getItem(13), "stale one fixed");
				ItemStack touched = new ItemStack(VeldarItems.LODESTAR);
				offline.setItemInHand(InteractionHand.MAIN_HAND, touched);
				AccessService.canUse(offline, touched);
				assertTracker(helper, home, touched, "touched");

				helper.assertTrue(TestUtil.command(server, server.createCommandSourceStack(), "veldar hearth clear").succeeded(), "clear");
				helper.assertTrue(lodestars(player).stream().noneMatch(stack -> stack.has(DataComponents.LODESTONE_TRACKER)), "clear takes the pointer away");
				// Stacks the clear missed: one from a chest, swept; the offline holder's, touched
				ItemStack missed = new ItemStack(VeldarItems.LODESTAR);
				missed.set(DataComponents.LODESTONE_TRACKER, home);
				inventory.setItem(12, missed);
				Reconciler.refreshInventory(player);
				helper.assertFalse(inventory.getItem(12).has(DataComponents.LODESTONE_TRACKER), "the sweep takes a missed pointer away");
				assertTracker(helper, home, touched, "the offline holder's stack is not reached by clear");
				AccessService.canUse(offline, touched);
				helper.assertFalse(touched.has(DataComponents.LODESTONE_TRACKER), "a touch takes a missed pointer away");

				// The block left by clear is unlit; a new one is lit elsewhere, then put out by its keeper
				keeper.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(VeldarItems.LAST_HEARTH));
				helper.assertTrue(place(helper, keeper, B).consumesAction(), "lit again while the old block stands unlit");
				LodestoneTracker second = new LodestoneTracker(Optional.of(point(helper, B)), false);
				helper.assertTrue(lodestars(player).stream().allMatch(stack -> second.equals(stack.get(DataComponents.LODESTONE_TRACKER))), "aimed anew");
				helper.assertTrue(keeper.gameMode.destroyBlock(helper.absolutePos(B)), "put out");
				helper.assertTrue(lodestars(player).stream().noneMatch(stack -> stack.has(DataComponents.LODESTONE_TRACKER)), "putting out takes it away");
				discardHearthItems(helper, B);

				// Any dimension: the point in the nether is pointed at (the client wobbles in the overworld, vanilla)
				GlobalPos inNether = GlobalPos.of(Level.NETHER, new BlockPos(100, 70, -40));
				HearthService.bind(server, inNether, Grant.of(keeper));
				assertTracker(helper, new LodestoneTracker(Optional.of(inNether), false), inventory.getItem(10), "pointed at the nether");
			});
		} finally {
			discardHearthItems(helper, B);
			// The cursor stack would be dropped on leaving, and a dropped lodestar never despawns
			l.player().containerMenu.setCarried(ItemStack.EMPTY);
			l.leave();
			keeper.getInventory().clearContent();
			offline.getInventory().clearContent();
		}
		helper.succeed();
	}

	// The stack's lodestone tracker, which may be missing (assertValueEqual would throw on a null value)
	private static void assertTracker(GameTestHelper helper, LodestoneTracker expected, ItemStack stack, String what) {
		LodestoneTracker actual = stack.get(DataComponents.LODESTONE_TRACKER);
		helper.assertTrue(expected.equals(actual), what + ": expected " + expected + ", got " + actual);
	}

	// Every lodestar stack of the player: inventory slots and the cursor
	private static List<ItemStack> lodestars(ServerPlayer player) {
		List<ItemStack> out = new ArrayList<>();
		Inventory inventory = player.getInventory();
		for (int i = 0; i < inventory.getContainerSize(); i++) {
			if (inventory.getItem(i).is(VeldarItems.LODESTAR)) out.add(inventory.getItem(i));
		}
		if (player.containerMenu.getCarried().is(VeldarItems.LODESTAR)) out.add(player.containerMenu.getCarried());
		return out;
	}

	// The player lights a Hearth at rel with a fresh item, as a right click does
	private static void light(GameTestHelper helper, ServerPlayer player, BlockPos rel) {
		player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(VeldarItems.LAST_HEARTH));
		helper.assertTrue(place(helper, player, rel).consumesAction(), "lit at " + rel);
		helper.assertTrue(HearthService.point(helper.getLevel().getServer()).equals(Optional.of(point(helper, rel))), "bound at " + rel);
	}

	// The item in the main hand used on the top of a stone put under rel, as a right click does (ServerPlayerGameMode)
	private static InteractionResult place(GameTestHelper helper, ServerPlayer player, BlockPos rel) {
		helper.setBlock(rel.below(), Blocks.STONE);
		BlockPos below = helper.absolutePos(rel.below());
		BlockHitResult hit = new BlockHitResult(Vec3.atCenterOf(below).add(0, 0.5, 0), Direction.UP, below, false);
		return player.gameMode.useItemOn(player, helper.getLevel(), player.getMainHandItem(), InteractionHand.MAIN_HAND, hit);
	}

	private static GlobalPos point(GameTestHelper helper, BlockPos rel) {
		return GlobalPos.of(helper.getLevel().dimension(), helper.absolutePos(rel));
	}

	// «12 64 -30 Верхний мир», as the replies show a point of the test level (the overworld)
	private static String where(GameTestHelper helper, BlockPos rel) {
		BlockPos at = helper.absolutePos(rel);
		helper.assertValueEqual(Texts.dimension(helper.getLevel().dimension()).getString(), "Верхний мир", Component.literal("dimension name"));
		return at.getX() + " " + at.getY() + " " + at.getZ() + " Верхний мир";
	}

	private static List<ItemEntity> hearthItems(GameTestHelper helper, BlockPos rel) {
		return TestUtil.itemsNear(helper, rel, 2).stream().filter(item -> item.getItem().is(VeldarItems.LAST_HEARTH)).toList();
	}

	private static int count(List<ItemEntity> items) {
		return items.stream().mapToInt(item -> item.getItem().getCount()).sum();
	}

	// Protected items never despawn: every one a test makes is removed in the same step
	private static void discardHearthItems(GameTestHelper helper, BlockPos rel) {
		hearthItems(helper, rel).forEach(ItemEntity::discard);
	}

	private static int countOf(ServerPlayer player, Item item) {
		int n = 0;
		Inventory inventory = player.getInventory();
		for (int i = 0; i < inventory.getContainerSize(); i++) {
			if (inventory.getItem(i).is(item)) n += inventory.getItem(i).getCount();
		}
		return n;
	}

	private static CommandSourceStack admin(ServerPlayer player) {
		return player.createCommandSourceStack().withPermission(LevelBasedPermissionSet.GAMEMASTER);
	}

	private static void expect(GameTestHelper helper, MinecraftServer server, CommandSourceStack source, String command, String... lines) {
		helper.assertValueEqual(TestUtil.command(server, source, command), new TestUtil.Reply(true, List.of(lines)), Component.literal(command));
	}

	private static void expectFailure(GameTestHelper helper, MinecraftServer server, CommandSourceStack source, String command, String first) {
		TestUtil.Reply reply = TestUtil.command(server, source, command);
		helper.assertTrue(!reply.succeeded() && !reply.lines().isEmpty() && reply.lines().getFirst().equals(first),
			command + ": expected the failure «" + first + "», got " + reply);
	}

	private static List<String> chats(List<Object> sent) {
		return TestUtil.Connected.only(sent, ClientboundSystemChatPacket.class).stream().filter(packet -> !packet.overlay())
			.map(packet -> packet.content().getString()).toList();
	}

	private static List<String> overlays(List<Object> sent) {
		return TestUtil.Connected.only(sent, ClientboundSystemChatPacket.class).stream().filter(ClientboundSystemChatPacket::overlay)
			.map(packet -> packet.content().getString()).toList();
	}

	private static List<String> sounds(List<Object> sent) {
		return TestUtil.Connected.only(sent, ClientboundSoundPacket.class).stream()
			.map(packet -> packet.getSound().value().location() + " " + packet.getVolume() + " " + packet.getPitch()).toList();
	}
}
