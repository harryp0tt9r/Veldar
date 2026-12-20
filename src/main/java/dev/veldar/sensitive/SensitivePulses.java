package dev.veldar.sensitive;

import java.util.UUID;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import dev.veldar.power.PowerContext;

/** Gameplay pulses originate from committed active powers on the server thread. */
public final class SensitivePulses {
	private static final int WEAK_RANGE = 9;
	private static final int STRONG_RANGE = 16;
	private static final int STRONG_ETHER = 10;

	private SensitivePulses() {
	}

	public static void committed(PowerContext context, int ether) {
		ServerPlayer player = context.player();
		committed(player, player.level(), player.position(), ether);
	}

	/** The origin can differ from the caster's current position after a movement power. */
	public static void committed(ServerPlayer player, ServerLevel level, Vec3 origin, int ether) {
		if (!player.isSpectator()) emit(level, origin, player.getUUID(), ether >= STRONG_ETHER);
	}

	public static void emit(ServerLevel level, Vec3 origin, UUID caster, boolean strong) {
		int range = strong ? STRONG_RANGE : WEAK_RANGE;
		for (SensitiveMob mob : level.getEntitiesOfClass(SensitiveMob.class, new AABB(origin, origin).inflate(FolderCombat.AWARENESS),
				mob -> mob.isAlive() && mob.distanceToSqr(origin) <= (mob.kind() == SensitiveKind.FOLDER
					? FolderCombat.AWARENESS * FolderCombat.AWARENESS : range * range))) {
			mob.hear(origin, caster, strong);
		}
	}
}
