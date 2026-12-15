// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.

package com.miaokatze.gtmb.hologram;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.lang.reflect.Field;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;
import net.jqwik.api.constraints.IntRange;
import net.jqwik.api.lifecycle.BeforeContainer;
import net.minecraft.block.Block;
import net.minecraft.block.BlockAir;
import net.minecraft.block.BlockButtonStone;
import net.minecraft.block.BlockButtonWood;
import net.minecraft.block.BlockChest;
import net.minecraft.block.BlockDispenser;
import net.minecraft.block.BlockDropper;
import net.minecraft.block.BlockEnderChest;
import net.minecraft.block.BlockFurnace;
import net.minecraft.block.BlockHay;
import net.minecraft.block.BlockHopper;
import net.minecraft.block.BlockLadder;
import net.minecraft.block.BlockNewLog;
import net.minecraft.block.BlockOldLog;
import net.minecraft.block.BlockPistonBase;
import net.minecraft.block.BlockPistonExtension;
import net.minecraft.block.BlockQuartz;
import net.minecraft.block.BlockRedstoneTorch;
import net.minecraft.block.BlockSign;
import net.minecraft.block.BlockStairs;
import net.minecraft.block.BlockTorch;
import net.minecraft.init.Blocks;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagInt;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.nbt.NBTTagString;
import net.minecraft.util.RegistrySimple;
import net.minecraftforge.common.util.ForgeDirection;

import com.gtnewhorizon.structurelib.alignment.enumerable.ExtendedFacing;
import com.gtnewhorizon.structurelib.alignment.enumerable.Flip;
import com.gtnewhorizon.structurelib.alignment.enumerable.Rotation;
import com.miaokatze.gtmb.api.CutTransforms;

/**
 * Property-based guardrails (Phase 3 Wave 3A) locking down D4 blueprint geometry transform invariants
 * before Wave 3B deduplication. Runs in a plain JVM without launching Minecraft.
 */
class BlueprintGeometryPropertyTest {

    private static final CutTransforms.Transform STEP_H = new CutTransforms.Transform(1, 0, 0, 0);
    private static final CutTransforms.Transform STEP_V = new CutTransforms.Transform(0, 1, 0, 0);
    private static final CutTransforms.Transform STEP_Z = new CutTransforms.Transform(0, 0, 1, 0);

    private static final String[] ENDER_IO_SIDE_PREFIXES = { "extRM.", "extSC.", "inSC.", "outSC.", "pRsMode.",
        "pRsCol.", "inFilts.", "outFilts.", "speedUpgrades.", "functionUpgrades.", "inputFilterUpgrades.",
        "outputFilterUpgrades.", "selfFeed.", "roundRobin.", "priority." };

    private static final Map<String, CutTransforms.Transform> GROUP_BY_MATRIX = buildSignedPermutationGroup();

    private static List<VanillaCase> vanillaCases = Collections.emptyList();

    private static Map<String, CutTransforms.Transform> buildSignedPermutationGroup() {
        Map<String, CutTransforms.Transform> map = new HashMap<String, CutTransforms.Transform>();
        for (int rot = 0; rot < 4; rot++) {
            for (int tx = 0; tx < 4; tx++) {
                for (int tz = 0; tz < 4; tz++) {
                    for (int m = 0; m < 8; m++) {
                        CutTransforms.Transform t = new CutTransforms.Transform(rot, tx, tz, m);
                        String key = Arrays.toString(t.matrix());
                        if (!map.containsKey(key)) {
                            map.put(key, t);
                        }
                    }
                }
            }
        }
        return Collections.unmodifiableMap(map);
    }

    @BeforeContainer
    @SuppressWarnings("unchecked")
    static void initVanillaBlockRegistry() throws Exception {
        if (Block.blockRegistry.getObject("chest") == null) {
            Field unsafeField = TestSupport.field(sun.misc.Unsafe.class, "theUnsafe");
            sun.misc.Unsafe unsafe = (sun.misc.Unsafe) unsafeField.get(null);

            Field mapField = TestSupport.field(RegistrySimple.class, "registryObjects");
            Map<Object, Object> registryMap = (Map<Object, Object>) mapField.get(Block.blockRegistry);

            Object[][] stubs = { { "air", BlockAir.class }, { "chest", BlockChest.class },
                { "trapped_chest", BlockChest.class }, { "furnace", BlockFurnace.class },
                { "lit_furnace", BlockFurnace.class }, { "ender_chest", BlockEnderChest.class },
                { "wall_sign", BlockSign.class }, { "standing_sign", BlockSign.class }, { "ladder", BlockLadder.class },
                { "stone_button", BlockButtonStone.class }, { "wooden_button", BlockButtonWood.class },
                { "torch", BlockTorch.class }, { "redstone_torch", BlockRedstoneTorch.class },
                { "unlit_redstone_torch", BlockRedstoneTorch.class }, { "hopper", BlockHopper.class },
                { "dispenser", BlockDispenser.class }, { "dropper", BlockDropper.class },
                { "piston", BlockPistonBase.class }, { "sticky_piston", BlockPistonBase.class },
                { "piston_head", BlockPistonExtension.class }, { "oak_stairs", BlockStairs.class },
                { "log", BlockOldLog.class }, { "log2", BlockNewLog.class }, { "hay_block", BlockHay.class },
                { "quartz_block", BlockQuartz.class } };
            for (Object[] entry : stubs) {
                String key = "minecraft:" + entry[0];
                if (!registryMap.containsKey(key)) {
                    registryMap.put(key, unsafe.allocateInstance((Class<?>) entry[1]));
                }
            }
        }
        vanillaCases = buildVanillaCases();
    }

