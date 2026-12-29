package dev.veldar.accessory;

import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.gamerules.GameRules;

import net.fabricmc.fabric.api.attachment.v1.AttachmentRegistry;
import net.fabricmc.fabric.api.attachment.v1.AttachmentType;
import net.fabricmc.fabric.api.entity.event.v1.ServerPlayerEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;

import eu.pb4.graves.GravesApi;
import eu.pb4.graves.grave.GraveInventoryMask;

import dev.veldar.Veldar;
import dev.veldar.item.VeldarItems;
import dev.veldar.mana.ManaService;
import dev.veldar.net.ManaPayload;

public final class Accessories {
	public static final int BELT_CAPACITY_BONUS = 20;
	public static final int MAX_ACCUMULATION_CENTI = 2000;
	public static final Item BELT = VeldarItems.ETHER_BELT;
	public static final Item ACCUMULATION_AMULET = VeldarItems.ACCUMULATION_AMULET;
	public static final Item RENEWAL_AMULET = VeldarItems.RENEWAL_AMULET;
	private static final AttachmentType<AccessoryEquipment> EQUIPMENT = AttachmentRegistry.create(Veldar.id("accessories"),
		builder -> builder.persistent(AccessoryEquipment.CODEC));

	private Accessories() {
	}

	public static void init() {
		GravesApi.registerInventoryMask(Veldar.id("accessories"), new AccessoryGraveMask());
		ServerPlayerEvents.COPY_FROM.register((oldPlayer, player, alive) -> {
			if (alive || player.level().getGameRules().get(GameRules.KEEP_INVENTORY) || oldPlayer.isSpectator()) {
				AccessoryEquipment existing = equipment(oldPlayer);
				save(player, new AccessoryEquipment(existing.belt(), existing.amulet(), alive ? existing.accumulation() : 0));
			}
		});
	}

	public static void setInventoryExpanded(ServerPlayer player, boolean expanded) {
		boolean active = expanded && player.isAlive() && !player.isSpectator() && !player.hasInfiniteMaterials()
			&& player.containerMenu == player.inventoryMenu && ServerPlayNetworking.canSend(player, ManaPayload.TYPE);
		AccessoryInventory.of(player.inventoryMenu).veldar$setAccessoriesExpanded(active);
	}

	static boolean accepts(int slot, ItemStack stack) {
		return switch (slot) {
			case AccessorySlots.BELT_SLOT -> stack.is(BELT);
			case AccessorySlots.AMULET_SLOT -> stack.is(ACCUMULATION_AMULET) || stack.is(RENEWAL_AMULET);
			default -> false;
		};
	}

	public static boolean hasBelt(ServerPlayer player) {
		return equipment(player).belt().is(BELT);
	}

	public static boolean hasAccumulation(ServerPlayer player) {
		return equipment(player).amulet().is(ACCUMULATION_AMULET);
	}

	public static boolean hasRenewal(ServerPlayer player) {
		return equipment(player).amulet().is(RENEWAL_AMULET);
	}

	public static int accumulation(ServerPlayer player) {
		return equipment(player).accumulation();
	}

	public static void setAccumulation(ServerPlayer player, int centi) {
		AccessoryEquipment current = equipment(player);
		if (!current.amulet().is(ACCUMULATION_AMULET)) return;
		int charge = Math.clamp(centi, 0, MAX_ACCUMULATION_CENTI);
		if (current.accumulation() != charge) save(player, new AccessoryEquipment(current.belt(), current.amulet(), charge));
	}

	private static AccessoryEquipment equipment(ServerPlayer player) {
		return player.getAttachedOrElse(EQUIPMENT, AccessoryEquipment.EMPTY);
	}

	private static void save(ServerPlayer player, AccessoryEquipment equipment) {
		if (equipment.belt().isEmpty() && equipment.amulet().isEmpty()) player.removeAttached(EQUIPMENT);
		else player.setAttached(EQUIPMENT, equipment);
	}

	static ItemStack stack(ServerPlayer player, int slot) {
		return equipment(player).stack(slot).copy();
	}

	static void setStack(ServerPlayer player, int slot, ItemStack stack) {
		if (slot < 0 || slot >= AccessorySlots.EQUIPMENT_SLOTS || (!stack.isEmpty() && !accepts(slot, stack))) return;
		AccessoryEquipment current = equipment(player);
		// Even an identical amulet from the cursor is a different equipped item.
		if (current.stack(slot).isEmpty() && stack.isEmpty()) return;
		if (slot == AccessorySlots.BELT_SLOT) {
			save(player, new AccessoryEquipment(stack.copy(), current.amulet(), current.accumulation()));
		} else {
			save(player, new AccessoryEquipment(current.belt(), stack.copy(), 0));
			if (current.amulet().is(ACCUMULATION_AMULET)) ManaService.invalidateAccumulationRefunds(player);
		}
		if (player.isAlive()) ManaService.refresh(player);
	}

	/** After grave capture, drop any remaining accessories alongside ordinary death loot. */
	public static void afterDeath(ServerPlayer player) {
		AccessoryEquipment current = equipment(player);
		if (current.amulet().is(ACCUMULATION_AMULET)) {
			setAccumulation(player, 0);
			ManaService.invalidateAccumulationRefunds(player);
		}
		if (player.isSpectator() || player.level().getGameRules().get(GameRules.KEEP_INVENTORY)) return;
		save(player, AccessoryEquipment.EMPTY);
		if (!current.belt().isEmpty()) player.spawnAtLocation(player.level(), current.belt());
		if (!current.amulet().isEmpty()) player.spawnAtLocation(player.level(), current.amulet());
	}

	private static final class AccessoryGraveMask implements GraveInventoryMask {
		@Override
		public void addToGrave(ServerPlayer player, ItemConsumer consumer) {
			for (int slot = 0; slot < AccessorySlots.EQUIPMENT_SLOTS; slot++) {
				ItemStack stack = stack(player, slot);
				if (GravesApi.canAddItem(player, stack)) consumer.addItem(stack, slot);
			}
		}

		@Override
		public void clearCaptured(ServerPlayer player) {
			for (int slot = 0; slot < AccessorySlots.EQUIPMENT_SLOTS; slot++) {
				if (GravesApi.canAddItem(player, stack(player, slot))) setStack(player, slot, ItemStack.EMPTY);
			}
		}

		@Override
		public boolean moveToPlayerExactly(ServerPlayer player, ItemStack stack, int slot, Tag data) {
			if (stack.getCount() != 1 || !accepts(slot, stack) || !Accessories.stack(player, slot).isEmpty()) return false;
			setStack(player, slot, stack);
			stack.setCount(0);
			return true;
		}

		@Override
		public boolean moveToPlayerClosest(ServerPlayer player, ItemStack stack, int slot, Tag data) {
			return false; // Let the obelisk use its ordinary inventory fallback.
		}
	}
}
