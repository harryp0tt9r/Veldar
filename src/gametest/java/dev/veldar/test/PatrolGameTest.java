package dev.veldar.test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.BiConsumer;
import java.util.function.ToLongFunction;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import net.minecraft.core.particles.DustParticleOptions;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ClientboundLevelParticlesPacket;
import net.minecraft.network.protocol.game.ClientboundSoundPacket;
import net.minecraft.network.protocol.game.ServerboundPlayerLoadedPacket;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.monster.warden.Warden;
import net.minecraft.world.entity.monster.zombie.Zombie;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;

import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.fabricmc.loader.api.FabricLoader;

import dev.veldar.Veldar;
import dev.veldar.chase.Chase;
import dev.veldar.combat.CanAffect;
import dev.veldar.combat.CombatClock;
import dev.veldar.cooldown.CooldownService;
import dev.veldar.mana.ManaService;
import dev.veldar.net.PatrolMarksPayload;
import dev.veldar.patrol.Patrol;
import dev.veldar.text.Cues;
import dev.veldar.text.Cues.Cue;
import dev.veldar.master.MasterService;
import dev.veldar.power.DispatchReport;
import dev.veldar.power.LoadoutService;
import dev.veldar.power.PowerDispatcher;
import dev.veldar.power.PowerKey;

/**
 * Обход (0.2.12, docs/powers/night_hag.md «Ступень 1», docs/dev/powers/night_hag.md «Обход»): the press (the 2 Ether and the 20 s
 * lock whether anyone is near or not, the notice), who is marked (the 12 nearest enemies within 24 blocks across and 12 up and
 * down, the Warden on top with its dark kind, nobody else), the looks every 5 ticks, the 6 s, the friends (within 16 blocks at the
 * press, not in combat), one session per presser and what ends it, the tell (the ring, the bell, the sparks), and the payload the
 * marks travel in. The scene is a real survival player of the player list who wears the stage-1 helmet with an empty hand; it
 * stands at the height of 250 blocks, away from every other test's mobs, and the mobs stand still in the air. The sender of the
 * payloads and the clock of the sessions are seams the test holds. The numbers of the card are written out here again.
 */
public class PatrolGameTest {
	private static final Identifier PATROL = TestUtil.id("patrol");
	private static final double SKY = 250.0;
	private static final int MOON = 0xB9C6F2;

	record Sent(UUID to, PatrolMarksPayload payload) {
	}

	/** The wearer, the clock of the sessions, the payloads recorded instead of sent. */
	static final class Scene implements AutoCloseable {
		final GameTestHelper helper;
		final MinecraftServer server;
		final ServerLevel level;
		final TestUtil.Connected owner;
		final double x;
		final double z;
		long now = 100_000;
		final List<Sent> sent = new ArrayList<>();
		private final ToLongFunction<MinecraftServer> clockBefore;
		private final BiConsumer<ServerPlayer, PatrolMarksPayload> senderBefore;
		private final List<Entity> spawned = new ArrayList<>();
		private final List<TestUtil.Connected> others = new ArrayList<>();

		Scene(GameTestHelper helper) {
			this.helper = helper;
			this.server = helper.getLevel().getServer();
			this.level = helper.getLevel();
			Vec3 base = helper.absoluteVec(new Vec3(2.5, 0, 2.5));
			this.x = base.x;
			this.z = base.z;
			clockBefore = Patrol.setClock(s -> now);
			senderBefore = Patrol.setSender((player, payload) -> sent.add(new Sent(player.getUUID(), payload)));
			Patrol.forgetAll();
			owner = connect(0, 0);
			ServerPlayer p = player();
			p.setItemSlot(EquipmentSlot.HEAD, TestUtil.master(helper, "night_hag", p.nameAndId(), 1));
			ManaService.fill(p);
			owner.sent();
		}

		ServerPlayer player() {
			return owner.player();
		}

		TestUtil.Connected connect(double dx, double dz) {
			TestUtil.Connected c = TestUtil.connect(helper);
			ServerPlayer p = c.player();
			p.setGameMode(GameType.SURVIVAL);
			p.connection.handleAcceptPlayerLoad(new ServerboundPlayerLoadedPacket());
			p.snapTo(x + dx, SKY, z + dz);
			p.setOnGround(true);
			return c;
		}

		/** Another survival player of the list at this place of the scene's height. */
		TestUtil.Connected add(double dx, double dy, double dz) {
			TestUtil.Connected c = connect(dx, dz);
			c.player().snapTo(x + dx, SKY + dy, z + dz);
			others.add(c);
			return c;
		}

		TestUtil.Connected add(double dx, double dz) {
			return add(dx, 0, dz);
		}

		/**
		 * The registry holds one instance of the helmet: another player wears a copy of it and is let in by the owner, so both answer
		 * (the copy of the stack is the same instance; the registry cannot tell them apart).
		 */
		void wearAsAllowed(ServerPlayer other) {
			ItemStack copy = player().getItemBySlot(EquipmentSlot.HEAD).copy();
			MasterService.allow(server, TestUtil.id("night_hag"), other.nameAndId());
			other.setItemSlot(EquipmentSlot.HEAD, copy);
			ManaService.fill(other);
		}

		/** One of the added players leaves the server (and is not left again at the end). */
		void leave(TestUtil.Connected c) {
			others.remove(c);
			CombatClock.clear(c.player());
			ManaTestUtil.done(c.player());
			c.leave();
		}

