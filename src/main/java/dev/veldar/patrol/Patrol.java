package dev.veldar.patrol;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.BiConsumer;
import java.util.function.ToLongFunction;

import org.jspecify.annotations.Nullable;

import net.minecraft.core.particles.DustParticleOptions;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.monster.warden.Warden;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import net.fabricmc.fabric.api.entity.event.v1.ServerEntityLevelChangeEvents;
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.entity.event.v1.ServerPlayerEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.networking.v1.EntityTrackingEvents;

import dev.veldar.Veldar;
import dev.veldar.combat.CanAffect;
import dev.veldar.combat.CombatClock;
import dev.veldar.net.PatrolMarksPayload;
import dev.veldar.net.VeldarNetworking;
import dev.veldar.power.Ambience;
import dev.veldar.power.EffectResult;
import dev.veldar.power.PowerContext;
import dev.veldar.power.PowerDef;
import dev.veldar.power.PowerEffects;
import dev.veldar.power.PowerKind;
import dev.veldar.power.Powers;
import dev.veldar.scheduler.VeldarScheduler;

/**
 * Обход, stage 1 of the Ночница helmet (docs/powers/night_hag.md, docs/dev/powers/night_hag.md): X with an empty hand and the
 * helmet worn (the dispatcher checks that, takes the 2 Ether and starts the 20 s lock, which the press always does, also when
 * nobody is near).
 * <ul>
 * <li><b>The session.</b> One per presser, in server memory, for 120 ticks (6 s): a press after the lock replaces the old one. The
 * presser and every other player within 16 blocks of him in the same world who is not in the combat hours (CombatClock) at the
 * press are its viewers; no friend list exists, every player counts (as the rescuer of the Набат). The presser in combat still
 * sees his own marks: the Обход is not on the PvP silence list. The session ends at the end of its time, when the presser dies,
 * leaves, changes world, or is replaced; a viewer who leaves, dies or changes world is dropped from it.</li>
 * <li><b>The marks.</b> Every 5 ticks (and at the press) the session looks for the 12 nearest enemy mobs (CanAffect.enemy: never a
 * boss, a villager, a pet, an animal, a golem or a player) within 24 blocks horizontally and 12 vertically of the presser's
 * place now, so mobs that come in get marks and mobs that leave lose them. The Warden (a boss, so no power touches it) inside the
 * same reach gets a mark of its own dark kind on top of the 12: only seen. Ores and chests are never shown.</li>
 * <li><b>Through the wall.</b> Server particles are hidden behind blocks by the client's depth test, so the marks go to the viewers as
 * PatrolMarksPayload (entity ids and kinds) and the client outlines those entities for itself alone (ClientPatrol and the client
 * mixins). Each viewer's payload says how long the session still runs, so a viewer whose server falls silent loses the marks by
 * himself; a session that ends sends an empty one.</li>
 * <li><b>The tell.</b> The presser gives himself away: a ring of moon dust at his feet and a low small bell (24 blocks) at the press,
 * then moon sparks circling over his head for the 6 s, seen by everyone round.</li>
 * </ul>
 * The clock is the server tick counter and the sender is the network (seams for tests). Server thread only.
 */
public final class Patrol {
	public static final Identifier POWER = Veldar.id("patrol");
	// The dust colour of the Ночница (docs/MASTER_POWERS.md): moon
	public static final int MOON = 0xB9C6F2;

	/** One Обход: whose, where, for how long, who sees it, and what it showed at the last look. */
	private static final class Session {
		final int id;
		final UUID presser;
		final ResourceKey<Level> level;
		final long start;
		final long end;
		final List<UUID> viewers = new ArrayList<>();
		long nextLook;
		List<PatrolMarksPayload.Entry> marks = List.of();

		Session(int id, UUID presser, ResourceKey<Level> level, long start, long end) {
			this.id = id;
			this.presser = presser;
			this.level = level;
			this.start = start;
			this.end = end;
		}
	}

	private static final Map<UUID, Session> SESSIONS = new LinkedHashMap<>();
	private static int nextId = 1;
	private static volatile ToLongFunction<MinecraftServer> clock = MinecraftServer::getTickCount;
	private static volatile BiConsumer<ServerPlayer, PatrolMarksPayload> sender = VeldarNetworking::sendPatrol;

