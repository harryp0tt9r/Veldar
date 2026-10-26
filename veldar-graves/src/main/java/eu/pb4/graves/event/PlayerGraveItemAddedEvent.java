/*
 * Part of veldar-graves, a fork of Universal Graves 3.13.0+26.3 by Patbox (LGPL-3.0-only).
 * Modified by Veldar, 2026-10-26. See NOTICE and CHANGES.md.
 */
package eu.pb4.graves.event;

import net.fabricmc.fabric.api.event.Event;
import net.fabricmc.fabric.api.event.EventFactory;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.item.ItemStack;

/**
 * This is invoked before a stack is added to an obelisk. FAIL leaves the stack to vanilla (it stays on the player).
 */
public interface PlayerGraveItemAddedEvent {
    Event<PlayerGraveItemAddedEvent> EVENT = EventFactory.createArrayBacked(PlayerGraveItemAddedEvent.class,
                (listeners) -> (player, item) -> {
                    for (PlayerGraveItemAddedEvent listener : listeners) {
                        InteractionResult result = listener.canAddItem(player, item);

                        if (result != InteractionResult.PASS) {
                            return result;
                        }
                    }
                    return InteractionResult.PASS;
                });

    InteractionResult canAddItem(ServerPlayer player, ItemStack item);
}
