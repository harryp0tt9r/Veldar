package dev.veldar.test;

import java.util.ArrayList;
import java.util.List;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ClientboundSoundPacket;
import net.minecraft.network.protocol.game.ServerboundPlayerLoadedPacket;
import net.minecraft.network.protocol.game.ClientboundSystemChatPacket;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.animal.chicken.Chicken;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.level.block.piston.PistonBaseBlock;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.monster.zombie.Zombie;
import net.minecraft.world.entity.projectile.arrow.Arrow;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;

import net.fabricmc.fabric.api.entity.FakePlayer;
import net.fabricmc.fabric.api.event.player.AttackEntityCallback;
import net.fabricmc.fabric.api.gametest.v1.GameTest;

import dev.veldar.artifact.ArtifactMemory;
import dev.veldar.artifact.Artifacts;
import dev.veldar.block.BlockBreaker;
import dev.veldar.block.PlacedBlocks;
import dev.veldar.data.ManaGrowth;
import dev.veldar.data.VeldarAttachments;
import dev.veldar.item.VeldarComponents;
import dev.veldar.mana.DripService;
import dev.veldar.mana.ManaRules;
import dev.veldar.mana.ManaService;
import dev.veldar.memory.MemoryCounter;
import dev.veldar.memory.MemoryHooks;

/**
 * The game events that make the masters remember (0.2.14, MemoryHooks): a source per master, the refusals (stranger, unissued,
 * creative, a placed block), the buffer (nothing is written at the event, a write is due after 30 seconds, on a slot change and
 * on leaving, and waits while the player digs, draws or broke a block just now), and the tier that grows the Ether's reserve.
 */
public class MemoryHooksGameTest {
	private static ItemStack hand(FakePlayer p, ItemStack stack) {
		p.setItemSlot(EquipmentSlot.MAINHAND, stack);
		return stack;
	}

	private static int count(ItemStack stack, String counter) {
		return Artifacts.memory(stack).get(counter);
	}

	// What a test leaves behind: the buffer, the placed blocks, the player's Ether and inventory
	private static void done(ServerPlayer p) {
		MemoryHooks.release(p.getUUID());
		PlacedBlocks.release(p.getUUID());
		ManaTestUtil.done(p);
	}

	// A joined player takes no damage until its client reports the world loaded
	private static ServerPlayer loaded(TestUtil.Connected c) {
		ServerPlayer p = c.player();
		p.setGameMode(GameType.SURVIVAL);
		p.connection.handleAcceptPlayerLoad(new ServerboundPlayerLoadedPacket());
		return p;
	}

	private static void hurt(ServerPlayer p, DamageSource source, float amount) {
		p.setInvulnerableTime(0);
		p.damageCooldownTime = 0;
		p.hurtServer(p.level(), source, amount);
	}

	// Counts for the pickaxe in hand and writes at once, as a flush does
	private static void rise(ServerPlayer p, int amount) {
		MemoryHooks.note(p, "great_serpent", amount);
		MemoryHooks.flush(p, true);
	}

	// One second of a player who is playing: the view turns by 10 degrees (a minute of an AFK player is no minute)
	private static void playSecond(ServerPlayer p) {
		p.setYRot(p.getYRot() + 10.0F);
		MemoryHooks.second(p);
	}

	private static BlockPos at(GameTestHelper helper, int x, int y, int z) {
		return helper.absolutePos(new BlockPos(x, y, z));
	}

