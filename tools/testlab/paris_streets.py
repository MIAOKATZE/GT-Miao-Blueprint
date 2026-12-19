"""Build the vanilla 1.7.10 island around an empty, south-facing cathedral site."""

import math
from pathlib import Path
import random
import struct


OUT = Path(__file__).resolve().parents[2] / "build" / "Paris" / "streets.bin"
RECORD = struct.Struct(">hBhBB")
X0, X1, Z0, Z1 = -76, 116, -61, 158
RIVERS = ((-54, -35), (75, 94))
BRIDGES = (-11, 49, 105)
STONE, GRASS, DIRT, COBBLE, PLANK, WATER = 1, 2, 3, 4, 5, 9
LOG, LEAVES, SANDSTONE, WOOL, GOLD, SLAB, BRICK = 17, 18, 24, 35, 41, 44, 45
FENCE, GLOW, GLASS, ASHLAR, BARS, PANE, WALL = 85, 89, 95, 98, 101, 102, 139
SPRUCE, DARK, QUARTZ, CLAY, WOOD_SLAB = 134, 164, 155, 159, 126
PAVING = (COBBLE, ASHLAR, ASHLAR, ASHLAR, STONE, (ASHLAR, 2))
ROOFS = ((ASHLAR, 109, 5), (COBBLE, 67, 3), ((PLANK, 5), DARK, 5),
         ((PLANK, 1), SPRUCE, 1), (BRICK, 108, 4))
STAIRS = {(1, 0): 0, (-1, 0): 1, (0, 1): 2, (0, -1): 3}
SOUTH, NORTH, WEST, EAST = (0, -1), (0, 1), (1, 0), (-1, 0)
world = {}
rng = random.Random()


def put(x, y, z, material):
    if material:
        world[x, y, z] = (material, 0) if isinstance(material, int) else material
    else:
        world.pop((x, y, z), None)


def ground():
    for x in range(X0, X1 + 1):
        for z in range(Z0, Z1 + 1):
            river = any(a <= x <= b for a, b in RIVERS) and Z0 < z < Z1
            if river:
                put(x, 4, z, WATER)
                put(x, 5, z, WATER)
                continue
            quay = any(x in (a - 1, b + 1) for a, b in RIVERS)
            put(x, 4, z, STONE)
            put(x, 5, z, ASHLAR if quay else DIRT)
            u = abs(x - 20)
            surface = rng.choice(PAVING)
            if u in (24, 30) or z in (-25, -5, 83, 116):
                surface = (ASHLAR, 3) if (x + z) % 6 == 0 else ASHLAR
            elif (24 < u < 30 and -26 < z < 117) or min(abs(z - j) for j in BRIDGES) < 3:
                surface = COBBLE if (x + z) % 3 else STONE
            elif u < 23 and 83 < z < 116:
                surface = SANDSTONE, 2
                if (u + z) % 8 == 0 or (u - z) % 8 == 0:
                    surface = (ASHLAR, 3)
            if quay:
                surface = ASHLAR
                if z % 6 == 0 and min(abs(z - j) for j in BRIDGES) > 5:
                    put(x, 7, z, WALL)
            put(x, 6, z, surface)

    # Uninterrupted level platform, a gold pin at every bound and a lapis L at the origin.
    for x in range(41):
        for z in range(79):
            put(x, 6, z, COBBLE)
    for x in (0, 40):
        for z in (0, 78):
            put(x, 6, z, GOLD)
            for n in range(1, 4):
                tile = 22 if x == z == 0 else (SANDSTONE, 2)
                put(x + (n if x else -n), 6, z, tile)
                put(x, 6, z + (n if z else -n), tile)
    for i, j in ((-1, -1), (-2, -1), (-1, -2)):
        put(i, 6, j, GOLD)

    # Eight-point compass inlaid beneath the spawn, framed by two stone rings.
    for i in range(-12, 13):
        for j in range(-12, 13):
            r = math.hypot(i, j)
            a, b = sorted((abs(i), abs(j)))
            tile = None
            if 9.5 < r < 10.6 or 11.4 < r < 12.2:
                tile = (CLAY, 7)
            if b + 3 * a <= 9:
                tile = BRICK
            elif 3 * (b - a) + b <= 6:
                tile = (CLAY, 9)
            if a + b <= 1:
                tile = GOLD
            if tile:
                put(20 + i, 6, 92 + j, tile)


