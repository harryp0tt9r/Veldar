package dev.veldar.test;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Properties;
import java.util.Set;

import javax.imageio.ImageIO;

import net.fabricmc.loader.api.FabricLoader;

import dev.veldar.Veldar;
import dev.veldar.hud.DropShape;
import dev.veldar.hud.HudConfig;
import dev.veldar.hud.HudNumbers;
import dev.veldar.hud.HudRect;
import dev.veldar.hud.HudRows;
import dev.veldar.hud.HudTexts;
import dev.veldar.hud.ManaHudLayout;

/**
 * The rules of the flask that need no picture and no game class (0.2.5), so the server game tests run them and the client test
 * runs them again beside the real ones: the table of the glass is monotonic and by area (built from the shipped mask sprite, read
 * from the jar), the percent is floored and never 0% above zero or 100% before full, the settings parse and fall back, the flask
 * never touches a vanilla widget, the armor cooldown row or the signs row in any corner at any of the widths of the design, and
 * the numbers the design gives for the rows (two icons at 427, three at 480, the lift to H - 55 at 320; the signs at the centre -
 * 148). Each check is its own method, so a test can name the rule it broke.
 */
final class HudPureChecks {
	static final int[][] SIZES = {{320, 240}, {427, 240}, {480, 270}, {640, 360}};
	// The same with the big windows at GUI scale 1, where the scale of the flask doubles
	static final int[][] SIZES_BOTH = {{320, 240}, {427, 240}, {480, 270}, {640, 360}, {1280, 720}, {1920, 1080}};

	private HudPureChecks() {
	}

	static void check(boolean condition, String message) {
		if (!condition) throw new AssertionError(message);
	}

	/** The shipped mask sprite as the jar holds it, read the way a test can (the client reads the same file with its own loader). */
	static DropShape shippedShape() {
		Path path = FabricLoader.getInstance().getModContainer(Veldar.MOD_ID).orElseThrow().findPath("assets/veldar/textures/gui/sprites/mana/drop_mask.png").orElseThrow();
		try (InputStream stream = Files.newInputStream(path)) {
			java.awt.image.BufferedImage image = ImageIO.read(stream);
			return DropShape.fromMask(image.getWidth(), image.getHeight(), (x, y) -> (image.getRGB(x, y) >>> 24) != 0);
		} catch (IOException e) {
			throw new AssertionError(e);
		}
	}

	// ----- The table of the glass

