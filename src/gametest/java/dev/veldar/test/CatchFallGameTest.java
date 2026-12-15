package dev.veldar.test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.particles.DustParticleOptions;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ClientboundLevelParticlesPacket;
import net.minecraft.network.protocol.game.ClientboundSoundPacket;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.util.ProblemReporter;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.damagesource.DamageTypes;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.animal.cow.Cow;
import net.minecraft.world.entity.animal.golem.IronGolem;
import net.minecraft.world.entity.animal.wolf.Wolf;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.entity.monster.skeleton.Skeleton;
import net.minecraft.world.entity.monster.warden.Warden;
import net.minecraft.world.entity.monster.zombie.Zombie;
import net.minecraft.world.entity.npc.villager.Villager;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.enchantment.ItemEnchantments;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.portal.TeleportTransition;
import net.minecraft.world.level.storage.TagValueOutput;
import net.minecraft.world.phys.Vec3;

import net.fabricmc.fabric.api.gametest.v1.GameTest;

import dev.veldar.combat.CombatClock;
import dev.veldar.combat.DamageHooks;
import dev.veldar.mana.DripService;
import dev.veldar.mana.ManaService;
import dev.veldar.mana.ManaStats;
import dev.veldar.power.table.PowerTableLoader;
import dev.veldar.sign.Sign;
import dev.veldar.sign.SignIds;
import dev.veldar.starfall.CatchFall;
import dev.veldar.trail.Mark;
import dev.veldar.trail.TrailMemory;

/**
 * Подхват (0.2.8, docs/powers/starfall.md «Ступень 1», docs/dev/powers/starfall.md «Подхват»): the painless fall, the
 * landing that is paid by the drop and makes the ring and the Падучая, the three ordinary Падучие, the bounce of any player
 * before the ground, the tossed mark, the lag fallbacks and the mace ceiling. The scenes are real survival players of the
 * player list whose game and the server's tick the test plays by hand (FallScene): the numbers of the docs are written out
 * here again (the speeds, the chain of 7.02, 3.21 and 2.34, the damage of the ring), not read from the code. The reserve of
 * a stage 1 Звездопад is 10 with no memory: a small drop costs 0.50, a big one 0.90, the line is 3.00.
 */
public class CatchFallGameTest {
	private static final Identifier CATCH_FALL = TestUtil.id("catch_fall");
	private static final double EPS = 1.0E-6;
	private static final float HEALTH = 20.0F;

	private static void near(GameTestHelper helper, double actual, double expected, double eps, String what) {
		helper.assertTrue(Math.abs(actual - expected) <= eps, what + ": " + actual + ", expected " + expected);
	}

	private static List<ClientboundSoundPacket> sounds(List<Object> sent, SoundEvent sound) {
		return TestUtil.Connected.only(sent, ClientboundSoundPacket.class).stream()
			.filter(packet -> packet.getSound().value().location().equals(sound.location())).toList();
	}

	// The gold dust of the Звездопад (0xFFE7A0), whatever the packet counts
	private static List<ClientboundLevelParticlesPacket> gold(List<Object> sent) {
		return TestUtil.Connected.only(sent, ClientboundLevelParticlesPacket.class).stream().filter(packet -> packet.particle() instanceof DustParticleOptions dust
			&& Math.abs(dust.getColor().x() - 1.0F) < 0.01F && Math.abs(dust.getColor().y() - 0.9059F) < 0.01F && Math.abs(dust.getColor().z() - 0.6275F) < 0.01F).toList();
	}

	private static int particles(List<ClientboundLevelParticlesPacket> packets) {
		return packets.stream().mapToInt(ClientboundLevelParticlesPacket::count).sum();
	}

	private static List<ClientboundLevelParticlesPacket> sparks(List<Object> sent) {
		return TestUtil.Connected.only(sent, ClientboundLevelParticlesPacket.class).stream().filter(packet -> packet.particle().getType() == ParticleTypes.END_ROD).toList();
	}

	// The N of the sign «Падучих: N» in the player's row as the server told it, 0 when the sign is not there
	private static int padSign(FallScene s, ServerPlayer player) {
		Sign sign = s.signs.sign(player, SignIds.CATCH_FALL);
		return sign == null ? 0 : sign.number();
	}

	/** The wearer's health after a fall damage of this distance, restored to full first. */
	private static float afterFall(FallScene s, ServerPlayer player, double distance) {
		player.setHealth(HEALTH);
		player.damageCooldownTime = 0;
		player.causeFallDamage(distance, 1.0F, s.level.damageSources().fall());
		return player.getHealth();
	}

	/** The health left after one hit of this source and size, restored to full first. */
	private static float afterHit(FallScene s, ServerPlayer player, DamageSource source, float amount) {
		player.setHealth(HEALTH);
		player.damageCooldownTime = 0;
		player.hurtServer(s.level, source, amount);
		return player.getHealth();
	}

	// ----- The painless fall

