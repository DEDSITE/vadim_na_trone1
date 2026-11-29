package ru.vadim.world;

import com.mojang.math.Transformation;
import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerEntityEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.event.player.UseBlockCallback;
import net.fabricmc.fabric.api.event.player.UseEntityCallback;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.particles.DustParticleOptions;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.protocol.game.ClientboundBlockUpdatePacket;
import net.minecraft.network.protocol.game.ClientboundSoundPacket;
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
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.DoorHingeSide;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.saveddata.SavedDataType;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaternionf;
import org.joml.Vector3f;
import ru.vadim.VadimNaTrone;
import ru.vadim.block.Room4Blocks;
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
 * Комната 4 «Бэкрумс», этап 7г: оператор — камера VLOGCAM (ночной режим на N, зум колесом, батарея 75 с),
 * розетки в стенах запитанных секторов, скрытые метки Вадима (стрелки к выходу, активация ПКМ ~2 с → видны всем)
 * и скрытый выход-лифт (глухая стена из обоев, долгий ПКМ ~6 с → проявляется лифт и панель кода, «ВЫХОД НАЙДЕН»).
 */
public final class Room4Operator {
	public static final String SECRET_OP = "vadim_r4_op_secret";
	static final String MARK_TAG = "vadim_r4_mark", EXIT_TAG = "vadim_r4_exit", SCOUT_TAG = "vadim_r4_scout";
	public static final int H_MARK = 84, H_ACTIVATE_MARK = 85, H_EXIT_HINT = 86, H_ACTIVATE_EXIT = 87,
			H_EXIT_FOUND = 88, H_OUTLET = 89, H_OUTLET_DEAD = 90, H_CHARGING = 91, H_CAM_DEAD = 92;
	/** Полный заряд батареи камеры: 75 секунд (1500 тиков) активного ночного режима. */
	static final int MAX_BATTERY = 1500;
	static final int MARK_HOLD_TICKS = 40;   // ~2 с
	static final int EXIT_HOLD_TICKS = 120;  // ~6 с
	static final int CHARGE_TICKS = 50;      // ~2.5 с до 100%

	static BlockPos[] outlets;
	static Direction[] outletFacing;
	static int[] outletSector;
	static List<MarkSpot> markSpots;
	static long seedFor = Long.MIN_VALUE;

	static final Map<Integer, Entity[]> markEnt = new HashMap<>();
	static final Map<Integer, Display.ItemDisplay> scoutEnt = new HashMap<>();
	static Entity[] exitEnt;
	static final List<Entity> live = new ArrayList<>();
	static final Map<UUID, Boolean> nightOn = new HashMap<>();
	static final Map<UUID, Hold> holds = new HashMap<>();
	static final Map<UUID, Integer> lastBatterySent = new HashMap<>();

	private Room4Operator() {}

	record MarkSpot(BlockPos wall, Direction facing, boolean pointsRight) {}

	static final class Hold {
		int kind;   // 1 = mark, 2 = exit, 3 = outlet
		int idx;    // mark index or outlet index
		long lastTick;
		int progress;
	}

	// ======================================================================= планировка розеток и меток

	static void compute(ServerLevel l) {
		Room4.Layout lay = Room4.layout(l);
		Room4Power.compute(l);
		Room4Signal.compute(l);
		if (seedFor == lay.seed && outlets != null) return;
		seedFor = lay.seed;
		Random r = new Random(lay.seed * 41 + 9);
		outlets = new BlockPos[6];
		outletFacing = new Direction[6];
		outletSector = new int[6];
		for (int s = 0; s < 3; s++) {
			List<int[]> cells = new ArrayList<>();
			for (int i = 0; i < Room4.N; i++) for (int j = 0; j < Room4.N; j++) {
				if (Room4.sector(i, j) != s || lay.dark[i][j] != 0) continue;
				if (Room4.inside(i, j, Room4.HALL_I0, Room4.HALL_I1, Room4.HALL_J0, Room4.HALL_J1)) continue;
				cells.add(new int[]{i, j});
			}
			java.util.Collections.shuffle(cells, r);
			int placed = 0;
			for (int[] c : cells) {
				if (placed >= 2) break;
				int slot = s * 2 + placed;
				if (findWallForOutlet(lay, c[0], c[1], slot, s)) placed++;
			}
		}
		// 45 меток Вадима (по 15 на сектор), стрелки указывают к центру/лифту — чтобы игроки понимали, куда бежать!
		markSpots = new ArrayList<>();
		for (int s = 0; s < 3; s++) {
			List<int[]> cells = new ArrayList<>();
			for (int i = 0; i < Room4.N; i++) for (int j = 0; j < Room4.N; j++) {
				if (Room4.sector(i, j) != s) continue;
				if (Room4.inside(i, j, Room4.HALL_I0, Room4.HALL_I1, Room4.HALL_J0, Room4.HALL_J1)) continue;
				cells.add(new int[]{i, j});
			}
			java.util.Collections.shuffle(cells, r);
			int added = 0;
			for (int[] c : cells) {
				if (added >= 15) break;
				MarkSpot ms = findWallForMark(lay, c[0], c[1]);
				if (ms != null) { markSpots.add(ms); added++; }
			}
		}
	}

