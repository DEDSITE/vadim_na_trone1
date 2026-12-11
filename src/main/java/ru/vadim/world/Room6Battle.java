package ru.vadim.world;

import com.mojang.math.Transformation;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.ChatFormatting;
import net.minecraft.core.particles.DustParticleOptions;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.util.Brightness;
import net.minecraft.world.entity.Display;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityType;
import org.joml.Vector3f;
import ru.vadim.VadimNaTrone;
import ru.vadim.entity.CrowdMemberEntity;
import ru.vadim.entity.VadimBossEntity;
import ru.vadim.net.HubPayloads;
import ru.vadim.sound.ModSounds;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.UUID;

/**
 * Серверный движок рэп-баттла 2–3 MC vs MC Вадим (3 раунда, по 4 рифмы каждому MC) в Комнате 6 «Клуб ТРОН».
 *
 * Построен 1-в-1 по музыкальной шкале референса FreestyleBattle:
 * - Каждый раунд включается свежий бит из пула 9 битов (Room6Beats) с нарастанием BPM по тирам!
 * - Единая непрерывная шкала долей раунда (4 доли на строку, БЕЗ сбивающих пауз между строками):
 *     Beats  0 ..  8 (2 такта): COUNTIN — заставка VS (0..4) + отсчёт 3..2..1..ПОГНАЛИ! (4..8)
 *     Beats  8 .. 24 (4 такта): MC ВАДИМ читает 4 строки (3 текстовые ячейки + 4-я доля рифма!)
 *     Beats 24 .. 40 (4 такта): MC #1 читает 4 строки (целевые рифмы на долях 27, 31, 35, 39)
 *     Beats 40 .. 56 (4 такта): MC #2 читает 4 строки (целевые рифмы на долях 43, 47, 51, 55)
 *     Beats 56 .. 72 (4 такта): MC #3 (если 3 игрока)
 * - Плюс RECOGNITION_GRACE (1.2 сек) после последней строки для точного финала Vosk!
 */
public final class Room6Battle {
	public static final int SUB_NONE = 0;
	public static final int SUB_COUNTIN = 1;
	public static final int SUB_VADIM = 2;
	public static final int SUB_PLAYER_TURN = 3;
	public static final int SUB_JUDGING = 4;
	public static final int SUB_VERDICT = 5;
	public static final int SUB_DEFEAT = 6;

	public static final int GRADE_NONE = 0;
	public static final int GRADE_MISS = 1;
	public static final int GRADE_OK = 2;     // ПРОХЛАДНО
	public static final int GRADE_GOOD = 3;   // ХОЛОДНО
	public static final int GRADE_COLD = 4;   // COLD!

	public static final int MAX_ROUNDS = 5;
	public static final int WIN_POINTS = 3; // Best of 5 (до 3 побед, до 5 раундов!)
	public static final int BEATS_PER_LINE = 4;
	public static final int COUNTIN_BEATS = 8;
	public static final int VADIM_START_BEAT = COUNTIN_BEATS; // 8
	public static final int VADIM_LINES = 4;
	public static final int PLAYERS_START_BEAT = VADIM_START_BEAT + VADIM_LINES * BEATS_PER_LINE; // 24
	public static final double RECOGNITION_GRACE_SEC = 2.0; // запас на задержку старта Windows-аудио по Radmin + дочитывание 4-й строки Vosk!

	/** Честный порог для локального Vosk (под базу Вадима 7/10; смысл и затупы оценивает ИИ-судья). */
	public static final double BOSS_WIN_THRESHOLD = 0.70;
	public static final double BOSS_MIN_PLAYER_FLOOR = 0.45;

	public static final int VERDICT_TICKS = 175; // 8.75 сек показ вердикта + анализа судьи перед лицом
	public static final int DEFEAT_TICKS = 175;  // 8.75 сек финальный разбор поражения от судьи

	/** 5 уникальных куплетов Вадима (по одному на каждый раунд): ровно 4 доли через «~» — 3 текстовые клетки + 4-я доля рифма! */
	private static final String[][] VADIM_VERSES = {
			{
					"Вы пришли~в мой клуб~тут Вадим на~ТРОНЕ",
					"А вы как~два рачка~на моём~МИКРОФОНЕ",
					"На стульях~тряслись и~от ракет~УБЕГАЛИ",
					"Ну давай~покажи чё~вы там~НАЧИТАЛИ"
			},
			{
					"Тимофей~в баре ржёт~Говнозавр~В ШОКЕ",
					"Вы копали~говно а~теперь тут на~БЛОКЕ",
					"В казино~всё слили~заложили~ШТАНЫ",
					"Против трона~Вадима вы~вообще не~НУЖНЫ"
			},
			{
					"Хватит~блять орать~это мой сука~ЗАЛ",
					"Вы кто~вообще такие~кто вас сюда~ЗВАЛ",
					"Платиновый~диск все три~копии~МАМЕ",
					"А вас я~закопаю~прямо в этой~ЯМЕ"
			},
			{
					"В Бэкрумсе~ныли и~искали~СВЕТ",
					"Несёте~в микрофон~какой-то~БРЕД",
					"За три~говна копали~в шахте~ДОЛГ",
					"Молчи~щенок, тут я~матёрый~ВОЛК"
			},
			{
					"Я пережил~Говномесов~и весь~АД",
					"Ваш рэп~такой тупой — я~даже~РАД",
					"Пятый~раунд, братва —~вам тут~КОНЕЦ",
					"Вадим~на троне — ваш~родной~ОТЕЦ"
			}
	};

