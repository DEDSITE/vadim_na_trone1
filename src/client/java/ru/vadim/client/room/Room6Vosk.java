package ru.vadim.client.room;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.sun.jna.Native;
import com.sun.jna.NativeLibrary;
import com.sun.jna.Platform;
import com.sun.jna.Pointer;
import net.minecraft.client.Minecraft;
import ru.vadim.VadimNaTrone;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * Локальный движок распознавания русской речи Vosk (1-в-1 порт Voice.java из FreestyleBattle).
 * - Работает прямо на ПК каждого игрока через встроенный JNA — БЕЗ VPN и API-ключей.
 * - Поддерживает точные аудио-таймстампы каждого слова Word(text, start, end, conf, partial)
 *   для идеальной привязки к доле бита, а также свободный режим (openFreeDictation) для живого теста
 *   микрофона в Room6MicScreen!
 * - На Windows корректно кодирует путь через sun.jnu.encoding (кириллические имена папок пользователя не ломаются!).
 */
public final class Room6Vosk {
	public static final float SAMPLE_RATE = 16000.0f;
	private static final String MODEL_NAME = "vosk-model-small-ru-0.22";

	private static volatile Pointer modelPtr = null;
	private static volatile boolean loading = false;
	private static volatile boolean nativesLoaded = false;
	private static volatile String lastError = "";

	public record Word(String text, double start, double end, float conf, boolean partial) {}

	public static final class Lib {
		private static boolean registered = false;
		private Lib() {}

		static synchronized void register(NativeLibrary lib) {
			if (registered) return;
			Native.register(Lib.class, lib);
			registered = true;
		}

		public static native void vosk_set_log_level(int level);
		public static native Pointer vosk_model_new(byte[] path);
		public static native void vosk_model_free(Pointer model);
		public static native Pointer vosk_recognizer_new(Pointer model, float sampleRate);
		public static native Pointer vosk_recognizer_new_grm(Pointer model, float sampleRate, byte[] grammarJson);
		public static native void vosk_recognizer_set_words(Pointer rec, int words);
		public static native void vosk_recognizer_set_partial_words(Pointer rec, int partialWords);
		public static native int vosk_recognizer_accept_waveform(Pointer rec, byte[] data, int length);
		public static native Pointer vosk_recognizer_result(Pointer rec);
		public static native Pointer vosk_recognizer_partial_result(Pointer rec);
		public static native Pointer vosk_recognizer_final_result(Pointer rec);
		public static native void vosk_recognizer_free(Pointer rec);

		static byte[] cstr(String s) {
			byte[] b = s.getBytes(StandardCharsets.UTF_8);
			byte[] z = new byte[b.length + 1];
			System.arraycopy(b, 0, z, 0, b.length);
			return z;
		}

		/** Как Voice.encodePath в FreestyleBattle: на Windows используем системную кодировку путей. */
		static byte[] encodePath(String path) {
			Charset cs = StandardCharsets.UTF_8;
			if (Platform.isWindows()) {
				try {
					String jnu = System.getProperty("sun.jnu.encoding");
					if (jnu != null && !jnu.isEmpty()) cs = Charset.forName(jnu);
				} catch (Exception ignored) {}
			}
			byte[] b = path.getBytes(cs);
			byte[] z = new byte[b.length + 1];
			System.arraycopy(b, 0, z, 0, b.length);
			return z;
		}

		static String utf8(Pointer p) {
			return p == null ? "" : p.getString(0L, StandardCharsets.UTF_8.name());
		}
	}

	/** Активная сессия распознавания (грамматическая для баттла или свободная для теста микрофона). */
	public static final class Session implements AutoCloseable {
		private Pointer rec;

		private Session(Pointer rec) {
			this.rec = rec;
		}

		public synchronized List<Word> feed(byte[] pcm, int len) {
			if (rec == null || len <= 0) return List.of();
			try {
				int done = Lib.vosk_recognizer_accept_waveform(rec, pcm, len);
				if (done != 0) {
					return parseWords(Lib.utf8(Lib.vosk_recognizer_result(rec)), "result", false);
				} else {
					return parseWords(Lib.utf8(Lib.vosk_recognizer_partial_result(rec)), "partial_result", true);
				}
			} catch (Throwable t) {
				return List.of();
			}
		}

		/** Упрощённый текстовый вывод для свободного теста в MicScreen. */
		public synchronized String feedText(byte[] pcm, int len) {
			if (rec == null || len <= 0) return "";
			try {
				int done = Lib.vosk_recognizer_accept_waveform(rec, pcm, len);
				String json = done != 0
						? Lib.utf8(Lib.vosk_recognizer_result(rec))
						: Lib.utf8(Lib.vosk_recognizer_partial_result(rec));
				if (json == null || json.isBlank()) return "";
				JsonObject obj = JsonParser.parseString(json).getAsJsonObject();
				String key = done != 0 ? "text" : "partial";
				return obj.has(key) ? obj.get(key).getAsString().trim() : "";
			} catch (Throwable t) {
				return "";
			}
		}

