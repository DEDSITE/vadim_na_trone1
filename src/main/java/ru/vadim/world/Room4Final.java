package ru.vadim.world;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerEntityEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.event.player.AttackEntityCallback;
import net.fabricmc.fabric.api.event.player.UseBlockCallback;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ClientboundSoundPacket;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.item.component.ResolvableProfile;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.saveddata.SavedDataType;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import ru.vadim.entity.ModEntities;
import ru.vadim.entity.SkinwalkerEntity;
import ru.vadim.item.ModItems;
import ru.vadim.net.HubPayloads;
import ru.vadim.sound.ModSounds;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.UUID;

/**
 * Комната 4 «Бэкрумс», подэтап 7д:
 *  1. Разлучник (Скинволкер): бродит по всему лабиринту со скином игрока (случайная встреча <= 30 бл.)
 *     + основной триггер: двое ближе 20 бл. без стены 10 с подряд → VHS сбоит, появляется и гонится на паучьих ногах.
 *  2. Смерть и возрождалки: у каждого живого по 2 головы тиммейтов («Возрождалка (Имя)», выкинуть нельзя);
 *     ставится на землю ПКМ → возрождает 1 раз на первом старте, головы пропадают у всех.
 *     Если умерли все — полный сброс прогресса комнаты 4 + перемешивание ролей.
 *  3. Невидимый нож: одному случайному при входе эмблема варианта A, другие нож не видят (HideKnifeMixin), едет до финала.
 *  4. Лифт с призраками: зашёл после кода → наблюдатель в периметре (голос 10 бл. в VadimVoicePlugin);
 *     все в лифте → возврат в тела, двери закрываются, поездка (тряска + скрип) → заглушка «КОМНАТА 5».
 */
public final class Room4Final {
	public static final int H_REVIVE_ALIVE = 93, H_REVIVE_DONE = 94, H_LIFT_GHOST = 95, H_WIPE = 96;
	private static final String REVIVE_ID_KEY = "vadim_revive_id";
	private static final String REVIVE_NAME_KEY = "vadim_revive_name";
	private static final int SPLIT_TICKS = 200;       // 10 секунд вместе без стены
	private static final int LIFT_RIDE_TICKS = 95;    // ~4.75 с поездки лифта вверх
	private static final int LIFT_FADE_TICK = 65;

	private static final int MAX_SKINWALKERS = 2;
	private static final List<SkinwalkerEntity> activeSws = new ArrayList<>();
	private static final long[] nextSwSpawn = new long[MAX_SKINWALKERS];
	private static long splitCooldownUntil = 0L;
	private static final Map<String, Integer> pairTicks = new HashMap<>();

	private static final Set<UUID> deadPlayers = new HashSet<>();
	private static final Set<UUID> liftGhosts = new HashSet<>();
	private static final Set<UUID> pendingKnifePopup = new HashSet<>();
	private static final Map<UUID, String> pendingBanner = new HashMap<>();

	private static int liftPhase = 0;   // 0 нет, 1 едет (тряска), 2 затемнение
	private static int liftTick = 0;
	private static long panicRestartAt = 0L; // отложенный старт паник-режима (5 с после чекпоинта)

	private Room4Final() {}

	// ======================================================================= регистрация

	public static void register() {
		ServerTickEvents.END_SERVER_TICK.register(Room4Final::tick);

		// Запрещаем выбрасывать нож и головы-возрождалки в измерении комнат
		ServerEntityEvents.ENTITY_LOAD.register((e, level) -> {
			if (level.dimension() != Places.ROOMS) return;
			if (e instanceof ItemEntity ie) {
				if (ie.getItem().is(ModItems.KNIFE)) {
					ie.discard();
					FState st = state(level.getServer());
					if (!st.knifeOwner.isEmpty()) {
						try {
							ServerPlayer own = level.getServer().getPlayerList().getPlayer(UUID.fromString(st.knifeOwner));
							if (own != null) giveKnifeItem(own);
						} catch (IllegalArgumentException ignored) {}
					}
					return;
				}
				if (isReviveHead(ie.getItem())) {
					ie.discard();
					return;
				}
			}
			// Удаляем старых скинволкеров из сохранения, если они не наши активные
			if (e instanceof SkinwalkerEntity sw && !activeSws.contains(sw)) {
				sw.discard();
			}
		});

		// В комнате 4 с ножом никакого взаимодействия (нельзя бить игроков/сущности)
		AttackEntityCallback.EVENT.register((player, level, hand, entity, hit) -> {
			if (level.dimension() == Places.ROOMS && Room4Power.in(player) && player.getItemInHand(hand).is(ModItems.KNIFE)) {
				return InteractionResult.FAIL;
			}
			return InteractionResult.PASS;
		});

		// Установка головы-возрождалки на землю (ПКМ по любому блоку, работает даже в Adventure mode)
		UseBlockCallback.EVENT.register((player, level, hand, hit) -> {
			if (level.dimension() != Places.ROOMS || hand != InteractionHand.MAIN_HAND) return InteractionResult.PASS;
			ItemStack stack = player.getItemInHand(hand);
			if (!isReviveHead(stack)) return InteractionResult.PASS;
			if (!level.isClientSide() && player instanceof ServerPlayer sp) {
				useReviveHead((ServerLevel) level, sp, stack, hit.getBlockPos());
			}
			return InteractionResult.SUCCESS;
		});
	}

	public static boolean isReviveHead(ItemStack stack) {
		if (stack == null || stack.isEmpty() || !stack.is(Items.PLAYER_HEAD)) return false;
		CustomData cd = stack.get(DataComponents.CUSTOM_DATA);
		if (cd == null) return false;
		return !cd.copyTag().getStringOr(REVIVE_ID_KEY, "").isEmpty();
	}

	public static boolean inSafeExit(double x, double z) {
		int i = (int) Math.floor((x - Room4.X0) / Room4.CELL);
		int j = (int) Math.floor((z - Room4.Z0) / Room4.CELL);
		return Room4.inside(i, j, Room4.MID0, Room4.MID1, Room4.MID0, Room4.MID1);
	}

	public static boolean isLiftGhost(UUID id) {
		return liftGhosts.contains(id);
	}

	public static boolean isDeadOrGhost(UUID id) {
		return deadPlayers.contains(id) || liftGhosts.contains(id);
	}

	public static boolean inLiftCabin(double x, double z) {
		return Math.abs(x - Room4.LIFT.x) <= 2.1 && Math.abs(z - Room4.LIFT.z) <= 2.1;
	}

