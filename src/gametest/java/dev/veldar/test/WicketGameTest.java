package dev.veldar.test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.ToLongFunction;

import org.apache.commons.io.FileUtils;

import net.minecraft.SharedConstants;
import net.minecraft.commands.arguments.EntityAnchorArgument;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ClientboundLevelParticlesPacket;
import net.minecraft.network.protocol.game.ClientboundSoundPacket;
import net.minecraft.network.protocol.game.ServerboundPlayerLoadedPacket;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.packs.PackLocationInfo;
import net.minecraft.server.packs.PackResources;
import net.minecraft.server.packs.PackType;
import net.minecraft.server.packs.PathPackResources;
import net.minecraft.server.packs.metadata.pack.PackFormat;
import net.minecraft.server.packs.repository.PackSource;
import net.minecraft.server.packs.resources.MultiPackResourceManager;
import net.minecraft.util.Mth;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.ai.goal.target.NearestAttackableTargetGoal;
import net.minecraft.world.entity.ai.memory.MemoryModuleType;
import net.minecraft.world.entity.ai.targeting.TargetingConditions;
import net.minecraft.world.entity.monster.warden.Warden;
import net.minecraft.world.entity.monster.zombie.Zombie;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraft.world.phys.Vec3;

import net.fabricmc.fabric.api.gametest.v1.GameTest;

import dev.veldar.fx.VeldarSound;
import dev.veldar.fx.Mote;
import dev.veldar.cooldown.CooldownService;
import dev.veldar.mana.ManaService;
import dev.veldar.patrol.Wicket;
import dev.veldar.power.DispatchReport;
import dev.veldar.power.LoadoutService;
import dev.veldar.power.PowerDef;
import dev.veldar.power.PowerDispatcher;
import dev.veldar.power.PowerEffects;
import dev.veldar.power.PowerKey;
import dev.veldar.power.Powers;
import dev.veldar.power.table.PowerTable;
import dev.veldar.power.table.PowerTableLoader;
import dev.veldar.power.table.PowerTableValidator;
import dev.veldar.power.table.PowerTables;
import dev.veldar.scheduler.VeldarScheduler;
import dev.veldar.sign.Sign;
import dev.veldar.sign.SignService;

public class WicketGameTest {
	private static final Identifier WICKET = TestUtil.id("wicket");
	private static final Identifier OTSVET = TestUtil.id("otsvet");
	private static final double SKY = 250.0;

	private interface Case {
		void run(Scene scene);
	}

	private static final class Scene implements AutoCloseable {
		final GameTestHelper helper;
		final MinecraftServer server;
		final ServerLevel level;
		final TestUtil.Connected owner;
		final double x;
		final double z;
		long now = 300_000;
		final List<Entity> spawned = new ArrayList<>();
		final List<TestUtil.Connected> others = new ArrayList<>();
		final ToLongFunction<MinecraftServer> wicketClock;
		final ToLongFunction<MinecraftServer> signClock;

		Scene(GameTestHelper helper) {
			this.helper = helper;
			this.server = helper.getLevel().getServer();
			this.level = helper.getLevel();
			Vec3 base = helper.absoluteVec(new Vec3(2.5, 0, 2.5));
			this.x = base.x;
			this.z = base.z;
			wicketClock = Wicket.setClock(server -> now);
			signClock = SignService.setClock(server -> now);
			Wicket.forgetAll();
			SignService.clearAll();
			owner = connect(0, 0);
			player().setItemSlot(EquipmentSlot.HEAD, TestUtil.master(helper, "night_hag", player().nameAndId(), 2));
			ChillTestUtil.credits(player(), 40);
			ManaService.fill(player());
			owner.sent();
		}

		ServerPlayer player() {
			return owner.player();
		}

		TestUtil.Connected add(double dx, double dz) {
			TestUtil.Connected connected = TestUtil.connect(helper);
			ServerPlayer player = connected.player();
			player.setGameMode(GameType.SURVIVAL);
			player.connection.handleAcceptPlayerLoad(new ServerboundPlayerLoadedPacket());
			player.snapTo(x + dx, SKY, z + dz);
			player.setOnGround(true);
			ManaService.fill(player);
			others.add(connected);
			return connected;
		}

		TestUtil.Connected connect(double dx, double dz) {
			TestUtil.Connected connected = TestUtil.connect(helper);
			ServerPlayer player = connected.player();
			player.setGameMode(GameType.SURVIVAL);
			player.connection.handleAcceptPlayerLoad(new ServerboundPlayerLoadedPacket());
			player.snapTo(x + dx, SKY, z + dz);
			player.setOnGround(true);
			return connected;
		}

