package dev.veldar.test;

import java.util.HashMap;
import java.util.Map;
import java.util.Set;

import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ServerboundClientCommandPacket;
import net.minecraft.network.protocol.game.ServerboundPlayerLoadedPacket;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.phys.Vec3;

import net.fabricmc.fabric.api.gametest.v1.GameTest;

import eu.pb4.graves.GravesApi;
import eu.pb4.graves.grave.Grave;

import dev.veldar.grave.LastGround;
import dev.veldar.protect.VoidRescue;

/**
 * A death in the void stands the obelisk on ground (0.2.7 run 2, docs/MASTER_POWERS.md «Что появляется»): the last solid ground is
 * kept per dimension, and for the damage type out_of_world the dying player is moved to it before the death, so the obelisk stands
 * there. Only when an obelisk will be made, only when he is really below the floor of the level, creative players too; the
 * fallbacks are the Overworld's world spawn and a column beside the End platform's arrival cell, never on it.
 */
public class ObeliskVoidGameTest {
	private static void voidHit(ServerPlayer p) {
		RescueScene.hit(p, p.level().damageSources().fellOutOfWorld(), 1000.0F);
	}

	/** A change of dimension makes a player invulnerable to everything but a pearl until his client has moved and reported the world loaded. */
	private static void arrived(ServerPlayer p) {
		p.hasChangedDimension();
		p.connection.handleAcceptPlayerLoad(new ServerboundPlayerLoadedPacket());
	}

	private static BlockPos belowFloor(ServerLevel level, BlockPos over) {
		return new BlockPos(over.getX(), level.getMinY() - 100, over.getZ());
	}

	private static void into(ServerPlayer p, BlockPos pos) {
		p.snapTo(pos.getX() + 0.5, pos.getY(), pos.getZ() + 0.5);
	}

	/**
	 * The ground is remembered where he stands on something solid (not in the air), and a void death moves him there and stands
	 * the obelisk there: the player and the obelisk are on the cell, both halves and the block entity are in place, the stacks are
	 * inside, nothing is on the ground.
	 */
	@GameTest
	public void theOverworldVoidDeathStandsOnTheLastGround(GameTestHelper helper) {
		BlockScene scene = new BlockScene(helper);
		TestUtil.Connected c = ObeliskTestUtil.survivor(helper, 3.5, 1, 3.5);
		try {
			ServerLevel level = helper.getLevel();
			ServerPlayer p = c.player();
			scene.set(3, 0, 3, Blocks.STONE);
			ObeliskTestUtil.load(p);
			BlockPos ground = scene.abs(3, 1, 3);
			helper.assertTrue(LastGround.remember(p), "stored");
			helper.assertValueEqual(LastGround.stored(p, level), ground, Component.literal("the cell he stands in, on the stone"));
			// In the air nothing is remembered
			into(p, scene.abs(5, 5, 5));
			helper.assertFalse(LastGround.remember(p), "in the air: nothing new");
			helper.assertValueEqual(LastGround.stored(p, level), ground, Component.literal("the old ground stays"));
			into(p, belowFloor(level, ground));
			voidHit(p);
			helper.assertFalse(p.isAlive(), "dead");
			Grave grave = ObeliskTestUtil.only(helper, p);
			helper.assertValueEqual(grave.getLocation().blockPos(), ground, Component.literal("the obelisk stands on the ground"));
			helper.assertValueEqual(p.blockPosition(), ground, Component.literal("and so did he die: moved there first"));
			helper.assertTrue(grave.hasBlocks(level), "both halves and the block entity");
			helper.assertValueEqual(ObeliskTestUtil.counts(grave).get(Items.DIAMOND), 3, Component.literal("his things are inside"));
			helper.assertTrue(ObeliskTestUtil.bare(p), "nothing is left on him");
			helper.assertValueEqual(ObeliskTestUtil.onGround(helper), 0, Component.literal("nothing lies on the ground"));
		} finally {
			c.leave();
			scene.close();
		}
		helper.succeed();
	}

