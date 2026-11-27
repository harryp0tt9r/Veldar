package dev.veldar.rite.crucible;

import java.lang.reflect.InvocationTargetException;

import dev.veldar.Veldar;

/** Keeps the parallel ritual/mana source APIs at one explicit integration point. */
public final class CrucibleRiteIntegration {
	private CrucibleRiteIntegration() {
	}

	public static void registerRitualLoader() {
		try {
			Class.forName("dev.veldar.ritual.RitualLoader").getMethod("register").invoke(null);
		} catch (ClassNotFoundException ignored) {
			Veldar.LOGGER.warn("Ritual data API is not present; crucible rites stay unavailable");
		} catch (NoSuchMethodException | IllegalAccessException | InvocationTargetException | LinkageError error) {
			throw new IllegalStateException("Cannot register the ritual loader", error);
		}
	}
}
