package ru.vadim.world;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerEntityEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.event.player.UseBlockCallback;
import net.fabricmc.fabric.api.event.player.UseItemCallback;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ClientboundSoundPacket;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.saveddata.SavedDataType;
import net.minecraft.world.phys.Vec3;
import ru.vadim.VadimNaTrone;
import ru.vadim.block.Room4Blocks;
import ru.vadim.item.ModItems;
import ru.vadim.net.HubPayloads;
import ru.vadim.sound.ModSounds;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.UUID;

/**
 * Комната 4 «Бэкрумс», этап 7в: связист — 3 аварийных красных телефона (по одному на сектор), локатор телефона (работает только в руке,
 * пищит с 40 блоков и чаще по мере приближения) и панель 3-значного кода выхода у лифта.
 * КРИТИЧНО: звонок телефона, писк локатора и реплики Вадима из трубки шлются через ClientboundSoundPacket СТРОГО только связисту —
 * остальные игроки не слышат вообще ничего.
 */
public final class Room4Signal {
	public static final int H_PHONE = 80, H_PHONE_DEAD = 81, H_KEYPAD = 82, H_EXIT_OPEN = 83;
	static final double LOCATOR_RANGE = 40.0;
	/** 3 режима локатора Связиста (переключение ПКМ в воздух): 0 телефон, 1 щиток, 2 предохранитель. */
	static final int MODE_PHONE = 0, MODE_BOX = 1, MODE_FUSE = 2;
	static final String[] MODE_NAMES = {"ТЕЛЕФОН", "ЩИТОК", "ПРЕДОХРАНИТЕЛЬ"};
	static BlockPos[] phones;
	static Direction[] phoneFacing;
	static BlockPos keypadPos;
	static long seedFor = Long.MIN_VALUE;
	static final Map<UUID, Long> nextBeep = new HashMap<>();
	static final Map<UUID, Integer> locatorMode = new HashMap<>();
	static final Map<UUID, Long> lastModeSwitch = new HashMap<>();

	private Room4Signal() {}

	// ======================================================================= планировка телефонов и панели кода

	static void compute(ServerLevel l) {
		Room4.Layout lay = Room4.layout(l);
		Room4Power.compute(l);
		if (seedFor == lay.seed && phones != null) return;
		seedFor = lay.seed;
		Random r = new Random(lay.seed * 29 + 17);
		phones = new BlockPos[3];
		phoneFacing = new Direction[3];
		for (int s = 0; s < 3; s++) {
			int[] sp = Room4.SPAWN_CELLS[s];
			BlockPos bx = Room4Power.boxes != null ? Room4Power.boxes[s] : null;
			int bi = bx == null ? -1 : (bx.getX() - Room4.X0) / Room4.CELL;
			int bj = bx == null ? -1 : (bx.getZ() - Room4.Z0) / Room4.CELL;
			List<int[]> farCells = new ArrayList<>(), fallback = new ArrayList<>();
			for (int i = 0; i < Room4.N; i++) for (int j = 0; j < Room4.N; j++) {
				if (Room4.sector(i, j) != s || (i == sp[0] && j == sp[1])
						|| Room4.inside(i, j, Room4.HALL_I0, Room4.HALL_I1, Room4.HALL_J0, Room4.HALL_J1)) continue;
				if (i == bi && j == bj) continue;
				int d = Math.max(Math.abs(i - sp[0]), Math.abs(j - sp[1]));
				if (lay.dark[i][j] == 0 && d >= 2) farCells.add(new int[]{i, j});
				else if (lay.dark[i][j] == 0) fallback.add(new int[]{i, j});
			}
			java.util.Collections.shuffle(farCells, r);
			java.util.Collections.shuffle(fallback, r);
			farCells.addAll(fallback);
			for (int[] c : farCells) if (findWall(lay, c[0], c[1], s)) break;
			if (phones[s] == null) VadimNaTrone.LOG.error("[room4] не нашлось места под телефон сектора {}", s + 1);
		}
		int cx = (int) Math.floor(Room4.LIFT.x), cz = (int) Math.floor(Room4.LIFT.z);
		keypadPos = new BlockPos(cx + 1, Room4.FLOOR + 2, cz + 2);
	}

