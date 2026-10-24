package dev.veldar.patrol;

import java.util.List;

/**
 * The lang keys of the Обход and of the Право караула (0.2.12): the notice of the press with a number of enemies and without,
 * and the line the sleeper reads when the guard lets him lie down. Every one is checked against both lang files by
 * PatrolGameTest.
 */
public final class PatrolTexts {
	// «Обход: врагов рядом - N.», «Обход: вокруг тихо.» (action bar, with the mod prefix)
	public static final String NEAR = "veldar.patrol.near";
	public static final String QUIET = "veldar.patrol.quiet";
	// «Ночница в карауле: спите» (action bar to the sleeper)
	public static final String WATCH_SLEEP = "veldar.watch.sleep";

	public static final List<String> KEYS = List.of(NEAR, QUIET, WATCH_SLEEP);

	private PatrolTexts() {
	}
}