	private Patrol() {
	}

	public static void init() {
		PowerEffects.register(POWER, Patrol::press);
		VeldarScheduler.every(1, "patrol", Patrol::pass);
		ServerPlayerEvents.LEAVE.register(Patrol::onLeave);
		EntityTrackingEvents.START_TRACKING.register((entity, viewer) -> {
			if (!(entity instanceof ServerPlayer wearer)) return;
			Session session = SESSIONS.get(wearer.getUUID());
			if (session == null || !session.level.equals(wearer.level().dimension())) return;
			long remaining = session.end - now(wearer.level().getServer());
			if (remaining > 0) VeldarNetworking.sendPatrolHelmet(viewer, wearer.getId(), (int) remaining);
		});
		EntityTrackingEvents.STOP_TRACKING.register((entity, viewer) -> {
			if (entity instanceof ServerPlayer wearer && SESSIONS.containsKey(wearer.getUUID())) {
				VeldarNetworking.sendPatrolHelmet(viewer, wearer.getId(), 0);
			}
		});
		ServerLivingEntityEvents.AFTER_DEATH.register((entity, source) -> {
			if (entity instanceof ServerPlayer player) endOf(player.level().getServer(), player.getUUID());
		});
		ServerEntityLevelChangeEvents.AFTER_PLAYER_CHANGE_LEVEL.register((player, origin, destination) -> endOf(player.level().getServer(), player.getUUID()));
		ServerLifecycleEvents.SERVER_STOPPED.register(server -> forgetAll());
		ServerLifecycleEvents.SERVER_STARTING.register(server -> forgetAll());
	}

	// Replaces the clock (the server tick counter by default), for tests; returns the one that was there
	public static ToLongFunction<MinecraftServer> setClock(@Nullable ToLongFunction<MinecraftServer> replacement) {
		ToLongFunction<MinecraftServer> before = clock;
		clock = replacement != null ? replacement : MinecraftServer::getTickCount;
		return before;
	}

	// Installs a sender of the payloads (null: the network again) and returns the one that was there, for tests
	public static BiConsumer<ServerPlayer, PatrolMarksPayload> setSender(@Nullable BiConsumer<ServerPlayer, PatrolMarksPayload> replacement) {
		BiConsumer<ServerPlayer, PatrolMarksPayload> before = sender;
		sender = replacement != null ? replacement : VeldarNetworking::sendPatrol;
		return before;
	}

	private static long now(MinecraftServer server) {
		return clock.applyAsLong(server);
	}

	// The numbers of the power in the table now; the documented ones when the table has no file for it
	static PatrolRules rules() {
		return PatrolRules.of(Powers.def(POWER).orElseGet(() -> new PowerDef(POWER, PowerKind.ACTIVE, Map.of())));
	}

	// ----- The press

	/**
	 * The effect of X. Always succeeds: the dispatcher spends the Ether and starts the lock whether anyone is near or not (the
	 * marks may come in during the 6 s). The glowing enemies and one low chime tell the player.
	 */
	private static EffectResult press(PowerContext ctx) {
		ServerPlayer presser = ctx.player();
		start(presser);
		return EffectResult.success();
	}

	/**
	 * Starts the presser's session (replacing his old one) and looks for marks at once. Returns the marks the first look showed.
	 */
	public static List<PatrolMarksPayload.Entry> start(ServerPlayer presser) {
		ServerLevel level = presser.level();
		MinecraftServer server = level.getServer();
		PatrolRules rules = rules();
		long now = now(server);
		Session session = new Session(nextId++, presser.getUUID(), level.dimension(), now, now + rules.ticks());
		session.viewers.add(presser.getUUID());
		// The friends: every other living player in the same world within friend_radius at the press who is not in the combat hours
		double reach = rules.friendRadius() * rules.friendRadius();
		for (ServerPlayer other : level.players()) {
			if (other == presser || !other.isAlive() || other.distanceToSqr(presser) > reach || CombatClock.inCombat(other)) continue;
			session.viewers.add(other.getUUID());
		}
		Session old = SESSIONS.put(presser.getUUID(), session);
		if (old != null) release(server, old, session);
		look(server, level, presser, session, now);
		tellPress(level, presser);
		VeldarNetworking.broadcastPatrolHelmet(presser, rules.ticks());
		return session.marks;
	}

