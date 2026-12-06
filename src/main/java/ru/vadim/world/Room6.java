package ru.vadim.world;

import com.mojang.serialization.Codec;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerEntityEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.event.player.AttackEntityCallback;
import net.fabricmc.fabric.api.event.player.UseEntityCallback;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.ChatFormatting;
import net.minecraft.core.particles.DustParticleOptions;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ClientboundSoundPacket;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.saveddata.SavedDataType;
import ru.vadim.VadimNaTrone;
import ru.vadim.entity.CrowdMemberEntity;
import ru.vadim.entity.VadimBossEntity;
import ru.vadim.item.ModItems;
import ru.vadim.net.HubPayloads;
import ru.vadim.sound.ModSounds;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Комната 6: Андеграунд-клуб «ТРОН» — финальный босс-файт с Вадимом и развязка с Ножом, Прессом и Титрами.
 *
 * Фазы:
 * - IDLE (0): игроки зашли в зал, Вадим на сцене, толпа качается.
 * - INTRO (1): место под гибридный Remotion-мультик (Этап 9г).
 * - BATTLE (2): рэп-баттл 3 vs 1 (единый 100 BPM — полный Vosk-движок на Этапе 9в).
 * - BETRAYAL (3): Вадим повержен! Загорается дверь «ВЫЙДЕТ ТОЛЬКО ОДИН». Скрытый нож из Комнаты 4
 *                 активируется (убийство в 1 клик → у убитого экран «ВАС ПРЕДАЛИ» + спектатор).
 *                 Когда остаётся 1 живой игрок — дверь открывается!
 * - PRESS (4): предатель зашёл в комнату-«заглушку» → бронезаслонка падает → стальные стены сжимаются
 *              7.5 сек (тряска, скрежет, искры, физическое зажатие; друзья-призраки наблюдают!) → смерть.
 * - MORAL (5): 5.75 сек чёрный экран «НЕЛЬЗЯ ПРЕДАВАТЬ ДРУЗЕЙ».
 * - CREDITS (6): атмосферные титры с итогами катки и возвратом в Бар «Трон».
 */
public final class Room6 {
	public static final int PHASE_IDLE = 0;
	public static final int PHASE_INTRO = 1;
	public static final int PHASE_BATTLE = 2;
	public static final int PHASE_BETRAYAL = 3;
	public static final int PHASE_PRESS = 4;
	public static final int PHASE_MORAL = 5;
	public static final int PHASE_CREDITS = 6;

	public static final int PRESS_DURATION = 150;    // 7.5 сек сжатия стен
	public static final int MORAL_DURATION = 120;    // 6.0 сек «НЕЛЬЗЯ ПРЕДАВАТЬ ДРУЗЕЙ»
	public static final int CREDITS_DURATION = 1160; // 58 сек: 35мм киноплёнка (~51.8с скролл + ~6.2с финальный кадр)
	public static final int BETRAYED_LEN = 90;       // 4.5 сек экран «ВАС ПРЕДАЛИ» (стиль ножа Комнаты 4)

	static final String TAG = "vadim_r6";
	private static final String DOOR_BTN = "vadim_r6_door";
	private static final String MIC_BTN_PREFIX = "vadim_r6_mic_";

	private static final List<Entity> live = new ArrayList<>();
	private static Room6Arena.Spawned spawned;
	private static ServerLevel forcedLevel = null;

	private static int phase = PHASE_IDLE;
	private static int phaseTick = 0;
	private static boolean finalDoorOpen = false;
	private static UUID traitorId = null;
	private static String traitorName = "";
	private static final List<String> victims = new ArrayList<>();
	private static final Set<String> participants = new HashSet<>();
	private static final Map<UUID, Integer> betrayedTimers = new HashMap<>();
	private static final Map<UUID, String> pendingBanner = new HashMap<>();
	private static final Map<UUID, Long> lastInteract = new HashMap<>();
	/** Кто из игроков нажал ПКМ на какой из 3 микрофонных стендов (stand 0..2 -> player UUID). */
	private static final Map<Integer, UUID> readyMics = new HashMap<>();
	private static int readyLaunchTicks = 0;

	private Room6() {}

	public static boolean inRoom6(double x, double z) {
		return x >= Room6Arena.X0 - 2.0 && x <= Room6Arena.PRESS_X1 + 2.0
				&& z >= Room6Arena.Z0 - 2.0 && z <= Room6Arena.Z1 + 5.0;
	}

	public static boolean inPress(double x, double z) {
		return x >= Room6Arena.PRESS_X0 - 0.2 && x <= Room6Arena.PRESS_X1 + 1.2
				&& z >= Room6Arena.PRESS_Z0 - 0.5 && z <= Room6Arena.PRESS_Z1 + 1.5;
	}

	public static boolean in(Entity e) {
		return e.level().dimension() == Places.ROOMS && inRoom6(e.getX(), e.getZ());
	}

	public static int phase() { return phase; }

	public static boolean entered(MinecraftServer server) {
		ServerLevel l = Places.rooms(server);
		return l != null && state(server).entered;
	}

	private static R6State state(MinecraftServer server) {
		return Places.rooms(server).getDataStorage().computeIfAbsent(R6State.TYPE);
	}

	public static List<ServerPlayer> playersInRoom6(ServerLevel l) {
		List<ServerPlayer> out = new ArrayList<>();
		for (ServerPlayer p : l.getServer().getPlayerList().getPlayers()) {
			if (in(p)) out.add(p);
		}
		return out;
	}

	public static List<ServerPlayer> alivePlayers(ServerLevel l) {
		List<ServerPlayer> out = new ArrayList<>();
		for (ServerPlayer p : playersInRoom6(l)) {
			if (!p.isSpectator() && p.isAlive()) out.add(p);
		}
		return out;
	}

	// ======================================================================= настройка и вход

	/** Держим все чанки Комнаты 6 (cx 37..40, cz -2..1) принудительно загруженными, чтобы дисплеи/микрофоны НИКОГДА не выгружались! */
	private static void ensureChunksForced(ServerLevel l) {
		if (forcedLevel == l) return;
		for (int cx = 37; cx <= 40; cx++) {
			for (int cz = -2; cz <= 1; cz++) {
				l.setChunkForced(cx, cz, true);
			}
		}
		forcedLevel = l;
	}

	/** Проверяет, что все 16 форсированных чанков Комнаты 6 уже завершили загрузку сущностей с диска (иначе ждём следующий тик!). */
	private static boolean chunksEntitiesLoaded(ServerLevel l) {
		for (int cx = 37; cx <= 40; cx++) {
			for (int cz = -2; cz <= 1; cz++) {
				if (!l.areEntitiesLoaded(ChunkPos.asLong(cx, cz))) return false;
			}
		}
		return true;
	}

