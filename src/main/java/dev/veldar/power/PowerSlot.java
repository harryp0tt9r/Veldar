package dev.veldar.power;

import com.mojang.serialization.Codec;

import net.minecraft.core.component.DataComponents;
import net.minecraft.util.StringRepresentable;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.equipment.Equippable;

/**
 * Where a stack's grants work: its armor slot for humanoid armor, the main hand for everything else. A grant works only
 * while its stack is in that slot, so an armor piece held in the hand grants nothing.
 */
public enum PowerSlot implements StringRepresentable {
	MAINHAND("mainhand", EquipmentSlot.MAINHAND),
	HEAD("head", EquipmentSlot.HEAD),
	CHEST("chest", EquipmentSlot.CHEST),
	LEGS("legs", EquipmentSlot.LEGS),
	FEET("feet", EquipmentSlot.FEET);

	public static final Codec<PowerSlot> CODEC = StringRepresentable.fromEnum(PowerSlot::values);

	private final String name;
	private final EquipmentSlot equipmentSlot;

	PowerSlot(String name, EquipmentSlot equipmentSlot) {
		this.name = name;
		this.equipmentSlot = equipmentSlot;
	}

	// The slot of the stack's EQUIPPABLE when it is humanoid armor, otherwise the main hand
	public static PowerSlot of(ItemStack stack) {
		Equippable equippable = stack.get(DataComponents.EQUIPPABLE);
		if (equippable == null || equippable.slot().getType() != EquipmentSlot.Type.HUMANOID_ARMOR) return MAINHAND;
		return switch (equippable.slot()) {
			case HEAD -> HEAD;
			case CHEST -> CHEST;
			case LEGS -> LEGS;
			case FEET -> FEET;
			default -> MAINHAND;
		};
	}

	public EquipmentSlot equipmentSlot() {
		return equipmentSlot;
	}

	public boolean isArmor() {
		return this != MAINHAND;
	}

	@Override
	public String getSerializedName() {
		return name;
	}
}