    private static List<VanillaCase> buildVanillaCases() {
        java.util.ArrayList<VanillaCase> list = new java.util.ArrayList<VanillaCase>();
        Block[] upright = { Blocks.chest, Blocks.trapped_chest, Blocks.furnace, Blocks.lit_furnace, Blocks.ender_chest,
            Blocks.wall_sign };
        for (Block b : upright) {
            for (int face = 2; face <= 5; face++) {
                list.add(new VanillaCase(b, face, false));
            }
        }
        for (int face = 2; face <= 5; face++) {
            list.add(new VanillaCase(Blocks.ladder, face, false));
        }
        for (Block b : new Block[] { Blocks.stone_button, Blocks.wooden_button }) {
            for (int face = 1; face <= 4; face++) {
                list.add(new VanillaCase(b, face, false));
                list.add(new VanillaCase(b, face | 8, false));
            }
        }
        for (Block b : new Block[] { Blocks.torch, Blocks.redstone_torch, Blocks.unlit_redstone_torch }) {
            for (int face = 1; face <= 5; face++) {
                list.add(new VanillaCase(b, face, false));
            }
        }
        for (int face : new int[] { 0, 2, 3, 4, 5 }) {
            list.add(new VanillaCase(Blocks.hopper, face, false));
            list.add(new VanillaCase(Blocks.hopper, face | 8, false));
        }
        for (Block b : new Block[] { Blocks.dispenser, Blocks.dropper, Blocks.piston, Blocks.sticky_piston,
            Blocks.piston_head }) {
            for (int face = 0; face <= 5; face++) {
                list.add(new VanillaCase(b, face, true));
                list.add(new VanillaCase(b, face | 8, true));
            }
        }
        for (int heading = 0; heading < 16; heading++) {
            list.add(new VanillaCase(Blocks.standing_sign, heading, false));
        }
        for (int meta = 0; meta < 8; meta++) {
            list.add(new VanillaCase(Blocks.oak_stairs, meta, false));
        }
        for (int species = 0; species < 4; species++) {
            for (int axis : new int[] { 0, 4, 8, 12 }) {
                list.add(new VanillaCase(Blocks.log, species | axis, true));
            }
        }
        for (int species = 0; species < 2; species++) {
            for (int axis : new int[] { 0, 4, 8, 12 }) {
                list.add(new VanillaCase(Blocks.log2, species | axis, true));
            }
        }
        for (int axis : new int[] { 0, 4, 8 }) {
            list.add(new VanillaCase(Blocks.hay_block, axis, true));
        }
        list.add(new VanillaCase(Blocks.quartz_block, 0, false));
        list.add(new VanillaCase(Blocks.quartz_block, 1, false));
        for (int pillar = 2; pillar <= 4; pillar++) {
            list.add(new VanillaCase(Blocks.quartz_block, pillar, true));
        }
        list.add(new VanillaCase(Blocks.air, 0, true));
        return Collections.unmodifiableList(list);
    }

    static final class VanillaCase {

        final Block block;
        final String id;
        final int meta;
        final boolean full3d;

        VanillaCase(Block block, int meta, boolean full3d) {
            this.block = block;
            this.id = Block.blockRegistry.getNameForObject(block);
            this.meta = meta;
            this.full3d = full3d;
        }

        @Override
        public String toString() {
            return id + "@" + meta;
        }
    }

    private static int[] mul3x3(int[] a, int[] b) {
        int[] out = new int[9];
        for (int r = 0; r < 3; r++) {
            for (int c = 0; c < 3; c++) {
                out[r * 3 + c] = a[r * 3] * b[c] + a[r * 3 + 1] * b[3 + c] + a[r * 3 + 2] * b[6 + c];
            }
        }
        return out;
    }

    private static int[] transpose3x3(int[] m) {
        return new int[] { m[0], m[3], m[6], m[1], m[4], m[7], m[2], m[5], m[8] };
    }

    private static CutTransforms.Transform inverseOf(CutTransforms.Transform t) {
        CutTransforms.Transform inv = GROUP_BY_MATRIX.get(Arrays.toString(transpose3x3(t.matrix())));
        assertNotNull(inv, "Transpose of signed permutation matrix must exist in group");
        return inv;
    }

    private static CutTransforms.Transform compose(CutTransforms.Transform second, CutTransforms.Transform first) {
        CutTransforms.Transform composed = GROUP_BY_MATRIX
            .get(Arrays.toString(mul3x3(second.matrix(), first.matrix())));
        assertNotNull(composed, "Product of two signed permutation matrices must exist in group");
        return composed;
    }

    // ==================== Arbitrary Providers ====================

    @Provide
    Arbitrary<CutTransforms.Transform> transforms() {
        return Combinators.combine(
            Arbitraries.integers()
                .between(0, 3),
            Arbitraries.integers()
                .between(0, 3),
            Arbitraries.integers()
                .between(0, 3),
            Arbitraries.integers()
                .between(0, 7))
            .as(CutTransforms.Transform::new);
    }

    @Provide
    Arbitrary<ExtendedFacing> extendedFacings() {
        return Arbitraries.of(ExtendedFacing.values());
    }

    @Provide
    Arbitrary<VanillaCase> allVanillaCases() {
        return Arbitraries.of(vanillaCases);
    }

    @Provide
    Arbitrary<VanillaCase> full3dVanillaCases() {
        java.util.ArrayList<VanillaCase> subset = new java.util.ArrayList<VanillaCase>();
        for (VanillaCase vc : vanillaCases) {
            if (vc.full3d) subset.add(vc);
        }
        return Arbitraries.of(subset);
    }

    // ==================== P1: Group Closure, Associativity, Invertibility & Box Bijection ====================

