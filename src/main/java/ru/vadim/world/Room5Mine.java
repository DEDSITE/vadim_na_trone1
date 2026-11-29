package ru.vadim.world;

import com.mojang.math.Transformation;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerEntityEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.event.player.PlayerBlockBreakEvents;
import net.fabricmc.fabric.api.event.player.UseEntityCallback;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.Brightness;
import net.minecraft.util.Unit;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.Display;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.Interaction;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.LanternBlock;
import net.minecraft.world.level.block.StairBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.phys.Vec3;
import org.joml.Vector3f;
import ru.vadim.VadimNaTrone;
import ru.vadim.block.Room3Blocks;
import ru.vadim.item.ModItems;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.UUID;

/**
 * Каторжные работы Казино Вадима («Говношахта», отдельная светлая комната в стиле Мини-мира без монстров):
 *  - Координаты в Places.ROOMS: x 500..526, z −13..13, пол y=63, небо y=78 (вдалеке от всех комнат).
 *  - Игроки попадают сюда с ресепшена казино, если проиграли фишки и не могут/не хотят брать Кредит кровью.
 *  - Автоматически выдаётся неломаемая «Кирка каторжника» и режим SURVIVAL (ломать можно ТОЛЬКО кучки говна).
 *  - 8 респавнящихся источников говна (респавн ~1.1 с), 0 монстров, кнопка «Вернуться в казино» у портала.
 *  - На ресепшене казино говно сдаётся 1 к 1: 1 говно = 1 фишка ($100).
 */
public final class Room5Mine {
	public static final int X0 = 500, X1 = 526, Z0 = -13, Z1 = 13;
	public static final int CX = 513, CZ = 0;
	public static final int FLOOR = 63, SKY = 78, BOTTOM = 59;
	public static final Vec3 SPAWN = new Vec3(CX + 0.5, FLOOR + 1, Z0 + 4.5);

	public static final int POOP_PER_CHIP = 5; // 5 говна = 1 фишка ($50), чтобы не фармить слишком быстро!

	private static final String TAG = "vadim_r5_quarry";
	private static final String RETURN_BTN = "vadim_r5_mine_return";
	private static final String PICK_KEY = "vadim_mine_pick";
	private static final int RESPAWN_TICKS = 50; // ~2.5 с респавн кучки говна

	private static final BlockPos[] PILES = {
			new BlockPos(CX - 4, FLOOR + 1, CZ - 2),
			new BlockPos(CX,     FLOOR + 1, CZ - 2),
			new BlockPos(CX + 4, FLOOR + 1, CZ - 2),
			new BlockPos(CX - 5, FLOOR + 1, CZ + 2),
			new BlockPos(CX - 1, FLOOR + 1, CZ + 2),
			new BlockPos(CX + 3, FLOOR + 1, CZ + 2),
			new BlockPos(CX - 3, FLOOR + 1, CZ + 6),
			new BlockPos(CX + 2, FLOOR + 1, CZ + 6)
	};

	private static final List<Entity> live = new ArrayList<>();
	private static final Map<BlockPos, Long> respawnAt = new HashMap<>();
	private static final Map<UUID, Long> lastClick = new HashMap<>();
	private static Interaction returnBtn;

	private Room5Mine() {}

	public static boolean in(double x, double z) {
		return x >= X0 - 2.0 && x <= X1 + 2.0 && z >= Z0 - 2.0 && z <= Z1 + 2.0;
	}

	public static boolean in(Entity e) {
		return e.level().dimension() == Places.ROOMS && in(e.getX(), e.getZ());
	}

	public static boolean canBreak(BlockPos pos, BlockState state) {
		return in(pos.getX() + 0.5, pos.getZ() + 0.5) && state.is(Room3Blocks.GOVNO);
	}

	public static boolean isMinePick(ItemStack st) {
		if (st == null || st.isEmpty()) return false;
		if (!st.is(Items.IRON_PICKAXE) && !st.is(Items.NETHERITE_PICKAXE)) return false;
		CustomData cd = st.get(DataComponents.CUSTOM_DATA);
		return cd != null && cd.copyTag().getBooleanOr(PICK_KEY, false);
	}

