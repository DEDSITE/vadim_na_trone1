package ru.vadim.client.room;

import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandManager;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.minecraft.ChatFormatting;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.FontDescription;
import net.minecraft.util.Mth;
import org.lwjgl.glfw.GLFW;
import ru.vadim.VadimNaTrone;
import ru.vadim.client.ClientZone;
import ru.vadim.net.HubPayloads;
import ru.vadim.world.Room6;
import ru.vadim.world.Room6Battle;

import java.util.ArrayList;
import java.util.List;

/**
 * Клиент рэп-баттла 3 MC vs Вадим (Комната 6, этап 9в):
 * - Управляет битплеером (99.89 BPM) и записью микрофона в ход игрока (+ запасной SPACE)
 * - Рисует HUD матча до 3 баллов, очередь 3 MC, 4-дольную ритм-полосу, рифмы и вердикт ИИ-судьи
 * - Регистрирует локальные клиентские команды /vadimjudge (ключ никогда не уходит в чат и на сервер!).
 */
public final class Room6BattleClient {
	private static final FontDescription MONO = new FontDescription.Resource(VadimNaTrone.id("pt_mono"));
	private static final FontDescription SANS = new FontDescription.Resource(VadimNaTrone.id("pt_sans"));

	private static int subPhase = Room6Battle.SUB_NONE;
	private static int roundNum = 0;
	private static int teamPts = 0;
	private static int vadimPts = 0;
	private static int subTick = 0;
	private static int subDuration = 1;
	private static int turnIndex = 0;
	private static String activeMcName = "";
	private static boolean yourTurn = false;
	private static String[] roster = new String[0];
	private static String[] rhymes = new String[0];
	private static String vadimLine = "";
	private static int verdictWinner = 0;
	private static String verdictMvp = "";
	private static String verdictWorst = "";
	private static String verdictComment = "";
	private static boolean judgeOnline = false;

	private static int lastRound = -1;
	private static boolean wasYourTurn = false;
	private static boolean spaceWasDown = false;
	private static int localTicks = 0;

	private Room6BattleClient() {}

	public static int subPhase() { return subPhase; }
	public static int roundNum() { return roundNum; }
	public static int teamPts() { return teamPts; }
	public static int vadimPts() { return vadimPts; }
	public static String activeMcName() { return activeMcName; }

	public static void init() {
		Room6Judge.load();
		// При входе на любой сервер (не важно, кто хост!) сообщаем, настроен ли у нас ИИ-судья
		ClientPlayConnectionEvents.JOIN.register((handler, sender, client) -> Room6Judge.announceToServer());
		registerCommands();
	}

