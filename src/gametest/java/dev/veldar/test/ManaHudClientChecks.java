package dev.veldar.test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Supplier;

import com.mojang.blaze3d.platform.Window;

import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.renderer.state.gui.BlitRenderState;
import net.minecraft.client.renderer.state.gui.ColoredRectangleRenderState;
import net.minecraft.client.renderer.state.gui.GuiRenderState;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

import dev.veldar.Veldar;
import dev.veldar.client.ArmorCooldownHud;
import dev.veldar.client.ClientSigns;
import dev.veldar.client.HudSettingsCommand;
import dev.veldar.client.ManaHud;
import dev.veldar.client.SignRow;
import dev.veldar.hud.DropShape;
import dev.veldar.hud.HudConfig;
import dev.veldar.hud.HudRows;
import dev.veldar.hud.ManaHudLayout;
import dev.veldar.net.ManaPayload;
import dev.veldar.net.PriceQuotePayload;
import dev.veldar.net.SignsPayload;
import dev.veldar.sign.Sign;
import dev.veldar.sign.SignIds;

/**
 * The checks of the flask that need the game (0.2.5), run on the client beside the pure rules of HudPureChecks (which the server
 * tests run too): the glass the client read from the sprite is the glass the jar holds, the widest numbers fit the zones the layout
 * reserves in the real font, and the fade, the price and the flashes follow what the flask is told.
 */
final class ManaHudClientChecks {
	private ManaHudClientChecks() {
	}

	private static void check(boolean condition, String message) {
		HudPureChecks.check(condition, message);
	}

	/** Everything, on the client thread. */
	static void run(Minecraft mc) {
		DropShape loaded = DropShape.get();
		HudPureChecks.table(loaded);
		DropShape jar = HudPureChecks.shippedShape();
		for (int rows = 0; rows <= loaded.height(); rows++) check(loaded.area(rows) == jar.area(rows), "the client reads the glass the jar holds: row " + rows);
		for (int row = 0; row < loaded.height(); row++) check(loaded.left(row) == jar.left(row) && loaded.right(row) == jar.right(row), "and its outline: row " + row);
		HudPureChecks.percent();
		HudPureChecks.config();
		HudPureChecks.layouts();
		HudPureChecks.numbers();
		fonts(mc);
		state();
		bubble();
		paused(mc);
		command();
		draws(mc);
		wiring(mc);
	}

	// The widest numbers of the design fit the zones the layout reserves for them, in the font of this game
	private static void fonts(Minecraft mc) {
		int percent = mc.font.width("100%");
		int units = mc.font.width("99.9/100");
		check(percent <= ManaHudLayout.TEXT_PERCENT_W, "«100%» is " + percent + " px, the zone is " + ManaHudLayout.TEXT_PERCENT_W);
		check(units <= ManaHudLayout.TEXT_UNITS_W, "«99.9/100» is " + units + " px, the zone is " + ManaHudLayout.TEXT_UNITS_W);
		check(mc.font.width("-40") <= ManaHudLayout.TEXT_PERCENT_W, "the price «-40» fits too");
	}

	// ----- What the flask does with what it is told: the fade, the flashes, the flags