	public static int countGovno(ServerPlayer p) {
		int total = 0;
		var inv = p.getInventory();
		for (int i = 0; i < inv.getContainerSize(); i++) {
			ItemStack st = inv.getItem(i);
			if (st.is(Room3Blocks.GOVNO_ITEM)) total += st.getCount();
		}
		return total;
	}

	public static int takeAllGovno(ServerPlayer p) {
		int total = 0;
		var inv = p.getInventory();
		for (int i = 0; i < inv.getContainerSize(); i++) {
			ItemStack st = inv.getItem(i);
			if (st.is(Room3Blocks.GOVNO_ITEM)) {
				total += st.getCount();
				inv.setItem(i, ItemStack.EMPTY);
			}
		}
		return total;
	}

	/** Забирает говно строго кратно perChip (остаток < perChip остаётся в инвентаре). Возвращает число фишек. */
	public static int takePoopForChips(ServerPlayer p, int perChip) {
		int have = countGovno(p);
		int chips = have / perChip;
		if (chips <= 0) return 0;
		int left = chips * perChip;
		var inv = p.getInventory();
		for (int i = 0; i < inv.getContainerSize() && left > 0; i++) {
			ItemStack st = inv.getItem(i);
			if (!st.is(Room3Blocks.GOVNO_ITEM)) continue;
			int take = Math.min(left, st.getCount());
			st.shrink(take);
			left -= take;
		}
		return chips;
	}

	public static void stripMinePick(ServerPlayer p) {
		var inv = p.getInventory();
		for (int i = 0; i < inv.getContainerSize(); i++) {
			if (isMinePick(inv.getItem(i))) inv.setItem(i, ItemStack.EMPTY);
		}
	}

	private static void ensureMinePick(ServerPlayer p) {
		boolean has = false;
		var inv = p.getInventory();
		for (int i = 0; i < inv.getContainerSize(); i++) {
			ItemStack st = inv.getItem(i);
			if (isMinePick(st)) {
				if (!has && st.is(Items.IRON_PICKAXE)) has = true;
				else inv.setItem(i, ItemStack.EMPTY);
			}
		}
		if (has) return;
		ItemStack pick = new ItemStack(Items.IRON_PICKAXE);
		pick.set(DataComponents.UNBREAKABLE, Unit.INSTANCE);
		pick.set(DataComponents.CUSTOM_NAME, Component.literal("Кирка каторжника")
				.withStyle(s -> s.withItalic(false).withColor(ChatFormatting.GOLD)));
		CompoundTag tag = new CompoundTag();
		tag.putBoolean(PICK_KEY, true);
		pick.set(DataComponents.CUSTOM_DATA, CustomData.of(tag));
		if (!inv.add(pick)) p.drop(pick, false);
	}

	// ======================================================================= вход / выход

	public static void enter(ServerLevel l, ServerPlayer p) {
		if (p.isSpectator()) return;
		if (p.isPassenger()) p.stopRiding();
		if (returnBtn == null || returnBtn.isRemoved()) setup(l);
		p.teleportTo(l, SPAWN.x, SPAWN.y, SPAWN.z, Set.of(), 0f, 0f, true);
		p.fallDistance = 0;
		if (!p.isCreative()) p.setGameMode(GameType.SURVIVAL);
		ensureMinePick(p);
		l.playSound(null, SPAWN.x, SPAWN.y + 1.0, SPAWN.z, SoundEvents.CHORUS_FRUIT_TELEPORT, SoundSource.PLAYERS, 0.85f, 0.9f);
		p.displayClientMessage(Component.literal("Каторга Вадима: копай говно железной киркой! " + POOP_PER_CHIP + " говна = 1 фишка ($" + Room5.CHIP_VALUE + ").")
				.withStyle(ChatFormatting.GOLD, ChatFormatting.BOLD), true);
	}

