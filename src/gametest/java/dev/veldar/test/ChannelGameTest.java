package dev.veldar.test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import net.minecraft.core.BlockPos;
import net.minecraft.core.GlobalPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ClientboundLevelParticlesPacket;
import net.minecraft.network.protocol.game.ClientboundSoundPacket;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.animal.pig.Pig;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.border.WorldBorder;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.phys.Vec3;

import net.fabricmc.fabric.api.entity.FakePlayer;
import net.fabricmc.fabric.api.gametest.v1.GameTest;

import dev.veldar.fx.Mote;
import dev.veldar.artifact.Grant;
import dev.veldar.channel.Channel;
import dev.veldar.channel.ChannelBehaviour;
import dev.veldar.channel.ChannelService;
import dev.veldar.channel.HearthPath;
import dev.veldar.combat.CombatClock;
import dev.veldar.cooldown.CooldownService;
import dev.veldar.data.HearthData;
import dev.veldar.data.MasterEntry;
import dev.veldar.data.MasterRegistry;
import dev.veldar.data.VeldarAttachments;
import dev.veldar.item.HearthBlock;
import dev.veldar.item.VeldarBlocks;
import dev.veldar.item.VeldarItems;
import dev.veldar.mana.ManaHooks;
import dev.veldar.mana.ManaService;
import dev.veldar.mana.ManaStats;
import dev.veldar.master.MasterService;
import dev.veldar.memory.MemoryDef;
import dev.veldar.memory.MemoryRules;
import dev.veldar.memory.MemoryService;
import dev.veldar.power.DispatchReport;
import dev.veldar.power.EffectResult;
import dev.veldar.power.KeyPressHandler;
import dev.veldar.power.PowerContext;
import dev.veldar.power.PowerDef;
import dev.veldar.power.PowerEffect;
import dev.veldar.power.PowerEffects;
import dev.veldar.power.PowerKey;
import dev.veldar.power.Powers;
import dev.veldar.power.table.PowerTableLoader;
import dev.veldar.power.table.PowerTables;
import dev.veldar.text.Cues.Cue;

/**
 * The channel and К огню (0.2.13, docs/powers/lodestar.md, docs/dev/powers/lodestar.md): X and the held use key start the
 * same channel, which takes its 8 Ether at the start and gives exactly that back on every interruption or cancel, once, with
 * no cooldown; completion carries the player to the Последний Очаг in 50 ticks and starts the cooldown from the live stack;
 * every refusal says its own text and spends nothing; the ring and the sound belong to the traveller, the column to everyone
 * near the Hearth from the tenth tick. The scenes are real survival players of the player list (a FakePlayer takes no damage)
 * with the server's tick played by hand (ChannelScene); one test lets the real scheduler run a FakePlayer's channel. A scene holds a
 * genuine star at memory tier 3, so the flask is 19 and a refund paid twice shows (at tier 0 the flask would cut it).
 */
public class ChannelGameTest {
	private static final Identifier HEARTH_PATH = ChannelScene.HEARTH_PATH;
	// The colour of the star, as the dust packets carry it
	private static final int AMETHYST_RGB = 0xB57BFF;

	private static List<String> steps(DispatchReport report) {
		return report.steps().stream().map(s -> s.power().getPath() + " " + s.outcome()).toList();
	}

	private static void atArrival(GameTestHelper helper, ChannelScene s, String what) {
		helper.assertTrue(s.player.position().distanceToSqr(s.arrival) < 1.0E-6, what + ": the player is at " + s.player.position() + ", not at " + s.arrival);
	}

	private static void atStart(GameTestHelper helper, ChannelScene s, String what) {
		helper.assertTrue(s.player.position().distanceToSqr(s.start) < 1.0E-6, what + ": the player is at " + s.player.position() + ", not at " + s.start);
	}

	// A start that charged the price and a channel that waits: nothing else to say, nothing on cooldown yet
	private static void started(GameTestHelper helper, ChannelScene s, DispatchReport report, boolean held) {
		helper.assertValueEqual(steps(report), List.of("hearth_path FIRED"), Component.literal("the press fired"));
		helper.assertValueEqual(report.line(), "", Component.literal("nothing is said at the start"));
		helper.assertValueEqual(s.ether(), 200, Component.literal("the 8 Ether are taken now"));
		helper.assertValueEqual(s.cooldown(), 0, Component.literal("no cooldown while it runs"));
		Channel channel = s.channel();
		helper.assertTrue(channel != null, "a channel runs");
		helper.assertValueEqual(channel.duration(), 50, Component.literal("2.5 seconds"));
		helper.assertValueEqual(channel.age(), 0, Component.literal("not a tick yet"));
		helper.assertValueEqual(channel.charged(), 1400, Component.literal("the 8 Ether it took"));
		helper.assertValueEqual(channel.held(), held, Component.literal("how it started"));
		helper.assertValueEqual(ManaStats.spentCenti(s.player.getUUID(), HEARTH_PATH), 1400L, Component.literal("the accounting has the spend"));
	}

	// An end without a completion: the whole price back, no cooldown, nowhere new, the accounting clean
	private static void gaveBack(GameTestHelper helper, ChannelScene s, String what) {
		helper.assertTrue(s.channel() == null, what + ": no channel runs");
		helper.assertValueEqual(s.ether(), 1600, Component.literal(what + ": exactly the 8 Ether came back, once"));
		helper.assertValueEqual(s.cooldown(), 0, Component.literal(what + ": no cooldown"));
		helper.assertValueEqual(ManaStats.spentCenti(s.player.getUUID(), HEARTH_PATH), 0L, Component.literal(what + ": a refund is not a spend"));
	}

	// What the player heard since the last look
	private static List<Cue> cues(ChannelScene s) {
		s.drain();
		return CueLog.heard(s.player);
	}

	// A refusal at the start: its cue (and no line), nothing spent, nothing started
	private static void refused(GameTestHelper helper, ChannelScene s, DispatchReport report, String outcome, Cue cue) {
		helper.assertValueEqual(steps(report), List.of("hearth_path " + outcome), Component.literal("the step of " + cue));
		helper.assertValueEqual(report.cues(), List.of(cue), Component.literal("the cue of " + outcome));
		helper.assertValueEqual(report.line(), "", Component.literal("no line"));
		helper.assertValueEqual(CueLog.heard(s.player), List.of(cue), Component.literal("heard " + outcome));
		helper.assertTrue(s.channel() == null, outcome + ": no channel");
		helper.assertValueEqual(s.cooldown(), 0, Component.literal(outcome + ": no cooldown"));
		helper.assertValueEqual(ManaStats.spentCenti(s.player.getUUID(), HEARTH_PATH), 0L, Component.literal(outcome + ": nothing was spent"));
	}

	// ----- The real schedule

