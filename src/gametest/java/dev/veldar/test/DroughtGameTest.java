package dev.veldar.test;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.ToLongFunction;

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
import net.minecraft.world.Difficulty;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.monster.Creeper;
import net.minecraft.world.entity.monster.Ghast;
import net.minecraft.world.entity.monster.skeleton.Skeleton;
import net.minecraft.world.entity.monster.zombie.Zombie;
import net.minecraft.world.entity.projectile.arrow.Arrow;
import net.minecraft.world.entity.projectile.hurtingprojectile.LargeFireball;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.Vec3;

import net.fabricmc.fabric.api.gametest.v1.GameTest;

import dev.veldar.combat.DamageHooks;
import dev.veldar.data.MasterEntry;
import dev.veldar.data.MasterRegistry;
import dev.veldar.drought.Drought;
import dev.veldar.mana.ManaService;
import dev.veldar.mana.ManaStats;

/**
 * Сухота (0.2.11, docs/powers/dry_wind.md «Ступень 1», docs/dev/powers/dry_wind.md «Сухота»): what makes a counted hit (the
 * target of a swing charged to 0.9, a hit that lands, a mob), the stacks and their timer, the slowdown, the cut of what a
 * dried mob deals (and what it never cuts), the dried mob (smaller, takes a tenth more, before the caps), the drop paid once
 * per new mob and the half strength under the line, the ash a dying mob throws and its budget, and what the player sees and
 * hears. The scene is a real survival player of the player list who swings the sword through Player.attack; the charge of
 * the swing is set on the ticker (the attack speed is slowed to 0.2, so a full swing is 100 ticks and 0.895 and 0.905 are
 * 89 and 90), the game's clock for the stacks is a counter the test moves, and a scene passes only its own mobs. The two tests that
 * run over real ticks (the box of a dried mob, the scheduler) are on the game's own clock and let the mod's scheduler do the
 * passes. The numbers of the card are written out here again.
 */
public class DroughtGameTest {
	private static final Identifier DROUGHT = TestUtil.id("drought");
	// A swing charged for more than the whole delay of 100 ticks
	private static final int FULL = 100;
	private static final float EPS = 1.0E-4F;

	private static final Field TICKER = ticker();

	private static Field ticker() {
		try {
			Field field = LivingEntity.class.getDeclaredField("attackStrengthTicker");
			field.setAccessible(true);
			return field;
		} catch (ReflectiveOperationException e) {
			throw new IllegalStateException(e);
		}
	}

	/** The wielder: a real survival player with the sword at stage 1, mobs that stand still, the game's clock for the stacks. */
	private static final class Scene implements AutoCloseable {
		final GameTestHelper helper;
		final MinecraftServer server;
		final ServerLevel level;
		final TestUtil.Connected owner;
		long now = 100_000;
		// The mobs carrying stacks when the scene began (another test may have its own in flight)
		private final int carriersBefore = Drought.carriers();
		private final ToLongFunction<MinecraftServer> clockBefore;
		private final Difficulty difficulty;
		private final boolean pvp;
		private final List<Entity> spawned = new ArrayList<>();
		private final List<TestUtil.Connected> others = new ArrayList<>();

		Scene(GameTestHelper helper) {
			this(helper, true);
		}

		/** With manualClock false the stacks run on the server's own tick counter and the mod's scheduler does the passes. */
		Scene(GameTestHelper helper, boolean manualClock) {
			this.helper = helper;
			this.server = helper.getLevel().getServer();
			this.level = helper.getLevel();
			difficulty = server.getWorldData().getDifficulty();
			server.setDifficulty(Difficulty.NORMAL, true);
			pvp = server.getGameRules().get(GameRules.PVP);
			server.getGameRules().set(GameRules.PVP, true, server);
			clockBefore = manualClock ? Drought.setClock(s -> now) : null;
			Drought.resetBudget();
			owner = connect(3.5, 2.5);
			ServerPlayer p = player();
			p.setItemSlot(EquipmentSlot.MAINHAND, TestUtil.master(helper, "dry_wind", p.nameAndId(), 1));
			p.getAttribute(Attributes.ATTACK_SPEED).setBaseValue(0.2);
			ManaService.fill(p);
			owner.sent();
		}

		ServerPlayer player() {
			return owner.player();
		}

		/** The mobs carrying stacks that the scene added. */
		int carriers() {
			return Drought.carriers() - carriersBefore;
		}

		private TestUtil.Connected connect(double x, double z) {
			TestUtil.Connected c = TestUtil.connect(helper);
			ServerPlayer p = c.player();
			p.setGameMode(GameType.SURVIVAL);
			p.connection.handleAcceptPlayerLoad(new ServerboundPlayerLoadedPacket());
			Vec3 at = helper.absoluteVec(new Vec3(x, 1, z));
			p.snapTo(at.x, at.y, at.z);
			p.setOnGround(true);
			return c;
		}

		/** Another survival player of the list at this place. */
		TestUtil.Connected add(double x, double z) {
			TestUtil.Connected c = connect(x, z);
			others.add(c);
			return c;
		}

		<T extends Entity> T spawn(EntityType<T> type, double x, double z) {
			T entity = type.create(level, EntitySpawnReason.COMMAND);
			Vec3 at = helper.absoluteVec(new Vec3(x, 1, z));
			entity.snapTo(at.x, at.y, at.z);
			if (entity instanceof Mob mob) {
				mob.setNoAi(true);
				// Nobody is near in a test world: a mob that is not kept would despawn at its first tick
				mob.setPersistenceRequired();
			}
			level.addFreshEntity(entity);
			spawned.add(entity);
			return entity;
		}

		/** A zombie that stands still and takes a thousand hits. */
		Zombie zombie(double x, double z) {
			Zombie zombie = spawn(EntityTypes.ZOMBIE, x, z);
			zombie.getAttribute(Attributes.MAX_HEALTH).setBaseValue(1000.0);
			zombie.setHealth(1000.0F);
			return zombie;
		}

		/** One swing at the mob with this charge on the ticker, past its time of invulnerability. */
		void swing(Mob mob, int ticker) {
			set(player(), ticker);
			mob.damageCooldownTime = 0;
			player().attack(mob);
		}

		void hit(Mob mob) {
			swing(mob, FULL);
		}

		void hits(Mob mob, int n) {
			for (int i = 0; i < n; i++) hit(mob);
		}

		/** The clock moves and the scene's mobs get their pass (the mobs of a test on the game's clock are not touched). */
		void advance(long ticks) {
			now += ticks;
			Drought.pass(server, spawned::contains);
		}

		@Override
		public void close() {
			for (Entity entity : spawned) {
				if (entity instanceof Mob mob) Drought.clear(mob);
				entity.discard();
			}
			for (ItemEntity item : level.getEntitiesOfClass(ItemEntity.class, new AABB(helper.absoluteVec(new Vec3(4, 2, 4)), helper.absoluteVec(new Vec3(4, 2, 4))).inflate(12))) {
				item.discard();
			}
			for (TestUtil.Connected c : others) {
				ManaTestUtil.done(c.player());
				c.leave();
			}
			ManaTestUtil.done(player());
			owner.leave();
			server.getGameRules().set(GameRules.PVP, pvp, server);
			server.setDifficulty(difficulty, true);
			if (clockBefore != null) Drought.setClock(clockBefore);
		}
	}

	private static void set(ServerPlayer player, int ticks) {
		try {
			TICKER.setInt(player, ticks);
		} catch (IllegalAccessException e) {
			throw new IllegalStateException(e);
		}
	}

	private interface Case {
		void run(Scene s);
	}

	private static void scene(GameTestHelper helper, Case body) {
		TestUtil.withMasters(helper, () -> {
			Scene s = new Scene(helper);
			try {
				body.run(s);
			} finally {
				s.close();
			}
		}, "dry_wind");
	}

	private static void near(GameTestHelper helper, double actual, double expected, double eps, String what) {
		helper.assertTrue(Math.abs(actual - expected) <= eps, what + ": " + actual + ", expected " + expected);
	}

	// ----- A counted hit