	public static void returnToCasino(ServerLevel l, ServerPlayer p) {
		if (p.isPassenger()) p.stopRiding();
		stripMinePick(p);
		if (!p.isCreative()) p.setGameMode(GameType.ADVENTURE);
		// Возвращаем прямо к стойке «Приёмка говна» на ресепшене казино (лицом прямо к бункеру)
		Vec3 dst = Room5.POOP_RETURN_POS;
		p.teleportTo(l, dst.x, dst.y, dst.z, Set.of(), -130f, 0f, true);
		p.fallDistance = 0;
		l.playSound(null, dst.x, dst.y + 1.0, dst.z, SoundEvents.EXPERIENCE_ORB_PICKUP, SoundSource.PLAYERS, 0.9f, 1.1f);
		int n = countGovno(p);
		int chips = n / POOP_PER_CHIP;
		if (chips > 0) {
			p.displayClientMessage(Component.literal("Вернулся в казино! У тебя " + n + " говна — сдай в «Приёмку» (= +" + chips + " фиш. / $" + (chips * Room5.CHIP_VALUE) + ")!")
					.withStyle(ChatFormatting.GREEN, ChatFormatting.BOLD), true);
		} else if (n > 0) {
			p.displayClientMessage(Component.literal("У тебя " + n + "/" + POOP_PER_CHIP + " говна — на фишку нужно минимум " + POOP_PER_CHIP + " шт.!")
					.withStyle(ChatFormatting.YELLOW), true);
		} else {
			p.displayClientMessage(Component.literal("Вернулся в казино Вадима!").withStyle(ChatFormatting.GOLD), true);
		}
	}

	public static List<ServerPlayer> playersInMine(ServerLevel l) {
		List<ServerPlayer> out = new ArrayList<>();
		for (ServerPlayer p : l.players()) if (in(p)) out.add(p);
		return out;
	}

	// ======================================================================= события

	public static void register() {
		ServerTickEvents.END_SERVER_TICK.register(Room5Mine::tick);
		ServerEntityEvents.ENTITY_LOAD.register((e, level) -> {
			if (level.dimension() != Places.ROOMS) return;
			if (e instanceof ItemEntity ie && isMinePick(ie.getItem())) {
				ie.discard();
				return;
			}
			if (e.getTags().contains(TAG) && !live.contains(e)) e.discard();
		});
		UseEntityCallback.EVENT.register((player, level, hand, entity, hit) -> {
			if (level.dimension() != Places.ROOMS || hand != InteractionHand.MAIN_HAND) return InteractionResult.PASS;
			if (!entity.getTags().contains(RETURN_BTN)) return InteractionResult.PASS;
			if (level.isClientSide() || !(player instanceof ServerPlayer sp)) return InteractionResult.SUCCESS;
			long now = level.getServer().getTickCount();
			if (now - lastClick.getOrDefault(sp.getUUID(), -10L) < 8) return InteractionResult.SUCCESS;
			lastClick.put(sp.getUUID(), now);
			returnToCasino((ServerLevel) level, sp);
			return InteractionResult.SUCCESS;
		});
		PlayerBlockBreakEvents.AFTER.register((level, player, pos, state, be) -> {
			if (level.dimension() != Places.ROOMS || !(level instanceof ServerLevel l)) return;
			if (!in(pos.getX() + 0.5, pos.getZ() + 0.5) || !state.is(Room3Blocks.GOVNO)) return;
			long now = l.getServer().getTickCount();
			respawnAt.put(pos.immutable(), now + RESPAWN_TICKS);
			l.playSound(null, pos.getX() + 0.5, pos.getY() + 0.4, pos.getZ() + 0.5, SoundEvents.MUD_BREAK, SoundSource.BLOCKS, 0.9f, 0.85f);
			if (player instanceof ServerPlayer sp) {
				// Лут-таблица govno.json роняет 1 шт. прямо на блок; подсказываем текущий запас +1
				int est = countGovno(sp) + (sp.isCreative() ? 0 : 1);
				int chips = est / POOP_PER_CHIP;
				sp.displayClientMessage(Component.literal("Говно: " + est + " шт. (" + chips + " фиш. · курс " + POOP_PER_CHIP + " говна = 1 фишка)")
						.withStyle(ChatFormatting.YELLOW), true);
			}
		});
	}

