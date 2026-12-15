package dev.veldar.grave;

import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;

/**
 * The death obelisk in the main mod (step 0.2.7, package dev.veldar.grave): the block, the stacks, the states and the access
 * rules are the module veldar-graves (a separate LGPL fork of Universal Graves, reached only through GravesApi and its events);
 * everything new of ours lives here, under our own terms.
 * <ul>
 * <li>ObeliskDrain: the drain of the Ether and the «могильщик» exemption, with a seam for the later Свеча and Поминки;</li>
 * <li>ObeliskGuards: the powers that break blocks and a creative break meet an obelisk's halves;</li>
 * <li>ObeliskDeath: the PvP flag, the death compass, the owner's coordinates, the log;</li>
 * <li>LastGround and VoidMove: a void death stands the obelisk on ground;</li>
 * <li>ObeliskSeams: the master capture hook, removeStack and the use event for the recall and the later rites.</li>
 * </ul>
 * Called once, after ManaService.init: the drain runs after the accrual of the same tick.
 */
public final class ObeliskService {
	private ObeliskService() {
	}

	public static void init() {
		ObeliskSeams.init();
		ObeliskGuards.init();
		ObeliskDeath.init();
		LastGround.init();
		VoidMove.init();
		ObeliskDrain.init();
		ObeliskCorruption.init();
		ServerLifecycleEvents.SERVER_STARTED.register(ObeliskDeath::server);
		ServerLifecycleEvents.SERVER_STOPPED.register(server -> ObeliskDeath.server(null));
	}
}
