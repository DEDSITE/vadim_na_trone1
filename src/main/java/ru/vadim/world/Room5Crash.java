package ru.vadim.world;

import com.mojang.math.Transformation;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerEntityEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.event.player.UseEntityCallback;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.particles.DustParticleOptions;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.Brightness;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.Display;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.Interaction;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import org.joml.Quaternionf;
import org.joml.Vector3f;
import ru.vadim.VadimNaTrone;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.UUID;

/**
 * Краш-игра «РАКЕТА ВАДИМ-ИКС» в Комнате 5 «Казино Вадима»:
 *  - Полноценная 3D-пусковая площадка с кастомной 3D-ракетой (room5_crash_rocket), которая реально
 *    взлетает вверх под потолок с огнём, дымом и нарастающим гулом!
 *  - Общий кооп-раунд для всех игроков: 4.5 с на ставки (ПКМ = 2 фиш. / Shift = 10 фиш.),
 *    затем ПУСК — множитель x1.00 стремительно растёт и в случайный момент ракета взрывается!
 *  - Любой игрок может в любую секунду нажать ПКМ и мгновенно ЗАБРАТЬ выигрыш (ставка × текущий икс).
 */
public final class Room5Crash {
	public static final int PAD_X = Room5.CX + 8; // 430
	public static final int PAD_Z = Room5.CZ - 8; // -8
	public static final int PAD_Y = Room5.FLOOR + 1; // 64 (подиум на 1 блок выше пола)

	private static final String TAG = "vadim_r5_crash";
	private static final String BTN_TAG = "vadim_r5_crash_btn";

	private static final int S_IDLE = 0, S_COUNTDOWN = 1, S_FLYING = 2, S_CRASHED = 3;
	private static final int COUNTDOWN_TICKS = 90; // 4.5 секунды на ставки
	private static final int CRASH_HOLD_TICKS = 64; // 3.2 секунды после взрыва

	private static final List<Entity> live = new ArrayList<>();
	private static Display.ItemDisplay rocketEnt;
	private static Display.TextDisplay multBoard;
	private static Display.TextDisplay infoBoard;
	private static Interaction playBtn;

	private static int state = S_IDLE;
	private static int stateTick = 0;
	private static double mult = 1.00;
	private static double crashAt = 2.00;
	private static double lastRocketY = PAD_Y + 1.72;
	private static final Random rng = new Random();

	private static final Map<UUID, Bet> bets = new LinkedHashMap<>();
	private static final Deque<Double> history = new ArrayDeque<>();
	private static final Map<UUID, Long> lastClick = new HashMap<>();

	private static final class Bet {
		final String name;
		int chips;
		boolean cashedOut;
		double cashMult;
		int wonChips;

		Bet(String name, int chips) {
			this.name = name;
			this.chips = chips;
		}
	}

	private Room5Crash() {}

	// ======================================================================= постройка площадки

