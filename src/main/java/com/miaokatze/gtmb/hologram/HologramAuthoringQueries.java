// SPDX-License-Identifier: LicenseRef-MIAOKATZE-BSD-3-Clause-Additional-Terms
// See LICENSE in the project root for all seven terms.

package com.miaokatze.gtmb.hologram;

import java.util.ArrayList;
import java.util.List;

import net.minecraft.nbt.NBTTagList;

/** Detached source and validation projections consumed by authoring and snapshots. */
final class HologramAuthoringQueries {

    private HologramAuthoringQueries() {}

    static HologramPresets.Preset processingSource(HologramSession s) throws java.io.IOException {
        HologramGeometryEdits.validate(s);
        if (s.capture == null || s.capture.incomplete || s.capturePending)
            throw new java.io.IOException("请先完整载入结构或区域，再进行蓝图处理");
        if (s.processingSource == null) {
            s.processingSource = HologramBlueprintProjection
                .blueprint(s, s.virtualPreset == null ? "未命名蓝图" : s.virtualPreset.name);
            s.processingPolicy = HologramBlueprintProcessing.policy(s.processingSource);
        }
        return s.processingSource;
    }

    static List<String> selectedNbtKeys(NBTTagList input) throws java.io.IOException {
        if (input.tagCount() > 512) throw new java.io.IOException("NBT 条目过多");
        java.util.Set<String> keys = new java.util.LinkedHashSet<>();
        for (int index = 0; index < input.tagCount(); index++) {
            String key = input.getStringTagAt(index);
            if (key.isEmpty() || key.length() > 128) throw new java.io.IOException("NBT 条目名称无效");
            keys.add(key);
        }
        return new ArrayList<>(keys);
    }

}
