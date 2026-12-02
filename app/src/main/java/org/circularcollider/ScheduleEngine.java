package org.circularcollider;

import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/** Compute service windows without inventing exact departures from headways. */
public final class ScheduleEngine {
    public static final ZoneId SERVICE_ZONE = ZoneId.of("America/Sao_Paulo");

    public static final class Window {
        public final ZonedDateTime start;
        public final ZonedDateTime end;
        public final int headway_seconds;
        public final boolean exact;

        Window(ZonedDateTime start, ZonedDateTime end, int headway_seconds, boolean exact) {
            this.start = start;
            this.end = end;
            this.headway_seconds = headway_seconds;
            this.exact = exact;
        }
    }

    public List<Window> upcoming(TransitData.Pattern pattern, int call_index, ZonedDateTime requested, int limit) {
        if (call_index < 0 || call_index >= pattern.calls.size() || limit < 1) {
            throw new IllegalArgumentException("Specify a valid stop occurrence and positive result limit.");
        }
        TransitData.Call call = pattern.calls.get(call_index);
        List<Window> windows = new ArrayList<>();
        // The last call of a circular trip is an arrival, not another boarding departure.
        if (!call.pickup_allowed || call_index == pattern.calls.size() - 1) {
            return windows;
        }
        ZonedDateTime now = requested.withZoneSameInstant(SERVICE_ZONE);
        int maximum_seconds = call.arrival_seconds;
        for (TransitData.Frequency frequency : pattern.frequencies) {
            maximum_seconds = Math.max(maximum_seconds, frequency.end_seconds + call.offset_seconds);
        }
        int previous_days = maximum_seconds / 86400 + 1;
        // A full week covers the next weekday service after a weekend.
        for (int day_offset = -previous_days; day_offset <= 7; day_offset++) {
            LocalDate date = now.toLocalDate().plusDays(day_offset);
            if (!pattern.service.operates_on(date)) {
                continue;
            }
            ZonedDateTime midnight = date.atStartOfDay(SERVICE_ZONE);
            if (pattern.frequencies.isEmpty()) {
                ZonedDateTime arrival = midnight.plusSeconds(call.arrival_seconds);
                if (!arrival.isBefore(now)) {
                    windows.add(new Window(arrival, arrival, 0, true));
                }
            }
            for (TransitData.Frequency frequency : pattern.frequencies) {
                if (frequency.exact) {
                    for (int seconds = frequency.start_seconds; seconds < frequency.end_seconds; seconds += frequency.headway_seconds) {
                        ZonedDateTime arrival = midnight.plusSeconds(seconds + call.offset_seconds);
                        if (!arrival.isBefore(now)) {
                            windows.add(new Window(arrival, arrival, frequency.headway_seconds, true));
                        }
                    }
                } else {
                    ZonedDateTime start = midnight.plusSeconds(frequency.start_seconds + call.offset_seconds);
                    ZonedDateTime end = midnight.plusSeconds(frequency.end_seconds + call.offset_seconds);
                    if (end.isAfter(now)) {
                        windows.add(new Window(start, end, frequency.headway_seconds, false));
                    }
                }
            }
        }
        windows.sort(Comparator.comparing(window -> window.start));
        return new ArrayList<>(windows.subList(0, Math.min(limit, windows.size())));
    }
}