	// ----- The looks

	/**
	 * Every tick: a session whose time is up, or whose presser has died, left or gone to another world, ends; the others
	 * circle their sparks and look again for marks when it is time.
	 */
	public static void pass(MinecraftServer server) {
		if (SESSIONS.isEmpty()) return;
		long now = now(server);
		for (Session session : List.copyOf(SESSIONS.values())) {
			ServerPlayer presser = server.getPlayerList().getPlayer(session.presser);
			ServerLevel level = server.getLevel(session.level);
			if (presser == null || level == null || !presser.isAlive() || presser.level() != level || now >= session.end) {
				end(server, session);
				continue;
			}
			tellTick(level, presser, now - session.start);
			if (now >= session.nextLook) look(server, level, presser, session, now);
		}
	}

	// One look: the marks round the presser now go to every viewer still there; a viewer who is not is dropped
	private static void look(MinecraftServer server, ServerLevel level, ServerPlayer presser, Session session, long now) {
		PatrolRules rules = rules();
		session.marks = marks(level, presser, rules);
		session.nextLook = now + rules.refreshTicks();
		PatrolMarksPayload payload = new PatrolMarksPayload(session.id, (int) Math.max(1L, session.end - now), session.marks);
		session.viewers.removeIf(id -> {
			ServerPlayer viewer = id.equals(presser.getUUID()) ? presser : server.getPlayerList().getPlayer(id);
			if (viewer == null) return true;
			if (!viewer.isAlive() || viewer.level() != level) {
				sender.accept(viewer, new PatrolMarksPayload(session.id, 0, List.of()));
				return true;
			}
			sender.accept(viewer, payload);
			return false;
		});
	}

	/**
	 * What a presser at his place now is shown: the maxMarks nearest enemy mobs within radius horizontally and vertical up and
	 * down, then every Warden in the same reach (own dark kind, on top of the enemies). The reach is measured from the feet.
	 */
	static List<PatrolMarksPayload.Entry> marks(ServerLevel level, ServerPlayer presser, PatrolRules rules) {
		Vec3 at = presser.position();
		double radius = rules.radius();
		double vertical = rules.vertical();
		// The box only narrows the search (it meets the mob's whole body, the reach is measured from the feet): a little taller than the reach
		AABB box = new AABB(at.x - radius, at.y - vertical, at.z - radius, at.x + radius, at.y + vertical, at.z + radius).inflate(0.0, 4.0, 0.0);
		List<Mob> found = new ArrayList<>(level.getEntitiesOfClass(Mob.class, box, mob -> mob.isAlive() && !mob.isRemoved()
			&& Math.abs(mob.getY() - at.y) <= vertical && horizontalSqr(mob, at) <= radius * radius && (CanAffect.enemy(mob) || mob instanceof Warden)));
		found.sort(Comparator.comparingDouble(mob -> mob.position().distanceToSqr(at)));
		List<PatrolMarksPayload.Entry> out = new ArrayList<>();
		int enemies = 0;
		for (Mob mob : found) {
			if (mob instanceof Warden) continue;
			if (enemies++ < rules.maxMarks()) out.add(new PatrolMarksPayload.Entry(mob.getId(), PatrolMarksPayload.ENEMY));
		}
		for (Mob mob : found) {
			if (mob instanceof Warden && out.size() < PatrolMarksPayload.MAX_MARKS) out.add(new PatrolMarksPayload.Entry(mob.getId(), PatrolMarksPayload.WARDEN));
		}
		return out;
	}

	private static double horizontalSqr(Mob mob, Vec3 at) {
		double dx = mob.getX() - at.x;
		double dz = mob.getZ() - at.z;
		return dx * dx + dz * dz;
	}

	// ----- The end

