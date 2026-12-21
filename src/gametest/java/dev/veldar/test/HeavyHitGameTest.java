package dev.veldar.test;

import java.util.List;

import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ClientboundLevelParticlesPacket;
import net.minecraft.network.protocol.game.ClientboundSoundPacket;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.damagesource.CombatRules;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.damagesource.DamageTypes;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.animal.wolf.Wolf;
import net.minecraft.world.entity.monster.Creeper;
import net.minecraft.world.entity.monster.skeleton.Skeleton;
import net.minecraft.world.entity.monster.zombie.Zombie;
import net.minecraft.world.entity.projectile.arrow.Arrow;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;

import net.fabricmc.fabric.api.gametest.v1.GameTest;

import dev.veldar.fx.VeldarSound;
import dev.veldar.fx.Mote;
import dev.veldar.combat.DamageHooks;
import dev.veldar.cooldown.CooldownService;
import dev.veldar.mana.DripService;
import dev.veldar.mana.ManaService;
import dev.veldar.mana.ManaStats;
import dev.veldar.rescue.Tocsin;

/**
 * «Тяжёлый удар слабее» (0.2.6, docs/powers/iron_heart.md): a hit of a mob, a mob's projectile or an explosion nobody on
 * the player side caused, that does 3 or more after armor, is cut by a quarter, at most 3, once in 30 ticks per wearer, for a
 * drop (4% of the reserve) that must be paid: weak means no cut and nothing taken. A hit of a player, a fall, fire, lava,
 * poison, wither, drowning, hunger or thorns is never cut. It runs before the Набат edge: a lethal heavy hit is cut first.
 * The chestplate is stripped of its Protection in these scenes (RescueScene), so the numbers are the hits' own; the
 * reserve at stage 1 is 10, a drop takes 0.40 and the line is 3.00.
 */
public class HeavyHitGameTest {
	private static final Identifier HEAVY_HIT = TestUtil.id("heavy_hit");
	private static final Identifier TOCSIN = TestUtil.id("tocsin");
	private static final float EPSILON = 1.0E-4F;

	// Keep the drop fixtures at a reserve of 10 while the worn master still grants Heavy Hit.
	private static RescueScene guestScene(GameTestHelper helper) {
		return new RescueScene(helper, player -> ManaTestUtil.guestMaster(helper, player, "iron_heart", 1));
	}

	private static float lost(ServerPlayer player, float healthBefore) {
		return healthBefore - player.getHealth();
	}

	// What vanilla's armor formula leaves of a hit on this victim (no enchantment, no Resistance on the test players)
	private static float afterArmor(ServerPlayer victim, DamageSource source, float amount) {
		return CombatRules.getDamageAfterAbsorb(victim, amount, source, (float) victim.getArmorValue(), (float) victim.getAttributeValue(Attributes.ARMOR_TOUGHNESS));
	}

	/** The wearer on full health, a blow of this size from the scene's zombie; returns the health it took. */
	private static float blow(RescueScene s, Zombie zombie) {
		ServerPlayer w = s.w();
		w.setHealth(20.0F);
		w.damageCooldownTime = 0;
		s.helper.assertTrue(zombie.doHurtTarget(s.level, w), "the zombie struck");
		return lost(w, 20.0F);
	}

	// A hit that is cut or not, of this source and size, on a healthy wearer; returns the health it took
	private static float taken(RescueScene s, DamageSource source, float amount) {
		ServerPlayer w = s.w();
		w.setHealth(20.0F);
		RescueScene.hit(w, source, amount);
		return lost(w, 20.0F);
	}

	private static void assertTaken(GameTestHelper helper, float actual, float expected, String what) {
		helper.assertTrue(Math.abs(actual - expected) < EPSILON, what + ": took " + actual + ", expected " + expected);
	}

