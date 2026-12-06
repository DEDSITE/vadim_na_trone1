package ru.vadim.client.room;

import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.Minecraft;
import ru.vadim.VadimNaTrone;
import ru.vadim.net.HubPayloads;
import ru.vadim.world.Room6Battle;
import ru.vadim.world.Room6Beats;

import javax.sound.sampled.AudioFormat;
import javax.sound.sampled.AudioSystem;
import javax.sound.sampled.DataLine;
import javax.sound.sampled.Mixer;
import javax.sound.sampled.TargetDataLine;
import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Захват микрофона и оценка рифм 1-в-1 по Session.micLoop() + Mic.open() + Round.onWord() из FreestyleBattle:
 * - Открывает микрофон ОДИН раз в начале раунда (SUB_COUNTIN) — к моменту хода MC линия уже
 *   прогрета, шумовой порог адаптирован и micOffset точно откалиброван под Room6BeatPlayer!
 * - Читает 320 байт (10 мс @ 16 кГц) для точного RMS + адаптивного шумодава, копит буфер 3200 байт
 *   (100 мс) для Vosk, и привязывает каждое распознанное слово по его аудио-метке word.start() + micOffset!
 * - Поддерживает fallback-дискретизацию (48 кГц / 44.1 кГц → 16 кГц), если драйвер USB-микрофона
 *   на macOS/Windows не умеет открывать 16 кГц напрямую.
 */
public final class Room6Mic {
	public static final int RATE = 16000;
	public static final AudioFormat FORMAT = new AudioFormat(RATE, 16, 1, true, false);
	private static final int CHUNK_BYTES = 16384;
	private static final int MAX_SAMPLES = RATE * 16;
	private static final double LATENCY_SEC = 0.08; // компенсация стандартной буферной задержки mic+выход
	private static final double WINDOW_BEATS = 0.72; // строгий Тир-5 Босс (как в FreestyleBattle: попадать чётко на 4-ю долю!)
	private static final float MIN_FINAL_CONF = 0.52f;
	private static final float MIN_PARTIAL_CONF = 0.65f;
	private static final float MIN_LEAD_FILL_REJECT = 0.14f; // <14% речи на долях 1–3 = промолчал и бросил только ласт слово → МИМО!
	private static final float MIN_LEAD_FILL_CAP = 0.28f;    // <28% речи на долях 1–3 = capByVoice (максимум ПРОХЛАДНО)

	private static final int[] INDEX_TABLE = {-1,-1,-1,-1,2,4,6,8,-1,-1,-1,-1,2,4,6,8};
	private static final int[] STEP_TABLE = {
			7,8,9,10,11,12,13,14,16,17,19,21,23,25,28,31,34,37,41,45,
			50,55,60,66,73,80,88,97,107,118,130,143,157,173,190,209,230,253,279,307,
			337,371,408,449,494,544,598,658,724,796,876,963,1060,1166,1282,1411,1552,1707,1878,2066,
			2272,2499,2749,3024,3327,3660,4026,4428,4871,5358,5894,6484,7132,7845,8630,9493,10442,11487,12635,13899,
			15289,16818,18500,20350,22385,24623,27086,29794,32767
	};

	public record OpenedMic(TargetDataLine line, int sampleRate, String mixerName) {}

	private static volatile boolean active = false;
	private static volatile int sessionGen = 0;
	private static volatile float liveLevel = 0f;
	private static volatile String lastError = "";
	private static volatile String lastHeardWord = "";
	private static volatile String activeDevice = "";

	private static int capRound = -1;
	private static int capMyTurnIdx = -1;
	private static double capMyStartBeat = 24.0;
	private static double capMyEndBeat = 40.0;
	private static Room6Beats.Beat capBeat = Room6Beats.DEFAULT;
	private static String[] capRhymes = new String[4];
	private static final int[] lineGrades = new int[4];
	private static final int[] lineVoiced = new int[4];
	private static final int[] lineFrames = new int[4];
	private static final int[] lineLeadVoiced = new int[4];
	private static final int[] lineLeadFrames = new int[4];
	private static volatile String lastTranscript = "";
	private static volatile boolean audioSent = false;

