package com.osrsevents;

import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Cursor;
import java.awt.Dimension;
import java.awt.Graphics;
import java.awt.GridLayout;
import java.awt.Insets;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import java.util.Locale;
import java.time.format.DateTimeFormatter;
import java.util.ArrayDeque;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.Deque;
import java.util.List;
import java.util.function.Consumer;
import javax.swing.BoxLayout;
import javax.swing.Icon;
import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.SwingConstants;
import javax.swing.SwingUtilities;
import javax.swing.Timer;
import javax.swing.border.EmptyBorder;
import net.runelite.client.ui.ColorScheme;
import net.runelite.client.ui.FontManager;
import net.runelite.client.ui.PluginPanel;
import net.runelite.client.util.LinkBrowser;

/**
 * The sidebar view of what the chat lines say once: whether the plugin is
 * connected, which of the account's characters is logged in, what it is
 * watching and what it reported lately. The two lists are full-width tables
 * in the style of the world hopper. Every setter may be called from any
 * thread; the Swing work happens on the event thread.
 */
class OsrsEventsPanel extends PluginPanel
{
	private static final int MAX_RECENT = 15;
	private static final int MAX_TARGETS_SHOWN = 20;
	private static final int LEFT_COLUMN = 34;
	private static final int RIGHT_COLUMN = 64;
	/** A place on a podium. */
	static final Color GOLD = new Color(0xE8B923);
	private static final int ROW_HEIGHT = 26;
	/** The gap RuneLite's own info and profile panels keep between blocks. */
	private static final int GAP = 10;
	private static final int BUTTON_HEIGHT = 30;
	private static final int BAR_HEIGHT = 4;
	private static final String REFRESH = "Refresh: ask the site for the latest state now";
	/** Long enough to read the result, and it keeps impatient clicks off the server. */
	private static final int REFRESH_PAUSE_MS = 3000;
	/** Swing scales a CSS px by 1.3, so this is 195 of the 205 pixels inside the padding. */
	private static final int TEXT_WIDTH = 150;
	/** The text beside the Refresh button. */
	private static final int NARROW_TEXT_WIDTH = 125;
	private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("HH:mm");

	/** One reported thing in the Recent table. */
	private static final class Recent
	{
		final String time;
		final String what;
		final String where;
		final String result;
		final Color colour;

		Recent(String what, String where, String result, Color colour)
		{
			this.time = LocalTime.now().format(TIME);
			this.what = what;
			this.where = where;
			this.result = result;
			this.colour = colour;
		}
	}

	private final JLabel status = wrapped("Starting…", Color.WHITE);
	private final JLabel statusDetail = wrapped("", ColorScheme.LIGHT_GRAY_COLOR);
	private final JLabel character = wrapped("Not logged in", Color.WHITE);
	private final JLabel characterDetail = wrapped("", ColorScheme.LIGHT_GRAY_COLOR);
	private final JButton statusLink;
	private final JButton refresh;
	private final Timer refreshAgain;
	private final JButton characterLink = linkButton(LinkBrowser::browse);
	private final JLabel heldText = wrapped("", Color.WHITE);
	private final JPanel held = column();
	private final JPanel events = column();
	private final JPanel recent = column();
	private final JPanel races = column();
	private final JPanel raceSection = column();
	private final Deque<Recent> recentRows = new ArrayDeque<>();
	/** Bingo cards whose open squares are shown; the rest are folded. Survives a refresh. */
	private final Set<String> expanded = new HashSet<>();
	private List<ApiModels.EventInfo> shownEvents;
	private List<ApiModels.OtherEvent> shownOthers;

