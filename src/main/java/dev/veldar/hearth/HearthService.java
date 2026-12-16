package dev.veldar.hearth;

import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

import net.minecraft.core.BlockPos;
import net.minecraft.core.GlobalPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.LodestoneTracker;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.phys.Vec3;

import net.fabricmc.fabric.api.event.Event;
import net.fabricmc.fabric.api.event.player.PlayerBlockBreakEvents;

import dev.veldar.Veldar;
import dev.veldar.VeldarPermissions;
import dev.veldar.artifact.Grant;
import dev.veldar.channel.PersonalAnchor;
import dev.veldar.data.HearthData;
import dev.veldar.item.VeldarBlocks;
import dev.veldar.item.VeldarItems;
import dev.veldar.power.Ambience;
import dev.veldar.text.AdminChannel;
import dev.veldar.text.Cues;
import dev.veldar.text.Cues.Cue;
import dev.veldar.text.Texts;

/**
 * Последний Очаг (§10, A54): one common Hearth per server. Anyone holding the item lights it where none burns (status None
 * or Missing); the owner of a refined Lodestar can also place a personal Hearth. Only its keeper or an admin puts it out: the break
 * gate runs in a phase ahead of every default listener (VLD-027), so nothing else sees a refused break. Putting it out
 * forgets the point and the keeper; a creative breaker or block drops turned off still leave the one item (FT-C15).
 * Explosions, pistons, withers and the dragon are kept off by the block's properties and tags, the nether portals the
 * game builds for travellers by PortalForcerMixin, the end's arrival platform (x 98..102, y 48..51, z -2..2, built for
 * anything entering an end portal) by EndPlatformFeatureMixin; /setblock and /fill replace delete it (an admin's act:
 * the point stays, Missing). In the end the dragon's respawn (the boxes round the pillars) and the exit podium still
 * overwrite blocks with no event: a Hearth lit there can vanish (left open with the any-dimension assumption). A Hearth
 * block that is not the point (set by a command, or left after clear) is not lit: only an admin breaks it, and it drops
 * its item like the lit one.
 * <p>
 * The lodestar points at the point while one is kept (R2): every lodestar stack carries LODESTONE_TRACKER(point,
 * tracked = false), none without a point. The Reconciler writes it on touch, join and respawn; lighting and
 * putting out refresh online players at once. Any dimension works; in another one the client wobbles (vanilla).
 */
public final class HearthService {
	// The phase of PlayerBlockBreakEvents.BEFORE that runs ahead of the default one
	public static final Identifier GATE = Veldar.id("gate");

	private HearthService() {
	}

	public static void init() {
		PlayerBlockBreakEvents.BEFORE.addPhaseOrdering(GATE, Event.DEFAULT_PHASE);
		PlayerBlockBreakEvents.BEFORE.register(GATE, HearthService::beforeBreak);
		PlayerBlockBreakEvents.AFTER.register(HearthService::afterBreak);
	}

	public static Optional<GlobalPos> point(MinecraftServer server) {
		return HearthData.get(server).point();
	}

	public static Optional<Grant> keeper(MinecraftServer server) {
		return HearthData.get(server).keeper();
	}

	/**
	 * Valid only when the point's level exists and the block there is the Hearth. A point in a chunk that is not loaded
	 * is read by loading that chunk synchronously (as vanilla's end gateway does): only a placement attempt, the command
	 * and later the powers ask, never a sweep, and the one-per-server rule needs a real answer.
	 */
	public static HearthStatus status(MinecraftServer server) {
		Optional<GlobalPos> kept = point(server);
		return kept.isEmpty() ? HearthStatus.NONE : status(server, kept.get());
	}

	public static HearthStatus status(MinecraftServer server, GlobalPos point) {
		ServerLevel level = server.getLevel(point.dimension());
		if (level == null || !level.isInWorldBounds(point.pos())) return new HearthStatus.Missing(point);
		boolean there = level.getChunkAt(point.pos()).getBlockState(point.pos()).is(VeldarBlocks.LAST_HEARTH);
		return there ? new HearthStatus.Valid(point) : new HearthStatus.Missing(point);
	}

	public static boolean isPoint(ServerLevel level, BlockPos pos) {
		return point(level.getServer()).filter(p -> p.dimension().equals(level.dimension()) && p.pos().equals(pos)).isPresent();
	}

	// The point and its keeper are kept, then every online lodestar points there
	public static void bind(MinecraftServer server, GlobalPos point, Grant keeper) {
		HearthData.get(server).set(point, keeper);
		refreshPointers(server);
	}