	/**
	 * A full hit at a zombie lays one stack and pays the drop once, 0.40 of the reserve of 10; the stack holds 8 s; the zombie is
	 * 3% slower; there is no vanilla effect on either of them.
	 */
	@GameTest(skyAccess = true, padding = 4)
	public void aFullHitLaysAStack(GameTestHelper helper) {
		scene(helper, s -> {
			Zombie z = s.zombie(5.5, 2.5);
			double speed = z.getAttributeValue(Attributes.MOVEMENT_SPEED);
			helper.assertValueEqual(Drought.stacks(z), 0, Component.literal("clean"));
			s.hit(z);
			helper.assertValueEqual(Drought.stacks(z), 1, Component.literal("one stack"));
			helper.assertValueEqual(s.carriers(), 1, Component.literal("one mob carries"));
			helper.assertValueEqual(ManaService.centi(s.player()), 960, Component.literal("the drop of 0.40 is paid"));
			helper.assertValueEqual(ManaStats.spentCenti(s.player().getUUID(), DROUGHT), 40L, Component.literal("and counted"));
			helper.assertValueEqual(Drought.expires(z), s.now + 160, Component.literal("8 s from now"));
			helper.assertTrue(Drought.paidBy(z, s.player()), "the zombie is in his set");
			near(helper, z.getAttributeValue(Attributes.MOVEMENT_SPEED), speed * 0.97, 1.0E-9, "3% slower");
			helper.assertFalse(Drought.dried(z), "not dried");
			helper.assertTrue(z.getActiveEffects().isEmpty() && s.player().getActiveEffects().isEmpty(), "no vanilla effect");
		});
		helper.succeed();
	}

	/** The charge must be 0.9: 0.895 lays nothing and takes nothing, 0.905 counts. The server reads the charge itself. */
	@GameTest(skyAccess = true, padding = 4)
	public void theSwingMustBeChargedToNineTenths(GameTestHelper helper) {
		scene(helper, s -> {
			Zombie z = s.zombie(5.5, 2.5);
			set(s.player(), 89);
			helper.assertTrue(Math.abs(s.player().getAttackStrengthScale(0.5F) - 0.895F) < 1.0E-5F, "the ticker reads 0.895: " + s.player().getAttackStrengthScale(0.5F));
			s.swing(z, 89);
			helper.assertValueEqual(Drought.stacks(z), 0, Component.literal("0.895: nothing"));
			helper.assertValueEqual(ManaService.centi(s.player()), 1000, Component.literal("and nothing paid"));
			s.swing(z, 85);
			helper.assertValueEqual(Drought.stacks(z), 0, Component.literal("0.855"));
			s.swing(z, 10);
			helper.assertValueEqual(Drought.stacks(z), 0, Component.literal("a quick poke"));
			s.swing(z, 90);
			helper.assertValueEqual(Drought.stacks(z), 1, Component.literal("0.905: counts"));
			helper.assertValueEqual(ManaService.centi(s.player()), 960, Component.literal("and pays"));
		});
		helper.succeed();
	}

	/** Five stacks at most; at the fifth the zombie is dried: a fifth smaller (its box too), a tenth more from everything. */
	@GameTest(skyAccess = true, padding = 4)
	public void theFifthStackDriesTheMob(GameTestHelper helper) {
		scene(helper, s -> {
			Zombie z = s.zombie(5.5, 2.5);
			double speed = z.getAttributeValue(Attributes.MOVEMENT_SPEED);
			s.hits(z, 4);
			helper.assertValueEqual(Drought.stacks(z), 4, Component.literal("four"));
			helper.assertFalse(Drought.dried(z), "not yet");
			near(helper, z.getAttributeValue(Attributes.SCALE), 1.0, 1.0E-9, "full size");
			s.hit(z);
			helper.assertValueEqual(Drought.stacks(z), 5, Component.literal("five"));
			helper.assertTrue(Drought.dried(z), "dried");
			near(helper, z.getAttributeValue(Attributes.SCALE), 0.8, 1.0E-9, "a fifth smaller");
			near(helper, z.getAttributeValue(Attributes.MOVEMENT_SPEED), speed * 0.85, 1.0E-9, "15% slower");
			s.hits(z, 3);
			helper.assertValueEqual(Drought.stacks(z), 5, Component.literal("never a sixth"));
			helper.assertValueEqual(ManaService.centi(s.player()), 960, Component.literal("eight hits, one drop"));
			// A tenth more from everything
			float before = z.getHealth();
			z.damageCooldownTime = 0;
			z.hurtServer(s.level, s.level.damageSources().generic(), 10.0F);
			near(helper, before - z.getHealth(), 11.0, EPS, "10 becomes 11");
			z.damageCooldownTime = 0;
			before = z.getHealth();
			z.hurtServer(s.level, s.level.damageSources().magic(), 5.0F);
			near(helper, before - z.getHealth(), 5.5, EPS, "a poison tick as well");
			// The stacks and the look go back when the time is up
			s.advance(160);
			helper.assertValueEqual(Drought.stacks(z), 0, Component.literal("gone"));
			near(helper, z.getAttributeValue(Attributes.SCALE), 1.0, 1.0E-9, "full size again");
			near(helper, z.getAttributeValue(Attributes.MOVEMENT_SPEED), speed, 1.0E-9, "full speed");
			helper.assertFalse(z.getAttribute(Attributes.MOVEMENT_SPEED).hasModifier(Drought.SLOW) || z.getAttribute(Attributes.SCALE).hasModifier(Drought.DRIED), "no modifier left");
			before = z.getHealth();
			z.damageCooldownTime = 0;
			z.hurtServer(s.level, s.level.damageSources().generic(), 10.0F);
			near(helper, before - z.getHealth(), 10.0, EPS, "10 is 10 again");
		});
		helper.succeed();
	}

	@GameTest(skyAccess = true, padding = 4)
	public void witheringExecutesAtTheThresholdAndSpreadsOnce(GameTestHelper helper) {
		scene(helper, s -> {
			Zombie target = s.zombie(5.5, 2.5);
			Zombie receiver = s.zombie(6.5, 2.5);
			s.hits(target, 4);
			ServerPlayer fifth = s.add(3.5, 3.5).player();
			dev.veldar.master.MasterService.allow(s.server, TestUtil.id("dry_wind"), fifth.nameAndId());
			fifth.setItemSlot(EquipmentSlot.MAINHAND, s.player().getMainHandItem().copy());
			fifth.getAttribute(Attributes.ATTACK_SPEED).setBaseValue(0.2);
			ManaService.fill(fifth);
			set(fifth, FULL);
			target.damageCooldownTime = 0;
			fifth.attack(target);
			s.hit(target); // Another player hits after the fifth stack.
			target.setHealth(250);
			s.advance(19);
			near(helper, target.getHealth(), 250, EPS, "still alive before the due tick");
			s.advance(1);
			helper.assertFalse(target.isAlive(), "exactly 25% was lethal at the due tick");
			helper.assertTrue(target.getKillCredit() == fifth, "normal vanilla kill credit belongs to the fifth hitter, even after a later hit");
			helper.assertTrue(Drought.stacks(receiver) == 2, "death spread one packet of two stacks");
			s.advance(20);
			helper.assertTrue(Drought.stacks(receiver) == 2, "later passes do not spread a second packet");
		});
		helper.succeed();
	}

	@GameTest(skyAccess = true, padding = 4)
	public void aboveThresholdWitheringIsLimitedAndDoesNotRearm(GameTestHelper helper) {
		scene(helper, s -> {
			Zombie target = s.zombie(5.5, 2.5);
			s.hits(target, 5);
			target.setHealth(251);
			s.advance(20);
			near(helper, target.getHealth(), 247, EPS, "only four damage, without the 10% dried bonus");
			s.hit(target);
			float afterHit = target.getHealth();
			s.advance(20);
			near(helper, target.getHealth(), afterHit, EPS, "the sixth swing did not rearm withering");

			Zombie ordinary = s.zombie(5.5, 4.5);
			ordinary.getAttribute(Attributes.MAX_HEALTH).setBaseValue(20);
			ordinary.setHealth(7);
			Drought.lay(ordinary, 5);
			s.advance(20);
			near(helper, ordinary.getHealth(), 5, EPS, "the damage of an unowned fifth stack is also capped at 10% max health");
		});
		helper.succeed();
	}

	@GameTest(skyAccess = true, padding = 4)
	public void deathUnloadAndWeakHitCancelPendingWithering(GameTestHelper helper) {
		scene(helper, s -> {
			Zombie early = s.zombie(5.5, 2.5);
			Zombie receiver = s.zombie(6.5, 2.5);
			s.hits(early, 5);
			early.kill(s.level);
			helper.assertTrue(Drought.stacks(receiver) == 2, "early death still spreads");

			Zombie unloading = s.zombie(5.5, 3.5);
			s.hits(unloading, 5);
			unloading.setHealth(250);
			unloading.setRemoved(Entity.RemovalReason.UNLOADED_TO_CHUNK);
			Zombie weak = s.zombie(5.5, 4.0);
			s.hits(weak, 5);
			ManaService.set(s.player(), 0);
			s.hit(s.zombie(5.5, 5.0)); // The refused first drop sets the existing weak flag.
			s.hit(weak);
			weak.setHealth(250);
			s.advance(20);
			helper.assertTrue(Drought.stacks(receiver) == 2, "early death spread only once");
			helper.assertTrue(unloading.getHealth() == 250 && Drought.stacks(unloading) == 0, "unloaded mob was forgotten");
			helper.assertTrue(weak.getHealth() == 250 && Drought.weak(weak) && Drought.dried(weak),
				"a weak follow-up canceled the kill and kept the existing passive stats");
		});
		helper.succeed();
	}