	/** @param openPluginCode what the button under the status does with its page */
	OsrsEventsPanel(Runnable refreshNow, Consumer<String> openPluginCode, Runnable retryHeld)
	{
		refresh = button("", () ->
		{
			showRefresh("Refreshing", RefreshIcon.Shape.ARROW, false);
			refreshNow.run();
		});
		refresh.setPreferredSize(new Dimension(BUTTON_HEIGHT, BUTTON_HEIGHT));
		showRefresh(REFRESH, RefreshIcon.Shape.ARROW, true);
		refreshAgain = new Timer(REFRESH_PAUSE_MS, e -> showRefresh(REFRESH, RefreshIcon.Shape.ARROW, true));
		refreshAgain.setRepeats(false);
		statusLink = linkButton(openPluginCode);
		setLayout(new BorderLayout());
		setBorder(new EmptyBorder(0, 0, 10, 0));
		setBackground(ColorScheme.DARK_GRAY_COLOR);

		JPanel content = column();

		JPanel top = column();
		top.setBorder(new EmptyBorder(GAP, GAP, GAP, GAP));
		status.setFont(FontManager.getRunescapeBoldFont());
		JPanel statusRow = new JPanel(new BorderLayout(GAP, 0));
		statusRow.setOpaque(false);
		statusRow.setAlignmentX(LEFT_ALIGNMENT);
		statusRow.add(status, BorderLayout.CENTER);
		statusRow.add(refresh, BorderLayout.EAST);
		top.add(statusRow);
		top.add(spacer(4));
		top.add(statusDetail);
		top.add(spaced(statusLink));
		content.add(top);

		held.setBorder(new EmptyBorder(0, GAP, GAP, GAP));
		held.add(heldText);
		JButton retry = new JButton("Retry");
		retry.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
		retry.addActionListener(e -> retryHeld.run());
		held.add(spaced(retry));
		held.setVisible(false);
		content.add(held);

		JPanel who = column();
		who.setBackground(ColorScheme.DARKER_GRAY_COLOR);
		who.setBorder(new EmptyBorder(GAP, GAP, GAP, GAP));
		character.setFont(FontManager.getRunescapeBoldFont());
		who.add(character);
		who.add(spacer(4));
		who.add(characterDetail);
		who.add(spaced(characterLink));
		content.add(who);

		content.add(spacer(GAP));
		content.add(sectionTitle("Events"));
		content.add(events);

		raceSection.add(spacer(GAP));
		raceSection.add(header("Rank", "Races", "Gained"));
		raceSection.add(races);
		raceSection.setVisible(false);
		content.add(raceSection);

		content.add(spacer(GAP));
		content.add(header("Time", "Recent", "Result"));
		content.add(recent);

		add(content, BorderLayout.NORTH);
		showLink(statusLink, null, null);
		showLink(characterLink, null, null);
		setEvents(null, null);
		renderRecent();
	}

	/** How the status stands. Only the dot takes the colour; the text stays readable. */
	enum State
	{
		OK(ColorScheme.PROGRESS_COMPLETE_COLOR),
		WAITING(ColorScheme.LIGHT_GRAY_COLOR),
		/** The player still has to set something; nothing is broken. */
		SETUP(ColorScheme.BRAND_ORANGE),
		ERROR(ColorScheme.PROGRESS_ERROR_COLOR);

		final Color colour;

		State(Color colour)
		{
			this.colour = colour;
		}
	}

	void setStatus(State state, String title, String detail)
	{
		setStatus(state, title, detail, null, null);
	}

	/** @param url the page that fixes it, behind a button labelled link; null for no button */
	void setStatus(State state, String title, String detail, String link, String url)
	{
		SwingUtilities.invokeLater(() ->
		{
			String dot = String.format("<font color='#%06x'>●</font> ", state.colour.getRGB() & 0xFFFFFF);
			// Asking again does not help while something still has to be set up.
			boolean canRefresh = state != State.SETUP && url == null;
			refresh.setVisible(canRefresh);
			status.setText(page(dot + escape(title), canRefresh ? NARROW_TEXT_WIDTH : TEXT_WIDTH));
			statusDetail.setText(html(detail));
			statusDetail.setVisible(!detail.isEmpty());
			showLink(statusLink, link, url);
		});
	}

	/** @param text what the icon means, for the tooltip and screen readers */
	private void showRefresh(String text, RefreshIcon.Shape shape, boolean enabled)
	{
		Icon icon = new RefreshIcon(shape);
		refresh.setIcon(icon);
		// Swing would grey out the result otherwise; the icon dims itself while it waits.
		refresh.setDisabledIcon(icon);
		refresh.setToolTipText(text);
		refresh.getAccessibleContext().setAccessibleName(text);
		refresh.setEnabled(enabled);
	}