	/** Проверяет, что живы Вадим, статус сцены и все 3 подписи микрофонов (стойки — постоянные твёрдые блоки!). */
	private static boolean isSpawnedHealthy() {
		if (spawned == null || spawned.vadim == null || spawned.vadim.isRemoved()) return false;
		if (spawned.stageStatus == null || spawned.stageStatus.isRemoved()) return false;
		for (int i = 0; i < 3; i++) {
			if (spawned.micLabels[i] == null || spawned.micLabels[i].isRemoved()) return false;
		}
		return true;
	}

	/** Прямой ПКМ по твёрдому блоку ModBlocks.MIC_STAND (слоты 0..2 = микрофоны игроков, 3 = микрофон Вадима). */
	public static void onMicStandBlockUse(ServerLevel sl, ServerPlayer sp, int micIdx) {
		if (!in(sp)) return;
		if (sp.isSpectator()) {
			sp.displayClientMessage(Component.literal("Ты в режиме наблюдателя! Введи /reset чтобы пройти комнату заново.")
					.withStyle(ChatFormatting.YELLOW), true);
			return;
		}
		long now = sl.getServer().getTickCount();
		Long prev = lastInteract.get(sp.getUUID());
		if (prev != null && now >= prev && now - prev < 8) return;
		lastInteract.put(sp.getUUID(), now);
		VadimNaTrone.LOG.info("[room6] ПКМ по микрофону: player={}, slot={}, phase={}, ready={}",
				sp.getName().getString(), micIdx, phase, readyMics.size());
		if (micIdx >= 3) {
			sp.displayClientMessage(Component.literal("Это микрофон МС Вадима! Встань к одному из 3 микрофонов в ринге.")
					.withStyle(ChatFormatting.GOLD), true);
			return;
		}
		if (phase == PHASE_IDLE) {
			handleMicStandClick(sl, sp, micIdx);
		} else if (phase == PHASE_BATTLE) {
			sp.displayClientMessage(Component.literal("Баттл уже идёт! Говори целевые рифмы на 4-ю долю!")
					.withStyle(ChatFormatting.AQUA), true);
		} else {
			sp.displayClientMessage(Component.literal("Вадим уже повержен! Смотри на дверь «ВЫЙДЕТ ТОЛЬКО ОДИН» (или /reset для рестарта).")
					.withStyle(ChatFormatting.RED), true);
		}
	}

	public static void setup(ServerLevel l) {
		ensureChunksForced(l);
		clearEntities(l);
		readyMics.clear();
		readyLaunchTicks = 0;
		Room6Arena.ensureMicStands(l);
		Room6Lights.ensureSpotlights(l);
		spawned = Room6Arena.spawnAllEntities(l, live, TAG, DOOR_BTN, MIC_BTN_PREFIX);
		applyStageVisuals(l);
		updateMicLabels(l);
		VadimNaTrone.LOG.info("[room6] Сущности заспавнены: всего={}, микрофоны=3, кнопки=3, таблички=3, Вадим={}, толпа={}",
				live.size(), spawned.vadim != null ? 1 : 0, spawned.crowd.size());
	}

	private static void clearEntities(ServerLevel l) {
		for (Entity e : live) if (e != null && !e.isRemoved()) e.discard();
		live.clear();
		spawned = null;
		List<Entity> stale = new ArrayList<>();
		for (Entity e : l.getAllEntities()) if (e.getTags().contains(TAG)) stale.add(e);
		stale.forEach(Entity::discard);
	}

	public static void enter(ServerLevel l, ServerPlayer p) {
		Rooms.ensure(l);
		ensureChunksForced(l);
		Room4Final.deduplicateKnife(p);
		Room5Mine.stripMinePick(p);
		if (!p.isCreative()) p.setGameMode(GameType.ADVENTURE);
		// Сначала телепортируем игрока (чтобы чанки сразу загрузились), потом спавним сущности!
		p.teleportTo(l, Room6Arena.SPAWN.x, Room6Arena.SPAWN.y, Room6Arena.SPAWN.z, Set.of(), 180f, 0f, true);
		p.fallDistance = 0;
		p.setHealth(p.getMaxHealth());
		p.getFoodData().setFoodLevel(20);
		p.getFoodData().setSaturation(5f);
		participants.add(p.getName().getString());
		R6State st = state(l.getServer());
		if (!st.entered) {
			st.entered = true;
			st.setDirty();
		}
		if (!isSpawnedHealthy() && chunksEntitiesLoaded(l)) {
			setup(l);
		}
		if (ServerPlayNetworking.canSend(p, HubPayloads.ZavodHint.TYPE)) {
			ServerPlayNetworking.send(p, new HubPayloads.ZavodHint(0, 0f));
		}
		pendingBanner.put(p.getUUID(), "КЛУБ «ТРОН» · ВСТАВАЙТЕ К МИКРОФОНАМ ([K] — ТЕСТ МИКРОФОНА)");
		syncPlayer(l, p);
	}

	public static void enterAllFromRoom5(ServerLevel l) {
		for (ServerPlayer p : Room5.playersInRoom5(l)) {
			enter(l, p);
		}
	}

	// ======================================================================= управление фазами и финалом

	public static void startBattlePreview(ServerLevel l) {
		readyMics.clear();
		readyLaunchTicks = 0;
		Room6Battle.startMatch(l, alivePlayers(l));
	}

	static void setBattlePhase(ServerLevel l) {
		phase = PHASE_BATTLE;
		phaseTick = 0;
		readyLaunchTicks = 0;
		applyStageVisuals(l);
		updateMicLabels(l);
		syncAll(l);
	}

	static void returnToIdleAfterDefeat(ServerLevel l) {
		phase = PHASE_IDLE;
		phaseTick = 0;
		readyMics.clear();
		readyLaunchTicks = 0;
		applyStageVisuals(l);
		updateMicLabels(l);
		notifyAll(l, "Баттл сброшен — вставайте к микрофонам и жмите ПКМ для реванша!");
		syncAll(l);
	}

	static void setBossAndCrowd(int bossPose, int crowdMood) {
		if (spawned == null) return;
		if (spawned.vadim != null && !spawned.vadim.isRemoved()) spawned.vadim.setBossPose(bossPose);
		for (CrowdMemberEntity cm : spawned.crowd) {
			if (cm != null && !cm.isRemoved()) cm.setMood(crowdMood);
		}
	}

