package dev.veldar.test;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import com.mojang.serialization.DynamicOps;

import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.IntTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.StringTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.players.NameAndId;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraft.world.level.storage.SavedDataStorage;

import net.fabricmc.fabric.api.gametest.v1.GameTest;

import dev.veldar.artifact.ArtifactData;
import dev.veldar.artifact.ArtifactSchema;
import dev.veldar.artifact.Grant;
import dev.veldar.artifact.VeldarSeason;
import dev.veldar.artifact.OpalData;
import dev.veldar.data.MasterEntry;
import dev.veldar.data.MasterRegistry;
import dev.veldar.master.MasterDef;
import dev.veldar.master.MasterItems;
import dev.veldar.master.MasterService;
import dev.veldar.master.MasterService.PromoteSource;
import dev.veldar.master.MasterService.PromoteStatus;
import dev.veldar.master.MasterService.Promotion;
import dev.veldar.power.PowerGrant;
import dev.veldar.upgrade.UpgradeAdditions;
import dev.veldar.upgrade.UpgradeLoader;
import dev.veldar.upgrade.UpgradeReloadResult;
import dev.veldar.upgrade.UpgradeStep;
import dev.veldar.upgrade.UpgradeTable;
import dev.veldar.upgrade.Upgrades;

public class UpgradeGameTest {
	private static final Identifier MASTER = TestUtil.id("dry_wind");
	private static final Identifier OTHER = TestUtil.id("iron_heart");
	private static final Identifier ALPHA = Identifier.parse("veldar-test:alpha");
	private static final Identifier ZETA = Identifier.parse("veldar-test:zeta");

	@GameTest
	public void oldNbtDefaultsAndRoundTrip(GameTestHelper helper) {
		UUID instance = UUID.randomUUID();
		for (int stage : List.of(0, 1, 3)) {
			CompoundTag old = oldEntry(instance, stage);
			MasterEntry decoded = MasterEntry.CODEC.parse(NbtOps.INSTANCE, old).getOrThrow();
			helper.assertValueEqual(decoded.stage(), stage, Component.literal("old stage"));
			helper.assertValueEqual(decoded.peak(), stage, Component.literal("peak defaults from decoded stage"));
			helper.assertValueEqual(decoded.tuning(), Set.of(), Component.literal("old tuning"));
			helper.assertValueEqual(decoded.instance(), instance, Component.literal("old instance"));
		}
		CompoundTag recovered = oldEntry(instance, 3);
		recovered.put("peak", IntTag.valueOf(1));
		helper.assertValueEqual(MasterEntry.CODEC.parse(NbtOps.INSTANCE, recovered).getOrThrow().peak(), 3,
			Component.literal("peak below stage is repaired"));
		CompoundTag excessive = oldEntry(instance, 1);
		excessive.put("peak", IntTag.valueOf(ArtifactData.MAX_STAGE + 1));
		helper.assertTrue(MasterEntry.CODEC.parse(NbtOps.INSTANCE, excessive).error().isPresent(), "peak above maximum is rejected");
		excessive.put("peak", StringTag.valueOf("high"));
		helper.assertTrue(MasterEntry.CODEC.parse(NbtOps.INSTANCE, excessive).error().isPresent(), "non-numeric peak is rejected");
		CompoundTag badTuning = oldEntry(instance, 1);
		ListTag ids = new ListTag();
		ids.add(StringTag.valueOf("not a technical id"));
		badTuning.put("tuning", ids);
		helper.assertTrue(MasterEntry.CODEC.parse(NbtOps.INSTANCE, badTuning).error().isPresent(), "bad tuning id is rejected");

		MasterEntry entry = new MasterEntry(instance, Optional.empty(), List.of(), 2, 3,
			new java.util.LinkedHashSet<>(List.of(ZETA, ALPHA, ALPHA)), 8, 42L, Optional.empty());
		DynamicOps<Tag> ops = TestUtil.regs(helper).createSerializationContext(NbtOps.INSTANCE);
		Tag encoded = MasterEntry.CODEC.encodeStart(ops, entry).getOrThrow();
		MasterEntry back = MasterEntry.CODEC.parse(ops, encoded).getOrThrow();
		helper.assertValueEqual(back, entry, Component.literal("full entry round trip"));
		helper.assertValueEqual(List.copyOf(back.tuning()), List.of(ALPHA, ZETA), Component.literal("deterministic tuning order"));
		helper.assertValueEqual(MasterEntry.CODEC.encodeStart(ops, back).getOrThrow(), encoded, Component.literal("deterministic encoding"));
		MasterEntry legacyJava = new MasterEntry(instance, Optional.empty(), List.of(), 2, 7, 3L, Optional.empty());
		helper.assertValueEqual(legacyJava.peak(), 2, Component.literal("old Java constructor peak"));
		helper.assertTrue(legacyJava.tuning().isEmpty(), "old Java constructor tuning");
		helper.succeed();
	}

