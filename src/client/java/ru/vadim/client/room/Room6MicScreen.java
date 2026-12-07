package ru.vadim.client.room;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.CharacterEvent;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.FontDescription;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.util.Mth;
import org.lwjgl.glfw.GLFW;
import ru.vadim.VadimNaTrone;

import javax.sound.sampled.TargetDataLine;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Экран настроек Комнаты 6 (открывается по [K], /vadimmic или /vadimjudge):
 * - Вкладка 1: МИКРОФОН (VOSK) — выбор микрофона ОС, живой уровень звука и живой тест Vosk.
 * - Вкладка 2: ИИ-СУДЬЯ И ПРОКСИ — API-ключ (Gemini/Groq), HTTP/SOCKS5 прокси с паролем,
 *   выбор модели (Авто / Flash Lite / Своя), вставка из буфера в 1 клик и живая проверка связи.
 */
public final class Room6MicScreen extends Screen {
	public static final int TAB_MIC = 0;
	public static final int TAB_JUDGE = 1;

	private static final int FIELD_NONE = 0;
	private static final int FIELD_KEY = 1;
	private static final int FIELD_PROXY = 2;
	private static final int FIELD_MODEL = 3;

	private static final int MODEL_AUTO = 0;
	private static final int MODEL_LITE = 1;
	private static final int MODEL_CUSTOM = 2;

	private static final FontDescription MONO = new FontDescription.Resource(VadimNaTrone.id("pt_mono"));
	private static final FontDescription SANS = new FontDescription.Resource(VadimNaTrone.id("pt_sans"));

	private static final int PW = 368;
	private static final int PAD = 14;
	private static final int CONTENT_W = PW - PAD * 2; // 340
	private static final int ROW_H = 22;
	private static final int MAX_ROWS = 5;

	private int activeTab;

	// ---- Состояние вкладки Микрофон ----
	private final List<String> mics = new ArrayList<>();
	private String pickedMic;
	private int scroll = 0;
	private volatile int probeGen = 0;
	private volatile float liveLevel = 0f;
	private volatile boolean micDead = false;
	private volatile String deadReason = "";
	private volatile String liveTranscript = "";
	private float shownLevel = 0f;

	// ---- Состояние вкладки ИИ-судья и Прокси ----
	private String keyText;
	private boolean showKey = false;
	private Room6Judge.ProxyType proxyMode;
	private String proxyText;
	private int modelMode;
	private String customModelText;

	private int focusedField = FIELD_NONE;
	private int cursorPos = 0;
	private boolean allSelected = false;

	private volatile int statusKind = 0; // 0=idle, 1=wait, 2=ok, 3=err
	private volatile String statusText = "";
	private volatile int testGen = 0;

	public Room6MicScreen() {
		this(TAB_MIC);
	}

	public Room6MicScreen(int initialTab) {
		super(Component.literal("Настройки баттла — Комната 6"));
		this.activeTab = (initialTab == TAB_JUDGE) ? TAB_JUDGE : TAB_MIC;
		this.pickedMic = Room6Judge.micName();
		this.keyText = Room6Judge.apiKey();
		this.proxyMode = Room6Judge.proxyType();
		this.proxyText = Room6Judge.proxySpec();
		String mo = Room6Judge.modelOverride();
		if (mo.isEmpty()) {
			this.modelMode = MODEL_AUTO;
			this.customModelText = "";
		} else if (mo.equalsIgnoreCase("lite")) {
			this.modelMode = MODEL_LITE;
			this.customModelText = "";
		} else {
			this.modelMode = MODEL_CUSTOM;
			this.customModelText = mo;
		}
		resetIdleStatus();
	}

	private void resetIdleStatus() {
		if (keyText.trim().isEmpty()) {
			statusKind = 0;
			statusText = "Ключ не задан — раунды судит встроенный офлайн Vosk.";
		} else {
			String p = Room6Judge.providerForKey(keyText, Room6Judge.customUrl()).toUpperCase(Locale.ROOT);
			String px = (proxyMode == Room6Judge.ProxyType.OFF || proxyText.trim().isEmpty())
					? "напрямую (в РФ нужен VPN)" : ("через " + proxyMode.label);
			statusKind = 0;
			statusText = "Настроен " + p + " (" + px + "). Нажми «ПРОВЕРИТЬ СВЯЗЬ».";
		}
	}

	@Override
	protected void init() {
		if (!Room6Vosk.isReady() && !Room6Vosk.isLoading()) {
			Room6Vosk.preloadAsync();
		}
		if (mics.isEmpty()) {
			mics.add(""); // системный по умолчанию
			mics.addAll(Room6Mic.devices());
			if (!mics.contains(pickedMic)) pickedMic = "";
			int idx = mics.indexOf(pickedMic);
			scroll = Math.max(0, Math.min(maxScroll(), idx - MAX_ROWS + 1));
		}
		if (activeTab == TAB_MIC) {
			startProbe();
		}
	}

	private void switchTab(int tab) {
		if (activeTab == tab) return;
		activeTab = tab;
		focusedField = FIELD_NONE;
		allSelected = false;
		clickSound(1.25f);
		if (activeTab == TAB_MIC) {
			startProbe();
		} else {
			probeGen++; // освобождаем микрофон пока настраиваем ИИ/прокси
		}
	}

	private int maxScroll() {
		return Math.max(0, mics.size() - MAX_ROWS);
	}

	private int visibleRows() {
		return Math.min(MAX_ROWS, Math.max(1, mics.size()));
	}

	private int panelHeight() {
		if (activeTab == TAB_MIC) {
			return 154 + visibleRows() * (ROW_H + 3);
		}
		return (modelMode == MODEL_CUSTOM) ? 314 : 290;
	}

	private int panelLeft() { return (width - PW) / 2; }
	private int panelTop() { return Math.max(8, (height - panelHeight()) / 2); }