	private static boolean findWall(Room4.Layout lay, int i, int j, int s) {
		int x0 = Room4.X0 + i * Room4.CELL, z0 = Room4.Z0 + j * Room4.CELL;
		for (int k = 3; k <= 7; k++) {
			int[][] tries = {{x0 + k, z0, 0, 1}, {x0 + k, z0 + Room4.CELL, 0, -1}, {x0, z0 + k, 1, 0}, {x0 + Room4.CELL, z0 + k, -1, 0}};
			for (int[] t : tries) {
				int x = t[0], z = t[1], dx = t[2], dz = t[3];
				if (!lay.wallAt(x, z) || lay.wallAt(x + dx, z + dz)) continue;
				if (!lay.wallAt(x + dz, z + dx) || !lay.wallAt(x - dz, z - dx)) continue;
				BlockPos cand = new BlockPos(x, Room4.FLOOR + 2, z);
				if (Room4Power.boxes != null && cand.equals(Room4Power.boxes[s])) continue;
				phones[s] = cand;
				phoneFacing[s] = dx == 1 ? Direction.EAST : dx == -1 ? Direction.WEST : dz == 1 ? Direction.SOUTH : Direction.NORTH;
				return true;
			}
		}
		return false;
	}

	/** Из Room4.build: ставит 3 аварийных красных телефона и панель кода у лифта. */
	public static void place(ServerLevel l) {
		compute(l);
		SState st = state(l.getServer());
		ensureCode(st, l.getServer().overworld().getSeed());
		for (int s = 0; s < 3; s++) if (phones[s] != null) {
			boolean ring = Room4Power.powered(l.getServer(), s) && st.heard.get(s) == 0;
			l.setBlock(phones[s], Room4Blocks.PHONE.defaultBlockState()
					.setValue(Room4Blocks.FuseBox.FACING, phoneFacing[s])
					.setValue(Room4Blocks.FuseBox.POWERED, ring), Block.UPDATE_CLIENTS);
		}
		if (Room4Operator.exitFound(l.getServer())) {
			placeKeypad(l);
			setLiftDoors(l, st.unlocked);
		}
	}

	/** Ставит панель кода на фасаде лифта (когда Оператор проявил скрытый выход). */
	public static void placeKeypad(ServerLevel l) {
		compute(l);
		SState st = state(l.getServer());
		l.setBlock(keypadPos, Room4Blocks.KEYPAD.defaultBlockState()
				.setValue(Room4Blocks.Keypad.FACING, Direction.SOUTH)
				.setValue(Room4Blocks.Keypad.OPEN, st.unlocked), Block.UPDATE_CLIENTS);
	}

	private static void ensureCode(SState st, long seed) {
		if (st.code.size() == 3) return;
		st.code.clear();
		Random r = new Random(seed ^ System.nanoTime());
		for (int k = 0; k < 3; k++) st.code.add(r.nextInt(10));
		st.setDirty();
	}

	// ======================================================================= регистрация

	public static void register() {
		ServerTickEvents.END_SERVER_TICK.register(Room4Signal::tick);
		// локатор нельзя выбросить в комнате 4 — возвращается связисту
		ServerEntityEvents.ENTITY_LOAD.register((e, level) -> {
			if (level.dimension() == Places.ROOMS && e instanceof ItemEntity ie && ie.getItem().is(ModItems.LOCATOR)) {
				ie.discard();
				for (ServerPlayer p : level.players()) if (Room4Power.in(p) && Room4Power.role(p) == Room4Power.SIGNAL) giveLocator(p);
			}
		});
		UseBlockCallback.EVENT.register((player, level, hand, hit) -> {
			if (level.dimension() != Places.ROOMS || hand != InteractionHand.MAIN_HAND) return InteractionResult.PASS;
			BlockState bs = level.getBlockState(hit.getBlockPos());
			if (bs.is(Room4Blocks.PHONE)) {
				if (!level.isClientSide() && player instanceof ServerPlayer sp) usePhone((ServerLevel) level, sp, hit.getBlockPos());
				return InteractionResult.SUCCESS;
			}
			if (bs.is(Room4Blocks.KEYPAD)) {
				if (!level.isClientSide() && player instanceof ServerPlayer sp) useKeypad((ServerLevel) level, sp);
				return InteractionResult.SUCCESS;
			}
			return InteractionResult.PASS;
		});
		ServerPlayNetworking.registerGlobalReceiver(HubPayloads.Room4KeypadAct.TYPE, (p, ctx) -> ctx.server().execute(() -> keypadAct(ctx.player(), p.code())));
		// ПКМ с локатором в руке — переключение между 3 режимами (Телефон / Щиток / Предохранитель)
		UseItemCallback.EVENT.register((player, level, hand) -> {
			if (level.dimension() != Places.ROOMS || hand != InteractionHand.MAIN_HAND) return InteractionResult.PASS;
			if (!player.getItemInHand(hand).is(ModItems.LOCATOR)) return InteractionResult.PASS;
			if (!level.isClientSide() && player instanceof ServerPlayer sp && (isSignal(sp) || sp.isCreative())) {
				long now = level.getServer().getTickCount();
				if (now - lastModeSwitch.getOrDefault(sp.getUUID(), -20L) >= 6) {
					lastModeSwitch.put(sp.getUUID(), now);
					int next = (locatorMode.getOrDefault(sp.getUUID(), MODE_PHONE) + 1) % 3;
					locatorMode.put(sp.getUUID(), next);
					sp.connection.send(new ClientboundSoundPacket(BuiltInRegistries.SOUND_EVENT.wrapAsHolder(SoundEvents.UI_BUTTON_CLICK.value()),
							SoundSource.MASTER, sp.getX(), sp.getEyeY(), sp.getZ(), 0.65f, 0.9f + next * 0.2f, level.getRandom().nextLong()));
					showMode(sp, next);
				}
			}
			return InteractionResult.SUCCESS;
		});
	}

