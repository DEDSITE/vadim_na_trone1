package ru.vadim.client.room;

import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.FontDescription;
import net.minecraft.resources.Identifier;
import net.minecraft.sounds.SoundEvents;
import org.lwjgl.glfw.GLFW;
import ru.vadim.VadimNaTrone;
import ru.vadim.net.HubPayloads;
import ru.vadim.world.Room5;
import ru.vadim.world.Room5Crash;

import java.util.Locale;

/**
 * Игровой экран Краш-Ракеты «Вадим-Икс» в точном стиле автоматов MineVegas Casino (366×266 изумрудное сукно + золотая рамка)
 * с полноценным графиком полёта в стиле Lucky Jet: звёздное небо, светящаяся кривая, летящая пиксель-арт ракета с пламенем,
 * огромный множитель, полоска истории, панель ставок друзей справа и гигантская кнопка ПОСТАВИТЬ / СТОП (или ПРОБЕЛ).
 */
public final class Room5CrashScreen extends Screen {
	private static final Identifier BG = VadimNaTrone.id("textures/gui/room5/crash_rocket.png");
	private static final Identifier ROCKET = VadimNaTrone.id("textures/gui/room5/crash_rocket_sprite.png");
	private static final FontDescription MONO = new FontDescription.Resource(VadimNaTrone.id("pt_mono"));
	private static final FontDescription SANS = new FontDescription.Resource(VadimNaTrone.id("pt_sans"));

	private static final int GW = 366, GH = 266;
	// Монитор полёта внутри crash_rocket.png
	private static final int MON_X0 = 17, MON_Y0 = 45, MON_X1 = 207, MON_Y1 = 167;
	// Координаты кнопок управления в системе 366×266
	private static final int[] BTN_MINUS = {16, 202, 18, 17};
	private static final int[] BTN_PLUS  = {108, 202, 18, 17};
	private static final int[] BTN_P5    = {129, 202, 24, 17};
	private static final int[] BTN_X2    = {156, 202, 22, 17};
	private static final int[] BTN_MAX   = {181, 202, 26, 17};
	private static final int[] BTN_MAIN  = {16, 223, 191, 28};

	private static final int[][] STARS = {
			{24, 54, 1}, {48, 72, 2}, {72, 52, 1}, {96, 66, 2}, {122, 50, 1}, {148, 62, 2}, {176, 54, 1}, {196, 70, 2},
			{34, 96, 2}, {62, 84, 1}, {88, 102, 1}, {116, 88, 2}, {142, 98, 1}, {168, 82, 2}, {192, 94, 1},
			{28, 124, 1}, {58, 118, 2}, {104, 126, 1}, {136, 118, 2}, {164, 122, 1}, {188, 114, 2}, {80, 62, 1}
	};

	private HubPayloads.Room5CrashState st;
	private int selectedBet = 2;
	private int animTick = 0;
	private float subTick = 0f;
	private int crashAnimTicks = 0;

	public Room5CrashScreen(HubPayloads.Room5CrashState st) {
		super(Component.literal("Ракета «Вадим-Икс»"));
		this.st = st;
		if (st.yourChips() > 0 && st.yourChips() < selectedBet) selectedBet = st.yourChips();
	}

	public static void onPacket(HubPayloads.Room5CrashState p) {
		Minecraft mc = Minecraft.getInstance();
		mc.execute(() -> {
			if (mc.screen instanceof Room5CrashScreen scr) {
				int prevPhase = scr.st.phase();
				scr.st = p;
				scr.subTick = 0f;
				if (p.phase() == Room5Crash.S_CRASHED && prevPhase != Room5Crash.S_CRASHED) {
					scr.crashAnimTicks = 0;
				}
				if (p.yourChips() > 0 && scr.selectedBet > p.yourChips()) {
					scr.selectedBet = Math.max(1, p.yourChips());
				}
			} else if (p.open()) {
				mc.setScreen(new Room5CrashScreen(p));
			}
		});
	}

	@Override public boolean isPauseScreen() { return false; }

	@Override public void renderBackground(GuiGraphics g, int mx, int my, float pt) {}

	@Override
	public void tick() {
		animTick++;
		subTick = Math.min(2.5f, subTick + 1f);
		if (st.phase() == Room5Crash.S_CRASHED) crashAnimTicks++;
	}

