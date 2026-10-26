package dev.veldar.test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.function.ToLongFunction;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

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
import net.minecraft.world.damagesource.DamageSources;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.animal.cow.Cow;
import net.minecraft.world.entity.monster.Creeper;
import net.minecraft.world.entity.monster.skeleton.Skeleton;
import net.minecraft.world.entity.monster.warden.Warden;
import net.minecraft.world.entity.monster.zombie.Zombie;
import net.minecraft.world.entity.npc.villager.Villager;
import net.minecraft.world.entity.projectile.arrow.Arrow;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.phys.Vec3;

import net.fabricmc.fabric.api.entity.FakePlayer;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.fabricmc.loader.api.FabricLoader;

import dev.veldar.Veldar;
import dev.veldar.combat.CombatClock;
import dev.veldar.combat.DamageHooks;
import dev.veldar.cooldown.CooldownService;
import dev.veldar.mana.ManaService;
import dev.veldar.power.DispatchReport;
import dev.veldar.power.LoadoutService;
import dev.veldar.power.PowerDispatcher;
import dev.veldar.power.PowerKey;
import dev.veldar.sign.Sign;
import dev.veldar.sign.SignIds;
import dev.veldar.sign.SignService;
import dev.veldar.windfall.Berserk;

/**
 * Берсерк (0.2.13, docs/powers/windfall.md «Ступень 1»): the press (3 Ether, the 20 s lock, the notice, the sign, the ring and the
 * roar), the 10 s and what ends them, the attack speed that follows the axe in the hand, the 30% more of an axe blow on an enemy
 * (never a boss, a villager, an animal; never an arrow or thorns) and the 40% more of every mob hit on the raging player, axe in
 * the hand or not (never a player's hit, a fall or lava; never in creative). The scene is a real survival player of the player
 * list with the stage-1 axe in the main hand, at the height of 230 blocks; the mobs stand still in the air. The clock of the rages
 * is a seam the test holds. The numbers of the card are written out here again.
 */
public class BerserkGameTest {
	private static final Identifier BERSERK = TestUtil.id("berserk");
	private static final double SKY = 230.0;
	private static final float EPSILON = 1.0E-4F;

	/** The raging player, the clock of the rages, the mobs to clear. */
	static final class Scene implements AutoCloseable {
		final GameTestHelper helper;
		final MinecraftServer server;
		final ServerLevel level;
		final TestUtil.Connected owner;
		final double x;
		final double z;
		long now = 100_000;
		private final ToLongFunction<MinecraftServer> clockBefore;
		private final List<Entity> spawned = new ArrayList<>();
		private boolean left;

		Scene(GameTestHelper helper) {
			this.helper = helper;
			this.server = helper.getLevel().getServer();
			this.level = helper.getLevel();
			Vec3 base = helper.absoluteVec(new Vec3(2.5, 0, 2.5));
			this.x = base.x;
			this.z = base.z;
			clockBefore = Berserk.setClock(s -> now);
			Berserk.forgetAll();
			owner = TestUtil.connect(helper);
			ServerPlayer p = player();
			p.setGameMode(GameType.SURVIVAL);
			p.connection.handleAcceptPlayerLoad(new ServerboundPlayerLoadedPacket());
			p.snapTo(x, SKY, z);
			p.setOnGround(true);
			p.setItemSlot(EquipmentSlot.MAINHAND, TestUtil.master(helper, "windfall", p.nameAndId(), 1));
			ManaService.fill(p);
			owner.sent();
		}

		ServerPlayer player() {
			return owner.player();
		}

		<T extends Entity> T spawn(EntityType<T> type, double dx, double dz) {
			// The scene may reach a chunk nobody keeps loaded: made before the mob goes in, held for this synchronous step
			level.getChunk(Mth.floor(x + dx) >> 4, Mth.floor(z + dz) >> 4);
			T entity = type.create(level, EntitySpawnReason.COMMAND);
			entity.snapTo(x + dx, SKY, z + dz);
			if (entity instanceof Mob mob) {
				mob.setNoAi(true);
				mob.setPersistenceRequired();
			}
			level.addFreshEntity(entity);
			EntityAccess.await(helper, level, entity);
			spawned.add(entity);
			return entity;
		}

		Zombie zombie(double dx) {
			return spawn(EntityTypes.ZOMBIE, dx, 3);
		}

		/** X with the real dispatcher. */
		DispatchReport press() {
			return PowerDispatcher.dispatch(player(), PowerKey.X, LoadoutService.get(player()));
		}

