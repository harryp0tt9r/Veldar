package dev.veldar.test;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;

import net.fabricmc.fabric.api.entity.FakePlayer;
import net.fabricmc.fabric.api.entity.event.v1.ServerPlayerEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerEntityEvents;
import net.fabricmc.fabric.api.gametest.v1.GameTest;

import dev.veldar.access.AccessResult;
import dev.veldar.access.Reconciler;
import dev.veldar.artifact.ArtifactData;
import dev.veldar.artifact.ArtifactMemory;
import dev.veldar.data.MasterRegistry;
import dev.veldar.data.VeldarAttachments;
import dev.veldar.item.VeldarComponents;
import dev.veldar.master.MasterService;
import dev.veldar.memory.MemoryCounter;
import dev.veldar.memory.MemoryService;
import dev.veldar.power.GrantSource;
import dev.veldar.power.Loadout;
import dev.veldar.power.LoadoutEntry;
import dev.veldar.power.LoadoutService;
import dev.veldar.power.PowerKey;
import dev.veldar.power.PowerSlot;
import dev.veldar.power.PowerGrant;
import dev.veldar.upgrade.UpgradeLoader;
import dev.veldar.upgrade.UpgradeTable;

// The cached loadout (§5.2): order, sounding by access and stage, every way it goes stale, and the instance check
public class LoadoutGameTest {
	private static List<String> powers(Loadout loadout) {
		return loadout.entries().stream().map(e -> e.power().id().getPath()).toList();
	}

	private static List<Boolean> sounding(Loadout loadout) {
		return loadout.entries().stream().map(LoadoutEntry::sounding).toList();
	}

	private static LoadoutEntry entry(GameTestHelper helper, Loadout loadout, String power) {
		Optional<LoadoutEntry> found = loadout.find(TestUtil.id(power));
		if (found.isEmpty()) helper.fail("no " + power + " in " + powers(loadout));
		return found.get();
	}

	/**
	 * Полоз in the hand, Ночница, Буревестник and Звездопад worn, Звездопад at stage 1: sorted by key (X, Z, H, then none),
	 * then priority, then slot; Скок (stage 2) and the stage 3 powers do not sound at stage 1 or 2, the stage 1 ones do.
	 */
	@GameTest
	public void rebuildOrder(GameTestHelper helper) {
		MinecraftServer server = helper.getLevel().getServer();
		TestUtil.withMasters(helper, () -> {
			FakePlayer p = TestUtil.fakePlayer(helper, GameType.SURVIVAL);
			p.setItemSlot(EquipmentSlot.MAINHAND, TestUtil.master(helper, "great_serpent", p.nameAndId(), 2));
			p.setItemSlot(EquipmentSlot.HEAD, TestUtil.master(helper, "night_hag", p.nameAndId(), 2));
			p.setItemSlot(EquipmentSlot.LEGS, TestUtil.master(helper, "storm_petrel", p.nameAndId(), 2));
			p.setItemSlot(EquipmentSlot.FEET, TestUtil.master(helper, "starfall", p.nameAndId(), 2));
			MasterService.setStage(server, TestUtil.id("starfall"), 1);
			Loadout loadout = LoadoutService.get(p);
			helper.assertValueEqual(powers(loadout), List.of("patrol", "bindweed", "wicket", "waymarks", "leap", "wary", "candle", "relay", "star_road",
				"vein_heart", "beaten_path", "catch_fall"), Component.literal("order"));
			helper.assertValueEqual(sounding(loadout), List.of(true, true, true, true, false, false, false, false, false, true, true, true),
				Component.literal("sounding"));
			LoadoutEntry leap = entry(helper, loadout, "leap");
			helper.assertValueEqual(leap.slot(), PowerSlot.FEET, Component.literal("leap slot"));
			helper.assertValueEqual(leap.stage(), 1, Component.literal("leap stage"));
			helper.assertValueEqual(leap.access(), AccessResult.GRANTED, Component.literal("leap access"));
			helper.assertValueEqual(leap.instance(), p.getItemBySlot(EquipmentSlot.FEET).get(VeldarComponents.ARTIFACT).instance(),
				Component.literal("leap instance"));
			helper.assertValueEqual(loadout.entries(PowerKey.X).stream().map(e -> e.power().id().getPath()).toList(), List.of("patrol", "bindweed"),
				Component.literal("X entries"));
			helper.assertValueEqual(loadout.entries(PowerKey.Z).stream().map(e -> e.power().id().getPath()).toList(), List.of("wicket", "waymarks", "leap"),
				Component.literal("Z entries"));
			helper.assertValueEqual(loadout.entries(PowerKey.H).stream().map(e -> e.power().id().getPath()).toList(), List.of("wary", "candle", "relay", "star_road"),
				Component.literal("H entries"));
			// Same key and priority: the slot decides, also for entries that come armor first
			LoadoutEntry wicket = entry(helper, loadout, "wicket");
			helper.assertValueEqual(List.<Object>of(leap.key(), leap.priority()), List.<Object>of(wicket.key(), wicket.priority()),
				Component.literal("wicket and leap tie"));
			helper.assertValueEqual(new Loadout(List.of(leap, wicket), 0).entries(), List.of(wicket, leap), Component.literal("slot breaks the tie"));
			// The rebuild reconciled the worn snapshot to the registry's stage
			helper.assertValueEqual(p.getItemBySlot(EquipmentSlot.FEET).get(VeldarComponents.ARTIFACT).stage(), 1, Component.literal("snapshot stage"));
			// Cached: a second get builds nothing
			int builds = VeldarAttachments.runtime(p).loadoutBuilds();
			helper.assertTrue(LoadoutService.get(p) == loadout, "cached loadout");
			helper.assertValueEqual(VeldarAttachments.runtime(p).loadoutBuilds(), builds, Component.literal("no rebuild"));
		}, "great_serpent", "night_hag", "storm_petrel", "starfall");
		helper.succeed();
	}

