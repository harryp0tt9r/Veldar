/*
 * Part of veldar-graves, a fork of Universal Graves 3.13.0+26.3 by Patbox (LGPL-3.0-only).
 * Veldar addition, 2026-10-26. See NOTICE and CHANGES.md.
 */
package eu.pb4.graves.grave;

/** Why a record left the registry. */
public enum GraveRemoval {
    /** The last stack was taken (by anyone) or restored. */
    EMPTIED,
    /** Broken by game rules (reserved for 0.3). */
    BROKEN,
    /** Removed by an admin. */
    ADMIN
}
