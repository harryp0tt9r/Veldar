package dev.veldar.power;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;

import org.jspecify.annotations.Nullable;

import net.minecraft.ChatFormatting;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.ComponentUtils;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import dev.veldar.Veldar;
import dev.veldar.VeldarPermissions;
import dev.veldar.access.AccessResult;
import dev.veldar.access.AccessService;
import dev.veldar.artifact.ArtifactData;
import dev.veldar.artifact.Artifacts;
import dev.veldar.combat.CombatClock;
import dev.veldar.cooldown.CooldownService;
import dev.veldar.data.MasterRegistry;
import dev.veldar.data.VeldarAttachments;
import dev.veldar.mana.ManaService;
import dev.veldar.mana.PriceQuotes;
import dev.veldar.master.MasterDef;
import dev.veldar.master.Masters;
import dev.veldar.power.DispatchReport.Outcome;
import dev.veldar.power.DispatchReport.Step;
import dev.veldar.text.Texts;

/**
 * What a press of X, Z or H does (§6.3, Skript KEY:39-78). One gate per loadout entry: the slot still holds the entry's
 * instance and the grant's conditions hold (else SKIPPED); access re-checked live (stranger, twin) and the stage (each
 * refused without a cooldown); a TOGGLE flips; an ACTIVE effect's combat silence (0.2.3: a power with silent_in_combat
 * does not answer while the player's combat clock runs: «молчит в бою», no cooldown, no Ether), precheck, then the
 * cooldown, the Ether (0.2.2: the price, then the remainder rule for a work power), then apply, and a success spends the
 * price and starts the cooldown. A refusal spends nothing and starts nothing; of the refusals the cooldown is said first,
 * then the Ether, then the remainder rule.
 * <p>
 * X: the main-hand entries by priority, the first that is not skipped decides whatever its outcome; then the worn X
 * entries by priority, where refusals (a stranger, a twin, a stage too low, a power silent in combat) are silent and
 * remembered and the first entry let through decides; then the explanation: a held artifact that does not answer says
 * why, one that answers has no power on the key, else the first remembered refusal, else silence. Z: the worn Z entries
 * by priority until two fired (a cooldown or a refusal does not count), every action bar notice and remainder in one
 * line joined by « · » (a notice may carry a shorter form for the merged line, and the refusals for lack of Ether fold
 * into one part when the line has more than two), chat notices apart; with nothing to say, the first remembered refusal
 * (the line of a silenced power is one part) or «no armor with a power on Z». Blank masters answer like twins: a held
 * one whose grant on X would pass its conditions uses up the press as a held twin does, a worn one is a refusal at that
 * grant's place in the loadout order. H (0.2.4) is the walk of X over the H grants: the main hand first, so a master held
 * in the hand (every master has an H grant, a stage too low is an outcome that decides) keeps the press from the armor,
 * then the worn pieces by priority, then the same explanation. The held use key (0.2.13, dispatchHeld) starts the main-hand
 * entry of one power through the same gate as a press of its key: a power that answers PENDING (a channel) counts as fired,
 * took its price itself and starts no cooldown. Server thread only.
 */
public final class PowerDispatcher {
	// At most this many Z powers fire per press
	public static final int MAX_Z = 2;
	// A merged action bar line of this many parts fits (about 430 px, KB 90_mod.md 0.1.10); with more the Ether refusals fold
	public static final int FITTING_PARTS = 2;
	// The admin's deny hint repeats at most every ten seconds
	public static final int DENY_HINT_WINDOW = 200;
	// «Глядя на блок»: a block in the crosshair within 8 blocks of the eyes and 6 of the feet (Skript KEY:25-29)
	public static final double PICK_RANGE = 8.0;
	public static final double NEAR = 6.0;

	private static final List<PowerSlot> ARMOR = List.of(PowerSlot.HEAD, PowerSlot.CHEST, PowerSlot.LEGS, PowerSlot.FEET);

	private PowerDispatcher() {
	}

	public static DispatchReport dispatch(ServerPlayer player, PowerKey key, Loadout loadout) {
		Press press = new Press(player, key, false);
		// The safety net of §5.2: a slot changed since the build (no equipment event yet) rebuilds the loadout once
		Loadout current = LoadoutService.verified(player, loadout);
		switch (key) {
			// H walks the H grants the way X walks the X ones (docs/dev/MASTER_POWERS.md: hand first, then armor)
			case X, H -> press.handThenArmor(current);
			case Z -> press.z(current);
			// NONE is no key (passives and powers without one)
			case NONE -> {
			}
		}
		return press.finish();
	}

