package ru.vadim.client.room;

import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.vertex.PoseStack;
import net.fabricmc.fabric.api.client.rendering.v1.world.WorldRenderContext;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.resources.Identifier;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.lwjgl.system.MemoryUtil;
import ru.vadim.VadimNaTrone;
import ru.vadim.client.ClientZone;
import ru.vadim.world.Room6;
import ru.vadim.world.Room6Arena;
import ru.vadim.world.Room6Battle;

import java.nio.IntBuffer;
import java.util.HashMap;
import java.util.Map;

/**
 * Гигантский живой зацикленный концертный LED-экран позади трона Вадима (Вариант C — «Андеграунд-Пламя & VHS»!).
 * Расположен чисто перед чёрной стеной на Z = Z0 + 2.08 (внутри фермового портала StageFX, 11 × 5.5 блоков).
 *
 * 20 FPS DynamicTexture (256 × 128, FilterMode.LINEAR, FULL_BRIGHT 0xF000F0):
 * - Живое многослойное пиксельное пламя по низу экрана + взлетающие искры-угли
 * - Клубные диагональные прожекторные лучи + стробоскоп-вспышки ровно в 99.89 BPM
 * - Тёмные VHS-сканлайны, золотая корона Вадима и живой огненный эквалайзер
 * - Переключение по фазам: клубный луп «ВАДИМ НА ТРОНЕ / КЛУБ · ТРОН» → счёт и активный MC в баттле → красный глитч «ВЫЙДЕТ ТОЛЬКО ОДИН»!
 */
public final class Room6LedScreen {
	public static final Identifier TEX = VadimNaTrone.id("dynamic/room6_led");
	private static final int W = 256, H = 128;

	// Центр и полуразмеры экрана в мире (Z = Z0 + 2.08 — ПЕРЕД чёрным бетоном Z0+1, который заканчивается на Z0+2.0!)
	private static final double CX = Room6Arena.CX + 0.5;
	private static final double CY = Room6Arena.FLOOR + 6.75;
	private static final double CZ = Room6Arena.Z0 + 2.08;
	private static final float HX = 5.45f, HY = 2.75f;

	private static DynamicTexture tex;
	private static final int[] pixels = new int[W * H]; // ABGR для NativeImage
	private static final float[] eqBars = new float[28];
	private static int animTick = 0;
	private static boolean dirty = false;

