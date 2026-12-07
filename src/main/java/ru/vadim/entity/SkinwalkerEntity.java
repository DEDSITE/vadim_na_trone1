package ru.vadim.entity;

import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.protocol.game.ClientboundSoundPacket;
import net.minecraft.network.protocol.game.ClientboundStopSoundPacket;
import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.network.syncher.EntityDataSerializers;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.Difficulty;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.PathfinderMob;
import net.minecraft.world.entity.ai.attributes.AttributeSupplier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.ai.goal.FloatGoal;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import ru.vadim.net.HubPayloads;
import ru.vadim.sound.ModSounds;
import ru.vadim.world.Room4;
import ru.vadim.world.Room4Final;
import ru.vadim.world.Room4Power;

import java.util.List;
import java.util.UUID;

/**
 * Разлучник / Скинволкер (Комната 4 «Бэкрумс», подэтап 7д).
 * Фаза 0 (DISGUISE): бродит по лабиринту со скином случайного игрока; при подходе игрока (<= 13.5 бл. или взгляд) резко разворачивается с ором.
 * Фаза 1 (TRANSFORM): быстрая трансформация 0.7 с — хруст шеи, вырастают 4 чёрные паучьи ноги.
 * Фаза 2 (CHASE): быстрая умная погоня (BFS по проёмам + прямой бег без торможений + анти-застревание),
 *   переключается на ближайшего видимого игрока и бьёт любого, кто окажется вплотную.
 *   При исчезновении сразу глушит длинный звук погони у всех игроков!
 */
public class SkinwalkerEntity extends PathfinderMob {
	public static final int P_DISGUISE = 0, P_TRANSFORM = 1, P_CHASE = 2;
	public static final int TRANSFORM_TICKS = 14; // ~0.7 с

	private static final EntityDataAccessor<Integer> PHASE = SynchedEntityData.defineId(SkinwalkerEntity.class, EntityDataSerializers.INT);
	private static final EntityDataAccessor<Integer> TRANSFORM = SynchedEntityData.defineId(SkinwalkerEntity.class, EntityDataSerializers.INT);
	private static final EntityDataAccessor<String> MIMIC_UUID = SynchedEntityData.defineId(SkinwalkerEntity.class, EntityDataSerializers.STRING);

	private UUID huntTarget;
	private Vec3 lastKnownPos;
	private Vec3 lastNavGoal;
	private Vec3 roamGoal;
	private Vec3 stuckCheckPos;
	private int stuckTicks;
	private int spotTicks;
	private int lostSightTicks;
	private int stepTicks;
	private int chaseSoundTicks;
	private boolean forcedSplit;
	private boolean debugSpawned;
	private boolean panicHunt;
	private int panicHitCd;
	private UUID ignoreTargetId;
	private int ignoreTargetTicks;
	private int roamSprintTicks;
	private int roamPauseTicks;
	private int roamSprintCd;
	private float roamLookYaw;

	public SkinwalkerEntity(EntityType<? extends PathfinderMob> type, Level level) {
		super(type, level);
		setPersistenceRequired();
		setInvulnerable(true);
	}

	public static AttributeSupplier.Builder attributes() {
		return Mob.createMobAttributes()
				.add(Attributes.MAX_HEALTH, 200.0)
				.add(Attributes.MOVEMENT_SPEED, 0.34)
				.add(Attributes.ATTACK_DAMAGE, 10.0)
				.add(Attributes.FOLLOW_RANGE, 48.0);
	}

	public void setDebugSpawned(boolean v) { this.debugSpawned = v; }
	public boolean isPanicHunt() { return panicHunt; }

	/** Аварийная охота при активации лифта: с того же места, где стоит, переходит в агрессию и несётся за ближайшим игроком! */
	public void triggerPanicHunt(ServerPlayer target) {
		this.panicHunt = true;
		this.forcedSplit = true;
		this.panicHitCd = 0;
		this.lostSightTicks = 0;
		if (target != null) {
			if (phase() == P_DISGUISE) {
				triggerChase(target, true);
			} else {
				this.huntTarget = target.getUUID();
				this.lastKnownPos = target.position();
			}
		}
	}