		<T extends Entity> T spawn(EntityType<T> type, double dx, double dy, double dz) {
			// The scene may reach a chunk nobody keeps loaded: made before the mob goes in, held for this synchronous step
			level.getChunk(Mth.floor(x + dx) >> 4, Mth.floor(z + dz) >> 4);
			T entity = type.create(level, EntitySpawnReason.COMMAND);
			entity.snapTo(x + dx, SKY + dy, z + dz);
			if (entity instanceof Mob mob) {
				mob.setNoAi(true);
				mob.setPersistenceRequired();
			}
			level.addFreshEntity(entity);
			// The chunk may be one getChunk has only just made: let its entity sections open before anything searches for the mob
			EntityAccess.await(helper, level, entity);
			spawned.add(entity);
			return entity;
		}

		Zombie zombie(double dx, double dy, double dz) {
			return spawn(EntityTypes.ZOMBIE, dx, dy, dz);
		}

		/** X with the real dispatcher. */
		DispatchReport press(ServerPlayer p) {
			return PowerDispatcher.dispatch(p, PowerKey.X, LoadoutService.get(p));
		}

		/** The clock moves and the scheduler's pass runs once for the tick it reaches. */
		void advance(long ticks) {
			for (long i = 0; i < ticks; i++) {
				now++;
				Patrol.pass(server);
			}
		}

		/** What the player was sent, oldest first. */
		List<PatrolMarksPayload> to(ServerPlayer p) {
			return sent.stream().filter(s -> s.to().equals(p.getUUID())).map(Sent::payload).toList();
		}

		PatrolMarksPayload last(ServerPlayer p) {
			List<PatrolMarksPayload> all = to(p);
			helper.assertFalse(all.isEmpty(), "something was sent to " + p.getPlainTextName());
			return all.getLast();
		}

		@Override
		public void close() {
			Patrol.forgetAll();
			Chase.forgetAll();
			for (Entity entity : spawned) entity.discard();
			for (TestUtil.Connected c : others) {
				CombatClock.clear(c.player());
				ManaTestUtil.done(c.player());
				c.leave();
			}
			CombatClock.clear(player());
			ManaTestUtil.done(player());
			owner.leave();
			Patrol.setSender(senderBefore);
			Patrol.setClock(clockBefore);
		}
	}

	private interface Case {
		void run(Scene s);
	}

	private static void scene(GameTestHelper helper, Case body) {
		TestUtil.withMasters(helper, () -> {
			try (Scene s = new Scene(helper)) {
				body.run(s);
			}
		}, "night_hag");
	}

	static Set<Integer> ids(PatrolMarksPayload payload) {
		Set<Integer> out = new HashSet<>();
		for (PatrolMarksPayload.Entry entry : payload.marks()) out.add(entry.entity());
		return out;
	}

	static Set<Integer> idsOf(Mob... mobs) {
		Set<Integer> out = new HashSet<>();
		for (Mob mob : mobs) out.add(mob.getId());
		return out;
	}

	// ----- The press

	/**
	 * X with an empty hand and the helmet: 14 zombies within reach, the 12 nearest are marked as enemies for 120 ticks, no
	 * text is sent, the Ether takes 2 and the lock is 20 s.
	 */
	@GameTest
	public void pressShowsTheTwelveNearestEnemies(GameTestHelper helper) {
		scene(helper, s -> {
			List<Zombie> zombies = new ArrayList<>();
			for (int i = 0; i < 14; i++) zombies.add(s.zombie(2 + i, 0, 0));
			DispatchReport report = s.press(s.player());
			helper.assertValueEqual(report.cues(), List.of(Cue.ACK), Component.literal("a tick answers the press"));
			helper.assertValueEqual(report.line(), "", Component.literal("and no text"));
			helper.assertValueEqual(ManaService.centi(s.player()), 800, Component.literal("2 Ether"));
			helper.assertValueEqual(CooldownService.remainingTicks(s.player(), PATROL), 400, Component.literal("the lock of 20 s"));
			PatrolMarksPayload told = s.last(s.player());
			helper.assertValueEqual(ids(told), idsOf(zombies.subList(0, 12).toArray(new Mob[0])), Component.literal("the 12 nearest"));
			helper.assertTrue(told.marks().stream().allMatch(entry -> entry.kind() == PatrolMarksPayload.ENEMY), "all of the enemy kind");
			helper.assertValueEqual(told.ticksLeft(), 120, Component.literal("6 s"));
			helper.assertValueEqual(told.session(), Patrol.sessionIdOf(s.player().getUUID()), Component.literal("the session"));
			helper.assertValueEqual(s.to(s.player()).size(), 1, Component.literal("one payload at the press"));
		});
		helper.succeed();
	}

