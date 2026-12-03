package justfatlard.area_rewind;

import org.junit.jupiter.api.Test;

import java.time.ZoneId;
import java.time.ZonedDateTime;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class WhenTest {
	private static final ZonedDateTime NOW = ZonedDateTime.of(2026, 12, 2, 17, 40, 12, 0, ZoneId.of("America/Los_Angeles"));

	@Test
	void timesAgo() {
		assertEquals(NOW.minusHours(3), When.parse("3h ago", NOW));
		assertEquals(NOW.minusDays(1).minusHours(6), When.parse("1d 6h ago", NOW));
		assertEquals(NOW.minusMinutes(90), When.parse("90 minutes ago", NOW));
		assertEquals(NOW.minusWeeks(2), When.parse("2w ago", NOW));
	}

	@Test
	void aClockTimeIsTheLastTimeTheClockReadIt() {
		assertEquals(NOW.withHour(4).withMinute(30).withSecond(0), When.parse("04:30", NOW));
		assertEquals(NOW.minusDays(1).withHour(18).withMinute(0).withSecond(0), When.parse("18:00", NOW));
		assertEquals(NOW.minusDays(1).withHour(4).withMinute(30).withSecond(0), When.parse("yesterday 04:30", NOW));
	}

	@Test
	void datesAndNow() {
		assertEquals(NOW, When.parse("now", NOW));
		assertEquals(ZonedDateTime.of(2026, 12, 1, 4, 30, 0, 0, NOW.getZone()), When.parse("2026-12-01 04:30", NOW));
		assertEquals(ZonedDateTime.of(2026, 12, 1, 0, 0, 0, 0, NOW.getZone()), When.parse("2026-12-01", NOW));
	}

	@Test
	void nonsenseSaysWhatWorks() {
		IllegalArgumentException thrown = assertThrows(IllegalArgumentException.class, () -> When.parse("last tuesday", NOW));
		assertEquals(true, thrown.getMessage().contains("3h ago"));
		assertThrows(IllegalArgumentException.class, () -> When.parse("3 fortnights ago", NOW));
		assertThrows(IllegalArgumentException.class, () -> When.parse("25:00", NOW));
	}
}