	/** Аварийная паника после ввода кода лифта: свет моргает по всей карте, улыбаки лезут в темноте, Разлучник в агрессии! */
	public static boolean isEscapePanic(MinecraftServer server) {
		return Room4Signal.unlocked(server) && liftPhase == 0 && !state(server).won
				&& (panicRestartAt == 0L || server.getTickCount() >= panicRestartAt);
	}

	public static boolean liftBusy() {
		return liftPhase > 0;
	}

	public static boolean won(MinecraftServer server) {
		return state(server).won;
	}

	/** Вызывается из /vadim room4 panic: полностью сбрасывает старую победу/смерти/призраков и запускает паник-режим. */
	public static void forceStartPanic(ServerLevel l) {
		FState st = state(l.getServer());
		st.panicFails = 0;
		st.setDirty();
		panicRestartAt = 0L;
		liftGhosts.clear();
		deadPlayers.clear();
		for (ServerPlayer p : playersInRoom4(l)) {
			if (p.isSpectator() && !p.isCreative()) p.setGameMode(GameType.ADVENTURE);
		}
		onLiftUnlocked(l);
	}

	/** Вызывается из Room4Signal.keypadAct в момент активации лифта. */
	public static void onLiftUnlocked(ServerLevel l) {
		// Сбрасываем старый флаг победы / лифта, чтобы повторный запуск всегда работал с чистого листа!
		FState st = state(l.getServer());
		if (st.won) {
			st.won = false;
			st.setDirty();
		}
		liftPhase = 0;
		liftTick = 0;
		Room4.restoreAllLamps(l);

		List<ServerPlayer> here = playersInRoom4(l);
		List<ServerPlayer> living = new ArrayList<>();
		for (ServerPlayer p : here) {
			if (p.isAlive() && !p.isSpectator() && !p.isCreative() && !isDeadOrGhost(p.getUUID())) living.add(p);
		}
		// Глобальный щелчок гаснущего света + далёкий звериный ор Разлучника всем в комнате 4!
		for (ServerPlayer p : here) {
			pendingBanner.put(p.getUUID(), "ЛИФТ ОТКРЫТ · БЕГИТЕ!");
			p.connection.send(new ClientboundSoundPacket(BuiltInRegistries.SOUND_EVENT.wrapAsHolder(ModSounds.ROOM4_LIGHTS_OUT),
					SoundSource.MASTER, p.getX(), p.getEyeY(), p.getZ(), 1.0f, 0.9f, l.getRandom().nextLong()));
			p.connection.send(new ClientboundSoundPacket(BuiltInRegistries.SOUND_EVENT.wrapAsHolder(ModSounds.ROOM4_SW_NOTICE),
					SoundSource.MASTER, p.getX(), p.getEyeY(), p.getZ(), 0.75f, 0.85f, l.getRandom().nextLong()));
		}
		startPanicSkinwalker(l, living);
	}

	private static void pruneSkinwalkers() {
		activeSws.removeIf(sw -> sw == null || sw.isRemoved());
	}

	private static void discardAllSkinwalkers() {
		for (SkinwalkerEntity sw : activeSws) {
			if (sw != null && !sw.isRemoved()) sw.discard();
		}
		activeSws.clear();
	}

	private static void resetSwTimers(long value) {
		for (int i = 0; i < nextSwSpawn.length; i++) nextSwSpawn[i] = value;
	}

	public static boolean hasOtherChasingSkinwalker(SkinwalkerEntity self) {
		for (SkinwalkerEntity sw : activeSws) {
			if (sw != null && sw != self && !sw.isRemoved() && sw.phase() >= SkinwalkerEntity.P_TRANSFORM) return true;
		}
		return false;
	}

	private static void startPanicSkinwalker(ServerLevel l, List<ServerPlayer> living) {
		if (living.isEmpty()) return;
		pruneSkinwalkers();
		// Поддерживаем ОБА Разлучника в агрессивной панической охоте!
		int attempts = 0;
		while (activeSws.size() < MAX_SKINWALKERS && attempts++ < 4) {
			ServerPlayer anchor = living.get(activeSws.size() % living.size());
			Vec3 sp = findSpotNear(l, anchor.position(), 24.0, 46.0);
			if (sp != null) {
				SkinwalkerEntity sw = ModEntities.SKINWALKER.create(l, EntitySpawnReason.TRIGGERED);
				if (sw != null) {
					sw.setPos(sp.x, sp.y, sp.z);
					sw.setMimicUuid(living.get((activeSws.size() + l.getRandom().nextInt(living.size())) % living.size()).getUUID());
					activeSws.add(sw);
					l.addFreshEntity(sw);
				}
			} else {
				spawnRoamingSkinwalker(l, living, activeSws.size());
			}
		}
		for (int i = 0; i < activeSws.size(); i++) {
			SkinwalkerEntity sw = activeSws.get(i);
			if (sw == null || sw.isRemoved()) continue;
			ServerPlayer target = living.get(i % living.size());
			if (living.size() == 1) {
				target = living.get(0);
			} else if (i == 0) {
				double bestD = sw.distanceToSqr(target);
				for (ServerPlayer p : living) {
					double d = sw.distanceToSqr(p);
					if (d < bestD) { bestD = d; target = p; }
				}
			}
			sw.triggerPanicHunt(target);
		}
	}

	public static void onSkinwalkerVanished(MinecraftServer server, SkinwalkerEntity sw) {
		activeSws.remove(sw);
		long cd = server.getTickCount() + 400 + new Random().nextInt(260); // 20–33 с до нового бродячего
		int slot = Math.min(nextSwSpawn.length - 1, activeSws.size());
		nextSwSpawn[slot] = cd;
		splitCooldownUntil = server.getTickCount() + 60; // 3 с паузы перед новым отсчётом «рядом»
	}

	// ======================================================================= вход игрока, нож и головы-возрождалки

	public static void onEnter(ServerLevel l, ServerPlayer p) {
		FState st = state(l.getServer());
		// Нож: при первом входе выбираем случайного владельца (сохраняем в SavedData)
		if (st.knifeOwner.isEmpty()) {
			st.knifeOwner = p.getUUID().toString();
			st.knifeShown = false;
			st.setDirty();
		}
		if (st.knifeOwner.equals(p.getUUID().toString())) {
			giveKnifeItem(p);
			if (!st.knifeShown) {
				st.knifeShown = true;
				st.setDirty();
				pendingKnifePopup.add(p.getUUID());
			}
		}
		syncReviveHeads(l);
	}

