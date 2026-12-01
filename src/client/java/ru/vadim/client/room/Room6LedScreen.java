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
 * Гигантский живой зацикленный концертный LED-экран (Jumbotron 11.4 × 5.4 блоков) позади трона Вадима!
 * Рисуется на 20 FPS в DynamicTexture (256 × 128, FilterMode.LINEAR, полный свет 0xF000F0):
 * - Вращающиеся концертные световые лучи/веер + неоновые волны + парящие боке-огни
 * - Живой 28-полосный эквалайзер с падающими золотыми пиками под 99.89 BPM
 * - Деликатная матричная LED-сетка
 * - Адаптация под фазу: концертная петля «ВАДИМ НА ТРОНЕ · КЛУБ ТРОН» -> живой счёт раунда в баттле -> красный глитч «ВЫЙДЕТ ТОЛЬКО ОДИН»!
 */
public final class Room6LedScreen {
	public static final Identifier TEX = VadimNaTrone.id("dynamic/room6_led");
	private static final int W = 256, H = 128;

	// Центр и полуразмеры экрана в мире (внутри фермового портала позади трона, смотрит на Юг +Z в зал!)
	private static final double CX = Room6Arena.CX + 0.5;
	private static final double CY = Room6Arena.FLOOR + 6.75;
	private static final double CZ = Room6Arena.Z0 + 1.55;
	private static final float HX = 5.45f, HY = 2.75f;

