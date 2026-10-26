/*
 * Part of veldar-graves, a fork of Universal Graves 3.13.0+26.3 by Patbox (LGPL-3.0-only).
 * Modified by Veldar, 2026-10-26. See NOTICE and CHANGES.md.
 */
package eu.pb4.graves.other;

import eu.pb4.graves.GraveSettings;
import net.minecraft.server.level.ServerPlayer;

import java.util.function.ToIntFunction;

/**
 * The one function for the XP that goes into an obelisk (the vanilla death reward by default). The main mod replaces
 * it through GravesApi.setXpCalculation (later XP protections plug in there).
 */
public final class GravesXPCalculation {
    public static final ToIntFunction<ServerPlayer> VANILLA = (p) -> Math.max(0,
            Math.min(p.experienceLevel * GraveSettings.storage.xpPerLevel, GraveSettings.storage.xpCap));

    private static ToIntFunction<ServerPlayer> current = VANILLA;

    private GravesXPCalculation() {
    }

    public static int calc(ServerPlayer player) {
        return Math.max(0, current.applyAsInt(player));
    }

    public static void set(ToIntFunction<ServerPlayer> function) {
        current = function == null ? VANILLA : function;
    }
}