	static void table(DropShape shape) {
		check(shape.width() == 14 && shape.height() == 22 && shape.total() == 208, "the shipped mask: 14x22 and 208 pixels of glass, got " + shape.width() + "x" + shape.height() + " "
			+ shape.total());
		check(shape.area(0) == 0 && shape.area(22) == shape.total(), "the table starts at 0 and ends at the whole");
		for (int rows = 1; rows <= shape.height(); rows++) {
			check(shape.area(rows) > shape.area(rows - 1), "the area grows with every row: " + rows);
		}
		int before = 0;
		for (int percent = 0; percent <= 100; percent++) {
			int rows = shape.rows(percent / 100.0);
			check(rows >= before, "the row count never goes back: " + percent + "% gave " + rows + " after " + before);
			before = rows;
		}
		check(shape.rows(0.0) == 0 && shape.rows(1.0) == 22, "empty is no rows and full is all");
		check(shape.rows(0.001) == 1, "a flask with a little Ether is not empty: " + shape.rows(0.001));
		check(shape.rows(0.999) == 21, "a flask that is not full is not full: " + shape.rows(0.999));
		// By area: the marks of the design on this mask, and not half the rows at half the Ether
		int[] expected = {3, 6, 9, 12, 17};
		int[] percents = {10, 30, 50, 70, 90};
		for (int i = 0; i < percents.length; i++) {
			check(shape.rows(percents[i] / 100.0) == expected[i], percents[i] + "% sits at row " + expected[i] + " from the bottom, got " + shape.rows(percents[i] / 100.0));
		}
		check(shape.rows(0.5) != Math.round(0.5 * shape.height()), "half the Ether is not half the height: " + shape.rows(0.5));
		double half = Math.abs(shape.area(shape.rows(0.5)) - shape.total() * 0.5);
		check(half <= 14.0, "but half the area, within a row: off by " + half);
		check(shape.rows(0.10) < shape.rows(0.25) && shape.rows(0.25) < shape.rows(0.30) && shape.rows(0.30) < shape.rows(0.50) && shape.rows(0.50) < shape.rows(0.75),
			"the marks of the design are on different rows");
		// A plain box has the same share in every row, so a table by area equals a table by height there
		DropShape box = DropShape.fromMask(4, 4, (x, y) -> true);
		check(box.total() == 16 && box.rows(0.5) == 2 && box.rows(0.25) == 1 && box.rows(0.75) == 3, "a box: the rows follow the share");
		// A shape wider at the top needs more rows for half: the table is the shape's, not the height's
		DropShape funnel = DropShape.fromMask(8, 4, (x, y) -> x >= y && x < 8 - y);
		check(funnel.total() == 8 + 6 + 4 + 2 && funnel.rows(0.5) == 3, "a shape wide at the top: half the glass is three rows of four: " + funnel.rows(0.5));
		check(!shape.outline().isEmpty(), "the outline of the frame is known");
		for (int[] pixel : shape.outline()) {
			check(pixel[0] >= 0 && pixel[0] < 18 && pixel[1] >= 0 && pixel[1] < 26, "an outline pixel is inside the 18x26 frame: " + pixel[0] + "," + pixel[1]);
			int gx = pixel[0] - 2;
			int gy = pixel[1] - 2;
			boolean glass = gy >= 0 && gy < shape.height() && gx >= shape.left(gy) && gx < shape.right(gy);
			check(!glass, "an outline pixel is not glass: " + pixel[0] + "," + pixel[1]);
		}
	}

	// ----- The number beside the flask

	static void percent() {
		check(HudNumbers.percent(0, 1000) == 0, "empty is 0%");
		check(HudNumbers.percent(1, 1000) == 1 && HudNumbers.percent(9, 1000) == 1, "a little is 1%, never 0%");
		check(HudNumbers.percent(10, 1000) == 1 && HudNumbers.percent(19, 1000) == 1 && HudNumbers.percent(20, 1000) == 2, "floored: 1.9% is 1%");
		check(HudNumbers.percent(360, 1000) == 36 && HudNumbers.percent(650, 1800) == 36 && HudNumbers.percent(500, 1000) == 50, "36% and 50%");
		check(HudNumbers.percent(999, 1000) == 99 && HudNumbers.percent(995, 1000) == 99, "not full is never 100%");
		check(HudNumbers.percent(1799, 1800) == 99, "one hundredth short of full is 99%");
		check(HudNumbers.percent(1000, 1000) == 100 && HudNumbers.percent(1200, 1000) == 100, "full is 100%");
		check(HudNumbers.percent(5, 0) == 0 && HudNumbers.percent(-5, 1000) == 0, "no reserve and a negative value are 0%");
		check(HudNumbers.text(HudConfig.Text.PERCENT, 650, 1800).equals("36%"), "the percent text");
		// docs/MANA_CORE.md «Шкала»: the Ether is rounded down to a tenth, a whole number has no fraction, the reserve is whole
		check(HudNumbers.text(HudConfig.Text.UNITS, 650, 1800).equals("6.5/18"), "the units text: 6.5/18");
		check(HudNumbers.text(HudConfig.Text.UNITS, 1460, 6700).equals("14.6/67"), "the units text of the design: 14.6/67");
		check(HudNumbers.text(HudConfig.Text.UNITS, 1500, 6700).equals("15/67"), "a whole number has no fraction: 15/67");
		check(HudNumbers.text(HudConfig.Text.UNITS, 1498, 6700).equals("14.9/67"), "14.98 shows 14.9, never 15");
		check(HudNumbers.text(HudConfig.Text.UNITS, 1499, 6700).equals("14.9/67") && HudNumbers.text(HudConfig.Text.UNITS, 1491, 6700).equals("14.9/67"), "all of 14.90 to 14.99 are 14.9");
		check(HudNumbers.text(HudConfig.Text.UNITS, 5, 6700).equals("0/67"), "5 hundredths are 0/67, not rounded up");
		check(HudNumbers.text(HudConfig.Text.UNITS, 10, 6700).equals("0.1/67") && HudNumbers.text(HudConfig.Text.UNITS, 1, 1000).equals("0/10"), "a tenth is 0.1, a hundredth 0");
		check(HudNumbers.text(HudConfig.Text.UNITS, 3600, 4900).equals("36/49"), "36/49");
		check(HudNumbers.text(HudConfig.Text.UNITS, 6700, 6700).equals("67/67") && HudNumbers.text(HudConfig.Text.UNITS, 6699, 6700).equals("66.9/67"), "full is 67/67, one hundredth short is 66.9");
		check(HudNumbers.text(HudConfig.Text.UNITS, 1000, 1050).equals("10/10") && HudNumbers.text(HudConfig.Text.UNITS, -3, 1000).equals("0/10"), "the reserve floors; a negative is 0");
		check(HudNumbers.ether(1460).equals("14.6") && HudNumbers.reserve(6799).equals("67"), "the same functions feed the tooltip line");
		check(HudNumbers.text(HudConfig.Text.OFF, 650, 1800).isEmpty(), "off is no text");
	}