	private static void tick(MinecraftServer server) {
		ServerLevel l = Places.rooms(server);
		if (l == null) return;
		long now = server.getTickCount();

		// Респавн сломанных кучек говна
		if (!respawnAt.isEmpty()) {
			Iterator<Map.Entry<BlockPos, Long>> it = respawnAt.entrySet().iterator();
			while (it.hasNext()) {
				Map.Entry<BlockPos, Long> e = it.next();
				if (now >= e.getValue()) {
					BlockPos pos = e.getKey();
					if (l.getBlockState(pos).isAir()) {
						l.setBlock(pos, Room3Blocks.GOVNO.defaultBlockState(), Block.UPDATE_ALL);
						l.sendParticles(ParticleTypes.HAPPY_VILLAGER, pos.getX() + 0.5, pos.getY() + 0.4, pos.getZ() + 0.5, 6, 0.3, 0.2, 0.3, 0.0);
						l.playSound(null, pos.getX() + 0.5, pos.getY() + 0.4, pos.getZ() + 0.5, SoundEvents.MUD_PLACE, SoundSource.BLOCKS, 0.65f, 1.15f);
					}
					it.remove();
				}
			}
		}

		// Следим за режимом, сытостью (17 — без авторегена!) и киркой игроков
		List<ServerPlayer> inside = playersInMine(l);
		if (!inside.isEmpty()) {
			if (returnBtn == null || returnBtn.isRemoved()) setup(l);
			for (ServerPlayer p : inside) {
				if (p.isCreative() || p.isSpectator()) continue;
				if (p.gameMode.getGameModeForPlayer() != GameType.SURVIVAL) p.setGameMode(GameType.SURVIVAL);
				if (now % 10 == 0) {
					ensureMinePick(p);
					p.getFoodData().setFoodLevel(17);
					p.getFoodData().setSaturation(0f);
				}
			}
		}
		// Если игрок покинул каторгу (например, телепортом или командой), забираем кирку каторжника
		if (now % 20 == 0) {
			for (ServerPlayer p : l.players()) {
				if (!in(p)) stripMinePick(p);
			}
		}
	}

	// ======================================================================= постройка светлой каторги (стиль Мини-мира)

	private static BlockState b(Block bl) { return bl.defaultBlockState(); }

	private static void set(ServerLevel l, int x, int y, int z, BlockState st) {
		l.setBlock(new BlockPos(x, y, z), st, Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE);
	}

