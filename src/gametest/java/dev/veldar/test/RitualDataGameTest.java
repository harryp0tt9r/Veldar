package dev.veldar.test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.packs.PackLocationInfo;
import net.minecraft.server.packs.PackResources;
import net.minecraft.server.packs.PackType;
import net.minecraft.server.packs.PathPackResources;
import net.minecraft.server.packs.repository.PackSource;
import net.minecraft.server.packs.resources.MultiPackResourceManager;
import net.minecraft.server.network.Filterable;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.alchemy.PotionContents;
import net.minecraft.world.item.alchemy.Potions;
import net.minecraft.world.item.component.WrittenBookContent;

import net.fabricmc.fabric.api.entity.FakePlayer;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.fabricmc.loader.api.FabricLoader;

import dev.veldar.master.MasterDef;
import dev.veldar.rite.crucible.CrucibleRiteCatalog;
import dev.veldar.master.Masters;
import dev.veldar.ritual.RitualReloadResult;
import dev.veldar.ritual.RitualRequirement;
import dev.veldar.ritual.RitualStep;
import dev.veldar.ritual.RitualTable;
import dev.veldar.ritual.Rituals;
import dev.veldar.ritual.RitualLoader;

public class RitualDataGameTest {
	private static final Map<String, Gift> GIFTS = Map.of(
		"iron_heart", new Gift("bell", 1),
		"night_hag", new Gift("carved_pumpkin", 1),
		"storm_petrel", new Gift("goat_horn", 1),
		"starfall", new Gift("firework_star", 3),
		"dry_wind", new Gift("crying_obsidian", 2),
		"snake_tongue", new Gift("tipped_arrow", 6),
		"great_serpent", new Gift("gold_ingot", 6),
		"windfall", new Gift("golden_apple", 1),
		"earth_rumble", new Gift("rotten_flesh", 6),
		"lodestar", new Gift("amethyst_shard", 6)
	);

	private static final Map<String, Gift> THIRD_GIFTS = Map.of(
		"iron_heart", new Gift("totem_of_undying", 1),
		"night_hag", new Gift("echo_shard", 2),
		"storm_petrel", new Gift("saddle", 1),
		"starfall", new Gift("shulker_shell", 2),
		"dry_wind", new Gift("wither_skeleton_skull", 1),
		"snake_tongue", new Gift("white_banner", 1),
		"great_serpent", new Gift("ancient_debris", 1),
		"windfall", new Gift("splash_potion", 1),
		"earth_rumble", new Gift("sculk_catalyst", 1),
		"lodestar", new Gift("ender_eye", 3)
	);

