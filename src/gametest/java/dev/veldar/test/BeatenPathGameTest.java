package dev.veldar.test;

import java.io.IOException;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.ToLongFunction;

import org.jspecify.annotations.Nullable;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.DustParticleOptions;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ClientboundLevelParticlesPacket;
import net.minecraft.network.protocol.game.ServerboundPlayerLoadedPacket;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.players.NameAndId;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;

import net.fabricmc.fabric.api.entity.event.v1.ServerPlayerEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.fabricmc.loader.api.FabricLoader;

import dev.veldar.Veldar;
import dev.veldar.artifact.Artifacts;
import dev.veldar.combat.CombatClock;
import dev.veldar.data.MasterEntry;
import dev.veldar.data.MasterRegistry;
import dev.veldar.mana.DripService;
import dev.veldar.mana.ManaService;
import dev.veldar.mana.ManaStats;
import dev.veldar.master.MasterService;
import dev.veldar.petrel.BeatenPath;
import dev.veldar.petrel.BeatenPathRules;
import dev.veldar.petrel.RouteData;
import dev.veldar.scheduler.VeldarScheduler;

/**
 * Торная дорога (0.2.9, docs/powers/storm_petrel.md «Ступень 1», docs/dev/powers/storm_petrel.md): the memory of the
 * walked cells (RouteData: the ten-second rule, lazy decay, the cap of 8000, the halving at a new owner, the best of the
 * 3x3x3 block, the codec, the batched write), the walker (what counts as entering a cell on foot), the bonus (+5% per count,
 * up to +30%, linear ramp over a second, a transient attribute modifier and never a vanilla effect), the Speed effect that
 * does not stack, the payment by the second above +10% with the weak cap and its return, the end of the modifier, the
 * suppression seam, the sparks. The numbers of the docs are written out here again, not read from the code. The wearer is a
 * FakePlayer (it never ticks, so the test plays the passes and the clocks by hand) or, where packets, death or leaving
 * matter, a connected survival player; both stand on integer coordinates, so the cell under the feet is known.
 * With an owned stage 1 Буревестник the reserve is 13 (no memory): the line is 3.90, the wake at 5.20, +30% costs 0.09 a second.
 */
public class BeatenPathGameTest {
	private static final double EPS = 1.0E-9;
	// The road scenes seed this many cells along x from the start
	private static final int ROAD_LENGTH = 40;
	// The game time the road scenes start at (the clock of the memory is a seam of the test)
	private static final long ROUTE_NOW = 1_000_000L;
	private static final Identifier BEATEN_PATH = TestUtil.id("beaten_path");

	private static void near(GameTestHelper helper, double actual, double expected, String what) {
		helper.assertTrue(Math.abs(actual - expected) <= EPS, what + ": " + actual + ", expected " + expected);
	}

	// Vanilla's Speed effect gives the float 0.2 for each level
	private static final double SPEED = 0.2F;

	private static BeatenPathRules rules() {
		return BeatenPathRules.current();
	}

	private static long pos(int x, int y, int z) {
		return BlockPos.asLong(x, y, z);
	}

	/**
	 * One wearer of the leggings and the world round him: the leggings issued to the owner (the wearer unless named), the
	 * route, the walker and the clocks of the test, restored when it closes. The clock of the memory and the tick clock are
	 * fields the test moves; the Ether runs on its own rig. The cell (dx, dz) is the block under the feet when the wearer
	 * stands at that offset from the start.
	 */
	private static final class Road implements AutoCloseable {
		final GameTestHelper helper;
		final MinecraftServer server;
		final ServerLevel level;
		final ServerPlayer player;
		final TestUtil.@Nullable Connected connection;
		final UUID instance;
		final UUID owner;
		final RouteData data;
		final ManaTestUtil.Rig rig = new ManaTestUtil.Rig();
		// The floor of the scene (an integer y) and the block column the wearer starts in
		final double ground;
		final int cellX;
		final int cellY;
		final int cellZ;
		long routeNow = ROUTE_NOW;
		long tickNow = 5_000L;
		// What the wearer rides in a scene that puts him on something; discarded when the scene closes
		@Nullable Entity vehicle;
		private boolean left;
		private final ToLongFunction<MinecraftServer> routeClock;
		private final ToLongFunction<MinecraftServer> tickClock;

		Road(GameTestHelper helper, boolean connected, @Nullable NameAndId issuedTo) {
			this.helper = helper;
			this.level = helper.getLevel();
			this.server = level.getServer();
			routeClock = BeatenPath.setRouteClock(s -> routeNow);
			tickClock = BeatenPath.setTickClock(s -> tickNow);
			try {
				if (connected) {
					connection = TestUtil.connect(helper);
					player = connection.player();
					player.setGameMode(GameType.SURVIVAL);
					// A joined player takes no damage until its client reports the world loaded
					player.connection.handleAcceptPlayerLoad(new ServerboundPlayerLoadedPacket());
				} else {
					connection = null;
					player = ManaTestUtil.survivor(helper);
				}
				NameAndId who = issuedTo == null ? player.nameAndId() : issuedTo;
				ItemStack leggings = TestUtil.master(helper, "storm_petrel", who, 1);
				if (issuedTo != null) MasterService.allow(server, TestUtil.id("storm_petrel"), player.nameAndId());
				player.setItemSlot(EquipmentSlot.LEGS, leggings);
				instance = Artifacts.data(leggings).instance();
				owner = who.id();
				data = RouteData.get(server);
				Vec3 at = helper.absoluteVec(new Vec3(2.5, 1, 2.5));
				ground = at.y;
				cellX = BlockPos.containing(at).getX();
				cellY = BlockPos.containing(at).getY() - 1;
				cellZ = BlockPos.containing(at).getZ();
				BeatenPath.forget(player);
				ManaService.fill(player);
				stand(0, 0);
			} catch (RuntimeException e) {
				rig.close();
				BeatenPath.setRouteClock(routeClock);
				BeatenPath.setTickClock(tickClock);
				throw e;
			}
		}

		// The wearer on the ground in the middle of the block at this offset
		void stand(double dx, double dz) {
			player.snapTo(cellX + 0.5 + dx, ground, cellZ + 0.5 + dz);
			player.setOnGround(true);
		}

		// Half a block east, on the ground
		void walk() {
			player.snapTo(player.getX() + 0.5, ground, player.getZ());
			player.setOnGround(true);
		}

		long cell(int dx, int dz) {
			return pos(cellX + dx, cellY, cellZ + dz);
		}

		// The route of the leggings, made for the owner when there is none; one that exists is never reconciled with another owner
		RouteData.Route route() {
			RouteData.Route found = data.find(instance);
			return found != null ? found : data.route(instance, Optional.of(owner), routeNow, rules().decayTicks());
		}

		// The cell has this count in the overworld, set by passes ten seconds apart, the last one a tick ago: entering it within
		// the next ten seconds changes nothing (advance the clock first when a test wants the counts to grow)
		void seed(int dx, int dy, int dz, int count) {
			seed(level.dimension(), pos(cellX + dx, cellY + dy, cellZ + dz), count);
		}

		void seed(ResourceKey<Level> dimension, long cell, int count) {
			RouteData.Route route = route();
			for (int i = 0; i < count; i++) route.pass(dimension, cell, routeNow - 1 - 200L * (count - 1 - i), rules());
		}

		// A straight road of cells along x, from the start, all at this count
		void road(int count) {
			for (int dx = -1; dx <= ROAD_LENGTH; dx++) seed(dx, 0, 0, count);
		}

		int stored(int dx, int dz) {
			return route().count(level.dimension(), cell(dx, dz), routeNow, rules().decayTicks());
		}

		void advance(long ticks) {
			routeNow += ticks;
			tickNow += ticks;
			rig.advance(ticks);
		}

		// One pass over the wearer, then five ticks go by
		void pass() {
			BeatenPath.pass(player);
			advance(BeatenPath.PERIOD);
		}

		void passes(int n) {
			for (int i = 0; i < n; i++) pass();
		}

		// A second of running east: four passes, half a block further on before each
		void run(int seconds) {
			for (int i = 0; i < 4 * seconds; i++) {
				walk();
				pass();
			}
		}

		double modifier() {
			AttributeModifier present = player.getAttribute(Attributes.MOVEMENT_SPEED).getModifier(BeatenPath.MODIFIER);
			return present == null ? 0.0 : present.amount();
		}

		// The speed attribute against its base: 1.30 is +30% in all
		double ratio() {
			return player.getAttributeValue(Attributes.MOVEMENT_SPEED) / player.getAttributeBaseValue(Attributes.MOVEMENT_SPEED);
		}

		int ether() {
			return ManaService.centi(player);
		}

		void leave() {
			if (connection != null && !left) connection.leave();
			left = true;
		}

		@Override
		public void close() {
			try {
				player.stopRiding();
				if (vehicle != null) vehicle.discard();
				BeatenPath.forget(player);
				data.forget(instance);
				ManaTestUtil.done(player);
				leave();
			} finally {
				rig.close();
				BeatenPath.setRouteClock(routeClock);
				BeatenPath.setTickClock(tickClock);
			}
		}
	}

	// A road scene on a FakePlayer (the leggings of the registry put back after); more are the other masters the scene touches
	private static void scene(GameTestHelper helper, Consumer<Road> body, String... more) {
		sceneOf(helper, false, null, body, more);
	}

	private static void connectedScene(GameTestHelper helper, Consumer<Road> body) {
		sceneOf(helper, true, null, body);
	}

	private static void sceneOf(GameTestHelper helper, boolean connected, @Nullable NameAndId issuedTo, Consumer<Road> body, String... more) {
		String[] masters = new String[more.length + 1];
		masters[0] = "storm_petrel";
		System.arraycopy(more, 0, masters, 1, more.length);
		TestUtil.withMasters(helper, () -> {
			try (Road road = new Road(helper, connected, issuedTo)) {
				body.accept(road);
			}
		}, masters);
	}

	// ----- The memory: RouteData

	/**
	 * A cell gains +1 at most once in ten seconds: a second pass 199 ticks after a counted one changes nothing, one at 200
	 * counts; the window runs from the last counted pass, not from an ignored one; the count stops at 6; another cell has
	 * its own window.
	 */
	@GameTest
	public void aCellCountsOncePerTenSeconds(GameTestHelper helper) {
		BeatenPathRules rules = rules();
		RouteData data = new RouteData();
		RouteData.Route route = data.route(UUID.randomUUID(), Optional.empty(), 0L, rules.decayTicks());
		long t = 1_000_000L;
		long a = pos(10, 64, 10);
		long b = pos(11, 64, 10);
		helper.assertValueEqual(route.pass(Level.OVERWORLD, a, t, rules), new RouteData.Pass(1, true), Component.literal("the first pass"));
		helper.assertValueEqual(route.pass(Level.OVERWORLD, a, t + 199, rules), new RouteData.Pass(1, false), Component.literal("199 ticks later: ignored"));
		helper.assertValueEqual(route.pass(Level.OVERWORLD, b, t + 100, rules), new RouteData.Pass(1, true), Component.literal("another cell has its own window"));
		helper.assertValueEqual(route.pass(Level.OVERWORLD, a, t + 200, rules), new RouteData.Pass(2, true), Component.literal("200 ticks after the counted one"));
		// 150 after the counted pass at t + 200 is ignored; 250 after it is counted, though only 100 after the ignored one
		helper.assertValueEqual(route.pass(Level.OVERWORLD, a, t + 350, rules), new RouteData.Pass(2, false), Component.literal("150 after: ignored"));
		helper.assertValueEqual(route.pass(Level.OVERWORLD, a, t + 450, rules), new RouteData.Pass(3, true), Component.literal("250 after the counted one"));
		List<Integer> counts = new ArrayList<>();
		for (int i = 1; i <= 6; i++) counts.add(route.pass(Level.OVERWORLD, a, t + 450 + 200L * i, rules).count());
		helper.assertValueEqual(counts, List.of(4, 5, 6, 6, 6, 6), Component.literal("the count stops at 6"));
		helper.assertValueEqual(route.size(), 2, Component.literal("two cells"));
		helper.succeed();
	}