	/** The site answered, or could not be asked. Only says so when the Refresh button was what asked. */
	void refreshed(boolean ok)
	{
		SwingUtilities.invokeLater(() ->
		{
			if (!refresh.isEnabled() && !refreshAgain.isRunning())
			{
				showRefresh(ok ? "Updated" : "Could not refresh", ok ? RefreshIcon.Shape.DONE : RefreshIcon.Shape.FAILED, false);
				refreshAgain.start();
			}
		});
	}

	/** Reports that could not reach the site; 0 hides the Retry button. */
	void setHeld(int count)
	{
		SwingUtilities.invokeLater(() ->
		{
			heldText.setText(html(count == 1 ? "1 report not sent yet." : count + " reports not sent yet."));
			held.setVisible(count > 0);
			revalidate();
			repaint();
		});
	}

	/** @param detail under the name: which role it has, or why drops from it are not sent */
	void setCharacter(String name, String detail)
	{
		setCharacter(name, detail, null);
	}

	/** @param url where the characters on the account are set, or null for no button */
	void setCharacter(String name, String detail, String url)
	{
		setCharacter(name, detail, url, null);
	}

	/** @param tooltip more about the account, for who wants to know */
	void setCharacter(String name, String detail, String url, String tooltip)
	{
		SwingUtilities.invokeLater(() ->
		{
			character.setToolTipText(tooltip);
			characterDetail.setToolTipText(tooltip);
			character.setText(html(name));
			characterDetail.setText(html(detail));
			showLink(characterLink, "Open character settings", url);
		});
	}

	private static JButton linkButton(Consumer<String> open)
	{
		JButton button = new JButton();
		button.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
		button.addActionListener(e -> open.accept(button.getActionCommand()));
		return button;
	}

	/** A full-width button with the gap above it, so hiding the two together leaves no hole. */
	private static JPanel spaced(JComponent button)
	{
		button.setPreferredSize(new Dimension(0, BUTTON_HEIGHT));
		JPanel slot = new JPanel(new BorderLayout());
		slot.setOpaque(false);
		slot.setAlignmentX(LEFT_ALIGNMENT);
		slot.setBorder(new EmptyBorder(GAP, 0, 0, 0));
		slot.setMaximumSize(new Dimension(Integer.MAX_VALUE, BUTTON_HEIGHT + GAP));
		slot.add(button);
		return slot;
	}

	private static void showLink(JButton button, String text, String url)
	{
		button.setText(text);
		button.setActionCommand(url);
		button.setToolTipText(url);
		button.getParent().setVisible(url != null);
	}

	/** @param others events that are not running; the races among them go to the race table */
	void setEvents(List<ApiModels.EventInfo> list, List<ApiModels.OtherEvent> others)
	{
		SwingUtilities.invokeLater(() ->
		{
			shownEvents = list;
			shownOthers = others;
			renderEvents();
		});
	}

	/**
	 * Every event the player is in, one block each: where they stand, what
	 * they are on now and a button to the event.
	 */
	private void renderEvents()
	{
		events.removeAll();

		List<ApiModels.EventInfo> list = shownEvents;
		boolean anyOther = shownOthers != null && shownOthers.stream().anyMatch(o -> !o.isRace());
		if ((list == null || list.isEmpty()) && !anyOther)
		{
			events.add(row(0, null, "No running bingo or board", "", ColorScheme.LIGHT_GRAY_COLOR, null));
		}
		else if (list != null)
		{
			for (ApiModels.EventInfo event : list)
			{
				if (events.getComponentCount() > 0)
				{
					events.add(spacer(GAP));
				}
				events.add(eventBlock(event));
				if (expanded.contains(event.id))
				{
					addTargets(event.targets);
				}
			}
		}

		if (anyOther)
		{
			if (events.getComponentCount() > 0)
			{
				events.add(spacer(GAP));
			}
			shownOthers.stream().filter(o -> !o.isRace()).forEach(o -> events.add(otherRow(o)));
		}

		events.revalidate();
		events.repaint();
	}