    @Property(tries = 200)
    void p1AxisQuarterTurnsHaveOrderFourAndMirrorsHaveOrderTwo(@ForAll @IntRange(min = -500, max = 500) int x,
        @ForAll @IntRange(min = -500, max = 500) int y, @ForAll @IntRange(min = -500, max = 500) int z,
        @ForAll @IntRange(min = 0, max = 5) int face, @ForAll @IntRange(min = 0, max = 7) int mirror) {
        for (CutTransforms.Transform step : new CutTransforms.Transform[] { STEP_H, STEP_V, STEP_Z }) {
            int[] v = { x, y, z };
            int f = face;
            for (int i = 0; i < 4; i++) {
                v = step.vector(v[0], v[1], v[2]);
                f = step.direction(f);
            }
            assertArrayEquals(new int[] { x, y, z }, v, "4 quarter turns must restore vector");
            assertEquals(face, f, "4 quarter turns must restore face");
        }
        CutTransforms.Transform m = new CutTransforms.Transform(0, 0, 0, mirror);
        int[] mv = m.vector(x, y, z);
        assertArrayEquals(new int[] { x, y, z }, m.vector(mv[0], mv[1], mv[2]), "Mirror squared must be identity");
        assertEquals(face, m.direction(m.direction(face)), "Mirror squared must restore face");
    }

    @Property(tries = 200)
    void p1GroupClosureAndAssociativity(@ForAll("transforms") CutTransforms.Transform t1,
        @ForAll("transforms") CutTransforms.Transform t2, @ForAll("transforms") CutTransforms.Transform t3,
        @ForAll @IntRange(min = -100, max = 100) int x, @ForAll @IntRange(min = -100, max = 100) int y,
        @ForAll @IntRange(min = -100, max = 100) int z, @ForAll @IntRange(min = 0, max = 5) int face) {
        assertEquals(48, GROUP_BY_MATRIX.size(), "Signed permutation group O_h must have order 48");
        CutTransforms.Transform t21 = compose(t2, t1);
        CutTransforms.Transform t32 = compose(t3, t2);
        CutTransforms.Transform left = compose(t3, t21);
        CutTransforms.Transform right = compose(t32, t1);
        assertArrayEquals(left.matrix(), right.matrix(), "Group composition must be associative");

        int[] v1 = t1.vector(x, y, z);
        int[] v21 = t2.vector(v1[0], v1[1], v1[2]);
        assertArrayEquals(t21.vector(x, y, z), v21, "Vector action must be a homomorphism");
        assertEquals(t21.direction(face), t2.direction(t1.direction(face)), "Face action must be a homomorphism");
    }

    @Property(tries = 200)
    void p1InverseRoundTripAndBoxBijection(@ForAll("transforms") CutTransforms.Transform t,
        @ForAll @IntRange(min = 1, max = 5) int sx, @ForAll @IntRange(min = 1, max = 5) int sy,
        @ForAll @IntRange(min = 1, max = 5) int sz) {
        CutTransforms.Transform inv = inverseOf(t);
        int[] size = t.size(sx, sy, sz);
        assertArrayEquals(new int[] { sx, sy, sz }, inv.size(size[0], size[1], size[2]), "Inverse restores box size");

        Set<String> seen = new HashSet<String>();
        for (int x = 0; x < sx; x++) {
            for (int y = 0; y < sy; y++) {
                for (int z = 0; z < sz; z++) {
                    int[] p = t.point(x, y, z, sx, sy, sz);
                    assertTrue(
                        p[0] >= 0 && p[0] < size[0] && p[1] >= 0 && p[1] < size[1] && p[2] >= 0 && p[2] < size[2],
                        "Transformed point must lie inside transformed bounds");
                    assertTrue(seen.add(p[0] + "," + p[1] + "," + p[2]), "Box point mapping must be injective");
                    int[] back = inv.point(p[0], p[1], p[2], size[0], size[1], size[2]);
                    assertArrayEquals(new int[] { x, y, z }, back, "T^-1(T(p)) must equal p");
                }
            }
        }
        assertEquals(sx * sy * sz, seen.size(), "Box point mapping must be bijective");

        for (int face = 0; face < 6; face++) {
            assertEquals(face, inv.direction(t.direction(face)), "T^-1(T(face)) must equal face");
        }
        NBTTagCompound nbt = new NBTTagCompound();
        t.write(nbt);
        assertArrayEquals(
            t.matrix(),
            CutTransforms.Transform.read(nbt)
                .matrix(),
            "NBT round-trip preserves matrix");
    }

    // ==================== P2: Single-Step Adapter vs Matrix Transform Equivalence ====================

    @Property(tries = 200)
    void p2GregTechSingleStepMatchesMatrixDirections(@ForAll boolean vertical,
        @ForAll @IntRange(min = 0, max = 5) int mFacing, @ForAll @IntRange(min = 0, max = 3) int eRotation,
        @ForAll @IntRange(min = 0, max = 3) int eFlip, @ForAll @IntRange(min = 0, max = 255) int mConnections,
        @ForAll @IntRange(min = 0, max = 255) int mStrongRedstone, @ForAll @IntRange(min = 0, max = 5) int coverSide0,
        @ForAll @IntRange(min = 0, max = 5) int coverSide1, @ForAll @IntRange(min = -128, max = 127) int rsSeed) {
        NBTTagCompound original = new NBTTagCompound();
        original.setString("id", "BaseMetaTileEntity");
        original.setShort("mFacing", (short) mFacing);
        original.setByte("eRotation", (byte) eRotation);
        original.setByte("eFlip", (byte) eFlip);
        original.setByte("mConnections", (byte) mConnections);
        original.setByte("mStrongRedstone", (byte) mStrongRedstone);
        byte[] rs = new byte[6];
        for (int i = 0; i < 6; i++) rs[i] = (byte) (rsSeed + i * 17);
        original.setByteArray("mRedstoneSided", rs);
        NBTTagList covers = new NBTTagList();
        NBTTagCompound c0 = new NBTTagCompound();
        c0.setByte("s", (byte) coverSide0);
        c0.setInteger("id", 101);
        covers.appendTag(c0);
        NBTTagCompound c1 = new NBTTagCompound();
        c1.setByte("s", (byte) coverSide1);
        c1.setInteger("id", 202);
        covers.appendTag(c1);
        original.setTag("gt.covers", covers);
        // Keep mID negative so neither path touches live GregTechAPI.METATILEENTITIES pipe instances.
        original.setInteger("mID", -1);

        NBTTagCompound byAdapter = (NBTTagCompound) original.copy();
        HologramBlockTransformAdapters.gregtech(byAdapter, vertical);

        CutTransforms.Transform pose = vertical ? STEP_V : STEP_H;
        CutTransforms.State state = new CutTransforms.State(null, 0, original, 0, 0, 0, 0, 0, 0);
        assertTrue(HologramCutTransformDirections.apply(state, pose), "Directions handler must accept GT NBT");

        assertEquals(byAdapter, state.tile, "Adapter gregtech() and Directions gt() must match field-by-field");

        // Verify 4-step closure on adapter path as well.
        NBTTagCompound cycle = (NBTTagCompound) original.copy();
        for (int i = 0; i < 4; i++) HologramBlockTransformAdapters.gregtech(cycle, vertical);
        assertEquals(original, cycle, "4 single-step GT rotations must restore original NBT");
    }

