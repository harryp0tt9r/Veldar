package dev.veldar.power;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;

import org.jspecify.annotations.Nullable;

import net.minecraft.ChatFormatting;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.core.GlobalPos;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import dev.veldar.sign.Feedback;
import dev.veldar.Veldar;
import dev.veldar.VeldarPermissions;
import dev.veldar.access.AccessResult;
import dev.veldar.access.AccessService;
import dev.veldar.artifact.ArtifactData;
import dev.veldar.artifact.Artifacts;
import dev.veldar.channel.HearthPath;
import dev.veldar.chase.Adder;
import dev.veldar.chase.AdderEffects;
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
import dev.veldar.serpent.Bindweed;
import dev.veldar.sensitive.SensitivePulses;
import dev.veldar.sign.Sign;
import dev.veldar.sign.SignService;
import dev.veldar.text.Cues;
import dev.veldar.text.Cues.Cue;
import dev.veldar.text.Texts;

/**
 * What a press of X, Z or H does (§6.3, Skript KEY:39-78). One gate per loadout entry: the slot still holds the entry's
 * instance and the grant's conditions hold (else SKIPPED); access re-checked live (stranger, invalid or blank master) and the stage (each
 * refused before applying it). A TOGGLE flips its state. An ACTIVE checks combat silence, the effect's precheck and
 * available Ether before applying. A successful application spends the price. Only non-master grants can start a
 * recast timer. The work-power remainder rule still applies after the initial price check.
 * <p>
 * X: the main-hand entries by priority, the first that is not skipped decides whatever its outcome; then the worn X
 * entries by priority, where refusals (a stranger, an invalid or blank master, a stage too low, a power silent in combat) are silent and
 * remembered and the first entry let through decides; then the explanation: a held artifact that does not answer says
 * why, one that answers has no power on the key, else the first remembered refusal, else silence. Z: the worn Z entries
 * by priority until two fired (a cooldown or a refusal does not count), the action bar lines that are left (the toggles)
 * in one line joined by « · », chat notices apart; with nothing to say, the first remembered refusal or «no armor with a
 * power on Z». Refusals are sounds (Cues: REFUSE, NOT_ENOUGH), told once each at the end of the press. A held blank
 * whose grant on X would pass its conditions uses up the press. A worn blank is a refusal at that
 * grant's place in the loadout order. H (0.2.4) is the walk of X over the H grants: the main hand first, so a master held
 * in the hand (every master has an H grant, a stage too low is an outcome that decides) keeps the press from the armor,
 * then the worn pieces by priority, then the same explanation. The held use key (0.2.13, dispatchHeld) starts the main-hand
 * entry of one power through the same gate as a press of its key: a power that answers PENDING (a channel) counts as fired,
 * took its price itself and starts no cooldown. Server thread only.
 */
