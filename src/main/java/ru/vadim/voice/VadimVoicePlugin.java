package ru.vadim.voice;

import de.maxhenkel.voicechat.api.VoicechatConnection;
import de.maxhenkel.voicechat.api.VoicechatPlugin;
import de.maxhenkel.voicechat.api.events.EntitySoundPacketEvent;
import de.maxhenkel.voicechat.api.events.EventRegistration;
import ru.vadim.VadimNaTrone;
import ru.vadim.world.Room4Final;

/**
 * Интеграция с Simple Voice Chat:
 * голос призрака (игрока, который уже зашёл в лифт комнаты 4) слышно только в радиусе 10 блоков.
 * Загружается Fabric только если мод voicechat присутствует в рантайме.
 */
public class VadimVoicePlugin implements VoicechatPlugin {
	private static final double GHOST_VOICE_DIST_SQR = 10.0 * 10.0;

	@Override
	public String getPluginId() {
		return VadimNaTrone.MOD_ID;
	}

	@Override
	public void registerEvents(EventRegistration registration) {
		registration.registerEvent(EntitySoundPacketEvent.class, this::onEntitySound);
	}

	private void onEntitySound(EntitySoundPacketEvent event) {
		VoicechatConnection sender = event.getSenderConnection();
		VoicechatConnection receiver = event.getReceiverConnection();
		if (sender == null || receiver == null || sender.getPlayer() == null || receiver.getPlayer() == null) return;
		if (!Room4Final.isLiftGhost(sender.getPlayer().getUuid())) return;
		var sp = sender.getPlayer().getPosition();
		var rp = receiver.getPlayer().getPosition();
		double dx = sp.getX() - rp.getX();
		double dy = sp.getY() - rp.getY();
		double dz = sp.getZ() - rp.getZ();
		if (dx * dx + dy * dy + dz * dz > GHOST_VOICE_DIST_SQR) {
			event.cancel();
		}
	}
}
