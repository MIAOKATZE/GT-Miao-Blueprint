"""Check one real 5D client receipt and raw recording; never starts Minecraft."""
from __future__ import annotations

import argparse
import bisect
import json
import math
from pathlib import Path


WINDOWS = ("collapsed-idle", "collapsed-drag", "expanded-idle", "expanded-drag")
# v5 adds aligned per-frame timing witnesses and exact passive/panel keyframe orientations.
INSET_COLUMNS = ("insetSerial", "sourceSerial", "frames", "view", "scene", "terrain", "meshRevision",
                 "compiledCells", "sections", "failedSections", "newSections", "blocks", "lighting", "tiles",
                 "yawRad", "pitchRad", "span", "centerX", "centerY", "centerZ", "ceiling")
CAMERA_PARAMS = INSET_COLUMNS[14:]
TERRAIN_DETAILS = ("newSections", "blocks", "lighting", "tiles")
ORIENTATION_SHOTS = ("field-first-person", "field-open")
SITE_MODES = (
    ("a-unselected-field", "field", "field-site-unselected", "world-shift-v"),
    ("a-unselected-ordinary", "ordinary", "field-site-ordinary", "field-shift-v"),
    ("a-selected-field", "field", "field-site", "shift-right"),
    ("edited-field", "field", "field-site-edited", None),
    ("retain-ordinary", "ordinary", "field-site-kept-world", "field-shift-v"),
    ("retain-field", "field", "field-site-reenter", "world-shift-v"),
    ("retain-iso", "iso", "field-site-iso", "field-v"),
    ("return-field", "field", "field-site-iso-return", "iso-shift-v"),
    ("retain-after-field-esc", "ordinary", "field-site-first-esc", "field-esc"),
    ("clear-after-world-esc", "ordinary", "field-site-cleared", "world-esc"),
)
SHOTS = ("field-first-person", "field-open", "field-esc", "field-reopen", "field-left-held",
         "field-left-release", "field-right-held", "field-right-release", "field-folded", "field-unfolded", "field-dock",
         "field-iso", "field-iso-return", *(row[2] for row in SITE_MODES[:3]), "field-mask",
         "field-channel-choice", "field-channel-apply", "field-channel", "field-pick", "field-hatch-choice",
         "field-hatch-apply", "field-hatch", *(row[2] for row in SITE_MODES[3:]), "field-restored")
ESCAPE, LEFT_SHIFT = 1, 42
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


def stationary(trace, slot=2):
    """Held input alone cannot invalidate the picture; redraws need a new real scene or terrain revision."""
    row = trace["windows"][slot]
    key = row.get("name", WINDOWS[slot])
    start, end = trace[key + "Start"], trace[key + "End"]
    current = trace.get("v") == 4
    if current:
        check(start.get("attached") is True and end.get("attached") is True and "sceneSerial" in row
              and "terrainSerial" in row, key + ": missing live inset counters")
    if "terrainSerial" not in row:
        check(start["frames"] == end["frames"], "framebuffer submission during stationary view")
        return 0
    changes = integers(row["terrainSerial"], "terrain revisions")
    scenes = integers(row["sceneSerial"], "scene revisions") if current else [start["scene"]] * len(changes)
    check(len(changes) == len(scenes) == len(row["redrawSerial"]) and start["view"] == end["view"]
          and scenes[-1] == end["scene"] and changes[-1] == end["terrain"], "idle camera or scene changed")
    before, old_scene = start["terrain"], start["scene"]
    last = row["redrawSerial"][-1] - (end["frames"] - start["frames"])
    available = False
    count = 0
    for terrain, scene, submitted in zip(changes, scenes, row["redrawSerial"]):
        check(before <= terrain <= before + 1 and last <= submitted <= last + 1, "idle counters jumped")
        check(old_scene <= scene <= old_scene + 1, "scene counter jumped")
        available |= terrain > before or scene > old_scene
        old_scene = scene
        if submitted > last:
            check(available, "framebuffer submission during stationary view without a new terrain revision")
            available = False
            count += 1
        before, last = terrain, submitted
    check(count == end["frames"] - start["frames"], "missing framebuffer submission")
    if current:
        check(row["redrawSerial"][-1] == end["redrawSerial"] and
              end["redrawSerial"] - start["redrawSerial"] == count, "timing serial disagrees with live framebuffer")
    if count and old_scene == start["scene"]:
        check(any(end[k] > start[k] for k in ("blocks", "lighting", "tiles", "newSections")),
              "no changed terrain behind redraws")
    return count