	@Override
	public void onClose() {
		ClientPlayNetworking.send(new HubPayloads.Room5CrashAct(2, 0));
		super.onClose();
	}

	private float scale() {
		if (width >= GW + 16 && height >= GH + 16) return 1.0f;
		return Math.min((width - 12f) / GW, (height - 12f) / GH);
	}

	private float ox() { return (width - GW * scale()) / 2f; }

	private float oy() { return (height - GH * scale()) / 2f; }

	private double smoothMult(float pt) {
		if (st.phase() == Room5Crash.S_FLYING) {
			double sec = (st.phaseTick() + Math.min(2.0, subTick + pt)) / 20.0;
			return Math.max(st.mult(), Math.exp(0.115 * sec + 0.008 * sec * sec));
		}
		if (st.phase() == Room5Crash.S_CRASHED) {
			return st.crashAt() > 0.0 ? st.crashAt() : st.mult();
		}
		return 1.00;
	}

	@Override
	public void render(GuiGraphics g, int mx, int my, float pt) {
		// Мягкое затемнение зала казино на фоне (как в MineVegas)
		g.fill(0, 0, width, height, 0x9906090B);

		float s = scale();
		float x0 = ox(), y0 = oy();
		float lmx = (mx - x0) / s;
		float lmy = (my - y0) / s;

		g.pose().pushMatrix();
		g.pose().translate(x0, y0);
		g.pose().scale(s, s);

		// 1. Фон 366×266 в точном стиле MineVegas Casino (изумрудное сукно + золотая рамка + правая панель)
		g.blit(RenderPipelines.GUI_TEXTURED, BG, 0, 0, 0f, 0f, GW, GH, GW, GH, GW, GH);

		// Заголовки обеих панелей
		drawCenteredScaled(g, sans("РАКЕТА «ВАДИМ-ИКС»"), 112, 13, 0.86f, 0xFFEAD08A);
		drawCenteredScaled(g, sans("ИГРОКИ"), 299, 13, 0.86f, 0xFFEAD08A);

		// 2. Верхняя полоска истории множителей (цветные пилюли как в Lucky Jet!)
		renderHistoryStrip(g);

		// 3. Главный монитор полёта Lucky Jet (звёзды, экспоненциальная кривая, ракета с пламенем, взрыв, икс!)
		double curMult = smoothMult(pt);
		renderFlightMonitor(g, curMult, pt);

		// 4. Нижняя панель управления ставками и гигантская кнопка ПОСТАВИТЬ / СТОП
		renderControlDeck(g, curMult, lmx, lmy);

		// 5. Правая панель MineVegas: живой список ставок друзей + подсказки
		renderSidePanel(g, curMult);

		g.pose().popMatrix();
	}

	private void renderHistoryStrip(GuiGraphics g) {
		String hist = st.historyText();
		if (hist == null || hist.isEmpty()) {
			drawCenteredScaled(g, mono("История полётов появится после 1-го старта"), 112, 31, 0.65f, 0xFF6B8E7E);
			return;
		}
		String[] parts = hist.split(",");
		int max = Math.min(6, parts.length);
		int px = 18;
		for (int i = 0; i < max; i++) {
			double v = parseD(parts[i], 1.0);
			int bg = v >= 7.0 ? 0xFFB45309 : (v >= 3.0 ? 0xFF7E22CE : (v >= 1.5 ? 0xFF1D4ED8 : 0xFF991B1B));
			int hi = v >= 7.0 ? 0xFFFACC15 : (v >= 3.0 ? 0xFFC084FC : (v >= 1.5 ? 0xFF60A5FA : 0xFFF87171));
			int pw = 29;
			g.fill(px, 29, px + pw, 39, bg);
			g.fill(px, 29, px + pw, 30, hi);
			drawCenteredScaled(g, mono(fmt(v) + "x"), px + pw / 2f, 31.5f, 0.60f, 0xFFFFFFFF);
			px += pw + 2;
		}
	}