	/** The press always spends and locks, also when nobody is near; a tick answers it and no text says it is quiet. A second press is the lock's. */
	@GameTest
	public void pressAlwaysSpendsAndLocks(GameTestHelper helper) {
		scene(helper, s -> {
			DispatchReport report = s.press(s.player());
			helper.assertValueEqual(report.cues(), List.of(Cue.ACK), Component.literal("the same tick when it is quiet"));
			helper.assertValueEqual(report.line(), "", Component.literal("and no text"));
			helper.assertValueEqual(ManaService.centi(s.player()), 800, Component.literal("it took 2"));
			helper.assertValueEqual(CooldownService.remainingTicks(s.player(), PATROL), 400, Component.literal("and locked"));
			helper.assertTrue(Patrol.active(s.player().getUUID()), "the session runs with nobody to show");
			helper.assertTrue(s.last(s.player()).marks().isEmpty(), "and it showed nothing");
			int session = Patrol.sessionIdOf(s.player().getUUID());
			s.zombie(5, 0, 0);
			DispatchReport again = s.press(s.player());
			helper.assertValueEqual(steps(again), List.of("patrol ON_COOLDOWN"), Component.literal("a second press during the lock"));
			helper.assertValueEqual(ManaService.centi(s.player()), 800, Component.literal("took nothing"));
			helper.assertValueEqual(Patrol.sessionIdOf(s.player().getUUID()), session, Component.literal("and replaced nothing"));
			// A mob that comes in during the 6 s is shown at the next look
			s.advance(5);
			helper.assertValueEqual(s.last(s.player()).marks().size(), 1, Component.literal("the zombie that came is marked at the next look"));
		});
		helper.succeed();
	}

	/** A stick in the hand leaves the press to nobody: no session, nothing spent, no lock. */
	@GameTest
	public void aFullHandDoesNotPress(GameTestHelper helper) {
		scene(helper, s -> {
			s.player().setItemSlot(EquipmentSlot.MAINHAND, new ItemStack(Items.STICK));
			DispatchReport report = s.press(s.player());
			helper.assertValueEqual(steps(report), List.of("patrol SKIPPED"), Component.literal("skipped"));
			helper.assertFalse(Patrol.active(s.player().getUUID()), "no session");
			helper.assertValueEqual(ManaService.centi(s.player()), 1000, Component.literal("nothing spent"));
			helper.assertTrue(CooldownService.ready(s.player(), PATROL), "no lock");
			helper.assertTrue(s.sent.isEmpty(), "nothing sent");
		});
		helper.succeed();
	}

	// ----- Who is marked, and where

	/**
	 * The reach is 24 blocks round the presser and 12 up and down, a cylinder: 23.9 across is in and 24.1 out, a corner at (17, 17)
	 * is 24.04 away and out, one at (16, 16) is in; 11.9 above and below are in, 12.1 out.
	 */
	@GameTest
	public void theReachIsTwentyFourByTwelve(GameTestHelper helper) {
		scene(helper, s -> {
			Zombie in = s.zombie(23.9, 0, 0);
			Zombie out = s.zombie(-24.1, 0, 0);
			Zombie cornerOut = s.zombie(17, 0, 17);
			Zombie cornerIn = s.zombie(-16, 0, -16);
			Zombie up = s.zombie(0, 11.9, 6);
			Zombie upOut = s.zombie(0, 12.1, 7);
			Zombie down = s.zombie(0, -11.9, 8);
			Zombie downOut = s.zombie(0, -12.1, 9);
			s.press(s.player());
			helper.assertValueEqual(ids(s.last(s.player())), idsOf(in, cornerIn, up, down), Component.literal("what is inside the cylinder"));
			helper.assertFalse(ids(s.last(s.player())).containsAll(idsOf(out, cornerOut, upOut, downOut)), "and not what is outside");
		});
		helper.succeed();
	}

	/**
	 * Only enemies: a villager, a trader, a wolf, a cow, a golem, a bat, an armor stand, another player and a boss (the elder
	 * guardian) are never marked; a zombie, a skeleton, a creeper and a spider are.
	 */
	@GameTest
	public void onlyEnemiesAreMarked(GameTestHelper helper) {
		scene(helper, s -> {
			List<Entity> never = List.of(s.spawn(EntityTypes.VILLAGER, 3, 0, 0), s.spawn(EntityTypes.WANDERING_TRADER, 4, 0, 0), s.spawn(EntityTypes.WOLF, 5, 0, 0),
				s.spawn(EntityTypes.COW, 6, 0, 0), s.spawn(EntityTypes.IRON_GOLEM, 7, 0, 0), s.spawn(EntityTypes.BAT, 8, 0, 0),
				s.spawn(EntityTypes.ARMOR_STAND, 9, 0, 0), s.spawn(EntityTypes.ELDER_GUARDIAN, 10, 0, 0), s.add(3, 3).player());
			List<Mob> enemies = List.of(s.zombie(3, 0, 3), s.spawn(EntityTypes.SKELETON, 4, 0, 3), s.spawn(EntityTypes.CREEPER, 5, 0, 3),
				s.spawn(EntityTypes.SPIDER, 6, 0, 3));
			s.press(s.player());
			Set<Integer> shown = ids(s.last(s.player()));
			helper.assertValueEqual(shown, idsOf(enemies.toArray(new Mob[0])), Component.literal("exactly the enemies"));
			for (Entity entity : never) helper.assertFalse(shown.contains(entity.getId()), entity.getType().toShortString() + " is not marked");
		});
		helper.succeed();
	}