	@Override
	protected void defineSynchedData(SynchedEntityData.Builder b) {
		super.defineSynchedData(b);
		b.define(PHASE, P_DISGUISE);
		b.define(TRANSFORM, 0);
		b.define(MIMIC_UUID, "");
	}

	public int phase() { return entityData.get(PHASE); }
	public void setPhase(int p) { entityData.set(PHASE, p); }
	public int transformTick() { return entityData.get(TRANSFORM); }
	public float morphProgress() {
		int p = phase();
		if (p == P_CHASE) return 1f;
		if (p == P_DISGUISE) return 0f;
		return Math.min(1f, transformTick() / (float) TRANSFORM_TICKS);
	}

	public UUID mimicUuid() {
		String s = entityData.get(MIMIC_UUID);
		if (s == null || s.isEmpty()) return null;
		try { return UUID.fromString(s); } catch (IllegalArgumentException e) { return null; }
	}

	public void setMimicUuid(UUID id) {
		entityData.set(MIMIC_UUID, id == null ? "" : id.toString());
	}

	/** Резкий разворот к цели, ор и быстрая трансформация в паучью форму. */
	public void triggerChase(ServerPlayer target, boolean fromSplit) {
		this.huntTarget = target.getUUID();
		this.lastKnownPos = target.position();
		this.forcedSplit = fromSplit;
		this.lostSightTicks = 0;
		this.spotTicks = 0;
		if (phase() == P_DISGUISE) {
			double dx = target.getX() - getX(), dz = target.getZ() - getZ();
			float yaw = (float) (Math.toDegrees(Math.atan2(dz, dx)) - 90.0);
			setYRot(yaw);
			setYHeadRot(yaw);
			yBodyRot = yaw;
			setPhase(P_TRANSFORM);
			entityData.set(TRANSFORM, 0);
			setSprinting(false);
			getNavigation().stop();
			playSound(ModSounds.ROOM4_SW_NOTICE, 2.2f, 1.0f);
		}
	}

	@Override
	protected void registerGoals() {
		goalSelector.addGoal(0, new FloatGoal(this));
	}

	@Override
	protected void customServerAiStep(ServerLevel l) {
		super.customServerAiStep(l);

		if (panicHunt && !Room4Final.isEscapePanic(l.getServer())) {
			vanish(l);
			return;
		}
		// В неактивной фазе (P_DISGUISE) Разлучник может стартовать из центра и спокойно выйти в лабиринт;
		// в обычной (не паник) погоне безопасная зона выхода остаётся закрытой для него.
		boolean outOfZone = !Room4.inRoom4(getX(), getZ())
				|| (!panicHunt && phase() >= P_TRANSFORM && Room4Final.inSafeExit(getX(), getZ()));
		if (!debugSpawned && outOfZone) {
			vanish(l);
			return;
		}

		if (mimicUuid() == null) {
			List<ServerPlayer> pl = l.getServer().getPlayerList().getPlayers();
			if (!pl.isEmpty()) setMimicUuid(pl.get(random.nextInt(pl.size())).getUUID());
		}

		int ph = phase();
		if (ph == P_DISGUISE) {
			tickDisguise(l);
		} else if (ph == P_TRANSFORM) {
			tickTransform(l);
		} else if (ph == P_CHASE) {
			tickChase(l);
		}
	}

