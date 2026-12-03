/*
 * Part of veldar-graves, a fork of Universal Graves 3.13.0+26.3 by Patbox (LGPL-3.0-only).
 * Veldar addition, 2026-10-26. See NOTICE and CHANGES.md.
 */
package eu.pb4.graves.event;

import eu.pb4.graves.grave.Grave;
import eu.pb4.graves.grave.GraveState;
import net.fabricmc.fabric.api.event.Event;
import net.fabricmc.fabric.api.event.EventFactory;

/** The FRESH time of an obelisk ended; the outcome is OPEN or ROOTED (always OPEN in 0.2). */
public interface GraveFreshEndedEvent {
    Event<GraveFreshEndedEvent> EVENT = EventFactory.createArrayBacked(GraveFreshEndedEvent.class,
            (listeners) -> (grave, outcome) -> {
                for (GraveFreshEndedEvent listener : listeners) {
                    listener.onFreshEnded(grave, outcome);
                }
            });

    void onFreshEnded(Grave grave, GraveState outcome);
}
