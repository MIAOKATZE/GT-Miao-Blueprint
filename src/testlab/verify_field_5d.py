"""Check one real 5D client receipt and raw recording; never starts Minecraft."""
from __future__ import annotations

import argparse
import bisect
import json
import math
import sys
from pathlib import Path


WINDOWS = ("collapsed-idle", "collapsed-drag", "expanded-idle", "expanded-drag")
# v5 adds aligned per-frame timing witnesses and exact passive/panel keyframe orientations.
INSET_COLUMNS = ("insetSerial", "sourceSerial", "frames", "view", "scene", "terrain", "meshRevision",
                 "compiledCells", "sections", "failedSections", "newSections", "blocks", "lighting", "tiles",
                 "yawRad", "pitchRad", "span", "centerX", "centerY", "centerZ", "ceiling")
# Preserve v5 positional decoding verbatim. 6I adds target, path and presentation witnesses.
COLUMNS_V6 = (*INSET_COLUMNS, "sharedDraws", "sharedSections", "targetSerial", "bufferWidth", "bufferHeight",
              "openReady", "settled", "presentations")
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
SHOTS_V6 = tuple(x for k in SHOTS for x in (("field-unfold-first", k, "field-size-smaller", "field-size-restored")
                 if k == "field-unfolded" else ("field-center-ready", "field-center-pick", k)
                 if k == "field-restored" else (k,)))
SHOTS_V7 = tuple(y for k in SHOTS_V6 for y in {
    "field-left-held": ("field-pan-held",), "field-left-release": ("field-pan-release",),
    "field-right-release": (k, "field-zoomed", "field-xray-on", "field-xray-off"),
    "field-size-smaller": ("field-enlarged", "field-large-folded", "field-large-restored"),
    "field-size-restored": ("field-compact", "field-independent",
                            *("field-move-" + d for d in ("forward", "back", "left", "right", "jump", "sneak"))),
    "field-restored": ("field-b-aim", "field-b-pick", "field-b-cell-hover", "field-b-cell-pick", k),
}.get(k, (k,)))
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


def inset_sample(row, label, version=5):
    columns = COLUMNS_V6 if version >= 6 else INSET_COLUMNS
    if version >= 6 and isinstance(row, dict) and "missing" in row:
        raise ValueError(label + ": inset unavailable (" + str(row["missing"]) + ")")
    check(isinstance(row, list) and len(row) == len(columns), label + ": missing aligned inset sample")
    sample = dict(zip(columns, row))
    if version >= 6:
        check(all(type(sample[k]) is int for k in columns[21:26])
              and 0 <= sample["sharedDraws"] <= sample["frames"]
              and 0 <= sample["sharedSections"] <= sample["sections"]
              and min(sample["targetSerial"], sample["bufferWidth"], sample["bufferHeight"]) > 0
              and type(sample["openReady"]) is bool and type(sample["settled"]) is bool
              and type(sample["presentations"]) is int and sample["presentations"] >= 0,
              label + ": invalid native/fallback or retained-target counters")
    check(all(type(sample[k]) is int and sample[k] >= (-1 if k == "compiledCells" else 0)
              for k in INSET_COLUMNS[:14]) and min(sample["insetSerial"], sample["sourceSerial"], sample["frames"]) > 0
          and sample["failedSections"] == 0, label + ": invalid inset counters or broken terrain")
    return inset_projection(sample, label)


INSET_TARGET = ("insetSerial", "targetSerial", "bufferWidth", "bufferHeight")


def snapshot_v6(trace, key):
    row = trace[key]
    check(row.get("attached") is True, key + ": detached WorldInset")
    sample = inset_sample(row["inset"], key, 6)
    check(row.get("settled") is sample["settled"] and type(row.get("redrawSerial")) is int
          and row["redrawSerial"] >= 0, key + ": inconsistent live snapshot")
    return sample, row["redrawSerial"]


def tick_edge_v6(render, tick):
    # A world notification may queue fresh work after Render END. It can unset settled without rendering,
    # but it cannot change renderer counters/identity, or settle new work without a following render.
    return (render["settled"] or not tick["settled"]) and all(
        tick[k] == render[k] for k in COLUMNS_V6 if k != "settled")


def redraw_step(previous, now, drawn, serial, anchor, label, version, pending, result, rotating=False):
    check(now["insetSerial"] == anchor["insetSerial"], label + ": framebuffer target replaced")
    angles = ("yawRad", "pitchRad")
    moved = any(now[k] != previous[k] for k in angles)
    check(all(now[k] == anchor[k] for k in CAMERA_PARAMS if not rotating or k not in angles),
          label + ": submitted camera moved outside the measured gesture")
    deltas = {k: now[k] - previous[k] for k in ("frames", "view", "scene", "terrain", "sourceSerial")}
    submit = deltas["frames"]
    check(all(d in (0, 1) for d in deltas.values()) and type(serial) is int and serial - drawn == submit
          and now["meshRevision"] >= previous["meshRevision"], label + ": skipped/reversed inset counters")
    if version >= 6:
        check(all(now[k] == anchor[k] for k in INSET_TARGET)
              and 0 <= now["sharedDraws"] - previous["sharedDraws"] <= submit,
              label + ": target size/identity changed or native draws not accounted for")
        check(now["openReady"] and now["presentations"] - previous["presentations"] == 1,
              label + ": missing/duplicate actual WorldInset presentation")
    mesh = any(now[k] != previous[k] for k in ("meshRevision", "compiledCells", "sourceSerial"))
    # Core viewChanges counts refresh as well as movement. A stationary refresh must have independent evidence.
    check(deltas["view"] == int(mesh or moved) and (not (mesh or moved) or submit),
          label + ": Core refresh not backed by a submitted GTMB mesh revision, compilation or source change")
    details = [now[k] - previous[k] for k in TERRAIN_DETAILS]
    check(all(d >= 0 for d in details) and (not any(details) or deltas["terrain"])
          and (not deltas["terrain"] or any(details) or now["sections"] < previous["sections"]
               or (version >= 6 and now["sharedSections"] < previous["sharedSections"])),
          label + ": no real changed (or unloaded) terrain behind terrain revision")
    if rotating and moved:
        pending.add("camera")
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
        pending.clear()  # Changes are spent at the next submission, also when that is in the following window.
    if version >= 6:
        check(not pending or not now["settled"], label + ": still-pending invalidations cannot certify stable")


