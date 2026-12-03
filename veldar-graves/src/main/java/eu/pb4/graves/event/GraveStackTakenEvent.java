/*
 * Part of veldar-graves, a fork of Universal Graves 3.13.0+26.3 by Patbox (LGPL-3.0-only).
 * Veldar addition, 2026-10-26. See NOTICE and CHANGES.md.
 */
package eu.pb4.graves.event;

import eu.pb4.graves.grave.Grave;
import net.fabricmc.fabric.api.event.Event;
import net.fabricmc.fabric.api.event.EventFactory;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;

/**
 * A player took a stack (or part of one) out of an obelisk: by a click, a shift-click, a drop or the owner's restore. The
 * stack is a copy of what left, with its count. Fired after the click has been handled; the main mod logs each take.
 */
public interface GraveStackTakenEvent {
    Event<GraveStackTakenEvent> EVENT = EventFactory.createArrayBacked(GraveStackTakenEvent.class,
            (listeners) -> (grave, player, stack) -> {
                for (GraveStackTakenEvent listener : listeners) {
                    listener.onTaken(grave, player, stack);
                }
            });

    void onTaken(Grave grave, ServerPlayer player, ItemStack stack);
}
