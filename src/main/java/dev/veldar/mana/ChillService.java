package dev.veldar.mana;

import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;

import dev.veldar.Veldar;
import dev.veldar.text.Texts;

/** Server-side cold penalties; the payload's zone remains visible even when the reserve protects a novice from them. */
public final class ChillService {
	public static final Identifier MOVEMENT = Veldar.id("chill_movement");
	public static final Identifier ATTACK = Veldar.id("chill_attack");
	public static final Identifier BREAKING = Veldar.id("chill_breaking");

	private ChillService() {
	}

	public static void pass(ServerPlayer player, ManaRuntime runtime, long now) {
		int zone = ManaRules.coldZone(ManaService.centi(player), ManaService.maxCenti(player));
		ManaStats.coldSecond(player.getUUID(), zone, dev.veldar.combat.CombatClock.inCombat(player));
		if (zone != ManaRules.ZONE_WARM && runtime.coldZone == ManaRules.ZONE_WARM && !runtime.lowNotice) {
			player.sendSystemMessage(Texts.notice(Texts.MANA_LOW));
			runtime.lowNotice = true;
		}
		runtime.coldZone = zone;
		boolean protectedPlayer = runtime.warm(now) || player.isCreative() || player.isSpectator() || !player.isAlive();
		double strength = protectedPlayer ? 0.0 : ManaRules.coldStrength(player);
		double movement = switch (zone) {
			case ManaRules.ZONE_CHILL -> 0.05;
			case ManaRules.ZONE_FROST -> 0.10;
			case ManaRules.ZONE_VOID -> 0.18;
			default -> 0.0;
		};
		double attack = switch (zone) {
			case ManaRules.ZONE_FROST -> 0.10;
			case ManaRules.ZONE_VOID -> 0.15;
			default -> 0.0;
		};
		double breaking = switch (zone) {
			case ManaRules.ZONE_FROST -> 0.10;
			case ManaRules.ZONE_VOID -> 0.15;
			default -> 0.0;
		};
		apply(player, MOVEMENT, Attributes.MOVEMENT_SPEED, -movement * strength);
		apply(player, ATTACK, Attributes.ATTACK_SPEED, -attack * strength);
		apply(player, BREAKING, Attributes.BLOCK_BREAK_SPEED, -breaking * strength);
		if (strength > 0.0 && zone != ManaRules.ZONE_WARM) {
			double exhaustion = switch (zone) {
				case ManaRules.ZONE_CHILL -> 0.02;
				case ManaRules.ZONE_FROST -> 0.05;
				case ManaRules.ZONE_VOID -> 0.09;
				default -> 0.0;
			};
			player.causeFoodExhaustion((float) (exhaustion * strength));
		}
	}

	public static void checkSecondWind(ServerPlayer player, ManaRuntime runtime, boolean notify) {
		boolean open = ManaRules.secondWindOpen(player);
		if (!runtime.secondWindKnown) {
			runtime.secondWindKnown = true;
			runtime.secondWind = open;
			return;
		}
		if (open != runtime.secondWind) {
			runtime.secondWind = open;
			if (open && notify) player.sendSystemMessage(Texts.notice(Texts.SECOND_WIND_OPEN));
		}
	}

	public static void clear(ServerPlayer player) {
		remove(player, MOVEMENT, Attributes.MOVEMENT_SPEED);
		remove(player, ATTACK, Attributes.ATTACK_SPEED);
		remove(player, BREAKING, Attributes.BLOCK_BREAK_SPEED);
	}

	private static void apply(ServerPlayer player, Identifier id, net.minecraft.core.Holder<net.minecraft.world.entity.ai.attributes.Attribute> attribute,
			double amount) {
		AttributeInstance instance = player.getAttribute(attribute);
		if (instance == null) return;
		if (amount == 0.0) {
			instance.removeModifier(id);
		} else {
			instance.addOrUpdateTransientModifier(new AttributeModifier(id, amount, AttributeModifier.Operation.ADD_MULTIPLIED_TOTAL));
		}
	}

	private static void remove(ServerPlayer player, Identifier id, net.minecraft.core.Holder<net.minecraft.world.entity.ai.attributes.Attribute> attribute) {
		AttributeInstance instance = player.getAttribute(attribute);
		if (instance != null) instance.removeModifier(id);
	}
}