	private void renderFlightMonitor(GuiGraphics g, double curMult, float pt) {
		int phase = st.phase();
		float scroll = phase == Room5Crash.S_FLYING ? (float) ((animTick + pt) * (1.2 + Math.min(4.0, Math.log(curMult) * 1.4))) : (animTick * 0.15f);

		// Мерцающие звёзды
		for (int i = 0; i < STARS.length; i++) {
			int sx = MON_X0 + Math.floorMod(STARS[i][0] - MON_X0 - Math.round(scroll * (0.4f + (i % 3) * 0.25f)), MON_X1 - MON_X0 - 4) + 2;
			int sy = STARS[i][1];
			int sz = STARS[i][2];
			int alpha = ((animTick + i * 7) % 24 < 12) ? 0xAA : 0x44;
			int col = (alpha << 24) | (i % 4 == 0 ? 0xC4B5FD : 0xE0F2FE);
			g.fill(sx, sy, sx + sz, sy + sz, col);
		}

		// Кривая траектории и летящая ракета (в полёте и в момент взрыва)
		if (phase == Room5Crash.S_FLYING || phase == Room5Crash.S_CRASHED) {
			double prog = Math.min(1.0, Math.log(Math.max(1.0, curMult)) / Math.log(8.0));
			double baseX = MON_X0 + 8;
			double baseY = MON_Y1 - 9;
			double rx = baseX + prog * 144.0;
			double ry = baseY - Math.pow(prog, 1.32) * 94.0;
			if (phase == Room5Crash.S_FLYING) {
				rx += Math.sin((animTick + pt) * 0.7) * 1.2;
				ry += Math.cos((animTick + pt) * 0.9) * 1.2;
			}

			int ixStart = (int) Math.round(baseX);
			int ixEnd = Math.min(MON_X1 - 8, (int) Math.round(rx));
			int span = Math.max(1, ixEnd - ixStart);
			int lineCol = phase == Room5Crash.S_CRASHED ? 0xFFEF4444
					: (curMult >= 7.0 ? 0xFFFACC15 : (curMult >= 3.0 ? 0xFFC084FC : 0xFF8B5CF6));
			int glowRgb = phase == Room5Crash.S_CRASHED ? 0xEF4444
					: (curMult >= 7.0 ? 0xEAB308 : 0x7C3AED);

			// Заливка под экспоненциальной кривой + неоновая линия (как на скрине Lucky Jet!)
			for (int ix = ixStart; ix <= ixEnd; ix++) {
				double u = (ix - ixStart) / (double) span;
				int cy = (int) Math.round(baseY - Math.pow(u, 1.85) * (baseY - ry));
				cy = Math.max(MON_Y0 + 6, Math.min(MON_Y1 - 4, cy));
				int fillH = (MON_Y1 - 2) - cy;
				if (fillH > 0) {
					int aTop = phase == Room5Crash.S_CRASHED ? 0x38 : 0x52;
					int aMid = phase == Room5Crash.S_CRASHED ? 0x16 : 0x24;
					int midY = cy + fillH / 2;
					g.fill(ix, cy + 1, ix + 1, midY, (aTop << 24) | glowRgb);
					g.fill(ix, midY, ix + 1, MON_Y1 - 2, (aMid << 24) | glowRgb);
				}
				g.fill(ix, cy - 1, ix + 1, cy + 1, lineCol);
				if (u > 0.75) g.fill(ix, cy - 2, ix + 1, cy - 1, 0x55FFFFFF);
			}

			int rcx = (int) Math.round(rx);
			int rcy = (int) Math.round(ry);
			if (phase == Room5Crash.S_FLYING) {
				// Живое пламя и искры из сопла ракеты (вниз-влево по касательной)
				for (int f = 0; f < 6; f++) {
					float phaseF = ((animTick * 2 + f * 3) % 10) / 10f;
					int fx = rcx - 8 - Math.round(phaseF * 14f) + ((f * 7 + animTick) % 3 - 1);
					int fy = rcy + 7 + Math.round(phaseF * 11f) + ((f * 5 + animTick) % 3 - 1);
					if (fx >= MON_X0 + 2 && fx < MON_X1 - 3 && fy >= MON_Y0 + 2 && fy < MON_Y1 - 3) {
						int fCol = phaseF < 0.35f ? 0xFFFEF08A : (phaseF < 0.7f ? 0xFFFB923C : 0x99EF4444);
						int fSz = phaseF < 0.5f ? 3 : 2;
						g.fill(fx, fy, fx + fSz, fy + fSz, fCol);
					}
				}
				// Пиксель-арт спрайт ракеты 24×24
				g.blit(RenderPipelines.GUI_TEXTURED, ROCKET, rcx - 12, rcy - 12, 0f, 0f, 24, 24, 32, 32, 32, 32);
			} else {
				// Эпичный пиксельный взрыв в точке краша!
				int rad = Math.min(24, 4 + crashAnimTicks * 2);
				int fade = Math.max(0, 230 - crashAnimTicks * 8);
				if (fade > 15) {
					g.fill(rcx - rad, rcy - rad / 2, rcx + rad, rcy + rad / 2, ((fade / 3) << 24) | 0xEF4444);
					int r2 = Math.max(2, rad * 2 / 3);
					g.fill(rcx - r2, rcy - r2, rcx + r2, rcy + r2, ((fade / 2) << 24) | 0xF97316);
					for (int k = 0; k < 8; k++) {
						double a = k * (Math.PI / 4.0) + crashAnimTicks * 0.06;
						int sx = rcx + (int) Math.round(Math.cos(a) * rad * 1.15);
						int sy = rcy + (int) Math.round(Math.sin(a) * rad * 0.95);
						if (sx > MON_X0 + 2 && sx < MON_X1 - 3 && sy > MON_Y0 + 2 && sy < MON_Y1 - 3) {
							g.fill(sx - 1, sy - 1, sx + 2, sy + 2, (fade << 24) | 0xFDE047);
						}
					}
				}
			}
		} else {
			// В ожидании / обратном отсчёте: ракета стоит на старте слева внизу с лёгким дрожанием
			int bob = phase == Room5Crash.S_COUNTDOWN ? ((animTick % 2 == 0) ? -1 : 1) : 0;
			int rcx = MON_X0 + 26 + bob;
			int rcy = MON_Y1 - 24;
			if (phase == Room5Crash.S_COUNTDOWN) {
				g.fill(rcx - 12, rcy + 8, rcx - 6, rcy + 13, 0xCCFB923C);
				g.fill(rcx - 10, rcy + 7, rcx - 7, rcy + 11, 0xFFFEF08A);
			}
			g.blit(RenderPipelines.GUI_TEXTURED, ROCKET, rcx - 12, rcy - 12, 0f, 0f, 24, 24, 32, 32, 32, 32);
		}

		// Центральный гигантский текст множителя / статуса (как x51.09 в Lucky Jet!)
		float cx = (MON_X0 + MON_X1) / 2f;
		if (phase == Room5Crash.S_IDLE) {
			drawCenteredShadow(g, sans("ГОТОВ К ПУСКУ"), cx, 84, 1.35f, 0xFFFDE047);
			drawCenteredScaled(g, mono("Выбери ставку и жми ПОСТАВИТЬ"), cx, 105, 0.72f, 0xFFA7C4B5);
		} else if (phase == Room5Crash.S_COUNTDOWN) {
			float remSec = Math.max(0f, (Room5Crash.COUNTDOWN_TICKS - st.phaseTick()) / 20f);
			drawCenteredShadow(g, mono(String.format(Locale.ROOT, "ПУСК %.1fс", remSec)), cx, 82, 1.55f, 0xFF38BDF8);
			// Полоска обратного отсчёта
			int bx0 = 54, bx1 = 170, by = 106;
			float k = Math.max(0f, Math.min(1f, (Room5Crash.COUNTDOWN_TICKS - st.phaseTick()) / (float) Room5Crash.COUNTDOWN_TICKS));
			g.fill(bx0 - 1, by - 1, bx1 + 1, by + 6, 0xFF785A1E);
			g.fill(bx0, by, bx1, by + 5, 0xFF0F172A);
			g.fill(bx0, by, bx0 + Math.round((bx1 - bx0) * k), by + 5, 0xFFEAB308);
			drawCenteredScaled(g, mono("Успейте сделать ставки!"), cx, 117, 0.70f, 0xFFCBD5E1);
		} else if (phase == Room5Crash.S_FLYING) {
			int col = curMult >= 7.0 ? 0xFFFACC15 : (curMult >= 3.0 ? 0xFFD8B4FE : (curMult >= 1.5 ? 0xFF60A5FA : 0xFFFFFFFF));
			drawCenteredShadow(g, mono("x" + fmt(curMult)), cx, 78, 2.35f, col);
			if (st.yourBet() > 0 && st.yourCashed()) {
				drawCenteredScaled(g, mono("ЗАБРАЛ x" + fmt(st.yourCashMult()) + " (+" + st.yourWinChips() + " фиш.)"),
						cx, 106, 0.78f, 0xFF4ADE80);
			}
		} else {
			drawCenteredShadow(g, sans("УЛЕТЕЛА!"), cx, 70, 1.15f, 0xFFFCA5A5);
			drawCenteredShadow(g, mono("x" + fmt(curMult)), cx, 88, 2.05f, 0xFFEF4444);
		}
	}