	private static void registerCommands() {
		ClientCommandRegistrationCallback.EVENT.register((dispatcher, registryAccess) -> {
			dispatcher.register(ClientCommandManager.literal("vadimjudge")
					.executes(c -> {
						showStatus(c.getSource().getPlayer());
						return 1;
					})
					.then(ClientCommandManager.literal("status").executes(c -> {
						showStatus(c.getSource().getPlayer());
						return 1;
					}))
					.then(ClientCommandManager.literal("key").then(ClientCommandManager.argument("apiKey", StringArgumentType.greedyString()).executes(c -> {
						String k = StringArgumentType.getString(c, "apiKey");
						Room6Judge.setApiKey(k);
						c.getSource().sendFeedback(Component.literal("[ИИ-судья] Ключ сохранён локально! Провайдер: " + Room6Judge.providerName().toUpperCase()
								+ ". Проверь: /vadimjudge test").withStyle(ChatFormatting.GREEN));
						return 1;
					})))
					.then(ClientCommandManager.literal("clear").executes(c -> {
						Room6Judge.setApiKey("");
						c.getSource().sendFeedback(Component.literal("[ИИ-судья] Ключ удалён — включён оффлайн-режим.").withStyle(ChatFormatting.YELLOW));
						return 1;
					}))
					.then(ClientCommandManager.literal("proxy").then(ClientCommandManager.argument("hostPort", StringArgumentType.greedyString()).executes(c -> {
						String p = StringArgumentType.getString(c, "hostPort");
						Room6Judge.setProxy(p);
						c.getSource().sendFeedback(Component.literal("[ИИ-судья] Прокси: "
								+ (Room6Judge.proxySpec().isEmpty() ? "выключен" : Room6Judge.proxySpec())).withStyle(ChatFormatting.AQUA));
						return 1;
					})))
					.then(ClientCommandManager.literal("url").then(ClientCommandManager.argument("endpoint", StringArgumentType.greedyString()).executes(c -> {
						String u = StringArgumentType.getString(c, "endpoint");
						Room6Judge.setCustomUrl(u);
						c.getSource().sendFeedback(Component.literal("[ИИ-судья] URL: "
								+ (Room6Judge.customUrl().isEmpty() ? "по умолчанию" : Room6Judge.customUrl())).withStyle(ChatFormatting.AQUA));
						return 1;
					})))
					.then(ClientCommandManager.literal("mic")
							.executes(c -> {
								List<String> devs = Room6Mic.devices();
								c.getSource().sendFeedback(Component.literal("[Микрофоны] Сейчас: "
										+ (Room6Judge.micName().isEmpty() ? "по умолчанию" : Room6Judge.micName())).withStyle(ChatFormatting.GOLD));
								for (int i = 0; i < devs.size(); i++) {
									c.getSource().sendFeedback(Component.literal("  " + (i + 1) + ". " + devs.get(i)).withStyle(ChatFormatting.GRAY));
								}
								c.getSource().sendFeedback(Component.literal("Выбрать: /vadimjudge mic <номер>").withStyle(ChatFormatting.YELLOW));
								return 1;
							})
							.then(ClientCommandManager.argument("num", IntegerArgumentType.integer(0, 64)).executes(c -> {
								int num = IntegerArgumentType.getInteger(c, "num");
								List<String> devs = Room6Mic.devices();
								if (num == 0) {
									Room6Judge.setMicName("");
									c.getSource().sendFeedback(Component.literal("[Микрофон] Выбран по умолчанию.").withStyle(ChatFormatting.GREEN));
								} else if (num <= devs.size()) {
									Room6Judge.setMicName(devs.get(num - 1));
									c.getSource().sendFeedback(Component.literal("[Микрофон] Выбран: " + devs.get(num - 1)).withStyle(ChatFormatting.GREEN));
								} else {
									c.getSource().sendFeedback(Component.literal("[Микрофон] Нет номера " + num).withStyle(ChatFormatting.RED));
								}
								return 1;
							})))
					.then(ClientCommandManager.literal("test").executes(c -> {
						c.getSource().sendFeedback(Component.literal("[ИИ-судья] Проверяю связь...").withStyle(ChatFormatting.YELLOW));
						Room6Judge.testAsync(msg -> Minecraft.getInstance().execute(() -> {
							var p = Minecraft.getInstance().player;
							if (p != null) p.displayClientMessage(Component.literal("[ИИ-судья] " + msg)
									.withStyle(msg.contains("работает") ? ChatFormatting.GREEN : ChatFormatting.RED), false);
						}));
						return 1;
					})));
		});
	}

	private static void showStatus(net.minecraft.client.player.LocalPlayer p) {
		if (p == null) return;
		p.displayClientMessage(Component.literal("=== ИИ-судья Комнаты 6 ===").withStyle(ChatFormatting.GOLD, ChatFormatting.BOLD), false);
		p.displayClientMessage(Component.literal("Провайдер: " + Room6Judge.providerName().toUpperCase()
				+ (Room6Judge.isReady() ? " (ключ задан)" : " (ключ не задан -> оффлайн)")).withStyle(Room6Judge.isReady() ? ChatFormatting.GREEN : ChatFormatting.YELLOW), false);
		p.displayClientMessage(Component.literal("Прокси: " + (Room6Judge.proxySpec().isEmpty() ? "нет" : Room6Judge.proxySpec())
				+ " | Микрофон: " + (Room6Judge.micName().isEmpty() ? "по умолчанию" : Room6Judge.micName())).withStyle(ChatFormatting.GRAY), false);
		p.displayClientMessage(Component.literal("Команды: /vadimjudge key <ключ> | proxy <host:port|off> | mic | test").withStyle(ChatFormatting.AQUA), false);
	}