		<T extends Entity> T spawn(EntityType<T> type, double dx, double dz) {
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

		DispatchReport press() {
			return PowerDispatcher.dispatch(player(), PowerKey.Z, LoadoutService.get(player()));
		}

		void ready() {
			CooldownService.resetAll(player());
			ManaService.fill(player());
		}

		void advance(int ticks) {
			for (int i = 0; i < ticks; i++) {
				now++;
				Wicket.pass(server);
			}
		}

		Sign sign(ServerPlayer player, Identifier id) {
			return SignService.signs(player).stream().filter(sign -> sign.id().equals(id)).findFirst().orElse(null);
		}

		@Override
		public void close() {
			Wicket.forgetAll();
			for (Entity entity : spawned) entity.discard();
			for (TestUtil.Connected connected : others) {
				CooldownService.resetAll(connected.player());
				ManaTestUtil.done(connected.player());
				connected.leave();
			}
			CooldownService.resetAll(player());
			ManaTestUtil.done(player());
			owner.leave();
			SignService.clearAll();
			Wicket.setClock(wicketClock);
			SignService.setClock(signClock);
		}
	}

	private static void scene(GameTestHelper helper, Case body) {
		TestUtil.withMasters(helper, () -> {
			try (Scene scene = new Scene(helper)) {
				body.run(scene);
			}
		}, "night_hag");
	}

	private static List<String> steps(DispatchReport report) {
		return report.steps().stream().map(step -> step.power().getPath() + " " + step.outcome()).toList();
	}

	private static List<String> effects(ServerPlayer player) {
		return player.getActiveEffects().stream().map(MobEffectInstance::toString).toList();
	}

	@GameTest
	public void selfPressPaysOnlyActivatorAndSetsExactStatesAndSigns(GameTestHelper helper) {
		scene(helper, s -> {
			int before = ManaService.centi(s.player());
			List<String> effects = effects(s.player());
			DispatchReport report = s.press();
			helper.assertValueEqual(steps(report), List.of("wicket FIRED"), Component.literal("Z through the real dispatcher"));
			helper.assertValueEqual(ManaService.centi(s.player()), before - 1800, Component.literal("18 Ether"));
			helper.assertValueEqual(CooldownService.remainingTicks(s.player(), WICKET), 0, Component.literal("no recast lock at stage II"));
			helper.assertTrue(Wicket.wicketActive(s.player().getUUID()) && Wicket.otsvetActive(s.player().getUUID()), "both states on self");
			helper.assertValueEqual(Wicket.wicketEnd(s.player().getUUID()), s.now + 160, Component.literal("160 ticks"));
			helper.assertValueEqual(Wicket.otsvetEnd(s.player().getUUID()), s.now + 400, Component.literal("400 ticks"));
			helper.assertValueEqual(s.sign(s.player(), WICKET), new Sign(WICKET, 160, 160, Sign.NO_NUMBER), Component.literal("wicket sign"));
			helper.assertValueEqual(s.sign(s.player(), OTSVET), new Sign(OTSVET, 400, 400, Sign.NO_NUMBER), Component.literal("otsvet sign"));
			helper.assertValueEqual(effects(s.player()), effects, Component.literal("no MobEffect"));
			s.advance(159);
			helper.assertTrue(Wicket.wicketActive(s.player().getUUID()), "alive at tick 159");
			s.advance(1);
			helper.assertFalse(Wicket.wicketActive(s.player().getUUID()), "wicket ends at tick 160");
			helper.assertTrue(Wicket.otsvetActive(s.player().getUUID()), "otsvet remains");
			helper.assertTrue(s.sign(s.player(), WICKET) == null && s.sign(s.player(), OTSVET) != null, "only the wicket sign is removed");
			s.advance(240);
			helper.assertFalse(Wicket.otsvetActive(s.player().getUUID()), "otsvet ends at tick 400");
			helper.assertTrue(s.sign(s.player(), OTSVET) == null, "otsvet sign removed");
		});
		helper.succeed();
	}

