package dev.veldar.power;

/**
 * The effect of an ACTIVE power. precheck runs before the cooldown check (a refusal there is not «on cooldown»);
 * apply runs only when the power is ready, and SUCCESS starts the cooldown.
 */
public interface PowerEffect {
	default EffectResult precheck(PowerContext ctx) {
		return EffectResult.PROCEED;
	}

	/** The effect prices and charges its own outcome, using the cooldown gate as usual. */
	default boolean managesPrice() {
		return false;
	}

	/** Refusals and cooldowns use the power's compact HUD signs. */
	default boolean showsPressSign() {
		return false;
	}

	/** A free alternate action uses the same access and combat checks, without charging or starting a cooldown. */
	default boolean freeUse(PowerContext ctx) {
		return false;
	}

	EffectResult apply(PowerContext ctx);
}
