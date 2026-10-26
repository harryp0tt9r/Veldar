/*
 * Part of veldar-graves, a fork of Universal Graves 3.13.0+26.3 by Patbox (LGPL-3.0-only).
 * Veldar addition, 2026-10-26: replaces the upstream config system. See NOTICE and CHANGES.md.
 */
package eu.pb4.graves;

/**
 * The module's settings. Plain fields with defaults; the main mod may overwrite them at start-up (the field paths
 * keep the upstream names: placement, storage, interactions). Read on the server thread only.
 */
public final class GraveSettings {
    public static final Placement placement = new Placement();
    public static final Storage storage = new Storage();
    public static final Interactions interactions = new Interactions();
    public static final Obelisk obelisk = new Obelisk();

    private GraveSettings() {
    }

    public static final class Placement {
        /** Search radius for a free column when the death cell is blocked. */
        public int maxPlacementDistance = 8;
        /** Second, wider search before the last ground and the forced placement. */
        public int widenedPlacementDistance = 16;
        /** Clamp the death position into the world border. */
        public boolean moveInsideBorder = true;
    }

    public static final class Storage {
        /** XP that goes in: min(level * xpPerLevel, xpCap) points (the vanilla death reward). */
        public int xpPerLevel = 7;
        public int xpCap = 100;
    }

    public static final class Interactions {
        /** The view closes when its viewer is farther than this many blocks from the obelisk. */
        public double viewDistance = 8;
    }

    public static final class Obelisk {
        /** Game ticks an obelisk stays FRESH (downtime is not counted: it is the world's game time). */
        public long freshTicks = 36000;
        /** Block light of a live obelisk. */
        public int lightLevel = 3;
    }
}
