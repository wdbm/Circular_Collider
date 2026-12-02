package org.circularcollider;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PathMeasure;
import android.graphics.RectF;
import android.view.GestureDetector;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.view.View;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.IntConsumer;
import java.time.Instant;
import java.util.Collections;

/** Render an attributed offline campus map with selectable directional routes. */
public final class CampusMapView extends View {
    private static final double ORIGIN_LATITUDE = -23.56;
    private static final double ORIGIN_LONGITUDE = -46.725;
    private static final double LONGITUDE_METRES = 102050.0;
    private static final double LATITUDE_METRES = 111320.0;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final float density;
    private final TransitData data;
    private final List<FeaturePath> features = new ArrayList<>();
    private final Map<String, Path> route_paths = new HashMap<>();
    private final GestureDetector gestures;
    private final ScaleGestureDetector scales;
    private TransitData.Route selected_route;
    private TransitData.Pattern selected_pattern;
    private int selected_call;
    private boolean show_all;
    private float centre_x;
    private float centre_y;
    private float zoom;
    private boolean fit_pending = true;
    private IntConsumer select_stop;
    private List<LiveVehicle> live_vehicles = Collections.emptyList();

    private static final class FeaturePath {
        final AssetRepository.MapFeature feature;
        final Path path;
        final RectF bounds = new RectF();

        FeaturePath(AssetRepository.MapFeature feature, Path path) {
            this.feature = feature;
            this.path = path;
            path.computeBounds(bounds, true);
        }
    }

    public CampusMapView(Context context, TransitData data, List<AssetRepository.MapFeature> map_features) {
        super(context);
        this.data = data;
        density = getResources().getDisplayMetrics().density;
        setBackgroundColor(Color.rgb(241, 242, 235));
        // The searchable native stop list supplies the accessible equivalent of map markers.
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        for (AssetRepository.MapFeature feature : map_features) {
            features.add(new FeaturePath(feature, make_path(feature.points)));
        }
        features.sort((first, second) -> Integer.compare(layer(first.feature.kind), layer(second.feature.kind)));
        for (TransitData.Route route : data.routes) {
            for (TransitData.Pattern pattern : route.patterns) {
                route_paths.put(pattern.id, make_path(pattern.shape));
            }
        }
        gestures = new GestureDetector(context, new GestureDetector.SimpleOnGestureListener() {
            @Override public boolean onDown(MotionEvent event) { return true; }
            @Override public boolean onScroll(MotionEvent start, MotionEvent end, float distance_x, float distance_y) {
                if (!scales.isInProgress() && zoom > 0) {
                    centre_x += distance_x / zoom;
                    centre_y += distance_y / zoom;
                    invalidate();
                }
                return true;
            }
            @Override public boolean onSingleTapConfirmed(MotionEvent event) {
                if (selected_pattern == null) { return true; }
                float best_distance = 26 * density;
                int best_index = -1;
                for (int i = 0; i < selected_pattern.calls.size(); i++) {
                    TransitData.Point point = selected_pattern.calls.get(i).stop.point;
                    float distance = (float) Math.hypot(screen_x(point) - event.getX(), screen_y(point) - event.getY());
                    if (distance < best_distance) {
                        best_distance = distance;
                        best_index = i;
                    }
                }
                if (best_index >= 0 && select_stop != null) { select_stop.accept(best_index); }
                performClick();
                return true;
            }
            @Override public boolean onDoubleTap(MotionEvent event) {
                zoom_at(1.7f, event.getX(), event.getY());
                return true;
            }
        });
        scales = new ScaleGestureDetector(context, new ScaleGestureDetector.SimpleOnScaleGestureListener() {
            @Override public boolean onScale(ScaleGestureDetector detector) {
                zoom_at(detector.getScaleFactor(), detector.getFocusX(), detector.getFocusY());
                return true;
            }
        });
    }

    private static int layer(String kind) {
        return kind.equals("water") ? 0 : kind.equals("park") ? 1 : kind.equals("building") ? 2 : 3;
    }

    private static float world_x(TransitData.Point point) {
        return (float) ((point.longitude - ORIGIN_LONGITUDE) * LONGITUDE_METRES);
    }

