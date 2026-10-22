package dev.veldar.test;

import java.util.List;
import java.util.Objects;
import java.util.Optional;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Holder;
import net.minecraft.core.NonNullList;
import net.minecraft.core.component.DataComponentType;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.players.NameAndId;
import net.minecraft.util.ProblemReporter;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.decoration.ItemFrame;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.inventory.AnvilMenu;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.inventory.ContainerLevelAccess;
import net.minecraft.world.inventory.GrindstoneMenu;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.BundleContents;
import net.minecraft.world.item.component.ItemContainerContents;
import net.minecraft.world.item.enchantment.Enchantment;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.item.enchantment.ItemEnchantments;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.level.storage.TagValueInput;
import net.minecraft.world.level.storage.TagValueOutput;

import net.fabricmc.fabric.api.entity.FakePlayer;
import net.fabricmc.fabric.api.gametest.v1.GameTest;

import dev.veldar.artifact.ArtifactMemory;
import dev.veldar.artifact.Notch;
import dev.veldar.artifact.Notches;
import dev.veldar.item.VeldarComponents;
import dev.veldar.memory.MemoryCounter;

// An artifact instance survives every vanilla path that keeps its stack: saves, network, death, frames, containers
public class PersistenceGameTest {
	@GameTest
	public void stackNbtAndNetwork(GameTestHelper helper) {
		NameAndId owner = TestUtil.player();
		ItemStack sword = TestUtil.framed(helper, Items.DIAMOND_SWORD, owner);
		sword.set(VeldarComponents.MEMORY, ArtifactMemory.EMPTY.bump(MemoryCounter.KILLS, 7));
		ItemStack bow = TestUtil.framed(helper, Items.BOW, owner);
		bow.set(VeldarComponents.MEMORY, ArtifactMemory.EMPTY.bump(MemoryCounter.KILLS, 2).bump("s2_counter", 1));
		ItemStack plain = new ItemStack(Items.IRON_SWORD);
		plain.set(VeldarComponents.NOTCHES, Notches.EMPTY.add(Notch.issued(owner, 3)));
		for (ItemStack stack : List.of(sword, bow, plain)) {
			TestUtil.assertSame(helper, stack, TestUtil.roundTripNbt(helper, stack), "nbt " + stack.getItem());
			TestUtil.assertSame(helper, stack, TestUtil.roundTripNet(helper, stack), "net " + stack.getItem());
		}
		helper.assertFalse(TestUtil.roundTripNbt(helper, plain).has(VeldarComponents.ARTIFACT), "notches alone do not make an artifact");
		helper.succeed();
	}

	@GameTest
	public void playerSaveLoad(GameTestHelper helper) {
		Loadout l = Loadout.of(helper);
		FakePlayer a = TestUtil.fakePlayer(helper, GameType.SURVIVAL);
		l.equip(a);
		TagValueOutput out = TagValueOutput.createWithContext(ProblemReporter.DISCARDING, TestUtil.regs(helper));
		a.saveWithoutId(out);
		CompoundTag tag = out.buildResult();
		FakePlayer b = TestUtil.fakePlayer(helper, GameType.SURVIVAL);
		b.load(TagValueInput.create(ProblemReporter.DISCARDING, TestUtil.regs(helper), tag));
		l.assertOn(helper, b, "after load");
		helper.succeed();
	}

	@GameTest
	@SuppressWarnings("removal") // the mock player is the only ServerPlayer that PlayerList.respawn accepts here
	public void deathKeepInventory(GameTestHelper helper) {
		MinecraftServer server = helper.getLevel().getServer();
		GameRules rules = server.getGameRules();
		boolean before = rules.get(GameRules.KEEP_INVENTORY);
		Loadout l = Loadout.of(helper);
		ServerPlayer player = helper.makeMockServerPlayerInLevel();
		l.equip(player);
		ServerPlayer fresh = null;
		try {
			rules.set(GameRules.KEEP_INVENTORY, true, server);
			fresh = server.getPlayerList().respawn(player, false, Entity.RemovalReason.KILLED);
			helper.assertTrue(fresh != player, "respawn makes a new player");
			l.assertOn(helper, fresh, "after respawn");
		} finally {
			rules.set(GameRules.KEEP_INVENTORY, before, server);
			// The mock player and its respawned copy join the real player list: leave nobody behind
			ServerPlayer listed = fresh != null ? fresh : player;
			listed.getInventory().clearContent();
			server.getPlayerList().remove(listed);
		}
		helper.assertTrue(server.getPlayerList().getPlayer(player.getUUID()) == null, "respawned mock player removed from the player list");
		helper.succeed();
	}

