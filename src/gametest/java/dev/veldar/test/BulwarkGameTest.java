package dev.veldar.test;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.ToIntFunction;

import net.minecraft.commands.arguments.EntityAnchorArgument;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.particles.DustParticleOptions;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.protocol.game.ClientboundLevelParticlesPacket;
import net.minecraft.network.protocol.game.ClientboundSoundPacket;
import net.minecraft.network.protocol.game.ServerboundPlayerLoadedPacket;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.damagesource.CombatRules;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.monster.zombie.Zombie;
import net.minecraft.world.entity.projectile.arrow.Arrow;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.BlocksAttacks;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.level.portal.TeleportTransition;
import net.minecraft.world.phys.Vec3;

import net.fabricmc.fabric.api.gametest.v1.GameTest;

import dev.veldar.artifact.ArtifactMemory;
import dev.veldar.combat.Bulwark;
import dev.veldar.combat.CombatClock;
import dev.veldar.cooldown.CooldownService;
import dev.veldar.item.VeldarComponents;
import dev.veldar.mana.ManaService;
import dev.veldar.memory.MemoryCounter;
import dev.veldar.power.DispatchReport;
import dev.veldar.power.LoadoutService;
import dev.veldar.power.PowerDispatcher;
import dev.veldar.power.PowerKey;
import dev.veldar.power.table.PowerTable;
import dev.veldar.rescue.Tocsin;
import dev.veldar.windfall.Berserk;

public class BulwarkGameTest {
	private static final double Y = 246.0;

	private static final class Scene implements AutoCloseable {
		final GameTestHelper helper;
		final ServerLevel level;
		final MinecraftServer server;
		final Vec3 center;
		final TestUtil.Connected connection;
		final ServerPlayer owner;
		final List<TestUtil.Connected> players = new ArrayList<>();
		final Zombie mob;
		final boolean previousPvp;
		final ToIntFunction<MinecraftServer> previousClock;
		int tick;

		Scene(GameTestHelper helper) {
			this.helper = helper;
			level = helper.getLevel();
			server = level.getServer();
			tick = server.getTickCount();
			previousClock = Bulwark.setClock(unused -> tick);
			previousPvp = server.getGameRules().get(GameRules.PVP);
			server.getGameRules().set(GameRules.PVP, true, server);
			center = helper.absoluteVec(new Vec3(2.5, 0, 2.5));
			owner = join(0).player();
			connection = players.getFirst();
			equip(owner, "iron_heart", EquipmentSlot.CHEST, 2);
			mob = EntityTypes.ZOMBIE.create(level, EntitySpawnReason.COMMAND);
			mob.setNoAi(true);
			mob.snapTo(center.x + 2, Y, center.z + 1);
		}

		void equip(ServerPlayer at, String master, EquipmentSlot slot, int stage) {
			ItemStack item = TestUtil.master(helper, master, at.nameAndId(), stage);
			item.remove(DataComponents.ENCHANTMENTS);
			at.setItemSlot(slot, item);
		}

		TestUtil.Connected join(double offset) {
			TestUtil.Connected connected = TestUtil.connect(helper);
			players.add(connected);
			ServerPlayer player = connected.player();
			player.setGameMode(GameType.SURVIVAL);
			player.connection.handleAcceptPlayerLoad(new ServerboundPlayerLoadedPacket());
			move(player, offset);
			ChillTestUtil.credits(player, 40);
			ManaService.fill(player);
			return connected;
		}

		void leave(TestUtil.Connected connected) {
			players.remove(connected);
			CombatClock.clear(connected.player());
			CooldownService.resetAll(connected.player());
			ManaTestUtil.done(connected.player());
			connected.leave();
		}

		void move(ServerPlayer player, double offset) {
			player.snapTo(center.x + offset, Y, center.z);
			player.setOnGround(true);
		}

		DispatchReport press(ServerPlayer wearer) {
			return PowerDispatcher.dispatch(wearer, PowerKey.Z, LoadoutService.get(wearer));
		}