    private static float world_y(TransitData.Point point) {
        return (float) ((ORIGIN_LATITUDE - point.latitude) * LATITUDE_METRES);
    }

    private Path make_path(List<TransitData.Point> points) {
        Path path = new Path();
        for (int i = 0; i < points.size(); i++) {
            TransitData.Point point = points.get(i);
            if (i == 0) { path.moveTo(world_x(point), world_y(point)); }
            else { path.lineTo(world_x(point), world_y(point)); }
        }
        return path;
    }

    public void set_selection(TransitData.Route route, TransitData.Pattern pattern, int call_index, boolean all, IntConsumer listener) {
        boolean changed = selected_pattern != pattern;
        selected_route = route;
        selected_pattern = pattern;
        selected_call = call_index;
        show_all = all;
        select_stop = listener;
        if (changed) { fit_route(); }
        invalidate();
    }

    public void fit_route() {
        if (getWidth() == 0 || getHeight() == 0 || selected_pattern == null) {
            fit_pending = true;
            return;
        }
        float minimum_x = Float.MAX_VALUE, minimum_y = Float.MAX_VALUE;
        float maximum_x = -Float.MAX_VALUE, maximum_y = -Float.MAX_VALUE;
        for (TransitData.Point point : selected_pattern.shape) {
            minimum_x = Math.min(minimum_x, world_x(point));
            maximum_x = Math.max(maximum_x, world_x(point));
            minimum_y = Math.min(minimum_y, world_y(point));
            maximum_y = Math.max(maximum_y, world_y(point));
        }
        centre_x = (minimum_x + maximum_x) / 2;
        centre_y = (minimum_y + maximum_y) / 2;
        zoom = Math.min((getWidth() - 60 * density) / Math.max(100, maximum_x - minimum_x),
                (getHeight() - 60 * density) / Math.max(100, maximum_y - minimum_y));
        zoom = Math.max(0.03f * density, zoom);
        fit_pending = false;
        invalidate();
    }

    public void set_live_vehicles(List<LiveVehicle> vehicles) {
        live_vehicles = new ArrayList<>(vehicles);
        invalidate();
    }

    public void focus_stop() {
        if (selected_pattern == null) { return; }
        TransitData.Point point = selected_pattern.calls.get(selected_call).stop.point;
        centre_x = world_x(point);
        centre_y = world_y(point);
        zoom = Math.max(zoom, 0.7f * density);
        invalidate();
    }

    public float[] viewport() { return new float[] {centre_x, centre_y, zoom}; }

    public void restore_viewport(float[] values) {
        if (values == null || values.length != 3 || values[2] <= 0) { return; }
        centre_x = values[0];
        centre_y = values[1];
        zoom = values[2];
        fit_pending = false;
        invalidate();
    }

    public void change_zoom(float factor) { zoom_at(factor, getWidth() / 2f, getHeight() / 2f); }

    private void zoom_at(float factor, float focus_x, float focus_y) {
        if (zoom <= 0) { return; }
        float next_zoom = Math.max(0.03f * density, Math.min(6 * density, zoom * factor));
        centre_x += (focus_x - getWidth() / 2f) * (1 / zoom - 1 / next_zoom);
        centre_y += (focus_y - getHeight() / 2f) * (1 / zoom - 1 / next_zoom);
        zoom = next_zoom;
        invalidate();
    }

    private float screen_x(TransitData.Point point) { return (world_x(point) - centre_x) * zoom + getWidth() / 2f; }
    private float screen_y(TransitData.Point point) { return (world_y(point) - centre_y) * zoom + getHeight() / 2f; }

    @Override protected void onSizeChanged(int width, int height, int old_width, int old_height) {
        if (fit_pending) { fit_route(); }
    }