	@GameTest
	public void crosshairFriendWithinSixteenOtherwiseSelfAndFriendPaysNothing(GameTestHelper helper) {
		scene(helper, s -> {
			TestUtil.Connected friend = s.add(8, 0);
			int friendMana = ManaService.centi(friend.player());
			s.player().lookAt(EntityAnchorArgument.Anchor.EYES, friend.player().getEyePosition());
			s.press();
			helper.assertTrue(Wicket.wicketActive(friend.player().getUUID()), "friend in the crosshair");
			helper.assertFalse(Wicket.wicketActive(s.player().getUUID()), "not the activator");
			helper.assertTrue(Wicket.otsvetActive(s.player().getUUID()) && !Wicket.otsvetActive(friend.player().getUUID()), "otsvet only on activator");
			helper.assertValueEqual(ManaService.centi(friend.player()), friendMana, Component.literal("friend pays nothing"));
			helper.assertTrue(s.sign(friend.player(), WICKET) != null && s.sign(friend.player(), OTSVET) == null, "friend has only wicket");
			s.ready();
			Wicket.forgetAll();
			friend.player().snapTo(s.x + 17, SKY, s.z);
			s.player().lookAt(EntityAnchorArgument.Anchor.EYES, friend.player().getEyePosition());
			s.press();
			helper.assertTrue(Wicket.wicketActive(s.player().getUUID()), "beyond 16 falls back to self");
			helper.assertFalse(Wicket.wicketActive(friend.player().getUUID()), "distant friend untouched");
			s.ready();
			Wicket.forgetAll();
			friend.player().snapTo(s.x + 5, SKY, s.z);
			s.player().lookAt(EntityAnchorArgument.Anchor.EYES, s.player().getEyePosition().add(0, 10, 0));
			s.press();
			helper.assertTrue(Wicket.wicketActive(s.player().getUUID()), "empty crosshair falls back to self");
		});
		helper.succeed();
	}

	@GameTest
	public void repeatsWithEtherAndRefusesWithoutIt(GameTestHelper helper) {
		scene(helper, s -> {
			ManaService.set(s.player(), 0);
			DispatchReport poor = s.press();
			helper.assertValueEqual(steps(poor), List.of("wicket NO_MANA"), Component.literal("not enough Ether"));
			helper.assertValueEqual(ManaService.centi(s.player()), 0, Component.literal("nothing spent"));
			helper.assertTrue(CooldownService.ready(s.player(), WICKET) && Wicket.states() == 0, "no cooldown or states");
			s.ready();
			s.press();
			int mana = ManaService.centi(s.player());
			long wicketEnd = Wicket.wicketEnd(s.player().getUUID());
			DispatchReport repeated = s.press();
			helper.assertValueEqual(steps(repeated), List.of("wicket FIRED"), Component.literal("second press fires"));
			helper.assertValueEqual(ManaService.centi(s.player()), mana - 1800, Component.literal("the repeat costs another eighteen Ether"));
			helper.assertValueEqual(Wicket.wicketEnd(s.player().getUUID()), wicketEnd, Component.literal("the same tick gives the same deadline"));
			int low = ManaService.set(s.player(), 1799);
			helper.assertValueEqual(steps(s.press()), List.of("wicket NO_MANA"), Component.literal("third press is unaffordable"));
			helper.assertValueEqual(ManaService.centi(s.player()), low, Component.literal("refusal takes nothing"));
			helper.assertValueEqual(Wicket.states(), 2, Component.literal("no duplicates"));
		});
		helper.succeed();
	}

	@GameTest
	public void vanillaPlayerGoalHonorsDefaultWicketRange(GameTestHelper helper) {
		scene(helper, s -> {
			Zombie zombie = s.spawn(EntityTypes.ZOMBIE, 2.1, 0);
			helper.assertValueEqual(zombie.getAttributeValue(Attributes.FOLLOW_RANGE), 35.0, Component.literal("vanilla zombie follow range"));
			NearestAttackableTargetGoal<Player> goal = playerGoal(zombie);
			helper.assertTrue(selectTarget(zombie, goal) == s.player(), "zombie selects the player at 2.1 blocks without Wicket");
			s.press();
			helper.assertTrue(Wicket.wicketActive(s.player().getUUID()), "Wicket is active");
			helper.assertTrue(selectTarget(zombie, goal) == null, "Wicket: zombie with follow range 35 must not select the player at 2.1 blocks");
			zombie.snapTo(s.x + 1.9, SKY, s.z);
			helper.assertTrue(selectTarget(zombie, goal) == s.player(), "Wicket: zombie with follow range 35 selects the player at 1.9 blocks");
		});
		helper.succeed();
	}

	private static NearestAttackableTargetGoal<Player> playerGoal(Zombie zombie) {
		// Same player goal as Zombie.addBehaviourGoals, with its random polling delay disabled.
		return new NearestAttackableTargetGoal<>(zombie, Player.class, 0, true, false, null);
	}