	/**
	 * A zombie's blow of 8 on a wearer is cut by a quarter, 2, and he takes 6; the drop costs 0.40 of the 10 and is counted;
	 * the cut is rust-red dust on the chest and a quiet chain (volume 0.5, about 8 blocks), and he has no vanilla effect.
	 */
	@GameTest
	public void aHeavyBlowIsCutByAQuarter(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			try (RescueScene s = guestScene(helper)) {
				ServerPlayer w = s.w();
				Zombie zombie = s.zombie(8.0);
				s.wearer.sent();
				assertTaken(helper, blow(s, zombie), 6.0F, "8 cut by a quarter");
				helper.assertValueEqual(ManaService.centi(w), 960, Component.literal("a drop of 0.40 paid"));
				helper.assertValueEqual(ManaStats.spentCenti(w.getUUID(), HEAVY_HIT), 40L, Component.literal("and counted"));
				helper.assertTrue(CooldownService.ready(w, HEAVY_HIT), "no cooldown of its own");
				List<Object> sent = s.wearer.sent();
				List<ClientboundLevelParticlesPacket> dust = TestUtil.Connected.only(sent, ClientboundLevelParticlesPacket.class).stream()
					.filter(p -> p.particle() instanceof Mote mote && mote.shape() == Mote.Shape.LINK).toList();
				helper.assertTrue(!dust.isEmpty() && dust.stream().allMatch(p -> Math.abs(p.x() - w.getX()) < 1.0E-6 && p.y() > w.getY() && p.y() < w.getY() + 1.8),
					"rust-red dust on the chest: " + dust.size());
				List<ClientboundSoundPacket> chain = TestUtil.Connected.only(sent, ClientboundSoundPacket.class).stream()
					.filter(p -> p.getSound().value().location().equals(VeldarSound.IRON_STRIKE.id())).toList();
				helper.assertValueEqual(chain.size(), 1, Component.literal("one clink"));
				helper.assertValueEqual(chain.getFirst().getVolume(), 0.5F, Component.literal("quiet: about 8 blocks"));
				helper.assertTrue(w.getActiveEffects().isEmpty(), "no vanilla effect");
			}
		}, "iron_heart");
		helper.succeed();
	}

	// The cut chain is heard within 8 blocks and not at 12 (a plain sound packet would carry 16)
	@GameTest
	public void theChainIsHeardWithinEightBlocks(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			try (RescueScene s = guestScene(helper)) {
				Zombie zombie = s.zombie(8.0);
				TestUtil.Connected near = s.add(8.5, 2.5);
				TestUtil.Connected far = s.add(14.5, 2.5);
				s.wearer.sent();
				near.sent();
				far.sent();
				assertTaken(helper, blow(s, zombie), 6.0F, "the cut happened");
				helper.assertTrue(chains(s.wearer.sent()) == 1, "the wearer hears it");
				helper.assertTrue(chains(near.sent()) == 1, "6 blocks away hears it");
				helper.assertTrue(chains(far.sent()) == 0, "12 blocks away does not");
			}
		}, "iron_heart");
		helper.succeed();
	}

	private static long chains(List<Object> sent) {
		return TestUtil.Connected.only(sent, ClientboundSoundPacket.class).stream()
			.filter(p -> p.getSound().value().location().equals(VeldarSound.IRON_STRIKE.id())).count();
	}

	// The cut is at most 3: a blow of 20 does 17; a blow of 12 is the point where a quarter is 3
	@GameTest
	public void theCutIsCappedAtThree(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			try (RescueScene s = guestScene(helper)) {
				Zombie zombie = s.zombie(20.0);
				assertTaken(helper, blow(s, zombie), 17.0F, "20 cut by 3");
				s.now += 30;
				zombie.getAttribute(Attributes.ATTACK_DAMAGE).setBaseValue(12.0);
				assertTaken(helper, blow(s, zombie), 9.0F, "12 cut by exactly 3");
				s.now += 30;
				zombie.getAttribute(Attributes.ATTACK_DAMAGE).setBaseValue(12.4);
				assertTaken(helper, blow(s, zombie), 9.4F, "12.4 cut by the cap, not by a quarter of 12.4");
			}
		}, "iron_heart");
		helper.succeed();
	}

	/**
	 * The threshold is 3 after armor: 3 itself is cut (to 2.25), 2.9 is not and costs nothing and does not lock; with armor 8
	 * a blow of 4 that armor cuts under 3 is left whole, and one of 10 is cut by a quarter of what armor left.
	 */
	@GameTest
	public void theThresholdIsThreeAfterArmor(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			try (RescueScene s = guestScene(helper)) {
				ServerPlayer w = s.w();
				Zombie zombie = s.zombie(2.9);
				assertTaken(helper, blow(s, zombie), 2.9F, "2.9 is under the line");
				helper.assertValueEqual(ManaService.centi(w), 1000, Component.literal("nothing paid under the threshold"));
				zombie.getAttribute(Attributes.ATTACK_DAMAGE).setBaseValue(3.0);
				assertTaken(helper, blow(s, zombie), 2.25F, "3 itself is cut: 0.75 off");
				helper.assertValueEqual(ManaService.centi(w), 960, Component.literal("and paid for; the refused hit before it did not lock"));

				s.now += 30;
				w.getAttribute(Attributes.ARMOR).setBaseValue(8.0);
				DamageSource mob = s.level.damageSources().mobAttack(zombie);
				zombie.getAttribute(Attributes.ATTACK_DAMAGE).setBaseValue(3.5);
				float low = afterArmor(w, mob, 3.5F);
				helper.assertTrue(low < 3.0F, "armor 8 takes 3.5 under 3: " + low);
				ManaService.fill(w);
				assertTaken(helper, blow(s, zombie), low, "under 3 after armor: whole, though 3.5 raw");
				helper.assertValueEqual(ManaService.centi(w), 1000, Component.literal("and free"));
				zombie.getAttribute(Attributes.ATTACK_DAMAGE).setBaseValue(10.0);
				float high = afterArmor(w, mob, 10.0F);
				helper.assertTrue(high >= 3.0F, "armor 8 leaves 10 over 3: " + high);
				assertTaken(helper, blow(s, zombie), high - Math.min(0.25F * high, 3.0F), "a quarter of what armor left");
			}
		}, "iron_heart");
		helper.succeed();
	}

	/**
	 * Once in 30 ticks per wearer: the second blow at once and at tick 29 is whole, at tick 30 it is cut again and paid for.
	 * A refused cut (weak) sets no lock.
	 */
	@GameTest
	public void theLockHoldsThirtyTicks(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			try (RescueScene s = guestScene(helper)) {
				ServerPlayer w = s.w();
				Zombie zombie = s.zombie(8.0);
				assertTaken(helper, blow(s, zombie), 6.0F, "the first is cut");
				assertTaken(helper, blow(s, zombie), 8.0F, "at once: locked");
				s.now += 29;
				assertTaken(helper, blow(s, zombie), 8.0F, "29 ticks later: still locked");
				helper.assertValueEqual(ManaService.centi(w), 960, Component.literal("only the one cut was paid"));
				s.now += 1;
				assertTaken(helper, blow(s, zombie), 6.0F, "30 ticks after the cut: cut again");
				helper.assertValueEqual(ManaService.centi(w), 920, Component.literal("and paid again"));
			}
		}, "iron_heart");
		helper.succeed();
	}

	/**
	 * Under the line there is no cut and nothing is paid: at 3.20 of 10 a drop of 0.40 would leave 2.80 under the 3.00 line,
	 * so the blow is whole, the Ether is as it was and the rider is weak; it sets no lock, so with the Ether back above the
	 * line plus 10% the very next blow is cut.
	 */
	@GameTest
	public void underTheLineNothingIsCutOrPaid(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			try (RescueScene s = guestScene(helper)) {
				ServerPlayer w = s.w();
				Zombie zombie = s.zombie(8.0);
				ManaService.set(w, 320);
				assertTaken(helper, blow(s, zombie), 8.0F, "weak: whole");
				helper.assertValueEqual(ManaService.centi(w), 320, Component.literal("nothing paid"));
				helper.assertTrue(DripService.isWeak(w, HEAVY_HIT), "weak");
				helper.assertValueEqual(ManaStats.spentCenti(w.getUUID(), HEAVY_HIT), 0L, Component.literal("nothing counted"));
				ManaService.set(w, 400);
				assertTaken(helper, blow(s, zombie), 6.0F, "awake at the line plus 10%: cut at once, the weak hit set no lock");
				helper.assertValueEqual(ManaService.centi(w), 360, Component.literal("paid"));
			}
		}, "iron_heart");
		helper.succeed();
	}

	/**
	 * A hit of a player is never cut: his blow, his arrow, his explosion. A tamed wolf of a player is a mob and its bite is
	 * cut (decision: the rule is by the source, as for the combat clock). Nothing is paid for the player's hits.
	 */
	@GameTest
	public void aPlayersHitIsNeverCut(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			try (RescueScene s = guestScene(helper)) {
				ServerPlayer w = s.w();
				ServerPlayer enemy = s.add(2.5, 4.5).player();
				assertTaken(helper, taken(s, s.level.damageSources().playerAttack(enemy), 8.0F), 8.0F, "a player's blow");
				Arrow arrow = new Arrow(s.level, enemy, new ItemStack(Items.ARROW), new ItemStack(Items.BOW));
				try {
					assertTaken(helper, taken(s, s.level.damageSources().arrow(arrow, enemy), 8.0F), 8.0F, "a player's arrow");
				} finally {
					arrow.discard();
				}
				DamageSource blast = s.level.damageSources().explosion(enemy, enemy);
				helper.assertTrue(blast.is(DamageTypes.PLAYER_EXPLOSION), "a player's blast is player_explosion: " + blast.getMsgId());
				assertTaken(helper, taken(s, blast, 8.0F), 8.0F, "a player's explosion");
				assertTaken(helper, taken(s, s.level.damageSources().mace(enemy), 8.0F), 8.0F, "a mace smash");
				helper.assertValueEqual(ManaService.centi(w), 1000, Component.literal("nothing paid for any of them"));

				Wolf wolf = s.spawn(EntityTypes.WOLF);
				wolf.tame(enemy);
				assertTaken(helper, taken(s, s.level.damageSources().mobAttack(wolf), 8.0F), 6.0F, "a tamed wolf is a mob: its bite is cut");
				helper.assertValueEqual(ManaService.centi(w), 960, Component.literal("and paid for"));
			}
		}, "iron_heart");
		helper.succeed();
	}

	/**
	 * A mob's weapon carries its own damage type: a zombie's spear (a real blow through doHurtTarget, typed spear) and a mob's
	 * mace smash are mob melee and are cut; the same types with a player behind them are a player's hit and never cut.
	 */
	@GameTest
	public void aMobsSpearOrMaceBlowIsCut(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			try (RescueScene s = guestScene(helper)) {
				ServerPlayer w = s.w();
				ServerPlayer enemy = s.add(2.5, 4.5).player();
				Zombie zombie = s.zombie(8.0);
				zombie.setItemSlot(EquipmentSlot.MAINHAND, new ItemStack(Items.IRON_SPEAR));
				assertTaken(helper, blow(s, zombie), 6.0F, "a zombie's spear blow");
				helper.assertTrue(w.getLastDamageSource().is(DamageTypes.SPEAR), "it is typed spear: " + w.getLastDamageSource().getMsgId());
				s.now += 30;
				assertTaken(helper, taken(s, RescueScene.typed(s.level, DamageTypes.MACE_SMASH, zombie), 8.0F), 6.0F, "a mob's mace smash");
				helper.assertValueEqual(ManaService.centi(w), 1000 - 2 * 40, Component.literal("two cuts paid"));
				s.now += 30;
				assertTaken(helper, taken(s, RescueScene.typed(s.level, DamageTypes.SPEAR, enemy), 8.0F), 8.0F, "a player's spear");
				assertTaken(helper, taken(s, s.level.damageSources().mace(enemy), 8.0F), 8.0F, "a player's mace smash");
				helper.assertValueEqual(ManaService.centi(w), 1000 - 2 * 40, Component.literal("and nothing paid for them"));
			}
		}, "iron_heart");
		helper.succeed();
	}

	/** Falls, fire, lava, poison, wither, drowning, hunger, thorns, a cactus and a generic hit are never cut or paid for. */
	@GameTest
	public void environmentAndPeriodicDamageIsNeverCut(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			try (RescueScene s = guestScene(helper)) {
				ServerPlayer w = s.w();
				Zombie zombie = s.zombie(3.0);
				var d = s.level.damageSources();
				List<DamageSource> sources = List.of(d.fall(), d.onFire(), d.inFire(), d.lava(), d.magic(), d.wither(), d.drown(), d.starve(), d.cactus(),
					d.thorns(zombie), d.generic(), d.freeze(), d.hotFloor(), d.sweetBerryBush(), d.dryOut(), d.lightningBolt());
				for (DamageSource source : sources) {
					s.now += 30;
					float expected = afterArmor(w, source, 8.0F);
					assertTaken(helper, taken(s, source, 8.0F), expected, source.getMsgId());
				}
				helper.assertValueEqual(ManaService.centi(w), 1000, Component.literal("nothing paid for any of them"));
				helper.assertTrue(w.getActiveEffects().isEmpty(), "no vanilla effect");
			}
		}, "iron_heart");
		helper.succeed();
	}

	// A mob's arrow, a mob's other projectile and a creeper's explosion are cut; an arrow with no shooter is not
	@GameTest
	public void mobProjectilesAndExplosionsAreCut(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			try (RescueScene s = guestScene(helper)) {
				ServerPlayer w = s.w();
				Skeleton skeleton = s.spawn(EntityTypes.SKELETON);
				Creeper creeper = s.spawn(EntityTypes.CREEPER);
				Zombie zombie = s.zombie(3.0);
				var d = s.level.damageSources();
				Arrow arrow = new Arrow(s.level, skeleton, new ItemStack(Items.ARROW), new ItemStack(Items.BOW));
				Arrow stray = new Arrow(s.level, 0, 0, 0, new ItemStack(Items.ARROW), new ItemStack(Items.BOW));
				try {
					assertTaken(helper, taken(s, d.arrow(arrow, skeleton), 8.0F), 6.0F, "a skeleton's arrow");
					s.now += 30;
					assertTaken(helper, taken(s, d.mobProjectile(zombie, zombie), 8.0F), 6.0F, "a mob's projectile");
					s.now += 30;
					DamageSource creeperBlast = d.explosion(creeper, creeper);
					// Vanilla types every explosion with an entity behind it player_explosion, a creeper's too: the entity decides
					helper.assertTrue(creeperBlast.is(DamageTypes.PLAYER_EXPLOSION), "a creeper's blast is typed player_explosion: " + creeperBlast.getMsgId());
					assertTaken(helper, taken(s, creeperBlast, 8.0F), 6.0F, "a creeper's blast");
					s.now += 30;
					assertTaken(helper, taken(s, d.explosion(null, null), 8.0F), 6.0F, "an explosion nobody caused");
					s.now += 30;
					assertTaken(helper, taken(s, d.arrow(stray, null), 8.0F), 8.0F, "an arrow with no shooter is no mob's");
				} finally {
					arrow.discard();
					stray.discard();
				}
				helper.assertValueEqual(ManaService.centi(w), 1000 - 4 * 40, Component.literal("four cuts paid"));
			}
		}, "iron_heart");
		helper.succeed();
	}

	/**
	 * A lethal heavy hit is cut first and the edge applies only if the cut hit is still lethal: 5 health and a blow of 8 is
	 * cut to 6, still lethal, the edge takes it with a debt of 1 (not 3: the cut number is the one that counts); 7 health
	 * and the same blow is cut to 6 and survived at 1 with no edge and no cooldown started; 18 health and a blow of 20 is
	 * cut by 3 to 17 and survived.
	 */
	@GameTest
	public void aLethalHeavyHitIsCutBeforeTheEdge(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			try (RescueScene s = guestScene(helper)) {
				ServerPlayer w = s.w();
				Zombie zombie = s.zombie(8.0);
				w.setHealth(5.0F);
				w.damageCooldownTime = 0;
				zombie.doHurtTarget(s.level, w);
				helper.assertTrue(w.isAlive() && Tocsin.edge(w) != null, "still lethal after the cut: the edge");
				helper.assertValueEqual(Tocsin.edge(w).debt(), 1.0F, Component.literal("a debt of 1: 6 over 5"));
				helper.assertValueEqual(ManaService.centi(w), 960, Component.literal("the cut was paid, the edge was free"));

				// On the edge a heavy hit is cut too (the rider comes first), and what is left becomes debt
				s.now += 30;
				w.damageCooldownTime = 0;
				zombie.doHurtTarget(s.level, w);
				helper.assertValueEqual(Tocsin.edge(w).debt(), 7.0F, Component.literal("a blow of 8 cut to 6 and added to the debt"));
			}
			try (RescueScene s = guestScene(helper)) {
				ServerPlayer w = s.w();
				Zombie zombie = s.zombie(8.0);
				w.setHealth(7.0F);
				w.damageCooldownTime = 0;
				zombie.doHurtTarget(s.level, w);
				helper.assertTrue(w.isAlive() && Tocsin.edge(w) == null, "the cut saved him: no edge");
				helper.assertValueEqual(w.getHealth(), 1.0F, Component.literal("on 1 health"));
				helper.assertTrue(CooldownService.ready(w, TOCSIN), "and the Набат is still ready");
			}
			try (RescueScene s = guestScene(helper)) {
				ServerPlayer w = s.w();
				Zombie zombie = s.zombie(20.0);
				w.setHealth(18.0F);
				w.damageCooldownTime = 0;
				zombie.doHurtTarget(s.level, w);
				helper.assertTrue(w.isAlive() && Tocsin.edge(w) == null, "20 cut by 3 to 17 does not kill 18");
				helper.assertValueEqual(w.getHealth(), 1.0F, Component.literal("on 1 health"));
			}
		}, "iron_heart");
		helper.succeed();
	}

	/**
	 * Only a chest piece that sounds cuts: a stranger's or a blank takes nothing off and pays nothing; creative and spectator
	 * players are never offered the cut and pay nothing; a non-player victim is never touched.
	 */
	@GameTest
	public void onlyASoundingWearerInSurvivalCuts(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			try (RescueScene s = new RescueScene(helper, player -> TestUtil.master(helper, "iron_heart", TestUtil.player(), 1))) {
				assertTaken(helper, blow(s, s.zombie(8.0)), 8.0F, "a stranger's piece");
				helper.assertValueEqual(ManaService.centi(s.w()), 1000, Component.literal("nothing paid"));
			}
			try (RescueScene s = new RescueScene(helper, player -> new ItemStack(Items.NETHERITE_CHESTPLATE))) {
				assertTaken(helper, blow(s, s.zombie(8.0)), 8.0F, "a plain chestplate");
			}
			try (RescueScene s = guestScene(helper)) {
				ServerPlayer w = s.w();
				DamageSource mob = s.level.damageSources().mobAttack(s.zombie(8.0));
				for (GameType mode : List.of(GameType.CREATIVE, GameType.SPECTATOR)) {
					w.setGameMode(mode);
					helper.assertValueEqual(DamageHooks.apply(DamageHooks.Stage.AFTER_ARMOR, w, mob, 8.0F), 8.0F, Component.literal(mode + ": the hit is left alone"));
					helper.assertValueEqual(ManaService.centi(w), 1000, Component.literal(mode + ": nothing paid"));
				}
				Zombie victim = s.zombie(3.0);
				helper.assertValueEqual(DamageHooks.apply(DamageHooks.Stage.AFTER_ARMOR, victim, mob, 8.0F), 8.0F, Component.literal("a zombie victim is not touched"));
			}
		}, "iron_heart");
		helper.succeed();
	}

	// The rider sits between Заслон and the bonuses, before the ceilings and the edge of the Набат
	@GameTest
	public void theRiderIsWiredAtItsPlaceInTheChain(GameTestHelper helper) {
		List<String> names = DamageHooks.names(DamageHooks.Stage.AFTER_ARMOR);
		helper.assertValueEqual(names, List.of("bulwark", "heavy_hit", "drought_dried", "census", "berserk_blow", "berserk_price", "chase_bonus", "radunitsa_guard", "mace_cap", "tocsin_edge"),
			Component.literal("the shipped chain: Заслон, the rider, the bonuses on a dried mob (0.2.11), of the Берсерк both ways (0.2.13) and on a marked one (0.2.12), Радуница, the ceiling, the edge"));
		helper.assertTrue(DamageHooks.ORDER_BULWARK < DamageHooks.ORDER_HEAVY_HIT && DamageHooks.ORDER_HEAVY_HIT < DamageHooks.ORDER_CAP && DamageHooks.ORDER_CAP < DamageHooks.ORDER_EDGE, "and by the order numbers");
		helper.succeed();
	}
}
