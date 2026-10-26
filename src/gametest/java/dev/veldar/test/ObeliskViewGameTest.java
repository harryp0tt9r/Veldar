package dev.veldar.test;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

import net.fabricmc.fabric.api.event.player.UseBlockCallback;
import net.fabricmc.fabric.api.gametest.v1.GameTest;

import eu.pb4.graves.GravesApi;
import eu.pb4.graves.grave.Grave;
import eu.pb4.graves.grave.GraveManager;
import eu.pb4.graves.grave.PositionedItemStack;
import eu.pb4.graves.menu.GraveMenu;
import eu.pb4.graves.registry.GraveBlock;
import eu.pb4.graves.registry.GravesRegistry;

/**
 * Opening and taking at the obelisk (0.2.7 run 1): anyone opens it at any time, the view is take-only, the first opener
 * gets the XP, the owner sneaking restores everything into its slots (his plain use opens the view), an emptied obelisk is gone. The gestures are driven
 * through the UseBlockCallback seam like a real use; the clicks through the menu's own click handler.
 */
public class ObeliskViewGameTest {
	private static BlockHitResult hit(BlockPos pos) {
		return new BlockHitResult(Vec3.atCenterOf(pos), Direction.UP, pos, false);
	}

	/**
	 * A use of the block at pos with the main hand, through vanilla's own entry (the packet handler's next step) with
	 * whatever the player holds, so the compass in hand and the sneaking check of vanilla are really in the way.
	 */
	private static InteractionResult use(ServerPlayer player, BlockPos pos) {
		return player.gameMode.useItemOn(player, player.level(), player.getMainHandItem(), InteractionHand.MAIN_HAND, hit(pos));
	}

	/** The seam alone, with no vanilla in front of it. */
	private static InteractionResult useSeam(ServerPlayer player, BlockPos pos) {
		return UseBlockCallback.EVENT.invoker().interact(player, player.level(), InteractionHand.MAIN_HAND, hit(pos));
	}

	private static TestUtil.Connected stranger(GameTestHelper helper, String name) {
		TestUtil.Connected c = TestUtil.connect(helper, name);
		c.player().setGameMode(GameType.SURVIVAL);
		return c;
	}

	/** The grave of a player who died with diamonds, coal, a helmet, a shield and 10 levels. */
	private static Grave death(GameTestHelper helper, ServerPlayer owner) {
		ObeliskTestUtil.load(owner);
		owner.experienceLevel = 10;
		ObeliskTestUtil.die(owner);
		return ObeliskTestUtil.only(helper, owner);
	}

	private static int filled(AbstractContainerMenu menu) {
		int n = 0;
		for (int i = 0; i < 54; i++) if (menu.getSlot(i).hasItem()) n++;
		return n;
	}

	private static int held(ServerPlayer p, net.minecraft.world.item.Item item) {
		int n = 0;
		for (int i = 0; i < p.getInventory().getContainerSize(); i++) {
			if (p.getInventory().getItem(i).is(item)) n += p.getInventory().getItem(i).getCount();
		}
		return n;
	}

	// ----- A stranger takes everything

