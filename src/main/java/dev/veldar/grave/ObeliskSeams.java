package dev.veldar.grave;

import java.util.UUID;

import net.minecraft.core.BlockPos;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.item.ItemStack;

import net.fabricmc.fabric.api.event.Event;
import net.fabricmc.fabric.api.event.EventFactory;
import net.fabricmc.fabric.api.event.player.UseBlockCallback;

import eu.pb4.graves.GravesApi;
import eu.pb4.graves.grave.Grave;
import eu.pb4.graves.registry.GravesRegistry;

import dev.veldar.Veldar;
import dev.veldar.artifact.ArtifactData;
import dev.veldar.artifact.Artifacts;

/**
 * What the later steps plug into (docs/dev/MASTER_POWERS.md «Hooks»), built in 0.2.7 with no behaviour of their own:
 * <ul>
 * <li>MASTER_CAPTURED: every master stack that goes into an obelisk is reported with the obelisk's id, dimension and position
 * and the stack's instance (the Призыв of 0.3.15 learns where a master lies from it; the module never reads the master registry);</li>
 * <li>removeStack: takes the stack of one instance out of an obelisk, also when its chunk is not loaded; an emptied FRESH or OPEN
 * obelisk is then removed with EMPTIED (the record goes now, the block when its chunk loads);</li>
 * <li>USE: a living player who is not a spectator used either half of an obelisk with the main hand (the Поминки rite of 0.4.9),
 * told before the module acts.</li>
 * </ul>
 * The root check (GravesApi.setRootCheck), the XP that goes in (GravesApi.setXpCalculation) and the drain's exemptions
 * (ObeliskDrain.addExemption) are the other seams; the module has a safe default for each.
 */
public final class ObeliskSeams {
	/** A master stack put into an obelisk: where, and which instance. A twin or a blank carries an instance too; the listener decides. */
	public record MasterCapture(long obelisk, Identifier dimension, BlockPos pos, UUID instance, Identifier master) {
	}

	@FunctionalInterface
	public interface MasterCaptured {
		void captured(MasterCapture capture);
	}

	@FunctionalInterface
	public interface ObeliskUse {
		void used(ServerPlayer player, Grave grave, BlockPos pos);
	}

	public static final Event<MasterCaptured> MASTER_CAPTURED = EventFactory.createArrayBacked(MasterCaptured.class,
		listeners -> capture -> {
			for (MasterCaptured listener : listeners) listener.captured(capture);
		});

	public static final Event<ObeliskUse> USE = EventFactory.createArrayBacked(ObeliskUse.class, listeners -> (player, grave, pos) -> {
		for (ObeliskUse listener : listeners) listener.used(player, grave, pos);
	});

	// The phase of UseBlockCallback that runs ahead of the module's own (which answers the use and ends the chain)
	private static final Identifier EARLY = Veldar.id("obelisk_use");

	private ObeliskSeams() {
	}

	static void init() {
		GravesApi.STACK_CAPTURED.register(ObeliskSeams::stackCaptured);
		UseBlockCallback.EVENT.addPhaseOrdering(EARLY, Event.DEFAULT_PHASE);
		UseBlockCallback.EVENT.register(EARLY, (player, level, hand, hit) -> {
			if (hand != InteractionHand.MAIN_HAND || level.isClientSide() || !(player instanceof ServerPlayer serverPlayer)) return InteractionResult.PASS;
			// UseBlockCallback runs before the spectator check and for a dead player: the module does nothing for either, so no listener hears of it
			if (serverPlayer.isSpectator() || !serverPlayer.isAlive()) return InteractionResult.PASS;
			if (!level.getBlockState(hit.getBlockPos()).is(GravesRegistry.GRAVE_BLOCK)) return InteractionResult.PASS;
			GravesApi.getGraveAtCell(level.dimension().identifier(), hit.getBlockPos()).ifPresent(grave -> USE.invoker().used(serverPlayer, grave, hit.getBlockPos()));
			return InteractionResult.PASS;
		});
	}

	private static void stackCaptured(Grave grave, ItemStack stack) {
		ArtifactData data = Artifacts.data(stack);
		if (data == null || data.master().isEmpty()) return;
		MasterCapture capture = new MasterCapture(grave.getId(), grave.getLocation().world(), grave.getLocation().blockPos(), data.instance(), data.master().get());
		Veldar.LOGGER.info("[Veldar] обелиск {} ({}): внутри вещь мастера {}, экземпляр {}", grave.getId(), grave.getOwnerName(), Artifacts.label(stack).getString(),
			data.instance());
		MASTER_CAPTURED.invoker().captured(capture);
	}

	/**
	 * Removes the stack(s) of this instance from the obelisk's record; true when one was there. Works with the chunk unloaded.
	 * The caller (Призыв) issues the new instance first, so what is removed here is already an inert twin.
	 */
	public static boolean removeStack(MinecraftServer server, long obeliskId, UUID instance) {
		return GravesApi.removeStack(server, obeliskId, stack -> {
			ArtifactData data = Artifacts.data(stack);
			return data != null && instance.equals(data.instance());
		});
	}
}
