package dev.veldar.test;

import java.lang.reflect.Method;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import it.unimi.dsi.fastutil.objects.Object2IntMap;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.GlobalPos;
import net.minecraft.core.Holder;
import net.minecraft.core.HolderSet;
import net.minecraft.core.component.DataComponentType;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.ItemTags;
import net.minecraft.tags.TagKey;
import net.minecraft.util.RandomSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.damagesource.DamageSources;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.ai.attributes.Attribute;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.monster.zombie.Zombie;
import net.minecraft.world.entity.projectile.arrow.Arrow;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.CreativeModeTab;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.ItemUseAnimation;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.Rarity;
import net.minecraft.world.item.component.ItemAttributeModifiers;
import net.minecraft.world.item.component.ItemLore;
import net.minecraft.world.item.component.LodestoneTracker;
import net.minecraft.world.item.enchantment.Enchantment;
import net.minecraft.world.item.enchantment.EnchantmentHelper;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.item.equipment.EquipmentAssets;
import net.minecraft.world.item.equipment.Equippable;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.CampfireBlock;
import net.minecraft.world.level.block.piston.PistonBaseBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.PushReaction;
import net.minecraft.world.level.storage.loot.LootParams;
import net.minecraft.world.level.storage.loot.LootTable;
import net.minecraft.world.level.storage.loot.parameters.LootContextParamSets;
import net.minecraft.world.level.storage.loot.parameters.LootContextParams;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

import net.fabricmc.fabric.api.entity.FakePlayer;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.fabricmc.fabric.api.item.v1.EnchantingContext;
import net.fabricmc.fabric.api.item.v1.EnchantmentEvents;
import net.fabricmc.fabric.api.util.TriState;
import net.fabricmc.loader.api.FabricLoader;

import dev.veldar.fx.VeldarSound;
import dev.veldar.Veldar;
import dev.veldar.artifact.ArtifactData;
import dev.veldar.artifact.ArtifactGroup;
import dev.veldar.artifact.ArtifactMemory;
import dev.veldar.artifact.ArtifactSchema;
import dev.veldar.artifact.Artifacts;
import dev.veldar.artifact.Grant;
import dev.veldar.artifact.OpalData;
import dev.veldar.artifact.VeldarSeason;
import dev.veldar.item.LodestarItem;
import dev.veldar.item.MasterBowItem;
import dev.veldar.item.MasterItem;
import dev.veldar.item.VeldarBlocks;
import dev.veldar.item.VeldarComponents;
import dev.veldar.item.Svetets;
import dev.veldar.item.VeldarCreativeTab;
import dev.veldar.shrine.MasterImprint;
import dev.veldar.item.VeldarItems;
import dev.veldar.izbornik.Izbornik;
import dev.veldar.item.VeldarTags;
import dev.veldar.master.MasterDef;
import dev.veldar.master.MasterItems;
import dev.veldar.master.Masters;
import dev.veldar.memory.MemoryCounter;
import dev.veldar.memory.MemoryDef;
import dev.veldar.memory.MemoryRules;
import dev.veldar.protect.Protection;
import dev.veldar.recall.Recall;

// The 10 masters as own items with netherite numbers: looks, stats, Skript enchantments and their effects, flags, closed
// enchanting, blank masters, the lodestar; the Hearth block; the tab
public class MasterItemsGameTest {
	// Masters placed in a vanilla item-type tag on purpose (A44): Суховей in #swords, Бурелом in #axes
	private static final Set<String> TYPE_TAGGED = Set.of("dry_wind", "windfall");

	/**
	 * What every master must be, written out here independently of the table (Skript order). netherite is the vanilla
	 * prototype whose numbers the master copies (none for the bow and the lodestar); itemClass its Java class.
	 */
	private record Expected(String path, Item item, Class<? extends Item> itemClass, Item netherite, String name, EquipmentSlot armorSlot,
		Map<ResourceKey<Enchantment>, Integer> enchantments, String counter, int t1, int t2, int t3) {
	}

	private static final List<Expected> EXPECTED = List.of(
		new Expected("iron_heart", VeldarItems.IRON_HEART, MasterItem.class, Items.NETHERITE_CHESTPLATE, "Железное Сердце", EquipmentSlot.CHEST,
			ench(Enchantments.PROTECTION, 4, Enchantments.THORNS, 3, Enchantments.UNBREAKING, 3), MemoryCounter.HITS_TAKEN, 100, 1000, 5000),
		new Expected("night_hag", VeldarItems.NIGHT_HAG, MasterItem.class, Items.NETHERITE_HELMET, "Ночница", EquipmentSlot.HEAD,
			ench(Enchantments.PROTECTION, 4, Enchantments.THORNS, 3, Enchantments.AQUA_AFFINITY, 1, Enchantments.UNBREAKING, 3),
			MemoryCounter.MINUTES_WORN, 60, 600, 3000),
		new Expected("storm_petrel", VeldarItems.STORM_PETREL, MasterItem.class, Items.NETHERITE_LEGGINGS, "Буревестник", EquipmentSlot.LEGS,
			ench(Enchantments.PROTECTION, 4, Enchantments.SWIFT_SNEAK, 3, Enchantments.THORNS, 3, Enchantments.UNBREAKING, 3),
			MemoryCounter.MINUTES_TRAVELLED, 60, 600, 3000),
		new Expected("starfall", VeldarItems.STARFALL, MasterItem.class, Items.NETHERITE_BOOTS, "Звездопад", EquipmentSlot.FEET,
			ench(Enchantments.PROTECTION, 4, Enchantments.DEPTH_STRIDER, 3, Enchantments.THORNS, 3, Enchantments.UNBREAKING, 3),
			MemoryCounter.FALLS_ABSORBED, 25, 250, 1000),
		new Expected("dry_wind", VeldarItems.DRY_WIND, MasterItem.class, Items.NETHERITE_SWORD, "Суховей", null,
			ench(Enchantments.SHARPNESS, 5, Enchantments.SWEEPING_EDGE, 3, Enchantments.FIRE_ASPECT, 2, Enchantments.KNOCKBACK, 2, Enchantments.LOOTING, 3),
			MemoryCounter.KILLS, 50, 500, 2500),
		new Expected("snake_tongue", VeldarItems.SNAKE_TONGUE, MasterBowItem.class, null, "Змееуст", null,
			ench(Enchantments.POWER, 5, Enchantments.INFINITY, 1, Enchantments.FLAME, 1, Enchantments.PUNCH, 2), MemoryCounter.ARROWS_LANDED, 50, 500, 2500),
		new Expected("great_serpent", VeldarItems.GREAT_SERPENT, MasterItem.class, Items.NETHERITE_PICKAXE, "Полоз", null,
			ench(Enchantments.EFFICIENCY, 5, Enchantments.FORTUNE, 3), MemoryCounter.ORES_MINED, 100, 1000, 5000),
		new Expected("windfall", VeldarItems.WINDFALL, MasterItem.class, Items.NETHERITE_AXE, "Бурелом", null,
			ench(Enchantments.EFFICIENCY, 5, Enchantments.SHARPNESS, 5), MemoryCounter.TREES_FELLED, 25, 250, 1000),
		new Expected("earth_rumble", VeldarItems.EARTH_RUMBLE, MasterItem.class, Items.NETHERITE_SHOVEL, "Гул Земли", null,
			ench(Enchantments.EFFICIENCY, 5), MemoryCounter.GROUND_DUG, 500, 5000, 25000),
		new Expected("lodestar", VeldarItems.LODESTAR, LodestarItem.class, null, "Путеводная Звезда", null, Map.of(),
			MemoryCounter.JOURNEYS, 10, 100, 500));

	private static final List<String> LODESTAR_FRAMES = List.of("lodestar_dim", "lodestar_mid", "lodestar_bright",
		"lodestar_flare_0", "lodestar_flare_1", "lodestar_flare_2");