	public static void build(ServerLevel l) {
		BlockState blackMarble = Room5.bs(l, "casinodeco:gold_veined_black_marble", "minecraft:polished_blackstone");
		BlockState obsidian = Room5.bs(l, "casinodeco:obsidian_marble", "minecraft:polished_blackstone_bricks");
		BlockState ivory = Room5.bs(l, "casinodeco:ivory_marble", "minecraft:smooth_quartz");
		BlockState gold = Blocks.GOLD_BLOCK.defaultBlockState();
		BlockState lantern = Room5.bs(l, "mcwlights:green_lamp", "minecraft:lantern");

		// Расчищаем 5×5 до потолка над пусковой площадкой
		for (int dx = -2; dx <= 2; dx++) {
			for (int dz = -2; dz <= 2; dz++) {
				for (int y = PAD_Y; y <= Room5.CEIL - 1; y++) {
					set(l, PAD_X + dx, y, PAD_Z + dz, Blocks.AIR.defaultBlockState());
				}
			}
		}

		// Мраморно-золотой стартовый стол 3×3
		for (int dx = -1; dx <= 1; dx++) {
			for (int dz = -1; dz <= 1; dz++) {
				boolean corner = Math.abs(dx) == 1 && Math.abs(dz) == 1;
				BlockState st = (dx == 0 && dz == 0) ? obsidian : (corner ? ivory : blackMarble);
				set(l, PAD_X + dx, PAD_Y, PAD_Z + dz, st);
			}
		}
		// Решётка стартовой шахты по центру + золотая рамка на полу вокруг 5×5
		set(l, PAD_X, PAD_Y + 1, PAD_Z, Blocks.IRON_TRAPDOOR.defaultBlockState());
		for (int dx = -2; dx <= 2; dx++) {
			for (int dz = -2; dz <= 2; dz++) {
				if (Math.abs(dx) == 2 || Math.abs(dz) == 2) {
					set(l, PAD_X + dx, Room5.FLOOR, PAD_Z + dz, (dx == 0 || dz == 0) ? gold : blackMarble);
				}
			}
		}
		// 4 угловых маячка на пусковом столе
		for (int dx : new int[]{-1, 1}) {
			for (int dz : new int[]{-1, 1}) {
				set(l, PAD_X + dx, PAD_Y + 1, PAD_Z + dz, Blocks.REDSTONE_TORCH.defaultBlockState());
			}
		}
		// Пульт управления с юго-западной стороны (ближе к центру зала и Банку)
		set(l, PAD_X - 2, PAD_Y, PAD_Z, Room5.bs(l, "casinodeco:black_marble_bar", "minecraft:dark_oak_planks"));
		set(l, PAD_X - 2, PAD_Y + 1, PAD_Z, lantern);

		setup(l);
	}

	private static void set(ServerLevel l, int x, int y, int z, BlockState st) {
		l.setBlock(new BlockPos(x, y, z), st, Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE);
	}

	// ======================================================================= энтити площадки

	public static void setup(ServerLevel l) {
		clearEntities(l);

		// 1. 3D-Ракета на стартовом столе
		Display.ItemDisplay r = EntityType.ITEM_DISPLAY.create(l, EntitySpawnReason.TRIGGERED);
		if (r != null) {
			ItemStack st = new ItemStack(Items.PAPER);
			st.set(DataComponents.ITEM_MODEL, VadimNaTrone.id("room5_crash_rocket"));
			r.setItemStack(st);
			r.setItemTransform(ItemDisplayContext.NONE);
			r.setBrightnessOverride(Brightness.FULL_BRIGHT);
			r.setViewRange(3.5f);
			r.setPos(PAD_X + 0.5, PAD_Y + 1.72, PAD_Z + 0.5);
			r.setTransformation(new Transformation(null, null, new Vector3f(1.35f), null));
			r.addTag(TAG);
			live.add(r);
			l.addFreshEntity(r);
			rocketEnt = r;
		}

		// 2. Главный экран множителя + информационное табло с историей
		multBoard = spawnBoard(l, PAD_X + 0.5, PAD_Y + 4.35, PAD_Z + 0.5, 1.45f);
		infoBoard = spawnBoard(l, PAD_X + 0.5, PAD_Y + 3.05, PAD_Z + 0.5, 0.72f);

		// 3. Огромная удобная зона клика прямо над стартовым столом (не промахнёшься в панике!)
		Interaction in = EntityType.INTERACTION.create(l, EntitySpawnReason.TRIGGERED);
		if (in != null) {
			in.setPos(PAD_X + 0.5, PAD_Y, PAD_Z + 0.5);
			in.setWidth(3.4f);
			in.setHeight(3.6f);
			in.setResponse(true);
			in.addTag(TAG);
			in.addTag(BTN_TAG);
			live.add(in);
			l.addFreshEntity(in);
			playBtn = in;
		}

		updateBoards();
	}

	private static Display.TextDisplay spawnBoard(ServerLevel l, double x, double y, double z, float scale) {
		Display.TextDisplay t = EntityType.TEXT_DISPLAY.create(l, EntitySpawnReason.TRIGGERED);
		if (t == null) return null;
		t.setPos(x, y, z);
		t.setBillboardConstraints(Display.BillboardConstraints.VERTICAL);
		t.setBrightnessOverride(Brightness.FULL_BRIGHT);
		t.setBackgroundColor(0xB814090B);
		t.setViewRange(3.2f);
		t.setTransformation(new Transformation(null, null, new Vector3f(scale), null));
		t.addTag(TAG);
		live.add(t);
		l.addFreshEntity(t);
		return t;
	}