public final class PowerDispatcher {
	private static final int PRESS_SIGN_TICKS = 40;
	// At most this many Z powers fire per press
	public static final int MAX_Z = 2;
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
		if (key == PowerKey.X && Bindweed.cancel(player)) {
			press.steps.add(new Step(Bindweed.POWER, PowerSlot.MAINHAND, Outcome.FIRED));
			return press.finish();
		}
		PowerPreferences.Choice choice = VeldarAttachments.preferences(player).choices().get(key);
		// With a preference, resolve against fresh equipment, grants, access and stage. Otherwise keep the normal cache path.
		Loadout current = choice == null ? LoadoutService.verified(player, loadout) : LoadoutService.rebuild(player);
		LoadoutEntry preferred = choice == null ? null : AbilityPreferencesService.resolve(current, key, choice);
		switch (key) {
			case X, H -> press.handThenArmor(current, preferred);
			case Z -> press.z(current, preferred);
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

	// A menu choice targets only the main-hand Lodestar grant, independent of X preferences.
	static DispatchReport travel(ServerPlayer player, @Nullable GlobalPos personal) {
		Press press = new Press(player, PowerKey.X, false, personal != null, personal);
		press.held(LoadoutService.rebuild(player), HearthPath.POWER);
		return press.finish();
	}

	public static boolean holds(ServerPlayer player, PowerCondition condition) {
		return switch (condition) {
			case EMPTY_MAIN_HAND -> player.getMainHandItem().isEmpty();
			case LOOKING_AT_BLOCK -> lookingAtBlock(player);
			case SNEAKING -> player.isShiftKeyDown();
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
			return outcome == Outcome.DENIED || outcome == Outcome.STAGE || outcome == Outcome.SILENCED;
		}
	}

	// A blank master's grant that would answer the press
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
		private final boolean alternate;
		private final @Nullable GlobalPos personalHearth;
		private final List<Step> steps = new ArrayList<>();
		// Action bar texts without the prefix (the few lines a sound cannot carry): one for X, the parts of the merged line for Z
		private final List<Component> line = new ArrayList<>();
		// The cues the press ends with, each once, in the order the walk told them (refusals are sounds since 27.10)
		private final List<Cue> cues = new ArrayList<>();
		// Chat lines as sent, with the prefix
		private final List<Component> chat = new ArrayList<>();
		// The first refusal of the walk, which goes in loadout order, and its entry
		private @Nullable Gate remembered;
		private @Nullable LoadoutEntry rememberedEntry;
		private boolean signShown;

		Press(ServerPlayer player, PowerKey key, boolean useKey) {
			this(player, key, useKey, !useKey && player.isShiftKeyDown(), null);
		}

		Press(ServerPlayer player, PowerKey key, boolean useKey, boolean alternate, @Nullable GlobalPos personalHearth) {
			this.alternate = alternate;
			this.personalHearth = personalHearth;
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
				say(entry.power().id(), gate);
				return;
			}
			Blank heldBlank = blankIn(PowerSlot.MAINHAND);
			if (heldBlank != null) refusal(heldBlank);
		}

		// The walk of X or H: main hand, off hand, then armor.
		void handThenArmor(Loadout loadout, @Nullable LoadoutEntry preferred) {
			LoadoutEntry modified = modifiedMainHand(loadout);
			if (modified != null) {
				Gate gate = gate(modified);
				if (gate.outcome() != Outcome.SKIPPED) {
					say(modified.power().id(), gate);
					return;
				}
			}
			if (preferred != null && preferred != modified) {
				Gate gate = gate(preferred);
				if (gate.outcome() != Outcome.SKIPPED) {
					say(preferred.power().id(), gate);
					return;
				}
			}
			for (LoadoutEntry entry : loadout.entries(key)) {
				if (entry == preferred || entry == modified || entry.slot() != PowerSlot.MAINHAND) continue;
				Gate gate = gate(entry);
				if (gate.outcome() == Outcome.SKIPPED) continue;
				say(entry.power().id(), gate);
				return;
			}
			// A qualifying held blank consumes the press even though it has no entries
			Blank heldBlank = blankIn(PowerSlot.MAINHAND);
			if (heldBlank != null) {
				refusal(heldBlank);
				return;
			}
			List<LoadoutEntry> remaining = loadout.entries(key).stream()
				.filter(entry -> entry != preferred && entry.slot() != PowerSlot.MAINHAND)
				.sorted(Comparator.comparing(entry -> entry.slot().isArmor()))
				.toList();
			for (LoadoutEntry entry : remaining) {
				Gate gate = gate(entry);
				if (gate.outcome() == Outcome.SKIPPED) continue;
				if (gate.refused()) {
					remember(entry, gate);
					continue;
				}
				say(entry.power().id(), gate);
				return;
			}
			ItemStack held = player.getMainHandItem();
			if (Artifacts.isArtifact(held) || AccessService.isMasterStack(held)) {
				AccessResult access = AccessService.canUse(player, held);
				if (access.granted()) {
					cue(Cue.REFUSE);
				} else {
					refusal(held, access);
				}
				return;
			}
			sayRemembered();
		}

