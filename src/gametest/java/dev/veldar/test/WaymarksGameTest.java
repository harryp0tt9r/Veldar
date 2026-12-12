package dev.veldar.test;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.ToLongFunction;

import net.minecraft.core.BlockPos;
import net.minecraft.core.UUIDUtil;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ServerboundPlayerLoadedPacket;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;

import net.fabricmc.fabric.api.gametest.v1.GameTest;

import dev.veldar.artifact.Artifacts;
import dev.veldar.combat.CombatClock;
import dev.veldar.cooldown.CooldownService;
import dev.veldar.mana.ManaService;
import dev.veldar.master.MasterService;
import dev.veldar.patrol.Wicket;
import dev.veldar.petrel.BeatenPath;
import dev.veldar.petrel.BeatenPathRules;
import dev.veldar.petrel.RouteData;
import dev.veldar.petrel.Waymarks;
import dev.veldar.power.DispatchReport;
import dev.veldar.power.DispatchReport.Outcome;
import dev.veldar.power.LoadoutService;
import dev.veldar.power.PowerDispatcher;
import dev.veldar.power.PowerKey;
import dev.veldar.sign.Sign;
import dev.veldar.sign.SignIds;
import dev.veldar.sign.SignService;
import dev.veldar.starfall.CatchFall;
import dev.veldar.trail.Mark;
import dev.veldar.trail.TrailMemory;

public class WaymarksGameTest {
	private static final long EARLY = 80_000;
	private record Noise(Vec3 origin, int radius) {
	}
	private static Consumer<Noise> hornSpy = noise -> { };

	static {
		Waymarks.HORN_NOISE.register((caster, origin, radius) -> hornSpy.accept(new Noise(origin, radius)));
	}

	private static final class Scene implements AutoCloseable {
		final GameTestHelper helper;
		final ServerLevel level;
		final MinecraftServer server;
		final ServerPlayer owner;
		final ItemStack leggings;
		final Vec3 start;
		final List<ServerPlayer> players = new ArrayList<>();
		final List<TestUtil.Connected> connections = new ArrayList<>();
		final ManaTestUtil.Rig mana = new ManaTestUtil.Rig();
		final ToLongFunction<MinecraftServer> routeClock;
		final ToLongFunction<MinecraftServer> pathClock;
		final ToLongFunction<MinecraftServer> trailClock;
		final ToLongFunction<MinecraftServer> signClock;
		final List<Noise> noises = new ArrayList<>();
		final Map<BlockPos, BlockState> blocks = new HashMap<>();
		long tick = EARLY;

		Scene(GameTestHelper helper) {
			this.helper = helper;
			level = helper.getLevel();
			server = level.getServer();
			start = helper.absoluteVec(new Vec3(2.5, 1, 2.5));
			routeClock = BeatenPath.setRouteClock(s -> tick);
			pathClock = BeatenPath.setTickClock(s -> tick);
			trailClock = TrailMemory.setClock(s -> tick);
			signClock = SignService.setClock(s -> tick);
			hornSpy = noises::add;
			owner = player();
			leggings = TestUtil.roundTripNbt(helper, TestUtil.master(helper, "storm_petrel", owner.nameAndId(), 2));
			equip(owner, leggings);
		}

		ServerPlayer player() {
			ServerPlayer player = ManaTestUtil.survivor(helper);
			players.add(player);
			return player;
		}

		ServerPlayer connected() {
			TestUtil.Connected connected = TestUtil.connect(helper);
			connections.add(connected);
			ServerPlayer player = connected.player();
			player.setGameMode(GameType.SURVIVAL);
			player.connection.handleAcceptPlayerLoad(new ServerboundPlayerLoadedPacket());
			players.add(player);
			return player;
		}

		void equip(ServerPlayer player, ItemStack stack) {
			player.setItemSlot(EquipmentSlot.LEGS, stack);
			ChillTestUtil.credits(player, 40);
			ManaService.fill(player);
		}

		void stand(ServerPlayer player, int east, int south) {
			if (player.level() == level) set(cell(east, south), Blocks.STONE.defaultBlockState());
			player.snapTo(start.x + east, start.y, start.z + south);
			player.setOnGround(false);
			player.setOnGround(true);
			Waymarks.moved(player);
			BeatenPath.pass(player);
		}

