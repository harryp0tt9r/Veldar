package dev.veldar.protect;

import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;

import net.fabricmc.fabric.api.item.v1.EnchantmentEvents;
import net.fabricmc.fabric.api.util.TriState;

import dev.veldar.artifact.Artifacts;
import dev.veldar.item.LodestarItem;
import dev.veldar.item.MasterBowItem;
import dev.veldar.item.MasterItem;
import dev.veldar.item.VeldarItems;

/**
 * What the protections cover. Pure functions of the stack, identical on client and server (components are synced),
 * so client-predicted slot checks agree with the server. Player artifacts are otherwise ordinary items.
 */
public final class Protection {
	private Protection() {
	}

	/**
	 * Masters (genuine, twin or unknown id, also a master id on a vanilla item), every stack of a master item (a blank
	 * one from a vanilla /give has no veldar:artifact: protected, but no artifact and no powers) and the Hearth item.
	 */
	public static boolean isProtected(ItemStack stack) {
		return Artifacts.isMaster(stack) || isMasterItem(stack.getItem()) || stack.is(VeldarItems.LAST_HEARTH);
	}

	// The three classes of the registered masters
	public static boolean isMasterItem(Item item) {
		return item instanceof MasterItem || item instanceof MasterBowItem || item instanceof LodestarItem;
	}

	// Any artifact instance: only the integrity rule (no vanilla merge swallows an instance) reads this
	public static boolean isArtifact(ItemStack stack) {
		return Artifacts.isArtifact(stack);
	}

	/**
	 * Anvil books, /enchant, enchant_randomly and enchanting-table primary items go through ALLOW_ENCHANTING. The master
	 * items are in no enchantable tag, so vanilla refuses them already; this is the second gate, and the only one for a
	 * master id on a vanilla item. Framed player artifacts stay enchantable.
	 */
	public static void init() {
		EnchantmentEvents.ALLOW_ENCHANTING.register((enchantment, target, context) ->
			isProtected(target) ? TriState.FALSE : TriState.DEFAULT);
	}
}
