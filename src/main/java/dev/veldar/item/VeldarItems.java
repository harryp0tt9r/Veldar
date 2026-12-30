package dev.veldar.item;

import java.util.function.Function;

import net.minecraft.core.Registry;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Rarity;
import net.minecraft.world.item.component.DamageResistant;
import net.minecraft.world.item.equipment.ArmorType;
import net.minecraft.world.level.block.Block;

import dev.veldar.Veldar;
import dev.veldar.artifact.OpalData;

/**
 * The registered items: the 10 masters (Skript order) and the block item of Последний Очаг. A master is an own item of
 * the masters' metal with netherite numbers; what makes one an artifact instance is the veldar:artifact component put on
 * by MasterItems.create. Player artifacts stay instances on vanilla items. Fabric's BlockItemTracker maps the Hearth
 * block to its item on registration.
 */
public final class VeldarItems {
	public static final Item IRON_HEART = armor("iron_heart", ArmorType.CHESTPLATE);
	public static final Item NIGHT_HAG = armor("night_hag", ArmorType.HELMET);
	public static final Item STORM_PETREL = armor("storm_petrel", ArmorType.LEGGINGS);
	public static final Item STARFALL = armor("starfall", ArmorType.BOOTS);
	// Tool numbers as Items.NETHERITE_* (javap 26.3): sword 3/-2.4, pickaxe 1/-2.8, axe 5/-3, shovel 1.5/-3. Vanilla tags in
	// data/minecraft/tags/item give back tag-gated behaviour: swords (Суховей sweeps), axes (Бурелом scrapes copper golems),
	// cluster_max_harvestables (Полоз), douses_campfires (Гул Земли). Swords and axes also feed the enchantable tags, so for
	// those two only Protection's ALLOW_ENCHANTING listener closes enchanting
	public static final Item DRY_WIND = register("dry_wind", MasterItem::new, master().sword(VeldarMaterials.MASTER_TOOL, 3.0F, -2.4F));
	// Items.BOW without cookingFuel: the master bow never burns in a furnace
	public static final Item SNAKE_TONGUE = register("snake_tongue", MasterBowItem::new, master().durability(384).enchantable(1));
	public static final Item GREAT_SERPENT = register("great_serpent", MasterItem::new,
		master().pickaxe(VeldarMaterials.MASTER_TOOL, 1.0F, -2.8F));
	public static final Item WINDFALL = register("windfall", MasterItem::new, master().axe(VeldarMaterials.MASTER_TOOL, 5.0F, -3.0F));
	public static final Item EARTH_RUMBLE = register("earth_rumble", MasterItem::new,
		master().shovel(VeldarMaterials.MASTER_TOOL, 1.5F, -3.0F));
	// The only master without enchantments: an enchanted COMMON item renders aqua by itself, the lodestar needs RARE
	public static final Item LODESTAR = register("lodestar", LodestarItem::new, master().rarity(Rarity.RARE));

	public static final Item VELADIUM_INGOT = register("veladium_ingot", Item::new, new Item.Properties());
	public static final Item MASTER_MOLD = register("master_mold", MasterForgePart::new, new Item.Properties().stacksTo(1));
	public static final Item MASTER_BLANK = register("master_blank", MasterForgePart::new, new Item.Properties());
	public static final Item SWORD_HILT = register("sword_hilt", Item::new, new Item.Properties());
	public static final Item VELADIUM_HELMET = veladiumArmor("veladium_helmet", ArmorType.HELMET);
	public static final Item VELADIUM_CHESTPLATE = veladiumArmor("veladium_chestplate", ArmorType.CHESTPLATE);
	public static final Item VELADIUM_LEGGINGS = veladiumArmor("veladium_leggings", ArmorType.LEGGINGS);
	public static final Item VELADIUM_BOOTS = veladiumArmor("veladium_boots", ArmorType.BOOTS);
	public static final Item WIDE_DIG_UPGRADE = register("wide_dig_upgrade", Item::new, new Item.Properties());
	public static final Item ETHER_INFUSION = register("ether_infusion", EtherConsumableItem::infusion, new Item.Properties());

	public static final ResourceKey<Item> LAST_HEARTH_KEY = ResourceKey.create(Registries.ITEM, Veldar.id("last_hearth"));

	public static final Item LAST_HEARTH = Registry.register(BuiltInRegistries.ITEM, LAST_HEARTH_KEY,
		new HearthBlockItem(VeldarBlocks.LAST_HEARTH, new Item.Properties().setId(LAST_HEARTH_KEY).useBlockDescriptionPrefix()
			.stacksTo(1).rarity(Rarity.RARE).component(DataComponents.LORE, HearthBlockItem.lore())
			// Tags are bound late, so the damage resistance is a delayed component
			.delayedComponent(DataComponents.DAMAGE_RESISTANT, regs -> new DamageResistant(regs.getOrThrow(VeldarTags.ARTIFACT_IMMUNE)))));

