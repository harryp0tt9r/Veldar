package dev.veldar.protect;

import java.util.Set;

import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.Vec3;

import dev.veldar.Veldar;
import dev.veldar.artifact.Artifacts;
import dev.veldar.item.VeldarItems;
import dev.veldar.text.AdminChannel;
import dev.veldar.text.Texts;

/**
 * A protected stack that falls into the void comes back (P15, VLD-064, D11): Entity.onBelowWorld would only discard the
 * item entity (EntityMixin). It goes to the world's respawn point, one block above the highest motion-blocking block
 * (leaves left out), from any dimension, and the admins are told. 26.3 keeps the respawn point with its dimension (the
 * overworld unless set elsewhere); a cross-dimension move inside the entity's tick is what vanilla portals do too.
 */
public final class VoidRescue {
	private VoidRescue() {
	}

	/**
	 * Where a rescued stack lands: the respawn point's column, one block above its surface. 26.3 keeps no spawn chunks
	 * loaded, and the level reads an unloaded column as its floor (Level.getHeight gives getMinY), so the column's chunk
	 * is loaded first (a synchronous load on the server thread, as the end gateway does for its exit).
	 */
	public static Vec3 target(MinecraftServer server) {
		ServerLevel level = server.findRespawnDimension();
		BlockPos spawn = server.getRespawnData().pos();
		LevelChunk chunk = level.getChunk(SectionPos.blockToSectionCoord(spawn.getX()), SectionPos.blockToSectionCoord(spawn.getZ()));
		// The chunk's height is the top block; the level's (getHeightmapPos) is the free block above it
		int free = chunk.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, spawn.getX() & 15, spawn.getZ() & 15) + 1;
		return new Vec3(spawn.getX() + 0.5, free + 1, spawn.getZ() + 0.5);
	}

	// True when the item was protected and moved
	public static boolean rescue(ItemEntity item) {
		if (!(item.level() instanceof ServerLevel from) || !Protection.needsKeeping(item.getItem())) return false;
		MinecraftServer server = from.getServer();
		ServerLevel to = server.findRespawnDimension();
		Vec3 at = target(server);
		BlockPos lost = item.blockPosition();
		item.setDeltaMovement(Vec3.ZERO);
		if (to == from) {
			item.teleportTo(at.x, at.y, at.z);
		} else if (!item.teleportTo(to, at.x, at.y, at.z, Set.of(), item.getYRot(), item.getXRot(), false)) {
			return false;
		}
		ItemStack carrier = item.getItem();
		// A shulker box item: the admins are told of the master inside, not of the box
		ItemStack inside = Protection.isProtected(carrier) ? null : Protection.carried(carrier);
		ItemStack stack = inside != null ? inside : carrier;
		Component message = stack.is(VeldarItems.LAST_HEARTH)
			? Component.translatable(Texts.ADMIN_VOID_RESCUE_HEARTH)
			: Component.translatable(Texts.ADMIN_VOID_RESCUE, Artifacts.masterId(stack).map(Texts::master).orElseGet(stack::getHoverName));
		Veldar.LOGGER.info("[Veldar] {} поднята из пустоты: {} {} -> {} {}", stack.getHoverName().getString(), from.dimension().identifier(), lost,
			to.dimension().identifier(), BlockPos.containing(at));
		// One report per item entity and window: on a world with no ground there the stack would fall again and again
		AdminChannel.sendThrottled(server, "void:" + item.getUUID(), AdminChannel.REPORT_WINDOW, message);
		return true;
	}
}
