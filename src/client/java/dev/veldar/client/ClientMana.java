package dev.veldar.client;

import org.jspecify.annotations.Nullable;

import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;

import dev.veldar.hud.HudNumbers;
import dev.veldar.net.ManaPayload;
import dev.veldar.text.Texts;

/**
 * The client's view of its own Ether, from ManaPayload (the server decides, the client only shows what it was told):
 * null before the first payload and after a disconnect. One immutable value in a volatile field, replaced whole, since
 * tooltips are built off the client thread too. The flask (ManaHud) draws from the payload it receives and fills this object
 * for the rest: the numbers of an item tooltip.
 */
public final class ClientMana {
	public record View(int centi, int maxCenti, int rateCentiPerSec, byte zone, byte flags) {
		// The Ether as every text writes it: rounded down to a tenth, a whole number without the fraction (HudNumbers.ether)
		public String units() {
			return HudNumbers.ether(centi);
		}

		public String maxUnits() {
			return HudNumbers.reserve(maxCenti);
		}

		public int personalReserveCenti() {
			return ManaPayload.personalReserveCenti(maxCenti, flags);
		}

		public boolean spent() {
			return (flags & ManaPayload.FLAG_SPENT) != 0;
		}

		public boolean bedWarm() {
			return (flags & ManaPayload.FLAG_BED_WARM) != 0;
		}
	}

	private record Sample(View view, @Nullable LocalPlayer owner, @Nullable ClientLevel level) {
	}

	private static volatile @Nullable Sample sample;

	private ClientMana() {
	}

	public static @Nullable View get() {
		Sample current = sample;
		return current == null ? null : current.view();
	}

	/** Local ambient audio must not reuse a sample from the previous world or player. */
	static @Nullable View forPlayer(LocalPlayer player) {
		Sample current = sample;
		return current != null && current.owner() == player && current.level() == player.level() ? current.view() : null;
	}

	public static boolean received() {
		return sample != null;
	}

	static void set(ManaPayload payload) {
		Minecraft client = Minecraft.getInstance();
		View view = new View(payload.centi(), payload.maxCenti(), payload.rateCentiPerSec(), payload.zone(), payload.flags());
		sample = new Sample(view, client.player, client.level);
	}

	static void clear() {
		sample = null;
	}

	// «Эфир: 14.6 из 67» in the given color, from the same function as the flask's number
	public static MutableComponent line(View view, ChatFormatting color) {
		return Component.translatable(Texts.MANA_LINE, view.units(), view.maxUnits()).withStyle(color);
	}
}