	public static void giveKnifeItem(ServerPlayer p) {
		if (deduplicateKnife(p)) return;
		ItemStack knife = new ItemStack(ModItems.KNIFE);
		knife.set(DataComponents.CUSTOM_NAME, Component.literal("Нож — воспользуйся, когда придёт время")
				.withStyle(s -> s.withItalic(false).withColor(ChatFormatting.RED)));
		if (!p.getInventory().add(knife)) p.drop(knife, false);
	}

	/** Оставляет у игрока максимум 1 нож (чистит любые дубликаты). Возвращает true, если нож уже есть. */
	public static boolean deduplicateKnife(ServerPlayer p) {
		boolean found = false;
		var inv = p.getInventory();
		for (int i = 0; i < inv.getContainerSize(); i++) {
			ItemStack st = inv.getItem(i);
			if (!st.is(ModItems.KNIFE)) continue;
			if (!found) {
				found = true;
				if (st.getCount() > 1) st.setCount(1);
			} else {
				inv.setItem(i, ItemStack.EMPTY);
			}
		}
		return found;
	}

	private static ItemStack createReviveHead(ServerPlayer mate) {
		ItemStack st = new ItemStack(Items.PLAYER_HEAD);
		st.set(DataComponents.PROFILE, ResolvableProfile.createResolved(mate.getGameProfile()));
		st.set(DataComponents.CUSTOM_NAME, Component.literal("Возрождалка (" + mate.getName().getString() + ")")
				.withStyle(s -> s.withItalic(false).withColor(ChatFormatting.GOLD)));
		CompoundTag tag = new CompoundTag();
		tag.putString(REVIVE_ID_KEY, mate.getUUID().toString());
		tag.putString(REVIVE_NAME_KEY, mate.getName().getString());
		st.set(DataComponents.CUSTOM_DATA, CustomData.of(tag));
		return st;
	}

	private static boolean hasReviveHeadFor(ServerPlayer p, UUID mateId) {
		String want = mateId.toString();
		for (int i = 0; i < p.getInventory().getContainerSize(); i++) {
			ItemStack st = p.getInventory().getItem(i);
			if (!isReviveHead(st)) continue;
			CustomData cd = st.get(DataComponents.CUSTOM_DATA);
			if (cd != null && want.equals(cd.copyTag().getStringOr(REVIVE_ID_KEY, ""))) return true;
		}
		return false;
	}

	private static void removeAllReviveHeads(ServerLevel l) {
		for (ServerPlayer p : l.getServer().getPlayerList().getPlayers()) {
			for (int i = 0; i < p.getInventory().getContainerSize(); i++) {
				if (isReviveHead(p.getInventory().getItem(i))) p.getInventory().setItem(i, ItemStack.EMPTY);
			}
		}
	}

	/** Убирает голову-возрождалку ТОЛЬКО конкретного уже возрождённого игрока — головы остальных остаются у всех! */
	private static void removeReviveHeadsFor(ServerLevel l, String targetId) {
		for (ServerPlayer p : l.getServer().getPlayerList().getPlayers()) {
			for (int i = 0; i < p.getInventory().getContainerSize(); i++) {
				ItemStack st = p.getInventory().getItem(i);
				if (!isReviveHead(st)) continue;
				CustomData cd = st.get(DataComponents.CUSTOM_DATA);
				if (cd != null && targetId.equals(cd.copyTag().getStringOr(REVIVE_ID_KEY, ""))) {
					p.getInventory().setItem(i, ItemStack.EMPTY);
				}
			}
		}
	}

	private static void syncReviveHeads(ServerLevel l) {
		FState st = state(l.getServer());
		for (String rev : st.revivedIds) removeReviveHeadsFor(l, rev);
		List<ServerPlayer> all = playersInRoom4(l);
		for (ServerPlayer p : all) {
			if (p.isSpectator() || deadPlayers.contains(p.getUUID()) || liftGhosts.contains(p.getUUID())) continue;
			for (ServerPlayer mate : all) {
				if (mate.getUUID().equals(p.getUUID())) continue;
				if (st.revivedIds.contains(mate.getUUID().toString())) continue;
				if (!hasReviveHeadFor(p, mate.getUUID())) {
					p.getInventory().add(createReviveHead(mate));
				}
			}
		}
	}

	private static void useReviveHead(ServerLevel l, ServerPlayer user, ItemStack stack, BlockPos placedOn) {
		if (!Room4Power.in(user) || user.isSpectator()) return;
		FState st = state(l.getServer());
		CustomData cd = stack.get(DataComponents.CUSTOM_DATA);
		if (cd == null) return;
		String idStr = cd.copyTag().getStringOr(REVIVE_ID_KEY, "");
		String name = cd.copyTag().getStringOr(REVIVE_NAME_KEY, "Игрок");
		if (st.revivedIds.contains(idStr)) {
			removeReviveHeadsFor(l, idStr);
			return;
		}
		UUID targetId;
		try { targetId = UUID.fromString(idStr); } catch (IllegalArgumentException e) { return; }

		if (!deadPlayers.contains(targetId)) {
			Room4Power.timed(user, H_REVIVE_ALIVE, 60);
			return;
		}
		ServerPlayer target = l.getServer().getPlayerList().getPlayer(targetId);
		if (target == null) return;

		// Возрождение конкретного игрока (1 раз на каждого): забираем ТОЛЬКО его голову, головы остальных не возрождённых остаются!
		st.revivedIds.add(idStr);
		st.setDirty();
		removeReviveHeadsFor(l, idStr);
		deadPlayers.remove(targetId);

		int sec = Room4.sectorFor(l.getServer(), target);
		target.setHealth(target.getMaxHealth());
		Room4.spawnAt(l, target, sec);

		Vec3 fx = Vec3.atCenterOf(placedOn.above());
		l.sendParticles(ParticleTypes.TOTEM_OF_UNDYING, fx.x, fx.y, fx.z, 35, 0.4, 0.5, 0.4, 0.15);
		l.playSound(null, placedOn, SoundEvents.TOTEM_USE, SoundSource.PLAYERS, 0.9f, 1.0f);
		for (ServerPlayer o : playersInRoom4(l)) {
			Room4Power.timed(o, H_REVIVE_DONE, 90);
			pendingBanner.put(o.getUUID(), name + " ВОЗРОЖДЁН");
		}
	}

	// ======================================================================= смерть и полный сброс

