package dev.veldar.test;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ChunkPos;

import net.fabricmc.fabric.api.gametest.v1.GameTest;

import eu.pb4.graves.GravesApi;
import eu.pb4.graves.grave.Grave;
import eu.pb4.graves.grave.GraveManager;
import eu.pb4.graves.grave.GraveState;
import eu.pb4.graves.registry.GraveBlockEntity;

/**
 * The record of an obelisk and its life (0.2.7 run 2, docs/dev/MASTER_POWERS.md «States and expiry»): FRESH ends at the creation
 * game time + 36000 ticks and nothing else, checked while its chunk ticks and on the first tick after a late load, with the
 * outcome OPEN for good in 0.2; the record carries its format version and keeps what it cannot read; a listener that throws
 * stops nothing; the block entity the clients draw from follows the state. The numbers are written out here again, not read from
 * the settings.
 */
public class ObeliskStateGameTest {
	// What the gated listeners saw: «id:OUTCOME» for every FRESH_ENDED, the tick count of the last per-second pass of each record
	private static final List<String> ENDED = new CopyOnWriteArrayList<>();
	private static final Map<Long, Long> PASSES = new ConcurrentHashMap<>();
	// The records whose per-second tick event throws (a test listener that is broken on purpose)
	private static final Set<Long> THROWING = ConcurrentHashMap.newKeySet();

	static {
		GravesApi.FRESH_ENDED.register((grave, outcome) -> ENDED.add(grave.getId() + ":" + outcome));
		GravesApi.OBELISK_TICK.register((grave, level) -> {
			PASSES.put(grave.getId(), (long) level.getServer().getTickCount());
			if (THROWING.contains(grave.getId())) throw new IllegalStateException("a broken listener of the test");
		});
	}

	private static BlockPos at(GameTestHelper helper, int x, int y, int z) {
		return helper.absolutePos(new BlockPos(x, y, z));
	}

	private static long ended(Grave grave, GraveState outcome) {
		return ENDED.stream().filter((grave.getId() + ":" + outcome)::equals).count();
	}

	/**
	 * The time is the game time and exactly 36000 ticks: an obelisk with one tick left is FRESH and says nothing, one that is due is
	 * OPEN at once and says so once, OPEN stays OPEN, and a block entity the clients draw from shows the new state.
	 */
	@GameTest
	public void freshEndsAtExactly36000Ticks(GameTestHelper helper) {
		ServerLevel level = helper.getLevel();
		MinecraftServer server = level.getServer();
		TestUtil.Connected c = TestUtil.connect(helper);
		try {
			ServerPlayer p = c.player();
			long now = server.overworld().getGameTime();
			Grave early = ObeliskTestUtil.make(level, p, at(helper, 1, 1, 1), now - 35_999, ObeliskTestUtil.stack(Items.APPLE, 1));
			Grave due = ObeliskTestUtil.make(level, p, at(helper, 4, 1, 1), now - 36_000, ObeliskTestUtil.stack(Items.APPLE, 1));
			helper.assertValueEqual(early.getState(), GraveState.FRESH, Component.literal("a new record is FRESH"));
			helper.assertValueEqual(due.getPower(), 100, Component.literal("and has full power"));
			helper.assertFalse(GraveManager.INSTANCE.checkFresh(server, early), "35999 ticks old: one tick short");
			helper.assertValueEqual(early.getState(), GraveState.FRESH, Component.literal("still FRESH"));
			helper.assertValueEqual(ended(early, GraveState.OPEN), 0L, Component.literal("no event before the time"));

			helper.assertTrue(GraveManager.INSTANCE.checkFresh(server, due), "36000 ticks old: the time is up");
			helper.assertValueEqual(due.getState(), GraveState.OPEN, Component.literal("the outcome in 0.2 is always OPEN"));
			helper.assertValueEqual(due.getPower(), 100, Component.literal("the power is untouched"));
			helper.assertValueEqual(ended(due, GraveState.OPEN), 1L, Component.literal("FRESH_ENDED(OPEN) once"));
			helper.assertValueEqual(ended(due, GraveState.ROOTED), 0L, Component.literal("never ROOTED without a root check"));
			helper.assertFalse(GraveManager.INSTANCE.checkFresh(server, due), "an OPEN obelisk is not checked again");
			helper.assertValueEqual(ended(due, GraveState.OPEN), 1L, Component.literal("and says nothing twice"));
			helper.assertValueEqual(due.getState(), GraveState.OPEN, Component.literal("OPEN stays OPEN"));

			// R6 of run 1: the clients carve and light the obelisk by the state its block entity holds
			GraveBlockEntity entity = (GraveBlockEntity) level.getBlockEntity(due.getLocation().blockPos());
			helper.assertValueEqual(entity.getGraveState(), GraveState.OPEN, Component.literal("the block entity follows the state"));
			helper.assertValueEqual(entity.getUpdateTag(level.registryAccess()).getStringOr("GraveState", "?"), "OPEN", Component.literal("and so does what is sent"));
			ClientboundBlockEntityDataPacket packet = (ClientboundBlockEntityDataPacket) entity.getUpdatePacket();
			helper.assertValueEqual(packet.getTag().getStringOr("GraveState", "?"), "OPEN", Component.literal("the packet a tracking client is sent"));
			GraveBlockEntity other = (GraveBlockEntity) level.getBlockEntity(early.getLocation().blockPos());
			helper.assertValueEqual(other.getGraveState(), GraveState.FRESH, Component.literal("the other one still shows FRESH"));
		} finally {
			c.leave();
		}
		helper.succeed();
	}

