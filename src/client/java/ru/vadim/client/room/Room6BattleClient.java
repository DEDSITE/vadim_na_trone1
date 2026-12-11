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
import net.minecraft.core.particles.ParticleTypes;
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
import ru.vadim.world.Room6Arena;
import ru.vadim.world.Room6Battle;
import ru.vadim.world.Room6Beats;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;

/**
 * 1-в-1 порт ShowHud + BattleFx из FreestyleBattle в стилистике Клуба «ТРОН» (2–3 MC vs MC Вадим):
 * - Точная 4-дольная сетка: 3 клетки тактов слева (186 px) + 4-я доля = цветная плашка рифмы справа (128 px)!
 * - У Вадима каждая строка разбита на 3 текстовых блока + рифма на 4-й плашке (подсвечиваются в такт!).
 * - Золотой шарик (ball.png) с 4-точечным огненным шлейфом прыгает по дуге:
 *     доля 1 → доля 2 → доля 3 → прямо на плашку рифмы → дугой вниз в 1-ю клетку следующей строки!
 * - Плавный скролл ленты, вкладки сверху («читает MC ВАДИМ» / «читает <Ник>» / «СТРОКА X/4» + «xN КОМБО»).
 * - Оригинальный пиксельный термометр справа (+30°..−60°, thermo.png, cold.png, hot.png, icicles.png, иней).
 * - BattleFx: плавный зум FOV + наведение камеры ТОЛЬКО на MC Вадима во время его куплета (на друзьях камера свободна!).
 * - Горячая клавиша [K] в Комнате 6 и команда /vadim mic открывают Room6MicScreen (выбор и тест микрофона + Vosk).
 */
public final class Room6BattleClient {
	private static final FontDescription MONO = new FontDescription.Resource(VadimNaTrone.id("pt_mono"));
	private static final FontDescription SANS = new FontDescription.Resource(VadimNaTrone.id("pt_sans"));

	private static final Identifier TEX_BALL = VadimNaTrone.id("textures/gui/r6/ball.png");
	private static final Identifier TEX_COLD = VadimNaTrone.id("textures/gui/r6/cold.png");
	private static final Identifier TEX_HOT = VadimNaTrone.id("textures/gui/r6/hot.png");
	private static final Identifier TEX_THERMO = VadimNaTrone.id("textures/gui/r6/thermo.png");
	private static final Identifier TEX_ICICLES = VadimNaTrone.id("textures/gui/r6/icicles.png");
	private static final Identifier TEX_FROST = VadimNaTrone.id("textures/gui/r6/frost_corner.png");

	// Фирменная геометрия ShowHud (ровно 3 клетки + 128 px плашка = 4 доли!)
	private static final int CELLS_TOTAL_W = 186;
	private static final int CELL_GAP = 3;
	private static final int CELL_W = (CELLS_TOTAL_W - CELL_GAP * 2) / 3; // 60 px × 3 = 180 + 6 = 186 px
	private static final int PLATE_W = 128;
	private static final int GRID_W = CELLS_TOTAL_W + CELL_GAP + PLATE_W; // 317 px
	private static final int ROW_H = 18;
	private static final int ROW_STEP = 21;

	// Палитра ShowHud, адаптированная под андеграунд-клуб «ТРОН»
	private static final int COL_PANEL = 0xF2100D18;
	private static final int COL_EDGE = 0xFF563E74;
	private static final int COL_CELL = 0xFF1B1928;
	private static final int COL_CELL_ON = 0xFF2B2440;
	private static final int COL_CELL_PARTNER = 0xFF1E263D;
	private static final int COL_MOB_CELL = 0xFF331B24;
	private static final int COL_MOB_CELL_ON = 0xFF4B242F;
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
	private static Room6Beats.Beat activeBeat = Room6Beats.DEFAULT;
	private static double serverRoundBeat = 0.0;
	private static long serverBeatRecvNano = 0L;
	private static int subTick = 0;
	private static int subDuration = 1;
	private static int turnIndex = 0;
	private static String activeMcName = "";
	private static boolean yourTurn = false;
	private static String[] roster = new String[0];
	private static String[] vadimRawLines = new String[0];
	private static String[][] allRhymes = new String[0][0];
	private static int[][] grades = new int[0][0];
	private static long[][] gradedAtNano = new long[0][0];
	private static float targetAcc = 0.33f;
	private static float shownAcc = 0.33f;

	private static int verdictWinner = 0;
	private static String verdictMvp = "";
	private static String verdictWorst = "";
	private static String verdictComment = "";
	private static boolean judgeOnline = false;

	private static int lastRound = -1;
	private static int lastNoteBeat = Integer.MIN_VALUE;
	private static boolean spaceWasDown = false;
	private static boolean keyKWasDown = false;
	private static int localTicks = 0;
	private static long lastFrameNanos = 0L;
	private static long coldSinceNano = 0L;

	// BattleFx: плавный зум и наведение ТОЛЬКО на MC Вадима!
	private static float fovMul = 1.0f;
	private static long lastFovNano = 0L;
	private static long lastAimNano = 0L;

	private record Fly(String text, int color, boolean coldIcon, long bornNano) {}
	private static final List<Fly> FLIES = new ArrayList<>();

	private record TapeRow(boolean mob, int mcIdx, int lineIdx, String ownerName, boolean isMe, int ownerCol,
						   String[] mobCells, String rhymeWord, int rhymeCol, int grade, long gradedNano,
						   double startBeat) {}

	private Room6BattleClient() {}

	public static int subPhase() { return subPhase; }
	public static int roundNum() { return roundNum; }
	public static int maxRounds() { return maxRounds; }
	public static int teamPts() { return teamPts; }
	public static int vadimPts() { return vadimPts; }
	public static String activeMcName() { return activeMcName; }
	public static Room6Beats.Beat activeBeat() { return activeBeat; }

	/** Множитель FOV для GameRendererMixin: плавный зум ТОЛЬКО на MC Вадиме (и лёгкий на судействе). */
	public static float fovScale() {
		long now = System.nanoTime();
		float dt = lastFovNano == 0L ? 0.016f : Math.min(0.1f, (now - lastFovNano) / 1_000_000_000.0f);
		lastFovNano = now;

		float want = 1.0f;
		if (ClientZone.room6() && Room6Client.phase() == Room6.PHASE_BATTLE) {
			if (subPhase == Room6Battle.SUB_VADIM) want = 0.72f;
			else if (subPhase == Room6Battle.SUB_JUDGING) want = 0.86f;
		}
		float speed = subPhase == Room6Battle.SUB_JUDGING ? 0.9f : 3.2f;
		fovMul += (want - fovMul) * Math.min(1.0f, dt * speed);
		if (Math.abs(fovMul - 1.0f) < 0.0005f && want == 1.0f) fovMul = 1.0f;
		return fovMul;
	}

	/** Вызывается каждый кадр рендера из GameRendererMixin: плавно наводит камеру ТОЛЬКО на Вадима во время его строк! */
	public static void onRenderFrame() {
		if (!ClientZone.room6() || Room6Client.phase() != Room6.PHASE_BATTLE || subPhase != Room6Battle.SUB_VADIM) {
			lastAimNano = 0L;
			return;
		}
		Minecraft mc = Minecraft.getInstance();
		if (mc.player == null || mc.screen != null) {
			lastAimNano = 0L;
			return;
		}
		long now = System.nanoTime();
		float dt = lastAimNano == 0L ? 0.016f : Math.min(0.1f, (now - lastAimNano) / 1_000_000_000.0f);
		lastAimNano = now;

		double dx = Room6Arena.VADIM_POS.x - mc.player.getX();
		double dz = Room6Arena.VADIM_POS.z - mc.player.getZ();
		double dy = (Room6Arena.VADIM_POS.y + 1.55) - mc.player.getEyeY();
		float wantYaw = (float) (Math.toDegrees(Math.atan2(dz, dx)) - 90.0);
		float wantPitch = (float) Mth.clamp(-Math.toDegrees(Math.atan2(dy, Math.sqrt(dx * dx + dz * dz))), -45.0, 45.0);

		float k = (float) (1.0 - Math.exp(-8.5 * dt));
		float ny = mc.player.getYRot() + Mth.wrapDegrees(wantYaw - mc.player.getYRot()) * k;
		float np = mc.player.getXRot() + (wantPitch - mc.player.getXRot()) * k;
		mc.player.setYRot(ny);
		mc.player.setXRot(np);
		mc.player.yRotO = ny;
		mc.player.xRotO = np;
	}

