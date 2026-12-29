package dev.veldar.test;

import java.util.ArrayDeque;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import net.fabricmc.fabric.api.gametest.v1.GameTest;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.ProblemReporter;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.MenuProvider;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.level.storage.TagValueInput;
import net.minecraft.world.level.storage.TagValueOutput;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

import dev.veldar.crafting.WorkbenchMenu;
import dev.veldar.crucible.CrucibleLayout;
import dev.veldar.crystal.CrystalKind;
import dev.veldar.item.VeldarBlocks;
import dev.veldar.item.VeldarItems;
import dev.veldar.izbornik.BookMenu;
import dev.veldar.izbornik.Diagram;
import dev.veldar.izbornik.GuardSign;
import dev.veldar.izbornik.Izbornik;
import dev.veldar.izbornik.Journal;
import dev.veldar.izbornik.Knowledge;
import dev.veldar.mana.ManaService;
import dev.veldar.rite.crucible.SecondTuning;
import dev.veldar.rite.crucible.ThirdStageAdditions;
import dev.veldar.sensitive.SensitiveKind;

public final class IzbornikKnowledgeGameTest {
	private static final int FIRST_SAMPLE = Knowledge.CRYSTAL;
	private static final int LEGACY_WOOD_SAMPLES = 7;

	private static final int COMPLETE_KNOWLEDGE = Knowledge.CUTTING
		| Knowledge.POWDER | Knowledge.VELADIUM | Knowledge.CRUCIBLE;
	private static final int[][] GROUPS = {
		{21, 22, 23, 24}, {25, 26, 27, 28, 29}, {30, 31, 32, 33, 34}, {60, 61, 62, 63, 64, 65, 66, 67, 68, 69},
		{70, 71, 72, 73}, {74, 75}, {76, 77, 78, 79, 80, 81, 82, 83}
	};

	@GameTest
	public void journalHasNoResearchCyclesAndAllRoutesOpen(GameTestHelper helper) {
		var entries = Journal.entries();
		var proven = new HashSet<Integer>();
		var technologies = new HashSet<Integer>();
		var visit = new ArrayDeque<Integer>();
		var reached = new HashSet<Integer>();
		for (var entry : entries) {
			int id = entry.id();
			helper.assertValueEqual(Journal.canonical(id), id, "only canonical entries appear on the map");
			helper.assertTrue(entry.icon() != Items.AIR && !entry.lines().isEmpty(), "illustrated entry " + id);
			helper.assertTrue(Journal.unlocked(id, COMPLETE_KNOWLEDGE, true, true), "reachable entry " + id);
			verifyPrerequisites(helper, id, proven, new HashSet<>());
			if (entry.branch() != 1 && entry.branch() != 4) technologies.add(id);
		}
		visit.add(17);
		while (!visit.isEmpty()) {
			int id = visit.removeFirst();
			if (!reached.add(id)) continue;
			visit.addAll(Journal.get(id).links());
			visit.addAll(Journal.parents(id));
		}
		helper.assertValueEqual(reached.size(), entries.size(), "every entry reachable through links");

		visit.add(17);
		reached.clear();
		while (!visit.isEmpty()) {
			int id = visit.removeFirst();
			if (!technologies.contains(id) || !reached.add(id)) continue;
			visit.addAll(Journal.parents(id));
			for (int candidate : technologies) {
				if (Journal.parents(candidate).contains(id)) visit.add(candidate);
			}
		}
		helper.assertValueEqual(reached, technologies, "displayed prerequisite edges connect the technology map");

		for (int id : new int[]{6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16, 17, 18, 30, 50}) {
			helper.assertTrue(Journal.unlocked(id, 0, false, false), "starter route " + id);
		}
		helper.assertTrue(entries.stream().noneMatch(entry -> entry.id() >= 0 && entry.id() <= 3),
			"the retired sample articles are absent");
		helper.assertFalse(Journal.unlocked(21, Knowledge.VELADIUM, false, false), "armour requires powder");
		helper.assertTrue(Journal.unlocked(21, Knowledge.VELADIUM | Knowledge.POWDER, false, false), "early ingot");
		helper.assertFalse(Journal.unlocked(71, 0, false, false), "upgrade inherits crucible study");
		helper.assertTrue(Journal.unlocked(71, Knowledge.CRUCIBLE, false, false), "upgrade research");
		for (int mask = 0; mask <= COMPLETE_KNOWLEDGE; mask++) {
			helper.assertValueEqual(Journal.unlocked(25, mask, false, false), Knowledge.canCut(mask), "server and journal agree on cutting");
		}
		helper.assertFalse(Journal.unlocked(Journal.ENCOUNTER, COMPLETE_KNOWLEDGE, true, false), "a sign is not a meeting");
		helper.assertTrue(Journal.unlocked(Journal.SIGN_TRACE, 0, true, false), "sign links the two branches");
		helper.succeed();
	}