	private static final Map<Character, String[]> FONT = new HashMap<>();
	static {
		FONT.put('А', new String[]{"01110","10001","10001","11111","10001","10001","10001"});
		FONT.put('Б', new String[]{"11111","10000","10000","11110","10001","10001","11110"});
		FONT.put('В', new String[]{"11110","10001","10001","11110","10001","10001","11110"});
		FONT.put('Г', new String[]{"11111","10000","10000","10000","10000","10000","10000"});
		FONT.put('Д', new String[]{"00110","01010","01010","01010","01010","11111","10001"});
		FONT.put('Е', new String[]{"11111","10000","10000","11110","10000","10000","11111"});
		FONT.put('Ё', new String[]{"11111","10000","10000","11110","10000","10000","11111"});
		FONT.put('Ж', new String[]{"10101","10101","01110","01110","10101","10101","10101"});
		FONT.put('З', new String[]{"01110","10001","00001","00110","00001","10001","01110"});
		FONT.put('И', new String[]{"10001","10001","10011","10101","11001","10001","10001"});
		FONT.put('Й', new String[]{"01010","10001","10011","10101","11001","10001","10001"});
		FONT.put('К', new String[]{"10001","10010","10100","11000","10100","10010","10001"});
		FONT.put('Л', new String[]{"00111","01001","01001","01001","01001","01001","10001"});
		FONT.put('М', new String[]{"10001","11011","10101","10101","10001","10001","10001"});
		FONT.put('Н', new String[]{"10001","10001","10001","11111","10001","10001","10001"});
		FONT.put('О', new String[]{"01110","10001","10001","10001","10001","10001","01110"});
		FONT.put('П', new String[]{"11111","10001","10001","10001","10001","10001","10001"});
		FONT.put('Р', new String[]{"11110","10001","10001","11110","10000","10000","10000"});
		FONT.put('С', new String[]{"01110","10001","10000","10000","10000","10001","01110"});
		FONT.put('Т', new String[]{"11111","00100","00100","00100","00100","00100","00100"});
		FONT.put('У', new String[]{"10001","10001","10001","01111","00001","00010","01100"});
		FONT.put('Ф', new String[]{"00100","01110","10101","10101","01110","00100","00100"});
		FONT.put('Х', new String[]{"10001","10001","01010","00100","01010","10001","10001"});
		FONT.put('Ц', new String[]{"10010","10010","10010","10010","10010","11111","00001"});
		FONT.put('Ч', new String[]{"10001","10001","10001","01111","00001","00001","00001"});
		FONT.put('Ш', new String[]{"10101","10101","10101","10101","10101","10101","11111"});
		FONT.put('Щ', new String[]{"10101","10101","10101","10101","10101","11111","00001"});
		FONT.put('Ы', new String[]{"10001","10001","10001","11101","10101","10101","11101"});
		FONT.put('Ь', new String[]{"10000","10000","10000","11110","10001","10001","11110"});
		FONT.put('Э', new String[]{"01110","10001","00001","00111","00001","10001","01110"});
		FONT.put('Ю', new String[]{"10010","10101","11101","10101","10101","10101","10010"});
		FONT.put('Я', new String[]{"01111","10001","10001","01111","00101","01001","10001"});
		FONT.put('0', new String[]{"01110","10001","10011","10101","11001","10001","01110"});
		FONT.put('1', new String[]{"00100","01100","00100","00100","00100","00100","01110"});
		FONT.put('2', new String[]{"01110","10001","00001","00110","01000","10000","11111"});
		FONT.put('3', new String[]{"01110","10001","00001","00110","00001","10001","01110"});
		FONT.put('4', new String[]{"00010","00110","01010","10010","11111","00010","00010"});
		FONT.put('5', new String[]{"11111","10000","11110","00001","00001","10001","01110"});
		FONT.put('6', new String[]{"01110","10000","11110","10001","10001","10001","01110"});
		FONT.put('7', new String[]{"11111","00001","00010","00100","01000","01000","01000"});
		FONT.put('8', new String[]{"01110","10001","10001","01110","10001","10001","01110"});
		FONT.put('9', new String[]{"01110","10001","10001","01111","00001","00010","01100"});
		FONT.put(':', new String[]{"000","010","010","000","010","010","000"});
		FONT.put('·', new String[]{"000","000","000","010","000","000","000"});
		FONT.put('-', new String[]{"0000","0000","0000","1111","0000","0000","0000"});
		FONT.put('/', new String[]{"00001","00010","00010","00100","01000","01000","10000"});
		FONT.put(' ', new String[]{"000","000","000","000","000","000","000"});
		FONT.put('A', new String[]{"01110","10001","10001","11111","10001","10001","10001"});
		FONT.put('B', new String[]{"11110","10001","10001","11110","10001","10001","11110"});
		FONT.put('C', new String[]{"01110","10001","10000","10000","10000","10001","01110"});
		FONT.put('D', new String[]{"11110","10001","10001","10001","10001","10001","11110"});
		FONT.put('E', new String[]{"11111","10000","10000","11110","10000","10000","11111"});
		FONT.put('F', new String[]{"11111","10000","10000","11110","10000","10000","10000"});
		FONT.put('G', new String[]{"01110","10001","10000","10111","10001","10001","01110"});
		FONT.put('H', new String[]{"10001","10001","10001","11111","10001","10001","10001"});
		FONT.put('I', new String[]{"01110","00100","00100","00100","00100","00100","01110"});
		FONT.put('J', new String[]{"00111","00010","00010","00010","10010","10010","01100"});
		FONT.put('K', new String[]{"10001","10010","10100","11000","10100","10010","10001"});
		FONT.put('L', new String[]{"10000","10000","10000","10000","10000","10000","11111"});
		FONT.put('M', new String[]{"10001","11011","10101","10101","10001","10001","10001"});
		FONT.put('N', new String[]{"10001","11001","10101","10011","10001","10001","10001"});
		FONT.put('O', new String[]{"01110","10001","10001","10001","10001","10001","01110"});
		FONT.put('P', new String[]{"11110","10001","10001","11110","10000","10000","10000"});
		FONT.put('Q', new String[]{"01110","10001","10001","10001","10101","10010","01101"});
		FONT.put('R', new String[]{"11110","10001","10001","11110","10100","10010","10001"});
		FONT.put('S', new String[]{"01110","10001","10000","01110","00001","10001","01110"});
		FONT.put('T', new String[]{"11111","00100","00100","00100","00100","00100","00100"});
		FONT.put('U', new String[]{"10001","10001","10001","10001","10001","10001","01110"});
		FONT.put('V', new String[]{"10001","10001","10001","10001","10001","01010","00100"});
		FONT.put('W', new String[]{"10001","10001","10001","10101","10101","11011","10001"});
		FONT.put('X', new String[]{"10001","10001","01010","00100","01010","10001","10001"});
		FONT.put('Y', new String[]{"10001","10001","01010","00100","00100","00100","00100"});
		FONT.put('Z', new String[]{"11111","00001","00010","00100","01000","10000","11111"});
		FONT.put('_', new String[]{"00000","00000","00000","00000","00000","00000","11111"});
	}

