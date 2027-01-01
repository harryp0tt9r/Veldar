package dev.veldar.shrine;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;

import dev.veldar.Veldar;
import dev.veldar.master.Masters;
import dev.veldar.sign.Sign;
import dev.veldar.sign.SignService;
import dev.veldar.shrine.ShrineTrialData.Site;
import net.fabricmc.fabric.api.attachment.v1.AttachmentRegistry;
import net.fabricmc.fabric.api.attachment.v1.AttachmentType;
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerChunkEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerEntityEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.event.player.PlayerBlockBreakEvents;
import net.fabricmc.fabric.api.event.player.UseBlockCallback;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerBossEvent;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Prediction;
import net.minecraft.world.BossEvent;
import net.minecraft.world.Difficulty;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.OwnableEntity;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;

public final class ShrineTrials {
	private static final Identifier STARTER_ID = Veldar.id("shrine_starter");
	private static final Identifier STARTED = Veldar.id("shrine_started");
	private static final Identifier REWARD = Veldar.id("shrine_reward");
	private static final Identifier KEY = Veldar.id("shrine_key");
	private static final Identifier WAIT = Veldar.id("shrine_wait");
	private static final int RESET_TICKS = 160;
	private static final int LOAD_GRACE_TICKS = 40;
	private static final int APPROACH = 28;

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

	record SiteLayout(BlockPos starter, Layout layout, Optional<Identifier> master) {
		static final Codec<SiteLayout> CODEC = RecordCodecBuilder.create(i -> i.group(
			BlockPos.CODEC.fieldOf("starter").forGetter(SiteLayout::starter),
			Layout.CODEC.fieldOf("layout").forGetter(SiteLayout::layout),
			Identifier.CODEC.optionalFieldOf("master").forGetter(SiteLayout::master)
		).apply(i, SiteLayout::new));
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
	private static final AttachmentType<List<SiteLayout>> SITES = persistent("shrine_sites", SiteLayout.CODEC.listOf());
	private static final Map<ServerLevel, Set<BlockPos>> LEGACY_REWARDS = new HashMap<>();
	private static final Map<ServerLevel, Map<Mob, Encounter>> BOSSES = new HashMap<>();
	private static final Map<ServerLevel, Map<BlockPos, Long>> MISSING = new HashMap<>();

	private static final class Encounter {
		private final ServerBossEvent bar;
		private long lastActive;

		private Encounter(Mob boss, BossLink link, long now) {
			var name = Masters.byId(link.master()).orElseThrow().nameKey();
			bar = new ServerBossEvent(boss.getUUID(), Component.translatable(name), BossEvent.BossBarColor.RED, BossEvent.BossBarOverlay.PROGRESS);
			lastActive = now;
		}

		private void show(Mob boss, List<ServerPlayer> players) {
			bar.setProgress(boss.getHealth() / boss.getMaxHealth());
			for (var player : List.copyOf(bar.getPlayers())) if (!players.contains(player)) bar.removePlayer(player);
			for (var player : players) bar.addPlayer(player);
		}
	}

	private ShrineTrials() {
	}

	private static <T> AttachmentType<T> persistent(String path, Codec<T> codec) {
		return AttachmentRegistry.create(Veldar.id(path), builder -> builder.persistent(codec));
	}