	private static final String[][] FALLBACK_GROUPS = {
			{"ТРОН", "ЗАКОН", "МИКРОФОН", "БЕТОН"},
			{"КАЗИНО", "ДАВНО", "КИНО", "ГОВНО"},
			{"КЛУБ", "ЗУБ", "ДУБ", "ТРУП"},
			{"БИТ", "ГОРИТ", "ХИТ", "МАГНИТ"},
			{"ЗАЛ", "СКАЗАЛ", "ФИНАЛ", "УПАЛ"},
			{"НОЖ", "ВРЁШЬ", "ХОРОШ", "ДРОЖЬ"},
			{"СВЕТ", "ПРИВЕТ", "БИЛЕТ", "ОТВЕТ"},
			{"МАЙК", "ЛАЙК", "ХАЙП", "ДРАЙВ"}
	};

	private static List<List<String>> rhymeGroups = null;
	private static final Map<UUID, String> judgeClients = new LinkedHashMap<>();

	private static int subPhase = SUB_NONE;
	private static int roundNum = 0;
	private static int teamPts = 0;
	private static int vadimPts = 0;
	private static int subTick = 0;
	private static int subDuration = 0;
	private static int turnIndex = 0;

	private static Room6Beats.Beat currentBeat = Room6Beats.DEFAULT;
	private static long roundStartNano = 0L;
	private static int lastAnnouncedCount = -1;
	private static int lastVadimLine = -1;
	private static int lastTurnIndex = -1;
	private static final Set<String> usedBeats = new HashSet<>();

	private static final List<UUID> rosterIds = new ArrayList<>();
	private static final List<String> rosterNames = new ArrayList<>();
	private static final List<String[]> turnRhymes = new ArrayList<>();
	private static int[][] grades = new int[0][0];
	private static float teamAcc = 0.33f;
	private static String[] currentVadimVerse = VADIM_VERSES[0];
	private static final Set<String> usedWords = new HashSet<>();

	private static final Map<Integer, UploadClip> uploads = new HashMap<>();
	private static boolean relaySent = false;
	private static int judgeWaitTicks = 0;
	private static final List<UUID> triedJudges = new ArrayList<>();
	private static final Map<String, Integer> failCounts = new HashMap<>();

	private static int verdictWinner = 0; // 1 = team, 2 = vadim
	private static String verdictMvp = "";
	private static String verdictWorst = "";
	private static String verdictComment = "";

	private static Display.TextDisplay vadimBubble = null;
	private static final Random RNG = new Random();

	private static final class UploadClip {
		int totalChunks = 1;
		float speechRatio = 0f;
		float rhythmScore = 0f;
		String transcript = "";
		final Map<Integer, byte[]> chunks = new HashMap<>();
		boolean complete() { return chunks.size() >= totalChunks; }
		byte[] join() {
			ByteArrayOutputStream out = new ByteArrayOutputStream();
			for (int i = 0; i < totalChunks; i++) {
				byte[] b = chunks.get(i);
				if (b != null) out.writeBytes(b);
			}
			return out.toByteArray();
		}
	}

	private static final Set<String> FILLER_WORDS = Set.of(
			"а", "о", "у", "э", "и", "я", "в", "с", "к", "не", "на", "ну", "да", "но", "то", "же",
			"бы", "по", "за", "из", "от", "до", "мы", "вы", "ты", "он", "ээ", "аа", "мм", "ой", "эй", "ха"
	);

	private Room6Battle() {}

	public static boolean isActive() { return subPhase != SUB_NONE; }
	public static int subPhase() { return subPhase; }
	public static int verdictWinner() { return verdictWinner; }
	public static String currentBeatLabel() { return currentBeat.label(); }

	public static UUID activeMcUuid() {
		return (subPhase == SUB_PLAYER_TURN && turnIndex >= 0 && turnIndex < rosterIds.size()) ? rosterIds.get(turnIndex) : null;
	}

	public static boolean hasOnlineJudge(MinecraftServer server) {
		judgeClients.keySet().removeIf(id -> server.getPlayerList().getPlayer(id) == null);
		return !judgeClients.isEmpty();
	}

	/** Непрерывная доля текущего раунда по реальному BPM выбранного бита (без TPS-дрейфа!). */
	private static double currentRoundBeat() {
		if (roundStartNano == 0L) return 0.0;
		double sec = Math.max(0.0, (System.nanoTime() - roundStartNano) / 1_000_000_000.0);
		return Math.max(0.0, currentBeat.beatAt(sec));
	}