	/**
	 * The server's own scheduler runs the channel of a FakePlayer: a behaviour of the test's own (8 ticks, it moves nobody)
	 * starts through the service, the price is gone at once, the scheduler ages it with no call of the test in between, and
	 * after the end the channel is gone, the cooldown runs and the price was taken once. Nothing here touches the Hearth (the
	 * Ether's places read the one global point, so a test that waits must not move it, R10); the only shared state is the
	 * star's registry entry, which the completion needs (access is asked again there). It stands for a dozen ticks and goes
	 * back at the end.
	 */
	@GameTest(maxTicks = 40)
	public void theRealScheduleRunsAFakePlayersChannel(GameTestHelper helper) {
		MasterRegistry registry = TestUtil.registry(helper);
		Optional<MasterEntry> savedEntry = Optional.ofNullable(registry.entry(ChannelScene.LODESTAR));
		FakePlayer p = TestUtil.fakePlayer(helper, GameType.SURVIVAL);
		Vec3 start = p.position();
		// Ticks the behaviour was run, and completions
		int[] calls = new int[2];
		ChannelBehaviour mine = new ChannelBehaviour() {
			@Override
			public int duration(PowerContext ctx) {
				return 8;
			}

			@Override
			public void tick(Channel channel) {
				calls[0]++;
			}

			@Override
			public String recheck(Channel channel) {
				return null;
			}

			@Override
			public boolean complete(Channel channel) {
				calls[1]++;
				return true;
			}
		};
		Runnable cleanup = () -> {
			ChannelService.end(p, ChannelService.Reason.GONE, false);
			CooldownService.resetAll(p);
			ManaTestUtil.done(p);
			registry.restore(ChannelScene.LODESTAR, savedEntry.orElse(null));
		};
		try {
			ItemStack star = TestUtil.master(helper, "lodestar", p.nameAndId(), 1);
			p.setItemSlot(EquipmentSlot.MAINHAND, star);
			p.setAttached(dev.veldar.data.VeldarAttachments.MANA_GROWTH, new dev.veldar.data.ManaGrowth(true, false, false, false));
			ManaService.fill(p);
			int full = ManaService.centi(p);
			PowerContext ctx = PowerContext.of(p, star, Powers.grant(star, HEARTH_PATH).orElseThrow());
			helper.assertValueEqual(ChannelService.start(ctx, mine).status(), EffectResult.Status.PENDING, Component.literal("started"));
			helper.assertValueEqual(ManaService.centi(p), full - 1400, Component.literal("eight Ether at the start"));
			helper.assertValueEqual(CooldownService.remainingTicks(p, HEARTH_PATH), 0, Component.literal("no cooldown yet"));
			helper.assertTrue(ChannelService.running(p), "the channel runs");
			helper.assertValueEqual(ChannelService.of(p).age(), 0, Component.literal("age"));
			helper.runAfterDelay(4, () -> {
				try {
					Channel channel = ChannelService.of(p);
					helper.assertTrue(channel != null, "still running after 4 ticks");
					helper.assertTrue(channel.age() >= 2 && channel.age() < 8, "the scheduler aged it: " + channel.age());
					helper.assertValueEqual(calls[0], channel.age(), Component.literal("one run of the behaviour per tick"));
					helper.assertValueEqual(ManaService.centi(p), full - 1400, Component.literal("the price stays taken"));
					helper.assertValueEqual(CooldownService.remainingTicks(p, HEARTH_PATH), 0, Component.literal("no cooldown before the end"));
				} catch (RuntimeException e) {
					cleanup.run();
					throw e;
				}
				helper.runAfterDelay(14, () -> {
					try {
						helper.assertTrue(!ChannelService.running(p), "the channel is over");
						helper.assertValueEqual(calls[0], 8, Component.literal("eight ticks in all"));
						helper.assertValueEqual(calls[1], 1, Component.literal("completed once"));
						helper.assertTrue(p.position().distanceToSqr(start) < 1.0E-6, "this behaviour moves nobody");
						int left = CooldownService.remainingTicks(p, HEARTH_PATH);
						helper.assertTrue(left == 0, "no timer after completion: " + left);
						helper.assertValueEqual(ManaService.centi(p), full - 1400, Component.literal("the price was not taken twice"));
						helper.assertValueEqual(ManaStats.spentCenti(p.getUUID(), HEARTH_PATH), 1400L, Component.literal("one spend"));
					} finally {
						cleanup.run();
					}
					helper.succeed();
				});
			});
		} catch (RuntimeException e) {
			cleanup.run();
			throw e;
		}
	}

	// ----- X

	/**
	 * X with the star in the main hand: the price at the start (200 of 1000 left), nothing at 49 ticks, the arrival at the 50th
	 * at the middle of the block over the Hearth in the same rotation with the fall forgotten, the cooldown of the tier from
	 * the table (3600 x 0.75 at tier 3), the one line «привела вас к Очагу», the price not taken again, the effect list
	 * of the player untouched.
	 */
	@GameTest
	public void keyChannelCarriesToTheHearth(GameTestHelper helper) {
		try (ChannelScene s = new ChannelScene(helper, 3)) {
			s.player.setYRot(33.0F);
			s.player.setXRot(12.0F);
			s.player.fallDistance = 9.0;
			started(helper, s, s.pressX(), false);
			s.ticks(49);
			helper.assertTrue(s.channel() != null && s.channel().age() == 49, "still running at 49");
			atStart(helper, s, "at 49 ticks");
			helper.assertValueEqual(s.ether(), 200, Component.literal("the price stays taken"));
			s.drain();
			s.ticks(1);
			helper.assertTrue(s.channel() == null, "done at the 50th");
			atArrival(helper, s, "the arrival");
			helper.assertValueEqual(s.player.getYRot(), 33.0F, Component.literal("the rotation is kept"));
			helper.assertValueEqual(s.player.getXRot(), 12.0F, Component.literal("the pitch is kept"));
			helper.assertValueEqual(s.player.fallDistance, 0.0, Component.literal("the fall is forgotten"));
			helper.assertValueEqual(s.cooldown(), 0, Component.literal("no recast timer"));
			helper.assertValueEqual(s.ether(), 200, Component.literal("the price was not taken twice"));
			helper.assertValueEqual(ManaStats.spentCenti(s.player.getUUID(), HEARTH_PATH), 1400L, Component.literal("one spend"));
			helper.assertValueEqual(cues(s), List.of(), Component.literal("the arrival says nothing more than its sounds"));
			helper.assertTrue(s.player.getActiveEffects().isEmpty(), "no vanilla effect");
			// The star is a power now on cooldown: the next press says so and starts nothing
			DispatchReport again = s.pressX();
			helper.assertValueEqual(steps(again), List.of("hearth_path NO_MANA"), Component.literal("only Ether prevents the immediate repeat"));
			helper.assertTrue(s.channel() == null, "no second channel");
			ManaService.fill(s.player);
			helper.assertValueEqual(steps(s.pressX()), List.of("hearth_path FIRED"), Component.literal("replenished Ether allows an immediate repeat"));
		}
		helper.succeed();
	}

	/** Without a memory tier the cooldown is the hour of the table; it is cut by the tier of the stack in the hand when the channel ends. */
	@GameTest
	public void memoryReachedDuringTravelDoesNotStartTimer(GameTestHelper helper) {
		try (ChannelScene s = new ChannelScene(helper, 0)) {
			s.pressX();
			s.ticks(50);
			helper.assertValueEqual(s.cooldown(), 0, Component.literal("no recast timer"));
		}
		try (ChannelScene s = new ChannelScene(helper, 0)) {
			s.pressX();
			s.ticks(20);
			// The player's stack is replaced by a copy of the same instance that has since reached tier 2
			ItemStack grown = s.star.copy();
			MemoryDef def = MemoryRules.def(grown).orElseThrow();
			MemoryService.set(grown, def.counter(), def.threshold(2));
			s.player.setItemSlot(EquipmentSlot.MAINHAND, grown);
			s.ticks(30);
			helper.assertTrue(s.channel() == null, "completed");
			helper.assertValueEqual(s.cooldown(), 0, Component.literal("no recast timer"));
		}
		helper.succeed();
	}

	/** Movement is not an interrupt: the player walks off and is carried all the same. */
	@GameTest
	public void movementDoesNotInterrupt(GameTestHelper helper) {
		try (ChannelScene s = new ChannelScene(helper, 3)) {
			s.pressX();
			s.ticks(10);
			Vec3 elsewhere = helper.absoluteVec(new Vec3(1.5, 1, 6.5));
			s.player.snapTo(elsewhere.x, elsewhere.y, elsewhere.z);
			s.ticks(20);
			s.player.snapTo(elsewhere.x + 1.0, elsewhere.y, elsewhere.z);
			s.ticks(20);
			helper.assertTrue(s.channel() == null, "completed");
			atArrival(helper, s, "carried from wherever he stood");
		}
		helper.succeed();
	}

	/** A rider is put off whatever he rode before the transfer. */
	@GameTest
	public void aRiderIsPutOff(GameTestHelper helper) {
		try (ChannelScene s = new ChannelScene(helper, 3)) {
			Pig pig = EntityTypes.PIG.create(s.level, EntitySpawnReason.COMMAND);
			pig.setNoAi(true);
			pig.snapTo(s.start.x, s.start.y, s.start.z);
			s.level.addFreshEntity(pig);
			try {
				helper.assertTrue(s.player.startRiding(pig, true, false), "mounted");
				s.pressX();
				s.ticks(50);
				helper.assertTrue(!s.player.isPassenger(), "off the pig");
				atArrival(helper, s, "the rider arrives");
			} finally {
				pig.discard();
			}
		}
		helper.succeed();
	}

	// ----- The held use key

	/**
	 * The use key held with the star in the main hand starts the same channel through the same gate: the price at once, 49
	 * ticks of waiting, the arrival at the 50th, and the key still down after it: the star stays raised and nothing starts
	 * again; letting go afterwards cancels nothing and gives nothing back.
	 */
	@GameTest
	public void heldKeyChannelCarriesToTheHearth(GameTestHelper helper) {
		try (ChannelScene s = new ChannelScene(helper, 3)) {
			started(helper, s, s.hold(), true);
			helper.assertTrue(s.player.isUsingItem() && s.player.getUsedItemHand() == InteractionHand.MAIN_HAND, "the star is raised");
			s.ticks(49);
			helper.assertTrue(s.channel() != null, "still running at 49");
			s.drain();
			s.ticks(1);
			helper.assertTrue(s.channel() == null, "done at the 50th");
			atArrival(helper, s, "the arrival");
			helper.assertValueEqual(s.cooldown(), 0, Component.literal("no recast timer"));
			helper.assertTrue(s.player.isUsingItem(), "the key is still down: the star stays raised");
			s.drain();
			s.player.releaseUsingItem();
			helper.assertValueEqual(cues(s), List.of(), Component.literal("letting go after the arrival says nothing"));
			helper.assertValueEqual(s.ether(), 200, Component.literal("and gives nothing back"));
			helper.assertValueEqual(s.cooldown(), 0, Component.literal("no recast timer"));
		}
		helper.succeed();
	}

