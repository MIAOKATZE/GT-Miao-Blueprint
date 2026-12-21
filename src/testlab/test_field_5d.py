"""Offline clock/film and profile tests; no client, simulations of its UI or Gradle invocation."""
import copy
import importlib.util
import json
import math
import os
import re
from pathlib import Path
from tempfile import TemporaryDirectory
import unittest
from unittest.mock import patch


ROOT = Path(__file__).resolve().parents[2]


def module(name, path):
    spec = importlib.util.spec_from_file_location(name, ROOT / path)
    mod = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(mod)
    return mod


reader = module("verify_field_5d", "src/testlab/verify_field_5d.py")
profile = module("gtmb_field_profile", "tools/testlab/profile.py")


def windows():
    return [dict(name=name, renderNs=[2_000_000_000*n+i*35_000_000 for i in range(33)],
                 redrawSerial=[i if n == 3 else 3 for i in range(33)],
                 dragEvents=6 if n % 2 else 0) for n, name in enumerate(reader.WINDOWS)]


def clip():
    stamps = [10_000_000_000+100_000_000*i for i in range(10*len(reader.SHOTS)+2)]
    m = dict(width=64, height=32, framesNs=stamps, rawByteLimit=reader.RAW_LIMIT)
    marks = []
    for i, name in enumerate(reader.SHOTS):
        m[name] = 10*i+1
        marks.append(dict(name=name, ns=stamps[10*i]+3))
    return m, len(stamps)*64*32*4, marks


def visual_trace(trace, meta):
    # Synthetic frame/event ordering to test acceptance and rejection; not client evidence.
    times = meta["framesNs"]
    def event_at_frame(i):
        return times[i-1] + 50_000_000
    for label, key, button in (("field-left-held", "leftGesture", 0), ("field-right-held", "rightGesture", 1)):
        middle = meta[label]
        trace[key] = dict(button=button, startX=20, startY=25, pressNs=event_at_frame(middle-3),
                          motions=[dict(x=20+i, y=25+i, ns=event_at_frame(middle+i-3)) for i in range(1, 7)],
                          releaseNs=event_at_frame(middle+4))
    first = meta["field-iso-return"]
    trace["isoReturnedField"] = dict(sameField=True, anchor=trace["mainIso"]["anchor"],
                                     firstFrame=first, lastFrame=first+6, closeNs=event_at_frame(first+7))
    trace["nativeRebuilds"] = {name: dict(beforeRevision=1, admittedRevision=2,
                                         requestNs=event_at_frame(meta[f"field-{name}-apply"]),
                                         readyNs=event_at_frame(meta[f"field-{name}"]),
                                         sawUnready=name=="channel", editable=True)
                                for name in ("channel", "hatch")}
    for name, row in trace["insetOrientations"].items():
        row.update(frame=meta[name], ns=times[meta[name]])
    for row, (_, _, mark, _) in zip(trace["siteModes"], reader.SITE_MODES):
        frame = meta[mark]
        row["ns"] = event_at_frame(frame) + 10
        raw = row.get("input")
        if raw is not None:
            if raw["route"] == "vanilla-tick":
                raw["requestedNs"] = event_at_frame(frame) - 30
                raw["keyPressNs"] = event_at_frame(frame) - 20
                raw["keyReleaseNs"] = event_at_frame(frame) - 10
                raw["drainedNs"] = event_at_frame(frame)
            else:
                raw["ns"] = event_at_frame(frame)
    return trace


def mode_trace():
    site = dict(x=169, y=16, z=184, side=4, identity=100, facing=5)
    ray = {k: v for k, v in site.items() if k != "identity"}
    ray["controllerId"] = 1000
    draft = dict(identity=101, revision=2, dirty=True, coilTier=3, coilCells=16,
                 hatch=dict(x=169, y=19, z=184, model=12737, front=0))
    inputs = {
        "world-shift-v": dict(route="FML", key=47, shift=True),
        "field-shift-v": dict(route="GuiScreen", key=47, shift=True),
        "field-v": dict(route="GuiScreen", key=47, shift=False),
        "iso-shift-v": dict(route="vanilla-tick", key=47, shift=True, exclusiveCore=True, fieldIntent=True),
        "field-esc": dict(route="GuiScreen", key=reader.ESCAPE, shift=False),
        "shift-right": dict(route="vanilla-tick", key=reader.LEFT_SHIFT, button=1, shiftAtPress=True, ray=ray,
                            pressCancelled=True, mouseReleased=True),
        "world-esc": dict(route="vanilla-tick", key=reader.ESCAPE, pauseCancelled=True),
    }
    result = []
    for i, (step, mode, _, cause) in enumerate(reader.SITE_MODES):
        row = dict(step=step, view="iso" if mode == "iso" else "first-person", panelOpen=mode == "field",
                   ns=1_000*i + 900, gameFocus=mode != "field", orthographic=mode == "iso",
                   site=dict(site) if 2 <= i < len(reader.SITE_MODES)-1 else False)
        if 3 <= i < len(reader.SITE_MODES)-1:
            row["draft"] = copy.deepcopy(draft)
        if mode == "iso":
            row.update(cameraOwner="gtmb:blueprint", cameraEpoch=1)
        if cause is not None:
            raw = row["input"] = copy.deepcopy(inputs[cause])
            raw.update(released=True)
            if raw["route"] == "vanilla-tick":
                raw.update(requestedNs=1_000*i + 400, keyPressNs=1_000*i + 500, keyReleaseNs=1_000*i + 600,
                           drainedNs=1_000*i + 800, requestedTick=10*i, drainedTick=10*i+1,
                           originalTool=True, gameFocusBefore=True, selectedSlot=2, worldInteractions=0)
            else:
                raw["ns"] = 1_000*i + 400
            if i == 0:
                raw["ray"] = dict(ray)
        result.append(row)
    return result


