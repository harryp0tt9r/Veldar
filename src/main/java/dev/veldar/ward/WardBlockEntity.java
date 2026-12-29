package dev.veldar.ward;

import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

import dev.veldar.artifact.OpalData;
import dev.veldar.fx.Mote;
import dev.veldar.item.VeldarComponents;
import dev.veldar.item.VeldarItems;
import net.minecraft.core.BlockPos;
import net.minecraft.core.UUIDUtil;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Containers;
import net.minecraft.world.MenuProvider;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.CollisionContext;

public final class WardBlockEntity extends BlockEntity implements MenuProvider {
	// Playtest values. Each running ward uses one charge per minute, plus one per accepted damage event.
	static final int PASSIVE_INTERVAL = 20 * 60;
	static final int ATTACK_INTERVAL = 20;
	static final int HIT_COST = 1;
	static final float DAMAGE = 4;
	private static final int PREVIEW_TICKS = 20 * 8;
	private static final int GLYPHS = 64;
	private static final Mote RUNE = Mote.Shape.SEAL.of(0xdac6ff, 1.65F);

	final SimpleContainer opals = new SimpleContainer(3) {
		@Override
		public void setChanged() {
			super.setChanged();
			WardBlockEntity.this.setChanged();
		}
	};

	private final Object indexToken = new Object();
	private final Map<Mob, ServerPlayer> threats = new HashMap<>();
	private UUID owner;
	private int settings;
	private int poweredTicks;
	private int combatTicks;
	private UUID previewViewer;
	private long previewUntil;

	WardBlockEntity(BlockPos pos, BlockState state) {
		super(Ward.ENTITY, pos, state);
	}

	void initializePlacement(UUID id) {
		owner = id;
		settings = 0;
		poweredTicks = 0;
		setChanged();
	}

	@Override
	public void clearRemoved() {
		super.clearRemoved();
		if (level instanceof ServerLevel server) WardArea.add(server, worldPosition, indexToken);
	}

	@Override
	public void setRemoved() {
		super.setRemoved();
		if (level instanceof ServerLevel server) WardArea.remove(server, worldPosition, indexToken);
		threats.clear();
		previewViewer = null;
		previewUntil = 0;
	}

	@Override
	public Component getDisplayName() {
		return Component.translatable("block.veldar.ward");
	}

	@Override
	public WardMenu createMenu(int id, Inventory inventory, Player player) {
		return canConfigure(player) ? new WardMenu(id, inventory, this) : null;
	}

	boolean canConfigure(Player player) {
		if (level != player.level() || isRemoved() || player.isSpectator() || !Objects.equals(owner, player.getUUID())
				|| !level.getChunkSource().hasChunk(worldPosition.getX() >> 4, worldPosition.getZ() >> 4)
				|| level.getBlockEntity(worldPosition) != this || !complete()) return false;
		for (var part : WardBlock.Part.values()) {
			if (player.isWithinBlockInteractionRange(part.at(worldPosition), 4)) return true;
		}
		return false;
	}

	static boolean accepts(ItemStack stack) {
		return stack.is(VeldarItems.OPAL);
	}

	static int charge(ItemStack stack) {
		return accepts(stack) ? stack.getOrDefault(VeldarComponents.OPAL, OpalData.CLEAN).charge() : 0;
	}

	int settings() {
		return settings;
	}

	void toggle(int setting) {
		settings ^= setting;
		if (!enabled(WardMenu.NEUTRAL) || setting == WardMenu.BY_ANY_PLAYER) threats.clear();
		setChanged();
	}

	boolean isRunning(int setting) {
		return enabled(setting) && poweredSlot() >= 0;
	}

	boolean complete() {
		return WardBlock.isPart(level.getBlockState(WardBlock.Part.MIDDLE.at(worldPosition)), WardBlock.Part.MIDDLE)
			&& WardBlock.isPart(level.getBlockState(WardBlock.Part.EYE.at(worldPosition)), WardBlock.Part.EYE);
	}