	@GameTest
	public void promoteAndOwnerLifecycle(GameTestHelper helper) {
		MinecraftServer server = helper.getLevel().getServer();
		UpgradeTable before = Upgrades.table();
		UpgradeTable table = UpgradeTestUtil.table(
			UpgradeTestUtil.tuning(MASTER, ALPHA.toString(), 2, 20, UpgradeTestUtil.grant("thirst", "a")),
			UpgradeTestUtil.tuning(MASTER, ZETA.toString(), 3, 30, UpgradeTestUtil.grant("census", "z")));
		TestUtil.withMasters(helper, () -> {
			try {
				Upgrades.restore(table);
				MasterRegistry registry = TestUtil.registry(helper);
				NameAndId owner = TestUtil.player();
				MasterService.reissue(server, TestUtil.def("dry_wind"), owner, 1);
				MasterEntry otherBefore = registry.entry(OTHER);
				helper.assertValueEqual(MasterService.promote(server, MASTER, ALPHA, PromoteSource.ADMIN, false).status(),
					PromoteStatus.UNAVAILABLE, Component.literal("insufficient current stage"));
				helper.assertValueEqual(MasterService.promote(server, MASTER, 2, PromoteSource.ADMIN, false).status(),
					PromoteStatus.CHANGED, Component.literal("stage promote"));
				helper.assertValueEqual(MasterService.promote(server, MASTER, ALPHA, PromoteSource.ADMIN, false).status(),
					PromoteStatus.CHANGED, Component.literal("tuning promote"));
				MasterEntry promoted = registry.entry(MASTER);
				helper.assertValueEqual(promoted.peak(), 2, Component.literal("peak follows promotion"));
				registry.setDirty(false);
				int revision = promoted.revision();
				helper.assertValueEqual(MasterService.promote(server, MASTER, ALPHA, PromoteSource.ADMIN, true).status(),
					PromoteStatus.UNCHANGED, Component.literal("idempotent tuning"));
				helper.assertFalse(registry.isDirty(), "repeat does not dirty registry");
				helper.assertValueEqual(registry.entry(MASTER).revision(), revision, Component.literal("repeat does not revise"));
				helper.assertValueEqual(MasterService.promote(server, MASTER, 4, PromoteSource.ADMIN, false).status(),
					PromoteStatus.OUT_OF_RANGE, Component.literal("upper stage boundary"));
				helper.assertValueEqual(MasterService.promote(server, MASTER, -1, PromoteSource.ADMIN, false).status(),
					PromoteStatus.OUT_OF_RANGE, Component.literal("lower stage boundary"));
				helper.assertValueEqual(MasterService.promote(server, MASTER, Identifier.parse("veldar-test:missing"),
					PromoteSource.ADMIN, true).status(), PromoteStatus.UNKNOWN_TUNING, Component.literal("force keeps referential integrity"));
				helper.assertTrue(java.util.Objects.equals(registry.entry(OTHER), otherBefore), "other entry unchanged");

				MasterService.setStage(server, MASTER, 3);
				MasterService.promote(server, MASTER, ZETA, PromoteSource.ADMIN, false);
				MasterEntry high = registry.entry(MASTER);
				MasterService.setOwner(server, MASTER, TestUtil.player());
				MasterEntry changedOwner = registry.entry(MASTER);
				helper.assertValueEqual(changedOwner.stage(), 1, Component.literal("owner stage cap"));
				helper.assertValueEqual(changedOwner.peak(), high.peak(), Component.literal("owner keeps peak"));
				helper.assertValueEqual(changedOwner.tuning(), high.tuning(), Component.literal("owner keeps tuning"));
				MasterService.reissue(server, TestUtil.def("dry_wind"), TestUtil.player());
				helper.assertTrue(registry.entry(MASTER).tuning().isEmpty(), "reissue starts a new tuning cycle");
				helper.assertValueEqual(registry.entry(MASTER).peak(), 1, Component.literal("reissue starts a new peak cycle"));
			} finally {
				Upgrades.restore(before);
			}
		}, "dry_wind");
		helper.succeed();
	}