	private static synchronized List<List<String>> loadRhymes() {
		if (rhymeGroups != null) return rhymeGroups;
		List<List<String>> groups = new ArrayList<>();
		try (InputStream in = Room6Battle.class.getResourceAsStream("/data/vadim_na_trone/room6_rhymes_ru.txt")) {
			if (in != null) {
				BufferedReader br = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8));
				String line;
				while ((line = br.readLine()) != null) {
					line = line.trim();
					if (line.isEmpty() || line.startsWith("#")) continue;
					int bar = line.indexOf('|');
					if (bar >= 0) {
						// Берём ТОЛЬКО Тир 1 и Тир 2 — живые нормальные русские слова!
						// Отсекаем Тир 3 / 3~ / 2~ (заумные книжные слова вроде «пастораль», «семиотика», «скрижаль», «конъюнктивит»).
						String tier = line.substring(0, bar).trim();
						if (!tier.equals("1") && !tier.equals("2")) continue;
					}
					String body = bar >= 0 ? line.substring(bar + 1).trim() : line;
					List<String> words = new ArrayList<>();
					for (String raw : body.split("\\s+")) {
						// Слова с «~» в словаре помечены как редкие/устаревшие — пропускаем!
						if (raw.contains("~")) continue;
						String clean = raw.replace("*", "").trim();
						if (clean.length() >= 3 && clean.length() <= 10 && !clean.contains("-")) {
							words.add(clean.toUpperCase());
						}
					}
					if (words.size() >= 2) groups.add(words);
				}
			}
		} catch (Throwable t) {
			VadimNaTrone.LOG.warn("[room6] Не удалось загрузить базу рифм: {}", t.toString());
		}
		if (groups.size() < 12) {
			for (String[] fb : FALLBACK_GROUPS) groups.add(List.of(fb));
		}
		rhymeGroups = groups;
		VadimNaTrone.LOG.info("[room6] Загружено {} групп русских рифм из FreestyleBattle", groups.size());
		return rhymeGroups;
	}

	private static String[] pick4Rhymes() {
		List<List<String>> all = loadRhymes();
		List<Integer> idxs = new ArrayList<>(all.size());
		for (int i = 0; i < all.size(); i++) idxs.add(i);
		Collections.shuffle(idxs, RNG);

		List<String> out = new ArrayList<>(4);
		for (int idx : idxs) {
			if (out.size() >= 4) break;
			List<String> pool = new ArrayList<>();
			for (String w : all.get(idx)) {
				if (!usedWords.contains(w)) pool.add(w);
			}
			if (pool.size() < 2) continue;
			Collections.shuffle(pool, RNG);
			out.add(pool.get(0));
			out.add(pool.get(1));
			usedWords.add(pool.get(0));
			usedWords.add(pool.get(1));
		}
		while (out.size() < 4) out.add(FALLBACK_GROUPS[out.size() % FALLBACK_GROUPS.length][out.size() % 4]);
		return out.toArray(new String[0]);
	}

	public static void register() {
		ServerPlayConnectionEvents.DISCONNECT.register((h, server) -> judgeClients.remove(h.getPlayer().getUUID()));

		ServerPlayNetworking.registerGlobalReceiver(HubPayloads.Room6JudgeReady.TYPE, (payload, ctx) -> {
			ctx.server().execute(() -> {
				UUID id = ctx.player().getUUID();
				if (payload.ready()) judgeClients.put(id, payload.provider());
				else judgeClients.remove(id);
			});
		});

		// Мгновенная оценка строки от локального Vosk / SPACE (синхронизируется ВСЕМ игрокам в клубе!)
		ServerPlayNetworking.registerGlobalReceiver(HubPayloads.Room6LineGrade.TYPE, (payload, ctx) -> {
			ctx.server().execute(() -> {
				if (subPhase != SUB_PLAYER_TURN && subPhase != SUB_JUDGING && subPhase != SUB_VADIM) return;
				if (payload.roundNum() != roundNum) return;
				int ti = payload.turnIndex(), li = payload.lineIdx();
				if (ti < 0 || ti >= grades.length || li < 0 || li >= 4) return;
				if (ti < rosterIds.size() && !rosterIds.get(ti).equals(ctx.player().getUUID())) return;
				int g = Math.max(GRADE_MISS, Math.min(GRADE_COLD, payload.grade()));
				if (grades[ti][li] >= g && grades[ti][li] != GRADE_NONE) return;
				grades[ti][li] = g;
				recalcTeamAcc();
				ServerLevel l = Places.rooms(ctx.server());
				if (l != null) {
					if (g == GRADE_COLD) {
						Room6.soundAllPublic(l, SoundEvents.NOTE_BLOCK_CHIME.value(), 1.45f);
						Room6Lights.burstStageFx(l, 14, 0);
					} else if (g == GRADE_GOOD) {
						Room6.soundAllPublic(l, SoundEvents.NOTE_BLOCK_CHIME.value(), 1.2f);
					} else if (g == GRADE_OK) {
						Room6.soundAllPublic(l, SoundEvents.NOTE_BLOCK_BELL.value(), 1.0f);
					} else {
						Room6.soundAllPublic(l, SoundEvents.NOTE_BLOCK_BASS.value(), 0.65f);
					}
					syncAll(l);
				}
			});
		});

		ServerPlayNetworking.registerGlobalReceiver(HubPayloads.Room6AudioChunk.TYPE, (payload, ctx) -> {
			ctx.server().execute(() -> {
				if (subPhase == SUB_NONE || payload.roundNum() != roundNum) return;
				UploadClip clip = uploads.computeIfAbsent(payload.turnIndex(), k -> new UploadClip());
				clip.totalChunks = Math.max(1, payload.totalChunks());
				clip.speechRatio = payload.speechRatio();
				clip.rhythmScore = payload.rhythmScore();
				if (payload.transcript() != null && !payload.transcript().isEmpty()) {
					clip.transcript = payload.transcript();
				}
				clip.chunks.put(payload.chunkIdx(), payload.data());
			});
		});

		ServerPlayNetworking.registerGlobalReceiver(HubPayloads.Room6JudgeVerdict.TYPE, (payload, ctx) -> {
			ctx.server().execute(() -> {
				if (subPhase != SUB_JUDGING || payload.roundNum() != roundNum) return;
				ServerLevel l = Places.rooms(ctx.server());
				if (l == null) return;
				if (!payload.ok()) {
					String err = payload.error() == null ? "неизвестная ошибка" : payload.error();
					ctx.player().displayClientMessage(Component.literal("[ИИ-судья] Сбой ИИ (откат на Vosk): " + err)
							.withStyle(ChatFormatting.YELLOW), false);
					if (!dispatchToNextJudge(l)) finishLocalJudge(l);
					return;
				}
				applyVerdict(l, payload.teamWon(), payload.mvpName(), payload.worstName(),
						payload.comment(), payload.roast(), true, payload.teamScore(), payload.vadimScore());
			});
		});
	}

	public static void startMatch(ServerLevel l) {
		startMatch(l, Room6.alivePlayers(l));
	}

	public static void startMatch(ServerLevel l, List<ServerPlayer> orderedPlayers) {
		List<ServerPlayer> alive = (orderedPlayers != null && !orderedPlayers.isEmpty()) ? orderedPlayers : Room6.alivePlayers(l);
		if (alive.isEmpty()) return;
		teamPts = 0;
		vadimPts = 0;
		roundNum = 0;
		failCounts.clear();
		usedWords.clear();
		usedBeats.clear();
		rosterIds.clear();
		rosterNames.clear();
		for (int i = 0; i < alive.size() && i < 3; i++) {
			ServerPlayer p = alive.get(i);
			rosterIds.add(p.getUUID());
			rosterNames.add(p.getName().getString());
			var sp = Room6Arena.PLAYER_SPOTS[i];
			p.teleportTo(l, sp.x, sp.y, sp.z, Set.of(), 180f, -6f, true);
		}
		Room6.setBattlePhase(l);
		Room6Lights.burstStageFx(l, 45, 30);
		startNextRound(l);
	}

	public static void resetState() {
		subPhase = SUB_NONE;
		roundNum = 0;
		teamPts = 0;
		vadimPts = 0;
		subTick = 0;
		subDuration = 0;
		turnIndex = 0;
		roundStartNano = 0L;
		lastAnnouncedCount = -1;
		lastVadimLine = -1;
		lastTurnIndex = -1;
		verdictWinner = 0;
		verdictMvp = "";
		verdictWorst = "";
		verdictComment = "";
		teamAcc = 0.33f;
		relaySent = false;
		judgeWaitTicks = 0;
		rosterIds.clear();
		rosterNames.clear();
		turnRhymes.clear();
		grades = new int[0][0];
		uploads.clear();
		triedJudges.clear();
		failCounts.clear();
		usedWords.clear();
		usedBeats.clear();
		// НЕ очищаем judgeClients на /reset — игроки всё ещё на сервере! Оффлайн-игроки чистятся при DISCONNECT.
		vadimBubble = null;
	}

	public static void stop(ServerLevel l) {
		subPhase = SUB_NONE;
		roundNum = 0;
		teamPts = 0;
		vadimPts = 0;
		subTick = 0;
		subDuration = 0;
		turnIndex = 0;
		roundStartNano = 0L;
		verdictWinner = 0;
		verdictMvp = "";
		verdictWorst = "";
		verdictComment = "";
		teamAcc = 0.33f;
		relaySent = false;
		judgeWaitTicks = 0;
		rosterIds.clear();
		rosterNames.clear();
		turnRhymes.clear();
		grades = new int[0][0];
		uploads.clear();
		triedJudges.clear();
		failCounts.clear();
		clearBubble();
		if (l != null) syncAll(l);
	}

	private static void startNextRound(ServerLevel l) {
		roundNum++;
		currentBeat = Room6Beats.pickForRound(roundNum, usedBeats, RNG);
		roundStartNano = System.nanoTime();
		lastAnnouncedCount = -1;
		lastVadimLine = -1;
		lastTurnIndex = -1;

		uploads.clear();
		triedJudges.clear();
		relaySent = false;
		judgeWaitTicks = 0;
		verdictWinner = 0;
		verdictMvp = "";
		verdictWorst = "";
		verdictComment = "";
		currentVadimVerse = VADIM_VERSES[(roundNum - 1) % VADIM_VERSES.length];

		turnRhymes.clear();
		grades = new int[rosterNames.size()][4];
		teamAcc = 0.33f;
		for (int i = 0; i < rosterNames.size(); i++) {
			turnRhymes.add(pick4Rhymes());
		}

		subPhase = SUB_COUNTIN;
		subTick = 0;
		subDuration = currentBeat.ticksForBeats(COUNTIN_BEATS);
		turnIndex = 0;
		clearBubble();
		Room6.setBossAndCrowd(VadimBossEntity.POSE_IDLE, CrowdMemberEntity.MOOD_GROOVE);
		Room6.soundAllPublic(l, SoundEvents.NOTE_BLOCK_HAT.value(), 1.1f);
		VadimNaTrone.LOG.info("[room6] Старт раунда {}/{} — бит {} ({} BPM)",
				roundNum, MAX_ROUNDS, currentBeat.title(), currentBeat.bpm());
		syncAll(l);
	}

	public static void tick(ServerLevel l) {
		if (subPhase == SUB_NONE) return;
		List<ServerPlayer> here = Room6.playersInRoom6(l);
		if (here.isEmpty()) { stop(l); return; }

		subTick++;
		double beat = currentRoundBeat();
		double graceBeats = RECOGNITION_GRACE_SEC / currentBeat.beatLength();

		switch (subPhase) {
			case SUB_COUNTIN -> {
				int bFloor = (int) Math.floor(beat);
				if (bFloor >= 4 && bFloor <= 7 && bFloor != lastAnnouncedCount) {
					lastAnnouncedCount = bFloor;
					Room6.soundAllPublic(l, SoundEvents.NOTE_BLOCK_HAT.value(), bFloor == 7 ? 1.45f : 1.2f);
				}
				if (beat >= VADIM_START_BEAT) {
					subPhase = SUB_VADIM;
					subTick = 0;
					subDuration = currentBeat.ticksForBeats(VADIM_LINES * BEATS_PER_LINE);
					int pose = teamPts >= 1 ? VadimBossEntity.POSE_RAGE : VadimBossEntity.POSE_RAP;
					Room6.setBossAndCrowd(pose, CrowdMemberEntity.MOOD_HYPE);
					Room6Lights.burstStageFx(l, 24, 24);
					lastVadimLine = 0;
					showVadimBubble(l, prettyVadimLine(currentVadimVerse[0]));
					Room6.soundAllPublic(l, SoundEvents.NOTE_BLOCK_BASEDRUM.value(), 0.9f);
					syncAll(l);
				}
			}
			case SUB_VADIM -> {
				int li = Math.max(0, Math.min(3, (int) Math.floor((beat - VADIM_START_BEAT) / BEATS_PER_LINE)));
				if (li != lastVadimLine && beat < PLAYERS_START_BEAT) {
					lastVadimLine = li;
					showVadimBubble(l, prettyVadimLine(currentVadimVerse[li]));
					Room6.soundAllPublic(l, SoundEvents.NOTE_BLOCK_SNARE.value(), 0.95f);
					syncAll(l);
				}
				if (beat >= PLAYERS_START_BEAT) {
					clearBubble();
					subPhase = SUB_PLAYER_TURN;
					subTick = 0;
					turnIndex = 0;
					lastTurnIndex = 0;
					subDuration = currentBeat.ticksForBeats(4 * BEATS_PER_LINE);
					Room6.setBossAndCrowd(VadimBossEntity.POSE_IDLE, CrowdMemberEntity.MOOD_HYPE);
					Room6.soundAllPublic(l, SoundEvents.NOTE_BLOCK_PLING.value(), 1.25f);
					syncAll(l);
				}
			}
			case SUB_PLAYER_TURN -> {
				int totalPlayerBeats = rosterNames.size() * 4 * BEATS_PER_LINE;
				double endBeat = PLAYERS_START_BEAT + totalPlayerBeats;
				int ti = Math.max(0, Math.min(rosterNames.size() - 1,
						(int) Math.floor((beat - PLAYERS_START_BEAT) / (4.0 * BEATS_PER_LINE))));
				if (ti != lastTurnIndex && beat < endBeat) {
					turnIndex = ti;
					lastTurnIndex = ti;
					subTick = 0;
					Room6.soundAllPublic(l, SoundEvents.NOTE_BLOCK_PLING.value(), 1.25f);
					syncAll(l);
				}

				if (subTick % 5 == 0 && turnIndex < rosterIds.size()) {
					ServerPlayer active = l.getServer().getPlayerList().getPlayer(rosterIds.get(turnIndex));
					if (active != null && Room6.in(active)) {
						l.sendParticles(new DustParticleOptions(0x38BDF8, 1.35f),
								active.getX(), active.getY() + 2.35, active.getZ(), 5, 0.35, 0.15, 0.35, 0.02);
					}
				}

				// Проставляем МИМО только после окончания строки + RECOGNITION_GRACE_SEC (1.25 сек — как Round.expire в FreestyleBattle!)
				boolean expiredAny = false;
				for (int m = 0; m < rosterNames.size(); m++) {
					for (int li = 0; li < 4; li++) {
						double lineEndBeat = PLAYERS_START_BEAT + (m * 4 + li + 1) * BEATS_PER_LINE;
						if (beat > lineEndBeat + graceBeats && grades[m][li] == GRADE_NONE) {
							grades[m][li] = GRADE_MISS;
							expiredAny = true;
						}
					}
				}
				if (expiredAny) {
					recalcTeamAcc();
					syncAll(l);
				}

				if (beat >= endBeat + graceBeats) {
					for (int m = 0; m < rosterNames.size(); m++) {
						for (int li = 0; li < 4; li++) {
							if (grades[m][li] == GRADE_NONE) grades[m][li] = GRADE_MISS;
						}
					}
					recalcTeamAcc();
					subPhase = SUB_JUDGING;
					subTick = 0;
					subDuration = 700; // до 35 сек при живом ИИ-судье (хватает даже на 2 модели подряд), ~2 сек в офлайн-режиме Vosk
					relaySent = false;
					judgeWaitTicks = 0;
					Room6.setBossAndCrowd(VadimBossEntity.POSE_IDLE, CrowdMemberEntity.MOOD_GROOVE);
					Room6.soundAllPublic(l, ModSounds.ROOM6_DRUMROLL, 1.0f);
					syncAll(l);
				}
			}
			case SUB_JUDGING -> {
				judgeWaitTicks++;
				boolean allArrived = uploads.size() >= rosterNames.size()
						&& uploads.values().stream().allMatch(UploadClip::complete);
				if (!relaySent && (allArrived || judgeWaitTicks >= 36)) {
					relaySent = true;
					if (!dispatchToNextJudge(l)) {
						judgeWaitTicks = 675;
					}
				}
				if (relaySent && judgeWaitTicks >= 695) {
					if (!dispatchToNextJudge(l)) finishLocalJudge(l);
					else judgeWaitTicks = 40;
				}
			}
			case SUB_VERDICT -> {
				if (subTick >= subDuration) {
					if (teamPts >= WIN_POINTS || (roundNum >= MAX_ROUNDS && teamPts > vadimPts)) {
						stop(l);
						Room6.triggerVictoryAndBetrayal(l);
						return;
					}
					if (vadimPts >= WIN_POINTS || roundNum >= MAX_ROUNDS) {
						subPhase = SUB_DEFEAT;
						subTick = 0;
						subDuration = DEFEAT_TICKS;
						verdictWorst = mostFrequentFailer();
						String failer = verdictWorst.isEmpty() ? "команда" : verdictWorst;
						String matchRoast = failer + ", ты сегодня главный спонсор позора — Вадим вытер об вас пол со счётом " + vadimPts + ":" + teamPts + "!";
						String matchAnalysis = "Разбор баттла: для победы надо стабильно выбивать от 7.5/10 против железных 7/10 Вадима — без «эээ» и пустых фраз. Вставайте к микрофонам на реванш!";
						verdictComment = "ИТОГ БАТТЛА: ВАДИМ " + vadimPts + " : " + teamPts + " КОМАНДА\n" + matchRoast + "\n" + matchAnalysis;
						Room6.setBossAndCrowd(VadimBossEntity.POSE_RAGE, CrowdMemberEntity.MOOD_STILL);
						Room6.soundAllPublic(l, SoundEvents.WITHER_AMBIENT, 0.75f);
						syncAll(l);
						return;
					}
					startNextRound(l);
				}
			}
			case SUB_DEFEAT -> {
				if (subTick >= subDuration) {
					stop(l);
					Room6.returnToIdleAfterDefeat(l);
				}
			}
		}

		if (subTick % 4 == 0) syncAll(l);
	}

	private static String prettyVadimLine(String raw) {
		return raw.replace("~", " ");
	}

	private static double gradeWeight(int g) {
		return switch (g) {
			case GRADE_COLD -> 1.0;
			case GRADE_GOOD -> 0.80;
			case GRADE_OK -> 0.50;
			default -> 0.0;
		};
	}

	private static void recalcTeamAcc() {
		double sum = 0;
		int cnt = 0;
		for (int[] row : grades) {
			for (int g : row) {
				if (g != GRADE_NONE) {
					sum += gradeWeight(g);
					cnt++;
				}
			}
		}
		teamAcc = cnt == 0 ? 0.33f : (float) (sum / cnt);
	}

	private static boolean dispatchToNextJudge(ServerLevel l) {
		MinecraftServer server = l.getServer();
		ServerPlayer judge = null;
		for (UUID id : new ArrayList<>(judgeClients.keySet())) {
			if (triedJudges.contains(id)) continue;
			ServerPlayer sp = server.getPlayerList().getPlayer(id);
			if (sp == null) { judgeClients.remove(id); continue; }
			if (ServerPlayNetworking.canSend(sp, HubPayloads.Room6JudgeRelay.TYPE)) {
				judge = sp;
				triedJudges.add(id);
				break;
			}
		}
		if (judge == null) return false;

		StringBuilder vv = new StringBuilder();
		for (int i = 0; i < currentVadimVerse.length; i++) {
			if (i > 0) vv.append(" / ");
			vv.append(prettyVadimLine(currentVadimVerse[i]));
		}
		String vadimVerse = vv.toString();
		int totalPlayers = rosterNames.size();
		for (int i = 0; i < totalPlayers; i++) {
			String name = rosterNames.get(i);
			String rhymes = i < turnRhymes.size() ? String.join(", ", turnRhymes.get(i)) : "";
			UploadClip clip = uploads.get(i);
			byte[] data = clip != null ? clip.join() : new byte[0];
			float speech = clip != null ? clip.speechRatio : 0f;
			float rhythm = clip != null ? clip.rhythmScore : 0f;
			String tr = (clip != null && clip.transcript != null && !clip.transcript.equals("__NO_VOSK__")) ? clip.transcript : "";
			int chunkSize = 16384;
			int totalChunks = Math.max(1, (data.length + chunkSize - 1) / chunkSize);
			for (int c = 0; c < totalChunks; c++) {
				int off = c * chunkSize;
				int len = Math.min(chunkSize, Math.max(0, data.length - off));
				byte[] slice = new byte[len];
				if (len > 0) System.arraycopy(data, off, slice, 0, len);
				ServerPlayNetworking.send(judge, new HubPayloads.Room6JudgeRelay(
						roundNum, i, totalPlayers, name, rhymes, vadimVerse, speech, rhythm, c == 0 ? tr : "", c, totalChunks, slice));
			}
		}
		return true;
	}

	private static String normWord(String s) {
		return s == null ? "" : s.trim().toLowerCase(java.util.Locale.ROOT).replace('ё', 'е').replaceAll("[^а-яa-z]", "");
	}

	/**
	 * Строгий локальный судья (максимальная сложность Босс Тир 5 + анти-халтура по свободной расшифровке Vosk):
	 * - Требует >= 72% командного качества И минимум >= 45% у каждого участника (один халтурщик топит раунд!).
	 * - Проверяет, что игрок реально зачитывал русские строки (уникальные слова до рифмы в >= 2–3 строках),
	 *   а не просто молчал/мычал и вкидывал последнее слово в конце.
	 */
	private static void finishLocalJudge(ServerLevel l) {
		recalcTeamAcc();
		String bestName = rosterNames.isEmpty() ? "MC" : rosterNames.get(0);
		String worstName = bestName;
		double bestEff = -1.0, worstEff = 999.0;
		int worstIdx = 0;
		String worstReason = "";
		double effSum = 0.0;
		StringBuilder statsLine = new StringBuilder();

		for (int i = 0; i < rosterNames.size(); i++) {
			String nm = rosterNames.get(i);
			int hits = 0;
			double lineSum = 0;
			for (int li = 0; li < 4; li++) {
				int g = (i < grades.length) ? grades[i][li] : GRADE_MISS;
				if (g >= GRADE_OK) hits++;
				lineSum += gradeWeight(g);
			}
			double lineAcc = lineSum / 4.0;
			UploadClip c = uploads.get(i);
			float sp = c != null ? c.speechRatio : 0f;
			float rh = c != null ? c.rhythmScore : 0f;
			String tr = c != null && c.transcript != null ? c.transcript : "";
			boolean hasVoskTr = c != null && !tr.equals("__NO_VOSK__");

			// Считаем реальные уникальные слова до целевых рифм в 4 строках свободной расшифровки Vosk!
			Set<String> targetNorm = new HashSet<>();
			if (i < turnRhymes.size()) {
				for (String tw : turnRhymes.get(i)) targetNorm.add(normWord(tw));
			}
			Set<String> uniqueLead = new HashSet<>();
			int leadLines = 0;
			if (hasVoskTr && !tr.isEmpty()) {
				String[] parts = tr.split("/");
				for (String part : parts) {
					int lineWords = 0;
					for (String raw : part.trim().split("\\s+")) {
						String nw = normWord(raw);
						if (nw.length() < 2 || FILLER_WORDS.contains(nw) || targetNorm.contains(nw)) continue;
						lineWords++;
						if (nw.length() >= 3) uniqueLead.add(nw);
					}
					if (lineWords >= 2) leadLines++;
				}
			}

			double mult = 1.0;
			String reason = "";
			if (c != null && hits == 0 && sp < 0.08f) {
				mult = 0.25;
				reason = "промолчал в микрофон";
			} else if (c != null && sp < 0.10f && leadLines == 0) {
				mult = 0.65;
				reason = "почти молчал до последнего слова";
			}

			double eff = lineAcc * mult;
			effSum += eff;
			VadimNaTrone.LOG.info("[room6-judge] R{} {}: hits={}/4 lineAcc={}%, speech={}%, rhythm={}%, uniqWords={}, leadLines={}/4, mult={}, eff={}%, tr=«{}»",
					roundNum, nm, hits, Math.round(lineAcc * 100), Math.round(sp * 100), Math.round(rh),
					uniqueLead.size(), leadLines, mult, Math.round(eff * 100), tr);

			if (!statsLine.isEmpty()) statsLine.append(" · ");
			statsLine.append(nm).append(" (").append(hits).append("/4, ").append(Math.round(eff * 100)).append("%)");
			if (eff > bestEff) { bestEff = eff; bestName = nm; }
			if (eff < worstEff) { worstEff = eff; worstName = nm; worstIdx = i; worstReason = reason; }
		}

		double teamEff = rosterNames.isEmpty() ? 0.0 : (effSum / rosterNames.size());
		teamAcc = (float) Math.max(0.0, Math.min(1.0, teamEff));
		boolean teamWon = teamEff >= BOSS_WIN_THRESHOLD && worstEff >= BOSS_MIN_PLAYER_FLOOR;

		List<String> missed = new ArrayList<>();
		if (worstIdx < grades.length && worstIdx < turnRhymes.size()) {
			for (int li = 0; li < 4; li++) {
				if (grades[worstIdx][li] <= GRADE_MISS) missed.add(turnRhymes.get(worstIdx)[li]);
			}
		}
		String roast;
		if (teamWon) {
			roast = "Вадим, тебя только что переехали на твоей же сцене (" + statsLine + ") — слазь с трона!";
		} else if (!worstReason.isEmpty()) {
			roast = worstReason + " (" + statsLine + ")";
		} else if (!missed.isEmpty()) {
			roast = "мимо рифм «" + String.join("», «", missed.subList(0, Math.min(2, missed.size()))) + "» (" + statsLine + ")";
		} else {
			roast = "не дотянул до 7.5/10 против Вадима (" + statsLine + ")";
		}
		String comment = teamWon ? "Зал ревёт — выбили выше 7.5 и разнесли Вадима! " + statsLine : roast;
		int vScore10 = 70;
		int rawT10 = (int) (Math.round(teamEff * 20.0) * 5L);
		int tScore10 = teamWon ? Math.max(75, Math.min(100, rawT10)) : Math.max(10, Math.min(70, rawT10));
		applyVerdict(l, teamWon, bestName, worstName, comment, roast, false, tScore10, vScore10);
	}

	/** Форматирует оценку (поддерживает и десятые 75 -> "7.5", и старые целые 7 -> "7"). */
	private static String formatScore(int raw) {
		int s10 = raw <= 10 ? raw * 10 : raw;
		int whole = s10 / 10;
		int frac = Math.abs(s10 % 10);
		return frac == 0 ? String.valueOf(whole) : (whole + "." + frac);
	}

	private static String trimHud(String s, int max) {
		if (s == null) return "";
		String clean = s.replace('\r', ' ').replace('\n', ' ').trim();
		return clean.length() > max ? clean.substring(0, max - 1) + "…" : clean;
	}

	private static void applyVerdict(ServerLevel l, boolean teamWon, String mvp, String worst,
			String comment, String roast, boolean aiJudge, int teamScore, int vadimScore) {
		subPhase = SUB_VERDICT;
		subTick = 0;
		subDuration = VERDICT_TICKS;
		verdictWinner = teamWon ? 1 : 2;
		verdictMvp = mvp != null ? mvp : "";
		verdictWorst = worst != null && !worst.isEmpty() ? worst : (rosterNames.isEmpty() ? "MC" : rosterNames.get(0));

		String tStr = formatScore(teamScore);
		String vStr = formatScore(vadimScore);
		String cleanRoast = trimHud(roast, 210);
		String cleanComment = trimHud(comment, 220);

		if (teamWon) {
			teamPts++;
			Room6.setBossAndCrowd(VadimBossEntity.POSE_IDLE, CrowdMemberEntity.MOOD_HYPE);
			Room6Lights.burstStageFx(l, 70, 45);
			l.sendParticles(ParticleTypes.TOTEM_OF_UNDYING, Room6Arena.CX + 0.5, Room6Arena.FLOOR + 3.5, Room6Arena.CZ + 2.5, 45, 3.5, 1.5, 2.5, 0.2);
			Room6.soundAllPublic(l, ModSounds.ROOM6_BOOM, 1.1f);
			Room6.soundAllPublic(l, SoundEvents.PLAYER_LEVELUP, 1.15f);
		} else {
			vadimPts++;
			failCounts.merge(verdictWorst, 1, Integer::sum);
			Room6.setBossAndCrowd(VadimBossEntity.POSE_RAGE, CrowdMemberEntity.MOOD_STILL);
			Room6Lights.burstStageFx(l, 0, 30);
			l.sendParticles(new DustParticleOptions(0xDC2626, 1.8f), Room6Arena.VADIM_POS.x, Room6Arena.VADIM_POS.y + 1.5, Room6Arena.VADIM_POS.z, 35, 1.5, 1.0, 1.5, 0.08);
			Room6.soundAllPublic(l, ModSounds.ROOM6_BOOM, 0.85f);
			Room6.soundAllPublic(l, SoundEvents.VILLAGER_NO, 0.75f);
		}

		// На карточку ПЕРЕД ЛИЦОМ отправляем и оценку, и прожарку, и анализ судьи в его стиле (3 строки через \n)!
		String scoreLine = "ОЦЕНКА СУДЬИ: КОМАНДА " + tStr + "/10  vs  ВАДИМ " + vStr + "/10";
		String topBlock = !cleanRoast.isEmpty() ? cleanRoast : cleanComment;
		String analysisBlock = (!cleanComment.isEmpty() && !cleanComment.equals(topBlock)) ? cleanComment : "";
		String combined = scoreLine + "\n" + topBlock + (analysisBlock.isEmpty() ? "" : ("\n" + analysisBlock));
		verdictComment = combined.length() > 740 ? combined.substring(0, 740) : combined;

		// Печатаем полный судейский разбор в чат всем игрокам в Клубе!
		String tag = aiJudge ? "[СУДЬЯ · РАУНД " : "[СУДЬЯ (Vosk) · РАУНД ";
		Component header = Component.literal(tag + roundNum + "/" + MAX_ROUNDS + "] ")
				.withStyle(ChatFormatting.GOLD, ChatFormatting.BOLD)
				.append(Component.literal("Команда " + tStr + "/10 vs Вадим " + vStr + "/10 → ")
						.withStyle(ChatFormatting.WHITE))
				.append(Component.literal(teamWon ? "РАУНД ЗА ВАМИ!" : "ВАДИМ ЗАБРАЛ!")
						.withStyle(teamWon ? ChatFormatting.AQUA : ChatFormatting.RED, ChatFormatting.BOLD));
		Component lineComment = (comment != null && !comment.isEmpty())
				? Component.literal("» Анализ судьи: ").withStyle(ChatFormatting.YELLOW)
						.append(Component.literal(comment).withStyle(ChatFormatting.WHITE))
				: null;
		Component lineRoast = (roast != null && !roast.isEmpty() && !roast.equals(comment))
				? Component.literal(teamWon ? "» Прожарка Вадима: " : ("» Разнос (" + verdictWorst + "): "))
						.withStyle(teamWon ? ChatFormatting.GOLD : ChatFormatting.RED, ChatFormatting.BOLD)
						.append(Component.literal(roast).withStyle(teamWon ? ChatFormatting.AQUA : ChatFormatting.LIGHT_PURPLE))
				: null;
		for (ServerPlayer sp : Room6.playersInRoom6(l)) {
			sp.displayClientMessage(header, false);
			if (lineRoast != null) sp.displayClientMessage(lineRoast, false);
			if (lineComment != null) sp.displayClientMessage(lineComment, false);
		}
		syncAll(l);
	}

	private static String mostFrequentFailer() {
		String worst = verdictWorst;
		int max = -1;
		for (var e : failCounts.entrySet()) {
			if (e.getValue() > max) { max = e.getValue(); worst = e.getKey(); }
		}
		return worst.isEmpty() && !rosterNames.isEmpty() ? rosterNames.get(0) : worst;
	}

	private static void showVadimBubble(ServerLevel l, String line) {
		clearBubble();
		Display.TextDisplay t = EntityType.TEXT_DISPLAY.create(l, EntitySpawnReason.TRIGGERED);
		if (t == null) return;
		t.setPos(Room6Arena.VADIM_POS.x, Room6Arena.VADIM_POS.y + 2.75, Room6Arena.VADIM_POS.z + 0.25);
		t.setBillboardConstraints(Display.BillboardConstraints.VERTICAL);
		t.setBrightnessOverride(Brightness.FULL_BRIGHT);
		t.setBackgroundColor(0xDD1C070E);
		t.setLineWidth(210);
		t.setTransformation(new Transformation(null, null, new Vector3f(1.05f), null));
		t.setText(Component.literal("MC ВАДИМ\n").withStyle(ChatFormatting.RED, ChatFormatting.BOLD)
				.append(Component.literal("«" + line + "»").withStyle(ChatFormatting.WHITE)));
		t.addTag(Room6.TAG);
		l.addFreshEntity(t);
		vadimBubble = t;
	}

	private static void clearBubble() {
		if (vadimBubble != null && !vadimBubble.isRemoved()) vadimBubble.discard();
		vadimBubble = null;
	}

	public static void syncAll(ServerLevel l) {
		boolean judgeOn = hasOnlineJudge(l.getServer());
		String rosterStr = String.join("|", rosterNames);
		String vadimStr = String.join("|", currentVadimVerse);

		StringBuilder rhymesSb = new StringBuilder();
		for (int i = 0; i < turnRhymes.size(); i++) {
			if (i > 0) rhymesSb.append('|');
			rhymesSb.append(String.join(",", turnRhymes.get(i)));
		}
		StringBuilder gradesSb = new StringBuilder();
		for (int i = 0; i < grades.length; i++) {
			if (i > 0) gradesSb.append('|');
			for (int j = 0; j < 4; j++) {
				if (j > 0) gradesSb.append(',');
				gradesSb.append(grades[i][j]);
			}
		}

		String activeName = subPhase == SUB_VADIM ? "MC ВАДИМ"
				: (subPhase == SUB_PLAYER_TURN && turnIndex < rosterNames.size() ? rosterNames.get(turnIndex) : "");
		UUID activeId = (subPhase == SUB_PLAYER_TURN && turnIndex < rosterIds.size()) ? rosterIds.get(turnIndex) : null;
		double rBeat = currentRoundBeat();

		for (ServerPlayer p : Room6.playersInRoom6(l)) {
			if (!ServerPlayNetworking.canSend(p, HubPayloads.Room6BattleState.TYPE)) continue;
			boolean yourTurn = activeId != null && activeId.equals(p.getUUID());
			ServerPlayNetworking.send(p, new HubPayloads.Room6BattleState(
					subPhase, roundNum, MAX_ROUNDS, teamPts, vadimPts,
					currentBeat.id(), rBeat, subTick, subDuration, turnIndex, activeName, yourTurn,
					rosterStr, vadimStr, rhymesSb.toString(), gradesSb.toString(), teamAcc,
					verdictWinner, verdictMvp, verdictWorst, verdictComment, judgeOn));
		}
	}

	public static String debug(MinecraftServer server) {
		return "Battle: sub=" + subPhase + " R" + roundNum + "/" + MAX_ROUNDS + " beat=" + currentBeat.label()
				+ " score=" + teamPts + ":" + vadimPts + " acc=" + Math.round(teamAcc * 100) + "%";
	}
}
