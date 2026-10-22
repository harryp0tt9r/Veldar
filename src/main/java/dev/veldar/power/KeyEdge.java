package dev.veldar.power;

/**
 * One press per down-edge of a key, never one per OS key repeat (FT-C4): the client keyboard handler clicks a mapping on
 * the press and on every repeat, so the client drains the clicks each tick and fires only when the key went down since
 * the last tick (a tap shorter than a tick leaves a click with the key already up). Common code, so a server game test
 * can drive it; one instance per key.
 */
public final class KeyEdge {
	private boolean wasDown;

	// down: the key is held now; clicks: the mapping's clicks drained this tick. True when this tick is a new press
	public boolean update(boolean down, int clicks) {
		boolean fire = !wasDown && (down || clicks > 0);
		wasDown = down;
		return fire;
	}

	public boolean wasDown() {
		return wasDown;
	}
}
