package dev.veldar.test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.ToLongFunction;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.particles.DustParticleOptions;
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
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.monster.skeleton.Skeleton;
import net.minecraft.world.entity.monster.zombie.Zombie;
import net.minecraft.world.entity.projectile.arrow.AbstractArrow;
import net.minecraft.world.entity.projectile.arrow.Arrow;
import net.minecraft.world.entity.projectile.arrow.ThrownTrident;
import net.minecraft.world.item.BowItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.FenceGateBlock;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import net.fabricmc.fabric.api.gametest.v1.GameTest;

import dev.veldar.chase.Chase;
import dev.veldar.chase.ChaseSteer;
import dev.veldar.combat.DamageHooks;
import dev.veldar.drought.Drought;
import dev.veldar.mana.DripService;
import dev.veldar.mana.ManaService;
import dev.veldar.mana.ManaStats;
import dev.veldar.power.table.PowerRules;
import dev.veldar.power.table.PowerTable;

/**
 * Гон (0.2.12, docs/powers/snake_tongue.md «Ступень 1», docs/dev/powers/snake_tongue.md «Гон»): the След an arrow of the genuine
 * bow lays on an enemy mob, who can carry one, its 12 s and its refresh, the limits of the short marks, the 20% an arrow of any
 * player deals to a marked mob (and the arrows and blows that deal none), the course correction at the shot (near-miss window, one turn, 32 blocks, a clear line, the smallest angle, a real turn, the drop paid once, weak under the line, the flag), and what
 * the viewers see. The scene is a real survival player of the player list with the stage-1 bow; it stands at the height of 250
 * blocks, away from every other test's mobs and blocks, and the mobs stand still in the air (no AI, no fall). Arrows are real:
 * the bow's own releaseUsing makes and turns them, and the tests fly them tick by tick as the world would. The clock of the
 * След is a counter the test moves. The numbers of the card are written out here again.
 */
public class ChaseGameTest {
	private static final Identifier CHASE = TestUtil.id("chase");
	private static final double SKY = 250.0;
	private static final float EPS = 1.0E-4F;
	// The eye of a standing player and the height of the middle of a zombie (1.95 tall)
	private static final double EYE = 1.62;
	private static final double ZOMBIE_CENTRE = 0.975;

	/** The shooter: a real survival player with the bow at stage 1 and arrows, the След clock of the test, mobs that stand still. */
	private static final class Scene implements AutoCloseable {
		final GameTestHelper helper;
		final MinecraftServer server;
		final ServerLevel level;
		final TestUtil.Connected owner;
		final double x;
		final double z;
		long now = 100_000;
		private final ToLongFunction<MinecraftServer> clockBefore;
		private final List<Entity> spawned = new ArrayList<>();
		private final List<TestUtil.Connected> others = new ArrayList<>();

		Scene(GameTestHelper helper) {
			this.helper = helper;
			this.server = helper.getLevel().getServer();
			this.level = helper.getLevel();
			Vec3 base = helper.absoluteVec(new Vec3(2.5, 0, 2.5));
			this.x = base.x;
			this.z = base.z;
			clockBefore = Chase.setClock(s -> now);
			Chase.forgetAll();
			// The flights go up to 50 blocks along +z: those chunks are loaded for this synchronous step
			for (int dz = -16; dz <= 64; dz += 16) {
				for (int dx = -16; dx <= 16; dx += 16) level.getChunk(Mth.floor(x + dx) >> 4, Mth.floor(z + dz) >> 4);
			}
			owner = connect(x, z);
			ServerPlayer p = player();
			p.snapTo(x, SKY, z, 0F, 0F);
			p.setItemSlot(EquipmentSlot.MAINHAND, TestUtil.master(helper, "snake_tongue", p.nameAndId(), 1));
			p.getInventory().setItem(9, new ItemStack(Items.ARROW, 64));
			ManaService.fill(p);
			owner.sent();
		}

		ServerPlayer player() {
			return owner.player();
		}

		private TestUtil.Connected connect(double px, double pz) {
			TestUtil.Connected c = TestUtil.connect(helper);
			ServerPlayer p = c.player();
			p.setGameMode(GameType.SURVIVAL);
			p.connection.handleAcceptPlayerLoad(new ServerboundPlayerLoadedPacket());
			p.snapTo(px, SKY, pz, 0F, 0F);
			p.setOnGround(true);
			return c;
		}

		/** Another survival player of the list at this place of the scene's height. */
		TestUtil.Connected add(double dx, double dz) {
			TestUtil.Connected c = connect(x + dx, z + dz);
			others.add(c);
			return c;
		}

		<T extends Entity> T spawn(EntityType<T> type, double sx, double sy, double sz) {
			// The scene may reach a chunk nobody keeps loaded: made before the mob goes in, held for this synchronous step
			level.getChunk(Mth.floor(sx) >> 4, Mth.floor(sz) >> 4);
			T entity = type.create(level, EntitySpawnReason.COMMAND);
			entity.snapTo(sx, sy, sz);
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

		/** A zombie that stands still, takes a thousand hits and has no armor: what is dealt is what is taken. */
		Zombie zombie(double sx, double sy, double sz) {
			Zombie zombie = spawn(EntityTypes.ZOMBIE, sx, sy, sz);
			zombie.getAttribute(Attributes.MAX_HEALTH).setBaseValue(1000.0);
			zombie.setHealth(1000.0F);
			zombie.getAttribute(Attributes.ARMOR).setBaseValue(0.0);
			zombie.getAttribute(Attributes.ARMOR_TOUGHNESS).setBaseValue(0.0);
			return zombie;
		}

		/** A zombie whose middle is at the shooter's eye level, this far along the aim and this many degrees to the side of it. */
		Zombie target(double distance, double degrees) {
			double radians = Math.toRadians(degrees);
			return zombie(x + distance * Math.sin(radians), SKY + EYE - ZOMBIE_CENTRE, z + distance * Math.cos(radians));
		}

		/** An arrow of the player, tagged by the bow when tagged is true: what a hit is struck with. */
		Arrow arrow(ServerPlayer shooter, boolean tagged) {
			Arrow arrow = new Arrow(level, shooter, new ItemStack(Items.ARROW), new ItemStack(Items.BOW));
			if (tagged) arrow.setAttached(Chase.ARROW_OWNER, shooter.getUUID());
			spawned.add(arrow);
			return arrow;
		}

		/** One hit of the arrow on the mob, past its time of invulnerability: what the mob lost. */
		float hit(Mob mob, AbstractArrow arrow, Entity owner, float amount) {
			return strike(mob, level.damageSources().arrow(arrow, owner != null ? owner : arrow), amount);
		}

		float strike(Mob mob, DamageSource source, float amount) {
			mob.damageCooldownTime = 0;
			float before = mob.getHealth();
			mob.hurtServer(level, source, amount);
			return before - mob.getHealth();
		}

		/** The owner draws the bow in his main hand fully and lets go; returns the arrow it made. */
		AbstractArrow shoot() {
			return shoot(player().getMainHandItem());
		}

		AbstractArrow shoot(ItemStack bow) {
			AABB around = new AABB(player().position(), player().position()).inflate(6.0);
			int before = level.getEntitiesOfClass(AbstractArrow.class, around).size();
			((BowItem) bow.getItem()).releaseUsing(bow, level, player(), bow.getUseDuration(player()) - 20);
			List<AbstractArrow> arrows = level.getEntitiesOfClass(AbstractArrow.class, around);
			helper.assertValueEqual(arrows.size(), before + 1, Component.literal("the release made one arrow"));
			AbstractArrow arrow = arrows.stream().filter(a -> a.getOwner() == player()).reduce((first, second) -> second).orElseThrow();
			spawned.add(arrow);
			return arrow;
		}

		/** Flies the arrow tick by tick the way the world would, until it is gone or this many ticks passed. */
		void fly(AbstractArrow arrow, int ticks) {
			for (int i = 0; i < ticks && !arrow.isRemoved(); i++) {
				arrow.tickCount++;
				arrow.tick();
			}
		}

		@Override
		public void close() {
			Chase.forgetAll();
			for (Entity entity : spawned) {
				if (entity instanceof Mob mob) mob.clearFire();
				entity.discard();
			}
			for (TestUtil.Connected c : others) {
				ManaTestUtil.done(c.player());
				c.leave();
			}
			ManaTestUtil.done(player());
			owner.leave();
			Chase.setClock(clockBefore);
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
		}, "snake_tongue");
	}