	@GameTest
	public void baseAndLooks(GameTestHelper helper) {
		List<MasterDef> all = Masters.all();
		helper.assertValueEqual(all.stream().map(MasterDef::id).toList(), EXPECTED.stream().map(e -> Veldar.id(e.path())).toList(),
			Component.literal("table ids in Skript order"));
		for (int i = 0; i < all.size(); i++) {
			Expected e = EXPECTED.get(i);
			MasterDef def = all.get(i);
			ArtifactData data = data(def);
			ItemStack s = MasterItems.create(def, TestUtil.regs(helper), data);
			String what = e.path() + ": ";
			helper.assertTrue(def.item() == e.item() && s.is(e.item()), what + "item " + s.getItem());
			helper.assertValueEqual(BuiltInRegistries.ITEM.getKey(s.getItem()), Veldar.id(e.path()), Component.literal(what + "item id"));
			helper.assertValueEqual(s.getItem().getClass(), e.itemClass(), Component.literal(what + "item class"));
			helper.assertValueEqual(s.getMaxStackSize(), 1, Component.literal(what + "stack size"));
			// The item's default model, not a per-stack one
			helper.assertValueEqual(s.get(DataComponents.ITEM_MODEL), Veldar.id(e.path()), Component.literal(what + "item model"));
			helper.assertFalse(s.hasNonDefault(DataComponents.ITEM_MODEL), what + "item model is the item default");
			helper.assertValueEqual(s.getItem().getDescriptionId(), "item.veldar." + e.path(), Component.literal(what + "name key"));
			helper.assertFalse(s.hasNonDefault(DataComponents.ITEM_NAME), what + "no per-stack name");
			helper.assertValueEqual(s.getHoverName().getString(), e.name(), Component.literal(what + "name"));
			helper.assertValueEqual(s.get(VeldarComponents.ARTIFACT), data, Component.literal(what + "artifact data"));
			helper.assertValueEqual(s.get(VeldarComponents.MEMORY), ArtifactMemory.EMPTY, Component.literal(what + "memory seeded"));
			helper.assertFalse(s.has(VeldarComponents.NOTCHES), what + "no notches before the issue (0.1.8)");
			// The patch holds only what makes the stack an instance: enchantments (the lodestar has none) and the artifact components
			Set<DataComponentType<?>> patch = s.getComponentsPatch().split().added().keySet();
			Set<DataComponentType<?>> expectedPatch = e.enchantments().isEmpty()
				? Set.of(VeldarComponents.ARTIFACT, VeldarComponents.MEMORY)
				: Set.of(DataComponents.ENCHANTMENTS, VeldarComponents.ARTIFACT, VeldarComponents.MEMORY);
			helper.assertValueEqual(patch, expectedPatch, Component.literal(what + "patch"));
			helper.assertTrue(s.getComponentsPatch().split().removed().isEmpty(), what + "nothing removed from the defaults");

			Equippable equippable = s.get(DataComponents.EQUIPPABLE);
			if (e.armorSlot() != null) {
				helper.assertTrue(equippable != null, what + "equippable");
				helper.assertValueEqual(equippable.slot(), e.armorSlot(), Component.literal(what + "slot"));
				helper.assertValueEqual(equippable.assetId(), Optional.of(ResourceKey.create(EquipmentAssets.ROOT_ID, Veldar.id(e.path()))),
					Component.literal(what + "equipment asset"));
				helper.assertFalse(s.hasNonDefault(DataComponents.EQUIPPABLE), what + "equipment asset is the item default");
				helper.assertTrue(equippable.equipSound().equals(VeldarSound.GEAR_MASTER.holder()), what + "master equip sound");
				helper.assertTrue(asset("equipment/" + e.path() + ".json"), what + "equipment asset file");
			} else {
				helper.assertTrue(equippable == null, what + "not equippable");
			}
			helper.assertTrue(asset("items/" + e.path() + ".json"), what + "item model definition");

			// The group of the vanilla item the master stands for (the spyglass for the lodestar), also on a blank item
			Item vanilla = e.netherite() != null ? e.netherite() : e.path().equals("snake_tongue") ? Items.BOW : Items.SPYGLASS;
			Optional<ArtifactGroup> group = ArtifactGroup.of(new ItemStack(vanilla));
			helper.assertTrue(group.isPresent() && group.equals(Optional.of(def.group())), what + "table group " + def.group() + ", vanilla " + group);
			helper.assertValueEqual(ArtifactGroup.of(s), group, Component.literal(what + "group"));
			helper.assertValueEqual(Artifacts.group(s), group, Component.literal(what + "Artifacts.group"));
			ItemStack blank = new ItemStack(e.item());
			helper.assertValueEqual(ArtifactGroup.of(blank), group, Component.literal(what + "blank group"));
			helper.assertValueEqual(MemoryRules.def(blank), Optional.of(MemoryRules.groupDefault(group.get())),
				Component.literal(what + "blank memory by group"));
		}
		for (String file : List.of("items/last_hearth.json", "blockstates/last_hearth.json", "models/block/last_hearth.json",
				"textures/block/last_hearth_top.png", "textures/block/last_hearth_side.png", "models/item/snake_tongue_pulling_2.json",
				"textures/entity/equipment/humanoid_leggings/storm_petrel.png", "models/item/lodestar_held.json", "models/item/lodestar_raised.json")) {
			helper.assertTrue(asset(file), "asset " + file);
		}
		for (String frame : LODESTAR_FRAMES) {
			helper.assertTrue(asset("models/item/" + frame + ".json"), "lodestar model " + frame);
			helper.assertTrue(asset("textures/item/" + frame + ".png"), "lodestar texture " + frame);
		}
		// The spyglass look is gone
		for (String file : List.of("models/item/lodestar_in_hand.json", "textures/item/lodestar_model.png", "models/item/lodestar.json")) {
			helper.assertFalse(asset(file), "removed asset " + file);
		}
		helper.succeed();
	}

	@GameTest
	public void statsEqualNetherite(GameTestHelper helper) {
		Map<Item, Double> armor = Map.of(Items.NETHERITE_HELMET, 3.0, Items.NETHERITE_CHESTPLATE, 8.0, Items.NETHERITE_LEGGINGS, 6.0,
			Items.NETHERITE_BOOTS, 3.0);
		Map<Item, double[]> tools = Map.of(Items.NETHERITE_SWORD, new double[] {7.0, -2.4}, Items.NETHERITE_PICKAXE, new double[] {5.0, -2.8},
			Items.NETHERITE_AXE, new double[] {9.0, -3.0}, Items.NETHERITE_SHOVEL, new double[] {5.5, -3.0});
		List<DataComponentType<?>> sameAsNetherite = List.of(DataComponents.ATTRIBUTE_MODIFIERS, DataComponents.MAX_DAMAGE,
			DataComponents.ENCHANTABLE, DataComponents.TOOL, DataComponents.WEAPON, DataComponents.BLOCK_TRANSFORMER);
		for (Expected e : EXPECTED) {
			ItemStack s = master(helper, e.path());
			String what = e.path() + ": ";
			ItemAttributeModifiers modifiers = s.get(DataComponents.ATTRIBUTE_MODIFIERS);
			if (e.netherite() != null) {
				ItemStack netherite = new ItemStack(e.netherite());
				for (DataComponentType<?> type : sameAsNetherite) {
					helper.assertTrue(Objects.equals(s.get(type), netherite.get(type)),
						what + type + " " + s.get(type) + " equals netherite " + netherite.get(type));
				}
				if (armor.containsKey(e.netherite())) {
					assertNear(helper, armor.get(e.netherite()), sum(modifiers, Attributes.ARMOR), what + "armor");
					assertNear(helper, 3.0, sum(modifiers, Attributes.ARMOR_TOUGHNESS), what + "toughness");
					assertNear(helper, 0.1, sum(modifiers, Attributes.KNOCKBACK_RESISTANCE), what + "knockback resistance");
				} else {
					assertNear(helper, tools.get(e.netherite())[0], sum(modifiers, Attributes.ATTACK_DAMAGE), what + "attack damage");
					assertNear(helper, tools.get(e.netherite())[1], sum(modifiers, Attributes.ATTACK_SPEED), what + "attack speed");
					helper.assertValueEqual(s.get(DataComponents.MAX_DAMAGE), 2031, Component.literal(what + "netherite tool durability"));
					helper.assertValueEqual(s.getDestroySpeed(Blocks.STONE.defaultBlockState()),
						netherite.getDestroySpeed(Blocks.STONE.defaultBlockState()), Component.literal(what + "speed on stone"));
				}
				// Repaired by nothing: the empty veldar:repairs_master tag instead of netherite ingots
				HolderSet<Item> repair = s.get(DataComponents.REPAIRABLE).items();
				helper.assertTrue(repair instanceof HolderSet.Named<Item> named && named.key().equals(VeldarTags.REPAIRS_MASTER) && named.size() == 0,
					what + "repair tag " + repair);
				helper.assertFalse(s.isValidRepairItem(new ItemStack(Items.NETHERITE_INGOT)), what + "netherite ingot repairs it");
				helper.assertTrue(netherite.isValidRepairItem(new ItemStack(Items.NETHERITE_INGOT)), what + "control: ingot repairs netherite");
			} else {
				helper.assertTrue(modifiers.modifiers().isEmpty(), what + "bow and lodestar have no modifiers");
			}
		}
		ItemStack pickaxe = master(helper, "great_serpent");
		helper.assertTrue(pickaxe.isCorrectToolForDrops(Blocks.OBSIDIAN.defaultBlockState()), "Полоз mines obsidian");
		helper.assertTrue(pickaxe.isCorrectToolForDrops(Blocks.ANCIENT_DEBRIS.defaultBlockState()), "Полоз mines ancient debris");
		// The bow's numbers are Items.BOW's
		ItemStack bow = master(helper, "snake_tongue");
		helper.assertValueEqual(bow.get(DataComponents.MAX_DAMAGE), 384, Component.literal("bow durability"));
		helper.assertTrue(Objects.equals(bow.get(DataComponents.ENCHANTABLE), new ItemStack(Items.BOW).get(DataComponents.ENCHANTABLE)),
			"bow enchantable value");
		helper.assertFalse(master(helper, "lodestar").has(DataComponents.MAX_DAMAGE), "lodestar has no durability");
		helper.succeed();
	}