	private static void showMode(ServerPlayer p, int mode) {
		ChatFormatting col = mode == MODE_PHONE ? ChatFormatting.RED : mode == MODE_BOX ? ChatFormatting.GOLD : ChatFormatting.AQUA;
		p.displayClientMessage(Component.literal("Локатор [ПКМ]: ").withStyle(ChatFormatting.GRAY)
				.append(Component.literal(MODE_NAMES[mode]).withStyle(col, ChatFormatting.BOLD)), true);
	}

	/** Выдать или забрать локатор при назначении роли. */
	public static void onRole(ServerPlayer p, int role) {
		if (role == Room4Power.SIGNAL) giveLocator(p);
		else removeLocator(p);
	}

	public static void giveLocator(ServerPlayer p) {
		if (p.getInventory().contains(new ItemStack(ModItems.LOCATOR))) return;
		if (!p.getInventory().add(new ItemStack(ModItems.LOCATOR))) p.drop(new ItemStack(ModItems.LOCATOR), false);
	}

	private static void removeLocator(ServerPlayer p) {
		for (int i = 0; i < p.getInventory().getContainerSize(); i++) {
			if (p.getInventory().getItem(i).is(ModItems.LOCATOR)) p.getInventory().setItem(i, ItemStack.EMPTY);
		}
	}

	private static boolean isSignal(ServerPlayer p) {
		return Room4Power.role(p) == Room4Power.SIGNAL;
	}

	// ======================================================================= телефоны и панель кода

	private static int sectorOfPhone(BlockPos pos) {
		if (phones == null) return -1;
		for (int s = 0; s < 3; s++) if (pos.equals(phones[s])) return s;
		return -1;
	}

	private static void usePhone(ServerLevel l, ServerPlayer p, BlockPos pos) {
		compute(l);
		int s = sectorOfPhone(pos);
		if (s < 0) return;
		if (!isSignal(p) && !p.isCreative()) { Room4Power.timed(p, Room4Power.H_NOT_YOURS, 60); return; }
		if (!Room4Power.powered(l.getServer(), s)) { Room4Power.timed(p, H_PHONE_DEAD, 70); return; }
		SState st = state(l.getServer());
		ensureCode(st, l.getServer().overworld().getSeed());
		if (st.heard.get(s) == 0) {
			st.heard.set(s, 1);
			st.setDirty();
			setPhoneLamp(l, s, false);
		}
		int digit = st.code.get(s);
		// Звук голоса Вадима — СТРОГО только связисту (ClientboundSoundPacket)
		p.connection.send(new ClientboundSoundPacket(BuiltInRegistries.SOUND_EVENT.wrapAsHolder(ModSounds.ROOM4_VOICE[digit]),
				SoundSource.MASTER, p.getX(), p.getEyeY(), p.getZ(), 1f, 1f, l.getRandom().nextLong()));
		if (ServerPlayNetworking.canSend(p, HubPayloads.Room4Digit.TYPE))
			ServerPlayNetworking.send(p, new HubPayloads.Room4Digit(s + 1, digit));
	}

