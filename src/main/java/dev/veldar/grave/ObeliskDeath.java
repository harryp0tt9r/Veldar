package dev.veldar.grave;

import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import org.jspecify.annotations.Nullable;

import net.minecraft.core.GlobalPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.item.component.LodestoneTracker;
import net.minecraft.world.level.Level;

import net.fabricmc.fabric.api.entity.event.v1.ServerPlayerEvents;

import eu.pb4.graves.GravesApi;
import eu.pb4.graves.grave.Grave;
import eu.pb4.graves.grave.GraveRemoval;
import eu.pb4.graves.grave.PositionedItemStack;

import dev.veldar.Veldar;
import dev.veldar.artifact.Artifacts;
import dev.veldar.combat.HitSources;
import dev.veldar.command.Delivery;
import dev.veldar.data.EdgeState;
import dev.veldar.data.VeldarAttachments;
import dev.veldar.rescue.DebtDamage;

/**
 * What the main mod does around a death that made an obelisk (docs/MASTER_POWERS.md «Что появляется», «Что внутри»):
 * <ul>
 * <li>the killer-is-player flag of the record, set at the moment it is made (Свеча and Поминки skip such obelisks): a hit of
 * another player (HitSources.byOtherPlayer), or, for the Lodge's debt (veldar:debt, a source with no entity behind it), the
 * Набат edge's own pvp flag, since the edge is still on him when the debt is collected inside die();</li>
 * <li>the death compass: a vanilla compass that points at the obelisk (LODESTONE_TRACKER, not tracked: no lodestone stands
 * there), named «Компас к обелиску», given to the owner after the respawn together with one chat line with the coordinates. A
 * later death never takes it into its obelisk: the compass is cut out of the record when the obelisk is made, and a death with
 * nothing but the compass makes no obelisk, so the owner gets that compass again after the respawn;</li>
 * <li>the lines of the log, in Russian like the other [Veldar] lines: every creation, take and removal.</li>
 * </ul>
 */
public final class ObeliskDeath {
	// The mark in the compass's custom data (the value is the obelisk's id)
	public static final String COMPASS_MARK = "veldar_obelisk";

	private static volatile @Nullable MinecraftServer server;
	// Owner -> the obelisk his compass led to, when a death with nothing else on him destroyed it (his respawn gives it again)
	private static final Map<UUID, Long> LOST_COMPASS = new ConcurrentHashMap<>();

	private ObeliskDeath() {
	}

	static void init() {
		GravesApi.setKillerDetector(ObeliskDeath::killedByPlayer);
		GravesApi.setLastGroundSupplier(LastGround::resolve);
		GravesApi.CREATED.register(ObeliskDeath::created);
		GravesApi.REMOVED.register(ObeliskDeath::removed);
		GravesApi.TAKEN.register(ObeliskDeath::taken);
		// The End platform's arrival cell is never an obelisk's: the ladder moves on to the next column
		GravesApi.VALID_POS_CHECK_EVENT.register((level, pos) -> !LastGround.blocksArrival(level.dimension().identifier(), pos));
		ServerPlayerEvents.AFTER_RESPAWN.register(ObeliskDeath::afterRespawn);
		// The owner's restore puts every stack back into its slot: the compass that led him here has done its work and must not
		// sit in the slot of one of them
		ObeliskSeams.USE.register((player, grave, pos) -> {
			if (grave.isOwner(player) && !player.isShiftKeyDown()) takeCompasses(player, grave);
		});
	}

	static void server(@Nullable MinecraftServer started) {
		server = started;
		LOST_COMPASS.clear();
	}

	/** The PvP flag: a hit of another player, or the debt of an edge a player's hit put him on. */
	public static boolean killedByPlayer(ServerPlayer victim, DamageSource source) {
		if (source.is(DebtDamage.DEBT)) {
			EdgeState edge = victim.getAttached(VeldarAttachments.EDGE);
			return edge != null && edge.pvp();
		}
		return HitSources.byOtherPlayer(source, victim);
	}

	// ----- The compass

	public static ItemStack compass(Grave grave) {
		ItemStack stack = new ItemStack(Items.COMPASS);
		// A custom name: a game test showed that with a lodestone pointer getHoverName reads «Lodestone Compass» whatever ITEM_NAME says
		stack.set(DataComponents.CUSTOM_NAME, Component.translatable(ObeliskTexts.COMPASS).withStyle(style -> style.withItalic(false)));
		ResourceKey<Level> dimension = ResourceKey.create(Registries.DIMENSION, grave.getLocation().world());
		stack.set(DataComponents.LODESTONE_TRACKER, new LodestoneTracker(Optional.of(GlobalPos.of(dimension, grave.getLocation().blockPos())), false));
		CompoundTag mark = new CompoundTag();
		mark.putLong(COMPASS_MARK, grave.getId());
		stack.set(DataComponents.CUSTOM_DATA, CustomData.of(mark));
		return stack;
	}

