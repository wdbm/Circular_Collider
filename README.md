# Circular Collider

![](Circular_Collider.png)

Circular Collider is an Android map and service-frequency viewer with optional live vehicle positions for USP campus buses `8082-10`, `8083-10`, `8084-10`, `8085-10` and `8022-10`.

Route geometry, travel direction, numbered stops and estimated arrival windows are provided from a bundled SPTrans snapshot. A campus street map is included, together with stop search, saved stops and date/time planning. Android 8.0 or later is required.

## Setup

The standalone build requires Bash, JDK 17 or later, Python 3, Android SDK platform `33`, build-tools `36.0.0`, and the `zip` command. Set `ANDROID_SDK_ROOT` if the SDK is not at `~/Android` or `~/Android/Sdk`.

```Bash
sdkmanager 'platforms;android-33' 'build-tools;36.0.0'
./build.sh build
```

The APK is produced at `build/circular-collider-debug.apk` and its signature is verified. The build uses bundled Android tools directly and requires no Gradle dependency download. A debug signing key is generated at `build/debug.keystore`; retain this key to install subsequent builds over the same installation.

A conventional Android Gradle project is also supplied for IDE import. The standalone build is the validated command-line build path.

To install and launch the application on an authorised USB debugging device:

```Bash
./build.sh install
```

## Usage

Select a route and direction. Select a numbered map stop, or open the stop selector to search by name or stop number. The selected stop is highlighted and the corresponding service windows are displayed. `Save stop` retains the route, direction and stop occurrence; saved entries are available under `More…`.

Arrival windows indicate periods during which buses are expected at approximately the published interval. For example, `16:17–17:16 · about every 30 min` describes frequency-based service at the selected stop. It does not predict a bus at either window boundary. The timetable uses São Paulo time, independently of the device timezone. `Date and time…` supports planning; `Now` restores the current time.

The complete selected-day timetable is available under `Timetable…`. The final stop of a circular route is retained as an arrival occurrence. Select the first stop to inspect boarding service at the same location.

## Controls

The default interface works offline. Select `Live`, beside `More…`, to connect to SPTrans. First use requests an application token, which is stored encrypted on the device. Select `Stop live` to disconnect. Use `More…` → `Live token…` to replace or delete the token.

Live mode adds labelled bus markers for all API directions of the selected route. Select the live status for vehicle details and observation ages. Positions always describe current observations, independently of planning time. Stale observations are labelled after 90 seconds and removed after five minutes. API failures do not disable the offline map, stop controls or timetable. Polling pauses in the background. See [live-position behaviour](docs/live_positions.md) for details.

|Cause                                   |Effect                                                                                    |
|----------------------------------------|------------------------------------------------------------------------------------------|
|Route selector / `L`                    |Select one of the five routes.                                                            |
|Direction selector / `D`                |Select the destination; unavailable for a single circular pattern.                        |
|Stop selector / `S`                     |Search numbered stops in travel order.                                                    |
|`Save stop` / `F`                       |Save or remove the current route, direction and stop occurrence.                          |
|`All routes`                            |Add other routes beneath the selected direction.                                          |
|Drag / pinch / double tap               |Pan or zoom the map.                                                                      |
|`+` / `−`                               |Zoom the map.                                                                             |
|`Fit` / `0`                             |Fit the selected route.                                                                   |
|`Locate`                                |Centre and enlarge the selected stop.                                                     |
|`Timetable…`                            |Display service windows for the selected date.                                            |
|Date/time button                        |Specify a date and time in São Paulo.                                                     |
|`Now`                                   |Follow the current time, refreshed every 30 seconds while visible.                        |
|`More…`                                 |Open saved stops, the official timetable or source information.                           |
|`Live` / `Stop live`                    |Start or stop live vehicle requests and map markers.                                      |
|Live status / `More…` → `Live vehicles…`|Inspect a snapshot of vehicle identifiers, destinations, observation ages and coordinates.|
|`More…` → `Live token…`                 |Save, replace or delete the encrypted device-local token.                                 |

