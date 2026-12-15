package dev.veldar.protect;

import org.jspecify.annotations.Nullable;

import net.minecraft.core.component.DataComponents;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.ItemContainerContents;

import net.fabricmc.fabric.api.event.lifecycle.v1.ServerEntityEvents;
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
	private static final int FAKE_ITEM_AGE = 5999;

	private Protection() {
	}

	/**
	 * Masters (issued, unissued or unknown id, also a master id on a vanilla item), every stack of a master item (a blank
	 * one from a vanilla /give has no veldar:artifact: protected, but no artifact and no powers) and the Hearth item.
	 */
	public static boolean isProtected(ItemStack stack) {
		return Artifacts.isMaster(stack) || isMasterItem(stack.getItem()) || stack.is(VeldarItems.LAST_HEARTH);
	}

	/**
	 * What a shulker box slot and the hopper hooks refuse: only the Hearth item (one per world).
	 * The masters may lie in a shulker box and pass hoppers since 0.2.14; bundles stay on isProtected.
	 */
	public static boolean containerRefused(ItemStack stack) {
		return stack.is(VeldarItems.LAST_HEARTH);
	}

	/**
	 * A stack (a shulker box item) whose container contents hold a protected stack, at any depth. Such a box keeps what
	 * it carries only if it never despawns and is rescued from the void like the master itself.
	 */
	public static boolean holdsProtected(ItemStack stack) {
		return carried(stack) != null;
	}

	// The first protected stack inside a container item (any depth), or null
	public static @Nullable ItemStack carried(ItemStack stack) {
		ItemContainerContents contents = stack.get(DataComponents.CONTAINER);
		if (contents == null) return null;
		return contents.nonEmptyItemCopyStream()
			.map(inner -> isProtected(inner) ? inner : carried(inner))
			.filter(found -> found != null)
			.findFirst().orElse(null);
	}

	/** A stack the loss protections (no despawn, no damage, void rescue) cover: protected itself or carrying one. */
	public static boolean needsKeeping(ItemStack stack) {
		return isProtected(stack) || holdsProtected(stack);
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
	 * Why an anvil or a grindstone gives no result (§9.2, §9.3): MODIFY when either input is protected, MERGE when an
	 * artifact is the second of two inputs and the merge would swallow it (vanilla builds the result from the first).
	 * Null when vanilla may go on: one input alone, or an artifact first, keeps its patch.
	 */
	public static ProtectionNotice.@Nullable Kind combineRefusal(ItemStack first, ItemStack second) {
		if (isProtected(first) || isProtected(second)) return ProtectionNotice.Kind.MODIFY;
		if (!first.isEmpty() && isArtifact(second)) return ProtectionNotice.Kind.MERGE;
		return null;
	}

	/**
	 * A dropped protected stack never despawns and takes no damage (P7, P10); fire, lava, cactus, explosions and
	 * lightning are kept off by the item's DAMAGE_RESISTANT already. Idempotent: ENTITY_LOAD fires for every new item
	 * entity and again for every one loaded with its chunk. False for any other stack, and for the copy a vanilla /give
	 * shows at the receiver's feet (makeFakeItem: never picked up, one tick to live), which must go as usual.
	 */
	public static boolean protect(ItemEntity item) {
		if (!needsKeeping(item.getItem()) || isFake(item)) return false;
		item.setUnlimitedLifetime();
		item.setPermanentlyInvulnerable(true);
		return true;
	}

	// ItemEntity.makeFakeItem sets the age to 5999 and the pickup delay to never; a real drop starts at age 0
	private static boolean isFake(ItemEntity item) {
		return item.getAge() == FAKE_ITEM_AGE && item.hasPickUpDelay();
	}

	/**
	 * Anvil books, /enchant, enchant_randomly and enchanting-table primary items go through ALLOW_ENCHANTING. The master
	 * items are in no enchantable tag, so vanilla refuses them already; this is the second gate, and the only one for a
	 * master id on a vanilla item. Framed player artifacts stay enchantable. Then the dropped stacks (0.1.12) and the
	 * mobs that carry one (A51).
	 */
	public static void init() {
		EnchantmentEvents.ALLOW_ENCHANTING.register((enchantment, target, context) ->
			isProtected(target) ? TriState.FALSE : TriState.DEFAULT);
		ServerEntityEvents.ENTITY_LOAD.register((entity, level) -> {
			if (entity instanceof ItemEntity item) protect(item);
		});
		MobCarriers.init();
	}
}