	/** A creative player's void death is moved too (DeathSaves leaves creative players alone; the move is a node of its own). */
	@GameTest
	public void aCreativePlayerIsMovedToo(GameTestHelper helper) {
		BlockScene scene = new BlockScene(helper);
		TestUtil.Connected c = ObeliskTestUtil.survivor(helper, 3.5, 1, 3.5);
		try {
			ServerLevel level = helper.getLevel();
			ServerPlayer p = c.player();
			scene.set(3, 0, 3, Blocks.STONE);
			ObeliskTestUtil.load(p);
			p.setGameMode(GameType.CREATIVE);
			BlockPos ground = scene.abs(3, 1, 3);
			LastGround.remember(p);
			into(p, belowFloor(level, ground));
			voidHit(p);
			helper.assertFalse(p.isAlive(), "dead");
			helper.assertValueEqual(p.blockPosition(), ground, Component.literal("moved to the ground"));
			helper.assertValueEqual(ObeliskTestUtil.only(helper, p).getLocation().blockPos(), ground, Component.literal("and the obelisk is there"));
		} finally {
			c.leave();
			scene.close();
		}
		helper.succeed();
	}

	/** With no ground stored the Overworld falls back to the world spawn: he is moved to its column and the obelisk stands there. */
	@GameTest
	public void noGroundFallsBackToTheWorldSpawn(GameTestHelper helper) {
		TestUtil.Connected c = ObeliskTestUtil.survivor(helper, 3.5, 1, 3.5);
		try {
			ServerLevel level = helper.getLevel();
			ServerPlayer p = c.player();
			ObeliskTestUtil.load(p);
			LastGround.forget(p);
			BlockPos spawn = LastGround.fallback(level);
			helper.assertTrue(spawn != null, "the fallback exists");
			helper.assertValueEqual(spawn.getX(), level.getServer().getRespawnData().pos().getX(), Component.literal("it is the world spawn's column"));
			into(p, belowFloor(level, c.player().blockPosition()));
			voidHit(p);
			Grave grave = ObeliskTestUtil.only(helper, p);
			helper.assertValueEqual(p.blockPosition(), spawn, Component.literal("moved to the world spawn"));
			helper.assertTrue(grave.getLocation().blockPos().distSqr(spawn) <= 9, "the obelisk stands at the spawn: " + grave.getLocation().blockPos() + " for " + spawn);
			helper.assertTrue(grave.hasBlocks(level), "in place");
		} finally {
			c.leave();
		}
		helper.succeed();
	}

	/** keepInventory on: the death makes no obelisk, so it moves nobody; he dies in the void, where he fell. */
	@GameTest
	public void keepInventoryMovesNobody(GameTestHelper helper) {
		MinecraftServer server = helper.getLevel().getServer();
		GameRules rules = server.getGameRules();
		boolean keep = rules.get(GameRules.KEEP_INVENTORY);
		BlockScene scene = new BlockScene(helper);
		TestUtil.Connected c = ObeliskTestUtil.survivor(helper, 3.5, 1, 3.5);
		try {
			ServerLevel level = helper.getLevel();
			ServerPlayer p = c.player();
			scene.set(3, 0, 3, Blocks.STONE);
			ObeliskTestUtil.load(p);
			LastGround.remember(p);
			into(p, belowFloor(level, scene.abs(3, 1, 3)));
			rules.set(GameRules.KEEP_INVENTORY, true, server);
			voidHit(p);
			helper.assertFalse(p.isAlive(), "dead");
			helper.assertTrue(p.getY() < level.getMinY(), "and where he fell: " + p.getY());
			helper.assertValueEqual(GravesApi.getGravesOf(p.getUUID()).size(), 0, Component.literal("no obelisk"));
		} finally {
			rules.set(GameRules.KEEP_INVENTORY, keep, server);
			c.leave();
			scene.close();
		}
		helper.succeed();
	}

	/**
	 * An out_of_world hit that is no void death (a /damage command, a test) while he is above the floor of the level moves nobody:
	 * the obelisk stands where he died, not on the remembered ground far away.
	 */
	@GameTest
	public void aHitAboveTheFloorMovesNobody(GameTestHelper helper) {
		BlockScene scene = new BlockScene(helper);
		TestUtil.Connected c = ObeliskTestUtil.survivor(helper, 3.5, 1, 3.5);
		try {
			ServerLevel level = helper.getLevel();
			ServerPlayer p = c.player();
			scene.set(3, 0, 3, Blocks.STONE);
			ObeliskTestUtil.load(p);
			LastGround.store(p, level, scene.abs(6, 1, 6));
			voidHit(p);
			helper.assertFalse(p.isAlive(), "dead");
			helper.assertValueEqual(p.blockPosition(), scene.abs(3, 1, 3), Component.literal("he was not moved"));
			helper.assertValueEqual(ObeliskTestUtil.only(helper, p).getLocation().blockPos(), scene.abs(3, 1, 3), Component.literal("the obelisk stands where he died"));
		} finally {
			c.leave();
			scene.close();
		}
		helper.succeed();
	}

