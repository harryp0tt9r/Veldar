package dev.veldar.mana;

import java.util.function.BiConsumer;

import org.jspecify.annotations.Nullable;

import net.minecraft.server.level.ServerPlayer;

import dev.veldar.accessory.Accessories;
import dev.veldar.net.PriceQuotePayload;
import dev.veldar.net.VeldarNetworking;

/**
 * The flask price sent to the player's own client for an ordinary cooldown or a failed Ether payment
 * (docs/dev/MANA_CORE.md, «HUD: drop gauge»). Successful payments use the mana update.
 */
public final class PriceQuotes {
	// Where payloads go: the network by default; a test puts a recorder in
	private static volatile BiConsumer<ServerPlayer, PriceQuotePayload> sender = VeldarNetworking::sendPriceQuote;

	private PriceQuotes() {
	}

	// Installs a sender (null: the network again) and returns the one that was there
	public static BiConsumer<ServerPlayer, PriceQuotePayload> setSender(@Nullable BiConsumer<ServerPlayer, PriceQuotePayload> replacement) {
		BiConsumer<ServerPlayer, PriceQuotePayload> before = sender;
		sender = replacement != null ? replacement : VeldarNetworking::sendPriceQuote;
		return before;
	}

	// The flask shows only the portion of a power price that the amulet cannot cover.
	public static void cooldown(ServerPlayer player, int units) {
		send(player, units * 100 - Accessories.accumulation(player), PriceQuotePayload.COOLDOWN);
	}

	// The Ether refused the press
	public static void refused(ServerPlayer player, int units) {
		refusedCenti(player, units * 100 - Accessories.accumulation(player));
	}

	/** A periodic debit can fail for a fraction of a unit. */
	public static void refusedCenti(ServerPlayer player, int centi) {
		send(player, centi, PriceQuotePayload.REFUSED);
	}

	private static void send(ServerPlayer player, int centi, byte kind) {
		if (centi > 0) sender.accept(player, new PriceQuotePayload(centi, kind));
	}
}