	/**
	 * The held use key (0.2.13): the main-hand entry of this power goes through the gate of a press of its own key, with a
	 * context that says it was held. A blank master held answers as for a press; nothing else of the loadout is walked, so
	 * the armor never answers a held key.
	 */
	public static DispatchReport dispatchHeld(ServerPlayer player, Identifier power, Loadout loadout) {
		Loadout current = LoadoutService.verified(player, loadout);
		PowerKey key = current.entries().stream().filter(e -> e.slot() == PowerSlot.MAINHAND && e.power().id().equals(power)).map(LoadoutEntry::key)
			.findFirst().orElse(PowerKey.X);
		Press press = new Press(player, key, true);
		press.held(current, power);
		return press.finish();
	}

	public static boolean holds(ServerPlayer player, PowerCondition condition) {
		return switch (condition) {
			case EMPTY_MAIN_HAND -> player.getMainHandItem().isEmpty();
			case LOOKING_AT_BLOCK -> lookingAtBlock(player);
		};
	}

	// A miss is a BlockHitResult too, so the type decides
	public static boolean lookingAtBlock(ServerPlayer player) {
		HitResult hit = player.pick(PICK_RANGE, 1.0F, false);
		return hit.getType() == HitResult.Type.BLOCK && hit instanceof BlockHitResult block
			&& Vec3.atCenterOf(block.getBlockPos()).distanceTo(player.position()) <= NEAR;
	}

	// The outcome of one entry's gate, with the stack it looked at, the live access and the notice of the outcome
	private record Gate(Outcome outcome, ItemStack stack, AccessResult access, @Nullable Notice notice) {
		// A refusal of the walk: remembered, and the walk goes on (KB 93 §7); the silence of a power is one (0.2.3)
		boolean refused() {
			return outcome == Outcome.DENIED || outcome == Outcome.TWIN || outcome == Outcome.STAGE || outcome == Outcome.SILENCED;
		}
	}

	// A blank master's grant that answers the press as its twin would
	private record Blank(ItemStack stack, PowerSlot slot, PowerGrant grant) {
	}

	// Loadout order between grants of two slots: priority, then slot
	private static boolean before(PowerGrant grant, PowerSlot slot, PowerGrant other, PowerSlot otherSlot) {
		return grant.priority() != other.priority() ? grant.priority() < other.priority() : slot.compareTo(otherSlot) < 0;
	}

	// One press: the walk, what it collected for the player, and the report
	private static final class Press {
		private final ServerPlayer player;
		private final PowerKey key;
		// The press is the held use key, not a key (0.2.13)
		private final boolean useKey;
		private final List<Step> steps = new ArrayList<>();
		// Action bar texts without the prefix: one for X, the parts of the merged line for Z
		private final List<Component> line = new ArrayList<>();
		// The shorter forms of the parts of line (by index) that take their place when the line is merged
		private final Map<Integer, Component> merged = new HashMap<>();
		// The powers (by part index, in line order) whose part is a refusal for lack of Ether
		private final Map<Integer, Component> lacking = new TreeMap<>();
		// Chat lines as sent, with the prefix
		private final List<Component> chat = new ArrayList<>();
		// The first refusal of the walk, which goes in loadout order, and its entry
		private @Nullable Gate remembered;
		private @Nullable LoadoutEntry rememberedEntry;

		Press(ServerPlayer player, PowerKey key, boolean useKey) {
			this.player = player;
			this.key = key;
			this.useKey = useKey;
		}

		// The walk of a held use key: the main-hand entry of the power decides; a held blank says why it is silent
		void held(Loadout loadout, Identifier power) {
			for (LoadoutEntry entry : loadout.entries()) {
				if (entry.slot() != PowerSlot.MAINHAND || !entry.power().id().equals(power)) continue;
				Gate gate = gate(entry);
				if (gate.outcome() == Outcome.SKIPPED) continue;
				say(gate);
				return;
			}
			Blank heldBlank = blankIn(PowerSlot.MAINHAND);
			if (heldBlank != null) refusal(heldBlank.stack(), AccessResult.BLANK);
		}