	private static final String[] CROWN = {
			"100000010000001",
			"110000111000011",
			"111001111100111",
			"111111101111111",
			"111111111111111",
			"011111111111110",
			"011111111111110"
	};

	private Room6LedScreen() {}

	public static void tick(Minecraft mc) {
		if (!ClientZone.room6() || mc.player == null || mc.isPaused()) return;
		animTick++;
		drawFrame();
		dirty = true;
	}

	private static void drawFrame() {
		float t = animTick / 20.0f;
		int phase = Room6Client.phase();
		int sub = Room6BattleClient.subPhase();
		boolean alert = phase >= Room6.PHASE_BETRAYAL;
		boolean playerTurn = phase == Room6.PHASE_BATTLE && sub == Room6Battle.SUB_PLAYER_TURN;

		// Ритмический импульс ровно под 99.89 BPM!
		float beat = (t * 99.89f / 60.0f);
		float kick = (float) Math.pow(1.0 - (beat % 1.0), 3.0);

		// 1. Фон Варианта C («Андеграунд-Пламя & VHS»): тёмно-багровый градиент + диагональные лучи + VHS-стробоскоп!
		float strobe = (!alert && kick > 0.62f) ? (kick - 0.62f) * 1.15f : 0f;
		for (int y = 0; y < H; y++) {
			float fy = y / (float) H;
			boolean scanDark = (y % 3) == 2;
			float scanMul = scanDark ? 0.72f : 1.0f;
			float baseR, baseG, baseB;
			if (alert) {
				boolean flash = ((animTick / 6) % 2) == 0;
				baseR = flash ? 48f : 22f;
				baseG = 3f;
				baseB = 8f;
			} else if (playerTurn) {
				// На ходе MC: огненный андеграунд с холодным циановым отсветом сверху
				baseR = 12f + fy * 76f;
				baseG = 14f + (1f - fy) * 32f + fy * 16f;
				baseB = 34f + (1f - fy) * 52f;
			} else {
				// Классический Вариант C: угольно-багровый верх -> раскалённый низ!
				baseR = 15f + fy * fy * 115f;
				baseG = 4f + fy * fy * 24f;
				baseB = 10f + (1f - fy) * 12f;
			}
			for (int x = 0; x < W; x++) {
				float nx = (x - W * 0.5f) / (float) W;
				float ny = (y - H * 0.85f) / (float) H;
				float ang = (float) Math.atan2(ny, nx);

				// Мягкие диагональные лучи из-за пламени
				float ray = Math.max(0f, Mth.sin(ang * 6.0f + t * 0.9f) * 0.55f + Mth.cos(ang * 4.0f - t * 0.55f) * 0.45f);
				ray = ray * ray * (alert ? 0.25f : (0.28f + kick * 0.25f));

				float r = baseR + ray * (alert ? 150f : 145f) + strobe * 110f;
				float g = baseG + ray * (playerTurn ? 120f : 65f) + strobe * 85f;
				float b = baseB + ray * (playerTurn ? 165f : 18f) + strobe * 55f;

				// VHS-помеха горизонтальной полосой
				if (alert && ((animTick * 7 + y * 3) % 37 == 0)) {
					r += 110f; g += 12f; b += 18f;
				} else if (!alert && ((animTick * 3 + y * 5) % 83 == 0)) {
					r += 24f; g += 14f; b += 10f;
				}
				pixels[y * W + x] = pack(r * scanMul, g * scanMul, b * scanMul);
			}
		}

		// 2. Живое многослойное пиксельное пламя по нижнему краю (4px столбцы — фирменный стиль Варианта C!)
		if (!alert) {
			for (int x = 0; x < W; x += 4) {
				float w1 = Mth.sin(t * 6.8f + x * 0.085f);
				float w2 = Mth.cos(t * 10.4f - x * 0.055f);
				float w3 = Mth.sin(t * 4.2f + x * 0.14f);
				float edgeBoost = 1.0f + 0.25f * Math.abs((x - W * 0.5f) / (W * 0.5f));
				int fh = Math.max(12, Math.min(62, Math.round((24f + w1 * 11f + w2 * 8f + w3 * 5f + kick * 16f) * edgeBoost)));
				int hMid = Math.round(fh * 0.62f);
				int hCore = Math.round(fh * 0.30f);
				fillRect(x, H - fh, x + 4, H, pack(235, 42, 22));
				fillRect(x, H - hMid, x + 4, H, pack(255, 148, 28));
				fillRect(x, H - hCore, x + 4, H, pack(255, 232, 130));
			}

			// Летящие вверх огненные угли и искры!
			for (int i = 0; i < 24; i++) {
				float ex = ((i * 37.3f + Mth.sin(t * 1.4f + i * 1.7f) * 16f) % W + W) % W;
				float ey = ((H - ((t * (22f + (i % 5) * 6f) + i * 21f) % (H + 10))) + H) % H;
				int sz = (i % 3 == 0) ? 3 : 2;
				int col = (i % 2 == 0) ? pack(255, 220, 110) : pack(255, 95, 36);
				fillRect((int) ex, (int) ey, (int) ex + sz, (int) ey + sz, col);
			}

			// 28-полосный тонкий золотой спектр поверх пламени во время баттла
			if (phase == Room6.PHASE_BATTLE) {
				for (int i = 0; i < eqBars.length; i++) {
					float tgt = (0.22f + 0.55f * Math.abs(Mth.sin(t * (3.8f + (i % 5) * 0.5f) + i * 0.6f)) + kick * 0.45f) * 32f;
					eqBars[i] += (tgt - eqBars[i]) * 0.4f;
					int bh = Math.round(eqBars[i]);
					int bx = 14 + i * 8;
					int col = playerTurn ? pack(110, 230, 255) : pack(255, 214, 90);
					fillRect(bx, H - 5 - bh, bx + 5, H - 5 - bh + 3, col);
				}
			}

			// Пиксельная золотая корона Вадима сверху (слегка дышит в бит!)
			drawCrown(W / 2, 16, kick > 0.5f ? pack(255, 240, 145) : pack(255, 202, 62));
		}

		// 3. Полупрозрачная тёмная плашка в центре для бритвенной читаемости надписи
		for (int y = 34; y < 86; y++) {
			for (int x = 14; x < W - 14; x++) {
				int abgr = pixels[y * W + x];
				int r = ((abgr & 0xFF) * 42) / 100;
				int g = (((abgr >> 8) & 0xFF) * 42) / 100;
				int b = (((abgr >> 16) & 0xFF) * 42) / 100;
				pixels[y * W + x] = 0xFF000000 | (b << 16) | (g << 8) | r;
			}
		}

		// 4. Яркая неоновая рамка по краям Jumbotron
		int frameCol = alert ? pack(255, 28, 48) : (playerTurn ? pack(110, 230, 255) : pack(255, 186, 52));
		fillRect(0, 0, W, 3, frameCol);
		fillRect(0, H - 3, W, H, frameCol);
		fillRect(0, 0, 3, H, frameCol);
		fillRect(W - 3, 0, W, H, frameCol);

		// 5. Текстовый слой под текущую фазу
		if (alert) {
			boolean blink = (animTick / 8) % 2 == 0;
			int c1 = blink ? pack(255, 240, 240) : pack(255, 68, 84);
			drawTextCentered("ВЫЙДЕТ", W / 2, 48, 2, c1, pack(255, 16, 36));
			drawTextCentered("ТОЛЬКО ОДИН", W / 2, 72, 2, pack(255, 118, 128), pack(220, 12, 30));
		} else if (phase == Room6.PHASE_BATTLE && sub != Room6Battle.SUB_NONE) {
			String top = "РАУНД " + Room6BattleClient.roundNum() + "/" + Room6BattleClient.maxRounds()
					+ " · " + Room6BattleClient.teamPts() + " : " + Room6BattleClient.vadimPts();
			String bot;
			if (sub == Room6Battle.SUB_VADIM) bot = "MC ВАДИМ";
			else if (sub == Room6Battle.SUB_PLAYER_TURN) {
				String nm = Room6BattleClient.activeMcName();
				if (nm.length() > 14) nm = nm.substring(0, 14);
				bot = "ХОД: " + nm;
			} else if (sub == Room6Battle.SUB_JUDGING) bot = "СУДЬЯ ДУМАЕТ";
			else if (sub == Room6Battle.SUB_VERDICT) bot = "ВЕРДИКТ";
			else bot = "КЛУБ · ТРОН";
			drawTextCentered(top, W / 2, 48, 2, pack(255, 246, 224), pack(255, 48, 48));
			drawTextCentered(bot, W / 2, 72, 2,
					playerTurn ? pack(130, 240, 255) : pack(255, 214, 96),
					playerTurn ? pack(40, 180, 235) : pack(235, 92, 28));
		} else {
			drawTextCentered("ВАДИМ НА ТРОНЕ", W / 2, 48, 2, pack(255, 248, 234), pack(255, 48, 36));
			drawTextCentered("КЛУБ · ТРОН", W / 2, 72, 2, pack(255, 214, 90), pack(220, 72, 28));
		}
	}