	private static boolean busyWall(BlockPos cand) {
		if (Room4Power.boxes != null) for (BlockPos b : Room4Power.boxes) if (cand.equals(b) || cand.above().equals(b)) return true;
		if (Room4Signal.phones != null) for (BlockPos b : Room4Signal.phones) if (cand.equals(b) || cand.above().equals(b)) return true;
		if (outlets != null) for (BlockPos b : outlets) if (b != null && (cand.equals(b) || cand.below().equals(b))) return true;
		return false;
	}

	private static boolean findWallForOutlet(Room4.Layout lay, int i, int j, int slot, int s) {
		int x0 = Room4.X0 + i * Room4.CELL, z0 = Room4.Z0 + j * Room4.CELL;
		for (int k = 3; k <= 7; k++) {
			int[][] tries = {{x0 + k, z0, 0, 1}, {x0 + k, z0 + Room4.CELL, 0, -1}, {x0, z0 + k, 1, 0}, {x0 + Room4.CELL, z0 + k, -1, 0}};
			for (int[] t : tries) {
				int x = t[0], z = t[1], dx = t[2], dz = t[3];
				if (!lay.wallAt(x, z) || lay.wallAt(x + dx, z + dz)) continue;
				if (!lay.wallAt(x + dz, z + dx) || !lay.wallAt(x - dz, z - dx)) continue;
				BlockPos cand = new BlockPos(x, Room4.FLOOR + 1, z);
				if (busyWall(cand)) continue;
				outlets[slot] = cand;
				outletFacing[slot] = dx == 1 ? Direction.EAST : dx == -1 ? Direction.WEST : dz == 1 ? Direction.SOUTH : Direction.NORTH;
				outletSector[slot] = s;
				return true;
			}
		}
		return false;
	}

	private static MarkSpot findWallForMark(Room4.Layout lay, int i, int j) {
		int x0 = Room4.X0 + i * Room4.CELL, z0 = Room4.Z0 + j * Room4.CELL;
		for (int k = 3; k <= 7; k++) {
			int[][] tries = {{x0 + k, z0, 0, 1}, {x0 + k, z0 + Room4.CELL, 0, -1}, {x0, z0 + k, 1, 0}, {x0 + Room4.CELL, z0 + k, -1, 0}};
			for (int[] t : tries) {
				int x = t[0], z = t[1], dx = t[2], dz = t[3];
				if (!lay.wallAt(x, z) || lay.wallAt(x + dx, z + dz)) continue;
				BlockPos cand = new BlockPos(x, Room4.FLOOR + 2, z);
				if (busyWall(cand)) continue;
				Direction f = dx == 1 ? Direction.EAST : dx == -1 ? Direction.WEST : dz == 1 ? Direction.SOUTH : Direction.NORTH;
				// определяем, куда стрелке показывать вдоль стены (влево или вправо для смотрящего на стену) к центру Room4.LIFT
				double toX = Room4.LIFT.x - (x + 0.5), toZ = Room4.LIFT.z - (z + 0.5);
				// вектор «вправо» на плоскости стены для зрителя, стоящего перед стеной и смотрящего на неё (-f):
				// facing=SOUTH (+Z) -> зритель смотрит на -Z -> право это +X
				// facing=NORTH (-Z) -> зритель смотрит на +Z -> право это -X
				// facing=EAST (+X)  -> зритель смотрит на -X -> право это -Z
				// facing=WEST (-X)  -> зритель смотрит на +X -> право это +Z
				double rx = f == Direction.SOUTH ? 1 : f == Direction.NORTH ? -1 : 0;
				double rz = f == Direction.WEST ? 1 : f == Direction.EAST ? -1 : 0;
				boolean right = (toX * rx + toZ * rz) >= 0;
				return new MarkSpot(cand, f, right);
			}
		}
		return null;
	}

	/** Из Room4.build: ставит розетки и маскирует выход глухой стеной, если ещё не найден. */
	public static void place(ServerLevel l) {
		compute(l);
		OState st = state(l.getServer());
		for (int k = 0; k < outlets.length; k++) if (outlets[k] != null) {
			l.setBlock(outlets[k], Room4Blocks.OUTLET.defaultBlockState()
					.setValue(Room4Blocks.FuseBox.FACING, outletFacing[k])
					.setValue(Room4Blocks.FuseBox.POWERED, Room4Power.powered(l.getServer(), outletSector[k])), Block.UPDATE_CLIENTS);
		}
		applyExitWall(l, st.exitFound);
		clearEntities();
	}