	@GameTest
	public void enchantmentsMatchSkript(GameTestHelper helper) {
		for (Expected e : EXPECTED) {
			ItemStack s = master(helper, e.path());
			Map<ResourceKey<Enchantment>, Integer> actual = new HashMap<>();
			for (Object2IntMap.Entry<Holder<Enchantment>> entry : s.getEnchantments().entrySet()) {
				actual.put(entry.getKey().unwrapKey().orElseThrow(), entry.getIntValue());
			}
			helper.assertValueEqual(actual, e.enchantments(), Component.literal(e.path() + ": enchantments"));
		}
		ItemStack lodestar = master(helper, "lodestar");
		helper.assertFalse(lodestar.isEnchanted(), "lodestar has no enchantments");
		helper.assertFalse(lodestar.has(DataComponents.ENCHANTMENT_GLINT_OVERRIDE), "lodestar has no glint");
		helper.succeed();
	}

	/**
	 * supported_items of an enchantment gates only enchanting, not its effects: the effects run on our items although
	 * they are in no enchantable tag. Every value is compared with the same blank master (no enchantments).
	 */
	@GameTest
	public void enchantmentEffectsApply(GameTestHelper helper) {
		ServerLevel level = helper.getLevel();
		FakePlayer player = TestUtil.fakePlayer(helper, GameType.SURVIVAL);
		FakePlayer target = TestUtil.fakePlayer(helper, GameType.SURVIVAL);
		DamageSource melee = level.damageSources().playerAttack(player);

		// Sharpness V: +1 + 0.5 x 4 = 3 damage
		for (String path : List.of("dry_wind", "windfall")) {
			assertNear(helper, 3.0, EnchantmentHelper.modifyDamage(level, master(helper, path), target, melee, 0F), path + " sharpness");
			assertNear(helper, 0.0, EnchantmentHelper.modifyDamage(level, blank(path), target, melee, 0F), path + " blank: no bonus");
		}
		// Sweeping Edge III: ratio 3/4 (the sweep itself needs #minecraft:swords: sweepAndAxeTags)
		assertNear(helper, 0.75, modifierSum(master(helper, "dry_wind"), Attributes.SWEEPING_DAMAGE_RATIO), "sweeping edge ratio");

		// Protection IV on four pieces: 4 each
		for (String path : List.of("iron_heart", "night_hag", "storm_petrel", "starfall")) {
			ItemStack piece = master(helper, path);
			player.setItemSlot(piece.get(DataComponents.EQUIPPABLE).slot(), piece);
		}
		assertNear(helper, 16.0, EnchantmentHelper.getDamageProtection(level, player, level.damageSources().generic()), "protection");
		for (String path : List.of("iron_heart", "night_hag", "storm_petrel", "starfall")) {
			player.setItemSlot(blank(path).get(DataComponents.EQUIPPABLE).slot(), blank(path));
		}
		assertNear(helper, 0.0, EnchantmentHelper.getDamageProtection(level, player, level.damageSources().generic()), "blank armor protection");

		// Efficiency V: mining efficiency +26, through the same call LivingEntity uses on an equipment change
		for (String path : List.of("great_serpent", "windfall", "earth_rumble")) {
			assertNear(helper, 26.0, modifierSum(master(helper, path), Attributes.MINING_EFFICIENCY), path + " efficiency");
			assertNear(helper, 0.0, modifierSum(blank(path), Attributes.MINING_EFFICIENCY), path + " blank efficiency");
		}

		// Fortune III on diamond ore: 1 to 4 diamonds (mean 2.2) against exactly 1
		BlockPos ore = helper.absolutePos(new BlockPos(1, 1, 1));
		BlockState diamondOre = Blocks.DIAMOND_ORE.defaultBlockState();
		int rolls = 200;
		int fortune = 0;
		int plain = 0;
		for (int i = 0; i < rolls; i++) {
			fortune += count(Block.getDrops(diamondOre, level, ore, null, player, master(helper, "great_serpent")), Items.DIAMOND);
			plain += count(Block.getDrops(diamondOre, level, ore, null, player, blank("great_serpent")), Items.DIAMOND);
		}
		helper.assertValueEqual(plain, rolls, Component.literal("blank pickaxe diamonds"));
		helper.assertTrue(fortune >= rolls * 3 / 2, "fortune diamonds " + fortune + " of " + rolls + " ores");

		// Looting III on the zombie table: rotten flesh 0-2 plus 0-1 per level; the same seed, so never fewer than without.
		// Seeds start at 1: getRandomItems treats seed 0 as «no seed» and rolls with the level's random
		Zombie zombie = EntityTypes.ZOMBIE.create(level, EntitySpawnReason.LOAD);
		zombie.snapTo(player.getX(), player.getY(), player.getZ());
		LootTable zombieLoot = level.getServer().reloadableRegistries().getLootTable(EntityTypes.ZOMBIE.getDefaultLootTable().orElseThrow());
		int looting = 0;
		int unlooted = 0;
		for (long seed = 1; seed <= rolls; seed++) {
			player.setItemSlot(EquipmentSlot.MAINHAND, master(helper, "dry_wind"));
			int with = count(zombieLoot.getRandomItems(killedBy(level, zombie, player), seed), Items.ROTTEN_FLESH);
			player.setItemSlot(EquipmentSlot.MAINHAND, blank("dry_wind"));
			int without = count(zombieLoot.getRandomItems(killedBy(level, zombie, player), seed), Items.ROTTEN_FLESH);
			helper.assertTrue(with >= without, "seed " + seed + ": looting " + with + " < " + without);
			looting += with;
			unlooted += without;
		}
		helper.assertTrue(looting - unlooted >= rolls / 2, "looting adds " + (looting - unlooted) + " flesh over " + rolls + " kills");
		zombie.discard();

		// Power V: +3 arrow damage; Infinity: no arrow used; Flame: the arrow burns
		ItemStack bow = master(helper, "snake_tongue");
		ItemStack plainBow = blank("snake_tongue");
		Arrow arrow = new Arrow(level, player, new ItemStack(Items.ARROW), bow);
		DamageSource shot = level.damageSources().arrow(arrow, player);
		assertNear(helper, 3.0, EnchantmentHelper.modifyDamage(level, bow, target, shot, 0F), "power");
		assertNear(helper, 0.0, EnchantmentHelper.modifyDamage(level, plainBow, target, shot, 0F), "blank bow power");
		helper.assertValueEqual(EnchantmentHelper.processAmmoUse(level, bow, new ItemStack(Items.ARROW), 1), 0,
			Component.literal("infinity ammo use"));
		helper.assertValueEqual(EnchantmentHelper.processAmmoUse(level, plainBow, new ItemStack(Items.ARROW), 1), 1,
			Component.literal("blank bow ammo use"));
		EnchantmentHelper.onProjectileSpawned(level, bow, arrow, item -> { });
		helper.assertTrue(arrow.getRemainingFireTicks() > 0, "flame sets the arrow on fire: " + arrow.getRemainingFireTicks());
		Arrow cold = new Arrow(level, player, new ItemStack(Items.ARROW), plainBow);
		EnchantmentHelper.onProjectileSpawned(level, plainBow, cold, item -> { });
		helper.assertValueEqual(cold.getRemainingFireTicks(), 0, Component.literal("blank bow arrow fire"));
		arrow.discard();
		cold.discard();
		helper.succeed();
	}

