package dev.veldar.hearth;

import java.util.UUID;

import org.jspecify.annotations.Nullable;

import net.minecraft.core.GlobalPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

import dev.veldar.access.AccessService;
import dev.veldar.artifact.Artifacts;
import dev.veldar.channel.PersonalAnchor;
import dev.veldar.data.HearthData;
import dev.veldar.data.VeldarAttachments;
import dev.veldar.item.VeldarBlocks;
import dev.veldar.item.VeldarItems;
import dev.veldar.net.LodestarRoutesPayload;
import dev.veldar.net.LodestarRoutesPayload.Route;
import dev.veldar.net.LodestarRoutesRequestPayload;

public final class HearthRoutes {
	private HearthRoutes() {
	}

	static boolean canView(ServerPlayer player, UUID instance) {
		if (!player.isAlive() || player.isSpectator()) return false;
		var stack = player.getMainHandItem();
		var data = Artifacts.data(stack);
		return stack.is(VeldarItems.LODESTAR) && data != null && instance.equals(data.instance())
			&& AccessService.canUse(player, stack).granted();
	}

	public static @Nullable LodestarRoutesPayload view(ServerPlayer player, LodestarRoutesRequestPayload request) {
		if (!canView(player, request.instance())) return null;
		MinecraftServer server = player.level().getServer();
		var names = player.getAttachedOrElse(VeldarAttachments.HEARTH_NAMES, HearthNames.EMPTY);
		var points = HearthData.get(server).personal(player.getUUID()).stream().map(PersonalAnchor.Binding::point)
			.filter(point -> listed(server, point)).toList();
		int size = LodestarRoutesPayload.PAGE_SIZE;
		int pageCount = points.isEmpty() ? 1 : (points.size() - 1) / size + 1;
		int page = Math.clamp(request.page(), 0, pageCount - 1);
		int first = page * size;
		int end = first + Math.min(size, points.size() - first);
		var personal = points.subList(first, end).stream().map(point -> new Route(point, names.name(true, point))).toList();
		var home = HearthService.point(server).filter(point -> listed(server, point))
			.map(point -> new Route(point, names.name(false, point)));
		return new LodestarRoutesPayload(request.instance(), request.page(), page, pageCount,
			PersonalAnchor.available(player, player.getMainHandItem()), home, personal);
	}

	// Browsing does not load chunks. Travel and naming verify that a registered Hearth still stands.
	private static boolean listed(MinecraftServer server, GlobalPos point) {
		var level = server.getLevel(point.dimension());
		if (level == null || !level.isInWorldBounds(point.pos())) return false;
		var chunk = level.getChunkSource().getChunkNow(point.pos().getX() >> 4, point.pos().getZ() >> 4);
		return chunk == null || chunk.getBlockState(point.pos()).is(VeldarBlocks.LAST_HEARTH);
	}
}