	/** Вычисляет блок коробки лифта (все 4 стены): в замаскированном виде — сплошные обои, в проявленном — камень + двери + панель кода. */
	private static BlockState liftBlockAt(int x, int y, int z, int cx, int cz, boolean revealed, boolean open) {
		if (!revealed) {
			return ((y == Room4.FLOOR + 1) ? Room4Blocks.WALL_BASE : Room4Blocks.WALL).defaultBlockState();
		}
		if (z == cz + 2) {
			if ((x == cx - 1 || x == cx) && (y == Room4.FLOOR + 1 || y == Room4.FLOOR + 2)) {
				return Blocks.IRON_DOOR.defaultBlockState()
						.setValue(DoorBlock.FACING, Direction.NORTH)
						.setValue(DoorBlock.HALF, y == Room4.FLOOR + 1 ? DoubleBlockHalf.LOWER : DoubleBlockHalf.UPPER)
						.setValue(DoorBlock.HINGE, x == cx ? DoorHingeSide.RIGHT : DoorHingeSide.LEFT)
						.setValue(DoorBlock.OPEN, open);
			}
			if (x == cx + 1 && y == Room4.FLOOR + 2) {
				return Room4Blocks.KEYPAD.defaultBlockState()
						.setValue(Room4Blocks.Keypad.FACING, Direction.SOUTH)
						.setValue(Room4Blocks.Keypad.OPEN, open);
			}
		}
		return ((y == Room4.FLOOR + 5) ? Blocks.POLISHED_ANDESITE : Blocks.SMOOTH_STONE).defaultBlockState();
	}

	/** Маскирует ВСЮ коробку лифта (все 4 стены) обоями, если !found, или проявляет настоящий лифт и панель кода, если found. */
	public static void applyExitWall(ServerLevel l, boolean found) {
		int cx = (int) Math.floor(Room4.LIFT.x), cz = (int) Math.floor(Room4.LIFT.z);
		boolean open = found && Room4Signal.unlocked(l.getServer());
		for (int x = cx - 2; x <= cx + 2; x++) {
			for (int z = cz - 2; z <= cz + 2; z++) {
				boolean edge = x == cx - 2 || x == cx + 2 || z == cz - 2 || z == cz + 2;
				if (!edge) continue;
				for (int y = Room4.FLOOR + 1; y < Room4.TOP; y++) {
					l.setBlock(new BlockPos(x, y, z), liftBlockAt(x, y, z, cx, cz, found, open), Block.UPDATE_CLIENTS);
				}
			}
		}
	}

	/**
	 * Клиентский «рентген» лифта СТРОГО одному Оператору:
	 * при включённом ночном режиме (show=true) он видит настоящий лифт без обоев (камень, двери, панель),
	 * при выключении (show=false) — обратно обычные жёлтые обои. Остальные игроки видят только обои!
	 */
	private static void sendLiftPreview(ServerLevel l, ServerPlayer op, boolean show) {
		int cx = (int) Math.floor(Room4.LIFT.x), cz = (int) Math.floor(Room4.LIFT.z);
		boolean open = Room4Signal.unlocked(l.getServer());
		for (int x = cx - 2; x <= cx + 2; x++) {
			for (int z = cz - 2; z <= cz + 2; z++) {
				boolean edge = x == cx - 2 || x == cx + 2 || z == cz - 2 || z == cz + 2;
				if (!edge) continue;
				for (int y = Room4.FLOOR + 1; y < Room4.TOP; y++) {
					BlockPos bp = new BlockPos(x, y, z);
					BlockState st = show ? liftBlockAt(x, y, z, cx, cz, true, open) : l.getBlockState(bp);
					op.connection.send(new ClientboundBlockUpdatePacket(bp, st));
				}
			}
		}
	}

	// ======================================================================= регистрация