	static void soundAllPublic(ServerLevel l, SoundEvent ev, float pitch) {
		soundAll(l, ev, pitch);
	}

	/** Вадим повержен! Активируем дверь «ВЫЙДЕТ ТОЛЬКО ОДИН» и скрытый нож из Комнаты 4. */
	public static void triggerVictoryAndBetrayal(ServerLevel l) {
		Room6Battle.stop(l);
		phase = PHASE_BETRAYAL;
		phaseTick = 0;
		finalDoorOpen = false;
		traitorId = null;
		traitorName = "";
		victims.clear();
		betrayedTimers.clear();
		Room6Arena.setPressBackSeal(l, false);
		Room6Arena.resetPressBlocks(l);
		if (spawned != null) Room6Arena.updatePressWalls(l, spawned.pressWallNorth, spawned.pressWallSouth, 0f);

		// Убеждаемся, что хотя бы у одного живого игрока в зале есть секретный нож из Комнаты 4!
		List<ServerPlayer> alive = alivePlayers(l);
		ServerPlayer holder = null;
		for (ServerPlayer p : alive) {
			Room4Final.deduplicateKnife(p);
			if (hasKnife(p)) {
				holder = p;
				break;
			}
		}
		if (holder == null && !alive.isEmpty()) {
			holder = alive.get(l.getRandom().nextInt(alive.size()));
			Room4Final.giveKnifeItem(holder);
		}

		// Если живых <= 1 (например, соло-тест) — дверь сразу открыта; если > 1 — ждёт предательства!
		updateFinalDoor(l);
		applyStageVisuals(l);

		soundAll(l, ModSounds.ROOM4_LIGHTS_OUT, 0.9f);
		soundAll(l, SoundEvents.WITHER_DEATH, 0.65f);
		l.sendParticles(ParticleTypes.EXPLOSION_EMITTER, Room6Arena.VADIM_POS.x, Room6Arena.VADIM_POS.y + 1.0, Room6Arena.VADIM_POS.z, 2, 0.5, 0.5, 0.5, 0.05);
		notifyAll(l, "ВАДИМ ПОВЕРЖЕН! СМОТРИ НА ДВЕРЬ: «ВЫЙДЕТ ТОЛЬКО ОДИН»...");
		if (holder != null && alive.size() > 1) {
			holder.displayClientMessage(Component.literal("Нож активирован. Один клик ЛКМ по другу — и дверь твоя.")
					.withStyle(ChatFormatting.DARK_RED, ChatFormatting.BOLD), true);
		}
		syncAll(l);
	}

	/** Тест-команда: выдать конкретному игроку нож и сразу запустить фазу предательства. */
	public static void debugKnife(ServerLevel l, ServerPlayer p) {
		if (!in(p)) enter(l, p);
		Room4Final.giveKnifeItem(p);
		triggerVictoryAndBetrayal(l);
	}

	/** Тест-команда: сразу перенести игрока в Комнату-Пресс и запустить сжимающиеся стены! */
	public static void debugPress(ServerLevel l, ServerPlayer p) {
		if (!in(p)) enter(l, p);
		if (!p.isCreative()) p.setGameMode(GameType.ADVENTURE);
		p.teleportTo(l, Room6Arena.PRESS_CENTER.x, Room6Arena.PRESS_CENTER.y, Room6Arena.PRESS_CENTER.z, Set.of(), -90f, 0f, true);
		startPress(l, p);
	}

	/** Тест-команда: показать игроку экран «ВАС ПРЕДАЛИ» (удобно проверять в одиночку). */
	public static void debugBetrayed(ServerLevel l, ServerPlayer p) {
		if (!in(p)) enter(l, p);
		traitorName = "Предатель";
		betrayedTimers.put(p.getUUID(), BETRAYED_LEN);
		soundOne(p, SoundEvents.PLAYER_ATTACK_CRIT, 0.7f);
		soundOne(p, SoundEvents.WITHER_HURT, 0.65f);
		syncPlayer(l, p);
	}

	/** Тест-команда: сразу запустить атмосферные титры! */
	public static void debugCredits(ServerLevel l, ServerPlayer p) {
		if (!in(p)) enter(l, p);
		if (traitorName.isEmpty()) traitorName = p.getName().getString();
		phase = PHASE_CREDITS;
		phaseTick = 0;
		syncAll(l);
	}

	public static void resetAll(ServerLevel l) {
		resetAll(l, null);
	}

	/** Полный сброс Комнаты 6 (по /reset, /vadim room6 reset и /vadim room6 rebuild): снова кликабельные микрофоны и чистый старт! */
	public static void resetAll(ServerLevel l, ServerPlayer initiator) {
		if (l == null) return;
		ensureChunksForced(l);
		Room6Battle.stop(l);
		phase = PHASE_IDLE;
		phaseTick = 0;
		finalDoorOpen = false;
		traitorId = null;
		traitorName = "";
		victims.clear();
		participants.clear();
		betrayedTimers.clear();
		pendingBanner.clear();
		lastInteract.clear();
		readyMics.clear();
		readyLaunchTicks = 0;
		Room6Arena.ensureMicStands(l);
		Room6Arena.setFinalDoorOpen(l, false);
		Room6Arena.setPressBackSeal(l, false);
		Room6Arena.resetPressBlocks(l);
		setup(l);

		List<ServerPlayer> targets = new ArrayList<>(playersInRoom6(l));
		if (initiator != null && targets.stream().noneMatch(p -> p.getUUID().equals(initiator.getUUID()))) {
			targets.add(initiator);
		}
		for (ServerPlayer p : targets) {
			Room5Mine.stripMinePick(p);
			Room4Final.deduplicateKnife(p);
			if (!p.isCreative()) p.setGameMode(GameType.ADVENTURE);
			p.teleportTo(l, Room6Arena.SPAWN.x, Room6Arena.SPAWN.y, Room6Arena.SPAWN.z, Set.of(), 180f, 0f, true);
			p.fallDistance = 0;
			p.setHealth(p.getMaxHealth());
			p.getFoodData().setFoodLevel(20);
			p.getFoodData().setSaturation(5f);
			participants.add(p.getName().getString());
			pendingBanner.put(p.getUUID(), "КЛУБ «ТРОН» СБРОШЕН · ЖМИТЕ ПКМ ПО МИКРОФОНАМ!");
		}
		updateMicLabels(l);
		syncAll(l);
		Room6Battle.syncAll(l);
	}

