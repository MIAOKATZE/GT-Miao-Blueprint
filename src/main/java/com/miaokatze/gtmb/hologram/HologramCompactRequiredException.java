// SPDX-License-Identifier: LicenseRef-MIAOKATZE-BSD-3-Clause-Additional-Terms
// See LICENSE in the project root for all seven terms.

package com.miaokatze.gtmb.hologram;

import java.io.IOException;

/** Stored representation only. Passing this gate grants no content, world or construction authority. */
public final class HologramCompactRequiredException extends IOException {

    private static final long serialVersionUID = 1L;
    public static final String MESSAGE = "此旧格式蓝图需要升级，请在本地蓝图库选择该蓝图并点击「升级」";

    public HologramCompactRequiredException() {
        super(MESSAGE);
    }

    public static void require(byte[] source) throws IOException {
        if (!HologramBlueprintCompactCodec.isCompact(source, HologramBlueprintArtifact.MAX_JSON_BYTES))
            throw new HologramCompactRequiredException();
    }
}