		// The walk of X, over the grants of the pressed key (X or H)
		void handThenArmor(Loadout loadout) {
			for (LoadoutEntry entry : loadout.entries(key)) {
				if (entry.slot() != PowerSlot.MAINHAND) continue;
				Gate gate = gate(entry);
				if (gate.outcome() == Outcome.SKIPPED) continue;
				say(gate);
				return;
			}
			// A held blank has no entries: where its twin would be refused at step 1, the press stops at it too
			Blank heldBlank = blankIn(PowerSlot.MAINHAND);
			if (heldBlank != null) {
				refusal(heldBlank.stack(), AccessResult.BLANK);
				return;
			}
			for (LoadoutEntry entry : loadout.entries(key)) {
				if (!entry.slot().isArmor()) continue;
				Gate gate = gate(entry);
				if (gate.outcome() == Outcome.SKIPPED) continue;
				if (gate.refused()) {
					remember(entry, gate);
					continue;
				}
				say(gate);
				return;
			}
			ItemStack held = player.getMainHandItem();
			if (Artifacts.isArtifact(held) || AccessService.isMasterStack(held)) {
				AccessResult access = AccessService.canUse(player, held);
				if (access.granted()) {
					line.add(Component.translatable(Texts.NO_POWER, Artifacts.label(held)).withStyle(ChatFormatting.GRAY));
				} else {
					refusal(held, access);
				}
				return;
			}
			sayRemembered();
		}

		void z(Loadout loadout) {
			int fired = 0;
			for (LoadoutEntry entry : loadout.entries(PowerKey.Z)) {
				if (!entry.slot().isArmor()) continue;
				if (fired >= MAX_Z) break;
				Gate gate = gate(entry);
				if (gate.outcome() == Outcome.SKIPPED) continue;
				if (gate.refused()) {
					remember(entry, gate);
					continue;
				}
				if (gate.outcome() == Outcome.FIRED) fired++;
				say(gate);
			}
			if (fired > 0 || !line.isEmpty() || !chat.isEmpty() || sayRemembered()) return;
			// The key's own name: the client resolves the keybind to the key the player bound
			line.add(Component.translatable(Texts.NO_ARMOR, Component.keybind(MasterDef.KEY_Z)).withStyle(ChatFormatting.GRAY));
		}

		private Gate gate(LoadoutEntry entry) {
			Gate gate = evaluate(entry);
			steps.add(new Step(entry.power().id(), entry.slot(), gate.outcome()));
			return gate;
		}

		private Gate evaluate(LoadoutEntry entry) {
			ItemStack stack = player.getItemBySlot(entry.slot().equipmentSlot());
			if (!LoadoutService.carries(player, entry)) return skipped(stack);
			for (PowerCondition condition : entry.grant().conditions()) {
				if (!holds(player, condition)) return skipped(stack);
			}
			// A press is rare: access is checked live rather than read from the cached entry
			AccessResult access = AccessService.canUse(player, stack);
			switch (access) {
				case DENIED -> {
					return new Gate(Outcome.DENIED, stack, access, null);
				}
				case TWIN, BLANK -> {
					return new Gate(Outcome.TWIN, stack, access, null);
				}
				case NOT_ARTIFACT -> {
					return skipped(stack);
				}
				case GRANTED -> {
				}
			}
			int stage = LoadoutService.stage(Artifacts.data(stack), MasterRegistry.get(player.level().getServer()));
			if (stage < entry.grant().minStage()) return new Gate(Outcome.STAGE, stack, access, null);
			PowerContext ctx = new PowerContext(player, stack, entry.slot(), entry.power(), entry.grant(), key, useKey);
			return switch (entry.power().kind()) {
				case TOGGLE -> new Gate(Outcome.FIRED, stack, access, Toggles.flip(player, entry.power()));
				case ACTIVE -> active(ctx, access);
				case PASSIVE -> skipped(stack);
			};
		}