	/**
	 * The Warden (a boss: CanAffect.enemy says no, as before) gets its own dark mark on top of the 12 enemies, only when inside the
	 * reach, and no power touches it: the След refuses it, its health and target stay.
	 */
	@GameTest
	public void theWardenGetsADarkMark(GameTestHelper helper) {
		scene(helper, s -> {
			List<Zombie> zombies = new ArrayList<>();
			for (int i = 0; i < 13; i++) zombies.add(s.zombie(2 + i, 0, 0));
			Warden warden = s.spawn(EntityTypes.WARDEN, 20, 0, 5);
			Warden distant = s.spawn(EntityTypes.WARDEN, 0, 0, 30);
			float health = warden.getHealth();
			s.press(s.player());
			PatrolMarksPayload told = s.last(s.player());
			helper.assertValueEqual(told.marks().size(), 13, Component.literal("12 enemies and the Warden"));
			helper.assertTrue(told.marks().contains(new PatrolMarksPayload.Entry(warden.getId(), PatrolMarksPayload.WARDEN)), "the Warden in its dark kind");
			helper.assertFalse(ids(told).contains(distant.getId()), "a Warden beyond the reach is not shown");
			helper.assertValueEqual(told.marks().stream().filter(entry -> entry.kind() == PatrolMarksPayload.ENEMY).count(), 12L, Component.literal("12 of the enemy kind"));
			helper.assertFalse(CanAffect.enemy(warden), "the Warden is still no enemy for any power");
			helper.assertFalse(Chase.lay(s.player(), warden), "no След on it");
			helper.assertValueEqual(warden.getHealth(), health, Component.literal("not hurt"));
			helper.assertTrue(warden.getTarget() == null && warden.getActiveEffects().isEmpty(), "not aimed at, no effect");
			// With nothing else about, the Warden alone is shown
			for (Zombie zombie : zombies) zombie.discard();
			CooldownService.resetAll(s.player());
			ManaService.fill(s.player());
			s.press(s.player());
			helper.assertValueEqual(s.last(s.player()).marks().size(), 1, Component.literal("a lone Warden is shown"));
		});
		helper.succeed();
	}

	/** Nothing but the marks is the Обход's: no vanilla effect on anyone, no glowing flag on a marked mob, no change to the mob. */
	@GameTest
	public void theMarkIsNotAVanillaGlow(GameTestHelper helper) {
		scene(helper, s -> {
			Zombie z = s.zombie(5, 0, 0);
			s.press(s.player());
			helper.assertTrue(ids(s.last(s.player())).contains(z.getId()), "marked");
			helper.assertFalse(z.isCurrentlyGlowing() || z.hasGlowingTag() || z.hasEffect(net.minecraft.world.effect.MobEffects.GLOWING), "no glowing on the server");
			helper.assertTrue(z.getActiveEffects().isEmpty() && s.player().getActiveEffects().isEmpty(), "no vanilla effect on either");
			helper.assertTrue(z.getTarget() == null, "and the mob is not aimed");
		});
		helper.succeed();
	}

	// ----- The looks and the 6 s

	/**
	 * Every 5 ticks the session looks again round the presser where he stands: a mob that came in is marked at the next look, one that
	 * left or died loses its mark, and the box follows the presser when he walks.
	 */
	@GameTest
	public void theLooksFollowThePresserEveryFiveTicks(GameTestHelper helper) {
		scene(helper, s -> {
			Zombie first = s.zombie(6, 0, 0);
			s.press(s.player());
			Zombie late = s.zombie(8, 0, 0);
			s.advance(4);
			helper.assertValueEqual(s.to(s.player()).size(), 1, Component.literal("no look before the fifth tick"));
			s.advance(1);
			helper.assertValueEqual(s.to(s.player()).size(), 2, Component.literal("a look at the fifth"));
			helper.assertValueEqual(ids(s.last(s.player())), idsOf(first, late), Component.literal("the mob that came in is marked"));
			helper.assertValueEqual(s.last(s.player()).ticksLeft(), 115, Component.literal("and the time left is told"));
			// One leaves, one dies
			first.setPos(s.x - 60, SKY, s.z);
			late.kill(s.level);
			s.advance(5);
			helper.assertTrue(s.last(s.player()).marks().isEmpty(), "a mob that left and a dead one lose their marks");
			// The box follows the presser: he walks 40 blocks, a zombie there is marked, the one at the old place is not
			Zombie there = s.zombie(40, 0, 0);
			Zombie old = s.zombie(-3, 0, 0);
			s.player().snapTo(s.x + 40, SKY, s.z);
			s.advance(5);
			helper.assertValueEqual(ids(s.last(s.player())), idsOf(there), Component.literal("the reach is round the presser where he is now"));
			helper.assertFalse(ids(s.last(s.player())).contains(old.getId()), "and not round where he pressed");
		});
		helper.succeed();
	}

	/** The session runs 120 ticks: the last look is at tick 115, at 120 it ends and its viewer is told to forget it. */
	@GameTest
	public void sixSecondsThenNothing(GameTestHelper helper) {
		scene(helper, s -> {
			s.zombie(5, 0, 0);
			s.press(s.player());
			int session = Patrol.sessionIdOf(s.player().getUUID());
			helper.assertValueEqual(Patrol.endTick(s.player().getUUID()), s.now + 120, Component.literal("ends 6 s after the press"));
			s.advance(119);
			helper.assertTrue(Patrol.active(s.player().getUUID()), "alive at tick 119");
			helper.assertFalse(s.last(s.player()).marks().isEmpty(), "still showing");
			helper.assertValueEqual(s.last(s.player()).ticksLeft(), 5, Component.literal("the last look said 5 ticks"));
			s.advance(1);
			helper.assertFalse(Patrol.active(s.player().getUUID()), "gone at tick 120");
			PatrolMarksPayload end = s.last(s.player());
			helper.assertTrue(end.marks().isEmpty() && end.session() == session, "and the viewer was sent an empty list of the session");
			int count = s.to(s.player()).size();
			s.advance(30);
			helper.assertValueEqual(s.to(s.player()).size(), count, Component.literal("nothing more after the end"));
		});
		helper.succeed();
	}

