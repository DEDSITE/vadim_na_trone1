package ru.vadim.client.room;

import net.minecraft.client.Minecraft;
import net.minecraft.sounds.SoundSource;
import ru.vadim.VadimNaTrone;
import ru.vadim.world.Room6Beats;

import javax.sound.sampled.AudioFormat;
import javax.sound.sampled.AudioSystem;
import javax.sound.sampled.DataLine;
import javax.sound.sampled.SourceDataLine;
import java.io.DataInputStream;
import java.io.InputStream;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Точный плеер баттл-битов Комнаты 6 (9 битов из FreestyleBattle с переключением каждый раунд!).
 * Воспроизводит audio/beats/beat_<id>.adpcm с бесшовным циклом по firstBeat (без дрейфа фазы)
 * и отдаёт точные аудио-часы time() / timeAt(nano) / beatPos() для ShowHud, BattleFx и Vosk!
 */
public final class Room6BeatPlayer {
	private static final float GAIN = 0.48f;

	private static final int[] INDEX_TABLE = {-1,-1,-1,-1,2,4,6,8,-1,-1,-1,-1,2,4,6,8};
	private static final int[] STEP_TABLE = {
			7,8,9,10,11,12,13,14,16,17,19,21,23,25,28,31,34,37,41,45,
			50,55,60,66,73,80,88,97,107,118,130,143,157,173,190,209,230,253,279,307,
			337,371,408,449,494,544,598,658,724,796,876,963,1060,1166,1282,1411,1552,1707,1878,2066,
			2272,2499,2749,3024,3327,3660,4026,4428,4871,5358,5894,6484,7132,7845,8630,9493,10442,11487,12635,13899,
			15289,16818,18500,20350,22385,24623,27086,29794,32767
	};

	private record Track(short[] pcm, int sampleRate) {}
	private static final Map<String, Track> CACHE = new ConcurrentHashMap<>();

	private static volatile Room6Beats.Beat activeBeat = Room6Beats.DEFAULT;
	private static volatile boolean running = false;
	private static volatile int generation = 0;
	private static volatile int playEpoch = 0;
	private static volatile float targetVol = 0f;
	private static SourceDataLine activeLine = null;
	private static int activeRate = 24000;
	private static long lastFrames = -1L;
	private static long lastChangeNano = 0L;
	private static double lastTime = 0.0;
	private static long fallbackStartNano = 0L;
	private static Thread thread;

	private Room6BeatPlayer() {}

	public static Room6Beats.Beat currentBeat() { return activeBeat; }

	public static int playEpoch() { return playEpoch; }

	public static double bpm() { return activeBeat.bpm(); }

	public static double secPerBeat() { return activeBeat.beatLength(); }

	/** Включает/обновляет воспроизведение выбранного бита (с приглушением во время паузы). */
	public static void setActive(Minecraft mc, boolean play, boolean ducked) {
		if (!play || mc.isPaused() || mc.level == null) {
			targetVol = 0f;
			if (!play && running) stop();
			return;
		}
		float userVol = mc.options.getSoundSourceVolume(SoundSource.MASTER) * mc.options.getSoundSourceVolume(SoundSource.RECORDS);
		targetVol = GAIN * userVol * (ducked ? 0.52f : 1.0f);
		ensureStarted();
	}

	/** Переключает на новый бит раунда, сбрасывает фазу и СРАЗУ запускает воспроизведение (без задержки в 1 тик!). */
	public static synchronized void startBeat(Room6Beats.Beat beat) {
		stop();
		activeBeat = beat != null ? beat : Room6Beats.DEFAULT;
		activeLine = null;
		lastFrames = -1L;
		lastChangeNano = 0L;
		lastTime = 0.0;
		fallbackStartNano = 0L;
		Minecraft mc = Minecraft.getInstance();
		if (mc != null && mc.options != null) {
			float userVol = mc.options.getSoundSourceVolume(SoundSource.MASTER) * mc.options.getSoundSourceVolume(SoundSource.RECORDS);
			targetVol = GAIN * userVol;
		} else {
			targetVol = GAIN;
		}
		ensureStarted();
	}

	public static synchronized void restart() {
		startBeat(activeBeat);
	}

	/** 1-в-1 порт BeatPlayer.timeAt(nano) из FreestyleBattle: строго монотонные аудио-часы без дёрганья на Windows! */
	public static synchronized double timeAt(long nano) {
		SourceDataLine l = activeLine;
		if (l == null) {
			if (fallbackStartNano == 0L) return 0.0;
			double t = Math.max(0.0, (nano - fallbackStartNano) / 1_000_000_000.0);
			lastTime = Math.max(lastTime, t);
			return lastTime;
		}
		long frames = l.getLongFramePosition();
		if (frames != lastFrames) {
			lastFrames = frames;
			lastChangeNano = System.nanoTime();
		}
		if (frames == 0L) return 0.0;
		double dt = Math.min(0.1, Math.max(0.0, (nano - lastChangeNano) / 1_000_000_000.0));
		lastTime = Math.max(lastTime, frames / (double) activeRate + dt);
		return lastTime;
	}