	@GameTest
	public void shippedPromotionTables(GameTestHelper helper) {
		RitualTable before = Rituals.table();
		try {
			RitualReloadResult result = RitualLoader.reloadFrom(server(helper).getResourceManager(), server(helper).registryAccess());
			helper.assertTrue(result.errors().isEmpty(), "shipped table errors: " + result.errors());
			helper.assertTrue(result.published(), "shipped table published");
			helper.assertValueEqual(result.table().steps().size(), 10, Component.literal("ten masters"));
			for (MasterDef def : Masters.all()) {
				RitualStep step = result.table().stage2(def.id()).orElseThrow();
				Gift gift = GIFTS.get(def.path());
				helper.assertValueEqual(step.gift().item(), Identifier.withDefaultNamespace(gift.item()), Component.literal(def.path() + " gift"));
				helper.assertValueEqual(step.gift().count(), gift.count(), Component.literal(def.path() + " gift count"));
				helper.assertValueEqual(step.reserveGate(), 30, Component.literal(def.path() + " gate"));
				helper.assertValueEqual(step.etherCost(), 12, Component.literal(def.path() + " Ether"));
				helper.assertTrue(!step.shardsEnabled() && step.shards().isEmpty(), def.path() + " II has no stock costs");
				var thirdStep = result.table().stage3(def.id()).orElseThrow();
				Gift thirdGift = THIRD_GIFTS.get(def.path());
				helper.assertValueEqual(thirdStep.gift().item(), Identifier.withDefaultNamespace(thirdGift.item()),
					Component.literal(def.path() + " III gift"));
				helper.assertValueEqual(thirdStep.gift().count(), thirdGift.count(), def.path() + " III gift count");
				helper.assertValueEqual(thirdStep.gift().ominous(), def.path().equals("snake_tongue"), def.path() + " ominous banner predicate");
				helper.assertValueEqual(thirdStep.gift().weakness(), def.path().equals("windfall"), def.path() + " weakness potion predicate");
				helper.assertValueEqual(thirdStep.alloy().count(), 4, def.path() + " III alloy count");
				helper.assertValueEqual(thirdStep.alloy().item(), TestUtil.id("veladium_ingot"), Component.literal(def.path() + " III alloy"));
				helper.assertValueEqual(thirdStep.reserveGate(), 60, def.path() + " III reserve");
				helper.assertValueEqual(thirdStep.etherCost(), 30, def.path() + " III Ether");
				helper.assertTrue(thirdStep.hand().signedByOwner(), def.path() + " III owner book");
				helper.assertTrue(!thirdStep.shardsEnabled() && thirdStep.shards().isEmpty(), def.path() + " III has no stock costs");
				helper.assertValueEqual(thirdStep.memory(), new RitualRequirement(TestUtil.id("tear"), 1, false, false),
					Component.literal(def.path() + " III requires one Tear"));
				for (var promotion : List.of(step, thirdStep)) {
					helper.assertTrue(promotion.requirements().stream().mapToInt(RitualRequirement::count).sum() <= 12,
						def.path() + " fits the twelve single-item pedestals");
				}
				helper.assertValueEqual(step.alloy().item(), TestUtil.id("veladium_ingot"),
					Component.literal(def.path() + " veladium alloy"));
				helper.assertValueEqual(step.alloy().count(), 2, Component.literal(def.path() + " alloy"));
				helper.assertValueEqual(step.memory(), new RitualRequirement(TestUtil.id("risen_ash"), 2, false, false),
					Component.literal(def.path() + " memory"));
				helper.assertTrue(step.hand().signedByOwner(), def.path() + " owner book");
				for (RitualRequirement requirement : step.requirements()) {
					helper.assertTrue(BuiltInRegistries.ITEM.containsKey(requirement.item()), "26.3 item " + requirement.item());
				}
			}
			var ironHeart = TestUtil.id("iron_heart");
			var second = CrucibleRiteCatalog.find(ironHeart, 1).orElseThrow();
			var third = CrucibleRiteCatalog.find(ironHeart, 2).orElseThrow();
			for (int reserve : new int[]{30, 38, 60, 61, 90}) {
				helper.assertValueEqual(second.price(reserve), 12, "cost II remains fixed");
				helper.assertValueEqual(third.price(reserve), 30, "cost III remains fixed");
			}
		} finally {
			Rituals.restore(before);
		}
		helper.succeed();
	}

