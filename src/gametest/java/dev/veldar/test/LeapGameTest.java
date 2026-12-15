package dev.veldar.test;

import java.util.List;
import java.util.function.Consumer;

import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ClientboundLevelParticlesPacket;
import net.minecraft.network.protocol.game.ClientboundPlayerPositionPacket;
import net.minecraft.network.protocol.common.ClientboundPingPacket;
import net.minecraft.network.protocol.common.ServerboundPongPacket;
import net.minecraft.network.protocol.game.ClientboundBundlePacket;
import net.minecraft.network.protocol.game.ClientboundSetEntityMotionPacket;
import net.minecraft.network.protocol.game.ClientboundSoundPacket;
import net.minecraft.network.protocol.game.ServerboundAcceptTeleportationPacket;
import net.minecraft.network.protocol.game.ServerboundClientTickEndPacket;
import net.minecraft.network.protocol.game.ServerboundMovePlayerPacket;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.portal.TeleportTransition;
import net.minecraft.world.phys.Vec3;

import net.fabricmc.fabric.api.gametest.v1.GameTest;

import dev.veldar.Veldar;
import dev.veldar.combat.CombatClock;
import dev.veldar.cooldown.CooldownService;
import dev.veldar.mana.ManaService;
import dev.veldar.petrel.Waymarks;
import dev.veldar.power.DispatchReport.Outcome;
import dev.veldar.power.LoadoutService;
import dev.veldar.power.PowerDispatcher;
import dev.veldar.power.PowerKey;
import dev.veldar.starfall.CatchFall;
import dev.veldar.trail.Mark;
import dev.veldar.trail.TrailMemory;

public class LeapGameTest {
	private static final Identifier LEAP = Veldar.id("leap");
	private static final int PRICE = 600;

	private static void withScene(GameTestHelper helper, Consumer<FallScene> test) {
		TestUtil.withMasters(helper, () -> {
			try (FallScene scene = new FallScene(helper, false)) {
				equip(scene, 2);
				test.accept(scene);
			}
		}, "starfall");
		helper.succeed();
	}

	private static void equip(FallScene scene, int stage) {
		ServerPlayer player = scene.w();
		player.setItemSlot(EquipmentSlot.FEET, TestUtil.master(scene.helper, "starfall", player.nameAndId(), stage));
		ManaService.fill(player);
	}

	private static Outcome press(ServerPlayer player) {
		return PowerDispatcher.dispatch(player, PowerKey.Z, LoadoutService.get(player)).outcome(LEAP).orElseThrow();
	}

	private static void eq(FallScene s, Object actual, Object expected, String message) {
		s.helper.assertValueEqual(actual, expected, Component.literal(message));
	}

	private static void assertRefusal(FallScene s, Outcome outcome) {
		ServerPlayer player = s.w();
		int centi = ManaService.centi(player);
		Vec3 before = player.getDeltaMovement();
		double raw = player.fallDistance;
		s.wearer.sent();
		eq(s, press(player), outcome, "dispatch refused");
		eq(s, ManaService.centi(player), centi, "Ether preserved");
		eq(s, CooldownService.remainingTicks(player, LEAP), 0, "lock preserved");
		eq(s, player.getDeltaMovement(), before, "motion preserved");
		eq(s, player.fallDistance, raw, "fall state preserved");
		s.helper.assertTrue(s.wearer.sent().stream().noneMatch(ClientboundSetEntityMotionPacket.class::isInstance), "no impulse sent");
	}

	private static void acceptTeleport(FallScene s) {
		List<ClientboundPlayerPositionPacket> packets = TestUtil.Connected.only(s.wearer.sent(), ClientboundPlayerPositionPacket.class);
		if (packets.isEmpty()) return;
		var teleport = packets.getLast();
		var change = teleport.change();
		Vec3 destination = change.position();
		// The connected player is driven by hand. Rebase the connection's movement check for this teleport.
		s.w().connection.resetPosition();
		s.w().connection.handleAcceptTeleportPacket(new ServerboundAcceptTeleportationPacket(teleport.id(),
			destination.x, destination.y, destination.z, change.yRot(), change.xRot()));
	}

	private static void startMoves(FallScene s) {
		for (int z = 0; z <= 10; z++) {
			s.level.setBlockAndUpdate(BlockPos.containing(s.baseX, s.ground - 1, s.baseZ + z), Blocks.STONE.defaultBlockState());
		}
		s.w().teleportTo(s.baseX, s.ground, s.baseZ);
		acceptTeleport(s);
		s.w().setOnGround(true);
	}