	private void renderControlDeck(GuiGraphics g, double curMult, float lmx, float lmy) {
		// Строка баланса
		int balMoney = st.yourChips() * Room5.CHIP_VALUE;
		drawScaled(g, mono("Фишки: " + st.yourChips() + " ($" + balMoney + ")"), 20, 189, 0.72f, 0xFF4ADE80);
		String rightLbl = st.yourBet() > 0
				? ("В игре: " + st.yourBet() + " ($" + (st.yourBet() * Room5.CHIP_VALUE) + ")")
				: ("1 фишка = $" + Room5.CHIP_VALUE);
		drawScaled(g, mono(rightLbl), 204 - font.width(mono(rightLbl)) * 0.72f, 189, 0.72f,
				st.yourBet() > 0 ? 0xFFFDE047 : 0xFF94A3B8);

		// Кнопки выбора ставки (-  [2 фиш. ($100)]  +  +5  x2  MAX)
		boolean canAdjust = st.phase() == Room5Crash.S_IDLE || st.phase() == Room5Crash.S_COUNTDOWN;
		drawMiniBtn(g, BTN_MINUS, "-", lmx, lmy, canAdjust && selectedBet > 1);
		// Центральное окошко суммы ставки
		g.fill(36, 202, 106, 219, 0xFF0D281F);
		g.fill(36, 202, 106, 203, 0xFF866C38);
		g.fill(36, 218, 106, 219, 0xFF866C38);
		g.fill(36, 202, 37, 219, 0xFF866C38);
		g.fill(105, 202, 106, 219, 0xFF866C38);
		drawCenteredScaled(g, mono(selectedBet + " ф. ($" + (selectedBet * Room5.CHIP_VALUE) + ")"),
				71, 207.5f, 0.72f, 0xFFFEF08A);

		drawMiniBtn(g, BTN_PLUS, "+", lmx, lmy, canAdjust && selectedBet < Math.max(1, st.yourChips()));
		drawMiniBtn(g, BTN_P5, "+5", lmx, lmy, canAdjust && st.yourChips() > 0);
		drawMiniBtn(g, BTN_X2, "x2", lmx, lmy, canAdjust && st.yourChips() > 0);
		drawMiniBtn(g, BTN_MAX, "MAX", lmx, lmy, canAdjust && st.yourChips() > 0);

		// ГИГАНТСКАЯ ГЛАВНАЯ КНОПКА (ПОСТАВИТЬ / СТОП · ЗАБРАТЬ)
		int bx = BTN_MAIN[0], by = BTN_MAIN[1], bw = BTN_MAIN[2], bh = BTN_MAIN[3];
		boolean hover = hit(BTN_MAIN, lmx, lmy);
		int phase = st.phase();

		int fillCol, topCol, botCol, textCol;
		String mainTxt;
		String subTxt = null;

		if (phase == Room5Crash.S_FLYING && st.yourBet() > 0 && !st.yourCashed()) {
			int winChips = Math.max(st.yourBet(), (int) Math.floor(st.yourBet() * curMult));
			boolean pulse = (animTick / 4) % 2 == 0;
			fillCol = hover ? 0xFF22C55E : (pulse ? 0xFF16A34A : 0xFF15803D);
			topCol = 0xFF86EFAC;
			botCol = 0xFF14532D;
			textCol = 0xFFFFFFFF;
			mainTxt = "СТОП · ЗАБРАТЬ " + winChips + " ФИШ. ($" + (winChips * Room5.CHIP_VALUE) + ")";
			subTxt = "Кликни или жми ПРОБЕЛ!";
		} else if ((phase == Room5Crash.S_IDLE || phase == Room5Crash.S_COUNTDOWN) && st.yourChips() > 0) {
			int betNow = Math.max(1, Math.min(selectedBet, st.yourChips()));
			fillCol = hover ? 0xFF8B5CF6 : 0xFF6D28D9;
			topCol = 0xFFD8B4FE;
			botCol = 0xFF4C1D95;
			textCol = 0xFFFFFFFF;
			mainTxt = st.yourBet() > 0
					? ("+ ДОКИНУТЬ " + betNow + " ФИШ. (в игре: " + st.yourBet() + ")")
					: ("ПОСТАВИТЬ · " + betNow + " ФИШ. ($" + (betNow * Room5.CHIP_VALUE) + ")");
			subTxt = phase == Room5Crash.S_IDLE ? "Нажми чтобы запустить отсчёт" : "Ракета скоро стартует!";
		} else if (phase == Room5Crash.S_FLYING && st.yourCashed()) {
			fillCol = 0xFF134E3A;
			topCol = 0xFF4ADE80;
			botCol = 0xFF0A2E22;
			textCol = 0xFF86EFAC;
			mainTxt = "ЗАБРАЛ x" + fmt(st.yourCashMult()) + " · +" + st.yourWinChips() + " ФИШ. ($" + (st.yourWinChips() * Room5.CHIP_VALUE) + ")";
		} else if (phase == Room5Crash.S_CRASHED) {
			fillCol = 0xFF7F1D1D;
			topCol = 0xFFF87171;
			botCol = 0xFF450A0A;
			textCol = 0xFFFECACA;
			mainTxt = "УЛЕТЕЛА НА x" + fmt(curMult) + " · СКОРО НОВЫЙ ПУСК";
		} else if (st.yourChips() <= 0 && st.yourBet() == 0) {
			fillCol = 0xFF3F2E21;
			topCol = 0xFF927248;
			botCol = 0xFF1F160E;
			textCol = 0xFFFCA5A5;
			mainTxt = "НЕТ ФИШЕК · ИДИ В БАНК ИЛИ НА КАТОРГУ";
		} else {
			fillCol = 0xFF193C30;
			topCol = 0xFF476E5F;
			botCol = 0xFF0E251D;
			textCol = 0xFFCBD5E1;
			mainTxt = "РАКЕТА В ПОЛЁТЕ · ЖДИ СЛЕДУЮЩИЙ РАУНД";
		}

		// Золотая рамка + объёмный пиксельный градиент кнопки
		g.fill(bx - 1, by - 1, bx + bw + 1, by + bh + 1, 0xFFB38A45);
		g.fill(bx, by, bx + bw, by + bh, fillCol);
		g.fill(bx, by, bx + bw, by + 2, topCol);
		g.fill(bx, by + bh - 2, bx + bw, by + bh, botCol);
		if (subTxt != null) {
			drawCenteredShadow(g, sans(mainTxt), bx + bw / 2f, by + 5.5f, 0.86f, textCol);
			drawCenteredScaled(g, mono(subTxt), bx + bw / 2f, by + 17.5f, 0.65f, 0xFFE2E8F0);
		} else {
			drawCenteredShadow(g, sans(mainTxt), bx + bw / 2f, by + 10f, 0.84f, textCol);
		}
	}

