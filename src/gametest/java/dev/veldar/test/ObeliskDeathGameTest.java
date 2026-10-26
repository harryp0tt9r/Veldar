package dev.veldar.test;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Container;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.SimpleMenuProvider;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.npc.villager.Villager;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.AnvilMenu;
import net.minecraft.world.inventory.BeaconMenu;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.inventory.ContainerLevelAccess;
import net.minecraft.world.inventory.CraftingMenu;
import net.minecraft.world.inventory.MerchantMenu;
import net.minecraft.world.inventory.SimpleContainerData;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.level.border.WorldBorder;
import net.minecraft.world.level.gamerules.GameRules;

import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.world.InteractionResult;

import eu.pb4.graves.GravesApi;
import eu.pb4.graves.event.PlayerGraveItemAddedEvent;
import eu.pb4.graves.grave.Grave;
import eu.pb4.graves.grave.PositionedItemStack;
import eu.pb4.graves.registry.GravesRegistry;

/**
 * The death obelisk of the module veldar-graves (0.2.7 run 1): every stack of a dead player goes into a record and a
 * real 2-high block in the same tick, wherever he dies, and nothing is ever left on the ground. A test player is opted
 * in (ObeliskTestUtil.survivor) and leaves in the same step; the obelisks he owns go with him.
 */
public class ObeliskDeathGameTest {
	private static void load(ServerPlayer p) {
		ObeliskTestUtil.load(p);
	}

	private static void assertLoaded(GameTestHelper helper, Grave grave, String what) {
		var counts = ObeliskTestUtil.counts(grave);
		helper.assertValueEqual(counts.get(Items.DIAMOND), 3, Component.literal(what + ": diamonds"));
		helper.assertValueEqual(counts.get(Items.COAL), 20, Component.literal(what + ": coal"));
		helper.assertValueEqual(counts.get(Items.IRON_HELMET), 1, Component.literal(what + ": helmet"));
		helper.assertValueEqual(counts.get(Items.SHIELD), 1, Component.literal(what + ": shield"));
		helper.assertValueEqual(counts.size(), 4, Component.literal(what + ": nothing else"));
	}

	/** The invariants of every death: the record, the real block, an emptied player, nothing on the ground. */
	private static void assertMade(GameTestHelper helper, ServerPlayer p, Grave grave, String what) {
		ServerLevel level = helper.getLevel();
		helper.assertFalse(p.isAlive(), what + ": dead");
		helper.assertTrue(ObeliskTestUtil.bare(p), what + ": nothing left on the player");
		helper.assertValueEqual(ObeliskTestUtil.onGround(helper), 0, Component.literal(what + ": items and orbs on the ground"));
		helper.assertTrue(grave.hasBlocks(level), what + ": both halves and the block entity are in place");
		BlockPos lower = grave.getLocation().blockPos();
		BlockState low = level.getBlockState(lower);
		BlockState up = level.getBlockState(lower.above());
		helper.assertTrue(low.is(GravesRegistry.GRAVE_BLOCK) && low.getValue(BlockStateProperties.DOUBLE_BLOCK_HALF) == DoubleBlockHalf.LOWER, what + ": lower half");
		helper.assertTrue(up.is(GravesRegistry.GRAVE_BLOCK) && up.getValue(BlockStateProperties.DOUBLE_BLOCK_HALF) == DoubleBlockHalf.UPPER, what + ": upper half");
		helper.assertTrue(GravesApi.getGraveAtCell(level.dimension().identifier(), lower.above()).orElse(null) == grave, what + ": the upper half finds its record");
		helper.assertTrue(grave.getOwnerId().equals(p.getUUID()), what + ": owner");
	}

	private static BlockPos at(GameTestHelper helper, int x, int y, int z) {
		return helper.absolutePos(new BlockPos(x, y, z));
	}

	/** How many of an item the player carries (Inventory slots only). */
	private static int held(ServerPlayer p, Item item) {
		int n = 0;
		for (int i = 0; i < p.getInventory().getContainerSize(); i++) {
			if (p.getInventory().getItem(i).is(item)) n += p.getInventory().getItem(i).getCount();
		}
		return n;
	}

	private static int inside(Grave grave, Item item) {
		return ObeliskTestUtil.counts(grave).getOrDefault(item, 0);
	}

	// ----- Atomic creation

	// Players whose creation is watched, and what the watcher saw: the module asks PlayerGraveItemAddedEvent for every
	// stack it captures and again for every stack it clears, so a listener sees the player's state in the middle of creation
	private static final Set<UUID> WATCHED = ConcurrentHashMap.newKeySet();
	private static final List<String> VIOLATIONS = new ArrayList<>();
	private static int clearedSightings;

	static {
		PlayerGraveItemAddedEvent.EVENT.register((player, stack) -> {
			if (WATCHED.contains(player.getUUID())) {
				// slot 0 is the first slot the clear pass empties; once it is empty the record and the block must exist
				if (player.getInventory().getItem(0).isEmpty()) {
					clearedSightings++;
					var graves = GravesApi.getGravesOf(player.getUUID());
					if (graves.isEmpty()) VIOLATIONS.add("the player was emptied before the record existed");
					else if (!graves.iterator().next().hasBlocks(player.level())) VIOLATIONS.add("the player was emptied before the block was set");
					else if (!ObeliskTestUtil.counts(graves.iterator().next()).containsKey(Items.DIAMOND)) VIOLATIONS.add("the record lacked the emptied stack");
				}
			}
			return InteractionResult.PASS;
		});
	}

	/** The record and the block exist before the player is emptied: a stop or a failure in between can lose nothing. */
	@GameTest
	public void creationIsAtomic(GameTestHelper helper) {
		TestUtil.Connected c = ObeliskTestUtil.survivor(helper, 3.5, 1, 3.5);
		try {
			ServerPlayer p = c.player();
			load(p);
			WATCHED.add(p.getUUID());
			VIOLATIONS.clear();
			clearedSightings = 0;
			ObeliskTestUtil.die(p);
			helper.assertTrue(clearedSightings > 0, "the watcher saw the clear pass");
			helper.assertTrue(VIOLATIONS.isEmpty(), "atomic creation: " + VIOLATIONS);
			assertMade(helper, p, ObeliskTestUtil.only(helper, p), "atomic");
		} finally {
			WATCHED.remove(c.player().getUUID());
			c.leave();
		}
		helper.succeed();
	}

