package ru.vadim.entity;

import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.protocol.game.ClientboundSoundPacket;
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
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.PathfinderMob;
import net.minecraft.world.entity.ai.attributes.AttributeSupplier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.ai.goal.FloatGoal;
import net.minecraft.world.entity.ai.goal.LookAtPlayerGoal;
import net.minecraft.world.entity.ai.goal.RandomLookAroundGoal;
import net.minecraft.world.entity.ai.goal.WaterAvoidingRandomStrollGoal;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import ru.vadim.net.HubPayloads;
import ru.vadim.sound.ModSounds;
import ru.vadim.world.Room4;
import ru.vadim.world.Room4Final;
import ru.vadim.world.Room4Power;

import java.util.List;
import java.util.UUID;

/**
 * Разлучник / Скинволкер (Комната 4 «Бэкрумс», подэтап 7д).
 * Фаза 0 (DISGUISE): ходит по лабиринту со скином случайного игрока на сервере.
 * Фаза 1 (TRANSFORM): замирает на 1.6 с, сворачивает голову, из спины вырастают 4 чёрные паучьи ноги.
 * Фаза 2 (CHASE): бежит за игроком на паучьих ногах (можно убежать, разорвав видимость на ~6 с или в зоне выхода).
 * Догнал → 1 удар на 10 урона (пол-ХП, 2 удара = смерть), скример, и исчезает.
 */
public class SkinwalkerEntity extends PathfinderMob {
	public static final int P_DISGUISE = 0, P_TRANSFORM = 1, P_CHASE = 2;
	public static final int TRANSFORM_TICKS = 34;

	private static final EntityDataAccessor<Integer> PHASE = SynchedEntityData.defineId(SkinwalkerEntity.class, EntityDataSerializers.INT);
	private static final EntityDataAccessor<Integer> TRANSFORM = SynchedEntityData.defineId(SkinwalkerEntity.class, EntityDataSerializers.INT);
	private static final EntityDataAccessor<String> MIMIC_UUID = SynchedEntityData.defineId(SkinwalkerEntity.class, EntityDataSerializers.STRING);

	private UUID huntTarget;
	private Vec3 lastKnownPos;
	private int spotTicks;
	private int lostSightTicks;
	private int stepTicks;
	private int chaseSoundTicks;
	private boolean forcedSplit;
	private boolean debugSpawned;

	public void setDebugSpawned(boolean v) { this.debugSpawned = v; }

	public SkinwalkerEntity(EntityType<? extends PathfinderMob> type, Level level) {
		super(type, level);
		setPersistenceRequired();
		setInvulnerable(true);
	}

