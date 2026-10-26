/*
 * Part of veldar-graves, a fork of Universal Graves 3.13.0+26.3 by Patbox (LGPL-3.0-only).
 * Veldar addition, 2026-10-26. See NOTICE and CHANGES.md.
 */
package eu.pb4.graves.event;

import eu.pb4.graves.grave.Grave;
import net.fabricmc.fabric.api.event.Event;
import net.fabricmc.fabric.api.event.EventFactory;
import net.minecraft.server.level.ServerLevel;

/** Once a second for every obelisk whose chunk is loaded (OBELISK_TICK). */
public interface GraveTickEvent {
    Event<GraveTickEvent> EVENT = EventFactory.createArrayBacked(GraveTickEvent.class,
            (listeners) -> (grave, level) -> {
                for (GraveTickEvent listener : listeners) {
                    listener.onTick(grave, level);
                }
            });

    void onTick(Grave grave, ServerLevel level);
}
