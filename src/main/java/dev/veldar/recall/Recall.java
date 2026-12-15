package dev.veldar.recall;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.Optional;
import java.util.List;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;

import net.minecraft.core.UUIDUtil;
import net.minecraft.core.particles.DustParticleOptions;
import net.minecraft.core.particles.ColorParticleOption;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.nbt.NbtOps;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.ComponentUtils;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.SwingAnimation;
import net.minecraft.world.phys.Vec3;

import net.fabricmc.fabric.api.attachment.v1.AttachmentRegistry;
import net.fabricmc.fabric.api.attachment.v1.AttachmentType;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;

import dev.veldar.Veldar;
import dev.veldar.access.Reconciler;
import dev.veldar.artifact.ArtifactSchema;
import dev.veldar.artifact.Artifacts;
import dev.veldar.combat.CombatClock;
import dev.veldar.data.MasterEntry;
import dev.veldar.data.MasterRegistry;
import dev.veldar.data.VeldarAttachments;
import dev.veldar.hearth.HearthService;
import dev.veldar.mana.ManaService;
import dev.veldar.power.KeyPressHandler;
import dev.veldar.power.Notice;
import dev.veldar.scheduler.VeldarScheduler;
import dev.veldar.text.Cues;
import dev.veldar.text.Texts;

public final class Recall {
	public static final Identifier POWER = Veldar.id("recall");
	public static final int ETHER = 1200;
	public static final int COOLDOWN = 2400;

	private record Delivery(UUID transaction, int slot) {
		static final Codec<Delivery> CODEC = RecordCodecBuilder.create(i -> i.group(
			UUIDUtil.CODEC.fieldOf("transaction").forGetter(Delivery::transaction),
			Codec.INT.fieldOf("slot").forGetter(Delivery::slot)
		).apply(i, Delivery::new));
	}

	/** One charge and cooldown, with a receipt for each item delivered in the batch. */
	private record Receipt(UUID transaction, long readyAt, int legacySlot, List<Delivery> deliveries) {
		static final Codec<Receipt> CODEC = RecordCodecBuilder.create(i -> i.group(
			UUIDUtil.CODEC.fieldOf("transaction").forGetter(Receipt::transaction),
			Codec.LONG.fieldOf("ready_at").forGetter(Receipt::readyAt),
			Codec.INT.optionalFieldOf("slot", -1).forGetter(Receipt::legacySlot),
			Delivery.CODEC.listOf().optionalFieldOf("deliveries", List.of()).forGetter(Receipt::deliveries)
		).apply(i, Receipt::new));

		@Nullable Integer deliveredSlot(RecallJournal.Move move) {
			if (!transaction.equals(move.batchId())) return null;
			if (deliveries.isEmpty() && transaction.equals(move.transaction())) return legacySlot < 0 ? move.targetSlot() : legacySlot;
			for (Delivery delivery : deliveries) {
				if (delivery.transaction().equals(move.transaction())) return delivery.slot();
			}
			return null;
		}

		Receipt with(RecallJournal.Move move, int slot) {
			List<Delivery> next = new ArrayList<>(deliveries);
			next.add(new Delivery(move.transaction(), slot));
			return new Receipt(transaction, readyAt, -1, List.copyOf(next));
		}
	}

	private record Plan(RecallJournal.Move move, RecallSource.Located source) {
	}

	/** An empty item with changed=true remains in escrow until a durable withdrawal is confirmed. */
	private record Withdrawal(ItemStack item, boolean changed) {
		private static final Withdrawal REJECTED = new Withdrawal(ItemStack.EMPTY, false);
		private static final Withdrawal PENDING = new Withdrawal(ItemStack.EMPTY, true);
	}

	private record BatchKey(UUID owner, UUID batch) {
	}

	private record Thunder(ServerLevel level, Vec3 point, int tick) {
	}

	private static final Identifier RECEIPT_ID = Veldar.id("recall");
	private static final AttachmentType<Receipt> RECEIPT = AttachmentRegistry.create(RECEIPT_ID,
		builder -> builder.persistent(Receipt.CODEC).copyOnDeath());
	private static final List<Thunder> THUNDER = new ArrayList<>();
	private static @Nullable RecallJournal journal;

	private Recall() {
	}

	public static void init() {
		RecallSource.init();
		ServerLifecycleEvents.SERVER_STARTED.register(server -> journal = new RecallJournal(server));
		ServerLifecycleEvents.SERVER_STOPPED.register(server -> {
			journal = null;
			THUNDER.clear();
		});
		VeldarScheduler.every(20, "recall-recovery", Recall::recover);
		VeldarScheduler.every(1, "recall-thunder", Recall::thunder);
	}

