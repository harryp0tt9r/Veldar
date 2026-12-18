package dev.veldar.test;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.protocol.game.ServerboundPlayerLoadedPacket;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.ExperienceOrb;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.GameType;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import eu.pb4.graves.GravesApi;
import eu.pb4.graves.event.PlayerGraveCreationEvent;
import eu.pb4.graves.grave.Grave;
import eu.pb4.graves.grave.GraveManager;
import eu.pb4.graves.grave.GraveRemoval;
import eu.pb4.graves.grave.PositionedItemStack;
import eu.pb4.graves.other.Location;
import eu.pb4.graves.other.VanillaInventoryMask;

/**
 * The test seam of the death obelisk (0.2.7). A connected test player is opted out of the obelisk by default, so the
 * old tests that kill players keep their vanilla drops and no obelisk drains anyone nearby; a test of the obelisk opts
 * its player in. The opt-out is a set of player ids (tests run in parallel: never a global switch), cleared when the
 * player leaves, and obelisks owned by the player go with him.
 */
public final class ObeliskTestUtil {
	private static final Set<UUID> OPTED_OUT = ConcurrentHashMap.newKeySet();

	static {
		PlayerGraveCreationEvent.EVENT.register(player ->
			OPTED_OUT.contains(player.getUUID()) ? PlayerGraveCreationEvent.CreationResult.BLOCK_SILENT : PlayerGraveCreationEvent.CreationResult.ALLOW);
	}

	private ObeliskTestUtil() {
	}

	// Called by connect(): the old death tests see vanilla deaths
	static void optOut(ServerPlayer player) {
		OPTED_OUT.add(player.getUUID());
	}

	/** This player's death makes an obelisk (the tests of the obelisk). */
	public static void optIn(ServerPlayer player) {
		OPTED_OUT.remove(player.getUUID());
	}

	/** The player is gone: his opt-out and every obelisk he owns (stacks inside are dropped from the record, not onto the ground). */
	static void dispose(MinecraftServer server, ServerPlayer player) {
		OPTED_OUT.remove(player.getUUID());
		for (Grave grave : GravesApi.getGravesOf(player.getUUID())) clear(server, grave);
	}

	/** Removes an obelisk and its block without dropping anything. */
	public static void clear(MinecraftServer server, Grave grave) {
		grave.getItems().clear();
		grave.destroyGrave(server, GraveRemoval.EMPTIED);
	}

	/**
	 * A record with these stacks and no block yet, as a death far from every player leaves it (the chunk is not loaded): created
	 * at this game time, owned by this player (his leaving takes it). For the tests of the record, the time and the unloaded chunk.
	 */
	static Grave record(ServerLevel level, ServerPlayer owner, BlockPos lower, long gameTime, ItemStack... stacks) {
		return build(level, owner, lower, 0, gameTime, stacks);
	}

	private static Grave build(ServerLevel level, ServerPlayer owner, BlockPos lower, int xp, long gameTime, ItemStack... stacks) {
		List<PositionedItemStack> entries = new java.util.ArrayList<>();
		for (int i = 0; i < stacks.length; i++) entries.add(new PositionedItemStack(stacks[i], i, VanillaInventoryMask.INSTANCE, null));
		Grave grave = Grave.create(GraveManager.INSTANCE, owner, new Location(level.dimension().identifier(), lower.immutable()), xp,
			net.minecraft.network.chat.Component.literal("тест"), false, entries, gameTime);
		GraveManager.INSTANCE.add(grave);
		return grave;
	}

	/** As make, with this much XP stored in it (the owner's death paid it in). */
	static Grave makeWithXp(ServerLevel level, ServerPlayer owner, BlockPos lower, int xp, ItemStack... stacks) {
		Grave grave = build(level, owner, lower, xp, level.getServer().overworld().getGameTime(), stacks);
		if (!grave.placeBlocks(level)) throw new IllegalStateException("the obelisk's blocks were not placed at " + lower);
		return grave;
	}

	/** A standing obelisk (record and both halves) at this absolute cell, created now, with these stacks. */
	static Grave make(ServerLevel level, ServerPlayer owner, BlockPos lower, ItemStack... stacks) {
		return make(level, owner, lower, level.getServer().overworld().getGameTime(), stacks);
	}

	public static Grave make(ServerLevel level, ServerPlayer owner, BlockPos lower, long gameTime, ItemStack... stacks) {
		Grave grave = record(level, owner, lower, gameTime, stacks);
		if (!grave.placeBlocks(level)) throw new IllegalStateException("the obelisk's blocks were not placed at " + lower);
		return grave;
	}