	/** Anyone opens at any moment and takes ordinary and master stacks at once; the first opener gets the XP; emptied = gone. */
	@GameTest
	public void strangerTakesEverything(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			TestUtil.Connected o = ObeliskTestUtil.survivor(helper, 3.5, 1, 3.5);
			TestUtil.Connected s = stranger(helper, "Боря");
			try {
				ItemStack master = TestUtil.master(helper, "iron_heart", o.player().nameAndId());
				o.player().getInventory().setItem(4, master.copy());
				Grave grave = death(helper, o.player());
				BlockPos lower = grave.getLocation().blockPos();
				ServerPlayer who = s.player();
				// the upper half takes the use as well
				helper.assertValueEqual(use(who, lower.above()), InteractionResult.SUCCESS_SERVER, Component.literal("the upper half answers"));
				helper.assertTrue(who.containerMenu instanceof GraveMenu, "the view is open");
				AbstractContainerMenu menu = who.containerMenu;
				helper.assertValueEqual(filled(menu), 5, Component.literal("five stacks in the view"));
				helper.assertValueEqual(who.totalExperience, 70, Component.literal("the first opener got the XP"));
				helper.assertValueEqual(grave.getXp(), 0, Component.literal("stored XP is 0 now"));
				// shift-click each stack to his inventory
				for (int i = 0; i < 54; i++) {
					if (menu.getSlot(i).hasItem()) menu.clicked(i, 0, ContainerInput.QUICK_MOVE, who);
				}
				helper.assertValueEqual(filled(menu), 0, Component.literal("the view is empty"));
				helper.assertValueEqual(held(who, Items.DIAMOND), 3, Component.literal("diamonds taken"));
				helper.assertValueEqual(held(who, Items.COAL), 20, Component.literal("coal taken"));
				boolean masterTaken = false;
				for (int i = 0; i < who.getInventory().getContainerSize(); i++) {
					if (ItemStack.isSameItemSameComponents(who.getInventory().getItem(i), master)) masterTaken = true;
				}
				helper.assertTrue(masterTaken, "the master stack too");
				// emptied by anyone: removed at the end of the tick, the view closes, the block goes
				GraveManager.INSTANCE.tick(helper.getLevel().getServer());
				helper.assertTrue(GravesApi.getGraveById(grave.getId()).isEmpty(), "the record is gone");
				helper.assertTrue(grave.isRemoved(), "and marked removed");
				helper.assertTrue(helper.getLevel().getBlockState(lower).isAir() && helper.getLevel().getBlockState(lower.above()).isAir(), "both halves are gone");
				helper.assertTrue(who.containerMenu == who.inventoryMenu, "the view is closed for the viewer");
			} finally {
				o.leave();
				s.leave();
			}
		}, "iron_heart");
		helper.succeed();
	}

	/** A partly emptied obelisk stays; its last stack taken by anyone removes it. */
	@GameTest
	public void partlyTakenStays(GameTestHelper helper) {
		TestUtil.Connected o = ObeliskTestUtil.survivor(helper, 3.5, 1, 3.5);
		TestUtil.Connected s = stranger(helper, "Аня");
		try {
			Grave grave = death(helper, o.player());
			ServerPlayer who = s.player();
			use(who, grave.getLocation().blockPos());
			AbstractContainerMenu menu = who.containerMenu;
			// one stack by a plain click (the whole stack lands on the cursor)
			int first = 0;
			while (!menu.getSlot(first).hasItem()) first++;
			menu.clicked(first, 0, ContainerInput.PICKUP, who);
			helper.assertTrue(!menu.getCarried().isEmpty(), "on the cursor");
			helper.assertValueEqual(filled(menu), 3, Component.literal("three left"));
			GraveManager.INSTANCE.tick(helper.getLevel().getServer());
			helper.assertTrue(GravesApi.getGraveById(grave.getId()).isPresent() && !grave.isRemoved(), "still there");
			helper.assertTrue(grave.hasBlocks(helper.getLevel()), "and standing");
			for (int i = 0; i < 54; i++) if (menu.getSlot(i).hasItem()) menu.clicked(i, 0, ContainerInput.QUICK_MOVE, who);
			GraveManager.INSTANCE.tick(helper.getLevel().getServer());
			helper.assertTrue(grave.isRemoved(), "the last stack taken removes it");
		} finally {
			o.leave();
			s.leave();
		}
		helper.succeed();
	}

	// ----- Nothing goes in

	/** No insertion by click, shift-click, drag or hotbar swap: the record is the same after every attempt. */
	@GameTest
	public void nothingGoesIn(GameTestHelper helper) {
		TestUtil.Connected o = ObeliskTestUtil.survivor(helper, 3.5, 1, 3.5);
		TestUtil.Connected s = stranger(helper, "Боря");
		try {
			Grave grave = death(helper, o.player());
			ServerPlayer who = s.player();
			use(who, grave.getLocation().blockPos());
			AbstractContainerMenu menu = who.containerMenu;
			var before = ObeliskTestUtil.counts(grave);
			int stacks = filled(menu);
			who.getInventory().setItem(9, ObeliskTestUtil.stack(Items.APPLE, 5));
			who.getInventory().setItem(0, ObeliskTestUtil.stack(Items.APPLE, 7));
			// shift-click from his own slots (menu slot 54 is inventory slot 9)
			menu.clicked(54, 0, ContainerInput.QUICK_MOVE, who);
			helper.assertValueEqual(who.getInventory().getItem(9).getCount(), 5, Component.literal("the apples stayed after a shift-click"));
			// shift-click of a stack whose item is already inside: moveItemStackTo merges into an existing stack without asking mayPlace
			who.getInventory().setItem(10, ObeliskTestUtil.stack(Items.DIAMOND, 4));
			menu.clicked(55, 0, ContainerInput.QUICK_MOVE, who);
			helper.assertValueEqual(who.getInventory().getItem(10).getCount(), 4, Component.literal("the diamonds stayed after a shift-click"));
			helper.assertValueEqual(ObeliskTestUtil.counts(grave).get(Items.DIAMOND), before.get(Items.DIAMOND), Component.literal("the diamonds inside"));
			// a click with an apple on the cursor on a filled slot and on an empty one
			menu.setCarried(ObeliskTestUtil.stack(Items.APPLE, 5));
			int filledSlot = 0;
			while (!menu.getSlot(filledSlot).hasItem()) filledSlot++;
			menu.clicked(filledSlot, 0, ContainerInput.PICKUP, who);
			menu.clicked(40, 0, ContainerInput.PICKUP, who);
			menu.clicked(40, 1, ContainerInput.PICKUP, who);
			helper.assertValueEqual(menu.getCarried().getCount(), 5, Component.literal("the apples are still on the cursor"));
			helper.assertTrue(menu.getCarried().is(Items.APPLE), "and still apples");
			// a drag over empty and filled slots
			int type = AbstractContainerMenu.QUICKCRAFT_TYPE_CHARITABLE;
			menu.clicked(AbstractContainerMenu.SLOT_CLICKED_OUTSIDE, AbstractContainerMenu.getQuickcraftMask(AbstractContainerMenu.QUICKCRAFT_HEADER_START, type), ContainerInput.QUICK_CRAFT, who);
			menu.clicked(40, AbstractContainerMenu.getQuickcraftMask(AbstractContainerMenu.QUICKCRAFT_HEADER_CONTINUE, type), ContainerInput.QUICK_CRAFT, who);
			menu.clicked(41, AbstractContainerMenu.getQuickcraftMask(AbstractContainerMenu.QUICKCRAFT_HEADER_CONTINUE, type), ContainerInput.QUICK_CRAFT, who);
			menu.clicked(filledSlot, AbstractContainerMenu.getQuickcraftMask(AbstractContainerMenu.QUICKCRAFT_HEADER_CONTINUE, type), ContainerInput.QUICK_CRAFT, who);
			menu.clicked(AbstractContainerMenu.SLOT_CLICKED_OUTSIDE, AbstractContainerMenu.getQuickcraftMask(AbstractContainerMenu.QUICKCRAFT_HEADER_END, type), ContainerInput.QUICK_CRAFT, who);
			helper.assertValueEqual(menu.getCarried().getCount(), 5, Component.literal("the drag put nothing in"));
			menu.setCarried(ItemStack.EMPTY);
			// hotbar swaps with a filled and an empty slot (button 40 is the offhand; an empty offhand would take the stack out, so it holds apples)
			who.setItemSlot(EquipmentSlot.OFFHAND, ObeliskTestUtil.stack(Items.APPLE, 3));
			menu.clicked(filledSlot, 0, ContainerInput.SWAP, who);
			menu.clicked(40, 0, ContainerInput.SWAP, who);
			menu.clicked(filledSlot, 40, ContainerInput.SWAP, who);
			helper.assertValueEqual(who.getInventory().getItem(0).getCount(), 7, Component.literal("the hotbar apples stayed"));
			helper.assertTrue(who.getInventory().getItem(0).is(Items.APPLE), "and are apples");
			helper.assertValueEqual(ObeliskTestUtil.counts(grave), before, Component.literal("the record is unchanged"));
			helper.assertValueEqual(filled(menu), stacks, Component.literal("same slots filled"));
			helper.assertFalse(ObeliskTestUtil.counts(grave).containsKey(Items.APPLE), "no apple inside");
		} finally {
			o.leave();
			s.leave();
		}
		helper.succeed();
	}

	// ----- XP, once

	/** XP is paid to the first opener only, whoever he is; the owner's later use gets none. */
	@GameTest
	public void experienceIsPaidOnce(GameTestHelper helper) {
		TestUtil.Connected o = ObeliskTestUtil.survivor(helper, 3.5, 1, 3.5);
		TestUtil.Connected a = stranger(helper, "Аня");
		TestUtil.Connected b = stranger(helper, "Боря");
		try {
			Grave grave = death(helper, o.player());
			helper.assertValueEqual(grave.getXp(), 70, Component.literal("70 points inside"));
			BlockPos lower = grave.getLocation().blockPos();
			use(a.player(), lower);
			helper.assertValueEqual(a.player().totalExperience, 70, Component.literal("the first opener"));
			a.player().closeContainer();
			use(b.player(), lower);
			helper.assertValueEqual(b.player().totalExperience, 0, Component.literal("the second gets none"));
			use(a.player(), lower.above());
			helper.assertValueEqual(a.player().totalExperience, 70, Component.literal("and not twice for the first"));
			helper.assertValueEqual(grave.getXp(), 0, Component.literal("nothing stored"));
			helper.assertValueEqual(ObeliskTestUtil.onGround(helper), 0, Component.literal("no orbs"));
		} finally {
			o.leave();
			a.leave();
			b.leave();
		}
		helper.succeed();
	}

	// ----- The owner's restore

	/** The owner sneaking puts everything back into its slots (armor, offhand), with the compass in his hand; the XP comes too. */
	@GameTest
	@SuppressWarnings("removal")
	public void ownerRestoresExactly(GameTestHelper helper) {
		MinecraftServer server = helper.getLevel().getServer();
		TestUtil.Connected o = ObeliskTestUtil.survivor(helper, 3.5, 1, 3.5);
		ServerPlayer fresh = null;
		try {
			Grave grave = death(helper, o.player());
			fresh = server.getPlayerList().respawn(o.player(), false, Entity.RemovalReason.KILLED);
			helper.assertTrue(fresh.isAlive() && ObeliskTestUtil.bare(fresh), "alive and bare after the respawn");
			Vec3 at = helper.absoluteVec(new Vec3(2.5, 1, 2.5));
			fresh.snapTo(at.x, at.y, at.z);
			// the compass of the death is in his main hand
			fresh.getInventory().setSelectedSlot(8);
			fresh.getInventory().setItem(8, new ItemStack(Items.COMPASS));
			fresh.setShiftKeyDown(true);
			helper.assertValueEqual(use(fresh, grave.getLocation().blockPos().above()), InteractionResult.SUCCESS_SERVER, Component.literal("the owner's sneaking use is taken"));
			helper.assertValueEqual(fresh.getInventory().getItem(0).getCount(), 3, Component.literal("diamonds in the hotbar slot they came from"));
			helper.assertTrue(fresh.getInventory().getItem(0).is(Items.DIAMOND), "diamonds");
			helper.assertValueEqual(fresh.getInventory().getItem(12).getCount(), 20, Component.literal("coal in its slot"));
			helper.assertTrue(fresh.getItemBySlot(EquipmentSlot.HEAD).is(Items.IRON_HELMET), "the helmet is worn again");
			helper.assertTrue(fresh.getItemBySlot(EquipmentSlot.OFFHAND).is(Items.SHIELD), "the shield is in the offhand again");
			helper.assertTrue(fresh.getInventory().getItem(8).is(Items.COMPASS), "the compass is untouched");
			helper.assertValueEqual(fresh.totalExperience, 70, Component.literal("the XP came too"));
			helper.assertTrue(!(fresh.containerMenu instanceof GraveMenu), "no view: it was a restore");
			GraveManager.INSTANCE.tick(server);
			helper.assertTrue(grave.isRemoved(), "the emptied obelisk is gone");
		} finally {
			ServerPlayer last = fresh != null ? fresh : o.player();
			ObeliskTestUtil.dispose(server, last);
			last.getInventory().clearContent();
			server.getPlayerList().remove(last);
		}
		helper.succeed();
	}

	/** The owner's plain use (not sneaking) gets the view, not the restore (also with the compass in his hand); strangers see the same. */
	@GameTest
	@SuppressWarnings("removal")
	public void ownerPlainUseOpensTheView(GameTestHelper helper) {
		MinecraftServer server = helper.getLevel().getServer();
		TestUtil.Connected o = ObeliskTestUtil.survivor(helper, 3.5, 1, 3.5);
		ServerPlayer fresh = null;
		try {
			Grave grave = death(helper, o.player());
			fresh = server.getPlayerList().respawn(o.player(), false, Entity.RemovalReason.KILLED);
			Vec3 at = helper.absoluteVec(new Vec3(2.5, 1, 2.5));
			fresh.snapTo(at.x, at.y, at.z);
			fresh.getInventory().setSelectedSlot(8);
			fresh.getInventory().setItem(8, new ItemStack(Items.COMPASS));
			fresh.setShiftKeyDown(false);
			use(fresh, grave.getLocation().blockPos());
			helper.assertTrue(fresh.containerMenu instanceof GraveMenu, "the view is open");
			helper.assertTrue(fresh.getInventory().getItem(8).is(Items.COMPASS), "his compass is untouched");
			helper.assertValueEqual(held(fresh, Items.DIAMOND), 0, Component.literal("nothing restored"));
			helper.assertValueEqual(ObeliskTestUtil.counts(grave).get(Items.DIAMOND), 3, Component.literal("still inside"));
		} finally {
			ServerPlayer last = fresh != null ? fresh : o.player();
			last.setShiftKeyDown(false);
			ObeliskTestUtil.dispose(server, last);
			last.getInventory().clearContent();
			server.getPlayerList().remove(last);
		}
		helper.succeed();
	}

	/**
	 * A creative owner with a full inventory: nothing is deleted (Inventory.add would delete the overflow for him); what
	 * does not fit stays inside the obelisk, which stays until it is empty.
	 */
	@GameTest
	@SuppressWarnings("removal")
	public void creativeOwnerWithAFullInventory(GameTestHelper helper) {
		MinecraftServer server = helper.getLevel().getServer();
		TestUtil.Connected o = ObeliskTestUtil.survivor(helper, 3.5, 1, 3.5);
		ServerPlayer fresh = null;
		try {
			Grave grave = death(helper, o.player());
			fresh = server.getPlayerList().respawn(o.player(), false, Entity.RemovalReason.KILLED);
			Vec3 at = helper.absoluteVec(new Vec3(2.5, 1, 2.5));
			fresh.snapTo(at.x, at.y, at.z);
			fresh.setGameMode(GameType.CREATIVE);
			for (int i = 0; i < 36; i++) fresh.getInventory().setItem(i, ObeliskTestUtil.stack(Items.COBBLESTONE, 64));
			fresh.setItemSlot(EquipmentSlot.HEAD, new ItemStack(Items.GOLDEN_HELMET));
			fresh.setItemSlot(EquipmentSlot.OFFHAND, new ItemStack(Items.LEVER));
			fresh.setShiftKeyDown(true);
			use(fresh, grave.getLocation().blockPos());
			var inside = ObeliskTestUtil.counts(grave);
			helper.assertValueEqual(inside.get(Items.DIAMOND), 3, Component.literal("diamonds kept inside"));
			helper.assertValueEqual(inside.get(Items.COAL), 20, Component.literal("coal kept inside"));
			helper.assertValueEqual(inside.get(Items.IRON_HELMET), 1, Component.literal("the helmet kept inside: his head slot is taken"));
			helper.assertValueEqual(inside.get(Items.SHIELD), 1, Component.literal("the shield kept inside: his offhand is taken"));
			helper.assertFalse(grave.isRemoved(), "the obelisk stays until it is empty");
			helper.assertValueEqual(held(fresh, Items.COBBLESTONE), 36 * 64, Component.literal("his own stacks are untouched"));
			// one free slot: one stack goes out, the rest stays
			fresh.getInventory().setItem(20, ItemStack.EMPTY);
			use(fresh, grave.getLocation().blockPos());
			int diamonds = held(fresh, Items.DIAMOND);
			int coal = held(fresh, Items.COAL);
			var rest = ObeliskTestUtil.counts(grave);
			helper.assertValueEqual(diamonds + rest.getOrDefault(Items.DIAMOND, 0), 3, Component.literal("no diamond is lost"));
			helper.assertValueEqual(coal + rest.getOrDefault(Items.COAL, 0), 20, Component.literal("no coal is lost"));
			helper.assertTrue(diamonds + coal > 0 && !(diamonds > 0 && coal > 0), "exactly one of the two stacks went into the one free slot");
		} finally {
			ServerPlayer last = fresh != null ? fresh : o.player();
			ObeliskTestUtil.dispose(server, last);
			last.getInventory().clearContent();
			server.getPlayerList().remove(last);
		}
		helper.succeed();
	}

	// ----- Two openers in one tick

	/** Two players take one stack in the same tick: it goes to the first, the second finds the slot empty; no duplicate. */
	@GameTest
	public void twoPlayersTakeOneStack(GameTestHelper helper) {
		TestUtil.Connected o = ObeliskTestUtil.survivor(helper, 3.5, 1, 3.5);
		TestUtil.Connected a = stranger(helper, "Аня");
		TestUtil.Connected b = stranger(helper, "Боря");
		try {
			Grave grave = death(helper, o.player());
			BlockPos lower = grave.getLocation().blockPos();
			use(a.player(), lower);
			use(b.player(), lower);
			AbstractContainerMenu ma = a.player().containerMenu;
			AbstractContainerMenu mb = b.player().containerMenu;
			int slot = 0;
			while (!ma.getSlot(slot).hasItem() || !ma.getSlot(slot).getItem().is(Items.COAL)) slot++;
			ma.clicked(slot, 0, ContainerInput.PICKUP, a.player());
			mb.clicked(slot, 0, ContainerInput.PICKUP, b.player());
			helper.assertValueEqual(ma.getCarried().getCount(), 20, Component.literal("the first took the stack"));
			helper.assertTrue(mb.getCarried().isEmpty(), "the second took nothing");
			// and by shift-click
			int slot2 = 0;
			while (!ma.getSlot(slot2).hasItem() || !ma.getSlot(slot2).getItem().is(Items.DIAMOND)) slot2++;
			mb.clicked(slot2, 0, ContainerInput.QUICK_MOVE, b.player());
			ma.clicked(slot2, 0, ContainerInput.QUICK_MOVE, a.player());
			helper.assertValueEqual(held(b.player(), Items.DIAMOND) + held(a.player(), Items.DIAMOND), 3, Component.literal("one set of diamonds exists, not two"));
			helper.assertValueEqual(held(a.player(), Items.DIAMOND), 0, Component.literal("the second to click got none"));
		} finally {
			o.leave();
			a.leave();
			b.leave();
		}
		helper.succeed();
	}

	/** The block entity is bound to the record and keeps the display fields for the client. */
	@GameTest
	public void blockEntityHoldsTheIdAndDisplayFields(GameTestHelper helper) {
		TestUtil.Connected o = ObeliskTestUtil.survivor(helper, 3.5, 1, 3.5);
		try {
			Grave grave = death(helper, o.player());
			ServerLevel level = helper.getLevel();
			var entity = level.getBlockEntity(grave.getLocation().blockPos());
			helper.assertTrue(entity instanceof eu.pb4.graves.registry.GraveBlockEntity, "a block entity in the lower half");
			var be = (eu.pb4.graves.registry.GraveBlockEntity) entity;
			helper.assertValueEqual(be.getGraveId(), grave.getId(), Component.literal("the id"));
			helper.assertValueEqual(be.getOwnerName(), o.player().getGameProfile().name(), Component.literal("owner name"));
			helper.assertFalse(be.getDeathCause().getString().isEmpty(), "a death cause for the faces");
			helper.assertTrue(level.getBlockEntity(grave.getLocation().blockPos().above()) == null, "the upper half has none");
			helper.assertTrue(be.getUpdatePacket() != null, "it syncs to clients");
			// no stacks in the entity's own data: a lost entity loses nothing
			var saved = be.saveCustomOnly(level.registryAccess());
			helper.assertFalse(saved.toString().contains("diamond"), "the entity never holds stacks");
			helper.assertTrue(level.getBlockState(grave.getLocation().blockPos()).is(GravesRegistry.GRAVE_BLOCK), "the block");
		} finally {
			o.leave();
		}
		helper.succeed();
	}

	/**
	 * The put-back finds its column blocked (an admin's stone in the upper half): the record moves to the next free column
	 * and the half that still stands at the old one goes with it, so no unbreakable orphan stays behind.
	 */
	@GameTest
	public void relocationClearsTheOldHalf(GameTestHelper helper) {
		MinecraftServer server = helper.getLevel().getServer();
		TestUtil.Connected o = ObeliskTestUtil.survivor(helper, 3.5, 1, 3.5);
		try {
			Grave grave = death(helper, o.player());
			ServerLevel level = helper.getLevel();
			BlockPos old = grave.getLocation().blockPos();
			level.setBlock(old.above(), Blocks.STONE.defaultBlockState(), 3);
			// the per-second pass notices the missing half, the next tick moves the record
			for (int i = 0; i < 25 && grave.getLocation().blockPos().equals(old); i++) GraveManager.INSTANCE.tick(server);
			helper.assertFalse(grave.getLocation().blockPos().equals(old), "the record moved to a free column");
			helper.assertTrue(grave.hasBlocks(level), "its blocks stand at the new column");
			helper.assertFalse(level.getBlockState(old).is(GravesRegistry.GRAVE_BLOCK), "the old lower half is gone");
			helper.assertTrue(level.getBlockState(old.above()).is(Blocks.STONE), "the admin's stone is untouched");
			helper.assertTrue(GravesApi.getGraveAtCell(level.dimension().identifier(), old).isEmpty(), "no record at the old column");
			helper.assertValueEqual(ObeliskTestUtil.counts(grave).getOrDefault(Items.DIAMOND, 0), 3, Component.literal("the stacks moved with it"));
			helper.assertValueEqual(ObeliskTestUtil.onGround(helper), 0, Component.literal("nothing dropped"));
		} finally {
			o.leave();
		}
		helper.succeed();
	}

	/**
	 * Both halves vanish and a second death takes the freed column before the manager puts the first one back: the first
	 * moves on, and clearing its old column never touches the second record's blocks.
	 */
	@GameTest
	public void relocationNeverTouchesAnotherRecord(GameTestHelper helper) {
		MinecraftServer server = helper.getLevel().getServer();
		TestUtil.Connected a = ObeliskTestUtil.survivor(helper, 3.5, 1, 3.5);
		TestUtil.Connected b = ObeliskTestUtil.survivor(helper, 3.5, 1, 3.5);
		try {
			Grave first = death(helper, a.player());
			ServerLevel level = helper.getLevel();
			BlockPos lower = first.getLocation().blockPos();
			level.setBlock(lower.above(), Blocks.AIR.defaultBlockState(), 3);
			level.setBlock(lower, Blocks.AIR.defaultBlockState(), 3);
			Grave second = death(helper, b.player());
			helper.assertValueEqual(second.getLocation().blockPos(), lower, Component.literal("the second took the freed column"));
			GraveManager.INSTANCE.tick(server);
			helper.assertFalse(first.getLocation().blockPos().equals(lower), "the first moved to another column");
			helper.assertTrue(first.hasBlocks(level), "the first stands again");
			helper.assertTrue(second.hasBlocks(level), "the second's blocks were not touched");
			helper.assertTrue(GravesApi.getGraveAtCell(level.dimension().identifier(), lower.above()).orElse(null) == second, "the second still owns the old column");
			helper.assertValueEqual(ObeliskTestUtil.counts(first).getOrDefault(Items.DIAMOND, 0), 3, Component.literal("the first keeps its stacks"));
			helper.assertValueEqual(ObeliskTestUtil.counts(second).getOrDefault(Items.DIAMOND, 0), 3, Component.literal("the second keeps its stacks"));
		} finally {
			a.leave();
			b.leave();
		}
		helper.succeed();
	}

	/** A block with no record (a lost graves.dat) does nothing and says so in the log once; it is kept for an admin. */
	@GameTest
	public void aBlockWithoutARecordIsKept(GameTestHelper helper) {
		ServerLevel level = helper.getLevel();
		BlockPos lower = helper.absolutePos(new BlockPos(3, 0, 3));
		BlockState base = GravesRegistry.GRAVE_BLOCK.defaultBlockState();
		level.setBlock(lower, base.setValue(BlockStateProperties.DOUBLE_BLOCK_HALF, DoubleBlockHalf.LOWER), 3);
		level.setBlock(lower.above(), base.setValue(BlockStateProperties.DOUBLE_BLOCK_HALF, DoubleBlockHalf.UPPER), 3);
		TestUtil.Connected s = stranger(helper, "Аня");
		try {
			ServerPlayer who = s.player();
			helper.assertValueEqual(use(who, lower.above()), InteractionResult.SUCCESS_SERVER, Component.literal("the use is taken and does nothing"));
			helper.assertTrue(!(who.containerMenu instanceof GraveMenu), "no view");
			helper.assertFalse(GraveBlock.reportMissingRecord(level, lower), "the column was already reported by that use");
			helper.assertTrue(level.getBlockState(lower).is(GravesRegistry.GRAVE_BLOCK) && level.getBlockState(lower.above()).is(GravesRegistry.GRAVE_BLOCK), "both halves are kept");
		} finally {
			s.leave();
			eu.pb4.graves.grave.Grave.removeBlocks(level, lower);
		}
		helper.succeed();
	}

	/** The seam on its own (no vanilla in front of it) answers both halves too. */
	@GameTest
	public void theSeamAnswersBothHalves(GameTestHelper helper) {
		TestUtil.Connected o = ObeliskTestUtil.survivor(helper, 3.5, 1, 3.5);
		TestUtil.Connected s = stranger(helper, "Боря");
		try {
			Grave grave = death(helper, o.player());
			BlockPos lower = grave.getLocation().blockPos();
			helper.assertValueEqual(useSeam(s.player(), lower), InteractionResult.SUCCESS_SERVER, Component.literal("lower half"));
			helper.assertTrue(s.player().containerMenu instanceof GraveMenu, "the view is open");
			s.player().closeContainer();
			helper.assertValueEqual(useSeam(s.player(), lower.above()), InteractionResult.SUCCESS_SERVER, Component.literal("upper half"));
			helper.assertTrue(s.player().containerMenu instanceof GraveMenu, "the view is open again");
		} finally {
			o.leave();
			s.leave();
		}
		helper.succeed();
	}

	/** Removing the block by a command keeps the record and the stacks: the block comes back (the manager puts it back). */
	@GameTest
	public void aSilentReplacementKeepsTheStacks(GameTestHelper helper) {
		MinecraftServer server = helper.getLevel().getServer();
		TestUtil.Connected o = ObeliskTestUtil.survivor(helper, 3.5, 1, 3.5);
		try {
			Grave grave = death(helper, o.player());
			ServerLevel level = helper.getLevel();
			BlockPos lower = grave.getLocation().blockPos();
			level.setBlock(lower.above(), net.minecraft.world.level.block.Blocks.AIR.defaultBlockState(), 3);
			level.setBlock(lower, net.minecraft.world.level.block.Blocks.AIR.defaultBlockState(), 3);
			helper.assertFalse(grave.isRemoved(), "the record stays");
			helper.assertValueEqual(ObeliskTestUtil.counts(grave).get(Items.DIAMOND), 3, Component.literal("with its stacks"));
			helper.assertValueEqual(ObeliskTestUtil.onGround(helper), 0, Component.literal("nothing dropped"));
			GraveManager.INSTANCE.tick(server);
			helper.assertTrue(grave.hasBlocks(level), "the block is back");
		} finally {
			o.leave();
		}
		helper.succeed();
	}
}
