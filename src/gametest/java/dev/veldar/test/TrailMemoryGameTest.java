package dev.veldar.test;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.ToLongFunction;

import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;

import net.fabricmc.fabric.api.gametest.v1.GameTest;

import dev.veldar.power.table.PowerRules;
import dev.veldar.power.table.PowerTable;
import dev.veldar.trail.Mark;
import dev.veldar.trail.TrailMemory;

/**
 * Trail memory (0.2.8, docs/MASTER_POWERS.md «Следы в мире», docs/dev/powers/starfall.md «Common»): the shared store of the
 * short marks of the powers. A mark lives its time on the server tick counter; 64 per player and 256 per server, the oldest
 * of the scope fading, with the limits read from power_rules.json; nothing is saved and a run's end (and a start) empties
 * it; the drawing pass runs every 10 ticks, reaches the players of the same level within 32 blocks and tells the painter
 * to thin its density when more than 6 players are near. Every test takes the store, the clock and the painter table and
 * gives them back inside one synchronous step, except the one that watches the real scheduler.
 */
public class TrailMemoryGameTest {
	private static final Identifier POWER = TestUtil.id("test_mark");
	private static final Identifier OTHER = TestUtil.id("test_other_mark");
	// The test that watches the real scheduler runs over several ticks beside the others: its own power, so that nobody
	// takes its painter away
	private static final Identifier CLOCKED = TestUtil.id("test_clocked_mark");

	// A connected player high over the test area, where no other test's player is within 32 blocks
	private static TestUtil.Connected high(GameTestHelper helper, double dx) {
		TestUtil.Connected c = TestUtil.connect(helper);
		Vec3 at = c.player().position();
		c.player().snapTo(at.x + dx, 250.0, at.z);
		return c;
	}

	/** The store emptied and on a clock the test moves; everything put back in close. */
	private static final class Store implements AutoCloseable {
		final GameTestHelper helper;
		final MinecraftServer server;
		final ServerLevel level;
		long now = 5_000;
		private final List<Mark> saved = TrailMemory.snapshot();
		private final ToLongFunction<MinecraftServer> clock;

		Store(GameTestHelper helper) {
			this.helper = helper;
			this.server = helper.getLevel().getServer();
			this.level = helper.getLevel();
			this.clock = TrailMemory.setClock(s -> now);
			TrailMemory.clear();
		}

		Mark place(UUID owner, double x, double y, double z, int lifetime) {
			return TrailMemory.place(level, owner, POWER, "a", new Vec3(x, y, z), lifetime);
		}

		List<Long> ids(UUID owner) {
			return TrailMemory.marksOf(server, owner).stream().map(Mark::id).toList();
		}

		@Override
		public void close() {
			TrailMemory.painter(POWER, null);
			TrailMemory.painter(OTHER, null);
			TrailMemory.restore(saved);
			TrailMemory.setClock(clock);
		}
	}

	private static PowerTable withRules(PowerTable table, PowerRules rules) {
		return new PowerTable(table.defs(), table.masters(), rules, table.revision());
	}

	// A mark lives exactly its lifetime on the clock, one tick at least; the pass sweeps the dead
	@GameTest
	public void aMarkLivesItsTime(GameTestHelper helper) {
		try (Store s = new Store(helper)) {
			UUID owner = UUID.randomUUID();
			Mark mark = s.place(owner, 1.5, 70.0, 2.5, 100);
			helper.assertValueEqual(mark.start(), s.now, Component.literal("starts now"));
			helper.assertValueEqual(mark.end(), s.now + 100, Component.literal("ends after its lifetime"));
			helper.assertValueEqual(mark.owner(), owner, Component.literal("owner"));
			helper.assertValueEqual(mark.kind(), "a", Component.literal("kind"));
			helper.assertValueEqual(mark.power(), POWER, Component.literal("power"));
			helper.assertValueEqual(mark.pos(), new Vec3(1.5, 70.0, 2.5), Component.literal("place"));
			helper.assertValueEqual(mark.level(), s.level.dimension(), Component.literal("level"));
			s.now += 99;
			helper.assertValueEqual(TrailMemory.marksOf(s.server, owner).size(), 1, Component.literal("alive at 99"));
			helper.assertValueEqual(mark.left(s.now), 1L, Component.literal("one tick left"));
			s.now += 1;
			helper.assertTrue(TrailMemory.marksOf(s.server, owner).isEmpty(), "gone at 100");
			helper.assertTrue(TrailMemory.all(s.server).isEmpty(), "gone for the server too");
			helper.assertValueEqual(TrailMemory.size(), 1, Component.literal("not swept yet"));
			TrailMemory.pass(s.server);
			helper.assertValueEqual(TrailMemory.size(), 0, Component.literal("the pass swept it"));
			Mark instant = s.place(owner, 0, 70, 0, 0);
			helper.assertValueEqual(instant.end() - instant.start(), 1L, Component.literal("a lifetime under 1 is 1"));
		}
		helper.succeed();
	}

