"""Check one real 5D client receipt and raw recording; never starts Minecraft."""
from __future__ import annotations

import argparse
import bisect
import json
import math
from pathlib import Path


WINDOWS = ("collapsed-idle", "collapsed-drag", "expanded-idle", "expanded-drag")
SHOTS = ("field-first-person", "field-open", "field-esc", "field-reopen", "field-move-held",
         "field-move-release", "field-dock", "field-zoom", "field-turn-held", "field-turn", "field-layer",
         "field-iso", "field-iso-return", "field-site", "field-mask", "field-channel-choice", "field-channel-apply",
         "field-channel", "field-pick", "field-hatch-choice", "field-hatch-apply", "field-hatch", "field-restored")
RAW_LIMIT = 1280 * 720 * 4 * 900
MASKS = ("attack", "use", "wheel", "slot")


def check(value, reason):
    if not value:
        raise ValueError(reason)


def integers(values, label, *, increasing=False):
    check(isinstance(values, list) and len(values) > 0 and all(type(x) is int for x in values), label)
    if increasing:
        check(all(a < b for a, b in zip(values, values[1:])), label + ": timestamps not strictly increasing")
    return values


def raw_windows(rows, names=WINDOWS):
    check(isinstance(rows, list) and [x["name"] for x in rows] == list(names), "missing/reordered timing windows")
    result = {}
    previous = None
    for row in rows:
        name = row["name"]
        t = integers(row["renderNs"], name, increasing=True)
        r = integers(row["redrawSerial"], name + ": redraws")
        check(len(t) >= 33 and t[-1] - t[0] >= 10**9 and (previous is None or t[0] > previous), name + ": short/overlapping window")
        check(len(r) == len(t) and min(r) >= 0 and all(a <= b for a, b in zip(r, r[1:])), name + ": invalid redraw serial")
        motions = row["dragEvents"]
        check(type(motions) is int and (motions >= 4 if name.endswith("-drag") else motions == 0), name + ": missing/wrong drag")
        previous = t[-1]
        durations = sorted(b-a for a, b in zip(t, t[1:]))  # exclude warm-up and inter-window gaps
        def pct(p):
            return durations[math.ceil(len(durations) * p) - 1] / 1e6
        result[name] = dict(intervals=len(durations), spanMs=(t[-1] - t[0]) / 1e6,
                            p50Ms=pct(.5), p95Ms=pct(.95), p99Ms=pct(.99), maxMs=durations[-1]/1e6,
                            redraws=r[-1]-r[0], dragEvents=motions)
    return result


def film_index(meta, file_size, marks):
    w, h = meta["width"], meta["height"]
    t = integers(meta["framesNs"], "film", increasing=True)
    check(type(w) is int and type(h) is int and w > 0 and h > 0 and len(t) >= len(SHOTS)
          and w <= 1280 and h <= 720 and len(t) <= 900 and file_size <= RAW_LIMIT
          and meta["rawByteLimit"] == RAW_LIMIT and file_size == len(t) * w * h * 4
          and "failedFrame" not in meta, "invalid RGBA pair, frame/byte ceiling or failed frame")
    check([m["name"] for m in marks] == list(SHOTS), "missing/reordered visual marks")
    stamps = integers([m["ns"] for m in marks], "visual marks", increasing=True)
    result = {}
    last = -1
    for label, when in zip(SHOTS, stamps):
        idx = bisect.bisect_left(t, when)  # first real frame AFTER the scene witnesses the action
        check(t[0] <= when <= t[-1] and last < idx < len(t), label + ": missing a distinct post-action frame")
        check(type(meta[label]) is int and meta[label] == idx, label + ": claimed keyframe is not first rendered evidence")
        result[label] = dict(frame=idx, seconds=round((t[idx]-t[0])/1e9, 6))
        last = idx
    return result