	private static void verifyPrerequisites(GameTestHelper helper, int id, Set<Integer> proven, Set<Integer> path) {
		if (proven.contains(id)) return;
		helper.assertTrue(path.add(id), "research prerequisite cycle " + path);
		var prerequisites = Journal.parents(id);
		helper.assertValueEqual(Set.copyOf(prerequisites).size(), prerequisites.size(), "one edge per prerequisite of " + id);
		for (int parent : prerequisites) {
			helper.assertValueEqual(Journal.get(parent).id(), parent, "prerequisite points to a displayed node");
			verifyPrerequisites(helper, parent, proven, path);
		}
		path.remove(id);
		proven.add(id);
	}

	@GameTest
	public void relatedRecipesKeepIndividualPagesUnderOneKnowledgeNode(GameTestHelper helper) {
		for (int[] group : GROUPS) {
			int root = group[0];
			var variants = Journal.variants(root);
			helper.assertValueEqual(variants.size(), group.length, "every recipe has a page under " + root);
			var titles = new HashSet<>();
			var descriptions = new HashSet<>();
			for (int index = 0; index < group.length; index++) {
				int id = group[index];
				var variant = variants.get(index);
				helper.assertValueEqual(variant.id(), id, "the recipe retains its old identity");
				helper.assertValueEqual(Journal.get(id).id(), root, "old article ID opens the shared node");
				helper.assertTrue(variant.icon() != Items.AIR && !variant.lines().isEmpty(), "recipe keeps icon and instructions " + id);
				helper.assertTrue(titles.add(variant.title()), "each variant has its own title within " + root);
				helper.assertTrue(descriptions.add(variant.lines()), "each variant has its own instructions within " + root);
			}
		}

		helper.assertValueEqual(Journal.requirements(25), Knowledge.CUTTING, "cutting requires all five shards");
		helper.assertValueEqual(Set.copyOf(Journal.parents(16)), Set.of(6), "the sand recipe leads from its station without a research edge");
		helper.assertValueEqual(Set.copyOf(Journal.parents(25)), Set.of(6, 11, 12, 13, 14, 15, 18),
			"the workbench, research table and five sources converge at cutting");
		helper.assertValueEqual(Set.copyOf(Journal.parents(36)), Set.of(25, 35), "cutting and the crystal charger lead to charging");
		var cutting = Journal.variants(25);
		var results = new HashSet<>();
		for (int index = 0; index < cutting.size(); index++) {
			var source = Journal.get(11 + index);
			int sample = Knowledge.sample(new ItemStack(source.icon()));
			helper.assertValueEqual(sample, 1 << (index + 3), "each source describes a different shard");
			helper.assertTrue(Journal.unlocked(source.id(), 0, false, false), "source is readable before studying " + sample);
			helper.assertFalse(Knowledge.canCut(Knowledge.CUTTING & ~sample), "four distinct shards cannot open cutting");
			for (var variant : cutting) {
				helper.assertFalse(Journal.unlocked(variant.id(), COMPLETE_KNOWLEDGE & ~sample, false, false), "each cutting recipe waits for the fifth shard");
				helper.assertTrue(Journal.unlocked(variant.id(), Knowledge.CUTTING, false, false), "all five variants open with shared knowledge");
			}
			helper.assertTrue(results.add(cutting.get(index).icon()), "each cutting recipe has a different output");
			helper.assertTrue(Journal.unlocked(30 + index, 0, false, false), "the documented svetets recipe is initially available");
		}
		helper.succeed();
	}