	private boolean enabled(int setting) {
		return (settings & setting) != 0;
	}

	private int poweredSlot() {
		if (charge(opals.getItem(0)) > 0) return 0;
		return charge(opals.getItem(1)) > 0 ? 1 : -1;
	}

	private void spend(int amount) {
		int slot = poweredSlot();
		if (slot == -1) return;
		var stack = opals.getItem(slot);
		var core = stack.getOrDefault(VeldarComponents.OPAL, OpalData.CLEAN);
		stack.set(VeldarComponents.OPAL, new OpalData(core.type(), core.tuning(), core.charge() - amount, core.name()));
		opals.setChanged();
		flushDepleted();
	}

	void flushDepleted() {
		for (int slot = 0; slot < WardMenu.INPUT_SLOTS; slot++) {
			var stack = opals.getItem(slot);
			if (!accepts(stack) || charge(stack) != 0) continue;
			var output = opals.getItem(WardMenu.OUTPUT);
			if (!output.isEmpty() && !ItemStack.isSameItemSameComponents(stack, output)) continue;
			int space = Math.min(WardMenu.MAX_OUTPUT, stack.getMaxStackSize()) - output.getCount();
			if (space <= 0) return;
			var moved = opals.removeItem(slot, Math.min(space, stack.getCount()));
			if (output.isEmpty()) {
				opals.setItem(WardMenu.OUTPUT, moved);
			} else {
				output.grow(moved.getCount());
				opals.setChanged();
			}
		}
	}

	private boolean protects(Player player) {
		return player.isAlive() && !player.isSpectator() && player.level() == level
			&& (enabled(WardMenu.BY_ANY_PLAYER) || Objects.equals(owner, player.getUUID()))
			&& contains(player.position());
	}

	void recordThreat(ServerPlayer player, Mob mob) {
		if (isRunning(WardMenu.NEUTRAL) && protects(player) && contains(mob.position()) && Ward.isNeutralAttacker(mob)) {
			threats.put(mob, player);
		}
	}

	private boolean contains(Vec3 position) {
		return Vec3.atBottomCenterOf(worldPosition).distanceToSqr(position) <= WardArea.RADIUS * WardArea.RADIUS;
	}

	void tick(ServerLevel server) {
		if (!WardArea.operatesAt(server, worldPosition) || !complete()) {
			threats.clear();
			return;
		}
		flushDepleted();
		if (previewViewer != null) drawPreview(server);
		int active = WardMenu.HOSTILE | WardMenu.NEUTRAL;
		if (server.dimension().equals(ServerLevel.OVERWORLD)) active |= WardMenu.SPAWN;
		if ((settings & active) == 0 || poweredSlot() < 0) {
			threats.clear();
			return;
		}
		if (++poweredTicks == PASSIVE_INTERVAL) {
			poweredTicks = 0;
			spend(1);
		}
		server.blockEntityChanged(worldPosition); // Preserve the elapsed fraction without notifying comparators every tick.
		if (!enabled(WardMenu.HOSTILE) && !enabled(WardMenu.NEUTRAL)) return;
		if (++combatTicks < ATTACK_INTERVAL) return;
		combatTicks = 0;
		if (poweredSlot() >= 0) strike(server);
		threats.clear();
	}

	private void strike(ServerLevel server) {
		Vec3 center = Vec3.atBottomCenterOf(worldPosition);
		var candidates = server.getEntitiesOfClass(Mob.class, new AABB(center, center).inflate(WardArea.RADIUS),
			mob -> mob.isAlive() && contains(mob.position()) && isTarget(mob));
		candidates.sort(java.util.Comparator.comparingDouble(mob -> mob.distanceToSqr(center)));
		for (Mob mob : candidates) {
			if (sees(server, mob) && mob.hurtServer(server, server.damageSources().generic(), DAMAGE)) {
				spend(HIT_COST);
				return;
			}
		}
	}

