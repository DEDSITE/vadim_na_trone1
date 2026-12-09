package ru.vadim.client.screen;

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
import ru.vadim.client.room.Room6Judge;

/**
 * Служебный терминал в Хабе (бар «Трон») — максимально простое окно БЕЗ спойлеров о финале:
 * - Поле 1: Ключ доступа (скрыт точками, кнопка «Вставить» в 1 клик)
 * - Поле 2: Прокси (необязательно, если есть VPN; HTTP или SOCKS5 определяется автоматически)
 * - 2 кнопки: «ПРОВЕРИТЬ» и «ГОТОВО»
 */
public final class HubTerminalScreen extends Screen {
	private static final int FIELD_NONE = 0;
	private static final int FIELD_KEY = 1;
	private static final int FIELD_PROXY = 2;

	private static final FontDescription MONO = new FontDescription.Resource(VadimNaTrone.id("pt_mono"));
	private static final FontDescription SANS = new FontDescription.Resource(VadimNaTrone.id("pt_sans"));

	private static final int PW = 312;
	private static final int PH = 216;
	private static final int PAD = 14;
	private static final int CW = PW - PAD * 2; // 284

	private final boolean partyConnected;
	private String keyText;
	private String proxyText;

	private int focused = FIELD_NONE;
	private int cursorPos = 0;
	private boolean allSelected = false;

	private volatile int statusKind = 0; // 0=idle, 1=wait, 2=ok, 3=err
	private volatile String statusText = "";
	private volatile boolean verifiedOk = false;
	private volatile int testGen = 0;

	public HubTerminalScreen(boolean partyConnected) {
		super(Component.literal("Служебный терминал"));
		this.partyConnected = partyConnected;
		this.keyText = Room6Judge.apiKey();
		this.proxyText = (Room6Judge.proxyType() == Room6Judge.ProxyType.OFF) ? "" : Room6Judge.proxySpec();
		this.verifiedOk = Room6Judge.isReady();
		resetIdleStatus();
	}

	private void resetIdleStatus() {
		if (!keyText.trim().isEmpty()) {
			statusKind = 0;
			statusText = "Указан свой ключ. Нажми «ПРОВЕРИТЬ» или «ГОТОВО».";
		} else if (Room6Judge.usingBuiltinRelay()) {
			statusKind = 2;
			statusText = "[OK] Встроенный сигнал уже активен — вводить ничего не нужно!";
		} else if (partyConnected) {
			statusKind = 2;
			statusText = "[OK] Сигнал уже подключён другим игроком — вводить ничего не нужно.";
		} else {
			statusKind = 0;
			statusText = "Оставь пустым (встроенный сигнал) или вставь свой ключ.";
		}
	}

	private int panelLeft() { return (width - PW) / 2; }
	private int panelTop() { return Math.max(10, (height - PH) / 2); }

	private boolean isSignalConnected() {
		return verifiedOk || (keyText.trim().isEmpty() && (partyConnected || Room6Judge.isReady()));
	}

	private void runCheck() {
		clickSound(1.25f);
		final int gen = ++testGen;
		statusKind = 1;
		statusText = "Проверяю сигнал...";

		Room6Judge.testHubTerminalAsync(keyText, proxyText, res -> {
			if (minecraft != null) {
				minecraft.execute(() -> {
					if (testGen != gen) return;
					verifiedOk = res.ok();
					statusKind = res.ok() ? 2 : 3;
					statusText = (res.ok() ? "[OK] " : "[!] ") + res.message();
					clickSound(res.ok() ? 1.5f : 0.7f);
				});
			}
		});
	}

	private void saveAndClose() {
		String px = proxyText.trim();
		if (!px.isEmpty()) {
			try {
				Room6Judge.parseProxy(Room6Judge.ProxyType.AUTO, px);
			} catch (IllegalArgumentException e) {
				statusKind = 3;
				statusText = "[!] Неверный формат прокси (ip:порт или логин:пароль@ip:порт)";
				clickSound(0.7f);
				return;
			}
		}
		Room6Judge.saveHubTerminal(keyText, px);
		clickSound(1.45f);
		onClose();
	}

	@Override
	public void onClose() {
		testGen++;
		super.onClose();
	}

	@Override
	public boolean isPauseScreen() { return false; }

