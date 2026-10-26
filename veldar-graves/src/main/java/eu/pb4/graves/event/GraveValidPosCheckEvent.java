/*
 * Part of veldar-graves, a fork of Universal Graves 3.13.0+26.3 by Patbox (LGPL-3.0-only).
 * Modified by Veldar, 2026-10-26. See NOTICE and CHANGES.md.
 */
package eu.pb4.graves.event;

import net.fabricmc.fabric.api.event.Event;
import net.fabricmc.fabric.api.event.EventFactory;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;

/**
 * A veto on one candidate column (the lower cell) of the placement ladder. The ladder then tries the next column; the
 * forced placement at the end ignores it, so an obelisk is never refused.
 */
public interface GraveValidPosCheckEvent {
    Event<GraveValidPosCheckEvent> EVENT = EventFactory.createArrayBacked(GraveValidPosCheckEvent.class,
                (listeners) -> (world, pos) -> {
                    for (GraveValidPosCheckEvent listener : listeners) {
                        if (!listener.isValid(world, pos)) {
                            return false;
                        }
                    }
                    return true;
                });

    boolean isValid(ServerLevel world, BlockPos pos);
}
