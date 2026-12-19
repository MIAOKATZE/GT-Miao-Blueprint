"""Build and audit the Paris street scene as a standalone Minecraft 1.7.10 Anvil save."""

from __future__ import annotations

import argparse
import gzip
import struct
import sys
import time
import zipfile
import zlib
from pathlib import Path

import numpy as np

ROOT = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(ROOT))
from tools.hologram.followup.v0111.analyze_raw_cut_nbt import Reader, field, scalar


WORLD = "Paris-Notre-Dame-World"
SPAWN = (180, 7, 268)
CELL = struct.Struct(">hBhBB")
SECTOR = 4096


def text(value):
    raw = value.encode("ascii")
    return struct.pack(">H", len(raw)) + raw


def compound(**fields):
    """Unnamed NBT compound payload. Only the vanilla tags used by this save."""
    content = bytearray()
    for name, item in fields.items():
        if isinstance(item, str):
            tag, payload = 8, text(item)
        elif isinstance(item, bytes):
            tag, payload = 7, struct.pack(">i", len(item)) + item
        elif isinstance(item, np.ndarray):
            tag, payload = 11, struct.pack(">i", item.size) + item.astype(">i4").tobytes()
        else:
            tag, payload = item
        content += bytes([tag]) + text(name) + payload
    return 10, bytes(content) + b"\0"


def nbt(**fields):
    return b"\x0a\0\0" + compound(**fields)[1]


def number(kind, value):
    return kind, struct.pack(">" + " bhiqfd"[kind], value)


def sequence(kind, values=()):
    return 9, struct.pack(">Bi", kind, len(values)) + b"".join(v for _, v in values)


def level_data(now):
    x, y, z = SPAWN
    off, on = number(1, 0), number(1, 1)
    player = compound(
        Dimension=number(3, 0), playerGameType=number(3, 1), OnGround=off,
        Pos=sequence(6, [number(6, n) for n in (x + .5, y, z + .5)]),
        Rotation=sequence(5, [number(5, 180), number(5, -12)]),
        Motion=sequence(6, [number(6, 0)] * 3), Air=number(2, 300),
        Health=number(2, 20), HealF=number(5, 20), foodLevel=number(3, 20),
        foodSaturationLevel=number(5, 5), Inventory=sequence(10),
        abilities=compound(invulnerable=on, flying=on, mayfly=on, instabuild=on, mayBuild=on,
                           flySpeed=number(5, .05), walkSpeed=number(5, .1)))
    rules = compound(doDaylightCycle="false", doMobSpawning="false", doFireTick="false",
                     mobGriefing="false", keepInventory="true", doWeatherCycle="false")
    # 1.7.10 ignores doWeatherCycle. Its two weather countdowns are signed ints.
    clear = number(3, 2**31 - 1)
    data = compound(
        version=number(3, 19133), LevelName="Paris - Notre-Dame", LastPlayed=number(4, now * 1000),
        RandomSeed=number(4, 1163), generatorName="flat", generatorVersion=number(3, 0),
        generatorOptions="2;7,2x3,2;1;", MapFeatures=off, initialized=on,
        GameType=number(3, 1), hardcore=off, allowCommands=on, Difficulty=off,
        Time=number(4, 6000), DayTime=number(4, 6000), raining=off, thundering=off,
        rainTime=clear, thunderTime=clear, GameRules=rules, Player=player,
        SpawnX=number(3, x), SpawnY=number(3, y), SpawnZ=number(3, z))
    return gzip.compress(nbt(Data=data), mtime=0)


