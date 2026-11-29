package ru.vadim.world;

import com.mojang.math.Transformation;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerEntityEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.event.player.UseEntityCallback;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.particles.DustParticleOptions;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.chat.Component;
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
import ru.vadim.net.HubPayloads;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.UUID;

/**
 * Краш-игра «РАКЕТА ВАДИМ-ИКС» в Комнате 5 «Казино Вадима»:
 *  - ПКМ по пусковой площадке открывает игровой экран в стиле MineVegas + Lucky Jet (Room5CrashScreen):
 *    звёздный график, летящая ракета, гигантский икс, выбор ставки, кнопка СТОП/ПРОБЕЛ и живой список друзей!
 *  - Параллельно в самом 3D-зале казино над пусковой площадкой реально взлетает и взрывается 3D-ракета!
 *  - Общий мультиплеерный кооп-раунд: 4.5 с на ставки → плавный экспоненциальный рост x1.00..x25.00 → рандомный взрыв.
 */
public final class Room5Crash {
	public static final int PAD_X = Room5.CX + 8; // 430
	public static final int PAD_Z = Room5.CZ - 8; // -8
	public static final int PAD_Y = Room5.FLOOR + 1; // 64

	public static final int S_IDLE = 0, S_COUNTDOWN = 1, S_FLYING = 2, S_CRASHED = 3;
	public static final int COUNTDOWN_TICKS = 90; // 4.5 секунды на ставки
	public static final int CRASH_HOLD_TICKS = 64; // 3.2 секунды после взрыва

	private static final String TAG = "vadim_r5_crash";
	private static final String BTN_TAG = "vadim_r5_crash_btn";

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
	private static final Set<UUID> viewers = new HashSet<>();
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

		for (int dx = -2; dx <= 2; dx++) {
			for (int dz = -2; dz <= 2; dz++) {
				for (int y = PAD_Y; y <= Room5.CEIL - 1; y++) {
					set(l, PAD_X + dx, y, PAD_Z + dz, Blocks.AIR.defaultBlockState());
				}
			}
		}

		for (int dx = -1; dx <= 1; dx++) {
			for (int dz = -1; dz <= 1; dz++) {
				boolean corner = Math.abs(dx) == 1 && Math.abs(dz) == 1;
				BlockState st = (dx == 0 && dz == 0) ? obsidian : (corner ? ivory : blackMarble);
				set(l, PAD_X + dx, PAD_Y, PAD_Z + dz, st);
			}
		}
		set(l, PAD_X, PAD_Y + 1, PAD_Z, Blocks.IRON_TRAPDOOR.defaultBlockState());
		for (int dx = -2; dx <= 2; dx++) {
			for (int dz = -2; dz <= 2; dz++) {
				if (Math.abs(dx) == 2 || Math.abs(dz) == 2) {
					set(l, PAD_X + dx, Room5.FLOOR, PAD_Z + dz, (dx == 0 || dz == 0) ? gold : blackMarble);
				}
			}
		}
		for (int dx : new int[]{-1, 1}) {
			for (int dz : new int[]{-1, 1}) {
				set(l, PAD_X + dx, PAD_Y + 1, PAD_Z + dz, Blocks.REDSTONE_TORCH.defaultBlockState());
			}
		}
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