	private static void clearEntities(ServerLevel l) {
		for (Entity e : live) if (e != null && !e.isRemoved()) e.discard();
		live.clear();
		rocketEnt = null;
		multBoard = null;
		infoBoard = null;
		playBtn = null;
		List<Entity> stale = new ArrayList<>();
		for (Entity e : l.getAllEntities()) if (e.getTags().contains(TAG)) stale.add(e);
		stale.forEach(Entity::discard);
	}

	public static void reset(ServerLevel l) {
		state = S_IDLE;
		stateTick = 0;
		mult = 1.00;
		bets.clear();
		history.clear();
		placeRocketOnPad(true);
		updateBoards();
	}

	// ======================================================================= события и клики

	public static void register() {
		ServerTickEvents.END_SERVER_TICK.register(Room5Crash::tick);
		ServerEntityEvents.ENTITY_LOAD.register((e, level) -> {
			if (level.dimension() != Places.ROOMS) return;
			if (e.getTags().contains(TAG) && !live.contains(e)) e.discard();
		});
		UseEntityCallback.EVENT.register((player, level, hand, entity, hit) -> {
			if (level.dimension() != Places.ROOMS || hand != InteractionHand.MAIN_HAND) return InteractionResult.PASS;
			if (!entity.getTags().contains(BTN_TAG)) return InteractionResult.PASS;
			if (level.isClientSide() || !(player instanceof ServerPlayer sp)) return InteractionResult.SUCCESS;
			long now = level.getServer().getTickCount();
			// В полёте минимальный дебаунс (2 тика), чтобы кэшаут срабатывал мгновенно!
			int cd = state == S_FLYING ? 2 : 5;
			if (now - lastClick.getOrDefault(sp.getUUID(), -10L) < cd) return InteractionResult.SUCCESS;
			lastClick.put(sp.getUUID(), now);
			onInteract((ServerLevel) level, sp);
			return InteractionResult.SUCCESS;
		});
	}

	private static void onInteract(ServerLevel l, ServerPlayer p) {
		if (p.isSpectator()) return;
		if (state == S_IDLE || state == S_COUNTDOWN) {
			placeBet(l, p);
		} else if (state == S_FLYING) {
			cashOut(l, p);
		} else {
			p.displayClientMessage(Component.literal("Ракета только что рванула — новая на подходе!").withStyle(ChatFormatting.GRAY), true);
		}
	}

	private static void placeBet(ServerLevel l, ServerPlayer p) {
		int have = Room5.countChips(p);
		if (have <= 0) {
			p.displayClientMessage(Component.literal("Нет фишек! Возьми «Кредит кровью» или сходи на Каторгу!").withStyle(ChatFormatting.RED), true);
			return;
		}
		int want = p.isShiftKeyDown() ? 10 : 2;
		int add = Math.min(have, want);
		if (!Room5.takeChips(p, add)) return;

		Bet b = bets.computeIfAbsent(p.getUUID(), k -> new Bet(p.getName().getString(), 0));
		b.chips += add;

		l.playSound(null, PAD_X + 0.5, PAD_Y + 1.5, PAD_Z + 0.5, SoundEvents.EXPERIENCE_ORB_PICKUP, SoundSource.BLOCKS, 0.85f, 1.25f);
		l.sendParticles(new DustParticleOptions(0xFACC15, 1.2f), PAD_X + 0.5, PAD_Y + 2.0, PAD_Z + 0.5, 10, 0.4, 0.3, 0.4, 0.03);
		p.displayClientMessage(Component.literal("Ставка на Ракету: " + b.chips + " фиш. ($" + (b.chips * Room5.CHIP_VALUE) + ") · Жми ПКМ в полёте, чтобы СТОПНУТЬ!")
				.withStyle(ChatFormatting.GOLD, ChatFormatting.BOLD), true);

		if (state == S_IDLE) {
			state = S_COUNTDOWN;
			stateTick = 0;
		}
		updateBoards();
	}