		boolean start() {
			return fired(press(owner));
		}

		void hit(ServerPlayer victim, float amount) {
			hit(victim, level.damageSources().mobAttack(mob), amount);
		}

		void hit(ServerPlayer victim, DamageSource source, float amount) {
			victim.damageCooldownTime = 0;
			victim.hurtServer(level, source, amount);
		}

		void advance(int ticks) {
			tick += ticks;
			Bulwark.pass(server);
		}

		@Override
		public void close() {
			for (TestUtil.Connected connected : List.copyOf(players)) leave(connected);
			mob.discard();
			server.getGameRules().set(GameRules.PVP, previousPvp, server);
			Bulwark.setClock(previousClock);
		}
	}

	private static boolean fired(DispatchReport report) {
		return report.steps().stream().anyMatch(step -> step.power().equals(Bulwark.POWER)
			&& step.outcome() == DispatchReport.Outcome.FIRED);
	}

	private static void scene(GameTestHelper helper, Consumer<Scene> test) {
		TestUtil.withMasters(helper, () -> {
			try (Scene scene = new Scene(helper)) {
				test.accept(scene);
			}
		}, "iron_heart", "night_hag");
		helper.succeed();
	}

	private static void health(GameTestHelper helper, ServerPlayer player, float wanted, String message) {
		helper.assertTrue(Math.abs(player.getHealth() - wanted) < 0.0001F,
			message + ": expected " + wanted + ", got " + player.getHealth());
	}

	@GameTest
	public void stageTwoZUsesManaAndExistingMemoryCooldown(GameTestHelper helper) {
		scene(helper, s -> {
			ServerPlayer ally = s.join(4).player();
			int mana = ManaService.centi(s.owner);
			s.equip(s.owner, "iron_heart", EquipmentSlot.CHEST, 1);
			helper.assertFalse(s.start(), "stage 1 cannot use Z");
			helper.assertTrue(ManaService.centi(s.owner) == mana && CooldownService.ready(s.owner, Bulwark.POWER), "no price at stage 1");

			s.equip(s.owner, "iron_heart", EquipmentSlot.CHEST, 2);
			s.owner.getItemBySlot(EquipmentSlot.CHEST).set(VeldarComponents.MEMORY,
				ArtifactMemory.EMPTY.set(MemoryCounter.HITS_TAKEN, TestUtil.def("iron_heart").memory().t2()));
			DispatchReport report = s.press(s.owner);
			helper.assertTrue(fired(report) && Bulwark.protects(s.owner, ally), "ordinary Z opened a window");
			helper.assertTrue(report.chat().isEmpty() && report.actionBar().isEmpty(), "activation has no text feedback");
			helper.assertTrue(ManaService.centi(s.owner) == mana - 1400, "exactly 14 Ether");
			helper.assertTrue(CooldownService.remainingTicks(s.owner, Bulwark.POWER) == 3000, "existing stage-2 memory rules keep the full cooldown");
			helper.assertTrue(!s.start() && ManaService.centi(s.owner) == mana - 1400, "cooldown refuses a repeat without paying");
		});
	}

	@GameTest
	public void aPvpAggressorIsExcludedAndRefusalIsFree(GameTestHelper helper) {
		scene(helper, s -> {
			ServerPlayer ally = s.join(4).player();
			ServerPlayer far = s.join(20).player();
			int mana = ManaService.centi(s.owner);
			s.hit(far, s.level.damageSources().playerAttack(ally), 1);
			helper.assertTrue(CombatClock.inCombat(ally), "the attacker's clock runs");
			helper.assertFalse(s.start(), "the only nearby player is in combat");
			CombatClock.clear(ally);
			s.hit(s.owner, s.level.damageSources().playerAttack(ally), 1);
			CombatClock.clear(ally);
			helper.assertFalse(s.start(), "the wearer still remembers a hit for 30 seconds");
			s.advance(599);
			helper.assertFalse(s.start(), "the last tick of the recent-hit exclusion");
			helper.assertTrue(ManaService.centi(s.owner) == mana && CooldownService.ready(s.owner, Bulwark.POWER),
				"no eligible ally means no cost and no cooldown");
			s.advance(1);
			helper.assertTrue(s.start(), "the mark expires at 30 seconds");
			s.hit(far, s.level.damageSources().playerAttack(ally), 1);
			s.hit(ally, 3);
			health(helper, ally, 17, "entering combat severs a live link");
			health(helper, s.owner, 19, "owner did not take that blow");
		});
	}