	private static LootParams killedBy(ServerLevel level, Zombie zombie, FakePlayer player) {
		return new LootParams.Builder(level).withParameter(LootContextParams.THIS_ENTITY, zombie)
			.withParameter(LootContextParams.ORIGIN, zombie.position())
			.withParameter(LootContextParams.DAMAGE_SOURCE, level.damageSources().playerAttack(player))
			.withParameter(LootContextParams.ATTACKING_ENTITY, player)
			.withParameter(LootContextParams.DIRECT_ATTACKING_ENTITY, player)
			.withParameter(LootContextParams.LAST_DAMAGE_PLAYER, player)
			.create(LootContextParamSets.ENTITY);
	}

	@GameTest
	public void flags(GameTestHelper helper) {
		DamageSources sources = helper.getLevel().damageSources();
		List<DamageSource> hazards = List.of(sources.lava(), sources.inFire(), sources.onFire(), sources.cactus(),
			sources.explosion(null, null), sources.lightningBolt());
		for (Expected e : EXPECTED) {
			ItemStack s = master(helper, e.path());
			String what = e.path() + ": ";
			helper.assertValueEqual(s.isDamageableItem(), !s.is(VeldarItems.LODESTAR), what + "ordinary equipment durability");
			helper.assertFalse(s.has(DataComponents.UNBREAKABLE), what + "no default unbreakable component");
			for (DamageSource source : hazards) helper.assertTrue(s.canBeHurtBy(source), what + "can be hurt by " + source.getMsgId());
			helper.assertFalse(s.has(DataComponents.DAMAGE_RESISTANT), what + "no special resistance to damage as a drop");
			helper.assertValueEqual(s.getRarity(), Rarity.RARE, Component.literal(what + "rarity"));
			// No rarity component on the enchanted ones: vanilla raises an enchanted COMMON item to RARE (aqua)
			helper.assertValueEqual(s.get(DataComponents.RARITY), e.enchantments().isEmpty() ? Rarity.RARE : Rarity.COMMON,
				Component.literal(what + "rarity component"));
			helper.assertFalse(s.isEnchantable(), what + "enchanting table refuses it");
			helper.assertFalse(s.has(DataComponents.COOKING_FUEL), what + "not furnace fuel");
			helper.assertTrue(s.getItem().canFitInsideContainerItems(), what + "may lie in a shulker box (a bundle refuses by the mixin)");
			// Суховей (#swords, for the sweep) and Бурелом (#axes) reach enchantable tags through those two vanilla tags;
			// for them only ALLOW_ENCHANTING closes enchanting (enchantingClosed)
			boolean typeTagged = TYPE_TAGGED.contains(e.path());
			List<TagKey<Item>> refused = s.typeHolder().tags()
				.filter(t -> (!typeTagged && t.location().getPath().startsWith("enchantable/")) || t.equals(ItemTags.TRIMMABLE_ARMOR)).toList();
			helper.assertTrue(refused.isEmpty(), what + "in item tags " + refused);
		}
		// Tag-gated vanilla behaviour kept through two vanilla tags that no enchantable tag includes: Полоз harvests whole
		// amethyst clusters (4 shards, Fortune applies), Гул Земли douses a campfire
		ServerLevel level = helper.getLevel();
		FakePlayer player = TestUtil.fakePlayer(helper, GameType.SURVIVAL);
		BlockPos rel = new BlockPos(1, 1, 1);
		BlockPos pos = helper.absolutePos(rel);
		BlockState cluster = Blocks.AMETHYST_CLUSTER.defaultBlockState();
		int rolls = 100;
		int shards = 0;
		for (int i = 0; i < rolls; i++) {
			helper.assertValueEqual(count(Block.getDrops(cluster, level, pos, null, player, blank("great_serpent")), Items.AMETHYST_SHARD), 4,
				Component.literal("blank Полоз shards"));
			shards += count(Block.getDrops(cluster, level, pos, null, player, master(helper, "great_serpent")), Items.AMETHYST_SHARD);
		}
		helper.assertTrue(shards >= rolls * 6, "fortune shards " + shards + " of " + rolls + " clusters");
		helper.assertValueEqual(count(Block.getDrops(cluster, level, pos, null, player, blank("windfall")), Items.AMETHYST_SHARD), 2,
			Component.literal("control: an axe gets 2 shards"));
		helper.setBlock(rel, Blocks.CAMPFIRE);
		helper.assertTrue(level.getBlockState(pos).getValue(CampfireBlock.LIT), "control: the campfire is lit");
		ItemStack shovel = master(helper, "earth_rumble");
		player.setItemSlot(EquipmentSlot.MAINHAND, shovel);
		InteractionResult doused = level.getBlockState(pos).useItemOn(shovel, level, player, InteractionHand.MAIN_HAND,
			new BlockHitResult(Vec3.atCenterOf(pos), Direction.UP, pos, false));
		helper.assertFalse(level.getBlockState(pos).getValue(CampfireBlock.LIT), "Гул Земли douses a campfire: " + doused);
		helper.setBlock(rel, Blocks.AIR);

		// Controls: the vanilla items are fuel, burn, explode, and sit in the enchantable and trim tags
		ItemStack bow = new ItemStack(Items.BOW);
		helper.assertTrue(bow.has(DataComponents.COOKING_FUEL), "control: a plain bow is fuel");
		helper.assertTrue(bow.canBeHurtBy(sources.lava()), "control: a plain bow burns");
		helper.assertTrue(new ItemStack(Items.NETHERITE_SWORD).canBeHurtBy(sources.explosion(null, null)), "control: netherite is not blast proof");
		helper.assertTrue(new ItemStack(Items.NETHERITE_SWORD).is(ItemTags.SHARP_WEAPON_ENCHANTABLE), "control: sword tag");
		helper.assertTrue(new ItemStack(Items.NETHERITE_CHESTPLATE).is(ItemTags.TRIMMABLE_ARMOR), "control: trimmable");
		helper.succeed();
	}