	private static void cashOut(ServerLevel l, ServerPlayer p) {
		Bet b = bets.get(p.getUUID());
		if (b == null) {
			p.displayClientMessage(Component.literal("Ты не ставил на этот полёт — жди следующий старт!").withStyle(ChatFormatting.GRAY), true);
			return;
		}
		if (b.cashedOut) {
			p.displayClientMessage(Component.literal("Ты уже забрал выигрыш на x" + fmt(b.cashMult) + " (+" + b.wonChips + " фиш.)!").withStyle(ChatFormatting.GREEN), true);
			return;
		}
		b.cashedOut = true;
		b.cashMult = mult;
		int winChips = Math.max(b.chips, (int) Math.floor(b.chips * mult));
		b.wonChips = winChips;
		Room5.giveChips(p, winChips);

		l.playSound(null, p.getX(), p.getY() + 1.0, p.getZ(), SoundEvents.TOTEM_USE, SoundSource.PLAYERS, 0.55f, 1.35f);
		l.playSound(null, PAD_X + 0.5, PAD_Y + 2.0, PAD_Z + 0.5, SoundEvents.PLAYER_LEVELUP, SoundSource.BLOCKS, 0.7f, 1.5f);
		l.sendParticles(ParticleTypes.TOTEM_OF_UNDYING, p.getX(), p.getY() + 1.2, p.getZ(), 24, 0.4, 0.5, 0.4, 0.15);

		int profit = (winChips - b.chips) * Room5.CHIP_VALUE;
		p.displayClientMessage(Component.literal("СТОП НА x" + fmt(mult) + "! Забрал " + winChips + " фиш. ($" + (winChips * Room5.CHIP_VALUE)
				+ (profit > 0 ? ", профит +$" + profit : "") + ")!").withStyle(ChatFormatting.GREEN, ChatFormatting.BOLD), true);
		updateBoards();
	}

	// ======================================================================= игровой тик и полёт 3D-ракеты

