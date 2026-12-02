# Data sources

## Transport

Transport data is from the [SPTrans GTFS download](https://www.sptrans.com.br/umbraco/Surface/PerfilDesenvolvedor/BaixarGTFS), retrieved on 27 November 2026. The source ZIP archive is not included in this repository. The original archive SHA-256 is recorded at `app/src/main/assets/transport.json`.

The agency record identifies `SPTRANS`, timezone `America/Sao_Paulo`, and agency URL `http://www.sptrans.com.br/?versao=261126`. The converter extracts the requested routes directly from `routes.txt`; geometry comes from `shapes.txt` in numeric sequence order. Stops, stop occurrences and timetable offsets come from `stops.txt`, `trips.txt` and `stop_times.txt`. A repeated terminal stop is preserved as a distinct final occurrence.

|Route    |Patterns            |Feed calendar|Time representation             |
|---------|--------------------|-------------|--------------------------------|
|`8082-10`|Two directions      |Monday–Friday|Frequency windows               |
|`8083-10`|Two directions      |Monday–Friday|Frequency windows               |
|`8084-10`|One circular pattern|Monday–Friday|Frequency windows               |
|`8085-10`|One circular pattern|Monday–Friday|Frequency windows               |
|`8022-10`|Two directions      |Every day    |Overnight frequency windows only|

The feed does not specify `exact_times`, so the GTFS default of `0` is retained. An origin frequency interval is shifted by the selected stop arrival offset. Displayed interval boundaries are not exact bus arrivals. The timetable engine also supports exact-frequency trips and fixed trips, preserving their separate semantics. Frequency end times are exclusive. Calendar exceptions override weekly patterns when supplied. Previous service days are considered when stop times or frequency windows extend past midnight. These rules follow the [GTFS schedule reference](https://gtfs.org/documentation/schedule/reference/).

The source has calendar dates spanning 2023-10-01 to 2027-06-01 and no `calendar_dates.txt`. Dates after feed validity do not produce service. Public holidays can require an operational schedule that is not encoded in this snapshot. `8022-10` is not assumed to offer daytime Sunday service from its calendar flag alone: its only frequency windows are overnight.

The [USP route directory](https://puspc.usp.br/linhas-de-onibus/) provides context and links to official line timetables. The supplied Moovit screenshot is a visual reference only; its artwork is not redistributed inside the application. The existing third-party Android application is not a dependency, and no private application data was accessed.

## Campus map

Roads, buildings, water and parks are extracted from OpenStreetMap API 0.6 map data. The combined requested extent is longitude `−46.746` to `−46.704`, latitude `−23.582` to `−23.545`. The northern half was retrieved in two requests and the southern half in eight smaller requests to respect the API node limit. Returned nodes and ways were deduplicated by type and identifier. Complete ways can extend beyond the requested bounds.

The merged source XML extract is not included in this repository. The generated `basemap.json` preserves selected way coordinates, names and road types. The map is rendered locally; no tile service or API key is used. A local planar projection is sufficient for this campus extent. The small landmark-label set is intended for orientation and is not a geocoding service.

OpenStreetMap data is © OpenStreetMap contributors and is available under the [Open Database Licence 1.0](https://opendatacommons.org/licenses/odbl/1-0/). Attribution is displayed persistently on the map screen. The derived map database is supplied with the project under that licence. See [OpenStreetMap copyright](https://www.openstreetmap.org/copyright).

SPTrans remains the identified transport-data publisher. The downloaded archive contains no separate licence file; no additional licence is asserted over those source records. Attribution and source links are retained. Public distribution beyond this prototype should follow the applicable SPTrans terms.

## Refresh

Download the official archive to a new timestamped filename and retain its retrieval date. Decompress the map source, run `tools/prepare_data.py` with the two source paths and `--retrieved=YYYY-MM-DD`, inspect changed route coverage and calendars, and run `./build.sh test`. Rebuild the APK after validation. The app makes no silent network refreshes.

The converter requires all five target routes and rejects invalid frequency bounds or non-monotonic stop times before writing assets. Outputs are replaced through temporary files. Source identifiers are retained for future transport-provider matching, without assuming that GTFS trip identifiers equal live API line identifiers.
