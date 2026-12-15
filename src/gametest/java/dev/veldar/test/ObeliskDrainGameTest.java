package dev.veldar.test;

import java.util.ArrayList;
import java.util.List;
import java.util.function.ToLongFunction;

import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.protocol.game.ClientboundLevelParticlesPacket;
import net.minecraft.network.protocol.game.ClientboundSoundPacket;
import net.minecraft.network.protocol.game.ClientboundSystemChatPacket;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.phys.Vec3;

import net.fabricmc.fabric.api.gametest.v1.GameTest;

import eu.pb4.graves.grave.Grave;
import eu.pb4.graves.grave.GraveState;

import dev.veldar.grave.ObeliskDrain;
import dev.veldar.mana.ManaRules;
import dev.veldar.mana.ManaService;
import dev.veldar.mana.ManaStats;
import dev.veldar.power.table.PowerRules;
import dev.veldar.power.table.PowerTable;
import dev.veldar.scheduler.VeldarScheduler;

/**
 * «Обелиск тянет эфир» (0.2.7 run 2, docs/MASTER_POWERS.md, docs/MANA_CORE.md): every player within 6 blocks of an obelisk, its
 * owner too, loses 2% of his reserve per second, down to 0; the largest share counts, obelisks do not add up; creative and
 * spectator players, and the owner of the Гул Земли while his shovel is in the main hand, are not drained; the sound and the trail come
 * once on entering (no text); the loss is its own counter and never a spend. A pass is run by hand (ObeliskDrain.pass over the scene's own players),
 * so a test sees exactly one second at a time. The scene: an obelisk, players placed round the centre of its lower block at the same height.
 */
public class ObeliskDrainGameTest {
	private static final int ONE_PASS = 20;

	private static final class Scene implements AutoCloseable {
		final GameTestHelper helper;
		final MinecraftServer server;
		final ServerLevel level;
		final List<TestUtil.Connected> everyone = new ArrayList<>();
		final BlockPos lower;
		final TestUtil.Connected owner;
		final Grave grave;

		Scene(GameTestHelper helper) {
			this.helper = helper;
			this.level = helper.getLevel();
			this.server = level.getServer();
			this.lower = helper.absolutePos(new BlockPos(1, 1, 4));
			this.owner = player();
			this.grave = ObeliskTestUtil.make(level, owner.player(), lower, ObeliskTestUtil.stack(Items.APPLE, 1));
		}

		TestUtil.Connected player() {
			TestUtil.Connected c = TestUtil.connect(helper);
			c.player().setGameMode(GameType.SURVIVAL);
			ManaService.fill(c.player());
			everyone.add(c);
			return c;
		}

		/** A second obelisk at this offset from the first, by this owner. */
		Grave another(int dx, int dz) {
			return ObeliskTestUtil.make(level, owner.player(), lower.offset(dx, 0, dz), ObeliskTestUtil.stack(Items.APPLE, 1));
		}

		/** The player's feet at this distance from the centre of the lower block along x (z likewise), at the height of that centre. */
		void put(TestUtil.Connected c, double dx, double dz) {
			Vec3 at = new Vec3(lower.getX() + 0.5 + dx, lower.getY() + 0.5, lower.getZ() + 0.5 + dz);
			c.player().snapTo(at.x, at.y, at.z);
		}

		// Only this scene's players: the other tests of the batch have players and obelisks of their own
		void pass() {
			ObeliskDrain.pass(server, everyone.stream().map(TestUtil.Connected::player).toList());
		}

		int ether(TestUtil.Connected c) {
			return ManaService.centi(c.player());
		}

		@Override
		public void close() {
			for (TestUtil.Connected c : everyone) {
				ManaTestUtil.done(c.player());
				c.leave();
			}
		}
	}

	// The effect calls of a test: who, toward which centre (the effect itself is replaced for the test)
	private record Played(java.util.UUID who, Vec3 center) {
	}