	private void pickMic(String dev) {
		pickedMic = dev;
		Room6Judge.setMicName(dev);
		clickSound(1.2f);
		startProbe();
	}

	private void startProbe() {
		final int gen = ++probeGen;
		final String target = pickedMic;
		liveLevel = 0f;
		micDead = false;
		deadReason = "";
		liveTranscript = "";

		Thread th = new Thread(() -> {
			TargetDataLine line = null;
			Room6Vosk.Session vosk = null;
			try {
				Room6Mic.OpenedMic om = Room6Mic.openMic(target);
				line = om.line();
				int srcRate = om.sampleRate();
				line.start();
				if (Room6Vosk.isReady()) vosk = Room6Vosk.openFreeDictation();

				byte[] raw = new byte[(srcRate / 20) * 2];
				byte[] voskAcc = new byte[3200];
				int vPos = 0;

				while (probeGen == gen) {
					int n = line.read(raw, 0, raw.length);
					if (n <= 0) break;

					byte[] pcm16 = (srcRate == Room6Mic.RATE) ? raw : Room6Mic.downsampleTo16k(raw, n, srcRate);
					int len16 = (srcRate == Room6Mic.RATE) ? n : pcm16.length;

					int peak = 0;
					for (int i = 0; i + 1 < len16; i += 2) {
						short s = (short) ((pcm16[i + 1] << 8) | (pcm16[i] & 0xFF));
						peak = Math.max(peak, Math.abs((int) s));
					}
					if (probeGen == gen) {
						liveLevel = Math.min(1.0f, peak / 22000.0f);
					}

					if (vosk == null && Room6Vosk.isReady()) {
						vosk = Room6Vosk.openFreeDictation();
					}
					if (vosk != null) {
						int off = 0;
						while (off < len16) {
							int take = Math.min(len16 - off, voskAcc.length - vPos);
							System.arraycopy(pcm16, off, voskAcc, vPos, take);
							vPos += take;
							off += take;
							if (vPos >= voskAcc.length) {
								String txt = vosk.feedText(voskAcc, vPos);
								if (!txt.isEmpty() && probeGen == gen) liveTranscript = txt;
								vPos = 0;
							}
						}
					}
				}
			} catch (Throwable t) {
				if (probeGen == gen) {
					micDead = true;
					deadReason = t.getMessage() != null ? t.getMessage() : t.getClass().getSimpleName();
				}
			} finally {
				if (vosk != null) try { vosk.close(); } catch (Throwable ignored) {}
				if (line != null) try { line.stop(); line.close(); } catch (Throwable ignored) {}
			}
		}, "vadim-r6-mic-probe");
		th.setDaemon(true);
		th.start();
	}

	private String effectiveModelValue() {
		if (modelMode == MODEL_LITE) return "lite";
		if (modelMode == MODEL_CUSTOM) return customModelText.trim();
		return "";
	}

	private void runConnectionTest() {
		clickSound(1.3f);
		final int gen = ++testGen;
		String pxMsg = (proxyMode == Room6Judge.ProxyType.OFF || proxyText.trim().isEmpty())
				? "..." : (" через " + proxyMode.label + "...");
		statusKind = 1;
		statusText = "Проверяю связь" + pxMsg;

		Room6Judge.testConfigAsync(keyText, proxyMode, proxyText, effectiveModelValue(), true, res -> {
			if (minecraft != null) {
				minecraft.execute(() -> {
					if (testGen != gen) return;
					statusKind = res.ok() ? 2 : 3;
					statusText = (res.ok() ? "✓ " : "✕ ") + res.message();
					clickSound(res.ok() ? 1.5f : 0.7f);
				});
			}
		});
	}

	private void saveAndClose() {
		// Проверяем формат прокси, если он включён и заполнен — чтобы сразу подсказать при опечатке
		if (proxyMode != Room6Judge.ProxyType.OFF && !proxyText.trim().isEmpty()) {
			try {
				Room6Judge.ParsedProxy parsed = Room6Judge.parseProxy(proxyMode, proxyText);
				proxyMode = parsed.type();
				proxyText = Room6Judge.stripScheme(proxyText);
			} catch (IllegalArgumentException e) {
				statusKind = 3;
				statusText = "✕ " + e.getMessage();
				clickSound(0.7f);
				return;
			}
		}
		Room6Judge.saveUiSettings(keyText, proxyMode, proxyText, effectiveModelValue());
		clickSound(1.45f);
		onClose();
	}

	@Override
	public void onClose() {
		probeGen++;
		testGen++;
		super.onClose();
	}

	@Override
	public boolean isPauseScreen() { return false; }

	@Override
	public void renderBackground(GuiGraphics g, int mx, int my, float pt) {}

