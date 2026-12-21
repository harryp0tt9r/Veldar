package dev.veldar.test;

import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.function.ToLongFunction;
import java.util.stream.Collectors;

import net.minecraft.core.BlockPos;
import net.minecraft.core.GlobalPos;
import net.minecraft.core.HolderSet;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ClientboundSoundPacket;
import net.minecraft.network.protocol.game.ClientboundSystemChatPacket;
import net.minecraft.network.protocol.game.ServerboundPlayerLoadedPacket;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.animal.wolf.Wolf;
import net.minecraft.world.entity.monster.zombie.Zombie;
import net.minecraft.world.entity.projectile.arrow.Arrow;
import net.minecraft.world.entity.projectile.throwableitemprojectile.ThrownSplashPotion;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.alchemy.PotionContents;
import net.minecraft.world.item.alchemy.Potions;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.Vec3;

import net.fabricmc.fabric.api.entity.FakePlayer;
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.gametest.v1.GameTest;

import dev.veldar.artifact.Grant;
import dev.veldar.combat.Bulwark;
import dev.veldar.combat.CanAffect;
import dev.veldar.combat.CombatClock;
import dev.veldar.cooldown.CooldownService;
import dev.veldar.data.HearthData;
import dev.veldar.item.VeldarTags;
import dev.veldar.mana.ManaRules;
import dev.veldar.mana.ManaService;
import dev.veldar.mana.ManaStats;
import dev.veldar.net.ManaPayload;
import dev.veldar.power.DispatchReport;
import dev.veldar.power.EffectResult;
import dev.veldar.power.KeyPressHandler;
import dev.veldar.power.Notice;
import dev.veldar.power.PowerContext;
import dev.veldar.power.PowerDispatcher;
import dev.veldar.power.PowerEffect;
import dev.veldar.power.PowerEffects;
import dev.veldar.power.PowerKey;
import dev.veldar.power.Powers;
import dev.veldar.power.table.PowerRules;
import dev.veldar.power.table.PowerTable;
import dev.veldar.sign.SignIds;
import dev.veldar.sign.SignService;
import dev.veldar.text.Cues.Cue;

/**
 * The combat clock, PvP and CanAffect (0.2.3). The clock starts only for the player who hits another player (melee, an
 * own arrow, a thrown potion, a kill) and runs combat_ticks; it survives a relog, is pruned, is cleared when the server
 * stops and follows the rules of the table. The dispatcher refuses a silent power in combat without a cooldown and
 * without Ether and keeps walking past it; the Hearth does not triple the Ether in combat and the client is told when
 * the rate changes. CanAffect says who an offensive power may touch. Damage tests use real survival players of the
 * player list (a FakePlayer cannot be damaged), the pvp game rule on, and a clock the test moves by hand; the clock is
 * global, so a test takes it and gives it back inside one synchronous step.
 */
public class CombatGameTest {
	private static final Identifier LEAP = TestUtil.id("leap");
	private static final Identifier HEARTH_PATH = TestUtil.id("hearth_path");
	private static final Identifier BULWARK = TestUtil.id("bulwark");
	private static final Identifier PATROL = TestUtil.id("patrol");
	private static final Identifier WICKET = TestUtil.id("wicket");

	// A press told by sound alone: exactly these cues were asked for, no action bar line, no chat
	private static void assertCues(GameTestHelper helper, DispatchReport report, String what, Cue... cues) {
		helper.assertValueEqual(report.cues(), List.of(cues), Component.literal(what + ": cues"));
		helper.assertValueEqual(report.line(), "", Component.literal(what + ": no line"));
		helper.assertTrue(report.chat().isEmpty(), what + ": no chat");
	}

	/** The combat clock on a clock the test moves by hand; the store put back after. */
	private static final class Clock implements AutoCloseable {
		long now = 100_000;
		private final ToLongFunction<MinecraftServer> previous;
		private final Map<UUID, Long> saved;

		Clock() {
			saved = CombatClock.snapshot();
			previous = CombatClock.setClock(server -> now);
		}

		void advance(long ticks) {
			now += ticks;
		}

		@Override
		public void close() {
			CombatClock.setClock(previous);
			CombatClock.restore(saved);
		}
	}

	/**
	 * Two real players of the player list in survival, two blocks apart, with the pvp rule on and a clock in hand: the
	 * first holds a diamond sword. Everything is put back and both leave in close.
	 */
	private static final class Duel implements AutoCloseable {
		final Clock clock = new Clock();
		final TestUtil.Connected attacker;
		final TestUtil.Connected victim;
		private final MinecraftServer server;
		private final boolean pvp;

		Duel(GameTestHelper helper) {
			server = helper.getLevel().getServer();
			pvp = server.getGameRules().get(GameRules.PVP);
			server.getGameRules().set(GameRules.PVP, true, server);
			attacker = TestUtil.connect(helper);
			victim = TestUtil.connect(helper);
			for (ServerPlayer player : List.of(attacker.player(), victim.player())) {
				player.setGameMode(GameType.SURVIVAL);
				// A joined player takes no damage until its client reports the world loaded
				player.connection.handleAcceptPlayerLoad(new ServerboundPlayerLoadedPacket());
			}
			Vec3 at = helper.absoluteVec(new Vec3(2.5, 1, 4.5));
			victim.player().snapTo(at.x, at.y, at.z);
			attacker.player().setItemSlot(EquipmentSlot.MAINHAND, new ItemStack(Items.DIAMOND_SWORD));
		}

		ServerPlayer a() {
			return attacker.player();
		}

		ServerPlayer v() {
			return victim.player();
		}

		@Override
		public void close() {
			attacker.leave();
			victim.leave();
			server.getGameRules().set(GameRules.PVP, pvp, server);
			clock.close();
		}
	}

	private static void assertHurt(GameTestHelper helper, LivingEntity entity, String what) {
		helper.assertTrue(entity.getHealth() < entity.getMaxHealth(), what + ": health " + entity.getHealth());
	}


	// ----- The clock starts

	// A blow of the sword starts the attacker's clock for the whole length, and only his: the victim's stays off
	@GameTest
	public void meleeStartsTheAttackersClock(GameTestHelper helper) {
		try (Duel duel = new Duel(helper)) {
			helper.assertFalse(CombatClock.inCombat(duel.a()), "nobody in combat before");
			duel.a().attack(duel.v());
			assertHurt(helper, duel.v(), "the victim was struck");
			helper.assertTrue(CombatClock.inCombat(duel.a()), "the attacker is in combat");
			helper.assertValueEqual(CombatClock.remaining(duel.a()), 200, Component.literal("the whole length"));
			helper.assertFalse(CombatClock.inCombat(duel.v()), "the victim is not");
			helper.assertValueEqual(CombatClock.remaining(duel.v()), 0, Component.literal("the victim's remaining"));
		}
		helper.succeed();
	}