	private static void resetAfterCredits(ServerLevel l) {
		Room6Battle.stop(l);
		phase = PHASE_IDLE;
		phaseTick = 0;
		finalDoorOpen = false;
		traitorId = null;
		traitorName = "";
		victims.clear();
		betrayedTimers.clear();
		pendingBanner.clear();
		lastInteract.clear();
		readyMics.clear();
		readyLaunchTicks = 0;
		if (l != null) {
			Room6Arena.setFinalDoorOpen(l, false);
			Room6Arena.setPressBackSeal(l, false);
			Room6Arena.resetPressBlocks(l);
			applyStageVisuals(l);
			updateMicLabels(l);
		}
	}

	private static void startPress(ServerLevel l, ServerPlayer traitor) {
		phase = PHASE_PRESS;
		phaseTick = 0;
		traitorId = traitor.getUUID();
		traitorName = traitor.getName().getString();
		Room6Arena.resetPressBlocks(l);
		Room6Arena.setPressBackSeal(l, true);
		if (spawned != null) Room6Arena.updatePressWalls(l, spawned.pressWallNorth, spawned.pressWallSouth, 0f);
		soundAll(l, ModSounds.ZAVOD_HATCH_SLAM, 0.82f);
		soundAll(l, SoundEvents.ANVIL_LAND, 0.55f);
		notifyAll(l, "ДВЕРЬ ЗАХЛОПНУЛАСЬ! СТЕНЫ ДВИЖУТСЯ!");
		// Друзей-спектаторов мягко переносим поближе к Прессу, чтобы всё видели в упор!
		for (ServerPlayer sp : playersInRoom6(l)) {
			if (sp.isSpectator() && !inPress(sp.getX(), sp.getZ())) {
				sp.teleportTo(l, Room6Arena.PRESS_X0 + 1.5, Room6Arena.FLOOR + 3.2, Room6Arena.DOOR_Z + 0.5, Set.of(), -90f, 22f, true);
			}
		}
		syncAll(l);
	}

	private static void updateFinalDoor(ServerLevel l) {
		int alive = alivePlayers(l).size();
		boolean shouldOpen = (phase == PHASE_BETRAYAL && alive <= 1);
		if (shouldOpen != finalDoorOpen) {
			finalDoorOpen = shouldOpen;
			Room6Arena.setFinalDoorOpen(l, finalDoorOpen);
			if (finalDoorOpen) {
				soundAll(l, ModSounds.ZAVOD_HATCH_MOVE, 0.9f);
				soundAll(l, SoundEvents.IRON_DOOR_OPEN, 0.65f);
				soundAll(l, SoundEvents.ANVIL_USE, 0.85f);
				notifyAll(l, "ОСТАЛСЯ ОДИН! ДВЕРЬ «ВЫЙДЕТ ТОЛЬКО ОДИН» ОТКРЫТА!");
			}
		}
		if (spawned != null && spawned.doorStatus != null && !spawned.doorStatus.isRemoved()) {
			if (phase < PHASE_BETRAYAL) {
				spawned.doorStatus.setText(Component.literal("ЗАБЛОКИРОВАНО\n").withStyle(ChatFormatting.RED, ChatFormatting.BOLD)
						.append(Component.literal("Сначала победи Вадима").withStyle(ChatFormatting.GRAY)));
			} else if (!finalDoorOpen) {
				spawned.doorStatus.setText(Component.literal("ВЫЙДЕТ ТОЛЬКО ОДИН\n").withStyle(ChatFormatting.RED, ChatFormatting.BOLD)
						.append(Component.literal("В зале живых: " + alive + " / 1").withStyle(ChatFormatting.YELLOW)));
			} else {
				spawned.doorStatus.setText(Component.literal("ДВЕРЬ ОТКРЫТА!\n").withStyle(ChatFormatting.GREEN, ChatFormatting.BOLD)
						.append(Component.literal("Заходи внутрь...").withStyle(ChatFormatting.WHITE)));
			}
		}
	}

	private static void applyStageVisuals(ServerLevel l) {
		if (spawned == null) return;
		if (spawned.vadim != null && !spawned.vadim.isRemoved()) {
			int pose = switch (phase) {
				case PHASE_BATTLE -> VadimBossEntity.POSE_RAP;
				case PHASE_BETRAYAL, PHASE_PRESS, PHASE_MORAL, PHASE_CREDITS -> VadimBossEntity.POSE_DEFEATED;
				default -> VadimBossEntity.POSE_IDLE;
			};
			spawned.vadim.setBossPose(pose);
		}
		int mood = switch (phase) {
			case PHASE_BATTLE -> CrowdMemberEntity.MOOD_HYPE;
			case PHASE_BETRAYAL, PHASE_PRESS, PHASE_MORAL, PHASE_CREDITS -> CrowdMemberEntity.MOOD_STILL;
			default -> CrowdMemberEntity.MOOD_GROOVE;
		};
		for (CrowdMemberEntity cm : spawned.crowd) {
			if (cm != null && !cm.isRemoved()) cm.setMood(mood);
		}
		if (spawned.stageStatus != null && !spawned.stageStatus.isRemoved()) {
			int needed = Math.max(1, Math.min(3, alivePlayers(l).size()));
			if (phase == PHASE_IDLE) {
				spawned.stageStatus.setBackgroundColor(0xAA12080E);
				if (readyLaunchTicks > 0) {
					spawned.stageStatus.setText(Component.literal("ВСЕ У МИКРОФОНОВ!\n").withStyle(ChatFormatting.GREEN, ChatFormatting.BOLD)
							.append(Component.literal("Запускаем баттл против Вадима...").withStyle(ChatFormatting.YELLOW)));
				} else {
					spawned.stageStatus.setText(Component.literal("КЛУБ «ТРОН» · РЭП-БАТТЛ (" + readyMics.size() + "/" + needed + ")\n").withStyle(ChatFormatting.GOLD, ChatFormatting.BOLD)
							.append(Component.literal("ПКМ по микрофону — играть · [K] — настройка микрофона").withStyle(ChatFormatting.AQUA)));
				}
			} else if (phase == PHASE_BATTLE) {
				// Во время баттла убираем висящие голограммы, чтобы не перекрывать Вадима и сцену (всё есть в ShowHud!)
				spawned.stageStatus.setBackgroundColor(0);
				spawned.stageStatus.setText(Component.literal(""));
			} else {
				spawned.stageStatus.setBackgroundColor(0xAA12080E);
				spawned.stageStatus.setText(Component.literal("ВАДИМ ПОВЕРЖЕН\n").withStyle(ChatFormatting.DARK_RED, ChatFormatting.BOLD)
						.append(Component.literal("Дверь справа от сцены → «ВЫЙДЕТ ТОЛЬКО ОДИН»").withStyle(ChatFormatting.RED)));
			}
		}
	}