	@Override
	public void render(GuiGraphics g, int mx, int my, float pt) {
		g.fill(0, 0, width, height, 0xAA07050C);
		int px = panelLeft(), py = panelTop(), ph = panelHeight();

		// Внешняя неоновая карточка в стиле Клуба «ТРОН»
		g.fill(px - 2, py - 2, px + PW + 2, py + ph + 2, 0xFFA855F7);
		g.fill(px - 1, py - 1, px + PW + 1, py + ph + 1, 0xFF28203A);
		g.fill(px, py, px + PW, py + ph, 0xF5101018);

		// Шапка + бейдж статуса ИИ
		g.fill(px, py, px + PW, py + 47, 0xFF1A1426);
		g.fill(px, py + 47, px + PW, py + 48, 0xFF3C4058);

		drawFitLeft(g, sans("НАСТРОЙКИ БАТТЛА · КОМНАТА 6"), px + PAD, py + 7, 210, 0.92f, 0xFFFFD65A);

		String prov = Room6Judge.providerForKey(keyText, Room6Judge.customUrl());
		boolean aiOn = !prov.equals("offline");
		String badgeTxt = aiOn ? ("ИИ-СУДЬЯ: " + prov.toUpperCase(Locale.ROOT)) : "ОФЛАЙН (VOSK)";
		int bw = Math.min(118, Math.round(font.width(mono(badgeTxt)) * 0.72f) + 12);
		int bx = px + PW - PAD - bw;
		int by = py + 5;
		g.fill(bx - 1, by - 1, bx + bw + 1, by + 15, aiOn ? 0xFF4ADE80 : 0xFF5A607A);
		g.fill(bx, by, bx + bw, by + 14, aiOn ? 0xFF122B1E : 0xFF1A1C2B);
		drawCenteredScaled(g, mono(badgeTxt), bx + bw / 2f, by + 4f, 0.72f, aiOn ? 0xFF4ADE80 : 0xFF9AA0BE);

		// Две вкладки
		int tabW = (CONTENT_W - 6) / 2;
		int tabY = py + 26;
		int tabH = 21;
		drawTab(g, px + PAD, tabY, tabW, tabH, "МИКРОФОН (VOSK)", activeTab == TAB_MIC, mx, my);
		drawTab(g, px + PAD + tabW + 6, tabY, tabW, tabH, "ИИ-СУДЬЯ И ПРОКСИ", activeTab == TAB_JUDGE, mx, my);

		if (activeTab == TAB_MIC) {
			renderMicTab(g, px, py, mx, my);
		} else {
			renderJudgeTab(g, px, py, mx, my);
		}
	}

	private void drawTab(GuiGraphics g, int x, int y, int w, int h, String label, boolean active, int mx, int my) {
		boolean hov = !active && mx >= x && mx <= x + w && my >= y && my <= y + h;
		int border = active ? 0xFFFFD65A : (hov ? 0xFF6EE6FF : 0xFF34384E);
		int bg = active ? 0xFF101018 : (hov ? 0xFF1F1C30 : 0xFF141220);
		g.fill(x - 1, y - 1, x + w + 1, y + h, border);
		g.fill(x, y, x + w, y + h + (active ? 1 : 0), bg);
		if (active) g.fill(x, y, x + w, y + 2, 0xFFFFD65A);
		drawCenteredScaled(g, sans(label), x + w / 2f, y + 7f, 0.84f,
				active ? 0xFFFFD65A : (hov ? 0xFF6EE6FF : 0xFF8C92B0));
	}

	// ==================== ВКЛАДКА 1: МИКРОФОН (VOSK) ====================

	private void renderMicTab(GuiGraphics g, int px, int py, int mx, int my) {
		int listX = px + PAD;
		int listW = CONTENT_W;

		String voskStat = Room6Vosk.isReady() ? "Русский Vosk: ГОТОВ"
				: (Room6Vosk.isLoading() ? "Русский Vosk: загружается..." : "Русский Vosk: ошибка (" + Room6Vosk.error() + ")");
		drawCenteredScaled(g, mono(voskStat), px + PW / 2f, py + 54f, 0.74f,
				Room6Vosk.isReady() ? 0xFF4ADE80 : 0xFFFACC15);

		int listTop = py + 67;
		int vis = visibleRows();
		for (int i = 0; i < vis; i++) {
			int idx = scroll + i;
			if (idx >= mics.size()) break;
			String dev = mics.get(idx);
			int ry = listTop + i * (ROW_H + 3);
			boolean sel = dev.equals(pickedMic);
			boolean hov = mx >= listX && mx <= listX + listW && my >= ry && my <= ry + ROW_H;

			int border = sel ? 0xFFFFD65A : (hov ? 0xFF6EE6FF : 0xFF34384E);
			int bg = sel ? 0xFF2B223C : (hov ? 0xFF1F2233 : 0xFF161824);
			g.fill(listX - 1, ry - 1, listX + listW + 1, ry + ROW_H + 1, border);
			g.fill(listX, ry, listX + listW, ry + ROW_H, bg);

			String lbl = dev.isEmpty() ? "Системный по умолчанию" : dev;
			if (sel) lbl = "✓ " + lbl;
			drawFitLeft(g, sans(lbl), listX + 7, ry + 7, listW - 14, 0.85f, sel ? 0xFFFFD65A : 0xFFE5E7F5);
		}

		if (mics.size() > MAX_ROWS) {
			int sbX = px + PW - 8;
			int sbH = vis * (ROW_H + 3) - 3;
			g.fill(sbX, listTop, sbX + 3, listTop + sbH, 0xFF26293B);
			int thumbH = Math.max(14, sbH * MAX_ROWS / mics.size());
			int thumbY = listTop + (sbH - thumbH) * scroll / Math.max(1, maxScroll());
			g.fill(sbX, thumbY, sbX + 3, thumbY + thumbH, 0xFFA855F7);
		}

		int meterY = listTop + vis * (ROW_H + 3) + 8;
		shownLevel += (liveLevel - shownLevel) * 0.28f;
		if (shownLevel < 0.002f) shownLevel = 0f;

		g.fill(listX - 1, meterY - 1, listX + listW + 1, meterY + 15, 0xFF3C4058);
		g.fill(listX, meterY, listX + listW, meterY + 14, 0xFF141622);
		if (micDead) {
			drawCenteredScaled(g, mono("НЕ ОТКРЫЛСЯ: " + deadReason), px + PW / 2f, meterY + 3.5f, 0.72f, 0xFFFF4A4A);
		} else {
			int fillW = Math.round(listW * Mth.clamp(shownLevel, 0f, 1f));
			int barCol = shownLevel > 0.75f ? 0xFFFF4A4A : (shownLevel > 0.16f ? 0xFF4ADE80 : 0xFF6EE6FF);
			if (fillW > 0) g.fill(listX, meterY, listX + fillW, meterY + 14, barCol);
			String hint = shownLevel > 0.04f ? "СИГНАЛ ИДЁТ!" : "Скажи что-нибудь в микрофон...";
			drawCenteredScaled(g, mono(hint), px + PW / 2f, meterY + 3.5f, 0.75f, 0xFFFFFFFF);
		}

		int trY = meterY + 21;
		g.fill(listX - 1, trY - 1, listX + listW + 1, trY + 21, 0xFF34384E);
		g.fill(listX, trY, listX + listW, trY + 20, 0xFF121420);
		String heard = liveTranscript.isEmpty()
				? "Тест Vosk: скажи пару слов (например «привет Вадим»)"
				: "Vosk слышит: «" + liveTranscript + "»";
		drawFitLeft(g, sans(heard), listX + 7, trY + 6, listW - 14, 0.82f,
				liveTranscript.isEmpty() ? 0xFF8C92B0 : 0xFF6EE6FF);

		int btnW = 148, btnH = 22;
		int btnX = px + (PW - btnW) / 2;
		int btnY = trY + 27;
		drawActionBtn(g, btnX, btnY, btnW, btnH, "ГОТОВО [ESC / K]", 0xFFA855F7, 0xFF231936, 0xFF3B2854, 0xFFFFFFFF, mx, my);
	}