    @Property(tries = 200)
    void p2GregTechSingleStepGeometricOrientationAndNonFlipFieldsMatch(@ForAll boolean vertical,
        @ForAll @IntRange(min = 0, max = 5) int mFacing, @ForAll @IntRange(min = 0, max = 3) int eRotation,
        @ForAll @IntRange(min = 0, max = 3) int eFlip, @ForAll @IntRange(min = 0, max = 255) int mConnections,
        @ForAll @IntRange(min = 0, max = 255) int mStrongRedstone, @ForAll @IntRange(min = 0, max = 5) int coverSide0,
        @ForAll @IntRange(min = 0, max = 5) int coverSide1, @ForAll @IntRange(min = -128, max = 127) int rsSeed) {
        NBTTagCompound original = new NBTTagCompound();
        original.setString("id", "BaseMetaTileEntity");
        original.setShort("mFacing", (short) mFacing);
        original.setByte("eRotation", (byte) eRotation);
        original.setByte("eFlip", (byte) eFlip);
        original.setByte("mConnections", (byte) mConnections);
        original.setByte("mStrongRedstone", (byte) mStrongRedstone);
        byte[] rs = new byte[6];
        for (int i = 0; i < 6; i++) rs[i] = (byte) (rsSeed + i * 17);
        original.setByteArray("mRedstoneSided", rs);
        NBTTagList covers = new NBTTagList();
        NBTTagCompound c0 = new NBTTagCompound();
        c0.setByte("s", (byte) coverSide0);
        c0.setInteger("id", 101);
        covers.appendTag(c0);
        NBTTagCompound c1 = new NBTTagCompound();
        c1.setByte("s", (byte) coverSide1);
        c1.setInteger("id", 202);
        covers.appendTag(c1);
        original.setTag("gt.covers", covers);
        original.setInteger("mID", -1);

        NBTTagCompound byAdapter = (NBTTagCompound) original.copy();
        HologramBlockTransformAdapters.gregtech(byAdapter, vertical);

        CutTransforms.State state = new CutTransforms.State(null, 0, original, 0, 0, 0, 0, 0, 0);
        assertTrue(HologramCutTransformDirections.apply(state, vertical ? STEP_V : STEP_H));

        assertEquals(byAdapter.getShort("mFacing"), state.tile.getShort("mFacing"), "mFacing must match");
        assertEquals(byAdapter.getByte("mConnections"), state.tile.getByte("mConnections"), "mConnections must match");
        assertEquals(
            byAdapter.getByte("mStrongRedstone"),
            state.tile.getByte("mStrongRedstone"),
            "mStrongRedstone must match");
        assertArrayEquals(
            byAdapter.getByteArray("mRedstoneSided"),
            state.tile.getByteArray("mRedstoneSided"),
            "mRedstoneSided must match");
        assertEquals(byAdapter.getTag("gt.covers"), state.tile.getTag("gt.covers"), "gt.covers must match");

        ExtendedFacing efAdapter = ExtendedFacing.of(
            ForgeDirection.getOrientation(byAdapter.getShort("mFacing")),
            Rotation.byIndex(byAdapter.getByte("eRotation")),
            Flip.byIndex(byAdapter.getByte("eFlip")));
        ExtendedFacing efMatrix = ExtendedFacing.of(
            ForgeDirection.getOrientation(state.tile.getShort("mFacing")),
            Rotation.byIndex(state.tile.getByte("eRotation")),
            Flip.byIndex(state.tile.getByte("eFlip")));
        assertEquals(efAdapter.getDirection(), efMatrix.getDirection(), "3D direction must match");
        assertEquals(
            efAdapter.getRelativeLeftInWorld(),
            efMatrix.getRelativeLeftInWorld(),
            "3D relativeLeft must match");
        assertEquals(
            efAdapter.getRelativeDownInWorld(),
            efMatrix.getRelativeDownInWorld(),
            "3D relativeDown must match");
    }