	@GameTest
	public void diagramsKeepEmptySlotsAndPhysicalOfferingCounts(GameTestHelper helper) {
		var table = (Diagram.Grid) Journal.get(18).diagrams().getFirst();
		helper.assertValueEqual(table.inputs().size(), 9, "full workbench");
		for (int index : new int[]{0, 2, 7}) {
			helper.assertValueEqual(table.inputs().get(index), Diagram.Cell.EMPTY, "empty cell " + index);
		}
		helper.assertValueEqual(table.inputs().get(1).choices().getFirst(), Items.PAPER, "paper at top center");
		for (int index : new int[]{3, 4, 5}) {
			helper.assertTrue(table.inputs().get(index).choices().contains(Items.OAK_PLANKS), "planks across middle");
		}
		for (int index : new int[]{6, 8}) {
			helper.assertValueEqual(table.inputs().get(index).choices().getFirst(), Items.STICK, "stick " + index);
		}
		helper.assertValueEqual(table.result().choices().getFirst(), Izbornik.TABLE_ITEM, "study table output");
		var powder = (Diagram.Grid) Journal.get(7).diagrams().getFirst();
		helper.assertTrue(powder.inputs().stream().allMatch(cell -> cell.count() == 0), "empty magical grid");
		helper.assertValueEqual(powder.sockets().getFirst().count(), 2, "two shards in one socket");
		helper.assertValueEqual(((Diagram.Grid) Journal.get(50).diagrams().getFirst()).result().count(), 4, "pedestal yield");
		var rites = Journal.variants(60).getFirst().diagrams();
		helper.assertValueEqual(rites.size(), 3, "two promotions and tuning");
		var second = (Diagram.Crucible) rites.getFirst();
		var third = (Diagram.Crucible) rites.get(1);
		for (var promotion : List.of(second, third)) {
			helper.assertValueEqual(promotion.layout(), CrucibleLayout.LARGE, "promotions show all twelve possible positions");
			helper.assertTrue(CrucibleLayout.LARGE.pedestals().containsAll(promotion.offerings().keySet()),
				"the offering cells occupy physical positions on the expanded contour");
			helper.assertTrue(promotion.offerings().values().stream().allMatch(cell -> cell.count() == 1),
				"every cell contains one item");
			helper.assertValueEqual(offeringsOf(promotion, Items.WRITTEN_BOOK), 1L, "the sample includes the signed book");
		}
		helper.assertValueEqual(offeringsOf(second, Items.BELL), 1L, "stage II gift");
		helper.assertValueEqual(offeringsOf(second, VeldarItems.VELADIUM_INGOT), 2L, "stage II has two separate alloy cells");
		helper.assertValueEqual(offeringsOf(second, VeldarItems.RISEN_ASH), 2L, "stage II has two separate memory cells");
		helper.assertValueEqual(offeringsOf(third, VeldarItems.VELADIUM_INGOT), 4L, "stage III has four separate alloy cells");
		helper.assertValueEqual(offeringsOf(third, VeldarItems.TEAR), 1L, "stage III memory");
		for (var master : Journal.variants(60)) {
			var masterId = BuiltInRegistries.ITEM.getKey(master.icon());
			var shard = SecondTuning.shard(masterId).shard();
			var tuning = (Diagram.Crucible) master.diagrams().getLast();
			assertHoningLayout(helper, tuning, 11, 1);
			helper.assertValueEqual(offeringsOf(tuning, shard), 6L, "six base shards on distinct pedestals");
			helper.assertValueEqual(tuning.manaPercent(), 20, "second honing ether price");
			for (var recipe : ThirdStageAdditions.recipes(masterId)) {
				var page = Journal.variants(recipe.page()).stream().filter(entry -> entry.id() == recipe.page()).findFirst().orElseThrow();
				var addition = (Diagram.Crucible) page.diagrams().getFirst();
				var selector = recipe.selector().shard();
				assertHoningLayout(helper, addition, 12, 2);
				helper.assertValueEqual(offeringsOf(addition, shard), selector == shard ? 6L : 5L, "base shards and same-kind selector");
				if (selector != shard) helper.assertValueEqual(offeringsOf(addition, selector), 1L, "one distinct selector shard");
				helper.assertValueEqual(addition.offerings().values().stream().filter(cell ->
					cell.choices().contains(selector) && cell.hint().getContents() instanceof TranslatableContents text
						&& text.getKey().equals("veldar.izbornik.rite.addition.west")).count(), 1L, "exactly one selector tooltip");
				helper.assertValueEqual(addition.manaPercent(), 25, "addition ether price");
			}
		}
		var small = (Diagram.Rite) Journal.variants(74).getFirst().diagrams().getFirst();
		helper.assertTrue(small.small() && small.offerings().size() == 2, "two occupied and two empty pedestals");
		helper.succeed();
	}

	@GameTest
	public void firstTuningsShowSevenPhysicalOfferings(GameTestHelper helper) {
		var shards = List.of(CrystalKind.SERPENTINE, CrystalKind.JACINTH, CrystalKind.ROCK_CRYSTAL);
		var variants = Journal.variants(70);
		for (int id = 71; id <= 73; id++) {
			int page = id;
			var diagrams = variants.stream().filter(entry -> entry.id() == page).findFirst().orElseThrow().diagrams();
			helper.assertValueEqual(diagrams.size(), 1, "one physical arrangement on page " + id);
			var setup = (Diagram.Crucible) diagrams.getFirst();
			helper.assertValueEqual(setup.layout(), CrucibleLayout.LARGE, "expanded contour on page " + id);
			helper.assertValueEqual(setup.offerings().size(), 7, "seven occupied cells on page " + id);
			helper.assertTrue(CrucibleLayout.LARGE.pedestals().containsAll(setup.offerings().keySet())
				&& setup.offerings().values().stream().allMatch(cell -> cell.count() == 1), "one item per physical slot");
			helper.assertValueEqual(offeringsOf(setup, VeldarItems.VELADIUM_INGOT), 1L, "one physical ingot");
			helper.assertValueEqual(offeringsOf(setup, shards.get(id - 71).shard()), 6L, "six physical shards");
		}
		helper.succeed();
	}

