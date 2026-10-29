package dev.veldar.test;

import java.util.List;

import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ClientboundSoundPacket;
import net.minecraft.network.protocol.game.ServerboundPlayerLoadedPacket;
import net.minecraft.network.protocol.game.ClientboundSystemChatPacket;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.damagesource.DamageSource;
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
 * The game events that make the masters remember (0.2.14, MemoryHooks): a source per master, the refusals (stranger, twin,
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
				BlockBreaker.forget();
				done(p);
			}
		}, "earth_rumble");
		helper.succeed();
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
				for (int i = 0; i < 59; i++) MemoryHooks.second(p);
				helper.assertValueEqual(MemoryHooks.pending(p, MemoryCounter.MINUTES_WORN), 0, Component.literal("59 seconds"));
				MemoryHooks.second(p);
				helper.assertValueEqual(MemoryHooks.pending(p, MemoryCounter.MINUTES_WORN), 1, Component.literal("the sixtieth"));
				for (int i = 0; i < 120; i++) MemoryHooks.second(p);
				helper.assertValueEqual(MemoryHooks.pending(p, MemoryCounter.MINUTES_WORN), 3, Component.literal("two more minutes"));
				p.setItemSlot(EquipmentSlot.HEAD, ItemStack.EMPTY);
				p.getInventory().setItem(12, helmet);
				for (int i = 0; i < 59; i++) MemoryHooks.second(p);
				p.getInventory().setItem(12, ItemStack.EMPTY);
				p.setItemSlot(EquipmentSlot.HEAD, helmet);
				for (int i = 0; i < 59; i++) MemoryHooks.second(p);
				helper.assertValueEqual(MemoryHooks.pending(p, MemoryCounter.MINUTES_WORN), 3, Component.literal("a helmet off in between restarts the minute"));
				// In the hand it is a plain item
				p.setItemSlot(EquipmentSlot.HEAD, ItemStack.EMPTY);
				hand(p, helmet);
				for (int i = 0; i < 120; i++) MemoryHooks.second(p);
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
				for (int i = 0; i < 60; i++) MemoryHooks.second(p);
				helper.assertValueEqual(MemoryHooks.pending(p, MemoryCounter.MINUTES_TRAVELLED), 0, Component.literal("a minute of standing"));
				// 1.5 blocks a second is 90 in a minute: too little
				for (int i = 0; i < 60; i++) {
					p.setPos(start.x + 1.5 * (i + 1), start.y, start.z);
					MemoryHooks.second(p);
				}
				helper.assertValueEqual(MemoryHooks.pending(p, MemoryCounter.MINUTES_TRAVELLED), 0, Component.literal("90 blocks"));
				// 2 blocks a second is 120
				Vec3 from = p.position();
				for (int i = 0; i < 60; i++) {
					p.setPos(from.x + 2.0 * (i + 1), from.y, from.z);
					MemoryHooks.second(p);
				}
				helper.assertValueEqual(MemoryHooks.pending(p, MemoryCounter.MINUTES_TRAVELLED), 1, Component.literal("120 blocks"));
				// One jump of 1000 blocks and then standing: a teleport adds nothing
				p.setPos(from.x + 1000.0, from.y, from.z);
				for (int i = 0; i < 60; i++) MemoryHooks.second(p);
				helper.assertValueEqual(MemoryHooks.pending(p, MemoryCounter.MINUTES_TRAVELLED), 1, Component.literal("a teleport is not a walk"));
				p.setItemSlot(EquipmentSlot.LEGS, ItemStack.EMPTY);
				p.getInventory().setItem(12, leggings);
				Vec3 away = p.position();
				for (int i = 0; i < 60; i++) {
					p.setPos(away.x + 3.0 * (i + 1), away.y, away.z);
					MemoryHooks.second(p);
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

	// A stranger's stack, a twin, a blank and a player in creative remember nothing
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

				ItemStack twin = TestUtil.master(helper, "night_hag", p.nameAndId(), 1);
				TestUtil.master(helper, "night_hag", p.nameAndId(), 1);
				p.setItemSlot(EquipmentSlot.HEAD, twin);
				for (int i = 0; i < 120; i++) MemoryHooks.second(p);
				helper.assertValueEqual(MemoryHooks.pending(p, MemoryCounter.MINUTES_WORN), 0, Component.literal("a twin helmet"));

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
	 * the drip flags are worked out against the new line. 10 + 8 (rite) + 9 = 27, and more counting does not pass it.
	 */
	@GameTest
	public void tierRiseGrowsTheReserve(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			FakePlayer p = ManaTestUtil.survivor(helper);
			try (ManaTestUtil.Rig rig = new ManaTestUtil.Rig()) {
				p.setItemSlot(EquipmentSlot.CHEST, TestUtil.master(helper, "iron_heart", p.nameAndId(), 1));
				ItemStack pick = hand(p, TestUtil.master(helper, "great_serpent", p.nameAndId(), 1));
				ManaService.fill(p);
				helper.assertValueEqual(ManaRules.reserve(p), 10, Component.literal("the birth reserve"));
				// 380 is over the line of 10 (3.00) and under the line of 13 (3.90)
				ManaService.set(p, 380);
				helper.assertFalse(DripService.isWeak(p, TestUtil.id("heavy_hit")), "full strength at 3.80 of 10");
				rig.clear();
				rise(p, 99);
				helper.assertValueEqual(ManaRules.reserve(p), 10, Component.literal("99 ores: still tier 0"));
				rise(p, 1);
				helper.assertValueEqual(ManaRules.reserve(p), 13, Component.literal("100 ores: tier 1 adds 3"));
				helper.assertTrue(rig.payloads().stream().anyMatch(payload -> payload.maxCenti() == 1300), "the client was told the size 13 at once");
				helper.assertTrue(DripService.isWeak(p, TestUtil.id("heavy_hit")), "3.80 is under the new line 3.90: weak");
				helper.assertValueEqual(ManaService.centi(p), 380, Component.literal("the Ether itself is not raised"));

				p.setAttached(VeldarAttachments.MANA_GROWTH, new ManaGrowth(true, false, false, false));
				rise(p, 900);
				helper.assertValueEqual(ManaRules.reserve(p), 10 + 8 + 6, Component.literal("1000 ores: tier 2"));
				rise(p, 4000);
				helper.assertValueEqual(ManaRules.reserve(p), 27, Component.literal("5000 ores: tier 3, 10 + 8 + 9"));
				rise(p, 100_000);
				helper.assertValueEqual(ManaRules.reserve(p), 27, Component.literal("the memory cap holds"));
				helper.assertValueEqual(ManaRules.items(p), 9, Component.literal("items give at most 9"));
				p.getInventory().setItem(21, ManaTestUtil.tiered(helper, "dry_wind", p.nameAndId(), 1, 3));
				helper.assertValueEqual(ManaRules.reserve(p), 27, Component.literal("two tier-3 items are the best one, not the sum"));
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
}
