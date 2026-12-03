package dev.veldar.dev;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;

import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.SharedSuggestionProvider;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.players.NameAndId;
import net.minecraft.world.item.ItemStack;

import eu.pb4.graves.GravesApi;
import eu.pb4.graves.grave.Grave;

import dev.veldar.Veldar;
import dev.veldar.VeldarPermissions;
import dev.veldar.command.Delivery;
import dev.veldar.cooldown.CooldownService;
import dev.veldar.data.MasterRegistry;
import dev.veldar.grave.ObeliskDrain;
import dev.veldar.grave.ObeliskTexts;
import dev.veldar.mana.ManaRules;
import dev.veldar.master.MasterDef;
import dev.veldar.master.MasterService;
import dev.veldar.master.Masters;
import dev.veldar.power.PowerContext;
import dev.veldar.power.PowerDef;
import dev.veldar.power.PowerGrant;
import dev.veldar.power.PowerSlot;
import dev.veldar.power.Powers;
import dev.veldar.power.table.PowerRules;
import dev.veldar.power.table.PowerTables;
import dev.veldar.text.Texts;

/**
 * Development-only helpers under /veldar dev, for looking at the mod in `runClient`: what the real commands (0.1.11)
 * do not cover. all gives every master, stranger makes the caller a stranger to a master, cooldown starts a power's
 * cooldown (the lodestar's pointer comes from the lit Hearth since 0.1.13, so the old point helper is gone), obelisk list
 * prints the death obelisks of the server and obelisk drain what the one who asks loses a second now (0.2.7). Attached
 * only when FabricLoader reports a development environment, so a release jar never has them, and open only to admins
 * and the host of a singleplayer world: `runServer` and LAN worlds count as development too, and a guest must not
 * reissue masters.
 */
public final class DevCommands {
	// A made-up owner, so the caller becomes a stranger to the master
	private static final NameAndId STRANGER = new NameAndId(UUID.nameUUIDFromBytes("veldar-dev-stranger".getBytes()), "Аня");

	private DevCommands() {
	}

	// The dev node of the /veldar root (command/VeldarCommands)
	public static LiteralArgumentBuilder<CommandSourceStack> node() {
		return Commands.literal(Texts.CMD_DEV)
			.requires(DevCommands::allowed)
			.then(Commands.literal("all").executes(DevCommands::giveAll))
			.then(Commands.literal("stranger").then(Commands.argument("master", StringArgumentType.word())
				.suggests((ctx, b) -> SharedSuggestionProvider.suggest(Masters.all().stream().map(MasterDef::path), b))
				.executes(ctx -> stranger(ctx, master(ctx)))))
			.then(Commands.literal("obelisk")
				.then(Commands.literal("list").executes(DevCommands::obeliskList))
				.then(Commands.literal("drain").executes(DevCommands::obeliskDrain)))
			.then(Commands.literal("cooldown").then(Commands.argument("power", StringArgumentType.word())
				.suggests((ctx, b) -> SharedSuggestionProvider.suggest(Powers.withCooldown().stream().map(Identifier::getPath), b))
				.executes(ctx -> cooldown(ctx, Identifier.tryBuild(Veldar.MOD_ID, StringArgumentType.getString(ctx, "power"))))));
	}

	// An admin, or the player who hosts the singleplayer world (also with cheats off)
	private static boolean allowed(CommandSourceStack source) {
		ServerPlayer player = source.getPlayer();
		return VeldarPermissions.isAdmin(source) || player != null && source.getServer().isSingleplayerOwner(player.nameAndId());
	}

	// A word that is no valid path (upper case, '+') names no master instead of failing the command
	private static Optional<MasterDef> master(CommandContext<CommandSourceStack> ctx) {
		return Optional.ofNullable(Identifier.tryBuild(Veldar.MOD_ID, StringArgumentType.getString(ctx, "master"))).flatMap(Masters::byId);
	}

	// Every master, reissued to the caller: the earlier instances fall silent
	private static int giveAll(CommandContext<CommandSourceStack> ctx) throws CommandSyntaxException {
		ServerPlayer player = ctx.getSource().getPlayerOrException();
		// Delivery to a dead player is lost on respawn (`execute as` can name one)
		if (!player.isAlive()) return fail(ctx, "Сначала возродитесь.");
		for (MasterDef def : Masters.all()) {
			Delivery.giveOrDrop(player, MasterService.reissue(ctx.getSource().getServer(), def, player.nameAndId()).stack());
		}
		return ok(ctx, "Выданы все вещи мастеров.");
	}

