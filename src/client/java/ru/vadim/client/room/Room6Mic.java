package ru.vadim.client.room;

import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.Minecraft;
import ru.vadim.VadimNaTrone;
import ru.vadim.net.HubPayloads;
import ru.vadim.world.Room6Battle;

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
import java.util.List;

/**
 * Запись микрофона игрока во время его хода в рэп-баттле (16 kHz, 16-bit LE mono):
 * 1. В реальном времени скармливает звук в локальный русский Vosk (Room6Vosk) с ограниченной
 *    грамматикой из 4 целевых рифм → мгновенно определяет попадания (COLD / ХОЛОДНО / ПРОХЛАДНО / МИМО)
 *    и шлёт Room6LineGrade на сервер, чтобы весь зал видел оценки и термометр LIVE!
 * 2. Поддерживает запасной режим клавишей SPACE на 4-ю долю (если микрофон не открылся) и мягкий
 *    резерв по голосовой активности, если Vosk ещё распаковывается.
 * 3. Параллельно жмёт запись в IMA-ADPCM (~77 КБ на ход) для опционального ИИ-судьи (/vadimjudge).
 */
public final class Room6Mic {
	public static final int RATE = 16000;
	public static final AudioFormat FORMAT = new AudioFormat(RATE, 16, 1, true, false);
	private static final int CHUNK_BYTES = 16384;
	private static final int MAX_SAMPLES = RATE * 14;

	private static final int[] INDEX_TABLE = {-1,-1,-1,-1,2,4,6,8,-1,-1,-1,-1,2,4,6,8};
	private static final int[] STEP_TABLE = {
			7,8,9,10,11,12,13,14,16,17,19,21,23,25,28,31,34,37,41,45,
			50,55,60,66,73,80,88,97,107,118,130,143,157,173,190,209,230,253,279,307,
			337,371,408,449,494,544,598,658,724,796,876,963,1060,1166,1282,1411,1552,1707,1878,2066,
			2272,2499,2749,3024,3327,3660,4026,4428,4871,5358,5894,6484,7132,7845,8630,9493,10442,11487,12635,13899,
			15289,16818,18500,20350,22385,24623,27086,29794,32767
	};

	private static volatile boolean recording = false;
	private static volatile float liveLevel = 0f;
	private static volatile String lastError = "";
	private static volatile String lastHeardWord = "";
	private static int capRound = -1, capTurn = -1;
	private static String[] capRhymes = new String[0];
	private static final int[] lineGrades = new int[4];
	private static final int[] lineVoiced = new int[4];
	private static final int[] lineFrames = new int[4];
	private static long turnStartNano = 0L;

	private static final ByteArrayOutputStream pcmBuf = new ByteArrayOutputStream();
	private static int voicedFrames = 0, totalFrames = 0;
	private static float rhythmHits = 0f;
	private static int rhythmChecks = 0;
	private static Thread recThread;

	private Room6Mic() {}

	public static boolean isRecording() { return recording; }
	public static float level() { return liveLevel; }
	public static String lastError() { return lastError; }
	public static String lastHeardWord() { return lastHeardWord; }

	public static List<String> devices() {
		List<String> out = new ArrayList<>();
		DataLine.Info info = new DataLine.Info(TargetDataLine.class, FORMAT);
		for (Mixer.Info mi : AudioSystem.getMixerInfo()) {
			try {
				if (AudioSystem.getMixer(mi).isLineSupported(info)) out.add(mi.getName());
			} catch (Throwable ignored) {}
		}
		return out;
	}

	private static TargetDataLine openLine(String preferred) throws Exception {
		DataLine.Info info = new DataLine.Info(TargetDataLine.class, FORMAT);
		if (preferred != null && !preferred.isEmpty()) {
			for (Mixer.Info mi : AudioSystem.getMixerInfo()) {
				if (mi.getName().equalsIgnoreCase(preferred) || mi.getName().toLowerCase().contains(preferred.toLowerCase())) {
					Mixer m = AudioSystem.getMixer(mi);
					if (m.isLineSupported(info)) {
						TargetDataLine l = (TargetDataLine) m.getLine(info);
						l.open(FORMAT, RATE / 5 * 2);
						return l;
					}
				}
			}
		}
		TargetDataLine l = (TargetDataLine) AudioSystem.getLine(info);
		l.open(FORMAT, RATE / 5 * 2);
		return l;
	}