	public static void onPacket(HubPayloads.Room6BattleState p) {
		int prevSub = subPhase;
		subPhase = p.subPhase();
		roundNum = p.roundNum();
		teamPts = p.teamPts();
		vadimPts = p.vadimPts();
		subTick = p.subTick();
		subDuration = Math.max(1, p.subDuration());
		turnIndex = p.turnIndex();
		activeMcName = p.activeMcName();
		yourTurn = p.yourTurn();
		roster = p.rosterText().isEmpty() ? new String[0] : p.rosterText().split("\\|");
		rhymes = p.rhymesText().isEmpty() ? new String[0] : p.rhymesText().split("\\|");
		vadimLine = p.vadimLine();
		verdictWinner = p.verdictWinner();
		verdictMvp = p.verdictMvp();
		verdictWorst = p.verdictWorst();
		verdictComment = p.verdictComment();
		judgeOnline = p.judgeOnline();

		if (subPhase == Room6Battle.SUB_COUNTIN && (prevSub != Room6Battle.SUB_COUNTIN || roundNum != lastRound)) {
			lastRound = roundNum;
			Room6BeatPlayer.restart();
		}
		// Старт/стоп записи микрофона ровно на ход ЭТОГО игрока!
		if (yourTurn && !wasYourTurn) {
			Room6Mic.startCapture(roundNum, turnIndex);
		} else if (!yourTurn && wasYourTurn) {
			Room6Mic.finishAndSend();
		}
		wasYourTurn = yourTurn;
		if (subPhase == Room6Battle.SUB_NONE) {
			Room6Mic.abort();
			Room6BeatPlayer.stop();
		}
	}

	public static void tick(Minecraft mc) {
		if (!ClientZone.room6() || mc.player == null || Room6Client.phase() != Room6.PHASE_BATTLE) {
			if (subPhase != Room6Battle.SUB_NONE || Room6Mic.isRecording()) {
				subPhase = Room6Battle.SUB_NONE;
				wasYourTurn = false;
				Room6Mic.abort();
				Room6BeatPlayer.stop();
			}
			return;
		}
		localTicks++;
		if (subPhase != Room6Battle.SUB_NONE) subTick++;

		boolean beatOn = subPhase == Room6Battle.SUB_COUNTIN
				|| subPhase == Room6Battle.SUB_VADIM
				|| subPhase == Room6Battle.SUB_PLAYER_TURN;
		Room6BeatPlayer.setActive(mc, beatOn, subPhase == Room6Battle.SUB_VADIM);

		// Запасная клавиша SPACE в ритм (если у игрока не открылся микрофон)
		if (yourTurn && mc.screen == null) {
			boolean down = GLFW.glfwGetKey(mc.getWindow().handle(), GLFW.GLFW_KEY_SPACE) == GLFW.GLFW_PRESS;
			if (down && !spaceWasDown) Room6Mic.onSpaceTap();
			spaceWasDown = down;
		} else {
			spaceWasDown = false;
		}
	}

	public static void render(GuiGraphics g, DeltaTracker dt) {
		if (!ClientZone.room6() || Room6Client.phase() != Room6.PHASE_BATTLE || subPhase == Room6Battle.SUB_NONE) return;
		Minecraft mc = Minecraft.getInstance();
		if (mc.player == null || mc.options.hideGui) return;
		Font font = mc.font;
		int w = g.guiWidth(), h = g.guiHeight();

		// 1. ВЕРХНЕЕ ТАБЛО СЧЁТА ДО 3 БАЛЛОВ + ОЧЕРЕДЬ 3 MC
		renderScoreboard(g, font, w);

		// 2. ЦЕНТРАЛЬНЫЕ СОБЫТИЯ (ОТCЧЁТ / СУДЬЯ ДУМАЕТ / ВЕРДИКТ / ПОРАЖЕНИЕ)
		if (subPhase == Room6Battle.SUB_COUNTIN) {
			int step = subTick / 12;
			String txt = step == 0 ? "3" : step == 1 ? "2" : step == 2 ? "1" : "ПОГНАЛИ!";
			float sc = step < 3 ? 3.2f : 2.2f;
			int col = step < 3 ? 0xFFFDE047 : 0xFF38BDF8;
			drawCenteredScaled(g, font, sans(txt), w / 2f, h * 0.36f, sc, col);
			return;
		}

		if (subPhase == Room6Battle.SUB_JUDGING) {
			String dots = ".".repeat((localTicks / 8) % 4);
			int bw = 240, bh = 54, bx = (w - bw) / 2, by = (h - bh) / 2 - 18;
			g.fill(bx - 2, by - 2, bx + bw + 2, by + bh + 2, 0xFFEAB308);
			g.fill(bx, by, bx + bw, by + bh, 0xEA120A14);
			drawCenteredScaled(g, font, sans("СУДЬЯ ДУМАЕТ" + dots), w / 2f, by + 13, 1.35f, 0xFFFDE047);
			drawCenteredScaled(g, font, mono(judgeOnline ? "ИИ-судья слушает ваши куплеты" : "Подсчёт очков раунда"),
					w / 2f, by + 35, 0.82f, 0xFFD4C5CE);
			return;
		}

		if (subPhase == Room6Battle.SUB_VERDICT) {
			renderVerdictCard(g, font, w, h, false);
			return;
		}

		if (subPhase == Room6Battle.SUB_DEFEAT) {
			renderVerdictCard(g, font, w, h, true);
			return;
		}

		// 3. НИЖНЯЯ ПАНЕЛЬ БИТА: КУПЛЕТ ВАДИМА ИЛИ ХОД MC
		renderBottomBeatPanel(g, font, w, h);
	}