	// ==================== ВКЛАДКА 2: ИИ-СУДЬЯ И ПРОКСИ ====================

	private void renderJudgeTab(GuiGraphics g, int px, int py, int mx, int my) {
		int x = px + PAD;
		int w = CONTENT_W;
		int y = py + 55;

		// 1. Инфо-плашка про одного игрока в пати
		g.fill(x - 1, y - 1, x + w + 1, y + 20, 0xFF3C315A);
		g.fill(x, y, x + w, y + 19, 0xFF171326);
		g.fill(x, y, x + 3, y + 19, 0xFF6EE6FF);
		drawFitLeft(g, sans("Достаточно настроить ОДНОМУ игроку в пати — друзьям VPN и ключ не нужны."),
				x + 8, y + 6, w - 14, 0.77f, 0xFFD6DAEE);

		// 2. Поле API-КЛЮЧ
		y += 26;
		drawFitLeft(g, sans("API-КЛЮЧ (Gemini или Groq)"), x, y, 200, 0.80f, 0xFFE5E7F5);
		String prov = Room6Judge.providerForKey(keyText, Room6Judge.customUrl());
		String pLabel = prov.equals("offline") ? "Не задан (офлайн Vosk)" : ("Определён: " + prov.toUpperCase(Locale.ROOT));
		drawRightScaled(g, mono(pLabel), x + w, y + 1, 0.70f, prov.equals("offline") ? 0xFF8C92B0 : 0xFF6EE6FF);

		y += 12;
		int eyeW = 20, pasteW = 54, clrW = 18, gap = 4;
		int keyFieldW = w - eyeW - pasteW - clrW - gap * 3;
		drawTextField(g, x, y, keyFieldW, 19, keyText, "Вставь ключ AIza... или gsk_...",
				focusedField == FIELD_KEY, !showKey, true);
		int eyeX = x + keyFieldW + gap;
		drawSmallBtn(g, eyeX, y, eyeW, 19, showKey ? "◉" : "◎", false, mx, my);
		int pasteKeyX = eyeX + eyeW + gap;
		drawSmallBtn(g, pasteKeyX, y, pasteW, 19, "Вставить", false, mx, my);
		int clrKeyX = pasteKeyX + pasteW + gap;
		drawSmallBtn(g, clrKeyX, y, clrW, 19, "✕", true, mx, my);

		// 3. Секция ПРОКСИ (Выкл / HTTP / SOCKS5 + поле + Вставить)
		y += 26;
		drawFitLeft(g, sans("ПРОКСИ (если без VPN на весь комп)"), x, y, 215, 0.80f, 0xFFE5E7F5);
		String pxTag = switch (proxyMode) {
			case OFF -> "Напрямую (в РФ нужен VPN)";
			case HTTP -> "HTTP · Radmin не трогаем";
			case SOCKS5 -> "SOCKS5 · Radmin не трогаем";
		};
		drawRightScaled(g, mono(pxTag), x + w, y + 1, 0.70f, proxyMode == Room6Judge.ProxyType.OFF ? 0xFF8C92B0 : 0xFF6EE6FF);

		y += 12;
		int segW = (w - 8) / 3;
		int segW3 = w - segW * 2 - 8;
		drawSegBtn(g, x, y, segW, 17, "Выкл (VPN)", proxyMode == Room6Judge.ProxyType.OFF, mx, my);
		drawSegBtn(g, x + segW + 4, y, segW, 17, "HTTP прокси", proxyMode == Room6Judge.ProxyType.HTTP, mx, my);
		drawSegBtn(g, x + (segW + 4) * 2, y, segW3, 17, "SOCKS5 прокси", proxyMode == Room6Judge.ProxyType.SOCKS5, mx, my);

		y += 21;
		int proxyFieldW = w - pasteW - clrW - gap * 2;
		drawTextField(g, x, y, proxyFieldW, 19, proxyText, "ip:порт  или  логин:пароль@ip:порт",
				focusedField == FIELD_PROXY, false, proxyMode != Room6Judge.ProxyType.OFF);
		int pastePxX = x + proxyFieldW + gap;
		drawSmallBtn(g, pastePxX, y, pasteW, 19, "Вставить", false, mx, my);
		int clrPxX = pastePxX + pasteW + gap;
		drawSmallBtn(g, clrPxX, y, clrW, 19, "✕", true, mx, my);

		y += 22;
		drawFitLeft(g, mono("Форматы: ip:порт · логин:пароль@ip:порт · ip:порт:логин:пароль · 127.0.0.1:10808"),
				x, y, w, 0.68f, 0xFF7D83A2);

		// 4. Секция МОДЕЛЬ
		y += 13;
		drawFitLeft(g, sans("МОДЕЛЬ GEMINI"), x, y, 160, 0.80f, 0xFFE5E7F5);
		drawRightScaled(g, mono("Автоперебор при 404/429"), x + w, y + 1, 0.70f, 0xFF6EE6FF);

		y += 12;
		drawSegBtn(g, x, y, segW, 17, "Авто (Flash)", modelMode == MODEL_AUTO, mx, my);
		drawSegBtn(g, x + segW + 4, y, segW, 17, "Flash Lite (беспл.)", modelMode == MODEL_LITE, mx, my);
		drawSegBtn(g, x + (segW + 4) * 2, y, segW3, 17, "Своя модель", modelMode == MODEL_CUSTOM, mx, my);

		if (modelMode == MODEL_CUSTOM) {
			y += 21;
			drawTextField(g, x, y, w, 19, customModelText, "Например: gemini-2.5-flash-lite",
					focusedField == FIELD_MODEL, false, true);
		}

		// 5. Плашка результата проверки связи
		y += 24;
		int stBorder = switch (statusKind) {
			case 1 -> 0xFFFACC15;
			case 2 -> 0xFF4ADE80;
			case 3 -> 0xFFFF4A4A;
			default -> 0xFF34384E;
		};
		int stBg = switch (statusKind) {
			case 1 -> 0xFF232010;
			case 2 -> 0xFF10251A;
			case 3 -> 0xFF281216;
			default -> 0xFF121420;
		};
		int stCol = switch (statusKind) {
			case 1 -> 0xFFFACC15;
			case 2 -> 0xFF4ADE80;
			case 3 -> 0xFFFF8080;
			default -> 0xFF9AA0BE;
		};
		g.fill(x - 1, y - 1, x + w + 1, y + 25, stBorder);
		g.fill(x, y, x + w, y + 24, stBg);
		drawWrappedStatus(g, statusText, x + 7, y + 4, w - 14, stCol);

		// 6. Нижние кнопки: ПРОВЕРИТЬ СВЯЗЬ | СОХРАНИТЬ И ЗАКРЫТЬ
		y += 31;
		int actW = (w - 8) / 2;
		drawActionBtn(g, x, y, actW, 22, "ПРОВЕРИТЬ СВЯЗЬ", 0xFF6EE6FF, 0xFF142736, 0xFF1B384D, 0xFF6EE6FF, mx, my);
		drawActionBtn(g, x + actW + 8, y, w - actW - 8, 22, "СОХРАНИТЬ И ЗАКРЫТЬ", 0xFF4ADE80, 0xFF152E22, 0xFF1D4230, 0xFF4ADE80, mx, my);
	}