	public static void build(ServerLevel l) {
		long t0 = System.currentTimeMillis();
		clearEntities(l);
		respawnAt.clear();

		Random r = new Random(5511);
		BlockState air = b(Blocks.AIR), black = b(Blocks.BLACK_CONCRETE), sky = b(Room3Blocks.SKY);
		for (int x = X0 - 2; x <= X1 + 2; x++) {
			for (int z = Z0 - 2; z <= Z1 + 2; z++) {
				for (int y = BOTTOM - 1; y <= SKY + 2; y++) {
					boolean outer = x < X0 - 1 || x > X1 + 1 || z < Z0 - 1 || z > Z1 + 1 || y > SKY;
					boolean wall = x == X0 - 1 || x == X1 + 1 || z == Z0 - 1 || z == Z1 + 1;
					BlockState st;
					if (outer) st = air;
					else if (y == SKY) st = sky;
					else if (y <= BOTTOM) st = black;
					else if (wall) st = y >= FLOOR + 1 ? sky : black;
					else if (y == FLOOR) st = b(Blocks.GRASS_BLOCK);
					else if (y < FLOOR) st = b(Blocks.DIRT);
					else st = air;
					set(l, x, y, z, st);
				}
			}
		}

		// Облака на небе и по верхним стенам + Солнце (узнаваемый стиль Мини-мира!)
		for (int k = 0; k < 8; k++) {
			int cx = X0 + 3 + r.nextInt(X1 - X0 - 6), cz = Z0 + 3 + r.nextInt(Z1 - Z0 - 6);
			int w = 2 + r.nextInt(3), d = 1 + r.nextInt(2);
			for (int x = cx - w; x <= cx + w; x++) {
				for (int z = cz - d; z <= cz + d; z++) {
					if (x >= X0 && x <= X1 && z >= Z0 && z <= Z1) set(l, x, SKY, z, b(Room3Blocks.CLOUD));
				}
			}
		}
		for (int x = X1 - 5; x <= X1 - 2; x++) for (int z = Z1 - 5; z <= Z1 - 2; z++) set(l, x, SKY, z, b(Room3Blocks.SUN));

		// Ручеёк вдоль южного края с деревянным мостиком
		for (int x = X0; x <= X1; x++) {
			int wz = Z1 - 3 + (int) Math.round(Math.sin((x - X0) * 0.4) * 0.6);
			set(l, x, FLOOR - 1, wz, b(Blocks.DIRT));
			set(l, x, FLOOR, wz, b(Blocks.WATER));
		}
		for (int x = CX - 1; x <= CX + 1; x++) for (int z = Z1 - 4; z <= Z1 - 2; z++) {
			if (l.getBlockState(new BlockPos(x, FLOOR, z)).is(Blocks.WATER)) set(l, x, FLOOR, z, b(Blocks.OAK_PLANKS));
		}

		// Каторжный карьер (тропинка от портала + огороженная площадка добычи с 8 пьедесталами)
		for (int z = Z0 + 2; z <= CZ + 7; z++) {
			for (int x = CX - 1; x <= CX + 1; x++) set(l, x, FLOOR, z, b(Blocks.DIRT_PATH));
		}
		for (int x = CX - 7; x <= CX + 7; x++) {
			for (int z = CZ - 4; z <= CZ + 8; z++) {
				boolean border = x == CX - 7 || x == CX + 7 || z == CZ - 4 || z == CZ + 8;
				if (border) {
					set(l, x, FLOOR, z, b(Blocks.COBBLESTONE));
				} else {
					set(l, x, FLOOR, z, ((x + z) & 1) == 0 ? b(Blocks.COARSE_DIRT) : b(Blocks.DIRT_PATH));
				}
			}
		}
		// Угловые столбы-фонари карьера
		int[][] posts = {{CX - 7, CZ - 4}, {CX + 7, CZ - 4}, {CX - 7, CZ + 8}, {CX + 7, CZ + 8}};
		for (int[] p : posts) {
			set(l, p[0], FLOOR + 1, p[1], b(Blocks.OAK_LOG));
			set(l, p[0], FLOOR + 2, p[1], b(Blocks.OAK_FENCE));
			set(l, p[0], FLOOR + 3, p[1], b(Blocks.LANTERN));
		}

		// 8 кучек говна на подзоле (сразу готовы к добыче)
		for (BlockPos pile : PILES) {
			set(l, pile.getX(), FLOOR, pile.getZ(), b(Blocks.PODZOL));
			l.setBlock(pile, Room3Blocks.GOVNO.defaultBlockState(), Block.UPDATE_ALL);
		}

		// Небольшой деревенский домик смотрителя слева (декор как в Комнате 3!)
		buildShack(l, X0 + 1, Z0 + 2);

		// Пара декоративных деревьев на востоке
		buildDecoTree(l, X1 - 3, Z0 + 4);
		buildDecoTree(l, X1 - 4, CZ + 6);

		// Золотая арка-портал «Вернуться в Казино» на севере (прямо за спиной при входе)
		BlockState gold = b(Blocks.GOLD_BLOCK), marble = b(Blocks.SMOOTH_QUARTZ), darkOak = b(Blocks.DARK_OAK_PLANKS);
		for (int dx = -2; dx <= 2; dx++) {
			set(l, CX + dx, FLOOR, Z0 + 2, marble);
			set(l, CX + dx, FLOOR, Z0 + 3, marble);
		}
		for (int y = FLOOR + 1; y <= FLOOR + 4; y++) {
			set(l, CX - 2, y, Z0 + 1, y == FLOOR + 1 ? gold : marble);
			set(l, CX + 2, y, Z0 + 1, y == FLOOR + 1 ? gold : marble);
		}
		for (int dx = -2; dx <= 2; dx++) set(l, CX + dx, FLOOR + 5, Z0 + 1, gold);
		for (int dx = -1; dx <= 1; dx++) {
			for (int y = FLOOR + 1; y <= FLOOR + 4; y++) set(l, CX + dx, y, Z0 + 1, darkOak);
		}
		set(l, CX, FLOOR + 4, Z0 + 2, b(Blocks.LANTERN).setValue(LanternBlock.HANGING, true));
		set(l, CX, FLOOR + 1, Z0 + 2, b(Blocks.EMERALD_BLOCK));

		// Трава и цветы вокруг площадки
		for (int x = X0 + 1; x <= X1 - 1; x++) {
			for (int z = Z0 + 1; z <= Z1 - 1; z++) {
				if (!l.getBlockState(new BlockPos(x, FLOOR, z)).is(Blocks.GRASS_BLOCK)) continue;
				if (!l.getBlockState(new BlockPos(x, FLOOR + 1, z)).isAir()) continue;
				int k = r.nextInt(100);
				if (k < 10) set(l, x, FLOOR + 1, z, b(Blocks.SHORT_GRASS));
				else if (k < 12) set(l, x, FLOOR + 1, z, b(Blocks.POPPY));
				else if (k < 14) set(l, x, FLOOR + 1, z, b(Blocks.DANDELION));
			}
		}

		setup(l);
		VadimNaTrone.LOG.info("[room5_mine] Каторга (Говношахта Вадима) построена за {} мс", System.currentTimeMillis() - t0);
	}

