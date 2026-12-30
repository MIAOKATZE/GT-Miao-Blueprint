// SPDX-License-Identifier: LicenseRef-MIAOKATZE-BSD-3-Clause-Additional-Terms
// See LICENSE in the project root for all seven terms.

package com.miaokatze.gtmb.hologram;

import java.io.IOException;
import java.util.Arrays;
import java.util.function.Predicate;

import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraftforge.common.util.ForgeDirection;

import com.miaokatze.gtmb.api.CutTransforms;

/**
 * Initial schema audits: GT5U .205 / AE2 1080 / EIO 2.10.48 / FMP 1.7.16. Current selected fields and source
 * boundaries: plan/workflow/core-followup-schema-matrix.md.
 */
final class HologramBlockTransformAdapters {

    private interface TurnAction {

        void turn(HologramBlockTransforms.Data data, boolean vertical) throws IOException;
    }

    private HologramBlockTransformAdapters() {}

    static void register() {
        add(
            d -> d.type("com.miaokatze.gtswn.common.block.BlockNetworkQuantumNode")
                || d.id("gtswn.network_quantum_node"),
            (d, v) -> {
                if (d.tile == null) return;
                if (d.tile.hasKey("gtmb.quantumSides", 3))
                    d.tile.setInteger("gtmb.quantumSides", mask(d.tile.getInteger("gtmb.quantumSides"), v));
                if (d.tile.hasKey("partContainer", 10)) ae(d.tile.getCompoundTag("partContainer"), v);
            });
        add(d -> d.type("gregtech.") || d.id("BaseMetaTileEntity") || d.id("BaseMetaPipeEntity"), (d, v) -> {
            gregtech(d.tile, v);
            // Item NBT uses CoverableTileEntity.writeCoverNBT(isDrop=true), the same cover/strong schema.
            gregtech(d.item, v);
        });
        add(d -> d.type("appeng."), (d, v) -> {
            ae(d.tile, v);
            if (d.block != null) {
                String type = d.block.getClass()
                    .getName();
                if ("appeng.block.solids.BlockQuartzPillar".equals(type)
                    || "appeng.block.misc.BlockQuartzTorch".equals(type)
                    || "appeng.block.misc.BlockLightDetector".equals(type))
                    d.metadata = HologramCutTransformDirections.step(v)
                        .direction(d.metadata);
            }
        });
        add(d -> d.type("crazypants.enderio.conduit."), (d, v) -> enderIo(d.tile, v));
        add(d -> d.id("savedMultipart") || d.type("codechicken.multipart."), (d, v) -> multipart(d.tile, v));
        add(d -> d.type("gcewing.architecture.common.block.BlockSawbench") || d.id("gcewing.sawbench"), (d, v) -> {
            // PropertyTurn packs NORTH,WEST,SOUTH,EAST in the low two bits;
            // Orient4WaysByState uses that exact index for Trans3.turn.
            if (v) throw new IOException("ArchitectureCraft sawbench supports horizontal rotation only");
            if (d.metadata < 0 || d.metadata > 3) throw new IOException("Invalid ArchitectureCraft sawbench turn");
            d.metadata = (d.metadata + 3) & 3;
        });
        add(
            d -> d.type("gcewing.architecture.common.block.BlockShape") || d.id("gcewing.shape"),
            (d, v) -> architecture(d.tile, v));
        add(
            d -> d.type("com.creativemd.littletiles.") || d.id("LittleTilesTileEntity"),
            HologramBlockTransformLittleTiles::turn);
        add(
            d -> d.type("com.carpentersblocks.") || d.id("TileEntityCarpentersBlock"),
            HologramBlockTransformCarpenters::turn);
        add(
            d -> d.type(HologramEnderStoragePlacement.BLOCK_ENDER_STORAGE)
                || HologramEnderStoragePlacement.isEnderStorageTag(d.tile),
            (d, v) -> enderStorage(d.tile, v));
        HologramCutTransforms.install(new CutTransforms.Adapter() {

            @Override
            public boolean accepts(CutTransforms.State state) {
                return HologramEnderStoragePlacement.isEnderStorageBlock(state.block)
                    || HologramEnderStoragePlacement.isEnderStorageTag(state.tile);
            }

            @Override
            public void transform(CutTransforms.State state, CutTransforms.Transform transform) throws IOException {
                enderStorage(state.tile, transform);
            }
        });
    }

    private static void add(Predicate<HologramBlockTransforms.Data> match, TurnAction action) {
        HologramBlockTransforms.register(new HologramBlockTransforms.Adapter() {

            public boolean accepts(HologramBlockTransforms.Data data) {
                return match.test(data);
            }

            public void turn(HologramBlockTransforms.Data data, boolean vertical) throws IOException {
                action.turn(data, vertical);
            }
        });
    }

    static void gregtech(NBTTagCompound tag, boolean vertical) {
        HologramCutTransformDirections.gt(tag, HologramCutTransformDirections.step(vertical));
    }

    static int mask(int mask, boolean vertical) {
        return HologramCutTransformDirections.mask(mask, HologramCutTransformDirections.step(vertical));
    }

    /** Moves exact, documented numbered/enum side suffixes, retaining each value's NBT type. */
    static void sideKeys(NBTTagCompound tag, String prefix, boolean names, boolean vertical) {
        HologramCutTransformDirections.sideKeys(tag, prefix, names, HologramCutTransformDirections.step(vertical));
    }

    static void ae(NBTTagCompound tag, boolean vertical) throws IOException {
        HologramCutTransformDirections.ae(tag, HologramCutTransformDirections.step(vertical), true);
    }

    static int aeSpin(int side, int spin, boolean vertical) {
        return HologramCutTransformDirections.spin(side, spin, HologramCutTransformDirections.step(vertical));
    }