	@GameTest
	public void additionsOrderingAndCurrentStage(GameTestHelper helper) {
		UpgradeTable table = UpgradeTestUtil.table(
			UpgradeTestUtil.tuning(MASTER, ZETA.toString(), 2, 30, UpgradeTestUtil.grant("census", "z1"), UpgradeTestUtil.grant("drought", "z2")),
			UpgradeTestUtil.stage(MASTER, 2, 1, UpgradeTestUtil.grant("drought", "s")),
			UpgradeTestUtil.tuning(MASTER, ALPHA.toString(), 2, 20, UpgradeTestUtil.grant("thirst", "a")));
		MasterEntry base = new MasterEntry(UUID.randomUUID(), Optional.empty(), List.of(), 1, 2, Set.of(), 1, 0, Optional.empty(), Optional.of(OpalData.CLEAN.charged()));
		MasterEntry raised = base.withStage(2, 2);
		MasterEntry forward = registryWithTuning(raised, List.of(ALPHA, ZETA));
		MasterEntry reverse = registryWithTuning(raised, List.of(ZETA, ALPHA));
		UpgradeAdditions a = table.additions(MASTER, forward);
		UpgradeAdditions b = table.additions(MASTER, reverse);
		helper.assertValueEqual(a, b, Component.literal("reverse acquisition has the same merge"));
		helper.assertValueEqual(a.grants().stream().map(PowerGrant::params).toList(),
			List.of(java.util.Map.of("s", 1.0F), java.util.Map.of("a", 1.0F), java.util.Map.of("z1", 1.0F), java.util.Map.of("z2", 1.0F)),
			Component.literal("stage then lexicographic tuning, lists concatenated"));
		helper.assertValueEqual(a.params().get("shared"), 30.0F, Component.literal("numeric parameters are last wins"));
		MasterEntry lowered = forward.withStage(base.stage(), base.revision());
		helper.assertValueEqual(table.additions(MASTER, lowered), UpgradeAdditions.EMPTY, Component.literal("peak and tuning do not bypass stage"));
		helper.succeed();
	}

	@GameTest
	public void reloadWholeFilesAndErrors(GameTestHelper helper) {
		MinecraftServer server = helper.getLevel().getServer();
		UpgradeTable before = Upgrades.table();
		TestUtil.withMasters(helper, () -> {
			try {
				MasterService.reissue(server, TestUtil.def("dry_wind"), TestUtil.player(), 3);
				MasterEntry beforeReload = TestUtil.registry(helper).entry(MASTER);
				UpgradeReloadResult result = UpgradeLoader.reloadFrom(server.getResourceManager(), server.registryAccess());
				helper.assertTrue(result.errors().size() >= 2, "malformed JSON and codec errors are collected: " + result.errors());
				helper.assertTrue(result.errors().stream().anyMatch(e -> e.contains("malformed.json")), "malformed file named");
				helper.assertTrue(result.errors().stream().anyMatch(e -> e.contains("bad_codec.json")), "codec file named");
				helper.assertValueEqual(result.table().availableTuning(MASTER), List.of(ALPHA, ZETA, TestUtil.id("census_radius")),
					Component.literal("valid neighbours survive"));
				helper.assertValueEqual(TestUtil.registry(helper).entry(MASTER), beforeReload, Component.literal("reload does not change entry"));
				MasterService.promoteAll(server, MASTER, PromoteSource.ADMIN, false);
				UpgradeAdditions additions = Upgrades.additions(TestUtil.registry(helper).entry(MASTER));
				helper.assertValueEqual(additions.params().get("shared"), 30.0F, Component.literal("published table supplies merged additions"));
				helper.assertValueEqual(additions.params().get("census_radius"), 18.0F, Component.literal("shipped tuning supplies the extended radius"));
				helper.assertValueEqual(additions.grants().size(), 4, Component.literal("all valid additions published"));
				helper.assertTrue(result.table().tuning(MASTER, Identifier.parse("veldar-test:bad_codec")).isEmpty(),
					"bad file contributes no partial tuning");
				int revision = TestUtil.registry(helper).entry(MASTER).revision();
				UpgradeReloadResult repeated = UpgradeLoader.reloadFrom(server.getResourceManager(), server.registryAccess());
				helper.assertValueEqual(TestUtil.registry(helper).entry(MASTER).revision(), revision, Component.literal("repeat reload keeps registry revision"));
				helper.assertTrue(repeated.table().revision() > result.table().revision(), "each actual publication advances table revision");
			} finally {
				Upgrades.restore(before);
			}
		}, "dry_wind");
		helper.succeed();
	}

