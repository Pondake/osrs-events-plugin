package com.osrsevents;

import com.google.gson.Gson;
import com.google.inject.Provides;
import java.io.IOException;
import java.time.Instant;
import java.util.Collection;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.List;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.Collectors;
import javax.inject.Inject;
import lombok.extern.slf4j.Slf4j;
import net.runelite.api.ChatMessageType;
import net.runelite.api.Client;
import net.runelite.api.GameState;
import net.runelite.api.InventoryID;
import net.runelite.api.Item;
import net.runelite.api.ItemContainer;
import net.runelite.api.MenuAction;
import net.runelite.api.NPC;
import net.runelite.api.Player;
import net.runelite.api.Point;
import net.runelite.api.events.ChatMessage;
import net.runelite.api.events.GameStateChanged;
import net.runelite.api.events.GameTick;
import net.runelite.api.events.ItemContainerChanged;
import net.runelite.api.events.PostMenuSort;
import net.runelite.api.gameval.InterfaceID;
import net.runelite.api.widgets.Widget;
import net.runelite.client.callback.ClientThread;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.Graphics2D;
import net.runelite.client.chat.ChatColorType;
import net.runelite.client.chat.ChatMessageBuilder;
import net.runelite.client.chat.ChatMessageManager;
import net.runelite.client.chat.QueuedMessage;
import net.runelite.client.config.ConfigManager;
import net.runelite.client.config.RuneLiteConfig;
import net.runelite.client.eventbus.EventBus;
import net.runelite.client.eventbus.Subscribe;
import net.runelite.client.events.ConfigChanged;
import net.runelite.client.events.NpcLootReceived;
import net.runelite.client.events.OverlayMenuClicked;
import net.runelite.client.game.ItemManager;
import net.runelite.client.game.ItemStack;
import net.runelite.client.plugins.Plugin;
import net.runelite.client.plugins.PluginDescriptor;
import net.runelite.client.plugins.loottracker.LootReceived;
import net.runelite.client.ui.ClientToolbar;
import net.runelite.client.ui.ColorScheme;
import net.runelite.client.ui.NavigationButton;
import net.runelite.client.ui.overlay.Overlay;
import net.runelite.client.ui.overlay.OverlayMenuEntry;
import net.runelite.client.util.ColorUtil;
import net.runelite.client.util.ImageUtil;
import net.runelite.client.util.LinkBrowser;
import net.runelite.client.util.Text;
import net.runelite.http.api.loottracker.LootRecordType;

@Slf4j
@PluginDescriptor(
	name = "OSRS Events",
	internalName = "osrs-events-companion",
	description = "Auto-completes event tasks on osrs-events.com",
	tags = {"bingo", "clan", "events"}
)
public class OsrsEventsPlugin extends Plugin
{
	private static final String COLLECTION_LOG_PREFIX = "New item added to your collection log:";
	private static final int MAX_CONTEXT_ITEMS = 40;
	/** RuneLite keeps whether a plugin is on under its lowercased class name. */
	private static final String LOOT_TRACKER_KEY = "loottrackerplugin";
	/** The settings that change the connection: a change reconnects and says so in chat. */
	private static final Set<String> CONNECTION_KEYS = Set.of("enabled", "token", "serverUrl", "addAlts");
	private static final String LOOT_TRACKER_OFF = "The Loot Tracker plugin is off, so loot from chests, minigames and pickpockets is not seen. Turn it on to have it count.";

	/**
	 * No colours of our own. A fixed colour cannot be readable on both an
	 * opaque black chatbox and a transparent one over a bright world, so every
	 * part of a line uses the player's own chat colours, which RuneLite already
	 * keeps in two variants for exactly that reason. Only the accent is ours,
	 * and it is a setting so it can be tuned against a real chatbox.
	 */
	/** Client ticks (20ms) without mouse or keyboard before the refresh backs off. */
	private static final int IDLE_CLIENT_TICKS = 15_000;
	private static final int IDLE_REFRESH_SECONDS = 600;
	private static final int PENDING_REFRESH_SECONDS = 15;
	private static final int RETRY_TICKS = 10;
	/** Once a minute, and only while a report is waiting. */
	private static final int EXPIRE_TICKS = 100;
	/** The follower or the inventory item shows up a tick or two after the pet message. */
	private static final int PET_WAIT_TICKS = 5;

	@Inject
	private Client client;

	@Inject
	private ClientThread clientThread;

	@Inject
	private OsrsEventsConfig config;

	@Inject
	private OsrsEventsApi api;

	@Inject
	private ItemManager itemManager;

	@Inject
	private ChatMessageManager chatMessageManager;

	@Inject
	private ConfigManager configManager;

	@Inject
	private ClientToolbar clientToolbar;

	@Inject
	private EventBus eventBus;

	@Inject
	private Gson gson;

	private OsrsEventsPanel panel;
	private NavigationButton navButton;

	private volatile Set<String> watch = Collections.emptySet();
	private final Outbox outbox = new Outbox();
	private volatile OutboxStore outboxStore = new OutboxStore(null, null);
	/** The server the outbox was last loaded for. */
	private volatile String loadedFor;
	private final AtomicBoolean sending = new AtomicBoolean();
	private volatile boolean rejected;
	/** The OSRS characters on the site account, main first, from the last answer. Empty until known or when the account has none. */
	private volatile List<ApiModels.OsrsCharacter> characters = Collections.emptyList();
	/** The character POST /identity was already sent for since the last login, so a refresh does not repeat it. */
	private volatile String identitySentFor;
	/** Why /identity did not add that character: disabled, limit, taken, or null. */
	private volatile String notAddedReason;
	private int ticks;
	private int retryTicks;
	private int expireTicks;
	private final Map<String, Integer> killCounts = new HashMap<>();
	private final Map<String, Integer> killCountTicks = new HashMap<>();
	private final Map<String, Integer> activityTicks = new HashMap<>();
	private final Map<String, Integer> activityCounts = new HashMap<>();
	private boolean loginPending = true;
	/** Logged in, waiting for the local player's name before the first request. */
	private boolean connectPending;
	private final Set<String> seenVerdicts = new HashSet<>();
	private boolean verdictsSeeded;
	/** A claim waits for a host, so the next answer is worth asking for sooner. */
	private volatile boolean claimPending;
	/** What was last said about rolling on each board (turn and whether it is allowed), by event id. Null until the first answer. */
	private volatile Map<String, String> announcedRolls;
	private PetMessage petPending;
	private int petTick;
	private Map<Integer, Integer> inventory = Collections.emptyMap();
	private List<Integer> inventoryAdded = Collections.emptyList();
	private int inventoryAddedTick = -1;
	/** Whether a line with one of our links was sent to chat; until then there is nothing to look for under the mouse. */
	private volatile boolean linkInChat;
	/** The board each "you may roll" line opens, by the line as the chatbox shows it. */
	private final Map<String, String> boardLinks = new ConcurrentHashMap<>();