	/** Letting the key go before the end cancels the channel: the whole price back, no cooldown, the line «отменён», nowhere new. */
	@GameTest
	public void releasingTheKeyCancelsAHeldChannel(GameTestHelper helper) {
		try (ChannelScene s = new ChannelScene(helper, 3)) {
			started(helper, s, s.hold(), true);
			s.ticks(30);
			s.drain();
			s.player.releaseUsingItem();
			gaveBack(helper, s, "released at 30");
			helper.assertValueEqual(cues(s), List.of(Cue.HEARTH_CANCEL), Component.literal("the line"));
			atStart(helper, s, "he is still where he stood");
			// The next ticks find nothing to carry
			s.ticks(30);
			atStart(helper, s, "and stays");
		}
		helper.succeed();
	}

	/** The player stops using the item without a release (another item selected): the next tick ends the channel the same way. */
	@GameTest
	public void stoppingTheUseEndsAHeldChannel(GameTestHelper helper) {
		try (ChannelScene s = new ChannelScene(helper, 3)) {
			s.hold();
			s.ticks(10);
			s.drain();
			s.player.stopUsingItem();
			s.ticks(1);
			gaveBack(helper, s, "the use stopped");
			helper.assertValueEqual(cues(s), List.of(Cue.HEARTH_CANCEL), Component.literal("the line"));
		}
		helper.succeed();
	}

	/** A release does not touch a channel that a press of X started; the held key never owned it. */
	@GameTest
	public void releasingTheKeyLeavesAKeyChannel(GameTestHelper helper) {
		try (ChannelScene s = new ChannelScene(helper, 3)) {
			s.pressX();
			s.player.startUsingItem(InteractionHand.MAIN_HAND);
			s.ticks(10);
			s.player.releaseUsingItem();
			s.ticks(1);
			helper.assertTrue(s.channel() != null, "the channel of X goes on");
			s.ticks(39);
			helper.assertTrue(s.channel() == null, "and ends at 50");
			atArrival(helper, s, "arrived");
		}
		helper.succeed();
	}

	/**
	 * The offhand raises the star and starts nothing, in silence: with a genuine star in the main hand and another star in the
	 * offhand, the use of the offhand makes no channel, takes no Ether and says no line.
	 */
	@GameTest
	public void theOffhandStartsNothing(GameTestHelper helper) {
		try (ChannelScene s = new ChannelScene(helper, 3)) {
			ItemStack other = new ItemStack(VeldarItems.LODESTAR);
			s.player.setItemSlot(EquipmentSlot.OFFHAND, other);
			s.drain();
			helper.assertTrue(other.use(s.level, s.player, InteractionHand.OFF_HAND).consumesAction(), "the use goes on");
			helper.assertTrue(s.player.isUsingItem() && s.player.getUsedItemHand() == InteractionHand.OFF_HAND, "the offhand star is raised");
			helper.assertTrue(s.channel() == null, "no channel");
			helper.assertValueEqual(s.ether(), 1600, Component.literal("no Ether taken"));
			helper.assertValueEqual(s.cooldown(), 0, Component.literal("no cooldown"));
			helper.assertValueEqual(cues(s), List.of(), Component.literal("silent"));
			helper.assertTrue(VeldarAttachments.runtime(s.player).lastReport() == null, "no press was made");
			s.player.setItemSlot(EquipmentSlot.OFFHAND, ItemStack.EMPTY);
		}
		helper.succeed();
	}

	/** A refusal of the held key says the usual line and the star stays raised until the key is let go; nothing starts. */
	@GameTest
	public void aRefusedHeldKeyKeepsTheStarRaised(GameTestHelper helper) {
		try (ChannelScene s = new ChannelScene(helper, 3)) {
			HearthData.get(s.server).clear();
			DispatchReport report = s.hold();
			refused(helper, s, report, "REFUSED", Cue.REFUSE);
			helper.assertTrue(s.player.isUsingItem(), "the star is raised");
			helper.assertValueEqual(s.ether(), 1600, Component.literal("nothing spent"));
		}
		helper.succeed();
	}

	// ----- Interrupts

	/**
	 * Damage taken ends the channel, whichever way it started: the whole price back (to exactly the flask it left), no
	 * cooldown, the line «прерван», nowhere new, and the star can start again. A blow that does nothing (0 damage) does not.
	 */
	@GameTest
	public void damageInterrupts(GameTestHelper helper) {
		for (boolean held : new boolean[] {false, true}) {
			try (ChannelScene s = new ChannelScene(helper, 3)) {
				started(helper, s, held ? s.hold() : s.pressX(), held);
				s.ticks(20);
				s.player.damageCooldownTime = 0;
				helper.assertFalse(s.player.hurtServer(s.level, s.level.damageSources().generic(), 0.0F), "a blow of nothing lands no hurt");
				helper.assertTrue(s.channel() != null, "a blow of nothing does not interrupt");
				s.drain();
				float health = s.player.getHealth();
				s.player.damageCooldownTime = 0;
				helper.assertTrue(s.player.hurtServer(s.level, s.level.damageSources().generic(), 1.0F), "the hit lands");
				helper.assertTrue(s.player.getHealth() < health, "and takes health: " + s.player.getHealth());
				gaveBack(helper, s, (held ? "held" : "key") + " hit");
				helper.assertValueEqual(cues(s), List.of(Cue.HEARTH_CANCEL), Component.literal("the line"));
				atStart(helper, s, "nowhere new");
				s.ticks(40);
				atStart(helper, s, "and nothing carries him later");
				// Ready again: a press starts a new channel for the price
				s.player.damageCooldownTime = 0;
				DispatchReport again = held ? s.hold() : s.pressX();
				helper.assertValueEqual(steps(again), List.of("hearth_path FIRED"), Component.literal("the star starts again"));
				helper.assertValueEqual(s.ether(), 200, Component.literal("for the price again"));
			}
		}
		helper.succeed();
	}

	/**
	 * A blow of another player goes through the one router (CombatEvents): the attacker's combat clock starts and the victim's
	 * channel ends with the price back, from the same event, whichever way the channel started.
	 */
	@GameTest
	public void aPlayersBlowInterruptsAndStartsTheClock(GameTestHelper helper) {
		MinecraftServer server = helper.getLevel().getServer();
		boolean pvp = server.getGameRules().get(GameRules.PVP);
		server.getGameRules().set(GameRules.PVP, true, server);
		try (ChannelScene s = new ChannelScene(helper, 3)) {
			TestUtil.Connected attacker = s.observer(3.5, 1, 2.5);
			attacker.player().setItemSlot(EquipmentSlot.MAINHAND, new ItemStack(Items.DIAMOND_SWORD));
			started(helper, s, s.pressX(), false);
			s.ticks(10);
			s.drain();
			helper.assertFalse(CombatClock.inCombat(attacker.player()), "nobody fought yet");
			attacker.player().attack(s.player);
			helper.assertTrue(s.player.getHealth() < s.player.getMaxHealth(), "the blow struck: " + s.player.getHealth());
			helper.assertTrue(CombatClock.inCombat(attacker.player()), "the attacker's clock runs");
			helper.assertFalse(CombatClock.inCombat(s.player), "the victim's does not");
			gaveBack(helper, s, "a player's blow");
			helper.assertValueEqual(cues(s), List.of(Cue.HEARTH_CANCEL), Component.literal("the line"));
		} finally {
			server.getGameRules().set(GameRules.PVP, pvp, server);
		}
		helper.succeed();
	}

	/** Death ends the channel in silence and gives the price back before anything else happens to the Ether. */
	@GameTest
	public void deathEndsTheChannel(GameTestHelper helper) {
		try (ChannelScene s = new ChannelScene(helper, 3)) {
			started(helper, s, s.pressX(), false);
			s.drain();
			s.player.kill(s.level);
			helper.assertTrue(!s.player.isAlive(), "dead");
			helper.assertTrue(s.channel() == null, "no channel for the dead");
			helper.assertValueEqual(s.ether(), 1600, Component.literal("the price came back"));
			helper.assertValueEqual(s.cooldown(), 0, Component.literal("no cooldown"));
			helper.assertTrue(cues(s).isEmpty(), "no cue for the dead");
		}
		helper.succeed();
	}

