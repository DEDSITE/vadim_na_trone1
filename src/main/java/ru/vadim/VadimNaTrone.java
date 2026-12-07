package ru.vadim;

import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.minecraft.resources.Identifier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import ru.vadim.block.ModBlocks;
import ru.vadim.entity.ModEntities;
import ru.vadim.item.ModItems;
import ru.vadim.net.HubPayloads;
import ru.vadim.particle.ModParticles;
import ru.vadim.sound.ModSounds;
import ru.vadim.world.Hub;
import ru.vadim.world.HubCommands;
import ru.vadim.world.Traffic;

/** Точка входа мода «Вадим на Троне» (общая часть: сервер + клиент). */
public class VadimNaTrone implements ModInitializer {
	public static final String MOD_ID = "vadim_na_trone";
	public static final Logger LOG = LoggerFactory.getLogger("Вадим на Троне");

	public static Identifier id(String path) {
		return Identifier.fromNamespaceAndPath(MOD_ID, path);
	}

	@Override
	public void onInitialize() {
		PayloadTypeRegistry.playS2C().register(HubPayloads.Countdown.TYPE, HubPayloads.Countdown.CODEC);
		PayloadTypeRegistry.playS2C().register(HubPayloads.OpenHubTerminal.TYPE, HubPayloads.OpenHubTerminal.CODEC);
		PayloadTypeRegistry.playS2C().register(HubPayloads.MenuShot.TYPE, HubPayloads.MenuShot.CODEC);
		PayloadTypeRegistry.playS2C().register(HubPayloads.NewsStart.TYPE, HubPayloads.NewsStart.CODEC);
		PayloadTypeRegistry.playS2C().register(HubPayloads.NewsVotes.TYPE, HubPayloads.NewsVotes.CODEC);
		PayloadTypeRegistry.playS2C().register(HubPayloads.NewsEnd.TYPE, HubPayloads.NewsEnd.CODEC);
		PayloadTypeRegistry.playC2S().register(HubPayloads.NewsSkip.TYPE, HubPayloads.NewsSkip.CODEC);
		PayloadTypeRegistry.playS2C().register(HubPayloads.ZavodHint.TYPE, HubPayloads.ZavodHint.CODEC);
		PayloadTypeRegistry.playS2C().register(HubPayloads.ZavodJournal.TYPE, HubPayloads.ZavodJournal.CODEC);
		PayloadTypeRegistry.playS2C().register(HubPayloads.ZavodFinal.TYPE, HubPayloads.ZavodFinal.CODEC);
		PayloadTypeRegistry.playS2C().register(HubPayloads.Room1State.TYPE, HubPayloads.Room1State.CODEC);
		PayloadTypeRegistry.playS2C().register(HubPayloads.Room1Keypad.TYPE, HubPayloads.Room1Keypad.CODEC);
		PayloadTypeRegistry.playC2S().register(HubPayloads.Room1Code.TYPE, HubPayloads.Room1Code.CODEC);
		PayloadTypeRegistry.playS2C().register(HubPayloads.Room4Panel.TYPE, HubPayloads.Room4Panel.CODEC);
		PayloadTypeRegistry.playS2C().register(HubPayloads.Room4Fx.TYPE, HubPayloads.Room4Fx.CODEC);
		PayloadTypeRegistry.playC2S().register(HubPayloads.Room4PanelAct.TYPE, HubPayloads.Room4PanelAct.CODEC);
		PayloadTypeRegistry.playS2C().register(HubPayloads.Room4Digit.TYPE, HubPayloads.Room4Digit.CODEC);
		PayloadTypeRegistry.playS2C().register(HubPayloads.Room4Keypad.TYPE, HubPayloads.Room4Keypad.CODEC);
		PayloadTypeRegistry.playC2S().register(HubPayloads.Room4KeypadAct.TYPE, HubPayloads.Room4KeypadAct.CODEC);
		PayloadTypeRegistry.playC2S().register(HubPayloads.Room4CamState.TYPE, HubPayloads.Room4CamState.CODEC);
		PayloadTypeRegistry.playS2C().register(HubPayloads.Room4Battery.TYPE, HubPayloads.Room4Battery.CODEC);
		PayloadTypeRegistry.playS2C().register(HubPayloads.Room4FinalState.TYPE, HubPayloads.Room4FinalState.CODEC);
		PayloadTypeRegistry.playC2S().register(HubPayloads.Room1Skip.TYPE, HubPayloads.Room1Skip.CODEC);
		PayloadTypeRegistry.playS2C().register(HubPayloads.Room2State.TYPE, HubPayloads.Room2State.CODEC);
		PayloadTypeRegistry.playS2C().register(HubPayloads.Room3State.TYPE, HubPayloads.Room3State.CODEC);
		PayloadTypeRegistry.playS2C().register(HubPayloads.Room5State.TYPE, HubPayloads.Room5State.CODEC);
		PayloadTypeRegistry.playS2C().register(HubPayloads.Room5Blackjack.TYPE, HubPayloads.Room5Blackjack.CODEC);
		PayloadTypeRegistry.playC2S().register(HubPayloads.Room5BlackjackAct.TYPE, HubPayloads.Room5BlackjackAct.CODEC);
		PayloadTypeRegistry.playS2C().register(HubPayloads.Room5CrashState.TYPE, HubPayloads.Room5CrashState.CODEC);
		PayloadTypeRegistry.playC2S().register(HubPayloads.Room5CrashAct.TYPE, HubPayloads.Room5CrashAct.CODEC);
		PayloadTypeRegistry.playS2C().register(HubPayloads.Room6State.TYPE, HubPayloads.Room6State.CODEC);
		PayloadTypeRegistry.playC2S().register(HubPayloads.Room6Act.TYPE, HubPayloads.Room6Act.CODEC);
		PayloadTypeRegistry.playS2C().register(HubPayloads.Room6OpenMic.TYPE, HubPayloads.Room6OpenMic.CODEC);
		PayloadTypeRegistry.playS2C().register(HubPayloads.Room6BattleState.TYPE, HubPayloads.Room6BattleState.CODEC);
		PayloadTypeRegistry.playC2S().register(HubPayloads.Room6LineGrade.TYPE, HubPayloads.Room6LineGrade.CODEC);
		PayloadTypeRegistry.playC2S().register(HubPayloads.Room6JudgeReady.TYPE, HubPayloads.Room6JudgeReady.CODEC);
		PayloadTypeRegistry.playC2S().register(HubPayloads.Room6AudioChunk.TYPE, HubPayloads.Room6AudioChunk.CODEC);
		PayloadTypeRegistry.playS2C().register(HubPayloads.Room6JudgeRelay.TYPE, HubPayloads.Room6JudgeRelay.CODEC);
		PayloadTypeRegistry.playC2S().register(HubPayloads.Room6JudgeVerdict.TYPE, HubPayloads.Room6JudgeVerdict.CODEC);
		ModSounds.init();
		ModParticles.init();
		ModItems.init();
		ModBlocks.init();
		ru.vadim.block.ZavodBlocks.init();
		ru.vadim.block.StudioBlocks.init();
		ru.vadim.block.Room3Blocks.init();
		ru.vadim.block.Room4Blocks.init();
		ru.vadim.block.Room5Blocks.init();
		ModEntities.init();
		Hub.register();
		ru.vadim.world.News.register();
		Traffic.register();
		ru.vadim.world.ZavodDoor.register();
		ru.vadim.world.Room1.register();
		ru.vadim.world.Room2.register();
		ru.vadim.world.Room3.register();
		ru.vadim.world.Room4.register();
		ru.vadim.world.Room4Power.register();
		ru.vadim.world.Room4Signal.register();
		ru.vadim.world.Room4Operator.register();
		ru.vadim.world.Room4Final.register();
		ru.vadim.world.Room5.register();
		ru.vadim.world.Room5Mine.register();
		ru.vadim.world.Room5Crash.register();
		ru.vadim.world.Room6.register();
		ru.vadim.world.Room6Battle.register();
		HubCommands.register();
		LOG.info("Вадим сел на трон. Хочешь сыграть в игру?");
	}
}
