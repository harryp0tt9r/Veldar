package dev.veldar.test;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.BiConsumer;
import java.util.function.BooleanSupplier;

import org.jspecify.annotations.Nullable;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Holder;
import net.minecraft.core.SectionPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ClientboundContainerSetSlotPacket;
import net.minecraft.network.protocol.game.ClientboundSystemChatPacket;
import net.minecraft.network.protocol.game.ServerboundRenameItemPacket;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.players.NameAndId;
import net.minecraft.util.ProblemReporter;
import net.minecraft.world.Container;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.SimpleMenuProvider;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.animal.bee.Bee;
import net.minecraft.world.entity.animal.dolphin.Dolphin;
import net.minecraft.world.entity.animal.parrot.Parrot;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.monster.piglin.Piglin;
import net.minecraft.world.entity.monster.zombie.Zombie;
import net.minecraft.world.entity.npc.InventoryCarrier;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.vehicle.minecart.MinecartHopper;
import net.minecraft.world.inventory.AnvilMenu;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.inventory.GrindstoneMenu;
import net.minecraft.world.inventory.ShulkerBoxMenu;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.BundleContents;
import net.minecraft.world.item.component.ItemContainerContents;
import net.minecraft.world.item.crafting.CraftingInput;
import net.minecraft.world.item.crafting.Ingredient;
import net.minecraft.world.item.crafting.PlacementInfo;
import net.minecraft.world.item.crafting.Recipe;
import net.minecraft.world.item.crafting.RecipeHolder;
import net.minecraft.world.item.crafting.RecipeManager;
import net.minecraft.world.item.crafting.RecipeType;
import net.minecraft.world.item.crafting.RepairItemRecipe;
import net.minecraft.world.item.crafting.ShapedRecipe;
import net.minecraft.world.item.crafting.ShapelessRecipe;
import net.minecraft.world.item.crafting.SingleItemRecipe;
import net.minecraft.world.item.crafting.SingleRecipeInput;
import net.minecraft.world.item.crafting.SmithingRecipe;
import net.minecraft.world.item.crafting.SmithingRecipeInput;
import net.minecraft.world.item.enchantment.Enchantment;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DispenserBlock;
import net.minecraft.world.level.block.entity.AbstractFurnaceBlockEntity;
import net.minecraft.world.level.block.entity.BeehiveBlockEntity;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.HopperBlockEntity;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.storage.LevelData;
import net.minecraft.world.level.storage.TagValueInput;
import net.minecraft.world.level.storage.TagValueOutput;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import net.fabricmc.fabric.api.entity.FakePlayer;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerEntityEvents;
import net.fabricmc.fabric.api.gametest.v1.GameTest;

import dev.veldar.artifact.ArtifactData;
import dev.veldar.artifact.ArtifactSchema;
import dev.veldar.artifact.Artifacts;
import dev.veldar.access.AccessResult;
import dev.veldar.access.AccessService;
import dev.veldar.artifact.VeldarSeason;
import dev.veldar.data.MasterRegistry;
import dev.veldar.data.VeldarAttachments;
import dev.veldar.item.VeldarComponents;
import dev.veldar.item.VeldarItems;
import dev.veldar.master.MasterDef;
import dev.veldar.master.MasterItems;
import dev.veldar.master.MasterService;
import dev.veldar.master.Masters;
import dev.veldar.protect.Protection;
import dev.veldar.protect.ProtectionNotice;
import dev.veldar.text.AdminChannel;
import dev.veldar.text.Cues;
import dev.veldar.text.Cues.Cue;

/**
 * The protections of 0.1.12 (§9): dropped protected stacks, the void, shulker slots and bundles, hoppers and droppers,
 * every recipe, furnace fuel, the anvil and the grindstone with their notices, the integrity rule for every artifact,
 * and mobs that carry a master (A51). Every protected kind is tried: the masters, a blank master, the Hearth item and a
 * master id on a vanilla item, next to plain items that the same rule lets through. Blocks, entities and game rules a
 * test changes are put back in that test.
 */
public class ProtectionGameTest {
	private static final int INFINITE_AGE = -32768;

	// Lava, fire and cactus cells, an explosion and lightning: the masters and a bow with a master id survive (the bow
	// burns by its item, so only the invulnerability keeps it), a plain diamond sword in the same cell is destroyed
	@GameTest(maxTicks = 80)
	public void droppedSurvives(GameTestHelper helper) {
		ServerLevel level = helper.getLevel();
		// Row z=1: three lava pits in stone; row z=4: fire on netherrack; row z=6: cacti on sand
		for (int x = 0; x <= 6; x++) {
			for (int z = 0; z <= 2; z++) helper.setBlock(x, 0, z, Blocks.STONE);
			helper.setBlock(x, 1, 0, Blocks.STONE);
			helper.setBlock(x, 1, 2, Blocks.STONE);
		}
		for (int x = 0; x <= 6; x += 2) helper.setBlock(x, 1, 1, Blocks.STONE);
		int[] cells = {1, 3, 5};
		for (int x : cells) {
			helper.setBlock(x, 1, 1, Blocks.LAVA);
			helper.setBlock(x, 0, 4, Blocks.NETHERRACK);
			helper.setBlock(x, 1, 4, Blocks.FIRE);
			helper.setBlock(x, 0, 6, Blocks.SAND);
			helper.setBlock(x, 1, 6, Blocks.CACTUS);
		}
		List<ItemEntity> survivors = new ArrayList<>();
		List<ItemEntity> controls = new ArrayList<>();
		try {
			for (int z : new int[] {1, 4, 6}) {
				double y = z == 6 ? 2.3 : 1.2;
				survivors.add(drop(helper, master(helper, "dry_wind"), 1.5, y, z + 0.5));
				controls.add(drop(helper, new ItemStack(Items.DIAMOND_SWORD), 3.5, y, z + 0.5));
				survivors.add(drop(helper, onVanilla(Items.BOW, "snake_tongue"), 5.5, y, z + 0.5));
			}
			// An explosion high above the rows (radius 3, no block damage)
			survivors.add(drop(helper, master(helper, "great_serpent"), 6.0, 6.0, 6.5));
			survivors.add(drop(helper, onVanilla(Items.BOW, "snake_tongue"), 6.5, 6.0, 7.0));
			controls.add(drop(helper, new ItemStack(Items.DIAMOND_PICKAXE), 7.0, 6.0, 6.5));
			Vec3 blast = helper.absoluteVec(new Vec3(6.5, 6.0, 6.5));
			level.explode(null, blast.x, blast.y, blast.z, 1.5F, Level.ExplosionInteraction.NONE);
			// Lightning, as the bolt's damage source
			ItemEntity struck = drop(helper, master(helper, "windfall"), 6.5, 3.0, 3.5);
			ItemEntity struckPlain = drop(helper, new ItemStack(Items.DIAMOND_AXE), 6.5, 3.0, 2.5);
			survivors.add(struck);
			controls.add(struckPlain);
			helper.assertFalse(struck.hurtServer(level, level.damageSources().lightningBolt(), 50F), "lightning hurt a master");
			struckPlain.hurtServer(level, level.damageSources().lightningBolt(), 50F);
			helper.assertTrue(struck.isAlive() && struckPlain.isRemoved(), "lightning: the master stays, the plain axe is gone");
		} catch (Throwable t) {
			survivors.forEach(Entity::discard);
			controls.forEach(Entity::discard);
			clearArea(helper);
			throw t;
		}
		helper.runAfterDelay(50, () -> {
			try {
				for (ItemEntity item : survivors) {
					helper.assertTrue(item.isAlive() && !item.isRemoved(), "destroyed: " + TestUtil.describe(item.getItem()) + " at " + item.position());
				}
				for (ItemEntity item : controls) {
					helper.assertTrue(item.isRemoved(), "the cell did not destroy the plain " + item.getItem() + " at " + item.position());
				}
			} finally {
				survivors.forEach(Entity::discard);
				controls.forEach(Entity::discard);
				clearArea(helper);
			}
			helper.succeed();
		});
	}

	// Never despawns, takes no damage, and keeps both through a save and a second load event; plain stacks age as before
	@GameTest
	public void neverDespawns(GameTestHelper helper) throws ReflectiveOperationException {
		ServerLevel level = helper.getLevel();
		List<ItemEntity> spawned = new ArrayList<>();
		try {
			for (ItemStack probe : protectedProbes(helper)) {
				String what = TestUtil.describe(probe);
				ItemEntity item = drop(helper, probe, 2.5, 1, 2.5);
				spawned.add(item);
				helper.assertTrue(item.getAge() == INFINITE_AGE && item.isPermanentlyInvulnerable(), "protected on spawn: " + what);
				// A chunk load fires ENTITY_LOAD again: nothing changes
				ServerEntityEvents.ENTITY_LOAD.invoker().onLoad(item, level);
				helper.assertTrue(item.getAge() == INFINITE_AGE && item.isPermanentlyInvulnerable(), "idempotent: " + what);
				helper.assertFalse(item.hurtServer(level, level.damageSources().generic(), 1000F), "generic damage hurt " + what);
				item.tick();
				helper.assertTrue(item.isAlive() && item.getAge() == INFINITE_AGE, "a tick ages " + what);
				TagValueOutput out = TagValueOutput.createWithContext(ProblemReporter.DISCARDING, TestUtil.regs(helper));
				item.saveWithoutId(out);
				ItemEntity loaded = new ItemEntity(EntityTypes.ITEM, level);
				loaded.load(TagValueInput.create(ProblemReporter.DISCARDING, TestUtil.regs(helper), out.buildResult()));
				helper.assertTrue(loaded.getAge() == INFINITE_AGE && loaded.isPermanentlyInvulnerable(), "saved and loaded: " + what);
			}
			// Controls: a plain stack and a player artifact age, are hurt and despawn at 6000 ticks
			ItemEntity plain = drop(helper, new ItemStack(Items.NETHERITE_SWORD), 2.5, 1, 2.5);
			ItemEntity framed = drop(helper, TestUtil.framed(helper, Items.DIAMOND_SWORD, TestUtil.player()), 2.5, 1, 2.5);
			spawned.add(plain);
			spawned.add(framed);
			for (ItemEntity item : List.of(plain, framed)) {
				helper.assertTrue(item.getAge() == 0 && !item.isPermanentlyInvulnerable(), "an ordinary item: " + item.getItem());
			}
			Field age = ItemEntity.class.getDeclaredField("age");
			age.setAccessible(true);
			age.setInt(plain, 5999);
			plain.tick();
			helper.assertTrue(plain.isRemoved(), "control: a plain item despawns at 6000 ticks");
			helper.assertTrue(framed.hurtServer(level, level.damageSources().generic(), 1000F) && framed.isRemoved(), "control: a player artifact is destroyed");
		} finally {
			spawned.forEach(Entity::discard);
		}
		helper.succeed();
	}