	/** Проверяет, есть ли среди погибших хоть один игрок, которого уже ФИЗИЧЕСКИ НЕВОЗМОЖНО воскресить (использовал шанс или нет живых с его головой). */
	private static boolean isAnyDeadUnrevivable(ServerLevel l) {
		FState st = state(l.getServer());
		List<ServerPlayer> all = playersInRoom4(l);
		for (UUID deadId : deadPlayers) {
			if (st.revivedIds.contains(deadId.toString())) return true;
			boolean hasSavior = false;
			for (ServerPlayer o : all) {
				if (o.getUUID().equals(deadId) || deadPlayers.contains(o.getUUID()) || liftGhosts.contains(o.getUUID()) || o.isSpectator()) continue;
				if (hasReviveHeadFor(o, deadId)) { hasSavior = true; break; }
			}
			if (!hasSavior) return true;
		}
		return false;
	}

	/** Чекпоинт после активации лифта: до 3 попыток добежать всем составом; после 3-й смерти — сразу в закрытый лифт в Комнату 5! */
	private static void panicCheckpointRetry(ServerLevel l) {
		MinecraftServer server = l.getServer();
		FState st = state(server);
		st.panicFails++;
		st.setDirty();
		List<ServerPlayer> all = playersInRoom4(l);

		if (st.panicFails >= 3) {
			st.panicFails = 0;
			st.setDirty();
			panicRestartAt = 0L;
			for (ServerPlayer o : all) pendingBanner.put(o.getUUID(), "3 ПОПЫТКИ ПРОШЛИ · ЛИФТ УЕЗЖАЕТ");
			startLiftRide(l, all);
			return;
		}

		// Откат на чекпоинт: прогресс сохранён (лифт открыт), все спавнятся на стартах, через 5 с снова паник-режим!
		discardAllSkinwalkers();
		resetSwTimers(Long.MAX_VALUE);
		SkinwalkerEntity.stopChaseSounds(l);
		Room4.restoreAllLamps(l);
		pairTicks.clear();
		deadPlayers.clear();
		liftGhosts.clear();
		panicRestartAt = server.getTickCount() + 100; // 5 секунд передышки перед паникой

		int attempt = st.panicFails + 1;
		for (ServerPlayer o : all) {
			if (!o.isCreative()) o.setGameMode(GameType.ADVENTURE);
			o.setHealth(o.getMaxHealth());
			int sec = Room4.sectorFor(server, o);
			Room4.spawnAt(l, o, sec);
			pendingBanner.put(o.getUUID(), "ЧЕКПОИНТ · ПОПЫТКА " + attempt + "/3 · БЕГИТЕ ЧЕРЕЗ 5 С!");
			o.connection.send(new ClientboundSoundPacket(BuiltInRegistries.SOUND_EVENT.wrapAsHolder(SoundEvents.NOTE_BLOCK_PLING.value()),
					SoundSource.MASTER, o.getX(), o.getEyeY(), o.getZ(), 0.7f, 0.8f, l.getRandom().nextLong()));
		}
	}

	/** Вызывается из Room4Power ALLOW_DEATH вместо старой заглушки. */
	public static void onDeath(ServerPlayer p) {
		ServerLevel l = (ServerLevel) p.level();
		p.setHealth(p.getMaxHealth());
		if (liftPhase > 0) return;

		deadPlayers.add(p.getUUID());
		liftGhosts.remove(p.getUUID());
		p.setGameMode(GameType.SPECTATOR);

		List<ServerPlayer> all = playersInRoom4(l);
		int alive = 0;
		for (ServerPlayer o : all) {
			if (!deadPlayers.contains(o.getUUID()) && !o.isCreative()) alive++;
		}
		boolean unrevivable = isAnyDeadUnrevivable(l);

		// Чекпоинт после активации лифта: если кто-то умер окончательно или умерли все — откат на старты и через 5 с снова паника!
		if (Room4Signal.unlocked(l.getServer()) && !state(l.getServer()).won) {
			if (unrevivable || alive == 0) {
				panicCheckpointRetry(l);
				return;
			}
		}

		// До активации лифта: при полноценной смерти (уже воскрешали / некому возродить) или смерти всех — СРАЗУ рестарт комнаты 4!
		if (alive == 0 || unrevivable) {
			String banner = alive == 0
					? "ВСЕ ПОГИБЛИ · ВСЁ ЗАНОВО"
					: p.getName().getString().toUpperCase() + " ПОГИБ НАВСЕГДА · РЕСТАРТ!";
			fullWipe(l, banner);
			return;
		}
		String msg = p.getName().getString() + " УМЕР (МОЖНО ВОЗРОДИТЬ)";
		for (ServerPlayer o : all) {
			if (!o.getUUID().equals(p.getUUID())) {
				pendingBanner.put(o.getUUID(), msg);
				o.connection.send(new ClientboundSoundPacket(BuiltInRegistries.SOUND_EVENT.wrapAsHolder(SoundEvents.WITHER_SPAWN),
						SoundSource.MASTER, o.getX(), o.getEyeY(), o.getZ(), 0.35f, 0.7f, l.getRandom().nextLong()));
			}
		}
	}

	/** Полный сброс прогресса комнаты 4 + перемешивание ролей! */
	public static void fullWipe(ServerLevel l) {
		fullWipe(l, "ВСЕ ПОГИБЛИ · ВСЁ ЗАНОВО");
	}

	public static void fullWipe(ServerLevel l, String banner) {
		MinecraftServer server = l.getServer();
		discardAllSkinwalkers();
		resetSwTimers(0L); // после полного вайпа оба спавнятся в центре лабиринта, далеко от спавнов игроков!
		SkinwalkerEntity.stopChaseSounds(l);
		pairTicks.clear();
		deadPlayers.clear();
		liftGhosts.clear();
		liftPhase = 0;
		liftTick = 0;

		FState st = state(server);
		st.revivedIds.clear();
		st.setDirty();

		// Полный сброс щитков, предохранителей, телефонов, кода, оператора и ролей
		Room4Power.resetAll(l);

		List<ServerPlayer> all = playersInRoom4(l);
		for (ServerPlayer p : all) {
			boolean hadKnife = st.knifeOwner.equals(p.getUUID().toString());
			if (!p.isCreative()) {
				p.getInventory().clearContent();
				p.setGameMode(GameType.ADVENTURE);
			}
			p.setHealth(p.getMaxHealth());
			Room4.place(l, p); // назначает перемешанную роль + локатор/камеру + переносит на старт
			if (hadKnife) giveKnifeItem(p);
			Room4Power.timed(p, H_WIPE, 110);
			pendingBanner.put(p.getUUID(), banner);
		}
		syncReviveHeads(l);
	}

	// ======================================================================= основной тик