		private Gate active(PowerContext ctx, AccessResult access) {
			Identifier power = ctx.power().id();
			PowerEffect effect = PowerEffects.get(power).orElse(null);
			if (effect == null) return skipped(ctx.stack());
			// A power that is silent in combat does not answer while the holder's combat clock runs: nothing is spent or started
			if (CombatClock.silences(player, ctx.power())) {
				Component name = PowerDef.name(power).withStyle(ChatFormatting.AQUA);
				return new Gate(Outcome.SILENCED, ctx.stack(), access, Notice.actionBar(Component.translatable(Texts.SILENT_IN_COMBAT, name).withStyle(ChatFormatting.RED)));
			}
			// A refusal of the precheck comes before the cooldown (Skript: «Последний Очаг ещё не разожжён»)
			EffectResult precheck = effect.precheck(ctx);
			if (precheck.status() == EffectResult.Status.REFUSED) return new Gate(Outcome.REFUSED, ctx.stack(), access, precheck.notice().orElse(null));
			if (!CooldownService.ready(player, power)) {
				// The flask shows what the power would cost (the price quote of 0.2.5); a press that works says nothing
				PriceQuotes.cooldown(player, ManaService.cost(ctx));
				return new Gate(Outcome.ON_COOLDOWN, ctx.stack(), access, Notice.actionBar(CooldownService.remainingNotice(player, power)));
			}
			int cost = ManaService.cost(ctx);
			if (cost > 0) {
				Gate refusal = manaRefusal(ctx, access, cost);
				if (refusal != null) return refusal;
			}
			EffectResult result = effect.apply(ctx);
			// A channel (0.2.13) took its price when it started and starts the cooldown when it completes: fired, nothing more here
			if (result.isPending()) return new Gate(Outcome.FIRED, ctx.stack(), access, result.notice().orElse(null));
			if (!result.succeeded()) return new Gate(Outcome.REFUSED, ctx.stack(), access, result.notice().orElse(null));
			CooldownService.start(ctx);
			if (cost > 0) ManaService.spend(player, cost * 100, power);
			return new Gate(Outcome.FIRED, ctx.stack(), access, result.notice().orElse(null));
		}

		/**
		 * The Ether step of an ACTIVE press that costs something: «not enough» when the player holds less than the price,
		 * then, for a work power, the remainder rule (it may not take the Ether below what the cheapest ready event or one
		 * reaction of the loadout needs; a floor the reserve cannot hold above the price is cut to what it can). Null when
		 * the press may go on. Nothing is taken here.
		 */
		private @Nullable Gate manaRefusal(PowerContext ctx, AccessResult access, int cost) {
			Identifier power = ctx.power().id();
			ManaService.Shortfall shortfall = ManaService.shortfall(player, ctx.grant(), cost);
			if (shortfall == null) return null;
			Component name = PowerDef.name(power).withStyle(ChatFormatting.AQUA);
			if (shortfall.lacking()) {
				PriceQuotes.refused(player, cost);
				int have = ManaService.centi(player);
				Component whole = Component.translatable(Texts.NO_MANA, name, ManaService.units(have), cost).withStyle(ChatFormatting.RED);
				Component merged = Component.translatable(Texts.NO_MANA_SHORT, name, ManaService.units(have), cost).withStyle(ChatFormatting.RED);
				return new Gate(Outcome.NO_MANA, ctx.stack(), access, Notice.lacking(whole, merged, name));
			}
			PriceQuotes.refused(player, cost);
			Component kept = PowerDef.name(shortfall.remainder().power()).withStyle(ChatFormatting.AQUA);
			Component text = Component.translatable(Texts.REMAINDER, name, kept, (shortfall.floorCenti() + 99) / 100).withStyle(ChatFormatting.RED);
			// In a merged line the amount goes: «Скок: оставь эфир на Калитка»
			Component merged = Component.translatable(Texts.REMAINDER_SHORT, name, kept).withStyle(ChatFormatting.RED);
			return new Gate(Outcome.REMAINDER, ctx.stack(), access, Notice.actionBar(text, merged));
		}

		private static Gate skipped(ItemStack stack) {
			return new Gate(Outcome.SKIPPED, stack, AccessResult.NOT_ARTIFACT, null);
		}

		private void remember(LoadoutEntry entry, Gate gate) {
			if (remembered != null) return;
			remembered = gate;
			rememberedEntry = entry;
		}

		// The first refusal in loadout order, a remembered one or a worn blank's; false when there is neither
		private boolean sayRemembered() {
			Blank blank = blank();
			if (remembered != null && rememberedEntry != null
				&& (blank == null || before(rememberedEntry.grant(), rememberedEntry.slot(), blank.grant(), blank.slot()))) {
				say(remembered);
				return true;
			}
			if (blank == null) return false;
			refusal(blank.stack(), AccessResult.BLANK);
			return true;
		}

		/**
		 * A worn blank master (its own item without veldar:artifact, in its armor slot) answers where its twin would be
		 * refused: the first grant on this key of the worn blanks, in loadout order, whose conditions hold (a twin whose
		 * conditions fail is skipped, never remembered); null when there is none.
		 */
		private @Nullable Blank blank() {
			Blank first = null;
			for (PowerSlot slot : ARMOR) {
				Blank found = blankIn(slot);
				if (found != null && (first == null || before(found.grant(), slot, first.grant(), first.slot()))) first = found;
			}
			return first;
		}