	public static void init() {
		MasterImprint.init();
		MasterKey.init();
		ShrineVault.init();
		DryWindSpirit.init();
		ShrineSnake.init();
		ServerLivingEntityEvents.AFTER_DEATH.register(ShrineTrials::onDeath);
		ServerLivingEntityEvents.ALLOW_DAMAGE.register(ShrineTrials::allowDamage);
		ServerEntityEvents.ENTITY_LOAD.register((entity, level) -> {
			if (entity instanceof Mob boss && boss.hasAttached(BOSS)) {
				var link = boss.getAttachedOrThrow(BOSS);
				BOSSES.computeIfAbsent(level, key -> new HashMap<>()).put(boss, new Encounter(boss, link, level.getGameTime()));
			}
		});
		ServerEntityEvents.ENTITY_UNLOAD.register((entity, level) -> {
			var tracked = BOSSES.get(level);
			var encounter = tracked == null ? null : tracked.remove(entity);
			if (encounter != null) {
				encounter.bar.removeAllPlayers();
				if (entity instanceof DryWindSpirit spirit) spirit.suspend(level.getGameTime());
			}
		});
		ServerChunkEvents.CHUNK_LOAD.register((level, chunk, generated) -> {
			if (generated) return;
			for (var pos : chunk.getBlockEntitiesPos()) {
				if (chunk.getBlockState(pos).is(Blocks.CHEST)
						&& chunk.getBlockEntity(pos) instanceof ChestBlockEntity chest && chest.hasAttached(CHEST)) {
					LEGACY_REWARDS.computeIfAbsent(level, ignored -> new HashSet<>()).add(pos.immutable());
				}
			}
		});
		ServerTickEvents.END_LEVEL_TICK.register(ShrineTrials::tick);
		ServerLifecycleEvents.SERVER_STOPPED.register(server -> {
			BOSSES.keySet().removeIf(level -> level.getServer() == server);
			MISSING.keySet().removeIf(level -> level.getServer() == server);
			LEGACY_REWARDS.keySet().removeIf(level -> level.getServer() == server);
		});
		UseBlockCallback.EVENT.register((player, level, hand, hit) -> {
			if (!(player instanceof ServerPlayer serverPlayer) || !canFight(serverPlayer) || hand != InteractionHand.MAIN_HAND) {
				return InteractionResult.PASS;
			}
			if (level.getBlockEntity(hit.getBlockPos()) instanceof ChestBlockEntity chest) {
				if (migrateReward(serverPlayer.level(), chest)) return ShrineVault.redeem(serverPlayer, hit.getBlockPos(), hand);
				return open(serverPlayer, chest);
			}
			return InteractionResult.PASS;
		});
		PlayerBlockBreakEvents.BEFORE.register((level, player, pos, state, blockEntity) -> {
			return player.isCreative() || !protectReward(blockEntity);
		});
	}

	public static boolean protectReward(BlockEntity blockEntity) {
		if (blockEntity instanceof ShrineVault.Vault) return true;
		var reward = blockEntity == null ? null : blockEntity.getAttached(CHEST);
		return reward != null && !reward.supplied();
	}

	/** Worldgen links absolute, transformed positions after placing the starter in its owning chunk. */
	public static void linkStarter(BlockEntity anchor, BlockPos arena, BlockPos reward) {
		if (!(anchor instanceof ShrineStarter.Anchor)) throw new IllegalArgumentException("Expected shrine starter");
		anchor.setAttached(LAYOUT, new Layout(arena.immutable(), reward.immutable()));
		anchor.setChanged();
	}

	/** Link a chest using the legacy reward format. */
	public static void linkReward(BlockEntity chest, BlockPos starter) {
		if (!(chest instanceof ChestBlockEntity)) throw new IllegalArgumentException("Expected shrine chest");
		if (chest.hasAttached(CHEST)) return;
		chest.setAttached(CHEST, new RewardChest(starter.immutable(), false));
		chest.setChanged();
	}

	public static boolean completed(ServerLevel level, BlockPos starter) {
		return ShrineTrialData.get(level).imprint(new Site(level, starter)).isPresent();
	}

	static void linkSite(ChunkAccess chunk, BlockPos site, BlockPos arena, BlockPos reward, @Nullable Identifier master) {
		var stored = chunk.getAttached(SITES);
		var layouts = new ArrayList<>(stored == null ? List.<SiteLayout>of() : stored);
		if (layouts.stream().anyMatch(layout -> layout.starter().equals(site))) return;
		layouts.add(new SiteLayout(site.immutable(), new Layout(arena.immutable(), reward.immutable()), Optional.ofNullable(master)));
		chunk.setAttached(SITES, List.copyOf(layouts));
		chunk.markUnsaved();
	}

