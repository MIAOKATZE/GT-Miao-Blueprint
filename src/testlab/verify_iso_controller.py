"""Independently read the real host receipts and RGBA streams. Does not start a client or edit evidence."""
from __future__ import annotations

import argparse
import json
import math
from pathlib import Path


ISO = ("ebf-before", "ebf-review-before-cancel", "ebf-modal-cancelled", "ebf-review",
       "ebf-completed", "ebf-repeat", "ebf-new-lock",
       "ebf-review-again", "ebf-exhausted")
QUICK = ("ebf-quick-before", "ebf-quick", "ebf-quick-paid")


def expect(ok, reason):
    if not ok:
        raise ValueError(reason)


def check_film(path, names):
    film = json.loads(path.read_text(encoding="utf-8"))
    w, h, times = film["width"], film["height"], film["framesNs"]
    expect(type(w) is int and type(h) is int and w > 0 and h > 0, "invalid dimensions")
    expect(len(times) > len(names) and all(type(n) is int for n in times)
           and all(x < y for x, y in zip(times, times[1:])), "missing or nonmonotonic render times")
    points = [film[name] for name in names]
    expect(all(type(i) is int and 0 <= i < len(times) for i in points)
           and all(a < b for a, b in zip(points, points[1:])), "keyframes missing, unordered or out of range")
    expect("failedFrame" not in film, "camera discontinuity recorded")
    expect(type(film.get("unthrottledFrames")) is int and 1 < film["unthrottledFrames"] <= len(times),
           "no continuous rendered frames around the native submit")
    raw = path.with_suffix(".rgba")
    stride = w * h * 4
    expect(raw.stat().st_size == len(times) * stride, "raw byte count does not match frame times")
    # This rejects a repeated still or empty framebuffer, not subtle flicker. Watch the actual film as well.
    tile = []
    with raw.open("rb") as source:
        for i in points:
            source.seek(i * stride)
            frame = source.read(stride)
            offsets = (4 * ((y * h // 13) * w + x * w // 17) for y in range(1, 13) for x in range(1, 17))
            sample = tuple(frame[offset:offset + 3] for offset in offsets)
            expect(len(set(sample)) >= 4, "blank keyframe")
            tile.append(sample)
    expect(len(set(tile)) >= 3 and tile[0] != tile[1] and tile[1] != tile[-1], "keyframe does not show the modal/world changes")
    return film, {"frames": len(times), "largestFrameGapMs": round(max(b-a for a, b in zip(times, times[1:])) / 1e6, 1)}


def check_snapshot(log, key, built, left):
    row = log[key]
    expect(row["serverSolidCells"] == built * 34 and row["controllersInInventory"] == left, f"{key}: world/controller count")
    bill = {}
    for item in row["materials"]:
        label = (item["item"], item["damage"])
        # Some material variants can share item/meta but differ in NBT. Their counts must still balance.
        per = item["perEbf"]
        expect(type(per) is int and per > 0 and item["inInventory"] == left * per, f"{key}: wrong payment for {label}")
        bill[label] = bill.get(label, 0) + per
    expect(sum(bill.values()) == 34 and len(bill) > 1, f"{key}: incomplete EBF bill")
    return bill


def check_native(log, key, remains, anchor=None):
    r = log[key]
    expect(r["phase"] == "COMPLETE" and r["placed"] == 34 and type(r["satisfied"]) is int
           and r["satisfied"] >= 0 and r["total"] == r["placed"] + r["satisfied"]
           and r["controllerRemaining"] is remains and r["anchor"] == anchor, f"{key}: wrong native settlement")


def verify(root):
    receipt = json.loads((root / "receipt.json").read_text(encoding="utf-8-sig"))
    checks = receipt["checks"]
    expect(receipt["module"] == "gtmb" and receipt["status"] == "PASS" and checks["profile"] == "iso-projection"
           and receipt["runId"] == checks["runId"] and checks["realClient"] is True and checks["status"] == "PASS",
           "not a passing matching registered GTMB integrated-client receipt")
    iso, first_film = check_film(root / "iso-controller-build.json", ISO)
    quick, quick_film = check_film(root / "ebf-first-person-quick.json", QUICK)
    a, b = iso["controllerBuild"], quick["controllerBuild"]
    actual = checks["editor"]["controllerBuild"]
    for key in ("materialOnlyWorld", "cancelKeptLockedTargetAndCamera", "twoConfirmationClicks"):
        expect(a[key] is True and b[key] is True and actual[key] is True, f"{key}: ISO interaction missing")
    for key in ("nativeFirst", "nativeSecond", "before", "afterFirst", "afterSecond", "firstAnchor", "secondAnchor"):
        expect(a[key] == b[key] == actual[key], f"{key}: receipts disagree")
    for key in ("nativeQuick", "quickBefore", "quickAfter", "restoredQuickAir"):
        expect(b[key] == actual[key], f"{key}: receipts disagree")
    expect(a["mode"] == "survival-real-carried-ebf" and a["restoredServerAir"] is True, "ISO fixture unfinished")
    p, q = a["firstAnchor"], a["secondAnchor"]
    expect(p == [169, 10, 184] and len(q) == 3 and all(type(v) is int for v in q) and q[1] == p[1]
           and abs(p[0]-q[0]) + abs(p[2]-q[2]) == 5 and a["firstReviewRows"] > 1 and a["secondReviewRows"] > 1,
           "missing distinct site or second EBF review")
    expect(a["sameOwnerEpoch"] is True and all(a[k] > 0 for k in ("reviewFrames", "afterFirstFrames", "afterSecondFrames"))
           and a["renderFrames"] >= sum(a[k] for k in ("reviewFrames", "afterFirstFrames", "afterSecondFrames")),
           "missing observed ISO frames")
    for k, bound in (("maxPositionDelta", .25), ("maxAngleDegrees", .4), ("maxRelativeZoomDelta", .015)):
        expect(math.isfinite(a[k]) and 0 <= a[k] < bound, f"{k}: camera jumped")
    bill = check_snapshot(a, "before", 0, 2)
    for key, built, left in (("afterFirst", 1, 1), ("afterSecond", 2, 0)):
        expect(check_snapshot(a, key, built, left) == bill, f"{key}: changed declared bill")
    check_native(a, "nativeFirst", True, p)
    check_native(a, "nativeSecond", False, q)
    expect(b["restoredQuickAir"] is True and check_snapshot(b, "quickBefore", 0, 1) == check_snapshot(b, "quickAfter", 1, 0),
           "first-person quick did not pay or restore")
    check_native(b, "nativeQuick", False, p)
    # The first payment deliberately receives two clicks. The snapshots above require only one debit.
    for info, events in ((iso, [("material-cancel", "ebf-review-before-cancel", "ebf-modal-cancelled"),
                               ("material-confirm", "ebf-review", "ebf-completed"),
                               ("material-confirm-duplicate", "ebf-review", "ebf-completed"),
                               ("material-confirm-again", "ebf-review-again", "ebf-exhausted")]),
                         (quick, [("quick-confirm", "ebf-quick", "ebf-quick-paid")])):
        times = info["framesNs"]
        clicks = [c for c in info["clicks"] if times[0] <= c["ns"] <= times[-1]]
        expect(len(clicks) == len(events), "missing or extra modal click")
        previous = times[0]
        for click, (name, start, end) in zip(clicks, events):
            expect(click["target"] == name and previous <= click["ns"]
                   and times[info[start]] <= click["ns"] <= times[info[end]], f"{name}: wrong button or timing")
            previous = click["ns"]
    return {"iso": first_film, "firstPersonQuick": quick_film, "isoPaid": 68, "firstPersonPaid": 34}


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("client", type=Path, help="directory containing the original film JSON and RGBA pairs")
    print(json.dumps(verify(parser.parse_args().client), ensure_ascii=False))