	// The longer flight and legacy cone tests opt into a larger window to isolate their original assertions.
	private static void wideMissScene(GameTestHelper helper, Case body) {
		TestUtil.withTable(table -> TestUtil.withParams(table, "chase", Map.of("near_miss", 4F)), () -> scene(helper, body));
	}

	private static void same(GameTestHelper helper, float actual, float expected, String what) {
		helper.assertTrue(actual == expected, what + ": " + actual + ", expected " + expected);
	}

	private static void near(GameTestHelper helper, double actual, double expected, double eps, String what) {
		helper.assertTrue(Math.abs(actual - expected) <= eps, what + ": " + actual + ", expected " + expected);
	}

	// The way the arrow is going now, degrees to the right of straight ahead (+z) in the horizontal plane
	private static double bearing(Vec3 velocity) {
		return Math.toDegrees(Math.atan2(velocity.x, velocity.z));
	}

	// ----- The След

	/**
	 * An arrow of the genuine bow that hurts an enemy mob lays a След for 240 ticks with the shooter as its owner; the arrow that
	 * lays it gets no bonus (it deals what it was given), the next one does. The pop sounds once, at the mob, on the new След only.
	 */
	@GameTest
	public void anArrowOfTheBowMarksAMob(GameTestHelper helper) {
		scene(helper, s -> {
			Zombie z = s.target(10, 0);
			helper.assertFalse(Chase.marked(z), "clean");
			near(helper, s.hit(z, s.arrow(s.player(), true), s.player(), 10.0F), 10.0, EPS, "the marking arrow has no bonus");
			helper.assertTrue(Chase.marked(z), "marked");
			helper.assertValueEqual(Chase.expires(z), s.now + 240, Component.literal("12 s from now"));
			helper.assertValueEqual(Chase.ownerOf(z), s.player().getUUID(), Component.literal("the shooter owns it"));
			helper.assertValueEqual(Chase.size(), 1, Component.literal("one След"));
			List<ClientboundSoundPacket> pops = pops(s.owner.sent());
			helper.assertValueEqual(pops.size(), 1, Component.literal("one dull pop"));
			helper.assertTrue(pops.getFirst().getVolume() < 1.0F && pops.getFirst().getVolume() >= 0.5F, "dull, not loud: " + pops.getFirst().getVolume());
			near(helper, pops.getFirst().getX(), z.getX(), 1.0, "at the mob (x), to the precision of a sound packet");
			// Free: the Ether is untouched by marking and by the bonus
			helper.assertValueEqual(ManaService.centi(s.player()), 1000, Component.literal("marks cost nothing"));
			near(helper, s.hit(z, s.arrow(s.player(), true), s.player(), 10.0F), 12.0, EPS, "the next arrow has the bonus");
			helper.assertTrue(pops(s.owner.sent()).isEmpty(), "a refresh makes no new pop");
			helper.assertValueEqual(ManaService.centi(s.player()), 1000, Component.literal("the bonus costs nothing"));
		});
		helper.succeed();
	}

	private static List<ClientboundSoundPacket> pops(List<Object> sent) {
		return TestUtil.Connected.only(sent, ClientboundSoundPacket.class).stream()
			.filter(packet -> packet.getSound().value().location().equals(SoundEvents.MUD_BREAK.location())).toList();
	}

	/** One След per mob: a new marking hit makes the 12 s again from then, and the mob is still one След. */
	@GameTest
	public void aNewHitRefreshesTheMark(GameTestHelper helper) {
		scene(helper, s -> {
			Zombie z = s.target(10, 0);
			s.hit(z, s.arrow(s.player(), true), s.player(), 5.0F);
			helper.assertValueEqual(Chase.expires(z), s.now + 240, Component.literal("laid"));
			s.now += 200;
			s.hit(z, s.arrow(s.player(), true), s.player(), 5.0F);
			helper.assertValueEqual(Chase.expires(z), s.now + 240, Component.literal("the 12 s start again at the new hit"));
			helper.assertValueEqual(Chase.size(), 1, Component.literal("still one След"));
			s.now += 239;
			helper.assertTrue(Chase.marked(z), "alive 239 ticks after the refresh");
			s.now += 1;
			helper.assertFalse(Chase.marked(z), "gone after the 240th");
			Chase.pass(s.server);
			helper.assertValueEqual(Chase.size(), 0, Component.literal("the pass forgets it"));
		});
		helper.succeed();
	}

	/** A След lives 12 s exactly: the bonus is there on the 239th tick and gone on the 240th. */
	@GameTest
	public void aMarkLivesTwelveSeconds(GameTestHelper helper) {
		scene(helper, s -> {
			Zombie z = s.target(10, 0);
			s.hit(z, s.arrow(s.player(), true), s.player(), 5.0F);
			s.now += 239;
			near(helper, s.hit(z, s.arrow(s.player(), false), s.player(), 10.0F), 12.0, EPS, "the bonus at 239");
			s.now += 1;
			near(helper, s.hit(z, s.arrow(s.player(), false), s.player(), 10.0F), 10.0, EPS, "none at 240");
		});
		helper.succeed();
	}

