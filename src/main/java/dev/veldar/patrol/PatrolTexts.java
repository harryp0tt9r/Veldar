package dev.veldar.patrol;

import java.util.List;

/**
 * The lang keys of the Обход (0.2.12): the notice of the press with a number of enemies and without (the sleeper whom the
 * guard lets lie down hears a cue since 27.10). Every one is checked against both lang files by PatrolGameTest.
 */
public final class PatrolTexts {
	// «Обход: врагов рядом - N.», «Обход: вокруг тихо.» (action bar, with the mod prefix)
	public static final String NEAR = "veldar.patrol.near";
	public static final String QUIET = "veldar.patrol.quiet";

	public static final List<String> KEYS = List.of(NEAR, QUIET);

	private PatrolTexts() {
	}
}