	// ----- The settings

	static void config() {
		HudConfig d = HudConfig.DEFAULT;
		check(d.corner() == HudConfig.Corner.BOTTOM_RIGHT && d.offsetX() == 0 && d.offsetY() == 0 && d.text() == HudConfig.Text.UNITS
			&& d.display() == HudConfig.Display.MASTER_ITEM && !d.reduceMotion() && d.scale() == HudConfig.Scale.AUTO, "the defaults of the design");

		Properties good = new Properties();
		good.setProperty("hud.corner", "TOP_LEFT");
		good.setProperty("hud.offset_x", "-5");
		good.setProperty("hud.offset_y", "12");
		good.setProperty("hud.text", "units");
		good.setProperty("hud.display", "always");
		good.setProperty("hud.reduce_motion", "true");
		good.setProperty("hud.scale", "2");
		HudConfig parsed = HudConfig.parse(good);
		check(parsed.corner() == HudConfig.Corner.TOP_LEFT && parsed.offsetX() == -5 && parsed.offsetY() == 12 && parsed.text() == HudConfig.Text.UNITS
			&& parsed.display() == HudConfig.Display.ALWAYS && parsed.reduceMotion() && parsed.scale() == HudConfig.Scale.TWO, "every key parses: " + parsed);

		Properties bad = new Properties();
		bad.setProperty("hud.corner", "MIDDLE");
		bad.setProperty("hud.offset_x", "abc");
		bad.setProperty("hud.offset_y", "99999");
		bad.setProperty("hud.text", "loud");
		bad.setProperty("hud.display", "sometimes");
		bad.setProperty("hud.reduce_motion", "maybe");
		bad.setProperty("hud.scale", "3");
		check(HudConfig.parse(bad).equals(d), "every bad value falls back to its default: " + HudConfig.parse(bad));

		Properties mixed = new Properties();
		mixed.setProperty("hud.corner", "top_right");
		mixed.setProperty("hud.text", "bogus");
		mixed.setProperty("hud.scale", "1");
		mixed.setProperty("hud.unknown", "x");
		HudConfig half = HudConfig.parse(mixed);
		check(half.corner() == HudConfig.Corner.TOP_RIGHT && half.text() == HudConfig.Text.UNITS && half.scale() == HudConfig.Scale.ONE, "a bad key does not spoil a good one: " + half);
		check(HudConfig.parse(new Properties()).equals(d), "no keys: the defaults");
		check(d.with(HudConfig.Setting.TEXT, "числа").text() == HudConfig.Text.UNITS, "the Russian word is taken");
		check(d.with(HudConfig.Setting.TEXT, "UNITS").text() == HudConfig.Text.UNITS, "any case");
		check(d.with(HudConfig.Setting.TEXT, "loud") == null && d.with(HudConfig.Setting.OFFSET_X, "1.5") == null && d.with(HudConfig.Setting.OFFSET_X, "5000") == null,
			"values that do not fit are refused");
		check(d.with(HudConfig.Setting.OFFSET_Y, "+7").offsetY() == 7, "a number may carry a plus");
		check(d.with(HudConfig.Setting.OFFSET_X, "-5").offsetX() == -5, "and a minus");
		// The words the client takes are the words the server completes
		for (HudConfig.Setting setting : HudConfig.Setting.values()) {
			check(new HashSet<>(HudConfig.suggestions(setting)).equals(new HashSet<>(HudTexts.WORDS.get(setting.key()))),
				"the words of " + setting.key() + " agree with the server's: " + HudConfig.suggestions(setting) + " / " + HudTexts.WORDS.get(setting.key()));
			for (String word : HudConfig.suggestions(setting)) check(d.with(setting, word) != null, "«" + word + "» is taken for " + setting.key());
		}
		check(HudConfig.Setting.values().length == HudTexts.SETTINGS.size(), "the same settings");

		// Files: a missing, an empty, a broken and a directory path are all the defaults; a written one reads back
		try {
			Path dir = Files.createTempDirectory("veldar-hud-test");
			check(HudConfig.read(dir.resolve("missing.properties")).equals(d), "a missing file: the defaults");
			Path empty = Files.write(dir.resolve("empty.properties"), new byte[0]);
			check(HudConfig.read(empty).equals(d), "an empty file: the defaults");
			Path garbage = Files.write(dir.resolve("garbage.properties"), new byte[] {(byte) 0xFF, (byte) 0xFE, 0, 0x5C, 0x75, 0x00, (byte) 0x80, '=', '\n', (byte) 0xC3});
			HudConfig fromGarbage = HudConfig.read(garbage);
			check(fromGarbage.equals(d), "a broken file never crashes: " + fromGarbage);
			Path half2 = Files.writeString(dir.resolve("half.properties"), "hud.corner=BOTTOM_LEFT\nhud.text=???\nhud.scale=2\n\\u12");
			HudConfig readHalf = HudConfig.read(half2);
			check(readHalf.equals(d) || (readHalf.corner() == HudConfig.Corner.BOTTOM_LEFT && readHalf.text() == HudConfig.Text.UNITS), "a half-broken file: good keys kept or all defaults: " + readHalf);
			check(HudConfig.read(dir).equals(d), "a directory where the file should be: the defaults");
			Path file = dir.resolve("round.properties");
			HudConfig.useFile(file);
			try {
				HudConfig chosen = d.with(HudConfig.Setting.CORNER, "top_left").with(HudConfig.Setting.TEXT, "off").with(HudConfig.Setting.OFFSET_X, "4");
				chosen.apply();
				check(Files.isRegularFile(file) && Files.readString(file).contains("hud.text=off"), "written with the file's words");
				check(HudConfig.reload().equals(chosen) && HudConfig.current().equals(chosen), "read back as it was written");
			} finally {
				HudConfig.useFile(null);
				d.apply();
			}
		} catch (IOException e) {
			throw new AssertionError(e);
		}
	}