	private void renderSidePanel(GuiGraphics g, double curMult) {
		String raw = st.betsText();
		if (raw == null || raw.isEmpty()) {
			drawCenteredScaled(g, mono("Ставок пока нет"), 299, 44, 0.72f, 0xFF7FA695);
			drawCenteredScaled(g, mono("Поставь фишки —"), 299, 64, 0.68f, 0xFF6B8E7E);
			drawCenteredScaled(g, mono("друзья увидят тебя"), 299, 76, 0.68f, 0xFF6B8E7E);
			drawCenteredScaled(g, mono("в этом списке!"), 299, 88, 0.68f, 0xFF6B8E7E);
		} else {
			String[] rows = raw.split(";");
			for (int i = 0; i < Math.min(6, rows.length); i++) {
				String[] f = rows[i].split("\\|");
				if (f.length < 5) continue;
				String name = f[0].length() > 9 ? f[0].substring(0, 9) : f[0];
				int betChips = parseI(f[1], 0);
				boolean cashed = "1".equals(f[2]);
				double cMult = parseD(f[3], 1.0);
				int winChips = parseI(f[4], 0);
				int ry = 28 + i * 23;

				// Подсветка строки если забрал или сгорел
				if (cashed) {
					g.fill(243, ry + 1, 354, ry + 19, 0x5516A34A);
				} else if (st.phase() == Room5Crash.S_CRASHED) {
					g.fill(243, ry + 1, 354, ry + 19, 0x44DC2626);
				}

				drawScaled(g, sans(name), 246, ry + 3, 0.74f, 0xFFFFFFFF);
				drawScaled(g, mono(betChips + " ф. ($" + (betChips * Room5.CHIP_VALUE) + ")"), 246, ry + 12, 0.62f, 0xFFA7C4B5);

				if (cashed) {
					String tag = "x" + fmt(cMult);
					String win = "+$" + (winChips * Room5.CHIP_VALUE);
					drawScaled(g, mono(tag), 352 - font.width(mono(tag)) * 0.72f, ry + 3, 0.72f, 0xFF4ADE80);
					drawScaled(g, mono(win), 352 - font.width(mono(win)) * 0.64f, ry + 12, 0.64f, 0xFFFDE047);
				} else if (st.phase() == Room5Crash.S_CRASHED) {
					String tag = "СГОРЕЛ";
					drawScaled(g, mono(tag), 352 - font.width(mono(tag)) * 0.68f, ry + 7, 0.68f, 0xFFF87171);
				} else if (st.phase() == Room5Crash.S_FLYING) {
					int est = Math.max(betChips, (int) Math.floor(betChips * curMult));
					String tag = "$" + (est * Room5.CHIP_VALUE);
					drawScaled(g, mono(tag), 352 - font.width(mono(tag)) * 0.72f, ry + 7, 0.72f, 0xFFFDE047);
				} else {
					String tag = "ЖДЁТ";
					drawScaled(g, mono(tag), 352 - font.width(mono(tag)) * 0.68f, ry + 7, 0.68f, 0xFF38BDF8);
				}
			}
		}

		// Нижняя памятка внутри тёмно-изумрудной рамки (242..355, 177..226)
		drawScaled(g, sans("ПРАВИЛА:"), 247, 181, 0.72f, 0xFFEAD08A);
		drawScaled(g, mono("• Ставка до взлёта (4.5с)"), 247, 191, 0.62f, 0xFFCBD5E1);
		drawScaled(g, mono("• В полёте СТОП / ПРОБЕЛ"), 247, 200, 0.62f, 0xFF86EFAC);
		drawScaled(g, mono("• Успел — ставка × икс!"), 247, 209, 0.62f, 0xFFFDE047);
		drawScaled(g, mono("• ESC — закрыть экран"), 247, 218, 0.60f, 0xFF7FA695);
	}

