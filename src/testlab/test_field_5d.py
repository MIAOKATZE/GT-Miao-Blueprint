"""Offline clock/film and profile tests; no client, simulations of its UI or Gradle invocation."""
import copy
import importlib.util
import json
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
    for label, key, button in (("field-move-held", "moveGesture", 0), ("field-turn-held", "turnGesture", 1)):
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
    return trace


def fixture_receipt(mode, main_slots=37):
    # Synthetic evidence only; test the verifier, never claim it was emitted by the game.
    fp = dict(guiClosed=True, orthographicActive=False, playerCamera=True, hudVisible=True, gameFocus=True,
              systemWindowActive=False, nativeMouseGrabbed=False, yaw=23., pitch=7.)
    world = dict(A=dict(controllerId=1000, extendedFacing=5, x=169, y=16, z=184, solids=[{}]),
                 B=dict(controllerId=1000, extendedFacing=2, x=170, y=16, z=188, solids=[{}]),
                 inventory=[dict(area=area, slot=i) for area, n in (("main", main_slots), ("armor", 4)) for i in range(n)],
                 slotCounts=dict(main=main_slots, armor=4), selectedSlot=2)
    hatch = dict(x=169, y=19, z=184, model=12737, front=0)
    trace = dict(v=1, mode=mode, runId="fixture", rgbaFrames=0, windows=windows(), marks=[],
                 isoKeyName="V", showcaseCells=5000, restoredLocalFixture=True, restoredOriginalGameFocus=True,
                 largeCamera=dict(sections=12, failedSections=0, frames=3),
                 siteCamera=dict(sections=4, failedSections=0, frames=2),
                 syntheticDesktopFocus=True, firstPerson=fp, escaped=dict(fp), finalFirstPerson=dict(fp),
                 layout=dict(left=8, top=155, right=180, bottom=333, gridCenterY=237, screenWidth=640, screenHeight=360),
                 beforeWorld=world, afterWorld=copy.deepcopy(world), unpaidHatch=hatch, pick={**hatch, "bufferRank": 45, "selectedRank": 45},
                 largeAnchor=[160, 7, 176], dragAnchor=[165, 7, 170], nudgedAnchor=[165, 7, 169],
                 raisedAnchor=[165, 8, 169], loweredAnchor=[165, 7, 169], isoReturn=True,
                 mainIso=dict(owner="gtmb:blueprint", anchor=[165, 7, 169], sameBlueprintInstance=True),
                 site=dict(controllerId=1000, anchor=[169, 16, 184], facing=5, firstPerson=True),
                 zoom=dict(before=1., after=1.16), turn=dict(before=.8, after=1.1), layer=dict(before=56, after=55),
                 channel=dict(beforeTier=1, appliedTier=3, changedCells=16),
                 restoration=dict(originalSurvival=True, anchorAir=True, anchorBAir=True, remainingFootprintBlocks=0, loanSlotsEmpty=True),
                 maskActions=[dict(name=a, nativeDrained=True, worldInteractions=0, selectedSlot=2) for a in reader.MASKS])
    return dict(module="gtmb", status="PASS", runId="fixture", forcedStop=False, cleanup=dict(worldDeleted=True, helperRemoved=True),
                checks=dict(realClient=True, status="PASS", runId="fixture", profile="iso-projection", field5d=trace))


def publish(path, receipt):
    (path/"receipt.json").write_text(json.dumps(receipt), encoding="utf8")


class FieldEvidenceTest(unittest.TestCase):
    def test_readback_reflection_matches_production_fields(self):
        package = Path("java/com/miaokatze/gtmb/client/hologram")
        source = (ROOT/"src/testlab"/package/"HologramFieldReadback.java").read_text(encoding="utf8")
        lookups = re.findall(r'\bfield\(\s*(inset|\w+\.class)\s*,\s*"(\w+)"\s*\)', source)
        actual = [("HologramMiniature" if owner == "inset" else owner.removesuffix(".class"), name)
                  for owner, name in lookups]
        self.assertEqual(sum(owner == "HologramMiniature" for owner, _ in actual), 18)
        self.assertCountEqual([pair for pair in actual if pair[0] != "HologramMiniature"],
                              [("HologramFieldScreen", "owner"), ("HologramFieldScreen", "mini"),
                               ("HologramIsometricCamera", "toggle")])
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
        self.assertIn(("HologramMiniature", "texture"), actual)
        self.assertEqual(declared["HologramMiniature", "texture"], "WorldInset")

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
            self.assertTrue(result["layout"]["gridCenterInLowerHalf"])
            self.assertEqual(result["inventorySlots"], {"main": 37, "armor": 4})
            self.assertEqual(result["captureActions"]["returnDwellMs"], 600)
            self.assertEqual(len(result["keyframes"]), len(reader.SHOTS))
            r["cleanup"]["worldDeleted"] = False
            publish(path, r)
            with self.assertRaisesRegex(ValueError, "restored registered client"):
                reader.verify(path)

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

    def test_inventory_sizes_follow_36_37_or_larger_actual_main_array(self):
        for n in (36, 37, 45):
            with self.subTest(main=n):
                trace = fixture_receipt("capture", n)["checks"]["field5d"]
                self.assertEqual(reader.check_capture(trace), {"main": n, "armor": 4})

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
        self.assertEqual(len(reader.check_film_actions(trace, meta, index)["move"]["heldFrames"]), 7)
        for key in ("moveGesture", "turnGesture"):
            sample = copy.deepcopy(trace)
            sample[key]["motions"][0]["ns"] = sample[key]["pressNs"] + 1
            with self.assertRaisesRegex(ValueError, "no actual captured frame"):
                reader.check_film_actions(sample, meta, index)
        index["field-turn"]["frame"] = index["field-turn-held"]["frame"]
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

    def test_layout_reports_centered_grid_without_discarding_other_evidence(self):
        mode = fixture_receipt("capture")["checks"]["field5d"]
        mode["layout"]["gridCenterY"] = 160
        self.assertFalse(reader.layout(mode)["gridCenterInLowerHalf"])
        mode["layout"]["right"] = 500
        with self.assertRaises(ValueError):
            reader.layout(mode)


if __name__ == "__main__":
    unittest.main()