		void set(BlockPos pos, BlockState state) {
			blocks.computeIfAbsent(pos, level::getBlockState);
			if (!level.getBlockState(pos).equals(state)) level.setBlockAndUpdate(pos, state);
		}

		void walk(ServerPlayer player, int from, int through, int south) {
			for (int x = from; x <= through; x++) stand(player, x, south);
		}

		void longWalk(ServerPlayer player, int last) {
			for (int i = 0; i <= last; i++) {
				int row = i / 20;
				int column = row % 2 == 0 ? i % 20 : 19 - i % 20;
				stand(player, column, row);
			}
		}

		void startRoad(ServerPlayer player, int from, int through, int south) {
			stand(player, from, south);
			helper.assertTrue(press(player) == Outcome.FIRED, "fresh cast succeeds");
			walk(player, from + 1, through, south);
		}

		BlockPos cell(int east, int south) {
			return BlockPos.containing(start.x + east, start.y - 1, start.z + south);
		}

		Outcome press(ServerPlayer player) {
			return PowerDispatcher.dispatch(player, PowerKey.Z, LoadoutService.get(player)).steps().stream()
				.filter(step -> step.power().equals(Waymarks.POWER)).findFirst().map(DispatchReport.Step::outcome).orElse(Outcome.SKIPPED);
		}

		void advance(long ticks) {
			tick += ticks;
			mana.advance(ticks);
		}

		List<Mark> marks(ServerPlayer player) {
			return TrailMemory.marksOf(server, player.getUUID()).stream().filter(mark -> mark.power().equals(Waymarks.POWER)).toList();
		}

		@Override
		public void close() {
			for (ServerPlayer player : players) {
				Waymarks.removeRoad(player.getUUID());
				BeatenPath.forget(player);
				CombatClock.clear(player);
				SignService.clear(player);
				ManaTestUtil.done(player);
			}
			for (TestUtil.Connected connected : connections) connected.leave();
			blocks.forEach(level::setBlockAndUpdate);
			hornSpy = noise -> { };
			BeatenPath.setRouteClock(routeClock);
			BeatenPath.setTickClock(pathClock);
			TrailMemory.setClock(trailClock);
			SignService.setClock(signClock);
			mana.close();
		}
	}

	private static void scene(GameTestHelper helper, Consumer<Scene> test) {
		TestUtil.withMasters(helper, () -> {
			try (Scene scene = new Scene(helper)) {
				test.accept(scene);
			}
		}, "storm_petrel", "night_hag");
		helper.succeed();
	}

	private static void speed(GameTestHelper helper, ServerPlayer player, double bonus) {
		double ratio = player.getAttributeValue(Attributes.MOVEMENT_SPEED) / player.getAttributeBaseValue(Attributes.MOVEMENT_SPEED);
		helper.assertTrue(Math.abs(ratio - (1.0 + bonus)) < 1E-7, "expected speed bonus " + bonus + ", got " + (ratio - 1));
	}

	private static void step(GameTestHelper helper, ServerPlayer player, double height) {
		double actual = player.getAttributeValue(Attributes.STEP_HEIGHT);
		helper.assertTrue(Math.abs(actual - height) < 1E-7, "expected step height " + height + ", got " + actual);
	}

	private static int remaining(ServerPlayer player) {
		return SignService.signs(player).stream().filter(sign -> sign.id().equals(Waymarks.POWER))
			.findFirst().map(Sign::remaining).orElse(0);
	}

