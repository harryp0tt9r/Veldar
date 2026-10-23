package dev.veldar.test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import net.minecraft.core.Holder;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ServerboundPlayerLoadedPacket;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.DamageTypeTags;
import net.minecraft.world.Difficulty;
import net.minecraft.world.damagesource.CombatRules;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.damagesource.DamageType;
import net.minecraft.world.damagesource.DamageTypes;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.animal.golem.IronGolem;
import net.minecraft.world.entity.monster.Witch;
import net.minecraft.world.entity.monster.zombie.Zombie;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.phys.Vec3;

import net.fabricmc.fabric.api.gametest.v1.GameTest;

import dev.veldar.combat.CombatClock;
import dev.veldar.combat.DamageHooks;
import dev.veldar.combat.DamageHooks.Stage;
import dev.veldar.power.table.PowerRules;
import dev.veldar.power.table.PowerTable;

/**
 * The damage mixin M3 and what rides on it (0.2.4): the chain of DamageHooks that LivingEntityMixin feeds with the amount
 * entering the armor step (PRE_ARMOR) and the amount after armor, Resistance and enchantments (AFTER_ARMOR), its order and
 * failure rules, that vanilla numbers are exact with the chain empty or full, and the mace ceiling (MaceCap): a mace_smash
 * hit does a player at most the table's mace_player_cap, from any attacker, on the damage the player takes. The Набат edge's observer
 * (0.2.6) sits after the ceiling and changes nothing for a player who is not on the edge. Damage tests use
 * real survival players of the player list (a FakePlayer cannot be damaged); the chain, the pvp rule, the difficulty and the
 * combat clock are global, so each test takes them and gives them back inside one synchronous step.
 */
public class DamageGameTest {
	private static final float EPSILON = 1.0E-3F;

	/** What an observer on the chain saw: the stage, whose damage, of which type, and the amount it was handed. */
	private record Seen(Stage stage, String victim, String type, float amount) {
	}

	/**
	 * Two real survival players of the player list two blocks apart, pvp on, the difficulty fixed at normal (a mob's hit on
	 * a player scales with it), the combat clock saved; everything is put back and both leave in close.
	 */
	private static final class Pair implements AutoCloseable {
		final TestUtil.Connected attacker;
		final TestUtil.Connected victim;
		private final MinecraftServer server;
		private final boolean pvp;
		private final Difficulty difficulty;
		private final Map<UUID, Long> clock = CombatClock.snapshot();

		Pair(GameTestHelper helper) {
			server = helper.getLevel().getServer();
			pvp = server.getGameRules().get(GameRules.PVP);
			server.getGameRules().set(GameRules.PVP, true, server);
			difficulty = server.getWorldData().getDifficulty();
			server.setDifficulty(Difficulty.NORMAL, true);
			attacker = TestUtil.connect(helper);
			victim = TestUtil.connect(helper);
			for (ServerPlayer player : List.of(attacker.player(), victim.player())) {
				player.setGameMode(GameType.SURVIVAL);
				// A joined player takes no damage until its client reports the world loaded
				player.connection.handleAcceptPlayerLoad(new ServerboundPlayerLoadedPacket());
			}
			Vec3 at = helper.absoluteVec(new Vec3(2.5, 1, 4.5));
			victim.player().snapTo(at.x, at.y, at.z);
		}

		ServerPlayer a() {
			return attacker.player();
		}

		ServerPlayer v() {
			return victim.player();
		}

		// A victim that survives the big numbers of the tests: 100 health, full
		void tank() {
			v().getAttribute(Attributes.MAX_HEALTH).setBaseValue(100.0);
			v().setHealth(100.0F);
		}

		@Override
		public void close() {
			attacker.leave();
			victim.leave();
			server.getGameRules().set(GameRules.PVP, pvp, server);
			server.setDifficulty(difficulty, true);
			CombatClock.restore(clock);
		}
	}

