package dev.veldar.mana;

import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;

import net.fabricmc.fabric.api.event.player.UseEntityCallback;

import dev.veldar.accessory.Accessories;
import dev.veldar.combat.CombatClock;
import dev.veldar.sign.Feedback;

final class EtherTransfer {
	private static final double MAX_DISTANCE_SQUARED = 4.0;

	private EtherTransfer() {
	}

	static void init() {
		UseEntityCallback.EVENT.register((player, level, hand, entity, hit) -> {
			if (hand != InteractionHand.MAIN_HAND || !(player instanceof ServerPlayer donor)
				|| !(entity instanceof ServerPlayer recipient) || donor == recipient || donor.level() != recipient.level()
				|| !ready(donor) || !ready(recipient) || !donor.getMainHandItem().isEmpty()
				|| donor.distanceToSqr(recipient) > MAX_DISTANCE_SQUARED || !donor.hasLineOfSight(recipient)
				|| !Accessories.hasAccumulation(donor)) return InteractionResult.PASS;

			int current = ManaService.centi(recipient);
			int headroom = ManaService.maxCenti(recipient) - current;
			int charge = Accessories.accumulation(donor);
			int amount = Math.min(charge, headroom);
			if (CombatClock.inCombat(donor) || CombatClock.inCombat(recipient) || amount <= 0) {
				Feedback.REFUSED.show(donor);
				return InteractionResult.CONSUME;
			}

			Accessories.setAccumulation(donor, charge - amount);
			ManaService.set(recipient, current + amount);
			Feedback.DONE.show(donor);
			Feedback.DONE.show(recipient);
			return InteractionResult.CONSUME;
		});
	}

	private static boolean ready(ServerPlayer player) {
		return player.isAlive() && !player.isSpectator() && player.isShiftKeyDown();
	}
}