		// The blank master in its own slot: its first grant on this key by priority whose conditions hold, or null
		private @Nullable Blank blankIn(PowerSlot slot) {
			ItemStack stack = player.getItemBySlot(slot.equipmentSlot());
			if (Artifacts.isArtifact(stack) || PowerSlot.of(stack) != slot) return null;
			Optional<MasterDef> def = Masters.byItem(stack.getItem());
			if (def.isEmpty()) return null;
			Blank first = null;
			for (PowerGrant grant : Powers.masterGrants(def.get().id())) {
				if (grant.key() != key || !grant.conditions().stream().allMatch(condition -> holds(player, condition))) continue;
				if (first == null || grant.priority() < first.grant().priority()) first = new Blank(stack, slot, grant);
			}
			return first;
		}

		// The gate's notice: a refusal says why, anything else says what its notice says
		private void say(Gate gate) {
			switch (gate.outcome()) {
				case DENIED, TWIN -> refusal(gate.stack(), gate.access());
				case STAGE -> line.add(Component.translatable(Texts.STAGE, Artifacts.label(gate.stack())).withStyle(ChatFormatting.GRAY));
				default -> {
					Notice notice = gate.notice();
					if (notice == null) return;
					if (notice.channel() == Notice.Channel.ACTION_BAR) {
						line.add(notice.text());
						if (notice.merged() != null) merged.put(line.size() - 1, notice.merged());
						if (notice.lacking() != null) lacking.put(line.size() - 1, notice.lacking());
					} else {
						chat.add(Texts.prefixed(notice.text()));
					}
				}
			}
		}

		private void refusal(ItemStack stack, AccessResult access) {
			MutableComponent text = AccessService.refusalText(stack, access);
			if (text == null) return;
			line.add(text);
			if (access == AccessResult.DENIED) denied(stack);
		}

		/**
		 * A stranger was refused: a log line, and for an admin (who has no bypass, D15) a chat hint with the commands that
		 * would let them in, at most every DENY_HINT_WINDOW ticks.
		 */
		private void denied(ItemStack stack) {
			ArtifactData data = Artifacts.data(stack);
			Identifier master = data == null ? null : data.master().orElse(null);
			String name = player.getPlainTextName();
			Veldar.LOGGER.info("[Veldar] {}: {} не признал игрока (нет допуска)", name,
				master != null ? master : BuiltInRegistries.ITEM.getKey(stack.getItem()));
			if (!VeldarPermissions.isAdmin(player)) return;
			if (!VeldarAttachments.runtime(player).takeDenyHint(player.level().getServer().getTickCount(), DENY_HINT_WINDOW)) return;
			Component hint = master != null
				? Component.translatable(Texts.DENY_HINT, Texts.cmd(Texts.CMD_ALLOW, master.getPath(), name), Texts.cmd(Texts.CMD_ALLOW, Texts.TARGET_ALL, name))
				: Component.translatable(Texts.DENY_HINT_HAND, Texts.cmd(Texts.CMD_ALLOW, Texts.TARGET_HAND, name));
			chat.add(Texts.prefixed(hint.copy().withStyle(ChatFormatting.GRAY)));
		}

		// Sends what the walk collected: one action bar line, then the chat lines
		DispatchReport finish() {
			Optional<Component> sent = Optional.empty();
			if (!line.isEmpty()) {
				MutableComponent body = Component.empty();
				boolean joined = line.size() > 1;
				// Two parts fit the action bar; with more, the refusals for lack of Ether fold into one part
				boolean folding = line.size() > FITTING_PARTS && !lacking.isEmpty();
				boolean first = true;
				for (int i = 0; i < line.size(); i++) {
					Component part = joined ? merged.getOrDefault(i, line.get(i)) : line.get(i);
					if (folding && lacking.containsKey(i)) {
						// The folded part stands where the first of them stood
						if (i != lacking.keySet().iterator().next()) continue;
						part = Component.translatable(Texts.NO_MANA_FOLDED, ComponentUtils.formatList(lacking.values(), Component.literal(", ")))
							.withStyle(ChatFormatting.RED);
					}
					if (!first) body.append(Component.literal(" · ").withStyle(ChatFormatting.GRAY));
					first = false;
					body.append(part);
				}
				MutableComponent prefixed = Texts.prefixed(body);
				player.sendOverlayMessage(prefixed);
				sent = Optional.of(prefixed);
			}
			for (Component message : chat) player.sendSystemMessage(message);
			return new DispatchReport(key, steps, sent, chat);
		}
	}
}
