package dev.veldar.test;

import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.players.NameAndId;
import net.minecraft.server.packs.PackType;
import net.minecraft.server.packs.resources.MultiPackResourceManager;
import net.minecraft.world.entity.EquipmentSlot;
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
import dev.veldar.artifact.Artifacts;
import dev.veldar.artifact.OpalData;
import dev.veldar.artifact.ArtifactMemory;
import dev.veldar.artifact.ArtifactSchema;
import dev.veldar.artifact.Grant;
import dev.veldar.artifact.Socket;
import dev.veldar.data.MasterEntry;
import dev.veldar.data.MasterRegistry;
import dev.veldar.item.VeldarComponents;
import dev.veldar.master.MasterService;
import dev.veldar.memory.MemoryCounter;
import dev.veldar.memory.MemoryRules;
import dev.veldar.power.Loadout;
import dev.veldar.power.LoadoutService;
import dev.veldar.rumble.WideDig;
import dev.veldar.upgrade.UpgradeLoader;

// Snapshot refresh, schema upgrades, holder names and socket normalization.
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
			Reconciler.refreshInventory(a);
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
	public void savedEarlierMasterUsesCurrentRegistryAccess(GameTestHelper helper) {
		MinecraftServer server = helper.getLevel().getServer();
		Identifier id = TestUtil.id("great_serpent");
		TestUtil.withMasters(helper, () -> {
			NameAndId former = TestUtil.player();
			NameAndId owner = TestUtil.player();
			NameAndId ally = TestUtil.player();
			NameAndId outsider = TestUtil.player();
			ItemStack earlier = TestUtil.master(helper, "great_serpent", former, 3);
			ArtifactData previous = Artifacts.data(earlier);
			ArtifactMemory memory = ArtifactMemory.EMPTY.bump(MemoryCounter.BLOCKS_MINED, 33);
			earlier.set(VeldarComponents.MEMORY, memory);
			TestUtil.master(helper, "great_serpent", former, 2);
			MasterService.allow(server, id, ally);
			MasterService.setOwner(server, id, owner);

			ItemStack loaded = TestUtil.nbtRoundTrip(helper, ItemStack.CODEC, earlier);
			MasterRegistry registry = TestUtil.nbtRoundTrip(helper, MasterRegistry.CODEC, TestUtil.registry(helper));
			helper.assertValueEqual(Artifacts.data(loaded), previous, Component.literal("old snapshot decoded"));
			helper.assertValueEqual(AccessService.check(owner.id(), loaded, registry), AccessResult.GRANTED, Component.literal("new owner"));
			helper.assertValueEqual(AccessService.check(ally.id(), loaded, registry), AccessResult.GRANTED, Component.literal("ally"));
			helper.assertValueEqual(AccessService.check(former.id(), loaded, registry), AccessResult.DENIED, Component.literal("former owner"));
			helper.assertValueEqual(AccessService.check(outsider.id(), loaded, registry), AccessResult.DENIED, Component.literal("outsider"));
			helper.assertTrue(Reconciler.reconcile(loaded, null, registry), "old snapshot refreshed");
			ArtifactData refreshed = Artifacts.data(loaded);
			helper.assertValueEqual(refreshed.instance(), previous.instance(), Component.literal("physical identity kept"));
			helper.assertValueEqual(refreshed.owner(), Optional.of(Grant.of(owner)), Component.literal("live owner"));
			helper.assertValueEqual(refreshed.allowed(), List.of(Grant.of(ally)), Component.literal("live access list"));
			helper.assertValueEqual(refreshed.stage(), 1, Component.literal("live stage"));
			helper.assertValueEqual(Artifacts.memory(loaded), memory, Component.literal("memory kept"));

			ItemStack preview = new ItemStack(TestUtil.def("great_serpent").item());
			preview.set(VeldarComponents.ARTIFACT, new ArtifactData(previous.schema(), UUID.randomUUID(), previous.master(),
				2, List.of(), Optional.empty(), List.of(), 0, previous.season()));
			ItemStack loadedPreview = TestUtil.nbtRoundTrip(helper, ItemStack.CODEC, preview);
			helper.assertValueEqual(AccessService.check(owner.id(), loadedPreview, registry), AccessResult.INVALID,
				Component.literal("an older creative preview remains silent"));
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
	public void migratesSavedUpgradesFromTheOriginalRegistryEntry(GameTestHelper helper) {
		Identifier id = TestUtil.id("earth_rumble");
		Identifier retired = Identifier.parse("old-pack:retired");
		TestUtil.withMasters(helper, () -> {
			MasterRegistry registry = TestUtil.registry(helper);
			FakePlayer owner = TestUtil.fakePlayer(helper, GameType.SURVIVAL);
			NameAndId ally = TestUtil.player();
			ItemStack original = TestUtil.master(helper, "earth_rumble", owner.nameAndId(), 2);
			registry.allow(id, Grant.of(ally));
			MasterEntry before = registry.entry(id);
			List<Socket> sockets = List.of(Socket.crystal(TestUtil.id("amber")), Socket.crystal(TestUtil.id("morion")),
				Socket.crystal(TestUtil.id("serpentine")), Socket.crystal(TestUtil.id("opal")));
			ArtifactData legacy = new ArtifactData(1, before.instance(), Optional.of(id), before.stage(), sockets,
				before.owner(), before.allowed(), before.revision(), 1);
			original.set(VeldarComponents.ARTIFACT, legacy);
			ItemStack withoutTuning = TestUtil.roundTripNbt(helper, original);
			helper.assertTrue(Reconciler.reconcile(withoutTuning, null, registry), "old untuned stack migrates");
			helper.assertValueEqual(Artifacts.data(withoutTuning), legacy.withSchema(ArtifactSchema.CURRENT),
				Component.literal("untuned migration preserves the rest of the component"));

			MasterEntry tuned = before.withOpal(Optional.of(before.opal().orElseThrow()
				.withTuning(OpalData.typeOfMaster(id).orElseThrow(), WideDig.POWER)
				.withTuning(OpalData.typeOfMaster(id).orElseThrow(), retired)), before.revision());
			registry.restore(id, tuned);
			ItemStack loaded = TestUtil.roundTripNbt(helper, original);
			helper.assertValueEqual(Artifacts.data(loaded), legacy, Component.literal("old data read before migration"));
			owner.setItemSlot(EquipmentSlot.MAINHAND, loaded);
			ServerPlayerEvents.JOIN.invoker().onJoin(owner);
			ArtifactData installed = legacy.withSchema(ArtifactSchema.CURRENT).withUpgrades(List.of(WideDig.POWER, retired));
			helper.assertValueEqual(Artifacts.data(loaded), installed, Component.literal("join migrates tuning at the same revision and keeps all sockets"));
			helper.assertFalse(Reconciler.reconcile(loaded, owner), "repeated reconcile leaves the item untouched");
			helper.assertValueEqual(Artifacts.data(TestUtil.roundTripNbt(helper, loaded)), installed, Component.literal("saved upgraded stack"));
			helper.assertTrue(LoadoutService.sounding(owner, WideDig.POWER) != null, "installed Wide Dig sounds");
			MinecraftServer server = helper.getLevel().getServer();
			try (var emptyPacks = new MultiPackResourceManager(PackType.SERVER_DATA, List.of())) {
				UpgradeLoader.reloadFrom(emptyPacks, server.registryAccess());
				helper.assertTrue(LoadoutService.sounding(owner, WideDig.POWER) == null, "missing definition suppresses its grant");
				helper.assertValueEqual(Artifacts.data(loaded), installed, Component.literal("absent datapack does not discard its IDs"));
			} finally {
				UpgradeLoader.reloadFrom(server.getResourceManager(), server.registryAccess());
			}
			helper.assertTrue(LoadoutService.sounding(owner, WideDig.POWER) != null, "restored definition enables the same ID");

			Loadout stale = LoadoutService.get(owner);
			registry.restore(id, before);
			helper.assertTrue(LoadoutService.verified(owner, stale).find(WideDig.POWER).isEmpty(), "an old cached grant cannot outlive a registry change");
			helper.assertTrue(LoadoutService.sounding(owner, WideDig.POWER) == null, "same-revision removal takes effect immediately");
			helper.assertTrue(Artifacts.data(loaded).upgrades().isEmpty(), "component projects the removal");
			helper.assertTrue(registry.entry(id).tuning().isEmpty(), "stale snapshot cannot restore a tuning");
		}, "earth_rumble");
		helper.succeed();
	}

	@GameTest
	public void copiesAndSameUuidSubstitutionsCannotCarryUpgradeGrants(GameTestHelper helper) {
		Identifier id = TestUtil.id("earth_rumble");
		TestUtil.withMasters(helper, () -> {
			FakePlayer owner = TestUtil.fakePlayer(helper, GameType.SURVIVAL);
			ItemStack original = TestUtil.master(helper, "earth_rumble", owner.nameAndId(), 2);
			MasterRegistry registry = TestUtil.registry(helper);
			MasterEntry entry = registry.entry(id);
			registry.addTuning(id, WideDig.POWER);
			owner.getInventory().setItem(0, original);
			helper.assertTrue(LoadoutService.sounding(owner, WideDig.POWER) != null, "genuine item grants the passive");

			ArtifactData installed = Artifacts.data(original);
			ItemStack wrongItem = new ItemStack(Items.NETHERITE_SHOVEL);
			wrongItem.set(VeldarComponents.ARTIFACT, installed);
			owner.getInventory().setItem(0, wrongItem);
			helper.assertTrue(LoadoutService.sounding(owner, WideDig.POWER) == null, "same UUID on a different item invalidates the passive before a tick");

			owner.getInventory().setItem(0, original);
			helper.assertTrue(LoadoutService.sounding(owner, WideDig.POWER) != null, "the genuine item grants it again");
			ItemStack wrongId = original.copy();
			wrongId.set(VeldarComponents.ARTIFACT, new ArtifactData(installed.schema(), installed.instance(),
				Optional.of(TestUtil.id("great_serpent")), installed.stage(), installed.sockets(), installed.owner(),
				installed.allowed(), installed.accessRevision(), installed.season(), installed.upgrades()));
			owner.getInventory().setItem(0, wrongId);
			helper.assertTrue(LoadoutService.sounding(owner, WideDig.POWER) == null, "same item and UUID with a different master ID also invalidates the passive");

			ItemStack copy = original.copy();
			copy.set(VeldarComponents.ARTIFACT, new ArtifactData(installed.schema(), UUID.randomUUID(), installed.master(),
				installed.stage(), installed.sockets(), installed.owner(), installed.allowed(), installed.accessRevision(), installed.season(), installed.upgrades()));
			owner.getInventory().setItem(0, copy);
			helper.assertTrue(LoadoutService.sounding(owner, WideDig.POWER) == null, "an independently identified copy cannot apply a tuning");
			helper.assertTrue(Artifacts.data(copy).upgrades().isEmpty(), "reconcile removes a copy's upgrade snapshot");
			helper.assertValueEqual(registry.entry(id).instance(), entry.instance(), Component.literal("no change to the registry identity"));
			helper.assertTrue(registry.entry(id).tuning().contains(WideDig.POWER), "the original still has its tuning");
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
			Reconciler.refreshInventory(p);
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
			Reconciler.refreshInventory(holder);
			helper.assertValueEqual(registry.entry(id).lastHolder(), Optional.of(Grant.of(holder)), Component.literal("holder noted"));
			helper.assertTrue(registry.isDirty(), "a new holder marks dirty");
			helper.assertValueEqual(registry.entry(id).revision(), revision, Component.literal("no revision bump"));
			registry.setDirty(false);
			Reconciler.refreshInventory(holder);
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
		Reconciler.refreshInventory(p);
		helper.assertValueEqual(p.getInventory().getItem(0).get(VeldarComponents.ARTIFACT).sockets(), List.of(Socket.EMPTY, Socket.EMPTY, Socket.DORMANT),
			Component.literal("tier 0: the third socket sleeps"));
		helper.assertValueEqual(p.getInventory().getItem(1).get(VeldarComponents.ARTIFACT).sockets(), List.of(Socket.EMPTY, Socket.EMPTY, Socket.EMPTY),
			Component.literal("tier 1: the third socket is open"));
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
