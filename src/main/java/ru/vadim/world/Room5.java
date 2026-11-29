package ru.vadim.world;

import com.mojang.math.Transformation;
import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerEntityEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.event.player.UseEntityCallback;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.particles.DustParticleOptions;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ClientboundSoundPacket;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.Brightness;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.Display;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.Interaction;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LanternBlock;
import net.minecraft.world.level.block.LightBlock;
import net.minecraft.world.level.block.StairBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.saveddata.SavedDataType;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaternionf;
import org.joml.Vector3f;
import ru.vadim.VadimNaTrone;
import ru.vadim.block.ModBlocks;
import ru.vadim.block.Room5Blocks;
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
 * Комната 5 «Казино Вадима» (этап 8):
 * Один роскошный зал 45×45×12 (x 400..444, z −22..22, пол 63, потолок 75, купол 78):
 *  - Бордово-золотой ковёр, мраморные колонны с золотом, гигантская люстра, фиолетовый неон, гирлянды, корона Вадима, гигантские кости, бар.
 *  - Центральный подиум «БАНК ВАДИМА» (цель $10 000): внесение фишек, «Кредит кровью» (−3♥ = +$500), выкуп погибшего друга (−$500).
 *  - Вариант A напряжения: каждые 90 с аренда зала (−$300 из банка) + случайный ивент Вадима (Золотая минута ×2, Горячие утки ×5, Сбой проводки, Золотая фишка в зале).
 *  - 4 игры (в Room5Games): Слот-машины (4 шт.), Блэкджек 21 (2 стола + кооп-подглядывание), Колесо Фортуны (3D), Гонки уточек (4 дорожки).
 *  - После $10 000 открывается Золотой Сейф на юге → заглушка «КОМНАТА 6».
 */
public final class Room5 {
	public static final int X0 = 400, X1 = 444, Z0 = -22, Z1 = 22;
	public static final int CX = 422, CZ = 0;
	public static final int FLOOR = 63, CEIL = 75, DOME = 78;
	public static final Vec3 SPAWN = new Vec3(CX + 0.5, FLOOR + 1, Z0 + 3.5);
	public static final Vec3 ROOM6_SPAWN = new Vec3(CX + 0.5, FLOOR + 1, 34.5);

	public static final int GOAL = 10_000;
	public static final int START_MONEY = 500;
	public static final int TAX_PERIOD = 1800; // 90 секунд между арендой и ивентами Вадима
	public static final int TAX_AMOUNT = 300;
	public static final int EV_NONE = 0, EV_GOLD_SLOTS = 1, EV_HOT_DUCKS = 2, EV_BLACKOUT = 3, EV_GOLD_CHIP = 4;

	static final String TAG = "vadim_r5";
	private static final String BANK_BTN = "vadim_r5_bank", BLOOD_BTN = "vadim_r5_blood",
			REVIVE_BTN = "vadim_r5_revive", BAR_BTN = "vadim_r5_bar", GOLD_CHIP_TAG = "vadim_r5_gchip";

	static final List<Entity> live = new ArrayList<>();
	private static Display.TextDisplay bankBoard;
	private static Display.TextDisplay statusBoard;
	private static Entity[] goldChipEnt;
	private static int activeEvent = EV_NONE;
	private static int eventTicks = 0;
	private static int taxTimer = TAX_PERIOD;
	private static final Set<UUID> deadPlayers = new HashSet<>();
	private static final Map<UUID, Long> luckUntil = new HashMap<>();
	private static final Map<UUID, String> pendingBanner = new HashMap<>();
	private static final Map<UUID, Long> lastInteract = new HashMap<>();
	private static boolean vaultOpened = false;

	private Room5() {}

	public static boolean inRoom5(double x, double z) {
		return x >= X0 - 1.0 && x <= X1 + 1.0 && z >= Z0 - 1.0 && z <= Z1 + 2.5;
	}

	public static boolean in(Entity e) {
		return e.level().dimension() == Places.ROOMS && inRoom5(e.getX(), e.getZ());
	}

	public static int activeEvent() { return activeEvent; }
	public static boolean hasLuck(UUID id, MinecraftServer server) { return luckUntil.getOrDefault(id, 0L) > server.getTickCount(); }
	public static boolean isBlackoutFlicker() { return activeEvent == EV_BLACKOUT; }

	// ======================================================================= постройка зала 45×45

