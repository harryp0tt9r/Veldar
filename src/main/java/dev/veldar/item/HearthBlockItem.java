package dev.veldar.item;

import java.util.ArrayList;
import java.util.List;

import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.component.ItemLore;
import net.minecraft.world.level.block.Block;

/**
 * The item of Последний Очаг: one per stack, never inside a shulker box or bundle. Placement rules (one lit Hearth per
 * server, the keeper) come with HearthService in 0.1.13.
 */
public class HearthBlockItem extends BlockItem {
	public static final int DESC_LINES = 2;

	public HearthBlockItem(Block block, Properties properties) {
		super(block, properties);
	}

	public static String descKey(int line) {
		return "veldar.hearth.desc." + line;
	}

	// The description as default lore: gray, not italic, translated on the client
	public static ItemLore lore() {
		List<Component> lines = new ArrayList<>(DESC_LINES);
		for (int n = 1; n <= DESC_LINES; n++) {
			lines.add(Component.translatable(descKey(n)).withStyle(style -> style.withColor(ChatFormatting.GRAY).withItalic(false)));
		}
		return new ItemLore(lines);
	}

	@Override
	public boolean canFitInsideContainerItems() {
		return false;
	}
}