	@GameTest(skyAccess = true, padding = 4)
	public void ashAtFiveUsesTheRealKillerAndPeacefulTargetsSurvive(GameTestHelper helper) {
		scene(helper, s -> {
			Zombie original = s.zombie(5.5, 2.5);
			Zombie middle = s.zombie(8.5, 2.5);
			Zombie receiver = s.zombie(11.5, 2.5);
			var cow = s.spawn(EntityTypes.COW, 5.5, 3.5);
			Drought.lay(original, 3);
			Drought.lay(middle, 1);
			Drought.lay(receiver, 3);
			Drought.lay(cow, 5);
			cow.setHealth(2);
			receiver.setHealth(250);
			original.hurtServer(s.level, s.level.damageSources().playerAttack(s.player()), 2000);
			helper.assertTrue(Drought.stacks(middle) == 3 && Drought.stacks(receiver) == 3, "the first death reaches only the middle mob");
			middle.kill(s.level);
			helper.assertTrue(Drought.stacks(receiver) == 5 && !Drought.paidBy(receiver, s.player()), "free ash reached five through the middle mob");
			s.advance(20);
			helper.assertTrue(!receiver.isAlive() && receiver.getKillCredit() == s.player(), "free ash attributed the kill");
			helper.assertTrue(cow.getHealth() == 2, "passive stacks never execute a peaceful mob");
		});
		helper.succeed();
	}

	/** The extra tenth comes before the ceilings: a cap that follows still caps. */
	@GameTest(skyAccess = true, padding = 4)
	public void theBonusComesBeforeTheCaps(GameTestHelper helper) {
		scene(helper, s -> {
			Zombie z = s.zombie(5.5, 2.5);
			s.hits(z, 5);
			try (DamageHooks.Registration cap = DamageHooks.register(DamageHooks.Stage.AFTER_ARMOR, DamageHooks.ORDER_CAP, "test_cap", (victim, source, amount) -> Math.min(amount, 2.0F))) {
				float before = z.getHealth();
				z.damageCooldownTime = 0;
				z.hurtServer(s.level, s.level.damageSources().generic(), 10.0F);
				near(helper, before - z.getHealth(), 2.0, EPS, "11 is capped to 2");
			}
			// ...and a hook that adds more than the bonus is not capped by it: the order of the chain is the bonus place
			helper.assertTrue(DamageHooks.names(DamageHooks.Stage.AFTER_ARMOR).indexOf("drought_dried") < DamageHooks.names(DamageHooks.Stage.AFTER_ARMOR).indexOf("mace_cap"), "the bonus is ahead of the cap");
			helper.assertTrue(DamageHooks.names(DamageHooks.Stage.PRE_ARMOR).contains("drought_cut"), "the cut stands before the armor");
		});
		helper.succeed();
	}

	/** Each counted hit makes the 8 s again; at 160 ticks without one every stack falls off, with the modifiers. */
	@GameTest(skyAccess = true, padding = 4)
	public void theTimerIsRefreshedAndRunsOut(GameTestHelper helper) {
		scene(helper, s -> {
			Zombie z = s.zombie(5.5, 2.5);
			double speed = z.getAttributeValue(Attributes.MOVEMENT_SPEED);
			s.hit(z);
			s.advance(100);
			helper.assertValueEqual(Drought.stacks(z), 1, Component.literal("100 ticks: still there"));
			s.hit(z);
			helper.assertValueEqual(Drought.expires(z), s.now + 160, Component.literal("refreshed by the hit"));
			s.advance(159);
			helper.assertValueEqual(Drought.stacks(z), 2, Component.literal("159 ticks after the second hit: both stacks hold"));
			s.advance(1);
			helper.assertValueEqual(Drought.stacks(z), 0, Component.literal("160: all fall off"));
			helper.assertValueEqual(s.carriers(), 0, Component.literal("and the mob is forgotten"));
			near(helper, z.getAttributeValue(Attributes.MOVEMENT_SPEED), speed, 1.0E-9, "full speed");
			helper.assertFalse(Drought.paidBy(z, s.player()), "and no longer in his set");
		});
		helper.succeed();
	}

	/** The target of the swing gets the stack; the ones the sweep touches do not. */
	@GameTest(skyAccess = true, padding = 4)
	public void aSweepVictimGetsNothing(GameTestHelper helper) {
		scene(helper, s -> {
			Zombie target = s.zombie(5.5, 2.5);
			Zombie bystander = s.zombie(5.5, 3.5);
			s.hit(target);
			helper.assertTrue(bystander.getHealth() < bystander.getMaxHealth(), "the sweep hit the second zombie: " + bystander.getHealth());
			helper.assertValueEqual(Drought.stacks(target), 1, Component.literal("the target"));
			helper.assertValueEqual(Drought.stacks(bystander), 0, Component.literal("the sweep victim"));
			helper.assertValueEqual(ManaService.centi(s.player()), 960, Component.literal("one drop"));
			// The other way round, the second zombie is the target now
			s.hit(bystander);
			helper.assertValueEqual(Drought.stacks(bystander), 1, Component.literal("a target of its own"));
			helper.assertValueEqual(ManaService.centi(s.player()), 920, Component.literal("a new mob pays again"));
		});
		helper.succeed();
	}

	/** Not a player, not an armor stand; any mob else, an enemy or not. */
	@GameTest(skyAccess = true, padding = 4)
	public void onlyMobsCarryStacks(GameTestHelper helper) {
		scene(helper, s -> {
			ServerPlayer victim = s.add(5.5, 2.5).player();
			set(s.player(), FULL);
			s.player().attack(victim);
			set(s.player(), FULL);
			s.player().attack(victim);
			helper.assertValueEqual(s.carriers(), 0, Component.literal("a player carries nothing"));
			var stand = s.spawn(EntityTypes.ARMOR_STAND, 5.5, 4.5);
			set(s.player(), FULL);
			s.player().attack(stand);
			helper.assertValueEqual(s.carriers(), 0, Component.literal("an armor stand neither"));
			helper.assertValueEqual(ManaService.centi(s.player()), 1000, Component.literal("and nothing was paid"));
			for (EntityType<? extends Mob> type : List.of(EntityTypes.VILLAGER, EntityTypes.COW, EntityTypes.WOLF, EntityTypes.IRON_GOLEM, EntityTypes.SKELETON, EntityTypes.BEE)) {
				Mob mob = s.spawn(type, 5.5, 3.5);
				mob.getAttribute(Attributes.MAX_HEALTH).setBaseValue(1000.0);
				mob.setHealth(1000.0F);
				s.hit(mob);
				helper.assertValueEqual(Drought.stacks(mob), 1, Component.literal(type.toShortString() + " counts: the player chose the target"));
			}
			helper.assertValueEqual(ManaService.centi(s.player()), 1000 - 6 * 40, Component.literal("each new mob paid its drop"));
		});
		helper.succeed();
	}

	/** The sword must answer to the player: a stranger's sword lays nothing (the guard refuses the swing). */
	@GameTest(skyAccess = true, padding = 4)
	public void aStrangersSwordLaysNothing(GameTestHelper helper) {
		scene(helper, s -> {
			Zombie z = s.zombie(5.5, 2.5);
			s.player().setItemSlot(EquipmentSlot.MAINHAND, TestUtil.master(helper, "dry_wind", TestUtil.player(), 1));
			s.hit(z);
			helper.assertValueEqual(Drought.stacks(z), 0, Component.literal("no stack"));
			helper.assertTrue(z.getHealth() == z.getMaxHealth(), "and not even a hit");
			s.player().setItemSlot(EquipmentSlot.MAINHAND, new ItemStack(Items.DIAMOND_SWORD));
			s.hit(z);
			helper.assertValueEqual(Drought.stacks(z), 0, Component.literal("a plain sword neither"));
			s.player().setItemSlot(EquipmentSlot.MAINHAND, ItemStack.EMPTY);
			s.hit(z);
			helper.assertValueEqual(Drought.stacks(z), 0, Component.literal("nor a hand"));
		});
		helper.succeed();
	}

