package dev.veldar.access;

/**
 * Whether a stack answers to a player. INVALID covers unissued or unknown master IDs and legacy creative previews.
 * BLANK is a master's own item without veldar:artifact, as a vanilla /give makes it (A48).
 */
public enum AccessResult {
	GRANTED,
	DENIED,
	INVALID,
	BLANK,
	NOT_ARTIFACT;

	public boolean granted() {
		return this == GRANTED;
	}

	// Silent for everyone, whoever holds it
	public boolean silent() {
		return this == INVALID || this == BLANK;
	}
}
