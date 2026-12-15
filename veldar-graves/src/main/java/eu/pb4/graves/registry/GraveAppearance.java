/*
 * Part of veldar-graves, a fork of Universal Graves 3.13.0+26.3 by Patbox (LGPL-3.0-only).
 * See NOTICE and CHANGES.md.
 */
package eu.pb4.graves.registry;

import net.minecraft.util.StringRepresentable;

/** Cosmetic block-state value. Deaths and legacy block states use BASE. */
public enum GraveAppearance implements StringRepresentable {
    BASE("base"),
    STONE("stone"),
    OVERGROWN("overgrown"),
    DRY("dry"),
    SWAMP("swamp"),
    BLOOD("blood"),
    DEEP("deep"),
    SPLIT("split");

    private final String id;

    GraveAppearance(String id) {
        this.id = id;
    }

    @Override
    public String getSerializedName() {
        return this.id;
    }
}