	private static void useKeypad(ServerLevel l, ServerPlayer p) {
		compute(l);
		if (!isSignal(p) && !p.isCreative()) { Room4Power.timed(p, Room4Power.H_NOT_YOURS, 60); return; }
		SState st = state(l.getServer());
		if (st.unlocked) { Room4Power.timed(p, H_EXIT_OPEN, 60); return; }
		if (ServerPlayNetworking.canSend(p, HubPayloads.Room4Keypad.TYPE))
			ServerPlayNetworking.send(p, new HubPayloads.Room4Keypad(0));
	}

	private static void keypadAct(ServerPlayer p, String entered) {
		ServerLevel l = (ServerLevel) p.level();
		if (!Room4Power.in(p)) return;
		if (!isSignal(p) && !p.isCreative()) return;
		compute(l);
		if (p.distanceToSqr(Vec3.atCenterOf(keypadPos)) > 7 * 7) return;
		SState st = state(l.getServer());
		ensureCode(st, l.getServer().overworld().getSeed());
		if (st.unlocked) return;
		String want = codeString(l.getServer());
		if (want.equals(entered)) {
			st.unlocked = true;
			st.setDirty();
			BlockState kb = l.getBlockState(keypadPos);
			if (kb.is(Room4Blocks.KEYPAD)) l.setBlock(keypadPos, kb.setValue(Room4Blocks.Keypad.OPEN, true), Block.UPDATE_CLIENTS);
			setLiftDoors(l, true);
			l.playSound(null, keypadPos, SoundEvents.IRON_DOOR_OPEN, SoundSource.BLOCKS, 1f, 0.85f);
			// Позиционная моно-сирена строго от лифта (attenuation_distance=60 в sounds.json → ровно 60 блоков)
			l.playSound(null, Room4.LIFT.x, Room4.LIFT.y + 2.0, Room4.LIFT.z, ModSounds.ROOM4_ALARM, SoundSource.BLOCKS, 1.0f, 1.0f);
			Room4Final.onLiftUnlocked(l);
			if (ServerPlayNetworking.canSend(p, HubPayloads.Room4Keypad.TYPE))
				ServerPlayNetworking.send(p, new HubPayloads.Room4Keypad(2));
			for (ServerPlayer o : l.players()) if (Room4Power.in(o)) Room4Power.timed(o, H_EXIT_OPEN, 120);
		} else {
			l.playSound(null, keypadPos, SoundEvents.NOTE_BLOCK_BASS.value(), SoundSource.BLOCKS, 0.9f, 0.5f);
			if (ServerPlayNetworking.canSend(p, HubPayloads.Room4Keypad.TYPE))
				ServerPlayNetworking.send(p, new HubPayloads.Room4Keypad(1));
		}
	}

	private static void setPhoneLamp(ServerLevel l, int s, boolean on) {
		if (phones == null || phones[s] == null) return;
		BlockState b = l.getBlockState(phones[s]);
		if (b.is(Room4Blocks.PHONE) && b.getValue(Room4Blocks.FuseBox.POWERED) != on)
			l.setBlock(phones[s], b.setValue(Room4Blocks.FuseBox.POWERED, on), Block.UPDATE_CLIENTS);
	}

	public static void setLiftDoors(ServerLevel l, boolean open) {
		int cx = (int) Math.floor(Room4.LIFT.x), cz = (int) Math.floor(Room4.LIFT.z);
		for (int x : new int[]{cx - 1, cx}) {
			for (int y : new int[]{Room4.FLOOR + 1, Room4.FLOOR + 2}) {
				BlockPos dp = new BlockPos(x, y, cz + 2);
				BlockState bs = l.getBlockState(dp);
				if (bs.is(Blocks.IRON_DOOR) && bs.getValue(DoorBlock.OPEN) != open)
					l.setBlock(dp, bs.setValue(DoorBlock.OPEN, open), Block.UPDATE_CLIENTS);
			}
		}
	}

	// ======================================================================= тик: звонки и локатор (ТОЛЬКО связисту!)

