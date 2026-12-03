package dev.veldar.test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import net.minecraft.commands.arguments.EntityAnchorArgument;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.particles.DustParticleOptions;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ClientboundLevelParticlesPacket;
import net.minecraft.network.protocol.game.ClientboundSoundPacket;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.monster.zombie.Zombie;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.RotatedPillarBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.portal.TeleportTransition;
import net.minecraft.world.phys.Vec3;

import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.gametest.v1.GameTest;

import dev.veldar.Veldar;
import dev.veldar.cooldown.CooldownService;
import dev.veldar.data.MasterEntry;
import dev.veldar.data.MasterRegistry;
import dev.veldar.mana.ManaService;
import dev.veldar.power.KeyPressHandler;
import dev.veldar.power.PowerKey;
import dev.veldar.windfall.Side;
import dev.veldar.windfall.TreeScan;
import dev.veldar.windfall.Undercut;

/**
 * Подруб (0.2.11), the side and the fall: which of the eight sides the tree takes (the one most away from the player, the first
 * free in the order of a tie), what blocks a side (every living thing that is not an enemy, players and the owner too,
 * a cell with no ground, water, the world's edge) and what does not (enemies, the dead, spectators), where a log lands
 * (the first free cell from one over the stump to two under it that rests on a solid block), and everything that can happen to a
 * fall on its way (a log broken, a cell built on, a creature in a cell, enemies under a log, the owner gone, the server
 * stopping), then the quicker chop of the owner's own logs and the sound of the toggle. The break itself is in UndercutGameTest.
 */
public class UndercutFallGameTest {
	private static final Identifier UNDERCUT = TestUtil.id("undercut");
	private static final Identifier CRUSH = TestUtil.id("windfall");
	private static final Identifier UNDERCUT_MASTER = TestUtil.id("windfall");

	private interface Case {
		void run(WindfallScene s);
	}

	private static void scene(GameTestHelper helper, Case body) {
		TestUtil.withMasters(helper, () -> {
			try (WindfallScene s = new WindfallScene(helper)) {
				body.run(s);
			}
		}, "windfall");
	}

	private static Undercut.Plan plan(WindfallScene s, BlockPos base) {
		TreeScan.Trunk trunk = TreeScan.scan(s.level, base, Undercut.rules());
		return trunk == null ? null : Undercut.choose(s.level, s.player(), trunk);
	}

	private static List<BlockPos> logCells(WindfallScene s, int fromX, int toX, int y, int z) {
		List<BlockPos> out = new ArrayList<>();
		for (int x = fromX; x <= toX; x++) {
			if (s.get(x, y, z).is(Blocks.OAK_LOG)) out.add(s.at(x, y, z));
		}
		return out;
	}

	// ----- The side

	/**
	 * The eight sides by where the player stands: the trunk lies on the one most away from him (Minecraft's north is -Z, east
	 * +X), and a player in between takes the nearer of the two.
	 */
	@GameTest(skyAccess = true, padding = 4)
	public void theTreeLiesAwayFromThePlayer(GameTestHelper helper) {
		scene(helper, s -> {
			BlockPos base = s.tree();
			// {x, z of the player, the side}: the trunk is at x 3, z 3
			Object[][] table = {
				{3.5, 6.5, Side.NORTH}, {0.5, 6.5, Side.NORTH_EAST}, {0.5, 3.5, Side.EAST}, {0.5, 0.5, Side.SOUTH_EAST},
				{3.5, 0.5, Side.SOUTH}, {6.5, 0.5, Side.SOUTH_WEST}, {6.5, 3.5, Side.WEST}, {6.5, 6.5, Side.NORTH_WEST},
				{0.5, 4.5, Side.EAST}, {0.5, 5.5, Side.NORTH_EAST}, {2.5, 6.5, Side.NORTH}, {4.5, 0.5, Side.SOUTH}, {6.5, 2.5, Side.WEST}};
			for (Object[] row : table) {
				s.stand((double) row[0], (double) row[1]);
				Undercut.Plan plan = plan(s, base);
				helper.assertTrue(plan != null, "a side is free");
				helper.assertValueEqual(plan.side(), (Side) row[2], Component.literal("the player at " + row[0] + " " + row[1]));
			}
		});
		helper.succeed();
	}

	/** Standing on the trunk's own column, the way he looks decides. */
	@GameTest(skyAccess = true, padding = 4)
	public void onTheTrunkTheLookDecides(GameTestHelper helper) {
		scene(helper, s -> {
			BlockPos base = s.tree();
			s.stand(3.5, 3.5);
			s.player().setYRot(90.0F);
			s.player().setXRot(0.0F);
			helper.assertValueEqual(plan(s, base).side(), Side.WEST, Component.literal("looking west"));
			s.player().setYRot(0.0F);
			helper.assertValueEqual(plan(s, base).side(), Side.SOUTH, Component.literal("looking south"));
			s.player().setYRot(180.0F);
			helper.assertValueEqual(plan(s, base).side(), Side.NORTH, Component.literal("looking north"));
		});
		helper.succeed();
	}

	/** The logs lie along the line: x for east and west, z for north and south, and on a diagonal along the larger part of the way away. */
	@GameTest(skyAccess = true, padding = 4)
	public void theLogsLieAlongTheLine(GameTestHelper helper) {
		scene(helper, s -> {
			BlockPos base = s.tree();
			Object[][] table = {
				{0.5, 3.5, Direction.Axis.X}, {6.5, 3.5, Direction.Axis.X}, {3.5, 6.5, Direction.Axis.Z}, {3.5, 0.5, Direction.Axis.Z},
				{0.5, 5.5, Direction.Axis.X}, {1.5, 6.5, Direction.Axis.Z}, {6.5, 0.5, Direction.Axis.X}, {5.5, 0.0, Direction.Axis.Z}};
			for (Object[] row : table) {
				s.stand((double) row[0], (double) row[1]);
				helper.assertValueEqual(plan(s, base).axis(), (Direction.Axis) row[2], Component.literal("the player at " + row[0] + " " + row[1]));
			}
		});
		// ...and the logs that land take it
		scene(helper, s -> {
			BlockPos base = s.tree();
			s.stand(1.5, 6.5);
			s.owner.sent();
			helper.assertFalse(s.chop(base), "taken");
			s.finish();
			for (int i = 1; i <= 5; i++) {
				BlockState log = s.get(3 + i, 1, 3 - i);
				helper.assertTrue(log.is(Blocks.OAK_LOG) && log.getValue(RotatedPillarBlock.AXIS) == Direction.Axis.Z, "a diagonal cell " + i + " with a log along z: " + log);
			}
			helper.assertValueEqual(s.logs(), 5, Component.literal("five logs"));
		});
		helper.succeed();
	}

	/** Every creature that is no enemy blocks the side it stands on: the player is sent the other way. */
	@GameTest(skyAccess = true, padding = 4)
	public void aCreatureThatIsNoEnemyBlocksTheSide(GameTestHelper helper) {
		List<EntityType<? extends LivingEntity>> blockers = List.of(EntityTypes.VILLAGER, EntityTypes.COW, EntityTypes.WOLF, EntityTypes.IRON_GOLEM,
			EntityTypes.ARMOR_STAND, EntityTypes.WARDEN, EntityTypes.WITHER);
		for (EntityType<? extends LivingEntity> type : blockers) {
			scene(helper, s -> {
				BlockPos base = s.tree();
				helper.assertValueEqual(plan(s, base).side(), Side.EAST, Component.literal("free: east"));
				// A golem is 1.4 wide: it stands at the end of the line, where it blocks no other
				s.spawn(type, type == EntityTypes.IRON_GOLEM ? 8.5 : 5.5, 3.5);
				helper.assertValueEqual(plan(s, base).side(), Side.NORTH_EAST, Component.literal(type.toShortString() + " on the line: the next side, north-east first of a tie"));
			});
		}
		// Another player blocks it as well, and so a sleeping or a standing one alike
		scene(helper, s -> {
			BlockPos base = s.tree();
			s.add(7.5, 3.5);
			helper.assertValueEqual(plan(s, base).side(), Side.NORTH_EAST, Component.literal("a player in the fourth cell"));
		});
		helper.succeed();
	}