	private static LivingEntity selectTarget(Zombie zombie, NearestAttackableTargetGoal<Player> goal) {
		zombie.setTarget(null);
		zombie.getSensing().tick();
		if (goal.canUse()) goal.start();
		return zombie.getTarget();
	}

	@GameTest
	public void vanillaPlayerGoalKeepsTheSmallRangeFloorAndZeroRangeSemantics(GameTestHelper helper) {
		scene(helper, s -> {
			Zombie zombie = s.spawn(EntityTypes.ZOMBIE, 1.9, 0);
			NearestAttackableTargetGoal<Player> goal = playerGoal(zombie);
			AttributeInstance range = zombie.getAttribute(Attributes.FOLLOW_RANGE);
			s.press();
			range.setBaseValue(Double.MIN_VALUE);
			helper.assertValueEqual(zombie.getAttributeValue(Attributes.FOLLOW_RANGE), Double.MIN_VALUE, Component.literal("tiny positive follow range"));
			helper.assertTrue(selectTarget(zombie, goal) == s.player(), "tiny positive follow range has vanilla minimum distance 2");
			zombie.snapTo(s.x + 2.1, SKY, s.z);
			helper.assertTrue(selectTarget(zombie, goal) == null, "tiny positive follow range does not select beyond 2");
			range.setBaseValue(0.0);
			helper.assertTrue(selectTarget(zombie, goal) == s.player(), "zero follow range skips the distance check even during Wicket");

			BlockPos wall = BlockPos.containing(s.x + 1, SKY + 1, s.z);
			BlockState original = s.level.getBlockState(wall);
			s.level.setBlockAndUpdate(wall, Blocks.STONE.defaultBlockState());
			try {
				helper.assertTrue(selectTarget(zombie, goal) == null, "zero follow range still checks line of sight");
				range.setBaseValue(35.0);
				zombie.snapTo(s.x + 1.9, SKY, s.z);
				helper.assertTrue(selectTarget(zombie, goal) == null, "Wicket still checks line of sight inside 2 blocks");
			} finally {
				s.level.setBlockAndUpdate(wall, original);
			}
			helper.assertTrue(selectTarget(zombie, goal) == s.player(), "removing the wall restores line of sight");
		});
		helper.succeed();
	}

	@GameTest
	public void visibilityUsesTheTargetingConditionsFormulaAndOtsvetMultiplier(GameTestHelper helper) {
		scene(helper, s -> {
			Zombie zombie = s.spawn(EntityTypes.ZOMBIE, 8, 0);
			// A fixed targeting range can differ from the observer's follow_range (as in Phantom's goal).
			TargetingConditions conditions = TargetingConditions.forCombat().range(64);
			double original = s.player().getVisibilityPercent(s.level, zombie);
			helper.assertTrue(conditions.test(s.level, zombie, s.player()), "visible at 8 before the press");
			s.press();
			helper.assertValueEqual(s.player().getVisibilityPercent(s.level, zombie), original, Component.literal("Wicket suppresses Otsvet while active"));
			helper.assertFalse(conditions.test(s.level, zombie, s.player()), "fixed range 64 does not notice beyond Wicket's range");
			zombie.snapTo(s.x + 2.1, SKY, s.z);
			helper.assertFalse(conditions.test(s.level, zombie, s.player()), "not noticed beyond 2");
			zombie.snapTo(s.x + 1.9, SKY, s.z);
			helper.assertTrue(conditions.test(s.level, zombie, s.player()), "noticed within 2");
			s.advance(160);
			helper.assertValueEqual(s.player().getVisibilityPercent(s.level, zombie), original * 1.5, Component.literal("otsvet x1.5 after wicket"));
			s.advance(240);
			helper.assertValueEqual(s.player().getVisibilityPercent(s.level, zombie), original, Component.literal("original visibility after both"));
			TestUtil.Connected observer = s.add(3, 3);
			double forPlayer = s.player().getVisibilityPercent(s.level, observer.player());
			s.ready();
			s.press();
			helper.assertValueEqual(s.player().getVisibilityPercent(s.level, observer.player()), forPlayer, Component.literal("players unchanged"));
			helper.assertFalse(observer.player().getAttributes().hasAttribute(Attributes.FOLLOW_RANGE), "player observer has no follow range");
			helper.assertTrue(TargetingConditions.forNonCombat().range(64).test(s.level, observer.player(), s.player()),
				"an observer without follow range can still see the player at the supplied range");
		});
		helper.succeed();
	}