		public synchronized List<Word> flush() {
			if (rec == null) return List.of();
			try {
				return parseWords(Lib.utf8(Lib.vosk_recognizer_final_result(rec)), "result", false);
			} catch (Throwable t) {
				return List.of();
			}
		}

		@Override
		public synchronized void close() {
			if (rec != null) {
				try { Lib.vosk_recognizer_free(rec); } catch (Throwable ignored) {}
				rec = null;
			}
		}
	}

	private Room6Vosk() {}

	public static boolean isReady() { return modelPtr != null; }
	public static boolean isLoading() { return loading; }
	public static String error() { return lastError; }

	public static synchronized void preloadAsync() {
		if (modelPtr != null || loading) return;
		loading = true;
		lastError = "";
		Path root = Minecraft.getInstance().gameDirectory.toPath().resolve("vadim_vosk");
		Thread t = new Thread(() -> {
			try {
				long t0 = System.currentTimeMillis();
				loadNatives(root);
				Path modelDir = extractModel(root);
				Pointer ptr = Lib.vosk_model_new(Lib.encodePath(modelDir.toAbsolutePath().toString()));
				if (ptr == null) throw new IOException("vosk_model_new вернул null");
				modelPtr = ptr;
				VadimNaTrone.LOG.info("[room6-vosk] Русская модель Vosk готова за {} мс!", System.currentTimeMillis() - t0);
			} catch (Throwable ex) {
				lastError = ex.getMessage() != null ? ex.getMessage() : ex.getClass().getSimpleName();
				VadimNaTrone.LOG.warn("[room6-vosk] Не удалось загрузить Vosk ({}): резерв SPACE", lastError);
			} finally {
				loading = false;
			}
		}, "vadim-r6-vosk-load");
		t.setDaemon(true);
		t.start();
	}

	/** Открывает грамматическую сессию строго на целевые рифмы раунда (+ варианты с е/ё + [unk]). */
	public static Session openGrammar(Collection<String> targetWords) {
		Pointer m = modelPtr;
		if (m == null || targetWords == null || targetWords.isEmpty()) return null;
		try {
			Set<String> vocab = new LinkedHashSet<>();
			for (String w : targetWords) {
				if (w == null || w.isBlank()) continue;
				String lo = w.trim().toLowerCase(Locale.ROOT);
				vocab.add(lo);
				vocab.add(lo.replace('ё', 'е'));
			}
			JsonArray arr = new JsonArray();
			for (String w : vocab) arr.add(w);
			arr.add("[unk]");
			Pointer rec = Lib.vosk_recognizer_new_grm(m, SAMPLE_RATE, Lib.cstr(arr.toString()));
			if (rec == null) return null;
			Lib.vosk_recognizer_set_words(rec, 1);
			Lib.vosk_recognizer_set_partial_words(rec, 1);
			return new Session(rec);
		} catch (Throwable t) {
			VadimNaTrone.LOG.warn("[room6-vosk] Ошибка создания grammar recognizer: {}", t.toString());
			return null;
		}
	}

	/** Открывает свободную русскую диктовку (для живого теста микрофона в Room6MicScreen!). */
	public static Session openFreeDictation() {
		Pointer m = modelPtr;
		if (m == null) return null;
		try {
			Pointer rec = Lib.vosk_recognizer_new(m, SAMPLE_RATE);
			if (rec == null) return null;
			return new Session(rec);
		} catch (Throwable t) {
			return null;
		}
	}

	/** Свободная русская диктовка с таймстампами каждого слова (для анти-халтурной проверки строк локальным Vosk). */
	public static Session openFreeDictationWords() {
		Pointer m = modelPtr;
		if (m == null) return null;
		try {
			Pointer rec = Lib.vosk_recognizer_new(m, SAMPLE_RATE);
			if (rec == null) return null;
			Lib.vosk_recognizer_set_words(rec, 1);
			return new Session(rec);
		} catch (Throwable t) {
			return null;
		}
	}

	/** Строгое сопоставление целевого слова-рифмы (точное совпадение или падежное окончание от 4+ букв, без левых подстрок). */
	public static boolean matchesRhyme(String heard, String target) {
		if (heard == null || target == null) return false;
		String h = normalize(heard);
		String t = normalize(target);
		if (h.isEmpty() || t.isEmpty()) return false;
		if (h.equals(t)) return true;
		if (t.length() >= 4 && h.length() >= 4) {
			int minLen = Math.min(h.length(), t.length());
			int maxLen = Math.max(h.length(), t.length());
			if (maxLen - minLen <= 2) {
				int reqPrefix = Math.max(4, t.length() - 1);
				if (minLen >= reqPrefix && h.regionMatches(0, t, 0, reqPrefix)) return true;
			}
		}
		return false;
	}