	// The attacker's own arrow, flown tick by tick the way the world flies it, starts the shooter's clock
	@GameTest
	public void ownArrowStartsTheShootersClock(GameTestHelper helper) {
		try (Duel duel = new Duel(helper)) {
			ServerLevel level = helper.getLevel();
			Arrow arrow = new Arrow(level, duel.a(), new ItemStack(Items.ARROW), new ItemStack(Items.BOW));
			try {
				Vec3 way = duel.v().getEyePosition().subtract(arrow.position());
				arrow.shoot(way.x, way.y, way.z, 3.0F, 0.0F);
				level.addFreshEntity(arrow);
				for (int i = 0; i < 20 && duel.v().getHealth() >= duel.v().getMaxHealth(); i++) arrow.tick();
				assertHurt(helper, duel.v(), "the arrow struck");
			} finally {
				arrow.discard();
			}
			helper.assertValueEqual(CombatClock.remaining(duel.a()), 200, Component.literal("the shooter's clock"));
			helper.assertFalse(CombatClock.inCombat(duel.v()), "the victim is not in combat");
		}
		helper.succeed();
	}

	// A thrown splash potion of harming: the damage names the thrower as its entity, so his clock starts, not the victim's
	@GameTest
	public void thrownPotionStartsTheThrowersClock(GameTestHelper helper) {
		try (Duel duel = new Duel(helper)) {
			ServerLevel level = helper.getLevel();
			// Far enough that the splash does not reach the thrower himself
			Vec3 far = helper.absoluteVec(new Vec3(12.5, 1, 2.5));
			duel.v().snapTo(far.x, far.y, far.z);
			ItemStack stack = PotionContents.createItemStack(Items.SPLASH_POTION, Potions.HARMING);
			ThrownSplashPotion potion = new ThrownSplashPotion(level, duel.a(), stack);
			potion.snapTo(far.x, far.y, far.z);
			potion.onHitAsPotion(level, stack, new EntityHitResult(duel.v()));
			assertHurt(helper, duel.v(), "the potion struck");
			helper.assertValueEqual(CombatClock.remaining(duel.a()), 200, Component.literal("the thrower's clock"));
			helper.assertFalse(CombatClock.inCombat(duel.v()), "the victim is not in combat");
		}
		helper.succeed();
	}

	// The killing blow fires no damage event (Fabric's AFTER_DAMAGE skips it): the kill event starts the clock
	@GameTest
	public void killingAPlayerStartsTheClock(GameTestHelper helper) {
		try (Duel duel = new Duel(helper)) {
			duel.v().setHealth(0.1F);
			duel.a().attack(duel.v());
			helper.assertTrue(duel.v().isDeadOrDying(), "the victim died");
			helper.assertValueEqual(CombatClock.remaining(duel.a()), 200, Component.literal("the killer's clock"));
			helper.assertFalse(CombatClock.inCombat(duel.v()), "the dead victim is not in combat");
		}
		helper.succeed();
	}

	// A second blow starts the clock over for the whole length
	@GameTest
	public void secondHitRestartsTheClock(GameTestHelper helper) {
		try (Duel duel = new Duel(helper)) {
			duel.a().attack(duel.v());
			float afterFirst = duel.v().getHealth();
			duel.clock.advance(150);
			helper.assertValueEqual(CombatClock.remaining(duel.a()), 50, Component.literal("fifty ticks left"));
			duel.v().damageCooldownTime = 0;
			duel.a().attack(duel.v());
			helper.assertTrue(duel.v().getHealth() < afterFirst, "the second blow struck");
			helper.assertValueEqual(CombatClock.remaining(duel.a()), 200, Component.literal("started over"));
		}
		helper.succeed();
	}

	// ----- The clock does not start

	// A pet's hit, a mob's hit, self-damage, an own arrow into oneself and thorns start nobody's clock; the hit on a mob neither
	@GameTest
	public void otherDamageStartsNothing(GameTestHelper helper) {
		try (Duel duel = new Duel(helper)) {
			ServerLevel level = helper.getLevel();
			ServerPlayer a = duel.a();
			ServerPlayer v = duel.v();
			Wolf wolf = EntityTypes.WOLF.create(level, EntitySpawnReason.COMMAND);
			Zombie zombie = EntityTypes.ZOMBIE.create(level, EntitySpawnReason.COMMAND);
			Arrow arrow = new Arrow(level, a, new ItemStack(Items.ARROW), new ItemStack(Items.BOW));
			try {
				// The attacker's tamed wolf bites the victim: the wolf is the damage's entity
				wolf.tame(a);
				helper.assertTrue(v.hurtServer(level, level.damageSources().mobAttack(wolf), 3.0F), "the wolf's bite landed");
				assertNobodyInCombat(helper, duel, "a pet's hit");
				// A mob
				v.damageCooldownTime = 0;
				helper.assertTrue(v.hurtServer(level, level.damageSources().mobAttack(zombie), 3.0F), "the zombie's blow landed");
				assertNobodyInCombat(helper, duel, "a mob's hit");
				// Self-damage, by hand and by an own arrow
				helper.assertTrue(a.hurtServer(level, level.damageSources().playerAttack(a), 2.0F), "self damage landed");
				a.damageCooldownTime = 0;
				helper.assertTrue(a.hurtServer(level, level.damageSources().arrow(arrow, a), 2.0F), "the own arrow landed");
				assertNobodyInCombat(helper, duel, "self damage");
				// Thorns: the victim's reflection, with the victim as the damage's entity
				a.damageCooldownTime = 0;
				helper.assertTrue(a.hurtServer(level, level.damageSources().thorns(v), 2.0F), "thorns landed");
				assertNobodyInCombat(helper, duel, "thorns");
				// A blow at a mob
				zombie.snapTo(a.getX(), a.getY(), a.getZ() + 1.0);
				level.addFreshEntity(zombie);
				a.attack(zombie);
				assertHurt(helper, zombie, "the zombie was struck");
				assertNobodyInCombat(helper, duel, "a blow at a mob");
			} finally {
				zombie.discard();
				wolf.discard();
				arrow.discard();
			}
		}
		helper.succeed();
	}

	private static void assertNobodyInCombat(GameTestHelper helper, Duel duel, String what) {
		helper.assertFalse(CombatClock.inCombat(duel.a()), what + ": the attacker's clock");
		helper.assertFalse(CombatClock.inCombat(duel.v()), what + ": the victim's clock");
	}