	private static void move(FallScene s, double forward, double height, boolean grounded) {
		ServerPlayer player = s.w();
		Vec3 at = new Vec3(s.baseX, s.ground + height, s.baseZ + forward);
		player.connection.handleMovePlayer(new ServerboundMovePlayerPacket.Pos(at, grounded, false));
		player.connection.handleClientTickEnd(ServerboundClientTickEndPacket.INSTANCE);
		eq(s, player.position(), at, "client move accepted");
	}

	private static void sampleRavine(FallScene s, double forward, double height, boolean grounded) {
		ServerPlayer player = s.w();
		double dy = s.ground + height - player.getY();
		player.snapTo(s.baseX, s.ground + height, s.baseZ + forward);
		player.setOnGround(grounded);
		player.doCheckFallDamage(0.0, dy, 0.0, grounded);
		CatchFall.leapMoved(player);
		tick(s);
	}

	private static void tick(FallScene s) {
		s.now++;
		CatchFall.tick(s.w());
	}

	private static void launch(FallScene s) {
		acknowledge(s, fire(s));
	}

	private static List<Object> fire(FallScene s) {
		s.wearer.sent();
		int before = ManaService.centi(s.w());
		eq(s, press(s.w()), Outcome.FIRED, "stage-two boots answer to Z");
		eq(s, ManaService.centi(s.w()), before - PRICE, "one press pays 6 Ether");
		eq(s, CooldownService.remainingTicks(s.w(), LEAP), 120, "six second work lock");
		return s.wearer.sent();
	}

	private static void acknowledge(FallScene s, List<Object> packets) {
		var bundle = TestUtil.Connected.only(packets, ClientboundBundlePacket.class).getFirst();
		for (var packet : bundle.subPackets()) {
			if (packet instanceof ClientboundPingPacket ping) {
				s.w().connection.handlePong(new ServerboundPongPacket(ping.getId()));
				return;
			}
		}
		throw new AssertionError("missing launch ping");
	}

	private static void setWet(ServerPlayer player, boolean wet) {
		try {
			var water = Entity.class.getDeclaredField("wasTouchingWater");
			water.setAccessible(true);
			water.setBoolean(player, wet);
		} catch (ReflectiveOperationException e) {
			throw new IllegalStateException(e);
		}
	}

	@GameTest
	public void refusalPreservesPriceLockAndMotion(GameTestHelper helper) {
		withScene(helper, s -> {
			ServerPlayer player = s.w();
			equip(s, 1);
			assertRefusal(s, Outcome.STAGE);
			equip(s, 2);
			CombatClock.start(player);
			assertRefusal(s, Outcome.SILENCED);
			CombatClock.clear(player);
			var mount = s.spawn(EntityTypes.PIG, 0.0, 0.0);
			s.helper.assertTrue(player.startRiding(mount, true, true), "mounted");
			assertRefusal(s, Outcome.REFUSED);
			player.stopRiding();
			setWet(player, true);
			assertRefusal(s, Outcome.REFUSED);
			setWet(player, false);
			ManaService.set(player, PRICE - 1);
			assertRefusal(s, Outcome.NO_MANA);
		});
	}

