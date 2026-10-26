/*
 * Part of veldar-graves, a fork of Universal Graves 3.13.0+26.3 by Patbox (LGPL-3.0-only).
 * Modified by Veldar, 2026-10-26. See NOTICE and CHANGES.md.
 */
package eu.pb4.graves.other;

/** What the module remembers on a player: the obelisk of his last death. */
public interface PlayerAdditions {
    long graves$lastGrave();

    void graves$setLastGrave(long graveId);
}