	private static void state() {
		ManaHud.reset();
		ManaHud.receive(new ManaPayload(1000, 1000, 8, (byte) 0, (byte) 0));
		check(ManaHud.fade() == 1.0F && ManaHud.idle() == 0, "a full flask that was just told is bright");
		ManaHud.setIdle(ManaHud.FADE_AFTER - 1);
		check(ManaHud.fade() == 1.0F, "not yet at 199 ticks");
		ManaHud.setIdle(ManaHud.FADE_AFTER);
		check(ManaHud.fade() == ManaHud.FADED, "full for 200 ticks: 35%");
		ManaHud.receive(new ManaPayload(1000, 1000, 8, (byte) 0, (byte) 0));
		check(ManaHud.fade() == ManaHud.FADED, "the same payload again changes nothing");
		ManaHud.receive(new ManaPayload(900, 1000, 8, (byte) 0, ManaPayload.FLAG_SPENT));
		check(ManaHud.fade() == 1.0F && ManaHud.idle() == 0, "a change brings it back at once");
		ManaHud.receive(new ManaPayload(1000, 1000, 8, (byte) 0, (byte) 0));
		ManaHud.setIdle(500);
		check(ManaHud.fade() == ManaHud.FADED, "full again and left alone: faded");
		ManaHud.quote(new PriceQuotePayload(600, PriceQuotePayload.COOLDOWN));
		check(ManaHud.fade() == 1.0F && ManaHud.previewTicks() == ManaHud.PREVIEW_TICKS && ManaHud.previewCenti() == 600 && ManaHud.flashTicks() == 0,
			"a price comes back at once and shows for 30 ticks, with no red flash for a cooldown");
		ManaHud.quote(new PriceQuotePayload(1400, PriceQuotePayload.REFUSED));
		check(ManaHud.flashTicks() == ManaHud.FLASH_TICKS && ManaHud.previewCenti() == 1400, "a refusal flashes for 6 ticks and shows the price");
		ManaHud.receive(new ManaPayload(0, 1000, 8, (byte) 0, (byte) 0));
		ManaHud.setIdle(5000);
		check(ManaHud.fade() == 1.0F, "an empty flask never fades");
		ManaHud.receive(new ManaPayload(500, 1000, 8, (byte) 0, (byte) 0));
		ManaHud.setIdle(5000);
		check(ManaHud.fade() == 1.0F, "nor a half full one");
		// The flags: the drip tick, the Hearth, the second wind
		ManaHud.reset();
		ManaHud.receive(new ManaPayload(800, 1000, 8, (byte) 0, (byte) (ManaPayload.FLAG_SPENT | ManaPayload.FLAG_DRIP)));
		check(ManaHud.glintTicks() == ManaHud.GLINT_TICKS, "a drop's payload flashes the surface for 3 ticks");
		check((ManaHud.flags() & (ManaPayload.FLAG_SPENT | ManaPayload.FLAG_DRIP)) == 0, "the causes are not state");
		ManaHud.receive(new ManaPayload(800, 1000, 24, (byte) 0, (byte) (ManaPayload.FLAG_HEARTH | ManaPayload.FLAG_SECOND_WIND)));
		check((ManaHud.flags() & ManaPayload.FLAG_HEARTH) != 0 && (ManaHud.flags() & ManaPayload.FLAG_SECOND_WIND) != 0, "the Hearth and the second wind are state");
		// A state flag that goes on or off, with the value the same, is a change too: a faded full flask comes back at once (the stored
		// flags are compared, not the causes of the payload)
		for (byte flag : new byte[] {ManaPayload.FLAG_HEARTH, ManaPayload.FLAG_BED_WARM, ManaPayload.FLAG_SECOND_WIND}) {
			ManaHud.reset();
			ManaHud.receive(new ManaPayload(1000, 1000, 8, (byte) 0, (byte) 0));
			ManaHud.setIdle(ManaHud.FADE_AFTER);
			check(ManaHud.fade() == ManaHud.FADED, "full and left alone: faded");
			ManaHud.receive(new ManaPayload(1000, 1000, 8, (byte) 0, flag));
			check(ManaHud.fade() == 1.0F && ManaHud.idle() == 0, "the flag " + flag + " alone brings it back at once");
			ManaHud.setIdle(ManaHud.FADE_AFTER);
			ManaHud.receive(new ManaPayload(1000, 1000, 8, (byte) 0, flag));
			check(ManaHud.fade() == ManaHud.FADED, "the same flag again is no change");
			ManaHud.receive(new ManaPayload(1000, 1000, 8, (byte) 0, (byte) 0));
			check(ManaHud.fade() == 1.0F && ManaHud.idle() == 0, "and the flag going off is");
		}
		ManaHud.reset();
	}