	private static Zombie zombie(GameTestHelper helper, double x, double z) {
		ServerLevel level = helper.getLevel();
		Zombie zombie = EntityTypes.ZOMBIE.create(level, EntitySpawnReason.COMMAND);
		Vec3 at = helper.absoluteVec(new Vec3(x, 1, z));
		zombie.snapTo(at.x, at.y, at.z);
		zombie.setNoAi(true);
		level.addFreshEntity(zombie);
		return zombie;
	}

	/**
	 * What the armor pieces would add, written to the attributes: a connected test player is never ticked, so the equipment
	 * detection that applies the modifiers of worn armor does not run inside a test step.
	 */
	private static void armor(LivingEntity victim, double armor, double toughness) {
		victim.getAttribute(Attributes.ARMOR).setBaseValue(armor);
		victim.getAttribute(Attributes.ARMOR_TOUGHNESS).setBaseValue(toughness);
	}

	// An observer on the chain: returns the amount as it got it and writes down what it saw
	private static DamageHooks.Registration observe(List<Seen> seen, Stage stage, int order) {
		return DamageHooks.register(stage, order, "test_observer_" + stage, (victim, source, amount) -> {
			seen.add(new Seen(stage, BuiltInRegistries.ENTITY_TYPE.getKey(victim.getType()).getPath(), source.getMsgId(), amount));
			return amount;
		});
	}

	// What vanilla's armor formula leaves of a hit on this victim (no enchantment, no Resistance on the test victims)
	private static float afterArmor(LivingEntity victim, DamageSource source, float amount) {
		return CombatRules.getDamageAfterAbsorb(victim, amount, source, (float) victim.getArmorValue(), (float) victim.getAttributeValue(Attributes.ARMOR_TOUGHNESS));
	}

	private static DamageSource maceSmash(ServerLevel level, net.minecraft.world.entity.Entity attacker) {
		return level.damageSources().mace(attacker);
	}

	// The same type with no entity behind it
	private static DamageSource maceSmashFromNowhere(ServerLevel level) {
		Holder<DamageType> type = level.registryAccess().lookupOrThrow(Registries.DAMAGE_TYPE).getOrThrow(DamageTypes.MACE_SMASH);
		return new DamageSource(type);
	}

	private static void hit(ServerLevel level, LivingEntity victim, DamageSource source, float amount) {
		victim.damageCooldownTime = 0;
		victim.hurtServer(level, source, amount);
	}

	// ----- The mixin and the chain