	/** Фаза 0: бродит как настоящий игрок (шаг Стива 4.3 бл/с + иногда спринт 5.6 бл/с, осмотр комнат, без обтирания стен). */
	private void tickDisguise(ServerLevel l) {
		ServerPlayer seen = findNearestVisiblePrey(l, 28.0);
		if (seen != null) {
			double dist = Math.sqrt(distanceToSqr(seen));
			if (dist <= 13.5) {
				triggerChase(seen, false);
				return;
			}
			setSprinting(false);
			getNavigation().stop();
			getLookControl().setLookAt(seen, 35f, 35f);
			if (dist <= 22.0) {
				if (++spotTicks >= 18) {
					triggerChase(seen, false);
					return;
				}
			} else {
				spotTicks = Math.max(0, spotTicks - 1);
			}
			return;
		}
		spotTicks = Math.max(0, spotTicks - 2);

		// Короткая пауза-осмотр комнаты (как игрок, который заглянул за угол)
		if (roamPauseTicks > 0) {
			roamPauseTicks--;
			setSprinting(false);
			getNavigation().stop();
			double rad = Math.toRadians(roamLookYaw);
			getLookControl().setLookAt(getX() + Math.cos(rad) * 8.0, getEyeY(), getZ() + Math.sin(rad) * 8.0, 20f, 20f);
			return;
		}

		// Выбираем новую дальнюю комнату по прибытии
		if (roamGoal == null || distanceToSqr(roamGoal) < 2.6 * 2.6 || tickCount % 220 == 0) {
			if (roamGoal != null && random.nextFloat() < 0.35f) {
				roamPauseTicks = 14 + random.nextInt(18);
				roamLookYaw = random.nextFloat() * 360f;
			}
			roamGoal = pickRoamCell();
			lastNavGoal = null;
			stuckTicks = 0;
		}

		// Точная физика мобов Minecraft 1.21: скорость V = 43.17 * f^2, где f = MOVEMENT_SPEED (0.34) * mod (* 1.3 при спринте)!
		// Шаг Стива 4.32 бл/с -> mod = 0.930 (f = 0.316); спринт Стива 5.60 бл/с (с setSprinting ×1.3) -> mod = 0.815 (f = 0.360).
		if (roamSprintTicks > 0) {
			roamSprintTicks--;
		} else if (roamSprintCd > 0) {
			roamSprintCd--;
		} else if (random.nextInt(45) == 0) {
			roamSprintTicks = 45 + random.nextInt(55); // 2.25–5 с бега
			roamSprintCd = 90 + random.nextInt(110);   // 4.5–10 с паузы до следующего рывка
		}
		boolean sprinting = roamSprintTicks > 0;
		setSprinting(sprinting);
		double roamSpeed = sprinting ? 0.815 : 0.930;

		if (roamGoal != null) {
			// Если Разлучник ещё выходит из центрального зала (место спавна) — разрешаем BFS вывести его оттуда!
			boolean avoidExit = !debugSpawned && !Room4Final.inSafeExit(getX(), getZ());
			Vec3 wp = Room4.nextStepTowards(l, position(), roamGoal, avoidExit);
			boolean cleanDirect = clearFootPath(l, wp);
			if (cleanDirect) {
				getLookControl().setLookAt(wp.x, getEyeY(), wp.z, 35f, 35f);
			}
			moveSmoothlyTo(wp, roamSpeed, cleanDirect);

			// Анти-застревание в маскировке: не трётся об стены, а ровно уходит от стены
			if (tickCount % 10 == 0) {
				if (stuckCheckPos != null && position().distanceToSqr(stuckCheckPos) < 0.35 * 0.35) {
					stuckTicks++;
					lastNavGoal = null;
					int ci = Math.max(0, Math.min(Room4.N - 1, (int) Math.floor((getX() - Room4.X0) / Room4.CELL)));
					int cj = Math.max(0, Math.min(Room4.N - 1, (int) Math.floor((getZ() - Room4.Z0) / Room4.CELL)));
					Vec3 cellCenter = new Vec3(Room4.X0 + ci * Room4.CELL + 5.5, Room4.FLOOR + 1, Room4.Z0 + cj * Room4.CELL + 5.5);
					getMoveControl().setWantedPosition(cellCenter.x, cellCenter.y, cellCenter.z, 0.98);
					if (stuckTicks >= 2) {
						roamGoal = pickRoamCell();
						stuckTicks = 0;
					}
				} else {
					stuckTicks = 0;
				}
				stuckCheckPos = position();
			}
		}
	}