	private static DynamicTexture tex;
	private static final int[] pixels = new int[W * H]; // ABGR для NativeImage
	private static final float[] eqBars = new float[28];
	private static final float[] eqPeaks = new float[28];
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
		FONT.put(' ', new String[]{"000","000","000","000","000","000","000"});
		FONT.put('V', new String[]{"10001","10001","10001","10001","10001","01010","00100"});
		FONT.put('S', new String[]{"01110","10001","10000","01110","00001","10001","01110"});
		FONT.put('M', new String[]{"10001","11011","10101","10101","10001","10001","10001"});
		FONT.put('C', new String[]{"01110","10001","10000","10000","10000","10001","01110"});
	}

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
		boolean vadimTurn = phase == Room6.PHASE_BATTLE && sub == Room6Battle.SUB_VADIM;

		// Ритмический импульс под 99.89 BPM (один постоянный темп!)
		float beat = (t * 99.89f / 60.0f);
		float kick = (float) Math.pow(1.0 - (beat % 1.0), 3.0);

		// Базовая палитра (R, G, B 0..255)
		float pr1, pg1, pb1, pr2, pg2, pb2;
		if (alert) {
			pr1 = 230; pg1 = 18; pb1 = 36;
			pr2 = 90;  pg2 = 4;  pb2 = 14;
		} else if (playerTurn) {
			pr1 = 30;  pg1 = 215; pb1 = 245;
			pr2 = 125; pg2 = 45;  pb2 = 220;
		} else if (vadimTurn) {
			pr1 = 245; pg1 = 36;  pb1 = 68;
			pr2 = 235; pg2 = 165; pb2 = 38;
		} else {
			// Зацикленная клубная концертная тема: фиолет + малиновый неон + золото!
			float shift = 0.5f + 0.5f * Mth.sin(t * 0.45f);
			pr1 = 225 - shift * 95; pg1 = 32 + shift * 55; pb1 = 110 + shift * 135;
			pr2 = 235; pg2 = 162; pb2 = 46;
		}

		// 1. Фон: вращающиеся концертные лучи + синтезаторные волны + LED-матрица!
		for (int y = 0; y < H; y++) {
			float ny = (y - H * 0.58f) / (float) H;
			boolean scanDark = (y & 1) == 1;
			float scanMul = scanDark ? 0.78f : 1.0f;
			// Горизонтальная перспектива (ретро-волны в нижней трети)
			float gridWave = 0f;
			if (!alert && y > 82) {
				float depth = (y - 80) / 48.0f;
				float line = ((1.0f / (depth + 0.12f)) - t * 2.2f);
				if (Math.abs(line - Math.round(line)) < 0.08f) gridWave = 0.35f * depth;
			}
			for (int x = 0; x < W; x++) {
				float nx = (x - W * 0.5f) / (float) W;
				float ang = (float) Math.atan2(ny, nx);
				float dist = Mth.sqrt(nx * nx + ny * ny);

				// Вращающиеся концертные лучи-лопасти из центра сцены
				float ray1 = Mth.sin(ang * 7.0f + t * (alert ? 2.6f : 1.15f));
				float ray2 = Mth.cos(ang * 5.0f - t * 0.78f);
				float beam = Math.max(0f, ray1 * 0.6f + ray2 * 0.4f);
				beam = beam * beam * (alert ? (0.45f + 0.35f * Mth.sin(t * 9f)) : (0.38f + kick * 0.32f));
				float rad = Math.max(0f, 1.0f - dist * 1.15f);

				// Плавные неоновые волны по центру
				float wv = Mth.sin(nx * 10.0f + t * 2.1f) * 0.14f + Mth.cos(nx * 6.0f - t * 1.4f) * 0.08f;
				float ribbon = Math.max(0f, 1.0f - Math.abs(ny + 0.08f - wv) * 14.0f) * (alert ? 0.25f : 0.65f);

				float r = 10f + (pr1 * beam * rad) + (pr2 * ribbon) + pr1 * gridWave;
				float g = 7f  + (pg1 * beam * rad) + (pg2 * ribbon) + pg1 * gridWave;
				float b = 16f + (pb1 * beam * rad) + (pb2 * ribbon) + pb1 * gridWave;

				// Сбой VHS-помех в фазе «ВЫЙДЕТ ТОЛЬКО ОДИН»
				if (alert && ((animTick + y * 3) % 29 == 0)) {
					r += 65f; g += 8f; b += 12f;
				}
				r *= scanMul; g *= scanMul; b *= scanMul;
				pixels[y * W + x] = pack(r, g, b);
			}
		}

		// 2. Парящие концертные боке-огни
		if (!alert) {
			for (int i = 0; i < 16; i++) {
				float bx = ((i * 53.7f + Mth.sin(t * 0.6f + i) * 18f) % W + W) % W;
				float by = ((H - ((t * (14f + (i % 5) * 4f) + i * 29f) % (H + 16))) + H) % H;
				int rad = (i % 3 == 0) ? 3 : 2;
				int col = (i % 3 == 0) ? pack(255, 220, 120) : (i % 3 == 1 ? pack(255, 70, 130) : pack(90, 230, 255));
				drawGlowDot((int) bx, (int) by, rad, col);
			}
		}

		// 3. Живой 28-полосный концертный эквалайзер в нижней части
		if (!alert) {
			for (int i = 0; i < eqBars.length; i++) {
				float centerBoost = 1.0f - Math.abs(i - 13.5f) / 16.0f;
				float target = (0.18f + 0.55f * Math.abs(Mth.sin(t * (3.2f + (i % 5) * 0.55f) + i * 0.62f))
						+ kick * 0.42f * centerBoost) * 44f;
				eqBars[i] += (target - eqBars[i]) * 0.38f;
				if (eqBars[i] > eqPeaks[i]) eqPeaks[i] = eqBars[i];
				else eqPeaks[i] = Math.max(eqBars[i], eqPeaks[i] - 0.65f);

				int bx0 = 14 + i * 8;
				int bh = Math.min(48, Math.round(eqBars[i]));
				for (int yy = 0; yy < bh; yy += 3) {
					float ratio = yy / 48.0f;
					int col = (i % 2 == 0)
							? pack(pr1 * (0.65f + 0.35f * ratio), pg1 + ratio * 90f, pb1)
							: pack(pr2, pg2 * (0.65f + 0.35f * ratio), pb2 + ratio * 70f);
					fillRect(bx0, H - 7 - yy - 2, bx0 + 6, H - 7 - yy, col);
				}
				int py = H - 7 - Math.min(50, Math.round(eqPeaks[i]));
				fillRect(bx0, py - 2, bx0 + 6, py, pack(255, 245, 200));
			}
		}

		// 4. Полупрозрачная тёмная лента в центре под логотип (для супер-читаемости!)
		for (int y = 26; y < 80; y++) {
			for (int x = 14; x < W - 14; x++) {
				int abgr = pixels[y * W + x];
				int r = (abgr & 0xFF) >> 1;
				int g = ((abgr >> 8) & 0xFF) >> 1;
				int b = ((abgr >> 16) & 0xFF) >> 1;
				pixels[y * W + x] = 0xFF000000 | (b << 16) | (g << 8) | r;
			}
		}

		// 5. Неоновая рамка по периметру Jumbotron-экрана
		int frameCol = alert ? pack(245, 32, 54) : (playerTurn ? pack(48, 220, 245) : pack(242, 185, 68));
		fillRect(0, 0, W, 3, frameCol);
		fillRect(0, H - 3, W, H, frameCol);
		fillRect(0, 0, 3, H, frameCol);
		fillRect(W - 3, 0, W, H, frameCol);

		// 6. Текстовый слой (динамический под текущую фазу!)
		if (alert) {
			boolean blink = (animTick / 10) % 2 == 0;
			int c1 = blink ? pack(255, 230, 232) : pack(255, 85, 100);
			drawTextCentered("ВЫЙДЕТ", W / 2, 42, 2, c1, pack(255, 20, 42));
			drawTextCentered("ТОЛЬКО ОДИН", W / 2, 66, 2, pack(255, 120, 134), pack(210, 14, 34));
		} else if (phase == Room6.PHASE_BATTLE && sub != Room6Battle.SUB_NONE) {
			String top = "РАУНД " + Room6BattleClient.roundNum() + " · " + Room6BattleClient.teamPts() + " : " + Room6BattleClient.vadimPts();
			String bot = sub == Room6Battle.SUB_VADIM ? "MC ВАДИМ"
					: sub == Room6Battle.SUB_JUDGING ? "СУДЬЯ ДУМАЕТ"
					: sub == Room6Battle.SUB_VERDICT ? "ВЕРДИКТ"
					: "КЛУБ · ТРОН";
			drawTextCentered(top, W / 2, 42, 2, pack(255, 248, 232), pack(255, 42, 84));
			drawTextCentered(bot, W / 2, 66, 2, playerTurn ? pack(140, 244, 255) : pack(255, 224, 136),
					playerTurn ? pack(30, 180, 220) : pack(220, 110, 30));
		} else {
			drawTextCentered("ВАДИМ НА ТРОНЕ", W / 2, 42, 2, pack(255, 248, 240), pack(245, 36, 90));
			drawTextCentered("КЛУБ · ТРОН", W / 2, 66, 2, pack(255, 224, 138), pack(185, 65, 230));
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

	private static void drawGlowDot(int cx, int cy, int r, int col) {
		int cr = col & 0xFF, cg = (col >> 8) & 0xFF, cb = (col >> 16) & 0xFF;
		for (int dy = -r; dy <= r; dy++) {
			int y = cy + dy;
			if (y < 0 || y >= H) continue;
			for (int dx = -r; dx <= r; dx++) {
				int x = cx + dx;
				if (x < 0 || x >= W) continue;
				int d2 = dx * dx + dy * dy;
				if (d2 > r * r) continue;
				int old = pixels[y * W + x];
				float k = 1.0f - (float) d2 / (r * r + 1f);
				int nr = Math.min(255, (old & 0xFF) + Math.round(cr * k * 0.6f));
				int ng = Math.min(255, ((old >> 8) & 0xFF) + Math.round(cg * k * 0.6f));
				int nb = Math.min(255, ((old >> 16) & 0xFF) + Math.round(cb * k * 0.6f));
				pixels[y * W + x] = 0xFF000000 | (nb << 16) | (ng << 8) | nr;
			}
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

		// Свечение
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
		// Чёткое ядро букв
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

	/** WorldRenderEvents.AFTER_ENTITIES: гигантский живой концертный LED-экран позади трона! */
	public static void render(WorldRenderContext ctx) {
		if (!ClientZone.room6() || !upload()) return;
		Vec3 cam = ctx.worldState().cameraRenderState.pos;
		PoseStack ps = ctx.matrices();
		ps.pushPose();
		ps.translate(CX - cam.x, CY - cam.y, CZ - cam.z);
		ctx.commandQueue().submitCustomGeometry(ps, RenderTypes.entitySolid(TEX), (p, vc) -> {
			Matrix4f m = p.pose();
			int full = 0xF000F0;
			// Смотрит на +Z (в зал): обход против часовой со стороны зрителя
			vc.addVertex(m, -HX, -HY, 0f).setColor(255, 255, 255, 255).setUv(0f, 1f).setOverlay(OverlayTexture.NO_OVERLAY).setLight(full).setNormal(p, 0, 0, 1);
			vc.addVertex(m, HX, -HY, 0f).setColor(255, 255, 255, 255).setUv(1f, 1f).setOverlay(OverlayTexture.NO_OVERLAY).setLight(full).setNormal(p, 0, 0, 1);
			vc.addVertex(m, HX, HY, 0f).setColor(255, 255, 255, 255).setUv(1f, 0f).setOverlay(OverlayTexture.NO_OVERLAY).setLight(full).setNormal(p, 0, 0, 1);
			vc.addVertex(m, -HX, HY, 0f).setColor(255, 255, 255, 255).setUv(0f, 0f).setOverlay(OverlayTexture.NO_OVERLAY).setLight(full).setNormal(p, 0, 0, 1);
		});
		ps.popPose();
	}
}