	/**
	 * The mixin applies, on both kinds of victim: a zombie's real blow on a player in iron armor and on another zombie
	 * reaches an observer of each stage, once, with the amount entering the armor step and the amount after it. The second is
	 * the vanilla formula's number and is what the health goes down by; the first is above it for an armored victim.
	 */
	@GameTest
	public void chainSeesRawAndAfterArmorOnPlayerAndMob(GameTestHelper helper) {
		ServerLevel level = helper.getLevel();
		List<Seen> seen = new ArrayList<>();
		try (Pair pair = new Pair(helper); DamageHooks.Registration pre = observe(seen, Stage.PRE_ARMOR, 0);
				DamageHooks.Registration after = observe(seen, Stage.AFTER_ARMOR, 0)) {
			Zombie striker = zombie(helper, 6.5, 2.5);
			Zombie target = zombie(helper, 6.5, 4.5);
			try {
				armor(pair.v(), 8.0, 0.0);
				pair.v().damageCooldownTime = 0;
				helper.assertTrue(striker.doHurtTarget(level, pair.v()), "the zombie struck the player");
				helper.assertValueEqual(seen.size(), 2, Component.literal("one look at each stage: " + seen));
				Seen raw = seen.get(0);
				Seen cut = seen.get(1);
				helper.assertTrue(raw.stage() == Stage.PRE_ARMOR && cut.stage() == Stage.AFTER_ARMOR, "PRE_ARMOR first: " + seen);
				helper.assertTrue(raw.victim().equals("player") && cut.victim().equals("player") && raw.type().equals("mob") && cut.type().equals("mob"),
					"the victim and the source are named: " + seen);
				helper.assertValueEqual(raw.amount(), 3.0F, Component.literal("the zombie's attack damage enters the armor step"));
				float expected = afterArmor(pair.v(), pair.a().damageSources().mobAttack(striker), raw.amount());
				helper.assertTrue(cut.amount() < raw.amount() - 0.5F, "armor 8 took something: " + seen);
				helper.assertTrue(Math.abs(cut.amount() - expected) < EPSILON, "after armor is the formula's number " + expected + ": " + seen);
				helper.assertTrue(Math.abs(pair.v().getMaxHealth() - pair.v().getHealth() - cut.amount()) < EPSILON,
					"and the health went down by it: " + pair.v().getHealth());

				seen.clear();
				target.damageCooldownTime = 0;
				helper.assertTrue(striker.doHurtTarget(level, target), "and struck the other zombie");
				helper.assertValueEqual(seen.size(), 2, Component.literal("the mob is looked at as well: " + seen));
				helper.assertTrue(seen.get(0).victim().equals("zombie") && seen.get(1).victim().equals("zombie"), "the victim is a zombie: " + seen);
				float expectedMob = afterArmor(target, striker.damageSources().mobAttack(striker), seen.get(0).amount());
				helper.assertTrue(seen.get(1).amount() < seen.get(0).amount() && Math.abs(seen.get(1).amount() - expectedMob) < EPSILON,
					"the zombie's own armor 2 cut it by the formula: " + seen);
				helper.assertTrue(Math.abs(target.getMaxHealth() - target.getHealth() - seen.get(1).amount()) < EPSILON, "and the health went down by it");
			} finally {
				striker.discard();
				target.discard();
			}
		}
		helper.succeed();
	}

	/**
	 * Vanilla numbers are exact whatever the chain holds: empty, as shipped (the mace ceiling only) and with identity
	 * observers at both stages, a bare player, a player in leather and a zombie take what the armor formula says, and an
	 * empty stage hands the very same float back.
	 */
	@GameTest
	public void vanillaNumbersAreUnchanged(GameTestHelper helper) {
		ServerLevel level = helper.getLevel();
		DamageHooks.Snapshot shipped = DamageHooks.snapshot();
		try (Pair pair = new Pair(helper)) {
			Zombie dummy = zombie(helper, 6.5, 2.5);
			Zombie striker = zombie(helper, 6.5, 6.5);
			try {
				// A blow armor works against (the generic type bypasses armor)
				DamageSource source = level.damageSources().mobAttack(striker);
				float[] amounts = {1.0F, 3.0F, 5.5F, 8.0F, 19.0F};
				for (int setting = 0; setting < 3; setting++) {
					DamageHooks.restore(shipped);
					List<Seen> sink = new ArrayList<>();
					DamageHooks.Registration pre = null;
					DamageHooks.Registration after = null;
					if (setting == 0) DamageHooks.clear();
					if (setting == 2) {
						pre = observe(sink, Stage.PRE_ARMOR, 0);
						after = observe(sink, Stage.AFTER_ARMOR, 500);
					}
					try {
						for (float amount : amounts) {
							for (int kind = 0; kind < 3; kind++) {
								LivingEntity victim = kind == 2 ? dummy : pair.v();
								if (kind != 2) armor(victim, kind == 1 ? 3.0 : 0.0, 0.0);
								victim.setHealth(victim.getMaxHealth());
								float expected = afterArmor(victim, source, amount);
								hit(level, victim, source, amount);
								float lost = victim.getMaxHealth() - victim.getHealth();
								helper.assertTrue(Math.abs(lost - expected) < 1.0E-4F, "setting " + setting + ", kind " + kind + ", amount " + amount
									+ ": lost " + lost + ", the formula says " + expected);
							}
						}
					} finally {
						if (pre != null) pre.close();
						if (after != null) after.close();
					}
					if (setting == 2) helper.assertValueEqual(sink.size(), 2 * amounts.length * 3, Component.literal("the observers saw every hit"));
				}
				DamageHooks.clear();
				for (Stage stage : Stage.values()) {
					float odd = 3.3333333F;
					helper.assertValueEqual(Float.floatToIntBits(DamageHooks.apply(stage, dummy, source, odd)), Float.floatToIntBits(odd),
						Component.literal("an empty " + stage + " hands the same float back"));
				}
			} finally {
				DamageHooks.restore(shipped);
				dummy.discard();
				striker.discard();
			}
		}
		helper.succeed();
	}

