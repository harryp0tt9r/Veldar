package dev.veldar.test;

import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import net.minecraft.core.Holder;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.players.NameAndId;
import net.minecraft.tags.TagKey;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.RecipeHolder;
import net.minecraft.world.item.crafting.RecipeType;
import net.minecraft.world.item.crafting.SmithingRecipe;
import net.minecraft.world.item.crafting.SmithingRecipeInput;

import net.fabricmc.fabric.api.gametest.v1.GameTest;

import dev.veldar.Veldar;
import dev.veldar.artifact.ArtifactData;
import dev.veldar.artifact.ArtifactFactory;
import dev.veldar.artifact.ArtifactGroup;
import dev.veldar.artifact.ArtifactMemory;
import dev.veldar.artifact.ArtifactSchema;
import dev.veldar.artifact.Grant;
import dev.veldar.artifact.Notch;
import dev.veldar.artifact.Socket;
import dev.veldar.artifact.SocketRules;
import dev.veldar.artifact.VeldarSeason;
import dev.veldar.item.VeldarComponents;
import dev.veldar.item.VeldarTags;
import dev.veldar.master.MasterDef;
import dev.veldar.master.MasterItems;
import dev.veldar.master.Masters;
import dev.veldar.memory.MemoryCounter;
import dev.veldar.memory.MemoryRules;

// Framing a player artifact: socket rules from the tags, groups, refusal, smithing upgrade and the sleeping socket
public class FrameGameTest {
	private static final List<Socket> TWO = List.of(Socket.EMPTY, Socket.EMPTY);
	private static final List<Socket> THREE_DORMANT = List.of(Socket.EMPTY, Socket.EMPTY, Socket.DORMANT);
	private static final List<Socket> THREE_AWAKE = List.of(Socket.EMPTY, Socket.EMPTY, Socket.EMPTY);
	// The concept list plus diamond and netherite hoes and spears (A52)
	private static final List<Item> THREE_SOCKET_ITEMS = List.of(Items.NETHERITE_SWORD, Items.NETHERITE_PICKAXE, Items.NETHERITE_AXE,
		Items.NETHERITE_SHOVEL, Items.NETHERITE_HOE, Items.NETHERITE_SPEAR, Items.NETHERITE_HELMET, Items.NETHERITE_CHESTPLATE,
		Items.NETHERITE_LEGGINGS, Items.NETHERITE_BOOTS);
	private static final List<Item> TWO_SOCKET_ITEMS = List.of(Items.DIAMOND_SWORD, Items.DIAMOND_PICKAXE, Items.DIAMOND_AXE,
		Items.DIAMOND_SHOVEL, Items.DIAMOND_HOE, Items.DIAMOND_SPEAR, Items.DIAMOND_HELMET, Items.DIAMOND_CHESTPLATE, Items.DIAMOND_LEGGINGS,
		Items.DIAMOND_BOOTS, Items.BOW, Items.CROSSBOW, Items.SPYGLASS);

	@GameTest
	public void socketRules(GameTestHelper helper) {
		NameAndId owner = TestUtil.player();
		// The tags hold exactly the concept list, and every entry frames with its shape
		helper.assertValueEqual(Set.copyOf(THREE_SOCKET_ITEMS), tagMembers(VeldarTags.FRAME_THREE), Component.literal("three-socket tag"));
		helper.assertValueEqual(Set.copyOf(TWO_SOCKET_ITEMS), tagMembers(VeldarTags.FRAME_TWO), Component.literal("two-socket tag"));
		for (Item item : THREE_SOCKET_ITEMS) {
			helper.assertValueEqual(THREE_DORMANT, sockets(helper, item, owner), Component.literal("sockets of " + item));
		}
		for (Item item : TWO_SOCKET_ITEMS) {
			helper.assertValueEqual(TWO, sockets(helper, item, owner), Component.literal("sockets of " + item));
		}
		// Tridents and maces stay out (A52), and lower tiers of the frameable kinds
		for (Item item : List.of(Items.IRON_SWORD, Items.GOLDEN_HELMET, Items.TRIDENT, Items.MACE, Items.IRON_HOE, Items.GOLDEN_SPEAR,
				Items.IRON_SPEAR, Items.STICK)) {
			ItemStack stack = new ItemStack(item);
			helper.assertValueEqual(ArtifactFactory.Result.NOT_FRAMEABLE, ArtifactFactory.frame(stack, owner, 0), Component.literal("frame " + item));
			helper.assertFalse(stack.has(VeldarComponents.ARTIFACT) || stack.has(VeldarComponents.NOTCHES), item + " left untouched");
		}

		ItemStack framed = TestUtil.framed(helper, Items.DIAMOND_SWORD, owner);
		ArtifactData d = framed.get(VeldarComponents.ARTIFACT);
		helper.assertValueEqual(ArtifactSchema.CURRENT, d.schema(), Component.literal("schema"));
		helper.assertValueEqual(Optional.<Identifier>empty(), d.master(), Component.literal("no master id"));
		helper.assertValueEqual(0, d.stage(), Component.literal("stage"));
		helper.assertValueEqual(Optional.of(Grant.of(owner)), d.owner(), Component.literal("owner"));
		helper.assertTrue(d.allowed().isEmpty(), "nobody allowed");
		helper.assertValueEqual(1, d.accessRevision(), Component.literal("rev"));
		helper.assertValueEqual(VeldarSeason.CURRENT, d.season(), Component.literal("season"));
		List<Notch> notches = framed.get(VeldarComponents.NOTCHES).entries();
		helper.assertValueEqual(1, notches.size(), Component.literal("one notch"));
		Notch n = notches.getFirst();
		helper.assertValueEqual(Notch.FRAMED, n.kind(), Component.literal("notch kind"));
		helper.assertValueEqual(List.of(owner.name()), n.args(), Component.literal("notch args"));
		helper.assertValueEqual(Optional.of(owner.id()), n.who(), Component.literal("notch who"));
		helper.assertTrue(n.pinned(), "framed notch is pinned");
		helper.succeed();
	}