	@GameTest
	public void onlyFourNearestAndExactExpiry(GameTestHelper helper) {
		scene(helper, s -> {
			ServerPlayer out = s.join(8.1).player();
			ServerPlayer fifth = s.join(8).player();
			List<ServerPlayer> four = List.of(s.join(4).player(), s.join(3).player(), s.join(2).player(), s.join(1).player());
			helper.assertTrue(s.start(), "window opened");
			helper.assertTrue(four.stream().allMatch(ally -> Bulwark.protects(s.owner, ally)), "picked nearest four");
			helper.assertFalse(Bulwark.protects(s.owner, fifth) || Bulwark.protects(s.owner, out), "four is the ceiling in 8 blocks");
			ServerPlayer ally = four.getFirst();
			s.advance(159);
			s.hit(ally, 2);
			health(helper, ally, 20, "still active on tick 159");
			s.advance(1);
			s.hit(ally, 2);
			health(helper, ally, 18, "expires at tick 160");
			health(helper, s.owner, 19, "only the first blow transferred");
		});
	}

	@GameTest
	public void capUsesDamageAfterArmorAndTheExactBoundarySucceeds(GameTestHelper helper) {
		scene(helper, s -> {
			ServerPlayer ally = s.join(4).player();
			ally.getAttribute(Attributes.MAX_HEALTH).setBaseValue(100);
			ally.setHealth(100);
			s.owner.getAttribute(Attributes.MAX_HEALTH).setBaseValue(40);
			s.owner.setHealth(40);
			helper.assertTrue(s.start(), "window opened");
			ManaService.set(s.owner, 0);
			s.hit(ally, 25);
			health(helper, ally, 75, "a 12.5 share is refused completely");
			health(helper, s.owner, 40, "refusal does not touch the wearer");

			s.owner.getAttribute(Attributes.ARMOR).setBaseValue(20);
			DamageSource blow = s.level.damageSources().mobAttack(s.mob);
			float armored = CombatRules.getDamageAfterAbsorb(s.owner, 12, blow, 20, 0);
			s.hit(ally, blow, 24);
			health(helper, ally, 75, "half the raw blow goes through the wearer's armor and fits");
			health(helper, s.owner, 40 - armored, "armored share got through");
			s.owner.getAttribute(Attributes.ARMOR).setBaseValue(0);
			s.hit(ally, 2 * (12 - armored));
			health(helper, ally, 75, "the exact remainder protects the ally");
			health(helper, s.owner, 28, "spent exactly 12 total");
			helper.assertFalse(Bulwark.protects(s.owner, ally), "exact spend breaks the window");
			s.hit(ally, 3);
			health(helper, ally, 72, "damage resumes after it breaks");
		});
	}

	@GameTest
	public void wearsOwnArmorAndProtectionWithoutChangingOrdinaryHurtCooldown(GameTestHelper helper) {
		scene(helper, s -> {
			ServerPlayer ally = s.join(4).player();
			s.owner.getAttribute(Attributes.ARMOR).setBaseValue(10);
			ally.getAttribute(Attributes.ARMOR).setBaseValue(20);
			ItemStack helmet = new ItemStack(Items.DIAMOND_HELMET);
			helmet.enchant(s.level.registryAccess().lookupOrThrow(Registries.ENCHANTMENT).getOrThrow(Enchantments.PROTECTION), 4);
			s.owner.setItemSlot(EquipmentSlot.HEAD, helmet);
			helper.assertTrue(s.start(), "window opened");
			ManaService.set(s.owner, 0);
			s.owner.damageCooldownTime = 19;
			DamageSource blow = s.level.damageSources().mobAttack(s.mob);
			float armored = CombatRules.getDamageAfterAbsorb(s.owner, 5, blow, 10, 0);
			s.hit(ally, blow, 10);
			health(helper, ally, 20, "the ally and his armor were bypassed");
			health(helper, s.owner, 20 - CombatRules.getDamageAfterMagicAbsorb(armored, 4), "armor and Protection IV cut the share");
			helper.assertTrue(helmet.getDamageValue() > 0, "the owner's equipment takes wear");
			helper.assertTrue(s.owner.damageCooldownTime == 19, "the transfer leaves ordinary invulnerability frames alone");
		});
	}