	/**
	 * Decay is lazy and counted from the last pass: 3 at the last pass, still 3 one tick before 30 minutes, 2 at 36000, 1 at
	 * 72000, nothing at 108000; a read changes nothing (the cell is still stored); a pass after the decay starts from the
	 * decayed count (or from 1 when nothing is left); the flush sweeps what decayed, drops the empty route and marks the data.
	 */
	@GameTest
	public void decayTakesACountPerThirtyMinutes(GameTestHelper helper) {
		BeatenPathRules rules = rules();
		int decay = 36000;
		RouteData data = new RouteData();
		UUID id = UUID.randomUUID();
		RouteData.Route route = data.route(id, Optional.empty(), 0L, decay);
		long cell = pos(5, 70, 5);
		long last = 2_000_000L;
		for (int i = 0; i < 3; i++) route.pass(Level.OVERWORLD, cell, last - 400 + 200L * i, rules);
		helper.assertValueEqual(route.count(Level.OVERWORLD, cell, last, decay), 3, Component.literal("fresh"));
		helper.assertValueEqual(route.count(Level.OVERWORLD, cell, last + decay - 1, decay), 3, Component.literal("one tick short of 30 minutes"));
		helper.assertValueEqual(route.count(Level.OVERWORLD, cell, last + decay, decay), 2, Component.literal("30 minutes"));
		helper.assertValueEqual(route.count(Level.OVERWORLD, cell, last + 2L * decay - 1, decay), 2, Component.literal("just under 60 minutes"));
		helper.assertValueEqual(route.count(Level.OVERWORLD, cell, last + 2L * decay, decay), 1, Component.literal("60 minutes"));
		helper.assertValueEqual(route.count(Level.OVERWORLD, cell, last + 3L * decay, decay), 0, Component.literal("90 minutes: gone"));
		helper.assertValueEqual(route.count(Level.OVERWORLD, cell, last + 10L * decay, decay), 0, Component.literal("and stays gone"));
		// The bonus reads the same decayed count (the best of the neighbourhood, from the cell and from a cell next to it)
		helper.assertValueEqual(route.best(Level.OVERWORLD, 5, 70, 5, last + decay - 1, decay), 3, Component.literal("best: one tick short of 30 minutes"));
		helper.assertValueEqual(route.best(Level.OVERWORLD, 6, 70, 5, last + decay, decay), 2, Component.literal("best: 30 minutes, from the next cell"));
		helper.assertValueEqual(route.best(Level.OVERWORLD, 5, 70, 5, last + 2L * decay, decay), 1, Component.literal("best: 60 minutes"));
		helper.assertValueEqual(route.best(Level.OVERWORLD, 5, 70, 5, last + 3L * decay, decay), 0, Component.literal("best: 90 minutes, nothing"));
		helper.assertValueEqual(route.size(), 1, Component.literal("a read sweeps nothing"));
		helper.assertValueEqual(route.view().get(0).count(), 3, Component.literal("and changes nothing"));

		// A pass after a decay of one count starts from the decayed count, and the clock runs from the new pass
		helper.assertValueEqual(route.pass(Level.OVERWORLD, cell, last + decay + 5, rules), new RouteData.Pass(3, true), Component.literal("2 + 1"));
		helper.assertValueEqual(route.count(Level.OVERWORLD, cell, last + decay + 5 + decay - 1, decay), 3, Component.literal("the clock runs from the new pass"));
		helper.assertValueEqual(route.count(Level.OVERWORLD, cell, last + decay + 5 + decay, decay), 2, Component.literal("one count later"));
		// A pass after the cell decayed away starts from 1
		long late = last + decay + 5 + 4L * decay;
		helper.assertValueEqual(route.pass(Level.OVERWORLD, cell, late, rules), new RouteData.Pass(1, true), Component.literal("after the decay to nothing: 1"));

		// The flush: a live route is only marked, a decayed cell is swept, an empty route drops out
		helper.assertTrue(data.flush(late + 100, decay), "the flush marks what the passes changed");
		data.setDirty(false);
		helper.assertFalse(data.flush(late + 200, decay), "a flush with nothing new marks nothing");
		helper.assertValueEqual(data.routeCount(), 1, Component.literal("a live route stays"));
		long muchLater = late + 10L * decay;
		helper.assertTrue(data.flush(muchLater, decay), "sweeping what decayed marks the data");
		helper.assertTrue(data.isDirty(), "dirty");
		helper.assertValueEqual(data.routeCount(), 0, Component.literal("the empty route is gone"));
		helper.assertTrue(data.find(id) == null, "and not found");
		helper.succeed();
	}

	/**
	 * 8000 cells per pair of leggings: the 8001st pushes the cell passed longest ago out, whichever dimension it is in; a cell
	 * passed again moves to the back of the line and outlives the next ones.
	 */
	@GameTest
	public void theCapDropsTheCellsPassedLongestAgo(GameTestHelper helper) {
		BeatenPathRules shipped = rules();
		helper.assertValueEqual(shipped.cells(), 8000, Component.literal("the cap of the docs"));
		long t = 3_000_000L;
		RouteData data = new RouteData();
		RouteData.Route route = data.route(UUID.randomUUID(), Optional.empty(), t, shipped.decayTicks());
		for (int i = 0; i <= 8000; i++) route.pass(Level.OVERWORLD, pos(i, 64, 0), t + i, shipped);
		helper.assertValueEqual(route.size(), 8000, Component.literal("8001 passes, 8000 cells"));
		List<RouteData.CellView> view = route.view();
		helper.assertValueEqual(view.size(), 8000, Component.literal("stored"));
		helper.assertValueEqual(view.get(0).pos(), pos(1, 64, 0), Component.literal("cell 0, passed first, is gone; cell 1 is the oldest"));
		helper.assertValueEqual(view.get(7999).pos(), pos(8000, 64, 0), Component.literal("the newest stands"));
		// Cell 1 passed again goes to the back; the next new cell pushes out cell 2
		helper.assertValueEqual(route.pass(Level.OVERWORLD, pos(1, 64, 0), t + 9000, shipped), new RouteData.Pass(2, true), Component.literal("cell 1 again"));
		route.pass(Level.OVERWORLD, pos(8001, 64, 0), t + 9001, shipped);
		helper.assertValueEqual(route.size(), 8000, Component.literal("still 8000"));
		helper.assertTrue(route.count(Level.OVERWORLD, pos(1, 64, 0), t + 9002, shipped.decayTicks()) == 2, "cell 1 outlived the push");
		helper.assertTrue(route.count(Level.OVERWORLD, pos(2, 64, 0), t + 9002, shipped.decayTicks()) == 0, "cell 2, now the oldest, went");
		helper.assertTrue(route.count(Level.OVERWORLD, pos(3, 64, 0), t + 9002, shipped.decayTicks()) == 1, "cell 3 stands");

		// Over two dimensions: the oldest of both goes first
		BeatenPathRules three = new BeatenPathRules(0.05, 0.30, 6, 200, 36000, 3, 20, 5, 1.0);
		RouteData.Route small = new RouteData().route(UUID.randomUUID(), Optional.empty(), t, 36000);
		small.pass(Level.OVERWORLD, pos(0, 64, 0), t, three);
		small.pass(Level.NETHER, pos(0, 64, 0), t + 1, three);
		small.pass(Level.OVERWORLD, pos(1, 64, 0), t + 2, three);
		small.pass(Level.NETHER, pos(1, 64, 0), t + 3, three);
		helper.assertValueEqual(small.size(), 3, Component.literal("cap 3"));
		helper.assertTrue(small.count(Level.OVERWORLD, pos(0, 64, 0), t + 4, 36000) == 0, "the oldest, in the overworld, went");
		helper.assertTrue(small.count(Level.NETHER, pos(0, 64, 0), t + 4, 36000) == 1, "the Nether cell passed after it stands");
		small.pass(Level.OVERWORLD, pos(2, 64, 0), t + 5, three);
		helper.assertTrue(small.count(Level.NETHER, pos(0, 64, 0), t + 6, 36000) == 0, "the next oldest, in the Nether, went");
		helper.assertValueEqual(small.size(), 3, Component.literal("cap 3 again"));
		helper.succeed();
	}

	/**
	 * A new owner halves every count once, floor, and a cell that reaches 0 drops out: 6, 5, 3, 2, 1 become 3, 2, 1, 1 and
	 * one is gone. The same owner changes nothing; a change to nobody halves again; the first sight of leggings only
	 * remembers the owner; the decay owed before the change is taken first and the cell keeps its decay clock.
	 */
	@GameTest
	public void aNewOwnerHalvesTheCounts(GameTestHelper helper) {
		BeatenPathRules rules = rules();
		int decay = 36000;
		long t = 4_000_000L;
		UUID anya = UUID.randomUUID();
		UUID boris = UUID.randomUUID();
		UUID id = UUID.randomUUID();
		RouteData data = new RouteData();
		RouteData.Route route = data.route(id, Optional.of(anya), t, decay);
		helper.assertValueEqual(route.owner(), Optional.of(anya), Component.literal("remembered at the first sight"));
		int[] counts = {6, 5, 3, 2, 1};
		for (int c = 0; c < counts.length; c++) {
			for (int i = 0; i < counts[c]; i++) route.pass(Level.OVERWORLD, pos(c, 64, 0), t - 2000 + 200L * i, rules);
		}
		helper.assertValueEqual(route.size(), 5, Component.literal("five cells"));
		data.flush(t, decay);

		helper.assertTrue(data.route(id, Optional.of(anya), t, decay) == route, "the same route");
		for (int c = 0; c < counts.length; c++) helper.assertValueEqual(route.count(Level.OVERWORLD, pos(c, 64, 0), t, decay), counts[c], Component.literal("unchanged " + c));
		helper.assertFalse(data.pending(), "the same owner marks nothing");

		data.route(id, Optional.of(boris), t, decay);
		int[] half = {3, 2, 1, 1, 0};
		for (int c = 0; c < counts.length; c++) helper.assertValueEqual(route.count(Level.OVERWORLD, pos(c, 64, 0), t, decay), half[c], Component.literal("halved " + c));
		helper.assertValueEqual(route.size(), 4, Component.literal("the cell at 1 dropped out"));
		helper.assertValueEqual(route.owner(), Optional.of(boris), Component.literal("the new owner is remembered"));
		helper.assertTrue(data.pending(), "and the data is marked pending");
		// Once: the same owner again halves nothing
		data.route(id, Optional.of(boris), t, decay);
		for (int c = 0; c < 4; c++) helper.assertValueEqual(route.count(Level.OVERWORLD, pos(c, 64, 0), t, decay), half[c], Component.literal("once only " + c));
		// To nobody: halved again
		data.route(id, Optional.empty(), t, decay);
		int[] quarter = {1, 1, 0, 0};
		for (int c = 0; c < 4; c++) helper.assertValueEqual(route.count(Level.OVERWORLD, pos(c, 64, 0), t, decay), quarter[c], Component.literal("to nobody " + c));
		helper.assertValueEqual(route.size(), 2, Component.literal("two left"));

		// A cell of 3 last passed 36000 ticks before the change is worth 2, so it halves to 1, and its decay clock keeps its phase
		UUID staleId = UUID.randomUUID();
		RouteData staleData = new RouteData();
		RouteData.Route stale = staleData.route(staleId, Optional.of(anya), t, decay);
		for (int i = 0; i < 3; i++) stale.pass(Level.OVERWORLD, pos(0, 64, 0), t - decay - 400 + 200L * i, rules);
		helper.assertValueEqual(stale.count(Level.OVERWORLD, pos(0, 64, 0), t, decay), 2, Component.literal("worth 2 at the moment of the change"));
		staleData.route(staleId, Optional.of(boris), t, decay);
		helper.assertValueEqual(stale.count(Level.OVERWORLD, pos(0, 64, 0), t, decay), 1, Component.literal("the 2 halves to 1"));
		helper.assertValueEqual(stale.count(Level.OVERWORLD, pos(0, 64, 0), t + decay - 1, decay), 1, Component.literal("and the next decay is 30 minutes from the one counted"));
		helper.assertValueEqual(stale.count(Level.OVERWORLD, pos(0, 64, 0), t + decay, decay), 0, Component.literal("then it is gone"));
		helper.assertValueEqual(stale.view().get(0).last(), t - decay, Component.literal("the time of the last pass is the true one"));

		// The halving does not move the time of the last pass: a cell 50 ticks past its decay period is passed again ten ticks after
		// the change and counts (a last pass moved on to the change would hold the count back for ten seconds)
		long edge = t - decay - 50;
		RouteData edgeData = new RouteData();
		RouteData.Route edged = edgeData.route(UUID.randomUUID(), Optional.of(anya), t, decay);
		for (int i = 0; i < 3; i++) edged.pass(Level.OVERWORLD, pos(0, 64, 0), edge - 400 + 200L * i, rules);
		edgeData.route(edged.leggings(), Optional.of(boris), t, decay);
		helper.assertValueEqual(edged.count(Level.OVERWORLD, pos(0, 64, 0), t, decay), 1, Component.literal("3, worth 2, halves to 1"));
		helper.assertValueEqual(edged.view().get(0).last(), edge, Component.literal("the last pass of the cell is where it was"));
		helper.assertValueEqual(edged.pass(Level.OVERWORLD, pos(0, 64, 0), t + 10, rules), new RouteData.Pass(2, true), Component.literal("10 ticks after the change it counts"));
		helper.succeed();
	}