	@GameTest
	public void freshGroundStartsImmediatelyAndPublishesOnlyAfterWalking(GameTestHelper helper) {
		scene(helper, s -> {
			UUID id = Artifacts.data(s.leggings).instance();
			BeatenPathRules rules = BeatenPathRules.current();
			RouteData routes = RouteData.get(s.server);
			RouteData.Route route = routes.route(id, Optional.of(s.owner.getUUID()), s.tick, rules.decayTicks());
			long[] cells = new long[26];
			long[] counts = new long[26];
			for (int x = 0; x <= 25; x++) {
				cells[x] = s.cell(x, 0).asLong();
				counts[x] = s.tick << 3 | 6;
				for (int step = 0; step < 6; step++) route.pass(s.level.dimension(), cells[x], s.tick - (5 - step) * 200L, rules);
			}
			CompoundTag dimension = new CompoundTag();
			dimension.putString("dim", s.level.dimension().identifier().toString());
			dimension.putLongArray("pos", cells);
			dimension.putLongArray("val", counts);
			ListTag dimensions = new ListTag();
			dimensions.add(dimension);
			CompoundTag item = new CompoundTag();
			item.putIntArray("id", UUIDUtil.uuidToIntArray(id));
			item.putIntArray("owner", UUIDUtil.uuidToIntArray(s.owner.getUUID()));
			item.put("cells", dimensions);
			ListTag legacyRoutes = new ListTag();
			legacyRoutes.add(item);
			CompoundTag legacy = new CompoundTag();
			legacy.putInt("v", 1);
			legacy.put("routes", legacyRoutes);
			RouteData saved = RouteData.CODEC.parse(NbtOps.INSTANCE, legacy).getOrThrow();
			helper.assertTrue(saved.find(id).view().equals(route.view()), "the 0.3.10 packed route decodes unchanged");

			// Start outside the saved route, without a prior pass for this player.
			s.set(s.cell(0, 4), Blocks.STONE.defaultBlockState());
			s.owner.snapTo(s.start.x, s.start.y, s.start.z + 4);
			s.owner.setOnGround(true);
			int before = ManaService.centi(s.owner);
			helper.assertTrue(s.press(s.owner) == Outcome.FIRED, "fresh ground fires from rest");
			helper.assertTrue(ManaService.centi(s.owner) == before - 1800, "paid exactly once");
			helper.assertTrue(CooldownService.remainingTicks(s.owner, Waymarks.POWER) == 3600, "three-minute cooldown");
			speed(helper, s.owner, 0.4);
			step(helper, s.owner, 1.0);
			helper.assertValueEqual(s.owner.getDeltaMovement(), Vec3.ZERO, Component.literal("no automatic impulse"));
			helper.assertTrue(s.marks(s.owner).isEmpty(), "standing does not publish a road");
			helper.assertTrue(s.press(s.owner) == Outcome.ON_COOLDOWN && ManaService.centi(s.owner) == before - 1800,
				"repeated press makes no payment");
			helper.assertTrue(s.noises.equals(List.of(new Noise(s.owner.position(), 48))), "one 48-block noise centered at the caster");

			s.advance(7);
			s.walk(s.owner, 1, 6, 4);
			speed(helper, s.owner, 0.4);
			helper.assertTrue(s.marks(s.owner).size() == 2 && s.marks(s.owner).getFirst().kind().equals("start"), "one start and one direction");
			helper.assertTrue(s.marks(s.owner).stream().allMatch(mark -> mark.end() == EARLY + 7 + 24_000),
				"road lifetime begins at first publication and new marks share the same end");
			s.advance(93);
			s.stand(s.owner, 1, 4);
			step(helper, s.owner, s.owner.getAttributeBaseValue(Attributes.STEP_HEIGHT));
			speed(helper, s.owner, 0.25);
			helper.assertFalse(SignService.signs(s.owner).stream().anyMatch(sign -> sign.id().equals(SignIds.WAYMARKS_RUN)),
				"the run's sign clears at the deadline");
			helper.assertTrue(route.view().containsAll(saved.find(id).view()), "walking on new ground preserves the old saved cells");

		});
	}