	private static ItemStack shield(ServerPlayer player, Vec3 attacker) {
		ItemStack shield = new ItemStack(Items.SHIELD);
		BlocksAttacks blocking = shield.get(DataComponents.BLOCKS_ATTACKS);
		shield.set(DataComponents.BLOCKS_ATTACKS, new BlocksAttacks(0, blocking.disableCooldownScale(),
			blocking.damageReductions(), blocking.itemDamage(), blocking.bypassedBy(), blocking.blockSound(), blocking.disableSound()));
		player.setItemSlot(EquipmentSlot.OFFHAND, shield);
		player.startUsingItem(InteractionHand.OFF_HAND);
		player.lookAt(EntityAnchorArgument.Anchor.EYES, attacker);
		return shield;
	}

	@GameTest
	public void respectsAllyShieldAndOrdinaryInvulnerabilityFrames(GameTestHelper helper) {
		scene(helper, s -> {
			ServerPlayer ally = s.join(4).player();
			helper.assertTrue(s.start(), "window opened");
			ManaService.set(s.owner, 0);
			ItemStack shield = shield(ally, s.mob.getEyePosition());
			helper.assertTrue(ally.isBlocking(), "the ally is blocking");
			s.hit(ally, 5);
			health(helper, ally, 20, "the shield blocked");
			health(helper, s.owner, 20, "a blocked blow was not handed off");
			helper.assertTrue(shield.getDamageValue() > 0, "vanilla shield wear occurred");
			ally.stopUsingItem();
			s.hit(ally, s.level.damageSources().fall(), 5);
			health(helper, ally, 15, "ordinary fall damage established i-frames");
			var blow = s.level.damageSources().mobAttack(s.mob);
			ally.hurtServer(s.level, blow, 4);
			health(helper, ally, 15, "the lower blow did not bypass the ordinary i-frames");
			health(helper, s.owner, 20, "the suppressed blow was not handed off");
			ItemStack ownerShield = shield(s.owner, s.mob.getEyePosition());
			helper.assertTrue(s.owner.isBlocking(), "the owner is blocking");
			ally.hurtServer(s.level, blow, 9);
			health(helper, ally, 15, "the amount surpassing the ordinary i-frames was handed off");
			health(helper, s.owner, 18, "half that amount passes through the wearer's armor even with a raised shield");
			helper.assertTrue(ownerShield.getDamageValue() == 0, "the transferred blow cannot be applied to the owner's shield");
		});
	}

	@GameTest
	public void refusalKeepsDamageAndCrossingHealthThresholdBreaksLinks(GameTestHelper helper) {
		scene(helper, s -> {
			ServerPlayer ally = s.join(4).player();
			helper.assertTrue(s.start(), "window opened");
			ManaService.set(s.owner, 0);
			s.owner.getAbilities().invulnerable = true;
			s.hit(ally, 4);
			health(helper, ally, 16, "wearer refusing an oath does not cancel the underlying hit");
			health(helper, s.owner, 20, "wearer refused");
			s.owner.getAbilities().invulnerable = false;
			s.owner.setHealth(6);
			s.hit(ally, 2);
			health(helper, ally, 16, "health exactly 6 is eligible");
			health(helper, s.owner, 5, "takes the blow that drops below 6");
			helper.assertFalse(Bulwark.protects(s.owner, ally), "links break below 6");
			s.hit(ally, 2);
			health(helper, ally, 14, "later damage goes through normally");
		});
	}

