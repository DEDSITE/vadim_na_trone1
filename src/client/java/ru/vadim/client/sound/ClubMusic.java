package ru.vadim.client.sound;

import net.minecraft.client.Minecraft;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.Mth;
import ru.vadim.VadimNaTrone;
import ru.vadim.client.ClientZone;
import ru.vadim.client.room.Room6Client;
import ru.vadim.world.Room6;
import ru.vadim.world.Room6Arena;

import javax.sound.sampled.AudioFormat;
import javax.sound.sampled.AudioSystem;
import javax.sound.sampled.DataLine;
import javax.sound.sampled.SourceDataLine;
import java.io.DataInputStream;
import java.io.InputStream;

/**
 * Негромкая фоновая клубная музыка из двух башен колонок на сцене Комнаты 6 «Клуб ТРОН».
 * Декодирует компактный моно IMA-ADPCM ресурс (audio/room6_club.adpcm) и рендерит в реальном времени
 * стерео-позиционно относительно двух башен колонок слева и справа от сцены (с затуханием расстояния,
 * поворотом панорамы при вращении головы и учётом ползунков MASTER * RECORDS в настройках игры).
 *
 * Плавно вступает при входе в Комнату 6 и плавно стихает, когда Вадим повержен (перед «Выйдет только один»).
 */
public final class ClubMusic {
	private static final float BASE_GAIN = 0.48f; // плотный клубный фон из колонок (но не перекрикивает войсчат!)
	private static final double SPK_LX = Room6Arena.CX - 7.5, SPK_RX = Room6Arena.CX + 8.5;
	private static final double SPK_Y = Room6Arena.FLOOR + 3.5, SPK_Z = Room6Arena.Z0 + 5.5;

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
	private static volatile boolean loading = false;
	private static volatile boolean failed = false;
	private static volatile boolean active = false;
	private static volatile boolean running = false;
	private static volatile float targetL = 0f, targetR = 0f;
	private static Thread thread;
	private static float fade = 0f;

	private ClubMusic() {}

	public static void tick(Minecraft mc) {
		boolean want = ClientZone.room6() && mc.player != null && mc.level != null
				&& !mc.isPaused()
				&& Room6Client.phase() == Room6.PHASE_IDLE;

		if (!want) {
			fade = Math.max(0f, fade - 0.06f);
			if (fade <= 0.001f) {
				targetL = 0f;
				targetR = 0f;
				active = false;
				if (!ClientZone.room6() || mc.level == null) stop();
				return;
			}
		} else {
			fade = Math.min(1f, fade + 0.025f); // плавное появление за ~2 сек
			active = true;
			ensureStarted();
		}

		if (mc.player == null) {
			targetL = 0f;
			targetR = 0f;
			return;
		}
		float optMaster = mc.options.getSoundSourceVolume(SoundSource.MASTER);
		float optRec = mc.options.getSoundSourceVolume(SoundSource.RECORDS);
		float userVol = optMaster * optRec;
		if (userVol <= 0.001f) {
			targetL = 0f;
			targetR = 0f;
			return;
		}

		// Позиционный 3D-расчёт от левой и правой башен колонок сцены
		double px = mc.player.getX(), py = mc.player.getEyeY(), pz = mc.player.getZ();
		float yawRad = (float) Math.toRadians(mc.player.getYRot());
		// Правый единичный вектор игрока в плоскости XZ (для Minecraft yaw: forward = (-sin, cos), right = (-cos, -sin))
		double rx = -Math.cos(yawRad);
		double rz = -Math.sin(yawRad);

		float gL = 0f, gR = 0f;
		double[][] spks = {{SPK_LX, SPK_Y, SPK_Z}, {SPK_RX, SPK_Y, SPK_Z}};
		for (double[] s : spks) {
			double dx = s[0] - px, dy = s[1] - py, dz = s[2] - pz;
			double dist = Math.sqrt(dx * dx + dy * dy + dz * dz);
			// Мягкое затухание на 44 блоках (слышно уверенно по всему клубу, мощнее у сцены!)
			float att = Mth.clamp(1.0f - (float) (dist / 44.0), 0.34f, 1.0f);
			att = att * att * 0.65f + att * 0.35f;
			double horiz = Math.sqrt(dx * dx + dz * dz);
			double pan = horiz > 0.25 ? Mth.clamp((dx * rx + dz * rz) / horiz, -1.0, 1.0) : 0.0;
			// Constant-power-подобное панорамирование (-1 = лево, +1 = право)
			float left = (float) Math.sqrt(0.5 * (1.0 - pan * 0.72));
			float right = (float) Math.sqrt(0.5 * (1.0 + pan * 0.72));
			gL += att * left * 0.62f;
			gR += att * right * 0.62f;
		}
		float master = BASE_GAIN * userVol * fade;
		targetL = Math.min(0.85f, gL * master);
		targetR = Math.min(0.85f, gR * master);
	}