	@GameTest
	public void roadIsSharedAndLowestSpeedEffectDoesNotStack(GameTestHelper helper) {
		scene(helper, s -> {
			ServerPlayer guest = s.player();
			s.startRoad(s.owner, 0, 24, 0);
			s.stand(guest, 8, 0);
			speed(helper, guest, 0.25);
			helper.assertTrue(remaining(guest) == 24_000, "guest sees the road's remaining 20 minutes");

			guest.addEffect(new MobEffectInstance(MobEffects.SPEED, 200, 0));
			BeatenPath.pass(guest);
			speed(helper, guest, 0.25);
			helper.assertTrue(guest.getEffect(MobEffects.SPEED).getAmplifier() == 0, "potion effect is untouched");
			guest.removeEffect(MobEffects.SPEED);
			guest.addEffect(new MobEffectInstance(MobEffects.SPEED, 200, 1, true, true));
			BeatenPath.pass(guest);
			speed(helper, guest, 0.4);
			helper.assertTrue(guest.getEffect(MobEffects.SPEED).isAmbient(), "the ambient Speed II a beacon grants is untouched");
			guest.removeEffect(MobEffects.SPEED);

			CombatClock.start(guest);
			BeatenPath.pass(guest);
			speed(helper, guest, 0);
			helper.assertTrue(remaining(guest) == 0, "shared speed is silenced in combat");
			CombatClock.clear(guest);
			BeatenPath.pass(guest);
			speed(helper, guest, 0.25);

			s.stand(guest, 8, 1);
			speed(helper, guest, 0.1875);
			helper.assertTrue(remaining(guest) == 0, "sign disappears on the first off-road check");
			s.advance(15);
			BeatenPath.pass(guest);
			speed(helper, guest, 0);
			s.stand(guest, 8, 0);
			speed(helper, guest, 0.25);
			s.advance(23_984);
			BeatenPath.pass(guest);
			speed(helper, guest, 0.25);
			s.advance(1);
			BeatenPath.pass(guest);
			speed(helper, guest, 0);
			helper.assertTrue(remaining(guest) == 0 && s.marks(s.owner).isEmpty(), "expiry removes speed, sign, and marks");
		});
	}

	@GameTest
	public void personalBonusAndDripResumeAfterTwentySeconds(GameTestHelper helper) {
		scene(helper, s -> {
			UUID id = Artifacts.data(s.leggings).instance();
			BeatenPathRules rules = BeatenPathRules.current();
			RouteData.Route route = RouteData.get(s.server).route(id, Optional.of(s.owner.getUUID()), s.tick, rules.decayTicks());
			for (int x = 0; x <= 25; x++) {
				for (int step = 0; step < 6; step++) {
					route.pass(s.level.dimension(), s.cell(x, 0).asLong(), s.tick - (5 - step) * 200L, rules);
				}
			}
			s.walk(s.owner, 0, 24, 0);
			speed(helper, s.owner, 0.30);
			helper.assertTrue(s.press(s.owner) == Outcome.FIRED, "ordinary Z started the run");
			speed(helper, s.owner, 0.40);
			s.stand(s.owner, 23, 0);
			int after = ManaService.fill(s.owner);
			for (int i = 0; i < 79; i++) {
				s.advance(5);
				s.stand(s.owner, 23 + i % 2, 0);
			}
			helper.assertTrue(s.tick == EARLY + 395 && BeatenPath.givenAway(s.owner), "personal speed and payment still paused before 400 ticks");
			helper.assertTrue(ManaService.centi(s.owner) == after, "no personal drip during give-away");
			speed(helper, s.owner, 0.25);
			for (int i = 0; i < 4; i++) {
				s.advance(5);
				s.stand(s.owner, 24 - i % 2, 0);
			}
			speed(helper, s.owner, 0.4);
			helper.assertTrue(ManaService.centi(s.owner) < after, "personal drip resumes with the saturated personal speed");
			CombatClock.start(s.owner);
			BeatenPath.pass(s.owner);
			speed(helper, s.owner, 0.30);
		});
	}

	@GameTest
	public void giveAwaySurvivesRelogForItsFullTerm(GameTestHelper helper) {
		scene(helper, s -> {
			ServerPlayer original = s.connected();
			var previousConnection = s.connections.getLast();
			ItemStack leggings = TestUtil.master(helper, "storm_petrel", original.nameAndId(), 2);
			s.equip(original, leggings);
			s.startRoad(original, 0, 24, 0);
			step(helper, original, 1.0);
			s.advance(40);
			s.connections.remove(previousConnection);
			var reconnected = ManaTestUtil.relog(helper, previousConnection);
			s.connections.add(reconnected);
			ServerPlayer owner = reconnected.player();
			s.players.add(owner);
			owner.connection.handleAcceptPlayerLoad(new ServerboundPlayerLoadedPacket());
			s.equip(owner, leggings);

			step(helper, original, original.getAttributeBaseValue(Attributes.STEP_HEIGHT));
			s.stand(owner, 24, 0);
			step(helper, owner, owner.getAttributeBaseValue(Attributes.STEP_HEIGHT));
			helper.assertTrue(BeatenPath.givenAway(owner), "reconnecting preserves the owner's remaining suppression");
			speed(helper, owner, 0.25);
			s.advance(360);
			s.stand(owner, 24, 0);
			helper.assertFalse(BeatenPath.givenAway(owner), "the suppression ends at the original 400-tick deadline");
			helper.assertTrue(BeatenPath.applied(owner) > 0, "the personal bonus starts coming back");
		});
	}