	@Override
	public void renderBackground(GuiGraphics g, int mx, int my, float pt) {}

	@Override
	public void render(GuiGraphics g, int mx, int my, float pt) {
		g.fill(0, 0, width, height, 0xAA080605);
		int px = panelLeft(), py = panelTop();

		// Тёплая латунная рамка в стиле бара «Трон»
		g.fill(px - 2, py - 2, px + PW + 2, py + PH + 2, 0xFFD4A44C);
		g.fill(px - 1, py - 1, px + PW + 1, py + PH + 1, 0xFF2B2015);
		g.fill(px, py, px + PW, py + PH, 0xF7120E0C);

		// Шапка
		g.fill(px, py, px + PW, py + 28, 0xFF1D1510);
		g.fill(px, py + 28, px + PW, py + 29, 0xFF3D3024);
		drawFitLeft(g, sans("СЛУЖЕБНЫЙ ТЕРМИНАЛ"), px + PAD, py + 9, 175, 0.94f, 0xFFD4A44C);

		boolean ok = isSignalConnected();
		String badge = ok ? "ПОДКЛЮЧЕНО" : "ОЖИДАНИЕ";
		int bw = Math.round(font.width(mono(badge)) * 0.72f) + 12;
		int bx = px + PW - PAD - bw;
		int by = py + 7;
		g.fill(bx - 1, by - 1, bx + bw + 1, by + 15, ok ? 0xFF4ADE80 : 0xFFFACC15);
		g.fill(bx, by, bx + bw, by + 14, ok ? 0xFF12281B : 0xFF241E0F);
		drawCenteredScaled(g, mono(badge), bx + bw / 2f, by + 4f, 0.72f, ok ? 0xFF4ADE80 : 0xFFFACC15);

		int x = px + PAD;
		int y = py + 36;

		// 1 строка пояснения (0 спойлеров)
		g.fill(x - 1, y - 1, x + CW + 1, y + 20, 0xFF33271C);
		g.fill(x, y, x + CW, y + 19, 0xFF17120E);
		g.fill(x, y, x + 3, y + 19, 0xFFD4A44C);
		String desc = keyText.trim().isEmpty()
				? "Встроенный сигнал работает сам (без VPN). Поля нужны только для запаски."
				: "Достаточно заполнить одному игроку. Остальным трогать не нужно.";
		drawFitLeft(g, sans(desc), x + 8, y + 6, CW - 12, 0.76f, 0xFFD8CCB8);

		// Поле 1: КЛЮЧ ДОСТУПА
		y += 27;
		drawFitLeft(g, sans("1. КЛЮЧ ДОСТУПА"), x, y, 160, 0.82f, 0xFFEFE5D5);
		drawRightScaled(g, mono("(необязательно)"), x + CW, y + 1, 0.70f, 0xFF9A8C7A);

		y += 12;
		int pasteW = 54, clrW = 18, gap = 4;
		int fieldW = CW - pasteW - clrW - gap * 2;
		drawTextField(g, x, y, fieldW, 20, keyText, "Оставь пустым (работает сам)...", focused == FIELD_KEY, true);
		drawSmallBtn(g, x + fieldW + gap, y, pasteW, 20, "Вставить", false, mx, my);
		drawSmallBtn(g, x + fieldW + gap + pasteW + gap, y, clrW, 20, "X", true, mx, my);

		// Поле 2: ПРОКСИ (необязательно)
		y += 28;
		drawFitLeft(g, sans("2. ПРОКСИ"), x, y, 110, 0.82f, 0xFFEFE5D5);
		drawRightScaled(g, mono("(необязательно, если есть VPN)"), x + CW, y + 1, 0.70f, 0xFF9A8C7A);

		y += 12;
		drawTextField(g, x, y, fieldW, 20, proxyText, "Оставь пустым или вставь прокси...", focused == FIELD_PROXY, false);
		drawSmallBtn(g, x + fieldW + gap, y, pasteW, 20, "Вставить", false, mx, my);
		drawSmallBtn(g, x + fieldW + gap + pasteW + gap, y, clrW, 20, "X", true, mx, my);

		y += 23;
		drawFitLeft(g, mono("HTTP или SOCKS5 мод определит сам — просто вставь строку."), x, y, CW, 0.68f, 0xFF8E806E);

		// Статус
		y += 14;
		int stBorder = switch (statusKind) {
			case 1 -> 0xFFFACC15;
			case 2 -> 0xFF4ADE80;
			case 3 -> 0xFFFF5C5C;
			default -> 0xFF3D3024;
		};
		int stBg = switch (statusKind) {
			case 1 -> 0xFF241E0F;
			case 2 -> 0xFF102418;
			case 3 -> 0xFF281212;
			default -> 0xFF120E0C;
		};
		int stCol = switch (statusKind) {
			case 1 -> 0xFFFACC15;
			case 2 -> 0xFF4ADE80;
			case 3 -> 0xFFFF8C8C;
			default -> 0xFFA69885;
		};
		g.fill(x - 1, y - 1, x + CW + 1, y + 25, stBorder);
		g.fill(x, y, x + CW, y + 24, stBg);
		drawWrappedStatus(g, statusText, x + 7, y + 4, CW - 14, stCol);

		// 2 кнопки: ПРОВЕРИТЬ | ГОТОВО
		y += 31;
		int bw2 = (CW - 8) / 2;
		drawMainBtn(g, x, y, bw2, 22, "ПРОВЕРИТЬ", 0xFFD4A44C, 0xFF261D14, 0xFF382A1C, 0xFFD4A44C, mx, my);
		drawMainBtn(g, x + bw2 + 8, y, CW - bw2 - 8, 22, "ГОТОВО", 0xFF4ADE80, 0xFF142A1E, 0xFF1D3F2C, 0xFF4ADE80, mx, my);
	}

