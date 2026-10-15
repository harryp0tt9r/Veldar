package dev.veldar.dev;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;

import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;

import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.SharedSuggestionProvider;
import net.minecraft.core.GlobalPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.players.NameAndId;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.LodestoneTracker;

import dev.veldar.Veldar;
import dev.veldar.VeldarPermissions;
import dev.veldar.artifact.ArtifactFactory;
import dev.veldar.cooldown.CooldownService;
import dev.veldar.data.MasterRegistry;
import dev.veldar.master.MasterDef;
import dev.veldar.master.MasterService;
import dev.veldar.master.Masters;
import dev.veldar.power.PowerContext;
import dev.veldar.power.PowerDef;
import dev.veldar.power.PowerGrant;
import dev.veldar.power.PowerSlot;
import dev.veldar.power.Powers;
import dev.veldar.text.Texts;

/**
 * Development-only helpers for looking at the mod in `runClient` before the real commands (0.1.11) exist. Registered
 * only when FabricLoader reports a development environment, so a release jar never has them, and open only to admins
 * and the host of a singleplayer world: `runServer` and LAN worlds count as development too, and a guest must not
 * reset cooldowns or reissue masters.
 */
public final class DevCommands {
	// A made-up owner, so the caller becomes a stranger to the master
	private static final NameAndId STRANGER = new NameAndId(UUID.nameUUIDFromBytes("veldar-dev-stranger".getBytes()), "Аня");

	private DevCommands() {
	}

	public static void init() {
		CommandRegistrationCallback.EVENT.register((dispatcher, registries, environment) -> dispatcher.register(
			Commands.literal("veldar-dev")
				.requires(DevCommands::allowed)
				.then(Commands.literal("give").then(Commands.argument("master", StringArgumentType.word())
					.suggests((ctx, b) -> SharedSuggestionProvider.suggest(Masters.all().stream().map(MasterDef::path), b))
					.executes(ctx -> give(ctx, master(ctx)))))
				.then(Commands.literal("all").executes(DevCommands::giveAll))
				.then(Commands.literal("frame").executes(DevCommands::frame))
				.then(Commands.literal("stranger").then(Commands.argument("master", StringArgumentType.word())
					.suggests((ctx, b) -> SharedSuggestionProvider.suggest(Masters.all().stream().map(MasterDef::path), b))
					.executes(ctx -> stranger(ctx, master(ctx)))))
				.then(Commands.literal("stage").then(Commands.argument("master", StringArgumentType.word())
					.suggests((ctx, b) -> SharedSuggestionProvider.suggest(Masters.all().stream().map(MasterDef::path), b))
					.then(Commands.argument("stage", IntegerArgumentType.integer(0, Masters.MAX_STAGE))
						.executes(ctx -> stage(ctx, master(ctx), IntegerArgumentType.getInteger(ctx, "stage"))))))
				.then(Commands.literal("point").executes(DevCommands::point))
				.then(Commands.literal("cooldown").then(Commands.argument("power", StringArgumentType.word())
					.suggests((ctx, b) -> SharedSuggestionProvider.suggest(Powers.withCooldown().stream().map(Identifier::getPath), b))
					.executes(ctx -> cooldown(ctx, Identifier.tryBuild(Veldar.MOD_ID, StringArgumentType.getString(ctx, "power"))))))
				.then(Commands.literal("reset").executes(DevCommands::reset))));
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

	private static int give(CommandContext<CommandSourceStack> ctx, Optional<MasterDef> def) throws CommandSyntaxException {
		if (def.isEmpty()) return fail(ctx, "Нет такой вещи мастера.");
		ServerPlayer player = ctx.getSource().getPlayerOrException();
		ItemStack stack = MasterService.reissue(ctx.getSource().getServer(), def.get(), player.nameAndId()).stack();
		if (!player.getInventory().add(stack))
			player.level().addFreshEntity(new ItemEntity(player.level(), player.getX(), player.getY(), player.getZ(), stack));
		return ok(ctx, Component.literal("Выдано: ").append(Texts.master(def.get().id())).append("."));
	}

	private static int giveAll(CommandContext<CommandSourceStack> ctx) throws CommandSyntaxException {
		for (MasterDef def : Masters.all()) give(ctx, Optional.of(def));
		return 1;
	}

	private static int frame(CommandContext<CommandSourceStack> ctx) throws CommandSyntaxException {
		ServerPlayer player = ctx.getSource().getPlayerOrException();
		return switch (ArtifactFactory.frame(player.getMainHandItem(), player.nameAndId(), 0)) {
			case FRAMED -> ok(ctx, "Оправлено.");
			case ALREADY_ARTIFACT -> fail(ctx, "Это уже артефакт.");
			case NOT_FRAMEABLE -> fail(ctx, "Эту вещь не оправить.");
		};
	}

	private static int stranger(CommandContext<CommandSourceStack> ctx, Optional<MasterDef> def) {
		if (def.isEmpty()) return fail(ctx, "Нет такой вещи мастера.");
		MasterRegistry.Change change = MasterService.setOwner(ctx.getSource().getServer(), def.get().id(), STRANGER);
		return change == MasterRegistry.Change.CHANGED ? ok(ctx, "Владелец теперь Аня, вы чужой.") : fail(ctx, refusal(change));
	}

	private static int stage(CommandContext<CommandSourceStack> ctx, Optional<MasterDef> def, int stage) {
		if (def.isEmpty()) return fail(ctx, "Нет такой вещи мастера.");
		MasterRegistry.Change change = MasterService.setStage(ctx.getSource().getServer(), def.get().id(), stage);
		return change == MasterRegistry.Change.CHANGED ? ok(ctx, "Ступень: " + stage + ".") : fail(ctx, refusal(change));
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

	// Points the held stack (the lodestar) at the caller's current position, as the Hearth will in 0.1.13
	private static int point(CommandContext<CommandSourceStack> ctx) throws CommandSyntaxException {
		ServerPlayer player = ctx.getSource().getPlayerOrException();
		player.getMainHandItem().set(DataComponents.LODESTONE_TRACKER,
			new LodestoneTracker(Optional.of(GlobalPos.of(player.level().dimension(), player.blockPosition())), false));
		return ok(ctx, "Звезда смотрит сюда. Отойдите и повернитесь.");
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

	private static int reset(CommandContext<CommandSourceStack> ctx) throws CommandSyntaxException {
		CooldownService.resetAll(ctx.getSource().getPlayerOrException());
		return ok(ctx, "Перезарядки сброшены.");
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