	private static synchronized void ensureStarted() {
		if (failed || running) return;
		running = true;
		thread = new Thread(ClubMusic::audioLoop, "vadim-club-music");
		thread.setDaemon(true);
		thread.start();
	}

	public static synchronized void stop() {
		active = false;
		running = false;
		fade = 0f;
		targetL = 0f;
		targetR = 0f;
		thread = null;
	}

	private static boolean loadPcm() {
		if (pcm != null) return true;
		if (loading || failed) return false;
		loading = true;
		try (InputStream raw = Minecraft.getInstance().getResourceManager().open(VadimNaTrone.id("audio/room6_club.adpcm"));
			 DataInputStream in = new DataInputStream(raw)) {
			byte[] magic = new byte[4];
			in.readFully(magic);
			if (magic[0] != 'V' || magic[1] != 'I' || magic[2] != 'M' || magic[3] != 'A') {
				throw new IllegalStateException("Bad VIMA header");
			}
			sampleRate = in.readInt();
			int count = in.readInt();
			byte[] encoded = in.readAllBytes();
			short[] out = new short[count];
			int pred = 0, idx = 0, outPos = 0;
			for (int i = 0; i < encoded.length && outPos < count; i++) {
				int b = encoded[i] & 0xFF;
				for (int shift = 4; shift >= 0 && outPos < count; shift -= 4) {
					int nib = (b >> shift) & 0x0F;
					int step = STEP_TABLE[idx];
					int diff = step >> 3;
					if ((nib & 4) != 0) diff += step;
					if ((nib & 2) != 0) diff += step >> 1;
					if ((nib & 1) != 0) diff += step >> 2;
					if ((nib & 8) != 0) pred -= diff;
					else pred += diff;
					if (pred > 32767) pred = 32767;
					else if (pred < -32768) pred = -32768;
					idx += INDEX_TABLE[nib];
					if (idx < 0) idx = 0;
					else if (idx > 88) idx = 88;
					out[outPos++] = (short) pred;
				}
			}
			pcm = out;
			VadimNaTrone.LOG.info("[room6] Клубная музыка загружена: {} сэмплов @ {} Гц ({} сек)", count, sampleRate, count / sampleRate);
			return true;
		} catch (Throwable t) {
			VadimNaTrone.LOG.warn("[room6] Не удалось загрузить музыку колонок: {}", t.toString());
			failed = true;
			return false;
		} finally {
			loading = false;
		}
	}

	private static void audioLoop() {
		if (!loadPcm()) {
			running = false;
			return;
		}
		SourceDataLine line = null;
		try {
			AudioFormat fmt = new AudioFormat(sampleRate, 16, 2, true, false);
			DataLine.Info info = new DataLine.Info(SourceDataLine.class, fmt);
			line = (SourceDataLine) AudioSystem.getLine(info);
			line.open(fmt, sampleRate / 5 * 4); // ~200 мс буфер — без щелчков и с мгновенным откликом панорамы
			line.start();

			int chunkSamples = 512;
			byte[] buf = new byte[chunkSamples * 4];
			int pos = 0;
			float curL = 0f, curR = 0f;
			short[] src = pcm;
			int len = src.length;

			while (running) {
				if (!active && curL < 0.0005f && curR < 0.0005f) {
					Thread.sleep(30);
					continue;
				}
				float tL = targetL, tR = targetR;
				for (int i = 0; i < chunkSamples; i++) {
					// Плавное сглаживание громкости на каждом сэмпле (ноль щелчков!)
					curL += (tL - curL) * 0.004f;
					curR += (tR - curR) * 0.004f;
					int s = src[pos];
					if (++pos >= len) pos = 0;
					int l = Math.max(-32768, Math.min(32767, Math.round(s * curL)));
					int r = Math.max(-32768, Math.min(32767, Math.round(s * curR)));
					int o = i * 4;
					buf[o] = (byte) (l & 0xFF);
					buf[o + 1] = (byte) ((l >> 8) & 0xFF);
					buf[o + 2] = (byte) (r & 0xFF);
					buf[o + 3] = (byte) ((r >> 8) & 0xFF);
				}
				line.write(buf, 0, buf.length);
			}
		} catch (Throwable t) {
			VadimNaTrone.LOG.warn("[room6] Ошибка аудио-линии колонок: {}", t.toString());
		} finally {
			if (line != null) {
				try { line.stop(); line.close(); } catch (Throwable ignored) {}
			}
			running = false;
		}
	}
}