	@GameTest
	public void shortFlightBunchedIntoOneTickLeavesOnePaidSmallStar(GameTestHelper helper) {
		withScene(helper, s -> {
			startMoves(s);
			ServerPlayer player = s.w();
			player.setYRot(0);
			player.setXRot(77);
			ManaService.set(player, PRICE);
			List<Object> sent = fire(s);
			var bundle = TestUtil.Connected.only(sent, ClientboundBundlePacket.class).getFirst();
			var packets = bundle.subPackets().iterator();
			var motion = (ClientboundSetEntityMotionPacket) packets.next();
			eq(s, motion.id(), player.getId(), "the motion targets the wearer");
			s.helper.assertTrue(packets.next() instanceof ClientboundPingPacket && !packets.hasNext(), "one motion followed by its acknowledgement request");
			Vec3 impulse = motion.movement();
			s.helper.assertTrue(impulse.distanceTo(new Vec3(0, 1, 2.345)) < 0.002, "ground launch uses horizontal yaw, a friction allowance and fixed lift");
			s.helper.assertTrue(sent.stream().anyMatch(ClientboundLevelParticlesPacket.class::isInstance), "gold takeoff arc");
			s.helper.assertTrue(TestUtil.Connected.only(sent, ClientboundSoundPacket.class).stream()
				.anyMatch(packet -> packet.getSound().value().equals(SoundEvents.BREEZE_JUMP)), "takeoff rush");
			eq(s, press(player), Outcome.ON_COOLDOWN, "immediate duplicate press cannot replace the flight");
			for (int i = 0; i < 10; i++) tick(s);
			move(s, 0.1, 0.0, true);
			move(s, 0.2, 0.2, false);
			move(s, 0.3, 0.0, true);
			eq(s, CatchFall.marksOf(player).size(), 0, "a whole stale jump while the impulse is in transit cannot consume the paid flight");
			s.w().connection.handlePong(new ServerboundPongPacket(Integer.MIN_VALUE));
			move(s, 0.4, 0.2, false);
			move(s, 0.5, 0.0, true);
			eq(s, CatchFall.marksOf(player).size(), 0, "an unrelated pong cannot arm the paid flight");
			acknowledge(s, sent);
			move(s, 0.6, 0.2, false);
			move(s, 1.1, 0.0, true);
			move(s, 1.3, 0.0, true);
			tick(s);
			List<Mark> marks = CatchFall.marksOf(player);
			eq(s, marks.size(), 1, "only one star after bunched short flight");
			eq(s, marks.getFirst().kind(), CatchFall.SMALL, "small star even below the ordinary cutoff");
			eq(s, marks.getFirst().pos(), new Vec3(s.baseX, s.ground, s.baseZ + 1.1), "star stays at the landing packet");
			eq(s, ManaService.centi(player), 0, "no landing drop even with an empty flask");
			eq(s, player.getHealth(), 20.0F, "painless");
			s.helper.assertFalse(player.isIgnoringFallDamageFromCurrentImpulse(), "impulse context ends on landing");
		});
	}

