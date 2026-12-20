package dev.veldar.izbornik;

import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Unit;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.Level;

final class IzbornikItem extends Item {
	IzbornikItem(Properties properties) {
		super(properties);
	}

	@Override
	public InteractionResult use(Level level, Player player, InteractionHand hand) {
		if (player instanceof ServerPlayer actor) {
			actor.openMenu(Izbornik.menu(player.getItemInHand(hand).getHoverName(), Unit.INSTANCE, (id, inventory, owner) -> {
				Knowledge.open(actor);
				return new BookMenu(id, inventory);
			}));
		}
		return InteractionResult.SUCCESS;
	}
}