	@GameTest
	public void poisonArrowAndOwnerBookMatchers(GameTestHelper helper) {
		RitualTable before = Rituals.table();
		try {
			RitualTable table = RitualLoader.reloadFrom(server(helper).getResourceManager(), server(helper).registryAccess()).table();
			FakePlayer owner = TestUtil.fakePlayer(helper, net.minecraft.world.level.GameType.SURVIVAL);
			RitualRequirement poison = table.stage2(Identifier.fromNamespaceAndPath("veldar", "snake_tongue")).orElseThrow().gift();
			ItemStack tipped = PotionContents.createItemStack(Items.TIPPED_ARROW, Potions.POISON);
			tipped.setCount(8);
			helper.assertTrue(poison.matches(tipped, owner), "tipped poison arrow accepted");
			ItemStack harming = PotionContents.createItemStack(Items.TIPPED_ARROW, Potions.HARMING);
			harming.setCount(8);
			helper.assertFalse(poison.matches(harming, owner), "other tipped arrow rejected");
			helper.assertFalse(poison.matches(new ItemStack(Items.ARROW, 8), owner), "plain arrow rejected");

			RitualRequirement hand = table.stage2(Identifier.fromNamespaceAndPath("veldar", "iron_heart")).orElseThrow().hand();
			ItemStack book = new ItemStack(Items.WRITTEN_BOOK);
			book.set(DataComponents.WRITTEN_BOOK_CONTENT, new WrittenBookContent(Filterable.passThrough("Рука"), owner.getGameProfile().name(), 0, List.of(), true));
			helper.assertTrue(hand.matches(book, owner), "owner signed book accepted");
			book.set(DataComponents.WRITTEN_BOOK_CONTENT, new WrittenBookContent(Filterable.passThrough("Рука"), "Другой", 0, List.of(), true));
			helper.assertFalse(hand.matches(book, owner), "other author rejected");
			helper.assertFalse(hand.matches(new ItemStack(Items.BOOK), owner), "unsigned book rejected");
		} finally {
			Rituals.restore(before);
		}
		helper.succeed();
	}

	@GameTest
	public void invalidReloadIsAllOrNothing(GameTestHelper helper) {
		MinecraftServer server = server(helper);
		RitualTable before = Rituals.table();
		try {
			RitualTable good = RitualLoader.reloadFrom(server.getResourceManager(), server.registryAccess()).table();
			Map<String, String> malformed = Map.of("veldar/ritual/iron_heart_stage_2.json", "{");
			assertRejected(helper, reloadWithPack(helper, "malformed", malformed, true), good, "malformed");
			assertRejected(helper, reloadWithPack(helper, "unknown-item", changedGift("not_an_item", 1), true), good, "unknown item");
			assertRejected(helper, reloadWithPack(helper, "wrong-count", changedGift("bell", 0), true), good, "wrong count");
			assertRejected(helper, reloadWithPack(helper, "duplicate", duplicate(), true), good, "duplicate");
			assertRejected(helper, reloadWithPack(helper, "missing", Map.of(), false), good, "missing master");
			RitualReloadResult repeated = RitualLoader.reloadFrom(server.getResourceManager(), server.registryAccess());
			helper.assertTrue(repeated.published() && repeated.errors().isEmpty(), "good reload recovers after rejected packs");
		} finally {
			Rituals.restore(before);
		}
		helper.succeed();
	}

	@GameTest
	public void requiredGiftsAreStrictAndAtomic(GameTestHelper helper) {
		MinecraftServer server = server(helper);
		RitualTable before = Rituals.table();
		try {
			RitualTable good = RitualLoader.reloadFrom(server.getResourceManager(), server.registryAccess()).table();
			for (MasterDef def : Masters.all()) {
				Gift gift = GIFTS.get(def.path());
				assertRejected(helper, reloadWithPack(helper, "gift-count-" + def.path(),
					changedGiftCount(def.path(), gift.count() + 1), true), good, def.path() + " valid-range wrong count");
				assertRejected(helper, reloadWithPack(helper, "gift-item-" + def.path(),
					changedGift(def.path(), "minecraft:stone", gift.count()), true), good, def.path() + " existing wrong item");
			}
			assertRejected(helper, reloadWithPack(helper, "gift-poison-missing",
				changedGiftPoison("snake_tongue", false), true), good, "Змееуст without poison matcher");
			assertRejected(helper, reloadWithPack(helper, "gift-poison-unexpected",
				changedGiftPoison("iron_heart", true), true), good, "unexpected poison matcher");
			RitualReloadResult repeated = RitualLoader.reloadFrom(server.getResourceManager(), server.registryAccess());
			helper.assertTrue(repeated.published() && repeated.errors().isEmpty(), "valid gifts still publish after strict validation");
		} finally {
			Rituals.restore(before);
		}
		helper.succeed();
	}