	private static void tick(MinecraftServer server) {
		ServerLevel l = Places.rooms(server);
		if (l == null) return;
		if (Room5.playersInRoom5(l).isEmpty()) return;
		if (rocketEnt == null || rocketEnt.isRemoved() || playBtn == null || playBtn.isRemoved()) setup(l);

		long now = server.getTickCount();
		switch (state) {
			case S_IDLE -> {
				// Лёгкий дымок и плавное покачивание на стартовом столе
				if (now % 14 == 0) {
					l.sendParticles(ParticleTypes.SMOKE, PAD_X + 0.5, PAD_Y + 1.2, PAD_Z + 0.5, 2, 0.25, 0.05, 0.25, 0.01);
				}
				if (rocketEnt != null && !rocketEnt.isRemoved() && now % 4 == 0) {
					float yaw = (now * 0.03f) % 6.283f;
					rocketEnt.setTransformationInterpolationDelay(0);
					rocketEnt.setTransformationInterpolationDuration(4);
					rocketEnt.setTransformation(new Transformation(null, new Quaternionf().rotateY(yaw), new Vector3f(1.35f), null));
				}
			}
			case S_COUNTDOWN -> {
				stateTick++;
				int rem = COUNTDOWN_TICKS - stateTick;
				// Разогрев двигателя — искры и писк обратного отсчёта
				if (stateTick % 3 == 0) {
					l.sendParticles(ParticleTypes.FLAME, PAD_X + 0.5, PAD_Y + 1.15, PAD_Z + 0.5, 3, 0.22, 0.05, 0.22, 0.02);
					l.sendParticles(ParticleTypes.CAMPFIRE_COSY_SMOKE, PAD_X + 0.5, PAD_Y + 1.2, PAD_Z + 0.5, 1, 0.25, 0.05, 0.25, 0.02);
				}
				if (rem == 80 || rem == 60 || rem == 40 || rem == 20) {
					float pitch = 0.85f + (80 - rem) * 0.008f;
					l.playSound(null, PAD_X + 0.5, PAD_Y + 2.0, PAD_Z + 0.5, SoundEvents.NOTE_BLOCK_PLING.value(), SoundSource.BLOCKS, 0.9f, pitch);
					updateBoards();
				}
				if (rocketEnt != null && !rocketEnt.isRemoved()) {
					// Вибрация перед стартом!
					double jx = (rng.nextDouble() - 0.5) * 0.06;
					double jz = (rng.nextDouble() - 0.5) * 0.06;
					rocketEnt.setPosRotInterpolationDuration(1);
					rocketEnt.setPos(PAD_X + 0.5 + jx, PAD_Y + 1.72, PAD_Z + 0.5 + jz);
				}
				if (stateTick >= COUNTDOWN_TICKS) {
					launch(l);
				}
			}
			case S_FLYING -> {
				stateTick++;
				double sec = stateTick / 20.0;
				mult = Math.exp(0.115 * sec + 0.008 * sec * sec);

				if (mult >= crashAt) {
					mult = crashAt;
					crash(l);
					return;
				}

				// Плавный взлёт 3D-ракеты вверх (до 6.2 блоков над стартовым столом!)
				double lift = Math.min(5.2, Math.log(mult) * 2.25);
				double ry = PAD_Y + 1.72 + lift;
				lastRocketY = ry;
				double wobble = Math.min(0.12, 0.03 + lift * 0.015);
				double rx = PAD_X + 0.5 + Math.sin(stateTick * 0.9) * wobble;
				double rz = PAD_Z + 0.5 + Math.cos(stateTick * 1.1) * wobble;
				if (rocketEnt != null && !rocketEnt.isRemoved()) {
					rocketEnt.setPosRotInterpolationDuration(2);
					rocketEnt.setPos(rx, ry, rz);
					rocketEnt.setTransformationInterpolationDelay(0);
					rocketEnt.setTransformationInterpolationDuration(2);
					float spin = (stateTick * 0.16f) % 6.283f;
					float tilt = (float) Math.sin(stateTick * 0.45) * 0.07f;
					rocketEnt.setTransformation(new Transformation(null,
							new Quaternionf().rotateY(spin).rotateZ(tilt), new Vector3f(1.35f), null));
				}

				// Огненный шлейф из сопла ракеты
				l.sendParticles(ParticleTypes.FLAME, rx, ry - 0.85, rz, 5, 0.14, 0.12, 0.14, 0.04);
				if (stateTick % 2 == 0) {
					l.sendParticles(ParticleTypes.CAMPFIRE_COSY_SMOKE, rx, ry - 1.0, rz, 2, 0.18, 0.1, 0.18, 0.03);
					l.sendParticles(ParticleTypes.LAVA, rx, ry - 0.85, rz, 1, 0.1, 0.1, 0.1, 0.05);
				}
				// Нарастающий по высоте звук полёта
				if (stateTick % 8 == 0) {
					float pitch = (float) Math.min(2.0, 0.65 + Math.log(mult) * 0.45);
					l.playSound(null, rx, ry, rz, SoundEvents.NOTE_BLOCK_CHIME.value(), SoundSource.BLOCKS, 0.65f, pitch);
				}
				if (stateTick % 14 == 0) {
					l.playSound(null, rx, ry, rz, SoundEvents.FIREWORK_ROCKET_LAUNCH, SoundSource.BLOCKS, 0.45f, (float) Math.min(1.8, 0.8 + mult * 0.08));
				}

				// Живое табло и action bar всем участникам!
				if (stateTick % 2 == 0) {
					updateBoards();
					for (Map.Entry<UUID, Bet> e : bets.entrySet()) {
						Bet b = e.getValue();
						if (b.cashedOut) continue;
						ServerPlayer sp = server.getPlayerList().getPlayer(e.getKey());
						if (sp == null) continue;
						int estChips = Math.max(b.chips, (int) Math.floor(b.chips * mult));
						sp.displayClientMessage(Component.literal("РАКЕТА x" + fmt(mult) + " · Заберёшь: " + estChips + " фиш. ($" + (estChips * Room5.CHIP_VALUE) + ") · ПКМ — СТОП!")
								.withStyle(mult >= 3.0 ? ChatFormatting.GOLD : ChatFormatting.GREEN, ChatFormatting.BOLD), true);
					}
				}
			}
			case S_CRASHED -> {
				stateTick++;
				if (stateTick >= CRASH_HOLD_TICKS) {
					state = S_IDLE;
					stateTick = 0;
					mult = 1.00;
					bets.clear();
					placeRocketOnPad(true);
					updateBoards();
				}
			}
		}
	}