	private void drawTextField(GuiGraphics g, int x, int y, int w, int h, String value, String placeholder,
			boolean isFocused, boolean mask) {
		g.fill(x - 1, y - 1, x + w + 1, y + h + 1, isFocused ? 0xFFD4A44C : 0xFF3D3024);
		g.fill(x, y, x + w, y + h, isFocused ? 0xFF1A1410 : 0xFF120E0C);

		boolean empty = value == null || value.isEmpty();
		String shown;
		if (empty) {
			shown = placeholder;
		} else if (mask) {
			int len = value.length();
			shown = (len <= 6) ? "•".repeat(len) : ("•".repeat(Math.min(18, len - 4)) + value.substring(len - 4));
		} else {
			shown = value;
		}

		float sc = 0.78f;
		int padX = 6;
		int availW = w - padX * 2;
		int col = empty ? 0xFF5F5448 : 0xFFEFE5D5;

		g.enableScissor(x + 2, y + 1, x + w - 2, y + h - 1);
		Component comp = mono(shown);
		float totalW = font.width(comp) * sc;
		float scrollX = 0f;
		if (isFocused && !empty && !mask) {
			int cur = Mth.clamp(cursorPos, 0, value.length());
			float curW = font.width(mono(value.substring(0, cur))) * sc;
			if (curW > availW - 4) scrollX = curW - (availW - 4);
		} else if (totalW > availW) {
			scrollX = totalW - availW;
		}

		if (isFocused && allSelected && !empty) {
			g.fill(x + padX, y + 3, x + padX + Math.min(availW, Math.round(totalW)), y + h - 3, 0x66D4A44C);
		}

		g.pose().pushMatrix();
		g.pose().translate(x + padX - scrollX, y + 6.5f);
		g.pose().scale(sc, sc);
		g.drawString(font, comp, 0, 0, col, false);
		g.pose().popMatrix();

		if (isFocused && ((System.currentTimeMillis() / 480L) % 2L == 0L)) {
			float caretOff = empty ? 0f : (mask ? totalW
					: font.width(mono(value.substring(0, Mth.clamp(cursorPos, 0, value.length())))) * sc);
			int cx = Math.round(x + padX + caretOff - scrollX);
			g.fill(cx, y + 4, cx + 1, y + h - 4, 0xFFD4A44C);
		}
		g.disableScissor();
	}

