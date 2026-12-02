# Validation

## Build

`./build.sh build` compiles the application with OpenJDK 21, Android SDK platform 33 and build-tools 36.0.0. The debug APK passes signature verification. The application requests `INTERNET` permission and disallows cleartext traffic. No device-location permission is requested. The package identifier is `org.circularcollider`.

## Local checks

`./build.sh test` runs 20 timetable assertions, 19 live-controller and observation assertions, and seven Python asset checks. Timetable coverage includes frequency windows, stop offsets, overnight service, timezone conversion, calendar exceptions, expired calendars and boarding restrictions. Asset checks verify route coverage, circular endpoints, stop ordering and shape alignment. Controller checks exercise default inactivity, cancellation, route changes, discarded callbacks, non-retryable authentication errors, retry intervals and observation ageing.

An additional 31 API adapter assertions exercise the production adapter using deterministic HTTPS responses. These cover query encoding, POST authentication, session cookies, exact route variants, both directions, session renewal, empty results, malformed records, redirects, access rejection, transient errors and credential-safe diagnostics. No real token or network request is used by these assertions. They require an Android-compatible `org.json` runtime:

```Bash
curl -fsS https://repo.maven.apache.org/maven2/com/vaadin/external/google/android-json/0.0.20131108.vaadin1/android-json-0.0.20131108.vaadin1.jar -o /tmp/circular-android-json.jar
ANDROID_JSON_JAR=/tmp/circular-android-json.jar ./build.sh test
```

All 77 local assertions/checks pass. The JSON test dependency is not packaged in the application; Android supplies the runtime JSON implementation.

## Device checks

Run `./build.sh device-test` with an authorised, unlocked Android device. The instrumentation checks native route/direction selection, saved stops, default live-mode state, token-dialogue cancellation and screenshot protection, encrypted token storage with a separate test preference file, observation expiry, failure status and marker removal. Secure-storage checks use a dummy token and do not replace the application token. Synthetic vehicle checks do not contact the API. Rotation is skipped when the device is locked.

No device or usable emulator is available for the current build, so the new native-interface and Keystore checks have not been executed. Complete the following manual checks on a connected device:

- Launch with a saved token and verify that no connection is attempted before selecting `Live`.
- Cancel first-use token entry; verify that the map and timetable remain available.
- Save, replace and delete a token. Verify that a rejected token produces a useful status and leaves offline controls functional.
- With an accepted token, verify marker positions against the service, destination labels and observation ages.
- Change routes rapidly while requests are active; verify that old-route observations do not reappear.
- Pan, zoom, select stops, save stops and plan another date with live mode on and off.
- Disconnect the network during live mode; verify backoff, ageing, expiry and recovery.
- Switch off live mode or background the app during a request; verify that subsequent responses do not restore markers.
- Rotate with live mode on, enlarge system text and inspect both portrait and landscape layouts.
- Reopen the live vehicle list to refresh its snapshot and verify accessibility through native text controls.

Successful live authentication remains unverified: the desktop test received JSON `false` using the token confirmed against the portal. The application therefore requires further validation with an accepted token before real vehicle coverage can be claimed.
