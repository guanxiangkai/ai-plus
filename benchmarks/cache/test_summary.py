import csv
import io
import unittest
from contextlib import redirect_stdout

from run import HEADER, profiles
from summarize import summarize


class SummaryTest(unittest.TestCase):
    def setUp(self):
        self.a = "1,old,dict-wave,64,1,640,100000000,6400,100,200,300,10,1000,640,0,0"
        self.b = "1,new,dict-wave,64,1,640,20000000,32000,50,100,150,8,800,10,0,0"

    def collect(self, *rows, forks=1):
        out = io.StringIO()
        with redirect_stdout(out):
            summarize(csv.DictReader([HEADER, *rows]), "old", "new", forks, [64], ["dict-wave"])
        return {r["metric"]: r for r in csv.DictReader(io.StringIO(out.getvalue()))}

    def test_capacity_is_a_separate_candidate_profile(self):
        self.assertEqual(profiles(1, 0, "spel-hot", 8192), [("A", None), ("B", None)])
        self.assertEqual(profiles(2, 0, "spel-wide", None), [("B", None), ("A", None)])
        positions = []
        for fork in range(1, 4):
            group = profiles(fork, 0, "spel-wide", 8192)
            self.assertCountEqual(group, [("A", None), ("B", None), ("B", 8192)])
            positions.append(group.index(("B", 8192)))
        self.assertEqual(sorted(positions), [0, 1, 2])

    def test_wave_units_and_order(self):
        result = self.collect(self.b, self.a)
        self.assertEqual(result["ops_s"]["change_percent"], "400.0")
        self.assertEqual(result["loads_per_wave"]["base"], "64.0")
        self.assertEqual(result["loads_per_wave"]["head"], "1.0")
        self.assertEqual(result["ms_per_wave"]["head"], "2.0")
        self.assertEqual(result["gc_ms"]["change_percent"], "")

    def test_median_and_range(self):
        rows = [str(i) + row[1:].replace(",300,", f",{p},")
                for i, p in enumerate([500, 350, 1000], 1) for row in (self.a, self.b)]
        metric = self.collect(*rows, forks=3)["p99_ns"]
        self.assertEqual([metric[k] for k in ("base_min", "base", "base_max")],
                         ["350.0", "500.0", "1000.0"])

    def test_invalid_data(self):
        for pair in [(self.a,), (self.a, self.b, self.a),
                     (self.a, self.b.replace("new", "other")),
                     (self.a, self.b.replace("32000", "nan")),
                     (self.a, self.b.replace("32000", "123")),
                     (self.a, self.b.replace("150,", "10,")),
                     (self.a, self.b.replace("800,10,", "800,9,"))]:
            with self.subTest(rows=pair), self.assertRaises(ValueError):
                self.collect(*pair)


if __name__ == "__main__":
    unittest.main()