	/** A flying mob is slower in the air too (FLYING_SPEED); a walking one has no such attribute and is left alone. */
	@GameTest(skyAccess = true, padding = 4)
	public void aFlyingMobIsSlowerInTheAirToo(GameTestHelper helper) {
		scene(helper, s -> {
			var bee = s.spawn(EntityTypes.BEE, 5.5, 2.5);
			bee.getAttribute(Attributes.MAX_HEALTH).setBaseValue(1000.0);
			bee.setHealth(1000.0F);
			helper.assertTrue(bee.getAttribute(Attributes.FLYING_SPEED) != null, "a bee has a flying speed");
			double walk = bee.getAttributeValue(Attributes.MOVEMENT_SPEED);
			double fly = bee.getAttributeValue(Attributes.FLYING_SPEED);
			s.hits(bee, 3);
			near(helper, bee.getAttributeValue(Attributes.MOVEMENT_SPEED), walk * 0.91, 1.0E-9, "3 stacks: walking 9% slower");
			near(helper, bee.getAttributeValue(Attributes.FLYING_SPEED), fly * 0.91, 1.0E-9, "and flying");
			s.advance(160);
			near(helper, bee.getAttributeValue(Attributes.FLYING_SPEED), fly, 1.0E-9, "both back");
			Zombie z = s.zombie(5.5, 4.5);
			helper.assertTrue(z.getAttribute(Attributes.FLYING_SPEED) == null, "a zombie has none");
			s.hit(z);
			helper.assertTrue(z.getAttribute(Attributes.FLYING_SPEED) == null, "and gets none");
		});
		helper.succeed();
	}

	/**
	 * Over a few real ticks the game turns the new scale into the mob's box: a dried zombie is 80% as wide, and back to the full
	 * width when its stacks are taken off.
	 */
	@GameTest(maxTicks = 60, skyAccess = true, padding = 4)
	public void aDriedMobsBoxShrinksInTheGame(GameTestHelper helper) {
		MasterRegistry registry = TestUtil.registry(helper);
		Identifier master = TestUtil.id("dry_wind");
		Optional<MasterEntry> saved = Optional.ofNullable(registry.entry(master));
		// On the game's own clock: the passes of the other scenes name their own mobs, so none of them runs out these stacks
		Scene s = new Scene(helper, false);
		Runnable done = () -> {
			s.close();
			registry.restore(master, saved.orElse(null));
		};
		try {
			Zombie z = s.zombie(5.5, 2.5);
			float width = z.getBbWidth();
			s.hits(z, 5);
			helper.runAfterDelay(4, () -> {
				try {
					near(helper, z.getBbWidth(), width * 0.8, 1.0E-4, "dried: the box is a fifth narrower");
					near(helper, z.getBbHeight(), 1.95 * 0.8, 1.0E-3, "and lower");
					Drought.clear(z);
					helper.runAfterDelay(4, () -> {
						try {
							near(helper, z.getBbWidth(), width, 1.0E-4, "the stacks off: the full width");
							helper.succeed();
						} finally {
							done.run();
						}
					});
				} catch (RuntimeException e) {
					done.run();
					throw e;
				}
			});
		} catch (RuntimeException e) {
			done.run();
			throw e;
		}
	}

	/** A pass that names other mobs runs out nothing of this one, whatever the clock says; one that names it does. */
	@GameTest(skyAccess = true, padding = 4)
	public void aPassNamesItsMobs(GameTestHelper helper) {
		scene(helper, s -> {
			Zombie z = s.zombie(5.5, 2.5);
			s.hit(z);
			s.now += 1_000;
			Drought.pass(s.server, mob -> false);
			helper.assertValueEqual(Drought.stacks(z), 1, Component.literal("a pass for no one: the stack holds"));
			Drought.pass(s.server, mob -> mob == z);
			helper.assertValueEqual(Drought.stacks(z), 0, Component.literal("a pass for it: the time is up"));
		});
		helper.succeed();
	}

	/**
	 * The mod's own scheduler runs the stacks out, with nobody calling pass: a zombie hit once on the game's clock holds its stack
	 * (and its slowdown, and its place in the wielder's set) for 100 ticks, and has none 170 ticks after the hit (the card says 8 s,
	 * the pass comes every two ticks); the scheduler's ash fell on the player meanwhile.
	 */
	@GameTest(maxTicks = 220, skyAccess = true, padding = 4)
	public void theSchedulerRunsTheStacksOut(GameTestHelper helper) {
		MasterRegistry registry = TestUtil.registry(helper);
		Identifier master = TestUtil.id("dry_wind");
		Optional<MasterEntry> saved = Optional.ofNullable(registry.entry(master));
		Scene s = new Scene(helper, false);
		Runnable done = () -> {
			s.close();
			registry.restore(master, saved.orElse(null));
		};
		try {
			Zombie z = s.zombie(5.5, 2.5);
			double speed = z.getAttributeValue(Attributes.MOVEMENT_SPEED);
			s.hit(z);
			helper.assertValueEqual(Drought.stacks(z), 1, Component.literal("one stack"));
			helper.assertValueEqual(Drought.expires(z), (long) s.server.getTickCount() + 160, Component.literal("on the game's clock: 8 s from now"));
			helper.runAfterDelay(30, () -> {
				try {
					helper.assertFalse(ash(s.owner.sent()).isEmpty(), "the scheduler's pass let the ash fall");
				} catch (RuntimeException e) {
					done.run();
					throw e;
				}
			});
			helper.runAfterDelay(100, () -> {
				try {
					helper.assertValueEqual(Drought.stacks(z), 1, Component.literal("100 ticks: the stack holds"));
					near(helper, z.getAttributeValue(Attributes.MOVEMENT_SPEED), speed * 0.97, 1.0E-9, "and the slowdown");
				} catch (RuntimeException e) {
					done.run();
					throw e;
				}
			});
			helper.runAfterDelay(170, () -> {
				try {
					helper.assertValueEqual(Drought.stacks(z), 0, Component.literal("170 ticks: the time is up, the stack is gone"));
					helper.assertValueEqual(Drought.expires(z), 0L, Component.literal("the mob is forgotten"));
					helper.assertFalse(Drought.paidBy(z, s.player()), "and out of the wielder's set");
					near(helper, z.getAttributeValue(Attributes.MOVEMENT_SPEED), speed, 1.0E-9, "full speed");
					helper.assertFalse(z.getAttribute(Attributes.MOVEMENT_SPEED).hasModifier(Drought.SLOW), "no modifier left");
					helper.succeed();
				} finally {
					done.run();
				}
			});
		} catch (RuntimeException e) {
			done.run();
			throw e;
		}
	}

	// ----- Bosses

	/** A boss gets three stacks at most, is never dried, but is cut and slowed as any; it pays its drop. */
	@GameTest(skyAccess = true, padding = 4)
	public void aBossHoldsThreeAndIsNeverDried(GameTestHelper helper) {
		scene(helper, s -> {
			var warden = s.spawn(EntityTypes.WARDEN, 5.5, 2.5);
			double speed = warden.getAttributeValue(Attributes.MOVEMENT_SPEED);
			s.hits(warden, 8);
			helper.assertValueEqual(Drought.stacks(warden), 3, Component.literal("three at most"));
			helper.assertFalse(Drought.dried(warden), "never dried");
			near(helper, warden.getAttributeValue(Attributes.SCALE), 1.0, 1.0E-9, "full size");
			near(helper, warden.getAttributeValue(Attributes.MOVEMENT_SPEED), speed * 0.91, 1.0E-9, "but slower: 9%");
			helper.assertValueEqual(ManaService.centi(s.player()), 960, Component.literal("one drop"));
			// Laid by the seam it is capped the same
			helper.assertValueEqual(Drought.lay(warden, 5), 3, Component.literal("the seam: capped at 3"));
		});
		helper.succeed();
	}

	// ----- What the dried mob deals

	private static ServerPlayer victim(Scene s, double x, double z) {
		ServerPlayer p = s.add(x, z).player();
		p.getInventory().clearContent();
		p.setHealth(20.0F);
		return p;
	}

	private static float lost(ServerPlayer victim, float before) {
		return before - victim.getHealth();
	}

	/** The blow of a dried zombie is 10 less 8% for each stack, whatever the stacks; an ordinary zombie's blow stays 10. */
	@GameTest(skyAccess = true, padding = 4)
	public void aDriedMobsBlowIsCut(GameTestHelper helper) {
		scene(helper, s -> {
			ServerPlayer victim = victim(s, 5.5, 2.5);
			Zombie z = s.zombie(5.5, 3.5);
			z.getAttribute(Attributes.ATTACK_DAMAGE).setBaseValue(10.0);
			float[] expected = {10.0F, 9.2F, 8.4F, 7.6F, 6.8F, 6.0F};
			for (int stacks = 0; stacks <= 5; stacks++) {
				Drought.clear(z);
				if (stacks > 0) Drought.lay(z, stacks);
				helper.assertValueEqual(Drought.stacks(z), stacks, Component.literal("stacks"));
				victim.setHealth(20.0F);
				victim.damageCooldownTime = 0;
				helper.assertTrue(z.doHurtTarget(s.level, victim), "the zombie struck");
				near(helper, lost(victim, 20.0F), expected[stacks], EPS, stacks + " stacks: the blow");
			}
		});
		helper.succeed();
	}

