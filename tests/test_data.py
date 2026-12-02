"""
Check offline asset integrity and the interpretation of published frequency data.
"""

import json
import math
from pathlib import Path
import unittest

from tools.prepare_data import time_seconds

ROOT = Path(__file__).resolve().parents[1]


class DataTests(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.data = json.loads((ROOT / "app/src/main/assets/transport.json").read_text())

    def test_route_coverage(self):
        self.assertEqual({r["id"] for r in self.data["routes"]}, {"8082-10", "8083-10", "8084-10", "8085-10", "8022-10"})

    def test_stop_occurrences_and_geometry(self):
        for route in self.data["routes"]:
            for pattern in route["patterns"]:
                with self.subTest(pattern=pattern["id"]):
                    self.assertGreater(len(pattern["shape"]), 20)
                    self.assertGreater(len(pattern["stops"]), 10)
                    offsets = [s["offset"] for s in pattern["stops"]]
                    self.assertEqual(offsets[0], 0)
                    self.assertEqual(offsets, sorted(offsets))
                    for index in (0, -1):
                        latitude, longitude = self.data["stops"][pattern["stops"][index]["stop_id"]]["point"]
                        shape_latitude, shape_longitude = pattern["shape"][index]
                        distance_metres = math.hypot((shape_latitude - latitude) * 111320, (shape_longitude - longitude) * 102050)
                        self.assertLess(distance_metres, 30, "Shape orientation must match stop order.")
                    for call in pattern["stops"]:
                        stop = self.data["stops"][call["stop_id"]]
                        latitude, longitude = stop["point"]
                        self.assertTrue(-23.60 < latitude < -23.53)
                        self.assertTrue(-46.76 < longitude < -46.69)
                        self.assertTrue(stop["name"])

    def test_circular_endpoint_is_retained(self):
        for route in self.data["routes"]:
            if route["id"] not in {"8084-10", "8085-10"}:
                continue
            self.assertEqual(len(route["patterns"]), 1)
            calls = route["patterns"][0]["stops"]
            self.assertEqual(calls[0]["stop_id"], calls[-1]["stop_id"])
            self.assertGreater(calls[-1]["offset"], calls[0]["offset"])

    def test_published_frequencies_are_not_exact(self):
        for route in self.data["routes"]:
            for pattern in route["patterns"]:
                self.assertTrue(pattern["frequencies"])
                for start, end, headway, exact in pattern["frequencies"]:
                    self.assertLess(start, end)
                    self.assertGreater(headway, 0)
                    self.assertEqual(exact, 0)

    def test_sunday_and_weekday_calendars(self):
        for route in self.data["routes"]:
            for pattern in route["patterns"]:
                calendar = self.data["calendars"][pattern["service"]]
                self.assertEqual(calendar["sunday"], "1" if route["id"] == "8022-10" else "0")

    def test_map_has_roads_and_buildings(self):
        data = json.loads((ROOT / "app/src/main/assets/basemap.json").read_text())
        kinds = {f["kind"] for f in data["features"]}
        self.assertTrue({"road", "building", "water"}.issubset(kinds))
        self.assertIn("OpenStreetMap", data["attribution"])

    def test_times_after_midnight(self):
        self.assertEqual(time_seconds("25:10:03"), 90603)
        with self.assertRaises(ValueError):
            time_seconds("24:60:00")


if __name__ == "__main__":
    unittest.main()