	// ----- The friends

	/**
	 * At the press every other player within 16 blocks who is not in the combat hours joins the session for the same 6 s and sees
	 * the marks round the presser; a player at 16.1, one in combat, and one who comes close after the press see nothing. The presser in
	 * combat still sees his own.
	 */
	@GameTest
	public void friendsSeeTheSameMarks(GameTestHelper helper) {
		scene(helper, s -> {
			TestUtil.Connected friend = s.add(-15.9, 0);
			TestUtil.Connected tooFar = s.add(16.1, 0);
			TestUtil.Connected fighting = s.add(0, 5);
			TestUtil.Connected late = s.add(0, 0, 40);
			CombatClock.start(fighting.player());
			CombatClock.start(s.player());
			// 20 blocks from the presser, 36 from the friend: the marks are round the presser
			Zombie ahead = s.zombie(20, 0, 0);
			Zombie behind = s.zombie(-10, 0, 0);
			s.press(s.player());
			helper.assertValueEqual(Patrol.viewersOf(s.player().getUUID()).size(), 2, Component.literal("the presser and one friend"));
			helper.assertValueEqual(ids(s.last(s.player())), idsOf(ahead, behind), Component.literal("the presser, in combat, sees his own"));
			PatrolMarksPayload theirs = s.last(friend.player());
			helper.assertValueEqual(ids(theirs), idsOf(ahead, behind), Component.literal("the friend sees the same marks, round the presser"));
			helper.assertValueEqual(theirs.session(), s.last(s.player()).session(), Component.literal("of the same session"));
			helper.assertValueEqual(theirs.ticksLeft(), 120, Component.literal("for the same 6 s"));
			helper.assertTrue(s.to(tooFar.player()).isEmpty(), "16.1 blocks: nothing");
			helper.assertTrue(s.to(fighting.player()).isEmpty(), "a player in combat: nothing");
			// Later looks go to the friend too; the one who came close after the press is not a viewer
			late.player().snapTo(s.x + 1, SKY, s.z + 1);
			s.advance(5);
			helper.assertValueEqual(s.to(friend.player()).size(), 2, Component.literal("the friend gets the next look"));
			helper.assertTrue(s.to(late.player()).isEmpty(), "a viewer is chosen at the press");
			// And the end reaches him
			s.advance(115);
			helper.assertTrue(s.last(friend.player()).marks().isEmpty(), "told to forget at the end");
		});
		helper.succeed();
	}

	/** A new press replaces the old session: the old viewers who are not in the new one are told to forget it. */
	@GameTest
	public void aNewPressReplacesTheOldSession(GameTestHelper helper) {
		scene(helper, s -> {
			TestUtil.Connected friend = s.add(5, 0);
			s.zombie(8, 0, 0);
			s.press(s.player());
			int old = Patrol.sessionIdOf(s.player().getUUID());
			helper.assertFalse(s.last(friend.player()).marks().isEmpty(), "the friend sees it");
			friend.player().snapTo(s.x + 60, SKY, s.z);
			CooldownService.resetAll(s.player());
			s.press(s.player());
			int fresh = Patrol.sessionIdOf(s.player().getUUID());
			helper.assertTrue(fresh != old, "a new session");
			helper.assertValueEqual(Patrol.sessions(), 1, Component.literal("one per presser"));
			PatrolMarksPayload forgotten = s.last(friend.player());
			helper.assertTrue(forgotten.session() == old && forgotten.marks().isEmpty(), "the friend who is out of reach is told to forget the old one");
			helper.assertValueEqual(Patrol.viewersOf(s.player().getUUID()).size(), 1, Component.literal("only the presser sees the new one"));
			// A friend who is in both is not cleared
			friend.player().snapTo(s.x + 5, SKY, s.z);
			CooldownService.resetAll(s.player());
			s.press(s.player());
			s.sent.clear();
			s.press(s.player());
			helper.assertValueEqual(s.to(friend.player()).stream().filter(PatrolMarksPayload -> PatrolMarksPayload.marks().isEmpty()).count(), 0L,
				Component.literal("a friend of the next one too is sent no empty list"));
		});
		helper.succeed();
	}

	// ----- What ends a session

	/** The presser dies: the session ends at once and his viewers are told, whatever time was left. */
	@GameTest
	public void theSessionEndsWithThePressersDeath(GameTestHelper helper) {
		scene(helper, s -> {
			TestUtil.Connected friend = s.add(5, 0);
			s.zombie(8, 0, 0);
			s.press(s.player());
			s.advance(10);
			helper.assertTrue(Patrol.active(s.player().getUUID()), "running");
			s.player().kill(s.level);
			helper.assertFalse(s.player().isAlive(), "dead");
			helper.assertFalse(Patrol.active(s.player().getUUID()), "the session is over");
			helper.assertTrue(s.last(friend.player()).marks().isEmpty(), "and the friend was told");
			s.advance(5);
			helper.assertTrue(s.to(friend.player()).getLast().marks().isEmpty(), "no more marks after the death");
		});
		helper.succeed();
	}