	@Override
	protected void startUp()
	{
		panel = new OsrsEventsPanel(this::refreshNow, this::openPluginCode, () -> retryHeld(true));
		navButton = NavigationButton.builder()
			.tooltip("OSRS Events")
			.icon(ImageUtil.loadImageResource(getClass(), "panel.png"))
			.priority(10)
			.panel(panel)
			.build();
		if (config.showPanel())
		{
			clientToolbar.addNavigation(navButton);
		}
		showStatus();
		openOutboxStore();

		if (client.getGameState() == GameState.LOGGED_IN)
		{
			loginPending = false;
			connectPending = true;
		}
	}

	@Override
	protected void shutDown()
	{
		clientToolbar.removeNavigation(navButton);
		watch = Collections.emptySet();
		outbox.clear();
		loadedFor = null;
		outboxStore.close();
		seenVerdicts.clear();
		killCounts.clear();
		killCountTicks.clear();
		activityTicks.clear();
		activityCounts.clear();
		verdictsSeeded = false;
		announcedRolls = null;
		claimPending = false;
		boardLinks.clear();
		petPending = null;
		inventory = Collections.emptyMap();
		inventoryAdded = Collections.emptyList();
		rejected = false;
		characters = Collections.emptyList();
		identitySentFor = null;
		notAddedReason = null;
		linkInChat = false;
	}

	@Subscribe
	public void onConfigChanged(ConfigChanged event)
	{
		if (RuneLiteConfig.GROUP_NAME.equals(event.getGroup()) && LOOT_TRACKER_KEY.equals(event.getKey()))
		{
			if (lootTrackerOff())
			{
				chat(LOOT_TRACKER_OFF);
			}
			return;
		}

		if (!OsrsEventsConfig.GROUP.equals(event.getGroup()))
		{
			return;
		}

		if ("checkConnection".equals(event.getKey()))
		{
			if ("true".equals(event.getNewValue()))
			{
				configManager.setConfiguration(OsrsEventsConfig.GROUP, "checkConnection", false);
				checkConnection();
			}
			return;
		}

		if ("showPanel".equals(event.getKey()))
		{
			if (config.showPanel())
			{
				clientToolbar.addNavigation(navButton);
			}
			else
			{
				clientToolbar.removeNavigation(navButton);
			}
			return;
		}

		// Chat toggles, colours and the refresh interval are read when used;
		// only these change who the plugin talks to, or as whom.
		if (!CONNECTION_KEYS.contains(event.getKey()))
		{
			return;
		}

		rejected = false;
		watch = Collections.emptySet();
		characters = Collections.emptyList();
		identitySentFor = null;
		notAddedReason = null;
		outbox.parkAll();
		loadSavedReports();
		showStatus();
		refreshWatch(config.chatStatus());
	}

	/** The panel's Refresh button: also tries again after the site refused, and shows the result there. */
	private void refreshNow()
	{
		rejected = false;
		refreshWatch(false);
	}

	/** The config tick box: try again now, and say the result in chat. */
	private void checkConnection()
	{
		rejected = false;
		if (!config.enabled())
		{
			chat("Turn on Send completions first.");
		}
		showStatus();
		refreshWatch(true);
	}

	/** The server's name, or nothing for the real site: only another one is worth a line. */
	private String serverLabel()
	{
		String host = config.serverUrl().trim().replaceFirst("^https?://", "").replaceFirst("/+$", "");
		return "osrs-events.com".equals(host) ? "" : host;
	}

	/** What the panel can say before the server has answered. */
	private void showStatus()
	{
		if (!config.enabled())
		{
			panel.setStatus(OsrsEventsPanel.State.SETUP, "Not sending", "Turn on Send completions in the plugin settings.");
		}
		else if (!api.isConfigured())
		{
			String url = SiteLink.PLUGIN_CODE.url(config.serverUrl());
			if (url == null)
			{
				panel.setStatus(OsrsEventsPanel.State.ERROR, "Server address is wrong", "Check the Server in the plugin settings. It must start with https://.");
			}
			else
			{
				panel.setStatus(OsrsEventsPanel.State.SETUP, "No plugin code yet", "Create one on the site, then paste it in the settings that open here.", "Create a plugin code", url);
			}
		}
		else if (client.getGameState() != GameState.LOGGED_IN)
		{
			panel.setStatus(OsrsEventsPanel.State.WAITING, "Not connected yet", "Log in to the game to connect.");
		}
		else
		{
			panel.setStatus(OsrsEventsPanel.State.WAITING, "Connecting…", "");
		}
	}

	@Subscribe
	public void onGameStateChanged(GameStateChanged event)
	{
		GameState state = event.getGameState();
		if (state == GameState.LOGIN_SCREEN || state == GameState.HOPPING)
		{
			loginPending = true;
			// The next login may be another character.
			identitySentFor = null;
			notAddedReason = null;
			if (state == GameState.LOGIN_SCREEN)
			{
				connectPending = false;
				panel.setCharacter("Not logged in", "");
				showStatus();
			}
		}
		// Loading screens also end in LOGGED_IN; only the first one after a login announces.
		else if (state == GameState.LOGGED_IN && loginPending)
		{
			loginPending = false;
			connectPending = true;
		}
	}