	/** Enemies are not in the way (the log lands on them), nor a spectator, nor something that stands beside the line or over it. */
	@GameTest(skyAccess = true, padding = 4)
	public void enemiesAndSpectatorsDoNotBlock(GameTestHelper helper) {
		for (EntityType<? extends LivingEntity> type : List.of(EntityTypes.ZOMBIE, EntityTypes.SKELETON, EntityTypes.CREEPER, EntityTypes.SPIDER, EntityTypes.PIGLIN)) {
			scene(helper, s -> {
				BlockPos base = s.tree();
				s.spawn(type, 5.5, 3.5);
				helper.assertValueEqual(plan(s, base).side(), Side.EAST, Component.literal(type.toShortString() + " is an enemy: no obstacle"));
			});
		}
		scene(helper, s -> {
			BlockPos base = s.tree();
			ServerPlayer watcher = s.add(5.5, 3.5).player();
			watcher.setGameMode(net.minecraft.world.level.GameType.SPECTATOR);
			helper.assertValueEqual(plan(s, base).side(), Side.EAST, Component.literal("a spectator is no obstacle"));
		});
		scene(helper, s -> {
			BlockPos base = s.tree();
			s.spawn(EntityTypes.COW, 5.5, 4.5);
			s.spawn(EntityTypes.COW, 5.5, 2.5);
			helper.assertValueEqual(plan(s, base).side(), Side.EAST, Component.literal("a cow beside the line"));
			// The cell above counts, but not the cell over that
			s.spawn(EntityTypes.ARMOR_STAND, 6.5, 2.0, 3.5);
			helper.assertValueEqual(plan(s, base).side(), Side.EAST, Component.literal("a stand whose feet are two blocks over the landing cell stands over the line"));
			s.spawn(EntityTypes.ARMOR_STAND, 7.5, 1.0, 3.5);
			helper.assertValueEqual(plan(s, base).side(), Side.NORTH_EAST, Component.literal("a stand in the cell above the landing cell is in the way"));
		});
		helper.succeed();
	}

	/** With a creature in the first cell of each of the eight lines the tree has no side: the break is vanilla and costs nothing. */
	@GameTest(skyAccess = true, padding = 4)
	public void noFreeSideIsChoppedAsUsual(GameTestHelper helper) {
		scene(helper, s -> {
			BlockPos base = s.tree();
			for (Side side : Side.values()) s.spawn(EntityTypes.COW, 3.5 + side.dx, 3.5 + side.dz);
			helper.assertTrue(plan(s, base) == null, "no side");
			UndercutGameTest.assertVanilla(helper, s, base, "a cow on every side");
		});
		helper.succeed();
	}

	/**
	 * The owner is no enemy of his own tree: with a cow on the first cell of every other line, his own standing on the east line
	 * leaves no side and the break is vanilla; the same tree falls east once he steps away.
	 */
	@GameTest(skyAccess = true, padding = 4)
	public void theOwnerOnALineBlocksItToo(GameTestHelper helper) {
		scene(helper, s -> {
			BlockPos base = s.tree();
			for (Side side : Side.values()) {
				if (side != Side.EAST) s.spawn(EntityTypes.COW, 3.5 + side.dx, 3.5 + side.dz);
			}
			s.stand(5.5, 3.5);
			helper.assertTrue(plan(s, base) == null, "the owner in the second cell of the only line without a cow: no side");
			s.stand(0.5, 3.5);
			Undercut.Plan free = plan(s, base);
			helper.assertTrue(free != null && free.side() == Side.EAST, "and east once he stands west of the tree: " + (free == null ? null : free.side()));
			s.stand(5.5, 3.5);
			UndercutGameTest.assertVanilla(helper, s, base, "the owner on the only line");
		});
		helper.succeed();
	}

	// ----- The landing cells

	@GameTest(skyAccess = true, padding = 4)
	public void theLogsLandOnTheGround(GameTestHelper helper) {
		scene(helper, s -> {
			BlockPos base = s.tree();
			Undercut.Plan flat = plan(s, base);
			for (int i = 1; i <= 5; i++) helper.assertValueEqual(flat.ys()[i], base.getY(), Component.literal("a flat line, cell " + i));
		});
		// A block in the way: the log lies on top of it
		scene(helper, s -> {
			BlockPos base = s.tree();
			s.set(4, 1, 3, Blocks.STONE);
			Undercut.Plan hill = plan(s, base);
			helper.assertValueEqual(hill.side(), Side.EAST, Component.literal("a step is no reason to turn"));
			helper.assertValueEqual(hill.ys()[1], base.getY() + 1, Component.literal("on the stone"));
			helper.assertValueEqual(hill.ys()[2], base.getY(), Component.literal("and level again"));
		});
		// A plant is lain on, in its place
		scene(helper, s -> {
			BlockPos base = s.tree();
			s.put(5, 1, 3, Blocks.SHORT_GRASS);
			s.put(6, 1, 3, Blocks.SNOW);
			Undercut.Plan grass = plan(s, base);
			helper.assertValueEqual(grass.ys()[2], base.getY(), Component.literal("a log lies where grass grows"));
			helper.assertValueEqual(grass.ys()[3], base.getY(), Component.literal("and where a layer of snow lies"));
		});
		// A dip of one block is followed down
		scene(helper, s -> {
			BlockPos base = s.tree();
			s.put(6, 0, 3, Blocks.AIR);
			s.put(6, -1, 3, Blocks.STONE);
			try {
				Undercut.Plan dip = plan(s, base);
				helper.assertValueEqual(dip.side(), Side.EAST, Component.literal("a dip of one is no reason to turn"));
				helper.assertValueEqual(dip.ys()[3], base.getY() - 1, Component.literal("the log lies in the dip"));
			} finally {
				s.put(6, -1, 3, Blocks.AIR);
			}
		});
		// A hole with no ground within two blocks, water, and a drop of three: the line is no line
		scene(helper, s -> {
			BlockPos base = s.tree();
			s.put(6, 0, 3, Blocks.AIR);
			helper.assertValueEqual(plan(s, base).side(), Side.NORTH_EAST, Component.literal("no ground in the third cell: the next side"));
		});
		scene(helper, s -> {
			BlockPos base = s.tree();
			s.put(5, 1, 3, Blocks.WATER);
			helper.assertValueEqual(plan(s, base).side(), Side.NORTH_EAST, Component.literal("water in the second cell: never a fluid"));
		});
		scene(helper, s -> {
			BlockPos base = s.tree();
			s.put(5, 1, 3, Blocks.LAVA);
			helper.assertValueEqual(plan(s, base).side(), Side.NORTH_EAST, Component.literal("lava on the line"));
		});
		// A block with an entity is not a cell
		scene(helper, s -> {
			BlockPos base = s.tree();
			s.put(5, 1, 3, Blocks.CHEST);
			Undercut.Plan chest = plan(s, base);
			helper.assertValueEqual(chest.side(), Side.EAST, Component.literal("a chest is built over"));
			helper.assertValueEqual(chest.ys()[2], base.getY() + 1, Component.literal("the log lies on the chest, never in its place"));
		});
		// A wall of two blocks: only one block over the stump is looked at, so there is no cell to land in and the side is lost
		scene(helper, s -> {
			BlockPos base = s.tree();
			s.put(5, 1, 3, Blocks.STONE);
			s.put(5, 2, 3, Blocks.STONE);
			helper.assertValueEqual(plan(s, base).side(), Side.NORTH_EAST, Component.literal("a wall of two blocks in the second cell"));
		});
		helper.succeed();
	}

