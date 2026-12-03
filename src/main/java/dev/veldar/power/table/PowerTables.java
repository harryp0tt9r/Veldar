package dev.veldar.power.table;

/**
 * The published table of the server: one volatile reference, replaced whole by PowerTableLoader, so a reader on any
 * thread sees either the old table or the new one. The client has its own copy (ClientPowerTable); common code on the
 * server side reads this one through Powers.
 */
public final class PowerTables {
	private static volatile PowerTable server = PowerTable.EMPTY;

	private PowerTables() {
	}

	public static PowerTable server() {
		return server;
	}

	// Publishes the table under the next revision and returns it as published
	public static synchronized PowerTable publish(PowerTable table) {
		PowerTable published = table.withRevision(server.revision() + 1);
		server = published;
		return published;
	}

	// Puts a table back exactly as it was (tests), revision included
	public static synchronized void restore(PowerTable table) {
		server = table;
	}

	// The server stopped: the next one loads its own
	public static synchronized void clear() {
		server = PowerTable.EMPTY;
	}
}
