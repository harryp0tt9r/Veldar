package dev.veldar.scheduler;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;

import net.minecraft.server.MinecraftServer;

import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;

import dev.veldar.Veldar;

/**
 * Periodic server tasks at the end of a server tick: a task with period n runs on every tick whose count is a multiple
 * of n. A task that throws is logged and runs again next time.
 */
public final class VeldarScheduler {
	private record Task(int period, String name, Consumer<MinecraftServer> action) {
	}

	private static final List<Task> TASKS = new CopyOnWriteArrayList<>();

	private VeldarScheduler() {
	}

	public static void init() {
		ServerTickEvents.END_SERVER_TICK.register(VeldarScheduler::tick);
	}

	public static void every(int period, String name, Consumer<MinecraftServer> action) {
		if (period < 1) throw new IllegalArgumentException("period " + period + " of " + name);
		TASKS.add(new Task(period, name, action));
	}

	/** The names of the tasks registered, in order (tests: a task whose registration was dropped never runs). */
	public static List<String> names() {
		return TASKS.stream().map(Task::name).toList();
	}

	private static void tick(MinecraftServer server) {
		int tick = server.getTickCount();
		for (Task task : TASKS) {
			if (tick % task.period() != 0) continue;
			try {
				task.action().accept(server);
			} catch (RuntimeException e) {
				Veldar.LOGGER.error("[Veldar] задача {} упала", task.name(), e);
			}
		}
	}
}