	/** Network entry shares the existing player-wide key budget. */
	public static void handlePress(ServerPlayer player) {
		if (player.isSpectator() || !player.isAlive()) return;
		var runtime = VeldarAttachments.runtime(player);
		if (runtime.admitPress(player.level().getServer().getTickCount(), KeyPressHandler.WINDOW, KeyPressHandler.MAX_PRESSES)) press(player);
	}

	public static boolean press(ServerPlayer player) {
		if (player.isSpectator() || !player.isAlive()) return false;
		MinecraftServer server = player.level().getServer();
		MasterRegistry registry = MasterRegistry.get(server);
		List<Identifier> owned = registry.ownedBy(player.getUUID());
		if (owned.isEmpty()) return refuse(player, "no_master");
		List<Identifier> staged = owned.stream().filter(id -> registry.entry(id).stage() >= 2).toList();
		if (staged.isEmpty()) return refuse(player, "stage");
		if (CombatClock.inCombat(player)) return refuse(player, "combat");
		RecallJournal ledger = journal;
		if (ledger == null || !ledger.available() || ledger.entries().stream().anyMatch(move -> move.owner().equals(player.getUUID()))) {
			return refuse(player, "unavailable");
		}

		List<Identifier> missing = staged.stream().filter(id -> !RecallSource.onRecipient(player, id, registry.entry(id).instance(), registry)).toList();
		if (missing.isEmpty()) return refuse(player, "held");
		int remaining = remaining(player);
		if (remaining > 0) return refuse(player, "cooldown", Texts.duration(remaining));
		if (!canPay(player)) return refuse(player, "ether", ManaService.centi(player) / 100);
		List<Integer> slots = destinations(player);
		if (slots.isEmpty()) return refuse(player, "full");

		UUID batch = UUID.randomUUID();
		List<Plan> plans = new ArrayList<>();
		String refusal = "unavailable";
		for (Identifier id : missing) {
			MasterEntry entry = registry.entry(id);
			List<RecallSource.Located> found = RecallSource.findOriginals(player.level(), id, entry.instance(), registry);
			if (found.isEmpty()) {
				for (ServerLevel level : server.getAllLevels()) {
					if (level != player.level() && !RecallSource.findOriginals(level, id, entry.instance(), registry).isEmpty()) {
						refusal = "dimension";
						break;
					}
				}
				continue;
			}
			if (found.size() != 1) continue;
			RecallSource.Located source = found.getFirst();

			var move = new RecallJournal.Move(UUID.randomUUID(), player.getUUID(), id, entry.instance(), source.address(), source.path(),
				slots.get(plans.size()), source.stack().copy(), Optional.of(batch));
			plans.add(new Plan(move, source));
			if (plans.size() == slots.size()) break;
		}
		if (plans.isEmpty()) return refuse(player, refusal);

		// Taking an entry from an obelisk shifts its following slots. Withdraw higher slots first.
		List<Plan> sourceOrder = plans.stream().sorted(Comparator.comparingInt((Plan plan) -> plan.move().source().slot()).reversed()).toList();
		if (!ledger.prepare(sourceOrder.stream().map(Plan::move).toList())) return refuse(player, "unavailable");
		var removed = new LinkedHashMap<UUID, ItemStack>();
		List<RecallJournal.Move> rejected = new ArrayList<>();
		for (Plan plan : sourceOrder) {
			Withdrawal withdrawal = removeAndWitness(player, plan.move(), plan.source());
			if (!withdrawal.changed()) rejected.add(plan.move());
			else if (!withdrawal.item().isEmpty()) removed.put(plan.move().transaction(), withdrawal.item());
		}
		if (!rejected.isEmpty() && !ledger.complete(rejected)) return refuse(player, "unavailable");
		if (removed.isEmpty()) return refuse(player, "unavailable");
		server.saveEverything(true, true, true);

		List<RecallJournal.Move> delivered = new ArrayList<>();
		for (Plan plan : plans) {
			RecallJournal.Move move = plan.move();
			ItemStack item = removed.get(move.transaction());
			if (item != null && RecallWitness.saved(server, move) && deliver(player, move, item, move.targetSlot())) delivered.add(move);
		}
		if (delivered.isEmpty()) return refuse(player, "unavailable");
		finish(server, ledger, delivered);
		success(player, delivered);
		return true;
	}