	/** A cell far from the world's centre, in a chunk nobody loads: the same salt gives the same chunk, so each test takes its own. */
	static BlockPos far(int salt) {
		return new BlockPos(1_600_000 + salt * 64, 80, 1_600_000 + salt * 64);
	}

	/** What a test player carries: diamonds in the hotbar, coal in the main inventory, a helmet and a shield. */
	static void load(ServerPlayer p) {
		p.getInventory().setItem(0, stack(net.minecraft.world.item.Items.DIAMOND, 3));
		p.getInventory().setItem(12, stack(net.minecraft.world.item.Items.COAL, 20));
		p.setItemSlot(net.minecraft.world.entity.EquipmentSlot.HEAD, new ItemStack(net.minecraft.world.item.Items.IRON_HELMET));
		p.setItemSlot(net.minecraft.world.entity.EquipmentSlot.OFFHAND, new ItemStack(net.minecraft.world.item.Items.SHIELD));
	}

	/** A connected survival player of the obelisk tests at these coordinates of the structure; he must leave in the same step. */
	static TestUtil.Connected survivor(GameTestHelper helper, double x, double y, double z) {
		TestUtil.Connected c = TestUtil.connect(helper);
		ServerPlayer player = c.player();
		optIn(player);
		player.setGameMode(GameType.SURVIVAL);
		// A joined player takes no damage until its client reports the world loaded
		player.connection.handleAcceptPlayerLoad(new ServerboundPlayerLoadedPacket());
		Vec3 at = helper.absoluteVec(new Vec3(x, y, z));
		player.snapTo(at.x, at.y, at.z);
		return c;
	}

	/** A lethal hit on a player of the module's own kind of death: generic damage, no totem, nothing saves him. */
	static void die(ServerPlayer player) {
		player.setHealth(1.0F);
		RescueScene.hit(player, player.level().damageSources().generic(), 1000.0F);
	}

	/** The one obelisk this player owns, or a failure. */
	static Grave only(GameTestHelper helper, ServerPlayer owner) {
		List<Grave> graves = List.copyOf(GravesApi.getGravesOf(owner.getUUID()));
		helper.assertValueEqual(graves.size(), 1, net.minecraft.network.chat.Component.literal("obelisks of " + owner.getPlainTextName()));
		return graves.get(0);
	}

	/** Total count of every item in the record's stacks. */
	static Map<Item, Integer> counts(Grave grave) {
		Map<Item, Integer> counts = new HashMap<>();
		for (PositionedItemStack entry : grave.getItems()) {
			if (!entry.isEmpty()) counts.merge(entry.stack().getItem(), entry.stack().getCount(), Integer::sum);
		}
		return counts;
	}

	/** Item entities and XP orbs lying around the structure: nothing may ever lie there after a death. */
	static int onGround(GameTestHelper helper) {
		ServerLevel level = helper.getLevel();
		AABB area = area(helper);
		return level.getEntitiesOfClass(ItemEntity.class, area).size() + level.getEntitiesOfClass(ExperienceOrb.class, area).size();
	}

	private static AABB area(GameTestHelper helper) {
		return AABB.encapsulatingFullBlocks(helper.absolutePos(new BlockPos(-2, -2, -2)), helper.absolutePos(new BlockPos(10, 12, 10)));
	}

	/** Discards what lies around the structure (the stacks an opted-out death dropped). */
	static void clearGround(GameTestHelper helper) {
		AABB area = area(helper);
		for (ItemEntity item : helper.getLevel().getEntitiesOfClass(ItemEntity.class, area)) item.discard();
		for (ExperienceOrb orb : helper.getLevel().getEntitiesOfClass(ExperienceOrb.class, area)) orb.discard();
	}

	/** True when nothing is left on the player: every Inventory slot, the cursors and the 2x2 grid (the death compass of a new life is not a possession). */
	static boolean bare(ServerPlayer player) {
		for (int i = 0; i < player.getInventory().getContainerSize(); i++) {
			ItemStack stack = player.getInventory().getItem(i);
			if (!stack.isEmpty() && !dev.veldar.grave.ObeliskDeath.isCompass(stack)) return false;
		}
		if (!player.containerMenu.getCarried().isEmpty() || !player.inventoryMenu.getCarried().isEmpty()) return false;
		for (int i = 0; i < player.inventoryMenu.getCraftSlots().getContainerSize(); i++) {
			if (!player.inventoryMenu.getCraftSlots().getItem(i).isEmpty()) return false;
		}
		return true;
	}

	static ItemStack stack(Item item, int count) {
		return new ItemStack(item, count);
	}
}