	private static void tick(MinecraftServer server) {
		ServerLevel l = Places.rooms(server);
		if (l == null) return;
		List<ServerPlayer> here = playersInRoom4(l);
		if (here.isEmpty()) {
			discardAllSkinwalkers();
			return;
		}
		long now = server.getTickCount();
		FState st = state(server);

		// 1. Удерживаем всех наблюдателей (умерших и призраков лифта) строго внутри периметра лабиринта
		for (ServerPlayer p : here) {
			if (p.isSpectator() && !p.isCreative()) {
				double cx = Math.max(Room4.X0 + 0.8, Math.min(Room4.X1 - 0.8, p.getX()));
				double cz = Math.max(Room4.Z0 + 0.8, Math.min(Room4.Z1 - 0.8, p.getZ()));
				double cy = Math.max(Room4.FLOOR + 1.0, Math.min(Room4.TOP - 1.2, p.getY()));
				if (cx != p.getX() || cz != p.getZ() || cy != p.getY()) {
					p.teleportTo(l, cx, cy, cz, Set.of(), p.getYRot(), p.getXRot(), false);
				}
			}
		}

		// 2. Периодическая синхронизация голов-возрождалок и ножа
		if (now % 20 == 0 && liftPhase == 0) {
			syncReviveHeads(l);
			if (!st.knifeOwner.isEmpty()) {
				for (ServerPlayer p : here) {
					if (st.knifeOwner.equals(p.getUUID().toString())) giveKnifeItem(p);
				}
			}
		}

		// 3. Лифт: поездка наверх и переход в «КОМНАТУ 5»
		if (liftPhase > 0) {
			tickLiftRide(l, here, st);
			sendStates(here, Map.of());
			return;
		}

		// 3.5 Отложенный перезапуск паник-режима (5 секунд после чекпоинта на стартах)
		if (panicRestartAt > 0L) {
			if (now < panicRestartAt) {
				if ((panicRestartAt - now) % 20 == 0) {
					int rem = (int) ((panicRestartAt - now) / 20);
					for (ServerPlayer p : here) {
						p.displayClientMessage(Component.literal("ПАНИК-РЕЖИМ ЧЕРЕЗ " + rem + "...").withStyle(ChatFormatting.RED, ChatFormatting.BOLD), true);
					}
				}
				if (now % 2 == 0 || !pendingBanner.isEmpty()) sendStates(here, Map.of());
				return;
			}
			panicRestartAt = 0L;
			resetSwTimers(0L);
			// Спавним обоих Разлучников в центре лабиринта и запускаем панику заново!
			List<ServerPlayer> living = new ArrayList<>();
			for (ServerPlayer p : here) if (p.isAlive() && !p.isSpectator() && !p.isCreative()) living.add(p);
			for (int k = 0; k < MAX_SKINWALKERS; k++) spawnRoamingSkinwalker(l, living, k);
			onLiftUnlocked(l);
		}

		// 4. Вход в открытый лифт → режим призрака; когда все в лифте → поехали наверх!
		if (Room4Signal.unlocked(server)) {
			tickLiftBoarding(l, here);
			if (liftPhase > 0) {
				sendStates(here, Map.of());
				return;
			}
		}

		// 5. Разлучник: бродячий Скинволкер + триггер «двое ближе 20 бл. без стены 10 с»
		Map<UUID, Float> glitchMap = tickSplitter(l, here, now);

		// 6. Шлём состояние клиентам (глитч, призрак, лифт, эмблема ножа, баннеры)
		if (now % 2 == 0 || !pendingKnifePopup.isEmpty() || !pendingBanner.isEmpty()) {
			sendStates(here, glitchMap);
		}
	}

	private static Map<UUID, Float> tickSplitter(ServerLevel l, List<ServerPlayer> here, long now) {
		Map<UUID, Float> glitch = new HashMap<>();
		List<ServerPlayer> living = new ArrayList<>();
		for (ServerPlayer p : here) {
			if (p.isAlive() && !p.isSpectator() && !p.isCreative() && !deadPlayers.contains(p.getUUID()) && !liftGhosts.contains(p.getUUID())) {
				living.add(p);
			}
		}

		// Аварийная паника лифта: ОБА Разлучника в агрессии и охотятся по всей карте!
		if (isEscapePanic(l.getServer())) {
			pruneSkinwalkers();
			boolean needPanic = activeSws.size() < MAX_SKINWALKERS;
			for (SkinwalkerEntity sw : activeSws) if (!sw.isPanicHunt()) needPanic = true;
			if (!living.isEmpty() && needPanic) {
				startPanicSkinwalker(l, living);
			}
			pairTicks.clear();
			for (SkinwalkerEntity sw : activeSws) {
				if (sw == null || sw.isRemoved() || sw.phase() < SkinwalkerEntity.P_TRANSFORM) continue;
				for (ServerPlayer p : living) {
					double d = Math.sqrt(p.distanceToSqr(sw));
					if (d < 18.0) {
						float g = (float) Math.max(0.0, (1.0 - d / 18.0) * 0.85);
						glitch.merge(p.getUUID(), g, Math::max);
					}
				}
			}
			return glitch;
		}

		// Поддерживаем 2 бродячих Разлучников в лабиринте (разводя их в разные стороны от центра!)
		pruneSkinwalkers();
		if (!living.isEmpty() && activeSws.size() < MAX_SKINWALKERS) {
			for (int slot = 0; slot < MAX_SKINWALKERS && activeSws.size() < MAX_SKINWALKERS; slot++) {
				if (now >= nextSwSpawn[slot]) {
					spawnRoamingSkinwalker(l, living, slot);
					// Чтобы оба не спавнились в один кадр на одной точке, даём 2-му короткую задержку 3 с
					if (slot + 1 < MAX_SKINWALKERS && nextSwSpawn[slot + 1] <= now) nextSwSpawn[slot + 1] = now + 60;
					break;
				}
			}
		}

		// Проверяем пары живых игроков ближе 20 блоков без стены
		boolean allChasing = activeSws.size() >= MAX_SKINWALKERS;
		for (SkinwalkerEntity sw : activeSws) if (sw.phase() < SkinwalkerEntity.P_TRANSFORM) allChasing = false;
		Set<String> seenPairs = new HashSet<>();
		for (int i = 0; i < living.size(); i++) {
			ServerPlayer a = living.get(i);
			if (inSafeExit(a.getX(), a.getZ())) continue;
			for (int j = i + 1; j < living.size(); j++) {
				ServerPlayer b = living.get(j);
				if (inSafeExit(b.getX(), b.getZ())) continue;
				if (a.distanceToSqr(b) > 20.0 * 20.0) continue;
				if (!clearLine(l, a, b)) continue;

				String key = pairKey(a.getUUID(), b.getUUID());
				seenPairs.add(key);
				if (now < splitCooldownUntil || allChasing) continue;

				int t = pairTicks.getOrDefault(key, 0) + 1;
				pairTicks.put(key, t);
				float g = Math.min(1f, t / (float) SPLIT_TICKS);
				glitch.merge(a.getUUID(), g, Math::max);
				glitch.merge(b.getUUID(), g, Math::max);

				// Нарастающий звук предупреждения Разлучника обоим игрокам
				if (t == 40 || t == 105 || t == 160) {
					float vol = t == 40 ? 0.35f : t == 105 ? 0.65f : 0.95f;
					for (ServerPlayer pl : new ServerPlayer[]{a, b}) {
						pl.connection.send(new ClientboundSoundPacket(BuiltInRegistries.SOUND_EVENT.wrapAsHolder(ModSounds.ROOM4_SPLIT),
								SoundSource.MASTER, pl.getX(), pl.getEyeY(), pl.getZ(), vol, 1.0f, l.getRandom().nextLong()));
					}
				}

				if (t >= SPLIT_TICKS) {
					pairTicks.put(key, 0);
					splitCooldownUntil = now + 80;
					summonSplitterAttack(l, a, b);
				}
			}
		}

		// Мягкий спад счётчика (-1 за тик), чтобы мимолётная колонна не обнуляла накопленные секунды
		var it = pairTicks.entrySet().iterator();
		while (it.hasNext()) {
			var e = it.next();
			if (!seenPairs.contains(e.getKey())) {
				int v = e.getValue() - 1;
				if (v <= 0) it.remove();
				else e.setValue(v);
			}
		}

		// Во время активной погони скинволкера слегка сбоит VHS рядом с любым из них
		for (SkinwalkerEntity sw : activeSws) {
			if (sw == null || sw.isRemoved() || sw.phase() < SkinwalkerEntity.P_TRANSFORM) continue;
			for (ServerPlayer p : living) {
				double d = Math.sqrt(p.distanceToSqr(sw));
				if (d < 16.0) {
					float g = (float) Math.max(0.0, (1.0 - d / 16.0) * 0.75);
					glitch.merge(p.getUUID(), g, Math::max);
				}
			}
		}
		return glitch;
	}

