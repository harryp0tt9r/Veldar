package dev.veldar.channel;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Relative;
import net.minecraft.world.phys.Vec3;

import dev.veldar.fx.Mote;
import dev.veldar.Veldar;
import dev.veldar.combat.CombatClock;
import dev.veldar.mana.ManaService;
import dev.veldar.power.Powers;
import dev.veldar.sign.Sign;
import dev.veldar.sign.SignIds;
import dev.veldar.sign.SignService;

final class GuideParty {
	private static final net.minecraft.resources.Identifier POWER = Veldar.id("guide");
	private static final int INVITE_RADIUS = 6;
	private static final int TRAVEL_RADIUS = 4;
	private static final int SNEAK_TICKS = 30;
	private static final int MAX_COMPANIONS = 3;
	private static final int ADDED_TICKS = 10;
	private static final int MAX_TICKS = 80;
	private static final Mote DUST = Mote.Shape.FACET.of(HearthPath.AMETHYST, 1.15F);
	private static final Map<UUID, Channel> TRAVELLERS = new HashMap<>();

	private static final class Candidate {
		final ServerPlayer player;
		boolean invitedWhileStanding;
		int sneak;

		Candidate(ServerPlayer player) {
			this.player = player;
			invitedWhileStanding = !player.isShiftKeyDown();
		}
	}

	private final List<Candidate> invited = new ArrayList<>();
	private final List<ServerPlayer> companions = new ArrayList<>();
	private final int baseDuration;

	GuideParty(int baseDuration) {
		this.baseDuration = baseDuration;
	}

	void started(Channel channel) {
		ServerPlayer guide = channel.player();
		for (ServerPlayer other : channel.level().players()) {
			if (!eligible(channel, other, guide.position(), INVITE_RADIUS)) continue;
			invited.add(new Candidate(other));
			SignService.set(other, Veldar.id("hearth_invite"), baseDuration, baseDuration, Sign.NO_NUMBER);
		}
		invited.sort(Comparator.comparingDouble(candidate -> candidate.player.distanceToSqr(guide)));
	}

	void tick(Channel channel) {
		ServerPlayer guide = channel.player();
		Vec3 from = guide.position();
		boolean changed = false;
		for (Iterator<ServerPlayer> it = companions.iterator(); it.hasNext();) {
			ServerPlayer other = it.next();
			if (TRAVELLERS.get(other.getUUID()) == channel && other.isShiftKeyDown() && eligible(channel, other, from, TRAVEL_RADIUS)) continue;
			it.remove();
			release(channel, other);
			changed = true;
		}
		for (Candidate candidate : invited) {
			ServerPlayer other = candidate.player;
			if (!other.isShiftKeyDown()) candidate.invitedWhileStanding = true;
			if (!candidate.invitedWhileStanding || !other.isShiftKeyDown() || !eligible(channel, other, from, TRAVEL_RADIUS)) {
				candidate.sneak = 0;
				continue;
			}
			candidate.sneak = Math.min(SNEAK_TICKS, candidate.sneak + 1);
			if (candidate.sneak < SNEAK_TICKS || companions.size() >= MAX_COMPANIONS || companions.contains(other)
				|| TRAVELLERS.putIfAbsent(other.getUUID(), channel) != null) continue;
			companions.add(other);
			changed = true;
			SignService.remove(other, Veldar.id("hearth_invite"));
			SignService.set(other, SignIds.GUIDE_FOLLOWING, MAX_TICKS, MAX_TICKS - channel.age() + 1, Sign.NO_NUMBER);
		}
		if (changed) {
			channel.setDuration(Math.max(baseDuration, Math.min(MAX_TICKS, baseDuration + companions.size() * ADDED_TICKS)));
			SignService.set(guide, HearthPath.POWER, channel.duration(), channel.duration() - channel.age(),
				companions.isEmpty() ? Sign.NO_NUMBER : companions.size());
		}
		if (channel.age() % 4 == 0) {
			for (ServerPlayer other : companions) {
				channel.level().sendParticles(DUST, other.getX(), other.getY() + 0.9, other.getZ(),
					3 + 2 * (channel.age() / 20), 0.15, 0.6, 0.15, 0.015);
			}
		}
	}

	private static boolean eligible(Channel channel, ServerPlayer other, Vec3 from, int radius) {
		return other != channel.player() && other.level() == channel.level() && other.isAlive() && !other.isRemoved() && !other.isSpectator()
			&& other.distanceToSqr(from) <= radius * radius && !CombatClock.inCombat(other) && !ChannelService.running(other);
	}