	/**
	 * The best count of the 3x3 round the cell and one block up and down: a neighbour, a diagonal, a block above and a block
	 * below count; two cells away or two blocks up do not; another dimension is another set of cells.
	 */
	@GameTest
	public void theBestOfTheNeighbourhood(GameTestHelper helper) {
		BeatenPathRules rules = rules();
		int decay = rules.decayTicks();
		long t = 5_000_000L;
		RouteData.Route route = new RouteData().route(UUID.randomUUID(), Optional.empty(), t, decay);
		int[][] cells = {{10, 64, 10, 2}, {11, 64, 10, 4}, {10, 65, 11, 5}, {10, 63, 9, 3}, {12, 64, 10, 6}, {10, 66, 10, 6}};
		for (int[] cell : cells) {
			for (int i = 0; i < cell[3]; i++) route.pass(Level.OVERWORLD, pos(cell[0], cell[1], cell[2]), t - 1500 + 200L * i, rules);
		}
		for (int i = 0; i < 6; i++) route.pass(Level.NETHER, pos(10, 64, 10), t - 1500 + 200L * i, rules);
		helper.assertValueEqual(route.best(Level.OVERWORLD, 10, 64, 10, t, decay), 5, Component.literal("the cell one up and one over beats the neighbour's 4"));
		helper.assertValueEqual(route.best(Level.NETHER, 10, 64, 10, t, decay), 6, Component.literal("the Nether has its own cells"));
		helper.assertValueEqual(route.best(Level.OVERWORLD, 13, 64, 10, t, decay), 6, Component.literal("one cell from the 6 in the next column"));
		helper.assertValueEqual(route.best(Level.OVERWORLD, 14, 64, 10, t, decay), 0, Component.literal("two cells away nothing"));
		helper.assertValueEqual(route.best(Level.OVERWORLD, 10, 67, 10, t, decay), 6, Component.literal("a block above the 6"));
		helper.assertValueEqual(route.best(Level.OVERWORLD, 10, 68, 10, t, decay), 0, Component.literal("two blocks above nothing"));
		helper.assertValueEqual(route.best(Level.OVERWORLD, 10, 60, 10, t, decay), 0, Component.literal("far under nothing"));
		helper.assertValueEqual(route.best(Level.END, 10, 64, 10, t, decay), 0, Component.literal("a world with no cells"));
		helper.succeed();
	}

	/**
	 * The codec round-trips: routes, owners, both dimensions, the counts, the times and the order within a dimension
	 * (so the oldest still go first after a load); a full 8000-cell route comes back whole.
	 */
	@GameTest
	public void theStoreSavesAndLoads(GameTestHelper helper) {
		BeatenPathRules rules = rules();
		long t = 6_000_000L;
		RouteData data = new RouteData();
		UUID anya = UUID.randomUUID();
		UUID one = UUID.randomUUID();
		UUID two = UUID.randomUUID();
		RouteData.Route first = data.route(one, Optional.of(anya), t, rules.decayTicks());
		first.pass(Level.OVERWORLD, pos(3, 64, 3), t, rules);
		first.pass(Level.OVERWORLD, pos(-4, 70, 1200), t + 10, rules);
		first.pass(Level.NETHER, pos(0, 100, 0), t + 20, rules);
		first.pass(Level.OVERWORLD, pos(3, 64, 3), t + 400, rules);
		first.pass(Level.OVERWORLD, pos(7, 65, -9), t + 500, rules);
		RouteData.Route second = data.route(two, Optional.empty(), t, rules.decayTicks());
		for (int i = 0; i < 6; i++) second.pass(Level.OVERWORLD, pos(1, 2, 3), t + 200L * i, rules);
		RouteData loaded = TestUtil.nbtRoundTrip(helper, RouteData.CODEC, data);
		helper.assertValueEqual(loaded.routeCount(), 2, Component.literal("both routes"));
		helper.assertValueEqual(loaded.find(one).owner(), Optional.of(anya), Component.literal("the owner"));
		helper.assertValueEqual(loaded.find(two).owner(), Optional.empty(), Component.literal("no owner"));
		helper.assertValueEqual(loaded.find(one).view(), first.view(), Component.literal("cells, counts, times and order of the first"));
		helper.assertValueEqual(loaded.find(two).view(), second.view(), Component.literal("the second"));
		helper.assertValueEqual(loaded.find(one).size(), 4, Component.literal("size is worked out again"));
		helper.assertFalse(loaded.pending(), "a loaded store has nothing pending");
		// The order survived: with room for four cells, the next new one pushes out the oldest of the overworld's
		BeatenPathRules four = new BeatenPathRules(0.05, 0.30, 6, 200, 36000, 4, 20, 5, 1.0);
		loaded.find(one).pass(Level.OVERWORLD, pos(50, 64, 50), t + 600, four);
		helper.assertTrue(loaded.find(one).count(Level.OVERWORLD, pos(-4, 70, 1200), t + 601, 36000) == 0, "the oldest of the overworld went after the load");
		helper.assertTrue(loaded.find(one).count(Level.OVERWORLD, pos(3, 64, 3), t + 601, 36000) == 2, "the one passed twice stood");

		// A full route
		RouteData big = new RouteData();
		RouteData.Route full = big.route(UUID.randomUUID(), Optional.of(anya), t, rules.decayTicks());
		for (int i = 0; i < 8000; i++) full.pass(i % 2 == 0 ? Level.OVERWORLD : Level.NETHER, pos(i, i % 300, -i), t + i, rules);
		RouteData bigLoaded = TestUtil.nbtRoundTrip(helper, RouteData.CODEC, big);
		helper.assertValueEqual(bigLoaded.find(full.leggings()).view(), full.view(), Component.literal("8000 cells"));
		helper.assertValueEqual(bigLoaded.find(full.leggings()).size(), 8000, Component.literal("8000 stored"));

		// The server's own store is one object, found again by the same type
		MinecraftServer server = helper.getLevel().getServer();
		helper.assertTrue(RouteData.get(server) == RouteData.get(server), "one store");
		helper.assertTrue(RouteData.peek(server) == RouteData.get(server), "and peek finds it");
		helper.assertValueEqual(RouteData.TYPE.id(), TestUtil.id("routes"), Component.literal("saved as veldar:routes"));
		helper.succeed();
	}

	/**
	 * Writes are batched: passes only note that something is pending; the flush (every minute, and when the server stops)
	 * marks the data dirty once and a flush with nothing new marks nothing.
	 */
	@GameTest
	public void writesAreBatched(GameTestHelper helper) {
		BeatenPathRules rules = rules();
		long t = 7_000_000L;
		RouteData data = new RouteData();
		RouteData.Route route = data.route(UUID.randomUUID(), Optional.empty(), t, rules.decayTicks());
		helper.assertFalse(data.isDirty(), "fresh data is clean");
		for (int i = 0; i < 50; i++) route.pass(Level.OVERWORLD, pos(i, 64, 0), t + i, rules);
		helper.assertFalse(data.isDirty(), "fifty passes do not mark the data");
		helper.assertTrue(data.pending(), "they are pending");
		helper.assertTrue(data.flush(t + 100, rules.decayTicks()), "the flush marks it");
		helper.assertTrue(data.isDirty(), "dirty");
		helper.assertFalse(data.pending(), "nothing pending");
		data.setDirty(false);
		helper.assertFalse(data.flush(t + 200, rules.decayTicks()), "a flush with nothing new");
		helper.assertFalse(data.isDirty(), "stays clean");
		helper.assertValueEqual(BeatenPath.SAVE_PERIOD, 1200, Component.literal("once a minute"));

		// An idle wearer (a route that never had a cell) is dropped by the flush and marks nothing
		RouteData idle = new RouteData();
		idle.route(UUID.randomUUID(), Optional.empty(), t, rules.decayTicks());
		helper.assertValueEqual(idle.routeCount(), 1, Component.literal("the empty route is there"));
		helper.assertFalse(idle.flush(t + 1200, rules.decayTicks()), "an empty route is no change");
		helper.assertFalse(idle.isDirty(), "so the store stays clean");
		helper.assertValueEqual(idle.routeCount(), 0, Component.literal("and the route is dropped"));

		// The server's flush (the minute's task and the one at the end of a run) works on the server's own store
		MinecraftServer server = helper.getLevel().getServer();
		RouteData stored = RouteData.get(server);
		UUID id = UUID.randomUUID();
		// The clock of the road scenes: the flush sweeps every route of the store, and one that is in flight in another test (the real
		// schedule's, which seeds its cells at this time) must not be taken for decayed
		long served = ROUTE_NOW;
		ToLongFunction<MinecraftServer> clock = BeatenPath.setRouteClock(s -> served + 10);
		boolean wasDirty = stored.isDirty();
		try {
			stored.setDirty(false);
			stored.route(id, Optional.empty(), served, rules.decayTicks()).pass(Level.OVERWORLD, pos(0, 64, 0), served, rules);
			helper.assertFalse(stored.isDirty(), "a pass does not mark the server's store");
			BeatenPath.flush(server);
			helper.assertTrue(stored.isDirty(), "the server's flush marks it");
		} finally {
			BeatenPath.setRouteClock(clock);
			stored.forget(id);
			stored.setDirty(wasDirty);
		}
		helper.succeed();
	}

	// ----- The walker

	/**
	 * Entering a cell on foot counts, once the first look has marked the place: the first look counts nothing and neither
	 * does the cell it stood in; standing still for a minute, and a jump that lands in the same cell, count nothing; a jump
	 * that lands in another cell enters it.
	 */
	@GameTest
	public void enteringACellOnFootCounts(GameTestHelper helper) {
		scene(helper, s -> {
			s.pass();
			helper.assertValueEqual(s.route().size(), 0, Component.literal("the first look only marks the place"));
			s.stand(1, 0);
			s.pass();
			helper.assertValueEqual(s.stored(1, 0), 1, Component.literal("entering counts"));
			helper.assertValueEqual(s.stored(0, 0), 0, Component.literal("the cell the first look stood in does not"));
			helper.assertValueEqual(s.route().size(), 1, Component.literal("one cell"));
			// Standing still, a minute of passes
			s.passes(240);
			helper.assertValueEqual(s.stored(1, 0), 1, Component.literal("standing still never counts"));
			// Jumping in place: up over the cell, and down in the same one
			for (int jump = 0; jump < 3; jump++) {
				s.player.setOnGround(false);
				s.player.snapTo(s.cellX + 1.5, s.ground + 1.2, s.cellZ + 0.5);
				s.pass();
				s.stand(1, 0);
				s.pass();
			}
			helper.assertValueEqual(s.stored(1, 0), 1, Component.literal("jumping in place never counts"));
			helper.assertValueEqual(s.route().size(), 1, Component.literal("and makes no cell in the air"));
			// A jump that lands in another cell enters it
			s.player.setOnGround(false);
			s.player.snapTo(s.cellX + 2.5, s.ground + 1.2, s.cellZ + 0.5);
			s.pass();
			s.stand(2, 0);
			s.pass();
			helper.assertValueEqual(s.stored(2, 0), 1, Component.literal("a jump forward enters the cell it lands in"));
			helper.assertValueEqual(s.route().size(), 2, Component.literal("two cells"));
		});
		helper.succeed();
	}

	/** Walking back and forth: each cell counts once in ten seconds, again after them. */
	@GameTest
	public void backAndForthCountsOncePerTenSeconds(GameTestHelper helper) {
		scene(helper, s -> {
			s.pass();
			s.stand(1, 0);
			s.pass();
			s.stand(0, 0);
			s.pass();
			s.stand(1, 0);
			s.pass();
			s.stand(0, 0);
			s.pass();
			helper.assertValueEqual(s.stored(1, 0), 1, Component.literal("the second visit inside ten seconds is ignored"));
			helper.assertValueEqual(s.stored(0, 0), 1, Component.literal("the cell stood in first counts from the first return, once"));
			s.advance(200);
			s.stand(1, 0);
			s.pass();
			s.stand(0, 0);
			s.pass();
			helper.assertValueEqual(s.stored(1, 0), 2, Component.literal("after ten seconds it counts again"));
			helper.assertValueEqual(s.stored(0, 0), 2, Component.literal("and so does the other"));
			s.stand(1, 0);
			s.pass();
			s.stand(0, 0);
			s.pass();
			helper.assertValueEqual(s.stored(1, 0), 2, Component.literal("a quick return is ignored again"));
			helper.assertValueEqual(s.stored(0, 0), 2, Component.literal("for both"));
		});
		helper.succeed();
	}

