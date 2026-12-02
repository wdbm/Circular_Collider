package org.circularcollider;

import java.time.Instant;

/** One provider observation, kept separate from scheduled service. */
public final class LiveVehicle {
    public static final long STALE_SECONDS = 90;
    public static final long EXPIRY_SECONDS = 300;
    public final String id;
    public final String destination;
    public final TransitData.Point point;
    public final Instant observed_at;

    public LiveVehicle(String id, String destination, double latitude, double longitude, Instant observed_at) {
        if (id == null || !id.matches("[0-9A-Za-z-]{1,24}") || destination == null || observed_at == null
                || !Double.isFinite(latitude) || !Double.isFinite(longitude)
                || Math.abs(latitude) > 90 || Math.abs(longitude) > 180) {
            throw new IllegalArgumentException("Invalid vehicle observation.");
        }
        this.id = id;
        this.destination = destination;
        this.point = new TransitData.Point(latitude, longitude);
        this.observed_at = observed_at;
    }

    public long age_seconds(Instant now) { return Math.max(0, now.getEpochSecond() - observed_at.getEpochSecond()); }
    public boolean is_stale(Instant now) { return age_seconds(now) >= STALE_SECONDS; }
    public boolean is_visible(Instant now) {
        return observed_at.getEpochSecond() <= now.getEpochSecond() + 60 && age_seconds(now) < EXPIRY_SECONDS;
    }
}