	/**
	 * 0.2.14: a shulker box ITEM that holds a master (genuine of its owner, an older stack of a reissued master, an unissued
	 * master, a master id on a vanilla item, a blank master item, a master two boxes deep) never despawns and takes no damage
	 * either, and keeps both through a save and a second load event. Boxes with nothing, a plain sword or a player
	 * artifact age, are hurt and despawn as before.
	 */
	@GameTest
	public void shulkerItemWithMasterNeverDespawns(GameTestHelper helper) throws ReflectiveOperationException {
		ServerLevel level = helper.getLevel();
		MinecraftServer server = level.getServer();
		MasterDef def = TestUtil.def("dry_wind");
		List<ItemEntity> spawned = new ArrayList<>();
		Field age = ItemEntity.class.getDeclaredField("age");
		age.setAccessible(true);
		try {
			TestUtil.withMasters(helper, () -> {
				MasterRegistry registry = TestUtil.registry(helper);
				registry.restore(def.id(), null);
				registry.restore(TestUtil.id("great_serpent"), null);
				NameAndId owner = TestUtil.player();
				ItemStack genuine = MasterService.issue(server, def, owner).orElseThrow().stack();
				ItemStack stale = MasterService.issue(server, TestUtil.def("great_serpent"), owner).orElseThrow().stack();
				MasterService.reissue(server, TestUtil.def("great_serpent"), TestUtil.player());
				helper.assertValueEqual(AccessService.check(owner.id(), stale, registry), AccessResult.DENIED, Component.literal("the former owner lost access"));
				ItemStack deep = box(box(master(helper, "night_hag")));
				List<ItemStack> keepers = List.of(box(genuine), box(stale), box(master(helper, "windfall")), box(onVanilla(Items.STICK, "not_in_table")),
					box(new ItemStack(VeldarItems.WINDFALL)), box(new ItemStack(Items.NETHERITE_SWORD), master(helper, "iron_heart")), deep);
				for (ItemStack keeper : keepers) {
					helper.assertTrue(Protection.holdsProtected(keeper) && !Protection.isProtected(keeper), "holds a protected stack: " + keeper);
					ItemEntity item = drop(helper, keeper, 2.5, 1, 2.5);
					spawned.add(item);
					helper.assertTrue(item.getAge() == INFINITE_AGE && item.isPermanentlyInvulnerable(), "protected on spawn: " + keeper);
					ServerEntityEvents.ENTITY_LOAD.invoker().onLoad(item, level);
					helper.assertTrue(item.getAge() == INFINITE_AGE && item.isPermanentlyInvulnerable(), "idempotent: " + keeper);
					helper.assertFalse(item.hurtServer(level, level.damageSources().generic(), 1000F), "generic damage hurt " + keeper);
					item.tick();
					helper.assertTrue(item.isAlive() && item.getAge() == INFINITE_AGE, "a tick ages " + keeper);
					TagValueOutput out = TagValueOutput.createWithContext(ProblemReporter.DISCARDING, TestUtil.regs(helper));
					item.saveWithoutId(out);
					ItemEntity loaded = new ItemEntity(EntityTypes.ITEM, level);
					loaded.load(TagValueInput.create(ProblemReporter.DISCARDING, TestUtil.regs(helper), out.buildResult()));
					helper.assertTrue(loaded.getAge() == INFINITE_AGE && loaded.isPermanentlyInvulnerable(), "saved and loaded: " + keeper);
					helper.assertTrue(Protection.holdsProtected(loaded.getItem()), "the box kept its master through the save: " + keeper);
				}
				List<ItemStack> controls = List.of(new ItemStack(Items.SHULKER_BOX), box(new ItemStack(Items.NETHERITE_SWORD)),
					box(TestUtil.framed(helper, Items.DIAMOND_SWORD, TestUtil.player())));
				for (ItemStack control : controls) {
					helper.assertFalse(Protection.holdsProtected(control), "control holds nothing protected: " + control);
					ItemEntity plain = drop(helper, control, 2.5, 1, 2.5);
					spawned.add(plain);
					helper.assertTrue(plain.getAge() == 0 && !plain.isPermanentlyInvulnerable(), "an ordinary box: " + control);
					setAge(age, plain, 5999);
					plain.tick();
					helper.assertTrue(plain.isRemoved(), "control: an ordinary box despawns at 6000 ticks: " + control);
				}
				helper.assertFalse(Protection.holdsProtected(box(new ItemStack(Items.NETHERITE_SWORD))), "a box of plain things");
			}, "dry_wind", "great_serpent");
		} finally {
			spawned.forEach(Entity::discard);
			clearArea(helper);
		}
		helper.succeed();
	}

	private static void setAge(Field age, ItemEntity item, int value) {
		try {
			age.setInt(item, value);
		} catch (IllegalAccessException e) {
			throw new AssertionError(e);
		}
	}

	// A shulker box item with the given stacks in its slots (what /give, a pick-up of a filled placed box and loot make)
	static ItemStack box(ItemStack... inside) {
		ItemStack box = new ItemStack(Items.SHULKER_BOX);
		box.set(DataComponents.CONTAINER, ItemContainerContents.fromItems(List.of(inside)));
		return box;
	}

	/**
	 * D11: 64 blocks under the floor a protected stack goes to the world's respawn point, one block above its surface, from
	 * any dimension, and the admins are told; a plain stack is discarded as before. 26.3 keeps no spawn chunks loaded, so
	 * the first part moves the respawn point to a column far from every loaded chunk (and back in the same step). Where a
	 * stack must land is read from the column's blocks, not from the heightmap the rescue reads.
	 */
	@GameTest(maxTicks = 100)
	public void voidRescue(GameTestHelper helper) {
		ServerLevel level = helper.getLevel();
		MinecraftServer server = level.getServer();
		ServerLevel home = server.findRespawnDimension();
		LevelData.RespawnData respawn = server.getRespawnData();
		BlockPos spawn = respawn.pos();
		Vec3 column = helper.absoluteVec(new Vec3(2.5, 1, 2.5));
		// 40000 blocks and more from the tests, which lie around the respawn point
		BlockPos far = new BlockPos(spawn.getX() > 0 ? -40000 : 40000, spawn.getY(), spawn.getZ() > 0 ? -40000 : 40000);
		List<Entity> rescued = new ArrayList<>();
		server.setRespawnData(LevelData.RespawnData.of(respawn.dimension(), far, 0F, 0F));
		try {
			helper.assertFalse(home.hasChunk(SectionPos.blockToSectionCoord(far.getX()), SectionPos.blockToSectionCoord(far.getZ())),
				"the far column is loaded already");
			ItemEntity serpent = new ItemEntity(level, column.x, level.getMinY() - 70, column.z, master(helper, "great_serpent"));
			level.addFreshEntity(serpent);
			rescued.add(serpent);
			serpent.checkBelowWorld();
			Vec3 expected = landing(home, far);
			helper.assertTrue(expected.y > home.getMinY() + 2, "the far column has ground: " + expected);
			helper.assertTrue(!serpent.isRemoved() && serpent.level() == home && serpent.position().equals(expected),
				"rescued to " + expected + ": " + serpent.position() + (serpent.isRemoved() ? " (removed)" : ""));
			helper.assertTrue(serpent.getDeltaMovement().equals(Vec3.ZERO), "the fall stopped");
			helper.assertTrue(AdminChannel.recent().contains("Вещь мастера Полоз упала в пустоту и возвращена на точку возрождения мира."),
				"admins told: " + AdminChannel.recent());

			// 0.2.14: a shulker box item with a master inside is rescued too, and the admins hear of the master, not of the box
			ItemEntity boxed = new ItemEntity(level, column.x, level.getMinY() - 70, column.z, box(master(helper, "storm_petrel")));
			level.addFreshEntity(boxed);
			rescued.add(boxed);
			boxed.checkBelowWorld();
			helper.assertTrue(!boxed.isRemoved() && boxed.position().equals(expected) && Protection.holdsProtected(boxed.getItem()),
				"the box with a master rescued: " + boxed.position() + (boxed.isRemoved() ? " (removed)" : ""));
			helper.assertTrue(AdminChannel.recent().contains("Вещь мастера Буревестник упала в пустоту и возвращена на точку возрождения мира."),
				"admins told of the master in the box: " + AdminChannel.recent());
			ItemEntity emptyBox = new ItemEntity(level, column.x, level.getMinY() - 70, column.z, box(new ItemStack(Items.NETHERITE_SWORD)));
			level.addFreshEntity(emptyBox);
			emptyBox.checkBelowWorld();
			helper.assertTrue(emptyBox.isRemoved(), "control: a box of plain things is discarded in the void");

			ItemEntity hearth = new ItemEntity(level, column.x, level.getMinY() - 70, column.z, new ItemStack(VeldarItems.LAST_HEARTH));
			level.addFreshEntity(hearth);
			rescued.add(hearth);
			hearth.checkBelowWorld();
			helper.assertTrue(!hearth.isRemoved() && hearth.position().equals(expected), "the Hearth item rescued: " + hearth.position());
			helper.assertTrue(AdminChannel.recent().contains("Последний Очаг упал в пустоту и возвращён на точку возрождения мира."),
				"admins told of the Hearth item");

			ItemEntity plain = new ItemEntity(level, column.x, level.getMinY() - 70, column.z, new ItemStack(Items.NETHERITE_SWORD));
			level.addFreshEntity(plain);
			plain.checkBelowWorld();
			helper.assertTrue(plain.isRemoved(), "control: a plain stack is discarded in the void");

			// The entity's own tick finds the line (Entity.baseTick) and goes on falling from the landing point
			ItemEntity falling = new ItemEntity(level, column.x, level.getMinY() - 70, column.z, master(helper, "windfall"));
			level.addFreshEntity(falling);
			rescued.add(falling);
			falling.tick();
			helper.assertTrue(!falling.isRemoved() && falling.getX() == expected.x && falling.getZ() == expected.z
				&& falling.getY() <= expected.y && falling.getY() > expected.y - 1, "rescued in its tick to " + expected + ": " + falling.position());
		} finally {
			rescued.forEach(Entity::discard);
			rescued.clear();
			server.setRespawnData(respawn);
		}

		// The nether's void: the item is moved across dimensions as a portal moves it, a new entity in the respawn chunk,
		// found by its UUID once that chunk's entities are loaded and ticking (kept loaded for the time of the test)
		ChunkPos spawnChunk = ChunkPos.containing(spawn);
		boolean wasForced = home.getForceLoadedChunks().contains(spawnChunk.pack());
		home.setChunkForced(spawnChunk.x(), spawnChunk.z(), true);
		BooleanSupplier ready = () -> home.areEntitiesLoaded(spawnChunk.pack()) && home.isPositionEntityTicking(spawn);
		whenReady(helper, ready, 80, () -> {
			try {
				ServerLevel nether = server.getLevel(Level.NETHER);
				ItemEntity lost = new ItemEntity(nether, 0.5, nether.getMinY() - 70, 0.5, master(helper, "night_hag"));
				Protection.protect(lost);
				lost.checkBelowWorld();
				Vec3 expected = landing(home, spawn);
				Entity arrived = home.getEntity(lost.getUUID());
				if (arrived != null) rescued.add(arrived);
				helper.assertTrue(lost.isRemoved() && arrived instanceof ItemEntity moved && moved.position().equals(expected)
					&& moved.getItem().is(VeldarItems.NIGHT_HAG) && moved.isPermanentlyInvulnerable(),
					"rescued from the nether to " + expected + ": " + (arrived == null ? null : arrived.position()) + ", chunk ready " + ready.getAsBoolean());
			} finally {
				rescued.forEach(Entity::discard);
				if (!wasForced) home.setChunkForced(spawnChunk.x(), spawnChunk.z(), false);
			}
			helper.succeed();
		});
	}

	/**
	 * Where a rescued stack must land: the column's top motion-blocking block (leaves left out), found from the blocks
	 * themselves (reading them loads the chunk), then the free block above it, then one more.
	 */
	private static Vec3 landing(ServerLevel level, BlockPos at) {
		BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos(at.getX(), level.getMaxY(), at.getZ());
		while (pos.getY() > level.getMinY() && !Heightmap.Types.MOTION_BLOCKING_NO_LEAVES.isOpaque().test(level.getBlockState(pos))) {
			pos.move(Direction.DOWN);
		}
		return new Vec3(at.getX() + 0.5, pos.getY() + 2, at.getZ() + 0.5);
	}

