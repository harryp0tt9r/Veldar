package dev.veldar.mana;

import org.jspecify.annotations.Nullable;

import net.minecraft.server.level.ServerPlayer;

import dev.veldar.power.PowerGrant;

/**
 * Two seams for later steps, neutral by default: a multiplier of the price a key press pays (Подпитка and Огрех, 0.7;
 * Беглец) and a pause of the accrual (the cold, fatigue, an altar). Nothing in 0.2.2 sets either; a test may, and puts
 * the old one back. Server thread only.
 */
public final class ManaHooks {
	@FunctionalInterface
	public interface CostMultiplier {
		// 1.0 leaves the price alone
		double multiplier(ServerPlayer player, PowerGrant grant);
	}

	@FunctionalInterface
	public interface RegenPause {
		// True: the once-per-second accrual adds nothing this second
		boolean paused(ServerPlayer player);
	}

	private static volatile CostMultiplier costMultiplier = (player, grant) -> 1.0;
	private static volatile RegenPause regenPause = player -> false;

	private ManaHooks() {
	}

	public static double costMultiplier(ServerPlayer player, PowerGrant grant) {
		return costMultiplier.multiplier(player, grant);
	}

	public static boolean regenPaused(ServerPlayer player) {
		return regenPause.paused(player);
	}

	// Installs a multiplier (null: back to neutral) and returns the one that was there
	public static CostMultiplier setCostMultiplier(@Nullable CostMultiplier hook) {
		CostMultiplier before = costMultiplier;
		costMultiplier = hook != null ? hook : (player, grant) -> 1.0;
		return before;
	}

	public static RegenPause setRegenPause(@Nullable RegenPause hook) {
		RegenPause before = regenPause;
		regenPause = hook != null ? hook : player -> false;
		return before;
	}
}