	// ----- On its way down

	private static void commit(GameTestHelper helper, WindfallScene s, BlockPos base) {
		s.owner.sent();
		helper.assertFalse(s.chop(base), "taken");
	}

	/** Someone breaks a log of the column during the 0.6 s: nothing was taken from it, so nothing lies where its log would. */
	@GameTest(skyAccess = true, padding = 4)
	public void aLogBrokenMeanwhileIsNotLaid(GameTestHelper helper) {
		scene(helper, s -> {
			BlockPos base = s.tree();
			commit(helper, s, base);
			s.advance(4);
			helper.assertTrue(s.chop(s.at(3, 3, 3)), "the third log of the column is broken the usual way");
			helper.assertValueEqual(s.items().size(), 1, Component.literal("and drops its item"));
			s.finish();
			helper.assertValueEqual(logCells(s, 4, 8, 1, 3).stream().map(BlockPos::getX).map(x -> x - s.at(0, 0, 0).getX()).toList(), List.of(4, 5, 7, 8),
				Component.literal("four logs lie down, and the cell of the third stays empty"));
			helper.assertTrue(s.get(6, 1, 3).isAir(), "nothing in its cell");
			helper.assertValueEqual(s.logs(), 4, Component.literal("four logs in the world"));
			helper.assertValueEqual(s.items().size(), 1, Component.literal("and the one item: the trunk had five"));
		});
		// The last log broken as well, and the one in the middle of a pass
		scene(helper, s -> {
			BlockPos base = s.tree();
			commit(helper, s, base);
			helper.assertTrue(s.chop(s.at(3, 5, 3)), "the top log is broken");
			helper.assertTrue(s.chop(s.at(3, 2, 3)), "and the one over the stump");
			s.finish();
			helper.assertValueEqual(s.logs(), 3, Component.literal("three lie down"));
			helper.assertValueEqual(s.items().size(), 2, Component.literal("two are items"));
		});
		// A different block built into the cell of a log meanwhile is not a log of the trunk: it stays, and no log is laid from nothing
		for (Block block : List.of(Blocks.OAK_PLANKS, Blocks.CHEST)) {
			scene(helper, s -> {
				BlockPos base = s.tree();
				commit(helper, s, base);
				s.advance(4);
				s.set(3, 3, 3, block);
				s.finish();
				helper.assertTrue(s.get(3, 3, 3).is(block), block + " stays where the third log stood");
				helper.assertValueEqual(logCells(s, 4, 8, 1, 3).stream().map(BlockPos::getX).map(x -> x - s.at(0, 0, 0).getX()).toList(), List.of(4, 5, 7, 8),
					Component.literal(block + ": four logs lie, none in the cell of the third"));
				helper.assertValueEqual(s.logs(), 4, Component.literal("four logs in the world"));
				helper.assertTrue(s.items().isEmpty(), "and no item: nothing was broken");
			});
		}
		helper.succeed();
	}

	/** A block built in the cell during the delay: the log takes the free cell above it; both built on: the log drops as an item there. */
	@GameTest(skyAccess = true, padding = 4)
	public void aCellBuiltOnTakesTheLogAboveOrDropsIt(GameTestHelper helper) {
		scene(helper, s -> {
			BlockPos base = s.tree();
			commit(helper, s, base);
			s.set(5, 1, 3, Blocks.STONE);
			s.finish();
			helper.assertTrue(s.get(5, 1, 3).is(Blocks.STONE), "the stone stays");
			helper.assertTrue(s.get(5, 2, 3).is(Blocks.OAK_LOG), "and the log lies on it");
			helper.assertValueEqual(s.logs(), 5, Component.literal("five logs"));
			helper.assertTrue(s.items().isEmpty(), "none dropped");
		});
		scene(helper, s -> {
			BlockPos base = s.tree();
			commit(helper, s, base);
			s.set(5, 1, 3, Blocks.STONE);
			s.set(5, 2, 3, Blocks.STONE);
			s.finish();
			helper.assertValueEqual(s.logs(), 4, Component.literal("four logs lie"));
			helper.assertValueEqual(s.items().size(), 1, Component.literal("and the fifth drops"));
			helper.assertTrue(s.items().getFirst().getItem().is(Items.OAK_LOG), "as an oak log");
			helper.assertTrue(BlockPos.containing(s.items().getFirst().position()).equals(s.at(5, 1, 3)), "in the cell it was bound for: " + s.items().getFirst().position());
		});
		helper.succeed();
	}

	private static void near(GameTestHelper helper, double actual, double expected, String what) {
		UndercutGameTest.near(helper, actual, expected, what);
	}

	/**
	 * Something that is no enemy stands in the cell when the log comes: nobody is hurt, and the log goes where it may. A creature
	 * as high as a cow, a villager, a player, the owner or a stand fills the landing cell and the one above it, so the log drops as
	 * an item in its own cell; a chicken fills only the landing cell, so the log lies on the cell above it; an enemy next to a wolf
	 * takes the blow of the log that lies over the wolf.
	 */
	@GameTest(skyAccess = true, padding = 4)
	public void nobodyButEnemiesIsEverHurt(GameTestHelper helper) {
		scene(helper, s -> {
			BlockPos base = s.tree();
			commit(helper, s, base);
			// All on the line, after the break: x 4 a cow and a villager, 5 a chicken, 6 a friend, 7 the owner and a stand, 8 a wolf and a zombie
			List<LivingEntity> bystanders = new ArrayList<>();
			bystanders.add(s.spawn(EntityTypes.COW, 4.5, 3.5));
			bystanders.add(s.spawn(EntityTypes.VILLAGER, 4.5, 3.5));
			bystanders.add(s.spawn(EntityTypes.CHICKEN, 5.5, 3.5));
			ServerPlayer friend = s.add(6.5, 3.5).player();
			bystanders.add(friend);
			bystanders.add(s.player());
			bystanders.add(s.spawn(EntityTypes.ARMOR_STAND, 7.5, 3.5));
			bystanders.add(s.spawn(EntityTypes.WOLF, 8.5, 3.5));
			Zombie zombie = s.spawn(EntityTypes.ZOMBIE, 8.5, 3.5);
			s.stand(7.5, 3.5);
			s.finish();
			for (LivingEntity bystander : bystanders) {
				helper.assertTrue(bystander.getHealth() == bystander.getMaxHealth() && bystander.isAlive(), bystander.getType().toShortString() + " is unharmed: " + bystander.getHealth());
			}
			helper.assertValueEqual(zombie.getHealth(), 14.0F, Component.literal("the zombie took the blow"));
			for (int x : new int[] {4, 6, 7}) {
				helper.assertTrue(s.get(x, 1, 3).isAir() && s.get(x, 2, 3).isAir(), "no log in or over the cell at x " + x + ", where something stands that is no enemy");
			}
			helper.assertTrue(s.get(5, 1, 3).isAir() && s.get(5, 2, 3).is(Blocks.OAK_LOG), "the chicken fills the cell only: the log lies over it");
			helper.assertTrue(s.get(8, 1, 3).isAir() && s.get(8, 2, 3).is(Blocks.OAK_LOG), "and over the wolf");
			helper.assertValueEqual(s.logs(), 2, Component.literal("two logs lie"));
			List<Integer> dropped = s.items().stream().filter(item -> item.getItem().is(Items.OAK_LOG)).map(item -> BlockPos.containing(item.position()))
				.filter(pos -> pos.getY() == s.at(0, 1, 0).getY() && pos.getZ() == s.at(0, 0, 3).getZ()).map(pos -> pos.getX() - s.at(0, 0, 0).getX()).sorted().toList();
			helper.assertValueEqual(dropped, List.of(4, 6, 7), Component.literal("and three drop as items, each in the cell it was bound for"));
			helper.assertValueEqual(s.items().size(), 3, Component.literal("nothing else lies about"));
		});
		helper.succeed();
	}

