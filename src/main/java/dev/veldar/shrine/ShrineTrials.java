package dev.veldar.shrine;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;

import dev.veldar.Veldar;
import dev.veldar.fx.Mote;
import dev.veldar.master.MasterDef;
import dev.veldar.master.Masters;
import dev.veldar.sign.Sign;
import dev.veldar.sign.SignService;
import dev.veldar.shrine.ShrineTrialData.Site;
import net.fabricmc.fabric.api.attachment.v1.AttachmentRegistry;
import net.fabricmc.fabric.api.attachment.v1.AttachmentType;
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerEntityEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.event.player.PlayerBlockBreakEvents;
import net.fabricmc.fabric.api.event.player.UseBlockCallback;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.RandomSource;
import net.minecraft.world.Difficulty;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.DyedItemColor;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.phys.Vec3;

public final class ShrineTrials {
	private static final Identifier STARTER_ID = Veldar.id("shrine_starter");
	private static final Identifier STARTED = Veldar.id("shrine_started");
	private static final Identifier REWARD = Veldar.id("shrine_reward");
	private static final Identifier DRY_WIND = Veldar.id("dry_wind");
	private static final Identifier WAIT = Veldar.id("shrine_wait");
	private static final int RESET_TICKS = 160;
	private static final int LOAD_GRACE_TICKS = 40;
	private static final int RADIUS = 15;
	private static final int HEIGHT = 8;

	public static final Block STARTER = Registry.register(BuiltInRegistries.BLOCK, STARTER_ID, new ShrineStarter(
		BlockBehaviour.Properties.ofFullCopy(Blocks.CHISELED_STONE_BRICKS)
			.setId(ResourceKey.create(Registries.BLOCK, STARTER_ID)).strength(-1, 3_600_000).lightLevel(state -> 5)));
	static final BlockEntityType<ShrineStarter.Anchor> STARTER_ENTITY = Registry.register(BuiltInRegistries.BLOCK_ENTITY_TYPE,
		STARTER_ID, new BlockEntityType<>(ShrineStarter.Anchor::new, Set.of(STARTER)));

	record Layout(BlockPos arena, BlockPos reward) {
		static final Codec<Layout> CODEC = RecordCodecBuilder.create(i -> i.group(
			BlockPos.CODEC.fieldOf("arena").forGetter(Layout::arena),
			BlockPos.CODEC.fieldOf("reward").forGetter(Layout::reward)
		).apply(i, Layout::new));
	}

	record RewardChest(BlockPos starter, boolean supplied) {
		static final Codec<RewardChest> CODEC = RecordCodecBuilder.create(i -> i.group(
			BlockPos.CODEC.fieldOf("starter").forGetter(RewardChest::starter),
			Codec.BOOL.optionalFieldOf("supplied", false).forGetter(RewardChest::supplied)
		).apply(i, RewardChest::new));
	}

	record BossLink(Site site, BlockPos arena, Identifier master) {
		static final Codec<BossLink> CODEC = RecordCodecBuilder.create(i -> i.group(
			Site.CODEC.fieldOf("site").forGetter(BossLink::site),
			BlockPos.CODEC.fieldOf("arena").forGetter(BossLink::arena),
			Identifier.CODEC.fieldOf("master").forGetter(BossLink::master)
		).apply(i, BossLink::new));
	}

	private static final AttachmentType<Layout> LAYOUT = persistent("shrine_layout", Layout.CODEC);
	private static final AttachmentType<RewardChest> CHEST = persistent("shrine_reward_chest", RewardChest.CODEC);
	static final AttachmentType<BossLink> BOSS = persistent("shrine_boss", BossLink.CODEC);
	private static final Map<ServerLevel, Map<Mob, Long>> BOSSES = new HashMap<>();

	private ShrineTrials() {
	}

	private static <T> AttachmentType<T> persistent(String path, Codec<T> codec) {
		return AttachmentRegistry.create(Veldar.id(path), builder -> builder.persistent(codec));
	}