	private void drawTextField(GuiGraphics g, int x, int y, int w, int h, String value, String placeholder,
			boolean focused, boolean mask, boolean enabled) {
		int border = focused ? 0xFF6EE6FF : (enabled ? 0xFF34384E : 0xFF252838);
		int bg = focused ? 0xFF16192A : (enabled ? 0xFF121420 : 0xFF0E1019);
		g.fill(x - 1, y - 1, x + w + 1, y + h + 1, border);
		g.fill(x, y, x + w, y + h, bg);

		String shown;
		boolean isEmpty = value == null || value.isEmpty();
		if (isEmpty) {
			shown = placeholder;
		} else if (mask) {
			int len = value.length();
			if (len <= 6) shown = "•".repeat(len);
			else shown = "•".repeat(Math.min(22, len - 4)) + value.substring(len - 4);
		} else {
			shown = value;
		}

		float sc = 0.78f;
		int padX = 6;
		int availW = w - padX * 2;
		int textCol = isEmpty ? 0xFF5B607A : (enabled ? 0xFFE5E7F5 : 0xFF6E738E);

		g.enableScissor(x + 2, y + 1, x + w - 2, y + h - 1);
		Component comp = mono(shown);
		float totalW = font.width(comp) * sc;
		float scrollX = 0f;

		if (focused && !isEmpty && !mask) {
			int cur = Mth.clamp(cursorPos, 0, value.length());
			float curW = font.width(mono(value.substring(0, cur))) * sc;
			if (curW > availW - 4) scrollX = curW - (availW - 4);
		} else if (totalW > availW) {
			scrollX = totalW - availW;
		}

		if (focused && allSelected && !isEmpty) {
			int selW = Math.min(availW, Math.round(totalW));
			g.fill(x + padX, y + 3, x + padX + selW, y + h - 3, 0x6640B8FF);
		}

		g.pose().pushMatrix();
		g.pose().translate(x + padX - scrollX, y + 6f);
		g.pose().scale(sc, sc);
		g.drawString(font, comp, 0, 0, textCol, false);
		g.pose().popMatrix();

		// Мигающий курсор
		if (focused && ((System.currentTimeMillis() / 480L) % 2L == 0L)) {
			float caretOff;
			if (isEmpty) {
				caretOff = 0f;
			} else if (mask) {
				caretOff = totalW;
			} else {
				int cur = Mth.clamp(cursorPos, 0, value.length());
				caretOff = font.width(mono(value.substring(0, cur))) * sc;
			}
			int cx = Math.round(x + padX + caretOff - scrollX);
			g.fill(cx, y + 3, cx + 1, y + h - 3, 0xFF6EE6FF);
		}
		g.disableScissor();
	}

	private void drawSmallBtn(GuiGraphics g, int x, int y, int w, int h, String label, boolean danger, int mx, int my) {
		boolean hov = mx >= x && mx <= x + w && my >= y && my <= y + h;
		int border = hov ? (danger ? 0xFFFF4A4A : 0xFF6EE6FF) : 0xFF3C4058;
		int bg = hov ? (danger ? 0xFF381822 : 0xFF27213D) : 0xFF1F1B30;
		int col = hov ? (danger ? 0xFFFF7070 : 0xFF6EE6FF) : 0xFFE5E7F5;
		g.fill(x - 1, y - 1, x + w + 1, y + h + 1, border);
		g.fill(x, y, x + w, y + h, bg);
		drawCenteredScaled(g, sans(label), x + w / 2f, y + 6f, 0.78f, col);
	}