	@GameTest
	public void endExitKeepsInventory(GameTestHelper helper) {
		Loadout l = Loadout.of(helper);
		FakePlayer old = TestUtil.fakePlayer(helper, GameType.SURVIVAL);
		l.equip(old);
		FakePlayer fresh = TestUtil.fakePlayer(helper, GameType.SURVIVAL);
		fresh.restoreFrom(old, true);
		l.assertOn(helper, fresh, "after restoreFrom(alive)");
		helper.succeed();
	}

	@GameTest
	public void deathDrop(GameTestHelper helper) {
		ItemStack sword = TestUtil.framed(helper, Items.DIAMOND_SWORD, TestUtil.player());
		FakePlayer p = TestUtil.fakePlayer(helper, GameType.SURVIVAL);
		p.getInventory().setItem(0, sword.copy());
		p.getInventory().dropAll();
		ItemEntity dropped = findDrop(helper, sword, new BlockPos(2, 1, 2));
		TagValueOutput out = TagValueOutput.createWithContext(ProblemReporter.DISCARDING, TestUtil.regs(helper));
		dropped.saveWithoutId(out);
		ItemEntity loaded = new ItemEntity(EntityTypes.ITEM, helper.getLevel());
		loaded.load(TagValueInput.create(ProblemReporter.DISCARDING, TestUtil.regs(helper), out.buildResult()));
		TestUtil.assertSame(helper, sword, loaded.getItem(), "item entity after load");
		dropped.discard();
		helper.succeed();
	}

	@GameTest
	public void anvilKeepsFirstInput(GameTestHelper helper) {
		ItemStack sword = TestUtil.framed(helper, Items.DIAMOND_SWORD, TestUtil.player());
		sword.set(VeldarComponents.MEMORY, ArtifactMemory.EMPTY.bump(MemoryCounter.KILLS, 4));
		FakePlayer p = TestUtil.fakePlayer(helper, GameType.SURVIVAL);
		ContainerLevelAccess access = ContainerLevelAccess.create(helper.getLevel(), helper.absolutePos(new BlockPos(1, 1, 1)));

		ItemStack book = new ItemStack(Items.ENCHANTED_BOOK);
		ItemEnchantments.Mutable stored = new ItemEnchantments.Mutable(ItemEnchantments.EMPTY);
		stored.set(enchantment(helper, Enchantments.SHARPNESS), 1);
		book.set(DataComponents.STORED_ENCHANTMENTS, stored.toImmutable());
		AnvilMenu withBook = new AnvilMenu(0, p.getInventory(), access);
		withBook.getSlot(AnvilMenu.INPUT_SLOT).set(sword.copy());
		withBook.getSlot(AnvilMenu.ADDITIONAL_SLOT).set(book);
		ItemStack enchanted = withBook.getSlot(AnvilMenu.RESULT_SLOT).getItem();
		helper.assertFalse(enchanted.isEmpty(), "book result");
		helper.assertTrue(enchanted.getEnchantments().getLevel(enchantment(helper, Enchantments.SHARPNESS)) == 1, "sharpness applied");
		assertKeepsComponents(helper, sword, enchanted, "anvil with a book");

		AnvilMenu rename = new AnvilMenu(1, p.getInventory(), access);
		rename.getSlot(AnvilMenu.INPUT_SLOT).set(sword.copy());
		rename.setItemName("Клинок");
		ItemStack renamed = rename.getSlot(AnvilMenu.RESULT_SLOT).getItem();
		helper.assertFalse(renamed.isEmpty(), "rename result");
		helper.assertValueEqual("Клинок", renamed.getHoverName().getString(), Component.literal("new name"));
		assertKeepsComponents(helper, sword, renamed, "anvil rename");
		helper.succeed();
	}