	private static void drawCrown(int cx, int cy, int col) {
		int scale = 2;
		int sx = cx - (CROWN[0].length() * scale) / 2;
		int sy = cy - (CROWN.length * scale) / 2;
		int gem = pack(255, 42, 68);
		for (int ry = 0; ry < CROWN.length; ry++) {
			for (int rx = 0; rx < CROWN[ry].length(); rx++) {
				char ch = CROWN[ry].charAt(rx);
				if (ch == '1') fillRect(sx + rx * scale, sy + ry * scale, sx + (rx + 1) * scale, sy + (ry + 1) * scale, col);
				else if (ry == 3 && rx == 7) fillRect(sx + rx * scale, sy + ry * scale, sx + (rx + 1) * scale, sy + (ry + 1) * scale, gem);
			}
		}
	}

	private static int pack(float r, float g, float b) {
		int ir = Math.max(0, Math.min(255, Math.round(r)));
		int ig = Math.max(0, Math.min(255, Math.round(g)));
		int ib = Math.max(0, Math.min(255, Math.round(b)));
		return 0xFF000000 | (ib << 16) | (ig << 8) | ir;
	}

	private static void fillRect(int x0, int y0, int x1, int y1, int col) {
		int xa = Math.max(0, x0), xb = Math.min(W, x1);
		int ya = Math.max(0, y0), yb = Math.min(H, y1);
		for (int y = ya; y < yb; y++) {
			int row = y * W;
			for (int x = xa; x < xb; x++) pixels[row + x] = col;
		}
	}