	private void drawSegBtn(GuiGraphics g, int x, int y, int w, int h, String label, boolean active, int mx, int my) {
		boolean hov = !active && mx >= x && mx <= x + w && my >= y && my <= y + h;
		int border = active ? 0xFFFFD65A : (hov ? 0xFF6EE6FF : 0xFF34384E);
		int bg = active ? 0xFF2B223C : (hov ? 0xFF1F2233 : 0xFF161824);
		int col = active ? 0xFFFFD65A : (hov ? 0xFFE5E7F5 : 0xFF8C92B0);
		g.fill(x - 1, y - 1, x + w + 1, y + h + 1, border);
		g.fill(x, y, x + w, y + h, bg);
		drawCenteredScaled(g, sans(label), x + w / 2f, y + 5f, 0.77f, col);
	}

	private void drawActionBtn(GuiGraphics g, int x, int y, int w, int h, String label,
			int borderNorm, int bgNorm, int bgHov, int txtCol, int mx, int my) {
		boolean hov = mx >= x && mx <= x + w && my >= y && my <= y + h;
		g.fill(x - 1, y - 1, x + w + 1, y + h + 1, hov ? 0xFFFFD65A : borderNorm);
		g.fill(x, y, x + w, y + h, hov ? bgHov : bgNorm);
		drawCenteredScaled(g, sans(label), x + w / 2f, y + 7f, 0.84f, hov ? 0xFFFFFFFF : txtCol);
	}

	private void drawWrappedStatus(GuiGraphics g, String text, int x, int y, int maxW, int col) {
		if (text == null || text.isEmpty()) return;
		float sc = 0.72f;
		Component full = mono(text);
		if (font.width(full) * sc <= maxW) {
			drawFitLeft(g, full, x, y + 4, maxW, sc, col);
			return;
		}
		// Аккуратно делим на 2 строки по пробелу
		int split = -1;
		for (int i = 0; i < text.length(); i++) {
			if (text.charAt(i) == ' ') {
				if (font.width(mono(text.substring(0, i))) * sc <= maxW) split = i;
				else break;
			}
		}
		if (split <= 0) {
			drawFitLeft(g, full, x, y + 4, maxW, sc, col);
			return;
		}
		String l1 = text.substring(0, split).trim();
		String l2 = text.substring(split + 1).trim();
		drawFitLeft(g, mono(l1), x, y, maxW, sc, col);
		drawFitLeft(g, mono(l2), x, y + 9, maxW, sc, col);
	}

	// ==================== МЫШЬ И КЛАВИАТУРА ====================

	private boolean hit(double mx, double my, int x, int y, int w, int h) {
		return mx >= x && mx <= x + w && my >= y && my <= y + h;
	}

	@Override
	public boolean mouseClicked(MouseButtonEvent e, boolean dbl) {
		if (e.button() == 0) {
			double mx = e.x(), my = e.y();
			int px = panelLeft(), py = panelTop();

			// Переключение вкладок
			int tabW = (CONTENT_W - 6) / 2;
			int tabY = py + 26;
			if (hit(mx, my, px + PAD, tabY, tabW, 21)) { switchTab(TAB_MIC); return true; }
			if (hit(mx, my, px + PAD + tabW + 6, tabY, tabW, 21)) { switchTab(TAB_JUDGE); return true; }

			if (activeTab == TAB_MIC) {
				return handleMicClick(mx, my, px, py);
			}
			return handleJudgeClick(mx, my, px, py);
		}
		return super.mouseClicked(e, dbl);
	}

	private boolean handleMicClick(double mx, double my, int px, int py) {
		int listTop = py + 67, vis = visibleRows();
		int listX = px + PAD, listW = CONTENT_W;
		for (int i = 0; i < vis; i++) {
			int idx = scroll + i;
			if (idx >= mics.size()) break;
			int ry = listTop + i * (ROW_H + 3);
			if (hit(mx, my, listX, ry, listW, ROW_H)) {
				pickMic(mics.get(idx));
				return true;
			}
		}
		int meterY = listTop + vis * (ROW_H + 3) + 8;
		int trY = meterY + 21;
		int btnW = 148, btnH = 22;
		int btnX = px + (PW - btnW) / 2;
		int btnY = trY + 27;
		if (hit(mx, my, btnX, btnY, btnW, btnH)) {
			onClose();
			return true;
		}
		return false;
	}