	private static void tick(MinecraftServer server) {
		ServerLevel l = Places.rooms(server);
		if (l == null) return;
		List<ServerPlayer> here = new ArrayList<>();
		for (ServerPlayer p : l.players()) if (Room4Power.in(p)) here.add(p);
		if (here.isEmpty()) return;
		compute(l);
		SState st = state(server);
		ensureCode(st, server.overworld().getSeed());
		long now = server.getTickCount();

		// Сирена от лифта (60 блоков, позиционно): повторяется, пока выход открыт кодом и лифт ещё не уехал
		if (st.unlocked && !Room4Final.liftBusy() && !Room4Final.won(server) && now % 240 == 0) {
			l.playSound(null, Room4.LIFT.x, Room4.LIFT.y + 2.0, Room4.LIFT.z, ModSounds.ROOM4_ALARM, SoundSource.BLOCKS, 1.0f, 1.0f);
		}

		// 1. Синхронизация тревожных ламп и звонок телефонов (СТРОГО только связисту!)
		if (now % 20 == 0) {
			for (int s = 0; s < 3; s++) {
				boolean active = Room4Power.powered(server, s) && st.heard.get(s) == 0;
				setPhoneLamp(l, s, active);
			}
		}
		if (now % 70 == 0) {
			for (int s = 0; s < 3; s++) {
				if (phones[s] == null || !Room4Power.powered(server, s) || st.heard.get(s) != 0) continue;
				Vec3 at = Vec3.atCenterOf(phones[s]);
				for (ServerPlayer p : here) {
					if (!isSignal(p) || p.isSpectator()) continue;
					if (p.distanceToSqr(at) > 36 * 36) continue;
					// Позиционный моно-звонок ТОЛЬКО связисту
					p.connection.send(new ClientboundSoundPacket(BuiltInRegistries.SOUND_EVENT.wrapAsHolder(ModSounds.ROOM4_PHONE_RING),
							SoundSource.BLOCKS, at.x, at.y, at.z, 1.3f, 1f, l.getRandom().nextLong()));
				}
			}
		}

		// 2. Локатор (3 режима: Телефон / Щиток / Предохранитель): работает ТОЛЬКО в руке у связиста, слышит ТОЛЬКО он
		for (ServerPlayer p : here) {
			if ((!isSignal(p) && !p.isCreative()) || p.isSpectator()) continue;
			boolean holding = p.getMainHandItem().is(ModItems.LOCATOR) || p.getOffhandItem().is(ModItems.LOCATOR);
			if (!holding) continue;
			int mode = locatorMode.getOrDefault(p.getUUID(), MODE_PHONE);
			if (now % 20 == 0) showMode(p, mode);

			double best = Double.MAX_VALUE;
			if (mode == MODE_PHONE) {
				for (int s = 0; s < 3; s++) {
					if (phones[s] == null || !Room4Power.powered(server, s) || st.heard.get(s) != 0) continue;
					double d = Math.sqrt(p.distanceToSqr(Vec3.atCenterOf(phones[s])));
					if (d < best) best = d;
				}
			} else if (mode == MODE_BOX) {
				for (int s = 0; s < 3; s++) {
					BlockPos bp = Room4Power.unpoweredBoxPos(l, s);
					if (bp == null) continue;
					double d = Math.sqrt(p.distanceToSqr(Vec3.atCenterOf(bp)));
					if (d < best) best = d;
				}
			} else {
				for (Vec3 fp : Room4Power.unpickedFuses(l)) {
					double d = Math.sqrt(p.distanceToSqr(fp));
					if (d < best) best = d;
				}
			}

			if (best > LOCATOR_RANGE) continue;
			long due = nextBeep.getOrDefault(p.getUUID(), 0L);
			if (now < due) continue;
			int interval = Math.max(4, (int) Math.round(4 + (best / LOCATOR_RANGE) * 28));
			nextBeep.put(p.getUUID(), now + interval);
			float basePitch = mode == MODE_PHONE ? 0.95f : mode == MODE_BOX ? 0.72f : 0.55f;
			float pitch = (float) (basePitch + (1.0 - best / LOCATOR_RANGE) * 0.30);
			p.connection.send(new ClientboundSoundPacket(BuiltInRegistries.SOUND_EVENT.wrapAsHolder(ModSounds.ROOM4_LOCATOR_BEEP),
					SoundSource.MASTER, p.getX(), p.getEyeY(), p.getZ(), 0.75f, pitch, l.getRandom().nextLong()));
		}
	}