	@GameTest
	public void sweepAndAxeTags(GameTestHelper helper) throws ReflectiveOperationException {
		helper.assertTrue(new ItemStack(VeldarItems.DRY_WIND).is(ItemTags.SWORDS), "Суховей in #minecraft:swords");
		helper.assertTrue(new ItemStack(VeldarItems.WINDFALL).is(ItemTags.AXES), "Бурелом in #minecraft:axes (copper golem scraping)");
		helper.assertTrue(new ItemStack(VeldarItems.DRY_WIND).is(ItemTags.BREAKS_DECORATED_POTS), "Суховей shatters decorated pots");
		helper.assertFalse(new ItemStack(VeldarItems.GREAT_SERPENT).is(ItemTags.BREAKS_DECORATED_POTS), "Полоз does not");
		// Player.isSweepAttack(fullStrike, critical, knockback) is private: on the ground, standing, it ends with the #swords check
		Method sweep = Player.class.getDeclaredMethod("isSweepAttack", boolean.class, boolean.class, boolean.class);
		sweep.setAccessible(true);
		FakePlayer player = TestUtil.fakePlayer(helper, GameType.SURVIVAL);
		player.setOnGround(true);
		player.setItemSlot(EquipmentSlot.MAINHAND, master(helper, "dry_wind"));
		helper.assertTrue((boolean) sweep.invoke(player, true, false, false), "Суховей sweeps");
		player.setItemSlot(EquipmentSlot.MAINHAND, new ItemStack(Items.NETHERITE_SWORD));
		helper.assertTrue((boolean) sweep.invoke(player, true, false, false), "control: a netherite sword sweeps");
		player.setItemSlot(EquipmentSlot.MAINHAND, master(helper, "windfall"));
		helper.assertFalse((boolean) sweep.invoke(player, true, false, false), "Бурелом does not sweep");
		helper.succeed();
	}

	@GameTest
	public void enchantingClosed(GameTestHelper helper) {
		Holder<Enchantment> sharpness = enchantment(helper, Enchantments.SHARPNESS);
		Holder<Enchantment> mending = enchantment(helper, Enchantments.MENDING);
		for (Expected e : EXPECTED) {
			MasterDef def = Masters.byId(Veldar.id(e.path())).orElseThrow();
			ItemStack s = master(helper, e.path());
			// The vanilla item the master stands for takes these enchantments by its tags
			ItemStack control = new ItemStack(e.netherite() != null ? e.netherite() : e.path().equals("snake_tongue") ? Items.BOW : Items.COMPASS);
			for (ResourceKey<Enchantment> key : def.enchantments().keySet()) {
				Holder<Enchantment> holder = enchantment(helper, key);
				helper.assertTrue(control.canBeEnchantedWith(holder, EnchantingContext.ACCEPTABLE), "control: " + control.getItem() + " accepts " + key);
				helper.assertFalse(s.canBeEnchantedWith(holder, EnchantingContext.ACCEPTABLE), e.path() + " accepts " + key);
				helper.assertFalse(s.canBeEnchantedWith(holder, EnchantingContext.PRIMARY), e.path() + " primary " + key);
				// By construction: the item is not in the enchantment's supported items at all (except the two masters
				// in #swords / #axes, where the listener above is the only gate)
				if (!TYPE_TAGGED.contains(e.path()))
					helper.assertFalse(holder.value().definition().supportedItems().contains(s.typeHolder()), e.path() + " supports " + key);
			}
			helper.assertFalse(s.canBeEnchantedWith(mending, EnchantingContext.ACCEPTABLE), e.path() + " accepts mending");
			assertListener(helper, TriState.FALSE, mending, s, e.path());
			helper.assertTrue(Protection.isProtected(s), e.path() + " is protected");
			helper.assertTrue(Protection.isArtifact(s), e.path() + " is an artifact");
		}
		ItemStack hearth = new ItemStack(VeldarItems.LAST_HEARTH);
		helper.assertFalse(hearth.canBeEnchantedWith(enchantment(helper, Enchantments.UNBREAKING), EnchantingContext.ACCEPTABLE), "hearth accepts unbreaking");
		assertListener(helper, TriState.FALSE, mending, hearth, "hearth");
		helper.assertTrue(Protection.isProtected(hearth), "hearth item is protected");
		helper.assertFalse(Protection.isArtifact(hearth), "hearth item is not an artifact instance");

		// Player artifacts stay ordinary: a framed diamond sword takes sharpness at the anvil and the table
		ItemStack framed = TestUtil.framed(helper, Items.DIAMOND_SWORD, TestUtil.player());
		helper.assertTrue(framed.canBeEnchantedWith(sharpness, EnchantingContext.ACCEPTABLE), "framed sword accepts sharpness");
		helper.assertTrue(framed.canBeEnchantedWith(sharpness, EnchantingContext.PRIMARY), "framed sword primary sharpness");
		assertListener(helper, TriState.DEFAULT, sharpness, framed, "framed sword");
		helper.assertFalse(Protection.isProtected(framed), "a framed sword is not protected");
		helper.assertTrue(Protection.isArtifact(framed), "a framed sword is an artifact");

		// A master id on a vanilla item (a later shrine master, a hand-made stack) is still protected; the listener is its only gate
		ItemStack unknown = new ItemStack(Items.NETHERITE_SWORD);
		unknown.set(VeldarComponents.ARTIFACT, new ArtifactData(1, UUID.randomUUID(), Optional.of(Veldar.id("s2_test")), 1, List.of(),
			Optional.empty(), List.of(), 0, 1));
		helper.assertTrue(Protection.isProtected(unknown), "unknown master id is protected");
		helper.assertFalse(unknown.canBeEnchantedWith(sharpness, EnchantingContext.ACCEPTABLE), "unknown master id refuses sharpness");
		assertListener(helper, TriState.FALSE, sharpness, unknown, "unknown master id");
		helper.succeed();
	}

	/**
	 * The ALLOW_ENCHANTING answer itself, in both contexts. The master items and the Hearth item take no enchantment by
	 * the vanilla tags anyway, so canBeEnchantedWith alone would not catch a listener that skips them.
	 */
	private static void assertListener(GameTestHelper helper, TriState expected, Holder<Enchantment> enchantment, ItemStack stack, String what) {
		for (EnchantingContext context : EnchantingContext.values()) {
			helper.assertValueEqual(EnchantmentEvents.ALLOW_ENCHANTING.invoker().allowEnchanting(enchantment, stack, context), expected,
				Component.literal(what + ": listener in " + context));
		}
	}

	@GameTest
	public void applyLookIdempotent(GameTestHelper helper) {
		for (MasterDef def : Masters.all()) {
			ItemStack s = MasterItems.create(def, TestUtil.regs(helper), data(def));
			String what = def.path() + ": ";
			helper.assertFalse(MasterItems.applyLook(s, def, 2), what + "a fresh master needs no repair");
			s.set(DataComponents.ITEM_MODEL, Identifier.withDefaultNamespace("stone"));
			Equippable before = s.get(DataComponents.EQUIPPABLE);
			if (before != null) {
				s.set(DataComponents.EQUIPPABLE, new Equippable(before.slot(), before.equipSound(), Optional.of(EquipmentAssets.NETHERITE),
					before.cameraOverlay(), before.allowedEntities(), before.dispensable(), before.swappable(), before.damageOnHurt(),
					before.equipOnInteract(), before.canBeSheared(), before.shearingSound()));
				helper.assertTrue(s.hasNonDefault(DataComponents.EQUIPPABLE), what + "wrong asset is in the patch");
			}
			helper.assertTrue(MasterItems.applyLook(s, def, 2), what + "wrong look repaired");
			helper.assertValueEqual(s.get(DataComponents.ITEM_MODEL), def.id(), Component.literal(what + "model back"));
			// Repaired by restoring the item default, not by storing a copy of it
			helper.assertFalse(s.hasNonDefault(DataComponents.ITEM_MODEL), what + "model patch dropped");
			helper.assertFalse(s.hasNonDefault(DataComponents.EQUIPPABLE), what + "equippable patch dropped");
			helper.assertTrue(Objects.equals(before, s.get(DataComponents.EQUIPPABLE)), what + "equippable back, sound and flags kept");
			helper.assertFalse(MasterItems.applyLook(s, def, 2), what + "second call changes nothing");
			for (int stage = 0; stage <= def.maxStage(); stage++) {
				helper.assertFalse(MasterItems.applyLook(s, def, stage), what + "0.1 has one look for stage " + stage);
			}
		}
		helper.succeed();
	}

