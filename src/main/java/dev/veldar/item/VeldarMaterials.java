package dev.veldar.item;

import java.util.Map;

import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.item.ToolMaterial;
import net.minecraft.world.item.equipment.ArmorMaterial;
import net.minecraft.world.item.equipment.ArmorType;
import net.minecraft.world.item.equipment.EquipmentAssets;

import dev.veldar.Veldar;

/**
 * The metal of the masters (internal; its in-game name comes later with the lore). The numbers are netherite's
 * (javap 26.3: ToolMaterial.NETHERITE and ArmorMaterials.NETHERITE); only the repair tag is our own, empty one.
 */
public final class VeldarMaterials {
	// incorrect_for_netherite_tool, durability 2031, speed 9, attack damage bonus 4, enchantment value 15
	public static final ToolMaterial MASTER_TOOL = new ToolMaterial(BlockTags.INCORRECT_FOR_NETHERITE_TOOL, 2031, 9.0F, 4.0F, 15,
		VeldarTags.REPAIRS_MASTER);

	// Netherite armor: durability 37, defense boots 3, leggings 6, chestplate 8, helmet 3, body 19
	private static final Map<ArmorType, Integer> ARMOR_DEFENSE = Map.of(ArmorType.BOOTS, 3, ArmorType.LEGGINGS, 6,
		ArmorType.CHESTPLATE, 8, ArmorType.HELMET, 3, ArmorType.BODY, 19);

	// Durability factor 24 is halfway between iron (15) and diamond (33).
	public static final ArmorMaterial VELADIUM_ARMOR = new ArmorMaterial(24,
		Map.of(ArmorType.HELMET, 2, ArmorType.CHESTPLATE, 7, ArmorType.LEGGINGS, 5, ArmorType.BOOTS, 2),
		10, SoundEvents.ARMOR_EQUIP_IRON, 1.0F, 0.0F, VeldarTags.REPAIRS_VELADIUM,
		ResourceKey.create(EquipmentAssets.ROOT_ID, Veldar.id("veladium")));

	private VeldarMaterials() {
	}

	/**
	 * The armor material of one master piece, differing from the others only in the equipment asset (veldar:<path>).
	 * One record per piece keeps Properties.humanoidArmor whole: it builds the Equippable (slot, netherite equip sound,
	 * asset) itself, with no hand-built override to keep in step with vanilla.
	 */
	public static ArmorMaterial masterArmor(Identifier asset) {
		return new ArmorMaterial(37, ARMOR_DEFENSE, 15, SoundEvents.ARMOR_EQUIP_NETHERITE, 3.0F, 0.1F, VeldarTags.REPAIRS_MASTER,
			ResourceKey.create(EquipmentAssets.ROOT_ID, asset));
	}
}
