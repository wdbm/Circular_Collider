#!/usr/bin/env python3
"""
Prepare offline campus transport data from official GTFS and an OSM extract.

Usage:
    prepare_data.py <feed_path> <map_path> [--output=<directory>] [--retrieved=<date>]
    prepare_data.py --help
    prepare_data.py --version

Options:
    --output=<directory>  Asset destination [default: app/src/main/assets].
    --retrieved=<date>    Retrieval date, YYYY-MM-DD [default: 2026-11-27].
    --help               Show usage.
    --version            Show version.
"""

import csv
import hashlib
import io
import json
from pathlib import Path
import xml.etree.ElementTree as ET
import zipfile

from docopt import docopt

__VERSION__ = "2026-12-02T0143Z"
ROUTE_IDS = ("8082-10", "8083-10", "8084-10", "8085-10", "8022-10")
COLOURS = ("#136BA0", "#7047A3", "#207649", "#B64D12", "#A02B50")
FEED_URL = "https://www.sptrans.com.br/umbraco/Surface/PerfilDesenvolvedor/BaixarGTFS"


def time_seconds(value: str) -> int:
    """
    Parse a GTFS service time, retaining hours beyond midnight.
    """
    hour, minute, second = map(int, value.split(":"))
    if hour < 0 or not 0 <= minute < 60 or not 0 <= second < 60:
        raise ValueError(f"Invalid service time: {value}")
    return hour * 3600 + minute * 60 + second


def prepare_transport(feed_path: Path, retrieved: str) -> dict:
    """
    Extract the five routes without converting frequency service into exact times.
    """
    with zipfile.ZipFile(feed_path) as archive:
        def rows(name):
            if name not in archive.namelist():
                return
            with archive.open(name) as stream:
                yield from csv.DictReader(io.TextIOWrapper(stream, encoding="utf-8-sig"))

        routes = {r["route_id"]: r for r in rows("routes.txt") if r["route_id"] in ROUTE_IDS}
        if set(routes) != set(ROUTE_IDS):
            raise ValueError("The feed must contain all five campus routes.")
        trips = {t["trip_id"]: t for t in rows("trips.txt") if t["route_id"] in routes}
        stop_times = {key: [] for key in trips}
        frequencies = {key: [] for key in trips}
        shapes = {t["shape_id"]: [] for t in trips.values()}
        for row in rows("stop_times.txt"):
            if row["trip_id"] in trips:
                stop_times[row["trip_id"]].append(row)
        for row in rows("frequencies.txt"):
            if row["trip_id"] in trips:
                start, end = time_seconds(row["start_time"]), time_seconds(row["end_time"])
                headway = int(row["headway_secs"])
                if end <= start or headway <= 0:
                    raise ValueError(f"Invalid frequency: {row}")
                frequencies[row["trip_id"]].append([start, end, headway, int(row.get("exact_times") or 0)])
        for row in rows("shapes.txt"):
            if row["shape_id"] in shapes:
                shapes[row["shape_id"]].append((int(row["shape_pt_sequence"]), [float(row["shape_pt_lat"]), float(row["shape_pt_lon"])]))
        stop_ids = {s["stop_id"] for values in stop_times.values() for s in values}
        stops = {s["stop_id"]: {"name": s["stop_name"], "point": [float(s["stop_lat"]), float(s["stop_lon"])]} for s in rows("stops.txt") if s["stop_id"] in stop_ids}
        services = {t["service_id"] for t in trips.values()}
        calendars = {c["service_id"]: c for c in rows("calendar.txt") if c["service_id"] in services}
        exceptions = [c for c in rows("calendar_dates.txt") if c["service_id"] in services]
        output_routes = []
        for route_id, colour in zip(ROUTE_IDS, COLOURS):
            patterns = []
            for trip_id, trip in trips.items():
                if trip["route_id"] != route_id:
                    continue
                times = sorted(stop_times[trip_id], key=lambda s: int(s["stop_sequence"]))
                if len(times) < 2 or not shapes[trip["shape_id"]]:
                    raise ValueError(f"Missing stops or geometry: {trip_id}")
                origin = time_seconds(times[0]["departure_time"])
                calls = []
                previous = -1
                for row in times:
                    arrival = time_seconds(row["arrival_time"])
                    offset = arrival - origin
                    if offset < previous:
                        raise ValueError(f"Non-monotonic stop times: {trip_id}")
                    previous = offset
                    calls.append({"stop_id": row["stop_id"], "offset": offset, "arrival": arrival,
                                  "pickup": int(row.get("pickup_type") or 0) != 1})
                patterns.append({"id": trip_id, "direction": trip["direction_id"], "headsign": trip["trip_headsign"],
                                 "service": trip["service_id"], "stops": calls,
                                 "shape": [p for _, p in sorted(shapes[trip["shape_id"]])],
                                 "frequencies": sorted(frequencies[trip_id])})
            output_routes.append({"id": route_id, "name": routes[route_id]["route_long_name"], "colour": colour, "patterns": patterns})
        return {"retrieved": retrieved, "source": FEED_URL, "sha256": hashlib.sha256(feed_path.read_bytes()).hexdigest(),
                "agency": list(rows("agency.txt")), "routes": output_routes, "stops": stops,
                "calendars": calendars, "exceptions": exceptions}


def prepare_map(map_path: Path) -> dict:
    """
    Keep campus roads, buildings, water and parks from an OSM XML extract.
    """
    root = ET.parse(map_path).getroot()
    nodes = {n.attrib["id"]: [float(n.attrib["lat"]), float(n.attrib["lon"])] for n in root.findall("node")}
    features = []
    for way in root.findall("way"):
        tags = {t.attrib["k"]: t.attrib["v"] for t in way.findall("tag")}
        kind = ("water" if tags.get("natural") == "water" or tags.get("waterway") == "riverbank" else
                "park" if tags.get("leisure") in ("park", "pitch", "garden") or tags.get("landuse") in ("forest", "grass") else
                "building" if "building" in tags else "road" if "highway" in tags else None)
        if kind is None:
            continue
        points = [nodes[n.attrib["ref"]] for n in way.findall("nd") if n.attrib["ref"] in nodes]
        if len(points) < 2:
            continue
        features.append({"kind": kind, "name": tags.get("name", ""), "road_type": tags.get("highway", ""), "points": points})
    if not features:
        raise ValueError("The map extract contains no usable features.")
    return {"attribution": "© OpenStreetMap contributors · ODbL 1.0", "features": features}


def main() -> int:
    """
    Validate both sources before replacing generated assets.
    """
    options = docopt(__doc__, version=__VERSION__)
    try:
        transport = prepare_transport(Path(options["<feed_path>"]), options["--retrieved"])
        basemap = prepare_map(Path(options["<map_path>"]))
        output = Path(options["--output"])
        output.mkdir(parents=True, exist_ok=True)
        for name, data in (("transport.json", transport), ("basemap.json", basemap)):
            destination = output / name
            temporary = destination.with_suffix(".tmp")
            temporary.write_text(json.dumps(data, ensure_ascii=False, separators=(",", ":")), encoding="utf-8")
            temporary.replace(destination)
        print(f"Prepared {len(transport['routes'])} routes, {len(transport['stops'])} stops and {len(basemap['features'])} map features.")
        return 0
    except (OSError, ValueError, KeyError, zipfile.BadZipFile, ET.ParseError) as error:
        print(f"Cannot prepare data: {error}")
        return 2


if __name__ == "__main__":
    raise SystemExit(main())
