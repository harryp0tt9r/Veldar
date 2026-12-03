package dev.veldar.mana;

import java.util.function.BiConsumer;

import org.jspecify.annotations.Nullable;

import net.minecraft.server.level.ServerPlayer;

import dev.veldar.net.PriceQuotePayload;
import dev.veldar.net.VeldarNetworking;

/**
 * What the dispatcher tells the player's own client about the price of a power he pressed and did not get (docs/dev/MANA_CORE.md,
 * «HUD: drop gauge», cost preview): on a press that found the power cooling down, or that the Ether refused. A press that worked
 * says nothing (the spend payload shows it), a power that costs nothing has no price to show.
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

	// The power is on cooldown: its price in whole units (what ManaService.cost says), nothing for a free power
	public static void cooldown(ServerPlayer player, int units) {
		send(player, units, PriceQuotePayload.COOLDOWN);
	}

	// The Ether refused the press
	public static void refused(ServerPlayer player, int units) {
		send(player, units, PriceQuotePayload.REFUSED);
	}

	private static void send(ServerPlayer player, int units, byte kind) {
		if (units <= 0) return;
		sender.accept(player, new PriceQuotePayload(units * 100, kind));
	}
}