	private static void assertHoningLayout(GameTestHelper helper, Diagram.Crucible diagram, int occupied, long alloy) {
		helper.assertValueEqual(diagram.layout(), CrucibleLayout.LARGE, "the diagram uses the twelve actual pedestal positions");
		helper.assertTrue(CrucibleLayout.LARGE.pedestals().containsAll(diagram.offerings().keySet())
			&& diagram.offerings().values().stream().allMatch(cell -> cell.count() == 1), "one offering per occupied pedestal");
		helper.assertValueEqual(diagram.offerings().size(), occupied, "occupied pedestals");
		helper.assertValueEqual(offeringsOf(diagram, VeldarItems.VELADIUM_INGOT), alloy, "alloy pedestals");
		helper.assertValueEqual(diagram.offerings().values().stream().filter(cell ->
			cell.choices().equals(List.of(VeldarItems.SENSITIVE_THREAD, VeldarItems.CHIME))).count(), 4L, "four memory pedestals");
	}

	private static long offeringsOf(Diagram.Crucible diagram, net.minecraft.world.item.Item item) {
		return diagram.offerings().values().stream().filter(cell -> cell.choices().contains(item)).count();
	}

	@GameTest
	public void alternateSurvivalRecipesKeepTheirArticleAndBookmark(GameTestHelper helper) {
		var player = TestUtil.fakePlayer(helper, GameType.SURVIVAL);
		assertRecipeAlternatives(helper, 19, "ingredients", CrystalKind.ROCK_CRYSTAL.shard(), VeldarItems.SMOLDERING_WICK);
		assertRecipeAlternatives(helper, 35, "legend", Items.AMETHYST_SHARD, VeldarItems.ETHER_LENS);
		for (int id : new int[]{19, 35, 36}) {
			helper.assertTrue(Journal.unlocked(id, 0, false, false), "article is readable in survival " + id);
			Knowledge.bookmark(player, id);
			helper.assertValueEqual(Knowledge.bookmark(player), id, "article keeps its bookmark " + id);
		}
		helper.succeed();
	}

	private static void assertRecipeAlternatives(GameTestHelper helper, int id, String line, Item primary, Item alternate) {
		var diagrams = Journal.get(id).diagrams();
		helper.assertValueEqual(diagrams.size(), 2, "both recipes have diagrams");
		for (Item ingredient : new Item[]{primary, alternate}) {
			helper.assertValueEqual(diagrams.stream().map(Diagram.Grid.class::cast)
				.filter(grid -> grid.inputs().stream().anyMatch(cell -> cell.choices().contains(ingredient))).count(),
				1L, "ingredient belongs to exactly one diagram " + ingredient);
		}
		var lines = Journal.get(id).lines().stream().map(component -> component.getContents())
			.filter(TranslatableContents.class::isInstance).map(TranslatableContents.class::cast).toList();
		helper.assertValueEqual(lines.stream().filter(text -> text.getKey().equals("menu.veldar.izbornik.craft.result")).count(),
			2L, "the article gives both recipe outputs");
		for (Item ingredient : new Item[]{primary, alternate}) {
			var name = ingredient.getDefaultInstance().getHoverName();
			helper.assertTrue(lines.stream().filter(text -> text.getKey().equals("menu.veldar.izbornik.craft." + line))
				.anyMatch(text -> java.util.Arrays.asList(text.getArgs()).contains(name)), "article lists " + name);
		}
	}