	private static final ByteArrayOutputStream pcmBuf = new ByteArrayOutputStream();
	private static int voicedFrames = 0, totalFrames = 0;
	private static float rhythmHits = 0f;
	private static int rhythmChecks = 0;
	private static Thread recThread;

	private Room6Mic() {}

	public static boolean isActive() { return active; }
	public static float level() { return liveLevel; }
	public static String lastError() { return lastError; }
	public static String lastHeardWord() { return lastHeardWord; }
	public static String activeDevice() { return activeDevice; }

	/** Все доступные входные устройства (проверяем 16 кГц, 44.1 кГц и 48 кГц!). */
	public static List<String> devices() {
		List<String> out = new ArrayList<>();
		AudioFormat[] fmts = {
				FORMAT,
				new AudioFormat(48000f, 16, 1, true, false),
				new AudioFormat(44100f, 16, 1, true, false)
		};
		for (Mixer.Info mi : AudioSystem.getMixerInfo()) {
			try {
				Mixer m = AudioSystem.getMixer(mi);
				boolean ok = false;
				for (AudioFormat f : fmts) {
					if (m.isLineSupported(new DataLine.Info(TargetDataLine.class, f))) { ok = true; break; }
				}
				if (ok && !out.contains(mi.getName())) out.add(mi.getName());
			} catch (Throwable ignored) {}
		}
		return out;
	}

	/** Открывает выбранный микрофон (или системный по умолчанию) с fallback-частотой 48k/44.1k. */
	public static OpenedMic openMic(String preferred) throws Exception {
		int[] rates = {RATE, 48000, 44100};
		if (preferred != null && !preferred.isEmpty()) {
			for (Mixer.Info mi : AudioSystem.getMixerInfo()) {
				if (!mi.getName().equals(preferred) && !mi.getName().equalsIgnoreCase(preferred)) continue;
				Mixer m = AudioSystem.getMixer(mi);
				for (int sr : rates) {
					AudioFormat fmt = new AudioFormat(sr, 16, 1, true, false);
					DataLine.Info info = new DataLine.Info(TargetDataLine.class, fmt);
					if (m.isLineSupported(info)) {
						TargetDataLine l = (TargetDataLine) m.getLine(info);
						l.open(fmt, (sr / 10) * 2); // 100 мс буфер (как 3200 байт @ 16кГц в FreestyleBattle!)
						return new OpenedMic(l, sr, mi.getName());
					}
				}
			}
		}
		Exception last = null;
		for (int sr : rates) {
			try {
				AudioFormat fmt = new AudioFormat(sr, 16, 1, true, false);
				DataLine.Info info = new DataLine.Info(TargetDataLine.class, fmt);
				TargetDataLine l = (TargetDataLine) AudioSystem.getLine(info);
				l.open(fmt, (sr / 10) * 2);
				return new OpenedMic(l, sr, "Системный по умолчанию");
			} catch (Exception ex) {
				last = ex;
			}
		}
		throw last != null ? last : new IllegalStateException("Нет доступного микрофона");
	}

