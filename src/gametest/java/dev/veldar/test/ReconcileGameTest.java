package dev.veldar.test;

import java.util.List;
import java.util.Optional;

import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.players.NameAndId;
import net.minecraft.world.item.CreativeModeTab;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.RecipeHolder;
import net.minecraft.world.item.crafting.RecipeType;
import net.minecraft.world.item.crafting.SmithingRecipe;
import net.minecraft.world.item.crafting.SmithingRecipeInput;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.ChestBlockEntity;

import net.fabricmc.fabric.api.entity.FakePlayer;
import net.fabricmc.fabric.api.entity.event.v1.ServerPlayerEvents;
import net.fabricmc.fabric.api.gametest.v1.GameTest;

import dev.veldar.access.AccessResult;
import dev.veldar.access.AccessService;
import dev.veldar.access.Reconciler;
import dev.veldar.artifact.ArtifactData;
import dev.veldar.artifact.ArtifactMemory;
import dev.veldar.artifact.ArtifactSchema;
import dev.veldar.artifact.Grant;
import dev.veldar.artifact.Socket;
import dev.veldar.data.MasterEntry;
import dev.veldar.data.MasterRegistry;
import dev.veldar.item.VeldarComponents;
import dev.veldar.item.VeldarCreativeTab;
import dev.veldar.master.MasterService;
import dev.veldar.memory.MemoryCounter;
import dev.veldar.memory.MemoryRules;
import dev.veldar.text.AdminChannel;

// Bringing stacks up to date when touched (§2.9): the snapshot follows the registry, twins keep theirs, the schema hook,
// names, the holder note, sockets after an upgrade, and the admin reports of the sweep (dupes, twins, blanks; A55)
public class ReconcileGameTest {
	@GameTest
	public void chestThenTouch(GameTestHelper helper) {
		MinecraftServer server = helper.getLevel().getServer();
		Identifier id = TestUtil.id("starfall");
		BlockPos rel = new BlockPos(1, 1, 1);
		TestUtil.withMasters(helper, () -> {
			MasterRegistry registry = TestUtil.registry(helper);
			FakePlayer a = TestUtil.fakePlayer(helper, GameType.SURVIVAL);
			NameAndId b = TestUtil.player();
			ItemStack stack = TestUtil.master(helper, "starfall", a.nameAndId(), 2);
			ArtifactMemory memory = ArtifactMemory.EMPTY.bump(MemoryCounter.FALLS_ABSORBED, 30);
			stack.set(VeldarComponents.MEMORY, memory);
			helper.setBlock(rel, Blocks.CHEST);
			ChestBlockEntity chest = (ChestBlockEntity) helper.getLevel().getBlockEntity(helper.absolutePos(rel));
			chest.setItem(0, stack);
			MasterService.setOwner(server, id, b);
			ArtifactData inChest = chest.getItem(0).get(VeldarComponents.ARTIFACT);
			helper.assertValueEqual(inChest.owner(), Optional.of(Grant.of(a)), Component.literal("the chest stack is untouched"));
			helper.assertValueEqual(inChest.stage(), 2, Component.literal("untouched stage"));
			// Access never waits for the snapshot
			helper.assertValueEqual(AccessService.check(a.getUUID(), chest.getItem(0), registry), AccessResult.DENIED, Component.literal("a lost it"));

			a.getInventory().setItem(3, chest.removeItemNoUpdate(0));
			Reconciler.sweep(server, List.of(a));
			ArtifactData after = a.getInventory().getItem(3).get(VeldarComponents.ARTIFACT);
			MasterEntry entry = registry.entry(id);
			helper.assertValueEqual(after.owner(), Optional.of(Grant.of(b)), Component.literal("snapshot owner"));
			helper.assertValueEqual(after.stage(), 1, Component.literal("snapshot stage"));
			helper.assertValueEqual(after.accessRevision(), entry.revision(), Component.literal("snapshot revision"));
			helper.assertValueEqual(after.instance(), entry.instance(), Component.literal("same instance"));
			// An owner change keeps the memory (A47); only the forge rite of 0.5 resets it
			helper.assertValueEqual(a.getInventory().getItem(3).get(VeldarComponents.MEMORY), memory, Component.literal("memory kept"));
			helper.setBlock(rel, Blocks.AIR);
		}, "starfall");
		helper.succeed();
	}

