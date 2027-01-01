// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.

package com.miaokatze.gtmb.hologram;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;

import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.constraints.IntRange;
import net.minecraft.nbt.NBTTagCompound;

import org.junit.jupiter.api.Test;

import com.miaokatze.gtmb.hologram.HologramOrderCenter.Command;
import com.miaokatze.gtmb.hologram.HologramOrderCenter.Request;

import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;

class HologramOrderCenterTest {

    @Property(tries = 100)
    void mergedHistoryIsUniqueAndPrefersOwnContext(@ForAll @IntRange(min = 0, max = 198) int count) {
        List<NBTTagCompound> mine = new ArrayList<>(), shared = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            NBTTagCompound row = new NBTTagCompound();
            row.setLong("created", i);
            row.setString("orderId", new UUID(1L, i).toString());
            shared.add(row);
            if ((i & 1) == 0) mine.add((NBTTagCompound) row.copy());
        }
        Collections.reverse(shared);
        List<NBTTagCompound> history = HologramOrderCenter.recent(mine, shared);
        assertEquals(Math.min(count, 99), history.size());
        for (int i = 0; i < history.size(); i++) {
            int created = count - 1 - i;
            assertEquals(
                created,
                history.get(i)
                    .getLong("created"));
            if ((created & 1) == 0) assertSame(mine.get(created / 2), history.get(i));
        }
    }

    @Test
    void orderWireHasNoWorldOrPlayerPayload() {
        for (Command op : Command.values()) {
            Request request = new Request();
            request.command = op;
            request.session = 37L;
            if (op != Command.OPEN && op != Command.CLOSE && op != Command.COLLAPSE)
                request.order = new UUID(Long.MIN_VALUE, 17L);
            if (op == Command.ACK) request.token = new UUID(83L, Long.MAX_VALUE);
            ByteBuf buffer = Unpooled.buffer();
            try {
                request.toBytes(buffer);
                assertEquals(request.token != null ? 41 : request.order != null ? 25 : 9, buffer.readableBytes());
                Request received = new Request();
                received.fromBytes(buffer.duplicate());
                assertEquals(op, received.command);
                assertEquals(request.order, received.order);
                assertEquals(request.session, received.session);
                assertEquals(request.token, received.token);
                assertThrows(
                    IndexOutOfBoundsException.class,
                    () -> new Request().fromBytes(buffer.slice(0, buffer.readableBytes() - 1)));
                buffer.writeByte(0);
                assertThrows(IllegalArgumentException.class, () -> new Request().fromBytes(buffer.duplicate()));
            } finally {
                buffer.release();
            }
        }
    }
}