	private boolean handleJudgeClick(double mx, double my, int px, int py) {
		int x = px + PAD;
		int w = CONTENT_W;
		int y = py + 55 + 26 + 12; // строка поля API-ключа

		int eyeW = 20, pasteW = 54, clrW = 18, gap = 4;
		int keyFieldW = w - eyeW - pasteW - clrW - gap * 3;
		int eyeX = x + keyFieldW + gap;
		int pasteKeyX = eyeX + eyeW + gap;
		int clrKeyX = pasteKeyX + pasteW + gap;

		if (hit(mx, my, x, y, keyFieldW, 19)) { focusField(FIELD_KEY); return true; }
		if (hit(mx, my, eyeX, y, eyeW, 19)) { showKey = !showKey; clickSound(1.2f); return true; }
		if (hit(mx, my, pasteKeyX, y, pasteW, 19)) { pasteFromClipboard(FIELD_KEY); return true; }
		if (hit(mx, my, clrKeyX, y, clrW, 19)) {
			keyText = "";
			focusField(FIELD_KEY);
			resetIdleStatus();
			clickSound(0.95f);
			return true;
		}

		// Прокси сегменты
		y += 26 + 12;
		int segW = (w - 8) / 3;
		int segW3 = w - segW * 2 - 8;
		if (hit(mx, my, x, y, segW, 17)) {
			proxyMode = Room6Judge.ProxyType.OFF;
			if (focusedField == FIELD_PROXY) focusedField = FIELD_NONE;
			resetIdleStatus();
			clickSound(1.1f);
			return true;
		}
		if (hit(mx, my, x + segW + 4, y, segW, 17)) {
			proxyMode = Room6Judge.ProxyType.HTTP;
			focusField(FIELD_PROXY);
			resetIdleStatus();
			clickSound(1.15f);
			return true;
		}
		if (hit(mx, my, x + (segW + 4) * 2, y, segW3, 17)) {
			proxyMode = Room6Judge.ProxyType.SOCKS5;
			focusField(FIELD_PROXY);
			resetIdleStatus();
			clickSound(1.2f);
			return true;
		}

		// Прокси поле + кнопки
		y += 21;
		int proxyFieldW = w - pasteW - clrW - gap * 2;
		int pastePxX = x + proxyFieldW + gap;
		int clrPxX = pastePxX + pasteW + gap;
		if (hit(mx, my, x, y, proxyFieldW, 19)) {
			if (proxyMode == Room6Judge.ProxyType.OFF) proxyMode = Room6Judge.ProxyType.HTTP;
			focusField(FIELD_PROXY);
			return true;
		}
		if (hit(mx, my, pastePxX, y, pasteW, 19)) { pasteFromClipboard(FIELD_PROXY); return true; }
		if (hit(mx, my, clrPxX, y, clrW, 19)) {
			proxyText = "";
			resetIdleStatus();
			clickSound(0.95f);
			return true;
		}

		// Модель сегменты
		y += 22 + 13 + 12;
		if (hit(mx, my, x, y, segW, 17)) {
			modelMode = MODEL_AUTO;
			if (focusedField == FIELD_MODEL) focusedField = FIELD_NONE;
			clickSound(1.15f);
			return true;
		}
		if (hit(mx, my, x + segW + 4, y, segW, 17)) {
			modelMode = MODEL_LITE;
			if (focusedField == FIELD_MODEL) focusedField = FIELD_NONE;
			clickSound(1.15f);
			return true;
		}
		if (hit(mx, my, x + (segW + 4) * 2, y, segW3, 17)) {
			modelMode = MODEL_CUSTOM;
			focusField(FIELD_MODEL);
			clickSound(1.15f);
			return true;
		}

		if (modelMode == MODEL_CUSTOM) {
			y += 21;
			if (hit(mx, my, x, y, w, 19)) { focusField(FIELD_MODEL); return true; }
		}

		// Нижние кнопки
		y += 24 + 31;
		int actW = (w - 8) / 2;
		if (hit(mx, my, x, y, actW, 22)) { runConnectionTest(); return true; }
		if (hit(mx, my, x + actW + 8, y, w - actW - 8, 22)) { saveAndClose(); return true; }

		focusedField = FIELD_NONE;
		allSelected = false;
		return false;
	}

	private void focusField(int f) {
		focusedField = f;
		allSelected = false;
		cursorPos = getFieldText(f).length();
	}

	private String getFieldText(int f) {
		return switch (f) {
			case FIELD_KEY -> keyText;
			case FIELD_PROXY -> proxyText;
			case FIELD_MODEL -> customModelText;
			default -> "";
		};
	}

	private void setFieldText(int f, String v) {
		switch (f) {
			case FIELD_KEY -> { keyText = v; resetIdleStatus(); }
			case FIELD_PROXY -> { proxyText = v; resetIdleStatus(); }
			case FIELD_MODEL -> customModelText = v;
		}
	}

	private void pasteFromClipboard(int targetField) {
		if (minecraft == null) return;
		String clip = minecraft.keyboardHandler.getClipboard();
		if (clip == null) return;
		clip = clip.replace("\r", "").replace("\n", "").trim();
		if (clip.isEmpty()) return;

		if (targetField == FIELD_KEY) {
			keyText = clip;
			focusField(FIELD_KEY);
			resetIdleStatus();
		} else if (targetField == FIELD_PROXY) {
			Room6Judge.ProxyType det = Room6Judge.detectSchemeType(clip);
			if (det != null) proxyMode = det;
			else if (proxyMode == Room6Judge.ProxyType.OFF) proxyMode = Room6Judge.ProxyType.HTTP;
			proxyText = Room6Judge.stripScheme(clip);
			focusField(FIELD_PROXY);
			resetIdleStatus();
		} else if (targetField == FIELD_MODEL) {
			customModelText = clip;
			focusField(FIELD_MODEL);
		}
		clickSound(1.35f);
	}

	private void insertIntoFocused(String ins) {
		if (focusedField == FIELD_NONE || ins == null || ins.isEmpty()) return;
		String cur = getFieldText(focusedField);
		String next;
		int newPos;
		if (allSelected) {
			next = ins;
			newPos = ins.length();
			allSelected = false;
		} else {
			int pos = Mth.clamp(cursorPos, 0, cur.length());
			next = cur.substring(0, pos) + ins + cur.substring(pos);
			newPos = pos + ins.length();
		}
		if (next.length() > 220) {
			next = next.substring(0, 220);
			newPos = Math.min(newPos, next.length());
		}
		if (focusedField == FIELD_PROXY) {
			Room6Judge.ProxyType det = Room6Judge.detectSchemeType(next);
			if (det != null) {
				proxyMode = det;
				next = Room6Judge.stripScheme(next);
				newPos = next.length();
			}
		}
		setFieldText(focusedField, next);
		cursorPos = newPos;
	}

	@Override
	public boolean mouseScrolled(double mx, double my, double sx, double sy) {
		if (activeTab == TAB_MIC && mics.size() > MAX_ROWS) {
			scroll = Mth.clamp(scroll - (sy > 0 ? 1 : -1), 0, maxScroll());
			return true;
		}
		return super.mouseScrolled(mx, my, sx, sy);
	}

