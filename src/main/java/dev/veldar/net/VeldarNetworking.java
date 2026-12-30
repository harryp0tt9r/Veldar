package dev.veldar.net;

import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.Item;

import net.fabricmc.fabric.api.entity.FakePlayer;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.PlayerLookup;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;

import dev.veldar.accessory.Accessories;
import dev.veldar.crucible.CrucibleItemStrike;
import dev.veldar.data.MasterRegistry;
import dev.veldar.data.VeldarAttachments;
import dev.veldar.hearth.HearthNames;
import dev.veldar.hearth.HearthRoutes;
import dev.veldar.power.AbilityPreferencesService;
import dev.veldar.power.KeyPressHandler;
import dev.veldar.power.table.PowerTables;
import dev.veldar.recall.RecallSelection;
import dev.veldar.rumble.Earthworks;
import dev.veldar.rumble.Contour;
import dev.veldar.serpent.BindweedTargetService;

/**
 * Payload types of the mod, registered in common init before any receiver (both sides need the codec): the registry
 * view (0.1.8), the power table (0.2.1), the Ether (0.2.2), the signs row and the price quote (0.2.5), the key press and the
 * version handshake (0.1.10). Then the
 * key press receiver; the handshake's own receiver is VersionCheck's.
 */
public final class VeldarNetworking {
	private VeldarNetworking() {
	}