	/**
	 * A master item without veldar:artifact, as a vanilla /give makes it: protected (shulkers, enchanting), but no
	 * artifact and no master id, so no powers. It stays silent until an admin adopts it (A48, RegistryGameTest).
	 */
	@GameTest
	public void blankMasterProtected(GameTestHelper helper) {
		ServerLevel level = helper.getLevel();
		List<Holder<Enchantment>> every = TestUtil.regs(helper).lookupOrThrow(Registries.ENCHANTMENT).listElements()
			.map(h -> (Holder<Enchantment>) h).toList();
		RandomSource random = RandomSource.create(7);
		for (Expected e : EXPECTED) {
			ItemStack s = new ItemStack(e.item());
			String what = e.path() + " blank: ";
			helper.assertTrue(Protection.isProtected(s), what + "protected");
			helper.assertTrue(Protection.isMasterItem(s.getItem()), what + "a master item");
			helper.assertFalse(Protection.isArtifact(s), what + "not an artifact");
			helper.assertFalse(Artifacts.isMaster(s), what + "no master id");
			helper.assertTrue(s.getComponentsPatch().isEmpty(), what + "nothing but the defaults: " + s.getComponentsPatch());
			helper.assertValueEqual(s.getHoverName().getString(), e.name(), Component.literal(what + "name"));
			helper.assertFalse(s.has(DataComponents.UNBREAKABLE), what + "no default unbreakable component");
			helper.assertTrue(s.canBeHurtBy(level.damageSources().lava()), what + "can be destroyed by lava");
			helper.assertFalse(s.isEnchanted(), what + "no enchantments");
			for (Holder<Enchantment> enchantment : every) {
				helper.assertFalse(s.canBeEnchantedWith(enchantment, EnchantingContext.ACCEPTABLE), what + "accepts " + enchantment);
			}
			assertListener(helper, TriState.FALSE, enchantment(helper, Enchantments.UNBREAKING), s, what);
			// The enchanting table offers nothing, even at level 30
			helper.assertTrue(EnchantmentHelper.selectEnchantment(random, s, 30, every.stream()).isEmpty(), what + "table offers enchantments");
		}
		helper.assertFalse(EnchantmentHelper.selectEnchantment(random, new ItemStack(Items.NETHERITE_SWORD), 30, every.stream()).isEmpty(),
			"control: the table enchants a netherite sword");
		helper.assertFalse(Protection.isProtected(new ItemStack(Items.NETHERITE_SWORD)), "control: a plain netherite sword is not protected");
		helper.assertFalse(Protection.isMasterItem(Items.BOW), "control: the vanilla bow is no master item");
		helper.succeed();
	}

	@GameTest
	public void ordinaryWearConsumesOnlyTheBrokenInstancesOpal(GameTestHelper helper) {
		TestUtil.withMasters(helper, () -> {
			ServerLevel level = helper.getLevel();
			FakePlayer player = TestUtil.fakePlayer(helper, GameType.SURVIVAL);
			Identifier master = TestUtil.id("dry_wind");
			var registry = TestUtil.registry(helper);
			ItemStack sword = TestUtil.master(helper, "dry_wind", player.nameAndId(), 2);
			UUID instance = Artifacts.data(sword).instance();
			UUID other = UUID.randomUUID();
			var sibling = registry.issueAdditional(master, Grant.of(player), other, level.getGameTime(), 2);
			try {
				OpalData core = new OpalData(OpalData.typeOfMaster(master), List.of(), 60, Optional.of(Component.literal("Test core")));
				helper.assertTrue(registry.changeOpal(master, registry.entry(master, instance), Optional.of(core)), "socket the sword");
				helper.assertTrue(registry.changeOpal(master, sibling, Optional.of(core)), "socket the sibling");
				sword.set(VeldarComponents.OPAL, core);
				sword.setDamageValue(sword.getMaxDamage() - 2);
				player.setItemSlot(EquipmentSlot.MAINHAND, sword);
				sword.hurtAndBreak(1, player, EquipmentSlot.MAINHAND);
				helper.assertValueEqual(sword.getDamageValue(), sword.getMaxDamage() - 1, "the current use applies ordinary damage");
				helper.assertValueEqual(registry.entry(master, instance).opal(), Optional.of(core), "wear leaves the Opal intact");
				sword.hurtAndBreak(1, player, EquipmentSlot.MAINHAND);
				helper.assertTrue(player.getMainHandItem().isEmpty(), "the next use breaks the sword");
				helper.assertTrue(registry.entry(master, instance).opal().isEmpty(), "the broken sword's Opal is consumed");
				helper.assertValueEqual(registry.entry(master, other).opal(), Optional.of(core), "the sibling's Opal is untouched");
				helper.assertTrue(player.getInventory().getNonEquipmentItems().stream().allMatch(ItemStack::isEmpty),
					"no loose Opal was returned");
				helper.assertFalse(Recall.press(player), "recall cannot recreate a broken stack");
			} finally {
				registry.discardAdditional(master, other);
				player.setItemSlot(EquipmentSlot.MAINHAND, ItemStack.EMPTY);
			}
		}, "dry_wind");
		helper.succeed();
	}

	@GameTest
	public void lodestarUse(GameTestHelper helper) {
		ServerLevel level = helper.getLevel();
		ItemStack lodestar = master(helper, "lodestar");
		helper.assertValueEqual(lodestar.getUseAnimation(), ItemUseAnimation.TRIDENT, Component.literal("use animation"));
		FakePlayer player = TestUtil.fakePlayer(helper, GameType.SURVIVAL);
		helper.assertValueEqual(lodestar.getUseDuration(player), LodestarItem.USE_DURATION, Component.literal("use duration"));
		helper.assertValueEqual(LodestarItem.USE_DURATION, 72000, Component.literal("held like a bow"));
		helper.assertValueEqual(lodestar.getRarity(), Rarity.RARE, Component.literal("rarity"));
		helper.assertFalse(lodestar.has(DataComponents.ENCHANTABLE), "no enchantability");

		// Use starts holding; releasing changes nothing (the transfer comes as a hold-to-channel power later)
		player.setItemSlot(EquipmentSlot.MAINHAND, lodestar);
		ItemStack before = lodestar.copy();
		InteractionResult result = player.getMainHandItem().use(level, player, InteractionHand.MAIN_HAND);
		helper.assertValueEqual(result, InteractionResult.CONSUME, Component.literal("use result"));
		helper.assertTrue(player.isUsingItem() && player.getUseItem().is(VeldarItems.LODESTAR), "holding the lodestar");
		player.releaseUsingItem();
		helper.assertFalse(player.isUsingItem(), "released");
		TestUtil.assertSame(helper, before, player.getMainHandItem(), "lodestar after use");

		// The pointer: a lodestone tracker that is not tracked survives saves, sync and the vanilla validation
		GlobalPos hearth = GlobalPos.of(level.dimension(), helper.absolutePos(new BlockPos(1, 1, 20)));
		LodestoneTracker tracker = new LodestoneTracker(Optional.of(hearth), false);
		lodestar.set(DataComponents.LODESTONE_TRACKER, tracker);
		helper.assertValueEqual(TestUtil.roundTripNbt(helper, lodestar).get(DataComponents.LODESTONE_TRACKER), tracker,
			Component.literal("tracker after NBT"));
		helper.assertValueEqual(TestUtil.roundTripNet(helper, lodestar).get(DataComponents.LODESTONE_TRACKER), tracker,
			Component.literal("tracker after the stream"));
		helper.assertValueEqual(tracker.tick(level), tracker, Component.literal("untracked pointer kept with no lodestone there"));
		// Control: a tracked pointer with no lodestone at the target is cleared, which is why the Hearth writes tracked = false
		helper.assertTrue(new LodestoneTracker(Optional.of(hearth), true).tick(level).target().isEmpty(), "control: tracked pointer cleared");
		helper.succeed();
	}