	public static double time() {
		return timeAt(System.nanoTime());
	}

	/** Непрерывный номер доли с начала раунда (0.0, 1.0, 2.0...). */
	public static double beatPos() {
		return activeBeat.beatAt(time());
	}

	/** Текущая позиция внутри 4-дольного такта (0.0 .. 4.0). */
	public static double barBeat() {
		double b = beatPos();
		if (b < 0.0) return 0.0;
		return b % 4.0;
	}

	private static synchronized void ensureStarted() {
		if (running) return;
		running = true;
		final int gen = ++generation;
		final Room6Beats.Beat beat = activeBeat;
		thread = new Thread(() -> loop(gen, beat), "vadim-r6-beat-" + beat.id());
		thread.setDaemon(true);
		thread.start();
	}

	public static synchronized void stop() {
		running = false;
		generation++;
		targetVol = 0f;
		activeLine = null;
		fallbackStartNano = 0L;
		thread = null;
	}

	private static Track load(Room6Beats.Beat beat) {
		Track cached = CACHE.get(beat.id());
		if (cached != null) return cached;
		String path = "audio/beats/beat_" + beat.id() + ".adpcm";
		try (InputStream raw = Minecraft.getInstance().getResourceManager().open(VadimNaTrone.id(path));
			 DataInputStream in = new DataInputStream(raw)) {
			byte[] magic = new byte[4];
			in.readFully(magic);
			if (magic[0] != 'V' || magic[1] != 'I' || magic[2] != 'M' || magic[3] != 'A') {
				throw new IllegalStateException("Bad VIMA header");
			}
			int sr = in.readInt();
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
			Track t = new Track(out, sr);
			CACHE.put(beat.id(), t);
			return t;
		} catch (Throwable t) {
			VadimNaTrone.LOG.warn("[room6] Не удалось загрузить бит {} ({}): {}", beat.id(), path, t.toString());
			return null;
		}
	}

	private static void loop(int gen, Room6Beats.Beat beat) {
		Track tr = load(beat);
		if (tr == null) { running = false; return; }
		SourceDataLine line = null;
		try {
			int sr = tr.sampleRate();
			AudioFormat fmt = new AudioFormat(sr, 16, 1, true, false);
			line = (SourceDataLine) AudioSystem.getLine(new DataLine.Info(SourceDataLine.class, fmt));
			line.open(fmt, sr / 10 * 2); // ~100 мс буфер для минимальной задержки
			line.start();
			synchronized (Room6BeatPlayer.class) {
				if (running && generation == gen) {
					activeLine = line;
					activeRate = sr;
					lastFrames = -1L;
					lastChangeNano = System.nanoTime();
					lastTime = 0.0;
					fallbackStartNano = 0L;
					playEpoch++;
				}
			}

			short[] src = tr.pcm();
			int len = src.length;
			// При зацикливании возвращаемся точно на firstBeatSample, чтобы ритм никогда не плыл!
			int loopStart = Math.min(Math.max(0, (int) Math.round(beat.firstBeat() * sr)), Math.max(0, len - 1));
			int pos = 0;
			int chunk = 480; // 20 мс @ 24 kHz
			byte[] buf = new byte[chunk * 2];
			float vol = 0f;
			while (running && generation == gen) {
				float tv = targetVol;
				for (int i = 0; i < chunk; i++) {
					vol += (tv - vol) * 0.012f;
					int s = Math.max(-32768, Math.min(32767, Math.round(src[pos] * vol)));
					if (++pos >= len) pos = loopStart;
					buf[i * 2] = (byte) (s & 0xFF);
					buf[i * 2 + 1] = (byte) ((s >> 8) & 0xFF);
				}
				line.write(buf, 0, buf.length);
			}
		} catch (Throwable t) {
			synchronized (Room6BeatPlayer.class) {
				if (activeLine == null && fallbackStartNano == 0L) {
					fallbackStartNano = System.nanoTime();
					lastTime = 0.0;
					playEpoch++;
				}
			}
			VadimNaTrone.LOG.warn("[room6] Ошибка битплеера ({}): {}", beat.id(), t.toString());
		} finally {
			synchronized (Room6BeatPlayer.class) {
				if (activeLine == line) activeLine = null;
			}
			if (line != null) try { line.stop(); line.close(); } catch (Throwable ignored) {}
			if (generation == gen) running = false;
		}
	}
}