	// With pvp off the blow is refused before any damage event exists: no damage, no clock
	@GameTest
	public void pvpOffStartsNothing(GameTestHelper helper) {
		try (Duel duel = new Duel(helper)) {
			MinecraftServer server = helper.getLevel().getServer();
			// The rule goes back with the duel
			server.getGameRules().set(GameRules.PVP, false, server);
			duel.a().attack(duel.v());
			helper.assertValueEqual(duel.v().getHealth(), duel.v().getMaxHealth(), Component.literal("no damage with pvp off"));
			helper.assertFalse(CombatClock.inCombat(duel.a()), "no clock");
			server.getGameRules().set(GameRules.PVP, true, server);
			duel.a().attack(duel.v());
			assertHurt(helper, duel.v(), "control: with pvp on the same blow strikes");
			helper.assertTrue(CombatClock.inCombat(duel.a()), "and starts the clock");
		}
		helper.succeed();
	}

	// The router itself: damage must be above 0, the damage's entity another player; the event is called as Fabric calls it
	@GameTest
	public void routerRules(GameTestHelper helper) {
		try (Duel duel = new Duel(helper)) {
			ServerLevel level = helper.getLevel();
			DamageSource blow = level.damageSources().playerAttack(duel.a());
			ServerLivingEntityEvents.AFTER_DAMAGE.invoker().afterDamage(duel.v(), blow, 0.0F, 0.0F, false);
			helper.assertFalse(CombatClock.inCombat(duel.a()), "a blow of 0 struck nothing");
			ServerLivingEntityEvents.AFTER_DAMAGE.invoker().afterDamage(duel.v(), blow, 4.0F, 0.0F, true);
			helper.assertTrue(CombatClock.inCombat(duel.a()), "a blow a shield stopped still struck the player");
			CombatClock.clear(duel.a());
			ServerLivingEntityEvents.AFTER_DAMAGE.invoker().afterDamage(duel.a(), blow, 4.0F, 4.0F, false);
			helper.assertFalse(CombatClock.inCombat(duel.a()), "one's own blow on oneself");
			ServerLivingEntityEvents.AFTER_DAMAGE.invoker().afterDamage(duel.v(), level.damageSources().generic(), 4.0F, 4.0F, false);
			helper.assertTrue(CombatClock.snapshot().isEmpty(), "a source with no entity: " + CombatClock.snapshot());
		}
		helper.succeed();
	}

	// ----- The clock itself

	// Exactly combat_ticks: 199 ticks later one is left, at 200 the clock is over
	@GameTest
	public void endsAfterExactlyCombatTicks(GameTestHelper helper) {
		try (Clock clock = new Clock()) {
			FakePlayer p = TestUtil.fakePlayer(helper, GameType.SURVIVAL);
			helper.assertValueEqual(CombatClock.start(p), 200, Component.literal("the length"));
			clock.advance(199);
			helper.assertTrue(CombatClock.inCombat(p), "199 ticks: still in combat");
			helper.assertValueEqual(CombatClock.remaining(p), 1, Component.literal("one tick left"));
			clock.advance(1);
			helper.assertFalse(CombatClock.inCombat(p), "200 ticks: over");
			helper.assertValueEqual(CombatClock.remaining(p), 0, Component.literal("nothing left"));
		}
		helper.succeed();
	}

	// The clock is the player's UUID in server memory: a new entity of the same player (a relog) is still in combat, with the time left
	@GameTest
	public void survivesARelog(GameTestHelper helper) {
		try (Clock clock = new Clock()) {
			TestUtil.Connected first = TestUtil.connect(helper);
			TestUtil.Connected second = null;
			try {
				CombatClock.start(first.player());
				clock.advance(60);
				second = ManaTestUtil.relog(helper, first);
				helper.assertTrue(second.player() != first.player(), "a new entity");
				helper.assertTrue(second.player().getUUID().equals(first.player().getUUID()), "the same player");
				helper.assertTrue(CombatClock.inCombat(second.player()), "still in combat after the relog");
				helper.assertValueEqual(CombatClock.remaining(second.player()), 140, Component.literal("the time that was left"));
				clock.advance(140);
				helper.assertFalse(CombatClock.inCombat(second.player()), "and over when it ends");
			} finally {
				(second != null ? second : first).leave();
			}
		}
		helper.succeed();
	}

	// The server stops: nothing of the run survives into the next
	@GameTest
	public void clearedWhenTheServerStops(GameTestHelper helper) {
		try (Clock clock = new Clock()) {
			FakePlayer p = TestUtil.fakePlayer(helper, GameType.SURVIVAL);
			CombatClock.start(p);
			helper.assertTrue(CombatClock.inCombat(p), "in combat");
			CombatClock.onServerStopped(helper.getLevel().getServer());
			helper.assertFalse(CombatClock.inCombat(p), "not after the stop");
			helper.assertTrue(CombatClock.snapshot().isEmpty(), "the store is empty: " + CombatClock.snapshot());
		}
		helper.succeed();
	}

	// A hit at a tick in the future (the tick counter starts over in a reopened world) counts as long past; expired clocks leave the store
	@GameTest
	public void futureAndExpiredClocksAreDropped(GameTestHelper helper) {
		try (Clock clock = new Clock()) {
			FakePlayer future = TestUtil.fakePlayer(helper, GameType.SURVIVAL);
			FakePlayer expired = TestUtil.fakePlayer(helper, GameType.SURVIVAL);
			FakePlayer fresh = TestUtil.fakePlayer(helper, GameType.SURVIVAL);
			CombatClock.startAt(future, clock.now + 1_000);
			helper.assertFalse(CombatClock.inCombat(future), "a time in the future is long past");
			helper.assertValueEqual(CombatClock.remaining(future), 0, Component.literal("nothing left of the future"));
			CombatClock.start(expired);
			clock.advance(300);
			helper.assertFalse(CombatClock.inCombat(expired), "expired");
			helper.assertTrue(CombatClock.snapshot().containsKey(expired.getUUID()), "still in the store until something prunes it");
			CombatClock.start(fresh);
			Set<UUID> kept = CombatClock.snapshot().keySet();
			helper.assertTrue(kept.equals(Set.of(fresh.getUUID())), "a new hit pruned the future and the expired: " + kept);
		}
		helper.succeed();
	}