	// ----- Where things stand

	static void layouts() {
		// Scale 2 is the automatic one at GUI scale 1 on a window of 720 or more: its GUI is 1280 wide at least
		for (int[] size : SIZES_BOTH) {
			int w = size[0];
			int h = size[1];
			for (HudConfig.Corner corner : HudConfig.Corner.values()) {
				for (HudConfig.Text text : HudConfig.Text.values()) {
					for (boolean left : new boolean[] {false, true}) {
						for (int scale : w >= 1280 ? new int[] {1, 2} : new int[] {1}) {
							HudConfig config = HudConfig.DEFAULT.with(HudConfig.Setting.CORNER, corner.name()).with(HudConfig.Setting.TEXT, text.name());
							String where = w + "x" + h + " " + corner + " " + text + (left ? " left-handed" : "") + " x" + scale;
							ManaHudLayout.Layout layout = ManaHudLayout.layout(w, h, config, scale, left, 0);
							HudRect foot = layout.footprint();
							List<HudRect> blocked = layout.blocked();
							check(foot.x() >= 0 && foot.y() >= 0 && foot.right() <= w && foot.bottom() <= h, where + ": the footprint is on the screen: " + foot);
							check(layout.drop().w() == 18 * scale && layout.drop().h() == 26 * scale, where + ": the drop is 18x26 times the scale");
							List<HudRect> vanilla = ManaHudLayout.vanilla(w, h, left);
							for (HudRect rect : vanilla) {
								for (HudRect part : blocked) check(!part.intersects(rect), where + ": the flask " + part + " touches the vanilla widget " + rect);
							}
							check(!layout.text().intersects(layout.drop()) || text == HudConfig.Text.OFF, where + ": the number is not on the drop");

							List<HudRect> rects = new ArrayList<>();
							for (int[] place : HudRows.armor(4, w, h, blocked)) {
								HudRect rect = new HudRect(place[0], place[1], HudRows.SIZE, HudRows.SIZE);
								check(!HudRect.meetsAny(blocked, rect.x(), rect.y(), rect.w(), rect.h()), where + ": an armor icon " + rect + " is on the flask " + blocked);
								check(rect.right() <= w - HudRows.MARGIN, where + ": an armor icon is on the screen: " + rect);
								for (HudRect vanillaRect : vanilla) check(!rect.intersects(vanillaRect), where + ": an armor icon touches a vanilla widget: " + rect);
								for (HudRect other : rects) check(!rect.intersects(other), where + ": two armor icons meet");
								rects.add(rect);
							}

							List<int[]> row = HudRows.signs(6, w, h, blocked);
							check(row.size() == 6, where + ": six signs");
							List<HudRect> placed = new ArrayList<>();
							for (int[] place : row) {
								HudRect rect = new HudRect(place[0], place[1], HudRows.SIZE, HudRows.SIZE);
								check(rect.x() >= HudRows.MARGIN && rect.right() <= w && rect.y() >= 0 && rect.bottom() <= h, where + ": a sign is on the screen: " + rect);
								check(!HudRect.meetsAny(blocked, rect.x(), rect.y(), rect.w(), rect.h()), where + ": a sign " + rect + " meets the flask " + blocked);
								for (HudRect vanillaRect : vanilla) check(!rect.intersects(vanillaRect), where + ": a sign touches a vanilla widget: " + rect);
								for (HudRect other : placed) check(!rect.intersects(other), where + ": two signs meet");
								for (HudRect armor : rects) check(!rect.intersects(armor), where + ": a sign meets an armor icon");
								placed.add(rect);
							}
						}
					}
				}
			}
		}
	}

