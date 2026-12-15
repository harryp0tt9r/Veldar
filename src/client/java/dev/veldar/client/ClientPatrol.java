package dev.veldar.client;

import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;

import it.unimi.dsi.fastutil.ints.Int2ByteOpenHashMap;

import org.jspecify.annotations.Nullable;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.world.entity.Entity;

import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;

import dev.veldar.net.PatrolMarksPayload;
import dev.veldar.net.PatrolHelmetPayload;

/**
 * What the client was told by the Обход (PatrolMarksPayload): the entities it outlines for its own player, through walls. Each
 * session of a presser keeps its own list (a viewer of two sessions sees both) with the client tick it runs until; a payload
 * replaces what its session sent before and an empty one ends it. The two client mixins ask kind for every entity drawn:
 * Minecraft.shouldEntityAppearGlowing answers true for a marked one and Entity.getTeamColor gives the outline its colour, moon for an
 * enemy and dark for the Warden. This is the client's own outline, never the Glowing effect or the shared flag, so nobody else
 * sees it. Marks are forgotten with the connection and when the world the ids belong to is not the client's world any more.
 * Render thread only.
 */
public final class ClientPatrol {
	// What kind of mark an entity carries; the colours the outline is drawn in
	public static final int NONE = 0;
	public static final int ENEMY = 1;
	public static final int WARDEN = 2;
	public static final int MOON = 0xB9C6F2;
	public static final int DARK = 0x2A2F4A;

	private record Group(Int2ByteOpenHashMap kinds, long until) {
	}

	private static final Map<Integer, Group> GROUPS = new HashMap<>();
	private static final Map<Integer, Long> HELMETS = new HashMap<>();
	// The client world the ids were told in
	private static @Nullable ClientLevel level;
	private static long tick;

	private ClientPatrol() {
	}

	static void register() {
		ClientPlayNetworking.registerGlobalReceiver(PatrolMarksPayload.TYPE, (payload, context) -> receive(payload, context.client().level));
		ClientPlayNetworking.registerGlobalReceiver(PatrolHelmetPayload.TYPE, (payload, context) -> {
			useWorld(context.client().level);
			if (payload.ticks() > 0) HELMETS.put(payload.entityId(), tick + payload.ticks());
			else HELMETS.remove(payload.entityId());
		});
		ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> clear());
		ClientTickEvents.END_CLIENT_TICK.register(ClientPatrol::tick);
	}

	/** The payload arrived (render thread) in this world. */
	static void receive(PatrolMarksPayload payload, @Nullable ClientLevel world) {
		useWorld(world);
		if (payload.marks().isEmpty() || payload.ticksLeft() <= 0) {
			GROUPS.remove(payload.session());
			return;
		}
		Int2ByteOpenHashMap kinds = new Int2ByteOpenHashMap();
		for (PatrolMarksPayload.Entry entry : payload.marks()) kinds.put(entry.entity(), entry.kind());
		GROUPS.put(payload.session(), new Group(kinds, tick + payload.ticksLeft()));
	}

	/** NONE, ENEMY or WARDEN: what the entity is marked as for this player now. */
	public static int kind(Entity entity) {
		if (GROUPS.isEmpty() || entity.level() != level) return NONE;
		int found = NONE;
		for (Group group : GROUPS.values()) {
			if (tick >= group.until() || !group.kinds().containsKey(entity.getId())) continue;
			found = Math.max(found, group.kinds().get(entity.getId()));
		}
		return found;
	}

	/** The outline colour of a marked entity, or the given one for any other. */
	public static int colour(Entity entity, int otherwise) {
		return switch (kind(entity)) {
			case ENEMY -> MOON;
			case WARDEN -> DARK;
			default -> otherwise;
		};
	}

	public static boolean helmetLit(int entityId) {
		return level == Minecraft.getInstance().level && tick < HELMETS.getOrDefault(entityId, 0L);
	}

	private static void useWorld(@Nullable ClientLevel world) {
		if (world == level) return;
		clear();
		level = world;
	}

	static void clear() {
		GROUPS.clear();
		HELMETS.clear();
		level = null;
	}

	// The client's clock for the marks: END_CLIENT_TICK fires also while a singleplayer game is paused (javap 26.3), when the
	// integrated server does not tick, so a paused game does not count
	private static void tick(Minecraft client) {
		if (client.isPaused()) return;
		tick++;
		useWorld(client.level);
		HELMETS.values().removeIf(until -> tick >= until);
		for (Iterator<Group> it = GROUPS.values().iterator(); it.hasNext();) {
			if (tick >= it.next().until()) it.remove();
		}
	}

	// Tests: how many sessions are showing marks
	static int sessions() {
		return GROUPS.size();
	}
}