	/** Leaving the server gives the price back before the player is saved: a new entity of his joins with the full Ether. */
	@GameTest
	public void leavingGivesTheEtherBackBeforeTheSave(GameTestHelper helper) {
		try (ChannelScene s = new ChannelScene(helper, 3)) {
			started(helper, s, s.pressX(), false);
			UUID who = s.player.getUUID();
			s.relog();
			// Before anything asks the channel of the new entity (which would give a stale one back by itself)
			helper.assertTrue(!ChannelService.snapshot().containsKey(who), "nothing of the channel is kept after the leave");
			helper.assertValueEqual(s.ether(), 1600, Component.literal("what was saved was the flask with the price back"));
			helper.assertTrue(s.channel() == null, "the new entity has no channel");
			helper.assertValueEqual(s.cooldown(), 0, Component.literal("no cooldown"));
		}
		helper.succeed();
	}

	/** An interrupt and a leave in one tick pay the price back once: the second end finds nothing. */
	@GameTest
	public void noPriceIsPaidBackTwice(GameTestHelper helper) {
		try (ChannelScene s = new ChannelScene(helper, 3)) {
			started(helper, s, s.pressX(), false);
			s.player.damageCooldownTime = 0;
			s.player.hurtServer(s.level, s.level.damageSources().generic(), 1.0F);
			gaveBack(helper, s, "the hit");
			// Not at the top of the flask, so that a second refund would show
			ManaService.set(s.player, 500);
			helper.assertFalse(ChannelService.end(s.player, ChannelService.Reason.LEAVE), "a second end finds no channel");
			s.leave();
			helper.assertValueEqual(ManaService.centi(s.player), 500, Component.literal("leaving paid nothing back"));
		}
		helper.succeed();
	}

	/** A change of world ends the channel: the price back, no cooldown, the line «прерван»; back again, nothing carries him. */
	@GameTest
	public void aChangeOfWorldInterrupts(GameTestHelper helper) {
		try (ChannelScene s = new ChannelScene(helper, 3)) {
			ServerLevel nether = s.server.getLevel(Level.NETHER);
			started(helper, s, s.pressX(), false);
			s.ticks(10);
			s.drain();
			try {
				s.player.teleportTo(nether, 40.5, 100.0, -40.5, Set.of(), s.player.getYRot(), s.player.getXRot(), true);
				helper.assertTrue(s.player.level() == nether, "in the Nether");
				gaveBack(helper, s, "the portal");
				helper.assertValueEqual(cues(s), List.of(Cue.HEARTH_CANCEL), Component.literal("the line"));
			} finally {
				s.player.teleportTo(s.level, s.start.x, s.start.y, s.start.z, Set.of(), s.player.getYRot(), s.player.getXRot(), true);
			}
			s.ticks(50);
			atStart(helper, s, "back home and not carried");
		}
		helper.succeed();
	}

	/**
	 * A second X while the channel runs cancels it: the line «отменён» said once (the dispatcher says it, the service stays
	 * quiet), the price back, no cooldown; a third starts a new one.
	 */
	@GameTest
	public void aSecondXCancels(GameTestHelper helper) {
		try (ChannelScene s = new ChannelScene(helper, 3)) {
			started(helper, s, s.pressX(), false);
			s.ticks(15);
			s.drain();
			DispatchReport second = s.pressX();
			helper.assertValueEqual(steps(second), List.of("hearth_path REFUSED"), Component.literal("the second press"));
			helper.assertValueEqual(second.cues(), List.of(Cue.HEARTH_CANCEL), Component.literal("says cancelled"));
			helper.assertValueEqual(cues(s), List.of(Cue.HEARTH_CANCEL), Component.literal("on the action bar once, not twice"));
			gaveBack(helper, s, "the second X");
			s.ticks(40);
			atStart(helper, s, "and nothing carries him");
			DispatchReport third = s.pressX();
			helper.assertValueEqual(steps(third), List.of("hearth_path FIRED"), Component.literal("the third press starts a channel"));
			helper.assertValueEqual(s.ether(), 200, Component.literal("for the price"));
			// The held key is a second start as well
			s.drain();
			DispatchReport hold = s.hold();
			helper.assertValueEqual(hold.cues(), List.of(Cue.HEARTH_CANCEL), Component.literal("the held key cancels the channel of X"));
			helper.assertValueEqual(cues(s), List.of(Cue.HEARTH_CANCEL), Component.literal("once here too"));
			gaveBack(helper, s, "the held key over X");
		}
		helper.succeed();
	}

	/** The main hand no longer holding the same star cancels a channel of X: an empty hand, or another star. */
	@GameTest
	public void aChangeOfHandCancels(GameTestHelper helper) {
		try (ChannelScene s = new ChannelScene(helper, 3)) {
			started(helper, s, s.pressX(), false);
			s.ticks(10);
			s.drain();
			s.player.setItemSlot(EquipmentSlot.MAINHAND, ItemStack.EMPTY);
			s.ticks(1);
			gaveBack(helper, s, "an empty hand");
			helper.assertValueEqual(cues(s), List.of(Cue.HEARTH_CANCEL), Component.literal("the line"));
			s.player.setItemSlot(EquipmentSlot.MAINHAND, s.star);
			s.pressX();
			s.ticks(10);
			// A star of another instance, issued over this one
			s.player.setItemSlot(EquipmentSlot.MAINHAND, TestUtil.master(helper, "lodestar", s.player.nameAndId(), 1));
			s.ticks(1);
			gaveBack(helper, s, "another star");
			s.ticks(50);
			atStart(helper, s, "nothing carries him");
		}
		helper.succeed();
	}

	// ----- Refusals at the start

	@GameTest
	public void noHearthRefuses(GameTestHelper helper) {
		try (ChannelScene s = new ChannelScene(helper, 3)) {
			HearthData.get(s.server).clear();
			refused(helper, s, s.pressX(), "REFUSED", Cue.REFUSE);
			helper.assertValueEqual(s.ether(), 1600, Component.literal("nothing spent"));
		}
		helper.succeed();
	}

	@GameTest
	public void aMissingHearthRefuses(GameTestHelper helper) {
		try (ChannelScene s = new ChannelScene(helper, 3)) {
			s.level.setBlockAndUpdate(s.hearth, Blocks.AIR.defaultBlockState());
			refused(helper, s, s.pressX(), "REFUSED", Cue.REFUSE);
			helper.assertValueEqual(s.ether(), 1600, Component.literal("nothing spent"));
		}
		helper.succeed();
	}

	@GameTest
	public void aHearthInAnotherWorldRefuses(GameTestHelper helper) {
		ServerLevel nether = helper.getLevel().getServer().getLevel(Level.NETHER);
		BlockPos at = new BlockPos(60, 100, -60);
		BlockState before = nether.getBlockState(at);
		try (ChannelScene s = new ChannelScene(helper, 3)) {
			nether.setBlockAndUpdate(at, VeldarBlocks.LAST_HEARTH.defaultBlockState());
			HearthData.get(s.server).set(GlobalPos.of(Level.NETHER, at), Grant.of(s.player));
			refused(helper, s, s.pressX(), "REFUSED", Cue.REFUSE);
			helper.assertValueEqual(s.ether(), 1600, Component.literal("nothing spent"));
		} finally {
			nether.setBlockAndUpdate(at, before);
		}
		helper.succeed();
	}

	/**
	 * Both blocks over the Hearth must be free of collision: stone in the first, a fence in the second refuse with the same
	 * line; a torch (no collision) and a block of water do not.
	 */
	@GameTest
	public void noRoomOverTheHearthRefuses(GameTestHelper helper) {
		try (ChannelScene s = new ChannelScene(helper, 3)) {
			s.level.setBlockAndUpdate(s.hearth.above(), Blocks.STONE.defaultBlockState());
			refused(helper, s, s.pressX(), "REFUSED", Cue.REFUSE);
			helper.assertValueEqual(s.ether(), 1600, Component.literal("nothing spent"));
			s.level.setBlockAndUpdate(s.hearth.above(), Blocks.AIR.defaultBlockState());
			s.level.setBlockAndUpdate(s.hearth.above(2), Blocks.OAK_FENCE.defaultBlockState());
			refused(helper, s, s.pressX(), "REFUSED", Cue.REFUSE);
			// What has no collision does not block: a torch, then water
			s.level.setBlockAndUpdate(s.hearth.above(2), Blocks.AIR.defaultBlockState());
			s.level.setBlockAndUpdate(s.hearth.above(), Blocks.TORCH.defaultBlockState());
			helper.assertValueEqual(steps(s.pressX()), List.of("hearth_path FIRED"), Component.literal("a torch is no wall"));
			helper.assertTrue(ChannelService.end(s.player, ChannelService.Reason.GONE, false), "ended");
			s.level.setBlockAndUpdate(s.hearth.above(), Blocks.WATER.defaultBlockState());
			helper.assertValueEqual(steps(s.pressX()), List.of("hearth_path FIRED"), Component.literal("water is no wall"));
		}
		helper.succeed();
	}