	// 64 per player: the 65th mark pushes the oldest of that player out; other players keep theirs
	@GameTest
	public void sixtyFourPerPlayer(GameTestHelper helper) {
		try (Store s = new Store(helper)) {
			UUID anya = UUID.randomUUID();
			UUID boris = UUID.randomUUID();
			List<Long> placed = new ArrayList<>();
			for (int i = 0; i < 70; i++) {
				placed.add(s.place(anya, i, 70, 0, 1000).id());
				if (i < 3) s.place(boris, i, 70, 5, 1000);
			}
			helper.assertValueEqual(s.ids(anya), placed.subList(6, 70), Component.literal("the newest 64 of Аня, in order"));
			helper.assertValueEqual(s.ids(boris).size(), 3, Component.literal("Боря keeps his three"));
			helper.assertValueEqual(TrailMemory.all(s.server).size(), 67, Component.literal("64 and 3"));
			for (Long gone : placed.subList(0, 6)) {
				helper.assertFalse(TrailMemory.all(s.server).stream().anyMatch(m -> m.id() == gone), "the oldest faded: " + gone);
			}
		}
		helper.succeed();
	}

	// 256 per server: five players with 60 each (under their own 64) are 300; the oldest 44 of the server fade, whoever's
	@GameTest
	public void twoHundredFiftySixPerServer(GameTestHelper helper) {
		try (Store s = new Store(helper)) {
			List<UUID> owners = new ArrayList<>();
			List<Long> placed = new ArrayList<>();
			for (int o = 0; o < 5; o++) {
				UUID owner = UUID.randomUUID();
				owners.add(owner);
				for (int i = 0; i < 60; i++) placed.add(s.place(owner, i, 70, o, 1000).id());
			}
			List<Long> kept = TrailMemory.all(s.server).stream().map(Mark::id).toList();
			helper.assertValueEqual(kept.size(), 256, Component.literal("the server holds 256"));
			helper.assertValueEqual(kept, placed.subList(44, 300), Component.literal("the newest 256, the oldest 44 faded"));
			helper.assertValueEqual(s.ids(owners.get(0)).size(), 16, Component.literal("the first player lost 44 of his 60"));
			helper.assertValueEqual(s.ids(owners.get(4)).size(), 60, Component.literal("the last lost none"));
		}
		helper.succeed();
	}

	// The limits are the rules' numbers (marks.per_player, marks.per_server), not constants of the code
	@GameTest
	public void limitsAreTheRulesNumbers(GameTestHelper helper) {
		try (Store s = new Store(helper)) {
			TestUtil.withTable(table -> withRules(table, new PowerRules(2, 0.75, 0.60, 200, 0.30, 0.10, true, true, 10.0F, 3, 5, 6)), () -> {
				UUID anya = UUID.randomUUID();
				UUID boris = UUID.randomUUID();
				List<Long> a = new ArrayList<>();
				for (int i = 0; i < 4; i++) a.add(s.place(anya, i, 70, 0, 1000).id());
				helper.assertValueEqual(s.ids(anya), a.subList(1, 4), Component.literal("3 per player"));
				Mark b1 = s.place(boris, 0, 70, 3, 1000);
				Mark b2 = s.place(boris, 1, 70, 3, 1000);
				helper.assertValueEqual(TrailMemory.all(s.server).size(), 5, Component.literal("5 on the server"));
				Mark b3 = s.place(boris, 2, 70, 3, 1000);
				helper.assertValueEqual(TrailMemory.all(s.server).size(), 5, Component.literal("still 5"));
				helper.assertValueEqual(s.ids(anya), a.subList(2, 4), Component.literal("Аня's oldest was the server's oldest"));
				helper.assertValueEqual(s.ids(boris), List.of(b1.id(), b2.id(), b3.id()), Component.literal("Боря's three"));
			});
		}
		helper.succeed();
	}