	private void drawMiniBtn(GuiGraphics g, int[] r, String label, float lmx, float lmy, boolean enabled) {
		boolean hov = enabled && hit(r, lmx, lmy);
		int bg = !enabled ? 0xFF143127 : (hov ? 0xFF286E53 : 0xFF1A4D3A);
		int bd = !enabled ? 0xFF3F564A : (hov ? 0xFFEAD08A : 0xFFB38A45);
		int tx = !enabled ? 0xFF6B8E7E : 0xFFFEF08A;
		g.fill(r[0], r[1], r[0] + r[2], r[1] + r[3], bd);
		g.fill(r[0] + 1, r[1] + 1, r[0] + r[2] - 1, r[1] + r[3] - 1, bg);
		drawCenteredScaled(g, mono(label), r[0] + r[2] / 2f, r[1] + 5.5f, 0.75f, tx);
	}

	// ======================================================================= ввод (мышь + ПРОБЕЛ для мгновенного СТОП!)

	@Override
	public boolean mouseClicked(MouseButtonEvent e, boolean dbl) {
		if (e.button() == 0) {
			float s = scale();
			float lmx = (float) ((e.x() - ox()) / s);
			float lmy = (float) ((e.y() - oy()) / s);
			int maxChips = Math.max(1, st.yourChips());

			if (st.phase() == Room5Crash.S_IDLE || st.phase() == Room5Crash.S_COUNTDOWN) {
				if (hit(BTN_MINUS, lmx, lmy)) {
					selectedBet = Math.max(1, selectedBet - 1);
					clickSound(1.1f);
					return true;
				}
				if (hit(BTN_PLUS, lmx, lmy)) {
					selectedBet = Math.min(maxChips, selectedBet + 1);
					clickSound(1.25f);
					return true;
				}
				if (hit(BTN_P5, lmx, lmy)) {
					selectedBet = Math.min(maxChips, selectedBet + 5);
					clickSound(1.35f);
					return true;
				}
				if (hit(BTN_X2, lmx, lmy)) {
					selectedBet = Math.min(maxChips, Math.max(2, selectedBet * 2));
					clickSound(1.4f);
					return true;
				}
				if (hit(BTN_MAX, lmx, lmy)) {
					selectedBet = maxChips;
					clickSound(1.5f);
					return true;
				}
			}
			if (hit(BTN_MAIN, lmx, lmy)) {
				triggerMainAction();
				return true;
			}
		}
		return super.mouseClicked(e, dbl);
	}