def blocks(raw):
    if not raw or len(raw) % CELL.size:
        raise ValueError("Missing or truncated streets.bin")
    rows = np.frombuffer(raw, dtype=">i2,u1,>i2,u1,u1")
    x, y, z, block, meta = (rows[k].astype(np.int32) for k in rows.dtype.names)
    x += 160
    z += 176
    if (min(x.min(), z.min()) < 16 or max(x.max(), z.max()) >= 496 or y.min() < 4
            or block.min() < 1 or block.max() > 175 or meta.max() > 15):
        raise ValueError("Expected vanilla street blocks above the grass, with a flat border")
    # One complete region. Reserve air above the last light source for its illuminated sections.
    height = min(256, ((int(y.max()) + 30) // 16) * 16)
    ids = np.zeros((height, 512, 512), dtype=np.uint8)
    ids[0], ids[1:3], ids[3] = 7, 3, 2
    data = np.zeros_like(ids)
    ids[y, z, x], data[y, z, x] = block, meta
    if np.count_nonzero(ids[4:]) != len(rows):
        raise ValueError("Duplicate street coordinates")
    if ids[7:, 176:255, 160:201].any():
        raise ValueError("The cathedral must be left empty")
    return ids, data


def spread(light, loss):
    # Light moves along all six faces. Propagate across chunk boundaries before splitting into sections.
    brighter = np.empty_like(light)
    for _ in range(14):
        brighter[:] = light
        for axis in range(3):
            a, b = light.swapaxes(0, axis), brighter.swapaxes(0, axis)
            np.maximum(a[1:], b[:-1], out=b[:-1])
            np.maximum(a[:-1], b[1:], out=b[1:])
        np.maximum(brighter, loss, out=brighter)
        np.subtract(brighter, loss, out=brighter)
        np.maximum(light, brighter, out=light)
    return light


def lighting(ids):
    opacity = np.full(256, 15, dtype=np.uint8)
    # In 1.7.10 both stairs and slabs set full opacity, even when they don't occupy a full cube.
    opacity[[0, 6, 20, 30, 31, 32, 37, 38, 39, 40, 50, 65, 78, 85, 95, 96, 101, 102, 106,
             107, 113, 139, 160, 175]] = 0
    opacity[[18, 161]] = 1
    opacity[[8, 9, 79]] = 3
    loss = opacity[ids]
    top = len(ids) - np.argmax(loss[::-1] > 0, axis=0)
    sky = (np.arange(len(ids))[:, None, None] >= top).astype(np.uint8) * 15
    np.maximum(loss, 1, out=loss)
    emission = np.zeros(256, dtype=np.uint8)
    emission[[89, 91, 124]] = 15
    emission[50] = 14
    return top, spread(sky, loss), spread(emission[ids], loss)


def nibbles(array):
    return (array[:, :, ::2] | (array[:, :, 1::2] << 4)).tobytes()


def region(ids, meta, now):
    heights, sky, light = lighting(ids)
    result = bytearray(2 * SECTOR)
    for slot in range(1024):
        cx, cz = slot % 32, slot // 32
        columns = np.s_[cz*16:cz*16+16, cx*16:cx*16+16]
        sections = []
        for y in range(0, len(ids), 16):
            index = (slice(y, y + 16), *columns)
            if not ids[index].any() and not light[index].any() and sky[index].min() == 15:
                continue
            sections.append(compound(
                Y=number(1, y // 16), Blocks=ids[index].tobytes(), Data=nibbles(meta[index]),
                SkyLight=nibbles(sky[index]), BlockLight=nibbles(light[index])))
        level = compound(
            V=number(1, 1), xPos=number(3, cx), zPos=number(3, cz), LastUpdate=number(4, 6000),
            HeightMap=heights[columns], Biomes=b"\x01" * 256, InhabitedTime=number(4, 0),
            TerrainPopulated=number(1, 1), LightPopulated=number(1, 1),
            Sections=sequence(10, sections), Entities=sequence(10), TileEntities=sequence(10))
        payload = zlib.compress(nbt(Level=level))
        record = struct.pack(">IB", len(payload) + 1, 2) + payload
        record += bytes(-len(record) % SECTOR)
        struct.pack_into(">I", result, 4 * slot, (len(result) // SECTOR << 8) | (len(record) // SECTOR))
        struct.pack_into(">I", result, SECTOR + 4 * slot, now)
        result += record
    return result


def verify(archive, raw):
    """Decode the actual ZIP via the independent raw-cut NBT reader and compare every coordinate."""
    with zipfile.ZipFile(archive) as world:
        if sorted(world.namelist()) != [f"{WORLD}/level.dat", f"{WORLD}/region/r.0.0.mca"]:
            raise ValueError("Unexpected world contents")
        level = field(Reader(gzip.decompress(world.read(f"{WORLD}/level.dat"))).root(), "Data", 10)
        region_data = world.read(f"{WORLD}/region/r.0.0.mca")
    player = field(level, "Player", 10)
    position = tuple(struct.unpack(">d", t.value)[0] for t in scalar(player, "Pos", 9))
    if (scalar(level, "version", 3) != 19133 or scalar(level, "GameType", 3) != 1
            or position != (180.5, 7.0, 268.5)
            or tuple(scalar(level, "Spawn" + a, 3) for a in "XYZ") != SPAWN
            or any("uuid" in k.lower() for k in player.value)):
        raise ValueError("Unexpected level or player settings")

    decoded = np.zeros((256, 512, 512), dtype=np.uint16)
    for slot in range(1024):
        cx, cz = slot % 32, slot // 32
        location = int.from_bytes(region_data[4 * slot:4 * slot + 4], "big")
        start = (location >> 8) * 4096
        size, compression = struct.unpack_from(">IB", region_data, start)
        if (start < 8192 or compression != 2 or size + 4 > (location & 255) * 4096
                or start + (location & 255) * 4096 > len(region_data)):
            raise ValueError(f"Invalid region record {slot}")
        chunk = field(Reader(zlib.decompress(region_data[start + 5:start + 4 + size])).root(), "Level", 10)
        if ((scalar(chunk, "xPos", 3), scalar(chunk, "zPos", 3)) != (cx, cz)
                or scalar(chunk, "Entities", 9) or scalar(chunk, "TileEntities", 9)):
            raise ValueError(f"Unexpected chunk content at {cx}, {cz}")
        seen = set()
        for section in scalar(chunk, "Sections", 9):
            sy = scalar(section, "Y", 1)
            if not 0 <= sy < 16 or sy in seen or "Add" in section.value:
                raise ValueError(f"Invalid section {cx}, {sy}, {cz}")
            seen.add(sy)
            ids = np.frombuffer(scalar(section, "Blocks", 7), np.uint8)
            def expand(key):
                data = np.frombuffer(scalar(section, key, 7), np.uint8)
                return np.column_stack((data & 15, data >> 4)).ravel()
            if np.any(expand("BlockLight")[ids == 89] != 15) or len(expand("SkyLight")) != 4096:
                raise ValueError("Invalid light data")
            values = ids + (expand("Data").astype(np.uint16) << 8)
            decoded[sy*16:sy*16+16, cz*16:cz*16+16, cx*16:cx*16+16] = values.reshape(16, 16, 16)
    for y, block in enumerate((7, 3, 3, 2)):
        if np.any(decoded[y] != block):
            raise ValueError(f"Superflat base mismatch at y={y}")
    if decoded[7:, 176:255, 160:201].any() or decoded[7:9, 268, 180].any() or not decoded[6, 268, 180]:
        raise ValueError("Cathedral or spawn obstruction")
    count = 0
    for x, y, z, block, meta in struct.iter_unpack(">hBhBB", raw):
        if decoded[y, 176 + z, 160 + x] != block + 256 * meta:
            raise ValueError(f"Wrong material at relative x,z={x},{z}, y={y}")
        count += 1
    if np.count_nonzero(decoded[4:]) != count:
        raise ValueError("Unexpected blocks above the grass")
    print(f"Verified {count:,} street blocks, 1024 chunks, clear 41 x 79 plot from Y=7, spawn {SPAWN}")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--directory", type=Path, default=ROOT / "build/Paris")
    parser.add_argument("--verify-only", action="store_true")
    args = parser.parse_args()
    raw = (args.directory / "streets.bin").read_bytes()
    target = args.directory / (WORLD + ".zip")
    if args.verify_only:
        verify(target, raw)
        return
    now = int(time.time())
    staged = target.with_suffix(".zip.tmp")
    try:
        with zipfile.ZipFile(staged, "w", zipfile.ZIP_DEFLATED) as archive:
            archive.writestr(f"{WORLD}/level.dat", level_data(now))
            archive.writestr(f"{WORLD}/region/r.0.0.mca", region(*blocks(raw), now))
        verify(staged, raw)
        staged.replace(target)
    finally:
        staged.unlink(missing_ok=True)
    print(target)


if __name__ == "__main__":
    main()