	public static void build(ServerLevel l) {
		long t0 = System.currentTimeMillis();
		clearEntities(l);
		BlockState air = Blocks.AIR.defaultBlockState();
		BlockState black = Blocks.BLACK_CONCRETE.defaultBlockState();
		BlockState carpet = Room5Blocks.CARPET.defaultBlockState();
		BlockState carpetAlt = Room5Blocks.CARPET_ALT.defaultBlockState();
		BlockState wall = Room5Blocks.WALL.defaultBlockState();
		BlockState trim = Room5Blocks.WALL_TRIM.defaultBlockState();
		BlockState neonP = Room5Blocks.NEON_PURPLE.defaultBlockState();
		BlockState neonG = Room5Blocks.NEON_GOLD.defaultBlockState();
		BlockState gold = Blocks.GOLD_BLOCK.defaultBlockState();
		BlockState quartz = Blocks.QUARTZ_PILLAR.defaultBlockState();
		BlockState smoothQ = Blocks.SMOOTH_QUARTZ.defaultBlockState();
		BlockState darkOak = Blocks.DARK_OAK_PLANKS.defaultBlockState();
		BlockState redCarpet = Blocks.RED_CARPET.defaultBlockState();
		BlockState purpConc = Blocks.PURPLE_CONCRETE.defaultBlockState();

		// 1. Очистка и внешняя коробка 45×45 (с запасом до купола y=79)
		for (int x = X0 - 1; x <= X1 + 1; x++) {
			for (int z = Z0 - 1; z <= Z1 + 1; z++) {
				boolean border = x < X0 || x > X1 || z < Z0 || z > Z1;
				set(l, x, FLOOR - 1, z, black);
				set(l, x, DOME + 1, z, black);
				if (border) {
					for (int y = FLOOR; y <= DOME; y++) set(l, x, y, z, black);
					continue;
				}
				// Пол: роскошный бордово-золотой ковёр + синие игровые зоны + красная дорожка
				boolean inSlots = x <= X0 + 8 && z >= -14 && z <= 14;
				boolean inBj = x >= X1 - 9 && z >= -14 && z <= 14;
				boolean inWheel = x <= CX - 7 && z >= 10;
				boolean inDuck = x >= CX + 5 && z >= 10;
				boolean runner = Math.abs(x - CX) <= 2;
				BlockState fl = runner ? Blocks.RED_WOOL.defaultBlockState()
						: (inSlots || inBj || inWheel || inDuck) ? carpetAlt : carpet;
				if (Math.abs(x - CX) == 3) fl = gold; // золотая окантовка центральной дорожки
				set(l, x, FLOOR, z, fl);

				// Воздух внутри + стены по периметру
				boolean isWall = x == X0 || x == X1 || z == Z0 || z == Z1;
				double distC = Math.hypot(x - CX, z - CZ);
				int ceilY = distC <= 13.5 ? DOME : CEIL;
				for (int y = FLOOR + 1; y <= DOME; y++) {
					if (isWall) {
						if (y <= FLOOR + 2) set(l, x, y, z, trim);
						else if (y == CEIL - 1) set(l, x, y, z, ((x + z) % 3 == 0) ? neonP : neonG);
						else if (y < CEIL) set(l, x, y, z, wall);
						else set(l, x, y, z, black);
					} else if (y < ceilY) {
						set(l, x, y, z, air);
					} else if (y == ceilY) {
						if (distC <= 13.5 && distC >= 11.2) set(l, x, y, z, neonP);
						else if (distC <= 7.2 && distC >= 5.6) set(l, x, y, z, neonG);
						else if (distC <= 13.5) set(l, x, y, z, ((x + z) & 1) == 0 ? purpConc : Blocks.POLISHED_BLACKSTONE.defaultBlockState());
						else set(l, x, y, z, ((x % 4 == 0 && z % 4 == 0) ? neonP : Blocks.POLISHED_BLACKSTONE.defaultBlockState()));
					} else {
						set(l, x, y, z, black);
					}
				}
				// Стена перехода купола (кольцо r ≈ 13.5 на y 75..77)
				if (!isWall && distC > 12.6 && distC <= 14.3) {
					for (int y = CEIL; y < DOME; y++) set(l, x, y, z, y == CEIL ? neonP : smoothQ);
				}
			}
		}

		// 2. Огромная многоярусная золотая люстра в центре купола (y 71..78, как на рефе 2!)
		for (int y = 73; y <= DOME; y++) set(l, CX, y, CZ, Blocks.IRON_CHAIN.defaultBlockState());
		// Верхний ярус r=4 (y=74), средний r=3 (y=73), нижний r=1.5 (y=72)
		for (int dx = -4; dx <= 4; dx++) for (int dz = -4; dz <= 4; dz++) {
			double d = Math.hypot(dx, dz);
			if (d <= 4.3 && d >= 3.1) {
				set(l, CX + dx, 74, CZ + dz, (dx + dz) % 2 == 0 ? neonG : gold);
				if ((dx + dz) % 2 == 0) set(l, CX + dx, 73, CZ + dz, Blocks.END_ROD.defaultBlockState());
			}
			if (d <= 2.9 && d >= 1.8) {
				set(l, CX + dx, 73, CZ + dz, neonG);
				set(l, CX + dx, 72, CZ + dz, Blocks.LANTERN.defaultBlockState().setValue(LanternBlock.HANGING, true));
			}
			if (d <= 1.5) {
				set(l, CX + dx, 72, CZ + dz, Blocks.GLOWSTONE.defaultBlockState());
			}
		}
		set(l, CX, 71, CZ, Blocks.END_ROD.defaultBlockState());
		// Ровный тёплый свет по всему залу 45×45
		for (int gx = X0 + 5; gx <= X1 - 5; gx += 7) {
			for (int gz = Z0 + 5; gz <= Z1 - 5; gz += 7) {
				set(l, gx, 72, gz, Blocks.LIGHT.defaultBlockState().setValue(LightBlock.LEVEL, 15));
				set(l, gx, 67, gz, Blocks.LIGHT.defaultBlockState().setValue(LightBlock.LEVEL, 13));
			}
		}

		// 3. 8 мраморных колонн с золотыми капителями и гирляндами по кругу зала
		int[][] pillars = {
				{CX - 11, CZ - 11}, {CX + 11, CZ - 11}, {CX - 11, CZ + 11}, {CX + 11, CZ + 11},
				{CX - 11, CZ}, {CX + 11, CZ}, {CX, CZ - 12}, {CX, CZ + 12}
		};
		for (int[] p : pillars) {
			int px = p[0], pz = p[1];
			set(l, px, FLOOR + 1, pz, gold);
			for (int y = FLOOR + 2; y <= CEIL - 2; y++) set(l, px, y, pz, quartz);
			set(l, px, CEIL - 1, pz, gold);
			// Тёплый фонарь на кронштейне колонны
			int lx = px < CX ? px + 1 : px > CX ? px - 1 : px;
			int lz = pz < CZ ? pz + 1 : pz > CZ ? pz - 1 : pz;
			set(l, lx, FLOOR + 4, lz, Blocks.LANTERN.defaultBlockState().setValue(LanternBlock.HANGING, true));
		}
		// Гирлянды вдоль верхних пролётов
		for (int x = CX - 10; x <= CX + 10; x++) {
			if (x == CX) continue;
			set(l, x, CEIL - 2, CZ - 11, ModBlocks.GARLAND.defaultBlockState());
			set(l, x, CEIL - 2, CZ + 11, ModBlocks.GARLAND.defaultBlockState());
		}
		for (int z = CZ - 10; z <= CZ + 10; z++) {
			if (z == CZ) continue;
			set(l, CX - 11, CEIL - 2, z, ModBlocks.GARLAND.defaultBlockState());
			set(l, CX + 11, CEIL - 2, z, ModBlocks.GARLAND.defaultBlockState());
		}

		// 4. Центральный возвышенный VIP-подиум «БАНК ВАДИМА» (x 418..426, z −4..4)
		for (int x = CX - 4; x <= CX + 4; x++) {
			for (int z = CZ - 4; z <= CZ + 4; z++) {
				boolean edge = Math.abs(x - CX) == 4 || Math.abs(z - CZ) == 4;
				set(l, x, FLOOR + 1, z, edge ? gold : smoothQ);
				if (edge && Math.abs(x - CX) == 4 && Math.abs(z - CZ) == 4) {
					set(l, x, FLOOR + 2, z, gold);
					set(l, x, FLOOR + 3, z, Blocks.LANTERN.defaultBlockState());
				}
			}
		}
		// Ступеньки на подиум с 4 сторон
		for (int d = -1; d <= 1; d++) {
			set(l, CX + d, FLOOR + 1, CZ - 5, Blocks.SMOOTH_QUARTZ_STAIRS.defaultBlockState().setValue(StairBlock.FACING, Direction.SOUTH));
			set(l, CX + d, FLOOR + 1, CZ + 5, Blocks.SMOOTH_QUARTZ_STAIRS.defaultBlockState().setValue(StairBlock.FACING, Direction.NORTH));
			set(l, CX - 5, FLOOR + 1, CZ + d, Blocks.SMOOTH_QUARTZ_STAIRS.defaultBlockState().setValue(StairBlock.FACING, Direction.EAST));
			set(l, CX + 5, FLOOR + 1, CZ + d, Blocks.SMOOTH_QUARTZ_STAIRS.defaultBlockState().setValue(StairBlock.FACING, Direction.WEST));
		}
		// Стойки на подиуме: центр — Сейф Банка (золотой), запад подиума — Кредит кровью (красный), восток подиума — Выкуп друга (изумрудный)
		set(l, CX, FLOOR + 2, CZ, gold);
		set(l, CX, FLOOR + 3, CZ, neonG);
		set(l, CX - 2, FLOOR + 2, CZ, Blocks.RED_NETHER_BRICKS.defaultBlockState());
		set(l, CX - 2, FLOOR + 3, CZ, Blocks.REDSTONE_BLOCK.defaultBlockState());
		set(l, CX + 2, FLOOR + 2, CZ, Blocks.EMERALD_BLOCK.defaultBlockState());
		set(l, CX + 2, FLOOR + 3, CZ, Blocks.BEACON.defaultBlockState());

		// 5. Бар «У Вадима» на северо-западе (x 403..413, z −20..−16)
		for (int x = X0 + 3; x <= X0 + 13; x++) {
			set(l, x, FLOOR + 1, Z0 + 5, darkOak);
			set(l, x, FLOOR + 2, Z0 + 5, Blocks.SMOOTH_QUARTZ_SLAB.defaultBlockState());
			if (x % 3 == 0) set(l, x, FLOOR + 1, Z0 + 7, Blocks.OAK_FENCE.defaultBlockState());
			if (x % 3 == 0) set(l, x, FLOOR + 2, Z0 + 7, redCarpet);
		}
		set(l, X0 + 8, FLOOR + 2, Z0 + 5, Blocks.BREWING_STAND.defaultBlockState());
		set(l, X0 + 5, FLOOR + 2, Z0 + 5, Blocks.LANTERN.defaultBlockState());
		set(l, X0 + 11, FLOOR + 2, Z0 + 5, Blocks.LANTERN.defaultBlockState());
		// Полка бутылок сзади бара
		for (int x = X0 + 4; x <= X0 + 12; x++) {
			set(l, x, FLOOR + 3, Z0 + 1, darkOak);
			if (x % 2 == 0) set(l, x, FLOOR + 4, Z0 + 1, Blocks.AMETHYST_CLUSTER.defaultBlockState());
		}

		// 6. Гигантские игральные кости на северо-востоке (x 434..441, z −20..−14, как на рефе 2!)
		buildGiantDie(l, X1 - 6, FLOOR + 1, Z0 + 4, Blocks.WHITE_CONCRETE.defaultBlockState(), Blocks.BLACK_CONCRETE.defaultBlockState());
		buildGiantDie(l, X1 - 5, FLOOR + 4, Z0 + 5, Blocks.RED_CONCRETE.defaultBlockState(), Blocks.WHITE_CONCRETE.defaultBlockState());

		// 7. Входной лифт-портал на севере (декоративная арка входа из Комнаты 4)
		for (int x = CX - 2; x <= CX + 2; x++) {
			for (int y = FLOOR + 1; y <= FLOOR + 4; y++) {
				if (Math.abs(x - CX) == 2 || y == FLOOR + 4) set(l, x, y, Z0, gold);
				else set(l, x, y, Z0, Blocks.IRON_BLOCK.defaultBlockState());
			}
		}

		// 8. Южный Золотой Сейф выхода (x 420..424, z = Z1) + коридор в заглушку Комнаты 6
		buildVaultFrame(l, state(l.getServer()).won);
		buildRoom6Stub(l);

		// 9. Игры казино (слоты, блэкджек, колесо, гонки уточек)
		Room5Games.buildStructures(l);

		// 10. Неоновые вывески и интерактивные стойки
		spawnDecorAndBank(l);
		Room5Games.spawnEntities(l);

		VadimNaTrone.LOG.info("[room5] Казино Вадима 45×45 построено за {} мс", System.currentTimeMillis() - t0);
	}