	// The drip bubble rises two pixels over its eight ticks, from none at the start to two at the end, never back down
	private static void bubble() {
		int previous = -1;
		for (int left = ManaHud.BUBBLE_TICKS; left >= 1; left--) {
			int rise = ManaHud.bubbleRise(left);
			check(rise >= 0 && rise <= 2 && rise >= previous, "the bubble with " + left + " ticks left has risen " + rise + " after " + previous);
			previous = rise;
		}
		check(ManaHud.bubbleRise(ManaHud.BUBBLE_TICKS) == 0 && ManaHud.bubbleRise(1) == 2, "from 0 to 2 pixels: " + ManaHud.bubbleRise(ManaHud.BUBBLE_TICKS) + " to " + ManaHud.bubbleRise(1));
	}

	// ----- A paused game

	// A paused single-player game counts nothing: the price, the flashes and the fade stand still with the server's clock, and so do the rings
	private static void paused(Minecraft mc) {
		ManaHud.reset();
		ManaHud.receive(new ManaPayload(1000, 1000, 8, (byte) 0, (byte) 0));
		ManaHud.quote(new PriceQuotePayload(600, PriceQuotePayload.REFUSED));
		for (int i = 0; i < 40; i++) ManaHud.tick(mc.player, true);
		check(ManaHud.previewTicks() == ManaHud.PREVIEW_TICKS && ManaHud.flashTicks() == ManaHud.FLASH_TICKS && ManaHud.idle() == 0,
			"40 paused ticks: the price " + ManaHud.previewTicks() + ", the flash " + ManaHud.flashTicks() + ", idle " + ManaHud.idle());
		ManaHud.tick(mc.player, false);
		check(ManaHud.previewTicks() == ManaHud.PREVIEW_TICKS - 1 && ManaHud.flashTicks() == ManaHud.FLASH_TICKS - 1, "and one live tick counts");
		ManaHud.reset();

		ClientSigns.clear();
		ClientSigns.receive(new SignsPayload(List.of(new Sign(SignIds.TOCSIN, 100, 100, Sign.NO_NUMBER))));
		ClientSigns.Shown shown = ClientSigns.get().getFirst();
		for (int i = 0; i < 30; i++) ClientSigns.advance(true);
		check(ClientSigns.remaining(shown, 0F) == 100, "30 paused ticks: the ring has all its time, " + ClientSigns.remaining(shown, 0F));
		for (int i = 0; i < 10; i++) ClientSigns.advance(false);
		check(ClientSigns.remaining(shown, 0F) == 90, "and 10 live ones take 10: " + ClientSigns.remaining(shown, 0F));
		ClientSigns.clear();
	}

	// ----- /veldar hud

	// The answers of the command: a bad value lists the Russian words beside the file's; a settings file that cannot be written is said
	private static void command() {
		HudConfig before = HudConfig.current();
		try {
			Path dir = Files.createTempDirectory("veldar-hud-command");
			Path file = dir.resolve("hud.properties");
			HudConfig.useFile(file);
			List<Component> bad = HudSettingsCommand.answer(HudConfig.DEFAULT, "text", "loud");
			check(bad.size() == 1 && bad.getFirst().getString().startsWith("Флакон: для настройки «вид числа» не подходит «loud». Можно: percent, units, off, нет, проценты, числа"),
				"a bad value names the words, the Russian ones too: " + bad.stream().map(Component::getString).toList());
			check(HudConfig.current().equals(before), "and changes nothing");
			List<Component> good = HudSettingsCommand.answer(HudConfig.DEFAULT, "text", "units");
			check(good.size() == 1 && good.getFirst().getString().equals("Флакон: вид числа - 36/49."), "a good one is set, said once: " + good.stream().map(Component::getString).toList());
			check(Files.readString(file).contains("hud.text=units"), "and written");
			// The folder of the file is a file: nothing can be written, the setting holds for the game and the player is told
			Path blocker = Files.writeString(dir.resolve("blocker"), "x");
			HudConfig.useFile(blocker.resolve("hud.properties"));
			List<Component> unsaved = HudSettingsCommand.answer(HudConfig.DEFAULT, "text", "off");
			check(unsaved.size() == 2 && HudConfig.current().text() == HudConfig.Text.OFF
				&& unsaved.get(1).getString().equals("Флакон: файл настроек записать не удалось, настройка действует до выхода из игры."),
				"a file that cannot be written is said: " + unsaved.stream().map(Component::getString).toList());
		} catch (IOException e) {
			throw new AssertionError(e);
		} finally {
			HudConfig.useFile(null);
			before.apply();
		}
	}

