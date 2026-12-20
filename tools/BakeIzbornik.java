package dev.veldar.izbornik;

import java.awt.image.BufferedImage;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Random;
import javax.imageio.ImageIO;

import static dev.veldar.izbornik.BookShape.*;

/**
 * javac -d /tmp/iz-model src/client/java/dev/veldar/izbornik/BookShape.java tools/BakeIzbornik.java
 * java -cp /tmp/iz-model dev.veldar.izbornik.BakeIzbornik
 */
public class BakeIzbornik {
	private static final Path ASSETS = Path.of("src/main/resources/assets/veldar");
	private static final Random NOISE = new Random(502);

	public static void main(String[] args) throws Exception {
		var elements = new ArrayList<String>();
		for (Box box : PARTS) {
			var faces = new ArrayList<String>();
			for (String face : new String[]{"north", "south", "east", "west", "up", "down"}) {
				boolean side = face.equals("east") || face.equals("west");
				boolean end = face.equals("up") || face.equals("down");
				var mat = box.material();
				if (mat == Material.PAPER && (side || end)) mat = Material.CUT;
				int w = side ? box.d() : box.w(), h = end ? box.d() : box.h();
				int u = mat.u, v = mat.v;
				faces.add("\"" + face + "\":{\"texture\":\"#book\",\"uv\":[" +
					u/4.0 + "," + v/4.0 + "," + (u+w)/4.0 + "," + (v+h)/4.0 + "]}");
			}
			double x = 2.25 + box.x()/2.0, y = 16 - box.y()/2.0, z = 6 + box.z()/2.0;
			elements.add("    {\"from\":[" + x + "," + (y-box.h()/2.0) + "," + z + "],\"to\":[" +
				(x+box.w()/2.0) + "," + y + "," + (z+box.d()/2.0) + "],\n     \"faces\":{" + String.join(",", faces) + "}}");
		}
		Files.writeString(ASSETS.resolve("models/item/izbornik.json"), """
			{
			  "textures":{"book":"veldar:item/izbornik","particle":"#book"},
			  "display":{
			    "gui":{"rotation":[31,23,11],"scale":[0.83,0.83,0.83]},
			    "ground":{"rotation":[90,0,0],"translation":[0,2,0],"scale":[0.55,0.55,0.55]},
			    "fixed":{"rotation":[0,180,0],"scale":[0.9,0.9,0.9]},
			    "thirdperson_righthand":{"rotation":[65,0,0],"translation":[0,2,1],"scale":[0.55,0.55,0.55]},
			    "firstperson_righthand":{"rotation":[-34,-18,8],"translation":[-1.8,3.5,-1],"scale":[0.41,0.41,0.41]}
			  },
			  "elements":[
			""" + String.join(",\n", elements) + "\n  ]\n}\n");
		var atlas = new BufferedImage(64, 64, BufferedImage.TYPE_INT_RGB);
		for (int y = 0; y < 32; y++) for (int x = 0; x < 32; x++) {
			atlas.setRGB(x, y, tint(0x303855, NOISE.nextInt(-8, 9)));
			atlas.setRGB(x, y+32, tint(0xe0c49c, NOISE.nextInt(-10, 10) - (y%3 == 0 ? 18 : 0)));
			int edge = Math.min(Math.min(x, 24-x), Math.min(y, 29-y));
			int paper = edge == 1 ? 0xc8a571 : tint(0xf6e5bf, NOISE.nextInt(-4, 4) - Math.max(0, 4-x)*8);
			atlas.setRGB(x+32, y+32, paper);
			if (x < 8) for (int i = 0; i < 3; i++) {
				int rgb = new int[]{0x49536a, 0x8996a6, 0x99a6b2}[i];
				int glint = y == 0 || x == 0 ? 18 : i == 2 && (x == 3 || y == 3) ? -20 : 0;
				atlas.setRGB(32+8*i+x, y, tint(rgb, glint + NOISE.nextInt(-14, 15)));
			}
		}
		int[][] gem = {{0x60c9ed,0x95f8fa,0xcbfffa,0xffedf8,0xefbadf},
			{0x81e0f6,0xebffff,0xaff7f6,0xbcdff5,0xffdefc},{0x54c4df,0x92f1ed,0x81e2f7,0xccd4ff,0xa19ee6},
			{0x478ac7,0x64c9ef,0x65bbeb,0x99acee,0x7a85c9}};
		for (int y = 0; y < 4; y++) for (int x = 0; x < 5; x++) atlas.setRGB(56+x, y, gem[y][x]);
		detailBinding(atlas);
		writeRunes();
		// Match the rubbing in the guardhouse entry, including the two short crossbar ends.
		var stone = new BufferedImage(16, 16, BufferedImage.TYPE_INT_RGB);
		for (int y = 0; y < 16; y++) for (int x = 0; x < 16; x++) {
			int rim = Math.min(Math.min(x, 15-x), Math.min(y, 15-y));
			int rgb = switch (rim) {
				case 0 -> 0x474951;
				case 1 -> 0x999995;
				case 2 -> 0x54545a;
				default -> 0x6b7076;
			};
			if ((x == 7 || x == 8) && y >= 4 && y <= 12 || y == 7 && x >= 4 && x <= 11
					|| (x == 4 || x == 11) && y >= 6 && y <= 8) rgb = 0xdfbc7c;
			stone.setRGB(x, y, tint(rgb, NOISE.nextInt(-10, 11)));
		}
		ImageIO.write(stone, "png", ASSETS.resolve("textures/block/guard_sign.png").toFile());
	}

