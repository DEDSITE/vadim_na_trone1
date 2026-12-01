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
 * Построен по механике референса FreestyleBattle:
 * - Единый бит 18.ogg: 99.89 BPM (1 доля = 12 тиков, 1 строка / 4 доли = 48 тиков ≈ 2.40 с).
 * - Реальная база русских рифм из FreestyleBattle (data/vadim_na_trone/room6_rhymes_ru.txt):
 *   каждому участнику в каждом раунде выдаются 2 свежие рифмовые пары = 4 целевые рифмы.
 * - Все участники (2 в тесте вдвоём или 3 в полной пати) видны одновременно в общем ShowHud!
 * - Локальный Vosk на клиенте активного MC в реальном времени оценивает каждую из 4 строк
 *   (4 = COLD, 3 = ХОЛОДНО, 2 = ПРОХЛАДНО, 1 = МИМО) и шлёт Room6LineGrade — все игроки
 *   мгновенно видят оценки и движение общего термометра COLD/HOT!
 * - По итогам раунда: +1 балл команде или Вадиму; при проигрыше — «Игрок <Ник> оч хуёво сделал».
 * - 3 раунда (победа при 2 баллах / по итогу 3 раундов). Победа → Вадим падает → «ВЫЙДЕТ ТОЛЬКО ОДИН»!
 */
public final class Room6Battle {
	public static final int SUB_NONE = 0;
	public static final int SUB_COUNTIN = 1; // Заставка VS + отсчёт 3..2..1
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

	public static final int MAX_ROUNDS = 3;
	public static final int WIN_POINTS = 2;   // 2 из 3 раундов (BO3 = ровно до 3 раундов!)
	public static final int TICKS_PER_LINE = 48; // 4 доли @ 99.89 BPM
	public static final int COUNTIN_TICKS = 60;  // 3.0 с заставка VS + отсчёт 3-2-1
	public static final int VADIM_TICKS = TICKS_PER_LINE * 4;     // 192 т (4 строки Вадима)
	public static final int TURN_LEAD_TICKS = 24;                 // 1.2 с на передачу микрофона
	public static final int TURN_TICKS = TURN_LEAD_TICKS + TICKS_PER_LINE * 4; // 216 т (4 рифмы MC)
	public static final int VERDICT_TICKS = 140;                  // 7.0 с показ вердикта
	public static final int DEFEAT_TICKS = 150;                   // 7.5 с экран поражения