	// A player leaving prunes the expired clocks too, and keeps the running ones; no hit comes between, so only the leave can do it
	@GameTest
	public void leavingPrunes(GameTestHelper helper) {
		try (Clock clock = new Clock()) {
			FakePlayer expired = TestUtil.fakePlayer(helper, GameType.SURVIVAL);
			TestUtil.Connected running = TestUtil.connect(helper);
			TestUtil.Connected gone = TestUtil.connect(helper);
			CombatClock.start(expired);
			clock.advance(100);
			// These hits come while the first clock still runs, so they prune nothing
			CombatClock.start(running.player());
			CombatClock.start(gone.player());
			clock.advance(150);
			helper.assertFalse(CombatClock.inCombat(expired), "250 ticks old: expired");
			helper.assertTrue(CombatClock.snapshot().containsKey(expired.getUUID()), "nothing has pruned it before the leave");
			gone.leave();
			Set<UUID> kept = CombatClock.snapshot().keySet();
			helper.assertTrue(!kept.contains(expired.getUUID()), "the expired clock was pruned on a leave: " + kept);
			helper.assertTrue(kept.contains(gone.player().getUUID()), "the leaver's running clock stays for the relog");
			helper.assertTrue(kept.contains(running.player().getUUID()), "and so does the one who stayed");
			running.leave();
		}
		helper.succeed();
	}

	// The clock nobody swapped: the server tick counter. A hit 199 ticks back has one tick left, 200 is over, a hit now has the whole length
	@GameTest
	public void theDefaultClockIsTheServerTickCounter(GameTestHelper helper) {
		MinecraftServer server = helper.getLevel().getServer();
		Map<UUID, Long> saved = CombatClock.snapshot();
		ToLongFunction<MinecraftServer> previous = CombatClock.setClock(null);
		try {
			FakePlayer p = TestUtil.fakePlayer(helper, GameType.SURVIVAL);
			// The tick counter does not move inside this step
			long tick = server.getTickCount();
			helper.assertTrue(tick > 0, "the server has ticked: " + tick);
			CombatClock.startAt(p, tick - 199);
			helper.assertValueEqual(CombatClock.remaining(p), 1, Component.literal("199 ticks back: one left"));
			CombatClock.startAt(p, tick - 100);
			helper.assertValueEqual(CombatClock.remaining(p), 100, Component.literal("100 ticks back: a hundred left"));
			CombatClock.startAt(p, tick - 200);
			helper.assertFalse(CombatClock.inCombat(p), "200 ticks back: over");
			CombatClock.startAt(p, tick + 1);
			helper.assertFalse(CombatClock.inCombat(p), "a tick in the future counts as long past");
			CombatClock.clear(p);
			helper.assertValueEqual(CombatClock.start(p), 200, Component.literal("the length of a hit now"));
			helper.assertValueEqual(CombatClock.remaining(p), 200, Component.literal("the whole length now"));
			helper.assertValueEqual(CombatClock.snapshot().get(p.getUUID()), tick, Component.literal("the hit is stamped with the tick counter"));
		} finally {
			CombatClock.setClock(previous);
			CombatClock.restore(saved);
		}
		helper.succeed();
	}

	// The length is the table's combat_ticks, read at every look: a new table changes new and running clocks alike
	@GameTest
	public void lengthFollowsTheRules(GameTestHelper helper) {
		try (Clock clock = new Clock()) {
			FakePlayer p = TestUtil.fakePlayer(helper, GameType.SURVIVAL);
			CombatClock.start(p);
			TestUtil.withTable(table -> rules(table, new PowerRules(2, 0.75, 0.60, 300)), () -> {
				helper.assertValueEqual(CombatClock.remaining(p), 300, Component.literal("a running clock under the longer rule"));
				CombatClock.start(p);
				clock.advance(299);
				helper.assertValueEqual(CombatClock.remaining(p), 1, Component.literal("299 of 300"));
				clock.advance(1);
				helper.assertFalse(CombatClock.inCombat(p), "300 of 300");
			});
			TestUtil.withTable(table -> rules(table, new PowerRules(2, 0.75, 0.60, 100)), () -> {
				CombatClock.start(p);
				clock.advance(99);
				helper.assertValueEqual(CombatClock.remaining(p), 1, Component.literal("99 of 100"));
				clock.advance(1);
				helper.assertFalse(CombatClock.inCombat(p), "100 of 100");
			});
			// The same clock under the shipped rule again: started 100 ticks ago, so a hundred are left
			helper.assertValueEqual(CombatClock.remaining(p), 100, Component.literal("the shipped length again"));
			CombatClock.start(p);
			helper.assertValueEqual(CombatClock.remaining(p), 200, Component.literal("200 again"));
		}
		helper.succeed();
	}

	private static PowerTable rules(PowerTable table, PowerRules rules) {
		return new PowerTable(table.defs(), table.masters(), rules, table.revision());
	}

	// ----- Silence in the dispatcher

	private static DispatchReport press(GameTestHelper helper, ServerPlayer player, PowerKey key) {
		DispatchReport report = KeyPressHandler.handle(player, key);
		if (report == null) helper.fail("press of " + key + " was not dispatched");
		return report;
	}

	private static List<String> steps(DispatchReport report) {
		return report.steps().stream().map(s -> s.power().getPath() + " " + s.outcome()).toList();
	}

	/**
	 * Скок (Z of the boots, an Ether power of 6 with a cooldown) in combat: refused with a compact sign, no cooldown and no
	 * Ether spent; when the clock is over the same press fires and pays.
	 */
	@GameTest
	public void silentPowerIsRefusedInCombat(GameTestHelper helper) {
		try (Clock clock = new Clock()) {
			TestUtil.withMasters(helper, () -> {
				FakePlayer p = TestUtil.fakePlayer(helper, GameType.SURVIVAL);
				try {
					p.setItemSlot(EquipmentSlot.FEET, TestUtil.master(helper, "starfall", p.nameAndId(), 2));
					int before = ManaService.centi(p);
					helper.assertValueEqual(before, 1300, Component.literal("a full flask with the owned boots"));
					CombatClock.start(p);
					DispatchReport report = press(helper, p, PowerKey.Z);
					helper.assertValueEqual(steps(report), List.of("leap SILENCED"), Component.literal("steps"));
					assertCues(helper, report, "the silence uses a sign");
					helper.assertTrue(SignService.has(p, SignIds.LEAP_REFUSED), "combat refusal sign");
					helper.assertValueEqual(CooldownService.remainingTicks(p, LEAP), 0, Component.literal("no cooldown"));
					helper.assertTrue(CooldownService.state(p.getUUID()).isEmpty(), "nothing in the cooldown store");
					helper.assertValueEqual(ManaService.centi(p), before, Component.literal("no Ether spent"));
					helper.assertValueEqual(ManaStats.spentCenti(p.getUUID(), LEAP), 0L, Component.literal("nothing counted"));
					helper.assertTrue(report.fired().isEmpty(), "nothing fired");

					// The clock runs out: the same press fires
					clock.advance(200);
					DispatchReport after = press(helper, p, PowerKey.Z);
					helper.assertValueEqual(steps(after), List.of("leap FIRED"), Component.literal("fires after the clock"));
					assertCues(helper, after, "the launch has no generic cue");
					helper.assertFalse(SignService.has(p, SignIds.LEAP_REFUSED), "a successful leap clears the refusal");
					helper.assertValueEqual(CooldownService.remainingTicks(p, LEAP), 0, Component.literal("no recast timer"));
					helper.assertValueEqual(ManaService.centi(p), before - 900, Component.literal("the price is paid"));
				} finally {
					ManaTestUtil.done(p);
				}
			}, "starfall");
		}
		helper.succeed();
	}