	@GameTest
	public void busyServerKeepsStarsWhenNewRoadsAreDecorated(GameTestHelper helper) {
		scene(helper, s -> {
			ServerPlayer starOwner = s.player();
			List<Mark> stars = new ArrayList<>();
			try {
				// Five 250-cell roads yield 250 decorations. Fill the global budget first with seven functional marks.
				for (int i = 0; i < 7; i++) {
					stars.add(TrailMemory.place(s.level, starOwner.getUUID(), CatchFall.POWER, CatchFall.SMALL, s.start, 2400));
				}
				for (int i = 0; i < 5; i++) {
					ServerPlayer builder = i == 0 ? s.owner : s.player();
					if (builder != s.owner) {
						MasterService.allow(s.server, TestUtil.id("storm_petrel"), builder.nameAndId());
						s.equip(builder, s.leggings.copy());
					}
					s.stand(builder, 0, 0);
					helper.assertTrue(s.press(builder) == Outcome.FIRED, "each builder starts their run");
					s.longWalk(builder, 249);
				}
				helper.assertTrue(CatchFall.marksOf(starOwner).containsAll(stars), "crossing the global decoration budget preserves the older stars");
				helper.assertTrue(TrailMemory.size() == 256, "global mark cap was reached");
				List<Mark> owned = TrailMemory.marksOf(s.server, s.owner.getUUID());
				for (int i = 0; i < 64; i++) {
					stars.add(TrailMemory.place(s.level, s.owner.getUUID(), CatchFall.POWER, CatchFall.SMALL, s.start, 2400));
				}
				helper.assertTrue(TrailMemory.marksOf(s.server, s.owner.getUUID()).size() == 64 && s.marks(s.owner).isEmpty(),
					"the owner cap evicts decorations before stars");
				helper.assertFalse(owned.isEmpty(), "the owner had decorations before saturating the cap");
			} finally {
				stars.forEach(TrailMemory::fade);
			}
		});
	}

	@GameTest
	public void overlapUsesLatestEndAndFailedReplacementPreservesRoad(GameTestHelper helper) {
		scene(helper, s -> {
			ServerPlayer second = s.player();
			ServerPlayer guest = s.player();
			MasterService.allow(s.server, TestUtil.id("storm_petrel"), second.nameAndId());
			s.equip(second, s.leggings.copy());
			s.startRoad(s.owner, 0, 24, 0);
			s.advance(200);
			s.startRoad(second, 12, 36, 0);
			s.stand(guest, 20, 0);
			speed(helper, guest, 0.25);
			helper.assertTrue(remaining(guest) == 24_000, "overlap uses latest expiry and one bonus");
			s.owner.setOnGround(false);
			CooldownService.resetAll(s.owner);
			int before = ManaService.centi(s.owner);
			helper.assertTrue(s.press(s.owner) == Outcome.REFUSED, "activation in the air refuses");
			helper.assertTrue(ManaService.centi(s.owner) == before && CooldownService.ready(s.owner, Waymarks.POWER), "failed replacement is free");
			s.stand(guest, 5, 0);
			speed(helper, guest, 0.25);
			helper.assertTrue(remaining(guest) == 23_800, "first road still serves its exclusive cells");

			s.stand(s.owner, 0, 8);
			ManaService.fill(s.owner);
			helper.assertTrue(s.press(s.owner) == Outcome.FIRED, "author can start a new run");
			s.advance(100);
			s.stand(s.owner, 0, 8);
			BeatenPath.pass(guest);
			speed(helper, guest, 0.25);
			helper.assertTrue(s.marks(s.owner).stream().anyMatch(mark -> mark.kind().equals("start")
				&& BlockPos.containing(mark.pos()).getZ() == s.cell(0, 0).getZ()), "standing through the entire run preserves the previous start");
			CooldownService.resetAll(s.owner);
			ManaService.fill(s.owner);
			s.startRoad(s.owner, 0, 24, 8);
			BeatenPath.pass(guest);
			speed(helper, guest, 0.0);
			s.stand(guest, 20, 0);
			speed(helper, guest, 0.25);
			s.stand(guest, 20, 8);
			speed(helper, guest, 0.25);
			helper.assertTrue(s.marks(s.owner).stream().allMatch(mark -> BlockPos.containing(mark.pos()).getZ() == s.cell(0, 8).getZ()),
				"replacement removed the old visual marks");
		});
	}

