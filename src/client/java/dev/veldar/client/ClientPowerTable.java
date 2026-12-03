package dev.veldar.client;

import dev.veldar.net.PowerTablePayload;
import dev.veldar.power.table.PowerTable;

/**
 * The client's copy of the power table, from PowerTablePayload: EMPTY before the first payload and after a disconnect.
 * One immutable value in a volatile field, replaced whole (tooltips are built off the client thread too). In a
 * single-player game the integrated server has its own copy (PowerTables); client code reads only this one, so what
 * the player sees is what the server sent, and the server never reads this.
 */
public final class ClientPowerTable {
	private static volatile PowerTable table = PowerTable.EMPTY;

	private ClientPowerTable() {
	}

	public static PowerTable get() {
		return table;
	}

	public static void set(PowerTablePayload payload) {
		table = payload.table();
	}

	public static void clear() {
		table = PowerTable.EMPTY;
	}
}