	/**
	 * Only the genuine bow lays one: an arrow of a vanilla bow, an arrow tagged by someone else (a deflected arrow changes owners),
	 * an arrow from the bow in the off hand (the loadout lists the main hand only) and a hit by hand lay nothing.
	 */
	@GameTest
	public void onlyTheGenuineBowMarks(GameTestHelper helper) {
		scene(helper, s -> {
			ServerPlayer p = s.player();
			Zombie z = s.target(10, 0);
			s.hit(z, s.arrow(p, false), p, 5.0F);
			helper.assertFalse(Chase.marked(z), "an arrow of another bow marks nothing");
			// Tagged with one shooter, owned by another
			TestUtil.Connected rival = s.add(5, 0);
			Arrow deflected = s.arrow(p, true);
			s.hit(z, deflected, rival.player(), 5.0F);
			helper.assertFalse(Chase.marked(z), "the tag names someone who is not the owner now");
			// A blow of the hand
			s.strike(z, s.level.damageSources().playerAttack(p), 5.0F);
			helper.assertFalse(Chase.marked(z), "a melee blow marks nothing");
			// A skeleton's arrow, even tagged
			Skeleton skeleton = s.spawn(EntityTypes.SKELETON, s.x + 3, SKY, s.z + 3);
			Arrow shot = new Arrow(s.level, skeleton, new ItemStack(Items.ARROW), new ItemStack(Items.BOW));
			shot.setAttached(Chase.ARROW_OWNER, p.getUUID());
			s.hit(z, shot, skeleton, 5.0F);
			helper.assertFalse(Chase.marked(z), "a mob's arrow marks nothing");
			helper.assertValueEqual(Chase.size(), 0, Component.literal("nothing in the store"));

			// The genuine bow in the off hand, a vanilla one in the main hand: the loadout has no Гон, the arrow no tag
			ItemStack genuine = p.getMainHandItem().copy();
			p.setItemSlot(EquipmentSlot.OFFHAND, genuine);
			p.setItemSlot(EquipmentSlot.MAINHAND, new ItemStack(Items.BOW));
			AbstractArrow offHand = s.shoot(genuine);
			helper.assertTrue(Chase.shooterOf(offHand) == null, "no tag from the off hand");
			offHand.discard();
			// The genuine bow in the main hand: tagged
			p.setItemSlot(EquipmentSlot.OFFHAND, ItemStack.EMPTY);
			p.setItemSlot(EquipmentSlot.MAINHAND, genuine);
			AbstractArrow mainHand = s.shoot();
			helper.assertValueEqual(Chase.shooterOf(mainHand), p.getUUID(), Component.literal("tagged with the shooter"));
			mainHand.discard();
		});
		helper.succeed();
	}

	/** The tag is put when the arrow is made, so putting the bow away before it lands changes nothing. */
	@GameTest
	public void theTagSurvivesASwapOfItems(GameTestHelper helper) {
		scene(helper, s -> {
			Zombie z = s.target(12, 0);
			AbstractArrow arrow = s.shoot();
			helper.assertValueEqual(Chase.shooterOf(arrow), s.player().getUUID(), Component.literal("tagged at the shot"));
			s.player().setItemSlot(EquipmentSlot.MAINHAND, new ItemStack(Items.STICK));
			s.fly(arrow, 40);
			helper.assertTrue(z.getHealth() < 1000.0F, "the arrow struck");
			helper.assertTrue(Chase.marked(z), "and marked, with the bow gone from the hand");
			helper.assertValueEqual(Chase.ownerOf(z), s.player().getUUID(), Component.literal("his След"));
		});
		helper.succeed();
	}

	/**
	 * Only an enemy mob carries one: a villager, a trader, a wolf, a cow, an iron golem, a boss (the Warden, the elder guardian) and
	 * a player never do, struck by a tagged arrow or asked by the seam; a zombie, a skeleton, a wither skeleton, a creeper do.
	 */
	@GameTest
	public void onlyEnemiesCarryOne(GameTestHelper helper) {
		scene(helper, s -> {
			ServerPlayer p = s.player();
			List<Mob> refused = List.of(s.spawn(EntityTypes.VILLAGER, s.x + 4, SKY, s.z + 4), s.spawn(EntityTypes.WANDERING_TRADER, s.x + 5, SKY, s.z + 4),
				s.spawn(EntityTypes.WOLF, s.x + 6, SKY, s.z + 4), s.spawn(EntityTypes.COW, s.x + 7, SKY, s.z + 4),
				s.spawn(EntityTypes.IRON_GOLEM, s.x + 8, SKY, s.z + 4), s.spawn(EntityTypes.WARDEN, s.x + 9, SKY, s.z + 4),
				s.spawn(EntityTypes.ELDER_GUARDIAN, s.x + 11, SKY, s.z + 4), s.spawn(EntityTypes.BAT, s.x + 13, SKY, s.z + 4));
			for (Mob mob : refused) {
				String what = mob.getType().toShortString();
				mob.getAttribute(Attributes.MAX_HEALTH).setBaseValue(1000.0);
				mob.setHealth(1000.0F);
				helper.assertFalse(Chase.lay(p, mob), what + ": the seam refuses");
				s.hit(mob, s.arrow(p, true), p, 5.0F);
				helper.assertFalse(Chase.marked(mob), what + " is not marked by an arrow");
			}
			List<Mob> accepted = List.of(s.zombie(s.x + 4, SKY, s.z + 8), s.spawn(EntityTypes.SKELETON, s.x + 5, SKY, s.z + 8),
				s.spawn(EntityTypes.WITHER_SKELETON, s.x + 6, SKY, s.z + 8), s.spawn(EntityTypes.CREEPER, s.x + 7, SKY, s.z + 8));
			for (Mob mob : accepted) {
				String what = mob.getType().toShortString();
				mob.getAttribute(Attributes.MAX_HEALTH).setBaseValue(1000.0);
				mob.setHealth(1000.0F);
				s.hit(mob, s.arrow(p, true), p, 5.0F);
				helper.assertTrue(Chase.marked(mob), what + " is marked by an arrow");
			}
			helper.assertValueEqual(Chase.size(), accepted.size(), Component.literal("only the enemies are in the store"));
			// A player is hurt by a tagged arrow and carries nothing
			TestUtil.Connected victim = s.add(0, 12);
			victim.player().hurtServer(s.level, s.level.damageSources().arrow(s.arrow(p, true), p), 1.0F);
			helper.assertValueEqual(Chase.size(), accepted.size(), Component.literal("a player is never marked"));
		});
		helper.succeed();
	}

	/** A След is forgotten when its mob dies, is discarded, and by the pass once its time is up. */
	@GameTest
	public void aMarkGoesWithItsMob(GameTestHelper helper) {
		scene(helper, s -> {
			Zombie dying = s.target(10, 0);
			Zombie removed = s.target(12, 1);
			Zombie ended = s.target(14, 1);
			for (Zombie z : List.of(dying, removed, ended)) Chase.lay(s.player(), z);
			helper.assertValueEqual(Chase.size(), 3, Component.literal("three"));
			dying.kill(s.level);
			helper.assertFalse(dying.isAlive(), "dead");
			helper.assertValueEqual(Chase.size(), 2, Component.literal("the dead mob's След is pruned at its death"));
			removed.discard();
			helper.assertValueEqual(Chase.size(), 1, Component.literal("and the removed one's"));
			s.now += 240;
			Chase.pass(s.server);
			helper.assertValueEqual(Chase.size(), 0, Component.literal("and the ended one's by the pass"));
			helper.assertFalse(Chase.marked(ended), "gone");
		});
		helper.succeed();
	}

	// ----- The limits

	private static PowerTable withLimits(PowerTable table, int perPlayer, int perServer) {
		PowerRules d = table.rules();
		return new PowerTable(table.defs(), table.masters(), new PowerRules(d.memoryTier(), d.memoryFactor(), d.cooldownFloor(), d.combatTicks(),
			d.dripLineShare(), d.dripWakeShare(), d.dripEnabled(), d.eventReserve(), d.macePlayerCap(), perPlayer, perServer, d.marksCrowd()), table.revision());
	}