	private static void buildGiantDie(ServerLevel l, int x0, int y0, int z0, BlockState body, BlockState dot) {
		for (int dx = 0; dx < 3; dx++) for (int dy = 0; dy < 3; dy++) for (int dz = 0; dz < 3; dz++) {
			boolean centerFace = (dx == 1 && dy == 1) || (dx == 1 && dz == 1) || (dy == 1 && dz == 1);
			boolean cornerDots = (dx == 0 || dx == 2) && (dy == 0 || dy == 2) && dz == 2;
			set(l, x0 + dx, y0 + dy, z0 + dz, (centerFace || cornerDots) ? dot : body);
		}
	}

	public static void buildVaultFrame(ServerLevel l, boolean open) {
		vaultOpened = open;
		BlockState gold = Blocks.GOLD_BLOCK.defaultBlockState();
		BlockState neonG = Room5Blocks.NEON_GOLD.defaultBlockState();
		BlockState doorBlk = open ? Blocks.AIR.defaultBlockState() : Blocks.IRON_BLOCK.defaultBlockState();
		for (int x = CX - 3; x <= CX + 3; x++) {
			for (int y = FLOOR + 1; y <= FLOOR + 5; y++) {
				boolean frame = Math.abs(x - CX) == 3 || y == FLOOR + 5;
				set(l, x, y, Z1, frame ? ((x + y) % 2 == 0 ? gold : neonG) : doorBlk);
				if (!frame && open) set(l, x, y, Z1 + 1, Blocks.AIR.defaultBlockState());
				else if (!frame) set(l, x, y, Z1 + 1, Blocks.GOLD_BLOCK.defaultBlockState());
			}
		}
	}