	@GameTest
	public void pursuingMobsWithinTwentyFourLoseTargetButBossesDoNot(GameTestHelper helper) {
		scene(helper, s -> {
			Zombie near = s.spawn(EntityTypes.ZOMBIE, 8, 0);
			Zombie far = s.spawn(EntityTypes.ZOMBIE, 25, 0);
			Warden warden = s.spawn(EntityTypes.WARDEN, 6, 3);
			Mob elder = s.spawn(EntityTypes.ELDER_GUARDIAN, 5, 4);
			for (Mob mob : List.of(near, far, elder)) mob.setTarget(s.player());
			warden.getBrain().setMemory(MemoryModuleType.ATTACK_TARGET, s.player());
			helper.assertTrue(warden.getBrain().getMemory(MemoryModuleType.ATTACK_TARGET).orElseThrow() == s.player(), "Warden pursues before the press");
			s.press();
			helper.assertTrue(near.getTarget() == null, "near pursuer cleared immediately");
			helper.assertTrue(far.getTarget() == s.player(), "beyond 24 unchanged");
			helper.assertTrue(warden.getBrain().getMemory(MemoryModuleType.ATTACK_TARGET).orElseThrow() == s.player() && elder.getTarget() == s.player(),
				"Warden and boss unchanged");
		});
		helper.succeed();
	}

	@GameTest
	public void piglinAndHoglinAttackMemoryDoesNotReturn(GameTestHelper helper) {
		// Piglins can hunt hoglins. Give each mob only the player as a potential target.
		for (EntityType<? extends Mob> type : List.of(EntityTypes.PIGLIN, EntityTypes.HOGLIN)) {
			scene(helper, s -> {
				Mob mob = s.spawn(type, 8, 0);
				mob.setTarget(s.player());
				mob.getBrain().setMemory(MemoryModuleType.ATTACK_TARGET, s.player());
				s.press();
				helper.assertTrue(mob.getTarget() == null, mob.getType().toShortString() + " target cleared");
				helper.assertTrue(mob.getBrain().getMemory(MemoryModuleType.ATTACK_TARGET).isEmpty(), mob.getType().toShortString() + " brain erased");
				mob.setNoAi(false);
				for (int i = 0; i < 4; i++) mob.tick();
				helper.assertTrue(mob.getBrain().getMemory(MemoryModuleType.ATTACK_TARGET).isEmpty(), mob.getType().toShortString() + " memory not restored by AI");
				helper.assertTrue(mob.getTarget() == null, mob.getType().toShortString() + " target not restored by AI");
			});
		}
		helper.succeed();
	}

	@GameTest
	public void hittingAMobOrBeingHurtByOneEndsOnlyWicket(GameTestHelper helper) {
		scene(helper, s -> {
			Zombie zombie = s.spawn(EntityTypes.ZOMBIE, 4, 0);
			s.press();
			zombie.hurtServer(s.level, s.level.damageSources().playerAttack(s.player()), 1.0F);
			helper.assertFalse(Wicket.wicketActive(s.player().getUUID()), "hitting a mob ends wicket");
			helper.assertTrue(Wicket.otsvetActive(s.player().getUUID()), "otsvet survives");
			helper.assertTrue(s.sign(s.player(), WICKET) == null && s.sign(s.player(), OTSVET) != null, "only wicket sign removed");
			s.ready();
			s.press();
			s.player().hurtServer(s.level, s.level.damageSources().fall(), 1.0F);
			helper.assertTrue(Wicket.wicketActive(s.player().getUUID()), "non-mob damage does not end it");
			s.player().setInvulnerableTime(0);
			s.player().damageCooldownTime = 0;
			s.player().hurtServer(s.level, s.level.damageSources().mobAttack(zombie), 1.0F);
			helper.assertFalse(Wicket.wicketActive(s.player().getUUID()), "mob damage ends wicket");
			helper.assertTrue(Wicket.otsvetActive(s.player().getUUID()), "otsvet still survives");
			s.ready();
			s.press();
			Zombie killed = s.spawn(EntityTypes.ZOMBIE, -4, 0);
			killed.hurtServer(s.level, s.level.damageSources().playerAttack(s.player()), 1000.0F);
			helper.assertFalse(Wicket.wicketActive(s.player().getUUID()), "a killing blow ends wicket too");
		});
		helper.succeed();
	}