	private static void launch(ServerLevel l) {
		state = S_FLYING;
		stateTick = 0;
		mult = 1.00;
		lastRocketY = PAD_Y + 1.72;
		// Честное азартное распределение краш-игры (~4% мгновенный краш, ~50% >1.92x, ~20% >4.8x, до x25!)
		double u = rng.nextDouble();
		if (u < 0.045) {
			crashAt = 1.01 + rng.nextDouble() * 0.04;
		} else {
			crashAt = Math.min(25.0, Math.max(1.06, Math.floor((0.96 / (1.0 - u)) * 100.0) / 100.0));
		}
		l.playSound(null, PAD_X + 0.5, PAD_Y + 2.0, PAD_Z + 0.5, SoundEvents.FIREWORK_ROCKET_LAUNCH, SoundSource.BLOCKS, 1.15f, 0.85f);
		l.playSound(null, PAD_X + 0.5, PAD_Y + 2.0, PAD_Z + 0.5, SoundEvents.BLAZE_SHOOT, SoundSource.BLOCKS, 0.8f, 0.7f);
		l.sendParticles(ParticleTypes.FLAME, PAD_X + 0.5, PAD_Y + 1.3, PAD_Z + 0.5, 28, 0.5, 0.2, 0.5, 0.12);
		updateBoards();
	}

	private static void crash(ServerLevel l) {
		state = S_CRASHED;
		stateTick = 0;
		history.addFirst(crashAt);
		while (history.size() > 5) history.removeLast();

		// Эпичный взрыв прямо там, где была ракета!
		l.sendParticles(ParticleTypes.EXPLOSION_EMITTER, PAD_X + 0.5, lastRocketY, PAD_Z + 0.5, 2, 0.2, 0.2, 0.2, 0.0);
		l.sendParticles(ParticleTypes.FLAME, PAD_X + 0.5, lastRocketY, PAD_Z + 0.5, 45, 0.8, 0.8, 0.8, 0.22);
		l.sendParticles(ParticleTypes.LAVA, PAD_X + 0.5, lastRocketY, PAD_Z + 0.5, 22, 0.6, 0.6, 0.6, 0.15);
		l.sendParticles(ParticleTypes.LARGE_SMOKE, PAD_X + 0.5, lastRocketY, PAD_Z + 0.5, 24, 0.7, 0.7, 0.7, 0.08);
		l.playSound(null, PAD_X + 0.5, lastRocketY, PAD_Z + 0.5, SoundEvents.GENERIC_EXPLODE.value(), SoundSource.BLOCKS, 1.15f, 0.95f);

		// Прячем взорвавшуюся ракету до следующего раунда
		placeRocketOnPad(false);

		MinecraftServer server = l.getServer();
		for (Map.Entry<UUID, Bet> e : bets.entrySet()) {
			Bet b = e.getValue();
			if (b.cashedOut) continue;
			ServerPlayer sp = server.getPlayerList().getPlayer(e.getKey());
			if (sp != null) {
				sp.displayClientMessage(Component.literal("РАКЕТА УЛЕТЕЛА НА x" + fmt(crashAt) + "! Сгорело " + b.chips + " фиш. (-$" + (b.chips * Room5.CHIP_VALUE) + ")!")
						.withStyle(ChatFormatting.RED, ChatFormatting.BOLD), true);
			}
		}
		updateBoards();
	}

	private static void placeRocketOnPad(boolean visible) {
		if (rocketEnt == null || rocketEnt.isRemoved()) return;
		rocketEnt.setPosRotInterpolationDuration(0);
		rocketEnt.setTransformationInterpolationDelay(0);
		rocketEnt.setTransformationInterpolationDuration(0);
		rocketEnt.setPos(PAD_X + 0.5, PAD_Y + 1.72, PAD_Z + 0.5);
		rocketEnt.setTransformation(new Transformation(null, null, new Vector3f(visible ? 1.35f : 0.001f), null));
	}