	private static void buildRoom6Stub(ServerLevel l) {
		BlockState air = Blocks.AIR.defaultBlockState();
		BlockState gray = Blocks.GRAY_CONCRETE.defaultBlockState();
		BlockState smooth = Blocks.SMOOTH_STONE.defaultBlockState();
		// Коридор от сейфа (z 23..29) к заглушке Комнаты 6 (z 29..39)
		for (int z = Z1 + 2; z <= 29; z++) {
			for (int x = CX - 2; x <= CX + 2; x++) {
				for (int y = FLOOR; y <= FLOOR + 5; y++) {
					boolean wall = Math.abs(x - CX) == 2 || y == FLOOR || y == FLOOR + 5;
					set(l, x, y, z, wall ? gray : air);
				}
			}
		}
		for (int x = CX - 6; x <= CX + 6; x++) for (int z = 29; z <= 40; z++) for (int y = 62; y <= 70; y++) {
			boolean shell = x == CX - 6 || x == CX + 6 || z == 29 || z == 40 || y == 62 || y == 70;
			if (z == 29 && Math.abs(x - CX) <= 1 && y >= 64 && y <= 67) set(l, x, y, z, air);
			else set(l, x, y, z, shell ? gray : (y == 63 ? smooth : air));
		}
		set(l, CX, 68, 34, Blocks.LANTERN.defaultBlockState().setValue(LanternBlock.HANGING, true));
		set(l, CX, 69, 34, Blocks.IRON_CHAIN.defaultBlockState());
		for (var e : l.getEntities(EntityType.TEXT_DISPLAY, en -> en.getTags().contains("vadim_r6_stub"))) e.discard();
		var t = EntityType.TEXT_DISPLAY.create(l, EntitySpawnReason.TRIGGERED);
		if (t != null) {
			t.setPos(CX + 0.5, 66.2, 39.2);
			t.setYRot(180f);
			t.setText(Component.literal("КОМНАТА 6\n").withColor(0xFACC15)
					.append(Component.literal("в разработке").withColor(0xA0A0A0)));
			t.setBackgroundColor(0);
			t.setTransformation(new Transformation(null, null, new Vector3f(1.6f), null));
			t.addTag("vadim_r6_stub");
			l.addFreshEntity(t);
		}
	}

	private static void set(ServerLevel l, int x, int y, int z, BlockState st) {
		l.setBlock(new BlockPos(x, y, z), st, Block.UPDATE_CLIENTS);
	}

	// ======================================================================= дисплеи, неон и кнопки подиума

	public static void setup(ServerLevel l) {
		clearEntities(l);
		spawnDecorAndBank(l);
		Room5Games.spawnEntities(l);
	}

	private static void clearEntities(ServerLevel l) {
		for (Entity e : live) if (e != null && !e.isRemoved()) e.discard();
		live.clear();
		bankBoard = null;
		statusBoard = null;
		goldChipEnt = null;
		List<Entity> stale = new ArrayList<>();
		for (Entity e : l.getAllEntities()) if (e.getTags().contains(TAG)) stale.add(e);
		stale.forEach(Entity::discard);
	}

	private static void spawnDecorAndBank(ServerLevel l) {
		// Огромные неоновые вывески на стенах!
		// 1. Корона Вадима — прямо над южным сейфом и ещё одна на северной стене у входа
		spawnNeon(l, "room5_neon_crown", CX + 0.5, 70.6, Z1 - 0.12, 0f, 5.2f);
		spawnNeon(l, "room5_neon_crown", X1 - 7.5, 70.2, Z0 + 0.15, 180f, 4.6f);
		// 2. 777 СЛОТЫ — на западной стене
		spawnNeon(l, "room5_neon_777", X0 + 0.15, 70.5, CZ + 0.5, -90f, 5.0f);
		// 3. БЛЭКДЖЕК 21 — на восточной стене
		spawnNeon(l, "room5_neon_bj", X1 - 0.15, 70.5, CZ + 0.5, 90f, 5.0f);
		// 4. КОЛЕСО ФОРТУНЫ — над юго-западной сценой
		spawnNeon(l, "room5_neon_wheel", X0 + 9.5, 71.2, Z1 - 0.15, 0f, 4.2f);
		// 5. DUCK RACE — над юго-восточной ареной уточек
		spawnNeon(l, "room5_neon_duck", X1 - 9.5, 71.2, Z1 - 0.15, 0f, 4.2f);

		// Центральное табло Банка Вадима (вращается к игрокам — billboard VERTICAL)
		bankBoard = spawnText(l, CX + 0.5, FLOOR + 5.3, CZ + 0.5, 1.55f, Display.BillboardConstraints.VERTICAL);
		statusBoard = spawnText(l, CX + 0.5, FLOOR + 4.35, CZ + 0.5, 0.9f, Display.BillboardConstraints.VERTICAL);
		updateBankBoard(l.getServer());

		// Интерактивные стойки на центральном подиуме
		spawnButton(l, BANK_BTN, CX + 0.5, FLOOR + 2.0, CZ + 0.5, 1.4f, 2.2f);
		spawnLabel(l, CX + 0.5, FLOOR + 3.85, CZ + 0.5,
				Component.literal("💰 БАНК ВАДИМА\n").withStyle(ChatFormatting.GOLD, ChatFormatting.BOLD)
						.append(Component.literal("ПКМ — внести $500 · Shift+ПКМ — $100").withStyle(ChatFormatting.GRAY)));

		spawnButton(l, BLOOD_BTN, CX - 1.5, FLOOR + 2.0, CZ + 0.5, 1.3f, 2.0f);
		spawnLabel(l, CX - 1.5, FLOOR + 3.85, CZ + 0.5,
				Component.literal("🩸 КРЕДИТ КРОВЬЮ\n").withStyle(ChatFormatting.RED, ChatFormatting.BOLD)
						.append(Component.literal("ПКМ: −3♥ → +$500").withStyle(ChatFormatting.YELLOW)));

		spawnButton(l, REVIVE_BTN, CX + 2.5, FLOOR + 2.0, CZ + 0.5, 1.3f, 2.0f);
		spawnLabel(l, CX + 2.5, FLOOR + 3.85, CZ + 0.5,
				Component.literal("✨ ВЫКУП ДРУГА\n").withStyle(ChatFormatting.GREEN, ChatFormatting.BOLD)
						.append(Component.literal("ПКМ: −$500 → воскресить").withStyle(ChatFormatting.GRAY)));

		// Кнопка коктейля удачи на баре
		spawnButton(l, BAR_BTN, X0 + 8.5, FLOOR + 1.5, Z0 + 5.5, 1.4f, 1.6f);
		spawnLabel(l, X0 + 8.5, FLOOR + 3.4, Z0 + 5.5,
				Component.literal("🍸 КОКТЕЙЛЬ УДАЧИ\n").withStyle(ChatFormatting.AQUA, ChatFormatting.BOLD)
						.append(Component.literal("ПКМ: $150 → Удача + скорость 60 с").withStyle(ChatFormatting.GRAY)));
	}

	static Display.ItemDisplay spawnNeon(ServerLevel l, String modelId, double x, double y, double z, float yawDeg, float scale) {
		Display.ItemDisplay d = EntityType.ITEM_DISPLAY.create(l, EntitySpawnReason.TRIGGERED);
		if (d == null) return null;
		ItemStack st = new ItemStack(Items.PAPER);
		st.set(DataComponents.ITEM_MODEL, VadimNaTrone.id(modelId));
		d.setItemStack(st);
		d.setItemTransform(ItemDisplayContext.NONE);
		d.setBrightnessOverride(Brightness.FULL_BRIGHT);
		d.setViewRange(2.5f);
		d.setPos(x, y, z);
		d.setTransformation(new Transformation(null, new Quaternionf().rotateY((float) Math.toRadians(yawDeg)), new Vector3f(scale), null));
		d.addTag(TAG);
		live.add(d);
		l.addFreshEntity(d);
		return d;
	}