	@GameTest
	public void twinUntouched(GameTestHelper helper) {
		MinecraftServer server = helper.getLevel().getServer();
		TestUtil.withMasters(helper, () -> {
			MasterRegistry registry = TestUtil.registry(helper);
			FakePlayer a = TestUtil.fakePlayer(helper, GameType.SURVIVAL);
			ItemStack old = TestUtil.master(helper, "great_serpent", a.nameAndId());
			TestUtil.master(helper, "great_serpent", a.nameAndId());
			MasterService.setOwner(server, TestUtil.id("great_serpent"), TestUtil.player());
			a.getInventory().setItem(0, old);
			ArtifactData before = old.get(VeldarComponents.ARTIFACT);
			ItemStack copy = old.copy();
			Reconciler.sweep(server, List.of(a));
			helper.assertValueEqual(a.getInventory().getItem(0).get(VeldarComponents.ARTIFACT), before, Component.literal("the twin keeps its snapshot"));
			helper.assertTrue(TestUtil.sameInstance(copy, a.getInventory().getItem(0)), "nothing else written on the twin");
			helper.assertValueEqual(AccessService.check(a.getUUID(), old, registry), AccessResult.TWIN, Component.literal("twin"));

			// The creative tab shows silent display twins
			CreativeModeTab tab = BuiltInRegistries.CREATIVE_MODE_TAB.getValueOrThrow(VeldarCreativeTab.KEY);
			tab.buildContents(new CreativeModeTab.ItemDisplayParameters(helper.getLevel().enabledFeatures(), true, TestUtil.regs(helper)));
			int masters = 0;
			for (ItemStack s : tab.getDisplayItems()) {
				if (!s.has(VeldarComponents.ARTIFACT)) continue;
				masters++;
				helper.assertValueEqual(AccessService.check(a.getUUID(), s, registry), AccessResult.TWIN, Component.literal("tab " + s.getItem()));
			}
			helper.assertValueEqual(masters, 10, Component.literal("tab masters checked"));
		}, "great_serpent");
		helper.succeed();
	}

	// Data from a newer mod version is read, never rewritten; current data is brought up to date
	@GameTest
	public void schemaUpgradeHook(GameTestHelper helper) {
		MinecraftServer server = helper.getLevel().getServer();
		TestUtil.withMasters(helper, () -> {
			MasterRegistry registry = TestUtil.registry(helper);
			NameAndId a = TestUtil.player();
			NameAndId b = TestUtil.player();
			ItemStack current = TestUtil.master(helper, "earth_rumble", a);
			ArtifactData d = current.get(VeldarComponents.ARTIFACT);
			helper.assertValueEqual(ArtifactSchema.upgrade(d), d, Component.literal("current schema needs no step"));
			ItemStack newer = current.copy();
			newer.set(VeldarComponents.ARTIFACT, d.withSchema(7));
			MasterService.setOwner(server, TestUtil.id("earth_rumble"), b);
			helper.assertFalse(Reconciler.reconcile(newer, null, registry), "newer schema not rewritten");
			helper.assertValueEqual(newer.get(VeldarComponents.ARTIFACT), d.withSchema(7), Component.literal("newer data kept"));
			helper.assertValueEqual(AccessService.check(b.id(), newer, registry), AccessResult.GRANTED, Component.literal("access still from the registry"));
			helper.assertTrue(Reconciler.reconcile(current, null, registry), "current schema reconciled");
			helper.assertValueEqual(current.get(VeldarComponents.ARTIFACT).schema(), ArtifactSchema.CURRENT, Component.literal("schema"));
			helper.assertValueEqual(current.get(VeldarComponents.ARTIFACT).owner(), Optional.of(Grant.of(b)), Component.literal("owner followed"));
			helper.assertFalse(Reconciler.reconcile(current, null, registry), "second reconcile writes nothing");
		}, "earth_rumble");
		helper.succeed();
	}

	@GameTest
	public void nameRefresh(GameTestHelper helper) {
		MinecraftServer server = helper.getLevel().getServer();
		TestUtil.withMasters(helper, () -> {
			MasterRegistry registry = TestUtil.registry(helper);
			FakePlayer p = TestUtil.fakePlayer(helper, GameType.SURVIVAL);
			NameAndId oldName = new NameAndId(p.getUUID(), "старое");

			// Player artifact: the holder's own grant shows the current name
			ItemStack framed = TestUtil.framed(helper, Items.DIAMOND_SWORD, oldName);
			helper.assertTrue(Reconciler.reconcile(framed, p), "renamed");
			helper.assertValueEqual(framed.get(VeldarComponents.ARTIFACT).owner(), Optional.of(Grant.of(p)), Component.literal("artifact owner name"));
			helper.assertFalse(Reconciler.reconcile(framed, p), "no write the second time");

			// Master: the registry follows a rename on join without a revision bump, the snapshot follows the registry
			ItemStack master = TestUtil.master(helper, "windfall", oldName);
			int revision = registry.entry(TestUtil.id("windfall")).revision();
			helper.assertTrue(registry.refreshNames(p.getUUID(), p.getPlainTextName()), "names refreshed");
			MasterEntry entry = registry.entry(TestUtil.id("windfall"));
			helper.assertValueEqual(entry.owner(), Optional.of(Grant.of(p)), Component.literal("registry owner name"));
			helper.assertValueEqual(entry.revision(), revision, Component.literal("no revision bump"));
			p.getInventory().setItem(0, master);
			Reconciler.sweep(server, List.of(p));
			helper.assertValueEqual(master.get(VeldarComponents.ARTIFACT).owner(), Optional.of(Grant.of(p)), Component.literal("snapshot owner name"));
		}, "windfall");
		helper.succeed();
	}