	/** The original is moved in live play. Escrow remains pending if the old storage could not confirm its write. */
	static ItemStack withdraw(ServerPlayer player, RecallJournal.Move move, RecallSource.Located source) {
		return withdrawAndCheckpoint(player, move, source).item();
	}

	private static Withdrawal withdrawAndCheckpoint(ServerPlayer player, RecallJournal.Move move, RecallSource.Located source) {
		Withdrawal withdrawal = removeAndWitness(player, move, source);
		if (withdrawal.item().isEmpty()) return withdrawal;
		MinecraftServer server = player.level().getServer();
		server.saveEverything(true, true, true);
		return RecallWitness.saved(server, move) ? withdrawal : Withdrawal.PENDING;
	}

	private static Withdrawal removeAndWitness(ServerPlayer player, RecallJournal.Move move, RecallSource.Located source) {
		MinecraftServer server = player.level().getServer();
		MasterRegistry registry = MasterRegistry.get(server);
		MasterEntry entry = registry.entry(move.master());
		if (!valid(entry, move) || !RecallSource.samePlace(move.source(), source.address())
			|| !move.sourcePath().equals(source.path()) || !matchesOriginal(move, source.stack(), registry, server)) return Withdrawal.REJECTED;
		ItemStack transferred = source.take(player);
		if (transferred.isEmpty()) return Withdrawal.REJECTED;
		return RecallWitness.record(player.level(), move) ? new Withdrawal(transferred, true) : Withdrawal.PENDING;
	}

	static boolean deliver(ServerPlayer owner, RecallJournal.Move move, ItemStack transferred, int slot) {
		MasterRegistry registry = MasterRegistry.get(owner.level().getServer());
		MasterEntry entry = registry.entry(move.master());
		if (!valid(entry, move) || CombatClock.inCombat(owner) || !matchesOriginal(move, transferred, registry, owner.level().getServer())
			|| !owner.getInventory().getItem(slot).isEmpty()) return false;
		Receipt receipt = owner.getAttached(RECEIPT);
		if (receipt == null || !receipt.transaction().equals(move.batchId())) {
			if (!canPay(owner) || !ManaService.spend(owner, ETHER, POWER)) return false;
			receipt = new Receipt(move.batchId(), now(owner) + COOLDOWN, -1, List.of());
		} else if (receipt.deliveredSlot(move) != null) {
			return false;
		}
		Reconciler.reconcile(transferred, owner, registry);
		owner.getInventory().setItem(slot, transferred);
		owner.getInventory().setChanged();
		owner.setAttached(RECEIPT, receipt.with(move, slot));
		owner.containerMenu.broadcastChanges();
		return true;
	}

	/** An inventory join can reconcile the source before its pending withdrawal is recovered. */
	private static boolean matchesOriginal(RecallJournal.Move move, ItemStack live, MasterRegistry registry, MinecraftServer server) {
		ItemStack expected = move.stack();
		if (!RecallSource.isOriginal(expected, move.master(), move.instance(), registry)
			|| !RecallSource.isOriginal(live, move.master(), move.instance(), registry)) return false;
		if (ItemStack.matches(expected, live)) return true;
		if (Artifacts.data(expected).schema() > ArtifactSchema.CURRENT || Artifacts.data(live).schema() > ArtifactSchema.CURRENT) return false;

		ItemStack archived = expected.copy();
		ItemStack current = live.copy();
		Reconciler.reconcile(archived, null, registry);
		Reconciler.reconcile(current, null, registry);
		if (ItemStack.matches(archived, current)) return true;
		// Join also refreshes the Lodestar tracker for a stack in a player's hands.
		HearthService.aim(archived, server);
		HearthService.aim(current, server);
		return ItemStack.matches(archived, current);
	}

	private static boolean valid(@Nullable MasterEntry entry, RecallJournal.Move move) {
		return entry != null && entry.isOwner(move.owner()) && entry.instance().equals(move.instance()) && entry.stage() >= 2;
	}

	private static boolean canPay(ServerPlayer player) {
		return ManaService.centi(player) >= ETHER && !ManaService.paidPowerSilent(player);
	}

	private static int destination(ServerPlayer player) {
		Inventory inventory = player.getInventory();
		if (inventory.getSelectedItem().isEmpty()) return inventory.getSelectedSlot();
		return inventory.getFreeSlot();
	}