	/**
	 * 64 marks of one shooter and 256 on the server are the rules' numbers (marks.per_player, marks.per_server), not the code's:
	 * with 3 and 5 the oldest След of the shooter fades first, then the oldest of the server, and a refresh makes a След the newest.
	 */
	@GameTest
	public void theLimitsAreTheRules(GameTestHelper helper) {
		TestUtil.withTable(table -> withLimits(table, 3, 5), () -> scene(helper, s -> {
			ServerPlayer p = s.player();
			TestUtil.Connected other = s.add(6, 0);
			List<Zombie> zs = new ArrayList<>();
			for (int i = 0; i < 8; i++) zs.add(s.zombie(s.x + i, SKY, s.z + 20));
			for (int i = 0; i < 4; i++) Chase.lay(p, zs.get(i));
			helper.assertValueEqual(Chase.sizeOf(p.getUUID()), 3, Component.literal("three of one shooter"));
			helper.assertFalse(Chase.marked(zs.get(0)), "the oldest faded");
			helper.assertTrue(Chase.marked(zs.get(1)) && Chase.marked(zs.get(2)) && Chase.marked(zs.get(3)), "the newest three stand");
			// A refresh makes the След the newest: the next one pushes out the second, not the first of the three
			Chase.lay(p, zs.get(1));
			Chase.lay(p, zs.get(4));
			helper.assertFalse(Chase.marked(zs.get(2)), "the oldest by the last laying faded");
			helper.assertTrue(Chase.marked(zs.get(1)), "the refreshed one stayed");
			// Another shooter: the server's five
			Chase.lay(other.player(), zs.get(5));
			helper.assertValueEqual(Chase.size(), 4, Component.literal("four on the server"));
			Chase.lay(other.player(), zs.get(6));
			helper.assertValueEqual(Chase.size(), 5, Component.literal("five on the server"));
			Chase.lay(other.player(), zs.get(7));
			helper.assertValueEqual(Chase.size(), 5, Component.literal("never more than five"));
			helper.assertFalse(Chase.marked(zs.get(3)), "the oldest of the whole server faded, whoever's it was");
			helper.assertValueEqual(Chase.sizeOf(other.player().getUUID()), 3, Component.literal("his three"));
		}));
		helper.succeed();
	}

	// ----- The bonus

	/**
	 * An arrow of any player deals 20% more to a marked mob, at the bonus place of the damage chain: this player's, another
	 * player's (a bow, a crossbow, whatever shot it). A mob's arrow, an ownerless one, a trident, a blow in melee and any hit on
	 * an unmarked mob deal what they were given.
	 */
	@GameTest
	public void theBonusIsForArrowsOfPlayers(GameTestHelper helper) {
		scene(helper, s -> {
			ServerPlayer p = s.player();
			TestUtil.Connected friend = s.add(4, 0);
			Zombie z = s.target(10, 0);
			Zombie plain = s.target(12, 2);
			Chase.lay(p, z);
			near(helper, s.hit(z, s.arrow(p, false), p, 10.0F), 12.0, EPS, "the owner's arrow, 10 becomes 12");
			near(helper, s.hit(z, s.arrow(friend.player(), false), friend.player(), 10.0F), 12.0, EPS, "a friend's arrow, shot by any weapon");
			near(helper, s.hit(z, s.arrow(p, false), p, 5.0F), 6.0, EPS, "5 becomes 6");
			near(helper, s.hit(plain, s.arrow(p, false), p, 10.0F), 10.0, EPS, "an unmarked mob takes what it is given");
			Skeleton skeleton = s.spawn(EntityTypes.SKELETON, s.x + 3, SKY, s.z + 3);
			near(helper, s.hit(z, new Arrow(s.level, skeleton, new ItemStack(Items.ARROW), new ItemStack(Items.BOW)), skeleton, 10.0F), 10.0, EPS,
				"a skeleton's arrow");
			Arrow ownerless = new Arrow(s.level, s.x + 2, SKY, s.z + 2, new ItemStack(Items.ARROW), new ItemStack(Items.BOW));
			near(helper, s.hit(z, ownerless, null, 10.0F), 10.0, EPS, "an arrow of a dispenser");
			ThrownTrident trident = new ThrownTrident(s.level, p, new ItemStack(Items.TRIDENT));
			near(helper, s.strike(z, s.level.damageSources().trident(trident, p), 10.0F), 10.0, EPS, "a trident is no arrow");
			near(helper, s.strike(z, s.level.damageSources().playerAttack(p), 10.0F), 10.0, EPS, "a blow in melee");
			near(helper, s.strike(z, s.level.damageSources().mobAttack(skeleton), 10.0F), 10.0, EPS, "a blow of a mob");
			ownerless.discard();
			trident.discard();
		});
		helper.succeed();
	}

	/**
	 * The bonus multiplies with the extra tenth of a dried mob (Сухота): 10 becomes 13.2; each alone is 11 and 12. It sits in the
	 * chain at the bonus place, before the ceilings and the edge of the Набат.
	 */
	@GameTest
	public void theBonusMultipliesWithTheDriedTenth(GameTestHelper helper) {
		scene(helper, s -> {
			ServerPlayer p = s.player();
			Zombie z = s.target(10, 0);
			try {
				Drought.lay(z, 5);
				helper.assertTrue(Drought.dried(z), "dried");
				near(helper, s.hit(z, s.arrow(p, false), p, 10.0F), 11.0, EPS, "dried alone: 11");
				Chase.lay(p, z);
				near(helper, s.hit(z, s.arrow(p, false), p, 10.0F), 13.2, 1.0E-3, "dried and marked: 10 x 1.1 x 1.2");
			} finally {
				Drought.clear(z);
			}
			near(helper, s.hit(z, s.arrow(p, false), p, 10.0F), 12.0, EPS, "marked alone: 12");
			List<String> names = DamageHooks.names(DamageHooks.Stage.AFTER_ARMOR);
			helper.assertTrue(names.indexOf("chase_bonus") >= 0 && names.indexOf("chase_bonus") < names.indexOf("mace_cap")
				&& names.indexOf("mace_cap") < names.indexOf("tocsin_edge"), "the bonus comes before the cap and the edge: " + names);
			helper.assertTrue(DamageHooks.ORDER_BONUS < DamageHooks.ORDER_CAP, "and by the order numbers");
		});
		helper.succeed();
	}

	// ----- The steer

	/**
	 * The course correction at 20 and at 30 blocks: an arrow shot 3 degrees wide of a marked zombie whose middle is at the level of
	 * the eyes is turned once, at the shot, so that it flies the arc to the zombie and hits it, which a plain aimed arrow would
	 * not (the drop at 30 blocks is about 3). One drop is paid, 2% of the reserve of 10. A tagged arrow that hit marks again.
	 */
	@GameTest
	public void aSteeredArrowHitsAStillTarget(GameTestHelper helper) {
		for (double distance : new double[] {20.0, 30.0}) {
			wideMissScene(helper, s -> {
				Zombie z = s.target(distance, 3);
				Chase.lay(s.player(), z);
				long expires = Chase.expires(z);
				AbstractArrow arrow = s.shoot();
				Vec3 v = arrow.getDeltaMovement();
				near(helper, bearing(v), Math.toDegrees(Math.atan2(z.getBoundingBox().getCenter().x - arrow.getX(), z.getBoundingBox().getCenter().z - arrow.getZ())), 0.5,
					distance + " blocks: turned toward the zombie");
				helper.assertTrue(v.y > 0.0, distance + " blocks: and up, for the drop: " + v);
				near(helper, v.length(), 3.0, 0.15, distance + " blocks: the vanilla speed of a full draw is kept");
				helper.assertValueEqual(ManaService.centi(s.player()), 980, Component.literal(distance + " blocks: one drop of 2% of 10"));
				helper.assertValueEqual(ManaStats.spentCenti(s.player().getUUID(), CHASE), 20L, Component.literal(distance + " blocks: counted"));
				s.fly(arrow, 60);
				helper.assertTrue(z.getHealth() < 1000.0F, distance + " blocks: the steered arrow hit the zombie");
				helper.assertTrue(Chase.expires(z) >= expires, "still marked");
			});
		}
		helper.succeed();
	}