	/** Armor reduces the cut blow, not the other way round: the cut comes before the armor. */
	@GameTest(skyAccess = true, padding = 4)
	public void theCutComesBeforeTheArmor(GameTestHelper helper) {
		scene(helper, s -> {
			ServerPlayer victim = victim(s, 5.5, 2.5);
			victim.getAttribute(Attributes.ARMOR).setBaseValue(10.0);
			Zombie z = s.zombie(5.5, 3.5);
			z.getAttribute(Attributes.ATTACK_DAMAGE).setBaseValue(10.0);
			Drought.lay(z, 5);
			DamageSource source = s.level.damageSources().mobAttack(z);
			float cut = net.minecraft.world.damagesource.CombatRules.getDamageAfterAbsorb(victim, 6.0F, source, 10.0F, (float) victim.getAttributeValue(Attributes.ARMOR_TOUGHNESS));
			float uncut = net.minecraft.world.damagesource.CombatRules.getDamageAfterAbsorb(victim, 10.0F, source, 10.0F, (float) victim.getAttributeValue(Attributes.ARMOR_TOUGHNESS));
			victim.damageCooldownTime = 0;
			z.doHurtTarget(s.level, victim);
			near(helper, lost(victim, 20.0F), cut, EPS, "armor works on the cut 6");
			helper.assertTrue(cut < uncut, "and so it is less than armor on the whole 10: " + cut + " < " + uncut);
		});
		helper.succeed();
	}

	/** Only damage that names the dried mob is cut: poison, fire and magic, and the blow of another zombie, are not. */
	@GameTest(skyAccess = true, padding = 4)
	public void onlyWhatTheMobDealsIsCut(GameTestHelper helper) {
		scene(helper, s -> {
			ServerPlayer victim = victim(s, 5.5, 2.5);
			Zombie dried = s.zombie(5.5, 3.5);
			dried.getAttribute(Attributes.ATTACK_DAMAGE).setBaseValue(10.0);
			Zombie other = s.zombie(5.5, 4.5);
			other.getAttribute(Attributes.ATTACK_DAMAGE).setBaseValue(10.0);
			Drought.lay(dried, 5);
			for (DamageSource source : List.of(s.level.damageSources().magic(), s.level.damageSources().wither(), s.level.damageSources().onFire(),
				s.level.damageSources().inFire(), s.level.damageSources().generic())) {
				victim.setHealth(20.0F);
				victim.damageCooldownTime = 0;
				victim.hurtServer(s.level, source, 5.0F);
				float taken = lost(victim, 20.0F);
				helper.assertTrue(taken > 4.0F && taken <= 5.0F + EPS, source.type().msgId() + " is not cut: " + taken);
				helper.assertTrue(taken >= 4.99F || source.is(net.minecraft.tags.DamageTypeTags.IS_FIRE), source.type().msgId() + " is whole: " + taken);
			}
			victim.setHealth(20.0F);
			victim.damageCooldownTime = 0;
			helper.assertTrue(other.doHurtTarget(s.level, victim), "the other zombie struck");
			near(helper, lost(victim, 20.0F), 10.0, EPS, "another mob's blow is whole");
		});
		helper.succeed();
	}

	/** Its arrows are cut (the owner of an arrow is the shooter). */
	@GameTest(skyAccess = true, padding = 4)
	public void aDriedSkeletonsArrowIsCut(GameTestHelper helper) {
		scene(helper, s -> {
			ServerPlayer victim = victim(s, 5.5, 2.5);
			Skeleton skeleton = s.spawn(EntityTypes.SKELETON, 5.5, 3.5);
			Drought.lay(skeleton, 5);
			Arrow arrow = new Arrow(s.level, skeleton, new ItemStack(Items.ARROW), null);
			victim.damageCooldownTime = 0;
			victim.hurtServer(s.level, s.level.damageSources().arrow(arrow, skeleton), 10.0F);
			near(helper, lost(victim, 20.0F), 6.0, EPS, "an arrow of 10 is 6");
			Drought.clear(skeleton);
			victim.setHealth(20.0F);
			victim.damageCooldownTime = 0;
			victim.hurtServer(s.level, s.level.damageSources().arrow(arrow, skeleton), 10.0F);
			near(helper, lost(victim, 20.0F), 10.0, EPS, "and whole when it is not dried");
		});
		helper.succeed();
	}

	/** What 26.3 puts as the entity behind a creeper's blast and a ghast's fireball, as the dev note asks: the mob, so the cut reaches them. */
	@GameTest(skyAccess = true, padding = 4)
	public void aCreepersBlastAndAGhastsFireballNameTheMob(GameTestHelper helper) {
		scene(helper, s -> {
			boolean griefing = s.server.getGameRules().get(GameRules.MOB_GRIEFING);
			s.server.getGameRules().set(GameRules.MOB_GRIEFING, false, s.server);
			List<DamageSource> seen = new ArrayList<>();
			try (DamageHooks.Registration probe = DamageHooks.register(DamageHooks.Stage.PRE_ARMOR, 1, "probe", (victim, source, amount) -> {
				seen.add(source);
				return amount;
			})) {
				ServerPlayer victim = victim(s, 5.5, 2.5);
				Vec3 at = victim.position();
				// The blast of a creeper, as Creeper.explodeCreeper makes it
				Creeper creeper = s.spawn(EntityTypes.CREEPER, 6.5, 2.5);
				victim.damageCooldownTime = 0;
				s.level.explode(creeper, at.x + 1.0, at.y + 0.5, at.z, 1.0F, Level.ExplosionInteraction.MOB);
				List<DamageSource> blast = new ArrayList<>(seen);
				helper.assertFalse(blast.isEmpty(), "the blast hurt the player");
				helper.assertTrue(blast.getFirst().getEntity() == creeper, "the entity behind a creeper's blast is the creeper: " + describe(blast.getFirst()));
				float plain = lost(victim, 20.0F);
				// With the creeper dried the same blast is less
				seen.clear();
				victim.setHealth(20.0F);
				victim.damageCooldownTime = 0;
				Drought.lay(creeper, 5);
				s.level.explode(creeper, at.x + 1.0, at.y + 0.5, at.z, 1.0F, Level.ExplosionInteraction.MOB);
				float dried = lost(victim, 20.0F);
				helper.assertTrue(plain > 0 && dried > 0 && Math.abs(dried / plain - 0.6F) < 0.02F, "a dried creeper's blast is 60%: " + plain + " -> " + dried);

				// The fireball of a ghast, hitting a player and exploding
				seen.clear();
				Ghast ghast = s.spawn(EntityTypes.GHAST, 8.5, 2.5);
				LargeFireball fireball = new LargeFireball(s.level, ghast, new Vec3(1, 0, 0), 1);
				fireball.snapTo(at.x, at.y + 0.5, at.z);
				s.level.addFreshEntity(fireball);
				victim.setHealth(20.0F);
				victim.damageCooldownTime = 0;
				call(fireball, "onHitEntity", new EntityHitResult(victim));
				helper.assertFalse(seen.isEmpty(), "the fireball hurt the player");
				helper.assertTrue(seen.getFirst().getEntity() == ghast, "the entity behind a ghast's fireball is the ghast: " + describe(seen.getFirst()));
				// A fireball that hit an entity but did not explode flies on: it must not outlive the test
				fireball.discard();
				seen.clear();
				LargeFireball burst = new LargeFireball(s.level, ghast, new Vec3(1, 0, 0), 1);
				burst.snapTo(at.x, at.y + 0.5, at.z);
				s.level.addFreshEntity(burst);
				victim.setHealth(20.0F);
				victim.damageCooldownTime = 0;
				call(burst, "onHit", new EntityHitResult(victim));
				helper.assertFalse(seen.isEmpty(), "its explosion hurt the player");
				helper.assertTrue(seen.getFirst().getEntity() == ghast, "the entity behind its explosion is the ghast: " + describe(seen.getFirst()));
			} finally {
				s.server.getGameRules().set(GameRules.MOB_GRIEFING, griefing, s.server);
			}
		});
		helper.succeed();
	}

	private static String describe(DamageSource source) {
		return source.type().msgId() + " entity " + source.getEntity() + " direct " + source.getDirectEntity();
	}

	private static void call(Object target, String name, Object argument) {
		try {
			Class<?> type = target.getClass();
			while (type != null) {
				for (Method method : type.getDeclaredMethods()) {
					if (method.getName().equals(name) && method.getParameterCount() == 1 && method.getParameterTypes()[0].isAssignableFrom(argument.getClass())) {
						method.setAccessible(true);
						method.invoke(target, argument);
						return;
					}
				}
				type = type.getSuperclass();
			}
			throw new IllegalStateException("no " + name + " on " + target.getClass());
		} catch (ReflectiveOperationException e) {
			throw new IllegalStateException(e);
		}
	}

	// ----- The price