def stationary_v5(trace, slot, pending=None):
    """Credit a render once per distinct real invalidation, never for a Core viewChanges increment alone."""
    row = trace["windows"][slot]
    key = row["name"]
    start, end = trace[key + "Start"], trace[key + "End"]
    samples = row.get("insetFrames")
    redraws = row["redrawSerial"]
    version = trace.get("v", 5)
    check(trace.get("insetColumns") == list(COLUMNS_V6 if version >= 6 else INSET_COLUMNS)
          and start.get("attached") is True and end.get("attached") is True
          and (version >= 6 or start.get("settled") is True) and isinstance(samples, list)
          and len(samples) == len(redraws) == len(row["renderNs"]) > 0,
          key + ": missing complete per-frame live inset evidence or unsettled start")
    if version >= 6:
        before, initial = snapshot_v6(trace, key + "Start")
        after, final = snapshot_v6(trace, key + "End")
    else:
        before, initial = inset_sample(start["inset"], key + " start"), start["redrawSerial"]
        after, final = inset_sample(end["inset"], key + " end"), end.get("redrawSerial")
    previous, drawn = before, initial
    check(type(drawn) is int and drawn >= 0, key + ": invalid initial redraw serial")
    if pending is None:
        pending = set()
    result = dict(total=0, mesh=0, scene=0, terrain=0)
    rotating = version >= 7 and key == "expanded-drag"
    if rotating:
        result["camera"] = 0
    for i, (raw, serial) in enumerate(zip(samples, redraws)):
        label = f"{key} frame {i}"
        now = inset_sample(raw, label, version)
        redraw_step(previous, now, drawn, serial, before, label, version, pending, result, rotating)
        previous, drawn = now, serial
    check(drawn == final and (tick_edge_v6(previous, after) if version >= 6 else previous == after)
          and previous["frames"] - before["frames"] == result["total"],
          key + ": last measured frame disagrees with the live end snapshot")
    if rotating:
        check(result["camera"] > 0, key + ": no observed rotation during delivered right drag")
    return result


def unfold_v6(trace):
    """Join the pre-fold target, both folded windows and every post-click Render END; do not infer a draw from silence."""
    check(trace.get("insetColumns") == list(COLUMNS_V6), "timing lacks the actual Core presentations() counter")
    def snapshot(key):
        return snapshot_v6(trace, key)

    def adjacent(end, start):
        previous, last = snapshot(end)
        following, current = snapshot(start)
        check(last == current and tick_edge_v6(previous, following), end + " -> " + start + ": trace splice")

    adjacent("unfoldEnd", "expanded-idleStart")
    adjacent("expanded-idleEnd", "expanded-dragStart")
    paused = ("frames", "view", "scene", "terrain", "sharedDraws", "sourceSerial", "meshRevision", "compiledCells",
              "presentations", "sections", "sharedSections", *TERRAIN_DETAILS)
    base, before_serial = snapshot("beforeFold")
    check(base["openReady"] and base["bufferWidth"] == trace["layout"]["bufferWidth"]
          and base["bufferHeight"] == trace["layout"]["bufferHeight"], "pre-fold physical target does not match layout")
    def same_target(sample, where):
        check(all(sample[k] == base[k] for k in INSET_TARGET), where + ": retained camera/framebuffer or size changed")

    def folded(sample, serial, where):
        same_target(sample, where)
        check(not sample["openReady"] and serial == before_serial
              and all(sample[k] == base[k] for k in (*paused, *CAMERA_PARAMS)),
              where + ": sampling/creation/painting occurred while folded")

    for row in trace["windows"][:2]:
        k = row["name"]
        folded(*snapshot(k+"Start"), k+" start")
        check(isinstance(row.get("insetFrames"), list)
              and len(row["insetFrames"]) == len(row["renderNs"]) == len(row["redrawSerial"]), k + ": missing folded samples")
        for i, (raw, serial) in enumerate(zip(row["insetFrames"], row["redrawSerial"])):
            folded(inset_sample(raw, k, 6), serial, f"{k} frame {i}")
        folded(*snapshot(k+"End"), k+" end")
    initial, last = snapshot("unfoldStart")
    folded(initial, last, "unfold click")
    row = trace["unfold"]
    times, frames, serials = row["renderNs"], row["insetFrames"], row["redrawSerial"]
    click = trace.get("unfoldClickNs")
    check(type(click) is int and len(times) == len(frames) == len(serials) > 0
          and trace["windows"][1]["renderNs"][-1] < click < times[0], "unfold edge is missing, backdated, or not aligned")
    missing_reasons = {"detached", "not-ready", "no-source", "framebuffer-mismatch"}
    observations = []
    visible_at = stable_at = None
    presentations = initial["presentations"]
    for i, raw in enumerate(frames):
        if (isinstance(raw, dict) and set(raw) <= {"missing", "presentations"}
                and raw.get("missing") in missing_reasons):
            sample, clock = None, raw.get("presentations")
            check(clock is None or (type(clock) is int and clock >= 0), f"unfold frame {i}: invalid missing-row clock")
        else:
            sample = inset_sample(raw, f"unfold frame {i}", 6)
            clock = sample["presentations"]
        if sample and sample["openReady"] and presentations is not None and clock > presentations:
            if visible_at is None:
                visible_at = i
            if sample["settled"] and stable_at is None:
                stable_at = i
        observations.append(sample)
        presentations = clock
    elapsed = lambda i: None if i is None else (times[i]-click)/1e6
    check(visible_at == 0, f"same-size cached image absent on first render: firstVisibleMs={elapsed(visible_at)}, "
          f"firstStableMs={elapsed(stable_at)}, first={frames[0]}, rawFrames={len(times)}")
    previous = initial
    pending, redraws = set(), dict(total=0, mesh=0, scene=0, terrain=0)
    for i, (sample, serial) in enumerate(zip(observations, serials)):
        where = f"unfold frame {i} (+{(times[i]-click)/1e6:.3f} ms)"
        check(sample is not None, where + ": missing presentation " + str(frames[i]))
        redraw_step(previous, sample, last, serial, base, where, 6, pending, redraws)
        previous, last = sample, serial
    end, end_serial = snapshot("unfoldEnd")
    check(last == end_serial and tick_edge_v6(previous, end), "unfold trace splice or dropped endpoint")
    for k in WINDOWS[2:]:
        for edge in ("Start", "End"):
            same_target(snapshot(k+edge)[0], k+edge)
    check(stable_at is not None and times[stable_at]-click <= 12_000_000_000,
          f"firstVisibleMs={elapsed(visible_at)}, firstStableMs={elapsed(stable_at)}; "
          f"no stable visible frame within 12 s; retained {len(times)} post-click frames")
    def checkpoint(i):
        s = observations[i]
        return dict(renderIndex=i, elapsedMs=(times[i]-click)/1e6,
                    **{k: s[k]-initial[k] for k in ("frames", "view", "newSections", "sharedDraws", "presentations")},
                    sharedSections=s["sharedSections"])
    return dict(clickNs=click, firstVisible=checkpoint(visible_at), firstStable=checkpoint(stable_at),
                last=checkpoint(len(frames)-1), stationaryRedraws=redraws, pendingInvalidations=sorted(pending))


