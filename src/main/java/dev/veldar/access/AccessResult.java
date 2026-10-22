package dev.veldar.access;

/**
 * Whether a stack answers to a player. TWIN: a master id whose instance is not the registry's genuine one (also an id
 * the table does not know); BLANK: the master's own item without veldar:artifact, as a vanilla /give makes it (A48).
 * Both stay silent for everyone until an admin issues or adopts them.
 */
public enum AccessResult {
	GRANTED,
	DENIED,
	TWIN,
	BLANK,
	NOT_ARTIFACT;

	public boolean granted() {
		return this == GRANTED;
	}

	// Silent for everyone, whoever holds it
	public boolean silent() {
		return this == TWIN || this == BLANK;
	}
}
