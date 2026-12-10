package dev.veldar.item;

import java.util.function.Consumer;

import net.minecraft.ChatFormatting;
import net.minecraft.core.Holder;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.food.FoodProperties;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.ItemUseAnimation;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.item.component.Consumable;
import net.minecraft.world.item.component.TooltipDisplay;
import net.minecraft.world.level.Level;

import dev.veldar.data.Oskomina;
import dev.veldar.data.VeldarAttachments;
import dev.veldar.mana.ManaService;
import dev.veldar.mana.ManaStats;
import dev.veldar.net.VeldarNetworking;
import dev.veldar.text.Texts;

/** Field credits are granted only at the end of the vanilla item-use hold. */
public final class EtherConsumableItem extends Item {
	public static final int INFUSION_UNITS = 12;

	private final int units;
	private final ManaStats.Income source;

	private EtherConsumableItem(Properties properties, int units, ManaStats.Income source) {
		super(properties);
		this.units = units;
		this.source = source;
	}

	public static Item infusion(Properties properties) {
		Consumable drink = Consumable.builder().consumeSeconds(1.6F).animation(ItemUseAnimation.DRINK)
			.sound(SoundEvents.GENERIC_DRINK).hasConsumeParticles(false).build();
		FoodProperties food = new FoodProperties.Builder().nutrition(2).alwaysEdible().build();
		return new EtherConsumableItem(properties.stacksTo(16).food(food, drink),
			INFUSION_UNITS, ManaStats.Income.INFUSION);
	}

	public static Item shard(Properties properties, int units) {
		Consumable burn = Consumable.builder().consumeSeconds(1F).animation(ItemUseAnimation.NONE)
			.sound(Holder.direct(SoundEvents.AMETHYST_BLOCK_CHIME)).hasConsumeParticles(false).build();
		return new EtherConsumableItem(properties.component(DataComponents.CONSUMABLE, burn), units, ManaStats.Income.SHARD);
	}

	@Override
	public InteractionResult use(Level level, Player player, InteractionHand hand) {
		if (!player.isAlive() || player.isSpectator()) return InteractionResult.PASS;
		// Predict the same hold as vanilla so even an early release sends the release packet.
		if (player instanceof ServerPlayer serverPlayer && !player.isUsingItem()
				&& availableCredit(serverPlayer, worldTick(serverPlayer)) == 0) {
			VeldarNetworking.refuseConsumable(serverPlayer, hand, this);
			return InteractionResult.FAIL;
		}
		return super.use(level, player, hand);
	}

	@Override
	public ItemStack finishUsingItem(ItemStack stack, Level level, LivingEntity entity) {
		if (!(entity instanceof ServerPlayer player) || !player.isAlive() || player.isSpectator()) return stack;
		long now = worldTick(player);
		int centi = availableCredit(player, now);
		if (centi == 0) return stack;
		int credited = ManaService.credit(player, centi, source);
		if (credited == 0) return stack;
		player.setAttached(VeldarAttachments.OSKOMINA, VeldarAttachments.oskomina(player).withCredit(now, credited));
		return super.finishUsingItem(stack, level, entity);
	}

	private static long worldTick(ServerPlayer player) {
		return player.level().getServer().overworld().getGameTime();
	}

	private int availableCredit(ServerPlayer player, long now) {
		int centi = Math.min(units * 100, ManaService.maxCenti(player) - ManaService.centi(player));
		if (centi == 0) {
			player.sendOverlayMessage(Component.translatable(Texts.MANA_CONSUMABLE_FULL));
			return 0;
		}
		long wait = VeldarAttachments.oskomina(player).waitTicks(now, centi);
		if (wait > 0) {
			player.sendOverlayMessage(Component.translatable(Texts.MANA_CONSUMABLE_SATED, Oskomina.countdown(wait)));
			return 0;
		}
		return centi;
	}

	@Override
	public void appendHoverText(ItemStack stack, TooltipContext context, TooltipDisplay display,
			Consumer<Component> lines, TooltipFlag flag) {
		String key = source == ManaStats.Income.INFUSION ? Texts.MANA_INFUSION_TOOLTIP : Texts.MANA_SHARD_TOOLTIP;
		lines.accept(Component.translatable(key, units).withStyle(ChatFormatting.GRAY));
	}
}