	@GameTest
	public void tocsinSeesTheFinishedHandoff(GameTestHelper helper) {
		scene(helper, s -> {
			ServerPlayer ally = s.join(4).player();
			s.owner.setHealth(6);
			helper.assertTrue(s.start(), "window opened");
			int mana = ManaService.centi(s.owner);
			s.hit(ally, 20);
			health(helper, ally, 20, "an accepted lethal handoff protects the ally");
			health(helper, s.owner, 1, "Tocsin saves the wearer");
			helper.assertTrue(Tocsin.edge(s.owner) != null && Tocsin.edge(s.owner).debt() == 1.5F,
				"the armor-adjusted share of 10 becomes 7.5 through HeavyHit, and Tocsin takes the excess");
			helper.assertTrue(ManaService.centi(s.owner) < mana, "HeavyHit paid its ordinary drip");
			helper.assertFalse(CombatClock.inCombat(s.owner) || CombatClock.inCombat(ally) || Bulwark.protects(s.owner, ally),
				"the mob handoff does not mark PvP and the low-health owner is disconnected");
		});
	}

	@GameTest
	public void onlyMobSourcesCanTransfer(GameTestHelper helper) {
		scene(helper, s -> {
			ServerPlayer ally = s.join(4).player();
			ServerPlayer aggressor = s.join(20).player();
			helper.assertTrue(s.start(), "window opened");
			Arrow mobArrow = new Arrow(s.level, s.mob, new ItemStack(Items.ARROW), new ItemStack(Items.BOW));
			Arrow humanArrow = new Arrow(s.level, aggressor, new ItemStack(Items.ARROW), new ItemStack(Items.BOW));
			try {
				var damage = s.level.damageSources();
				s.hit(ally, damage.arrow(mobArrow, s.mob), 2);
				s.hit(ally, damage.explosion(s.mob, s.mob), 2);
				health(helper, ally, 20, "mob arrow and mob explosion intercepted");
				health(helper, s.owner, 18, "both shares took effect");
				s.hit(ally, damage.arrow(humanArrow, aggressor), 2);
				s.hit(ally, damage.arrow(humanArrow, s.mob), 2);
				s.hit(ally, damage.explosion(aggressor, aggressor), 2);
				s.hit(ally, damage.explosion(null, null), 2);
				s.hit(ally, damage.fall(), 2);
				health(helper, ally, 10, "player, player-owned, ownerless and environmental hits are not intercepted");
				health(helper, s.owner, 18, "wearer was untouched by the rejected sources");
				helper.assertTrue(CombatClock.inCombat(aggressor), "normal PvP tracking still runs");
			} finally {
				mobArrow.discard();
				humanArrow.discard();
			}
		});
	}

	@GameTest
	public void transferredDamageUsesProjectileAndBlastProtection(GameTestHelper helper) {
		scene(helper, s -> {
			ServerPlayer ally = s.join(4).player();
			ally.getAttribute(Attributes.MAX_HEALTH).setBaseValue(100);
			ally.setHealth(100);
			s.owner.getAttribute(Attributes.MAX_HEALTH).setBaseValue(40);
			s.owner.setHealth(40);
			Arrow arrow = new Arrow(s.level, s.mob, new ItemStack(Items.ARROW), new ItemStack(Items.BOW));
			try {
				var damage = s.level.damageSources();
				var enchantments = s.level.registryAccess().lookupOrThrow(Registries.ENCHANTMENT);
				List<DamageSource> blows = List.of(damage.arrow(arrow, s.mob), damage.explosion(s.mob, s.mob));
				var protections = List.of(Enchantments.PROJECTILE_PROTECTION, Enchantments.BLAST_PROTECTION);
				for (int i = 0; i < blows.size(); i++) {
					DamageSource blow = blows.get(i);
					ItemStack helmet = new ItemStack(Items.LEATHER_HELMET);
					helmet.enchant(enchantments.getOrThrow(protections.get(i)), 4);
					s.owner.setItemSlot(EquipmentSlot.HEAD, helmet);
					CooldownService.resetAll(s.owner);
					ManaService.fill(s.owner);
					s.owner.setHealth(40);
					helper.assertTrue(s.start(), "window opened");
					ManaService.set(s.owner, 0);
					float armored = CombatRules.getDamageAfterAbsorb(s.owner, 14, blow, s.owner.getArmorValue(), 0);
					float reduced = CombatRules.getDamageAfterMagicAbsorb(armored, 8);
					helper.assertTrue(armored > 12 && reduced < 12, "this hit fits only with specialized protection");
					s.hit(ally, blow, 28);
					health(helper, ally, 100, "specialized protection made the hit eligible");
					health(helper, s.owner, 40 - reduced, "the transferred damage used the same protection");
				}
			} finally {
				arrow.discard();
			}
		});
	}

