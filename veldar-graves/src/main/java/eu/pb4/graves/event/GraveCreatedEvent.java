/*
 * Part of veldar-graves, a fork of Universal Graves 3.13.0+26.3 by Patbox (LGPL-3.0-only).
 * Veldar addition, 2026-10-26. See NOTICE and CHANGES.md.
 */
package eu.pb4.graves.event;

import eu.pb4.graves.grave.Grave;
import net.fabricmc.fabric.api.event.Event;
import net.fabricmc.fabric.api.event.EventFactory;

/** An obelisk was made (record, block and the player's emptied inventory are all in place). */
public interface GraveCreatedEvent {
    Event<GraveCreatedEvent> EVENT = EventFactory.createArrayBacked(GraveCreatedEvent.class,
            (listeners) -> (grave) -> {
                for (GraveCreatedEvent listener : listeners) {
                    listener.onCreated(grave);
                }
            });

    void onCreated(Grave grave);
}