	private Vec3 pickRoamCell() {
		for (int t = 0; t < 16; t++) {
			int ci = 1 + random.nextInt(Room4.N - 2), cj = 1 + random.nextInt(Room4.N - 2);
			// Случайная точка внутри комнаты с отступом 2.5 бл. от стен — ходит естественно, не как робот по линейке и не обтирает стены
			double ox = 2.8 + random.nextDouble() * 4.4;
			double oz = 2.8 + random.nextDouble() * 4.4;
			double x = Room4.X0 + ci * Room4.CELL + ox, z = Room4.Z0 + cj * Room4.CELL + oz;
			if (Room4Final.inSafeExit(x, z)) continue;
			return new Vec3(x, Room4.FLOOR + 1, z);
		}
		return position();
	}

	/** Фаза 1: резкий хруст и быстрое вырастание 4 паучьих ног (0.7 с). */
	private void tickTransform(ServerLevel l) {
		getNavigation().stop();
		ServerPlayer target = huntTarget == null ? null : l.getServer().getPlayerList().getPlayer(huntTarget);
		if (target != null && isValidPrey(target)) {
			getLookControl().setLookAt(target, 90f, 90f);
			lastKnownPos = target.position();
		}
		int t = transformTick() + 1;
		entityData.set(TRANSFORM, t);
		if (t == 5 || t == 11) {
			l.sendParticles(ParticleTypes.SMOKE, getX(), getY() + 1.2, getZ(), 10, 0.35, 0.45, 0.35, 0.02);
		}
		if (t >= TRANSFORM_TICKS) {
			setPhase(P_CHASE);
			chaseSoundTicks = 0;
			lostSightTicks = 0;
			lastNavGoal = null;
			stuckCheckPos = position();
			stuckTicks = 0;
			playChaseSound(l);
		}
	}