	/**
	 * Something that is no enemy over the landing cell (its feet a block above the ground, so that it is not in the cell the log
	 * takes, but in the cell above it that the blow reaches too) does not stop the log and is not hurt by it.
	 */
	@GameTest(skyAccess = true, padding = 4)
	public void aCreatureOverTheLandingIsNotHurtEither(GameTestHelper helper) {
		scene(helper, s -> {
			BlockPos base = s.tree();
			commit(helper, s, base);
			List<LivingEntity> bystanders = new ArrayList<>();
			bystanders.add(s.spawn(EntityTypes.VILLAGER, 4.5, 1.0, 3.5));
			bystanders.add(s.spawn(EntityTypes.ARMOR_STAND, 5.5, 1.0, 3.5));
			bystanders.add(s.spawn(EntityTypes.WOLF, 7.5, 1.0, 3.5));
			bystanders.add(s.spawn(EntityTypes.COW, 8.5, 1.0, 3.5));
			ServerPlayer friend = s.add(6.5, 3.5).player();
			friend.snapTo(friend.getX(), friend.getY() + 1.0, friend.getZ());
			bystanders.add(friend);
			Zombie zombie = s.spawn(EntityTypes.ZOMBIE, 6.5, 1.0, 3.5);
			s.finish();
			helper.assertValueEqual(logCells(s, 4, 8, 1, 3).size(), 5, Component.literal("every log lies on its own cell, under them"));
			for (LivingEntity bystander : bystanders) {
				helper.assertTrue(bystander.getHealth() == bystander.getMaxHealth() && bystander.isAlive(), bystander.getType().toShortString() + " is unharmed: " + bystander.getHealth());
			}
			helper.assertValueEqual(zombie.getHealth(), 14.0F, Component.literal("an enemy up there takes the blow"));
		});
		helper.succeed();
	}

	/** An enemy under a landing log takes 6, once for the whole fall however many logs pass over it; the owner is the cause. */
	@GameTest(skyAccess = true, padding = 4)
	public void anEnemyUnderTheLogsTakesSixOnce(GameTestHelper helper) {
		scene(helper, s -> {
			BlockPos base = s.tree();
			// Standing on the edge of the first and the second cell, so two logs meet its box
			Zombie zombie = s.spawn(EntityTypes.ZOMBIE, 5.0, 3.5);
			zombie.getAttribute(Attributes.MAX_HEALTH).setBaseValue(40.0);
			zombie.setHealth(40.0F);
			commit(helper, s, base);
			for (int i = 0; i < 20 && Undercut.pending(s.player().getUUID()) > 0; i++) {
				s.advance(2);
				// The game does not tick the zombie: its invulnerable time would hide a second blow
				zombie.damageCooldownTime = 0;
			}
			helper.assertValueEqual(zombie.getHealth(), 34.0F, Component.literal("40 and one blow of 6, not two"));
			DamageSource source = zombie.getLastDamageSource();
			helper.assertTrue(source != null && source.is(net.minecraft.resources.ResourceKey.create(net.minecraft.core.registries.Registries.DAMAGE_TYPE, CRUSH)),
				"the damage type is veldar:windfall: " + source);
			helper.assertTrue(source.getEntity() == s.player(), "the owner is the cause");
			helper.assertTrue(source.getDirectEntity() == null, "and nothing is the direct cause");
		});
		// A kill is the owner's
		scene(helper, s -> {
			BlockPos base = s.tree();
			Zombie zombie = s.spawn(EntityTypes.ZOMBIE, 5.5, 3.5);
			zombie.setHealth(6.0F);
			commit(helper, s, base);
			s.finish();
			helper.assertTrue(zombie.isDeadOrDying(), "6 health and a blow of 6: dead");
			helper.assertTrue(zombie.getLastDamageSource() != null && zombie.getLastDamageSource().getEntity() == s.player(), "the owner killed it");
		});
		// Armor does not soften the blow
		scene(helper, s -> {
			BlockPos base = s.tree();
			Zombie zombie = s.spawn(EntityTypes.ZOMBIE, 5.5, 3.5);
			zombie.setItemSlot(EquipmentSlot.CHEST, new ItemStack(Items.DIAMOND_CHESTPLATE));
			zombie.getAttribute(Attributes.ARMOR).setBaseValue(20.0);
			zombie.getAttribute(Attributes.MAX_HEALTH).setBaseValue(40.0);
			zombie.setHealth(40.0F);
			commit(helper, s, base);
			s.finish();
			helper.assertValueEqual(zombie.getHealth(), 34.0F, Component.literal("6 whatever the armor"));
		});
		helper.succeed();
	}

	/** The fall belongs to the world: the owner leaving, or dying, does not stop it; an enemy still takes the blow. */
	@GameTest(skyAccess = true, padding = 4)
	public void theFallDoesNotNeedItsOwner(GameTestHelper helper) {
		scene(helper, s -> {
			BlockPos base = s.tree();
			Zombie zombie = s.spawn(EntityTypes.ZOMBIE, 6.5, 3.5);
			zombie.getAttribute(Attributes.MAX_HEALTH).setBaseValue(40.0);
			zombie.setHealth(40.0F);
			commit(helper, s, base);
			s.advance(12);
			s.leaveOwner();
			helper.assertValueEqual(Undercut.pending(s.player().getUUID()), 1, Component.literal("the fall goes on"));
			for (int i = 0; i < 20 && Undercut.pending(s.player().getUUID()) > 0; i++) {
				s.advance(2);
				zombie.damageCooldownTime = 0;
			}
			helper.assertValueEqual(s.logs(), 5, Component.literal("all five logs lie"));
			helper.assertValueEqual(zombie.getHealth(), 34.0F, Component.literal("the blow falls"));
			helper.assertTrue(zombie.getLastDamageSource() != null && zombie.getLastDamageSource().getEntity() == null, "with no one to credit");
		});
		scene(helper, s -> {
			BlockPos base = s.tree();
			commit(helper, s, base);
			s.advance(12);
			s.player().kill(s.level);
			helper.assertTrue(s.player().isDeadOrDying(), "the owner is dead");
			s.finish();
			helper.assertValueEqual(s.logs(), 5, Component.literal("the trunk lies all the same"));
		});
		helper.succeed();
	}

	/**
	 * On the stop of the server every tree lies down at once (the seam finishes the owner's trees; the event itself, which
	 * finishes every tree, is fired in theSchedulerLaysTheTrunk), and a pass names the trees it steps.
	 */
	@GameTest(skyAccess = true, padding = 4)
	public void theServerStopFinishesTheTrees(GameTestHelper helper) {
		scene(helper, s -> {
			BlockPos base = s.tree();
			commit(helper, s, base);
			helper.assertValueEqual(s.logs(), 4, Component.literal("four logs stand"));
			Undercut.finishNow(s.server, s.player().getUUID());
			helper.assertValueEqual(Undercut.pending(s.player().getUUID()), 0, Component.literal("nothing is left to fall"));
			helper.assertValueEqual(logCells(s, 4, 8, 1, 3).size(), 5, Component.literal("five logs on the ground"));
			helper.assertValueEqual(s.logs(), 5, Component.literal("and none left standing, none lost, none doubled"));
			helper.assertTrue(s.items().isEmpty(), "no item");
		});
		helper.succeed();
	}