	// The join and respawn handlers themselves, driven through the event invokers as for any fake player
	@GameTest
	public void joinAndRespawnHandlers(GameTestHelper helper) {
		MinecraftServer server = helper.getLevel().getServer();
		Identifier id = TestUtil.id("windfall");
		TestUtil.withMasters(helper, () -> {
			MasterRegistry registry = TestUtil.registry(helper);
			FakePlayer p = TestUtil.fakePlayer(helper, GameType.SURVIVAL);
			ItemStack axe = TestUtil.master(helper, "windfall", new NameAndId(p.getUUID(), "старое"));
			p.getInventory().setItem(0, axe);
			// Join: the registry takes the new name, then the join sweep brings the stack's snapshot to it
			ServerPlayerEvents.JOIN.invoker().onJoin(p);
			helper.assertValueEqual(registry.entry(id).owner(), Optional.of(Grant.of(p)), Component.literal("registry owner name after join"));
			helper.assertValueEqual(p.getInventory().getItem(0).get(VeldarComponents.ARTIFACT).owner(), Optional.of(Grant.of(p)),
				Component.literal("snapshot owner name after join"));

			// Respawn: a snapshot left behind by an owner change is brought up to date by the respawn sweep
			NameAndId other = TestUtil.player();
			MasterService.setOwner(server, id, other);
			helper.assertValueEqual(p.getInventory().getItem(0).get(VeldarComponents.ARTIFACT).owner(), Optional.of(Grant.of(p)),
				Component.literal("snapshot untouched before the respawn"));
			ServerPlayerEvents.AFTER_RESPAWN.invoker().afterRespawn(p, p, true);
			ArtifactData after = p.getInventory().getItem(0).get(VeldarComponents.ARTIFACT);
			helper.assertValueEqual(after.owner(), Optional.of(Grant.of(other)), Component.literal("snapshot owner after the respawn"));
			helper.assertValueEqual(after.stage(), 1, Component.literal("snapshot stage after the respawn"));
		}, "windfall");
		helper.succeed();
	}

	@GameTest
	public void noteHolder(GameTestHelper helper) {
		MinecraftServer server = helper.getLevel().getServer();
		Identifier id = TestUtil.id("snake_tongue");
		TestUtil.withMasters(helper, () -> {
			MasterRegistry registry = TestUtil.registry(helper);
			FakePlayer holder = TestUtil.fakePlayer(helper, GameType.SURVIVAL);
			ItemStack bow = TestUtil.master(helper, "snake_tongue", TestUtil.player());
			int revision = registry.entry(id).revision();
			holder.getInventory().setItem(0, bow);
			registry.setDirty(false);
			Reconciler.sweep(server, List.of(holder));
			helper.assertValueEqual(registry.entry(id).lastHolder(), Optional.of(Grant.of(holder)), Component.literal("holder noted"));
			helper.assertTrue(registry.isDirty(), "a new holder marks dirty");
			helper.assertValueEqual(registry.entry(id).revision(), revision, Component.literal("no revision bump"));
			registry.setDirty(false);
			Reconciler.sweep(server, List.of(holder));
			helper.assertFalse(registry.isDirty(), "the same holder is noted once");
		}, "snake_tongue");
		helper.succeed();
	}

	@GameTest
	public void upgradeThroughSweep(GameTestHelper helper) {
		MinecraftServer server = helper.getLevel().getServer();
		FakePlayer p = TestUtil.fakePlayer(helper, GameType.SURVIVAL);
		ItemStack sleeping = upgrade(helper, TestUtil.framed(helper, Items.DIAMOND_SWORD, p.nameAndId()));
		ItemStack diamond = TestUtil.framed(helper, Items.DIAMOND_SWORD, p.nameAndId());
		diamond.set(VeldarComponents.MEMORY, ArtifactMemory.EMPTY.bump(MemoryCounter.KILLS, MemoryRules.def(diamond).orElseThrow().t1()));
		ItemStack awake = upgrade(helper, diamond);
		helper.assertValueEqual(sleeping.get(VeldarComponents.ARTIFACT).sockets().size(), 2, Component.literal("two sockets before the sweep"));
		p.getInventory().setItem(0, sleeping);
		p.getInventory().setItem(1, awake);
		Reconciler.sweep(server, List.of(p));
		helper.assertValueEqual(p.getInventory().getItem(0).get(VeldarComponents.ARTIFACT).sockets(), List.of(Socket.EMPTY, Socket.EMPTY, Socket.DORMANT),
			Component.literal("tier 0: the third socket sleeps"));
		helper.assertValueEqual(p.getInventory().getItem(1).get(VeldarComponents.ARTIFACT).sockets(), List.of(Socket.EMPTY, Socket.EMPTY, Socket.EMPTY),
			Component.literal("tier 1: the third socket is open"));
		helper.succeed();
	}

