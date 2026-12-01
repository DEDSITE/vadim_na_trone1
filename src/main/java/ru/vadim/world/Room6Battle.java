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
import ru.vadim.entity.CrowdMemberEntity;
import ru.vadim.entity.VadimBossEntity;
import ru.vadim.net.HubPayloads;
import ru.vadim.sound.ModSounds;

import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.UUID;

/**
 * Серверный движок рэп-баттла 3 MC vs Вадим (до 3 баллов — BO5) в Комнате 6 «Клуб ТРОН».
 *
 * Единый постоянный бит: 99.89 BPM (1 доля = 12 тиков, 1 строка / 4 доли = 48 тиков = 2.4 с).
 * Внутри каждого раунда:
 *   1. Отсчёт 4 доли (48 т)
 *   2. Куплет MC Вадима — 4 строки (192 т) с комикс-бабблом прямо над головой босса!
 *   3. По очереди читают все MC команды: Игрок 1 → Игрок 2 → Игрок 3 (по 4 строки = 192 т + 24 т смена)
 *   4. Барабанная дробь → сервер пересылает записи ЛЮБОМУ клиенту с ключом ИИ-судьи (не важно, кто хост!),
 *      либо судит встроенным оффлайн-судьёй по активности микрофона и ритму!
 *   5. Вердикт (+1 балл Команде или Вадиму); при проигрыше раунда — «Игрок <Ник> оч хуёво сделал» + прожар!
 * Первый, кто набирает 3 балла, выигрывает (победа команды → Вадим падает → дверь «ВЫЙДЕТ ТОЛЬКО ОДИН»!).
 */
public final class Room6Battle {
	public static final int SUB_NONE = 0;
	public static final int SUB_COUNTIN = 1;
	public static final int SUB_VADIM = 2;
	public static final int SUB_PLAYER_TURN = 3;
	public static final int SUB_JUDGING = 4;
	public static final int SUB_VERDICT = 5;
	public static final int SUB_DEFEAT = 6;

	public static final int WIN_POINTS = 3;
	public static final int TICKS_PER_LINE = 48; // 4 доли @ 99.89 BPM ≈ 2.40 с
	public static final int COUNTIN_TICKS = 48;
	public static final int VADIM_TICKS = TICKS_PER_LINE * 4;     // 192 т
	public static final int TURN_LEAD_TICKS = 24;                 // 1.2 с на передачу микрофона
	public static final int TURN_TICKS = TURN_LEAD_TICKS + TICKS_PER_LINE * 4; // 216 т
	public static final int VERDICT_TICKS = 150;                  // 7.5 с показ вердикта
	public static final int DEFEAT_TICKS = 160;                   // 8 с экран поражения

	private static final String[][] VADIM_VERSES = {
			{
					"Вы пришли в мой клуб — тут Вадим на троне,",
					"А вы как три рачка на моём микрофоне!",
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
					"Щас закрою вас тут, как в четвёртом том раунде —",
					"Вы сдохнете прямо на этом саундграунде!"
			},
			{
					"Разлучник в бэкрумсах догнать вас не смог,",
					"Но сегодня на бите я сотру вас в порошок!",
					"Платиновый диск — все три копии маме,",
					"А вас закопаю прямо в этой яме!"
			},
			{
					"Последний шанс, пацаны, — микрофон дрожит,",
					"От моего флоу у вас крыша летит!",
					"Я царь андеграунда, я бог этих стен —",
					"Сдавайтесь, бездари, и падайте в плен!"
			}
	};

	private static final String[][] RHYME_PACKS = {
			{"ТРОН", "ЗАКОН", "ЗАВОД", "ВХОД"},
			{"КАЗИК", "ТАЗИК", "КРОВЬ", "БРОВЬ"},
			{"ГОВНО", "ДАВНО", "СТЕНА", "ХАНА"},
			{"НОЖ", "ВРЁШЬ", "ХОРОШ", "МОЛОДЁЖЬ"},
			{"БИТ", "ГОРИТ", "ЗАЛ", "СКАЗАЛ"},
			{"МАЙК", "ЛАЙК", "ШОУ", "ФЛОУ"},
			{"СВЕТ", "ПРИВЕТ", "ДРУГ", "КРУГ"},
			{"КЛУБ", "ЗЛОЙ ЗУБ", "РЭП", "СКЛЕП"},
			{"ФИШКИ", "КРЫШКИ", "СЕЙФ", "ДРЕЙФ"}
	};