	// Runs then on the first tick the condition holds, or after the given ticks anyway (its assertions tell what failed)
	private static void whenReady(GameTestHelper helper, BooleanSupplier ready, int ticksLeft, Runnable then) {
		if (ticksLeft <= 0 || ready.getAsBoolean()) {
			then.run();
			return;
		}
		helper.runAfterDelay(1, () -> whenReady(helper, ready, ticksLeft - 1, then));
	}

	// The give overflow drop (Delivery) is a protected item entity like any other
	@GameTest
	public void giveDropIsProtected(GameTestHelper helper) {
		MinecraftServer server = helper.getLevel().getServer();
		TestUtil.Connected a = TestUtil.connect(helper);
		List<ItemEntity> drops = new ArrayList<>();
		try {
			TestUtil.withMasters(helper, () -> {
				ServerPlayer target = a.player();
				Inventory inventory = target.getInventory();
				for (int i = 0; i < Inventory.INVENTORY_SIZE; i++) inventory.setItem(i, new ItemStack(Items.DIRT, 64));
				TestUtil.registry(helper).restore(TestUtil.id("great_serpent"), null);
				TestUtil.Reply reply = TestUtil.command(server, server.createCommandSourceStack(), "veldar give Полоз " + target.getPlainTextName());
				helper.assertTrue(reply.succeeded(), "give: " + reply);
				drops.addAll(TestUtil.itemsNear(helper, new BlockPos(2, 1, 2), 4).stream().filter(e -> e.getItem().is(VeldarItems.GREAT_SERPENT)).toList());
				helper.assertValueEqual(drops.size(), 1, Component.literal("the master at the feet"));
				ItemEntity drop = drops.getFirst();
				helper.assertTrue(drop.isPermanentlyInvulnerable() && drop.getAge() == INFINITE_AGE, "the drop is protected");
			}, "great_serpent");
		} finally {
			drops.forEach(Entity::discard);
			a.leave();
		}
		helper.succeed();
	}

	// A vanilla /give that fits shows a copy at the receiver's feet that nobody can pick up and that goes the next tick
	// (makeFakeItem): it stays an ordinary item entity, so no lasting second Hearth item lies there
	@GameTest(maxTicks = 10)
	public void vanillaGiveLeavesNoPhantom(GameTestHelper helper) {
		MinecraftServer server = helper.getLevel().getServer();
		TestUtil.Connected a = TestUtil.connect(helper);
		List<ItemEntity> shown = new ArrayList<>();
		try {
			TestUtil.Reply reply = TestUtil.command(server, server.createCommandSourceStack(), "give " + a.player().getPlainTextName() + " veldar:last_hearth");
			helper.assertTrue(reply.succeeded() && a.player().getInventory().countItem(VeldarItems.LAST_HEARTH) == 1, "give: " + reply);
			shown.addAll(TestUtil.itemsNear(helper, new BlockPos(2, 1, 2), 4).stream().filter(e -> e.getItem().is(VeldarItems.LAST_HEARTH)).toList());
			helper.assertValueEqual(shown.size(), 1, Component.literal("the copy shown at the feet"));
			helper.assertTrue(shown.getFirst().getAge() != INFINITE_AGE && !shown.getFirst().isPermanentlyInvulnerable(), "the shown copy is protected");
		} catch (Throwable t) {
			shown.forEach(Entity::discard);
			a.leave();
			throw t;
		}
		helper.runAfterDelay(2, () -> {
			try {
				helper.assertTrue(shown.getFirst().isRemoved(), "the shown copy stayed: " + shown.getFirst().position());
			} finally {
				shown.forEach(Entity::discard);
				a.leave();
			}
			helper.succeed();
		});
	}

	// A player artifact is an ordinary item: no protection at all (only the integrity rule, mergeIntegrity)
	@GameTest
	public void playerArtifactNotProtected(GameTestHelper helper) throws ReflectiveOperationException {
		ServerLevel level = helper.getLevel();
		ItemStack sword = TestUtil.framed(helper, Items.DIAMOND_SWORD, TestUtil.player());
		helper.assertTrue(Protection.isArtifact(sword) && !Protection.isProtected(sword), "an artifact, not protected");
		ItemEntity dropped = drop(helper, sword.copy(), 2.5, 1, 2.5);
		helper.assertTrue(!dropped.isPermanentlyInvulnerable() && dropped.getAge() == 0, "no item entity protection");
		dropped.hurtServer(level, level.damageSources().lava(), 10F);
		helper.assertTrue(dropped.isRemoved(), "lava burns it");
		FakePlayer p = TestUtil.fakePlayer(helper, net.minecraft.world.level.GameType.SURVIVAL);
		ShulkerBoxMenu menu = new ShulkerBoxMenu(0, p.getInventory(), new SimpleContainer(27));
		helper.assertTrue(menu.getSlot(0).mayPlace(sword), "a shulker box takes it");
		helper.assertValueEqual(new BundleContents.Mutable().tryInsert(sword.copy()), 1, Component.literal("a bundle takes it"));
		helper.assertTrue(canPlace(new SimpleContainer(5), sword) && canTake(new SimpleContainer(5), new SimpleContainer(5), sword), "hoppers move it");
		helper.succeed();
	}

	/**
	 * 0.2.14: shulker box slots take every master (also a master id on a vanilla item) and refuse only the Hearth item;
	 * bundles still take no protected stack (the master and Hearth items by the mixin, a master id on a vanilla item
	 * too), plain netherite gear goes in. A refused click sounds the REFUSE cue to the player, at most once per 20 ticks
	 * (a refusal half a window later tells nothing): bundle, then the Hearth item in a shulker slot. Outside a click
	 * nobody is told: the clicker is put back once the click is over.
	 */
	@GameTest(maxTicks = 80)
	public void shulkerSlotAndBundle(GameTestHelper helper) {
		TestUtil.Connected a = TestUtil.connect(helper);
		ServerPlayer player = a.player();
		ShulkerBoxMenu menu = new ShulkerBoxMenu(1, player.getInventory(), new SimpleContainer(27));
		try {
			ItemStack plain = new ItemStack(Items.NETHERITE_SWORD);
			for (ItemStack probe : protectedProbes(helper)) {
				String what = TestUtil.describe(probe);
				helper.assertTrue(menu.getSlot(0).mayPlace(probe) != probe.is(VeldarItems.LAST_HEARTH), "a shulker slot and " + what);
				helper.assertValueEqual(new BundleContents.Mutable().tryInsert(probe.copy()), 0, Component.literal("bundle insert of " + what));
				Slot holding = new Slot(new SimpleContainer(1), 0, 0, 0);
				holding.set(probe.copy());
				helper.assertValueEqual(new BundleContents.Mutable().tryTransfer(holding, player), 0, Component.literal("bundle transfer of " + what));
				helper.assertTrue(holding.hasItem(), "the slot keeps " + what);
			}
			helper.assertTrue(menu.getSlot(0).mayPlace(plain), "control: a shulker slot takes a plain sword");
			helper.assertValueEqual(new BundleContents.Mutable().tryInsert(plain.copy()), 1, Component.literal("control: bundle insert"));
			Slot holding = new Slot(new SimpleContainer(1), 0, 0, 0);
			holding.set(plain.copy());
			helper.assertValueEqual(new BundleContents.Mutable().tryTransfer(holding, player), 1, Component.literal("control: bundle transfer"));
			helper.assertValueEqual(VeldarAttachments.runtime(player).noticesSent(), 0, Component.literal("no notice outside a click"));
			a.sent();

			// The cursor master clicked onto an empty shulker slot: it goes in, nobody is told
			ItemStack serpent = master(helper, "great_serpent");
			menu.setCarried(serpent);
			menu.clicked(0, 0, ContainerInput.PICKUP, player);
			helper.assertTrue(menu.getSlot(0).getItem().is(VeldarItems.GREAT_SERPENT) && menu.getCarried().isEmpty(), "the master did not go into the slot");
			// Shift-click from the player's inventory (menu slot 27 is inventory slot 9) moves a master id on a vanilla sword too
			player.getInventory().setItem(9, onVanilla(Items.NETHERITE_SWORD, "dry_wind"));
			menu.clicked(27, 0, ContainerInput.QUICK_MOVE, player);
			helper.assertTrue(player.getInventory().getItem(9).isEmpty() && menu.slots.subList(0, 27).stream().filter(Slot::hasItem).count() == 2,
				"shift-click left a master id on a vanilla sword");
			helper.assertTrue(VeldarAttachments.runtime(player).noticesSent() == 0, "a notice for a master in a shulker box");
			helper.assertValueEqual(CueLog.heard(player), List.of(), Component.literal("no refusal sound for a master"));
			helper.assertTrue(ProtectionNotice.CLICKER.get() == null, "the clicker kept after the click: " + ProtectionNotice.CLICKER.get());
			// And out again: the cursor takes the master from the slot
			menu.clicked(0, 0, ContainerInput.PICKUP, player);
			helper.assertTrue(menu.getCarried().is(VeldarItems.GREAT_SERPENT) && !menu.getSlot(0).hasItem(), "the master did not come out");
			menu.setCarried(ItemStack.EMPTY);
			// The Hearth item clicked onto a shulker slot: refused, one notice; a second click at once tells nothing
			menu.setCarried(new ItemStack(VeldarItems.LAST_HEARTH));
			menu.clicked(0, 0, ContainerInput.PICKUP, player);
			menu.clicked(0, 0, ContainerInput.PICKUP, player);
			helper.assertTrue(!menu.getSlot(0).hasItem() && menu.getCarried().is(VeldarItems.LAST_HEARTH), "the Hearth item stays on the cursor");
			helper.assertTrue(VeldarAttachments.runtime(player).noticesSent() == 1
				&& VeldarAttachments.runtime(player).lastNotice() == ProtectionNotice.Kind.CONTAINER, "one notice in the window");
			helper.assertValueEqual(overlays(a.sent()), List.of(), Component.literal("no line on the action bar"));
			helper.assertValueEqual(CueLog.heard(player), List.of(Cue.REFUSE), Component.literal("the refusal sounds once"));
			menu.setCarried(ItemStack.EMPTY);
		} catch (Throwable t) {
			a.leave();
			throw t;
		}

		int half = ProtectionNotice.THROTTLE / 2;
		helper.runAfterDelay(half, () -> {
			try {
				// Half a window after the notice: refused again, nothing told
				menu.setCarried(new ItemStack(VeldarItems.LAST_HEARTH));
				menu.clicked(0, 0, ContainerInput.PICKUP, player);
				helper.assertTrue(!menu.getSlot(0).hasItem() && VeldarAttachments.runtime(player).noticesSent() == 1,
					"a notice within the window: " + VeldarAttachments.runtime(player).noticesSent());
				helper.assertValueEqual(overlays(a.sent()), List.of(), Component.literal("the action bar within the window"));
				helper.assertValueEqual(CueLog.heard(player), List.of(), Component.literal("and no sound within the window"));
				menu.setCarried(ItemStack.EMPTY);
			} catch (Throwable t) {
				a.leave();
				throw t;
			}
			helper.runAfterDelay(ProtectionNotice.THROTTLE + 1 - half, () -> {
				try {
					// The window is over: a refusal outside a click still tells nobody
					helper.assertTrue(ProtectionNotice.CLICKER.get() == null, "a clicker outside a click: " + ProtectionNotice.CLICKER.get());
					helper.assertFalse(menu.getSlot(0).mayPlace(new ItemStack(VeldarItems.LAST_HEARTH)), "a shulker slot takes the Hearth item");
					helper.assertValueEqual(VeldarAttachments.runtime(player).noticesSent(), 1, Component.literal("notices outside a click"));
					// The cursor master clicked onto a bundle in the inventory (menu slot 28 is inventory slot 10)
					player.getInventory().setItem(10, new ItemStack(Items.BUNDLE));
					menu.setCarried(master(helper, "night_hag"));
					menu.clicked(28, 0, ContainerInput.PICKUP, player);
					ItemStack bundle = player.getInventory().getItem(10);
					helper.assertTrue(bundle.getOrDefault(net.minecraft.core.component.DataComponents.BUNDLE_CONTENTS, BundleContents.EMPTY).isEmpty()
						&& menu.getCarried().is(VeldarItems.NIGHT_HAG), "the bundle took the master");
					helper.assertValueEqual(CueLog.heard(player), List.of(Cue.REFUSE), Component.literal("the bundle refusal sounds"));
					menu.setCarried(ItemStack.EMPTY);
				} catch (Throwable t) {
					a.leave();
					throw t;
				}
				helper.runAfterDelay(ProtectionNotice.THROTTLE + 1, () -> {
					try {
						menu.setCarried(new ItemStack(VeldarItems.LAST_HEARTH));
						menu.clicked(0, 0, ContainerInput.PICKUP, player);
						helper.assertFalse(menu.getSlot(0).hasItem(), "the shulker slot took the Hearth item");
						helper.assertValueEqual(CueLog.heard(player), List.of(Cue.REFUSE), Component.literal("the Hearth refusal sounds"));
						helper.assertValueEqual(VeldarAttachments.runtime(player).noticesSent(), 3, Component.literal("one notice per window"));
					} finally {
						menu.setCarried(ItemStack.EMPTY);
						a.leave();
					}
					helper.succeed();
				});
			});
		});
	}