	public static void init() {
		MasterImprint.init();
		DryWindSpirit.init();
		ServerLivingEntityEvents.AFTER_DEATH.register(ShrineTrials::onDeath);
		ServerLivingEntityEvents.ALLOW_DAMAGE.register(ShrineTrials::allowDamage);
		ServerEntityEvents.ENTITY_LOAD.register((entity, level) -> {
			if (entity instanceof Mob boss && boss.hasAttached(BOSS)) {
				BOSSES.computeIfAbsent(level, key -> new HashMap<>()).put(boss, level.getGameTime());
			}
		});
		ServerEntityEvents.ENTITY_UNLOAD.register((entity, level) -> {
			var tracked = BOSSES.get(level);
			if (tracked != null) tracked.remove(entity);
		});
		ServerTickEvents.END_LEVEL_TICK.register(ShrineTrials::tick);
		ServerLifecycleEvents.SERVER_STOPPED.register(server -> BOSSES.keySet().removeIf(level -> level.getServer() == server));
		UseBlockCallback.EVENT.register((player, level, hand, hit) -> {
			if (!(player instanceof ServerPlayer serverPlayer) || !canFight(serverPlayer) || hand != InteractionHand.MAIN_HAND) {
				return InteractionResult.PASS;
			}
			if (level.getBlockEntity(hit.getBlockPos()) instanceof ChestBlockEntity chest) return open(serverPlayer, chest);
			return InteractionResult.PASS;
		});
		PlayerBlockBreakEvents.BEFORE.register((level, player, pos, state, blockEntity) -> {
			return player.isCreative() || !protectReward(blockEntity);
		});
	}

	public static boolean protectReward(BlockEntity blockEntity) {
		var reward = blockEntity == null ? null : blockEntity.getAttached(CHEST);
		return reward != null && !reward.supplied();
	}

	/** Worldgen links absolute, transformed positions after placing the starter in its owning chunk. */
	public static void linkStarter(BlockEntity anchor, BlockPos arena, BlockPos reward) {
		if (!(anchor instanceof ShrineStarter.Anchor)) throw new IllegalArgumentException("Expected shrine starter");
		anchor.setAttached(LAYOUT, new Layout(arena.immutable(), reward.immutable()));
		anchor.setChanged();
	}

	/** Link the authored, ordinary single chest in its own chunk, which may be far from the starter. */
	public static void linkReward(BlockEntity chest, BlockPos starter) {
		if (!(chest instanceof ChestBlockEntity)) throw new IllegalArgumentException("Expected shrine chest");
		if (chest.hasAttached(CHEST)) return;
		chest.setAttached(CHEST, new RewardChest(starter.immutable(), false));
		chest.setChanged();
	}

	public static boolean completed(ServerLevel level, BlockPos starter) {
		return ShrineTrialData.get(level).imprint(new Site(level, starter)).isPresent();
	}

	static boolean activate(ServerPlayer player, ShrineStarter.Anchor anchor) {
		if (!canFight(player)) return false;
		var level = player.level();
		var layout = anchor.getAttached(LAYOUT);
		var site = new Site(level, anchor.getBlockPos());
		var data = ShrineTrialData.get(level);
		if (data.imprint(site).isPresent()) {
			cue(player, REWARD);
			return false;
		}
		if (layout == null || level.getDifficulty() == Difficulty.PEACEFUL
				|| !level.isPositionEntityTicking(layout.arena()) || !inArena(player, layout.arena())) {
			cue(player, WAIT);
			return false;
		}
		var attempt = data.attempt(site);
		if (attempt.isPresent() && (level.getEntityInAnyDimension(attempt.get().boss()) != null || !arenaEntitiesLoaded(level, layout.arena())
				|| level.getGameTime() - attempt.get().started() < LOAD_GRACE_TICKS)) {
			cue(player, WAIT);
			return false;
		}
		var players = participants(level, layout.arena());
		var master = encounterMaster(level, site.starter());
		boolean dryWindArena = master.id().equals(DRY_WIND) && isArenaLayout(site.starter(), layout);
		int partySize = Math.max(1, players.size());
		var boss = dryWindArena ? createSpirit(level, partySize) : createBoss(level, master, partySize);
		if (boss == null) return false;
		boss.snapTo(Vec3.atBottomCenterOf(layout.arena()));
		if (!level.noCollision(boss)) {
			cue(player, WAIT);
			return false;
		}
		boss.setAttached(BOSS, new BossLink(site, layout.arena(), master.id()));
		data.started(site, layout.reward(), boss.getUUID(), level.getGameTime());
		if (!level.addFreshEntity(boss)) {
			data.resolves(site, boss.getUUID(), null);
			cue(player, WAIT);
			return false;
		}
		boss.setTarget(player);
		if (boss instanceof DryWindSpirit spirit) spirit.emerge(level.getGameTime(), player);
		for (var participant : players) cue(participant, STARTED);
		return true;
	}

