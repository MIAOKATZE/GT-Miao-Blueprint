// SPDX-License-Identifier: AGPL-3.0-only
package com.miaokatze.gtmb.client.hologram;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.IntBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;

/** A bottom-up OpenGL BGRA readback is already a 32-bit BI_RGB bitmap on disk. */
final class HologramFrameBitmap {

    private static final int HEADER = 54;
    private final ByteBuffer bytes;
    private final IntBuffer pixels;

    HologramFrameBitmap(int width, int height) {
        int imageBytes = Math.multiplyExact(Math.multiplyExact(width, height), Integer.BYTES);
        bytes = ByteBuffer.allocateDirect(HEADER + imageBytes)
            .order(ByteOrder.LITTLE_ENDIAN);
        bytes.putShort((short) 0x4d42)
            .putInt(bytes.capacity())
            .putInt(0)
            .putInt(HEADER);
        bytes.putInt(40)
            .putInt(width)
            .putInt(height)
            .putShort((short) 1)
            .putShort((short) 32);
        bytes.putInt(0)
            .putInt(imageBytes)
            .putInt(0)
            .putInt(0)
            .putInt(0)
            .putInt(0);
        pixels = bytes.slice()
            .order(ByteOrder.LITTLE_ENDIAN)
            .asIntBuffer();
    }

    void write(Path target, int[] bottomUpArgb) throws IOException {
        pixels.clear();
        pixels.put(bottomUpArgb);
        bytes.rewind();
        try (var channel = FileChannel.open(target, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE)) {
            while (bytes.hasRemaining()) channel.write(bytes);
        }
    }
}