	private static void renderScoreboard(GuiGraphics g, Font font, int w) {
		int pw = 290, ph = 36, px = (w - pw) / 2, py = 8;
		g.fill(px - 1, py - 1, px + pw + 1, py + ph + 1, 0xCCE02840);
		g.fill(px, py, px + pw, py + ph, 0xDD110A14);

		// Левая часть: КОМАНДА + 3 кружка баллов
		drawScaled(g, font, sans("КОМАНДА"), px + 8, py + 6, 0.85f, 0xFF38BDF8);
		for (int i = 0; i < Room6Battle.WIN_POINTS; i++) {
			int dx = px + 8 + i * 16, dy = py + 20;
			g.fill(dx, dy, dx + 11, dy + 9, i < teamPts ? 0xFF22C55E : 0xFF2B2230);
			g.fill(dx + 1, dy + 1, dx + 10, dy + 8, i < teamPts ? 0xFF4ADE80 : 0xFF18121C);
		}

		// Центр: РАУНД N + статус ИИ-судьи
		drawCenteredScaled(g, font, mono("РАУНД " + roundNum + " · ДО 3"), w / 2f, py + 6, 0.85f, 0xFFFDE047);
		drawCenteredScaled(g, font, mono(judgeOnline ? "ИИ-СУДЬЯ" : "ОФФЛАЙН"), w / 2f, py + 20, 0.72f,
				judgeOnline ? 0xFF4ADE80 : 0xFFFBBF24);

		// Правая часть: ВАДИМ + 3 кружка баллов
		String vLbl = "ВАДИМ";
		drawScaled(g, font, sans(vLbl), px + pw - 8 - font.width(sans(vLbl)) * 0.85f, py + 6, 0.85f, 0xFFFF4B64);
		for (int i = 0; i < Room6Battle.WIN_POINTS; i++) {
			int dx = px + pw - 19 - i * 16, dy = py + 20;
			g.fill(dx, dy, dx + 11, dy + 9, i < vadimPts ? 0xFFDC2626 : 0xFF2B2230);
			g.fill(dx + 1, dy + 1, dx + 10, dy + 8, i < vadimPts ? 0xFFFF4B64 : 0xFF18121C);
		}

		// Очередь MC прямо под табло
		if (roster.length > 0) {
			int rw = Math.min(94, (pw - (roster.length - 1) * 4) / roster.length);
			int totalW = roster.length * rw + (roster.length - 1) * 4;
			int rx = (w - totalW) / 2, ry = py + ph + 4;
			for (int i = 0; i < roster.length; i++) {
				boolean active = subPhase == Room6Battle.SUB_PLAYER_TURN && i == turnIndex;
				boolean done = subPhase == Room6Battle.SUB_PLAYER_TURN && i < turnIndex;
				int border = active ? 0xFF38BDF8 : (done ? 0xFF22C55E : 0xFF3A2940);
				int bg = active ? 0xDD0F2838 : 0xCC120C16;
				g.fill(rx - 1, ry - 1, rx + rw + 1, ry + 15, border);
				g.fill(rx, ry, rx + rw, ry + 14, bg);
				String nm = roster[i];
				if (nm.length() > 11) nm = nm.substring(0, 10) + ".";
				drawCenteredScaled(g, font, mono((active ? "> " : "") + nm), rx + rw / 2f, ry + 4, 0.72f,
						active ? 0xFF9CF3FF : (done ? 0xFF86EFAC : 0xFFB8A6B8));
				rx += rw + 4;
			}
		}
	}

