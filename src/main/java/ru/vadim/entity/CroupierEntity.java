package ru.vadim.entity;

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
 * Живой NPC-крупье / кассир / бармен в Комнате 5 «Казино Вадима» (по шаблону Бармена Тимофея).
 * Стоит за столом Блэкджека, в VIP-кассе Банка и за баром, плавно следит головой за ближайшим игроком.
 */
public class CroupierEntity extends Mob {
	private float homeYaw = 0f;

	public CroupierEntity(EntityType<? extends Mob> type, Level level) {
		super(type, level);
		setNoAi(true);
		setPersistenceRequired();
		setSilent(true);
	}

	public static AttributeSupplier.Builder attributes() { return Mob.createMobAttributes(); }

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
		Player p = level().getNearestPlayer(this, 8.5);
		if (p != null) {
			double dx = p.getX() - getX(), dz = p.getZ() - getZ(), dy = p.getEyeY() - getEyeY();
			float want = (float) (Math.toDegrees(Math.atan2(dz, dx)) - 90.0);
			float rel = Mth.clamp(Mth.wrapDegrees(want - homeYaw), -65f, 65f);
			setYHeadRot(homeYaw + rel);
			setXRot((float) Mth.clamp(-Math.toDegrees(Math.atan2(dy, Math.sqrt(dx * dx + dz * dz))), -35, 35));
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
