/*
 * Part of veldar-graves, a fork of Universal Graves 3.13.0+26.3 by Patbox (LGPL-3.0-only).
 * Veldar addition, 2026-10-26. See NOTICE and CHANGES.md.
 */
package eu.pb4.graves.event;

import eu.pb4.graves.grave.Grave;
import net.fabricmc.fabric.api.event.Event;
import net.fabricmc.fabric.api.event.EventFactory;
import net.minecraft.world.item.ItemStack;

/**
 * The capture hook: every stack put into an obelisk (creation, the menu second pass, the respawn sweep) is reported
 * with its record (id, dimension and position through Grave.getLocation). The module never reads the main mod's
 * registries: the listener decides what the stack is (Призыв 0.3.15 looks for master items here).
 */
public interface GraveStackCapturedEvent {
    Event<GraveStackCapturedEvent> EVENT = EventFactory.createArrayBacked(GraveStackCapturedEvent.class,
            (listeners) -> (grave, stack) -> {
                for (GraveStackCapturedEvent listener : listeners) {
                    listener.onCaptured(grave, stack);
                }
            });

    void onCaptured(Grave grave, ItemStack stack);
}
