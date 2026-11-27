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

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import net.minecraft.core.Direction;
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
		"snake_tongue", new Gift("tipped_arrow", 8),
		"great_serpent", new Gift("gold_ingot", 10),
		"windfall", new Gift("golden_apple", 1),
		"earth_rumble", new Gift("rotten_flesh", 16),
		"lodestar", new Gift("amethyst_shard", 16)
	);

	@GameTest
	public void shippedStageTwoTable(GameTestHelper helper) {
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
				helper.assertValueEqual(step.manaPercent(), 35, Component.literal(def.path() + " percent"));
				helper.assertFalse(step.shardsEnabled(), def.path() + " shards disabled");
				helper.assertValueEqual(step.requirement(Direction.NORTH), step.gift(), Component.literal(def.path() + " north"));
				helper.assertValueEqual(step.requirement(Direction.EAST), step.alloy(), Component.literal(def.path() + " east"));
				helper.assertValueEqual(step.requirement(Direction.SOUTH), step.memory(), Component.literal(def.path() + " south"));
				helper.assertValueEqual(step.requirement(Direction.WEST), step.hand(), Component.literal(def.path() + " west"));
				helper.assertValueEqual(step.alloy().count(), 2, Component.literal(def.path() + " alloy"));
				helper.assertValueEqual(step.memory().count(), 6, Component.literal(def.path() + " memory"));
				helper.assertTrue(step.hand().signedByOwner(), def.path() + " owner book");
				for (RitualRequirement requirement : step.requirements().values()) {
					helper.assertTrue(BuiltInRegistries.ITEM.containsKey(requirement.item()), "26.3 item " + requirement.item());
				}
			}
			RitualStep earth = result.table().stage2(Identifier.fromNamespaceAndPath("veldar", "earth_rumble")).orElseThrow();
			helper.assertValueEqual(earth.gift().count() + earth.memory().count(), 22, Component.literal("Гул has separate 16+6 flesh"));
			RitualStep cost = result.table().stage2(Identifier.fromNamespaceAndPath("veldar", "iron_heart")).orElseThrow();
			helper.assertValueEqual(List.of(cost.manaCost(30), cost.manaCost(32), cost.manaCost(38), cost.manaCost(49)),
				List.of(11, 12, 14, 18), Component.literal("ceil(0.35R)"));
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
		Path path = FabricLoader.getInstance().getModContainer("veldar").orElseThrow()
			.findPath("data/veldar/ritual/" + master + "_stage_2.json").orElseThrow();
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