	/** Запускает непрерывную сессию микрофона + Vosk на ВЕСЬ раунд (открывается заранее в SUB_COUNTIN!). */
	public static synchronized void startRoundSession(int roundNum, int myTurnIdx, Room6Beats.Beat beat, String[] myRhymes) {
		if (active && capRound == roundNum && capMyTurnIdx == myTurnIdx) return;
		abort();
		if (myTurnIdx < 0) return;

		capRound = roundNum;
		capMyTurnIdx = myTurnIdx;
		capBeat = beat != null ? beat : Room6Beats.DEFAULT;
		capMyStartBeat = Room6Battle.PLAYERS_START_BEAT + myTurnIdx * 16.0;
		capMyEndBeat = capMyStartBeat + 16.0;
		capRhymes = myRhymes != null ? Arrays.copyOf(myRhymes, 4) : new String[4];
		Arrays.fill(lineGrades, Room6Battle.GRADE_NONE);
		Arrays.fill(lineVoiced, 0);
		Arrays.fill(lineFrames, 0);
		Arrays.fill(lineLeadVoiced, 0);
		Arrays.fill(lineLeadFrames, 0);
		synchronized (pcmBuf) { pcmBuf.reset(); }
		voicedFrames = 0;
		totalFrames = 0;
		rhythmHits = 0f;
		rhythmChecks = 0;
		liveLevel = 0f;
		lastError = "";
		lastHeardWord = "";
		lastTranscript = "";
		audioSent = false;

		active = true;
		final int gen = ++sessionGen;
		recThread = new Thread(() -> micLoop(gen), "vadim-r6-mic-" + roundNum);
		recThread.setDaemon(true);
		recThread.start();
	}

	/** Запасной режим клавишей SPACE на 4-ю долю — работает ТОЛЬКО если микрофон реально не открылся! */
	public static void onSpaceTap() {
		if (!active || lastError.isEmpty()) return;
		double b = Room6BeatPlayer.beatPos();
		if (b < capMyStartBeat - 0.5 || b > capMyEndBeat + 1.0) return;
		int li = Math.max(0, Math.min(3, (int) Math.floor((b - capMyStartBeat) / 4.0)));
		double targetBeat = capMyStartBeat + li * 4.0 + 3.0;
		double diff = Math.abs(b - targetBeat);
		if (diff <= WINDOW_BEATS) {
			int g = diff <= WINDOW_BEATS * 0.34 ? Room6Battle.GRADE_COLD
					: (diff <= WINDOW_BEATS * 0.64 ? Room6Battle.GRADE_GOOD : Room6Battle.GRADE_OK);
			emitGrade(li, g, capRhymes[li] != null ? capRhymes[li] : "SPACE");
		}
	}

	private static synchronized void emitGrade(int lineIdx, int grade, String heard) {
		if (lineIdx < 0 || lineIdx >= 4) return;
		if (lineGrades[lineIdx] >= grade && lineGrades[lineIdx] != Room6Battle.GRADE_NONE) return;
		lineGrades[lineIdx] = grade;
		final int r = capRound, t = capMyTurnIdx;
		final String hw = heard != null ? heard : "";
		Minecraft.getInstance().execute(() -> Room6BattleClient.onLocalLineGraded(r, t, lineIdx, grade, hw));
	}