	@GameTest
	public void keepsEarlySamplesAndPersistsPlayerState(GameTestHelper helper) {
		var player = TestUtil.fakePlayer(helper, GameType.SURVIVAL);
		var crystal = new ItemStack(CrystalKind.ROCK_CRYSTAL.shard());
		helper.assertValueEqual(Knowledge.sample(new ItemStack(Items.SPRUCE_LEAVES)), 0, "leaves are not research samples");
		helper.assertValueEqual(Knowledge.sample(new ItemStack(Items.STRIPPED_BIRCH_LOG)), 0, "logs are not research samples");
		helper.assertValueEqual(Knowledge.sample(new ItemStack(Items.WARPED_PLANKS)), 0, "planks are not research samples");
		helper.assertValueEqual(Knowledge.sample(crystal), Knowledge.CRYSTAL, "rock crystal sample");
		helper.assertValueEqual(Knowledge.sample(new ItemStack(Items.AMETHYST_SHARD)), 0, "amethyst is a distinct material");
		helper.assertValueEqual(Knowledge.personality(player), -1, "personality is assigned on opening");
		Knowledge.study(player, Knowledge.CRYSTAL | (1 << 20));
		helper.assertValueEqual(Knowledge.samples(player), Knowledge.CRYSTAL, "unknown sample bit discarded");
		Knowledge.study(player, LEGACY_WOOD_SAMPLES);
		helper.assertValueEqual(Knowledge.samples(player), FIRST_SAMPLE, "old wood mask cannot be newly studied");
		Knowledge.inspectGuardSign(player);
		Knowledge.bookmark(player, 11);
		Knowledge.bookmark(player, 4);
		Knowledge.open(player);
		int personality = Knowledge.personality(player);
		helper.assertTrue(personality >= 0 && personality < 5, "one of five personalities assigned");
		Knowledge.open(player);
		helper.assertValueEqual(Knowledge.personality(player), personality, "opening again keeps the personality");

		var loaded = TestUtil.fakePlayer(helper, GameType.SURVIVAL);
		helper.assertValueEqual(Knowledge.samples(loaded), 0, "another player starts without samples");
		helper.assertFalse(Knowledge.memory(loaded), "another player starts without the encounter memory");
		var output = TagValueOutput.createWithContext(ProblemReporter.DISCARDING, TestUtil.regs(helper));
		player.saveWithoutId(output);
		loaded.load(TagValueInput.create(ProblemReporter.DISCARDING, TestUtil.regs(helper), output.buildResult()));
		helper.assertValueEqual(Knowledge.samples(loaded), FIRST_SAMPLE, "samples survive saving");
		helper.assertTrue(Knowledge.memory(loaded), "guard sign survives saving");
		helper.assertValueEqual(Knowledge.personality(loaded), personality, "personality survives saving");
		helper.assertValueEqual(Knowledge.bookmark(loaded), 11, "bookmark survives saving");

		helper.succeed();
	}

	@GameTest
	public void loadsLegacyKnowledgeAndPersistsNewFindings(GameTestHelper helper) {
		var player = TestUtil.fakePlayer(helper, GameType.SURVIVAL);
		var output = TagValueOutput.createWithContext(ProblemReporter.DISCARDING, TestUtil.regs(helper));
		player.saveWithoutId(output);
		var saved = output.buildResult();
		var legacy = new CompoundTag();
		legacy.putInt("samples", 15);
		legacy.putInt("personality", 2);
		legacy.putBoolean("guard_sign", true);
		legacy.putInt("bookmark", 3);
		var attachments = new CompoundTag();
		attachments.put("veldar:izbornik_knowledge", legacy);
		saved.put("fabric:attachments", attachments);
		player.load(TagValueInput.create(ProblemReporter.DISCARDING, TestUtil.regs(helper), saved));
		helper.assertValueEqual(Knowledge.samples(player), FIRST_SAMPLE | LEGACY_WOOD_SAMPLES, "legacy sample mask");
		helper.assertFalse(Knowledge.canCut(Knowledge.samples(player)), "the old rock crystal sample counts without opening the whole process");
		helper.assertTrue(Knowledge.memory(player), "legacy encounter memory");
		helper.assertValueEqual(Knowledge.personality(player), 2, "legacy personality");
		helper.assertValueEqual(Knowledge.bookmark(player), 11, "legacy bookmark");
		helper.assertFalse(Knowledge.sensitive(player), "legacy save lacks the new observation");

		int fullLegacyMask = COMPLETE_KNOWLEDGE | LEGACY_WOOD_SAMPLES;
		legacy.putInt("samples", fullLegacyMask);
		for (int old = 0; old < 4; old++) {
			legacy.putInt("bookmark", old);
			player.load(TagValueInput.create(ProblemReporter.DISCARDING, TestUtil.regs(helper), saved));
			helper.assertValueEqual(Knowledge.bookmark(player), old == 3 ? 11 : -1, "legacy bookmark " + old);
			helper.assertValueEqual(Knowledge.samples(player), fullLegacyMask, "all other sample bits survive");
			helper.assertTrue(Knowledge.canCut(Knowledge.samples(player)), "old cutting knowledge survives");
		}
		legacy.putInt("samples", FIRST_SAMPLE | LEGACY_WOOD_SAMPLES);
		player.load(TagValueInput.create(ProblemReporter.DISCARDING, TestUtil.regs(helper), saved));

		Knowledge.observeSensitive(player);
		Knowledge.study(player, Knowledge.AMBER | Knowledge.CRUCIBLE);
		Knowledge.bookmark(player, 50);
		Knowledge.observeSensitive(player);
		var updated = TagValueOutput.createWithContext(ProblemReporter.DISCARDING, TestUtil.regs(helper));
		player.saveWithoutId(updated);
		var loaded = TestUtil.fakePlayer(helper, GameType.SURVIVAL);
		helper.assertFalse(Knowledge.sensitive(loaded), "the observation belongs to its discoverer");
		loaded.load(TagValueInput.create(ProblemReporter.DISCARDING, TestUtil.regs(helper), updated.buildResult()));
		helper.assertTrue(Knowledge.sensitive(loaded), "the observation survives saving");
		helper.assertValueEqual(Knowledge.samples(loaded), FIRST_SAMPLE | LEGACY_WOOD_SAMPLES | Knowledge.AMBER | Knowledge.CRUCIBLE, "old and new sample bits persist");
		helper.assertValueEqual(Knowledge.bookmark(loaded), 50, "new bookmarks survive saving");
		helper.assertValueEqual(Knowledge.personality(loaded), 2, "the legacy personality persists after study");
		helper.assertTrue(Knowledge.memory(loaded), "the legacy memory persists after study");
		helper.succeed();
	}