	@GameTest
	public void hearthBlock(GameTestHelper helper) {
		ServerLevel level = helper.getLevel();
		BlockPos rel = new BlockPos(1, 1, 1);
		helper.setBlock(rel, VeldarBlocks.LAST_HEARTH);
		BlockPos pos = helper.absolutePos(rel);
		BlockState state = level.getBlockState(pos);
		helper.assertTrue(state.is(VeldarBlocks.LAST_HEARTH), "placed");
		helper.assertValueEqual(state.getPistonPushReaction(), PushReaction.IMMOVEABLE, Component.literal("push reaction"));
		helper.assertFalse(PistonBaseBlock.isPushable(state, level, pos, Direction.NORTH, true, Direction.NORTH), "a piston cannot move it");
		helper.assertTrue(PistonBaseBlock.isPushable(Blocks.STONE.defaultBlockState(), level, pos, Direction.NORTH, true, Direction.NORTH),
			"control: stone is pushable");
		helper.assertTrue(VeldarBlocks.LAST_HEARTH.getExplosionResistance() >= 3_600_000F, "explosion resistance");
		helper.assertValueEqual(state.getDestroySpeed(level, pos), 3.5F, Component.literal("hardness"));
		helper.assertFalse(state.requiresCorrectToolForDrops(), "drops even when broken by hand");
		helper.assertTrue(state.getSoundType() == VeldarSound.BASALT, "carved basalt sounds");
		helper.assertTrue(state.is(BlockTags.MINEABLE_WITH_PICKAXE), "mineable with a pickaxe");
		helper.assertTrue(state.is(BlockTags.WITHER_IMMUNE), "wither immune");
		helper.assertTrue(state.is(BlockTags.DRAGON_IMMUNE), "dragon immune");

		List<ItemStack> drops = Block.getDrops(state, level, pos, null);
		helper.assertValueEqual(drops.size(), 1, Component.literal("one drop"));
		helper.assertTrue(drops.getFirst().is(VeldarItems.LAST_HEARTH) && drops.getFirst().getCount() == 1, "the drop is one Hearth item: " + drops);

		helper.assertTrue(VeldarBlocks.LAST_HEARTH.asItem() == VeldarItems.LAST_HEARTH, "block maps to its item");
		ItemStack item = new ItemStack(VeldarItems.LAST_HEARTH);
		helper.assertValueEqual(item.getMaxStackSize(), 1, Component.literal("stack size"));
		helper.assertValueEqual(item.getRarity(), Rarity.RARE, Component.literal("rarity"));
		helper.assertValueEqual(item.getHoverName().getString(), "Последний Очаг", Component.literal("name"));
		helper.assertFalse(item.canBeHurtBy(level.damageSources().lava()), "the item survives lava");
		helper.assertFalse(item.canBeHurtBy(level.damageSources().explosion(null, null)), "the item survives explosions");
		helper.assertFalse(item.getItem().canFitInsideContainerItems(), "never inside a shulker box or bundle (the one Hearth per world)");
		ItemLore lore = item.get(DataComponents.LORE);
		helper.assertValueEqual(lore.lines().stream().map(Component::getString).toList(),
			List.of("Устанавливается как точка", "возврата для Путеводной Звезды."), Component.literal("description"));
		helper.setBlock(rel, Blocks.AIR);
		helper.succeed();
	}

	@GameTest
	public void creativeTabEntries(GameTestHelper helper) {
		CreativeModeTab tab = BuiltInRegistries.CREATIVE_MODE_TAB.getValueOrThrow(VeldarCreativeTab.KEY);
		helper.assertValueEqual(tab.getDisplayName().getString(), "Наследие Велдаров", Component.literal("tab title"));
		tab.buildContents(new CreativeModeTab.ItemDisplayParameters(helper.getLevel().enabledFeatures(), true, TestUtil.regs(helper)));
		List<ItemStack> items = List.copyOf(tab.getDisplayItems());
		var craftingItems = List.of(VeldarItems.MASTER_MOLD, VeldarItems.MASTER_BLANK, VeldarItems.VELADIUM_INGOT,
			VeldarItems.SWORD_HILT, VeldarItems.OPAL, VeldarItems.OPAL, VeldarItems.VELADIUM_BLOCK,
			VeldarItems.VELADIUM_HELMET, VeldarItems.VELADIUM_CHESTPLATE,
			VeldarItems.VELADIUM_LEGGINGS, VeldarItems.VELADIUM_BOOTS, VeldarItems.CRYSTAL_POWDER,
			VeldarItems.RISEN_ASH, VeldarItems.SENSITIVE_THREAD, VeldarItems.SHELL_FRAGMENT, VeldarItems.GUARD_BUCKLE,
			VeldarItems.ETHER_LENS, VeldarItems.SMOLDERING_WICK, VeldarItems.CHIME, VeldarItems.TEAR,
			VeldarItems.CUT_JACINTH, VeldarItems.CUT_SERPENTINE, VeldarItems.CUT_ROCK_CRYSTAL,
			VeldarItems.CUT_MORION, VeldarItems.CUT_AMBER, VeldarItems.OPAL_TONGS, VeldarItems.WARD,
			VeldarItems.ETHER_BELT, VeldarItems.ACCUMULATION_AMULET, VeldarItems.RENEWAL_AMULET,
			VeldarItems.CRYSTAL_CHARGER, VeldarItems.SMALL_FOUNDRY, VeldarItems.MAGICAL_WORKBENCH, VeldarItems.ETHER_INFUSION);
		int masterStart = 4;
		int imprintStart = masterStart + Masters.all().size();
		int crafting = imprintStart + Masters.all().size();
		int worldCrystals = crafting + craftingItems.size();
		int lamps = worldCrystals + 10;
		int flowers = lamps + Svetets.values().length;
		helper.assertValueEqual(items.size(), 76, Component.literal("creative tab item count"));
		helper.assertValueEqual(items.size(), flowers + 3, Component.literal("ritual blocks, masters, crafting items, crystals, lamps, flower and research tools"));
		helper.assertValueEqual(items.stream().filter(stack -> stack.is(VeldarItems.WARD)).count(), 1L, "the Ward appears once");
		helper.assertTrue(items.getFirst().is(VeldarItems.LAST_HEARTH), "the Hearth comes first");
		helper.assertTrue(items.get(1).is(VeldarItems.CRUCIBLE), "the crucible comes second");
		helper.assertTrue(items.get(2).is(VeldarItems.PEDESTAL), "the pedestal comes third");
		helper.assertTrue(items.get(3).is(VeldarItems.CRUCIBLE_STABILIZER), "the stabilizer follows the pedestal");
		for (int i = 0; i < Masters.all().size(); i++) {
			MasterDef def = Masters.all().get(i);
			ItemStack stack = items.get(masterStart + i);
			helper.assertTrue(stack.is(def.item()), def.path() + " is its own item");
			helper.assertFalse(stack.has(VeldarComponents.ARTIFACT), def.path() + " is blank");
			helper.assertFalse(stack.isEnchanted(), def.path() + " has no issue enchantments");
			ItemStack imprint = items.get(imprintStart + i);
			helper.assertValueEqual(MasterImprint.master(imprint).orElseThrow(), def, "imprint keeps the master ID");
			helper.assertTrue(tab.getSearchTabDisplayItems().stream().anyMatch(found -> ItemStack.matches(found, imprint)),
				"the typed imprint is available in search");
		}
		helper.assertValueEqual(items.subList(crafting, worldCrystals).stream().map(ItemStack::getItem).toList(),
			craftingItems, Component.literal("ordered crafting items after the masters"));
		helper.assertValueEqual(items.get(crafting).get(MasterImprint.MASTER), TestUtil.id("dry_wind"), "the mold is for Dry Wind");
		helper.assertValueEqual(items.get(crafting + 1).get(MasterImprint.MASTER), TestUtil.id("dry_wind"), "the blank is for Dry Wind");
		helper.assertValueEqual(OpalData.fromItem(items.get(crafting + 4)).charge(), 0, "ordinary Opal first");
		helper.assertValueEqual(OpalData.fromItem(items.get(crafting + 5)).charge(), OpalData.FULL, "charged Opal alongside it");
		helper.assertValueEqual(items.stream().filter(stack -> stack.is(VeldarItems.SWORD_HILT)).count(), 1L, "one hilt");
		ItemStack ingot = items.get(crafting + 2);
		helper.assertTrue(ingot.is(VeldarItems.VELADIUM_INGOT), "the veladium ingot follows the forge parts");
		helper.assertTrue(Artifacts.data(ingot) == null, "veladium is an ordinary item");
		ItemStack infusion = items.get(worldCrystals - 1);
		helper.assertTrue(infusion.is(VeldarItems.ETHER_INFUSION), "the infusion follows the crafting stations");
		helper.assertTrue(Artifacts.data(infusion) == null, "the infusion is an ordinary item");
		helper.assertTrue(asset("items/ether_infusion.json") && asset("models/item/ether_infusion.json")
			&& asset("textures/item/ether_infusion.png"), "the infusion has its complete visual resources");
		helper.assertValueEqual(items.subList(worldCrystals, lamps).stream()
			.map(stack -> BuiltInRegistries.ITEM.getKey(stack.getItem()).toString()).toList(),
			List.of("veldar:jacinth_druse", "veldar:jacinth_shard", "veldar:serpentine_druse", "veldar:serpentine_shard",
				"veldar:rock_crystal_druse", "veldar:rock_crystal_shard", "veldar:morion_druse", "veldar:morion_shard",
				"veldar:amber_druse", "veldar:amber_shard"), Component.literal("crystals follow the infusion in pairs"));
		helper.assertValueEqual(items.subList(lamps, flowers).stream().map(ItemStack::getItem).toList(),
			Arrays.stream(Svetets.values()).map(Svetets::item).toList(), Component.literal("Svettsy follow the world crystals"));
		helper.assertTrue(items.get(flowers).is(VeldarItems.CLEANSING_FLOWER), "the cleansing flower follows the lamps");
		helper.assertTrue(items.get(flowers + 1).is(Izbornik.BOOK), "the Izbornik follows the flower");
		helper.assertTrue(items.get(flowers + 2).is(Izbornik.TABLE_ITEM), "the research table follows the Izbornik");
		helper.assertTrue(asset("items/veladium_ingot.json") && asset("models/item/veladium_ingot.json")
			&& asset("textures/item/veladium_ingot.png"), "the ingot has its complete visual resources");
		helper.succeed();
	}