	/**
	 * The chain's own rules: ascending order with registration order on a tie, each hook handed what the one before
	 * returned, a hook that throws or returns NaN skipped, a negative result counted as 0, closing a registration takes the
	 * hook out, and the documented places inside AFTER_ARMOR run in the order the code says: Заслон, the heavy hit, the
	 * bonuses, the ceilings, with the mace ceiling registered last of the shipped hooks.
	 */
	@GameTest
	public void chainOrderAndFailureRules(GameTestHelper helper) {
		DamageHooks.Snapshot shipped = DamageHooks.snapshot();
		Zombie victim = zombie(helper, 6.5, 2.5);
		try {
			ServerLevel level = helper.getLevel();
			DamageSource source = level.damageSources().generic();
			helper.assertTrue(DamageHooks.ORDER_BULWARK < DamageHooks.ORDER_HEAVY_HIT && DamageHooks.ORDER_HEAVY_HIT < DamageHooks.ORDER_BONUS
				&& DamageHooks.ORDER_BONUS < DamageHooks.ORDER_CAP, "the places inside AFTER_ARMOR ascend");
			List<String> names = DamageHooks.names(Stage.AFTER_ARMOR);
			helper.assertTrue(names.contains("mace_cap") && names.getLast().equals("tocsin_edge") && names.get(names.size() - 2).equals("mace_cap"),
				"the mace ceiling is the last shipped hook that changes a hit, the Набат edge's observer follows it: " + names);
			DamageHooks.clear();

			List<String> order = new ArrayList<>();
			DamageHooks.Registration later = DamageHooks.register(Stage.AFTER_ARMOR, 300, "later", (v, s, amount) -> {
				order.add("later");
				return amount * 2.0F;
			});
			DamageHooks.Registration first = DamageHooks.register(Stage.AFTER_ARMOR, 100, "first", (v, s, amount) -> {
				order.add("first");
				return amount + 1.0F;
			});
			DamageHooks.Registration tieA = DamageHooks.register(Stage.AFTER_ARMOR, 200, "tie_a", (v, s, amount) -> {
				order.add("tie_a");
				return amount + 10.0F;
			});
			DamageHooks.Registration tieB = DamageHooks.register(Stage.AFTER_ARMOR, 200, "tie_b", (v, s, amount) -> {
				order.add("tie_b");
				return amount * 3.0F;
			});
			helper.assertValueEqual(DamageHooks.names(Stage.AFTER_ARMOR), List.of("first", "tie_a", "tie_b", "later"), Component.literal("the order of names"));
			// (2 + 1 + 10) * 3 * 2
			helper.assertValueEqual(DamageHooks.apply(Stage.AFTER_ARMOR, victim, source, 2.0F), 78.0F, Component.literal("each is handed the one before's result"));
			helper.assertValueEqual(order, List.of("first", "tie_a", "tie_b", "later"), Component.literal("the order they ran in"));
			helper.assertValueEqual(DamageHooks.apply(Stage.PRE_ARMOR, victim, source, 2.0F), 2.0F, Component.literal("the other stage is untouched"));
			tieA.close();
			helper.assertValueEqual(DamageHooks.apply(Stage.AFTER_ARMOR, victim, source, 2.0F), 18.0F, Component.literal("a closed registration is gone: (2 + 1) * 3 * 2"));
			tieB.close();
			first.close();
			later.close();
			helper.assertValueEqual(DamageHooks.names(Stage.AFTER_ARMOR), List.of(), Component.literal("all gone"));

			// A hook that throws, one that returns NaN and one that goes negative never break a hit
			try (DamageHooks.Registration bad = DamageHooks.register(Stage.PRE_ARMOR, 1, "throws", (v, s, amount) -> {
				throw new IllegalStateException("a broken hook of a test");
			}); DamageHooks.Registration nan = DamageHooks.register(Stage.PRE_ARMOR, 2, "nan", (v, s, amount) -> Float.NaN);
					DamageHooks.Registration plus = DamageHooks.register(Stage.PRE_ARMOR, 3, "plus", (v, s, amount) -> amount + 4.0F)) {
				helper.assertValueEqual(DamageHooks.apply(Stage.PRE_ARMOR, victim, source, 1.0F), 5.0F, Component.literal("the broken ones are skipped, the rest runs"));
			}
			try (DamageHooks.Registration below = DamageHooks.register(Stage.AFTER_ARMOR, 1, "below", (v, s, amount) -> amount - 100.0F)) {
				helper.assertValueEqual(DamageHooks.apply(Stage.AFTER_ARMOR, victim, source, 3.0F), 0.0F, Component.literal("a negative result is 0"));
			}
		} finally {
			DamageHooks.restore(shipped);
			victim.discard();
		}
		helper.succeed();
	}