	/** A pass for another owner steps nothing of this owner's tree, whatever the clock says; his own pass does. */
	@GameTest(skyAccess = true, padding = 4)
	public void aPassNamesItsOwner(GameTestHelper helper) {
		scene(helper, s -> {
			BlockPos base = s.tree();
			commit(helper, s, base);
			s.now += 1_000;
			Undercut.pass(s.server, UUID.randomUUID());
			helper.assertValueEqual(s.logs(), 4, Component.literal("a stranger's pass moved nothing"));
			helper.assertValueEqual(Undercut.pending(s.player().getUUID()), 1, Component.literal("the tree waits"));
			s.advance(0);
			helper.assertValueEqual(s.logs(), 5, Component.literal("his own pass lays the first log"));
		});
		helper.succeed();
	}

	/** The numbers are those of the table: a faster warning, a slower step, a smaller crown, a longer limit, another blow. */
	@GameTest(skyAccess = true, padding = 4)
	public void theNumbersComeFromTheTable(GameTestHelper helper) {
		TestUtil.withTable(table -> TestUtil.withParams(table, "undercut", Map.of("warn_ticks", 4F, "step_ticks", 5F, "min_leaves", 3F, "damage", 3F, "min_height", 2F)), () -> {
			scene(helper, s -> {
				BlockPos base = s.tree(3, 3, 2, 3, false);
				Zombie zombie = s.spawn(EntityTypes.ZOMBIE, 4.5, 3.5);
				zombie.getAttribute(Attributes.MAX_HEALTH).setBaseValue(40.0);
				zombie.setHealth(40.0F);
				commit(helper, s, base);
				s.advance(3);
				helper.assertTrue(s.get(4, 1, 3).isAir() && s.get(3, 2, 3).is(Blocks.OAK_LOG), "a trunk of two logs and a crown of three leaves is a tree; nothing yet at 3 ticks");
				s.advance(1);
				helper.assertTrue(s.get(4, 1, 3).is(Blocks.OAK_LOG) && s.get(3, 2, 3).is(Blocks.OAK_LOG), "the first log lies at 4 ticks, the column is untouched");
				s.advance(4);
				helper.assertTrue(s.get(5, 1, 3).isAir() && s.get(3, 2, 3).is(Blocks.OAK_LOG), "the second one waits five ticks from the first: not at 8");
				s.advance(1);
				helper.assertTrue(s.get(5, 1, 3).is(Blocks.OAK_LOG) && s.get(3, 2, 3).isAir(), "and lies at 9");
				helper.assertValueEqual(Undercut.pending(s.player().getUUID()), 0, Component.literal("done"));
				helper.assertValueEqual(zombie.getHealth(), 37.0F, Component.literal("a blow of 3"));
			});
		});
		helper.succeed();
	}

	/** Each landing breaks the log's sound once and sheds a puff of resin dust (0x7A5C34) on its cell; a creak is the only other sound of the fall. */
	@GameTest(skyAccess = true, padding = 4)
	public void eachLandingMakesItsNoises(GameTestHelper helper) {
		scene(helper, s -> {
			BlockPos base = s.tree();
			commit(helper, s, base);
			s.owner.sent();
			for (int i = 1; i <= 5; i++) {
				s.advance(i == 1 ? 12 : 2);
				List<Object> sent = s.owner.sent();
				List<ClientboundSoundPacket> breaks = TestUtil.Connected.only(sent, ClientboundSoundPacket.class).stream()
					.filter(packet -> packet.getSound().value().location().equals(Blocks.OAK_LOG.defaultBlockState().getSoundType().getBreakSound().location())).toList();
				helper.assertValueEqual(breaks.size(), 1, Component.literal("landing " + i + ": one break sound of the log"));
				near(helper, breaks.getFirst().getX(), s.at(3 + i, 1, 3).getX() + 0.5, "at the cell of the landing " + i);
				List<ClientboundLevelParticlesPacket> resin = TestUtil.Connected.only(sent, ClientboundLevelParticlesPacket.class).stream().filter(packet -> packet.particle() instanceof DustParticleOptions dust
					&& Math.abs(dust.getColor().x() - 0x7A / 255.0F) < 0.01F && Math.abs(dust.getColor().y() - 0x5C / 255.0F) < 0.01F && Math.abs(dust.getColor().z() - 0x34 / 255.0F) < 0.01F).toList();
				helper.assertValueEqual(resin.size(), 1, Component.literal("landing " + i + ": one puff of resin dust"));
				near(helper, resin.getFirst().x(), s.at(3 + i, 1, 3).getX() + 0.5, "over the cell");
			}
		});
		helper.succeed();
	}

	/** The warning reaches everyone within 24 blocks of the trunk, 24.0 included, and nobody beyond; the owner always. */
	@GameTest(skyAccess = true, padding = 4)
	public void theWarningReachesTwentyFourBlocks(GameTestHelper helper) {
		scene(helper, s -> {
			BlockPos base = s.tree();
			// The trunk's middle is x 3.5; 24 blocks east of it is 27.5
			TestUtil.Connected edge = s.add(27.5, 3.5);
			TestUtil.Connected beyond = s.add(27.7, 3.5);
			TestUtil.Connected west = s.add(-20.0, 3.5);
			TestUtil.Connected north = s.add(3.5, -20.5);
			TestUtil.Connected far = s.add(3.5, 30.0);
			for (TestUtil.Connected c : List.of(edge, beyond, west, north, far)) c.sent();
			commit(helper, s, base);
			helper.assertValueEqual(FallScene.overlays(edge.sent()).size(), 1, Component.literal("24.0 blocks: read it"));
			helper.assertValueEqual(FallScene.overlays(beyond.sent()).size(), 0, Component.literal("24.2 blocks: not"));
			helper.assertValueEqual(FallScene.overlays(west.sent()).size(), 1, Component.literal("23.5 blocks west"));
			helper.assertValueEqual(FallScene.overlays(north.sent()).size(), 1, Component.literal("24.0 blocks north"));
			helper.assertValueEqual(FallScene.overlays(far.sent()).size(), 0, Component.literal("far"));
			helper.assertValueEqual(FallScene.overlays(edge.sent()).size(), 0, Component.literal("once"));
		});
		helper.succeed();
	}

	/**
	 * The warning is for the level of the trunk: a player of the Nether reads nothing, however near in coordinates and however wide
	 * the radius (made 100000 blocks here, so that only the level can keep him out); a player of the trunk's level reads it.
	 */
	@GameTest(skyAccess = true, padding = 4)
	public void theWarningStaysInItsLevel(GameTestHelper helper) {
		TestUtil.withTable(table -> TestUtil.withParams(table, "undercut", Map.of("warn_radius", 100000F)), () -> scene(helper, s -> {
			BlockPos base = s.tree();
			TestUtil.Connected neighbour = s.add(6.5, 3.5);
			TestUtil.Connected visitor = s.add(6.5, 5.5);
			ServerPlayer guest = visitor.player();
			ServerLevel nether = s.server.getLevel(Level.NETHER);
			Vec3 home = guest.position();
			guest.teleport(new TeleportTransition(nether, new Vec3(base.getX() + 0.5, 100.0, base.getZ() + 0.5), Vec3.ZERO, guest.getYRot(), guest.getXRot(), TeleportTransition.DO_NOTHING));
			try {
				helper.assertTrue(guest.level() == nether, "the visitor is in the Nether");
				neighbour.sent();
				visitor.sent();
				commit(helper, s, base);
				helper.assertValueEqual(FallScene.overlays(neighbour.sent()).size(), 1, Component.literal("the same level, 3 blocks away: read it"));
				helper.assertValueEqual(FallScene.overlays(visitor.sent()).size(), 0, Component.literal("the Nether: not"));
			} finally {
				guest.teleport(new TeleportTransition(s.level, home, Vec3.ZERO, guest.getYRot(), guest.getXRot(), TeleportTransition.DO_NOTHING));
			}
		}));
		helper.succeed();
	}