	@GameTest
	public void shortTeleportAndDimensionChangeDoNotSupplySteps(GameTestHelper helper) {
		scene(helper, s -> {
			s.startRoad(s.owner, 0, 20, 0);
			step(helper, s.owner, 1.0);
			BeatenPath.onTeleport(s.owner);
			s.stand(s.owner, 21, 0);
			step(helper, s.owner, s.owner.getAttributeBaseValue(Attributes.STEP_HEIGHT));
			speed(helper, s.owner, 0);
			ServerPlayer stranger = s.player();
			s.stand(stranger, 21, 0);
			speed(helper, stranger, 0);
			ServerPlayer below = s.player();
			s.stand(below, 20, 0);
			speed(helper, below, 0.25);
			below.snapTo(below.getX(), below.getY() - 1, below.getZ());
			BeatenPath.onTeleport(below);
			below.setOnGround(true);
			below.mainSupportingBlockPos = Optional.of(s.cell(20, 0));
			BeatenPath.pass(below);
			speed(helper, below, 0);
			helper.assertTrue(remaining(below) == 0, "a cached block at feet height cannot restore the old sign");

			ServerPlayer guest = s.connected();
			MasterService.allow(s.server, TestUtil.id("storm_petrel"), guest.nameAndId());
			s.equip(guest, s.leggings.copy());
			s.stand(guest, 20, 0);
			speed(helper, guest, 0.275);
			ServerLevel nether = s.server.getLevel(Level.NETHER);
			helper.assertTrue(nether != null, "test Nether exists");
			Vec3 at = guest.position();
			helper.assertTrue(s.press(guest) == Outcome.FIRED, "guest can start a run before changing worlds");
			guest.teleportTo(nether, at.x, at.y, at.z, Set.of(), guest.getYRot(), guest.getXRot(), true);
			try {
				speed(helper, guest, 0);
				step(helper, guest, guest.getAttributeBaseValue(Attributes.STEP_HEIGHT));
				s.stand(guest, 20, 0);
				speed(helper, guest, 0);
				helper.assertTrue(remaining(guest) == 0, "same coordinates in another world have no sign");
			} finally {
				guest.teleportTo(s.level, at.x, at.y, at.z, Set.of(), guest.getYRot(), guest.getXRot(), true);
			}
			ServerPlayer walker = s.connected();
			s.stand(walker, 20, 0);
			speed(helper, walker, 0.25);
			walker.kill(s.level);
			helper.assertFalse(walker.isAlive(), "walker died");
			speed(helper, walker, 0);
			helper.assertTrue(remaining(walker) == 0, "death removes shared sign and modifier");
		});
	}