    @Property(tries = 200)
    void p2Ae2SingleStepMatchesMatrixDirections(@ForAll boolean vertical,
        @ForAll @IntRange(min = 0, max = 5) int forward, @ForAll @IntRange(min = 0, max = 5) int up,
        @ForAll @IntRange(min = 0, max = 63) int presentMask, @ForAll @IntRange(min = 0, max = 3) int spin0,
        @ForAll @IntRange(min = 0, max = 3) int spin1, @ForAll @IntRange(min = 0, max = 3) int spin2)
        throws IOException {
        NBTTagCompound original = new NBTTagCompound();
        original.setString(
            "orientation_forward",
            ForgeDirection.getOrientation(forward)
                .name());
        original.setString(
            "orientation_up",
            ForgeDirection.getOrientation(up)
                .name());
        int[] spins = { spin0, spin1, spin2, (spin0 + 1) & 3, (spin1 + 2) & 3, (spin2 + 3) & 3 };
        for (int side = 0; side < 6; side++) {
            if ((presentMask & (1 << side)) != 0) {
                original.setTag("def:" + side, new NBTTagString("def_val_" + side));
                NBTTagCompound extra = new NBTTagCompound();
                extra.setByte("spin", (byte) spins[side]);
                extra.setInteger("marker", side * 10 + 1);
                original.setTag("extra:" + side, extra);
                original.setTag("facade:" + side, new NBTTagInt(side + 100));
            }
        }
        // Central cable slot 6 must remain untouched by both paths.
        original.setTag("def:6", new NBTTagString("center_cable"));
        NBTTagCompound centerExtra = new NBTTagCompound();
        centerExtra.setInteger("gridId", 42);
        original.setTag("extra:6", centerExtra);

        NBTTagCompound byAdapter = (NBTTagCompound) original.copy();
        HologramBlockTransformAdapters.ae(byAdapter, vertical);

        NBTTagCompound byMatrix = (NBTTagCompound) original.copy();
        HologramCutTransformDirections.ae(byMatrix, vertical ? STEP_V : STEP_H);

        assertEquals(byAdapter, byMatrix, "Adapter ae() and Directions ae() must match field-by-field");

        NBTTagCompound cycle = (NBTTagCompound) original.copy();
        for (int i = 0; i < 4; i++) HologramBlockTransformAdapters.ae(cycle, vertical);
        assertEquals(original, cycle, "4 single-step AE2 rotations must restore original NBT");
    }

    @Property(tries = 200)
    void p2MultipartSingleStepMatchesMatrixMultipart(@ForAll boolean vertical,
        @ForAll @IntRange(min = 0, max = 5) int faceSlot, @ForAll @IntRange(min = 0, max = 5) int hollowSlot,
        @ForAll @IntRange(min = 0, max = 7) int cornerSlot, @ForAll @IntRange(min = 0, max = 11) int edgeSlot,
        @ForAll @IntRange(min = 0, max = 2) int postSlot, @ForAll @IntRange(min = 0, max = 15) int upperNibble)
        throws IOException {
        NBTTagCompound original = new NBTTagCompound();
        original.setString("id", "savedMultipart");
        NBTTagList parts = new NBTTagList();
        parts.appendTag(multipartEntry("mcr_face", (upperNibble << 4) | faceSlot));
        parts.appendTag(multipartEntry("mcr_hllw", (upperNibble << 4) | hollowSlot));
        parts.appendTag(multipartEntry("mcr_cnr", (upperNibble << 4) | cornerSlot));
        parts.appendTag(multipartEntry("mcr_edge", (upperNibble << 4) | edgeSlot));
        parts.appendTag(multipartEntry("mcr_post", (upperNibble << 4) | postSlot));
        original.setTag("parts", parts);

        NBTTagCompound byAdapter = (NBTTagCompound) original.copy();
        HologramBlockTransformAdapters.multipart(byAdapter, vertical);

        CutTransforms.State state = new CutTransforms.State(null, 0, original, 0, 0, 0, 0, 0, 0);
        assertTrue(HologramCutTransformDirections.apply(state, vertical ? STEP_V : STEP_H));

        assertEquals(byAdapter, state.tile, "Adapter multipart() and CutTransformMultipart must match");

        NBTTagCompound cycle = (NBTTagCompound) original.copy();
        for (int i = 0; i < 4; i++) HologramBlockTransformAdapters.multipart(cycle, vertical);
        assertEquals(original, cycle, "4 single-step multipart rotations must restore original NBT");
    }

    private static NBTTagCompound multipartEntry(String id, int shape) {
        NBTTagCompound part = new NBTTagCompound();
        part.setString("id", id);
        part.setByte("shape", (byte) shape);
        return part;
    }