	private static void buildShack(ServerLevel l, int x0, int z0) {
		int x1 = x0 + 5, z1 = z0 + 5;
		for (int x = x0; x <= x1; x++) {
			for (int z = z0; z <= z1; z++) {
				set(l, x, FLOOR, z, b(Blocks.COBBLESTONE));
				boolean edge = x == x0 || x == x1 || z == z0 || z == z1;
				boolean corner = (x == x0 || x == x1) && (z == z0 || z == z1);
				for (int y = FLOOR + 1; y <= FLOOR + 3; y++) {
					BlockState st = b(Blocks.AIR);
					if (corner) st = b(Blocks.SPRUCE_LOG);
					else if (edge) {
						st = y == FLOOR + 1 ? b(Blocks.COBBLESTONE) : b(Blocks.OAK_PLANKS);
						if (y == FLOOR + 2 && (x == x0 + 2 || z == z0 + 2)) st = b(Blocks.GLASS_PANE);
					}
					set(l, x, y, z, st);
				}
				set(l, x, FLOOR + 4, z, b(Blocks.OAK_PLANKS));
			}
		}
		for (int k = 0; k <= 2; k++) {
			for (int z = z0 - 1; z <= z1 + 1; z++) {
				set(l, x0 - 1 + k, FLOOR + 4 + k, z, b(Blocks.SPRUCE_STAIRS).setValue(StairBlock.FACING, Direction.EAST));
				set(l, x1 + 1 - k, FLOOR + 4 + k, z, b(Blocks.SPRUCE_STAIRS).setValue(StairBlock.FACING, Direction.WEST));
			}
		}
		for (int z = z0 - 1; z <= z1 + 1; z++) {
			set(l, x0 + 2, FLOOR + 6, z, b(Blocks.SPRUCE_SLAB));
			set(l, x0 + 3, FLOOR + 6, z, b(Blocks.SPRUCE_SLAB));
		}
		BlockState door = b(Blocks.OAK_DOOR).setValue(DoorBlock.FACING, Direction.EAST).setValue(DoorBlock.OPEN, true)
				.setValue(DoorBlock.HALF, DoubleBlockHalf.LOWER);
		set(l, x1, FLOOR + 1, z0 + 2, door);
		set(l, x1, FLOOR + 2, z0 + 2, door.setValue(DoorBlock.HALF, DoubleBlockHalf.UPPER));
	}

	private static void buildDecoTree(ServerLevel l, int tx, int tz) {
		for (int y = FLOOR + 1; y <= FLOOR + 4; y++) set(l, tx, y, tz, b(Blocks.OAK_LOG));
		for (int dx = -2; dx <= 2; dx++) {
			for (int dz = -2; dz <= 2; dz++) {
				for (int dy = 3; dy <= 5; dy++) {
					if (dy == 5 && (Math.abs(dx) > 1 || Math.abs(dz) > 1)) continue;
					if (Math.abs(dx) == 2 && Math.abs(dz) == 2) continue;
					BlockPos p = new BlockPos(tx + dx, FLOOR + dy, tz + dz);
					if (l.getBlockState(p).isAir()) set(l, p.getX(), p.getY(), p.getZ(), b(Blocks.OAK_LEAVES));
				}
			}
		}
	}