	@GameTest
	public void shardPriceValidationPreservesLegacyAndPublishedSnapshot(GameTestHelper helper) {
		MinecraftServer server = server(helper);
		RitualTable before = Rituals.table();
		try {
			RitualTable shippedTable = RitualLoader.reloadFrom(server.getResourceManager(), server.registryAccess()).table();
			JsonObject modern = JsonParser.parseString(shipped("iron_heart")).getAsJsonObject();
			JsonObject legacy = modern.deepCopy();
			legacy.addProperty("reserve_gate", 30);
			legacy.addProperty("mana_percent", 35);
			legacy.addProperty("shards_enabled", false);
			legacy.remove("shards");
			legacy.getAsJsonObject("alloy").addProperty("item", "minecraft:iron_ingot");
			legacy.getAsJsonObject("memory").addProperty("item", "minecraft:rotten_flesh");
			legacy.getAsJsonObject("memory").addProperty("count", 6);
			RitualReloadResult loaded = reloadWithPack(helper, "legacy-iron", ironHeart(legacy), true);
			helper.assertTrue(loaded.published() && loaded.errors().isEmpty(), "historical iron and disabled shards still load");
			RitualStep step = loaded.table().stage2(TestUtil.id("iron_heart")).orElseThrow();
			helper.assertTrue(!step.shardsEnabled() && step.shards().isEmpty(), "legacy step has no shard charge");
			helper.assertValueEqual(step.alloy().item(), Identifier.withDefaultNamespace("iron_ingot"),
				Component.literal("legacy alloy remains iron"));
			helper.assertValueEqual(step.memory(), new RitualRequirement(TestUtil.id("risen_ash"), 2, false, false),
				Component.literal("legacy memory uses the current ash offering"));
			helper.assertValueEqual(loaded.table().steps().size(), shippedTable.steps().size(), Component.literal("complete mixed table"));
			var oldSecond = CrucibleRiteCatalog.find(TestUtil.id("iron_heart"), 1).orElseThrow();
			helper.assertValueEqual(oldSecond.price(49), 12, "the historical rate cannot change the II price");
			JsonObject oldThird = JsonParser.parseString(shipped("iron_heart", 3)).getAsJsonObject();
			oldThird.addProperty("reserve_gate", 60);
			oldThird.addProperty("mana_percent", 50);
			var oldPrices = reloadWithPack(helper, "legacy-stage-three", Map.of(
				"veldar/ritual/iron_heart_stage_2.json", legacy.toString(),
				"veldar/ritual/iron_heart_stage_3.json", oldThird.toString()), true);
			helper.assertTrue(oldPrices.published(), "both historical price entries can still be loaded");
			var oldThirdPrice = CrucibleRiteCatalog.find(TestUtil.id("iron_heart"), 2).orElseThrow();
			helper.assertValueEqual(oldThirdPrice.price(65), 30, "the historical rate cannot change the III price");
			oldThird.remove("mana_percent");
			assertRejected(helper, reloadWithPack(helper, "partial-legacy-price", Map.of(
				"veldar/ritual/iron_heart_stage_3.json", oldThird.toString()), true), oldPrices.table(), "incomplete historical price");

			JsonObject disabled = modern.deepCopy();
			disabled.addProperty("shards_enabled", false);
			disabled.remove("shards");
			RitualReloadResult modernDisabled = reloadWithPack(helper, "disabled-veladium", ironHeart(disabled), true);
			helper.assertTrue(modernDisabled.published() && modernDisabled.errors().isEmpty(), "modern alloy may keep shards disabled");
			RitualTable good = modernDisabled.table();
			JsonArray legacyShards = JsonParser.parseString("""
				[{"item":"veldar:rock_crystal_shard","count":8},{"item":"veldar:morion_shard","count":8}]
				""").getAsJsonArray();
			modern.add("shards", legacyShards);
			modern.addProperty("shards_enabled", true);
			RitualReloadResult accepted = reloadWithPack(helper, "legacy-valid-shards", ironHeart(modern), true);
			helper.assertTrue(accepted.published() && accepted.errors().isEmpty(), "old shard prices can still be read");
			helper.assertTrue(accepted.table().stage2(TestUtil.id("iron_heart")).orElseThrow().shards().isEmpty(),
				"published promotions ignore valid legacy shard prices");
			good = accepted.table();
			assertRejected(helper, reloadWithPack(helper, "missing-shard-cost", ironHeart(withoutShards(modern)), true),
				good, "enabled without costs");
			JsonObject disabledWithPrice = modern.deepCopy();
			disabledWithPrice.addProperty("shards_enabled", false);
			assertRejected(helper, reloadWithPack(helper, "unexpected-shard-cost", ironHeart(disabledWithPrice), true),
				good, "disabled with costs");
			JsonObject modernIron = modern.deepCopy();
			modernIron.getAsJsonObject("alloy").addProperty("item", "minecraft:iron_ingot");
			assertRejected(helper, reloadWithPack(helper, "modern-iron", ironHeart(modernIron), true), good, "enabled with iron");

			JsonObject duplicate = modern.deepCopy();
			JsonArray shards = duplicate.getAsJsonArray("shards");
			shards.set(1, shards.get(0).deepCopy());
			assertRejected(helper, reloadWithPack(helper, "duplicate-shard-cost", ironHeart(duplicate), true),
				good, "same shard twice");
			JsonObject unknown = modern.deepCopy();
			unknown.getAsJsonArray("shards").get(1).getAsJsonObject().addProperty("item", "veldar:invalid_shard");
			assertRejected(helper, reloadWithPack(helper, "unknown-shard-cost", ironHeart(unknown), true),
				good, "unregistered shard");
			JsonObject vanilla = modern.deepCopy();
			vanilla.getAsJsonArray("shards").get(1).getAsJsonObject().addProperty("item", "minecraft:amethyst_shard");
			assertRejected(helper, reloadWithPack(helper, "vanilla-shard-cost", ironHeart(vanilla), true),
				good, "vanilla shard is not a ritual shard");
			JsonObject zero = modern.deepCopy();
			zero.getAsJsonArray("shards").get(1).getAsJsonObject().addProperty("count", 0);
			assertRejected(helper, reloadWithPack(helper, "zero-shard-cost", ironHeart(zero), true), good, "zero shard cost");
			JsonObject fractional = modern.deepCopy();
			fractional.getAsJsonArray("shards").get(1).getAsJsonObject().addProperty("count", 8.5);
			assertRejected(helper, reloadWithPack(helper, "fractional-shard-cost", ironHeart(fractional), true),
				good, "fractional shard cost");
			JsonObject overflow = modern.deepCopy();
			overflow.getAsJsonArray("shards").get(1).getAsJsonObject().addProperty("count", (1L << 32) + 8);
			assertRejected(helper, reloadWithPack(helper, "overflow-shard-cost", ironHeart(overflow), true),
				good, "overflowing shard cost");
			JsonObject nullPrice = disabled.deepCopy();
			nullPrice.add("shards", com.google.gson.JsonNull.INSTANCE);
			assertRejected(helper, reloadWithPack(helper, "null-shard-cost", ironHeart(nullPrice), true),
				good, "explicit null is not an empty shard list");
			JsonObject extra = modern.deepCopy();
			extra.getAsJsonArray("shards").get(1).getAsJsonObject().addProperty("unused", true);
			assertRejected(helper, reloadWithPack(helper, "unknown-shard-field", ironHeart(extra), true), good, "unknown cost field");
		} finally {
			Rituals.restore(before);
		}
		helper.succeed();
	}