	@Subscribe
	public void onGameTick(GameTick tick)
	{
		// The login announces once the character is known: before that the
		// panel and chat would say "not logged in" to somebody who is.
		Player local = client.getLocalPlayer();
		if (connectPending && local != null && local.getName() != null)
		{
			connectPending = false;
			ticks = 0;
			refreshWatch(config.chatStatus());
			if (config.chatStatus() && lootTrackerOff())
			{
				chat(LOOT_TRACKER_OFF);
			}
		}

		resolvePet();

		ticks++;
		if (ticks >= refreshEveryTicks())
		{
			ticks = 0;
			refreshWatch(false);
		}
		if (++retryTicks >= RETRY_TICKS)
		{
			retryTicks = 0;
			sendNext();
		}
		if (++expireTicks >= EXPIRE_TICKS)
		{
			expireTicks = 0;
			if (outbox.any())
			{
				expireOutbox();
			}
		}
	}

	/**
	 * LootReceived only comes from the Loot Tracker. It is on by default, so
	 * only an explicit "false" means the player turned it off.
	 */
	private boolean lootTrackerOff()
	{
		return "false".equals(configManager.getConfiguration(RuneLiteConfig.GROUP_NAME, LOOT_TRACKER_KEY));
	}

	/** A game tick is 0.6s; an idle player asks far less often. */
	private int refreshEveryTicks()
	{
		boolean idle = client.getMouseIdleTicks() > IDLE_CLIENT_TICKS && client.getKeyboardIdleTicks() > IDLE_CLIENT_TICKS;
		int seconds = idle ? IDLE_REFRESH_SECONDS
			: claimPending ? PENDING_REFRESH_SECONDS
			: Math.min(Math.max(config.refreshSeconds(), PENDING_REFRESH_SECONDS), IDLE_REFRESH_SECONDS);

		return (int) Math.ceil(seconds / 0.6);
	}

	@Subscribe
	public void onNpcLootReceived(NpcLootReceived event)
	{
		NPC npc = event.getNpc();
		ApiModels.Context context = context("npc_kill", npc, event.getItems());

		if (npc != null)
		{
			report("npc_kill", npc.getName(), 1, context);
		}
		reportItems(event.getItems(), context);
	}

	@Subscribe
	public void onLootReceived(LootReceived event)
	{
		// NPC loot already arrives through NpcLootReceived; players are never a source.
		if (event.getType() == LootRecordType.NPC || event.getType() == LootRecordType.PLAYER)
		{
			return;
		}
		String source = event.getName();
		ApiModels.Context context = context("loot", null, event.getItems());
		context.npcName = source;
		context.killCount = killCountFor(String.valueOf(source));

		// The source is a claimable thing in its own right, the same way an
		// NPC is. RuneLite names these events after what was done — the loot
		// tracker's "Herbiboar", "Barrows", "Guardians of the Rift" — so a
		// square asking for the activity rather than one of its drops has
		// something to match. A name nothing watches is dropped anyway.
		report("npc_kill", source, 1, context);

		reportItems(event.getItems(), context);
	}

	@Subscribe
	public void onChatMessage(ChatMessage event)
	{
		if (event.getType() != ChatMessageType.GAMEMESSAGE)
		{
			return;
		}

		String message = event.getMessage().replaceAll("<[^>]*>", "");

		KillCount.Parsed killCount = KillCount.parse(message);
		if (killCount != null)
		{
			killCounts.put(NameMatcher.normalize(killCount.name), killCount.count);
			killCountTicks.put(NameMatcher.normalize(killCount.name), client.getTickCount());

			// The only signal a minigame gives: Tempoross and friends drop no loot on
			// the kill itself, so without this nothing would ever claim their square.
			ApiModels.Context context = context("kill_count", null, null);
			context.npcName = killCount.name;
			context.killCount = killCount.count;
			report("npc_kill", killCount.name, 1, context);
			return;
		}

		String victim = PlayerKill.parse(message);
		if (victim != null)
		{
			// The line alone could be an NPC's; somebody of that name standing here makes it a player.
			if (isPlayerNearby(victim))
			{
				report("player_kill", PlayerKill.TASK, 1, context("player_kill", null, null));
			}
			return;
		}

		PetMessage pet = PetMessage.parse(message);
		if (pet != null)
		{
			petPending = pet;
			petTick = client.getTickCount();
			resolvePet();
			return;
		}

		if (message.startsWith(COLLECTION_LOG_PREFIX))
		{
			report("item", message.substring(COLLECTION_LOG_PREFIX.length()).trim(), 1, context("collection_log", null, null));
		}
	}

	@Subscribe
	public void onItemContainerChanged(ItemContainerChanged event)
	{
		if (event.getContainerId() != InventoryID.INVENTORY.getId())
		{
			return;
		}

		Map<Integer, Integer> now = count(event.getItemContainer());
		List<Integer> added = now.keySet().stream()
			.filter(id -> now.get(id) > inventory.getOrDefault(id, 0))
			.collect(Collectors.toList());
		inventory = now;

		if (!added.isEmpty())
		{
			inventoryAdded = added;
			inventoryAddedTick = client.getTickCount();
			resolvePet();
		}
	}

	private static Map<Integer, Integer> count(ItemContainer container)
	{
		Map<Integer, Integer> counts = new HashMap<>();
		if (container != null)
		{
			for (Item item : container.getItems())
			{
				if (item.getId() > 0)
				{
					counts.merge(item.getId(), Math.max(item.getQuantity(), 1), Integer::sum);
				}
			}
		}
		return counts;
	}

	private boolean isPlayerNearby(String name)
	{
		String wanted = NameMatcher.normalize(name.replace('\u00A0', ' '));
		for (Player player : client.getTopLevelWorldView().players())
		{
			if (player != null && player != client.getLocalPlayer() && player.getName() != null
				&& NameMatcher.normalize(player.getName().replace('\u00A0', ' ')).equals(wanted))
			{
				return true;
			}
		}
		return false;
	}

