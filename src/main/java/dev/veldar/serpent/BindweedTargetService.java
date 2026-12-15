package dev.veldar.serpent;

import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.Items;

import dev.veldar.data.VeldarAttachments;
import dev.veldar.net.BindweedTargetRequestPayload;
import dev.veldar.net.BindweedTargetViewPayload;
import dev.veldar.net.BindweedTargetViewPayload.Ore;
import dev.veldar.net.BindweedTargetViewPayload.Status;
import dev.veldar.power.LoadoutEntry;
import dev.veldar.power.LoadoutService;
import dev.veldar.power.PowerContext;
import dev.veldar.power.PowerSlot;

/** Settings for the next search are validated against the current main-hand loadout. */
public final class BindweedTargetService {
	private BindweedTargetService() {
	}

	public static BindweedTargetViewPayload request(ServerPlayer player, BindweedTargetRequestPayload request) {
		Optional<String> saved = Optional.ofNullable(player.getAttached(VeldarAttachments.BINDWEED_TARGET));
		if (!player.isAlive() || player.isSpectator()) return reply(request, saved, List.of(), Status.ARTIFACT_UNAVAILABLE);
		LoadoutEntry entry = LoadoutService.rebuild(player).entries().stream()
			.filter(candidate -> candidate.slot() == PowerSlot.MAINHAND && candidate.sounding()
				&& candidate.instance().equals(request.instance()) && candidate.power().id().equals(Bindweed.POWER))
			.findFirst().orElse(null);
		if (entry == null) return reply(request, saved, List.of(), Status.ARTIFACT_UNAVAILABLE);

		Bindweed.Rules rules = Bindweed.Rules.read(PowerContext.of(player, entry));
		List<Ore> ores = rules.ores().ores().entrySet().stream()
			.filter(ore -> rules.knows(ore.getKey()))
			.sorted(Comparator.<Map.Entry<String, BindweedOres.Ore>>comparingInt(ore -> ore.getValue().value())
				.thenComparing(Map.Entry::getKey))
			.map(ore -> describe(ore.getKey(), ore.getValue()))
			.toList();
		if (!request.write()) return reply(request, saved, ores, request.ore().isPresent() ? Status.ORE_UNAVAILABLE : Status.OK);
		if (request.ore().isPresent() && !rules.knows(request.ore().get())) return reply(request, saved, ores, Status.ORE_UNAVAILABLE);
		if (!saved.equals(request.ore())) Tunnel.invalidate(player);
		if (request.ore().isPresent()) player.setAttached(VeldarAttachments.BINDWEED_TARGET, request.ore().get());
		else player.removeAttached(VeldarAttachments.BINDWEED_TARGET);
		return reply(request, request.ore(), ores, Status.OK);
	}

	private static Ore describe(String id, BindweedOres.Ore ore) {
		Identifier block = ore.blocks().stream().filter(BuiltInRegistries.BLOCK::containsKey).findFirst().orElseThrow();
		var item = BuiltInRegistries.BLOCK.getValue(block).asItem();
		Optional<Identifier> icon = item == Items.AIR
			? ore.items().stream().filter(key -> BuiltInRegistries.ITEM.getValue(key) != Items.AIR).findFirst()
			: Optional.of(BuiltInRegistries.ITEM.getKey(item));
		return new Ore(id, block, icon);
	}

	private static BindweedTargetViewPayload reply(BindweedTargetRequestPayload request, Optional<String> saved,
			List<Ore> ores, Status status) {
		return new BindweedTargetViewPayload(request.requestId(), saved, ores, status);
	}
}