	/**
	 * Witch overrides getDamageAfterMagicAbsorb and cuts the amount after super (the DamageHooks Javadoc): a hit of a type she
	 * resists reaches the AFTER_ARMOR observer at its whole number while she loses 15% of it, and a hit of another type is
	 * seen and lost whole, so on a witch AFTER_ARMOR is not the damage dealt.
	 */
	@GameTest
	public void witchCutComesAfterTheChain(GameTestHelper helper) {
		ServerLevel level = helper.getLevel();
		List<Seen> seen = new ArrayList<>();
		Witch witch = EntityTypes.WITCH.create(level, EntitySpawnReason.COMMAND);
		witch.snapTo(helper.absoluteVec(new Vec3(6.5, 1, 2.5)));
		witch.setNoAi(true);
		level.addFreshEntity(witch);
		try (DamageHooks.Registration after = observe(seen, Stage.AFTER_ARMOR, 0)) {
			DamageSource magic = level.damageSources().magic();
			DamageSource generic = level.damageSources().generic();
			helper.assertTrue(magic.is(DamageTypeTags.WITCH_RESISTANT_TO) && !generic.is(DamageTypeTags.WITCH_RESISTANT_TO), "magic is resisted, generic is not");
			float full = witch.getMaxHealth();
			witch.setHealth(full);
			hit(level, witch, magic, 10.0F);
			helper.assertValueEqual(seen.size(), 1, Component.literal("one look: " + seen));
			helper.assertValueEqual(seen.getFirst().amount(), 10.0F, Component.literal("the observer sees the whole 10"));
			helper.assertTrue(Math.abs(full - witch.getHealth() - 1.5F) < EPSILON, "and she loses 15% of it: " + witch.getHealth());
			seen.clear();
			witch.setHealth(full);
			hit(level, witch, generic, 10.0F);
			helper.assertValueEqual(seen.getFirst().amount(), 10.0F, Component.literal("a type she does not resist: seen 10"));
			helper.assertTrue(Math.abs(full - witch.getHealth() - 10.0F) < EPSILON, "and lost 10: " + witch.getHealth());
		} finally {
			witch.discard();
		}
		helper.succeed();
	}

	// ----- The mace ceiling