	static Display.TextDisplay spawnText(ServerLevel l, double x, double y, double z, float scale, Display.BillboardConstraints bb) {
		Display.TextDisplay t = EntityType.TEXT_DISPLAY.create(l, EntitySpawnReason.TRIGGERED);
		if (t == null) return null;
		t.setPos(x, y, z);
		t.setBillboardConstraints(bb);
		t.setBrightnessOverride(Brightness.FULL_BRIGHT);
		t.setBackgroundColor(0xAA0C0612);
		t.setViewRange(2.5f);
		t.setTransformation(new Transformation(null, null, new Vector3f(scale), null));
		t.addTag(TAG);
		live.add(t);
		l.addFreshEntity(t);
		return t;
	}

	static void spawnLabel(ServerLevel l, double x, double y, double z, Component txt) {
		Display.TextDisplay t = spawnText(l, x, y, z, 0.72f, Display.BillboardConstraints.VERTICAL);
		if (t != null) t.setText(txt);
	}

	static Interaction spawnButton(ServerLevel l, String roleTag, double x, double y, double z, float w, float h) {
		Interaction in = EntityType.INTERACTION.create(l, EntitySpawnReason.TRIGGERED);
		if (in == null) return null;
		in.setPos(x, y, z);
		in.setWidth(w);
		in.setHeight(h);
		in.setResponse(true);
		in.addTag(TAG);
		in.addTag(roleTag);
		live.add(in);
		l.addFreshEntity(in);
		return in;
	}

	// ======================================================================= регистрация событий

	public static void register() {
		ServerTickEvents.END_SERVER_TICK.register(Room5::tick);
		ServerEntityEvents.ENTITY_LOAD.register((e, level) -> {
			if (level.dimension() != Places.ROOMS) return;
			if (e instanceof ItemEntity ie && ie.getItem().is(ModItems.CHIP)) {
				ie.discard();
				return;
			}
			if (e.getTags().contains(TAG) && !live.contains(e)) e.discard();
		});
		UseEntityCallback.EVENT.register((player, level, hand, entity, hit) -> {
			if (level.dimension() != Places.ROOMS || hand != InteractionHand.MAIN_HAND) return InteractionResult.PASS;
			if (!in(player)) return InteractionResult.PASS;
			if (level.isClientSide() || !(player instanceof ServerPlayer sp)) return InteractionResult.SUCCESS;
			long now = level.getServer().getTickCount();
			if (now - lastInteract.getOrDefault(sp.getUUID(), -10L) < 5) return InteractionResult.SUCCESS;
			lastInteract.put(sp.getUUID(), now);

			// Передача $200 фишками другу (ПКМ по игроку с фишками в руке)
			if (entity instanceof ServerPlayer target && sp.getMainHandItem().is(ModItems.CHIP) && !target.isSpectator()) {
				giveMoneyToFriend((ServerLevel) level, sp, target);
				return InteractionResult.SUCCESS;
			}
			if (entity.getTags().contains(BANK_BTN)) { depositBank((ServerLevel) level, sp); return InteractionResult.SUCCESS; }
			if (entity.getTags().contains(BLOOD_BTN)) { bloodLoan((ServerLevel) level, sp); return InteractionResult.SUCCESS; }
			if (entity.getTags().contains(REVIVE_BTN)) { buyRevive((ServerLevel) level, sp); return InteractionResult.SUCCESS; }
			if (entity.getTags().contains(BAR_BTN)) { buyCocktail((ServerLevel) level, sp); return InteractionResult.SUCCESS; }
			if (entity.getTags().contains(GOLD_CHIP_TAG)) { grabGoldChip((ServerLevel) level, sp); return InteractionResult.SUCCESS; }
			if (Room5Games.onInteract((ServerLevel) level, sp, entity)) return InteractionResult.SUCCESS;
			return InteractionResult.PASS;
		});
		ServerLivingEntityEvents.ALLOW_DEATH.register((e, src, amt) -> {
			if (!(e instanceof ServerPlayer p) || !in(p)) return true;
			onDeath(p);
			return false;
		});
		Room5Games.register();
	}

	// ======================================================================= экономика: деньги, банк, кредит кровью, выкуп

	public static int money(MinecraftServer server, UUID id) {
		CState st = state(server);
		return st.money.computeIfAbsent(id.toString(), k -> START_MONEY);
	}

	public static void addMoney(MinecraftServer server, UUID id, int delta) {
		CState st = state(server);
		int cur = st.money.computeIfAbsent(id.toString(), k -> START_MONEY);
		st.money.put(id.toString(), Math.max(0, cur + delta));
		st.setDirty();
	}

	public static boolean spendMoney(MinecraftServer server, UUID id, int amount) {
		if (money(server, id) < amount) return false;
		addMoney(server, id, -amount);
		return true;
	}

	public static int bank(MinecraftServer server) { return state(server).bank; }

	public static void addBank(ServerLevel l, int delta) {
		CState st = state(l.getServer());
		st.bank = Math.max(0, Math.min(GOAL, st.bank + delta));
		st.setDirty();
		updateBankBoard(l.getServer());
		if (st.bank >= GOAL && !st.won) {
			winCasino(l);
		}
	}

	public static void notifyAll(ServerLevel l, String banner) {
		for (ServerPlayer p : playersInRoom5(l)) pendingBanner.put(p.getUUID(), banner);
	}

	public static void enter(ServerLevel l, ServerPlayer p) {
		if (!p.isCreative()) p.setGameMode(GameType.ADVENTURE);
		p.teleportTo(l, SPAWN.x, SPAWN.y, SPAWN.z, Set.of(), 0f, 0f, true);
		p.fallDistance = 0;
		p.setHealth(p.getMaxHealth());
		ensureChipItem(p);
		money(l.getServer(), p.getUUID());
		pendingBanner.put(p.getUUID(), "КАЗИНО ВАДИМА · СОБЕРИТЕ $10 000 В БАНК!");
	}

	private static void ensureChipItem(ServerPlayer p) {
		if (p.isSpectator()) return;
		if (!p.getInventory().contains(new ItemStack(ModItems.CHIP))) {
			p.getInventory().add(new ItemStack(ModItems.CHIP));
		}
	}

