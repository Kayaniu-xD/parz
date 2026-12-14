package net.parz;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.command.v2.ClientCommands;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.minecraft.client.gui.screens.Screen;
import net.parz.config.ParzConfig;
import net.parz.dashboard.CollectionTracker;
import net.parz.dashboard.DashboardData;
import net.parz.dashboard.DashboardTracker;
import net.parz.dungeon.DragonMarkers;
import net.parz.dungeon.DungeonMap;
import net.parz.gui.DashboardScreen;
import net.parz.gui.HudEditorScreen;
import net.parz.hud.HudTrackers;
import net.parz.gui.ParzConfigScreen;
import net.parz.license.License;
import net.minecraft.client.Minecraft;
import net.parz.update.ModUpdater;
import net.parz.skyblock.HypixelResources;
import net.parz.skyblock.SkyBlockDetector;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;

public class ParzClient implements ClientModInitializer {
	public static final String MOD_ID = "parz";
	public static final Logger LOGGER = Debug.wrap(LoggerFactory.getLogger(MOD_ID));

	/**
	 * The chat screen closes itself right after a command was sent, so screens are
	 * opened on the next client tick instead of directly inside the command.
	 */
	private static Supplier<Screen> screenToOpen = null;

	@Override
	public void onInitializeClient() {
		net.parz.ParzPaths.migrateAll();
		ParzConfig.load();
		License.load();
		License.watch();
		HypixelResources.load();
		DashboardData.load();
		DashboardData.ensureAccount(Minecraft.getInstance().getUser().getName());
		// a different Minecraft account than last time: its old skills and collections are removed
		ClientPlayConnectionEvents.JOIN.register((handler, sender, client) ->
				DashboardData.ensureAccount(client.getUser().getName()));
		SkyBlockDetector.register();
		Debug.register();
		net.parz.hollows.NucleusSlot.register();
		net.parz.fishing.FishingPuzzle.register();
		net.parz.fishing.TrophyFrogs.register();
		net.parz.badge.BadgeConfig.load();
		net.parz.badge.BadgePresets.load();
		net.parz.misc.MobNames.load();
		net.parz.misc.DeathMessage.load();
		net.parz.armor.ArmorConfig.register();
		net.parz.item.ItemLooks.load();
		net.parz.badge.ModUsers.register();
		net.parz.share.LookSync.register();
		DashboardTracker.register();
		CollectionTracker.register();
		HudTrackers.register();
		DungeonMap.register();
		DragonMarkers.register();
		net.parz.slayer.SvenChief.register();
		net.parz.dungeon.BossStats.register();
		ModUpdater.checkOnStartup();

		ClientCommandRegistrationCallback.EVENT.register((dispatcher, buildContext) -> {
			dispatcher.register(ClientCommands.literal("pz")
					.executes(withKey(context -> {
						screenToOpen = ParzConfigScreen::new;
						return 1;
					}))
					.then(ClientCommands.literal("hud").executes(withKey(context -> {
						screenToOpen = HudEditorScreen::new;
						return 1;
					})))
					.then(ClientCommands.literal("sven").executes(withKey(context -> {
						List<String> lines = net.parz.slayer.SvenChief.dump(Minecraft.getInstance());
						try {
							java.nio.file.Files.write(net.parz.ParzPaths.file("parz-sven.txt"), lines);
						} catch (java.io.IOException ignored) {
							// the chat lines are enough
						}
						for (int i = 0; i < Math.min(lines.size(), 30); i++) {
							context.getSource().sendFeedback(net.minecraft.network.chat.Component.literal("[Parz] " + lines.get(i)));
						}
						context.getSource().sendFeedback(net.minecraft.network.chat.Component.literal("[Parz] All " + lines.size()
								+ " lines are saved in config/parz/sven.txt"));
						return 1;
					})))
					.then(ClientCommands.literal("deathmsg")
							.then(ClientCommands.literal("off").executes(withKey(context -> {
								net.parz.misc.DeathMessage.set("");
								context.getSource().sendFeedback(net.minecraft.network.chat.Component.literal("[Parz] Death message: the normal message is shown again."));
								return 1;
							})))
							.then(ClientCommands.argument("text", com.mojang.brigadier.arguments.StringArgumentType.greedyString()).executes(withKey(context -> {
								String error = net.parz.misc.DeathMessage.set(com.mojang.brigadier.arguments.StringArgumentType.getString(context, "text"));
								context.getSource().sendFeedback(net.minecraft.network.chat.Component.literal("[Parz] " + (error != null ? error
										: "Death message set. When a mob kills you, you see: ")
										).append(error != null ? net.minecraft.network.chat.Component.empty()
										: net.parz.misc.MobNames.withColorCodes(net.parz.misc.DeathMessage.text().replace("{mob}", "Mob"))));
								return error == null ? 1 : 0;
							}))))
					.then(ClientCommands.literal("mobname")
							.then(ClientCommands.literal("add").then(ClientCommands.argument("rule", com.mojang.brigadier.arguments.StringArgumentType.greedyString()).executes(withKey(context -> {
								String rule = com.mojang.brigadier.arguments.StringArgumentType.getString(context, "rule");
								int split = rule.indexOf('=');
								if (split < 0) {
									context.getSource().sendFeedback(net.minecraft.network.chat.Component.literal("[Parz] Use: /pz mobname add Old Name = New Name"));
									return 0;
								}
								String error = net.parz.misc.MobNames.put(rule.substring(0, split), rule.substring(split + 1));
								context.getSource().sendFeedback(net.minecraft.network.chat.Component.literal("[Parz] " + (error != null ? error
										: "\"" + rule.substring(0, split).trim() + "\" is now shown as \"" + rule.substring(split + 1).trim() + "\"")));
								return error == null ? 1 : 0;
							}))))
							.then(ClientCommands.literal("remove").then(ClientCommands.argument("name", com.mojang.brigadier.arguments.StringArgumentType.greedyString()).executes(withKey(context -> {
								boolean removed = net.parz.misc.MobNames.remove(com.mojang.brigadier.arguments.StringArgumentType.getString(context, "name"));
								context.getSource().sendFeedback(net.minecraft.network.chat.Component.literal("[Parz] " + (removed ? "Removed." : "There is no mob name like that.")));
								return removed ? 1 : 0;
							}))))
							.then(ClientCommands.literal("clear").executes(withKey(context -> {
								net.parz.misc.MobNames.clear();
								context.getSource().sendFeedback(net.minecraft.network.chat.Component.literal("[Parz] All mob names removed."));
								return 1;
							})))
							.then(ClientCommands.literal("list").executes(withKey(context -> {
								List<net.parz.misc.MobNames.Rule> rules = net.parz.misc.MobNames.list();
								context.getSource().sendFeedback(net.minecraft.network.chat.Component.literal("[Parz] " + (rules.isEmpty()
										? "No mob names yet. Add one: /pz mobname add Minos Inquisitor = Mini" : rules.size() + " mob name(s):")));
								for (net.parz.misc.MobNames.Rule rule : rules) {
									context.getSource().sendFeedback(net.minecraft.network.chat.Component.literal("[Parz] " + rule.from + " -> " + rule.to));
								}
								return 1;
							}))))
					.then(ClientCommands.literal("tab").executes(withKey(context -> {
						List<String> lines = net.parz.badge.PlayerBadge.dumpTab();
						try {
							java.nio.file.Files.write(net.parz.ParzPaths.file("parz-tab.txt"), lines);
						} catch (java.io.IOException ignored) {
							// the chat lines are enough
						}
						for (int i = 0; i < lines.size() && i < 20; i++) {
							context.getSource().sendFeedback(net.minecraft.network.chat.Component.literal("[Parz] " + lines.get(i)));
						}
						context.getSource().sendFeedback(net.minecraft.network.chat.Component.literal("[Parz] All " + lines.size()
								+ " lines are saved in config/parz/tab.txt"));
						return 1;
					})))
					.then(ClientCommands.literal("dungeon").executes(withKey(context -> {
							List<String> lines = new ArrayList<>(net.parz.dungeon.DungeonMap.debug(Minecraft.getInstance()));
							lines.addAll(net.parz.dungeon.DragonMarkers.debug(Minecraft.getInstance()));
							for (String line : lines) {
								context.getSource().sendFeedback(net.minecraft.network.chat.Component.literal("[Parz] " + line));
							}
							return 1;
						})))
						.then(ClientCommands.literal("debug")
							.executes(withKey(context -> debugCommand(context.getSource(), null)))
							.then(ClientCommands.literal("on").executes(withKey(context -> debugCommand(context.getSource(), true))))
							.then(ClientCommands.literal("off").executes(withKey(context -> debugCommand(context.getSource(), false)))))
					.then(ClientCommands.literal("nucleus")
							.executes(withKey(context -> {
								net.parz.hollows.NucleusSlot.test(false);
								return 1;
							}))
							.then(ClientCommands.literal("alloy").executes(withKey(context -> {
								net.parz.hollows.NucleusSlot.test(true);
								return 1;
							}))))
					.then(ClientCommands.literal("fishing")
							.executes(withKey(context -> {
								net.parz.fishing.FishingPuzzle.test("");
								return 1;
							}))
							.then(ClientCommands.literal("jawbus").executes(withKey(context -> {
								net.parz.fishing.FishingPuzzle.test("jawbus");
								return 1;
							})))
							.then(ClientCommands.literal("thunder").executes(withKey(context -> {
								net.parz.fishing.FishingPuzzle.test("thunder");
								return 1;
							})))
							.then(ClientCommands.literal("ragnarok").executes(withKey(context -> {
								net.parz.fishing.FishingPuzzle.test("ragnarok");
								return 1;
							}))))
					.then(ClientCommands.literal("customname")
							.executes(withKey(context -> {
								screenToOpen = net.parz.gui.NameScreen::new;
								return 1;
							}))
							.then(ClientCommands.literal("reset").executes(withKey(context -> {
								net.parz.badge.BadgeConfig.reset();
								context.getSource().sendFeedback(net.minecraft.network.chat.Component.literal("[Parz] Your name is back to the default.")
										.withStyle(net.minecraft.ChatFormatting.GREEN));
								return 1;
							})))
							.then(ClientCommands.literal("json").then(ClientCommands.argument("text", com.mojang.brigadier.arguments.StringArgumentType.greedyString()).executes(withKey(context -> {
								return nameJson(context.getSource(), com.mojang.brigadier.arguments.StringArgumentType.getString(context, "text"));
							})))))
					.then(ClientCommands.literal("custom")
							.executes(withKey(context -> {
								screenToOpen = net.parz.gui.ArmorScreen::new;
								return 1;
							}))
							.then(ClientCommands.literal("reset").executes(withKey(context -> {
								net.parz.armor.ArmorConfig.resetAll();
								context.getSource().sendFeedback(net.minecraft.network.chat.Component.literal("[Parz] All your armor pieces look normal again.")
										.withStyle(net.minecraft.ChatFormatting.GREEN));
								return 1;
							})))
							// greedy: a single word cannot contain the "#" of #RRGGBB
							.then(ClientCommands.argument("color", com.mojang.brigadier.arguments.StringArgumentType.greedyString()).executes(withKey(context -> {
								return armorColor(context.getSource(), com.mojang.brigadier.arguments.StringArgumentType.getString(context, "color"));
							}))))
					.then(ClientCommands.literal("pv")
							.executes(withKey(context -> openProfile(context.getSource(), net.minecraft.client.Minecraft.getInstance().getUser().getName())))
							.then(ClientCommands.argument("name", com.mojang.brigadier.arguments.StringArgumentType.word())
									.suggests((context, builder) -> {
										String typed = builder.getRemainingLowerCase();
										context.getSource().getOnlinePlayerNames().stream()
												.filter(name -> net.parz.pv.PvScreen.NAME.matcher(name).matches()
														&& name.toLowerCase(java.util.Locale.ROOT).startsWith(typed))
												.forEach(builder::suggest);
										return builder.buildFuture();
									})
									.executes(withKey(context -> openProfile(context.getSource(),
											com.mojang.brigadier.arguments.StringArgumentType.getString(context, "name"))))))
					// not behind the key: the owner can make a new one even if the old one is lost
					.then(ClientCommands.literal("newkey")
							.executes(context -> newKey(context.getSource(), false))
							.then(ClientCommands.literal("confirm").executes(context -> newKey(context.getSource(), true))))
					.then(ClientCommands.literal("key")
							.executes(context -> {
								if (License.unlocked()) {
									context.getSource().sendFeedback(net.parz.gui.LockScreen.unlockedMessage());
								} else {
									screenToOpen = net.parz.gui.LockScreen::new;
								}
								return 1;
							})
							.then(ClientCommands.argument("key", com.mojang.brigadier.arguments.StringArgumentType.greedyString())
									.executes(context -> enterKey(context.getSource(),
											com.mojang.brigadier.arguments.StringArgumentType.getString(context, "key")))))
					.then(ClientCommands.literal("help").executes(context -> {
							sendHelp(context.getSource());
							return 1;
						}))
						.then(ClientCommands.literal("dash").executes(withKey(context -> {
							screenToOpen = DashboardScreen::new;
							return 1;
						})))
						.then(ClientCommands.literal("update").executes(context -> {
							ModUpdater.run(context.getSource());
							return 1;
						})));
		});

		ClientTickEvents.END_CLIENT_TICK.register(Debug.tick("main tick", client -> {
			ModUpdater.tick(client);
			lockNotices(client);
			net.parz.misc.WindowTitle.tick(client);
			if (screenToOpen != null) {
				Screen screen = screenToOpen.get();
				screenToOpen = null;
				client.gui.setScreen(screen);
			}
		}));

		// everything (settings, skills, collections, HUD) is written when the game closes
		// or when you leave a server; the shutdown hook covers the cases the events miss
		ClientLifecycleEvents.CLIENT_STOPPING.register(client -> saveAll());
		ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> saveAll());
		Runtime.getRuntime().addShutdownHook(new Thread(ParzClient::saveAll, "parz-save"));