	// ======================================================================= энтити каторги (кнопка возврата и вывеска)

	public static void setup(ServerLevel l) {
		clearEntities(l);
		// Восстанавливаем все кучки говна на всякий случай
		for (BlockPos pile : PILES) {
			if (l.getBlockState(pile).isAir()) l.setBlock(pile, Room3Blocks.GOVNO.defaultBlockState(), Block.UPDATE_ALL);
		}
		// Кнопка «Вернуться в казино»
		Interaction in = EntityType.INTERACTION.create(l, EntitySpawnReason.TRIGGERED);
		if (in != null) {
			in.setPos(CX + 0.5, FLOOR + 1.0, Z0 + 2.5);
			in.setWidth(2.8f);
			in.setHeight(3.2f);
			in.setResponse(true);
			in.addTag(TAG);
			in.addTag(RETURN_BTN);
			live.add(in);
			l.addFreshEntity(in);
			returnBtn = in;
		}
		// Парящая золотая фишка над изумрудным блоком возврата
		Display.ItemDisplay chip = EntityType.ITEM_DISPLAY.create(l, EntitySpawnReason.TRIGGERED);
		if (chip != null) {
			chip.setItemStack(new ItemStack(ModItems.CHIP));
			chip.setItemTransform(ItemDisplayContext.NONE);
			chip.setBrightnessOverride(Brightness.FULL_BRIGHT);
			chip.setBillboardConstraints(Display.BillboardConstraints.VERTICAL);
			chip.setPos(CX + 0.5, FLOOR + 2.55, Z0 + 2.5);
			chip.setTransformation(new Transformation(null, null, new Vector3f(1.1f), null));
			chip.addTag(TAG);
			live.add(chip);
			l.addFreshEntity(chip);
		}
		// Табличка портала возврата
		spawnText(l, CX + 0.5, FLOOR + 3.6, Z0 + 2.5, 0.95f,
				Component.literal("ВЕРНУТЬСЯ В КАЗИНО\n").withStyle(ChatFormatting.GOLD, ChatFormatting.BOLD)
						.append(Component.literal("ПКМ: обратно к Приёмке (" + POOP_PER_CHIP + " говна = 1 фишка)").withStyle(ChatFormatting.GREEN)));
		// Табличка над карьером
		spawnText(l, CX + 0.5, FLOOR + 4.3, CZ + 2.0, 0.85f,
				Component.literal("КАТОРЖНЫЕ РАБОТЫ ВАДИМА\n").withStyle(ChatFormatting.YELLOW, ChatFormatting.BOLD)
						.append(Component.literal("Копай говно · " + POOP_PER_CHIP + " говна = 1 фишка ($" + Room5.CHIP_VALUE + ") · Без монстров!").withStyle(ChatFormatting.WHITE)));
	}

	private static void spawnText(ServerLevel l, double x, double y, double z, float scale, Component txt) {
		Display.TextDisplay t = EntityType.TEXT_DISPLAY.create(l, EntitySpawnReason.TRIGGERED);
		if (t == null) return;
		t.setPos(x, y, z);
		t.setBillboardConstraints(Display.BillboardConstraints.VERTICAL);
		t.setBrightnessOverride(Brightness.FULL_BRIGHT);
		t.setBackgroundColor(0xAA170B0A);
		t.setViewRange(2.5f);
		t.setTransformation(new Transformation(null, null, new Vector3f(scale), null));
		t.setText(txt);
		t.addTag(TAG);
		live.add(t);
		l.addFreshEntity(t);
	}

	private static void clearEntities(ServerLevel l) {
		for (Entity e : live) if (e != null && !e.isRemoved()) e.discard();
		live.clear();
		returnBtn = null;
		List<Entity> stale = new ArrayList<>();
		for (Entity e : l.getAllEntities()) if (e.getTags().contains(TAG)) stale.add(e);
		stale.forEach(Entity::discard);
	}
}