	@GameTest
	public void savedDataStorageRestartModel(GameTestHelper helper) throws Exception {
		MinecraftServer server = helper.getLevel().getServer();
		UpgradeTable before = Upgrades.table();
		UpgradeTable table = UpgradeTestUtil.table(UpgradeTestUtil.tuning(MASTER, ALPHA.toString(), 1, 20, UpgradeTestUtil.grant("thirst", "a")));
		MasterRegistry registry = TestUtil.registry(helper);
		Optional<MasterEntry> original = Optional.ofNullable(registry.entry(MASTER));
		SavedDataStorage reopened = null;
		try {
			Upgrades.restore(table);
			MasterService.reissue(server, TestUtil.def("dry_wind"), TestUtil.player(), 1);
			MasterService.promote(server, MASTER, ALPHA, PromoteSource.ADMIN, false);
			MasterService.setStage(server, MASTER, 3);
			MasterEntry expected = registry.entry(MASTER);
			server.getDataStorage().saveAndJoin();
			reopened = new SavedDataStorage(server.getWorldPath(LevelResource.ROOT).resolve("data"), server.getFixerUpper(), server.registryAccess());
			MasterRegistry loaded = reopened.computeIfAbsent(MasterRegistry.TYPE);
			helper.assertTrue(loaded != registry, "new storage returns a new registry object");
			MasterEntry actual = loaded.entry(MASTER);
			helper.assertValueEqual(actual, expected, Component.literal("real SavedDataStorage save and fresh read"));
			registry = null;
			expected = null;
			UpgradeAdditions additions = table.additions(MASTER, actual);
			helper.assertValueEqual(additions.params().get("shared"), 20.0F, Component.literal("freshly loaded entry drives additions"));
			helper.assertValueEqual(actual.peak(), 3, Component.literal("freshly loaded peak"));
			helper.assertValueEqual(actual.tuning(), Set.of(ALPHA), Component.literal("freshly loaded tuning"));
		} finally {
			if (reopened != null) reopened.close();
			MasterRegistry live = TestUtil.registry(helper);
			live.restore(MASTER, original.orElse(null));
			live.setDirty(true);
			server.getDataStorage().saveAndJoin();
			Upgrades.restore(before);
		}
		helper.succeed();
	}

	@GameTest
	public void adoptStartsFreshCycle(GameTestHelper helper) {
		MinecraftServer server = helper.getLevel().getServer();
		TestUtil.withMasters(helper, () -> {
			MasterRegistry registry = TestUtil.registry(helper);
			registry.restore(MASTER, null);
			MasterDef def = TestUtil.def("dry_wind");
			UUID instance = UUID.randomUUID();
			NameAndId owner = TestUtil.player();
			ItemStack stack = MasterItems.create(def, server.registryAccess(), new ArtifactData(ArtifactSchema.CURRENT, instance,
				Optional.of(MASTER), 3, List.of(), Optional.of(Grant.of(owner)), List.of(), 9, VeldarSeason.CURRENT));
			MasterService.adopt(server, stack, owner);
			helper.assertValueEqual(registry.entry(MASTER).peak(), 3, Component.literal("adopt peak equals recovered stage"));
			helper.assertTrue(registry.entry(MASTER).tuning().isEmpty(), "adopt has no tuning evidence in the old snapshot");
		}, "dry_wind");
		helper.succeed();
	}

	private static CompoundTag oldEntry(UUID instance, int stage) {
		CompoundTag tag = new CompoundTag();
		tag.putIntArray("instance", net.minecraft.core.UUIDUtil.uuidToIntArray(instance));
		tag.put("stage", IntTag.valueOf(stage));
		return tag;
	}

	private static MasterEntry registryWithTuning(MasterEntry base, List<Identifier> order) {
		MasterRegistry registry = new MasterRegistry();
		registry.restore(MASTER, base);
		for (Identifier id : order) registry.addTuning(MASTER, id);
		return registry.entry(MASTER);
	}
}