	/** The eight names of the sides, as the card has them. */
	@GameTest(skyAccess = true, padding = 4)
	public void theEightSidesAreNamed(GameTestHelper helper) {
		// {x, z of the player, the name}: the trunk is at x 3, z 3
		Object[][] table = {
			{3.5, 6.5, "север"}, {0.5, 6.5, "северо-восток"}, {0.5, 3.5, "восток"}, {0.5, 0.5, "юго-восток"},
			{3.5, 0.5, "юг"}, {6.5, 0.5, "юго-запад"}, {6.5, 3.5, "запад"}, {6.5, 6.5, "северо-запад"}};
		for (Object[] row : table) {
			scene(helper, s -> {
				BlockPos base = s.tree();
				s.stand((double) row[0], (double) row[1]);
				s.owner.sent();
				helper.assertFalse(s.chop(base), "taken");
				helper.assertValueEqual(FallScene.overlays(s.owner.sent()), List.of("[Наследие] Берегись! Бурелом валит дерево на " + row[2]), Component.literal("a player at " + row[0] + " " + row[1]));
			});
		}
		helper.succeed();
	}

	/** The blow has its own death message in Russian, naming the player whose tree it was. */
	@GameTest(skyAccess = true, padding = 4)
	public void theDeathMessageIsRussian(GameTestHelper helper) {
		scene(helper, s -> {
			ServerPlayer victim = s.add(6.5, 6.5).player();
			DamageSource source = new DamageSource(s.level.registryAccess().lookupOrThrow(Registries.DAMAGE_TYPE).getOrThrow(ResourceKey.create(Registries.DAMAGE_TYPE, CRUSH)), null, s.player());
			helper.assertValueEqual(source.getLocalizedDeathMessage(victim).getString(), victim.getPlainTextName() + " раздавлен деревом, которое повалил " + s.player().getPlainTextName(),
				Component.literal("the death message"));
			helper.assertTrue(source.is(net.minecraft.tags.DamageTypeTags.BYPASSES_ARMOR) && source.is(net.minecraft.tags.DamageTypeTags.NO_KNOCKBACK), "no armor and no knockback");
			helper.assertTrue(source.scalesWithDifficulty() == false, "and no scaling");
		});
		helper.succeed();
	}

	/** A cell whose chunk is not loaded is waited for: nothing is placed, nothing is taken, nothing is lost; then the fall goes on or loads it. */
	@GameTest(skyAccess = true, padding = 4)
	public void aFallWaitsForAnUnloadedChunk(GameTestHelper helper) {
		scene(helper, s -> {
			BlockPos base = s.tree();
			commit(helper, s, base);
			BlockPos third = s.at(6, 1, 3);
			var before = Undercut.setLoadedCheck((level, pos) -> pos.getX() != third.getX() || pos.getZ() != third.getZ());
			try {
				s.advance(12);
				s.advance(2);
				helper.assertValueEqual(logCells(s, 4, 8, 1, 3).size(), 2, Component.literal("two logs lie"));
				s.advance(2);
				s.advance(2);
				s.advance(2);
				s.advance(100);
				helper.assertValueEqual(logCells(s, 4, 8, 1, 3).size(), 2, Component.literal("the third cell's chunk is out: nothing moves"));
				helper.assertValueEqual(s.logs(), 5, Component.literal("and nothing is lost: three logs stand, two lie"));
				helper.assertValueEqual(UndercutGameTest.logsAt(s, 3, 3, 1, 5), 3, Component.literal("the column keeps its three"));
				helper.assertTrue(s.items().isEmpty(), "no item");
				helper.assertValueEqual(Undercut.pending(s.player().getUUID()), 1, Component.literal("the fall still waits"));
			} finally {
				Undercut.setLoadedCheck(before);
			}
			s.finish();
			helper.assertValueEqual(logCells(s, 4, 8, 1, 3).size(), 5, Component.literal("loaded again: the rest lies down"));
			helper.assertValueEqual(s.logs(), 5, Component.literal("five logs in all"));
		});
		scene(helper, s -> {
			BlockPos base = s.tree();
			commit(helper, s, base);
			BlockPos third = s.at(6, 1, 3);
			var before = Undercut.setLoadedCheck((level, pos) -> pos.getX() != third.getX() || pos.getZ() != third.getZ());
			try {
				s.finish();
				helper.assertValueEqual(logCells(s, 4, 8, 1, 3).size(), 5, Component.literal("a chunk that never answers is loaded after 200 ticks of waiting"));
				helper.assertValueEqual(s.logs(), 5, Component.literal("all five, none doubled"));
			} finally {
				Undercut.setLoadedCheck(before);
			}
		});
		helper.succeed();
	}

	// ----- The owner's logs

	// The player stands a block and a half south of the block, on the floor, with his eyes on its middle
	private static void aim(WindfallScene s, ServerPlayer player, int x, int y, int z) {
		Vec3 from = s.helper.absoluteVec(new Vec3(x + 0.5, 1, z + 1.5));
		player.snapTo(from.x, from.y, from.z);
		player.setOnGround(true);
		player.lookAt(EntityAnchorArgument.Anchor.EYES, Vec3.atCenterOf(s.at(x, y, z)));
	}

	private static boolean boosted(ServerPlayer player) {
		AttributeInstance speed = player.getAttribute(Attributes.BLOCK_BREAK_SPEED);
		return speed.hasModifier(Undercut.CHOP);
	}

	// A felled oak: the logs lie at x 4 to 8, y 1, z 3; the owner is back at the west with his gaze on the first
	private static BlockPos felled(GameTestHelper helper, WindfallScene s) {
		BlockPos base = s.tree();
		commit(helper, s, base);
		s.finish();
		helper.assertValueEqual(s.logs(), 5, Component.literal("felled"));
		s.stand(0.5, 3.5);
		return base;
	}

	/**
	 * While the owner holds the axe and his gaze is on one of the logs his Подруб laid, breaking is 50% faster: the modifier
	 * veldar:windfall_chop of 0.5, added last, so the speed is exactly 1.5 times with Haste II and a mining efficiency in it. The
	 * attribute is one the game sends to the client.
	 */
	@GameTest(skyAccess = true, padding = 4)
	public void hisOwnLogsBreakQuicker(GameTestHelper helper) {
		scene(helper, s -> {
			felled(helper, s);
			ServerPlayer p = s.player();
			helper.assertTrue(Attributes.BLOCK_BREAK_SPEED.value().isClientSyncable(), "the attribute reaches the client");
			p.addEffect(new MobEffectInstance(MobEffects.HASTE, 400, 1));
			p.getAttribute(Attributes.MINING_EFFICIENCY).setBaseValue(4.0);
			BlockState log = Blocks.OAK_LOG.defaultBlockState();
			float plain = p.getDestroySpeed(log);
			helper.assertTrue(plain > 1.0F, "the axe is quicker than a hand on a log: " + plain);
			aim(s, p, 5, 1, 3);
			Undercut.chopPass(s.server);
			AttributeModifier chop = p.getAttribute(Attributes.BLOCK_BREAK_SPEED).getModifier(Undercut.CHOP);
			helper.assertTrue(chop != null && chop.amount() == 0.5 && chop.operation() == AttributeModifier.Operation.ADD_MULTIPLIED_TOTAL, "the modifier: " + chop);
			helper.assertTrue(Math.abs(p.getAttributeValue(Attributes.BLOCK_BREAK_SPEED) - 1.5) < 1.0E-9, "the attribute reads 1.5");
			float quick = p.getDestroySpeed(log);
			helper.assertTrue(Math.abs(quick / plain - 1.5F) < 1.0E-4F, "exactly one and a half times with Haste and Efficiency: " + plain + " -> " + quick);
			// The same on every log of the trunk, the far end included
			for (int x = 4; x <= 8; x++) {
				p.getAttribute(Attributes.BLOCK_BREAK_SPEED).removeModifier(Undercut.CHOP);
				aim(s, p, x, 1, 3);
				Undercut.chopPass(s.server);
				helper.assertTrue(boosted(p), "the log at x " + x);
			}
		});
		helper.succeed();
	}