    @Property(tries = 200)
    void p2EnderIoMaskSidedBytesSideKeysAndArchitectureMatchMatrixAndCloseInFour(@ForAll boolean vertical,
        @ForAll @IntRange(min = 0, max = 255) int rawMask, @ForAll @IntRange(min = 0, max = 5) int dirA,
        @ForAll @IntRange(min = 0, max = 5) int dirB, @ForAll @IntRange(min = 0, max = 5) int archSide,
        @ForAll @IntRange(min = 0, max = 3) int archTurn) throws IOException {
        CutTransforms.Transform pose = vertical ? STEP_V : STEP_H;

        // 1. Direction bitmask consistency with pose.direction()
        int expectedMask = rawMask & ~63;
        for (int side = 0; side < 6; side++) {
            if ((rawMask & (1 << side)) != 0) expectedMask |= 1 << pose.direction(side);
        }
        assertEquals(expectedMask, HologramBlockTransformAdapters.mask(rawMask, vertical));

        // 2. EnderIO conduit NBT consistency & 4-step closure
        NBTTagCompound eio = new NBTTagCompound();
        NBTTagList conduits = new NBTTagList();
        NBTTagCompound root = new NBTTagCompound();
        root.setString("conduitType", "crazypants.enderio.conduit.item.ItemConduit");
        NBTTagCompound body = new NBTTagCompound();
        body.setIntArray("connections", new int[] { dirA, dirB });
        body.setIntArray("externalConnections", new int[] { dirB });
        body.setByteArray("conModes", new byte[] { 1, 2, 3, 4, 5, 6 });
        body.setByteArray("forcedConnections", new byte[] { 10, 20, 30, 40, 50, 60 });
        for (int i = 0; i < ENDER_IO_SIDE_PREFIXES.length; i++) {
            int side = (dirA + i) % 6;
            body.setInteger(
                ENDER_IO_SIDE_PREFIXES[i] + ForgeDirection.getOrientation(side)
                    .name(),
                i + 1);
        }
        root.setTag("conduit", body);
        conduits.appendTag(root);
        eio.setTag("conduits", conduits);

        NBTTagCompound eioTurned = (NBTTagCompound) eio.copy();
        HologramBlockTransformAdapters.enderIo(eioTurned, vertical);
        NBTTagCompound turnedBody = eioTurned.getTagList("conduits", 10)
            .getCompoundTagAt(0)
            .getCompoundTag("conduit");
        assertArrayEquals(
            new int[] { pose.direction(dirA), pose.direction(dirB) },
            turnedBody.getIntArray("connections"));
        assertArrayEquals(new int[] { pose.direction(dirB) }, turnedBody.getIntArray("externalConnections"));
        byte[] turnedModes = turnedBody.getByteArray("conModes");
        for (int side = 0; side < 6; side++) {
            assertEquals((byte) (side + 1), turnedModes[pose.direction(side)]);
        }
        for (int i = 0; i < ENDER_IO_SIDE_PREFIXES.length; i++) {
            int side = (dirA + i) % 6;
            int next = pose.direction(side);
            assertEquals(
                i + 1,
                turnedBody.getInteger(
                    ENDER_IO_SIDE_PREFIXES[i] + ForgeDirection.getOrientation(next)
                        .name()));
        }
        NBTTagCompound eioCycle = (NBTTagCompound) eio.copy();
        for (int i = 0; i < 4; i++) HologramBlockTransformAdapters.enderIo(eioCycle, vertical);
        assertEquals(eio, eioCycle, "4 single-step EnderIO rotations must restore original NBT");

        // 3. ArchitectureCraft side/turn basis consistency & 4-step closure
        NBTTagCompound arch = new NBTTagCompound();
        arch.setByte("side", (byte) archSide);
        arch.setByte("turn", (byte) archTurn);
        NBTTagCompound archTurned = (NBTTagCompound) arch.copy();
        HologramBlockTransformAdapters.architecture(archTurned, vertical);
        int[] origBasis = HologramBlockTransformAdapters.architectureBasis(archSide, archTurn);
        int[] expectedBasis = { pose.direction(origBasis[0]), pose.direction(origBasis[1]),
            pose.direction(origBasis[2]) };
        int[] actualBasis = HologramBlockTransformAdapters
            .architectureBasis(archTurned.getByte("side"), archTurned.getByte("turn"));
        assertArrayEquals(expectedBasis, actualBasis, "ArchitectureCraft basis must match matrix direction");
        NBTTagCompound archCycle = (NBTTagCompound) arch.copy();
        for (int i = 0; i < 4; i++) HologramBlockTransformAdapters.architecture(archCycle, vertical);
        assertEquals(arch, archCycle, "4 single-step ArchitectureCraft rotations must restore original NBT");
    }

    // ==================== P3: Vanilla Metadata Closure & Dual-Track Consistency ====================

    @Property(tries = 200)
    void p3VanillaMetadataHorizontalClosureAndComposition(@ForAll("allVanillaCases") VanillaCase vc,
        @ForAll @IntRange(min = 0, max = 3) int steps) {
        // 4 horizontal 90-degree turns must return to original metadata on both tracks.
        int mPlacement = vc.meta;
        CutTransforms.State sApply = new CutTransforms.State(vc.block, vc.meta, null, 0, 0, 0, 0, 0, 0);
        for (int i = 0; i < 4; i++) {
            mPlacement = HologramCutTransformMetadata.placementMetadata(vc.block, vc.id, mPlacement, STEP_H);
            assertTrue(mPlacement >= 0, "Horizontal turn must stay representable for " + vc);
            HologramCutTransformMetadata.apply(sApply, STEP_H);
        }
        assertEquals(vc.meta, mPlacement, "placementMetadata 4x horizontal must close for " + vc);
        assertEquals(vc.meta, sApply.metadata, "apply 4x horizontal must close for " + vc);

        // Single-step iterated `steps` times must equal direct Transform(steps, 0, 0, 0) on both tracks.
        int iteratedPlacement = vc.meta;
        CutTransforms.State iteratedApply = new CutTransforms.State(vc.block, vc.meta, null, 0, 0, 0, 0, 0, 0);
        for (int i = 0; i < steps; i++) {
            iteratedPlacement = HologramCutTransformMetadata
                .placementMetadata(vc.block, vc.id, iteratedPlacement, STEP_H);
            HologramCutTransformMetadata.apply(iteratedApply, STEP_H);
        }
        CutTransforms.Transform direct = new CutTransforms.Transform(steps, 0, 0, 0);
        int directPlacement = HologramCutTransformMetadata.placementMetadata(vc.block, vc.id, vc.meta, direct);
        CutTransforms.State directApply = new CutTransforms.State(vc.block, vc.meta, null, 0, 0, 0, 0, 0, 0);
        HologramCutTransformMetadata.apply(directApply, direct);

        assertEquals(directPlacement, iteratedPlacement, "placementMetadata single-step vs composed for " + vc);
        assertEquals(directApply.metadata, iteratedApply.metadata, "apply single-step vs composed for " + vc);
        assertEquals(directPlacement, directApply.metadata, "placementMetadata vs apply dual-track for " + vc);
    }

    @Property(tries = 200)
    void p3VanillaMetadataDualTrackConsistencyAcrossAllRepresentablePoses(@ForAll("allVanillaCases") VanillaCase vc,
        @ForAll("transforms") CutTransforms.Transform pose) {
        int pinned = HologramCutTransformMetadata.placementMetadata(vc.block, vc.id, vc.meta, pose);
        if (pinned >= 0) {
            CutTransforms.State state = new CutTransforms.State(vc.block, vc.meta, null, 0, 0, 0, 0, 0, 0);
            HologramCutTransformMetadata.apply(state, pose);
            assertEquals(
                pinned,
                state.metadata,
                "placementMetadata() and apply() must agree on representable pose for " + vc);
        }
    }

