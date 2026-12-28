package dev.veldar.izbornik;

import java.util.List;

import org.jspecify.annotations.Nullable;

import com.mojang.blaze3d.platform.cursor.CursorTypes;
import dev.veldar.Veldar;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.navigation.ScreenRectangle;
import net.minecraft.client.resources.sounds.AbstractTickableSoundInstance;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.client.sounds.SoundEngine;
import net.minecraft.network.chat.Component;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.FormattedCharSequence;

final class BookFriend {
	static final int WIDE_FRAME = 80;
	static final int COMPACT_FRAME = 44;
	static final int COMPACT_COLUMN = 60;
	static final int GAP = 8;
	private static final int READ_TICKS = 100;
	private static final int PORTRAIT_INSET = 4;
	private static final int TEXT_INSET = 6;
	private static final int TITLE_GAP = 4;
	private static final int[] STARS = {12, 17, 68, 13, 17, 48, 67, 37, 54, 9};
	private static final Component NAME = Component.translatable("menu.veldar.izbornik.friend.name");
	private static boolean greeted;

	private enum Line {
		GREETING("greeting"), INVITATION("invitation");

		final String key;
		Line(String key) { this.key = key; }

		Component text() {
			return Component.translatable("menu.veldar.izbornik.friend." + key);
		}
	}

	private @Nullable Line line;
	private @Nullable Voice voice;
	private int started;
	private int end;