	/**
	 * Names the pet a pet message announced. A pet that follows is the new
	 * follower; one that went into the backpack is the one item that just
	 * arrived there, and nothing is reported when that is not one item.
	 * Reported under its own source, so the server can tell it apart from the
	 * collection log line that may announce the same pet.
	 */
	private void resolvePet()
	{
		if (petPending == null)
		{
			return;
		}

		String name = null;
		if (petPending == PetMessage.FOLLOWER)
		{
			NPC follower = client.getFollower();
			name = follower == null ? null : follower.getName();
		}
		else if (inventoryAddedTick >= petTick && inventoryAdded.size() == 1)
		{
			name = itemManager.getItemComposition(inventoryAdded.get(0)).getName();
		}

		if (name != null)
		{
			petPending = null;
			report("item", name, 1, context("pet", null, null));
		}
		else if (client.getTickCount() - petTick > PET_WAIT_TICKS)
		{
			petPending = null;
		}
	}

	private void reportItems(Collection<ItemStack> items, ApiModels.Context context)
	{
		Map<String, Integer> byName = new LinkedHashMap<>();
		for (ItemStack item : items)
		{
			String name = itemManager.getItemComposition(item.getId()).getName();
			byName.merge(name, item.getQuantity(), Integer::sum);
		}
		byName.forEach((name, quantity) -> report("item", name, quantity, context));
	}

	/**
	 * What a host can judge a claim by: what died, its level, the killcount,
	 * everything else that dropped with it, and the region. Never chat, other
	 * players or exact coordinates.
	 */
	private ApiModels.Context context(String source, NPC npc, Collection<ItemStack> items)
	{
		ApiModels.Context context = new ApiModels.Context();
		context.source = source;

		if (npc != null)
		{
			context.npcId = npc.getId();
			context.npcName = npc.getName();
			context.npcLevel = npc.getCombatLevel();
			context.killCount = killCountFor(npc.getName());
		}

		Player local = client.getLocalPlayer();
		if (local != null && local.getWorldLocation() != null)
		{
			context.regionId = local.getWorldLocation().getRegionID();
		}

		if (items != null)
		{
			context.items = items.stream()
				.limit(MAX_CONTEXT_ITEMS)
				.map(item -> new ApiModels.Item(item.getId(), itemManager.getItemComposition(item.getId()).getName(), Math.max(item.getQuantity(), 1)))
				.collect(Collectors.toList());
		}

		return context;
	}

	/**
	 * The kill count belonging to this event, or null.
	 *
	 * Only a count from the same tick counts as belonging to it. The message
	 * and the loot arrive together, and an older one is the *previous* kill —
	 * attaching it would hand the server a number it has already counted, and
	 * a square asking for five kills would sit still on the second. RuneLite
	 * expires the same association on the same rule.
	 */
	private Integer killCountFor(String name)
	{
		String key = NameMatcher.normalize(name);

		return Integer.valueOf(client.getTickCount()).equals(killCountTicks.get(key)) ? killCounts.get(key) : null;
	}

	/**
	 * Whether this activity has already been reported for the thing that just
	 * happened. One thing done is one report, and two of them do not walk a
	 * counted square two steps.
	 *
	 * The same activity reaches us by two roads and they do not arrive
	 * together:
	 *
	 * - A Herbiboar harvest raises a loot event and a "Your herbiboar harvest
	 *   count is:" message in the **same tick**.
	 * - A Guardians of the Rift game announces the closed rift when the game
	 *   ends, and the reward chest is searched **minutes later** — same
	 *   activity, far apart, so a tick is no help.
	 *
	 * So a report is suppressed when it repeats the tick, or when it repeats
	 * a kill count already reported for that name. The counter moving is what
	 * says another one was done; a second road to the same number is the same
	 * event arriving twice.
	 *
	 * An activity with no counter at all keeps working: nothing to repeat, so
	 * only the tick rule applies.
	 *
	 * Items are deliberately not covered. Two kills in one tick really are two
	 * drops, and dropping the second would lose a report that counts.
	 */
	private boolean reportedAlready(String name)
	{
		String key = NameMatcher.normalize(name);
		int tick = client.getTickCount();
		Integer count = killCounts.get(key);

		boolean sameTick = Integer.valueOf(tick).equals(activityTicks.get(key));
		boolean sameCount = count != null && count.equals(activityCounts.get(key));

		if (sameTick || sameCount)
		{
			return true;
		}

		activityTicks.put(key, tick);
		activityCounts.put(key, count);

		return false;
	}

	private void report(String kind, String name, int quantity, ApiModels.Context context)
	{
		if (!config.enabled() || rejected || !api.isConfigured() || name == null || !watch.contains(NameMatcher.normalize(name)))
		{
			return;
		}

		if (!EventWorld.counts(client.getWorldType()))
		{
			return;
		}

		if ("npc_kill".equals(kind) && reportedAlready(name))
		{
			return;
		}

		Player local = client.getLocalPlayer();
		if (local == null || local.getName() == null)
		{
			return;
		}

		// The server refuses a character that is not on the account, so it is not worth a request per drop.
		if (!isAccountCharacter(local.getName(), characters))
		{
			return;
		}

		Instant now = Instant.now();
		Outbox.Pending pending = new Outbox.Pending(new ApiModels.Completion(
			UUID.randomUUID().toString(),
			kind,
			name,
			Math.max(quantity, 1),
			local.getName(),
			now.toString(),
			context
		), OsrsEventsApi.serverKey(config.serverUrl()));
		outbox.add(pending);
		outboxStore.save(pending);
		sendNext();
	}

