package dev.veldar.test;

import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.players.NameAndId;
import net.minecraft.util.ProblemReporter;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.CraftingInput;
import net.minecraft.world.item.crafting.CraftingRecipe;
import net.minecraft.world.item.crafting.RecipeHolder;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraft.world.level.storage.SavedDataStorage;
import net.minecraft.world.level.storage.TagValueInput;
import net.minecraft.world.level.storage.TagValueOutput;

import net.fabricmc.fabric.api.entity.FakePlayer;
import net.fabricmc.fabric.api.gametest.v1.GameTest;

import dev.veldar.artifact.ArtifactData;
import dev.veldar.artifact.ArtifactSchema;
import dev.veldar.artifact.Artifacts;
import dev.veldar.artifact.Grant;
import dev.veldar.artifact.VeldarSeason;
import dev.veldar.crucible.CrucibleBlockEntity;
import dev.veldar.crucible.PedestalBlockEntity;
import dev.veldar.data.MasterEntry;
import dev.veldar.data.MasterRegistry;
import dev.veldar.item.VeldarBlocks;
import dev.veldar.item.VeldarItems;
import dev.veldar.master.MasterItems;
import dev.veldar.upgrade.UpgradeAdditions;
import dev.veldar.upgrade.UpgradeTable;

public final class CrucibleIntegrationGameTest {
	private static final BlockPos CENTRE = new BlockPos(5, 1, 5);
	private static final Identifier MASTER = TestUtil.id("dry_wind");

	@GameTest(maxTicks = 600)
	public void chunkUnloadReloadsAllPersistentContents(GameTestHelper helper) {
		ServerLevel level = helper.getLevel();
		BlockPos centre = ObeliskTestUtil.far(23);
		BlockPos pedestalPos = centre.north(2);
		ChunkPos chunk = ChunkPos.containing(centre);
		helper.assertFalse(level.hasChunkAt(centre), "the isolated chunk starts unloaded");
		level.getChunk(chunk.x(), chunk.z());
		level.setChunkForced(chunk.x(), chunk.z(), true);
		level.setBlock(centre, VeldarBlocks.CRUCIBLE.defaultBlockState(), 3);
		level.setBlock(pedestalPos, VeldarBlocks.PEDESTAL.defaultBlockState(), 3);
		CrucibleBlockEntity original = (CrucibleBlockEntity) level.getBlockEntity(centre);
		PedestalBlockEntity originalPedestal = (PedestalBlockEntity) level.getBlockEntity(pedestalPos);
		NameAndId owner = TestUtil.player();
		UUID other = UUID.randomUUID();
		ItemStack stock = new ItemStack(Items.DIAMOND, 3);
		stock.set(net.minecraft.core.component.DataComponents.CUSTOM_NAME, Component.literal("persistent stock"));
		original.setStock(owner.id(), List.of(stock));
		original.setStock(other, List.of(new ItemStack(Items.EMERALD, 2)));
		originalPedestal.placeItem(new ItemStack(Items.IRON_INGOT));
		TestUtil.withMasters(helper, () -> {
			ItemStack genuine = TestUtil.master(helper, "dry_wind", owner);
			helper.assertTrue(original.placeItem(level, owner.id(), genuine), "the genuine centre item is stored");
		}, "dry_wind");
		CompoundTag savedCrucible = original.saveWithFullMetadata(TestUtil.regs(helper));
		CompoundTag savedPedestal = originalPedestal.saveWithFullMetadata(TestUtil.regs(helper));
		level.getChunkSource().save(true);
		level.setChunkForced(chunk.x(), chunk.z(), false);
		boolean[] done = {false};
		helper.onEachTick(() -> {
			if (done[0] || level.getChunkSource().getChunkNow(chunk.x(), chunk.z()) != null
				|| !original.isRemoved() || !originalPedestal.isRemoved()) return;
			try {
				level.getChunk(chunk.x(), chunk.z());
				level.setChunkForced(chunk.x(), chunk.z(), true);
				BlockEntity loadedEntity = level.getBlockEntity(centre);
				BlockEntity loadedPedestalEntity = level.getBlockEntity(pedestalPos);
				helper.assertTrue(loadedEntity instanceof CrucibleBlockEntity loaded && loaded != original,
					"the chunk read creates a new crucible object");
				helper.assertTrue(loadedPedestalEntity instanceof PedestalBlockEntity loadedPedestal && loadedPedestal != originalPedestal,
					"the chunk read creates a new pedestal object");
				CrucibleBlockEntity loaded = (CrucibleBlockEntity) loadedEntity;
				PedestalBlockEntity loadedPedestal = (PedestalBlockEntity) loadedPedestalEntity;
				helper.assertValueEqual(loaded.saveWithFullMetadata(TestUtil.regs(helper)), savedCrucible,
					Component.literal("centre item and both UUID stocks survive a real chunk reload"));
				helper.assertValueEqual(loadedPedestal.saveWithFullMetadata(TestUtil.regs(helper)), savedPedestal,
					Component.literal("pedestal item survives a real chunk reload"));
				helper.assertTrue(ItemStack.matches(stock, loaded.getStock(owner.id()).getFirst()), "owner stock components survive");
				helper.assertTrue(ItemStack.matches(new ItemStack(Items.EMERALD, 2), loaded.getStock(other).getFirst()),
					"the other UUID stock remains separate");
				level.setChunkForced(chunk.x(), chunk.z(), false);
				done[0] = true;
				helper.succeed();
			} catch (RuntimeException | Error error) {
				level.setChunkForced(chunk.x(), chunk.z(), false);
				done[0] = true;
				throw error;
			}
		});
		helper.runAtTickTime(595, () -> {
			if (!done[0]) {
				level.setChunkForced(chunk.x(), chunk.z(), false);
				helper.fail("the isolated chunk did not unload and reload");
			}
		});
	}