	/** Other blocks never get it: the stone, the grass, the sky, and a log that is not his; it goes at the first look that fails. */
	@GameTest(skyAccess = true, padding = 4)
	public void otherBlocksNeverGetTheSpeed(GameTestHelper helper) {
		scene(helper, s -> {
			felled(helper, s);
			ServerPlayer p = s.player();
			s.set(6, 1, 6, Blocks.STONE);
			s.set(6, 1, 5, Blocks.OAK_LOG);
			aim(s, p, 5, 1, 3);
			Undercut.chopPass(s.server);
			helper.assertTrue(boosted(p), "his log");
			aim(s, p, 6, 1, 6);
			Undercut.chopPass(s.server);
			helper.assertFalse(boosted(p), "a look at stone takes it off at once");
			aim(s, p, 5, 1, 3);
			Undercut.chopPass(s.server);
			helper.assertTrue(boosted(p), "his log again");
			aim(s, p, 6, 1, 5);
			Undercut.chopPass(s.server);
			helper.assertFalse(boosted(p), "a log somebody placed is not his");
			aim(s, p, 5, 1, 3);
			Undercut.chopPass(s.server);
			p.lookAt(EntityAnchorArgument.Anchor.EYES, p.getEyePosition().add(0, 30, 0));
			Undercut.chopPass(s.server);
			helper.assertFalse(boosted(p), "a look at the sky");
			aim(s, p, 5, 1, 3);
			Undercut.chopPass(s.server);
			helper.assertTrue(boosted(p), "and back");
			// Out of reach: at the far end of the trunk from the west of the structure
			s.stand(-2.5, 3.5);
			p.lookAt(EntityAnchorArgument.Anchor.EYES, Vec3.atCenterOf(s.at(8, 1, 3)));
			Undercut.chopPass(s.server);
			helper.assertFalse(boosted(p), "out of his reach");
		});
		helper.succeed();
	}

	/** The axe in the main hand is the condition: another tool, a stranger's axe, or an empty hand take it off. */
	@GameTest(skyAccess = true, padding = 4)
	public void theAxeMustBeInTheHand(GameTestHelper helper) {
		scene(helper, s -> {
			felled(helper, s);
			ServerPlayer p = s.player();
			ItemStack axe = p.getMainHandItem();
			aim(s, p, 5, 1, 3);
			Undercut.chopPass(s.server);
			helper.assertTrue(boosted(p), "with the axe");
			p.setItemSlot(EquipmentSlot.MAINHAND, new ItemStack(Items.DIAMOND_AXE));
			Undercut.chopPass(s.server);
			helper.assertFalse(boosted(p), "a plain axe");
			p.setItemSlot(EquipmentSlot.MAINHAND, axe);
			Undercut.chopPass(s.server);
			helper.assertTrue(boosted(p), "the axe again");
			p.setItemSlot(EquipmentSlot.MAINHAND, TestUtil.master(helper, "windfall", TestUtil.player(), 1));
			Undercut.chopPass(s.server);
			helper.assertFalse(boosted(p), "the axe of another player");
			p.setItemSlot(EquipmentSlot.MAINHAND, ItemStack.EMPTY);
			Undercut.chopPass(s.server);
			helper.assertFalse(boosted(p), "an empty hand");
		});
		helper.succeed();
	}

	/** The logs of another player's trunk are not his: nobody else gets the speed from them, and he gets none from theirs. */
	@GameTest(skyAccess = true, padding = 4)
	public void onlyTheOwnersTrunkCounts(GameTestHelper helper) {
		scene(helper, s -> {
			felled(helper, s);
			ServerPlayer other = s.add(0.5, 4.5).player();
			dev.veldar.master.MasterService.allow(s.server, UNDERCUT_MASTER, other.nameAndId());
			other.setItemSlot(EquipmentSlot.MAINHAND, s.player().getMainHandItem().copy());
			aim(s, other, 5, 1, 3);
			Undercut.chopPass(s.server);
			helper.assertFalse(boosted(other), "a log that is not his");
			aim(s, s.player(), 5, 1, 3);
			Undercut.chopPass(s.server);
			helper.assertTrue(boosted(s.player()), "and the owner has it");
		});
		helper.succeed();
	}

	/** A position leaves the memory when its block is no longer that log; the memory expires after 10 minutes. */
	@GameTest(skyAccess = true, padding = 4)
	public void theMemoryOfLaidLogsFades(GameTestHelper helper) {
		scene(helper, s -> {
			felled(helper, s);
			ServerPlayer p = s.player();
			helper.assertTrue(Undercut.isOwnLog(p, s.at(5, 1, 3)), "remembered");
			s.set(5, 1, 3, Blocks.AIR);
			helper.assertFalse(Undercut.isOwnLog(p, s.at(5, 1, 3)), "broken: no longer his");
			s.set(5, 1, 3, Blocks.OAK_LOG);
			helper.assertFalse(Undercut.isOwnLog(p, s.at(5, 1, 3)), "and a log put there afterwards is not his either");
			helper.assertTrue(Undercut.isOwnLog(p, s.at(6, 1, 3)), "the others stay");
			s.set(6, 1, 3, Blocks.BIRCH_LOG);
			helper.assertFalse(Undercut.isOwnLog(p, s.at(6, 1, 3)), "another kind of log in its place");
			aim(s, p, 7, 1, 3);
			Undercut.chopPass(s.server);
			helper.assertTrue(boosted(p), "a look at another one");
			s.now = 100_000 + 11_999;
			helper.assertTrue(Undercut.isOwnLog(p, s.at(7, 1, 3)), "10 minutes less a tick: still there");
			s.now = 100_000 + 12_000;
			helper.assertFalse(Undercut.isOwnLog(p, s.at(7, 1, 3)), "10 minutes: forgotten");
			Undercut.chopPass(s.server);
			helper.assertFalse(boosted(p), "and the speed with it");
		});
		helper.succeed();
	}

	/** Four trunks are kept (from the table), the oldest is forgotten when a fifth is felled. */
	@GameTest(skyAccess = true, padding = 4)
	public void onlyTheLastTrunksAreKept(GameTestHelper helper) {
		TestUtil.withTable(table -> TestUtil.withParams(table, "undercut", Map.of("kept_trunks", 2F)), () -> {
			scene(helper, s -> {
				ServerPlayer p = s.player();
				for (int z : new int[] {1, 4, 7}) {
					s.tree(0, z, 4);
					CooldownService.resetAll(p);
					ManaService.fill(p);
					s.stand(-2.5, z + 0.5);
					commit(helper, s, s.at(0, 1, z));
					s.finish();
				}
				helper.assertFalse(Undercut.isOwnLog(p, s.at(2, 1, 1)), "the first trunk is forgotten");
				helper.assertTrue(Undercut.isOwnLog(p, s.at(2, 1, 4)), "the second is kept");
				helper.assertTrue(Undercut.isOwnLog(p, s.at(2, 1, 7)), "and the third");
			});
		});
		helper.succeed();
	}