	/**
	 * The solved flight is exact: with no inaccuracy of its own the arrow passes through the middle of the mob, to a tenth of a block,
	 * at 20 and 30 blocks, which only the arrow's real gravity and drag give (the mob is taken out of the way after the shot, so that
	 * the arrow flies on to where it stood and the point it passes can be read).
	 */
	@GameTest
	public void theSolvedFlightPassesThroughTheMiddle(GameTestHelper helper) {
		TestUtil.withTable(table -> TestUtil.withParams(table, "chase", Map.of("steer_spread", 0F, "near_miss", 4F)), () -> {
			for (double distance : new double[] {20.0, 30.0}) {
				scene(helper, s -> {
					Zombie z = s.target(distance, 3);
					Chase.lay(s.player(), z);
					Vec3 middle = z.getBoundingBox().getCenter();
					AbstractArrow arrow = s.shoot();
					Vec3 start = arrow.position();
					z.setPos(z.getX() + 12, z.getY(), z.getZ());
					Vec3 along = middle.subtract(start).normalize();
					double length = middle.subtract(start).length();
					Vec3 passed = null;
					Vec3 before = arrow.position();
					for (int tick = 0; tick < 80 && passed == null; tick++) {
						arrow.tick();
						Vec3 now = arrow.position();
						if (now.subtract(start).dot(along) >= length) {
							double a = before.subtract(start).dot(along);
							double b = now.subtract(start).dot(along);
							passed = before.lerp(now, (length - a) / (b - a));
						}
						before = now;
					}
					helper.assertTrue(passed != null, distance + " blocks: the arrow reached the mob's distance");
					near(helper, passed.distanceTo(middle), 0.0, 0.1, distance + " blocks: the arrow passes through the middle of the mob");
				});
			}
		});
		helper.succeed();
	}

	/** The same shot with the flag off flies as aimed, 3 degrees wide, falls short and pays nothing. */
	@GameTest
	public void theFlagTurnsTheSteerOff(GameTestHelper helper) {
		TestUtil.withTable(table -> TestUtil.withParams(table, "chase", Map.of("steer", 0F)), () -> scene(helper, s -> {
			Zombie z = s.target(20, 3);
			Chase.lay(s.player(), z);
			AbstractArrow arrow = s.shoot();
			near(helper, bearing(arrow.getDeltaMovement()), 0.0, 2.0, "flies as aimed");
			helper.assertValueEqual(ManaService.centi(s.player()), 1000, Component.literal("nothing paid"));
			s.fly(arrow, 60);
			same(helper, z.getHealth(), 1000.0F, "and misses");
		}));
		helper.succeed();
	}

	/** An existing datapack can constrain the additional acquisition cone. */
	@GameTest
	public void configuredConeStillRespectsSixDegrees(GameTestHelper helper) {
		TestUtil.withTable(table -> TestUtil.withParams(table, "chase", Map.of("cone_degrees", 6F, "near_miss", 4F)), () -> scene(helper, s -> {
			Zombie inside = s.target(20, 5.9);
			Chase.lay(s.player(), inside);
			AbstractArrow arrow = s.shoot();
			helper.assertValueEqual(ManaService.centi(s.player()), 980, Component.literal("5.9 degrees: turned and paid"));
			near(helper, bearing(arrow.getDeltaMovement()), 5.9, 0.5, "5.9 degrees: toward the zombie");
			arrow.discard();
			Chase.clear(inside);
			inside.discard();
			ManaService.fill(s.player());
			Zombie outside = s.target(20, 6.1);
			Chase.lay(s.player(), outside);
			AbstractArrow plain = s.shoot();
			helper.assertValueEqual(ManaService.centi(s.player()), 1000, Component.literal("6.1 degrees: nothing paid"));
			near(helper, bearing(plain.getDeltaMovement()), 0.0, 2.0, "6.1 degrees: as aimed");
			s.fly(plain, 60);
			same(helper, outside.getHealth(), 1000.0F, "and passes by");
		}));
		helper.succeed();
	}

	@GameTest
	public void shippedWindowCorrectsNearMissesButLeavesDirectAndDistantShotsAlone(GameTestHelper helper) {
		scene(helper, s -> {
			Zombie direct = s.zombie(s.x, SKY + 0.48, s.z + 8);
			Zombie flank = s.zombie(s.x + 0.90, SKY + 0.48, s.z + 8);
			Chase.lay(s.player(), direct);
			Chase.lay(s.player(), flank);
			AbstractArrow arrow = s.shoot();
			helper.assertValueEqual(ManaService.centi(s.player()), 1000, "already hitting is free");
			s.fly(arrow, 8);
			helper.assertTrue(direct.getHealth() < 1000, "the intended direct hit lands");
			helper.assertValueEqual(flank.getHealth(), 1000F, "a second mark does not divert a direct hit");

			Chase.clear(direct);
			direct.discard();
			AbstractArrow guided = s.shoot();
			near(helper, bearing(guided.getDeltaMovement()), 6.4, 0.5, "the close miss visibly turns");
			helper.assertValueEqual(ManaService.centi(s.player()), 980, "one turn costs one drop");
			s.fly(guided, 8);
			helper.assertTrue(flank.getHealth() < 1000, "the corrected arrow hits");
		});
		scene(helper, s -> {
			Zombie far = s.zombie(s.x + 1.65, SKY + 0.48, s.z + 12);
			Zombie behind = s.zombie(s.x, SKY + 0.48, s.z - 4);
			Chase.lay(s.player(), far);
			Chase.lay(s.player(), behind);
			AbstractArrow plain = s.shoot();
			near(helper, bearing(plain.getDeltaMovement()), 0.0, 2.0, "the actual path misses the mark by more than one block");
			helper.assertValueEqual(ManaService.centi(s.player()), 1000, "the distant miss and the mob behind are free");
			s.fly(plain, 8);
			helper.assertValueEqual(far.getHealth(), 1000F, "no course correction to the farther mob");
			helper.assertValueEqual(behind.getHealth(), 1000F, "no course correction behind the shooter");
		});
		helper.succeed();
	}

	@GameTest
	public void aGrazingInterceptionAtAClosedGateRefusesTheTurn(GameTestHelper helper) {
		scene(helper, s -> {
			Zombie marked = s.zombie(s.x + 0.90, SKY + 0.48, s.z + 12.0);
			Zombie interceptor = s.zombie(s.x + 1.12, SKY + 0.48, s.z + 9.90);
			Chase.lay(s.player(), marked);
			BlockPos gate = BlockPos.containing(s.x + 1, SKY + 1, s.z + 10);
			s.level.setBlock(gate, Blocks.OAK_FENCE_GATE.defaultBlockState().setValue(FenceGateBlock.FACING, Direction.EAST), 2);
			try {
				AbstractArrow plain = s.shoot();
				helper.assertValueEqual(ManaService.centi(s.player()), 1000, "the caught trajectory does not cost a drop");
				s.fly(plain, 8);
				same(helper, marked.getHealth(), 1000F, "the original shot still misses the marked mob");
				same(helper, interceptor.getHealth(), 1000F, "the original shot still misses the interceptor");
				plain.discard();
				interceptor.discard();
				AbstractArrow corrected = s.shoot();
				helper.assertValueEqual(ManaService.centi(s.player()), 980, "the gate alone leaves room for correction");
				s.fly(corrected, 8);
				helper.assertTrue(marked.getHealth() < 1000F, "the paid arrow hits through the clear lane");
			} finally {
				s.level.setBlock(gate, Blocks.AIR.defaultBlockState(), 2);
			}
		});
		helper.succeed();
	}