	private void drawSmallBtn(GuiGraphics g, int x, int y, int w, int h, String label, boolean danger, int mx, int my) {
		boolean hov = hit(mx, my, x, y, w, h);
		int border = hov ? (danger ? 0xFFFF5C5C : 0xFFD4A44C) : 0xFF4E3F2F;
		int bg = hov ? (danger ? 0xFF381919 : 0xFF34281D) : 0xFF241C15;
		int col = hov ? (danger ? 0xFFFF7A7A : 0xFFFFE29A) : 0xFFEFE5D5;
		g.fill(x - 1, y - 1, x + w + 1, y + h + 1, border);
		g.fill(x, y, x + w, y + h, bg);
		drawCenteredScaled(g, sans(label), x + w / 2f, y + 6.5f, 0.78f, col);
	}

	private void drawMainBtn(GuiGraphics g, int x, int y, int w, int h, String label,
			int borderNorm, int bgNorm, int bgHov, int colNorm, int mx, int my) {
		boolean hov = hit(mx, my, x, y, w, h);
		g.fill(x - 1, y - 1, x + w + 1, y + h + 1, hov ? 0xFFFFFFFF : borderNorm);
		g.fill(x, y, x + w, y + h, hov ? bgHov : bgNorm);
		drawCenteredScaled(g, sans(label), x + w / 2f, y + 7f, 0.86f, hov ? 0xFFFFFFFF : colNorm);
	}

	private void drawWrappedStatus(GuiGraphics g, String text, int x, int y, int maxW, int col) {
		if (text == null || text.isEmpty()) return;
		float sc = 0.73f;
		Component full = mono(text);
		if (font.width(full) * sc <= maxW) {
			drawFitLeft(g, full, x, y + 4, maxW, sc, col);
			return;
		}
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
		drawFitLeft(g, mono(text.substring(0, split).trim()), x, y, maxW, sc, col);
		drawFitLeft(g, mono(text.substring(split + 1).trim()), x, y + 9, maxW, sc, col);
	}

	private boolean hit(double mx, double my, int x, int y, int w, int h) {
		return mx >= x && mx <= x + w && my >= y && my <= y + h;
	}

	@Override
	public boolean mouseClicked(MouseButtonEvent e, boolean dbl) {
		if (e.button() == 0) {
			double mx = e.x(), my = e.y();
			int px = panelLeft(), py = panelTop();
			int x = px + PAD;
			int pasteW = 54, clrW = 18, gap = 4;
			int fieldW = CW - pasteW - clrW - gap * 2;

			// Поле 1: Ключ
			int y1 = py + 36 + 27 + 12;
			if (hit(mx, my, x, y1, fieldW, 20)) { focus(FIELD_KEY); return true; }
			if (hit(mx, my, x + fieldW + gap, y1, pasteW, 20)) { pasteClipboard(FIELD_KEY); return true; }
			if (hit(mx, my, x + fieldW + gap + pasteW + gap, y1, clrW, 20)) {
				keyText = "";
				verifiedOk = false;
				focus(FIELD_KEY);
				resetIdleStatus();
				clickSound(0.95f);
				return true;
			}

			// Поле 2: Прокси
			int y2 = y1 + 28 + 12;
			if (hit(mx, my, x, y2, fieldW, 20)) { focus(FIELD_PROXY); return true; }
			if (hit(mx, my, x + fieldW + gap, y2, pasteW, 20)) { pasteClipboard(FIELD_PROXY); return true; }
			if (hit(mx, my, x + fieldW + gap + pasteW + gap, y2, clrW, 20)) {
				proxyText = "";
				resetIdleStatus();
				clickSound(0.95f);
				return true;
			}

			// Кнопки: ПРОВЕРИТЬ | ГОТОВО
			int yBtn = y2 + 23 + 14 + 31;
			int bw2 = (CW - 8) / 2;
			if (hit(mx, my, x, yBtn, bw2, 22)) { runCheck(); return true; }
			if (hit(mx, my, x + bw2 + 8, yBtn, CW - bw2 - 8, 22)) { saveAndClose(); return true; }

			focused = FIELD_NONE;
			allSelected = false;
		}
		return super.mouseClicked(e, dbl);
	}

	private void focus(int f) {
		focused = f;
		allSelected = false;
		cursorPos = getField(f).length();
	}

	private String getField(int f) {
		return f == FIELD_KEY ? keyText : (f == FIELD_PROXY ? proxyText : "");
	}