def large_layout(box):
    keys = ("left", "top", "right", "bottom", "screenWidth", "screenHeight", "gridCenterY", "bufferWidth",
            "bufferHeight", "scaleFactor", "columnWidth", "dockWidth")
    check(all(type(box.get(k)) is int for k in keys), "large layout lacks measured geometry")
    w, h = box["right"] - box["left"] - 12, box["bottom"] - box["top"] - 28
    check(w >= 96 and h > 0 and box["columnWidth"] >= 100 and box["dockWidth"] > 0 and box["scaleFactor"] > 0
          and box["left"] >= box["columnWidth"] + 8 and box["top"] > 8
          and box["right"] <= box["screenWidth"] - box["dockWidth"] and box["bottom"] <= box["screenHeight"]
          and box["gridCenterY"] == box["top"] + 22 + h//2, "large inset overlaps a column or is clipped")
    scale = min(box["scaleFactor"], 1024/max(w, h))
    check((box["bufferWidth"], box["bufferHeight"]) == (math.floor(w*scale+.5), math.floor(h*scale+.5))
          and box.get("targetSizeMatches") is True, "large inset physical target mismatch")
    return box


def check_v7_camera(trace):
    rows = trace["monitorInputs"]
    check([r["input"] for r in rows] == ["pan","turn","wheel","sliceOn","sliceOff","unfold"], "missing staged camera gesture")
    start = inset_projection(trace["initialView"], "original")
    pan, turn, wheel, cut, off, unfolded = [inset_projection(r["view"], r["input"]) for r in rows]
    close = lambda a, b, key: math.isclose(a[key], b[key], abs_tol=1e-6)
    check(math.dist([start[k] for k in ("centerX","centerY","centerZ")], [pan[k] for k in ("centerX","centerY","centerZ")]) > .001
          and all(close(pan, start, k) for k in ("yawRad","pitchRad","span")), "middle-drag did not pan without turning")
    check(abs(math.remainder(turn["yawRad"] - pan["yawRad"], 2*math.pi)) > .01
          and abs(turn["pitchRad"] - pan["pitchRad"]) > .001 and close(turn, pan, "span"),
          "right-drag did not change the submitted yaw/pitch")
    check(all(close(wheel, turn, k) for k in ("yawRad","pitchRad")) and math.isclose(turn["span"]/wheel["span"], 1.18, rel_tol=1e-5),
          "wheel did not zoom the inset by one real step")
    check(float(wheel["ceiling"]) == math.inf and math.isfinite(float(cut["ceiling"])) and float(off["ceiling"]) == math.inf
          and all(close(v,wheel,k) for v in (cut,off,unfolded) for k in ("yawRad","pitchRad","span")),
          "X-ray did not cut/restore the actual frustum, or fold changed the camera")
    # No pan between X-off and reopen. The damped center may finish moving, but never reframe by more
    # than one submitted framebuffer texel (the native center also snaps within .001 world units).
    center = lambda v: tuple(v[k] for k in ("centerX","centerY","centerZ"))
    tolerance = max(.001, 2*off["span"]/trace["layout"]["bufferWidth"])
    check(math.dist(center(off), center(unfolded)) <= tolerance
          and float(unfolded["ceiling"]) == float(off["ceiling"])
          and all(close(off,unfolded,k) for k in ("yawRad","pitchRad","span")),
          "unfold changed pre-fold framing, rotation, zoom or clipping")
    old, new = trace["firstPerson"]["yaw"], trace["turnedPlayer"]["yaw"]
    before, during = (inset_projection(trace[k], k) for k in ("beforePlayerTurn","whilePlayerTurned"))
    check(trace["turnedPlayer"]["guiClosed"] is False and trace["turnedPlayer"]["playerCamera"] is True
          and 0 < trace["beforePlayerPresents"] < trace["turnedPlayerPresents"]
          and snapped_heading(old) != snapped_heading(new) and abs(math.remainder(new-old,360)) > .01
          and all(close(before,during,k) and close(turn,before,k) for k in ("yawRad","pitchRad"))
          and trace["turnedPlayer"]["orthographicActive"] is False, "inset followed the player instead of keeping its own rotation")


def check_v7_movements(moves, times, index):
    previous_frame, last_tick = index["field-independent"]["frame"], -1
    witnesses = {}
    for row in moves:
        name = row["name"]
        tick, first, held, end, press, release = [row[k] for k in ("startTick","downTick","heldTick","upTick","pressNs","releaseNs")]
        mark = "field-move-" + name
        frame = index[mark]["frame"]
        # The host records a pending mark before it advances the probe. Each action starts after the
        # preceding marked frame and releases before its own completion mark, not merely before the end of the film.
        check(all(type(n) is int for n in (tick,first,held,end,press,release))
              and last_tick <= tick < first <= held-3 < held < end
              and times[previous_frame] < press < release <= index[mark]["markNs"] <= times[frame],
              name + ": press/release outside its own marker interval")
        down, up = bisect.bisect_left(times, press), bisect.bisect_left(times, release)
        hold = (down + up) // 2
        check(previous_frame < down < hold < up <= frame and times[hold] < release,
              name + ": no distinct retained press, held and released frames")
        witnesses[name] = dict(pressFrame=down, heldFrame=hold, releaseFrame=up, markerFrame=frame, heldTicks=held-first)
        f, s = row["forward"], row["strafe"]
        check(row["jump"] is (name == "jump") and row["sneak"] is (name == "sneak")
              and row["releasedJump"] is False and row["releasedSneak"] is False
              and row["releasedForward"] == row["releasedStrafe"] == 0
              and (name not in ("jump","sneak") or (f == s == 0)),
              name + ": wrong binding state or movement stuck after release")
        if name == "jump":
            check(row["heldY"] > row["startY"] + .05, "jump input did not actually lift the player")
        if name in ("forward","back","left","right"):
            check(math.hypot(row["heldX"]-row["startX"], row["heldZ"]-row["startZ"]) > .01,
                  name + ": held movement did not actually move the player")
        previous_frame, last_tick = frame, end
    return witnesses


def check_v7_second(trace, times, index):
    b, raw = trace["beforeWorld"]["B"], trace["secondPick"]
    target, action = raw["site"], raw["input"]
    ray = action["ray"]
    check(raw["view"] == "first-person" and raw["panelOpen"] is True and raw["orthographic"] is False
          and all(target[k] == ray[k] == b[k] for k in ("x","y","z"))
          and target["facing"] == ray["facing"] == b["extendedFacing"] and ray["controllerId"] == b["controllerId"]
          and 0 <= target["side"] == ray["side"] < 6 and action["route"] == "vanilla-tick"
          and action["key"] == LEFT_SHIFT and action["button"] == 1 and action["drainedTick"] == action["requestedTick"] + 1
          and all(action[k] is True for k in ("shiftAtPress","pressCancelled","mouseReleased","released","originalTool"))
          and action["worldInteractions"] == 0 and action["selectedSlot"] == trace["beforeWorld"]["selectedSlot"]
          and times[index["field-b-aim"]["frame"]] < action["requestedNs"] < action["keyPressNs"] < action["keyReleaseNs"]
          < action["drainedNs"] <= times[index["field-b-pick"]["frame"]], "native second controller selection missing")
    box, p = large_layout(trace["bLargeLayout"]), trace["bCellPick"]
    check(box["left"]+6 <= p["px"] < box["right"]-6 and box["top"]+22 <= p["py"] < box["bottom"]-6
          and p["y"] == b["y"]+3 and abs(p["x"]-b["x"]) <= 2 and abs(p["z"]-b["z"]) <= 3
          and p["priorRank"] != p["selectedRank"] == p["expectedRank"] >= 0 and p["worldInteractions"] == 0
          and times[index["field-b-cell-hover"]["frame"]] < p["releaseNs"] <= times[index["field-b-cell-pick"]["frame"]],
          "enlarged image did not select the independently projected cell")
    esc = trace["bEscaped"]
    check(esc["key"] == ESCAPE and esc["route"] == "vanilla-tick" and esc["pauseCancelled"] is True and esc["released"] is True
          and esc["worldInteractions"] == 0 and esc["originalTool"] is True
          and times[index["field-b-cell-pick"]["frame"]] < esc["requestedNs"] < esc["drainedNs"]
          <= times[index["field-restored"]["frame"]], "second controller did not exit through its ordinary escape")


def capture_v6(trace, meta, index):
    modern = trace.get("v") == 7
    width = lambda b: b["right"] - b["left"] - 12
    compact = lambda box: layout({"v": trace["v"], "layout": box})
    initial = compact(trace["layout"])
    reopened = trace["restoredLayout" if modern else "restoredSizeLayout"]
    check(width(initial) <= 256 and initial == compact(trace["unfoldedLayout"])
          == compact(reopened), "same-size return framebuffer mismatch")
    if modern:
        large = large_layout(trace["enlargedLayout"])
        check(large == large_layout(trace["reopenedLarge"]) and large != trace["layout"]
              and trace["largeFoldedBounds"]["left"] == 8 and trace["largeFoldedBounds"]["top"] == 8
              and trace["largeFoldedBounds"]["titleHit"] is True and trace["largeFoldedBounds"]["imageHit"] is False,
              "expanded/folded/reopened image is missing or changed")
        sizes = [width(initial), width(large), width(reopened)]
    else:
        small = layout({"v": 6, "layout": trace["smallerLayout"]})
        check(80 <= width(small) < width(initial) and small["bufferHeight"] < initial["bufferHeight"]
              and small["scaleFactor"] == initial["scaleFactor"], "title resize or same-size unfold framebuffer mismatch")
        sizes = [width(initial), width(small), width(reopened)]
    b = compact(trace["siteLayout"])
    if modern:
        check(b["reservedBelow"] >= 195, "short field inset does not reserve the choice panel")
    check(all(type(r.get("x")) is int and type(r.get("y")) is int
              and b["left"]+6 <= r["x"] < b["right"]-6 and b["top"]+22 <= r["y"] < b["bottom"]-6
              for r in trace["maskActions"]), "negative world input was not exercised inside the inset")
    moves = trace.get("movement")
    names = ["forward", "back", "left", "right"] + (["jump", "sneak"] if modern else [])
    check(isinstance(moves, list) and [r["name"] for r in moves] == names
          and len({r["key"] for r in moves}) == len(names), "missing/distinct physical movement bindings")
    last = -1
    for r, (forward, strafe) in zip(moves, ((1, 0), (-1, 0), (0, 1), (0, -1))):
        f, s = r["forward"], r["strafe"]
        check(all(type(r[k]) is int for k in ("key", "x", "y", "startTick", "downTick", "upTick"))
              and r["key"] > 0 and last <= r["startTick"] < r["downTick"] < r["upTick"]
              and initial["left"]+6 <= r["x"] < initial["right"]-6 and initial["top"]+22 <= r["y"] < initial["bottom"]-6
              and all(type(n) in (int, float) and math.isfinite(n) for n in (f, s, r["releasedForward"], r["releasedStrafe"]))
              and (f*forward > 0 if forward else f == 0) and (s*strafe > 0 if strafe else s == 0)
              and r["releasedForward"] == r["releasedStrafe"] == 0,
              r["name"] + ": no real native player movement and release in the inset")
        last = r["upTick"]
    if modern:
        ts = meta["framesNs"]
        for key, before, after in (("sliceOnKey","field-zoomed","field-xray-on"),("sliceOffKey","field-xray-on","field-xray-off")):
            event = trace[key]
            check(event["key"] == 45 and event["route"] == "GuiScreen" and event["released"] is True and event["shift"] is False
                  and ts[index[before]["frame"]] < event["ns"] <= ts[index[after]["frame"]], "X-ray key not bound to its captured frame")
        held_moves = check_v7_movements(moves, meta["framesNs"], index)
        check_v7_second(trace, meta["framesNs"], index)
    i = index["field-unfold-first"]["frame"]
    ts, click = meta["framesNs"], trace.get("filmUnfoldClickNs")
    check(type(click) is int and i > 0 and ts[i-1] < click <= ts[i],
          "unfold film skipped the first captured frame following the click")
    p = trace["centerPick"]
    site = trace["beforeWorld"]["A"]
    check(all(type(p.get(k)) is int for k in ("mouseX", "mouseY", "screenWidth", "screenHeight", "x", "y", "z",
          "priorRank", "expectedRank", "selectedRank", "selectedSlot", "worldInteractions", "pressNs", "drainedNs"))
          and (p["screenWidth"], p["screenHeight"]) == (b["screenWidth"], b["screenHeight"])
          and (p["mouseX"], p["mouseY"]) == (p["screenWidth"]//2, p["screenHeight"]//2)
          and p["mouseX"] >= b["right"] and p["x"] == site["x"] and site["y"] < p["y"] <= site["y"]+3
          and abs(p["z"]-site["z"]) <= 1 and p["priorRank"] != p["expectedRank"] == p["selectedRank"] >= 0
          and p["selectedSlot"] == trace["beforeWorld"]["selectedSlot"] and p["worldInteractions"] == 0
          and type(p["distance"]) in (int, float) and 0 < p["distance"] <= 4.5
          and ts[index["field-center-ready"]["frame"]] < p["pressNs"] <= p["drainedNs"] <= ts[index["field-center-pick"]["frame"]],
          "clear viewport click did not select the independently aimed EBF cell")
    report = dict(centerPickFrame=index["field-center-pick"]["frame"], unfoldFirstFrame=i, captureClickToFrameMs=(ts[i]-click)/1e6,
                  movementKeys=[r["key"] for r in moves], sizeWidths=sizes)
    if modern:
        scale = trace["defaultScale"]
        report.update(defaultFitFraction=scale["bufferWidth"] / (2*scale["span"]*scale["fit"]),
                      playerYaw=[trace[k]["yaw"] for k in ("firstPerson","turnedPlayer")],
                      insetYaw=[trace[k]["yawRad"] for k in ("beforePlayerTurn","whilePlayerTurned")],
                      secondCell={k:trace["bCellPick"][k] for k in ("x","y","z","px","py","selectedRank")})
        report["heldMoves"] = held_moves
    return report


def raw_windows(rows, names=WINDOWS, *, starts=None):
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
        start = r[0] if starts is None else starts[name]
        check(type(start) is int and 0 <= start <= r[0], name + ": invalid pre-frame redraw baseline")
        result[name] = dict(intervals=len(durations), spanMs=(t[-1] - t[0]) / 1e6,
                            p50Ms=pct(.5), p95Ms=pct(.95), p99Ms=pct(.99), maxMs=durations[-1]/1e6,
                            redraws=r[-1]-start, dragEvents=motions)
        if starts is not None:
            result[name]["firstFrameRedraws"] = r[0]-start
    return result


def timing_start_key(name):
    return ("unfold" if name == "expanded-loading" else name) + "Start"


def film_index(meta, file_size, marks, shots=SHOTS):
    w, h = meta["width"], meta["height"]
    t = integers(meta["framesNs"], "film", increasing=True)
    check(type(w) is int and type(h) is int and w > 0 and h > 0 and len(t) >= len(shots)
          and w <= 1280 and h <= 720 and len(t) <= 900 and file_size <= RAW_LIMIT
          and meta["rawByteLimit"] == RAW_LIMIT and file_size == len(t) * w * h * 4
          and "failedFrame" not in meta, "invalid RGBA pair, frame/byte ceiling or failed frame")
    check([m["name"] for m in marks] == list(shots), "missing/reordered visual marks")
    stamps = integers([m["ns"] for m in marks], "visual marks", increasing=True)
    result = {}
    last = -1
    for label, when in zip(shots, stamps):
        idx = bisect.bisect_left(t, when)  # first real frame AFTER the scene witnesses the action
        check(t[0] <= when <= t[-1] and last < idx < len(t), label + ": missing a distinct post-action frame")
        check(type(meta[label]) is int and meta[label] == idx, label + ": claimed keyframe is not first rendered evidence")
        result[label] = dict(frame=idx, seconds=round((t[idx]-t[0])/1e9, 6))
        if label.startswith("field-move-"):  # v7: distinguish completion on tick from its first observable frame.
            result[label]["markNs"] = when
        last = idx
    return result


def picture_sanity(raw, meta, index, trace):
    """Reject blank or reused still evidence. Pixel positions are not proof of HUD/content correctness."""
    w, h = meta["width"], meta["height"]
    offsets = [4*((y*h//19)*w + x*w//23) for y in range(1, 19) for x in range(1, 23)]
    stride = w*h*4
    signatures, interiors = {}, {}
    retention = None
    retained = ("field-xray-off", "field-folded", "field-unfold-first", "field-unfolded")
    boxes = {"field-first-person": trace["passiveLayout"], "field-open": trace["layout"],
             "field-unfolded": trace["unfoldedLayout"], "field-site": trace["siteLayout"]}
    if trace["v"] == 7:
        boxes.update({"field-xray-off": trace["layout"], "field-enlarged": trace["enlargedLayout"], "field-large-restored": trace["reopenedLarge"],
                      "field-compact": trace["restoredLayout"], "field-b-cell-hover": trace["bLargeLayout"],
                      "field-unfold-first": trace["unfoldedLayout"], "field-folded": trace["unfoldedLayout"]})
    elif trace["v"] == 6:
        boxes.update({"field-right-release": trace["layout"], "field-unfold-first": trace["unfoldedLayout"],
                      "field-folded": trace["unfoldedLayout"],
                      "field-size-smaller": trace["smallerLayout"], "field-size-restored": trace["restoredSizeLayout"]})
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
                        # At full resolution average a 3x3 patch at the same normalized position in all
                        # four retained-scene images. Low-resolution fixtures use one pixel; never sample the rim.
                        if trace["v"] == 7 and name in retained and iw*w >= 32*b["screenWidth"] and ih*h >= 20*b["screenHeight"]:
                            around = [j+4*(dx+dy*w) for dy in (-1,0,1) for dx in (-1,0,1)]
                            sample.append(bytes(sum(pixels[k+c] for k in around)//9 for c in range(3)))
                        else:
                            sample.append(pixels[j:j+3])
                if name != "field-folded":
                    check(len(set(sample)) >= 4, name + ": blank inset interior")
                interiors[name] = tuple(sample)
    check(len(set(signatures.values())) >= 4 and signatures["field-open"] != signatures["field-first-person"]
          and signatures["field-open"] != signatures["field-esc"], "no real Field/world transitions in the recorded frames")
    if trace["v"] == 7:
        # The last open image with X-ray off is the independent reference. First and settled frames
        # agreeing with each other is insufficient. Allow local entities or modest lighting variation.
        before, folded = (interiors[k] for k in retained[:2])
        retention = dict(referenceFrame=index[retained[0]]["frame"], samples=len(before), meanLimit=24, p75Limit=32)
        for k in retained[2:]:
            sample = interiors[k]
            def errors(reference):
                return [sum(abs(x-y) for x,y in zip(p,q))/3 for p,q in zip(sample,reference)]
            delta = sorted(errors(before))
            avg, p75 = sum(delta)/len(delta), delta[3*len(delta)//4]
            hidden = sum(errors(folded))/len(folded)
            check(avg <= retention["meanLimit"] and p75 <= retention["p75Limit"] and avg < hidden,
                  f"{k}: not the pre-fold inset (mean RGB8 {avg:.1f}, p75 {p75:.1f}, folded {hidden:.1f})")
            retention[k] = dict(frame=index[k]["frame"], mean=round(avg,2), p75=round(p75,2), foldedMean=round(hidden,2))
    elif trace["v"] == 6:
        # A nonblank primary world is not an inset. Compare image-interior samples to the same view immediately
        # before the fold and after settling. Do not require equal pixels in a world with moving entities.
        first, folded = interiors["field-unfold-first"], interiors["field-folded"]
        def distance(a, b):
            return sum(abs(x-y) for p, q in zip(a, b) for x, y in zip(p, q))
        check(any(distance(first, interiors[k]) < distance(folded, interiors[k])
                  for k in ("field-right-release", "field-unfolded")),
              "first unfolded image lacks the retained scene")
    check(interiors["field-open"] != interiors["field-site"], "monitor image unchanged between distinct real scenes")
    return retention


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
        expected_h = width * 9 // 16
        if trace["v"] == 7:
            reserve = box.get("reservedBelow")
            check(reserve in (104, 195, 234), "missing short-screen height budget")
            expected_h = min(expected_h, h - reserve)
        check(all(type(x) is int for x in (factor, bw, bh)) and factor > 0 and 0 <= left <= 8 and top == 8
              and width >= 80 and height == expected_h and grid_y == top + 22 + height // 2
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
              **({"pan": check_gesture(trace["panGesture"], 2, "field-pan-held", "field-pan-release", times, index)}
                  if trace["v"] == 7 else {"left": check_gesture(trace["leftGesture"], 0, "field-left-held", "field-left-release", times, index)}),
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
    check(trace.get("v") in (4, 5, 6, 7), "capture predates the two-view evidence contract")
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
    check(trace.get("folded") is True and all(r["anchor"] == start and r["planUnchanged"] is True for r in inputs),
          "inset input changed the plan or world anchor")
    if trace["v"] == 7:
        check_v7_camera(trace)
    else:
        check([r["input"] for r in inputs] == ["left-drag", "right-drag", "click", "wheel", "unfold"]
              and all(r["view"] == view for r in inputs), "monitor input changed the projection, or a gesture is missing")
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
    check(type(trace["v"]) is int and trace["v"] in (1, 2, 3, 4, 5, 6, 7)
          and receipt["runId"] == host["runId"] == trace["runId"], "wrong trace/run")
    if trace["v"] >= 3:
        check(trace.get("retiredSharedInset") is True, "shared inset survived fixture restoration")
    check(trace["restoredLocalFixture"] is True and trace["restoredOriginalGameFocus"] is True
          and type(trace["syntheticDesktopFocus"]) is bool and trace["showcaseCells"] >= 4000,
          "private focus or large fixture evidence missing")
    first_person(trace["firstPerson"])
    first_person(trace["finalFirstPerson"])
    if trace["v"] >= 6:
        check(trace["showcaseCells"] == 15937, "not the 15937-cell 6I cathedral")
        box = trace["layout"]
        check(box["right"] - box["left"] - 12 <= 256, "initial inset exceeds the 6I logical size cap")
    mode = trace["mode"]
    if trace["v"] == 7:
        scale = trace["defaultScale"]
        sampled_span = (trace["initialView"]["span"] if mode == "capture" else
                        trace["beforeFold"]["inset"][COLUMNS_V6.index("span")])
        check(math.isclose(scale["span"], sampled_span, rel_tol=1e-6) and all(type(scale.get(k)) in (int, float) and 0 < scale[k] < math.inf for k in ("fit", "span"))
              and type(scale.get("bufferWidth")) is int and scale["bufferWidth"] == trace["layout"]["bufferWidth"]
              and math.isclose(scale["bufferWidth"] / (2 * scale["span"]) / scale["fit"], .5, rel_tol=1e-6),
              "submitted initial camera is not 50 percent of the full fit")
    cameras = {}
    for name in (("largeCamera", "unfoldCamera", "siteCamera") if mode == "capture" else ("largeCamera",)):
        cam = trace[name]
        check(cam["sections"] > 0 and cam["failedSections"] == 0 and cam["frames"] > 0,
              "native scene not presented: " + name)
        if trace["v"] >= 6:
            check(type(cam.get("sharedDraws")) is int and 0 <= cam["sharedDraws"] <= cam["frames"]
                  and type(cam.get("sharedSections")) is int and 0 <= cam["sharedSections"] <= cam["sections"],
                  name + ": invalid or missing shared versus fallback accounting")
            cameras[name] = {"frames": cam["frames"], "sharedDraws": cam["sharedDraws"],
                             "sharedSections": cam["sharedSections"], "sections": cam["sections"],
                             "lastPath": "native-shared" if cam["sharedSections"] else "independent-fallback"}
    common = dict(schemaVersion=trace["v"], runId=trace["runId"], mode=mode, layout=layout(trace), isoKey=trace["isoKeyName"],
                  syntheticDesktopFocus=trace["syntheticDesktopFocus"], largeCells=trace["showcaseCells"])
    if cameras:
        common["terrainPaths"] = cameras
    if mode == "timing":
        if trace["v"] >= 4:
            layout({"v": trace["v"], "layout": trace["passiveLayout"]})
        check(trace["rgbaFrames"] == 0 and trace["marks"] == [] and not (root / "field-5d.rgba").exists()
              and not (root / "field-5d.json").exists(), "film readback contaminated timing")
        pending = None
        if trace["v"] >= 2:
            names = (*WINDOWS[:2], "expanded-loading", *WINDOWS[2:])
            starts = ({k: trace[timing_start_key(k)]["redrawSerial"] for k in names} if trace["v"] >= 6 else None)
            windows = raw_windows([*trace["windows"][:2], trace["unfold"], *trace["windows"][2:]], names, starts=starts)
            if trace["v"] >= 6:
                loading = unfold_v6(trace)
                windows["expanded-loading"].update(loading)
                pending = set(loading["pendingInvalidations"])
            else:
                check(trace["unfoldEnd"] == trace["expanded-idleStart"]
                      and trace["expanded-idleStart"]["settled"] is True and trace["quietNs"] >= 350_000_000,
                      "unfold did not settle within the bounded warm-up")
            if trace["v"] < 5:
                windows["expanded-idle"]["sceneOrTerrainRedraws" if trace["v"] == 4 else "terrainRedraws"] = stationary(trace)
        else:
            windows = raw_windows(trace["windows"])
        if trace["v"] >= 4:
            if trace["v"] >= 5:
                for slot in (2, 3):
                    reason = "gestureRedraws" if trace["v"] == 7 and slot == 3 else "stationaryRedraws"
                    windows[WINDOWS[slot]][reason] = stationary_v5(trace, slot, pending)
            else:
                windows["expanded-drag"]["sceneOrTerrainRedraws"] = stationary(trace, 3)
            for k in WINDOWS[:2]:
                check(trace[k + "Start"]["redrawSerial"] == trace[k + "End"]["redrawSerial"],
                      k + ": folded monitor repainted")
        if trace["v"] >= 6:
            keys = ("frames", "view", "scene", "terrain", "newSections", "sharedDraws", "presentations")
            for k in (*WINDOWS, "expanded-loading"):
                start_key = timing_start_key(k)
                a, _ = snapshot_v6(trace, start_key)
                b, _ = snapshot_v6(trace, start_key[:-5]+"End")
                stats = {key: b[key]-a[key] for key in keys}
                check(windows[k]["redraws"] == stats["frames"], k + ": whole-window redraws disagree with inset frames")
                stats.update(fallbackDraws=stats["frames"]-stats["sharedDraws"], sharedSections=b["sharedSections"])
                windows[k]["insetWork"] = stats
        for k in WINDOWS:
            draws = windows[k]["redraws"]
            if (trace["v"] >= 4 and k in WINDOWS[2:]) or (k == "expanded-idle" and windows[k].get("terrainRedraws", 0)):
                continue  # All submissions, including the first sample, were checked individually above.
            check(draws > 0 if k == "expanded-drag" else draws == 0,
                  f"{k}: unexpected redraw count {draws} ({trace.get(k+'Start')} -> {trace.get(k+'End')})")
        return {**common, "windows": windows, "redrawExpectationsMet": True,
                "perFrameInvalidationsVerified": trace["v"] >= 5}
    check(mode == "capture" and trace["windows"] == [], "capture cannot certify performance")
    slots = check_capture(trace)
    meta = read(root / "field-5d.json")
    check(meta["runId"] == trace["runId"] and meta["framesNs"] and type(trace["rgbaFrames"]) is int
          and len(meta["framesNs"]) == trace["rgbaFrames"], "capture/run mismatch")
    raw = root / "field-5d.rgba"
    index = film_index(meta, raw.stat().st_size, trace["marks"], {6: SHOTS_V6, 7: SHOTS_V7}.get(trace["v"], SHOTS))
    actions = check_film_actions(trace, meta, index)
    if trace["v"] >= 6:
        actions.update(capture_v6(trace, meta, index))
    actions["siteModes"] = check_site_mode_frames(trace, meta["framesNs"], index)
    retention = picture_sanity(raw, meta, index, trace)
    if retention is not None:
        actions["foldRetention"] = retention
    return {**common, "inventorySlots": slots, "captureActions": actions, "reviewRequired": True,
            "insetOrientationsVerified": trace["v"] >= 5, "keyframes": index}


def raw_counterexample(root):
    """A failed acceptance still has measured frame tails. Never turn diagnostics into a passing receipt."""
    receipt = json.loads((root/"receipt.json").read_text(encoding="utf-8-sig"))
    host = receipt["checks"]
    trace = host["field5d"]
    if not (receipt["module"] == "gtmb" and host["realClient"] is True and host["profile"] == "iso-projection"
            and receipt["runId"] == trace["runId"] == host["runId"] and trace["v"] in (6, 7) and trace["mode"] == "timing"):
        return {}
    raw = {}
    for row in [*trace.get("windows", []), trace.get("unfold", {})]:
        k = row.get("name")
        if k not in (*WINDOWS, "expanded-loading") or k in raw:
            continue
        try:
            start = trace.get(timing_start_key(k), {}).get("redrawSerial")
            serials = row["redrawSerial"]
            anchored = serials and type(start) is int and 0 <= start <= serials[0]
            series = raw_windows([row], [k], starts={k: start} if anchored else None)
            if not anchored:
                series[k]["renderEndIntervalRedraws"] = series[k].pop("redraws")
            raw.update(series)
        except (KeyError, TypeError, ValueError):
            pass  # Incomplete clocks are still in the original receipt; don't invent percentiles.
    return {"accepted": False, "runId": trace["runId"], "completeRawWindows": raw} if raw else {}


if __name__ == "__main__":
    cli = argparse.ArgumentParser(description=__doc__)
    cli.add_argument("client", type=Path, help="the client folder for ONE host run")
    args = cli.parse_args()
    try:
        print(json.dumps(verify(args.client), ensure_ascii=False, indent=2))
    except (KeyError, TypeError, OSError, ValueError) as error:
        try:
            diagnostic = raw_counterexample(args.client)
        except (AttributeError, KeyError, TypeError, OSError, ValueError):
            diagnostic = {}
        if diagnostic:
            print(json.dumps(diagnostic, ensure_ascii=False), file=sys.stderr)
        cli.exit(1, f"{error}\n")