	private JComponent eventBlock(ApiModels.EventInfo event)
	{
		boolean bingo = "BINGO".equals(event.type);
		JPanel block = column();
		block.setBackground(ColorScheme.DARKER_GRAY_COLOR);
		block.setBorder(new EmptyBorder(GAP, GAP, GAP, GAP));

		JLabel title = wrapped(String.valueOf(event.title), Color.WHITE);
		title.setFont(FontManager.getRunescapeBoldFont());
		block.add(title);

		ApiModels.Standing standing = event.standing;
		if (standing != null)
		{
			block.add(spacer(4));
			block.add(ends(
				(bingo ? "Squares " : "Tile ") + standing.at + " / " + standing.of,
				standing.rank == null ? "" : "Rank " + standing.rank + " / " + standing.entrants));
			block.add(spacer(4));
			block.add(bar(standing.at, standing.of));
		}

		if (event.finish != null)
		{
			block.add(spacer(GAP));
			block.add(wrapped((event.finish.team != null ? event.finish.team : "You") + " finished " + OsrsEventsPlugin.ordinal(event.finish.place)
				+ (event.finish.provisional ? ", for now. Earlier claims are still in review." : "."), GOLD));
		}
		else if (bingo)
		{
			addCardState(block, event);
		}
		else
		{
			addTileState(block, event);
		}

		JPanel buttons = new JPanel(new GridLayout(1, 0, GAP / 2, 0));
		buttons.setOpaque(false);
		int open = event.targets == null ? 0 : event.targets.size();
		if (bingo && open > 0)
		{
			JButton fold = button(expanded.contains(event.id) ? "Hide squares" : "Show " + open + " open", () ->
			{
				if (!expanded.remove(event.id))
				{
					expanded.add(event.id);
				}
				renderEvents();
			});
			fold.setToolTipText("The open squares the plugin can complete");
			buttons.add(fold);
		}
		if (event.url != null && OsrsEventsApi.baseUrl(event.url) != null)
		{
			JButton openEvent = button(event.roll != null && event.roll.allowed ? "Roll on the site" : bingo ? "Open card" : "Open board",
				() -> LinkBrowser.browse(event.url));
			openEvent.setToolTipText(event.url);
			buttons.add(openEvent);
		}
		if (buttons.getComponentCount() > 0)
		{
			block.add(spaced(buttons));
		}

		return block;
	}

	private static void addCardState(JPanel block, ApiModels.EventInfo event)
	{
		if (event.targets == null || event.targets.isEmpty())
		{
			block.add(spacer(GAP));
			block.add(wrapped("Nothing open for the plugin", ColorScheme.LIGHT_GRAY_COLOR));
		}
		if (event.standing != null && event.standing.pending > 0)
		{
			block.add(spacer(GAP));
			block.add(wrapped(event.standing.pending + " waiting for a host", ColorScheme.BRAND_ORANGE));
		}
	}

	/** The task of the tile stood on, and under it how far it is. */
	private static void addTileState(JPanel block, ApiModels.EventInfo event)
	{
		block.add(spacer(GAP));
		ApiModels.Tile tile = event.tile;
		if (tile == null)
		{
			boolean none = event.targets == null || event.targets.isEmpty();
			block.add(wrapped(none ? "Nothing the plugin can complete here." : String.valueOf(event.targets.get(0).label), Color.WHITE));
			return;
		}

		block.add(wrapped(tile.label == null ? "No task on this tile" : tile.label, Color.WHITE));
		block.add(spacer(2));

		if ("done".equals(tile.state))
		{
			String who = event.roll != null && event.roll.team ? "Your team" : "You";
			block.add(event.roll == null ? wrapped("Done", ColorScheme.PROGRESS_COMPLETE_COLOR)
				: event.roll.allowed ? wrapped(who + " may roll the dice", ColorScheme.PROGRESS_COMPLETE_COLOR)
				: wrapped("No rolls left today", ColorScheme.BRAND_ORANGE));
		}
		else if ("pending".equals(tile.state))
		{
			block.add(wrapped("Waiting for a host", ColorScheme.BRAND_ORANGE));
		}
		else if ("rejected".equals(tile.state))
		{
			block.add(wrapped("Rejected by a host, see the board", ColorScheme.BRAND_ORANGE));
		}
		else if (!tile.automatic)
		{
			block.add(wrapped("Claim this one on the site", ColorScheme.LIGHT_GRAY_COLOR));
		}
		else if (tile.required > 1)
		{
			block.add(wrapped(tile.progress + " / " + tile.required + " done", ColorScheme.LIGHT_GRAY_COLOR));
		}
	}