	/** Точный порт Session.micLoop() + acceptWords() + Round.onWord() из FreestyleBattle! */
	private static void micLoop(int gen) {
		TargetDataLine line = null;
		Room6Vosk.Session vosk = null;
		try {
			List<String> targetList = new ArrayList<>();
			for (String s : capRhymes) if (s != null && !s.isBlank()) targetList.add(s);
			if (Room6Vosk.isReady() && !targetList.isEmpty()) {
				vosk = Room6Vosk.openGrammar(targetList);
			}
			OpenedMic opened = openMic(Room6Judge.micName());
			line = opened.line();
			activeDevice = opened.mixerName();
			int srcRate = opened.sampleRate();
			line.start();
			VadimNaTrone.LOG.info("[room6-mic] Открыт микрофон «{}» @ {} Гц (Vosk={}, слова={})",
					activeDevice, srcRate, vosk != null, targetList);

			int readBytes = (srcRate / 100) * 2; // ровно 10 мс (320 байт @ 16кГц)
			byte[] rawChunk = new byte[readBytes];
			byte[] voskAcc = new byte[3200]; // ровно 100 мс @ 16кГц (как в FreestyleBattle!)
			int voskPos = 0;

			long voskSamples16k = 0L;
			int seenBeatEpoch = -1;
			double micOffset = Double.POSITIVE_INFINITY;
			double noiseFloor = 300.0;
			double prevRms = 0.0;
			Set<String> seenPartial = new HashSet<>();

			while (active && sessionGen == gen) {
				int n = line.read(rawChunk, 0, rawChunk.length);
				if (n <= 0) continue;
				long nowNano = System.nanoTime();

				// Если Vosk догрузился уже после старта отсчёта — подхватываем его на лету!
				if (vosk == null && Room6Vosk.isReady() && !targetList.isEmpty()) {
					vosk = Room6Vosk.openGrammar(targetList);
					voskSamples16k = 0L;
					voskPos = 0;
					micOffset = Double.POSITIVE_INFINITY;
					seenPartial.clear();
					VadimNaTrone.LOG.info("[room6-mic] Vosk подхвачен на лету (слова={})", targetList);
				}

				// Если BeatPlayer только что открыл аудио-линию (сменилась playEpoch) — перекалибруем micOffset с чистого листа!
				int ep = Room6BeatPlayer.playEpoch();
				if (ep != seenBeatEpoch) {
					seenBeatEpoch = ep;
					micOffset = Double.POSITIVE_INFINITY;
				}

				byte[] pcm16 = (srcRate == RATE) ? rawChunk : downsampleTo16k(rawChunk, n, srcRate);
				int len16 = (srcRate == RATE) ? n : pcm16.length;
				if (len16 <= 0) continue;

				if (vosk != null) voskSamples16k += len16 / 2;
				double voskStreamEndSec = voskSamples16k / (double) RATE;

				// 1. Калибруем точный сдвиг micOffset между аудиопотоком Vosk и BeatPlayer (как Session.micLoop!)
				double beatTime = Room6BeatPlayer.timeAt(nowNano);
				if (vosk != null && beatTime > 0.05) {
					double off = beatTime - voskStreamEndSec;
					if (off < micOffset) micOffset = off;
				}
				double effOffset = Double.isFinite(micOffset) ? micOffset : (beatTime - voskStreamEndSec);
				double curBeat = capBeat.beatAt(beatTime);

				// 2. RMS громкость + адаптивный шумовой порог (точно как в FreestyleBattle!)
				double sumSq = 0.0;
				int cnt = len16 / 2;
				for (int i = 0; i < cnt; i++) {
					int lo = pcm16[i * 2] & 0xFF;
					int hi = pcm16[i * 2 + 1];
					short s = (short) ((hi << 8) | lo);
					sumSq += s * (double) s;
				}
				double rms = Math.sqrt(sumSq / Math.max(1, cnt));
				noiseFloor = rms < noiseFloor ? rms : (noiseFloor * 1.003 + 0.5);
				boolean voiced = rms > Math.max(noiseFloor * 3.5, 400.0);
				liveLevel = (float) Math.min(1.0, rms / 6000.0);

				// 3. Пишем PCM и статистику речи ТОЛЬКО во время твоего 16-дольного хода (отдельно считаем доли 1–3 до рифмы)!
				if (curBeat >= capMyStartBeat - 0.5 && curBeat <= capMyEndBeat + 1.0) {
					synchronized (pcmBuf) {
						if (pcmBuf.size() < MAX_SAMPLES * 2) pcmBuf.write(pcm16, 0, len16);
					}
					totalFrames++;
					double rel = curBeat - capMyStartBeat;
					int li = Math.max(0, Math.min(3, (int) Math.floor(rel / 4.0)));
					double inBar = rel - li * 4.0;
					lineFrames[li]++;
					if (voiced) {
						voicedFrames++;
						lineVoiced[li]++;
					}
					if (rel >= 0.0 && rel < 16.0 && inBar >= 0.0 && inBar < 2.75) {
						lineLeadFrames[li]++;
						if (voiced) lineLeadVoiced[li]++;
					}
					if (voiced && rms > prevRms * 1.35) {
						double nearBeat = Math.abs(inBar - Math.round(inBar));
						rhythmChecks++;
						if (nearBeat < 0.28) rhythmHits += 1.0f;
						else if (nearBeat < 0.42) rhythmHits += 0.5f;
					}
				}
				prevRms = rms;

				// 4. Копим буфер 3200 байт (100 мс) и скармливаем в Vosk — получаем Word(text, start, end)!
				if (vosk != null) {
					int off = 0;
					while (off < len16) {
						int take = Math.min(len16 - off, voskAcc.length - voskPos);
						System.arraycopy(pcm16, off, voskAcc, voskPos, take);
						voskPos += take;
						off += take;
						if (voskPos >= voskAcc.length) {
							List<Room6Vosk.Word> words = vosk.feed(voskAcc, voskPos);
							seenPartial = acceptWords(words, seenPartial, effOffset);
							voskPos = 0;
						}
					}
				}

				// 5. Если наш ход + RECOGNITION_GRACE_SEC уже завершились — аккуратно дочитываем Vosk и отправляем аудио!
				double graceBeats = Room6Battle.RECOGNITION_GRACE_SEC / capBeat.beatLength();
				if (curBeat >= capMyEndBeat + graceBeats) {
					break;
				}
			}

			// Дочитываем остаток буфера и финальный результат Vosk
			double finalOffset = Double.isFinite(micOffset) ? micOffset
					: (Room6BeatPlayer.time() - voskSamples16k / (double) RATE);
			if (vosk != null) {
				if (voskPos > 0) {
					acceptWords(vosk.feed(voskAcc, voskPos), seenPartial, finalOffset);
				}
				for (Room6Vosk.Word w : vosk.flush()) {
					lastHeardWord = w.text();
					gradeWord(w, finalOffset);
				}
			}
			// Резервная оценка только если Vosk не успел загрузиться, но игрок уверенно говорил в микрофон
			if (vosk == null) {
				for (int i = 0; i < 4; i++) {
					if (lineGrades[i] == Room6Battle.GRADE_NONE && lineFrames[i] > 0) {
						float ratio = (float) lineVoiced[i] / lineFrames[i];
						if (ratio >= 0.42f) {
							emitGrade(i, Room6Battle.GRADE_OK, "");
						}
					}
				}
			}
			// Свободная расшифровка всего куплета (4 строки) локальным русским Vosk для анти-халтурной проверки на сервере!
			lastTranscript = transcribeTurnOffline();
			sendRecordedAudioIfNeeded();
		} catch (Throwable t) {
			lastError = t.getMessage() != null ? t.getMessage() : t.getClass().getSimpleName();
			VadimNaTrone.LOG.warn("[room6-mic] Микрофон не открылся ({}): работает запасной режим SPACE", lastError);
		} finally {
			if (vosk != null) try { vosk.close(); } catch (Throwable ignored) {}
			if (line != null) try { line.stop(); line.close(); } catch (Throwable ignored) {}
			liveLevel = 0f;
			if (sessionGen == gen) active = false;
		}
	}

