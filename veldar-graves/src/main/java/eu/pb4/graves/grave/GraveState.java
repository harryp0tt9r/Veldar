/*
 * Part of veldar-graves, a fork of Universal Graves 3.13.0+26.3 by Patbox (LGPL-3.0-only).
 * Veldar addition, 2026-10-26. See NOTICE and CHANGES.md.
 */
package eu.pb4.graves.grave;

/**
 * Life state of an obelisk. In 0.2 only FRESH and OPEN are reached (FRESH ends as OPEN for good); ROOTED and MEMORIAL
 * are stored from day one so the record format never changes (0.3.14).
 */
public enum GraveState {
    FRESH,
    OPEN,
    ROOTED,
    MEMORIAL;

    /** Lenient: for the display fields the client reads (an unknown name reads as FRESH). */
    public static GraveState byName(String name) {
        for (GraveState state : values()) {
            if (state.name().equals(name)) {
                return state;
            }
        }
        return FRESH;
    }

    /** Strict: for the stored record, where a name nobody knows means a format this code does not understand. */
    public static GraveState parse(String name) {
        for (GraveState state : values()) {
            if (state.name().equals(name)) {
                return state;
            }
        }
        throw new IllegalArgumentException("unknown obelisk state " + name);
    }
}
