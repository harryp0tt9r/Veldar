package dev.veldar.power;

import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;

/**
 * One use of a power: who, with which stack in which slot, the power and the grant it came through, and the key that
 * fired it. The cooldown length is computed from this (CooldownService.duration).
 */
public record PowerContext(ServerPlayer player, ItemStack stack, PowerSlot slot, PowerDef power, PowerGrant grant, PowerKey key) {
	// The stack's slot and the grant's own key; the grant must name a defined power
	public static PowerContext of(ServerPlayer player, ItemStack stack, PowerGrant grant) {
		PowerDef def = Powers.def(grant.power()).orElseThrow(() -> new IllegalArgumentException("undefined power " + grant.power()));
		return new PowerContext(player, stack, PowerSlot.of(stack), def, grant, grant.key());
	}

	// A loadout entry with the stack that is in its slot now
	public static PowerContext of(ServerPlayer player, LoadoutEntry entry) {
		return new PowerContext(player, player.getItemBySlot(entry.slot().equipmentSlot()), entry.slot(), entry.power(), entry.grant(),
			entry.grant().key());
	}
}
