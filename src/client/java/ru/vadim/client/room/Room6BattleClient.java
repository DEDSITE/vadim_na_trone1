package ru.vadim.client.room;

import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandManager;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.ChatFormatting;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.FontDescription;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.resources.Identifier;
import net.minecraft.util.Mth;
import org.lwjgl.glfw.GLFW;
import ru.vadim.VadimNaTrone;
import ru.vadim.client.ClientZone;
import ru.vadim.net.HubPayloads;
import ru.vadim.world.Room6;
import ru.vadim.world.Room6Battle;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;

/**
 * Клиент рэп-баттла 2–3 MC vs MC Вадим в Комнате 6 (1-в-1 в стиле ShowHud из FreestyleBattle!):
 * - Кинематографические полосы, иней по углам при COLD, заставка VS + 3..2..1
 * - Общий хедер со ВСЕМИ участниками (Дима + Андрей [+ Саня] VS MC ВАДИМ · Раунд X/3 · счёт)
 * - Нижняя 5-строчная караоке-сетка: 4 клетки долей, прыгающий золотой шарик (ball.png), цветные
 *   рифмовые пары (по 4 рифмы каждому MC), бейджи имён всех игроков, оценки COLD / ХОЛОДНО / ПРОХЛАДНО / МИМО
 * - Фирменный пиксельный термометр справа (thermo.png + cold.png + hot.png + icicles.png)
 * - Живой локальный Vosk (Room6Vosk) + летающие попапы оценок (FLIES) + карточка «ИГРОК <НИК> ОЧ ХУЁВО СДЕЛАЛ».
 */
public final class Room6BattleClient {
	private static final FontDescription MONO = new FontDescription.Resource(VadimNaTrone.id("pt_mono"));
	private static final FontDescription SANS = new FontDescription.Resource(VadimNaTrone.id("pt_sans"));

	// Оригинальные пиксель-арт спрайты из референса FreestyleBattle!
	private static final Identifier TEX_BALL = VadimNaTrone.id("textures/gui/r6/ball.png");
	private static final Identifier TEX_COLD = VadimNaTrone.id("textures/gui/r6/cold.png");
	private static final Identifier TEX_HOT = VadimNaTrone.id("textures/gui/r6/hot.png");
	private static final Identifier TEX_THERMO = VadimNaTrone.id("textures/gui/r6/thermo.png");
	private static final Identifier TEX_ICICLES = VadimNaTrone.id("textures/gui/r6/icicles.png");
	private static final Identifier TEX_FROST = VadimNaTrone.id("textures/gui/r6/frost_corner.png");

	// Фирменная палитра ShowHud из FreestyleBattle
	private static final int COL_PANEL = 0xF2101018;
	private static final int COL_EDGE = 0xFF3C4058;
	private static final int COL_CELL = 0xFF1C1E2A;
	private static final int COL_CELL_ON = 0xFF2B3046;
	private static final int COL_INK = 0xFF15151C;
	private static final int COL_GOLD = 0xFFFFD65A;
	private static final int COL_MOB = 0xFFFF9A3C;
	private static final int COL_MOB_PLATE = 0xFFFFB37A;
	private static final int COL_PLAYER = 0xFF6EE6FF;
	private static final int COL_PARTNER = 0xFF8C9CFF;
	private static final int COL_PARTNER2 = 0xFF7CE0B0;
	private static final int COL_ICE = 0xFFBDF3FF;
	private static final int COL_RED = 0xFFFF4A4A;
	private static final int[] RHYME_COLS = {0xFFFF7F6E, 0xFF6EC6FF, 0xFF7CE0B0, 0xFFFFD45A, 0xFFB58CFF};

	private static int subPhase = Room6Battle.SUB_NONE;
	private static int roundNum = 0;
	private static int maxRounds = Room6Battle.MAX_ROUNDS;
	private static int teamPts = 0;
	private static int vadimPts = 0;
	private static int subTick = 0;
	private static int subDuration = 1;
	private static int turnIndex = 0;
	private static String activeMcName = "";
	private static boolean yourTurn = false;
	private static String[] roster = new String[0];
	private static String[] vadimLines = new String[0];
	private static String[][] allRhymes = new String[0][0];
	private static int[][] grades = new int[0][0];
	private static float targetAcc = 0.33f;
	private static float shownAcc = 0.33f;

	private static int verdictWinner = 0;
	private static String verdictMvp = "";
	private static String verdictWorst = "";
	private static String verdictComment = "";
	private static boolean judgeOnline = false;

	private static int lastRound = -1;
	private static boolean wasYourTurn = false;
	private static boolean spaceWasDown = false;
	private static int localTicks = 0;
	private static long lastFrameNanos = 0L;

	private record Fly(String text, int color, boolean coldIcon, long bornNano) {}
	private static final List<Fly> FLIES = new ArrayList<>();

	private record TapeRow(boolean mob, int mcIdx, int lineIdx, String ownerTag, int ownerCol,
						   String vadimText, String rhymeWord, int rhymeCol, int grade) {}

	private Room6BattleClient() {}

	public static int subPhase() { return subPhase; }
	public static int roundNum() { return roundNum; }
	public static int teamPts() { return teamPts; }
	public static int vadimPts() { return vadimPts; }
	public static String activeMcName() { return activeMcName; }