	/** Обновляет голограммы над всеми 3 микрофонными стендами (свободен / ✓ ГОТОВ / активный MC). */
	private static void updateMicLabels(ServerLevel l) {
		if (spawned == null) return;
		int needed = Math.max(1, Math.min(3, alivePlayers(l).size()));
		for (int i = 0; i < spawned.micLabels.length; i++) {
			var lbl = spawned.micLabels[i];
			if (lbl == null || lbl.isRemoved()) continue;
			if (phase == PHASE_IDLE) {
				lbl.setBackgroundColor(0xAA12080E);
				UUID who = readyMics.get(i);
				ServerPlayer sp = who != null ? l.getServer().getPlayerList().getPlayer(who) : null;
				if (sp != null) {
					lbl.setText(Component.literal("✓ ГОТОВ: " + sp.getName().getString() + "\n").withStyle(ChatFormatting.GREEN, ChatFormatting.BOLD)
							.append(Component.literal("Готово: " + readyMics.size() + " / " + needed + " (ПКМ — выйти)").withStyle(ChatFormatting.YELLOW)));
				} else {
					lbl.setText(Component.literal("МИКРОФОН #" + (i + 1) + "\n").withStyle(ChatFormatting.GOLD, ChatFormatting.BOLD)
							.append(Component.literal("[ПКМ по стойке] Играть").withStyle(ChatFormatting.AQUA)));
				}
			} else {
				// Во время баттла и финала прячем висящие таблички над стойками, чтобы сцена и Вадим были идеально видны!
				lbl.setBackgroundColor(0);
				lbl.setText(Component.literal(""));
			}
		}
		if (spawned.stageStatus != null && !spawned.stageStatus.isRemoved() && phase == PHASE_IDLE) {
			spawned.stageStatus.setBackgroundColor(0xAA12080E);
			if (readyLaunchTicks > 0) {
				spawned.stageStatus.setText(Component.literal("ВСЕ У МИКРОФОНОВ!\n").withStyle(ChatFormatting.GREEN, ChatFormatting.BOLD)
						.append(Component.literal("Запускаем баттл против Вадима...").withStyle(ChatFormatting.YELLOW)));
			} else {
				spawned.stageStatus.setText(Component.literal("КЛУБ «ТРОН» · РЭП-БАТТЛ (" + readyMics.size() + "/" + needed + ")\n").withStyle(ChatFormatting.GOLD, ChatFormatting.BOLD)
						.append(Component.literal("ПКМ по микрофону — играть · [K] — настройка микрофона").withStyle(ChatFormatting.AQUA)));
			}
		}
	}

	public static boolean hasKnife(ServerPlayer p) {
		var inv = p.getInventory();
		for (int i = 0; i < inv.getContainerSize(); i++) {
			if (inv.getItem(i).is(ModItems.KNIFE)) return true;
		}
		return false;
	}

	private static boolean holdingKnife(ServerPlayer p) {
		return p.getMainHandItem().is(ModItems.KNIFE) || p.getOffhandItem().is(ModItems.KNIFE);
	}

	// ======================================================================= регистрация событий

	public static void register() {
		ServerLifecycleEvents.SERVER_STARTED.register(server -> {
			forcedLevel = null;
			live.clear();
			spawned = null;
			phase = PHASE_IDLE;
			phaseTick = 0;
			finalDoorOpen = false;
			traitorId = null;
			traitorName = "";
			victims.clear();
			participants.clear();
			betrayedTimers.clear();
			pendingBanner.clear();
			lastInteract.clear();
			readyMics.clear();
			readyLaunchTicks = 0;
			Room6Battle.resetState();
		});
		ServerTickEvents.END_SERVER_TICK.register(Room6::tick);
		ServerEntityEvents.ENTITY_LOAD.register((e, level) -> {
			if (level.dimension() != Places.ROOMS) return;
			if (e.getTags().contains(TAG) && !live.contains(e)) e.discard();
		});

		// Клиент → сервер: возврат в Бар «Трон» из атмосферных титров
		ServerPlayNetworking.registerGlobalReceiver(HubPayloads.Room6Act.TYPE, (payload, ctx) -> {
			ctx.server().execute(() -> {
				ServerPlayer p = ctx.player();
				if (payload.action() == 1 && in(p) && phase == PHASE_CREDITS) {
					ServerLevel rooms = Places.rooms(ctx.server());
					Hub.sendToHub(p);
					// Если все игроки уже вышли из титров — сразу сбрасываем фазу в IDLE, чтобы не залипла в PHASE_CREDITS!
					if (rooms != null && playersInRoom6(rooms).isEmpty()) {
						resetAfterCredits(rooms);
					}
				}
			});
		});

		// Удар по игроку в Комнате 6:
		// - В PHASE_BETRAYAL удар НОЖОМ (1 клик!) мгновенно убивает друга → «ВАС ПРЕДАЛИ» + спектатор!
		// - Любой другой PvP-удар в Комнате 6 блокируется.
		AttackEntityCallback.EVENT.register((player, level, hand, target, hit) -> {
			if (level.dimension() != Places.ROOMS || !in(player)) return InteractionResult.PASS;
			if (!(target instanceof ServerPlayer victim)) return InteractionResult.PASS;
			if (level.isClientSide() || !(player instanceof ServerPlayer attacker)) {
				return InteractionResult.SUCCESS;
			}
			if (phase != PHASE_BETRAYAL || !holdingKnife(attacker) || victim.isSpectator() || victim == attacker) {
				return InteractionResult.FAIL;
			}
			executeKnifeBetrayal(attacker, victim);
			return InteractionResult.SUCCESS;
		});

		// ПКМ по любому из 3 микрофонных стендов или по финальной двери «ВЫЙДЕТ ТОЛЬКО ОДИН»
		UseEntityCallback.EVENT.register((player, level, hand, entity, hit) -> {
			if (level.dimension() != Places.ROOMS || hand != InteractionHand.MAIN_HAND || !in(player)) {
				return InteractionResult.PASS;
			}
			if (level.isClientSide() || !(player instanceof ServerPlayer sp)) return InteractionResult.PASS;
			boolean isDoor = entity.getTags().contains(DOOR_BTN);
			int micIdx = -1;
			for (int i = 0; i < 3; i++) {
				if (entity.getTags().contains(MIC_BTN_PREFIX + i)) { micIdx = i; break; }
			}
			if (!isDoor && micIdx < 0) return InteractionResult.PASS;

			long now = level.getServer().getTickCount();
			if (now - lastInteract.getOrDefault(sp.getUUID(), -10L) < 8) return InteractionResult.SUCCESS;
			lastInteract.put(sp.getUUID(), now);

			ServerLevel sl = (ServerLevel) level;
			if (micIdx >= 0) {
				if (phase == PHASE_IDLE) {
					handleMicStandClick(sl, sp, micIdx);
				} else if (phase == PHASE_BATTLE) {
					sp.displayClientMessage(Component.literal("Баттл уже идёт! Говори целевые рифмы на 4-ю долю!")
							.withStyle(ChatFormatting.AQUA), true);
				} else {
					sp.displayClientMessage(Component.literal("Вадим уже повержен! Смотри на дверь «ВЫЙДЕТ ТОЛЬКО ОДИН» справа.")
							.withStyle(ChatFormatting.RED), true);
				}
				return InteractionResult.SUCCESS;
			}
			if (isDoor) {
				if (phase < PHASE_BETRAYAL) {
					soundOne(sp, SoundEvents.IRON_DOOR_CLOSE, 0.55f);
					sp.displayClientMessage(Component.literal("Дверь заперта. Сначала разберитесь с Вадимом!")
							.withStyle(ChatFormatting.RED), true);
				} else if (!finalDoorOpen) {
					int alive = alivePlayers(sl).size();
					soundOne(sp, SoundEvents.IRON_DOOR_CLOSE, 0.5f);
					sp.displayClientMessage(Component.literal("Дверь не открывается... ВЫЙДЕТ ТОЛЬКО ОДИН (живых: " + alive + ").")
							.withStyle(ChatFormatting.DARK_RED, ChatFormatting.BOLD), true);
				} else {
					sp.displayClientMessage(Component.literal("Дверь открыта — заходи внутрь!").withStyle(ChatFormatting.GREEN), true);
				}
				return InteractionResult.SUCCESS;
			}
			return InteractionResult.PASS;
		});
	}