	public static void init() {
		Room6Judge.load();
		ClientPlayConnectionEvents.JOIN.register((handler, sender, client) -> Room6Judge.announceToServer());
		registerCommands();
	}

	public static void openMicScreen() {
		Minecraft mc = Minecraft.getInstance();
		mc.execute(() -> mc.setScreen(new Room6MicScreen()));
	}

	public static void openJudgeScreen() {
		Minecraft mc = Minecraft.getInstance();
		mc.execute(() -> mc.setScreen(new ru.vadim.client.screen.HubTerminalScreen(judgeOnline)));
	}

	private static void registerCommands() {
		ClientCommandRegistrationCallback.EVENT.register((dispatcher, registryAccess) -> {
			// /vadimmic — клиентская команда (работает без OP, не конфликтует с серверной /vadim!)
			dispatcher.register(ClientCommandManager.literal("vadimmic").executes(c -> {
				openMicScreen();
				return 1;
			}));

			dispatcher.register(ClientCommandManager.literal("vadimjudge")
					.executes(c -> { openJudgeScreen(); return 1; })
					.then(ClientCommandManager.literal("status").executes(c -> { showStatus(c.getSource().getPlayer()); return 1; }))
					.then(ClientCommandManager.literal("key").then(ClientCommandManager.argument("apiKey", StringArgumentType.greedyString()).executes(c -> {
						Room6Judge.setApiKey(StringArgumentType.getString(c, "apiKey"));
						c.getSource().sendFeedback(Component.literal("[ИИ-судья] Ключ сохранён! Провайдер: "
								+ Room6Judge.providerName().toUpperCase()).withStyle(ChatFormatting.GREEN));
						return 1;
					})))
					.then(ClientCommandManager.literal("clear").executes(c -> {
						Room6Judge.setApiKey("");
						c.getSource().sendFeedback(Component.literal("[ИИ-судья] Свой ключ удалён — работает встроенный релей-сервер.").withStyle(ChatFormatting.GREEN));
						return 1;
					}))
					.then(ClientCommandManager.literal("proxy").then(ClientCommandManager.argument("hostPort", StringArgumentType.greedyString()).executes(c -> {
						String raw = StringArgumentType.getString(c, "hostPort");
						Room6Judge.setProxy(raw);
						String msg = (Room6Judge.proxyType() == Room6Judge.ProxyType.OFF || Room6Judge.proxySpec().isEmpty())
								? "выключен"
								: (Room6Judge.proxyType().label + " · " + Room6Judge.proxySpec());
						c.getSource().sendFeedback(Component.literal("[ИИ-судья] Прокси: " + msg).withStyle(ChatFormatting.AQUA));
						return 1;
					})))
					.then(ClientCommandManager.literal("url").then(ClientCommandManager.argument("endpoint", StringArgumentType.greedyString()).executes(c -> {
						Room6Judge.setCustomUrl(StringArgumentType.getString(c, "endpoint"));
						c.getSource().sendFeedback(Component.literal("[ИИ-судья] URL обновлён.").withStyle(ChatFormatting.AQUA));
						return 1;
					})))
					.then(ClientCommandManager.literal("model").then(ClientCommandManager.argument("name", StringArgumentType.greedyString()).executes(c -> {
						Room6Judge.setModel(StringArgumentType.getString(c, "name"));
						c.getSource().sendFeedback(Component.literal("[ИИ-судья] Модель: " + Room6Judge.activeModelHint()).withStyle(ChatFormatting.AQUA));
						return 1;
					})))
					.then(ClientCommandManager.literal("mic")
							.executes(c -> { openMicScreen(); return 1; })
							.then(ClientCommandManager.argument("num", IntegerArgumentType.integer(0, 64)).executes(c -> {
								int num = IntegerArgumentType.getInteger(c, "num");
								List<String> devs = Room6Mic.devices();
								if (num == 0) {
									Room6Judge.setMicName("");
									c.getSource().sendFeedback(Component.literal("[Микрофон] Выбран системный по умолчанию.").withStyle(ChatFormatting.GREEN));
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
						Room6Judge.testConfigAsync(Room6Judge.apiKey(), Room6Judge.proxyType(), Room6Judge.proxySpec(),
								Room6Judge.modelOverride(), true, res -> Minecraft.getInstance().execute(() -> {
									var p = Minecraft.getInstance().player;
									if (p != null) p.displayClientMessage(Component.literal("[ИИ-судья] " + res.message())
											.withStyle(res.ok() ? ChatFormatting.GREEN : ChatFormatting.RED), false);
								}));
						return 1;
					})));
		});
	}

	private static void showStatus(net.minecraft.client.player.LocalPlayer p) {
		if (p == null) return;
		p.displayClientMessage(Component.literal("=== Комната 6 · Судья, Vosk & Микрофон ===").withStyle(ChatFormatting.GOLD, ChatFormatting.BOLD), false);
		p.displayClientMessage(Component.literal("Локальный Vosk (русский): "
				+ (Room6Vosk.isReady() ? "ГОТОВ (офлайн-режим: порог 62%)"
				: (Room6Vosk.isLoading() ? "загружается..." : "ошибка (" + Room6Vosk.error() + ")")))
				.withStyle(Room6Vosk.isReady() ? ChatFormatting.GREEN : ChatFormatting.YELLOW), false);
		p.displayClientMessage(Component.literal("ИИ-судья: "
				+ (Room6Judge.isReady() ? "АКТИВЕН (" + Room6Judge.providerName().toUpperCase() + " · " + Room6Judge.activeModelHint() + ")"
				: "не подключён — настрой Служебный терминал в Хабе или /vadimjudge"))
				.withStyle(Room6Judge.isReady() ? ChatFormatting.GREEN : ChatFormatting.GOLD), false);
		String pxStat = (Room6Judge.proxyType() == Room6Judge.ProxyType.OFF || Room6Judge.proxySpec().isEmpty())
				? "выключен (напрямую / VPN)"
				: (Room6Judge.proxyType().label + " · " + Room6Judge.proxySpec());
		p.displayClientMessage(Component.literal("Прокси: " + pxStat).withStyle(ChatFormatting.AQUA), false);
		p.displayClientMessage(Component.literal("Микрофон: " + (Room6Judge.micName().isEmpty() ? "системный по умолчанию" : Room6Judge.micName())
				+ " · Нажми [K] для настройки").withStyle(ChatFormatting.AQUA), false);
	}

	public static void onLocalLineGraded(int rNum, int tIdx, int lineIdx, int grade, String heardWord) {
		if (rNum != roundNum) return;
		if (tIdx >= 0 && tIdx < grades.length && lineIdx >= 0 && lineIdx < 4) {
			if (grades[tIdx][lineIdx] < grade || grades[tIdx][lineIdx] == Room6Battle.GRADE_NONE) {
				grades[tIdx][lineIdx] = grade;
				if (tIdx < gradedAtNano.length) gradedAtNano[tIdx][lineIdx] = System.nanoTime();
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
		activeBeat = Room6Beats.byId(p.beatId());
		serverRoundBeat = p.roundBeat();
		serverBeatRecvNano = System.nanoTime();
		subTick = p.subTick();
		subDuration = Math.max(1, p.subDuration());
		turnIndex = p.turnIndex();
		activeMcName = p.activeMcName();
		yourTurn = p.yourTurn();
		roster = p.rosterText().isEmpty() ? new String[0] : p.rosterText().split("\\|");
		vadimRawLines = p.vadimVerseText().isEmpty() ? new String[0] : p.vadimVerseText().split("\\|");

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

		if (p.gradesText().isEmpty()) {
			grades = new int[roster.length][4];
			gradedAtNano = new long[roster.length][4];
		} else {
			String[] perMc = p.gradesText().split("\\|");
			if (gradedAtNano.length != perMc.length) gradedAtNano = new long[perMc.length][4];
			grades = new int[perMc.length][4];
			long now = System.nanoTime();
			for (int i = 0; i < perMc.length; i++) {
				String[] gs = perMc[i].split(",");
				for (int j = 0; j < 4; j++) {
					int val = 0;
					if (j < gs.length && !gs[j].isEmpty()) {
						try { val = Integer.parseInt(gs[j]); } catch (NumberFormatException ignored) {}
					}
					grades[i][j] = val;
					int old = (i < prevGrades.length && j < prevGrades[i].length) ? prevGrades[i][j] : 0;
					if (val > 0 && old == 0) {
						gradedAtNano[i][j] = now;
						if (!yourTurn) spawnFly(val);
					}
				}
			}
		}

		targetAcc = Mth.clamp(p.teamAcc(), 0f, 1f);
		verdictWinner = p.verdictWinner();
		verdictMvp = p.verdictMvp();
		verdictWorst = p.verdictWorst();
		verdictComment = p.verdictComment();
		judgeOnline = p.judgeOnline();

		// Новый раунд: запускаем новый бит И сразу прогреваем микрофон + Vosk (заранее до хода MC!)
		if (subPhase == Room6Battle.SUB_COUNTIN && (prevSub != Room6Battle.SUB_COUNTIN || roundNum != lastRound)) {
			// Самовосстановление: если сервер после /reset потерял регистрацию судьи — переотправляем готовность релея!
			if (!judgeOnline && Room6Judge.isReady()) {
				Room6Judge.announceToServer();
			}
			lastRound = roundNum;
			FLIES.clear();
			shownAcc = 0.33f;
			coldSinceNano = 0L;
			lastNoteBeat = Integer.MIN_VALUE;
			gradedAtNano = new long[roster.length][4];
			Room6BeatPlayer.startBeat(activeBeat);

			int myIdx = findMyRosterIndex();
			if (myIdx >= 0 && myIdx < allRhymes.length) {
				Room6Mic.startRoundSession(roundNum, myIdx, activeBeat, allRhymes[myIdx]);
			}
		}

		if (subPhase == Room6Battle.SUB_JUDGING && prevSub != Room6Battle.SUB_JUDGING) {
			Room6Mic.finishRoundSession();
		}

		if (subPhase == Room6Battle.SUB_NONE) {
			Room6Mic.abort();
			Room6BeatPlayer.stop();
			FLIES.clear();
			lastRound = -1;
		}
	}

	private static int findMyRosterIndex() {
		Minecraft mc = Minecraft.getInstance();
		if (mc.player == null) return -1;
		String me = mc.player.getName().getString();
		for (int i = 0; i < roster.length; i++) {
			if (me.equals(roster[i])) return i;
		}
		return -1;
	}

	/** Непрерывная доля текущего раунда: локальные аудио-часы Room6BeatPlayer (с мягкой страховкой от рассинхрона). */
	private static double currentBeatPos() {
		double local = Room6BeatPlayer.beatPos();
		if (serverBeatRecvNano > 0L) {
			double est = serverRoundBeat + Math.max(0.0, (System.nanoTime() - serverBeatRecvNano) / 1_000_000_000.0) / activeBeat.beatLength();
			// Если игрок подключился посреди раунда и локальный бит отстаёт > 2 долей — используем серверную оценку
			if (Math.abs(local - est) > 2.2) return est;
		}
		return Math.max(0.0, local);
	}

	public static void tick(Minecraft mc) {
		if (!ClientZone.room6() || mc.player == null) {
			keyKWasDown = false;
			if (subPhase != Room6Battle.SUB_NONE || Room6Mic.isActive()) {
				subPhase = Room6Battle.SUB_NONE;
				Room6Mic.abort();
				Room6BeatPlayer.stop();
			}
			return;
		}

		// Предзагружаем русский Vosk сразу при входе в Комнату 6!
		if (!Room6Vosk.isReady() && !Room6Vosk.isLoading() && Room6Vosk.error().isEmpty()) {
			Room6Vosk.preloadAsync();
		}

		// Горячая клавиша [K] в Комнате 6 — открывает экран настройки и проверки микрофона!
		if (mc.screen == null) {
			boolean kDown = GLFW.glfwGetKey(mc.getWindow().handle(), GLFW.GLFW_KEY_K) == GLFW.GLFW_PRESS;
			if (kDown && !keyKWasDown) {
				openMicScreen();
			}
			keyKWasDown = kDown;
		} else {
			keyKWasDown = false;
		}

		if (Room6Client.phase() != Room6.PHASE_BATTLE) {
			if (subPhase != Room6Battle.SUB_NONE || Room6Mic.isActive()) {
				subPhase = Room6Battle.SUB_NONE;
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
		Room6BeatPlayer.setActive(mc, beatOn, false);

		// BattleFx: музыкальные ноты над MC Вадимом на 1-ю и 3-ю долю каждого такта!
		if (subPhase == Room6Battle.SUB_VADIM && mc.level != null) {
			double bp = currentBeatPos();
			int bInt = (int) Math.floor(bp);
			if (bInt != lastNoteBeat && bInt >= Room6Battle.VADIM_START_BEAT) {
				lastNoteBeat = bInt;
				int mod = Math.floorMod(bInt, 4);
				if (mod == 0 || mod == 2) {
					int n = (mod == 0) ? 3 : 1;
					for (int i = 0; i < n; i++) {
						double ox = (mc.level.random.nextDouble() - 0.5) * 1.4;
						double oz = (mc.level.random.nextDouble() - 0.5) * 1.4;
						double col = mc.level.random.nextInt(25) / 24.0;
						mc.level.addParticle(ParticleTypes.NOTE,
								Room6Arena.VADIM_POS.x + ox, Room6Arena.VADIM_POS.y + 2.4, Room6Arena.VADIM_POS.z + oz,
								col, 0.0, 0.0);
					}
				}
			}
		}

		// Запасной режим SPACE на 4-ю долю (если микрофон не открылся)
		if (yourTurn && mc.screen == null) {
			boolean down = GLFW.glfwGetKey(mc.getWindow().handle(), GLFW.GLFW_KEY_SPACE) == GLFW.GLFW_PRESS;
			if (down && !spaceWasDown) Room6Mic.onSpaceTap();
			spaceWasDown = down;
		} else {
			spaceWasDown = false;
		}
	}

	// ======================================================================= SHOWHUD 1-в-1 РЕНДЕР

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

		// 2. Иней по углам экрана (frost_corner.png) при высокой точности COLD (<= -35°)!
		int deg = degrees(shownAcc);
		if (deg <= -35 && subPhase != Room6Battle.SUB_COUNTIN && subPhase != Room6Battle.SUB_DEFEAT) {
			int frSize = Math.min(84, Math.max(48, w / 8));
			g.blit(RenderPipelines.GUI_TEXTURED, TEX_FROST, 0, topBar, 0f, 0f, frSize, frSize, 64, 64, 64, 64);
		}

		double beat = currentBeatPos();

		// 3. COUNTIN: Beats 0..4 — заставка VERSUS, Beats 4..8 — отсчёт 3..2..1..ПОГНАЛИ!
		if (subPhase == Room6Battle.SUB_COUNTIN) {
			if (beat < 4.0) {
				renderVersusSplash(g, font, w, h, topBar, botBar);
				return;
			}
			renderHeader(g, font, w, topBar + 4);
			int step = (int) Math.floor(beat - 4.0);
			String txt = step <= 0 ? "3" : step == 1 ? "2" : step == 2 ? "1" : "ПОГНАЛИ!";
			float frac = (float) (beat - Math.floor(beat));
			float pop = 1.0f + 0.35f * (float) Math.pow(1.0f - frac, 3.0);
			float sc = (step < 3 ? 3.0f : 2.1f) * pop;
			drawCenteredScaled(g, font, sans(txt), w / 2f, h * 0.40f, sc, step < 3 ? COL_GOLD : COL_PLAYER);
			return;
		}

		// 4. Общий хедер со всеми участниками + название бита + BPM + счёт
		renderHeader(g, font, w, topBar + 4);

		// 5. Правый пиксельный термометр ShowHud (renderThermo — оригинальные пропорции 53×188!)
		int thermoLeft = renderThermometer(g, font, w, h, topBar, botBar, nowNano);

		// 6. Центральные фазы: Судья / Вердикт / Поражение
		if (subPhase == Room6Battle.SUB_JUDGING) {
			String dots = ".".repeat((localTicks / 7) % 4);
			renderBadge(g, font, "СУДЬЯ СЧИТАЕТ БАЛЛЫ" + dots, w / 2, topBar + 28, COL_GOLD, COL_GOLD, 1.05f);
			return;
		}
		if (subPhase == Room6Battle.SUB_VERDICT || subPhase == Room6Battle.SUB_DEFEAT) {
			renderVerdictCard(g, font, w, h, subPhase == Room6Battle.SUB_DEFEAT);
			return;
		}

		// 7. ФИРМЕННАЯ 4-ДОЛЬНАЯ СЕТКА SHOWHUD (3 клетки + 4-я доля = плашка рифмы + прыгающий шарик!)
		renderShowHudGrid(g, font, w, h, botBar, thermoLeft, beat, nowNano);

		// 8. Улетающие оценки FLIES в сторону термометра
		renderFlies(g, font, thermoLeft - 12, h / 2, nowNano);
	}

	private static void renderVersusSplash(GuiGraphics g, Font font, int w, int h, int topBar, int botBar) {
		g.fill(0, topBar, w, h - botBar, 0xAA080610);
		String team = roster.length == 0 ? "КОМАНДА" : String.join(" + ", roster);
		if (team.length() > 26) team = team.substring(0, 26);
		float cy = h * 0.44f;
		drawCenteredScaled(g, font, sans(team), w * 0.27f, cy - 8, 1.35f, COL_PLAYER);
		drawCenteredScaled(g, font, mono(roster.length + " MC · ПО 4 РИФМЫ"), w * 0.27f, cy + 12, 0.78f, 0xFF9EA4C2);

		float pulse = 2.4f + 0.22f * Mth.sin(localTicks * 0.45f);
		drawCenteredScaled(g, font, sans("VS"), w / 2f, cy - 10, pulse, COL_GOLD);

		drawCenteredScaled(g, font, sans("MC ВАДИМ"), w * 0.74f, cy - 8, 1.45f, COL_MOB);
		drawCenteredScaled(g, font, mono("ХОЗЯИН КЛУБА «ТРОН»"), w * 0.74f, cy + 12, 0.78f, 0xFF9EA4C2);

		renderBadge(g, font, "РАУНД " + roundNum + " / " + maxRounds + "  ·  БИТ: " + activeBeat.label().toUpperCase(),
				w / 2, h - botBar - 30, COL_GOLD, COL_GOLD, 0.85f);
	}

	private static void renderHeader(GuiGraphics g, Font font, int w, int y) {
		String myName = Minecraft.getInstance().player != null ? Minecraft.getInstance().player.getName().getString() : "";
		List<Component> parts = new ArrayList<>();
		for (int i = 0; i < roster.length; i++) {
			if (i > 0) parts.add(mono(" + ").withStyle(st -> st.withColor(0xFFFFFF)));
			String nm = roster[i];
			int col = nm.equals(myName) ? 0x6EE6FF : (i % 2 == 1 ? 0x8C9CFF : 0x7CE0B0);
			parts.add(sans(nm).withStyle(st -> st.withColor(col)));
		}
		if (parts.isEmpty()) parts.add(sans("КОМАНДА").withStyle(st -> st.withColor(0x6EE6FF)));
		parts.add(sans("  VS  ").withStyle(st -> st.withColor(COL_GOLD & 0xFFFFFF)));
		parts.add(sans("MC ВАДИМ").withStyle(st -> st.withColor(COL_MOB & 0xFFFFFF)));
		parts.add(mono("  ·  Р" + roundNum + "/" + maxRounds + " · " + Math.round(activeBeat.bpm()) + " BPM  ·  ")
				.withStyle(st -> st.withColor(0xA49EC4)));
		parts.add(sans(teamPts + " : " + vadimPts).withStyle(st -> st.withColor(0xFFFFFF)));

		float sc = 0.82f;
		float totalW = 0f;
		for (Component c : parts) totalW += font.width(c) * sc;
		int bw = Math.round(totalW) + 18;
		int bx = (w - bw) / 2;
		int bh = 16;
		g.fill(bx - 1, y - 1, bx + bw + 1, y + bh + 1, COL_EDGE);
		g.fill(bx, y, bx + bw, y + bh, COL_PANEL);

		float cx = bx + 9;
		for (Component c : parts) {
			drawScaled(g, font, c, cx, y + 4f, sc, 0xFFFFFFFF);
			cx += font.width(c) * sc;
		}
	}

	private static void renderShowHudGrid(GuiGraphics g, Font font, int w, int h, int botBar,
			int thermoLeft, double beat, long nowNano) {
		String myName = Minecraft.getInstance().player != null ? Minecraft.getInstance().player.getName().getString() : "";

		// Собираем ленту ВСЕХ строк раунда: 4 строки Вадима + 4 строки КАЖДОГО MC!
		List<TapeRow> rows = new ArrayList<>();
		for (int i = 0; i < 4; i++) {
			String raw = i < vadimRawLines.length ? vadimRawLines[i] : "...~...~...~РИФМА";
			String[] segs = raw.split("~", -1);
			String[] c3 = {
					segs.length > 0 ? segs[0].trim() : "",
					segs.length > 1 ? segs[1].trim() : "",
					segs.length > 2 ? segs[2].trim() : ""
			};
			String rhyme = segs.length > 3 ? segs[3].trim().toUpperCase() : extractLastWord(raw);
			rows.add(new TapeRow(true, -1, i, "MC ВАДИМ", false, COL_MOB,
					c3, rhyme, COL_MOB_PLATE, 0, 0L, Room6Battle.VADIM_START_BEAT + i * 4.0));
		}
		for (int m = 0; m < roster.length; m++) {
			String nm = roster[m];
			boolean me = nm.equals(myName);
			int mcCol = me ? COL_PLAYER : (m % 2 == 1 ? COL_PARTNER : COL_PARTNER2);
			for (int j = 0; j < 4; j++) {
				String rw = (m < allRhymes.length && j < allRhymes[m].length) ? allRhymes[m][j] : "РИФМА";
				int gr = (m < grades.length && j < grades[m].length) ? grades[m][j] : 0;
				long gAt = (m < gradedAtNano.length && j < gradedAtNano[m].length) ? gradedAtNano[m][j] : 0L;
				int pairCol = RHYME_COLS[(m * 2 + (j / 2)) % RHYME_COLS.length];
				double sBeat = Room6Battle.PLAYERS_START_BEAT + (m * 4 + j) * 4.0;
				rows.add(new TapeRow(false, m, j, nm, me, mcCol, null, rw, pairCol, gr, gAt, sBeat));
			}
		}
		if (rows.isEmpty()) return;

		boolean started = beat >= Room6Battle.COUNTIN_BEATS;
		int activeIdx = started ? (int) Math.floor((beat - Room6Battle.COUNTIN_BEATS) / 4.0) : 0;
		activeIdx = Math.max(0, Math.min(rows.size() - 1, activeIdx));
		double beatInRow = started ? (beat - rows.get(activeIdx).startBeat()) : -1.0;

		// Плавный скролл ShowHud на последних 0.5 долях строки (3.5 .. 4.0)!
		double scrollOffset = 0.0;
		if (started && activeIdx < rows.size() - 1 && beatInRow > 3.5) {
			scrollOffset = smooth(Mth.clamp((beatInRow - 3.5) / 0.5, 0.0, 1.0));
		}
		double scrollRow = activeIdx + scrollOffset;

		// Адаптивный масштаб сетки по ширине И высоте (чтобы НЕ перекрывала MC Вадима и термометр!)
		int availW = Math.max(220, thermoLeft - 24);
		int visibleRows = 5;
		int gridH = visibleRows * ROW_STEP - 3; // 102 px
		float scaleW = availW / (float) (GRID_W + 16);
		float scaleH = Math.max(0.62f, (h * 0.42f) / (float) (gridH + 22));
		float gridScale = Math.min(1.0f, Math.min(scaleW, scaleH));
		int screenGridW = Math.round(GRID_W * gridScale);
		int screenGridH = Math.round(gridH * gridScale);

		int gxScreen = Math.max(10, Math.min((w - screenGridW) / 2, thermoLeft - screenGridW - 14));
		int gyScreen = h - botBar - screenGridH - 18;

		g.pose().pushMatrix();
		g.pose().translate(gxScreen, gyScreen);
		g.pose().scale(gridScale, gridScale);

		// Внешняя рамка и тёмная подложка сетки (в клубной фиолетово-тёмной гамме)
		g.fill(-6, -6, GRID_W + 6, gridH + 6, COL_EDGE);
		g.fill(-5, -5, GRID_W + 5, gridH + 5, COL_PANEL);

		// В 1.21.11 GuiGraphics.enableScissor САМ применяет текущую матрицу pose() — передаём ЛОКАЛЬНЫЕ координаты!
		g.enableScissor(-8, -4, GRID_W + 84, gridH + 4);

		int baseRow = (int) Math.floor(scrollRow);
		for (int r = baseRow; r <= baseRow + visibleRows; r++) {
			if (r < 0) continue;
			int ry = (int) Math.round((r - scrollRow) * ROW_STEP);
			if (r >= rows.size()) {
				drawGhostRow(g, 0, ry, r - rows.size());
				continue;
			}
			TapeRow row = rows.get(r);
			boolean isAct = started && r == activeIdx && beatInRow < 4.0;
			boolean isPast = started && r < activeIdx;
			if (row.mob()) {
				drawMobRow(g, font, row, isAct, isPast, beatInRow, 0, ry);
			} else {
				drawPlayerRow(g, font, row, isAct, beatInRow, 0, ry, nowNano);
			}
		}

		g.disableScissor();

		// Вкладки сверху над сеткой (точно как ShowHud tab()!)
		TapeRow act = rows.get(activeIdx);
		if (act.mob()) {
			drawTab(g, font, "читает MC ВАДИМ", -6, -6, 0xFFFFFFFF, 0xFF9C2B3B);
		} else if (!act.isMe()) {
			drawTab(g, font, "читает " + act.ownerName(), -6, -6, 0xFFFFFFFF, 0xFF2E3D7A);
		} else {
			drawTab(g, font, "СТРОКА " + (act.lineIdx() + 1) + "/4", -6, -6, 0xFFFFFFFF, 0xFF1E5D74);
			int combo = currentCombo(act.mcIdx());
			if (combo >= 2) {
				String cTxt = "x" + combo + " КОМБО";
				int cw = font.width(sans(cTxt)) + 10;
				drawTab(g, font, cTxt, GRID_W + 6 - cw, -6, COL_INK, combo >= 4 ? 0xFFFF79FF : COL_GOLD);
			}
		}

		// ПРЫГАЮЩИЙ ЗОЛОТОЙ КАРАОКЕ-ШАРИК (ball.png + 4 искры шлейфа — ровно на 4 доли!)
		if (started && beatInRow >= 0.0 && beatInRow < 4.0) {
			int actY = (int) Math.round((activeIdx - scrollRow) * ROW_STEP);
			drawBall(g, rows, activeIdx, actY, beatInRow);
		}

		// Компактная живая строка микрофона прямо под сеткой (сразу видно уровень сигнала и слово Vosk!)
		drawMicFooter(g, font, 0, gridH + 9);

		g.pose().popMatrix();
	}

	private static void drawMobRow(GuiGraphics g, Font font, TapeRow row, boolean active, boolean past,
			double beatInRow, int x, int y) {
		for (int c = 0; c < 3; c++) {
			int cx = x + c * (CELL_W + CELL_GAP);
			boolean hit = active && beatInRow >= c && beatInRow < c + 1;
			boolean done = past || (active && beatInRow >= c + 1);
			int bg = hit ? COL_MOB_CELL_ON : (active ? COL_MOB_CELL : COL_CELL);
			g.fill(cx, y, cx + CELL_W, y + ROW_H, bg);
			if (hit) g.fill(cx, y + ROW_H - 2, cx + CELL_W, y + ROW_H, COL_MOB);

			String txt = (row.mobCells() != null && c < row.mobCells().length) ? row.mobCells()[c] : "";
			if (!txt.isEmpty()) {
				int col = hit ? COL_GOLD : (done ? 0xFF7E8298 : (active ? 0xFFFFFFFF : 0xFFD8DAE8));
				float pop = hit ? (1.0f + 0.14f * (float) Math.pow(1.0 - (beatInRow - c), 3.0)) : 1.0f;
				drawCellText(g, font, txt, cx, y, CELL_W, col, pop);
			}
		}

		// 4-я доля — цветная рифмовая плашка Вадима (попает на 4-ю долю!)
		boolean onRhyme = active && beatInRow >= 3.0;
		float pScale = onRhyme ? (1.0f + 0.24f * (float) Math.max(0.0, 1.0 - (beatInRow - 3.0) * 2.5)) : 1.0f;
		drawPlate(g, font, row.rhymeWord(), x + CELLS_TOTAL_W + CELL_GAP, y, row.rhymeCol(), pScale, 0f, 0);

		if (active) {
			drawOutline(g, x - 1, y - 1, x + GRID_W + 1, y + ROW_H + 1, COL_MOB);
		}
	}

	private static void drawPlayerRow(GuiGraphics g, Font font, TapeRow row, boolean active,
			double beatInRow, int x, int y, long nowNano) {
		boolean partner = !row.isMe();
		boolean showOwnerInCell0 = !active && roster.length > 1;

		// 1. РОВНО 3 КЛЕТКИ ДОЛЕЙ СЛЕВА (доля 1, доля 2, доля 3)!
		for (int c = 0; c < 3; c++) {
			int cx = x + c * (CELL_W + CELL_GAP);
			int bg = active ? (partner ? COL_CELL_PARTNER : COL_CELL_ON) : COL_CELL;
			g.fill(cx, y, cx + CELL_W, y + ROW_H, bg);

			boolean hit = active && beatInRow >= c && beatInRow < c + 1;
			if (!showOwnerInCell0 || c > 0) {
				int rad = hit ? 3 : 2;
				int dotX = cx + CELL_W / 2;
				int dotY = y + ROW_H / 2;
				int dotCol = hit ? (partner ? row.ownerCol() : COL_GOLD) : 0xFF6A7088;
				g.fill(dotX - rad, dotY - rad, dotX + rad, dotY + rad, dotCol);
			}
			if (partner && hit) {
				g.fill(cx, y + ROW_H - 2, cx + CELL_W, y + ROW_H, row.ownerCol());
			}
		}

		// В неактивных строках в 1-й клетке показываем имя MC (как в duo-режиме ShowHud!)
		if (showOwnerInCell0) {
			String lbl = row.isMe() ? "ТЫ" : row.ownerName();
			drawCellText(g, font, lbl, x, y, CELL_W, row.ownerCol(), 1.0f);
		}

		// 2. 4-Я ДОЛЯ = ЦВЕТНАЯ ПЛАШКА С ЦЕЛЕВОЙ РИФМОЙ СПРАВА!
		int plateCol = row.rhymeCol();
		float pScale = 1.0f;
		float shakeX = 0f;
		int glowAlpha = 0;

		if (row.grade() != Room6Battle.GRADE_NONE && row.gradedNano() > 0L) {
			float age = (nowNano - row.gradedNano()) / 1_000_000_000.0f;
			if (row.grade() == Room6Battle.GRADE_MISS) {
				plateCol = 0xFFE04848;
				shakeX = (float) (Math.sin(age * 70.0) * 4.0 * Math.max(0.0, 1.0 - age / 0.45));
			} else {
				pScale = 1.0f + 0.35f * Math.max(0f, 1.0f - age / 0.30f);
				if (age < 0.15f) glowAlpha = Math.round((1.0f - age / 0.15f) * 72f);
			}
		} else if (active) {
			double frac = beatInRow - Math.floor(beatInRow);
			pScale = 1.0f + 0.06f * (float) Math.pow(1.0 - frac, 3.0);
		}

		drawPlate(g, font, row.rhymeWord(), x + CELLS_TOTAL_W + CELL_GAP, y, plateCol, pScale, shakeX, glowAlpha);

		// Бейдж оценки справа от плашки (COLD! / ХОЛОДНО / ПРОХЛАДНО / МИМО)
		if (row.grade() != Room6Battle.GRADE_NONE) {
			drawGradeBadge(g, font, row.grade(), x + GRID_W + 6, y);
		}

		if (active) {
			drawOutline(g, x - 1, y - 1, x + GRID_W + 1, y + ROW_H + 1, partner ? row.ownerCol() : 0xFFFFFFFF);
		}
	}

	private static void drawGhostRow(GuiGraphics g, int x, int y, int dist) {
		int a = (int) Math.round(180.0 * Math.max(0.0, 1.0 - 0.32 * (dist + 1)));
		if (a <= 0) return;
		int col = (a << 24) | 0x1B1928;
		for (int c = 0; c < 3; c++) {
			int cx = x + c * (CELL_W + CELL_GAP);
			g.fill(cx, y, cx + CELL_W, y + ROW_H, col);
		}
		g.fill(x + CELLS_TOTAL_W + CELL_GAP, y, x + GRID_W, y + ROW_H, col);
	}

	/** Фирменная 3D-плашка рифмы ShowHud (128×18 px с тёмной нижней фаской, зумом и тряской!). */
	private static void drawPlate(GuiGraphics g, Font font, String word, int x, int y,
			int color, float scale, float shakeX, int glowAlpha) {
		float cx = x + PLATE_W / 2f + shakeX;
		float cy = y + ROW_H / 2f;
		if (glowAlpha > 0) {
			g.fill(x - 4, y - 4, x + PLATE_W + 4, y + ROW_H + 4, (glowAlpha << 24) | (color & 0xFFFFFF));
		}
		g.pose().pushMatrix();
		g.pose().translate(cx, cy);
		g.pose().scale(scale, scale);

		int hw = PLATE_W / 2, hh = ROW_H / 2;
		g.fill(-hw, -hh, hw, hh, 0xFF000000 | (color & 0xFFFFFF));
		g.fill(-hw, hh - 2, hw, hh, 0xFF000000 | darker(color));

		Component comp = sans(word);
		float sc = Math.min(1.45f, 118.0f / Math.max(1f, font.width(comp)));
		g.pose().scale(sc, sc);
		g.drawString(font, comp, -font.width(comp) / 2, -4, COL_INK, false);
		g.pose().popMatrix();
	}

	private static void drawGradeBadge(GuiGraphics g, Font font, int grade, int x, int y) {
		String lbl = gradeLabel(grade);
		int col = gradeColor(grade);
		boolean hasIcon = grade == Room6Battle.GRADE_COLD || grade == Room6Battle.GRADE_MISS;
		int tw = font.width(mono(lbl));
		int bw = tw + (hasIcon ? 18 : 8);
		g.fill(x, y + 1, x + bw, y + ROW_H - 1, 0xE614111E);
		g.fill(x, y + 1, x + 2, y + ROW_H - 1, col);
		int tx = x + 4;
		if (hasIcon) {
			Identifier ic = grade == Room6Battle.GRADE_COLD ? TEX_COLD : TEX_HOT;
			g.blit(RenderPipelines.GUI_TEXTURED, ic, tx, y + 4, 0f, 0f, 10, 10, 32, 32, 32, 32);
			tx += 12;
		}
		drawScaled(g, font, mono(lbl), tx, y + 5.5f, 0.78f, col);
	}

	/** 1-в-1 порт ShowHud.ball + ShowHud.ballPos: 4-дольная дуга + 4 искры шлейфа! */
	private static void drawBall(GuiGraphics g, List<TapeRow> rows, int actIdx, int actY, double beatInRow) {
		for (int t = 4; t >= 0; t--) {
			double b = beatInRow - 0.045 * t;
			int ri = actIdx;
			int ry = actY;
			if (b < 0.0) {
				if (actIdx == 0) continue;
				ri = actIdx - 1;
				ry = actY - ROW_STEP;
				b += 4.0;
			}
			float[] pos = ballPos(rows, ri, ry, ry + ROW_STEP, b);
			if (t == 0) {
				int sz = 10;
				g.blit(RenderPipelines.GUI_TEXTURED, TEX_BALL,
						Math.round(pos[0] - sz / 2f), Math.round(pos[1] - sz / 2f),
						0f, 0f, sz, sz, 16, 16, 16, 16);
			} else {
				int r = Math.max(1, 4 - t);
				int a = Math.max(24, 176 - t * 37);
				int col = (a << 24) | 0xFF8C1E;
				int bx = Math.round(pos[0]), by = Math.round(pos[1]);
				g.fill(bx - r, by - r, bx + r, by + r, col);
			}
		}
	}

	private static float cellCenterX(int cellIdx) {
		return cellIdx * (CELL_W + CELL_GAP) + CELL_W / 2f;
	}

	private static float restY(TapeRow row, int rowY) {
		return row.mob() ? (rowY - 1f) : (rowY + 9f);
	}

	/** Точная траектория шарика: 0→1→2→ПЛАШКА (3)→следующая строка cell 0! */
	private static float[] ballPos(List<TapeRow> rows, int ri, int rowY, int nextRowY, double b) {
		int seg = Math.max(0, Math.min(3, (int) Math.floor(b)));
		double p = b - seg;
		float plateX = CELLS_TOTAL_W + CELL_GAP + PLATE_W / 2f;
		float plateY = rowY - 2f;
		float rY = restY(rows.get(ri), rowY);

		if (seg >= 3) {
			// Доля 3..4: перелёт с плашки рифмы на 1-ю клетку следующей строки!
			if (ri + 1 >= rows.size()) {
				float hop = (float) Math.sin(Math.min(1.0, p * 2.0) * Math.PI) * 4.0f;
				return new float[]{plateX, plateY - hop};
			}
			float nextX = cellCenterX(0);
			float nextY = restY(rows.get(ri + 1), nextRowY);
			float x = (float) Mth.lerp(smooth(p), plateX, nextX);
			float y = (float) Mth.lerp(p, plateY, nextY) - (float) Math.sin(p * Math.PI) * 18.0f;
			return new float[]{x, y};
		}

		float x0 = cellCenterX(seg);
		boolean toPlate = (seg == 2); // прыжок с 3-й клетки прямо на 4-ю долю (плашку рифмы)!
		float x1 = toPlate ? plateX : cellCenterX(seg + 1);
		float y1 = toPlate ? plateY : rY;
		float x = (float) Mth.lerp(p, x0, x1);
		float y = (float) Mth.lerp(p, rY, y1) - (float) Math.sin(p * Math.PI) * 13.0f;
		return new float[]{x, y};
	}

	/** Компактная живая строка микрофона и Vosk прямо под сеткой. */
	private static void drawMicFooter(GuiGraphics g, Font font, int x, int y) {
		int barW = 54, barH = 7;
		g.fill(x - 1, y - 1, x + barW + 1, y + barH + 1, COL_EDGE);
		g.fill(x, y, x + barW, y + barH, 0xFF141220);
		float lvl = Mth.clamp(Room6Mic.level(), 0f, 1f);
		int fill = Math.round(barW * lvl);
		int col = lvl > 0.75f ? COL_RED : (lvl > 0.16f ? 0xFF4ADE80 : COL_PLAYER);
		if (fill > 0) g.fill(x, y, x + fill, y + barH, col);

		String info;
		int infoCol;
		if (!Room6Mic.lastError().isEmpty()) {
			info = "Микрофон не открыт ([K] выбор / SPACE на 4-ю долю)";
			infoCol = COL_RED;
		} else if (!Room6Mic.lastHeardWord().isEmpty()) {
			info = "Vosk слышит: «" + Room6Mic.lastHeardWord() + "» · [K] мик";
			infoCol = COL_PLAYER;
		} else if (yourTurn) {
			info = "ГОВОРИ РИФМУ НА 4-Ю ДОЛЮ · [K] настройка мик";
			infoCol = COL_GOLD;
		} else {
			String dev = Room6Mic.activeDevice().isEmpty() ? "микрофон готов" : Room6Mic.activeDevice();
			if (dev.length() > 26) dev = dev.substring(0, 26) + "…";
			info = "MIC: " + dev + " · [K]";
			infoCol = 0xFF9EA4C2;
		}
		drawScaled(g, font, mono(info), x + barW + 6, y, 0.68f, infoCol);
	}

	/** 1-в-1 порт ShowHud.renderThermo (53×188 px native, +30°..−60°, thermo.png, cold.png, hot.png, icicles.png)! */
	private static int renderThermometer(GuiGraphics g, Font font, int w, int h, int topBar, int botBar, long nowNano) {
		int topY = topBar + 6;
		float availH = Math.max(80, h - botBar - 4 - topY);
		float sc = Mth.clamp(Math.min(availH / 188.0f, 0.80f * h / 188.0f), 0.72f, 1.35f);
		int cardW = Math.round(53 * sc);
		int leftX = w - 6 - cardW;

		g.pose().pushMatrix();
		g.pose().translate(w - 6, topY);
		g.pose().scale(sc, sc);

		int xRight = 0;
		int xLeft = -53;
		int tubeX = -28; // 24 px wide
		int tubeY = 22;  // 128 px tall
		int fillX0 = tubeX + 9, fillX1 = tubeX + 15;
		int fillTop = tubeY + 6, fillBot = tubeY + 111;
		int bulbCx = tubeX + 12, bulbCy = tubeY + 118;

		double acc = Mth.clamp(shownAcc, 0.0, 1.0);
		int deg = degrees(acc);

		// Карточка термометра
		g.fill(xLeft - 1, -1, xRight + 1, tubeY + 128 + 38, COL_EDGE);
		g.fill(xLeft, 0, xRight, tubeY + 128 + 37, COL_PANEL);

		// Верх: иконка COLD + надпись COLD
		g.blit(RenderPipelines.GUI_TEXTURED, TEX_COLD, xLeft + 3, 3, 0f, 0f, 14, 14, 32, 32, 32, 32);
		g.drawString(font, "COLD", xLeft + 19, 6, COL_ICE, false);

		// Попающая снежинка над карточкой при супер-холоде <= -51°
		if (deg <= -51) {
			if (coldSinceNano == 0L) coldSinceNano = nowNano;
			float age = (nowNano - coldSinceNano) / 1_000_000_000.0f;
			int sz = Math.round(18f * (1f + 0.55f * Math.max(0f, 1f - age / 0.35f)));
			g.blit(RenderPipelines.GUI_TEXTURED, TEX_COLD, (xLeft + xRight) / 2 - sz / 2, -sz - 2, 0f, 0f, sz, sz, 32, 32, 32, 32);
		} else {
			coldSinceNano = 0L;
		}

		// Жидкость внутри колбы (плавный градиент #FF3F2F HOT → #4FB8FF COLD)
		int liqCol = lerpColor(0xFF3F2F, 0x4FB8FF, (float) acc);
		int levelY = fillBot - (int) Math.round(acc * (fillBot - fillTop));
		g.fill(fillX0, tubeY + 4, fillX1, fillBot + 3, 0xFF222434);
		g.fill(fillX0, Math.max(levelY, tubeY + 4), fillX1, fillBot + 3, 0xFF000000 | liqCol);
		drawDisc(g, bulbCx, bulbCy, 7, 0xFF000000 | liqCol);

		// Оригинальный пиксельный корпус термометра (thermo.png 24×128)
		g.blit(RenderPipelines.GUI_TEXTURED, TEX_THERMO, tubeX, tubeY, 0f, 0f, 24, 128, 24, 128, 24, 128);

		// Деления температуры слева от трубки (+30, 0, -30, -60)
		for (int d = 30; d >= -60; d -= 30) {
			int ty = fillBot - (int) Math.round(((30 - d) / 90.0) * (fillBot - fillTop));
			String s = d > 0 ? "+" + d : String.valueOf(d);
			drawScaled(g, font, mono(s), xLeft + 3, ty - 3, 0.72f, d <= -30 ? COL_ICE : (d >= 30 ? 0xFFFF8866 : 0xFFA4A8C4));
		}

		// Сосульки сверху карточки при минусовой температуре
		if (deg <= -20) {
			g.blit(RenderPipelines.GUI_TEXTURED, TEX_ICICLES, xLeft, 0, 0f, 0f, 53, 12, 64, 16, 64, 16);
		}

		// Низ: иконка HOT + градусы (+30° .. −60°)
		int botY = tubeY + 132;
		g.blit(RenderPipelines.GUI_TEXTURED, TEX_HOT, xLeft + 3, botY, 0f, 0f, 14, 14, 32, 32, 32, 32);
		g.drawString(font, "HOT", xLeft + 20, botY + 3, 0xFFFF7A5A, false);
		String dTxt = (deg > 0 ? "+" : (deg < 0 ? "−" : "")) + Math.abs(deg) + "°";
		int dCol = deg <= -15 ? COL_ICE : (deg >= 15 ? 0xFFFF7A5A : 0xFFFFFFFF);
		drawCenteredScaled(g, font, sans(dTxt), (xLeft + xRight) / 2f, botY + 18, 1.05f, dCol);

		g.pose().popMatrix();
		return leftX;
	}

	private static void renderFlies(GuiGraphics g, Font font, int x, int baseY, long nowNano) {
		Iterator<Fly> it = FLIES.iterator();
		while (it.hasNext()) {
			Fly f = it.next();
			float age = (nowNano - f.bornNano) / 900_000_000.0f;
			if (age >= 1.0f) { it.remove(); continue; }
			int alpha = Math.max(12, Math.min(255, Math.round((1.0f - age) * 255f)));
			int dy = Math.round(age * 32f);
			int col = (alpha << 24) | (f.color & 0xFFFFFF);
			Identifier icon = f.coldIcon ? TEX_COLD : TEX_HOT;
			g.blit(RenderPipelines.GUI_TEXTURED, icon, x - 34, baseY - dy - 2, 0f, 0f, 11, 11, 32, 32, 32, 32);
			drawScaled(g, font, sans(f.text), x - 20, baseY - dy, 0.88f, col);
		}
	}

	private static void renderVerdictCard(GuiGraphics g, Font font, int w, int h, boolean matchDefeat) {
		boolean teamWon = !matchDefeat && verdictWinner == 1;
		boolean matchWon = teamWon && (teamPts >= Room6Battle.WIN_POINTS || (roundNum >= maxRounds && teamPts > vadimPts));

		// Разбираем блоки текста: [0]=оценка, [1]=прожарка/разнос, [2]=анализ судьи
		String[] parts = verdictComment == null ? new String[0] : verdictComment.split("\n", 3);
		String scoreLine = parts.length >= 2 ? parts[0].trim() : "";
		String roastPart = parts.length >= 2 ? parts[1].trim() : (parts.length == 1 ? parts[0].trim() : "");
		String analysisPart = parts.length >= 3 ? parts[2].trim() : "";

		int bw = Math.min(392, w - 52);
		int wrapChars = Math.max(38, (bw - 28) / 7);
		List<String> roastLines = wrapText(roastPart, wrapChars);
		List<String> analysisLines = wrapText(analysisPart, wrapChars);
		int rCount = Math.min(4, roastLines.size());
		int aCount = Math.min(4, analysisLines.size());

		int bh = 58
				+ (scoreLine.isEmpty() ? 0 : 14)
				+ (rCount * 11)
				+ (aCount > 0 ? (18 + aCount * 11) : 0)
				+ 10;
		bh = Math.max(114, Math.min(h - 32, bh));
		int bx = (w - bw) / 2 - 12;
		int by = (h - bh) / 2 - 4;
		int border = teamWon ? COL_PLAYER : COL_RED;
		g.fill(bx - 2, by - 2, bx + bw + 2, by + bh + 2, border);
		g.fill(bx, by, bx + bw, by + bh, COL_PANEL);

		String title = matchDefeat
				? "ВАДИМ ЗАБРАЛ БАТТЛ (" + vadimPts + " : " + teamPts + ")"
				: (matchWon ? "ВАДИМ ПОВЕРЖЕН! ПОБЕДА (" + teamPts + " : " + vadimPts + ")"
				: (teamWon ? "РАУНД ЗА ВАМИ! (+1)" : "ВАДИМ ЗАБРАЛ РАУНД"));
		drawCenteredScaled(g, font, sans(title), bx + bw / 2f, by + 10, 1.24f, teamWon ? COL_ICE : COL_RED);

		if (teamWon) {
			String mvpName = verdictMvp.isEmpty() ? "КОМАНДА" : verdictMvp.toUpperCase();
			g.fill(bx + 12, by + 29, bx + bw - 12, by + 49, 0xFF0E2B3A);
			g.fill(bx + 12, by + 29, bx + bw - 12, by + 30, COL_PLAYER);
			g.fill(bx + 12, by + 48, bx + bw - 12, by + 49, COL_PLAYER);
			drawCenteredFit(g, font, sans("MVP " + mvpName + " РАЗНЁС ВАДИМА! · СЧЁТ " + teamPts + " : " + vadimPts),
					bx + bw / 2f, by + 34, bw - 32, 0.94f, COL_GOLD, true);
		} else {
			g.fill(bx + 12, by + 29, bx + bw - 12, by + 49, 0xFF3E1018);
			g.fill(bx + 12, by + 29, bx + bw - 12, by + 30, COL_RED);
			g.fill(bx + 12, by + 48, bx + bw - 12, by + 49, COL_RED);
			String bad = verdictWorst.isEmpty() ? "Кто-то" : verdictWorst;
			drawCenteredFit(g, font, sans("ИГРОК " + bad.toUpperCase() + " ОЧ ХУЁВО СДЕЛАЛ!"),
					bx + bw / 2f, by + 34, bw - 32, 1.02f, 0xFFFFFFFF, true);
		}

		float cy = by + 55;
		if (!scoreLine.isEmpty()) {
			drawCenteredFit(g, font, mono(scoreLine), bx + bw / 2f, cy, bw - 24, 0.78f, COL_GOLD, true);
			cy += 14;
		}
		for (int i = 0; i < rCount; i++) {
			drawCenteredFit(g, font, mono(roastLines.get(i)), bx + bw / 2f, cy, bw - 24, 0.75f,
					teamWon ? 0xFF9DF2FF : 0xFFFF9EA6, true);
			cy += 11;
		}
		if (aCount > 0) {
			int divY = Math.round(cy + 2);
			g.fill(bx + 20, divY, bx + bw - 20, divY + 1, teamWon ? 0x556EE6FF : 0x55FF4A4A);
			cy += 6;
			drawCenteredFit(g, font, sans("АНАЛИЗ СУДЬИ:"), bx + bw / 2f, cy, bw - 24, 0.72f, COL_GOLD, true);
			cy += 11;
			for (int i = 0; i < aCount; i++) {
				drawCenteredFit(g, font, mono(analysisLines.get(i)), bx + bw / 2f, cy, bw - 24, 0.73f,
						0xFFE8E6F2, true);
				cy += 11;
			}
		}
	}

	private static void drawTab(GuiGraphics g, Font font, String txt, int x, int bottomY, int fg, int bg) {
		Component c = sans(txt);
		float sc = 0.78f;
		int tw = Math.round(font.width(c) * sc);
		int bw = tw + 10;
		int bh = 12;
		int y = bottomY - bh;
		g.fill(x, y, x + bw, bottomY, bg);
		drawScaled(g, font, c, x + 5, y + 2.5f, sc, fg);
	}

	private static void drawCellText(GuiGraphics g, Font font, String txt, int x, int y, int w, int col, float pop) {
		Component c = sans(txt);
		float baseSc = Math.min(0.95f, (w - 4f) / Math.max(1f, font.width(c)));
		float sc = baseSc * pop;
		g.pose().pushMatrix();
		g.pose().translate(x + w / 2f, y + ROW_H / 2f);
		g.pose().scale(sc, sc);
		g.drawString(font, c, -font.width(c) / 2, -4, col, true);
		g.pose().popMatrix();
	}

	private static void drawOutline(GuiGraphics g, int x0, int y0, int x1, int y1, int col) {
		g.fill(x0, y0, x1, y0 + 1, col);
		g.fill(x0, y1 - 1, x1, y1, col);
		g.fill(x0, y0, x0 + 1, y1, col);
		g.fill(x1 - 1, y0, x1, y1, col);
	}

	private static void drawDisc(GuiGraphics g, int cx, int cy, int r, int col) {
		for (int dy = -r; dy <= r; dy++) {
			int dx = (int) Math.floor(Math.sqrt(r * r - dy * dy));
			g.fill(cx - dx, cy + dy, cx + dx + 1, cy + dy + 1, col);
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

	private static int currentCombo(int mcIdx) {
		if (mcIdx < 0 || mcIdx >= grades.length) return 0;
		int c = 0;
		for (int j = 0; j < 4; j++) {
			int gr = grades[mcIdx][j];
			if (gr == Room6Battle.GRADE_NONE) break;
			if (gr >= Room6Battle.GRADE_OK) c++;
			else c = 0;
		}
		return c;
	}

	/** Формула температуры из FreestyleBattle Round.degrees(acc): +30° (HOT) .. −60° (COLD). */
	private static int degrees(double acc) {
		return (int) Math.round(30.0 - 90.0 * Mth.clamp(acc, 0.0, 1.0));
	}

	private static double smooth(double t) {
		return t * t * (3.0 - 2.0 * t);
	}

	private static int darker(int rgb) {
		int r = Math.round(((rgb >> 16) & 0xFF) * 0.72f);
		int g = Math.round(((rgb >> 8) & 0xFF) * 0.72f);
		int b = Math.round((rgb & 0xFF) * 0.72f);
		return (r << 16) | (g << 8) | b;
	}

	private static int lerpColor(int a, int b, float t) {
		t = Mth.clamp(t, 0f, 1f);
		int ar = (a >> 16) & 0xFF, ag = (a >> 8) & 0xFF, ab = a & 0xFF;
		int br = (b >> 16) & 0xFF, bg = (b >> 8) & 0xFF, bb = b & 0xFF;
		int r = Math.round(ar + (br - ar) * t);
		int g = Math.round(ag + (bg - ag) * t);
		int bl = Math.round(ab + (bb - ab) * t);
		return (r << 16) | (g << 8) | bl;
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
		String[] parts = line.replace("~", " ").replaceAll("[^а-яА-ЯёЁa-zA-Z0-9\\s-]", "").trim().split("\\s+");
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
}
