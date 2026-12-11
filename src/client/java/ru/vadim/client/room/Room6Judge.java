package ru.vadim.client.room;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import ru.vadim.VadimNaTrone;
import ru.vadim.net.HubPayloads;

import javax.net.ssl.SNIHostName;
import javax.net.ssl.SSLParameters;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.SSLSocketFactory;
import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Proxy;
import java.net.ProxySelector;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.net.URI;
import java.net.UnknownHostException;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Клиентский ИИ-судья для рэп-баттла 3 MC vs Вадим (Комната 6):
 * - Работает у ЛЮБОГО одного игрока в пати с ключом (не важно, кто хостит сервер!).
 * - Поддерживает Google Gemini (AIza... -> автоподбор актуальной Gemini Flash напрямую по WAV-аудио!),
 *   Groq (gsk_... -> Whisper-large-v3-turbo + Llama-3.3-70b) и любой custom OpenAI URL.
 * - Полноценный нативный прокси-туннель: HTTP (CONNECT + Basic Auth) и SOCKS5 (RFC 1928/1929 + удалённый DNS),
 *   без глобального вмешательства в сеть Minecraft и Radmin!
 * - Настройки сохраняются локально в config/vadim-judge.properties и никогда не светятся в чате.
 */
public final class Room6Judge {
	public enum ProxyType {
		OFF("off", "Выкл"),
		AUTO("auto", "Авто"),
		HTTP("http", "HTTP"),
		SOCKS5("socks5", "SOCKS5");

		public final String id;
		public final String label;
		ProxyType(String id, String label) { this.id = id; this.label = label; }

		public static ProxyType parse(String s) {
			if (s == null) return OFF;
			String t = s.trim().toLowerCase(Locale.ROOT);
			if (t.equals("auto")) return AUTO;
			if (t.equals("http") || t.equals("https")) return HTTP;
			if (t.equals("socks5") || t.equals("socks") || t.equals("socks5h")) return SOCKS5;
			return OFF;
		}
	}

	public record ParsedProxy(ProxyType type, String host, int port, String user, String pass) {
		public boolean enabled() { return type != ProxyType.OFF && host != null && !host.isEmpty() && port > 0; }
		public String shortLabel() { return enabled() ? (type.label + " " + host + ":" + port) : "напрямую"; }
	}

	public record TestResult(boolean ok, String message) {}

	private record HttpResp(int status, String body) {}

	private record RuntimeCfg(String key, String customUrl, String model, ParsedProxy proxy) {
		String provider() {
			if (customUrl.equalsIgnoreCase("offline")) return "offline";
			if (key.isEmpty()) return "relay";
			if (!customUrl.isEmpty()) return "custom";
			if (key.startsWith("gsk_")) return "groq";
			if (key.startsWith("AIza")) return "gemini";
			return "openai";
		}
	}

	/** Встроенный релей-сервер на Netlify (ключ спрятан на сервере — друзьям не нужны ни VPN, ни прокси, ни ключ!). */
	public static final String BUILTIN_RELAY_URL = "https://vadim-judge-relay.netlify.app/api/judge";
	private static final String BUILTIN_RELAY_TOKEN = "vnt-r6-8c4f2e91a7b3d605f1e4c8a29b7d3e60";

	private static final Path CONFIG_PATH = FabricLoader.getInstance().getConfigDir().resolve("vadim-judge.properties");
	private static final Pattern GEMINI_VER = Pattern.compile("gemini-(\\d+)(?:\\.(\\d+))?");
	private static final Pattern IPV4_PAT = Pattern.compile("^\\d{1,3}(?:\\.\\d{1,3}){3}$");

	static {
		try { System.setProperty("java.net.useSystemProxies", "true"); } catch (Throwable ignored) {}
	}