	static void register() {
		FriendPortrait.register();
		ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> greeted = false);
	}

	void tick(Minecraft client, int ticks, BookAnimation animation) {
		if (!animation.readable()) return;
		if (!greeted && !animation.turning()) {
			greeted = true;
			speak(client, Line.GREETING, ticks, animation);
		}
		if (voice != null) {
			if (client.getSoundManager().isActive(voice)) end = Math.max(end, ticks + 14);
			else voice = null;
		}
		if (line != null && ticks >= end) stop(client);
	}

	void invite(Minecraft client, int ticks, BookAnimation animation) {
		if (line == null && greeted) speak(client, Line.INVITATION, ticks, animation);
	}

	private void speak(Minecraft client, Line next, int ticks, BookAnimation animation) {
		line = next;
		started = ticks;
		end = ticks + READ_TICKS;
		String language = client.getLanguageManager().getSelected();
		// Veldar uses Russian dialogue in the default language file too.
		if (language.equals("en_us")) language = "ru_ru";
		var event = Veldar.id("izbornik.friend." + next.key + "." + language);
		var sounds = client.getSoundManager();
		var definition = sounds.getSoundEvent(event);
		if (definition == null || definition.getWeight() == 0) return;
		var instance = new Voice(SoundEvent.createVariableRangeEvent(event), animation);
		if (sounds.play(instance) != SoundEngine.PlayResult.NOT_STARTED) voice = instance;
	}

	void stop(Minecraft client) {
		if (voice != null) client.getSoundManager().stop(voice);
		voice = null;
		line = null;
	}

	@Nullable Component subtitle() {
		return line == null ? null : line.text();
	}

	static int dialogueHeight(Font font, int width) {
		int maxRows = 0;
		for (Line option : Line.values()) {
			maxRows = Math.max(maxRows, font.split(option.text(), width - 2 * TEXT_INSET).size());
		}
		return panelHeight(font, maxRows);
	}

	private static int panelHeight(Font font, int rows) {
		return 2 * TEXT_INSET + font.lineHeight * (1 + rows) + TITLE_GAP;
	}

	ScreenRectangle dialogueBounds(Font font, ScreenRectangle frame, int textWidth) {
		var rows = subtitleRows(font, textWidth);
		return rows.isEmpty() ? ScreenRectangle.empty() : dialogueBounds(font, frame, textWidth, rows.size());
	}

	private static ScreenRectangle dialogueBounds(Font font, ScreenRectangle frame, int textWidth, int rows) {
		return new ScreenRectangle(frame.left() - (textWidth - frame.width()) / 2, frame.bottom() + GAP,
			textWidth, panelHeight(font, rows));
	}

	private List<FormattedCharSequence> subtitleRows(Font font, int textWidth) {
		return line == null ? List.of() : font.split(line.text(), textWidth - 2 * TEXT_INSET);
	}

	void draw(GuiGraphicsExtractor g, Font font, ScreenRectangle frame, int textWidth,
			int mouseX, int mouseY, float time, float glance, float openingAge, boolean ready) {
		int x = frame.left(), y = frame.top(), size = frame.width();
		boolean hover = ready && line == null && frame.containsPoint(mouseX, mouseY);
		if (hover) g.requestCursor(CursorTypes.POINTING_HAND);
		drawMount(g, frame, hover ? 0xff66999e : 0xff41646c, 0xff0a121d, 0xff202e36);
		for (int i = 0; i < STARS.length; i += 2) {
			int starX = x + STARS[i] * size / WIDE_FRAME;
			int starY = y + STARS[i + 1] * size / WIDE_FRAME;
			g.fill(starX, starY, starX + 1, starY + 1, i == 0 ? 0xff45616b : 0xff2e434e);
		}
		float invitationAge = line == Line.INVITATION ? time - started : -1;
		var interior = new ScreenRectangle(x + PORTRAIT_INSET, y + PORTRAIT_INSET,
			size - 2 * PORTRAIT_INSET, size - 2 * PORTRAIT_INSET);
		FriendPortrait.draw(g, interior, time, glance, openingAge, invitationAge);
		int arm = size == WIDE_FRAME ? 8 : 6;
		drawCorner(g, x, y, 1, 1, arm);
		drawCorner(g, frame.right(), y, -1, 1, arm);
		drawCorner(g, x, frame.bottom(), 1, -1, arm);
		drawCorner(g, frame.right(), frame.bottom(), -1, -1, arm);

		var rows = subtitleRows(font, textWidth);
		if (!rows.isEmpty()) drawDialogue(g, font, dialogueBounds(font, frame, textWidth, rows.size()), rows);
	}

	private static void drawDialogue(GuiGraphicsExtractor g, Font font, ScreenRectangle bounds,
			List<FormattedCharSequence> rows) {
		drawMount(g, bounds, 0xff385058, 0xff20252b, 0xff151a22);
		int x = bounds.left() + TEXT_INSET;
		int y = bounds.top() + TEXT_INSET;
		g.text(font, NAME, x, y, 0xffa4cdd0, true);
		y += font.lineHeight;
		g.fill(x, y + 1, bounds.right() - TEXT_INSET, y + 2, 0xff435258);
		y += TITLE_GAP;
		for (var row : rows) {
			g.text(font, row, x, y, 0xfff3e5c7, true);
			y += font.lineHeight;
		}
	}

	private static void drawMount(GuiGraphicsExtractor g, ScreenRectangle bounds, int edge, int top, int bottom) {
		int x = bounds.left(), y = bounds.top(), right = bounds.right(), end = bounds.bottom();
		g.fill(x + 2, y + 2, right + 2, end + 2, 0x800a1016);
		g.fill(x + 2, y, right - 2, end, 0xff11151b);
		g.fill(x + 1, y + 1, right - 1, end - 1, 0xff303840);
		g.fill(x, y + 2, x + 1, end - 2, 0xff171b22);
		g.fill(right - 1, y + 2, right, end - 2, 0xff171b22);
		g.fill(x + 2, y + 2, right - 2, end - 2, edge);
		g.fillGradient(x + 3, y + 3, right - 3, end - 3, top, bottom);
	}

	private static void drawCorner(GuiGraphicsExtractor g, int x, int y, int dx, int dy, int arm) {
		int x2 = x + 2 * dx, x3 = x + 3 * dx, x4 = x + 4 * dx;
		int y2 = y + 2 * dy, y3 = y + 3 * dy, y4 = y + 4 * dy;
		cornerFill(g, x2, y + dy, x + arm * dx, y2, 0xff777263);
		cornerFill(g, x + dx, y2, x2, y + arm * dy, 0xff615f55);
		cornerFill(g, x4, y2, x + (arm - 1) * dx, y3, 0xff4a4b47);
		cornerFill(g, x2, y4, x3, y + (arm - 1) * dy, 0xff444744);
		cornerFill(g, x2, y3, x + 5 * dx, y4, 0xff619398);
		cornerFill(g, x3, y2, x4, y + 5 * dy, 0xff619398);
		cornerFill(g, x3, y3, x4, y4, 0xffa6c2bf);
	}

	private static void cornerFill(GuiGraphicsExtractor g, int x1, int y1, int x2, int y2, int color) {
		g.fill(Math.min(x1, x2), Math.min(y1, y2), Math.max(x1, x2), Math.max(y1, y2), color);
	}

	private static final class Voice extends AbstractTickableSoundInstance {
		private final BookAnimation animation;

		Voice(SoundEvent event, BookAnimation animation) {
			super(event, SoundSource.VOICE, SoundInstance.createUnseededRandom());
			this.animation = animation;
			relative = true;
			attenuation = SoundInstance.Attenuation.NONE;
		}

		@Override
		public void tick() {
			volume = animation.turning() ? 0 : 1;
		}
	}
}