	// Marks that ran out take no room: 64 dead ones do not push a new mark's owner over his limit
	@GameTest
	public void deadMarksTakeNoRoom(GameTestHelper helper) {
		try (Store s = new Store(helper)) {
			UUID anya = UUID.randomUUID();
			for (int i = 0; i < 64; i++) s.place(anya, i, 70, 0, 10);
			helper.assertValueEqual(TrailMemory.size(), 64, Component.literal("full"));
			s.now += 20;
			Mark fresh = s.place(anya, 0, 70, 1, 10);
			helper.assertValueEqual(TrailMemory.size(), 1, Component.literal("the dead were swept on the way"));
			helper.assertValueEqual(s.ids(anya), List.of(fresh.id()), Component.literal("only the fresh one"));
		}
		helper.succeed();
	}

	// A lookup reads only the chunks it can reach, across a chunk border, within the radius, the height window and the filter
	@GameTest
	public void nearestFindsAcrossChunks(GameTestHelper helper) {
		try (Store s = new Store(helper)) {
			UUID anya = UUID.randomUUID();
			Mark a = s.place(anya, 15.9, 70.0, 3.0, 100);
			Mark far = s.place(anya, 40.0, 70.0, 3.0, 100);
			helper.assertValueEqual(TrailMemory.nearest(s.level, 16.5, 70.0, 3.0, 1.0, -1.0, 1.0, m -> true), a, Component.literal("across the border"));
			helper.assertTrue(TrailMemory.nearest(s.level, 16.5, 70.0, 3.0, 0.5, -1.0, 1.0, m -> true) == null, "outside the radius");
			helper.assertTrue(TrailMemory.nearest(s.level, 16.5, 72.0, 3.0, 1.0, -1.0, 1.0, m -> true) == null, "two blocks under the window");
			helper.assertTrue(TrailMemory.nearest(s.level, 16.5, 68.5, 3.0, 1.0, -1.0, 1.0, m -> true) == null, "1.5 over the window");
			helper.assertValueEqual(TrailMemory.nearest(s.level, 16.5, 68.5, 3.0, 1.0, -1.0, 2.0, m -> true), a, Component.literal("a wider window"));
			helper.assertTrue(TrailMemory.nearest(s.level, 16.5, 70.0, 3.0, 1.0, -1.0, 1.0, m -> false) == null, "the filter refuses");
			Mark near = s.place(anya, 16.2, 70.0, 3.0, 100);
			helper.assertValueEqual(TrailMemory.nearest(s.level, 16.5, 70.0, 3.0, 2.0, -1.0, 1.0, m -> true), near, Component.literal("the nearer of two"));
			helper.assertTrue(TrailMemory.nearest(s.level, 40.0, 70.0, 3.0, 1.0, -1.0, 1.0, m -> true) == far, "a far one, a far chunk");
			ServerLevel nether = s.server.getLevel(Level.NETHER);
			if (nether != null) {
				helper.assertTrue(TrailMemory.nearest(nether, 16.5, 70.0, 3.0, 2.0, -1.0, 1.0, m -> true) == null, "another level sees nothing");
			}
			s.now += 100;
			helper.assertTrue(TrailMemory.nearest(s.level, 16.5, 70.0, 3.0, 2.0, -1.0, 1.0, m -> true) == null, "a dead mark is not found");
			TrailMemory.clear();
			helper.assertTrue(TrailMemory.isEmpty() && TrailMemory.nearest(s.level, 16.5, 70.0, 3.0, 2.0, -1.0, 1.0, m -> true) == null, "an empty store finds nothing");
		}
		helper.succeed();
	}