	// A49: the stage 1 power from stage 1, the stage 2 power from stage 2, the stage 3 power from stage 3; nothing sounds at stage 0
	@GameTest
	public void stageGate(GameTestHelper helper) {
		MinecraftServer server = helper.getLevel().getServer();
		TestUtil.withMasters(helper, () -> {
			FakePlayer p = TestUtil.fakePlayer(helper, GameType.SURVIVAL);
			p.setItemSlot(EquipmentSlot.MAINHAND, TestUtil.master(helper, "great_serpent", p.nameAndId(), 2));
			// stage, then whether vein_heart (min 1), bindweed (min 2), wary (min 3) sound
			int[][] expected = {{0, 0, 0, 0}, {1, 1, 0, 0}, {2, 1, 1, 0}, {3, 1, 1, 1}};
			for (int[] row : expected) {
				MasterService.setStage(server, TestUtil.id("great_serpent"), row[0]);
				Loadout loadout = LoadoutService.get(p);
				helper.assertValueEqual(powers(loadout), List.of("bindweed", "wary", "vein_heart"), Component.literal("entries at stage " + row[0]));
				helper.assertValueEqual(entry(helper, loadout, "vein_heart").sounding(), row[1] == 1,
					Component.literal("vein_heart (min 1) at stage " + row[0]));
				helper.assertValueEqual(entry(helper, loadout, "bindweed").sounding(), row[2] == 1, Component.literal("bindweed (min 2) at stage " + row[0]));
				helper.assertValueEqual(entry(helper, loadout, "wary").sounding(), row[3] == 1, Component.literal("wary (min 3) at stage " + row[0]));
				helper.assertValueEqual(entry(helper, loadout, "bindweed").stage(), row[0], Component.literal("entry stage"));
			}
		}, "great_serpent");
		helper.succeed();
	}

