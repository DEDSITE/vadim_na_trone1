package ru.vadim.entity;

import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.network.syncher.EntityDataSerializers;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.attributes.AttributeSupplier;
import net.minecraft.world.level.Level;

/**
 * Живой зритель андеграунд-клуба «ТРОН» вокруг ринга 3 vs 1 (Комната 6).
 * Качается в такт 100 BPM, машет руками в хайпе и замирает в тишине после поражения Вадима.
 */
public class CrowdMemberEntity extends Mob {
	public static final int MOOD_GROOVE = 0; // спокойное качание в 100 BPM
	public static final int MOOD_HYPE = 1;   // руки вверх + активные прыжки в бит!
	public static final int MOOD_STILL = 2;  // мёртвая тишина после поражения Вадима

	private static final EntityDataAccessor<Integer> DATA_VARIANT =
			SynchedEntityData.defineId(CrowdMemberEntity.class, EntityDataSerializers.INT);
	private static final EntityDataAccessor<Integer> DATA_MOOD =
			SynchedEntityData.defineId(CrowdMemberEntity.class, EntityDataSerializers.INT);

	private float homeYaw = 0f;

	public CrowdMemberEntity(EntityType<? extends Mob> type, Level level) {
		super(type, level);
		setNoAi(true);
		setPersistenceRequired();
		setSilent(true);
	}

	public static AttributeSupplier.Builder attributes() { return Mob.createMobAttributes(); }

	@Override
	protected void defineSynchedData(SynchedEntityData.Builder builder) {
		super.defineSynchedData(builder);
		builder.define(DATA_VARIANT, 0);
		builder.define(DATA_MOOD, MOOD_GROOVE);
	}

	public int getVariant() { return entityData.get(DATA_VARIANT); }
	public void setVariant(int v) { entityData.set(DATA_VARIANT, Math.floorMod(v, 3)); }

	public int getMood() { return entityData.get(DATA_MOOD); }
	public void setMood(int m) { entityData.set(DATA_MOOD, m); }

	public void setHomeYaw(float yaw) {
		this.homeYaw = yaw;
		setYRot(yaw);
		setYBodyRot(yaw);
		setYHeadRot(yaw);
		setXRot(-6f);
	}

	@Override
	public void tick() {
		super.tick();
		if (level().isClientSide()) return;
		setYRot(homeYaw);
		setYBodyRot(homeYaw);
		setYHeadRot(homeYaw);
		setXRot(getMood() == MOOD_STILL ? 6f : -6f);
	}

	@Override public boolean hurtServer(ServerLevel l, DamageSource s, float a) { return false; }
	@Override public boolean isPushable() { return false; }
	@Override protected void doPush(Entity e) {}
	@Override public boolean shouldBeSaved() { return false; }
	@Override public boolean removeWhenFarAway(double d) { return false; }
}