	public static AttributeSupplier.Builder attributes() {
		return Mob.createMobAttributes()
				.add(Attributes.MAX_HEALTH, 200.0)
				.add(Attributes.MOVEMENT_SPEED, 0.285)
				.add(Attributes.ATTACK_DAMAGE, 10.0)
				.add(Attributes.FOLLOW_RANGE, 48.0);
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

	/** Вызвать принудительное превращение и охоту (триггер «двое рядом 10 с» или команда). */
	public void triggerChase(ServerPlayer target, boolean fromSplit) {
		this.huntTarget = target.getUUID();
		this.lastKnownPos = target.position();
		this.forcedSplit = fromSplit;
		this.lostSightTicks = 0;
		this.spotTicks = 0;
		if (phase() == P_DISGUISE) {
			setPhase(P_TRANSFORM);
			entityData.set(TRANSFORM, 0);
			getNavigation().stop();
			playSound(ModSounds.ROOM4_SW_NOTICE, 2.0f, 1.0f);
		}
	}

	@Override
	protected void registerGoals() {
		goalSelector.addGoal(0, new FloatGoal(this));
		goalSelector.addGoal(5, new WaterAvoidingRandomStrollGoal(this, 0.65) {
			@Override public boolean canUse() { return phase() == P_DISGUISE && super.canUse(); }
			@Override public boolean canContinueToUse() { return phase() == P_DISGUISE && super.canContinueToUse(); }
		});
		goalSelector.addGoal(7, new LookAtPlayerGoal(this, Player.class, 24f) {
			@Override public boolean canUse() { return phase() == P_DISGUISE && super.canUse(); }
		});
		goalSelector.addGoal(8, new RandomLookAroundGoal(this) {
			@Override public boolean canUse() { return phase() == P_DISGUISE && super.canUse(); }
		});
	}

	@Override
	protected void customServerAiStep(ServerLevel l) {
		super.customServerAiStep(l);

		// Не даём скинволкеру выходить за пределы лабиринта или залезать в безопасную зону выхода (кроме отладочного спавна)
		if (!debugSpawned && (!Room4.inRoom4(getX(), getZ()) || Room4Final.inSafeExit(getX(), getZ()))) {
			vanish(l);
			return;
		}

		// Выбираем скин случайного игрока на сервере, если ещё не задан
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

	/** Фаза 0: бродит по лабиринту; если случайно увидел игрока ≤ 30 бл. без стены — начинает охоту. */
	private void tickDisguise(ServerLevel l) {
		ServerPlayer seen = null;
		double best = 30.0 * 30.0;
		for (ServerPlayer p : l.players()) {
			if (!isValidPrey(p)) continue;
			double d2 = distanceToSqr(p);
			if (d2 < best && hasLineOfSight(p)) {
				best = d2;
				seen = p;
			}
		}
		if (seen != null) {
			getLookControl().setLookAt(seen, 30f, 30f);
			// Вплотную (<= 11 бл.) реагирует быстро, вдалеке (до 30 бл.) — даёт ~1.5 с свернуть за угол
			spotTicks += (best < 11.0 * 11.0) ? 2 : 1;
			if (spotTicks >= 32) {
				triggerChase(seen, false);
			}
		} else {
			spotTicks = Math.max(0, spotTicks - 2);
		}
	}

	/** Фаза 1: замирает, сворачивает голову и отращивает паучьи ноги. */
	private void tickTransform(ServerLevel l) {
		getNavigation().stop();
		ServerPlayer target = huntTarget == null ? null : l.getServer().getPlayerList().getPlayer(huntTarget);
		if (target != null && isValidPrey(target)) {
			getLookControl().setLookAt(target, 60f, 60f);
			lastKnownPos = target.position();
		}
		int t = transformTick() + 1;
		entityData.set(TRANSFORM, t);
		if (t == 12 || t == 24) {
			l.sendParticles(ParticleTypes.SMOKE, getX(), getY() + 1.2, getZ(), 10, 0.35, 0.45, 0.35, 0.02);
		}
		if (t >= TRANSFORM_TICKS) {
			setPhase(P_CHASE);
			chaseSoundTicks = 0;
			lostSightTicks = 0;
			if (target != null && isValidPrey(target)) {
				target.connection.send(new ClientboundSoundPacket(BuiltInRegistries.SOUND_EVENT.wrapAsHolder(ModSounds.ROOM4_SW_CHASE),
						SoundSource.HOSTILE, getX(), getY() + 1.5, getZ(), 1.2f, 1.0f, l.getRandom().nextLong()));
			}
		}
	}

	/** Фаза 2: бежит за целью на 4 паучьих ногах; от него можно убежать (разорвать видимость на ~6 с или в зону выхода). */
	private void tickChase(ServerLevel l) {
		ServerPlayer target = huntTarget == null ? null : l.getServer().getPlayerList().getPlayer(huntTarget);
		// Если текущая цель невалидна или зашла в безопасную зону — пробуем переключиться на видимого рядом, иначе отпускаем
		if (target == null || !isValidPrey(target)) {
			target = findNearestVisiblePrey(l, 20.0);
			huntTarget = target == null ? null : target.getUUID();
		}
		if (target == null) {
			giveUp(l);
			return;
		}

		boolean sees = hasLineOfSight(target);
		double dist2 = distanceToSqr(target);

		if (sees && dist2 < 36.0 * 36.0) {
			lostSightTicks = 0;
			lastKnownPos = target.position();
			getLookControl().setLookAt(target, 45f, 45f);
			// Скорость чуть ниже спринта игрока на поворотах → убежать реально!
			if (tickCount % 4 == 0) getNavigation().moveTo(target, forcedSplit ? 1.12 : 1.05);
		} else {
			lostSightTicks++;
			if (lastKnownPos != null && tickCount % 8 == 0) {
				getNavigation().moveTo(lastKnownPos.x, lastKnownPos.y, lastKnownPos.z, 1.0);
			}
			// 6 секунд без видимости (или оторвался дальше 38 блоков) — убежал!
			if (lostSightTicks >= 120 || dist2 > 38.0 * 38.0) {
				giveUp(l);
				return;
			}
		}

		// Звуки шагов паучьих ног при движении
		if (getDeltaMovement().horizontalDistanceSqr() > 0.002 && ++stepTicks >= 6) {
			stepTicks = 0;
			l.playSound(null, getX(), getY(), getZ(), ModSounds.ROOM4_SW_STEP, SoundSource.HOSTILE, 0.9f, 0.85f + random.nextFloat() * 0.25f);
		}
		// Поддерживаем звук погони
		if (++chaseSoundTicks >= 160) {
			chaseSoundTicks = 0;
			l.playSound(null, getX(), getY() + 1.5, getZ(), ModSounds.ROOM4_SW_CHASE, SoundSource.HOSTILE, 1.0f, 1.0f);
		}

		// Догнал — 1 удар (10 HP = пол-ХП, 2 удара = смерть), скример, и исчезает!
		if (dist2 < 1.95 * 1.95) {
			hitAndVanish(l, target);
		}
	}

	private void hitAndVanish(ServerLevel l, ServerPlayer target) {
		// Скример Скинволкера (kind = 2) + звук
		if (ServerPlayNetworking.canSend(target, HubPayloads.Room4Fx.TYPE)) {
			ServerPlayNetworking.send(target, new HubPayloads.Room4Fx(2));
		}
		target.connection.send(new ClientboundSoundPacket(BuiltInRegistries.SOUND_EVENT.wrapAsHolder(ModSounds.ROOM4_SW_JUMPSCARE),
				SoundSource.MASTER, target.getX(), target.getEyeY(), target.getZ(), 1.0f, 0.95f, l.getRandom().nextLong()));
		// В мирном режиме mobAttack обнуляется — бьём magic/generic, чтобы гарантированно снять ровно 10 HP (5 сердец)
		DamageSource src = l.getDifficulty() == Difficulty.PEACEFUL ? damageSources().generic() : damageSources().mobAttack(this);
		target.hurtServer(l, src, 10.0f);
		vanish(l);
	}

	private void giveUp(ServerLevel l) {
		l.playSound(null, getX(), getY() + 1.5, getZ(), ModSounds.ROOM4_SW_RELEASE, SoundSource.HOSTILE, 1.0f, 1.0f);
		vanish(l);
	}

	public void vanish(ServerLevel l) {
		l.sendParticles(ParticleTypes.LARGE_SMOKE, getX(), getY() + 1.2, getZ(), 24, 0.5, 0.8, 0.5, 0.03);
		Room4Final.onSkinwalkerVanished(l.getServer());
		discard();
	}

	private ServerPlayer findNearestVisiblePrey(ServerLevel l, double radius) {
		ServerPlayer best = null;
		double bestD = radius * radius;
		for (ServerPlayer p : l.players()) {
			if (!isValidPrey(p)) continue;
			double d = distanceToSqr(p);
			if (d < bestD && hasLineOfSight(p)) { bestD = d; best = p; }
		}
		return best;
	}

	private boolean isValidPrey(ServerPlayer p) {
		if (!p.isAlive() || p.isSpectator()) return false;
		if (debugSpawned) return true;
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