	// The equipment event (driven through its invoker: a fake player never ticks) makes the loadout stale; join and
	// respawn too
	@GameTest
	public void equipmentEventInvalidates(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			FakePlayer p = TestUtil.fakePlayer(helper, GameType.SURVIVAL);
			// Issued first: an issue is a registry mutation, which makes every loadout stale by itself
			ItemStack helmet = TestUtil.master(helper, "night_hag", p.nameAndId());
			p.setItemSlot(EquipmentSlot.MAINHAND, TestUtil.master(helper, "great_serpent", p.nameAndId()));
			helper.assertValueEqual(powers(LoadoutService.get(p)), List.of("bindweed", "wary", "vein_heart"), Component.literal("before"));
			p.setItemSlot(EquipmentSlot.HEAD, helmet);
			helper.assertFalse(LoadoutService.isDirty(p), "no event yet");
			helper.assertValueEqual(powers(LoadoutService.get(p)), List.of("bindweed", "wary", "vein_heart"), Component.literal("cached until the event"));
			ServerEntityEvents.EQUIPMENT_CHANGE.invoker().onChange(p, EquipmentSlot.HEAD, ItemStack.EMPTY, helmet);
			helper.assertTrue(LoadoutService.isDirty(p), "stale after the equipment event");
			helper.assertValueEqual(powers(LoadoutService.get(p)), List.of("patrol", "bindweed", "wicket", "wary", "candle", "vein_heart"),
				Component.literal("the new piece"));
			helper.assertFalse(LoadoutService.isDirty(p), "fresh after get");

			ServerPlayerEvents.JOIN.invoker().onJoin(p);
			helper.assertTrue(LoadoutService.isDirty(p), "stale after join");
			LoadoutService.get(p);
			ServerPlayerEvents.AFTER_RESPAWN.invoker().afterRespawn(p, p, false);
			helper.assertTrue(LoadoutService.isDirty(p), "stale after respawn");
		}, "great_serpent", "night_hag");
		helper.succeed();
	}

	// Every registry mutation makes every loadout stale; the entry's access follows the registry
	@GameTest
	public void registryInvalidates(GameTestHelper helper) {
		MinecraftServer server = helper.getLevel().getServer();
		TestUtil.withMasters(helper, () -> {
			FakePlayer p = TestUtil.fakePlayer(helper, GameType.SURVIVAL);
			FakePlayer q = TestUtil.fakePlayer(helper, GameType.SURVIVAL);
			p.setItemSlot(EquipmentSlot.MAINHAND, TestUtil.master(helper, "great_serpent", p.nameAndId(), 2));
			q.setItemSlot(EquipmentSlot.MAINHAND, new ItemStack(Items.STICK));
			helper.assertTrue(entry(helper, LoadoutService.get(p), "bindweed").sounding(), "bindweed sounds for the owner");
			LoadoutService.get(q);
			MasterService.setOwner(server, TestUtil.id("great_serpent"), TestUtil.player());
			helper.assertTrue(LoadoutService.isDirty(p), "the holder's loadout is stale");
			helper.assertTrue(LoadoutService.isDirty(q), "every loadout is stale");
			LoadoutEntry bindweed = entry(helper, LoadoutService.get(p), "bindweed");
			helper.assertValueEqual(bindweed.access(), AccessResult.DENIED, Component.literal("access after the owner change"));
			helper.assertFalse(bindweed.sounding(), "a stranger's entry never sounds");
			MasterService.allow(server, TestUtil.id("great_serpent"), p.nameAndId());
			helper.assertTrue(LoadoutService.isDirty(p), "stale after allow");
			// setOwner dropped the stage to 1: the stage 1 power sounds, the stage 2 power waits
			Loadout allowed = LoadoutService.get(p);
			helper.assertValueEqual(entry(helper, allowed, "bindweed").access(), AccessResult.GRANTED, Component.literal("access after allow"));
			helper.assertTrue(entry(helper, allowed, "vein_heart").sounding(), "vein_heart at stage 1");
			helper.assertFalse(entry(helper, allowed, "bindweed").sounding(), "bindweed waits for stage 2");
		}, "great_serpent");
		helper.succeed();
	}

	// Service writes to a held stack: a reconcile that rewrites the snapshot, a memory tier rise, an adopt in place
	@GameTest
	public void serviceWriteInvalidates(GameTestHelper helper) {
		MinecraftServer server = helper.getLevel().getServer();
		TestUtil.withMasters(helper, () -> {
			MasterRegistry registry = TestUtil.registry(helper);
			FakePlayer p = TestUtil.fakePlayer(helper, GameType.SURVIVAL);
			ItemStack pick = TestUtil.master(helper, "great_serpent", p.nameAndId());
			p.setItemSlot(EquipmentSlot.MAINHAND, pick);
			LoadoutService.get(p);
			// An outdated snapshot written behind the services' back: reconcile rewrites it and the loadout follows
			ArtifactData data = pick.get(VeldarComponents.ARTIFACT);
			pick.set(VeldarComponents.ARTIFACT, data.withRegistry(data.owner(), data.allowed(), 0, data.accessRevision() - 1));
			helper.assertFalse(LoadoutService.isDirty(p), "nothing noticed yet");
			helper.assertTrue(Reconciler.reconcile(pick, p), "reconcile wrote");
			helper.assertTrue(LoadoutService.isDirty(p), "stale after a reconcile write");
			LoadoutService.get(p);
			helper.assertFalse(Reconciler.reconcile(pick, p), "nothing more to write");
			helper.assertFalse(LoadoutService.isDirty(p), "a reconcile without a write leaves it");

			// Memory: a bump below the tier leaves it, the tier rise makes it stale
			int t2 = TestUtil.def("great_serpent").memory().t2();
			pick.set(VeldarComponents.MEMORY, ArtifactMemory.EMPTY.set(MemoryCounter.ORES_MINED, t2 - 2));
			LoadoutService.get(p);
			helper.assertValueEqual(MemoryService.bump(p, EquipmentSlot.MAINHAND, MemoryCounter.ORES_MINED, 1), MemoryService.Result.BUMPED,
				Component.literal("below the tier"));
			helper.assertFalse(LoadoutService.isDirty(p), "a bump without a tier rise");
			helper.assertValueEqual(MemoryService.bump(p, EquipmentSlot.MAINHAND, MemoryCounter.ORES_MINED, 1), MemoryService.Result.TIER_UP,
				Component.literal("tier 2 reached"));
			helper.assertTrue(LoadoutService.isDirty(p), "stale after a tier rise");

			// Adopt in place: a blank master in the hand gets powers once adopted (stage 1)
			registry.restore(TestUtil.id("great_serpent"), null);
			ItemStack blank = new ItemStack(TestUtil.def("great_serpent").item());
			p.setItemSlot(EquipmentSlot.MAINHAND, blank);
			helper.assertTrue(LoadoutService.verified(p).isEmpty(), "a blank master gives no entries");
			helper.assertValueEqual(MasterService.adopt(server, blank, p.nameAndId()), MasterService.AdoptResult.ADOPTED, Component.literal("adopted"));
			helper.assertTrue(LoadoutService.isDirty(p), "stale after adopt");
			Loadout adopted = LoadoutService.get(p);
			helper.assertValueEqual(powers(adopted), List.of("bindweed", "wary", "vein_heart"), Component.literal("entries after adopt"));
			helper.assertTrue(entry(helper, adopted, "vein_heart").sounding(), "vein_heart sounds at stage 1");
			helper.assertFalse(entry(helper, adopted, "bindweed").sounding(), "bindweed does not at stage 1");
		}, "great_serpent");
		helper.succeed();
	}

	/**
	 * The slot changed without an equipment event: get still answers from the cache, the instance check sees the
	 * mismatch and rebuilds once; a second check builds nothing.
	 */
	@GameTest
	public void staleEntryRebuilds(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			FakePlayer p = TestUtil.fakePlayer(helper, GameType.SURVIVAL);
			// Issued first: an issue is a registry mutation, which makes every loadout stale by itself
			ItemStack axe = TestUtil.master(helper, "windfall", p.nameAndId());
			p.setItemSlot(EquipmentSlot.MAINHAND, TestUtil.master(helper, "great_serpent", p.nameAndId()));
			Loadout before = LoadoutService.get(p);
			LoadoutEntry bindweed = entry(helper, before, "bindweed");
			helper.assertTrue(LoadoutService.carries(p, bindweed), "the slot carries the entry's instance");
			p.setItemSlot(EquipmentSlot.MAINHAND, axe);
			helper.assertTrue(LoadoutService.get(p) == before, "no event: the cache answers");
			helper.assertFalse(LoadoutService.carries(p, bindweed), "instance mismatch seen");
			int builds = VeldarAttachments.runtime(p).loadoutBuilds();
			Loadout after = LoadoutService.verified(p);
			helper.assertValueEqual(VeldarAttachments.runtime(p).loadoutBuilds(), builds + 1, Component.literal("rebuilt once"));
			helper.assertValueEqual(powers(after), List.of("berserk", "smoke", "once_human"), Component.literal("the axe's powers (the Берсерк took the Подруб's place, 0.2.13)"));
			helper.assertTrue(LoadoutService.verified(p) == after, "a second check keeps it");
			helper.assertValueEqual(VeldarAttachments.runtime(p).loadoutBuilds(), builds + 1, Component.literal("no second rebuild"));
			// The same item, another instance: the UUID decides, not the item
			ItemStack other = axe.copy();
			ArtifactData data = other.get(VeldarComponents.ARTIFACT);
			other.set(VeldarComponents.ARTIFACT, new ArtifactData(data.schema(), UUID.randomUUID(), data.master(), data.stage(), data.sockets(),
				data.owner(), data.allowed(), data.accessRevision(), data.season()));
			p.setItemSlot(EquipmentSlot.MAINHAND, other);
			helper.assertFalse(LoadoutService.carries(p, entry(helper, after, "smoke")), "another instance of the same master");
			Loadout changed = LoadoutService.verified(p);
			helper.assertValueEqual(VeldarAttachments.runtime(p).loadoutBuilds(), builds + 2, Component.literal("rebuilt for the other instance"));
			helper.assertValueEqual(entry(helper, changed, "smoke").instance(), other.get(VeldarComponents.ARTIFACT).instance(),
				Component.literal("the entry follows the instance"));
			helper.assertValueEqual(entry(helper, changed, "smoke").access(), AccessResult.GRANTED, Component.literal("the instance change does not change access"));
		}, "great_serpent", "windfall");
		helper.succeed();
	}

	// A worn piece's grants work only in its armor slot: Ночница in the hand gives nothing
	@GameTest
	public void armorInHandGrantsNothing(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			FakePlayer p = TestUtil.fakePlayer(helper, GameType.SURVIVAL);
			ItemStack helmet = TestUtil.master(helper, "night_hag", p.nameAndId());
			p.setItemSlot(EquipmentSlot.MAINHAND, helmet);
			helper.assertTrue(LoadoutService.get(p).isEmpty(), "no entries from a helmet in the hand");
			p.setItemSlot(EquipmentSlot.MAINHAND, ItemStack.EMPTY);
			p.setItemSlot(EquipmentSlot.HEAD, helmet);
			LoadoutService.markDirty(p);
			helper.assertValueEqual(powers(LoadoutService.get(p)), List.of("patrol", "wicket", "candle"), Component.literal("worn"));
			// The offhand is no power slot
			p.setItemSlot(EquipmentSlot.HEAD, ItemStack.EMPTY);
			p.setItemSlot(EquipmentSlot.OFFHAND, TestUtil.master(helper, "great_serpent", p.nameAndId()));
			LoadoutService.markDirty(p);
			helper.assertTrue(LoadoutService.get(p).isEmpty(), "no entries from the offhand");
		}, "night_hag", "great_serpent");
		helper.succeed();
	}

	// Unissued masters and strangers give entries that never sound; blanks, player artifacts (0.1) and plain items give none
	@GameTest
	public void unissuedAndStrangerNotSounding(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			FakePlayer p = TestUtil.fakePlayer(helper, GameType.SURVIVAL);
			ItemStack unissued = TestUtil.master(helper, "great_serpent", p.nameAndId());
			TestUtil.registry(helper).restore(TestUtil.id("great_serpent"), null);
			p.setItemSlot(EquipmentSlot.MAINHAND, unissued);
			Loadout unissuedLoadout = LoadoutService.get(p);
			helper.assertValueEqual(powers(unissuedLoadout), List.of("bindweed", "wary", "vein_heart"), Component.literal("an unissued master lists its grants"));
			helper.assertValueEqual(sounding(unissuedLoadout), List.of(false, false, false), Component.literal("an unissued master never sounds"));
			helper.assertValueEqual(unissuedLoadout.entries().getFirst().access(), AccessResult.INVALID, Component.literal("unissued master access"));

			ItemStack foreign = TestUtil.master(helper, "night_hag", TestUtil.player());
			p.setItemSlot(EquipmentSlot.MAINHAND, ItemStack.EMPTY);
			p.setItemSlot(EquipmentSlot.HEAD, foreign);
			LoadoutService.markDirty(p);
			Loadout stranger = LoadoutService.get(p);
			helper.assertValueEqual(powers(stranger), List.of("patrol", "wicket", "candle"), Component.literal("a stranger's entries"));
			helper.assertValueEqual(sounding(stranger), List.of(false, false, false), Component.literal("a stranger's entries never sound"));
			helper.assertValueEqual(stranger.entries().getFirst().access(), AccessResult.DENIED, Component.literal("stranger access"));
			helper.assertTrue(stranger.sounding().isEmpty(), "nothing sounds");

			p.setItemSlot(EquipmentSlot.HEAD, ItemStack.EMPTY);
			p.setItemSlot(EquipmentSlot.MAINHAND, new ItemStack(TestUtil.def("great_serpent").item()));
			LoadoutService.markDirty(p);
			helper.assertTrue(LoadoutService.get(p).isEmpty(), "a blank master gives nothing");
			p.setItemSlot(EquipmentSlot.MAINHAND, TestUtil.framed(helper, Items.NETHERITE_PICKAXE, p.nameAndId()));
			LoadoutService.markDirty(p);
			helper.assertTrue(LoadoutService.get(p).isEmpty(), "a player artifact gives nothing without crystals");
		}, "great_serpent", "night_hag");
		helper.succeed();
	}

	@GameTest
	public void upgradeAdditionsKeepOrderDuplicatesAndParams(GameTestHelper helper) {
		Identifier master = TestUtil.id("dry_wind");
		Identifier tuning = Identifier.parse("veldar-test:alpha");
		PowerGrant first = new PowerGrant(TestUtil.id("thirst"), GrantSource.MASTER, PowerKey.NONE, 20, List.of(), 0, 0, Map.of("first", 1.0F));
		PowerGrant second = new PowerGrant(TestUtil.id("thirst"), GrantSource.MASTER, PowerKey.NONE, 20, List.of(), 0, 0, Map.of("second", 1.0F));
		UpgradeTable upgrades = UpgradeTestUtil.table(
			UpgradeTestUtil.stage(master, 2, 1, first),
			UpgradeTestUtil.tuning(master, tuning.toString(), 2, 20, second, UpgradeTestUtil.grant("census", "third")));
		TestUtil.withUpgrades(upgrades, () -> TestUtil.withMasters(helper, () -> {
			FakePlayer p = TestUtil.fakePlayer(helper, GameType.SURVIVAL);
			p.setItemSlot(EquipmentSlot.MAINHAND, TestUtil.master(helper, "dry_wind", p.nameAndId(), 2));
			MasterService.promote(helper.getLevel().getServer(), master, tuning, MasterService.PromoteSource.ADMIN, false);
			Loadout loadout = LoadoutService.get(p);
			List<PowerGrant> thirst = loadout.entries().stream().filter(e -> e.power().id().equals(TestUtil.id("thirst"))).map(LoadoutEntry::grant).toList();
			helper.assertValueEqual(thirst.size(), 3, Component.literal("base grant and both additions, without deduplication"));
			helper.assertValueEqual(thirst.stream().map(PowerGrant::params).toList(),
				List.of(Map.of(), Map.of("first", 1.0F), Map.of("second", 1.0F)), Component.literal("base then stage then tuning additions"));
			for (LoadoutEntry entry : loadout.entries()) {
				helper.assertValueEqual(entry.power().params().get("shared"), 20.0F, Component.literal("last unlocked numeric override"));
			}
		}, "dry_wind"));
		helper.succeed();
	}

	@GameTest
	public void requiresTuningLifecycle(GameTestHelper helper) {
		MinecraftServer server = helper.getLevel().getServer();
		Identifier master = TestUtil.id("dry_wind");
		Identifier tuning = Identifier.parse("veldar-test:alpha");
		PowerGrant conditional = new PowerGrant(TestUtil.id("atonement"), GrantSource.MASTER, PowerKey.H, 0, List.of(), 0, 0,
			Map.of(), 0, Optional.empty(), Optional.of(tuning));
		UpgradeTable upgrades = UpgradeTestUtil.table(UpgradeTestUtil.tuning(master, tuning.toString(), 2, 20));
		TestUtil.withTable(table -> TestUtil.withMasterGrants(table, "dry_wind", grants -> {
			List<PowerGrant> out = new java.util.ArrayList<>(grants);
			out.add(conditional);
			return out;
		}), () -> TestUtil.withUpgrades(upgrades, () -> TestUtil.withMasters(helper, () -> {
			FakePlayer p = TestUtil.fakePlayer(helper, GameType.SURVIVAL);
			ItemStack genuine = TestUtil.master(helper, "dry_wind", p.nameAndId(), 3);
			p.setItemSlot(EquipmentSlot.MAINHAND, genuine);
			helper.assertFalse(entry(helper, LoadoutService.get(p), "atonement").sounding(), "before tuning");
			MasterService.promote(server, master, tuning, MasterService.PromoteSource.ADMIN, false);
			helper.assertTrue(entry(helper, LoadoutService.get(p), "atonement").sounding(), "after tuning at sufficient stage");
			MasterService.setStage(server, master, 1);
			helper.assertFalse(entry(helper, LoadoutService.get(p), "atonement").sounding(), "after lowering below tuning stage");
			MasterService.setStage(server, master, 3);
			helper.assertTrue(entry(helper, LoadoutService.get(p), "atonement").sounding(), "raised again");

			FakePlayer stranger = TestUtil.fakePlayer(helper, GameType.SURVIVAL);
			stranger.setItemSlot(EquipmentSlot.MAINHAND, genuine.copy());
			helper.assertFalse(entry(helper, LoadoutService.get(stranger), "atonement").sounding(), "stranger has no bypass");
			ItemStack older = genuine.copy();
			TestUtil.master(helper, "dry_wind", p.nameAndId(), 3);
			p.setItemSlot(EquipmentSlot.MAINHAND, older);
			helper.assertFalse(entry(helper, LoadoutService.get(p), "atonement").sounding(), "the older stack also requires the current tuning");
			p.setItemSlot(EquipmentSlot.MAINHAND, p.getMainHandItem());
			ItemStack current = TestUtil.master(helper, "dry_wind", p.nameAndId(), 3);
			p.setItemSlot(EquipmentSlot.MAINHAND, current);
			MasterService.setOwner(server, master, TestUtil.player());
			helper.assertFalse(entry(helper, LoadoutService.get(p), "atonement").sounding(), "owner change caps current stage");
		}, "dry_wind")));
		helper.succeed();
	}

	@GameTest
	public void upgradeReloadInvalidatesLoadout(GameTestHelper helper) {
		MinecraftServer server = helper.getLevel().getServer();
		TestUtil.withMasters(helper, () -> {
			FakePlayer p = TestUtil.fakePlayer(helper, GameType.SURVIVAL);
			p.setItemSlot(EquipmentSlot.MAINHAND, TestUtil.master(helper, "dry_wind", p.nameAndId(), 3));
			MasterService.promoteAll(server, TestUtil.id("dry_wind"), MasterService.PromoteSource.ADMIN, false);
			Loadout before = LoadoutService.get(p);
			helper.assertTrue(before.entries().size() > 3, "synthetic upgrade additions are active");
			helper.assertFalse(LoadoutService.isDirty(p), "fresh before reload");
			UpgradeLoader.reloadFrom(server.getResourceManager(), server.registryAccess());
			helper.assertTrue(LoadoutService.isDirty(p), "reload invalidates cached loadouts");
			helper.assertValueEqual(powers(LoadoutService.get(p)), powers(before), Component.literal("same published data after reload"));
		}, "dry_wind");
		helper.succeed();
	}

	// A respawned player (a new entity with the copied runtime state) gets a loadout of its own stacks
	@GameTest
	@SuppressWarnings("removal") // the mock player is the only ServerPlayer that PlayerList.respawn accepts here
	public void respawnRebuilds(GameTestHelper helper) {
		MinecraftServer server = helper.getLevel().getServer();
		TestUtil.withMasters(helper, () -> {
			ServerPlayer player = helper.makeMockServerPlayerInLevel();
			ServerPlayer fresh = null;
			try {
				player.setItemSlot(EquipmentSlot.MAINHAND, TestUtil.master(helper, "great_serpent", player.nameAndId()));
				helper.assertValueEqual(powers(LoadoutService.get(player)), List.of("bindweed", "wary", "vein_heart"), Component.literal("before death"));
				fresh = server.getPlayerList().respawn(player, false, Entity.RemovalReason.KILLED);
				helper.assertTrue(VeldarAttachments.runtime(fresh) == VeldarAttachments.runtime(player), "runtime state copied on death");
				helper.assertTrue(LoadoutService.isDirty(fresh), "stale after the respawn");
				// The inventory was not kept (keepInventory off): nothing in the new hand
				helper.assertTrue(LoadoutService.get(fresh).isEmpty(), "the new player's own stacks");
			} finally {
				ServerPlayer listed = fresh != null ? fresh : player;
				listed.getInventory().clearContent();
				server.getPlayerList().remove(listed);
			}
		}, "great_serpent");
		helper.succeed();
	}
}