	public static void register() {
		ServerTickEvents.END_SERVER_TICK.register(Room4Operator::tick);
		ServerEntityEvents.ENTITY_LOAD.register((e, level) -> {
			if (level.dimension() != Places.ROOMS) return;
			if (e instanceof ItemEntity ie && ie.getItem().is(ModItems.CAMERA)) {
				ie.discard();
				for (ServerPlayer p : level.players()) if (Room4Power.in(p) && isOperator(p)) giveCamera(p);
				return;
			}
			if (!live.contains(e) && (e.getTags().contains(MARK_TAG) || e.getTags().contains(EXIT_TAG) || e.getTags().contains(SCOUT_TAG))) e.discard();
		});
		UseEntityCallback.EVENT.register((player, level, hand, entity, hit) -> {
			if (level.dimension() != Places.ROOMS || hand != InteractionHand.MAIN_HAND) return InteractionResult.PASS;
			if (entity.getTags().contains(MARK_TAG)) {
				if (!level.isClientSide() && player instanceof ServerPlayer sp) holdMark((ServerLevel) level, sp, entity);
				return InteractionResult.SUCCESS;
			}
			if (entity.getTags().contains(EXIT_TAG)) {
				if (!level.isClientSide() && player instanceof ServerPlayer sp) holdExit((ServerLevel) level, sp);
				return InteractionResult.SUCCESS;
			}
			return InteractionResult.PASS;
		});
		UseBlockCallback.EVENT.register((player, level, hand, hit) -> {
			if (level.dimension() != Places.ROOMS || hand != InteractionHand.MAIN_HAND) return InteractionResult.PASS;
			if (!level.getBlockState(hit.getBlockPos()).is(Room4Blocks.OUTLET)) return InteractionResult.PASS;
			if (!level.isClientSide() && player instanceof ServerPlayer sp) holdOutlet((ServerLevel) level, sp, hit.getBlockPos());
			return InteractionResult.SUCCESS;
		});
		ServerPlayNetworking.registerGlobalReceiver(HubPayloads.Room4CamState.TYPE,
				(p, ctx) -> ctx.server().execute(() -> {
					ServerPlayer sp = ctx.player();
					nightOn.put(sp.getUUID(), p.night());
					if (sp.level() instanceof ServerLevel sl && sl.dimension() == Places.ROOMS && isOperator(sp) && !state(ctx.server()).exitFound) {
						sendLiftPreview(sl, sp, p.night());
					}
				}));
	}

	/** Видимость скрытых меток и скрытого выхода через EntityVisibilityMixin: видит только Оператор. */
	public static boolean canSee(Entity e, ServerPlayer p) {
		return isOperator(p) || p.isCreative();
	}

	public static boolean isOperator(ServerPlayer p) {
		return Room4Power.role(p) == Room4Power.OPERATOR;
	}

	public static boolean isNightOn(ServerPlayer p) {
		return Boolean.TRUE.equals(nightOn.get(p.getUUID())) && p.getMainHandItem().is(ModItems.CAMERA);
	}

	public static boolean exitFound(MinecraftServer server) {
		return state(server).exitFound;
	}

	public static void onRole(ServerPlayer p, int role) {
		if (role == Room4Power.OPERATOR) giveCamera(p);
		else removeCamera(p);
	}

	public static void giveCamera(ServerPlayer p) {
		if (p.getInventory().contains(new ItemStack(ModItems.CAMERA))) return;
		if (!p.getInventory().add(new ItemStack(ModItems.CAMERA))) p.drop(new ItemStack(ModItems.CAMERA), false);
	}

	private static void removeCamera(ServerPlayer p) {
		for (int i = 0; i < p.getInventory().getContainerSize(); i++) {
			if (p.getInventory().getItem(i).is(ModItems.CAMERA)) p.getInventory().setItem(i, ItemStack.EMPTY);
		}
	}

	// ======================================================================= зажатие ПКМ: метки, выход, розетки

	private static void holdMark(ServerLevel l, ServerPlayer p, Entity hit) {
		if (!isOperator(p) && !p.isCreative()) { Room4Power.timed(p, Room4Power.H_NOT_YOURS, 50); return; }
		if (!isNightOn(p) && !p.isCreative()) return;   // скрытые метки видны и активируются только в ночном режиме
		int idx = -1;
		for (var e : markEnt.entrySet()) if (e.getValue()[1] == hit) idx = e.getKey();
		if (idx < 0) return;
		OState st = state(l.getServer());
		if (st.litMarks.contains(idx)) return;
		touchHold(p, 1, idx, l.getServer().getTickCount());
	}

	private static void holdExit(ServerLevel l, ServerPlayer p) {
		if (!isOperator(p) && !p.isCreative()) { Room4Power.timed(p, Room4Power.H_NOT_YOURS, 50); return; }
		if (!isNightOn(p) && !p.isCreative()) return;   // скрытый лифт виден и проявляется только в ночном режиме
		if (state(l.getServer()).exitFound) return;
		touchHold(p, 2, 0, l.getServer().getTickCount());
	}

	private static void holdOutlet(ServerLevel l, ServerPlayer p, BlockPos pos) {
		compute(l);
		if (!isOperator(p) && !p.isCreative()) { Room4Power.timed(p, Room4Power.H_NOT_YOURS, 50); return; }
		int slot = -1;
		for (int k = 0; k < outlets.length; k++) if (pos.equals(outlets[k])) slot = k;
		if (slot < 0) return;
		if (!Room4Power.powered(l.getServer(), outletSector[slot])) { Room4Power.timed(p, H_OUTLET_DEAD, 60); return; }
		touchHold(p, 3, slot, l.getServer().getTickCount());
	}

	private static void touchHold(ServerPlayer p, int kind, int idx, long now) {
		Hold h = holds.computeIfAbsent(p.getUUID(), u -> new Hold());
		if (h.kind != kind || h.idx != idx) { h.kind = kind; h.idx = idx; h.progress = 0; }
		h.lastTick = now;
	}