	// The session is over: its viewers are told to forget it (the client forgets it by itself when the time is up)
	private static void end(MinecraftServer server, Session session) {
		SESSIONS.remove(session.presser, session);
		ServerPlayer presser = server.getPlayerList().getPlayer(session.presser);
		if (presser != null) VeldarNetworking.broadcastPatrolHelmet(presser, 0);
		release(server, session, null);
	}

	// A viewer of the session who is not a viewer of the one that replaces it is sent an empty list
	private static void release(MinecraftServer server, Session session, @Nullable Session replacement) {
		for (UUID id : session.viewers) {
			if (replacement != null && replacement.viewers.contains(id)) continue;
			ServerPlayer viewer = server.getPlayerList().getPlayer(id);
			if (viewer != null) sender.accept(viewer, new PatrolMarksPayload(session.id, 0, List.of()));
		}
		session.viewers.clear();
	}

	private static void endOf(MinecraftServer server, UUID presser) {
		Session session = SESSIONS.get(presser);
		if (session != null) end(server, session);
	}

	private static void onLeave(ServerPlayer player) {
		MinecraftServer server = player.level().getServer();
		endOf(server, player.getUUID());
		for (Session session : SESSIONS.values()) session.viewers.remove(player.getUUID());
	}

	// ----- The tell

	// At the press: a ring of moon dust at the feet and the low small bell
	private static void tellPress(ServerLevel level, ServerPlayer presser) {
		DustParticleOptions dust = new DustParticleOptions(MOON, 1.0F);
		int points = 24;
		for (int i = 0; i < points; i++) {
			double angle = i * Math.PI * 2.0 / points;
			level.sendParticles(dust, presser.getX() + Math.cos(angle) * 1.2, presser.getY() + 0.1, presser.getZ() + Math.sin(angle) * 1.2, 1, 0.0, 0.0, 0.0, 0.0);
		}
		Ambience.PATROL_CHIME.playAt(level, presser.position());
	}

	// Every second tick of the session: two moon sparks circle over the head, and now and then a bright one
	private static void tellTick(ServerLevel level, ServerPlayer presser, long age) {
		if (age % 2 != 0) return;
		DustParticleOptions dust = new DustParticleOptions(MOON, 0.8F);
		double angle = age * 0.35;
		double y = presser.getY() + presser.getBbHeight() + 0.3;
		for (int i = 0; i < 2; i++) {
			double a = angle + i * Math.PI;
			level.sendParticles(dust, presser.getX() + Math.cos(a) * 0.45, y, presser.getZ() + Math.sin(a) * 0.45, 1, 0.0, 0.0, 0.0, 0.0);
		}
		if (age % 4 == 0) {
			level.sendParticles(ParticleTypes.END_ROD, presser.getX() + Math.cos(angle) * 0.45, y + 0.1, presser.getZ() + Math.sin(angle) * 0.45, 1, 0.0, 0.0, 0.0, 0.0);
		}
	}

	// ----- Tests

	/** Whether the player has a session running. */
	public static boolean active(UUID presser) {
		return SESSIONS.containsKey(presser);
	}

	/** What the presser's session showed at its last look; empty if he has none. */
	public static List<PatrolMarksPayload.Entry> marksOf(UUID presser) {
		Session session = SESSIONS.get(presser);
		return session == null ? List.of() : session.marks;
	}

	/** The viewers of the presser's session; empty if he has none. */
	public static List<UUID> viewersOf(UUID presser) {
		Session session = SESSIONS.get(presser);
		return session == null ? List.of() : List.copyOf(session.viewers);
	}

	/** The tick the presser's session ends; 0 if he has none. */
	public static long endTick(UUID presser) {
		Session session = SESSIONS.get(presser);
		return session == null ? 0L : session.end;
	}

	/** The number of the presser's session in his payloads; 0 if he has none. */
	public static int sessionIdOf(UUID presser) {
		Session session = SESSIONS.get(presser);
		return session == null ? 0 : session.id;
	}

	public static int sessions() {
		return SESSIONS.size();
	}

	/** Every session forgotten (the server stops or starts; tests). Viewers are not told: the client forgets by itself. */
	public static void forgetAll() {
		SESSIONS.clear();
	}
}
