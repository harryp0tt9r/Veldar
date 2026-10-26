/*
 * Part of veldar-graves, a fork of Universal Graves 3.13.0+26.3 by Patbox (LGPL-3.0-only).
 * Modified by Veldar, 2026-10-26. See NOTICE and CHANGES.md.
 */
package eu.pb4.graves.event;

import net.fabricmc.fabric.api.event.Event;
import net.fabricmc.fabric.api.event.EventFactory;
import net.minecraft.server.level.ServerPlayer;

/**
 * Called before an obelisk is made to check that it is allowed. A veto leaves the death to vanilla (the stacks drop),
 * so only the main mod's explicit exceptions (and the tests' per-player opt-out) may use it.
 */
public interface PlayerGraveCreationEvent {
    Event<PlayerGraveCreationEvent> EVENT = EventFactory.createArrayBacked(PlayerGraveCreationEvent.class,
                (listeners) -> (player) -> {
                    CreationResult result = CreationResult.ALLOW;
                    for (PlayerGraveCreationEvent listener : listeners) {
                         result = listener.shouldCreate(player);
                         if (!result.allow) {
                             return result;
                         }
                    }
                    return result;
                });

    CreationResult shouldCreate(ServerPlayer player);

    enum CreationResult {
        ALLOW(true),
        BLOCK(false),
        BLOCK_SILENT(false);

        private final boolean allow;

        CreationResult(boolean allow) {
            this.allow = allow;
        }

        public boolean canCreate() {
            return this.allow;
        }
    }
}