	/** The ground is a thing of the life: a new life starts with none stored. */
	@GameTest
	public void aNewLifeStartsWithNoGround(GameTestHelper helper) {
		MinecraftServer server = helper.getLevel().getServer();
		BlockScene scene = new BlockScene(helper);
		TestUtil.Connected c = ObeliskTestUtil.survivor(helper, 3.5, 1, 3.5);
		ServerPlayer last = c.player();
		try {
			ServerLevel level = helper.getLevel();
			ServerPlayer p = c.player();
			scene.set(3, 0, 3, Blocks.STONE);
			ObeliskTestUtil.load(p);
			LastGround.remember(p);
			helper.assertTrue(LastGround.stored(p, level) != null, "stored in the old life");
			ObeliskTestUtil.die(p);
			p.connection.handleClientCommand(new ServerboundClientCommandPacket(ServerboundClientCommandPacket.Action.PERFORM_RESPAWN));
			last = p.connection.player;
			helper.assertTrue(last != p, "a new player");
			helper.assertTrue(LastGround.stored(last, last.level()) == null, "nothing is inherited");
		} finally {
			ObeliskTestUtil.dispose(server, last);
			server.getPlayerList().remove(last);
			scene.close();
		}
		helper.succeed();
	}

	// ----- Other dimensions