	/** The drop is paid on the first counted hit on a new mob and never again for that mob; a second mob pays; the cost is counted. */
	@GameTest(skyAccess = true, padding = 4)
	public void theFirstHitOnAMobPaysOnce(GameTestHelper helper) {
		scene(helper, s -> {
			Zombie a = s.zombie(5.5, 2.5);
			Zombie b = s.zombie(5.5, 4.5);
			s.hit(a);
			helper.assertValueEqual(ManaService.centi(s.player()), 960, Component.literal("the first hit on a: 0.40"));
			s.hits(a, 3);
			helper.assertValueEqual(ManaService.centi(s.player()), 960, Component.literal("three more on a: free"));
			s.hit(b);
			helper.assertValueEqual(ManaService.centi(s.player()), 920, Component.literal("the first hit on b"));
			helper.assertValueEqual(ManaStats.spentCenti(s.player().getUUID(), DROUGHT), 80L, Component.literal("two drops counted"));
			// After the stacks fell off the mob is new again
			s.advance(160);
			helper.assertValueEqual(Drought.stacks(a), 0, Component.literal("fell off"));
			s.hit(a);
			helper.assertValueEqual(ManaService.centi(s.player()), 880, Component.literal("new again: a pays again"));
		});
		helper.succeed();
	}

	/** Each wielder pays for a mob of his own set: two owners on one mob stack on it and both pay. */
	@GameTest(skyAccess = true, padding = 4)
	public void twoWieldersStackOnOneMobAndEachPays(GameTestHelper helper) {
		scene(helper, s -> {
			Zombie z = s.zombie(5.5, 2.5);
			ServerPlayer second = s.add(3.5, 3.5).player();
			dev.veldar.master.MasterService.allow(s.server, TestUtil.id("dry_wind"), second.nameAndId());
			second.setItemSlot(EquipmentSlot.MAINHAND, s.player().getMainHandItem().copy());
			second.getAttribute(Attributes.ATTACK_SPEED).setBaseValue(0.2);
			ManaService.fill(second);
			s.hit(z);
			set(second, FULL);
			z.damageCooldownTime = 0;
			second.attack(z);
			helper.assertValueEqual(Drought.stacks(z), 2, Component.literal("one count for the mob"));
			helper.assertValueEqual(ManaService.centi(s.player()), 960, Component.literal("the first pays"));
			helper.assertValueEqual(ManaService.centi(second), 960, Component.literal("and the second pays for the same mob"));
			set(second, FULL);
			z.damageCooldownTime = 0;
			second.attack(z);
			helper.assertValueEqual(ManaService.centi(second), 960, Component.literal("once"));
		});
		helper.succeed();
	}

	/** The owner leaving empties his set: the mob is new for him when he is back, and still carries its stacks. */
	@GameTest(skyAccess = true, padding = 4)
	public void leavingEmptiesTheSet(GameTestHelper helper) {
		scene(helper, s -> {
			Zombie z = s.zombie(5.5, 2.5);
			ServerPlayer p = s.player();
			s.hit(z);
			helper.assertTrue(Drought.paidBy(z, p), "in the set");
			ManaTestUtil.relog(helper, s.owner).leave();
			helper.assertFalse(Drought.paidBy(z, p), "left: out of the set");
			helper.assertValueEqual(Drought.stacks(z), 1, Component.literal("but the stack is the mob's"));
		});
		helper.succeed();
	}

	/** Creative players pay nothing and still lay the stacks. */
	@GameTest(skyAccess = true, padding = 4)
	public void creativePaysNothing(GameTestHelper helper) {
		scene(helper, s -> {
			Zombie z = s.zombie(5.5, 2.5);
			s.player().setGameMode(GameType.CREATIVE);
			s.hits(z, 5);
			helper.assertValueEqual(Drought.stacks(z), 5, Component.literal("five stacks"));
			helper.assertValueEqual(ManaService.centi(s.player()), 1000, Component.literal("and nothing taken"));
		});
		helper.succeed();
	}

	// ----- Half strength

	/** Under the line of the Ether (30% of 10) the first hit is half strength: it takes nothing, lays at most three stacks, dries nothing. */
	@GameTest(skyAccess = true, padding = 4)
	public void underTheLineTheHitIsHalfStrength(GameTestHelper helper) {
		scene(helper, s -> {
			ManaService.set(s.player(), 200);
			Zombie z = s.zombie(5.5, 2.5);
			s.hits(z, 8);
			helper.assertValueEqual(Drought.stacks(z), 3, Component.literal("three at most"));
			helper.assertFalse(Drought.dried(z), "never dried");
			helper.assertTrue(Drought.weak(z), "the mob remembers its last hit was weak");
			helper.assertValueEqual(ManaService.centi(s.player()), 200, Component.literal("nothing taken"));
			helper.assertFalse(Drought.paidBy(z, s.player()), "a weak hit buys no place in the set");
			near(helper, z.getAttributeValue(Attributes.SCALE), 1.0, 1.0E-9, "full size");
			// It throws no ash
			Zombie near = s.zombie(6.5, 2.5);
			z.kill(s.level);
			helper.assertValueEqual(Drought.stacks(near), 0, Component.literal("a weak mob throws no ash"));
		});
		helper.succeed();
	}

	/** The line is 3.00: 3.39 still pays (3.39 - 0.40 = 2.99 is under the line, so it does not), exactly 3.40 pays and leaves 3.00. */
	@GameTest(skyAccess = true, padding = 4)
	public void theLineIsThreeOfTen(GameTestHelper helper) {
		scene(helper, s -> {
			ManaService.set(s.player(), 339);
			Zombie z = s.zombie(5.5, 2.5);
			s.hit(z);
			helper.assertValueEqual(ManaService.centi(s.player()), 339, Component.literal("3.39: the drop would leave 2.99, under the line: half strength, nothing taken"));
			helper.assertTrue(Drought.weak(z), "weak");
			// Back over the line plus the wake margin (3.00 + 1.00): full again, and the mob not yet paid for is paid for now
			ManaService.set(s.player(), 400);
			s.hit(z);
			helper.assertValueEqual(ManaService.centi(s.player()), 360, Component.literal("4.00: the hit pays"));
			helper.assertFalse(Drought.weak(z), "full again");
			helper.assertTrue(Drought.paidBy(z, s.player()), "and the mob is in the set");
			helper.assertValueEqual(Drought.stacks(z), 2, Component.literal("two stacks"));
		});
		helper.succeed();
	}

	/** Stacks above three stay when the wielder falls under the line; no more are laid, and the mob throws no ash. */
	@GameTest(skyAccess = true, padding = 4)
	public void higherStacksStayWhenTheWielderTurnsWeak(GameTestHelper helper) {
		scene(helper, s -> {
			Zombie a = s.zombie(5.5, 2.5);
			Zombie b = s.zombie(5.5, 4.5);
			s.hits(a, 5);
			helper.assertTrue(Drought.dried(a), "a is dried");
			ManaService.set(s.player(), 200);
			// A new mob: the drop is refused and the flag turns weak
			s.hit(b);
			helper.assertTrue(Drought.weak(b), "b was hit weak");
			s.hit(a);
			helper.assertValueEqual(Drought.stacks(a), 5, Component.literal("a keeps its five, no sixth and no fewer"));
			helper.assertTrue(Drought.dried(a), "and stays dried");
			helper.assertTrue(Drought.weak(a), "its last hit was weak");
			Zombie near = s.zombie(6.5, 2.5);
			a.kill(s.level);
			helper.assertValueEqual(Drought.stacks(near), 0, Component.literal("a weak mob throws no ash"));
		});
		helper.succeed();
	}

	// ----- The ash

	/** A mob that dies with three stacks within its 8 s throws ash: every enemy within 4 blocks gets two stacks, free, with a fresh timer. */
	@GameTest(skyAccess = true, padding = 4)
	public void aDyingMobThrowsAsh(GameTestHelper helper) {
		scene(helper, s -> {
			Zombie dying = s.zombie(5.5, 2.5);
			s.hits(dying, 3);
			Zombie near = s.zombie(7.5, 2.5);
			Zombie edge = s.zombie(9.4, 2.5);
			Zombie far = s.zombie(9.6, 2.5);
			Skeleton skeleton = s.spawn(EntityTypes.SKELETON, 5.5, 5.5);
			int ether = ManaService.centi(s.player());
			s.advance(50);
			s.owner.sent();
			dying.kill(s.level);
			helper.assertValueEqual(Drought.stacks(near), 2, Component.literal("two blocks away: two stacks"));
			helper.assertValueEqual(Drought.stacks(edge), 2, Component.literal("3.9 blocks: in"));
			helper.assertValueEqual(Drought.stacks(far), 0, Component.literal("4.1 blocks: out"));
			helper.assertValueEqual(Drought.stacks(skeleton), 2, Component.literal("a skeleton 3 blocks away"));
			helper.assertValueEqual(Drought.expires(near), s.now + 160, Component.literal("a fresh timer"));
			helper.assertFalse(Drought.paidBy(near, s.player()), "in nobody's set");
			helper.assertValueEqual(ManaService.centi(s.player()), ether, Component.literal("free"));
			helper.assertValueEqual(Drought.stacks(dying), 0, Component.literal("the dead one carries nothing"));
			// The first hit on a mob that got its stacks from ash pays: it is new for the wielder
			s.hit(near);
			helper.assertValueEqual(Drought.stacks(near), 3, Component.literal("a hit on top"));
			helper.assertValueEqual(ManaService.centi(s.player()), ether - 40, Component.literal("and it pays the drop"));
			// A puff of ash at the dying mob
			List<ClientboundLevelParticlesPacket> puffs = TestUtil.Connected.only(s.owner.sent(), ClientboundLevelParticlesPacket.class).stream()
				.filter(packet -> packet.particle() instanceof DustParticleOptions).toList();
			helper.assertFalse(puffs.isEmpty(), "dust was thrown");
		});
		helper.succeed();
	}

