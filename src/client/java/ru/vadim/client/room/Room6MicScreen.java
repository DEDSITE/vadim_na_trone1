package ru.vadim.client.room;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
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

/**
 * Экран выбора и живой проверки микрофона + Vosk (порт MicScreen из FreestyleBattle в стиле Клуба «ТРОН»!).
 * Открывается по клавише [K] в Комнате 6 или командой /vadim mic:
 * - Список всех доступных микрофонов ОС (macOS / Windows)
 * - Живая полоска громкости в реальном времени (сразу видно, работает ли микрофон!)
 * - Живой тест распознавания речи Vosk: говори что угодно — прямо тут видно, что слышит движок!
 */
public final class Room6MicScreen extends Screen {
	private static final FontDescription MONO = new FontDescription.Resource(VadimNaTrone.id("pt_mono"));
	private static final FontDescription SANS = new FontDescription.Resource(VadimNaTrone.id("pt_sans"));

	private static final int PW = 336;
	private static final int ROW_H = 22;
	private static final int MAX_ROWS = 6;

	private final List<String> mics = new ArrayList<>();
	private String picked;
	private int scroll = 0;
	private volatile int probeGen = 0;
	private volatile float liveLevel = 0f;
	private volatile boolean micDead = false;
	private volatile String deadReason = "";
	private volatile String liveTranscript = "";
	private float shownLevel = 0f;

	public Room6MicScreen() {
		super(Component.literal("Настройка и проверка микрофона"));
		this.picked = Room6Judge.micName();
	}

	@Override
	protected void init() {
		if (!Room6Vosk.isReady() && !Room6Vosk.isLoading()) {
			Room6Vosk.preloadAsync();
		}
		if (mics.isEmpty()) {
			mics.add(""); // системный по умолчанию
			mics.addAll(Room6Mic.devices());
			if (!mics.contains(picked)) picked = "";
			int idx = mics.indexOf(picked);
			scroll = Math.max(0, Math.min(maxScroll(), idx - MAX_ROWS + 1));
		}
		startProbe();
	}

	private int maxScroll() {
		return Math.max(0, mics.size() - MAX_ROWS);
	}

	private int visibleRows() {
		return Math.min(MAX_ROWS, Math.max(1, mics.size()));
	}

	private int panelHeight() {
		return 134 + visibleRows() * (ROW_H + 3);
	}

	private int panelLeft() { return (width - PW) / 2; }
	private int panelTop() { return Math.max(12, (height - panelHeight()) / 2); }

