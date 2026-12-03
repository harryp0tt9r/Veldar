package dev.veldar.grave;

import java.util.Set;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.damagesource.DamageTypes;
import net.minecraft.world.entity.LivingEntity;

import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;

import eu.pb4.graves.GravesApi;

import dev.veldar.Veldar;

/**
 * A death in the void stands the obelisk on ground (docs/MASTER_POWERS.md «Что появляется», docs/dev/MASTER_POWERS.md «Glue»):
 * in its own ALLOW_DEATH node, ahead of the death itself, a player who takes the void's damage is moved to his last solid ground
 * in the same dimension (LastGround). Nothing can save an out_of_world death (DeathSaves never tries, the totem check refuses
 * what bypasses invulnerability), so the move is always followed by die(), and die() makes the obelisk where he now stands.
 * <p>
 * It moves only: a damage of that type (a /damage command, a test) while he is above the level's floor moves nobody; a death
 * that makes no obelisk (keepInventory on, nothing on him) moves nobody; a creative player is moved too (DeathSaves leaves
 * creative players alone, which is why this is a node of its own). The death message stays vanilla. VoidRescue stays as the
 * second net for the master stacks that fall out of the world as items.
 */
public final class VoidMove {
	private VoidMove() {
	}

	public static void init() {
		ServerLivingEntityEvents.ALLOW_DEATH.register(VoidMove::allowDeath);
	}

	// Never cancels the death: only changes where it happens
	static boolean allowDeath(LivingEntity entity, DamageSource source, float amount) {
		if (!(entity instanceof ServerPlayer player) || !source.is(DamageTypes.FELL_OUT_OF_WORLD)) return true;
		try {
			moveToGround(player);
		} catch (RuntimeException e) {
			// A failed move is no reason to refuse the death: the obelisk's own ladder finds the last ground as well
			Veldar.LOGGER.error("[Veldar] перенос {} из пустоты не удался", player.getPlainTextName(), e);
		}
		return true;
	}

	private static void moveToGround(ServerPlayer player) {
		ServerLevel level = player.level();
		if (player.getY() >= level.getMinY()) return;
		if (!GravesApi.wouldCreateGrave(player)) return;
		BlockPos ground = LastGround.resolve(player, level);
		if (ground == null) {
			Veldar.LOGGER.info("[Veldar] {} погиб в пустоте, твёрдой земли нет: обелиск встанет по обычному поиску места", player.getPlainTextName());
			return;
		}
		move(player, level, ground);
	}

	/** Puts the player on the cell (its centre, feet in it) and takes the speed of the fall out of him. */
	public static void move(ServerPlayer player, ServerLevel level, BlockPos cell) {
		BlockPos from = player.blockPosition();
		player.teleportTo(level, cell.getX() + 0.5, cell.getY(), cell.getZ() + 0.5, Set.of(), player.getYRot(), player.getXRot(), true);
		player.setDeltaMovement(0.0, 0.0, 0.0);
		player.resetFallDistance();
		Veldar.LOGGER.info("[Veldar] {} погиб в пустоте ({}), перенесён на последнюю землю: {} {}", player.getPlainTextName(), from.toShortString(),
			level.dimension().identifier(), cell.toShortString());
	}
}