	// A faded mark leaves the index too: the lookup no longer finds it
	@GameTest
	public void aFadedMarkIsGone(GameTestHelper helper) {
		try (Store s = new Store(helper)) {
			UUID anya = UUID.randomUUID();
			Mark a = s.place(anya, 1.0, 70.0, 1.0, 100);
			helper.assertTrue(TrailMemory.nearest(s.level, 1.0, 70.0, 1.0, 1.0, -1.0, 1.0, m -> true) == a, "found");
			helper.assertTrue(TrailMemory.fade(a), "faded");
			helper.assertFalse(TrailMemory.fade(a), "and not twice");
			helper.assertTrue(TrailMemory.nearest(s.level, 1.0, 70.0, 1.0, 1.0, -1.0, 1.0, m -> true) == null, "no longer found");
			helper.assertTrue(TrailMemory.marksOf(s.server, anya).isEmpty() && TrailMemory.isEmpty(), "and not listed");
		}
		helper.succeed();
	}

	// Nothing survives a run: the stop of the server empties the store, and so does the start of the next
	@GameTest
	public void aRunsEndEmptiesTheStore(GameTestHelper helper) {
		try (Store s = new Store(helper)) {
			UUID anya = UUID.randomUUID();
			s.place(anya, 1, 70, 1, 1000);
			s.place(UUID.randomUUID(), 2, 70, 2, 1000);
			TrailMemory.onServerStopped(s.server);
			helper.assertTrue(TrailMemory.isEmpty() && TrailMemory.all(s.server).isEmpty() && s.ids(anya).isEmpty(), "empty after the stop");
			s.place(anya, 1, 70, 1, 1000);
			TrailMemory.onServerStarting(s.server);
			helper.assertTrue(TrailMemory.isEmpty() && s.ids(anya).isEmpty(), "empty after the start");
		}
		helper.succeed();
	}

	// A spy painter: remembers every mark it was asked to draw and whether it was asked to thin
	private record Drawn(long id, boolean crowded) {
	}

	private static TrailMemory.Painter spy(List<Drawn> drawn) {
		return (level, mark, crowded) -> drawn.add(new Drawn(mark.id(), crowded));
	}

	/**
	 * The pass draws a mark for the players of its level within 32 blocks and no others: a mark nobody is near is not
	 * painted, one 31 blocks from a player is, one 33 is not; a power without a painter has invisible marks.
	 */
	@GameTest
	public void marksAreDrawnForNearbyPlayers(GameTestHelper helper) {
		TestUtil.Connected viewer = high(helper, 0.0);
		try (Store s = new Store(helper)) {
			List<Drawn> drawn = new ArrayList<>();
			TrailMemory.painter(POWER, spy(drawn));
			ServerPlayer p = viewer.player();
			UUID anya = UUID.randomUUID();
			Mark near = TrailMemory.place(s.level, anya, POWER, "a", p.position().add(31.0, 0.0, 0.0), 1000);
			Mark edge = TrailMemory.place(s.level, anya, POWER, "a", p.position().add(0.0, 0.0, -33.0), 1000);
			Mark unpainted = TrailMemory.place(s.level, anya, OTHER, "a", p.position().add(1.0, 0.0, 1.0), 1000);
			TrailMemory.pass(s.server);
			helper.assertValueEqual(drawn, List.of(new Drawn(near.id(), false)), Component.literal("only the mark within 32 blocks, not crowded"));
			helper.assertTrue(edge.id() != near.id() && unpainted.id() != near.id(), "three marks");
			s.now += 2000;
			drawn.clear();
			TrailMemory.pass(s.server);
			helper.assertTrue(drawn.isEmpty(), "a dead mark is not drawn");
		} finally {
			viewer.leave();
		}
		helper.succeed();
	}