	/**
	 * A real smash: a mace in the hand of a player who has fallen seven blocks, through Player.attack. The blow carries the
	 * type mace_smash with the attacker as its entity, enters the armor step far above 10, is 10 after the ceiling, and a
	 * player with 20 health is left with 10.
	 */
	@GameTest
	public void realSmashOnAPlayerDoesTen(GameTestHelper helper) {
		List<Seen> before = new ArrayList<>();
		List<Seen> afterCap = new ArrayList<>();
		DamageSource[] struck = new DamageSource[1];
		try (Pair pair = new Pair(helper); DamageHooks.Registration pre = observe(before, Stage.PRE_ARMOR, 0);
				DamageHooks.Registration low = observe(before, Stage.AFTER_ARMOR, 0);
				DamageHooks.Registration high = DamageHooks.register(Stage.AFTER_ARMOR, DamageHooks.ORDER_CAP + 1, "test_after_cap", (v, s, amount) -> {
					afterCap.add(new Seen(Stage.AFTER_ARMOR, "player", s.getMsgId(), amount));
					struck[0] = s;
					return amount;
				})) {
			pair.a().setItemSlot(EquipmentSlot.MAINHAND, new ItemStack(Items.MACE));
			pair.a().fallDistance = 7.0;
			pair.v().damageCooldownTime = 0;
			pair.a().attack(pair.v());
			helper.assertValueEqual(before.size(), 2, Component.literal("one look at each stage before the ceiling: " + before));
			helper.assertTrue(before.get(0).amount() > 15.0F, "the smash enters the armor step far above 10: " + before);
			helper.assertTrue(before.get(1).amount() > 15.0F, "and nothing cut it before the ceiling: " + before);
			helper.assertValueEqual(afterCap.size(), 1, Component.literal("one hit"));
			helper.assertTrue(struck[0].is(DamageTypes.MACE_SMASH) && struck[0].getEntity() == pair.a(), "the whole smash is minecraft:mace_smash with the attacker");
			helper.assertValueEqual(afterCap.getFirst().amount(), 10.0F, Component.literal("10 after the ceiling"));
			helper.assertValueEqual(pair.v().getHealth(), 10.0F, Component.literal("20 health, a smash from seven blocks: 10 left"));
			pair.a().fallDistance = 0.0;
		}
		helper.succeed();
	}

