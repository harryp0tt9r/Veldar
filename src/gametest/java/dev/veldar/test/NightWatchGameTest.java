package dev.veldar.test;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import com.mojang.datafixers.util.Either;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Holder;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ClientboundSystemChatPacket;
import net.minecraft.network.protocol.game.ServerboundPlayerLoadedPacket;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.clock.ServerClockManager;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.minecraft.util.Unit;
import net.minecraft.world.attribute.BedRule;
import net.minecraft.world.clock.WorldClock;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.monster.zombie.Zombie;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.AbstractBedBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BedPart;
import net.minecraft.world.phys.Vec3;

import net.fabricmc.fabric.api.entity.event.v1.EntitySleepEvents;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.fabricmc.fabric.api.util.EventResult;

import dev.veldar.mana.ManaSleep;
import dev.veldar.master.MasterService;
import dev.veldar.patrol.NightWatch;
import dev.veldar.scheduler.VeldarScheduler;

/**
 * Право караула (0.2.12, docs/powers/night_hag.md «Приписка без кнопки», docs/dev/powers/night_hag.md): where vanilla refuses a
 * sleep for monsters near the bed, an awake player in the genuine helmet within 24 blocks of the sleeper lets him lie down, and the
 * sleeper reads «Ночница в карауле: спите»; without such a guard, in the Nether and the End, with a sleeping, spectating, dead or
 * foreign guard, with the sleeper as his own guard, and with the helmet in the hand, vanilla's refusal stands. A blow wakes the
 * sleeper whoever allowed him (vanilla's own rule, checked). The scene is a real bed at the height of 250 blocks in the night, a real
 * survival sleeper of the player list, a zombie within 8 blocks; the guards are real players of the list too. The game's time of day
 * is put back at the end.
 */
public class NightWatchGameTest {
	private static final double SKY = 250.0;
	private static final String SLEEP_LINE = "[Наследие] Ночница в карауле: спите";

	private static final class Scene implements AutoCloseable {
		final GameTestHelper helper;
		final MinecraftServer server;
		final ServerLevel level;
		final double x;
		final double z;
		final BlockPos head;
		final BlockPos foot;
		final TestUtil.Connected sleeper;
		final ItemStack helmet;
		private final Holder<WorldClock> clock;
		private final long savedTime;
		private final List<Entity> spawned = new ArrayList<>();
		private final List<TestUtil.Connected> guards = new ArrayList<>();

		Scene(GameTestHelper helper) {
			this.helper = helper;
			this.server = helper.getLevel().getServer();
			this.level = helper.getLevel();
			Vec3 base = helper.absoluteVec(new Vec3(2.5, 0, 2.5));
			x = base.x;
			z = base.z;
			clock = level.dimensionType().defaultClock().orElseThrow();
			ServerClockManager clocks = server.clockManager();
			savedTime = clocks.getInstance(clock).totalTicks();
			// The night, for the length of the test; the game's own time is put back in close
			clocks.setTotalTicks(clock, 18_000);
			level.updateSkyBrightness();
			helper.assertTrue(level.isDarkOutside(), "night");
			head = BlockPos.containing(x, SKY, z);
			foot = head.south();
			level.getChunk(head.getX() >> 4, head.getZ() >> 4);
			BlockState bed = Blocks.BED.red().defaultBlockState().setValue(AbstractBedBlock.FACING, Direction.NORTH);
			level.setBlock(foot, bed.setValue(AbstractBedBlock.PART, BedPart.FOOT), Block.UPDATE_CLIENTS);
			level.setBlock(head, bed.setValue(AbstractBedBlock.PART, BedPart.HEAD), Block.UPDATE_CLIENTS);
			sleeper = connect(x, z + 2.5);
			sleeper.sent();
			helmet = TestUtil.master(helper, "night_hag", TestUtil.player(), 1);
		}

		TestUtil.Connected connect(double px, double pz) {
			TestUtil.Connected c = TestUtil.connect(helper);
			ServerPlayer p = c.player();
			p.setGameMode(GameType.SURVIVAL);
			p.connection.handleAcceptPlayerLoad(new ServerboundPlayerLoadedPacket());
			p.snapTo(px, SKY, pz);
			p.setOnGround(true);
			return c;
		}