	/**
	 * More than 6 players within 32 blocks of a mark thin its picture: with six (and a seventh 40 blocks away) the painter
	 * is not told to thin, with seven it is. marks.crowd of the rules is that 6.
	 */
	@GameTest
	public void aCrowdThinsTheDensity(GameTestHelper helper) {
		List<TestUtil.Connected> crowd = new ArrayList<>();
		try (Store s = new Store(helper)) {
			List<Drawn> drawn = new ArrayList<>();
			TrailMemory.painter(POWER, spy(drawn));
			for (int i = 0; i < 6; i++) crowd.add(high(helper, 0.0));
			TestUtil.Connected faraway = high(helper, 0.0);
			crowd.add(faraway);
			Vec3 here = crowd.getFirst().player().position();
			faraway.player().snapTo(here.x + 40.0, here.y, here.z);
			Mark mark = TrailMemory.place(s.level, UUID.randomUUID(), POWER, "a", here, 1000);
			TrailMemory.pass(s.server);
			helper.assertValueEqual(drawn, List.of(new Drawn(mark.id(), false)), Component.literal("six near and one far: not crowded"));
			faraway.player().snapTo(here.x + 20.0, here.y, here.z);
			drawn.clear();
			TrailMemory.pass(s.server);
			helper.assertValueEqual(drawn, List.of(new Drawn(mark.id(), true)), Component.literal("seven near: crowded"));
			TestUtil.withTable(table -> withRules(table, new PowerRules(2, 0.75, 0.60, 200, 0.30, 0.10, true, true, 10.0F, 64, 256, 7)), () -> {
				drawn.clear();
				TrailMemory.pass(s.server);
				helper.assertValueEqual(drawn, List.of(new Drawn(mark.id(), false)), Component.literal("marks.crowd 7: seven are not more than that"));
			});
		} finally {
			for (TestUtil.Connected c : crowd) c.leave();
		}
		helper.succeed();
	}

	// A painter that throws does not stop the other marks from being drawn
	@GameTest
	public void aBrokenPainterDoesNotStopTheRest(GameTestHelper helper) {
		TestUtil.Connected viewer = high(helper, 0.0);
		try (Store s = new Store(helper)) {
			List<Drawn> drawn = new ArrayList<>();
			TrailMemory.painter(OTHER, (level, mark, crowded) -> {
				throw new IllegalStateException("a painter that fails (expected in this test)");
			});
			TrailMemory.painter(POWER, spy(drawn));
			Vec3 here = viewer.player().position();
			TrailMemory.place(s.level, UUID.randomUUID(), OTHER, "a", here, 1000);
			Mark fine = TrailMemory.place(s.level, UUID.randomUUID(), POWER, "a", here, 1000);
			TrailMemory.pass(s.server);
			helper.assertValueEqual(drawn, List.of(new Drawn(fine.id(), false)), Component.literal("the second mark was drawn"));
		} finally {
			viewer.leave();
		}
		helper.succeed();
	}

	/**
	 * The real scheduler draws on every tenth server tick and no other: a mark near a player is painted at ticks that are
	 * multiples of 10, ten ticks apart. This test runs on the real clock.
	 */
	@GameTest(maxTicks = 60)
	public void thePassRunsEveryTenTicks(GameTestHelper helper) {
		TestUtil.Connected viewer = TestUtil.connect(helper);
		List<Long> ticks = new ArrayList<>();
		TrailMemory.painter(CLOCKED, (level, mark, crowded) -> ticks.add((long) level.getServer().getTickCount()));
		Mark mine = TrailMemory.place(helper.getLevel(), UUID.randomUUID(), CLOCKED, "a", viewer.player().position(), 1000);
		helper.runAfterDelay(35, () -> {
			try {
				helper.assertTrue(ticks.size() >= 3 && ticks.size() <= 4, "three or four passes in 35 ticks: " + ticks);
				for (int i = 0; i < ticks.size(); i++) {
					helper.assertTrue(ticks.get(i) % 10 == 0, "a multiple of ten: " + ticks);
					if (i > 0) helper.assertTrue(ticks.get(i) - ticks.get(i - 1) == 10, "ten apart: " + ticks);
				}
			} finally {
				TrailMemory.painter(CLOCKED, null);
				TrailMemory.fade(mine);
				viewer.leave();
			}
			helper.succeed();
		});
	}
}
