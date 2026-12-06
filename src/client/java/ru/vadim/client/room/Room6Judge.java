package ru.vadim.client.room;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import ru.vadim.VadimNaTrone;
import ru.vadim.net.HubPayloads;

import java.io.ByteArrayOutputStream;
import java.net.InetSocketAddress;
import java.net.ProxySelector;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.function.Consumer;

/**
 * Клиентский ИИ-судья для рэп-баттла 3 MC vs Вадим (Комната 6):
 * - Работает у ЛЮБОГО одного игрока в пати с ключом (не важно, кто хостит сервер!).
 * - Поддерживает бесплатный Groq (gsk_... -> Whisper-large-v3-turbo + Llama-3.3-70b),
 *   бесплатный Google Gemini (AIza... -> gemini-2.5-flash напрямую по WAV-аудио!) и любой custom OpenAI URL.
 * - Поддерживает локальный HTTP-прокси (например 127.0.0.1:10808 от Hiddify/v2rayN), чтобы не трогать пинг Radmin!
 * - Настройки сохраняются локально в config/vadim-judge.properties и никогда не светятся в чате.
 */
public final class Room6Judge {
	private static final Path CONFIG_PATH = FabricLoader.getInstance().getConfigDir().resolve("vadim-judge.properties");

	private static String apiKey = "";
	private static String customUrl = "";
	private static String modelOverride = "";
	private static String proxySpec = ""; // host:port
	private static String micName = "";

	// Буфер входящих от сервера записей раунда для судейства
	private static int relayRound = -1;
	private static int relayExpected = 0;
	private static String relayVadimVerse = "";
	private static final Map<Integer, PlayerClip> relayClips = new HashMap<>();

	private static final class PlayerClip {
		String name = "";
		String rhymes = "";
		String voskTranscript = "";
		float speech, rhythm;
		int totalChunks = 1;
		final Map<Integer, byte[]> chunks = new HashMap<>();
		boolean complete() { return chunks.size() >= totalChunks; }
		byte[] join() {
			ByteArrayOutputStream out = new ByteArrayOutputStream();
			for (int i = 0; i < totalChunks; i++) {
				byte[] c = chunks.get(i);
				if (c != null) out.writeBytes(c);
			}
			return out.toByteArray();
		}
	}

	private Room6Judge() {}

	public static void load() {
		try {
			if (!Files.exists(CONFIG_PATH)) return;
			Properties p = new Properties();
			try (var in = Files.newInputStream(CONFIG_PATH)) { p.load(in); }
			apiKey = p.getProperty("api_key", "").trim();
			customUrl = p.getProperty("custom_url", "").trim();
			modelOverride = p.getProperty("model", "").trim();
			proxySpec = p.getProperty("proxy", "").trim();
			micName = p.getProperty("mic", "").trim();
		} catch (Throwable t) {
			VadimNaTrone.LOG.warn("[judge] Ошибка чтения конфига: {}", t.toString());
		}
	}

	public static void save() {
		try {
			Files.createDirectories(CONFIG_PATH.getParent());
			Properties p = new Properties();
			p.setProperty("api_key", apiKey);
			p.setProperty("custom_url", customUrl);
			p.setProperty("model", modelOverride);
			p.setProperty("proxy", proxySpec);
			p.setProperty("mic", micName);
			try (var out = Files.newOutputStream(CONFIG_PATH)) {
				p.store(out, "Vadim na Trone — AI Rap Battle Judge (Groq / Gemini / Custom URL + Proxy)");
			}
		} catch (Throwable t) {
			VadimNaTrone.LOG.warn("[judge] Ошибка сохранения конфига: {}", t.toString());
		}
	}

	public static boolean isReady() { return !apiKey.isEmpty(); }
	public static String micName() { return micName; }
	public static String proxySpec() { return proxySpec; }
	public static String customUrl() { return customUrl; }

	public static String providerName() {
		if (apiKey.isEmpty()) return "offline";
		if (!customUrl.isEmpty()) return "custom";
		if (apiKey.startsWith("gsk_")) return "groq";
		if (apiKey.startsWith("AIza")) return "gemini";
		return "openai";
	}

	public static void setApiKey(String key) {
		apiKey = key == null ? "" : key.trim();
		save();
		announceToServer();
	}

	public static void setProxy(String spec) {
		proxySpec = (spec == null || spec.equalsIgnoreCase("off") || spec.equalsIgnoreCase("none")) ? "" : spec.trim();
		save();
	}

