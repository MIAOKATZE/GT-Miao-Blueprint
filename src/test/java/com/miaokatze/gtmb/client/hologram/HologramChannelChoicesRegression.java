// SPDX-License-Identifier: LicenseRef-MIAOKATZE-BSD-3-Clause-Additional-Terms
// See LICENSE in the project root for all seven terms.

package com.miaokatze.gtmb.client.hologram;

import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;

import com.miaokatze.gtmb.testutil.SimpleAssert;

public final class HologramChannelChoicesRegression {

    private HologramChannelChoicesRegression() {}

    public static void run() {
        // The main signal in Build has no inheritance entry. Replace can inherit even the main signal.
        NBTTagCompound main = channel(false, 3, 3, 7, 12);
        SimpleAssert.eq(0, HologramChannelChoices.selected(main), "default main signal is selected");
        SimpleAssert.eq(1, HologramChannelChoices.step(main, 1), "step follows declared order");

        NBTTagCompound cap = channel(true, 7, 3, 7, 12);
        SimpleAssert.eq(-1, HologramChannelChoices.step(cap, -1), "never guess a structure-defined default");
        cap.setString("kind", "material");
        for (boolean explicit : new boolean[] { false, true }) {
            cap.setBoolean("explicit", explicit);
            SimpleAssert.eq(explicit ? 2 : 0, HologramChannelChoices.selected(cap), "selection follows inheritance");
            SimpleAssert.eq(1, HologramChannelChoices.step(cap, -1), "decrease from the effective tier");
            SimpleAssert.eq(3, HologramChannelChoices.step(cap, 1), "increase from the effective tier");
        }
        cap.setInteger("current", 3);
        SimpleAssert.eq(-1, HologramChannelChoices.step(cap, -1), "never remove a channel by stepping");
        cap.setInteger("current", 65536);
        SimpleAssert.eq(-1, HologramChannelChoices.selected(cap), "out-of-list positive integer remains custom");
        SimpleAssert.eq(-1, HologramChannelChoices.step(cap, 1), "custom value has no known successor");
        SimpleAssert.eq(-1, HologramChannelChoices.step(channel(true, 1), 1), "no fabricated options");

        // A sorted hatch row carries the original candidate indices, including index zero.
        NBTTagCompound hatch = channel(false, 0, 2, 0, 1);
        SimpleAssert.eq(1, HologramChannelChoices.selected(hatch), "hatch index zero is a real choice");
        SimpleAssert.eq(2, HologramChannelChoices.step(hatch, 1), "follow sorted hatch tiers");

        NBTTagCompound config = new NBTTagCompound();
        NBTTagCompound channels = new NBTTagCompound();
        channels.setInteger("dynamic_branch", 47);
        config.setTag("channels", channels);
        HologramChannelChoices.specify(config, "main", 8);
        HologramChannelChoices.specify(config, "coil", 5);
        SimpleAssert.eq(8, config.getInteger("main"), "main signal is a separate field");
        SimpleAssert.that(config.getBoolean("mainExplicit"), "custom main signal marked explicit");
        SimpleAssert.that(!channels.hasKey("main"), "no synthetic named main signal");
        SimpleAssert.eq(5, channels.getInteger("coil"), "selected signal updated");
        SimpleAssert.eq(47, channels.getInteger("dynamic_branch"), "unobserved signal retained");
    }

    private static NBTTagCompound channel(boolean inherit, int current, int... values) {
        NBTTagCompound cap = new NBTTagCompound();
        cap.setInteger("current", current);
        NBTTagList options = new NBTTagList();
        if (inherit) options.appendTag(new NBTTagCompound());
        for (int value : values) {
            NBTTagCompound option = new NBTTagCompound();
            option.setBoolean("present", true);
            option.setInteger("value", value);
            options.appendTag(option);
        }
        cap.setTag("options", options);
        return cap;
    }
}
