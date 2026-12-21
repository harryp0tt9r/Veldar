package dev.veldar.channel;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

import net.minecraft.core.BlockPos;
import net.minecraft.core.GlobalPos;
import net.minecraft.network.protocol.game.ClientboundSoundPacket;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.gameevent.GameEvent;
import net.minecraft.world.phys.Vec3;

import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;

import dev.veldar.fx.VeldarSound;
import dev.veldar.fx.Mote;
import dev.veldar.Veldar;
import dev.veldar.combat.Bulwark;
import dev.veldar.combat.CombatClock;
import dev.veldar.item.VeldarBlocks;
import dev.veldar.power.EffectResult;
import dev.veldar.power.PowerContext;
import dev.veldar.power.PowerEffect;
import dev.veldar.power.PowerEffects;
import dev.veldar.scheduler.VeldarScheduler;
import dev.veldar.sign.Sign;
import dev.veldar.sign.SignService;

public final class Flare implements PowerEffect {
	public static final Identifier POWER = Veldar.id("flare");
	private static final Identifier GATHER = POWER.withSuffix("_gather");
	private static final Identifier ALARM = POWER.withSuffix("_alarm");
	private static final Identifier ANCHOR = POWER.withSuffix("_anchor");
	private static final int SOUND_REACH = 192;
	private static final int DIRECTION_TICKS = 1200;
	private static final int PILLAR_TICKS = 80;
	private static final Mote WHITE = Mote.Shape.FACET.of(0xFFFDF4, 1.65F);
	private static final Mote AMETHYST = Mote.Shape.FACET.of(0xB57BFF, 1.35F);
	private static final Mote MARKER = Mote.Shape.FACET.of(0xD1A6FF, .52F);
	private static final Map<UUID, Direction> DIRECTIONS = new HashMap<>();
	private static final Map<UUID, Pillar> PILLARS = new HashMap<>();

	private record Direction(ResourceKey<Level> world, UUID caller, @Nullable GlobalPos anchor, long end) {
	}

	private record Pillar(ResourceKey<Level> world, Vec3 base, long started, boolean alarm, List<UUID> listeners) {
	}

	private Flare() {
	}

	public static void init() {
		PowerEffects.register(POWER, new Flare());
		VeldarScheduler.every(5, "flare", Flare::tick);
		ServerPlayConnectionEvents.DISCONNECT.register((handler, server) -> {
			UUID owner = handler.player.getUUID();
			DIRECTIONS.remove(owner);
			PILLARS.remove(owner);
		});
		ServerLifecycleEvents.SERVER_STOPPED.register(server -> {
			DIRECTIONS.clear();
			PILLARS.clear();
		});
	}

	@Override
	public boolean showsPressSign() {
		return true;
	}

	@Override
	public EffectResult apply(PowerContext ctx) {
		ServerPlayer caller = ctx.player();
		ServerLevel level = caller.level();
		long now = level.getGameTime();
		boolean alarm = caller.isShiftKeyDown() || caller.getLastDamageSource(100) != null
			|| !level.getEntitiesOfClass(Mob.class, caller.getBoundingBox().inflate(24),
				mob -> mob instanceof Enemy && mob.getTarget() instanceof ServerPlayer && mob.distanceToSqr(caller) <= 24 * 24).isEmpty();
		List<ServerPlayer> listeners = level.players().stream().filter(other -> other.distanceToSqr(caller) <= SOUND_REACH * SOUND_REACH
			&& Bulwark.allies(caller, other)).toList();
		float gatherReach = ctx.power().param("flare_gather_reach", SOUND_REACH);
		List<ServerPlayer> distantAllies = alarm || gatherReach <= SOUND_REACH ? List.of() : level.players().stream()
			.filter(other -> other.distanceToSqr(caller) > SOUND_REACH * SOUND_REACH
				&& other.distanceToSqr(caller) <= gatherReach * gatherReach
				&& Bulwark.allies(caller, other) && !CombatClock.inCombat(other)).toList();
		if (listeners.isEmpty() && distantAllies.isEmpty()) {
			PersonalAnchor.Binding binding = PersonalAnchor.selected(caller, ctx.stack());
			if (binding == null || !validAnchor(level, binding.point(), true)) return EffectResult.refused();
			DIRECTIONS.put(caller.getUUID(), new Direction(level.dimension(), caller.getUUID(), binding.point(), now + DIRECTION_TICKS));
			SignService.set(caller, ANCHOR, DIRECTION_TICKS, DIRECTION_TICKS, Sign.NO_NUMBER);
			return EffectResult.success();
		}

		Vec3 origin = caller.position();
		PILLARS.put(caller.getUUID(), new Pillar(level.dimension(), origin, now, alarm, listeners.stream().map(ServerPlayer::getUUID).toList()));
		SignService.remove(caller, alarm ? GATHER : ALARM);
		SignService.set(caller, alarm ? ALARM : GATHER, PILLAR_TICKS, PILLAR_TICKS, Sign.NO_NUMBER);
		pillar(level, origin, AMETHYST);
		level.gameEvent(GameEvent.INSTRUMENT_PLAY, origin, GameEvent.Context.of(caller));
		for (ServerPlayer ally : listeners) {
			note(ally, origin, alarm ? 1.08F : .95F);
			if (!alarm && !CombatClock.inCombat(ally)) {
				gather(ally, caller, now);
			} else if (alarm) {
				Direction previous = DIRECTIONS.get(ally.getUUID());
				if (previous != null && previous.anchor() == null && previous.caller().equals(caller.getUUID())) {
					DIRECTIONS.remove(ally.getUUID());
					SignService.remove(ally, GATHER);
				}
				SignService.set(ally, ALARM, PILLAR_TICKS, PILLAR_TICKS, Sign.NO_NUMBER);
			}
		}
		for (ServerPlayer ally : distantAllies) gather(ally, caller, now);
		return EffectResult.success();
	}