	private static List<Integer> destinations(ServerPlayer player) {
		Inventory inventory = player.getInventory();
		int selected = inventory.getSelectedSlot();
		List<Integer> empty = new ArrayList<>();
		if (inventory.getSelectedItem().isEmpty()) empty.add(selected);
		for (int slot = 0; slot < Inventory.INVENTORY_SIZE; slot++) {
			if (slot != selected && inventory.getItem(slot).isEmpty()) empty.add(slot);
		}
		return empty;
	}

	private static long now(ServerPlayer player) {
		return player.level().getServer().overworld().getGameTime();
	}

	public static int remaining(ServerPlayer player) {
		Receipt receipt = player.getAttached(RECEIPT);
		return receipt == null ? 0 : (int) Math.clamp(receipt.readyAt() - now(player), 0, COOLDOWN);
	}

	/**
	 * The old store must explicitly attest withdrawal before escrow can issue a snapshot. The receipt belongs to the
	 * recipient's own inventory and debit. If it saved first, only a proven second copy at the old exact slot can
	 * be consumed. A single stack returned to its old slot after delivery stays where it is.
	 */
	private static void recover(MinecraftServer server) {
		RecallJournal ledger = journal;
		if (ledger != null && ledger.available()) recover(server, ledger);
	}

	static void recover(MinecraftServer server, RecallJournal ledger) {
		var batches = new LinkedHashMap<BatchKey, List<RecallJournal.Move>>();
		for (RecallJournal.Move move : ledger.entries()) {
			batches.computeIfAbsent(new BatchKey(move.owner(), move.batchId()), key -> new ArrayList<>()).add(move);
		}
		for (var batch : batches.entrySet()) {
			ServerPlayer owner = server.getPlayerList().getPlayer(batch.getKey().owner());
			if (owner == null || !owner.isAlive() || owner.isSpectator()) continue;
			List<RecallJournal.Move> resolved = new ArrayList<>();
			List<RecallJournal.Move> delivered = new ArrayList<>();
			List<RecallJournal.Move> rejected = new ArrayList<>();
			for (RecallJournal.Move move : batch.getValue()) recoverMove(server, owner, move, resolved, delivered, rejected);
			if (!rejected.isEmpty()) ledger.complete(rejected);
			resolved.addAll(delivered);
			if (!resolved.isEmpty()) finish(server, ledger, resolved);
			if (!delivered.isEmpty()) success(owner, delivered);
		}
	}

	private static void recoverMove(MinecraftServer server, ServerPlayer owner, RecallJournal.Move move,
			List<RecallJournal.Move> resolved, List<RecallJournal.Move> delivered, List<RecallJournal.Move> rejected) {
		MasterRegistry registry = MasterRegistry.get(server);
		if (!owner.level().dimension().equals(move.source().point().dimension())
			|| !valid(registry.entry(move.master()), move)) return;
		boolean sourceSaved = RecallWitness.saved(server, move);
		Receipt receipt = owner.getAttached(RECEIPT);
		Integer receivedSlot = receipt == null ? null : receipt.deliveredSlot(move);
		if (receivedSlot != null && sourceSaved) {
			resolved.add(move);
			return;
		}
		if (!sourceSaved && !RecallSource.visible(owner.level(), move.source())) return;

		List<RecallSource.Located> found = RecallSource.findOriginals(owner.level(), move.master(), move.instance(), registry);
		var remainingSource = found.stream().filter(located -> RecallSource.samePlace(move.source(), located.address())
			&& move.sourcePath().equals(located.path()) && matchesOriginal(move, located.stack(), registry, server)).toList();
		if (remainingSource.size() > 1) return;
		RecallSource.Located source = remainingSource.isEmpty() ? null : remainingSource.getFirst();
		if (receivedSlot != null) {
			if (source != null && found.size() == 2 && RecallSource.destinationHas(owner, receivedSlot, move.master(), move.instance(), registry)
				&& !withdraw(owner, move, source).isEmpty()) resolved.add(move);
			return;
		}
		boolean batchPaid = receipt != null && receipt.transaction().equals(move.batchId());
		if ((!batchPaid && !canPay(owner)) || CombatClock.inCombat(owner)) return;
		int slot = owner.getInventory().getItem(move.targetSlot()).isEmpty() ? move.targetSlot() : destination(owner);
		if (slot < 0) return;
		ItemStack transfer = ItemStack.EMPTY;
		if (sourceSaved && found.isEmpty()) {
			transfer = move.stack().copy();
		} else if (!sourceSaved && found.size() == 1 && source != null) {
			Withdrawal withdrawal = withdrawAndCheckpoint(owner, move, source);
			if (!withdrawal.changed()) rejected.add(move);
			transfer = withdrawal.item();
		}
		if (!transfer.isEmpty() && deliver(owner, move, transfer, slot)) delivered.add(move);
	}