def inset_projection(view, label):
    check(isinstance(view, dict) and all(type(view.get(k)) in (int, float) and math.isfinite(view[k])
          for k in CAMERA_PARAMS[:-1]) and view["span"] > 0 and isinstance(view.get("ceiling"), str)
          and not math.isnan(float(view["ceiling"])), label + ": missing or invalid submitted camera")
    return view


def inset_sample(row, label):
    check(isinstance(row, list) and len(row) == len(INSET_COLUMNS), label + ": missing aligned inset sample")
    sample = dict(zip(INSET_COLUMNS, row))
    check(all(type(sample[k]) is int and sample[k] >= (-1 if k == "compiledCells" else 0)
              for k in INSET_COLUMNS[:14]) and min(sample["insetSerial"], sample["sourceSerial"], sample["frames"]) > 0
          and sample["failedSections"] == 0, label + ": invalid inset counters or broken terrain")
    return inset_projection(sample, label)


def stationary_v5(trace, slot):
    """Credit a render once per distinct real invalidation, never for a Core viewChanges increment alone."""
    row = trace["windows"][slot]
    key = row["name"]
    start, end = trace[key + "Start"], trace[key + "End"]
    samples = row.get("insetFrames")
    redraws = row["redrawSerial"]
    check(trace.get("insetColumns") == list(INSET_COLUMNS) and start.get("attached") is True
          and end.get("attached") is True and start.get("settled") is True and isinstance(samples, list)
          and len(samples) == len(redraws) == len(row["renderNs"]) > 0,
          key + ": missing complete per-frame live inset evidence or unsettled start")
    before = inset_sample(start["inset"], key + " start")
    previous, drawn = before, start["redrawSerial"]
    check(type(drawn) is int and drawn >= 0, key + ": invalid initial redraw serial")
    pending = set()
    result = dict(total=0, mesh=0, scene=0, terrain=0)
    for i, (raw, serial) in enumerate(zip(samples, redraws)):
        label = f"{key} frame {i}"
        now = inset_sample(raw, label)
        check(now["insetSerial"] == before["insetSerial"], label + ": framebuffer target replaced")
        check(all(now[k] == before[k] for k in CAMERA_PARAMS), label + ": submitted camera moved")
        deltas = {k: now[k] - previous[k] for k in ("frames", "view", "scene", "terrain", "sourceSerial")}
        submit = deltas["frames"]
        check(all(d in (0, 1) for d in deltas.values()) and type(serial) is int and serial - drawn == submit
              and now["meshRevision"] >= previous["meshRevision"], label + ": skipped/reversed inset counters")
        mesh = any(now[k] != previous[k] for k in ("meshRevision", "compiledCells", "sourceSerial"))
        # Core 1.0.18 increments viewChanges on refresh OR movement. The projection above is motionless;
        # GTMB records its revision/compiled count/source only after the refresh actually submits.
        check(deltas["view"] == int(mesh) and (not mesh or submit),
              label + ": Core refresh not backed by a submitted GTMB mesh revision, compilation or source change")
        details = [now[k] - previous[k] for k in TERRAIN_DETAILS]
        check(all(d >= 0 for d in details) and (not any(details) or deltas["terrain"])
              and (not deltas["terrain"] or any(details) or now["sections"] < previous["sections"]),
              label + ": no real changed (or unloaded) terrain behind terrain revision")
        if mesh:
            pending.add("mesh")
        if deltas["scene"]:
            pending.add("scene")
        if deltas["terrain"]:
            pending.add("terrain")
        if submit:
            check(pending, label + ": framebuffer submission without a fresh invalidation")
            result["total"] += 1
            for reason in pending:
                result[reason] += 1
            pending.clear()  # Core can coalesce scene/terrain, but each change is spent at its next render.
        previous, drawn = now, serial
    check(drawn == end.get("redrawSerial") and previous == inset_sample(end["inset"], key + " end")
          and previous["frames"] - before["frames"] == result["total"],
          key + ": last measured frame disagrees with the live end snapshot")
    return result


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