	@GameTest
	public void repeatActivationReplacesDeadlinesWithoutDuplicateStates(GameTestHelper helper) {
		scene(helper, s -> {
			s.press();
			s.advance(20);
			s.ready();
			s.press();
			helper.assertValueEqual(Wicket.states(), 2, Component.literal("one state per type on self"));
			helper.assertValueEqual(Wicket.wicketEnd(s.player().getUUID()), s.now + 160, Component.literal("wicket deadline replaced"));
			helper.assertValueEqual(Wicket.otsvetEnd(s.player().getUUID()), s.now + 400, Component.literal("otsvet deadline replaced"));
			helper.assertValueEqual(s.sign(s.player(), WICKET), new Sign(WICKET, 160, 160, Sign.NO_NUMBER), Component.literal("one refreshed wicket sign"));
			helper.assertValueEqual(s.sign(s.player(), OTSVET), new Sign(OTSVET, 400, 400, Sign.NO_NUMBER), Component.literal("one refreshed otsvet sign"));
		});
		helper.succeed();
	}

	@GameTest
	public void logoutWorldChangeAndServerStopCleanUp(GameTestHelper helper) {
		scene(helper, s -> {
			TestUtil.Connected friend = s.add(0, 0);
			friend.player().setItemSlot(EquipmentSlot.HEAD, s.player().getItemBySlot(EquipmentSlot.HEAD).copy());
			Wicket.start(friend.player());
			UUID friendId = friend.player().getUUID();
			s.others.remove(friend);
			friend.leave();
			helper.assertFalse(Wicket.wicketActive(friendId) || Wicket.otsvetActive(friendId), "logout clears both");

			s.press();
			ServerLevel nether = s.server.getLevel(Level.NETHER);
			helper.assertTrue(nether != null, "nether exists");
			try {
				s.player().teleportTo(nether, 0.5, SKY, 0.5, Set.of(), 0.0F, 0.0F, true);
				helper.assertTrue(Wicket.states() == 0, "world change clears both");
			} finally {
				s.player().teleportTo(s.level, s.x, SKY, s.z, Set.of(), 0.0F, 0.0F, true);
			}
			s.ready();
			s.press();
			Wicket.forgetAll();
			helper.assertValueEqual(Wicket.states(), 0, Component.literal("server-stop cleanup leaves no transient state"));
		});
		helper.succeed();
	}

	@GameTest
	public void deathClearsBothStatesAndSigns(GameTestHelper helper) {
		scene(helper, s -> {
			s.press();
			helper.assertValueEqual(Wicket.states(), 2, Component.literal("both states before death"));
			s.player().kill(s.level);
			helper.assertTrue(Wicket.states() == 0, "death clears both");
			helper.assertTrue(s.sign(s.player(), WICKET) == null && s.sign(s.player(), OTSVET) == null, "death removes signs");
		});
		helper.succeed();
	}

	@GameTest
	public void dustSoulParticlesCreakAndParticlePeriodAreSafeVanillaEffects(GameTestHelper helper) {
		scene(helper, s -> {
			TestUtil.Connected watcher = s.add(4, 0);
			watcher.sent();
			s.press();
			List<Object> sent = watcher.sent();
			long dust = TestUtil.Connected.only(sent, ClientboundLevelParticlesPacket.class).stream()
				.filter(packet -> packet.particle() instanceof Mote mote && mote.shape() == Mote.Shape.FEATHER).count();
			long souls = TestUtil.Connected.only(sent, ClientboundLevelParticlesPacket.class).stream()
				.filter(packet -> packet.particle().equals(Mote.SOUL)).count();
			helper.assertValueEqual(dust, 1L, Component.literal("one safe moon-dust packet"));
			helper.assertValueEqual(souls, 1L, Component.literal("one soul-fire packet"));
			List<ClientboundSoundPacket> creaks = TestUtil.Connected.only(sent, ClientboundSoundPacket.class).stream()
				.filter(packet -> packet.getSound().value() == VeldarSound.PATROL_WICKET.event()).toList();
			helper.assertValueEqual(creaks.size(), 1, Component.literal("the creak at the target"));
			watcher.sent();
			s.advance(9);
			helper.assertTrue(watcher.sent().isEmpty(), "no particles before period 10");
			s.advance(1);
			helper.assertFalse(TestUtil.Connected.only(watcher.sent(), ClientboundLevelParticlesPacket.class).isEmpty(), "particles at period 10");
		});
		helper.succeed();
	}

