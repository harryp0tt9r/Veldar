/*
 * Part of veldar-graves, a fork of Universal Graves 3.13.0+26.3 by Patbox (LGPL-3.0-only).
 * Veldar addition, 2026-10-26. See NOTICE and CHANGES.md.
 */
package eu.pb4.graves.event;

import eu.pb4.graves.grave.Grave;
import eu.pb4.graves.grave.GraveRemoval;
import net.fabricmc.fabric.api.event.Event;
import net.fabricmc.fabric.api.event.EventFactory;

/** A record left the registry (EMPTIED, BROKEN or ADMIN). The stacks are gone from the record by now. */
public interface GraveRemovedEvent {
    Event<GraveRemovedEvent> EVENT = EventFactory.createArrayBacked(GraveRemovedEvent.class,
            (listeners) -> (grave, reason) -> {
                for (GraveRemovedEvent listener : listeners) {
                    listener.onRemoved(grave, reason);
                }
            });

    void onRemoved(Grave grave, GraveRemoval reason);
}