    @Property(tries = 200)
    void p3VanillaFull3dMetadataClosureAndComposition(@ForAll("full3dVanillaCases") VanillaCase vc,
        @ForAll("transforms") CutTransforms.Transform t1, @ForAll("transforms") CutTransforms.Transform t2) {
        // 4-step closure on X, Y, Z axes.
        for (CutTransforms.Transform step : new CutTransforms.Transform[] { STEP_H, STEP_V, STEP_Z }) {
            int m = vc.meta;
            for (int i = 0; i < 4; i++) {
                m = HologramCutTransformMetadata.placementMetadata(vc.block, vc.id, m, step);
                assertTrue(m >= 0, "3D block must stay representable under quarter turn for " + vc);
            }
            assertEquals(vc.meta, m, "4x quarter turn must close for 3D block " + vc);
        }
        // Composition consistency: T2(T1(meta)) == (T2*T1)(meta).
        int m1 = HologramCutTransformMetadata.placementMetadata(vc.block, vc.id, vc.meta, t1);
        int m21 = HologramCutTransformMetadata.placementMetadata(vc.block, vc.id, m1, t2);
        CutTransforms.Transform composed = compose(t2, t1);
        int mComposed = HologramCutTransformMetadata.placementMetadata(vc.block, vc.id, vc.meta, composed);
        assertEquals(mComposed, m21, "Composed 3D metadata transform must match sequential application for " + vc);
    }

    // ==================== P4: HologramVirtualTransform vs CutTransforms Consistency ====================

    @Property(tries = 200)
    void p4VirtualTransformMatchesCutTransformsAndClosesInFour(@ForAll boolean vertical,
        @ForAll @IntRange(min = -500, max = 500) int x, @ForAll @IntRange(min = -500, max = 500) int y,
        @ForAll @IntRange(min = -500, max = 500) int z, @ForAll @IntRange(min = 0, max = 5) int face,
        @ForAll("extendedFacings") ExtendedFacing facing) {
        CutTransforms.Transform pose = vertical ? STEP_V : STEP_H;

        assertArrayEquals(
            pose.vector(x, y, z),
            HologramVirtualTransform.turn(x, y, z, vertical),
            "Virtual turn() must match CutTransforms.vector()");
        assertEquals(
            pose.direction(face),
            HologramVirtualTransform.front(face, vertical),
            "Virtual front() must match CutTransforms.direction()");

        ExtendedFacing rotated = HologramVirtualTransform.alignment(facing, vertical);
        assertEquals(
            pose.direction(
                facing.getDirection()
                    .ordinal()),
            rotated.getDirection()
                .ordinal(),
            "Alignment direction must match pose.direction");
        assertEquals(
            pose.direction(
                facing.getRelativeLeftInWorld()
                    .ordinal()),
            rotated.getRelativeLeftInWorld()
                .ordinal(),
            "Alignment relativeLeft must match pose.direction");
        assertEquals(
            pose.direction(
                facing.getRelativeDownInWorld()
                    .ordinal()),
            rotated.getRelativeDownInWorld()
                .ordinal(),
            "Alignment relativeDown must match pose.direction");
        assertEquals(facing.getFlip(), rotated.getFlip(), "Proper quarter turn must preserve flip");

        int[] v = { x, y, z };
        int f = face;
        ExtendedFacing ef = facing;
        for (int i = 0; i < 4; i++) {
            v = HologramVirtualTransform.turn(v[0], v[1], v[2], vertical);
            f = HologramVirtualTransform.front(f, vertical);
            ef = HologramVirtualTransform.alignment(ef, vertical);
        }
        assertArrayEquals(new int[] { x, y, z }, v, "4 virtual turns must restore coordinates");
        assertEquals(face, f, "4 virtual front() turns must restore face");
        assertEquals(facing, ef, "4 virtual alignment() turns must restore ExtendedFacing");
    }

    // ==================== P5: Horizontal Mirror D4 & Non-Full-3D Composition/Inverse Laws ====================

    @Provide
    Arbitrary<CutTransforms.Transform> horizontalD4Transforms() {
        return Combinators.combine(
            Arbitraries.integers()
                .between(0, 3),
            Arbitraries.of(0, 1, 4, 5))
            .as((rot, mirror) -> new CutTransforms.Transform(rot, 0, 0, mirror));
    }

    @Provide
    Arbitrary<Integer> hopperMetas() {
        return Arbitraries.of(0, 2, 3, 4, 5, 8, 10, 11, 12, 13);
    }

    @Property(tries = 200)
    void p5HorizontalMirrorCompositionAndInverseAcrossVanillaCases(@ForAll("allVanillaCases") VanillaCase vc,
        @ForAll("horizontalD4Transforms") CutTransforms.Transform t1,
        @ForAll("horizontalD4Transforms") CutTransforms.Transform t2) {
        CutTransforms.Transform composed = compose(t2, t1);
        CutTransforms.Transform inv1 = inverseOf(t1);

        int m1 = HologramCutTransformMetadata.placementMetadata(vc.block, vc.id, vc.meta, t1);
        assertTrue(m1 >= 0, "Horizontal D4 transform must stay representable for " + vc);
        int m21 = HologramCutTransformMetadata.placementMetadata(vc.block, vc.id, m1, t2);
        assertTrue(m21 >= 0, "Second horizontal D4 transform must stay representable for " + vc);
        int mComposed = HologramCutTransformMetadata.placementMetadata(vc.block, vc.id, vc.meta, composed);
        assertEquals(
            mComposed,
            m21,
            "Horizontal mirror/rotation composition must match sequential application for " + vc);

        int mBack = HologramCutTransformMetadata.placementMetadata(vc.block, vc.id, m1, inv1);
        assertEquals(vc.meta, mBack, "Horizontal D4 inverse must restore metadata for " + vc);

        // Verify apply() track agrees on sequential, composed, and inverse transforms.
        CutTransforms.State seqState = new CutTransforms.State(vc.block, vc.meta, null, 0, 0, 0, 0, 0, 0);
        assertTrue(HologramCutTransformMetadata.apply(seqState, t1));
        assertEquals(m1, seqState.metadata);
        assertTrue(HologramCutTransformMetadata.apply(seqState, t2));
        assertEquals(m21, seqState.metadata);

        CutTransforms.State invState = new CutTransforms.State(vc.block, m1, null, 0, 0, 0, 0, 0, 0);
        assertTrue(HologramCutTransformMetadata.apply(invState, inv1));
        assertEquals(vc.meta, invState.metadata);
    }

