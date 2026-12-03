package dev.veldar.access;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import net.minecraft.ChatFormatting;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;

import net.fabricmc.fabric.api.entity.event.v1.ServerPlayerEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerEntityEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.event.player.AttackBlockCallback;
import net.fabricmc.fabric.api.event.player.AttackEntityCallback;
import net.fabricmc.fabric.api.event.player.ItemEvents;
import net.fabricmc.fabric.api.event.player.PlayerBlockBreakEvents;
import net.fabricmc.fabric.api.event.player.UseItemCallback;

import dev.veldar.artifact.ArtifactData;
import dev.veldar.artifact.Artifacts;
import dev.veldar.data.MasterEntry;
import dev.veldar.data.MasterRegistry;
import dev.veldar.scheduler.VeldarScheduler;
import dev.veldar.text.Texts;

/**
 * A master that does not answer to the player gives a stranger nothing (A45): no melee hit, no mining, no use (the bow
 * does not draw or, drawn before it stopped answering, shoots nothing; the star is not raised, an axe strips nothing),
 * and a worn piece slips off into the inventory, or to the feet when it is full. The same holds for a twin and a blank
 * master, for anyone. Creative mode is no exception and admins have no bypass (D15). Every refusal sends the deny, twin
 * or blank notice. Server side only: the client only predicts the use refusal (client StrangerPrediction).
 * <p>
 * Worn pieces are checked at the start of every tick for online players (before the level tick and the equipment
 * detection, so a piece put back on between two ticks never counts), at the end of a tick for any player whose
 * equipment event fired during it (fake players included), and by the sweep.
 */
public final class StrangerGuard {
	// Players whose armor changed this tick; checked at the end of the tick, outside the equipment scan
	private static final Set<ServerPlayer> PENDING = new LinkedHashSet<>();

	private StrangerGuard() {
	}

	public static void init() {
		AttackEntityCallback.EVENT.register((player, level, hand, entity, hit) -> refuseHeld(player, player.getMainHandItem()));
		// Mining does not even start (AttackBlockCallback fires on START_DESTROY_BLOCK), and a break that gets through anyway
		// is cancelled
		AttackBlockCallback.EVENT.register((player, level, hand, pos, direction) -> refuseHeld(player, player.getMainHandItem()));
		PlayerBlockBreakEvents.BEFORE.register((level, player, pos, state, blockEntity) ->
			refuseHeld(player, player.getMainHandItem()) == InteractionResult.PASS);
		UseItemCallback.EVENT.register((player, level, hand) -> refuseHeld(player, player.getItemInHand(hand)));
		// Use on a block: stripping logs, making paths. null passes
		ItemEvents.USE_ON.register(context -> {
			Player player = context.getPlayer();
			if (player == null) return null;
			InteractionResult result = refuseHeld(player, context.getItemInHand());
			return result == InteractionResult.PASS ? null : result;
		});
		ServerEntityEvents.EQUIPMENT_CHANGE.register((entity, slot, previous, current) -> {
			if (entity instanceof ServerPlayer player && slot.getType() == EquipmentSlot.Type.HUMANOID_ARMOR
					&& AccessService.isMasterStack(current)) {
				PENDING.add(player);
			}
		});
		VeldarScheduler.every(1, "worn masters", StrangerGuard::flushPending);
		// Packets are handled between ticks and the equipment detection runs after the level tick, so a client that puts
		// the piece back on right after it slipped off would wear it through every level tick without this
		ServerTickEvents.START_SERVER_TICK.register(server -> {
			for (ServerPlayer player : server.getPlayerList().getPlayers()) enforceWorn(player);
		});
		ServerPlayerEvents.LEAVE.register(player -> {
			PENDING.remove(player);
			AccessService.forget(player.getUUID());
		});
	}

	/**
	 * PASS when the stack is no master or answers to the player; FAIL and a notice otherwise. On the client and for a
	 * spectator always PASS.
	 */
	public static InteractionResult refuseHeld(Player player, ItemStack stack) {
		if (!(player instanceof ServerPlayer serverPlayer) || player.level().isClientSide() || player.isSpectator()) return InteractionResult.PASS;
		if (!AccessService.isMasterStack(stack)) return InteractionResult.PASS;
		AccessResult result = AccessService.canUse(serverPlayer, stack);
		if (result.granted()) return InteractionResult.PASS;
		AccessService.refuse(serverPlayer, stack, result);
		return InteractionResult.FAIL;
	}