	public static void init() {
		PayloadTypeRegistry.clientboundPlay().register(MasterViewPayload.TYPE, MasterViewPayload.STREAM_CODEC);
		PayloadTypeRegistry.clientboundPlay().register(PowerTablePayload.TYPE, PowerTablePayload.STREAM_CODEC);
		PayloadTypeRegistry.clientboundPlay().register(ManaPayload.TYPE, ManaPayload.STREAM_CODEC);
		PayloadTypeRegistry.clientboundPlay().register(ConsumableRefusalPayload.TYPE, ConsumableRefusalPayload.STREAM_CODEC);
		PayloadTypeRegistry.clientboundPlay().register(PatrolMarksPayload.TYPE, PatrolMarksPayload.STREAM_CODEC);
		PayloadTypeRegistry.clientboundPlay().register(PatrolHelmetPayload.TYPE, PatrolHelmetPayload.STREAM_CODEC);
		PayloadTypeRegistry.clientboundPlay().register(SignsPayload.TYPE, SignsPayload.STREAM_CODEC);
		PayloadTypeRegistry.clientboundPlay().register(PriceQuotePayload.TYPE, PriceQuotePayload.STREAM_CODEC);
		PayloadTypeRegistry.clientboundPlay().register(BindweedRoadPayload.TYPE, BindweedRoadPayload.STREAM_CODEC);
		PayloadTypeRegistry.clientboundPlay().register(BindweedVisualPayload.TYPE, BindweedVisualPayload.STREAM_CODEC);
		PayloadTypeRegistry.clientboundPlay().register(EarthworksPreviewPayload.TYPE, EarthworksPreviewPayload.STREAM_CODEC);
		PayloadTypeRegistry.clientboundPlay().register(ContourPreviewPayload.TYPE, ContourPreviewPayload.STREAM_CODEC);
		PayloadTypeRegistry.serverboundPlay().register(EarthworksPreviewSeenPayload.TYPE, EarthworksPreviewSeenPayload.STREAM_CODEC);
		PayloadTypeRegistry.clientboundPlay().register(EarthworksAreaViewPayload.TYPE, EarthworksAreaViewPayload.STREAM_CODEC);
		PayloadTypeRegistry.serverboundPlay().register(EarthworksAreaRequestPayload.TYPE, EarthworksAreaRequestPayload.STREAM_CODEC);
		PayloadTypeRegistry.clientboundPlay().register(AdderVisualPayload.TYPE, AdderVisualPayload.STREAM_CODEC);
		PayloadTypeRegistry.clientboundPlay().register(StarRoadStepPayload.TYPE, StarRoadStepPayload.STREAM_CODEC);
		PayloadTypeRegistry.clientboundPlay().register(AbilityViewPayload.TYPE, AbilityViewPayload.STREAM_CODEC);
		PayloadTypeRegistry.serverboundPlay().register(AbilityRequestPayload.TYPE, AbilityRequestPayload.STREAM_CODEC);
		PayloadTypeRegistry.clientboundPlay().register(BindweedTargetViewPayload.TYPE, BindweedTargetViewPayload.STREAM_CODEC);
		PayloadTypeRegistry.serverboundPlay().register(BindweedTargetRequestPayload.TYPE, BindweedTargetRequestPayload.STREAM_CODEC);
		PayloadTypeRegistry.serverboundPlay().register(LodestarRoutesRequestPayload.TYPE, LodestarRoutesRequestPayload.STREAM_CODEC);
		PayloadTypeRegistry.clientboundPlay().register(LodestarRoutesPayload.TYPE, LodestarRoutesPayload.STREAM_CODEC);
		PayloadTypeRegistry.serverboundPlay().register(HearthNamePayload.TYPE, HearthNamePayload.STREAM_CODEC);
		PayloadTypeRegistry.serverboundPlay().register(LodestarTravelPayload.TYPE, LodestarTravelPayload.STREAM_CODEC);
		PayloadTypeRegistry.serverboundPlay().register(KeyPressPayload.TYPE, KeyPressPayload.STREAM_CODEC);
		PayloadTypeRegistry.serverboundPlay().register(RecallPressPayload.TYPE, RecallPressPayload.STREAM_CODEC);
		PayloadTypeRegistry.serverboundPlay().register(AccessoriesExpandedPayload.TYPE, AccessoriesExpandedPayload.STREAM_CODEC);
		PayloadTypeRegistry.serverboundPlay().register(RecallMenuRequestPayload.TYPE, RecallMenuRequestPayload.STREAM_CODEC);
		PayloadTypeRegistry.serverboundPlay().register(RecallMenuActionPayload.TYPE, RecallMenuActionPayload.STREAM_CODEC);
		PayloadTypeRegistry.clientboundPlay().register(RecallMenuViewPayload.TYPE, RecallMenuViewPayload.STREAM_CODEC);
		PayloadTypeRegistry.serverboundPlay().register(CrucibleStrikePayload.TYPE, CrucibleStrikePayload.STREAM_CODEC);
		PayloadTypeRegistry.clientboundConfiguration().register(VersionHelloPayload.TYPE, VersionHelloPayload.STREAM_CODEC);
		PayloadTypeRegistry.serverboundConfiguration().register(VersionReplyPayload.TYPE, VersionReplyPayload.STREAM_CODEC);
		// Play handlers already run on the server thread
		ServerPlayNetworking.registerGlobalReceiver(AbilityRequestPayload.TYPE, (payload, context) -> {
			ServerPlayer player = context.player();
			if (!ServerPlayNetworking.canSend(player, AbilityViewPayload.TYPE)
					|| !VeldarAttachments.runtime(player).admitAbilityRequest(player.level().getServer().getTickCount())) return;
			ServerPlayNetworking.send(player, AbilityPreferencesService.request(player, payload.key(), payload.choice()));
		});
		ServerPlayNetworking.registerGlobalReceiver(BindweedTargetRequestPayload.TYPE, (payload, context) -> {
			ServerPlayer player = context.player();
			if (!ServerPlayNetworking.canSend(player, BindweedTargetViewPayload.TYPE)
					|| !VeldarAttachments.runtime(player).admitAbilityRequest(player.level().getServer().getTickCount())) return;
			ServerPlayNetworking.send(player, BindweedTargetService.request(player, payload));
		});
		ServerPlayNetworking.registerGlobalReceiver(LodestarRoutesRequestPayload.TYPE, (payload, context) -> {
			ServerPlayer player = context.player();
			if (!ServerPlayNetworking.canSend(player, LodestarRoutesPayload.TYPE)
					|| !VeldarAttachments.runtime(player).admitAbilityRequest(player.level().getServer().getTickCount())) return;
			var view = HearthRoutes.view(player, payload);
			if (view != null) ServerPlayNetworking.send(player, view);
		});
		ServerPlayNetworking.registerGlobalReceiver(HearthNamePayload.TYPE, (payload, context) -> HearthNames.rename(context.player(), payload));
		ServerPlayNetworking.registerGlobalReceiver(LodestarTravelPayload.TYPE,
			(payload, context) -> KeyPressHandler.travel(context.player(), payload.instance(), payload.personal().orElse(null)));
		ServerPlayNetworking.registerGlobalReceiver(KeyPressPayload.TYPE, (payload, context) -> KeyPressHandler.handle(context.player(), payload.key()));
		ServerPlayNetworking.registerGlobalReceiver(RecallPressPayload.TYPE, (payload, context) -> dev.veldar.recall.Recall.handlePress(context.player()));
		ServerPlayNetworking.registerGlobalReceiver(RecallMenuRequestPayload.TYPE, (payload, context) -> RecallSelection.request(context.player(), payload));
		ServerPlayNetworking.registerGlobalReceiver(AccessoriesExpandedPayload.TYPE, (payload, context) -> Accessories.setInventoryExpanded(context.player(), payload.expanded()));
		ServerPlayNetworking.registerGlobalReceiver(RecallMenuActionPayload.TYPE, (payload, context) -> RecallSelection.act(context.player(), payload));
		ServerPlayNetworking.registerGlobalReceiver(CrucibleStrikePayload.TYPE,
			(payload, context) -> CrucibleItemStrike.strike(context.player(), payload.pos(), payload.revision()));
		ServerPlayNetworking.registerGlobalReceiver(EarthworksPreviewSeenPayload.TYPE,
			(payload, context) -> {
				Earthworks.previewSeen(context.player(), payload.preview());
				Contour.previewSeen(context.player(), payload.preview());
			});
		ServerPlayNetworking.registerGlobalReceiver(EarthworksAreaRequestPayload.TYPE, (payload, context) -> {
			ServerPlayer player = context.player();
			if (!ServerPlayNetworking.canSend(player, EarthworksAreaViewPayload.TYPE)
					|| !VeldarAttachments.runtime(player).admitAbilityRequest(player.level().getServer().getTickCount())) return;
			ServerPlayNetworking.send(player, Earthworks.configure(player, payload));
		});
	}