	/**
	 * A second presser leaves: his session ends and his viewers are told, while the first presser's goes on; a viewer who leaves is
	 * dropped from the session he was in and the session goes on.
	 */
	@GameTest
	public void theSessionEndsWhenThePresserLeaves(GameTestHelper helper) {
		scene(helper, s -> {
			TestUtil.Connected friend = s.add(5, 0);
			TestUtil.Connected leaver = s.add(-5, 0);
			TestUtil.Connected second = s.add(10, 0);
			s.wearAsAllowed(second.player());
			s.zombie(8, 0, 0);
			s.press(s.player());
			helper.assertValueEqual(Patrol.viewersOf(s.player().getUUID()).size(), 4, Component.literal("everyone within 16 blocks and the presser"));
			UUID gone = leaver.player().getUUID();
			s.leave(leaver);
			helper.assertFalse(Patrol.viewersOf(s.player().getUUID()).contains(gone), "a viewer who left is dropped");
			helper.assertTrue(Patrol.active(s.player().getUUID()), "and the session goes on");
			s.advance(5);
			helper.assertFalse(s.last(friend.player()).marks().isEmpty(), "the others still see it");
			// The second presser's own session, then his leave
			s.press(second.player());
			int secondsSession = Patrol.sessionIdOf(second.player().getUUID());
			helper.assertValueEqual(Patrol.sessions(), 2, Component.literal("two sessions"));
			UUID id = second.player().getUUID();
			s.leave(second);
			helper.assertFalse(Patrol.active(id), "the presser who left has no session");
			helper.assertTrue(Patrol.active(s.player().getUUID()), "the other's goes on");
			PatrolMarksPayload told = s.to(friend.player()).stream().filter(p -> p.session() == secondsSession).reduce((first, last) -> last).orElseThrow();
			helper.assertTrue(told.marks().isEmpty(), "the friend was told to forget the session of the one who left");
		});
		helper.succeed();
	}

	/** The presser goes to another world: the session ends and its viewers are told. */
	@GameTest
	public void theSessionEndsWithAChangeOfWorld(GameTestHelper helper) {
		scene(helper, s -> {
			ServerLevel nether = s.server.getLevel(Level.NETHER);
			helper.assertTrue(nether != null, "the nether is there");
			TestUtil.Connected friend = s.add(5, 0);
			s.zombie(8, 0, 0);
			s.press(s.player());
			helper.assertTrue(Patrol.active(s.player().getUUID()), "running");
			try {
				s.player().teleportTo(nether, 0.5, SKY, 0.5, Set.of(), 0F, 0F, true);
				helper.assertTrue(s.player().level() == nether, "in the nether");
				helper.assertFalse(Patrol.active(s.player().getUUID()), "the session ended with the change of world");
				helper.assertTrue(s.last(friend.player()).marks().isEmpty(), "and the friend was told");
			} finally {
				s.player().teleportTo(s.level, s.x, SKY, s.z, Set.of(), 0F, 0F, true);
			}
		});
		helper.succeed();
	}

	/**
	 * A viewer who dies, and one who goes to another world, is dropped from a session that goes on: each is sent the empty list of the
	 * session once and no look after it, while the others still get the marks. The mark of an entity id is of one world only.
	 */
	@GameTest
	public void aViewerWhoDiesOrChangesWorldIsDropped(GameTestHelper helper) {
		scene(helper, s -> {
			ServerLevel nether = s.server.getLevel(Level.NETHER);
			helper.assertTrue(nether != null, "the nether is there");
			TestUtil.Connected dying = s.add(4, 0);
			TestUtil.Connected travelling = s.add(-4, 0);
			TestUtil.Connected staying = s.add(0, 4);
			s.zombie(8, 0, 0);
			s.press(s.player());
			int session = Patrol.sessionIdOf(s.player().getUUID());
			helper.assertValueEqual(Patrol.viewersOf(s.player().getUUID()).size(), 4, Component.literal("the presser and three friends"));
			try {
				dying.player().kill(s.level);
				helper.assertFalse(dying.player().isAlive(), "dead");
				travelling.player().teleportTo(nether, 0.5, SKY, 0.5, Set.of(), 0F, 0F, true);
				helper.assertTrue(travelling.player().level() == nether, "in the nether");
				helper.assertTrue(Patrol.active(s.player().getUUID()), "the presser's session goes on");
				int dyingBefore = s.to(dying.player()).size();
				int travellingBefore = s.to(travelling.player()).size();
				s.advance(5);
				for (TestUtil.Connected dropped : List.of(dying, travelling)) {
					List<PatrolMarksPayload> told = s.to(dropped.player());
					String who = dropped == dying ? "the dead viewer" : "the viewer in the nether";
					helper.assertValueEqual(told.size(), (dropped == dying ? dyingBefore : travellingBefore) + 1, Component.literal(who + ": told once at the look"));
					helper.assertTrue(told.getLast().marks().isEmpty() && told.getLast().session() == session, who + ": the empty list of the session");
				}
				helper.assertFalse(Patrol.viewersOf(s.player().getUUID()).contains(dying.player().getUUID()), "the dead one is out of the session");
				helper.assertFalse(Patrol.viewersOf(s.player().getUUID()).contains(travelling.player().getUUID()), "and the one in the nether");
				helper.assertValueEqual(Patrol.viewersOf(s.player().getUUID()).size(), 2, Component.literal("the presser and the one who stayed remain"));
				int dyingAfter = s.to(dying.player()).size();
				int travellingAfter = s.to(travelling.player()).size();
				s.advance(10);
				helper.assertValueEqual(s.to(dying.player()).size(), dyingAfter, Component.literal("nothing more to the dead"));
				helper.assertValueEqual(s.to(travelling.player()).size(), travellingAfter, Component.literal("nothing more to the one in the nether"));
				helper.assertFalse(s.last(staying.player()).marks().isEmpty(), "the one who stayed still sees the marks");
				helper.assertFalse(s.last(s.player()).marks().isEmpty(), "and so does the presser");
			} finally {
				travelling.player().teleportTo(s.level, s.x - 4, SKY, s.z, Set.of(), 0F, 0F, true);
			}
		});
		helper.succeed();
	}