	private static void finish(MinecraftServer server, RecallJournal ledger, List<RecallJournal.Move> moves) {
		server.saveEverything(true, true, true);
		Receipt receipt = savedRecipient(server, moves.getFirst());
		if (receipt == null) return;
		List<RecallJournal.Move> confirmed = moves.stream()
			.filter(move -> receipt.deliveredSlot(move) != null && RecallWitness.saved(server, move)).toList();
		if (!confirmed.isEmpty() && ledger.complete(confirmed)) {
			for (RecallJournal.Move move : confirmed) RecallWitness.forget(server, move);
		}
	}

	private static @Nullable Receipt savedRecipient(MinecraftServer server, RecallJournal.Move move) {
		try {
			var saved = RecallWitness.savedPlayerAttachment(server, move.owner(), RECEIPT_ID);
			return Receipt.CODEC.parse(NbtOps.INSTANCE, saved).result().orElse(null);
		} catch (IOException | RuntimeException error) {
			Veldar.LOGGER.warn("[Veldar] не подтверждено сохранение получателя Призыва {}", move.transaction(), error);
			return null;
		}
	}

	private static boolean refuse(ServerPlayer player, String reason, Object... args) {
		Notice.actionBar(Component.translatable("veldar.recall." + reason, args)).send(player);
		Cues.play(player, reason.equals("ether") ? Cues.Cue.NOT_ENOUGH : Cues.Cue.REFUSE);
		return false;
	}

	private static void success(ServerPlayer player, List<RecallJournal.Move> moves) {
		player.swing(InteractionHand.MAIN_HAND, SwingAnimation.DEFAULT, true);
		Component names = ComponentUtils.formatList(moves, Component.literal(" · "), move -> Artifacts.label(move.stack()));
		Notice.actionBar(Component.translatable("veldar.recall.success", names)).send(player);
		for (RecallJournal.Move move : moves) showTransfer(player, move);
	}

	private static void showTransfer(ServerPlayer player, RecallJournal.Move move) {
		int color = switch (move.master().getPath()) {
			case "lodestar" -> 0xB57BFF;
			case "earth_rumble" -> 0x5C6B7A;
			case "storm_petrel" -> 0x76C1DE;
			case "starfall" -> 0xFFC665;
			case "night_hag" -> 0x7C62B5;
			case "snake_tongue", "great_serpent" -> 0x6EAB72;
			case "windfall" -> 0xA45847;
			case "dry_wind" -> 0xCF9A58;
			default -> 0xD5BD83;
		};
		ServerLevel level = player.level();
		Vec3 destination = player.position();
		Vec3 source = RecallSource.visualPosition(move.source());
		flash(level, destination, color);
		flash(level, source, color);
		level.sendParticles(ColorParticleOption.create(ParticleTypes.FLASH, color), destination.x, destination.y + 0.6, destination.z, 1, 0, 0, 0, 0);
		move.source().holder().ifPresent(holder -> {
			ServerPlayer previous = level.getServer().getPlayerList().getPlayer(holder);
			if (previous != null && previous != player) {
				Notice.actionBar(Component.translatable("veldar.recall.holder", Artifacts.label(move.stack()))).send(previous);
			}
		});
	}

	private static void flash(ServerLevel level, Vec3 at, int color) {
		level.playSound(null, at.x, at.y, at.z, SoundEvents.TRIDENT_RETURN, SoundSource.PLAYERS, 1.5F, 1.2F);
		THUNDER.add(new Thunder(level, at, level.getServer().getTickCount() + 2));
		level.sendParticles(ParticleTypes.ELECTRIC_SPARK, at.x, at.y + 1, at.z, 12, 0.3, 0.6, 0.3, 0.05);
		DustParticleOptions dust = new DustParticleOptions(color, 1.2F);
		for (int i = 0; i < 12; i++) {
			double angle = i * Math.PI / 6;
			level.sendParticles(dust, at.x + Math.cos(angle), at.y + 0.1, at.z + Math.sin(angle), 1, 0, 0, 0, 0);
		}
	}

	private static void thunder(MinecraftServer server) {
		THUNDER.removeIf(sound -> {
			if (server.getTickCount() < sound.tick()) return false;
			Vec3 at = sound.point();
			sound.level().playSound(null, at.x, at.y, at.z, SoundEvents.TRIDENT_THUNDER.value(), SoundSource.PLAYERS, 1.5F, 1.2F);
			return true;
		});
	}
}