	// К огню (X of the held lodestar), a main-hand entry: the same refusal, nothing started, nothing spent. The stub stands in
	// for the channel (0.2.13): this is about the place of the silence and the shape of a press, not about the transfer
	@GameTest
	public void heldSilentPowerIsRefused(GameTestHelper helper) {
		try (Clock clock = new Clock()) {
			TestUtil.withMasters(helper, () -> {
				FakePlayer p = TestUtil.fakePlayer(helper, GameType.SURVIVAL);
				PowerEffect realEffect = PowerEffects.register(HEARTH_PATH, PowerEffects.STUB);
				try {
					p.setItemSlot(EquipmentSlot.MAINHAND, TestUtil.master(helper, "lodestar", p.nameAndId()));
					int before = ManaService.centi(p);
					CombatClock.start(p);
					DispatchReport report = press(helper, p, PowerKey.X);
					helper.assertValueEqual(steps(report), List.of("hearth_path SILENCED"), Component.literal("steps"));
					assertCues(helper, report, "the silence", Cue.REFUSE);
					helper.assertValueEqual(CooldownService.remainingTicks(p, HEARTH_PATH), 0, Component.literal("no cooldown"));
					helper.assertValueEqual(ManaService.centi(p), before, Component.literal("no Ether spent"));
					CombatClock.clear(p);
					helper.assertValueEqual(steps(press(helper, p, PowerKey.X)), List.of("hearth_path FIRED"), Component.literal("fires out of combat"));
					helper.assertValueEqual(CooldownService.remainingTicks(p, HEARTH_PATH), 0, Component.literal("no recast timer"));
					helper.assertValueEqual(ManaService.centi(p), 0, Component.literal("the cost is capped by this player’s full reserve"));
				} finally {
					PowerEffects.register(HEARTH_PATH, realEffect);
					ManaTestUtil.done(p);
				}
			}, "lodestar");
		}
		helper.succeed();
	}

	// Заслон is not silent: in combat it fires, starts its cooldown and takes its Ether
	@GameTest
	public void nonSilentPowerStillWorksInCombat(GameTestHelper helper) {
		try (Clock clock = new Clock()) {
			TestUtil.withMasters(helper, () -> {
				TestUtil.Connected wearer = TestUtil.connect(helper);
				TestUtil.Connected ally = TestUtil.connect(helper);
				ServerPlayer p = wearer.player();
				try {
					p.setGameMode(GameType.SURVIVAL);
					ally.player().setGameMode(GameType.SURVIVAL);
					p.connection.handleAcceptPlayerLoad(new ServerboundPlayerLoadedPacket());
					ally.player().connection.handleAcceptPlayerLoad(new ServerboundPlayerLoadedPacket());
					p.setItemSlot(EquipmentSlot.CHEST, TestUtil.master(helper, "iron_heart", p.nameAndId(), 2));
					ManaService.fill(p);
					CombatClock.start(p);
					DispatchReport report = press(helper, p, PowerKey.Z);
					helper.assertValueEqual(steps(report), List.of("bulwark FIRED"), Component.literal("steps"));
					helper.assertTrue(Bulwark.protects(p, ally.player()), "the wearer can shield an ally while in combat");
					helper.assertValueEqual(CooldownService.remainingTicks(p, BULWARK), 0, Component.literal("no recast timer"));
					helper.assertValueEqual(ManaService.centi(p), 0, Component.literal("the price (cut to the reserve) is paid"));
				} finally {
					ally.leave();
					wearer.leave();
				}
			}, "iron_heart");
		}
		helper.succeed();
	}

	/**
	 * The X walk over the worn pieces: Скок silenced on the boots is remembered and the walk goes on, so a later entry
	 * that fires decides (the helmet's toggle) and the silence is not said; a later entry refused by its own precheck
	 * decides too (Обход); with nothing else the silence is sounded, still with no cooldown and no Ether.
	 */
	@GameTest(skyAccess = true)
	public void xWalkGoesOnPastASilencedEntry(GameTestHelper helper) {
		try (Clock clock = new Clock()) {
			TestUtil.withLegacyX(() -> TestUtil.withMasters(helper, () -> {
				FakePlayer p = TestUtil.fakePlayer(helper, GameType.SURVIVAL);
				try {
					helper.setBlock(new BlockPos(2, 0, 2), Blocks.STONE);
					Vec3 at = helper.absoluteVec(new Vec3(2.5, 1, 2.5));
					p.snapTo(at.x, at.y, at.z);
					p.setXRot(90F);
					p.xRotO = 90F;
					p.setItemSlot(EquipmentSlot.FEET, TestUtil.master(helper, "starfall", p.nameAndId(), 2));
					int before = ManaService.centi(p);
					CombatClock.start(p);
					// Alone on the boots: the silence is sounded
					DispatchReport alone = press(helper, p, PowerKey.X);
					helper.assertTrue(PowerDispatcher.lookingAtBlock(p), "the floor is near");
					helper.assertValueEqual(steps(alone), List.of("leap SILENCED"), Component.literal("alone"));
					assertCues(helper, alone, "the silence", Cue.REFUSE);
					// With the helmet's toggle behind it: the toggle fires, the silence is not said
					p.setItemSlot(EquipmentSlot.HEAD, TestUtil.master(helper, "night_hag", p.nameAndId()));
					DispatchReport onward = press(helper, p, PowerKey.X);
					helper.assertValueEqual(steps(onward), List.of("leap SILENCED", "atonement FIRED"), Component.literal("the walk went on"));
					assertCues(helper, onward, "the toggle and silenced power add no sound");
					helper.assertTrue(dev.veldar.sign.SignService.has(p, dev.veldar.sign.Feedback.STOPPED.id), "the toggle shows a sign");
					helper.assertValueEqual(CooldownService.remainingTicks(p, LEAP), 0, Component.literal("no cooldown for the silenced one"));
					helper.assertValueEqual(ManaService.centi(p), before, Component.literal("no Ether"));
				} finally {
					ManaTestUtil.done(p);
				}
			}, "starfall", "night_hag"));
		}
		helper.succeed();
	}