	/** Активировать метку: пересоздаём без SECRET_OP, яркая золотистая стрелка видна всем. */
	private static void activateMark(ServerLevel l, int idx) {
		OState st = state(l.getServer());
		if (st.litMarks.contains(idx)) return;
		st.litMarks.add(idx);
		st.setDirty();
		Entity[] old = markEnt.remove(idx);
		if (old != null) for (Entity e : old) if (e != null) { live.remove(e); e.discard(); }
		spawnMark(l, idx, true);
		MarkSpot ms = markSpots.get(idx);
		Vec3 at = markPos(ms);
		l.playSound(null, at.x, at.y, at.z, SoundEvents.AMETHYST_BLOCK_CHIME, SoundSource.BLOCKS, 0.9f, 1.2f);
		l.sendParticles(new DustParticleOptions(0xFFE878, 1.3f), at.x, at.y, at.z, 20, 0.25, 0.25, 0.25, 0.0);
	}

	/** Активировать скрытый выход: убираем глухую стену, проявляем лифт и панель кода, включаем ROOM4_EXIT, шлём «ВЫХОД НАЙДЕН». */
	public static void revealExit(ServerLevel l) {
		OState st = state(l.getServer());
		if (st.exitFound) return;
		st.exitFound = true;
		st.setDirty();
		if (exitEnt != null) {
			for (Entity e : exitEnt) if (e != null) { live.remove(e); e.discard(); }
			exitEnt = null;
		}
		applyExitWall(l, true);
		Vec3 at = new Vec3(Room4.LIFT.x, Room4.FLOOR + 2.2, Room4.LIFT.z + 2.5);
		l.sendParticles(ParticleTypes.CLOUD, at.x, at.y, at.z, 35, 1.4, 1.0, 0.3, 0.04);
		l.playSound(null, at.x, at.y, at.z, SoundEvents.BEACON_ACTIVATE, SoundSource.BLOCKS, 1.2f, 0.8f);
		for (ServerPlayer o : l.players()) if (Room4Power.in(o)) {
			Room4Power.timed(o, H_EXIT_FOUND, 120);
			o.connection.send(new ClientboundSoundPacket(BuiltInRegistries.SOUND_EVENT.wrapAsHolder(ModSounds.ROOM4_EXIT),
					SoundSource.MASTER, o.getX(), o.getEyeY(), o.getZ(), 0.75f, 1f, l.getRandom().nextLong()));
		}
	}

	// ======================================================================= спавн сущностей меток и скрытого выхода

	private static Vec3 markPos(MarkSpot ms) {
		return Vec3.atCenterOf(ms.wall).add(ms.facing.getStepX() * 0.54, 0.0, ms.facing.getStepZ() * 0.54);
	}

	private static float yawFor(Direction facing) {
		// плоский item/generated смотрит лицом на -Z; чтобы смотрел вдоль facing:
		return switch (facing) {
			case NORTH -> 0f;
			case SOUTH -> (float) Math.PI;
			case EAST -> (float) (-Math.PI / 2);
			case WEST -> (float) (Math.PI / 2);
			default -> 0f;
		};
	}

	private static void spawnMark(ServerLevel l, int idx, boolean lit) {
		MarkSpot ms = markSpots.get(idx);
		Vec3 at = markPos(ms);
		Display.ItemDisplay d = EntityType.ITEM_DISPLAY.create(l, EntitySpawnReason.TRIGGERED);
		ItemStack st = new ItemStack(Items.PAPER);
		st.set(DataComponents.ITEM_MODEL, VadimNaTrone.id(lit ? "room4_mark_lit" : "room4_mark_hidden"));
		d.setItemStack(st);
		d.setItemTransform(ItemDisplayContext.NONE);
		d.setBrightnessOverride(new Brightness(15, 15));
		d.setPos(at.x, at.y, at.z);
		float sx = ms.pointsRight ? 0.9f : -0.9f;
		d.setTransformation(new Transformation(null, new Quaternionf().rotateY(yawFor(ms.facing)), new Vector3f(sx, 0.9f, 0.9f), null));
		d.setViewRange(1.5f);
		d.addTag(Room4Power.TAG);
		d.addTag(MARK_TAG);
		if (!lit) d.addTag(SECRET_OP);

		Interaction inter = null;
		if (!lit) {
			inter = EntityType.INTERACTION.create(l, EntitySpawnReason.TRIGGERED);
			inter.setPos(at.x, at.y - 0.45, at.z);
			inter.setWidth(0.95f);
			inter.setHeight(0.95f);
			inter.setResponse(true);
			inter.addTag(Room4Power.TAG);
			inter.addTag(MARK_TAG);
			inter.addTag(SECRET_OP);
			live.add(inter);
		}
		live.add(d);
		l.addFreshEntity(d);
		if (inter != null) l.addFreshEntity(inter);
		markEnt.put(idx, new Entity[]{d, inter});
	}

