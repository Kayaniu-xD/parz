package net.parz.pv;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.parz.Debug;

import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static net.parz.pv.PvJson.arr;
import static net.parz.pv.PvJson.num;
import static net.parz.pv.PvJson.obj;
import static net.parz.pv.PvJson.str;

/**
 * The Profile Analysis of SkyPrizm: how far a profile is in each area of SkyBlock, compared with the best players. The
 * rules, weights and lists (resource parz/pv_analysis.json) are the ones of the website, used with the permission of
 * its owner. An area's score weighs its parts by the SkyBlock XP they are worth. The areas themselves are worked out
 * in {@link PvAreas} and {@link PvWorldAreas}.
 */
public final class PvAnalysis {
	/** One part of an area: how far it is (0 to 1) and the SkyBlock XP it is worth. */
	public record Metric(String label, double value, double weight) {
	}

	/**
	 * One thing of an area (a song, a minion, ...): its name, how far it is (0 to 1) and that in words.
	 *
	 * @param bazaar what a click on it searches the Bazaar for, or null if it can't be clicked
	 */
	public record Entry(String name, double value, String text, String bazaar) {
		public Entry(String name, double value, String text) {
			this(name, value, text, null);
		}
	}

	public record Group(String title, List<Entry> entries) {
		public long finished() {
			return entries.stream().filter(entry -> entry.value() >= 1).count();
		}
	}

	/** One area; not available = its data is hidden by the player's API settings or could not be loaded. */
	public record Card(String id, String label, boolean available, List<Metric> metrics, List<Group> groups) {
		public double max() {
			return metrics.stream().mapToDouble(Metric::weight).filter(weight -> weight > 0).sum();
		}

		public double earned() {
			return metrics.stream().filter(metric -> metric.weight() > 0).mapToDouble(metric -> metric.weight() * metric.value()).sum();
		}

		public double completion() {
			double max = max();
			return max > 0 ? earned() / max : 0;
		}
	}

	/** The reference the website compares with: its best players. */
	public record Reference(double skyblockLevel, double magicalPower, int fairySouls) {
		/** What the website assumes when it cannot name them. */
		public static final Reference FALLBACK = new Reference(568, 2066, 273);
	}

	/** overall and stage compare the SkyBlock level with the reference. */
	public record Result(double overall, String stage, Reference reference, List<Card> cards) {
	}

	/** An area while it is being worked out. */
	static final class Area {
		final List<Metric> metrics = new ArrayList<>();
		final List<Group> groups = new ArrayList<>();
		boolean available = true;

		/** A part of the area: done out of "of", worth this much SkyBlock XP. */
		void metric(String label, double done, double of, double weight) {
			if (of > 0 && weight > 0) {
				metrics.add(new Metric(label, clamp(done / of), weight));
			}
		}

		/** A new list of things (a list that stays empty is not shown). */
		List<Entry> group(String title) {
			Group group = new Group(title, new ArrayList<>());
			groups.add(group);
			return group.entries();
		}
	}

	private static final Pattern TASK_LEVEL = Pattern.compile("^(.*)_(\\d+)$");
	private static JsonObject lists;

	private PvAnalysis() {
	}

	/** The fixed lists of the website. */
	static synchronized JsonObject lists() {
		if (lists == null) {
			lists = new JsonObject();
			try (InputStream in = PvAnalysis.class.getResourceAsStream("/parz/pv_analysis.json")) {
				if (in != null) {
					lists = JsonParser.parseReader(new InputStreamReader(in, StandardCharsets.UTF_8)).getAsJsonObject();
				}
			} catch (Exception e) {
				Debug.error("profile analysis lists", e);
			}
		}
		return lists;
	}

	static Result analyse(PvSummary summary, PvDetails details, Reference reference, PvExtras extras) {
		Data data = new Data(summary, details, reference, extras);
		Map<String, Consumer<Area>> areas = new HashMap<>();
		PvAreas.register(data, areas);
		PvWorldAreas.register(data, areas);

		List<Card> cards = new ArrayList<>();
		for (JsonElement element : arr(lists(), "radar")) {
			String id = element.getAsString();
			Consumer<Area> work = areas.get(id);
			if (work == null) {
				continue;
			}
			Area area = new Area();
			try {
				work.accept(area);
			} catch (RuntimeException e) {
				Debug.error("profile analysis " + id, e);
				net.parz.ParzClient.LOGGER.warn("Profile analysis: the area {} could not be worked out", id, e);
				area.available = false;
			}
			area.groups.removeIf(group -> group.entries().isEmpty());
			cards.add(new Card(id, label(id), area.available && !area.metrics.isEmpty(), area.metrics, area.groups));
		}
		double overall = reference.skyblockLevel() > 0 ? clamp(summary.level() / reference.skyblockLevel()) : 0;
		String stage = "Endgame";
		for (JsonElement element : arr(lists(), "stages")) {
			if (overall * 100 <= num(element.getAsJsonObject(), "maxPercent")) {
				stage = str(element.getAsJsonObject(), "label");
				break;
			}
		}
		return new Result(overall, stage, reference, cards);
	}

	/** Names in the pet data that are no pet of their own: they are never listed as missing and do not count. */
	private static final Set<String> NO_PETS = Set.of("DROPLET_WISP", "FROST_WISP", "GLACIAL_WISP", "EAGLE",
			"FRACTURED_MONTEZUMA_SOUL");
	/** The earlier forms of the Wisp pet; a player with any of them has the Wisp. */
	private static final Set<String> WISP_FORMS = Set.of("DROPLET_WISP", "FROST_WISP", "GLACIAL_WISP");
	private static final String WISP = "SUBZERO_WISP";