	/** With announce, the result goes to chat: this is the connection check. */
	private void refreshWatch(boolean announce)
	{
		if (!config.enabled() || rejected)
		{
			panel.refreshed(false);
			return;
		}

		if (!api.isConfigured())
		{
			panel.refreshed(false);
			if (announce)
			{
				chat(notConfigured());
			}
			return;
		}

		api.fetchEvents((status, body) ->
		{
			panel.refreshed(status == 200);
			if (status == 200)
			{
				ApiModels.EventsResponse events = api.parse(body, ApiModels.EventsResponse.class);
				watch = events == null || events.watch == null ? Collections.emptySet() : new HashSet<>(events.watch);
				characters = charactersOf(events);
				outbox.adopt(pending -> canSend(pending, OsrsEventsApi.serverKey(config.serverUrl()), characters));
				claimPending = events != null && events.events != null
					&& events.events.stream().anyMatch(event -> event.standing != null && event.standing.pending > 0);
				log.debug("osrs-events watching {} names", watch.size());
				panel.setStatus(OsrsEventsPanel.State.OK, "Connected", serverLabel());
				if (outbox.held() > 0)
				{
					retryHeld(false);
				}
				panel.setEvents(events == null ? null : events.events, events == null ? null : events.otherEvents);
				panel.setRaces(events == null ? null : events.races, events == null ? null : events.otherEvents);
				if (events != null)
				{
					announceVerdicts(events.reviews);
					announceRolls(events.events);
					identify(events, announce);
				}
				return;
			}

			if (status == 401 || status == 404)
			{
				stop(status);
			}

			panel.setEvents(null, null);
			panel.setRaces(null, null);
			if (status != 401)
			{
				panel.setStatus(OsrsEventsPanel.State.ERROR, "Not connected",
					status == 404 ? "The plugin is switched off on " + config.serverUrl().trim() + "."
						: status == -1 ? "No answer from " + config.serverUrl().trim() + "."
						: "The server answered " + status + ".");
			}

			if (announce)
			{
				if (status == 404)
				{
					chat("The plugin is switched off on " + config.serverUrl().trim() + ".");
				}
				else if (status == -1)
				{
					chat("No answer from " + config.serverUrl().trim() + ". Is the server running?");
				}
				else if (status != 401)
				{
					chat("The server answered " + status + ".");
				}
			}
		});
	}

	/** The first list after a start is only remembered: old verdicts are not news. */
	private void announceVerdicts(List<ApiModels.Verdict> reviews)
	{
		if (reviews == null)
		{
			return;
		}

		for (ApiModels.Verdict verdict : reviews)
		{
			if (verdict.id == null || !seenVerdicts.add(verdict.id) || !verdictsSeeded)
			{
				continue;
			}

			boolean approved = "APPROVED".equals(verdict.status);
			panel.addRecent(verdict.label == null ? "Your claim" : verdict.label, String.valueOf(verdict.eventTitle),
				approved ? "Approved" : "Rejected", approved ? ColorScheme.PROGRESS_COMPLETE_COLOR : ColorScheme.PROGRESS_ERROR_COLOR);
			if (!config.chatVerdicts())
			{
				continue;
			}

			chat(line()
				.append(config.accent(), verdict.label == null ? "Your claim" : verdict.label)
				.append(ChatColorType.NORMAL).append(" in ")
				.append(config.accent(), String.valueOf(verdict.eventTitle))
				.append(ChatColorType.NORMAL).append(" was ")
				.append(approved ? config.approvedColour() : config.rejectedColour(), approved ? "approved" : "rejected"));
		}

		verdictsSeeded = true;
	}

	/** The first list after a start is only remembered, like the verdicts: the news is what changed. */
	private void announceRolls(List<ApiModels.EventInfo> events)
	{
		Map<String, String> before = announcedRolls;
		Map<String, String> now = before == null ? new HashMap<>() : new HashMap<>(before);
		for (ApiModels.EventInfo event : newRolls(events, now))
		{
			if (before != null && config.chatClaims())
			{
				announceRoll(event);
			}
		}
		announcedRolls = now;
	}

	/** The events whose turn, or whether it may be rolled, is not in `announced` yet. It is then added. */
	static List<ApiModels.EventInfo> newRolls(List<ApiModels.EventInfo> events, Map<String, String> announced)
	{
		if (events == null)
		{
			return Collections.emptyList();
		}

		return events.stream()
			.filter(event -> event.roll != null && event.id != null)
			.filter(event ->
			{
				String state = event.roll.turn + ":" + event.roll.allowed;
				return !state.equals(announced.put(event.id, state));
			})
			.collect(Collectors.toList());
	}

	private void announceRoll(ApiModels.EventInfo event)
	{
		if (!event.roll.allowed)
		{
			chat(line()
				.append(ChatColorType.NORMAL).append(event.roll.team ? "Your team has no rolls left today in " : "You have no rolls left today in ")
				.append(config.accent(), String.valueOf(event.title))
				.append(ChatColorType.NORMAL).append(". The next roll is after 00:00 UTC."));
			return;
		}

		ChatMessageBuilder message = line()
			.append(ChatColorType.NORMAL).append(event.roll.team ? "Your team may roll the dice in " : "You may roll the dice in ")
			.append(config.accent(), String.valueOf(event.title))
			.append(ChatColorType.NORMAL).append(".");

		if (event.url != null && OsrsEventsApi.baseUrl(event.url) != null)
		{
			message.append(" ").append(config.accent(), "Click here to open the board.");
			boardLinks.put(Text.removeTags(message.build()), event.url);
			linkInChat = true;
		}

		chat(message);
	}

	/**
	 * Tell the site which character this client is signed in as, then say so in chat.
	 *
	 * Anybody can type somebody else's name on the site, and nothing there
	 * can tell the difference. This is the one thing a game client knows that
	 * a web form does not, so the site asks for it: a name nobody has ever
	 * played from a client does not get its claims approved automatically.
	 *
	 * A character that is not on the account is sent too: with "Add new
	 * characters as alts" on, the site adds it as an alt, and otherwise its
	 * answer says why not. Sent once per login per character; a proven
	 * character on the account needs nothing.
	 */
	private void identify(ApiModels.EventsResponse events, boolean announce)
	{
		clientThread.invokeLater(() ->
		{
			Player local = client.getLocalPlayer();
			String character = local == null ? null : local.getName();
			ApiModels.OsrsCharacter known = findCharacter(character, characters);
			String sentFor = identitySentFor;

			if (character == null || (known != null && known.proven) || (sentFor != null && sameRsn(character, sentFor)))
			{
				connected(events, character, null, false, announce);
				return;
			}

			identitySentFor = character;
			api.postIdentity(new ApiModels.Identity(character, config.addAlts()), (status, body) ->
			{
				ApiModels.IdentityResponse identity = status == 200 ? api.parse(body, ApiModels.IdentityResponse.class) : null;
				if (identity != null && identity.characters != null)
				{
					characters = identity.characters;
				}
				notAddedReason = identity == null ? null : identity.reason;
				connected(events, character, identity, known != null && identity != null && identity.matched, announce);
			});
		});
	}

