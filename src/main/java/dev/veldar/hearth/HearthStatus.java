package dev.veldar.hearth;

import net.minecraft.core.GlobalPos;

/**
 * Where the one lit Последний Очаг stands (§10). None: no point is kept. Valid: the point's level exists and the block
 * there is the Hearth. Missing: a point is kept, but its block or its level is gone (/setblock, /fill, a removed
 * dimension). No sweep looks for a Missing point (FT §3.3): whoever asks finds it.
 */
public sealed interface HearthStatus {
	HearthStatus NONE = new None();

	record None() implements HearthStatus {
	}

	record Valid(GlobalPos point) implements HearthStatus {
	}

	record Missing(GlobalPos point) implements HearthStatus {
	}
}
