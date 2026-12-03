package dev.veldar.test;

import java.lang.reflect.Method;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ClientboundSystemChatPacket;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.permissions.LevelBasedPermissionSet;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.TagKey;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.ExperienceOrb;
import net.minecraft.world.entity.boss.enderdragon.EnderDragon;
import net.minecraft.world.entity.boss.wither.WitherBoss;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.projectile.hurtingprojectile.WitherSkull;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.HopperBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.piston.PistonBaseBlock;
import net.minecraft.world.level.block.piston.PistonStructureResolver;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.level.border.WorldBorder;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.material.Fluids;
import net.minecraft.world.level.material.PushReaction;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

import net.fabricmc.fabric.api.entity.FakePlayer;
import net.fabricmc.fabric.api.event.player.AttackBlockCallback;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.fabricmc.fabric.api.transfer.v1.item.ItemStorage;

import eu.pb4.graves.GravesApi;
import eu.pb4.graves.grave.Grave;
import eu.pb4.graves.menu.GraveMenu;
import eu.pb4.graves.registry.GraveBlockEntity;
import eu.pb4.graves.registry.GravesRegistry;

import dev.veldar.artifact.Artifacts;
import dev.veldar.block.BlockBreaker;
import dev.veldar.cooldown.CooldownService;
import dev.veldar.grave.LastGround;
import dev.veldar.mana.ManaService;
import dev.veldar.power.DispatchReport;
import dev.veldar.text.AdminChannel;
import dev.veldar.text.Cues.Cue;
import dev.veldar.windfall.Undercut;

/**
 * The obelisk is closed to everything that breaks blocks (0.2.7 run 2, docs/MASTER_POWERS.md «Обелиск смертника»): the block's
 * own properties and tags (hardness, blast resistance, pistons, dragons, withers, heightmaps, no replacing, no support), the
 * game's builders (portals, the End platform), the powers of the node (3x3, Ров, the Подруб's fall), the break by a player in
 * every mode, the admin's way out, /setblock, the hopper and the spawn protection of a dedicated server.
 */
public class ObeliskGuardGameTest {
	private static final TagKey<Block> BLOCKS_MOTION_NO_LEAVES = TagKey.create(Registries.BLOCK, Identifier.withDefaultNamespace("blocks_motion_no_leaves"));

	private static BlockPos at(GameTestHelper helper, int x, int y, int z) {
		return helper.absolutePos(new BlockPos(x, y, z));
	}

	private static void assertStands(GameTestHelper helper, ServerLevel level, Grave grave, String what) {
		helper.assertFalse(grave.isRemoved(), what + ": the record stays");
		helper.assertTrue(grave.hasBlocks(level), what + ": both halves and the block entity stand");
		helper.assertValueEqual(grave.stackCount(), 1, Component.literal(what + ": the stack stays"));
	}

	// ----- The block itself