    @Override protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        if (selected_pattern == null || zoom <= 0) { return; }
        paint.setStrokeJoin(Paint.Join.ROUND);
        paint.setStrokeCap(Paint.Cap.ROUND);
        canvas.save();
        canvas.translate(getWidth() / 2f, getHeight() / 2f);
        canvas.scale(zoom, zoom);
        canvas.translate(-centre_x, -centre_y);
        RectF visible = new RectF(centre_x - getWidth() / (2 * zoom), centre_y - getHeight() / (2 * zoom),
                centre_x + getWidth() / (2 * zoom), centre_y + getHeight() / (2 * zoom));
        for (FeaturePath feature_path : features) {
            if (!RectF.intersects(visible, feature_path.bounds)) { continue; }
            AssetRepository.MapFeature feature = feature_path.feature;
            paint.setStyle(Paint.Style.FILL);
            if (feature.kind.equals("road")) {
                boolean small = feature.road_type.matches("footway|path|steps|cycleway|service|pedestrian");
                if (small && zoom < 0.18f * density) { continue; }
                paint.setStyle(Paint.Style.STROKE);
                paint.setColor(small ? Color.rgb(224, 223, 211) : Color.rgb(211, 214, 207));
                paint.setStrokeWidth((small ? 1 : 5) * density / zoom);
                canvas.drawPath(feature_path.path, paint);
                if (!small) {
                    paint.setColor(Color.WHITE);
                    paint.setStrokeWidth(3 * density / zoom);
                    canvas.drawPath(feature_path.path, paint);
                }
            } else {
                paint.setColor(feature.kind.equals("water") ? Color.rgb(184, 213, 218) : feature.kind.equals("park") ? Color.rgb(213, 226, 200) : Color.rgb(219, 220, 213));
                canvas.drawPath(feature_path.path, paint);
            }
        }
        if (show_all) {
            for (TransitData.Route route : data.routes) {
                for (TransitData.Pattern pattern : route.patterns) {
                    if (pattern == selected_pattern) { continue; }
                    paint.setStyle(Paint.Style.STROKE);
                    paint.setColor(Color.parseColor(route.colour));
                    paint.setAlpha(110);
                    paint.setStrokeWidth(2 * density / zoom);
                    canvas.drawPath(route_paths.get(pattern.id), paint);
                }
            }
        }
        paint.setAlpha(255);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(7 * density / zoom);
        paint.setColor(Color.WHITE);
        canvas.drawPath(route_paths.get(selected_pattern.id), paint);
        paint.setStrokeWidth(4 * density / zoom);
        paint.setColor(Color.parseColor(selected_route.colour));
        canvas.drawPath(route_paths.get(selected_pattern.id), paint);
        canvas.restore();
        draw_arrows(canvas);
        draw_labels(canvas);
        draw_vehicles(canvas);
        for (int i = 0; i < selected_pattern.calls.size(); i++) {
            if (i == selected_call) { continue; }
            draw_stop(canvas, i, false);
        }
        draw_stop(canvas, selected_call, true);
        paint.setStyle(Paint.Style.FILL);
        paint.setTextSize(11 * density);
        paint.setTextAlign(Paint.Align.LEFT);
        paint.setColor(Color.rgb(45, 65, 62));
        canvas.drawText("N ↑", 12 * density, 22 * density, paint);
        float scale_metres = zoom > density ? 50 : zoom > 0.3f * density ? 100 : 500;
        float scale_width = scale_metres * zoom;
        paint.setStrokeWidth(2 * density);
        canvas.drawLine(12 * density, getHeight() - 12 * density, 12 * density + scale_width, getHeight() - 12 * density, paint);
        canvas.drawText((int) scale_metres + " m", 12 * density, getHeight() - 18 * density, paint);
    }

    private void draw_vehicles(Canvas canvas) {
        Instant now = Instant.now();
        for (LiveVehicle vehicle : live_vehicles) {
            if (!vehicle.is_visible(now)) { continue; }
            float x = screen_x(vehicle.point), y = screen_y(vehicle.point);
            if (x < -100 * density || x > getWidth() + 100 * density || y < -60 * density || y > getHeight() + 60 * density) { continue; }
            boolean stale = vehicle.is_stale(now);
            String label = "B " + vehicle.id;
            paint.setTextSize(11 * density);
            float half_width = Math.max(18 * density, paint.measureText(label) / 2 + 5 * density);
            RectF bounds = new RectF(x - half_width, y - 30 * density, x + half_width, y - 10 * density);
            paint.setStyle(Paint.Style.STROKE);
            paint.setColor(Color.WHITE);
            paint.setStrokeWidth(4 * density);
            canvas.drawLine(x, y, x, bounds.bottom, paint);
            canvas.drawRoundRect(bounds, 3 * density, 3 * density, paint);
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(stale ? Color.rgb(96, 88, 72) : Color.rgb(20, 55, 83));
            canvas.drawRoundRect(bounds, 3 * density, 3 * density, paint);
            paint.setStrokeWidth(2 * density);
            canvas.drawLine(x, y, x, bounds.bottom, paint);
            canvas.drawCircle(x, y, 3 * density, paint);
            paint.setTextAlign(Paint.Align.CENTER);
            paint.setColor(Color.WHITE);
            canvas.drawText(label, x, bounds.bottom - 6 * density, paint);
            if (stale) {
                String age = "Stale " + vehicle.age_seconds(now) + " s";
                paint.setStyle(Paint.Style.STROKE);
                paint.setColor(Color.WHITE);
                paint.setStrokeWidth(3 * density);
                canvas.drawText(age, x, bounds.top - 3 * density, paint);
                paint.setStyle(Paint.Style.FILL);
                paint.setColor(Color.rgb(65, 52, 33));
                canvas.drawText(age, x, bounds.top - 3 * density, paint);
            }
        }
    }

    private void draw_arrows(Canvas canvas) {
        Path screen_path = new Path();
        Matrix matrix = new Matrix();
        matrix.setValues(new float[] {zoom, 0, getWidth() / 2f - centre_x * zoom, 0, zoom, getHeight() / 2f - centre_y * zoom, 0, 0, 1});
        route_paths.get(selected_pattern.id).transform(matrix, screen_path);
        PathMeasure measure = new PathMeasure(screen_path, false);
        float[] position = new float[2];
        float[] tangent = new float[2];
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(2 * density);
        paint.setColor(Color.WHITE);
        for (float distance = 28 * density; distance < measure.getLength(); distance += 70 * density) {
            measure.getPosTan(distance, position, tangent);
            float x = position[0], y = position[1];
            float backward_x = x - 6 * density * tangent[0], backward_y = y - 6 * density * tangent[1];
            canvas.drawLine(backward_x - 3 * density * tangent[1], backward_y + 3 * density * tangent[0], x, y, paint);
            canvas.drawLine(backward_x + 3 * density * tangent[1], backward_y - 3 * density * tangent[0], x, y, paint);
        }
    }

    private void draw_labels(Canvas canvas) {
        String[] names = {"USP · Butantã", "Raia Olímpica", "Hospital Universitário", "Metrô Butantã"};
        double[][] coordinates = {{-23.5607, -46.728}, {-23.5515, -46.7195}, {-23.5654, -46.738}, {-23.5718, -46.708}};
        paint.setTextAlign(Paint.Align.CENTER);
        paint.setTextSize(11 * density);
        for (int i = 0; i < names.length; i++) {
            TransitData.Point point = new TransitData.Point(coordinates[i][0], coordinates[i][1]);
            float x = screen_x(point), y = screen_y(point);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(3 * density);
            paint.setColor(Color.WHITE);
            canvas.drawText(names[i], x, y, paint);
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(Color.rgb(74, 86, 73));
            canvas.drawText(names[i], x, y, paint);
        }
    }

    private void draw_stop(Canvas canvas, int index, boolean selected) {
        TransitData.Point point = selected_pattern.calls.get(index).stop.point;
        float x = screen_x(point), y = screen_y(point);
        float radius = (selected ? 12 : zoom > 0.35f * density ? 8 : 4) * density;
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(Color.WHITE);
        canvas.drawCircle(x, y, radius + 2 * density, paint);
        paint.setColor(Color.parseColor(selected_route.colour));
        canvas.drawCircle(x, y, radius, paint);
        if (selected || zoom > 0.35f * density) {
            paint.setColor(Color.WHITE);
            paint.setTextAlign(Paint.Align.CENTER);
            paint.setTextSize((selected ? 12 : 10) * density);
            canvas.drawText(Integer.toString(index + 1), x, y + 3.5f * density, paint);
        }
    }

    @Override public boolean onTouchEvent(MotionEvent event) {
        getParent().requestDisallowInterceptTouchEvent(true);
        scales.onTouchEvent(event);
        gestures.onTouchEvent(event);
        return true;
    }

    @Override public boolean performClick() {
        super.performClick();
        return true;
    }
}