	/** Как Session.acceptWords(): финальные слова с conf >= 0.52 сразу, частичные >= 0.65 — после 2 подтверждений! */
	private static Set<String> acceptWords(List<Room6Vosk.Word> words, Set<String> prevPartial, double micOffset) {
		Set<String> nextPartial = new HashSet<>();
		for (Room6Vosk.Word w : words) {
			if (!w.partial()) {
				if (w.conf() < MIN_FINAL_CONF) continue;
				lastHeardWord = w.text();
				gradeWord(w, micOffset);
			} else {
				if (w.conf() < MIN_PARTIAL_CONF) continue;
				String key = w.text() + "@" + Math.round(w.start() * 10.0);
				nextPartial.add(key);
				if (prevPartial.contains(key)) {
					lastHeardWord = w.text();
					gradeWord(w, micOffset);
				}
			}
		}
		return nextPartial;
	}

	/**
	 * Строгий Босс Тир-5 порт Round.onWord + Round.capByVoice из FreestyleBattle:
	 * - Узкое окно ±0.72 доли вокруг 4-й доли.
	 * - Анти-халтура в реальном времени: если на долях 1–3 перед рифмой была тишина (<14% голоса),
	 *   вбрасывание одного последнего слова СРАЗУ бракуется как МИМО! При слабой подводке (<28%) — потолок ПРОХЛАДНО.
	 */
	private static void gradeWord(Room6Vosk.Word w, double micOffset) {
		double musicSec = w.start() + micOffset - LATENCY_SEC;
		double heardBeat = capBeat.beatAt(musicSec);
		int bestIdx = -1;
		double bestAbsDelta = Double.MAX_VALUE;
		for (int i = 0; i < 4; i++) {
			if (capRhymes[i] == null || capRhymes[i].isBlank()) continue;
			if (!Room6Vosk.matchesRhyme(w.text(), capRhymes[i])) continue;
			double targetBeat = capMyStartBeat + i * 4.0 + 3.0; // 4-я доля строки!
			double delta = Math.abs(heardBeat - targetBeat);
			if (delta <= WINDOW_BEATS && delta < bestAbsDelta) {
				bestAbsDelta = delta;
				bestIdx = i;
			}
		}
		if (bestIdx < 0) return;

		float leadFill = lineLeadFrames[bestIdx] >= 12
				? (float) lineLeadVoiced[bestIdx] / lineLeadFrames[bestIdx]
				: 1.0f;
		if (leadFill < MIN_LEAD_FILL_REJECT) {
			// Промолчал всю строку и выкрикнул только последнее слово — жёстко бракуем!
			emitGrade(bestIdx, Room6Battle.GRADE_MISS, w.text());
			return;
		}

		double windowMs = WINDOW_BEATS * capBeat.beatLength() * 1000.0;
		double errorMs = bestAbsDelta * capBeat.beatLength() * 1000.0;
		double coldMs = Math.max(115.0, windowMs * 0.34);
		double goodMs = Math.max(220.0, windowMs * 0.64);
		int grade = errorMs <= coldMs ? Room6Battle.GRADE_COLD
				: (errorMs <= goodMs ? Room6Battle.GRADE_GOOD : Room6Battle.GRADE_OK);
		if (leadFill < MIN_LEAD_FILL_CAP && grade > Room6Battle.GRADE_OK) {
			grade = Room6Battle.GRADE_OK;
		}
		emitGrade(bestIdx, grade, w.text());
	}