def fixture_receipt(mode, main_slots=37):
    # Synthetic evidence only; test the verifier, never claim it was emitted by the game.
    fp = dict(guiClosed=True, orthographicActive=False, playerCamera=True, hudVisible=True, gameFocus=True,
              systemWindowActive=False, nativeMouseGrabbed=False, yaw=23., pitch=7.)
    world = dict(A=dict(controllerId=1000, extendedFacing=5, x=169, y=16, z=184, solids=[{}]),
                 B=dict(controllerId=1000, extendedFacing=2, x=170, y=16, z=188, solids=[{}]),
                 inventory=[dict(area=area, slot=i) for area, n in (("main", main_slots), ("armor", 4)) for i in range(n)],
                 slotCounts=dict(main=main_slots, armor=4), selectedSlot=2)
    hatch = dict(x=169, y=19, z=184, model=12737, front=0)
    trace = dict(v=5 if mode == "capture" else 1, mode=mode, runId="fixture", rgbaFrames=0, windows=windows(), marks=[],
                 isoKeyName="V", isoKeyCode=47, showcaseCells=5000, restoredLocalFixture=True, restoredOriginalGameFocus=True,
                 largeCamera=dict(sections=12, failedSections=0, frames=3),
                 siteCamera=dict(sections=4, failedSections=0, frames=2), unfoldCamera=dict(sections=10, failedSections=0, frames=3),
                 syntheticDesktopFocus=True, firstPerson=fp, escaped=dict(fp), finalFirstPerson=dict(fp),
                 layout=dict(left=8, top=155, right=180, bottom=333, gridCenterY=237, screenWidth=640, screenHeight=360),
                 beforeWorld=world, afterWorld=copy.deepcopy(world), unpaidHatch=hatch, monitorKeptSiteSelection=True,
                 firstPersonHatch=12737, firstPersonHatchDistance=3.25,
                 pick={**hatch, "expectedRank": 45, "selectedRank": 45, "panelRank": 45, "viewport": "gtmb:blueprint",
                       "xPixel": 100, "yPixel": 80, "panelReturn": {"fieldIntent": True, "exclusiveCore": True}},
                 largeAnchor=[160, 7, 176], nudgedAnchor=[160, 7, 175],
                 raisedAnchor=[160, 8, 175], loweredAnchor=[160, 7, 175], isoReturn=True,
                 mainIso=dict(owner="gtmb:blueprint", yawDeg=225., pitchDeg=math.degrees(.62), anchor=[160, 7, 175], sameBlueprintInstance=True),
                 site=dict(controllerId=1000, anchor=[169, 16, 184], facing=5, firstPerson=True),
                 channel=dict(beforeTier=1, appliedTier=3, changedCells=16),
                 restoration=dict(originalSurvival=True, anchorAir=True, anchorBAir=True, remainingFootprintBlocks=0, loanSlotsEmpty=True),
                 maskActions=[dict(name=a, nativeDrained=True, worldInteractions=0, selectedSlot=2) for a in reader.MASKS])
    if mode == "capture":
        view = dict(yawRad=math.radians(-225), pitchRad=.62, span=12., centerX=160., centerY=8., centerZ=176., ceiling="Infinity")
        trace.update(initialView=view, folded=True, passiveLayout=compact_layout(), unfoldedLayout=compact_layout(), siteLayout=compact_layout(),
                     monitorInputs=[dict(input=k, view=dict(view), planUnchanged=True, anchor=list(trace["largeAnchor"]))
                                    for k in ("left-drag", "right-drag", "click", "wheel", "unfold")])
        trace["insetOrientations"] = {
            name: dict(panelOpen=name == "field-open", view=dict(view), playerYawDeg=fp["yaw"], playerPitchDeg=fp["pitch"])
            for name in reader.ORIENTATION_SHOTS
        }
        trace.update(projectedShellCells=33, siteModes=mode_trace(), sharedInsetReused=True, retiredSharedInset=True, layout=compact_layout())
    return dict(module="gtmb", status="PASS", runId="fixture", forcedStop=False, cleanup=dict(worldDeleted=True, helperRemoved=True),
                checks=dict(realClient=True, status="PASS", runId="fixture", profile="iso-projection", field5d=trace))


def compact_layout():
    return dict(left=8, top=8, right=180, bottom=126, gridCenterY=75, scaleFactor=2,
                screenWidth=640, screenHeight=360, bufferWidth=320, bufferHeight=180, targetSizeMatches=True)


def v5_inset_window(trace, slot, changes=None, initial=None):
    """One synthetic steady window, with exact sample alignment and counters derived from explicit mutations."""
    key = reader.WINDOWS[slot]
    row = trace["windows"][slot]
    encode = lambda value: [value[k] for k in reader.INSET_COLUMNS]
    sample = dict(insetSerial=1, sourceSerial=1, frames=5, view=1, scene=2, terrain=10,
                  meshRevision=7, compiledCells=4999, sections=8, failedSections=0, newSections=8,
                  blocks=0, lighting=0, tiles=0, yawRad=-3.9, pitchRad=.62, span=12.,
                  centerX=160., centerY=8., centerZ=176., ceiling="Infinity")
    start_serial = 15
    if initial:
        sample = dict(zip(reader.INSET_COLUMNS, initial["inset"]))
        start_serial = initial["redrawSerial"]
    before = sample["frames"]
    start = dict(attached=True, settled=True, redrawSerial=start_serial, inset=encode(sample))
    samples, redraws = [], []
    for i in range(len(row["renderNs"])):
        sample.update((changes or {}).get(i, {}))
        samples.append(encode(sample))
        redraws.append(start_serial + sample["frames"] - before)
    row.update(insetFrames=samples, redrawSerial=redraws)
    trace[key + "Start"] = start
    trace[key + "End"] = dict(start, redrawSerial=redraws[-1], inset=samples[-1].copy())
    return row


def v5_timing_receipt():
    r = fixture_receipt("timing")
    trace = r["checks"]["field5d"]
    trace.update(v=5, quietNs=350_000_000, unfold=windows()[2], layout=compact_layout(), passiveLayout=compact_layout(),
                 retiredSharedInset=True, insetColumns=list(reader.INSET_COLUMNS))
    trace["unfold"].update(name="expanded-loading", redrawSerial=list(range(33)))
    for row in trace["windows"][2:]:
        row["renderNs"] = [t + 2_000_000_000 for t in row["renderNs"]]
    for key in reader.WINDOWS[:2]:
        trace[key + "Start"] = trace[key + "End"] = dict(attached=False, redrawSerial=3)
    v5_inset_window(trace, 2, {0: dict(meshRevision=8, view=2, frames=6)})
    trace["unfoldEnd"] = copy.deepcopy(trace["expanded-idleStart"])
    v5_inset_window(trace, 3, initial=trace["expanded-idleEnd"])
    return r


