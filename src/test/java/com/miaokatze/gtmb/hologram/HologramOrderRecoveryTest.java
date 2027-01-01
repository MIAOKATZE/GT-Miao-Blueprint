// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.

package com.miaokatze.gtmb.hologram;

import static org.junit.jupiter.api.Assertions.*;

import java.util.UUID;

import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.minecraft.nbt.NBTTagCompound;

class HologramOrderRecoveryTest {

    @Property(tries = 48)
    void aLockedReturnRequiresThisDimensionAndTheLatestReceipt(@ForAll int dimension, @ForAll long random) {
        var context = new NBTTagCompound();
        context.setInteger("dimension", dimension);
        context.setDouble("px", 17);
        context.setDouble("py", 70);
        context.setDouble("pz", -24);
        context.setFloat("yaw", 90);
        context.setFloat("pitch", 0);
        assertTrue(HologramOrderRecovery.hasReturnPoint(context));
        for (Object key : context.func_150296_c()) {
            var partial = (NBTTagCompound) context.copy();
            partial.removeTag((String) key);
            assertFalse(HologramOrderRecovery.hasReturnPoint(partial));
        }
        String token = new UUID(random, 0).toString();
        var snapshot = new NBTTagCompound();
        snapshot.setBoolean("locked", true);
        context.setTag("snapshot", snapshot);
        context.setString("resumeToken", token);
        assertTrue(HologramOrderRecovery.matches(context, token, dimension));
        assertFalse(HologramOrderRecovery.matches(context, token, ~dimension));
        assertFalse(HologramOrderRecovery.matches(context, new UUID(random, 1).toString(), dimension));
        snapshot.setBoolean("locked", false);
        assertTrue(HologramOrderRecovery.matches(context, token, ~dimension));
        context.removeTag("resumeToken");
        assertFalse(HologramOrderRecovery.matches(context, "", dimension));
    }
}