	// 0.2.14: a hopper and a hopper minecart pick up a master like any item; the Hearth item is left lying
	@GameTest(maxTicks = 60)
	public void hopperPicksUpMasters(GameTestHelper helper) {
		helper.setBlock(2, 1, 2, Blocks.HOPPER);
		helper.setBlock(5, 0, 2, Blocks.STONE);
		helper.setBlock(5, 1, 2, Blocks.RAIL);
		HopperBlockEntity hopper = blockEntity(helper, 2, 1, 2);
		MinecartHopper cart = helper.spawn(EntityTypes.HOPPER_MINECART, new Vec3(5.5, 1.0, 2.5));
		ItemEntity onHopper = floating(helper, master(helper, "dry_wind"), suckCenter(hopper));
		ItemEntity plainOnHopper = floating(helper, new ItemStack(Items.NETHERITE_SWORD), suckCenter(hopper));
		ItemEntity onCart = floating(helper, onVanilla(Items.NETHERITE_PICKAXE, "great_serpent"), suckCenter(cart));
		ItemEntity plainOnCart = floating(helper, new ItemStack(Items.NETHERITE_PICKAXE), suckCenter(cart));
		ItemEntity hearthOnCart = floating(helper, new ItemStack(VeldarItems.LAST_HEARTH), suckCenter(cart));
		helper.runAfterDelay(40, () -> {
			try {
				helper.assertTrue(contains(hopper, Items.NETHERITE_SWORD) && plainOnHopper.isRemoved(), "control: the hopper took the plain sword");
				helper.assertTrue(contains(cart, Items.NETHERITE_PICKAXE) && plainOnCart.isRemoved(), "control: the minecart took the plain pickaxe");
				helper.assertTrue(onHopper.isRemoved() && contains(hopper, VeldarItems.DRY_WIND), "the hopper left the master lying");
				helper.assertTrue(onCart.isRemoved() && count(cart, Items.NETHERITE_PICKAXE) == 2, "the minecart left a master id on a pickaxe lying");
				helper.assertTrue(hearthOnCart.isAlive() && !contains(cart, VeldarItems.LAST_HEARTH), "the minecart took the Hearth item");
			} finally {
				for (Entity e : List.of(onHopper, plainOnHopper, onCart, plainOnCart, hearthOnCart)) e.discard();
				cart.clearContent();
				cart.discard();
				clearArea(helper);
			}
			helper.succeed();
		});
	}

	@GameTest(maxTicks = 60)
	public void hopperPullsFromChest(GameTestHelper helper) {
		helper.setBlock(2, 1, 2, Blocks.HOPPER);
		helper.setBlock(2, 2, 2, Blocks.CHEST);
		Container chest = blockEntity(helper, 2, 2, 2);
		HopperBlockEntity hopper = blockEntity(helper, 2, 1, 2);
		chest.setItem(0, master(helper, "great_serpent"));
		chest.setItem(1, new ItemStack(Items.NETHERITE_PICKAXE));
		helper.runAfterDelay(40, () -> {
			try {
				helper.assertTrue(contains(hopper, Items.NETHERITE_PICKAXE) && chest.getItem(1).isEmpty(), "control: the plain pickaxe was pulled");
				helper.assertTrue(chest.getItem(0).isEmpty() && contains(hopper, VeldarItems.GREAT_SERPENT), "the master was not pulled");
			} finally {
				clearArea(helper);
			}
			helper.succeed();
		});
	}

	@GameTest(maxTicks = 60)
	public void hopperPushesOut(GameTestHelper helper) {
		helper.setBlock(2, 1, 2, Blocks.CHEST);
		helper.setBlock(2, 2, 2, Blocks.HOPPER);
		Container chest = blockEntity(helper, 2, 1, 2);
		HopperBlockEntity hopper = blockEntity(helper, 2, 2, 2);
		hopper.setItem(0, master(helper, "earth_rumble"));
		hopper.setItem(1, new ItemStack(Items.NETHERITE_SHOVEL));
		helper.runAfterDelay(40, () -> {
			try {
				helper.assertTrue(contains(chest, Items.NETHERITE_SHOVEL), "control: the plain shovel was pushed");
				helper.assertTrue(hopper.getItem(0).isEmpty() && contains(chest, VeldarItems.EARTH_RUMBLE), "the master was not pushed");
			} finally {
				clearArea(helper);
			}
			helper.succeed();
		});
	}

	// A placed shulker box refuses only shulker boxes by itself (canPlaceItemThroughFace); masters go in, the Hearth item does not
	@GameTest(maxTicks = 60)
	public void hopperIntoShulker(GameTestHelper helper) {
		helper.setBlock(2, 1, 2, Blocks.SHULKER_BOX);
		helper.setBlock(2, 2, 2, Blocks.HOPPER);
		Container shulker = blockEntity(helper, 2, 1, 2);
		HopperBlockEntity hopper = blockEntity(helper, 2, 2, 2);
		hopper.setItem(0, master(helper, "iron_heart"));
		hopper.setItem(1, onVanilla(Items.NETHERITE_SWORD, "dry_wind"));
		hopper.setItem(2, new ItemStack(Items.NETHERITE_SWORD));
		hopper.setItem(3, new ItemStack(VeldarItems.LAST_HEARTH));
		helper.runAfterDelay(40, () -> {
			try {
				helper.assertTrue(count(shulker, Items.NETHERITE_SWORD) == 2 && hopper.getItem(2).isEmpty(), "control: the plain sword went in");
				helper.assertTrue(contains(shulker, VeldarItems.IRON_HEART) && hopper.getItem(0).isEmpty(), "a master did not go in");
				helper.assertTrue(hopper.getItem(1).isEmpty() && count(shulker, Items.NETHERITE_SWORD) == 2, "a master id on a sword did not go in");
				helper.assertTrue(hopper.getItem(3).is(VeldarItems.LAST_HEARTH) && !contains(shulker, VeldarItems.LAST_HEARTH), "the Hearth item went in");
			} finally {
				clearArea(helper);
			}
			helper.succeed();
		});
	}

	// A dropper in front of a container moves the master as it moves the plain stack, and keeps the Hearth item
	@GameTest(maxTicks = 40)
	public void dropperMoves(GameTestHelper helper) {
		for (int z : new int[] {2, 5, 7}) {
			helper.setBlock(new BlockPos(1, 1, z), Blocks.DROPPER.defaultBlockState().setValue(DispenserBlock.FACING, Direction.EAST));
			helper.setBlock(2, 1, z, Blocks.CHEST);
		}
		Container masterDropper = blockEntity(helper, 1, 1, 2);
		Container plainDropper = blockEntity(helper, 1, 1, 5);
		masterDropper.setItem(4, master(helper, "storm_petrel"));
		plainDropper.setItem(4, new ItemStack(Items.NETHERITE_LEGGINGS));
		Container hearthDropper = blockEntity(helper, 1, 1, 7);
		hearthDropper.setItem(4, new ItemStack(VeldarItems.LAST_HEARTH));
		helper.setBlock(0, 1, 2, Blocks.REDSTONE_BLOCK);
		helper.setBlock(0, 1, 5, Blocks.REDSTONE_BLOCK);
		helper.setBlock(0, 1, 7, Blocks.REDSTONE_BLOCK);
		helper.runAfterDelay(20, () -> {
			try {
				helper.assertTrue(contains(blockEntity(helper, 2, 1, 5), Items.NETHERITE_LEGGINGS) && plainDropper.isEmpty(), "control: the dropper moved");
				helper.assertTrue(masterDropper.isEmpty() && contains(blockEntity(helper, 2, 1, 2), VeldarItems.STORM_PETREL),
					"the dropper did not move the master");
				helper.assertTrue(hearthDropper.getItem(4).is(VeldarItems.LAST_HEARTH) && ((Container) blockEntity(helper, 2, 1, 7)).isEmpty(),
					"the dropper moved the Hearth item");
			} finally {
				clearArea(helper);
			}
			helper.succeed();
		});
	}

	// The hopper statics one by one: insert and take each stand on their own hook; a pickup (addItem) is refused by its own
	// hook and again by the insert hook, since vanilla addItem places the stack through canPlaceItemInContainer as well.
	// Since 0.2.14 only the Hearth item is refused; every other protected kind moves
	@GameTest
	public void hopperRulesEachPath(GameTestHelper helper) throws ReflectiveOperationException {
		ServerLevel level = helper.getLevel();
		for (ItemStack probe : protectedProbes(helper)) {
			String what = TestUtil.describe(probe);
			boolean moves = !probe.is(VeldarItems.LAST_HEARTH);
			helper.assertTrue(canPlace(new SimpleContainer(5), probe) == moves, "canPlaceItemInContainer for " + what);
			helper.assertTrue(canTake(new SimpleContainer(5), new SimpleContainer(5), probe) == moves, "canTakeItemFromContainer for " + what);
			SimpleContainer into = new SimpleContainer(5);
			ItemEntity item = new ItemEntity(level, 0, 0, 0, probe.copy());
			helper.assertTrue(HopperBlockEntity.addItem(into, item) == moves, "addItem for " + what);
			helper.assertTrue(into.isEmpty() != moves && item.getItem().isEmpty() == moves, "the stack of " + what + (moves ? " stayed on the entity" : " left the entity"));
		}
		ItemStack plain = new ItemStack(Items.NETHERITE_HELMET);
		helper.assertTrue(canPlace(new SimpleContainer(5), plain) && canTake(new SimpleContainer(5), new SimpleContainer(5), plain), "control: plain");
		SimpleContainer into = new SimpleContainer(5);
		helper.assertTrue(HopperBlockEntity.addItem(into, new ItemEntity(level, 0, 0, 0, plain.copy())) && !into.isEmpty(), "control: pickup");
		helper.succeed();
	}