	@GameTest
	public void berserkDoesNotAmplifyTransferredDamage(GameTestHelper helper) {
		scene(helper, s -> {
			ServerPlayer ally = s.join(4).player();
			ally.getAttribute(Attributes.MAX_HEALTH).setBaseValue(100);
			ally.setHealth(100);
			s.owner.getAttribute(Attributes.MAX_HEALTH).setBaseValue(40);
			s.owner.setHealth(40);
			Arrow arrow = new Arrow(s.level, s.mob, new ItemStack(Items.ARROW), new ItemStack(Items.BOW));
			try {
				Berserk.start(s.owner);
				var damage = s.level.damageSources();
				for (DamageSource blow : List.of(damage.arrow(arrow, s.mob), damage.explosion(s.mob, s.mob), damage.mobAttack(s.mob))) {
					CooldownService.resetAll(s.owner);
					ManaService.fill(s.owner);
					s.owner.setHealth(40);
					helper.assertTrue(s.start(), "window opened");
					ManaService.set(s.owner, 0);
					s.hit(ally, blow, 24);
					health(helper, ally, 100, "the exact-cap hit still protects the ally");
					health(helper, s.owner, 28, "the whole transfer stayed within its 12-point budget");
				}
				s.hit(s.owner, damage.arrow(arrow, s.mob), 4);
				health(helper, s.owner, 22.4F, "a direct mob attack still carries the Berserk penalty");
			} finally {
				arrow.discard();
				Berserk.end(s.owner);
			}
		});
	}

	@GameTest
	public void overlapsDoNotRecurseAndTryTheNextWearerOnRefusal(GameTestHelper helper) {
		scene(helper, s -> {
			TestUtil.withTable(table -> {
				var grants = new HashMap<>(table.masters());
				grants.put(TestUtil.id("night_hag"), table.masterGrants(TestUtil.id("iron_heart")).stream()
					.filter(grant -> grant.power().equals(Bulwark.POWER)).toList());
				return new PowerTable(table.defs(), grants, table.rules(), table.revision());
			}, () -> {
				ServerPlayer second = s.join(3).player();
				ServerPlayer ally = s.join(6).player();
				s.equip(second, "night_hag", EquipmentSlot.HEAD, 2);
				helper.assertTrue(s.start() && fired(s.press(second)), "both owners opened overlapping windows");
				s.hit(ally, 4);
				health(helper, ally, 20, "overlap still cancels once");
				health(helper, s.owner, 18, "only the first owner took the blow");
				health(helper, second, 20, "no recursion to the alternate owner's link to the first");
				s.owner.getAbilities().invulnerable = true;
				s.hit(ally, 4);
				health(helper, ally, 20, "second owner succeeds after first refuses");
				health(helper, second, 18, "one fallback handoff");
			});
		});
	}