	/** Lava in either of the two blocks over the Hearth: the lava line, nothing spent. */
	@GameTest
	public void lavaOverTheHearthRefuses(GameTestHelper helper) {
		try (ChannelScene s = new ChannelScene(helper, 3)) {
			s.level.setBlockAndUpdate(s.hearth.above(), Blocks.LAVA.defaultBlockState());
			refused(helper, s, s.pressX(), "REFUSED", Cue.REFUSE);
			helper.assertValueEqual(s.ether(), 1600, Component.literal("nothing spent"));
			s.level.setBlockAndUpdate(s.hearth.above(), Blocks.AIR.defaultBlockState());
			s.level.setBlockAndUpdate(s.hearth.above(2), Blocks.LAVA.defaultBlockState());
			refused(helper, s, s.pressX(), "REFUSED", Cue.REFUSE);
			helper.assertValueEqual(s.ether(), 1600, Component.literal("nothing spent"));
		}
		helper.succeed();
	}

	/** A Hearth outside the world border: the border line, nothing spent. */
	@GameTest
	public void aHearthOutsideTheBorderRefuses(GameTestHelper helper) {
		try (ChannelScene s = new ChannelScene(helper, 3)) {
			WorldBorder border = s.level.getWorldBorder();
			double x = border.getCenterX();
			double z = border.getCenterZ();
			double size = border.getSize();
			try {
				border.setCenter(s.hearth.getX() + 300.5, s.hearth.getZ() + 0.5);
				border.setSize(20.0);
				refused(helper, s, s.pressX(), "REFUSED", Cue.REFUSE);
				helper.assertValueEqual(s.ether(), 1600, Component.literal("nothing spent"));
			} finally {
				border.setCenter(x, z);
				border.setSize(size);
			}
		}
		helper.succeed();
	}

	/** The combat hours silence К огню at the start (with the power's name, no Ether, no cooldown) and, once they end, it answers. */
	@GameTest
	public void combatHoursSilenceTheStart(GameTestHelper helper) {
		try (ChannelScene s = new ChannelScene(helper, 3)) {
			CombatClock.start(s.player);
			refused(helper, s, s.pressX(), "SILENCED", Cue.REFUSE);
			helper.assertValueEqual(s.ether(), 1600, Component.literal("nothing spent"));
			refused(helper, s, s.hold(), "SILENCED", Cue.REFUSE);
			CombatClock.clear(s.player);
			helper.assertValueEqual(steps(s.pressX()), List.of("hearth_path FIRED"), Component.literal("out of combat it starts"));
		}
		helper.succeed();
	}

	/** Not enough Ether: the usual line with the numbers, nothing spent, nothing started, whichever way the press came. */
	@GameTest
	public void notEnoughEtherRefuses(GameTestHelper helper) {
		try (ChannelScene s = new ChannelScene(helper, 3)) {
			ManaService.set(s.player, 700);
			refused(helper, s, s.pressX(), "NO_MANA", Cue.NOT_ENOUGH);
			refused(helper, s, s.hold(), "NO_MANA", Cue.NOT_ENOUGH);
			helper.assertValueEqual(s.ether(), 700, Component.literal("the Ether is as it was"));
		}
		helper.succeed();
	}

	// ----- Refusals at the completion

	/**
	 * The combat hours at the completion end the channel like an interrupt: the whole price back, no cooldown, the line of the
	 * silence, nowhere new; so does a hit on another player that starts the clock in the last tick.
	 */
	@GameTest
	public void combatHoursRefuseTheCompletion(GameTestHelper helper) {
		try (ChannelScene s = new ChannelScene(helper, 3)) {
			started(helper, s, s.pressX(), false);
			s.ticks(49);
			CombatClock.start(s.player);
			s.drain();
			s.ticks(1);
			gaveBack(helper, s, "combat at the end");
			helper.assertValueEqual(cues(s), List.of(Cue.HEARTH_CANCEL), Component.literal("the interrupt of the silence"));
			atStart(helper, s, "he stays");
		}
		helper.succeed();
	}

	/** What stands in the way is asked again at the completion: each of the Hearth's checks ends the channel with its line. */
	@GameTest
	public void theHearthChecksAreAskedAgainAtTheCompletion(GameTestHelper helper) {
		ServerLevel nether = helper.getLevel().getServer().getLevel(Level.NETHER);
		BlockPos far = new BlockPos(60, 100, -60);
		BlockState farBefore = nether.getBlockState(far);
		try (ChannelScene s = new ChannelScene(helper, 3)) {
			record Case(String what, Runnable spoil, Runnable mend) {
			}
			WorldBorder border = s.level.getWorldBorder();
			double bx = border.getCenterX();
			double bz = border.getCenterZ();
			double bsize = border.getSize();
			HearthData data = HearthData.get(s.server);
			GlobalPos home = data.point().orElseThrow();
			List<Case> cases = List.of(
				new Case("none", () -> data.clear(), () -> data.set(home, Grant.of(s.player))),
				new Case("missing", () -> s.level.setBlockAndUpdate(s.hearth, Blocks.AIR.defaultBlockState()),
					() -> s.level.setBlockAndUpdate(s.hearth, VeldarBlocks.LAST_HEARTH.defaultBlockState())),
				new Case("another world", () -> {
					nether.setBlockAndUpdate(far, VeldarBlocks.LAST_HEARTH.defaultBlockState());
					data.set(GlobalPos.of(Level.NETHER, far), Grant.of(s.player));
				}, () -> data.set(home, Grant.of(s.player))),
				new Case("stone", () -> s.level.setBlockAndUpdate(s.hearth.above(2), Blocks.STONE.defaultBlockState()),
					() -> s.level.setBlockAndUpdate(s.hearth.above(2), Blocks.AIR.defaultBlockState())),
				new Case("lava", () -> s.level.setBlockAndUpdate(s.hearth.above(), Blocks.LAVA.defaultBlockState()),
					() -> s.level.setBlockAndUpdate(s.hearth.above(), Blocks.AIR.defaultBlockState())),
				new Case("border", () -> {
					border.setCenter(s.hearth.getX() + 300.5, s.hearth.getZ() + 0.5);
					border.setSize(20.0);
				}, () -> {
					border.setCenter(bx, bz);
					border.setSize(bsize);
				}));
			try {
				for (Case c : cases) {
					started(helper, s, s.pressX(), false);
					s.ticks(49);
					c.spoil().run();
					s.drain();
					try {
						s.ticks(1);
						gaveBack(helper, s, c.what());
						helper.assertValueEqual(cues(s), List.of(Cue.HEARTH_CANCEL), Component.literal("the interrupt of " + c.what()));
						atStart(helper, s, c.what());
					} finally {
						c.mend().run();
					}
				}
			} finally {
				nether.setBlockAndUpdate(far, farBefore);
				border.setCenter(bx, bz);
				border.setSize(bsize);
			}
		}
		helper.succeed();
	}

	/** A stage the star no longer has at the end of the channel is a refusal of its own: the stage line, the price back. */
	@GameTest
	public void theStageIsAskedAgainAtTheCompletion(GameTestHelper helper) {
		try (ChannelScene s = new ChannelScene(helper, 3)) {
			started(helper, s, s.pressX(), false);
			s.ticks(49);
			helper.assertValueEqual(MasterService.setStage(s.server, ChannelScene.LODESTAR, 0), MasterRegistry.Change.CHANGED, Component.literal("the stage is taken"));
			helper.assertValueEqual(cues(s), List.of(Cue.ACK), Component.literal("the owner hears the stage change"));
			s.ticks(1);
			gaveBack(helper, s, "stage 0");
			helper.assertValueEqual(cues(s), List.of(Cue.HEARTH_CANCEL), Component.literal("the interrupt of the stage"));
		}
		helper.succeed();
	}

	/**
	 * A star issued to someone else while the channel ran is refused at the end like at the start:
	 * the refusal, the price back, no cooldown, nowhere new.
	 */
	@GameTest
	public void theAccessIsAskedAgainAtTheCompletion(GameTestHelper helper) {
		try (ChannelScene s = new ChannelScene(helper, 3)) {
			started(helper, s, s.pressX(), false);
			s.ticks(30);
			TestUtil.master(helper, "lodestar", TestUtil.player(), 1);
			cues(s);
			s.ticks(20);
			gaveBack(helper, s, "loss of access");
			helper.assertValueEqual(cues(s), List.of(Cue.HEARTH_CANCEL), Component.literal("the interrupt after losing access"));
			atStart(helper, s, "he stays");
		}
		helper.succeed();
	}

