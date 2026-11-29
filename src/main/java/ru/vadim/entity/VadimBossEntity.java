package ru.vadim.entity;

import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.network.syncher.EntityDataSerializers;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.Mth;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.attributes.AttributeSupplier;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;

/**
 * Живой 3D-босс Вадим на сцене андеграунд-клуба «ТРОН» (Комната 6).
 * Скин — точный скин Вадима из Стрипухоеда. Качается под 100 BPM, держит микрофон,
 * следит взглядом за игроками, бесится в финальном раунде и опускается на колени после поражения.
 */
public class VadimBossEntity extends Mob {
	public static final int POSE_IDLE = 0;      // пафосно ждёт / интро
	public static final int POSE_RAP = 1;       // читает с микрофоном в 100 BPM
	public static final int POSE_RAGE = 2;      // ярость / раунд 3
	public static final int POSE_DEFEATED = 3;  // повержен — сгорблен, голова опущена

	private static final EntityDataAccessor<Integer> DATA_POSE =
			SynchedEntityData.defineId(VadimBossEntity.class, EntityDataSerializers.INT);

	private float homeYaw = 0f;

	public VadimBossEntity(EntityType<? extends Mob> type, Level level) {
		super(type, level);
		setNoAi(true);
		setPersistenceRequired();
		setSilent(true);
	}

	public static AttributeSupplier.Builder attributes() { return Mob.createMobAttributes(); }

	@Override
	protected void defineSynchedData(SynchedEntityData.Builder builder) {
		super.defineSynchedData(builder);
		builder.define(DATA_POSE, POSE_IDLE);
	}

	public int getBossPose() { return entityData.get(DATA_POSE); }
	public void setBossPose(int pose) { entityData.set(DATA_POSE, pose); }

	public void setHomeYaw(float yaw) {
		this.homeYaw = yaw;
		setYRot(yaw);
		setYBodyRot(yaw);
		setYHeadRot(yaw);
		setXRot(0f);
	}

	@Override
	public void tick() {
		super.tick();
		if (level().isClientSide()) return;
		setYRot(homeYaw);
		setYBodyRot(homeYaw);
		if (getBossPose() == POSE_DEFEATED) {
			setYHeadRot(homeYaw);
			setXRot(38f);
			return;
		}
		Player p = level().getNearestPlayer(this, 24.0);
		if (p != null && !p.isSpectator()) {
			double dx = p.getX() - getX(), dz = p.getZ() - getZ(), dy = p.getEyeY() - getEyeY();
			float want = (float) (Math.toDegrees(Math.atan2(dz, dx)) - 90.0);
			float rel = Mth.clamp(Mth.wrapDegrees(want - homeYaw), -55f, 55f);
			setYHeadRot(homeYaw + rel);
			setXRot((float) Mth.clamp(-Math.toDegrees(Math.atan2(dy, Math.sqrt(dx * dx + dz * dz))), -25, 25));
		} else {
			setYHeadRot(homeYaw);
			setXRot(0f);
		}
	}

	@Override public boolean hurtServer(ServerLevel l, DamageSource s, float a) { return false; }
	@Override public boolean isPushable() { return false; }
	@Override protected void doPush(Entity e) {}
	@Override public boolean shouldBeSaved() { return false; }
	@Override public boolean removeWhenFarAway(double d) { return false; }
}
