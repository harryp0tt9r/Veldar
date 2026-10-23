package dev.veldar.combat;

import net.minecraft.server.level.ServerPlayer;

/**
 * The combat clock (docs/MANA_CORE.md, «Места, сон, смерть»): ten seconds after a hit on a player. Step 0.2.3 wires it;
 * until then nobody is ever in combat. Read by the places' rate (the Hearth does not speed up Ether in combat) and by
 * the dispatcher's combat silence (a power with silent_in_combat).
 */
public final class CombatClock {
	private CombatClock() {
	}

	// 0.2.3: true while the player's combat clock runs
	public static boolean inCombat(ServerPlayer player) {
		return false;
	}
}
