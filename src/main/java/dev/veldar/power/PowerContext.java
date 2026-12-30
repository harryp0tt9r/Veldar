package dev.veldar.power;

import org.jspecify.annotations.Nullable;

import net.minecraft.core.GlobalPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;

/**
 * One use of a power: who, with which stack in which slot, the power and the grant it came through, and the key that
 * fired it. The cooldown length is computed from this (CooldownService.duration). held (0.2.13) says the use came from
 * the held use key, not from a press of the key: a channel started that way ends when the key is let go.
 */
public record PowerContext(ServerPlayer player, ItemStack stack, PowerSlot slot, PowerDef power, PowerGrant grant, PowerKey key, boolean held,
		boolean alternate, @Nullable GlobalPos personalHearth) {
	public PowerContext(ServerPlayer player, ItemStack stack, PowerSlot slot, PowerDef power, PowerGrant grant, PowerKey key, boolean held) {
		this(player, stack, slot, power, grant, key, held, !held && player.isShiftKeyDown(), null);
	}

	// A use by a press of a key: every context before 0.2.13
	public PowerContext(ServerPlayer player, ItemStack stack, PowerSlot slot, PowerDef power, PowerGrant grant, PowerKey key) {
		this(player, stack, slot, power, grant, key, false);
	}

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