	// Forgets the point and the keeper, and every online lodestar stops pointing; false when nothing was kept
	public static boolean clear(MinecraftServer server) {
		HearthData data = HearthData.get(server);
		if (data.point().isEmpty() && data.keeper().isEmpty()) return false;
		data.clear();
		refreshPointers(server);
		return true;
	}

	// The second Hearth uses the same item. No other stack can replace the common destination.
	private static ItemStack secondStar(ServerLevel level, @Nullable Player player) {
		if (!(player instanceof ServerPlayer owner)) return ItemStack.EMPTY;
		var existing = HearthData.get(level.getServer()).personal(owner.getUUID());
		if (existing.isPresent() && status(level.getServer(), existing.get().point()) instanceof HearthStatus.Valid) return ItemStack.EMPTY;
		var inventory = owner.getInventory();
		for (int i = 0; i < inventory.getContainerSize(); i++) {
			var stack = inventory.getItem(i);
			if (stack.is(VeldarItems.LODESTAR) && PersonalAnchor.available(owner, stack)) return stack;
		}
		return ItemStack.EMPTY;
	}

	public static boolean refusesPlacement(ServerLevel level, @Nullable Player player) {
		// Not in the End: the dragon respawn and the exit podium remove blocks there without any event (assumption 17.10)
		if (level.dimension() == Level.END) {
			if (player instanceof ServerPlayer serverPlayer) {
				Cues.play(serverPlayer, Cue.REFUSE);
				serverPlayer.containerMenu.sendAllDataToRemote();
			}
			return true;
		}
		if (!(status(level.getServer()) instanceof HearthStatus.Valid) || !secondStar(level, player).isEmpty()) return false;
		if (player instanceof ServerPlayer serverPlayer) {
			Cues.play(serverPlayer, Cue.REFUSE);
			serverPlayer.containerMenu.sendAllDataToRemote();
		}
		return true;
	}

	/**
	 * Lights the Hearth just placed (HearthBlock.setPlacedBy, server side): the point and its keeper, the sound for
	 * everyone near (the keeper's confirmation), the admin report and the log. A block placed by no player, or by a path that
	 * passed by the gate while another Hearth is Valid, lights nothing and stays an unlit Hearth block.
	 */
	public static void light(ServerLevel level, BlockPos pos, @Nullable LivingEntity placer) {
		MinecraftServer server = level.getServer();
		GlobalPos point = GlobalPos.of(level.dimension(), pos.immutable());
		if (!(placer instanceof Player player)) {
			Veldar.LOGGER.info("[Veldar] Последний Очаг поставлен без игрока и не горит: {}", where(point).getString());
			return;
		}
		if (level.dimension() == Level.END) {
			Veldar.LOGGER.warn("[Veldar] Последний Очаг в Крае не разожжён: {}", where(point).getString());
			return;
		}
		if (status(server) instanceof HearthStatus.Valid(GlobalPos burning) && !burning.equals(point)) {
			ItemStack star = secondStar(level, player);
			if (star.isEmpty()) return;
			var binding = new PersonalAnchor.Binding(player.getUUID(), point);
			HearthData.get(server).register(binding);
			PersonalAnchor.bind((ServerPlayer) player, star, binding);
			Ambience.HEARTH_BIND.playAt(level, Vec3.atCenterOf(pos));
			return;
		}
		// A replaced, previously missing personal block may now be the common one.
		HearthData.get(server).at(point).ifPresent(b -> HearthData.get(server).forget(b.owner()));
		Grant keeper = Grant.of(player);
		bind(server, point, keeper);
		Ambience.HEARTH_BIND.playAt(level, Vec3.atCenterOf(pos));
		ServerPlayer serverPlayer = player instanceof ServerPlayer p ? p : null;
		AdminChannel.send(server, Component.translatable(Texts.ADMIN_HEARTH_LIT, where(point), Texts.player(keeper)), serverPlayer);
	}

	// Who may break a Hearth block: the lit one its keeper or an admin, any other (unlit) one an admin only
	public static boolean mayBreak(ServerLevel level, BlockPos pos, Player player) {
		boolean keeper = isPoint(level, pos) && keeper(level.getServer()).map(k -> k.id().equals(player.getUUID())).orElse(false);
		return keeper || HearthData.get(level.getServer()).personal(player.getUUID())
			.filter(b -> b.point().equals(GlobalPos.of(level.dimension(), pos))).isPresent()
			|| player instanceof ServerPlayer serverPlayer && VeldarPermissions.isAdmin(serverPlayer);
	}

	// BEFORE, phase GATE: a Hearth block stays unless one who may break it does; any other block passes
	private static boolean beforeBreak(Level level, Player player, BlockPos pos, BlockState state, @Nullable BlockEntity blockEntity) {
		if (!state.is(VeldarBlocks.LAST_HEARTH) || !(level instanceof ServerLevel serverLevel)) return true;
		if (mayBreak(serverLevel, pos, player)) return true;
		if (player instanceof ServerPlayer serverPlayer) {
			Cues.play(serverPlayer, Cue.REFUSE);
		}
		return false;
	}

