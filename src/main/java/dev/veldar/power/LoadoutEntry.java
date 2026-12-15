package dev.veldar.power;

import java.util.UUID;

import dev.veldar.access.AccessResult;

/**
 * One grant of a stack worn or held in its slot, as the loadout saw it: the instance it came from, access and stage at
 * the build, and whether it sounds (access GRANTED and stage >= the grant's minimum). Invalid masters and strangers give entries
 * that never sound.
 */
public record LoadoutEntry(PowerSlot slot, UUID instance, PowerGrant grant, PowerDef power, AccessResult access, int stage,
		boolean sounding) {
	public PowerKey key() {
		return grant.key();
	}

	public int priority() {
		return grant.priority();
	}
}