	@GameTest
	public void migratesGroupedBookmarksAndRetainsPartialCuttingKnowledge(GameTestHelper helper) {
		var player = TestUtil.fakePlayer(helper, GameType.SURVIVAL);
		var output = TagValueOutput.createWithContext(ProblemReporter.DISCARDING, TestUtil.regs(helper));
		player.saveWithoutId(output);
		var saved = output.buildResult();
		var previous = new CompoundTag();
		int partial = COMPLETE_KNOWLEDGE & ~Knowledge.SERPENTINE;
		previous.putInt("samples", partial);
		previous.putBoolean("sensitive_observation", true);
		var attachments = new CompoundTag();
		attachments.put("veldar:izbornik_knowledge", previous);
		saved.put("fabric:attachments", attachments);

		for (int[] group : GROUPS) {
			for (int oldId : group) {
				previous.putInt("bookmark", oldId);
				player.load(TagValueInput.create(ProblemReporter.DISCARDING, TestUtil.regs(helper), saved));
				helper.assertValueEqual(Knowledge.bookmark(player), group[0], "saved article opens its shared node " + oldId);
			}
		}

		previous.putInt("bookmark", 28);
		player.load(TagValueInput.create(ProblemReporter.DISCARDING, TestUtil.regs(helper), saved));
		helper.assertValueEqual(Knowledge.samples(player), partial, "all old sample bits survive migration");
		helper.assertTrue(Knowledge.sensitive(player), "existing story observation survives migration");
		helper.assertFalse(Knowledge.canCut(Knowledge.samples(player)), "a four-shard legacy save remains at four of five");
		helper.assertFalse(Journal.unlocked(28, Knowledge.samples(player), false, false), "a formerly separate cutting entry respects the shared gate");
		Knowledge.study(player, Knowledge.SERPENTINE);

		var updated = TagValueOutput.createWithContext(ProblemReporter.DISCARDING, TestUtil.regs(helper));
		player.saveWithoutId(updated);
		var loaded = TestUtil.fakePlayer(helper, GameType.SURVIVAL);
		loaded.load(TagValueInput.create(ProblemReporter.DISCARDING, TestUtil.regs(helper), updated.buildResult()));
		helper.assertValueEqual(Knowledge.samples(loaded), COMPLETE_KNOWLEDGE, "the fifth shard survives saving with the old samples");
		helper.assertValueEqual(Knowledge.bookmark(loaded), 25, "the migrated bookmark survives saving");
		for (var variant : Journal.variants(25)) {
			helper.assertTrue(Journal.unlocked(variant.id(), Knowledge.samples(loaded), false, false), "no variant needs to be studied again");
		}
		helper.succeed();
	}

