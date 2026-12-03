package dev.veldar.artifact;

import java.util.Optional;

import net.minecraft.core.Holder;
import net.minecraft.core.component.DataComponentGetter;
import net.minecraft.core.component.DataComponents;
import net.minecraft.tags.ItemTags;
import net.minecraft.util.StringRepresentable;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.equipment.Equippable;

import dev.veldar.master.MasterDef;
import dev.veldar.master.Masters;

// What kind of thing an item is. Groups only classify (memory defaults, crystal passives); frameability is in the tags.
public enum ArtifactGroup implements StringRepresentable {
	WEAPON("weapon"),
	TOOL("tool"),
	ARMOR("armor"),
	SPECIAL("special");

	private final String name;

	ArtifactGroup(String name) {
		this.name = name;
	}

	@Override
	public String getSerializedName() {
		return name;
	}

	public static Optional<ArtifactGroup> of(ItemStack stack) {
		if (stack.isEmpty()) return Optional.empty();
		return of(stack.typeHolder(), stack);
	}

	public static Optional<ArtifactGroup> of(Holder<Item> item, DataComponentGetter components) {
		Item value = item.value();
		// The masters' own items are in none of the vanilla tags below: their group comes from the table
		Optional<MasterDef> master = Masters.byItem(value);
		if (master.isPresent()) return Optional.of(master.get().group());
		Equippable equippable = components.get(DataComponents.EQUIPPABLE);
		if (equippable != null && equippable.slot().getType() == EquipmentSlot.Type.HUMANOID_ARMOR) return Optional.of(ARMOR);
		if (item.is(ItemTags.SWORDS) || item.is(ItemTags.SPEARS)
				|| value == Items.BOW || value == Items.CROSSBOW || value == Items.TRIDENT || value == Items.MACE) {
			return Optional.of(WEAPON);
		}
		if (item.is(ItemTags.PICKAXES) || item.is(ItemTags.AXES) || item.is(ItemTags.SHOVELS) || item.is(ItemTags.HOES)) {
			return Optional.of(TOOL);
		}
		if (value == Items.SPYGLASS) return Optional.of(SPECIAL);
		return Optional.empty();
	}
}