	private static void renderBottomBeatPanel(GuiGraphics g, Font font, int w, int h) {
		int bw = 310, bh = 68, bx = (w - bw) / 2, by = h - bh - 38;
		int border = subPhase == Room6Battle.SUB_VADIM ? 0xFFE02840 : (yourTurn ? 0xFF38BDF8 : 0xFFEAB308);
		g.fill(bx - 1, by - 1, bx + bw + 1, by + bh + 1, border);
		g.fill(bx, by, bx + bw, by + bh, 0xDF100A14);

		if (subPhase == Room6Battle.SUB_VADIM) {
			drawCenteredScaled(g, font, mono("ХОД: MC ВАДИМ"), w / 2f, by + 6, 0.85f, 0xFFFF556E);
			drawCenteredScaled(g, font, sans("«" + vadimLine + "»"), w / 2f, by + 20, 0.92f, 0xFFFFFFFF);
		} else if (subPhase == Room6Battle.SUB_PLAYER_TURN) {
			int lineTick = subTick - Room6Battle.TURN_LEAD_TICKS;
			if (lineTick < 0) {
				String who = yourTurn || activeMcName.equals(Minecraft.getInstance().player.getName().getString())
						? "ПРИГОТОВЬСЯ — ТВОЙ ВЫХОД!" : "СЛЕДУЮЩИЙ MC: " + activeMcName;
				drawCenteredScaled(g, font, sans(who), w / 2f, by + 16, 1.15f, 0xFFFDE047);
			} else {
				int lineIdx = Math.min(3, lineTick / Room6Battle.TICKS_PER_LINE);
				String curRhyme = lineIdx < rhymes.length ? rhymes[lineIdx] : "ФРИСТАЙЛ";
				String nextRhyme = (lineIdx + 1) < rhymes.length ? rhymes[lineIdx + 1] : "ФИНИШ";
				String hdr = yourTurn ? "ТВОЙ ХОД · СТРОКА " + (lineIdx + 1) + "/4"
						: "ЧИТАЕТ: " + activeMcName + " · СТРОКА " + (lineIdx + 1) + "/4";
				drawScaled(g, font, mono(hdr), bx + 8, by + 6, 0.78f, yourTurn ? 0xFF38BDF8 : 0xFFFDE047);

				// Слово-рифма по центру + подсказка следующего
				drawCenteredScaled(g, font, sans("РИФМА: " + curRhyme), w / 2f, by + 19, 1.15f, 0xFFFDE047);
				String nxt = "след: " + nextRhyme;
				drawScaled(g, font, mono(nxt), bx + bw - 8 - font.width(mono(nxt)) * 0.72f, by + 6, 0.72f, 0xFFA594A8);

				// Живой индикатор микрофона (только на своём ходе!)
				if (yourTurn) {
					int mx = bx + 8, my = by + 21, mw = 56, mh = 6;
					g.fill(mx, my, mx + mw, my + mh, 0xFF201826);
					int fill = Math.round(mw * Mth.clamp(Room6Mic.level(), 0f, 1f));
					int mcol = Room6Mic.level() > 0.75f ? 0xFFEF4444 : (Room6Mic.level() > 0.25f ? 0xFF4ADE80 : 0xFF38BDF8);
					g.fill(mx, my, mx + fill, my + mh, mcol);
					if (!Room6Mic.lastError().isEmpty()) {
						drawScaled(g, font, mono("SPACE в 4-ю долю"), mx, my + 8, 0.65f, 0xFFF87171);
					} else {
						drawScaled(g, font, mono("MIC REC"), mx, my + 8, 0.65f, 0xFF4ADE80);
					}
				}
			}
		}

		// 4-дольная ритм-полоса внизу карточки
		int tx = bx + 10, ty = by + bh - 20, tw = bw - 20, th = 12;
		g.fill(tx, ty, tx + tw, ty + th, 0xFF19121F);
		int q = tw / 4;
		// 4-я ударная доля выделена золотым!
		g.fill(tx + q * 3, ty, tx + tw, ty + th, 0x44EAB308);
		for (int i = 1; i < 4; i++) {
			g.fill(tx + q * i, ty, tx + q * i + 1, ty + th, i == 3 ? 0xFFEAB308 : 0xFF3A2D45);
		}
		for (int i = 0; i < 4; i++) {
			drawCenteredScaled(g, font, mono(i == 3 ? "4!" : String.valueOf(i + 1)),
					tx + q * i + q / 2f, ty + 3, 0.72f, i == 3 ? 0xFFFDE047 : 0xFF7B6B85);
		}
		// Бегущий маркер по точному времени бита
		double b = Room6BeatPlayer.barBeat(); // 0..4
		int cx = tx + (int) Math.round((b / 4.0) * (tw - 4));
		g.fill(cx, ty - 1, cx + 4, ty + th + 1, b >= 3.0 ? 0xFFFDE047 : 0xFF38BDF8);
	}