	private static void drawTextCentered(String text, int cx, int cy, int scale, int fg, int glow) {
		String up = text.toUpperCase();
		int tw = 0;
		for (int i = 0; i < up.length(); i++) {
			String[] g = FONT.getOrDefault(up.charAt(i), FONT.get(' '));
			tw += (g[0].length() + 1) * scale;
		}
		tw = Math.max(0, tw - scale);
		int sx = cx - tw / 2;
		int sy = cy - (7 * scale) / 2;
		int gr = glow & 0xFF, gg = (glow >> 8) & 0xFF, gb = (glow >> 16) & 0xFF;

		int x = sx;
		for (int i = 0; i < up.length(); i++) {
			String[] g = FONT.getOrDefault(up.charAt(i), FONT.get(' '));
			for (int ry = 0; ry < g.length; ry++) {
				for (int rx = 0; rx < g[ry].length(); rx++) {
					if (g[ry].charAt(rx) != '1') continue;
					for (int dy = -1; dy <= scale; dy++) {
						int py = sy + ry * scale + dy;
						if (py < 0 || py >= H) continue;
						for (int dx = -1; dx <= scale; dx++) {
							int px = x + rx * scale + dx;
							if (px < 0 || px >= W) continue;
							int old = pixels[py * W + px];
							int nr = Math.min(255, (old & 0xFF) + gr / 3);
							int ng = Math.min(255, ((old >> 8) & 0xFF) + gg / 3);
							int nb = Math.min(255, ((old >> 16) & 0xFF) + gb / 3);
							pixels[py * W + px] = 0xFF000000 | (nb << 16) | (ng << 8) | nr;
						}
					}
				}
			}
			x += (g[0].length() + 1) * scale;
		}
		x = sx;
		for (int i = 0; i < up.length(); i++) {
			String[] g = FONT.getOrDefault(up.charAt(i), FONT.get(' '));
			for (int ry = 0; ry < g.length; ry++) {
				for (int rx = 0; rx < g[ry].length(); rx++) {
					if (g[ry].charAt(rx) == '1') {
						fillRect(x + rx * scale, sy + ry * scale, x + (rx + 1) * scale, sy + (ry + 1) * scale, fg);
					}
				}
			}
			x += (g[0].length() + 1) * scale;
		}
	}

