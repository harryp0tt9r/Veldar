package dev.veldar.rite.crucible;

import java.util.ArrayList;
import java.util.List;

import net.minecraft.server.level.ServerPlayer;

import dev.veldar.mana.ManaService;

record CrucibleRitePayment(List<ServerPlayer> players, List<Integer> shares) {
	CrucibleRitePayment {
		players = List.copyOf(players);
		shares = List.copyOf(shares);
	}

	static List<Integer> shares(int price, int players) {
		if (players < 1 || players > 4) throw new IllegalArgumentException("one to four payers");
		List<Integer> result = new ArrayList<>(players);
		int base = price / players;
		int remainder = price % players;
		for (int i = 0; i < players; i++) result.add(base + (i < remainder ? 1 : 0));
		return List.copyOf(result);
	}

	static CrucibleRitePayment of(List<ServerPlayer> players, int price) {
		return new CrucibleRitePayment(players, shares(price, players.size()));
	}

	CrucibleRitePayment retain(ServerPlayer owner, List<ServerPlayer> activeHelpers) {
		List<ServerPlayer> retainedPlayers = new ArrayList<>(players.size());
		List<Integer> retainedShares = new ArrayList<>(players.size());
		retainedPlayers.add(owner);
		int ownerShare = shares.getFirst();
		for (int i = 1; i < players.size(); i++) {
			ServerPlayer helper = players.get(i);
			if (!activeHelpers.contains(helper)) {
				ownerShare += shares.get(i);
			} else {
				retainedPlayers.add(helper);
				retainedShares.add(shares.get(i));
			}
		}
		retainedShares.addFirst(ownerShare);
		return new CrucibleRitePayment(retainedPlayers, retainedShares);
	}

	boolean canPay() {
		for (int i = 0; i < players.size(); i++) {
			if (ManaService.centi(players.get(i)) < shares.get(i) * 100) return false;
		}
		return true;
	}

	void spend() {
		for (int i = 0; i < players.size(); i++) {
			if (!ManaService.spend(players.get(i), shares.get(i) * 100, null)) {
				throw new IllegalStateException("preflighted crucible payer cannot pay");
			}
		}
	}

}