	@Override
	public boolean keyPressed(KeyEvent e) {
		int key = e.key();
		if (key == GLFW.GLFW_KEY_ESCAPE) {
			onClose();
			return true;
		}
		if (activeTab == TAB_MIC) {
			if (key == GLFW.GLFW_KEY_K || key == GLFW.GLFW_KEY_ENTER) {
				onClose();
				return true;
			}
			return super.keyPressed(e);
		}

		// Вкладка ИИ-судья и прокси
		if (focusedField == FIELD_NONE) {
			if (key == GLFW.GLFW_KEY_K) { onClose(); return true; }
			if (key == GLFW.GLFW_KEY_ENTER) { saveAndClose(); return true; }
			return super.keyPressed(e);
		}

		boolean ctrl = (e.modifiers() & (GLFW.GLFW_MOD_CONTROL | GLFW.GLFW_MOD_SUPER)) != 0;
		if (ctrl && key == GLFW.GLFW_KEY_A) {
			allSelected = !getFieldText(focusedField).isEmpty();
			return true;
		}
		if (ctrl && key == GLFW.GLFW_KEY_V) {
			if (allSelected) {
				pasteFromClipboard(focusedField);
			} else if (minecraft != null) {
				String clip = minecraft.keyboardHandler.getClipboard();
				if (clip != null) insertIntoFocused(clip.replace("\r", "").replace("\n", "").trim());
			}
			return true;
		}
		if (ctrl && key == GLFW.GLFW_KEY_C) {
			if (minecraft != null && (focusedField != FIELD_KEY || showKey)) {
				minecraft.keyboardHandler.setClipboard(getFieldText(focusedField));
			}
			return true;
		}
		if (key == GLFW.GLFW_KEY_BACKSPACE) {
			String cur = getFieldText(focusedField);
			if (allSelected) {
				setFieldText(focusedField, "");
				cursorPos = 0;
				allSelected = false;
			} else if (cursorPos > 0 && !cur.isEmpty()) {
				int pos = Mth.clamp(cursorPos, 0, cur.length());
				setFieldText(focusedField, cur.substring(0, pos - 1) + cur.substring(pos));
				cursorPos = pos - 1;
			}
			return true;
		}
		if (key == GLFW.GLFW_KEY_DELETE) {
			String cur = getFieldText(focusedField);
			if (allSelected) {
				setFieldText(focusedField, "");
				cursorPos = 0;
				allSelected = false;
			} else if (cursorPos < cur.length()) {
				setFieldText(focusedField, cur.substring(0, cursorPos) + cur.substring(cursorPos + 1));
			}
			return true;
		}
		if (key == GLFW.GLFW_KEY_LEFT) {
			allSelected = false;
			cursorPos = Math.max(0, cursorPos - 1);
			return true;
		}
		if (key == GLFW.GLFW_KEY_RIGHT) {
			allSelected = false;
			cursorPos = Math.min(getFieldText(focusedField).length(), cursorPos + 1);
			return true;
		}
		if (key == GLFW.GLFW_KEY_HOME) { allSelected = false; cursorPos = 0; return true; }
		if (key == GLFW.GLFW_KEY_END) { allSelected = false; cursorPos = getFieldText(focusedField).length(); return true; }
		if (key == GLFW.GLFW_KEY_TAB) {
			if (focusedField == FIELD_KEY) {
				if (proxyMode != Room6Judge.ProxyType.OFF) focusField(FIELD_PROXY);
				else if (modelMode == MODEL_CUSTOM) focusField(FIELD_MODEL);
				else focusedField = FIELD_NONE;
			} else if (focusedField == FIELD_PROXY) {
				if (modelMode == MODEL_CUSTOM) focusField(FIELD_MODEL);
				else focusField(FIELD_KEY);
			} else {
				focusField(FIELD_KEY);
			}
			return true;
		}
		if (key == GLFW.GLFW_KEY_ENTER || key == GLFW.GLFW_KEY_KP_ENTER) {
			focusedField = FIELD_NONE;
			allSelected = false;
			return true;
		}
		return true; // поглощаем клавиши пока печатаем, чтобы не сработали бинды игры
	}

	@Override
	public boolean charTyped(CharacterEvent e) {
		if (activeTab == TAB_JUDGE && focusedField != FIELD_NONE) {
			int cp = e.codepoint();
			if (cp >= 32 && cp != 127) {
				insertIntoFocused(e.codepointAsString());
				return true;
			}
		}
		return super.charTyped(e);
	}

	// ==================== УТИЛИТЫ РЕНДЕРА ====================

	private void clickSound(float pitch) {
		if (minecraft != null) {
			minecraft.getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.UI_BUTTON_CLICK.value(), pitch, 0.45f));
		}
	}

	private Component mono(String s) { return Component.literal(s).withStyle(st -> st.withFont(MONO)); }
	private Component sans(String s) { return Component.literal(s).withStyle(st -> st.withFont(SANS)); }

	private void drawCenteredScaled(GuiGraphics g, Component c, float cx, float y, float sc, int col) {
		float w = font.width(c) * sc;
		g.pose().pushMatrix();
		g.pose().translate(cx - w / 2f, y);
		g.pose().scale(sc, sc);
		g.drawString(font, c, 0, 0, col, true);
		g.pose().popMatrix();
	}

	private void drawRightScaled(GuiGraphics g, Component c, float rx, float y, float sc, int col) {
		float w = font.width(c) * sc;
		g.pose().pushMatrix();
		g.pose().translate(rx - w, y);
		g.pose().scale(sc, sc);
		g.drawString(font, c, 0, 0, col, true);
		g.pose().popMatrix();
	}

	private void drawFitLeft(GuiGraphics g, Component c, float x, float y, int maxW, float maxSc, int col) {
		float rw = Math.max(1f, font.width(c));
		float sc = Math.min(maxSc, maxW / rw);
		g.pose().pushMatrix();
		g.pose().translate(x, y);
		g.pose().scale(sc, sc);
		g.drawString(font, c, 0, 0, col, true);
		g.pose().popMatrix();
	}
}