	@GameTest
	public void airAndMissingChunksBreakThePathWithoutLoadingThem(GameTestHelper helper) {
		scene(helper, s -> {
			int boundary = 16 - Math.floorMod(s.cell(0, 0).getX(), 16);
			s.startRoad(s.owner, boundary - 1, boundary, 0);
			ServerPlayer guest = s.player();
			s.stand(guest, boundary, 0);
			speed(helper, guest, 0.25);

			// A stale ground flag at an unloaded destination does not cause a chunk read or a bridge.
			BlockPos unloaded = s.cell(0, 0).offset(40_000, 0, 40_000);
			helper.assertFalse(s.level.hasChunkAt(unloaded), "far chunk starts unloaded");
			s.owner.snapTo(Vec3.atBottomCenterOf(unloaded.above()));
			s.owner.setOnGround(true);
			Waymarks.moved(s.owner);
			helper.assertFalse(s.level.hasChunkAt(unloaded), "checking footing did not load the far chunk");
			step(helper, s.owner, 0.6);
			speed(helper, s.owner, 0.1875); // Only the ordinary shared-road exit fade remains.

			s.stand(s.owner, boundary + 2, 0);
			step(helper, s.owner, 1.0);
			s.stand(s.owner, boundary + 3, 0);
			s.stand(guest, boundary + 3, 0);
			speed(helper, guest, 0.25);
			BeatenPath.onTeleport(guest);
			s.stand(guest, boundary + 2, 0);
			speed(helper, guest, 0);

			s.owner.snapTo(s.owner.getX() + 1, s.owner.getY() + 0.42, s.owner.getZ());
			s.owner.setOnGround(false);
			Waymarks.moved(s.owner);
			step(helper, s.owner, 0.6);
			s.stand(s.owner, boundary + 5, 0);
			s.stand(s.owner, boundary + 6, 0);
			s.stand(guest, boundary + 5, 0);
			speed(helper, guest, 0);
			s.stand(guest, boundary + 6, 0);
			speed(helper, guest, 0.25);

			BlockPos hole = s.cell(boundary + 7, 0);
			s.set(hole, Blocks.AIR.defaultBlockState());
			s.owner.snapTo(Vec3.atBottomCenterOf(hole.above()));
			s.owner.setOnGround(true);
			Waymarks.moved(s.owner);
			step(helper, s.owner, .6);
			s.stand(guest, boundary + 7, 0);
			BeatenPath.onTeleport(guest);
			BeatenPath.pass(guest);
			speed(helper, guest, 0);
		});
	}

	@GameTest
	public void theFootprintAtAnEdgeUsesTheBlockThatActuallySupportsIt(GameTestHelper helper) {
		scene(helper, s -> {
			s.stand(s.owner, 0, 0);
			s.set(s.cell(1, 0), Blocks.AIR.defaultBlockState());
			s.set(s.cell(1, 1), Blocks.AIR.defaultBlockState());
			s.owner.snapTo(s.start.x + 0.65, s.start.y, s.start.z);
			s.owner.setOnGroundWithMovement(true, new Vec3(0.65, 0.0, 0.0));
			helper.assertValueEqual(s.owner.mainSupportingBlockPos.orElseThrow(), s.cell(0, 0),
				Component.literal("the feet still overlap the solid edge beyond the center of the next cell"));
			helper.assertTrue(s.press(s.owner) == Outcome.FIRED, "the supporting edge is enough to start the run");
			s.stand(s.owner, 0, 1);
			helper.assertValueEqual(BlockPos.containing(s.marks(s.owner).getFirst().pos()).below(), s.cell(0, 0),
				Component.literal("the road starts on the actual support instead of the air under the center"));

			s.owner.snapTo(s.start.x + 0.85, s.start.y, s.start.z + 1);
			s.owner.setOnGround(true);
			Waymarks.moved(s.owner);
			step(helper, s.owner, 0.6);
		});
	}

	@GameTest
	public void combatAndChangingLeggingsClearOnlyTheRunModifiers(GameTestHelper helper) {
		scene(helper, s -> {
			var step = s.owner.getAttribute(Attributes.STEP_HEIGHT);
			var external = new AttributeModifier(TestUtil.id("test_step"), .2, AttributeModifier.Operation.ADD_MULTIPLIED_TOTAL);
			step.addTransientModifier(external);
			s.startRoad(s.owner, 0, 1, 0);
			step(helper, s.owner, 1.0);
			s.owner.setItemSlot(EquipmentSlot.LEGS, ItemStack.EMPTY);
			s.stand(s.owner, 2, 0);
			step(helper, s.owner, .72);
			helper.assertTrue(step.hasModifier(external.id()), "equipment cleanup preserved the other step modifier");
			ServerPlayer guest = s.player();
			s.stand(guest, 2, 0);
			speed(helper, guest, 0);
			s.stand(guest, 1, 0);
			speed(helper, guest, .25);

			s.owner.setItemSlot(EquipmentSlot.LEGS, s.leggings);
			CooldownService.resetAll(s.owner);
			ManaService.fill(s.owner);
			s.startRoad(s.owner, 3, 4, 0);
			CombatClock.start(s.owner);
			BeatenPath.onCombatStarted(s.owner);
			step(helper, s.owner, .72);
			speed(helper, s.owner, 0);
			s.stand(s.owner, 5, 0);
			CooldownService.resetAll(s.owner);
			int before = ManaService.centi(s.owner);
			Outcome refusal = s.press(s.owner);
			helper.assertTrue((refusal == Outcome.REFUSED || refusal == Outcome.SILENCED) && ManaService.centi(s.owner) == before
				&& CooldownService.ready(s.owner, Waymarks.POWER), "combat press is free");
			CombatClock.clear(s.owner);
			s.stand(s.owner, 4, 0);
			speed(helper, s.owner, .25);
			step(helper, s.owner, .72);
		});
	}