	private static void updateBoards() {
		if (multBoard == null || multBoard.isRemoved() || infoBoard == null || infoBoard.isRemoved()) return;

		if (state == S_IDLE) {
			multBoard.setText(Component.literal("РАКЕТА «ВАДИМ-ИКС»").withStyle(ChatFormatting.GOLD, ChatFormatting.BOLD));
			MutableComponent info = Component.literal("ПКМ: поставить 2 фиш. ($" + (2 * Room5.CHIP_VALUE) + ") · Shift: 10 фиш.\n")
					.withStyle(ChatFormatting.YELLOW)
					.append(Component.literal("В полёте жми ПКМ в любой момент, чтобы ЗАБРАТЬ!\n").withStyle(ChatFormatting.GREEN));
			appendHistory(info);
			infoBoard.setText(info);
		} else if (state == S_COUNTDOWN) {
			int sec = Math.max(1, (COUNTDOWN_TICKS - stateTick + 19) / 20);
			multBoard.setText(Component.literal("ПУСК ЧЕРЕЗ " + sec + "...").withStyle(ChatFormatting.AQUA, ChatFormatting.BOLD));
			MutableComponent info = Component.literal("Докинь фишки: ПКМ (+2) · Shift (+10)\n").withStyle(ChatFormatting.YELLOW);
			appendBets(info);
			appendHistory(info);
			infoBoard.setText(info);
		} else if (state == S_FLYING) {
			ChatFormatting col = mult >= 7.0 ? ChatFormatting.LIGHT_PURPLE
					: mult >= 3.0 ? ChatFormatting.GOLD
					: mult >= 1.5 ? ChatFormatting.GREEN : ChatFormatting.WHITE;
			multBoard.setText(Component.literal("x" + fmt(mult)).withStyle(col, ChatFormatting.BOLD));
			MutableComponent info = Component.literal("[ ПКМ — СТОП / ЗАБРАТЬ ВЫИГРЫШ! ]\n").withStyle(ChatFormatting.GREEN, ChatFormatting.BOLD);
			appendBets(info);
			infoBoard.setText(info);
		} else {
			multBoard.setText(Component.literal("УЛЕТЕЛА НА x" + fmt(crashAt) + "!").withStyle(ChatFormatting.RED, ChatFormatting.BOLD));
			MutableComponent info = Component.empty();
			appendBets(info);
			appendHistory(info);
			infoBoard.setText(info);
		}
	}

	private static void appendBets(MutableComponent out) {
		int shown = 0;
		for (Bet b : bets.values()) {
			if (shown++ >= 4) break;
			if (b.cashedOut) {
				out.append(Component.literal(b.name + ": ЗАБРАЛ x" + fmt(b.cashMult) + " (+" + b.wonChips + " фиш.)\n").withStyle(ChatFormatting.GREEN));
			} else if (state == S_CRASHED) {
				out.append(Component.literal(b.name + ": СГОРЕЛ (-" + b.chips + " фиш.)\n").withStyle(ChatFormatting.RED));
			} else if (state == S_FLYING) {
				int est = Math.max(b.chips, (int) Math.floor(b.chips * mult));
				out.append(Component.literal(b.name + ": " + b.chips + " -> " + est + " фиш. ($" + (est * Room5.CHIP_VALUE) + ")\n").withStyle(ChatFormatting.WHITE));
			} else {
				out.append(Component.literal(b.name + ": " + b.chips + " фиш. ($" + (b.chips * Room5.CHIP_VALUE) + ")\n").withStyle(ChatFormatting.GOLD));
			}
		}
	}

	private static void appendHistory(MutableComponent out) {
		if (history.isEmpty()) return;
		out.append(Component.literal("История: ").withStyle(ChatFormatting.GRAY));
		boolean first = true;
		for (double h : history) {
			if (!first) out.append(Component.literal(" · ").withStyle(ChatFormatting.DARK_GRAY));
			first = false;
			ChatFormatting c = h >= 5.0 ? ChatFormatting.GOLD : h >= 2.0 ? ChatFormatting.GREEN : ChatFormatting.RED;
			out.append(Component.literal("x" + fmt(h)).withStyle(c));
		}
	}

	private static String fmt(double v) {
		return String.format(Locale.ROOT, "%.2f", v);
	}
}