	private static void spawnExitMark(ServerLevel l) {
		int cx = (int) Math.floor(Room4.LIFT.x), cz = (int) Math.floor(Room4.LIFT.z);
		Vec3 at = new Vec3(cx + 0.0, Room4.FLOOR + 2.4, cz + 2.55);
		Display.ItemDisplay d = EntityType.ITEM_DISPLAY.create(l, EntitySpawnReason.TRIGGERED);
		ItemStack st = new ItemStack(Items.PAPER);
		st.set(DataComponents.ITEM_MODEL, VadimNaTrone.id("room4_exit_mark"));
		d.setItemStack(st);
		d.setItemTransform(ItemDisplayContext.NONE);
		d.setBrightnessOverride(new Brightness(15, 15));
		d.setPos(at.x, at.y, at.z);
		d.setTransformation(new Transformation(null, new Quaternionf().rotateY((float) Math.PI), new Vector3f(1.5f, 1.5f, 1.5f), null));
		d.setViewRange(2.0f);
		d.addTag(Room4Power.TAG);
		d.addTag(EXIT_TAG);
		d.addTag(SECRET_OP);

		Interaction inter = EntityType.INTERACTION.create(l, EntitySpawnReason.TRIGGERED);
		inter.setPos(at.x, Room4.FLOOR + 1.1, at.z);
		inter.setWidth(2.4f);
		inter.setHeight(2.6f);
		inter.setResponse(true);
		inter.addTag(Room4Power.TAG);
		inter.addTag(EXIT_TAG);
		inter.addTag(SECRET_OP);
		live.add(d);
		live.add(inter);
		l.addFreshEntity(d);
		l.addFreshEntity(inter);
		exitEnt = new Entity[]{d, inter};
	}

	private static void clearScouts() {
		for (Display.ItemDisplay d : scoutEnt.values()) if (d != null) { live.remove(d); d.discard(); }
		scoutEnt.clear();
	}

	private static void spawnScout(ServerLevel l, int zoneIdx) {
		Vec3 at = Room4.darkSpot(l, zoneIdx + 1);
		Display.ItemDisplay d = EntityType.ITEM_DISPLAY.create(l, EntitySpawnReason.TRIGGERED);
		ItemStack st = new ItemStack(Items.PAPER);
		st.set(DataComponents.ITEM_MODEL, VadimNaTrone.id("room4_smiler"));
		d.setItemStack(st);
		d.setItemTransform(ItemDisplayContext.NONE);
		d.setBillboardConstraints(Display.BillboardConstraints.CENTER);
		d.setBrightnessOverride(new Brightness(15, 15));
		d.setPos(at.x, at.y + 1.0, at.z);
		d.setTransformation(new Transformation(new Vector3f(0, 0.8f, 0), null, new Vector3f(2.4f), null));
		d.setViewRange(2.5f);
		d.addTag(Room4Power.TAG);
		d.addTag(SCOUT_TAG);
		d.addTag(SECRET_OP);
		live.add(d);
		l.addFreshEntity(d);
		scoutEnt.put(zoneIdx, d);
	}

	private static void clearEntities() {
		for (Entity[] es : markEnt.values()) for (Entity e : es) if (e != null) { live.remove(e); e.discard(); }
		markEnt.clear();
		clearScouts();
		if (exitEnt != null) { for (Entity e : exitEnt) if (e != null) { live.remove(e); e.discard(); } exitEnt = null; }
	}

	// ======================================================================= тик