	// An effect whose precheck refuses with the line
	private static PowerEffect refusing(String line) {
		return new PowerEffect() {
			@Override
			public EffectResult precheck(PowerContext ctx) {
				return EffectResult.refused(Notice.actionBar(Component.literal(line)));
			}

			@Override
			public EffectResult apply(PowerContext ctx) {
				return EffectResult.success();
			}
		};
	}

	/**
	 * The place of the silence in the order (docs/dev/MANA_CORE.md: ... toggle, combat silence, precheck, cooldown, Эфир,
	 * remainder rule): in combat it is said over a cooldown, over an empty flask and over a refusal of the effect's own
	 * precheck. Each case first shows, out of combat, the refusal that the silence goes before.
	 */
	@GameTest
	public void silenceComesBeforeTheOtherRefusals(GameTestHelper helper) {
		try (Clock clock = new Clock()) {
			TestUtil.withMasters(helper, () -> {
				FakePlayer p = TestUtil.fakePlayer(helper, GameType.SURVIVAL);
				PowerEffect original = PowerEffects.register(LEAP, PowerEffects.STUB);
				try {
					p.setItemSlot(EquipmentSlot.FEET, TestUtil.master(helper, "starfall", p.nameAndId(), 2));
					helper.assertFalse(CombatClock.silences(p, Powers.def(LEAP).orElseThrow()), "the flag alone silences nothing");
					// A cooldown: Скок fired once is on it; the flask is full again, so only the cooldown can speak
					helper.assertValueEqual(steps(press(helper, p, PowerKey.Z)), List.of("leap FIRED"), Component.literal("fires out of combat"));
					ManaService.fill(p);
					helper.assertValueEqual(steps(press(helper, p, PowerKey.Z)), List.of("leap FIRED"), Component.literal("out of combat: a master is ready again"));
					CombatClock.start(p);
					helper.assertTrue(CombatClock.silences(p, Powers.def(LEAP).orElseThrow()), "the flag and the clock silence");
					assertSilenced(helper, press(helper, p, PowerKey.Z), "over the cooldown");
					// An empty flask
					CombatClock.clear(p);
					CooldownService.resetAll(p);
					ManaService.set(p, 0);
					helper.assertValueEqual(steps(press(helper, p, PowerKey.Z)), List.of("leap NO_MANA"), Component.literal("out of combat: the Ether speaks"));
					CombatClock.start(p);
					assertSilenced(helper, press(helper, p, PowerKey.Z), "over an empty flask");
					helper.assertValueEqual(ManaService.centi(p), 0, Component.literal("still empty"));
					// A refusal of the effect's own precheck
					CombatClock.clear(p);
					ManaService.fill(p);
					PowerEffects.register(LEAP, refusing("Скок: некуда прыгнуть."));
					DispatchReport refused = press(helper, p, PowerKey.Z);
					helper.assertValueEqual(steps(refused), List.of("leap REFUSED"), Component.literal("out of combat: the precheck speaks"));
					helper.assertValueEqual(refused.line(), "[Наследие] Скок: некуда прыгнуть.", Component.literal("its line"));
					CombatClock.start(p);
					assertSilenced(helper, press(helper, p, PowerKey.Z), "over a refusing precheck");
				} finally {
					PowerEffects.register(LEAP, original);
					ManaTestUtil.done(p);
				}
			}, "starfall");
		}
		helper.assertTrue(PowerEffects.hasCodeEffect(LEAP), "the live leap is back");
		helper.succeed();
	}

	private static void assertSilenced(GameTestHelper helper, DispatchReport report, String what) {
		helper.assertValueEqual(steps(report), List.of("leap SILENCED"), Component.literal(what + ": steps"));
		assertCues(helper, report, what + ": the silence is sounded", Cue.REFUSE);
	}

	// The same walk with an ACTIVE entry behind the silenced one: it fires (and pays), or it is refused by its own precheck and that decides
	@GameTest
	public void xWalkLetsALaterActiveDecide(GameTestHelper helper) {
		PowerEffect refusing = refusing("Обход: пока нечего обходить.");
		// The walk is the subject, so the Обход answers with the stub (0.2.12: its real notice counts the mobs near)
		PowerEffect real = PowerEffects.register(PATROL, PowerEffects.STUB);
		try {
			try (Clock clock = new Clock()) {
				TestUtil.withFreePowers(() -> TestUtil.withTable(table -> TestUtil.withMasterGrants(table, "starfall",
						grants -> TestUtil.replace(grants, "leap", TestUtil.grant("leap", PowerKey.X, 5, 2, 120))),
					() -> TestUtil.withMasters(helper, () -> {
						FakePlayer p = TestUtil.fakePlayer(helper, GameType.SURVIVAL);
						PowerEffect previous = null;
						try {
							p.setItemSlot(EquipmentSlot.FEET, TestUtil.master(helper, "starfall", p.nameAndId(), 2));
							p.setItemSlot(EquipmentSlot.HEAD, TestUtil.master(helper, "night_hag", p.nameAndId()));
							CombatClock.start(p);
							DispatchReport fires = press(helper, p, PowerKey.X);
							helper.assertValueEqual(steps(fires), List.of("leap SILENCED", "patrol FIRED"), Component.literal("the later active fired"));
							assertCues(helper, fires, "its stub", Cue.REFUSE);
							helper.assertValueEqual(CooldownService.remainingTicks(p, LEAP), 0, Component.literal("the silenced one started nothing"));
							CooldownService.resetAll(p);
							previous = PowerEffects.register(PATROL, refusing);
							DispatchReport refused = press(helper, p, PowerKey.X);
							helper.assertValueEqual(steps(refused), List.of("leap SILENCED", "patrol REFUSED"), Component.literal("the later precheck refused"));
							helper.assertValueEqual(refused.line(), "[Наследие] Обход: пока нечего обходить.", Component.literal("its refusal decides"));
						} finally {
							if (previous != null) PowerEffects.register(PATROL, previous);
							ManaTestUtil.done(p);
						}
					}, "starfall", "night_hag")));
			}
			helper.assertTrue(PowerEffects.isStub(PATROL), "the stub is back");
		} finally {
			PowerEffects.register(PATROL, real);
		}
		helper.succeed();
	}