	/**
	 * AFTER (fired at Block.destroy: the block is gone, the drops are still to come): the lit Hearth goes out. Then the
	 * item: vanilla drops it through the loot table only when the breaker allows drops (not creative) and block drops
	 * are on (Block.popResource is the one place that reads the rule), so in the other cases exactly one item is put at
	 * the block's centre. Any Hearth block, lit or not.
	 */
	private static void afterBreak(Level level, Player player, BlockPos pos, BlockState state, @Nullable BlockEntity blockEntity) {
		if (!state.is(VeldarBlocks.LAST_HEARTH) || !(level instanceof ServerLevel serverLevel)) return;
		MinecraftServer server = serverLevel.getServer();
		if (isPoint(serverLevel, pos)) {
			Optional<Grant> keeper = keeper(server);
			clear(server);
			ServerPlayer serverPlayer = player instanceof ServerPlayer p ? p : null;
			if (serverPlayer != null) Cues.play(serverPlayer, Cue.ACK);
			tellKeeper(server, keeper, player.getUUID());
			AdminChannel.send(server, Component.translatable(Texts.ADMIN_HEARTH_OUT, where(GlobalPos.of(serverLevel.dimension(), pos)),
				Texts.player(Grant.of(player))), serverPlayer);
		}
		HearthData.get(server).at(GlobalPos.of(level.dimension(), pos)).ifPresent(binding -> {
			HearthData.get(server).forget(binding.owner());
			ServerPlayer owner = server.getPlayerList().getPlayer(binding.owner());
			if (owner != null) PersonalAnchor.refreshInventory(owner);
		});
		if (player.preventsBlockDrops() || !serverLevel.getGameRules().get(GameRules.BLOCK_DROPS)) {
			ItemEntity item = new ItemEntity(serverLevel, pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5, new ItemStack(VeldarItems.LAST_HEARTH));
			item.setDefaultPickUpDelay();
			serverLevel.addFreshEntity(item);
		}
	}

	// The keeper hears that someone else put the Hearth out (a break or /veldar hearth clear), when online
	public static void tellKeeper(MinecraftServer server, Optional<Grant> keeper, @Nullable UUID actor) {
		if (keeper.isEmpty() || keeper.get().id().equals(actor)) return;
		ServerPlayer online = server.getPlayerList().getPlayer(keeper.get().id());
		if (online != null) Cues.play(online, Cue.INTERRUPT);
	}

	// The lodestar's pointer as the kept point says (stack of the lodestar only); true when the stack changed
	public static boolean aim(ItemStack stack, MinecraftServer server) {
		return stack.is(VeldarItems.LODESTAR) && aim(stack, point(server));
	}

	/**
	 * LODESTONE_TRACKER(point, tracked = false) on a lodestar stack while a point is kept, none without one; any other
	 * stack is left alone. Not tracked: no lodestone stands there, and a tracked pointer would be cleared by vanilla.
	 */
	public static boolean aim(ItemStack stack, Optional<GlobalPos> point) {
		if (!stack.is(VeldarItems.LODESTAR)) return false;
		LodestoneTracker wanted = point.map(p -> new LodestoneTracker(Optional.of(p), false)).orElse(null);
		if (Objects.equals(stack.get(DataComponents.LODESTONE_TRACKER), wanted)) return false;
		if (wanted == null) {
			stack.remove(DataComponents.LODESTONE_TRACKER);
		} else {
			stack.set(DataComponents.LODESTONE_TRACKER, wanted);
		}
		return true;
	}

	// Every lodestar of every online player (all inventory slots and the cursor) aimed at once; how many stacks changed
	public static int refreshPointers(MinecraftServer server) {
		Optional<GlobalPos> point = point(server);
		int changed = 0;
		for (ServerPlayer player : server.getPlayerList().getPlayers()) {
			Inventory inventory = player.getInventory();
			for (int slot = 0; slot < inventory.getContainerSize(); slot++) {
				if (aim(inventory.getItem(slot), point)) changed++;
			}
			if (aim(player.containerMenu.getCarried(), point)) changed++;
		}
		return changed;
	}

	// «12 64 -30 Верхний мир»: the coordinates, then the dimension's name
	public static Component where(GlobalPos point) {
		BlockPos pos = point.pos();
		return Component.literal(pos.getX() + " " + pos.getY() + " " + pos.getZ() + " ").append(Texts.dimension(point.dimension()));
	}
}