The native stop list provides an accessible alternative to map markers. Portrait and landscape layouts are supported; timetable details can be scrolled when text is enlarged.

## Data and limitations

The official SPTrans GTFS snapshot was retrieved on 27 November 2026. It contains five routes, eight directional patterns and 67 distinct stops. These routes use `frequencies.txt` with no `exact_times` field. Arrival windows are therefore calculated from frequency intervals and published stop offsets. Optional live positions do not alter these estimates. Live arrival predictions are not implemented.

The feed calendar covers 1 October 2023 to 1 June 2027. Calendar validity is enforced, including previous-day trips extending beyond midnight. The bundled feed supplies no holiday exceptions. A warning is displayed when the snapshot is more than 30 days old for the selected date, and expired calendars do not produce service.

For `8022-10`, the feed includes Sunday operation but supplies overnight frequencies only. Daytime Sunday service must be checked using the official timetable. Missing service is not filled with invented departures. Published offsets and intervals can differ from actual traffic conditions.

Offline features require no account or network connection. The application requests internet permission for optional live access and does not request device-location permission. The token is entered on the device; the desktop `token.txt` is not bundled. External source links open the installed browser. Map coverage is limited to the campus and Metrô Butantã surroundings. Successful live authentication and actual vehicle coverage remain unverified. Each user must supply an SPTrans application token.

## Data preparation

Generated assets are at `app/src/main/assets/` and are sufficient to build the application. Raw source archives are not included. To regenerate the assets, obtain an SPTrans GTFS ZIP archive and an OpenStreetMap XML extract covering the campus; provenance, licensing and coverage are documented at [docs/data_sources.md](docs/data_sources.md).

```Bash
python3 -m venv .venv
.venv/bin/pip install -r tools/requirements.txt
.venv/bin/python tools/prepare_data.py /path/to/sptrans.zip /path/to/campus.osm --retrieved=YYYY-MM-DD
```

For a new feed, specify its actual retrieval date with `--retrieved=YYYY-MM-DD`. The converter preserves stop order, directional geometry, service calendars, calendar exceptions, frequency semantics and stop offsets. Rebuild the APK after updating assets. The bundled-data checks deliberately verify the known snapshot; review any changed source semantics before accepting an update.

## Checks

To check live API access independently of the Android application, install `tools/requirements.txt`, save the application token at `token.txt`, and run:

```Bash
python3 test_api_access.py
python3 test_api_access.py --route=8082-10
```

The script authenticates, resolves the selected route and reports vehicle counts for each returned direction. Trailing newlines, surrounding whitespace and a UTF-8 BOM are accepted. Tokens, cookies, request URLs and raw response bodies are not printed. Cookies remain in memory and redirects are rejected. Use `--help` for token-file, timeout and exit-status details. Keep `token.txt` private and exclude it from shared archives; the default filename is covered by `.gitignore`.

```Bash
./build.sh test
```

Tests exercise frequency versus exact service, stop offsets, exclusive frequency endpoints, overnight service, timezone conversion, Sunday operation, calendar exceptions, expired calendars, boarding restrictions and bundled route/map integrity. Python requires `docopt`; activate the virtual environment if it was used for installation.

Device checks and their results are documented at [docs/validation.md](docs/validation.md).

`./build.sh device-test` builds and installs a separate instrumentation package and exercises native route, direction, saved-stop, live-mode and secure-token controls. It saves an application-view preview at the debug app private files directory. Rotation checks require an unlocked device and are explicitly skipped while the keyguard is active. The tests select `8085-10` when finished; saved-stop state is restored after its toggle check. The live-mode checks use synthetic observations and a separate token test preference file.

## References

- [USP campus bus routes](https://puspc.usp.br/linhas-de-onibus/).
- [SPTrans developer portal](https://www.sptrans.com.br/desenvolvedores/).
- [GTFS schedule reference](https://gtfs.org/documentation/schedule/reference/).
- [OpenStreetMap copyright and attribution](https://www.openstreetmap.org/copyright).
- [Live-position behaviour and access](docs/live_positions.md).