	/**
	 * No recipe of any type takes a protected stack: every ingredient of every recipe the server has (shaped, shapeless,
	 * transmute, dye, imbue, special, smithing, stonecutting, cooking, brewing; tags such as #minecraft:swords resolved)
	 * refuses each protected kind, the master items are in no ingredient by item at all, and each shaped, shapeless,
	 * smithing and single-input recipe that matches with plain stacks stops matching once any one of them carries a
	 * master id. The crafting grids also fail for special recipes, the crafter included (same lookup).
	 */
	@GameTest
	public void recipesReject(GameTestHelper helper) {
		ServerLevel level = helper.getLevel();
		RecipeManager recipes = level.getServer().getRecipeManager();
		List<ItemStack> probes = protectedProbes(helper);
		List<Item> ownItems = new ArrayList<>(Masters.all().stream().map(MasterDef::item).toList());
		ownItems.add(VeldarItems.LAST_HEARTH);
		int ingredients = 0;
		int plainBowAccepted = 0;
		int plainChestplateAccepted = 0;
		int[] checked = new int[4];
		List<String> failures = new ArrayList<>();
		for (RecipeHolder<?> holder : recipes.getRecipes()) {
			Recipe<?> recipe = holder.value();
			String id = holder.id().identifier().toString();
			for (Ingredient ingredient : ingredientsOf(recipe)) {
				ingredients++;
				for (ItemStack probe : probes) {
					if (ingredient.test(probe)) failures.add(id + " takes " + probe);
				}
				for (Item item : ownItems) {
					if (ingredient.acceptsItem(item.builtInRegistryHolder())) failures.add(id + " names the item " + item);
				}
				if (ingredient.test(new ItemStack(Items.BOW))) plainBowAccepted++;
				if (ingredient.test(new ItemStack(Items.NETHERITE_CHESTPLATE))) plainChestplateAccepted++;
			}
			everyCellRefused(level, recipe, id, checked, failures);
		}
		helper.assertTrue(failures.isEmpty(), failures.size() + " recipe failures, first: " + failures.subList(0, Math.min(5, failures.size())));
		helper.assertTrue(ingredients > 2000, "ingredients scanned: " + ingredients);
		helper.assertTrue(plainBowAccepted > 0 && plainChestplateAccepted > 0, "control: plain bows and chestplates are ingredients");
		helper.assertTrue(checked[0] > 500 && checked[1] > 200 && checked[2] > 20 && checked[3] > 300,
			"recipes matched with plain stacks: shaped, shapeless, smithing, single input = " + List.of(checked[0], checked[1], checked[2], checked[3]));

		// Crafting grids around each protected kind: alone, two of them (the repair recipe), next to the plain item
		for (ItemStack probe : probes) {
			ItemStack plain = new ItemStack(probe.getItem());
			for (List<ItemStack> grid : List.of(List.of(probe), List.of(probe, probe.copy()), List.of(probe, plain))) {
				CraftingInput input = CraftingInput.of(grid.size(), 1, grid);
				recipes.getRecipeFor(RecipeType.CRAFTING, input, level)
					.ifPresent(found -> failures.add(found.id().identifier() + " crafts " + grid));
			}
		}
		helper.assertTrue(failures.isEmpty(), "grids: " + failures);
		helper.assertTrue(recipes.getRecipeFor(RecipeType.CRAFTING, CraftingInput.of(2, 1, List.of(new ItemStack(Items.NETHERITE_SWORD),
			new ItemStack(Items.NETHERITE_SWORD))), level).isPresent(), "control: two plain swords make the repair");

		// The design's rows: the dispenser from a bow, a trim on a chestplate, and the item counts of a shapeless match
		for (ItemStack bow : List.of(master(helper, "snake_tongue"), onVanilla(Items.BOW, "snake_tongue"))) {
			helper.assertTrue(recipes.getRecipeFor(RecipeType.CRAFTING, dispenserGrid(bow), level).isEmpty(), "a dispenser from " + bow);
		}
		helper.assertTrue(recipes.getRecipeFor(RecipeType.CRAFTING, dispenserGrid(new ItemStack(Items.BOW)), level).isPresent(), "control: dispenser");
		for (ItemStack chest : List.of(master(helper, "iron_heart"), onVanilla(Items.NETHERITE_CHESTPLATE, "iron_heart"))) {
			helper.assertTrue(recipes.getRecipeFor(RecipeType.SMITHING, trimInput(chest), level).isEmpty(), "a trim on " + chest);
		}
		helper.assertTrue(recipes.getRecipeFor(RecipeType.SMITHING, trimInput(new ItemStack(Items.NETHERITE_CHESTPLATE)), level).isPresent(), "control: trim");
		List<Ingredient> twoBows = List.of(Ingredient.of(Items.BOW), Ingredient.of(Items.BOW));
		helper.assertFalse(CraftingInput.of(2, 1, List.of(onVanilla(Items.BOW, "snake_tongue"), new ItemStack(Items.BOW))).stackedContents()
			.canCraft(twoBows, null), "the item counts hold a master id on a bow");
		helper.assertTrue(CraftingInput.of(2, 1, List.of(new ItemStack(Items.BOW), new ItemStack(Items.BOW))).stackedContents()
			.canCraft(twoBows, null), "control: two plain bows are counted");
		helper.succeed();
	}

	// The crafting repair, the grindstone and the anvil swallow no artifact (§9.3): the second input never holds one
	@GameTest
	public void mergeIntegrity(GameTestHelper helper) {
		ServerLevel level = helper.getLevel();
		ItemStack framedA = TestUtil.framed(helper, Items.DIAMOND_SWORD, TestUtil.player());
		ItemStack framedB = TestUtil.framed(helper, Items.DIAMOND_SWORD, TestUtil.player());
		ItemStack plain = damaged(Items.DIAMOND_SWORD);
		RepairItemRecipe repair = RepairItemRecipe.INSTANCE;
		helper.assertFalse(repair.matches(CraftingInput.of(2, 1, List.of(framedA, framedB)), level), "repair of two artifacts");
		helper.assertFalse(repair.matches(CraftingInput.of(2, 1, List.of(framedA, plain)), level), "repair of an artifact and a plain sword");
		ItemStack blank = new ItemStack(VeldarItems.DRY_WIND);
		helper.assertFalse(repair.matches(CraftingInput.of(2, 1, List.of(blank, blank.copy())), level), "repair of two blank masters");
		helper.assertTrue(repair.matches(CraftingInput.of(2, 1, List.of(plain, damaged(Items.DIAMOND_SWORD))), level), "control: two plain swords");

		// Grindstone: an artifact in slot 1 next to a sword in slot 0 gives nothing and tells it with the REFUSE cue
		TestUtil.Connected a = TestUtil.connect(helper);
		try {
			ServerPlayer clicker = a.player();
			GrindstoneMenu grind = new GrindstoneMenu(0, clicker.getInventory());
			grind.getSlot(GrindstoneMenu.INPUT_SLOT).set(damaged(Items.DIAMOND_SWORD));
			a.sent();
			grind.setCarried(framedA.copy());
			List<Cue> heardCues = new ArrayList<>();
			BiConsumer<ServerPlayer, Cue> cuesBefore = Cues.setRecorder((who, cue) -> heardCues.add(cue));
			try {
				grind.clicked(GrindstoneMenu.ADDITIONAL_SLOT, 0, ContainerInput.PICKUP, clicker);
			} finally {
				Cues.setRecorder(cuesBefore);
			}
			helper.assertTrue(grind.getSlot(GrindstoneMenu.ADDITIONAL_SLOT).hasItem() && !grind.getSlot(GrindstoneMenu.RESULT_SLOT).hasItem(),
				"grindstone with an artifact second gives no result");
			helper.assertTrue(VeldarAttachments.runtime(clicker).lastNotice() == ProtectionNotice.Kind.MERGE,
				"MERGE told: " + VeldarAttachments.runtime(clicker).lastNotice());
			helper.assertValueEqual(heardCues, List.of(Cue.REFUSE), Component.literal("the refusal is a cue"));
			helper.assertValueEqual(chats(a.sent()), List.of(), Component.literal("and no chat line"));
		} finally {
			a.leave();
		}
		FakePlayer p = TestUtil.fakePlayer(helper, net.minecraft.world.level.GameType.SURVIVAL);
		// An enchanted artifact alone in slot 1 is one input: ground like any (the enchantments go, the instance stays)
		ItemStack enchanted = framedA.copy();
		enchanted.enchant(TestUtil.regs(helper).lookupOrThrow(Registries.ENCHANTMENT).getOrThrow(Enchantments.SHARPNESS), 1);
		GrindstoneMenu alone = new GrindstoneMenu(3, p.getInventory());
		alone.setCarried(enchanted);
		alone.clicked(GrindstoneMenu.ADDITIONAL_SLOT, 0, ContainerInput.PICKUP, p);
		ItemStack ground = alone.getSlot(GrindstoneMenu.RESULT_SLOT).getItem();
		helper.assertTrue(!ground.isEmpty() && Artifacts.data(ground).instance().equals(Artifacts.data(framedA).instance())
			&& ground.getEnchantments().isEmpty(), "an artifact alone in the second slot is ground: " + ground);
		helper.assertValueEqual(VeldarAttachments.runtime(p).noticesSent(), 0, Component.literal("notices for an artifact alone"));
		GrindstoneMenu first = new GrindstoneMenu(1, p.getInventory());
		first.getSlot(GrindstoneMenu.INPUT_SLOT).set(framedA.copy());
		first.getSlot(GrindstoneMenu.ADDITIONAL_SLOT).set(damaged(Items.DIAMOND_SWORD));
		ItemStack kept = first.getSlot(GrindstoneMenu.RESULT_SLOT).getItem();
		helper.assertTrue(!kept.isEmpty() && Artifacts.data(kept).instance().equals(Artifacts.data(framedA).instance()), "artifact first: kept " + kept);
		GrindstoneMenu plainPair = new GrindstoneMenu(2, p.getInventory());
		plainPair.getSlot(GrindstoneMenu.INPUT_SLOT).set(damaged(Items.DIAMOND_SWORD));
		plainPair.getSlot(GrindstoneMenu.ADDITIONAL_SLOT).set(damaged(Items.DIAMOND_SWORD));
		helper.assertTrue(plainPair.getSlot(GrindstoneMenu.RESULT_SLOT).hasItem(), "control: two plain swords merge");

		// Anvil: the same, with a second player (one notice per window and player)
		FakePlayer q = TestUtil.fakePlayer(helper, net.minecraft.world.level.GameType.SURVIVAL);
		AnvilMenu anvil = new AnvilMenu(0, q.getInventory());
		anvil.getSlot(AnvilMenu.INPUT_SLOT).set(damaged(Items.DIAMOND_SWORD));
		anvil.setCarried(framedB.copy());
		anvil.clicked(AnvilMenu.ADDITIONAL_SLOT, 0, ContainerInput.PICKUP, q);
		helper.assertTrue(anvil.getSlot(AnvilMenu.ADDITIONAL_SLOT).hasItem() && !anvil.getSlot(AnvilMenu.RESULT_SLOT).hasItem() && anvil.getCost() == 0,
			"anvil with an artifact second gives no result");
		helper.assertTrue(VeldarAttachments.runtime(q).lastNotice() == ProtectionNotice.Kind.MERGE, "MERGE told at the anvil");
		AnvilMenu artifactFirst = new AnvilMenu(1, q.getInventory());
		artifactFirst.getSlot(AnvilMenu.INPUT_SLOT).set(damagedCopy(framedB));
		artifactFirst.getSlot(AnvilMenu.ADDITIONAL_SLOT).set(damaged(Items.DIAMOND_SWORD));
		ItemStack repaired = artifactFirst.getSlot(AnvilMenu.RESULT_SLOT).getItem();
		helper.assertTrue(!repaired.isEmpty() && Artifacts.data(repaired).instance().equals(Artifacts.data(framedB).instance()), "anvil keeps the first");
		AnvilMenu plainAnvil = new AnvilMenu(2, q.getInventory());
		plainAnvil.getSlot(AnvilMenu.INPUT_SLOT).set(damaged(Items.DIAMOND_SWORD));
		plainAnvil.getSlot(AnvilMenu.ADDITIONAL_SLOT).set(damaged(Items.DIAMOND_SWORD));
		helper.assertTrue(plainAnvil.getSlot(AnvilMenu.RESULT_SLOT).hasItem(), "control: the anvil repairs two plain swords");
		helper.succeed();
	}