	private static void gather(ServerPlayer ally, ServerPlayer caller, long now) {
		DIRECTIONS.put(ally.getUUID(), new Direction(caller.level().dimension(), caller.getUUID(), null, now + DIRECTION_TICKS));
		SignService.remove(ally, ANCHOR);
		SignService.remove(ally, ALARM);
		SignService.set(ally, GATHER, DIRECTION_TICKS, DIRECTION_TICKS, Sign.NO_NUMBER);
	}

	private static boolean validAnchor(ServerLevel level, GlobalPos anchor, boolean initialCheck) {
		BlockPos pos = anchor.pos();
		if (!level.dimension().equals(anchor.dimension()) || !level.isInWorldBounds(pos)) return false;
		if (initialCheck) return level.getChunkAt(pos).getBlockState(pos).is(VeldarBlocks.LAST_HEARTH);
		// The first press verified the block. Continue the bearing while that chunk sleeps.
		return !level.hasChunkAt(pos) || level.getBlockState(pos).is(VeldarBlocks.LAST_HEARTH);
	}

	private static void tick(MinecraftServer server) {
		PILLARS.values().removeIf(active -> {
			ServerLevel level = server.getLevel(active.world());
			if (level == null) return true;
			long age = level.getGameTime() - active.started();
			if (age >= PILLAR_TICKS) return true;
			if (level.hasChunkAt(BlockPos.containing(active.base()))) pillar(level, active.base(), WHITE);
			if (age >= 10 && age < 15 || active.alarm() && age >= 20 && age < 25) {
				for (UUID id : active.listeners()) {
					ServerPlayer ally = server.getPlayerList().getPlayer(id);
					if (ally != null && ally.level() == level && ally.distanceToSqr(active.base()) <= SOUND_REACH * SOUND_REACH) {
						note(ally, active.base(), active.alarm() ? age < 15 ? .91F : .75F : 1.20F);
					}
				}
			}
			return false;
		});
		DIRECTIONS.entrySet().removeIf(entry -> {
			ServerPlayer viewer = server.getPlayerList().getPlayer(entry.getKey());
			if (viewer == null) return true;
			Direction direction = entry.getValue();
			Vec3 target = target(viewer, direction);
			if (target == null) {
				SignService.remove(viewer, direction.anchor() == null ? GATHER : ANCHOR);
				return true;
			}
			arrow(viewer, target);
			return false;
		});
	}

	private static @Nullable Vec3 target(ServerPlayer viewer, Direction direction) {
		ServerLevel level = viewer.level();
		if (!viewer.isAlive() || viewer.isSpectator() || !level.dimension().equals(direction.world())
			|| level.getGameTime() >= direction.end()) return null;
		GlobalPos anchor = direction.anchor();
		if (anchor != null) {
			var selected = PersonalAnchor.selected(viewer, viewer.getMainHandItem());
			return selected != null && anchor.equals(selected.point()) && validAnchor(level, anchor, false) ? Vec3.atCenterOf(anchor.pos()) : null;
		}
		ServerPlayer caller = level.getServer().getPlayerList().getPlayer(direction.caller());
		return caller != null && caller.isAlive() && caller.level() == level && Bulwark.allies(caller, viewer)
			&& !CombatClock.inCombat(viewer) ? caller.getEyePosition() : null;
	}

	private static void note(ServerPlayer player, Vec3 origin, float pitch) {
		player.connection.send(new ClientboundSoundPacket(VeldarSound.HEARTH_FLARE.holder(),
			SoundSource.PLAYERS, origin.x, origin.y, origin.z, 12, pitch, player.getRandom().nextLong()));
	}

	private static void pillar(ServerLevel level, Vec3 base, Mote dust) {
		for (int i = 0; i <= 16; i++) {
			level.sendParticles(dust, true, false, base.x, base.y + i, base.z, 3, .12, .18, .12, 0);
		}
	}

	/** A near-eye chevron points along the horizontal bearing, including when the target is behind the viewer. */
	private static void arrow(ServerPlayer viewer, Vec3 target) {
		Vec3 forward = Vec3.directionFromRotation(0, viewer.getYRot());
		Vec3 right = new Vec3(-forward.z, 0, forward.x);
		Vec3 bearing = target.subtract(viewer.position()).multiply(1, 0, 1).normalize();
		if (bearing.lengthSqr() < .01) return;
		Vec3 look = viewer.getLookAngle();
		Vec3 up = right.cross(look);
		Vec3 direction = right.scale(bearing.dot(right)).add(up.scale(bearing.dot(forward)));
		Vec3 side = right.scale(-bearing.dot(forward)).add(up.scale(bearing.dot(right)));
		Vec3 center = viewer.getEyePosition().add(look.scale(1.45)).add(up.scale(.13));
		particle(viewer, center.add(direction.scale(.20)));
		particle(viewer, center.add(direction.scale(.065)).add(side.scale(.085)));
		particle(viewer, center.add(direction.scale(.065)).add(side.scale(-.085)));
		particle(viewer, center.subtract(direction.scale(.075)).add(side.scale(.17)));
		particle(viewer, center.subtract(direction.scale(.075)).add(side.scale(-.17)));
	}

	private static void particle(ServerPlayer player, Vec3 at) {
		player.level().sendParticles(player, MARKER, true, false, at.x, at.y, at.z, 1, 0, 0, 0, 0);
	}
}