	private void pick(String dev) {
		picked = dev;
		Room6Judge.setMicName(dev);
		if (minecraft != null) {
			minecraft.getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.UI_BUTTON_CLICK.value(), 1.2f, 0.5f));
		}
		startProbe();
	}

	private void startProbe() {
		final int gen = ++probeGen;
		final String target = picked;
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

				byte[] raw = new byte[(srcRate / 20) * 2]; // 50 мс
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

	@Override
	public void onClose() {
		probeGen++;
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

		// Карточка в стиле ShowHud + Клуб «ТРОН»
		g.fill(px - 2, py - 2, px + PW + 2, py + ph + 2, 0xFFA855F7);
		g.fill(px - 1, py - 1, px + PW + 1, py + ph + 1, 0xFF28203A);
		g.fill(px, py, px + PW, py + ph, 0xF5101018);

		// Шапка
		g.fill(px, py, px + PW, py + 28, 0xFF1A1426);
		g.fill(px, py + 28, px + PW, py + 29, 0xFF3C4058);
		drawCenteredScaled(g, sans("МИКРОФОН И ПРОВЕРКА ГОЛОСА (VOSK)"), px + PW / 2f, py + 6, 1.0f, 0xFFFFD65A);
		String voskStat = Room6Vosk.isReady() ? "Русский Vosk: ГОТОВ"
				: (Room6Vosk.isLoading() ? "Русский Vosk: загружается..." : "Русский Vosk: ошибка (" + Room6Vosk.error() + ")");
		drawCenteredScaled(g, mono(voskStat), px + PW / 2f, py + 18, 0.72f, Room6Vosk.isReady() ? 0xFF4ADE80 : 0xFFFACC15);

		// Список устройств
		int listTop = py + 36;
		int vis = visibleRows();
		int listX = px + 12, listW = PW - 24;
		for (int i = 0; i < vis; i++) {
			int idx = scroll + i;
			if (idx >= mics.size()) break;
			String dev = mics.get(idx);
			int ry = listTop + i * (ROW_H + 3);
			boolean sel = dev.equals(picked);
			boolean hov = mx >= listX && mx <= listX + listW && my >= ry && my <= ry + ROW_H;

			int border = sel ? 0xFFFFD65A : (hov ? 0xFF6EE6FF : 0xFF34384E);
			int bg = sel ? 0xFF2B223C : (hov ? 0xFF1F2233 : 0xFF161824);
			g.fill(listX - 1, ry - 1, listX + listW + 1, ry + ROW_H + 1, border);
			g.fill(listX, ry, listX + listW, ry + ROW_H, bg);

			String lbl = dev.isEmpty() ? "Системный по умолчанию" : dev;
			if (sel) lbl = "✓ " + lbl;
			drawFitLeft(g, sans(lbl), listX + 7, ry + 7, listW - 14, 0.85f, sel ? 0xFFFFD65A : 0xFFE5E7F5);
		}

		// Полоска прокрутки (если микрофонов больше 6)
		if (mics.size() > MAX_ROWS) {
			int sbX = px + PW - 7;
			int sbH = vis * (ROW_H + 3) - 3;
			g.fill(sbX, listTop, sbX + 3, listTop + sbH, 0xFF26293B);
			int thumbH = Math.max(14, sbH * MAX_ROWS / mics.size());
			int thumbY = listTop + (sbH - thumbH) * scroll / Math.max(1, maxScroll());
			g.fill(sbX, thumbY, sbX + 3, thumbY + thumbH, 0xFFA855F7);
		}

		// Живой индикатор уровня микрофона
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

		// Живой вывод Vosk («скажи слово — проверь, что тебя понимают!»)
		int trY = meterY + 22;
		g.fill(listX - 1, trY - 1, listX + listW + 1, trY + 21, 0xFF34384E);
		g.fill(listX, trY, listX + listW, trY + 20, 0xFF121420);
		String heard = liveTranscript.isEmpty()
				? "Тест Vosk: скажи пару слов (например «привет Вадим»)"
				: "Vosk слышит: «" + liveTranscript + "»";
		drawFitLeft(g, sans(heard), listX + 7, trY + 6, listW - 14, 0.82f,
				liveTranscript.isEmpty() ? 0xFF8C92B0 : 0xFF6EE6FF);

		// Кнопка ГОТОВО
		int btnW = 132, btnH = 22;
		int btnX = px + (PW - btnW) / 2;
		int btnY = trY + 28;
		boolean btnHov = mx >= btnX && mx <= btnX + btnW && my >= btnY && my <= btnY + btnH;
		g.fill(btnX - 1, btnY - 1, btnX + btnW + 1, btnY + btnH + 1, btnHov ? 0xFFFFD65A : 0xFFA855F7);
		g.fill(btnX, btnY, btnX + btnW, btnY + btnH, btnHov ? 0xFF3B2854 : 0xFF231936);
		drawCenteredScaled(g, sans("ГОТОВО [ESC / K]"), btnX + btnW / 2f, btnY + 7, 0.85f, 0xFFFFFFFF);
	}

	@Override
	public boolean mouseClicked(MouseButtonEvent e, boolean dbl) {
		if (e.button() == 0) {
			double mx = e.x(), my = e.y();
			int px = panelLeft(), py = panelTop();
			int listTop = py + 36, vis = visibleRows();
			int listX = px + 12, listW = PW - 24;
			for (int i = 0; i < vis; i++) {
				int idx = scroll + i;
				if (idx >= mics.size()) break;
				int ry = listTop + i * (ROW_H + 3);
				if (mx >= listX && mx <= listX + listW && my >= ry && my <= ry + ROW_H) {
					pick(mics.get(idx));
					return true;
				}
			}
			int meterY = listTop + vis * (ROW_H + 3) + 8;
			int trY = meterY + 22;
			int btnW = 132, btnH = 22;
			int btnX = px + (PW - btnW) / 2;
			int btnY = trY + 28;
			if (mx >= btnX && mx <= btnX + btnW && my >= btnY && my <= btnY + btnH) {
				onClose();
				return true;
			}
		}
		return super.mouseClicked(e, dbl);
	}

	@Override
	public boolean mouseScrolled(double mx, double my, double sx, double sy) {
		if (mics.size() > MAX_ROWS) {
			scroll = Mth.clamp(scroll - (sy > 0 ? 1 : -1), 0, maxScroll());
			return true;
		}
		return super.mouseScrolled(mx, my, sx, sy);
	}

	@Override
	public boolean keyPressed(KeyEvent e) {
		if (e.key() == GLFW.GLFW_KEY_K || e.key() == GLFW.GLFW_KEY_ESCAPE || e.key() == GLFW.GLFW_KEY_ENTER) {
			onClose();
			return true;
		}
		return super.keyPressed(e);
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