	/**
	 * One channel per player, whatever reaches start: a second start that skipped the dispatcher's gate (a power's apply called
	 * twice) ends the first one in silence and gives its price back, so the player has one channel and has paid once.
	 */
	@GameTest
	public void aSecondStartLeavesOneChannel(GameTestHelper helper) {
		try (ChannelScene s = new ChannelScene(helper, 3)) {
			PowerEffect effect = PowerEffects.get(HEARTH_PATH).orElseThrow();
			PowerContext ctx = PowerContext.of(s.player, s.star, Powers.grant(s.star, HEARTH_PATH).orElseThrow());
			helper.assertValueEqual(effect.apply(ctx).status(), EffectResult.Status.PENDING, Component.literal("the first start"));
			Channel first = s.channel();
			s.ticks(10);
			helper.assertValueEqual(effect.apply(ctx).status(), EffectResult.Status.PENDING, Component.literal("a second start"));
			helper.assertTrue(s.channel() != null && s.channel() != first, "a new channel stands in the place of the first");
			helper.assertValueEqual(s.channel().age(), 0, Component.literal("it starts from nothing"));
			helper.assertValueEqual(s.ether(), 200, Component.literal("the player has paid once: the first price came back, the second was taken"));
			helper.assertValueEqual(ManaStats.spentCenti(s.player.getUUID(), HEARTH_PATH), 1400L, Component.literal("one spend in the accounting"));
		}
		helper.succeed();
	}

	/**
	 * A channel an earlier entity of the player left behind (the way back from the End makes a new entity, the old one is gone)
	 * is given back to the new one the first time anything asks for it, and is not kept: the same UUID in another world stands
	 * in for the new entity here.
	 */
	@GameTest
	public void aChannelLeftByAnEarlierEntityIsGivenBackToTheNewOne(GameTestHelper helper) {
		try (ChannelScene s = new ChannelScene(helper, 3)) {
			ServerLevel nether = s.server.getLevel(Level.NETHER);
			FakePlayer next = FakePlayer.get(nether, s.player.getGameProfile());
			try {
				next.setAttached(dev.veldar.data.VeldarAttachments.MANA_GROWTH, new dev.veldar.data.ManaGrowth(true, false, false, false));
				ManaService.set(next, 100);
				started(helper, s, s.pressX(), false);
				helper.assertTrue(next != s.player && next.getUUID().equals(s.player.getUUID()), "the same player, another entity");
				helper.assertTrue(ChannelService.of(next) == null, "the new entity has no channel");
				helper.assertValueEqual(ManaService.centi(next), 1500, Component.literal("the price came back to the new entity"));
				helper.assertTrue(!ChannelService.snapshot().containsKey(s.player.getUUID()), "and the old channel is not kept");
				helper.assertValueEqual(s.ether(), 200, Component.literal("the old entity is left as it was"));
			} finally {
				ManaTestUtil.done(next);
			}
		}
		helper.succeed();
	}

	/**
	 * The service is not the star's alone: a behaviour of its own, three ticks long, runs through it with the same price, the
	 * same refund and the same cooldown at the completion, and may lengthen the channel while it runs (the hook of Поводырь).
	 */
	@GameTest
	public void aBehaviourOfItsOwnRunsThroughTheService(GameTestHelper helper) {
		try (ChannelScene s = new ChannelScene(helper, 3)) {
			List<String> calls = new ArrayList<>();
			ChannelBehaviour mine = new ChannelBehaviour() {
				@Override
				public int duration(PowerContext ctx) {
					return 3;
				}

				@Override
				public void started(Channel channel) {
					calls.add("started");
				}

				@Override
				public void tick(Channel channel) {
					calls.add("tick " + channel.age());
					if (channel.age() == 2 && channel.duration() == 3) channel.setDuration(5);
				}

				@Override
				public String recheck(Channel channel) {
					calls.add("recheck");
					return null;
				}

				@Override
				public boolean complete(Channel channel) {
					calls.add("complete");
					return true;
				}

				@Override
				public void arrived(Channel channel) {
					calls.add("arrived");
				}
			};
			PowerContext ctx = PowerContext.of(s.player, s.star, Powers.grant(s.star, HEARTH_PATH).orElseThrow());
			helper.assertValueEqual(ChannelService.start(ctx, mine).status(), EffectResult.Status.PENDING, Component.literal("started"));
			helper.assertValueEqual(s.ether(), 200, Component.literal("the price of the grant, at the start"));
			s.ticks(4);
			helper.assertTrue(s.channel() != null, "lengthened to 5 by its own hook: still running at 4");
			helper.assertValueEqual(s.cooldown(), 0, Component.literal("no cooldown yet"));
			s.ticks(1);
			helper.assertTrue(s.channel() == null, "over at 5");
			helper.assertValueEqual(calls, List.of("started", "tick 1", "tick 2", "tick 3", "tick 4", "tick 5", "recheck", "complete", "arrived"),
				Component.literal("the hooks in order"));
			helper.assertValueEqual(s.cooldown(), 0, Component.literal("no recast timer"));
			helper.assertValueEqual(s.ether(), 200, Component.literal("paid once"));
		}
		helper.succeed();
	}

	/** An effect that throws at the completion does not keep the price: it comes back, no cooldown starts, the channel is gone. */
	@GameTest
	public void aFailingCompletionGivesThePriceBack(GameTestHelper helper) {
		try (ChannelScene s = new ChannelScene(helper, 3)) {
			ChannelBehaviour failing = new ChannelBehaviour() {
				@Override
				public int duration(PowerContext ctx) {
					return 3;
				}

				@Override
				public String recheck(Channel channel) {
					return null;
				}

				@Override
				public boolean complete(Channel channel) {
					throw new IllegalStateException("a failing effect of a test");
				}
			};
			PowerContext ctx = PowerContext.of(s.player, s.star, Powers.grant(s.star, HEARTH_PATH).orElseThrow());
			ChannelService.start(ctx, failing);
			s.ticks(2);
			boolean threw = false;
			try {
				s.ticks(1);
			} catch (IllegalStateException expected) {
				threw = true;
			}
			helper.assertTrue(threw, "the failure is not swallowed");
			gaveBack(helper, s, "a failing effect");
		}
		helper.succeed();
	}

	// ----- Price and refund

	/** The flask cuts a refund at its top: the Ether filled meanwhile does not grow past the reserve. */
	@GameTest
	public void theFlaskCapsTheRefund(GameTestHelper helper) {
		try (ChannelScene s = new ChannelScene(helper, 0)) {
			s.pressX();
			s.ticks(5);
			ManaService.fill(s.player);
			s.pressX();
			helper.assertValueEqual(s.ether(), ManaService.maxCenti(s.player), Component.literal("the refund is capped by the current reserve"));
			helper.assertTrue(s.channel() == null, "cancelled");
		}
		helper.succeed();
	}

	/**
	 * The refund is what the start took, not the price of the moment it ends: with the price hook cutting the price in half at
	 * the start (4 Ether) and doubling it before the end (16), a second X and a hit both give back exactly the 4, and the
	 * accounting is clean. The hook goes back to neutral in the same step.
	 */
	@GameTest
	public void theRefundIsWhatWasChargedNotTheNewPrice(GameTestHelper helper) {
		try (ChannelScene s = new ChannelScene(helper, 3)) {
			ManaHooks.CostMultiplier before = ManaHooks.setCostMultiplier((player, grant) -> 0.5);
			try {
				for (boolean byHit : new boolean[] {false, true}) {
					ManaHooks.setCostMultiplier((player, grant) -> 0.5);
					helper.assertValueEqual(steps(s.pressX()), List.of("hearth_path FIRED"), Component.literal("started at the half price"));
					helper.assertValueEqual(s.channel().charged(), 700, Component.literal("it took 4 Ether"));
					helper.assertValueEqual(s.ether(), 900, Component.literal("and the flask shows it"));
					ManaHooks.setCostMultiplier((player, grant) -> 2.0);
					helper.assertValueEqual(ManaService.cost(s.channel().context()), ManaService.maxCenti(s.player) / 100, Component.literal("the doubled price is capped by the reserve"));
					if (byHit) {
						s.player.damageCooldownTime = 0;
						helper.assertTrue(s.player.hurtServer(s.level, s.level.damageSources().generic(), 1.0F), "the hit lands");
					} else {
						helper.assertValueEqual(steps(s.pressX()), List.of("hearth_path REFUSED"), Component.literal("a second X, whatever it would cost now"));
					}
					helper.assertTrue(s.channel() == null, "ended");
					helper.assertValueEqual(s.ether(), 1600, Component.literal((byHit ? "the hit" : "the second X") + " refunded the original price"));
					helper.assertValueEqual(s.cooldown(), 0, Component.literal("no cooldown"));
					helper.assertValueEqual(ManaStats.spentCenti(s.player.getUUID(), HEARTH_PATH), 0L, Component.literal("a refund is not a spend"));
				}
			} finally {
				ManaHooks.setCostMultiplier(before);
			}
		}
		helper.succeed();
	}