	/**
	 * A wearer takes no fall damage and no stalagmite damage, ever: with a full flask, an empty one, under the line, with the
	 * combat clock running, in adventure mode. The same fall takes 9 from an ordinary player. The ender pearl (a member of
	 * the vanilla tag is_fall), flying into a wall and a generic hit stay vanilla for the wearer, 5 each. Boots that do not
	 * sound (a stranger's, held in the hand, taken off) give nothing.
	 */
	@GameTest
	public void theFallIsPainlessForTheWearer(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			try (FallScene s = new FallScene(helper)) {
				ServerPlayer w = s.w();
				ServerPlayer plain = s.add(6, 0).player();
				helper.assertValueEqual(afterFall(s, plain, 12.0), 11.0F, Component.literal("control: a fall of 12 takes 9 from an ordinary player"));
				helper.assertValueEqual(afterHit(s, plain, s.level.damageSources().stalagmite(), 6.0F), 14.0F, Component.literal("control: the stalagmite takes 6"));

				Map<String, Runnable> states = new java.util.LinkedHashMap<>();
				states.put("full flask", () -> ManaService.fill(w));
				states.put("empty flask", () -> ManaService.set(w, 0));
				states.put("under the line", () -> ManaService.set(w, 200));
				states.put("combat clock", () -> {
					ManaService.fill(w);
					CombatClock.start(w);
				});
				states.put("adventure", () -> {
					CombatClock.clear(w);
					w.setGameMode(GameType.ADVENTURE);
				});
				for (Map.Entry<String, Runnable> state : states.entrySet()) {
					state.getValue().run();
					helper.assertValueEqual(afterFall(s, w, 12.0), HEALTH, Component.literal("a fall of 12 with " + state.getKey()));
					helper.assertValueEqual(afterFall(s, w, 200.0), HEALTH, Component.literal("a fall of 200 with " + state.getKey()));
					w.setHealth(HEALTH);
					w.damageCooldownTime = 0;
					helper.assertFalse(w.hurtServer(s.level, s.level.damageSources().stalagmite(), 6.0F), "the stalagmite is refused with " + state.getKey());
					helper.assertValueEqual(w.getHealth(), HEALTH, Component.literal("the stalagmite with " + state.getKey()));
					helper.assertTrue(w.getActiveEffects().isEmpty(), "no vanilla effect");
				}
				w.setGameMode(GameType.SURVIVAL);
				ManaService.fill(w);
				helper.assertValueEqual(afterHit(s, w, s.level.damageSources().enderPearl(), 5.0F), 15.0F, Component.literal("an ender pearl hurts as in vanilla"));
				helper.assertValueEqual(afterHit(s, w, s.level.damageSources().flyIntoWall(), 5.0F), 15.0F, Component.literal("flying into a wall hurts"));
				helper.assertValueEqual(afterHit(s, w, s.level.damageSources().generic(), 5.0F), 15.0F, Component.literal("everything else hurts"));

				// Taken off, or held and not worn: the boots do not sound
				ItemStack boots = w.getItemBySlot(EquipmentSlot.FEET).copy();
				w.setItemSlot(EquipmentSlot.FEET, ItemStack.EMPTY);
				helper.assertValueEqual(afterFall(s, w, 12.0), 11.0F, Component.literal("boots taken off"));
				w.setItemInHand(InteractionHand.MAIN_HAND, boots);
				helper.assertValueEqual(afterFall(s, w, 12.0), 11.0F, Component.literal("boots in the hand"));
				w.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
				w.setItemSlot(EquipmentSlot.FEET, boots);
				helper.assertValueEqual(afterFall(s, w, 12.0), HEALTH, Component.literal("and on again"));
				// A stranger's boots (issued to another player) do not sound for the one who wears them
				ItemStack theirs = TestUtil.master(helper, "starfall", TestUtil.player(), 1);
				theirs.set(DataComponents.ENCHANTMENTS, ItemEnchantments.EMPTY);
				plain.setItemSlot(EquipmentSlot.FEET, theirs);
				helper.assertValueEqual(afterFall(s, plain, 12.0), 11.0F, Component.literal("a stranger in the boots of another"));
			}
		}, "starfall");
		helper.succeed();
	}

	// ----- The landing and its drop

	/**
	 * The landing sizes: under 5 blocks only the painless fall; 5 to under 10 pays the small drop (0.50 of 10) and leaves a
	 * small Падучая for 2 minutes; 10 and more pays the big one (0.90) for 4 minutes. The owner reads «Падучих: 1», the dust
	 * is gold, the landing is louder the higher the fall, and no vanilla effect is applied.
	 */
	@GameTest
	public void landingSizes(GameTestHelper helper) {
		record Case(double height, int paid, int ticks, boolean big) {
		}
		List<Case> cases = List.of(new Case(4.9, 0, 0, false), new Case(5.0, 50, 2400, false), new Case(9.9, 50, 2400, false),
			new Case(10.0, 90, 4800, true), new Case(20.0, 90, 4800, true));
		List<Float> volumes = new ArrayList<>();
		for (Case c : cases) {
			TestUtil.withMasters(helper, () -> {
				try (FallScene s = new FallScene(helper)) {
					ServerPlayer w = s.w();
					FallScene.Client client = s.client(s.wearer, 0, 0);
					client.fall(c.height());
					String what = "a fall of " + c.height();
					helper.assertValueEqual(w.getHealth(), HEALTH, Component.literal(what + ": painless"));
					helper.assertValueEqual(ManaService.centi(w), 1000 - c.paid(), Component.literal(what + ": the drop"));
					helper.assertTrue(w.getActiveEffects().isEmpty(), "no vanilla effect");
					List<Mark> marks = CatchFall.marksOf(w);
					if (c.paid() == 0) {
						helper.assertTrue(marks.isEmpty() && TrailMemory.isEmpty(), what + ": no Падучая");
						helper.assertTrue(gold(client.log).isEmpty() && client.overlays().isEmpty(), what + ": no ring and no line");
						helper.assertTrue(TestUtil.Connected.only(client.log, ClientboundLevelParticlesPacket.class).isEmpty(), what + ": no particles at all");
						return;
					}
					helper.assertValueEqual(marks.size(), 1, Component.literal(what + ": one Падучая"));
					Mark mark = marks.getFirst();
					helper.assertValueEqual(mark.kind(), c.big() ? "big" : "small", Component.literal(what + ": its size"));
					helper.assertValueEqual(mark.end() - mark.start(), (long) c.ticks(), Component.literal(what + ": its life"));
					helper.assertValueEqual(mark.owner(), w.getUUID(), Component.literal("his"));
					near(helper, mark.pos().x, s.baseX, EPS, "at the landing point x");
					near(helper, mark.pos().y, s.ground, EPS, "y");
					near(helper, mark.pos().z, s.baseZ, EPS, "z");
					helper.assertValueEqual(ManaStats.spentCenti(w.getUUID(), CATCH_FALL), (long) c.paid(), Component.literal("counted"));
					helper.assertValueEqual(padSign(s, w), 1, Component.literal(what + ": the sign «Падучих: 1»"));
					helper.assertValueEqual(s.signs.sign(w, SignIds.CATCH_FALL), new Sign(SignIds.CATCH_FALL, 0, 0, 1), Component.literal(what + ": no ring on it"));
					helper.assertTrue(client.overlays().stream().noneMatch(line -> line.contains("Падучих")), what + ": and no line on the action bar: " + client.overlays());
					helper.assertTrue(!gold(client.log).isEmpty(), what + ": gold dust");
					helper.assertTrue(TestUtil.Connected.only(client.log, ClientboundLevelParticlesPacket.class).stream().anyMatch(p -> p.particle().getType() == ParticleTypes.FLASH),
						what + ": a flash");
					List<ClientboundSoundPacket> smash = sounds(client.log, c.big() ? SoundEvents.MACE_SMASH_GROUND_HEAVY : SoundEvents.MACE_SMASH_GROUND);
					helper.assertValueEqual(smash.size(), 1, Component.literal(what + ": one landing sound, the heavy one from 10"));
					volumes.add(smash.getFirst().getVolume());
				}
			}, "starfall");
		}
		helper.assertTrue(volumes.size() == 4 && volumes.get(0) < volumes.get(1) && volumes.get(1) < volumes.get(2) && volumes.get(2) < volumes.get(3),
			"the landing is louder the higher the fall: " + volumes);
		helper.succeed();
	}

	/**
	 * The drop must be paid: at the exact edge (the Ether stays on the line, 3.00) the small landing at 3.50 is paid and at
	 * 3.49 it is weak; the big one at 3.90 is paid and at 3.89 weak. Weak means the painless landing and nothing else: no
	 * ring, no Падучая, no line, no sound, nothing taken. Under 5 blocks nothing is asked either.
	 */
	@GameTest
	public void aWeakLandingIsOnlyPainless(GameTestHelper helper) {
		record Edge(double height, int ether, boolean paid) {
		}
		for (Edge e : List.of(new Edge(7.0, 350, true), new Edge(7.0, 349, false), new Edge(12.0, 390, true), new Edge(12.0, 389, false),
				new Edge(12.0, 320, false), new Edge(12.0, 0, false), new Edge(3.5, 1000, false))) {
			TestUtil.withMasters(helper, () -> {
				try (FallScene s = new FallScene(helper)) {
					ServerPlayer w = s.w();
					Zombie zombie = s.spawn(EntityTypes.ZOMBIE, 1.0, 0.0);
					ManaService.set(w, e.ether());
					FallScene.Client client = s.client(s.wearer, 0, 0);
					client.fall(e.height());
					String what = "a fall of " + e.height() + " at " + e.ether();
					helper.assertValueEqual(w.getHealth(), HEALTH, Component.literal(what + ": painless in any case"));
					helper.assertValueEqual(TrailMemory.all(s.server).size(), e.paid() ? 1 : 0, Component.literal(what + ": the Падучая"));
					helper.assertValueEqual(zombie.getHealth() < 20.0F, e.paid(), Component.literal(what + ": the ring"));
					helper.assertValueEqual(gold(client.log).isEmpty(), !e.paid(), Component.literal(what + ": the dust"));
					helper.assertValueEqual(padSign(s, w) > 0, e.paid(), Component.literal(what + ": the sign"));
					if (e.paid()) {
						helper.assertValueEqual(ManaService.centi(w), 300, Component.literal(what + ": left on the line"));
					} else {
						helper.assertValueEqual(ManaService.centi(w), e.ether(), Component.literal(what + ": nothing taken"));
						helper.assertTrue(sounds(client.log, SoundEvents.MACE_SMASH_GROUND).isEmpty() && sounds(client.log, SoundEvents.MACE_SMASH_GROUND_HEAVY).isEmpty(),
							what + ": no landing sound");
					}
					if (e.height() >= 5.0) {
						helper.assertValueEqual(DripService.isWeak(w, CATCH_FALL), !e.paid(), Component.literal(what + ": the flag"));
					}
				}
			}, "starfall");
		}
		helper.succeed();
	}

	// ----- The ring

	/**
	 * The ring of a landing from 5, 8, 10, 20 and 30 blocks: radius 1.0 + 0.2 per block, at most 5 (2.0, 2.6, 3.0, 5.0, 5.0);
	 * an enemy 0.15 inside takes 0.4 per block over 4, at most 6 (0.4, 1.6, 2.4, 6.0, 6.0) and one 0.15 outside takes nothing;
	 * the zombie is thrown 0.4 away from the landing point.
	 */
	@GameTest
	public void theRingGrowsWithTheFall(GameTestHelper helper) {
		double[][] table = {{5.0, 2.0, 0.4}, {8.0, 2.6, 1.6}, {10.0, 3.0, 2.4}, {20.0, 5.0, 6.0}, {30.0, 5.0, 6.0}};
		for (double[] row : table) {
			TestUtil.withMasters(helper, () -> {
				try (FallScene s = new FallScene(helper)) {
					Zombie inside = s.spawn(EntityTypes.ZOMBIE, row[1] - 0.15, 0.0);
					Zombie outside = s.spawn(EntityTypes.ZOMBIE, 0.0, -(row[1] + 0.15));
					Skeleton west = s.spawn(EntityTypes.SKELETON, -(row[1] - 0.15), 0.0);
					EntityAccess.await(helper, s.level, inside);
					EntityAccess.await(helper, s.level, outside);
					EntityAccess.await(helper, s.level, west);
					s.client(s.wearer, 0, 0).fall(row[0]);
					String what = "a fall of " + row[0];
					near(helper, HEALTH - inside.getHealth(), row[2], 1.0E-4, what + ": the zombie inside");
					near(helper, HEALTH - west.getHealth(), row[2], 1.0E-4, what + ": the skeleton on the other side");
					helper.assertValueEqual(outside.getHealth(), HEALTH, Component.literal(what + ": the zombie outside"));
					Vec3 pushed = inside.getDeltaMovement();
					near(helper, pushed.x, 0.4, 1.0E-6, what + ": thrown away from the centre (+x)");
					near(helper, pushed.z, 0.0, 1.0E-6, what + ": and not sideways");
					near(helper, west.getDeltaMovement().x, -0.4, 1.0E-6, what + ": the other one the other way");
					helper.assertValueEqual(outside.getDeltaMovement(), Vec3.ZERO, Component.literal(what + ": the one outside is not touched"));
					helper.assertTrue(inside.getActiveEffects().isEmpty(), "no vanilla effect on the target");
				}
			}, "starfall");
		}
		helper.succeed();
	}

	/**
	 * The ring touches enemies only: a villager, a cow, a tamed wolf, an iron golem, an armor stand, a Warden of the tag
	 * #veldar:bosses and two players (a friend and an enemy, in pvp) stand inside it and nothing happens to any of them,
	 * while the zombie there takes 2.4. A kill is the owner's (the damage names him as its cause), and the combat clock does
	 * not start.
	 */
	@GameTest
	public void theRingTouchesEnemiesOnly(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			try (FallScene s = new FallScene(helper)) {
				ServerPlayer w = s.w();
				ServerPlayer friend = s.add(1.5, 0.0).player();
				ServerPlayer rival = s.add(-1.5, 0.0).player();
				Zombie zombie = s.spawn(EntityTypes.ZOMBIE, 2.0, 0.5);
				Zombie dying = s.spawn(EntityTypes.ZOMBIE, -2.0, 0.5);
				dying.setHealth(1.0F);
				Villager villager = s.spawn(EntityTypes.VILLAGER, -1.0, 1.0);
				Cow cow = s.spawn(EntityTypes.COW, 0.0, 1.0);
				Wolf wolf = s.spawn(EntityTypes.WOLF, 0.5, 1.0);
				wolf.tame(friend);
				IronGolem golem = s.spawn(EntityTypes.IRON_GOLEM, 0.0, -2.0);
				ArmorStand stand = s.spawn(EntityTypes.ARMOR_STAND, -2.0, -1.0);
				Warden warden = s.spawn(EntityTypes.WARDEN, 2.0, -1.5);
				List<LivingEntity> bystanders = List.of(villager, cow, wolf, golem, stand, warden, friend, rival);
				List<Float> before = bystanders.stream().map(LivingEntity::getHealth).toList();
				s.client(s.wearer, 0, 0).fall(10.0);
				near(helper, HEALTH - zombie.getHealth(), 2.4, 1.0E-4, "the zombie takes 0.4 x (10 - 4)");
				for (int i = 0; i < bystanders.size(); i++) {
					LivingEntity e = bystanders.get(i);
					String what = e.getType().toShortString();
					helper.assertValueEqual(e.getHealth(), before.get(i), Component.literal(what + " is not hurt"));
					helper.assertValueEqual(e.getDeltaMovement(), Vec3.ZERO, Component.literal(what + " is not pushed"));
				}
				helper.assertTrue(!dying.isAlive(), "the weak zombie died of the ring");
				helper.assertTrue(dying.getLastHurtByPlayer() == w, "and the kill is the owner's");
				helper.assertTrue(dying.getLastDamageSource() != null && dying.getLastDamageSource().getEntity() == w, "the damage names him as its cause");
				helper.assertValueEqual(dying.getCombatTracker().getDeathMessage().getString(),
					dying.getName().getString() + " - жертва золотого кольца игрока " + w.getPlainTextName(), Component.literal("the death message names its owner (the .player form)"));
				helper.assertFalse(CombatClock.inCombat(w), "a ring on mobs starts no combat clock");
				helper.assertTrue(w.getActiveEffects().isEmpty(), "no vanilla effect");
			}
		}, "starfall");
		helper.succeed();
	}

	// ----- The Падучие

	/**
	 * At most 3 ordinary Падучие per owner, small and big counted together: the fourth landing makes the oldest fade, and the
	 * line reads 1, 2, 3, 3. A Падучая of another power's kind and another owner's are not counted and not faded; the seam
	 * Скок will use (place) is counted and asks for no drop.
	 */
	@GameTest
	public void threeOrdinaryAtMost(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			try (FallScene s = new FallScene(helper)) {
				ServerPlayer w = s.w();
				ServerPlayer other = s.add(0, 30).player();
				Mark theirs = s.pad(other, 0, 30, false);
				Mark pinned = TrailMemory.place(s.level, w.getUUID(), CATCH_FALL, "pinned", new Vec3(s.baseX, s.ground, s.baseZ + 40), 6000);
				List<Mark> landed = new ArrayList<>();
				List<String> lines = new ArrayList<>();
				double[] heights = {6.0, 12.0, 6.0, 12.0};
				for (int i = 0; i < 4; i++) {
					FallScene.Client client = s.client(s.wearer, 8.0 * (i + 1), 0);
					client.fall(heights[i]);
					lines.add("Падучих: " + padSign(s, w));
					landed.add(CatchFall.marksOf(w).getLast());
					helper.assertTrue(client.overlays().isEmpty(), "no line on the action bar: " + client.overlays());
				}
				helper.assertValueEqual(lines, List.of("Падучих: 1", "Падучих: 2", "Падучих: 3", "Падучих: 3"),
					Component.literal("the sign counts to three and stays"));
				helper.assertValueEqual(CatchFall.marksOf(w).stream().map(Mark::id).toList(), landed.subList(1, 4).stream().map(Mark::id).toList(),
					Component.literal("the first of the four faded, the newest three stand"));
				helper.assertValueEqual(CatchFall.marksOf(w).stream().map(Mark::kind).toList(), List.of("big", "small", "big"), Component.literal("sizes of the three"));
				helper.assertTrue(TrailMemory.all(s.server).contains(theirs) && TrailMemory.all(s.server).contains(pinned), "another owner's and a pinned mark stand");
				helper.assertValueEqual(ManaService.centi(w), 1000 - 50 - 90 - 50 - 90, Component.literal("every landing was paid"));
				// The seam of Скок: no drop, and it takes its place among the three
				int ether = ManaService.centi(w);
				Mark leap = CatchFall.place(w, new Vec3(s.baseX + 50, s.ground, s.baseZ), false);
				helper.assertValueEqual(ManaService.centi(w), ether, Component.literal("a Скок star asks for no drop"));
				helper.assertValueEqual(CatchFall.marksOf(w).size(), 3, Component.literal("still three"));
				helper.assertTrue(CatchFall.marksOf(w).contains(leap) && !CatchFall.marksOf(w).contains(landed.get(1)), "it pushed the oldest out");
				helper.assertValueEqual(leap.end() - leap.start(), 2400L, Component.literal("a small one"));
			}
		}, "starfall");
		helper.succeed();
	}

	/**
	 * A Падучая is drawn with gold dust and sparks every pass, and the picture thins in a crowd: a small one asks 8 dust and 2
	 * sparks, a big one 12 and 3, half of each (4, 1 and 6, 1... with a minimum of one) when more than 6 players are near.
	 */
	@GameTest
	public void aPaduchayaFlickers(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			try (FallScene s = new FallScene(helper)) {
				ServerPlayer w = s.w();
				TestUtil.Connected watcher = s.add(3, 3);
				Mark small = s.pad(w, 0, 0, false);
				Mark big = s.pad(w, 10, 0, true);
				s.wearer.sent();
				watcher.sent();
				TrailMemory.pass(s.server);
				List<Object> seen = watcher.sent();
				List<ClientboundLevelParticlesPacket> dust = gold(seen);
				helper.assertValueEqual(dust.size(), 2, Component.literal("one dust call per Падучая"));
				helper.assertValueEqual(particles(dust), 8 + 12, Component.literal("8 and 12 dust"));
				helper.assertValueEqual(particles(sparks(seen)), 2 + 3, Component.literal("2 and 3 sparks"));
				helper.assertTrue(dust.stream().allMatch(p -> Math.abs(p.x() - s.baseX) < 11.0 && p.y() > s.ground && p.y() < s.ground + 1.0), "over the marks");
				// A crowd: seven players within 32 blocks
				for (int i = 0; i < 5; i++) s.add(4 + i, 4);
				watcher.sent();
				TrailMemory.pass(s.server);
				seen = watcher.sent();
				helper.assertValueEqual(particles(gold(seen)), 4 + 6, Component.literal("half the dust in a crowd"));
				helper.assertValueEqual(particles(sparks(seen)), 1 + 1, Component.literal("and fewer sparks"));
				// Dead after 2 and 4 minutes
				s.now += 2399;
				helper.assertTrue(TrailMemory.all(s.server).contains(small) && TrailMemory.all(s.server).contains(big), "both stand at 2:00 less a tick");
				s.now += 1;
				helper.assertTrue(!TrailMemory.all(s.server).contains(small) && TrailMemory.all(s.server).contains(big), "the small one is gone at 2:00");
				s.now += 2399;
				helper.assertTrue(TrailMemory.all(s.server).contains(big), "the big one stands at 4:00 less a tick");
				s.now += 1;
				helper.assertTrue(!TrailMemory.all(s.server).contains(big), "and is gone at 4:00");
			}
		}, "starfall");
		helper.succeed();
	}

	// ----- The bounce

	/** Walks the client down from this ledge until the server's first motion packet, and stops there, in the air. */
	private static FallScene.Client untilThrown(FallScene.Client client, double height) {
		client.ledge(height).stepOff();
		return client.until(300, () -> !client.thrown.isEmpty());
	}

	private static void setWet(ServerPlayer player, boolean wet) {
		try {
			java.lang.reflect.Field field = Entity.class.getDeclaredField("wasTouchingWater");
			field.setAccessible(true);
			field.setBoolean(player, wet);
		} catch (ReflectiveOperationException e) {
			throw new IllegalStateException(e);
		}
	}

	// A connected test player is never ticked, so the fluids of the world never reach him: this is the part of his own tick that
	// reads them (Entity.updateFluidInteraction, then the first tick is over)
	private static void feelFluids(ServerPlayer player) {
		try {
			java.lang.reflect.Method update = Entity.class.getDeclaredMethod("updateFluidInteraction");
			update.setAccessible(true);
			update.invoke(player);
			java.lang.reflect.Field first = Entity.class.getDeclaredField("firstTick");
			first.setAccessible(true);
			first.setBoolean(player, false);
		} catch (ReflectiveOperationException e) {
			throw new IllegalStateException(e);
		}
	}

	// Fills the column over the scene's floor point with this block, from the floor up (flag 2: no neighbour updates, so
	// nothing flows and nothing breaks); returns the cells, to put back with unplace
	private static List<BlockPos> column(FallScene s, Block block, int height) {
		List<BlockPos> cells = new ArrayList<>();
		for (int k = 0; k <= height; k++) {
			BlockPos pos = BlockPos.containing(s.baseX, s.ground + k, s.baseZ);
			s.level.setBlock(pos, block.defaultBlockState(), Block.UPDATE_CLIENTS);
			cells.add(pos);
		}
		return cells;
	}

	private static void unplace(FallScene s, List<BlockPos> cells) {
		for (BlockPos pos : cells) s.level.setBlock(pos, Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
		cells.clear();
	}

	/**
	 * Any player is thrown up before he touches the ground: a stranger with no boots falls 12 blocks onto the owner's Падучая;
	 * at the tick the server throws him he is still in the air over the pad, the fall is reset in advance, the upward speed is
	 * the formula's (0.5 + 0.03 x 12 = 0.86) and is sent to him, and the tossed mark runs for the flight and 20 ticks (the
	 * horizontal speed the client reported is kept). The flight rises exactly as the docs' physics say, the fall of 4.52 from
	 * its top is thrown again (0.6356, rising 2.7, under 3), nothing hurts him on the way, and a bounce is free: no ring, no
	 * new Падучая, no drop, no line, no vanilla effect.
	 */
	@GameTest
	public void aStrangerIsThrownBeforeTheGround(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			try (FallScene s = new FallScene(helper, false)) {
				ServerPlayer stranger = s.w();
				ServerPlayer owner = s.add(10, 10).player();
				s.equip(owner);
				Zombie zombie = s.spawn(EntityTypes.ZOMBIE, 1.5, 0.0);
				Mark pad = s.pad(owner, 0, 0, false);
				int ownerEther = ManaService.centi(owner);
				int strangerEther = ManaService.centi(stranger);
				FallScene.Client client = s.client(s.wearer, 0, 0);
				client.vx = 0.2;
				untilThrown(client, 12.0);
				helper.assertValueEqual(client.thrown.size(), 1, Component.literal("thrown"));
				helper.assertTrue(!client.onGround && client.y > s.ground + 0.5, "still in the air over the pad: " + client.y);
				helper.assertTrue(stranger.fallDistance == 0.0, "the fall is reset in advance: " + stranger.fallDistance);
				double speed = FallScene.speedFor(12.0);
				Vec3 sent = client.thrown.getFirst();
				near(helper, sent.y, speed, EPS, "the speed sent to him");
				near(helper, sent.x, 0.2, EPS, "his own horizontal speed is kept");
				near(helper, stranger.getDeltaMovement().y, speed, EPS, "and set on the server");
				helper.assertTrue(CatchFall.tossed(stranger), "the tossed mark");
				helper.assertValueEqual(CatchFall.tossedLeft(stranger), (long) (FallScene.flightOf(speed) + 20), Component.literal("the flight and 20 ticks"));

				// Down onto the pad, up again with the speed, to the top of the flight
				client.ticks(2);
				client.apex = client.y;
				client.until(100, () -> client.vy < 0);
				near(helper, client.apex - s.ground, FallScene.apexOf(speed), 1.0E-6, "the flight rises as the physics of the docs say");
				// The rest of the chain: the fall of 4.52 is thrown again, the next of 2.7 is not
				client.until(300, () -> client.onGround && client.thrown.size() >= 2 && CatchFall.tossedLeft(stranger) == 0);
				helper.assertValueEqual(client.thrown.size(), 2, Component.literal("thrown twice: the second fall of 2.7 is under 3"));
				near(helper, client.thrown.get(1).y, FallScene.speedFor(FallScene.apexOf(speed)), 1.0E-3, "the second throw from the first flight's height");
				helper.assertValueEqual(stranger.getHealth(), HEALTH, Component.literal("nothing hurt him on the way"));
				helper.assertTrue(zombie.getHealth() == HEALTH, "no ring");
				helper.assertValueEqual(TrailMemory.all(s.server), List.of(pad), Component.literal("no new Падучая"));
				helper.assertValueEqual(ManaService.centi(owner), ownerEther, Component.literal("the owner paid nothing"));
				helper.assertValueEqual(ManaService.centi(stranger), strangerEther, Component.literal("nor did he"));
				helper.assertTrue(client.overlays().isEmpty(), "no line: " + client.overlays());
				helper.assertTrue(stranger.getActiveEffects().isEmpty(), "no vanilla effect");
				helper.assertValueEqual(sounds(client.log, SoundEvents.AMETHYST_BLOCK_CHIME).size(), 2, Component.literal("the amethyst chime at each throw"));
			}
		}, "starfall");
		helper.succeed();
	}

	/**
	 * The upward speed is 0.5 + 0.03 per block, at most 1.1, from 3 blocks: 3 gives 0.59, 10 gives 0.8, 20 gives 1.1 and 30 and
	 * 80 stay at 1.1; 2.9 gives no throw at all. The pitch of the chime is higher the higher the fall.
	 */
	@GameTest
	public void theBounceSpeedHasACap(GameTestHelper helper) {
		List<Float> pitches = new ArrayList<>();
		for (double height : new double[] {2.9, 3.0, 10.0, 20.0, 30.0, 80.0}) {
			TestUtil.withMasters(helper, () -> {
				try (FallScene s = new FallScene(helper, false)) {
					ServerPlayer owner = s.add(10, 10).player();
					s.pad(owner, 0, 0, false);
					FallScene.Client client = s.client(s.wearer, 0, 0);
					client.fall(height);
					String what = "a fall of " + height;
					if (height < 3.0) {
						helper.assertTrue(client.thrown.isEmpty(), what + ": under the threshold, no throw");
						return;
					}
					helper.assertTrue(!client.thrown.isEmpty(), what + ": thrown");
					near(helper, client.thrown.getFirst().y, FallScene.speedFor(height), EPS, what + ": the speed");
					helper.assertTrue(client.thrown.getFirst().y <= 1.1 + EPS, what + ": never above 1.1");
					pitches.add(sounds(client.log, SoundEvents.AMETHYST_BLOCK_CHIME).getFirst().getPitch());
				}
			}, "starfall");
		}
		helper.assertTrue(pitches.size() == 5 && pitches.get(0) < pitches.get(1) && pitches.get(1) < pitches.get(2) && pitches.get(2) < pitches.get(3)
			&& pitches.get(3) <= pitches.get(4), "the pitch rises with the height: " + pitches);
		helper.succeed();
	}

	/**
	 * The chain ends by itself: 20 blocks give a throw of 1.1 that rises 7.02, a fall of that height gives 0.7105 that rises
	 * 3.21, a fall of that gives 0.5963 and 2.34, and 2.34 is under 3 so the player is not thrown again and lands painlessly on
	 * the pad because the tossed mark still lives. The numbers are the docs'. The third throw comes 20 ticks after the second:
	 * the lookahead one tick early is refused by the pause, and the landing a tick later throws him from the ground. No two
	 * throws are less than 20 ticks apart.
	 */
	@GameTest
	public void theChainEndsByItself(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			try (FallScene s = new FallScene(helper, false)) {
				ServerPlayer player = s.w();
				ServerPlayer owner = s.add(10, 10).player();
				s.pad(owner, 0, 0, true);
				FallScene.Client client = s.client(s.wearer, 0, 0);
				List<Long> when = new ArrayList<>();
				client.ledge(20.0).stepOff();
				for (int i = 0; i < 300; i++) {
					int before = client.thrown.size();
					client.tick();
					if (client.thrown.size() > before) when.add(s.now);
				}
				helper.assertTrue(client.onGround && CatchFall.tossedLeft(player) == 0, "at rest on the pad");
				helper.assertValueEqual(client.thrown.size(), 3, Component.literal("three throws, then the fall of 2.34 is under 3: " + when));
				double first = FallScene.speedFor(20.0);
				double second = FallScene.speedFor(FallScene.apexOf(first));
				double third = FallScene.speedFor(FallScene.apexOf(second));
				near(helper, FallScene.apexOf(first), 7.02, 0.01, "the docs: 7.02");
				near(helper, FallScene.apexOf(second), 3.21, 0.01, "the docs: 3.21");
				near(helper, FallScene.apexOf(third), 2.34, 0.01, "the docs: 2.34");
				near(helper, client.thrown.get(0).y, first, EPS, "first throw");
				near(helper, client.thrown.get(1).y, second, 1.0E-3, "second throw");
				near(helper, client.thrown.get(2).y, third, 1.0E-3, "third throw");
				for (int i = 1; i < when.size(); i++) helper.assertTrue(when.get(i) - when.get(i - 1) >= 20, "the pause: " + when);
				helper.assertValueEqual(player.getHealth(), HEALTH, Component.literal("painless to the end"));
				helper.assertValueEqual(TrailMemory.all(s.server).size(), 1, Component.literal("no Падучая came of it"));
			}
		}, "starfall");
		helper.succeed();
	}

	/**
	 * The pause is exactly 20 ticks: a second throw 19 ticks after the first is refused (the player lands on a second pad
	 * unharmed because he is still tossed), one 20 ticks after is allowed. Both on a lag landing, so the tick is chosen.
	 */
	@GameTest
	public void thePauseIsTwentyTicks(GameTestHelper helper) {
		for (int gap : new int[] {19, 20}) {
			TestUtil.withMasters(helper, () -> {
				try (FallScene s = new FallScene(helper, false)) {
					ServerPlayer player = s.w();
					ServerPlayer owner = s.add(10, 10).player();
					s.pad(owner, 0, 0, false);
					s.pad(owner, 20, 0, false);
					FallScene.Client first = s.client(s.wearer, 0, 0);
					first.ledge(10.0);
					first.lagLand().tick();
					helper.assertValueEqual(first.thrown.size(), 1, Component.literal("the first throw"));
					long thrownAt = s.now;
					// Another ledge over the second pad, a lag landing on it exactly `gap` ticks after the first throw
					FallScene.Client second = s.client(s.wearer, 20, 0);
					s.now = thrownAt + gap - 2;
					second.ledge(10.0);
					second.lagLand().tick();
					helper.assertValueEqual(s.now - thrownAt, (long) gap, Component.literal("the landing is " + gap + " ticks on"));
					helper.assertValueEqual(second.thrown.size(), gap >= 20 ? 1 : 0, Component.literal("a throw " + gap + " ticks after the last"));
					helper.assertValueEqual(player.getHealth(), HEALTH, Component.literal("painless either way"));
				}
			}, "starfall");
		}
		helper.succeed();
	}

	/**
	 * The owner bounces on his own Падучая too, free: the pad he just made throws him when he falls on it again, no second
	 * ring, no second Падучая, no second drop.
	 */
	@GameTest
	public void theOwnerBouncesOnHisOwnStarForFree(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			try (FallScene s = new FallScene(helper)) {
				ServerPlayer w = s.w();
				Zombie zombie = s.spawn(EntityTypes.ZOMBIE, 1.5, 0.0);
				FallScene.Client client = s.client(s.wearer, 0, 0);
				client.fall(10.0);
				helper.assertValueEqual(ManaService.centi(w), 910, Component.literal("the landing was paid, 0.90"));
				float zombieHealth = zombie.getHealth();
				helper.assertTrue(zombieHealth < HEALTH, "the ring hit the zombie");
				untilThrown(client, 14.0);
				helper.assertValueEqual(client.thrown.size(), 1, Component.literal("thrown off his own star"));
				near(helper, client.thrown.getFirst().y, FallScene.speedFor(14.0), EPS, "0.92");
				client.until(300, () -> client.onGround && client.thrown.size() >= 2 && CatchFall.tossedLeft(w) == 0);
				helper.assertValueEqual(ManaService.centi(w), 910, Component.literal("the bounce cost nothing"));
				helper.assertValueEqual(zombie.getHealth(), zombieHealth, Component.literal("no second ring"));
				helper.assertValueEqual(CatchFall.marksOf(w).size(), 1, Component.literal("no second Падучая"));
				helper.assertValueEqual(w.getHealth(), HEALTH, Component.literal("unharmed"));
				helper.assertValueEqual(padSign(s, w), 1, Component.literal("the sign still says one"));
				helper.assertTrue(client.overlays().isEmpty(), "and the action bar never spoke: " + client.overlays());
			}
		}, "starfall");
		helper.succeed();
	}

	// ----- The tossed mark

	/**
	 * While the tossed mark lives fallDistance is zeroed every tick and fall and stalagmite damage is cancelled, for a player
	 * with no boots; when it runs out the damage is vanilla again.
	 */
	@GameTest
	public void theTossedMarkCancelsTheFall(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			try (FallScene s = new FallScene(helper, false)) {
				ServerPlayer player = s.w();
				ServerPlayer owner = s.add(10, 10).player();
				s.pad(owner, 0, 0, false);
				FallScene.Client client = s.client(s.wearer, 0, 0);
				untilThrown(client, 12.0);
				helper.assertTrue(CatchFall.tossed(player), "tossed");
				helper.assertValueEqual(afterFall(s, player, 12.0), HEALTH, Component.literal("a fall hurts nothing while tossed"));
				helper.assertValueEqual(afterHit(s, player, s.level.damageSources().stalagmite(), 6.0F), HEALTH, Component.literal("nor a stalagmite"));
				helper.assertValueEqual(afterHit(s, player, s.level.damageSources().enderPearl(), 5.0F), 15.0F, Component.literal("an ender pearl does"));
				// In the flight, away from the ground: what the client's moves add to the count the pass takes away again
				client.ticks(4);
				helper.assertTrue(!client.onGround, "in the air");
				for (int i = 0; i < 3; i++) {
					player.fallDistance = 9.0;
					client.tick();
					helper.assertTrue(player.fallDistance == 0.0, "the pass zeroes the fall every tick: " + player.fallDistance);
				}
				// Away from the pad, so that only the mark protects him
				player.snapTo(s.baseX + 30.0, s.ground, s.baseZ);
				long left = CatchFall.tossedLeft(player);
				s.now += left - 1;
				helper.assertValueEqual(afterFall(s, player, 12.0), HEALTH, Component.literal("one tick before it ends"));
				s.now += 1;
				helper.assertFalse(CatchFall.tossed(player), "over");
				helper.assertValueEqual(afterFall(s, player, 12.0), 11.0F, Component.literal("vanilla again"));
				helper.assertValueEqual(afterHit(s, player, s.level.damageSources().stalagmite(), 6.0F), 14.0F, Component.literal("the stalagmite too"));
			}
		}, "starfall");
		helper.succeed();
	}

	/**
	 * The tossed mark lasts the flight and 20 ticks, never more than 120: a table with a throw so strong its flight is over
	 * 120 ticks caps it, and toss_extra is the table's number.
	 */
	@GameTest
	public void theTossedMarkIsCapped(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			TestUtil.withTable(table -> TestUtil.withParams(table, "catch_fall", Map.of("bounce_max", 8F, "bounce_base", 8F)), () -> {
				try (FallScene s = new FallScene(helper, false)) {
					ServerPlayer player = s.w();
					s.pad(s.add(10, 10).player(), 0, 0, false);
					FallScene.Client client = s.client(s.wearer, 0, 0);
					untilThrown(client, 12.0);
					near(helper, client.thrown.getFirst().y, 8.0, EPS, "a throw of 8 a tick");
					helper.assertTrue(FallScene.flightOf(8.0) + 20 > 120, "its flight is long: " + FallScene.flightOf(8.0));
					helper.assertValueEqual(CatchFall.tossedLeft(player), 120L, Component.literal("capped at 6 seconds"));
				}
			});
			TestUtil.withTable(table -> TestUtil.withParams(table, "catch_fall", Map.of("toss_extra", 5F)), () -> {
				try (FallScene s = new FallScene(helper, false)) {
					s.pad(s.add(10, 10).player(), 0, 0, false);
					FallScene.Client client = s.client(s.wearer, 0, 0);
					untilThrown(client, 12.0);
					helper.assertValueEqual(CatchFall.tossedLeft(s.w()), (long) (FallScene.flightOf(FallScene.speedFor(12.0)) + 5),
						Component.literal("the extra time is the table's"));
				}
			});
		}, "starfall");
		helper.succeed();
	}

	/**
	 * A wearer carrying the tossed mark lands on bare ground from 12 blocks: nothing is asked and nothing made, no ring, no
	 * Падучая, no drop.
	 */
	@GameTest
	public void aTossedLandingMakesNothing(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			try (FallScene s = new FallScene(helper)) {
				ServerPlayer w = s.w();
				Zombie zombie = s.spawn(EntityTypes.ZOMBIE, 21.0, 0.0);
				s.pad(w, 0, 0, false);
				int ether = ManaService.centi(w);
				FallScene.Client toss = s.client(s.wearer, 0, 0);
				untilThrown(toss, 12.0);
				helper.assertTrue(CatchFall.tossed(w), "tossed");
				FallScene.Client far = s.client(s.wearer, 20, 0);
				far.fall(12.0);
				helper.assertTrue(CatchFall.tossed(w), "and still tossed when he lands");
				helper.assertValueEqual(ManaService.centi(w), ether, Component.literal("no drop"));
				helper.assertValueEqual(TrailMemory.all(s.server).size(), 1, Component.literal("no new Падучая"));
				helper.assertValueEqual(zombie.getHealth(), HEALTH, Component.literal("no ring"));
				helper.assertTrue(gold(far.log).isEmpty() && far.overlays().isEmpty(), "no dust and no line");
				helper.assertValueEqual(w.getHealth(), HEALTH, Component.literal("painless"));
			}
		}, "starfall");
		helper.succeed();
	}

	// ----- Lag

	/**
	 * A client that ignores the bounce: the server throws him before the ground (the fall reset, the speed sent, the tossed
	 * mark) and the client falls on to the pad anyway. He is unhurt even if the client reaches the pad with a big fall
	 * distance (15 forced into the check), and the server did not throw him a second time.
	 */
	@GameTest
	public void aClientThatIgnoresTheBounceIsUnharmed(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			try (FallScene s = new FallScene(helper, false)) {
				ServerPlayer player = s.w();
				s.pad(s.add(10, 10).player(), 0, 0, false);
				FallScene.Client client = s.client(s.wearer, 0, 0);
				client.obeys = false;
				untilThrown(client, 20.0);
				helper.assertTrue(!client.onGround && client.y > s.ground, "the throw came before the ground");
				helper.assertTrue(player.fallDistance == 0.0 && CatchFall.tossed(player), "fall reset, tossed");
				near(helper, client.thrown.getFirst().y, 1.1, EPS, "the speed of 20 blocks");
				// The client reaches the pad on its own and with a big fall distance
				client.until(100, () -> client.onGround);
				helper.assertValueEqual(player.getHealth(), HEALTH, Component.literal("the landing hurt nothing"));
				player.fallDistance = 15.0;
				player.damageCooldownTime = 0;
				player.causeFallDamage(15.0, 1.0F, s.level.damageSources().fall());
				helper.assertValueEqual(player.getHealth(), HEALTH, Component.literal("not even a fall of 15 reaching the pad"));
				client.ticks(5);
				helper.assertValueEqual(client.thrown.size(), 1, Component.literal("thrown once"));
			}
		}, "starfall");
		helper.succeed();
	}

	/**
	 * A lag spike: the server never saw the way down and the client lands on the pad from 20 blocks. The landing is
	 * painless (the pad cancels the fall damage even for a stranger) and he is thrown from the ground, once. The same spike
	 * onto bare ground is vanilla: it takes 17.
	 */
	@GameTest
	public void aLateClientLandsOnTheStarAndIsThrownFromTheGround(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			try (FallScene s = new FallScene(helper, false)) {
				ServerPlayer player = s.w();
				s.pad(s.add(10, 10).player(), 0, 0, false);
				FallScene.Client client = s.client(s.wearer, 0, 0);
				client.ledge(20.0).lagLand().tick();
				helper.assertValueEqual(player.getHealth(), HEALTH, Component.literal("the landing on the pad hurt nothing"));
				helper.assertValueEqual(client.thrown.size(), 1, Component.literal("thrown from the ground"));
				near(helper, client.thrown.getFirst().y, 1.1, EPS, "with the speed of 20 blocks");
				helper.assertTrue(CatchFall.tossed(player), "tossed");
				client.ticks(3);
				helper.assertValueEqual(client.thrown.size(), 1, Component.literal("once"));
				// Away from every pad the same spike hurts
				FallScene.Client bare = s.client(s.wearer, 20, 0);
				player.setHealth(HEALTH);
				CatchFall.forget(player);
				bare.ledge(20.0).lagLand().tick();
				helper.assertValueEqual(player.getHealth(), 3.0F, Component.literal("vanilla damage on bare ground: 20 - 3 = 17"));
				helper.assertTrue(bare.thrown.isEmpty(), "and nothing throws him");
			}
		}, "starfall");
		helper.succeed();
	}

	// ----- When there is no bounce and no landing

	/** What puts a player in a state: the scene, the player, his game, and the blocks of the world it places (put back by the test). */
	private interface Setup {
		void apply(FallScene s, ServerPlayer player, FallScene.Client client, List<BlockPos> placed);
	}

	/**
	 * No bounce for a spectator, a player gliding with elytra, a rider, one in water, one in lava, one climbing a ladder and one
	 * flying in creative; the control with none of those is thrown.
	 */
	@GameTest
	public void noBounceFor(GameTestHelper helper) {
		record Condition(String name, Setup setup, boolean thrown) {
		}
		List<Condition> conditions = List.of(
			new Condition("nothing special", (s, p, c, placed) -> { }, true),
			new Condition("spectator", (s, p, c, placed) -> {
				p.setGameMode(GameType.SPECTATOR);
				// A spectator flies; the test makes him fall, so that only his mode is what stops the bounce
				p.getAbilities().flying = false;
			}, false),
			new Condition("gliding", (s, p, c, placed) -> p.startFallFlying(), false),
			new Condition("riding", (s, p, c, placed) -> p.startRiding(s.spawn(EntityTypes.OAK_BOAT, 0.0, 0.0), true, false), false),
			new Condition("in water", (s, p, c, placed) -> setWet(p, true), false),
			new Condition("in lava", (s, p, c, placed) -> {
				// A column of lava from the floor over the whole fall, and the world's part of his tick that feels it
				placed.addAll(column(s, Blocks.LAVA, 14));
				c.beforePass = () -> feelFluids(p);
			}, false),
			new Condition("climbing", (s, p, c, placed) -> placed.addAll(column(s, Blocks.LADDER, 14)), false),
			new Condition("flying in creative", (s, p, c, placed) -> {
				p.setGameMode(GameType.CREATIVE);
				p.getAbilities().flying = true;
			}, false));
		for (Condition condition : conditions) {
			List<BlockPos> placed = new ArrayList<>();
			TestUtil.withMasters(helper, () -> {
				try (FallScene s = new FallScene(helper, false)) {
					ServerPlayer player = s.w();
					s.pad(s.add(10, 10).player(), 0, 0, false);
					FallScene.Client client = s.client(s.wearer, 0, 0);
					try {
						condition.setup().apply(s, player, client, placed);
						client.ledge(12.0).stepOff();
						client.until(60, () -> client.onGround);
						helper.assertValueEqual(!client.thrown.isEmpty(), condition.thrown(), Component.literal("thrown while " + condition.name()));
					} finally {
						player.stopRiding();
						unplace(s, placed);
					}
				}
			}, "starfall");
		}
		helper.succeed();
	}

	/**
	 * A fall that is a glide to the ground makes no ring: the elytra carries the player down, the flag drops as he lands,
	 * and the fall was not from the height. The same 30 blocks without the glide is a big landing.
	 */
	@GameTest
	public void aGlideLandingMakesNothing(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			try (FallScene s = new FallScene(helper)) {
				ServerPlayer w = s.w();
				FallScene.Client client = s.client(s.wearer, 0, 0);
				client.ledge(30.0).stepOff();
				w.startFallFlying();
				client.until(200, () -> client.onGround);
				helper.assertTrue(w.isFallFlying(), "gliding to the ground");
				w.stopFallFlying();
				client.ticks(3);
				helper.assertValueEqual(ManaService.centi(w), 1000, Component.literal("no drop for a fall that was a glide"));
				helper.assertTrue(TrailMemory.isEmpty(), "no Падучая");
				s.client(s.wearer, 10, 0).fall(30.0);
				helper.assertValueEqual(CatchFall.marksOf(w).size(), 1, Component.literal("the plain fall of 30 is a landing"));
			}
		}, "starfall");
		helper.succeed();
	}

	/** A fall into water is no landing on the ground: no drop, no ring, no Падучая. */
	@GameTest
	public void aSplashMakesNothing(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			try (FallScene s = new FallScene(helper)) {
				ServerPlayer w = s.w();
				FallScene.Client client = s.client(s.wearer, 0, 0);
				client.ledge(20.0).stepOff();
				client.ticks(12);
				setWet(w, true);
				try {
					client.until(200, () -> client.onGround);
					helper.assertValueEqual(ManaService.centi(w), 1000, Component.literal("no drop for a splash"));
					helper.assertTrue(TrailMemory.isEmpty(), "no Падучая");
				} finally {
					setWet(w, false);
				}
			}
		}, "starfall");
		helper.succeed();
	}

	/**
	 * A fall into lava and a fall onto a ladder are no landing on the ground either: no drop, no ring, no Падучая. The control,
	 * the same fall onto bare ground, pays the big drop and makes the ring and the star (so the test can tell).
	 */
	@GameTest
	public void lavaAndLaddersMakeNothing(GameTestHelper helper) {
		for (String ground : new String[] {"bare ground", "lava", "ladder"}) {
			List<BlockPos> placed = new ArrayList<>();
			TestUtil.withMasters(helper, () -> {
				try (FallScene s = new FallScene(helper)) {
					ServerPlayer w = s.w();
					Zombie zombie = s.spawn(EntityTypes.ZOMBIE, 1.0, 0.0);
					FallScene.Client client = s.client(s.wearer, 0, 0);
					try {
						if (ground.equals("lava")) {
							placed.addAll(column(s, Blocks.LAVA, 0));
							client.beforePass = () -> feelFluids(w);
						} else if (ground.equals("ladder")) {
							placed.addAll(column(s, Blocks.LADDER, 0));
						}
						client.fall(20.0);
						client.ticks(2);
						boolean paid = ground.equals("bare ground");
						helper.assertValueEqual(ground.equals("lava") ? w.isInLava() : ground.equals("ladder") ? w.onClimbable() : true, true,
							Component.literal("the player stands in what the test says: " + ground));
						helper.assertValueEqual(ManaService.centi(w), paid ? 910 : 1000, Component.literal("the drop on " + ground));
						helper.assertValueEqual(TrailMemory.isEmpty(), !paid, Component.literal("the Падучая on " + ground));
						helper.assertValueEqual(zombie.getHealth() < HEALTH, paid, Component.literal("the ring on " + ground));
						helper.assertValueEqual(gold(client.log).isEmpty(), !paid, Component.literal("the dust on " + ground));
						helper.assertValueEqual(w.getHealth(), HEALTH, Component.literal("and painless in any case on " + ground));
					} finally {
						unplace(s, placed);
					}
				}
			}, "starfall");
		}
		helper.succeed();
	}

	/**
	 * A landing in which vanilla counted nothing (slow falling, a hay bale: nothing is left in the fall count) is no landing, and
	 * the height it leaves behind is forgotten once the player stands for good: a hop of 3 blocks after it is not a fall of 20.
	 */
	@GameTest
	public void aFallThatCountedNothingIsForgotten(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			try (FallScene s = new FallScene(helper)) {
				ServerPlayer w = s.w();
				FallScene.Client client = s.client(s.wearer, 0, 0);
				client.noCount = true;
				client.fall(20.0);
				helper.assertTrue(TrailMemory.isEmpty() && ManaService.centi(w) == 1000, "nothing was counted, nothing is a landing");
				client.ticks(5);
				client.noCount = false;
				client.fall(3.0);
				helper.assertTrue(TrailMemory.isEmpty() && ManaService.centi(w) == 1000, "a hop of 3 blocks is not the old fall of 20: " + CatchFall.marksOf(w));
				client.fall(6.0);
				helper.assertValueEqual(CatchFall.marksOf(w).size(), 1, Component.literal("and the next fall of 6 is a small landing as it should be"));
			}
		}, "starfall");
		helper.succeed();
	}

	// ----- The mace

	/**
	 * A mace smash on a player does at most 10, from a plain fall with the boots (7 blocks; the smash is above 15 in vanilla)
	 * and from the coming down of a bounce (the fall distance a lagging client would have built up before the pass zeroes it).
	 * The victim is a player with 20 health and no armor.
	 */
	@GameTest
	public void aMaceFromTheBootsDoesTenAtMost(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			try (FallScene s = new FallScene(helper)) {
				ServerPlayer w = s.w();
				ServerPlayer victim = s.add(2, 0).player();
				w.setItemSlot(EquipmentSlot.MAINHAND, new ItemStack(Items.MACE));
				float[] raw = new float[1];
				try (DamageHooks.Registration seen = DamageHooks.register(DamageHooks.Stage.PRE_ARMOR, 0, "test_raw", (v, source, amount) -> {
					if (source.is(DamageTypes.MACE_SMASH)) raw[0] = amount;
					return amount;
				})) {
					// A plain fall with the boots: 7 blocks fallen of 9, the smash is on the way down
					FallScene.Client client = s.client(s.wearer, 0, 0);
					client.ledge(9.0).stepOff();
					client.until(100, () -> w.fallDistance >= 6.9);
					helper.assertTrue(w.fallDistance >= 6.9 && !client.onGround, "fell about seven blocks, in the air: " + w.fallDistance);
					victim.damageCooldownTime = 0;
					w.attack(victim);
					helper.assertTrue(raw[0] > 15.0F, "the smash is a smash: " + raw[0]);
					helper.assertValueEqual(victim.getHealth(), 10.0F, Component.literal("10 at most from the plain fall"));
					client.until(100, () -> client.onGround);

					// The coming down of a bounce: the player is tossed, and the fall a lagging client built up before the pass is 7
					victim.setHealth(HEALTH);
					victim.damageCooldownTime = 0;
					raw[0] = 0.0F;
					s.pad(s.add(10, 10).player(), 0, 0, false);
					FallScene.Client second = s.client(s.wearer, 0, 0);
					untilThrown(second, 12.0);
					helper.assertTrue(CatchFall.tossed(w), "tossed");
					w.fallDistance = 7.0;
					w.attack(victim);
					helper.assertTrue(raw[0] > 15.0F, "a smash again: " + raw[0]);
					helper.assertValueEqual(victim.getHealth(), 10.0F, Component.literal("10 at most from the bounce too"));
					w.fallDistance = 0.0;
				}
			}
		}, "starfall");
		helper.succeed();
	}

	// ----- Marks outlive their owner

	/**
	 * The marks live their time through the owner's death, taking the boots off, a /reload and the owner's leaving; a
	 * stranger is thrown by them all the same.
	 */
	@GameTest
	public void marksOutliveTheirOwner(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			try (FallScene s = new FallScene(helper)) {
				ServerPlayer w = s.w();
				s.client(s.wearer, 0, 0).fall(12.0);
				Mark mark = CatchFall.marksOf(w).getFirst();
				// The boots off, the owner killed, the power table reloaded, the owner gone
				w.setItemSlot(EquipmentSlot.FEET, ItemStack.EMPTY);
				helper.assertTrue(TrailMemory.all(s.server).contains(mark), "stands with the boots off");
				w.kill(s.level);
				helper.assertTrue(TrailMemory.all(s.server).contains(mark), "stands after his death");
				PowerTableLoader.reloadFrom(s.server.getResourceManager(), s.server.registryAccess());
				helper.assertTrue(TrailMemory.all(s.server).contains(mark), "stands through a reload");
				TestUtil.Connected owner = s.wearer;
				s.leave(owner);
				helper.assertTrue(TrailMemory.all(s.server).contains(mark), "stands when the owner is gone");
				TestUtil.Connected stranger = s.add(5, 5);
				FallScene.Client client = s.client(stranger, 0, 0);
				client.fall(12.0);
				helper.assertValueEqual(client.thrown.size() >= 1, true, Component.literal("and still throws a stranger"));
				helper.assertValueEqual(stranger.player().getHealth(), HEALTH, Component.literal("unharmed"));
			}
		}, "starfall");
		helper.succeed();
	}

	/** A player who leaves is forgotten: the tossed mark and the fall measured are gone with him; his Падучие stay. */
	@GameTest
	public void aPlayerWhoLeavesIsForgotten(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			try (FallScene s = new FallScene(helper, false)) {
				ServerPlayer owner = s.add(10, 10).player();
				Mark pad = s.pad(owner, 0, 0, false);
				TestUtil.Connected who = s.wearer;
				ServerPlayer player = who.player();
				untilThrownOn(s, who);
				helper.assertTrue(CatchFall.tossed(player), "tossed");
				s.release(who);
				who.leave();
				helper.assertFalse(CatchFall.tossed(player), "forgotten when he leaves");
				helper.assertTrue(TrailMemory.all(s.server).contains(pad), "the pad stays");
			}
		}, "starfall");
		helper.succeed();
	}

	private static void untilThrownOn(FallScene s, TestUtil.Connected who) {
		untilThrown(s.client(who, 0, 0), 12.0);
	}

	/** The numbers are the table's: landing_small 7 makes a fall of 6 nothing, max_marks 1 keeps one, small_ticks 100 is the life. */
	@GameTest
	public void numbersComeFromTheTable(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			TestUtil.withTable(table -> TestUtil.withParams(table, "catch_fall", Map.of("landing_small", 7F, "max_marks", 1F, "small_ticks", 100F)), () -> {
				try (FallScene s = new FallScene(helper)) {
					ServerPlayer w = s.w();
					s.client(s.wearer, 0, 0).fall(6.0);
					helper.assertTrue(TrailMemory.isEmpty() && ManaService.centi(w) == 1000, "6 blocks is under the table's 7");
					s.client(s.wearer, 10, 0).fall(7.0);
					helper.assertValueEqual(CatchFall.marksOf(w).size(), 1, Component.literal("7 blocks is enough"));
					Mark mark = CatchFall.marksOf(w).getFirst();
					helper.assertValueEqual(mark.end() - mark.start(), 100L, Component.literal("small_ticks of the table"));
					s.client(s.wearer, 20, 0).fall(7.0);
					helper.assertValueEqual(CatchFall.marksOf(w).size(), 1, Component.literal("max_marks of the table"));
					helper.assertTrue(!CatchFall.marksOf(w).contains(mark), "and the oldest faded");
				}
			});
		}, "starfall");
		helper.succeed();
	}

	/** Nothing of the Подхват is saved: the owner's player file has no mark, no fall state and no catch_fall key. */
	@GameTest
	public void nothingIsSaved(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			try (FallScene s = new FallScene(helper)) {
				ServerPlayer w = s.w();
				s.client(s.wearer, 0, 0).fall(12.0);
				helper.assertValueEqual(CatchFall.marksOf(w).size(), 1, Component.literal("a Падучая stands"));
				TagValueOutput out = TagValueOutput.createWithContext(ProblemReporter.DISCARDING, s.level.registryAccess());
				w.saveWithoutId(out);
				String saved = out.buildResult().toString();
				helper.assertFalse(saved.contains("catch_fall") || saved.contains("tossed") || saved.contains("star_ring"), "the player's file: " + saved.length() + " chars");
			}
		}, "starfall");
		helper.succeed();
	}

	// ----- Teleports

	/**
	 * A teleport of the server is no fall: a wearer standing on a 20-block tower is moved to the floor by a command, then by
	 * the transition of an ender pearl (which also resets the fall count), and his client stays on the ground flag as
	 * vanilla leaves it. Nothing is paid, no ring, no Падучая, no dust and no line, and he is unharmed.
	 */
	@GameTest
	public void aTeleportDownIsNoLanding(GameTestHelper helper) {
		for (String how : new String[] {"command", "pearl"}) {
			TestUtil.withMasters(helper, () -> {
				try (FallScene s = new FallScene(helper)) {
					ServerPlayer w = s.w();
					Zombie zombie = s.spawn(EntityTypes.ZOMBIE, 1.0, 0.0);
					FallScene.Client client = s.client(s.wearer, 0, 0);
					client.ledge(20.0);
					if (how.equals("command")) {
						client.teleport(0.0);
					} else {
						w.teleport(new TeleportTransition(s.level, new Vec3(s.baseX, s.ground, s.baseZ), Vec3.ZERO, w.getYRot(), w.getXRot(), TeleportTransition.DO_NOTHING));
						w.resetFallDistance();
						client.moved(0.0);
					}
					client.ticks(3);
					helper.assertValueEqual(w.getHealth(), HEALTH, Component.literal(how + ": unharmed"));
					helper.assertValueEqual(ManaService.centi(w), 1000, Component.literal(how + ": nothing paid"));
					helper.assertTrue(TrailMemory.isEmpty(), how + ": no Падучая");
					helper.assertValueEqual(zombie.getHealth(), HEALTH, Component.literal(how + ": no ring"));
					helper.assertTrue(gold(client.log).isEmpty() && client.overlays().isEmpty(), how + ": no dust and no line");
					// A real fall from the new place still counts
					client.fall(12.0);
					helper.assertValueEqual(CatchFall.marksOf(w).size(), 1, Component.literal(how + ": and the next fall is a landing"));
				}
			}, "starfall");
		}
		helper.succeed();
	}

	/**
	 * A teleport in the air begins the fall measured again: a wearer who has fallen 8 ticks from 30 blocks is moved to 8 blocks
	 * over the floor and lands as a small landing (0.50, a small Падучая), not the big one that 30 blocks would be; the control
	 * with no teleport is the big landing (0.90).
	 */
	@GameTest
	public void aTeleportInTheAirRestartsTheFall(GameTestHelper helper) {
		for (boolean teleport : new boolean[] {false, true}) {
			TestUtil.withMasters(helper, () -> {
				try (FallScene s = new FallScene(helper)) {
					ServerPlayer w = s.w();
					FallScene.Client client = s.client(s.wearer, 0, 0);
					client.ledge(30.0).stepOff();
					client.ticks(8);
					helper.assertTrue(!client.onGround && client.y - s.ground > 8.0, "still high in the air: " + (client.y - s.ground));
					if (teleport) client.teleport(8.0);
					client.until(100, () -> client.onGround);
					client.ticks(2);
					List<Mark> marks = CatchFall.marksOf(w);
					helper.assertValueEqual(marks.size(), 1, Component.literal("one Падучая, teleport " + teleport));
					helper.assertValueEqual(marks.getFirst().kind(), teleport ? "small" : "big", Component.literal("its size, teleport " + teleport));
					helper.assertValueEqual(ManaService.centi(w), teleport ? 950 : 910, Component.literal("the drop, teleport " + teleport));
					helper.assertValueEqual(w.getHealth(), HEALTH, Component.literal("painless"));
				}
			}, "starfall");
		}
		helper.succeed();
	}

	/**
	 * A teleport keeps the tossed mark (a warp does not end a flight): the ticks it has left are the same after it and drop by one
	 * with the next tick.
	 */
	@GameTest
	public void aTeleportKeepsTheTossedMark(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			try (FallScene s = new FallScene(helper, false)) {
				ServerPlayer player = s.w();
				s.pad(s.add(10, 10).player(), 0, 0, false);
				FallScene.Client client = s.client(s.wearer, 0, 0);
				untilThrown(client, 12.0);
				long left = CatchFall.tossedLeft(player);
				helper.assertTrue(left > 0, "tossed");
				client.teleport(30.0);
				helper.assertValueEqual(CatchFall.tossedLeft(player), left, Component.literal("the mark is still there after a teleport"));
				client.tick();
				helper.assertValueEqual(CatchFall.tossedLeft(player), left - 1, Component.literal("and runs on"));
				helper.assertValueEqual(player.getHealth(), HEALTH, Component.literal("unharmed"));
			}
		}, "starfall");
		helper.succeed();
	}

	/**
	 * A change of world is another fall: the height of the old world is dropped (a wearer standing on the floor of the new one is
	 * not credited with 40 blocks), and the tossed mark and the pause of the bounce come over.
	 */
	@GameTest
	public void aChangeOfWorldKeepsTheMarkAndDropsTheHeight(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			try (FallScene s = new FallScene(helper)) {
				ServerPlayer w = s.w();
				FallScene.Client client = s.client(s.wearer, 0, 0);
				// The fall known of him is one of the nether, 40 blocks high, and he is tossed there
				CatchFall.remember(w.getUUID(), Level.NETHER, s.ground + 40.0);
				CatchFall.toss(w, 50);
				client.tick();
				helper.assertValueEqual(CatchFall.tossedLeft(w), 49L, Component.literal("the tossed mark came over (one tick passed)"));
				helper.assertValueEqual(ManaService.centi(w), 1000, Component.literal("nothing was paid for the height of the other world"));
				helper.assertTrue(TrailMemory.isEmpty(), "and no Падучая came of it");
				// The tossed mark would hide a landing of the kept height (a tossed player pays nothing), so take it away: a new fall of
				// the nether is known, untossed
				CatchFall.remember(w.getUUID(), Level.NETHER, s.ground + 40.0);
				client.tick();
				helper.assertValueEqual(ManaService.centi(w), 1000, Component.literal("a fall of the other world's height is dropped, not paid"));
			}
		}, "starfall");
		helper.succeed();
	}

	// ----- Network jitter

	/**
	 * Plays the 20-block chain onto a big Падучая and returns how many times the stranger was thrown. The client's network
	 * starves one tick (no move packet, the next tick two of them) in the descent of the first flight, once he is within
	 * starveAt blocks of the pad; a negative starveAt starves nothing.
	 */
	private static int chainThrows(GameTestHelper helper, double starveAt) {
		int[] thrown = new int[1];
		TestUtil.withMasters(helper, () -> {
			try (FallScene s = new FallScene(helper, false)) {
				ServerPlayer player = s.w();
				s.pad(s.add(10, 10).player(), 0, 0, true);
				FallScene.Client client = s.client(s.wearer, 0, 0);
				boolean starved = starveAt < 0;
				boolean rose = false;
				client.ledge(20.0).stepOff();
				for (int i = 0; i < 300; i++) {
					// The first flight has been up (the client heard the throw) and is coming down within starveAt blocks of the pad
					if (!client.thrown.isEmpty() && client.vy > 0) rose = true;
					if (!starved && rose && client.vy < 0 && client.y - s.ground <= starveAt) {
						client.starve();
						starved = true;
					}
					client.tick();
				}
				helper.assertTrue(starved, "the starved tick came (at " + starveAt + ")");
				helper.assertTrue(client.onGround && CatchFall.tossedLeft(player) == 0, "at rest on the pad");
				helper.assertValueEqual(player.getHealth(), HEALTH, Component.literal("painless to the end"));
				thrown[0] = client.thrown.size();
			}
		}, "starfall");
		return thrown[0];
	}

	/**
	 * Network jitter does not break the chain of throws: one tick with no move packet and the tick after it with two, anywhere
	 * in the descent of the first flight (7 blocks to 1.2 over the pad), still gives the second throw. (The count of a tossed
	 * player is zeroed every tick, so a fall count that went down must not be read as a reset in the air and the height
	 * measured must not be thrown away. The third throw of the docs' chain is on the edge of the one-second pause by design,
	 * a flight of 19 ticks and a tick of the client's hearing, so one tick lost may end the chain there: it is not asked here.)
	 */
	@GameTest
	public void jitterDoesNotBreakTheChain(GameTestHelper helper) {
		helper.assertValueEqual(chainThrows(helper, -1.0), 3, Component.literal("no jitter: three throws"));
		for (double at : new double[] {7.0, 5.0, 4.0, 3.0, 2.0, 1.2}) {
			helper.assertTrue(chainThrows(helper, at) >= 2, "a starved tick " + at + " blocks over the pad: the second throw still comes");
		}
		helper.succeed();
	}

	// ----- Lifecycle

	/** Respawn (the real PlayerList.respawn): the tossed mark and the fall measured of the dead body are not the new one's. */
	@GameTest
	@SuppressWarnings("removal") // the mock player is the only ServerPlayer that PlayerList.respawn accepts here
	public void respawnForgetsTheFlight(GameTestHelper helper) {
		MinecraftServer server = helper.getLevel().getServer();
		ServerPlayer player = helper.makeMockServerPlayerInLevel();
		ServerPlayer fresh = null;
		try {
			CatchFall.toss(player, 100);
			helper.assertTrue(CatchFall.tossed(player), "tossed before the death");
			fresh = server.getPlayerList().respawn(player, false, Entity.RemovalReason.KILLED);
			helper.assertTrue(fresh != player, "respawn makes a new player");
			helper.assertFalse(CatchFall.tossed(fresh), "the new body is not tossed");
			helper.assertFalse(CatchFall.known(fresh.getUUID()), "and no fall of the old one is measured on");
		} finally {
			ServerPlayer listed = fresh != null ? fresh : player;
			CatchFall.forget(listed);
			listed.getInventory().clearContent();
			server.getPlayerList().remove(listed);
		}
		helper.succeed();
	}

	private static void whenKnown(GameTestHelper helper, TestUtil.Connected who, UUID id, int ticksLeft) {
		if (CatchFall.known(id)) {
			who.leave();
			helper.succeed();
		} else if (ticksLeft <= 0) {
			who.leave();
			helper.fail("the scheduled pass never looked at a player of the list");
		} else {
			helper.runAfterDelay(1, () -> whenKnown(helper, who, id, ticksLeft - 1));
		}
	}

	/**
	 * The real scheduler runs the pass: a connected player nobody drives by hand is looked at by the end of a server tick (the
	 * fall of an id is known only after a look). This test runs on the real clock.
	 */
	@GameTest(maxTicks = 60)
	public void thePassRunsOnTheRealScheduler(GameTestHelper helper) {
		TestUtil.Connected who = TestUtil.connect(helper);
		CatchFall.forget(who.player());
		helper.assertFalse(CatchFall.known(who.player().getUUID()), "unknown before the first pass");
		whenKnown(helper, who, who.player().getUUID(), 40);
	}

	// ----- The windows of the pad and of the ring, the drift

	/**
	 * A Падучая is found under the feet of a player landing late only within its window: its surface 0.9 over the feet or 0.5
	 * under them is found (he is not hurt and is thrown from the ground); 1.1 over or 0.7 under is not (vanilla damage,
	 * nothing throws him).
	 */
	@GameTest
	public void aPadIsFoundOnlyNearTheFeet(GameTestHelper helper) {
		record Case(double dy, boolean found) {
		}
		for (Case c : List.of(new Case(0.9, true), new Case(1.1, false), new Case(-0.5, true), new Case(-0.7, false))) {
			TestUtil.withMasters(helper, () -> {
				try (FallScene s = new FallScene(helper, false)) {
					ServerPlayer player = s.w();
					s.pad(s.add(10, 10).player(), 0, c.dy(), 0, false);
					FallScene.Client client = s.client(s.wearer, 0, 0);
					client.ledge(20.0).lagLand().tick();
					String what = "a pad " + c.dy() + " over the feet";
					helper.assertValueEqual(player.getHealth(), c.found() ? HEALTH : 3.0F, Component.literal(what + ": the landing"));
					helper.assertValueEqual(client.thrown.size(), c.found() ? 1 : 0, Component.literal(what + ": the throw"));
				}
			}, "starfall");
		}
		helper.succeed();
	}

	/**
	 * The ring has a height as well as a radius: zombies 2.0 over the landing point and 1.5 under it take the damage, zombies 3.0
	 * over and 3.5 under do not.
	 */
	@GameTest
	public void theRingHasAHeightToo(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			try (FallScene s = new FallScene(helper)) {
				Zombie above = s.spawn(EntityTypes.ZOMBIE, 1.0, 2.0, 0.0);
				Zombie below = s.spawn(EntityTypes.ZOMBIE, 1.0, -1.5, 0.5);
				Zombie high = s.spawn(EntityTypes.ZOMBIE, 1.0, 3.0, -0.5);
				Zombie deep = s.spawn(EntityTypes.ZOMBIE, 1.0, -3.5, 1.0);
				s.client(s.wearer, 0, 0).fall(10.0);
				near(helper, HEALTH - above.getHealth(), 2.4, 1.0E-4, "2.0 over the point is in the ring");
				near(helper, HEALTH - below.getHealth(), 2.4, 1.0E-4, "1.5 under it is in the ring");
				helper.assertValueEqual(high.getHealth(), HEALTH, Component.literal("3.0 over it is out"));
				helper.assertValueEqual(deep.getHealth(), HEALTH, Component.literal("3.5 under it is out"));
			}
		}, "starfall");
		helper.succeed();
	}

	/**
	 * A bounce keeps the horizontal speed the client reported, at most 0.8 a tick: 0.5 stays, 2.0 is cut to 0.8, in either direction.
	 */
	@GameTest
	public void theDriftOfABounceIsCapped(GameTestHelper helper) {
		for (double[] row : new double[][] {{0.5, 0.5}, {2.0, 0.8}, {-2.0, -0.8}}) {
			TestUtil.withMasters(helper, () -> {
				try (FallScene s = new FallScene(helper, false)) {
					s.pad(s.add(10, 10).player(), 0, 0, false);
					FallScene.Client client = s.client(s.wearer, 0, 0);
					client.vx = row[0];
					untilThrown(client, 12.0);
					near(helper, client.thrown.getFirst().x, row[1], 1.0E-6, "the drift of " + row[0]);
					near(helper, client.thrown.getFirst().y, FallScene.speedFor(12.0), EPS, "and the speed up is the formula's");
				}
			}, "starfall");
		}
		helper.succeed();
	}
}