	/**
	 * Which of the account's characters this is, in the panel always and in
	 * chat with announce, together with what is watched.
	 *
	 * @param identity the answer to POST /identity when one was sent, else null
	 * @param provedNow whether that answer proved a character that was already on the account
	 */
	private void connected(ApiModels.EventsResponse events, String character, ApiModels.IdentityResponse identity, boolean provedNow, boolean announce)
	{
		List<ApiModels.OsrsCharacter> account = characters;
		String main = mainRsn(account);
		ApiModels.OsrsCharacter current = findCharacter(character, account);
		int maxCharacters = Math.max(events.maxCharacters, account.size());

		showCharacter(character, main, current, maxCharacters, account.size());
		if (!announce)
		{
			return;
		}

		if (main == null)
		{
			chat("Connected, but your account has no OSRS character. Turn on Add new characters as alts and log in again, or set one at " + nameSettingsUrl() + ".");
			return;
		}

		if (character != null && current == null)
		{
			// Said once, at login. After that the plugin stays quiet: drops from this character are not sent.
			if (config.chatOtherCharacter())
			{
				chat("You are logged in as " + character + ", which is not on your account. Drops from it are not sent. "
					+ whyNotAdded(notAddedReason, maxCharacters));
			}
			return;
		}

		if (identity != null && identity.added)
		{
			chat(current == null || current.main
				? "Added " + character + " to your account."
				: "Added " + character + " to your account as an alt of " + main + ". Its drops count like the main's.");
		}
		else if (provedNow)
		{
			chat("Your name " + character + " is now proven. Claims from it can be approved without a host checking them.");
		}

		String as = current == null || current.main ? main : current.rsn + " (alt of " + main + ")";
		long eventCount = events.events == null ? 0 : events.events.stream().filter(e -> e.targets != null && !e.targets.isEmpty()).count();

		if (watch.isEmpty())
		{
			chat("Connected as " + as + ". Nothing to watch yet: " + (events.events == null ? 0 : events.events.size()) + " running events, none with an open wiki-linked square or tile.");
		}
		else
		{
			chat("Connected as " + as + ". Watching " + watch.size() + " names in " + eventCount + (eventCount == 1 ? " event." : " events."));
		}
	}

	private void showCharacter(String character, String main, ApiModels.OsrsCharacter current, int maxCharacters, int held)
	{
		if (character == null)
		{
			panel.setCharacter("Not logged in", "");
		}
		else if (main == null)
		{
			panel.setCharacter(character, "Your account has no OSRS character yet. Drops are not sent.", nameSettingsUrl());
		}
		else if (current == null)
		{
			panel.setCharacter(character, "Not on your account, so drops are not sent. " + whyNotAdded(notAddedReason, maxCharacters), nameSettingsUrl());
		}
		else
		{
			panel.setCharacter(character, (current.main ? "Main" : "Alt of " + main)
				+ (current.proven ? "" : ", not proven yet"), null,
				"Your account holds " + held + " of " + maxCharacters + " characters");
		}
	}

	/** The rest of the line for a character that is not on the account, from the reason /identity gave. */
	private String whyNotAdded(String reason, int maxCharacters)
	{
		if ("disabled".equals(reason))
		{
			return "Turn on Add new characters as alts to add it, or add it at " + nameSettingsUrl() + ".";
		}
		if ("limit".equals(reason))
		{
			return "Your account already holds " + maxCharacters + " characters, the most it can. Remove one at " + nameSettingsUrl() + " to make room.";
		}
		if ("taken".equals(reason))
		{
			return "Another account has already proven this name.";
		}

		return "Add it at " + nameSettingsUrl() + ".";
	}

	/** Where a player sets the OSRS name on the site. */
	private String nameSettingsUrl()
	{
		String url = SiteLink.CHARACTERS.url(config.serverUrl());

		return url == null ? "the site" : url;
	}

	/** What is missing before the plugin can connect: a code, or a server it may talk to. */
	private String notConfigured()
	{
		String url = SiteLink.PLUGIN_CODE.url(config.serverUrl());

		return url == null
			? "Check the Server in the plugin settings. It must start with https://."
			: "Paste your plugin code in the plugin settings. Create one at " + url + ".";
	}

	/** The account's characters, main first. A server that predates alts only sends the main's rsn and proven. */
	static List<ApiModels.OsrsCharacter> charactersOf(ApiModels.EventsResponse events)
	{
		if (events == null)
		{
			return Collections.emptyList();
		}
		if (events.characters != null)
		{
			return events.characters;
		}
		if (events.rsn == null || events.rsn.isEmpty())
		{
			return Collections.emptyList();
		}

		ApiModels.OsrsCharacter main = new ApiModels.OsrsCharacter();
		main.rsn = events.rsn;
		main.main = true;
		main.proven = events.proven;

		return Collections.singletonList(main);
	}

	/** This character's entry on the account, or null. */
	static ApiModels.OsrsCharacter findCharacter(String character, List<ApiModels.OsrsCharacter> characters)
	{
		if (character == null || characters == null)
		{
			return null;
		}

		return characters.stream()
			.filter(c -> c.rsn != null && sameRsn(character, c.rsn))
			.findFirst()
			.orElse(null);
	}

	/** Whether this character may report: the main or one of its alts. An account without characters matches nothing. */
	static boolean isAccountCharacter(String character, List<ApiModels.OsrsCharacter> characters)
	{
		return findCharacter(character, characters) != null;
	}

	/** The main's name, or null when the account has no character. */
	static String mainRsn(List<ApiModels.OsrsCharacter> characters)
	{
		return characters.stream()
			.filter(c -> c.main && c.rsn != null)
			.map(c -> c.rsn)
			.findFirst()
			.orElse(null);
	}

	static boolean sameRsn(String a, String b)
	{
		return rsnKey(a).equals(rsnKey(b));
	}

	private static String rsnKey(String rsn)
	{
		return rsn.replaceAll("[\\s_\\-\\u00A0]+", " ").trim().toLowerCase(Locale.ROOT);
	}