	@GameTest
	public void grindstoneKeepsSingle(GameTestHelper helper) {
		ItemStack sword = TestUtil.framed(helper, Items.DIAMOND_SWORD, TestUtil.player());
		sword.set(VeldarComponents.MEMORY, ArtifactMemory.EMPTY.bump(MemoryCounter.KILLS, 4));
		sword.enchant(enchantment(helper, Enchantments.SHARPNESS), 3);
		FakePlayer p = TestUtil.fakePlayer(helper, GameType.SURVIVAL);
		GrindstoneMenu menu = new GrindstoneMenu(0, p.getInventory(),
			ContainerLevelAccess.create(helper.getLevel(), helper.absolutePos(new BlockPos(1, 1, 1))));
		menu.getSlot(GrindstoneMenu.INPUT_SLOT).set(sword.copy());
		ItemStack result = menu.getSlot(GrindstoneMenu.RESULT_SLOT).getItem();
		helper.assertFalse(result.isEmpty(), "grindstone result");
		helper.assertTrue(result.getEnchantments().isEmpty(), "enchantments removed");
		assertKeepsComponents(helper, sword, result, "grindstone single input");
		helper.succeed();
	}

	@GameTest
	public void itemFrameRoundTrip(GameTestHelper helper) {
		ItemStack sword = TestUtil.framed(helper, Items.DIAMOND_SWORD, TestUtil.player());
		ServerLevel level = helper.getLevel();
		BlockPos at = new BlockPos(3, 2, 3);
		ItemFrame frame = new ItemFrame(level, helper.absolutePos(at), Direction.NORTH);
		frame.setItem(sword.copy());
		TagValueOutput out = TagValueOutput.createWithContext(ProblemReporter.DISCARDING, TestUtil.regs(helper));
		frame.saveWithoutId(out);
		ItemFrame loaded = new ItemFrame(EntityTypes.ITEM_FRAME, level);
		loaded.load(TagValueInput.create(ProblemReporter.DISCARDING, TestUtil.regs(helper), out.buildResult()));
		TestUtil.assertSame(helper, sword, loaded.getItem(), "frame after load");

		FakePlayer p = TestUtil.fakePlayer(helper, GameType.SURVIVAL);
		loaded.dropItem(level, p);
		ItemEntity dropped = findDrop(helper, sword, at);
		TestUtil.itemsNear(helper, at, 3).forEach(Entity::discard);
		helper.assertTrue(dropped.isRemoved(), "cleaned up");
		helper.succeed();
	}

	@GameTest
	public void containerItemRoundTrip(GameTestHelper helper) {
		NameAndId owner = TestUtil.player();
		ItemStack sword = TestUtil.framed(helper, Items.DIAMOND_SWORD, owner);
		ItemStack bow = TestUtil.framed(helper, Items.BOW, owner);

		ItemStack shulker = new ItemStack(Items.SHULKER_BOX);
		shulker.set(DataComponents.CONTAINER, ItemContainerContents.fromItems(List.of(sword.copy())));
		ItemStack bundle = new ItemStack(Items.BUNDLE);
		BundleContents.Mutable contents = BundleContents.EMPTY.asMutable();
		helper.assertValueEqual(1, contents.tryInsert(bow.copy()), Component.literal("bow inserted into the bundle"));
		bundle.set(DataComponents.BUNDLE_CONTENTS, contents.toImmutable());

		for (ItemStack copy : List.of(TestUtil.roundTripNbt(helper, shulker), TestUtil.roundTripNet(helper, shulker))) {
			TestUtil.assertSame(helper, shulker, copy, "shulker box");
			NonNullList<ItemStack> slots = NonNullList.withSize(27, ItemStack.EMPTY);
			copy.get(DataComponents.CONTAINER).copyInto(slots);
			TestUtil.assertSame(helper, sword, slots.getFirst(), "sword out of the shulker box");
		}
		for (ItemStack copy : List.of(TestUtil.roundTripNbt(helper, bundle), TestUtil.roundTripNet(helper, bundle))) {
			TestUtil.assertSame(helper, bundle, copy, "bundle");
			Optional<ItemStack> inside = copy.get(DataComponents.BUNDLE_CONTENTS).itemCopies().findFirst();
			helper.assertTrue(inside.isPresent(), "bundle not empty");
			TestUtil.assertSame(helper, bow, inside.get(), "bow out of the bundle");
		}
		helper.succeed();
	}

