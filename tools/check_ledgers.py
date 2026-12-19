#!/usr/bin/env python3
"""Independent, standard-library reference for the optional four-year Kotlin acceptance run."""
from __future__ import annotations

from decimal import Decimal, ROUND_HALF_UP
import csv
import hashlib
import io
import math
from pathlib import Path
import sys
import zipfile

BASE = Path(__file__).resolve().parents[1]
CACHE = Path(sys.argv[1]) if len(sys.argv) > 1 else Path.home() / ".local/share/market-replay/cache"
SYMBOL = "BTCUSDT"
START, END = 1669852800000, 1796083200000
MONTHS = [f"{2022 + (n+11)//12}-{(n+11)%12+1:02d}" for n in range(48)]


def rows(path):
    raw = path.read_bytes()
    expected = (path.parent / (path.name + ".CHECKSUM")).read_text().split()[0]
    if hashlib.sha256(raw).hexdigest() != expected:
        raise ValueError(f"Bad checksum for {path.name}")
    with zipfile.ZipFile(io.BytesIO(raw)) as archive, archive.open(path.stem + ".csv") as data:
        for record in csv.reader(io.TextIOWrapper(data, "ascii")):
            if record[0] != "open_time":
                yield record


def minute_rows():
    expected = START
    for date in MONTHS:
        path = CACHE / "monthly" / SYMBOL / "1m" / f"{SYMBOL}-1m-{date}.zip"
        for line in rows(path):
            if int(line[0]) != expected:
                raise ValueError(f"Expected timestamp {expected}")
            yield expected, *map(float, line[1:5])
            expected += 60000
    if expected != END:
        raise ValueError("Unexpected end of history")


def funding_rates():
    marks = {}
    for frequency in ("monthly", "daily"):
        for path in (CACHE / frequency / SYMBOL / "1h").glob("*.zip"):
            for line in rows(path):
                marks.setdefault(int(line[0]), float(line[1]))
    data = (CACHE / "funding" / f"{SYMBOL}-2022-12-01-2026-12-01.csv").read_text().splitlines()
    if data[0] != hashlib.sha256("\n".join(data[1:]).encode()).hexdigest():
        raise ValueError("Invalid funding history")
    rates = {}
    for ms, r, price in csv.reader(data[1:]):
        at = int(ms) // 3600000 * 3600000
        rates[at] = float(r) * (float(price) if price else marks[at])
    return rates


class Reference:
    """One independent event loop for a fixed EMA(9,21) / ATR(14) example only."""

    def __init__(self, length, rates):
        self.length = length
        self.rates = rates
        self.cash, self.funding, self.units = 1000.0, 0.0, 0.0
        self.direction = 0
        self.prev = self.fast = self.slow = self.atr = None
        self.start = self.stop = self.take = self.entry = 0
        self.next_order = None
        self.n = self.deals = 0
        self.output = open(BASE / f"build/reports/benchmark-{length}.csv", encoding="ascii")
        self.records = csv.DictReader(self.output)

    def verify(self, exit_bar, price, reason, mark):
        expected = next(self.records)
        fields = ("signal", "direction", "open", "exit", "reason")
        actual = (self.start - 1, self.direction, self.start, exit_bar, reason)
        if tuple(expected[k] for k in fields) != tuple(str(x) for x in actual):
            raise ValueError(f"{self.length}m divergence at deal {self.deals+1}: {actual}, {expected}")
        cost = self.units * (self.entry + price) * 0.0005
        net = self.units * self.direction * (mark - self.entry) + self.funding - cost
        check = {"price": self.entry, "size": self.units, "fees": cost, "funding": self.funding, "net": net}
        if price:
            check["exitPrice"] = price
        for key, x in check.items():
            value = float(expected[key])
            if not math.isclose(value, x, rel_tol=2e-8, abs_tol=1e-12):
                raise ValueError(f"{self.length}m {self.deals+1} {key} {x} != {value}")
        self.cash += net
        self.deals += 1
        self.direction = 0

    def step(self, stamp, o, h, low, c):
        index, offset = divmod(self.n, self.length)
        if not offset:
            self.high, self.low = h, low
        else:
            self.high, self.low = max(h, self.high), min(low, self.low)
        if self.direction and stamp in self.rates:
            self.funding -= self.direction * self.units * self.rates[stamp]
        if self.next_order is not None:
            self.direction, ticks, gain = self.next_order
            self.entry = o * (1.0 + 0.0001 * self.direction)
            self.units = self.cash / self.entry
            tick_price = Decimal(str(o)) * (10000 + self.direction) / 1000
            exact = tick_price.to_integral_value(rounding=ROUND_HALF_UP)
            self.stop = float((exact - self.direction * ticks) / 10)
            self.take = float((exact + self.direction * gain) / 10)
            self.start, self.funding = index, 0.0
            self.next_order = None
        if self.direction:
            d = self.direction
            unfavorable, favorable = (low, h) if d > 0 else (h, low)
            if d * (o - self.stop) <= 0:
                fill = o * (1 - 0.0001 * d)
                self.verify(index, fill, "STOP", fill)
            elif d * (o - self.take) >= 0:
                self.verify(index, o, "TARGET", o)
            elif d * (unfavorable - self.stop) <= 0:
                fill = self.stop * (1 - 0.0001 * d)
                self.verify(index, fill, "STOP", fill)
            elif d * (favorable - self.take) >= 0:
                self.verify(index, self.take, "TARGET", self.take)
        self.n += 1
        if offset != self.length - 1:
            return
        prev = c if self.prev is None else self.prev
        tr = max(self.high - self.low, abs(self.high - prev), abs(prev - self.low))
        self.prev = c
        k = min(14, index + 1)
        self.atr = tr if self.atr is None else ((k - 1) * self.atr + tr) / k
        if self.fast is None:
            self.fast = self.slow = c
        old = self.fast - self.slow
        self.fast = (4 * self.fast + c) / 5
        self.slow = (10 * self.slow + c) / 11
        d = 1 if old <= 0 and self.fast > self.slow else -1 if old >= 0 and self.fast < self.slow else 0
        if d and not self.direction and index >= 13:
            self.next_order = d, max(1, int(self.atr * 10 + 0.5)), max(1, int(self.atr * 30 + 0.5))

    def finish(self):
        if self.direction:
            self.verify("null", 0, "null", self.prev)
        if next(self.records, None) is not None:
            raise ValueError("Extra ledger records")
        self.output.close()
        print(f"{self.length}m confirmed {self.deals:,} records, final equity {self.cash:.12g}")


if __name__ == "__main__":
    rates = funding_rates()
    tests = [Reference(n, rates) for n in (15, 1)]
    for row in minute_rows():
        for ref in tests:
            ref.step(*row)
    for ref in tests:
        ref.finish()
