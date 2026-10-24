package dev.veldar.client;

import org.jspecify.annotations.Nullable;

import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;

import dev.veldar.net.ManaPayload;
import dev.veldar.text.Texts;

/**
 * The client's view of its own Ether, from ManaPayload (the server decides, the client only shows what it was told):
 * null before the first payload and after a disconnect. One immutable value in a volatile field, replaced whole, since
 * tooltips are built off the client thread too. The drop gauge of step 0.2.5 draws from this object; until then the
 * numbers show in an item tooltip and in an interim action bar line after a spend (ManaLine).
 */
public final class ClientMana {
	public record View(int centi, int maxCenti, int rateCentiPerSec, byte zone, byte flags) {
		// Whole units, rounded down, as every text shows them
		public int units() {
			return centi / 100;
		}

		public int maxUnits() {
			return maxCenti / 100;
		}

		public boolean spent() {
			return (flags & ManaPayload.FLAG_SPENT) != 0;
		}

		public boolean bedWarm() {
			return (flags & ManaPayload.FLAG_BED_WARM) != 0;
		}
	}

	private static volatile @Nullable View view;

	private ClientMana() {
	}

	public static @Nullable View get() {
		return view;
	}

	public static boolean received() {
		return view != null;
	}

	static void set(ManaPayload payload) {
		view = new View(payload.centi(), payload.maxCenti(), payload.rateCentiPerSec(), payload.zone(), payload.flags());
	}

	static void clear() {
		view = null;
	}

	// «Эфир: 7 из 10» in the given color; the whole units of the view, rounded down
	public static MutableComponent line(View view, ChatFormatting color) {
		return Component.translatable(Texts.MANA_LINE, view.units(), view.maxUnits()).withStyle(color);
	}
}
