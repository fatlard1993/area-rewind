package justfatlard.area_rewind;

import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZonedDateTime;
import java.time.format.DateTimeParseException;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** A past time as a restore command gives it, in the server's own time zone. */
public final class When {
	private static final Pattern AGO = Pattern.compile("((?:\\d+\\s*[a-z]+\\s*)+)ago");
	private static final Pattern PART = Pattern.compile("(\\d+)\\s*([a-z]+)");
	private static final Pattern CLOCK = Pattern.compile("(yesterday\\s+|today\\s+)?(\\d{1,2}):(\\d{2})");

	public static final String EXAMPLES = "\"3h ago\", \"1d 6h ago\", \"04:30\", \"yesterday 04:30\", \"2026-12-01 04:30\" or \"now\"";

	private When() {}

	/** The time meant, or an exception saying what was not understood. */
	public static ZonedDateTime parse(String text, ZonedDateTime now) {
		String given = text.strip().toLowerCase(Locale.ROOT).replaceAll("\\s+", " ");
		if (given.equals("now") || given.equals("latest")) return now;

		Matcher ago = AGO.matcher(given);
		if (ago.matches()) {
			Duration back = Duration.ZERO;
			Matcher part = PART.matcher(ago.group(1));
			while (part.find()) back = back.plus(unit(part.group(2)).multipliedBy(Long.parseLong(part.group(1))));
			return now.minus(back);
		}

		Matcher clock = CLOCK.matcher(given);
		if (clock.matches()) {
			LocalTime time = time(Integer.parseInt(clock.group(2)), Integer.parseInt(clock.group(3)), text);
			ZonedDateTime at = now.with(time).withSecond(0).withNano(0);
			String day = clock.group(1) == null ? "" : clock.group(1).strip();
			if (day.equals("yesterday")) return at.minusDays(1);
			// Plain "04:30" is the last time the clock read that, so it is never in the future
			if (day.isEmpty() && at.isAfter(now)) return at.minusDays(1);
			return at;
		}

		try {
			String iso = given.replace(' ', 'T');
			if (iso.length() == 10) return LocalDate.parse(iso).atStartOfDay(now.getZone());
			return LocalDateTime.parse(iso).atZone(now.getZone());
		} catch (DateTimeParseException e) {
			throw new IllegalArgumentException("Didn't understand the time \"" + text + "\": try " + EXAMPLES);
		}
	}

	private static LocalTime time(int hour, int minute, String text) {
		if (hour > 23 || minute > 59) throw new IllegalArgumentException("\"" + text + "\" is not a time of day");
		return LocalTime.of(hour, minute);
	}

	private static Duration unit(String unit) {
		return switch (unit) {
			case "m", "min", "mins", "minute", "minutes" -> Duration.ofMinutes(1);
			case "h", "hr", "hrs", "hour", "hours" -> Duration.ofHours(1);
			case "d", "day", "days" -> Duration.ofDays(1);
			case "w", "week", "weeks" -> Duration.ofDays(7);
			default -> throw new IllegalArgumentException("\"" + unit + "\" is not a unit of time: use m, h, d or w");
		};
	}
}
