"""Check the shipped BetterQuesting chapter without a game or a sibling checkout."""

import base64
import graphlib
from itertools import combinations
import json
from pathlib import Path
import struct
import unittest


ASSETS = Path(__file__).resolve().parents[2] / "src/main/resources/assets/gtmb"
PACK = "assets/gtmb/bqquests/"
GTMB = int.from_bytes(b"GTMB\0\0\0\0", "big")


def identity(tag, prefix="questID"):
    return tag[prefix + "High:4"], tag[prefix + "Low:4"]


def token(uid):
    return base64.urlsafe_b64encode(struct.pack(">qq", *uid)).decode("ascii")


def intersects(a, b, c, d):
    def side(p, q, r):
        return (q[0] - p[0]) * (r[1] - p[1]) - (q[1] - p[1]) * (r[0] - p[0])

    for i in (0, 1):
        if max(a[i], b[i]) < min(c[i], d[i]) or max(c[i], d[i]) < min(a[i], b[i]):
            return False
    return side(a, b, c) * side(a, b, d) <= 0 and side(c, d, a) * side(c, d, b) <= 0


class GtmbQuestTests(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.files = {p.relative_to(ASSETS.parents[1]).as_posix(): json.loads(p.read_bytes())
                     for p in (ASSETS / "bqquests").rglob("*.json")}
        cls.index = cls.files[PACK + "index.json"]
        cls.lines = cls.index["questLines"]
        cls.quests = [cls.files[e["questFile"]] for line in cls.lines for e in line["entries"]]

    def test_native_index_and_namespace(self):
        self.assertEqual(self.index["version"], 1)
        self.assertEqual([(line["idHigh"], line["idLow"], line["orderIndex"]) for line in self.lines],
                         [(GTMB, 1, 930)])
        used = [PACK + "index.json"]
        line_ids, quest_ids = set(), set()  # BQ stores chapters and quests in separate registries.
        for line in self.lines:
            uid = identity(self.files[line["lineFile"]], "questLineID")
            self.assertEqual(uid, (line["idHigh"], line["idLow"]))
            self.assertEqual(uid[0], GTMB)
            self.assertNotIn(uid, line_ids)
            line_ids.add(uid)
            self.assertTrue(line["lineFile"].startswith(PACK + "QuestLines/"))
            self.assertTrue(line["lineFile"].endswith("-" + token(uid) + "/QuestLine.json"))
            used.append(line["lineFile"])
            self.assertTrue(line["entries"])
            for row in line["entries"]:
                entry, quest = row["entryFile"], row["questFile"]
                qid = identity(self.files[quest])
                self.assertEqual(qid, identity(self.files[entry]), entry)
                self.assertEqual(qid[0], GTMB)
                self.assertNotIn(qid, quest_ids)
                quest_ids.add(qid)
                self.assertEqual(Path(entry).parent, Path(line["lineFile"]).parent)
                self.assertEqual(quest, entry.replace("/QuestLines/", "/Quests/"))
                self.assertTrue(quest.endswith("-" + token(qid) + ".json"), quest)
                used.extend((entry, quest))
        self.assertCountEqual(used, self.files.keys())

    def test_trilingual_keys_and_english_fallback(self):
        expected = {}
        for kind, records in (("questline", [self.files[x["lineFile"]] for x in self.lines]),
                              ("quest", self.quests)):
            for record in records:
                uid = identity(record, "questLineID" if kind == "questline" else "questID")
                props = record["properties:10"]["betterquesting:10"]
                for field in ("name", "desc"):
                    key = f"betterquesting.{kind}.{token(uid).rstrip('=')}.{field}"
                    expected[key] = props[field + ":8"].replace("\n", "%n")
        for locale in ("en_US", "zh_CN", "zh_TW"):
            actual = {}
            for line in (ASSETS / "lang" / (locale + ".lang")).read_text(encoding="utf-8").splitlines():
                if not line.startswith("betterquesting.quest"):
                    continue
                key, _, value = line.partition("=")
                self.assertNotIn(key, actual)
                self.assertTrue(value.strip(), key)
                if locale.startswith("zh_") and key.endswith(".desc"):
                    self.assertRegex(value, "[一-鿿]", key)
                actual[key] = value
            self.assertEqual(actual.keys(), expected.keys())
            if locale == "en_US":
                self.assertEqual(actual, expected)

    def test_local_prerequisites_and_unobstructed_layout(self):
        for line in self.lines:
            graph, boxes, centers = {}, {}, {}
            for row in line["entries"]:
                q, box = self.files[row["questFile"]], self.files[row["entryFile"]]
                uid = identity(q)
                graph[uid] = [identity(p) for p in q["preRequisites:9"].values()]
                self.assertEqual(len(graph[uid]), len(set(graph[uid])), uid)
                x, y, w, h = (box[k + ":3"] for k in ("x", "y", "sizeX", "sizeY"))
                self.assertGreater(min(w, h), 0, uid)
                boxes[uid] = x, y, x + w, y + h
                centers[uid] = x + w / 2, y + h / 2
            # TopologicalSorter silently adds missing parents; require the exact node set.
            self.assertEqual(set(graphlib.TopologicalSorter(graph).static_order()), graph.keys())
            self.assertEqual(sum(not parents for parents in graph.values()), 1)
            for a, b in combinations(boxes, 2):
                x, y, u, v = boxes[a]
                left, top, right, bottom = boxes[b]
                self.assertTrue(u <= left or right <= x or v <= top or bottom <= y, (a, b))
            edges = [(p, q) for q, parents in graph.items() for p in parents]
            for (a, b), (c, d) in combinations(edges, 2):
                if len({a, b, c, d}) == 4:
                    self.assertFalse(intersects(centers[a], centers[b], centers[c], centers[d]), (a, b, c, d))
            for a, b in edges:
                for node, (x, y, u, v) in boxes.items():
                    if node not in (a, b):
                        corners = [(x, y), (x, v), (u, v), (u, y)]
                        for c, d in zip(corners, corners[1:] + corners[:1]):
                            self.assertFalse(intersects(centers[a], centers[b], c, d), (a, b, node))

    def test_practice_checkboxes_and_non_consuming_detection(self):
        detected = []
        for quest in self.quests:
            tasks = quest["tasks:9"]
            self.assertTrue(tasks, identity(quest))
            for i in range(len(tasks)):
                task = tasks[f"{i}:10"]
                self.assertEqual(task["index:3"], i)
                if task["taskID:8"] == "bq_standard:checkbox":
                    continue
                self.assertEqual(task["taskID:8"], "bq_standard:retrieval")
                self.assertEqual((task["consume:1"], task["autoConsume:1"], task["ignoreNBT:1"]), (0, 0, 1))
                item, = task["requiredItems:9"].values()
                self.assertEqual((item["Count:3"], item["Damage:2"], item["OreDict:8"]), (1, 0, ""))
                self.assertEqual(item["id:8"], quest["properties:10"]["betterquesting:10"]["icon:10"]["id:8"])
                detected.append(item["id:8"])
        self.assertCountEqual(detected, ["gtmb:neko_hologram_projector", "gtmb:decoration_voucher"])