	/** Фаза 2: быстрая умная погоня; переагривается на ближайшего игрока и бьёт любого вплотную! */
	private void tickChase(ServerLevel l) {
		if (ignoreTargetTicks > 0) {
			if (--ignoreTargetTicks == 0) ignoreTargetId = null;
		}
		if (panicHitCd > 0) {
			panicHitCd--;
			getNavigation().stop();
			ServerPlayer near = findNearestAnyPrey(l, true);
			if (near != null) getLookControl().setLookAt(near, 90f, 90f);
			return;
		}

		ServerPlayer target = huntTarget == null ? null : l.getServer().getPlayerList().getPlayer(huntTarget);
		if (target != null && !isValidPrey(target)) target = null;

		// 1. Всегда проверяем видимых игроков (и в панике — ближайшего по всей карте; при смене цели после удара не липнет к только что ударенному!)
		if (panicHunt) {
			ServerPlayer nearestVis = findNearestVisiblePrey(l, 20.0, false);
			ServerPlayer nearestAny = findNearestAnyPrey(l, false);
			if (nearestVis != null) {
				target = nearestVis;
			} else if (nearestAny != null) {
				target = nearestAny;
			} else {
				// Если остался только тот самый ударенный игрок (один не у лифта) — возвращаемся к нему после кулдауна
				target = findNearestAnyPrey(l, true);
			}
		} else {
			ServerPlayer closestVisible = findNearestVisiblePrey(l, 32.0, true);
			if (closestVisible != null) {
				if (target == null) {
					target = closestVisible;
				} else if (!closestVisible.getUUID().equals(target.getUUID())) {
					double curD2 = distanceToSqr(target);
					double newD2 = distanceToSqr(closestVisible);
					boolean seesCur = hasLineOfSight(target);
					if (!seesCur || newD2 < 7.0 * 7.0 || newD2 + 4.0 < curD2) {
						target = closestVisible;
					}
				}
			}
		}
		huntTarget = target == null ? null : target.getUUID();
		if (target == null) {
			giveUp(l);
			return;
		}

		// 2. Если ЛЮБОЙ живой игрок (кроме только что ударенного, от которого убегаем к другому) оказался вплотную (< 2.15 бл.) — бьём сразу!
		for (ServerPlayer p : l.players()) {
			if (ignoreTargetTicks > 0 && p.getUUID().equals(ignoreTargetId)) continue;
			if (isValidPrey(p) && distanceToSqr(p) < 2.15 * 2.15 && hasLineOfSight(p)) {
				hitAndVanish(l, p);
				return;
			}
		}

		boolean sees = hasLineOfSight(target);
		double dist2 = distanceToSqr(target);
		setSprinting(false);
		// Точная формула мобов: V = 43.17 * (0.34 * 1.078)^2 = ровно 5.80 бл/с!
		// Быстрее обычного спринта (5.61), но спринт-прыжок игрока (7.13) уверенно отрывается!
		double chaseSpeed = 1.078;
		boolean avoidExit = !debugSpawned && !panicHunt;

		Vec3 dest;
		boolean directRun = false;
		if (sees && dist2 < 36.0 * 36.0) {
			lostSightTicks = 0;
			lastKnownPos = target.position();
			getLookControl().setLookAt(target, 60f, 60f);
			// Прямой рывок без задержек навигации, только если путь чист на уровне НОГ (не цепляет угол/колонну!)
			if (dist2 < 12.0 * 12.0 && clearFootPath(l, target.position())) {
				dest = target.position();
				directRun = true;
			} else {
				dest = Room4.nextStepTowards(l, position(), target.position(), avoidExit);
			}
		} else if (panicHunt) {
			// В аварийной охоте лифта НИКОГДА не теряет след и не исчезает — несётся по всей карте через BFS!
			lostSightTicks = 0;
			lastKnownPos = target.position();
			dest = Room4.nextStepTowards(l, position(), target.position(), false);
		} else {
			lostSightTicks++;
			if (lostSightTicks >= 110 || dist2 > 38.0 * 38.0) {
				giveUp(l);
				return;
			}
			dest = lastKnownPos != null ? Room4.nextStepTowards(l, position(), lastKnownPos, avoidExit) : target.position();
		}

		// Анти-застревание: если за 8 тиков почти не сдвинулся, принудительно пересчитываем маршрут через BFS
		if (tickCount % 8 == 0) {
			if (stuckCheckPos != null && position().distanceToSqr(stuckCheckPos) < 0.25 * 0.25) {
				stuckTicks++;
				lastNavGoal = null;
				directRun = false;
				dest = Room4.nextStepTowards(l, position(), target.position(), avoidExit);
				getNavigation().moveTo(dest.x, dest.y, dest.z, chaseSpeed);
				if (stuckTicks >= 3) {
					// Выталкиваем чуть ближе к проёму, чтобы точно не залип об косяк
					Vec3 push = dest.subtract(position()).normalize().scale(0.35);
					setDeltaMovement(push.x, getDeltaMovement().y, push.z);
					stuckTicks = 0;
				}
			} else {
				stuckTicks = 0;
			}
			stuckCheckPos = position();
		}

		moveSmoothlyTo(dest, chaseSpeed, directRun);

		// Звуки шагов паучьих ног при движении
		if (getDeltaMovement().horizontalDistanceSqr() > 0.002 && ++stepTicks >= 5) {
			stepTicks = 0;
			l.playSound(null, getX(), getY(), getZ(), ModSounds.ROOM4_SW_STEP, SoundSource.HOSTILE, 0.95f, 0.85f + random.nextFloat() * 0.25f);
		}
		if (++chaseSoundTicks >= 160) {
			chaseSoundTicks = 0;
			playChaseSound(l);
		}
	}

	/** Плавное движение без рывков: при чистой прямой бежит через MoveControl, иначе пересчитывает путь только когда нужно. */
	private void moveSmoothlyTo(Vec3 wp, double speed, boolean directRun) {
		if (directRun) {
			getNavigation().stop();
			getMoveControl().setWantedPosition(wp.x, wp.y, wp.z, speed);
			lastNavGoal = null;
			return;
		}
		if (lastNavGoal == null || lastNavGoal.distanceToSqr(wp) > 1.8 * 1.8 || getNavigation().isDone() || tickCount % 12 == 0) {
			lastNavGoal = wp;
			getNavigation().moveTo(wp.x, wp.y, wp.z, speed);
		}
	}

