package ru.vadim.client.room;

import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import ru.vadim.VadimNaTrone;
import ru.vadim.net.HubPayloads;

import javax.sound.sampled.AudioFormat;
import javax.sound.sampled.AudioSystem;
import javax.sound.sampled.DataLine;
import javax.sound.sampled.Mixer;
import javax.sound.sampled.TargetDataLine;
import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.List;

/**
 * Запись микрофона игрока во время его хода в рэп-баттле (16 kHz, 16-bit, mono),
 * подсчёт активности речи + попадания в 4 доли бита + сжатие в компактный IMA-ADPCM (~77 КБ на 10 с)
 * для мгновенной отправки на сервер (и далее клиенту ИИ-судье) чанками по 16 КБ.
 */
public final class Room6Mic {
	public static final int RATE = 16000;
	public static final AudioFormat FORMAT = new AudioFormat(RATE, 16, 1, true, false);
	private static final int CHUNK_BYTES = 16384;
	private static final int MAX_SAMPLES = RATE * 14; // страховка: не больше 14 сек на ход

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
	private static int capRound = -1, capTurn = -1;
	private static final ByteArrayOutputStream pcmBuf = new ByteArrayOutputStream();
	private static int voicedFrames = 0, totalFrames = 0;
	private static float rhythmHits = 0f;
	private static int rhythmChecks = 0;
	private static int spaceHits = 0, spaceChecks = 0;
	private static Thread recThread;

	private Room6Mic() {}

	public static boolean isRecording() { return recording; }
	public static float level() { return liveLevel; }
	public static String lastError() { return lastError; }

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

	public static synchronized void startCapture(int roundNum, int turnIndex) {
		if (recording && capRound == roundNum && capTurn == turnIndex) return;
		abort();
		capRound = roundNum;
		capTurn = turnIndex;
		synchronized (pcmBuf) { pcmBuf.reset(); }
		voicedFrames = 0;
		totalFrames = 0;
		rhythmHits = 0f;
		rhythmChecks = 0;
		spaceHits = 0;
		spaceChecks = 0;
		liveLevel = 0f;
		lastError = "";
		recording = true;
		recThread = new Thread(Room6Mic::captureLoop, "vadim-r6-mic");
		recThread.setDaemon(true);
		recThread.start();
	}

	/** Запасной режим без микрофона: игрок жмёт SPACE в 4-ю долю бита. */
	public static void onSpaceTap() {
		if (!recording) return;
		double b = Room6BeatPlayer.barBeat(); // цель — 3.0..3.9 (4-я доля!)
		double dist = Math.min(Math.abs(b - 3.35), Math.abs(b - 3.0));
		spaceChecks++;
		if (dist < 0.65) spaceHits++;
	}

	private static void captureLoop() {
		TargetDataLine line = null;
		try {
			line = openLine(Room6Judge.micName());
			line.start();
			byte[] frame = new byte[1024]; // 512 сэмплов = 32 мс
			float prevRms = 0f;
			while (recording) {
				int n = line.read(frame, 0, frame.length);
				if (n <= 0) continue;
				synchronized (pcmBuf) {
					if (pcmBuf.size() < MAX_SAMPLES * 2) pcmBuf.write(frame, 0, n);
				}
				// RMS громкости и простой onset-детектор попадания в доли бита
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
				if (rms > 0.018f) voicedFrames++;
				// Всплеск слога: проверяем, близко ли к доле бита
				if (rms > 0.032f && rms > prevRms * 1.35f) {
					double b = Room6BeatPlayer.barBeat();
					double nearBeat = Math.abs(b - Math.round(b));
					rhythmChecks++;
					if (nearBeat < 0.28) rhythmHits += 1.0f;
					else if (nearBeat < 0.42) rhythmHits += 0.5f;
				}
				prevRms = rms;
			}
		} catch (Throwable t) {
			lastError = t.getMessage() != null ? t.getMessage() : t.getClass().getSimpleName();
			VadimNaTrone.LOG.warn("[room6] Микрофон не открылся ({}): работает запасной режим SPACE", lastError);
		} finally {
			if (line != null) try { line.stop(); line.close(); } catch (Throwable ignored) {}
			liveLevel = 0f;
		}
	}

	/** Завершает запись хода, жмёт в IMA-ADPCM и отправляет чанками на сервер. */
	public static synchronized void finishAndSend() {
		if (!recording) return;
		recording = false;
		int r = capRound, t = capTurn;
		Thread th = recThread;
		recThread = null;
		new Thread(() -> {
			if (th != null) try { th.join(250); } catch (InterruptedException ignored) {}
			byte[] raw;
			synchronized (pcmBuf) { raw = pcmBuf.toByteArray(); pcmBuf.reset(); }
			float speech = totalFrames > 0 ? Math.min(1.0f, (float) voicedFrames / totalFrames) : 0f;
			float rhythm;
			if (rhythmChecks >= 3) {
				rhythm = Math.min(100f, (rhythmHits / rhythmChecks) * 100f);
			} else if (spaceChecks > 0) {
				speech = Math.max(speech, Math.min(1.0f, spaceChecks / 4.0f));
				rhythm = Math.min(100f, (spaceHits / (float) Math.max(1, spaceChecks)) * 100f);
			} else {
				rhythm = speech > 0.1f ? 52f : 0f;
			}
			byte[] adpcm = encodeAdpcm(raw);
			int totalChunks = Math.max(1, (adpcm.length + CHUNK_BYTES - 1) / CHUNK_BYTES);
			for (int i = 0; i < totalChunks; i++) {
				int off = i * CHUNK_BYTES;
				int len = Math.min(CHUNK_BYTES, Math.max(0, adpcm.length - off));
				byte[] slice = new byte[len];
				if (len > 0) System.arraycopy(adpcm, off, slice, 0, len);
				final int idx = i;
				final float fSpeech = speech, fRhythm = rhythm;
				net.minecraft.client.Minecraft.getInstance().execute(() -> {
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

	/** Декодирует IMA-ADPCM обратно в стандартный 16 kHz mono WAV (для Groq Whisper и Gemini!). */
	public static byte[] adpcmToWav(byte[] adpcm, int sampleRate) {
		int samples = adpcm.length * 2;
		int dataLen = samples * 2;
		ByteBuffer bb = ByteBuffer.allocate(44 + dataLen).order(ByteOrder.LITTLE_ENDIAN);
		bb.put(new byte[]{'R','I','F','F'});
		bb.putInt(36 + dataLen);
		bb.put(new byte[]{'W','A','V','E','f','m','t',' '});
		bb.putInt(16);
		bb.putShort((short) 1); // PCM
		bb.putShort((short) 1); // mono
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