	public static synchronized void startCapture(int roundNum, int turnIndex, String[] targetRhymes) {
		if (recording && capRound == roundNum && capTurn == turnIndex) return;
		abort();
		capRound = roundNum;
		capTurn = turnIndex;
		capRhymes = targetRhymes != null ? Arrays.copyOf(targetRhymes, 4) : new String[4];
		Arrays.fill(lineGrades, Room6Battle.GRADE_NONE);
		Arrays.fill(lineVoiced, 0);
		Arrays.fill(lineFrames, 0);
		turnStartNano = System.nanoTime();
		synchronized (pcmBuf) { pcmBuf.reset(); }
		voicedFrames = 0;
		totalFrames = 0;
		rhythmHits = 0f;
		rhythmChecks = 0;
		liveLevel = 0f;
		lastError = "";
		lastHeardWord = "";
		recording = true;
		recThread = new Thread(Room6Mic::captureLoop, "vadim-r6-mic");
		recThread.setDaemon(true);
		recThread.start();
	}

	/** Сколько долей прошло от начала 4-строчного хода (0.0 .. 16.0, 1 строка = 4.0 доли = 2.40 с). */
	private static double turnBeats() {
		if (turnStartNano == 0L) return 0.0;
		double sec = (System.nanoTime() - turnStartNano) / 1_000_000_000.0;
		return sec / Room6BeatPlayer.SEC_PER_BEAT;
	}

	/** Запасной режим без микрофона: игрок жмёт SPACE на 4-ю долю строки. */
	public static void onSpaceTap() {
		if (!recording) return;
		double tb = turnBeats();
		int line = Math.max(0, Math.min(3, (int) Math.floor(tb / 4.0)));
		double inBar = tb - line * 4.0; // цель — 3.0..4.0 (4-я доля!)
		if (inBar >= 2.55) {
			int g = (inBar >= 2.95 && inBar <= 3.85) ? Room6Battle.GRADE_GOOD : Room6Battle.GRADE_OK;
			emitGrade(line, g, capRhymes[line] != null ? capRhymes[line] : "SPACE");
		}
	}

	private static synchronized void emitGrade(int lineIdx, int grade, String heard) {
		if (lineIdx < 0 || lineIdx >= 4) return;
		if (lineGrades[lineIdx] >= grade && lineGrades[lineIdx] != Room6Battle.GRADE_NONE) return;
		lineGrades[lineIdx] = grade;
		final int r = capRound, t = capTurn;
		final String hw = heard != null ? heard : "";
		Minecraft.getInstance().execute(() -> Room6BattleClient.onLocalLineGraded(r, t, lineIdx, grade, hw));
	}

	private static void captureLoop() {
		TargetDataLine line = null;
		Room6Vosk.Session vosk = null;
		try {
			List<String> targetList = new ArrayList<>();
			for (String s : capRhymes) if (s != null && !s.isBlank()) targetList.add(s);
			if (Room6Vosk.isReady() && !targetList.isEmpty()) {
				vosk = Room6Vosk.openGrammar(targetList);
			}
			line = openLine(Room6Judge.micName());
			line.start();

			byte[] frame = new byte[1024]; // 512 сэмплов = 32 мс @ 16 kHz
			float prevRms = 0f;
			int prevLine = 0;

			while (recording) {
				int n = line.read(frame, 0, frame.length);
				if (n <= 0) continue;
				synchronized (pcmBuf) {
					if (pcmBuf.size() < MAX_SAMPLES * 2) pcmBuf.write(frame, 0, n);
				}

				double tb = turnBeats();
				int curLine = Math.max(0, Math.min(3, (int) Math.floor(tb / 4.0)));
				double inBar = tb - curLine * 4.0;

				// RMS громкости и учёт голоса по каждой строке
				double sumSq = 0;
				int samples = n / 2;
				for (int i = 0; i < samples; i++) {
					int lo = frame[i * 2] & 0xFF;
					int hi = frame[i * 2 + 1];
					short s = (short) ((hi << 8) | lo);
					sumSq += s * (double) s;
				}
				float rms = (float) Math.sqrt(sumSq / Math.max(1, samples)) / 32768.0f;
				liveLevel = Math.min(1.0f, rms * 5.2f);
				totalFrames++;
				lineFrames[curLine]++;
				if (rms > 0.018f) {
					voicedFrames++;
					lineVoiced[curLine]++;
				}
				if (rms > 0.032f && rms > prevRms * 1.35f) {
					double nearBeat = Math.abs(inBar - Math.round(inBar));
					rhythmChecks++;
					if (nearBeat < 0.30) rhythmHits += 1.0f;
					else if (nearBeat < 0.44) rhythmHits += 0.5f;
				}
				prevRms = rms;

				// 1. Кормим локальный русский Vosk в реальном времени!
				if (vosk != null) {
					List<String> heard = vosk.feed(frame, n);
					for (String w : heard) {
						lastHeardWord = w;
						matchHeardWord(w, curLine, inBar);
					}
				}

				// 2. Если строка закончилась (и прошло 0.5 доли форы на задержку Vosk), закрываем предыдущую строку
				if (curLine > prevLine && inBar > 0.55) {
					finalizeMissedLine(prevLine, vosk != null);
					prevLine = curLine;
				}
			}

			// Дочитываем хвост распознавания Vosk в самом конце 4-й строки
			if (vosk != null) {
				for (String w : vosk.flush()) {
					lastHeardWord = w;
					matchHeardWord(w, 3, 3.6);
				}
			}
			for (int i = 0; i < 4; i++) {
				finalizeMissedLine(i, vosk != null);
			}
		} catch (Throwable t) {
			lastError = t.getMessage() != null ? t.getMessage() : t.getClass().getSimpleName();
			VadimNaTrone.LOG.warn("[room6] Микрофон не открылся ({}): работает запасной режим SPACE", lastError);
		} finally {
			if (vosk != null) try { vosk.close(); } catch (Throwable ignored) {}
			if (line != null) try { line.stop(); line.close(); } catch (Throwable ignored) {}
			liveLevel = 0f;
		}
	}

