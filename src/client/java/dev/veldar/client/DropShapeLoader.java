package dev.veldar.client;

import java.io.IOException;
import java.io.InputStream;
import java.util.Optional;

import com.mojang.blaze3d.platform.NativeImage;

import net.minecraft.resources.Identifier;
import net.minecraft.server.packs.resources.Resource;
import net.minecraft.server.packs.resources.ResourceManager;

import dev.veldar.Veldar;
import dev.veldar.hud.DropShape;

/** Reads the interior mask of the flask (textures/gui/sprites/mana/drop_mask.png, opaque where there is glass) into a DropShape. */
final class DropShapeLoader {
	static final Identifier MASK = Veldar.id("textures/gui/sprites/mana/drop_mask.png");

	private DropShapeLoader() {
	}

	/** Reads the mask sprite; the full box when it cannot be read (the table then still works, the flask looks square). */
	static DropShape read(ResourceManager manager) {
		Optional<Resource> resource = manager.getResource(MASK);
		if (resource.isEmpty()) {
			Veldar.LOGGER.error("[Veldar] нет рисунка {}: флакон без формы", MASK);
			return DropShape.fromMask(14, 22, (x, y) -> true);
		}
		try (InputStream stream = resource.get().open(); NativeImage image = NativeImage.read(stream)) {
			return DropShape.fromMask(image.getWidth(), image.getHeight(), (x, y) -> (image.getPixel(x, y) >>> 24) != 0);
		} catch (IOException | RuntimeException e) {
			Veldar.LOGGER.error("[Veldar] рисунок {} не прочитан: {}", MASK, e.getMessage());
			return DropShape.fromMask(14, 22, (x, y) -> true);
		}
	}
}