	@GameTest
	public void shortLeapLeavesOneStarAndOnlyLaterGroundStepsMakeARoad(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> withScene(helper, s -> {
			ServerPlayer player = s.w();
			player.setItemSlot(EquipmentSlot.LEGS, TestUtil.master(helper, "storm_petrel", player.nameAndId(), 2));
			ChillTestUtil.credits(player, 40);
			startMoves(s);
			ManaService.set(player, 2400);
			try {
				var report = PowerDispatcher.dispatch(player, PowerKey.Z, LoadoutService.get(player));
				eq(s, report.fired(), List.of(Waymarks.POWER, LEAP), "both powers fire on fresh ground");
				eq(s, ManaService.centi(player), 0, "the press pays separately for the run and the leap");
				acknowledge(s, s.wearer.sent());
				move(s, 1, 0.2, false);
				move(s, 2, 0.0, true);
				eq(s, CatchFall.marksOf(player).stream().map(Mark::kind).toList(), List.of(CatchFall.SMALL),
					"the short flight leaves just one small star");
				move(s, 3, 0.0, true);
				eq(s, TrailMemory.marksOf(s.server, player.getUUID()).stream().filter(mark -> mark.power().equals(Waymarks.POWER)).count(),
					0L, "the flight and landing cannot anchor a road");
				move(s, 4, 0.0, true);
				eq(s, TrailMemory.marksOf(s.server, player.getUUID()).stream().filter(mark -> mark.power().equals(Waymarks.POWER))
					.map(mark -> BlockPos.containing(mark.pos())).toList(), List.of(BlockPos.containing(s.baseX, s.ground, s.baseZ + 4)),
					"a genuine grounded step publishes the reached cell");
				eq(s, ManaService.centi(player), 0, "the landing and recording carry no extra charge");
			} finally {
				Waymarks.removeRoad(player.getUUID());
			}
		}), "storm_petrel");
	}

	@GameTest
	public void deepLeapSmashesButNextOrdinaryLandingPaysItsOwnDrop(GameTestHelper helper) {
		withScene(helper, s -> {
			startMoves(s);
			ServerPlayer player = s.w();
			var enemy = s.spawn(EntityTypes.ZOMBIE, 1.0, 1.0);
			launch(s);
			// Feed movement samples directly at ravine scale. The fixture's empty arena has a low ceiling.
			sampleRavine(s, 1.0, 5.0, false);
			sampleRavine(s, 1.0, 10.1, false);
			sampleRavine(s, 1.0, 7.0, false);
			sampleRavine(s, 1.0, 4.0, false);
			sampleRavine(s, 1.0, 0.0, true);
			eq(s, CatchFall.marksOf(player).getFirst().kind(), CatchFall.SMALL, "Skok leaves a small star even after a deep descent");
			eq(s, ManaService.centi(player), 700, "no extra 9 percent for the deep descent");
			s.helper.assertTrue(enemy.getHealth() < 20.0F, "the ring strikes an enemy on a landing from at least five blocks");
			s.client(s.wearer, 6.0, 2.0).fall(6.0);
			eq(s, CatchFall.marksOf(player).size(), 2, "subsequent ordinary fall still plants a star");
			eq(s, ManaService.centi(player), 635, "ordinary fall pays 5 percent of 13 separately");
		});
	}

	@GameTest
	public void landingOnAnOldStarBouncesWithoutANewOne(GameTestHelper helper) {
		withScene(helper, s -> {
			startMoves(s);
			ServerPlayer player = s.w();
			var other = s.add(0, 12).player();
			Mark pad = s.pad(other, 0, 5, false);
			launch(s);
			move(s, 1, 1.0, false);
			move(s, 3, 3.0, false);
			move(s, 5, 3.5, false);
			move(s, 5, 1.5, false);
			move(s, 5, 0.0, true);
			s.helper.assertTrue(CatchFall.tossed(player), "pending leap yields to an actual bounce");
			eq(s, CatchFall.marksOf(player).size(), 0, "the bounce creates no star");
			eq(s, CatchFall.marksOf(other), List.of(pad), "the old star remains");
			move(s, 5, 0.8, false);
			tick(s);
			move(s, 5, 0.0, true);
			tick(s);
			eq(s, CatchFall.marksOf(player).size(), 0, "the bounced flight cannot spend the cancelled leap");
			eq(s, ManaService.centi(player), 700, "no extra drop");
		});
	}

	@GameTest
	public void replacementFlightUsesTheOrdinarySharedStarCap(GameTestHelper helper) {
		withScene(helper, s -> {
			startMoves(s);
			ServerPlayer player = s.w();
			Mark oldest = s.pad(player, 0, 12, true);
			Mark next = s.pad(player, 0, 14, false);
			Mark last = s.pad(player, 0, 16, false);
			for (int i = 0; i < 62; i++) {
				TrailMemory.decorate(s.level, player.getUUID(), Veldar.id("waymarks"), "ground", player.position(), 24_000);
			}
			eq(s, CatchFall.marksOf(player), List.of(oldest, next, last), "decorations preserve all three ordinary stars");
			launch(s);
			move(s, 1, 1.0, false);
			CooldownService.resetAll(player);
			ManaService.fill(player);
			launch(s);
			move(s, 2, 1.2, false);
			move(s, 3, 0.0, true);
			tick(s);
			List<Mark> stars = CatchFall.marksOf(player);
			eq(s, stars.size(), 3, "the common cap applies to leap stars");
			eq(s, stars.subList(0, 2), List.of(next, last), "one insertion replaces the oldest ordinary star");
			s.helper.assertFalse(stars.contains(oldest), "oldest evicted");
			eq(s, stars.getLast().pos(), new Vec3(s.baseX, s.ground, s.baseZ + 3), "replacement's landing");
		});
	}

	@GameTest
	public void teleportAndWorldChangeClearThePaidFlight(GameTestHelper helper) {
		withScene(helper, s -> {
			startMoves(s);
			ServerPlayer player = s.w();
			launch(s);
			move(s, 1, 1.0, false);
			player.teleportTo(s.baseX, s.ground + 0.3, s.baseZ + 3);
			acceptTeleport(s);
			move(s, 3, 0.0, true);
			tick(s);
			eq(s, CatchFall.marksOf(player).size(), 0, "a teleport ends the paid flight");
			s.helper.assertFalse(player.isIgnoringFallDamageFromCurrentImpulse(), "teleport clears leap's impulse context");
			eq(s, ManaService.centi(player), 700, "the original paid press remains charged");

			CooldownService.resetAll(player);
			ManaService.fill(player);
			launch(s);
			move(s, 4, 1.0, false);
			var nether = s.server.getLevel(Level.NETHER);
			s.helper.assertTrue(nether != null, "Nether is available");
			player.teleport(new TeleportTransition(nether, new Vec3(2.5, 100, 2.5), Vec3.ZERO, 0, 0, TeleportTransition.DO_NOTHING));
			acceptTeleport(s);
			tick(s);
			eq(s, player.level().dimension(), Level.NETHER, "world changed");
			s.helper.assertFalse(player.isIgnoringFallDamageFromCurrentImpulse(), "world change clears leap's impulse context");
			eq(s, CatchFall.marksOf(player).size(), 0, "no star in either world");
		});
	}
}
