package org.circularcollider;

import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Offline transport records, independent of map and timetable presentation. */
public final class TransitData {
    public String retrieved;
    public final List<Route> routes = new ArrayList<>();
    public final Map<String, Stop> stops = new HashMap<>();
    public final Map<String, Service> services = new HashMap<>();

    public static final class Point {
        public final double latitude;
        public final double longitude;

        public Point(double latitude, double longitude) {
            this.latitude = latitude;
            this.longitude = longitude;
        }
    }

    public static final class Stop {
        public String id;
        public String name;
        public Point point;
    }

    public static final class Call {
        public Stop stop;
        public int offset_seconds;
        public int arrival_seconds;
        public boolean pickup_allowed;
    }

    public static final class Frequency {
        public final int start_seconds;
        public final int end_seconds;
        public final int headway_seconds;
        public final boolean exact;

        public Frequency(int start_seconds, int end_seconds, int headway_seconds, boolean exact) {
            if (start_seconds < 0 || end_seconds <= start_seconds || headway_seconds <= 0) {
                throw new IllegalArgumentException("Invalid service frequency.");
            }
            this.start_seconds = start_seconds;
            this.end_seconds = end_seconds;
            this.headway_seconds = headway_seconds;
            this.exact = exact;
        }
    }

    public static final class Pattern {
        public String id;
        public String direction;
        public String headsign;
        public Service service;
        public final List<Point> shape = new ArrayList<>();
        public final List<Call> calls = new ArrayList<>();
        public final List<Frequency> frequencies = new ArrayList<>();

        public boolean is_circular() {
            return calls.get(0).stop.id.equals(calls.get(calls.size() - 1).stop.id);
        }

        public String label() {
            return is_circular() ? "Circular · " + headsign : "Towards " + headsign;
        }
    }

    public static final class Route {
        public String id;
        public String name;
        public String colour;
        public final List<Pattern> patterns = new ArrayList<>();
    }

    public static final class Service {
        public LocalDate start_date;
        public LocalDate end_date;
        public final boolean[] weekdays = new boolean[7];
        public final Map<LocalDate, Boolean> exceptions = new HashMap<>();

        public boolean operates_on(LocalDate date) {
            if (exceptions.containsKey(date)) {
                return exceptions.get(date);
            }
            return start_date != null && !date.isBefore(start_date) && !date.isAfter(end_date)
                    && weekdays[date.getDayOfWeek().getValue() - 1];
        }

        public static LocalDate parse_date(String value) {
            return LocalDate.parse(value, DateTimeFormatter.BASIC_ISO_DATE);
        }
    }
}
