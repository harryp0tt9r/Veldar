package dev.veldar.power;

/**
 * The effect of an ACTIVE power. precheck runs before the cooldown check (a refusal there is not «on cooldown»);
 * apply runs only when the power is ready, and SUCCESS starts the cooldown.
 */
public interface PowerEffect {
	default EffectResult precheck(PowerContext ctx) {
		return EffectResult.PROCEED;
	}

	EffectResult apply(PowerContext ctx);
}
