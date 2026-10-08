#!/usr/bin/env python3
"""Summarize Android SurfaceFlinger --latency captures for A/B comparison."""

from __future__ import annotations

import argparse
import csv
import math
import sys
from dataclasses import dataclass
from pathlib import Path


INVALID_TIMESTAMP = 9_223_372_036_854_775_807


@dataclass(frozen=True)
class Summary:
    file: str
    samples: int
    duration_seconds: float
    presented_fps: float
    refresh_ms: float
    interval_p50_ms: float
    interval_p90_ms: float
    interval_p99_ms: float
    one_refresh_percent: float
    two_refresh_percent: float
    three_plus_percent: float
    estimated_missed_vsyncs: int


def percentile(values: list[int], percent: int) -> int:
    ordered = sorted(values)
    index = math.ceil(len(ordered) * percent / 100) - 1
    return ordered[max(0, min(index, len(ordered) - 1))]


def parse_capture(path: Path) -> Summary:
    lines = [line.strip() for line in path.read_text().splitlines() if line.strip()]
    if not lines:
        raise ValueError("capture is empty")
    refresh_ns = int(lines[0])
    if refresh_ns <= 0:
        raise ValueError(f"invalid refresh period: {refresh_ns}")

    presented_ns: list[int] = []
    for line in lines[1:]:
        columns = line.split()
        if len(columns) < 3:
            continue
        actual_ns = int(columns[1])
        if actual_ns not in (0, INVALID_TIMESTAMP):
            presented_ns.append(actual_ns)
    presented_ns = sorted(set(presented_ns))
    intervals = [
        current - previous
        for previous, current in zip(presented_ns, presented_ns[1:])
        if current > previous
    ]
    if not intervals:
        raise ValueError("capture has fewer than two valid presentation timestamps")

    refresh_counts = [max(1, int(round(interval / refresh_ns))) for interval in intervals]
    one_refresh = sum(count == 1 for count in refresh_counts)
    two_refresh = sum(count == 2 for count in refresh_counts)
    three_plus = sum(count >= 3 for count in refresh_counts)
    duration_ns = presented_ns[-1] - presented_ns[0]
    interval_count = len(intervals)
    return Summary(
        file=str(path),
        samples=len(presented_ns),
        duration_seconds=duration_ns / 1_000_000_000,
        presented_fps=interval_count * 1_000_000_000 / duration_ns,
        refresh_ms=refresh_ns / 1_000_000,
        interval_p50_ms=percentile(intervals, 50) / 1_000_000,
        interval_p90_ms=percentile(intervals, 90) / 1_000_000,
        interval_p99_ms=percentile(intervals, 99) / 1_000_000,
        one_refresh_percent=one_refresh * 100 / interval_count,
        two_refresh_percent=two_refresh * 100 / interval_count,
        three_plus_percent=three_plus * 100 / interval_count,
        estimated_missed_vsyncs=sum(count - 1 for count in refresh_counts),
    )


def main() -> int:
    parser = argparse.ArgumentParser()
    parser.add_argument("captures", nargs="+", type=Path)
    args = parser.parse_args()
    summaries: list[Summary] = []
    for path in args.captures:
        try:
            summaries.append(parse_capture(path))
        except (OSError, ValueError) as error:
            print(f"{path}: {error}", file=sys.stderr)
            return 2

    writer = csv.writer(sys.stdout)
    writer.writerow(Summary.__dataclass_fields__.keys())
    for summary in summaries:
        writer.writerow(
            (
                summary.file,
                summary.samples,
                f"{summary.duration_seconds:.3f}",
                f"{summary.presented_fps:.2f}",
                f"{summary.refresh_ms:.3f}",
                f"{summary.interval_p50_ms:.3f}",
                f"{summary.interval_p90_ms:.3f}",
                f"{summary.interval_p99_ms:.3f}",
                f"{summary.one_refresh_percent:.1f}",
                f"{summary.two_refresh_percent:.1f}",
                f"{summary.three_plus_percent:.1f}",
                summary.estimated_missed_vsyncs,
            ),
        )
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