	private void setField(int f, String v) {
		if (f == FIELD_KEY) { keyText = v; verifiedOk = false; resetIdleStatus(); }
		else if (f == FIELD_PROXY) { proxyText = v; resetIdleStatus(); }
	}

	private void pasteClipboard(int f) {
		if (minecraft == null) return;
		String clip = minecraft.keyboardHandler.getClipboard();
		if (clip == null) return;
		clip = clip.replace("\r", "").replace("\n", "").trim();
		if (clip.isEmpty()) return;
		setField(f, clip);
		focus(f);
		clickSound(1.35f);
	}

	private void insertText(String ins) {
		if (focused == FIELD_NONE || ins == null || ins.isEmpty()) return;
		String cur = getField(focused);
		String next;
		int pos;
		if (allSelected) {
			next = ins;
			pos = ins.length();
			allSelected = false;
		} else {
			int c = Mth.clamp(cursorPos, 0, cur.length());
			next = cur.substring(0, c) + ins + cur.substring(c);
			pos = c + ins.length();
		}
		if (next.length() > 220) {
			next = next.substring(0, 220);
			pos = Math.min(pos, next.length());
		}
		setField(focused, next);
		cursorPos = pos;
	}

	@Override
	public boolean keyPressed(KeyEvent e) {
		int key = e.key();
		if (key == GLFW.GLFW_KEY_ESCAPE) { onClose(); return true; }
		if (focused == FIELD_NONE) {
			if (key == GLFW.GLFW_KEY_ENTER || key == GLFW.GLFW_KEY_KP_ENTER) { saveAndClose(); return true; }
			return super.keyPressed(e);
		}
		boolean ctrl = (e.modifiers() & (GLFW.GLFW_MOD_CONTROL | GLFW.GLFW_MOD_SUPER)) != 0;
		if (ctrl && key == GLFW.GLFW_KEY_A) { allSelected = !getField(focused).isEmpty(); return true; }
		if (ctrl && key == GLFW.GLFW_KEY_V) {
			if (allSelected) pasteClipboard(focused);
			else if (minecraft != null) {
				String clip = minecraft.keyboardHandler.getClipboard();
				if (clip != null) insertText(clip.replace("\r", "").replace("\n", "").trim());
			}
			return true;
		}
		if (key == GLFW.GLFW_KEY_BACKSPACE) {
			String cur = getField(focused);
			if (allSelected) { setField(focused, ""); cursorPos = 0; allSelected = false; }
			else if (cursorPos > 0 && !cur.isEmpty()) {
				int c = Mth.clamp(cursorPos, 0, cur.length());
				setField(focused, cur.substring(0, c - 1) + cur.substring(c));
				cursorPos = c - 1;
			}
			return true;
		}
		if (key == GLFW.GLFW_KEY_DELETE) {
			String cur = getField(focused);
			if (allSelected) { setField(focused, ""); cursorPos = 0; allSelected = false; }
			else if (cursorPos < cur.length()) {
				setField(focused, cur.substring(0, cursorPos) + cur.substring(cursorPos + 1));
			}
			return true;
		}
		if (key == GLFW.GLFW_KEY_LEFT) { allSelected = false; cursorPos = Math.max(0, cursorPos - 1); return true; }
		if (key == GLFW.GLFW_KEY_RIGHT) { allSelected = false; cursorPos = Math.min(getField(focused).length(), cursorPos + 1); return true; }
		if (key == GLFW.GLFW_KEY_HOME) { allSelected = false; cursorPos = 0; return true; }
		if (key == GLFW.GLFW_KEY_END) { allSelected = false; cursorPos = getField(focused).length(); return true; }
		if (key == GLFW.GLFW_KEY_TAB) { focus(focused == FIELD_KEY ? FIELD_PROXY : FIELD_KEY); return true; }
		if (key == GLFW.GLFW_KEY_ENTER || key == GLFW.GLFW_KEY_KP_ENTER) { focused = FIELD_NONE; allSelected = false; return true; }
		return true;
	}

	@Override
	public boolean charTyped(CharacterEvent e) {
		if (focused != FIELD_NONE) {
			int cp = e.codepoint();
			if (cp >= 32 && cp != 127) {
				insertText(e.codepointAsString());
				return true;
			}
		}
		return super.charTyped(e);
	}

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
