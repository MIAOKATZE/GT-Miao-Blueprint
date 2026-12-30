// SPDX-License-Identifier: LicenseRef-MIAOKATZE-BSD-3-Clause-Additional-Terms
// See LICENSE in the project root for all seven terms.

package com.miaokatze.gtmb.common.util;

import java.util.List;

import net.minecraft.item.ItemStack;
import net.minecraft.util.StatCollector;

import com.gtnewhorizon.structurelib.alignment.constructable.ChannelDataAccessor;
import com.miaokatze.gtmb.hologram.HologramLocalControllerCapture;
import com.miaokatze.miaokatzecore.api.tooltip.component.NativeTooltipPage;
import com.miaokatze.miaokatzecore.api.tooltip.component.TooltipCatalog;

/** Reviewed three-tier item descriptions; presentation state belongs to Core, channel values to the stack. */
public final class BlueprintNativeTooltip {

    private static final TooltipCatalog PAGES = new TooltipCatalog("gtmb");

    private BlueprintNativeTooltip() {}

    public static void projector(ItemStack stack, List<String> lines) {
        append(stack, lines, "gtmb:neko_hologram_projector@0");
    }

    public static void voucher(ItemStack stack, List<String> lines) {
        append(stack, lines, "gtmb:decoration_voucher@0");
    }

    private static void append(ItemStack stack, List<String> lines, String id) {
        PAGES.page(stack, StatCollector.translateToLocal("gtmb.tooltip.authored_locale"), id, (block, page) -> {
            String type = block.get("type")
                .getAsString();
            if ("channels".equals(type)) channels(page, stack);
            else if ("link".equals(type)) website(
                page,
                block.has("qr") && block.get("qr")
                    .getAsBoolean());
            else throw new IllegalArgumentException("Unknown blueprint binding: " + type);
        })
            .appendTo(stack, lines);
    }

    private static void channels(NativeTooltipPage page, ItemStack stack) {
        int main = HologramLocalControllerCapture.defaultMainSignal(stack);
        page.line("§7" + StatCollector.translateToLocal("gtmb.hologram.main") + ": §f" + main + "§r");
        ChannelDataAccessor.iterateChannelData(stack)
            .limit(8)
            .forEach(entry -> page.line("§7" + entry.getKey() + ": §f" + entry.getValue() + "§r"));
    }

    private static void website(NativeTooltipPage page, boolean qr) {
        String prefix = StatCollector.translateToLocal("gtmb.tooltip.native.website");
        if (qr) page.qr(prefix, BlueprintWebsite.URL);
        else page.line(prefix + BlueprintWebsite.URL);
    }

}
