package dev.veldar.command;

import java.util.Comparator;

import com.mojang.brigadier.builder.LiteralArgumentBuilder;

import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;

import eu.pb4.graves.GravesApi;
import eu.pb4.graves.grave.Grave;
import eu.pb4.graves.grave.GraveManager;
import eu.pb4.graves.grave.GraveState;

import dev.veldar.grave.ObeliskCorruption;

final class ObeliskCommand {
	private ObeliskCommand() {
	}

	static LiteralArgumentBuilder<CommandSourceStack> node() {
		return Commands.literal("obelisk").then(Commands.literal("status").executes(context -> nearby(context.getSource(), "status")))
			.then(Commands.literal("check").executes(context -> nearby(context.getSource(), "check")))
			.then(Commands.literal("cleanse").executes(context -> nearby(context.getSource(), "cleanse")))
			.then(Commands.literal("stop").executes(context -> {
				CommandSourceStack source = context.getSource();
				ObeliskCorruption.stop(source.getServer());
				source.sendSuccess(() -> line("stopped"), false);
				return 1;
			}));
	}

	private static int nearby(CommandSourceStack source, String action) {
		var pos = source.getPosition();
		var level = source.getLevel();
		Grave grave = GravesApi.getGravesNear(level.dimension().identifier(), pos.x, pos.y, pos.z, 16).stream()
			.min(Comparator.comparingDouble(candidate -> ObeliskCorruption.distanceSquared(candidate, pos))).orElse(null);
		if (grave == null) {
			source.sendFailure(line("missing"));
			return 0;
		}
		if (action.equals("cleanse") && grave.getState() == GraveState.ROOTED) {
			ObeliskCorruption.cleanse(level, grave);
			source.sendSuccess(() -> line("cleansed"), false);
			return 1;
		}
		if (action.equals("check") && GraveManager.INSTANCE != null) GraveManager.INSTANCE.checkFresh(source.getServer(), grave);
		source.sendSuccess(() -> switch (grave.getState()) {
			case ROOTED -> line("status_rooted", grave.getOwnerName(), grave.getPower(), ObeliskCorruption.blackenedCount(level, grave),
				ObeliskCorruption.contained(level, grave) ? line("status_contained") : Component.empty());
			case MEMORIAL -> line("status_memorial", grave.getOwnerName());
			case FRESH, OPEN -> line("status_open", grave.getOwnerName());
		}, false);
		return 1;
	}

	private static Component line(String key, Object... args) {
		return Component.translatable("veldar.corruption." + key, args);
	}
}