	@GameTest
	public void shippedWindowPicksTheNarrowerOfTwoMarksAndHonorsTheTurnCap(GameTestHelper helper) {
		scene(helper, s -> {
			Zombie narrower = s.zombie(s.x + 0.75, SKY + 0.48, s.z + 8.0);
			Zombie wider = s.zombie(s.x - 0.95, SKY + 0.48, s.z + 8.0);
			Chase.lay(s.player(), wider);
			Chase.lay(s.player(), narrower);
			TestUtil.withTable(table -> TestUtil.withParams(table, "chase", Map.of("max_turn_degrees", 2F)), () -> {
				AbstractArrow plain = s.shoot();
				helper.assertValueEqual(ManaService.centi(s.player()), 1000, "a required turn above the cap cannot spend the drop");
				s.fly(plain, 8);
				helper.assertValueEqual(narrower.getHealth(), 1000F, "the capped correction leaves the original miss");
				helper.assertValueEqual(wider.getHealth(), 1000F, "the other mark is outside the cap too");
				plain.discard();
			});
			AbstractArrow guided = s.shoot();
			near(helper, bearing(guided.getDeltaMovement()), 5.4, 0.5, "the candidate closest to the aim wins");
			helper.assertValueEqual(ManaService.centi(s.player()), 980, "one turn is paid");
			s.fly(guided, 8);
			helper.assertTrue(narrower.getHealth() < 1000, "the nearer angle is hit");
			helper.assertValueEqual(wider.getHealth(), 1000F, "the other eligible mark is left alone");
		});
		helper.succeed();
	}

	/** The range is 32 blocks: 31.9 is turned, 32.1 is not. */
	@GameTest
	public void theRangeIsThirtyTwoBlocks(GameTestHelper helper) {
		wideMissScene(helper, s -> {
			Zombie far = s.target(32.1, 0);
			Chase.lay(s.player(), far);
			AbstractArrow plain = s.shoot();
			helper.assertValueEqual(ManaService.centi(s.player()), 1000, Component.literal("32.1 blocks: nothing"));
			plain.discard();
			Chase.clear(far);
			far.discard();
			Zombie in = s.target(31.9, 0);
			Chase.lay(s.player(), in);
			AbstractArrow arrow = s.shoot();
			helper.assertValueEqual(ManaService.centi(s.player()), 980, Component.literal("31.9 blocks: turned and paid"));
			s.fly(arrow, 80);
			helper.assertTrue(in.getHealth() < 1000.0F, "and it hits");
		});
		helper.succeed();
	}

	/** A block in the line from the eyes to the mob: no turn, no drop. With the wall gone the same shot turns. */
	@GameTest
	public void aWallStopsTheSteer(GameTestHelper helper) {
		wideMissScene(helper, s -> {
			Zombie z = s.target(20, 3);
			Chase.lay(s.player(), z);
			List<BlockPos> wall = new ArrayList<>();
			for (int dx = -8; dx <= 8; dx++) {
				for (int dy = -3; dy <= 4; dy++) wall.add(BlockPos.containing(s.x + 1 + dx, SKY + dy, s.z + 10));
			}
			s.level.getChunk(Mth.floor(s.x) >> 4, Mth.floor(s.z + 10) >> 4);
			try {
				for (BlockPos pos : wall) s.level.setBlock(pos, Blocks.STONE.defaultBlockState(), 2);
				AbstractArrow behind = s.shoot();
				helper.assertValueEqual(ManaService.centi(s.player()), 1000, Component.literal("nothing paid behind a wall"));
				near(helper, bearing(behind.getDeltaMovement()), 0.0, 2.0, "and not turned");
				behind.discard();
			} finally {
				for (BlockPos pos : wall) s.level.setBlock(pos, Blocks.AIR.defaultBlockState(), 2);
			}
			AbstractArrow open = s.shoot();
			helper.assertValueEqual(ManaService.centi(s.player()), 980, Component.literal("the same shot over open ground is turned"));
			open.discard();
		});
		helper.succeed();
	}

	/** Of two marked mobs in the cone the smaller angle wins, whichever is nearer. */
	@GameTest
	public void theSmallestAngleWins(GameTestHelper helper) {
		wideMissScene(helper, s -> {
			Zombie wide = s.target(12, -4.5);
			Zombie narrow = s.target(25, 1.5);
			Chase.lay(s.player(), wide);
			Chase.lay(s.player(), narrow);
			AbstractArrow arrow = s.shoot();
			near(helper, bearing(arrow.getDeltaMovement()), 1.5, 0.5, "toward the one 1.5 degrees off");
			s.fly(arrow, 80);
			helper.assertTrue(narrow.getHealth() < 1000.0F, "it struck the narrow one");
			same(helper, wide.getHealth(), 1000.0F, "and not the wide one");
			// Equal angles: the nearer wins
			Chase.clear(narrow);
			narrow.discard();
			Chase.clear(wide);
			wide.discard();
			ManaService.fill(s.player());
			Zombie near = s.target(10, 4.5);
			Zombie far = s.target(24, 4.5);
			Chase.lay(s.player(), far);
			Chase.lay(s.player(), near);
			AbstractArrow second = s.shoot();
			s.fly(second, 80);
			helper.assertTrue(near.getHealth() < 1000.0F && far.getHealth() == 1000.0F, "at equal angles the nearer is hit");
		});
		helper.succeed();
	}

	/** Anyone's След counts: a mob marked by another player is steered at for this shooter, who pays the drop. */
	@GameTest
	public void anyonesMarkCounts(GameTestHelper helper) {
		wideMissScene(helper, s -> {
			TestUtil.Connected friend = s.add(6, 0);
			Zombie z = s.target(20, 3);
			Chase.lay(friend.player(), z);
			AbstractArrow arrow = s.shoot();
			helper.assertValueEqual(ManaService.centi(s.player()), 980, Component.literal("the shooter pays"));
			helper.assertValueEqual(ManaService.centi(friend.player()), ManaService.maxCenti(friend.player()), Component.literal("the owner of the След does not"));
			s.fly(arrow, 60);
			helper.assertTrue(z.getHealth() < 1000.0F, "and it hits");
		});
		helper.succeed();
	}