def picture_sanity(raw, meta, index, trace):
    """Reject blank or reused still evidence. Pixel positions are not proof of HUD/content correctness."""
    w, h = meta["width"], meta["height"]
    offsets = [4*((y*h//19)*w + x*w//23) for y in range(1, 19) for x in range(1, 23)]
    stride = w*h*4
    signatures, interiors = {}, {}
    boxes = {"field-first-person": trace["passiveLayout"], "field-open": trace["layout"],
             "field-unfolded": trace["unfoldedLayout"], "field-site": trace["siteLayout"]}
    with raw.open("rb") as frames:
        for name, info in index.items():
            frames.seek(info["frame"]*stride)
            pixels = frames.read(stride)
            check(len(pixels) == stride, name + ": incomplete RGBA")
            sig = tuple(pixels[i:i+3] for i in offsets)
            check(len(set(sig)) >= 4, name + ": blank or near-uniform keyframe")
            signatures[name] = sig
            if name in boxes:
                # Framebuffer rows originate at the bottom; sample the interior, not labels, border, or whole screen.
                b = boxes[name]
                iw, ih = b["right"] - b["left"] - 12, b["bottom"] - b["top"] - 28
                sample = []
                for gy in range(1, 10):
                    for gx in range(1, 16):
                        px = int((b["left"] + 6 + iw * gx / 16) * w / b["screenWidth"])
                        py = h - 1 - int((b["top"] + 22 + ih * gy / 10) * h / b["screenHeight"])
                        j = 4 * (py*w + px)
                        sample.append(pixels[j:j+3])
                check(len(set(sample)) >= 4, name + ": blank inset interior")
                interiors[name] = tuple(sample)
    check(len(set(signatures.values())) >= 4 and signatures["field-open"] != signatures["field-first-person"]
          and signatures["field-open"] != signatures["field-esc"], "no real Field/world transitions in the recorded frames")
    check(interiors["field-open"] != interiors["field-site"], "monitor image unchanged between distinct real scenes")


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
    if trace["v"] == 3:
        bw, bh = box.get("bufferWidth"), box.get("bufferHeight")
        width, height = right - left - 12, bottom - top - 58
        check(type(bw) is int and type(bh) is int and (bw, bh) == (448, 252)
              and 0 <= left <= 8 and top == 8 and width >= 80 and height == width * bh // bw
              and grid_y == top + 22 + height // 2, "missing or clipped 6B upper-left 448x252 inset")
    if trace["v"] >= 4:
        width, height = right - left - 12, bottom - top - 28
        factor, bw, bh = (box.get(k) for k in ("scaleFactor", "bufferWidth", "bufferHeight"))
        check(all(type(x) is int for x in (factor, bw, bh)) and factor > 0 and 0 <= left <= 8 and top == 8
              and width >= 80 and height == width * 9 // 16 and grid_y == top + 22 + height // 2
              and (bw, bh) == (width * factor, height * factor) and box.get("targetSizeMatches") is True,
              "missing/clipped live-resolution framebuffer in upper-left monitor")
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
          and index["field-iso-return"]["frame"] <= first <= last < index["field-site-unselected"]["frame"]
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
    result = {"returnDwellMs": (times[last]-times[first])/1e6,
              "left": check_gesture(trace["leftGesture"], 0, "field-left-held", "field-left-release", times, index),
              "right": check_gesture(trace["rightGesture"], 1, "field-right-held", "field-right-release", times, index),
              "rebuilds": timing}
    if trace["v"] >= 5:
        for name in ORIENTATION_SHOTS:
            row = trace["insetOrientations"][name]
            frame = index[name]["frame"]
            check(type(row.get("frame")) is int and type(row.get("ns")) is int
                  and row["frame"] == frame and row["ns"] == times[frame],
                  name + ": orientation not sampled from its actual captured frame")
        result["insetOrientationFrames"] = {name: index[name] for name in ORIENTATION_SHOTS}
    return result


def check_site_modes(trace, a, slot):
    check(trace.get("projectedShellCells") == 33, "expected 33 rendered EBF shell blocks")
    modes = trace.get("siteModes")
    check(isinstance(modes, list) and all(isinstance(row, dict) for row in modes)
          and [row.get("step") for row in modes] == [row[0] for row in SITE_MODES],
          "missing or reordered three-mode site evidence")
    stamps = integers([row.get("ns") for row in modes], "site mode observations", increasing=True)
    previous = -math.inf
    site = draft = pressed_side = None
    key = trace.get("isoKeyCode")
    check(type(key) is int and key > 0 and key not in (ESCAPE, LEFT_SHIFT), "ISO key binding missing")
    routes = {
        "world-shift-v": ("FML", key, True),
        "field-shift-v": ("GuiScreen", key, True),
        "field-v": ("GuiScreen", key, False),
        "field-esc": ("GuiScreen", ESCAPE, False),
    }
    for i, (row, (step, mode, _, cause)) in enumerate(zip(modes, SITE_MODES)):
        check(row.get("view") == ("iso" if mode == "iso" else "first-person")
              and row.get("panelOpen") is (mode == "field") and row.get("gameFocus") is (mode != "field")
              and row.get("orthographic") is (mode == "iso"), step + ": wrong mode, camera or focus")
        if mode == "iso":
            check(row.get("cameraOwner") == "gtmb:blueprint" and type(row.get("cameraEpoch")) is int,
                  step + ": missing real main ISO camera frame")
        raw = row.get("input")
        if cause is None:
            check(raw is None, step + ": unexpected injected input")
        else:
            check(isinstance(raw, dict) and raw.get("released") is True and type(raw.get("key")) is int,
                  step + ": missing input press/release")
            if cause in routes:
                route, expected_key, shift = routes[cause]
                check(raw.get("route") == route and raw["key"] == expected_key and raw.get("shift") is shift
                      and type(raw.get("ns")) is int and previous < raw["ns"] < stamps[i],
                      step + ": wrong key, modifier or native input route")
            else:
                request, press, release, drained, tick, drained_tick = (raw.get(k) for k in
                    ("requestedNs", "keyPressNs", "keyReleaseNs", "drainedNs", "requestedTick", "drainedTick"))
                check(raw.get("route") == "vanilla-tick"
                      and all(type(v) is int for v in (request, press, release, drained, tick, drained_tick))
                      and previous < request < press < release < drained < stamps[i] and 0 <= tick and tick + 1 == drained_tick
                      and raw.get("gameFocusBefore") is True and raw.get("originalTool") is True
                      and type(raw.get("selectedSlot")) is int and raw["selectedSlot"] == slot
                      and type(raw.get("worldInteractions")) is int and raw["worldInteractions"] == 0,
                      step + ": next-tick consumption, original tool, focus or no-leak evidence missing")
                if cause == "shift-right":
                    check(raw["key"] == LEFT_SHIFT and type(raw.get("button")) is int and raw["button"] == 1
                          and all(raw.get(k) is True for k in ("shiftAtPress", "pressCancelled", "mouseReleased")),
                          step + ": missing matching, canceled Shift+right press and release")
                elif cause == "iso-shift-v":
                    check(raw["key"] == key
                          and all(raw.get(k) is True for k in ("shift", "exclusiveCore", "fieldIntent")),
                          step + ": missing native Shift+V intent consumed by the exclusive main ISO camera")
                else:
                    check(raw["key"] == ESCAPE and raw.get("pauseCancelled") is True,
                          step + ": Esc did not reach the canceled vanilla pause menu")
            if i == 0 or cause == "shift-right":
                ray = raw.get("ray")
                check(isinstance(ray, dict)
                      and all(type(ray.get(k)) is int and ray[k] == a[k] for k in ("x", "y", "z", "controllerId"))
                      and type(ray.get("facing")) is int and ray["facing"] == a["extendedFacing"]
                      and type(ray.get("side")) is int and 0 <= ray["side"] < 6, step + ": no real ray on furnace A")
                if cause == "shift-right":
                    pressed_side = ray["side"]

        current, edit = row.get("site"), row.get("draft")
        if i < 2 or i == len(SITE_MODES) - 1:
            check(current is False and edit is None, step + ": expected no selected site (explicit site=false)")
        else:
            check(isinstance(current, dict) and all(type(current.get(k)) is int for k in
                  ("x", "y", "z", "side", "facing", "identity"))
                  and all(current[k] == a[k] for k in ("x", "y", "z")) and current["facing"] == a["extendedFacing"]
                  and current["side"] == pressed_side, step + ": wrong selected site")
            if i == 2:
                site = current
                check(edit is None, step + ": edit evidence precedes the native channel/hatch actions")
            else:
                check(current == site, step + ": original site replaced during mode switch")
                check(isinstance(edit, dict) and edit.get("dirty") is True
                      and all(type(edit.get(k)) is int for k in ("revision", "identity", "coilTier", "coilCells"))
                      and edit["revision"] > 0 and edit["coilTier"] == 3 and edit["coilCells"] == 16
                      and isinstance(edit.get("hatch"), dict) and all(type(v) is int for v in edit["hatch"].values())
                      and edit["hatch"] == trace["unpaidHatch"], step + ": changed or absent unpaid native draft")
                if i == 3:
                    draft = edit
                else:
                    check(edit == draft, step + ": original unpaid native draft replaced or rebuilt")
        previous = stamps[i]


def check_site_mode_frames(trace, times, index):
    previous = index["field-iso-return"]["frame"]
    result = {}
    for i, (row, (step, _, shot, _)) in enumerate(zip(trace["siteModes"], SITE_MODES)):
        if i == 3:
            previous = index["field-hatch"]["frame"]
        frame = index[shot]["frame"]
        raw = row.get("input")
        started = raw.get("ns", raw.get("requestedNs")) if raw is not None else row["ns"]
        check(previous < frame and times[previous] < started <= row["ns"] <= times[frame]
              and bisect.bisect_left(times, row["ns"]) == frame, step + ": mode change lacks a new frame after its input")
        previous = frame
        result[step] = index[shot]
    return result


def snapped_heading(yaw):
    return 90 * math.floor((yaw + 180) / 90) + 45


def same_heading(iso, view, player_yaw):
    return (abs(math.remainder(iso["yawDeg"] - snapped_heading(player_yaw), 360)) < .01
            and abs(math.remainder(iso["yawDeg"] + math.degrees(view["yawRad"]), 360)) < .01
            and abs(iso["pitchDeg"] - math.degrees(view["pitchRad"])) < .01)


def check_inset_orientations(trace, iso):
    rows = trace.get("insetOrientations")
    check(isinstance(rows, dict) and set(rows) == set(ORIENTATION_SHOTS),
          "missing passive and panel inset orientations")
    for name in ORIENTATION_SHOTS:
        row = rows[name]
        yaw, pitch = row.get("playerYawDeg"), row.get("playerPitchDeg")
        first = trace["firstPerson"]
        check(row.get("panelOpen") is (name == "field-open")
              and all(type(n) in (int, float) and math.isfinite(n) for n in (yaw, pitch))
              and abs(yaw - first["yaw"]) < .01 and abs(pitch - first["pitch"]) < .01,
              name + ": wrong first-person look or panel mode in captured frame")
        camera = inset_projection(row.get("view"), name)
        check(same_heading(iso, camera, yaw), name + ": signed player/inset/ISO heading or pitch mismatch")


def check_capture(trace):
    check(trace.get("v") in (4, 5), "capture predates the read-only two-view evidence contract")
    check(trace.get("sharedInsetReused") is True, "held blueprint did not reuse the shared inset across Field owners")
    first_person(trace["escaped"])
    check(all(abs(trace["escaped"][k] - trace["firstPerson"][k]) < .01 for k in ("yaw", "pitch")),
          "Esc changed the original first-person look")
    start, nudge, raise_, lower = (integers(trace[k], k) for k in
        ("largeAnchor", "nudgedAnchor", "raisedAnchor", "loweredAnchor"))
    check(all(len(p) == 3 for p in (start, nudge, raise_, lower)) and nudge == [start[0], start[1], start[2]-1]
          and raise_ == [nudge[0], nudge[1]+1, nudge[2]] and lower == nudge, "panel command anchor deltas differ")
    view = inset_projection(trace["initialView"], "reopened Field")
    inputs = trace["monitorInputs"]
    check(trace.get("folded") is True and [r["input"] for r in inputs] == ["left-drag", "right-drag", "click", "wheel", "unfold"]
          and all(r["anchor"] == start and r["view"] == view and r["planUnchanged"] is True for r in inputs),
          "monitor input changed the plan/anchor/projection, or a gesture is missing")
    iso = trace["mainIso"]
    check(iso["owner"] == "gtmb:blueprint" and iso["sameBlueprintInstance"] is True and iso["anchor"] == lower
          and trace["isoReturn"] is True
          and all(type(iso.get(k)) in (int, float) and math.isfinite(iso[k]) for k in ("yawDeg", "pitchDeg"))
          and same_heading(iso, view, trace["firstPerson"]["yaw"]),
          "main ISO plan or signed player/inset/ISO heading mismatch")
    if trace["v"] >= 5:
        check_inset_orientations(trace, iso)
    for label in ("passiveLayout", "unfoldedLayout", "siteLayout"):
        layout({"v": trace["v"], "layout": trace[label]})
    before, after = trace["beforeWorld"], trace["afterWorld"]
    slots = inventory_slots(before, "beforeWorld")
    inventory_slots(after, "afterWorld")
    a, b = before["A"], before["B"]
    check(before == after and a["controllerId"] == b["controllerId"] == 1000
          and a["extendedFacing"] != b["extendedFacing"] and (a["x"], a["y"], a["z"]) == (169, 16, 184)
          and (b["x"], b["y"], b["z"]) == (170, 16, 188) and len(a["solids"]) == len(b["solids"]) == 1,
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
          and trace.get("monitorKeptSiteSelection") is True and pick.get("viewport") == "gtmb:blueprint"
          and all(type(pick.get(k)) is int for k in ("expectedRank", "selectedRank", "panelRank", "xPixel", "yPixel"))
          and 0 <= pick["selectedRank"] == pick["expectedRank"] == pick["panelRank"]
          and pick.get("panelReturn", {}).get("exclusiveCore") is True and pick["panelReturn"].get("fieldIntent") is True,
          "wrong main ISO pick, shared panel selection or native hatch edit")
    if trace["v"] >= 5:
        distance = trace.get("firstPersonHatchDistance")
        check(trace.get("firstPersonHatch") == fixed["model"] and type(distance) in (int, float)
              and 0 < distance <= 4.5, "missing in-reach first-person hatch edit")
    check_site_modes(trace, a, before["selectedSlot"])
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
    check(type(trace["v"]) is int and trace["v"] in (1, 2, 3, 4, 5)
          and receipt["runId"] == host["runId"] == trace["runId"], "wrong trace/run")
    if trace["v"] >= 3:
        check(trace.get("retiredSharedInset") is True, "shared inset survived fixture restoration")
    check(trace["restoredLocalFixture"] is True and trace["restoredOriginalGameFocus"] is True
          and type(trace["syntheticDesktopFocus"]) is bool and trace["showcaseCells"] >= 4000,
          "private focus or large fixture evidence missing")
    first_person(trace["firstPerson"])
    first_person(trace["finalFirstPerson"])
    mode = trace["mode"]
    for name in (("largeCamera", "unfoldCamera", "siteCamera") if mode == "capture" else ("largeCamera",)):
        cam = trace[name]
        check(cam["sections"] > 0 and cam["failedSections"] == 0 and cam["frames"] > 0,
              "native scene not presented: " + name)
    common = dict(schemaVersion=trace["v"], runId=trace["runId"], mode=mode, layout=layout(trace), isoKey=trace["isoKeyName"],
                  syntheticDesktopFocus=trace["syntheticDesktopFocus"], largeCells=trace["showcaseCells"])
    if mode == "timing":
        if trace["v"] >= 4:
            layout({"v": trace["v"], "layout": trace["passiveLayout"]})
        check(trace["rgbaFrames"] == 0 and trace["marks"] == [] and not (root / "field-5d.rgba").exists()
              and not (root / "field-5d.json").exists(), "film readback contaminated timing")
        if trace["v"] >= 2:
            names = (*WINDOWS[:2], "expanded-loading", *WINDOWS[2:])
            windows = raw_windows([*trace["windows"][:2], trace["unfold"], *trace["windows"][2:]], names)
            check(trace["unfoldEnd"] == trace["expanded-idleStart"]
                  and trace["expanded-idleStart"]["settled"] is True and trace["quietNs"] >= 350_000_000,
                  "unfold did not settle within the bounded warm-up")
            if trace["v"] < 5:
                windows["expanded-idle"]["sceneOrTerrainRedraws" if trace["v"] == 4 else "terrainRedraws"] = stationary(trace)
        else:
            windows = raw_windows(trace["windows"])
        if trace["v"] >= 4:
            if trace["v"] == 5:
                for slot in (2, 3):
                    windows[WINDOWS[slot]]["stationaryRedraws"] = stationary_v5(trace, slot)
            else:
                windows["expanded-drag"]["sceneOrTerrainRedraws"] = stationary(trace, 3)
            for k in WINDOWS[:2]:
                check(trace[k + "Start"]["redrawSerial"] == trace[k + "End"]["redrawSerial"],
                      k + ": folded monitor repainted")
        for k in WINDOWS:
            draws = windows[k]["redraws"]
            if (trace["v"] >= 4 and k in WINDOWS[2:]) or (k == "expanded-idle" and windows[k].get("terrainRedraws", 0)):
                continue  # All submissions, including the first sample, were checked individually above.
            check(draws > 0 if k == "expanded-drag" else draws == 0,
                  f"{k}: unexpected redraw count {draws} ({trace.get(k+'Start')} -> {trace.get(k+'End')})")
        return {**common, "windows": windows, "redrawExpectationsMet": True,
                "perFrameInvalidationsVerified": trace["v"] == 5}
    check(mode == "capture" and trace["windows"] == [], "capture cannot certify performance")
    slots = check_capture(trace)
    meta = read(root / "field-5d.json")
    check(meta["runId"] == trace["runId"] and meta["framesNs"] and type(trace["rgbaFrames"]) is int
          and len(meta["framesNs"]) == trace["rgbaFrames"], "capture/run mismatch")
    raw = root / "field-5d.rgba"
    index = film_index(meta, raw.stat().st_size, trace["marks"])
    actions = check_film_actions(trace, meta, index)
    actions["siteModes"] = check_site_mode_frames(trace, meta["framesNs"], index)
    picture_sanity(raw, meta, index, trace)
    return {**common, "inventorySlots": slots, "captureActions": actions, "reviewRequired": True,
            "insetOrientationsVerified": trace["v"] == 5, "keyframes": index}


if __name__ == "__main__":
    cli = argparse.ArgumentParser(description=__doc__)
    cli.add_argument("client", type=Path, help="the client folder for ONE host run")
    args = cli.parse_args()
    try:
        print(json.dumps(verify(args.client), ensure_ascii=False, indent=2))
    except (KeyError, TypeError, OSError, ValueError) as error:
        cli.exit(1, f"{error}\n")
