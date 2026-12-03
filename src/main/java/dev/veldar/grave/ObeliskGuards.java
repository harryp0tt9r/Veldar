package dev.veldar.grave;

import java.util.Optional;

import org.jspecify.annotations.Nullable;

import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;

import net.fabricmc.fabric.api.event.Event;
import net.fabricmc.fabric.api.event.player.PlayerBlockBreakEvents;

import eu.pb4.graves.GravesApi;
import eu.pb4.graves.grave.Grave;
import eu.pb4.graves.grave.GraveRemoval;
import eu.pb4.graves.registry.GravesRegistry;

import dev.veldar.Veldar;
import dev.veldar.VeldarPermissions;
import dev.veldar.block.BlockGuards;
import dev.veldar.block.Columns;
import dev.veldar.hearth.HearthService;
import dev.veldar.text.AdminChannel;
import dev.veldar.text.Cues;

/**
 * The obelisk is closed to everything that breaks blocks (docs/MASTER_POWERS.md «Обелиск смертника»): no power breaks it, and a
 * survival player cannot (the block's hardness is -1 and its blast resistance high; pistons, dragons, withers, portals and the
 * End platform leave it alone by the block's properties, the tags and the portal mixins). What the code adds:
 * <ul>
 * <li>an ALL guard in the node of the powers that break blocks (BlockGuards): 3x3 digging, the Ров, the Подруб's felling and
 * every later power meet «обелиск» on either half;</li>
 * <li>a gate in the phase of PlayerBlockBreakEvents.BEFORE that runs ahead of the default one (the Hearth's, HearthService.GATE):
 * creative mode breaks even a block of hardness -1, so only an admin in creative mode may break an obelisk, and a creative
 * player who is no admin is refused. The admin's break is the one way out: the record and its blocks go, the stacks leave through
 * the protected drop path (never despawn, invulnerable), the stored XP as orbs, REMOVED(ADMIN), and the admins are told.</li>
 * </ul>
 * An obelisk block with no record at all (a lost graves.dat) is kept for an admin: the admin's break removes the plain block.
 */
public final class ObeliskGuards {
	private ObeliskGuards() {
	}

	public static void init() {
		BlockGuards.register(BlockGuards.Scope.ALL, (level, player, pos, state) -> state.is(GravesRegistry.GRAVE_BLOCK) ? Columns.Stop.OBELISK.key() : null);
		PlayerBlockBreakEvents.BEFORE.addPhaseOrdering(HearthService.GATE, Event.DEFAULT_PHASE);
		PlayerBlockBreakEvents.BEFORE.register(HearthService.GATE, ObeliskGuards::beforeBreak);
		GravesApi.setAdminDrop(ObeliskGuards::adminDrop);
	}

	private static boolean beforeBreak(Level level, Player player, BlockPos pos, BlockState state, @Nullable BlockEntity blockEntity) {
		if (!state.is(GravesRegistry.GRAVE_BLOCK) || !(level instanceof ServerLevel serverLevel)) return true;
		ServerPlayer admin = player instanceof ServerPlayer sp && sp.isCreative() && VeldarPermissions.isAdmin(sp) ? sp : null;
		if (admin == null) {
			if (player instanceof ServerPlayer sp) Cues.play(sp, Cues.Cue.REFUSE);
			return false;
		}
		Optional<Grave> grave = GravesApi.getGraveAtCell(serverLevel.dimension().identifier(), pos);
		if (grave.isEmpty()) {
			Veldar.LOGGER.info("[Veldar] {} ломает блок обелиска без записи: {} {}", admin.getPlainTextName(), serverLevel.dimension().identifier(),
				pos.toShortString());
			return true;
		}
		remove(serverLevel, admin, grave.get());
		// The module took both halves out itself; the vanilla break would only find air
		return false;
	}

	/** An admin's removal: the stacks to the ground (protected), the XP as orbs, the record and both halves gone, the admins told. */
	static void remove(ServerLevel level, ServerPlayer admin, Grave grave) {
		Component spot = ObeliskTexts.spot(grave.getLocation().world(), grave.getLocation().blockPos());
		Component line = Component.translatable(ObeliskTexts.ADMIN_REMOVED, grave.getOwnerName(), admin.getName(), spot);
		grave.destroyGrave(level.getServer(), GraveRemoval.ADMIN);
		AdminChannel.send(level.getServer(), line, admin);
	}

	/** The one place a stack leaves an obelisk onto the ground: it never despawns and nothing hurts it, master stack or not. */
	static void adminDrop(ServerLevel level, BlockPos pos, ItemStack stack) {
		ItemEntity item = new ItemEntity(level, pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5, stack.copy());
		item.setDefaultPickUpDelay();
		item.setUnlimitedLifetime();
		item.setPermanentlyInvulnerable(true);
		level.addFreshEntity(item);
	}
}