	// The authored arena start is four blocks from the boss and 34 levels above its chest.
	// Match all rotations of the saved 0.9.1 links as well as newly generated arenas.
	static boolean isArenaLayout(BlockPos starter, Layout layout) {
		var boss = layout.arena().subtract(starter);
		var reward = layout.reward().subtract(starter);
		return boss.getY() == 1 && reward.getY() == -34
			&& (Math.abs(boss.getX()) == 4 && boss.getZ() == 0
				|| boss.getX() == 0 && Math.abs(boss.getZ()) == 4);
	}

	private static DryWindSpirit createSpirit(ServerLevel level, int participants) {
		var spirit = DryWindSpirit.TYPE.create(level, EntitySpawnReason.EVENT);
		if (spirit == null) return null;
		spirit.setPersistenceRequired();
		spirit.getAttribute(Attributes.MAX_HEALTH).setBaseValue(healthForParty(participants));
		spirit.setHealth(spirit.getMaxHealth());
		return spirit;
	}

	private static int healthForParty(int participants) {
		return 42 + 14 * Math.min(3, participants - 1);
	}

	private static boolean arenaEntitiesLoaded(ServerLevel level, BlockPos arena) {
		int firstX = (arena.getX() - RADIUS) >> 4;
		int firstZ = (arena.getZ() - RADIUS) >> 4;
		int lastX = (arena.getX() + RADIUS) >> 4;
		int lastZ = (arena.getZ() + RADIUS) >> 4;
		for (int x = firstX; x <= lastX; x++) {
			for (int z = firstZ; z <= lastZ; z++) {
				if (!level.areEntitiesLoaded(ChunkPos.pack(x, z))) return false;
			}
		}
		return true;
	}

	private static MasterDef encounterMaster(ServerLevel level, BlockPos starter) {
		var masters = Masters.all();
		return masters.get(RandomSource.create(level.getSeed() ^ starter.asLong()).nextInt(masters.size()));
	}

	enum Pattern {
		AXE, BOW, HUNGER;

		static Pattern forMaster(Identifier master) {
			return switch (master.getPath()) {
				case "iron_heart", "dry_wind", "windfall", "earth_rumble" -> AXE;
				case "storm_petrel", "snake_tongue", "lodestar" -> BOW;
				case "night_hag", "starfall", "great_serpent" -> HUNGER;
				default -> throw new IllegalArgumentException("No shrine combat pattern for " + master);
			};
		}
	}

	private static Mob createBoss(ServerLevel level, MasterDef master, int participants) {
		Pattern pattern = Pattern.forMaster(master.id());
		Mob boss = switch (pattern) {
			case AXE -> EntityTypes.VINDICATOR.create(level, EntitySpawnReason.EVENT);
			case BOW -> EntityTypes.SKELETON.create(level, EntitySpawnReason.EVENT);
			case HUNGER -> EntityTypes.HUSK.create(level, EntitySpawnReason.EVENT);
		};
		if (boss == null) return null;
		switch (pattern) {
			case AXE -> {
				boss.setItemSlot(EquipmentSlot.MAINHAND, new ItemStack(Items.IRON_AXE));
				boss.getAttribute(Attributes.ATTACK_DAMAGE).setBaseValue(4);
			}
			case BOW -> {
				boss.setItemSlot(EquipmentSlot.MAINHAND, new ItemStack(Items.BOW));
				boss.setItemSlot(EquipmentSlot.HEAD, new ItemStack(Items.CARVED_PUMPKIN));
			}
			case HUNGER -> {
				boss.getAttribute(Attributes.ATTACK_DAMAGE).setBaseValue(5);
				boss.getAttribute(Attributes.MOVEMENT_SPEED).setBaseValue(0.31);
			}
		}
		boss.setLeftHanded(false);
		boss.setCanPickUpLoot(false);
		boss.setPersistenceRequired();
		boss.setDropChance(EquipmentSlot.MAINHAND, 0);
		boss.setDropChance(EquipmentSlot.HEAD, 0);
		var tunic = new ItemStack(Items.LEATHER_CHESTPLATE);
		tunic.set(DataComponents.DYED_COLOR, new DyedItemColor(livery(master.id())));
		boss.setItemSlot(EquipmentSlot.CHEST, tunic);
		boss.setDropChance(EquipmentSlot.CHEST, 0);
		boss.getAttribute(Attributes.MAX_HEALTH).setBaseValue(healthForParty(participants));
		boss.getAttribute(Attributes.KNOCKBACK_RESISTANCE).setBaseValue(0.35);
		boss.setHealth(boss.getMaxHealth());
		return boss;
	}

