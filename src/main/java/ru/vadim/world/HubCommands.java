package ru.vadim.world;

import com.mojang.brigadier.arguments.BoolArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import ru.vadim.entity.CarEntity;

/**
 * Отладка хаба (нужны права оператора / читы):
 *  /vadim rebuild [zavod]   — пересобрать бар и квартал (или двор завода);
 *  /vadim hub               — вернуться в бар;
 *  /vadim car <тип> [восток] — пустить машину (sedan, taxi, truck, van, opel);
 *  /vadim menushot          — встать в точку съёмки и снять кадр для главного меню;
 *  /vadim news [stop]       — запустить катсцену с новостями без кнопки «Готов» / прервать её;
 *  /vadim zavod [break|reset] — ко входу в заброшку (break — сразу сбить цепь, reset — вернуть цепь и лом, закрыть дверь);
 *  /vadim room1 [skip|cutters|code|win|reset|info] — комната 1: заново с вступлением / без него, выдать болторез,
 *                                                     код в чат, сразу победа, сбросить «пройдена», состояние.
 */
public final class HubCommands {
	private HubCommands() {}

	public static void register() {
		CommandRegistrationCallback.EVENT.register((d, reg, env) -> {
			d.register(Commands.literal("vadim")
				.requires(Commands.hasPermission(Commands.LEVEL_GAMEMASTERS))
				.then(Commands.literal("rebuild").executes(c -> {
					Hub.rebuild(c.getSource().getServer());
					c.getSource().sendSuccess(() -> Component.literal("Бар пересобран"), true);
					return 1;
				}).then(Commands.literal("zavod").executes(c -> {
					Hub.rebuildZavod(c.getSource().getServer());
					c.getSource().sendSuccess(() -> Component.literal("Двор завода пересобран"), true);
					return 1;
				})))
				.then(Commands.literal("hub").executes(c -> {
					Hub.sendToHub(c.getSource().getPlayerOrException());
					return 1;
				}))
				.then(Commands.literal("news")
						.executes(c -> {
							News.start(c.getSource().getServer());
							return 1;
						})
						.then(Commands.literal("stop").executes(c -> {
							News.stop(c.getSource().getServer());
							return 1;
						})))
				.then(Commands.literal("zavod").executes(c -> {
					News.sendToZavod(c.getSource().getPlayerOrException());
					return 1;
				}).then(Commands.literal("path").executes(c -> {
					String r = ZavodInside.checkPath(Places.zavod(c.getSource().getServer()));
					c.getSource().sendSuccess(() -> Component.literal(r), false);
					return 1;
				})).then(Commands.literal("break").executes(c -> {
					ZavodDoor.forceBreak(c.getSource().getServer());
					return 1;
				})).then(Commands.literal("gas").executes(c -> {
					ZavodFinal.force(c.getSource().getServer());
					c.getSource().sendSuccess(() -> Component.literal("Гермодверь закрывается, газ через 10 с"), true);
					return 1;
				})).then(Commands.literal("reset").executes(c -> {
					ZavodDoor.reset(c.getSource().getServer());
					c.getSource().sendSuccess(() -> Component.literal("Цепь на месте, лом на столе, дверь закрыта, гермодверь поднята"), true);
					return 1;
				})))
				.then(Commands.literal("room1").executes(c -> {
					Room1.restart(c.getSource().getServer(), true);
					c.getSource().sendSuccess(() -> Component.literal("Комната 1: заново, с вступлением"), true);
					return 1;
				}).then(Commands.literal("skip").executes(c -> {
					Room1.restart(c.getSource().getServer(), false);
					c.getSource().sendSuccess(() -> Component.literal("Комната 1: заново, без вступления"), true);
					return 1;
				})).then(Commands.literal("reset").executes(c -> {
					Room1.restart(c.getSource().getServer(), true);
					c.getSource().sendSuccess(() -> Component.literal("Комната 1 сброшена"), true);
					return 1;
				})).then(Commands.literal("cutters").executes(c -> {
					Room1.giveCutters(c.getSource().getPlayerOrException());
					return 1;
				})).then(Commands.literal("code").executes(c -> {
					String code = Room1.codeString();
					c.getSource().sendSuccess(() -> Component.literal("Код кладовки: " + code), false);
					return 1;
				})).then(Commands.literal("win").executes(c -> {
					Room1.forceWin(c.getSource().getServer());
					return 1;
				})).then(Commands.literal("info").executes(c -> {
					String info = Room1.debug();
					c.getSource().sendSuccess(() -> Component.literal(info), false);
					return 1;
				})))
				.then(Commands.literal("room2").executes(c -> {
					Room2.restart(c.getSource().getServer(), false);
					c.getSource().sendSuccess(() -> Component.literal("Комната 2: все в студии, плита внизу, пластинка на полу"), true);
					return 1;
				}).then(Commands.literal("skip").executes(c -> {
					Room2.restart(c.getSource().getServer(), true);
					c.getSource().sendSuccess(() -> Component.literal("Комната 2: без пластинки, жмите кнопку"), true);
					return 1;
				})).then(Commands.literal("start").executes(c -> {
					Room2.forceStart(c.getSource().getServer());
					c.getSource().sendSuccess(() -> Component.literal("Комната 2: кабинки открыты"), true);
					return 1;
				})).then(Commands.literal("seq").executes(c -> {
					String s = Room2.seqString();
					c.getSource().sendSuccess(() -> Component.literal(s), false);
					return 1;
				})).then(Commands.literal("win").executes(c -> {
					Room2.forceWin(c.getSource().getServer());
					return 1;
				})).then(Commands.literal("reset").executes(c -> {
					Room2.reset(c.getSource().getServer());
					c.getSource().sendSuccess(() -> Component.literal("Комната 2 сброшена: плита наверху, все у выхода из комнаты 1"), true);
					return 1;
				})).then(Commands.literal("info").executes(c -> {
					String info = Room2.debug();
					c.getSource().sendSuccess(() -> Component.literal(info), false);
					return 1;
				})))
				.then(Commands.literal("room3").executes(c -> {
					Room3.restart(c.getSource().getServer());
					c.getSource().sendSuccess(() -> Component.literal("Комната 3: все в мини-мире, ждём первого действия"), true);
					return 1;
				}).then(Commands.literal("start").executes(c -> {
					Room3.forceStart(c.getSource().getServer());
					return 1;
				})).then(Commands.literal("fill").executes(c -> {
					Room3.fill(c.getSource().getServer());
					c.getSource().sendSuccess(() -> Component.literal("Комната 3: в машине 127/128 брёвен и 63/64 говна"), true);
					return 1;
				})).then(Commands.literal("win").executes(c -> {
					Room3.forceWin(c.getSource().getServer());
					return 1;
				})).then(Commands.literal("zombie").executes(c -> {
					Room3.zombie(c.getSource().getServer());
					return 1;
				})).then(Commands.literal("kit").executes(c -> {
					Room3.kit(c.getSource().getPlayerOrException());
					return 1;
				})).then(Commands.literal("time").then(Commands.argument("sec", com.mojang.brigadier.arguments.IntegerArgumentType.integer(1, 600)).executes(c -> {
					Room3.setTime(com.mojang.brigadier.arguments.IntegerArgumentType.getInteger(c, "sec"));
					return 1;
				}))).then(Commands.literal("reset").executes(c -> {
					Room3.reset(c.getSource().getServer());
					c.getSource().sendSuccess(() -> Component.literal("Комната 3 сброшена и отстроена заново"), true);
					return 1;
				})).then(Commands.literal("info").executes(c -> {
					String info = Room3.debug();
					c.getSource().sendSuccess(() -> Component.literal(info), false);
					return 1;
				})))
				.then(Commands.literal("room4").executes(c -> {
					var p = c.getSource().getPlayerOrException();
					Room4.place(Places.rooms(c.getSource().getServer()), p);
					return 1;
				}).then(Commands.literal("tp").then(Commands.argument("sector", com.mojang.brigadier.arguments.IntegerArgumentType.integer(1, 3)).executes(c -> {
					var p = c.getSource().getPlayerOrException();
					Room4.spawnAt(Places.rooms(c.getSource().getServer()), p, com.mojang.brigadier.arguments.IntegerArgumentType.getInteger(c, "sector") - 1);
					return 1;
				}))).then(Commands.literal("dark").then(Commands.argument("zone", com.mojang.brigadier.arguments.IntegerArgumentType.integer(1, 4)).executes(c -> {
					var p = c.getSource().getPlayerOrException();
					var l = Places.rooms(c.getSource().getServer());
					var at = Room4.darkSpot(l, com.mojang.brigadier.arguments.IntegerArgumentType.getInteger(c, "zone"));
					p.teleportTo(l, at.x, at.y, at.z, java.util.Set.of(), p.getYRot(), 0f, true);
					return 1;
				}))).then(Commands.literal("lift").executes(c -> {
					var p = c.getSource().getPlayerOrException();
					p.teleportTo(Places.rooms(c.getSource().getServer()), Room4.LIFT.x, Room4.LIFT.y, Room4.LIFT.z + 4, java.util.Set.of(), 180f, 0f, true);
					return 1;
				})).then(Commands.literal("rebuild").executes(c -> {
					Room4.build(Places.rooms(c.getSource().getServer()));
					c.getSource().sendSuccess(() -> Component.literal("Комната 4 отстроена заново"), true);
					return 1;
				})).then(Commands.literal("reset").executes(c -> {
					Room4.resetSectors(c.getSource().getServer());
					c.getSource().sendSuccess(() -> Component.literal("Комната 4: сектора игроков сброшены"), true);
					return 1;
				})).then(Commands.literal("power").then(Commands.argument("sector", com.mojang.brigadier.arguments.IntegerArgumentType.integer(1, 3)).executes(c -> {
					Room4Power.power(Places.rooms(c.getSource().getServer()), com.mojang.brigadier.arguments.IntegerArgumentType.getInteger(c, "sector") - 1, true);
					return 1;
				}))).then(Commands.literal("blackout").then(Commands.argument("sector", com.mojang.brigadier.arguments.IntegerArgumentType.integer(1, 3)).executes(c -> {
					Room4Power.blackout(Places.rooms(c.getSource().getServer()), com.mojang.brigadier.arguments.IntegerArgumentType.getInteger(c, "sector") - 1, 200);
					return 1;
				}))).then(Commands.literal("role").then(Commands.argument("role", com.mojang.brigadier.arguments.IntegerArgumentType.integer(1, 3)).executes(c -> {
					Room4Power.setRole(c.getSource().getPlayerOrException(), com.mojang.brigadier.arguments.IntegerArgumentType.getInteger(c, "role") - 1);
					return 1;
				}))).then(Commands.literal("fuses").executes(c -> {
					c.getSource().getPlayerOrException().getInventory().add(new net.minecraft.world.item.ItemStack(ru.vadim.item.ModItems.FUSE, 3));
					return 1;
				})).then(Commands.literal("box").then(Commands.argument("sector", com.mojang.brigadier.arguments.IntegerArgumentType.integer(1, 3)).executes(c -> {
					var p = c.getSource().getPlayerOrException();
					var l = Places.rooms(c.getSource().getServer());
					var b = Room4Power.box(l, com.mojang.brigadier.arguments.IntegerArgumentType.getInteger(c, "sector") - 1);
					if (b != null) p.teleportTo(l, b.getX() + 0.5, Room4.FLOOR + 1, b.getZ() + 0.5, java.util.Set.of(), 0f, 0f, true);
					return 1;
				}))).then(Commands.literal("phone").then(Commands.argument("sector", com.mojang.brigadier.arguments.IntegerArgumentType.integer(1, 3)).executes(c -> {
					var p = c.getSource().getPlayerOrException();
					var l = Places.rooms(c.getSource().getServer());
					var ph = Room4Signal.phone(l, com.mojang.brigadier.arguments.IntegerArgumentType.getInteger(c, "sector") - 1);
					if (ph != null) p.teleportTo(l, ph.getX() + 0.5, Room4.FLOOR + 1, ph.getZ() + 0.5, java.util.Set.of(), 0f, 0f, true);
					return 1;
				}))).then(Commands.literal("locator").executes(c -> {
					Room4Signal.giveLocator(c.getSource().getPlayerOrException());
					return 1;
				})).then(Commands.literal("code").executes(c -> {
					String code = Room4Signal.codeString(c.getSource().getServer());
					c.getSource().sendSuccess(() -> Component.literal("Код выхода комнаты 4: " + code), false);
					return 1;
				})).then(Commands.literal("camera").executes(c -> {
					Room4Operator.giveCamera(c.getSource().getPlayerOrException());
					return 1;
				})).then(Commands.literal("outlet").then(Commands.argument("sector", com.mojang.brigadier.arguments.IntegerArgumentType.integer(1, 3)).executes(c -> {
					var p = c.getSource().getPlayerOrException();
					var l = Places.rooms(c.getSource().getServer());
					var o = Room4Operator.outlet(l, com.mojang.brigadier.arguments.IntegerArgumentType.getInteger(c, "sector") - 1);
					if (o != null) p.teleportTo(l, o.getX() + 0.5, Room4.FLOOR + 1, o.getZ() + 0.5, java.util.Set.of(), 0f, 0f, true);
					return 1;
				}))).then(Commands.literal("mark").executes(c -> {
					var p = c.getSource().getPlayerOrException();
					var l = Places.rooms(c.getSource().getServer());
					var m = Room4Operator.nextMark(l);
					if (m != null) p.teleportTo(l, m.x, m.y, m.z, java.util.Set.of(), p.getYRot(), 0f, true);
					return 1;
				})).then(Commands.literal("find").executes(c -> {
					Room4Operator.revealExit(Places.rooms(c.getSource().getServer()));
					return 1;
				})).then(Commands.literal("battery").executes(c -> {
					Room4Operator.fullBattery(c.getSource().getServer());
					c.getSource().sendSuccess(() -> Component.literal("Батарея камеры: 100%"), false);
					return 1;
				})).then(Commands.literal("resetpower").executes(c -> {
					Room4Power.resetAll(Places.rooms(c.getSource().getServer()));
					c.getSource().sendSuccess(() -> Component.literal("Комната 4: ток, предохранители, телефоны, код, оператор и роли сброшены"), true);
					return 1;
				})).then(Commands.literal("split").executes(c -> {
					var p = c.getSource().getPlayerOrException();
					Room4Final.debugSpawnNear(Places.rooms(c.getSource().getServer()), p, true);
					c.getSource().sendSuccess(() -> Component.literal("Разлучник (Скинволкер) заспавнен прямо перед тобой (охота)"), true);
					return 1;
				})).then(Commands.literal("sw").executes(c -> {
					var p = c.getSource().getPlayerOrException();
					Room4Final.debugSpawnNear(Places.rooms(c.getSource().getServer()), p, false);
					c.getSource().sendSuccess(() -> Component.literal("Скинволкер заспавнен прямо перед тобой (фаза 1 — маскировка)"), true);
					return 1;
				}).then(Commands.literal("chase").executes(c -> {
					var p = c.getSource().getPlayerOrException();
					Room4Final.debugSpawnNear(Places.rooms(c.getSource().getServer()), p, true);
					c.getSource().sendSuccess(() -> Component.literal("Скинволкер заспавнен прямо перед тобой (фаза 2 — погоня)"), true);
					return 1;
				}))).then(Commands.literal("knife").executes(c -> {
					Room4Final.debugKnife(c.getSource().getPlayerOrException());
					return 1;
				})).then(Commands.literal("revive").executes(c -> {
					Room4Final.debugResetRevive(Places.rooms(c.getSource().getServer()));
					c.getSource().sendSuccess(() -> Component.literal("Возрождалки (головы тиммейтов) обновлены"), true);
					return 1;
				})).then(Commands.literal("panic").executes(c -> {
					var l = Places.rooms(c.getSource().getServer());
					for (int s = 0; s < 3; s++) Room4Power.power(l, s, true);
					Room4Operator.activateAllMarksAndExit(l);
					Room4Signal.forceUnlock(l);
					c.getSource().sendSuccess(() -> Component.literal("Комната 4: всё активировано (щитки, метки, телефоны, лифт) — ЗАПУЩЕН PANIC-РЕЖИМ!"), true);
					return 1;
				})).then(Commands.literal("win").executes(c -> {
					Room4Final.debugWin(Places.rooms(c.getSource().getServer()));
					return 1;
				})).then(Commands.literal("resetfinal").executes(c -> {
					Room4Final.resetAll(Places.rooms(c.getSource().getServer()));
					c.getSource().sendSuccess(() -> Component.literal("Комната 4 (7д): победа, нож, возрождалки и скинволкер сброшены"), true);
					return 1;
				})).then(Commands.literal("map").executes(c -> {
					String r = Room4.dumpMap(Places.rooms(c.getSource().getServer()));
					c.getSource().sendSuccess(() -> Component.literal(r), false);
					return 1;
				})).then(Commands.literal("info").executes(c -> {
					String info = Room4.debug(c.getSource().getServer()) + "\n" + Room4Power.debug(c.getSource().getServer())
							+ "\n" + Room4Signal.debug(c.getSource().getServer()) + "\n" + Room4Operator.debug(c.getSource().getServer())
							+ "\n" + Room4Final.debug(c.getSource().getServer());
					c.getSource().sendSuccess(() -> Component.literal(info), false);
					return 1;
				})))
				.then(Commands.literal("room5").executes(c -> {
					var p = c.getSource().getPlayerOrException();
					var l = Places.rooms(c.getSource().getServer());
					Rooms.ensure(l);
					Room5.enter(l, p);
					return 1;
				}).then(Commands.literal("rebuild").executes(c -> {
					var l = Places.rooms(c.getSource().getServer());
					Room5.build(l);
					Room5Mine.build(l);
					c.getSource().sendSuccess(() -> Component.literal("Комната 5 «Казино Вадима» и Каторга перестроены заново"), true);
					return 1;
				})).then(Commands.literal("arrive").executes(c -> {
					var p = c.getSource().getPlayerOrException();
					var l = Places.rooms(c.getSource().getServer());
					Rooms.ensure(l);
					Room5.startElevatorArrival(l, java.util.List.of(p));
					return 1;
				})).then(Commands.literal("mine").executes(c -> {
					var p = c.getSource().getPlayerOrException();
					var l = Places.rooms(c.getSource().getServer());
					Rooms.ensure(l);
					Room5Mine.enter(l, p);
					return 1;
				})).then(Commands.literal("rocket").executes(c -> {
					var p = c.getSource().getPlayerOrException();
					var l = Places.rooms(c.getSource().getServer());
					Rooms.ensure(l);
					p.teleportTo(l, Room5Crash.PAD_X - 3.2, Room5.FLOOR + 1, Room5Crash.PAD_Z + 0.5, java.util.Set.of(), -90f, -10f, true);
					return 1;
				})).then(Commands.literal("money").then(Commands.argument("amount", com.mojang.brigadier.arguments.IntegerArgumentType.integer(-50000, 50000)).executes(c -> {
					var p = c.getSource().getPlayerOrException();
					int amt = com.mojang.brigadier.arguments.IntegerArgumentType.getInteger(c, "amount");
					int chips = Math.abs(amt) / Room5.CHIP_VALUE;
					if (amt >= 0) Room5.giveChips(p, Math.max(1, chips));
					else Room5.takeChips(p, Math.min(Room5.countChips(p), Math.max(1, chips)));
					c.getSource().sendSuccess(() -> Component.literal("Фишки в инвентаре: " + Room5.countChips(p) + " шт. ($" + Room5.money(p) + ")"), false);
					return 1;
				}))).then(Commands.literal("bank").then(Commands.argument("amount", com.mojang.brigadier.arguments.IntegerArgumentType.integer(-50000, 50000)).executes(c -> {
					int amt = com.mojang.brigadier.arguments.IntegerArgumentType.getInteger(c, "amount");
					Room5.addBank(Places.rooms(c.getSource().getServer()), amt);
					var srv = c.getSource().getServer();
					c.getSource().sendSuccess(() -> Component.literal("Банк Вадима (День " + Room5.currentDay(srv) + "/3): $" + Room5.bank(srv) + " / $" + Room5.currentGoal(srv)), true);
					return 1;
				}))).then(Commands.literal("event").then(Commands.argument("id", com.mojang.brigadier.arguments.IntegerArgumentType.integer(1, 4)).executes(c -> {
					int id = com.mojang.brigadier.arguments.IntegerArgumentType.getInteger(c, "id");
					Room5.triggerRandomEvent(Places.rooms(c.getSource().getServer()), id);
					return 1;
				}))).then(Commands.literal("duck").executes(c -> {
					Room5Games.debugStartDuckRace(Places.rooms(c.getSource().getServer()));
					return 1;
				})).then(Commands.literal("win").executes(c -> {
					Room5.debugWin(Places.rooms(c.getSource().getServer()));
					return 1;
				})).then(Commands.literal("reset").executes(c -> {
					Room5.resetAll(Places.rooms(c.getSource().getServer()));
					c.getSource().sendSuccess(() -> Component.literal("Комната 5 «Казино Вадима» сброшена"), true);
					return 1;
				})).then(Commands.literal("info").executes(c -> {
					c.getSource().sendSuccess(() -> Component.literal(Room5.debug(c.getSource().getServer())), false);
					return 1;
				})))
				.then(Commands.literal("mic").executes(c -> {
					var p = c.getSource().getPlayerOrException();
					if (net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking.canSend(p, ru.vadim.net.HubPayloads.Room6OpenMic.TYPE)) {
						net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking.send(p, new ru.vadim.net.HubPayloads.Room6OpenMic());
					}
					return 1;
				}))
				.then(Commands.literal("room6").executes(c -> {
					var p = c.getSource().getPlayerOrException();
					var l = Places.rooms(c.getSource().getServer());
					Room6.enter(l, p);
					return 1;
				}).then(Commands.literal("rebuild").executes(c -> {
					var l = Places.rooms(c.getSource().getServer());
					Room6Arena.build(l);
					Room6.resetAll(l, c.getSource().getPlayer());
					c.getSource().sendSuccess(() -> Component.literal("Комната 6 «Клуб ТРОН» и Комната-Пресс перестроены и сброшены (микрофоны готовы!)"), true);
					return 1;
				})).then(Commands.literal("battle").executes(c -> {
					Room6.startBattlePreview(Places.rooms(c.getSource().getServer()));
					return 1;
				})).then(Commands.literal("win").executes(c -> {
					Room6.triggerVictoryAndBetrayal(Places.rooms(c.getSource().getServer()));
					c.getSource().sendSuccess(() -> Component.literal("Вадим повержен → активирована дверь «ВЫЙДЕТ ТОЛЬКО ОДИН» и скрытый нож!"), true);
					return 1;
				})).then(Commands.literal("knife").executes(c -> {
					var p = c.getSource().getPlayerOrException();
					Room6.debugKnife(Places.rooms(c.getSource().getServer()), p);
					c.getSource().sendSuccess(() -> Component.literal("Скрытый нож выдан и активирован! 1 клик ЛКМ по другу → «ВАС ПРЕДАЛИ»."), true);
					return 1;
				})).then(Commands.literal("press").executes(c -> {
					var p = c.getSource().getPlayerOrException();
					Room6.debugPress(Places.rooms(c.getSource().getServer()), p);
					return 1;
				})).then(Commands.literal("betrayed").executes(c -> {
					var p = c.getSource().getPlayerOrException();
					Room6.debugBetrayed(Places.rooms(c.getSource().getServer()), p);
					return 1;
				})).then(Commands.literal("credits").executes(c -> {
					var p = c.getSource().getPlayerOrException();
					Room6.debugCredits(Places.rooms(c.getSource().getServer()), p);
					return 1;
				})).then(Commands.literal("reset").executes(c -> {
					Room6.resetAll(Places.rooms(c.getSource().getServer()), c.getSource().getPlayer());
					c.getSource().sendSuccess(() -> Component.literal("Комната 6 «Клуб ТРОН» полностью сброшена — можно снова жать на микрофоны!"), true);
					return 1;
				})).then(Commands.literal("info").executes(c -> {
					c.getSource().sendSuccess(() -> Component.literal(Room6.debug(c.getSource().getServer())), false);
					return 1;
				})))
				.then(Commands.literal("menushot").executes(c -> {
					var p = c.getSource().getPlayerOrException();
					p.teleportTo(Places.hub(c.getSource().getServer()), 0.5, 64, -5.2, java.util.Set.of(), 0f, 4f, true);
					net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking.send(p, new ru.vadim.net.HubPayloads.MenuShot());
					return 1;
				}))
				.then(Commands.literal("car").then(Commands.argument("kind", StringArgumentType.word())
						.executes(c -> car(c.getSource().getLevel(), StringArgumentType.getString(c, "kind"), true))
						.then(Commands.argument("east", BoolArgumentType.bool())
								.executes(c -> car(c.getSource().getLevel(), StringArgumentType.getString(c, "kind"), BoolArgumentType.getBool(c, "east")))))));
			// Короткая команда /reset — сбрасывает текущую комнату (или Комнату 6 для повторного прохождения босс-файта!)
			d.register(Commands.literal("reset")
					.requires(Commands.hasPermission(Commands.LEVEL_GAMEMASTERS))
					.executes(c -> {
						var srv = c.getSource().getServer();
						var rooms = Places.rooms(srv);
						var p = c.getSource().getPlayer();
						if (p != null && (Room5.in(p) || Room5Mine.in(p))) {
							Room5.resetAll(rooms);
							c.getSource().sendSuccess(() -> Component.literal("Комната 5 «Казино Вадима» сброшена"), true);
							return 1;
						}
						if (p != null && Room4Power.in(p)) {
							Room4.resetSectors(srv);
							Room4Power.resetAll(rooms);
							Room4Final.resetAll(rooms);
							c.getSource().sendSuccess(() -> Component.literal("Комната 4 «Бэкрумс» полностью сброшена"), true);
							return 1;
						}
						Room6.resetAll(rooms, p);
						c.getSource().sendSuccess(() -> Component.literal("Комната 6 «Клуб ТРОН» полностью сброшена — можно снова жать на микрофоны!"), true);
						return 1;
					}));
		});
	}

	private static int car(ServerLevel l, String kind, boolean east) {
		ServerLevel hub = Places.hub(l.getServer());
		if (hub == null) return 0;
		try {
			Traffic.spawn(hub, CarEntity.Kind.valueOf(kind.toUpperCase()), east);
			return 1;
		} catch (IllegalArgumentException e) {
			return 0;
		}
	}
}
