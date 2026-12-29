package dev.veldar.accessory;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;

import net.minecraft.world.item.ItemStack;

record AccessoryEquipment(ItemStack belt, ItemStack amulet, int accumulation) {
	static final AccessoryEquipment EMPTY = new AccessoryEquipment(ItemStack.EMPTY, ItemStack.EMPTY, 0);
	static final Codec<AccessoryEquipment> CODEC = RecordCodecBuilder.create(instance -> instance.group(
		ItemStack.OPTIONAL_CODEC.optionalFieldOf("belt", ItemStack.EMPTY).forGetter(AccessoryEquipment::belt),
		ItemStack.OPTIONAL_CODEC.optionalFieldOf("amulet", ItemStack.EMPTY).forGetter(AccessoryEquipment::amulet),
		Codec.INT.optionalFieldOf("accumulation", 0).forGetter(AccessoryEquipment::accumulation)
	).apply(instance, AccessoryEquipment::new));

	AccessoryEquipment {
		belt = normalize(AccessorySlots.BELT_SLOT, belt);
		amulet = normalize(AccessorySlots.AMULET_SLOT, amulet);
		accumulation = amulet.is(Accessories.ACCUMULATION_AMULET)
			? Math.clamp(accumulation, 0, Accessories.MAX_ACCUMULATION_CENTI) : 0;
	}

	private static ItemStack normalize(int slot, ItemStack stack) {
		if (!Accessories.accepts(slot, stack)) return ItemStack.EMPTY;
		return stack.getCount() == 1 ? stack : stack.copyWithCount(1);
	}

	ItemStack stack(int slot) {
		return switch (slot) {
			case AccessorySlots.BELT_SLOT -> belt;
			case AccessorySlots.AMULET_SLOT -> amulet;
			default -> ItemStack.EMPTY;
		};
	}
}