	/** A refund is not a spend: the accounting keeps what completed channels took and forgets what the cancelled ones gave back. */
	@GameTest
	public void theAccountingCountsOnlyWhatStays(GameTestHelper helper) {
		try (ChannelScene s = new ChannelScene(helper, 3)) {
			s.pressX();
			s.ticks(3);
			s.pressX();
			helper.assertValueEqual(ManaStats.spentCenti(s.player.getUUID(), HEARTH_PATH), 0L, Component.literal("a cancelled channel counts as nothing"));
			s.pressX();
			s.ticks(50);
			helper.assertValueEqual(ManaStats.spentCenti(s.player.getUUID(), HEARTH_PATH), 1400L, Component.literal("a completed one counts"));
			CooldownService.resetAll(s.player);
			ManaService.set(s.player, 1600);
			s.pressX();
			helper.assertValueEqual(ManaStats.spentCenti(s.player.getUUID(), HEARTH_PATH), 2800L, Component.literal("the next one adds"));
			s.pressX();
			helper.assertValueEqual(ManaStats.spentCenti(s.player.getUUID(), HEARTH_PATH), 1400L, Component.literal("and its cancel takes only its own back"));
		}
		helper.succeed();
	}

	// ----- /reload

	/**
	 * A reload of the power files in the middle of a channel changes nothing for it: it finishes in the tick it would have,
	 * with the table that is published now, and nothing throws. A table that no longer gives the star the power ends it with the
	 * price back and no word.
	 */
	@GameTest
	public void aReloadInTheMiddleOfAChannel(GameTestHelper helper) {
		try (ChannelScene s = new ChannelScene(helper, 3)) {
			s.pressX();
			s.ticks(20);
			long revision = PowerTables.server().revision();
			PowerTableLoader.reloadFrom(s.server.getResourceManager(), s.server.registryAccess());
			helper.assertTrue(PowerTables.server().revision() > revision, "a new table is published");
			s.ticks(29);
			helper.assertTrue(s.channel() != null, "still running at 49");
			s.ticks(1);
			helper.assertTrue(s.channel() == null, "done");
			atArrival(helper, s, "carried");
			helper.assertValueEqual(s.cooldown(), 0, Component.literal("no recast timer"));
		}
		try (ChannelScene s = new ChannelScene(helper, 3)) {
			s.pressX();
			s.ticks(20);
			s.drain();
			TestUtil.withTable(table -> TestUtil.withMasterGrants(table, "lodestar", grants -> grants.stream()
				.filter(g -> !g.power().equals(HEARTH_PATH)).toList()), () -> {
				s.ticks(30);
				gaveBack(helper, s, "the power taken away");
				helper.assertValueEqual(cues(s), List.of(), Component.literal("without a word"));
				atStart(helper, s, "nowhere new");
			});
		}
		// The numbers are the table's: a shorter duration changes the next channel, not the one that runs
		try (ChannelScene s = new ChannelScene(helper, 3)) {
			s.pressX();
			s.ticks(5);
			TestUtil.withTable(table -> TestUtil.withParams(table, "hearth_path", Map.of("duration", 10F)), () -> {
				s.ticks(10);
				helper.assertTrue(s.channel() != null, "the running channel keeps its own length");
				ChannelService.end(s.player, ChannelService.Reason.GONE, false);
				s.pressX();
				helper.assertValueEqual(s.channel().duration(), 10, Component.literal("the next one is as long as the table says"));
			});
		}
		helper.succeed();
	}

	// ----- What is shown

	/**
	 * The light column stands at the Hearth only from the tenth tick, every fourth tick after that, and not at the tick of the
	 * arrival; the ring is the traveller's alone and the column is seen by everyone near the Hearth. The counter of passes is
	 * read, and the packets: nobody but the traveller sees the ring (dust of size 1.2), the observer sees the column (size 1.6, in
	 * the star's amethyst, from the foot of the Hearth up 12 blocks) from the tenth tick and not before.
	 */
	@GameTest
	public void theColumnStandsFromTheTenthTick(GameTestHelper helper) {
		try (ChannelScene s = new ChannelScene(helper, 3)) {
			TestUtil.Connected watcher = s.observer(3.5, 1, 3.5);
			s.pressX();
			s.drain();
			watcher.sent();
			List<ClientboundLevelParticlesPacket> seenByWatcher = new ArrayList<>();
			List<ClientboundLevelParticlesPacket> seenByTraveller = new ArrayList<>();
			for (int tick = 1; tick <= 9; tick++) {
				s.ticks(1);
				seenByWatcher.addAll(ChannelScene.particles(watcher.sent()));
				seenByTraveller.addAll(ChannelScene.particles(s.drain()));
				helper.assertValueEqual(s.channel().columnPasses(), 0, Component.literal("no column at tick " + tick));
			}
			helper.assertTrue(seenByWatcher.isEmpty(), "the observer sees nothing of the ring or the sparks: " + seenByWatcher.size());
			helper.assertTrue(seenByTraveller.stream().anyMatch(p -> dust(p, 1.2F)), "the traveller sees his ring");
			helper.assertTrue(seenByTraveller.stream().noneMatch(p -> dust(p, 1.6F)), "and no column yet");
			s.ticks(1);
			helper.assertValueEqual(s.channel().columnPasses(), 1, Component.literal("the column at tick 10"));
			List<ClientboundLevelParticlesPacket> column = ChannelScene.particles(watcher.sent());
			helper.assertTrue(column.stream().anyMatch(p -> dust(p, 1.6F)), "the observer sees the column");
			helper.assertTrue(column.stream().allMatch(p -> p.particle() instanceof Mote d && d.shape() == Mote.Shape.FACET && d.scale() == 1.6F
				|| p.particle().equals(Mote.GLINT)), "and nothing of the ring: " + column.stream().map(p -> p.particle().toString()).distinct().toList());
			double top = column.stream().filter(p -> dust(p, 1.6F)).mapToDouble(ClientboundLevelParticlesPacket::y).max().orElse(0);
			double bottom = column.stream().filter(p -> dust(p, 1.6F)).mapToDouble(ClientboundLevelParticlesPacket::y).min().orElse(0);
			helper.assertTrue(Math.abs(bottom - (s.hearth.getY() + 1.0)) < 1.0E-6, "it rises from the top of the Hearth: " + bottom);
			helper.assertTrue(Math.abs(top - (s.hearth.getY() + 12.0)) < 1.0E-6, "12 blocks of it: " + top);
			helper.assertTrue(column.stream().allMatch(p -> Math.abs(p.x() - (s.hearth.getX() + 0.5)) < 1.0E-6 && Math.abs(p.z() - (s.hearth.getZ() + 0.5)) < 1.0E-6),
				"over the middle of the Hearth");
			helper.assertTrue(column.stream().filter(p -> dust(p, 1.6F)).allMatch(p -> ((Mote) p.particle()).rgb() == AMETHYST_RGB),
				"in the amethyst of the star");
			s.ticks(3);
			helper.assertValueEqual(s.channel().columnPasses(), 1, Component.literal("not drawn again before the fourth tick"));
			s.ticks(1);
			helper.assertValueEqual(s.channel().columnPasses(), 2, Component.literal("every fourth tick"));
			s.ticks(32);
			helper.assertValueEqual(s.channel().columnPasses(), 10, Component.literal("ten, the last at tick 46"));
			s.ticks(3);
			helper.assertValueEqual(s.channel().columnPasses(), 10, Component.literal("tick 49"));
			s.ticks(1);
			helper.assertTrue(s.channel() == null, "arrived");
			// The burst of the arrival is seen from both ends by the observer, and the traveller has seen no column dust of his own
			helper.assertTrue(ChannelScene.particles(watcher.sent()).stream().noneMatch(p -> dust(p, 1.2F)), "the ring never reached the observer");
		}
		helper.succeed();
	}