	/** Какие онлайн-клиенты сообщили, что у них настроен ключ ИИ-судьи (любой игрок, не важно хост или нет!). */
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
	private static final List<String> turnRhymes = new ArrayList<>();
	private static String[] currentVadimVerse = VADIM_VERSES[0];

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

	public static void register() {
		ServerPlayConnectionEvents.DISCONNECT.register((h, server) -> judgeClients.remove(h.getPlayer().getUUID()));

		// Клиент (любой игрок в пати!) сообщает, есть ли у него рабочий ключ ИИ-судьи
		ServerPlayNetworking.registerGlobalReceiver(HubPayloads.Room6JudgeReady.TYPE, (payload, ctx) -> {
			ctx.server().execute(() -> {
				UUID id = ctx.player().getUUID();
				if (payload.ready()) {
					judgeClients.put(id, payload.provider());
				} else {
					judgeClients.remove(id);
				}
			});
		});

		// Игрок присылает чанки записи своего хода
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

		// Клиент-судья возвращает готовый вердикт ИИ-судьи!
		ServerPlayNetworking.registerGlobalReceiver(HubPayloads.Room6JudgeVerdict.TYPE, (payload, ctx) -> {
			ctx.server().execute(() -> {
				if (subPhase != SUB_JUDGING || payload.roundNum() != roundNum) return;
				ServerLevel l = Places.rooms(ctx.server());
				if (l == null) return;
				if (!payload.ok()) {
					// Пробуем следующего доступного судью, если нет — оффлайн-фоллбэк!
					if (!dispatchToNextJudge(l)) {
						finishOfflineJudge(l, "ИИ не ответил (" + payload.error() + ") — судит оффлайн-судья");
					}
					return;
				}
				applyVerdict(l, payload.teamWon(), payload.mvpName(), payload.worstName(), payload.comment(), payload.roast());
			});
		});
	}