	// The table's memory definitions and Skript aliases
	@GameTest
	public void tableMemoryAndAliases(GameTestHelper helper) {
		for (int i = 0; i < EXPECTED.size(); i++) {
			Expected e = EXPECTED.get(i);
			MasterDef def = Masters.all().get(i);
			MemoryDef m = def.memory();
			helper.assertValueEqual(List.of(m.counter(), m.t1(), m.t2(), m.t3()), List.of(e.counter(), e.t1(), e.t2(), e.t3()),
				Component.literal(e.path() + ": memory"));
			helper.assertValueEqual(m.unitKey(), "veldar.master." + e.path() + ".memory.unit", Component.literal(e.path() + ": unit key"));
			ItemStack s = MasterItems.create(def, TestUtil.regs(helper), data(def));
			helper.assertValueEqual(MemoryRules.def(s), Optional.of(m), Component.literal(e.path() + ": a master uses its own memory"));
			s.set(VeldarComponents.MEMORY, ArtifactMemory.EMPTY.set(e.counter(), e.t2()));
			helper.assertValueEqual(MemoryRules.tier(s), 2, Component.literal(e.path() + ": tier at t2"));
			helper.assertValueEqual(def.maxStage(), 3, Component.literal(e.path() + ": max stage"));
			helper.assertTrue(def.aliases().contains(Masters.normalise(e.name())), e.path() + ": the Russian name is an alias");
		}
		Map<String, String> skriptKeys = new LinkedHashMap<>();
		skriptKeys.put("бьорнхель", "iron_heart");
		skriptKeys.put("гальмир", "night_hag");
		skriptKeys.put("стридар", "storm_petrel");
		skriptKeys.put("фьялм", "starfall");
		skriptKeys.put("валгрим", "dry_wind");
		skriptKeys.put("eirwar", "snake_tongue");
		skriptKeys.put("дюрнир", "great_serpent");
		skriptKeys.put("хродвар", "windfall");
		skriptKeys.put("гул", "earth_rumble");
		skriptKeys.put("тведир1", "lodestar");
		skriptKeys.forEach((alias, path) -> {
			List<String> owners = Masters.all().stream().filter(d -> d.aliases().contains(alias)).map(MasterDef::path).toList();
			helper.assertValueEqual(owners, List.of(path), Component.literal("alias " + alias));
		});
		List<String> legacy = Masters.all().stream().map(MasterDef::legacyId).toList();
		helper.assertValueEqual(legacy, List.of("bjornhel", "galmir", "stridar", "fjalm", "valgrim", "eirvar", "dyrnir", "hrodvar", "skarvel", "tvedir1"),
			Component.literal("legacy ids"));
		helper.assertValueEqual(Masters.normalise("Гул  Земли"), "гулземли", Component.literal("normalise"));
		helper.assertValueEqual(Masters.normalise("Путеводная_Звезда"), "путеводнаязвезда", Component.literal("normalise underscore"));
		helper.assertValueEqual(Masters.normalise("Ёж"), "еж", Component.literal("normalise yo"));
		helper.succeed();
	}

	private static ArtifactData data(MasterDef def) {
		return new ArtifactData(ArtifactSchema.CURRENT, UUID.randomUUID(), Optional.of(def.id()), 2, List.of(),
			Optional.of(new Grant(UUID.randomUUID(), "Аня")), List.of(), 1, VeldarSeason.CURRENT);
	}

	private static ItemStack master(GameTestHelper helper, String path) {
		MasterDef def = Masters.byId(Veldar.id(path)).orElseThrow();
		return MasterItems.create(def, TestUtil.regs(helper), data(def));
	}

	// The master item as a vanilla /give makes it: defaults only
	private static ItemStack blank(String path) {
		return new ItemStack(Masters.byId(Veldar.id(path)).orElseThrow().item());
	}

	private static Holder<Enchantment> enchantment(GameTestHelper helper, ResourceKey<Enchantment> key) {
		return TestUtil.regs(helper).lookupOrThrow(Registries.ENCHANTMENT).getOrThrow(key);
	}

	private static double sum(ItemAttributeModifiers modifiers, Holder<Attribute> attribute) {
		return modifiers.modifiers().stream().filter(e -> e.attribute().equals(attribute)).mapToDouble(e -> e.modifier().amount()).sum();
	}

	// Main-hand modifiers of the stack, the item's own plus the enchantment effects, as LivingEntity applies them on an equipment change
	private static double modifierSum(ItemStack stack, Holder<Attribute> attribute) {
		double[] total = {0};
		stack.forEachModifier(EquipmentSlot.MAINHAND, (a, modifier) -> {
			if (a.equals(attribute)) total[0] += modifier.amount();
		});
		return total[0];
	}

	private static int count(List<ItemStack> stacks, Item item) {
		return stacks.stream().filter(s -> s.is(item)).mapToInt(ItemStack::getCount).sum();
	}

	private static void assertNear(GameTestHelper helper, double expected, double actual, String what) {
		helper.assertTrue(Math.abs(expected - actual) < 1e-6, what + ": expected " + expected + ", got " + actual);
	}

	private static boolean asset(String path) {
		return FabricLoader.getInstance().getModContainer(Veldar.MOD_ID).orElseThrow().findPath("assets/veldar/" + path).isPresent();
	}

	private static Map<ResourceKey<Enchantment>, Integer> ench(Object... keyLevel) {
		Map<ResourceKey<Enchantment>, Integer> map = new LinkedHashMap<>();
		for (int i = 0; i < keyLevel.length; i += 2) {
			@SuppressWarnings("unchecked")
			ResourceKey<Enchantment> key = (ResourceKey<Enchantment>) keyLevel[i];
			map.put(key, (Integer) keyLevel[i + 1]);
		}
		return map;
	}
}