	@GameTest(maxTicks = 400)
	public void realReloadKeepsContentsAndRecipe(GameTestHelper helper) {
		MinecraftServer server = helper.getLevel().getServer();
		helper.setBlock(CENTRE, VeldarBlocks.CRUCIBLE);
		BlockPos pedestalPos = CENTRE.north(2);
		helper.setBlock(pedestalPos, VeldarBlocks.PEDESTAL);
		CrucibleBlockEntity crucible = CrucibleTestUtil.crucible(helper, CENTRE);
		PedestalBlockEntity pedestal = CrucibleTestUtil.pedestal(helper, pedestalPos);
		NameAndId owner = TestUtil.player();
		UUID other = UUID.randomUUID();
		crucible.setStock(owner.id(), List.of(new ItemStack(Items.DIAMOND, 3)));
		crucible.setStock(other, List.of(new ItemStack(Items.EMERALD, 2)));
		pedestal.placeItem(new ItemStack(Items.IRON_INGOT));
		TestUtil.withMasters(helper, () -> {
			ItemStack genuine = TestUtil.master(helper, "dry_wind", owner);
			helper.assertTrue(crucible.placeItem(helper.getLevel(), owner.id(), genuine), "centre item stored before reload");
		}, "dry_wind");
		CompoundTag before = crucible.saveWithFullMetadata(TestUtil.regs(helper));
		CompoundTag pedestalBefore = pedestal.saveWithFullMetadata(TestUtil.regs(helper));
		Object oldResources = server.getRecipeManager();
		boolean[] accepted = {false};
		server.getCommands().performPrefixedCommand(server.createCommandSourceStack().withCallback((success, result) ->
			accepted[0] = success), "reload");
		boolean[] done = {false};
		helper.onEachTick(() -> {
			if (done[0] || server.getRecipeManager() == oldResources) return;
			try {
				helper.assertTrue(accepted[0], "real /reload accepted");
				CrucibleBlockEntity after = CrucibleTestUtil.crucible(helper, CENTRE);
				PedestalBlockEntity pedestalAfter = CrucibleTestUtil.pedestal(helper, pedestalPos);
				helper.assertValueEqual(after.saveWithFullMetadata(TestUtil.regs(helper)), before,
					Component.literal("/reload preserves centre item and both stocks"));
				helper.assertValueEqual(pedestalAfter.saveWithFullMetadata(TestUtil.regs(helper)), pedestalBefore,
					Component.literal("/reload preserves pedestal item"));
				assertRecipe(helper);
				done[0] = true;
				helper.succeed();
			} catch (RuntimeException | Error error) {
				done[0] = true;
				throw error;
			}
		});
		helper.runAtTickTime(395, () -> {
			if (!done[0]) helper.fail("real /reload did not publish new server resources");
		});
	}

