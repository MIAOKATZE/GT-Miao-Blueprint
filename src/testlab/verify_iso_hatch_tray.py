"""Independently check the optional physical ISO hatch-tray receipt; never launches a game."""
import argparse
import json
from pathlib import Path


def check(ok, reason):
    if not ok:
        raise ValueError(reason)


def xyz(p):
    x, y, z = (int(i) for i in p.split("/"))
    return x, y, z


def east_ebf():
    # GT5-Unofficial 5.09.54.279 MTEElectricBlastFurnace.main, offset (1,3,0).
    # StructureLib 1.4.47 EAST_NORMAL_NONE: local col/down/depth = NORTH/DOWN/WEST.
    # Do not derive the footprint, the 'b' domain or the incompatible 'f' from the receipt.
    layers = (("fff", "fmf", "fff"), ("CCC", "C-C", "CCC"),
              ("CCC", "C-C", "CCC"), ("b~b", "bbb", "bbb"))
    return {f"{169-depth}/{19-layer}/{185-col}": role
            for layer, rows in enumerate(layers) for depth, line in enumerate(rows)
            for col, role in enumerate(line)}


def fixed_sites(pair):
    # Ordinals of ExtendedFacing.of(EAST) and .of(NORTH), not ForgeDirection ordinals.
    for name, expected, facing in (("A", (169,16,184), 80), ("B", (170,16,188), 32)):
        site = pair[name]
        check(tuple(site[k] for k in ("x","y","z")) == expected and site["controllerId"] == 1000
              and site["extendedFacing"] == facing and len(site["solids"]) == 1
              and tuple(site["solids"][0][k] for k in ("x","y","z")) == expected, "wrong native EBF site/facing")


def native_plan(plan, roles):
    solids = {p for p, role in roles.items() if role != "-"}
    # The two declared air centres are not building materials. A material-only view omits
    # both; if the projection emits its required-air rows they must be exactly those two, empty.
    check(set(plan) in (solids, set(roles)), "not the east-facing A EBF footprint")
    for p, row in plan.items():
        check(isinstance(row, list) and len(row) == 3 and all(type(v) is int for v in row),
              "malformed native plan row")
        check(row[0] > 0 if p in solids else row[:2] == [0,0], "wrong native material/required air")
    check(plan["169/16/184"][1:] == [1000,5], "A's controller is missing or rotated")


def changed(old, new, allowed, model):
    check(old.keys() == new.keys(), "footprint changed")
    check({key for key in old if old[key] != new[key]} == allowed, "wrong absolute-cell delta")
    for p in allowed:
        check(isinstance(new[p], list) and len(new[p]) == 3 and all(type(v) is int for v in new[p])
              and new[p][:2] == model, "replacement does not match the inventory item ID and meta")
    return new


def picked(values, wanted):
    check(len(values) == len(set(values)) and set(values) == wanted, "wrong absolute selection")


def supplies(samples):
    check(len(samples) == 2 and samples[0]["slot"] != samples[1]["slot"]
          and samples[0]["meta"] != samples[1]["meta"], "samples not distinct")
    for s in samples:
        model = [s["itemId"], s["meta"]]
        check(all(type(v) is int for v in model) and model[0] > 0 and model[1] >= 0
              and model == s["clientItemAfter"] == s["serverItemAfter"], "wrong inventory item ID or meta")
        check(s["count"] > 0 and 9 <= s["slot"] <= 17
              and s["count"] == s["clientAfter"] == s["serverAfter"], "stock consumed or not independently observed")