	/** The time runs with the chunk, not with a call: an obelisk due in a few ticks is OPEN within the second, a younger one is not. */
	@GameTest(maxTicks = 60)
	public void theChunksOwnTickEndsIt(GameTestHelper helper) {
		ServerLevel level = helper.getLevel();
		TestUtil.Connected c = TestUtil.connect(helper);
		ServerPlayer p = c.player();
		long now = level.getServer().overworld().getGameTime();
		Grave soon = ObeliskTestUtil.make(level, p, at(helper, 1, 1, 1), now - 36_000 + 5, ObeliskTestUtil.stack(Items.APPLE, 1));
		Grave later = ObeliskTestUtil.make(level, p, at(helper, 4, 1, 1), now - 30_000, ObeliskTestUtil.stack(Items.APPLE, 1));
		helper.runAtTickTime(50, () -> {
			try {
				helper.assertValueEqual(soon.getState(), GraveState.OPEN, Component.literal("its time came while the chunk ticked"));
				helper.assertValueEqual(ended(soon, GraveState.OPEN), 1L, Component.literal("one event"));
				helper.assertValueEqual(later.getState(), GraveState.FRESH, Component.literal("a younger one is still FRESH"));
				helper.assertTrue(PASSES.containsKey(soon.getId()), "the per-second tick event ran for it");
			} finally {
				c.leave();
			}
			helper.succeed();
		});
	}

	/**
	 * A chunk that loads late: an obelisk whose record is older than 36000 ticks, in a chunk nobody loads, stays FRESH while the
	 * chunk is out (nothing is looked at there), and the first tick after the chunk loads checks its time. The tick is told from a
	 * loaded obelisk's per-second pass: the load comes two ticks after a pass and the check is seen one tick after the load, 17
	 * ticks before the next pass could have made it OPEN.
	 */
	@GameTest(maxTicks = 110)
	public void aLateChunkLoadChecksOnItsFirstTick(GameTestHelper helper) {
		ServerLevel level = helper.getLevel();
		MinecraftServer server = level.getServer();
		TestUtil.Connected c = TestUtil.connect(helper);
		ServerPlayer p = c.player();
		long now = server.overworld().getGameTime();
		BlockPos far = ObeliskTestUtil.far(7);
		ChunkPos chunk = ChunkPos.containing(far);
		helper.assertFalse(level.hasChunkAt(far), "the far chunk is not loaded");
		Grave marker = ObeliskTestUtil.make(level, p, at(helper, 2, 1, 5), now, ObeliskTestUtil.stack(Items.APPLE, 1));
		Grave late = ObeliskTestUtil.record(level, p, far, now - 40_000, ObeliskTestUtil.stack(Items.APPLE, 1));
		long[] loadedAt = {-1};
		boolean[] done = {false};
		Runnable cleanup = () -> {
			c.leave();
			level.setChunkForced(chunk.x(), chunk.z(), false);
		};
		helper.onEachTick(() -> {
			if (done[0]) return;
			long tick = server.getTickCount();
			Long pass = PASSES.get(marker.getId());
			try {
				if (loadedAt[0] < 0) {
					helper.assertValueEqual(late.getState(), GraveState.FRESH, Component.literal("overdue, but nothing looks at an unloaded chunk"));
					if (pass != null && tick == pass + 2) {
						level.getChunk(chunk.x(), chunk.z());
						level.setChunkForced(chunk.x(), chunk.z(), true);
						loadedAt[0] = tick;
					}
				} else if (tick == loadedAt[0] + 1) {
					helper.assertValueEqual(late.getState(), GraveState.OPEN, Component.literal("the first tick after the load checked its time"));
					helper.assertValueEqual(ended(late, GraveState.OPEN), 1L, Component.literal("FRESH_ENDED(OPEN) once"));
					helper.assertTrue(tick < pass + 20, "and it was not the next per-second pass");
					done[0] = true;
					cleanup.run();
					helper.succeed();
				}
			} catch (RuntimeException e) {
				done[0] = true;
				cleanup.run();
				throw e;
			}
		});
		helper.runAtTickTime(105, () -> {
			if (!done[0]) {
				done[0] = true;
				cleanup.run();
				helper.fail("the late chunk was not checked in time");
			}
		});
	}