	// ----- What is drawn

	private static final int RED = 0xFFFF5A44;
	private static final int WASH = 0x40FF5A44;
	private static final int SLICE = 0x80FFF1D6;
	private static final int GLINT = 0xFFE3F7FF;
	private static final int SPARK = 0xFFFFD27A;
	private static final int CREAM = 0xFFFFF1D6;
	private static final int DARK = 0xFF2B1B10;

	private static ManaPayload told(int centi, int flags) {
		return new ManaPayload(centi, 1800, 8, (byte) 0, (byte) flags);
	}

	// The flask drawn off the frame, as the HUD pass would
	private static GuiRenderState flask(Minecraft mc) {
		GuiRenderState state = new GuiRenderState();
		ManaHud.extract(new GuiGraphicsExtractor(mc, state, 0, 0), DeltaTracker.ONE);
		return state;
	}

	private static List<ColoredRectangleRenderState> rects(GuiRenderState state) {
		List<ColoredRectangleRenderState> out = new ArrayList<>();
		state.forEachElement(element -> {
			if (element instanceof ColoredRectangleRenderState rect) out.add(rect);
		}, GuiRenderState.TraverseRange.ALL);
		return out;
	}

	private static long count(List<ColoredRectangleRenderState> rects, int colour) {
		return rects.stream().filter(rect -> rect.col1() == colour).count();
	}

	// The solid colours of the liquid that are neither its body (the gradient row by row) nor the marks: the surface row, which flashes and pulses
	private static Set<Integer> surface(List<ColoredRectangleRenderState> rects) {
		Set<Integer> body = new HashSet<>();
		int h = DropShape.get().height();
		for (int row = 0; row < h; row++) body.add(0xFF000000 | ManaHud.fillAt(row, h));
		Set<Integer> out = new HashSet<>();
		for (ColoredRectangleRenderState rect : rects) {
			int colour = rect.col1();
			if ((colour >>> 24) == 0xFF && !body.contains(colour) && colour != CREAM && colour != DARK && colour != RED) out.add(colour);
		}
		return out;
	}

	// The one-pixel glint rects: the drip bubble (fill hands the larger corner over as x0, y0: sizes by the absolute difference)
	private static List<ColoredRectangleRenderState> bubbles(List<ColoredRectangleRenderState> rects) {
		return rects.stream().filter(rect -> rect.col1() == GLINT && Math.abs(rect.x1() - rect.x0()) == 1 && Math.abs(rect.y1() - rect.y0()) == 1).toList();
	}

	// The two-pixel square at the top of the glass: the spark of the second wind
	private static List<ColoredRectangleRenderState> sparks(List<ColoredRectangleRenderState> rects) {
		return rects.stream().filter(rect -> Math.abs(rect.x1() - rect.x0()) == 2 && Math.abs(rect.y1() - rect.y0()) == 2 && Math.min(rect.y0(), rect.y1()) == 0).toList();
	}

	private static boolean drawn(Minecraft mc) {
		int before = ManaHud.draws();
		flask(mc);
		return ManaHud.draws() == before + 1;
	}