	private static int livery(Identifier master) {
		return switch (master.getPath()) {
			case "iron_heart" -> 0x7d8d9f;
			case "night_hag" -> 0x704e82;
			case "storm_petrel" -> 0x5674ad;
			case "starfall" -> 0x4850a3;
			case "dry_wind" -> 0x8e4634;
			case "snake_tongue" -> 0x3d9265;
			case "great_serpent" -> 0x6a7533;
			case "windfall" -> 0x95652d;
			case "earth_rumble" -> 0x75634e;
			case "lodestar" -> 0xb9a457;
			default -> throw new IllegalArgumentException("No shrine livery for " + master);
		};
	}

	private static boolean current(ServerLevel level, Mob boss, BossLink link) {
		return link.site().dimension().equals(level.dimension().identifier()) && ShrineTrialData.get(level)
			.attempt(link.site()).filter(attempt -> attempt.boss().equals(boss.getUUID())).isPresent();
	}

	private static void tick(ServerLevel level) {
		var tracked = BOSSES.get(level);
		if (tracked == null || tracked.isEmpty()) return;
		long now = level.getGameTime();
		// discard() fires ENTITY_UNLOAD synchronously and removes the boss from the live map.
		for (Mob boss : new ArrayList<>(tracked.keySet())) {
			if (!boss.isAlive()) continue;
			if (!level.isPositionEntityTicking(boss.blockPosition())) {
				if (boss instanceof DryWindSpirit spirit) {
					spirit.stopFight(now);
					tracked.put(boss, now);
				}
				continue;
			}
			var link = boss.getAttached(BOSS);
			if (link == null) continue;
			if (!current(level, boss, link)) {
				boss.discard();
				continue;
			}
			var players = participants(level, link.arena());
			if (players.isEmpty()) {
				if (boss instanceof DryWindSpirit spirit) spirit.stopFight(now);
				if (now - tracked.get(boss) >= RESET_TICKS) {
					ShrineTrialData.get(level).resolves(link.site(), boss.getUUID(), null);
					boss.discard();
				}
				continue;
			}
			tracked.put(boss, now);
			if (!inArena(boss, link.arena()) && level.isPositionEntityTicking(link.arena())) {
				if (boss instanceof DryWindSpirit spirit) spirit.stopFight(now);
				boss.snapTo(Vec3.atBottomCenterOf(link.arena()));
				boss.setDeltaMovement(Vec3.ZERO);
				boss.getNavigation().stop();
			}
			var target = boss.getTarget();
			if (target == null || !players.contains(target)) {
				target = players.getFirst();
				boss.setTarget(target);
			}
			if (boss instanceof DryWindSpirit spirit) {
				spirit.fight(level, (ServerPlayer) target, players, now);
			} else {
				showAttack(level, boss, target, link, now);
			}
		}
	}