	/**
	 * The radius: 6 blocks to the centre of the lower block, in 3D, inclusive. The owner and a friend inside lose a flask's 2% (20
	 * hundredths of a reserve of 10) with a full flask, a stranger at 6.001 and one at 7 lose nothing. Nothing is a spend: the
	 * accounting of the spending stays empty and the drained counter holds the loss.
	 */
	@GameTest
	public void everyoneWithinSixLosesTwoPercent(GameTestHelper helper) {
		try (Scene s = new Scene(helper)) {
			TestUtil.Connected friend = s.player();
			TestUtil.Connected exactly = s.player();
			TestUtil.Connected justOut = s.player();
			TestUtil.Connected far = s.player();
			s.put(s.owner, -5.9, 0);
			s.put(friend, 0, 5.9);
			s.put(exactly, 6.0, 0);
			s.put(justOut, 6.001, 0);
			s.put(far, 7.0, 0);
			helper.assertTrue(ManaService.isFull(s.owner.player()), "a full flask is drained too");
			s.pass();
			helper.assertValueEqual(s.ether(s.owner), 980, Component.literal("the owner at 5.9 loses 2% of 10"));
			helper.assertValueEqual(s.ether(friend), 980, Component.literal("a friend at 5.9"));
			helper.assertValueEqual(s.ether(exactly), 980, Component.literal("at exactly 6 blocks: in"));
			helper.assertValueEqual(s.ether(justOut), 1000, Component.literal("at 6.001: out"));
			helper.assertValueEqual(s.ether(far), 1000, Component.literal("at 7: out"));
			for (TestUtil.Connected c : List.of(s.owner, friend, exactly)) {
				helper.assertValueEqual(ManaStats.drainedCenti(c.player().getUUID()), 20L, Component.literal("drained, counted on its own"));
				helper.assertTrue(ManaStats.spentBy(c.player().getUUID()).isEmpty(), "and no spend: " + ManaStats.spentBy(c.player().getUUID()));
			}
			helper.assertValueEqual(ManaStats.drainedCenti(far.player().getUUID()), 0L, Component.literal("nothing for the one outside"));
			// Height counts: the same horizontal distance with the feet 3 blocks up is out of the sphere (3D, not a circle)
			Vec3 high = new Vec3(s.lower.getX() + 0.5 + 5.9, s.lower.getY() + 0.5 + 3, s.lower.getZ() + 0.5);
			far.player().snapTo(high.x, high.y, high.z);
			s.pass();
			helper.assertValueEqual(s.ether(far), 1000, Component.literal("5.9 across and 3 up is 6.6 away"));
		}
		helper.succeed();
	}

	/** The share is 2% of the reserve per second down to 0, never below, and the counter takes only what was there. */
	@GameTest
	public void downToZeroAndNoFurther(GameTestHelper helper) {
		try (Scene s = new Scene(helper)) {
			s.put(s.owner, 2, 0);
			for (int pass = 1; pass <= 60; pass++) {
				s.pass();
				helper.assertValueEqual(s.ether(s.owner), Math.max(0, 1000 - ONE_PASS * pass), Component.literal("after " + pass + " seconds"));
			}
			helper.assertValueEqual(ManaStats.drainedCenti(s.owner.player().getUUID()), 1000L, Component.literal("only the 10 Ether that were there"));
		}
		helper.succeed();
	}