	/**
	 * The ceiling is for every attacker and a player victim only: a mob's smash and a smash with nobody behind it do a
	 * player 10, a smash by a player does a mob (an iron golem) the full amount, and a mace blow that is not a smash is not
	 * touched, neither the raw player_attack of a mace-holder nor a real blow of one who has not fallen.
	 */
	@GameTest
	public void ceilingForEveryAttackerOnPlayersOnly(GameTestHelper helper) {
		ServerLevel level = helper.getLevel();
		try (Pair pair = new Pair(helper)) {
			Zombie wielder = zombie(helper, 6.5, 2.5);
			IronGolem golem = EntityTypes.IRON_GOLEM.create(level, EntitySpawnReason.COMMAND);
			golem.snapTo(helper.absoluteVec(new Vec3(6.5, 1, 4.5)));
			golem.setNoAi(true);
			level.addFreshEntity(golem);
			try {
				pair.tank();
				// A mob's smash: 25 on a player of 100 health leaves 90
				hit(level, pair.v(), maceSmash(level, wielder), 25.0F);
				helper.assertValueEqual(pair.v().getHealth(), 90.0F, Component.literal("a zombie's smash does 10"));
				// Nobody behind the type
				pair.v().setHealth(100.0F);
				hit(level, pair.v(), maceSmashFromNowhere(level), 40.0F);
				helper.assertValueEqual(pair.v().getHealth(), 90.0F, Component.literal("a smash from nowhere does 10 too"));
				// Under the ceiling nothing is added or taken
				pair.v().setHealth(100.0F);
				hit(level, pair.v(), maceSmash(level, pair.a()), 7.0F);
				helper.assertValueEqual(pair.v().getHealth(), 93.0F, Component.literal("a smash of 7 is 7"));
				// The same 25 from a mace-holder that is not a smash is not capped
				pair.v().setHealth(100.0F);
				pair.a().setItemSlot(EquipmentSlot.MAINHAND, new ItemStack(Items.MACE));
				hit(level, pair.v(), level.damageSources().playerAttack(pair.a()), 25.0F);
				helper.assertValueEqual(pair.v().getHealth(), 75.0F, Component.literal("a mace blow that is not a smash does 25"));
				// A real blow with the mace and no fall is the same type as a sword's
				List<Seen> seen = new ArrayList<>();
				try (DamageHooks.Registration look = observe(seen, Stage.AFTER_ARMOR, 0)) {
					pair.a().fallDistance = 1.0;
					pair.v().setHealth(100.0F);
					pair.v().damageCooldownTime = 0;
					pair.a().attack(pair.v());
					helper.assertTrue(seen.size() == 1 && seen.getFirst().type().equals("player"), "a blow without a fall is a player_attack: " + seen);
					pair.a().fallDistance = 0.0;
				}
				// The mob takes the full smash: 100 health, 25 off (a golem has no armor)
				golem.setHealth(golem.getMaxHealth());
				hit(level, golem, maceSmash(level, pair.a()), 25.0F);
				helper.assertValueEqual(golem.getMaxHealth() - golem.getHealth(), 25.0F, Component.literal("a mob takes the full 25"));
				golem.setHealth(golem.getMaxHealth());
				hit(level, golem, maceSmashFromNowhere(level), 60.0F);
				helper.assertValueEqual(golem.getMaxHealth() - golem.getHealth(), 60.0F, Component.literal("and the full 60 with nobody behind it"));
			} finally {
				wielder.discard();
				golem.discard();
			}
		}
		helper.succeed();
	}

	/**
	 * The ceiling is on the damage the player takes, after armor: a player in leather (armor barely cuts a hit this big) is
	 * held to 10, a player in full diamond takes what the armor leaves, which is under 10 and more than a 10 cut again by
	 * the armor would be, and a player in diamond hit harder still is held to 10.
	 */
	@GameTest
	public void ceilingIsOnTheDamageTaken(GameTestHelper helper) {
		ServerLevel level = helper.getLevel();
		try (Pair pair = new Pair(helper)) {
			pair.tank();
			DamageSource smash = maceSmash(level, pair.a());
			armor(pair.v(), 3.0, 0.0);
			float leather = afterArmor(pair.v(), smash, 22.0F);
			helper.assertTrue(leather > 10.0F, "leather leaves more than 10 of 22: " + leather);
			hit(level, pair.v(), smash, 22.0F);
			helper.assertValueEqual(pair.v().getHealth(), 90.0F, Component.literal("held to 10"));

			// Full diamond: 3 + 8 + 6 + 3 armor, 2 toughness in each piece
			armor(pair.v(), 20.0, 8.0);
			float diamond = afterArmor(pair.v(), smash, 22.0F);
			float cutTwice = afterArmor(pair.v(), smash, 10.0F);
			helper.assertTrue(diamond < 10.0F && diamond > cutTwice + 1.0F, "diamond leaves " + diamond + " of 22, a capped raw 10 would leave " + cutTwice);
			pair.v().setHealth(100.0F);
			hit(level, pair.v(), smash, 22.0F);
			helper.assertTrue(Math.abs(100.0F - pair.v().getHealth() - diamond) < EPSILON, "a hit under the ceiling after armor is the armor's number: " + pair.v().getHealth());
			float heavy = afterArmor(pair.v(), smash, 60.0F);
			helper.assertTrue(heavy > 10.0F, "a heavier smash gets over 10 through diamond: " + heavy);
			pair.v().setHealth(100.0F);
			hit(level, pair.v(), smash, 60.0F);
			helper.assertValueEqual(pair.v().getHealth(), 90.0F, Component.literal("and is held to 10"));
		}
		helper.succeed();
	}