	// ----- The tell

	private static List<ClientboundLevelParticlesPacket> moon(List<Object> sent) {
		return TestUtil.Connected.only(sent, ClientboundLevelParticlesPacket.class).stream().filter(packet -> packet.particle() instanceof DustParticleOptions dust
			&& Math.abs(dust.getColor().x() - 0xB9 / 255.0F) < 0.01F && Math.abs(dust.getColor().y() - 0xC6 / 255.0F) < 0.01F
			&& Math.abs(dust.getColor().z() - 0xF2 / 255.0F) < 0.01F).toList();
	}

	/**
	 * The press gives the presser away: a ring of moon dust at his feet (24 points, 1.2 blocks out) and a low small bell that carries 24
	 * blocks (volume 1.5), seen and heard by a player near; then for the 6 s moon sparks circle over his head every second tick.
	 */
	@GameTest
	public void thePressGivesThePresserAway(GameTestHelper helper) {
		scene(helper, s -> {
			TestUtil.Connected watcher = s.add(10, 0, 10);
			watcher.sent();
			s.press(s.player());
			List<Object> sent = watcher.sent();
			List<ClientboundLevelParticlesPacket> ring = moon(sent);
			helper.assertValueEqual(ring.size(), 24, Component.literal("a ring of 24 points"));
			for (ClientboundLevelParticlesPacket point : ring) {
				double across = Math.hypot(point.x() - s.player().getX(), point.z() - s.player().getZ());
				helper.assertTrue(Math.abs(across - 1.2) < 0.01 && point.y() > s.player().getY() && point.y() < s.player().getY() + 0.5, "a point of the ring: " + across);
			}
			List<ClientboundSoundPacket> bells = TestUtil.Connected.only(sent, ClientboundSoundPacket.class).stream()
				.filter(packet -> packet.getSound().value().location().equals(SoundEvents.NOTE_BLOCK_BELL.value().location())).toList();
			helper.assertValueEqual(bells.size(), 1, Component.literal("one bell"));
			helper.assertTrue(bells.getFirst().getPitch() < 1.0F, "low");
			helper.assertValueEqual(Math.round(bells.getFirst().getVolume() * 16.0F), 24, Component.literal("heard 24 blocks"));
			// The sparks over the head
			double head = s.player().getY() + s.player().getBbHeight();
			Set<Long> angles = new HashSet<>();
			int sparks = 0;
			for (int tick = 1; tick <= 120; tick++) {
				s.advance(1);
				for (ClientboundLevelParticlesPacket packet : moon(watcher.sent())) {
					helper.assertTrue(packet.y() > head && packet.y() < head + 1.0, "over the head, not at the feet: " + (packet.y() - s.player().getY()));
					angles.add(Math.round(Math.toDegrees(Math.atan2(packet.z() - s.player().getZ(), packet.x() - s.player().getX())) / 10.0));
					sparks++;
				}
			}
			helper.assertTrue(sparks >= 100, "sparks all through the 6 s: " + sparks);
			helper.assertTrue(angles.size() >= 12, "and they circle: " + angles.size() + " places");
			helper.assertFalse(Patrol.active(s.player().getUUID()), "the session is over");
			s.advance(20);
			helper.assertTrue(moon(watcher.sent()).isEmpty(), "and the sparks stop");
		});
		helper.succeed();
	}

	// ----- The files and the wire

	/** The reach, the time, the count and the friends' distance are params of the file, not constants of the code. */
	@GameTest
	public void theNumbersAreTheFilesParams(GameTestHelper helper) {
		TestUtil.withTable(table -> TestUtil.withParams(table, "patrol", Map.of("ticks", 40F, "radius", 10F, "vertical", 3F, "max_marks", 2F,
			"friend_radius", 4F, "refresh_ticks", 2F)), () -> scene(helper, s -> {
			TestUtil.Connected near = s.add(3, 0);
			TestUtil.Connected far = s.add(5, 0);
			Zombie a = s.zombie(2, 0, 0);
			Zombie b = s.zombie(4, 0, 0);
			Zombie c = s.zombie(6, 0, 0);
			Zombie high = s.zombie(0, 4, 3);
			Zombie wide = s.zombie(11, 0, 0);
			s.press(s.player());
			helper.assertValueEqual(ids(s.last(s.player())), idsOf(a, b), Component.literal("max_marks 2: the two nearest"));
			helper.assertFalse(ids(s.last(s.player())).containsAll(idsOf(c, high, wide)), "the others stay out");
			helper.assertValueEqual(s.last(s.player()).ticksLeft(), 40, Component.literal("ticks 40"));
			helper.assertFalse(s.to(near.player()).isEmpty(), "a friend at 3 is within 4");
			helper.assertTrue(s.to(far.player()).isEmpty(), "one at 5 is not");
			s.advance(1);
			helper.assertValueEqual(s.to(s.player()).size(), 1, Component.literal("refresh_ticks 2: no look at tick 1"));
			s.advance(1);
			helper.assertValueEqual(s.to(s.player()).size(), 2, Component.literal("and one at tick 2"));
			s.advance(38);
			helper.assertFalse(Patrol.active(s.player().getUUID()), "over at 40");
		}));
		helper.succeed();
	}