	private static void depositBank(ServerLevel l, ServerPlayer p) {
		CState st = state(l.getServer());
		if (st.won) {
			p.displayClientMessage(Component.literal("Сейф уже открыт — бегите на юг!").withStyle(ChatFormatting.GREEN), true);
			return;
		}
		int cur = money(l.getServer(), p.getUUID());
		int want = p.isShiftKeyDown() ? 100 : 500;
		int amt = Math.min(cur, want);
		if (amt <= 0) {
			p.displayClientMessage(Component.literal("Нет фишек! Возьми «Кредит кровью» слева или попроси у друзей!").withStyle(ChatFormatting.RED), true);
			return;
		}
		int need = GOAL - st.bank;
		amt = Math.min(amt, need);
		spendMoney(l.getServer(), p.getUUID(), amt);
		addBank(l, amt);
		l.playSound(null, CX + 0.5, FLOOR + 2.5, CZ + 0.5, SoundEvents.EXPERIENCE_ORB_PICKUP, SoundSource.BLOCKS, 1.0f, 1.25f);
		l.sendParticles(new DustParticleOptions(0xFACC15, 1.4f), CX + 0.5, FLOOR + 3.2, CZ + 0.5, 18, 0.4, 0.4, 0.4, 0.05);
		p.displayClientMessage(Component.literal("Внесено в Банк: +$" + amt + " (всего $" + st.bank + " / $" + GOAL + ")").withStyle(ChatFormatting.GOLD, ChatFormatting.BOLD), true);
	}

	private static void giveMoneyToFriend(ServerLevel l, ServerPlayer from, ServerPlayer to) {
		int amt = Math.min(200, money(l.getServer(), from.getUUID()));
		if (amt <= 0) {
			from.displayClientMessage(Component.literal("У тебя $0 — нечем делиться!").withStyle(ChatFormatting.RED), true);
			return;
		}
		spendMoney(l.getServer(), from.getUUID(), amt);
		addMoney(l.getServer(), to.getUUID(), amt);
		l.playSound(null, to.getX(), to.getY(), to.getZ(), SoundEvents.ITEM_PICKUP, SoundSource.PLAYERS, 0.8f, 1.4f);
		from.displayClientMessage(Component.literal("Передал $" + amt + " игроку " + to.getName().getString()).withStyle(ChatFormatting.GREEN), true);
		to.displayClientMessage(Component.literal(from.getName().getString() + " скинул тебе +$" + amt + "!").withStyle(ChatFormatting.GOLD, ChatFormatting.BOLD), true);
	}

	private static void bloodLoan(ServerLevel l, ServerPlayer p) {
		if (p.isSpectator()) return;
		addMoney(l.getServer(), p.getUUID(), 500);
		l.playSound(null, p.getX(), p.getY(), p.getZ(), SoundEvents.WITHER_HURT, SoundSource.PLAYERS, 0.7f, 0.7f);
		l.sendParticles(new DustParticleOptions(0xDC2626, 1.5f), p.getX(), p.getY() + 1.0, p.getZ(), 24, 0.4, 0.5, 0.4, 0.05);
		p.displayClientMessage(Component.literal("🩸 Кредит кровью: −3♥ → +$500 фишек!").withStyle(ChatFormatting.RED, ChatFormatting.BOLD), true);
		p.hurtServer(l, l.damageSources().magic(), 6.0f); // 3 сердца (может убить, если ХП ≤ 6!)
	}

	private static void buyRevive(ServerLevel l, ServerPlayer p) {
		if (deadPlayers.isEmpty()) {
			p.displayClientMessage(Component.literal("Все живы — выкупать некого!").withStyle(ChatFormatting.GRAY), true);
			return;
		}
		if (!spendMoney(l.getServer(), p.getUUID(), 500)) {
			p.displayClientMessage(Component.literal("Нужно $500 на выкуп друга!").withStyle(ChatFormatting.RED), true);
			return;
		}
		UUID targetId = deadPlayers.iterator().next();
		deadPlayers.remove(targetId);
		ServerPlayer target = l.getServer().getPlayerList().getPlayer(targetId);
		if (target != null) {
			if (!target.isCreative()) target.setGameMode(GameType.ADVENTURE);
			target.setHealth(target.getMaxHealth());
			target.teleportTo(l, CX + 0.5, FLOOR + 2.0, CZ + 2.5, Set.of(), 180f, 0f, true);
			ensureChipItem(target);
			l.sendParticles(ParticleTypes.TOTEM_OF_UNDYING, CX + 0.5, FLOOR + 2.8, CZ + 2.5, 30, 0.4, 0.5, 0.4, 0.15);
			l.playSound(null, CX + 0.5, FLOOR + 2.5, CZ + 2.5, SoundEvents.TOTEM_USE, SoundSource.PLAYERS, 0.9f, 1.0f);
			notifyAll(l, target.getName().getString() + " ВЫКУПЛЕН ИЗ ДОЛГОВ!");
		}
	}

	private static void buyCocktail(ServerLevel l, ServerPlayer p) {
		if (!spendMoney(l.getServer(), p.getUUID(), 150)) {
			p.displayClientMessage(Component.literal("Коктейль Удачи стоит $150!").withStyle(ChatFormatting.RED), true);
			return;
		}
		luckUntil.put(p.getUUID(), l.getServer().getTickCount() + 1200L);
		p.addEffect(new MobEffectInstance(MobEffects.SPEED, 1200, 0, false, false));
		l.playSound(null, p.getX(), p.getY(), p.getZ(), SoundEvents.GENERIC_DRINK.value(), SoundSource.PLAYERS, 0.9f, 1.1f);
		p.displayClientMessage(Component.literal("🍸 Коктейль Удачи! +шанс выигрыша и скорость на 60 с!").withStyle(ChatFormatting.AQUA, ChatFormatting.BOLD), true);
	}

	private static void onDeath(ServerPlayer p) {
		ServerLevel l = (ServerLevel) p.level();
		p.setHealth(p.getMaxHealth());
		deadPlayers.add(p.getUUID());
		p.setGameMode(GameType.SPECTATOR);
		List<ServerPlayer> all = playersInRoom5(l);
		int alive = 0;
		for (ServerPlayer o : all) if (!deadPlayers.contains(o.getUUID()) && !o.isCreative()) alive++;
		if (alive == 0) {
			notifyAll(l, "ВСЕ СГОРЕЛИ В ДОЛГАХ · КАЗИНО СБРОШЕНО!");
			resetAll(l);
			for (ServerPlayer o : all) enter(l, o);
			return;
		}
		notifyAll(l, p.getName().getString() + " УПАЛ В ДОЛГИ · ВЫКУП $500 В БАНКЕ!");
	}