	/** Проверяет, что на уровне ног (y + 0.5) и груди (y + 1.4) по прямой к цели нет стен/колонн/косяков. */
	private boolean clearFootPath(ServerLevel l, Vec3 to) {
		Vec3 fromLow = new Vec3(getX(), getY() + 0.5, getZ());
		Vec3 toLow = new Vec3(to.x, to.y + 0.5, to.z);
		if (l.clip(new ClipContext(fromLow, toLow, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, this)).getType() != HitResult.Type.MISS) {
			return false;
		}
		// Проверяем с боковыми отступами ±0.45 (ширина хитбокса), чтобы не чиркать плечом по углу двери!
		Vec3 dir = toLow.subtract(fromLow);
		double len = dir.horizontalDistance();
		if (len < 0.1) return true;
		double px = (-dir.z / len) * 0.45, pz = (dir.x / len) * 0.45;
		boolean leftOk = l.clip(new ClipContext(fromLow.add(px, 0, pz), toLow.add(px, 0, pz), ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, this)).getType() == HitResult.Type.MISS;
		boolean rightOk = l.clip(new ClipContext(fromLow.add(-px, 0, -pz), toLow.add(-px, 0, -pz), ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, this)).getType() == HitResult.Type.MISS;
		return leftOk && rightOk;
	}

	private void playChaseSound(ServerLevel l) {
		l.playSound(null, getX(), getY() + 1.5, getZ(), ModSounds.ROOM4_SW_CHASE, SoundSource.HOSTILE, 1.0f, 1.0f);
	}

	/** Останавливаем ВСЕ длинные звуки Скинволкера (по всем каналам: source = null), чтобы звук обрубался мгновенно при исчезновении! */
	public static void stopChaseSounds(ServerLevel l) {
		var chaseId = BuiltInRegistries.SOUND_EVENT.getKey(ModSounds.ROOM4_SW_CHASE);
		var noticeId = BuiltInRegistries.SOUND_EVENT.getKey(ModSounds.ROOM4_SW_NOTICE);
		var splitId = BuiltInRegistries.SOUND_EVENT.getKey(ModSounds.ROOM4_SPLIT);
		var releaseId = BuiltInRegistries.SOUND_EVENT.getKey(ModSounds.ROOM4_SW_RELEASE);
		for (ServerPlayer p : l.players()) {
			p.connection.send(new ClientboundStopSoundPacket(chaseId, null));
			p.connection.send(new ClientboundStopSoundPacket(noticeId, null));
			p.connection.send(new ClientboundStopSoundPacket(splitId, null));
			p.connection.send(new ClientboundStopSoundPacket(releaseId, null));
		}
	}

	private void hitAndVanish(ServerLevel l, ServerPlayer target) {
		// Сразу глушим длинный рёв погони (40 с) перед коротким ударом-скримером (1.8 с), если второй Разлучник сейчас не гонится
		if (!Room4Final.hasOtherChasingSkinwalker(this)) stopChaseSounds(l);
		if (ServerPlayNetworking.canSend(target, HubPayloads.Room4Fx.TYPE)) {
			ServerPlayNetworking.send(target, new HubPayloads.Room4Fx(2));
		}
		target.connection.send(new ClientboundSoundPacket(BuiltInRegistries.SOUND_EVENT.wrapAsHolder(ModSounds.ROOM4_SW_JUMPSCARE),
				SoundSource.MASTER, target.getX(), target.getEyeY(), target.getZ(), 1.0f, 0.95f, l.getRandom().nextLong()));
		DamageSource src = l.getDifficulty() == Difficulty.PEACEFUL ? damageSources().generic() : damageSources().mobAttack(this);
		target.hurtServer(l, src, 10.0f);
		if (panicHunt) {
			// Если вне лифта есть ещё живой игрок — сразу переагривается на него и убегает (8 с игнорирует ударенного)!
			// Если остался только 1 игрок вне лифта — длинный кулдаун 5.5 с, чтобы был реальный шанс оторваться!
			ServerPlayer other = findNearestOtherPrey(l, target.getUUID());
			l.sendParticles(ParticleTypes.LARGE_SMOKE, getX(), getY() + 1.2, getZ(), 16, 0.45, 0.65, 0.45, 0.03);
			lastNavGoal = null;
			if (other != null) {
				this.huntTarget = other.getUUID();
				this.lastKnownPos = other.position();
				this.ignoreTargetId = target.getUUID();
				this.ignoreTargetTicks = 160; // 8 секунд не трогает ударенного, убегает за другим
				this.panicHitCd = 14;         // короткий 0.7 с рывок и сразу уносится к другому!
			} else {
				this.ignoreTargetId = null;
				this.ignoreTargetTicks = 0;
				this.panicHitCd = 110;        // 5.5 с кулдауна, если остался один игрок вне лифта
			}
			chaseSoundTicks = 115;
			getNavigation().stop();
			return;
		}
		vanish(l);
	}