	@GameTest
	@SuppressWarnings("removal") // PlayerList.respawn requires a mock player registered in the level.
	public void knowledgeSurvivesDeathWithoutKeepInventory(GameTestHelper helper) {
		var server = helper.getLevel().getServer();
		var rules = server.getGameRules();
		boolean keepInventory = rules.get(GameRules.KEEP_INVENTORY);
		ServerPlayer player = helper.makeMockServerPlayerInLevel();
		ServerPlayer respawned = null;
		try {
			rules.set(GameRules.KEEP_INVENTORY, false, server);
			Knowledge.study(player, FIRST_SAMPLE);
			Knowledge.inspectGuardSign(player);
			Knowledge.bookmark(player, 11);
			Knowledge.open(player);
			int personality = Knowledge.personality(player);
			respawned = server.getPlayerList().respawn(player, false, Entity.RemovalReason.KILLED);
			helper.assertTrue(respawned != player, "respawn creates a new player");
			helper.assertValueEqual(Knowledge.samples(respawned), FIRST_SAMPLE, "samples survive death");
			helper.assertTrue(Knowledge.memory(respawned), "guard sign survives death");
			helper.assertValueEqual(Knowledge.personality(respawned), personality, "personality survives death");
			helper.assertValueEqual(Knowledge.bookmark(respawned), 11, "bookmark survives death");
			Knowledge.bookmark(respawned, -1);
			helper.assertValueEqual(Knowledge.bookmark(player), 11, "a write replaces the copied state");
		} finally {
			rules.set(GameRules.KEEP_INVENTORY, keepInventory, server);
			ServerPlayer listed = respawned != null ? respawned : player;
			listed.getInventory().clearContent();
			server.getPlayerList().remove(listed);
			ManaService.forget(listed);
		}
		helper.succeed();
	}

	@GameTest
	public void transferredBookShowsTheCurrentOwnersState(GameTestHelper helper) {
		var firstConnection = TestUtil.connect(helper);
		var secondConnection = TestUtil.connect(helper);
		try {
			var first = firstConnection.player();
			var second = secondConnection.player();
			var book = new ItemStack(Izbornik.BOOK);
			Knowledge.study(first, FIRST_SAMPLE);
			var sign = new BlockPos(1, 1, 2);
			helper.setBlock(sign, GuardSign.BLOCK);
			var signPos = helper.absolutePos(sign);
			var hit = new BlockHitResult(Vec3.atCenterOf(signPos), Direction.UP, signPos, false);
			helper.assertTrue(first.gameMode.useItemOn(first, helper.getLevel(), ItemStack.EMPTY, InteractionHand.MAIN_HAND, hit)
				.consumesAction(), "the guard sign can be inspected with an empty hand");
			Knowledge.bookmark(first, 11);
			Knowledge.study(second, Knowledge.AMBER);
			Knowledge.bookmark(second, 13);

			first.setItemInHand(InteractionHand.MAIN_HAND, book);
			book.use(first.level(), first, InteractionHand.MAIN_HAND);
			helper.assertTrue(first.containerMenu instanceof BookMenu, "using the book opens the first player's menu");
			var firstMenu = (BookMenu) first.containerMenu;
			helper.assertValueEqual(firstMenu.samples(), FIRST_SAMPLE, "first reader sees their samples");
			helper.assertTrue(firstMenu.memory(), "first reader sees their guard-sign memory");
			helper.assertValueEqual(firstMenu.bookmark(), 11, "first reader sees their bookmark");
			helper.assertFalse(firstMenu.sensitive(), "opening the book does not record an observation");
			Knowledge.bookmark(first, Journal.ENCOUNTER);
			helper.assertFalse(firstMenu.clickMenuButton(first, Journal.ENCOUNTER), "a forged button cannot bookmark the hidden encounter");
			helper.assertValueEqual(Knowledge.bookmark(first), 11, "the previous bookmark survives both attempts");
			var mob = SensitiveKind.FACELESS.type().create(helper.getLevel(), EntitySpawnReason.COMMAND);
			mob.setNoAi(true);
			mob.setPos(helper.absoluteVec(new Vec3(3.5, 1, 2.5)));
			second.setPos(helper.absoluteVec(new Vec3(2.5, 15, 2.5)));
			helper.getLevel().addFreshEntity(mob);
			try {
				mob.tickCount = 10;
				mob.tick();
			} finally {
				mob.discard();
				second.setPos(helper.absoluteVec(new Vec3(2.5, 1, 2.5)));
			}
			firstMenu.broadcastChanges();
			helper.assertTrue(firstMenu.sensitive(), "first reader sees their own observation");
			helper.assertTrue(firstMenu.clickMenuButton(first, Journal.ENCOUNTER), "the observed encounter can be bookmarked");
			helper.assertFalse(firstMenu.clickMenuButton(second, 6), "another player cannot set the bookmark");
			helper.assertTrue(firstMenu.clickMenuButton(first, 6), "new node 6 can be bookmarked");
			helper.assertTrue(firstMenu.clickMenuButton(first, 50), "new node 50 can be bookmarked");
			helper.assertFalse(firstMenu.clickMenuButton(first, 119), "unassigned IDs cannot be bookmarked");
			helper.assertTrue(firstMenu.clickMenuButton(first, BookMenu.BEGIN_CLOSE), "closing has its own command");
			helper.assertValueEqual(firstMenu.bookmark(), 50, "invalid and closing buttons keep the bookmark");
			helper.assertTrue(firstMenu.clickMenuButton(first, 4), "clear has its own command");
			helper.assertValueEqual(firstMenu.bookmark(), -1, "clear resets the bookmark");
			int firstPersonality = firstMenu.personality();
			helper.assertTrue(firstPersonality >= 0 && firstPersonality < 5, "opening assigns the first reader a personality");
			helper.assertValueEqual(Knowledge.personality(second), -1, "the second reader has yet to open the book");

			first.closeContainer();
			var transferred = first.getMainHandItem();
			first.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
			second.setItemInHand(InteractionHand.MAIN_HAND, transferred);
			helper.assertTrue(second.getMainHandItem() == book, "the second reader receives the same stack");
			transferred.use(second.level(), second, InteractionHand.MAIN_HAND);
			helper.assertTrue(second.containerMenu instanceof BookMenu, "using the transferred book opens the second player's menu");
			var secondMenu = (BookMenu) second.containerMenu;
			helper.assertValueEqual(secondMenu.samples(), Knowledge.AMBER, "second reader sees their own samples");
			helper.assertFalse(secondMenu.memory(), "second reader has yet to inspect the sign");
			helper.assertFalse(secondMenu.sensitive(), "the first reader’s observation does not transfer");
			helper.assertValueEqual(secondMenu.bookmark(), 13, "second reader sees their own bookmark");
			int secondPersonality = secondMenu.personality();
			helper.assertTrue(secondPersonality >= 0 && secondPersonality < 5, "opening assigns the second reader a personality");
			helper.assertValueEqual(Knowledge.personality(second), secondPersonality, "the menu shows the second reader's assigned personality");
			helper.assertValueEqual(Knowledge.personality(first), firstPersonality, "the first reader keeps their assigned personality");
		} finally {
			secondConnection.leave();
			firstConnection.leave();
		}
		helper.succeed();
	}