	/** Leaving, dying and changing level take the speed off at once; leaving also forgets the trunks. */
	@GameTest(skyAccess = true, padding = 4)
	public void theSpeedGoesWithTheOwner(GameTestHelper helper) {
		scene(helper, s -> {
			felled(helper, s);
			ServerPlayer p = s.player();
			aim(s, p, 5, 1, 3);
			Undercut.chopPass(s.server);
			helper.assertTrue(boosted(p), "on");
			p.kill(s.level);
			helper.assertFalse(boosted(p), "death takes it off with no pass");
		});
		scene(helper, s -> {
			felled(helper, s);
			ServerPlayer p = s.player();
			aim(s, p, 5, 1, 3);
			Undercut.chopPass(s.server);
			helper.assertTrue(boosted(p), "on");
			s.leaveOwner();
			helper.assertFalse(boosted(p), "leaving takes it off");
			helper.assertFalse(Undercut.isOwnLog(p, s.at(5, 1, 3)), "and the trunks are forgotten");
		});
		scene(helper, s -> {
			felled(helper, s);
			ServerPlayer p = s.player();
			aim(s, p, 5, 1, 3);
			Undercut.chopPass(s.server);
			helper.assertTrue(boosted(p), "on");
			net.minecraft.server.level.ServerLevel nether = s.server.getLevel(Level.NETHER);
			Vec3 home = p.position();
			p.teleport(new TeleportTransition(nether, new Vec3(0.5, 100.0, 0.5), Vec3.ZERO, p.getYRot(), p.getXRot(), TeleportTransition.DO_NOTHING));
			try {
				helper.assertTrue(p.level() == nether, "in the Nether");
				helper.assertFalse(boosted(p), "a change of level takes it off");
			} finally {
				p.teleport(new TeleportTransition(s.level, home, Vec3.ZERO, p.getYRot(), p.getXRot(), TeleportTransition.DO_NOTHING));
			}
		});
		helper.succeed();
	}

	/** The speed is the table's: 1.0 doubles the breaking of the owner's logs, and 0 is no speed-up at all (the normal speed). */
	@GameTest(skyAccess = true, padding = 4)
	public void theSpeedIsTheTables(GameTestHelper helper) {
		TestUtil.withTable(table -> TestUtil.withParams(table, "undercut", Map.of("chop_speed", 1.0F)), () -> {
			scene(helper, s -> {
				felled(helper, s);
				ServerPlayer p = s.player();
				aim(s, p, 5, 1, 3);
				Undercut.chopPass(s.server);
				helper.assertTrue(Math.abs(p.getAttributeValue(Attributes.BLOCK_BREAK_SPEED) - 2.0) < 1.0E-9, "double with 1.0");
			});
		});
		TestUtil.withTable(table -> TestUtil.withParams(table, "undercut", Map.of("chop_speed", 0F)), () -> {
			scene(helper, s -> {
				felled(helper, s);
				ServerPlayer p = s.player();
				aim(s, p, 5, 1, 3);
				Undercut.chopPass(s.server);
				helper.assertTrue(Math.abs(p.getAttributeValue(Attributes.BLOCK_BREAK_SPEED) - 1.0) < 1.0E-9, "the normal speed with 0: " + p.getAttributeValue(Attributes.BLOCK_BREAK_SPEED));
			});
		});
		helper.succeed();
	}

	// ----- The toggle's sound

	/** H on the axe strikes the axe for the player who pressed (item.axe.strip, 0.7), then the cue of the flip (INTERRUPT); the toggle of the Змееуст, Отвод, has the cue only. */
	@GameTest(skyAccess = true, padding = 4)
	public void onlyThePodrubStrikes(GameTestHelper helper) {
		scene(helper, s -> {
			ServerPlayer p = s.player();
			s.owner.sent();
			helper.assertTrue(KeyPressHandler.handle(p, PowerKey.H) != null, "pressed");
			List<ClientboundSoundPacket> sounds = TestUtil.Connected.only(s.owner.sent(), ClientboundSoundPacket.class);
			helper.assertValueEqual(sounds.size(), 2, Component.literal("the axe, then the cue of the flip"));
			helper.assertValueEqual(sounds.getFirst().getSound().value().location(), SoundEvents.AXE_STRIP.value().location(), Component.literal("the axe"));
			helper.assertValueEqual(sounds.getFirst().getVolume(), 0.7F, Component.literal("quiet"));
			helper.assertValueEqual(sounds.get(1).getSound().value().location(), SoundEvents.CANDLE_EXTINGUISH.location(), Component.literal("the puff of INTERRUPT"));
			helper.assertFalse(dev.veldar.power.Toggles.state(p, UNDERCUT), "and the toggle is off now (it was on)");
		});
		TestUtil.withMasters(helper, () -> {
			try (WindfallScene s = new WindfallScene(helper)) {
				ServerPlayer p = s.player();
				p.setItemSlot(EquipmentSlot.MAINHAND, TestUtil.master(helper, "snake_tongue", p.nameAndId(), 3));
				s.owner.sent();
				helper.assertTrue(KeyPressHandler.handle(p, PowerKey.H) != null, "pressed");
				List<ClientboundSoundPacket> cueOnly = TestUtil.Connected.only(s.owner.sent(), ClientboundSoundPacket.class);
				helper.assertValueEqual(cueOnly.size(), 1, Component.literal("the toggle of the Змееуст has the cue and no axe"));
				helper.assertValueEqual(cueOnly.getFirst().getSound().value().location(), SoundEvents.CANDLE_EXTINGUISH.location(), Component.literal("INTERRUPT"));
			}
		}, "windfall", "snake_tongue");
		helper.succeed();
	}

	// ----- On the real clock

	/**
	 * The scheduler of the mod carries a fall to its end with nobody calling pass: the trunk is down within 60 ticks, on the game's
	 * own clock (the passes of the other scenes name their own owners, so none of them steps this tree). Then a second tree is
	 * felled and the stop event of the server is fired: every log of it lies down at once, none stands, none is lost. The event
	 * finishes every tree there is, so it is fired only after the first has been judged.
	 */
	@GameTest(maxTicks = 100, skyAccess = true, padding = 4)
	public void theSchedulerLaysTheTrunk(GameTestHelper helper) {
		MasterRegistry registry = TestUtil.registry(helper);
		Identifier master = Veldar.id("windfall");
		Optional<MasterEntry> saved = Optional.ofNullable(registry.entry(master));
		WindfallScene s = new WindfallScene(helper, false);
		try {
			BlockPos base = s.tree();
			s.owner.sent();
			helper.assertFalse(s.chop(base), "taken");
			helper.assertValueEqual(s.logs(), 4, Component.literal("the column stands"));
			helper.runAfterDelay(60, () -> {
				try {
					helper.assertValueEqual(Undercut.pending(s.player().getUUID()), 0, Component.literal("the tree is down"));
					helper.assertValueEqual(logCells(s, 4, 8, 1, 3).size(), 5, Component.literal("five logs on the ground"));
					helper.assertValueEqual(s.logs(), 5, Component.literal("and no other"));
					// The stop event: a second tree, its first log gone, four standing
					ServerPlayer p = s.player();
					CooldownService.resetAll(p);
					ManaService.fill(p);
					s.stand(0.5, 7.5);
					BlockPos second = s.tree(3, 7, 5);
					helper.assertFalse(s.chop(second), "the second tree is taken");
					helper.assertValueEqual(Undercut.pending(p.getUUID()), 1, Component.literal("on its way down"));
					helper.assertValueEqual(UndercutGameTest.logsAt(s, 3, 7, 1, 5), 4, Component.literal("four logs stand"));
					ServerLifecycleEvents.SERVER_STOPPING.invoker().onServerStopping(s.server);
					helper.assertValueEqual(Undercut.pending(p.getUUID()), 0, Component.literal("the stop of the server leaves nothing to fall"));
					helper.assertValueEqual(logCells(s, 4, 8, 1, 7).size(), 5, Component.literal("five logs on the ground"));
					helper.assertValueEqual(UndercutGameTest.logsAt(s, 3, 7, 1, 5), 0, Component.literal("none left standing"));
					helper.assertValueEqual(s.logs(), 10, Component.literal("none lost, none doubled"));
					helper.assertTrue(s.items().stream().noneMatch(item -> item.getItem().is(Items.OAK_LOG)), "no log dropped as an item");
					helper.succeed();
				} finally {
					s.close();
					registry.restore(master, saved.orElse(null));
				}
			});
		} catch (RuntimeException e) {
			s.close();
			registry.restore(master, saved.orElse(null));
			throw e;
		}
	}
}