	/** Two stacks are not enough to throw ash, nor is a mob whose time ran out; three are. */
	@GameTest(skyAccess = true, padding = 4)
	public void ashNeedsThreeStacksWithinTheTime(GameTestHelper helper) {
		scene(helper, s -> {
			Zombie two = s.zombie(5.5, 2.5);
			Zombie near = s.zombie(7.5, 2.5);
			s.hits(two, 2);
			two.kill(s.level);
			helper.assertValueEqual(Drought.stacks(near), 0, Component.literal("two stacks: no ash"));
		});
		scene(helper, s -> {
			Zombie late = s.zombie(5.5, 2.5);
			Zombie near = s.zombie(7.5, 2.5);
			s.hits(late, 3);
			s.now += 160;
			late.kill(s.level);
			helper.assertValueEqual(Drought.stacks(near), 0, Component.literal("past its 8 s (before the pass noticed): no ash"));
		});
		scene(helper, s -> {
			Zombie last = s.zombie(5.5, 2.5);
			Zombie near = s.zombie(7.5, 2.5);
			s.hits(last, 3);
			s.now += 159;
			last.kill(s.level);
			helper.assertValueEqual(Drought.stacks(near), 2, Component.literal("one tick before: ash"));
		});
		helper.succeed();
	}

	/** Ash goes to enemies only: never a villager, a pet, an animal, a golem, a player, a boss; and not past the roster. */
	@GameTest(skyAccess = true, padding = 4)
	public void ashReachesOnlyEnemies(GameTestHelper helper) {
		scene(helper, s -> {
			Zombie dying = s.zombie(5.5, 2.5);
			s.hits(dying, 3);
			List<Mob> spared = new ArrayList<>();
			spared.add(s.spawn(EntityTypes.VILLAGER, 6.5, 2.5));
			spared.add(s.spawn(EntityTypes.COW, 5.5, 3.5));
			spared.add(s.spawn(EntityTypes.WOLF, 4.5, 3.5));
			spared.add(s.spawn(EntityTypes.IRON_GOLEM, 7.0, 3.5));
			spared.add(s.spawn(EntityTypes.WARDEN, 5.5, 5.0));
			ServerPlayer friend = s.add(6.5, 3.5).player();
			Zombie zombie = s.zombie(6.5, 1.5);
			dying.kill(s.level);
			for (Mob mob : spared) helper.assertValueEqual(Drought.stacks(mob), 0, Component.literal(mob.getType().toShortString() + " is spared"));
			helper.assertValueEqual(s.carriers(), 1, Component.literal("only the zombie carries"));
			helper.assertValueEqual(Drought.stacks(zombie), 2, Component.literal("the enemy gets it"));
			helper.assertTrue(friend.getActiveEffects().isEmpty(), "the player has nothing");
		});
		helper.succeed();
	}

	/** A boss that dies with its three stacks throws no ash. */
	@GameTest(skyAccess = true, padding = 4)
	public void aBossThrowsNoAsh(GameTestHelper helper) {
		scene(helper, s -> {
			var warden = s.spawn(EntityTypes.WARDEN, 5.5, 2.5);
			s.hits(warden, 3);
			helper.assertValueEqual(Drought.stacks(warden), 3, Component.literal("three"));
			Zombie near = s.zombie(7.5, 2.5);
			warden.kill(s.level);
			helper.assertValueEqual(Drought.stacks(near), 0, Component.literal("no ash from a boss"));
		});
		helper.succeed();
	}

	/** A receiver that reaches five is dried; one that dies later with three throws ash again, within the budget of the tick. */
	@GameTest(skyAccess = true, padding = 4)
	public void ashDriesAndChains(GameTestHelper helper) {
		scene(helper, s -> {
			Zombie dying = s.zombie(5.5, 2.5);
			Zombie near = s.zombie(6.5, 2.5);
			Zombie next = s.zombie(10.3, 2.5);
			s.hits(dying, 3);
			s.hits(near, 3);
			dying.kill(s.level);
			helper.assertValueEqual(Drought.stacks(near), 5, Component.literal("3 and 2: five"));
			helper.assertTrue(Drought.dried(near), "dried by the ash");
			helper.assertValueEqual(Drought.stacks(next), 0, Component.literal("the chain is not yet"));
			s.now++;
			near.kill(s.level);
			helper.assertValueEqual(Drought.stacks(next), 2, Component.literal("the receiver threw ash in its turn"));
		});
		scene(helper, s -> {
			Zombie dying = s.zombie(5.5, 2.5);
			Zombie receiver = s.zombie(6.5, 2.5);
			Drought.lay(dying, 3);
			Drought.lay(receiver, 4);
			dying.kill(s.level);
			helper.assertValueEqual(Drought.stacks(receiver), 5, Component.literal("capped at five"));
		});
		helper.succeed();
	}

	/** At most 8 receivers in a server tick for all deaths together, the nearest first, the rest dropped; the next tick has a new budget. */
	@GameTest(skyAccess = true, padding = 4)
	public void ashHasABudgetOfEightATick(GameTestHelper helper) {
		scene(helper, s -> {
			Zombie dying = s.zombie(5.5, 2.5);
			Drought.lay(dying, 3);
			// 12 zombies at distances 1.0, 1.2, ... 3.2, the farthest made first, so that the order of the world is not the order of distance
			Zombie[] ring = new Zombie[12];
			for (int i = 11; i >= 0; i--) ring[i] = s.zombie(5.5 + 1.0 + 0.2 * i, 2.5);
			dying.kill(s.level);
			for (int i = 0; i < 12; i++) {
				helper.assertValueEqual(Drought.stacks(ring[i]), i < 8 ? 2 : 0, Component.literal("zombie " + i + " at " + (1.0 + 0.2 * i) + " blocks"));
			}
			// Another death in the same tick has no budget left
			Zombie second = s.zombie(5.5, 6.5);
			Zombie hearer = s.zombie(5.5, 7.5);
			Drought.lay(second, 3);
			second.kill(s.level);
			helper.assertValueEqual(Drought.stacks(hearer), 0, Component.literal("the same tick: nothing left of the budget"));
			// The next tick gets a new one
			s.now++;
			Zombie third = s.zombie(5.5, 6.5);
			Drought.lay(third, 3);
			third.kill(s.level);
			helper.assertValueEqual(Drought.stacks(hearer), 2, Component.literal("the next tick: a new budget"));
		});
		helper.succeed();
	}

	// ----- The seam

	/** The seam lays stacks with no payer: capped, with a fresh timer, no drop, no place in a set. */
	@GameTest(skyAccess = true, padding = 4)
	public void theSeamLaysFreeStacks(GameTestHelper helper) {
		scene(helper, s -> {
			Zombie z = s.zombie(5.5, 2.5);
			helper.assertValueEqual(Drought.lay(z, 2), 2, Component.literal("two"));
			helper.assertValueEqual(Drought.expires(z), s.now + 160, Component.literal("a timer"));
			helper.assertValueEqual(Drought.lay(z, 9), 5, Component.literal("capped at five"));
			helper.assertTrue(Drought.dried(z), "dried");
			helper.assertValueEqual(Drought.lay(z, 1), 5, Component.literal("never above"));
			helper.assertValueEqual(ManaService.centi(s.player()), 1000, Component.literal("no drop"));
			helper.assertFalse(Drought.paidBy(z, s.player()), "no set");
			helper.assertValueEqual(Drought.lay(z, 0), 5, Component.literal("zero changes nothing"));
			Drought.clear(z);
			helper.assertValueEqual(Drought.stacks(z), 0, Component.literal("cleared"));
			helper.assertValueEqual(z.getAttributeValue(Attributes.SCALE), 1.0, Component.literal("with the modifiers"));
		});
		helper.succeed();
	}

	// ----- Memory

