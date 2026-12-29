package dev.veldar.protect;

import java.util.function.Predicate;

import org.jspecify.annotations.Nullable;

import com.mojang.serialization.Codec;

import net.minecraft.core.component.DataComponents;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.ItemContainerContents;

import net.fabricmc.fabric.api.attachment.v1.AttachmentRegistry;
import net.fabricmc.fabric.api.attachment.v1.AttachmentType;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerEntityEvents;
import net.fabricmc.fabric.api.item.v1.EnchantmentEvents;
import net.fabricmc.fabric.api.util.TriState;

import dev.veldar.Veldar;
import dev.veldar.artifact.Artifacts;
import dev.veldar.item.LodestarItem;
import dev.veldar.item.MasterBowItem;
import dev.veldar.item.MasterItem;
import dev.veldar.item.VeldarItems;
import dev.veldar.master.MasterService;
import dev.veldar.mixin.ItemEntityAccessor;

/**
 * What the protections cover. Pure functions of the stack, identical on client and server (components are synced),
 * so client-predicted slot checks agree with the server. Player artifacts are otherwise ordinary items.
 */
public final class Protection {
	private static final int FAKE_ITEM_AGE = 5999;
	private static final int UNLIMITED_AGE = -32768;
	private static final AttachmentType<Boolean> ADMIN_DROP = AttachmentRegistry.create(
		Veldar.id("admin_obelisk_drop"), builder -> builder.persistent(Codec.BOOL));
	private static final AttachmentType<Boolean> GIVE_PREVIEW = AttachmentRegistry.create(
		Veldar.id("give_preview"), builder -> builder.persistent(Codec.BOOL));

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

	/** A container item with a protected stack at any depth, for crafting and other consumption checks. */
	public static boolean holdsProtected(ItemStack stack) {
		return carried(stack, Protection::isProtected) != null;
	}

	private static @Nullable ItemStack carried(ItemStack stack, Predicate<ItemStack> matches) {
		ItemContainerContents contents = stack.get(DataComponents.CONTAINER);
		if (contents == null) return null;
		return contents.nonEmptyItemCopyStream()
			.map(inner -> matches.test(inner) ? inner : carried(inner, matches))
			.filter(found -> found != null)
			.findFirst().orElse(null);
	}

	/** Directly or indirectly contains a stack protected from modification and consumption. */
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

	/** The unique Hearth retains world-loss protection, including when nested in a legacy container item. */
	public static @Nullable ItemStack carriedHearth(ItemStack stack) {
		return stack.is(VeldarItems.LAST_HEARTH) ? stack : carried(stack, inner -> inner.is(VeldarItems.LAST_HEARTH));
	}

	public static void protectAdminDrop(ItemEntity item) {
		item.setAttached(ADMIN_DROP, true);
		protect(item);
	}

	public static boolean protect(ItemEntity item) {
		if (isFake(item)) return false;
		if (item.hasAttached(ADMIN_DROP) || carriedHearth(item.getItem()) != null) {
			item.setUnlimitedLifetime();
			item.setPermanentlyInvulnerable(true);
			return true;
		}
		// 0.7.5 wrote both flags into the entity when it contained a master.
		if (item.getAge() == UNLIMITED_AGE && item.isPermanentlyInvulnerable() && needsKeeping(item.getItem())) {
			((ItemEntityAccessor) item).veldar$setAge(0);
			item.setPermanentlyInvulnerable(false);
		}
		return false;
	}

	public static void markGivePreview(ItemEntity item) {
		if (!item.level().isClientSide() && needsKeeping(item.getItem())) item.setAttached(GIVE_PREVIEW, true);
	}

	/** Despawn and the void remove the container and everything it holds. Damage lets vanilla drop its contents. */
	public static void recordLostDrop(ItemEntity item, boolean includeContents) {
		if (!(item.level() instanceof ServerLevel level)) return;
		// The vanilla /give animation can discard a display copy while the real item is in the inventory.
		if (item.hasAttached(GIVE_PREVIEW)) return;
		recordLostStack(level, item.getItem(), includeContents);
	}

	private static void recordLostStack(ServerLevel level, ItemStack stack, boolean includeContents) {
		MasterService.markLost(level.getServer(), stack);
		if (!includeContents) return;
		ItemContainerContents contents = stack.get(DataComponents.CONTAINER);
		if (contents != null) contents.nonEmptyItemCopyStream().forEach(inner -> recordLostStack(level, inner, true));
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