	/** The pets that count for the collection (the Bingo pet only on a Bingo profile). */
	static List<String> petTypes(boolean bingo) {
		return strings(arr(lists(), "petTypes")).stream()
				.filter(type -> !NO_PETS.contains(type) && (bingo || !type.equals("BINGO"))).toList();
	}

	/** Which pets of the collection somebody has who owns pets of these types. */
	static Set<String> collectedPets(List<PvDetails.Pet> pets) {
		Set<String> owned = new HashSet<>();
		for (PvDetails.Pet pet : pets) {
			owned.add(WISP_FORMS.contains(pet.type()) ? WISP : pet.type());
		}
		return owned;
	}

	private static String label(String id) {
		String label = str(obj(lists(), "cards"), id);
		return label.isEmpty() ? PvPets.title(id.replace('-', '_')) : label;
	}

	// ---- helpers of the areas ------------------------------------------------------------------

	static double clamp(double value) {
		return Math.max(0, Math.min(1, value));
	}

	/** An entry that is "have of need". */
	static Entry progress(String name, double have, double need) {
		return new Entry(name, need > 0 ? clamp(have / need) : 0, number(Math.min(have, need)) + " / " + number(need));
	}

	/** An entry that is either done or not. */
	static Entry done(String name, boolean done) {
		return new Entry(name, done ? 1 : 0, done ? "Done" : "Missing");
	}

	static String number(double value) {
		if (value >= 1e9) {
			return String.format(Locale.US, "%.2fB", value / 1e9);
		}
		if (value >= 1e6) {
			return String.format(Locale.US, "%.2fM", value / 1e6);
		}
		return value >= 1e5 ? String.format(Locale.US, "%.0fK", Math.floor(value / 1e3)) : String.format(Locale.US, "%,d", (long) value);
	}

	/** "SONG_FRERE_JACQUES" as words. */
	static String name(String id) {
		return PvPets.title(id.replace('-', '_').replace(':', '_').replace(' ', '_'));
	}

	static List<String> strings(JsonArray array) {
		List<String> list = new ArrayList<>(array.size());
		for (JsonElement element : array) {
			if (element.isJsonPrimitive()) {
				list.add(element.getAsString());
			}
		}
		return list;
	}

	/** The first of these objects that has something in it. */
	static JsonObject first(JsonObject... candidates) {
		for (JsonObject candidate : candidates) {
			if (candidate.size() > 0) {
				return candidate;
			}
		}
		return new JsonObject();
	}

	/** The parts of the data that several areas read. */
	static final class Data {
		final PvSummary summary;
		final PvDetails details;
		final Reference reference;
		final PvExtras extras;
		final JsonObject member;
		final boolean hasTasks;
		/** The finished SkyBlock level tasks. */
		final Set<String> tasks = new HashSet<>();
		/** The highest level reached of tasks that end in a number. */
		final Map<String, Integer> taskLevels = new HashMap<>();
		/** The objectives of the quest log, by name in lower case. */
		private final Map<String, JsonObject> objectives = new HashMap<>();

		Data(PvSummary summary, PvDetails details, Reference reference, PvExtras extras) {
			this.summary = summary;
			this.details = details;
			this.reference = reference;
			this.extras = extras;
			this.member = details.member();
			JsonObject leveling = obj(member, "leveling");
			hasTasks = leveling.has("completed_tasks");
			for (String key : new String[]{"completed_tasks", "completed"}) {
				for (String task : strings(arr(leveling, key))) {
					tasks.add(task);
					Matcher level = TASK_LEVEL.matcher(task);
					boolean numbered = level.matches() && level.group(2).length() < 9;
					taskLevels.merge(numbered ? level.group(1) : task, numbered ? Integer.parseInt(level.group(2)) : 1, Math::max);
				}
			}
			for (Map.Entry<String, JsonElement> entry : obj(member, "objectives").entrySet()) {
				if (entry.getValue().isJsonObject()) {
					objectives.put(entry.getKey().toLowerCase(Locale.ROOT), entry.getValue().getAsJsonObject());
				}
			}
		}

		/** How many of these tasks are finished. */
		int finished(JsonArray ids) {
			return (int) strings(ids).stream().filter(tasks::contains).count();
		}

		/** True if an objective is finished, wherever the game noted that. */
		boolean objective(String id) {
			if (tasks.contains(id) || complete(id)) {
				return true;
			}
			boolean prefixed = id.startsWith("OBJECTIVE_");
			String plain = prefixed ? id.substring("OBJECTIVE_".length()) : id;
			String task = id.toUpperCase(Locale.ROOT).replaceAll("[^A-Z0-9_]", "_").replaceAll("__+", "_");
			if (prefixed ? complete(plain) : tasks.contains("OBJECTIVE_" + task)) {
				return true;
			}
			// an objective that was renamed
			return plain.equalsIgnoreCase("talk_to_ryan_3")
					&& (complete("talk_to_ryan_2") || tasks.contains("OBJECTIVE_TALK_TO_RYAN_2"));
		}

		private boolean complete(String id) {
			JsonObject state = objectives.get(id.toLowerCase(Locale.ROOT));
			return state != null && str(state, "status").equals("COMPLETE");
		}
	}
}