def house(x, z, facing, radius, depth, levels):
    """A jettied street house. Coordinates are across the gable, upwards and into the plot."""
    dx, dz = facing
    rx, rz = -dz, dx

    def place(u, y, v, material):
        put(x + rx * u + dx * v, y, z + rz * u + dz * v, material)

    timber = (LOG, rng.choice((1, 1, 3)))
    plaster = rng.choice((QUARTZ, (SANDSTONE, 2), (CLAY, 0), (CLAY, 4), (CLAY, 8)))
    backing = rng.choice((BRICK, ASHLAR, (SANDSTONE, 2)))
    roof, stair, cap = rng.choices(ROOFS, (5, 3, 5, 2, 2))[0]
    shutters = (PLANK, rng.choice((1, 4, 5)))
    ridge_base = 7 + 4 * levels
    # The shop entrance and windows are open to ambient light. Upper floors project one block.
    for y in range(7, ridge_base + 1):
        h = (y - 7) % 4
        front = -1 if y >= 10 else 0
        for u in range(-radius, radius + 1):
            a = abs(u)
            for v in (front, depth):
                block = backing if y < 10 else plaster
                if h == 3 or a == radius or (y >= 10 and a == 0):
                    block = timber
                elif a == 2 and h in (1, 2):
                    block = PANE
                elif a == 3 and h in (1, 2) and y > 10:
                    block = shutters
                elif y < 10 and a == 0 and v == front:
                    block = 0
                elif y == 7:
                    block = COBBLE
                place(u, y, v, block)
            if y == 9 and a in (1, radius):
                place(u, y, -1, (SPRUCE, 4 + STAIRS[facing]))
            if h == 0 and a == 2 and y > 10:
                place(u, y, -2, (WOOD_SLAB, 9))
        for v in range(front + 1, depth):
            for u in (-radius, radius):
                block = backing if y < 10 else plaster
                if h == 3 or v == depth // 2:
                    block = timber
                elif h in (1, 2) and v in (1, depth - 2):
                    block = PANE
                place(u, y, v, block)
        if h == 3:
            for u in range(1 - radius, radius):
                for v in range(front + 1, depth):
                    place(u, y, v, GLOW if u == 0 and v == 1 else (PLANK, 1))

    # Each verge has a steep lower course, diagonal braces and a projecting stone ridge.
    for a in range(radius + 1, -1, -1):
        y = ridge_base + radius + 1 - a + int(a < radius)
        for sign in (-1, 1) if a else (1,):
            u = sign * a
            for v in range(-2, depth + 2):
                if a == radius - 1:
                    place(u, y - 1, v, roof)
                if a:
                    place(u, y, v, (stair, STAIRS[-sign * rx, -sign * rz]))
                else:
                    place(u, y, v, roof)
                    place(u, y + 1, v, (WOOD_SLAB if stair in (DARK, SPRUCE) else SLAB, cap))
            for v in (-1, depth):
                for h in range(ridge_base, y):
                    brace = h - ridge_base == a or h == y - 1 or a == 0
                    block = timber if brace else plaster
                    if a == 1 and h == ridge_base + 2:
                        block = (GLASS, 4)
                    place(u, h, v, block)
    chimney = rng.choice((-2, 2))
    for y in range(ridge_base + radius - 1, ridge_base + radius + 5):
        place(chimney, y, depth - 2, BRICK)
    place(chimney, ridge_base + radius + 5, depth - 2, (SLAB, 4))
    if rng.random() < .63:
        cloth = (WOOL, rng.choice((14, 9, 13, 12)))
        for u in range(-radius + 1, radius):
            place(u, 10, -2, cloth if u % 2 else (WOOL, 0))
            place(u, 9, -3, cloth if u % 2 else (WOOL, 0))
            if abs(u) == radius - 1:
                for y in (7, 8):
                    place(u, y, -3, FENCE)