	public static boolean isPending(ServerPlayer player) {
		return PENDING.contains(player);
	}

	private static void flushPending(MinecraftServer server) {
		if (PENDING.isEmpty()) return;
		List<ServerPlayer> players = new ArrayList<>(PENDING);
		PENDING.clear();
		for (ServerPlayer player : players) {
			if (!player.isRemoved()) enforceWorn(player);
		}
	}

	/**
	 * Every worn master that does not answer to the player goes into a free slot of the inventory, or drops at the feet
	 * when there is none, and a dropped master never despawns. Never Inventory.add, and nothing else is moved to make
	 * room: in creative Inventory.add deletes what does not fit, and so does the pickup of a creative player whose
	 * inventory is full. So a master dropped by a creative player is meant for someone else (keeper). True when
	 * something moved.
	 */
	public static boolean enforceWorn(ServerPlayer player) {
		boolean moved = false;
		for (EquipmentSlot slot : EquipmentSlot.VALUES) {
			if (slot.getType() != EquipmentSlot.Type.HUMANOID_ARMOR) continue;
			ItemStack worn = player.getItemBySlot(slot);
			if (worn.isEmpty() || !AccessService.isMasterStack(worn)) continue;
			AccessResult result = AccessService.canUse(player, worn);
			if (result.granted()) continue;
			player.setItemSlot(slot, ItemStack.EMPTY);
			Inventory inventory = player.getInventory();
			int free = inventory.getFreeSlot();
			boolean silent = result.silent();
			if (free >= 0) {
				inventory.setItem(free, worn);
				AccessService.notice(player, silent ? Texts.ARMOR_OFF_SILENT : Texts.ARMOR_OFF_DENY, worn, color(result));
			} else {
				UUID keeper = player.hasInfiniteMaterials() ? keeper(player, worn, result) : null;
				dropAtFeet(player, worn).ifPresent(item -> {
					item.setUnlimitedLifetime();
					if (keeper != null) item.setTarget(keeper);
				});
				AccessService.notice(player, silent ? Texts.ARMOR_DROP_SILENT : Texts.ARMOR_DROP_DENY, worn, color(result));
			}
			moved = true;
		}
		return moved;
	}

	/**
	 * A master in use that no longer answers (its owner changed while the bow was drawn or the star raised): the use
	 * ends. A release before that shoots nothing either (MasterBowItem.releaseUsing). True when a use was stopped.
	 */
	public static boolean enforceUse(ServerPlayer player) {
		if (!player.isUsingItem()) return false;
		ItemStack using = player.getUseItem();
		if (!AccessService.isMasterStack(using) || AccessService.canUse(player, using).granted()) return false;
		player.stopUsingItem();
		return true;
	}

	/**
	 * The only player who may pick up a master a creative player dropped, never that player: the registry owner of a
	 * genuine master; nobody (a random UUID) for a twin, a blank or an ownerless master, which waits for an admin.
	 */
	private static UUID keeper(ServerPlayer wearer, ItemStack stack, AccessResult result) {
		ArtifactData data = Artifacts.data(stack);
		if (result == AccessResult.DENIED && data != null && data.master().isPresent()) {
			MasterEntry entry = MasterRegistry.get(wearer.level().getServer()).entry(data.master().get());
			if (entry != null && entry.owner().isPresent()) return entry.owner().get().id();
		}
		return UUID.randomUUID();
	}

	// Red for a stranger, gray for a silent twin or blank, as the refusal notices
	private static ChatFormatting color(AccessResult result) {
		return result.silent() ? ChatFormatting.GRAY : ChatFormatting.RED;
	}

	private static Optional<ItemEntity> dropAtFeet(ServerPlayer player, ItemStack stack) {
		ServerLevel level = player.level();
		ItemEntity item = new ItemEntity(level, player.getX(), player.getY(), player.getZ(), stack);
		item.setDefaultPickUpDelay();
		return level.addFreshEntity(item) ? Optional.of(item) : Optional.empty();
	}
}