	public static boolean isCompass(ItemStack stack) {
		if (!stack.is(Items.COMPASS)) return false;
		CustomData data = stack.get(DataComponents.CUSTOM_DATA);
		return data != null && data.copyTag().contains(COMPASS_MARK);
	}

	/** The id of the obelisk a death compass points at, or -1 for any other stack. */
	static long target(ItemStack stack) {
		return isCompass(stack) ? stack.get(DataComponents.CUSTOM_DATA).copyTag().getLongOr(COMPASS_MARK, -1) : -1;
	}

	/** Takes the death compasses of this obelisk off the player (every Inventory slot); how many went. */
	static int takeCompasses(ServerPlayer player, Grave grave) {
		int taken = 0;
		for (int slot = 0; slot < player.getInventory().getContainerSize(); slot++) {
			ItemStack stack = player.getInventory().getItem(slot);
			if (target(stack) == grave.getId()) {
				player.getInventory().setItem(slot, ItemStack.EMPTY);
				taken++;
			}
		}
		return taken;
	}

	// ----- Events

	private static void created(Grave grave) {
		MinecraftServer started = server;
		LOST_COMPASS.remove(grave.getOwnerId());
		long led = -1;
		for (PositionedItemStack entry : grave.getItems()) {
			if (!entry.isEmpty()) led = Math.max(led, target(entry.stack()));
		}
		// The compass of an earlier death is no loot: it stays out of this obelisk (a death with nothing else makes none)
		if (started != null) grave.removeStack(ObeliskDeath::isCompass, started);
		if (grave.isRemoved()) {
			// Nothing else was on him: the compass is gone with the record, so the respawn gives it again
			if (led >= 0) {
				LOST_COMPASS.put(grave.getOwnerId(), led);
				Veldar.LOGGER.info("[Veldar] {} умер, имея лишь компас к обелиску {}: нового обелиска нет, компас вернётся после возрождения", grave.getOwnerName(), led);
			}
			return;
		}
		int masters = 0;
		int stacks = 0;
		for (PositionedItemStack entry : grave.getItems()) {
			if (entry.isEmpty()) continue;
			stacks++;
			if (Artifacts.isMaster(entry.stack())) masters++;
		}
		Veldar.LOGGER.info("[Veldar] обелиск {} создан: {}, {}, причина «{}», стопок {}, вещей мастеров {}, удар игрока: {}", grave.getId(), grave.getOwnerName(),
			ObeliskTexts.spot(grave.getLocation().world(), grave.getLocation().blockPos()).getString(), grave.getDeathCause().getString(), stacks, masters,
			grave.isKillerPlayer() ? "да" : "нет");
	}

	private static void removed(Grave grave, GraveRemoval reason) {
		String why = switch (reason) {
			case EMPTIED -> "опустошён";
			case BROKEN -> "разрушен";
			case ADMIN -> "убран администратором";
		};
		Veldar.LOGGER.info("[Veldar] обелиск {} ({}) убран: {}, {}", grave.getId(), grave.getOwnerName(), why,
			ObeliskTexts.spot(grave.getLocation().world(), grave.getLocation().blockPos()).getString());
	}

	private static void taken(Grave grave, ServerPlayer player, ItemStack stack) {
		Veldar.LOGGER.info("[Veldar] обелиск {} ({}): {} забрал {} x {}", grave.getId(), grave.getOwnerName(), player.getPlainTextName(), stack.getCount(),
			Artifacts.label(stack).getString());
	}

	/** After a death: the owner gets the compass and one line with the coordinates (nobody else is told where the obelisk is). */
	private static void afterRespawn(ServerPlayer oldPlayer, ServerPlayer player, boolean alive) {
		if (alive) return;
		Optional<Grave> grave = GravesApi.getLastGraveOf(oldPlayer).filter(g -> g.isOwner(player));
		if (grave.isEmpty()) {
			Long led = LOST_COMPASS.remove(player.getUUID());
			if (led != null) grave = GravesApi.getGraveById(led).filter(g -> !g.isRemoved() && g.isOwner(player));
		}
		if (grave.isEmpty()) return;
		Grave owned = grave.get();
		player.sendSystemMessage(ObeliskTexts.where(owned.getLocation().world(), owned.getLocation().blockPos()));
		Delivery.giveOrDrop(player, compass(owned));
	}
}