		private @Nullable LoadoutEntry modifiedMainHand(Loadout loadout) {
			if (key != PowerKey.X || !player.isShiftKeyDown()) return null;
			return loadout.entries(key).stream().filter(entry -> entry.slot() == PowerSlot.MAINHAND)
				.filter(entry -> entry.power().id().equals(HearthPath.POWER) || entry.grant().conditions().contains(PowerCondition.SNEAKING))
				.findFirst().orElse(null);
		}

		void z(Loadout loadout, @Nullable LoadoutEntry preferred) {
			List<LoadoutEntry> candidates = loadout.entries(PowerKey.Z);
			if (preferred != null) {
				candidates = new ArrayList<>(candidates);
				candidates.remove(preferred);
				candidates.addFirst(preferred);
			}
			int fired = 0;
			for (LoadoutEntry entry : candidates) {
				if (!entry.slot().isArmor()) continue;
				if (fired >= MAX_Z) break;
				Gate gate = gate(entry);
				if (gate.outcome() == Outcome.SKIPPED) continue;
				if (gate.refused()) {
					remember(entry, gate);
					continue;
				}
				if (gate.outcome() == Outcome.FIRED) fired++;
				say(entry.power().id(), gate);
			}
			if (fired > 0 || signShown || !line.isEmpty() || !chat.isEmpty() || !cues.isEmpty() || sayRemembered()) return;
			cue(Cue.REFUSE);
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
				case DENIED, INVALID, BLANK -> {
					return new Gate(Outcome.DENIED, stack, access, null);
				}
				case NOT_ARTIFACT -> {
					return skipped(stack);
				}
				case GRANTED -> {
				}
			}
			ArtifactData data = Artifacts.data(stack);
			MasterRegistry registry = MasterRegistry.get(player.level().getServer());
			int stage = LoadoutService.stage(data, registry);
			if (stage < entry.grant().minStage() || !LoadoutService.tuningAvailable(stack, entry.grant(), registry)) {
				return new Gate(Outcome.STAGE, stack, access, null);
			}
			PowerContext ctx = new PowerContext(player, stack, entry.slot(), entry.power(), entry.grant(), key, useKey, alternate, personalHearth);
			return switch (entry.power().kind()) {
				case TOGGLE -> {
					if (entry.power().skill() && (key != PowerKey.H || useKey || !player.isShiftKeyDown())) yield skipped(stack);
					yield new Gate(Outcome.FIRED, stack, access, Toggles.flip(player, entry.power()));
				}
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
				return new Gate(Outcome.SILENCED, ctx.stack(), access, Notice.cue(Cue.REFUSE));
			}
			// Check the effect's prerequisites before checking payment.
			EffectResult precheck = effect.precheck(ctx);
			if (precheck.status() == EffectResult.Status.REFUSED) return new Gate(Outcome.REFUSED, ctx.stack(), access, precheck.notice().orElse(null));
			boolean freeUse = effect.freeUse(ctx);
			if (!freeUse && ctx.grant().hasCooldown() && !CooldownService.ready(player, power)) {
				// The flask shows what the power would cost (the price quote of 0.2.5); a press that works says nothing
				if (power.equals(Bindweed.POWER)) {
					Bindweed.waitSign(player);
				} else if (power.equals(Adder.POWER)) {
					AdderEffects.waitSign(player);
				} else if (!effect.showsPressSign()) {
					PriceQuotes.cooldown(player, ManaService.cost(ctx));
				}
				return new Gate(Outcome.ON_COOLDOWN, ctx.stack(), access, Notice.cue(Cue.REFUSE));
			}
			boolean managesPrice = effect.managesPrice();
			int cost = freeUse || managesPrice ? 0 : ManaService.cost(ctx);
			if (cost > 0) {
				Gate refusal = manaRefusal(ctx, access, cost, effect.showsPressSign());
				if (refusal != null) return refusal;
			}
			ServerLevel originLevel = player.level();
			Vec3 origin = player.position();
			int etherBefore = managesPrice ? ManaService.powerCenti(player) : 0;
			EffectResult result = effect.apply(ctx);
			// A channel (0.2.13) took its price when it started and starts the cooldown when it completes: fired, nothing more here
			if (result.isPending()) return new Gate(Outcome.FIRED, ctx.stack(), access, result.notice().orElse(null));
			if (!result.succeeded()) return new Gate(Outcome.REFUSED, ctx.stack(), access, result.notice().orElse(null));
			if (!freeUse) CooldownService.start(ctx);
			if (cost > 0) ManaService.spend(player, cost * 100, power);
			// Free alternate actions close an existing power. Published placeholders have no gameplay effect.
			if (!freeUse && effect != PowerEffects.STUB) {
				int strength = managesPrice ? Math.max(0, etherBefore - ManaService.powerCenti(player)) / 100 : cost;
				SensitivePulses.committed(player, originLevel, origin, strength);
			}
			return new Gate(Outcome.FIRED, ctx.stack(), access, result.notice().orElse(null));
		}

		/**
		 * The Ether step of an ACTIVE press that costs something: «not enough» when the player holds less than the price,
		 * then, for a work power, the remainder rule (it may not take the Ether below what the cheapest ready event or one
		 * reaction of the loadout needs; a floor the reserve cannot hold above the price is cut to what it can). Null when
		 * the press may go on. Nothing is taken here.
		 */
		private @Nullable Gate manaRefusal(PowerContext ctx, AccessResult access, int cost, boolean showsPressSign) {
			ManaService.Shortfall shortfall = ManaService.shortfall(player, ctx.grant(), cost);
			if (shortfall == null) return null;
			Identifier power = ctx.power().id();
			if (power.equals(Bindweed.POWER)) Bindweed.refusalSign(player, cost);
			else if (power.equals(Adder.POWER)) AdderEffects.refusalSign(player, cost);
			else if (!showsPressSign) PriceQuotes.refused(player, cost);
			return new Gate(shortfall.lacking() ? Outcome.NO_MANA : Outcome.REMAINDER, ctx.stack(), access, Notice.cue(Cue.NOT_ENOUGH));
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
				say(rememberedEntry.power().id(), remembered);
				return true;
			}
			if (blank == null) return false;
			refusal(blank);
			return true;
		}

		/**
		 * Returns the first grant on this key for a worn blank whose conditions hold, in loadout order, or null.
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

		private void cue(Cue cue) {
			if (!cues.contains(cue)) cues.add(cue);
		}

		// The gate's notice: a refusal is a cue, anything else says what its notice says
		private void say(Identifier power, Gate gate) {
			if (power.equals(HearthPath.POWER)) {
				showPressSign(power, gate.outcome());
				if (gate.outcome() == Outcome.DENIED) {
					cue(Cue.REFUSE);
					return;
				}
			}
			if (showsPressSign(power)) {
				showPressSign(power, gate.outcome());
				if (gate.outcome() == Outcome.DENIED) denied(gate.stack(), false);
				return;
			}
			if (hasAbilitySign(power)) {
				if (gate.refused()) indicateRefusal(power);
				if (gate.outcome() == Outcome.DENIED) denied(gate.stack(), false);
				return;
			}
			switch (gate.outcome()) {
				case DENIED -> refusal(gate.stack(), gate.access());
				case STAGE -> cue(Cue.REFUSE);
				default -> {
					Notice notice = gate.notice();
					if (notice == null) return;
					if (notice.cue() != null) cue(notice.cue());
					if (notice.feedback() != null) {
						notice.feedback().show(player);
						signShown = true;
					}
					Component text = notice.text();
					if (text == null) return;
					(gate.refused() ? Feedback.REFUSED : Feedback.DONE).show(player);
					if (notice.channel() == Notice.Channel.ACTION_BAR) {
						line.add(text);
					} else {
						chat.add(Texts.prefixed(text));
					}
				}
			}
		}

		private static boolean hasAbilitySign(Identifier power) {
			return power.equals(Bindweed.POWER) || power.equals(Adder.POWER);
		}

		private void indicateRefusal(Identifier power) {
			if (power.equals(Bindweed.POWER)) Bindweed.refusalSign(player, Sign.NO_NUMBER);
			else AdderEffects.refusalSign(player, Sign.NO_NUMBER);
		}

		private static boolean showsPressSign(Identifier power) {
			return PowerEffects.get(power).map(PowerEffect::showsPressSign).orElse(false);
		}

		private void showPressSign(Identifier power, Outcome outcome) {
			Identifier waiting = power.withSuffix("_wait");
			Identifier refused = power.withSuffix("_refused");
			switch (outcome) {
				case FIRED -> {
					SignService.remove(player, waiting);
					SignService.remove(player, refused);
				}
				case ON_COOLDOWN -> {
					SignService.remove(player, refused);
					int seconds = (CooldownService.remainingTicks(player, power) + 19) / 20;
					SignService.set(player, waiting, PRESS_SIGN_TICKS, PRESS_SIGN_TICKS, seconds);
					signShown = true;
				}
				case DENIED, STAGE, REFUSED, SILENCED, NO_MANA, REMAINDER -> {
					SignService.remove(player, waiting);
					SignService.set(player, refused, PRESS_SIGN_TICKS, PRESS_SIGN_TICKS, Sign.NO_NUMBER);
					signShown = true;
				}
				case SKIPPED -> { }
			}
		}

		private void refusal(Blank blank) {
			Identifier power = blank.grant().power();
			if (showsPressSign(power)) showPressSign(power, Outcome.DENIED);
			else if (hasAbilitySign(power)) indicateRefusal(power);
			else refusal(blank.stack(), AccessResult.BLANK);
		}

		private void refusal(ItemStack stack, AccessResult access) {
			if (!AccessService.refuses(access)) return;
			cue(Cue.REFUSE);
			if (access == AccessResult.DENIED) denied(stack, true);
		}

		/**
		 * A stranger was refused: a log line, and for an admin (who has no bypass, D15) a chat hint with the commands that
		 * would let them in, at most every DENY_HINT_WINDOW ticks.
		 */
		private void denied(ItemStack stack, boolean allowAdminHint) {
			ArtifactData data = Artifacts.data(stack);
			Identifier master = data == null ? null : data.master().orElse(null);
			String name = player.getPlainTextName();
			Veldar.LOGGER.info("[Veldar] {}: {} не признал игрока (нет допуска)", name,
				master != null ? master : BuiltInRegistries.ITEM.getKey(stack.getItem()));
			if (!allowAdminHint || !VeldarPermissions.isAdmin(player)) return;
			if (!VeldarAttachments.runtime(player).takeDenyHint(player.level().getServer().getTickCount(), DENY_HINT_WINDOW)) return;
			Component hint = master != null
				? Component.translatable(Texts.DENY_HINT, Texts.cmd(Texts.CMD_ALLOW, master.getPath(), name), Texts.cmd(Texts.CMD_ALLOW, Texts.TARGET_ALL, name))
				: Component.translatable(Texts.DENY_HINT_HAND, Texts.cmd(Texts.CMD_ALLOW, Texts.TARGET_HAND, name));
			Feedback.REFUSED.show(player);
			chat.add(Texts.prefixed(hint.copy().withStyle(ChatFormatting.GRAY)));
		}

		// Keep legacy diagnostics inside the report. Only signs and cues reach the player.
		DispatchReport finish() {
			Optional<Component> sent = Optional.empty();
			if (!line.isEmpty()) {
				MutableComponent body = Component.empty();
				for (int i = 0; i < line.size(); i++) {
					if (i > 0) body.append(Component.literal(" · ").withStyle(ChatFormatting.GRAY));
					body.append(line.get(i));
				}
				MutableComponent prefixed = Texts.prefixed(body);
				sent = Optional.of(prefixed);
			}
			for (Component message : chat) Veldar.LOGGER.debug("{}", message.getString());
			for (Cue played : cues) Cues.play(player, played);
			return new DispatchReport(key, steps, sent, chat, cues);
		}
	}
}
