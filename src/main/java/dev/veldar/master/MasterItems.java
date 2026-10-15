package dev.veldar.master;

import java.util.Optional;

import net.minecraft.core.HolderLookup;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.enchantment.Enchantment;
import net.minecraft.world.item.enchantment.ItemEnchantments;
import net.minecraft.world.item.equipment.EquipmentAsset;
import net.minecraft.world.item.equipment.Equippable;

import dev.veldar.artifact.ArtifactData;
import dev.veldar.artifact.ArtifactMemory;
import dev.veldar.item.VeldarComponents;

/**
 * Builds a master stack on its registered item. Name, rarity, unbreakable, immunity and the netherite numbers are the
 * item's defaults; the patch holds only the enchantments, the artifact components and a look that differs from the
 * item's own.
 */
public final class MasterItems {
	private MasterItems() {
	}

	public static ItemStack create(MasterDef d, HolderLookup.Provider regs, ArtifactData data) {
		ItemStack s = new ItemStack(d.item());
		fill(s, d, regs, data);
		return s;
	}

	/**
	 * Makes a stack of the master's item a master in place: the table's enchantments, the artifact data and the look.
	 * Memory already on the stack stays. create uses it on a new stack, adopt on a blank one from a vanilla /give.
	 */
	public static void fill(ItemStack s, MasterDef d, HolderLookup.Provider regs, ArtifactData data) {
		ItemEnchantments.Mutable e = new ItemEnchantments.Mutable(ItemEnchantments.EMPTY);
		HolderLookup.RegistryLookup<Enchantment> en = regs.lookupOrThrow(Registries.ENCHANTMENT);
		d.enchantments().forEach((k, lvl) -> e.set(en.getOrThrow(k), lvl));
		s.set(DataComponents.ENCHANTMENTS, e.toImmutable());
		s.set(VeldarComponents.ARTIFACT, data);
		// Present from the start, so every later memory write is a value change (no re-equip bob, no mining reset)
		if (!s.has(VeldarComponents.MEMORY)) s.set(VeldarComponents.MEMORY, ArtifactMemory.EMPTY);
		applyLook(s, d, data.stage());
	}

	/**
	 * Puts the stage's item model and equipment asset on the stack; true when something changed. Setting a component to
	 * the item's default drops it from the patch (PatchedDataComponentMap.set), so a stage look equal to the item's own
	 * restores the default instead of storing a copy. Copying the current Equippable keeps the equip sound and every
	 * flag; only the asset changes.
	 */
	public static boolean applyLook(ItemStack s, MasterDef d, int stage) {
		boolean changed = false;
		Identifier model = d.model(stage);
		if (!model.equals(s.get(DataComponents.ITEM_MODEL))) {
			s.set(DataComponents.ITEM_MODEL, model);
			changed = true;
		}
		Equippable b = s.get(DataComponents.EQUIPPABLE);
		Optional<ResourceKey<EquipmentAsset>> asset = d.asset(stage);
		if (b != null && asset.isPresent() && !asset.equals(b.assetId())) {
			s.set(DataComponents.EQUIPPABLE, new Equippable(b.slot(), b.equipSound(), asset, b.cameraOverlay(),
				b.allowedEntities(), b.dispensable(), b.swappable(), b.damageOnHurt(), b.equipOnInteract(),
				b.canBeSheared(), b.shearingSound()));
			changed = true;
		}
		return changed;
	}
}