	/**
	 * Run 1's review R7: a listener of the per-second tick event that throws for one record must not stop the pass for the records
	 * behind it: the second obelisk still ends its FRESH time and still gets its tick event.
	 */
	@GameTest(maxTicks = 70)
	public void aThrowingListenerStopsNothing(GameTestHelper helper) {
		ServerLevel level = helper.getLevel();
		TestUtil.Connected c = TestUtil.connect(helper);
		ServerPlayer p = c.player();
		long now = level.getServer().overworld().getGameTime();
		Grave broken = ObeliskTestUtil.make(level, p, at(helper, 1, 1, 1), now, ObeliskTestUtil.stack(Items.APPLE, 1));
		Grave behind = ObeliskTestUtil.make(level, p, at(helper, 4, 1, 1), now - 36_000 + 3, ObeliskTestUtil.stack(Items.APPLE, 1));
		THROWING.add(broken.getId());
		helper.runAtTickTime(50, () -> {
			try {
				helper.assertTrue(PASSES.containsKey(broken.getId()), "the broken listener was called");
				helper.assertValueEqual(behind.getState(), GraveState.OPEN, Component.literal("the record behind it still ended its FRESH time"));
				helper.assertTrue(PASSES.containsKey(behind.getId()), "and still got its tick event");
			} finally {
				THROWING.remove(broken.getId());
				c.leave();
			}
			helper.succeed();
		});
	}

	// ----- The record's format

	private static CompoundTag saved(MinecraftServer server) {
		return GraveManager.INSTANCE.writeNbt(new CompoundTag(), server.registryAccess());
	}

	private static CompoundTag recordOf(CompoundTag saved, Grave grave) {
		for (var tag : saved.getListOrEmpty("Graves")) {
			if (((CompoundTag) tag).getLongOr("Id", -1) == grave.getId()) return (CompoundTag) tag;
		}
		throw new IllegalStateException("no record " + grave.getId());
	}

	/**
	 * The format carries its version and the reader checks it: a record of a newer format, or with a state nobody knows, is kept as
	 * it is and not served (never half read); a record with no version reads as version 1; the version is written.
	 */
	@GameTest
	public void theVersionIsCheckedWhenReading(GameTestHelper helper) {
		ServerLevel level = helper.getLevel();
		MinecraftServer server = level.getServer();
		TestUtil.Connected c = TestUtil.connect(helper);
		try {
			Grave grave = ObeliskTestUtil.make(level, c.player(), at(helper, 3, 1, 3), ObeliskTestUtil.stack(Items.APPLE, 3));
			CompoundTag nbt = saved(server);
			helper.assertValueEqual(recordOf(nbt, grave).getIntOr("RecordVersion", -1), 1, Component.literal("the version is written"));
			helper.assertValueEqual(recordOf(nbt, grave).getStringOr("State", "?"), "FRESH", Component.literal("the state is written by name"));

			helper.assertTrue(GraveManager.fromNbt(nbt, server.registryAccess(), server.getFixerUpper()).getId(grave.getId()) != null, "version 1 is served");

			recordOf(nbt, grave).remove("RecordVersion");
			helper.assertTrue(GraveManager.fromNbt(nbt, server.registryAccess(), server.getFixerUpper()).getId(grave.getId()) != null,
				"a record with no version reads as version 1");

			recordOf(nbt, grave).putInt("RecordVersion", 2);
			GraveManager newer = GraveManager.fromNbt(nbt, server.registryAccess(), server.getFixerUpper());
			helper.assertTrue(newer.getId(grave.getId()) == null, "a newer format is not served");
			helper.assertTrue(newer.corruptCount() >= 1, "it is kept");
			boolean kept = false;
			for (var tag : newer.writeNbt(new CompoundTag(), server.registryAccess()).getListOrEmpty("Graves")) {
				CompoundTag record = (CompoundTag) tag;
				if (record.getLongOr("Id", -1) == grave.getId() && record.getIntOr("RecordVersion", -1) == 2) kept = true;
			}
			helper.assertTrue(kept, "and written back as it was");

			recordOf(nbt, grave).putInt("RecordVersion", 0);
			helper.assertTrue(GraveManager.fromNbt(nbt, server.registryAccess(), server.getFixerUpper()).getId(grave.getId()) == null, "version 0 is nonsense");

			recordOf(nbt, grave).putInt("RecordVersion", 1);
			recordOf(nbt, grave).put("State", StringTag.valueOf("FLOODED"));
			GraveManager odd = GraveManager.fromNbt(nbt, server.registryAccess(), server.getFixerUpper());
			helper.assertTrue(odd.getId(grave.getId()) == null, "a state nobody knows is not read as FRESH");
			helper.assertTrue(odd.corruptCount() >= 1, "it is kept as well");
		} finally {
			c.leave();
		}
		helper.succeed();
	}

