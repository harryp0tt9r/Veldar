package dev.veldar.item;

import java.util.ArrayList;
import java.util.List;

import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.component.ItemLore;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.block.Block;

import dev.veldar.hearth.HearthService;

/**
 * The item of Последний Очаг: one per stack, never inside a shulker box or bundle. Anyone holding it may light the
 * Hearth where none burns (A54); while one is lit elsewhere the server refuses the placement (HearthService).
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

	// One lit Hearth per server: the server refuses; the client cannot know and predicts, the server sends the slots again
	@Override
	public InteractionResult place(BlockPlaceContext context) {
		if (context.getLevel() instanceof ServerLevel level && HearthService.refusesPlacement(level, context.getPlayer())) {
			return InteractionResult.FAIL;
		}
		return super.place(context);
	}

	@Override
	public boolean canFitInsideContainerItems() {
		return false;
	}
}