	private void addTargets(List<ApiModels.Target> targets)
	{
		if (targets == null)
		{
			return;
		}

		// Squares that ask for the same thing share a row.
		Map<String, Integer> squares = new LinkedHashMap<>();
		Map<String, ApiModels.Target> first = new LinkedHashMap<>();
		for (ApiModels.Target target : targets)
		{
			String key = target.label + "\n" + target.name + "\n" + need(target);
			squares.merge(key, 1, Integer::sum);
			first.putIfAbsent(key, target);
		}

		int index = 0;
		int left = targets.size();
		for (Map.Entry<String, ApiModels.Target> entry : first.entrySet())
		{
			if (index == MAX_TARGETS_SHOWN)
			{
				break;
			}
			ApiModels.Target target = entry.getValue();
			int count = squares.get(entry.getKey());
			String need = need(target);
			String label = target.label != null ? target.label : String.valueOf(target.name);
			events.add(row(index++, null, count > 1 && !need.isEmpty() ? label + " " + need : label,
				count > 1 ? count + " squares" : need, ColorScheme.LIGHT_GRAY_COLOR,
				target.name != null && !target.name.equals(label) ? label + " (" + target.name + ")" : label));
			left -= count;
		}
		if (left > 0)
		{
			events.add(row(index, null, "+ " + left + " more on the site", "", ColorScheme.LIGHT_GRAY_COLOR, null));
		}
	}

	/** A thin line that fills up as the event gets further. */
	private static JComponent bar(int at, int of)
	{
		JComponent bar = new JComponent()
		{
			@Override
			protected void paintComponent(Graphics g)
			{
				g.setColor(ColorScheme.MEDIUM_GRAY_COLOR);
				g.fillRect(0, 0, getWidth(), getHeight());
				g.setColor(ColorScheme.PROGRESS_COMPLETE_COLOR);
				g.fillRect(0, 0, of <= 0 ? 0 : getWidth() * Math.min(at, of) / of, getHeight());
			}
		};
		bar.setAlignmentX(LEFT_ALIGNMENT);
		bar.setPreferredSize(new Dimension(0, BAR_HEIGHT));
		bar.setMaximumSize(new Dimension(Integer.MAX_VALUE, BAR_HEIGHT));
		return bar;
	}

	/** Two short texts on one line, one at each end. */
	private static JComponent ends(String left, String right)
	{
		JPanel line = new JPanel(new BorderLayout());
		line.setOpaque(false);
		line.setAlignmentX(LEFT_ALIGNMENT);
		JLabel l = cell(left, ColorScheme.LIGHT_GRAY_COLOR, SwingConstants.LEFT);
		JLabel r = cell(right, ColorScheme.LIGHT_GRAY_COLOR, SwingConstants.RIGHT);
		l.setFont(FontManager.getRunescapeFont());
		r.setFont(FontManager.getRunescapeFont());
		line.add(l, BorderLayout.WEST);
		line.add(r, BorderLayout.EAST);
		line.setMaximumSize(new Dimension(Integer.MAX_VALUE, line.getPreferredSize().height));
		return line;
	}

	private static JButton button(String text, Runnable onClick)
	{
		JButton button = new JButton(text);
		button.setMargin(new Insets(0, 0, 0, 0));
		button.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
		button.addActionListener(e -> onClick.run());
		return button;
	}