	/** Игрок нажал ПКМ по одному из 3 микрофонных стендов — занимает место, старт при 2/2 (или 3/3)! */
	private static void handleMicStandClick(ServerLevel l, ServerPlayer sp, int micIdx) {
		UUID id = sp.getUUID();
		UUID cur = readyMics.get(micIdx);
		if (id.equals(cur)) {
			readyMics.remove(micIdx);
			readyLaunchTicks = 0;
			soundOne(sp, SoundEvents.NOTE_BLOCK_BASS.value(), 0.7f);
			sp.displayClientMessage(Component.literal("Ты отошёл от микрофона #" + (micIdx + 1)).withStyle(ChatFormatting.GRAY), true);
			updateMicLabels(l);
			return;
		}
		if (cur != null) {
			ServerPlayer owner = l.getServer().getPlayerList().getPlayer(cur);
			String nm = owner != null ? owner.getName().getString() : "другим MC";
			soundOne(sp, SoundEvents.VILLAGER_NO, 0.9f);
			sp.displayClientMessage(Component.literal("Этот микрофон занят (" + nm + ") — встань к свободному!")
					.withStyle(ChatFormatting.RED), true);
			return;
		}
		// Освобождаем прежний микрофон этого игрока, если он перешёл на другой
		readyMics.values().removeIf(id::equals);
		readyMics.put(micIdx, id);
		var spot = Room6Arena.PLAYER_SPOTS[micIdx];
		sp.teleportTo(l, spot.x, spot.y, spot.z, Set.of(), 180f, -6f, true);
		soundAll(l, SoundEvents.NOTE_BLOCK_PLING.value(), 1.15f + micIdx * 0.15f);
		l.sendParticles(new DustParticleOptions(0x4ADE80, 1.4f), spot.x, spot.y + 1.2, spot.z - 0.6, 20, 0.35, 0.5, 0.35, 0.04);

		int needed = Math.max(1, Math.min(3, alivePlayers(l).size()));
		if (readyMics.size() >= needed) {
			readyLaunchTicks = 28; // 1.4 сек пауза перед стартом шоу!
			Room6Lights.burstStageFx(l, 35, 22);
			notifyAll(l, "ВСЕ У МИКРОФОНОВ (" + readyMics.size() + "/" + needed + ")! БАТТЛ ПРОТИВ ВАДИМА!");
		} else {
			sp.displayClientMessage(Component.literal("Ты у микрофона #" + (micIdx + 1)
					+ "! Ждём остальных (" + readyMics.size() + "/" + needed + ")").withStyle(ChatFormatting.GREEN, ChatFormatting.BOLD), true);
		}
		updateMicLabels(l);
	}

	/** Мгновенное предательство ножом в 1 клик: жертве — экран «ВАС ПРЕДАЛИ» и режим спектатора. */
	private static void executeKnifeBetrayal(ServerPlayer attacker, ServerPlayer victim) {
		ServerLevel l = (ServerLevel) attacker.level();
		traitorId = attacker.getUUID();
		traitorName = attacker.getName().getString();
		String vName = victim.getName().getString();
		if (!victims.contains(vName)) victims.add(vName);

		// Кровавые частицы и резкий звук клинка
		l.sendParticles(new DustParticleOptions(0xDC2626, 1.85f), victim.getX(), victim.getY() + 1.1, victim.getZ(), 42, 0.45, 0.6, 0.45, 0.08);
		l.playSound(null, victim.getX(), victim.getY(), victim.getZ(), SoundEvents.PLAYER_ATTACK_CRIT, SoundSource.PLAYERS, 1.2f, 0.72f);
		l.playSound(null, victim.getX(), victim.getY(), victim.getZ(), SoundEvents.WITHER_HURT, SoundSource.PLAYERS, 0.9f, 0.65f);

		// Без ванильного экрана смерти — сразу «ВАС ПРЕДАЛИ» на весь экран + СПЕКТАТОР!
		victim.getInventory().clearContent();
		victim.setHealth(victim.getMaxHealth());
		victim.setGameMode(GameType.SPECTATOR);
		victim.teleportTo(l, victim.getX(), victim.getY() + 0.55, victim.getZ(), Set.of(), victim.getYRot(), victim.getXRot(), false);
		betrayedTimers.put(victim.getUUID(), BETRAYED_LEN); // 4.5 сек экран «ВАС ПРЕДАЛИ» в стиле ножа Комнаты 4

		attacker.displayClientMessage(Component.literal("Ты перерезал " + vName + "...").withStyle(ChatFormatting.DARK_RED, ChatFormatting.BOLD), true);
		updateFinalDoor(l);
		syncAll(l);
	}