	private static void winCasino(ServerLevel l) {
		CState st = state(l.getServer());
		st.won = true;
		st.setDirty();
		activeEvent = EV_NONE;
		eventTicks = 0;
		clearGoldChip();
		buildVaultFrame(l, true);
		updateBankBoard(l.getServer());
		notifyAll(l, "★ БАНК СОБРАН! ЗОЛОТОЙ СЕЙФ НА ЮГЕ ОТКРЫТ! ★");
		for (ServerPlayer p : playersInRoom5(l)) {
			p.connection.send(new ClientboundSoundPacket(BuiltInRegistries.SOUND_EVENT.wrapAsHolder(SoundEvents.UI_TOAST_CHALLENGE_COMPLETE),
					SoundSource.MASTER, p.getX(), p.getEyeY(), p.getZ(), 1.0f, 1.0f, l.getRandom().nextLong()));
		}
		l.sendParticles(ParticleTypes.TOTEM_OF_UNDYING, CX + 0.5, FLOOR + 3.0, Z1 - 1.5, 80, 2.0, 2.0, 1.0, 0.3);
	}

	// ======================================================================= ивенты Вадима (Вариант A)

	public static void triggerRandomEvent(ServerLevel l, int forced) {
		CState st = state(l.getServer());
		if (st.won) return;
		Random r = new Random();
		// Аренда зала −$300 (если есть деньги в банке)
		if (forced < 0 && st.bank > 0) {
			int take = Math.min(st.bank, TAX_AMOUNT);
			st.bank -= take;
			st.setDirty();
			updateBankBoard(l.getServer());
		}
		int ev = forced > 0 ? forced : (1 + r.nextInt(4));
		activeEvent = ev;
		clearGoldChip();
		if (ev == EV_GOLD_SLOTS) {
			eventTicks = 800; // 40 с
			notifyAll(l, "★ ЗОЛОТАЯ МИНУТА: ВСЕ СЛОТЫ ПЛАТЯТ ×2! ★");
			soundAll(l, SoundEvents.BELL_BLOCK, 1.2f);
		} else if (ev == EV_HOT_DUCKS) {
			eventTicks = 1200; // 60 с
			notifyAll(l, "🦆 ГОРЯЧИЕ УТКИ: ГОНКА ПЛАТИТ ×5! 🦆");
			soundAll(l, SoundEvents.CHICKEN_AMBIENT, 1.4f);
		} else if (ev == EV_BLACKOUT) {
			eventTicks = 360; // 18 с
			notifyAll(l, "⚡ СБОЙ ПРОВОДКИ КАЗИНО! ОСТОРОЖНО — ИСКРЫ! ⚡");
			soundAll(l, ModSounds.ROOM4_LIGHTS_OUT, 1.0f);
		} else if (ev == EV_GOLD_CHIP) {
			eventTicks = 500; // 25 с
			spawnGoldChip(l);
			notifyAll(l, "💰 В ЗАЛЕ ПОЯВИЛАСЬ ЗОЛОТАЯ ФИШКА (+$600) — ХВАТАЙТЕ! 💰");
			soundAll(l, SoundEvents.AMETHYST_BLOCK_CHIME, 1.3f);
		}
	}

	private static void spawnGoldChip(ServerLevel l) {
		clearGoldChip();
		Random r = new Random();
		double[][] spots = {
				{CX - 14.5, CZ - 14.5}, {CX + 14.5, CZ - 14.5}, {CX - 14.5, CZ + 6.5},
				{CX + 14.5, CZ + 6.5}, {CX - 7.5, CZ - 9.5}, {CX + 7.5, CZ + 8.5}
		};
		double[] s = spots[r.nextInt(spots.length)];
		Display.ItemDisplay d = EntityType.ITEM_DISPLAY.create(l, EntitySpawnReason.TRIGGERED);
		if (d == null) return;
		d.setItemStack(new ItemStack(ModItems.CHIP));
		d.setItemTransform(ItemDisplayContext.NONE);
		d.setBrightnessOverride(Brightness.FULL_BRIGHT);
		d.setGlowingTag(true);
		d.setPos(s[0], FLOOR + 1.9, s[1]);
		d.setTransformation(new Transformation(null, null, new Vector3f(1.5f), null));
		d.addTag(TAG);
		d.addTag(GOLD_CHIP_TAG);
		Interaction in = spawnButton(l, GOLD_CHIP_TAG, s[0], FLOOR + 1.0, s[1], 1.4f, 1.8f);
		live.add(d);
		l.addFreshEntity(d);
		goldChipEnt = new Entity[]{d, in};
	}

	private static void clearGoldChip() {
		if (goldChipEnt != null) {
			for (Entity e : goldChipEnt) if (e != null && !e.isRemoved()) { live.remove(e); e.discard(); }
			goldChipEnt = null;
		}
	}

	private static void grabGoldChip(ServerLevel l, ServerPlayer p) {
		if (goldChipEnt == null) return;
		Vec3 pos = goldChipEnt[0].position();
		clearGoldChip();
		activeEvent = EV_NONE;
		eventTicks = 0;
		addMoney(l.getServer(), p.getUUID(), 600);
		l.sendParticles(ParticleTypes.TOTEM_OF_UNDYING, pos.x, pos.y, pos.z, 28, 0.5, 0.5, 0.5, 0.2);
		soundAll(l, SoundEvents.EXPERIENCE_ORB_PICKUP, 1.4f);
		notifyAll(l, p.getName().getString() + " ПОЙМАЛ ЗОЛОТУЮ ФИШКУ (+$600)!");
	}

	private static void soundAll(ServerLevel l, net.minecraft.sounds.SoundEvent ev, float pitch) {
		for (ServerPlayer p : playersInRoom5(l)) {
			p.connection.send(new ClientboundSoundPacket(BuiltInRegistries.SOUND_EVENT.wrapAsHolder(ev),
					SoundSource.MASTER, p.getX(), p.getEyeY(), p.getZ(), 0.85f, pitch, l.getRandom().nextLong()));
		}
	}

	// ======================================================================= основной тик