	/** Installs a fixed encounter without placing a block at the site position. */
	public static void placeDemoSite(ServerLevel level, BlockPos site, BlockPos arena, BlockPos reward, Identifier master) {
		ShrineMasters.byId(master);
		ShrineVault.place(level, reward, master, false);
		linkSite(level.getChunk(site), site, arena, reward, master);
	}

	static void tickLegacy(ServerLevel level, ShrineStarter.Anchor anchor) {
		if (level.getGameTime() % 10 != 0) return;
		var layout = anchor.getAttached(LAYOUT);
		if (layout != null) awaken(level, new SiteLayout(anchor.getBlockPos(), layout, Optional.empty()));
	}

	private static void findNewSites(ServerLevel level) {
		var visited = new HashSet<Long>();
		for (var player : level.players()) {
			if (!canFight(player)) continue;
			var centre = player.chunkPosition();
			for (int x = centre.x() - 3; x <= centre.x() + 3; x++) {
				for (int z = centre.z() - 3; z <= centre.z() + 3; z++) {
					if (!visited.add(ChunkPos.pack(x, z))) continue;
					var chunk = level.getChunkSource().getChunkNow(x, z);
					var layouts = chunk == null ? null : chunk.getAttached(SITES);
					if (layouts != null) for (var layout : layouts) awaken(level, layout);
				}
			}
		}
	}

	private static void awaken(ServerLevel level, SiteLayout placement) {
		var layout = placement.layout();
		var site = new Site(level, placement.starter());
		if (level.players().stream().noneMatch(player -> canFight(player)
				&& player.distanceToSqr(Vec3.atBottomCenterOf(layout.arena())) <= APPROACH * APPROACH)) return;
		if (level.getDifficulty() == Difficulty.PEACEFUL || !level.isPositionEntityTicking(layout.arena())) return;
		var data = ShrineTrialData.get(level);
		if (data.imprint(site).isPresent()) return;
		var attempt = data.attempt(site);
		long now = level.getGameTime();
		var missing = MISSING.computeIfAbsent(level, key -> new HashMap<>());
		if (attempt.isPresent()) {
			if (level.getEntityInAnyDimension(attempt.get().boss()) != null || !arenaEntitiesLoaded(level, layout.arena())) {
				missing.remove(site.starter());
				return;
			}
			if (now - missing.computeIfAbsent(site.starter(), ignored -> now) < LOAD_GRACE_TICKS) return;
		}
		var master = siteMaster(level, site, placement);
		var spirit = createSpirit(level, new BossLink(site, layout.arena(), master), attempt.map(ShrineTrialData.Attempt::boss).orElse(null));
		if (spirit == null || !level.noCollision(spirit) || !level.addFreshEntity(spirit)) return;
		data.started(site, layout.reward(), spirit.getUUID(), now, master);
		migrateLoadedReward(level, layout.reward());
		missing.remove(site.starter());
	}

	private static Identifier siteMaster(ServerLevel level, Site site, SiteLayout placement) {
		var data = ShrineTrialData.get(level);
		return data.master(site).or(() -> placement.master()).orElseGet(() -> data.attempt(site).isPresent()
			? ShrineMasters.legacy(level, site.starter()).id()
			: ShrineMasters.select(level, site.starter(), placement.layout().arena()).id());
	}

	private static void migrateLoadedReward(ServerLevel level, BlockPos pos) {
		if (level.hasChunkAt(pos) && level.getBlockEntity(pos) instanceof ChestBlockEntity chest) migrateReward(level, chest);
	}