	// The master bow is no fuel; a master id on a vanilla bow keeps the bow's COOKING_FUEL but never burns
	@GameTest(maxTicks = 20)
	public void furnaceRefusesMasterBow(GameTestHelper helper) {
		helper.setBlock(1, 1, 1, Blocks.FURNACE);
		helper.setBlock(3, 1, 1, Blocks.FURNACE);
		AbstractFurnaceBlockEntity furnace = blockEntity(helper, 1, 1, 1);
		AbstractFurnaceBlockEntity control = blockEntity(helper, 3, 1, 1);
		helper.assertFalse(furnace.canPlaceItem(1, master(helper, "snake_tongue")), "the fuel slot takes the master bow");
		helper.assertTrue(furnace.canPlaceItem(1, new ItemStack(Items.BOW)), "control: a plain bow is fuel");
		furnace.setItem(0, new ItemStack(Items.RAW_IRON));
		furnace.setItem(1, onVanilla(Items.BOW, "snake_tongue"));
		control.setItem(0, new ItemStack(Items.RAW_IRON));
		control.setItem(1, new ItemStack(Items.BOW));
		helper.runAfterDelay(5, () -> {
			try {
				helper.assertTrue(furnace.getItem(1).is(Items.BOW) && Protection.isProtected(furnace.getItem(1)), "the master id on a bow burned as fuel");
				helper.assertTrue(control.getItem(1).isEmpty(), "control: the plain bow burned");
			} finally {
				clearArea(helper);
			}
			helper.succeed();
		});
	}

	// A master in the anvil: a rename, a repair with it second: no result, no cost, the MODIFY notice
	@GameTest
	public void anvilNoResult(GameTestHelper helper) {
		FakePlayer p = TestUtil.fakePlayer(helper, net.minecraft.world.level.GameType.SURVIVAL);
		AnvilMenu menu = new AnvilMenu(0, p.getInventory());
		menu.setItemName("Имя");
		menu.setCarried(master(helper, "great_serpent"));
		menu.clicked(AnvilMenu.INPUT_SLOT, 0, ContainerInput.PICKUP, p);
		helper.assertTrue(menu.getSlot(AnvilMenu.INPUT_SLOT).hasItem() && !menu.getSlot(AnvilMenu.RESULT_SLOT).hasItem() && menu.getCost() == 0,
			"a renamed master");
		helper.assertTrue(VeldarAttachments.runtime(p).lastNotice() == ProtectionNotice.Kind.MODIFY, "MODIFY told");
		AnvilMenu second = new AnvilMenu(1, p.getInventory());
		second.getSlot(AnvilMenu.INPUT_SLOT).set(damaged(Items.NETHERITE_SWORD));
		second.getSlot(AnvilMenu.ADDITIONAL_SLOT).set(onVanilla(Items.NETHERITE_SWORD, "dry_wind"));
		helper.assertTrue(!second.getSlot(AnvilMenu.RESULT_SLOT).hasItem() && second.getCost() == 0, "a master id second repairs a sword");
		AnvilMenu hearth = new AnvilMenu(2, p.getInventory());
		hearth.getSlot(AnvilMenu.INPUT_SLOT).set(new ItemStack(VeldarItems.LAST_HEARTH));
		hearth.setItemName("Очаг");
		helper.assertFalse(hearth.getSlot(AnvilMenu.RESULT_SLOT).hasItem(), "a renamed Hearth item");
		AnvilMenu control = new AnvilMenu(3, p.getInventory());
		control.getSlot(AnvilMenu.INPUT_SLOT).set(new ItemStack(Items.NETHERITE_PICKAXE));
		control.setItemName("Имя");
		helper.assertTrue(control.getSlot(AnvilMenu.RESULT_SLOT).hasItem() && control.getCost() > 0, "control: a plain pickaxe is renamed");

		// The usual way: the stack is in first (no result yet, nothing to tell), the name comes as a packet outside any
		// click. The player is told in the chat, and the refused result never reaches the client, not even for a moment.
		for (ItemStack probe : List.of(master(helper, "great_serpent"), new ItemStack(VeldarItems.LAST_HEARTH))) {
			String what = TestUtil.describe(probe);
			TestUtil.Connected a = TestUtil.connect(helper);
			try {
				ServerPlayer player = a.player();
				player.openMenu(new SimpleMenuProvider((id, inventory, who) -> new AnvilMenu(id, inventory), Component.empty()));
				AnvilMenu open = (AnvilMenu) player.containerMenu;
				open.getSlot(AnvilMenu.INPUT_SLOT).set(probe);
				a.sent();
				player.connection.handleRenameItem(new ServerboundRenameItemPacket("Змей"));
				List<Object> sent = a.sent();
				helper.assertTrue(!open.getSlot(AnvilMenu.RESULT_SLOT).hasItem() && open.getCost() == 0, "renamed by the packet: " + what);
				helper.assertValueEqual(chats(sent), List.of(), Component.literal("no chat line for " + what));
				helper.assertValueEqual(CueLog.heard(player), List.of(Cue.REFUSE), Component.literal("the refusal sounds for " + what));
				helper.assertTrue(TestUtil.Connected.only(sent, ClientboundContainerSetSlotPacket.class).stream()
					.noneMatch(packet -> packet.getSlot() == AnvilMenu.RESULT_SLOT && !packet.getItem().isEmpty()), "the client was sent the result for " + what);
				helper.assertTrue(ProtectionNotice.CLICKER.get() == null, "the renamer kept after the packet");
				player.closeContainer();
			} finally {
				a.leave();
			}
		}
		helper.succeed();
	}

	// A master alone in the grindstone keeps its enchantments: no result, the MODIFY notice in the chat
	@GameTest
	public void grindstoneNoResult(GameTestHelper helper) {
		ItemStack serpent = master(helper, "great_serpent");
		helper.assertFalse(serpent.getEnchantments().isEmpty(), "the master is enchanted");
		Holder<Enchantment> enchantment = serpent.getEnchantments().keySet().iterator().next();
		TestUtil.Connected a = TestUtil.connect(helper);
		try {
			ServerPlayer clicker = a.player();
			GrindstoneMenu menu = new GrindstoneMenu(0, clicker.getInventory());
			a.sent();
			menu.setCarried(serpent);
			menu.clicked(GrindstoneMenu.INPUT_SLOT, 0, ContainerInput.PICKUP, clicker);
			helper.assertTrue(menu.getSlot(GrindstoneMenu.INPUT_SLOT).hasItem() && !menu.getSlot(GrindstoneMenu.RESULT_SLOT).hasItem(), "a master ground");
			helper.assertTrue(VeldarAttachments.runtime(clicker).lastNotice() == ProtectionNotice.Kind.MODIFY, "MODIFY told");
			List<Object> sent = a.sent();
			helper.assertValueEqual(chats(sent), List.of(), Component.literal("no chat line"));
			helper.assertValueEqual(CueLog.heard(clicker), List.of(Cue.REFUSE), Component.literal("the refusal sounds"));
			helper.assertValueEqual(overlays(sent), List.of(), Component.literal("the action bar"));
		} finally {
			a.leave();
		}
		FakePlayer p = TestUtil.fakePlayer(helper, net.minecraft.world.level.GameType.SURVIVAL);
		GrindstoneMenu second = new GrindstoneMenu(1, p.getInventory());
		second.getSlot(GrindstoneMenu.ADDITIONAL_SLOT).set(master(helper, "dry_wind"));
		helper.assertFalse(second.getSlot(GrindstoneMenu.RESULT_SLOT).hasItem(), "a master alone in the second slot");
		GrindstoneMenu control = new GrindstoneMenu(2, p.getInventory());
		ItemStack pickaxe = new ItemStack(Items.NETHERITE_PICKAXE);
		pickaxe.enchant(enchantment, 1);
		control.getSlot(GrindstoneMenu.INPUT_SLOT).set(pickaxe);
		helper.assertTrue(control.getSlot(GrindstoneMenu.RESULT_SLOT).hasItem(), "control: a plain enchanted pickaxe is ground");
		helper.succeed();
	}

	/**
	 * A51: a zombie picks up a dropped master sword (vanilla Mob.pickUpItem), is persistent from then on with a sure drop
	 * for the hand, and drops the master when killed even with doMobLoot off (vanilla would keep it on the corpse).
	 */
	@GameTest(maxTicks = 60)
	public void mobPicksUpMaster(GameTestHelper helper) {
		ServerLevel level = helper.getLevel();
		MinecraftServer server = level.getServer();
		floor(helper);
		Zombie zombie = plainMob(helper, EntityTypes.ZOMBIE, new BlockPos(2, 1, 2));
		zombie.setCanPickUpLoot(true);
		ItemStack sword = master(helper, "dry_wind");
		UUID instance = Artifacts.data(sword).instance();
		// Keep the drop in the zombie's pickup reach while the structure's entities start ticking.
		ItemEntity lying = floating(helper, sword, zombie.position().add(0.0, 0.25, 0.0));
		try {
			helper.assertFalse(zombie.isPersistenceRequired() || zombie.getDropChances().isPreserved(EquipmentSlot.MAINHAND), "a fresh zombie");
		} catch (Throwable t) {
			lying.discard();
			discardBare(zombie);
			clearArea(helper);
			throw t;
		}
		whenReady(helper, lying::isRemoved, 45, () -> {
			List<ItemEntity> drops = new ArrayList<>();
			try {
				helper.assertTrue(level.isPositionEntityTicking(zombie.blockPosition())
					&& level.isPositionEntityTicking(lying.blockPosition()), "the pickup scene is entity-ticking");
				ItemStack held = zombie.getMainHandItem();
				helper.assertTrue(lying.isRemoved() && held.is(VeldarItems.DRY_WIND) && Artifacts.data(held).instance().equals(instance),
					"the zombie picked up the master: " + held + ", zombie ticks: " + zombie.tickCount
						+ ", mob griefing: " + server.getGameRules().get(GameRules.MOB_GRIEFING));
				helper.assertTrue(zombie.isPersistenceRequired() && zombie.getDropChances().isPreserved(EquipmentSlot.MAINHAND),
					"persistent with a sure drop");
				boolean mobLoot = server.getGameRules().get(GameRules.MOB_DROPS);
				server.getGameRules().set(GameRules.MOB_DROPS, false, server);
				try {
					zombie.hurtServer(level, level.damageSources().genericKill(), Float.MAX_VALUE);
				} finally {
					server.getGameRules().set(GameRules.MOB_DROPS, mobLoot, server);
				}
				drops.addAll(dropsOf(helper, instance));
				helper.assertTrue(zombie.isDeadOrDying() && drops.size() == 1 && drops.getFirst().isPermanentlyInvulnerable(),
					"the master fell on death without mob loot: " + drops);
				helper.assertTrue(zombie.getMainHandItem().isEmpty(), "nothing left on the corpse");
			} finally {
				drops.forEach(Entity::discard);
				lying.discard();
				discardBare(zombie);
				clearArea(helper);
			}
			helper.succeed();
		});
	}