	// Keep a single model texel per half pixel of geometry, even in the close-up view.
	private static void detailBinding(BufferedImage atlas) throws Exception {
		for (int x : new int[]{6, 19}) for (int y : new int[]{5, 26}) {
			int dx = x < 13 ? 1 : -1, dy = y < 16 ? 1 : -1;
			atlas.setRGB(x, y, 0x748198);
			atlas.setRGB(x + dx, y, 0x46506e);
			atlas.setRGB(x, y + dy, 0x46506e);
			atlas.setRGB(x + dx, y + dy, 0x222a48);
		}
		// The inner page uses the unused centre of the cut-edge tile.
		for (int y = 1; y < 30; y++) for (int x = 0; x < 25; x++) {
			int dx = Math.abs(x - 12), dy = Math.abs(y - 15);
			int rgb = atlas.getRGB(32 + x, 32 + y);
			if (dx + dy == 7 || dx == 0 && dy <= 9 || dy == 0 && dx <= 7) rgb = 0xb98959;
			if (dx + dy == 4 || dx + dy <= 1) rgb = 0x43767d;
			atlas.setRGB(5 + x, 34 + y, rgb);
		}
		ImageIO.write(atlas, "png", ASSETS.resolve("textures/item/izbornik.png").toFile());
	}

	private static void writeRunes() throws Exception {
		var runes = new BufferedImage(224, 124, BufferedImage.TYPE_INT_ARGB);
		var g = runes.createGraphics();
		var copper = new java.awt.Color(0xad7941);
		var ink = new java.awt.Color(0x60412f);
		var blue = new java.awt.Color(0x206571);
		g.setColor(copper);
		g.setStroke(new java.awt.BasicStroke(2));
		g.drawOval(16, 22, 80, 80);
		g.drawOval(24, 30, 64, 64);
		for (int i = 0; i < 8; i++) {
			double angle = i * Math.PI / 4;
			int x = (int)Math.round(56 + Math.cos(angle) * 36);
			int y = (int)Math.round(62 + Math.sin(angle) * 36);
			g.fillRect(x - 2, y - 2, 4, 4);
		}
		g.setColor(blue);
		for (int i = 0; i < 4; i++) {
			g.drawPolygon(new int[]{56, 64, 56, 48}, new int[]{16, 54, 47, 54}, 4);
			g.fillPolygon(new int[]{56, 64, 56}, new int[]{16, 54, 47}, 3);
			g.rotate(Math.PI / 2, 56, 62);
		}
		g.fillPolygon(new int[]{56, 64, 56, 48}, new int[]{52, 62, 72, 62}, 4);
		// Two centred flourishes bracket the inscription. Each rune has its own pen path.
		g.translate(168, 0);
		for (int y : new int[]{12,112}) {
			g.setColor(copper);
			g.drawLine(-39, y, -12, y);
			g.drawLine(12, y, 39, y);
			g.setColor(blue);
			g.fillPolygon(new int[]{0, 7, 0, -7}, new int[]{y-6, y, y+6, y}, 4);
		}
		String[][] inscription = {
			{"17 046", "0628", "17 315", "6082", "17 248"},
			{"17 042", "048 246", "06 035 58", "1537 68", "17 35"},
			{"048 17", "2068 34", "17 315", "2860 45", "246 17"}
		};
		g.setStroke(new java.awt.BasicStroke(3, java.awt.BasicStroke.CAP_SQUARE, java.awt.BasicStroke.JOIN_BEVEL));
		for (int row = 0; row < inscription.length; row++) {
			g.setColor(row == 0 ? blue : ink);
			for (int col = 0; col < inscription[row].length; col++) {
				int x = (col - 2) * 20 - 5, y = 26 + row * 28;
				for (String path : inscription[row][col].split(" ")) {
					for (int j = 1; j < path.length(); j++) {
						int a = path.charAt(j-1)-'0', b = path.charAt(j)-'0';
						g.drawLine(x+a%3*5, y+a/3*8, x+b%3*5, y+b/3*8);
					}
				}
			}
		}
		g.dispose();
		ImageIO.write(runes, "png", ASSETS.resolve("textures/gui/izbornik/runes.png").toFile());
	}

	private static int tint(int rgb, int offset) { return rgb + offset * 0x010101; }
}