	private static int stranger(CommandContext<CommandSourceStack> ctx, Optional<MasterDef> def) {
		if (def.isEmpty()) return fail(ctx, "Нет такой вещи мастера.");
		MasterRegistry.Change change = MasterService.setOwner(ctx.getSource().getServer(), def.get().id(), STRANGER);
		return change == MasterRegistry.Change.CHANGED ? ok(ctx, "Владелец теперь Аня, вы чужой.") : fail(ctx, refusal(change));
	}

	// Why a registry write changed nothing
	private static String refusal(MasterRegistry.Change change) {
		return switch (change) {
			case CHANGED, UNCHANGED -> "Уже так, ничего не изменилось.";
			case NO_ENTRY -> "Эта вещь мастера ещё не выдана.";
			case FULL -> "Список допуска полон.";
			case OUT_OF_RANGE -> "Такой ступени у этой вещи нет.";
		};
	}

	/**
	 * Starts the power's cooldown through CooldownService with the stack that carries it: the main hand, the worn armor,
	 * then the rest of the inventory. Shows the overlay without the keys (0.1.10).
	 */
	private static int cooldown(CommandContext<CommandSourceStack> ctx, @Nullable Identifier power) throws CommandSyntaxException {
		ServerPlayer player = ctx.getSource().getPlayerOrException();
		if (power == null || Powers.def(power).isEmpty()) return fail(ctx, "Нет такой силы.");
		ItemStack carrier = null;
		PowerGrant grant = null;
		List<ItemStack> stacks = new ArrayList<>();
		for (PowerSlot slot : PowerSlot.values()) stacks.add(player.getItemBySlot(slot.equipmentSlot()));
		for (int i = 0; i < player.getInventory().getContainerSize(); i++) stacks.add(player.getInventory().getItem(i));
		for (ItemStack stack : stacks) {
			Optional<PowerGrant> found = Powers.grant(stack, power);
			if (found.isPresent() && found.get().hasCooldown()) {
				carrier = stack;
				grant = found.get();
				break;
			}
		}
		if (carrier == null) return fail(ctx, "У вас нет вещи с этой силой и перезарядкой.");
		int ticks = CooldownService.start(PowerContext.of(player, carrier, grant));
		return ok(ctx, Component.literal("Перезарядка «").append(PowerDef.name(power)).append("»: ").append(Texts.duration(ticks)).append("."));
	}

	// Every death obelisk of the server, one line each: «3: Аня, FRESH, сила 100, 12 64 -3 Верхний мир, стопок 5»
	private static int obeliskList(CommandContext<CommandSourceStack> ctx) {
		Collection<Grave> all = GravesApi.getAllGraves();
		if (all.isEmpty()) return ok(ctx, "Обелисков нет.");
		for (Grave grave : all) {
			ok(ctx, Component.literal(grave.getId() + ": " + grave.getOwnerName() + ", " + grave.getState() + ", сила " + grave.getPower() + ", ")
				.append(ObeliskTexts.spot(grave.getLocation().world(), grave.getLocation().blockPos())).append(", стопок " + grave.stackCount() + (grave.isKillerPlayer() ? ", удар игрока" : "")));
		}
		return all.size();
	}

	// What the caller loses a second to the obelisks now: the share, the Ether in hundredths, how many obelisks are in reach
	private static int obeliskDrain(CommandContext<CommandSourceStack> ctx) throws CommandSyntaxException {
		ServerPlayer player = ctx.getSource().getPlayerOrException();
		PowerRules rules = PowerTables.server().rules();
		double share = ObeliskDrain.share(player, rules);
		int near = GravesApi.getGravesNear(player.level().dimension().identifier(), player.getX(), player.getY(), player.getZ(), rules.obeliskDrainRadius()).size();
		return ok(ctx, "Обелисков в радиусе " + rules.obeliskDrainRadius() + ": " + near + ". Доля резерва в секунду: " + share + ", это "
			+ ObeliskDrain.amountCenti(share, ManaRules.reserve(player), rules.obeliskDrainPeriod()) + " сотых за проход.");
	}

	private static int ok(CommandContext<CommandSourceStack> ctx, String text) {
		return ok(ctx, Component.literal(text));
	}

	private static int ok(CommandContext<CommandSourceStack> ctx, Component text) {
		ctx.getSource().sendSuccess(() -> text, false);
		return 1;
	}

	private static int fail(CommandContext<CommandSourceStack> ctx, String text) {
		ctx.getSource().sendFailure(Component.literal(text));
		return 0;
	}
}