		multBoard = spawnBoard(l, PAD_X + 0.5, PAD_Y + 4.15, PAD_Z + 0.5, 1.35f);
		infoBoard = spawnBoard(l, PAD_X + 0.5, PAD_Y + 3.45, PAD_Z + 0.5, 0.72f);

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
		t.setBackgroundColor(0xA014090B);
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
		broadcastViewers(l.getServer());
	}

	// ======================================================================= события и сеть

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
			if (now - lastClick.getOrDefault(sp.getUUID(), -10L) < 5) return InteractionResult.SUCCESS;
			lastClick.put(sp.getUUID(), now);
			openScreen((ServerLevel) level, sp);
			return InteractionResult.SUCCESS;
		});
		ServerPlayNetworking.registerGlobalReceiver(HubPayloads.Room5CrashAct.TYPE, (payload, ctx) -> {
			ServerPlayer sp = ctx.player();
			MinecraftServer srv = ctx.server();
			srv.execute(() -> {
				ServerLevel l = Places.rooms(srv);
				if (l == null || !Room5.in(sp)) {
					viewers.remove(sp.getUUID());
					return;
				}
				switch (payload.action()) {
					case 0 -> placeBet(l, sp, payload.amount());
					case 1 -> cashOut(l, sp);
					case 2 -> viewers.remove(sp.getUUID());
					default -> {}
				}
			});
		});
	}

	public static void openScreen(ServerLevel l, ServerPlayer p) {
		if (p.isSpectator()) return;
		viewers.add(p.getUUID());
		sendStateTo(p, true);
	}

	private static void placeBet(ServerLevel l, ServerPlayer p, int amount) {
		if (p.isSpectator()) return;
		if (state != S_IDLE && state != S_COUNTDOWN) {
			sendStateTo(p, false);
			return;
		}
		int have = Room5.countChips(p);
		int add = Math.max(0, Math.min(Math.min(amount, 500), have));
		if (add <= 0) {
			p.displayClientMessage(Component.literal("Недостаточно фишек!").withStyle(ChatFormatting.RED), true);
			sendStateTo(p, false);
			return;
		}
		if (!Room5.takeChips(p, add)) return;

		Bet b = bets.computeIfAbsent(p.getUUID(), k -> new Bet(p.getName().getString(), 0));
		b.chips += add;

		l.playSound(null, PAD_X + 0.5, PAD_Y + 1.5, PAD_Z + 0.5, SoundEvents.EXPERIENCE_ORB_PICKUP, SoundSource.BLOCKS, 0.85f, 1.25f);
		l.sendParticles(new DustParticleOptions(0xFACC15, 1.2f), PAD_X + 0.5, PAD_Y + 2.0, PAD_Z + 0.5, 10, 0.4, 0.3, 0.4, 0.03);

		if (state == S_IDLE) {
			state = S_COUNTDOWN;
			stateTick = 0;
		}
		updateBoards();
		broadcastViewers(l.getServer());
	}

	private static void cashOut(ServerLevel l, ServerPlayer p) {
		if (state != S_FLYING) {
			sendStateTo(p, false);
			return;
		}
		Bet b = bets.get(p.getUUID());
		if (b == null || b.cashedOut) {
			sendStateTo(p, false);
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

		updateBoards();
		broadcastViewers(l.getServer());
	}

	private static void broadcastViewers(MinecraftServer server) {
		if (viewers.isEmpty()) return;
		Iterator<UUID> it = viewers.iterator();
		while (it.hasNext()) {
			ServerPlayer sp = server.getPlayerList().getPlayer(it.next());
			if (sp == null || sp.hasDisconnected() || !Room5.in(sp)) {
				it.remove();
				continue;
			}
			sendStateTo(sp, false);
		}
	}

	private static void sendStateTo(ServerPlayer p, boolean open) {
		if (!ServerPlayNetworking.canSend(p, HubPayloads.Room5CrashState.TYPE)) return;
		Bet own = bets.get(p.getUUID());
		int yourBet = own == null ? 0 : own.chips;
		boolean yourCashed = own != null && own.cashedOut;
		double yourCashMult = own == null ? 0.0 : own.cashMult;
		int yourWin = own == null ? 0 : own.wonChips;
		// crashAt отдаём клиенту ТОЛЬКО после взрыва (S_CRASHED), чтобы никто не подсмотрел исход заранее!
		double shownCrash = state == S_CRASHED ? crashAt : 0.0;
		ServerPlayNetworking.send(p, new HubPayloads.Room5CrashState(
				open, state, stateTick, mult, shownCrash,
				Room5.countChips(p), yourBet, yourCashed, yourCashMult, yourWin,
				serializeBets(), serializeHistory()));
	}

	private static String serializeBets() {
		if (bets.isEmpty()) return "";
		StringBuilder sb = new StringBuilder();
		int n = 0;
		for (Bet b : bets.values()) {
			if (n++ >= 6) break;
			if (sb.length() > 0) sb.append(';');
			String cleanName = b.name.replace("|", "").replace(";", "");
			sb.append(cleanName).append('|').append(b.chips).append('|')
					.append(b.cashedOut ? 1 : 0).append('|')
					.append(fmt(b.cashMult)).append('|').append(b.wonChips);
		}
		return sb.toString();
	}

	private static String serializeHistory() {
		if (history.isEmpty()) return "";
		StringBuilder sb = new StringBuilder();
		for (double h : history) {
			if (sb.length() > 0) sb.append(',');
			sb.append(fmt(h));
		}
		return sb.toString();
	}

	// ======================================================================= игровой тик и полёт 3D-ракеты

	private static void tick(MinecraftServer server) {
		ServerLevel l = Places.rooms(server);
		if (l == null) return;
		if (Room5.playersInRoom5(l).isEmpty()) {
			viewers.clear();
			return;
		}
		if (rocketEnt == null || rocketEnt.isRemoved() || playBtn == null || playBtn.isRemoved()) setup(l);

		long now = server.getTickCount();
		switch (state) {
			case S_IDLE -> {
				if (now % 14 == 0) {
					l.sendParticles(ParticleTypes.SMOKE, PAD_X + 0.5, PAD_Y + 1.2, PAD_Z + 0.5, 2, 0.25, 0.05, 0.25, 0.01);
				}
				if (rocketEnt != null && !rocketEnt.isRemoved() && now % 4 == 0) {
					float yaw = (now * 0.03f) % 6.283f;
					rocketEnt.setTransformationInterpolationDelay(0);
					rocketEnt.setTransformationInterpolationDuration(4);
					rocketEnt.setTransformation(new Transformation(null, new Quaternionf().rotateY(yaw), new Vector3f(1.35f), null));
				}
				if (now % 10 == 0 && !viewers.isEmpty()) broadcastViewers(server);
			}
			case S_COUNTDOWN -> {
				stateTick++;
				int rem = COUNTDOWN_TICKS - stateTick;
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
					double jx = (rng.nextDouble() - 0.5) * 0.06;
					double jz = (rng.nextDouble() - 0.5) * 0.06;
					rocketEnt.setPosRotInterpolationDuration(1);
					rocketEnt.setPos(PAD_X + 0.5 + jx, PAD_Y + 1.72, PAD_Z + 0.5 + jz);
				}
				if (stateTick % 2 == 0) broadcastViewers(server);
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

				l.sendParticles(ParticleTypes.FLAME, rx, ry - 0.85, rz, 5, 0.14, 0.12, 0.14, 0.04);
				if (stateTick % 2 == 0) {
					l.sendParticles(ParticleTypes.CAMPFIRE_COSY_SMOKE, rx, ry - 1.0, rz, 2, 0.18, 0.1, 0.18, 0.03);
					l.sendParticles(ParticleTypes.LAVA, rx, ry - 0.85, rz, 1, 0.1, 0.1, 0.1, 0.05);
					updateBoards();
					broadcastViewers(server);
				}
				if (stateTick % 8 == 0) {
					float pitch = (float) Math.min(2.0, 0.65 + Math.log(mult) * 0.45);
					l.playSound(null, rx, ry, rz, SoundEvents.NOTE_BLOCK_CHIME.value(), SoundSource.BLOCKS, 0.65f, pitch);
				}
				if (stateTick % 14 == 0) {
					l.playSound(null, rx, ry, rz, SoundEvents.FIREWORK_ROCKET_LAUNCH, SoundSource.BLOCKS, 0.45f, (float) Math.min(1.8, 0.8 + mult * 0.08));
				}
			}
			case S_CRASHED -> {
				stateTick++;
				if (stateTick % 4 == 0) broadcastViewers(server);
				if (stateTick >= CRASH_HOLD_TICKS) {
					state = S_IDLE;
					stateTick = 0;
					mult = 1.00;
					bets.clear();
					placeRocketOnPad(true);
					updateBoards();
					broadcastViewers(server);
				}
			}
		}
	}

	private static void launch(ServerLevel l) {
		state = S_FLYING;
		stateTick = 0;
		mult = 1.00;
		lastRocketY = PAD_Y + 1.72;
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
		broadcastViewers(l.getServer());
	}

	private static void crash(ServerLevel l) {
		state = S_CRASHED;
		stateTick = 0;
		history.addFirst(crashAt);
		while (history.size() > 8) history.removeLast();

		l.sendParticles(ParticleTypes.EXPLOSION_EMITTER, PAD_X + 0.5, lastRocketY, PAD_Z + 0.5, 2, 0.2, 0.2, 0.2, 0.0);
		l.sendParticles(ParticleTypes.FLAME, PAD_X + 0.5, lastRocketY, PAD_Z + 0.5, 45, 0.8, 0.8, 0.8, 0.22);
		l.sendParticles(ParticleTypes.LAVA, PAD_X + 0.5, lastRocketY, PAD_Z + 0.5, 22, 0.6, 0.6, 0.6, 0.15);
		l.sendParticles(ParticleTypes.LARGE_SMOKE, PAD_X + 0.5, lastRocketY, PAD_Z + 0.5, 24, 0.7, 0.7, 0.7, 0.08);
		l.playSound(null, PAD_X + 0.5, lastRocketY, PAD_Z + 0.5, SoundEvents.GENERIC_EXPLODE.value(), SoundSource.BLOCKS, 1.15f, 0.95f);

		placeRocketOnPad(false);
		updateBoards();
		broadcastViewers(l.getServer());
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
			infoBoard.setText(Component.literal("ПКМ — открыть экран игры (Crash)").withStyle(ChatFormatting.YELLOW));
		} else if (state == S_COUNTDOWN) {
			int sec = Math.max(1, (COUNTDOWN_TICKS - stateTick + 19) / 20);
			multBoard.setText(Component.literal("ПУСК ЧЕРЕЗ " + sec + "...").withStyle(ChatFormatting.AQUA, ChatFormatting.BOLD));
			infoBoard.setText(Component.literal("ПКМ — успей поставить!").withStyle(ChatFormatting.GREEN));
		} else if (state == S_FLYING) {
			ChatFormatting col = mult >= 7.0 ? ChatFormatting.LIGHT_PURPLE
					: mult >= 3.0 ? ChatFormatting.GOLD
					: mult >= 1.5 ? ChatFormatting.GREEN : ChatFormatting.WHITE;
			multBoard.setText(Component.literal("x" + fmt(mult)).withStyle(col, ChatFormatting.BOLD));
			infoBoard.setText(Component.literal("В ПОЛЁТЕ · ПКМ — экран игры").withStyle(ChatFormatting.GRAY));
		} else {
			multBoard.setText(Component.literal("УЛЕТЕЛА x" + fmt(crashAt) + "!").withStyle(ChatFormatting.RED, ChatFormatting.BOLD));
			infoBoard.setText(Component.literal("ПКМ — открыть экран игры").withStyle(ChatFormatting.YELLOW));
		}
	}

	private static String fmt(double v) {
		return String.format(Locale.ROOT, "%.2f", v);
	}
}