	private void giveUp(ServerLevel l) {
		if (!Room4Final.hasOtherChasingSkinwalker(this)) stopChaseSounds(l);
		l.playSound(null, getX(), getY() + 1.5, getZ(), ModSounds.ROOM4_SW_RELEASE, SoundSource.HOSTILE, 1.0f, 1.0f);
		vanish(l);
	}

	public void vanish(ServerLevel l) {
		Room4Final.onSkinwalkerVanished(l.getServer(), this);
		if (!Room4Final.hasOtherChasingSkinwalker(this)) stopChaseSounds(l);
		l.sendParticles(ParticleTypes.LARGE_SMOKE, getX(), getY() + 1.2, getZ(), 24, 0.5, 0.8, 0.5, 0.03);
		discard();
	}

	private ServerPlayer findNearestVisiblePrey(ServerLevel l, double radius) {
		return findNearestVisiblePrey(l, radius, true);
	}

	private ServerPlayer findNearestVisiblePrey(ServerLevel l, double radius, boolean allowIgnored) {
		ServerPlayer best = null;
		double bestD = radius * radius;
		for (ServerPlayer p : l.players()) {
			if (!isValidPrey(p)) continue;
			if (!allowIgnored && ignoreTargetTicks > 0 && p.getUUID().equals(ignoreTargetId)) continue;
			double d = distanceToSqr(p);
			if (d < bestD && hasLineOfSight(p)) { bestD = d; best = p; }
		}
		return best;
	}

	private ServerPlayer findNearestAnyPrey(ServerLevel l, boolean allowIgnored) {
		ServerPlayer best = null;
		double bestD = Double.MAX_VALUE;
		for (ServerPlayer p : l.players()) {
			if (!isValidPrey(p)) continue;
			if (!allowIgnored && ignoreTargetTicks > 0 && p.getUUID().equals(ignoreTargetId)) continue;
			double d = distanceToSqr(p);
			if (d < bestD) { bestD = d; best = p; }
		}
		return best;
	}

	private ServerPlayer findNearestOtherPrey(ServerLevel l, UUID exclude) {
		ServerPlayer best = null;
		double bestD = Double.MAX_VALUE;
		for (ServerPlayer p : l.players()) {
			if (p.getUUID().equals(exclude) || !isValidPrey(p)) continue;
			double d = distanceToSqr(p);
			if (d < bestD) { bestD = d; best = p; }
		}
		return best;
	}

	private boolean isValidPrey(ServerPlayer p) {
		if (!p.isAlive() || p.isSpectator()) return false;
		if (debugSpawned) return true;
		if (panicHunt) {
			return !p.isCreative() && Room4Power.in(p) && !Room4Final.isDeadOrGhost(p.getUUID()) && !Room4Final.inLiftCabin(p.getX(), p.getZ());
		}
		return !p.isCreative() && Room4Power.in(p) && !Room4Final.inSafeExit(p.getX(), p.getZ());
	}

	@Override public boolean hurtServer(ServerLevel l, DamageSource src, float amt) { return false; }
	@Override public boolean isPushable() { return false; }
	@Override public boolean removeWhenFarAway(double d) { return false; }
	@Override public boolean shouldBeSaved() { return false; }
	@Override protected SoundEvent getAmbientSound() { return null; }
	@Override protected SoundEvent getHurtSound(DamageSource s) { return null; }
	@Override protected SoundEvent getDeathSound() { return null; }
}