	/**
	 * The flask drawn off the frame in the states the screenshots cannot hold: who sees it (a master item in the pack, or hud.display
	 * always), the refusal's red and its quiet form under reduced motion, the drip bubble rising two pixels in one column, the Hearth's
	 * pulse and its stillness, and the flask at scale 2 where the setting puts it.
	 */
	private static void draws(Minecraft mc) {
		HudConfig before = HudConfig.current();
		try {
			Path dir = Files.createTempDirectory("veldar-hud-draw");
			HudConfig.useFile(dir.resolve("hud.properties"));
			HudConfig master = HudConfig.DEFAULT;
			HudConfig always = HudConfig.DEFAULT.with(HudConfig.Setting.DISPLAY, "always");

			// Who sees it: nothing told, no flask; told but no master item known (hud.display master_item), no flask; display always, the flask
			ManaHud.reset();
			master.apply();
			check(!drawn(mc), "nothing told yet: no flask");
			ManaHud.receive(told(650, 0));
			check(!drawn(mc), "told, but no master item in the pack and display master_item: no flask");
			always.apply();
			check(drawn(mc), "hud.display always: the flask, master item or none");
			master.apply();
			check(!drawn(mc), "and back to master_item: gone again");
			// With the master item looked for in the real pack by the client's own tick, the flask follows what the pack holds
			for (int i = 0; i < 5; i++) ManaHud.tick(mc.player, false);
			check(drawn(mc) == ManaHud.holdsMaster(mc.player.getInventory()), "with the look at the pack done, the flask is drawn exactly when a master item is there");

			// The refusal: red outline and wash on the empty part, the price slice; reduced motion drops the red and keeps the price
			ManaHud.reset();
			always.apply();
			ManaHud.receive(told(650, 0));
			ManaHud.quote(new PriceQuotePayload(600, PriceQuotePayload.REFUSED));
			List<ColoredRectangleRenderState> moving = rects(flask(mc));
			check(count(moving, RED) > 0 && count(moving, WASH) > 0 && count(moving, SLICE) > 0,
				"a refusal draws the red outline " + count(moving, RED) + ", the wash " + count(moving, WASH) + " and the price slice " + count(moving, SLICE));
			always.with(HudConfig.Setting.REDUCE_MOTION, "true").apply();
			List<ColoredRectangleRenderState> still = rects(flask(mc));
			check(count(still, RED) == 0 && count(still, WASH) == 0, "reduced motion: no red " + count(still, RED) + ", no wash " + count(still, WASH));
			check(count(still, SLICE) > 0, "and the price stays");

			// The drip bubble: one pixel, one column, two pixels up over its ticks; none under reduced motion
			ManaHud.reset();
			always.apply();
			ManaHud.receive(told(650, ManaPayload.FLAG_SPENT | ManaPayload.FLAG_DRIP));
			List<Integer> ys = new ArrayList<>();
			Set<Integer> xs = new HashSet<>();
			for (int tick = 0; tick < ManaHud.BUBBLE_TICKS; tick++) {
				List<ColoredRectangleRenderState> bubble = bubbles(rects(flask(mc)));
				check(bubble.size() == 1, "one bubble pixel at tick " + tick + ": " + bubble.size());
				ys.add(Math.min(bubble.getFirst().y0(), bubble.getFirst().y1()));
				xs.add(Math.min(bubble.getFirst().x0(), bubble.getFirst().x1()));
				ManaHud.tick(mc.player, false);
			}
			check(ys.getFirst() - ys.getLast() == 2 && xs.size() == 1, "the bubble rises 2 px in one column: rows " + ys + ", columns " + xs);
			check(bubbles(rects(flask(mc))).isEmpty(), "and is gone when its ticks are");
			ManaHud.receive(told(640, ManaPayload.FLAG_SPENT | ManaPayload.FLAG_DRIP));
			always.with(HudConfig.Setting.REDUCE_MOTION, "true").apply();
			check(bubbles(rects(flask(mc))).isEmpty(), "reduced motion: no bubble");

			// The Hearth: the surface row pulses, three samples a quarter of the period apart never agree; reduced motion keeps it still
			ManaHud.reset();
			always.apply();
			ManaHud.receive(told(650, ManaPayload.FLAG_HEARTH));
			Set<Integer> pulse = new HashSet<>();
			for (int sample = 0; sample < 3; sample++) {
				pulse.addAll(surface(rects(flask(mc))));
				for (int i = 0; i < ManaHud.HEARTH_PERIOD / 4; i++) ManaHud.tick(mc.player, false);
			}
			check(pulse.size() >= 2, "the surface pulses at the Hearth: " + pulse);
			always.with(HudConfig.Setting.REDUCE_MOTION, "true").apply();
			Set<Integer> calm = new HashSet<>();
			for (int sample = 0; sample < 3; sample++) {
				calm.addAll(surface(rects(flask(mc))));
				for (int i = 0; i < ManaHud.HEARTH_PERIOD / 4; i++) ManaHud.tick(mc.player, false);
			}
			check(calm.size() == 1, "and keeps still under reduced motion: " + calm);

			// The second wind: a spark at the tip of the glass while the flag is on, still shown under reduced motion
			ManaHud.reset();
			always.apply();
			ManaHud.receive(told(650, 0));
			check(sparks(rects(flask(mc))).isEmpty(), "no spark without the second wind");
			ManaHud.receive(told(650, ManaPayload.FLAG_SECOND_WIND));
			check(sparks(rects(flask(mc))).size() == 1, "the second wind: one spark at the tip");
			always.with(HudConfig.Setting.REDUCE_MOTION, "true").apply();
			check(sparks(rects(flask(mc))).size() == 1, "and under reduced motion too");
			check(sparks(rects(flask(mc))).getFirst().col1() == SPARK, "and it stays gold, not blue");

			// The Ether is blue (0.2.14): a full flask draws a gradient, light at the top of the glass and the deep end at the bottom row,
			// and nothing of the old amber
			ManaHud.reset();
			always.apply();
			ManaHud.receive(told(1800, 0));
			List<ColoredRectangleRenderState> full = rects(flask(mc));
			int glassH = DropShape.get().height();
			List<ColoredRectangleRenderState> liquid = full.stream().filter(r -> {
				int row = Math.min(r.y0(), r.y1()) - DropShape.BORDER;
				return row >= 0 && row < glassH && r.col1() == (0xFF000000 | ManaHud.fillAt(row, glassH));
			}).sorted((a, b) -> Integer.compare(Math.min(a.y0(), a.y1()), Math.min(b.y0(), b.y1()))).toList();
			check(liquid.size() >= glassH / 2, "the body of a full flask is the gradient rows: " + liquid.size());
			check(count(full, 0xFF000000 | ManaHud.FILL_BOTTOM) > 0, "the last row is the deep blue 2F78E8");
			check(((liquid.getFirst().col1() >> 16) & 0xFF) > ((liquid.getLast().col1() >> 16) & 0xFF), "lighter at the top than at the bottom");
			check(full.stream().noneMatch(r -> r.col1() == 0xFFE8913A || r.col1() == 0xFFFFD27A), "no amber in a calm flask");

			// Scale 2: the frame is drawn twice the size at the place the layout gives
			ManaHud.reset();
			HudConfig two = always.with(HudConfig.Setting.SCALE, "2");
			two.apply();
			ManaHud.receive(told(650, 0));
			check(ManaHud.scale(mc, two) == 2, "hud.scale 2 is scale 2");
			int w = mc.getWindow().getGuiScaledWidth();
			int h = mc.getWindow().getGuiScaledHeight();
			ManaHudLayout.Layout layout = ManaHudLayout.layout(w, h, two, 2, mc.options.mainHand().get() == net.minecraft.world.entity.HumanoidArm.LEFT, 0);
			List<BlitRenderState> blits = new ArrayList<>();
			flask(mc).forEachElement(element -> {
				if (element instanceof BlitRenderState blit && blit.pose().m00() == 2.0F) blits.add(blit);
			}, GuiRenderState.TraverseRange.ALL);
			check(blits.size() == 2 && blits.stream().allMatch(blit -> blit.pose().m20() == layout.drop().x() && blit.pose().m21() == layout.drop().y()),
				"the frame and the shine are drawn at 2x at " + layout.drop() + ": " + blits.size() + " blits");
			check(layout.drop().w() == 36 && layout.drop().h() == 52, "the drop is 36x52: " + layout.drop());
		} catch (IOException e) {
			throw new AssertionError(e);
		} finally {
			HudConfig.useFile(null);
			before.apply();
			ManaHud.reset();
		}
	}