	/**
	 * A51 for every other way a mob carries a master: put on by a command (setItemSlot) the slot gets the sure drop and
	 * the mob persistence after its next tick (a plain helmet changes nothing); a zombie removed without dying (peaceful)
	 * drops it, one unloaded with its chunk or moved to another dimension keeps it (it is saved with the mob); a baby
	 * dolphin (vanilla drops no loot for non-monster babies) and a piglin's inventory with doMobLoot off drop it at death.
	 */
	@GameTest(maxTicks = 20)
	public void mobKeepsEveryMaster(GameTestHelper helper) {
		ServerLevel level = helper.getLevel();
		MinecraftServer server = level.getServer();
		floor(helper);
		Zombie zombie = plainMob(helper, EntityTypes.ZOMBIE, new BlockPos(1, 1, 1));
		ItemStack helmet = master(helper, "night_hag");
		zombie.setItemSlot(EquipmentSlot.HEAD, helmet);
		Dolphin dolphin = plainMob(helper, EntityTypes.DOLPHIN, new BlockPos(5, 1, 1));
		dolphin.setBaby(true);
		ItemStack star = master(helper, "lodestar");
		dolphin.setItemSlot(EquipmentSlot.MAINHAND, star);
		Piglin piglin = plainMob(helper, EntityTypes.PIGLIN, new BlockPos(5, 1, 5));
		ItemStack pickaxe = master(helper, "great_serpent");
		piglin.getInventory().addItem(pickaxe);
		Zombie unloaded = plainMob(helper, EntityTypes.ZOMBIE, new BlockPos(1, 1, 5));
		ItemStack chest = master(helper, "iron_heart");
		unloaded.setItemSlot(EquipmentSlot.CHEST, chest);
		Zombie travelled = plainMob(helper, EntityTypes.ZOMBIE, new BlockPos(3, 1, 5));
		ItemStack shovel = master(helper, "earth_rumble");
		travelled.setItemSlot(EquipmentSlot.MAINHAND, shovel);
		Zombie plainGear = plainMob(helper, EntityTypes.ZOMBIE, new BlockPos(3, 1, 1));
		plainGear.setItemSlot(EquipmentSlot.HEAD, new ItemStack(Items.IRON_HELMET));
		List<Mob> mobs = List.of(zombie, dolphin, piglin, unloaded, travelled, plainGear);
		try {
			helper.assertFalse(zombie.getDropChances().isPreserved(EquipmentSlot.HEAD) || zombie.isPersistenceRequired(), "before a tick: vanilla chances");
		} catch (Throwable t) {
			mobs.forEach(ProtectionGameTest::discardBare);
			clearArea(helper);
			throw t;
		}
		helper.runAfterDelay(2, () -> {
			List<ItemEntity> drops = new ArrayList<>();
			try {
				helper.assertTrue(zombie.isPersistenceRequired() && zombie.getDropChances().isPreserved(EquipmentSlot.HEAD), "the zombie keeps it");
				helper.assertTrue(dolphin.isPersistenceRequired() && dolphin.getDropChances().isPreserved(EquipmentSlot.MAINHAND), "the dolphin keeps it");
				helper.assertTrue(plainGear.getItemBySlot(EquipmentSlot.HEAD).is(Items.IRON_HELMET) && !plainGear.isPersistenceRequired()
					&& !plainGear.getDropChances().isPreserved(EquipmentSlot.HEAD), "control: a plain helmet made the zombie keep it");
				zombie.discard();
				drops.addAll(dropsOf(helper, Artifacts.data(helmet).instance()));
				helper.assertValueEqual(drops.size(), 1, Component.literal("the helmet of a zombie removed without dying"));

				unloaded.remove(Entity.RemovalReason.UNLOADED_TO_CHUNK);
				travelled.remove(Entity.RemovalReason.CHANGED_DIMENSION);
				List<ItemEntity> kept = new ArrayList<>(dropsOf(helper, Artifacts.data(chest).instance()));
				kept.addAll(dropsOf(helper, Artifacts.data(shovel).instance()));
				drops.addAll(kept);
				helper.assertTrue(kept.isEmpty() && Artifacts.data(chest).instance().equals(instanceIn(unloaded.getItemBySlot(EquipmentSlot.CHEST)))
					&& Artifacts.data(shovel).instance().equals(instanceIn(travelled.getMainHandItem())),
					"a zombie unloaded or moved away dropped its master: " + kept);

				helper.assertTrue(dolphin.isBaby(), "a baby dolphin");
				dolphin.hurtServer(level, level.damageSources().genericKill(), Float.MAX_VALUE);
				List<ItemEntity> fromDolphin = dropsOf(helper, Artifacts.data(star).instance());
				drops.addAll(fromDolphin);
				helper.assertTrue(dolphin.isDeadOrDying() && fromDolphin.size() == 1, "the star of a dead baby dolphin: " + fromDolphin);

				boolean mobLoot = server.getGameRules().get(GameRules.MOB_DROPS);
				server.getGameRules().set(GameRules.MOB_DROPS, false, server);
				try {
					piglin.hurtServer(level, level.damageSources().genericKill(), Float.MAX_VALUE);
				} finally {
					server.getGameRules().set(GameRules.MOB_DROPS, mobLoot, server);
				}
				List<ItemEntity> fromPiglin = dropsOf(helper, Artifacts.data(pickaxe).instance());
				drops.addAll(fromPiglin);
				helper.assertTrue(piglin.isDeadOrDying() && fromPiglin.size() == 1 && piglin.getInventory().isEmpty(),
					"the pickaxe in a dead piglin's inventory: " + fromPiglin);
			} finally {
				drops.forEach(Entity::discard);
				mobs.forEach(ProtectionGameTest::discardBare);
				clearArea(helper);
			}
			helper.succeed();
		});
	}

	/**
	 * A mob that leaves the level whole keeps its master: a parrot that sits on a player's shoulder is saved into the
	 * player with its equipment and comes back wearing it, so nothing drops (a drop would be a second copy); a bee that
	 * enters its hive is kept there without its equipment (IGNORED_BEE_TAGS), so its master drops at the hive.
	 */
	@GameTest(maxTicks = 40)
	public void mobOnShoulderAndInHive(GameTestHelper helper) {
		ServerLevel level = helper.getLevel();
		floor(helper);
		TestUtil.Connected a = TestUtil.connect(helper);
		ServerPlayer player = a.player();
		Parrot parrot = plainMob(helper, EntityTypes.PARROT, new BlockPos(2, 1, 2));
		ItemStack helmet = master(helper, "night_hag");
		UUID helmetId = Artifacts.data(helmet).instance();
		parrot.setItemSlot(EquipmentSlot.HEAD, helmet);
		Bee bee = plainMob(helper, EntityTypes.BEE, new BlockPos(5, 1, 5));
		ItemStack sword = master(helper, "dry_wind");
		bee.setItemSlot(EquipmentSlot.MAINHAND, sword);
		helper.setBlock(5, 1, 2, Blocks.BEEHIVE);
		BeehiveBlockEntity hive = blockEntity(helper, 5, 1, 2);
		List<Entity> spawned = new ArrayList<>(List.of(parrot, bee));
		Runnable cleanup = () -> {
			for (Entity entity : spawned) {
				if (entity instanceof Mob mob) {
					discardBare(mob);
				} else {
					entity.discard();
				}
			}
			a.leave();
			clearArea(helper);
		};
		try {
			hive.addOccupant(bee);
			List<ItemEntity> fromBee = dropsOf(helper, Artifacts.data(sword).instance());
			spawned.addAll(fromBee);
			helper.assertTrue(bee.isRemoved() && hive.getOccupantCount() == 1, "the bee went into the hive");
			helper.assertTrue(fromBee.size() == 1 && fromBee.getFirst().isPermanentlyInvulnerable(), "the sword of a bee in its hive: " + fromBee);

			player.setOnGround(true);
			helper.assertTrue(parrot.setEntityOnShoulder(player) && parrot.isRemoved(), "the parrot sat on the shoulder");
			helper.assertTrue(dropsOf(helper, helmetId).isEmpty(), "the helmet of a parrot on the shoulder dropped");
		} catch (Throwable t) {
			cleanup.run();
			throw t;
		}
		// The shoulder lets a parrot go 20 ticks after it sat down at the earliest (ServerPlayer.removeEntitiesOnShoulder)
		helper.runAfterDelay(25, () -> {
			try {
				Method release = ServerPlayer.class.getDeclaredMethod("removeEntitiesOnShoulder");
				release.setAccessible(true);
				release.invoke(player);
				List<Parrot> back = level.getEntitiesOfClass(Parrot.class, player.getBoundingBox().inflate(4),
					p -> helmetId.equals(instanceIn(p.getItemBySlot(EquipmentSlot.HEAD))));
				spawned.addAll(back);
				helper.assertTrue(back.size() == 1 && dropsOf(helper, helmetId).isEmpty(), "one parrot back in the helmet, nothing dropped: " + back);
			} catch (ReflectiveOperationException e) {
				throw new AssertionError(e);
			} finally {
				cleanup.run();
			}
			helper.succeed();
		});
	}

	// A master of the table as MasterItems.create builds it, outside the registry: an unissued master, protected all the same
	static ItemStack master(GameTestHelper helper, String path) {
		MasterDef def = TestUtil.def(path);
		return MasterItems.create(def, TestUtil.regs(helper), data(def.id()));
	}

	// A master id on a vanilla item: only commands make one, and owner hand can make it the genuine instance
	static ItemStack onVanilla(Item item, String path) {
		ItemStack stack = new ItemStack(item);
		stack.set(VeldarComponents.ARTIFACT, data(TestUtil.id(path)));
		return stack;
	}

	private static ArtifactData data(Identifier master) {
		return new ArtifactData(ArtifactSchema.CURRENT, UUID.randomUUID(), Optional.of(master), 2, List.of(), Optional.empty(), List.of(), 0,
			VeldarSeason.CURRENT);
	}

	// Every protected kind: the ten masters, a blank master, the Hearth item and master ids on vanilla items
	static List<ItemStack> protectedProbes(GameTestHelper helper) {
		List<ItemStack> out = new ArrayList<>();
		for (MasterDef def : Masters.all()) out.add(master(helper, def.path()));
		out.add(new ItemStack(VeldarItems.WINDFALL));
		out.add(new ItemStack(VeldarItems.LAST_HEARTH));
		out.add(onVanilla(Items.BOW, "snake_tongue"));
		out.add(onVanilla(Items.NETHERITE_CHESTPLATE, "iron_heart"));
		out.add(onVanilla(Items.NETHERITE_SWORD, "dry_wind"));
		out.add(onVanilla(Items.DIAMOND_SWORD, "dry_wind"));
		out.add(onVanilla(Items.SPYGLASS, "lodestar"));
		out.add(onVanilla(Items.STICK, "not_in_table"));
		for (ItemStack probe : out) {
			if (!Protection.isProtected(probe)) throw new AssertionError("not protected: " + TestUtil.describe(probe));
		}
		return out;
	}

	// An item entity at rest at a structure-relative point
	private static ItemEntity drop(GameTestHelper helper, ItemStack stack, double x, double y, double z) {
		Vec3 at = helper.absoluteVec(new Vec3(x, y, z));
		ItemEntity item = new ItemEntity(helper.getLevel(), at.x, at.y, at.z, stack);
		item.setDeltaMovement(Vec3.ZERO);
		helper.getLevel().addFreshEntity(item);
		return item;
	}