	// The numbers the design names
	static void numbers() {
		HudConfig d = HudConfig.DEFAULT;
		for (int[] size : SIZES) {
			ManaHudLayout.Layout layout = ManaHudLayout.layout(size[0], size[1], d, 1, false, 0);
			check(layout.drop().equals(new HudRect(size[0] - 20, size[1] - 28, 18, 26)), size[0] + ": the drop is at W-20, H-28, 18x26: " + layout.drop());
		}
		// The vanilla widgets the flask keeps clear of, by the numbers of the Hud bytecode (the design): the hotbar at the centre - 91
		// and H - 22, 182x22; the off-hand slot at the centre - 120 (+ 91 for a left-hander) and H - 23, 29x24; the attack indicator at
		// the centre + 97 (- 113) and H - 20, 18x18
		check(ManaHudLayout.vanilla(320, 240, false).equals(List.of(new HudRect(69, 218, 182, 22), new HudRect(40, 217, 29, 24), new HudRect(257, 220, 18, 18))),
			"the vanilla widgets of a right-hander at 320: " + ManaHudLayout.vanilla(320, 240, false));
		check(ManaHudLayout.vanilla(320, 240, true).equals(List.of(new HudRect(69, 218, 182, 22), new HudRect(251, 217, 29, 24), new HudRect(47, 220, 18, 18))),
			"and of a left-hander: " + ManaHudLayout.vanilla(320, 240, true));
		ManaHudLayout.Layout wide = ManaHudLayout.layout(427, 240, d, 1, false, 0);
		check(wide.text().right() == 427 - 24 && wide.text().y() == 240 - 11, "the number's right edge is at W-24 and its bottom at H-2 (top H-11): " + wide.text());
		check(wide.footprint().w() == 18 + 4 + ManaHudLayout.TEXT_UNITS_W && wide.footprint().h() == 26, "the footprint is the drop and the number's zone (units, the default since 0.2.14): " + wide.footprint());
		HudConfig pd = d.with(HudConfig.Setting.TEXT, "percent");
		ManaHudLayout.Layout percent = ManaHudLayout.layout(427, 240, pd, 1, false, 0);
		check(percent.footprint().w() == 46 && percent.footprint().h() == 26, "and with the percent text it is 46x26: " + percent.footprint());

		// The armor row (the numbers of the design are those of the percent text): two icons to a row at 427, three at 480, lifted to H - 55 at 320
		check(HudRows.armor(4, 427, 240, ManaHudLayout.blocked(427, 240, pd)).stream().filter(i -> i[1] == 240 - 19).count() == 2, "two icons in the first row at 427");
		check(HudRows.armor(4, 480, 270, ManaHudLayout.blocked(480, 270, pd)).stream().filter(i -> i[1] == 270 - 19).count() == 3, "three icons in the first row at 480");
		check(HudRows.armor(1, 320, 240, ManaHudLayout.blocked(320, 240, pd)).getFirst()[1] == 240 - 55, "at 320 the row lifts to H - 55: " + HudRows.armor(1, 320, 240, ManaHudLayout.blocked(320, 240, pd)).getFirst()[1]);
		check(HudRows.armor(4, 427, 240, null).stream().filter(i -> i[1] == 240 - 19).count() == 4, "with no flask the old row stands: four in one row at 427");

		// The sign row: first at cx - 148, H - 19, step -18, wraps up by 18 at the left edge 2
		List<int[]> at480 = HudRows.signs(6, 480, 270, null);
		List<Integer> xs = at480.stream().map(p -> p[0]).toList();
		check(xs.equals(List.of(92, 74, 56, 38, 20, 2)) && at480.stream().allMatch(p -> p[1] == 270 - 19), "six signs in one row at 480: " + xs);
		List<int[]> at427 = HudRows.signs(6, 427, 240, null);
		check(at427.stream().map(p -> p[0]).toList().equals(List.of(65, 47, 29, 11, 65, 47)) && at427.get(4)[1] == 240 - 19 - 18, "four and a row up at 427");
		List<int[]> at320 = HudRows.signs(6, 320, 240, null);
		check(at320.size() == 6 && at320.stream().allMatch(p -> p[0] == 12) && at320.get(5)[1] == 240 - 19 - 5 * 18, "one to a row at 320, six rows up");
		check(HudRows.signs(9, 480, 270, null).size() == 6, "at most six");
		// The ring: 60 distinct border pixels, clockwise from the top middle
		Set<String> seen = new HashSet<>();
		for (int i = 0; i < HudRows.perimeter(); i++) {
			int[] pixel = HudRows.ringPixel(i);
			check(pixel[0] == 0 || pixel[0] == 15 || pixel[1] == 0 || pixel[1] == 15, "a ring pixel is on the border: " + pixel[0] + "," + pixel[1]);
			seen.add(pixel[0] + "," + pixel[1]);
		}
		check(seen.size() == 60 && HudRows.ringPixel(0)[0] == 8 && HudRows.ringPixel(0)[1] == 0, "sixty pixels, starting at the top middle");
		check(HudRows.ringPixel(7)[0] == 15 && HudRows.ringPixel(7)[1] == 0, "and reaching the right corner after seven");

		// The corners: TOP_RIGHT sits under the effect icons, the others do not move
		check(ManaHudLayout.layout(427, 240, d.with(HudConfig.Setting.CORNER, "top_right"), 1, false, ManaHudLayout.effectsOffset(false, false)).drop().y() == 3, "top right, no effects");
		check(ManaHudLayout.layout(427, 240, d.with(HudConfig.Setting.CORNER, "top_right"), 1, false, ManaHudLayout.effectsOffset(true, false)).drop().y() == 28, "top right under the good effects: 3 + 25");
		check(ManaHudLayout.layout(427, 240, d.with(HudConfig.Setting.CORNER, "top_right"), 1, false, ManaHudLayout.effectsOffset(true, true)).drop().y() == 54, "and under the harmful ones: 3 + 51");
		check(ManaHudLayout.layout(427, 240, d.with(HudConfig.Setting.CORNER, "top_right"), 1, false, ManaHudLayout.effectsOffset(false, true)).drop().y() == 54, "harmful alone: vanilla draws them at y 27, so also 3 + 51");
		check(ManaHudLayout.effectsOffset(false, false) == 0 && ManaHudLayout.effectsOffset(true, false) == 25 && ManaHudLayout.effectsOffset(false, true) == 51
			&& ManaHudLayout.effectsOffset(true, true) == 51, "effects offset of all four combinations");
		check(ManaHudLayout.layout(427, 240, d.with(HudConfig.Setting.CORNER, "bottom_left"), 1, false, 0).drop().equals(new HudRect(2, 240 - 28, 18, 26)), "bottom left");
		check(ManaHudLayout.layout(427, 240, d.with(HudConfig.Setting.CORNER, "top_left"), 1, false, 0).drop().equals(new HudRect(2, 3, 18, 26)), "top left");
		// The offsets move the drop, kept on the screen
		HudConfig moved = d.with(HudConfig.Setting.OFFSET_X, "-30").with(HudConfig.Setting.OFFSET_Y, "-10");
		check(ManaHudLayout.layout(427, 240, moved, 1, false, 0).drop().equals(new HudRect(427 - 20 - 30, 240 - 28 - 10, 18, 26)), "the offsets");
		HudConfig away = d.with(HudConfig.Setting.OFFSET_X, "900").with(HudConfig.Setting.OFFSET_Y, "900");
		check(ManaHudLayout.layout(427, 240, away, 1, false, 0).drop().right() <= 427 && ManaHudLayout.layout(427, 240, away, 1, false, 0).drop().bottom() <= 240, "never off the screen");
		// The scale: auto doubles at GUI scale 1 on a window of 720 or more
		check(ManaHudLayout.resolveScale(HudConfig.Scale.AUTO, 1, 720) == 2 && ManaHudLayout.resolveScale(HudConfig.Scale.AUTO, 1, 719) == 1
			&& ManaHudLayout.resolveScale(HudConfig.Scale.AUTO, 2, 1080) == 1 && ManaHudLayout.resolveScale(HudConfig.Scale.ONE, 1, 2000) == 1
			&& ManaHudLayout.resolveScale(HudConfig.Scale.TWO, 3, 480) == 2, "the scale rule");
	}
}
