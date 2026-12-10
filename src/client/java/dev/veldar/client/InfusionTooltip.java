package dev.veldar.client;

import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;

import net.fabricmc.fabric.api.client.item.v1.ItemTooltipCallback;

import dev.veldar.data.Oskomina;
import dev.veldar.data.VeldarAttachments;
import dev.veldar.item.EtherConsumableItem;
import dev.veldar.item.VeldarItems;
import dev.veldar.text.Texts;

final class InfusionTooltip {
	private InfusionTooltip() {
	}

	static void register() {
		ItemTooltipCallback.EVENT.register((stack, context, flag, lines) -> {
			if (!stack.is(VeldarItems.ETHER_INFUSION)) return;
			Minecraft client = Minecraft.getInstance();
			if (!client.isSameThread() || client.player == null) return;
			// The vanilla time packet carries the world's persistent game time in every dimension.
			long tick = client.player.level().getGameTime();
			Oskomina history = VeldarAttachments.oskomina(client.player);
			ClientMana.View mana = ClientMana.forPlayer(client.player);
			int credit = EtherConsumableItem.INFUSION_UNITS * 100;
			if (mana != null) credit = Math.min(credit, mana.maxCenti() - mana.centi());
			long wait = history.waitTicks(tick, credit);
			long remaining = history.waitTicks(tick, Oskomina.LIMIT_CENTI);
			String key = wait > 0 ? Texts.MANA_CONSUMABLE_SATED : Texts.MANA_SATED_TOOLTIP;
			if (remaining > 0) {
				lines.add(Component.translatable(key, Oskomina.countdown(wait > 0 ? wait : remaining))
					.withStyle(ChatFormatting.GRAY));
			}
		});
	}
}