	// An item entity that stays where it is put (no gravity): inside a hopper's pickup area
	private static ItemEntity floating(GameTestHelper helper, ItemStack stack, Vec3 at) {
		ItemEntity item = new ItemEntity(helper.getLevel(), at.x, at.y, at.z, stack);
		item.setDeltaMovement(Vec3.ZERO);
		item.setNoGravity(true);
		item.setNoPickUpDelay();
		helper.getLevel().addFreshEntity(item);
		return item;
	}

	// The middle of the area a hopper (block or minecart) picks item entities up from, as HopperBlockEntity reads it
	private static Vec3 suckCenter(net.minecraft.world.level.block.entity.Hopper hopper) {
		AABB area = hopper.getSuckAabb().move(hopper.getLevelX() - 0.5, hopper.getLevelY() - 0.5, hopper.getLevelZ() - 0.5);
		return new Vec3(area.getCenter().x, area.minY + 0.1, area.getCenter().z);
	}

	private static <T> T blockEntity(GameTestHelper helper, int x, int y, int z) {
		BlockEntity entity = helper.getLevel().getBlockEntity(helper.absolutePos(new BlockPos(x, y, z)));
		if (entity == null) throw new AssertionError("no block entity at " + x + " " + y + " " + z);
		@SuppressWarnings("unchecked")
		T typed = (T) entity;
		return typed;
	}

	private static boolean contains(Container container, Item item) {
		return count(container, item) > 0;
	}

	private static int count(Container container, Item item) {
		int n = 0;
		for (int i = 0; i < container.getContainerSize(); i++) {
			if (container.getItem(i).is(item)) n++;
		}
		return n;
	}

	// Stone under the whole area: mobs and items stand on it
	private static void floor(GameTestHelper helper) {
		for (int x = 0; x < 8; x++) {
			for (int z = 0; z < 8; z++) helper.setBlock(x, 0, z, Blocks.STONE);
		}
	}

	// Every block of the structure back to air; containers are emptied first, so nothing they hold drops
	private static void clearArea(GameTestHelper helper) {
		for (int x = 0; x < 8; x++) {
			for (int y = 0; y < 8; y++) {
				for (int z = 0; z < 8; z++) {
					if (helper.getLevel().getBlockEntity(helper.absolutePos(new BlockPos(x, y, z))) instanceof Container container) container.clearContent();
					helper.setBlock(x, y, z, Blocks.AIR);
				}
			}
		}
	}

	// A mob of the type without random gear or goals, not persistent, not burning in daylight
	private static <T extends Mob> T plainMob(GameTestHelper helper, net.minecraft.world.entity.EntityType<T> type, BlockPos at) {
		// The test helper's own spawns are persistent: this one is not, as a mob of the world
		T mob = helper.spawnEntity(type, at).requirePersistence(false).spawn();
		mob.removeFreeWill();
		mob.setBaby(false);
		for (EquipmentSlot slot : EquipmentSlot.VALUES) mob.setItemSlot(slot, ItemStack.EMPTY);
		mob.addEffect(new MobEffectInstance(MobEffects.FIRE_RESISTANCE, 1200));
		return mob;
	}

	// Item entities in the area that carry this instance
	private static List<ItemEntity> dropsOf(GameTestHelper helper, UUID instance) {
		return TestUtil.itemsNear(helper, new BlockPos(3, 1, 3), 8).stream()
			.filter(e -> !e.isRemoved() && Artifacts.data(e.getItem()) != null && Artifacts.data(e.getItem()).instance().equals(instance)).toList();
	}

	// The instance UUID a stack carries, or null
	private static @Nullable UUID instanceIn(ItemStack stack) {
		ArtifactData data = Artifacts.data(stack);
		return data == null ? null : data.instance();
	}

	// Removes a mob with its slots and inventory emptied first, so a cleanup drops no protected stack
	private static void discardBare(Mob mob) {
		for (EquipmentSlot slot : EquipmentSlot.VALUES) mob.setItemSlot(slot, ItemStack.EMPTY);
		if (mob instanceof InventoryCarrier carrier) carrier.getInventory().clearContent();
		mob.discard();
	}

	private static ItemStack damaged(Item item) {
		ItemStack stack = new ItemStack(item);
		stack.setDamageValue(100);
		return stack;
	}

	private static ItemStack damagedCopy(ItemStack stack) {
		ItemStack copy = stack.copy();
		copy.setDamageValue(100);
		return copy;
	}

	private static List<String> overlays(List<Object> sent) {
		return TestUtil.Connected.only(sent, ClientboundSystemChatPacket.class).stream().filter(ClientboundSystemChatPacket::overlay)
			.map(packet -> packet.content().getString()).toList();
	}

	private static List<String> chats(List<Object> sent) {
		return TestUtil.Connected.only(sent, ClientboundSystemChatPacket.class).stream().filter(packet -> !packet.overlay())
			.map(packet -> packet.content().getString()).toList();
	}

	private static boolean canPlace(Container into, ItemStack stack) throws ReflectiveOperationException {
		Method method = HopperBlockEntity.class.getDeclaredMethod("canPlaceItemInContainer", Container.class, ItemStack.class, int.class, Direction.class);
		method.setAccessible(true);
		return (boolean) method.invoke(null, into, stack, 0, Direction.DOWN);
	}

	private static boolean canTake(Container into, Container from, ItemStack stack) throws ReflectiveOperationException {
		Method method = HopperBlockEntity.class.getDeclaredMethod("canTakeItemFromContainer", Container.class, Container.class, ItemStack.class,
			int.class, Direction.class);
		method.setAccessible(true);
		return (boolean) method.invoke(null, into, from, stack, 0, Direction.DOWN);
	}

	private static CraftingInput dispenserGrid(ItemStack bow) {
		ItemStack c = new ItemStack(Items.COBBLESTONE);
		return CraftingInput.of(3, 3, List.of(c, c, c, c, bow, c, c, new ItemStack(Items.REDSTONE), c));
	}

	private static SmithingRecipeInput trimInput(ItemStack base) {
		return new SmithingRecipeInput(new ItemStack(Items.BOLT_ARMOR_TRIM_SMITHING_TEMPLATE), base, new ItemStack(Items.IRON_INGOT));
	}

	/**
	 * Every Ingredient a recipe holds: the fields of the recipe and of its parts in the crafting package (patterns,
	 * potion ingredients, optional and listed ingredients), and its placement info.
	 */
	private static List<Ingredient> ingredientsOf(Recipe<?> recipe) {
		List<Ingredient> out = new ArrayList<>();
		Set<Object> seen = Collections.newSetFromMap(new IdentityHashMap<>());
		collect(recipe, out, seen, 0);
		PlacementInfo placement = recipe.placementInfo();
		if (!placement.isImpossibleToPlace()) {
			for (Ingredient ingredient : placement.ingredients()) collect(ingredient, out, seen, 0);
		}
		return out;
	}

	private static void collect(@Nullable Object value, List<Ingredient> out, Set<Object> seen, int depth) {
		if (value == null || depth > 6) return;
		if (value instanceof Ingredient ingredient) {
			if (seen.add(ingredient)) out.add(ingredient);
			return;
		}
		if (value instanceof Optional<?> optional) {
			optional.ifPresent(inner -> collect(inner, out, seen, depth + 1));
			return;
		}
		if (value instanceof Collection<?> collection) {
			for (Object inner : collection) collect(inner, out, seen, depth + 1);
			return;
		}
		if (value instanceof Enum<?> || !inCrafting(value.getClass()) || !seen.add(value)) return;
		for (Class<?> type = value.getClass(); type != null && inCrafting(type); type = type.getSuperclass()) {
			for (Field field : type.getDeclaredFields()) {
				if (Modifier.isStatic(field.getModifiers())) continue;
				try {
					field.setAccessible(true);
					collect(field.get(value), out, seen, depth + 1);
				} catch (ReflectiveOperationException e) {
					throw new AssertionError(e);
				}
			}
		}
	}

	private static boolean inCrafting(Class<?> type) {
		return type.getName().startsWith("net.minecraft.world.item.crafting.");
	}

	/**
	 * A recipe made of first items of its ingredients must match (otherwise it is skipped, uncounted); then each filled
	 * cell, carrying a master id, must make it fail. checked counts shaped, shapeless, smithing and single-input recipes.
	 */
	private static void everyCellRefused(ServerLevel level, Recipe<?> recipe, String id, int[] checked, List<String> failures) {
		if (recipe instanceof ShapedRecipe shaped) {
			List<ItemStack> cells = firstItems(shaped.getIngredients());
			if (cells == null || !shaped.matches(CraftingInput.of(shaped.getWidth(), shaped.getHeight(), cells), level)) return;
			checked[0]++;
			for (int i = 0; i < cells.size(); i++) {
				if (cells.get(i).isEmpty()) continue;
				if (shaped.matches(CraftingInput.of(shaped.getWidth(), shaped.getHeight(), protectedAt(cells, i)), level)) failures.add(id + " cell " + i);
			}
		} else if (recipe instanceof ShapelessRecipe shapeless) {
			List<ItemStack> items = firstItems(shapeless.placementInfo().ingredients().stream().map(Optional::of).toList());
			if (items == null || items.size() > 9) return;
			List<ItemStack> grid = new ArrayList<>(items);
			while (grid.size() < 9) grid.add(ItemStack.EMPTY);
			if (!shapeless.matches(CraftingInput.of(3, 3, grid), level)) return;
			checked[1]++;
			for (int i = 0; i < items.size(); i++) {
				if (shapeless.matches(CraftingInput.of(3, 3, protectedAt(grid, i)), level)) failures.add(id + " ingredient " + i);
			}
		} else if (recipe instanceof SmithingRecipe smithing) {
			List<ItemStack> parts = firstItems(List.of(smithing.templateIngredient(), Optional.of(smithing.baseIngredient()), smithing.additionIngredient()));
			if (parts == null || !smithing.matches(new SmithingRecipeInput(parts.get(0), parts.get(1), parts.get(2)), level)) return;
			checked[2]++;
			for (int i = 0; i < 3; i++) {
				if (parts.get(i).isEmpty()) continue;
				List<ItemStack> p = protectedAt(parts, i);
				if (smithing.matches(new SmithingRecipeInput(p.get(0), p.get(1), p.get(2)), level)) failures.add(id + " smithing slot " + i);
			}
		} else if (recipe instanceof SingleItemRecipe single) {
			List<ItemStack> input = firstItems(List.of(Optional.of(single.input())));
			if (input == null || !single.matches(new SingleRecipeInput(input.getFirst()), level)) return;
			checked[3]++;
			if (single.matches(new SingleRecipeInput(protectedAt(input, 0).getFirst()), level)) failures.add(id + " input");
		}
	}

	// One stack of the first item each ingredient names, EMPTY for an empty cell; null when an ingredient names none
	private static @Nullable List<ItemStack> firstItems(List<Optional<Ingredient>> ingredients) {
		List<ItemStack> out = new ArrayList<>();
		for (Optional<Ingredient> ingredient : ingredients) {
			if (ingredient.isEmpty()) {
				out.add(ItemStack.EMPTY);
				continue;
			}
			Optional<Holder<Item>> first = ingredient.get().items().findFirst();
			if (first.isEmpty()) return null;
			out.add(new ItemStack(first.get()));
		}
		return out;
	}

	// The same stacks, the one at index carrying a master id
	private static List<ItemStack> protectedAt(List<ItemStack> stacks, int index) {
		List<ItemStack> out = new ArrayList<>(stacks);
		ItemStack marked = stacks.get(index).copy();
		marked.set(VeldarComponents.ARTIFACT, data(TestUtil.id("dry_wind")));
		out.set(index, marked);
		return out;
	}
}