	private static Map<String, String> ironHeart(JsonObject json) {
		return Map.of("veldar/ritual/iron_heart_stage_2.json", json.toString());
	}

	private static JsonObject withoutShards(JsonObject json) {
		JsonObject copy = json.deepCopy();
		copy.remove("shards");
		return copy;
	}

	private static void assertRejected(GameTestHelper helper, RitualReloadResult result, RitualTable expected, String what) {
		helper.assertFalse(result.published(), what + " rejected");
		helper.assertFalse(result.errors().isEmpty(), what + " reports an error");
		helper.assertTrue(result.table() == expected && Rituals.table() == expected, what + " preserves the previous snapshot");
	}

	private static RitualReloadResult reloadWithPack(GameTestHelper helper, String name, Map<String, String> files, boolean includeBase) {
		MinecraftServer server = server(helper);
		Path root = Path.of("veldar-test-packs", "ritual-" + name);
		try {
			if (!includeBase) {
				for (MasterDef def : Masters.all()) {
					if (def.path().equals("iron_heart")) continue;
					files = new LinkedHashMap<>(files);
					files.put("veldar/ritual/" + def.path() + "_stage_2.json", shipped(def.path()));
				}
			}
			for (Map.Entry<String, String> file : files.entrySet()) {
				Path path = root.resolve("data").resolve(file.getKey());
				Files.createDirectories(path.getParent());
				Files.writeString(path, file.getValue(), StandardCharsets.UTF_8);
			}
		} catch (IOException e) {
			throw new IllegalStateException(e);
		}
		PackResources pack = new PathPackResources(new PackLocationInfo("veldar_ritual_test", Component.literal("test"),
			PackSource.BUILT_IN, Optional.empty()), root);
		List<PackResources> packs = includeBase ? new ArrayList<>(server.getResourceManager().listPacks().toList()) : new ArrayList<>();
		packs.add(pack);
		return RitualLoader.reloadFrom(new MultiPackResourceManager(PackType.SERVER_DATA, packs), server.registryAccess());
	}