	@GameTest
	public void groups(GameTestHelper helper) {
		assertGroup(helper, Items.NETHERITE_SWORD, ArtifactGroup.WEAPON);
		assertGroup(helper, Items.BOW, ArtifactGroup.WEAPON);
		assertGroup(helper, Items.DIAMOND_AXE, ArtifactGroup.TOOL);
		assertGroup(helper, Items.NETHERITE_CHESTPLATE, ArtifactGroup.ARMOR);
		assertGroup(helper, Items.SPYGLASS, ArtifactGroup.SPECIAL);
		assertGroup(helper, Items.DIAMOND_SPEAR, ArtifactGroup.WEAPON);
		assertGroup(helper, Items.NETHERITE_SPEAR, ArtifactGroup.WEAPON);
		assertGroup(helper, Items.DIAMOND_HOE, ArtifactGroup.TOOL);
		assertGroup(helper, Items.NETHERITE_HOE, ArtifactGroup.TOOL);
		// Hoes and spears are frameable since A52; their memory follows the group
		helper.assertTrue(SocketRules.isFrameable(new ItemStack(Items.DIAMOND_SPEAR)), "diamond spear is frameable");
		helper.assertValueEqual(SocketRules.shape(new ItemStack(Items.NETHERITE_HOE)), 3, Component.literal("netherite hoe sockets"));
		helper.assertValueEqual(MemoryRules.def(new ItemStack(Items.NETHERITE_SPEAR)).orElseThrow().counter(), MemoryCounter.KILLS,
			Component.literal("spear memory"));
		helper.assertValueEqual(MemoryRules.def(new ItemStack(Items.DIAMOND_HOE)).orElseThrow().counter(), MemoryCounter.BLOCKS_MINED,
			Component.literal("hoe memory"));
		helper.assertTrue(ArtifactGroup.of(new ItemStack(Items.TRIDENT)).isPresent() && !SocketRules.isFrameable(new ItemStack(Items.TRIDENT)),
			"trident is classified but not frameable");
		helper.assertTrue(ArtifactGroup.of(new ItemStack(Items.STICK)).isEmpty(), "stick has no group");
		helper.assertValueEqual(MemoryCounter.KILLS, MemoryRules.def(new ItemStack(Items.DIAMOND_SWORD)).orElseThrow().counter(), Component.literal("weapon memory"));
		helper.assertValueEqual(MemoryCounter.HITS_TAKEN, MemoryRules.def(new ItemStack(Items.DIAMOND_BOOTS)).orElseThrow().counter(), Component.literal("armor memory"));
		helper.succeed();
	}

	@GameTest
	public void frameTwiceRefused(GameTestHelper helper) {
		ItemStack stack = TestUtil.framed(helper, Items.DIAMOND_SWORD, TestUtil.player());
		ArtifactData first = stack.get(VeldarComponents.ARTIFACT);
		helper.assertValueEqual(ArtifactFactory.Result.ALREADY_ARTIFACT, ArtifactFactory.frame(stack, TestUtil.player(), 5), Component.literal("second frame"));
		helper.assertValueEqual(first, stack.get(VeldarComponents.ARTIFACT), Component.literal("data unchanged"));
		helper.assertValueEqual(1, stack.get(VeldarComponents.NOTCHES).size(), Component.literal("no second notch"));

		// A master (its own item) refuses too, before frameability is even looked at
		MasterDef dryWind = Masters.byId(Veldar.id("dry_wind")).orElseThrow();
		ItemStack master = MasterItems.create(dryWind, TestUtil.regs(helper), new ArtifactData(ArtifactSchema.CURRENT, UUID.randomUUID(),
			Optional.of(dryWind.id()), 2, List.of(), first.owner(), List.of(), 1, VeldarSeason.CURRENT));
		ArtifactData masterData = master.get(VeldarComponents.ARTIFACT);
		helper.assertValueEqual(ArtifactFactory.Result.ALREADY_ARTIFACT, ArtifactFactory.frame(master, TestUtil.player(), 0), Component.literal("any artifact refuses"));
		helper.assertValueEqual(masterData, master.get(VeldarComponents.ARTIFACT), Component.literal("master data unchanged"));
		helper.succeed();
	}