	/**
	 * max_marks above what a payload can carry (a hand-edited file says 40) cannot break the wire: the enemies are held to one under the
	 * payload's cap of 32, the Warden still has its place, and the payload encodes.
	 */
	@GameTest
	public void maxMarksStaysUnderThePayloadCap(GameTestHelper helper) {
		TestUtil.withTable(table -> TestUtil.withParams(table, "patrol", Map.of("max_marks", 40F)), () -> scene(helper, s -> {
			for (int i = 0; i < 40; i++) s.zombie(2 + i % 20, 0, i / 20 * 2);
			Warden warden = s.spawn(EntityTypes.WARDEN, 0, 0, 12);
			s.press(s.player());
			PatrolMarksPayload told = s.last(s.player());
			helper.assertValueEqual(told.marks().size(), PatrolMarksPayload.MAX_MARKS, Component.literal("31 enemies and the Warden"));
			helper.assertTrue(told.marks().contains(new PatrolMarksPayload.Entry(warden.getId(), PatrolMarksPayload.WARDEN)), "the Warden has its place");
			helper.assertValueEqual(told.marks().stream().filter(entry -> entry.kind() == PatrolMarksPayload.ENEMY).count(), (long) PatrolMarksPayload.MAX_MARKS - 1,
				Component.literal("the enemies are held under the cap"));
			helper.assertValueEqual(TestUtil.streamRoundTrip(PatrolMarksPayload.STREAM_CODEC, told), told, Component.literal("and the payload goes over the wire"));
		}));
		helper.succeed();
	}

	/** The payload round-trips; one that claims more marks than the cap is refused on decode. */
	@GameTest
	public void thePayloadRoundTrips(GameTestHelper helper) {
		PatrolMarksPayload payload = new PatrolMarksPayload(7, 120, List.of(new PatrolMarksPayload.Entry(5, PatrolMarksPayload.ENEMY),
			new PatrolMarksPayload.Entry(900, PatrolMarksPayload.WARDEN)));
		helper.assertValueEqual(TestUtil.streamRoundTrip(PatrolMarksPayload.STREAM_CODEC, payload), payload, Component.literal("round trip"));
		PatrolMarksPayload empty = new PatrolMarksPayload(3, 0, List.of());
		helper.assertValueEqual(TestUtil.streamRoundTrip(PatrolMarksPayload.STREAM_CODEC, empty), empty, Component.literal("the empty end"));
		List<PatrolMarksPayload.Entry> many = new ArrayList<>();
		for (int i = 0; i <= PatrolMarksPayload.MAX_MARKS; i++) many.add(new PatrolMarksPayload.Entry(i, PatrolMarksPayload.ENEMY));
		boolean refused = false;
		try {
			io.netty.buffer.ByteBuf buf = io.netty.buffer.Unpooled.buffer();
			PatrolMarksPayload.STREAM_CODEC.encode(buf, new PatrolMarksPayload(1, 1, many));
			PatrolMarksPayload.STREAM_CODEC.decode(buf);
		} catch (RuntimeException e) {
			refused = true;
		}
		helper.assertTrue(refused, "more marks than the cap are refused");
		helper.succeed();
	}

	/** The press is told by a cue played to the presser alone, never by a line: the recorder of Cues sees ACK, the lang files hold no patrol line. */
	@GameTest
	public void pressPlaysTheAckCueAndSendsNoText(GameTestHelper helper) {
		List<Cue> heard = new ArrayList<>();
		BiConsumer<ServerPlayer, Cue> before = Cues.setRecorder((player, cue) -> heard.add(cue));
		try {
			scene(helper, s -> {
				s.zombie(4, 0, 0);
				DispatchReport report = s.press(s.player());
				helper.assertValueEqual(heard, List.of(Cue.ACK), Component.literal("the cue was played"));
				helper.assertValueEqual(report.cues(), List.of(Cue.ACK), Component.literal("and reported"));
				helper.assertValueEqual(report.line(), "", Component.literal("no action bar line"));
				helper.assertTrue(report.chat().isEmpty(), "no chat");
			});
		} finally {
			Cues.setRecorder(before);
		}
		try {
			for (String language : List.of("ru_ru", "en_us")) {
				String file = "assets/" + Veldar.MOD_ID + "/lang/" + language + ".json";
				JsonObject json = JsonParser.parseString(Files.readString(FabricLoader.getInstance().getModContainer(Veldar.MOD_ID).orElseThrow().findPath(file).orElseThrow(),
					StandardCharsets.UTF_8)).getAsJsonObject();
				helper.assertFalse(json.has("veldar.patrol.near") || json.has("veldar.patrol.quiet"), language + ": no patrol line is left");
			}
		} catch (java.io.IOException e) {
			throw new IllegalStateException(e);
		}
		helper.succeed();
	}

	private static List<String> steps(DispatchReport report) {
		return report.steps().stream().map(step -> step.power().getPath() + " " + step.outcome()).toList();
	}
}