	// ----- The smoke test of the fork gate

	/** A real player with armor, offhand, a master item and XP dies: all of it is in the record, nothing is on the ground. */
	@GameTest
	public void deathSmoke(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			TestUtil.Connected c = ObeliskTestUtil.survivor(helper, 3.5, 1, 3.5);
			try {
				ServerPlayer p = c.player();
				ItemStack master = TestUtil.master(helper, "iron_heart", p.nameAndId());
				load(p);
				p.getInventory().setItem(4, master.copy());
				p.experienceLevel = 10;
				ObeliskTestUtil.die(p);
				Grave grave = ObeliskTestUtil.only(helper, p);
				assertMade(helper, p, grave, "smoke");
				helper.assertValueEqual(grave.getXp(), 70, Component.literal("XP inside: min(10 x 7, 100)"));
				helper.assertValueEqual(p.experienceLevel, 0, Component.literal("the dead player's level"));
				boolean masterInside = false;
				for (PositionedItemStack entry : grave.getItems()) {
					if (!entry.isEmpty() && ItemStack.isSameItemSameComponents(entry.stack(), master)) masterInside = true;
				}
				helper.assertTrue(masterInside, "the master stack is in the record");
				helper.assertValueEqual(grave.getItems().stream().filter(e -> !e.isEmpty()).count(), 5L, Component.literal("five stacks: four plus the master"));
				// The slots the stacks came from are kept (the owner's restore uses them)
				for (PositionedItemStack entry : grave.getItems()) {
					if (entry.stack().is(Items.IRON_HELMET)) helper.assertValueEqual(entry.slot(), Inventory.INVENTORY_SIZE + 3, Component.literal("helmet slot"));
					if (entry.stack().is(Items.SHIELD)) helper.assertValueEqual(entry.slot(), Inventory.SLOT_OFFHAND, Component.literal("offhand slot"));
					if (entry.stack().is(Items.DIAMOND)) helper.assertValueEqual(entry.slot(), 0, Component.literal("hotbar slot"));
				}
			} finally {
				c.leave();
			}
		}, "iron_heart");
		helper.succeed();
	}

	/** XP: min(level x 7, 100) points, the rest is lost. */
	@GameTest
	public void experienceInside(GameTestHelper helper) {
		TestUtil.Connected c = ObeliskTestUtil.survivor(helper, 3.5, 1, 3.5);
		try {
			ServerPlayer p = c.player();
			load(p);
			p.experienceLevel = 40;
			ObeliskTestUtil.die(p);
			helper.assertValueEqual(ObeliskTestUtil.only(helper, p).getXp(), 100, Component.literal("capped at 100"));
			helper.assertValueEqual(ObeliskTestUtil.onGround(helper), 0, Component.literal("no orbs"));
		} finally {
			c.leave();
		}
		helper.succeed();
	}

	// ----- Where it stands

	/** Shot in mid-air: the first solid floor below. */
	@GameTest
	public void deathInMidAir(GameTestHelper helper) {
		TestUtil.Connected c = ObeliskTestUtil.survivor(helper, 3.5, 5, 3.5);
		try {
			ServerPlayer p = c.player();
			load(p);
			ObeliskTestUtil.die(p);
			Grave grave = ObeliskTestUtil.only(helper, p);
			assertMade(helper, p, grave, "mid-air");
			assertLoaded(helper, grave, "mid-air");
			helper.assertValueEqual(grave.getLocation().blockPos(), at(helper, 3, 0, 3), Component.literal("on the floor, in the column below"));
		} finally {
			c.leave();
		}
		helper.succeed();
	}

	/** In water the obelisk stands at the spot with both halves waterlogged. */
	@GameTest
	public void deathInWater(GameTestHelper helper) {
		for (int x = 1; x <= 5; x++) for (int y = 0; y <= 4; y++) for (int z = 1; z <= 5; z++) helper.setBlock(x, y, z, Blocks.WATER);
		TestUtil.Connected c = ObeliskTestUtil.survivor(helper, 3.5, 2, 3.5);
		try {
			ServerPlayer p = c.player();
			load(p);
			ObeliskTestUtil.die(p);
			Grave grave = ObeliskTestUtil.only(helper, p);
			assertMade(helper, p, grave, "water");
			helper.assertValueEqual(grave.getLocation().blockPos(), at(helper, 3, 2, 3), Component.literal("at the spot"));
			BlockPos lower = grave.getLocation().blockPos();
			ServerLevel level = helper.getLevel();
			helper.assertTrue(level.getBlockState(lower).getValue(BlockStateProperties.WATERLOGGED), "lower half waterlogged");
			helper.assertTrue(level.getBlockState(lower.above()).getValue(BlockStateProperties.WATERLOGGED), "upper half waterlogged");
		} finally {
			c.leave();
		}
		helper.succeed();
	}

	/** In lava the obelisk stands on the first free column above the surface; no lava cell is replaced. */
	@GameTest
	public void deathInLava(GameTestHelper helper) {
		for (int x = 1; x <= 5; x++) for (int y = 0; y <= 3; y++) for (int z = 1; z <= 5; z++) helper.setBlock(x, y, z, Blocks.LAVA);
		TestUtil.Connected c = ObeliskTestUtil.survivor(helper, 3.5, 1, 3.5);
		try {
			ServerPlayer p = c.player();
			load(p);
			ObeliskTestUtil.die(p);
			Grave grave = ObeliskTestUtil.only(helper, p);
			assertMade(helper, p, grave, "lava");
			assertLoaded(helper, grave, "lava");
			helper.assertValueEqual(grave.getLocation().blockPos(), at(helper, 3, 4, 3), Component.literal("just above the surface of the lava"));
			for (int x = 1; x <= 5; x++) for (int y = 0; y <= 3; y++) for (int z = 1; z <= 5; z++) {
				helper.assertBlockPresent(Blocks.LAVA, x, y, z);
			}
		} finally {
			c.leave();
		}
		helper.succeed();
	}

	/** A roof over the lava: the column is never put above the roof, the nearest shore takes it. */
	@GameTest
	public void deathInLavaUnderARoof(GameTestHelper helper) {
		for (int x = 1; x <= 5; x++) for (int z = 1; z <= 5; z++) {
			helper.setBlock(x, 0, z, Blocks.LAVA);
			helper.setBlock(x, 1, z, Blocks.LAVA);
			for (int y = 2; y <= 6; y++) helper.setBlock(x, y, z, Blocks.STONE);
		}
		TestUtil.Connected c = ObeliskTestUtil.survivor(helper, 3.5, 1, 3.5);
		try {
			ServerPlayer p = c.player();
			load(p);
			ObeliskTestUtil.die(p);
			Grave grave = ObeliskTestUtil.only(helper, p);
			assertMade(helper, p, grave, "lava roof");
			assertLoaded(helper, grave, "lava roof");
			BlockPos lower = grave.getLocation().blockPos();
			BlockPos relative = lower.subtract(helper.absolutePos(BlockPos.ZERO));
			helper.assertTrue(relative.getY() <= 1, "beside the lava, not above the roof: " + relative);
			helper.assertTrue(lower.distSqr(at(helper, 3, 1, 3)) <= 64, "within 8 blocks of the death: " + relative);
			helper.assertBlockPresent(Blocks.LAVA, 3, 1, 3);
		} finally {
			c.leave();
		}
		helper.succeed();
	}

	/** Inside solid rock the nearest free column takes the obelisk; the rock stays. */
	@GameTest
	public void deathInsideAWall(GameTestHelper helper) {
		for (int x = 1; x <= 6; x++) for (int y = 1; y <= 6; y++) for (int z = 1; z <= 6; z++) helper.setBlock(x, y, z, Blocks.STONE);
		TestUtil.Connected c = ObeliskTestUtil.survivor(helper, 3.5, 3, 3.5);
		try {
			ServerPlayer p = c.player();
			load(p);
			ObeliskTestUtil.die(p);
			Grave grave = ObeliskTestUtil.only(helper, p);
			assertMade(helper, p, grave, "wall");
			assertLoaded(helper, grave, "wall");
			BlockPos found = grave.getLocation().blockPos();
			helper.assertTrue(found.distSqr(at(helper, 3, 3, 3)) <= 16, "near the death cell: " + found);
			helper.assertBlockPresent(Blocks.STONE, 3, 3, 3);
			helper.assertBlockPresent(Blocks.STONE, 3, 4, 3);
		} finally {
			c.leave();
		}
		helper.succeed();
	}

	/** At the top of the world the column is pulled down so that the upper half is still inside the build height. */
	@GameTest
	public void deathAtBuildHeight(GameTestHelper helper) {
		ServerLevel level = helper.getLevel();
		BlockPos column = helper.absolutePos(new BlockPos(3, 0, 3));
		BlockPos platform = column.atY(level.getMaxY() - 2);
		level.setBlock(platform, Blocks.STONE.defaultBlockState(), 3);
		TestUtil.Connected c = ObeliskTestUtil.survivor(helper, 3.5, 1, 3.5);
		try {
			ServerPlayer p = c.player();
			load(p);
			p.snapTo(column.getX() + 0.5, level.getMaxY(), column.getZ() + 0.5);
			ObeliskTestUtil.die(p);
			Grave grave = ObeliskTestUtil.only(helper, p);
			helper.assertTrue(grave.hasBlocks(level), "blocks set");
			helper.assertValueEqual(grave.getLocation().blockPos(), column.atY(level.getMaxY() - 1), Component.literal("lower half one below the top"));
			helper.assertTrue(level.getBlockState(column.atY(level.getMaxY())).is(GravesRegistry.GRAVE_BLOCK), "upper half at the top");
			helper.assertTrue(ObeliskTestUtil.bare(p), "nothing left on the player");
			assertLoaded(helper, grave, "build height");
			helper.assertValueEqual(ObeliskTestUtil.onGround(helper), 0, Component.literal("nothing on the ground"));
		} finally {
			c.leave();
			level.setBlock(platform, Blocks.AIR.defaultBlockState(), 3);
		}
		helper.succeed();
	}

	/** Standing on a block of the top floor of the world: the column cannot reach above the build height, so it stands beside the floor block. */
	@GameTest
	public void deathOnTheTopFloor(GameTestHelper helper) {
		ServerLevel level = helper.getLevel();
		BlockPos column = helper.absolutePos(new BlockPos(3, 0, 3));
		BlockPos floor = column.atY(level.getMaxY() - 1);
		level.setBlock(floor, Blocks.STONE.defaultBlockState(), 3);
		TestUtil.Connected c = ObeliskTestUtil.survivor(helper, 3.5, 1, 3.5);
		try {
			ServerPlayer p = c.player();
			load(p);
			p.snapTo(column.getX() + 0.5, level.getMaxY(), column.getZ() + 0.5);
			ObeliskTestUtil.die(p);
			Grave grave = ObeliskTestUtil.only(helper, p);
			BlockPos lower = grave.getLocation().blockPos();
			helper.assertTrue(lower.getY() + 1 <= level.getMaxY(), "both halves inside the build height: " + lower);
			helper.assertTrue(grave.hasBlocks(level), "blocks set");
			helper.assertTrue(level.getBlockState(lower.above()).is(GravesRegistry.GRAVE_BLOCK), "upper half set");
			helper.assertTrue(ObeliskTestUtil.bare(p), "nothing left on the player");
			assertLoaded(helper, grave, "top floor");
			helper.assertValueEqual(ObeliskTestUtil.onGround(helper), 0, Component.literal("nothing on the ground"));
		} finally {
			c.leave();
			level.setBlock(floor, Blocks.AIR.defaultBlockState(), 3);
		}
		helper.succeed();
	}

	/** Dying outside the world border puts the obelisk inside it. */
	@GameTest
	public void deathAtTheWorldBorder(GameTestHelper helper) {
		ServerLevel level = helper.getLevel();
		WorldBorder border = level.getWorldBorder();
		double centerX = border.getCenterX();
		double centerZ = border.getCenterZ();
		double size = border.getSize();
		BlockPos middle = helper.absolutePos(new BlockPos(3, 0, 3));
		TestUtil.Connected c = ObeliskTestUtil.survivor(helper, 3.5, 1, 3.5);
		try {
			ServerPlayer p = c.player();
			load(p);
			border.setCenter(middle.getX() + 0.5, middle.getZ() + 0.5);
			border.setSize(8);
			p.snapTo(middle.getX() + 30.5, middle.getY() + 1, middle.getZ() + 0.5);
			ObeliskTestUtil.die(p);
			Grave grave = ObeliskTestUtil.only(helper, p);
			BlockPos lower = grave.getLocation().blockPos();
			helper.assertTrue(border.isWithinBounds(lower), "inside the border: " + lower + " of [" + border.getMinX() + ", " + border.getMaxX() + "]");
			helper.assertTrue(grave.hasBlocks(level), "blocks set");
			assertLoaded(helper, grave, "border");
		} finally {
			border.setCenter(centerX, centerZ);
			border.setSize(size);
			c.leave();
		}
		helper.succeed();
	}

	/** Everything goes in when the inventory is full: 36 stacks, four pieces of armor, the offhand. */
	@GameTest
	public void fullInventory(GameTestHelper helper) {
		TestUtil.Connected c = ObeliskTestUtil.survivor(helper, 3.5, 1, 3.5);
		try {
			ServerPlayer p = c.player();
			for (int i = 0; i < 36; i++) p.getInventory().setItem(i, ObeliskTestUtil.stack(Items.COBBLESTONE, 64));
			p.setItemSlot(EquipmentSlot.HEAD, new ItemStack(Items.IRON_HELMET));
			p.setItemSlot(EquipmentSlot.CHEST, new ItemStack(Items.IRON_CHESTPLATE));
			p.setItemSlot(EquipmentSlot.LEGS, new ItemStack(Items.IRON_LEGGINGS));
			p.setItemSlot(EquipmentSlot.FEET, new ItemStack(Items.IRON_BOOTS));
			p.setItemSlot(EquipmentSlot.OFFHAND, new ItemStack(Items.SHIELD));
			ObeliskTestUtil.die(p);
			Grave grave = ObeliskTestUtil.only(helper, p);
			assertMade(helper, p, grave, "full");
			helper.assertValueEqual(ObeliskTestUtil.counts(grave).get(Items.COBBLESTONE), 36 * 64, Component.literal("all 36 stacks"));
			helper.assertValueEqual(grave.getItems().stream().filter(e -> !e.isEmpty()).count(), 41L, Component.literal("41 stacks"));
		} finally {
			c.leave();
		}
		helper.succeed();
	}

	/** Two players die at one spot in one tick: two obelisks, the second takes the next free column; nothing mixes. */
	@GameTest
	public void twoDeathsAtOneSpot(GameTestHelper helper) {
		TestUtil.Connected a = ObeliskTestUtil.survivor(helper, 3.5, 1, 3.5);
		TestUtil.Connected b = ObeliskTestUtil.survivor(helper, 3.5, 1, 3.5);
		try {
			load(a.player());
			load(b.player());
			b.player().getInventory().setItem(1, ObeliskTestUtil.stack(Items.EMERALD, 9));
			ObeliskTestUtil.die(a.player());
			ObeliskTestUtil.die(b.player());
			Grave first = ObeliskTestUtil.only(helper, a.player());
			Grave second = ObeliskTestUtil.only(helper, b.player());
			assertMade(helper, a.player(), first, "first");
			assertMade(helper, b.player(), second, "second");
			helper.assertTrue(!first.getLocation().equals(second.getLocation()), "two columns");
			helper.assertTrue(second.getLocation().blockPos().distSqr(first.getLocation().blockPos()) <= 4, "the next free column, beside the first");
			helper.assertValueEqual(ObeliskTestUtil.counts(first).get(Items.DIAMOND), 3, Component.literal("first keeps its own"));
			helper.assertValueEqual(ObeliskTestUtil.counts(second).get(Items.EMERALD), 9, Component.literal("second keeps its own"));
			helper.assertTrue(first.hasBlocks(helper.getLevel()) && second.hasBlocks(helper.getLevel()), "both stand");
		} finally {
			a.leave();
			b.leave();
		}
		helper.succeed();
	}

	// ----- Menu leftovers: the cursor, the 2x2 grid, a table, an anvil

	/** A stack on the cursor inside a chest view goes in; the chest keeps its own stacks. */
	@GameTest
	public void cursorInAChestView(GameTestHelper helper) {
		TestUtil.Connected c = ObeliskTestUtil.survivor(helper, 3.5, 1, 3.5);
		try {
			ServerPlayer p = c.player();
			load(p);
			SimpleContainer chest = new SimpleContainer(27);
			chest.setItem(0, ObeliskTestUtil.stack(Items.EMERALD, 7));
			p.openMenu(new SimpleMenuProvider((id, inv, pl) -> ChestMenu.threeRows(id, inv, chest), Component.literal("chest")));
			helper.assertTrue(p.containerMenu != p.inventoryMenu, "the chest is open");
			p.containerMenu.setCarried(ObeliskTestUtil.stack(Items.GOLD_INGOT, 9));
			ObeliskTestUtil.die(p);
			Grave grave = ObeliskTestUtil.only(helper, p);
			assertMade(helper, p, grave, "cursor");
			helper.assertValueEqual(ObeliskTestUtil.counts(grave).get(Items.GOLD_INGOT), 9, Component.literal("the cursor stack is inside"));
			helper.assertFalse(ObeliskTestUtil.counts(grave).containsKey(Items.EMERALD), "the chest's own stack is not taken");
			helper.assertValueEqual(chest.getItem(0).getCount(), 7, Component.literal("the chest keeps its stack"));
			helper.assertTrue(p.containerMenu == p.inventoryMenu, "the chest is closed");
		} finally {
			c.leave();
		}
		helper.succeed();
	}

	/** A stack in the 2x2 grid of the open inventory goes in. */
	@GameTest
	public void craftingGridOfTheInventory(GameTestHelper helper) {
		TestUtil.Connected c = ObeliskTestUtil.survivor(helper, 3.5, 1, 3.5);
		try {
			ServerPlayer p = c.player();
			load(p);
			p.inventoryMenu.getCraftSlots().setItem(0, ObeliskTestUtil.stack(Items.STICK, 4));
			p.inventoryMenu.getCraftSlots().setItem(3, ObeliskTestUtil.stack(Items.OAK_PLANKS, 2));
			ObeliskTestUtil.die(p);
			Grave grave = ObeliskTestUtil.only(helper, p);
			assertMade(helper, p, grave, "grid");
			helper.assertValueEqual(ObeliskTestUtil.counts(grave).get(Items.STICK), 4, Component.literal("sticks"));
			helper.assertValueEqual(ObeliskTestUtil.counts(grave).get(Items.OAK_PLANKS), 2, Component.literal("planks"));
		} finally {
			c.leave();
		}
		helper.succeed();
	}

	/** The inputs of an open crafting table (3x3) go in. */
	@GameTest
	public void craftingTable(GameTestHelper helper) {
		TestUtil.Connected c = ObeliskTestUtil.survivor(helper, 3.5, 1, 3.5);
		try {
			ServerPlayer p = c.player();
			load(p);
			ServerLevel level = helper.getLevel();
			BlockPos table = helper.absolutePos(new BlockPos(5, 0, 5));
			p.openMenu(new SimpleMenuProvider((id, inv, pl) -> new CraftingMenu(id, inv, ContainerLevelAccess.create(level, table)), Component.literal("table")));
			CraftingMenu menu = (CraftingMenu) p.containerMenu;
			menu.getSlot(1).set(ObeliskTestUtil.stack(Items.IRON_INGOT, 3));
			menu.getSlot(9).set(ObeliskTestUtil.stack(Items.STICK, 6));
			ObeliskTestUtil.die(p);
			Grave grave = ObeliskTestUtil.only(helper, p);
			assertMade(helper, p, grave, "table");
			helper.assertValueEqual(ObeliskTestUtil.counts(grave).get(Items.IRON_INGOT), 3, Component.literal("ingots"));
			helper.assertValueEqual(ObeliskTestUtil.counts(grave).get(Items.STICK), 6, Component.literal("sticks"));
			helper.assertTrue(p.containerMenu == p.inventoryMenu, "the table is closed");
		} finally {
			c.leave();
		}
		helper.succeed();
	}

	/** The inputs of an open anvil go in. */
	@GameTest
	public void anvil(GameTestHelper helper) {
		TestUtil.Connected c = ObeliskTestUtil.survivor(helper, 3.5, 1, 3.5);
		try {
			ServerPlayer p = c.player();
			load(p);
			ServerLevel level = helper.getLevel();
			BlockPos at = helper.absolutePos(new BlockPos(5, 0, 5));
			p.openMenu(new SimpleMenuProvider((id, inv, pl) -> new AnvilMenu(id, inv, ContainerLevelAccess.create(level, at)), Component.literal("anvil")));
			AnvilMenu menu = (AnvilMenu) p.containerMenu;
			menu.getSlot(AnvilMenu.INPUT_SLOT).set(new ItemStack(Items.IRON_SWORD));
			menu.getSlot(AnvilMenu.ADDITIONAL_SLOT).set(ObeliskTestUtil.stack(Items.IRON_INGOT, 2));
			ObeliskTestUtil.die(p);
			Grave grave = ObeliskTestUtil.only(helper, p);
			assertMade(helper, p, grave, "anvil");
			helper.assertValueEqual(ObeliskTestUtil.counts(grave).get(Items.IRON_SWORD), 1, Component.literal("the sword"));
			helper.assertValueEqual(ObeliskTestUtil.counts(grave).get(Items.IRON_INGOT), 2, Component.literal("the ingots"));
		} finally {
			c.leave();
		}
		helper.succeed();
	}

	/** Opens a villager's trade screen for the player and puts 7 emeralds and 5 gold ingots into its two input slots. */
	private static void openTradeWith(GameTestHelper helper, ServerPlayer p) {
		Villager villager = helper.spawnWithNoFreeWill(EntityTypes.VILLAGER, new BlockPos(4, 1, 4));
		villager.setTradingPlayer(p);
		villager.openTradingScreen(p, Component.literal("trade"), 1);
		helper.assertTrue(p.containerMenu instanceof MerchantMenu, "the trade screen is open");
		p.containerMenu.getSlot(0).set(ObeliskTestUtil.stack(Items.EMERALD, 7));
		p.containerMenu.getSlot(1).set(ObeliskTestUtil.stack(Items.GOLD_INGOT, 5));
	}

	private static void openBeaconWith(GameTestHelper helper, ServerPlayer p) {
		p.openMenu(new SimpleMenuProvider((id, inv, pl) -> new BeaconMenu(id, inv, new SimpleContainerData(3), ContainerLevelAccess.NULL), Component.literal("beacon")));
		helper.assertTrue(p.containerMenu instanceof BeaconMenu, "the beacon screen is open");
		// the payment slot holds one item at most
		p.containerMenu.getSlot(0).set(ObeliskTestUtil.stack(Items.IRON_INGOT, 1));
	}

	/**
	 * The villager's trade screen drops its input slots on the ground for a dead player (MerchantMenu.removed checks
	 * isAlive), unlike the generic menus: the module moves them onto the player before the close.
	 */
	@GameTest
	public void tradeSlotsOfAVillagerScreen(GameTestHelper helper) {
		TestUtil.Connected c = ObeliskTestUtil.survivor(helper, 3.5, 1, 3.5);
		try {
			ServerPlayer p = c.player();
			load(p);
			openTradeWith(helper, p);
			ObeliskTestUtil.die(p);
			Grave grave = ObeliskTestUtil.only(helper, p);
			assertMade(helper, p, grave, "trade");
			helper.assertValueEqual(inside(grave, Items.EMERALD), 7, Component.literal("the emeralds are inside"));
			helper.assertValueEqual(inside(grave, Items.GOLD_INGOT), 5, Component.literal("the gold is inside"));
			helper.assertTrue(p.containerMenu == p.inventoryMenu, "the trade screen is closed");
		} finally {
			c.leave();
		}
		helper.succeed();
	}

	/** The trade stacks are the only stacks he has (the inventory is empty): the obelisk is made all the same. */
	@GameTest
	public void tradeSlotsAreTheOnlyStacks(GameTestHelper helper) {
		TestUtil.Connected c = ObeliskTestUtil.survivor(helper, 3.5, 1, 3.5);
		try {
			ServerPlayer p = c.player();
			p.getInventory().clearContent();
			openTradeWith(helper, p);
			ObeliskTestUtil.die(p);
			Grave grave = ObeliskTestUtil.only(helper, p);
			assertMade(helper, p, grave, "trade only");
			helper.assertValueEqual(inside(grave, Items.EMERALD), 7, Component.literal("the emeralds are inside"));
			helper.assertValueEqual(inside(grave, Items.GOLD_INGOT), 5, Component.literal("the gold is inside"));
		} finally {
			c.leave();
		}
		helper.succeed();
	}

	/** The beacon screen drops its payment slot on the ground every time it closes (BeaconMenu.removed): kept like the trade slots. */
	@GameTest
	public void beaconPaymentSlot(GameTestHelper helper) {
		TestUtil.Connected c = ObeliskTestUtil.survivor(helper, 3.5, 1, 3.5);
		try {
			ServerPlayer p = c.player();
			load(p);
			openBeaconWith(helper, p);
			ObeliskTestUtil.die(p);
			Grave grave = ObeliskTestUtil.only(helper, p);
			assertMade(helper, p, grave, "beacon");
			helper.assertValueEqual(inside(grave, Items.IRON_INGOT), 1, Component.literal("the payment is inside"));
		} finally {
			c.leave();
		}
		helper.succeed();
	}

	@GameTest
	public void beaconPaymentIsTheOnlyStack(GameTestHelper helper) {
		TestUtil.Connected c = ObeliskTestUtil.survivor(helper, 3.5, 1, 3.5);
		try {
			ServerPlayer p = c.player();
			p.getInventory().clearContent();
			openBeaconWith(helper, p);
			ObeliskTestUtil.die(p);
			Grave grave = ObeliskTestUtil.only(helper, p);
			assertMade(helper, p, grave, "beacon only");
			helper.assertValueEqual(inside(grave, Items.IRON_INGOT), 1, Component.literal("the payment is inside"));
		} finally {
			c.leave();
		}
		helper.succeed();
	}

	/**
	 * Only the 2x2 grid holds a stack (the inventory is empty): the obelisk is made, and the client's late close packet and
	 * the respawn find nothing left to lose.
	 */
	@GameTest
	@SuppressWarnings("removal")
	public void gridIsTheOnlyStack(GameTestHelper helper) {
		MinecraftServer server = helper.getLevel().getServer();
		TestUtil.Connected c = ObeliskTestUtil.survivor(helper, 3.5, 1, 3.5);
		ServerPlayer fresh = null;
		try {
			ServerPlayer p = c.player();
			p.getInventory().clearContent();
			p.inventoryMenu.getCraftSlots().setItem(0, ObeliskTestUtil.stack(Items.OAK_LOG, 16));
			ObeliskTestUtil.die(p);
			Grave grave = ObeliskTestUtil.only(helper, p);
			assertMade(helper, p, grave, "grid only");
			helper.assertValueEqual(inside(grave, Items.OAK_LOG), 16, Component.literal("the logs are inside"));
			p.doCloseContainer();
			fresh = server.getPlayerList().respawn(p, false, Entity.RemovalReason.KILLED);
			helper.assertTrue(ObeliskTestUtil.bare(fresh), "the new player is bare");
			helper.assertValueEqual(inside(grave, Items.OAK_LOG), 16, Component.literal("all of it still inside"));
			helper.assertValueEqual(ObeliskTestUtil.onGround(helper), 0, Component.literal("nothing on the ground"));
		} finally {
			ServerPlayer last = fresh != null ? fresh : c.player();
			ObeliskTestUtil.dispose(server, last);
			server.getPlayerList().remove(last);
		}
		helper.succeed();
	}

	/** Only the inputs of an open crafting table hold stacks (the inventory is empty). */
	@GameTest
	public void tableIsTheOnlyStack(GameTestHelper helper) {
		TestUtil.Connected c = ObeliskTestUtil.survivor(helper, 3.5, 1, 3.5);
		try {
			ServerPlayer p = c.player();
			p.getInventory().clearContent();
			ServerLevel level = helper.getLevel();
			BlockPos table = helper.absolutePos(new BlockPos(5, 0, 5));
			p.openMenu(new SimpleMenuProvider((id, inv, pl) -> new CraftingMenu(id, inv, ContainerLevelAccess.create(level, table)), Component.literal("table")));
			p.containerMenu.getSlot(1).set(ObeliskTestUtil.stack(Items.IRON_INGOT, 3));
			ObeliskTestUtil.die(p);
			Grave grave = ObeliskTestUtil.only(helper, p);
			assertMade(helper, p, grave, "table only");
			helper.assertValueEqual(inside(grave, Items.IRON_INGOT), 3, Component.literal("the ingots are inside"));
			helper.assertTrue(p.containerMenu == p.inventoryMenu, "the table is closed");
		} finally {
			c.leave();
		}
		helper.succeed();
	}

	/**
	 * A menu closed after the capture (the client's close packet comes after the death) must not leave a stack on the dead
	 * player: what he holds at respawn goes into his newest obelisk.
	 */
	@GameTest
	@SuppressWarnings("removal")
	public void respawnSweep(GameTestHelper helper) {
		MinecraftServer server = helper.getLevel().getServer();
		TestUtil.Connected c = ObeliskTestUtil.survivor(helper, 3.5, 1, 3.5);
		ServerPlayer fresh = null;
		try {
			ServerPlayer p = c.player();
			load(p);
			ObeliskTestUtil.die(p);
			Grave grave = ObeliskTestUtil.only(helper, p);
			// The late close of a menu: a stack lands in the dead player's inventory and in his grid
			p.getInventory().setItem(3, ObeliskTestUtil.stack(Items.EMERALD, 2));
			p.inventoryMenu.getCraftSlots().setItem(1, ObeliskTestUtil.stack(Items.STICK, 5));
			fresh = server.getPlayerList().respawn(p, false, Entity.RemovalReason.KILLED);
			helper.assertTrue(fresh != p, "a new player");
			helper.assertValueEqual(ObeliskTestUtil.counts(grave).get(Items.EMERALD), 2, Component.literal("the leftover went into the obelisk"));
			helper.assertValueEqual(ObeliskTestUtil.counts(grave).get(Items.STICK), 5, Component.literal("the grid leftover too"));
			helper.assertTrue(ObeliskTestUtil.bare(fresh), "the new player is bare");
		} finally {
			ServerPlayer last = fresh != null ? fresh : c.player();
			ObeliskTestUtil.dispose(server, last);
			server.getPlayerList().remove(last);
		}
		helper.succeed();
	}

	/**
	 * keepInventory turned on between the death and the respawn: vanilla copies the old inventory to the new player, so the
	 * sweep must not take what lies there into the obelisk.
	 */
	@GameTest
	@SuppressWarnings("removal")
	public void respawnSweepLeavesKeepInventoryAlone(GameTestHelper helper) {
		MinecraftServer server = helper.getLevel().getServer();
		GameRules rules = server.getGameRules();
		boolean before = rules.get(GameRules.KEEP_INVENTORY);
		TestUtil.Connected c = ObeliskTestUtil.survivor(helper, 3.5, 1, 3.5);
		ServerPlayer fresh = null;
		try {
			ServerPlayer p = c.player();
			load(p);
			ObeliskTestUtil.die(p);
			Grave grave = ObeliskTestUtil.only(helper, p);
			var inside = ObeliskTestUtil.counts(grave);
			p.getInventory().setItem(3, ObeliskTestUtil.stack(Items.EMERALD, 2));
			rules.set(GameRules.KEEP_INVENTORY, true, server);
			fresh = server.getPlayerList().respawn(p, false, Entity.RemovalReason.KILLED);
			helper.assertValueEqual(ObeliskTestUtil.counts(grave), inside, Component.literal("the obelisk got nothing from the sweep"));
			helper.assertValueEqual(fresh.getInventory().getItem(3).getCount(), 2, Component.literal("vanilla copied the inventory"));
		} finally {
			rules.set(GameRules.KEEP_INVENTORY, before, server);
			ServerPlayer last = fresh != null ? fresh : c.player();
			ObeliskTestUtil.dispose(server, last);
			last.getInventory().clearContent();
			server.getPlayerList().remove(last);
		}
		helper.succeed();
	}

	/**
	 * The obelisk is gone before the respawn (emptied and removed): what the dead player's inventory and grid still hold
	 * goes to the new player, never lost with the old entity.
	 */
	@GameTest
	@SuppressWarnings("removal")
	public void respawnSweepWithoutAnObeliskFeedsTheNewPlayer(GameTestHelper helper) {
		MinecraftServer server = helper.getLevel().getServer();
		TestUtil.Connected c = ObeliskTestUtil.survivor(helper, 3.5, 1, 3.5);
		ServerPlayer fresh = null;
		try {
			ServerPlayer p = c.player();
			load(p);
			ObeliskTestUtil.die(p);
			Grave grave = ObeliskTestUtil.only(helper, p);
			ObeliskTestUtil.clear(server, grave);
			p.getInventory().setItem(3, ObeliskTestUtil.stack(Items.EMERALD, 2));
			p.inventoryMenu.getCraftSlots().setItem(1, ObeliskTestUtil.stack(Items.STICK, 5));
			fresh = server.getPlayerList().respawn(p, false, Entity.RemovalReason.KILLED);
			helper.assertValueEqual(held(fresh, Items.EMERALD), 2, Component.literal("the inventory leftover reached the new player"));
			helper.assertValueEqual(held(fresh, Items.STICK), 5, Component.literal("the grid leftover too"));
			helper.assertValueEqual(ObeliskTestUtil.onGround(helper), 0, Component.literal("nothing on the ground"));
		} finally {
			ServerPlayer last = fresh != null ? fresh : c.player();
			ObeliskTestUtil.dispose(server, last);
			last.getInventory().clearContent();
			server.getPlayerList().remove(last);
		}
		helper.succeed();
	}

	/**
	 * A respawn that keeps all player data (the return from the End) is an alive player: his live inventory is not swept
	 * into the obelisk of his last death, which his id still points to.
	 */
	@GameTest
	@SuppressWarnings("removal")
	public void anAliveRespawnKeepsTheInventory(GameTestHelper helper) {
		MinecraftServer server = helper.getLevel().getServer();
		TestUtil.Connected c = ObeliskTestUtil.survivor(helper, 3.5, 1, 3.5);
		ServerPlayer fresh = null;
		ServerPlayer again = null;
		try {
			ServerPlayer p = c.player();
			load(p);
			ObeliskTestUtil.die(p);
			Grave grave = ObeliskTestUtil.only(helper, p);
			var before = ObeliskTestUtil.counts(grave);
			fresh = server.getPlayerList().respawn(p, false, Entity.RemovalReason.KILLED);
			fresh.getInventory().setItem(0, ObeliskTestUtil.stack(Items.DIAMOND, 5));
			again = server.getPlayerList().respawn(fresh, true, Entity.RemovalReason.CHANGED_DIMENSION);
			helper.assertValueEqual(again.getInventory().getItem(0).getCount(), 5, Component.literal("his diamonds stayed on him"));
			helper.assertValueEqual(ObeliskTestUtil.counts(grave), before, Component.literal("the obelisk got nothing"));
		} finally {
			ServerPlayer last = again != null ? again : fresh != null ? fresh : c.player();
			ObeliskTestUtil.dispose(server, last);
			last.getInventory().clearContent();
			server.getPlayerList().remove(last);
		}
		helper.succeed();
	}

	// ----- When no obelisk is made

	/** keepInventory on: vanilla keeps everything, no obelisk, and the respawn sweep leaves the copy alone. */
	@GameTest
	@SuppressWarnings("removal")
	public void keepInventoryGivesNone(GameTestHelper helper) {
		MinecraftServer server = helper.getLevel().getServer();
		GameRules rules = server.getGameRules();
		boolean before = rules.get(GameRules.KEEP_INVENTORY);
		TestUtil.Connected c = ObeliskTestUtil.survivor(helper, 3.5, 1, 3.5);
		ServerPlayer fresh = null;
		try {
			rules.set(GameRules.KEEP_INVENTORY, true, server);
			ServerPlayer p = c.player();
			load(p);
			p.experienceLevel = 5;
			ObeliskTestUtil.die(p);
			helper.assertValueEqual(GravesApi.getGravesOf(p.getUUID()).size(), 0, Component.literal("obelisks with keepInventory on"));
			helper.assertValueEqual(p.getInventory().getItem(0).getCount(), 3, Component.literal("the stacks stay on him"));
			fresh = server.getPlayerList().respawn(p, false, Entity.RemovalReason.KILLED);
			helper.assertValueEqual(fresh.getInventory().getItem(0).getCount(), 3, Component.literal("and are copied to the new player"));
			helper.assertValueEqual(GravesApi.getGravesOf(p.getUUID()).size(), 0, Component.literal("still no obelisk after the respawn"));
		} finally {
			rules.set(GameRules.KEEP_INVENTORY, before, server);
			ServerPlayer last = fresh != null ? fresh : c.player();
			ObeliskTestUtil.dispose(server, last);
			last.getInventory().clearContent();
			server.getPlayerList().remove(last);
		}
		helper.succeed();
	}

	/** A death that a totem or the Набат saves is no death: no obelisk, the stacks stay. */
	@GameTest
	public void savedDeathGivesNone(GameTestHelper helper) {
		TestUtil.Connected c = ObeliskTestUtil.survivor(helper, 3.5, 1, 3.5);
		try {
			ServerPlayer p = c.player();
			p.getInventory().setItem(0, ObeliskTestUtil.stack(Items.DIAMOND, 3));
			p.setItemSlot(EquipmentSlot.OFFHAND, new ItemStack(Items.TOTEM_OF_UNDYING));
			p.setHealth(1.0F);
			RescueScene.hit(p, p.level().damageSources().generic(), 1000.0F);
			helper.assertTrue(p.isAlive(), "the totem saved him");
			helper.assertValueEqual(GravesApi.getGravesOf(p.getUUID()).size(), 0, Component.literal("no obelisk after a totem"));
			helper.assertValueEqual(p.getInventory().getItem(0).getCount(), 3, Component.literal("the stacks stay"));
		} finally {
			c.leave();
		}
		TestUtil.withMasters(helper, () -> {
			try (RescueScene s = new RescueScene(helper)) {
				ObeliskTestUtil.optIn(s.w());
				s.w().getInventory().setItem(0, ObeliskTestUtil.stack(Items.DIAMOND, 3));
				s.lethal(1.0F, 5.0F);
				helper.assertTrue(s.w().isAlive(), "the Набат saved him");
				helper.assertValueEqual(GravesApi.getGravesOf(s.w().getUUID()).size(), 0, Component.literal("no obelisk after a save of a master"));
				helper.assertValueEqual(s.w().getInventory().getItem(0).getCount(), 3, Component.literal("the stacks stay"));
			}
		}, "iron_heart");
		helper.succeed();
	}

	/** Curse of vanishing: vanilla destroys such a stack, so it is neither in the obelisk nor on the ground; the rest goes in. */
	@GameTest
	public void vanishingCurseIsDestroyedAsInVanilla(GameTestHelper helper) {
		TestUtil.Connected c = ObeliskTestUtil.survivor(helper, 3.5, 1, 3.5);
		try {
			ServerPlayer p = c.player();
			load(p);
			ItemStack cursed = new ItemStack(Items.IRON_BOOTS);
			cursed.enchant(helper.getLevel().registryAccess().lookupOrThrow(net.minecraft.core.registries.Registries.ENCHANTMENT)
				.getOrThrow(net.minecraft.world.item.enchantment.Enchantments.VANISHING_CURSE), 1);
			p.setItemSlot(EquipmentSlot.FEET, cursed);
			ObeliskTestUtil.die(p);
			Grave grave = ObeliskTestUtil.only(helper, p);
			assertMade(helper, p, grave, "vanishing");
			assertLoaded(helper, grave, "vanishing");
			helper.assertFalse(ObeliskTestUtil.counts(grave).containsKey(Items.IRON_BOOTS), "the cursed boots are not inside");
		} finally {
			c.leave();
		}
		helper.succeed();
	}

	/** A death with nothing on the player makes no obelisk (the XP falls as vanilla orbs). */
	@GameTest
	public void noStacksNoObelisk(GameTestHelper helper) {
		TestUtil.Connected c = ObeliskTestUtil.survivor(helper, 3.5, 1, 3.5);
		try {
			ServerPlayer p = c.player();
			p.getInventory().clearContent();
			ObeliskTestUtil.die(p);
			helper.assertFalse(p.isAlive(), "dead");
			helper.assertValueEqual(GravesApi.getGravesOf(p.getUUID()).size(), 0, Component.literal("no obelisk without stacks"));
		} finally {
			c.leave();
		}
		helper.succeed();
	}

	// ----- Old tests keep their vanilla deaths

	/** A connected player is opted out by default (the old death tests): his stacks drop as before and nothing is made. */
	@GameTest
	public void optedOutPlayerDropsAsBefore(GameTestHelper helper) {
		TestUtil.Connected c = TestUtil.connect(helper);
		try {
			ServerPlayer p = c.player();
			p.setGameMode(net.minecraft.world.level.GameType.SURVIVAL);
			p.connection.handleAcceptPlayerLoad(new net.minecraft.network.protocol.game.ServerboundPlayerLoadedPacket());
			p.getInventory().setItem(0, ObeliskTestUtil.stack(Items.DIAMOND, 3));
			ObeliskTestUtil.die(p);
			helper.assertValueEqual(GravesApi.getGravesOf(p.getUUID()).size(), 0, Component.literal("no obelisk"));
			helper.assertTrue(ObeliskTestUtil.onGround(helper) > 0, "the stack lies on the ground as before");
			ObeliskTestUtil.clearGround(helper);
		} finally {
			c.leave();
		}
		helper.succeed();
	}
}