	/**
	 * The Z walk: a silenced entry does not count as fired and is remembered; when another piece fires, only that is said;
	 * when nothing else answers, the silence is sounded alone.
	 */
	@GameTest
	public void zWalkWithASilencedEntry(GameTestHelper helper) {
		try (Clock clock = new Clock()) {
			TestUtil.withFreePowers(() -> TestUtil.withMasters(helper, () -> {
				FakePlayer p = TestUtil.fakePlayer(helper, GameType.SURVIVAL);
				try {
					p.setItemSlot(EquipmentSlot.FEET, TestUtil.master(helper, "starfall", p.nameAndId(), 2));
					CombatClock.start(p);
					DispatchReport alone = press(helper, p, PowerKey.Z);
					helper.assertValueEqual(steps(alone), List.of("leap SILENCED"), Component.literal("alone"));
					assertCues(helper, alone, "the single refusal uses a sign");
					helper.assertTrue(SignService.has(p, SignIds.LEAP_REFUSED), "its sign was shown");
					SignService.remove(p, SignIds.LEAP_REFUSED);
					p.setItemSlot(EquipmentSlot.HEAD, TestUtil.master(helper, "night_hag", p.nameAndId(), 2));
					// The helmet answers with a line of its own, so that its notice and the silence cannot be taken for one another
					PowerEffect says = ctx -> EffectResult.success(Notice.actionBar(Component.literal("Калитка встала.")));
					PowerEffect stub = PowerEffects.register(WICKET, says);
					DispatchReport both;
					try {
						both = press(helper, p, PowerKey.Z);
					} finally {
						PowerEffects.register(WICKET, stub);
					}
					helper.assertValueEqual(steps(both), List.of("wicket FIRED", "leap SILENCED"), Component.literal("the helmet fired, the boots were silent"));
					helper.assertValueEqual(both.line(), "[Наследие] Калитка встала.", Component.literal("only what fired is said"));
					helper.assertValueEqual(both.cues(), List.of(), Component.literal("and the silence is not sounded"));
					helper.assertFalse(SignService.has(p, SignIds.LEAP_REFUSED), "a successful helmet suppresses the boots' pending refusal");
					helper.assertValueEqual(CooldownService.remainingTicks(p, LEAP), 0, Component.literal("no cooldown for the silenced one"));
				} finally {
					ManaTestUtil.done(p);
				}
			}, "starfall", "night_hag"));
		}
		helper.succeed();
	}

	// The wire: the silence is one REFUSE sound for the pressing player and nothing else (no action bar line, no chat)
	@GameTest
	public void silenceReachesThePlayerAsOneSound(GameTestHelper helper) {
		try (Clock clock = new Clock()) {
			TestUtil.Connected connected = TestUtil.connect(helper);
			try {
				TestUtil.withStub(LEAP, () -> TestUtil.withMasters(helper, () -> {
					ServerPlayer p = connected.player();
					p.setItemSlot(EquipmentSlot.FEET, TestUtil.master(helper, "starfall", p.nameAndId(), 2));
					CombatClock.start(p);
					connected.sent();
					press(helper, p, PowerKey.Z);
					List<Object> sent = connected.sent();
					helper.assertTrue(TestUtil.Connected.only(sent, ClientboundSystemChatPacket.class).isEmpty(), "no line, no chat");
					List<String> sounds = TestUtil.Connected.only(sent, ClientboundSoundPacket.class).stream()
						.map(packet -> packet.getSound().value().location() + " " + packet.getVolume() + " " + packet.getPitch()).toList();
					helper.assertValueEqual(sounds, List.of("veldar:cue.refuse 0.8 0.6"), Component.literal("one low note"));
					p.setItemSlot(EquipmentSlot.FEET, ItemStack.EMPTY);
				}, "starfall"));
			} finally {
				connected.leave();
			}
		}
		helper.succeed();
	}

	// ----- Places

	/**
	 * Within 24 blocks of the lit Hearth the rate is three times the base, and in combat the base only: the clock is
	 * over exactly at combat_ticks, the first pass after it tells the client the rate back, and the first pass after the
	 * start tells the lower one. The accrual keeps going at the base rate in between.
	 */
	@GameTest
	public void hearthIsSilentInCombat(GameTestHelper helper) {
		MinecraftServer server = helper.getLevel().getServer();
		TestUtil.withHearth(helper, () -> {
			BlockPos hearth = helper.absolutePos(new BlockPos(2, 2, 2));
			HearthData.get(server).set(GlobalPos.of(helper.getLevel().dimension(), hearth), Grant.of(TestUtil.player()));
			Vec3 centre = Vec3.atCenterOf(hearth);
			FakePlayer p = ManaTestUtil.survivor(helper);
			try (ManaTestUtil.Rig rig = new ManaTestUtil.Rig()) {
				ToLongFunction<MinecraftServer> previous = CombatClock.setClock(s -> rig.now);
				Map<UUID, Long> saved = CombatClock.snapshot();
				try {
					p.snapTo(centre.x, centre.y, centre.z);
					ManaService.set(p, 500);
					helper.assertValueEqual(ManaRules.rateTenths(p), 240, Component.literal("three times at the Hearth"));
					helper.assertValueEqual(ManaRules.placeFactor(p), 3, Component.literal("the Hearth's factor"));
					rig.second(p);
					helper.assertValueEqual(ManaService.centi(p), 524, Component.literal("24 hundredths a second at the Hearth"));
					rig.clear();

					// The clock starts: the base rate only, and the next pass tells it
					CombatClock.start(p);
					helper.assertTrue(ManaRules.nearHearth(p), "still within 24 blocks");
					helper.assertValueEqual(ManaRules.placeFactor(p), 1, Component.literal("the Hearth is silent in combat"));
					helper.assertValueEqual(ManaRules.rateTenths(p), 80, Component.literal("the base rate"));
					rig.second(p);
					helper.assertValueEqual(ManaService.centi(p), 532, Component.literal("the base rate keeps going: 8 hundredths a second"));
					helper.assertTrue(rig.payloads().contains(new ManaPayload(532, 1000, 8, (byte) 0, (byte) 0)),
						"the pass told the lower rate: " + rig.payloads());
					helper.assertTrue(rig.payloads().stream().allMatch(payload -> payload.rateCentiPerSec() == 8), "and only that: " + rig.payloads());

					// One tick before the end: still the base rate; at the end the next pass tells 24 again at once
					rig.advance(179);
					helper.assertValueEqual(ManaRules.rateTenths(p), 80, Component.literal("199 ticks in: the base rate"));
					ManaService.pass(p);
					rig.clear();
					rig.advance(1);
					helper.assertValueEqual(ManaRules.rateTenths(p), 240, Component.literal("200 ticks in: the Hearth again"));
					ManaService.pass(p);
					helper.assertValueEqual(rig.payloads().size(), 1, Component.literal("one payload for the end of the clock: " + rig.payloads()));
					helper.assertValueEqual(rig.payloads().getFirst().rateCentiPerSec(), 24, Component.literal("the rate told back"));
				} finally {
					CombatClock.setClock(previous);
					CombatClock.restore(saved);
				}
			} finally {
				ManaTestUtil.done(p);
			}
		});
		helper.succeed();
	}