	@GameTest
	public void legacy032StorageAndInventorySurviveFreshReads(GameTestHelper helper) throws Exception {
		MinecraftServer server = helper.getLevel().getServer();
		NameAndId owner = TestUtil.player();
		UUID instance = UUID.randomUUID();
		Identifier tuning = Identifier.parse("veldar-test:alpha");
		Identifier unknown = Identifier.parse("veldar-test:retired_0_3_2");
		MasterEntry entry = new MasterEntry(instance, Optional.of(Grant.of(owner)), List.of(), 2, 3, Set.of(tuning), 9, 1234L,
			Optional.empty());
		MasterEntry unknownEntry = new MasterEntry(UUID.randomUUID(), Optional.empty(), List.of(), 1, 1, Set.of(), 4, 55L,
			Optional.empty());
		UpgradeTable upgrades = UpgradeTestUtil.table(
			UpgradeTestUtil.stage(MASTER, 2, 10, UpgradeTestUtil.grant("thirst", "legacy-stage")),
			UpgradeTestUtil.tuning(MASTER, tuning.toString(), 2, 20, UpgradeTestUtil.grant("census", "legacy-tuning")));
		UpgradeAdditions expectedUpgrade = upgrades.additions(MASTER, entry);
		helper.assertValueEqual(expectedUpgrade.params().get("shared"), 20.0F, Component.literal("legacy fixture has a real upgrade result"));

		Path storagePath = server.getWorldPath(LevelResource.ROOT).resolve("data").resolve("crucible-032-" + UUID.randomUUID());
		try (SavedDataStorage storage = new SavedDataStorage(storagePath, server.getFixerUpper(), server.registryAccess())) {
			MasterRegistry legacy = storage.computeIfAbsent(MasterRegistry.TYPE);
			legacy.restore(MASTER, entry);
			legacy.restore(unknown, unknownEntry);
			storage.saveAndJoin();
		}
		try (SavedDataStorage reopened = new SavedDataStorage(storagePath, server.getFixerUpper(), server.registryAccess())) {
			MasterRegistry loaded = reopened.computeIfAbsent(MasterRegistry.TYPE);
			helper.assertValueEqual(loaded.entry(MASTER), entry, Component.literal("fresh 0.3.2-format storage read keeps peak and tuning"));
			helper.assertValueEqual(loaded.entry(unknown), unknownEntry, Component.literal("unknown master id survives fresh storage read"));
			helper.assertValueEqual(upgrades.additions(MASTER, loaded.entry(MASTER)), expectedUpgrade,
				Component.literal("freshly read legacy entry gives the same upgrade result"));
			reopened.saveAndJoin();
		}
		try (SavedDataStorage reread = new SavedDataStorage(storagePath, server.getFixerUpper(), server.registryAccess())) {
			MasterRegistry loadedAgain = reread.computeIfAbsent(MasterRegistry.TYPE);
			helper.assertValueEqual(loadedAgain.entry(MASTER), entry, Component.literal("re-saving preserves legacy master semantics"));
			helper.assertValueEqual(loadedAgain.entry(unknown), unknownEntry, Component.literal("re-saving preserves unknown id"));
			helper.assertValueEqual(upgrades.additions(MASTER, loadedAgain.entry(MASTER)), expectedUpgrade,
				Component.literal("re-saving preserves the upgrade result"));
		}

		ArtifactData artifactData = new ArtifactData(ArtifactSchema.CURRENT, instance, Optional.of(MASTER), 2, List.of(),
			Optional.of(Grant.of(owner)), List.of(), entry.revision(), VeldarSeason.CURRENT);
		ItemStack artifact = MasterItems.create(TestUtil.def("dry_wind"), server.registryAccess(), artifactData);
		FakePlayer legacyPlayer = TestUtil.fakePlayer(helper, GameType.SURVIVAL);
		legacyPlayer.getInventory().setItem(0, artifact);
		legacyPlayer.getInventory().setItem(1, new ItemStack(Items.DIAMOND, 7));
		TagValueOutput output = TagValueOutput.createWithContext(ProblemReporter.DISCARDING, TestUtil.regs(helper));
		legacyPlayer.saveWithoutId(output);
		FakePlayer loadedPlayer = TestUtil.fakePlayer(helper, GameType.SURVIVAL);
		loadedPlayer.load(TagValueInput.create(ProblemReporter.DISCARDING, TestUtil.regs(helper), output.buildResult()));
		TestUtil.assertSame(helper, artifact, loadedPlayer.getInventory().getItem(0), "legacy inventory artifact after fresh read");
		helper.assertTrue(ItemStack.matches(new ItemStack(Items.DIAMOND, 7), loadedPlayer.getInventory().getItem(1)),
			"neighbouring inventory stack survives");
		helper.assertValueEqual(Artifacts.data(loadedPlayer.getInventory().getItem(0)), artifactData,
			Component.literal("ArtifactData is unchanged before any crucible interaction"));
		legacyPlayer.getInventory().clearContent();
		loadedPlayer.getInventory().clearContent();
		helper.succeed();
	}

	private static void assertRecipe(GameTestHelper helper) {
		ResourceKey<net.minecraft.world.item.crafting.Recipe<?>> key = ResourceKey.create(Registries.RECIPE, TestUtil.id("crucible"));
		RecipeHolder<?> holder = helper.getLevel().getServer().getRecipeManager().byKey(key).orElseThrow();
		CraftingRecipe recipe = (CraftingRecipe) holder.value();
		List<ItemStack> ingredients = List.of(new ItemStack(Items.IRON_INGOT), new ItemStack(Items.IRON_INGOT),
			new ItemStack(Items.IRON_INGOT), new ItemStack(Items.IRON_INGOT), new ItemStack(Items.BLAST_FURNACE));
		CraftingInput input = CraftingInput.of(5, 1, ingredients);
		helper.assertTrue(recipe.matches(input, helper.getLevel()), "reloaded recipe accepts the exact five ingredients");
		helper.assertTrue(recipe.assemble(input).is(VeldarItems.CRUCIBLE), "reloaded recipe assembles the crucible");
		helper.assertFalse(recipe.matches(CraftingInput.of(4, 1, ingredients.subList(0, 4)), helper.getLevel()),
			"reloaded recipe rejects a missing ingredient");
		helper.assertFalse(recipe.matches(CraftingInput.of(6, 1, java.util.stream.Stream.concat(ingredients.stream(),
			java.util.stream.Stream.of(new ItemStack(Items.DIRT))).toList()), helper.getLevel()),
			"reloaded recipe rejects an extra ingredient");
	}
}