	// ======================================================================= основной тик

	private static void tick(MinecraftServer server) {
		ServerLevel l = Places.rooms(server);
		if (l == null) return;
		List<ServerPlayer> here = playersInRoom6(l);
		if (here.isEmpty()) return;
		long now = server.getTickCount();
		ensureChunksForced(l);
		if (!isSpawnedHealthy() && chunksEntitiesLoaded(l)) setup(l);

		// Уменьшаем индивидуальные таймеры экрана «ВАС ПРЕДАЛИ»
		if (!betrayedTimers.isEmpty()) {
			var it = betrayedTimers.entrySet().iterator();
			while (it.hasNext()) {
				var e = it.next();
				if (e.getValue() <= 1) it.remove();
				else e.setValue(e.getValue() - 1);
			}
		}

		// Удерживаем спектаторов внутри периметра Комнаты 6 + Пресса, чтобы не улетели в пустоту
		for (ServerPlayer p : here) {
			participants.add(p.getName().getString());
			if (p.isSpectator() && !p.isCreative()) {
				double cx = Math.max(Room6Arena.X0 + 0.5, Math.min(Room6Arena.PRESS_X1 + 0.5, p.getX()));
				double cz = Math.max(Room6Arena.Z0 + 0.5, Math.min(Room6Arena.Z1 - 0.5, p.getZ()));
				double cy = Math.max(Room6Arena.FLOOR + 1.0, Math.min(Room6Arena.CEIL - 1.0, p.getY()));
				if (cx != p.getX() || cz != p.getZ() || cy != p.getY()) {
					p.teleportTo(l, cx, cy, cz, Set.of(), p.getYRot(), p.getXRot(), false);
				}
			}
		}

		phaseTick++;

		// В IDLE чистим вышедших игроков из readyMics, рисуем кольца-подсказки у микрофонов и запускаем баттл, когда все готовы!
		if (phase == PHASE_IDLE) {
			boolean changed = readyMics.entrySet().removeIf(e -> {
				ServerPlayer sp = server.getPlayerList().getPlayer(e.getValue());
				return sp == null || !in(sp) || sp.isSpectator();
			});
			if (changed) {
				readyLaunchTicks = 0;
				updateMicLabels(l);
			}
			if (now % 10 == 0) {
				for (int i = 0; i < Room6Arena.PLAYER_SPOTS.length; i++) {
					var sp = Room6Arena.PLAYER_SPOTS[i];
					int col = readyMics.containsKey(i) ? 0x4ADE80 : 0x38BDF8;
					for (int k = 0; k < 6; k++) {
						double a = (now * 0.08) + k * (Math.PI / 3.0);
						l.sendParticles(new DustParticleOptions(col, 1.15f),
								sp.x + Math.cos(a) * 1.15, sp.y + 0.12, sp.z + Math.sin(a) * 1.15, 1, 0, 0, 0, 0);
					}
				}
			}
			if (readyLaunchTicks > 0) {
				readyLaunchTicks--;
				if (readyLaunchTicks == 0) {
					List<ServerPlayer> ordered = new ArrayList<>();
					for (int i = 0; i < 3; i++) {
						UUID uid = readyMics.get(i);
						if (uid != null) {
							ServerPlayer sp = server.getPlayerList().getPlayer(uid);
							if (sp != null && in(sp) && !sp.isSpectator()) ordered.add(sp);
						}
					}
					if (!ordered.isEmpty()) Room6Battle.startMatch(l, ordered);
				}
			}
		}

		// Живое световое шоу StageFX (8 потолочных прожекторов) + пиротехника (холодные искры и CO2)!
		UUID vadimId = (spawned != null && spawned.vadim != null && !spawned.vadim.isRemoved()) ? spawned.vadim.getUUID() : null;
		UUID focusMc = (phase == PHASE_BATTLE) ? Room6Battle.activeMcUuid()
				: (readyMics.isEmpty() ? null : readyMics.values().iterator().next());
		Room6Lights.tick(l, phase, Room6Battle.subPhase(), Room6Battle.verdictWinner(),
				finalDoorOpen, focusMc, vadimId, now);

		// Атмосферный дым и тик баттла в BATTLE
		if (phase == PHASE_BATTLE) {
			Room6Battle.tick(l);
			if (now % 10 == 0) updateMicLabels(l);
			if (now % 12 == 0) {
				l.sendParticles(ParticleTypes.CAMPFIRE_COSY_SMOKE, Room6Arena.CX - 5.5, Room6Arena.FLOOR + 2.2, Room6Arena.Z0 + 7.5, 2, 0.3, 0.1, 0.3, 0.02);
				l.sendParticles(ParticleTypes.CAMPFIRE_COSY_SMOKE, Room6Arena.CX + 6.5, Room6Arena.FLOOR + 2.2, Room6Arena.Z0 + 7.5, 2, 0.3, 0.1, 0.3, 0.02);
			}
		}

		// Фаза предательства: следим, когда остался 1 живой и когда он заходит в Комнату-Пресс!
		if (phase == PHASE_BETRAYAL) {
			if (now % 10 == 0) updateFinalDoor(l);
			if (finalDoorOpen) {
				for (ServerPlayer p : alivePlayers(l)) {
					if (p.getX() >= Room6Arena.PRESS_X0 + 0.65 && p.getZ() >= Room6Arena.PRESS_Z0 && p.getZ() <= Room6Arena.PRESS_Z1 + 1.0) {
						startPress(l, p);
						break;
					}
				}
			}
		}

		// Фаза Пресса: ИДЕАЛЬНО ПЛАВНОЕ сжатие гидравлических 3D-стен каждый тик (7.5 сек) + реальная коллизия + звуки + искры!
		if (phase == PHASE_PRESS) {
			float t = Math.min(1.0f, phaseTick / (float) PRESS_DURATION);
			float progress = t * 0.55f + t * t * 0.45f; // ускоряется к концу!
			if (spawned != null) {
				Room6Arena.updatePressWalls(l, spawned.pressWallNorth, spawned.pressWallSouth, progress);
			}
			// Звуки гидравлики и скрежета железа
			if (phaseTick % 16 == 1) {
				soundAll(l, ModSounds.ZAVOD_HATCH_MOVE, 0.68f + progress * 0.32f);
			}
			if (phaseTick % 24 == 12) {
				soundAll(l, SoundEvents.PISTON_EXTEND, 0.55f);
			}
			if (phaseTick % 6 == 0) {
				double zn = Room6Arena.PRESS_Z0 + progress * 3.5;
				double zs = Room6Arena.PRESS_Z1 + 1.0 - progress * 3.5;
				l.sendParticles(ParticleTypes.ELECTRIC_SPARK, Room6Arena.PRESS_X0 + 3.5, Room6Arena.FLOOR + 2.5, zn, 6, 2.5, 1.5, 0.05, 0.06);
				l.sendParticles(ParticleTypes.ELECTRIC_SPARK, Room6Arena.PRESS_X0 + 3.5, Room6Arena.FLOOR + 2.5, zs, 6, 2.5, 1.5, 0.05, 0.06);
			}
			// Физически сжимаем предателя между стенами!
			double minZ = (Room6Arena.PRESS_Z0 + progress * 3.5) + 0.35;
			double maxZ = (Room6Arena.PRESS_Z1 + 1.0 - progress * 3.5) - 0.35;
			if (minZ > maxZ) { double mid = (minZ + maxZ) * 0.5; minZ = mid; maxZ = mid; }
			for (ServerPlayer p : alivePlayers(l)) {
				if (inPress(p.getX(), p.getZ())) {
					double nx = Math.max(Room6Arena.PRESS_X0 + 0.35, Math.min(Room6Arena.PRESS_X1 + 0.65, p.getX()));
					double nz = Math.max(minZ, Math.min(maxZ, p.getZ()));
					if (nx != p.getX() || nz != p.getZ()) {
						p.teleportTo(l, nx, p.getY(), nz, Set.of(), p.getYRot(), p.getXRot(), false);
					}
					if (progress > 0.72f && phaseTick % 10 == 0) {
						soundOne(p, SoundEvents.PLAYER_HURT, 0.85f);
					}
				}
			}
			// СХЛОПЫВАНИЕ! Предатель раздавлен → «НЕЛЬЗЯ ПРЕДАВАТЬ ДРУЗЕЙ»!
			if (phaseTick >= PRESS_DURATION) {
				soundAll(l, ModSounds.ZAVOD_HATCH_SLAM, 0.6f);
				soundAll(l, SoundEvents.PLAYER_HURT, 0.65f);
				l.sendParticles(new DustParticleOptions(0xDC2626, 2.0f), Room6Arena.PRESS_CENTER.x, Room6Arena.FLOOR + 2.0, Room6Arena.PRESS_CENTER.z, 55, 0.6, 0.8, 0.3, 0.1);
				for (ServerPlayer p : alivePlayers(l)) {
					p.getInventory().clearContent();
					if (!p.isCreative()) p.setGameMode(GameType.SPECTATOR);
				}
				phase = PHASE_MORAL;
				phaseTick = 0;
				syncAll(l);
			}
		}

		// Фаза «НЕЛЬЗЯ ПРЕДАВАТЬ ДРУЗЕЙ» → переходим в Атмосферные титры!
		if (phase == PHASE_MORAL && phaseTick >= MORAL_DURATION) {
			phase = PHASE_CREDITS;
			phaseTick = 0;
			syncAll(l);
		}

		// По окончании титров мягко возвращаем всех в Бар «Трон» и сбрасываем клуб в чистый IDLE
		if (phase == PHASE_CREDITS && phaseTick >= CREDITS_DURATION) {
			for (ServerPlayer p : here) Hub.sendToHub(p);
			resetAfterCredits(l);
		}

		if (now % 4 == 0 || !pendingBanner.isEmpty() || phase == PHASE_PRESS || !betrayedTimers.isEmpty()) {
			syncAll(l);
		}
	}