	/**
	 * Not on foot, nothing counts: a boat, a minecart, a mount, an elytra, a creative flight, a swim. The mode is checked to be
	 * really on; a ride, a glide or a flight forgets the cell, so the first step off only marks the place and the next cell
	 * counts.
	 */
	@GameTest
	public void notOnFootDoesNotCount(GameTestHelper helper) {
		// A FakePlayer cannot ride (its startRiding refuses), so every mode runs with a connected player
		for (Mode mode : modes()) {
			connectedScene(helper, s -> {
				BooleanSupplier on = () -> mode.active().apply(s);
				try {
					s.pass();
					mode.start().accept(s);
					helper.assertTrue(on.getAsBoolean(), mode.name() + " is really on");
					for (int k = 1; k <= 3; k++) {
						s.stand(k, 0);
						s.pass();
						s.pass();
					}
					helper.assertValueEqual(s.route().size(), 0, Component.literal(mode.name() + ": no cell counted"));
					mode.stop().accept(s);
					helper.assertFalse(on.getAsBoolean(), mode.name() + " is off");
					s.stand(4, 0);
					s.pass();
					helper.assertValueEqual(s.route().size(), 0, Component.literal(mode.name() + ": the first step off only marks the place"));
					s.stand(5, 0);
					s.pass();
					helper.assertValueEqual(s.route().size(), 1, Component.literal(mode.name() + ": the next cell on foot counts"));
					helper.assertValueEqual(s.stored(5, 0), 1, Component.literal(mode.name() + ": and it is that cell"));
				} finally {
					s.player.stopFallFlying();
					s.player.getAbilities().flying = false;
					s.player.setSwimming(false);
				}
			});
		}
		helper.succeed();
	}

	// One way of not being on foot, for the tests that need the wearer carried: how it starts, how it ends, and whether it is on
	private record Mode(String name, Consumer<Road> start, Consumer<Road> stop, Function<Road, Boolean> active) {
	}

	private static List<Mode> modes() {
		return List.of(
			new Mode("boat", s -> ride(s, EntityTypes.OAK_BOAT), s -> s.player.stopRiding(), s -> s.player.isPassenger()),
			new Mode("minecart", s -> ride(s, EntityTypes.MINECART), s -> s.player.stopRiding(), s -> s.player.isPassenger()),
			new Mode("mount", s -> ride(s, EntityTypes.HORSE), s -> s.player.stopRiding(), s -> s.player.isPassenger()),
			new Mode("elytra", s -> s.player.startFallFlying(), s -> s.player.stopFallFlying(), s -> s.player.isFallFlying()),
			new Mode("creative flight", s -> s.player.getAbilities().flying = true, s -> s.player.getAbilities().flying = false,
				s -> s.player.getAbilities().flying),
			new Mode("swimming", s -> s.player.setSwimming(true), s -> s.player.setSwimming(false), s -> s.player.isSwimming()));
	}

	private static void ride(Road s, EntityType<?> type) {
		Entity vehicle = type.create(s.level, EntitySpawnReason.COMMAND);
		vehicle.snapTo(s.player.getX(), s.player.getY(), s.player.getZ());
		s.level.addFreshEntity(vehicle);
		s.vehicle = vehicle;
		s.player.startRiding(vehicle, true, false);
	}

	/**
	 * A carried wearer pays nothing: on a +30% road a boat, a minecart, a mount, an elytra, a creative flight or a swim that
	 * goes on 2 blocks a second for five seconds, and a second that begins on foot and ends carried, cost no Ether, though the
	 * road still gives the modifier (the cells under him are read like any other place); on his feet again the same road pays
	 * its 0.09 a second.
	 */
	@GameTest
	public void aCarriedWearerPaysNothing(GameTestHelper helper) {
		for (Mode mode : modes()) {
			connectedScene(helper, s -> {
				try {
					s.road(6);
					s.run(2);
					near(helper, s.modifier(), 0.30, mode.name() + ": on the road");
					int before = s.ether();
					// Three passes of a second on foot, and carried for the fourth, which ends the second: nothing is paid for it
					for (int i = 0; i < 3; i++) {
						s.walk();
						s.pass();
					}
					mode.start().accept(s);
					helper.assertTrue(mode.active().apply(s), mode.name() + " is really on");
					s.walk();
					s.pass();
					helper.assertValueEqual(s.ether(), before, Component.literal(mode.name() + ": a second that ends carried is not paid for"));
					s.run(5);
					helper.assertTrue(mode.active().apply(s), mode.name() + " is still on after the ride");
					near(helper, s.modifier(), 0.30, mode.name() + ": the road still gives the bonus");
					helper.assertValueEqual(s.ether(), before, Component.literal(mode.name() + ": and costs nothing"));
					mode.stop().accept(s);
					helper.assertFalse(mode.active().apply(s), mode.name() + " is off");
					s.run(3);
					helper.assertValueEqual(s.ether(), before - 3 * 9, Component.literal(mode.name() + ": on his feet again the road pays"));
				} finally {
					s.player.stopFallFlying();
					s.player.getAbilities().flying = false;
					s.player.setSwimming(false);
				}
			});
		}
		helper.succeed();
	}

	/**
	 * What the payment looks at is the path walked over the second, not the net distance: going back and forth along a +30% road
	 * (the net movement is nil) pays like running on, a creep of 0.8 blocks over the second pays nothing and one of 1.2 pays.
	 */
	@GameTest
	public void theRoadIsPaidForThePathWalked(GameTestHelper helper) {
		scene(helper, s -> {
			s.road(6);
			s.run(2);
			int before = s.ether();
			double x0 = s.player.getX();
			for (int i = 0; i < 12; i++) {
				s.player.snapTo(x0 + (i % 2 == 0 ? 0.5 : 0.0), s.ground, s.player.getZ());
				s.player.setOnGround(true);
				s.pass();
			}
			near(helper, s.modifier(), 0.30, "the bonus holds while he strafes");
			helper.assertValueEqual(s.ether(), before - 3 * 9, Component.literal("three seconds of going back and forth pay like running"));
			for (int i = 1; i <= 4; i++) {
				s.player.snapTo(x0 + 0.2 * i, s.ground, s.player.getZ());
				s.player.setOnGround(true);
				s.pass();
			}
			helper.assertValueEqual(s.ether(), before - 3 * 9, Component.literal("a creep of 0.8 blocks a second pays nothing"));
			for (int i = 1; i <= 4; i++) {
				s.player.snapTo(x0 + 0.8 + 0.3 * i, s.ground, s.player.getZ());
				s.player.setOnGround(true);
				s.pass();
			}
			helper.assertValueEqual(s.ether(), before - 4 * 9, Component.literal("one of 1.2 blocks a second pays"));
		});
		helper.succeed();
	}

	/**
	 * A teleport is no step: a wearer who lands 500 blocks away (a command, a pearl, a chorus fruit) marks the place and counts
	 * nothing there, and the next step he takes counts; a hop of 8 cells is still a step, one of 9 is not.
	 */
	@GameTest
	public void aTeleportIsNoStep(GameTestHelper helper) {
		scene(helper, s -> {
			s.pass();
			s.stand(1, 0);
			s.pass();
			helper.assertValueEqual(s.stored(1, 0), 1, Component.literal("a step counts"));
			s.stand(9, 0);
			s.pass();
			helper.assertValueEqual(s.stored(9, 0), 1, Component.literal("8 cells is still a step"));
			s.stand(18, 0);
			s.pass();
			helper.assertValueEqual(s.stored(18, 0), 0, Component.literal("9 cells is a hop: the landing only marks the place"));
			s.stand(19, 0);
			s.pass();
			helper.assertValueEqual(s.stored(19, 0), 1, Component.literal("the next step counts"));
			s.stand(500, 0);
			s.pass();
			helper.assertValueEqual(s.stored(500, 0), 0, Component.literal("500 blocks away: nothing counts"));
			helper.assertValueEqual(s.route().size(), 3, Component.literal("three cells, none of them the landings"));
			s.stand(501, 0);
			s.pass();
			helper.assertValueEqual(s.stored(501, 0), 1, Component.literal("the step after a teleport counts"));
		});
		helper.succeed();
	}

	/**
	 * Leggings changed for another pair (a fresh one issued to the wearer) start from a first look: the step off the cell the old
	 * pair knew only marks the place on the new memory, the cell after it counts there.
	 */
	@GameTest
	public void aNewPairOfLeggingsStartsFromAFirstLook(GameTestHelper helper) {
		scene(helper, s -> {
			s.pass();
			s.stand(1, 0);
			s.pass();
			helper.assertValueEqual(s.stored(1, 0), 1, Component.literal("the old pair counted"));
			ItemStack fresh = TestUtil.master(helper, "storm_petrel", s.player.nameAndId(), 1);
			UUID instance = Artifacts.data(fresh).instance();
			try {
				s.player.setItemSlot(EquipmentSlot.LEGS, fresh);
				s.stand(2, 0);
				s.pass();
				RouteData.Route route = s.data.find(instance);
				helper.assertTrue(route != null, "the new pair has a memory");
				helper.assertValueEqual(route.size(), 0, Component.literal("the first step in the new pair only marks the place"));
				s.stand(3, 0);
				s.pass();
				helper.assertValueEqual(route.size(), 1, Component.literal("the next cell counts on the new memory"));
				helper.assertValueEqual(route.count(s.level.dimension(), s.cell(3, 0), s.routeNow, rules().decayTicks()), 1, Component.literal("and it is that cell"));
				helper.assertValueEqual(s.stored(2, 0), 0, Component.literal("the old memory did not take it"));
			} finally {
				s.data.forget(instance);
			}
		});
		helper.succeed();
	}

	/** A spectator counts nothing and carries no bonus; back in survival the walk starts again from a first look. */
	@GameTest
	public void aSpectatorDoesNotWalk(GameTestHelper helper) {
		scene(helper, s -> {
			s.seed(0, 0, 0, 6);
			s.passes(5);
			near(helper, s.modifier(), 0.30, "the bonus before");
			s.player.setGameMode(GameType.SPECTATOR);
			s.stand(1, 0);
			s.pass();
			helper.assertValueEqual(s.modifier(), 0.0, Component.literal("a spectator has no modifier"));
			s.stand(2, 0);
			s.pass();
			helper.assertValueEqual(s.stored(2, 0), 0, Component.literal("and counts nothing"));
			helper.assertValueEqual(s.route().view().size(), 1, Component.literal("only the seeded cell is there"));
			s.player.setGameMode(GameType.SURVIVAL);
			s.stand(0, 0);
			s.pass();
			helper.assertTrue(s.modifier() > 0.0 && s.modifier() < 0.30 - EPS, "back in survival the bonus climbs again from 0: " + s.modifier());
		});
		helper.succeed();
	}

	// ----- The bonus

	/**
	 * +5% for each count of the best cell, up to +30% at 6: the cell under the feet at 1 to 6 gives 0.05 to 0.30 and the
	 * attribute reads that; the best of the 3x3x3 block wins over the cell under the feet (a diagonal neighbour, a block above,
	 * a block below), and a cell two away adds nothing. The sign reads the count of that cell.
	 */
	@GameTest
	public void fivePercentPerCountOfTheBestCell(GameTestHelper helper) {
		for (int count = 1; count <= 6; count++) {
			int c = count;
			scene(helper, s -> {
				s.seed(0, 0, 0, c);
				s.passes(5);
				near(helper, s.modifier(), 0.05 * c, "count " + c);
				near(helper, s.ratio(), 1.0 + 0.05 * c, "the speed at count " + c);
				helper.assertValueEqual(BeatenPath.signCount(s.player), c, Component.literal("the sign reads " + c));
			});
		}
		// The best of the neighbourhood, not the cell under the feet
		scene(helper, s -> {
			s.seed(0, 0, 0, 1);
			s.seed(1, 0, 1, 4);
			s.seed(2, 0, 0, 6);
			s.seed(-2, 0, 0, 6);
			s.passes(5);
			near(helper, s.modifier(), 0.20, "a diagonal neighbour at 4 beats the feet at 1; the 6s two cells away do not count");
			helper.assertValueEqual(BeatenPath.signCount(s.player), 4, Component.literal("the sign reads the best cell"));
			s.seed(0, 1, 0, 5);
			s.passes(5);
			near(helper, s.modifier(), 0.25, "a block above counts");
			s.seed(-1, -1, 0, 6);
			s.passes(5);
			near(helper, s.modifier(), 0.30, "a block below counts");
			BeatenPath.forget(s.player);
			s.stand(5, 5);
			s.passes(6);
			helper.assertValueEqual(s.modifier(), 0.0, Component.literal("a first look at new ground: no bonus"));
			helper.assertValueEqual(BeatenPath.signCount(s.player), 0, Component.literal("and the sign reads 0"));
			s.stand(6, 5);
			s.passes(1);
			near(helper, s.modifier(), 0.05, "the next cell entered counts 1: +5%");
			helper.assertValueEqual(BeatenPath.signCount(s.player), 1, Component.literal("and the sign reads 1"));
		});
		helper.succeed();
	}