def historical_compact_layout():
    return dict(left=8, top=8, right=180, bottom=156, gridCenterY=75,
                screenWidth=640, screenHeight=360, bufferWidth=448, bufferHeight=252)


def gson_without_object_nulls(value):
    """Default Gson elides null object members at any depth, but keeps null array elements."""
    if isinstance(value, dict):
        return {key: gson_without_object_nulls(item) for key, item in value.items() if item is not None}
    if isinstance(value, list):
        return [gson_without_object_nulls(item) for item in value]
    return value


def publish(path, receipt):
    (path/"receipt.json").write_text(json.dumps(receipt), encoding="utf8")


class FieldEvidenceTest(unittest.TestCase):
    def test_readback_reflection_matches_production_fields(self):
        package = Path("java/com/miaokatze/gtmb/client/hologram")
        source = (ROOT/"src/testlab"/package/"HologramFieldReadback.java").read_text(encoding="utf8")
        lookups = re.findall(r'\bfield\(\s*(inset|\w+\.class)\s*,\s*"(\w+)"\s*\)', source)
        actual = [("HologramMiniature" if owner == "inset" else owner.removesuffix(".class"), name)
                  for owner, name in lookups]
        expected = {"left": "int", "top": "int", "width": "int", "height": "int", "pixelWidth": "int",
                    "pixelHeight": "int", "redraws": "int", "folded": "boolean", "texture": "WorldInset",
                    "source": "HologramState", "yaw": "double", "revision": "long", "compiled": "int"}
        self.assertCountEqual([name for owner, name in actual if owner == "HologramMiniature"], expected.keys())
        # WorldInset internals are bound at runtime; this checkout's local source contract is the GTMB side.
        actual = [p for p in actual if p[0] != "WorldInset"]
        self.assertCountEqual([pair for pair in actual if pair[0] != "HologramMiniature"],
                              [("HologramFieldScreen", "owner"), ("HologramFieldScreen", "mini"),
                               ("HologramIsometricCamera", "toggle"), ("HologramIsometricCamera", "queuedField"),
                               ("HologramIsometricCamera", "queuedToggle")])
        # These production declarations are simple fields, including comma-separated primitives
        # and constructor initializers. Match declarations, not an occurrence in a method/comment.
        declared = {}
        for owner in {owner for owner, _ in actual}:
            java = (ROOT/"src/main"/package/(owner + ".java")).read_text(encoding="utf8")
            java = re.sub(r"/\*.*?\*/|//[^\n]*", "", java, flags=re.S)
            fields = re.findall(r"(?m)^[ \t]*private\s+(?:(?:static|final)\s+)*(\w+)\s+([^{};]+);", java)
            for kind, declarators in fields:
                for item in re.sub(r"\([^()]*\)", "", declarators).split(","):
                    member = item.split("=", 1)[0].strip()
                    if re.fullmatch(r"\w+", member):
                        declared[owner, member] = kind
        missing = sorted(set(actual) - declared.keys())
        self.assertFalse(missing, f"Missing declared reflection fields: {missing}")
        self.assertEqual({key: declared["HologramMiniature", key] for key in expected}, expected)
        field = (ROOT/"src/main"/package/"HologramFieldScreen.java").read_text(encoding="utf8")
        self.assertRegex(field, r"private\s+static\s+HologramMiniature\s+mini\s*;")
        self.assertRegex(source, r"return\s+mini\.get\(null\)\s*;")
        self.assertIn("target.sizeMatches(pw, ph)", source)

    def test_current_capture_rejects_monitor_edits_and_heading_inversion(self):
        trace = fixture_receipt("capture")["checks"]["field5d"]
        for defect in ("anchor", "wheel", "pan", "sign", "stale", "pitch", "fold", "wrong-input", "panel-rank"):
            copy_ = copy.deepcopy(trace)
            if defect == "anchor":
                copy_["monitorInputs"][0]["anchor"][0] += 1
            elif defect == "wheel":
                copy_["monitorInputs"][3]["view"]["span"] += 1
            elif defect == "pan":
                copy_["monitorInputs"][0]["view"]["centerX"] += 1
            elif defect == "sign":
                copy_["initialView"]["yawRad"] *= -1
                for row in copy_["monitorInputs"]:
                    row["view"] = dict(copy_["initialView"])
            elif defect == "stale":
                copy_["mainIso"]["yawDeg"] += 90
            elif defect == "pitch":
                copy_["mainIso"]["pitchDeg"] += 5
            elif defect == "fold":
                copy_["folded"] = False
            elif defect == "wrong-input":
                copy_["monitorInputs"].pop(1)
            else:
                copy_["pick"]["panelRank"] -= 1
            with self.subTest(defect=defect), self.assertRaises(ValueError):
                reader.check_capture(copy_)

    def test_expanded_drag_accepts_only_real_scene_or_terrain_invalidation(self):
        start = dict(attached=True, frames=5, redrawSerial=5, scene=2, terrain=10, view=1, blocks=0, lighting=0, tiles=0, newSections=4)
        end = dict(start, scene=3, frames=6, redrawSerial=6)
        row = dict(name="expanded-drag", sceneSerial=[2, 3, 3], terrainSerial=[10, 10, 10], redrawSerial=[5, 6, 6])
        trace = {"v": 4, "windows": [{}, {}, {}, row], "expanded-dragStart": start, "expanded-dragEnd": end}
        self.assertEqual(reader.stationary(trace, 3), 1)
        end["view"] += 1
        with self.assertRaises(ValueError):
            reader.stationary(trace, 3)
        end["view"] -= 1
        row["sceneSerial"] = [2, 2, 2]
        end["scene"] = 2
        with self.assertRaises(ValueError):
            reader.stationary(trace, 3)

    def test_v5_schema_matches_probe_columns(self):
        trace = (ROOT/"src/testlab/java/com/miaokatze/gtmb/client/hologram/HologramFieldTrace.java").read_text()
        columns, = re.findall(r'String\[\] COLUMNS = \{([^}]+)\}', trace)
        self.assertEqual(tuple(re.findall(r'"(\w+)"', columns)), reader.INSET_COLUMNS)

    def test_v5_fixed_camera_real_dirty_mesh_matches_first_frame_refresh(self):
        r = v5_timing_receipt()
        with TemporaryDirectory(prefix=".field6c-timing-") as td:
            path = Path(td)
            publish(path, r)
            result = reader.verify(path)
        self.assertTrue(result["perFrameInvalidationsVerified"])
        self.assertEqual(result["windows"]["expanded-idle"]["stationaryRedraws"],
                         dict(total=1, mesh=1, scene=0, terrain=0))
        self.assertEqual(result["windows"]["expanded-drag"]["stationaryRedraws"]["total"], 0)

    def test_v5_stationary_accepts_compiled_source_scene_and_actual_terrain_independently(self):
        trace = v5_timing_receipt()["checks"]["field5d"]
        for delta in ({"meshRevision": 11}, {"compiledCells": 5012}, {"compiledCells": 4900}, {"sourceSerial": 2}):
            with self.subTest(delta=delta):
                v5_inset_window(trace, 3, {9: dict(delta, frames=6, view=2)})
                self.assertEqual(reader.stationary_v5(trace, 3), dict(total=1, mesh=1, scene=0, terrain=0))
        for details in ({"blocks": 1}, {"lighting": 1}, {"tiles": 1}, {"newSections": 9}, {"sections": 7}):
            with self.subTest(details=details):
                v5_inset_window(trace, 3, {
                    8: dict(details, terrain=11), 9: dict(scene=3), 10: dict(frames=6),
                    11: dict(scene=4, frames=7),
                })
                self.assertEqual(reader.stationary_v5(trace, 3), dict(total=2, mesh=0, scene=2, terrain=1))

    def test_v5_stationary_rejects_extra_draw_and_refresh_counter_without_its_own_reason(self):
        trace = v5_timing_receipt()["checks"]["field5d"]
        for changes, message in (
            ({1: dict(frames=6), 2: dict(scene=3)}, "without a fresh invalidation"),
            ({1: dict(scene=3, frames=6), 2: dict(frames=7)}, "without a fresh invalidation"),
            ({1: dict(terrain=11, blocks=1), 2: dict(frames=6), 3: dict(frames=7)}, "without a fresh invalidation"),
            ({1: dict(meshRevision=8, frames=6, view=2), 2: dict(frames=7)}, "without a fresh invalidation"),
            ({1: dict(view=2, scene=3, frames=6)}, "Core refresh not backed"),
            ({1: dict(terrain=11, frames=6)}, "no real changed"),
            ({1: dict(meshRevision=8, frames=6)}, "Core refresh not backed"),
            ({1: dict(compiledCells=5000, view=2)}, "Core refresh not backed"),
            ({1: dict(insetSerial=2, frames=6, view=2, sourceSerial=2)}, "target replaced"),
        ):
            with self.subTest(changes=changes), self.assertRaisesRegex(ValueError, message):
                v5_inset_window(trace, 3, changes)
                reader.stationary_v5(trace, 3)

    def test_v5_drag_rejects_a_transient_actual_camera_change_even_with_real_mesh_refresh(self):
        trace = v5_timing_receipt()["checks"]["field5d"]
        for name, changed in zip(reader.CAMERA_PARAMS, (-2., .8, 14., 161., 9., 177., "14.0")):
            with self.subTest(parameter=name):
                row = v5_inset_window(trace, 3, {3: dict(meshRevision=8, view=2, frames=6)})
                row["insetFrames"][3][reader.INSET_COLUMNS.index(name)] = changed
                self.assertEqual(row["insetFrames"][0][-7:], row["insetFrames"][-1][-7:])
                with self.assertRaisesRegex(ValueError, "expanded-drag frame 3: submitted camera moved"):
                    reader.stationary_v5(trace, 3)

    def test_v5_stationary_rejects_a_missing_frame_and_mismatching_end(self):
        trace = v5_timing_receipt()["checks"]["field5d"]
        row = v5_inset_window(trace, 3, {3: dict(meshRevision=8, view=2, frames=6)})
        row["insetFrames"].pop(2)
        with self.assertRaisesRegex(ValueError, "missing complete per-frame"):
            reader.stationary_v5(trace, 3)
        v5_inset_window(trace, 3, {3: dict(meshRevision=8, view=2, frames=6)})
        trace["expanded-dragEnd"]["inset"][reader.INSET_COLUMNS.index("view")] += 1
        with self.assertRaisesRegex(ValueError, "last measured frame"):
            reader.stationary_v5(trace, 3)

    def test_v5_each_captured_first_person_view_needs_its_own_correct_heading_and_pitch(self):
        trace = fixture_receipt("capture")["checks"]["field5d"]
        reader.check_capture(trace)
        for shot in reader.ORIENTATION_SHOTS:
            for axis, angle in (("yawRad", 1.2), ("pitchRad", -.62)):
                with self.subTest(shot=shot, axis=axis), self.assertRaisesRegex(ValueError, shot + ": signed"):
                    sample = copy.deepcopy(trace)
                    sample["insetOrientations"][shot]["view"][axis] = angle
                    reader.check_capture(sample)
        sample = copy.deepcopy(trace)
        sample["insetOrientations"].pop("field-first-person")
        with self.assertRaisesRegex(ValueError, "missing passive and panel"):
            reader.check_capture(sample)

    def test_v5_inset_orientation_must_be_from_the_marked_raw_frames(self):
        meta, size, marks = clip()
        index = reader.film_index(meta, size, marks)
        trace = visual_trace(fixture_receipt("capture")["checks"]["field5d"], meta)
        result = reader.check_film_actions(trace, meta, index)
        self.assertEqual(result["insetOrientationFrames"], {k: index[k] for k in reader.ORIENTATION_SHOTS})
        for shot in reader.ORIENTATION_SHOTS:
            for part in ("frame", "ns"):
                sample = copy.deepcopy(trace)
                sample["insetOrientations"][shot][part] -= 1
                with self.subTest(shot=shot, part=part), self.assertRaisesRegex(ValueError, shot + ": orientation not sampled"):
                    reader.check_film_actions(sample, meta, index)

    def test_no_flag_leaves_old_iso_untouched(self):
        with patch.dict(os.environ, {}, clear=True):
            self.assertEqual(profile.field_5d_mode(), "")
        with patch.dict(os.environ, {"GTMB_TESTLAB_ISO_SITE_ONLY": "1"}, clear=True):
            self.assertEqual(profile.field_5d_mode(), "")

    def test_two_explicit_modes_and_invalid_conflicts(self):
        for value in ("capture", "timing"):
            with patch.dict(os.environ, {"GTMB_TESTLAB_FIELD_5D": value}, clear=True):
                self.assertEqual(profile.field_5d_mode(), value)
        for env in ({"GTMB_TESTLAB_FIELD_5D": "yes"},
                    {"GTMB_TESTLAB_FIELD_5D": "capture", "GTMB_TESTLAB_ISO_SITE_ONLY": "1"}):
            with patch.dict(os.environ, env, clear=True), self.assertRaises(ValueError):
                profile.field_5d_mode()

    def test_percentiles_and_real_redraw_delta(self):
        w = windows()
        data = reader.raw_windows(w)
        self.assertEqual(data["expanded-idle"]["redraws"], 0)
        self.assertEqual(data["expanded-drag"]["redraws"], 32)
        self.assertEqual(data["collapsed-idle"]["intervals"], 32)
        self.assertEqual(data["expanded-idle"]["p95Ms"], 35)
        w[3]["renderNs"][-1] += 1_000_000_000
        data = reader.raw_windows(w)["expanded-drag"]
        self.assertEqual((data["p50Ms"], data["p95Ms"], data["p99Ms"], data["maxMs"]), (35, 35, 1035, 1035))

    def test_rejects_non_increasing_clock_and_overlaps(self):
        w = windows()
        v = copy.deepcopy(w)
        v[0]["renderNs"][3] = v[0]["renderNs"][2]
        with self.assertRaises(ValueError):
            reader.raw_windows(v)
        w[1]["renderNs"] = w[0]["renderNs"]
        with self.assertRaises(ValueError):
            reader.raw_windows(w)

    def test_rejects_missing_phase_short_or_unexercised_drag(self):
        w = windows()
        for invalid in (w[1:], [w[1],w[0],*w[2:]]):
            with self.assertRaises(ValueError):
                reader.raw_windows(invalid)
        w[1]["dragEvents"] = 0
        with self.assertRaises(ValueError):
            reader.raw_windows(w)
        w = windows()
        w[2]["renderNs"].pop()
        w[2]["redrawSerial"].pop()
        with self.assertRaises(ValueError):
            reader.raw_windows(w)

    def test_rejects_reset_missing_or_boolean_counter(self):
        for how in ("reset", "missing", "boolean"):
            w = windows()
            if how == "reset":
                w[3]["redrawSerial"][-1] = 3
            elif how == "missing":
                w[1]["redrawSerial"].pop()
            else:
                w[0]["redrawSerial"][1] = True
            with self.assertRaises(ValueError):
                reader.raw_windows(w)

    def test_actual_first_post_action_frames_and_seconds(self):
        m, n, marks = clip()
        result = reader.film_index(m, n, marks)
        self.assertEqual(result[reader.SHOTS[0]], {"frame": 1, "seconds": .1})

    def test_rejects_extra_capture_budget_and_oversized_framebuffer(self):
        for defect in ("byteCeiling", "frameCount", "framebuffer"):
            meta, _, marks = clip()
            if defect == "byteCeiling":
                meta["rawByteLimit"] += 1
            elif defect == "frameCount":
                meta["framesNs"] = list(range(901))
            else:
                meta["width"] = 1281
            size = meta["width"] * meta["height"] * 4 * len(meta["framesNs"])
            with self.assertRaisesRegex(ValueError, "ceiling"):
                reader.film_index(meta, size, marks)

    def test_rejects_previous_frame_truncation_reused_still_and_wrong_order(self):
        for how in ("previous", "size", "duplicate", "order", "failed", "unrendered"):
            m, n, marks = clip()
            if how == "size":
                n -= 1
            elif how == "previous":
                m[reader.SHOTS[0]] -= 1
            elif how == "duplicate":
                marks[1]["ns"] = marks[0]["ns"] + 1
            elif how == "order":
                marks.reverse()
            elif how == "failed":
                m["failedFrame"] = 2
            else:
                marks[-1]["ns"] = m["framesNs"][-1]+1
            with self.assertRaises(ValueError, msg=how):
                reader.film_index(m, n, marks)


    def test_unfold_keeps_loading_samples_and_checks_first_idle_frame(self):
        r = fixture_receipt("timing")
        trace = r["checks"]["field5d"]
        trace.update(v=2, quietNs=350_000_000, unfold=windows()[2])
        trace["unfold"].update(name="expanded-loading", redrawSerial=list(range(33)))
        for row in trace["windows"][2:]:
            row["renderNs"] = [t + 2_000_000_000 for t in row["renderNs"]]
        for key in ("unfoldEnd", "expanded-idleStart", "expanded-idleEnd"):
            trace[key] = dict(frames=32, settled=True)
        with TemporaryDirectory(prefix=".field5d-offline-") as td:
            path = Path(td)
            publish(path, r)
            self.assertEqual(reader.verify(path)["windows"]["expanded-loading"]["redraws"], 32)
            trace["expanded-idleEnd"]["frames"] += 1
            publish(path, r)
            with self.assertRaisesRegex(ValueError, "framebuffer submission"):
                reader.verify(path)
            trace["quietNs"] -= 1
            publish(path, r)
            with self.assertRaisesRegex(ValueError, "did not settle"):
                reader.verify(path)

    def test_timing_rejects_repainting_a_stationary_view(self):
        r = fixture_receipt("timing")
        r["checks"]["field5d"]["windows"][2]["redrawSerial"][-1] += 12
        with TemporaryDirectory(prefix=".field5d-offline-") as td:
            path = Path(td)
            publish(path, r)
            with self.assertRaisesRegex(ValueError, "expanded-idle: unexpected redraw count 12"):
                reader.verify(path)

    def test_complete_timing_receipt_and_no_film(self):
        r = fixture_receipt("timing")
        r["checks"]["field5d"].pop("beforeWorld")
        with TemporaryDirectory(prefix=".field5d-offline-") as td:
            path = Path(td)
            publish(path, r)
            self.assertTrue(reader.verify(path)["redrawExpectationsMet"])
            (path/"field-5d.rgba").write_bytes(b"not a timing run")
            with self.assertRaises(ValueError):
                reader.verify(path)

    def test_capture_only_with_changing_original_frames(self):
        r = fixture_receipt("capture")
        trace = r["checks"]["field5d"]
        meta, n, marks = clip()
        meta["runId"] = r["runId"]
        trace.update(windows=[], marks=marks, rgbaFrames=len(meta["framesNs"]))
        visual_trace(trace, meta)
        stride = 64*32*4
        variant = bytes((i//4) % 251 for i in range(stride))
        with TemporaryDirectory(prefix=".field5d-offline-") as td:
            path = Path(td)
            publish(path, r)
            (path/"field-5d.json").write_text(json.dumps(meta), encoding="utf8")
            raw = path/"field-5d.rgba"
            raw.write_bytes(bytes(n))
            with self.assertRaisesRegex(ValueError, "blank"):
                reader.verify(path)
            raw.write_bytes(variant * trace["rgbaFrames"])
            with self.assertRaisesRegex(ValueError, "transitions"):
                reader.verify(path)
            raw.write_bytes(b"".join(variant[k:]+variant[:k] for k in range(trace["rgbaFrames"])))
            result = reader.verify(path)
            self.assertTrue(result["reviewRequired"])
            self.assertFalse(result["layout"]["gridCenterInLowerHalf"])
            self.assertEqual((result["layout"]["bufferWidth"], result["layout"]["bufferHeight"]), (320, 180))
            self.assertEqual(result["inventorySlots"], {"main": 37, "armor": 4})
            self.assertEqual(result["captureActions"]["returnDwellMs"], 600)
            self.assertEqual(len(result["keyframes"]), len(reader.SHOTS))
            self.assertEqual(list(result["captureActions"]["siteModes"]), [row[0] for row in reader.SITE_MODES])
            r["cleanup"]["worldDeleted"] = False
            publish(path, r)
            with self.assertRaisesRegex(ValueError, "restored registered client"):
                reader.verify(path)

    def test_blank_monitor_is_rejected_even_if_world_is_not_blank(self):
        trace = fixture_receipt("capture")["checks"]["field5d"]
        w, h = 320, 180
        box = trace["passiveLayout"]
        pixels = bytearray((i//4) % 251 for i in range(w*h*4))
        for y in range(h):
            for x in range(w):
                gx, gy = x*box["screenWidth"]/w, (h-1-y)*box["screenHeight"]/h
                if box["left"] <= gx <= box["right"] and box["top"] <= gy <= box["bottom"]:
                    i = 4*(w*y+x)
                    pixels[i:i+4] = bytes(4)
        with TemporaryDirectory(prefix=".field6c-offline-") as td:
            raw = Path(td)/"film.rgba"
            raw.write_bytes(pixels)
            with self.assertRaisesRegex(ValueError, "blank inset interior"):
                reader.picture_sanity(raw, {"width": w, "height": h}, {"field-first-person": {"frame": 0}}, trace)

    def test_capture_rejects_mask_leak_wrong_hatch_changed_world_and_iso(self):
        trace = fixture_receipt("capture")["checks"]["field5d"]
        reader.check_capture(trace)
        for key, value in (("maskActions", [{**row, "worldInteractions": 1} for row in trace["maskActions"]]),
                           ("pick", {**trace["pick"], "selectedRank": 3}),
                           ("afterWorld", {**trace["afterWorld"], "selectedSlot": 3}),
                           ("mainIso", {**trace["mainIso"], "anchor": [0, 0, 0]}),
                           ("channel", {**trace["channel"], "changedCells": 1})):
            with self.assertRaises(ValueError, msg=key):
                reader.check_capture({**trace, key: value})

    def test_full_capture_survives_gson_object_null_elision(self):
        r = fixture_receipt("capture")
        trace = r["checks"]["field5d"]
        meta, _, marks = clip()
        meta["runId"] = r["runId"]
        trace.update(windows=[], marks=marks, rgbaFrames=len(meta["framesNs"]))
        visual_trace(trace, meta)
        # Canary members confirm recursive omission of object nulls without dropping array slots or booleans.
        trace["siteModes"][0]["serializationCanary"] = {"array": [None, {"absent": None, "kept": False}]}
        trace["siteModes"][-1]["omitted"] = None
        stride = meta["width"] * meta["height"] * 4
        varied = bytes((i//4) % 251 for i in range(stride))
        with TemporaryDirectory(prefix=".field5d-gson-") as td:
            path = Path(td)
            publish(path, gson_without_object_nulls(r))
            (path/"field-5d.json").write_text(json.dumps(meta), encoding="utf8")
            (path/"field-5d.rgba").write_bytes(b"".join(varied[k:]+varied[:k] for k in range(trace["rgbaFrames"])))
            on_disk = json.loads((path/"receipt.json").read_text(encoding="utf8"))
            modes = on_disk["checks"]["field5d"]["siteModes"]
            self.assertEqual(modes[0]["serializationCanary"], {"array": [None, {"kept": False}]})
            self.assertNotIn("omitted", modes[-1])
            self.assertTrue(all(modes[i]["site"] is False for i in (0, 1, len(modes)-1)))
            self.assertIsInstance(modes[2]["site"], dict)
            self.assertEqual(list(reader.verify(path)["captureActions"]["siteModes"]), [row[0] for row in reader.SITE_MODES])

    def test_unselected_modes_require_explicit_json_false(self):
        trace = fixture_receipt("capture")["checks"]["field5d"]
        for i in (0, 1, len(trace["siteModes"])-1):
            for wrong in ("missing", None, 0, 0.0, {}, [], True, "false"):
                with self.subTest(step=trace["siteModes"][i]["step"], value=wrong):
                    sample = copy.deepcopy(trace)
                    if wrong == "missing":
                        del sample["siteModes"][i]["site"]
                    else:
                        sample["siteModes"][i]["site"] = wrong
                    # Check explicit null and also its omission under the same host serialization behavior.
                    for persisted in (sample, gson_without_object_nulls(sample)):
                        with self.assertRaisesRegex(ValueError, "explicit site=false"):
                            reader.check_capture(json.loads(json.dumps(persisted)))

    def test_capture_rejects_legacy_receipt_and_missing_mode(self):
        trace = fixture_receipt("capture")["checks"]["field5d"]
        with self.assertRaisesRegex(ValueError, "predates"):
            reader.check_capture({**trace, "v": 2})
        with self.assertRaisesRegex(ValueError, "missing or reordered"):
            reader.check_capture({**trace, "siteModes": trace["siteModes"][:-1]})
        trace["siteModes"][5], trace["siteModes"][6] = trace["siteModes"][6], trace["siteModes"][5]
        with self.assertRaisesRegex(ValueError, "missing or reordered"):
            reader.check_capture(trace)

    def test_three_modes_reject_wrong_ray_automatic_selection_native_leak_and_wrong_routes(self):
        trace = fixture_receipt("capture")["checks"]["field5d"]
        mutations = (
            (0, "input", {"ray": dict(x=170, y=16, z=188, side=4)}, "no real ray"),
            (0, None, {"site": trace["siteModes"][2]["site"]}, "no selected site"),
            (0, "input", {"ray": dict(x=169, y=16, z=184, side=4, controllerId=0, facing=5)}, "no real ray"),
            (0, "input", {"shift": False}, "native input route"),
            (2, "input", {"ray": dict(x=170, y=16, z=188, side=4)}, "no real ray"),
            (2, "input", {"pressCancelled": False}, "matching, canceled"),
            (2, "input", {"mouseReleased": False}, "matching, canceled"),
            (2, "input", {"released": False}, "input press/release"),
            (2, "input", {"worldInteractions": 1}, "no-leak"),
            (2, "input", {"originalTool": False}, "original tool"),
            (2, "input", {"gameFocusBefore": False}, "focus"),
            (2, "input", {"selectedSlot": 4}, "original tool"),
            (2, "input", {"drainedTick": 20}, "next-tick"),
            (6, None, {"cameraOwner": "other:blueprint"}, "main ISO camera"),
            (5, None, {"view": "field"}, "wrong mode"),
            (5, None, {"panelOpen": False}, "wrong mode"),
            (7, "input", {"route": "FML"}, "next-tick consumption"),
            (7, "input", {"shift": False}, "exclusive main ISO"),
            (7, "input", {"exclusiveCore": False}, "exclusive main ISO"),
            (7, "input", {"fieldIntent": False}, "exclusive main ISO"),
            (7, "input", {"keyReleaseNs": 7499}, "next-tick consumption"),
            (8, None, {"gameFocus": False}, "wrong mode, camera or focus"),
            (8, None, {"site": None}, "wrong selected site"),
            (9, "input", {"pauseCancelled": False}, "vanilla pause menu"),
            (9, "input", {"route": "GuiScreen"}, "next-tick"),
            (9, None, {"site": trace["siteModes"][2]["site"]}, "no selected site"),
        )
        for index, field, patch, error in mutations:
            with self.subTest(step=index, patch=patch), self.assertRaisesRegex(ValueError, error):
                sample = copy.deepcopy(trace)
                row = sample["siteModes"][index]
                (row if field is None else row[field]).update(patch)
                reader.check_capture(sample)

    def test_three_modes_reject_reselected_site_changed_draft_or_old_frame(self):
        trace = fixture_receipt("capture")["checks"]["field5d"]
        for i, part, patch, error in ((4, "site", {"identity": 102}, "original site replaced"),
                                      (5, "draft", {"revision": 3}, "original unpaid native draft"),
                                      (6, "draft", {"coilTier": 1}, "unpaid native draft"),
                                      (7, "draft", {"identity": 103}, "original unpaid native draft"),
                                      (8, "draft", {"dirty": False}, "unpaid native draft")):
            with self.subTest(index=i, patch=patch), self.assertRaisesRegex(ValueError, error):
                sample = copy.deepcopy(trace)
                sample["siteModes"][i][part].update(patch)
                reader.check_capture(sample)
        meta, count, marks = clip()
        index = reader.film_index(meta, count, marks)
        visual_trace(trace, meta)
        self.assertEqual(len(reader.check_site_mode_frames(trace, meta["framesNs"], index)), 10)
        index["field-site-iso-return"]["frame"] = index["field-site-iso"]["frame"]
        with self.assertRaisesRegex(ValueError, "mode change lacks a new frame"):
            reader.check_site_mode_frames(trace, meta["framesNs"], index)

    def test_inventory_sizes_follow_36_37_or_larger_actual_main_array(self):
        for n in (36, 37, 45):
            with self.subTest(main=n):
                trace = fixture_receipt("capture", n)["checks"]["field5d"]
                self.assertEqual(reader.check_capture(trace), {"main": n, "armor": 4})

    def test_first_person_sample_requires_supported_model_in_reach(self):
        for replacement in (dict(firstPersonHatch=1000), dict(firstPersonHatchDistance=5),
                            dict(firstPersonHatchDistance=None), dict(firstPersonHatchDistance=True)):
            trace = fixture_receipt("capture")["checks"]["field5d"]
            trace.update(replacement)
            with self.assertRaisesRegex(ValueError, "first-person hatch"):
                reader.check_capture(trace)

    def test_inventory_rejects_omission_duplicate_reclassified_and_changed_content(self):
        trace = fixture_receipt("capture")["checks"]["field5d"]
        for defect, expected in (("omitted", "coverage"), ("duplicate", "duplicate"),
                                 ("badArea", "area/slot"), ("changed", "inventory or selected slot changed")):
            sample = copy.deepcopy(trace)
            if defect == "omitted":
                # Even perfectly equal before and after arrays must not pass if both omit the same live slot.
                for key in ("beforeWorld", "afterWorld"):
                    sample[key]["inventory"].pop()
            elif defect == "duplicate":
                for key in ("beforeWorld", "afterWorld"):
                    sample[key]["inventory"][-1] = dict(area="armor", slot=2)
            elif defect == "badArea":
                sample["afterWorld"]["inventory"][-1] = dict(area="equipment", slot=3)
            else:
                sample["afterWorld"]["inventory"][2]["stack"] = "{Count:1b}"
            with self.assertRaisesRegex(ValueError, expected):
                reader.check_capture(sample)

    def test_return_needs_same_original_field_and_sustained_captured_frames(self):
        meta, count, marks = clip()
        index = reader.film_index(meta, count, marks)
        trace = visual_trace(fixture_receipt("capture")["checks"]["field5d"], meta)
        self.assertEqual(reader.check_film_actions(trace, meta, index)["returnDwellMs"], 600)
        for defect in ("differentScreen", "short", "earlyEsc"):
            sample = copy.deepcopy(trace)
            row = sample["isoReturnedField"]
            if defect == "differentScreen":
                row["sameField"] = False
            elif defect == "short":
                row["lastFrame"] = row["firstFrame"] + 5
                row["closeNs"] = meta["framesNs"][row["lastFrame"]] + 1
            else:
                row["closeNs"] = meta["framesNs"][row["lastFrame"]] - 1
            with self.assertRaisesRegex(ValueError, "Returned Field"):
                reader.check_film_actions(sample, meta, index)

    def test_drag_requires_rendered_intermediate_frames_and_release_marks(self):
        meta, count, marks = clip()
        index = reader.film_index(meta, count, marks)
        trace = visual_trace(fixture_receipt("capture")["checks"]["field5d"], meta)
        self.assertEqual(len(reader.check_film_actions(trace, meta, index)["left"]["heldFrames"]), 7)
        for key in ("leftGesture", "rightGesture"):
            sample = copy.deepcopy(trace)
            sample[key]["motions"][0]["ns"] = sample[key]["pressNs"] + 1
            with self.assertRaisesRegex(ValueError, "no actual captured frame"):
                reader.check_film_actions(sample, meta, index)
        index["field-right-release"]["frame"] = index["field-right-held"]["frame"]
        with self.assertRaisesRegex(ValueError, "post-release evidence"):
            reader.check_film_actions(trace, meta, index)

    def test_rebuilds_require_recorded_apply_pause_and_recovered_editability(self):
        meta, count, marks = clip()
        index = reader.film_index(meta, count, marks)
        trace = visual_trace(fixture_receipt("capture")["checks"]["field5d"], meta)
        self.assertTrue(reader.check_film_actions(trace, meta, index)["rebuilds"]["channel"]["sawUnready"])
        self.assertFalse(reader.check_film_actions(trace, meta, index)["rebuilds"]["hatch"]["sawUnready"])
        for key, patch in (("channel", {"editable": False}), ("hatch", {"sawUnready": 1}),
                           ("hatch", {"readyNs": trace["nativeRebuilds"]["hatch"]["requestNs"] + 10})):
            sample = copy.deepcopy(trace)
            sample["nativeRebuilds"][key].update(patch)
            with self.assertRaisesRegex(ValueError, key + ":"):
                reader.check_film_actions(sample, meta, index)

    def test_layout_requires_new_upper_left_buffer_without_discarding_legacy_timing_layout(self):
        trace = fixture_receipt("capture")["checks"]["field5d"]
        self.assertFalse(reader.layout(trace)["gridCenterInLowerHalf"])
        for patch in ({"top": 10}, {"bufferWidth": 448}, {"bufferHeight": 240}, {"right": 500}, {"bottom": 168}):
            with self.subTest(patch=patch), self.assertRaises(ValueError):
                reader.layout({**trace, "layout": {**trace["layout"], **patch}})
        legacy = fixture_receipt("timing")["checks"]["field5d"]
        self.assertTrue(reader.layout(legacy)["gridCenterInLowerHalf"])

    def test_idle_rejects_draw_without_a_fresh_terrain_change(self):
        base = dict(frames=3, terrain=4, view=8, scene=0, blocks=2, lighting=0, tiles=0, newSections=0)
        row = dict(terrainSerial=[4, 5, 5, 5], redrawSerial=[3, 3, 4, 4])
        trace = {"expanded-idleStart": base, "expanded-idleEnd": dict(base, frames=4, terrain=5, blocks=3),
                 "windows": [{}, {}, row]}
        self.assertEqual(reader.stationary(trace), 1)
        row["redrawSerial"][-1] += 1
        trace["expanded-idleEnd"]["frames"] += 1
        with self.assertRaisesRegex(ValueError, "without a new terrain"):
            reader.stationary(trace)

    def test_v3_timing_keeps_v2_loading_and_framebuffer_gates(self):
        r = fixture_receipt("timing")
        trace = r["checks"]["field5d"]
        trace.update(v=3, quietNs=350_000_000, unfold=windows()[2], layout=historical_compact_layout(), retiredSharedInset=True)
        trace["unfold"].update(name="expanded-loading", redrawSerial=list(range(33)))
        for row in trace["windows"][2:]:
            row["renderNs"] = [t + 2_000_000_000 for t in row["renderNs"]]
        for key in ("unfoldEnd", "expanded-idleStart", "expanded-idleEnd"):
            trace[key] = dict(frames=32, settled=True)
        with TemporaryDirectory(prefix=".field5d-offline-") as td:
            path = Path(td)
            publish(path, r)
            self.assertTrue(reader.verify(path)["redrawExpectationsMet"])
            trace["expanded-idleEnd"]["frames"] = 33
            publish(path, r)
            with self.assertRaisesRegex(ValueError, "framebuffer submission"):
                reader.verify(path)
            trace["retiredSharedInset"] = False
            publish(path, r)
            with self.assertRaisesRegex(ValueError, "shared inset survived"):
                reader.verify(path)


if __name__ == "__main__":
    unittest.main()
