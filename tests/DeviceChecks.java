package org.circularcollider.test;

import android.app.Activity;
import android.app.Instrumentation;
import android.app.KeyguardManager;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.os.Bundle;
import android.os.SystemClock;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.Spinner;
import android.widget.TextView;
import java.io.File;
import java.io.FileOutputStream;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.time.Instant;
import java.util.Arrays;
import java.util.Collections;
import android.app.AlertDialog;
import android.content.Context;
import android.content.ContextWrapper;
import android.content.SharedPreferences;

/** Check the actual native interface and render its own views on an attached device. */
public final class DeviceChecks extends Instrumentation {
    private Activity activity;
    private int assertions;

    @Override public void onCreate(Bundle arguments) {
        super.onCreate(arguments);
        start();
    }

    private View find(View view, String value) {
        if (value.contentEquals(view.getContentDescription() == null ? "" : view.getContentDescription())) { return view; }
        if (view instanceof TextView && value.contentEquals(((TextView) view).getText())) { return view; }
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                View match = find(group.getChildAt(i), value);
                if (match != null) { return match; }
            }
        }
        return null;
    }

    private View control(String label) {
        View[] found = new View[1];
        runOnMainSync(() -> found[0] = find(activity.getWindow().getDecorView(), label));
        if (found[0] == null) { throw new AssertionError("Missing control: " + label); }
        return found[0];
    }

    private String text_content(View view) {
        StringBuilder result = new StringBuilder();
        if (view instanceof TextView) { result.append(((TextView) view).getText()).append('\n'); }
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) { result.append(text_content(group.getChildAt(i))); }
        }
        return result.toString();
    }

    private String screen_text() {
        String[] result = new String[1];
        runOnMainSync(() -> result[0] = text_content(activity.getWindow().getDecorView()));
        return result[0];
    }

    private void check(boolean passed, String message) {
        assertions++;
        if (!passed) { throw new AssertionError(message); }
    }

    private void await_loaded() {
        long deadline = SystemClock.uptimeMillis() + 20000;
        while (SystemClock.uptimeMillis() < deadline) {
            boolean[] ready = new boolean[1];
            runOnMainSync(() -> ready[0] = find(activity.getWindow().getDecorView(), "Select bus route") != null);
            if (ready[0]) {
                waitForIdleSync();
                return;
            }
            SystemClock.sleep(100);
        }
        throw new AssertionError("Offline data did not load within 20 seconds.");
    }

    private void screenshot(String name) {
        runOnMainSync(() -> {
            View root = activity.getWindow().getDecorView();
            layout_root();
            check(root.getWidth() > 0 && root.getHeight() > 0, "Native layout must have a visible size.");
            Bitmap bitmap = Bitmap.createBitmap(root.getWidth(), root.getHeight(), Bitmap.Config.ARGB_8888);
            root.draw(new Canvas(bitmap));
            try (FileOutputStream output = new FileOutputStream(new File(getTargetContext().getFilesDir(), name))) {
                bitmap.compress(Bitmap.CompressFormat.PNG, 100, output);
            } catch (java.io.IOException error) {
                throw new IllegalStateException("Cannot save application preview.", error);
            } finally {
                bitmap.recycle();
            }
        });
    }

    private void select_route(int index) {
        Spinner spinner = (Spinner) control("Select bus route");
        runOnMainSync(() -> {
            spinner.setSelection(index);
            layout_root();
        });
        waitForIdleSync();
        SystemClock.sleep(200);
    }

    private void layout_root() {
        View root = activity.getWindow().getDecorView();
        root.measure(View.MeasureSpec.makeMeasureSpec(root.getWidth(), View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(root.getHeight(), View.MeasureSpec.EXACTLY));
        root.layout(0, 0, root.getWidth(), root.getHeight());
    }

    private void rotate(int orientation) {
        ActivityMonitor monitor = addMonitor("org.circularcollider.MainActivity", null, false);
        runOnMainSync(() -> activity.setRequestedOrientation(orientation));
        Activity replacement = waitForMonitorWithTimeout(monitor, 10000);
        removeMonitor(monitor);
        if (replacement == null) { throw new AssertionError("Orientation change did not recreate the activity."); }
        activity = replacement;
        await_loaded();
        SystemClock.sleep(300);
    }

    private Object field(Object target, String name) throws Exception {
        Field field = target.getClass().getDeclaredField(name);
        field.setAccessible(true);
        return field.get(target);
    }

    private void set_field(Object target, String name, Object value) throws Exception {
        Field field = target.getClass().getDeclaredField(name);
        field.setAccessible(true);
        field.set(target, value);
    }

    private void invoke(Object target, String name) throws Exception {
        Method method = target.getClass().getDeclaredMethod(name);
        method.setAccessible(true);
        method.invoke(target);
    }

    private void live_checks() {
        runOnMainSync(() -> {
            try {
                check(!(Boolean) field(activity, "live_enabled"), "Live mode must be off on launch.");
                check(((TextView) field(activity, "live_status")).getVisibility() == View.GONE, "Offline layout must hide the live status.");
                Object token_store = field(activity, "token_store");
                if (!(Boolean) token_store.getClass().getMethod("has_token").invoke(token_store)) {
                    ((Button) field(activity, "live_button")).performClick();
                    AlertDialog dialog = (AlertDialog) field(activity, "token_dialog");
                    check(dialog.isShowing(), "First live selection must request a token.");
                    check((dialog.getWindow().getAttributes().flags & android.view.WindowManager.LayoutParams.FLAG_SECURE) != 0,
                            "Token entry must be excluded from screenshots.");
                    dialog.getButton(AlertDialog.BUTTON_NEGATIVE).performClick();
                    check(!(Boolean) field(activity, "live_enabled"), "Cancelling token entry must retain offline mode.");
                }
                Context test_context = new ContextWrapper(getTargetContext()) {
                    @Override public SharedPreferences getSharedPreferences(String name, int mode) {
                        return super.getSharedPreferences("live_test_" + name, mode);
                    }
                };
                Class<?> store_class = token_store.getClass();
                Object test_store = store_class.getConstructor(Context.class).newInstance(test_context);
                store_class.getMethod("save", String.class).invoke(test_store, "\uFEFFfake-test-token\r\n");
                check("fake-test-token".equals(store_class.getMethod("load").invoke(test_store)), "Keystore storage must round-trip and trim token line endings.");
                String stored = test_context.getSharedPreferences("secure_configuration", 0).getString("encrypted_token", "");
                check(!stored.contains("fake-test-token") && !stored.isEmpty(), "Preferences must contain ciphertext only.");
                store_class.getMethod("clear").invoke(test_store);
                check(!(Boolean) store_class.getMethod("has_token").invoke(test_store), "Deleting a token must remove it from storage.");

                Class<?> vehicle_class = activity.getClass().getClassLoader().loadClass("org.circularcollider.LiveVehicle");
                java.lang.reflect.Constructor<?> constructor = vehicle_class.getConstructor(String.class, String.class, double.class, double.class, Instant.class);
                Object fresh = constructor.newInstance("12345", "Test campus destination", -23.56, -46.725, Instant.now());
                Object expired = constructor.newInstance("54321", "Expired test observation", -23.56, -46.725, Instant.now().minusSeconds(301));
                boolean actual_resumed = (Boolean) field(activity, "resumed");
                set_field(activity, "resumed", true);
                set_field(activity, "live_enabled", true);
                set_field(activity, "live_vehicles", Arrays.asList(fresh, expired));
                set_field(activity, "live_message", null);
                invoke(activity, "update_live_display");
                check(((java.util.List<?>) field(field(activity, "map"), "live_vehicles")).size() == 1, "Only unexpired observations must reach the map.");
                set_field(activity, "live_message", "Test API failure. Retrying automatically.");
                invoke(activity, "update_live_display");
                check(text_content(activity.getWindow().getDecorView()).contains("Test API failure"), "API failure must be visible.");
                check(((Spinner) find(activity.getWindow().getDecorView(), "Select bus route")).isEnabled(), "API errors must not disable offline route selection.");
                ((Button) field(activity, "live_button")).performClick();
                check(!(Boolean) field(activity, "live_enabled") && ((java.util.List<?>) field(field(activity, "map"), "live_vehicles")).isEmpty(), "Switching off must clear markers.");
                set_field(activity, "resumed", actual_resumed);
                set_field(activity, "live_vehicles", Collections.emptyList());
            } catch (Exception error) { throw new AssertionError("Live interface or secure-storage check failed.", error); }
        });
    }

    @Override public void onStart() {
        Bundle result = new Bundle();
        try {
            Intent intent = new Intent().setClassName("org.circularcollider", "org.circularcollider.MainActivity")
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            activity = startActivitySync(intent);
            await_loaded();
            live_checks();
            Spinner routes = (Spinner) control("Select bus route");
            check(routes.getCount() == 5, "All five requested routes must be available.");
            for (int i = 0; i < 5; i++) {
                select_route(i);
                Spinner directions = (Spinner) control("Select direction");
                check(directions.getCount() == (i == 2 || i == 3 ? 1 : 2), "Direction count must match route index " + i + "; actual=" + directions.getCount() + "; screen=" + screen_text());
                check(directions.isEnabled() == (directions.getCount() > 1), "Circular direction control must be disabled.");
                check(screen_text().contains("Estimated arrival windows"), "Route must display its next service windows.");
            }
            select_route(0);
            Spinner direction = (Spinner) control("Select direction");
            runOnMainSync(() -> { direction.setSelection(1); layout_root(); });
            waitForIdleSync();
            SystemClock.sleep(200);
            check(screen_text().contains("Towards Cid. Universitária"), "Direction selection must update the destination.");
            select_route(3);
            boolean was_saved = screen_text().contains("Unsave stop");
            Button save = (Button) control(was_saved ? "Unsave stop" : "Save stop");
            runOnMainSync(save::performClick);
            waitForIdleSync();
            check(screen_text().contains(was_saved ? "Save stop" : "Unsave stop"), "Saved stop state must be visible.");
            Button restore = (Button) control(was_saved ? "Save stop" : "Unsave stop");
            runOnMainSync(restore::performClick);
            waitForIdleSync();
            check(screen_text().contains(was_saved ? "Unsave stop" : "Save stop"), "Saved stop removal must be recoverable.");
            screenshot("circular-portrait.png");
            KeyguardManager keyguard = (KeyguardManager) getTargetContext().getSystemService(android.content.Context.KEYGUARD_SERVICE);
            boolean locked = keyguard.isKeyguardLocked();
            if (!locked) {
                rotate(ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE);
                check(screen_text().contains("8085-10"), "Rotation must retain the selected route.");
                screenshot("circular-landscape.png");
                rotate(ActivityInfo.SCREEN_ORIENTATION_PORTRAIT);
                check(screen_text().contains("8085-10"), "Portrait restoration must retain the selected route.");
            }
            runOnMainSync(() -> activity.setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED));
            result.putString("stream", "PASS: " + assertions + " native interface assertions.\n"
                    + (locked ? "SKIP: physical rotation and touch interaction require an unlocked device.\n" : ""));
            finish(Activity.RESULT_OK, result);
        } catch (Throwable error) {
            result.putString("stream", "FAIL: " + error.toString() + "\n");
            finish(Activity.RESULT_CANCELED, result);
        }
    }
}