		/** The clock moves and the scheduler's pass runs once for every tick it reaches. */
		void advance(long ticks) {
			for (long i = 0; i < ticks; i++) {
				now++;
				Berserk.pass(server);
			}
		}

		// The owner leaves the server here, not at the close
		void leave() {
			left = true;
			CombatClock.clear(player());
			ManaTestUtil.done(player());
			owner.leave();
		}

		@Override
		public void close() {
			Berserk.forgetAll();
			for (Entity entity : spawned) entity.discard();
			if (!left) {
				SignService.clear(player());
				CombatClock.clear(player());
				ManaTestUtil.done(player());
				owner.leave();
			}
			Berserk.setClock(clockBefore);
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
		}, "windfall");
	}

	private static List<String> steps(DispatchReport report) {
		return report.steps().stream().map(step -> step.power().getPath() + " " + step.outcome()).toList();
	}

	private static float afterChain(Entity victim, DamageSource source, float amount) {
		return DamageHooks.apply(DamageHooks.Stage.AFTER_ARMOR, (net.minecraft.world.entity.LivingEntity) victim, source, amount);
	}

	private static void assertNear(GameTestHelper helper, float actual, float expected, String what) {
		helper.assertTrue(Math.abs(actual - expected) < EPSILON, what + ": expected " + expected + ", was " + actual);
	}

	private static double speedBonus(ServerPlayer p) {
		AttributeModifier modifier = p.getAttribute(Attributes.ATTACK_SPEED).getModifier(Berserk.SPEED);
		return modifier == null ? 0.0 : modifier.amount();
	}

	// ----- The press

	/**
	 * X with the stage-1 axe in the hand: the rage runs for 200 ticks, the notice says 10 s, the Ether takes 3, the lock is 20 s,
	 * the attack speed is up by a quarter (ADD_MULTIPLIED_TOTAL) and the sign «Ярость» hangs with the 10 s as its ring.
	 */
	@GameTest
	public void pressStartsTheRage(GameTestHelper helper) {
		scene(helper, s -> {
			DispatchReport report = s.press();
			helper.assertValueEqual(steps(report), List.of("berserk FIRED"), Component.literal("X fired the Берсерк"));
			helper.assertValueEqual(report.line(), "[Наследие] Берсерк: ярость на 10 с.", Component.literal("the notice"));
			helper.assertValueEqual(ManaService.centi(s.player()), 700, Component.literal("3 Ether"));
			helper.assertValueEqual(CooldownService.remainingTicks(s.player(), BERSERK), 400, Component.literal("the lock of 20 s"));
			helper.assertTrue(Berserk.raging(s.player()), "the rage runs");
			helper.assertValueEqual(Berserk.endTick(s.player().getUUID()), s.now + 200, Component.literal("for 10 s"));
			AttributeModifier modifier = s.player().getAttribute(Attributes.ATTACK_SPEED).getModifier(Berserk.SPEED);
			helper.assertTrue(modifier != null, "the attack speed modifier is on");
			helper.assertValueEqual(modifier.amount(), 0.25, Component.literal("a quarter"));
			helper.assertValueEqual(modifier.operation(), AttributeModifier.Operation.ADD_MULTIPLIED_TOTAL, Component.literal("of the total"));
			List<Sign> signs = SignService.signs(s.player());
			helper.assertTrue(signs.stream().anyMatch(sign -> sign.id().equals(SignIds.BERSERK) && sign.total() == 200 && sign.remaining() == 200), "the sign: " + signs);
		});
		helper.succeed();
	}

	/** A second press inside the lock is the lock's: nothing taken, the rage not started over. */
	@GameTest
	public void aSecondPressIsLocked(GameTestHelper helper) {
		scene(helper, s -> {
			s.press();
			s.advance(50);
			DispatchReport again = s.press();
			helper.assertValueEqual(steps(again), List.of("berserk ON_COOLDOWN"), Component.literal("the lock"));
			helper.assertValueEqual(ManaService.centi(s.player()), 700, Component.literal("took nothing more"));
			helper.assertValueEqual(Berserk.endTick(s.player().getUUID()), s.now - 50 + 200, Component.literal("the same end"));
		});
		helper.succeed();
	}

	/** Under 3 Ether the press is refused before anything happens: no rage, no lock, nothing taken. */
	@GameTest
	public void tooLittleEtherDoesNotRage(GameTestHelper helper) {
		scene(helper, s -> {
			ManaService.set(s.player(), 299);
			DispatchReport report = s.press();
			helper.assertValueEqual(steps(report), List.of("berserk NO_MANA"), Component.literal("refused for the Ether"));
			helper.assertFalse(Berserk.raging(s.player()), "no rage");
			helper.assertTrue(CooldownService.ready(s.player(), BERSERK), "no lock");
			helper.assertValueEqual(ManaService.centi(s.player()), 299, Component.literal("nothing taken"));
			helper.assertValueEqual(speedBonus(s.player()), 0.0, Component.literal("no speed"));
		});
		helper.succeed();
	}

	/** A stick in the hand gives X to nobody: the Берсерк is the axe's, the axe must be in the hand. */
	@GameTest
	public void noAxeNoPress(GameTestHelper helper) {
		scene(helper, s -> {
			s.player().setItemSlot(EquipmentSlot.MAINHAND, new ItemStack(Items.STICK));
			DispatchReport report = s.press();
			helper.assertTrue(report.steps().stream().noneMatch(step -> step.power().equals(BERSERK)), "the axe's power is not asked: " + steps(report));
			helper.assertFalse(Berserk.raging(s.player()), "no rage");
			helper.assertValueEqual(ManaService.centi(s.player()), 1000, Component.literal("nothing spent"));
		});
		helper.succeed();
	}

	/** The press shows itself: 24 points of resin dust at the feet and the roar of a ravager, high. */
	@GameTest
	public void thePressRoarsAndRings(GameTestHelper helper) {
		scene(helper, s -> {
			s.press();
			List<Object> sent = s.owner.sent();
			List<ClientboundLevelParticlesPacket> ring = TestUtil.Connected.only(sent, ClientboundLevelParticlesPacket.class).stream()
				.filter(packet -> packet.particle() instanceof DustParticleOptions dust && Math.abs(dust.getColor().x() - 0x7A / 255.0F) < 0.01F
					&& Math.abs(dust.getColor().y() - 0x5C / 255.0F) < 0.01F && Math.abs(dust.getColor().z() - 0x34 / 255.0F) < 0.01F)
				.toList();
			helper.assertValueEqual(ring.size(), 24, Component.literal("a ring of 24 points of resin"));
			List<ClientboundSoundPacket> roars = TestUtil.Connected.only(sent, ClientboundSoundPacket.class).stream()
				.filter(packet -> packet.getSound().value().location().equals(SoundEvents.RAVAGER_ROAR.location())).toList();
			helper.assertValueEqual(roars.size(), 1, Component.literal("one roar"));
			helper.assertTrue(roars.getFirst().getPitch() > 1.0F, "high");
		});
		helper.succeed();
	}

	// ----- The 10 s and what ends them

	/** The rage holds for 199 ticks and is over at the 200th: the speed and the sign come off. */
	@GameTest
	public void theRageEndsAfterTenSeconds(GameTestHelper helper) {
		scene(helper, s -> {
			s.press();
			s.advance(199);
			helper.assertTrue(Berserk.raging(s.player()), "still raging at 199");
			helper.assertValueEqual(speedBonus(s.player()), 0.25, Component.literal("still quick at 199"));
			s.advance(1);
			helper.assertFalse(Berserk.raging(s.player()), "over at 200");
			helper.assertValueEqual(Berserk.rages(), 0, Component.literal("forgotten"));
			helper.assertValueEqual(speedBonus(s.player()), 0.0, Component.literal("the speed is off"));
			helper.assertFalse(SignService.has(s.player(), SignIds.BERSERK), "the sign is off");
		});
		helper.succeed();
	}

	/** The speed follows the axe: a stick in the hand takes it off at the next tick, the axe back puts it on; the rage runs on. */
	@GameTest
	public void theSpeedFollowsTheAxe(GameTestHelper helper) {
		scene(helper, s -> {
			s.press();
			ItemStack axe = s.player().getMainHandItem();
			s.player().setItemSlot(EquipmentSlot.MAINHAND, new ItemStack(Items.STICK));
			s.advance(1);
			helper.assertValueEqual(speedBonus(s.player()), 0.0, Component.literal("no speed with a stick"));
			helper.assertTrue(Berserk.raging(s.player()), "the rage runs on");
			s.player().setItemSlot(EquipmentSlot.MAINHAND, axe);
			s.advance(1);
			helper.assertValueEqual(speedBonus(s.player()), 0.25, Component.literal("the speed is back with the axe"));
		});
		helper.succeed();
	}

	/** A dead player's rage ends at the next tick; one who leaves loses it at once (and the transient speed with them). */
	@GameTest
	public void deathAndLeavingEndTheRage(GameTestHelper helper) {
		scene(helper, s -> {
			s.press();
			s.player().setHealth(0.0F);
			s.advance(1);
			helper.assertFalse(Berserk.raging(s.player()), "a dead player rages no more");
			helper.assertValueEqual(speedBonus(s.player()), 0.0, Component.literal("and has no speed"));
			s.player().setHealth(20.0F);
			Berserk.start(s.player());
			helper.assertValueEqual(Berserk.rages(), 1, Component.literal("raging again"));
			s.leave();
			helper.assertValueEqual(Berserk.rages(), 0, Component.literal("leaving ends it"));
		});
		helper.succeed();
	}

	// ----- The blow

	/**
	 * An axe blow of the raging player on an enemy does 30% more after armor; before the press, after the rage, with a stick in
	 * the hand, on a boss, a villager or a cow, by the player's arrow or thorns, it does what it did.
	 */
	@GameTest
	public void theAxeBlowDoesMoreToEnemies(GameTestHelper helper) {
		scene(helper, s -> {
			ServerPlayer p = s.player();
			DamageSources d = s.level.damageSources();
			Zombie zombie = s.zombie(2);
			Warden warden = s.spawn(EntityTypes.WARDEN, -3, 3);
			Villager villager = s.spawn(EntityTypes.VILLAGER, 4, 3);
			Cow cow = s.spawn(EntityTypes.COW, -5, 3);
			Arrow arrow = new Arrow(s.level, p, new ItemStack(Items.ARROW), new ItemStack(Items.BOW));
			try {
				assertNear(helper, afterChain(zombie, d.playerAttack(p), 10.0F), 10.0F, "before the press");
				s.press();
				assertNear(helper, afterChain(zombie, d.playerAttack(p), 10.0F), 13.0F, "a blow of the raging axe");
				assertNear(helper, afterChain(warden, d.playerAttack(p), 10.0F), 10.0F, "a boss is no enemy of the powers");
				assertNear(helper, afterChain(villager, d.playerAttack(p), 10.0F), 10.0F, "a villager");
				assertNear(helper, afterChain(cow, d.playerAttack(p), 10.0F), 10.0F, "a cow");
				assertNear(helper, afterChain(zombie, d.arrow(arrow, p), 10.0F), 10.0F, "the player's arrow");
				assertNear(helper, afterChain(zombie, d.thorns(p), 10.0F), 10.0F, "the player's thorns");
				ItemStack axe = p.getMainHandItem();
				p.setItemSlot(EquipmentSlot.MAINHAND, new ItemStack(Items.STICK));
				assertNear(helper, afterChain(zombie, d.playerAttack(p), 10.0F), 10.0F, "a blow with a stick");
				p.setItemSlot(EquipmentSlot.MAINHAND, axe);
				s.advance(200);
				assertNear(helper, afterChain(zombie, d.playerAttack(p), 10.0F), 10.0F, "after the rage");
			} finally {
				arrow.discard();
			}
		});
		helper.succeed();
	}

	/** Through the real hurt of a zombie: the raging blow takes 1.3 times what the same blow took from a twin zombie before. */
	@GameTest
	public void aRealBlowHurtsMore(GameTestHelper helper) {
		scene(helper, s -> {
			ServerPlayer p = s.player();
			Zombie calm = s.zombie(2);
			Zombie raged = s.zombie(-2);
			calm.hurtServer(s.level, s.level.damageSources().playerAttack(p), 8.0F);
			float before = calm.getMaxHealth() - calm.getHealth();
			s.press();
			raged.hurtServer(s.level, s.level.damageSources().playerAttack(p), 8.0F);
			float during = raged.getMaxHealth() - raged.getHealth();
			helper.assertTrue(before > 0.0F, "the calm blow hurt");
			assertNear(helper, during, before * 1.3F, "the raging blow");
		});
		helper.succeed();
	}

	// ----- The price

	/**
	 * Every mob hit on the raging player does 40% more after armor: a blow, a skeleton's arrow, a creeper's blast, an explosion
	 * nobody caused; with a stick in the hand too. A player's blow, a fall and lava do what they did; so does every hit before the
	 * press and after the rage, and on a player in creative mode.
	 */
	@GameTest
	public void mobHitsHurtTheRagingPlayerMore(GameTestHelper helper) {
		scene(helper, s -> {
			ServerPlayer p = s.player();
			DamageSources d = s.level.damageSources();
			Zombie zombie = s.zombie(2);
			Skeleton skeleton = s.spawn(EntityTypes.SKELETON, -3, 3);
			Creeper creeper = s.spawn(EntityTypes.CREEPER, 4, 3);
			FakePlayer other = TestUtil.fakePlayer(helper, GameType.SURVIVAL);
			Arrow arrow = new Arrow(s.level, skeleton, new ItemStack(Items.ARROW), new ItemStack(Items.BOW));
			try {
				assertNear(helper, afterChain(p, d.mobAttack(zombie), 10.0F), 10.0F, "before the press");
				s.press();
				assertNear(helper, afterChain(p, d.mobAttack(zombie), 10.0F), 14.0F, "a zombie's blow");
				assertNear(helper, afterChain(p, d.arrow(arrow, skeleton), 10.0F), 14.0F, "a skeleton's arrow");
				assertNear(helper, afterChain(p, d.explosion(creeper, creeper), 10.0F), 14.0F, "a creeper's blast");
				assertNear(helper, afterChain(p, d.explosion(null, null), 10.0F), 14.0F, "an explosion nobody caused");
				assertNear(helper, afterChain(p, d.playerAttack(other), 10.0F), 10.0F, "a player's blow");
				assertNear(helper, afterChain(p, d.fall(), 10.0F), 10.0F, "a fall");
				assertNear(helper, afterChain(p, d.lava(), 10.0F), 10.0F, "lava");
				p.setItemSlot(EquipmentSlot.MAINHAND, new ItemStack(Items.STICK));
				s.advance(1);
				assertNear(helper, afterChain(p, d.mobAttack(zombie), 10.0F), 14.0F, "the price stays without the axe");
				p.setGameMode(GameType.CREATIVE);
				assertNear(helper, afterChain(p, d.mobAttack(zombie), 10.0F), 10.0F, "creative");
				p.setGameMode(GameType.SURVIVAL);
				s.advance(199);
				assertNear(helper, afterChain(p, d.mobAttack(zombie), 10.0F), 10.0F, "after the rage");
			} finally {
				arrow.discard();
			}
		});
		helper.succeed();
	}

	/** Through the real hurt of a player: a zombie's blow on the raging player takes 1.4 times what it took from a calm one. */
	@GameTest
	public void aRealMobHitHurtsMore(GameTestHelper helper) {
		scene(helper, s -> {
			ServerPlayer p = s.player();
			TestUtil.Connected calm = TestUtil.connect(helper);
			try {
				calm.player().setGameMode(GameType.SURVIVAL);
				calm.player().connection.handleAcceptPlayerLoad(new ServerboundPlayerLoadedPacket());
				calm.player().snapTo(s.x + 1, SKY, s.z);
				Zombie zombie = s.zombie(2);
				calm.player().hurtServer(s.level, s.level.damageSources().mobAttack(zombie), 4.0F);
				float before = calm.player().getMaxHealth() - calm.player().getHealth();
				s.press();
				p.hurtServer(s.level, s.level.damageSources().mobAttack(zombie), 4.0F);
				float during = p.getMaxHealth() - p.getHealth();
				helper.assertTrue(before > 0.0F, "the calm player was hurt");
				assertNear(helper, during, before * 1.4F, "the raging player");
			} finally {
				CombatClock.clear(calm.player());
				calm.leave();
			}
		});
		helper.succeed();
	}

	// ----- Texts

	/** The notice, the power's name, the sign's name and the axe's first line are in both lang files. */
	@GameTest
	public void theTextsAreInBothLangFiles(GameTestHelper helper) {
		try {
			for (String language : List.of("ru_ru", "en_us")) {
				String file = "assets/" + Veldar.MOD_ID + "/lang/" + language + ".json";
				JsonObject json = JsonParser.parseString(Files.readString(FabricLoader.getInstance().getModContainer(Veldar.MOD_ID).orElseThrow().findPath(file).orElseThrow(),
					StandardCharsets.UTF_8)).getAsJsonObject();
				helper.assertValueEqual(json.get(Berserk.RAGE).getAsString(), "Берсерк: ярость на %s с.", Component.literal(language + " notice"));
				helper.assertValueEqual(json.get("veldar.power.berserk").getAsString(), "Берсерк", Component.literal(language + " name"));
				helper.assertValueEqual(json.get(Sign.nameKey(SignIds.BERSERK)).getAsString(), "Ярость", Component.literal(language + " sign"));
				helper.assertValueEqual(json.get("veldar.master.windfall.desc.1").getAsString(), "Ступень 1: Берсерк", Component.literal(language + " axe line"));
			}
		} catch (java.io.IOException e) {
			throw new IllegalStateException(e);
		}
		helper.succeed();
	}
}