def picture_sanity(raw, meta, index):
    """Reject blank or reused still evidence. Pixel positions are not proof of HUD/content correctness."""
    w, h = meta["width"], meta["height"]
    offsets = [4*((y*h//19)*w + x*w//23) for y in range(1, 19) for x in range(1, 23)]
    stride = w*h*4
    signatures = {}
    with raw.open("rb") as frames:
        for name, info in index.items():
            frames.seek(info["frame"]*stride)
            pixels = frames.read(stride)
            check(len(pixels) == stride, name + ": incomplete RGBA")
            sig = tuple(pixels[i:i+3] for i in offsets)
            check(len(set(sig)) >= 4, name + ": blank or near-uniform keyframe")
            signatures[name] = sig
    check(len(set(signatures.values())) >= 4 and signatures["field-open"] != signatures["field-first-person"]
          and signatures["field-open"] != signatures["field-esc"], "no real Field/world transitions in the recorded frames")


def first_person(proof):
    check(proof["orthographicActive"] is False and all(proof[k] is True for k in ("guiClosed", "hudVisible",
          "playerCamera", "gameFocus")), "did not return to ordinary first-person HUD")
    check(type(proof["systemWindowActive"]) is bool and type(proof["nativeMouseGrabbed"]) is bool,
          "missing physical vs private game focus distinction")


def layout(trace):
    box = trace["layout"]
    left, top, right, bottom, grid_y, w, h = (box[k] for k in ("left", "top", "right", "bottom",
        "gridCenterY", "screenWidth", "screenHeight"))
    check(all(type(n) is int for n in (left, top, right, bottom, grid_y, w, h))
          and 0 <= left < right < w/2 and 0 <= top < grid_y < bottom <= h, "miniature absent or clipped outside left")
    return {**box, "gridCenterInLowerHalf": grid_y >= h/2}


def inventory_slots(snapshot, label):
    sizes = snapshot.get("slotCounts")
    check(isinstance(sizes, dict) and set(sizes) == {"main", "armor"}
          and type(sizes["main"]) is int and sizes["main"] >= 36
          and type(sizes["armor"]) is int and sizes["armor"] >= 4, label + ": missing real server array lengths")
    rows = snapshot["inventory"]
    check(isinstance(rows, list) and len(rows) == sum(sizes.values()), label + ": incomplete inventory slot coverage")
    seen = {area: set() for area in sizes}
    for row in rows:
        area, slot = row.get("area"), row.get("slot")
        check(isinstance(area, str) and area in sizes and type(slot) is int and 0 <= slot < sizes[area],
              label + ": invalid inventory area/slot")
        check(slot not in seen[area], label + ": duplicate inventory slot " + str((area, slot)))
        seen[area].add(slot)
    for area, length in sizes.items():
        check(len(seen[area]) == length, label + ": slot numbers are not continuous in " + area)
    slot = snapshot["selectedSlot"]
    check(type(slot) is int and slot in seen["main"], label + ": selected slot is not in the main array")
    return sizes


def check_gesture(witness, button, held_mark, released_mark, times, index):
    moves = witness["motions"]
    check(witness["button"] == button and len(moves) == 6, held_mark + ": missing six native drag moves")
    events = [witness["pressNs"], *(motion["ns"] for motion in moves), witness["releaseNs"]]
    integers(events, held_mark, increasing=True)
    check(events[-1] - events[0] >= 500_000_000, held_mark + ": gesture was too fast to review")
    xs = [witness["startX"], *(motion["x"] for motion in moves)]
    integers(xs, held_mark + ": expected rightwards pointer path", increasing=True)
    integers([witness["startY"], *(motion["y"] for motion in moves)], held_mark + ": pointer y")
    held_frames = []
    for before, after in zip(events, events[1:]):
        frame = bisect.bisect_left(times, before)
        check(frame < len(times) and times[frame] < after, held_mark + ": a held step had no actual captured frame")
        held_frames.append(frame)
    # The midpoint and later settled mark directly identify the observed held and released frames.
    check(index[held_mark]["frame"] == held_frames[3]
          and times[index[released_mark]["frame"]] >= events[-1],
          held_mark + ": missing midpoint or post-release evidence")
    return {"heldFrames": held_frames, "durationMs": (events[-1]-events[0])/1e6}


def check_film_actions(trace, meta, index):
    times = meta["framesNs"]
    returned = trace["isoReturnedField"]
    first, last, close = (returned[k] for k in ("firstFrame", "lastFrame", "closeNs"))
    check(returned["sameField"] is True and returned["anchor"] == trace["mainIso"]["anchor"]
          and all(type(v) is int for v in (first, last, close))
          and index["field-iso-return"]["frame"] <= first <= last < index["field-site"]["frame"]
          and last - first >= 5 and times[last] - times[first] >= 600_000_000
          and times[last] < close and bisect.bisect_left(times, close) == last + 1,
          "Returned Field was not visible in enough actual frames before the next Esc")
    timing = {}
    rebuilds = trace["nativeRebuilds"]
    check(set(rebuilds) == {"channel", "hatch"}, "Missing native rebuild evidence")
    for name, row in rebuilds.items():
        choice, apply, done = (index[k]["frame"] for k in (f"field-{name}-choice", f"field-{name}-apply", f"field-{name}"))
        req, accepted, before, ready = (row[k] for k in ("requestNs", "admittedRevision", "beforeRevision", "readyNs"))
        check(all(type(v) is int for v in (req, accepted, before, ready)) and before <= accepted
              and type(row["sawUnready"]) is bool and row["editable"] is True
              and times[choice] < req <= times[apply] < ready <= times[done] and ready-req >= 500_000_000,
              name + ": late/drop/missing native revision, permission or recorded pause")
        timing[name] = {"waitMs": (ready-req)/1e6, "sawUnready": row["sawUnready"]}
    return {"returnDwellMs": (times[last]-times[first])/1e6,
            "move": check_gesture(trace["moveGesture"], 0, "field-move-held", "field-move-release", times, index),
            "turn": check_gesture(trace["turnGesture"], 1, "field-turn-held", "field-turn", times, index),
            "rebuilds": timing}


def check_capture(trace):
    first_person(trace["escaped"])
    check(all(abs(trace["escaped"][k] - trace["firstPerson"][k]) < .01 for k in ("yaw", "pitch")),
          "Esc changed the original first-person look")
    start, drag, nudge, raise_, lower = (integers(trace[k], k) for k in
        ("largeAnchor", "dragAnchor", "nudgedAnchor", "raisedAnchor", "loweredAnchor"))
    check(all(len(p) == 3 for p in (start, drag, nudge, raise_, lower)) and drag != start and drag[1] == start[1]
          and nudge == [drag[0], drag[1], drag[2]-1] and raise_ == [nudge[0], nudge[1]+1, nudge[2]]
          and lower == nudge, "anchor movement, UP/raise/lower sequence differs")
    iso = trace["mainIso"]
    check(iso["owner"] == "gtmb:blueprint" and iso["sameBlueprintInstance"] is True and iso["anchor"] == lower
          and trace["isoReturn"] is True, "main ISO not the same locked projection")
    check(trace["zoom"]["after"] > trace["zoom"]["before"] and trace["turn"]["after"] > trace["turn"]["before"]
          and trace["layer"]["after"] == trace["layer"]["before"]-1, "zoom, independent orbit or layer witness missing")
    before, after = trace["beforeWorld"], trace["afterWorld"]
    slots = inventory_slots(before, "beforeWorld")
    inventory_slots(after, "afterWorld")
    a, b = before["A"], before["B"]
    check(before == after and a["controllerId"] == b["controllerId"] == 1000
          and a["extendedFacing"] != b["extendedFacing"] and (a["x"], a["y"], a["z"]) == (169, 16, 184)
          and len(a["solids"]) == len(b["solids"]) == 1,
          "real physical EBF pair, inventory or selected slot changed")
    site = trace["site"]
    check(site["controllerId"] == 1000 and site["anchor"] == [a["x"], a["y"], a["z"]]
          and site["facing"] == a["extendedFacing"] and site["firstPerson"] is True, "EBF acquired from wrong world/camera")
    rows = trace["maskActions"]
    check([r["name"] for r in rows] == list(MASKS) and all(r["nativeDrained"] is True and r["worldInteractions"] == 0
          and r["selectedSlot"] == trace["beforeWorld"]["selectedSlot"] for r in rows), "missing masked input or a world leak")
    check(trace["channel"] == dict(beforeTier=1, appliedTier=3, changedCells=16), "coil change lacks native readback")
    hatch, pick = trace["unpaidHatch"], trace["pick"]
    fixed = dict(x=169, y=19, z=184, model=12737, front=0)
    check(hatch == fixed and all(pick[k] == v for k, v in fixed.items())
          and 0 <= pick["selectedRank"] == pick["bufferRank"], "wrong miniature pick or native hatch edit")
    r = trace["restoration"]
    check(r["originalSurvival"] is True and r["anchorAir"] is True and r["anchorBAir"] is True
          and r["remainingFootprintBlocks"] == 0 and r["loanSlotsEmpty"] is True, "EBF fixture recovery missing")
    return slots


def verify(root):
    read = lambda p: json.loads(p.read_text(encoding="utf-8-sig"))
    receipt = read(root / "receipt.json")
    host = receipt["checks"]
    cleanup = receipt["cleanup"]
    check(receipt["module"] == "gtmb" and receipt["status"] == host["status"] == "PASS"
          and host["profile"] == "iso-projection" and host["realClient"] is True
          and receipt["forcedStop"] is False and cleanup.get("helperRemoved") is True
          and cleanup.get("worldDeleted") is True, "not a passing restored registered client")
    trace = host["field5d"]
    check(trace["v"] in (1, 2) and receipt["runId"] == host["runId"] == trace["runId"], "wrong trace/run")
    check(trace["restoredLocalFixture"] is True and trace["restoredOriginalGameFocus"] is True
          and type(trace["syntheticDesktopFocus"]) is bool and trace["showcaseCells"] >= 4000,
          "private focus or large fixture evidence missing")
    first_person(trace["firstPerson"])
    first_person(trace["finalFirstPerson"])
    mode = trace["mode"]
    for name in (("largeCamera", "siteCamera") if mode == "capture" else ("largeCamera",)):
        cam = trace[name]
        check(cam["sections"] > 0 and cam["failedSections"] == 0 and cam["frames"] > 0,
              "native scene not presented: " + name)
    common = dict(runId=trace["runId"], mode=mode, layout=layout(trace), isoKey=trace["isoKeyName"],
                  syntheticDesktopFocus=trace["syntheticDesktopFocus"], largeCells=trace["showcaseCells"])
    if mode == "timing":
        check(trace["rgbaFrames"] == 0 and trace["marks"] == [] and not (root / "field-5d.rgba").exists()
              and not (root / "field-5d.json").exists(), "film readback contaminated timing")
        if trace["v"] == 2:
            names = (*WINDOWS[:2], "expanded-loading", *WINDOWS[2:])
            windows = raw_windows([*trace["windows"][:2], trace["unfold"], *trace["windows"][2:]], names)
            check(trace["unfoldEnd"] == trace["expanded-idleStart"]
                  and trace["expanded-idleStart"]["settled"] is True and trace["quietNs"] >= 350_000_000,
                  "unfold did not settle within the bounded warm-up")
            check(trace["expanded-idleEnd"]["frames"] == trace["expanded-idleStart"]["frames"],
                  "framebuffer submission during stationary view")
        else:
            windows = raw_windows(trace["windows"])
        for k in WINDOWS:
            draws = windows[k]["redraws"]
            check(draws > 0 if k == "expanded-drag" else draws == 0,
                  f"{k}: unexpected redraw count {draws} ({trace.get(k+'Start')} -> {trace.get(k+'End')})")
        return {**common, "windows": windows, "redrawExpectationsMet": True}
    check(mode == "capture" and trace["windows"] == [], "capture cannot certify performance")
    slots = check_capture(trace)
    meta = read(root / "field-5d.json")
    check(meta["runId"] == trace["runId"] and meta["framesNs"] and type(trace["rgbaFrames"]) is int
          and len(meta["framesNs"]) == trace["rgbaFrames"], "capture/run mismatch")
    raw = root / "field-5d.rgba"
    index = film_index(meta, raw.stat().st_size, trace["marks"])
    actions = check_film_actions(trace, meta, index)
    picture_sanity(raw, meta, index)
    return {**common, "inventorySlots": slots, "captureActions": actions, "reviewRequired": True, "keyframes": index}


if __name__ == "__main__":
    cli = argparse.ArgumentParser(description=__doc__)
    cli.add_argument("client", type=Path, help="the client folder for ONE host run")
    args = cli.parse_args()
    try:
        print(json.dumps(verify(args.client), ensure_ascii=False, indent=2))
    except (KeyError, TypeError, OSError, ValueError) as error:
        cli.exit(1, f"{error}\n")