	@GameTest
	public void dupeWatch(GameTestHelper helper) {
		MinecraftServer server = helper.getLevel().getServer();
		TestUtil.withMasters(helper, () -> {
			FakePlayer a = TestUtil.fakePlayer(helper, GameType.SURVIVAL);
			FakePlayer b = TestUtil.fakePlayer(helper, GameType.SURVIVAL);
			ItemStack pickaxe = TestUtil.master(helper, "great_serpent", a.nameAndId());
			a.getInventory().setItem(0, pickaxe);
			b.getInventory().setItem(5, pickaxe.copy());
			Reconciler.sweep(server, List.of(a, b));
			Reconciler.sweep(server, List.of(a, b));
			List<String> lines = TestUtil.adminLinesWith(AdminChannel.recent(), b.getPlainTextName());
			helper.assertValueEqual(lines, List.of("Вещь мастера Полоз раздвоилась: она у " + a.getPlainTextName() + " и у " + b.getPlainTextName() + "."),
				Component.literal("one report within the window"));
			helper.assertFalse(a.getInventory().getItem(0).isEmpty() || b.getInventory().getItem(5).isEmpty(), "nothing is deleted");

			// Two copies in one inventory are a dupe as well (a fresh instance, so a fresh report)
			FakePlayer c = TestUtil.fakePlayer(helper, GameType.SURVIVAL);
			ItemStack fresh = TestUtil.master(helper, "great_serpent", c.nameAndId());
			c.getInventory().setItem(0, fresh);
			c.getInventory().setItem(1, fresh.copy());
			Reconciler.sweep(server, List.of(c));
			helper.assertValueEqual(TestUtil.adminLinesWith(AdminChannel.recent(), c.getPlainTextName()).size(), 1, Component.literal("same inventory"));
		}, "great_serpent");
		helper.succeed();
	}

	// Twins and blank masters seen in an inventory are reported to admins (A55), throttled, and left alone
	@GameTest
	public void twinAndBlankReported(GameTestHelper helper) {
		MinecraftServer server = helper.getLevel().getServer();
		TestUtil.withMasters(helper, () -> {
			FakePlayer holder = TestUtil.fakePlayer(helper, GameType.SURVIVAL);
			ItemStack genuine = TestUtil.master(helper, "dry_wind", holder.nameAndId());
			ItemStack twin = AccessGameTest.twinOf(genuine);
			holder.getInventory().setItem(0, twin);
			// Renamed on an anvil: the report still names the master
			ItemStack blank = new ItemStack(TestUtil.def("windfall").item());
			blank.set(DataComponents.CUSTOM_NAME, Component.literal("Топорик"));
			holder.getInventory().setItem(1, blank);
			ItemStack before = twin.copy();
			Reconciler.sweep(server, List.of(holder));
			Reconciler.sweep(server, List.of(holder));
			String name = holder.getPlainTextName();
			helper.assertValueEqual(TestUtil.adminLinesWith(AdminChannel.recent(), name),
				List.of("У " + name + " двойник вещи мастера Суховей: он молчит.", "У " + name + " неврученная вещь мастера Бурелом: она молчит."),
				Component.literal("one report each"));
			helper.assertTrue(TestUtil.sameInstance(before, holder.getInventory().getItem(0)), "the twin is untouched");
			helper.assertTrue(holder.getInventory().getItem(1).is(TestUtil.def("windfall").item()), "the blank is untouched");
		}, "dry_wind");
		helper.succeed();
	}

	private static ItemStack upgrade(GameTestHelper helper, ItemStack diamond) {
		ServerLevel level = helper.getLevel();
		SmithingRecipeInput input = new SmithingRecipeInput(new ItemStack(Items.NETHERITE_UPGRADE_SMITHING_TEMPLATE), diamond.copy(), new ItemStack(Items.NETHERITE_INGOT));
		Optional<RecipeHolder<SmithingRecipe>> recipe = level.recipeAccess().getRecipeFor(RecipeType.SMITHING, input, level);
		helper.assertTrue(recipe.isPresent(), "netherite upgrade recipe found");
		return recipe.get().value().assemble(input);
	}
}