		ServerPlayer player() {
			return sleeper.player();
		}

		/** A zombie at this offset from the bed, standing still: vanilla's monster check finds it. */
		Zombie zombie(double dx, double dz) {
			Zombie zombie = EntityTypes.ZOMBIE.create(level, EntitySpawnReason.COMMAND);
			zombie.snapTo(x + dx, SKY, z + dz);
			zombie.setNoAi(true);
			zombie.setPersistenceRequired();
			level.addFreshEntity(zombie);
			// The chunk may be one getChunk has only just made: let its entity sections open before anything searches for the mob
			EntityAccess.await(helper, level, zombie);
			spawned.add(zombie);
			return zombie;
		}

		/**
		 * A player in the genuine stage-1 helmet this far from the sleeper along x, in survival, awake. The registry holds one instance
		 * of the helmet, issued to a keeper who is not online; every guard wears a copy of it and is let in by the keeper.
		 */
		TestUtil.Connected guard(double distance) {
			TestUtil.Connected g = connect(player().getX() + distance, player().getZ());
			MasterService.allow(server, TestUtil.id("night_hag"), g.player().nameAndId());
			g.player().setItemSlot(EquipmentSlot.HEAD, helmet.copy());
			guards.add(g);
			return g;
		}

		/** The same helmet on a player the keeper did not let in: it does not answer to its wearer. */
		TestUtil.Connected stranger(double distance) {
			TestUtil.Connected g = connect(player().getX() + distance, player().getZ());
			g.player().setItemSlot(EquipmentSlot.HEAD, helmet.copy());
			guards.add(g);
			return g;
		}

		/** The sleeper tries the bed the way a right click does: the head part, the rule of the bed. */
		Either<Player.BedSleepingProblem, Unit> sleep() {
			// Where he stood: a night in the bed moves him, and the guards are placed from this spot
			player().snapTo(x, SKY, z + 2.5);
			BlockState state = level.getBlockState(head);
			BedRule rule = ((AbstractBedBlock) state.getBlock()).getBedRule(level, head);
			return player().startSleepInBed((AbstractBedBlock) state.getBlock(), state, rule, head);
		}

		/** The sleeper wakes, if he sleeps. */
		void wake() {
			if (player().isSleeping()) player().stopSleeping();
		}

		// Every action bar line the sleeper was sent since the last call, oldest first (vanilla adds its own, «1/2 players sleeping»)
		List<String> allOverlays() {
			return TestUtil.Connected.only(sleeper.sent(), ClientboundSystemChatPacket.class).stream().filter(ClientboundSystemChatPacket::overlay)
				.map(packet -> packet.content().getString()).toList();
		}

		// The lines about the watch he was sent by the end of the tick (the guard's word comes then, after vanilla's status line)
		List<String> overlays() {
			NightWatch.passOf(server, player().getUUID());
			return allOverlays().stream().filter(line -> line.contains("караул")).toList();
		}