	public static final ResourceKey<Item> CRUCIBLE_KEY = ResourceKey.create(Registries.ITEM, Veldar.id("crucible"));
	public static final ResourceKey<Item> PEDESTAL_KEY = ResourceKey.create(Registries.ITEM, Veldar.id("pedestal"));
	public static final Item CRUCIBLE = Registry.register(BuiltInRegistries.ITEM, CRUCIBLE_KEY,
		new net.minecraft.world.item.BlockItem(VeldarBlocks.CRUCIBLE, new Item.Properties().setId(CRUCIBLE_KEY).useBlockDescriptionPrefix()));
	public static final Item PEDESTAL = Registry.register(BuiltInRegistries.ITEM, PEDESTAL_KEY,
		new net.minecraft.world.item.BlockItem(VeldarBlocks.PEDESTAL, new Item.Properties().setId(PEDESTAL_KEY).useBlockDescriptionPrefix()));

	public static final Item CRUCIBLE_STABILIZER = blockItem("crucible_stabilizer", VeldarBlocks.CRUCIBLE_STABILIZER);

	public static final Item RISEN_ASH = register("risen_ash", Item::new, new Item.Properties());
	public static final Item SENSITIVE_THREAD = register("sensitive_thread", Item::new, new Item.Properties());
	public static final Item SHELL_FRAGMENT = register("shell_fragment", Item::new, new Item.Properties());
	public static final Item GUARD_BUCKLE = register("guard_buckle", Item::new, new Item.Properties());
	public static final Item ETHER_LENS = register("ether_lens", Item::new, new Item.Properties());
	public static final Item SMOLDERING_WICK = register("smoldering_wick", Item::new, new Item.Properties());
	public static final Item CHIME = register("chime", Item::new, new Item.Properties());
	public static final Item TEAR = register("tear", Item::new, new Item.Properties());
	public static final Item CRYSTAL_POWDER = register("crystal_powder", Item::new, new Item.Properties());
	public static final Item VELADIUM_BLOCK = blockItem("veladium_block", VeldarBlocks.VELADIUM_BLOCK);
	public static final Item SMALL_FOUNDRY = blockItem("small_foundry", VeldarBlocks.SMALL_FOUNDRY);
	public static final Item MAGICAL_WORKBENCH = blockItem("magical_workbench", VeldarBlocks.MAGICAL_WORKBENCH);

	public static final Item OPAL = register("opal", OpalItem::new,
		new Item.Properties().stacksTo(16).component(VeldarComponents.OPAL, OpalData.CLEAN));
	public static final Item SPOILED_OPAL = register("spoiled_opal", Item::new, new Item.Properties().stacksTo(1));
	public static final Item OPAL_TONGS = register("opal_tongs", Item::new, new Item.Properties().durability(32));

	public static final Item CUT_JACINTH = cutCrystal("cut_jacinth");
	public static final Item CUT_SERPENTINE = cutCrystal("cut_serpentine");
	public static final Item CUT_ROCK_CRYSTAL = cutCrystal("cut_rock_crystal");
	public static final Item CUT_MORION = cutCrystal("cut_morion");
	public static final Item CUT_AMBER = cutCrystal("cut_amber");
	public static final Item WARD = blockItem("ward", VeldarBlocks.WARD);

	public static final Item ETHER_BELT = register("ether_belt", Item::new, new Item.Properties().stacksTo(1));
	public static final Item ACCUMULATION_AMULET = register("accumulation_amulet", Item::new, new Item.Properties().stacksTo(1));
	public static final Item RENEWAL_AMULET = register("renewal_amulet", Item::new, new Item.Properties().stacksTo(1));
	public static final Item CRYSTAL_CHARGER = blockItem("crystal_charger", VeldarBlocks.CRYSTAL_CHARGER);

	private static Item cutCrystal(String path) {
		return register(path, CutCrystalItem::new, new Item.Properties());
	}

	private static Item blockItem(String path, Block block) {
		return register(path, properties -> new BlockItem(block, properties), new Item.Properties().useBlockDescriptionPrefix());
	}

	public static final Item CLEANSING_FLOWER = register("cleansing_flower",
		properties -> new net.minecraft.world.item.BlockItem(VeldarBlocks.CLEANSING_FLOWER, properties.useBlockDescriptionPrefix()),
		new Item.Properties());

	private VeldarItems() {
	}

	// Loads the class, registering the items
	public static void init() {
		Svetets.init();
	}

	/** The four craftable pieces, also used to recognise the output when recording its smith. */
	public static boolean isVeladiumArmor(ItemStack stack) {
		return stack.is(VELADIUM_HELMET) || stack.is(VELADIUM_CHESTPLATE)
			|| stack.is(VELADIUM_LEGGINGS) || stack.is(VELADIUM_BOOTS);
	}

	private static Item.Properties master() {
		return new Item.Properties().stacksTo(1);
	}

	private static Item armor(String path, ArmorType type) {
		return register(path, MasterItem::new, master().humanoidArmor(VeldarMaterials.masterArmor(Veldar.id(path)), type));
	}

	private static Item veladiumArmor(String path, ArmorType type) {
		return register(path, Item::new, new Item.Properties().humanoidArmor(VeldarMaterials.VELADIUM_ARMOR, type));
	}

	private static Item register(String path, Function<Item.Properties, Item> factory, Item.Properties properties) {
		ResourceKey<Item> key = ResourceKey.create(Registries.ITEM, Veldar.id(path));
		return Registry.register(BuiltInRegistries.ITEM, key, factory.apply(properties.setId(key)));
	}
}