	private boolean isTarget(Mob mob) {
		if (Ward.isHostile(mob)) return enabled(WardMenu.HOSTILE);
		var victim = threats.get(mob);
		return enabled(WardMenu.NEUTRAL) && victim != null && protects(victim) && Ward.isNeutralAttacker(mob);
	}

	private boolean sees(ServerLevel server, Mob mob) {
		var start = Vec3.atBottomCenterOf(worldPosition).add(0, 3, 0);
		var end = mob.getEyePosition();
		// The Ward itself cannot obstruct the ray, including when aiming down at low mobs nearby.
		return BlockGetter.traverseBlocks(start, end, server, (world, pos) -> {
			var chunk = world.getChunkSource().getChunkNow(pos.getX() >> 4, pos.getZ() >> 4);
			if (chunk == null) return Boolean.FALSE;
			if (pos.getX() == worldPosition.getX() && pos.getZ() == worldPosition.getZ()
					&& pos.getY() >= worldPosition.getY() && pos.getY() <= WardBlock.Part.EYE.at(worldPosition).getY()) return null;
			var shape = chunk.getBlockState(pos).getCollisionShape(world, pos, CollisionContext.empty());
			return shape.clip(start, end, pos) == null ? null : Boolean.FALSE;
		}, world -> Boolean.TRUE);
	}

	void preview(ServerPlayer player) {
		long now = player.level().getGameTime();
		if (now < previewUntil) return;
		previewViewer = player.getUUID();
		previewUntil = now + PREVIEW_TICKS;
	}

	private void drawPreview(ServerLevel server) {
		long now = server.getGameTime();
		if (now >= previewUntil || !(server.getPlayerByUUID(previewViewer) instanceof ServerPlayer viewer) || !contains(viewer.position())) {
			previewViewer = null;
			return;
		}
		if (now % 7 != 0) return;
		double phase = (PREVIEW_TICKS - (previewUntil - now)) * .13;
		for (int i = 0; i < GLYPHS; i++) {
			double angle = i * Math.TAU / GLYPHS;
			server.sendParticles(viewer, RUNE, true, true,
				worldPosition.getX() + .5 + WardArea.RADIUS * Math.cos(angle),
				worldPosition.getY() + .75 + .45 * Math.sin(phase + 4 * angle),
				worldPosition.getZ() + .5 + WardArea.RADIUS * Math.sin(angle), 1, 0, 0, 0, 0);
		}
	}

	@Override
	public void preRemoveSideEffects(BlockPos pos, BlockState state) {
		if (level instanceof ServerLevel server) {
			Containers.dropContents(server, pos, opals);
			opals.clearContent();
		}
	}

	@Override
	protected void saveAdditional(ValueOutput output) {
		super.saveAdditional(output);
		if (owner != null) output.store("owner", UUIDUtil.CODEC, owner);
		output.putInt("settings", settings);
		output.putInt("powered_ticks", poweredTicks);
		output.store("primary", ItemStack.OPTIONAL_CODEC, opals.getItem(0));
		output.store("reserve", ItemStack.OPTIONAL_CODEC, opals.getItem(1));
		output.store("output", ItemStack.OPTIONAL_CODEC, opals.getItem(WardMenu.OUTPUT));
	}

	@Override
	protected void loadAdditional(ValueInput input) {
		super.loadAdditional(input);
		owner = input.read("owner", UUIDUtil.CODEC).orElse(null);
		settings = input.getIntOr("settings", 0) & WardMenu.ALL_SETTINGS;
		poweredTicks = Math.clamp(input.getIntOr("powered_ticks", 0), 0, PASSIVE_INTERVAL - 1);
		opals.setItem(0, input.read("primary", ItemStack.OPTIONAL_CODEC).orElse(ItemStack.EMPTY));
		opals.setItem(1, input.read("reserve", ItemStack.OPTIONAL_CODEC).orElse(ItemStack.EMPTY));
		opals.setItem(WardMenu.OUTPUT, input.read("output", ItemStack.OPTIONAL_CODEC).orElse(ItemStack.EMPTY));
	}
}