	/** A record written with each state, a power and the engine flag reads back the same: ROOTED and MEMORIAL are in the format from day one. */
	@GameTest
	public void everyStateAndThePowerRoundTrip(GameTestHelper helper) {
		ServerLevel level = helper.getLevel();
		MinecraftServer server = level.getServer();
		TestUtil.Connected c = TestUtil.connect(helper);
		try {
			Grave grave = ObeliskTestUtil.make(level, c.player(), at(helper, 3, 1, 3), ObeliskTestUtil.stack(Items.APPLE, 3));
			for (GraveState state : GraveState.values()) {
				grave.setState(state, state == GraveState.MEMORIAL ? 0 : 64);
				Grave back = GraveManager.fromNbt(saved(server), server.registryAccess(), server.getFixerUpper()).getId(grave.getId());
				helper.assertTrue(back != null, state + " is served");
				helper.assertValueEqual(back.getState(), state, Component.literal("state " + state));
				helper.assertValueEqual(back.getPower(), state == GraveState.MEMORIAL ? 0 : 64, Component.literal("power of " + state));
				helper.assertFalse(back.isEngine(), "no engine in 0.2");
			}
		} finally {
			c.leave();
		}
		helper.succeed();
	}

	// ----- The root check seam

	/**
	 * The root check of 0.3.14 plugs into FRESH's end: the module's default says OPEN; a supplier that says ROOTED makes the
	 * obelisk ROOTED, and a ROOTED one is not removed when emptied (it keeps its place until the engine's end). The supplier is
	 * taken out again in the same step.
	 */
	@GameTest
	public void theRootCheckDecidesTheOutcome(GameTestHelper helper) {
		ServerLevel level = helper.getLevel();
		MinecraftServer server = level.getServer();
		TestUtil.Connected c = TestUtil.connect(helper);
		try {
			long now = server.overworld().getGameTime();
			Grave plain = ObeliskTestUtil.make(level, c.player(), at(helper, 1, 1, 1), now - 36_000, ObeliskTestUtil.stack(Items.APPLE, 1));
			helper.assertTrue(GraveManager.INSTANCE.checkFresh(server, plain), "due");
			helper.assertValueEqual(plain.getState(), GraveState.OPEN, Component.literal("the default root check is OPEN"));

			Grave rooted = ObeliskTestUtil.make(level, c.player(), at(helper, 4, 1, 1), now - 36_000, ObeliskTestUtil.stack(Items.APPLE, 1));
			try {
				GravesApi.setRootCheck(grave -> grave.getId() == rooted.getId() ? GraveState.ROOTED : GraveState.OPEN);
				helper.assertTrue(GraveManager.INSTANCE.checkFresh(server, rooted), "due");
			} finally {
				GravesApi.setRootCheck(null);
			}
			helper.assertValueEqual(rooted.getState(), GraveState.ROOTED, Component.literal("the supplier's outcome"));
			helper.assertValueEqual(ended(rooted, GraveState.ROOTED), 1L, Component.literal("FRESH_ENDED(ROOTED)"));
			helper.assertTrue(rooted.removeStack(stack -> true, server), "its stack is taken");
			helper.assertFalse(rooted.isRemoved(), "an emptied ROOTED obelisk is not removed");
			helper.assertTrue(plain.removeStack(stack -> true, server), "the OPEN one's stack is taken");
			helper.assertTrue(plain.isRemoved(), "an emptied OPEN obelisk is removed");

			// A supplier that throws is no reason to lose the obelisk: it ends as OPEN
			Grave third = ObeliskTestUtil.make(level, c.player(), at(helper, 6, 1, 1), now - 36_000, ObeliskTestUtil.stack(Items.APPLE, 1));
			try {
				GravesApi.setRootCheck(grave -> {
					throw new IllegalStateException("a broken root check");
				});
				helper.assertTrue(GraveManager.INSTANCE.checkFresh(server, third), "due");
			} finally {
				GravesApi.setRootCheck(null);
			}
			helper.assertValueEqual(third.getState(), GraveState.OPEN, Component.literal("a broken root check ends it OPEN"));
			ObeliskTestUtil.clear(server, rooted);
		} finally {
			c.leave();
		}
		helper.succeed();
	}
}
