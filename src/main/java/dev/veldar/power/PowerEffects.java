package dev.veldar.power;

import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

import org.jspecify.annotations.Nullable;

import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;

import dev.veldar.Veldar;
import dev.veldar.power.table.PowerTable;
import dev.veldar.text.Texts;

/**
 * Effects of the ACTIVE powers by power id. Every ACTIVE power of the published table without a real effect has the
 * stub: it logs, says the power does not work yet and succeeds, so the cooldown starts and its overlay can be seen
 * (Q6). The 0.2 steps register the real effects over the stubs. The stubs follow the table: reconcile puts one for each
 * ACTIVE definition and drops those of ids that are gone, so a /reload that adds a power gives it the stub too. TOGGLE
 * powers need no effect (the dispatcher flips them), PASSIVE ones do nothing yet. A real effect with a silent part (the
 * heal of Жажда, the speed on Вешки, the chain of Звёздная дорога, «Милость» and «Вернуть» of Был человек) asks
 * CombatClock.inCombat where it acts. A whole silent ACTIVE power is only flagged silent_in_combat in its file (0.2.3: the
 * dispatcher refuses it); a silent PASSIVE one (Набат, Поводырь) is never walked, so its code asks CombatClock.silences.
 */
public final class PowerEffects {
	public static final PowerEffect STUB = ctx -> {
		Veldar.LOGGER.info("[Veldar] заглушка: {} {}", ctx.player().getPlainTextName(), ctx.power().id());
		return EffectResult.success(Notice.actionBar(Component.translatable(Texts.STUB, ctx.power().name()).withStyle(ChatFormatting.GRAY)));
	};

	private static final Map<Identifier, PowerEffect> EFFECTS = new ConcurrentHashMap<>();

	private PowerEffects() {
	}

	// Brings the stubs in line with the table: one for each ACTIVE definition without an effect, none for an id that
	// is gone or no longer ACTIVE; a real effect is never touched
	public static void reconcile(PowerTable table) {
		for (PowerDef def : table.defs().values()) {
			if (def.kind() == PowerKind.ACTIVE) EFFECTS.putIfAbsent(def.id(), STUB);
		}
		EFFECTS.entrySet().removeIf(e -> e.getValue() == STUB && table.def(e.getKey()).map(def -> def.kind() != PowerKind.ACTIVE).orElse(true));
	}

	// Real behaviour in code, not the stub
	public static boolean hasCodeEffect(Identifier power) {
		PowerEffect effect = EFFECTS.get(power);
		return effect != null && effect != STUB;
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
