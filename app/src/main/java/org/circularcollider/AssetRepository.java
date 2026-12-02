package org.circularcollider;

import android.content.Context;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;

/** Read bundled transport and cartographic assets without network access. */
public final class AssetRepository {
    public static final class MapFeature {
        public String kind;
        public String name;
        public String road_type;
        public final List<TransitData.Point> points = new ArrayList<>();
    }

    private static JSONObject read_asset(Context context, String name) throws IOException, JSONException {
        try (InputStream stream = context.getAssets().open(name);
             ByteArrayOutputStream output = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[8192];
            int size;
            while ((size = stream.read(buffer)) != -1) {
                output.write(buffer, 0, size);
            }
            return new JSONObject(new String(output.toByteArray(), StandardCharsets.UTF_8));
        }
    }

    private static TransitData.Point point(JSONArray value) throws JSONException {
        return new TransitData.Point(value.getDouble(0), value.getDouble(1));
    }

    public static TransitData load_transport(Context context) throws IOException, JSONException {
        JSONObject root = read_asset(context, "transport.json");
        TransitData data = new TransitData();
        data.retrieved = root.getString("retrieved");
        JSONObject stops = root.getJSONObject("stops");
        Iterator<String> keys = stops.keys();
        while (keys.hasNext()) {
            String id = keys.next();
            JSONObject value = stops.getJSONObject(id);
            TransitData.Stop stop = new TransitData.Stop();
            stop.id = id;
            stop.name = value.getString("name");
            stop.point = point(value.getJSONArray("point"));
            data.stops.put(id, stop);
        }
        JSONObject calendars = root.getJSONObject("calendars");
        keys = calendars.keys();
        String[] days = {"monday", "tuesday", "wednesday", "thursday", "friday", "saturday", "sunday"};
        while (keys.hasNext()) {
            String id = keys.next();
            JSONObject value = calendars.getJSONObject(id);
            TransitData.Service service = new TransitData.Service();
            service.start_date = TransitData.Service.parse_date(value.getString("start_date"));
            service.end_date = TransitData.Service.parse_date(value.getString("end_date"));
            for (int day = 0; day < 7; day++) {
                service.weekdays[day] = value.getInt(days[day]) == 1;
            }
            data.services.put(id, service);
        }
        JSONArray exceptions = root.getJSONArray("exceptions");
        for (int i = 0; i < exceptions.length(); i++) {
            JSONObject exception = exceptions.getJSONObject(i);
            String service_id = exception.getString("service_id");
            if (!data.services.containsKey(service_id)) {
                data.services.put(service_id, new TransitData.Service());
            }
            data.services.get(service_id).exceptions.put(TransitData.Service.parse_date(exception.getString("date")), exception.getInt("exception_type") == 1);
        }
        JSONArray routes = root.getJSONArray("routes");
        for (int i = 0; i < routes.length(); i++) {
            JSONObject value = routes.getJSONObject(i);
            TransitData.Route route = new TransitData.Route();
            route.id = value.getString("id");
            route.name = value.getString("name");
            route.colour = value.getString("colour");
            JSONArray patterns = value.getJSONArray("patterns");
            for (int j = 0; j < patterns.length(); j++) {
                JSONObject item = patterns.getJSONObject(j);
                TransitData.Pattern pattern = new TransitData.Pattern();
                pattern.id = item.getString("id");
                pattern.direction = item.getString("direction");
                pattern.headsign = item.getString("headsign");
                pattern.service = data.services.get(item.getString("service"));
                JSONArray calls = item.getJSONArray("stops");
                for (int k = 0; k < calls.length(); k++) {
                    JSONObject row = calls.getJSONObject(k);
                    TransitData.Call call = new TransitData.Call();
                    call.stop = data.stops.get(row.getString("stop_id"));
                    call.offset_seconds = row.getInt("offset");
                    call.arrival_seconds = row.getInt("arrival");
                    call.pickup_allowed = row.getBoolean("pickup");
                    pattern.calls.add(call);
                }
                JSONArray shape = item.getJSONArray("shape");
                for (int k = 0; k < shape.length(); k++) {
                    pattern.shape.add(point(shape.getJSONArray(k)));
                }
                JSONArray frequencies = item.getJSONArray("frequencies");
                for (int k = 0; k < frequencies.length(); k++) {
                    JSONArray row = frequencies.getJSONArray(k);
                    pattern.frequencies.add(new TransitData.Frequency(row.getInt(0), row.getInt(1), row.getInt(2), row.getInt(3) == 1));
                }
                route.patterns.add(pattern);
            }
            data.routes.add(route);
        }
        return data;
    }

    public static List<MapFeature> load_map(Context context) throws IOException, JSONException {
        JSONArray features = read_asset(context, "basemap.json").getJSONArray("features");
        List<MapFeature> output = new ArrayList<>();
        for (int i = 0; i < features.length(); i++) {
            JSONObject item = features.getJSONObject(i);
            MapFeature feature = new MapFeature();
            feature.kind = item.getString("kind");
            feature.name = item.getString("name");
            feature.road_type = item.getString("road_type");
            JSONArray points = item.getJSONArray("points");
            for (int j = 0; j < points.length(); j++) {
                feature.points.add(point(points.getJSONArray(j)));
            }
            output.add(feature);
        }
        return output;
    }
}
