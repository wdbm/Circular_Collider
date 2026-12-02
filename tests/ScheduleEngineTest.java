package org.circularcollider;

import java.time.LocalDate;
import java.time.ZonedDateTime;
import java.util.List;

public final class ScheduleEngineTest {
    private static int assertions;
    private static final ScheduleEngine ENGINE = new ScheduleEngine();

    private static void check(boolean condition, String message) {
        assertions++;
        if (!condition) { throw new AssertionError(message); }
    }

    private static TransitData.Pattern pattern(boolean sunday) {
        TransitData.Pattern pattern = new TransitData.Pattern();
        pattern.service = new TransitData.Service();
        pattern.service.start_date = LocalDate.of(2026, 1, 1);
        pattern.service.end_date = LocalDate.of(2027, 6, 1);
        for (int day = 0; day < 7; day++) { pattern.service.weekdays[day] = sunday || day < 5; }
        for (int i = 0; i < 3; i++) {
            TransitData.Call call = new TransitData.Call();
            call.offset_seconds = i * 600;
            call.arrival_seconds = 14400 + call.offset_seconds;
            call.pickup_allowed = true;
            pattern.calls.add(call);
        }
        return pattern;
    }

    private static ZonedDateTime time(String value) {
        return ZonedDateTime.parse(value + "-03:00[America/Sao_Paulo]");
    }

    public static void main(String[] args) {
        TransitData.Pattern frequency = pattern(false);
        frequency.frequencies.add(new TransitData.Frequency(14400, 18000, 1200, false));
        List<ScheduleEngine.Window> windows = ENGINE.upcoming(frequency, 1, time("2026-11-27T04:35:00"), 3);
        check(!windows.get(0).exact, "Frequency service must not become an exact next-bus prediction.");
        check(windows.get(0).start.equals(time("2026-11-27T04:10:00")), "Stop offset must shift the frequency window.");
        check(windows.get(0).end.equals(time("2026-11-27T05:10:00")), "Window end must retain the stop offset.");
        check(windows.get(0).headway_seconds == 1200, "Published headway must be preserved.");
        check(windows.get(1).start.getDayOfMonth() == 30, "Weekday route must skip weekend service.");
        check(ENGINE.upcoming(frequency, 1, time("2026-11-27T05:10:00"), 1).get(0).start.getDayOfMonth() == 30, "Frequency end is exclusive.");
        check(ENGINE.upcoming(frequency, 2, time("2026-11-27T04:00:00"), 3).isEmpty(), "Final arrival is not a boarding departure.");
        frequency.calls.get(1).pickup_allowed = false;
        check(ENGINE.upcoming(frequency, 1, time("2026-11-27T04:00:00"), 3).isEmpty(), "No-pickup restrictions must be respected.");

        TransitData.Pattern overnight = pattern(false);
        overnight.frequencies.add(new TransitData.Frequency(23 * 3600, 26 * 3600, 1800, false));
        windows = ENGINE.upcoming(overnight, 1, time("2026-11-28T01:00:00"), 1);
        check(windows.get(0).start.toLocalDate().equals(LocalDate.of(2026, 11, 27)), "Friday service after midnight must remain available on Saturday.");
        check(windows.get(0).end.equals(time("2026-11-28T02:10:00")), "GTFS times beyond 24:00 must be retained.");
        ZonedDateTime utc = ZonedDateTime.parse("2026-11-28T04:00:00Z");
        check(ENGINE.upcoming(overnight, 1, utc, 1).get(0).end.equals(windows.get(0).end), "Device timezone must not alter São Paulo service.");

        TransitData.Pattern sunday = pattern(true);
        sunday.frequencies.add(new TransitData.Frequency(3600, 7140, 3600, false));
        check(ENGINE.upcoming(sunday, 0, time("2026-11-29T00:00:00"), 1).get(0).start.getDayOfMonth() == 29, "Sunday service must be available.");
        sunday.service.exceptions.put(LocalDate.of(2026, 11, 29), false);
        check(ENGINE.upcoming(sunday, 0, time("2026-11-29T00:00:00"), 1).get(0).start.getDayOfMonth() == 30, "Removed holiday service must override weekdays.");
        frequency.service.exceptions.put(LocalDate.of(2026, 11, 29), true);
        check(ENGINE.upcoming(frequency, 0, time("2026-11-29T00:00:00"), 1).get(0).start.getDayOfMonth() == 29, "Added holiday service must override weekdays.");
        check(ENGINE.upcoming(sunday, 0, time("2027-06-03T00:00:00"), 1).isEmpty(), "Expired calendars must not produce service.");

        TransitData.Pattern exact = pattern(true);
        exact.frequencies.add(new TransitData.Frequency(14400, 18000, 1200, true));
        windows = ENGINE.upcoming(exact, 1, time("2026-11-29T04:11:00"), 2);
        check(windows.get(0).exact, "Exact frequencies must remain scheduled.");
        check(windows.get(0).start.equals(time("2026-11-29T04:30:00")), "Exact departures must use the source anchor and headway.");
        check(windows.get(1).start.equals(time("2026-11-29T04:50:00")), "Subsequent exact departure must be calculated correctly.");
        TransitData.Pattern fixed = pattern(true);
        check(ENGINE.upcoming(fixed, 1, time("2026-11-29T00:00:00"), 1).get(0).start.equals(time("2026-11-29T04:10:00")), "Non-frequency trips must use their actual stop time.");
        boolean invalid = false;
        try { new TransitData.Frequency(0, 10, 0, false); }
        catch (IllegalArgumentException expected) { invalid = true; }
        check(invalid, "Invalid headways must be rejected.");
        System.out.println("Passed " + assertions + " timetable assertions.");
    }
}