	@Override
	public boolean keyPressed(KeyEvent e) {
		if (e.key() == GLFW.GLFW_KEY_SPACE || e.key() == GLFW.GLFW_KEY_ENTER) {
			triggerMainAction();
			return true;
		}
		return super.keyPressed(e);
	}

	private void triggerMainAction() {
		int phase = st.phase();
		if (phase == Room5Crash.S_FLYING && st.yourBet() > 0 && !st.yourCashed()) {
			clickSound(1.6f);
			ClientPlayNetworking.send(new HubPayloads.Room5CrashAct(1, 0));
		} else if ((phase == Room5Crash.S_IDLE || phase == Room5Crash.S_COUNTDOWN) && st.yourChips() > 0) {
			int amt = Math.max(1, Math.min(selectedBet, st.yourChips()));
			clickSound(1.2f);
			ClientPlayNetworking.send(new HubPayloads.Room5CrashAct(0, amt));
		}
	}

	private void clickSound(float pitch) {
		if (minecraft != null) {
			minecraft.getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.UI_BUTTON_CLICK.value(), pitch, 0.5f));
		}
	}

	// ======================================================================= утилиты отрисовки

	private static boolean hit(int[] r, float mx, float my) {
		return mx >= r[0] && mx <= r[0] + r[2] && my >= r[1] && my <= r[1] + r[3];
	}

	private void drawScaled(GuiGraphics g, Component c, float x, float y, float sc, int col) {
		g.pose().pushMatrix();
		g.pose().translate(x, y);
		g.pose().scale(sc, sc);
		g.drawString(font, c, 0, 0, col, false);
		g.pose().popMatrix();
	}

	private void drawCenteredScaled(GuiGraphics g, Component c, float cx, float y, float sc, int col) {
		float w = font.width(c) * sc;
		drawScaled(g, c, cx - w / 2f, y, sc, col);
	}

	private void drawCenteredShadow(GuiGraphics g, Component c, float cx, float y, float sc, int col) {
		float w = font.width(c) * sc;
		drawScaled(g, c, cx - w / 2f + 1f, y + 1f, sc, 0xCC06090F);
		drawScaled(g, c, cx - w / 2f, y, sc, col);
	}

	private static Component mono(String t) { return Component.literal(t).withStyle(s -> s.withFont(MONO)); }
	private static Component sans(String t) { return Component.literal(t).withStyle(s -> s.withFont(SANS)); }

	private static String fmt(double v) { return String.format(Locale.ROOT, "%.2f", v); }

	private static double parseD(String s, double def) {
		try { return Double.parseDouble(s.trim()); } catch (Exception e) { return def; }
	}

	private static int parseI(String s, int def) {
		try { return Integer.parseInt(s.trim()); } catch (Exception e) { return def; }
	}
}