	/**
	 * The applied bonus moves toward the target in a straight line, 0.075 for each pass of 5 ticks: 0 to +30% in 20 ticks, a
	 * smaller target is reached in one pass, and leaving the road brings it back down at the same pace to nothing.
	 */
	@GameTest
	public void theBonusRampsOverASecond(GameTestHelper helper) {
		scene(helper, s -> {
			s.seed(0, 0, 0, 6);
			List<Double> up = new ArrayList<>();
			for (int i = 0; i < 6; i++) {
				s.pass();
				up.add(s.modifier());
			}
			double[] expectedUp = {0.075, 0.15, 0.225, 0.30, 0.30, 0.30};
			for (int i = 0; i < expectedUp.length; i++) near(helper, up.get(i), expectedUp[i], "pass " + (i + 1) + " of the climb");
			s.stand(5, 5);
			List<Double> down = new ArrayList<>();
			for (int i = 0; i < 5; i++) {
				s.pass();
				down.add(s.modifier());
			}
			// The cell entered on the new ground counts 1: it keeps +5%
			double[] expectedDown = {0.225, 0.15, 0.075, 0.05, 0.05};
			for (int i = 0; i < expectedDown.length; i++) near(helper, down.get(i), expectedDown[i], "pass " + (i + 1) + " of the fall");
			// Away from every remembered cell, with nothing entered: the bonus goes all the way to nothing
			BeatenPath.forget(s.player);
			s.stand(30, 30);
			List<Double> away = new ArrayList<>();
			for (int i = 0; i < 2; i++) {
				s.pass();
				away.add(s.modifier());
			}
			near(helper, away.get(0), 0.0, "a new look at new ground");
			helper.assertTrue(s.player.getAttribute(Attributes.MOVEMENT_SPEED).getModifier(BeatenPath.MODIFIER) == null, "at 0 the modifier is gone");
		});
		scene(helper, s -> {
			s.seed(0, 0, 0, 6);
			s.passes(5);
			near(helper, s.modifier(), 0.30, "on the road");
			s.stand(5, 5);
			s.passes(1);
			near(helper, s.modifier(), 0.225, "the first step off it: one pass of the fall");
			s.passes(4);
			near(helper, s.modifier(), 0.05, "the new cell entered keeps +5%");
		});
		scene(helper, s -> {
			s.seed(0, 0, 0, 1);
			s.pass();
			near(helper, s.modifier(), 0.05, "+5% is reached in the first pass");
		});
		helper.succeed();
	}

	/**
	 * The decay is felt on the road: a +30% cell stood on and never passed again keeps +30% until 30 minutes after its last pass,
	 * then loses 5% for each 30 minutes, +25% at 30, +20% at 60, down to nothing at 3 hours; the sign follows.
	 */
	@GameTest
	public void theBonusDecaysWithTheCells(GameTestHelper helper) {
		scene(helper, s -> {
			s.seed(0, 0, 0, 6);
			long last = s.routeNow - 1;
			long decay = rules().decayTicks();
			s.passes(5);
			near(helper, s.modifier(), 0.30, "fresh");
			// One tick before 30 minutes after the last pass: still a 6
			s.advance(last + decay - 1 - s.routeNow);
			s.pass();
			near(helper, s.modifier(), 0.30, "one tick short of 30 minutes");
			helper.assertValueEqual(BeatenPath.signCount(s.player), 6, Component.literal("the sign reads 6"));
			double[] expected = {0.25, 0.20, 0.15, 0.10, 0.05, 0.0};
			for (int i = 0; i < expected.length; i++) {
				s.pass();
				near(helper, s.modifier(), expected[i], "after " + (i + 1) + " periods of 30 minutes");
				helper.assertValueEqual(BeatenPath.signCount(s.player), 5 - i < 0 ? 0 : 5 - i, Component.literal("the sign after " + (i + 1) + " periods"));
				s.advance(decay);
			}
			helper.assertTrue(s.player.getAttribute(Attributes.MOVEMENT_SPEED).getModifier(BeatenPath.MODIFIER) == null, "no modifier when nothing is left");
		});
		helper.succeed();
	}

	/**
	 * A jump or a fall keeps the bonus the ground gave: in the air, over the same cells, the block the feet are over is a block
	 * up and the road is out of the look, but the bonus holds (the ground is what gives it); the landing reads the ground again.
	 */
	@GameTest
	public void aJumpKeepsTheBonus(GameTestHelper helper) {
		scene(helper, s -> {
			s.seed(0, 0, 0, 6);
			s.passes(5);
			near(helper, s.modifier(), 0.30, "on the road");
			s.player.setOnGround(false);
			s.player.snapTo(s.cellX + 0.5, s.ground + 1.2, s.cellZ + 0.5);
			s.passes(3);
			near(helper, s.modifier(), 0.30, "at the top of a jump the bonus holds");
			helper.assertValueEqual(BeatenPath.signCount(s.player), 6, Component.literal("and so does the sign"));
			s.stand(0, 0);
			s.pass();
			near(helper, s.modifier(), 0.30, "landed on the road");
			s.player.setOnGround(false);
			s.player.snapTo(s.cellX + 20.5, s.ground + 3.0, s.cellZ + 0.5);
			s.passes(3);
			near(helper, s.modifier(), 0.30, "a fall over new ground holds it too, until the ground is read");
			s.stand(20, 0);
			s.pass();
			near(helper, s.modifier(), 0.225, "the landing reads the ground: nothing here, the bonus goes down a step");
		});
		helper.succeed();
	}

	/**
	 * The modifier is the transient MOVEMENT_SPEED modifier veldar:beaten_path, ADD_MULTIPLIED_TOTAL, and nothing else: no
	 * vanilla effect ever shows on the player (the list is empty through the whole walk) and the permanent modifiers are
	 * untouched; the combat clock does not silence it.
	 */
	@GameTest
	public void neverAVanillaEffectAndNotSilencedInCombat(GameTestHelper helper) {
		scene(helper, s -> {
			s.road(6);
			AttributeInstance speed = s.player.getAttribute(Attributes.MOVEMENT_SPEED);
			int permanent = speed.getPermanentModifiers().size();
			helper.assertTrue(s.player.getActiveEffects().isEmpty(), "no effect before");
			s.run(2);
			helper.assertTrue(s.player.getActiveEffects().isEmpty(), "no effect on the road");
			AttributeModifier modifier = speed.getModifier(BeatenPath.MODIFIER);
			helper.assertTrue(modifier != null, "the modifier is there");
			helper.assertValueEqual(modifier.operation(), AttributeModifier.Operation.ADD_MULTIPLIED_TOTAL, Component.literal("operation"));
			helper.assertValueEqual(modifier.id(), TestUtil.id("beaten_path"), Component.literal("id"));
			helper.assertTrue(!speed.getPermanentModifiers().contains(modifier), "transient: never saved");
			helper.assertValueEqual(speed.getPermanentModifiers().size(), permanent, Component.literal("the permanent ones are as they were"));
			CombatClock.start(s.player);
			try {
				s.run(1);
				near(helper, s.modifier(), 0.30, "the combat clock does not silence the road");
				helper.assertTrue(s.player.getActiveEffects().isEmpty(), "and still no effect");
			} finally {
				CombatClock.clear(s.player);
			}
		});
		helper.succeed();
	}

	// ----- The Speed effect

	/**
	 * The strongest works, they do not stack. Speed amplifier a gives +20% x (a + 1): Speed I (+20%) under a road of +30% tops
	 * the total up to exactly +30% (the modifier is 1.3 / 1.2 - 1); Speed II (+40%) leaves no road modifier at all; a road
	 * equal to the effect or under it gives none. The road never adds an effect, never changes the one the player has, and
	 * takes the modifier back when the effect goes.
	 */
	@GameTest
	public void theSpeedEffectDoesNotStack(GameTestHelper helper) {
		scene(helper, s -> {
			s.seed(0, 0, 0, 6);
			s.passes(5);
			near(helper, s.ratio(), 1.30, "without an effect: +30%");
			s.player.addEffect(new MobEffectInstance(MobEffects.SPEED, 12000, 0));
			near(helper, s.ratio(), 1.30 * (1.0 + SPEED), "(the effect and the modifier would multiply)");
			s.pass();
			near(helper, s.modifier(), 1.3 / (1.0 + SPEED) - 1.0, "Speed I under +30%: tops up to the road");
			near(helper, s.ratio(), 1.30, "the total is +30%, not +56%");
			MobEffectInstance kept = s.player.getEffect(MobEffects.SPEED);
			helper.assertTrue(kept != null && kept.getAmplifier() == 0 && kept.getDuration() == 12000, "the player's effect is untouched");
			helper.assertValueEqual(s.player.getActiveEffects().size(), 1, Component.literal("and the road added none"));
			s.player.removeEffect(MobEffects.SPEED);
			s.pass();
			near(helper, s.modifier(), 0.30, "the effect gone: the whole road again");
			near(helper, s.ratio(), 1.30, "+30%");
			s.player.addEffect(new MobEffectInstance(MobEffects.SPEED, 12000, 1));
			s.pass();
			helper.assertValueEqual(s.modifier(), 0.0, Component.literal("Speed II (+40%) is stronger than +30%: no road modifier"));
			near(helper, s.ratio(), 1.0 + 2 * SPEED, "only the effect");
			s.player.removeEffect(MobEffects.SPEED);
			// A road equal to the effect: +20% under Speed I is not stronger either
			s.stand(8, 8);
			s.seed(8, 0, 8, 4);
			s.passes(5);
			near(helper, s.modifier(), 0.20, "+20% alone");
			s.player.addEffect(new MobEffectInstance(MobEffects.SPEED, 12000, 0));
			s.pass();
			helper.assertValueEqual(s.modifier(), 0.0, Component.literal("a road equal to the effect gives no modifier"));
			near(helper, s.ratio(), 1.0 + SPEED, "the effect alone");
			s.player.removeEffect(MobEffects.SPEED);
			s.stand(16, 16);
			s.seed(16, 0, 16, 3);
			s.passes(5);
			s.player.addEffect(new MobEffectInstance(MobEffects.SPEED, 12000, 0));
			s.pass();
			helper.assertValueEqual(s.modifier(), 0.0, Component.literal("+15% under Speed I: nothing"));
			near(helper, s.ratio(), 1.0 + SPEED, "the effect alone");
		});
		helper.succeed();
	}

	/**
	 * The road pays on its own bonus: under Speed I a +30% road still pays its second (0.09), as without the effect; under
	 * Speed II, which is stronger, the road costs nothing.
	 */
	@GameTest
	public void theRoadPaysOnItsOwnBonusOrNotAtAll(GameTestHelper helper) {
		scene(helper, s -> {
			s.road(6);
			s.player.addEffect(new MobEffectInstance(MobEffects.SPEED, 12000, 0));
			s.run(3);
			helper.assertValueEqual(s.ether(), 1300 - 3 * 9, Component.literal("Speed I under +30%: the road pays 0.09 a second"));
			near(helper, s.ratio(), 1.30, "and the total is +30%");
			s.player.removeEffect(MobEffects.SPEED);
			s.player.addEffect(new MobEffectInstance(MobEffects.SPEED, 12000, 1));
			int before = s.ether();
			s.run(3);
			helper.assertValueEqual(s.ether(), before, Component.literal("Speed II: the road costs nothing"));
			s.player.removeEffect(MobEffects.SPEED);
		});
		helper.succeed();
	}

	// ----- The payment