	/** Быстрая пакетная расшифровка записанного 16-дольного куплета свободным русским Vosk (занимает ~0.3 сек). */
	private static String transcribeTurnOffline() {
		if (!Room6Vosk.isReady()) return "__NO_VOSK__";
		byte[] pcm;
		synchronized (pcmBuf) { pcm = pcmBuf.toByteArray(); }
		if (pcm.length < 3200) return "";
		try (Room6Vosk.Session free = Room6Vosk.openFreeDictationWords()) {
			if (free == null) return "__NO_VOSK__";
			List<Room6Vosk.Word> allWords = new ArrayList<>();
			byte[] chunk = new byte[3200];
			for (int off = 0; off < pcm.length; off += chunk.length) {
				int len = Math.min(chunk.length, pcm.length - off);
				System.arraycopy(pcm, off, chunk, 0, len);
				for (Room6Vosk.Word w : free.feed(chunk, len)) {
					if (!w.partial()) allWords.add(w);
				}
			}
			allWords.addAll(free.flush());
			StringBuilder[] lines = {new StringBuilder(), new StringBuilder(), new StringBuilder(), new StringBuilder()};
			double beatLen = capBeat.beatLength();
			for (Room6Vosk.Word w : allWords) {
				if (w.text() == null || w.text().isBlank()) continue;
				// pcmBuf пишется с (capMyStartBeat - 0.5) доли
				double relBeat = (w.start() / beatLen) - 0.5;
				int li = Math.max(0, Math.min(3, (int) Math.floor(relBeat / 4.0)));
				if (!lines[li].isEmpty()) lines[li].append(' ');
				lines[li].append(w.text());
			}
			String joined = lines[0] + " / " + lines[1] + " / " + lines[2] + " / " + lines[3];
			if (joined.length() > 480) joined = joined.substring(0, 480);
			VadimNaTrone.LOG.info("[room6-mic] Свободная расшифровка Vosk (раунд {}): «{}»", capRound, joined);
			return joined;
		} catch (Throwable t) {
			VadimNaTrone.LOG.warn("[room6-mic] Ошибка свободной расшифровки Vosk: {}", t.toString());
			return "__NO_VOSK__";
		}
	}