	@GameTest
	public void allNumbersComeFromWicketParams(GameTestHelper helper) {
		Map<String, Float> params = Map.of("kalitka.self_ticks", 40F, "otsvet.ticks", 80F, "otsvet.mult", 2.0F,
			"target_range", 4F, "lose_target_radius", 5F, "visibility_range", 2F, "particle_period", 3F);
		TestUtil.withTable(table -> TestUtil.withParams(table, "wicket", params), () -> scene(helper, s -> {
			TestUtil.Connected friend = s.add(6, 0);
			Zombie outsideLoseRadius = s.spawn(EntityTypes.ZOMBIE, 6, 0);
			outsideLoseRadius.setTarget(s.player());
			s.player().lookAt(EntityAnchorArgument.Anchor.EYES, friend.player().getEyePosition());
			double original = s.player().getVisibilityPercent(s.level, outsideLoseRadius);
			s.press();
			helper.assertTrue(Wicket.wicketActive(s.player().getUUID()), "target_range 4 falls back at 6");
			helper.assertTrue(outsideLoseRadius.getTarget() == s.player(), "lose_target_radius 5 leaves a mob at 6");
			helper.assertValueEqual(Wicket.wicketEnd(s.player().getUUID()), s.now + 40, Component.literal("kalitka.self_ticks"));
			helper.assertValueEqual(Wicket.otsvetEnd(s.player().getUUID()), s.now + 80, Component.literal("otsvet.ticks"));
			s.advance(40);
			helper.assertValueEqual(s.player().getVisibilityPercent(s.level, outsideLoseRadius), original * 2.0, Component.literal("otsvet.mult"));
			TestUtil.Connected watcher = s.add(0, 3);
			s.ready();
			s.press();
			watcher.sent();
			s.advance(3);
			helper.assertFalse(TestUtil.Connected.only(watcher.sent(), ClientboundLevelParticlesPacket.class).isEmpty(), "particle_period 3");
		}));
		helper.succeed();
	}

	@GameTest
	public void vanillaPlayerGoalHonorsSixBlocksAfterReload(GameTestHelper helper) throws IOException {
		MinecraftServer server = helper.getLevel().getServer();
		List<String> selectedPacks = List.copyOf(server.getPackRepository().getSelectedIds());
		Path pack = Files.createTempDirectory(Files.createDirectories(server.getWorldPath(LevelResource.DATAPACK_DIR)), "veldar-wicket-");
		try {
			PackFormat format = SharedConstants.getCurrentVersion().packVersion(PackType.SERVER_DATA);
			String version = "[%d,%d]".formatted(format.major(), format.minor());
			Files.writeString(pack.resolve("pack.mcmeta"),
				"{\"pack\":{\"description\":\"Wicket GameTest\",\"min_format\":%s,\"max_format\":%s}}".formatted(version, version));
			Path def = pack.resolve("data/veldar/veldar/power/wicket.json");
			Files.createDirectories(def.getParent());
			Files.writeString(def, "{\"kind\":\"active\",\"params\":{\"visibility_range\":6}}");

			server.getCommands().performPrefixedCommand(server.createCommandSourceStack(), "reload");
			helper.assertValueEqual(Powers.def(WICKET).orElseThrow().param("visibility_range", 0F), 6F,
				Component.literal("real /reload publishes visibility_range 6"));
			scene(helper, s -> {
				Zombie zombie = s.spawn(EntityTypes.ZOMBIE, 6.1, 0);
				NearestAttackableTargetGoal<Player> goal = playerGoal(zombie);
				s.press();
				helper.assertTrue(Wicket.wicketActive(s.player().getUUID()), "reloaded Wicket is active");
				helper.assertTrue(selectTarget(zombie, goal) == null, "reloaded Wicket: follow range 35 does not select beyond 6");
				zombie.snapTo(s.x + 5.9, SKY, s.z);
				helper.assertTrue(selectTarget(zombie, goal) == s.player(), "reloaded Wicket: follow range 35 selects within 6");

				// The same goal must read the effective value again after the modifier is applied.
				zombie.getAttribute(Attributes.FOLLOW_RANGE).addTransientModifier(
					new AttributeModifier(TestUtil.id("wicket_test_follow_range"), -25, AttributeModifier.Operation.ADD_VALUE));
				helper.assertValueEqual(zombie.getAttributeValue(Attributes.FOLLOW_RANGE), 10.0, Component.literal("effective follow range"));
				helper.assertTrue(selectTarget(zombie, goal) == s.player(), "reloaded Wicket: modified follow range 10 selects at 5.9");
				zombie.snapTo(s.x + 6.1, SKY, s.z);
				helper.assertTrue(selectTarget(zombie, goal) == null, "reloaded Wicket: modified follow range 10 does not select at 6.1");
			});
		} finally {
			FileUtils.deleteDirectory(pack.toFile());
			server.getPackRepository().reload();
			server.reloadResources(selectedPacks).join();
		}
		helper.succeed();
	}