	private static void tick(MinecraftServer server) {
		ServerLevel l = Places.rooms(server);
		if (l == null) return;
		List<ServerPlayer> here = new ArrayList<>();
		for (ServerPlayer p : l.players()) if (Room4Power.in(p)) here.add(p);
		if (here.isEmpty()) return;
		compute(l);
		OState st = state(server);
		long now = server.getTickCount();

		// 1. Синхронизация розеток с питанием секторов
		if (now % 20 == 0) {
			for (int k = 0; k < outlets.length; k++) if (outlets[k] != null) {
				boolean pw = Room4Power.powered(server, outletSector[k]);
				BlockState b = l.getBlockState(outlets[k]);
				if (b.is(Room4Blocks.OUTLET) && b.getValue(Room4Blocks.FuseBox.POWERED) != pw)
					l.setBlock(outlets[k], b.setValue(Room4Blocks.FuseBox.POWERED, pw), Block.UPDATE_CLIENTS);
			}
			// подгружаем метки и скрытый выход, когда кто-то рядом
			for (int i = 0; i < markSpots.size(); i++) {
				Entity[] es = markEnt.get(i);
				if (es != null && es[0] != null && !es[0].isRemoved()) continue;
				Vec3 at = markPos(markSpots.get(i));
				boolean near = false;
				for (ServerPlayer p : here) if (p.distanceToSqr(at) < 48 * 48) { near = true; break; }
				if (near) spawnMark(l, i, st.litMarks.contains(i));
			}
			if (!st.exitFound && (exitEnt == null || exitEnt[0] == null || exitEnt[0].isRemoved())) {
				boolean near = false;
				for (ServerPlayer p : here) if (p.distanceToSqr(Room4.LIFT) < 48 * 48) { near = true; break; }
				if (near) spawnExitMark(l);
			}
		}

		// 2. Батарея камеры оператора + заранее видимые улыбаки в тёмных зонах (только при включённом ночном режиме)
		boolean anyOpNight = false;
		for (ServerPlayer p : here) {
			if (!isOperator(p)) continue;
			boolean night = Boolean.TRUE.equals(nightOn.get(p.getUUID())) && p.getMainHandItem().is(ModItems.CAMERA);
			if (night) anyOpNight = true;
			if (night && st.battery > 0 && !p.isCreative()) {
				st.battery--;
				if (now % 40 == 0) st.setDirty();
				if (st.battery == 0) {
					st.setDirty();
					nightOn.put(p.getUUID(), false);
					if (!st.exitFound) sendLiftPreview(l, p, false);
					Room4Power.timed(p, H_CAM_DEAD, 90);
				}
			}
			// Поддерживаем клиентский «рентген» лифта для Оператора в ночном режиме при подходе к центру
			if (night && !st.exitFound && now % 20 == 0 && p.distanceToSqr(Room4.LIFT) < 55 * 55) {
				sendLiftPreview(l, p, true);
			}
			int pct = Math.round(st.battery * 100f / MAX_BATTERY);
			Integer prev = lastBatterySent.get(p.getUUID());
			if (prev == null || prev != pct || now % 40 == 0) {
				lastBatterySent.put(p.getUUID(), pct);
				if (ServerPlayNetworking.canSend(p, HubPayloads.Room4Battery.TYPE))
					ServerPlayNetworking.send(p, new HubPayloads.Room4Battery(pct));
			}
		}
		if (anyOpNight) {
			for (int z = 0; z < Room4.DARK_ZONES.length; z++) {
				Display.ItemDisplay d = scoutEnt.get(z);
				if (d == null || d.isRemoved()) {
					spawnScout(l, z);
				} else if (now % 4 == 0) {
					Vec3 at = Room4.darkSpot(l, z + 1);
					double bob = Math.sin((now + z * 17) * 0.08) * 0.12;
					d.setPosRotInterpolationDuration(4);
					d.teleportTo(at.x, at.y + 1.0 + bob, at.z);
				}
			}
		} else if (!scoutEnt.isEmpty()) {
			clearScouts();
		}

		// 3. Обработка зажатого ПКМ (активация меток, активация выхода, зарядка от розетки)
		for (ServerPlayer p : here) {
			Hold h = holds.get(p.getUUID());
			if (h == null) continue;
			if (now - h.lastTick > 6) {
				holds.remove(p.getUUID());
				continue;
			}
			h.progress++;
			if (h.kind == 1) { // метка
				if (h.idx < 0 || h.idx >= markSpots.size() || st.litMarks.contains(h.idx)) { holds.remove(p.getUUID()); continue; }
				float frac = Math.min(1f, h.progress / (float) MARK_HOLD_TICKS);
				sendProgress(p, H_ACTIVATE_MARK, frac);
				if (h.progress % 8 == 0) l.playSound(null, p.blockPosition(), SoundEvents.NOTE_BLOCK_HAT.value(), SoundSource.PLAYERS, 0.4f, 0.9f + frac * 0.6f);
				if (h.progress >= MARK_HOLD_TICKS) {
					activateMark(l, h.idx);
					holds.remove(p.getUUID());
					sendProgress(p, 0, 0f);
				}
			} else if (h.kind == 2) { // скрытый выход
				if (st.exitFound) { holds.remove(p.getUUID()); continue; }
				float frac = Math.min(1f, h.progress / (float) EXIT_HOLD_TICKS);
				sendProgress(p, H_ACTIVATE_EXIT, frac);
				if (h.progress % 10 == 0) l.playSound(null, p.blockPosition(), SoundEvents.BEACON_AMBIENT, SoundSource.PLAYERS, 0.45f, 0.7f + frac * 0.8f);
				if (h.progress >= EXIT_HOLD_TICKS) {
					revealExit(l);
					holds.remove(p.getUUID());
				}
			} else if (h.kind == 3) { // зарядка от розетки
				if (h.idx < 0 || h.idx >= outlets.length || !Room4Power.powered(server, outletSector[h.idx])) { holds.remove(p.getUUID()); continue; }
				st.battery = Math.min(MAX_BATTERY, st.battery + MAX_BATTERY / CHARGE_TICKS);
				float frac = st.battery / (float) MAX_BATTERY;
				sendProgress(p, H_CHARGING, frac);
				if (h.progress % 10 == 0) l.playSound(null, outlets[h.idx], SoundEvents.EXPERIENCE_ORB_PICKUP, SoundSource.BLOCKS, 0.35f, 0.8f + frac * 0.6f);
				if (st.battery >= MAX_BATTERY) {
					st.setDirty();
					holds.remove(p.getUUID());
					sendProgress(p, 0, 0f);
				}
			}
		}
	}