	/**
	 * The road by the second through the core: exactly 0.007 of the full reserve at +30% (0.091 of 13, 0.154 of 22), in
	 * proportion to (bonus - 0.10) / 0.20 below it, and nothing at +10% or less; counted in the accounting. A second is four
	 * passes; the first three pay nothing. Standing still pays nothing (docs: «пока бежишь»); run_blocks 0 pays standing too.
	 */
	@GameTest
	public void theRoadIsPaidBySecondAboveTenPercent(GameTestHelper helper) {
		scene(helper, s -> {
			s.road(6);
			// Three passes: the bonus is still climbing, the second is not over
			for (int i = 0; i < 3; i++) {
				s.walk();
				s.pass();
			}
			helper.assertValueEqual(s.ether(), 1300, Component.literal("three passes pay nothing"));
			s.walk();
			s.pass();
			helper.assertValueEqual(s.ether(), 1300 - 9, Component.literal("the fourth pass ends the second: 0.007 of 13 rounded"));
			s.run(1);
			helper.assertValueEqual(s.ether(), 1300 - 18, Component.literal("and 0.09 each second after"));
			helper.assertValueEqual(ManaStats.spentCenti(s.player.getUUID(), BEATEN_PATH), 18L, Component.literal("the accounting counts it"));
		});
		// Reserve 13: 0.091 at +30%, 0.06825 at +25%, 0.02275 at +15%, nothing at +10% and +5%
		Map<Integer, Integer> perSecondAtThirteen = Map.of(6, 9, 5, 7, 3, 2, 2, 0, 1, 0);
		perSecondAtThirteen.forEach((count, price) -> scene(helper, s -> {
			s.road(count);
			s.run(3);
			helper.assertValueEqual(s.ether(), 1300 - 3 * price, Component.literal("count " + count + " at reserve 13"));
		}));
		// Reserve 22: 0.154 at +30%, 0.077 at +20%, 0.0385 at +15%, nothing at +10%
		Map<Integer, Integer> perSecondAtTwentyTwo = Map.of(6, 15, 4, 8, 3, 4, 2, 0);
		perSecondAtTwentyTwo.forEach((count, price) -> scene(helper, s -> {
			s.player.getInventory().setItem(20, ManaTestUtil.tiered(helper, "dry_wind", s.player.nameAndId(), 1, 3));
			ManaService.fill(s.player);
			helper.assertValueEqual(s.ether(), 2200, Component.literal("the reserve with the leggings and tier-3 sword"));
			s.road(count);
			s.run(3);
			helper.assertValueEqual(s.ether(), 2200 - 3 * price, Component.literal("count " + count + " at reserve 22"));
		}, "dry_wind"));
		// Standing still on a +30% road pays nothing; the same road run on pays
		scene(helper, s -> {
			s.road(6);
			s.passes(24);
			near(helper, s.modifier(), 0.30, "standing on the road the bonus is there");
			helper.assertValueEqual(s.ether(), 1300, Component.literal("and costs nothing while he does not move"));
			s.run(2);
			helper.assertValueEqual(s.ether(), 1300 - 18, Component.literal("running pays"));
		});
		// With run_blocks at 0 the road is paid standing too
		TestUtil.withTable(table -> TestUtil.withParams(table, "beaten_path", Map.of("run_blocks", 0F)), () -> scene(helper, s -> {
			s.road(6);
			s.passes(8);
			helper.assertValueEqual(s.ether(), 1300 - 9 * 2, Component.literal("run_blocks 0: paid standing, a second after a second"));
		}));
		helper.succeed();
	}

	/** Nothing at +10% or less: a count of 2 (exactly +10%) never takes Ether and never makes the road weak, even from a low flask. */
	@GameTest
	public void nothingIsTakenAtTenPercent(GameTestHelper helper) {
		scene(helper, s -> {
			s.road(2);
			ManaService.set(s.player, 395);
			s.run(5);
			near(helper, s.modifier(), 0.10, "+10%");
			helper.assertValueEqual(s.ether(), 395, Component.literal("nothing taken at +10%"));
			helper.assertFalse(DripService.isWeak(s.player, BEATEN_PATH), "and no weak flag");
		});
		helper.succeed();
	}

	/**
	 * Under the line the road is weak: the answer WEAK caps the bonus at +10% and takes nothing; it stays weak while the Ether
	 * has not climbed to the line plus the wake share (5.20 here), however close to it; then the full bonus returns and the
	 * road pays again. The line is 3.90 at reserve 13.
	 */
	@GameTest
	public void underTheLineTheRoadIsWeakAndFree(GameTestHelper helper) {
		scene(helper, s -> {
			s.road(6);
			ManaService.set(s.player, 395);
			helper.assertValueEqual(DripService.line(s.player), 390, Component.literal("the line"));
			helper.assertValueEqual(DripService.wakeMargin(s.player), 130, Component.literal("the wake margin"));
			s.run(1);
			helper.assertValueEqual(s.ether(), 395, Component.literal("a second of 0.09 would leave 3.86, under the line: refused, nothing taken"));
			helper.assertTrue(DripService.isWeak(s.player, BEATEN_PATH), "weak");
			s.run(1);
			near(helper, s.modifier(), 0.10, "weak: capped at +10%");
			near(helper, s.ratio(), 1.10, "the speed is +10%");
			s.run(5);
			helper.assertValueEqual(s.ether(), 395, Component.literal("and free"));
			near(helper, s.modifier(), 0.10, "still +10%");
			helper.assertValueEqual(BeatenPath.signCount(s.player), 6, Component.literal("the cell is still a 6"));
			// A regeneration pass after setting 5.00 still leaves the flask below the wake.
			ManaService.set(s.player, 500);
			ManaService.pass(s.player);
			helper.assertTrue(s.ether() < 520, "under the wake");
			s.run(2);
			near(helper, s.modifier(), 0.10, "still weak under 5.20");
			helper.assertTrue(DripService.isWeak(s.player, BEATEN_PATH), "still weak");
			// At the line plus 10% the flag wakes at the core's once-a-second look and the road is full again
			ManaService.set(s.player, 520);
			ManaService.pass(s.player);
			helper.assertFalse(DripService.isWeak(s.player, BEATEN_PATH), "awake at 5.20");
			int woke = s.ether();
			s.run(2);
			near(helper, s.modifier(), 0.30, "the full bonus is back");
			helper.assertTrue(s.ether() < woke, "and pays again");
		});
		helper.succeed();
	}

	/**
	 * The second is paid on the bonus applied now, not on the one the ground gives: a wearer who steps off a +30% road on the
	 * third pass of a second has +22.5% on that pass and +15% on the fourth, and the fourth pays the price of +15% (0.02275, 2 in
	 * hundredths), not 0 (the bonus of the new ground is +5%) and not 9 (the road he left).
	 */
	@GameTest
	public void theSecondIsPaidOnTheAppliedBonus(GameTestHelper helper) {
		scene(helper, s -> {
			s.road(6);
			s.run(2);
			int before = s.ether();
			s.walk();
			s.pass();
			s.walk();
			s.pass();
			helper.assertValueEqual(s.ether(), before, Component.literal("two passes of the second on the road pay nothing"));
			// Off the road, five cells to the side: the ground there gives +5% once the first cell is entered
			s.player.snapTo(s.player.getX(), s.ground, s.player.getZ() + 5.0);
			s.player.setOnGround(true);
			s.pass();
			near(helper, s.modifier(), 0.225, "the third pass: one step down from +30%");
			s.walk();
			s.pass();
			near(helper, s.modifier(), 0.15, "the fourth pass: two steps down");
			helper.assertValueEqual(s.ether(), before - 2, Component.literal("the second is paid on +15%: 0.02275 Ether, 2 in hundredths"));
		});
		helper.succeed();
	}

	/**
	 * The weak cap is reached in steps like any other change of the bonus: after the second that could not be paid, the +30% a
	 * wearer had falls to +10% by 0.075 a pass, 22.5%, 15%, 10%, and does not jump.
	 */
	@GameTest
	public void theWeakCapIsReachedInSteps(GameTestHelper helper) {
		scene(helper, s -> {
			s.road(6);
			ManaService.set(s.player, 395);
			s.run(1);
			helper.assertTrue(DripService.isWeak(s.player, BEATEN_PATH), "the refused second made the road weak");
			near(helper, s.modifier(), 0.30, "the bonus was still full on that pass");
			double[] expected = {0.225, 0.15, 0.10, 0.10};
			for (int i = 0; i < expected.length; i++) {
				s.walk();
				s.pass();
				near(helper, s.modifier(), expected[i], "pass " + (i + 1) + " after the refusal");
			}
			helper.assertValueEqual(s.ether(), 395, Component.literal("and nothing was taken"));
		});
		helper.succeed();
	}

	/**
	 * A login under the line marks the weak flags to be worked out (the core does it at the first look at them): the road asks at
	 * its first pass and is weak from then on, never above +10%, instead of running at the full bonus until the core's own
	 * second comes round.
	 */
	@GameTest
	public void aLoginUnderTheLineIsWeakFromTheFirstPass(GameTestHelper helper) {
		scene(helper, s -> {
			s.road(6);
			ManaService.set(s.player, 200);
			ServerPlayerEvents.JOIN.invoker().onJoin(s.player);
			s.run(1);
			near(helper, s.modifier(), 0.10, "weak from the first pass: never above +10%");
			helper.assertValueEqual(s.ether(), 200, Component.literal("and nothing taken"));
			helper.assertTrue(DripService.isWeak(s.player, BEATEN_PATH), "weak");
		});
		helper.succeed();
	}

	/**
	 * The remainder rule of the core lifts the line of the drops: at stage 2 the Вешки of the same leggings are a ready event
	 * worth 18, cut to the reserve of 13, so the line is the whole flask and the road is weak at once, at +10% and free, even
	 * with the flask full. At stage 1 (no event power) the line is the 30% of the reserve and the road is full again.
	 */
	@GameTest
	public void aReadyEventPowerLiftsTheLineAboveTheRoad(GameTestHelper helper) {
		scene(helper, s -> {
			s.road(6);
			s.run(2);
			near(helper, s.modifier(), 0.30, "stage 1: the full road");
			helper.assertTrue(ManaService.remainder(s.player) == null, "stage 1: nothing is kept for an event");
			helper.assertValueEqual(DripService.line(s.player), 390, Component.literal("stage 1: the line is 30% of the reserve"));
			Identifier waymarks = TestUtil.id("waymarks");
			MasterService.setStage(s.server, TestUtil.id("storm_petrel"), 2);
			ManaService.Remainder kept = ManaService.remainder(s.player);
			helper.assertTrue(kept != null && kept.power().equals(waymarks) && kept.centi() == 1300, "stage 2: the Вешки keep the whole flask: " + kept);
			helper.assertValueEqual(DripService.line(s.player), 1300, Component.literal("the line is the whole flask"));
			ManaService.fill(s.player);
			s.run(2);
			helper.assertTrue(DripService.isWeak(s.player, BEATEN_PATH), "weak at the first second that cannot be paid");
			s.run(2);
			near(helper, s.modifier(), 0.10, "stage 2: capped at +10%");
			helper.assertValueEqual(s.ether(), 1300, Component.literal("and nothing taken"));
			MasterService.setStage(s.server, TestUtil.id("storm_petrel"), 1);
			ManaService.pass(s.player);
			helper.assertFalse(DripService.isWeak(s.player, BEATEN_PATH), "stage 1 again: awake at the core's look");
			s.run(2);
			near(helper, s.modifier(), 0.30, "the full road is back");
			helper.assertTrue(s.ether() < 1300, "and pays");
		});
		helper.succeed();
	}

	/** Creative pays nothing (the core's rule) and still runs at the full bonus, also under the line. */
	@GameTest
	public void creativePaysNothing(GameTestHelper helper) {
		scene(helper, s -> {
			s.road(6);
			s.player.setGameMode(GameType.CREATIVE);
			s.run(3);
			near(helper, s.modifier(), 0.30, "creative runs at +30%");
			helper.assertValueEqual(s.ether(), 1300, Component.literal("and pays nothing"));
			ManaService.set(s.player, 100);
			s.run(3);
			near(helper, s.modifier(), 0.30, "under the line in creative: still full");
			helper.assertValueEqual(s.ether(), 100, Component.literal("and still nothing"));
		});
		helper.succeed();
	}

	// ----- Where it ends

	/**
	 * The modifier goes when the power leaves the loadout: the leggings taken off, another player's leggings,
	 * the stage lowered to 0, the leggings in the hand; it comes back when the power does. A pass
	 * finds it (the 5-tick pass of the server).
	 */
	@GameTest
	public void theModifierGoesWhenThePowerLeaves(GameTestHelper helper) {
		scene(helper, s -> {
			s.road(6);
			s.run(2);
			near(helper, s.modifier(), 0.30, "on the road");
			// Taken off
			ItemStack worn = s.player.getItemBySlot(EquipmentSlot.LEGS);
			s.player.setItemSlot(EquipmentSlot.LEGS, ItemStack.EMPTY);
			s.pass();
			helper.assertValueEqual(s.modifier(), 0.0, Component.literal("leggings off"));
			helper.assertValueEqual(BeatenPath.applied(s.player), 0.0, Component.literal("and nothing remembered of the bonus"));
			helper.assertValueEqual(BeatenPath.signCount(s.player), 0, Component.literal("the sign reads 0"));
			helper.assertValueEqual(s.ratio(), 1.0, Component.literal("the speed is the base"));
			// Put on again: the bonus climbs from 0
			s.player.setItemSlot(EquipmentSlot.LEGS, worn);
			s.pass();
			near(helper, s.modifier(), 0.075, "on again: from 0");
			// Another player's leggings
			ItemStack theirs = TestUtil.master(helper, "storm_petrel", TestUtil.player(), 1);
			s.player.setItemSlot(EquipmentSlot.LEGS, theirs);
			s.pass();
			helper.assertValueEqual(s.modifier(), 0.0, Component.literal("another player's leggings"));
			s.player.setItemSlot(EquipmentSlot.LEGS, worn);
			s.pass();
			helper.assertValueEqual(s.modifier(), 0.0, Component.literal("the former owner cannot use his older leggings"));
		});
		scene(helper, s -> {
			s.road(6);
			s.run(2);
			near(helper, s.modifier(), 0.30, "on the road");
			MasterService.setStage(s.server, TestUtil.id("storm_petrel"), 0);
			s.pass();
			helper.assertValueEqual(s.modifier(), 0.0, Component.literal("stage 0: the power sleeps"));
			MasterService.setStage(s.server, TestUtil.id("storm_petrel"), 1);
			s.pass();
			helper.assertTrue(s.modifier() > 0.0, "stage 1: back");
		});
		scene(helper, s -> {
			s.road(6);
			s.run(2);
			ItemStack worn = s.player.getItemBySlot(EquipmentSlot.LEGS);
			s.player.setItemSlot(EquipmentSlot.LEGS, ItemStack.EMPTY);
			s.player.setItemSlot(EquipmentSlot.MAINHAND, worn);
			s.pass();
			helper.assertValueEqual(s.modifier(), 0.0, Component.literal("the leggings in the hand grant nothing"));
		});
		helper.succeed();
	}