	/**
	 * Under the line (30% of the reserve) the arrow flies as aimed and nothing is taken; it stays weak until the Ether is back over
	 * the line by the wake margin (40%), and then the next steered shot is paid. Marks and the bonus are not weakened.
	 */
	@GameTest
	public void underTheLineTheArrowFliesAsAimed(GameTestHelper helper) {
		wideMissScene(helper, s -> {
			ServerPlayer p = s.player();
			Zombie z = s.target(20, 3);
			Chase.lay(p, z);
			ManaService.set(p, 200);
			AbstractArrow weak = s.shoot();
			helper.assertValueEqual(ManaService.centi(p), 200, Component.literal("nothing taken under the line"));
			near(helper, bearing(weak.getDeltaMovement()), 0.0, 2.0, "as aimed");
			helper.assertTrue(DripService.isWeak(p, CHASE), "weak");
			s.fly(weak, 60);
			same(helper, z.getHealth(), 1000.0F, "it misses");
			// The bonus of the След is not weakened
			near(helper, s.hit(z, s.arrow(p, false), p, 10.0F), 12.0, EPS, "the bonus stays");
			// Back over the line but not by the margin: still weak
			ManaService.set(p, 390);
			AbstractArrow still = s.shoot();
			helper.assertValueEqual(ManaService.centi(p), 390, Component.literal("390 is still weak"));
			still.discard();
			ManaService.set(p, 400);
			AbstractArrow awake = s.shoot();
			helper.assertValueEqual(ManaService.centi(p), 380, Component.literal("at 40% the next shot is turned and paid"));
			helper.assertFalse(DripService.isWeak(p, CHASE), "full strength again");
			s.fly(awake, 60);
			helper.assertTrue(z.getHealth() < 1000.0F, "and it hits");
		});
		helper.succeed();
	}

	/**
	 * A turn of no more than a tiny angle is no turn and asks nothing: with no inaccuracy of its own the solved arrow, steered
	 * again, would not move, so the second call costs nothing. The first one paid once.
	 */
	@GameTest
	public void noRealTurnNoDrop(GameTestHelper helper) {
		TestUtil.withTable(table -> TestUtil.withParams(table, "chase", Map.of("steer_spread", 0F, "near_miss", 4F)), () -> scene(helper, s -> {
			Zombie z = s.target(20, 3);
			Chase.lay(s.player(), z);
			AbstractArrow arrow = s.shoot();
			helper.assertValueEqual(ManaService.centi(s.player()), 980, Component.literal("the first turn is paid"));
			Vec3 solved = arrow.getDeltaMovement();
			helper.assertFalse(ChaseSteer.steer(s.player(), arrow, 0F), "the solved arrow is not turned again");
			helper.assertValueEqual(ManaService.centi(s.player()), 980, Component.literal("and the second asks nothing"));
			helper.assertValueEqual(arrow.getDeltaMovement(), solved, Component.literal("and does not move"));
			s.fly(arrow, 60);
			helper.assertTrue(z.getHealth() < 1000.0F, "exactly solved, it hits");
		}));
		helper.succeed();
	}

	/** An arrow is steered once, at the shot: a mob that walks off after it is not followed. */
	@GameTest
	public void inFlightTheArrowIsNotSteered(GameTestHelper helper) {
		wideMissScene(helper, s -> {
			Zombie z = s.target(20, 3);
			Chase.lay(s.player(), z);
			AbstractArrow arrow = s.shoot();
			Vec3 at = z.position();
			z.setPos(at.x + 6, at.y, at.z);
			s.fly(arrow, 60);
			same(helper, z.getHealth(), 1000.0F, "the mob moved away and the arrow went where it was");
			helper.assertValueEqual(ManaService.centi(s.player()), 980, Component.literal("one drop, at the shot"));
		});
		helper.succeed();
	}

	/** Creative and spectator drops are free (DripService): the arrow is turned, the Ether stays. */
	@GameTest
	public void aCreativeShooterPaysNothing(GameTestHelper helper) {
		wideMissScene(helper, s -> {
			s.player().setGameMode(GameType.CREATIVE);
			Zombie z = s.target(20, 3);
			Chase.lay(s.player(), z);
			AbstractArrow arrow = s.shoot();
			helper.assertValueEqual(ManaService.centi(s.player()), 1000, Component.literal("free in creative"));
			s.fly(arrow, 60);
			helper.assertTrue(z.getHealth() < 1000.0F, "but the arrow was turned and hit");
		});
		helper.succeed();
	}

	/** A player is never steered at and a shot at one pays nothing; neither is a mob without a След. */
	@GameTest
	public void noMarkNoSteer(GameTestHelper helper) {
		scene(helper, s -> {
			TestUtil.Connected victim = s.add(Math.sin(Math.toRadians(3)) * 20, Math.cos(Math.toRadians(3)) * 20);
			victim.player().snapTo(victim.player().getX(), SKY + EYE - 0.9, victim.player().getZ());
			Zombie unmarked = s.target(25, -3);
			AbstractArrow arrow = s.shoot();
			helper.assertValueEqual(ManaService.centi(s.player()), 1000, Component.literal("nothing paid"));
			near(helper, bearing(arrow.getDeltaMovement()), 0.0, 2.0, "as aimed");
			helper.assertValueEqual(Chase.size(), 0, Component.literal("no След on a player or on the unmarked"));
			helper.assertTrue(unmarked.isAlive(), "untouched");
		});
		helper.succeed();
	}

	// ----- What the viewers see

	/** The tag and the steer are the bow's: a stranger’s bow does not shoot at all, so it tags and turns nothing. */
	@GameTest
	public void aStrangersBowTagsNothing(GameTestHelper helper) {
		scene(helper, s -> {
			ServerPlayer p = s.player();
			ItemStack genuine = p.getMainHandItem().copy();
			TestUtil.Connected rival = s.add(5, 0);
			rival.player().setItemSlot(EquipmentSlot.MAINHAND, genuine.copy());
			rival.player().getInventory().setItem(9, new ItemStack(Items.ARROW, 8));
			Zombie z = s.target(20, 3);
			Chase.lay(p, z);
			AABB around = new AABB(rival.player().position(), rival.player().position()).inflate(6.0);
			int before = s.level.getEntitiesOfClass(AbstractArrow.class, around).size();
			ItemStack held = rival.player().getMainHandItem();
			((BowItem) held.getItem()).releaseUsing(held, s.level, rival.player(), held.getUseDuration(rival.player()) - 20);
			helper.assertValueEqual(s.level.getEntitiesOfClass(AbstractArrow.class, around).size(), before, Component.literal("a stranger's bow shoots nothing"));
			helper.assertValueEqual(ManaService.centi(rival.player()), ManaService.maxCenti(rival.player()), Component.literal("and takes nothing"));
		});
		helper.succeed();
	}

	private static List<ClientboundLevelParticlesPacket> swamp(List<Object> sent) {
		return TestUtil.Connected.only(sent, ClientboundLevelParticlesPacket.class).stream().filter(packet -> packet.particle() instanceof DustParticleOptions dust
			&& Math.abs(dust.getColor().x() - 0x6F / 255.0F) < 0.01F && Math.abs(dust.getColor().y() - 0xA1 / 255.0F) < 0.01F
			&& Math.abs(dust.getColor().z() - 0x4B / 255.0F) < 0.01F).toList();
	}