	private static boolean clearLine(ServerLevel l, ServerPlayer a, ServerPlayer b) {
		HitResult res = l.clip(new ClipContext(a.getEyePosition(), b.getEyePosition(), ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, a));
		return res.getType() == HitResult.Type.MISS;
	}

	private static String pairKey(UUID a, UUID b) {
		return a.compareTo(b) < 0 ? a + ":" + b : b + ":" + a;
	}

	/** Разлучники спавнятся с противоположных сторон центра лабиринта (далеко от стартов игроков) и расходятся в разные стороны! */
	private static void spawnRoamingSkinwalker(ServerLevel l, List<ServerPlayer> living, int slot) {
		if (living.isEmpty()) return;
		Random r = new Random();
		double[][] centerSpots = {
				{Room4.LIFT.x, Room4.LIFT.z - 7.5},
				{Room4.LIFT.x, Room4.LIFT.z + 7.5},
				{Room4.LIFT.x - 7.5, Room4.LIFT.z},
				{Room4.LIFT.x + 7.5, Room4.LIFT.z}
		};
		int startIdx = (slot * 2 + r.nextInt(2)) % centerSpots.length;
		Vec3 at = null;
		for (int k = 0; k < centerSpots.length; k++) {
			double[] sp = centerSpots[(startIdx + k) % centerSpots.length];
			BlockPos bp = BlockPos.containing(sp[0], Room4.FLOOR + 1, sp[1]);
			if (l.getBlockState(bp).isAir() && l.getBlockState(bp.above()).isAir()) {
				at = new Vec3(sp[0], Room4.FLOOR + 1, sp[1]);
				break;
			}
		}
		if (at == null) {
			nextSwSpawn[slot % MAX_SKINWALKERS] = l.getServer().getTickCount() + 100;
			return;
		}
		SkinwalkerEntity sw = ModEntities.SKINWALKER.create(l, EntitySpawnReason.TRIGGERED);
		if (sw == null) return;
		sw.setPos(at.x, at.y, at.z);
		sw.setMimicUuid(living.get((slot + r.nextInt(living.size())) % living.size()).getUUID());
		activeSws.add(sw);   // ДО addFreshEntity: иначе ENTITY_LOAD сразу удалит нового скинволкера!
		l.addFreshEntity(sw);
	}

	/** Основной триггер Разлучника (10 с рядом): заменяет свободного (не гонящегося) и чисто спавнит рядом, оставляя 2-го в лабиринте! */
	public static void summonSplitterAttack(ServerLevel l, ServerPlayer a, ServerPlayer b) {
		ServerPlayer target = (b == null || l.getRandom().nextBoolean()) ? a : b;
		Vec3 spawnPos = findSpotNear(l, target.position(), 11.0, 17.0);
		if (spawnPos == null) spawnPos = findSpotNear(l, target.position(), 6.0, 22.0);
		if (spawnPos == null) return;

		pruneSkinwalkers();
		if (activeSws.size() >= MAX_SKINWALKERS) {
			SkinwalkerEntity victim = null;
			for (SkinwalkerEntity s : activeSws) {
				if (s.phase() < SkinwalkerEntity.P_TRANSFORM) { victim = s; break; }
			}
			if (victim == null) victim = activeSws.get(0);
			activeSws.remove(victim);
			if (!victim.isRemoved()) victim.discard();
		}
		SkinwalkerEntity sw = ModEntities.SKINWALKER.create(l, EntitySpawnReason.TRIGGERED);
		if (sw == null) return;
		sw.setPos(spawnPos.x, spawnPos.y, spawnPos.z);
		sw.setMimicUuid((b != null && target == a) ? b.getUUID() : a.getUUID());
		activeSws.add(sw);   // ДО addFreshEntity
		l.addFreshEntity(sw);
		sw.triggerChase(target, true);
	}