	private static void matchHeardWord(String w, int curLine, double inBar) {
		// Сначала проверяем текущую строку
		if (curLine >= 0 && curLine < 4 && capRhymes[curLine] != null
				&& Room6Vosk.matchesRhyme(w, capRhymes[curLine])) {
			int g = inBar >= 2.25 ? Room6Battle.GRADE_COLD
					: (inBar >= 1.15 ? Room6Battle.GRADE_GOOD : Room6Battle.GRADE_OK);
			emitGrade(curLine, g, w);
			return;
		}
		// Если только что перешли на следующую строку (0.0..0.9 доли форы — Vosk выдал слово с задержкой 250 мс!)
		if (curLine > 0 && inBar < 0.95 && lineGrades[curLine - 1] == Room6Battle.GRADE_NONE
				&& capRhymes[curLine - 1] != null && Room6Vosk.matchesRhyme(w, capRhymes[curLine - 1])) {
			emitGrade(curLine - 1, Room6Battle.GRADE_COLD, w);
		}
	}

	private static void finalizeMissedLine(int idx, boolean hadVosk) {
		if (idx < 0 || idx >= 4 || lineGrades[idx] != Room6Battle.GRADE_NONE) return;
		float ratio = lineFrames[idx] > 0 ? (float) lineVoiced[idx] / lineFrames[idx] : 0f;
		if (!hadVosk && ratio >= 0.30f) {
			// Если Vosk ещё грузится, но игрок уверенно читал в микрофон — даём справедливое ПРОХЛАДНО/ХОЛОДНО
			emitGrade(idx, ratio >= 0.55f ? Room6Battle.GRADE_GOOD : Room6Battle.GRADE_OK, "");
		} else {
			emitGrade(idx, Room6Battle.GRADE_MISS, "");
		}
	}

	public static synchronized void finishAndSend() {
		if (!recording) return;
		recording = false;
		int r = capRound, t = capTurn;
		Thread th = recThread;
		recThread = null;
		new Thread(() -> {
			if (th != null) try { th.join(350); } catch (InterruptedException ignored) {}
			byte[] raw;
			synchronized (pcmBuf) { raw = pcmBuf.toByteArray(); pcmBuf.reset(); }
			float speech = totalFrames > 0 ? Math.min(1.0f, (float) voicedFrames / totalFrames) : 0f;
			float rhythm = rhythmChecks >= 3 ? Math.min(100f, (rhythmHits / rhythmChecks) * 100f) : (speech > 0.1f ? 55f : 0f);
			byte[] adpcm = encodeAdpcm(raw);
			int totalChunks = Math.max(1, (adpcm.length + CHUNK_BYTES - 1) / CHUNK_BYTES);
			for (int i = 0; i < totalChunks; i++) {
				int off = i * CHUNK_BYTES;
				int len = Math.min(CHUNK_BYTES, Math.max(0, adpcm.length - off));
				byte[] slice = new byte[len];
				if (len > 0) System.arraycopy(adpcm, off, slice, 0, len);
				final int idx = i;
				final float fSpeech = speech, fRhythm = rhythm;
				Minecraft.getInstance().execute(() -> {
					if (ClientPlayNetworking.canSend(HubPayloads.Room6AudioChunk.TYPE)) {
						ClientPlayNetworking.send(new HubPayloads.Room6AudioChunk(r, t, idx, totalChunks, fSpeech, fRhythm, slice));
					}
				});
			}
		}, "vadim-r6-mic-send").start();
	}

	public static synchronized void abort() {
		recording = false;
		liveLevel = 0f;
		capRound = -1;
		capTurn = -1;
	}

	/** Кодирует 16-bit LE mono PCM в IMA-ADPCM (сжатие 4x). */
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

	/** Декодирует IMA-ADPCM обратно в стандартный 16 kHz mono WAV (для опционального ИИ-судьи). */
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
