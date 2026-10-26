/*
 * Part of veldar-graves, a fork of Universal Graves 3.13.0+26.3 by Patbox (LGPL-3.0-only).
 * Modified by Veldar, 2026-10-26. See NOTICE and CHANGES.md.
 */
package eu.pb4.graves;

import eu.pb4.graves.grave.GraveManager;
import eu.pb4.graves.other.GraveUtils;
import eu.pb4.graves.other.VanillaInventoryMask;
import eu.pb4.graves.registry.GraveBlock;
import eu.pb4.graves.registry.GravesRegistry;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.entity.event.v1.ServerPlayerEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerChunkEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.event.player.UseBlockCallback;
import net.minecraft.resources.Identifier;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

public class GravesMod implements ModInitializer {
    public static final String ID = "veldar_graves";
    public static final Logger LOGGER = LogManager.getLogger("Veldar Graves");

    @Override
    public void onInitialize() {
        GravesRegistry.register();
        GravesApi.registerInventoryMask(Identifier.parse("vanilla"), VanillaInventoryMask.INSTANCE);

        // Start and stop: the registry is rebuilt from the world's data, never kept across a restart
        ServerLifecycleEvents.SERVER_STARTING.register(server -> GraveManager.INSTANCE = null);
        ServerLifecycleEvents.SERVER_STARTED.register(server -> {
            GraveManager.INSTANCE = server.getDataStorage().computeIfAbsent(GraveManager.getType(server));
            GraveManager.INSTANCE.setServer(server);
        });
        ServerLifecycleEvents.SERVER_STOPPED.register(server -> GraveManager.INSTANCE = null);

        // A chunk loaded late: the FRESH time of the obelisks in it is checked on the next tick, not up to a second later
        ServerChunkEvents.CHUNK_LOAD.register((level, chunk, generated) -> {
            if (GraveManager.INSTANCE != null) {
                GraveManager.INSTANCE.onChunkLoaded(level.dimension().identifier(), chunk.getPos().x(), chunk.getPos().z());
            }
        });

        ServerTickEvents.END_SERVER_TICK.register(server -> {
            if (GraveManager.INSTANCE != null) {
                GraveManager.INSTANCE.tick(server);
            }
        });

        // What the dead player's menus and inventory hold after the capture goes to his obelisk at respawn
        // (PlayerListMixin sweeps before vanilla removes the old player; here the new player receives what had no obelisk)
        ServerPlayerEvents.AFTER_RESPAWN.register((oldPlayer, newPlayer, alive) -> {
            if (!alive) {
                GraveUtils.deliverPending(newPlayer);
            }
        });
        ServerLifecycleEvents.SERVER_STOPPED.register(server -> GraveUtils.clearPending());

        // Both gestures go through here: it fires before vanilla's hand and sneak checks, so the owner holding the compass
        // (and a sneaking one) still reach the obelisk
        UseBlockCallback.EVENT.register((player, level, hand, hit) -> {
            var state = level.getBlockState(hit.getBlockPos());
            if (!state.is(GravesRegistry.GRAVE_BLOCK)) {
                return InteractionResult.PASS;
            }
            if (hand != InteractionHand.MAIN_HAND) {
                return level.isClientSide() ? InteractionResult.SUCCESS : InteractionResult.SUCCESS_SERVER;
            }
            return GraveBlock.use(player, level, hit.getBlockPos(), state);
        });
    }

    public static Identifier id(String path) {
        return Identifier.fromNamespaceAndPath(ID, path);
    }
}