	private static Vec3 findSpotNear(ServerLevel l, Vec3 center, double minR, double maxR) {
		Random r = new Random();
		for (int t = 0; t < 32; t++) {
			double ang = r.nextDouble() * Math.PI * 2;
			double dist = minR + r.nextDouble() * (maxR - minR);
			double x = center.x + Math.cos(ang) * dist;
			double z = center.z + Math.sin(ang) * dist;
			if (!Room4.inRoom4(x, z) || inSafeExit(x, z)) continue;
			BlockPos bp = BlockPos.containing(x, Room4.FLOOR + 1, z);
			if (l.getBlockState(bp).isAir() && l.getBlockState(bp.above()).isAir()) {
				return new Vec3(bp.getX() + 0.5, Room4.FLOOR + 1, bp.getZ() + 0.5);
			}
		}
		return null;
	}

	// ======================================================================= лифт с призраками и Комната 5

	private static void tickLiftBoarding(ServerLevel l, List<ServerPlayer> here) {
		int eligible = 0;
		for (ServerPlayer p : here) {
			if (deadPlayers.contains(p.getUUID())) continue;
			eligible++;
			if (liftGhosts.contains(p.getUUID())) continue;
			// Игрок зашёл в кабину лифта
			if (Math.abs(p.getX() - Room4.LIFT.x) <= 1.65 && Math.abs(p.getZ() - Room4.LIFT.z) <= 1.65) {
				liftGhosts.add(p.getUUID());
				if (!p.isCreative()) p.setGameMode(GameType.SPECTATOR);
				Room4Power.timed(p, H_LIFT_GHOST, 120);
				l.playSound(null, Room4.LIFT.x, Room4.LIFT.y + 1.5, Room4.LIFT.z, SoundEvents.AMETHYST_BLOCK_CHIME, SoundSource.BLOCKS, 0.8f, 0.8f);
			}
		}
		if (eligible > 0 && liftGhosts.size() >= eligible) {
			if (!deadPlayers.isEmpty()) {
				// Все живые ушли в лифт, а мёртвого уже некому возродить — чекпоинт (должны добежать все!)
				panicCheckpointRetry(l);
			} else {
				startLiftRide(l, here);
			}
		}
	}

	public static void startLiftRide(ServerLevel l, List<ServerPlayer> here) {
		if (liftPhase > 0) return;
		liftPhase = 1;
		liftTick = 0;
		discardAllSkinwalkers();
		SkinwalkerEntity.stopChaseSounds(l);
		Room4.restoreAllLamps(l);
		pairTicks.clear();

		// Возвращаем всех призраков в тела внутри кабины лифта
		int idx = 0;
		double[][] offsets = {{0, 0}, {-0.75, -0.4}, {0.75, -0.4}, {0, -0.8}};
		for (ServerPlayer p : here) {
			if (deadPlayers.contains(p.getUUID())) {
				deadPlayers.remove(p.getUUID());
			}
			if (!p.isCreative()) p.setGameMode(GameType.ADVENTURE);
			p.setHealth(p.getMaxHealth());
			double[] off = offsets[idx++ % offsets.length];
			p.teleportTo(l, Room4.LIFT.x + off[0], Room4.LIFT.y, Room4.LIFT.z + off[1], Set.of(), 0f, 0f, true);
		}
		liftGhosts.clear();

		// Закрываем двери лифта + звуки захлопывания и старта движения вверх
		Room4Signal.setLiftDoors(l, false);
		l.playSound(null, Room4.LIFT.x, Room4.LIFT.y + 1.5, Room4.LIFT.z, SoundEvents.IRON_DOOR_CLOSE, SoundSource.BLOCKS, 1.0f, 0.7f);
		l.playSound(null, Room4.LIFT.x, Room4.LIFT.y + 2.0, Room4.LIFT.z, ModSounds.ZAVOD_HATCH_SLAM, SoundSource.BLOCKS, 0.9f, 0.85f);
		l.playSound(null, Room4.LIFT.x, Room4.LIFT.y + 2.0, Room4.LIFT.z, ModSounds.ROOM3_BOARD, SoundSource.BLOCKS, 1.4f, 0.75f);
	}

	private static void tickLiftRide(ServerLevel l, List<ServerPlayer> here, FState st) {
		liftTick++;
		if (liftTick == LIFT_FADE_TICK) {
			liftPhase = 2;
		}
		if (liftTick % 24 == 0 && liftTick < LIFT_FADE_TICK) {
			l.playSound(null, Room4.LIFT.x, Room4.LIFT.y + 2.0, Room4.LIFT.z, ModSounds.ZAVOD_HATCH_MOVE, SoundSource.BLOCKS, 0.7f, 0.8f);
		}
		if (liftTick >= LIFT_RIDE_TICKS) {
			st.won = true;
			st.panicFails = 0;
			st.setDirty();
			liftPhase = 0;
			liftTick = 0;
			panicRestartAt = 0L;
			liftGhosts.clear();
			deadPlayers.clear();

			for (ServerPlayer p : here) {
				clearRoom4ItemsKeepKnife(p);
				deduplicateKnife(p);
				if (ServerPlayNetworking.canSend(p, HubPayloads.Room4FinalState.TYPE)) {
					ServerPlayNetworking.send(p, new HubPayloads.Room4FinalState(0f, 0, 0, 0, false, false, ""));
				}
				if (ServerPlayNetworking.canSend(p, HubPayloads.ZavodHint.TYPE)) {
					ServerPlayNetworking.send(p, new HubPayloads.ZavodHint(0, 0f));
				}
			}
			// Переносим всех прямо в кабину золотого лифта Комнаты 5: тёмный экран плавно загорается, и перед ними разъезжаются золотые двери!
			Room5.startElevatorArrival(l, here);
		}
	}

	/** Убираем все временные предметы комнаты 4 (предохранители, локатор, камеру, головы), но НЕВИДИМЫЙ НОЖ оставляем до финала! */
	private static void clearRoom4ItemsKeepKnife(ServerPlayer p) {
		for (int i = 0; i < p.getInventory().getContainerSize(); i++) {
			ItemStack st = p.getInventory().getItem(i);
			if (st.is(ModItems.FUSE) || st.is(ModItems.LOCATOR) || st.is(ModItems.CAMERA) || isReviveHead(st)) {
				p.getInventory().setItem(i, ItemStack.EMPTY);
			}
		}
	}