	/**
	 * An event that is not running, in grey: it claims nothing, but it is
	 * listed so a player sees the event their clan set up before it starts,
	 * while it is paused, and for a week after it ended. Opens on the site.
	 */
	private JComponent otherRow(ApiModels.OtherEvent other)
	{
		String right;
		Color colour = ColorScheme.LIGHT_GRAY_COLOR;
		String tooltip;

		if ("upcoming".equals(other.status))
		{
			String starts = endDate(other.startsAt);
			right = starts == null ? "Soon" : starts;
			tooltip = starts == null ? "Has not started yet" : "Starts " + starts;
		}
		else if ("paused".equals(other.status))
		{
			right = "Paused";
			tooltip = "Paused by the host: nothing is claimed until it resumes";
		}
		else if (other.finish != null)
		{
			right = OsrsEventsPlugin.ordinal(other.finish.place);
			colour = GOLD;
			tooltip = "Ended - you finished " + right + (other.finish.team != null ? " with " + other.finish.team : "");
		}
		else if (other.isRace() && other.rank != null)
		{
			right = other.rank + "/" + (other.entrants == null ? "?" : other.entrants);
			tooltip = "Ended - final rank " + right;
		}
		else
		{
			right = "Ended";
			tooltip = "Ended";
		}

		JPanel row = row(-1, "", String.valueOf(other.title), right, colour, null);
		row.setBackground(ColorScheme.DARKER_GRAY_COLOR);
		((JLabel) ((BorderLayout) row.getLayout()).getLayoutComponent(BorderLayout.CENTER)).setForeground(ColorScheme.LIGHT_GRAY_COLOR);
		linkRow(row, other.url, other.title, tooltip, ColorScheme.DARKER_GRAY_COLOR);

		return row;
	}

	/** Opens the event on the site on a click, with the hover every clickable row has. */
	private static void linkRow(JPanel row, String url, String title, String tooltip, Color background)
	{
		if (url != null && OsrsEventsApi.baseUrl(url) != null)
		{
			row.setToolTipText(tooltip + " - click to open " + title + " on the site");
			row.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
			row.addMouseListener(hover(row, () -> LinkBrowser.browse(url), background));
		}
		else
		{
			row.setToolTipText(tooltip);
		}
	}

	/** @param list null hides the table: a server that predates races says nothing about them */
	void setRaces(List<ApiModels.Race> list, List<ApiModels.OtherEvent> others)
	{
		SwingUtilities.invokeLater(() ->
		{
			races.removeAll();
			raceSection.setVisible(list != null);
			boolean anyOther = others != null && others.stream().anyMatch(ApiModels.OtherEvent::isRace);

			if (list != null && list.isEmpty() && !anyOther)
			{
				races.add(row(0, "", "Not in any running race", "", ColorScheme.LIGHT_GRAY_COLOR, null));
			}
			if (list != null)
			{
				for (ApiModels.Race race : list)
				{
					races.add(raceRow(race));
					races.add(row(0, "", raceDetail(race), "", ColorScheme.LIGHT_GRAY_COLOR,
						race.live > 0 ? amount(race.live, race.unit) + " of it reported live by the plugin" : null));
				}
			}
			if (list != null && others != null)
			{
				others.stream().filter(ApiModels.OtherEvent::isRace).forEach(o -> races.add(otherRow(o)));
			}

			races.revalidate();
			races.repaint();
		});
	}

	/** Title, rank of entrants and what the account gained; opens the race on the site. */
	private JComponent raceRow(ApiModels.Race race)
	{
		String rank = race.rank == null ? "-" : race.rank + "/" + race.entrants;
		JPanel row = row(-1, rank, String.valueOf(race.title), amount(race.gained, race.unit), ColorScheme.BRAND_ORANGE, null);
		row.setBackground(ColorScheme.MEDIUM_GRAY_COLOR);
		BorderLayout layout = (BorderLayout) row.getLayout();
		((JLabel) layout.getLayoutComponent(BorderLayout.CENTER)).setFont(FontManager.getRunescapeBoldFont());
		((JLabel) layout.getLayoutComponent(BorderLayout.WEST)).setForeground(Color.WHITE);

		String what = "DROP_RACE".equals(race.type) ? "Drop race" : "Skill race";
		if (race.url != null && OsrsEventsApi.baseUrl(race.url) != null)
		{
			row.setToolTipText(what + " - click to open " + race.title + " on the site");
			row.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
			row.addMouseListener(hover(row, () -> LinkBrowser.browse(race.url)));
		}
		else
		{
			row.setToolTipText(what);
		}

		return row;
	}