	private static Map<String, String> changedGift(String item, int count) {
		return changedGift("iron_heart", "veldar-test:" + item, count);
	}

	private static Map<String, String> changedGift(String master, String item, int count) {
		JsonObject json = JsonParser.parseString(shipped(master)).getAsJsonObject();
		JsonObject gift = json.getAsJsonObject("gift");
		gift.addProperty("item", item);
		gift.addProperty("count", count);
		gift.addProperty("poison", false);
		return Map.of("veldar/ritual/" + master + "_stage_2.json", json.toString());
	}

	private static Map<String, String> changedGiftCount(String master, int count) {
		JsonObject json = JsonParser.parseString(shipped(master)).getAsJsonObject();
		json.getAsJsonObject("gift").addProperty("count", count);
		return Map.of("veldar/ritual/" + master + "_stage_2.json", json.toString());
	}

	private static Map<String, String> changedGiftPoison(String master, boolean poison) {
		JsonObject json = JsonParser.parseString(shipped(master)).getAsJsonObject();
		json.getAsJsonObject("gift").addProperty("poison", poison);
		return Map.of("veldar/ritual/" + master + "_stage_2.json", json.toString());
	}

	private static Map<String, String> duplicate() {
		return Map.of("veldar/ritual/duplicate.json", shipped("iron_heart"));
	}

	private static String shipped(String master) {
		return shipped(master, 2);
	}

	private static String shipped(String master, int stage) {
		Path path = FabricLoader.getInstance().getModContainer("veldar").orElseThrow()
			.findPath("data/veldar/ritual/" + master + "_stage_" + stage + ".json").orElseThrow();
		try {
			return Files.readString(path, StandardCharsets.UTF_8);
		} catch (IOException e) {
			throw new IllegalStateException(e);
		}
	}

	private static MinecraftServer server(GameTestHelper helper) {
		return helper.getLevel().getServer();
	}

	private record Gift(String item, int count) {
	}
}