	/**
	 * The Nether: the landing after a change of dimension is remembered (he arrives on a stone in the roof of the Nether), and a death
	 * below the Nether's floor stands the obelisk there, in the Nether.
	 */
	@GameTest
	public void aNetherVoidDeathStandsWhereHeArrived(GameTestHelper helper) {
		MinecraftServer server = helper.getLevel().getServer();
		ServerLevel nether = server.getLevel(Level.NETHER);
		helper.assertTrue(nether != null, "the nether exists");
		BlockPos ground = new BlockPos(520, 100, 520);
		Map<BlockPos, BlockState> before = new HashMap<>();
		for (BlockPos pos : BlockPos.betweenClosed(ground.offset(-1, -1, -1), ground.offset(1, 3, 1))) before.put(pos.immutable(), nether.getBlockState(pos));
		TestUtil.Connected c = ObeliskTestUtil.survivor(helper, 3.5, 1, 3.5);
		try {
			ServerPlayer p = c.player();
			nether.getChunk(ground.getX() >> 4, ground.getZ() >> 4);
			for (BlockPos pos : before.keySet()) nether.setBlock(pos, pos.getY() < ground.getY() ? Blocks.STONE.defaultBlockState() : Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
			ObeliskTestUtil.load(p);
			p.teleportTo(nether, ground.getX() + 0.5, ground.getY(), ground.getZ() + 0.5, Set.of(), 0.0F, 0.0F, true);
			arrived(p);
			helper.assertTrue(p.level() == nether, "in the nether");
			helper.assertValueEqual(LastGround.stored(p, nether), ground, Component.literal("the arrival is remembered"));
			into(p, belowFloor(nether, ground));
			voidHit(p);
			helper.assertFalse(p.isAlive(), "dead");
			Grave grave = ObeliskTestUtil.only(helper, p);
			helper.assertValueEqual(grave.getLocation().world(), Level.NETHER.identifier(), Component.literal("in the nether"));
			helper.assertValueEqual(grave.getLocation().blockPos(), ground, Component.literal("where he arrived"));
			helper.assertValueEqual(p.blockPosition(), ground, Component.literal("he was moved there"));
			helper.assertTrue(grave.hasBlocks(nether), "standing");
		} finally {
			c.leave();
			before.forEach((pos, state) -> nether.setBlock(pos, state, Block.UPDATE_CLIENTS));
		}
		helper.succeed();
	}

	/**
	 * The End: with no ground stored he is put on the column beside the platform's arrival cell, never on it; with the arrival cell
	 * itself stored the obelisk still stands beside it (every arrival lands there), and the platform is spared.
	 */
	@GameTest
	public void anEndVoidDeathNeverStandsOnTheArrivalCell(GameTestHelper helper) {
		MinecraftServer server = helper.getLevel().getServer();
		ServerLevel end = server.getLevel(Level.END);
		helper.assertTrue(end != null, "the end exists");
		BlockPos center = ServerLevel.END_SPAWN_POINT.below();
		Map<BlockPos, BlockState> before = new HashMap<>();
		for (BlockPos pos : BlockPos.betweenClosed(center.offset(-3, -2, -3), center.offset(3, 4, 3))) before.put(pos.immutable(), end.getBlockState(pos));
		TestUtil.Connected first = ObeliskTestUtil.survivor(helper, 3.5, 1, 3.5);
		TestUtil.Connected second = ObeliskTestUtil.survivor(helper, 5.5, 1, 5.5);
		try {
			// The platform, built the way a traveller's arrival builds it
			ServerLevel overworld = server.overworld();
			ItemEntity traveller = new ItemEntity(overworld, 0.5, 64, 0.5, new ItemStack(Items.DIRT));
			((net.minecraft.world.level.block.EndPortalBlock) Blocks.END_PORTAL).getPortalDestination(overworld, traveller, BlockPos.ZERO.above(64));
			BlockPos beside = LastGround.fallback(end);
			helper.assertTrue(beside != null && beside.getX() == 101 && beside.getZ() == 0, "the fallback is beside the arrival: " + beside);
			helper.assertTrue(end.getBlockState(beside.below()).is(Blocks.OBSIDIAN), "on the platform's floor: " + end.getBlockState(beside.below()));

			// No ground stored: beside the arrival cell
			ServerPlayer a = first.player();
			ObeliskTestUtil.load(a);
			a.teleportTo(end, 100.5, 120, 40.5, Set.of(), 0.0F, 0.0F, true);
			arrived(a);
			helper.assertTrue(LastGround.stored(a, end) == null, "nothing stored over the void");
			into(a, belowFloor(end, new BlockPos(100, 0, 40)));
			voidHit(a);
			Grave graveA = ObeliskTestUtil.only(helper, a);
			helper.assertValueEqual(a.blockPosition(), beside, Component.literal("moved beside the arrival cell"));
			helper.assertValueEqual(graveA.getLocation().blockPos(), beside, Component.literal("the obelisk stands there"));
			helper.assertTrue(graveA.hasBlocks(end), "standing");

			// The arrival cell itself stored: he is put on it, the obelisk may not be
			ServerPlayer b = second.player();
			ObeliskTestUtil.load(b);
			b.teleportTo(end, 100.5, 120, 40.5, Set.of(), 0.0F, 0.0F, true);
			arrived(b);
			LastGround.store(b, end, LastGround.END_ARRIVAL);
			into(b, belowFloor(end, new BlockPos(100, 0, 40)));
			voidHit(b);
			Grave graveB = ObeliskTestUtil.only(helper, b);
			BlockPos at = graveB.getLocation().blockPos();
			helper.assertFalse(LastGround.blocksArrival(Level.END.identifier(), at), "the obelisk is not on the arrival cell: " + at);
			helper.assertTrue(at.getX() != 100 || at.getZ() != 0, "nor in its column: " + at);
			helper.assertTrue(at.distSqr(LastGround.END_ARRIVAL) <= 9, "but beside it: " + at);
			helper.assertTrue(end.getBlockState(LastGround.END_ARRIVAL).isAir(), "the arrival cell is free for the next traveller");
			helper.assertTrue(graveB.hasBlocks(end), "standing");
		} finally {
			first.leave();
			second.leave();
			before.forEach((pos, state) -> end.setBlock(pos, state, Block.UPDATE_CLIENTS));
		}
		helper.succeed();
	}

	// ----- The second net

	/** VoidRescue stays: a master stack that falls out of the world as an item is brought back to the world's spawn. */
	@GameTest
	public void aFallingMasterStackIsStillBroughtBack(GameTestHelper helper) {
		MinecraftServer server = helper.getLevel().getServer();
		TestUtil.withMasters(helper, () -> {
			ServerLevel level = server.overworld();
			ItemStack master = TestUtil.master(helper, "windfall", TestUtil.player());
			ItemEntity item = new ItemEntity(level, 0.5, level.getMinY() - 100, 0.5, master);
			level.addFreshEntity(item);
			try {
				item.tick();
				helper.assertFalse(item.isRemoved(), "the stack is not discarded");
				Vec3 target = VoidRescue.target(server);
				helper.assertTrue(item.getY() > level.getMinY() && Math.abs(item.getX() - target.x) < 1.5 && Math.abs(item.getZ() - target.z) < 1.5,
					"it is at the world's respawn point: " + item.position() + " for " + target);
			} finally {
				item.discard();
			}
		}, "windfall");
		helper.succeed();
	}
}