	private static boolean migrateReward(ServerLevel level, ChestBlockEntity chest) {
		var reward = chest.getAttached(CHEST);
		if (reward == null || !chest.isEmpty()) return false;
		var pos = chest.getBlockPos();
		var site = new Site(level, reward.starter());
		var data = ShrineTrialData.get(level);
		var oldImprint = data.imprintAt(site, pos);
		if (oldImprint.isPresent() && !reward.supplied()) return false;
		var master = data.master(site).or(() -> oldImprint);
		if (master.isEmpty()) {
			// A pre-profile boss may carry its master only on the entity until it loads.
			if (data.attempt(site).isPresent()) return false;
			var chunk = level.getChunk(site.starter());
			var layouts = chunk.getAttached(SITES);
			SiteLayout placement = layouts == null ? null : layouts.stream()
				.filter(layout -> layout.starter().equals(site.starter()) && layout.layout().reward().equals(pos))
				.findFirst().orElse(null);
			if (placement == null && chunk.getBlockEntity(site.starter()) instanceof ShrineStarter.Anchor anchor) {
				var layout = anchor.getAttached(LAYOUT);
				if (layout != null && layout.reward().equals(pos)) placement = new SiteLayout(site.starter(), layout, Optional.empty());
			}
			if (placement == null) return false;
			master = Optional.of(siteMaster(level, site, placement));
		}
		ShrineVault.place(level, pos, master.get(), reward.supplied());
		return level.getBlockState(pos).is(ShrineVault.BLOCK);
	}

	private static @Nullable DryWindSpirit createSpirit(ServerLevel level, BossLink link, @Nullable UUID uuid) {
		var spirit = DryWindSpirit.TYPE.create(level, EntitySpawnReason.EVENT);
		if (spirit == null) return null;
		spirit.setPersistenceRequired();
		spirit.configure(ShrineMasters.byId(link.master()), false);
		if (uuid != null) spirit.setUUID(uuid);
		spirit.snapTo(Vec3.atBottomCenterOf(link.arena()));
		spirit.setAttached(BOSS, link);
		return spirit;
	}

	private static boolean arenaEntitiesLoaded(ServerLevel level, BlockPos arena) {
		return arenaEntitiesLoaded(level, arena, 15, false);
	}

	static boolean arenaEntitiesLoaded(ServerLevel level, BossLink link) {
		return arenaEntitiesLoaded(level, link.arena(), arenaRadius(link), true);
	}

	private static boolean arenaEntitiesLoaded(ServerLevel level, BlockPos arena, int radius, boolean round) {
		int firstX = (arena.getX() - radius) >> 4;
		int firstZ = (arena.getZ() - radius) >> 4;
		int lastX = (arena.getX() + radius) >> 4;
		int lastZ = (arena.getZ() + radius) >> 4;
		double cx = arena.getX() + .5;
		double cz = arena.getZ() + .5;
		for (int x = firstX; x <= lastX; x++) {
			for (int z = firstZ; z <= lastZ; z++) {
				if (round) {
					double dx = cx - Math.clamp(cx, x * 16D, x * 16D + 16);
					double dz = cz - Math.clamp(cz, z * 16D, z * 16D + 16);
					if (dx * dx + dz * dz > radius * radius) continue;
				}
				if (!level.areEntitiesLoaded(ChunkPos.pack(x, z))) return false;
			}
		}
		return true;
	}

	private static boolean current(ServerLevel level, Mob boss, BossLink link) {
		return link.site().dimension().equals(level.dimension().identifier()) && ShrineTrialData.get(level)
			.attempt(link.site()).filter(attempt -> attempt.boss().equals(boss.getUUID())).isPresent();
	}

	private static void tick(ServerLevel level) {
		var legacy = LEGACY_REWARDS.remove(level);
		if (legacy != null) for (var pos : legacy) migrateLoadedReward(level, pos);
		if (level.getGameTime() % 10 == 0) findNewSites(level);
		var tracked = BOSSES.get(level);
		if (tracked == null || tracked.isEmpty()) return;
		long now = level.getGameTime();
		for (var entry : new ArrayList<>(tracked.entrySet())) tickBoss(level, entry.getKey(), entry.getValue(), now);
	}