	// Железное Сердце: a hit of another entity counts, once; fall, cactus, his own arrow and a hit that deals nothing do not
	@GameTest
	public void chestCountsHitsOfOthers(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			TestUtil.Connected c = TestUtil.connect(helper);
			ServerPlayer p = loaded(c);
			Zombie zombie = helper.spawnWithNoFreeWill(EntityTypes.ZOMBIE, new BlockPos(4, 1, 4));
			try {
				ItemStack chest = TestUtil.master(helper, "iron_heart", p.nameAndId(), 1);
				p.setItemSlot(EquipmentSlot.CHEST, chest);
				ServerLevel level = helper.getLevel();
				hurt(p, level.damageSources().mobAttack(zombie), 1.0F);
				helper.assertValueEqual(MemoryHooks.pending(p, MemoryCounter.HITS_TAKEN), 1, Component.literal("a zombie's hit"));
				hurt(p, level.damageSources().mobAttack(zombie), 1.0F);
				helper.assertValueEqual(MemoryHooks.pending(p, MemoryCounter.HITS_TAKEN), 2, Component.literal("a second hit"));
				hurt(p, level.damageSources().fall(), 1.0F);
				hurt(p, level.damageSources().cactus(), 1.0F);
				Arrow own = new Arrow(level, p, new ItemStack(Items.ARROW), new ItemStack(Items.BOW));
				hurt(p, level.damageSources().arrow(own, p), 1.0F);
				helper.assertValueEqual(MemoryHooks.pending(p, MemoryCounter.HITS_TAKEN), 2, Component.literal("fall, cactus and own arrow are no hits"));
				hurt(p, level.damageSources().mobAttack(zombie), 0.0F);
				helper.assertValueEqual(MemoryHooks.pending(p, MemoryCounter.HITS_TAKEN), 2, Component.literal("a hit that deals nothing"));
				MemoryHooks.flush(p, true);
				helper.assertValueEqual(count(chest, MemoryCounter.HITS_TAKEN), 2, Component.literal("written"));
				// Taken off into the pack: nothing to remember
				p.setItemSlot(EquipmentSlot.CHEST, ItemStack.EMPTY);
				p.getInventory().setItem(12, chest);
				hurt(p, level.damageSources().mobAttack(zombie), 1.0F);
				helper.assertValueEqual(MemoryHooks.pending(p, MemoryCounter.HITS_TAKEN), 0, Component.literal("chest not worn"));
			} finally {
				zombie.discard();
				MemoryHooks.release(p.getUUID());
				c.leave();
			}
		}, "iron_heart");
		helper.succeed();
	}

	// Суховей: a melee kill with the sword in hand; an arrow's kill, a kill with another item and the sword in the offhand do not
	@GameTest
	public void swordCountsMeleeKills(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			FakePlayer p = ManaTestUtil.survivor(helper);
			ServerLevel level = helper.getLevel();
			Zombie victim = helper.spawnWithNoFreeWill(EntityTypes.ZOMBIE, new BlockPos(4, 1, 4));
			try {
				ItemStack sword = hand(p, TestUtil.master(helper, "dry_wind", p.nameAndId(), 1));
				victim.hurtServer(level, level.damageSources().playerAttack(p), 100.0F);
				helper.assertTrue(!victim.isAlive(), "the zombie died");
				helper.assertValueEqual(MemoryHooks.pending(p, MemoryCounter.KILLS), 1, Component.literal("a melee kill"));

				Zombie second = helper.spawnWithNoFreeWill(EntityTypes.ZOMBIE, new BlockPos(4, 1, 5));
				Arrow arrow = new Arrow(level, p, new ItemStack(Items.ARROW), new ItemStack(Items.BOW));
				second.hurtServer(level, level.damageSources().arrow(arrow, p), 100.0F);
				helper.assertTrue(!second.isAlive(), "the second died of an arrow");
				helper.assertValueEqual(MemoryHooks.pending(p, MemoryCounter.KILLS), 1, Component.literal("an arrow is no melee kill"));

				Zombie third = helper.spawnWithNoFreeWill(EntityTypes.ZOMBIE, new BlockPos(4, 1, 6));
				hand(p, new ItemStack(Items.IRON_SWORD));
				p.setItemSlot(EquipmentSlot.OFFHAND, sword);
				third.hurtServer(level, level.damageSources().playerAttack(p), 100.0F);
				helper.assertTrue(!third.isAlive(), "the third died");
				helper.assertValueEqual(MemoryHooks.pending(p, MemoryCounter.KILLS), 1, Component.literal("the sword in the offhand is not held"));
				MemoryHooks.flush(p, true);
				helper.assertValueEqual(count(sword, MemoryCounter.KILLS), 1, Component.literal("written"));
			} finally {
				done(p);
			}
		}, "dry_wind");
		helper.succeed();
	}

	// Змееуст: an own arrow that lands counts, one that kills too; another's arrow, a blow and another bow in hand do not
	@GameTest
	public void bowCountsArrowsThatLand(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			FakePlayer p = ManaTestUtil.survivor(helper);
			FakePlayer other = TestUtil.fakePlayer(helper, GameType.SURVIVAL);
			ServerLevel level = helper.getLevel();
			Zombie z = helper.spawnWithNoFreeWill(EntityTypes.ZOMBIE, new BlockPos(4, 1, 4));
			try {
				ItemStack bow = hand(p, TestUtil.master(helper, "snake_tongue", p.nameAndId(), 1));
				Arrow mine = new Arrow(level, p, new ItemStack(Items.ARROW), new ItemStack(Items.BOW));
				z.damageCooldownTime = 0;
				z.hurtServer(level, level.damageSources().arrow(mine, p), 1.0F);
				helper.assertValueEqual(MemoryHooks.pending(p, MemoryCounter.ARROWS_LANDED), 1, Component.literal("an arrow that hurt"));
				Arrow foreign = new Arrow(level, other, new ItemStack(Items.ARROW), new ItemStack(Items.BOW));
				z.damageCooldownTime = 0;
				z.hurtServer(level, level.damageSources().arrow(foreign, other), 1.0F);
				helper.assertValueEqual(MemoryHooks.pending(p, MemoryCounter.ARROWS_LANDED), 1, Component.literal("another's arrow"));
				z.damageCooldownTime = 0;
				z.hurtServer(level, level.damageSources().playerAttack(p), 1.0F);
				helper.assertValueEqual(MemoryHooks.pending(p, MemoryCounter.ARROWS_LANDED), 1, Component.literal("a blow is no arrow"));
				// The killing arrow lands too (AFTER_DAMAGE does not fire for it)
				Arrow last = new Arrow(level, p, new ItemStack(Items.ARROW), new ItemStack(Items.BOW));
				z.damageCooldownTime = 0;
				z.hurtServer(level, level.damageSources().arrow(last, p), 100.0F);
				helper.assertTrue(!z.isAlive(), "dead");
				helper.assertValueEqual(MemoryHooks.pending(p, MemoryCounter.ARROWS_LANDED), 2, Component.literal("the killing arrow"));
				MemoryHooks.flush(p, true);
				helper.assertValueEqual(count(bow, MemoryCounter.ARROWS_LANDED), 2, Component.literal("written"));
				hand(p, new ItemStack(Items.BOW));
				Zombie z2 = helper.spawnWithNoFreeWill(EntityTypes.ZOMBIE, new BlockPos(4, 1, 5));
				z2.hurtServer(level, level.damageSources().arrow(new Arrow(level, p, new ItemStack(Items.ARROW), new ItemStack(Items.BOW)), p), 1.0F);
				helper.assertValueEqual(MemoryHooks.pending(p, MemoryCounter.ARROWS_LANDED), 0, Component.literal("not the master bow in hand"));
			} finally {
				done(p);
				done(other);
			}
		}, "snake_tongue");
		helper.succeed();
	}

	// Полоз: only an ore of c:ores counts, and not one the player placed; stone and a wrong master count nothing
	@GameTest
	public void pickaxeCountsNaturalOres(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			FakePlayer p = ManaTestUtil.survivor(helper);
			ServerLevel level = helper.getLevel();
			try {
				ItemStack pick = hand(p, TestUtil.master(helper, "great_serpent", p.nameAndId(), 1));
				BlockPos ore = at(helper, 1, 1, 4);
				level.setBlockAndUpdate(ore, Blocks.DIAMOND_ORE.defaultBlockState());
				helper.assertTrue(p.gameMode.destroyBlock(ore), "the ore broke");
				helper.assertValueEqual(MemoryHooks.pending(p, MemoryCounter.ORES_MINED), 1, Component.literal("a natural ore"));

				BlockPos stone = at(helper, 2, 1, 4);
				level.setBlockAndUpdate(stone, Blocks.STONE.defaultBlockState());
				p.gameMode.destroyBlock(stone);
				helper.assertValueEqual(MemoryHooks.pending(p, MemoryCounter.ORES_MINED), 1, Component.literal("stone is no ore"));

				BlockPos placed = at(helper, 3, 1, 4);
				level.setBlockAndUpdate(placed, Blocks.COAL_ORE.defaultBlockState());
				PlacedBlocks.placed(p, level, placed);
				p.gameMode.destroyBlock(placed);
				helper.assertValueEqual(MemoryHooks.pending(p, MemoryCounter.ORES_MINED), 1, Component.literal("place and break farms nothing"));
				helper.assertFalse(PlacedBlocks.contains(level, placed), "and the block left the ring");

				BlockPos again = at(helper, 3, 1, 5);
				level.setBlockAndUpdate(again, Blocks.COAL_ORE.defaultBlockState());
				p.gameMode.destroyBlock(again);
				helper.assertValueEqual(MemoryHooks.pending(p, MemoryCounter.ORES_MINED), 2, Component.literal("a natural coal ore after it"));

				MemoryHooks.flush(p, true);
				helper.assertValueEqual(count(pick, MemoryCounter.ORES_MINED), 2, Component.literal("written"));
				hand(p, new ItemStack(Items.NETHERITE_PICKAXE));
				BlockPos plainHand = at(helper, 4, 1, 4);
				level.setBlockAndUpdate(plainHand, Blocks.IRON_ORE.defaultBlockState());
				p.gameMode.destroyBlock(plainHand);
				helper.assertValueEqual(MemoryHooks.pending(p, MemoryCounter.ORES_MINED), 0, Component.literal("a plain pickaxe"));
			} finally {
				done(p);
			}
		}, "great_serpent");
		helper.succeed();
	}

	// Гул Земли: ground of the shovel's tag counts, stone does not; place-and-break does not (the Ров on placed dirt)
	@GameTest
	public void shovelCountsNaturalGround(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			FakePlayer p = ManaTestUtil.survivor(helper);
			ServerLevel level = helper.getLevel();
			try {
				ItemStack shovel = hand(p, TestUtil.master(helper, "earth_rumble", p.nameAndId(), 1));
				BlockPos dirt = at(helper, 1, 1, 4);
				level.setBlockAndUpdate(dirt, Blocks.DIRT.defaultBlockState());
				p.gameMode.destroyBlock(dirt);
				BlockPos sand = at(helper, 2, 1, 4);
				level.setBlockAndUpdate(sand, Blocks.SAND.defaultBlockState());
				p.gameMode.destroyBlock(sand);
				helper.assertValueEqual(MemoryHooks.pending(p, MemoryCounter.GROUND_DUG), 1, Component.literal("dirt counts, sand falls and is not counted"));
				BlockPos gravel = at(helper, 2, 1, 5);
				level.setBlockAndUpdate(gravel, Blocks.GRAVEL.defaultBlockState());
				p.gameMode.destroyBlock(gravel);
				BlockPos powder = at(helper, 3, 1, 5);
				level.setBlockAndUpdate(powder, Blocks.RED_SAND.defaultBlockState());
				p.gameMode.destroyBlock(powder);
				BlockPos grass = at(helper, 1, 1, 5);
				level.setBlockAndUpdate(grass, Blocks.COARSE_DIRT.defaultBlockState());
				p.gameMode.destroyBlock(grass);
				helper.assertValueEqual(MemoryHooks.pending(p, MemoryCounter.GROUND_DUG), 2, Component.literal("gravel and red sand are falling blocks, coarse dirt counts"));
				BlockPos stone = at(helper, 3, 1, 4);
				level.setBlockAndUpdate(stone, Blocks.STONE.defaultBlockState());
				p.gameMode.destroyBlock(stone);
				helper.assertValueEqual(MemoryHooks.pending(p, MemoryCounter.GROUND_DUG), 2, Component.literal("stone is not ground"));
				BlockPos placed = at(helper, 4, 1, 4);
				level.setBlockAndUpdate(placed, Blocks.DIRT.defaultBlockState());
				PlacedBlocks.placed(p, level, placed);
				p.gameMode.destroyBlock(placed);
				helper.assertValueEqual(MemoryHooks.pending(p, MemoryCounter.GROUND_DUG), 2, Component.literal("placed dirt farms nothing"));

				// The breaks of the block node count once each: a job of three blocks adds three, not six
				List<BlockPos> row = List.of(at(helper, 1, 1, 6), at(helper, 2, 1, 6), at(helper, 3, 1, 6));
				for (BlockPos pos : row) level.setBlockAndUpdate(pos, Blocks.DIRT.defaultBlockState());
				BlockBreaker.Job job = BlockBreaker.submit(p, BlockScene.instance(shovel), 0, 1,
					BlockBreaker.Plan.of(row.stream().map(pos -> BlockBreaker.Target.of(level, pos)).toList()));
				BlockBreaker.runPasses(List.of(p), 3);
				helper.assertValueEqual(job.broken(), 3, Component.literal("the job broke three"));
				helper.assertValueEqual(MemoryHooks.pending(p, MemoryCounter.GROUND_DUG), 5, Component.literal("each block of the node counted once"));
			} finally {
				BlockBreaker.jobsOf(p).forEach(BlockBreaker.Job::cancel);
				done(p);
			}
		}, "earth_rumble");
		helper.succeed();
	}

	@GameTest(maxTicks = 45)
	public void windfallBreaksOnlyTheHitLog(GameTestHelper helper) {
		BlockPos stump = at(helper, 3, 2, 3);
		ServerLevel level = helper.getLevel();
		TestUtil.withMasters(helper, () -> {
			FakePlayer player = ManaTestUtil.survivor(helper);
			try {
				hand(player, TestUtil.master(helper, "windfall", player.nameAndId(), 1));
				level.setBlockAndUpdate(stump.below(), Blocks.DIRT.defaultBlockState());
				for (int height = 0; height < 5; height++) {
					level.setBlockAndUpdate(stump.above(height), Blocks.OAK_LOG.defaultBlockState());
				}
				BlockPos crown = stump.above(4);
				for (BlockPos leaf : BlockPos.betweenClosed(crown.offset(-1, 0, -1), crown.offset(1, 0, 1))) {
					if (!leaf.equals(crown)) level.setBlockAndUpdate(leaf, Blocks.OAK_LEAVES.defaultBlockState());
				}

				helper.assertTrue(player.gameMode.destroyBlock(stump), "the axe breaks the bottom log normally");
				helper.assertValueEqual(MemoryHooks.pending(player, MemoryCounter.TREES_FELLED), 1,
					Component.literal("the chop still counts towards the tree memory"));
			} finally {
				done(player);
			}
		}, "windfall");
		helper.runAfterDelay(30, () -> {
			helper.assertTrue(level.getBlockState(stump).isAir(), "the stump is empty");
			for (int height = 1; height < 5; height++) {
				helper.assertValueEqual(level.getBlockState(stump.above(height)), Blocks.OAK_LOG.defaultBlockState(),
					Component.literal("each remaining log stays upright in its original block"));
			}
			helper.succeed();
		});
	}

	// Бурелом: a log that stands on the ground counts; chopped from the bottom a trunk is one tree, not one per log
	@GameTest
	public void axeCountsTreesOnce(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			FakePlayer p = ManaTestUtil.survivor(helper);
			ServerLevel level = helper.getLevel();
			try {
				hand(p, TestUtil.master(helper, "windfall", p.nameAndId(), 1));
				BlockPos ground = at(helper, 1, 1, 4);
				level.setBlockAndUpdate(ground, Blocks.DIRT.defaultBlockState());
				for (int y = 2; y <= 5; y++) level.setBlockAndUpdate(at(helper, 1, y, 4), Blocks.OAK_LOG.defaultBlockState());
				for (int y = 2; y <= 5; y++) p.gameMode.destroyBlock(at(helper, 1, y, 4));
				helper.assertValueEqual(MemoryHooks.pending(p, MemoryCounter.TREES_FELLED), 1, Component.literal("a trunk chopped from the bottom is one tree"));

				// From the top down it is one tree as well
				for (int y = 2; y <= 5; y++) level.setBlockAndUpdate(at(helper, 1, y, 4), Blocks.OAK_LOG.defaultBlockState());
				for (int y = 5; y >= 2; y--) p.gameMode.destroyBlock(at(helper, 1, y, 4));
				helper.assertValueEqual(MemoryHooks.pending(p, MemoryCounter.TREES_FELLED), 2, Component.literal("and from the top"));

				// A log hanging in the air, a placed log on the ground, and a plank do not count
				BlockPos air = at(helper, 3, 3, 4);
				level.setBlockAndUpdate(air, Blocks.OAK_LOG.defaultBlockState());
				p.gameMode.destroyBlock(air);
				BlockPos placedGround = at(helper, 4, 1, 4);
				level.setBlockAndUpdate(placedGround, Blocks.DIRT.defaultBlockState());
				BlockPos placed = at(helper, 4, 2, 4);
				level.setBlockAndUpdate(placed, Blocks.OAK_LOG.defaultBlockState());
				PlacedBlocks.placed(p, level, placed);
				p.gameMode.destroyBlock(placed);
				BlockPos plank = at(helper, 1, 2, 4);
				level.setBlockAndUpdate(plank, Blocks.OAK_PLANKS.defaultBlockState());
				p.gameMode.destroyBlock(plank);
				helper.assertValueEqual(MemoryHooks.pending(p, MemoryCounter.TREES_FELLED), 2, Component.literal("air, placed and planks"));
			} finally {
				done(p);
			}
		}, "windfall");
		helper.succeed();
	}

	// Ночница: 60 seconds of the helmet are a minute; 59 are not; taking it off starts the minute over
	@GameTest
	public void helmetCountsMinutesWorn(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			FakePlayer p = ManaTestUtil.survivor(helper);
			try {
				ItemStack helmet = TestUtil.master(helper, "night_hag", p.nameAndId(), 1);
				p.setItemSlot(EquipmentSlot.HEAD, helmet);
				for (int i = 0; i < 59; i++) playSecond(p);
				helper.assertValueEqual(MemoryHooks.pending(p, MemoryCounter.MINUTES_WORN), 0, Component.literal("59 seconds"));
				playSecond(p);
				helper.assertValueEqual(MemoryHooks.pending(p, MemoryCounter.MINUTES_WORN), 1, Component.literal("the sixtieth"));
				for (int i = 0; i < 120; i++) playSecond(p);
				helper.assertValueEqual(MemoryHooks.pending(p, MemoryCounter.MINUTES_WORN), 3, Component.literal("two more minutes"));
				p.setItemSlot(EquipmentSlot.HEAD, ItemStack.EMPTY);
				p.getInventory().setItem(12, helmet);
				for (int i = 0; i < 59; i++) playSecond(p);
				p.getInventory().setItem(12, ItemStack.EMPTY);
				p.setItemSlot(EquipmentSlot.HEAD, helmet);
				for (int i = 0; i < 59; i++) playSecond(p);
				helper.assertValueEqual(MemoryHooks.pending(p, MemoryCounter.MINUTES_WORN), 3, Component.literal("a helmet off in between restarts the minute"));
				// In the hand it is a plain item
				p.setItemSlot(EquipmentSlot.HEAD, ItemStack.EMPTY);
				hand(p, helmet);
				for (int i = 0; i < 120; i++) playSecond(p);
				helper.assertValueEqual(MemoryHooks.pending(p, MemoryCounter.MINUTES_WORN), 3, Component.literal("held, not worn"));
			} finally {
				done(p);
			}
		}, "night_hag");
		helper.succeed();
	}

	// Буревестник: a minute counts only with 100 blocks walked in it; a teleport is not walking; the leggings off count nothing
	@GameTest
	public void leggingsCountMinutesTravelled(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			FakePlayer p = ManaTestUtil.survivor(helper);
			try {
				ItemStack leggings = TestUtil.master(helper, "storm_petrel", p.nameAndId(), 1);
				p.setItemSlot(EquipmentSlot.LEGS, leggings);
				Vec3 start = p.position();
				// Standing still for a minute
				for (int i = 0; i < 60; i++) playSecond(p);
				helper.assertValueEqual(MemoryHooks.pending(p, MemoryCounter.MINUTES_TRAVELLED), 0, Component.literal("a minute of standing"));
				// 1.5 blocks a second is 90 in a minute: too little
				for (int i = 0; i < 60; i++) {
					p.setPos(start.x + 1.5 * (i + 1), start.y, start.z);
					playSecond(p);
				}
				helper.assertValueEqual(MemoryHooks.pending(p, MemoryCounter.MINUTES_TRAVELLED), 0, Component.literal("90 blocks"));
				// 2 blocks a second is 120
				Vec3 from = p.position();
				for (int i = 0; i < 60; i++) {
					p.setPos(from.x + 2.0 * (i + 1), from.y, from.z);
					playSecond(p);
				}
				helper.assertValueEqual(MemoryHooks.pending(p, MemoryCounter.MINUTES_TRAVELLED), 1, Component.literal("120 blocks"));
				// One jump of 1000 blocks and then standing: a teleport adds nothing
				p.setPos(from.x + 1000.0, from.y, from.z);
				for (int i = 0; i < 60; i++) playSecond(p);
				helper.assertValueEqual(MemoryHooks.pending(p, MemoryCounter.MINUTES_TRAVELLED), 1, Component.literal("a teleport is not a walk"));
				p.setItemSlot(EquipmentSlot.LEGS, ItemStack.EMPTY);
				p.getInventory().setItem(12, leggings);
				Vec3 away = p.position();
				for (int i = 0; i < 60; i++) {
					p.setPos(away.x + 3.0 * (i + 1), away.y, away.z);
					playSecond(p);
				}
				helper.assertValueEqual(MemoryHooks.pending(p, MemoryCounter.MINUTES_TRAVELLED), 1, Component.literal("no leggings"));
			} finally {
				done(p);
			}
		}, "storm_petrel");
		helper.succeed();
	}

	// Звездопад: a fall the boots cancel counts; the same fall without boots hurts and counts nothing
	@GameTest
	public void bootsCountAbsorbedFalls(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			TestUtil.Connected c = TestUtil.connect(helper);
			ServerPlayer p = loaded(c);
			try {
				ServerLevel level = helper.getLevel();
				ItemStack boots = TestUtil.master(helper, "starfall", p.nameAndId(), 1);
				p.setItemSlot(EquipmentSlot.FEET, boots);
				float before = p.getHealth();
				hurt(p, level.damageSources().fall(), 5.0F);
				helper.assertValueEqual(p.getHealth(), before, Component.literal("the fall did not hurt"));
				helper.assertValueEqual(MemoryHooks.pending(p, MemoryCounter.FALLS_ABSORBED), 1, Component.literal("one fall absorbed"));
				hurt(p, level.damageSources().generic(), 1.0F);
				helper.assertValueEqual(MemoryHooks.pending(p, MemoryCounter.FALLS_ABSORBED), 1, Component.literal("other damage is no fall"));
				p.setItemSlot(EquipmentSlot.FEET, ItemStack.EMPTY);
				hurt(p, level.damageSources().fall(), 5.0F);
				helper.assertTrue(p.getHealth() < before, "bare feet are hurt");
				helper.assertValueEqual(MemoryHooks.pending(p, MemoryCounter.FALLS_ABSORBED), 1, Component.literal("a hurt fall is not absorbed"));
			} finally {
				MemoryHooks.release(p.getUUID());
				c.leave();
			}
		}, "starfall");
		helper.succeed();
	}

	// Путеводная Звезда: the К огню arrival counts one journey, the start alone counts nothing
	@GameTest
	public void arrivalCountsAJourney(GameTestHelper helper) {
		try (ChannelScene s = new ChannelScene(helper, 0)) {
			try {
				s.pressX();
				s.ticks(30);
				helper.assertValueEqual(MemoryHooks.pending(s.player, MemoryCounter.JOURNEYS), 0, Component.literal("still on the way"));
				s.ticks(20);
				helper.assertTrue(s.channel() == null, "arrived");
				helper.assertValueEqual(MemoryHooks.pending(s.player, MemoryCounter.JOURNEYS), 1, Component.literal("one journey"));
			} finally {
				MemoryHooks.release(s.player.getUUID());
			}
		}
		helper.succeed();
	}

	// A stranger's stack, an unissued master, a blank and a player in creative remember nothing
	@GameTest
	public void refusalsCountNothing(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			FakePlayer p = ManaTestUtil.survivor(helper);
			ServerLevel level = helper.getLevel();
			try {
				ItemStack foreign = hand(p, TestUtil.master(helper, "great_serpent", TestUtil.player(), 1));
				BlockPos ore = at(helper, 1, 1, 4);
				level.setBlockAndUpdate(ore, Blocks.DIAMOND_ORE.defaultBlockState());
				p.gameMode.destroyBlock(ore);
				helper.assertValueEqual(MemoryHooks.pending(p, MemoryCounter.ORES_MINED), 0, Component.literal("a stranger's pickaxe"));
				helper.assertFalse(MemoryHooks.note(p, "great_serpent", 5), "note says no");

				ItemStack unissued = TestUtil.master(helper, "night_hag", p.nameAndId(), 1);
				TestUtil.registry(helper).restore(TestUtil.id("night_hag"), null);
				p.setItemSlot(EquipmentSlot.HEAD, unissued);
				for (int i = 0; i < 120; i++) MemoryHooks.second(p);
				helper.assertValueEqual(MemoryHooks.pending(p, MemoryCounter.MINUTES_WORN), 0, Component.literal("an unissued helmet"));

				p.setItemSlot(EquipmentSlot.HEAD, ItemStack.EMPTY);
				hand(p, new ItemStack(TestUtil.def("great_serpent").item()));
				level.setBlockAndUpdate(ore, Blocks.DIAMOND_ORE.defaultBlockState());
				p.gameMode.destroyBlock(ore);
				helper.assertValueEqual(MemoryHooks.pending(p, MemoryCounter.ORES_MINED), 0, Component.literal("a blank"));

				FakePlayer creative = TestUtil.fakePlayer(helper, GameType.CREATIVE);
				try {
					ItemStack pick = hand(creative, TestUtil.master(helper, "great_serpent", creative.nameAndId(), 1));
					level.setBlockAndUpdate(ore, Blocks.DIAMOND_ORE.defaultBlockState());
					creative.gameMode.destroyBlock(ore);
					helper.assertValueEqual(MemoryHooks.pending(creative, MemoryCounter.ORES_MINED), 0, Component.literal("creative"));
					helper.assertFalse(MemoryHooks.note(creative, "great_serpent", 1), "creative: note says no");
					helper.assertValueEqual(count(pick, MemoryCounter.ORES_MINED), 0, Component.literal("nothing written"));
				} finally {
					done(creative);
				}
				helper.assertValueEqual(count(foreign, MemoryCounter.ORES_MINED), 0, Component.literal("the foreign stack is untouched"));
			} finally {
				done(p);
			}
		}, "great_serpent", "night_hag");
		helper.succeed();
	}

	/**
	 * Nothing is written at the event: the stack's memory component is the very same object until the flush, so the client's dig
	 * progress is not reset by a changed stack; the flush writes in place and keeps the stack object.
	 */
	@GameTest
	public void nothingIsWrittenAtTheEvent(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			FakePlayer p = ManaTestUtil.survivor(helper);
			ServerLevel level = helper.getLevel();
			long[] clock = {5_000};
			var before = MemoryHooks.setClock(server -> clock[0]);
			try {
				ItemStack pick = hand(p, TestUtil.master(helper, "great_serpent", p.nameAndId(), 1));
				ArtifactMemory memory = pick.get(VeldarComponents.MEMORY);
				for (int i = 0; i < 5; i++) {
					BlockPos ore = at(helper, 1 + i, 1, 4);
					level.setBlockAndUpdate(ore, Blocks.IRON_ORE.defaultBlockState());
					p.gameMode.destroyBlock(ore);
				}
				helper.assertTrue(pick.get(VeldarComponents.MEMORY) == memory, "the memory component was not replaced");
				helper.assertValueEqual(count(pick, MemoryCounter.ORES_MINED), 0, Component.literal("nothing in the stack yet"));
				helper.assertValueEqual(MemoryHooks.pending(p, MemoryCounter.ORES_MINED), 5, Component.literal("five waiting"));
				// Not due: 29 seconds
				clock[0] += MemoryHooks.FLUSH_TICKS - 1;
				MemoryHooks.second(p);
				helper.assertValueEqual(count(pick, MemoryCounter.ORES_MINED), 0, Component.literal("29.95 seconds: not due"));
				// Due, but the player broke a block this very tick: the held tool waits
				clock[0] = 5_000 + MemoryHooks.FLUSH_TICKS;
				BlockPos sixth = at(helper, 7, 1, 4);
				level.setBlockAndUpdate(sixth, Blocks.IRON_ORE.defaultBlockState());
				p.gameMode.destroyBlock(sixth);
				MemoryHooks.second(p);
				helper.assertValueEqual(count(pick, MemoryCounter.ORES_MINED), 0, Component.literal("30 seconds, but he broke a block 0 ticks ago"));
				clock[0] += MemoryHooks.QUIET_AFTER_BREAK - 1;
				MemoryHooks.second(p);
				helper.assertValueEqual(count(pick, MemoryCounter.ORES_MINED), 0, Component.literal("39 ticks after the break"));
				clock[0] += 1;
				MemoryHooks.second(p);
				helper.assertValueEqual(count(pick, MemoryCounter.ORES_MINED), 6, Component.literal("40 ticks after the break: written"));
				helper.assertValueEqual(MemoryHooks.pending(p, MemoryCounter.ORES_MINED), 0, Component.literal("the buffer is empty"));
				helper.assertTrue(p.getMainHandItem() == pick, "the same stack object");
			} finally {
				MemoryHooks.setClock(before);
				done(p);
			}
		}, "great_serpent");
		helper.succeed();
	}

	// A held tool is not written while the player digs, draws the bow or uses an item
	@GameTest
	public void heldToolWaitsWhileBusy(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			FakePlayer p = ManaTestUtil.survivor(helper);
			long[] clock = {9_000};
			var before = MemoryHooks.setClock(server -> clock[0]);
			try {
				ItemStack bow = hand(p, TestUtil.master(helper, "snake_tongue", p.nameAndId(), 1));
				MemoryHooks.note(p, "snake_tongue", 3);
				clock[0] += MemoryHooks.FLUSH_TICKS;
				p.gameMode.isDestroyingBlock = true;
				MemoryHooks.flush(p, false);
				helper.assertValueEqual(count(bow, MemoryCounter.ARROWS_LANDED), 0, Component.literal("digging"));
				p.gameMode.isDestroyingBlock = false;
				p.startUsingItem(net.minecraft.world.InteractionHand.MAIN_HAND);
				helper.assertTrue(p.isUsingItem(), "the bow is being drawn");
				MemoryHooks.flush(p, false);
				helper.assertValueEqual(count(bow, MemoryCounter.ARROWS_LANDED), 0, Component.literal("drawing"));
				p.stopUsingItem();
				MemoryHooks.flush(p, false);
				helper.assertValueEqual(count(bow, MemoryCounter.ARROWS_LANDED), 3, Component.literal("idle again: written"));
			} finally {
				p.gameMode.isDestroyingBlock = false;
				MemoryHooks.setClock(before);
				done(p);
			}
		}, "snake_tongue");
		helper.succeed();
	}

	// A tool that leaves the main hand is written at once (a slot change); an armor piece waits for its 30 seconds
	@GameTest
	public void slotChangeFlushes(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			FakePlayer p = ManaTestUtil.survivor(helper);
			long[] clock = {1_000};
			var before = MemoryHooks.setClock(server -> clock[0]);
			try {
				ItemStack sword = TestUtil.master(helper, "dry_wind", p.nameAndId(), 1);
				ItemStack helmet = TestUtil.master(helper, "night_hag", p.nameAndId(), 1);
				p.getInventory().setItem(0, sword);
				p.getInventory().setItem(1, new ItemStack(Items.STONE));
				p.getInventory().setSelectedSlot(0);
				p.setItemSlot(EquipmentSlot.HEAD, helmet);
				MemoryHooks.note(p, "dry_wind", 4);
				MemoryHooks.note(p, "night_hag", 2);
				MemoryHooks.second(p);
				helper.assertValueEqual(count(sword, MemoryCounter.KILLS), 0, Component.literal("held and not due"));
				p.getInventory().setSelectedSlot(1);
				MemoryHooks.second(p);
				helper.assertValueEqual(count(sword, MemoryCounter.KILLS), 4, Component.literal("the sword left the hand: written"));
				helper.assertValueEqual(count(helmet, MemoryCounter.MINUTES_WORN), 0, Component.literal("the helmet waits for its 30 seconds"));
				clock[0] += MemoryHooks.FLUSH_TICKS;
				MemoryHooks.second(p);
				helper.assertValueEqual(count(helmet, MemoryCounter.MINUTES_WORN), 2, Component.literal("and then it is written"));
			} finally {
				MemoryHooks.setClock(before);
				done(p);
			}
		}, "dry_wind", "night_hag");
		helper.succeed();
	}

	// Leaving writes the buffer before the player is saved; a stack that is not in the inventory any more is never written
	@GameTest
	public void leavingWritesAndLostStacksAreNotWritten(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			MinecraftServer server = helper.getLevel().getServer();
			TestUtil.Connected c = TestUtil.connect(helper);
			try {
				ServerPlayer p = c.player();
				p.setGameMode(GameType.SURVIVAL);
				ItemStack sword = TestUtil.master(helper, "dry_wind", p.nameAndId(), 1);
				p.setItemSlot(EquipmentSlot.MAINHAND, sword);
				MemoryHooks.note(p, "dry_wind", 7);
				helper.assertValueEqual(count(sword, MemoryCounter.KILLS), 0, Component.literal("buffered"));
				ObeliskTestUtil.dispose(server, p);
				server.getPlayerList().remove(p);
				helper.assertValueEqual(count(sword, MemoryCounter.KILLS), 7, Component.literal("written on leaving"));
				helper.assertValueEqual(MemoryHooks.pending(p, MemoryCounter.KILLS), 0, Component.literal("and forgotten"));
			} finally {
				c.player().getInventory().clearContent();
			}

			FakePlayer p = ManaTestUtil.survivor(helper);
			try {
				ItemStack sword = hand(p, TestUtil.master(helper, "dry_wind", p.nameAndId(), 1));
				MemoryHooks.note(p, "dry_wind", 3);
				// Put into a chest, an obelisk, a grave: out of the inventory
				p.setItemSlot(EquipmentSlot.MAINHAND, ItemStack.EMPTY);
				MemoryHooks.flush(p, true);
				helper.assertValueEqual(count(sword, MemoryCounter.KILLS), 0, Component.literal("a stack that left the inventory is not written"));
				helper.assertValueEqual(MemoryHooks.pending(p, MemoryCounter.KILLS), 0, Component.literal("its count is dropped"));
				// A stack that only moved inside the inventory is found by its instance
				hand(p, sword);
				MemoryHooks.note(p, "dry_wind", 2);
				p.setItemSlot(EquipmentSlot.MAINHAND, ItemStack.EMPTY);
				p.getInventory().setItem(30, sword);
				MemoryHooks.flush(p, true);
				helper.assertValueEqual(count(sword, MemoryCounter.KILLS), 2, Component.literal("moved to another slot: written there"));
			} finally {
				done(p);
			}
		}, "dry_wind");
		helper.succeed();
	}

	/**
	 * A tier rise grows the reserve at once: +3 per tier up to 9 (the best item, never the sum), the client is told the new size, and
	 * the drip flags are worked out against the new line. 10 + 3 (chestpiece) + 8 (rite) + 9 = 30, and more counting does not pass it.
	 */
	@GameTest
	public void tierRiseGrowsTheReserve(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			FakePlayer p = ManaTestUtil.survivor(helper);
			try (ManaTestUtil.Rig rig = new ManaTestUtil.Rig()) {
				p.setItemSlot(EquipmentSlot.CHEST, TestUtil.master(helper, "iron_heart", p.nameAndId(), 1));
				ItemStack pick = hand(p, TestUtil.master(helper, "great_serpent", p.nameAndId(), 1));
				ManaService.fill(p);
				helper.assertValueEqual(ManaRules.reserve(p), 13, Component.literal("the birth reserve and worn chestpiece"));
				// 470 is over the line of 13 (3.90) and under the line of 16 (4.80)
				ManaService.set(p, 470);
				helper.assertFalse(DripService.isWeak(p, TestUtil.id("heavy_hit")), "full strength at 4.70 of 13");
				rig.clear();
				rise(p, 99);
				helper.assertValueEqual(ManaRules.reserve(p), 13, Component.literal("99 ores: still tier 0"));
				rise(p, 1);
				helper.assertValueEqual(ManaRules.reserve(p), 16, Component.literal("100 ores: tier 1 adds 3"));
				helper.assertTrue(rig.payloads().stream().anyMatch(payload -> payload.maxCenti() == 1600), "the client was told the size 16 at once");
				helper.assertTrue(DripService.isWeak(p, TestUtil.id("heavy_hit")), "4.70 is under the new line 4.80: weak");
				helper.assertValueEqual(ManaService.centi(p), 470, Component.literal("the Ether itself is not raised"));

				p.setAttached(VeldarAttachments.MANA_GROWTH, new ManaGrowth(true, false, false, false));
				rise(p, 900);
				helper.assertValueEqual(ManaRules.reserve(p), 10 + 3 + 8 + 6, Component.literal("1000 ores: tier 2"));
				rise(p, 4000);
				helper.assertValueEqual(ManaRules.reserve(p), 30, Component.literal("5000 ores: tier 3, 10 + 3 + 8 + 9"));
				rise(p, 100_000);
				helper.assertValueEqual(ManaRules.reserve(p), 30, Component.literal("the memory cap holds"));
				helper.assertValueEqual(ManaRules.items(p), 9, Component.literal("items give at most 9"));
				p.getInventory().setItem(21, ManaTestUtil.tiered(helper, "dry_wind", p.nameAndId(), 1, 3));
				helper.assertValueEqual(ManaRules.reserve(p), 30, Component.literal("two tier-3 items contribute the single best tier"));
			} finally {
				done(p);
			}
		}, "iron_heart", "great_serpent", "dry_wind");
		helper.succeed();
	}

	// The rise is told by a sound and no text any more
	@GameTest
	public void tierRiseIsASoundNotAText(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			TestUtil.Connected c = TestUtil.connect(helper);
			try {
				ServerPlayer p = c.player();
				p.setGameMode(GameType.SURVIVAL);
				ItemStack pick = TestUtil.master(helper, "great_serpent", p.nameAndId(), 1);
				p.setItemSlot(EquipmentSlot.MAINHAND, pick);
				c.sent();
				MemoryHooks.note(p, "great_serpent", 100);
				MemoryHooks.flush(p, true);
				List<Object> sent = c.sent();
				helper.assertValueEqual(count(pick, MemoryCounter.ORES_MINED), 100, Component.literal("written"));
				helper.assertTrue(TestUtil.Connected.only(sent, ClientboundSystemChatPacket.class).stream().noneMatch(ClientboundSystemChatPacket::overlay),
					"no action bar line");
				helper.assertValueEqual(TestUtil.Connected.only(sent, ClientboundSoundPacket.class).stream()
					.map(packet -> packet.getSound().value().location().toString()).filter(id -> id.contains("amethyst_block.resonate")).count(), 1L,
					Component.literal("the resonance"));
			} finally {
				MemoryHooks.release(c.player().getUUID());
				c.leave();
			}
		}, "great_serpent");
		helper.succeed();
	}

	// ----- 0.2.14: limits on farming

	private static final int REFILL_SLACK = 1;

	// Железное Сердце: a bucket of 10, one back every 30 s, never more than 10; a hit by an armor stand is no hit; leaving empties the map
	@GameTest
	public void chestBucketLimitsHits(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			TestUtil.Connected c = TestUtil.connect(helper);
			ServerPlayer p = loaded(c);
			Zombie zombie = helper.spawnWithNoFreeWill(EntityTypes.ZOMBIE, new BlockPos(4, 1, 4));
			long[] clock = {50_000};
			var before = MemoryHooks.setClock(server -> clock[0]);
			try {
				p.setItemSlot(EquipmentSlot.CHEST, TestUtil.master(helper, "iron_heart", p.nameAndId(), 1));
				ServerLevel level = helper.getLevel();
				for (int i = 0; i < 11; i++) hurt(p, level.damageSources().mobAttack(zombie), 0.1F);
				helper.assertValueEqual(MemoryHooks.pending(p, MemoryCounter.HITS_TAKEN), MemoryHooks.IRON_HEART_BURST, Component.literal("eleven fast hits count ten"));
				clock[0] += MemoryHooks.IRON_HEART_REFILL - REFILL_SLACK;
				hurt(p, level.damageSources().mobAttack(zombie), 0.1F);
				helper.assertValueEqual(MemoryHooks.pending(p, MemoryCounter.HITS_TAKEN), 10, Component.literal("29.95 seconds: still empty"));
				clock[0] += REFILL_SLACK;
				hurt(p, level.damageSources().mobAttack(zombie), 0.1F);
				helper.assertValueEqual(MemoryHooks.pending(p, MemoryCounter.HITS_TAKEN), 11, Component.literal("30 seconds: one token back"));
				hurt(p, level.damageSources().mobAttack(zombie), 0.1F);
				helper.assertValueEqual(MemoryHooks.pending(p, MemoryCounter.HITS_TAKEN), 11, Component.literal("and no more"));
				// A night away: the bucket holds ten, not a hundred
				clock[0] += 100 * MemoryHooks.IRON_HEART_REFILL;
				for (int i = 0; i < 15; i++) hurt(p, level.damageSources().mobAttack(zombie), 0.1F);
				helper.assertValueEqual(MemoryHooks.pending(p, MemoryCounter.HITS_TAKEN), 21, Component.literal("a long wait refills to the burst only"));
				// The map goes with the player: after a release the bucket is full again
				MemoryHooks.flush(p, true);
				MemoryHooks.release(p.getUUID());
				for (int i = 0; i < 11; i++) hurt(p, level.damageSources().mobAttack(zombie), 0.1F);
				helper.assertValueEqual(MemoryHooks.pending(p, MemoryCounter.HITS_TAKEN), 10, Component.literal("a fresh bucket after the player was forgotten"));
				// Only a mob or a player hits: an armor stand does not
				MemoryHooks.release(p.getUUID());
				ArmorStand stand = helper.spawn(EntityTypes.ARMOR_STAND, new Vec3(5.5, 1.0, 4.5));
				try {
					hurt(p, level.damageSources().mobAttack(stand), 0.1F);
					helper.assertValueEqual(MemoryHooks.pending(p, MemoryCounter.HITS_TAKEN), 0, Component.literal("an armor stand's hit"));
				} finally {
					stand.discard();
				}
			} finally {
				MemoryHooks.setClock(before);
				zombie.discard();
				MemoryHooks.release(p.getUUID());
				c.leave();
			}
		}, "iron_heart");
		helper.succeed();
	}

	// Суховей: a bucket of 20, one back every 15 s; a chicken and an armor stand are no kills, a player is
	@GameTest
	public void swordBucketAndTargets(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			FakePlayer p = ManaTestUtil.survivor(helper);
			FakePlayer victim = TestUtil.fakePlayer(helper, GameType.SURVIVAL);
			ServerLevel level = helper.getLevel();
			long[] clock = {70_000};
			var before = MemoryHooks.setClock(server -> clock[0]);
			List<Entity> spawned = new ArrayList<>();
			try {
				hand(p, TestUtil.master(helper, "dry_wind", p.nameAndId(), 1));
				for (int i = 0; i < 21; i++) {
					Zombie z = new Zombie(EntityTypes.ZOMBIE, level);
					MemoryHooks.killed(p, z, level.damageSources().playerAttack(p));
				}
				helper.assertValueEqual(MemoryHooks.pending(p, MemoryCounter.KILLS), MemoryHooks.DRY_WIND_BURST, Component.literal("21 fast kills count 20"));
				clock[0] += MemoryHooks.DRY_WIND_REFILL - REFILL_SLACK;
				MemoryHooks.killed(p, new Zombie(EntityTypes.ZOMBIE, level), level.damageSources().playerAttack(p));
				helper.assertValueEqual(MemoryHooks.pending(p, MemoryCounter.KILLS), 20, Component.literal("14.95 seconds: nothing back"));
				clock[0] += REFILL_SLACK;
				MemoryHooks.killed(p, new Zombie(EntityTypes.ZOMBIE, level), level.damageSources().playerAttack(p));
				helper.assertValueEqual(MemoryHooks.pending(p, MemoryCounter.KILLS), 21, Component.literal("15 seconds: one back"));

				// A farm animal and an armor stand: no kill; a player: a kill; but the bucket is empty, so wait for a token
				clock[0] += 3 * MemoryHooks.DRY_WIND_REFILL;
				Chicken chicken = new Chicken(EntityTypes.CHICKEN, level);
				MemoryHooks.killed(p, chicken, level.damageSources().playerAttack(p));
				MemoryHooks.killed(p, new ArmorStand(EntityTypes.ARMOR_STAND, level), level.damageSources().playerAttack(p));
				helper.assertValueEqual(MemoryHooks.pending(p, MemoryCounter.KILLS), 21, Component.literal("a chicken and an armor stand are no kills"));
				MemoryHooks.killed(p, victim, level.damageSources().playerAttack(p));
				helper.assertValueEqual(MemoryHooks.pending(p, MemoryCounter.KILLS), 22, Component.literal("a player is a kill"));
			} finally {
				MemoryHooks.setClock(before);
				spawned.forEach(Entity::discard);
				done(p);
				done(victim);
			}
		}, "dry_wind");
		helper.succeed();
	}

	@GameTest
	public void copiedSwordsShareOneBatchAndKillLimit(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			FakePlayer player = ManaTestUtil.survivor(helper);
			ServerLevel level = helper.getLevel();
			DamageSource attack = level.damageSources().playerAttack(player);
			long[] clock = {75_000};
			var before = MemoryHooks.setClock(server -> clock[0]);
			try {
				ItemStack original = TestUtil.master(helper, "dry_wind", player.nameAndId(), 1);
				ItemStack copy = original.copy();
				player.getInventory().setItem(0, original);
				player.getInventory().setItem(1, copy);
				for (int i = 0; i < 40; i++) {
					player.getInventory().setSelectedSlot(i % 2);
					MemoryHooks.killed(player, new Zombie(EntityTypes.ZOMBIE, level), attack);
				}
				helper.assertValueEqual(MemoryHooks.pending(player, MemoryCounter.KILLS), 20, Component.literal("copies share one burst"));
				helper.assertValueEqual(count(original, MemoryCounter.KILLS) + count(copy, MemoryCounter.KILLS), 0,
					Component.literal("both stacks still await the batch"));
				MemoryHooks.flush(player, true);
				MemoryHooks.flush(player, true);
				helper.assertValueEqual(count(original, MemoryCounter.KILLS) + count(copy, MemoryCounter.KILLS), 20,
					Component.literal("the batch was written once across the two stacks"));
				clock[0] += 300;
				for (int slot = 0; slot < 2; slot++) {
					player.getInventory().setSelectedSlot(slot);
					MemoryHooks.killed(player, new Zombie(EntityTypes.ZOMBIE, level), attack);
				}
				helper.assertValueEqual(MemoryHooks.pending(player, MemoryCounter.KILLS), 1, Component.literal("one token refills after 15 seconds"));
			} finally {
				MemoryHooks.setClock(before);
				done(player);
			}
		}, "dry_wind");
		helper.succeed();
	}

	// Змееуст: a bucket of 20, one back every 10 s; the same target at most 3 times among the last 8; a chicken is no target
	@GameTest
	public void bowBucketAndTargets(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			FakePlayer p = ManaTestUtil.survivor(helper);
			ServerLevel level = helper.getLevel();
			long[] clock = {90_000};
			var before = MemoryHooks.setClock(server -> clock[0]);
			try {
				hand(p, TestUtil.master(helper, "snake_tongue", p.nameAndId(), 1));
				Zombie first = new Zombie(EntityTypes.ZOMBIE, level);
				for (int i = 0; i < 5; i++) shoot(p, first);
				helper.assertValueEqual(MemoryHooks.pending(p, MemoryCounter.ARROWS_LANDED), MemoryHooks.SAME_VICTIM_MAX, Component.literal("five arrows into one target count three"));
				// Eight other targets push the first one out of the last eight
				for (int i = 0; i < MemoryHooks.VICTIMS_KEPT; i++) shoot(p, new Zombie(EntityTypes.ZOMBIE, level));
				shoot(p, first);
				helper.assertValueEqual(MemoryHooks.pending(p, MemoryCounter.ARROWS_LANDED), 3 + 8 + 1, Component.literal("the first target counts again after eight others"));
				// A chicken is no target; the arrows in the air do not eat the bucket
				shoot(p, new Chicken(EntityTypes.CHICKEN, level));
				helper.assertValueEqual(MemoryHooks.pending(p, MemoryCounter.ARROWS_LANDED), 12, Component.literal("a chicken"));
				// The bucket: twenty in all, then one every ten seconds
				for (int i = 0; i < 12; i++) shoot(p, new Zombie(EntityTypes.ZOMBIE, level));
				helper.assertValueEqual(MemoryHooks.pending(p, MemoryCounter.ARROWS_LANDED), MemoryHooks.SNAKE_TONGUE_BURST, Component.literal("twenty in the bucket"));
				clock[0] += MemoryHooks.SNAKE_TONGUE_REFILL - REFILL_SLACK;
				shoot(p, new Zombie(EntityTypes.ZOMBIE, level));
				helper.assertValueEqual(MemoryHooks.pending(p, MemoryCounter.ARROWS_LANDED), 20, Component.literal("9.95 seconds"));
				clock[0] += REFILL_SLACK;
				shoot(p, new Zombie(EntityTypes.ZOMBIE, level));
				helper.assertValueEqual(MemoryHooks.pending(p, MemoryCounter.ARROWS_LANDED), 21, Component.literal("10 seconds: one back"));
				// A refused arrow (same target) takes no token: a token waits for the next different target
				clock[0] += MemoryHooks.SNAKE_TONGUE_REFILL;
				Zombie sameOne = new Zombie(EntityTypes.ZOMBIE, level);
				for (int i = 0; i < 4; i++) shoot(p, sameOne);
				helper.assertValueEqual(MemoryHooks.pending(p, MemoryCounter.ARROWS_LANDED), 21 + 1, Component.literal("a bucket with one token, the target counts once"));
			} finally {
				MemoryHooks.setClock(before);
				done(p);
			}
		}, "snake_tongue");
		helper.succeed();
	}

	// An arrow of the player lands on the victim (the event the damage hook fires)
	private static void shoot(FakePlayer p, LivingEntity victim) {
		ServerLevel level = (ServerLevel) p.level();
		Arrow arrow = new Arrow(level, p, new ItemStack(Items.ARROW), new ItemStack(Items.BOW));
		MemoryHooks.damageDealt(victim, level.damageSources().arrow(arrow, p), 1.0F);
	}

	// One simulated second at 20 ticks: the clock moves, the view turns when asked
	private static void tickSecond(ServerPlayer p, long[] clock, boolean turn) {
		if (turn) p.setYRot(p.getYRot() + 10.0F);
		MemoryHooks.second(p);
		clock[0] += 20;
	}

	// Ночница: a minute needs 12 active seconds (the view turned, an attack, a break); an AFK helmet counts nothing
	@GameTest
	public void helmetNeedsActiveSeconds(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			FakePlayer p = ManaTestUtil.survivor(helper);
			ServerLevel level = helper.getLevel();
			long[] clock = {120_000};
			var before = MemoryHooks.setClock(server -> clock[0]);
			Zombie zombie = helper.spawnWithNoFreeWill(EntityTypes.ZOMBIE, new BlockPos(4, 1, 4));
			try {
				ItemStack helmet = TestUtil.master(helper, "night_hag", p.nameAndId(), 1);
				p.setItemSlot(EquipmentSlot.HEAD, helmet);
				tickSecond(p, clock, false);
				// A minute of standing in the helmet: nothing
				for (int i = 1; i < 60; i++) tickSecond(p, clock, false);
				helper.assertValueEqual(minutes(p, helmet), 0, Component.literal("an AFK minute"));
				// 11 turns in a minute: not enough; 12: a minute
				minute(p, clock, 11);
				helper.assertValueEqual(minutes(p, helmet), 0, Component.literal("11 active seconds"));
				minute(p, clock, 12);
				helper.assertValueEqual(minutes(p, helmet), 1, Component.literal("12 active seconds"));
				// Looking around is a turn; an attack every second is activity too; a break as well
				for (int i = 0; i < 60; i++) {
					if (i < 12) AttackEntityCallback.EVENT.invoker().interact(p, level, InteractionHand.MAIN_HAND, zombie, null);
					tickSecond(p, clock, false);
				}
				helper.assertValueEqual(minutes(p, helmet), 2, Component.literal("twelve attacks, the view still"));
				for (int i = 0; i < 60; i++) {
					if (i < 11) AttackEntityCallback.EVENT.invoker().interact(p, level, InteractionHand.MAIN_HAND, zombie, null);
					tickSecond(p, clock, false);
				}
				helper.assertValueEqual(minutes(p, helmet), 2, Component.literal("eleven attacks"));
				// A small shake of the view (2 degrees) is no turn
				for (int i = 0; i < 60; i++) {
					p.setYRot(p.getYRot() + (i % 2 == 0 ? 2.0F : -2.0F));
					tickSecond(p, clock, false);
				}
				helper.assertValueEqual(minutes(p, helmet), 2, Component.literal("a 2 degree jitter"));
			} finally {
				MemoryHooks.setClock(before);
				zombie.discard();
				done(p);
			}
		}, "night_hag");
		helper.succeed();
	}

	// Minutes counted so far: written into the stack (the clock jumps by 20 ticks a second, so flushes come due) and waiting
	private static int minutes(ServerPlayer p, ItemStack stack) {
		return count(stack, MemoryCounter.MINUTES_WORN) + MemoryHooks.pending(p, MemoryCounter.MINUTES_WORN);
	}

	private static int travelled(ServerPlayer p, ItemStack stack) {
		return count(stack, MemoryCounter.MINUTES_TRAVELLED) + MemoryHooks.pending(p, MemoryCounter.MINUTES_TRAVELLED);
	}

	// A minute of seconds in which only the first `active` after the first turn the view
	private static void minute(ServerPlayer p, long[] clock, int active) {
		for (int i = 0; i < 60; i++) tickSecond(p, clock, i < active);
	}

	// Буревестник: a minute needs 12 active seconds as well; a boat or a minecart is no walking, a horse is
	@GameTest
	public void leggingsNeedActivityAndNoVehicle(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			TestUtil.Connected c = TestUtil.connect(helper);
			ServerPlayer p = loaded(c);
			long[] clock = {150_000};
			var before = MemoryHooks.setClock(server -> clock[0]);
			Entity boat = helper.spawn(EntityTypes.OAK_BOAT, new Vec3(3.5, 1.0, 3.5));
			Entity cart = helper.spawn(EntityTypes.MINECART, new Vec3(5.5, 1.0, 3.5));
			Entity horse = helper.spawn(EntityTypes.HORSE, new Vec3(6.5, 1.0, 5.5));
			try {
				ItemStack leggings = TestUtil.master(helper, "storm_petrel", p.nameAndId(), 1);
				p.setItemSlot(EquipmentSlot.LEGS, leggings);
				tickSecond(p, clock, false);
				// 120 blocks in a minute on foot, the view held still: AFK
				Vec3 start = p.position();
				for (int i = 1; i < 60; i++) {
					p.setPos(start.x + 2.0 * i, start.y, start.z);
					tickSecond(p, clock, false);
				}
				helper.assertValueEqual(travelled(p, leggings), 0, Component.literal("120 blocks with the view still"));
				walkMinute(p, clock, 20);
				helper.assertValueEqual(travelled(p, leggings), 1, Component.literal("120 blocks and an active minute"));
				// The same on a boat and in a minecart
				for (Entity vehicle : List.of(boat, cart)) {
					p.startRiding(vehicle, true, false);
					helper.assertTrue(p.isPassenger(), "riding " + vehicle.getType());
					walkMinute(p, clock, 60);
					p.stopRiding();
					helper.assertValueEqual(travelled(p, leggings), 1, Component.literal("a ride on " + vehicle.getType() + " is no walk"));
				}
				// On a horse the ride is travel
				p.startRiding(horse, true, false);
				helper.assertTrue(p.isPassenger(), "riding the horse");
				walkMinute(p, clock, 60);
				p.stopRiding();
				helper.assertValueEqual(travelled(p, leggings), 2, Component.literal("a ride on a horse counts"));
			} finally {
				MemoryHooks.setClock(before);
				p.stopRiding();
				boat.discard();
				cart.discard();
				horse.discard();
				MemoryHooks.release(p.getUUID());
				c.leave();
			}
		}, "storm_petrel");
		helper.succeed();
	}

	// A minute of 2 blocks a second in which the first `turns` seconds turn the view
	private static void walkMinute(ServerPlayer p, long[] clock, int turns) {
		Vec3 from = p.position();
		for (int i = 0; i < 60; i++) {
			p.setPos(from.x + 2.0 * (i + 1), from.y, from.z);
			tickSecond(p, clock, i < turns);
		}
	}

	// Бурелом: a 2x2 trunk is one tree; a tree a block apart is the same trunk, a tree further off is another; later it counts again
	@GameTest
	public void trunkOfFourCountsOnce(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			FakePlayer p = ManaTestUtil.survivor(helper);
			ServerLevel level = helper.getLevel();
			long[] clock = {180_000};
			var before = MemoryHooks.setClock(server -> clock[0]);
			try {
				hand(p, TestUtil.master(helper, "windfall", p.nameAndId(), 1));
				for (int x = 1; x <= 6; x++) {
					for (int z = 4; z <= 5; z++) {
						level.setBlockAndUpdate(at(helper, x, 1, z), Blocks.DIRT.defaultBlockState());
						for (int y = 2; y <= 3; y++) level.setBlockAndUpdate(at(helper, x, y, z), Blocks.OAK_LOG.defaultBlockState());
					}
				}
				for (int x = 1; x <= 2; x++) {
					for (int z = 4; z <= 5; z++) {
						for (int y = 2; y <= 3; y++) p.gameMode.destroyBlock(at(helper, x, y, z));
					}
				}
				helper.assertValueEqual(MemoryHooks.pending(p, MemoryCounter.TREES_FELLED), 1, Component.literal("a 2x2 trunk is one tree"));
				// Three blocks away: another tree
				for (int y = 2; y <= 3; y++) p.gameMode.destroyBlock(at(helper, 5, y, 4));
				helper.assertValueEqual(MemoryHooks.pending(p, MemoryCounter.TREES_FELLED), 2, Component.literal("a tree three blocks off"));
				// Beside that one, at once: the same trunk
				for (int y = 2; y <= 3; y++) p.gameMode.destroyBlock(at(helper, 6, y, 4));
				helper.assertValueEqual(MemoryHooks.pending(p, MemoryCounter.TREES_FELLED), 2, Component.literal("a log beside a counted one"));
				// Ten seconds later it is another tree
				clock[0] += MemoryHooks.TRUNK_TICKS;
				for (int y = 2; y <= 3; y++) p.gameMode.destroyBlock(at(helper, 6, y, 5));
				helper.assertValueEqual(MemoryHooks.pending(p, MemoryCounter.TREES_FELLED), 3, Component.literal("the same place after ten seconds"));
			} finally {
				MemoryHooks.setClock(before);
				done(p);
			}
		}, "windfall");
		helper.succeed();
	}

	// A piston carries the placed mark with the block; a natural block pushed stays natural; a chain keeps all its marks
	@GameTest(maxTicks = 80)
	public void pistonKeepsThePlacedMark(GameTestHelper helper) {
		FakePlayer p = ManaTestUtil.survivor(helper);
		ServerLevel level = helper.getLevel();
		// The unit: two placed blocks in a row pushed east by one, one natural between them stays unmarked
		BlockPos a = at(helper, 1, 1, 1);
		BlockPos b = at(helper, 2, 1, 1);
		BlockPos c = at(helper, 3, 1, 1);
		PlacedBlocks.placed(p, level, a);
		PlacedBlocks.placed(p, level, b);
		PlacedBlocks.moved(level, List.of(a, b, c), Direction.EAST);
		helper.assertTrue(!PlacedBlocks.contains(level, a) && PlacedBlocks.contains(level, b) && PlacedBlocks.contains(level, c), "a chain keeps its marks");
		helper.assertValueEqual(PlacedBlocks.size(p.getUUID()), 2, Component.literal("and the ring has two"));
		PlacedBlocks.release(p.getUUID());
		// The real thing: a piston pushes a placed ore (z=3) and a natural one (z=5) one block east
		TestUtil.withMasters(helper, () -> {
			for (int z : new int[] {3, 5}) {
				helper.setBlock(1, 1, z, Blocks.PISTON.defaultBlockState().setValue(PistonBaseBlock.FACING, Direction.EAST));
				level.setBlockAndUpdate(at(helper, 2, 1, z), Blocks.DIAMOND_ORE.defaultBlockState());
			}
			PlacedBlocks.placed(p, level, at(helper, 2, 1, 3));
			helper.setBlock(0, 1, 3, Blocks.REDSTONE_BLOCK);
			helper.setBlock(0, 1, 5, Blocks.REDSTONE_BLOCK);
			helper.runAfterDelay(30, () -> TestUtil.withMasters(helper, () -> {
				try {
					hand(p, TestUtil.master(helper, "great_serpent", p.nameAndId(), 1));
					helper.assertBlockPresent(Blocks.DIAMOND_ORE, 3, 1, 3);
					helper.assertBlockPresent(Blocks.DIAMOND_ORE, 3, 1, 5);
					helper.assertTrue(PlacedBlocks.contains(level, at(helper, 3, 1, 3)) && !PlacedBlocks.contains(level, at(helper, 2, 1, 3)),
						"the mark went with the placed ore");
					helper.assertFalse(PlacedBlocks.contains(level, at(helper, 3, 1, 5)), "the natural ore stayed natural");
					p.gameMode.destroyBlock(at(helper, 3, 1, 3));
					helper.assertValueEqual(MemoryHooks.pending(p, MemoryCounter.ORES_MINED), 0, Component.literal("a pushed placed ore counts nothing"));
					p.gameMode.destroyBlock(at(helper, 3, 1, 5));
					helper.assertValueEqual(MemoryHooks.pending(p, MemoryCounter.ORES_MINED), 1, Component.literal("a pushed natural ore counts once"));
				} finally {
					done(p);
					clearBlocks(helper);
				}
				helper.succeed();
			}, "great_serpent"));
		}, "great_serpent");
	}

	private static void clearBlocks(GameTestHelper helper) {
		for (int x = 0; x < 8; x++) {
			for (int y = 1; y < 6; y++) {
				for (int z = 0; z < 8; z++) helper.setBlock(x, y, z, Blocks.AIR);
			}
		}
	}
}