	/** A dead mob, a discarded one and a server stop leave nothing behind: no farm grows the memory. */
	@GameTest(skyAccess = true, padding = 4)
	public void nothingOutlivesTheMob(GameTestHelper helper) {
		scene(helper, s -> {
			List<Zombie> farm = new ArrayList<>();
			for (int i = 0; i < 40; i++) {
				Zombie z = s.zombie(5.5 + (i % 5) * 0.3, 2.5 + (i / 5) * 0.3);
				s.hits(z, 1);
				farm.add(z);
			}
			helper.assertValueEqual(s.carriers(), 40, Component.literal("forty carriers"));
			for (int i = 0; i < 20; i++) farm.get(i).discard();
			helper.assertValueEqual(s.carriers(), 20, Component.literal("twenty discarded: forgotten at once"));
			Zombie dead = farm.get(20);
			double speed = dead.getAttribute(Attributes.MOVEMENT_SPEED).getBaseValue();
			for (int i = 20; i < 40; i++) farm.get(i).kill(s.level);
			helper.assertValueEqual(s.carriers(), 0, Component.literal("twenty dead: forgotten"));
			near(helper, dead.getAttributeValue(Attributes.MOVEMENT_SPEED), speed, 1.0E-9, "and the dead one carries no modifier");
			helper.assertFalse(dead.getAttribute(Attributes.MOVEMENT_SPEED).hasModifier(Drought.SLOW), "of theirs");
			Zombie late = s.zombie(5.5, 6.5);
			s.hit(late);
			late.setRemoved(Entity.RemovalReason.UNLOADED_TO_CHUNK);
			s.advance(2);
			helper.assertValueEqual(s.carriers(), 0, Component.literal("one gone without a word is caught by the pass"));
		});
		helper.succeed();
	}

	// ----- What the player sees and hears

	private static final float R = 0xB4 / 255.0F;
	private static final float G = 0xB0 / 255.0F;
	private static final float B = 0xA4 / 255.0F;

	private static List<ClientboundLevelParticlesPacket> ash(List<Object> sent) {
		return TestUtil.Connected.only(sent, ClientboundLevelParticlesPacket.class).stream().filter(packet -> packet.particle() instanceof DustParticleOptions dust
			&& Math.abs(dust.getColor().x() - R) < 0.01F && Math.abs(dust.getColor().y() - G) < 0.01F && Math.abs(dust.getColor().z() - B) < 0.01F).toList();
	}

	/** Ash dust 0xB4B0A4 falls from a mob with stacks every ten ticks, thicker with each stack; a mob without stacks sheds nothing. */
	@GameTest(skyAccess = true, padding = 4)
	public void ashFallsFromTheMob(GameTestHelper helper) {
		scene(helper, s -> {
			Zombie z = s.zombie(5.5, 2.5);
			Drought.ash(s.server);
			helper.assertTrue(ash(s.owner.sent()).isEmpty(), "nothing before the first stack");
			for (int stacks = 1; stacks <= 5; stacks++) {
				Drought.clear(z);
				Drought.lay(z, stacks);
				s.owner.sent();
				Drought.ash(s.server);
				List<Object> sent = s.owner.sent();
				List<ClientboundLevelParticlesPacket> dust = ash(sent);
				helper.assertValueEqual(dust.size(), 1, Component.literal(stacks + " stacks: one burst of dust"));
				helper.assertValueEqual(dust.getFirst().count(), 2 + 2 * stacks, Component.literal(stacks + " stacks: thicker with each"));
				helper.assertTrue(Math.abs(dust.getFirst().x() - z.getX()) < 1.0E-6 && dust.getFirst().y() > z.getY() && dust.getFirst().y() < z.getY() + z.getBbHeight() + 0.01,
					"over the zombie, at its body");
				long flecks = TestUtil.Connected.only(sent, ClientboundLevelParticlesPacket.class).stream().filter(packet -> packet.particle().getType() == ParticleTypes.ASH).count();
				helper.assertValueEqual(flecks, 1L, Component.literal("and the flecks of ash"));
			}
		});
		helper.succeed();
	}

	private static List<ClientboundSoundPacket> wheezes(List<Object> sent) {
		return TestUtil.Connected.only(sent, ClientboundSoundPacket.class).stream()
			.filter(packet -> packet.getSound().value().location().equals(SoundEvents.WITHER_SKELETON_AMBIENT.location())).toList();
	}

	/** The wither skeleton's wheeze, quiet, sounds when a hit makes the third stack, and only then. */
	@GameTest(skyAccess = true, padding = 4)
	public void aWheezeAtTheThirdStack(GameTestHelper helper) {
		scene(helper, s -> {
			Zombie z = s.zombie(5.5, 2.5);
			for (int hit = 1; hit <= 6; hit++) {
				s.owner.sent();
				s.hit(z);
				List<ClientboundSoundPacket> wheeze = wheezes(s.owner.sent());
				helper.assertValueEqual(wheeze.size(), hit == 3 ? 1 : 0, Component.literal("hit " + hit));
				if (hit == 3) helper.assertTrue(wheeze.getFirst().getVolume() <= 0.5F, "quiet: " + wheeze.getFirst().getVolume());
			}
		});
		helper.succeed();
	}

	/**
	 * The wheeze is for the third stack however it comes: a mob that goes from one to three by the ash of a dying mob wheezes, once;
	 * one that goes from none to two does not.
	 */
	@GameTest(skyAccess = true, padding = 4)
	public void aWheezeWhenAshMakesTheThird(GameTestHelper helper) {
		scene(helper, s -> {
			Zombie dying = s.zombie(5.5, 2.5);
			Drought.lay(dying, 3);
			Zombie one = s.zombie(6.5, 2.5);
			Drought.lay(one, 1);
			Zombie none = s.zombie(5.5, 3.5);
			s.owner.sent();
			dying.kill(s.level);
			helper.assertValueEqual(Drought.stacks(one), 3, Component.literal("one and two"));
			helper.assertValueEqual(Drought.stacks(none), 2, Component.literal("none and two"));
			helper.assertValueEqual(wheezes(s.owner.sent()).size(), 1, Component.literal("one wheeze: for the mob that reached the third"));
			// The seam sounds too; a mob already past the third is quiet
			Zombie seam = s.zombie(8.5, 2.5);
			Drought.lay(seam, 2);
			s.owner.sent();
			Drought.lay(seam, 1);
			helper.assertValueEqual(wheezes(s.owner.sent()).size(), 1, Component.literal("the seam: the third stack wheezes"));
			Drought.lay(seam, 1);
			helper.assertTrue(wheezes(s.owner.sent()).isEmpty(), "and the fourth is quiet");
		});
		helper.succeed();
	}

	// ----- The table

	/** The numbers are the table's: another cap, another cut, another charge. */
	@GameTest(skyAccess = true, padding = 4)
	public void theNumbersComeFromTheTable(GameTestHelper helper) {
		Map<String, Float> params = Map.ofEntries(Map.entry("max_stacks", 2F), Map.entry("full_charge", 0.5F), Map.entry("cut_per_stack", 0.25F), Map.entry("slow_per_stack", 0.1F),
			Map.entry("dried_scale", 0.5F), Map.entry("dried_taken", 0.5F), Map.entry("stack_ticks", 40F), Map.entry("spread_min", 1F), Map.entry("spread_radius", 2F),
			Map.entry("spread_stacks", 1F), Map.entry("spread_per_tick", 1F));
		TestUtil.withTable(table -> TestUtil.withParams(table, "drought", params), () -> scene(helper, s -> {
			Zombie z = s.zombie(5.5, 2.5);
			double speed = z.getAttributeValue(Attributes.MOVEMENT_SPEED);
			s.swing(z, 49);
			helper.assertValueEqual(Drought.stacks(z), 0, Component.literal("0.495 is under 0.5"));
			s.swing(z, 50);
			s.hits(z, 4);
			helper.assertValueEqual(Drought.stacks(z), 2, Component.literal("two at most"));
			helper.assertTrue(Drought.dried(z), "dried at two");
			near(helper, z.getAttributeValue(Attributes.SCALE), 0.5, 1.0E-9, "half the size");
			near(helper, z.getAttributeValue(Attributes.MOVEMENT_SPEED), speed * 0.8, 1.0E-9, "20% slower");
			helper.assertValueEqual(Drought.expires(z), s.now + 40, Component.literal("40 ticks"));
			float before = z.getHealth();
			z.damageCooldownTime = 0;
			z.hurtServer(s.level, s.level.damageSources().generic(), 10.0F);
			near(helper, before - z.getHealth(), 15.0, EPS, "half more");
			ServerPlayer victim = victim(s, 5.5, 4.5);
			Zombie biter = s.zombie(5.5, 5.5);
			biter.getAttribute(Attributes.ATTACK_DAMAGE).setBaseValue(8.0);
			Drought.lay(biter, 2);
			biter.doHurtTarget(s.level, victim);
			near(helper, lost(victim, 20.0F), 4.0, EPS, "a cut of a quarter a stack: 8 is 4");
		}));
		helper.succeed();
	}
}