	@GameTest
	public void visualAndAudioPacketsFollowHitAndDistanceBreak(GameTestHelper helper) {
		scene(helper, s -> {
			ServerPlayer ally = s.join(4).player();
			s.connection.sent();
			helper.assertTrue(s.start(), "window opened");
			helper.assertTrue(TestUtil.Connected.only(s.connection.sent(), ClientboundLevelParticlesPacket.class).stream()
				.filter(packet -> packet.particle() instanceof DustParticleOptions).count() >= 4, "rust links run between the players");
			s.hit(ally, 2);
			var hit = s.connection.sent();
			helper.assertTrue(TestUtil.Connected.only(hit, ClientboundSoundPacket.class).stream()
				.anyMatch(packet -> packet.getSound().value().location().equals(SoundEvents.CHAIN_HIT.location())), "intercept sound");
			helper.assertTrue(TestUtil.Connected.only(hit, ClientboundLevelParticlesPacket.class).stream()
				.anyMatch(packet -> packet.particle() == ParticleTypes.CRIT), "visible sparks");
			s.move(ally, 10);
			s.advance(1);
			helper.assertTrue(Bulwark.protects(s.owner, ally), "10 blocks stays attached");
			s.move(ally, 10.1);
			s.advance(1);
			helper.assertTrue(TestUtil.Connected.only(s.connection.sent(), ClientboundSoundPacket.class).stream()
				.anyMatch(packet -> packet.getSound().value().location().equals(SoundEvents.CHAIN_BREAK.location())), "break sound");
			s.move(ally, 4);
			s.hit(ally, 2);
			health(helper, ally, 18, "the broken link does not reconnect on return");
		});
	}

	@GameTest
	public void clearsOnPlayerLeaveDeathAndWorldChange(GameTestHelper helper) {
		scene(helper, s -> {
			var left = s.join(3);
			ServerPlayer died = s.join(4).player();
			ServerPlayer traveler = s.join(5).player();
			ServerPlayer ally = s.join(6).player();
			helper.assertTrue(s.start(), "window opened");
			s.leave(left);
			helper.assertFalse(Bulwark.couldIntercept(left.player()), "a leave removed the actual incoming link");
			s.hit(died, s.level.damageSources().genericKill(), 100);
			helper.assertFalse(Bulwark.couldIntercept(died), "death removed the actual incoming link");
			ServerLevel nether = s.server.getLevel(Level.NETHER);
			helper.assertTrue(nether != null, "Nether is available");
			traveler.teleport(new TeleportTransition(nether, new Vec3(2.5, 100, 2.5), Vec3.ZERO, 0, 0, TeleportTransition.DO_NOTHING));
			helper.assertFalse(Bulwark.couldIntercept(traveler), "dimension change removed the actual incoming link");
			helper.assertTrue(Bulwark.protects(s.owner, ally), "the other ally remained attached");
			s.leave(s.connection);
			helper.assertFalse(Bulwark.couldIntercept(ally), "wearer's leave cleared the remaining incoming link");
		});
	}

	@GameTest
	public void interceptingARealExplosionAlsoCancelsItsKnockback(GameTestHelper helper) {
		scene(helper, s -> {
			ServerPlayer ally = s.join(5).player();
			helper.assertTrue(s.start(), "window opened");
			ally.setDeltaMovement(Vec3.ZERO);
			s.level.explode(s.mob, ally.getX() + 1.0, ally.getY() + 0.5, ally.getZ(), 1, Level.ExplosionInteraction.NONE);
			health(helper, ally, 20, "actual mob explosion was blocked");
			helper.assertTrue(s.owner.getHealth() < 20 && ally.getDeltaMovement().equals(Vec3.ZERO), "wearer took the share and ally received no push");
			s.owner.getAbilities().invulnerable = true;
			s.level.explode(s.mob, ally.getX() + 1.0, ally.getY() + 0.5, ally.getZ(), 1, Level.ExplosionInteraction.NONE);
			helper.assertTrue(ally.getHealth() < 20 && !ally.getDeltaMovement().equals(Vec3.ZERO),
				"the original explosion damage and knockback survive a failed interception");
		});
	}
}