	/** "Zulrah · 309 behind · ends 30 Sep" */
	private static String raceDetail(ApiModels.Race race)
	{
		StringBuilder detail = new StringBuilder(String.valueOf(race.metric));
		if (race.rank != null && race.rank == 1)
		{
			detail.append(" · leading");
		}
		else if (race.leader != null)
		{
			detail.append(" · ").append(amount(Math.max(race.leader - race.gained, 0), race.unit)).append(" behind");
		}
		String ends = endDate(race.endsAt);
		if (ends != null)
		{
			detail.append(" · ends ").append(ends);
		}
		return detail.toString();
	}

	/** Kills as they are, xp shortened: "309 kc", "1.35M xp". */
	static String amount(long value, String unit)
	{
		if (!"xp".equals(unit))
		{
			return value + " kc";
		}
		if (value >= 1_000_000)
		{
			return String.format(Locale.ROOT, "%.2fM xp", value / 1_000_000d);
		}
		if (value >= 10_000)
		{
			return (value / 1000) + "K xp";
		}
		return value + " xp";
	}

	private static String endDate(String iso)
	{
		if (iso == null)
		{
			return null;
		}
		try
		{
			return OffsetDateTime.parse(iso).format(DateTimeFormatter.ofPattern("d MMM", Locale.ENGLISH));
		}
		catch (DateTimeParseException e)
		{
			return null;
		}
	}

	/** @param colour of the result: approved, waiting, rejected or plain progress */
	void addRecent(String what, String where, String result, Color colour)
	{
		Recent line = new Recent(what, where, result, colour);
		SwingUtilities.invokeLater(() ->
		{
			recentRows.addFirst(line);
			while (recentRows.size() > MAX_RECENT)
			{
				recentRows.removeLast();
			}
			renderRecent();
		});
	}

	private void renderRecent()
	{
		recent.removeAll();
		if (recentRows.isEmpty())
		{
			recent.add(row(0, "", "No claims yet this session", "", ColorScheme.LIGHT_GRAY_COLOR, null));
		}
		int i = 0;
		for (Recent line : recentRows)
		{
			recent.add(row(i++, line.time, line.what, line.result, line.colour, line.what + " in " + line.where));
		}
		recent.revalidate();
		recent.repaint();
	}

	/** "5×" for a target that takes five reports, "100" for a stack of at least 100, else nothing. */
	private static String need(ApiModels.Target target)
	{
		if (target.requiredCount > 1)
		{
			return target.requiredCount + "×";
		}
		if (target.minQuantity > 1)
		{
			return String.valueOf(target.minQuantity);
		}
		return "";
	}

	private static MouseAdapter hover(JPanel row, Runnable onClick)
	{
		return hover(row, onClick, ColorScheme.MEDIUM_GRAY_COLOR);
	}

	/** A click action with the hover colour every clickable row shows. */
	private static MouseAdapter hover(JPanel row, Runnable onClick, Color background)
	{
		return new MouseAdapter()
		{
			@Override
			public void mouseClicked(MouseEvent e)
			{
				onClick.run();
			}

			@Override
			public void mouseEntered(MouseEvent e)
			{
				row.setBackground(ColorScheme.DARK_GRAY_HOVER_COLOR);
			}

			@Override
			public void mouseExited(MouseEvent e)
			{
				row.setBackground(background);
			}
		};
	}

	private static JComponent sectionTitle(String text)
	{
		JPanel title = new JPanel(new BorderLayout());
		title.setAlignmentX(LEFT_ALIGNMENT);
		title.setBackground(ColorScheme.DARKER_GRAY_COLOR);
		title.setBorder(new EmptyBorder(GAP, GAP, GAP / 2, GAP));
		JLabel label = cell(text, Color.WHITE, SwingConstants.LEFT);
		label.setFont(FontManager.getRunescapeBoldFont());
		title.add(label, BorderLayout.WEST);
		return title;
	}

