package dev.veldar.power;

import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

import org.jspecify.annotations.Nullable;

import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;

import dev.veldar.Veldar;
import dev.veldar.text.Texts;

/**
 * Effects of the ACTIVE powers by power id. In 0.1 every ACTIVE power has the stub: it logs, says the power comes in a
 * later version and succeeds, so the cooldown starts and its overlay can be seen (Q6). 0.2 registers the real effects
 * over the stubs. TOGGLE powers need no effect (the dispatcher flips them), PASSIVE ones do nothing in 0.1.
 */
public final class PowerEffects {
	public static final PowerEffect STUB = ctx -> {
		Veldar.LOGGER.info("[Veldar] заглушка: {} {}", ctx.player().getPlainTextName(), ctx.power().id());
		return EffectResult.success(Notice.actionBar(Component.translatable(Texts.STUB, ctx.power().name()).withStyle(ChatFormatting.GRAY)));
	};

	private static final Map<Identifier, PowerEffect> EFFECTS = new ConcurrentHashMap<>();

	private PowerEffects() {
	}

	public static void init() {
		for (PowerDef def : Powers.all()) {
			if (def.kind() == PowerKind.ACTIVE) EFFECTS.putIfAbsent(def.id(), STUB);
		}
	}

	// Replaces the stub (or an earlier effect); returns what was there, so a test can put it back
	public static @Nullable PowerEffect register(Identifier power, PowerEffect effect) {
		return EFFECTS.put(power, effect);
	}

	public static Optional<PowerEffect> get(Identifier power) {
		return Optional.ofNullable(EFFECTS.get(power));
	}

	public static boolean isStub(Identifier power) {
		return EFFECTS.get(power) == STUB;
	}
}