	// ----- CanAffect

	private record Who(String name, Supplier<Entity> make, boolean enemy, boolean risen, boolean boss) {
	}

	private static Who who(String name, EntityType<?> type, boolean enemy, boolean risen, boolean boss, ServerLevel level) {
		return new Who(name, () -> {
			Entity entity = type.create(level, EntitySpawnReason.COMMAND);
			if (entity == null) throw new IllegalStateException("no entity of " + name);
			return entity;
		}, enemy, risen, boss);
	}

	/**
	 * Who counts as an enemy, over a table of the 26.3 types: the hostile mobs by the vanilla Enemy marker (the piglins and
	 * the hoglin among them, checked with javap), never the bosses, villagers, traders, pets, animals, golems, armor stands
	 * or players; the risen and the bosses by their tags.
	 */
	@GameTest
	public void canAffectOverTheTypes(GameTestHelper helper) {
		ServerLevel level = helper.getLevel();
		Wolf tamed = EntityTypes.WOLF.create(level, EntitySpawnReason.COMMAND);
		FakePlayer player = TestUtil.fakePlayer(helper, GameType.SURVIVAL);
		tamed.tame(player);
		List<Who> table = List.of(
			who("zombie", EntityTypes.ZOMBIE, true, true, false, level),
			who("husk", EntityTypes.HUSK, true, true, false, level),
			who("drowned", EntityTypes.DROWNED, true, true, false, level),
			who("zombie villager", EntityTypes.ZOMBIE_VILLAGER, true, true, false, level),
			who("zombified piglin", EntityTypes.ZOMBIFIED_PIGLIN, true, true, false, level),
			who("skeleton", EntityTypes.SKELETON, true, false, false, level),
			who("creeper", EntityTypes.CREEPER, true, false, false, level),
			who("spider", EntityTypes.SPIDER, true, false, false, level),
			who("enderman", EntityTypes.ENDERMAN, true, false, false, level),
			who("slime", EntityTypes.SLIME, true, false, false, level),
			who("phantom", EntityTypes.PHANTOM, true, false, false, level),
			who("shulker", EntityTypes.SHULKER, true, false, false, level),
			who("ghast", EntityTypes.GHAST, true, false, false, level),
			who("blaze", EntityTypes.BLAZE, true, false, false, level),
			who("witch", EntityTypes.WITCH, true, false, false, level),
			who("pillager", EntityTypes.PILLAGER, true, false, false, level),
			who("guardian", EntityTypes.GUARDIAN, true, false, false, level),
			// javap on 26.3: AbstractPiglin extends Monster, Hoglin is an Animal that implements Enemy
			who("piglin", EntityTypes.PIGLIN, true, false, false, level),
			who("piglin brute", EntityTypes.PIGLIN_BRUTE, true, false, false, level),
			who("hoglin", EntityTypes.HOGLIN, true, false, false, level),
			who("warden", EntityTypes.WARDEN, false, false, true, level),
			who("elder guardian", EntityTypes.ELDER_GUARDIAN, false, false, true, level),
			who("ender dragon", EntityTypes.ENDER_DRAGON, false, false, true, level),
			who("wither", EntityTypes.WITHER, false, false, true, level),
			who("villager", EntityTypes.VILLAGER, false, false, false, level),
			who("wandering trader", EntityTypes.WANDERING_TRADER, false, false, false, level),
			who("wolf", EntityTypes.WOLF, false, false, false, level),
			new Who("tamed wolf", () -> tamed, false, false, false),
			who("cat", EntityTypes.CAT, false, false, false, level),
			who("cow", EntityTypes.COW, false, false, false, level),
			who("bee", EntityTypes.BEE, false, false, false, level),
			who("polar bear", EntityTypes.POLAR_BEAR, false, false, false, level),
			who("zombie nautilus", EntityTypes.ZOMBIE_NAUTILUS, false, false, false, level),
			who("iron golem", EntityTypes.IRON_GOLEM, false, false, false, level),
			who("snow golem", EntityTypes.SNOW_GOLEM, false, false, false, level),
			who("armor stand", EntityTypes.ARMOR_STAND, false, false, false, level),
			who("item", EntityTypes.ITEM, false, false, false, level),
			new Who("player", () -> player, false, false, false));
		helper.assertTrue(tamed.isTame(), "the wolf is tame");
		for (Who who : table) {
			Entity entity = who.make().get();
			helper.assertValueEqual(CanAffect.enemy(entity), who.enemy(), Component.literal("enemy: " + who.name()));
			helper.assertValueEqual(CanAffect.risen(entity), who.risen(), Component.literal("risen: " + who.name()));
			helper.assertValueEqual(CanAffect.boss(entity), who.boss(), Component.literal("boss: " + who.name()));
			helper.assertValueEqual(CanAffect.offensive(player, entity), who.enemy(), Component.literal("offensive: " + who.name()));
		}
		helper.succeed();
	}

	// The two tags are the docs' lists, loaded from the jar's data
	@GameTest
	public void tagsLoad(GameTestHelper helper) {
		var lookup = helper.getLevel().registryAccess().lookupOrThrow(Registries.ENTITY_TYPE);
		helper.assertValueEqual(ids(lookup.get(VeldarTags.BOSSES).orElseThrow()),
			Set.of("minecraft:ender_dragon", "minecraft:wither", "minecraft:elder_guardian", "minecraft:warden"), Component.literal("bosses"));
		helper.assertValueEqual(ids(lookup.get(VeldarTags.RISEN).orElseThrow()),
			Set.of("minecraft:zombie", "minecraft:husk", "minecraft:drowned", "minecraft:zombie_villager", "minecraft:zombified_piglin"),
			Component.literal("risen"));
		helper.succeed();
	}

	private static Set<String> ids(HolderSet<EntityType<?>> set) {
		return set.stream().map(holder -> holder.unwrapKey().orElseThrow().identifier().toString()).collect(Collectors.toCollection(HashSet::new));
	}
}