		@Override
		public void close() {
			wake();
			for (TestUtil.Connected g : guards) {
				if (g.player().isSleeping()) g.player().stopSleeping();
				ManaTestUtil.done(g.player());
				g.leave();
			}
			for (Entity entity : spawned) entity.discard();
			level.setBlock(head, Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
			level.setBlock(foot, Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
			ManaSleep.forget(player().getUUID());
			NightWatch.forget(player().getUUID());
			ManaTestUtil.done(player());
			sleeper.leave();
			server.clockManager().setTotalTicks(clock, savedTime);
			level.updateSkyBrightness();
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

	private static boolean refused(Either<Player.BedSleepingProblem, Unit> result) {
		return result.left().isPresent();
	}

	// ----- Vanilla, and the guard

	/** Without a guard vanilla's refusal stands: a zombie within 8 blocks, «not safe», and no line. Out of its reach the bed is free. */
	@GameTest
	public void withoutAGuardVanillaRefuses(GameTestHelper helper) {
		scene(helper, s -> {
			Zombie z = s.zombie(5, 0);
			Either<Player.BedSleepingProblem, Unit> result = s.sleep();
			helper.assertTrue(refused(result) && result.left().get() == Player.BedSleepingProblem.NOT_SAFE, "the monsters near refuse the sleep: " + result);
			helper.assertFalse(s.player().isSleeping(), "he is not asleep");
			helper.assertTrue(s.overlays().isEmpty(), "and no line about a guard");
			// 8 blocks horizontally and 5 vertically are vanilla's box: a zombie outside it does not refuse
			z.snapTo(s.x + 9, SKY, s.z);
			helper.assertFalse(refused(s.sleep()), "a zombie 9 blocks off: the bed is free");
			s.wake();
		});
		helper.succeed();
	}

	/**
	 * An awake player in the genuine helmet within 24 blocks lets the sleeper lie down where vanilla refuses; the sleeper reads
	 * «Ночница в карауле: спите» once. Exactly 24 blocks is in, 24.1 is out.
	 */
	@GameTest
	public void aGuardLetsAFriendSleep(GameTestHelper helper) {
		scene(helper, s -> {
			s.zombie(5, 0);
			TestUtil.Connected guard = s.guard(10);
			helper.assertFalse(refused(s.sleep()), "the guard at 10 blocks allows it");
			helper.assertTrue(s.player().isSleeping(), "he sleeps");
			// The event only remembers him: vanilla announces the sleep status on the action bar after the event and would cover a line sent from it
			List<String> atTheBed = s.allOverlays();
			helper.assertFalse(atTheBed.isEmpty(), "vanilla has already announced the sleep status");
			helper.assertFalse(atTheBed.stream().anyMatch(line -> line.contains("караул")), "nothing is said from inside the event: " + atTheBed);
			helper.assertTrue(NightWatch.waiting(s.player().getUUID()), "he waits for the end of the tick");
			NightWatch.passOf(s.server, s.player().getUUID());
			helper.assertFalse(NightWatch.waiting(s.player().getUUID()), "and does not wait after it");
			helper.assertValueEqual(s.allOverlays(), List.of(SLEEP_LINE), Component.literal("at the end of the tick he reads the line, once, after vanilla's"));
			NightWatch.passOf(s.server, s.player().getUUID());
			helper.assertTrue(s.allOverlays().isEmpty(), "and it is not said again");
			s.wake();
			guard.player().snapTo(s.x + 24.0, SKY, s.z + 2.5);
			helper.assertFalse(refused(s.sleep()), "a guard at 24 blocks");
			s.wake();
			s.overlays();
			guard.player().snapTo(s.x + 24.1, SKY, s.z + 2.5);
			helper.assertTrue(refused(s.sleep()), "a guard at 24.1 blocks does not");
			helper.assertTrue(s.overlays().isEmpty(), "and the sleeper is told nothing");
			// Not for a bed that vanilla allows anyway: nothing is said
			guard.player().snapTo(s.x + 5, SKY, s.z + 2.5);
			s.level.getEntitiesOfClass(Zombie.class, s.player().getBoundingBox().inflate(30)).forEach(Entity::discard);
			helper.assertFalse(refused(s.sleep()), "no monster near: the bed is free");
			helper.assertTrue(s.overlays().isEmpty(), "and the guard is not mentioned when none was needed");
			s.wake();
		});
		helper.succeed();
	}

	/**
	 * The line is for a sleeper who lies in the bed and still has a guard at the end of the tick: one who got up, or whose guard took
	 * the helmet off or left between the event and the end of the tick, is told nothing; a sleep that failed after the event for
	 * another reason is not told either.
	 */
	@GameTest
	public void theLineNeedsASleeperAndAGuardAtTheEndOfTheTick(GameTestHelper helper) {
		scene(helper, s -> {
			s.zombie(5, 0);
			TestUtil.Connected guard = s.guard(8);
			// Allowed, then up again before the tick is over
			helper.assertFalse(refused(s.sleep()), "allowed");
			s.allOverlays();
			s.wake();
			NightWatch.passOf(s.server, s.player().getUUID());
			helper.assertTrue(s.allOverlays().stream().noneMatch(line -> line.contains("караул")), "not asleep any more: no line");
			// Allowed, then the guard takes the helmet off
			helper.assertFalse(refused(s.sleep()), "allowed again");
			s.allOverlays();
			ItemStack helmet = guard.player().getItemBySlot(EquipmentSlot.HEAD).copy();
			guard.player().setItemSlot(EquipmentSlot.HEAD, ItemStack.EMPTY);
			NightWatch.passOf(s.server, s.player().getUUID());
			helper.assertTrue(s.allOverlays().stream().noneMatch(line -> line.contains("караул")), "no guard any more: no line");
			s.wake();
			// With the guard back the same sleep is told once
			guard.player().setItemSlot(EquipmentSlot.HEAD, helmet);
			helper.assertFalse(refused(s.sleep()), "allowed once more");
			s.allOverlays();
			NightWatch.passOf(s.server, s.player().getUUID());
			helper.assertValueEqual(s.allOverlays(), List.of(SLEEP_LINE), Component.literal("told"));
			s.wake();
			// The event alone, with nobody in the bed: remembered, and forgotten at the end of the tick without a word
			helper.assertValueEqual(EntitySleepEvents.ALLOW_NEARBY_MONSTERS.invoker().allowNearbyMonsters(s.player(), s.head, false), EventResult.ALLOW,
				Component.literal("the event allows"));
			NightWatch.passOf(s.server, s.player().getUUID());
			helper.assertTrue(s.allOverlays().stream().noneMatch(line -> line.contains("караул")), "but he is not in the bed: no line");
		});
		helper.succeed();
	}

	/**
	 * The task that tells the sleeper is registered with the scheduler: without it the line is never sent. (A test that sleeps in one
	 * tick and reads the line in the next would hold players and the helmet's registry entry across a tick boundary, where the other
	 * tests' steps, which are all synchronous, could meet them; the pass is driven by hand in the others. Run once by hand with the real
	 * scheduler for 0.2.12: the line arrived at the end of the tick, after vanilla's status line.)
	 */
	@GameTest
	public void theEndOfTickTaskIsRegistered(GameTestHelper helper) {
		helper.assertTrue(VeldarScheduler.names().contains(NightWatch.TASK), "the scheduler runs " + NightWatch.TASK + ": " + VeldarScheduler.names());
		helper.succeed();
	}

	/** A guard who sleeps, a spectator and a dead one keep no watch; a creative player in the helmet does. */
	@GameTest
	public void onlyAnAwakeGuardKeepsWatch(GameTestHelper helper) {
		scene(helper, s -> {
			s.zombie(5, 0);
			TestUtil.Connected guard = s.guard(8);
			ServerPlayer g = guard.player();
			g.setGameMode(GameType.SPECTATOR);
			helper.assertTrue(refused(s.sleep()), "a spectator keeps no watch");
			g.setGameMode(GameType.CREATIVE);
			helper.assertFalse(refused(s.sleep()), "a creative guard does");
			s.wake();
			g.setGameMode(GameType.SURVIVAL);
			// He lies down himself, on a bed block of his own
			BlockPos other = BlockPos.containing(g.getX(), SKY, g.getZ() + 6);
			s.level.getChunk(other.getX() >> 4, other.getZ() >> 4);
			s.level.setBlock(other, Blocks.BED.red().defaultBlockState().setValue(AbstractBedBlock.FACING, Direction.NORTH).setValue(AbstractBedBlock.PART, BedPart.HEAD),
				Block.UPDATE_CLIENTS);
			try {
				helper.assertTrue(g.startSleeping(other), "the guard lies down");
				helper.assertTrue(g.isSleeping(), "asleep");
				helper.assertTrue(refused(s.sleep()), "a sleeping guard keeps no watch");
				g.stopSleeping();
			} finally {
				s.level.setBlock(other, Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
			}
			helper.assertFalse(refused(s.sleep()), "awake again, he does");
			s.wake();
			// Dead, with the helmet still on him (keepInventory): only that he is dead takes the watch from him
			boolean keep = s.server.getGameRules().get(GameRules.KEEP_INVENTORY);
			s.server.getGameRules().set(GameRules.KEEP_INVENTORY, true, s.server);
			try {
				g.kill(s.level);
				helper.assertFalse(g.isAlive(), "dead");
				helper.assertTrue(g.getItemBySlot(EquipmentSlot.HEAD).is(s.helmet.getItem()), "with the helmet on");
				helper.assertTrue(refused(s.sleep()), "a dead guard keeps no watch");
			} finally {
				s.server.getGameRules().set(GameRules.KEEP_INVENTORY, keep, s.server);
			}
		});
		helper.succeed();
	}

	/**
	 * The helmet must be the genuine one, worn, and answering to its wearer: the helmet of another owner, a helmet held in the hand, a
	 * plain helmet and no helmet leave vanilla's refusal.
	 */
	@GameTest
	public void onlyTheGenuineHelmetWorn(GameTestHelper helper) {
		scene(helper, s -> {
			s.zombie(5, 0);
			TestUtil.Connected guard = s.guard(6);
			ServerPlayer g = guard.player();
			ItemStack helmet = g.getItemBySlot(EquipmentSlot.HEAD).copy();
			helper.assertFalse(refused(s.sleep()), "the genuine helmet worn");
			s.wake();
			// Held in the hand, not worn
			g.setItemSlot(EquipmentSlot.HEAD, ItemStack.EMPTY);
			g.setItemSlot(EquipmentSlot.MAINHAND, helmet.copy());
			helper.assertTrue(refused(s.sleep()), "a helmet in the hand");
			g.setItemSlot(EquipmentSlot.MAINHAND, ItemStack.EMPTY);
			// A blank, a plain one, none
			g.setItemSlot(EquipmentSlot.HEAD, new ItemStack(TestUtil.def("night_hag").item()));
			helper.assertTrue(refused(s.sleep()), "a blank master helmet");
			g.setItemSlot(EquipmentSlot.HEAD, new ItemStack(net.minecraft.world.item.Items.IRON_HELMET));
			helper.assertTrue(refused(s.sleep()), "a plain helmet");
			g.setItemSlot(EquipmentSlot.HEAD, ItemStack.EMPTY);
			helper.assertTrue(refused(s.sleep()), "no helmet");
			// The same helmet on a player the keeper did not let in: the wearer is a stranger to it
			s.stranger(7);
			helper.assertTrue(refused(s.sleep()), "a helmet that does not answer to its wearer keeps no watch");
			// Back to the one who is let in
			g.setItemSlot(EquipmentSlot.HEAD, helmet.copy());
			helper.assertFalse(refused(s.sleep()), "the guard again");
			s.wake();
		});
		helper.succeed();
	}

	/** The guard cannot be his own guard: the one helmet in the world, on the sleeper's own head, allows nothing. */
	@GameTest
	public void noOneGuardsHimself(GameTestHelper helper) {
		scene(helper, s -> {
			s.zombie(5, 0);
			MasterService.allow(s.server, TestUtil.id("night_hag"), s.player().nameAndId());
			s.player().setItemSlot(EquipmentSlot.HEAD, s.helmet.copy());
			helper.assertTrue(refused(s.sleep()), "the sleeper in the helmet is no guard for himself");
			helper.assertTrue(s.overlays().isEmpty(), "and is told nothing");
			// With another in the helmet, both are guards of each other
			TestUtil.Connected guard = s.guard(4);
			helper.assertFalse(refused(s.sleep()), "another guard allows it");
			s.wake();
			guard.player().setItemSlot(EquipmentSlot.HEAD, ItemStack.EMPTY);
			helper.assertTrue(refused(s.sleep()), "he is alone again");
		});
		helper.succeed();
	}

	/**
	 * The Право караула is for the Overworld alone: the sleeper and the guard are real players of the list and stand in the Nether and
	 * then in the End, within 24 blocks of each other, the guard in the genuine helmet; no guard is found and the event answers PASS, so
	 * vanilla's verdict stands. In the Overworld the same two players give ALLOW over a refusal and PASS when vanilla found no monster.
	 */
	@GameTest
	public void theOverworldOnly(GameTestHelper helper) {
		scene(helper, s -> {
			ServerLevel nether = s.server.getLevel(Level.NETHER);
			ServerLevel end = s.server.getLevel(Level.END);
			helper.assertTrue(nether != null && end != null, "the other worlds are there");
			TestUtil.Connected guard = s.guard(5);
			BlockPos bed = s.head;
			helper.assertTrue(NightWatch.guard(s.player()) != null, "the Overworld: the guard is found");
			helper.assertValueEqual(EntitySleepEvents.ALLOW_NEARBY_MONSTERS.invoker().allowNearbyMonsters(s.player(), bed, false), EventResult.ALLOW,
				Component.literal("the Overworld: a refusal turned into permission"));
			helper.assertValueEqual(EntitySleepEvents.ALLOW_NEARBY_MONSTERS.invoker().allowNearbyMonsters(s.player(), bed, true), EventResult.PASS,
				Component.literal("the Overworld: nothing to allow when vanilla found no monster"));
			NightWatch.forget(s.player().getUUID());
			s.overlays();
			for (ServerLevel other : List.of(nether, end)) {
				String name = other.dimension().identifier().toString();
				try {
					s.player().teleportTo(other, 0.5, SKY, 0.5, Set.of(), 0F, 0F, true);
					guard.player().teleportTo(other, 3.5, SKY, 0.5, Set.of(), 0F, 0F, true);
					helper.assertTrue(s.player().level() == other && guard.player().level() == other, "both in " + name);
					helper.assertTrue(other.players().contains(guard.player()), name + ": the guard is a player of that world");
					helper.assertTrue(guard.player().isAlive() && !guard.player().isSleeping() && guard.player().distanceTo(s.player()) < 24.0F, name + ": awake and near");
					helper.assertTrue(guard.player().getItemBySlot(EquipmentSlot.HEAD).is(s.helmet.getItem()), name + ": in the helmet");
					helper.assertTrue(NightWatch.guard(s.player()) == null, name + ": no guard keeps the watch");
					helper.assertValueEqual(EntitySleepEvents.ALLOW_NEARBY_MONSTERS.invoker().allowNearbyMonsters(s.player(), BlockPos.ZERO, false), EventResult.PASS,
						Component.literal(name + ": vanilla's verdict stands"));
					NightWatch.passOf(s.server, s.player().getUUID());
					helper.assertTrue(s.allOverlays().stream().noneMatch(line -> line.contains("караул")), name + ": and he is told nothing");
				} finally {
					s.player().teleportTo(s.level, s.x, SKY, s.z + 2.5, Set.of(), 0F, 0F, true);
					guard.player().teleportTo(s.level, s.x + 5, SKY, s.z + 2.5, Set.of(), 0F, 0F, true);
				}
			}
			helper.assertTrue(s.player().level() == s.level && guard.player().level() == s.level, "back in the Overworld");
			helper.assertTrue(NightWatch.guard(s.player()) != null, "where the guard keeps the watch again");
		});
		helper.succeed();
	}

	/** A creative sleeper meets no monster check at all in vanilla, so the guard has nothing to do: no refusal, no line. */
	@GameTest
	public void creativeIsNeverRefused(GameTestHelper helper) {
		scene(helper, s -> {
			s.zombie(5, 0);
			s.player().setGameMode(GameType.CREATIVE);
			helper.assertFalse(refused(s.sleep()), "vanilla does not look for monsters near a creative player");
			helper.assertTrue(s.overlays().isEmpty(), "and no guard is mentioned");
			s.wake();
		});
		helper.succeed();
	}

	// ----- Woken by a blow

	/**
	 * A sleeper the guard allowed, hit by the zombie that stands near, wakes up: vanilla's LivingEntity.hurtServer stops the sleep of
	 * anything it hurts, so the guard's permission adds nothing to it.
	 */
	@GameTest
	public void aBlowWakesTheSleeper(GameTestHelper helper) {
		scene(helper, s -> {
			Zombie z = s.zombie(2, 0);
			s.guard(8);
			helper.assertFalse(refused(s.sleep()), "allowed by the guard");
			helper.assertTrue(s.player().isSleeping(), "asleep");
			float before = s.player().getHealth();
			helper.assertTrue(z.doHurtTarget(s.level, s.player()), "the zombie hits");
			helper.assertTrue(s.player().getHealth() < before, "and hurts");
			helper.assertFalse(s.player().isSleeping(), "a sleeper that is hit wakes up");
			// Any hurt does it, also one of a source that is not a mob
			helper.assertFalse(refused(s.sleep()), "lies down again");
			s.player().hurtServer(s.level, s.level.damageSources().generic(), 1.0F);
			helper.assertFalse(s.player().isSleeping(), "and wakes at any damage");
		});
		helper.succeed();
	}
}