	// Players without the channel (test mock players) get nothing
	public static void sendView(ServerPlayer player, MasterViewPayload view) {
		if (ServerPlayNetworking.canSend(player, MasterViewPayload.TYPE)) ServerPlayNetworking.send(player, view);
	}

	// The published power table, to a player who joined or after a reload; players without the channel get nothing
	public static void sendPowerTable(ServerPlayer player) {
		if (ServerPlayNetworking.canSend(player, PowerTablePayload.TYPE)) ServerPlayNetworking.send(player, new PowerTablePayload(PowerTables.server()));
	}

	// The player's own Ether, to that player alone; a player without the channel (a mock) and a fake player get nothing
	public static void sendMana(ServerPlayer player, ManaPayload payload) {
		if (player instanceof FakePlayer) return;
		if (ServerPlayNetworking.canSend(player, ManaPayload.TYPE)) ServerPlayNetworking.send(player, payload);
	}

	public static void refuseConsumable(ServerPlayer player, InteractionHand hand, Item item) {
		if (!(player instanceof FakePlayer) && ServerPlayNetworking.canSend(player, ConsumableRefusalPayload.TYPE)) {
			ServerPlayNetworking.send(player, new ConsumableRefusalPayload(hand, item));
		}
	}

	// The marks of an Обход session (0.2.12), to one viewer; a fake player and a player without the channel (a mock) get nothing
	public static void sendPatrol(ServerPlayer player, PatrolMarksPayload payload) {
		if (player instanceof FakePlayer) return;
		if (ServerPlayNetworking.canSend(player, PatrolMarksPayload.TYPE)) ServerPlayNetworking.send(player, payload);
	}

	public static void broadcastPatrolHelmet(ServerPlayer presser, int ticks) {
		for (ServerPlayer observer : PlayerLookup.tracking(presser)) {
			if (observer != presser) sendPatrolHelmet(observer, presser.getId(), ticks);
		}
		sendPatrolHelmet(presser, presser.getId(), ticks);
	}

	public static void sendPatrolHelmet(ServerPlayer viewer, int entityId, int ticks) {
		if (!(viewer instanceof FakePlayer) && ServerPlayNetworking.canSend(viewer, PatrolHelmetPayload.TYPE)) {
			ServerPlayNetworking.send(viewer, new PatrolHelmetPayload(entityId, ticks));
		}
	}

	// The player's own signs, to that player alone
	public static void sendSigns(ServerPlayer player, SignsPayload payload) {
		if (player instanceof FakePlayer) return;
		if (ServerPlayNetworking.canSend(player, SignsPayload.TYPE)) ServerPlayNetworking.send(player, payload);
	}

	// The price of a power the player pressed and did not get, to that player alone
	public static void sendPriceQuote(ServerPlayer player, PriceQuotePayload payload) {
		if (player instanceof FakePlayer) return;
		if (ServerPlayNetworking.canSend(player, PriceQuotePayload.TYPE)) ServerPlayNetworking.send(player, payload);
	}

	public static void broadcastView(MinecraftServer server, MasterRegistry registry) {
		MasterViewPayload view = MasterViewPayload.of(registry);
		for (ServerPlayer player : PlayerLookup.all(server)) sendView(player, view);
	}
}