	private void sendNext()
	{
		if (!config.enabled() || rejected || !api.isConfigured() || outbox.isEmpty() || !sending.compareAndSet(false, true))
		{
			return;
		}

		Outbox.Pending pending = outbox.next();
		if (pending == null)
		{
			sending.set(false);
			return;
		}

		api.postCompletion(pending.completion, (status, body) ->
		{
			sending.set(false);

			if (status > 0 && status < 500 && status != 429)
			{
				outbox.answered();
			}

			if (status == 200 || status == 201)
			{
				outboxStore.delete(pending);
				ApiModels.CompletionResponse response = api.parse(body, ApiModels.CompletionResponse.class);
				if (response != null && !response.duplicate)
				{
					// A counted square that moved is news even though it
					// claimed nothing: "Zalcano 2 / 5" rather than silence
					// until the fifth kill.
					if (response.progress != null)
					{
						response.progress.forEach(this::announce);
					}

					if (response.claims != null && !response.claims.isEmpty())
					{
						response.claims.forEach(this::announce);
						refreshWatch(false);
					}

					// After the claims: the square is said first, then what it won.
					if (response.finishes != null)
					{
						response.finishes.forEach(this::announce);
					}
				}
			}
			else if (status == 401 || status == 404)
			{
				// Kept, not deleted: the code or the site may be fixed before the limit.
				outbox.park(pending);
				if (isCurrent(pending))
				{
					stop(status);
				}
			}
			else if (status == 422)
			{
				outboxStore.delete(pending);
				api.message(body, this::chat);
			}
			else if (isCurrent(pending))
			{
				// No answer, rate limited or a server error (a deploy answers 503): same client_event_id, so a retry never counts twice.
				int held = outbox.failed(pending);
				if (held == 0)
				{
					return;
				}
				panel.setHeld(outbox.held());
				chat("No answer from " + config.serverUrl().trim() + ". " + reports(held)
					+ " waiting. They are sent when the site answers again, or press Retry in the side panel.");
				return;
			}
			else
			{
				outbox.park(pending);
			}

			sendNext();
		});
	}

	/** The panel's Retry button, and any answer from the site after it was unreachable. Only the button retries a report the site keeps failing on. */
	private void retryHeld(boolean all)
	{
		outbox.resume(all);
		panel.setHeld(outbox.held());
		sendNext();
	}

	private void openOutboxStore()
	{
		try
		{
			outboxStore = new OutboxStore(getPluginDirectory(), gson);
		}
		catch (IOException | RuntimeException e)
		{
			log.debug("osrs-events has no folder for unsent reports", e);
			outboxStore = new OutboxStore(null, gson);
		}

		loadSavedReports();
	}

	private void expireOutbox()
	{
		List<Outbox.Pending> expired = outbox.expire(Instant.now());
		if (expired.isEmpty())
		{
			return;
		}

		panel.setHeld(outbox.held());
		expired.forEach(outboxStore::delete);
		String count = expired.size() == 1 ? "1 report" : expired.size() + " reports";
		panel.addRecent(count, "", "Not sent", ColorScheme.PROGRESS_ERROR_COLOR);
		chat(count + " older than 7 days could not be sent. Claim them by hand on the site.");
	}

	/** On a new server, starts over with the reports saved for it. They are sent once the site says the character is on the account. */
	private void loadSavedReports()
	{
		String server = OsrsEventsApi.serverKey(config.serverUrl());
		if (!server.equals(loadedFor))
		{
			loadedFor = server;
			outbox.clear();
			outboxStore.load(server, saved ->
			{
				if (saved.isEmpty())
				{
					return;
				}

				saved.forEach(outbox::park);
				chat(reports(saved.size()) + " saved from an earlier session, and sent once the site answers.");
				clientThread.invokeLater(() -> refreshWatch(false));
			});
		}
		panel.setHeld(outbox.held());
	}

	/** A report is only ever sent to the server it was saved for, and only for a character on the account. */
	static boolean canSend(Outbox.Pending pending, String server, List<ApiModels.OsrsCharacter> characters)
	{
		return pending.server.equals(server) && isAccountCharacter(pending.completion.rsn, characters);
	}

	/** A report sent before a change of server or account is not retried, or allowed to stop the plugin, for the new one. */
	private boolean isCurrent(Outbox.Pending pending)
	{
		return canSend(pending, OsrsEventsApi.serverKey(config.serverUrl()), characters);
	}

	private static String reports(int count)
	{
		return count == 1 ? "1 report is" : count + " reports are";
	}

	/** 401: the code is wrong until the config changes. 404: the API is off for now; the periodic refresh finds it again. */
	private void stop(int status)
	{
		watch = Collections.emptySet();
		characters = Collections.emptyList();
		outbox.parkAll();
		panel.setHeld(0);

		if (status == 401)
		{
			rejected = true;
			panel.setStatus(OsrsEventsPanel.State.ERROR, "Plugin code not recognised", "Create a new one on the site, then paste it in the settings that open here.", "Create a new code", SiteLink.PLUGIN_CODE.url(config.serverUrl()));
			chat("Plugin code not recognised. Create a new one at " + SiteLink.PLUGIN_CODE.url(config.serverUrl()) + " and paste it in the plugin settings.");
		}
	}

	private void announce(ApiModels.Claim claim)
	{
		boolean pending = "PENDING".equals(claim.status);
		panel.addRecent(claim.label != null ? claim.label : String.valueOf(claim.name), String.valueOf(claim.eventTitle),
			pending ? "Review" : "Claimed", pending ? ColorScheme.BRAND_ORANGE : ColorScheme.PROGRESS_COMPLETE_COLOR);

		if (!config.chatClaims())
		{
			return;
		}

		ChatMessageBuilder message = line()
			.append(ChatColorType.NORMAL).append("Claimed ")
			.append(config.accent(), claim.label != null ? claim.label : claim.name)
			.append(ChatColorType.NORMAL).append(" in ")
			.append(config.accent(), String.valueOf(claim.eventTitle))
			.append(ChatColorType.NORMAL).append(" - ");

		// Only the verdict carries a colour of its own. A claim that counted
		// and a claim still waiting are the one thing worth telling apart at
		// a glance, and the rest of the line stays in the accent so a green
		// word means "done" and nothing else.
		message.append(
			pending ? config.accent() : config.approvedColour(),
			pending ? "waiting for review" : "approved");

		chat(message);
	}

