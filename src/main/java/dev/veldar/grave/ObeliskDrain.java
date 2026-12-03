package dev.veldar.grave;

import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.ToLongFunction;

import org.jspecify.annotations.Nullable;

import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.protocol.game.ClientboundSoundPacket;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.phys.Vec3;

import net.fabricmc.fabric.api.entity.event.v1.ServerPlayerEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;

import eu.pb4.graves.GravesApi;
import eu.pb4.graves.grave.Grave;
import eu.pb4.graves.grave.GraveState;

import dev.veldar.Veldar;
import dev.veldar.mana.ManaRules;
import dev.veldar.mana.ManaService;
import dev.veldar.power.LoadoutEntry;
import dev.veldar.power.LoadoutService;
import dev.veldar.power.PowerSlot;
import dev.veldar.power.table.PowerRules;
import dev.veldar.power.table.PowerTables;
import dev.veldar.scheduler.VeldarScheduler;

/**
 * «Обелиск тянет эфир» (docs/MASTER_POWERS.md, docs/MANA_CORE.md): every player within the radius of an obelisk, its owner too,
 * loses a share of his reserve per second, down to 0. The share comes from the obelisk's power band (100-67, 66-34, 33-1; every
 * obelisk of 0.2 has power 100, so 2%); several obelisks do not add up (the largest share counts); a flask that is full is
 * drained like any other. Nothing here is a spend: no price, no tier, no weak flag of its own, no lock, no Ether noise, and the
 * loss goes into ManaStats as drained (ManaService.leak), never as spent.
 * <p>
 * Not drained: creative and spectator players; the owner of the Гул Земли while his shovel is in the main hand («могильщик»,
 * the off hand does not count); anyone an exemption names (the seam of the Свеча's quiet circle, 0.6.7, and of the Поминки rite,
 * 0.4.9: they add exemptions here). The radius is measured in 3D from the player's feet to the centre of the lower block of the
 * obelisk, inclusive.
 * <p>
 * No text is said. When a player who was outside every draining radius is inside one, at most once per 60 seconds per player, he
 * alone hears a low respawn-anchor hum and sees a short trail of soul motes flow from him toward the obelisk (DrainEffect). The numbers are in power_rules.json (obelisk.drain_radius, obelisk.drain_share_by_power,
 * obelisk.drain_period). The task is registered after the Ether's own, so it runs after the accrual of the same tick.
 */
public final class ObeliskDrain {
	// The passive of the Гул Земли that stops the drain while the shovel is in the main hand
	public static final Identifier GRAVEDIGGER = Veldar.id("gravedigger");
	// Between two entry effects for one player: 60 seconds
	public static final long LINE_WINDOW_TICKS = 1200;
	// The trail: motes from the chest toward the obelisk's centre, spread over the first stretch of the line (at most this far)
	public static final int TRAIL_MOTES = 5;
	public static final double TRAIL_LENGTH = 3.0;

	/** Names the players a given obelisk does not drain (Свеча, Поминки). Asked for every player in its radius, every pass. */
	@FunctionalInterface
	public interface Exemption {
		boolean exempt(ServerPlayer player, Grave grave);
	}

	/** What the player alone gets on entering: the sound and the trail. center is the middle of the obelisk's lower block. */
	@FunctionalInterface
	public interface DrainEffect {
		void play(ServerPlayer player, Vec3 center);
	}

	private static final class Presence {
		boolean inside;
		long lastLine = Long.MIN_VALUE;
	}

	private static final List<Exemption> EXEMPTIONS = new CopyOnWriteArrayList<>();
	private static final Map<UUID, Presence> PRESENCE = new HashMap<>();
	private static volatile ToLongFunction<MinecraftServer> clock = MinecraftServer::getTickCount;
	private static volatile DrainEffect effect = ObeliskDrain::playEffect;

	private ObeliskDrain() {
	}

	public static void init() {
		// Every tick, so that the period of the rules (a data file) is read when it runs, not when the task is registered
		VeldarScheduler.every(1, "obelisk drain", server -> {
			if (server.getTickCount() % PowerTables.server().rules().obeliskDrainPeriod() == 0) pass(server);
		});
		ServerPlayerEvents.LEAVE.register(player -> PRESENCE.remove(player.getUUID()));
		ServerLifecycleEvents.SERVER_STOPPED.register(server -> PRESENCE.clear());
		ServerLifecycleEvents.SERVER_STARTING.register(server -> PRESENCE.clear());
	}

	public static void addExemption(Exemption exemption) {
		EXEMPTIONS.add(exemption);
	}

	/** Tests: the exemption put back out. */
	public static void removeExemption(Exemption exemption) {
		EXEMPTIONS.remove(exemption);
	}

	// Replaces the clock of the entry window (the tick count by default), for tests; returns the one that was there
	public static ToLongFunction<MinecraftServer> setClock(@Nullable ToLongFunction<MinecraftServer> replacement) {
		ToLongFunction<MinecraftServer> before = clock;
		clock = replacement != null ? replacement : MinecraftServer::getTickCount;
		return before;
	}

	// Replaces the effect (null: the real one), for tests; returns the one that was there
	public static DrainEffect setEffect(@Nullable DrainEffect replacement) {
		DrainEffect before = effect;
		effect = replacement != null ? replacement : ObeliskDrain::playEffect;
		return before;
	}

	/** One pass over every online player now, whatever the tick (the scheduler calls it once per period). */
	public static void pass(MinecraftServer server) {
		pass(server, server.getPlayerList().getPlayers());
	}

