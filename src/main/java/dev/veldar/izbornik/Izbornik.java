package dev.veldar.izbornik;

import dev.veldar.Veldar;
import net.fabricmc.fabric.api.menu.v1.ExtendedMenuProvider;
import net.fabricmc.fabric.api.menu.v1.ExtendedMenuType;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Unit;
import net.minecraft.world.MenuProvider;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.MenuConstructor;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.material.MapColor;

public final class Izbornik {
	private static final ResourceKey<Item> BOOK_KEY = ResourceKey.create(Registries.ITEM, Veldar.id("izbornik"));
	private static final ResourceKey<Block> TABLE_KEY = ResourceKey.create(Registries.BLOCK, Veldar.id("research_table"));
	private static final ResourceKey<Item> TABLE_ITEM_KEY = ResourceKey.create(Registries.ITEM, TABLE_KEY.identifier());
	public static final Item BOOK = Registry.register(BuiltInRegistries.ITEM, BOOK_KEY,
		new IzbornikItem(new Item.Properties().setId(BOOK_KEY).stacksTo(1)));
	public static final Block TABLE = Registry.register(BuiltInRegistries.BLOCK, TABLE_KEY,
		new ResearchTableBlock(BlockBehaviour.Properties.of().setId(TABLE_KEY).mapColor(MapColor.COLOR_BROWN)
			.strength(2.5F).sound(SoundType.WOOD).noOcclusion().pushReaction(net.minecraft.world.level.material.PushReaction.IMMOVEABLE)));
	public static final Item TABLE_ITEM = Registry.register(BuiltInRegistries.ITEM, TABLE_ITEM_KEY,
		new BlockItem(TABLE, new Item.Properties().setId(TABLE_ITEM_KEY).useBlockDescriptionPrefix()));

	public static final MenuType<ResearchTableMenu> TABLE_MENU = Registry.register(BuiltInRegistries.MENU, TABLE_KEY.identifier(),
		new ExtendedMenuType<>(ResearchTableMenu::new, net.minecraft.core.BlockPos.STREAM_CODEC));
	public static final MenuType<BookMenu> BOOK_MENU = Registry.register(BuiltInRegistries.MENU, BOOK_KEY.identifier(),
		new ExtendedMenuType<>((id, inventory, ignored) -> new BookMenu(id, inventory), StreamCodec.unit(Unit.INSTANCE)));

	private Izbornik() {
	}

	public static void init() {
		BookMenu.init();
	}

	static <D> MenuProvider menu(Component title, D data, MenuConstructor constructor) {
		return new ExtendedMenuProvider<D>() {
			@Override
			public D getScreenOpeningData(ServerPlayer player) {
				return data;
			}

			@Override
			public Component getDisplayName() {
				return title;
			}

			@Override
			public AbstractContainerMenu createMenu(int id, Inventory inventory, Player player) {
				return constructor.createMenu(id, inventory, player);
			}
		};
	}
}