    @Property(tries = 200)
    void p5HopperNonFull3dCompositionAndInverseWhenIntermediateAndFinalLegal(@ForAll("hopperMetas") int meta,
        @ForAll("transforms") CutTransforms.Transform t1, @ForAll("transforms") CutTransforms.Transform t2) {
        int m1 = HologramCutTransformMetadata.placementMetadata(Blocks.hopper, "minecraft:hopper", meta, t1);
        if (m1 < 0) return;

        assertTrue((m1 & 7) != 1, "Legal intermediate hopper state must never point UP");
        CutTransforms.Transform inv1 = inverseOf(t1);
        int mBack = HologramCutTransformMetadata.placementMetadata(Blocks.hopper, "minecraft:hopper", m1, inv1);
        assertEquals(meta, mBack, "Inverse of legal hopper transform must restore original metadata");

        int m21 = HologramCutTransformMetadata.placementMetadata(Blocks.hopper, "minecraft:hopper", m1, t2);
        CutTransforms.Transform composed = compose(t2, t1);
        int mComposed = HologramCutTransformMetadata
            .placementMetadata(Blocks.hopper, "minecraft:hopper", meta, composed);
        if (m21 >= 0 || mComposed >= 0) {
            assertEquals(
                mComposed,
                m21,
                "When intermediate and final hopper states are legal, T2(T1(meta)) must equal (T2*T1)(meta)");
            assertTrue((m21 & 7) != 1, "Legal final hopper state must never point UP");
        }
    }

    @Property(tries = 200)
    void p5EnderStorageNonFull3dCompositionAndInverseOnHorizontalD4(@ForAll @IntRange(min = 0, max = 3) int rot,
        @ForAll @IntRange(min = 0, max = 4095) int freq, @ForAll @IntRange(min = 0, max = 1) int ir,
        @ForAll("horizontalD4Transforms") CutTransforms.Transform t1,
        @ForAll("horizontalD4Transforms") CutTransforms.Transform t2) throws IOException {
        NBTTagCompound original = new NBTTagCompound();
        original.setString("id", "Ender Tank");
        original.setInteger("freq", freq);
        original.setString("owner", "global");
        original.setByte("rot", (byte) rot);
        original.setByte("ir", (byte) ir);

        NBTTagCompound sequential = (NBTTagCompound) original.copy();
        HologramBlockTransformAdapters.enderStorage(sequential, t1);
        HologramBlockTransformAdapters.enderStorage(sequential, t2);

        NBTTagCompound direct = (NBTTagCompound) original.copy();
        HologramBlockTransformAdapters.enderStorage(direct, compose(t2, t1));
        assertEquals(direct, sequential, "EnderStorage horizontal D4 composition must match sequential application");

        NBTTagCompound roundTrip = (NBTTagCompound) original.copy();
        HologramBlockTransformAdapters.enderStorage(roundTrip, t1);
        HologramBlockTransformAdapters.enderStorage(roundTrip, inverseOf(t1));
        assertEquals(original, roundTrip, "EnderStorage horizontal D4 inverse must restore exact NBT");
    }

    @Property(tries = 200)
    void p5EnderStorageGeneral3dCompositionWhenLegalAndVerticalRejectWithoutMutation(
        @ForAll @IntRange(min = 0, max = 3) int rot, @ForAll("transforms") CutTransforms.Transform t1,
        @ForAll("transforms") CutTransforms.Transform t2) throws IOException {
        NBTTagCompound tag = new NBTTagCompound();
        tag.setString("id", "Ender Chest");
        tag.setByte("rot", (byte) rot);

        if (t1.direction(1) != 1) {
            assertThrows(IOException.class, () -> HologramBlockTransformAdapters.enderStorage(tag, t1));
            assertEquals(
                rot,
                tag.getByte("rot") & 0xFF,
                "Rejected vertical EnderStorage transform must not mutate rot");
            return;
        }

        NBTTagCompound mid = (NBTTagCompound) tag.copy();
        HologramBlockTransformAdapters.enderStorage(mid, t1);
        NBTTagCompound restored = (NBTTagCompound) mid.copy();
        HologramBlockTransformAdapters.enderStorage(restored, inverseOf(t1));
        assertEquals(rot, restored.getByte("rot") & 0xFF, "Inverse of legal EnderStorage transform must restore rot");

        if (t2.direction(1) == 1) {
            NBTTagCompound seq = (NBTTagCompound) mid.copy();
            HologramBlockTransformAdapters.enderStorage(seq, t2);
            NBTTagCompound composed = (NBTTagCompound) tag.copy();
            HologramBlockTransformAdapters.enderStorage(composed, compose(t2, t1));
            assertEquals(
                composed.getByte("rot") & 0xFF,
                seq.getByte("rot") & 0xFF,
                "Legal EnderStorage sequential transform must equal composed transform");
        }
    }
}