	@GameTest
	public void approachModelWaitsForTheLastColumn(GameTestHelper helper) {
		try (ChannelScene s = new ChannelScene(helper, 3)) {
			var observer = s.observer(3.5, 1, 3.5);
			var other = observer.player();
			// Use a trusted copy solely to exercise two concurrent senders of the same column.
			MasterService.allow(s.server, ChannelScene.LODESTAR, other.nameAndId());
			other.setItemSlot(EquipmentSlot.MAINHAND, s.star.copy());
			ManaService.set(other, 1000);
			CombatClock.clear(other);
			s.pressX();
			s.ticks(9);
			helper.assertFalse(s.level.getBlockState(s.hearth).getValue(HearthBlock.APPROACHING), "model waits for the column");
			s.ticks(1);
			helper.assertTrue(s.level.getBlockState(s.hearth).getValue(HearthBlock.APPROACHING), "same tick as the first column");
			helper.assertValueEqual(ChannelScene.sounds(observer.sent(), "veldar:hearth.approach").size(), 1, Component.literal("one crackle on activation"));
			KeyPressHandler.handle(other, PowerKey.X);
			for (int tick = 0; tick < 10; tick++) ChannelService.tick(other);
			helper.assertTrue(ChannelService.of(other) != null && ChannelService.of(other).columnPasses() > 0, "second column is live");
			helper.assertTrue(ChannelScene.sounds(observer.sent(), "veldar:hearth.approach").isEmpty(), "second column does not restart the crackle");
			ChannelService.end(s.player, ChannelService.Reason.CANCEL, false);
			ChannelService.tick(other);
			helper.assertTrue(s.level.getBlockState(s.hearth).getValue(HearthBlock.APPROACHING), "first cancellation keeps the second column lit");
			for (int tick = 11; tick < 50; tick++) ChannelService.tick(other);
			helper.assertFalse(s.level.getBlockState(s.hearth).getValue(HearthBlock.APPROACHING), "last arrival restores the idle model");
			helper.assertTrue(other.position().distanceToSqr(s.arrival) < 1.0E-6, "second traveller arrives normally");
		}
		helper.succeed();
	}

	private static boolean dust(ClientboundLevelParticlesPacket packet, float scale) {
		return packet.particle() instanceof Mote d && d.shape() == Mote.Shape.FACET && d.scale() == scale;
	}

	/**
	 * The traveller's ring and sparks and the rising sound are his alone: the sparks grow with every second (1, then 3, then 5
	 * at the feet), the Hearth's charge sounds at the start and at 20 and 40 ticks with a pitch higher each time, and the
	 * observer hears none of it.
	 */
	@GameTest
	public void theRingAndTheRisingSoundAreTheTravellersOwn(GameTestHelper helper) {
		try (ChannelScene s = new ChannelScene(helper, 3)) {
			TestUtil.Connected watcher = s.observer(3.5, 1, 3.5);
			s.pressX();
			s.ticks(49);
			List<Object> mine = s.drain();
			List<Object> theirs = watcher.sent();
			List<ClientboundSoundPacket> rising = ChannelScene.sounds(mine, "veldar:hearth.charge");
			helper.assertValueEqual(rising.size(), 3, Component.literal("a sound at the start and every second after"));
			helper.assertTrue(rising.get(0).getPitch() < rising.get(1).getPitch() && rising.get(1).getPitch() < rising.get(2).getPitch(),
				"the pitch rises: " + rising.stream().map(ClientboundSoundPacket::getPitch).toList());
			helper.assertTrue(ChannelScene.sounds(theirs, "veldar:hearth.charge").isEmpty(), "the observer hears none of it");
			List<Integer> sparks = ChannelScene.particles(mine).stream().filter(p -> p.particle().equals(Mote.GLINT) && Math.abs(p.xDist() - 0.45F) < 1.0E-4)
				.map(ClientboundLevelParticlesPacket::count).toList();
			helper.assertTrue(sparks.size() >= 10, "sparks every fourth tick: " + sparks);
			helper.assertValueEqual(sparks.getFirst(), 1, Component.literal("one at first"));
			helper.assertValueEqual(sparks.getLast(), 5, Component.literal("five in the third second"));
			helper.assertTrue(sparks.stream().distinct().toList().equals(List.of(1, 3, 5)), "more with every second: " + sparks);
			helper.assertTrue(ChannelScene.particles(theirs).stream().noneMatch(p -> p.particle().equals(Mote.GLINT) && Math.abs(p.xDist() - 0.45F) < 1.0E-4),
				"the sparks at his feet are his alone");
			s.ticks(1);
		}
		helper.succeed();
	}

	/**
	 * The arrival is seen and heard at both ends: the observer near the Hearth gets an amethyst flash where the traveller left
	 * and one where he arrives, the arrival note at the Hearth, and the traveller hears the click too.
	 */
	@GameTest
	public void theArrivalFlashesAtBothEnds(GameTestHelper helper) {
		try (ChannelScene s = new ChannelScene(helper, 3)) {
			TestUtil.Connected watcher = s.observer(3.5, 1, 3.5);
			s.pressX();
			s.ticks(49);
			s.drain();
			watcher.sent();
			s.ticks(1);
			List<Object> heardByWatcher = watcher.sent();
			List<ClientboundLevelParticlesPacket> flashes = ChannelScene.particles(heardByWatcher).stream()
				.filter(p -> p.particle() instanceof Mote o && o.shape() == Mote.Shape.SEAL).toList();
			helper.assertValueEqual(flashes.size(), 2, Component.literal("a flash at each end"));
			helper.assertTrue(flashes.stream().anyMatch(p -> Math.abs(p.x() - s.start.x) < 1.0E-6 && Math.abs(p.z() - s.start.z) < 1.0E-6), "where he left");
			helper.assertTrue(flashes.stream().anyMatch(p -> Math.abs(p.x() - s.arrival.x) < 1.0E-6 && Math.abs(p.z() - s.arrival.z) < 1.0E-6), "where he arrives");
			helper.assertTrue(flashes.stream().allMatch(p -> ((Mote) p.particle()).rgb() == AMETHYST_RGB), "in the amethyst");
			helper.assertValueEqual(ChannelScene.sounds(heardByWatcher, "veldar:hearth.arrive").size(), 1, Component.literal("the observer hears the arrival"));
			helper.assertValueEqual(ChannelScene.sounds(heardByWatcher, "veldar:hearth.depart").size(), 1, Component.literal("the observer hears the departure"));
			List<Object> mine = s.drain();
			helper.assertValueEqual(ChannelScene.sounds(mine, "veldar:hearth.arrive").size(), 1, Component.literal("the traveller hears the click at the Hearth"));
			helper.assertValueEqual(CueLog.heard(s.player), List.of(), Component.literal("and no cue"));
		}
		helper.succeed();
	}

	// ----- The dispatcher

	/**
	 * PENDING is a press that counts as fired and starts no cooldown; the effect that answered it took its price itself, so the
	 * dispatcher takes nothing: a stand-in effect on Заслон answers PENDING and nothing is spent or started.
	 */
	@GameTest
	public void pendingIsFiredWithoutCooldownOrSpend(GameTestHelper helper) {
		Identifier bulwark = TestUtil.id("bulwark");
		PowerEffect pending = new PowerEffect() {
			@Override
			public EffectResult apply(PowerContext ctx) {
				return EffectResult.pending();
			}
		};
		PowerEffect previous = PowerEffects.register(bulwark, pending);
		try {
			TestUtil.withMasters(helper, () -> {
				FakePlayer p = TestUtil.fakePlayer(helper, GameType.SURVIVAL);
				try {
					p.setItemSlot(EquipmentSlot.CHEST, TestUtil.master(helper, "iron_heart", p.nameAndId(), 2));
					int before = ManaService.centi(p);
					DispatchReport report = KeyPressHandler.handle(p, PowerKey.Z);
					helper.assertValueEqual(steps(report), List.of("bulwark FIRED"), Component.literal("the press counts as fired"));
					helper.assertTrue(CooldownService.ready(p, bulwark), "no cooldown");
					helper.assertValueEqual(ManaService.centi(p), before, Component.literal("and the dispatcher took nothing"));
				} finally {
					ManaTestUtil.done(p);
				}
			}, "iron_heart");
		} finally {
			PowerEffects.register(bulwark, previous);
		}
		helper.assertTrue(PowerEffects.get(bulwark).orElseThrow() == previous, "the previous effect is restored");
		helper.succeed();
	}

	/** The star's effect is real code and its numbers are the file's params. */
	@GameTest
	public void theNumbersAreTheFilesParams(GameTestHelper helper) {
		helper.assertTrue(PowerEffects.hasCodeEffect(HEARTH_PATH), "К огню has its own effect");
		PowerDef def = Powers.def(HEARTH_PATH).orElseThrow();
		helper.assertValueEqual(def.params(), Map.of("duration", 50F, "column_at", 10F, "column_height", 12F), Component.literal("the params"));
		helper.assertTrue(def.silentInCombat(), "silent in combat");
		helper.assertTrue(HearthPath.COLUMN_PERIOD > 0, "the column is drawn again");
		helper.succeed();
	}
}
