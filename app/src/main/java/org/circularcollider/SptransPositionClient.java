package org.circularcollider;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.CookieManager;
import java.net.CookiePolicy;
import java.net.URI;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import javax.net.ssl.HttpsURLConnection;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/** Adapt SPTrans JSON and session cookies to provider-neutral vehicle observations. */
public final class SptransPositionClient implements LivePositionController.Source {
    private static final String BASE_URL = "https://api.olhovivo.sptrans.com.br/v2.1";
    private static final int TIMEOUT_MILLISECONDS = 12000;
    private static final int MAX_RESPONSE_BYTES = 2_000_000;
    private final CookieManager cookies = new CookieManager(null, CookiePolicy.ACCEPT_ORIGINAL_SERVER);
    private final String token;
    private volatile boolean cancelled;
    private boolean authenticated;
    private JSONArray lines;

    public SptransPositionClient(String token) { this.token = token; }

    @Override public void cancel() {
        // Cancellation is requested on the UI thread. Socket cleanup remains on the worker,
        // bounded by its timeouts, so switching off cannot block offline controls.
        cancelled = true;
    }

    @Override public List<LiveVehicle> fetch(String route_id) throws LivePositionController.Failure {
        if (!route_id.matches("[0-9A-Za-z]{4}-[0-9]{2}")) {
            throw new LivePositionController.Failure("The selected route cannot be queried.", false);
        }
        try {
            if (!authenticated) { authenticate(); }
            // A session may expire between polls. Renew it once, then surface any rejection.
            try { return fetch_positions(route_id); }
            catch (HttpFailure error) {
                if (error.status != 401) { throw error; }
                cookies.getCookieStore().removeAll();
                authenticated = false;
                authenticate();
                return fetch_positions(route_id);
            }
        } catch (HttpFailure error) {
            boolean retryable = error.status == 429 || error.status >= 500;
            throw new LivePositionController.Failure("Live access failed (HTTP " + error.status + "). "
                    + (error.status == 401 ? "Check the stored token." : error.status == 403 ? "The service refused access." : "The service is unavailable."), retryable);
        } catch (IOException error) {
            throw new LivePositionController.Failure("Cannot reach live data. Check the network connection.", true);
        } catch (JSONException | IllegalArgumentException error) {
            throw new LivePositionController.Failure("The service returned unreadable live data.", true);
        }
    }

    private void authenticate() throws IOException, LivePositionController.Failure {
        String reply = request("/Login/Autenticar?token=" + URLEncoder.encode(token, "UTF-8"), true).trim();
        if (reply.equals("false")) {
            throw new LivePositionController.Failure("The API rejected the token. Check or replace it under More → Live token.", false);
        }
        if (!reply.equals("true")) {
            throw new LivePositionController.Failure("The service returned an unreadable authentication response.", true);
        }
        authenticated = true;
    }

    private List<LiveVehicle> fetch_positions(String route_id) throws IOException, JSONException, LivePositionController.Failure {
        String[] parts = route_id.split("-");
        if (lines == null) { lines = new JSONArray(request("/Linha/Buscar?termosBusca=" + parts[0], false)); }
        Map<String, LiveVehicle> vehicles = new LinkedHashMap<>();
        int matching_lines = 0;
        for (int i = 0; i < lines.length(); i++) {
            JSONObject line = lines.getJSONObject(i);
            if (!parts[0].equals(line.optString("lt")) || line.optInt("tl", -1) != Integer.parseInt(parts[1])) { continue; }
            matching_lines++;
            int code = line.getInt("cl");
            int direction = line.getInt("sl");
            if (code < 0 || (direction != 1 && direction != 2)) { throw new JSONException("Invalid line."); }
            String destination = line.getString(direction == 1 ? "tp" : "ts");
            List<LiveVehicle> observations = parse_positions(request("/Posicao/Linha?codigoLinha=" + code, false), destination);
            for (LiveVehicle vehicle : observations) {
                LiveVehicle previous = vehicles.get(vehicle.id);
                if (previous == null || previous.observed_at.isBefore(vehicle.observed_at)) { vehicles.put(vehicle.id, vehicle); }
            }
        }
        if (matching_lines == 0) {
            throw new LivePositionController.Failure("No live line code was found for this route.", false);
        }
        return Collections.unmodifiableList(new ArrayList<>(vehicles.values()));
    }

    public static List<LiveVehicle> parse_positions(String json, String destination) throws JSONException {
        JSONArray records = new JSONObject(json).getJSONArray("vs");
        List<LiveVehicle> vehicles = new ArrayList<>();
        for (int i = 0; i < records.length(); i++) {
            try {
                JSONObject record = records.getJSONObject(i);
                vehicles.add(new LiveVehicle(record.getString("p"), destination, record.getDouble("py"),
                        record.getDouble("px"), Instant.parse(record.getString("ta"))));
            } catch (JSONException | IllegalArgumentException | java.time.format.DateTimeParseException error) {
                // One damaged observation must not hide other vehicles or reach the map renderer.
            }
        }
        if (records.length() > 0 && vehicles.isEmpty()) { throw new JSONException("No valid observations."); }
        return vehicles;
    }

    private static final class HttpFailure extends IOException {
        final int status;
        HttpFailure(int status) { this.status = status; }
    }

    private String request(String path, boolean post) throws IOException {
        if (cancelled || Thread.currentThread().isInterrupted()) { throw new IOException("Cancelled."); }
        URL url = new URL(BASE_URL + path);
        URI uri = URI.create(url.toString());
        HttpsURLConnection connection = (HttpsURLConnection) url.openConnection();
        try {
            if (cancelled) { throw new IOException("Cancelled."); }
            connection.setInstanceFollowRedirects(false);
            connection.setConnectTimeout(TIMEOUT_MILLISECONDS);
            connection.setReadTimeout(TIMEOUT_MILLISECONDS);
            connection.setUseCaches(false);
            connection.setRequestMethod(post ? "POST" : "GET");
            connection.setRequestProperty("Accept", "application/json");
            connection.setRequestProperty("User-Agent", "CircularCollider/2026-12-02T0143Z");
            for (Map.Entry<String, List<String>> header : cookies.get(uri, Collections.emptyMap()).entrySet()) {
                connection.setRequestProperty(header.getKey(), String.join("; ", header.getValue()));
            }
            if (post) {
                connection.setDoOutput(true);
                connection.setFixedLengthStreamingMode(0);
                connection.getOutputStream().close();
            }
            int status = connection.getResponseCode();
            if (status != 200) { throw new HttpFailure(status); }
            cookies.put(uri, connection.getHeaderFields());
            try (InputStream input = connection.getInputStream(); ByteArrayOutputStream output = new ByteArrayOutputStream()) {
                byte[] buffer = new byte[8192];
                int count;
                while ((count = input.read(buffer)) != -1) {
                    if (cancelled || output.size() + count > MAX_RESPONSE_BYTES) { throw new IOException("Response cancelled or too large."); }
                    output.write(buffer, 0, count);
                }
                return new String(output.toByteArray(), StandardCharsets.UTF_8);
            }
        } finally {
            connection.disconnect();
        }
    }
}