	/** The share is of the reserve, not of the flask: a reserve of 19 (a memory-tier-3 master) loses 0.38 a second. */
	@GameTest
	public void theShareFollowsTheReserve(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			try (Scene s = new Scene(helper)) {
				ServerPlayer p = s.owner.player();
				p.getInventory().setItem(5, ManaTestUtil.tiered(helper, "great_serpent", p.nameAndId(), 1, 3));
				helper.assertValueEqual(ManaRules.reserve(p), 19, Component.literal("the reserve"));
				ManaService.fill(p);
				s.put(s.owner, 1, 1);
				s.pass();
				helper.assertValueEqual(s.ether(s.owner), 1900 - 38, Component.literal("2% of 19 is 0.38"));
			}
		}, "great_serpent");
		helper.succeed();
	}

	/** The share follows the obelisk's power band: 100-67 two percent, 66-34 one, 33-1 half a percent, none at 0; the amounts are rounded down. */
	@GameTest
	public void thePowerBandsSetTheShare(GameTestHelper helper) {
		PowerRules rules = PowerRules.DEFAULT;
		try (Scene s = new Scene(helper)) {
			s.put(s.owner, 1, 1);
			int[][] rows = {{100, 20}, {67, 20}, {66, 10}, {34, 10}, {33, 5}, {1, 5}, {0, 0}};
			for (int[] row : rows) {
				s.grave.setState(GraveState.OPEN, row[0]);
				helper.assertValueEqual(ObeliskDrain.amountCenti(ObeliskDrain.shareOf(s.grave, rules), 10, ONE_PASS), row[1], Component.literal("power " + row[0]));
				ManaService.fill(s.owner.player());
				s.pass();
				helper.assertValueEqual(s.ether(s.owner), 1000 - row[1], Component.literal("power " + row[0] + " in a pass"));
			}
			s.grave.setState(GraveState.MEMORIAL, 50);
			ManaService.fill(s.owner.player());
			s.pass();
			helper.assertValueEqual(s.ether(s.owner), 1000, Component.literal("a memorial drains nothing"));
			helper.assertValueEqual(ObeliskDrain.amountCenti(0.02, 10, ONE_PASS), 20, Component.literal("2% of 10"));
			helper.assertValueEqual(ObeliskDrain.amountCenti(0.005, 3, ONE_PASS), 1, Component.literal("half a percent of 3 is 0.015: one hundredth"));
			helper.assertValueEqual(ObeliskDrain.amountCenti(0.005, 1, ONE_PASS), 0, Component.literal("and of 1 nothing: rounded down"));
			helper.assertValueEqual(ObeliskDrain.amountCenti(0.02, 100, ONE_PASS), 200, Component.literal("2% of 100"));
		}
		helper.succeed();
	}

	/** Several obelisks do not add up: the largest share counts. */
	@GameTest
	public void twoObelisksDoNotStack(GameTestHelper helper) {
		try (Scene s = new Scene(helper)) {
			Grave second = s.another(3, 0);
			Grave third = s.another(0, 3);
			s.put(s.owner, 1.5, 1.5);
			s.pass();
			helper.assertValueEqual(s.ether(s.owner), 980, Component.literal("three obelisks at full power: one 2%, not three"));
			second.setState(GraveState.OPEN, 50);
			third.setState(GraveState.OPEN, 20);
			s.grave.setState(GraveState.OPEN, 50);
			ManaService.fill(s.owner.player());
			s.pass();
			helper.assertValueEqual(s.ether(s.owner), 990, Component.literal("1%, 1% and 0.5%: the largest, 1%"));
		}
		helper.succeed();
	}

	/** Creative and spectator players inside the radius lose nothing; a survival player beside them does. */
	@GameTest
	public void creativeAndSpectatorAreNotDrained(GameTestHelper helper) {
		try (Scene s = new Scene(helper)) {
			TestUtil.Connected creative = s.player();
			TestUtil.Connected spectator = s.player();
			TestUtil.Connected adventure = s.player();
			creative.player().setGameMode(GameType.CREATIVE);
			spectator.player().setGameMode(GameType.SPECTATOR);
			adventure.player().setGameMode(GameType.ADVENTURE);
			ManaService.fill(creative.player());
			ManaService.fill(spectator.player());
			for (TestUtil.Connected c : List.of(s.owner, creative, spectator, adventure)) s.put(c, 2, 2);
			s.pass();
			helper.assertValueEqual(s.ether(creative), 1000, Component.literal("creative"));
			helper.assertValueEqual(s.ether(spectator), 1000, Component.literal("spectator"));
			helper.assertValueEqual(s.ether(s.owner), 980, Component.literal("survival"));
			helper.assertValueEqual(s.ether(adventure), 980, Component.literal("adventure is drained"));
			helper.assertValueEqual(ManaStats.drainedCenti(creative.player().getUUID()), 0L, Component.literal("no loss counted for creative"));
		}
		helper.succeed();
	}

	/**
	 * «Могильщик»: the master shovel in the main hand stops the drain (any obelisk); in the off hand it does not; someone else's
	 * shovel in a stranger's main hand does not (it does not answer to him); with the shovel put away the drain is back.
	 */
	@GameTest
	public void theShovelInTheMainHandStopsIt(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			try (Scene s = new Scene(helper)) {
				ServerPlayer p = s.owner.player();
				TestUtil.Connected stranger = s.player();
				for (TestUtil.Connected c : List.of(s.owner, stranger)) s.put(c, 2, 2);
				ItemStack shovel = TestUtil.master(helper, "earth_rumble", p.nameAndId());
				p.setItemSlot(EquipmentSlot.MAINHAND, shovel);
				s.pass();
				helper.assertValueEqual(s.ether(s.owner), 1000, Component.literal("the shovel in the main hand: not drained"));
				helper.assertValueEqual(s.ether(stranger), 980, Component.literal("the one beside him is"));
				p.setItemSlot(EquipmentSlot.MAINHAND, ItemStack.EMPTY);
				p.setItemSlot(EquipmentSlot.OFFHAND, shovel);
				s.pass();
				helper.assertValueEqual(s.ether(s.owner), 980, Component.literal("the shovel in the off hand: drained"));
				p.setItemSlot(EquipmentSlot.OFFHAND, ItemStack.EMPTY);
				stranger.player().setItemSlot(EquipmentSlot.MAINHAND, shovel);
				ManaService.fill(stranger.player());
				s.pass();
				helper.assertValueEqual(s.ether(stranger), 980, Component.literal("someone else's shovel does not answer to the stranger: drained"));
				p.setItemSlot(EquipmentSlot.MAINHAND, TestUtil.master(helper, "earth_rumble", p.nameAndId()));
				ManaService.fill(p);
				s.pass();
				helper.assertValueEqual(s.ether(s.owner), 1000, Component.literal("the owner's new shovel in the main hand: not drained"));
				p.setItemSlot(EquipmentSlot.MAINHAND, ItemStack.EMPTY);
				s.pass();
				helper.assertValueEqual(s.ether(s.owner), 980, Component.literal("put away: drained again"));
			}
		}, "earth_rumble");
		helper.succeed();
	}

	/** The seam for the later Свеча and Поминки: an exemption names the players an obelisk does not drain; taken out, the drain is back. */
	@GameTest
	public void anExemptionSkipsThePlayer(GameTestHelper helper) {
		try (Scene s = new Scene(helper)) {
			TestUtil.Connected other = s.player();
			s.put(s.owner, 2, 2);
			s.put(other, 2, -2);
			ObeliskDrain.Exemption quiet = (player, grave) -> player.getUUID().equals(other.player().getUUID());
			ObeliskDrain.addExemption(quiet);
			try {
				s.pass();
				helper.assertValueEqual(s.ether(other), 1000, Component.literal("the exempt player is not drained"));
				helper.assertValueEqual(s.ether(s.owner), 980, Component.literal("the other one is"));
			} finally {
				ObeliskDrain.removeExemption(quiet);
			}
			s.pass();
			helper.assertValueEqual(s.ether(other), 980, Component.literal("without the exemption he is"));
		}
		helper.succeed();
	}

	/**
	 * The effect (a low hum and a trail of motes toward the obelisk): when a player comes in from outside every radius, once; not
	 * while he stays; not again if he goes out and comes back within 60 seconds; again after the minute. It names the centre of the
	 * obelisk that drains him. The window runs on the clock of the tick count, moved by hand.
	 */
	@GameTest
	public void theEffectComesOncePerEntry(GameTestHelper helper) {
		long[] now = {1_000_000};
		ToLongFunction<MinecraftServer> before = ObeliskDrain.setClock(server -> now[0]);
		List<Played> played = new ArrayList<>();
		ObeliskDrain.DrainEffect real = ObeliskDrain.setEffect((player, center) -> played.add(new Played(player.getUUID(), center)));
		try (Scene s = new Scene(helper)) {
			TestUtil.Connected c = s.owner;
			Vec3 centre = new Vec3(s.lower.getX() + 0.5, s.lower.getY() + 0.5, s.lower.getZ() + 0.5);
			Vec3 outside = centre.add(0, 20, 0);
			c.player().snapTo(outside.x, outside.y, outside.z);
			s.pass();
			helper.assertValueEqual(played.size(), 0, Component.literal("outside: no effect"));
			s.put(c, 3, 0);
			s.pass();
			helper.assertValueEqual(played, List.of(new Played(c.player().getUUID(), centre)), Component.literal("entering: the effect, toward the obelisk's centre"));
			played.clear();
			s.pass();
			s.pass();
			helper.assertValueEqual(played.size(), 0, Component.literal("staying: no effect"));
			now[0] += 600;
			c.player().snapTo(outside.x, outside.y, outside.z);
			s.pass();
			s.put(c, 3, 0);
			s.pass();
			helper.assertValueEqual(played.size(), 0, Component.literal("back within 30 seconds: no second effect"));
			now[0] += 1300;
			c.player().snapTo(outside.x, outside.y, outside.z);
			s.pass();
			s.put(c, 3, 0);
			s.pass();
			helper.assertValueEqual(played.size(), 1, Component.literal("back after the minute: the effect again"));
			played.clear();
			// An exempt player is not «entering»: he is not drained, so he gets nothing; and the creative one neither
			c.player().snapTo(outside.x, outside.y, outside.z);
			s.pass();
			now[0] += 5000;
			c.player().setGameMode(GameType.CREATIVE);
			s.put(c, 3, 0);
			s.pass();
			helper.assertValueEqual(played.size(), 0, Component.literal("creative: no effect"));
		} finally {
			ObeliskDrain.setEffect(real);
			ObeliskDrain.setClock(before);
		}
		helper.succeed();
	}

	/** With several obelisks in reach the effect points at the one whose share counts (the stronger band), not at the nearer. */
	@GameTest
	public void theEffectPointsAtTheStrongerObelisk(GameTestHelper helper) {
		List<Played> played = new ArrayList<>();
		ObeliskDrain.DrainEffect real = ObeliskDrain.setEffect((player, center) -> played.add(new Played(player.getUUID(), center)));
		try (Scene s = new Scene(helper)) {
			Grave weak = s.another(3, 0);
			weak.setState(GraveState.OPEN, 20);
			TestUtil.Connected c = s.player();
			// 1 block from the weak one, 4 from the strong one: the strong one (power 100, 2%) beats the weak one (0.5%)
			s.put(c, 4, 0);
			s.pass();
			played.removeIf(p -> !p.who().equals(c.player().getUUID()));
			helper.assertValueEqual(played.size(), 1, Component.literal("one effect"));
			helper.assertValueEqual(played.get(0).center(), new Vec3(s.lower.getX() + 0.5, s.lower.getY() + 0.5, s.lower.getZ() + 0.5),
				Component.literal("toward the obelisk that drains him"));
		} finally {
			ObeliskDrain.setEffect(real);
		}
		helper.succeed();
	}

	/**
	 * The real effect, no replacement: the entering player gets one sound packet and a trail of particle packets, no chat line of
	 * any kind, and a bystander in the same room gets none of it. The sound is the low hum and quiet.
	 */
	@GameTest
	public void theRealEffectIsForHimAloneAndSaysNothing(GameTestHelper helper) {
		try (Scene s = new Scene(helper)) {
			TestUtil.Connected c = s.owner;
			TestUtil.Connected bystander = s.player();
			s.put(bystander, 20, 0);
			s.put(c, 20, 0);
			s.pass();
			c.sent();
			bystander.sent();
			// West of the obelisk, so that it lies in the +x direction
			s.put(c, -3, 0);
			s.pass();
			List<Object> sent = c.sent();
			List<ClientboundSoundPacket> sounds = TestUtil.Connected.only(sent, ClientboundSoundPacket.class);
			List<ClientboundLevelParticlesPacket> motes = TestUtil.Connected.only(sent, ClientboundLevelParticlesPacket.class);
			helper.assertValueEqual(sounds.size(), 1, Component.literal("one sound"));
			helper.assertTrue(sounds.get(0).getSound().value().equals(SoundEvents.RESPAWN_ANCHOR_AMBIENT), "the low respawn-anchor hum");
			helper.assertTrue(sounds.get(0).getVolume() <= 0.5F && sounds.get(0).getPitch() < 1.0F, "quiet and low");
			helper.assertValueEqual(motes.size(), ObeliskDrain.TRAIL_MOTES, Component.literal("the trail"));
			helper.assertTrue(motes.stream().allMatch(m -> m.particle().equals(ParticleTypes.SOUL)), "soul motes");
			// the motes lie on the line from the player to the centre, ahead of him and no farther than the cap
			Vec3 centre = new Vec3(s.lower.getX() + 0.5, s.lower.getY() + 0.5, s.lower.getZ() + 0.5);
			for (ClientboundLevelParticlesPacket m : motes) {
				double toward = m.x() - c.player().getX();
				helper.assertTrue(m.count() == 0 && m.xDist() > 0.0F, "a flowing mote: count 0, moving toward the obelisk");
				helper.assertTrue(toward > 0.0 && toward <= ObeliskDrain.TRAIL_LENGTH + 1.0E-6 && m.x() < centre.x, "mote " + m.x() + " is between him and the obelisk");
			}
			helper.assertValueEqual(TestUtil.Connected.only(sent, ClientboundSystemChatPacket.class).size(), 0, Component.literal("no chat or action-bar line"));
			List<Object> other = bystander.sent();
			helper.assertValueEqual(TestUtil.Connected.only(other, ClientboundSoundPacket.class).size()
				+ TestUtil.Connected.only(other, ClientboundLevelParticlesPacket.class).size(), 0, Component.literal("nothing for the one outside"));
		}
		helper.succeed();
	}

	/** The task is registered after the Ether's own accrual (the tasks of one tick run in the order they were registered). */
	@GameTest
	public void theDrainTaskRunsAfterTheEthersAccrual(GameTestHelper helper) {
		List<String> names = VeldarScheduler.names();
		int mana = names.indexOf("mana");
		int drain = names.indexOf("obelisk drain");
		helper.assertTrue(mana >= 0 && drain >= 0, "both tasks are registered: " + names);
		helper.assertTrue(drain > mana, "the drain after the accrual: " + names);
		helper.succeed();
	}

	/** The scheduler itself does it: a player standing by an obelisk loses Ether with nobody calling the pass, at the period of the rules. */
	@GameTest(maxTicks = 60)
	public void theSchedulerDrainsOnItsOwn(GameTestHelper helper) {
		Scene s = new Scene(helper);
		s.put(s.owner, 2, 2);
		helper.runAtTickTime(50, () -> {
			try {
				long drained = ManaStats.drainedCenti(s.owner.player().getUUID());
				helper.assertTrue(drained == 40 || drained == 60, "two or three passes of 20 hundredths in 50 ticks: " + drained);
				helper.assertTrue(s.ether(s.owner) < 1000, "the flask is lower");
			} finally {
				s.close();
			}
			helper.succeed();
		});
	}

	/**
	 * The numbers are data (power_rules.json, obelisk.*): a table with a radius of 3, shares of a quarter and a period of 40 ticks
	 * drains only within 3 blocks, a quarter of the reserve per second, 40 ticks of it per pass.
	 */
	@GameTest
	public void theNumbersAreData(GameTestHelper helper) {
		PowerRules loose = new PowerRules(2, 0.75, 0.60, 200, 0.30, 0.10, true, true, 10.0F, 64, 256, 6, 3, List.of(0.25, 0.1, 0.05), 40);
		TestUtil.withTable(table -> new PowerTable(table.defs(), table.masters(), loose, table.revision()), () -> {
			try (Scene s = new Scene(helper)) {
				TestUtil.Connected near = s.owner;
				TestUtil.Connected out = s.player();
				s.put(near, 2.9, 0);
				s.put(out, 3.1, 0);
				s.pass();
				helper.assertValueEqual(s.ether(near), 1000 - 500, Component.literal("a quarter of 10 a second, 40 ticks of it: 5"));
				helper.assertValueEqual(s.ether(out), 1000, Component.literal("3.1 blocks is out of a radius of 3"));
			}
		});
		helper.succeed();
	}
}