	public static String normalize(String s) {
		return s.trim().toLowerCase(Locale.ROOT).replace('ё', 'е').replaceAll("[^а-яa-z]", "");
	}

	private static synchronized void loadNatives(Path root) throws IOException {
		if (nativesLoaded) return;
		String subdir;
		String[] files;
		if (Platform.isWindows() && Platform.is64Bit() && !Platform.isARM()) {
			subdir = "win32-x86-64";
			files = new String[]{"libwinpthread-1.dll", "libgcc_s_seh-1.dll", "libstdc++-6.dll", "libvosk.dll"};
		} else if (Platform.isMac()) {
			subdir = "darwin";
			files = new String[]{"libvosk.dylib"};
		} else {
			throw new IOException("ОС не поддерживается для Vosk: " + System.getProperty("os.name") + "/" + System.getProperty("os.arch"));
		}

		Path natDir = root.resolve("natives").resolve("vosk-0.3.45").resolve(subdir);
		Files.createDirectories(natDir);
		for (String f : files) {
			Path dst = natDir.resolve(f);
			if (!Files.exists(dst) || Files.size(dst) == 0) {
				String res = "/vadim_vosk/natives/" + subdir + "/" + f;
				try (InputStream in = Room6Vosk.class.getResourceAsStream(res)) {
					if (in == null) throw new IOException("Отсутствует ресурс " + res);
					Path tmp = dst.resolveSibling(f + ".tmp");
					Files.copy(in, tmp, StandardCopyOption.REPLACE_EXISTING);
					Files.move(tmp, dst, StandardCopyOption.REPLACE_EXISTING);
				}
			}
		}

		for (int i = 0; i < files.length - 1; i++) {
			System.load(natDir.resolve(files[i]).toAbsolutePath().toString());
		}
		Path mainLib = natDir.resolve(files[files.length - 1]).toAbsolutePath();
		NativeLibrary lib = NativeLibrary.getInstance(mainLib.toString());
		Lib.register(lib);
		try { Lib.vosk_set_log_level(-1); } catch (Throwable ignored) {}
		nativesLoaded = true;
	}

	private static synchronized Path extractModel(Path root) throws IOException {
		Path modelDir = root.resolve("models").resolve(MODEL_NAME);
		Path marker = modelDir.resolve(".done");
		if (Files.exists(marker)) return modelDir;

		Files.createDirectories(modelDir.getParent());
		String res = "/vadim_vosk/" + MODEL_NAME + ".zip";
		try (InputStream raw = Room6Vosk.class.getResourceAsStream(res)) {
			if (raw == null) throw new IOException("Отсутствует модель " + res);
			try (ZipInputStream zis = new ZipInputStream(raw)) {
				ZipEntry ze;
				while ((ze = zis.getNextEntry()) != null) {
					String name = ze.getName();
					if (name.contains("..")) continue;
					Path out = modelDir.getParent().resolve(name).normalize();
					if (!out.startsWith(modelDir.getParent())) continue;
					if (ze.isDirectory()) {
						Files.createDirectories(out);
					} else {
						Files.createDirectories(out.getParent());
						Files.copy(zis, out, StandardCopyOption.REPLACE_EXISTING);
					}
				}
			}
		}
		Files.createDirectories(modelDir);
		Files.writeString(marker, "ok", StandardCharsets.UTF_8);
		return modelDir;
	}

	private static List<Word> parseWords(String json, String arrayKey, boolean partial) {
		List<Word> out = new ArrayList<>();
		if (json == null || json.isBlank()) return out;
		try {
			JsonObject obj = JsonParser.parseString(json).getAsJsonObject();
			if (!obj.has(arrayKey) || !obj.get(arrayKey).isJsonArray()) return out;
			for (JsonElement el : obj.getAsJsonArray(arrayKey)) {
				if (!el.isJsonObject()) continue;
				JsonObject wo = el.getAsJsonObject();
				if (!wo.has("word")) continue;
				String w = wo.get("word").getAsString();
				if (w == null || w.isBlank() || "[unk]".equals(w)) continue;
				double start = wo.has("start") ? wo.get("start").getAsDouble() : 0.0;
				double end = wo.has("end") ? wo.get("end").getAsDouble() : start;
				float conf = wo.has("conf") ? wo.get("conf").getAsFloat() : 1.0f;
				out.add(new Word(w, start, end, conf, partial));
			}
		} catch (Throwable ignored) {}
		return out;
	}
}