	@GameTest
	public void validAndInvalidReloadKeepTheRestOfTheOldTable(GameTestHelper helper) {
		PowerTable saved = PowerTables.server();
		try {
			String valid = "{\"kind\":\"active\",\"params\":{\"kalitka.self_ticks\":20,\"otsvet.ticks\":60,\"otsvet.mult\":1.25,"
				+ "\"target_range\":8,\"lose_target_radius\":12,\"visibility_range\":6,\"particle_period\":4}}";
			PowerTableValidator.Result changed = reloadWithPack(helper, "wicket_valid",
				Map.of("veldar/veldar/power/wicket.json", valid));
			helper.assertValueEqual(changed.errors(), 0, Component.literal("valid reload: " + changed.problems()));
			helper.assertValueEqual(changed.table().def(WICKET).orElseThrow().param("otsvet.mult", 0.0F), 1.25F, Component.literal("new params published"));
			scene(helper, s -> {
				Zombie zombie = s.spawn(EntityTypes.ZOMBIE, 5.9, 0);
				NearestAttackableTargetGoal<Player> goal = playerGoal(zombie);
				s.press();
				helper.assertTrue(selectTarget(zombie, goal) == s.player(), "noticed within reloaded visibility_range 6");
				zombie.snapTo(s.x + 6.1, SKY, s.z);
				helper.assertTrue(selectTarget(zombie, goal) == null, "not noticed beyond reloaded visibility_range 6");
			});
			for (Map.Entry<Identifier, PowerDef> entry : saved.defs().entrySet()) {
				if (!entry.getKey().equals(WICKET)) helper.assertValueEqual(changed.table().def(entry.getKey()).orElseThrow(), entry.getValue(),
					Component.literal("unchanged " + entry.getKey()));
			}
			PowerTableValidator.Result broken = reloadWithPack(helper, "wicket_invalid",
				Map.of("veldar/veldar/power/wicket.json", "{\"kind\":\"active\",\"params\":{\"otsvet.mult\":\"wide\"}}"));
			helper.assertTrue(broken.errors() > 0, "invalid reload is reported");
			helper.assertTrue(broken.table().def(WICKET).isEmpty(), "invalid wicket definition is not published");
			for (Map.Entry<Identifier, PowerDef> entry : saved.defs().entrySet()) {
				if (!entry.getKey().equals(WICKET)) helper.assertValueEqual(broken.table().def(entry.getKey()).orElseThrow(), entry.getValue(),
					Component.literal("invalid reload leaves " + entry.getKey()));
			}
		} finally {
			PowerTables.restore(saved);
			PowerEffects.reconcile(saved);
			LoadoutService.invalidateAll();
		}
		helper.assertValueEqual(PowerTables.server().defs(), saved.defs(), Component.literal("old table restored"));
		helper.succeed();
	}

	@GameTest
	public void shippedWicketParamsAndRealEffectArePublished(GameTestHelper helper) {
		PowerDef def = Powers.def(WICKET).orElseThrow();
		helper.assertValueEqual(def.params(), Map.of("kalitka.self_ticks", 160F, "otsvet.ticks", 400F, "otsvet.mult", 1.5F,
			"target_range", 16F, "lose_target_radius", 24F, "visibility_range", 2F, "particle_period", 10F), Component.literal("wicket.json params"));
		helper.assertTrue(PowerEffects.hasCodeEffect(WICKET), "not a stub");
		helper.assertTrue(VeldarScheduler.names().contains("wicket"), "the wicket scheduler is registered");
		helper.succeed();
	}

	private static PowerTableValidator.Result reloadWithPack(GameTestHelper helper, String name, Map<String, String> files) {
		MinecraftServer server = helper.getLevel().getServer();
		Path root = Path.of("veldar-test-packs", name);
		try {
			for (Map.Entry<String, String> file : files.entrySet()) {
				Path path = root.resolve("data").resolve(file.getKey());
				Files.createDirectories(path.getParent());
				Files.writeString(path, file.getValue(), StandardCharsets.UTF_8);
			}
		} catch (java.io.IOException e) {
			throw new IllegalStateException(e);
		}
		PackResources pack = new PathPackResources(new PackLocationInfo("veldar_test", Component.literal("test"), PackSource.BUILT_IN, Optional.empty()), root);
		List<PackResources> packs = new ArrayList<>(server.getResourceManager().listPacks().toList());
		packs.add(pack);
		MultiPackResourceManager manager = new MultiPackResourceManager(PackType.SERVER_DATA, packs);
		return PowerTableLoader.reloadFrom(manager, server.registryAccess());
	}
}