	/** Старт нового баттл-матча 3 MC vs Вадим (до 3 баллов!). */
	public static void startMatch(ServerLevel l) {
		List<ServerPlayer> alive = Room6.alivePlayers(l);
		if (alive.isEmpty()) return;
		teamPts = 0;
		vadimPts = 0;
		roundNum = 0;
		failCounts.clear();
		rosterIds.clear();
		rosterNames.clear();
		for (ServerPlayer p : alive) {
			rosterIds.add(p.getUUID());
			rosterNames.add(p.getName().getString());
		}
		// Ставим MC на 3 световых круга лицом к сцене Вадима!
		for (int i = 0; i < alive.size() && i < Room6Arena.PLAYER_SPOTS.length; i++) {
			var sp = Room6Arena.PLAYER_SPOTS[i];
			alive.get(i).teleportTo(l, sp.x, sp.y, sp.z, java.util.Set.of(), 180f, -6f, true);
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

		// Выдаём каждому MC свой уникальный набор из 4 рифм на раунд
		List<String[]> packs = new ArrayList<>();
		Collections.addAll(packs, RHYME_PACKS);
		Collections.shuffle(packs, RNG);
		turnRhymes.clear();
		for (int i = 0; i < rosterNames.size(); i++) {
			String[] pk = packs.get(i % packs.size());
			turnRhymes.add(String.join("|", pk));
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
				if (subTick == 12 || subTick == 24 || subTick == 36) {
					Room6.soundAllPublic(l, SoundEvents.NOTE_BLOCK_HAT.value(), 1.25f);
				}
				if (subTick >= subDuration) {
					subPhase = SUB_VADIM;
					subTick = 0;
					subDuration = VADIM_TICKS;
					int pose = teamPts >= 2 ? VadimBossEntity.POSE_RAGE : VadimBossEntity.POSE_RAP;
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
				// Подсвечиваем активного MC частицами прожектора!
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
				if (subTick >= subDuration) {
					turnIndex++;
					if (turnIndex < rosterNames.size()) {
						beginPlayerTurn(l);
					} else {
						// Все MC отчитали — зовём ИИ-судью под барабанную дробь!
						subPhase = SUB_JUDGING;
						subTick = 0;
						subDuration = 280;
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
				// Ждём до 26 тиков (1.3 сек), пока долетят чанки последнего MC, затем шлём судье!
				if (!relaySent && (allArrived || judgeWaitTicks >= 26)) {
					relaySent = true;
					if (!dispatchToNextJudge(l)) {
						// Нет клиента с ключом — держим интригу дроби ещё ~1 сек и судим оффлайн!
						judgeWaitTicks = 240;
					}
				}
				if (relaySent && judgeWaitTicks >= 265) {
					// Таймаут ожидания ответа от ИИ-судьи → запасной судья или оффлайн!
					if (!dispatchToNextJudge(l)) {
						finishOfflineJudge(l, hasOnlineJudge(l.getServer()) ? "ИИ-судья долго думал — решил зал" : "Оффлайн-судья (ключ не задан)");
					} else {
						judgeWaitTicks = 40;
					}
				}
			}
			case SUB_VERDICT -> {
				if (subTick >= subDuration) {
					if (teamPts >= WIN_POINTS) {
						stop(l);
						Room6.triggerVictoryAndBetrayal(l);
						return;
					}
					if (vadimPts >= WIN_POINTS) {
						subPhase = SUB_DEFEAT;
						subTick = 0;
						subDuration = DEFEAT_TICKS;
						verdictWorst = mostFrequentFailer();
						verdictComment = "Вадим забрал баттл со счётом " + vadimPts + " : " + teamPts + "! Жмите микрофон для реванша.";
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

	/** Пересылает собранные аудиоклипы первому доступному клиенту с ключом ИИ-судьи (даже если он не хост!). */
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
			String rhymes = i < turnRhymes.size() ? turnRhymes.get(i).replace("|", ", ") : "";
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

	/** Встроенный оффлайн-судья (если ни у кого нет ключа/VPN): оценивает активность речи + попадание в бит. */
	private static void finishOfflineJudge(ServerLevel l, String reasonNote) {
		double sumScore = 0;
		String bestName = rosterNames.isEmpty() ? "MC" : rosterNames.get(0);
		String worstName = bestName;
		double bestVal = -1, worstVal = 999;

		for (int i = 0; i < rosterNames.size(); i++) {
			String nm = rosterNames.get(i);
			UploadClip c = uploads.get(i);
			float sp = c != null ? c.speechRatio : 0f;
			float rh = c != null ? c.rhythmScore : 0f;
			// Итоговый балл MC 0..100: надо реально говорить в микрофон и попадать в ритм!
			double val = (sp < 0.05f ? 5.0 : Math.min(100.0, sp * 125.0)) * 0.55 + rh * 0.45;
			sumScore += val;
			if (val > bestVal) { bestVal = val; bestName = nm; }
			if (val < worstVal) { worstVal = val; worstName = nm; }
		}
		double avg = rosterNames.isEmpty() ? 0 : sumScore / rosterNames.size();
		boolean teamWon = avg >= 42.0; // порог справедливой победы (активная читка в бит -> победа!)
		String roast = worstVal < 15.0
				? "промолчал в микрофон и сдал раунд Вадиму"
				: worstVal < 38.0
				? "сбился с бита и промямлил себе под нос"
				: "чуть не дотянул панч до четвёртой доли";
		String comment = teamWon
				? "Толпа качает за вас! Лучший куплет выдал " + bestName + "."
				: reasonNote;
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
		String activeName = subPhase == SUB_VADIM ? "MC ВАДИМ"
				: (subPhase == SUB_PLAYER_TURN && turnIndex < rosterNames.size() ? rosterNames.get(turnIndex) : "");
		String rhymes = (subPhase == SUB_PLAYER_TURN && turnIndex < turnRhymes.size()) ? turnRhymes.get(turnIndex) : "";
		String vLine = subPhase == SUB_VADIM ? currentVadimVerse[Math.min(3, subTick / TICKS_PER_LINE)] : "";
		UUID activeId = (subPhase == SUB_PLAYER_TURN && turnIndex < rosterIds.size()) ? rosterIds.get(turnIndex) : null;

		for (ServerPlayer p : Room6.playersInRoom6(l)) {
			if (!ServerPlayNetworking.canSend(p, HubPayloads.Room6BattleState.TYPE)) continue;
			boolean yourTurn = activeId != null && activeId.equals(p.getUUID()) && subTick >= TURN_LEAD_TICKS;
			ServerPlayNetworking.send(p, new HubPayloads.Room6BattleState(
					subPhase, roundNum, teamPts, vadimPts,
					subTick, subDuration, turnIndex, activeName, yourTurn,
					rosterStr, rhymes, vLine,
					verdictWinner, verdictMvp, verdictWorst, verdictComment, judgeOn));
		}
	}

	public static String debug(MinecraftServer server) {
		return "Battle: sub=" + subPhase + " R" + roundNum + " score=" + teamPts + ":" + vadimPts
				+ " onlineJudges=" + judgeClients.size();
	}
}