	private static void tick(MinecraftServer server) {
		ServerLevel l = Places.rooms(server);
		if (l == null) return;
		List<ServerPlayer> here = playersInRoom5(l);
		if (here.isEmpty()) return;
		long now = server.getTickCount();
		CState st = state(server);

		if (bankBoard == null || bankBoard.isRemoved()) setup(l);
		if (st.won != vaultOpened) buildVaultFrame(l, st.won);

		// Удерживаем наблюдателей в зале и выдаём фишки вошедшим
		for (ServerPlayer p : here) {
			if (p.isSpectator() && !p.isCreative()) {
				double cx = Math.max(X0 + 1.0, Math.min(X1 - 1.0, p.getX()));
				double cz = Math.max(Z0 + 1.0, Math.min(Z1 - 1.0, p.getZ()));
				double cy = Math.max(FLOOR + 1.0, Math.min(CEIL - 1.5, p.getY()));
				if (cx != p.getX() || cz != p.getZ() || cy != p.getY()) p.teleportTo(l, cx, cy, cz, Set.of(), p.getYRot(), p.getXRot(), false);
			} else if (now % 20 == 0) {
				ensureChipItem(p);
				money(server, p.getUUID());
			}
		}

		// Аренда зала и ивенты Вадима (Вариант A)
		if (!st.won) {
			if (eventTicks > 0) {
				eventTicks--;
				if (activeEvent == EV_GOLD_CHIP && goldChipEnt != null && goldChipEnt[0] instanceof Display.ItemDisplay d) {
					d.setTransformation(new Transformation(null, new Quaternionf().rotateY((now * 0.14f) % 6.283f), new Vector3f(1.5f), null));
					if (now % 6 == 0) l.sendParticles(new DustParticleOptions(0xFACC15, 1.2f), d.getX(), d.getY(), d.getZ(), 3, 0.3, 0.3, 0.3, 0.02);
				}
				if (activeEvent == EV_BLACKOUT && now % 15 == 0) {
					Random r = new Random();
					ServerPlayer pick = here.get(r.nextInt(here.size()));
					l.sendParticles(ParticleTypes.ELECTRIC_SPARK, pick.getX() + r.nextDouble() * 4 - 2, FLOOR + 3.5, pick.getZ() + r.nextDouble() * 4 - 2, 12, 0.4, 0.4, 0.4, 0.15);
					l.playSound(null, pick.getX(), pick.getY(), pick.getZ(), ModSounds.ZAVOD_SPARK, SoundSource.BLOCKS, 0.7f, 1.1f);
				}
				if (eventTicks == 0) {
					activeEvent = EV_NONE;
					clearGoldChip();
				}
			}
			if (--taxTimer <= 0) {
				taxTimer = TAX_PERIOD;
				triggerRandomEvent(l, -1);
			}
		}

		// Тикаем все 4 игры
		Room5Games.tick(l, here, now);

		if (now % 10 == 0) updateBankBoard(server);

		// Шлём состояние HUD всем игрокам в казино
		if (now % 4 == 0 || !pendingBanner.isEmpty()) {
			int evSec = (eventTicks + 19) / 20;
			int txSec = (taxTimer + 19) / 20;
			for (ServerPlayer p : here) {
				if (!ServerPlayNetworking.canSend(p, HubPayloads.Room5State.TYPE)) continue;
				String bn = pendingBanner.remove(p.getUUID());
				ServerPlayNetworking.send(p, new HubPayloads.Room5State(
						money(server, p.getUUID()), st.bank, GOAL, activeEvent, evSec, txSec, st.won, bn == null ? "" : bn));
			}
		}
	}

	private static void updateBankBoard(MinecraftServer server) {
		if (bankBoard == null || bankBoard.isRemoved()) return;
		CState st = state(server);
		bankBoard.setText(Component.literal("★ БАНК ВАДИМА ★\n").withStyle(ChatFormatting.GOLD, ChatFormatting.BOLD)
				.append(Component.literal("$" + st.bank + " / $" + GOAL)
						.withStyle(st.won ? ChatFormatting.GREEN : ChatFormatting.YELLOW, ChatFormatting.BOLD)));
		if (statusBoard != null && !statusBoard.isRemoved()) {
			if (st.won) {
				statusBoard.setText(Component.literal("СЕЙФ НА ЮГЕ ОТКРЫТ!").withStyle(ChatFormatting.GREEN, ChatFormatting.BOLD));
			} else if (activeEvent != EV_NONE) {
				String ev = activeEvent == EV_GOLD_SLOTS ? "★ ЗОЛОТАЯ МИНУТА: СЛОТЫ ×2 ★"
						: activeEvent == EV_HOT_DUCKS ? "🦆 ГОРЯЧИЕ УТКИ: ГОНКА ×5 🦆"
						: activeEvent == EV_BLACKOUT ? "⚡ СБОЙ ПРОВОДКИ КАЗИНО ⚡"
						: "💰 ИЩИТЕ ЗОЛОТУЮ ФИШКУ (+$600)! 💰";
				statusBoard.setText(Component.literal(ev + " (" + ((eventTicks + 19) / 20) + "с)").withStyle(ChatFormatting.LIGHT_PURPLE, ChatFormatting.BOLD));
			} else {
				statusBoard.setText(Component.literal("Аренда (−$300) и ивент через " + ((taxTimer + 19) / 20) + "с").withStyle(ChatFormatting.GRAY));
			}
		}
	}

	static List<ServerPlayer> playersInRoom5(ServerLevel l) {
		List<ServerPlayer> out = new ArrayList<>();
		for (ServerPlayer p : l.players()) if (in(p)) out.add(p);
		return out;
	}

	// ======================================================================= сброс и отладка

	public static void resetAll(ServerLevel l) {
		CState st = state(l.getServer());
		st.bank = 0;
		st.won = false;
		st.money.clear();
		st.setDirty();
		deadPlayers.clear();
		luckUntil.clear();
		activeEvent = EV_NONE;
		eventTicks = 0;
		taxTimer = TAX_PERIOD;
		clearGoldChip();
		buildVaultFrame(l, false);
		Room5Games.resetAll(l);
		updateBankBoard(l.getServer());
	}

	public static void debugWin(ServerLevel l) {
		addBank(l, GOAL);
	}

	public static String debug(MinecraftServer server) {
		CState st = state(server);
		return "Казино Вадима: банк $" + st.bank + "/$" + GOAL + ", победа=" + st.won
				+ ", ивент=" + activeEvent + " (" + eventTicks + "т), аренда через " + (taxTimer / 20) + "с";
	}

	// ======================================================================= сохранение

	static CState state(MinecraftServer server) {
		return server.overworld().getDataStorage().computeIfAbsent(CState.TYPE);
	}

	static final class CState extends SavedData {
		static final Codec<CState> CODEC = RecordCodecBuilder.create(i -> i.group(
				Codec.INT.fieldOf("bank").forGetter(s -> s.bank),
				Codec.BOOL.fieldOf("won").forGetter(s -> s.won),
				Codec.unboundedMap(Codec.STRING, Codec.INT).fieldOf("money").forGetter(s -> s.money)
		).apply(i, (b, w, m) -> {
			CState s = new CState();
			s.bank = b;
			s.won = w;
			s.money.putAll(m);
			return s;
		}));
		static final SavedDataType<CState> TYPE = new SavedDataType<>("vadim_room5_casino", CState::new, CODEC, null);
		int bank = 0;
		boolean won = false;
		final Map<String, Integer> money = new HashMap<>();
	}
}