    static int direction(int x, int y, int z) {
        for (ForgeDirection d : ForgeDirection.VALID_DIRECTIONS)
            if (d.offsetX == x && d.offsetY == y && d.offsetZ == z) return d.ordinal();
        throw new IllegalArgumentException("Not an axis direction");
    }

    static void enderIo(NBTTagCompound tag, boolean vertical) throws IOException {
        if (tag == null) return;
        CutTransforms.Transform pose = HologramCutTransformDirections.step(vertical);
        NBTTagList conduits = tag.getTagList("conduits", 10);
        for (int i = 0; i < conduits.tagCount(); i++) {
            NBTTagCompound root = conduits.getCompoundTagAt(i), body = root.getCompoundTag("conduit");
            if (!root.getString("conduitType")
                .startsWith("crazypants.enderio.conduit."))
                throw new IOException("Unsupported EnderIO conduit: " + root.getString("conduitType"));
            for (String key : new String[] { "connections", "externalConnections" }) if (body.hasKey(key, 11)) {
                int[] dirs = body.getIntArray(key)
                    .clone();
                for (int j = 0; j < dirs.length; j++) dirs[j] = pose.direction(dirs[j]);
                body.setIntArray(key, dirs);
            }
            for (String key : new String[] { "conModes", "forcedConnections", "signalColors", "signalStrengths" })
                HologramCutTransformDirections.bytes(body, key, pose);
            for (String prefix : new String[] { "extRM.", "extSC.", "inSC.", "outSC.", "pRsMode.", "pRsCol.",
                "inFilts.", "outFilts.", "speedUpgrades.", "functionUpgrades.", "inputFilterUpgrades.",
                "outputFilterUpgrades.", "selfFeed.", "roundRobin.", "priority." })
                HologramCutTransformDirections.sideKeys(body, prefix, true, pose);
        }
    }

    static void multipart(NBTTagCompound tag, boolean vertical) throws IOException {
        HologramCutTransformDirections.multipart(tag, HologramCutTransformDirections.step(vertical), true);
    }

    static void architecture(NBTTagCompound tag, boolean vertical) throws IOException {
        if (tag == null) return;
        CutTransforms.Transform pose = HologramCutTransformDirections.step(vertical);
        int side = tag.getByte("side"), turn = tag.getByte("turn");
        if (side < 0 || side > 5 || turn < 0 || turn > 3) throw new IOException("Invalid ArchitectureCraft side/turn");
        int[] original = architectureBasis(side, turn), wanted = original.clone();
        for (int i = 0; i < 3; i++) wanted[i] = pose.direction(original[i]);
        for (int s = 0; s < 6; s++) for (int t = 0; t < 4; t++) if (Arrays.equals(architectureBasis(s, t), wanted)) {
            tag.setByte("side", (byte) s);
            tag.setByte("turn", (byte) t);
            // TileShape.disabledConnections is LOCAL space; side/turn already moves that basis.
            return;
        }
        throw new IOException("ArchitectureCraft rotation has no side/turn representation");
    }

    static int[] architectureBasis(int side, int turn) {
        // Exact integer columns of ArchitectureCraft Matrix3.sideRotations * Matrix3.turnRotations.
        int[] x = { 5, 5, 5, 4, 2, 3 }, y = { 1, 0, 3, 2, 5, 4 }, z = { 3, 2, 0, 0, 0, 0 };
        int xx = x[side], zz = z[side];
        for (int i = 0; i < turn; i++) {
            int oldX = xx;
            xx = zz ^ 1;
            zz = oldX;
        }
        return new int[] { xx, y[side], zz };
    }

    /** EnderStorage rot encoding: 0=SOUTH(3), 1=WEST(4), 2=NORTH(2), 3=EAST(5). */
    private static final int[] ENDER_STORAGE_ROT_TO_DIR = { ForgeDirection.SOUTH.ordinal(),
        ForgeDirection.WEST.ordinal(), ForgeDirection.NORTH.ordinal(), ForgeDirection.EAST.ordinal() };

    static void enderStorage(NBTTagCompound tag, boolean vertical) throws IOException {
        enderStorage(tag, HologramCutTransformDirections.step(vertical));
    }

    /** Closed horizontal D4 mapping for EnderStorage rot (0=S/1=W/2=N/3=E); vertical rotations/mirrors throw. */
    static void enderStorage(NBTTagCompound tag, CutTransforms.Transform pose) throws IOException {
        if (pose == null) throw new IOException("EnderStorage transform is required");
        if (pose.direction(ForgeDirection.UP.ordinal()) != ForgeDirection.UP.ordinal()
            || pose.direction(ForgeDirection.DOWN.ordinal()) != ForgeDirection.DOWN.ordinal()) {
            throw new IOException("EnderStorage supports horizontal D4 transforms only");
        }
        if (tag == null || !tag.hasKey("rot")) return;
        if (!tag.hasKey("rot", 99)) throw new IOException("Invalid EnderStorage rot tag type");
        int rot = tag.getInteger("rot");
        if (rot < 0 || rot > 3) throw new IOException("Invalid EnderStorage rot: " + rot);
        int nextDir = pose.direction(ENDER_STORAGE_ROT_TO_DIR[rot]);
        int nextRot;
        if (nextDir == ForgeDirection.SOUTH.ordinal()) nextRot = 0;
        else if (nextDir == ForgeDirection.WEST.ordinal()) nextRot = 1;
        else if (nextDir == ForgeDirection.NORTH.ordinal()) nextRot = 2;
        else if (nextDir == ForgeDirection.EAST.ordinal()) nextRot = 3;
        else throw new IOException("EnderStorage supports horizontal D4 transforms only");
        tag.setByte("rot", (byte) nextRot);
    }
}