	/**
	 * The ceiling runs after every other AFTER_ARMOR hook (its Javadoc: no bonus can lift it, and it sees what the cuts left),
	 * checked with stand-ins at the documented places: a cut at ORDER_HEAVY_HIT and a bonus of 50 at ORDER_BONUS. A smash of 8
	 * cut to 6 and raised to 56 does 10; with the bonus gone, a smash of 30 cut to 5 does 5 (a ceiling that ran first would
	 * hold the 30 to 10 and let the cut take it to 0). The names list the stand-ins before mace_cap, last of all.
	 */
	@GameTest
	public void ceilingRunsAfterTheOtherHooks(GameTestHelper helper) {
		ServerLevel level = helper.getLevel();
		try (Pair pair = new Pair(helper)) {
			pair.tank();
			DamageSource smash = maceSmash(level, pair.a());
			try (DamageHooks.Registration cut = DamageHooks.register(Stage.AFTER_ARMOR, DamageHooks.ORDER_HEAVY_HIT, "test_cut",
					(v, s, amount) -> amount > 20.0F ? amount - 25.0F : amount - 2.0F);
					DamageHooks.Registration bonus = DamageHooks.register(Stage.AFTER_ARMOR, DamageHooks.ORDER_BONUS, "test_bonus", (v, s, amount) -> amount + 50.0F)) {
				hit(level, pair.v(), smash, 8.0F);
				helper.assertValueEqual(pair.v().getHealth(), 90.0F, Component.literal("8 cut to 6, raised to 56: the ceiling holds it to 10"));
				pair.v().setHealth(100.0F);
				hit(level, pair.v(), level.damageSources().playerAttack(pair.a()), 8.0F);
				helper.assertValueEqual(pair.v().getHealth(), 44.0F, Component.literal("and a hit that is not a smash gets the whole 56"));
				List<String> names = DamageHooks.names(Stage.AFTER_ARMOR);
				helper.assertTrue(names.indexOf("test_cut") < names.indexOf("test_bonus") && names.indexOf("test_bonus") < names.indexOf("mace_cap")
					&& names.indexOf("mace_cap") == names.size() - 2 && names.getLast().equals("tocsin_edge"), "the stand-ins run before the ceiling: " + names);
				bonus.close();
				pair.v().setHealth(100.0F);
				hit(level, pair.v(), smash, 30.0F);
				helper.assertValueEqual(pair.v().getHealth(), 95.0F, Component.literal("30 cut to 5 by an earlier hook: the ceiling leaves the 5"));
			}
		}
		helper.succeed();
	}

	/** The ceiling is the table's number (mace_player_cap), not a constant of the code; a /reload that changes it changes it. */
	@GameTest
	public void ceilingFollowsTheTable(GameTestHelper helper) {
		ServerLevel level = helper.getLevel();
		try (Pair pair = new Pair(helper)) {
			pair.tank();
			PowerRules loose = new PowerRules(2, 0.75, 0.60, 200, 0.30, 0.10, true, true, 16.5F);
			TestUtil.withTable(table -> new PowerTable(table.defs(), table.masters(), loose, table.revision()), () -> {
				hit(level, pair.v(), maceSmash(level, pair.a()), 30.0F);
				helper.assertValueEqual(pair.v().getHealth(), 83.5F, Component.literal("a table that says 16.5"));
			});
			pair.v().setHealth(100.0F);
			hit(level, pair.v(), maceSmash(level, pair.a()), 30.0F);
			helper.assertValueEqual(pair.v().getHealth(), 90.0F, Component.literal("and the shipped table says 10 again"));
		}
		helper.succeed();
	}
}