	/** On death the modifier is gone at once, with no pass needed; the memory of the leggings stays. */
	@GameTest
	public void deathTakesTheModifier(GameTestHelper helper) {
		connectedScene(helper, s -> {
			s.road(6);
			s.run(2);
			near(helper, s.modifier(), 0.30, "on the road");
			int cells = s.route().size();
			s.player.kill(s.level);
			helper.assertFalse(s.player.isAlive(), "he died");
			helper.assertValueEqual(s.modifier(), 0.0, Component.literal("the modifier went with him, before any pass"));
			helper.assertValueEqual(BeatenPath.applied(s.player), 0.0, Component.literal("and the bonus"));
			helper.assertValueEqual(s.route().size(), cells, Component.literal("the leggings keep their memory"));
		});
		helper.succeed();
	}

	/** Leaving the game takes the modifier at once and forgets the walk. */
	@GameTest
	public void logoutTakesTheModifier(GameTestHelper helper) {
		connectedScene(helper, s -> {
			s.road(6);
			s.run(2);
			near(helper, s.modifier(), 0.30, "on the road");
			s.leave();
			helper.assertValueEqual(s.modifier(), 0.0, Component.literal("gone at the logout"));
			helper.assertValueEqual(BeatenPath.applied(s.player), 0.0, Component.literal("and forgotten"));
		});
		helper.succeed();
	}

	/**
	 * A change of world keeps it working: the bonus stays through the portal, and the cells of the other world are other cells
	 * (counted there, read there); the road of the first world gives nothing in the second.
	 */
	@GameTest
	public void aChangeOfWorldKeepsItWorking(GameTestHelper helper) {
		connectedScene(helper, s -> {
			ServerLevel nether = s.server.getLevel(Level.NETHER);
			helper.assertTrue(nether != null, "the test world has a Nether");
			s.road(6);
			s.run(2);
			near(helper, s.modifier(), 0.30, "on the road");
			Vec3 at = s.player.position();
			BlockPos block = BlockPos.containing(at);
			// Thirty blocks off the overworld road, so that the cells of the two worlds cannot be mistaken for each other
			s.seed(Level.NETHER, pos(block.getX() + 5, block.getY() - 1, block.getZ() + 30), 6);
			s.player.teleportTo(nether, at.x + 5.0, at.y, at.z + 30.0, Set.of(), s.player.getYRot(), s.player.getXRot(), true);
			try {
				helper.assertTrue(s.player.level() == nether, "now in the Nether");
				s.player.setOnGround(true);
				near(helper, s.modifier(), 0.30, "the modifier came through");
				s.pass();
				near(helper, s.modifier(), 0.30, "and works there, on the cells of that world");
				// Entering a cell there counts there, not in the overworld
				s.player.snapTo(at.x + 6.0, at.y, at.z + 30.0);
				s.player.setOnGround(true);
				s.pass();
				long entered = pos(block.getX() + 6, block.getY() - 1, block.getZ() + 30);
				helper.assertValueEqual(s.route().count(Level.NETHER, entered, s.routeNow, rules().decayTicks()), 1, Component.literal("counted in the Nether"));
				helper.assertValueEqual(s.route().count(Level.OVERWORLD, entered, s.routeNow, rules().decayTicks()), 0, Component.literal("not in the overworld"));
				s.player.teleportTo(s.level, at.x, at.y, at.z, Set.of(), s.player.getYRot(), s.player.getXRot(), true);
				helper.assertTrue(s.player.level() == s.level, "back");
				s.player.setOnGround(true);
				s.pass();
				near(helper, s.modifier(), 0.30, "back on the road of the overworld");
				// Arriving in another world is no step, even three cells from the last one he stood in: the cell landed in only marks the
				// place, the next one entered counts
				s.player.teleportTo(nether, at.x + 3.0, at.y, at.z + 3.0, Set.of(), s.player.getYRot(), s.player.getXRot(), true);
				s.player.setOnGround(true);
				s.pass();
				long landed = pos(block.getX() + 3, block.getY() - 1, block.getZ() + 3);
				helper.assertValueEqual(s.route().count(Level.NETHER, landed, s.routeNow, rules().decayTicks()), 0, Component.literal("the arrival cell is not counted"));
				s.player.snapTo(at.x + 4.0, at.y, at.z + 3.0);
				s.player.setOnGround(true);
				s.pass();
				helper.assertValueEqual(s.route().count(Level.NETHER, pos(block.getX() + 4, block.getY() - 1, block.getZ() + 3), s.routeNow, rules().decayTicks()), 1,
					Component.literal("the step after the arrival counts"));
				// Back in the overworld: the cells counted in the Nether did not leak into it
				s.player.teleportTo(s.level, at.x, at.y, at.z, Set.of(), s.player.getYRot(), s.player.getXRot(), true);
				s.player.setOnGround(true);
				s.pass();
				helper.assertValueEqual(s.route().count(Level.OVERWORLD, landed, s.routeNow, rules().decayTicks()), 0, Component.literal("nothing leaked into the overworld"));
			} finally {
				if (s.player.level() != s.level) s.player.teleportTo(s.level, at.x, at.y, at.z, Set.of(), s.player.getYRot(), s.player.getXRot(), true);
			}
		});
		helper.succeed();
	}

	// ----- The owner

	/**
	 * Leggings that change hands: every count is halved once, floor, at the first look after the change; a second look halves
	 * nothing; the cell at 1 drops out. The wearer here is allowed on leggings issued to Аня, and the owner is changed to
	 * Боря and back.
	 */
	@GameTest
	public void aNewOwnerHalvesWhatTheLeggingsRemember(GameTestHelper helper) {
		NameAndId anya = new NameAndId(UUID.randomUUID(), "Аня");
		NameAndId boris = new NameAndId(UUID.randomUUID(), "Боря");
		sceneOf(helper, false, anya, s -> {
			int[] counts = {6, 5, 3, 2, 1};
			for (int i = 0; i < counts.length; i++) s.seed(i + 10, 0, 10, counts[i]);
			s.pass();
			for (int i = 0; i < counts.length; i++) helper.assertValueEqual(s.stored(i + 10, 10), counts[i], Component.literal("Аня's counts " + i));
			helper.assertValueEqual(s.route().owner(), Optional.of(anya.id()), Component.literal("remembered for Аня"));
			MasterService.setOwner(s.server, TestUtil.id("storm_petrel"), boris);
			s.pass();
			int[] half = {3, 2, 1, 1, 0};
			for (int i = 0; i < counts.length; i++) helper.assertValueEqual(s.stored(i + 10, 10), half[i], Component.literal("halved " + i));
			helper.assertValueEqual(s.route().owner(), Optional.of(boris.id()), Component.literal("remembered for Боря"));
			helper.assertValueEqual(s.route().size(), 4, Component.literal("the cell at 1 dropped"));
			s.passes(4);
			for (int i = 0; i < counts.length; i++) helper.assertValueEqual(s.stored(i + 10, 10), half[i], Component.literal("only once " + i));
			MasterService.setOwner(s.server, TestUtil.id("storm_petrel"), anya);
			s.pass();
			int[] quarter = {1, 1, 0, 0, 0};
			for (int i = 0; i < counts.length; i++) helper.assertValueEqual(s.stored(i + 10, 10), quarter[i], Component.literal("and back to Аня " + i));
		});
		helper.succeed();
	}

	// ----- The suppression seam

	/**
	 * «Road given away until tick» (for the Вешки and the Перекладные): from the call the modifier is gone and the road costs
	 * nothing until the tick; the memory goes on counting; at the tick the bonus starts again from 0. A tick that is not in the
	 * future ends it; it is one player's.
	 */
	@GameTest
	public void theRoadCanBeGivenAway(GameTestHelper helper) {
		scene(helper, s -> {
			s.road(6);
			s.advance(300);
			s.run(2);
			near(helper, s.modifier(), 0.30, "on the road");
			int ether = s.ether();
			long before = lastPass(s, 15);
			BeatenPath.giveAway(s.player, s.tickNow + 200);
			helper.assertTrue(BeatenPath.givenAway(s.player), "given away");
			helper.assertValueEqual(s.modifier(), 0.0, Component.literal("the modifier is gone at once"));
			helper.assertValueEqual(BeatenPath.signCount(s.player), 0, Component.literal("the sign reads 0"));
			s.run(5);
			helper.assertValueEqual(s.modifier(), 0.0, Component.literal("no modifier for the first 20 passes"));
			helper.assertTrue(BeatenPath.givenAway(s.player), "still given away");
			s.run(5);
			helper.assertValueEqual(s.modifier(), 0.0, Component.literal("nor for the 40"));
			helper.assertValueEqual(s.ether(), ether, Component.literal("and the road costs nothing"));
			helper.assertTrue(lastPass(s, 15) > before, "the memory went on counting while it lasted: a cell entered then was passed");
			helper.assertFalse(BeatenPath.givenAway(s.player), "over at the tick");
			s.pass();
			near(helper, s.modifier(), 0.075, "the bonus starts again from 0");
			s.passes(3);
			near(helper, s.modifier(), 0.30, "and reaches +30%");
			helper.assertValueEqual(s.ether(), ether, Component.literal("he stands still now: the second that starts again is not paid for (he ran 20 blocks while it was given away)"));
			// A tick that is not in the future ends it
			BeatenPath.giveAway(s.player, s.tickNow + 400);
			BeatenPath.giveAway(s.player, s.tickNow + 100);
			s.advance(101);
			helper.assertTrue(BeatenPath.givenAway(s.player), "the short solo relay leaves the original longer giveaway in force");
			s.advance(299);
			helper.assertFalse(BeatenPath.givenAway(s.player), "the original giveaway expires on its own deadline");
			BeatenPath.giveAway(s.player, s.tickNow + 400);
			helper.assertTrue(BeatenPath.givenAway(s.player), "given away again");
			BeatenPath.giveAway(s.player, s.tickNow);
			helper.assertFalse(BeatenPath.givenAway(s.player), "a tick that is now ends it");
			// One player's
			BeatenPath.giveAway(s.player, s.tickNow + 400);
			ServerPlayer other = TestUtil.fakePlayer(helper, GameType.SURVIVAL);
			try {
				helper.assertFalse(BeatenPath.givenAway(other), "it is per player");
			} finally {
				ManaTestUtil.done(other);
			}
			BeatenPath.giveAway(s.player, 0);
		});
		helper.succeed();
	}

	// The game time of the last pass of the cell dx along the road
	private static long lastPass(Road s, int dx) {
		return s.route().view().stream().filter(cell -> cell.pos() == s.cell(dx, 0)).findFirst().orElseThrow().last();
	}

	// ----- Sparks

	private static List<ClientboundLevelParticlesPacket> sparks(List<Object> sent) {
		return TestUtil.Connected.only(sent, ClientboundLevelParticlesPacket.class).stream().filter(packet -> packet.particle() instanceof DustParticleOptions dust
			&& Math.abs(dust.getColor().x() - 0.749F) < 0.01F && Math.abs(dust.getColor().y() - 0.949F) < 0.01F && Math.abs(dust.getColor().z() - 0.9176F) < 0.01F).toList();
	}