	private void announce(ApiModels.FinishNews finish)
	{
		String place = ordinal(finish.place) + " place";
		panel.addRecent(String.valueOf(finish.eventTitle), String.valueOf(finish.eventTitle),
			ordinal(finish.place), OsrsEventsPanel.GOLD);

		if (!config.chatClaims())
		{
			return;
		}

		ChatMessageBuilder message = line().append(ChatColorType.NORMAL)
			.append(finish.team != null ? "Your team " : "You ");
		if (finish.team != null)
		{
			message.append(config.accent(), finish.team).append(ChatColorType.NORMAL).append(" ");
		}
		message.append("finished ")
			.append(config.accent(), String.valueOf(finish.eventTitle))
			.append(ChatColorType.NORMAL).append(" - ")
			.append(config.approvedColour(), place + "!");
		if (finish.provisional)
		{
			message.append(ChatColorType.NORMAL).append(" For now: claims ahead of yours are still in review.");
		}

		chat(message);
	}

	/** 1st, 2nd, 3rd, 4th, 11th, 21st. */
	static String ordinal(int n)
	{
		int lastTwo = n % 100;
		String suffix = lastTwo >= 11 && lastTwo <= 13 ? "th"
			: n % 10 == 1 ? "st" : n % 10 == 2 ? "nd" : n % 10 == 3 ? "rd" : "th";
		return n + suffix;
	}

	private void announce(ApiModels.Progress progress)
	{
		panel.addRecent(progress.label != null ? progress.label : String.valueOf(progress.name), String.valueOf(progress.eventTitle),
			progress.done + " / " + progress.requiredCount, Color.WHITE);

		if (!config.chatClaims())
		{
			return;
		}

		chat(line()
			.append(config.accent(), progress.label != null ? progress.label : String.valueOf(progress.name))
			.append(ChatColorType.NORMAL).append(" ")
			.append(config.accent(), progress.done + " / " + progress.requiredCount)
			.append(ChatColorType.NORMAL).append(" in ")
			.append(config.accent(), String.valueOf(progress.eventTitle)));
	}

	/** One builder per line: appending an already-built string escapes its tags. */
	private ChatMessageBuilder line()
	{
		return new ChatMessageBuilder().append(config.accent(), "OSRS Events: ");
	}

	/** A link to one of our settings pages gets the accent colour, and can be clicked: see onPostMenuSort. */
	private void chat(String text)
	{
		String url = SiteLink.find(text, config.serverUrl());
		if (url == null)
		{
			chat(line().append(ChatColorType.NORMAL).append(text));
			return;
		}

		int at = text.indexOf(url);
		linkInChat = true;
		chat(line()
			.append(ChatColorType.NORMAL).append(text.substring(0, at))
			.append(config.accent(), url)
			.append(ChatColorType.NORMAL).append(text.substring(at + url.length())));
	}

	/**
	 * The game has no links in chat, so a line of ours that holds one gets a
	 * menu entry while the mouse is on it. It is the top entry, which makes it
	 * the left click too. It only opens the browser; nothing goes to the game.
	 */
	@Subscribe
	public void onPostMenuSort(PostMenuSort event)
	{
		if (!linkInChat || client.isMenuOpen())
		{
			return;
		}

		String url = linkUnderMouse();
		if (url != null)
		{
			boolean board = boardLinks.containsValue(url);
			client.createMenuEntry(-1)
				.setOption("Open")
				.setTarget(ColorUtil.wrapWithColorTag(board ? "OSRS Events board" : "OSRS Events settings", config.accent()))
				.setType(MenuAction.RUNELITE)
				.onClick(e ->
				{
					if (url.equals(SiteLink.PLUGIN_CODE.url(config.serverUrl())))
					{
						openPluginCode(url);
					}
					else
					{
						LinkBrowser.browse(url);
					}
				});
		}
	}

	/** Opens the page that makes a code, and our settings in the sidebar so the code can be pasted straight away. */
	private void openPluginCode(String url)
	{
		LinkBrowser.browse(url);

		// A plugin cannot open its settings directly. The Configure entry on an
		// overlay does, and it only looks at which plugin the overlay is from,
		// so this one is never drawn.
		Overlay ours = new Overlay(this)
		{
			@Override
			public Dimension render(Graphics2D graphics)
			{
				return null;
			}
		};
		eventBus.post(new OverlayMenuClicked(new OverlayMenuEntry(MenuAction.RUNELITE_OVERLAY_CONFIG, null, null), ours));
	}

	private String linkUnderMouse()
	{
		Widget chatbox = client.getWidget(InterfaceID.Chatbox.SCROLLAREA);
		Point mouse = client.getMouseCanvasPosition();
		// Scrolled-away lines keep their bounds, so the chatbox itself has to hold the mouse too.
		if (chatbox == null || chatbox.isHidden() || mouse == null || !chatbox.getBounds().contains(mouse.getX(), mouse.getY()))
		{
			return null;
		}

		Widget[] lines = chatbox.getDynamicChildren();
		if (lines == null)
		{
			return null;
		}

		for (Widget line : lines)
		{
			if (line != null && !line.isHidden() && line.getBounds().contains(mouse.getX(), mouse.getY()))
			{
				String text = line.getText();
				String url = boardLink(text);
				if (url == null)
				{
					url = SiteLink.find(text, config.serverUrl());
				}
				if (url != null)
				{
					return url;
				}
			}
		}

		return null;
	}

	/** Contains, not equals: another plugin may put a timestamp in front of the line. */
	private String boardLink(String text)
	{
		if (text == null || boardLinks.isEmpty())
		{
			return null;
		}

		String plain = Text.removeTags(text);
		for (Map.Entry<String, String> link : boardLinks.entrySet())
		{
			if (plain.contains(link.getKey()))
			{
				return link.getValue();
			}
		}
		return null;
	}

	private void chat(ChatMessageBuilder message)
	{
		String formatted = message.build();

		clientThread.invokeLater(() -> chatMessageManager.queue(QueuedMessage.builder()
			.type(ChatMessageType.CONSOLE)
			.runeLiteFormattedMessage(formatted)
			.build()));
	}

	@Provides
	OsrsEventsConfig provideConfig(ConfigManager configManager)
	{
		return configManager.getConfig(OsrsEventsConfig.class);
	}
}