	@GameTest
	public void nonFootTravelIsNotRememberedAndSleepSuppressesNoise(GameTestHelper helper) {
		scene(helper, s -> {
			ServerPlayer walker = s.connected();
			MasterService.allow(s.server, TestUtil.id("storm_petrel"), walker.nameAndId());
			s.equip(walker, s.leggings.copy());
			s.startRoad(walker, 23, 24, 0);
			Entity horse = EntityTypes.HORSE.create(s.level, EntitySpawnReason.COMMAND);
			horse.snapTo(walker.position());
			s.level.addFreshEntity(horse);
			try {
				walker.startRiding(horse, true, false);
				helper.assertTrue(walker.isPassenger(), "horse carries the wearer");
				step(helper, walker, 0.6);
				speed(helper, walker, 0);
				helper.assertTrue(s.press(walker) == Outcome.REFUSED, "riding refuses");
				walker.stopRiding();
				s.stand(walker, 25, 0);
				step(helper, walker, 0.6);
				ServerPlayer guest = s.player();
				s.stand(guest, 25, 0);
				speed(helper, guest, 0);
				s.stand(guest, 24, 0);
				speed(helper, guest, 0.25);

				walker.getAbilities().flying = true;
				helper.assertTrue(s.press(walker) == Outcome.REFUSED, "creative flight refuses");
				walker.getAbilities().flying = false;
				walker.startFallFlying();
				helper.assertTrue(s.press(walker) == Outcome.REFUSED, "elytra flight refuses");
				walker.stopFallFlying();
				s.stand(walker, 35, 0);
				s.set(s.cell(35, 0).above(), Blocks.WATER.defaultBlockState());
				helper.assertTrue(s.press(walker) == Outcome.REFUSED, "water refuses");
				s.set(s.cell(35, 0).above(), Blocks.AIR.defaultBlockState());
				s.stand(walker, 36, 0);
				CooldownService.resetAll(walker);
				ManaService.fill(walker);
				s.noises.clear();
				walker.setSleepingPos(s.cell(36, 0).above());
				helper.assertTrue(walker.isSleeping(), "caster is sleeping");
				helper.assertTrue(s.press(walker) == Outcome.FIRED && s.noises.isEmpty(), "sleep suppresses successful horn's detection event");
				walker.clearSleepingPos();
			} finally {
				horse.discard();
			}
		});
	}

	@GameTest
	public void hornIsQuietForWicketAndMarksStayWithinBudget(GameTestHelper helper) {
		scene(helper, s -> {
			s.stand(s.owner, 0, 0);
			ItemStack nightHag = TestUtil.master(helper, "night_hag", s.owner.nameAndId(), 2);
			s.owner.setItemSlot(EquipmentSlot.CHEST, nightHag);
			Wicket.start(s.owner);
			helper.assertTrue(Wicket.wicketActive(s.owner.getUUID()), "Wicket is active on the presser");
			helper.assertTrue(s.press(s.owner) == Outcome.FIRED && s.noises.isEmpty(), "Wicket suppresses the successful horn's detection event");
			s.longWalk(s.owner, 260);
			List<Mark> marks = s.marks(s.owner);
			helper.assertTrue(marks.size() == 50 && marks.getFirst().kind().equals("start"),
				"250 cells give one start and 49 spaced marks, within the owner's decoration cap");
			ServerPlayer guest = s.player();
			s.stand(guest, 9, 12); // 250th cell
			speed(helper, guest, 0.25);
			s.stand(guest, 0, 0);
			speed(helper, guest, 0.25);
			BeatenPath.onTeleport(guest);
			s.stand(guest, 10, 12); // 251st cell
			speed(helper, guest, 0.0);
			marks.forEach(TrailMemory::fade);
			s.stand(guest, 9, 12);
			speed(helper, guest, 0.25);
		});
	}
}