	private static void renderVerdictCard(GuiGraphics g, Font font, int w, int h, boolean matchDefeat) {
		boolean teamWon = !matchDefeat && verdictWinner == 1;
		int bw = 340, bh = 114, bx = (w - bw) / 2, by = (h - bh) / 2 - 10;
		int border = teamWon ? 0xFF22C55E : 0xFFEF4444;
		g.fill(bx - 2, by - 2, bx + bw + 2, by + bh + 2, border);
		g.fill(bx, by, bx + bw, by + bh, teamWon ? 0xEE0B1A12 : 0xEE1B070B);

		if (matchDefeat) {
			drawCenteredScaled(g, font, sans("ВАДИМ ЗАБРАЛ БАТТЛ (" + vadimPts + " : " + teamPts + ")"),
					w / 2f, by + 12, 1.35f, 0xFFFF4B64);
		} else if (teamWon) {
			drawCenteredScaled(g, font, sans("+1 БАЛЛ КОМАНДЕ!   (" + teamPts + " : " + vadimPts + ")"),
					w / 2f, by + 12, 1.35f, 0xFF4ADE80);
		} else {
			drawCenteredScaled(g, font, sans("+1 БАЛЛ ВАДИМУ!   (" + teamPts + " : " + vadimPts + ")"),
					w / 2f, by + 12, 1.35f, 0xFFFF4B64);
		}

		if (teamWon) {
			drawCenteredScaled(g, font, mono("ЛУЧШИЙ MC РАУНДА: " + verdictMvp), w / 2f, by + 36, 0.95f, 0xFFFDE047);
		} else {
			// Точно как просил Дима: крупный прожар слабого игрока!
			String bad = verdictWorst.isEmpty() ? "Кто-то" : verdictWorst;
			drawCenteredScaled(g, font, sans("Игрок " + bad + " оч хуёво сделал"), w / 2f, by + 35, 1.18f, 0xFFFDE047);
		}

		// Комментарий / прожар ИИ-судьи (разбиваем на 2-3 строки аккуратно)
		List<String> wrapped = wrapText(verdictComment, 44);
		float cy = by + 58;
		for (int i = 0; i < Math.min(3, wrapped.size()); i++) {
			drawCenteredScaled(g, font, mono(wrapped.get(i)), w / 2f, cy, 0.82f, 0xFFF0E4E8);
			cy += 13;
		}
	}

	private static List<String> wrapText(String s, int maxChars) {
		List<String> out = new ArrayList<>();
		if (s == null || s.isEmpty()) return out;
		String[] words = s.split("\\s+");
		StringBuilder cur = new StringBuilder();
		for (String word : words) {
			if (cur.length() + word.length() + 1 > maxChars && !cur.isEmpty()) {
				out.add(cur.toString());
				cur.setLength(0);
			}
			if (!cur.isEmpty()) cur.append(' ');
			cur.append(word);
		}
		if (!cur.isEmpty()) out.add(cur.toString());
		return out;
	}

	private static Component mono(String s) { return Component.literal(s).withStyle(st -> st.withFont(MONO)); }
	private static Component sans(String s) { return Component.literal(s).withStyle(st -> st.withFont(SANS)); }

	private static void drawScaled(GuiGraphics g, Font font, Component c, float x, float y, float sc, int col) {
		g.pose().pushMatrix();
		g.pose().translate(x, y);
		g.pose().scale(sc, sc);
		g.drawString(font, c, 0, 0, col, true);
		g.pose().popMatrix();
	}

	private static void drawCenteredScaled(GuiGraphics g, Font font, Component c, float cx, float y, float sc, int col) {
		float w = font.width(c) * sc;
		drawScaled(g, font, c, cx - w / 2f, y, sc, col);
	}
}