	@GameTest
	public void upgradeKeepsData(GameTestHelper helper) {
		ItemStack diamond = TestUtil.framed(helper, Items.DIAMOND_SWORD, TestUtil.player());
		diamond.set(VeldarComponents.MEMORY, ArtifactMemory.EMPTY.bump(MemoryCounter.KILLS, 3));
		ItemStack netherite = upgrade(helper, diamond);
		helper.assertTrue(netherite.is(Items.NETHERITE_SWORD), "smithing gave a netherite sword");
		helper.assertValueEqual(diamond.get(VeldarComponents.ARTIFACT), netherite.get(VeldarComponents.ARTIFACT), Component.literal("artifact kept"));
		helper.assertValueEqual(diamond.get(VeldarComponents.MEMORY), netherite.get(VeldarComponents.MEMORY), Component.literal("memory kept"));
		helper.assertValueEqual(diamond.get(VeldarComponents.NOTCHES), netherite.get(VeldarComponents.NOTCHES), Component.literal("notches kept"));
		List<Socket> before = netherite.get(VeldarComponents.ARTIFACT).sockets();
		helper.assertValueEqual(TWO, before, Component.literal("still two sockets before normalise"));
		helper.assertValueEqual(THREE_DORMANT, SocketRules.normalise(netherite, before, MemoryRules.tier(netherite)),
			Component.literal("normalise at tier 0 appends a dormant socket"));
		helper.succeed();
	}

	@GameTest
	public void dormantFollowsTier(GameTestHelper helper) {
		ItemStack diamond = TestUtil.framed(helper, Items.DIAMOND_SWORD, TestUtil.player());
		int t1 = MemoryRules.def(diamond).orElseThrow().t1();
		diamond.set(VeldarComponents.MEMORY, ArtifactMemory.EMPTY.bump(MemoryCounter.KILLS, t1));
		ItemStack netherite = upgrade(helper, diamond);
		List<Socket> sockets = netherite.get(VeldarComponents.ARTIFACT).sockets();
		helper.assertValueEqual(1, MemoryRules.tier(netherite), Component.literal("tier 1"));
		List<Socket> awake = SocketRules.normalise(netherite, sockets, MemoryRules.tier(netherite));
		helper.assertValueEqual(THREE_AWAKE, awake, Component.literal("tier 1: third socket empty"));
		helper.assertValueEqual(THREE_DORMANT, SocketRules.normalise(netherite, sockets, 0), Component.literal("tier 0: third socket dormant"));
		helper.assertValueEqual(awake, SocketRules.normalise(netherite, awake, 1), Component.literal("idempotent at tier 1"));
		helper.assertValueEqual(THREE_DORMANT, SocketRules.normalise(netherite, THREE_DORMANT, 0), Component.literal("idempotent at tier 0"));
		helper.assertValueEqual(THREE_DORMANT, SocketRules.normalise(netherite, awake, 0), Component.literal("follows the tier down"));
		List<Socket> crystal = List.of(Socket.EMPTY, Socket.EMPTY, Socket.crystal(Veldar.id("amber")));
		helper.assertValueEqual(crystal, SocketRules.normalise(netherite, crystal, 0), Component.literal("a crystal is never touched"));
		List<Socket> four = List.of(Socket.EMPTY, Socket.EMPTY, Socket.DORMANT, Socket.EMPTY);
		helper.assertValueEqual(four, SocketRules.normalise(netherite, four, 0), Component.literal("never removes a socket"));
		helper.succeed();
	}

	private static Set<Item> tagMembers(TagKey<Item> tag) {
		Set<Item> items = new HashSet<>();
		for (Holder<Item> holder : BuiltInRegistries.ITEM.getTagOrEmpty(tag)) items.add(holder.value());
		return items;
	}

	private static List<Socket> sockets(GameTestHelper helper, Item item, NameAndId owner) {
		return TestUtil.framed(helper, item, owner).get(VeldarComponents.ARTIFACT).sockets();
	}

	private static void assertGroup(GameTestHelper helper, Item item, ArtifactGroup expected) {
		helper.assertValueEqual(Optional.of(expected), ArtifactGroup.of(new ItemStack(item)), Component.literal("group of " + item));
	}

	private static ItemStack upgrade(GameTestHelper helper, ItemStack diamond) {
		ServerLevel level = helper.getLevel();
		SmithingRecipeInput input = new SmithingRecipeInput(new ItemStack(Items.NETHERITE_UPGRADE_SMITHING_TEMPLATE), diamond.copy(), new ItemStack(Items.NETHERITE_INGOT));
		Optional<RecipeHolder<SmithingRecipe>> recipe = level.recipeAccess().getRecipeFor(RecipeType.SMITHING, input, level);
		helper.assertTrue(recipe.isPresent(), "netherite upgrade recipe found");
		return recipe.get().value().assemble(input);
	}
}
