package dev.veldar.rite.crucible;

import java.util.function.ToIntFunction;

import net.minecraft.server.level.ServerPlayer;

import dev.veldar.mana.ManaRules;

public final class CrucibleRiteRules {
	private static volatile ToIntFunction<ServerPlayer> reserve = ManaRules::reserve;

	private CrucibleRiteRules() {
	}

	static int reserve(ServerPlayer player) {
		return reserve.applyAsInt(player);
	}

	public static void bindReserveForTest(ToIntFunction<ServerPlayer> rule) {
		reserve = rule;
	}

	public static void resetReserveForTest() {
		reserve = ManaRules::reserve;
	}
}