	@GameTest
	public void powderRecipeNeedsNoResearchAndConsumesExactInputs(GameTestHelper helper) {
		var station = new BlockPos(3, 1, 3);
		helper.setBlock(station, VeldarBlocks.MAGICAL_WORKBENCH);
		var provider = (MenuProvider) helper.getLevel().getBlockEntity(helper.absolutePos(station));
		var connection = TestUtil.connect(helper);
		try {
			var player = connection.player();
			helper.assertValueEqual(Knowledge.samples(player), 0, "the player starts with no research");
			ManaService.set(player, 300);
			player.openMenu(provider).orElseThrow();
			var menu = (WorkbenchMenu) player.containerMenu;
			var material = menu.getSlot(WorkbenchMenu.CRAFTING_START);
			var crystal = menu.getSlot(WorkbenchMenu.CRYSTAL_START);
			material.set(new ItemStack(Items.SAND, 2));
			crystal.set(new ItemStack(Items.AMETHYST_SHARD));
			menu.broadcastChanges();
			helper.assertValueEqual(menu.status(), WorkbenchMenu.MISSING_CRYSTALS, "the recipe requires the actual rock crystal");
			crystal.set(new ItemStack(CrystalKind.ROCK_CRYSTAL.shard(), 2));
			menu.broadcastChanges();
			helper.assertValueEqual(menu.status(), WorkbenchMenu.READY, "powder is available without research");
			helper.assertValueEqual(menu.priceCenti(), 100, "Ether price");

			menu.clicked(WorkbenchMenu.MAGIC_RESULT, 0, ContainerInput.PICKUP, player);
			helper.assertTrue(ItemStack.matches(menu.getCarried(), new ItemStack(VeldarItems.CRYSTAL_POWDER, 2)), "pickup delivers two powder");
			helper.assertValueEqual(material.getItem().getCount(), 1, "uses one sand");
			helper.assertValueEqual(crystal.getItem().getCount(), 1, "uses one shard");
			helper.assertValueEqual(ManaService.centi(player), 200, "pickup spends exactly 100 centi");

			var shiftResult = menu.quickMoveStack(player, WorkbenchMenu.MAGIC_RESULT);
			helper.assertTrue(ItemStack.matches(shiftResult, new ItemStack(VeldarItems.CRYSTAL_POWDER, 2)), "shift-click delivers two powder");
			helper.assertTrue(material.getItem().isEmpty() && crystal.getItem().isEmpty(), "second craft consumes the remaining inputs");
			helper.assertValueEqual(ManaService.centi(player), 100, "shift-click spends exactly 100 centi");
			helper.assertValueEqual(Knowledge.samples(player), 0, "crafting does not discover a sample");
		} finally {
			connection.leave();
		}
		helper.succeed();
	}
}
