package org.circularcollider;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.DatePickerDialog;
import android.app.TimePickerDialog;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.res.Configuration;
import android.graphics.Color;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.TextWatcher;
import android.text.InputType;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;
import java.text.Normalizer;
import java.time.LocalDate;
import java.time.Instant;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.Collections;
import java.util.concurrent.Executors;

/** Present offline routes, saved stop occurrences and frequency-based service windows. */
public final class MainActivity extends Activity {
    private static final int INK = Color.rgb(25, 52, 50);
    private static final int TEAL = Color.rgb(23, 107, 103);
    private static final DateTimeFormatter CLOCK = DateTimeFormatter.ofPattern("HH:mm", Locale.UK);
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("EEE d MMM", Locale.UK);
    private TransitData data;
    private TransitData.Route route;
    private TransitData.Pattern pattern;
    private CampusMapView map;
    private Spinner route_selector;
    private Spinner direction_selector;
    private TextView summary;
    private TextView arrivals;
    private TextView time_label;
    private Button stop_button;
    private Button save_button;
    private Button date_button;
    private Button live_button;
    private TextView live_status;
    private SecureTokenStore token_store;
    private LivePositionController live_controller;
    private List<LiveVehicle> live_vehicles = Collections.emptyList();
    private boolean live_enabled;
    private boolean resumed;
    private String live_route_id;
    private String live_message;
    private AlertDialog token_dialog;
    private final Runnable live_age_refresh = new Runnable() {
        @Override public void run() {
            update_live_display();
            if (resumed && live_enabled) { handler.postDelayed(this, 10000); }
        }
    };
    private CheckBox all_routes;
    private int call_index;
    private boolean updating;
    private boolean auto_now = true;
    private ZonedDateTime chosen_time;
    private SharedPreferences preferences;
    private Set<String> favourites;
    private final ScheduleEngine engine = new ScheduleEngine();
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable refresh = new Runnable() {
        @Override public void run() {
            if (data != null) { update_times(); }
            handler.postDelayed(this, 30000);
        }
    };

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        preferences = getSharedPreferences("selections", MODE_PRIVATE);
        token_store = new SecureTokenStore(this);
        live_enabled = state != null && state.getBoolean("live_enabled", false);
        live_controller = new LivePositionController(Executors.newSingleThreadScheduledExecutor(),
                action -> handler.post(action), new LivePositionController.Listener() {
            @Override public void positions(List<LiveVehicle> vehicles) {
                live_vehicles = vehicles;
                live_message = null;
                update_live_display();
            }
            @Override public void failure(String message, boolean retrying) {
                live_message = message + (retrying ? " Retrying automatically." : " Switch live mode off and on to retry.");
                update_live_display();
            }
        });
        favourites = new HashSet<>(preferences.getStringSet("saved_stops", new HashSet<>()));
        if (state != null && state.containsKey("chosen_time")) {
            auto_now = state.getBoolean("auto_now", true);
            chosen_time = ZonedDateTime.parse(state.getString("chosen_time"));
        }
        TextView loading = text("Loading offline campus map…", 18, true);
        loading.setGravity(Gravity.CENTER);
        setContentView(loading);
        new Thread(() -> {
            try {
                TransitData loaded_data = AssetRepository.load_transport(this);
                List<AssetRepository.MapFeature> features = AssetRepository.load_map(this);
                runOnUiThread(() -> {
                    if (isDestroyed()) { return; }
                    data = loaded_data;
                    build_interface(features, state);
                });
            } catch (java.io.IOException | org.json.JSONException | IllegalArgumentException error) {
                runOnUiThread(() -> {
                    if (isDestroyed()) { return; }
                    TextView failure = text("The bundled map could not be loaded. Reinstall the application from a complete build.\n\n" + error.getMessage(), 17, false);
                    setContentView(failure);
                });
            }
        }, "offline-assets").start();
    }

    private int dp(float value) { return Math.round(value * getResources().getDisplayMetrics().density); }

    private TextView text(String value, float size, boolean bold) {
        TextView view = new TextView(this);
        view.setText(value);
        view.setTextSize(size);
        view.setTextColor(INK);
        view.setPadding(dp(12), dp(5), dp(12), dp(5));
        if (bold) { view.setTypeface(null, Typeface.BOLD); }
        return view;
    }

    private LinearLayout column() {
        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        return layout;
    }

    private LinearLayout row() {
        LinearLayout layout = new LinearLayout(this);
        layout.setGravity(Gravity.CENTER_VERTICAL);
        return layout;
    }

    private Button button(String title, Runnable action) {
        Button button = new Button(this);
        button.setText(title);
        button.setAllCaps(false);
        button.setTextSize(13);
        button.setMinWidth(0);
        button.setMinimumWidth(0);
        button.setMinHeight(dp(48));
        button.setPadding(dp(8), 0, dp(8), 0);
        button.setOnClickListener(view -> action.run());
        return button;
    }

    private void equal(LinearLayout row, View child) {
        row.addView(child, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
    }

    private void build_interface(List<AssetRepository.MapFeature> features, Bundle state) {
        LinearLayout root = column();
        root.setBackgroundColor(Color.WHITE);
        LinearLayout header = row();
        header.setBackgroundColor(INK);
        TextView title = text("Circular Collider", 21, true);
        title.setSingleLine(true);
        title.setEllipsize(TextUtils.TruncateAt.END);
        title.setTextColor(Color.WHITE);
        header.addView(title, new LinearLayout.LayoutParams(0, dp(52), 1));
        live_button = button("Live", this::toggle_live);
        live_button.setContentDescription("Switch on live vehicle positions");
        header.addView(live_button);
        Button more = button("More…", this::show_more);
        more.setContentDescription("Saved stops, data sources and help");
        header.addView(more);
        root.addView(header);
        live_status = text("", 12, false);
        live_status.setVisibility(View.GONE);
        live_status.setMinHeight(dp(48));
        live_status.setOnClickListener(view -> show_live_vehicles());
        live_status.setFocusable(true);
        root.addView(live_status);
        map = new CampusMapView(this, data, features);
        FrameLayout map_frame = new FrameLayout(this);
        map_frame.addView(map, new FrameLayout.LayoutParams(-1, -1));
        LinearLayout map_controls = column();
        Button zoom_in = button("+", () -> map.change_zoom(1.5f));
        zoom_in.setContentDescription("Zoom in");
        Button zoom_out = button("−", () -> map.change_zoom(1 / 1.5f));
        zoom_out.setContentDescription("Zoom out");
        Button fit = button("Fit", () -> map.fit_route());
        fit.setContentDescription("Fit selected route");
        map_controls.addView(zoom_in);
        map_controls.addView(zoom_out);
        map_controls.addView(fit);
        FrameLayout.LayoutParams control_params = new FrameLayout.LayoutParams(dp(48), -2, Gravity.RIGHT | Gravity.TOP);
        control_params.setMargins(0, dp(4), dp(5), 0);
        map_frame.addView(map_controls, control_params);

        LinearLayout selectors = column();
        LinearLayout route_row = row();
        TextView route_label = text("Route", 14, true);
        route_row.addView(route_label);
        route_selector = new Spinner(this);
        route_selector.setContentDescription("Select bus route");
        route_selector.setMinimumHeight(dp(48));
        List<String> route_names = new ArrayList<>();
        for (TransitData.Route candidate : data.routes) { route_names.add(candidate.id); }
        route_selector.setAdapter(adapter(route_names));
        route_row.addView(route_selector, new LinearLayout.LayoutParams(0, -2, 1));
        all_routes = new CheckBox(this);
        all_routes.setText("All routes");
        all_routes.setTextSize(13);
        all_routes.setChecked(preferences.getBoolean("all_routes", false));
        route_row.addView(all_routes);
        selectors.addView(route_row);
        direction_selector = new Spinner(this);
        direction_selector.setContentDescription("Select direction");
        direction_selector.setMinimumHeight(dp(48));
        selectors.addView(direction_selector);

        LinearLayout details = column();
        stop_button = button("Select stop…", this::show_stops);
        stop_button.setGravity(Gravity.LEFT | Gravity.CENTER_VERTICAL);
        stop_button.setTextSize(15);
        stop_button.setPadding(dp(12), dp(4), dp(12), dp(4));
        details.addView(stop_button);
        LinearLayout stop_actions = row();
        save_button = button("Save stop", this::toggle_saved);
        equal(stop_actions, save_button);
        equal(stop_actions, button("Locate", () -> map.focus_stop()));
        equal(stop_actions, button("Timetable…", this::show_timetable));
        details.addView(stop_actions);
        LinearLayout date_row = row();
        date_button = button("Date and time…", this::choose_time);
        date_row.addView(date_button, new LinearLayout.LayoutParams(0, -2, 1));
        date_row.addView(button("Now", () -> { auto_now = true; update_times(); }));
        details.addView(date_row);
        time_label = text("", 12, false);
        details.addView(time_label);
        arrivals = text("", 16, true);
        arrivals.setTextIsSelectable(true);
        details.addView(arrivals);
        summary = text("", 12, false);
        summary.setTextIsSelectable(true);
        details.addView(summary);

        boolean landscape = getResources().getConfiguration().orientation == Configuration.ORIENTATION_LANDSCAPE;
        if (landscape) {
            LinearLayout body = row();
            body.addView(map_frame, new LinearLayout.LayoutParams(0, -1, 1));
            LinearLayout panel = column();
            panel.addView(selectors);
            panel.addView(details);
            ScrollView scroll = new ScrollView(this);
            scroll.addView(panel);
            body.addView(scroll, new LinearLayout.LayoutParams(dp(330), -1));
            root.addView(body, new LinearLayout.LayoutParams(-1, 0, 1));
        } else {
            root.addView(selectors);
            root.addView(map_frame, new LinearLayout.LayoutParams(-1, 0, 1));
            ScrollView scroll = new ScrollView(this);
            scroll.setFillViewport(true);
            scroll.addView(details);
            root.addView(scroll, new LinearLayout.LayoutParams(-1, dp(276)));
        }
        TextView attribution = text("© OpenStreetMap contributors · SPTrans · Offline", 10, false);
        attribution.setGravity(Gravity.CENTER);
        attribution.setOnClickListener(view -> show_sources());
        attribution.setContentDescription("Map attribution and data sources");
        root.addView(attribution);
        setContentView(root);

        String stored_route = preferences.getString("route", "8085-10");
        int route_index = 3;
        for (int i = 0; i < data.routes.size(); i++) {
            if (data.routes.get(i).id.equals(stored_route)) { route_index = i; }
        }
        route_selector.setSelection(route_index);
        select_route(route_index, true);
        route_selector.setOnItemSelectedListener(listener(position -> {
            if (route != data.routes.get(position)) { select_route(position, false); }
        }));
        direction_selector.setOnItemSelectedListener(listener(position -> {
            if (!updating && pattern != route.patterns.get(position)) {
                pattern = route.patterns.get(position);
                call_index = 0;
                update_selection();
            }
        }));
        all_routes.setOnCheckedChangeListener((view, checked) -> update_selection());
        if (state != null) {
            float[] viewport = state.getFloatArray("viewport");
            map.post(() -> map.restore_viewport(viewport));
        }
    }

    private AdapterView.OnItemSelectedListener listener(java.util.function.IntConsumer action) {
        return new AdapterView.OnItemSelectedListener() {
            @Override public void onItemSelected(AdapterView<?> parent, View view, int position, long id) { action.accept(position); }
            @Override public void onNothingSelected(AdapterView<?> parent) { }
        };
    }

    private ArrayAdapter<String> adapter(List<String> values) {
        ArrayAdapter<String> adapter = new ArrayAdapter<String>(this, android.R.layout.simple_spinner_item, values) {
            @Override public View getView(int position, View recycled, ViewGroup parent) {
                TextView label = (TextView) super.getView(position, recycled, parent);
                // A fixed circular direction must remain readable when its selector is disabled.
                label.setTextColor(INK);
                return label;
            }
        };
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        return adapter;
    }

    private void select_route(int index, boolean restore) {
        updating = true;
        route = data.routes.get(index);
        int direction_index = restore ? preferences.getInt("direction", 0) : 0;
        direction_index = Math.max(0, Math.min(route.patterns.size() - 1, direction_index));
        pattern = route.patterns.get(direction_index);
        call_index = restore ? Math.max(0, Math.min(pattern.calls.size() - 1, preferences.getInt("stop", 0))) : 0;
        List<String> labels = new ArrayList<>();
        for (TransitData.Pattern candidate : route.patterns) { labels.add(candidate.label()); }
        direction_selector.setAdapter(adapter(labels));
        direction_selector.setSelection(direction_index);
        direction_selector.setEnabled(route.patterns.size() > 1);
        updating = false;
        update_selection();
    }

    private void update_selection() {
        if (pattern == null) { return; }
        TransitData.Call call = pattern.calls.get(call_index);
        stop_button.setText((call_index + 1) + ". " + call.stop.name + "  ▾");
        stop_button.setContentDescription("Select stop. Current stop " + (call_index + 1) + " of " + pattern.calls.size() + ", " + call.stop.name);
        save_button.setText(favourites.contains(saved_key()) ? "Unsave stop" : "Save stop");
        map.set_selection(route, pattern, call_index, all_routes.isChecked(), index -> {
            call_index = index;
            update_selection();
        });
        preferences.edit().putString("route", route.id).putInt("direction", route.patterns.indexOf(pattern))
                .putInt("stop", call_index).putBoolean("all_routes", all_routes.isChecked()).apply();
        update_times();
        if (live_enabled && !route.id.equals(live_route_id)) { start_live(); }
    }

    private void toggle_live() {
        if (live_enabled) { stop_live(); return; }
        if (!token_store.has_token()) { show_token(true); return; }
        live_enabled = true;
        start_live();
    }

    private void stop_live() {
        live_enabled = false;
        live_controller.stop();
        live_route_id = null;
        live_vehicles = Collections.emptyList();
        handler.removeCallbacks(live_age_refresh);
        update_live_display();
    }

    private void start_live() {
        if (!resumed || !live_enabled || route == null) { return; }
        live_controller.stop();
        live_route_id = route.id;
        live_vehicles = Collections.emptyList();
        live_message = "Connecting…";
        try {
            String token = token_store.load();
            if (token == null) { stop_live(); show_token(true); return; }
            live_controller.start(new SptransPositionClient(token), route.id);
        } catch (java.security.GeneralSecurityException | java.io.IOException error) {
            live_message = "The stored token cannot be read. Replace it under More → Live token.";
        }
        update_live_display();
        handler.removeCallbacks(live_age_refresh);
        handler.postDelayed(live_age_refresh, 10000);
    }

    private List<LiveVehicle> visible_vehicles() {
        List<LiveVehicle> visible = new ArrayList<>();
        Instant now = Instant.now();
        for (LiveVehicle vehicle : live_vehicles) {
            if (vehicle.is_visible(now)) { visible.add(vehicle); }
        }
        return visible;
    }

    private void update_live_display() {
        if (map == null || live_button == null) { return; }
        live_button.setText(live_enabled ? "Stop live" : "Live");
        live_button.setContentDescription(live_enabled ? "Switch off live vehicle positions" : "Switch on live vehicle positions");
        live_status.setVisibility(live_enabled ? View.VISIBLE : View.GONE);
        List<LiveVehicle> visible = live_enabled && resumed ? visible_vehicles() : Collections.emptyList();
        map.set_live_vehicles(visible);
        if (!live_enabled) { return; }
        int stale_count = 0;
        long oldest_seconds = 0;
        Instant now = Instant.now();
        for (LiveVehicle vehicle : visible) {
            if (vehicle.is_stale(now)) { stale_count++; }
            oldest_seconds = Math.max(oldest_seconds, vehicle.age_seconds(now));
        }
        String observations = visible.isEmpty()
                ? (live_vehicles.isEmpty() ? "No vehicle positions to display." : "No recent positions; observations expire after 5 min.")
                : visible.size() + " buses · oldest " + oldest_seconds + " s" + (stale_count > 0 ? " · " + stale_count + " stale" : "") + " · B = bus";
        String status = "Live now · " + (route == null ? "" : route.id) + " · all directions\n"
                + (live_message == null ? observations : live_message + (visible.isEmpty() ? "" : "\n" + observations));
        live_status.setText(status);
        live_status.setContentDescription(status + ". Select for vehicle details.");
    }

    private void show_live_vehicles() {
        StringBuilder message = new StringBuilder("Positions are current observations for all directions of the selected route. Planning time affects the timetable only.\n\n");
        Instant now = Instant.now();
        List<LiveVehicle> vehicles = live_enabled ? visible_vehicles() : Collections.emptyList();
        if (!live_enabled) { message.append("Select Live to connect."); }
        else if (vehicles.isEmpty()) { message.append(live_message == null ? "No recent vehicles reported. This does not establish whether the route is operating." : live_message); }
        for (LiveVehicle vehicle : vehicles) {
            message.append("Bus ").append(vehicle.id).append(" · ").append(vehicle.destination)
                    .append("\nObserved ").append(vehicle.age_seconds(now)).append(" s ago")
                    .append(vehicle.is_stale(now) ? " · Stale" : "")
                    .append(String.format(Locale.UK, "\n%.5f, %.5f\n\n", vehicle.point.latitude, vehicle.point.longitude));
        }
        TextView content = text(message.toString(), 15, false);
        content.setTextIsSelectable(true);
        ScrollView scroll = new ScrollView(this);
        scroll.addView(content);
        new AlertDialog.Builder(this).setTitle("Live vehicles · " + route.id).setView(scroll).setPositiveButton("Close", null).show();
    }

    private void show_token(boolean connect) {
        if (token_dialog != null && token_dialog.isShowing()) { return; }
        LinearLayout layout = column();
        layout.setPadding(dp(12), dp(8), dp(12), dp(8));
        layout.addView(text((token_store.has_token() ? "A token is stored. Specify a replacement below." : "Specify the SPTrans application token from Meus Aplicativos → Chave.")
                + "\nThe token is encrypted on this device and excluded from backup.", 14, false));
        EditText input = new EditText(this);
        input.setHint("SPTrans token");
        input.setContentDescription("SPTrans access token");
        input.setSingleLine(true);
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        input.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS);
        input.setSaveEnabled(false);
        layout.addView(input);
        token_dialog = new AlertDialog.Builder(this).setTitle("Live position token").setView(layout)
                .setNegativeButton("Cancel", null).setPositiveButton(connect ? "Save and connect" : "Save token", null)
                .setNeutralButton("Delete token", null).create();
        token_dialog.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        token_dialog.setOnDismissListener(dialog -> input.setText(""));
        token_dialog.setOnShowListener(dialog -> {
            token_dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setEnabled(token_store.has_token());
            token_dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener(view -> {
                new AlertDialog.Builder(this).setTitle("Delete stored token?")
                        .setMessage("Live mode will stop. The token can be specified again later.")
                        .setNegativeButton("Cancel", null).setPositiveButton("Delete", (confirmation, which) -> {
                            try { token_store.clear(); stop_live(); token_dialog.dismiss(); }
                            catch (java.io.IOException error) { input.setError("The token could not be deleted. Try again."); }
                        }).show();
            });
            token_dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(view -> {
                try {
                    token_store.save(input.getText().toString());
                    input.setText("");
                    token_dialog.dismiss();
                    if (connect || live_enabled) { live_enabled = true; start_live(); }
                } catch (IllegalArgumentException error) {
                    input.setError("Specify one token without internal spaces or line breaks.");
                } catch (java.security.GeneralSecurityException | java.io.IOException error) {
                    input.setError("The token could not be saved securely. Try again.");
                }
            });
        });
        token_dialog.show();
    }

    private ZonedDateTime requested_time() {
        return auto_now || chosen_time == null ? ZonedDateTime.now(ScheduleEngine.SERVICE_ZONE) : chosen_time;
    }

    private String format_window(ScheduleEngine.Window window, ZonedDateTime requested) {
        String prefix = window.start.toLocalDate().equals(requested.toLocalDate()) ? "" : DAY.format(window.start) + " · ";
        if (window.exact) { return prefix + CLOCK.format(window.start) + " · Scheduled"; }
        String end = window.end.toLocalDate().equals(window.start.toLocalDate()) ? CLOCK.format(window.end) : DAY.format(window.end) + " " + CLOCK.format(window.end);
        return prefix + CLOCK.format(window.start) + "–" + end + " · about every "
                + Math.round(window.headway_seconds / 60.0) + " min";
    }

    private void update_times() {
        if (pattern == null) { return; }
        ZonedDateTime requested = requested_time();
        date_button.setText(DAY.format(requested) + " · " + CLOCK.format(requested) + "…");
        time_label.setText((auto_now ? "Current time" : "Planning time") + " · São Paulo (UTC−03:00)");
        List<ScheduleEngine.Window> windows = engine.upcoming(pattern, call_index, requested, 3);
        StringBuilder message = new StringBuilder();
        if (call_index == pattern.calls.size() - 1) {
            message.append("End of route. Select the first stop or another direction to board.");
        } else if (!pattern.calls.get(call_index).pickup_allowed) {
            message.append("Boarding is not available at this stop.");
        } else if (windows.isEmpty()) {
            message.append("No service listed in the next seven days.");
        } else {
            message.append("Estimated arrival windows\n");
            for (int i = 0; i < windows.size(); i++) {
                if (i > 0) { message.append("\n"); }
                message.append(format_window(windows.get(i), requested));
            }
        }
        arrivals.setText(message);
        String note = "Frequency estimates, not live arrivals. Stop offsets follow the published feed; traffic can change journey times.\nSnapshot: " + data.retrieved + ". Holiday exceptions are not supplied.";
        if (route.id.equals("8022-10")) {
            note = "8022-10: this feed lists overnight service only, including Sundays. Check the official timetable for daytime service.\n" + note;
        }
        if (pattern.service.end_date != null && requested.toLocalDate().isAfter(pattern.service.end_date)) {
            note = "The timetable has expired. A new data snapshot is required.\n" + note;
        }
        if (java.time.temporal.ChronoUnit.DAYS.between(LocalDate.parse(data.retrieved), requested.toLocalDate()) > 30) {
            note = "This snapshot is more than 30 days old for the selected date. Verify service with SPTrans.\n" + note;
        }
        summary.setText(note);
    }

    private static String normalise(String value) {
        return Normalizer.normalize(value, Normalizer.Form.NFD).replaceAll("\\p{M}", "").toLowerCase(Locale.ROOT);
    }

    private void show_stops() {
        LinearLayout layout = column();
        EditText search = new EditText(this);
        search.setSingleLine(true);
        search.setHint("Search stop name or number");
        search.setContentDescription("Search stops");
        layout.addView(search);
        ListView list = new ListView(this);
        layout.addView(list, new LinearLayout.LayoutParams(-1, dp(320)));
        List<Integer> indices = new ArrayList<>();
        List<String> labels = new ArrayList<>();
        ArrayAdapter<String> rows = new ArrayAdapter<>(this, android.R.layout.simple_list_item_1, labels);
        list.setAdapter(rows);
        Runnable filter = () -> {
            indices.clear();
            rows.clear();
            String query = normalise(search.getText().toString().trim());
            for (int i = 0; i < pattern.calls.size(); i++) {
                String label = (i + 1) + ". " + pattern.calls.get(i).stop.name;
                if (i == pattern.calls.size() - 1) { label += " (end of route)"; }
                if (normalise(label).contains(query)) { indices.add(i); rows.add(label); }
            }
            rows.notifyDataSetChanged();
        };
        filter.run();
        search.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence value, int start, int count, int after) { }
            @Override public void onTextChanged(CharSequence value, int start, int before, int count) { filter.run(); }
            @Override public void afterTextChanged(Editable value) { }
        });
        AlertDialog dialog = new AlertDialog.Builder(this).setTitle(route.id + " · " + pattern.calls.size() + " stops")
                .setView(layout).setNegativeButton("Close", null).create();
        list.setOnItemClickListener((parent, view, position, id) -> {
            call_index = indices.get(position);
            update_selection();
            map.focus_stop();
            dialog.dismiss();
        });
        dialog.show();
        list.setSelection(call_index);
    }

    private String saved_key() { return pattern.id + ":" + call_index; }

    private void toggle_saved() {
        String key = saved_key();
        if (!favourites.remove(key)) { favourites.add(key); }
        preferences.edit().putStringSet("saved_stops", new HashSet<>(favourites)).apply();
        update_selection();
    }

    private void show_saved() {
        List<String> labels = new ArrayList<>();
        List<Runnable> actions = new ArrayList<>();
        for (int r = 0; r < data.routes.size(); r++) {
            final int route_index = r;
            TransitData.Route candidate = data.routes.get(r);
            for (int p = 0; p < candidate.patterns.size(); p++) {
                final int pattern_index = p;
                TransitData.Pattern trip = candidate.patterns.get(p);
                for (int c = 0; c < trip.calls.size(); c++) {
                    final int stop_index = c;
                    if (!favourites.contains(trip.id + ":" + c)) { continue; }
                    labels.add(candidate.id + " · " + trip.label() + "\n" + (c + 1) + ". " + trip.calls.get(c).stop.name);
                    actions.add(() -> {
                        route_selector.setSelection(route_index);
                        select_route(route_index, false);
                        pattern = route.patterns.get(pattern_index);
                        direction_selector.setSelection(pattern_index);
                        call_index = stop_index;
                        update_selection();
                        map.focus_stop();
                    });
                }
            }
        }
        if (labels.isEmpty()) {
            new AlertDialog.Builder(this).setTitle("Saved stops").setMessage("Select a stop, then select Save stop to keep its route and direction here.").setPositiveButton("Close", null).show();
            return;
        }
        new AlertDialog.Builder(this).setTitle("Saved stops").setItems(labels.toArray(new String[0]), (dialog, index) -> actions.get(index).run()).setNegativeButton("Close", null).show();
    }

    private void choose_time() {
        ZonedDateTime current = requested_time();
        new DatePickerDialog(this, (view, year, month, day) -> {
            new TimePickerDialog(this, (time_view, hour, minute) -> {
                chosen_time = LocalDate.of(year, month + 1, day).atTime(hour, minute).atZone(ScheduleEngine.SERVICE_ZONE);
                auto_now = false;
                update_times();
            }, current.getHour(), current.getMinute(), true).show();
        }, current.getYear(), current.getMonthValue() - 1, current.getDayOfMonth()).show();
    }

    private void show_timetable() {
        ZonedDateTime requested = requested_time();
        List<ScheduleEngine.Window> windows = engine.upcoming(pattern, call_index, requested.toLocalDate().atStartOfDay(ScheduleEngine.SERVICE_ZONE), 150);
        List<String> rows = new ArrayList<>();
        for (ScheduleEngine.Window window : windows) {
            if (window.start.toLocalDate().isAfter(requested.toLocalDate())) { continue; }
            rows.add(format_window(window, requested));
        }
        String message = rows.isEmpty() ? "No boarding service listed on this date." : String.join("\n\n", rows);
        TextView content = text(message + "\n\nFrequency estimates; no live predictions. Holiday exceptions are not supplied.", 16, false);
        content.setTextIsSelectable(true);
        ScrollView scroll = new ScrollView(this);
        scroll.addView(content);
        new AlertDialog.Builder(this).setTitle(route.id + " · " + DAY.format(requested)).setView(scroll)
                .setPositiveButton("Close", null).setNeutralButton("Official timetable", (dialog, which) -> open_official()).show();
    }

    private void show_more() {
        new AlertDialog.Builder(this).setTitle("Circular Collider").setItems(new String[] {"Saved stops…", "Official route timetable", "Data sources and help…", "Live token…", "Live vehicles…"}, (dialog, which) -> {
            if (which == 0) { show_saved(); }
            else if (which == 1) { open_official(); }
            else if (which == 2) { show_sources(); }
            else if (which == 3) { show_token(false); }
            else { show_live_vehicles(); }
        }).show();
    }

    private void open_official() { open_url("https://www.sptrans.com.br/itinerarios/linha/?numero=" + route.id); }

    private void open_url(String url) {
        try { startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url))); }
        catch (ActivityNotFoundException error) { Toast.makeText(this, "No web browser is available to open the timetable.", Toast.LENGTH_LONG).show(); }
    }

    private void show_sources() {
        TextView content = text("Offline USP campus routes and stops from SPTrans, retrieved " + data.retrieved
                + ".\n\nTimes use America/Sao_Paulo. Arrival windows are derived from published service frequencies and stop offsets. They are not exact departures or live predictions. Calendar coverage ends on 1 June 2027. No holiday exceptions are supplied."
                + "\n\n8022-10 includes Sundays in this feed, with overnight frequencies only. Verify daytime service using the official timetable."
                + "\n\nMap: © OpenStreetMap contributors, ODbL 1.0. openstreetmap.org/copyright. Map detail is bundled for the campus and Metrô Butantã."
                + "\n\nSelect a numbered map stop or use the searchable stop list. Arrowheads show travel direction. All routes adds the other paths; the selected direction remains bold. Use Fit to restore the route view."
                + "\n\nKeyboard: L routes; D directions; S stop list; F save stop; +/− zoom; 0 fit. Saved stops retain their route, direction and stop occurrence."
                + "\n\nLive is optional and off on launch. Specify an SPTrans token to show current buses for all directions of the selected route. B markers identify buses; stale markers include an age label. Observations expire after 5 minutes. Select the live status for details. Polling pauses in the background."
                + "\n\nThe offline map and timetable work without an account or network connection. Live positions require internet access; no device-location permission is used. Manage the encrypted device-local token under More → Live token.", 15, false);
        content.setTextIsSelectable(true);
        ScrollView scroll = new ScrollView(this);
        scroll.addView(content);
        new AlertDialog.Builder(this).setTitle("Data sources and help").setView(scroll).setPositiveButton("Close", null)
                .setNeutralButton("USP routes", (dialog, which) -> open_url("https://puspc.usp.br/linhas-de-onibus/")).show();
    }

    @Override protected void onResume() {
        super.onResume();
        resumed = true;
        if (live_enabled) { start_live(); }
        handler.removeCallbacks(refresh);
        handler.post(refresh);
    }

    @Override protected void onPause() {
        resumed = false;
        live_controller.stop();
        live_route_id = null;
        live_vehicles = Collections.emptyList();
        live_message = "Paused while the application is in the background.";
        handler.removeCallbacks(live_age_refresh);
        update_live_display();
        handler.removeCallbacks(refresh);
        super.onPause();
    }

    @Override protected void onSaveInstanceState(Bundle state) {
        super.onSaveInstanceState(state);
        state.putBoolean("auto_now", auto_now);
        state.putBoolean("live_enabled", live_enabled);
        state.putString("chosen_time", requested_time().toString());
        if (map != null) { state.putFloatArray("viewport", map.viewport()); }
    }

    @Override protected void onDestroy() {
        live_controller.close();
        handler.removeCallbacks(refresh);
        handler.removeCallbacks(live_age_refresh);
        if (token_dialog != null) { token_dialog.dismiss(); }
        super.onDestroy();
    }

    @Override public boolean onKeyUp(int key, KeyEvent event) {
        if (map == null) { return super.onKeyUp(key, event); }
        switch (key) {
            case KeyEvent.KEYCODE_L: route_selector.performClick(); return true;
            case KeyEvent.KEYCODE_D: if (direction_selector.isEnabled()) { direction_selector.performClick(); } return true;
            case KeyEvent.KEYCODE_S: show_stops(); return true;
            case KeyEvent.KEYCODE_F: toggle_saved(); return true;
            case KeyEvent.KEYCODE_PLUS:
            case KeyEvent.KEYCODE_EQUALS: map.change_zoom(1.5f); return true;
            case KeyEvent.KEYCODE_MINUS: map.change_zoom(1 / 1.5f); return true;
            case KeyEvent.KEYCODE_0: map.fit_route(); return true;
            default: return super.onKeyUp(key, event);
        }
    }
}