	private static final String[][] VADIM_VERSES = {
			{
					"Вы пришли в мой клуб — тут Вадим на троне,",
					"А вы как два рачка на моём микрофоне!",
					"На стульях тряслись, от ракет убегали —",
					"Ну давай, покажи, чё вы там начитали!"
			},
			{
					"Тимофей в баре ржёт, Говнозавр в шоке,",
					"Вы копали говно, а теперь тут на блоке!",
					"В казино всё слили, заложили штаны —",
					"Против трона Вадима вы вообще не нужны!"
			},
			{
					"Хватит, блять, орать! Это мой, сука, зал!",
					"Вы кто вообще такие, кто вас сюда звал?!",
					"Платиновый диск — все три копии маме,",
					"А вас закопаю прямо в этой яме!"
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

	/** Онлайн-клиенты с ключом ИИ-судьи (опционально, поверх Vosk!). */
	private static final Map<UUID, String> judgeClients = new LinkedHashMap<>();

	private static int subPhase = SUB_NONE;
	private static int roundNum = 0;
	private static int teamPts = 0;
	private static int vadimPts = 0;
	private static int subTick = 0;
	private static int subDuration = 0;
	private static int turnIndex = 0;

	private static final List<UUID> rosterIds = new ArrayList<>();
	private static final List<String> rosterNames = new ArrayList<>();
	private static final List<String[]> turnRhymes = new ArrayList<>(); // по 4 слова на каждого MC
	private static int[][] grades = new int[0][0];                      // [mcIdx][0..3]
	private static float teamAcc = 0.33f;                               // 0..1 для термометра ShowHud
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

	private Room6Battle() {}

	public static boolean isActive() { return subPhase != SUB_NONE; }
	public static int subPhase() { return subPhase; }
	public static int verdictWinner() { return verdictWinner; }
	public static UUID activeMcUuid() {
		return (subPhase == SUB_PLAYER_TURN && turnIndex >= 0 && turnIndex < rosterIds.size()) ? rosterIds.get(turnIndex) : null;
	}
	public static boolean hasOnlineJudge(MinecraftServer server) {
		judgeClients.keySet().removeIf(id -> server.getPlayerList().getPlayer(id) == null);
		return !judgeClients.isEmpty();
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
					String body = bar >= 0 ? line.substring(bar + 1).trim() : line;
					List<String> words = new ArrayList<>();
					for (String raw : body.split("\\s+")) {
						String clean = raw.replace("*", "").trim();
						if (clean.length() >= 3 && clean.length() <= 11 && !clean.contains("-")) {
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

		// Мгновенная оценка строки от локального Vosk / ритма (синхронизируется ВСЕМ в клубе!)
		ServerPlayNetworking.registerGlobalReceiver(HubPayloads.Room6LineGrade.TYPE, (payload, ctx) -> {
			ctx.server().execute(() -> {
				if (subPhase != SUB_PLAYER_TURN && subPhase != SUB_JUDGING) return;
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
						Room6Lights.burstStageFx(l, 12, 0);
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
				clip.chunks.put(payload.chunkIdx(), payload.data());
			});
		});

		ServerPlayNetworking.registerGlobalReceiver(HubPayloads.Room6JudgeVerdict.TYPE, (payload, ctx) -> {
			ctx.server().execute(() -> {
				if (subPhase != SUB_JUDGING || payload.roundNum() != roundNum) return;
				ServerLevel l = Places.rooms(ctx.server());
				if (l == null) return;
				if (!payload.ok()) {
					if (!dispatchToNextJudge(l)) finishLocalJudge(l);
					return;
				}
				applyVerdict(l, payload.teamWon(), payload.mvpName(), payload.worstName(), payload.comment(), payload.roast());
			});
		});
	}

	public static void startMatch(ServerLevel l) {
		startMatch(l, Room6.alivePlayers(l));
	}

	/** Старт нового 3-раундового баттла (работает и на 2 игроках в тесте, и на 3 в полной пати!). */
	public static void startMatch(ServerLevel l, List<ServerPlayer> orderedPlayers) {
		List<ServerPlayer> alive = (orderedPlayers != null && !orderedPlayers.isEmpty()) ? orderedPlayers : Room6.alivePlayers(l);
		if (alive.isEmpty()) return;
		teamPts = 0;
		vadimPts = 0;
		roundNum = 0;
		failCounts.clear();
		usedWords.clear();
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

	public static void stop(ServerLevel l) {
		subPhase = SUB_NONE;
		subTick = 0;
		verdictWinner = 0;
		clearBubble();
		if (l != null) syncAll(l);
	}

	private static void startNextRound(ServerLevel l) {
		roundNum++;
		uploads.clear();
		triedJudges.clear();
		relaySent = false;
		judgeWaitTicks = 0;
		verdictWinner = 0;
		verdictMvp = "";
		verdictWorst = "";
		verdictComment = "";
		currentVadimVerse = VADIM_VERSES[(roundNum - 1) % VADIM_VERSES.length];

		// Выдаём КАЖДОМУ MC (2 или 3 игрока) по 4 свежие рифмы (2 рифмовые пары из FreestyleBattle)!
		turnRhymes.clear();
		grades = new int[rosterNames.size()][4];
		teamAcc = 0.33f;
		for (int i = 0; i < rosterNames.size(); i++) {
			turnRhymes.add(pick4Rhymes());
		}

		subPhase = SUB_COUNTIN;
		subTick = 0;
		subDuration = COUNTIN_TICKS;
		turnIndex = 0;
		clearBubble();
		Room6.setBossAndCrowd(VadimBossEntity.POSE_IDLE, CrowdMemberEntity.MOOD_GROOVE);
		Room6.soundAllPublic(l, SoundEvents.NOTE_BLOCK_HAT.value(), 1.1f);
		syncAll(l);
	}

	public static void tick(ServerLevel l) {
		if (subPhase == SUB_NONE) return;
		List<ServerPlayer> here = Room6.playersInRoom6(l);
		if (here.isEmpty()) { stop(l); return; }

		subTick++;

		switch (subPhase) {
			case SUB_COUNTIN -> {
				if (subTick == 24 || subTick == 36 || subTick == 48) {
					Room6.soundAllPublic(l, SoundEvents.NOTE_BLOCK_HAT.value(), 1.25f);
				}
				if (subTick >= subDuration) {
					subPhase = SUB_VADIM;
					subTick = 0;
					subDuration = VADIM_TICKS;
					int pose = teamPts >= 1 ? VadimBossEntity.POSE_RAGE : VadimBossEntity.POSE_RAP;
					Room6.setBossAndCrowd(pose, CrowdMemberEntity.MOOD_HYPE);
					Room6Lights.burstStageFx(l, 24, 24);
					showVadimBubble(l, currentVadimVerse[0]);
					Room6.soundAllPublic(l, SoundEvents.NOTE_BLOCK_BASEDRUM.value(), 0.9f);
					syncAll(l);
				}
			}
			case SUB_VADIM -> {
				int lineIdx = Math.min(3, subTick / TICKS_PER_LINE);
				if (subTick % TICKS_PER_LINE == 0 && subTick < subDuration) {
					showVadimBubble(l, currentVadimVerse[lineIdx]);
					Room6.soundAllPublic(l, SoundEvents.NOTE_BLOCK_SNARE.value(), 0.95f);
					syncAll(l);
				}
				if (subTick >= subDuration) {
					clearBubble();
					turnIndex = 0;
					beginPlayerTurn(l);
				}
			}
			case SUB_PLAYER_TURN -> {
				if (subTick % 5 == 0 && turnIndex < rosterIds.size()) {
					ServerPlayer active = l.getServer().getPlayerList().getPlayer(rosterIds.get(turnIndex));
					if (active != null && Room6.in(active)) {
						l.sendParticles(new DustParticleOptions(0x38BDF8, 1.35f),
								active.getX(), active.getY() + 2.35, active.getZ(), 5, 0.35, 0.15, 0.35, 0.02);
					}
				}
				if (subTick == TURN_LEAD_TICKS) {
					Room6.soundAllPublic(l, SoundEvents.NOTE_BLOCK_BELL.value(), 1.3f);
				}
				// Если строка истекла (с запасом 10 тиков на задержку Vosk), а оценки нет — ставим МИМО
				int lt = subTick - TURN_LEAD_TICKS;
				for (int li = 0; li < 4; li++) {
					if (lt > (li + 1) * TICKS_PER_LINE + 10 && grades[turnIndex][li] == GRADE_NONE) {
						grades[turnIndex][li] = GRADE_MISS;
						recalcTeamAcc();
						syncAll(l);
					}
				}
				if (subTick >= subDuration) {
					for (int li = 0; li < 4; li++) {
						if (grades[turnIndex][li] == GRADE_NONE) grades[turnIndex][li] = GRADE_MISS;
					}
					recalcTeamAcc();
					turnIndex++;
					if (turnIndex < rosterNames.size()) {
						beginPlayerTurn(l);
					} else {
						subPhase = SUB_JUDGING;
						subTick = 0;
						subDuration = 260;
						relaySent = false;
						judgeWaitTicks = 0;
						Room6.setBossAndCrowd(VadimBossEntity.POSE_IDLE, CrowdMemberEntity.MOOD_GROOVE);
						Room6.soundAllPublic(l, ModSounds.ROOM6_DRUMROLL, 1.0f);
						syncAll(l);
					}
				}
			}
			case SUB_JUDGING -> {
				judgeWaitTicks++;
				boolean allArrived = uploads.size() >= rosterNames.size()
						&& uploads.values().stream().allMatch(UploadClip::complete);
				if (!relaySent && (allArrived || judgeWaitTicks >= 24)) {
					relaySent = true;
					if (!dispatchToNextJudge(l)) {
						// Держим интригу барабанной дроби ~1.8 сек, потом выносим вердикт по Vosk-оценкам!
						judgeWaitTicks = 225;
					}
				}
				if (relaySent && judgeWaitTicks >= 255) {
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
						verdictComment = "Вадим забрал баттл " + vadimPts + " : " + teamPts + "! Вставайте к микрофонам для реванша.";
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

	private static void beginPlayerTurn(ServerLevel l) {
		subPhase = SUB_PLAYER_TURN;
		subTick = 0;
		subDuration = TURN_TICKS;
		Room6.setBossAndCrowd(VadimBossEntity.POSE_IDLE, CrowdMemberEntity.MOOD_HYPE);
		Room6.soundAllPublic(l, SoundEvents.NOTE_BLOCK_PLING.value(), 1.2f);
		syncAll(l);
	}

	private static double gradeWeight(int g) {
		return switch (g) {
			case GRADE_COLD -> 1.0;
			case GRADE_GOOD -> 0.84;
			case GRADE_OK -> 0.60;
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

		String vadimVerse = String.join(" / ", currentVadimVerse);
		int totalPlayers = rosterNames.size();
		for (int i = 0; i < totalPlayers; i++) {
			String name = rosterNames.get(i);
			String rhymes = i < turnRhymes.size() ? String.join(", ", turnRhymes.get(i)) : "";
			UploadClip clip = uploads.get(i);
			byte[] data = clip != null ? clip.join() : new byte[0];
			float speech = clip != null ? clip.speechRatio : 0f;
			float rhythm = clip != null ? clip.rhythmScore : 0f;
			int chunkSize = 16384;
			int totalChunks = Math.max(1, (data.length + chunkSize - 1) / chunkSize);
			for (int c = 0; c < totalChunks; c++) {
				int off = c * chunkSize;
				int len = Math.min(chunkSize, Math.max(0, data.length - off));
				byte[] slice = new byte[len];
				if (len > 0) System.arraycopy(data, off, slice, 0, len);
				ServerPlayNetworking.send(judge, new HubPayloads.Room6JudgeRelay(
						roundNum, i, totalPlayers, name, rhymes, vadimVerse, speech, rhythm, c, totalChunks, slice));
			}
		}
		return true;
	}

	/** Локальный судья на базе реальных попаданий в 4 рифмы (Vosk) + активности речи. */
	private static void finishLocalJudge(ServerLevel l) {
		recalcTeamAcc();
		String bestName = rosterNames.isEmpty() ? "MC" : rosterNames.get(0);
		String worstName = bestName;
		double bestVal = -1, worstVal = 999;
		int worstIdx = 0;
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
			double voskScore = (lineSum / 4.0) * 100.0;
			UploadClip c = uploads.get(i);
			float sp = c != null ? c.speechRatio : 0f;
			float rh = c != null ? c.rhythmScore : 0f;
			// Главный вес — реальные попадания в 4 рифмы через Vosk (80%) + ритм/голос (20%)
			double total = voskScore * 0.80 + (Math.min(100.0, sp * 110.0) * 0.5 + rh * 0.5) * 0.20;
			if (!statsLine.isEmpty()) statsLine.append(" · ");
			statsLine.append(nm).append(" (").append(hits).append("/4)");
			if (total > bestVal) { bestVal = total; bestName = nm; }
			if (total < worstVal) { worstVal = total; worstName = nm; worstIdx = i; }
		}

		boolean teamWon = teamAcc >= 0.45f; // порог: в среднем ~2+ попадания из 4 рифм на человека -> победа!
		List<String> missed = new ArrayList<>();
		if (worstIdx < grades.length && worstIdx < turnRhymes.size()) {
			for (int li = 0; li < 4; li++) {
				if (grades[worstIdx][li] <= GRADE_MISS) missed.add(turnRhymes.get(worstIdx)[li]);
			}
		}
		String roast = missed.isEmpty()
				? "едва дотянул рифмы, Вадим перекричал зал (" + statsLine + ")"
				: "мимо рифм «" + String.join("», «", missed.subList(0, Math.min(2, missed.size()))) + "» (" + statsLine + ")";
		String comment = teamWon
				? "Разнесли сцену! " + statsLine
				: roast;
		applyVerdict(l, teamWon, bestName, worstName, comment, roast);
	}

	private static void applyVerdict(ServerLevel l, boolean teamWon, String mvp, String worst, String comment, String roast) {
		subPhase = SUB_VERDICT;
		subTick = 0;
		subDuration = VERDICT_TICKS;
		verdictWinner = teamWon ? 1 : 2;
		verdictMvp = mvp != null ? mvp : "";
		verdictWorst = worst != null && !worst.isEmpty() ? worst : (rosterNames.isEmpty() ? "MC" : rosterNames.get(0));

		if (teamWon) {
			teamPts++;
			verdictComment = comment;
			Room6.setBossAndCrowd(VadimBossEntity.POSE_IDLE, CrowdMemberEntity.MOOD_HYPE);
			Room6Lights.burstStageFx(l, 70, 45);
			l.sendParticles(ParticleTypes.TOTEM_OF_UNDYING, Room6Arena.CX + 0.5, Room6Arena.FLOOR + 3.5, Room6Arena.CZ + 2.5, 45, 3.5, 1.5, 2.5, 0.2);
			Room6.soundAllPublic(l, ModSounds.ROOM6_BOOM, 1.1f);
			Room6.soundAllPublic(l, SoundEvents.PLAYER_LEVELUP, 1.15f);
		} else {
			vadimPts++;
			failCounts.merge(verdictWorst, 1, Integer::sum);
			verdictComment = (roast != null && !roast.isEmpty()) ? roast : comment;
			Room6.setBossAndCrowd(VadimBossEntity.POSE_RAGE, CrowdMemberEntity.MOOD_STILL);
			Room6Lights.burstStageFx(l, 0, 30);
			l.sendParticles(new DustParticleOptions(0xDC2626, 1.8f), Room6Arena.VADIM_POS.x, Room6Arena.VADIM_POS.y + 1.5, Room6Arena.VADIM_POS.z, 35, 1.5, 1.0, 1.5, 0.08);
			Room6.soundAllPublic(l, ModSounds.ROOM6_BOOM, 0.85f);
			Room6.soundAllPublic(l, SoundEvents.VILLAGER_NO, 0.75f);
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

		for (ServerPlayer p : Room6.playersInRoom6(l)) {
			if (!ServerPlayNetworking.canSend(p, HubPayloads.Room6BattleState.TYPE)) continue;
			boolean yourTurn = activeId != null && activeId.equals(p.getUUID()) && subTick >= TURN_LEAD_TICKS;
			ServerPlayNetworking.send(p, new HubPayloads.Room6BattleState(
					subPhase, roundNum, MAX_ROUNDS, teamPts, vadimPts,
					subTick, subDuration, turnIndex, activeName, yourTurn,
					rosterStr, vadimStr, rhymesSb.toString(), gradesSb.toString(), teamAcc,
					verdictWinner, verdictMvp, verdictWorst, verdictComment, judgeOn));
		}
	}

	public static String debug(MinecraftServer server) {
		return "Battle: sub=" + subPhase + " R" + roundNum + "/" + MAX_ROUNDS + " score=" + teamPts + ":" + vadimPts
				+ " acc=" + Math.round(teamAcc * 100) + "% onlineJudges=" + judgeClients.size();
	}
}