	private static void tickBoss(ServerLevel level, Mob boss, Encounter encounter, long now) {
		var link = boss.getAttached(BOSS);
		if (link == null || !boss.isAlive()) return;
		if (!current(level, boss, link)) {
			boss.discard();
			return;
		}
		if (level.tickRateManager().isEntityFrozen(boss)) {
			if (boss instanceof DryWindSpirit spirit) spirit.pauseRelic(now);
			return;
		}
		if (!level.isPositionEntityTicking(boss.blockPosition()) || !level.isPositionEntityTicking(link.arena())) {
			if (boss instanceof DryWindSpirit spirit) spirit.pauseRelic(now);
			encounter.bar.removeAllPlayers();
			encounter.lastActive = now;
			return;
		}
		var data = ShrineTrialData.get(level);
		if (data.master(link.site()).isEmpty()) {
			if (boss instanceof DryWindSpirit spirit) {
				spirit.adopt(ShrineMasters.byId(link.master()), now);
			} else {
				var replacement = createSpirit(level, link, boss.getUUID());
				if (replacement == null) return;
				replacement.snapTo(boss.position());
				if (!inArena(replacement, link) || !level.noBlockCollision(replacement, replacement.getBoundingBox())) {
					replacement.snapTo(Vec3.atBottomCenterOf(link.arena()));
				}
				if (!level.noBlockCollision(replacement, replacement.getBoundingBox())) return;
				replacement.resumeMigratedFight(boss.getHealth() / boss.getMaxHealth(), now);
				boss.discard();
				if (!level.addFreshEntity(replacement)) return;
			}
			data.bindMaster(link.site(), link.master());
			data.reward(link.site()).ifPresent(pos -> migrateLoadedReward(level, pos));
			if (!(boss instanceof DryWindSpirit)) return;
		}
		if (!(boss instanceof DryWindSpirit spirit)) return;
		var players = level.getDifficulty() == Difficulty.PEACEFUL ? List.<ServerPlayer>of() : participants(level, link);
		if (players.isEmpty()) {
			encounter.bar.removeAllPlayers();
			spirit.suspend(now);
			if (spirit.engaged() && now - encounter.lastActive >= RESET_TICKS) spirit.reset(link.arena(), now);
			if (!spirit.engaged() && now % 10 == 0) {
				level.players().stream().filter(player -> canFight(player) && spirit.distanceToSqr(player) <= APPROACH * APPROACH
					&& spirit.hasLineOfSight(player)).min(java.util.Comparator.comparingDouble(spirit::distanceToSqr)).ifPresent(spirit::watch);
			}
			return;
		}
		encounter.lastActive = now;
		if (!inArena(spirit, link)) spirit.returnHome(link.arena(), now);
		var target = players.stream().filter(spirit::hasLineOfSight)
			.min(java.util.Comparator.comparingDouble(spirit::distanceToSqr)).orElse(null);
		if (!spirit.engaged()) {
			if (target == null) return;
			spirit.emerge(now, target);
			for (var participant : players) cue(participant, STARTED);
		}
		encounter.show(spirit, players);
		if (target == null) target = players.getFirst();
		spirit.fight(level, target, players, now);
	}

	private static boolean canFight(ServerPlayer player) {
		return player.isAlive() && !player.isSpectator() && !player.isCreative();
	}

	static boolean inArena(LivingEntity entity, BossLink link) {
		return inArena(entity.position(), link);
	}

	static boolean inArena(Vec3 position, BossLink link) {
		var arena = link.arena();
		int offset = horizontalSiteOffset(link);
		int radius = arenaRadius(link);
		int height = offset == 4 || offset == 0 ? 4 : 3;
		double x = position.x - (arena.getX() + 0.5);
		double z = position.z - (arena.getZ() + 0.5);
		return x * x + z * z <= radius * radius && Math.abs(position.y - arena.getY()) <= height;
	}

	static int arenaRadius(BossLink link) {
		return horizontalSiteOffset(link) == 4 ? 12 : 10;
	}