	static void interrupted(ServerPlayer companion) {
		Channel channel = TRAVELLERS.get(companion.getUUID());
		if (channel != null) ChannelService.end(channel.player(), ChannelService.Reason.DAMAGE);
	}

	static void leaving(ServerPlayer companion) {
		Channel channel = TRAVELLERS.remove(companion.getUUID());
		if (channel != null) SignService.remove(companion, SignIds.GUIDE_FOLLOWING);
	}

	static void clear() {
		TRAVELLERS.clear();
	}

	void ended(Channel channel) {
		for (Candidate candidate : invited) SignService.remove(candidate.player, Veldar.id("hearth_invite"));
		for (ServerPlayer companion : companions) release(channel, companion);
		companions.clear();
	}

	private static void release(Channel channel, ServerPlayer companion) {
		if (TRAVELLERS.remove(companion.getUUID(), channel)) SignService.remove(companion, SignIds.GUIDE_FOLLOWING);
	}

	void carry(Channel channel, BlockPos hearth, Vec3 from) {
		ServerPlayer guide = channel.player();
		ServerLevel level = channel.level();
		var grant = Powers.masterGrants(Veldar.id("lodestar")).stream().filter(candidate -> candidate.power().equals(POWER))
			.findFirst();
		if (grant.isEmpty()) return;
		int price = ManaService.cost(guide, grant.orElseThrow()) * 100;
		int xp = Powers.def(POWER).map(power -> Math.max(0, Math.round(power.param("xp", 30)))).orElse(30);
		List<BlockPos> reserved = new ArrayList<>();
		for (ServerPlayer companion : companions) {
			if (!companion.isShiftKeyDown() || TRAVELLERS.get(companion.getUUID()) != channel
				|| !eligible(channel, companion, from, TRAVEL_RADIUS) || experience(guide) < xp) continue;
			BlockPos target = safeRingCell(level, hearth, companion, reserved);
			if (target == null) continue;
			var payment = ManaService.payPower(guide, price, POWER);
			if (payment == null) continue;
			companion.stopRiding();
			boolean arrived = companion.teleportTo(level, target.getX() + 0.5, target.getY(), target.getZ() + 0.5, Relative.ROTATION, 0, 0, true);
			if (!arrived) {
				ManaService.refund(guide, payment, POWER);
				continue;
			}
			guide.giveExperiencePoints(-xp);
			companion.resetFallDistance();
			HearthPath.flash(level, companion.position());
			SignService.set(companion, Veldar.id("hearth_arrived"), 30, 30, Sign.NO_NUMBER);
			reserved.add(target);
		}
	}

	private static BlockPos safeRingCell(ServerLevel level, BlockPos hearth, ServerPlayer companion, List<BlockPos> reserved) {
		for (int radius : new int[]{2, 3, 1}) {
			for (Direction direction : Direction.Plane.HORIZONTAL) {
				for (int vertical : new int[]{1, 0, -1, 2}) {
					BlockPos feet = hearth.relative(direction, radius).offset(0, vertical, 0);
					if (reserved.contains(feet) || !level.hasChunkAt(feet)
						|| HearthPath.arrivalObstruction(level, feet) != null || !level.getFluidState(feet).isEmpty()
						|| !level.getFluidState(feet.above()).isEmpty() || !level.getFluidState(feet.below()).isEmpty()
						|| companion.getType().isBlockDangerous(level.getBlockState(feet))
						|| companion.getType().isBlockDangerous(level.getBlockState(feet.above()))
						|| companion.getType().isBlockDangerous(level.getBlockState(feet.below()))
						|| !level.getBlockState(feet.below()).isFaceSturdy(level, feet.below(), Direction.UP)) continue;
					Vec3 at = Vec3.atBottomCenterOf(feet);
					var destination = companion.getBoundingBox().move(at.subtract(companion.position()));
					if (!level.noCollision(companion, destination) || !level.getEntities(companion, destination, entity -> entity instanceof ServerPlayer).isEmpty()) continue;
					return feet;
				}
			}
		}
		return null;
	}

	private static long experience(ServerPlayer player) {
		long level = player.experienceLevel;
		long stored = level <= 16 ? level * level + 6 * level
			: level <= 31 ? (5 * level * level - 81 * level + 720) / 2
				: (9 * level * level - 325 * level + 4440) / 2;
		return stored + Math.round(player.experienceProgress * player.getXpNeededForNextLevel());
	}
}