	// ----- The rows round the flask

	// Run with the GUI of this framebuffer size (the window's GUI scale kept), put back after, also when a check fails
	private static <T> T atGui(Minecraft mc, int framebufferWidth, int framebufferHeight, Supplier<T> body) {
		Window window = mc.getWindow();
		int scale = window.getGuiScale();
		int savedWidth = VeldarClientGameTest.windowField(window, "framebufferWidth", null);
		int savedHeight = VeldarClientGameTest.windowField(window, "framebufferHeight", null);
		VeldarClientGameTest.windowField(window, "framebufferWidth", framebufferWidth);
		VeldarClientGameTest.windowField(window, "framebufferHeight", framebufferHeight);
		window.setGuiScale(scale);
		try {
			return body.get();
		} finally {
			VeldarClientGameTest.windowField(window, "framebufferWidth", savedWidth);
			VeldarClientGameTest.windowField(window, "framebufferHeight", savedHeight);
			window.setGuiScale(scale);
		}
	}

	private static List<String> armorAt(Minecraft mc, int framebufferWidth, int framebufferHeight, List<ItemStack> stacks) {
		return atGui(mc, framebufferWidth, framebufferHeight, () -> {
			GuiRenderState state = new GuiRenderState();
			ArmorCooldownHud.draw(new GuiGraphicsExtractor(mc, state, 0, 0), mc, stacks);
			List<String> out = new ArrayList<>();
			state.forEachItem(item -> out.add(item.x() + "," + item.y()));
			return out;
		});
	}

