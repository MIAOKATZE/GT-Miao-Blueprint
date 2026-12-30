// SPDX-License-Identifier: LicenseRef-MIAOKATZE-BSD-3-Clause-Additional-Terms
// See LICENSE in the project root for all seven terms.

package com.miaokatze.gtmb.hologram;

import java.io.IOException;
import java.lang.reflect.Field;
import java.util.Map;

import net.minecraft.block.BlockContainer;
import net.minecraft.block.material.Material;
import net.minecraft.init.Blocks;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.world.World;
import net.minecraft.world.WorldServer;

import com.miaokatze.gtmb.testutil.SimpleAssert;

import cpw.mods.fml.relauncher.ReflectionHelper;

/** Restoration ordering only; real AE data integrity is exercised separately by the opt-in native probe. */
public final class HologramCutTilesRegression {

    private static final String ID = "gtmb_test_world_before_read";

    private HologramCutTilesRegression() {}

    @SuppressWarnings("unchecked")
    public static void run() {
        try {
            Field singleton = TestSupport.field(sun.misc.Unsafe.class, "theUnsafe");
            WorldServer world = (WorldServer) ((sun.misc.Unsafe) singleton.get(null))
                .allocateInstance(WorldServer.class);
            Map<String, Class<?>> types = (Map<String, Class<?>>) ReflectionHelper
                .findField(TileEntity.class, "nameToClassMap", "field_145855_i")
                .get(null);
            Class<?> previous = types.put(ID, WorldReader.class);
            try {
                NBTTagCompound payload = new NBTTagCompound();
                payload.setString("id", ID);
                payload.setInteger("x", -31);
                payload.setInteger("y", 200);
                payload.setInteger("z", 49);
                NBTTagCompound nested = new NBTTagCompound();
                nested.setString("arbitraryOwner", "keep-unrecognized-recipe-and-item-data");
                nested.setIntArray("numbers", new int[] { 7, 31, 513 });
                payload.setTag("unknownNativePayload", nested);
                NBTTagCompound untouched = (NBTTagCompound) payload.copy();
                Factory block = new Factory();
                WorldReader reader = (WorldReader) HologramCutTiles.create(world, block, 11, payload);
                SimpleAssert.that(reader.getWorldObj() == world, "native reader already has the target world");
                SimpleAssert.eq(11, block.metadata, "actual block metadata reaches native factory");
                SimpleAssert.that(reader.sawCoordinates, "native reader sees relocated coordinates before reading");
                SimpleAssert.that(untouched.equals(payload), "native reader cannot mutate the raw entry input");
                SimpleAssert.that(
                    untouched.getCompoundTag("unknownNativePayload")
                        .equals(reader.received),
                    "unrecognized nested payload reaches native reader unchanged");
                WorldReader fallback = (WorldReader) HologramCutTiles.create(world, Blocks.stone, 0, payload);
                SimpleAssert
                    .that(fallback.sawCoordinates, "registered default factory fallback sets world before read");
                WorldReader registered = (WorldReader) HologramCutTiles.create(world, Blocks.chest, 0, payload);
                SimpleAssert.that(
                    registered.sawCoordinates,
                    "native registry class remains authoritative when block factory returns another class");
                payload.setString("id", ID + "_unregistered");
                boolean rejected = false;
                try {
                    HologramCutTiles.create(world, block, 0, payload);
                } catch (IOException expected) {
                    rejected = true;
                }
                SimpleAssert.that(rejected, "missing registered native tile retains the transaction");
            } finally {
                if (previous == null) types.remove(ID);
                else types.put(ID, previous);
            }
        } catch (Exception failure) {
            throw new AssertionError("cut native tile restoration ordering", failure);
        }
    }

    public static final class WorldReader extends TileEntity {

        boolean sawCoordinates;
        NBTTagCompound received;

        @Override
        public void readFromNBT(NBTTagCompound tag) {
            if (getWorldObj() == null) throw new IllegalStateException("world required while reading recipe");
            sawCoordinates = xCoord == -31 && yCoord == 200 && zCoord == 49;
            received = (NBTTagCompound) tag.getCompoundTag("unknownNativePayload")
                .copy();
            tag.getCompoundTag("unknownNativePayload")
                .removeTag("arbitraryOwner");
            super.readFromNBT(tag);
        }
    }

    private static final class Factory extends BlockContainer {

        int metadata;

        Factory() {
            super(Material.rock);
        }

        @Override
        public TileEntity createNewTileEntity(World world, int meta) {
            metadata = meta;
            return new WorldReader();
        }
    }
}