	/** A paid turn is a spark of swamp dust at the arrow and a faint hiss heard 8 blocks; a shot with no turn makes neither. */
	@GameTest
	public void aTurnSparksAndHisses(GameTestHelper helper) {
		wideMissScene(helper, s -> {
			Zombie z = s.target(20, 3);
			Chase.lay(s.player(), z);
			s.owner.sent();
			AbstractArrow arrow = s.shoot();
			List<Object> sent = s.owner.sent();
			List<ClientboundLevelParticlesPacket> sparks = swamp(sent);
			helper.assertValueEqual(sparks.size(), 1, Component.literal("one spark"));
			near(helper, sparks.getFirst().x(), arrow.getX(), 0.01, "at the arrow");
			List<ClientboundSoundPacket> hisses = TestUtil.Connected.only(sent, ClientboundSoundPacket.class).stream()
				.filter(packet -> packet.getSound().value().location().equals(SoundEvents.FIRE_EXTINGUISH.location())).toList();
			helper.assertValueEqual(hisses.size(), 1, Component.literal("one hiss"));
			near(helper, hisses.getFirst().getVolume() * 16.0, 8.0, 1.0, "audible about 8 blocks");
			arrow.discard();
			// A shot at nothing makes neither
			Chase.clear(z);
			ManaService.fill(s.player());
			s.owner.sent();
			AbstractArrow plain = s.shoot();
			List<Object> quiet = s.owner.sent();
			helper.assertTrue(swamp(quiet).isEmpty(), "no spark");
			helper.assertTrue(TestUtil.Connected.only(quiet, ClientboundSoundPacket.class).stream()
				.noneMatch(packet -> packet.getSound().value().location().equals(SoundEvents.FIRE_EXTINGUISH.location())), "no hiss");
			plain.discard();
		});
		helper.succeed();
	}

	/**
	 * Green dust falls behind a marked mob every 10 ticks, to the players within 48 blocks with the long distance flag (vanilla's
	 * own reach is 32), none beyond; with more than marks.crowd (6) viewers near it is half as thick.
	 */
	@GameTest
	public void greenDustTrailsAMarkedMob(GameTestHelper helper) {
		scene(helper, s -> {
			Zombie z = s.target(10, 0);
			Chase.lay(s.player(), z);
			TestUtil.Connected far = s.add(0, 45);
			TestUtil.Connected beyond = s.add(0, 70);
			s.owner.sent();
			far.sent();
			beyond.sent();
			Chase.pass(s.server);
			List<ClientboundLevelParticlesPacket> mine = swamp(s.owner.sent());
			List<ClientboundLevelParticlesPacket> distant = swamp(far.sent());
			helper.assertFalse(mine.isEmpty(), "the owner sees the dust");
			helper.assertFalse(distant.isEmpty(), "and a player 35 blocks from the mob does");
			helper.assertTrue(distant.stream().allMatch(ClientboundLevelParticlesPacket::overrideLimiter), "with the long distance flag");
			helper.assertTrue(swamp(beyond.sent()).isEmpty(), "a player 60 blocks away does not");
			int thin = mine.stream().mapToInt(ClientboundLevelParticlesPacket::count).sum();
			// A crowd: seven more viewers
			for (int i = 0; i < 6; i++) s.add(2 + i, 3);
			s.owner.sent();
			Chase.pass(s.server);
			int crowded = swamp(s.owner.sent()).stream().mapToInt(ClientboundLevelParticlesPacket::count).sum();
			helper.assertTrue(crowded > 0 && crowded * 2 == thin, "half as thick in a crowd: " + crowded + " against " + thin);
			// An unmarked mob and an expired one shed nothing
			Chase.clear(z);
			s.owner.sent();
			Chase.pass(s.server);
			helper.assertTrue(swamp(s.owner.sent()).isEmpty(), "no След, no dust");
		});
		helper.succeed();
	}

	/** The dust follows the mob: it falls along the way the mob went since the last pass. */
	@GameTest
	public void theDustFollowsTheWay(GameTestHelper helper) {
		scene(helper, s -> {
			Zombie z = s.target(10, 0);
			Chase.lay(s.player(), z);
			Chase.pass(s.server);
			s.owner.sent();
			Vec3 from = z.position();
			z.setPos(from.x + 4, from.y, from.z);
			Chase.pass(s.server);
			List<ClientboundLevelParticlesPacket> trail = swamp(s.owner.sent());
			helper.assertTrue(trail.size() >= 3, "a few puffs along the way: " + trail.size());
			double lowest = trail.stream().mapToDouble(ClientboundLevelParticlesPacket::x).min().orElse(0);
			double highest = trail.stream().mapToDouble(ClientboundLevelParticlesPacket::x).max().orElse(0);
			near(helper, lowest, from.x, 0.01, "from where it was");
			near(helper, highest, from.x + 4, 0.01, "to where it is");
		});
		helper.succeed();
	}

	// ----- The files

	/** The numbers of the card are the params of the file; the bonus and the cone are not constants of the code. */
	@GameTest
	public void theNumbersAreTheFilesParams(GameTestHelper helper) {
		scene(helper, s -> {
			ServerPlayer p = s.player();
			Zombie z = s.target(20, 3);
			Chase.lay(p, z);
			TestUtil.withTable(table -> TestUtil.withParams(table, "chase", Map.of("bonus", 0.5F, "mark_ticks", 40F)), () -> {
				near(helper, s.hit(z, s.arrow(p, false), p, 10.0F), 15.0, EPS, "a bonus of 0.5");
				Chase.lay(p, z);
				helper.assertValueEqual(Chase.expires(z), s.now + 40, Component.literal("a След of 40 ticks"));
			});
			TestUtil.withTable(table -> TestUtil.withParams(table, "chase", Map.of("cone_degrees", 2F)), () -> {
				AbstractArrow narrow = s.shoot();
				helper.assertValueEqual(ManaService.centi(p), 1000, Component.literal("3 degrees is outside a cone of 2"));
				narrow.discard();
			});
			TestUtil.withTable(table -> TestUtil.withParams(table, "chase", Map.of("steer_range", 10F)), () -> {
				AbstractArrow short_ = s.shoot();
				helper.assertValueEqual(ManaService.centi(p), 1000, Component.literal("20 blocks is outside a range of 10"));
				short_.discard();
			});
		});
		helper.succeed();
	}

	/** The follow-up of 0.2.5 and 0.2.14 is not here: marking sends the owner no action bar line of its own. */
	@GameTest
	public void markingSaysNothingOnTheActionBar(GameTestHelper helper) {
		scene(helper, s -> {
			Zombie z = s.target(10, 0);
			s.owner.sent();
			s.hit(z, s.arrow(s.player(), true), s.player(), 5.0F);
			List<String> lines = TestUtil.Connected.only(s.owner.sent(), net.minecraft.network.protocol.game.ClientboundSystemChatPacket.class).stream()
				.filter(packet -> packet.overlay()).map(packet -> packet.content().getString()).toList();
			helper.assertTrue(lines.isEmpty(), "no line for a След: " + lines);
			helper.assertTrue(s.player().getActiveEffects().isEmpty() && z.getActiveEffects().isEmpty(), "and no vanilla effect on either");
			helper.assertFalse(z.isCurrentlyGlowing() || z.hasGlowingTag(), "and no glowing: the След is dust, not an outline");
		});
		helper.succeed();
	}

	/** The UUID tag is what the bow puts: reading it back through the seam gives the shooter, and nothing for a foreign arrow. */
	@GameTest
	public void theTagIsReadBack(GameTestHelper helper) {
		scene(helper, s -> {
			UUID shooter = s.player().getUUID();
			Arrow tagged = s.arrow(s.player(), true);
			Arrow plain = s.arrow(s.player(), false);
			helper.assertValueEqual(Chase.shooterOf(tagged), shooter, Component.literal("tagged"));
			helper.assertTrue(Chase.shooterOf(plain) == null, "plain");
		});
		helper.succeed();
	}
}