	private static void sendProgress(ServerPlayer p, int code, float progress) {
		if (ServerPlayNetworking.canSend(p, HubPayloads.ZavodHint.TYPE))
			ServerPlayNetworking.send(p, new HubPayloads.ZavodHint(code, progress));
	}

	static int nearHint(ServerLevel l, ServerPlayer p) {
		if (!isOperator(p)) return 0;
		Hold h = holds.get(p.getUUID());
		if (h != null && l.getServer().getTickCount() - h.lastTick <= 6) return -1;   // идёт полоска-плёнка, не перебиваем
		compute(l);
		OState st = state(l.getServer());
		boolean nv = isNightOn(p) || p.isCreative();
		if (nv && !st.exitFound && p.distanceToSqr(new Vec3(Room4.LIFT.x, Room4.FLOOR + 2, Room4.LIFT.z + 2.5)) < 4.0 * 4.0) return H_EXIT_HINT;
		if (nv) {
			for (int i = 0; i < markSpots.size(); i++) {
				if (!st.litMarks.contains(i) && p.distanceToSqr(markPos(markSpots.get(i))) < 3.5 * 3.5) return H_MARK;
			}
		}
		for (int k = 0; k < outlets.length; k++) {
			if (outlets[k] != null && p.distanceToSqr(Vec3.atCenterOf(outlets[k])) < 3.2 * 3.2) return H_OUTLET;
		}
		return 0;
	}

	// ======================================================================= отладка и сброс

	public static BlockPos outlet(ServerLevel l, int s) {
		compute(l);
		int k = Math.floorMod(s, 3) * 2;
		return outlets[k] == null ? null : outlets[k].relative(outletFacing[k], 2);
	}

	public static Vec3 nextMark(ServerLevel l) {
		compute(l);
		OState st = state(l.getServer());
		for (int i = 0; i < markSpots.size(); i++) if (!st.litMarks.contains(i)) {
			MarkSpot ms = markSpots.get(i);
			BlockPos bp = ms.wall.relative(ms.facing, 2);
			return new Vec3(bp.getX() + 0.5, Room4.FLOOR + 1, bp.getZ() + 0.5);
		}
		return null;
	}

	public static void fullBattery(MinecraftServer server) {
		OState st = state(server);
		st.battery = MAX_BATTERY;
		st.setDirty();
	}

	/** Отладка (/vadim room4 panic): активирует все скрытые стрелки, проявляет выход-лифт и заряжает камеру. */
	public static void activateAllMarksAndExit(ServerLevel l) {
		compute(l);
		OState st = state(l.getServer());
		for (int i = 0; i < markSpots.size(); i++) {
			if (!st.litMarks.contains(i)) {
				st.litMarks.add(i);
				Entity[] old = markEnt.remove(i);
				if (old != null) for (Entity e : old) if (e != null) { live.remove(e); e.discard(); }
				spawnMark(l, i, true);
			}
		}
		st.battery = MAX_BATTERY;
		st.setDirty();
		revealExit(l);
	}

	public static String debug(MinecraftServer server) {
		OState st = state(server);
		return "оператор: выход найден=" + st.exitFound + ", меток активировано=" + st.litMarks.size() + "/" + (markSpots == null ? 0 : markSpots.size())
				+ ", батарея=" + Math.round(st.battery * 100f / MAX_BATTERY) + "%";
	}

	public static void resetAll(ServerLevel l) {
		OState st = state(l.getServer());
		st.exitFound = false;
		st.litMarks.clear();
		st.battery = MAX_BATTERY;
		st.setDirty();
		holds.clear();
		nightOn.clear();
		lastBatterySent.clear();
		place(l);
	}

	// ======================================================================= сохранение

	static OState state(MinecraftServer server) {
		return server.overworld().getDataStorage().computeIfAbsent(OState.TYPE);
	}

	static final class OState extends SavedData {
		static final Codec<OState> CODEC = RecordCodecBuilder.create(i -> i.group(
				Codec.BOOL.fieldOf("exitFound").forGetter(s -> s.exitFound),
				Codec.INT.listOf().fieldOf("litMarks").forGetter(s -> new ArrayList<>(s.litMarks)),
				Codec.INT.fieldOf("battery").forGetter(s -> s.battery)
		).apply(i, (ef, lm, bat) -> {
			OState s = new OState();
			s.exitFound = ef;
			s.litMarks.addAll(lm);
			s.battery = bat;
			return s;
		}));
		static final SavedDataType<OState> TYPE = new SavedDataType<>("vadim_room4_operator", OState::new, CODEC, null);
		boolean exitFound = false;
		final Set<Integer> litMarks = new HashSet<>();
		int battery = MAX_BATTERY;
	}
}