	public static void setCustomUrl(String url) {
		customUrl = (url == null || url.equalsIgnoreCase("default") || url.equalsIgnoreCase("off")) ? "" : url.trim();
		save();
		announceToServer();
	}

	public static void setMicName(String name) {
		micName = (name == null || name.equalsIgnoreCase("default")) ? "" : name.trim();
		save();
	}

	public static void announceToServer() {
		Minecraft mc = Minecraft.getInstance();
		mc.execute(() -> {
			if (mc.getConnection() != null && ClientPlayNetworking.canSend(HubPayloads.Room6JudgeReady.TYPE)) {
				ClientPlayNetworking.send(new HubPayloads.Room6JudgeReady(isReady(), providerName()));
			}
		});
	}

	private static HttpClient buildClient() {
		HttpClient.Builder b = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(8));
		if (!proxySpec.isEmpty()) {
			String clean = proxySpec.replace("http://", "").replace("https://", "");
			String[] parts = clean.split(":");
			if (parts.length == 2) {
				try {
					int port = Integer.parseInt(parts[1].trim());
					b.proxy(ProxySelector.of(new InetSocketAddress(parts[0].trim(), port)));
				} catch (Exception ignored) {}
			}
		}
		return b.build();
	}

	/** Быстрый тест ключа и соединения прямо в Хабе (/vadimjudge test). */
	public static void testAsync(Consumer<String> onResult) {
		if (!isReady()) {
			onResult.accept("Ключ не задан! Напиши: /vadimjudge key <ключ_Groq_или_Gemini>");
			return;
		}
		new Thread(() -> {
			long t0 = System.currentTimeMillis();
			try {
				String prov = providerName();
				HttpClient http = buildClient();
				if (prov.equals("gemini")) {
					String model = modelOverride.isEmpty() ? "gemini-2.5-flash" : modelOverride;
					String url = "https://generativelanguage.googleapis.com/v1beta/models/" + model + ":generateContent?key=" + apiKey;
					String body = "{\"contents\":[{\"parts\":[{\"text\":\"Ответь одним словом: ГОТОВ\"}]}]}";
					HttpRequest req = HttpRequest.newBuilder(URI.create(url))
							.timeout(Duration.ofSeconds(10))
							.header("Content-Type", "application/json")
							.POST(HttpRequest.BodyPublishers.ofString(body))
							.build();
					HttpResponse<String> r = http.send(req, HttpResponse.BodyHandlers.ofString());
					if (r.statusCode() != 200) throw new RuntimeException("HTTP " + r.statusCode() + ": " + shortErr(r.body()));
				} else {
					String url = !customUrl.isEmpty() ? customUrl
							: prov.equals("groq") ? "https://api.groq.com/openai/v1/chat/completions"
							: "https://api.openai.com/v1/chat/completions";
					String model = !modelOverride.isEmpty() ? modelOverride
							: prov.equals("groq") ? "llama-3.3-70b-versatile" : "gpt-4o-mini";
					JsonObject root = new JsonObject();
					root.addProperty("model", model);
					root.addProperty("max_tokens", 16);
					JsonArray msgs = new JsonArray();
					JsonObject m = new JsonObject();
					m.addProperty("role", "user");
					m.addProperty("content", "Ответь одним словом: ГОТОВ");
					msgs.add(m);
					root.add("messages", msgs);
					HttpRequest req = HttpRequest.newBuilder(URI.create(url))
							.timeout(Duration.ofSeconds(10))
							.header("Authorization", "Bearer " + apiKey)
							.header("Content-Type", "application/json")
							.POST(HttpRequest.BodyPublishers.ofString(root.toString()))
							.build();
					HttpResponse<String> r = http.send(req, HttpResponse.BodyHandlers.ofString());
					if (r.statusCode() != 200) throw new RuntimeException("HTTP " + r.statusCode() + ": " + shortErr(r.body()));
				}
				long ms = System.currentTimeMillis() - t0;
				onResult.accept("ИИ-судья (" + prov.toUpperCase() + ") работает! Ответ за " + ms + " мс"
						+ (proxySpec.isEmpty() ? "" : " (прокси " + proxySpec + ")"));
			} catch (Throwable t) {
				onResult.accept("Ошибка ИИ-судьи (" + providerName() + "): " + t.getMessage());
			}
		}, "vadim-judge-test").start();
	}

	/** Сервер прислал очередной чанк записи одного из 3 MC на судейство. */
	public static synchronized void onRelay(HubPayloads.Room6JudgeRelay p) {
		if (p.roundNum() != relayRound) {
			relayRound = p.roundNum();
			relayExpected = Math.max(1, p.totalPlayers());
			relayVadimVerse = p.vadimVerse();
			relayClips.clear();
		}
		PlayerClip clip = relayClips.computeIfAbsent(p.playerIdx(), k -> new PlayerClip());
		clip.name = p.playerName();
		clip.rhymes = p.rhymes();
		if (p.transcript() != null && !p.transcript().isEmpty()) clip.voskTranscript = p.transcript();
		clip.speech = p.speechRatio();
		clip.rhythm = p.rhythmScore();
		clip.totalChunks = Math.max(1, p.totalChunks());
		clip.chunks.put(p.chunkIdx(), p.data());

		if (relayClips.size() >= relayExpected && relayClips.values().stream().allMatch(PlayerClip::complete)) {
			final int round = relayRound;
			final String vVerse = relayVadimVerse;
			final List<PlayerClip> clips = new java.util.ArrayList<>();
			for (int i = 0; i < relayExpected; i++) {
				PlayerClip c = relayClips.get(i);
				if (c != null) clips.add(c);
			}
			relayClips.clear();
			new Thread(() -> evaluateAndReply(round, vVerse, clips), "vadim-judge-eval").start();
		}
	}

	private static void evaluateAndReply(int round, String vadimVerse, List<PlayerClip> clips) {
		try {
			if (!isReady()) throw new IllegalStateException("Ключ не задан");
			String prov = providerName();
			String jsonText;
			if (prov.equals("gemini")) {
				jsonText = callGemini(vadimVerse, clips);
			} else if (prov.equals("groq")) {
				jsonText = callGroq(vadimVerse, clips);
			} else {
				jsonText = callCustomOpenAi(vadimVerse, clips);
			}
			JsonObject obj = extractJson(jsonText);
			boolean teamWon = "team".equalsIgnoreCase(str(obj, "winner", "vadim"));
			int tScore = clamp10(num(obj, "team_score", teamWon ? 8 : 4));
			int vScore = clamp10(num(obj, "vadim_score", teamWon ? 5 : 8));
			String mvp = str(obj, "mvp", clips.isEmpty() ? "MC" : clips.get(0).name);
			String worst = str(obj, "worst", clips.isEmpty() ? "MC" : clips.get(clips.size() - 1).name);
			String comment = str(obj, "comment", teamWon ? "Толпа орёт за вас, Вадим в ахуе!" : "Вадим переехал команду по биту.");
			String roast = str(obj, "roast", "промямлил в микрофон и сбился с бита");
			sendVerdict(new HubPayloads.Room6JudgeVerdict(round, true, teamWon, tScore, vScore, mvp, worst, comment, roast, ""));
		} catch (Throwable t) {
			VadimNaTrone.LOG.warn("[judge] Сбой ИИ-судьи в раунде {}: {}", round, t.toString());
			sendVerdict(new HubPayloads.Room6JudgeVerdict(round, false, false, 0, 0, "", "", "", "",
					t.getMessage() == null ? t.getClass().getSimpleName() : t.getMessage()));
		}
	}

	private static String buildPrompt(String vadimVerse, List<PlayerClip> clips, List<String> transcripts) {
		StringBuilder sb = new StringBuilder();
		sb.append("Ты — МАКСИМАЛЬНО СТРОГИЙ, ПРИДИРЧИВЫЙ и дерзкий судья финального рэп-баттла (СЛОЖНОСТЬ 5/5 — ФИНАЛЬНЫЙ БОСС) в игре «Вадим на Троне».\n");
		sb.append("Команда игроков-MC по очереди баттлится против злого босса MC Вадима. Базовый уровень Вадима — 75 из 100.\n\n");
		sb.append("Куплет MC Вадима в этом раунде:\n").append(vadimVerse).append("\n\n");
		sb.append("Участники команды в этом раунде (каждому даны 4 заданных слова-рифмы, по 1 на строку):\n");
		for (int i = 0; i < clips.size(); i++) {
			PlayerClip c = clips.get(i);
			sb.append(i + 1).append(". Ник: ").append(c.name)
					.append(" | Заданные слова-цели: ").append(c.rhymes)
					.append(" | Активность микрофона: ").append(Math.round(c.speech * 100)).append("%")
					.append(" | Попадание в бит: ").append(Math.round(c.rhythm)).append("%");
			if (transcripts != null && i < transcripts.size()) {
				sb.append("\n   Расшифровка Whisper: «").append(transcripts.get(i)).append("»");
			} else if (c.voskTranscript != null && !c.voskTranscript.isEmpty()) {
				sb.append("\n   Черновик Vosk (проверяй по аудио!): «").append(c.voskTranscript).append("»");
			}
			sb.append("\n");
		}
		sb.append("\nЖЁСТКИЕ ПРАВИЛА СУДЕЙСТВА (МАКСИМАЛЬНАЯ ПРИДИРЧИВОСТЬ, как Тир 5 Босс в FreestyleBattle):\n");
		sb.append("1. ГЛАВНОЕ ПРАВИЛО ПРОТИВ ХАЛТУРЫ И БРЕДА: каждая строка ДОЛЖНА по смыслу вести к своему слову-цели, быть в рифму и иметь мысль/панч!\n");
		sb.append("   Калибровка халтуры: «я иду домой шкаф помидор ТРОН / телефон зелёный куртка ЗАКОН» или набор бессвязных слов с прилепленным в конце целевым словом — ЭТО ПОЗОР И 100% ПРОИГРЫШ (ставь team_score 1..3 и ОБЯЗАТЕЛЬНО отдавай раунд \"vadim\"!).\n");
		sb.append("   Не засчитывай победу только потому, что игрок произнёс последние слова! Нужны РЕАЛЬНЫЕ связные строки, рифма и ритм!\n");
		sb.append("2. Тишина, бормотание, повторение одних и тех же слов («бла бла», «раз два») или слив хотя бы ОДНОГО участника команды — жёсткий минус всей команде, победа \"vadim\"!\n");
		sb.append("3. Отдавай победу \"team\" ТОЛЬКО если команда реально выдала связные, рифмованные, смешные или жёсткие панчи по теме баттла/Вадима и уверенно перебила куплет Вадима.\n");
		sb.append("4. Мат и жёсткие оскорбления Вадима в рамках баттла — это НОРМА и плюс к подаче, за мат оценку НЕ снижай.\n");
		sb.append("5. В \"worst\" укажи ТОЧНЫЙ ник худшего игрока (того, кто нёс бред, не попал в рифму/бит или промолчал).\n");
		sb.append("6. В \"roast\" напиши короткий злой панч (6–14 слов, можно лёгкий мат), прямо объясняя, почему \"worst\" слил (например: «нёс полную чушь и тупо прилепил слово в конце»).\n");
		sb.append("7. В \"comment\" напиши короткий живой вердикт (1 предложение, до 120 символов), не противоречащий winner.\n");
		sb.append("Верни ТОЛЬКО валидный JSON без markdown:\n");
		sb.append("{\"winner\":\"team\" или \"vadim\",\"team_score\":1..10,\"vadim_score\":1..10,\"mvp\":\"точный_ник\",\"worst\":\"точный_ник\",\"comment\":\"...\",\"roast\":\"...\"}");
		return sb.toString();
	}

	/** Groq: 1) Whisper-large-v3-turbo расшифровывает каждую запись -> 2) Llama-3.3-70b судит! */
	private static String callGroq(String vadimVerse, List<PlayerClip> clips) throws Exception {
		HttpClient http = buildClient();
		List<String> texts = new java.util.ArrayList<>();
		for (PlayerClip c : clips) {
			byte[] adpcm = c.join();
			if (adpcm.length < 400 || c.speech < 0.04f) {
				texts.add("[тишина / почти ничего не сказал]");
				continue;
			}
			byte[] wav = Room6Mic.adpcmToWav(adpcm, Room6Mic.RATE);
			String txt = groqWhisper(http, wav);
			texts.add(txt.isEmpty() ? "[неразборчивое мычание]" : txt);
		}
		String prompt = buildPrompt(vadimVerse, clips, texts);
		String model = modelOverride.isEmpty() ? "llama-3.3-70b-versatile" : modelOverride;
		JsonObject root = new JsonObject();
		root.addProperty("model", model);
		root.addProperty("temperature", 0.35);
		JsonObject rf = new JsonObject();
		rf.addProperty("type", "json_object");
		root.add("response_format", rf);
		JsonArray msgs = new JsonArray();
		JsonObject m = new JsonObject();
		m.addProperty("role", "user");
		m.addProperty("content", prompt);
		msgs.add(m);
		root.add("messages", msgs);

		HttpRequest req = HttpRequest.newBuilder(URI.create("https://api.groq.com/openai/v1/chat/completions"))
				.timeout(Duration.ofSeconds(12))
				.header("Authorization", "Bearer " + apiKey)
				.header("Content-Type", "application/json")
				.POST(HttpRequest.BodyPublishers.ofString(root.toString()))
				.build();
		HttpResponse<String> resp = http.send(req, HttpResponse.BodyHandlers.ofString());
		if (resp.statusCode() != 200) throw new RuntimeException("Groq LLM HTTP " + resp.statusCode() + ": " + shortErr(resp.body()));
		JsonObject j = JsonParser.parseString(resp.body()).getAsJsonObject();
		return j.getAsJsonArray("choices").get(0).getAsJsonObject().getAsJsonObject("message").get("content").getAsString();
	}

	private static String groqWhisper(HttpClient http, byte[] wav) throws Exception {
		String boundary = "----VadimRap" + System.nanoTime();
		ByteArrayOutputStream body = new ByteArrayOutputStream();
		body.write(("--" + boundary + "\r\nContent-Disposition: form-data; name=\"model\"\r\n\r\nwhisper-large-v3-turbo\r\n").getBytes(StandardCharsets.UTF_8));
		body.write(("--" + boundary + "\r\nContent-Disposition: form-data; name=\"language\"\r\n\r\nru\r\n").getBytes(StandardCharsets.UTF_8));
		body.write(("--" + boundary + "\r\nContent-Disposition: form-data; name=\"file\"; filename=\"mc.wav\"\r\nContent-Type: audio/wav\r\n\r\n").getBytes(StandardCharsets.UTF_8));
		body.write(wav);
		body.write(("\r\n--" + boundary + "--\r\n").getBytes(StandardCharsets.UTF_8));

		HttpRequest req = HttpRequest.newBuilder(URI.create("https://api.groq.com/openai/v1/audio/transcriptions"))
				.timeout(Duration.ofSeconds(10))
				.header("Authorization", "Bearer " + apiKey)
				.header("Content-Type", "multipart/form-data; boundary=" + boundary)
				.POST(HttpRequest.BodyPublishers.ofByteArray(body.toByteArray()))
				.build();
		HttpResponse<String> resp = http.send(req, HttpResponse.BodyHandlers.ofString());
		if (resp.statusCode() != 200) return "[ошибка распознавания]";
		JsonObject j = JsonParser.parseString(resp.body()).getAsJsonObject();
		return j.has("text") ? j.get("text").getAsString().trim() : "";
	}

	/** Google Gemini: шлём все WAV-клипы игроков напрямую в gemini-2.5-flash (нативно слушает голос!). */
	private static String callGemini(String vadimVerse, List<PlayerClip> clips) throws Exception {
		HttpClient http = buildClient();
		String model = modelOverride.isEmpty() ? "gemini-2.5-flash" : modelOverride;
		String url = "https://generativelanguage.googleapis.com/v1beta/models/" + model + ":generateContent?key=" + apiKey;

		JsonArray parts = new JsonArray();
		JsonObject p0 = new JsonObject();
		p0.addProperty("text", buildPrompt(vadimVerse, clips, null) + "\nНиже приложены аудиозаписи игроков по порядку (1.." + clips.size() + "). Прослушай их!");
		parts.add(p0);

		for (int i = 0; i < clips.size(); i++) {
			PlayerClip c = clips.get(i);
			JsonObject lbl = new JsonObject();
			lbl.addProperty("text", "Аудио игрока #" + (i + 1) + " (" + c.name + "):");
			parts.add(lbl);
			byte[] adpcm = c.join();
			if (adpcm.length >= 400 && c.speech >= 0.03f) {
				byte[] wav = Room6Mic.adpcmToWav(adpcm, Room6Mic.RATE);
				JsonObject audioPart = new JsonObject();
				JsonObject inline = new JsonObject();
				inline.addProperty("mime_type", "audio/wav");
				inline.addProperty("data", Base64.getEncoder().encodeToString(wav));
				audioPart.add("inline_data", inline);
				parts.add(audioPart);
			} else {
				JsonObject silent = new JsonObject();
				silent.addProperty("text", "[игрок промолчал]");
				parts.add(silent);
			}
		}

		JsonObject content = new JsonObject();
		content.add("parts", parts);
		JsonArray contents = new JsonArray();
		contents.add(content);
		JsonObject genCfg = new JsonObject();
		genCfg.addProperty("responseMimeType", "application/json");
		genCfg.addProperty("temperature", 0.35);

		JsonObject root = new JsonObject();
		root.add("contents", contents);
		root.add("generationConfig", genCfg);

		HttpRequest req = HttpRequest.newBuilder(URI.create(url))
				.timeout(Duration.ofSeconds(14))
				.header("Content-Type", "application/json")
				.POST(HttpRequest.BodyPublishers.ofString(root.toString()))
				.build();
		HttpResponse<String> resp = http.send(req, HttpResponse.BodyHandlers.ofString());
		if (resp.statusCode() != 200) throw new RuntimeException("Gemini HTTP " + resp.statusCode() + ": " + shortErr(resp.body()));
		JsonObject j = JsonParser.parseString(resp.body()).getAsJsonObject();
		return j.getAsJsonArray("candidates").get(0).getAsJsonObject()
				.getAsJsonObject("content").getAsJsonArray("parts").get(0).getAsJsonObject()
				.get("text").getAsString();
	}

	/** Любой OpenAI-совместимый шлюз (OpenRouter / ProxyAPI и т.д.). */
	private static String callCustomOpenAi(String vadimVerse, List<PlayerClip> clips) throws Exception {
		HttpClient http = buildClient();
		String url = !customUrl.isEmpty() ? customUrl : "https://api.openai.com/v1/chat/completions";
		String model = !modelOverride.isEmpty() ? modelOverride : "google/gemini-2.5-flash";
		JsonArray contentArr = new JsonArray();
		JsonObject txt = new JsonObject();
		txt.addProperty("type", "text");
		txt.addProperty("text", buildPrompt(vadimVerse, clips, null));
		contentArr.add(txt);
		for (PlayerClip c : clips) {
			byte[] adpcm = c.join();
			if (adpcm.length >= 400 && c.speech >= 0.03f) {
				byte[] wav = Room6Mic.adpcmToWav(adpcm, Room6Mic.RATE);
				JsonObject a = new JsonObject();
				a.addProperty("type", "input_audio");
				JsonObject ia = new JsonObject();
				ia.addProperty("data", Base64.getEncoder().encodeToString(wav));
				ia.addProperty("format", "wav");
				a.add("input_audio", ia);
				contentArr.add(a);
			}
		}
		JsonObject msg = new JsonObject();
		msg.addProperty("role", "user");
		msg.add("content", contentArr);
		JsonArray msgs = new JsonArray();
		msgs.add(msg);
		JsonObject root = new JsonObject();
		root.addProperty("model", model);
		root.add("messages", msgs);
		HttpRequest req = HttpRequest.newBuilder(URI.create(url))
				.timeout(Duration.ofSeconds(14))
				.header("Authorization", "Bearer " + apiKey)
				.header("Content-Type", "application/json")
				.POST(HttpRequest.BodyPublishers.ofString(root.toString()))
				.build();
		HttpResponse<String> resp = http.send(req, HttpResponse.BodyHandlers.ofString());
		if (resp.statusCode() != 200) throw new RuntimeException("Custom HTTP " + resp.statusCode() + ": " + shortErr(resp.body()));
		JsonObject j = JsonParser.parseString(resp.body()).getAsJsonObject();
		return j.getAsJsonArray("choices").get(0).getAsJsonObject().getAsJsonObject("message").get("content").getAsString();
	}

	private static void sendVerdict(HubPayloads.Room6JudgeVerdict v) {
		Minecraft.getInstance().execute(() -> {
			if (ClientPlayNetworking.canSend(HubPayloads.Room6JudgeVerdict.TYPE)) {
				ClientPlayNetworking.send(v);
			}
		});
	}

	private static JsonObject extractJson(String raw) {
		int a = raw.indexOf('{'), b = raw.lastIndexOf('}');
		String clean = (a >= 0 && b > a) ? raw.substring(a, b + 1) : raw;
		return JsonParser.parseString(clean).getAsJsonObject();
	}

	private static String str(JsonObject o, String k, String def) {
		return o.has(k) && !o.get(k).isJsonNull() ? o.get(k).getAsString().trim() : def;
	}

	private static int num(JsonObject o, String k, int def) {
		try { return o.has(k) ? o.get(k).getAsInt() : def; } catch (Exception e) { return def; }
	}

	private static int clamp10(int v) { return Math.max(0, Math.min(10, v)); }
	private static String shortErr(String s) { return s == null ? "" : (s.length() > 120 ? s.substring(0, 120) : s); }
}