		LOGGER.info("Parz loaded - use /pz, /pz hud, /pz update and /pz dash");
	}

	/** A command that only works with the key: without it the screen for the key opens instead. */
	private static com.mojang.brigadier.Command<net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource> withKey(
			com.mojang.brigadier.Command<net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource> command) {
		return context -> {
			if (License.unlocked()) {
				return command.run(context);
			}
			screenToOpen = net.parz.gui.LockScreen::new;
			context.getSource().sendFeedback(net.minecraft.network.chat.Component.literal(
					"[Parz] Parz is locked. Get your key in our Discord with /newkey, then enter it here or use /pz key <key>.").withStyle(net.minecraft.ChatFormatting.RED));
			return 0;
		};
	}

	/** /pz key <key>: the answer comes after the registry was asked for the current key. */
	private static int enterKey(net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource source, String key) {
		License.enter(key).thenAccept(right -> Minecraft.getInstance().execute(() -> source.sendFeedback(right
				? net.parz.gui.LockScreen.unlockedMessage()
				: net.minecraft.network.chat.Component.literal("[Parz] This key is not right.")
						.withStyle(net.minecraft.ChatFormatting.RED))));
		return 1;
	}

	/** /pz newkey [confirm]: only for the owner of Parz; the new key is shown in the chat. */
	private static int newKey(net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource source, boolean confirmed) {
		if (!net.parz.license.KeyMaker.allowed()) {
			source.sendFeedback(net.minecraft.network.chat.Component.literal(
					"[Parz] Only " + net.parz.license.KeyMaker.owner() + " can make a new key.").withStyle(net.minecraft.ChatFormatting.RED));
			return 0;
		}
		if (!confirmed) {
			source.sendFeedback(net.minecraft.network.chat.Component.literal(
							"[Parz] A new key locks everyone who uses the old one, until they enter the new one. ")
					.withStyle(net.minecraft.ChatFormatting.YELLOW)
					.append(net.minecraft.network.chat.Component.literal("[Click to make a new key]").withStyle(style -> style
							.withColor(net.minecraft.ChatFormatting.RED)
							.withClickEvent(new net.minecraft.network.chat.ClickEvent.RunCommand("pz newkey confirm")))));
			return 1;
		}
		source.sendFeedback(net.minecraft.network.chat.Component.literal("[Parz] Making a new key ...")
				.withStyle(net.minecraft.ChatFormatting.GRAY));
		net.parz.license.KeyMaker.make().whenComplete((result, error) -> Minecraft.getInstance().execute(() -> {
			if (error != null) {
				LOGGER.warn("Could not make a new key", error);
				source.sendFeedback(net.minecraft.network.chat.Component.literal("[Parz] The new key could not be made.")
						.withStyle(net.minecraft.ChatFormatting.RED));
				return;
			}
			if (result.problem() != null) {
				source.sendFeedback(net.minecraft.network.chat.Component.literal("[Parz] " + result.problem())
						.withStyle(net.minecraft.ChatFormatting.RED));
			}
			if (result.key() == null) {
				return;
			}
			String key = result.key();
			source.sendFeedback(net.minecraft.network.chat.Component.literal("[Parz] New key: ")
					.withStyle(net.minecraft.ChatFormatting.GREEN)
					.append(net.minecraft.network.chat.Component.literal(key).withStyle(style -> style
							.withColor(net.minecraft.ChatFormatting.AQUA)
							.withClickEvent(new net.minecraft.network.chat.ClickEvent.CopyToClipboard(key))
							.withHoverEvent(new net.minecraft.network.chat.HoverEvent.ShowText(
									net.minecraft.network.chat.Component.literal("Click to copy")))))
					.append(net.minecraft.network.chat.Component.literal("  (click to copy)")
							.withStyle(net.minecraft.ChatFormatting.GRAY)));
			if (result.problem() == null) {
				source.sendFeedback(net.minecraft.network.chat.Component.literal(
								"[Parz] Save it. The old key stops working for everyone within a few minutes.")
						.withStyle(net.minecraft.ChatFormatting.GREEN));
			}
		}));
		return 1;
	}

	private static int ticksLocked = 0;

	/**
	 * Tells in the chat that the mod waits for its key: at once when a new key locks it (its open menus then close),
	 * and otherwise once, a few seconds after joining a world.
	 */
	private static void lockNotices(Minecraft client) {
		if (client.player == null) {
			return;
		}
		boolean replaced = License.takeReplaced();
		if (replaced) {
			ticksLocked = 101;
			Screen open = client.gui.screen();
			if (open != null && open.getClass().getName().startsWith("net.parz.") && !(open instanceof net.parz.gui.LockScreen)) {
				client.gui.setScreen(new net.parz.gui.LockScreen());
			}
		} else if (License.unlocked() || ticksLocked > 100 || ++ticksLocked != 100) {
			return;
		}
		client.player.sendSystemMessage(net.minecraft.network.chat.Component.literal(replaced || License.outdated()
						? "[Parz] Your key is not valid any more: Parz is locked until you enter a new one (/newkey in our Discord). " : "[Parz] Parz is locked. Get your key in our Discord with /newkey. ")
				.withStyle(net.minecraft.ChatFormatting.YELLOW)
				.append(net.minecraft.network.chat.Component.literal("[Click to enter your key]").withStyle(style -> style
						.withColor(net.minecraft.ChatFormatting.GREEN)
						.withClickEvent(new net.minecraft.network.chat.ClickEvent.RunCommand("pz key")))));
	}

	/** Every command with a short description; the command is clickable and runs when you click it. */
	private static final String[][] COMMANDS = {
			{"pz", "Opens the settings menu"},
			{"pz dash", "Opens the dashboard with your skills, collections and playtime (loaded from skyprizm.com)"},
			{"pz hud", "Move and resize the HUD elements (trackers, dungeon map, trophy frogs)"},
			{"pz dungeon", "Shows what the dungeon scanner sees right now (for bug reports)"},
			{"pz nucleus", "Shows the Nucleus slot machine as a test (add 'alloy' for the jackpot)"},
			{"pz fishing", "Shows the fishing loot memory as a test (add jawbus, thunder or ragnarok)"},
			{"pz customname", "Choose how your name looks to other Parz users (menu, or /pz customname json <json>)"},
			{"pz custom", "Menu for single armor pieces (head and colors other Parz users see; /pz custom #RRGGBB for the worn ones, reset clears all) and your items (name, model, glint); other Parz users see both"},
			{"pz pv", "Profile viewer with the data of skyprizm.com: yours, or /pz pv <name> for another player"},
			{"pz key", "Unlocks Parz with your key (/pz key <key>); the key is saved"},
			{"pz update", "Installs the newest Parz version from GitHub"},
			{"pz help", "Shows this list"}
	};

	/** /pz pv [name]: the SkyBlock profile of a player (yourself without a name). */
	private static int openProfile(net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource source, String name) {
		if (!net.parz.pv.PvScreen.NAME.matcher(name).matches()) {
			source.sendFeedback(net.minecraft.network.chat.Component.literal("[Parz] \"" + name + "\" is not a Minecraft name.")
					.withStyle(net.minecraft.ChatFormatting.RED));
			return 0;
		}
		screenToOpen = () -> new net.parz.pv.PvScreen(name);
		return 1;
	}

	/** /pz debug [on|off]: only for the developer account. */
	private static int debugCommand(net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource source, Boolean on) {
		if (!Debug.allowed()) {
			source.sendFeedback(net.minecraft.network.chat.Component.literal("[Parz] /pz debug is only for the developer.")
					.withStyle(net.minecraft.ChatFormatting.RED));
			return 0;
		}
		if (on != null) {
			Debug.set(on);
		}
		source.sendFeedback(net.minecraft.network.chat.Component.literal("[Parz] Debug mode is " + (Debug.isOn() ? "ON" : "OFF")
				+ (on == null ? " (use /pz debug on or /pz debug off)" : ""))
				.withStyle(Debug.isOn() ? net.minecraft.ChatFormatting.GREEN : net.minecraft.ChatFormatting.GRAY));
		return 1;
	}

	/** /pz customname json <text component>: your name from a JSON text. */
	private static int nameJson(net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource source, String text) {
		net.parz.badge.BadgeConfig.Data data = new net.parz.badge.BadgeConfig.Data();
		data.json = true;
		data.jsonText = text;
		try {
			net.parz.badge.BadgeConfig.apply(data);
		} catch (IllegalArgumentException e) {
			source.sendFeedback(net.minecraft.network.chat.Component.literal("[Parz] " + e.getMessage())
					.withStyle(net.minecraft.ChatFormatting.RED));
			return 0;
		}
		source.sendFeedback(net.minecraft.network.chat.Component.literal("[Parz] Saved. Your name now looks like this: ")
				.withStyle(net.minecraft.ChatFormatting.GREEN)
				.append(net.parz.badge.BadgeFormat.render(net.parz.badge.BadgeConfig.runs(),
						net.minecraft.client.Minecraft.getInstance().getUser().getName())));
		return 1;
	}

	/** /pz custom <#RRGGBB>: one color for the chestplate, leggings and boots you wear, seen by other Parz users. */
	private static int armorColor(net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource source, String text) {
		int rgb;
		try {
			rgb = net.parz.gui.ArmorScreen.parseColor(text);
		} catch (IllegalArgumentException e) {
			source.sendFeedback(net.minecraft.network.chat.Component.literal("[Parz] " + e.getMessage())
					.withStyle(net.minecraft.ChatFormatting.RED));
			return 0;
		}
		java.util.List<String> pieces = net.parz.armor.ArmorConfig.chooseWornColors(rgb);
		if (pieces.isEmpty()) {
			source.sendFeedback(net.minecraft.network.chat.Component.literal("[Parz] Put on the chestplate, leggings or boots you want to color first.")
					.withStyle(net.minecraft.ChatFormatting.RED));
			return 0;
		}
		source.sendFeedback(net.minecraft.network.chat.Component.literal("[Parz] Saved this color for " + String.join(", ", pieces)
						+ ". Other Parz users see it too. Use /pz custom for the menu.")
				.withStyle(net.minecraft.ChatFormatting.GREEN));
		return 1;
	}

	private static void sendHelp(net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource source) {
		source.sendFeedback(net.minecraft.network.chat.Component.literal("[Parz] Commands (click one to run it):")
				.withStyle(net.minecraft.ChatFormatting.GOLD));
		if (!License.unlocked()) {
			source.sendFeedback(net.minecraft.network.chat.Component.literal(
					"Parz is locked: until you enter your key, only /pz key, /pz help and /pz update work.")
					.withStyle(net.minecraft.ChatFormatting.YELLOW));
		}
		java.util.List<String[]> shown = new java.util.ArrayList<>(java.util.Arrays.asList(COMMANDS));
		if (net.parz.license.KeyMaker.allowed()) {
			shown.add(new String[]{"pz newkey", "Owner: makes a new key and shows it; the old one stops working for everyone"});
		}
		if (Debug.allowed()) {
			shown.add(new String[]{"pz debug", "Developer: shows everything Parz does in the chat (/pz debug on | off)"});
		}
		for (String[] entry : shown) {
			String command = entry[0];
			net.minecraft.network.chat.Component line = net.minecraft.network.chat.Component.literal("/" + command)
					.withStyle(style -> style
							.withColor(net.minecraft.ChatFormatting.AQUA)
							.withClickEvent(new net.minecraft.network.chat.ClickEvent.RunCommand(command))
							.withHoverEvent(new net.minecraft.network.chat.HoverEvent.ShowText(
									net.minecraft.network.chat.Component.literal("Click to run /" + command))))
					.append(net.minecraft.network.chat.Component.literal("  -  " + entry[1])
							.withStyle(net.minecraft.ChatFormatting.GRAY));
			source.sendFeedback(line);
		}
	}

	/** Writes the settings and the dashboard data (skills, collections, playtime, HUD) to disk. */
	public static synchronized void saveAll() {
		try {
			ParzConfig.save();
			DashboardData.saveBlocking();
		} catch (Exception e) {
			LOGGER.error("Could not save Parz data", e);
		}
	}
}
