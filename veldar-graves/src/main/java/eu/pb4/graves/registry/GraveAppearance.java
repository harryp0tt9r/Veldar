/*
 * Part of veldar-graves, a fork of Universal Graves 3.13.0+26.3 by Patbox (LGPL-3.0-only).
 * See NOTICE and CHANGES.md.
 */
package eu.pb4.graves.registry;

import java.util.List;

import net.minecraft.util.RandomSource;
import net.minecraft.util.StringRepresentable;

/** The old names stay readable in chunk palettes and command fixtures. */
public enum GraveAppearance implements StringRepresentable {
    BASE("base"),
    STONE("stone"),
    OVERGROWN("overgrown"),
    DRY("dry"),
    SWAMP("swamp"),
    BLOOD("blood"),
    DEEP("deep"),
    SPLIT("split"),
    ROOT_CAGE("root_cage"),
    SPLIT_CROWN("split_crown"),
    BOUNDARY("boundary"),
    FRAGMENTS("fragments"),
    WINDOW("window"),
    SLABS("slabs");

    public static final List<GraveAppearance> VOID_FORMS = List.of(ROOT_CAGE, SPLIT_CROWN, BOUNDARY, FRAGMENTS, WINDOW, SLABS);

    public static GraveAppearance random(RandomSource random) {
        return VOID_FORMS.get(random.nextInt(VOID_FORMS.size()));
    }

    public static GraveAppearance read(String id) {
        for (GraveAppearance value : values()) {
            if (value.id.equals(id)) return value;
        }
        return BASE;
    }

    private final String id;

    GraveAppearance(String id) {
        this.id = id;
    }

    @Override
    public String getSerializedName() {
        return this.id;
    }
}