	/** The column titles above a table. */
	private static JPanel header(String left, String centre, String right)
	{
		JPanel row = row(-1, left, centre, right, ColorScheme.LIGHT_GRAY_COLOR, null);
		row.setBackground(ColorScheme.DARKER_GRAY_COLOR);
		for (java.awt.Component c : row.getComponents())
		{
			c.setFont(FontManager.getRunescapeBoldFont());
		}
		return row;
	}

	/**
	 * One full-width table row: a narrow left column, the text, and a
	 * right-aligned value. Rows alternate like the world hopper's. The text
	 * is cut with an ellipsis; the tooltip carries all of it. A null left
	 * gives that column to the text.
	 */
	private static JPanel row(int index, String left, String centre, String right, Color rightColour, String tooltip)
	{
		JPanel row = new JPanel(new BorderLayout())
		{
			@Override
			public Dimension getMaximumSize()
			{
				return new Dimension(Integer.MAX_VALUE, ROW_HEIGHT);
			}
		};
		row.setAlignmentX(LEFT_ALIGNMENT);
		row.setPreferredSize(new Dimension(0, ROW_HEIGHT));
		row.setBorder(new EmptyBorder(0, 8, 0, 8));
		row.setBackground(index % 2 == 0 ? ColorScheme.DARK_GRAY_COLOR : ColorScheme.DARKER_GRAY_COLOR);

		JLabel l = cell(left, ColorScheme.LIGHT_GRAY_COLOR, SwingConstants.LEFT);
		l.setPreferredSize(new Dimension(left == null ? GAP - 8 : LEFT_COLUMN, ROW_HEIGHT));
		JLabel c = cell(centre, Color.WHITE, SwingConstants.LEFT);
		JLabel r = cell(right, rightColour, SwingConstants.RIGHT);
		// An empty value gives its room to the text instead of cutting it off.
		r.setPreferredSize(new Dimension(right == null || right.isEmpty() ? 0 : RIGHT_COLUMN, ROW_HEIGHT));

		row.add(l, BorderLayout.WEST);
		row.add(c, BorderLayout.CENTER);
		row.add(r, BorderLayout.EAST);

		if (tooltip != null)
		{
			row.setToolTipText(tooltip);
		}

		return row;
	}

	private static JLabel cell(String text, Color colour, int alignment)
	{
		JLabel label = new JLabel(text == null ? "" : text, alignment);
		label.setFont(FontManager.getRunescapeSmallFont());
		label.setForeground(colour);
		return label;
	}

	private static JPanel column()
	{
		JPanel panel = new JPanel();
		panel.setLayout(new BoxLayout(panel, BoxLayout.Y_AXIS));
		panel.setBackground(ColorScheme.DARK_GRAY_COLOR);
		panel.setAlignmentX(LEFT_ALIGNMENT);
		return panel;
	}

	private static JComponent spacer(int height)
	{
		JPanel gap = new JPanel();
		gap.setOpaque(false);
		gap.setAlignmentX(LEFT_ALIGNMENT);
		gap.setPreferredSize(new Dimension(0, height));
		gap.setMaximumSize(new Dimension(Integer.MAX_VALUE, height));
		return gap;
	}

	private static JLabel wrapped(String text, Color colour)
	{
		JLabel label = new JLabel(html(text));
		label.setFont(FontManager.getRunescapeFont());
		label.setForeground(colour);
		label.setAlignmentX(LEFT_ALIGNMENT);
		return label;
	}

	private static String html(String text)
	{
		return page(escape(text), TEXT_WIDTH);
	}

	private static String escape(String text)
	{
		return text == null ? "" : text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
	}

	/** A fixed width makes a Swing label wrap instead of widening the sidebar. */
	private static String page(String markup, int width)
	{
		return "<html><body style='width: " + width + "px'>" + markup + "</body></html>";
	}
}