	/** Подсказка связисту при приближении к телефону или панели кода (вызывается из Room4Power.hints). */
	static int nearHint(ServerLevel l, ServerPlayer p) {
		if (!isSignal(p)) return 0;
		compute(l);
		SState st = state(l.getServer());
		for (int s = 0; s < 3; s++) {
			if (phones[s] != null && p.distanceToSqr(Vec3.atCenterOf(phones[s])) < 3.2 * 3.2) return H_PHONE;
		}
		if (!st.unlocked && keypadPos != null && p.distanceToSqr(Vec3.atCenterOf(keypadPos)) < 3.2 * 3.2) return H_KEYPAD;
		return 0;
	}

	// ======================================================================= отладка и сброс

	public static BlockPos phone(ServerLevel l, int s) {
		compute(l);
		return phones[s] == null ? null : phones[s].relative(phoneFacing[s], 2);
	}

	public static String codeString(MinecraftServer server) {
		SState st = state(server);
		ensureCode(st, server.overworld().getSeed());
		return "" + st.code.get(0) + st.code.get(1) + st.code.get(2);
	}

	public static boolean unlocked(MinecraftServer server) {
		return state(server).unlocked;
	}

	/** Отладка (/vadim room4 panic): помечает телефоны прослушанными, открывает лифт и запускает панику! */
	public static void forceUnlock(ServerLevel l) {
		compute(l);
		SState st = state(l.getServer());
		ensureCode(st, l.getServer().overworld().getSeed());
		for (int s = 0; s < 3; s++) {
			st.heard.set(s, 1);
			setPhoneLamp(l, s, false);
		}
		st.unlocked = true;
		st.setDirty();
		placeKeypad(l);
		setLiftDoors(l, true);
		l.playSound(null, keypadPos, SoundEvents.IRON_DOOR_OPEN, SoundSource.BLOCKS, 1f, 0.85f);
		l.playSound(null, Room4.LIFT.x, Room4.LIFT.y + 2.0, Room4.LIFT.z, ModSounds.ROOM4_ALARM, SoundSource.BLOCKS, 1.0f, 1.0f);
		Room4Final.forceStartPanic(l);
		for (ServerPlayer o : l.players()) if (Room4Power.in(o)) Room4Power.timed(o, H_EXIT_OPEN, 120);
	}

	public static String debug(MinecraftServer server) {
		ServerLevel l = Places.rooms(server);
		if (l == null) return "";
		compute(l);
		SState st = state(server);
		ensureCode(st, server.overworld().getSeed());
		StringBuilder sb = new StringBuilder("код выхода: " + codeString(server) + ", прослушано " + st.heard + ", открыто " + st.unlocked);
		for (int s = 0; s < 3; s++) sb.append("\nтелефон ").append(s + 1).append(": ").append(phones[s] == null ? "—" : phones[s].toShortString());
		return sb.toString();
	}

	public static void resetAll(ServerLevel l) {
		SState st = state(l.getServer());
		st.code.clear();
		for (int s = 0; s < 3; s++) st.heard.set(s, 0);
		st.unlocked = false;
		st.setDirty();
		nextBeep.clear();
		place(l);
	}

	// ======================================================================= сохранение

	static SState state(MinecraftServer server) {
		return server.overworld().getDataStorage().computeIfAbsent(SState.TYPE);
	}

	static final class SState extends SavedData {
		static final Codec<SState> CODEC = RecordCodecBuilder.create(i -> i.group(
				Codec.INT.listOf().fieldOf("code").forGetter(s -> s.code),
				Codec.INT.listOf().fieldOf("heard").forGetter(s -> s.heard),
				Codec.BOOL.fieldOf("unlocked").forGetter(s -> s.unlocked)
		).apply(i, (c, h, u) -> {
			SState s = new SState();
			s.code.addAll(c);
			for (int k = 0; k < 3 && k < h.size(); k++) s.heard.set(k, h.get(k));
			s.unlocked = u;
			return s;
		}));
		static final SavedDataType<SState> TYPE = new SavedDataType<>("vadim_room4_signal", SState::new, CODEC, null);
		final List<Integer> code = new ArrayList<>();
		final List<Integer> heard = new ArrayList<>(List.of(0, 0, 0));
		boolean unlocked = false;
	}
}