	private static synchronized void sendRecordedAudioIfNeeded() {
		if (audioSent || capRound <= 0 || capMyTurnIdx < 0) return;
		audioSent = true;
		final int r = capRound, t = capMyTurnIdx;
		byte[] raw;
		synchronized (pcmBuf) { raw = pcmBuf.toByteArray(); pcmBuf.reset(); }
		float speech = totalFrames > 0 ? Math.min(1.0f, (float) voicedFrames / totalFrames) : 0f;
		float rhythm = rhythmChecks >= 3 ? Math.min(100f, (rhythmHits / rhythmChecks) * 100f) : (speech > 0.1f ? 50f : 0f);
		final String transcript = lastTranscript != null ? lastTranscript : "";
		byte[] adpcm = encodeAdpcm(raw);
		int totalChunks = Math.max(1, (adpcm.length + CHUNK_BYTES - 1) / CHUNK_BYTES);
		for (int i = 0; i < totalChunks; i++) {
			int off = i * CHUNK_BYTES;
			int len = Math.min(CHUNK_BYTES, Math.max(0, adpcm.length - off));
			byte[] slice = new byte[len];
			if (len > 0) System.arraycopy(adpcm, off, slice, 0, len);
			final int idx = i;
			final float fSpeech = speech, fRhythm = rhythm;
			final String fTr = (i == 0) ? transcript : "";
			Minecraft.getInstance().execute(() -> {
				if (ClientPlayNetworking.canSend(HubPayloads.Room6AudioChunk.TYPE)) {
					ClientPlayNetworking.send(new HubPayloads.Room6AudioChunk(r, t, idx, totalChunks, fSpeech, fRhythm, fTr, slice));
				}
			});
		}
	}

	public static synchronized void finishRoundSession() {
		if (!active) return;
		active = false;
		Thread th = recThread;
		recThread = null;
		new Thread(() -> {
			if (th != null) try { th.join(1400); } catch (InterruptedException ignored) {}
			sendRecordedAudioIfNeeded();
		}, "vadim-r6-mic-finish").start();
	}

	public static synchronized void abort() {
		active = false;
		sessionGen++;
		liveLevel = 0f;
		capRound = -1;
		capMyTurnIdx = -1;
		recThread = null;
	}

	/** Линейный даунсэмплинг с 48/44.1 кГц на 16 кГц (для USB-микрофонов, не поддерживающих 16 кГц напрямую). */
	public static byte[] downsampleTo16k(byte[] src, int lenBytes, int srcRate) {
		int srcSamples = lenBytes / 2;
		if (srcSamples <= 0) return new byte[0];
		int dstSamples = Math.max(1, (int) Math.round(srcSamples * (double) RATE / srcRate));
		byte[] dst = new byte[dstSamples * 2];
		double step = (double) srcSamples / dstSamples;
		for (int i = 0; i < dstSamples; i++) {
			double pos = i * step;
			int i0 = Math.min(srcSamples - 1, (int) pos);
			int i1 = Math.min(srcSamples - 1, i0 + 1);
			double frac = pos - i0;
			short s0 = (short) (((src[i0 * 2 + 1]) << 8) | (src[i0 * 2] & 0xFF));
			short s1 = (short) (((src[i1 * 2 + 1]) << 8) | (src[i1 * 2] & 0xFF));
			short s = (short) Math.round(s0 + (s1 - s0) * frac);
			dst[i * 2] = (byte) (s & 0xFF);
			dst[i * 2 + 1] = (byte) ((s >> 8) & 0xFF);
		}
		return dst;
	}