	private static void showAttack(ServerLevel level, Mob boss, LivingEntity target, BossLink link, long now) {
		Pattern pattern = Pattern.forMaster(link.master());
		boolean drawing = pattern == Pattern.BOW && boss.isUsingItem() && boss.getTicksUsingItem() % 6 == 1;
		boolean aboutToClash = pattern != Pattern.BOW && now % 8 == 0 && boss.distanceToSqr(target) <= 16
			&& boss.getSensing().hasLineOfSight(target);
		if (!drawing && !aboutToClash) return;
		var particle = switch (pattern) {
			case AXE -> Mote.Shape.CINDER.of(0xeb8d46, 1.0F);
			case BOW -> Mote.Shape.SPARK.of(0xf0dda0, 0.9F);
			case HUNGER -> Mote.Shape.WISP.of(0x9cac55, 1.0F);
		};
		level.sendParticles(particle, boss.getX(), boss.getY() + 1.3, boss.getZ(), 4, .38, .25, .38, .01);
	}

	private static boolean canFight(ServerPlayer player) {
		return player.isAlive() && !player.isSpectator() && !player.isCreative();
	}

	private static boolean inArena(LivingEntity entity, BlockPos arena) {
		double x = entity.getX() - (arena.getX() + 0.5);
		double z = entity.getZ() - (arena.getZ() + 0.5);
		return x * x + z * z <= RADIUS * RADIUS && Math.abs(entity.getY() - arena.getY()) <= HEIGHT;
	}

	private static List<ServerPlayer> participants(ServerLevel level, BlockPos arena) {
		return level.getPlayers(player -> canFight(player) && inArena(player, arena));
	}

	private static boolean allowDamage(LivingEntity target, DamageSource source, float amount) {
		if (target instanceof Mob boss && boss.level() instanceof ServerLevel level) {
			var link = boss.getAttached(BOSS);
			if (link != null) {
				return current(level, boss, link)
					&& (!(source.getEntity() instanceof ServerPlayer player) || canFight(player) && inArena(player, link.arena()));
			}
		}
		if (source.getEntity() instanceof Mob boss && boss.level() instanceof ServerLevel level) {
			var link = boss.getAttached(BOSS);
			if (link != null) {
				return current(level, boss, link) && target instanceof ServerPlayer player && canFight(player)
					&& inArena(player, link.arena());
			}
		}
		return true;
	}

	private static void onDeath(LivingEntity entity, DamageSource source) {
		if (!(entity instanceof Mob boss) || !(boss.level() instanceof ServerLevel level)) return;
		var link = boss.getAttached(BOSS);
		if (link == null || !current(level, boss, link)) return;
		Identifier imprint = null;
		// Vanilla keeps recent player credit across periodic damage and attributes a tame wolf's hit to its owner.
		var credited = source.getEntity() instanceof ServerPlayer player ? player : boss.getLastHurtByPlayer();
		if (credited instanceof ServerPlayer player && canFight(player) && inArena(player, link.arena())) {
			var masters = Masters.all();
			imprint = masters.get(level.getRandom().nextInt(masters.size())).id();
		}
		if (ShrineTrialData.get(level).resolves(link.site(), boss.getUUID(), imprint) && imprint != null) {
			for (var player : participants(level, link.arena())) cue(player, REWARD);
		}
	}

	static InteractionResult open(ServerPlayer player, ChestBlockEntity chest) {
		var reward = chest.getAttached(CHEST);
		if (reward == null || reward.supplied()) return InteractionResult.PASS;
		var level = player.level();
		var imprint = ShrineTrialData.get(level).imprintAt(new Site(level, reward.starter()), chest.getBlockPos());
		if (imprint.isEmpty()) {
			cue(player, WAIT);
			return InteractionResult.FAIL;
		}
		for (int slot = 0; slot < chest.getContainerSize(); slot++) {
			if (chest.getItem(slot).isEmpty()) {
				// The receipt and item persist in the same chest NBT. Neither repeated opens nor a restart can refill it.
				chest.setItem(slot, MasterImprint.create(imprint.get()));
				chest.setAttached(CHEST, new RewardChest(reward.starter(), true));
				chest.setChanged();
				break;
			}
		}
		return InteractionResult.PASS;
	}

	private static void cue(ServerPlayer player, Identifier icon) {
		SignService.set(player, icon, 75, 75, Sign.NO_NUMBER);
	}
}