	private static String buildStats(ServerLevel l) {
		String tr = traitorName.isEmpty() ? "—" : traitorName;
		String vic = victims.isEmpty() ? "—" : String.join(", ", victims);
		String team = participants.isEmpty() ? "Братва из бара «Трон»" : String.join("  ·  ", participants);
		int day = Room5.currentDay(l.getServer());
		return tr + "\n" + vic + "\n" + team + "\nДень " + day + " / " + Room5.MAX_DAYS;
	}

	private static void syncAll(ServerLevel l) {
		for (ServerPlayer p : playersInRoom6(l)) syncPlayer(l, p);
	}

	private static void syncPlayer(ServerLevel l, ServerPlayer p) {
		if (!ServerPlayNetworking.canSend(p, HubPayloads.Room6State.TYPE)) return;
		int alive = alivePlayers(l).size();
		boolean knife = phase == PHASE_BETRAYAL && !p.isSpectator() && hasKnife(p);
		int bt = betrayedTimers.getOrDefault(p.getUUID(), 0);
		float pressP = phase == PHASE_PRESS ? Math.min(1f, phaseTick / (float) PRESS_DURATION) : 0f;
		String ban = pendingBanner.remove(p.getUUID());
		if (ban == null) ban = "";
		String stats = (phase == PHASE_CREDITS) ? buildStats(l) : "";
		ServerPlayNetworking.send(p, new HubPayloads.Room6State(
				phase, phaseTick, alive, knife, bt, pressP, traitorName, stats, ban));
	}

	private static void notifyAll(ServerLevel l, String msg) {
		for (ServerPlayer p : playersInRoom6(l)) pendingBanner.put(p.getUUID(), msg);
	}

	private static void soundAll(ServerLevel l, SoundEvent ev, float pitch) {
		for (ServerPlayer p : playersInRoom6(l)) soundOne(p, ev, pitch);
	}

	private static void soundOne(ServerPlayer p, SoundEvent ev, float pitch) {
		p.connection.send(new ClientboundSoundPacket(BuiltInRegistries.SOUND_EVENT.wrapAsHolder(ev),
				SoundSource.MASTER, p.getX(), p.getEyeY(), p.getZ(), 0.9f, pitch, p.level().getRandom().nextLong()));
	}

	public static String debug(MinecraftServer server) {
		ServerLevel l = Places.rooms(server);
		int alive = l != null ? alivePlayers(l).size() : 0;
		return "Room6: phase=" + phase + " tick=" + phaseTick + " alive=" + alive
				+ " doorOpen=" + finalDoorOpen + " traitor=" + (traitorName.isEmpty() ? "-" : traitorName)
				+ " | " + Room6Battle.debug(server);
	}

	static final class R6State extends SavedData {
		static final Codec<R6State> CODEC = Codec.BOOL.xmap(v -> {
			R6State s = new R6State();
			s.entered = v;
			return s;
		}, s -> s.entered);
		static final SavedDataType<R6State> TYPE = new SavedDataType<>("vadim_room6_state", R6State::new, CODEC, null);
		boolean entered;
	}
}
