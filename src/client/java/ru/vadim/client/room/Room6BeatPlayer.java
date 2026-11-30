package ru.vadim.client.room;

import net.minecraft.client.Minecraft;
import net.minecraft.sounds.SoundSource;
import ru.vadim.VadimNaTrone;

import javax.sound.sampled.AudioFormat;
import javax.sound.sampled.AudioSystem;
import javax.sound.sampled.DataLine;
import javax.sound.sampled.SourceDataLine;
import java.io.DataInputStream;
import java.io.InputStream;

/**
 * Плеер единого постоянного баттл-бита Комнаты 6 (из референса: бит 18 «Scratch & Spank», 99.89 BPM).
 * Воспроизводит audio/room6_beat.adpcm в бесшовном цикле через SourceDataLine и отдаёт точную
 * позицию в долях бита для ритм-полосы HUD и детектора попадания в бит.
 */
public final class Room6BeatPlayer {
	public static final double BPM = 99.89;
	public static final double FIRST_BEAT_SEC = 0.0207;
	public static final double SEC_PER_BEAT = 60.0 / BPM;
	private static final float GAIN = 0.42f;

	private static final int[] INDEX_TABLE = {-1,-1,-1,-1,2,4,6,8,-1,-1,-1,-1,2,4,6,8};
	private static final int[] STEP_TABLE = {
			7,8,9,10,11,12,13,14,16,17,19,21,23,25,28,31,34,37,41,45,
			50,55,60,66,73,80,88,97,107,118,130,143,157,173,190,209,230,253,279,307,
			337,371,408,449,494,544,598,658,724,796,876,963,1060,1166,1282,1411,1552,1707,1878,2066,
			2272,2499,2749,3024,3327,3660,4026,4428,4871,5358,5894,6484,7132,7845,8630,9493,10442,11487,12635,13899,
			15289,16818,18500,20350,22385,24623,27086,29794,32767
	};

	private static short[] pcm;
	private static int sampleRate = 24000;
	private static volatile boolean failed = false;
	private static volatile boolean running = false;
	private static volatile float targetVol = 0f;
	private static volatile long playedSamples = 0;
	private static volatile long startNano = 0;
	private static Thread thread;

	private Room6BeatPlayer() {}

	public static void setActive(Minecraft mc, boolean play, boolean ducked) {
		if (!play || mc.isPaused() || mc.level == null) {
			targetVol = 0f;
			if (!play && running) stop();
			return;
		}
		float userVol = mc.options.getSoundSourceVolume(SoundSource.MASTER) * mc.options.getSoundSourceVolume(SoundSource.RECORDS);
		targetVol = GAIN * userVol * (ducked ? 0.35f : 1.0f);
		ensureStarted();
	}

	/** Сбросить фазу бита на 0 в начале раунда. */
	public static synchronized void restart() {
		stop();
		startNano = System.nanoTime();
		playedSamples = 0;
	}

	public static double elapsedSec() {
		if (startNano == 0) return 0.0;
		return (System.nanoTime() - startNano) / 1_000_000_000.0;
	}

	/** Текущая позиция внутри 4-дольного такта (0.0 .. 4.0). */
	public static double barBeat() {
		double t = Math.max(0.0, elapsedSec() - FIRST_BEAT_SEC);
		return (t / SEC_PER_BEAT) % 4.0;
	}

	private static synchronized void ensureStarted() {
		if (failed || running) return;
		running = true;
		if (startNano == 0) startNano = System.nanoTime();
		thread = new Thread(Room6BeatPlayer::loop, "vadim-r6-beat");
		thread.setDaemon(true);
		thread.start();
	}

	public static synchronized void stop() {
		running = false;
		targetVol = 0f;
		thread = null;
	}

	private static boolean load() {
		if (pcm != null) return true;
		if (failed) return false;
		try (InputStream raw = Minecraft.getInstance().getResourceManager().open(VadimNaTrone.id("audio/room6_beat.adpcm"));
			 DataInputStream in = new DataInputStream(raw)) {
			byte[] magic = new byte[4];
			in.readFully(magic);
			if (magic[0] != 'V' || magic[1] != 'I' || magic[2] != 'M' || magic[3] != 'A') throw new IllegalStateException("Bad VIMA");
			sampleRate = in.readInt();
			int count = in.readInt();
			byte[] enc = in.readAllBytes();
			short[] out = new short[count];
			int pred = 0, idx = 0, p = 0;
			for (int i = 0; i < enc.length && p < count; i++) {
				int b = enc[i] & 0xFF;
				for (int sh = 4; sh >= 0 && p < count; sh -= 4) {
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
					out[p++] = (short) pred;
				}
			}
			pcm = out;
			return true;
		} catch (Throwable t) {
			VadimNaTrone.LOG.warn("[room6] Не удалось загрузить баттл-бит: {}", t.toString());
			failed = true;
			return false;
		}
	}

	private static void loop() {
		if (!load()) { running = false; return; }
		SourceDataLine line = null;
		try {
			AudioFormat fmt = new AudioFormat(sampleRate, 16, 1, true, false);
			line = (SourceDataLine) AudioSystem.getLine(new DataLine.Info(SourceDataLine.class, fmt));
			line.open(fmt, sampleRate / 8 * 2);
			line.start();
			startNano = System.nanoTime();

			short[] src = pcm;
			int len = src.length;
			int pos = 0;
			int chunk = 512;
			byte[] buf = new byte[chunk * 2];
			float vol = 0f;
			while (running) {
				float tv = targetVol;
				for (int i = 0; i < chunk; i++) {
					vol += (tv - vol) * 0.008f;
					int s = Math.max(-32768, Math.min(32767, Math.round(src[pos] * vol)));
					if (++pos >= len) pos = 0;
					buf[i * 2] = (byte) (s & 0xFF);
					buf[i * 2 + 1] = (byte) ((s >> 8) & 0xFF);
				}
				line.write(buf, 0, buf.length);
				playedSamples += chunk;
			}
		} catch (Throwable t) {
			VadimNaTrone.LOG.warn("[room6] Ошибка битплеера: {}", t.toString());
		} finally {
			if (line != null) try { line.stop(); line.close(); } catch (Throwable ignored) {}
			running = false;
		}
	}
}