def lantern(x, z, base=7):
    for i, block in enumerate((WALL, FENCE, FENCE, GLOW, (SLAB, 5))):
        put(x, base + i, z, block)


def bridge(a, b, z):
    # A clear central span between two cutwaters. Half-slab approaches need no jumps.
    for x in range(a - 5, b + 6):
        d = min(x - a, b - x)
        top = 7 if d < -1 else 8 if d < 1 else 9
        for j in range(-3, 4):
            if d in (2, 3, 4):
                for y in range(5, top):
                    put(x, y, z + j, ASHLAR)
            elif d >= -1:
                put(x, top - 1, z + j, ASHLAR)
            stone = (SLAB, 5) if d in (-5, -1, 1) else ASHLAR
            put(x, top, z + j, stone)
            if abs(j) == 3:
                if d in (-4, 3):
                    lantern(x, z + j, top + 1)
                else:
                    put(x, top + 1, z + j, WALL)
            elif j == 0 and x % 3 == 0 and stone == ASHLAR:
                put(x, top, z + j, (ASHLAR, 3))
        if d == 3:
            for j in (-4, 4):
                for y in range(5, 8):
                    put(x, y, z + j, COBBLE)


def boat(x, z, side, sail):
    for k in range(-5, 6):
        r = 2 if abs(k) < 4 else 5 - abs(k)
        for i in range(-r, r + 1):
            put(x + i, 6, z + k, (PLANK, 5 if abs(i) == r else 1))
            if abs(i) == r or k in (-2, 2):
                put(x + i, 7, z + k, (WOOD_SLAB, 1))
        if not r:
            put(x, 8, z + k, FENCE)
    if sail:
        for y in range(7, 17):
            put(x, y, z, FENCE)
        for h in range(7):
            for i in range(1, 6 - h // 2):
                put(x + i * side, 9 + h, z + int(1 < h < 5), (WOOL, 12 if h == 1 else 0))
        for i in (1, 2):
            put(x - i * side, 16, z, (WOOL, 14))
    else:
        for k in (-3, -1, 0, 1, 3):
            put(x + side, 7, z + k, 170 if k % 2 else (LOG, 1))


def waterfront():
    for a, b in RIVERS:
        for z in BRIDGES:
            bridge(a, b, z)
        for i, z in enumerate((-44, 10, 31, 69, 86, 126, 145)):
            side = 1 if i % 2 else -1
            x = a if side > 0 else b
            for t in range(5):
                for k in range(-1, 2):
                    put(x + t * side, 6, z + k, (PLANK, 1))
                if t in (0, 4):
                    for k in (-2, 2):
                        for y in range(5, 8):
                            put(x + t * side, y, z + k, LOG)
            boat(x + 8 * side, z + 1, side, i % 3 != 0)


def tree(x, z, narrow=False):
    height = rng.randint(5, 8)
    put(x, 6, z, GRASS)
    for y in range(7, 7 + height):
        put(x, y, z, LOG)
    for j in range(-2, 4):
        radius = (1, 2, 2, 2, 1, 0)[j + 2] if narrow else (2, 3, 3, 3, 2, 1)[j + 2]
        for u in range(-radius, radius + 1):
            for v in range(-radius, radius + 1):
                if u * u + v * v <= radius * radius + rng.randint(-2, 2):
                    world.setdefault((x + u, 7 + height + j, z + v), (LEAVES, 5 if narrow else 4))


def fountain(x, z):
    for i in range(-4, 5):
        for j in range(-4, 5):
            r = i * i + j * j
            if r <= 20:
                put(x + i, 7, z + j, WATER if r <= 12 else ASHLAR)
            if r <= 2:
                put(x + i, 7, z + j, QUARTZ)
                put(x + i, 10, z + j, (SLAB, 7))
    for y, block in enumerate(((QUARTZ, 2), GLOW, (QUARTZ, 2), (QUARTZ, 1), WALL, GOLD), 8):
        put(x, y, z, block)


def stall(x, z, color):
    for i in range(-3, 4):
        for j in range(-2, 3):
            put(x + i, 11 - abs(j) // 2, z + j, (WOOL, color if i % 2 else 0))
            if abs(i) == 3 and abs(j) == 2:
                for y in range(7, 10):
                    put(x + i, y, z + j, FENCE)
        for j in (-2, 2):
            if abs(i) < 3:
                put(x + i, 7, z + j, GRASS)
                put(x + i, 8, z + j, (38, rng.choice((0, 3, 4, 6, 8))))


def banner(x, z, sign):
    for y in range(7, 19):
        put(x, y, z, WALL if y < 9 else FENCE)
    put(x, 19, z, GOLD)
    for i in range(1, 5):
        put(x + i * sign, 18, z, FENCE)
        for j in range(4 + int(i in (1, 4))):
            lily = (i in (2, 3) and j in (1, 2)) or (j == 2 and i in (1, 4))
            put(x + i * sign, 17 - j, z, (WOOL, 4 if lily else 11))


def town():
    for x, facing in ((-63, EAST), (-14, EAST), (54, WEST), (103, WEST)):
        for start in (-59, -45, -31, -1, 13, 27, 59, 73, 87, 115, 129, 143):
            offset = rng.randint(-1, 1)
            house(x + offset, start + 6, facing, rng.choice((4, 5)), rng.randint(7, 9),
                  rng.choice((2, 2, 3)))
    for origin, facing in ((-29, SOUTH), (-55, NORTH), (122, NORTH), (150, SOUTH)):
        for x in (-6, 7, 20, 33, 46):
            house(x, origin + rng.randint(-1, 1), facing, rng.choice((4, 5)), rng.randint(7, 9),
                  rng.choice((2, 3, 3)))
    for side in (-1, 1):
        for z in (-49, -32, -20, 0, 15, 32, 61, 77, 91, 118, 137, 151):
            tree(20 + 50 * side, z, z % 2 == 0)
            lantern(20 + 52 * side, z + 3)
            tree(20 + 79 * side, z + 2, True)
        for z in (-2, 12, 27, 41, 57, 72, 83):
            tree(20 + 27 * side, z)
            lantern(20 + 24 * side, z + 4)
        for z in (90, 100, 110):
            stall(20 + 20 * side, z, rng.choice((14, 13, 9, 4)))
        for z in (86, 103, 114):
            tree(20 + 12 * side, z, True)
        banner(20 + 17 * side, 84, -side)
        banner(20 + 16 * side, 114, -side)
        for z, span in ((-16, 6), (136, 3)):
            for i in range(-8, 9):
                for j in range(-span, span + 1):
                    x = 20 + 15 * side + i
                    put(x, 6, z + j, GRASS)
                    if (abs(i) == 8 or abs(j) == span) and i and j:
                        put(x, 7, z + j, (LEAVES, 4))
                    elif (abs(i) + abs(j)) % 3 == 0:
                        put(x, 7, z + j, (38, rng.choice((0, 3, 4, 6, 8))))
            for j in (-5, 5):
                tree(20 + 15 * side + j, z, True)
    fountain(20, 108)
    fountain(20, -16)


def generate():
    world.clear()
    rng.seed(1431)
    ground()
    town()
    waterfront()
    for (x, y, z), (block, meta) in world.items():
        assert X0 <= x <= X1 and Z0 <= z <= Z1 and 4 <= y <= 255
        assert 0 < block <= 255 and 0 <= meta <= 15
        if y > 6:
            assert not (-3 <= x <= 43 and -3 <= z <= 81), (x, y, z)
            assert not (18 <= x <= 22 and 90 <= z <= 94)
        if block == WATER:
            for i, j in STAIRS:
                assert (x + i, y, z + j) in world, (x, y, z)
    OUT.parent.mkdir(parents=True, exist_ok=True)
    with OUT.open("wb") as output:
        for position, material in sorted(world.items()):
            output.write(RECORD.pack(*position, *material))
    print(f"{OUT}: {len(world):,} blocks, x={X0}..{X1}, z={Z0}..{Z1}, y=4..{max(p[1] for p in world)}")


if __name__ == "__main__":
    generate()