	private static boolean upload() {
		if (tex == null) {
			tex = new DynamicTexture(() -> "vadim room6 led", W, H, false) {
				{ sampler = com.mojang.blaze3d.systems.RenderSystem.getSamplerCache()
						.getClampToEdge(com.mojang.blaze3d.textures.FilterMode.LINEAR); }
			};
			Minecraft.getInstance().getTextureManager().register(TEX, tex);
			drawFrame();
			dirty = true;
		}
		if (dirty) {
			NativeImage img = tex.getPixels();
			if (img != null) {
				IntBuffer ib = MemoryUtil.memIntBuffer(img.getPointer(), W * H);
				ib.put(pixels);
				tex.upload();
			}
			dirty = false;
		}
		return tex != null;
	}

	/** WorldRenderEvents.AFTER_ENTITIES: гигантский живой концертный LED-экран (Вариант C) позади трона! */
	public static void render(WorldRenderContext ctx) {
		if (!ClientZone.room6() || !upload()) return;
		Vec3 cam = ctx.worldState().cameraRenderState.pos;
		PoseStack ps = ctx.matrices();
		ps.pushPose();
		ps.translate(CX - cam.x, CY - cam.y, CZ - cam.z);
		ctx.commandQueue().submitCustomGeometry(ps, RenderTypes.entitySolid(TEX), (p, vc) -> {
			Matrix4f m = p.pose();
			int full = 0xF000F0;
			vc.addVertex(m, -HX, -HY, 0f).setColor(255, 255, 255, 255).setUv(0f, 1f).setOverlay(OverlayTexture.NO_OVERLAY).setLight(full).setNormal(p, 0, 0, 1);
			vc.addVertex(m, HX, -HY, 0f).setColor(255, 255, 255, 255).setUv(1f, 1f).setOverlay(OverlayTexture.NO_OVERLAY).setLight(full).setNormal(p, 0, 0, 1);
			vc.addVertex(m, HX, HY, 0f).setColor(255, 255, 255, 255).setUv(1f, 0f).setOverlay(OverlayTexture.NO_OVERLAY).setLight(full).setNormal(p, 0, 0, 1);
			vc.addVertex(m, -HX, HY, 0f).setColor(255, 255, 255, 255).setUv(0f, 0f).setOverlay(OverlayTexture.NO_OVERLAY).setLight(full).setNormal(p, 0, 0, 1);
		});
		ps.popPose();
	}
}