	@GameTest
	public void cloneKeepsUuid(GameTestHelper helper) {
		ItemStack sword = TestUtil.framed(helper, Items.DIAMOND_SWORD, TestUtil.player());
		FakePlayer p = TestUtil.fakePlayer(helper, GameType.CREATIVE);
		p.getInventory().setItem(0, sword.copy());
		p.inventoryMenu.clicked(36, 2, ContainerInput.CLONE, p);
		ItemStack carried = p.inventoryMenu.getCarried();
		helper.assertFalse(carried.isEmpty(), "middle click cloned the stack");
		helper.assertValueEqual(sword.get(VeldarComponents.ARTIFACT).instance(), carried.get(VeldarComponents.ARTIFACT).instance(),
			Component.literal("clone keeps the instance UUID"));
		p.inventoryMenu.setCarried(ItemStack.EMPTY);
		helper.succeed();
	}

	private static Holder<Enchantment> enchantment(GameTestHelper helper, net.minecraft.resources.ResourceKey<Enchantment> key) {
		return TestUtil.regs(helper).lookupOrThrow(Registries.ENCHANTMENT).getOrThrow(key);
	}

	private static void assertKeepsComponents(GameTestHelper helper, ItemStack expected, ItemStack actual, String what) {
		helper.assertTrue(actual.has(VeldarComponents.ARTIFACT), what + ": artifact present");
		for (DataComponentType<?> type : List.of(VeldarComponents.ARTIFACT, VeldarComponents.MEMORY, VeldarComponents.NOTCHES)) {
			helper.assertTrue(Objects.equals(expected.get(type), actual.get(type)), what + ": " + type + " " + expected.get(type) + " -> " + actual.get(type));
		}
	}

	private static ItemEntity findDrop(GameTestHelper helper, ItemStack expected, BlockPos near) {
		for (ItemEntity e : TestUtil.itemsNear(helper, near, 4)) {
			if (TestUtil.sameInstance(expected, e.getItem())) return e;
		}
		helper.fail("no dropped item entity holds " + TestUtil.describe(expected));
		throw new IllegalStateException();
	}

	// Framed stacks in the main inventory, an armor slot and the offhand
	private record Loadout(ItemStack sword, ItemStack helmet, ItemStack spyglass) {
		static Loadout of(GameTestHelper helper) {
			NameAndId owner = TestUtil.player();
			ItemStack sword = TestUtil.framed(helper, Items.DIAMOND_SWORD, owner);
			sword.set(VeldarComponents.MEMORY, ArtifactMemory.EMPTY.bump(MemoryCounter.KILLS, 51));
			return new Loadout(sword, TestUtil.framed(helper, Items.NETHERITE_HELMET, owner), TestUtil.framed(helper, Items.SPYGLASS, owner));
		}

		void equip(ServerPlayer p) {
			p.getInventory().setItem(5, sword.copy());
			p.setItemSlot(EquipmentSlot.HEAD, helmet.copy());
			p.setItemSlot(EquipmentSlot.OFFHAND, spyglass.copy());
		}

		void assertOn(GameTestHelper helper, ServerPlayer p, String when) {
			TestUtil.assertSame(helper, sword, p.getInventory().getItem(5), when + ": inventory");
			TestUtil.assertSame(helper, helmet, p.getItemBySlot(EquipmentSlot.HEAD), when + ": helmet");
			TestUtil.assertSame(helper, spyglass, p.getItemBySlot(EquipmentSlot.OFFHAND), when + ": offhand");
		}
	}
}