	/** One pass over these players only (tests: the other players of a parallel test are not touched). */
	public static void pass(MinecraftServer server, Collection<ServerPlayer> players) {
		PowerRules rules = PowerTables.server().rules();
		for (ServerPlayer player : players) {
			try {
				pass(server, player, rules);
			} catch (RuntimeException e) {
				Veldar.LOGGER.error("[Veldar] тяга обелиска: проход для {} упал", player.getPlainTextName(), e);
			}
		}
	}

	private static void pass(MinecraftServer server, ServerPlayer player, PowerRules rules) {
		Grave source = strongest(player, rules);
		double share = source != null ? shareOf(source, rules) : 0.0;
		Presence presence = PRESENCE.computeIfAbsent(player.getUUID(), id -> new Presence());
		if (share <= 0.0) {
			presence.inside = false;
			return;
		}
		if (!presence.inside) {
			presence.inside = true;
			long now = clock.applyAsLong(server);
			if (presence.lastLine == Long.MIN_VALUE || now - presence.lastLine >= LINE_WINDOW_TICKS || now < presence.lastLine) {
				presence.lastLine = now;
				BlockPos at = source.getLocation().blockPos();
				effect.play(player, new Vec3(at.getX() + 0.5, at.getY() + 0.5, at.getZ() + 0.5));
			}
		}
		ManaService.leak(player, amountCenti(share, ManaRules.reserve(player), rules.obeliskDrainPeriod()));
	}

	/**
	 * The share of the reserve this player loses per second now: the largest over the obelisks that drain him, 0 when none does
	 * (or he is exempt from all of them).
	 */
	public static double share(ServerPlayer player, PowerRules rules) {
		Grave source = strongest(player, rules);
		return source != null ? shareOf(source, rules) : 0.0;
	}

	// The obelisk with the largest share that drains this player (the first found on a tie), or null when none does
	private static @Nullable Grave strongest(ServerPlayer player, PowerRules rules) {
		if (!player.isAlive() || player.isCreative() || player.isSpectator()) return null;
		double best = 0.0;
		Grave found = null;
		boolean checkedDigger = false;
		boolean digger = false;
		for (Grave grave : GravesApi.getGravesNear(player.level().dimension().identifier(), player.getX(), player.getY(), player.getZ(),
				rules.obeliskDrainRadius())) {
			double share = shareOf(grave, rules);
			if (share <= best) continue;
			if (!checkedDigger) {
				digger = gravedigger(player);
				checkedDigger = true;
			}
			if (digger || exempt(player, grave)) continue;
			best = share;
			found = grave;
		}
		return found;
	}

	// The real effect: to this player only (a packet to him, not a broadcast), cheap: one sound, one particle call
	private static void playEffect(ServerPlayer player, Vec3 center) {
		player.connection.send(new ClientboundSoundPacket(BuiltInRegistries.SOUND_EVENT.wrapAsHolder(SoundEvents.RESPAWN_ANCHOR_AMBIENT), SoundSource.AMBIENT,
			player.getX(), player.getY(), player.getZ(), 0.35F, 0.5F, player.getRandom().nextLong()));
		if (!(player.level() instanceof ServerLevel level)) return;
		Vec3 from = new Vec3(player.getX(), player.getY() + player.getBbHeight() * 0.7, player.getZ());
		Vec3 line = center.subtract(from);
		double distance = line.length();
		if (distance < 1.0E-3) return;
		Vec3 step = line.scale(1.0 / distance);
		double length = Math.min(distance, TRAIL_LENGTH);
		// The trail starts a little ahead of the camera: a mote right at the eyes fills the screen
		double start = Math.min(1.0, length * 0.3);
		for (int i = 1; i <= TRAIL_MOTES; i++) {
			Vec3 at = from.add(step.scale(start + (length - start) * i / TRAIL_MOTES));
			// Count 0: the offsets are the direction of travel, scaled by the speed
			level.sendParticles(player, ParticleTypes.SOUL, false, true, at.x, at.y, at.z, 0, step.x, step.y, step.z, 0.08);
		}
	}

	/** The share an obelisk drains by its power band: 100-67 the first entry, 66-34 the second, 33-1 the third, 0 none. */
	public static double shareOf(Grave grave, PowerRules rules) {
		int power = grave.getPower();
		if (power <= 0 || grave.getState() == GraveState.MEMORIAL) return 0.0;
		List<Double> shares = rules.obeliskDrainShares();
		return power >= 67 ? shares.get(0) : power >= 34 ? shares.get(1) : shares.get(2);
	}

	/** Hundredths of Ether per pass: share x reserve per second, over the period, rounded down (a hundredth is the smallest unit). */
	public static int amountCenti(double share, int reserve, int periodTicks) {
		return (int) Math.floor(share * reserve * 100.0 * periodTicks / 20.0 + 1.0E-9);
	}

	/** «Могильщик»: the master shovel in the main hand. The off hand never sounds a power (the loadout holds the main hand and the armor). */
	public static boolean gravedigger(ServerPlayer player) {
		LoadoutEntry entry = LoadoutService.sounding(player, GRAVEDIGGER);
		return entry != null && entry.slot() == PowerSlot.MAINHAND;
	}

	private static boolean exempt(ServerPlayer player, Grave grave) {
		for (Exemption exemption : EXEMPTIONS) {
			if (exemption.exempt(player, grave)) return true;
		}
		return false;
	}
}