	private static String apiKey = "";
	private static String customUrl = "";
	private static String modelOverride = ""; // "", "lite", или точное имя модели
	private static ProxyType proxyType = ProxyType.OFF;
	private static String proxySpec = ""; // ip:port, user:pass@ip:port, ip:port:user:pass
	private static String micName = "";
	private static volatile String discoveredGeminiModel = "";
	private static volatile String discoveredGeminiLiteModel = "";
	private static volatile ProxyType detectedAutoProxyType = null;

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
			String ptRaw = p.getProperty("proxy_type", "").trim();
			if (!ptRaw.isEmpty()) {
				proxyType = ProxyType.parse(ptRaw);
			} else if (!proxySpec.isEmpty()) {
				// Обратная совместимость со старым конфигом без proxy_type
				ProxyType det = detectSchemeType(proxySpec);
				proxyType = det != null ? det : ProxyType.AUTO;
			} else {
				proxyType = ProxyType.OFF;
			}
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
			p.setProperty("proxy_type", proxyType.id);
			p.setProperty("proxy", proxySpec);
			p.setProperty("mic", micName);
			try (var out = Files.newOutputStream(CONFIG_PATH)) {
				p.store(out, "Vadim na Trone — AI Rap Battle Judge (Gemini / Groq / Custom URL + HTTP/SOCKS5 Proxy)");
			}
		} catch (Throwable t) {
			VadimNaTrone.LOG.warn("[judge] Ошибка сохранения конфига: {}", t.toString());
		}
	}

	public static boolean isReady() { return !customUrl.equalsIgnoreCase("offline"); }
	public static boolean usingBuiltinRelay() { return apiKey.isEmpty() && !customUrl.equalsIgnoreCase("offline"); }
	public static String apiKey() { return apiKey; }
	public static String micName() { return micName; }
	public static ProxyType proxyType() { return proxyType; }
	public static String proxySpec() { return proxySpec; }
	public static String modelOverride() { return modelOverride; }
	public static String customUrl() { return customUrl; }

	public static String providerName() {
		return providerForKey(apiKey, customUrl);
	}

	public static String providerForKey(String key, String url) {
		String k = key == null ? "" : key.trim();
		String u = url == null ? "" : url.trim();
		if (u.equalsIgnoreCase("offline")) return "offline";
		if (k.isEmpty()) return "relay";
		if (!u.isEmpty()) return "custom";
		if (k.startsWith("gsk_")) return "groq";
		if (k.startsWith("AIza")) return "gemini";
		return "openai";
	}

	public static void setApiKey(String key) {
		apiKey = key == null ? "" : key.trim();
		clearModelCache();
		save();
		announceToServer();
	}

	public static void setModel(String model) {
		String m = model == null ? "" : model.trim();
		if (m.equalsIgnoreCase("auto") || m.equalsIgnoreCase("default") || m.equalsIgnoreCase("off")) m = "";
		else if (m.equalsIgnoreCase("lite") || m.equalsIgnoreCase("flash-lite")) m = "lite";
		modelOverride = m;
		clearModelCache();
		save();
	}

	public static String activeModelHint() {
		if (providerName().equals("relay")) {
			return modelOverride.isEmpty() ? "Встроенный сервер (авто)" : ("Встроенный сервер · " + modelOverride);
		}
		if (modelOverride.equalsIgnoreCase("lite")) {
			return discoveredGeminiLiteModel.isEmpty() ? "Flash Lite (авто)" : discoveredGeminiLiteModel;
		}
		if (!modelOverride.isEmpty()) return modelOverride;
		if (!discoveredGeminiModel.isEmpty()) return discoveredGeminiModel;
		return providerName().equals("gemini") ? "Авто (Gemini Flash)" : providerName();
	}

	public static void setProxy(String spec) {
		String raw = spec == null ? "" : spec.trim();
		if (raw.isEmpty() || raw.equalsIgnoreCase("off") || raw.equalsIgnoreCase("none")) {
			proxyType = ProxyType.OFF;
			proxySpec = "";
		} else {
			ProxyType detected = detectSchemeType(raw);
			proxyType = detected != null ? detected : ProxyType.AUTO;
			proxySpec = stripScheme(raw);
		}
		clearModelCache();
		save();
	}

	/** Сохранение из Служебного терминала в Хабе (всего 2 поля: ключ + необязательный прокси с автодетектом). */
	public static void saveHubTerminal(String key, String proxyRaw) {
		apiKey = key == null ? "" : key.trim();
		String rawP = proxyRaw == null ? "" : proxyRaw.trim();
		if (rawP.isEmpty() || rawP.equalsIgnoreCase("off") || rawP.equalsIgnoreCase("none")) {
			proxyType = ProxyType.OFF;
			proxySpec = "";
		} else {
			ProxyType det = detectSchemeType(rawP);
			proxyType = det != null ? det : ProxyType.AUTO;
			proxySpec = stripScheme(rawP);
		}
		clearModelCache();
		save();
		announceToServer();
	}

	public static void setProxy(ProxyType type, String spec) {
		String raw = spec == null ? "" : spec.trim();
		ProxyType detected = detectSchemeType(raw);
		if (type == ProxyType.OFF) {
			proxyType = ProxyType.OFF;
			proxySpec = stripScheme(raw);
		} else {
			proxyType = (detected != null) ? detected : type;
			proxySpec = stripScheme(raw);
		}
		clearModelCache();
		save();
	}

	/** Сохраняет сразу все настройки из окна [K] -> «ИИ-судья и прокси». */
	public static void saveUiSettings(String key, ProxyType pType, String pSpec, String model) {
		apiKey = key == null ? "" : key.trim();
		String rawP = pSpec == null ? "" : pSpec.trim();
		ProxyType det = detectSchemeType(rawP);
		proxyType = (pType == ProxyType.OFF) ? ProxyType.OFF : (det != null ? det : pType);
		proxySpec = stripScheme(rawP);
		String m = model == null ? "" : model.trim();
		if (m.equalsIgnoreCase("auto") || m.equalsIgnoreCase("default")) m = "";
		modelOverride = m;
		clearModelCache();
		save();
		announceToServer();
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

	private static void clearModelCache() {
		discoveredGeminiModel = "";
		discoveredGeminiLiteModel = "";
		detectedAutoProxyType = null;
	}

	public static void announceToServer() {
		Minecraft mc = Minecraft.getInstance();
		mc.execute(() -> {
			if (mc.getConnection() != null && ClientPlayNetworking.canSend(HubPayloads.Room6JudgeReady.TYPE)) {
				ClientPlayNetworking.send(new HubPayloads.Room6JudgeReady(isReady(), providerName()));
			}
		});
	}

	// ==================== УМНЫЙ ПАРСЕР ПРОКСИ (HTTP + SOCKS5 + AUTH) ====================

	public static ProxyType detectSchemeType(String raw) {
		if (raw == null) return null;
		String lo = raw.trim().toLowerCase(Locale.ROOT);
		if (lo.startsWith("socks5://") || lo.startsWith("socks5h://") || lo.startsWith("socks://")) return ProxyType.SOCKS5;
		if (lo.startsWith("http://") || lo.startsWith("https://")) return ProxyType.HTTP;
		return null;
	}

	public static String stripScheme(String raw) {
		if (raw == null) return "";
		String s = raw.trim();
		int idx = s.indexOf("://");
		if (idx >= 0) s = s.substring(idx + 3);
		while (s.endsWith("/")) s = s.substring(0, s.length() - 1);
		return s.trim();
	}

	/**
	 * Разбирает любой популярный формат строки прокси:
	 * - ip:port (например 127.0.0.1:10808)
	 * - login:pass@ip:port (или с префиксом http:// / socks5://)
	 * - ip:port:login:pass (формат Proxy6 / Proxyline)
	 * - ip:port@login:pass
	 */
	public static ParsedProxy parseProxy(ProxyType requestedType, String raw) throws IllegalArgumentException {
		String s = raw == null ? "" : raw.trim();
		if (requestedType == ProxyType.OFF || s.isEmpty() || s.equalsIgnoreCase("off") || s.equalsIgnoreCase("none")) {
			return new ParsedProxy(ProxyType.OFF, "", 0, "", "");
		}
		ProxyType detected = detectSchemeType(s);
		ProxyType type = detected != null ? detected : requestedType;
		String clean = stripScheme(s);
		// Убираем случайные пробелы/переносы строк после копирования
		clean = clean.replaceAll("\\s+", "");

		String host = "";
		int port = -1;
		String user = "";
		String pass = "";

		int at = clean.lastIndexOf('@');
		if (at >= 0) {
			String left = clean.substring(0, at);
			String right = clean.substring(at + 1);
			int[] rightHp = trySplitHostPort(right);
			if (rightHp != null) {
				// Стандартный формат: user:pass@host:port
				host = right.substring(0, rightHp[0]);
				port = rightHp[1];
				int c = left.indexOf(':');
				user = c >= 0 ? left.substring(0, c) : left;
				pass = c >= 0 ? left.substring(c + 1) : "";
			} else {
				int[] leftHp = trySplitHostPort(left);
				if (leftHp != null) {
					// Обратный формат: host:port@user:pass
					host = left.substring(0, leftHp[0]);
					port = leftHp[1];
					int c = right.indexOf(':');
					user = c >= 0 ? right.substring(0, c) : right;
					pass = c >= 0 ? right.substring(c + 1) : "";
				}
			}
		} else {
			String[] parts = clean.split(":", 4);
			if (parts.length == 2) {
				host = parts[0];
				port = parsePort(parts[1]);
			} else if (parts.length == 4) {
				// Формат ip:port:login:pass
				host = parts[0];
				port = parsePort(parts[1]);
				user = parts[2];
				pass = parts[3];
			}
		}

		if (host.isEmpty() || port < 1 || port > 65535) {
			throw new IllegalArgumentException("Неверный формат прокси! Нужен ip:порт или логин:пароль@ip:порт");
		}
		return new ParsedProxy(type, host, port, user, pass);
	}

	private static int[] trySplitHostPort(String s) {
		int colon = s.lastIndexOf(':');
		if (colon <= 0 || colon >= s.length() - 1) return null;
		int p = parsePort(s.substring(colon + 1));
		if (p < 1 || p > 65535) return null;
		return new int[] { colon, p };
	}

	private static int parsePort(String s) {
		try { return Integer.parseInt(s.trim()); } catch (Exception e) { return -1; }
	}

	private static RuntimeCfg currentRuntimeCfg() {
		ParsedProxy px;
		try {
			px = parseProxy(proxyType, proxySpec);
		} catch (Exception e) {
			px = new ParsedProxy(ProxyType.OFF, "", 0, "", "");
		}
		return new RuntimeCfg(apiKey, customUrl, modelOverride, px);
	}

	// ==================== УНИВЕРСАЛЬНЫЙ HTTP/HTTPS-КЛИЕНТ (НАПРЯМУЮ / HTTP / SOCKS5) ====================

	private static HttpResp httpRequest(RuntimeCfg cfg, String method, String urlStr,
			Map<String, String> headers, byte[] body, Duration timeout) throws Exception {
		if (cfg.proxy().enabled()) {
			return httpViaProxyTunnel(cfg.proxy(), method, urlStr, headers, body, timeout);
		}
		// Если ручной прокси выключен — проверяем, не включён ли Системный прокси ОС (например, Koala Clash без TUN)!
		ParsedProxy sysProxy = detectSystemProxy(urlStr);
		if (sysProxy != null) {
			return httpViaProxyTunnel(sysProxy, method, urlStr, headers, body, timeout);
		}
		HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();
		HttpRequest.Builder b = HttpRequest.newBuilder(URI.create(urlStr)).timeout(timeout);
		if (headers != null) {
			for (var e : headers.entrySet()) b.header(e.getKey(), e.getValue());
		}
		if ("GET".equalsIgnoreCase(method)) {
			b.GET();
		} else {
			b.method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofByteArray(body));
		}
		HttpResponse<String> r = http.send(b.build(), HttpResponse.BodyHandlers.ofString());
		return new HttpResp(r.statusCode(), r.body());
	}

	private static ParsedProxy detectSystemProxy(String urlStr) {
		try {
			ProxySelector ps = ProxySelector.getDefault();
			if (ps == null) return null;
			List<Proxy> proxies = ps.select(URI.create(urlStr));
			if (proxies == null) return null;
			for (Proxy p : proxies) {
				if (p == null || p.type() == Proxy.Type.DIRECT) continue;
				if (p.address() instanceof InetSocketAddress isa && isa.getPort() > 0) {
					ProxyType pt = (p.type() == Proxy.Type.SOCKS) ? ProxyType.SOCKS5 : ProxyType.HTTP;
					return new ParsedProxy(pt, isa.getHostString(), isa.getPort(), "", "");
				}
			}
		} catch (Throwable ignored) {}
		return null;
	}

	/**
	 * Нативный HTTPS/HTTP запрос через HTTP (CONNECT + Basic Auth) или SOCKS5 (RFC 1928/1929 + remote DNS).
	 * В режиме AUTO сам пробует HTTP и SOCKS5, запоминая рабочий протокол!
	 */
	private static HttpResp httpViaProxyTunnel(ParsedProxy proxy, String method, String urlStr,
			Map<String, String> headers, byte[] body, Duration timeout) throws Exception {
		if (proxy.type() == ProxyType.AUTO) {
			ProxyType first = (detectedAutoProxyType == ProxyType.SOCKS5) ? ProxyType.SOCKS5 : ProxyType.HTTP;
			ProxyType second = (first == ProxyType.HTTP) ? ProxyType.SOCKS5 : ProxyType.HTTP;
			try {
				HttpResp r = httpViaSingleProxy(
						new ParsedProxy(first, proxy.host(), proxy.port(), proxy.user(), proxy.pass()),
						method, urlStr, headers, body, timeout);
				detectedAutoProxyType = first;
				return r;
			} catch (IOException firstErr) {
				String m = firstErr.getMessage() == null ? "" : firstErr.getMessage();
				// Если прокси ответил именно 407 или «отклонил логин/пароль» — протокол угадан верно, дело в пароле
				if (m.contains("407") || m.contains("отклонил логин/пароль")) throw firstErr;
				try {
					HttpResp r = httpViaSingleProxy(
							new ParsedProxy(second, proxy.host(), proxy.port(), proxy.user(), proxy.pass()),
							method, urlStr, headers, body, timeout);
					detectedAutoProxyType = second;
					return r;
				} catch (Exception secondErr) {
					String m2 = secondErr.getMessage() == null ? "" : secondErr.getMessage();
					if (m2.contains("407") || m2.contains("отклонил логин/пароль")) throw secondErr;
					throw firstErr;
				}
			}
		}
		return httpViaSingleProxy(proxy, method, urlStr, headers, body, timeout);
	}

	private static HttpResp httpViaSingleProxy(ParsedProxy proxy, String method, String urlStr,
			Map<String, String> headers, byte[] body, Duration timeout) throws Exception {
		URI uri = URI.create(urlStr);
		boolean https = "https".equalsIgnoreCase(uri.getScheme());
		String targetHost = uri.getHost();
		int targetPort = uri.getPort() > 0 ? uri.getPort() : (https ? 443 : 80);
		int readMs = (int) Math.max(3000, timeout.toMillis());
		int connMs = Math.min(10000, readMs);

		Socket raw = new Socket();
		Socket active = raw;
		try {
			raw.connect(new InetSocketAddress(proxy.host(), proxy.port()), connMs);
			raw.setSoTimeout(readMs);

			boolean plainHttpProxyForward = false;
			if (proxy.type() == ProxyType.SOCKS5) {
				doSocks5Handshake(raw, proxy, targetHost, targetPort);
				if (https) active = wrapSsl(raw, targetHost, targetPort, readMs);
			} else {
				// HTTP-прокси
				if (https) {
					doHttpConnectHandshake(raw, proxy, targetHost, targetPort);
					active = wrapSsl(raw, targetHost, targetPort, readMs);
				} else {
					plainHttpProxyForward = true;
				}
			}

			String path = uri.getRawPath();
			if (path == null || path.isEmpty()) path = "/";
			if (uri.getRawQuery() != null && !uri.getRawQuery().isEmpty()) path += "?" + uri.getRawQuery();
			String reqTarget = plainHttpProxyForward ? urlStr : path;
			String hostHeader = (uri.getPort() > 0) ? (targetHost + ":" + targetPort) : targetHost;

			StringBuilder reqHead = new StringBuilder(256);
			reqHead.append(method).append(' ').append(reqTarget).append(" HTTP/1.1\r\n");
			reqHead.append("Host: ").append(hostHeader).append("\r\n");
			reqHead.append("User-Agent: VadimNaTrone/1.0\r\n");
			reqHead.append("Accept: application/json\r\n");
			reqHead.append("Accept-Encoding: identity\r\n");
			reqHead.append("Connection: close\r\n");
			if (plainHttpProxyForward && !proxy.user().isEmpty()) {
				reqHead.append("Proxy-Authorization: Basic ").append(basicAuth(proxy.user(), proxy.pass())).append("\r\n");
			}
			if (headers != null) {
				for (var e : headers.entrySet()) {
					reqHead.append(e.getKey()).append(": ").append(e.getValue()).append("\r\n");
				}
			}
			if (body != null) {
				reqHead.append("Content-Length: ").append(body.length).append("\r\n");
			}
			reqHead.append("\r\n");

			OutputStream out = active.getOutputStream();
			out.write(reqHead.toString().getBytes(StandardCharsets.ISO_8859_1));
			if (body != null && body.length > 0) out.write(body);
			out.flush();

			BufferedInputStream in = new BufferedInputStream(active.getInputStream(), 8192);
			String statusLine = readAsciiLine(in);
			if (statusLine == null || !statusLine.startsWith("HTTP/")) {
				throw new IOException("Некорректный HTTP-ответ через прокси");
			}
			String[] sp = statusLine.split(" ");
			int statusCode = sp.length >= 2 ? Integer.parseInt(sp[1].trim()) : 500;

			long contentLength = -1;
			boolean chunked = false;
			String line;
			while ((line = readAsciiLine(in)) != null && !line.isEmpty()) {
				int colon = line.indexOf(':');
				if (colon <= 0) continue;
				String k = line.substring(0, colon).trim().toLowerCase(Locale.ROOT);
				String v = line.substring(colon + 1).trim();
				if (k.equals("content-length")) {
					try { contentLength = Long.parseLong(v); } catch (Exception ignored) {}
				} else if (k.equals("transfer-encoding") && v.toLowerCase(Locale.ROOT).contains("chunked")) {
					chunked = true;
				}
			}

			byte[] respBytes;
			if (chunked) {
				respBytes = readChunkedBody(in);
			} else if (contentLength >= 0) {
				respBytes = readExactBytes(in, (int) Math.min(contentLength, 8 * 1024 * 1024));
			} else {
				respBytes = readAllBytes(in);
			}
			return new HttpResp(statusCode, new String(respBytes, StandardCharsets.UTF_8));
		} finally {
			try { active.close(); } catch (Throwable ignored) {}
			if (active != raw) try { raw.close(); } catch (Throwable ignored) {}
		}
	}

	private static void doHttpConnectHandshake(Socket sock, ParsedProxy proxy, String targetHost, int targetPort) throws IOException {
		StringBuilder sb = new StringBuilder();
		sb.append("CONNECT ").append(targetHost).append(':').append(targetPort).append(" HTTP/1.1\r\n");
		sb.append("Host: ").append(targetHost).append(':').append(targetPort).append("\r\n");
		if (!proxy.user().isEmpty()) {
			sb.append("Proxy-Authorization: Basic ").append(basicAuth(proxy.user(), proxy.pass())).append("\r\n");
		}
		sb.append("Proxy-Connection: Keep-Alive\r\n\r\n");
		OutputStream out = sock.getOutputStream();
		out.write(sb.toString().getBytes(StandardCharsets.ISO_8859_1));
		out.flush();

		InputStream in = sock.getInputStream();
		String statusLine = readAsciiLine(in);
		if (statusLine == null) throw new IOException("HTTP-прокси разорвал соединение (возможно, это SOCKS5?)");
		// Дочитываем заголовки CONNECT до пустой строки
		String h;
		while ((h = readAsciiLine(in)) != null && !h.isEmpty()) {}

		String[] sp = statusLine.split(" ");
		int code = -1;
		if (sp.length >= 2) {
			try { code = Integer.parseInt(sp[1].trim()); } catch (Exception ignored) {}
		}
		if (code == 407) {
			throw new IOException("Прокси отклонил логин/пароль (HTTP 407)");
		}
		if (code < 200 || code >= 300) {
			throw new IOException("HTTP-прокси не открыл туннель: " + statusLine);
		}
	}

	private static void doSocks5Handshake(Socket sock, ParsedProxy proxy, String targetHost, int targetPort) throws IOException {
		OutputStream out = sock.getOutputStream();
		InputStream in = sock.getInputStream();

		// 1. Приветствие: версия 5 + методы (0x00 без пароля, 0x02 логин/пароль)
		if (!proxy.user().isEmpty()) {
			out.write(new byte[] { 0x05, 0x02, 0x00, 0x02 });
		} else {
			out.write(new byte[] { 0x05, 0x01, 0x00 });
		}
		out.flush();

		byte[] greet = readExactBytes(in, 2);
		if ((greet[0] & 0xFF) != 0x05) {
			throw new IOException("Это не SOCKS5-прокси (попробуй переключить на HTTP)");
		}
		int method = greet[1] & 0xFF;
		if (method == 0xFF) {
			throw new IOException(proxy.user().isEmpty()
					? "SOCKS5-прокси требует логин и пароль"
					: "SOCKS5-прокси отклонил метод авторизации");
		}
		if (method == 0x02) {
			byte[] ub = proxy.user().getBytes(StandardCharsets.UTF_8);
			byte[] pb = proxy.pass().getBytes(StandardCharsets.UTF_8);
			if (ub.length > 255 || pb.length > 255) throw new IOException("Слишком длинный логин/пароль прокси");
			ByteArrayOutputStream auth = new ByteArrayOutputStream(3 + ub.length + pb.length);
			auth.write(0x01);
			auth.write(ub.length);
			auth.write(ub);
			auth.write(pb.length);
			auth.write(pb);
			out.write(auth.toByteArray());
			out.flush();
			byte[] authResp = readExactBytes(in, 2);
			if ((authResp[1] & 0xFF) != 0x00) {
				throw new IOException("SOCKS5-прокси отклонил логин/пароль");
			}
		} else if (method != 0x00) {
			throw new IOException("SOCKS5-прокси требует неподдерживаемый метод: " + method);
		}

		// 2. CONNECT с удалённым DNS (ATYP = 0x03 — домен резолвится на стороне прокси, в обход РФ DNS!)
		byte[] hb = targetHost.getBytes(StandardCharsets.UTF_8);
		if (hb.length > 255) throw new IOException("Слишком длинный домен");
		ByteArrayOutputStream conn = new ByteArrayOutputStream(7 + hb.length);
		conn.write(0x05); // VER
		conn.write(0x01); // CMD = CONNECT
		conn.write(0x00); // RSV
		conn.write(0x03); // ATYP = DOMAINNAME
		conn.write(hb.length);
		conn.write(hb);
		conn.write((targetPort >> 8) & 0xFF);
		conn.write(targetPort & 0xFF);
		out.write(conn.toByteArray());
		out.flush();

		byte[] rep = readExactBytes(in, 4);
		if ((rep[0] & 0xFF) != 0x05) throw new IOException("Неверный ответ SOCKS5-прокси");
		int status = rep[1] & 0xFF;
		if (status != 0x00) {
			String reason = switch (status) {
				case 0x01 -> "внутренняя ошибка прокси-сервера";
				case 0x02 -> "запрещено правилами прокси";
				case 0x03, 0x04 -> "сайт недоступен с этого прокси";
				case 0x05 -> "отказ в подключении";
				case 0x06 -> "таймаут соединения";
				default -> "код ошибки " + status;
			};
			throw new IOException("SOCKS5-прокси не смог подключиться: " + reason);
		}
		// Дочитываем BND.ADDR + BND.PORT
		int atyp = rep[3] & 0xFF;
		if (atyp == 0x01) {
			readExactBytes(in, 6);
		} else if (atyp == 0x03) {
			int len = in.read();
			if (len < 0) throw new EOFException();
			readExactBytes(in, len + 2);
		} else if (atyp == 0x04) {
			readExactBytes(in, 18);
		} else {
			throw new IOException("Неизвестный тип адреса SOCKS5: " + atyp);
		}
	}

	private static SSLSocket wrapSsl(Socket raw, String targetHost, int targetPort, int readMs) throws IOException {
		SSLSocketFactory sf = (SSLSocketFactory) SSLSocketFactory.getDefault();
		SSLSocket ssl = (SSLSocket) sf.createSocket(raw, targetHost, targetPort, true);
		ssl.setSoTimeout(readMs);
		SSLParameters params = ssl.getSSLParameters();
		params.setEndpointIdentificationAlgorithm("HTTPS");
		if (!isIpLiteral(targetHost)) {
			params.setServerNames(List.of(new SNIHostName(targetHost)));
		}
		ssl.setSSLParameters(params);
		ssl.startHandshake();
		return ssl;
	}

	private static boolean isIpLiteral(String host) {
		return host.contains(":") || IPV4_PAT.matcher(host).matches();
	}

	private static String basicAuth(String user, String pass) {
		return Base64.getEncoder().encodeToString((user + ":" + pass).getBytes(StandardCharsets.UTF_8));
	}

	private static String readAsciiLine(InputStream in) throws IOException {
		ByteArrayOutputStream buf = new ByteArrayOutputStream(64);
		int prev = -1;
		while (true) {
			int b = in.read();
			if (b == -1) return buf.size() == 0 ? null : buf.toString(StandardCharsets.ISO_8859_1);
			if (b == '\n') {
				byte[] arr = buf.toByteArray();
				int len = (prev == '\r' && arr.length > 0) ? arr.length - 1 : arr.length;
				return new String(arr, 0, len, StandardCharsets.ISO_8859_1);
			}
			buf.write(b);
			prev = b;
		}
	}

	private static byte[] readExactBytes(InputStream in, int n) throws IOException {
		byte[] buf = new byte[n];
		int off = 0;
		while (off < n) {
			int r = in.read(buf, off, n - off);
			if (r < 0) throw new EOFException("Обрыв соединения через прокси");
			off += r;
		}
		return buf;
	}

	private static byte[] readAllBytes(InputStream in) throws IOException {
		ByteArrayOutputStream out = new ByteArrayOutputStream(4096);
		byte[] tmp = new byte[4096];
		int r;
		while ((r = in.read(tmp)) != -1) {
			out.write(tmp, 0, r);
			if (out.size() > 8 * 1024 * 1024) break;
		}
		return out.toByteArray();
	}

	private static byte[] readChunkedBody(InputStream in) throws IOException {
		ByteArrayOutputStream out = new ByteArrayOutputStream(4096);
		while (true) {
			String sizeLine = readAsciiLine(in);
			if (sizeLine == null) break;
			int semi = sizeLine.indexOf(';');
			String hex = (semi >= 0 ? sizeLine.substring(0, semi) : sizeLine).trim();
			if (hex.isEmpty()) continue;
			int size = Integer.parseInt(hex, 16);
			if (size <= 0) {
				String tr;
				while ((tr = readAsciiLine(in)) != null && !tr.isEmpty()) {}
				break;
			}
			out.writeBytes(readExactBytes(in, size));
			readAsciiLine(in); // пропускаем CRLF после чанка
		}
		return out.toByteArray();
	}

	// ==================== АВТОПОДБОР МОДЕЛЕЙ GEMINI ====================

	/** Запрашивает у Google актуальный список моделей для этого ключа и сортирует лучшие быстрые Flash-модели сверху. */
	private static List<String> discoverGeminiCandidates(RuntimeCfg cfg, boolean preferLite) {
		Set<String> out = new LinkedHashSet<>();
		try {
			String listUrl = "https://generativelanguage.googleapis.com/v1beta/models?pageSize=100&key=" + cfg.key();
			HttpResp r = httpRequest(cfg, "GET", listUrl, null, null, Duration.ofSeconds(8));
			if (r.status() == 200) {
				JsonObject root = JsonParser.parseString(r.body()).getAsJsonObject();
				if (root.has("models") && root.get("models").isJsonArray()) {
					record Cand(String id, int score) {}
					List<Cand> cands = new ArrayList<>();
					for (var el : root.getAsJsonArray("models")) {
						if (!el.isJsonObject()) continue;
						JsonObject m = el.getAsJsonObject();
						String rawName = m.has("name") ? m.get("name").getAsString() : "";
						String id = rawName.startsWith("models/") ? rawName.substring("models/".length()) : rawName;
						String lo = id.toLowerCase(Locale.ROOT);
						if (!lo.startsWith("gemini-")) continue;
						if (lo.contains("tts") || lo.contains("image") || lo.contains("embedding") || lo.contains("aqa")
								|| lo.contains("robotics") || lo.contains("computer-use") || lo.contains("live")
								|| lo.contains("native-audio") || lo.contains("audio-dialog") || lo.contains("deep-research")
								|| lo.contains("customtools") || lo.contains("thinking") || lo.contains("learnlm")
								|| lo.contains("omni") || lo.contains("transcribe") || lo.contains("gemma")) continue;
						boolean supportsGen = false;
						if (m.has("supportedGenerationMethods") && m.get("supportedGenerationMethods").isJsonArray()) {
							for (var gm : m.getAsJsonArray("supportedGenerationMethods")) {
								if ("generateContent".equals(gm.getAsString())) { supportsGen = true; break; }
							}
						}
						if (!supportsGen) continue;
						int score = 0;
						if (lo.contains("flash")) score += 1000;
						else if (lo.contains("pro")) score += 500;
						// Проверенные стабильные быстрые Flash-модели на бесплатном и платном тарифе — в приоритете!
						if (lo.equals("gemini-3.6-flash")) score += 460;
						else if (lo.equals("gemini-3.5-flash")) score += 450;
						else if (lo.equals("gemini-flash-lite-latest")) score += preferLite ? 490 : 410;
						else if (lo.equals("gemini-3.5-flash-lite")) score += preferLite ? 480 : 400;
						else if (lo.equals("gemini-flash-latest")) score += preferLite ? 220 : 320;
						Matcher mat = GEMINI_VER.matcher(lo);
						if (mat.find()) {
							int maj = Integer.parseInt(mat.group(1));
							int min = mat.group(2) != null ? Integer.parseInt(mat.group(2)) : 0;
							score += maj * 100 + min * 10;
						}
						if (lo.contains("lite")) score += preferLite ? 420 : -20;
						if (lo.contains("preview") || lo.contains("exp")) score -= 35;
						if (lo.matches(".*-\\d{3,4}$")) score -= 45;
						cands.add(new Cand(id, score));
					}
					cands.sort(Comparator.comparingInt(Cand::score).reversed());
					for (Cand c : cands) {
						out.add(c.id());
						if (out.size() >= 10) break;
					}
				}
			}
		} catch (Throwable t) {
			VadimNaTrone.LOG.warn("[judge] Не удалось получить список моделей Gemini: {}", t.toString());
		}
		if (preferLite) {
			out.add("gemini-flash-lite-latest");
			out.add("gemini-3.5-flash-lite");
			out.add("gemini-3.6-flash");
			out.add("gemini-3.5-flash");
			out.add("gemini-flash-latest");
		} else {
			out.add("gemini-3.6-flash");
			out.add("gemini-3.5-flash");
			out.add("gemini-flash-lite-latest");
			out.add("gemini-3.5-flash-lite");
			out.add("gemini-3.8-flash");
			out.add("gemini-3.7-flash");
			out.add("gemini-flash-latest");
		}
		return new ArrayList<>(out);
	}

	private static HttpResp postGeminiModel(RuntimeCfg cfg, String model, String jsonBody, Duration timeout) throws Exception {
		String url = "https://generativelanguage.googleapis.com/v1beta/models/" + model + ":generateContent?key=" + cfg.key();
		Map<String, String> hdr = Map.of("Content-Type", "application/json");
		return httpRequest(cfg, "POST", url, hdr, jsonBody.getBytes(StandardCharsets.UTF_8), timeout);
	}

	private static boolean isRetryableModelStatus(int code, String body) {
		if (code == 404 || code == 429 || code == 503) return true;
		// 400 перебираем только если это не ошибка геоблока / неверного ключа!
		if (code == 400 && body != null) {
			String lo = body.toLowerCase(Locale.ROOT);
			if (lo.contains("location is not supported") || lo.contains("api_key_invalid") || lo.contains("api key not valid")) {
				return false;
			}
			return true;
		}
		return false;
	}

	private record GeminiCallResult(String body, String model) {}

	/** Отправляет generateContent в Gemini с быстрым кэшем и автоперебором актуальных моделей при 404/429. */
	private static GeminiCallResult sendGeminiWithFallback(RuntimeCfg cfg, String jsonBody, Duration timeout, boolean updateCache) throws Exception {
		boolean preferLite = cfg.model().equalsIgnoreCase("lite");
		boolean hasExplicitModel = !cfg.model().isEmpty() && !preferLite;

		if (hasExplicitModel) {
			HttpResp resp = postGeminiModel(cfg, cfg.model(), jsonBody, timeout);
			if (resp.status() == 200) return new GeminiCallResult(resp.body(), cfg.model());
			throw new RuntimeException(explainHttpError(resp.status(), cfg.model(), resp.body(), cfg.proxy().enabled()));
		}

		String cached = preferLite ? discoveredGeminiLiteModel : discoveredGeminiModel;
		if (updateCache && !cached.isEmpty()) {
			try {
				HttpResp resp = postGeminiModel(cfg, cached, jsonBody, timeout);
				if (resp.status() == 200) return new GeminiCallResult(resp.body(), cached);
				String err = explainHttpError(resp.status(), cached, resp.body(), cfg.proxy().enabled());
				VadimNaTrone.LOG.warn("[judge] Кэшированная модель Gemini {} не сработала: {}", cached, err);
				if (!isRetryableModelStatus(resp.status(), resp.body())) throw new RuntimeException(err);
			} catch (RuntimeException re) {
				throw re;
			} catch (Exception netEx) {
				VadimNaTrone.LOG.warn("[judge] Сетевой сбой кэшированной модели {}: {}", cached, netEx.toString());
			}
			if (preferLite) discoveredGeminiLiteModel = "";
			else discoveredGeminiModel = "";
		}

		List<String> cands = discoverGeminiCandidates(cfg, preferLite);
		String lastErr = "Нет доступных моделей Gemini";
		boolean saw503 = false;
		// Делаем до 2 проходов по лучшим моделям (на бесплатном тарифе Gemini временные 503 часто проходят со 2-й попытки!)
		for (int pass = 0; pass < 2; pass++) {
			if (pass == 1) {
				if (!saw503) break;
				try { Thread.sleep(450L); } catch (InterruptedException ignored) {}
			}
			int limit = (pass == 0) ? Math.min(7, cands.size()) : Math.min(4, cands.size());
			for (int i = 0; i < limit; i++) {
				String model = cands.get(i);
				if (pass == 0 && updateCache && model.equals(cached)) continue;
				try {
					HttpResp resp = postGeminiModel(cfg, model, jsonBody, timeout);
					if (resp.status() == 200) {
						if (updateCache) {
							if (preferLite) discoveredGeminiLiteModel = model;
							else discoveredGeminiModel = model;
						}
						VadimNaTrone.LOG.info("[judge] Gemini модель {} ответила успешно (200 OK)", model);
						return new GeminiCallResult(resp.body(), model);
					}
					if (resp.status() == 503) saw503 = true;
					lastErr = explainHttpError(resp.status(), model, resp.body(), cfg.proxy().enabled());
					VadimNaTrone.LOG.warn("[judge] Модель Gemini {} не сработала: {}", model, lastErr);
					if (isRetryableModelStatus(resp.status(), resp.body())) continue;
					throw new RuntimeException(lastErr);
				} catch (RuntimeException re) {
					throw re;
				} catch (Exception netEx) {
					// Один таймаут/сброс TLS на конкретной модели НЕ убивает перебор остальных!
					lastErr = friendlyThrowable(netEx, cfg.proxy().enabled());
					VadimNaTrone.LOG.warn("[judge] Сетевой сбой модели Gemini {}: {}", model, lastErr);
				}
			}
		}
		if (saw503) {
			throw new RuntimeException("HTTP 503 (перегрузка серверов Google на бесплатном ключе) — попробуй ещё раз через пару секунд!");
		}
		throw new RuntimeException(lastErr);
	}

	// ==================== ПОНЯТНЫЕ РУССКИЕ СООБЩЕНИЯ ОБ ОШИБКАХ ====================

	private static String explainHttpError(int code, String model, String body, boolean usingProxy) {
		String lo = body == null ? "" : body.toLowerCase(Locale.ROOT);
		if (lo.contains("user location is not supported") || lo.contains("location is not supported")) {
			return usingProxy
					? "IP этого прокси тоже заблокирован Google — нужен зарубежный прокси (EU/US)"
					: "Google блокирует РФ IP — включи прокси выше или VPN";
		}
		if (lo.contains("api_key_invalid") || lo.contains("api key not valid") || code == 401) {
			return "Неверный API-ключ — проверь, нет ли пробелов";
		}
		if (code == 407) {
			return "Прокси отклонил логин/пароль (HTTP 407)";
		}
		if (code == 429 || lo.contains("resource_exhausted") || lo.contains("quota")) {
			return "Закончился лимит ключа (429) — попробуй Flash Lite или подожди минуту";
		}
		return "HTTP " + code + " (" + model + "): " + shortErr(body);
	}

	private static String friendlyThrowable(Throwable t, boolean usingProxy) {
		if (t instanceof IllegalArgumentException) return t.getMessage();
		if (t instanceof SocketTimeoutException) {
			return usingProxy
					? "Прокси не ответил за отведённое время — проверь IP/порт и тип (HTTP/SOCKS5)"
					: "Сервер ИИ не ответил (таймаут) — в РФ нужен VPN или прокси";
		}
		if (t instanceof UnknownHostException) {
			return usingProxy
					? "Не найден адрес прокси — проверь IP/домен прокси"
					: "Нет соединения с сервером ИИ — проверь интернет/VPN";
		}
		String msg = t.getMessage();
		if (msg == null || msg.isEmpty()) msg = t.getClass().getSimpleName();
		String lo = msg.toLowerCase(Locale.ROOT);
		if (usingProxy && (lo.contains("connection refused") || lo.contains("connect timed out") || lo.contains("reset"))) {
			return "Прокси не отвечает (" + shortErr(msg) + ") — проверь IP, порт и HTTP/SOCKS5";
		}
		return msg;
	}

	// ==================== ТЕСТ СВЯЗИ (ИЗ ЧАТА И ИЗ ОКНА [K]) ====================

	/** Быстрый тест сохранённых настроек из чата (/vadimjudge test). */
	public static void testAsync(Consumer<String> onResult) {
		testConfigAsync(apiKey, proxyType, proxySpec, modelOverride, true, r -> onResult.accept(r.message()));
	}

	/** Проверка связи из Служебного терминала в Хабе — абсолютно без спойлеров о Комнате 6 / ИИ / баттле! */
	public static void testHubTerminalAsync(String key, String proxyRaw, Consumer<TestResult> onResult) {
		String k = key == null ? "" : key.trim();
		String p = proxyRaw == null ? "" : proxyRaw.trim();
		ProxyType pt = p.isEmpty() ? ProxyType.OFF : (detectSchemeType(p) != null ? detectSchemeType(p) : ProxyType.AUTO);
		long t0 = System.currentTimeMillis();
		testConfigAsync(k, pt, p, "", true, res -> {
			if (res.ok()) {
				long ms = System.currentTimeMillis() - t0;
				String label = k.isEmpty() ? "Встроенный сигнал работает!" : "Сигнал подключён!";
				onResult.accept(new TestResult(true, label + " (" + ms + " мс) Можно жать «ГОТОВО»."));
			} else {
				onResult.accept(new TestResult(false, sanitizeSpoilerFreeError(res.message(), pt != ProxyType.OFF)));
			}
		});
	}

	private static String sanitizeSpoilerFreeError(String raw, boolean usingProxy) {
		String lo = raw == null ? "" : raw.toLowerCase(Locale.ROOT);
		if (lo.contains("формат прокси")) return "Неверный формат прокси (ip:порт или логин:пароль@ip:порт)";
		if (lo.contains("407") || lo.contains("логин/пароль") || lo.contains("логин и пароль")) {
			return "Прокси отклонил логин или пароль — проверь строку.";
		}
		if (lo.contains("503") || lo.contains("перегрузк") || lo.contains("high demand") || lo.contains("unavailable")) {
			return "Ключ и VPN работают, но сервер перегружен (503) — нажми ещё раз!";
		}
		if (lo.contains("рф") || lo.contains("location") || lo.contains("зарубежн") || lo.contains("заблокир")) {
			return usingProxy
					? "IP этого прокси не подходит — нужен зарубежный прокси."
					: "Нужен VPN или прокси (блокировка по стране).";
		}
		if (lo.contains("ключ") || lo.contains("401")) return "Неверный ключ доступа — проверь, нет ли пробелов.";
		if (lo.contains("429") || lo.contains("лимит")) return "Лимит ключа временно исчерпан (429) — подожди минуту.";
		if (usingProxy) return "Прокси не отвечает — проверь адрес и порт.";
		return "Нет связи — включи VPN или вставь прокси.";
	}

	/** Тест произвольных настроек прямо из окна [K] / терминала / чата (при пустом ключе тестит встроенный релей!). */
	public static void testConfigAsync(String key, ProxyType pType, String pSpec, String model,
			boolean updateCache, Consumer<TestResult> onResult) {
		String k = key == null ? "" : key.trim();
		String m = model == null ? "" : model.trim();
		if (m.equalsIgnoreCase("auto") || m.equalsIgnoreCase("default")) m = "";
		final String finalModel = m;

		new Thread(() -> {
			long t0 = System.currentTimeMillis();
			ParsedProxy px;
			try {
				px = parseProxy(pType, pSpec);
			} catch (IllegalArgumentException e) {
				onResult.accept(new TestResult(false, e.getMessage()));
				return;
			}
			RuntimeCfg cfg = new RuntimeCfg(k, customUrl, finalModel, px);
			try {
				String prov = cfg.provider();
				String usedModel;
				if (prov.equals("relay")) {
					Map<String, String> hdr = new LinkedHashMap<>();
					hdr.put("Content-Type", "application/json");
					hdr.put("x-vadim-token", BUILTIN_RELAY_TOKEN);
					if (!cfg.model().isEmpty() && !cfg.model().equalsIgnoreCase("lite")) {
						hdr.put("x-gemini-model", cfg.model());
					}
					byte[] pingBody = "{\"ping\":true}".getBytes(StandardCharsets.UTF_8);
					HttpResp r = httpRequest(cfg, "POST", BUILTIN_RELAY_URL, hdr, pingBody, Duration.ofSeconds(16));
					if (r.status() != 200) throw new RuntimeException(explainHttpError(r.status(), "relay", r.body(), px.enabled()));
					usedModel = "ВСТРОЕННЫЙ СЕРВЕР";
				} else if (prov.equals("gemini")) {
					String body = "{\"contents\":[{\"parts\":[{\"text\":\"Ответь одним словом: ГОТОВ\"}]}]}";
					GeminiCallResult res = sendGeminiWithFallback(cfg, body, Duration.ofSeconds(8), updateCache);
					usedModel = "GEMINI · " + res.model();
				} else {
					String url = !cfg.customUrl().isEmpty() ? cfg.customUrl()
							: prov.equals("groq") ? "https://api.groq.com/openai/v1/chat/completions"
							: "https://api.openai.com/v1/chat/completions";
					String mdl = (!cfg.model().isEmpty() && !cfg.model().equalsIgnoreCase("lite")) ? cfg.model()
							: prov.equals("groq") ? "llama-3.3-70b-versatile" : "gpt-4o-mini";
					JsonObject root = new JsonObject();
					root.addProperty("model", mdl);
					root.addProperty("max_tokens", 16);
					JsonArray msgs = new JsonArray();
					JsonObject msg = new JsonObject();
					msg.addProperty("role", "user");
					msg.addProperty("content", "Ответь одним словом: ГОТОВ");
					msgs.add(msg);
					root.add("messages", msgs);
					Map<String, String> hdr = new LinkedHashMap<>();
					hdr.put("Authorization", "Bearer " + cfg.key());
					hdr.put("Content-Type", "application/json");
					HttpResp r = httpRequest(cfg, "POST", url, hdr, root.toString().getBytes(StandardCharsets.UTF_8), Duration.ofSeconds(14));
					if (r.status() != 200) throw new RuntimeException(explainHttpError(r.status(), mdl, r.body(), px.enabled()));
					usedModel = prov.toUpperCase(Locale.ROOT) + " · " + mdl;
				}
				long ms = System.currentTimeMillis() - t0;
				String via = px.enabled() ? ("через " + px.type().label) : "напрямую";
				onResult.accept(new TestResult(true, "Работает! " + usedModel + " · " + ms + " мс (" + via + ")"));
			} catch (Throwable t) {
				onResult.accept(new TestResult(false, friendlyThrowable(t, px.enabled())));
			}
		}, "vadim-judge-test").start();
	}

	// ==================== ПРИЁМ ЗАПИСЕЙ И СУДЕЙСТВО РАУНДА ====================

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
			final List<PlayerClip> clips = new ArrayList<>();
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
			RuntimeCfg cfg = currentRuntimeCfg();
			String prov = cfg.provider();
			String jsonText;
			if (prov.equals("relay")) {
				jsonText = callBuiltinRelay(cfg, vadimVerse, clips);
			} else if (prov.equals("gemini")) {
				try {
					jsonText = callGemini(cfg, vadimVerse, clips);
				} catch (Throwable directErr) {
					if (!cfg.proxy().enabled()) {
						VadimNaTrone.LOG.warn("[judge] Прямой Gemini не ответил ({}), пробую встроенный релей...", directErr.toString());
						jsonText = callBuiltinRelay(cfg, vadimVerse, clips);
					} else {
						throw directErr;
					}
				}
			} else if (prov.equals("groq")) {
				jsonText = callGroq(cfg, vadimVerse, clips);
			} else {
				jsonText = callCustomOpenAi(cfg, vadimVerse, clips);
			}
			JsonObject obj = extractJson(jsonText);
			boolean teamWon = "team".equalsIgnoreCase(str(obj, "winner", "vadim"));
			// Храним оценки в десятых (70 = 7/10, 75 = 7.5/10), чтобы поддерживать полбалла!
			int vScore10 = 70; // Вадим гарантированно получает ровно 7/10
			int rawTeam10 = clampScore10(score10(obj, "team_score", teamWon ? 75 : 50));
			int tScore10 = teamWon ? Math.max(75, rawTeam10) : Math.min(70, Math.max(10, rawTeam10));
			String mvp = str(obj, "mvp", clips.isEmpty() ? "MC" : clips.get(0).name);
			String worst = str(obj, "worst", clips.isEmpty() ? "MC" : clips.get(clips.size() - 1).name);
			String comment = trimUtf(str(obj, "comment", teamWon ? "Зал взорвался — выбили больше 7.5 и разнесли Вадима на его же бите!" : "Не дотянули до 7.5 — Вадим на своих железных 7/10 спокойно забрал раунд."), 250);
			String roast = trimUtf(str(obj, "roast", teamWon ? "Вадим, тебя только что уделали на твоей же сцене — слазь с трона, позорище!" : "промямлил полную хрень в микрофон и слил раунд"), 250);
			sendVerdict(new HubPayloads.Room6JudgeVerdict(round, true, teamWon, tScore10, vScore10, mvp, worst, comment, roast, ""));
		} catch (Throwable t) {
			VadimNaTrone.LOG.warn("[judge] Сбой ИИ-судьи в раунде {}: {}", round, t.toString());
			sendVerdict(new HubPayloads.Room6JudgeVerdict(round, false, false, 0, 0, "", "", "", "",
					trimUtf(t.getMessage() == null ? t.getClass().getSimpleName() : t.getMessage(), 120)));
		}
	}

	private static String buildPrompt(String vadimVerse, List<PlayerClip> clips, List<String> transcripts) {
		StringBuilder sb = new StringBuilder();
		sb.append("Ты — МАКСИМАЛЬНО АГРЕССИВНЫЙ, придирчивый и остроумный судья андеграундного рэп-баттла без цензуры (как на самом злом Versus) в комедийной игре «Вадим на Троне».\n");
		sb.append("ТВОЙ СТИЛЬ РЕЧИ: жёсткий, без цензуры, с живым русским матом, уличным сленгом и угарными образами — ВСЕГДА, при любом исходе! Если слили игроки — беспощадно хуесосишь их. Если победили игроки — не пиши пресных шаблонов: устрой яркую, угарную прожарку Вадима и дерзко разбери панч игроков, чтобы зал орал!\n");
		sb.append("СУДИ СТРОГО И ЧЕСТНО (С ШАГОМ 0.5 БАЛЛА): игроки импровизируют ВЖИВУЮ за 9 секунд на 4 заданных слова-рифмы, а MC Вадим ВСЕГДА гарантированно получает ровно 7/10. Чтобы победить Вадима, команда должна набрать от 7.5 до 10 баллов!\n\n");
		sb.append("Заготовленный куплет MC Вадима в этом раунде (ГАРАНТИРОВАННАЯ ОЦЕНКА ВАДИМА: строго vadim_score = 7):\n").append(vadimVerse).append("\n\n");
		sb.append("Участники команды (каждому даны 4 заданных слова-рифмы, по 1 на строку):\n");
		for (int i = 0; i < clips.size(); i++) {
			PlayerClip c = clips.get(i);
			sb.append(i + 1).append(". Ник: ").append(c.name)
					.append(" | Заданные слова-цели: ").append(c.rhymes);
			if (c.speech < 0.08f) {
				sb.append(" | [В микрофоне почти тишина]");
			}
			if (transcripts != null && i < transcripts.size()) {
				sb.append("\n   Расшифровка: «").append(transcripts.get(i)).append("»");
			}
			sb.append("\n");
		}
		sb.append("\nЖЁСТКИЕ ПРАВИЛА ОЦЕНКИ (ВАДИМ ВСЕГДА = 7/10, ПОБЕДА КОМАНДЫ СТРОГО ОТ 7.5/10!):\n");
		sb.append("1. КОГДА ПОБЕЖДАЕТ \"vadim\" (team_score 1.0..7.0 с шагом 0.5, vadim_score строго 7) — БЕСПОЩАДНО РАЗНОСИ ИГРОКА:\n");
		sb.append("   - Промолчал, промямлил кашу или заглох на половине раунда (1..2.5/10);\n");
		sb.append("   - Бессвязный набор слов ради последнего слова («раз-два удвоить / шкаф помидор ТРОН / список покупок») (1..3.5/10);\n");
		sb.append("   - ЗАПИНКИ И ЗАТУПЫ УЧИТЫВАЮТСЯ: лёгкая живая запинка на одном слове при цельной строке слегка снижает балл на 0.5–1 (но не убивает сильный куплет), А ВОТ жёсткие затупы со сплошным «эээ / ааа / чё бля» вместо нормальной фразы и бессвязными огрызками перед рифмой (например: «у тебя всё оч эээ ПЛОХО / и потому ты эээ че бля СВЯЗЬ») — это гарантированный слив (2.5..5.5/10 vs 7/10 Вадима)! Разноси игрока за такие затупы!\n");
		sb.append("   - Пропустил 2+ заданных слов из 4 — автоматический слив (2..4.5/10);\n");
		sb.append("   - Пропустил 1 слово И остальные строки слабые/средние, ИЛИ просто скучно/вяло проговорил банальные фразы «для галочки» без панча — это 5.5..7.0/10, НЕ ДОТЯНУЛ до 7.5 → побеждает \"vadim\"!\n");
		sb.append("   - В команде из нескольких человек один участник откровенно промолчал, жёстко затупил или слил раунд халтурой.\n");
		sb.append("2. КОГДА ПОБЕЖДАЕТ \"team\" (team_score 7.5..10.0 с шагом 0.5, vadim_score строго 7) — ЗАСЛУЖЕННАЯ ПОБЕДА + УГАРНАЯ ПРОЖАРКА ВАДИМА:\n");
		sb.append("   - Игрок уверенно и связно зачитал вживую 3–4 полноценные осмысленные строчки, чётко вставил все 4 заданных слова (или 3 слова, если при этом реально мощный/угарный панч!), и в куплете есть реальный панч, смешной образ или чёткий наезд на Вадима — тогда 7.5..10/10 и победа \"team\"!\n");
		sb.append("   - Если вышло «на грани» (ровно 7.0/10) — Вадим защищает трон, для победы нужно именно 7.5+!\n");
		sb.append("3. ВАЖНО ПРО МАТ: за мат НЕ снижай, но ПРОСТО МАТ («чё бля / сука / нахуй» ради связки или затыкания паузы) НИКАКОГО ПЛЮС-БАЛЛА НЕ ДАЁТ! Мат идёт в плюс ТОЛЬКО если он непосредственно в тему — реально усиливает панч, рифму или смешной наезд на Вадима.\n");
		sb.append("4. В аудио нет минусовки (только голос игрока) — НЕ выдумывай, что он «мимо бита», если он читает ровно в темпе (а вот за «эээ» и паузы-затупы наказывай!).\n");
		sb.append("5. ОБЯЗАТЕЛЬНО покажи, что ты РЕАЛЬНО СЛУШАЛ аудио: процитируй или обыграй конкретную услышанную строчку/панч (при победе команды) либо конкретный затуп/«эээ»/проёбанное слово (при победе Вадима).\n");
		sb.append("6. В \"roast\" (12–22 слова, до 170 символов, МАКСИМАЛЬНО ярко, смешно и без цензуры — покажут на ГЛАВНОМ ЭКРАНЕ перед лицом!):\n");
		sb.append("   - если winner=\"vadim\" — беспощадно хуесось худшего игрока (\"worst\") за конкретный проёб/затуп;\n");
		sb.append("   - если winner=\"team\" — НЕ пиши банальщину! Подхвати самую угарную фразу/образ игрока и добей ВАДИМА яркой, смешной, злой метафорой или панчем от себя (чтобы компания в голос заржала!).\n");
		sb.append("7. В \"comment\" (1–2 ёмких предложения, до 190 символов — тоже покажут ПЕРЕД ЛИЦОМ на экране как «Анализ судьи»!):\n");
		sb.append("   - Сделай конкретный разбор раунда в своём дерзком стиле без цензуры: объясни, ЗА ЧТО именно поставил такую оценку (например 7.5/10 или 5.5/10), какая строчка вытащила раунд или где именно сдулись/затупили/не дотянули до 7.5!\n");
		sb.append("8. СТРОГО: \"vadim_score\" ВСЕГДА равен 7. \"team_score\" — число с шагом 0.5 (например 4.5, 6.5, 7.5, 8.5). При winner=\"team\" ставь team_score от 7.5 до 10; при winner=\"vadim\" ставь team_score от 1 до 7. НЕ используй обратные слэши \\ внутри текста.\n");
		sb.append("Верни ТОЛЬКО валидный JSON без markdown:\n");
		sb.append("{\"winner\":\"team\" или \"vadim\",\"team_score\":7.5,\"vadim_score\":7,\"mvp\":\"точный_ник\",\"worst\":\"точный_ник\",\"comment\":\"...\",\"roast\":\"...\"}");
		return sb.toString();
	}

	/** Groq: 1) Whisper-large-v3-turbo расшифровывает каждую запись -> 2) Llama-3.3-70b судит! */
	private static String callGroq(RuntimeCfg cfg, String vadimVerse, List<PlayerClip> clips) throws Exception {
		List<String> texts = new ArrayList<>();
		for (PlayerClip c : clips) {
			byte[] adpcm = c.join();
			if (adpcm.length < 400 || c.speech < 0.04f) {
				texts.add("[тишина / почти ничего не сказал]");
				continue;
			}
			byte[] wav = Room6Mic.adpcmToWav(adpcm, Room6Mic.RATE);
			String txt = groqWhisper(cfg, wav);
			texts.add(txt.isEmpty() ? "[неразборчивое мычание]" : txt);
		}
		String prompt = buildPrompt(vadimVerse, clips, texts);
		String model = (!cfg.model().isEmpty() && !cfg.model().equalsIgnoreCase("lite")) ? cfg.model() : "llama-3.3-70b-versatile";
		JsonObject root = new JsonObject();
		root.addProperty("model", model);
		root.addProperty("temperature", 0.65);
		JsonObject rf = new JsonObject();
		rf.addProperty("type", "json_object");
		root.add("response_format", rf);
		JsonArray msgs = new JsonArray();
		JsonObject m = new JsonObject();
		m.addProperty("role", "user");
		m.addProperty("content", prompt);
		msgs.add(m);
		root.add("messages", msgs);

		Map<String, String> hdr = new LinkedHashMap<>();
		hdr.put("Authorization", "Bearer " + cfg.key());
		hdr.put("Content-Type", "application/json");
		HttpResp resp = httpRequest(cfg, "POST", "https://api.groq.com/openai/v1/chat/completions",
				hdr, root.toString().getBytes(StandardCharsets.UTF_8), Duration.ofSeconds(14));
		if (resp.status() != 200) throw new RuntimeException("Groq LLM HTTP " + resp.status() + ": " + shortErr(resp.body()));
		JsonObject j = JsonParser.parseString(resp.body()).getAsJsonObject();
		return j.getAsJsonArray("choices").get(0).getAsJsonObject().getAsJsonObject("message").get("content").getAsString();
	}

	private static String groqWhisper(RuntimeCfg cfg, byte[] wav) throws Exception {
		String boundary = "----VadimRap" + System.nanoTime();
		ByteArrayOutputStream body = new ByteArrayOutputStream();
		body.write(("--" + boundary + "\r\nContent-Disposition: form-data; name=\"model\"\r\n\r\nwhisper-large-v3-turbo\r\n").getBytes(StandardCharsets.UTF_8));
		body.write(("--" + boundary + "\r\nContent-Disposition: form-data; name=\"language\"\r\n\r\nru\r\n").getBytes(StandardCharsets.UTF_8));
		body.write(("--" + boundary + "\r\nContent-Disposition: form-data; name=\"file\"; filename=\"mc.wav\"\r\nContent-Type: audio/wav\r\n\r\n").getBytes(StandardCharsets.UTF_8));
		body.write(wav);
		body.write(("\r\n--" + boundary + "--\r\n").getBytes(StandardCharsets.UTF_8));

		Map<String, String> hdr = new LinkedHashMap<>();
		hdr.put("Authorization", "Bearer " + cfg.key());
		hdr.put("Content-Type", "multipart/form-data; boundary=" + boundary);
		HttpResp resp = httpRequest(cfg, "POST", "https://api.groq.com/openai/v1/audio/transcriptions",
				hdr, body.toByteArray(), Duration.ofSeconds(12));
		if (resp.status() != 200) return "[ошибка распознавания]";
		JsonObject j = JsonParser.parseString(resp.body()).getAsJsonObject();
		return j.has("text") ? j.get("text").getAsString().trim() : "";
	}

	/** Собирает JSON-запрос Gemini с WAV-аудио всех игроков (общий для прямого Gemini и встроенного релея). */
	private static String buildGeminiRequestBody(String vadimVerse, List<PlayerClip> clips) {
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
		genCfg.addProperty("temperature", 0.65);

		JsonArray safety = new JsonArray();
		for (String cat : new String[] {
				"HARM_CATEGORY_HARASSMENT", "HARM_CATEGORY_HATE_SPEECH",
				"HARM_CATEGORY_SEXUALLY_EXPLICIT", "HARM_CATEGORY_DANGEROUS_CONTENT" }) {
			JsonObject s = new JsonObject();
			s.addProperty("category", cat);
			s.addProperty("threshold", "BLOCK_NONE");
			safety.add(s);
		}

		JsonObject root = new JsonObject();
		root.add("contents", contents);
		root.add("generationConfig", genCfg);
		root.add("safetySettings", safety);
		return root.toString();
	}

	/** Встроенный бесплатный релей-сервер на Netlify (работает в РФ без VPN и без ключа!). */
	private static String callBuiltinRelay(RuntimeCfg cfg, String vadimVerse, List<PlayerClip> clips) throws Exception {
		String body = buildGeminiRequestBody(vadimVerse, clips);
		Map<String, String> hdr = new LinkedHashMap<>();
		hdr.put("Content-Type", "application/json");
		hdr.put("x-vadim-token", BUILTIN_RELAY_TOKEN);
		if (cfg.model().equalsIgnoreCase("lite")) {
			hdr.put("x-prefer-lite", "1");
		} else if (!cfg.model().isEmpty()) {
			hdr.put("x-gemini-model", cfg.model());
		}
		long t0 = System.currentTimeMillis();
		HttpResp resp = httpRequest(cfg, "POST", BUILTIN_RELAY_URL, hdr, body.getBytes(StandardCharsets.UTF_8), Duration.ofSeconds(32));
		if (resp.status() != 200) {
			throw new RuntimeException(explainHttpError(resp.status(), "relay", resp.body(), cfg.proxy().enabled()));
		}
		VadimNaTrone.LOG.info("[judge] Встроенный релей ответил успешно (200 OK, {} мс)", System.currentTimeMillis() - t0);
		return extractGeminiText(JsonParser.parseString(resp.body()).getAsJsonObject());
	}

	/** Google Gemini: шлём все WAV-клипы игроков напрямую в актуальную модель Gemini Flash (нативно слушает голос!). */
	private static String callGemini(RuntimeCfg cfg, String vadimVerse, List<PlayerClip> clips) throws Exception {
		GeminiCallResult res = sendGeminiWithFallback(cfg, buildGeminiRequestBody(vadimVerse, clips), Duration.ofSeconds(20), true);
		return extractGeminiText(JsonParser.parseString(res.body()).getAsJsonObject());
	}

	/** Безопасно вытаскивает текст из ответа Gemini (пропуская thought-блоки thinking-моделей). */
	private static String extractGeminiText(JsonObject j) {
		if (!j.has("candidates") || !j.get("candidates").isJsonArray() || j.getAsJsonArray("candidates").isEmpty()) {
			String fb = j.has("promptFeedback") ? j.get("promptFeedback").toString() : "пустой ответ";
			throw new RuntimeException("Gemini не вернул вердикт: " + shortErr(fb));
		}
		JsonObject cand = j.getAsJsonArray("candidates").get(0).getAsJsonObject();
		if (!cand.has("content") || !cand.getAsJsonObject("content").has("parts")) {
			String reason = cand.has("finishReason") ? cand.get("finishReason").getAsString() : "unknown";
			throw new RuntimeException("Gemini отклонил ответ (finishReason=" + reason + ")");
		}
		StringBuilder sb = new StringBuilder();
		for (var el : cand.getAsJsonObject("content").getAsJsonArray("parts")) {
			if (!el.isJsonObject()) continue;
			JsonObject p = el.getAsJsonObject();
			if (p.has("thought") && p.get("thought").isJsonPrimitive() && p.get("thought").getAsBoolean()) continue;
			if (p.has("text") && !p.get("text").isJsonNull()) sb.append(p.get("text").getAsString());
		}
		if (sb.isEmpty()) throw new RuntimeException("Gemini вернул пустой текст");
		return sb.toString();
	}

	/** Любой OpenAI-совместимый шлюз (OpenRouter / ProxyAPI и т.д.). */
	private static String callCustomOpenAi(RuntimeCfg cfg, String vadimVerse, List<PlayerClip> clips) throws Exception {
		String url = !cfg.customUrl().isEmpty() ? cfg.customUrl() : "https://api.openai.com/v1/chat/completions";
		String model = (!cfg.model().isEmpty() && !cfg.model().equalsIgnoreCase("lite")) ? cfg.model() : "google/gemini-2.5-flash";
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

		Map<String, String> hdr = new LinkedHashMap<>();
		hdr.put("Authorization", "Bearer " + cfg.key());
		hdr.put("Content-Type", "application/json");
		HttpResp resp = httpRequest(cfg, "POST", url, hdr, root.toString().getBytes(StandardCharsets.UTF_8), Duration.ofSeconds(16));
		if (resp.status() != 200) throw new RuntimeException("Custom HTTP " + resp.status() + ": " + shortErr(resp.body()));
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
		try {
			return JsonParser.parseString(clean).getAsJsonObject();
		} catch (Throwable firstErr) {
			String repaired = sanitizeJsonEscapes(clean);
			try {
				return JsonParser.parseString(repaired).getAsJsonObject();
			} catch (Throwable secondErr) {
				JsonObject fb = fallbackRegexJson(repaired);
				if (fb != null) return fb;
				throw firstErr instanceof RuntimeException re ? re : new RuntimeException(firstErr);
			}
		}
	}

	/** Чинит битые escape-последовательности (битый unicode-escape от Gemini) и сырые переносы внутри JSON-строк. */
	private static String sanitizeJsonEscapes(String s) {
		StringBuilder out = new StringBuilder(s.length() + 16);
		boolean inStr = false;
		for (int i = 0; i < s.length(); i++) {
			char ch = s.charAt(i);
			if (!inStr) {
				out.append(ch);
				if (ch == '"') inStr = true;
				continue;
			}
			if (ch == '"') {
				inStr = false;
				out.append(ch);
			} else if (ch == '\r' || ch == '\n' || ch == '\t') {
				out.append(' ');
			} else if (ch == '\\') {
				if (i + 1 >= s.length()) continue;
				char nx = s.charAt(i + 1);
				if (nx == '"' || nx == '\\' || nx == '/' || nx == 'b' || nx == 'f' || nx == 'n' || nx == 'r' || nx == 't') {
					out.append('\\').append(nx);
					i++;
				} else if (nx == 'u' && i + 5 < s.length()
						&& isHex(s.charAt(i + 2)) && isHex(s.charAt(i + 3))
						&& isHex(s.charAt(i + 4)) && isHex(s.charAt(i + 5))) {
					out.append(s, i, i + 6);
					i += 5;
				} else {
					// Битый escape-символ — выбрасываем лишний слэш, чтобы Gson не падал!
					if (nx == 'u') i++;
				}
			} else if (ch >= 0x20) {
				out.append(ch);
			}
		}
		return out.toString();
	}

	private static boolean isHex(char c) {
		return (c >= '0' && c <= '9') || (c >= 'a' && c <= 'f') || (c >= 'A' && c <= 'F');
	}

	private static JsonObject fallbackRegexJson(String s) {
		Matcher mw = Pattern.compile("\"winner\"\\s*:\\s*\"([^\"]+)\"").matcher(s);
		if (!mw.find()) return null;
		JsonObject o = new JsonObject();
		o.addProperty("winner", mw.group(1));
		for (String numKey : new String[] { "team_score", "vadim_score" }) {
			Matcher mn = Pattern.compile("\"" + numKey + "\"\\s*:\\s*(\\d+(?:[.,]\\d+)?)").matcher(s);
			if (mn.find()) {
				try { o.addProperty(numKey, Double.parseDouble(mn.group(1).replace(',', '.'))); } catch (Exception ignored) {}
			}
		}
		for (String strKey : new String[] { "mvp", "worst", "comment", "roast" }) {
			Matcher ms = Pattern.compile("\"" + strKey + "\"\\s*:\\s*\"((?:[^\"\\\\]|\\\\.)*)\"").matcher(s);
			if (ms.find()) o.addProperty(strKey, ms.group(1).replace("\\\"", "\""));
		}
		return o;
	}

	private static String str(JsonObject o, String k, String def) {
		return o.has(k) && !o.get(k).isJsonNull() ? o.get(k).getAsString().trim() : def;
	}

	/** Парсит оценку 1..10 с шагом 0.5 и возвращает её в десятых (7.5 -> 75, 7 -> 70). */
	private static int score10(JsonObject o, String k, int def10) {
		try {
			if (!o.has(k) || o.get(k).isJsonNull()) return def10;
			String raw = o.get(k).getAsString().trim().replace(',', '.');
			double d = Double.parseDouble(raw);
			return (int) (Math.round(d * 2.0) * 5L);
		} catch (Exception e) {
			return def10;
		}
	}

	private static int clampScore10(int v) { return Math.max(0, Math.min(100, v)); }
	private static String shortErr(String s) { return s == null ? "" : (s.length() > 220 ? s.substring(0, 220) : s); }
	private static String trimUtf(String s, int max) { return s == null ? "" : (s.length() > max ? s.substring(0, max) : s); }
}