def verify(receipt):
    h = receipt["checks"]
    check(receipt["module"] == "gtmb" and receipt["status"] == h["status"] == "PASS"
          and h["profile"] == "iso-projection" and receipt["runId"] == h["runId"]
          and h["realClient"] is True, "not the registered passing ISO run")
    check("hatchTray" in h["editor"], "missing optional GTMB_TESTLAB_ISO_HATCH_TRAY=1 chapter")
    t = h["editor"]["hatchTray"]
    fixed_sites(t["physicalSite"]["initialWorld"]["pair"])
    roles = east_ebf()
    a, b, c, bad = (t[k] for k in ("a","b","releaseTarget","conflict"))
    check(len({a,b,c,bad}) == 4 and all(roles.get(p) == "b" for p in (a,b,c))
          and bad == "169/19/184" and roles[bad] == "f", "not A's bottom casings / fixed upper output counterexample")
    supplies(t["samples"])
    first, second = ([s["itemId"], s["meta"]] for s in t["samples"])
    old = t["initialPlan"]
    native_plan(old, roles)
    block = xyz(a)
    target = xyz(b)
    box = {p for p, role in roles.items() if role == "b"
           and all(min(lo,hi) <= val <= max(lo,hi) for val,lo,hi in zip(xyz(p),block,target))}
    actions = t["actions"]
    ops = {r["action"]: r for r in actions}
    steps = ("drag-no-edit","record-single","record-selected","bag-first-repeat","bag-second-repeat","repeat-target",
             "release-pick","release-no-edit","ctrl-pair","selection-first-batch","T-exact-type","ctrl-T-union",
             "shift-inclusive","ctrl-shift-union",
             "ctrl-mixed","conflict-kept","conflict-no-edit")
    check(tuple(r["action"] for r in actions) == steps and all(x["ns"] < y["ns"] for x,y in zip(actions,actions[1:])),
          "missing or reordered input/readback")
    for label, want, model in (("drag-no-edit",set(),None),("record-single",{a},first),
                               ("bag-first-repeat",{a},second),("bag-second-repeat",{b},second),
                               ("release-no-edit",set(),None),("selection-first-batch",{a,b},first),
                               ("conflict-no-edit",set(),None)):
        new = ops[label]["plan"]
        changed(old, new, want, model)
        picked(ops[label]["actual"],want)
        old = new
    if "bursts" in t:
        check(len(t["bursts"]) == 5 and t["generation"], "missing rapid pair")
        for i, pair in enumerate(t["bursts"]):
            check(pair["generation"] == t["generation"] and min(pair["firstNs"], pair["secondNs"]) > 0,
                  "recaptured controller or missing input timings")
            expected = ops["bag-second-repeat" if i % 2 == 0 else "selection-first-batch"]["plan"]
            check(pair["plan"] == expected, "rapid replacement diverged from individual edits")
    same_type = {p for p, item in old.items() if item[:2] == old[a][:2]}
    check(same_type == {a,b}, "T witness did not contain exactly two sample hatches")
    for label, want in (("record-selected",{a}),("repeat-target",{b}),("release-pick",{c}),
                        ("ctrl-pair",{a,b}),("T-exact-type",same_type),("ctrl-T-union",same_type | {bad}),
                        ("shift-inclusive",box),("ctrl-shift-union",box | {bad}),
                        ("ctrl-mixed",{a,bad}),("conflict-kept",{a,bad})):
        picked(ops[label]["actual"],want)
    events = t["pointer"]
    check(any(l["button"] == r["button"] == 0 and (l["x"],l["y"]) != (r["x"],r["y"])
              for l,r in zip(events,events[1:])) and any(ev["button"] == 1 for ev in events), "missing drag/removal")
    restored = t["physicalSite"]["restoration"]
    check(all(t[k] is True for k in ("verified","restored","stockUnchanged","loanRestored","markerRestored"))
          and all(restored[k] is True for k in ("anchorAir","anchorBAir","loanSlotsEmpty","originalSurvival"))
          and restored["remainingFootprintBlocks"] == 0, "incomplete restoration")
    return {"actions":len(steps),"planCells":len(old),"pointerEvents":len(events),"status":"PASS"}


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("receipt",type=Path,help="registered client/receipt.json")
    print(json.dumps(verify(json.loads(parser.parse_args().receipt.read_text(encoding="utf-8-sig")))))
