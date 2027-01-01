// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.

package com.miaokatze.gtmb.hologram;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.UUID;

import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.constraints.IntRange;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;

class HologramAeOrderPropertyTest {

    @Property(tries = 96)
    void onlyAnExactRetryOnTheOriginalNetworkReopensAnOrder(@ForAll long station, @ForAll long operation,
        @ForAll boolean identified) {
        String terminal = Long.toString(station);
        String network = identified ? "37_" + terminal : "";
        String request = new UUID(0, operation).toString();
        var previous = new NBTTagCompound();
        previous.setString("network", network);
        if (!identified) previous.setString("terminal", terminal);
        previous.setString("request", request);
        assertTrue(HologramAeCraftingOrders.repeated(previous, request, network, terminal));
        assertFalse(HologramAeCraftingOrders.repeated(previous, "", network, terminal));
        assertFalse(HologramAeCraftingOrders.repeated(previous, new UUID(1, operation).toString(), network, terminal));
        assertFalse(HologramAeCraftingOrders.repeated(previous, request, "38_" + terminal, Long.toString(~station)));
        assertFalse(HologramAeCraftingOrders.repeated(previous, request, "", ""));
    }

    @Property(tries = 96)
    void everyAcceptedRowSettlesOnceRegardlessOfReceiptOrder(@ForAll @IntRange(min = 1, max = 24) int size,
        @ForAll int cancellations, @ForAll int rotation) {
        var order = new NBTTagCompound();
        var rows = new NBTTagList();
        order.setTag("rows", rows);
        for (int i = 0; i < size; i++) {
            var row = new NBTTagCompound();
            row.setString("state", "planning");
            rows.appendTag(row);
            assertEquals(i, HologramAeOrderRows.next(rows));
            HologramAeOrderRows.arm(row);
            assertThrows(IllegalStateException.class, () -> HologramAeOrderRows.arm(row));
            row.setString("state", "crafting");
        }
        int completed = 0;
        for (int i = 0; i < size; i++) {
            int index = (i + Math.floorMod(rotation, size)) % size;
            var row = rows.getCompoundTagAt(index);
            boolean success = (cancellations & (1 << index)) == 0;
            String token = row.getString("token");
            assertFalse(HologramAeOrderRows.settle(row, "stale", success));
            assertTrue(HologramAeOrderRows.settle(row, token, success));
            assertFalse(HologramAeOrderRows.settle(row, token, !success));
            if (success) completed++;
            HologramAeOrderRows.summarize(order);
            assertEquals(-1, HologramAeOrderRows.next(rows));
            assertEquals(i + 1 < size, order.getBoolean("active"));
            assertEquals(completed * 100L, order.getLong("done"));
            assertEquals(size * 100L, order.getLong("total"));
        }
        assertEquals(completed == size ? "complete" : "cancelled", order.getString("state"));
    }
}