	public static byte[] encodeAdpcm(byte[] pcmBytes) {
		int samples = pcmBytes.length / 2;
		if (samples == 0) return new byte[0];
		byte[] out = new byte[(samples + 1) / 2];
		int pred = 0, idx = 0, outPos = 0, cur = 0;
		boolean hi = true;
		for (int i = 0; i < samples; i++) {
			int lo = pcmBytes[i * 2] & 0xFF;
			int hb = pcmBytes[i * 2 + 1];
			int s = (short) ((hb << 8) | lo);
			int step = STEP_TABLE[idx];
			int diff = s - pred;
			int sign = diff < 0 ? 8 : 0;
			if (diff < 0) diff = -diff;
			int delta = 0, vpdiff = step >> 3;
			if (diff >= step) { delta |= 4; diff -= step; vpdiff += step; }
			step >>= 1;
			if (diff >= step) { delta |= 2; diff -= step; vpdiff += step; }
			step >>= 1;
			if (diff >= step) { delta |= 1; vpdiff += step; }
			pred = sign != 0 ? pred - vpdiff : pred + vpdiff;
			if (pred > 32767) pred = 32767; else if (pred < -32768) pred = -32768;
			int nib = delta | sign;
			idx += INDEX_TABLE[nib];
			if (idx < 0) idx = 0; else if (idx > 88) idx = 88;
			if (hi) { cur = nib << 4; hi = false; }
			else { out[outPos++] = (byte) (cur | nib); hi = true; }
		}
		if (!hi && outPos < out.length) out[outPos] = (byte) cur;
		return out;
	}

	public static byte[] adpcmToWav(byte[] adpcm, int sampleRate) {
		int samples = adpcm.length * 2;
		int dataLen = samples * 2;
		ByteBuffer bb = ByteBuffer.allocate(44 + dataLen).order(ByteOrder.LITTLE_ENDIAN);
		bb.put(new byte[]{'R','I','F','F'});
		bb.putInt(36 + dataLen);
		bb.put(new byte[]{'W','A','V','E','f','m','t',' '});
		bb.putInt(16);
		bb.putShort((short) 1);
		bb.putShort((short) 1);
		bb.putInt(sampleRate);
		bb.putInt(sampleRate * 2);
		bb.putShort((short) 2);
		bb.putShort((short) 16);
		bb.put(new byte[]{'d','a','t','a'});
		bb.putInt(dataLen);

		int pred = 0, idx = 0;
		for (byte b0 : adpcm) {
			int b = b0 & 0xFF;
			for (int sh = 4; sh >= 0; sh -= 4) {
				int nib = (b >> sh) & 0x0F;
				int step = STEP_TABLE[idx];
				int diff = step >> 3;
				if ((nib & 4) != 0) diff += step;
				if ((nib & 2) != 0) diff += step >> 1;
				if ((nib & 1) != 0) diff += step >> 2;
				pred = (nib & 8) != 0 ? pred - diff : pred + diff;
				if (pred > 32767) pred = 32767; else if (pred < -32768) pred = -32768;
				idx += INDEX_TABLE[nib];
				if (idx < 0) idx = 0; else if (idx > 88) idx = 88;
				bb.putShort((short) pred);
			}
		}
		return bb.array();
	}
}