	public static void init() {
		Room6Judge.load();
		ClientPlayConnectionEvents.JOIN.register((handler, sender, client) -> Room6Judge.announceToServer());
		registerCommands();
	}

	private static void registerCommands() {
		ClientCommandRegistrationCallback.EVENT.register((dispatcher, registryAccess) -> {
			dispatcher.register(ClientCommandManager.literal("vadimjudge")
					.executes(c -> { showStatus(c.getSource().getPlayer()); return 1; })
					.then(ClientCommandManager.literal("status").executes(c -> { showStatus(c.getSource().getPlayer()); return 1; }))
					.then(ClientCommandManager.literal("key").then(ClientCommandManager.argument("apiKey", StringArgumentType.greedyString()).executes(c -> {
						Room6Judge.setApiKey(StringArgumentType.getString(c, "apiKey"));
						c.getSource().sendFeedback(Component.literal("[ИИ-судья] Ключ сохранён! Провайдер: "
								+ Room6Judge.providerName().toUpperCase()).withStyle(ChatFormatting.GREEN));
						return 1;
					})))
					.then(ClientCommandManager.literal("clear").executes(c -> {
						Room6Judge.setApiKey("");
						c.getSource().sendFeedback(Component.literal("[ИИ-судья] Ключ удалён — работает локальный Vosk.").withStyle(ChatFormatting.YELLOW));
						return 1;
					}))
					.then(ClientCommandManager.literal("proxy").then(ClientCommandManager.argument("hostPort", StringArgumentType.greedyString()).executes(c -> {
						Room6Judge.setProxy(StringArgumentType.getString(c, "hostPort"));
						c.getSource().sendFeedback(Component.literal("[ИИ-судья] Прокси: "
								+ (Room6Judge.proxySpec().isEmpty() ? "выключен" : Room6Judge.proxySpec())).withStyle(ChatFormatting.AQUA));
						return 1;
					})))
					.then(ClientCommandManager.literal("url").then(ClientCommandManager.argument("endpoint", StringArgumentType.greedyString()).executes(c -> {
						Room6Judge.setCustomUrl(StringArgumentType.getString(c, "endpoint"));
						c.getSource().sendFeedback(Component.literal("[ИИ-судья] URL обновлён.").withStyle(ChatFormatting.AQUA));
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
		p.displayClientMessage(Component.literal("=== Комната 6 · Vosk & ИИ-судья ===").withStyle(ChatFormatting.GOLD, ChatFormatting.BOLD), false);
		p.displayClientMessage(Component.literal("Локальный Vosk (русский): "
				+ (Room6Vosk.isReady() ? "ГОТОВ" : (Room6Vosk.isLoading() ? "загружается..." : "выкл (" + Room6Vosk.error() + ")")))
				.withStyle(Room6Vosk.isReady() ? ChatFormatting.GREEN : ChatFormatting.YELLOW), false);
		p.displayClientMessage(Component.literal("Микрофон: " + (Room6Judge.micName().isEmpty() ? "по умолчанию" : Room6Judge.micName())
				+ " | Доп. ИИ-судья: " + (Room6Judge.isReady() ? Room6Judge.providerName().toUpperCase() : "не задан"))
				.withStyle(ChatFormatting.GRAY), false);
	}

	/** Вызывается из Room6Mic мгновенно, как только локальный Vosk или SPACE оценил строку! */
	public static void onLocalLineGraded(int rNum, int tIdx, int lineIdx, int grade, String heardWord) {
		if (rNum != roundNum) return;
		if (tIdx >= 0 && tIdx < grades.length && lineIdx >= 0 && lineIdx < 4) {
			if (grades[tIdx][lineIdx] < grade || grades[tIdx][lineIdx] == Room6Battle.GRADE_NONE) {
				grades[tIdx][lineIdx] = grade;
				spawnFly(grade);
			}
		}
		if (ClientPlayNetworking.canSend(HubPayloads.Room6LineGrade.TYPE)) {
			ClientPlayNetworking.send(new HubPayloads.Room6LineGrade(rNum, tIdx, lineIdx, grade, heardWord));
		}
	}

	private static void spawnFly(int grade) {
		String lbl = gradeLabel(grade);
		int col = gradeColor(grade);
		boolean cold = grade >= Room6Battle.GRADE_GOOD;
		FLIES.add(new Fly(lbl, col, cold, System.nanoTime()));
		if (FLIES.size() > 6) FLIES.remove(0);
	}

	public static void onPacket(HubPayloads.Room6BattleState p) {
		int prevSub = subPhase;
		int[][] prevGrades = grades;

		subPhase = p.subPhase();
		roundNum = p.roundNum();
		maxRounds = Math.max(1, p.maxRounds());
		teamPts = p.teamPts();
		vadimPts = p.vadimPts();
		subTick = p.subTick();
		subDuration = Math.max(1, p.subDuration());
		turnIndex = p.turnIndex();
		activeMcName = p.activeMcName();
		yourTurn = p.yourTurn();
		roster = p.rosterText().isEmpty() ? new String[0] : p.rosterText().split("\\|");
		vadimLines = p.vadimVerseText().isEmpty() ? new String[0] : p.vadimVerseText().split("\\|");

		// Разбираем все 4 рифмы каждого участника
		if (p.allRhymesText().isEmpty()) {
			allRhymes = new String[0][0];
		} else {
			String[] perMc = p.allRhymesText().split("\\|");
			allRhymes = new String[perMc.length][4];
			for (int i = 0; i < perMc.length; i++) {
				String[] w = perMc[i].split(",");
				for (int j = 0; j < 4; j++) allRhymes[i][j] = j < w.length ? w[j] : "";
			}
		}

		// Разбираем оценки всех строк всех участников и ловим новые оценки напарников для FLIES!
		if (p.gradesText().isEmpty()) {
			grades = new int[roster.length][4];
		} else {
			String[] perMc = p.gradesText().split("\\|");
			grades = new int[perMc.length][4];
			for (int i = 0; i < perMc.length; i++) {
				String[] gs = perMc[i].split(",");
				for (int j = 0; j < 4; j++) {
					int val = 0;
					if (j < gs.length && !gs[j].isEmpty()) {
						try { val = Integer.parseInt(gs[j]); } catch (NumberFormatException ignored) {}
					}
					grades[i][j] = val;
					int old = (i < prevGrades.length && j < prevGrades[i].length) ? prevGrades[i][j] : 0;
					if (val > 0 && old == 0 && !yourTurn) spawnFly(val);
				}
			}
		}

		targetAcc = Mth.clamp(p.teamAcc(), 0f, 1f);
		verdictWinner = p.verdictWinner();
		verdictMvp = p.verdictMvp();
		verdictWorst = p.verdictWorst();
		verdictComment = p.verdictComment();
		judgeOnline = p.judgeOnline();

		if (subPhase == Room6Battle.SUB_COUNTIN && (prevSub != Room6Battle.SUB_COUNTIN || roundNum != lastRound)) {
			lastRound = roundNum;
			FLIES.clear();
			shownAcc = 0.33f;
			Room6BeatPlayer.restart();
		}

		// Старт/стоп записи микрофона + Vosk на ход ЭТОГО игрока!
		if (yourTurn && !wasYourTurn) {
			String[] myRhymes = (turnIndex >= 0 && turnIndex < allRhymes.length) ? allRhymes[turnIndex] : new String[4];
			Room6Mic.startCapture(roundNum, turnIndex, myRhymes);
		} else if (!yourTurn && wasYourTurn) {
			Room6Mic.finishAndSend();
		}
		wasYourTurn = yourTurn;

		if (subPhase == Room6Battle.SUB_NONE) {
			Room6Mic.abort();
			Room6BeatPlayer.stop();
			FLIES.clear();
		}
	}

	public static void tick(Minecraft mc) {
		// Предзагружаем локальный русский Vosk сразу при входе в Комнату 6!
		if (ClientZone.room6() && mc.player != null && !Room6Vosk.isReady() && !Room6Vosk.isLoading() && Room6Vosk.error().isEmpty()) {
			Room6Vosk.preloadAsync();
		}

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

		// Запасная клавиша SPACE на 4-ю долю (если микрофон не открылся)
		if (yourTurn && mc.screen == null) {
			boolean down = GLFW.glfwGetKey(mc.getWindow().handle(), GLFW.GLFW_KEY_SPACE) == GLFW.GLFW_PRESS;
			if (down && !spaceWasDown) Room6Mic.onSpaceTap();
			spaceWasDown = down;
		} else {
			spaceWasDown = false;
		}
	}

	// ======================================================================= SHOWHUD РЕНДЕР (1-в-1 FreestyleBattle!)

	public static void render(GuiGraphics g, DeltaTracker dt) {
		if (!ClientZone.room6() || Room6Client.phase() != Room6.PHASE_BATTLE || subPhase == Room6Battle.SUB_NONE) return;
		Minecraft mc = Minecraft.getInstance();
		if (mc.player == null || mc.options.hideGui) return;
		Font font = mc.font;
		int w = g.guiWidth(), h = g.guiHeight();

		long nowNano = System.nanoTime();
		float frameSec = lastFrameNanos == 0L ? 0.016f : Math.min(0.1f, (nowNano - lastFrameNanos) / 1_000_000_000.0f);
		lastFrameNanos = nowNano;
		shownAcc += (targetAcc - shownAcc) * Math.min(1f, frameSec * 4.5f);

		// 1. Кинематографические полосы ShowHud (верх + низ)
		int topBar = Math.max(12, Math.min(20, h / 16));
		int botBar = Math.max(8, Math.min(14, h / 22));
		g.fill(0, 0, w, topBar, 0xFF000000);
		g.fill(0, h - botBar, w, h, 0xFF000000);

		// 2. Иней по углам экрана (frost_corner.png) при высокой точности COLD!
		if (shownAcc > 0.62f && subPhase != Room6Battle.SUB_COUNTIN && subPhase != Room6Battle.SUB_DEFEAT) {
			int frSize = Math.min(84, Math.max(48, w / 8));
			g.blit(RenderPipelines.GUI_TEXTURED, TEX_FROST, 0, topBar, 0f, 0f, frSize, frSize, 64, 64, 64, 64);
		}

		// 3. Заставка VERSUS (первые 24 тика SUB_COUNTIN) + отсчёт 3..2..1
		if (subPhase == Room6Battle.SUB_COUNTIN) {
			if (subTick < 26) {
				renderVersusSplash(g, font, w, h, topBar, botBar);
				return;
			}
			renderHeader(g, font, w, topBar + 4);
			int step = (subTick - 24) / 12;
			String txt = step <= 0 ? "3" : step == 1 ? "2" : step == 2 ? "1" : "ПОГНАЛИ!";
			float sc = step < 3 ? 3.2f : 2.1f;
			drawCenteredScaled(g, font, sans(txt), w / 2f, h * 0.40f, sc, step < 3 ? COL_GOLD : COL_PLAYER);
			return;
		}

		// 4. Общий хедер со ВСЕМИ участниками (Дима + Андрей [+ Саня] VS MC ВАДИМ · Раунд X/3 · Счёт)
		renderHeader(g, font, w, topBar + 4);

		// 5. Центральные фазы: Судья / Вердикт / Поражение
		if (subPhase == Room6Battle.SUB_JUDGING) {
			String dots = ".".repeat((localTicks / 7) % 4);
			renderBadge(g, font, "СУДЬЯ СЧИТАЕТ БАЛЛЫ" + dots, w / 2, topBar + 28, COL_GOLD, COL_GOLD, 1.1f);
			renderThermometer(g, font, w - 42, Math.max(topBar + 36, h / 2 - 64), 120);
			return;
		}
		if (subPhase == Room6Battle.SUB_VERDICT || subPhase == Room6Battle.SUB_DEFEAT) {
			renderVerdictCard(g, font, w, h, subPhase == Room6Battle.SUB_DEFEAT);
			renderThermometer(g, font, w - 42, Math.max(topBar + 36, h / 2 - 64), 120);
			return;
		}

		// 6. Баннер чей сейчас ход (как в ShowHud renderBanner!)
		String bannerTxt;
		int bannerCol;
		if (subPhase == Room6Battle.SUB_VADIM) {
			bannerTxt = "ХОД: MC ВАДИМ (СЛУШАЙТЕ!)";
			bannerCol = COL_MOB;
		} else if (yourTurn) {
			String voskTag = Room6Vosk.isReady() ? " · VOSK" : (Room6Vosk.isLoading() ? " · VOSK..." : " · SPACE");
			bannerTxt = "ТВОЙ ХОД! · ГОВОРИ РИФМУ НА 4-Ю ДОЛЮ" + voskTag;
			bannerCol = COL_PLAYER;
		} else if (subPhase == Room6Battle.SUB_PLAYER_TURN && subTick < Room6Battle.TURN_LEAD_TICKS) {
			bannerTxt = "СЛЕДУЮЩИЙ MC: " + activeMcName + " · ПРИГОТОВЬСЯ!";
			bannerCol = COL_GOLD;
		} else {
			bannerTxt = "ЧИТАЕТ: " + activeMcName;
			bannerCol = COL_PARTNER;
		}
		renderBadge(g, font, bannerTxt, w / 2, topBar + 26, bannerCol, bannerCol, 0.85f);

		// 7. ФИРМЕННАЯ НИЖНЯЯ 5-СТРОЧНАЯ КАРАОКЕ-СЕТКА SHOWHUD (ВСЕ 2–3 MC + ВАДИМ + ШАРИК!)
		int gridRight = renderKaraokeGrid(g, font, w, h, botBar);

		// 8. ФИРМЕННЫЙ ПИКСЕЛЬНЫЙ ТЕРМОМЕТР СПРАВА ОТ СЕТКИ (thermo.png + cold.png + hot.png + icicles.png!)
		int thX = Math.min(w - 42, gridRight + 10);
		int thH = Math.min(130, Math.max(88, h - topBar - botBar - 86));
		int thY = h - botBar - thH - 22;
		renderThermometer(g, font, thX, thY, thH);

		// 9. Улетающие оценки FLIES (COLD! / ХОЛОДНО / МИМО)
		renderFlies(g, font, thX - 10, thY + 14, nowNano);
	}

	private static void renderVersusSplash(GuiGraphics g, Font font, int w, int h, int topBar, int botBar) {
		g.fill(0, topBar, w, h - botBar, 0xAA080810);
		String team = roster.length == 0 ? "КОМАНДА" : String.join(" + ", roster);
		if (team.length() > 26) team = team.substring(0, 26);
		float cy = h * 0.45f;
		drawCenteredScaled(g, font, sans(team), w * 0.27f, cy - 8, 1.35f, COL_PLAYER);
		drawCenteredScaled(g, font, mono(roster.length + " MC · ПО 4 РИФМЫ"), w * 0.27f, cy + 12, 0.78f, 0xFF9EA4C2);

		float pulse = 2.4f + 0.22f * Mth.sin(localTicks * 0.45f);
		drawCenteredScaled(g, font, sans("VS"), w / 2f, cy - 10, pulse, COL_GOLD);

		drawCenteredScaled(g, font, sans("MC ВАДИМ"), w * 0.74f, cy - 8, 1.45f, COL_MOB);
		drawCenteredScaled(g, font, mono("ХОЗЯИН КЛУБА «ТРОН»"), w * 0.74f, cy + 12, 0.78f, 0xFF9EA4C2);

		renderBadge(g, font, "РАУНД " + roundNum + " / " + maxRounds + " · 99.89 BPM · ПО 4 РИФМЫ",
				w / 2, h - botBar - 30, COL_GOLD, COL_GOLD, 0.88f);
	}

	private static void renderHeader(GuiGraphics g, Font font, int w, int y) {
		String myName = Minecraft.getInstance().player != null ? Minecraft.getInstance().player.getName().getString() : "";
		List<Component> parts = new ArrayList<>();
		for (int i = 0; i < roster.length; i++) {
			if (i > 0) parts.add(mono(" + ").withStyle(st -> st.withColor(0xFFFFFF)));
			String nm = roster[i];
			int col = nm.equals(myName) ? 0xC8B278 : (i % 2 == 1 ? 0x8FA8C8 : 0x7CE0B0);
			parts.add(sans(nm).withStyle(st -> st.withColor(col)));
		}
		if (parts.isEmpty()) parts.add(sans("КОМАНДА").withStyle(st -> st.withColor(0xC8B278)));
		parts.add(sans("  VS  ").withStyle(st -> st.withColor(COL_GOLD & 0xFFFFFF)));
		parts.add(sans("MC ВАДИМ").withStyle(st -> st.withColor(COL_MOB & 0xFFFFFF)));
		parts.add(mono("  ·  РАУНД " + roundNum + "/" + maxRounds + "  ·  ").withStyle(st -> st.withColor(0x9499B5)));
		parts.add(sans(teamPts + " : " + vadimPts).withStyle(st -> st.withColor(0xFFFFFF)));

		float sc = 0.85f;
		float totalW = 0f;
		for (Component c : parts) totalW += font.width(c) * sc;
		int bw = Math.round(totalW) + 20;
		int bx = (w - bw) / 2;
		int bh = 17;
		g.fill(bx - 1, y - 1, bx + bw + 1, y + bh + 1, COL_EDGE);
		g.fill(bx, y, bx + bw, y + bh, COL_PANEL);

		float cx = bx + 10;
		for (Component c : parts) {
			drawScaled(g, font, c, cx, y + 4.5f, sc, 0xFFFFFFFF);
			cx += font.width(c) * sc;
		}
	}

	private static int renderKaraokeGrid(GuiGraphics g, Font font, int w, int h, int botBar) {
		String myName = Minecraft.getInstance().player != null ? Minecraft.getInstance().player.getName().getString() : "";

		// Собираем единую ленту всех строк раунда: 4 строки Вадима + 4 строки КАЖДОГО MC!
		List<TapeRow> rows = new ArrayList<>();
		for (int i = 0; i < 4; i++) {
			String line = i < vadimLines.length ? vadimLines[i] : "...";
			String last = extractLastWord(line);
			rows.add(new TapeRow(true, -1, i, "ВАДИМ", COL_MOB, line, last, COL_MOB_PLATE, 0));
		}
		for (int m = 0; m < roster.length; m++) {
			String nm = roster[m];
			boolean me = nm.equals(myName);
			String tag = me ? "ТЫ" : (nm.length() > 7 ? nm.substring(0, 7) : nm);
			int mcCol = me ? COL_PLAYER : (m % 2 == 1 ? COL_PARTNER : COL_PARTNER2);
			for (int j = 0; j < 4; j++) {
				String rw = (m < allRhymes.length && j < allRhymes[m].length) ? allRhymes[m][j] : "РИФМА";
				int gr = (m < grades.length && j < grades[m].length) ? grades[m][j] : 0;
				// 2 рифмовые пары на каждого MC (0-1 и 2-3) со своими фирменными цветами RHYME_COLS!
				int pairColor = RHYME_COLS[(m * 2 + (j / 2)) % RHYME_COLS.length];
				rows.add(new TapeRow(false, m, j, tag, mcCol, "", rw, pairColor, gr));
			}
		}

		// Вычисляем текущую активную строку и позицию доли 0..4 внутри неё!
		int activeRow;
		double barBeat;
		if (subPhase == Room6Battle.SUB_VADIM) {
			int li = Math.min(3, subTick / Room6Battle.TICKS_PER_LINE);
			activeRow = li;
			barBeat = ((subTick % Room6Battle.TICKS_PER_LINE) / (double) Room6Battle.TICKS_PER_LINE) * 4.0;
		} else {
			int lt = Math.max(0, subTick - Room6Battle.TURN_LEAD_TICKS);
			int li = Math.min(3, lt / Room6Battle.TICKS_PER_LINE);
			activeRow = 4 + turnIndex * 4 + li;
			if (subTick < Room6Battle.TURN_LEAD_TICKS) {
				barBeat = 0.0;
			} else {
				barBeat = ((lt % Room6Battle.TICKS_PER_LINE) / (double) Room6Battle.TICKS_PER_LINE) * 4.0;
			}
		}
		activeRow = Math.max(0, Math.min(rows.size() - 1, activeRow));

		// Адаптивные размеры под любой GUI Scale (от 320px до 640px+)
		int visible = 5;
		int rowH = 18;
		int gap = 3;
		int tagW = 46;
		int cellsW = Math.min(170, Math.max(108, w - 210));
		int wordW = Math.min(92, Math.max(66, (w - 170) / 4));
		int gradeW = 50;
		int gridW = tagW + 4 + cellsW + 4 + wordW + 4 + gradeW;
		int gx = Math.max(8, (w - gridW - 46) / 2);
		int gridH = visible * rowH + (visible - 1) * gap;
		int gy = h - botBar - gridH - 12;

		// Фон и рамка сетки (точные цвета FreestyleBattle!)
		g.fill(gx - 6, gy - 6, gx + gridW + 6, gy + gridH + 6, COL_EDGE);
		g.fill(gx - 5, gy - 5, gx + gridW + 5, gy + gridH + 5, COL_PANEL);

		int startIdx = Math.max(0, Math.min(Math.max(0, rows.size() - visible), activeRow - 1));
		int curCell = Math.min(3, (int) Math.floor(barBeat));
		int cellGap = 2;
		int cellW = (cellsW - cellGap * 3) / 4;

		for (int v = 0; v < visible; v++) {
			int idx = startIdx + v;
			if (idx >= rows.size()) break;
			TapeRow row = rows.get(idx);
			int ry = gy + v * (rowH + gap);
			boolean isAct = idx == activeRow;
			boolean isPast = idx < activeRow;

			// 1. Левый бейдж имени MC (сразу видно ВСЕХ игроков!)
			g.fill(gx, ry, gx + tagW, ry + rowH, row.ownerCol);
			g.fill(gx + 1, ry + 1, gx + tagW - 1, ry + rowH - 1, isAct ? row.ownerCol : COL_CELL);
			drawCenteredFit(g, font, sans(row.ownerTag), gx + tagW / 2f, ry + 5.5f, tagW - 4, 0.72f,
					isAct ? COL_INK : row.ownerCol, !isAct);

			// 2. Средняя зона: текст Вадима или 4 клетки долей бита!
			int cx0 = gx + tagW + 4;
			if (row.mob) {
				g.fill(cx0, ry, cx0 + cellsW, ry + rowH, isAct ? COL_MOB : COL_EDGE);
				g.fill(cx0 + 1, ry + 1, cx0 + cellsW - 1, ry + rowH - 1, isAct ? 0xFF281C22 : COL_CELL);
				drawFitLeft(g, font, sans(row.vadimText), cx0 + 4, ry + 5.5f, cellsW - 8, 0.72f,
						isAct ? 0xFFFFF4E6 : 0xFF8B8FA8);
			} else {
				for (int c = 0; c < 4; c++) {
					int bx = cx0 + c * (cellW + cellGap);
					boolean lit = isAct && c <= curCell;
					int bCol = (isAct && c == curCell) ? row.ownerCol : (c == 3 ? row.rhymeCol : 0xFF2C3048);
					g.fill(bx, ry, bx + cellW, ry + rowH, bCol);
					g.fill(bx + 1, ry + 1, bx + cellW - 1, ry + rowH - 1, lit ? COL_CELL_ON : COL_CELL);
					String num = c == 3 ? "★" : String.valueOf(c + 1);
					drawCenteredScaled(g, font, mono(num), bx + cellW / 2f, ry + 5.5f, 0.72f,
							lit ? 0xFFFFFFFF : 0xFF555B7A);
				}
			}

			// 3. Цветная табличка целевой рифмы справа (по рифмовым парам!)
			int wx = cx0 + cellsW + 4;
			g.fill(wx, ry, wx + wordW, ry + rowH, row.rhymeCol);
			int plateBg = isAct ? row.rhymeCol : (isPast ? 0xFF222434 : COL_CELL);
			g.fill(wx + 1, ry + 1, wx + wordW - 1, ry + rowH - 1, plateBg);
			int wordCol = isAct ? COL_INK : (isPast ? 0xFF7D829E : row.rhymeCol);
			drawCenteredFit(g, font, sans(row.rhymeWord), wx + wordW / 2f, ry + 5f, wordW - 6, 0.85f, wordCol, !isAct);

			// 4. Правый слот: оценка (COLD / ХОЛОДНО / ПРОХЛАДНО / МИМО) или живой MIC-бар на активной строке!
			int grx = wx + wordW + 4;
			if (row.grade > 0) {
				int gc = gradeColor(row.grade);
				g.fill(grx, ry + 2, grx + gradeW, ry + rowH - 2, gc);
				g.fill(grx + 1, ry + 3, grx + gradeW - 1, ry + rowH - 3, 0xFF161C2C);
				drawCenteredFit(g, font, mono(gradeLabel(row.grade)), grx + gradeW / 2f, ry + 6f, gradeW - 4, 0.65f, gc, true);
			} else if (isAct && !row.mob && yourTurn) {
				g.fill(grx, ry + 4, grx + gradeW, ry + rowH - 4, 0xFF151824);
				int fill = Math.round((gradeW - 2) * Mth.clamp(Room6Mic.level(), 0f, 1f));
				int mc = Room6Mic.level() > 0.75f ? COL_RED : (Room6Mic.level() > 0.22f ? 0xFF4ADE80 : COL_PLAYER);
				g.fill(grx + 1, ry + 5, grx + 1 + fill, ry + rowH - 5, mc);
				String lbl = Room6Mic.lastError().isEmpty() ? "MIC" : "SPACE";
				drawCenteredScaled(g, font, mono(lbl), grx + gradeW / 2f, ry + 6f, 0.62f, 0xFFFFFFFF);
			}

			// 5. ПРЫГАЮЩИЙ ЗОЛОТОЙ КАРАОКЕ-ШАРИК (ball.png) ПО ПАРАБОЛЕ РОВНО В 99.89 BPM!
			if (isAct && !row.mob && subTick >= Room6Battle.TURN_LEAD_TICKS) {
				int seg = Math.min(3, (int) Math.floor(barBeat));
				double p = barBeat - seg;
				float x0 = cx0 + seg * (cellW + cellGap) + cellW / 2f;
				float x1 = seg < 3 ? (cx0 + (seg + 1) * (cellW + cellGap) + cellW / 2f) : (wx + wordW / 2f);
				float bx = (float) (x0 + (x1 - x0) * p);
				float arc = (float) (Math.sin(p * Math.PI) * 14.0);
				int ballSz = 12;
				int drawX = Math.round(bx - ballSz / 2f);
				int drawY = Math.round(ry - 5 - arc - ballSz / 2f);
				g.blit(RenderPipelines.GUI_TEXTURED, TEX_BALL, drawX, drawY, 0f, 0f, ballSz, ballSz, 16, 16, 16, 16);
			}
		}

		// Подсказка услышанного Vosk слова прямо под сеткой (для удобства тестирования!)
		if (yourTurn && !Room6Mic.lastHeardWord().isEmpty()) {
			drawScaled(g, font, mono("слышу: " + Room6Mic.lastHeardWord()), gx, gy + gridH + 7, 0.65f, 0xFF8BE9FD);
		}
		return gx + gridW + 6;
	}

	private static void renderThermometer(GuiGraphics g, Font font, int x, int y, int h) {
		int cardW = 34;
		int border = shownAcc > 0.62f ? COL_PLAYER : (shownAcc < 0.35f ? COL_RED : COL_EDGE);
		g.fill(x - 1, y - 16, x + cardW + 1, y + h + 28, border);
		g.fill(x, y - 15, x + cardW, y + h + 27, COL_PANEL);

		// Иконки COLD сверху и HOT снизу (оригиналы 32×32!)
		g.blit(RenderPipelines.GUI_TEXTURED, TEX_COLD, x + (cardW - 14) / 2, y - 13, 0f, 0f, 14, 14, 32, 32, 32, 32);
		g.blit(RenderPipelines.GUI_TEXTURED, TEX_HOT, x + (cardW - 14) / 2, y + h + 2, 0f, 0f, 14, 14, 32, 32, 32, 32);

		// Внутренний столбик термометра (растёт вверх к COLD при хороших попаданиях!)
		int tubeX = x + 13, tubeY = y + 6, tubeW = 7, tubeH = h - 18;
		g.fill(tubeX, tubeY, tubeX + tubeW, tubeY + tubeH, 0xFF141622);
		int fillH = Math.max(6, Math.round(tubeH * Mth.clamp(shownAcc, 0.05f, 1.0f)));
		int col = shownAcc > 0.65f ? COL_ICE : (shownAcc > 0.38f ? COL_GOLD : COL_RED);
		g.fill(tubeX, tubeY + tubeH - fillH, tubeX + tubeW, tubeY + tubeH, col);
		// Колба снизу
		g.fill(x + 11, y + h - 13, x + 22, y + h - 4, col);

		// Пиксельный контур термометра (thermo.png 24×128)
		g.blit(RenderPipelines.GUI_TEXTURED, TEX_THERMO, x + 6, y + 2, 0f, 0f, 22, h - 2, 24, 128, 24, 128);

		// Сосульки (icicles.png) поверх карточки, когда разносим Вадима!
		if (shownAcc > 0.65f) {
			g.blit(RenderPipelines.GUI_TEXTURED, TEX_ICICLES, x, y - 16, 0f, 0f, cardW, 9, 64, 16, 64, 16);
		}

		// Температура (+40° .. −273°)
		int deg = Math.round(40f - shownAcc * 313f);
		String dTxt = (deg > 0 ? "+" : "") + deg + "°";
		drawCenteredScaled(g, font, mono(dTxt), x + cardW / 2f, y + h + 18, 0.72f, col);
	}

	private static void renderFlies(GuiGraphics g, Font font, int x, int baseY, long nowNano) {
		Iterator<Fly> it = FLIES.iterator();
		while (it.hasNext()) {
			Fly f = it.next();
			float age = (nowNano - f.bornNano) / 900_000_000.0f;
			if (age >= 1.0f) { it.remove(); continue; }
			int alpha = Math.max(12, Math.min(255, Math.round((1.0f - age) * 255f)));
			int dy = Math.round(age * 28f);
			int col = (alpha << 24) | (f.color & 0xFFFFFF);
			Identifier icon = f.coldIcon ? TEX_COLD : TEX_HOT;
			g.blit(RenderPipelines.GUI_TEXTURED, icon, x - 34, baseY - dy - 2, 0f, 0f, 11, 11, 32, 32, 32, 32);
			drawScaled(g, font, sans(f.text), x - 20, baseY - dy, 0.85f, col);
		}
	}

	private static void renderVerdictCard(GuiGraphics g, Font font, int w, int h, boolean matchDefeat) {
		boolean teamWon = !matchDefeat && verdictWinner == 1;
		int bw = Math.min(340, w - 70), bh = 112;
		int bx = (w - bw) / 2 - 14, by = (h - bh) / 2 - 6;
		int border = teamWon ? COL_PLAYER : COL_RED;
		g.fill(bx - 2, by - 2, bx + bw + 2, by + bh + 2, border);
		g.fill(bx, by, bx + bw, by + bh, COL_PANEL);

		String title = matchDefeat
				? "ВАДИМ ЗАБРАЛ БАТТЛ (" + vadimPts + " : " + teamPts + ")"
				: (teamWon ? "РАУНД ЗА ВАМИ! (+1)" : "ВАДИМ ЗАБРАЛ РАУНД");
		drawCenteredScaled(g, font, sans(title), bx + bw / 2f, by + 11, 1.32f, teamWon ? COL_ICE : COL_RED);

		if (teamWon) {
			int deg = Math.round(40f - shownAcc * 313f);
			drawCenteredScaled(g, font, mono("СЧЁТ " + teamPts + " : " + vadimPts + "  ·  " + deg + "°  ·  MVP: " + verdictMvp),
					bx + bw / 2f, by + 35, 0.85f, COL_GOLD);
		} else {
			// Точно как просил Дима — яркая плашка с прожаркой худшего игрока!
			g.fill(bx + 12, by + 31, bx + bw - 12, by + 51, 0xFF3E1018);
			g.fill(bx + 12, by + 31, bx + bw - 12, by + 32, COL_RED);
			g.fill(bx + 12, by + 50, bx + bw - 12, by + 51, COL_RED);
			String bad = verdictWorst.isEmpty() ? "Кто-то" : verdictWorst;
			drawCenteredFit(g, font, sans("ИГРОК " + bad.toUpperCase() + " ОЧ ХУЁВО СДЕЛАЛ!"),
					bx + bw / 2f, by + 36, bw - 32, 1.05f, 0xFFFFFFFF, true);
		}

		List<String> wrapped = wrapText(verdictComment, 44);
		float cy = by + 60;
		for (int i = 0; i < Math.min(3, wrapped.size()); i++) {
			drawCenteredFit(g, font, mono(wrapped.get(i)), bx + bw / 2f, cy, bw - 24, 0.78f,
					teamWon ? 0xFFDCE6F8 : 0xFFFFB2B8, true);
			cy += 13;
		}
	}

	private static void renderBadge(GuiGraphics g, Font font, String txt, int cx, int y, int border, int col, float sc) {
		Component c = sans(txt);
		int bw = Math.round(font.width(c) * sc) + 18;
		int bh = 16;
		int bx = cx - bw / 2;
		g.fill(bx - 1, y - 1, bx + bw + 1, y + bh + 1, border);
		g.fill(bx, y, bx + bw, y + bh, COL_PANEL);
		drawCenteredScaled(g, font, c, cx, y + 4.5f, sc, col);
	}

	private static String gradeLabel(int g) {
		return switch (g) {
			case Room6Battle.GRADE_COLD -> "COLD!";
			case Room6Battle.GRADE_GOOD -> "ХОЛОДНО";
			case Room6Battle.GRADE_OK -> "ПРОХЛАДНО";
			default -> "МИМО";
		};
	}

	private static int gradeColor(int g) {
		return switch (g) {
			case Room6Battle.GRADE_COLD -> COL_ICE;
			case Room6Battle.GRADE_GOOD -> COL_PLAYER;
			case Room6Battle.GRADE_OK -> COL_GOLD;
			default -> COL_RED;
		};
	}

	private static String extractLastWord(String line) {
		if (line == null || line.isBlank()) return "";
		String[] parts = line.replaceAll("[^а-яА-ЯёЁa-zA-Z0-9\\s-]", "").trim().split("\\s+");
		return parts.length == 0 ? "" : parts[parts.length - 1].toUpperCase();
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

	private static MutableComponent mono(String s) { return Component.literal(s).withStyle(st -> st.withFont(MONO)); }
	private static MutableComponent sans(String s) { return Component.literal(s).withStyle(st -> st.withFont(SANS)); }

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

	private static void drawCenteredFit(GuiGraphics g, Font font, Component c, float cx, float y, int maxW, float maxSc, int col, boolean shadow) {
		float rw = Math.max(1f, font.width(c));
		float sc = Math.min(maxSc, maxW / rw);
		g.pose().pushMatrix();
		g.pose().translate(cx - (rw * sc) / 2f, y);
		g.pose().scale(sc, sc);
		g.drawString(font, c, 0, 0, col, shadow);
		g.pose().popMatrix();
	}

	private static void drawFitLeft(GuiGraphics g, Font font, Component c, float x, float y, int maxW, float maxSc, int col) {
		float rw = Math.max(1f, font.width(c));
		float sc = Math.min(maxSc, maxW / rw);
		drawScaled(g, font, c, x, y, sc, col);
	}
}