	private static int horizontalSiteOffset(BossLink link) {
		var delta = link.arena().subtract(link.site().starter());
		return Math.abs(delta.getX()) + Math.abs(delta.getZ());
	}

	static List<ServerPlayer> participants(ServerLevel level, BossLink link) {
		return level.getPlayers(player -> canFight(player) && inArena(player, link));
	}

	private static boolean allowDamage(LivingEntity target, DamageSource source, float amount) {
		if (target instanceof Mob boss && boss.level() instanceof ServerLevel level) {
			var link = boss.getAttached(BOSS);
			if (link != null) {
				var credited = creditedPlayer(boss, source, link);
				if (!current(level, boss, link) || credited == null) return false;
				return !(boss instanceof DryWindSpirit spirit) || !spirit.guards(credited);
			}
		}
		if (source.getEntity() instanceof Mob boss && boss.level() instanceof ServerLevel level) {
			var link = boss.getAttached(BOSS);
			if (link != null) {
				return current(level, boss, link) && target instanceof ServerPlayer player && canFight(player)
					&& inArena(player, link);
			}
		}
		return true;
	}

	private static @Nullable ServerPlayer creditedPlayer(Mob boss, DamageSource source, BossLink link) {
		var sourceEntity = source.getEntity();
		var credited = sourceEntity instanceof OwnableEntity pet ? pet.getOwner()
			: sourceEntity instanceof ServerPlayer ? sourceEntity : boss.getLastHurtByPlayer();
		return credited instanceof ServerPlayer player && canFight(player) && player.level() == boss.level()
			&& inArena(player, link) ? player : null;
	}

	private static void onDeath(LivingEntity entity, DamageSource source) {
		if (!(entity instanceof Mob boss) || !(boss.level() instanceof ServerLevel level)) return;
		var link = boss.getAttached(BOSS);
		if (link == null || !current(level, boss, link)) return;
		var encounter = BOSSES.getOrDefault(level, Map.of()).get(boss);
		if (encounter != null) encounter.bar.removeAllPlayers();
		if (boss instanceof DryWindSpirit spirit) spirit.suspend(level.getGameTime());
		var winner = creditedPlayer(boss, source, link);
		var master = winner == null ? null : link.master();
		var data = ShrineTrialData.get(level);
		// An entity can die in its first loaded tick, before the legacy encounter tick binds its master.
		data.bindMaster(link.site(), link.master());
		if (data.resolves(link.site(), boss.getUUID(), master, winner != null) && winner != null) {
			winner.getInventory().placeItemBackInInventory(MasterKey.create(link.master()), Prediction.SERVER_ONLY);
			for (var player : participants(level, link)) cue(player, KEY);
		}
	}

	static InteractionResult open(ServerPlayer player, ChestBlockEntity chest) {
		var reward = chest.getAttached(CHEST);
		if (reward == null || reward.supplied()) return InteractionResult.PASS;
		var level = player.level();
		var imprint = ShrineTrialData.get(level).imprintAt(new Site(level, reward.starter()), chest.getBlockPos());
		if (imprint.isEmpty()) return InteractionResult.PASS;
		for (int slot = 0; slot < chest.getContainerSize(); slot++) {
			if (chest.getItem(slot).isEmpty()) {
				// The receipt and item persist in the same chest NBT. Neither repeated opens nor a restart can refill it.
				chest.setItem(slot, MasterImprint.create(imprint.get()));
				chest.setAttached(CHEST, new RewardChest(reward.starter(), true));
				chest.setChanged();
				rewardCue(player);
				break;
			}
		}
		return InteractionResult.PASS;
	}

	static void rewardCue(ServerPlayer player) {
		cue(player, REWARD);
	}

	static void waitCue(ServerPlayer player) {
		cue(player, WAIT);
	}

	private static void cue(ServerPlayer player, Identifier icon) {
		SignService.set(player, icon, 75, 75, Sign.NO_NUMBER);
	}
}