	private static void sendStates(List<ServerPlayer> here, Map<UUID, Float> glitch) {
		int total = 0;
		for (ServerPlayer p : here) if (!deadPlayers.contains(p.getUUID())) total++;
		int inLift = liftGhosts.size();
		int lp = liftPhase > 0 ? liftPhase : (!here.isEmpty() && isEscapePanic(here.get(0).level().getServer()) ? -1 : 0);
		for (ServerPlayer p : here) {
			if (!ServerPlayNetworking.canSend(p, HubPayloads.Room4FinalState.TYPE)) continue;
			float gl = glitch.getOrDefault(p.getUUID(), 0f);
			boolean gh = liftGhosts.contains(p.getUUID());
			boolean knife = pendingKnifePopup.remove(p.getUUID());
			String banner = pendingBanner.remove(p.getUUID());
			ServerPlayNetworking.send(p, new HubPayloads.Room4FinalState(gl, lp, inLift, total, gh, knife, banner == null ? "" : banner));
		}
	}

	private static List<ServerPlayer> playersInRoom4(ServerLevel l) {
		List<ServerPlayer> list = new ArrayList<>();
		for (ServerPlayer p : l.players()) if (Room4Power.in(p)) list.add(p);
		return list;
	}

	// ======================================================================= отладка и сброс

	/** Отладка: заспавнить Скинволкера прямо перед игроком (в 4–5 блоках по взгляду, или в свободной клетке рядом). */
	public static void debugSpawnNear(ServerLevel l, ServerPlayer p, boolean instantChase) {
		Vec3 look = p.getLookAngle();
		Vec3 horiz = new Vec3(look.x, 0, look.z);
		if (horiz.lengthSqr() < 0.01) horiz = new Vec3(0, 0, 1);
		horiz = horiz.normalize();
		Vec3 pos = null;
		// Сначала пробуем прямо по взгляду (5, 4, 3, 2 бл.), затем по кругу вокруг игрока
		for (double d : new double[]{5.0, 4.0, 3.0, 2.0}) {
			double x = p.getX() + horiz.x * d;
			double z = p.getZ() + horiz.z * d;
			BlockPos bp = BlockPos.containing(x, p.getY(), z);
			if (l.getBlockState(bp).isAir() && l.getBlockState(bp.above()).isAir()) {
				pos = new Vec3(x, p.getY(), z);
				break;
			}
		}
		if (pos == null) {
			for (int a = 0; a < 12 && pos == null; a++) {
				double rad = a * (Math.PI / 6.0);
				double x = p.getX() + Math.cos(rad) * 3.0;
				double z = p.getZ() + Math.sin(rad) * 3.0;
				BlockPos bp = BlockPos.containing(x, p.getY(), z);
				if (l.getBlockState(bp).isAir() && l.getBlockState(bp.above()).isAir()) pos = new Vec3(x, p.getY(), z);
			}
		}
		if (pos == null) pos = p.position();

		pruneSkinwalkers();
		if (activeSws.size() >= MAX_SKINWALKERS) {
			SkinwalkerEntity old = activeSws.remove(0);
			if (old != null && !old.isRemoved()) old.discard();
		}
		SkinwalkerEntity sw = ModEntities.SKINWALKER.create(l, EntitySpawnReason.TRIGGERED);
		if (sw == null) return;
		sw.setDebugSpawned(true);
		sw.setPos(pos.x, pos.y, pos.z);
		sw.setYRot((float) (Math.toDegrees(Math.atan2(p.getZ() - pos.z, p.getX() - pos.x)) - 90.0));
		sw.setMimicUuid(p.getUUID());
		activeSws.add(sw);   // ДО addFreshEntity: иначе ENTITY_LOAD сразу удалит его!
		l.addFreshEntity(sw);
		if (instantChase) sw.triggerChase(p, true);
	}

	public static void debugKnife(ServerPlayer p) {
		FState st = state(p.level().getServer());
		st.knifeOwner = p.getUUID().toString();
		st.knifeShown = true;
		st.setDirty();
		giveKnifeItem(p);
		pendingKnifePopup.add(p.getUUID());
	}

	public static void debugWin(ServerLevel l) {
		startLiftRide(l, playersInRoom4(l));
	}

	public static void debugResetRevive(ServerLevel l) {
		FState st = state(l.getServer());
		st.revivedIds.clear();
		st.setDirty();
		syncReviveHeads(l);
	}

	public static void resetAll(ServerLevel l) {
		discardAllSkinwalkers();
		resetSwTimers(0L); // после полного вайпа оба спавнятся в центре лабиринта, далеко от спавнов игроков!
		SkinwalkerEntity.stopChaseSounds(l);
		Room4.restoreAllLamps(l);
		pairTicks.clear();
		deadPlayers.clear();
		liftGhosts.clear();
		pendingKnifePopup.clear();
		pendingBanner.clear();
		liftPhase = 0;
		liftTick = 0;
		panicRestartAt = 0L;
		FState st = state(l.getServer());
		st.won = false;
		st.revivedIds.clear();
		st.panicFails = 0;
		st.knifeOwner = "";
		st.knifeShown = false;
		st.setDirty();
		removeAllReviveHeads(l);
	}

	public static String debug(MinecraftServer server) {
		FState st = state(server);
		pruneSkinwalkers();
		return "финал 7д: победа=" + st.won + ", возрождены=" + st.revivedIds.size() + ", фейлов паники=" + st.panicFails
				+ ", разлучников=" + activeSws.size() + "/" + MAX_SKINWALKERS
				+ ", призраков в лифте=" + liftGhosts.size() + ", умерших=" + deadPlayers.size();
	}

	// ======================================================================= сохранение

	static FState state(MinecraftServer server) {
		return server.overworld().getDataStorage().computeIfAbsent(FState.TYPE);
	}

	static final class FState extends SavedData {
		static final Codec<FState> CODEC = RecordCodecBuilder.create(i -> i.group(
				Codec.BOOL.fieldOf("won").forGetter(s -> s.won),
				Codec.STRING.listOf().optionalFieldOf("revivedIds", List.of()).forGetter(s -> new ArrayList<>(s.revivedIds)),
				Codec.STRING.fieldOf("knifeOwner").forGetter(s -> s.knifeOwner),
				Codec.BOOL.fieldOf("knifeShown").forGetter(s -> s.knifeShown),
				Codec.INT.optionalFieldOf("panicFails", 0).forGetter(s -> s.panicFails)
		).apply(i, (w, rids, ko, ks, pf) -> {
			FState s = new FState();
			s.won = w;
			s.revivedIds.addAll(rids);
			s.knifeOwner = ko;
			s.knifeShown = ks;
			s.panicFails = pf;
			return s;
		}));
		static final SavedDataType<FState> TYPE = new SavedDataType<>("vadim_room4_final", FState::new, CODEC, null);
		boolean won = false;
		final Set<String> revivedIds = new HashSet<>();
		String knifeOwner = "";
		boolean knifeShown = false;
		int panicFails = 0;
	}
}