	/**
	 * Entering a cell of count 5 or 6 sends one burst of dust in the Буревестник colour (0xBFF2EA) at the feet to everyone in
	 * range: none at 4, none standing still, one for each cell entered; a player 100 blocks away sees nothing.
	 */
	@GameTest
	public void sparksOnTheBestCells(GameTestHelper helper) {
		scene(helper, s -> {
			TestUtil.Connected watcher = TestUtil.connect(helper);
			TestUtil.Connected faraway = TestUtil.connect(helper);
			try {
				Vec3 at = s.player.position();
				faraway.player().snapTo(at.x + 100.0, at.y, at.z);
				s.seed(1, 0, 0, 5);
				s.seed(2, 0, 0, 4);
				s.seed(3, 0, 0, 6);
				s.seed(4, 0, 0, 1);
				s.pass();
				watcher.sent();
				faraway.sent();
				s.stand(1, 0);
				s.pass();
				List<ClientboundLevelParticlesPacket> five = sparks(watcher.sent());
				helper.assertValueEqual(five.size(), 1, Component.literal("one burst for a cell of 5"));
				helper.assertTrue(five.get(0).count() > 0 && five.get(0).count() <= 12, "a small one: " + five.get(0).count());
				helper.assertTrue(Math.abs(five.get(0).x() - (s.cellX + 1.5)) < 1.0E-6 && Math.abs(five.get(0).z() - (s.cellZ + 0.5)) < 1.0E-6, "at the feet");
				helper.assertTrue(five.get(0).y() >= s.ground && five.get(0).y() < s.ground + 0.5, "low, at the feet");
				helper.assertValueEqual(sparks(faraway.sent()).size(), 0, Component.literal("100 blocks away: nothing"));
				s.stand(2, 0);
				s.pass();
				helper.assertValueEqual(sparks(watcher.sent()).size(), 0, Component.literal("a cell of 4 does not spark"));
				s.stand(3, 0);
				s.pass();
				helper.assertValueEqual(sparks(watcher.sent()).size(), 1, Component.literal("a cell of 6 does"));
				s.passes(10);
				helper.assertValueEqual(sparks(watcher.sent()).size(), 0, Component.literal("standing still: no more"));
				s.stand(4, 0);
				s.pass();
				helper.assertValueEqual(sparks(watcher.sent()).size(), 0, Component.literal("a cell of 1: nothing"));
				// A cell entered again inside the ten seconds still counts at 5 and bursts once more
				s.stand(1, 0);
				s.pass();
				helper.assertValueEqual(sparks(watcher.sent()).size(), 1, Component.literal("each entering is a burst"));
				// Nothing for a glider: not entering on foot
				s.player.startFallFlying();
				s.stand(3, 0);
				s.pass();
				s.stand(1, 0);
				s.pass();
				s.player.stopFallFlying();
				helper.assertValueEqual(sparks(watcher.sent()).size(), 0, Component.literal("a glider enters nothing"));
			} finally {
				watcher.leave();
				faraway.leave();
			}
		});
		helper.succeed();
	}

	// ----- The wiring: the server's own schedule and hooks

	// A task of the server's schedule as it is registered: its period and what it runs
	private record Scheduled(int period, Consumer<MinecraftServer> action) {
	}

	// The registered task of this name, null when there is none (VeldarScheduler keeps its tasks in a private list)
	@SuppressWarnings("unchecked")
	private static @Nullable Scheduled scheduled(String name) {
		try {
			Field tasks = VeldarScheduler.class.getDeclaredField("TASKS");
			tasks.setAccessible(true);
			for (Object task : (List<Object>) tasks.get(null)) {
				Method nameOf = task.getClass().getDeclaredMethod("name");
				Method periodOf = task.getClass().getDeclaredMethod("period");
				Method actionOf = task.getClass().getDeclaredMethod("action");
				nameOf.setAccessible(true);
				periodOf.setAccessible(true);
				actionOf.setAccessible(true);
				if (name.equals(nameOf.invoke(task))) return new Scheduled((Integer) periodOf.invoke(task), (Consumer<MinecraftServer>) actionOf.invoke(task));
			}
			return null;
		} catch (ReflectiveOperationException e) {
			throw new IllegalStateException(e);
		}
	}

	/**
	 * The pass and the save are on the server's schedule: the pass every 5 ticks, the save once a minute. The registered pass,
	 * run as the schedule runs it, moves a wearer's bonus a step; the registered save marks the server's store when something is
	 * pending. A task taken off the schedule, or put on it with another period or another action, fails here.
	 */
	@GameTest
	public void theServersScheduleHoldsThePassAndTheSave(GameTestHelper helper) {
		Scheduled pass = scheduled("beaten_path");
		Scheduled save = scheduled("beaten_path_save");
		helper.assertTrue(pass != null, "the pass is on the schedule");
		helper.assertTrue(save != null, "the save is on the schedule");
		helper.assertValueEqual(pass.period(), 5, Component.literal("the pass runs every 5 ticks"));
		helper.assertValueEqual(save.period(), 1200, Component.literal("the save runs once a minute"));
		connectedScene(helper, s -> {
			s.seed(0, 0, 0, 6);
			helper.assertValueEqual(s.modifier(), 0.0, Component.literal("nothing before the pass"));
			pass.action().accept(s.server);
			near(helper, s.modifier(), 0.075, "the registered pass moved the bonus a step");
			boolean wasDirty = s.data.isDirty();
			try {
				s.data.setDirty(false);
				helper.assertTrue(s.data.pending(), "the seeded cells are pending");
				save.action().accept(s.server);
				helper.assertTrue(s.data.isDirty(), "the registered save marked the server's store");
				helper.assertFalse(s.data.pending(), "and nothing is pending after it");
			} finally {
				s.data.setDirty(wasDirty);
			}
		});
		helper.succeed();
	}

	/**
	 * The end of a run saves the last minute: SERVER_STOPPING marks the server's store when something is pending (the hook is
	 * the only one on that event, so firing it from a test runs nothing else). The clock of the memory and the dirty flag are put
	 * back.
	 */
	@GameTest
	public void theStopOfTheServerFlushesTheStore(GameTestHelper helper) {
		BeatenPathRules rules = rules();
		MinecraftServer server = helper.getLevel().getServer();
		RouteData stored = RouteData.get(server);
		UUID id = UUID.randomUUID();
		// The clock of the road scenes, so that a route in flight in another test is not taken for decayed by the flush
		long t = ROUTE_NOW;
		ToLongFunction<MinecraftServer> clock = BeatenPath.setRouteClock(s -> t + 10);
		boolean wasDirty = stored.isDirty();
		try {
			stored.setDirty(false);
			stored.route(id, Optional.empty(), t, rules.decayTicks()).pass(Level.OVERWORLD, pos(0, 64, 0), t, rules);
			helper.assertFalse(stored.isDirty(), "a pass does not mark the store");
			ServerLifecycleEvents.SERVER_STOPPING.invoker().onServerStopping(server);
			helper.assertTrue(stored.isDirty(), "the stop marks it");
			helper.assertFalse(stored.pending(), "and nothing is pending");
		} finally {
			BeatenPath.setRouteClock(clock);
			stored.forget(id);
			stored.setDirty(wasDirty);
		}
		helper.succeed();
	}

	/**
	 * The real schedule runs the pass: a connected wearer standing on his own cell of count 6 gets the modifier from the server's
	 * own passes on the real tick counter, with no call of the test, and the bonus climbs a step of +7.5% for each of them (two
	 * or three fall in 14 ticks). The memory clock stays a seam of the test; everything the scene touched is put back.
	 */
	@GameTest(maxTicks = 60)
	public void theRealScheduleMovesTheBonus(GameTestHelper helper) {
		BeatenPathRules rules = rules();
		MinecraftServer server = helper.getLevel().getServer();
		MasterRegistry registry = TestUtil.registry(helper);
		Identifier petrel = TestUtil.id("storm_petrel");
		Optional<MasterEntry> savedEntry = Optional.ofNullable(registry.entry(petrel));
		ToLongFunction<MinecraftServer> clock = BeatenPath.setRouteClock(s -> ROUTE_NOW);
		RouteData data = RouteData.get(server);
		TestUtil.Connected connection = TestUtil.connect(helper);
		ServerPlayer player = connection.player();
		UUID[] instance = new UUID[1];
		Runnable cleanup = () -> {
			BeatenPath.setRouteClock(clock);
			BeatenPath.forget(player);
			if (instance[0] != null) data.forget(instance[0]);
			registry.restore(petrel, savedEntry.orElse(null));
			ManaTestUtil.done(player);
			connection.leave();
		};
		try {
			// Stone under the feet for the real ticks of the player
			helper.setBlock(new BlockPos(2, 0, 2), Blocks.STONE);
			player.setGameMode(GameType.SURVIVAL);
			player.connection.handleAcceptPlayerLoad(new ServerboundPlayerLoadedPacket());
			ItemStack leggings = TestUtil.master(helper, "storm_petrel", player.nameAndId(), 1);
			player.setItemSlot(EquipmentSlot.LEGS, leggings);
			instance[0] = Artifacts.data(leggings).instance();
			// A full flask: the road is not weak
			ManaService.fill(player);
			Vec3 at = helper.absoluteVec(new Vec3(2.5, 1, 2.5));
			player.snapTo(at.x, at.y, at.z);
			player.setOnGround(true);
			BeatenPath.forget(player);
			RouteData.Route route = data.route(instance[0], Optional.of(player.getUUID()), ROUTE_NOW, rules.decayTicks());
			long below = BlockPos.containing(at).below().asLong();
			for (int i = 0; i < 6; i++) route.pass(Level.OVERWORLD, below, ROUTE_NOW - 1 - 200L * (5 - i), rules);
			AttributeInstance speed = player.getAttribute(Attributes.MOVEMENT_SPEED);
			helper.assertFalse(speed.hasModifier(BeatenPath.MODIFIER), "no modifier before the first pass of the server");
		} catch (RuntimeException e) {
			cleanup.run();
			throw e;
		}
		helper.runAfterDelay(14, () -> {
			try {
				AttributeModifier present = player.getAttribute(Attributes.MOVEMENT_SPEED).getModifier(BeatenPath.MODIFIER);
				helper.assertTrue(present != null, "the server's own passes put the modifier on");
				double amount = present.amount();
				helper.assertTrue(amount >= 0.15 - EPS && amount <= 0.30 + EPS, "two or three passes of 7.5% in 14 ticks: " + amount);
				helper.assertTrue(Math.abs(amount / 0.075 - Math.rint(amount / 0.075)) < 1.0E-6, "whole steps of 7.5%: " + amount);
			} finally {
				cleanup.run();
			}
			helper.succeed();
		});
	}

	// ----- The numbers, the memory counter, the line

	/**
	 * The numbers are in the params of beaten_path.json and are read from the table: the shipped ones are the documented ones,
	 * and a changed param changes the behaviour (step, cap, ramp).
	 */
	@GameTest
	public void theNumbersAreParams(GameTestHelper helper) {
		helper.assertValueEqual(rules(), new BeatenPathRules(0.05, 0.30, 6, 200, 36000, 8000, 20, 5, 1.0), Component.literal("the documented numbers"));
		TestUtil.withTable(table -> TestUtil.withParams(table, "beaten_path", Map.of("ramp_ticks", 40F)), () -> scene(helper, s -> {
			s.seed(0, 0, 0, 6);
			s.pass();
			near(helper, s.modifier(), 0.0375, "ramp 40 ticks: half the pace");
			s.passes(3);
			near(helper, s.modifier(), 0.15, "four passes: +15%");
			s.passes(4);
			near(helper, s.modifier(), 0.30, "eight passes: +30%");
		}));
		TestUtil.withTable(table -> TestUtil.withParams(table, "beaten_path", Map.of("step", 0.1F, "cap", 0.25F)), () -> scene(helper, s -> {
			s.seed(0, 0, 0, 1);
			s.passes(5);
			near(helper, s.modifier(), 0.10, "step 0.1: one count is +10%");
			s.seed(1, 0, 0, 5);
			s.passes(8);
			near(helper, s.modifier(), 0.25, "cap 0.25: five counts of 0.1 stop at +25%");
		}));
		helper.succeed();
	}

	/** No 0.2 step bumps the memory counters: after a long walk the leggings' memory is as it was. */
	@GameTest
	public void theMemoryCounterStaysPut(GameTestHelper helper) {
		scene(helper, s -> {
			Object before = Artifacts.memory(s.player.getItemBySlot(EquipmentSlot.LEGS));
			s.run(10);
			helper.assertTrue(s.route().size() > 5, "cells were counted");
			helper.assertValueEqual(Artifacts.memory(s.player.getItemBySlot(EquipmentSlot.LEGS)), before, Component.literal("«минуты в пути» not bumped"));
		});
		helper.succeed();
	}

	/** The memory line of the Буревестник at tier 2 is in both lang files with the same Russian text. */
	@GameTest
	public void theMemoryLineIsThere(GameTestHelper helper) {
		String key = "veldar.master.storm_petrel.memory.tier.2";
		for (String file : new String[] {"ru_ru.json", "en_us.json"}) {
			Path path = FabricLoader.getInstance().getModContainer(Veldar.MOD_ID).orElseThrow().findPath("assets/veldar/lang/" + file).orElse(null);
			helper.assertTrue(path != null, file + " is in the mod");
			try {
				JsonObject json = JsonParser.parseString(Files.readString(path, StandardCharsets.UTF_8)).getAsJsonObject();
				helper.assertValueEqual(json.get(key).getAsString(), "Знает дороги, которыми вы ходите.", Component.literal(file));
			} catch (IOException e) {
				helper.fail(file + ": " + e);
			}
		}
		helper.succeed();
	}
}