	/**
	 * The block's properties and tags: both halves are the one block (hardness -1, a blast resistance no explosion reaches,
	 * immovable by pistons, never replaced, no support under it), in the dragon's and the wither's immune tags and in the heightmap
	 * tag, so rain and the surface see it; no loot table.
	 */
	@GameTest
	public void theBlockAndItsTags(GameTestHelper helper) {
		ServerLevel level = helper.getLevel();
		TestUtil.Connected c = TestUtil.connect(helper);
		try {
			BlockPos lower = at(helper, 3, 1, 3);
			Grave grave = ObeliskTestUtil.make(level, c.player(), lower, ObeliskTestUtil.stack(Items.APPLE, 1));
			for (BlockPos pos : List.of(lower, lower.above())) {
				BlockState state = level.getBlockState(pos);
				helper.assertTrue(state.is(GravesRegistry.GRAVE_BLOCK), "an obelisk block at " + pos);
				helper.assertValueEqual(state.getDestroySpeed(level, pos), -1.0F, Component.literal("hardness: unbreakable"));
				helper.assertTrue(GravesRegistry.GRAVE_BLOCK.getExplosionResistance() >= 3_600_000F, "blast-proof");
				helper.assertValueEqual(state.getPistonPushReaction(), PushReaction.IMMOVEABLE, Component.literal("push reaction"));
				helper.assertFalse(PistonBaseBlock.isPushable(state, level, pos, Direction.NORTH, true, Direction.NORTH), "a piston cannot move it");
				helper.assertTrue(state.is(BlockTags.DRAGON_IMMUNE), "dragon immune");
				helper.assertTrue(state.is(BlockTags.WITHER_IMMUNE), "wither immune");
				helper.assertTrue(state.is(BLOCKS_MOTION_NO_LEAVES), "in the heightmap tag");
				helper.assertFalse(state.canBeReplaced(Fluids.WATER), "water does not replace it");
				helper.assertFalse(state.canBeReplaced(new BlockPlaceContext(c.player(), InteractionHand.MAIN_HAND, new ItemStack(Items.STONE),
					new BlockHitResult(Vec3.atCenterOf(pos), Direction.UP, pos, false))), "a placed block does not replace it");
			}
			helper.assertValueEqual(level.getBlockState(lower).getValue(BlockStateProperties.DOUBLE_BLOCK_HALF), DoubleBlockHalf.LOWER, Component.literal("lower half"));
			helper.assertValueEqual(level.getBlockState(lower.above()).getValue(BlockStateProperties.DOUBLE_BLOCK_HALF), DoubleBlockHalf.UPPER, Component.literal("upper half"));
			// The surface above it: the heightmaps see both halves
			int free = level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, lower.getX(), lower.getZ());
			helper.assertTrue(free >= lower.getY() + 2, "the surface is over its top: " + free + " for a top at " + (lower.getY() + 1));
			// No support dependency: the block under the column goes, the obelisk stays
			BlockPos under = lower.below();
			BlockState was = level.getBlockState(under);
			level.setBlock(under, Blocks.STONE.defaultBlockState(), Block.UPDATE_ALL);
			level.setBlock(under, Blocks.AIR.defaultBlockState(), Block.UPDATE_ALL);
			level.updateNeighborsAt(under, Blocks.AIR);
			helper.assertTrue(level.getBlockState(lower).canSurvive(level, lower) && level.getBlockState(lower.above()).canSurvive(level, lower.above()),
				"nothing under it is needed");
			helper.assertTrue(grave.hasBlocks(level), "and it stands over air");
			level.setBlock(under, was, Block.UPDATE_ALL);
			helper.assertValueEqual(GravesRegistry.GRAVE_BLOCK.defaultBlockState().getBlock().getLootTable().isPresent(), false, Component.literal("no loot table"));
		} finally {
			c.leave();
		}
		helper.succeed();
	}

	// ----- Explosions, withers, dragons, pistons

	/**
	 * A TNT explosion and a dangerous wither skull leave both halves and break the controls beside them; the dragon's wall check
	 * removes stone and not the obelisk; a piston does not move it, the control piston pushes stone.
	 */
	@GameTest(maxTicks = 20)
	public void explosionsAndPistons(GameTestHelper helper) {
		ServerLevel level = helper.getLevel();
		MinecraftServer server = level.getServer();
		TestUtil.Connected c = TestUtil.connect(helper);
		GameRules rules = level.getGameRules();
		boolean griefing = rules.get(GameRules.MOB_GRIEFING);
		try {
			Grave a = ObeliskTestUtil.make(level, c.player(), at(helper, 1, 1, 1), ObeliskTestUtil.stack(Items.APPLE, 1));
			helper.setBlock(new BlockPos(3, 1, 1), Blocks.DIRT);
			helper.setBlock(new BlockPos(3, 2, 1), Blocks.DIRT);
			Vec3 tnt = helper.absoluteVec(new Vec3(2.5, 1.5, 1.5));
			level.explode(null, tnt.x, tnt.y, tnt.z, 3F, Level.ExplosionInteraction.TNT);
			helper.assertBlockPresent(Blocks.AIR, new BlockPos(3, 1, 1));
			assertStands(helper, level, a, "TNT");

			Grave b = ObeliskTestUtil.make(level, c.player(), at(helper, 5, 1, 1), ObeliskTestUtil.stack(Items.APPLE, 1));
			helper.assertFalse(WitherBoss.canDestroy(level.getBlockState(b.getLocation().blockPos())), "withers cannot break the lower half");
			helper.assertFalse(WitherBoss.canDestroy(level.getBlockState(b.getLocation().blockPos().above())), "nor the upper");
			helper.assertTrue(WitherBoss.canDestroy(Blocks.OBSIDIAN.defaultBlockState()), "control: withers break obsidian");
			helper.setBlock(new BlockPos(7, 1, 1), Blocks.OBSIDIAN);
			WitherSkull skull = new WitherSkull(EntityTypes.WITHER_SKULL, level);
			skull.setDangerous(true);
			Vec3 blue = helper.absoluteVec(new Vec3(6.5, 1.5, 1.5));
			skull.setPos(blue);
			level.explode(skull, blue.x, blue.y, blue.z, 3F, Level.ExplosionInteraction.TNT);
			helper.assertBlockPresent(Blocks.AIR, new BlockPos(7, 1, 1));
			assertStands(helper, level, b, "the wither's skull");

			// The dragon's wall check (private EnderDragon.checkWalls), with mob griefing on as by default
			Grave d = ObeliskTestUtil.make(level, c.player(), at(helper, 5, 1, 3), ObeliskTestUtil.stack(Items.APPLE, 1));
			helper.setBlock(new BlockPos(6, 1, 3), Blocks.STONE);
			try {
				rules.set(GameRules.MOB_GRIEFING, true, server);
				EnderDragon dragon = EntityTypes.ENDER_DRAGON.create(level, EntitySpawnReason.COMMAND);
				Method checkWalls = EnderDragon.class.getDeclaredMethod("checkWalls", ServerLevel.class, AABB.class);
				checkWalls.setAccessible(true);
				checkWalls.invoke(dragon, level, new AABB(helper.absoluteVec(new Vec3(5.1, 1.1, 3.1)), helper.absoluteVec(new Vec3(6.9, 2.9, 3.9))));
			} catch (ReflectiveOperationException e) {
				throw new IllegalStateException(e);
			} finally {
				rules.set(GameRules.MOB_GRIEFING, griefing, server);
			}
			helper.assertBlockPresent(Blocks.AIR, new BlockPos(6, 1, 3));
			assertStands(helper, level, d, "the dragon");

			// Two pistons facing east with one redstone block between them: one pushes the obelisk's lower half, the other stone
			Grave p = ObeliskTestUtil.make(level, c.player(), at(helper, 2, 1, 5), ObeliskTestUtil.stack(Items.APPLE, 1));
			BlockState piston = Blocks.PISTON.defaultBlockState().setValue(PistonBaseBlock.FACING, Direction.EAST);
			BlockPos pistonPos = at(helper, 1, 1, 5);
			helper.setBlock(new BlockPos(1, 1, 5), piston);
			helper.assertFalse(new PistonStructureResolver(level, pistonPos, Direction.EAST, true).resolve(), "the structure with the obelisk in front cannot be resolved");
			helper.setBlock(new BlockPos(1, 1, 7), piston);
			helper.setBlock(new BlockPos(2, 1, 7), Blocks.STONE);
			helper.setBlock(new BlockPos(1, 1, 6), Blocks.REDSTONE_BLOCK);
			helper.runAfterDelay(6, () -> {
				try {
					helper.assertFalse(helper.getBlockState(new BlockPos(1, 1, 5)).getValue(PistonBaseBlock.EXTENDED), "the piston did not extend");
					assertStands(helper, level, p, "the piston");
					helper.assertBlockPresent(Blocks.STONE, new BlockPos(3, 1, 7));
					helper.assertTrue(helper.getBlockState(new BlockPos(1, 1, 7)).getValue(PistonBaseBlock.EXTENDED), "control: the other one pushed stone");
				} finally {
					c.leave();
				}
				helper.succeed();
			});
		} catch (RuntimeException e) {
			c.leave();
			throw e;
		}
	}

	// ----- The game's builders

	/**
	 * A nether portal the game builds for a traveller (PortalForcer.createPortal) never writes over an obelisk: a spot whose frame
	 * floor holds one is passed over for the next one, and the fallback platform leaves both halves standing. In the end, far from
	 * its island, with the border closed round each scene; the blocks and the border are put back in the same step.
	 */
	@GameTest
	public void aPortalSparesTheObelisk(GameTestHelper helper) {
		MinecraftServer server = helper.getLevel().getServer();
		ServerLevel end = server.getLevel(Level.END);
		helper.assertTrue(end != null, "the end exists");
		TestUtil.Connected c = TestUtil.connect(helper);
		WorldBorder border = end.getWorldBorder();
		double centerX = border.getCenterX();
		double centerZ = border.getCenterZ();
		double size = border.getSize();
		BlockPos floor = new BlockPos(540, 99, 540);
		BlockPos platform = new BlockPos(560, 100, 540);
		Map<BlockPos, BlockState> before = new HashMap<>();
		for (BlockPos pos : BlockPos.betweenClosed(floor.offset(-2, -1, -2), floor.offset(8, 6, 7))) before.put(pos.immutable(), end.getBlockState(pos));
		for (BlockPos pos : BlockPos.betweenClosed(platform.offset(-2, -2, -2), platform.offset(3, 4, 2))) before.put(pos.immutable(), end.getBlockState(pos));
		try {
			// A stone floor 6 by 5 in the void, the obelisk standing on it: the nearest spots would lay the frame's floor row where the
			// obelisk's lower half is; the forcer takes the nearest spot whose floor is all stone instead
			for (BlockPos pos : BlockPos.betweenClosed(floor, floor.offset(5, 0, 4))) end.setBlockAndUpdate(pos, Blocks.STONE.defaultBlockState());
			Grave first = ObeliskTestUtil.make(end, c.player(), floor.offset(1, 1, 2), ObeliskTestUtil.stack(Items.APPLE, 1));
			border.setCenter(floor.getX() + 3, floor.getZ() + 3);
			border.setSize(6);
			BlockPos lowerFirst = first.getLocation().blockPos();
			end.getPortalForcer().createPortal(lowerFirst.above(), Direction.Axis.X);
			helper.assertTrue(first.hasBlocks(end), "the obelisk stands after the portal");
			helper.assertTrue(end.getBlockState(floor.offset(3, 0, 2)).is(Blocks.OBSIDIAN) || end.getBlockState(floor.offset(2, 0, 2)).is(Blocks.OBSIDIAN),
				"control: the frame's floor is obsidian somewhere beside it");

			// A border one column wide: no spot at all, so the forcer builds its platform (obsidian under, air over, three wide) and the
			// frame where the traveller comes out; an obelisk in the opening and one in the floor row stay
			Grave opening = ObeliskTestUtil.make(end, c.player(), platform.east(), ObeliskTestUtil.stack(Items.APPLE, 1));
			Grave under = ObeliskTestUtil.make(end, c.player(), platform.below(), ObeliskTestUtil.stack(Items.APPLE, 1));
			border.setCenter(platform.getX() + 0.5, platform.getZ() + 0.5);
			border.setSize(1);
			end.getPortalForcer().createPortal(platform, Direction.Axis.X);
			helper.assertTrue(opening.hasBlocks(end), "the obelisk in the opening stays: " + end.getBlockState(platform.east()));
			helper.assertTrue(under.hasBlocks(end), "the obelisk in the platform's floor stays: " + end.getBlockState(platform.below()));
			helper.assertTrue(end.getBlockState(platform.west()).is(Blocks.OBSIDIAN), "control: the frame stands");
		} finally {
			c.leave();
			border.setCenter(centerX, centerZ);
			border.setSize(size);
			before.forEach((pos, state) -> end.setBlock(pos, state, Block.UPDATE_CLIENTS));
		}
		helper.succeed();
	}

	/**
	 * The end's arrival platform (EndPlatformFeature.createEndPlatform), built round the arrival point for anything that enters an
	 * end portal, destroys every other block in its box: here an item tossed into a portal in the overworld. The obelisk in the box
	 * stays, standing; the platform itself is built (control: a stone in the box is gone, the floor is obsidian).
	 */
	@GameTest
	public void theEndPlatformSparesTheObelisk(GameTestHelper helper) {
		MinecraftServer server = helper.getLevel().getServer();
		ServerLevel end = server.getLevel(Level.END);
		helper.assertTrue(end != null, "the end exists");
		TestUtil.Connected c = TestUtil.connect(helper);
		BlockPos center = ServerLevel.END_SPAWN_POINT.below();
		AABB box = new AABB(center).inflate(5);
		Map<BlockPos, BlockState> before = new HashMap<>();
		for (BlockPos pos : BlockPos.betweenClosed(center.offset(-3, -2, -3), center.offset(3, 4, 3))) before.put(pos.immutable(), end.getBlockState(pos));
		try {
			Grave grave = ObeliskTestUtil.make(end, c.player(), center.offset(1, 1, 1), ObeliskTestUtil.stack(Items.APPLE, 1));
			BlockPos stone = center.offset(2, 1, 2);
			end.setBlockAndUpdate(stone, Blocks.STONE.defaultBlockState());
			end.setBlockAndUpdate(center.below(), Blocks.AIR.defaultBlockState());
			helper.assertTrue(grave.hasBlocks(end), "standing before the portal");

			ServerLevel overworld = server.overworld();
			ItemEntity traveller = new ItemEntity(overworld, 0.5, 64, 0.5, new ItemStack(Items.DIRT));
			((net.minecraft.world.level.block.EndPortalBlock) Blocks.END_PORTAL).getPortalDestination(overworld, traveller, BlockPos.ZERO.above(64));

			helper.assertTrue(end.getBlockState(stone).isAir(), "control: the platform clears its box: " + end.getBlockState(stone));
			helper.assertTrue(end.getBlockState(center.below()).is(Blocks.OBSIDIAN), "control: the platform's floor is obsidian");
			helper.assertTrue(grave.hasBlocks(end), "the obelisk in the box stays: " + end.getBlockState(grave.getLocation().blockPos()));
			helper.assertFalse(grave.isRemoved(), "and so does its record");
		} finally {
			c.leave();
			before.forEach((pos, state) -> end.setBlock(pos, state, Block.UPDATE_CLIENTS));
			end.getEntitiesOfClass(ItemEntity.class, box, item -> true).forEach(ItemEntity::discard);
		}
		helper.succeed();
	}

	// ----- The powers that break blocks

	private static FakePlayer digger(GameTestHelper helper, GameType mode) {
		FakePlayer p = TestUtil.fakePlayer(helper, mode);
		p.setItemSlot(EquipmentSlot.MAINHAND, TestUtil.master(helper, "earth_rumble", p.nameAndId()));
		ManaService.fill(p);
		return p;
	}

	/**
	 * Копание 3x3 (the plane across the face he mines): two cells of the plane are the obelisk's halves; the seven dirt blocks of
	 * the plane go, the obelisk stays whole.
	 */
	@GameTest
	public void theThreeByThreeLeavesIt(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			BlockScene scene = new BlockScene(helper);
			FakePlayer p = digger(helper, GameType.SURVIVAL);
			TestUtil.Connected owner = TestUtil.connect(helper);
			Grave grave = null;
			try {
				List<BlockPos> cube = scene.cube(2, 2, 2, 3, 3, 3, Blocks.DIRT);
				scene.setAbs(scene.abs(3, 3, 2), Blocks.AIR.defaultBlockState());
				scene.setAbs(scene.abs(3, 4, 2), Blocks.AIR.defaultBlockState());
				grave = ObeliskTestUtil.make(scene.level, owner.player(), scene.abs(3, 3, 2), ObeliskTestUtil.stack(Items.APPLE, 1));
				BlockPos centre = scene.abs(3, 3, 3);
				AttackBlockCallback.EVENT.invoker().interact(p, p.level(), InteractionHand.MAIN_HAND, centre, Direction.WEST);
				helper.assertTrue(p.gameMode.destroyBlock(centre), "the swing breaks the middle block");
				BlockBreaker.runPasses(List.of(p), 4);
				helper.assertTrue(scene.air(centre), "the middle is gone");
				helper.assertValueEqual(scene.count(cube, Blocks.DIRT), 18, Component.literal("the six other dirt blocks of the plane went, the obelisk's two cells are no dirt"));
				assertStands(helper, scene.level, grave, "3x3");
				helper.assertTrue(scene.air(scene.abs(3, 2, 2)) && scene.air(scene.abs(3, 2, 3)) && scene.air(scene.abs(3, 4, 3)), "and the plane's dirt around it went");
			} finally {
				for (BlockBreaker.Job job : BlockBreaker.jobsOf(p)) job.cancel();
				ManaTestUtil.done(p);
				owner.leave();
				scene.close();
			}
		}, "earth_rumble");
		helper.succeed();
	}

	/** The Ров stops at the obelisk in its way and says why: «обелиск», after the three columns it could cut; the obelisk stands. */
	@GameTest(skyAccess = true)
	public void theTrenchStopsAtIt(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			BlockScene scene = new BlockScene(helper);
			TrenchGameTest.Digger d = new TrenchGameTest.Digger(helper, GameType.SURVIVAL);
			TestUtil.Connected owner = TestUtil.connect(helper);
			try {
				TrenchGameTest.Field.flat(scene);
				// The record's owner is a connected player too; he stands out of the way (people in the trench stop it)
				Vec3 away = helper.absoluteVec(new Vec3(11.5, 3, 12.5));
				owner.player().snapTo(away.x, away.y, away.z);
				scene.setAbs(scene.abs(6, 1, 3), Blocks.AIR.defaultBlockState());
				scene.setAbs(scene.abs(6, 2, 3), Blocks.AIR.defaultBlockState());
				Grave grave = ObeliskTestUtil.make(scene.level, owner.player(), scene.abs(6, 1, 3), ObeliskTestUtil.stack(Items.APPLE, 1));
				d.stand(scene, 1, 3, 3, 3, 2, 3);
				d.cues();
				d.press(helper);
				d.run(12);
				helper.assertTrue(scene.air(scene.abs(5, 2, 3)) && scene.air(scene.abs(5, 1, 4)), "three columns are cut");
				helper.assertTrue(scene.is(scene.abs(6, 2, 4), Blocks.DIRT) && scene.is(scene.abs(6, 1, 4), Blocks.DIRT), "the column with the obelisk is not");
				helper.assertValueEqual(d.cues(), List.of(Cue.INTERRUPT), Component.literal("the cut stops short with the interrupt"));
				assertStands(helper, scene.level, grave, "the Ров");
			} finally {
				d.close();
				owner.leave();
				scene.close();
			}
		}, "earth_rumble");
		helper.succeed();
	}

	/** A trench whose very first column holds an obelisk's cell is refused before anything is cut or paid: with the REFUSE cue. */
	@GameTest(skyAccess = true)
	public void theTrenchCannotStartBesideIt(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			BlockScene scene = new BlockScene(helper);
			TrenchGameTest.Digger d = new TrenchGameTest.Digger(helper, GameType.SURVIVAL);
			TestUtil.Connected owner = TestUtil.connect(helper);
			try {
				TrenchGameTest.Field.flat(scene);
				Vec3 away = helper.absoluteVec(new Vec3(11.5, 3, 12.5));
				owner.player().snapTo(away.x, away.y, away.z);
				scene.setAbs(scene.abs(3, 1, 4), Blocks.AIR.defaultBlockState());
				scene.setAbs(scene.abs(3, 2, 4), Blocks.AIR.defaultBlockState());
				Grave grave = ObeliskTestUtil.make(scene.level, owner.player(), scene.abs(3, 1, 4), ObeliskTestUtil.stack(Items.APPLE, 1));
				d.stand(scene, 1, 3, 3, 3, 2, 3);
				d.cues();
				DispatchReport refused = d.press(helper);
				helper.assertValueEqual(refused.cues(), List.of(Cue.REFUSE), Component.literal("refused at the first column"));
				helper.assertValueEqual(ManaService.centi(d.player), 1000, Component.literal("nothing spent"));
				helper.assertTrue(CooldownService.ready(d.player, TestUtil.id("trench")), "no lock");
				helper.assertTrue(scene.is(scene.abs(3, 2, 3), Blocks.DIRT), "nothing cut");
				assertStands(helper, scene.level, grave, "the refused Ров");
			} finally {
				d.close();
				owner.leave();
				scene.close();
			}
		}, "earth_rumble");
		helper.succeed();
	}

	/**
	 * The code of the Подруб, which «Рубка целиком» (0.3.16) reuses: a trunk's fall looks for free cells to lie in (air or
	 * replaceable), and the obelisk's halves are neither. The tree east of the owner would lie across the obelisk; it takes another
	 * side, the obelisk stands, and no log lies in either of its cells.
	 */
	@GameTest(skyAccess = true, padding = 4)
	public void theFallenTreeAvoidsIt(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			try (WindfallScene s = new WindfallScene(helper)) {
				{
					BlockPos base = s.tree();
					BlockPos lower = s.at(6, 1, 3);
					Grave grave = ObeliskTestUtil.make(s.level, s.player(), lower, ObeliskTestUtil.stack(Items.APPLE, 1));
					UndercutGameTest.assertTaken(helper, s, base, "oak");
					s.finish();
					helper.assertValueEqual(Undercut.pending(s.player().getUUID()), 0, Component.literal("the tree is down"));
					assertStands(helper, s.level, grave, "the fall");
					helper.assertTrue(s.level.getBlockState(lower).is(GravesRegistry.GRAVE_BLOCK) && s.level.getBlockState(lower.above()).is(GravesRegistry.GRAVE_BLOCK),
						"no log replaced either half");
					helper.assertValueEqual(s.logs(), 5, Component.literal("the five logs lie somewhere else"));
				}
			}
		}, "windfall");
		helper.succeed();
	}

	// ----- Breaking it by hand

	private static Grave pair(GameTestHelper helper, ServerPlayer owner, int x, int z) {
		return ObeliskTestUtil.make(helper.getLevel(), owner, at(helper, x, 1, z), ObeliskTestUtil.stack(Items.APPLE, 1));
	}

	/**
	 * A survival player cannot break either half (the gate refuses before anything else, the block does not change, the record
	 * stays, he is told), and neither can a creative player who is no admin.
	 */
	@GameTest
	public void survivalAndCreativeNonAdminAreRefused(GameTestHelper helper) {
		TestUtil.Connected c = ObeliskTestUtil.survivor(helper, 5.5, 1, 5.5);
		try {
			ServerPlayer p = c.player();
			ServerLevel level = helper.getLevel();
			Grave grave = pair(helper, p, 3, 3);
			BlockPos lower = grave.getLocation().blockPos();
			c.sent();
			CueLog.heard(p);
			for (BlockPos half : List.of(lower, lower.above())) {
				helper.assertFalse(p.gameMode.destroyBlock(half), "survival: the break of " + half + " is refused");
				assertStands(helper, level, grave, "survival");
				helper.assertValueEqual(CueLog.heard(p), List.of(Cue.REFUSE), Component.literal("survival: the refusal sounds at " + half));
			}
			p.setGameMode(GameType.CREATIVE);
			for (BlockPos half : List.of(lower, lower.above())) {
				helper.assertFalse(p.gameMode.destroyBlock(half), "creative without rights: the break of " + half + " is refused");
				assertStands(helper, level, grave, "creative non-admin");
				helper.assertValueEqual(CueLog.heard(p), List.of(Cue.REFUSE), Component.literal("creative non-admin: the refusal sounds at " + half));
			}
			List<String> told = TestUtil.Connected.only(c.sent(), ClientboundSystemChatPacket.class).stream()
				.filter(ClientboundSystemChatPacket::overlay).map(packet -> packet.content().getString()).toList();
			helper.assertTrue(told.isEmpty(), "and no line on the action bar: " + told);
			helper.assertValueEqual(ObeliskTestUtil.onGround(helper), 0, Component.literal("nothing fell out"));
		} finally {
			c.leave();
		}
		helper.succeed();
	}

	/**
	 * A creative admin's break is the one way out: whichever half he breaks, the stacks lie on the ground as protected items (they
	 * never despawn, nothing hurts them), the stored XP as orbs, the record and both blocks are gone, the admins are told, and
	 * the master stack is among the items.
	 */
	@GameTest
	public void aCreativeAdminRemovesItAndEverythingDrops(GameTestHelper helper) {
		MinecraftServer server = helper.getLevel().getServer();
		TestUtil.withMasters(helper, () -> {
			FakePlayer admin = TestUtil.fakePlayer(helper, GameType.CREATIVE);
			TestUtil.Connected owner = TestUtil.connect(helper);
			TestUtil.op(server, admin.nameAndId(), LevelBasedPermissionSet.GAMEMASTER);
			try {
				ServerLevel level = helper.getLevel();
				for (int half = 0; half < 2; half++) {
					ItemStack master = TestUtil.master(helper, "iron_heart", owner.player().nameAndId());
					Grave grave = ObeliskTestUtil.makeWithXp(level, owner.player(), at(helper, 3, 1, 3), 21, ObeliskTestUtil.stack(Items.DIAMOND, 3), master);
					BlockPos lower = grave.getLocation().blockPos();
					helper.assertFalse(admin.gameMode.destroyBlock(half == 0 ? lower : lower.above()), "the vanilla break is cancelled: the module removed it");
					helper.assertTrue(grave.isRemoved(), "the record is gone");
					helper.assertTrue(level.getBlockState(lower).isAir() && level.getBlockState(lower.above()).isAir(), "both halves are gone");
					AABB around = new AABB(lower).inflate(3);
					List<ItemEntity> items = level.getEntitiesOfClass(ItemEntity.class, around);
					helper.assertValueEqual(items.size(), 2, Component.literal("the two stacks lie there"));
					boolean diamonds = false;
					boolean masterThere = false;
					for (ItemEntity item : items) {
						helper.assertTrue(item.isInvulnerable() && item.getAge() < 0, "protected: invulnerable and never despawning");
						if (item.getItem().is(Items.DIAMOND) && item.getItem().getCount() == 3) diamonds = true;
						if (Artifacts.isMaster(item.getItem())) masterThere = true;
					}
					helper.assertTrue(diamonds && masterThere, "the diamonds and the master stack");
					int xp = 0;
					for (ExperienceOrb orb : level.getEntitiesOfClass(ExperienceOrb.class, around)) xp += orb.getValue();
					helper.assertValueEqual(xp, 21, Component.literal("the stored XP lies there as orbs"));
					helper.assertTrue(AdminChannel.recent().stream().anyMatch(line -> line.contains("Обелиск игрока " + owner.player().getPlainTextName() + " убран администратором")),
						"the admins are told: " + AdminChannel.recent());
					items.forEach(ItemEntity::discard);
					level.getEntitiesOfClass(ExperienceOrb.class, around).forEach(ExperienceOrb::discard);
				}
			} finally {
				TestUtil.deop(server, admin.nameAndId());
				owner.leave();
				admin.getInventory().clearContent();
			}
		}, "iron_heart");
		helper.succeed();
	}

	/** A block of the obelisk with no record at all (a lost data file) is an admin's to break and nobody else's. */
	@GameTest
	public void aBlockWithoutARecordIsAnAdminsToBreak(GameTestHelper helper) {
		MinecraftServer server = helper.getLevel().getServer();
		ServerLevel level = helper.getLevel();
		FakePlayer admin = TestUtil.fakePlayer(helper, GameType.CREATIVE);
		FakePlayer stranger = TestUtil.fakePlayer(helper, GameType.CREATIVE);
		TestUtil.op(server, admin.nameAndId(), LevelBasedPermissionSet.GAMEMASTER);
		BlockPos lower = at(helper, 3, 1, 3);
		try {
			BlockState base = GravesRegistry.GRAVE_BLOCK.defaultBlockState();
			level.setBlock(lower, base.setValue(BlockStateProperties.DOUBLE_BLOCK_HALF, DoubleBlockHalf.LOWER), Block.UPDATE_ALL);
			level.setBlock(lower.above(), base.setValue(BlockStateProperties.DOUBLE_BLOCK_HALF, DoubleBlockHalf.UPPER), Block.UPDATE_ALL);
			helper.assertTrue(GravesApi.getGraveAtCell(level.dimension().identifier(), lower).isEmpty(), "no record");
			helper.assertFalse(stranger.gameMode.destroyBlock(lower.above()), "a creative non-admin is refused");
			helper.assertTrue(level.getBlockState(lower.above()).is(GravesRegistry.GRAVE_BLOCK), "the upper half stands");
			helper.assertTrue(admin.gameMode.destroyBlock(lower.above()), "an admin breaks the plain block");
			helper.assertTrue(level.getBlockState(lower.above()).isAir(), "it is gone");
		} finally {
			TestUtil.deop(server, admin.nameAndId());
			level.setBlock(lower, Blocks.AIR.defaultBlockState(), Block.UPDATE_ALL);
			level.setBlock(lower.above(), Blocks.AIR.defaultBlockState(), Block.UPDATE_ALL);
		}
		helper.succeed();
	}

	// ----- /setblock, the hopper, the spawn protection

	/**
	 * An admin's /setblock over either half deletes a block and not the record: the stacks stay in the record, and the manager puts the
	 * block back (the lower half at once, the upper one within the second, when it finds one half missing).
	 */
	@GameTest(maxTicks = 50)
	public void setblockOverAHalfKeepsTheRecord(GameTestHelper helper) {
		MinecraftServer server = helper.getLevel().getServer();
		ServerLevel level = helper.getLevel();
		TestUtil.Connected c = TestUtil.connect(helper);
		Grave lowerHit = pair(helper, c.player(), 1, 1);
		Grave upperHit = pair(helper, c.player(), 5, 5);
		for (Grave grave : List.of(lowerHit, upperHit)) {
			BlockPos target = grave == lowerHit ? grave.getLocation().blockPos() : grave.getLocation().blockPos().above();
			TestUtil.Reply setblock = TestUtil.command(server, server.createCommandSourceStack(), "setblock " + target.getX() + " " + target.getY() + " " + target.getZ() + " air");
			helper.assertTrue(setblock.succeeded(), "setblock: " + setblock);
			helper.assertFalse(grave.hasBlocks(level), "the half is gone for now");
			helper.assertFalse(grave.isRemoved(), "but the record stays");
			helper.assertValueEqual(grave.stackCount(), 1, Component.literal("with its stack"));
		}
		helper.runAtTickTime(40, () -> {
			try {
				for (Grave grave : List.of(lowerHit, upperHit)) {
					helper.assertTrue(grave.hasBlocks(level), "the block is back");
					helper.assertFalse(grave.isRemoved(), "the record is whole");
					helper.assertValueEqual(grave.stackCount(), 1, Component.literal("with its stack"));
				}
			} finally {
				c.leave();
			}
			helper.succeed();
		});
	}

	/** The block entity is no container and has no item storage: a hopper under it, or one pushing into it, moves nothing. */
	@GameTest(maxTicks = 50)
	public void aHopperMovesNothing(GameTestHelper helper) {
		ServerLevel level = helper.getLevel();
		TestUtil.Connected c = TestUtil.connect(helper);
		Grave grave = ObeliskTestUtil.make(level, c.player(), at(helper, 3, 2, 3), ObeliskTestUtil.stack(Items.DIAMOND, 5), ObeliskTestUtil.stack(Items.APPLE, 2));
		BlockPos lower = grave.getLocation().blockPos();
		BlockEntity entity = level.getBlockEntity(lower);
		helper.assertTrue(entity instanceof GraveBlockEntity, "the block entity");
		helper.assertFalse(entity instanceof net.minecraft.world.Container, "it is no Container");
		helper.assertFalse(entity instanceof net.minecraft.world.WorldlyContainer, "no WorldlyContainer either");
		for (Direction side : new Direction[] {null, Direction.UP, Direction.DOWN, Direction.NORTH}) {
			helper.assertTrue(ItemStorage.SIDED.find(level, lower, side) == null, "no item storage from " + side);
		}
		// A hopper right under the lower half sucks from above; one beside it, facing it, pushes into it
		BlockPos below = lower.below();
		level.setBlock(below, Blocks.HOPPER.defaultBlockState().setValue(HopperBlock.FACING, Direction.DOWN), Block.UPDATE_ALL);
		BlockPos beside = lower.east();
		level.setBlock(beside, Blocks.HOPPER.defaultBlockState().setValue(HopperBlock.FACING, Direction.WEST), Block.UPDATE_ALL);
		net.minecraft.world.level.block.entity.HopperBlockEntity pusher = (net.minecraft.world.level.block.entity.HopperBlockEntity) level.getBlockEntity(beside);
		pusher.setItem(0, new ItemStack(Items.STONE, 4));
		helper.runAtTickTime(40, () -> {
			try {
				helper.assertValueEqual(ObeliskTestUtil.counts(grave).get(Items.DIAMOND), 5, Component.literal("the diamonds are still inside"));
				helper.assertValueEqual(ObeliskTestUtil.counts(grave).get(Items.APPLE), 2, Component.literal("and the apples"));
				helper.assertFalse(ObeliskTestUtil.counts(grave).containsKey(Items.STONE), "nothing was pushed in");
				helper.assertTrue(((net.minecraft.world.level.block.entity.HopperBlockEntity) level.getBlockEntity(below)).isEmpty(), "the hopper under it holds nothing");
				helper.assertValueEqual(pusher.getItem(0).getCount(), 4, Component.literal("the pushing hopper still holds its stone"));
				helper.assertTrue(grave.hasBlocks(level) && !grave.isRemoved(), "and the obelisk stands");
				helper.assertValueEqual(grave.stackCount(), 2, Component.literal("with both stacks"));
			} finally {
				c.leave();
			}
			helper.succeed();
		});
	}

	/**
	 * On a dedicated server with the spawn protection above 0 and an operator on the list, handleUseItemOn asks
	 * MinecraftServer.isUnderSpawnProtection first and drops the use of a block near the world spawn for a player who is no operator.
	 * The module wraps that call (a mixin on handleUseItemOn): the use of an obelisk's half is never protected, every other cell
	 * keeps the server's answer. The game-test server is no dedicated server and protects nothing, so the wrap's handler is called
	 * as the game would call it, with an «original» that says protected; that it applies at all is checked at start-up (the
	 * injection is required). The dedicated-server check with a real non-operator is on the list of real-game checks.
	 */
	@GameTest
	public void spawnProtectionDoesNotCloseTheView(GameTestHelper helper) {
		MinecraftServer server = helper.getLevel().getServer();
		ServerLevel level = helper.getLevel();
		TestUtil.Connected c = TestUtil.connect(helper);
		try {
			ServerPlayer p = c.player();
			Grave grave = pair(helper, p, 3, 3);
			BlockPos lower = grave.getLocation().blockPos();
			Method wrap = null;
			for (Method method : net.minecraft.server.network.ServerGamePacketListenerImpl.class.getDeclaredMethods()) {
				if (method.getName().contains("useIsNotSpawnProtected")) wrap = method;
			}
			helper.assertTrue(wrap != null, "the module's wrap is on ServerGamePacketListenerImpl");
			wrap.setAccessible(true);
			com.llamalad7.mixinextras.injector.wrapoperation.Operation<Boolean> protectedHere = args -> true;
			for (BlockPos half : List.of(lower, lower.above())) {
				helper.assertFalse(call(wrap, p, server, level, half, protectedHere), "the use of " + half + " is not spawn-protected");
			}
			helper.assertTrue(call(wrap, p, server, level, lower.east(), protectedHere), "a plain cell keeps the answer: protected");
			helper.assertTrue(call(wrap, p, server, level, lower.above(2), protectedHere), "so does the cell over the obelisk");
			com.llamalad7.mixinextras.injector.wrapoperation.Operation<Boolean> free = args -> false;
			helper.assertFalse(call(wrap, p, server, level, lower.east(), free), "and an unprotected one stays unprotected");
		} catch (ReflectiveOperationException e) {
			throw new IllegalStateException(e);
		} finally {
			c.leave();
		}
		helper.succeed();
	}

	private static boolean call(Method wrap, ServerPlayer p, MinecraftServer server, ServerLevel level, BlockPos pos,
			com.llamalad7.mixinextras.injector.wrapoperation.Operation<Boolean> original) throws ReflectiveOperationException {
		return (Boolean) wrap.invoke(p.connection, server, level, pos, p, original);
	}
}