	private static List<String> signsAt(Minecraft mc, int framebufferWidth, int framebufferHeight) {
		return atGui(mc, framebufferWidth, framebufferHeight, () -> {
			GuiRenderState state = new GuiRenderState();
			SignRow.extract(new GuiGraphicsExtractor(mc, state, 0, 0), DeltaTracker.ONE);
			List<String> out = new ArrayList<>();
			state.forEachElement(element -> {
				if (element instanceof BlitRenderState blit && blit.x1() - blit.x0() == 16 && blit.y1() - blit.y0() == 16) out.add(blit.x0() + "," + blit.y0());
			}, GuiRenderState.TraverseRange.ALL);
			return out.stream().sorted().toList();
		});
	}

	private static List<String> places(List<int[]> places) {
		return places.stream().map(place -> place[0] + "," + place[1]).sorted().toList();
	}

	/**
	 * The armor row and the signs row as the HUD really draws them with the flask there: the wiring of ManaHud.footprint into both, which the
	 * pure rows (HudPureChecks) do not reach. The armor row is two icons to a row at 427 wide and three at 480, lifted to H - 55 at 320; the
	 * signs row goes up round a flask in the bottom left corner. The places are compared with the pure rows fed the flask's own rectangles.
	 */
	private static void wiring(Minecraft mc) {
		HudConfig before = HudConfig.current();
		try {
			Path dir = Files.createTempDirectory("veldar-hud-rows");
			HudConfig.useFile(dir.resolve("hud.properties"));
			// The rows of the design are those of the percent text; the default text is the wider «14.6/67» since 0.2.14
			HudConfig right = HudConfig.DEFAULT.with(HudConfig.Setting.TEXT, "percent").with(HudConfig.Setting.DISPLAY, "always");
			HudConfig left = right.with(HudConfig.Setting.CORNER, "bottom_left");
			List<ItemStack> four = List.of(new ItemStack(Items.IRON_HELMET), new ItemStack(Items.IRON_CHESTPLATE), new ItemStack(Items.IRON_LEGGINGS), new ItemStack(Items.IRON_BOOTS));

			ManaHud.reset();
			right.apply();
			ManaHud.receive(told(650, 0));
			check(armorAt(mc, 854, 480, four).equals(List.of("337,221", "355,221", "337,203", "355,203")), "427x240: two icons to a row, round the flask: " + armorAt(mc, 854, 480, four));
			check(armorAt(mc, 960, 540, four).equals(List.of("364,251", "382,251", "400,251", "364,233")), "480x270: three to a row: " + armorAt(mc, 960, 540, four));
			List<String> at320 = armorAt(mc, 640, 480, four);
			check(at320.getFirst().equals("284,185"), "320x240: the row lifts to H - 55: " + at320);
			for (int[] size : new int[][] {{320, 240}, {427, 240}, {480, 270}}) {
				int w = size[0];
				int h = size[1];
				List<String> expected = ArmorCooldownHud.layout(four, w, h, ManaHudLayout.blocked(w, h, right, 1, false, 0)).stream().map(icon -> icon.x() + "," + icon.y()).toList();
				check(armorAt(mc, w * 2, h * 2, four).equals(expected), w + ": the armor row is the pure row round the flask: " + armorAt(mc, w * 2, h * 2, four) + " / " + expected);
			}

			// The signs row: six signs, the flask in the bottom left corner, at three widths; each place is the pure row's round the flask's rectangles
			List<Sign> six = new ArrayList<>();
			for (int i = 0; i < 6; i++) six.add(new Sign(SignIds.CATCH_FALL, 0, 0, i));
			ClientSigns.clear();
			ClientSigns.receive(new SignsPayload(six));
			ManaHud.reset();
			left.apply();
			ManaHud.receive(told(650, 0));
			for (int[] size : new int[][] {{320, 240}, {427, 240}, {480, 270}}) {
				int w = size[0];
				int h = size[1];
				List<String> expected = places(HudRows.signs(6, w, h, ManaHudLayout.blocked(w, h, left, 1, false, 0)));
				List<String> unblocked = places(HudRows.signs(6, w, h, null));
				List<String> drawn = signsAt(mc, w * 2, h * 2);
				check(drawn.equals(expected), w + ": the signs row goes round the flask in the bottom left: " + drawn + " / " + expected);
				if (w == 320) check(!drawn.equals(unblocked), "at 320 the flask in the bottom left is in the way: the row is lifted, not under it");
			}
			// And with the flask in the default corner the sign row is where it always was
			ManaHud.reset();
			right.apply();
			ManaHud.receive(told(650, 0));
			check(signsAt(mc, 854, 480).equals(places(HudRows.signs(6, 427, 240, ManaHudLayout.blocked(427, 240, right, 1, false, 0)))), "427: the signs row beside the flask on the right");
			ClientSigns.clear();

			// A sign without a sprite shows the question mark
			check(SignRow.spriteOf(new Sign(SignIds.TOCSIN, 0, 0, Sign.NO_NUMBER)).equals(Veldar.id("sign/tocsin")), "a sign with art is drawn with its art");
			check(SignRow.spriteOf(new Sign(Veldar.id("no_such_power"), 0, 0, Sign.NO_NUMBER)).equals(SignRow.UNKNOWN), "a sign of ours without art: the question mark");
			check(SignRow.spriteOf(new Sign(Identifier.fromNamespaceAndPath("other", "thing"), 0, 0, Sign.NO_NUMBER)).equals(SignRow.UNKNOWN), "a sign of another namespace: the question mark");
		} catch (IOException e) {
			throw new AssertionError(e);
		} finally {
			HudConfig.useFile(null);
			before.apply();
			ManaHud.reset();
			ClientSigns.clear();
		}
	}
}
