// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.
package com.miaokatze.gtmb.client.hologram;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.google.gson.GsonBuilder;
import com.miaokatze.gtmb.hologram.HologramBlueprintCompactCodec;

/** Pure display admission comparison; no Minecraft registry, GL or world is initialized. */
public final class HologramPreviewInputMeasurements {

    public static void main(String[] args) throws Exception {
        List<Map<String, Object>> rows = new ArrayList<>();
        for (int total : new int[] { 40000, 136393 }) {
            StringBuilder text = new StringBuilder("{\"schema\":2,\"blueprint\":{\"cells\":[");
            for (int i = 0; i < total; i++) {
                if (i != 0) text.append(',');
                String block = i % 31 == 0 ? "minecraft:glass" : "minecraft:stone";
                text.append("{\"x\":")
                    .append(i % 100)
                    .append(",\"y\":")
                    .append(i / 10000)
                    .append(",\"z\":")
                    .append(i / 100 % 100)
                    .append(",\"block\":\"")
                    .append(block)
                    .append("\",\"item\":\"")
                    .append(block)
                    .append("\"}");
            }
            byte[] expanded = text.append("]}}")
                .toString()
                .getBytes(StandardCharsets.UTF_8);
            byte[] compact = HologramBlueprintCompactCodec.recompress(expanded, 32 * 1024 * 1024);
            for (int repeat = 0; repeat < 3; repeat++) for (boolean packed : new boolean[] { false, true }) {
                byte[] source = packed ? compact : expanded;
                long started = System.nanoTime();
                HologramBlueprintPreview.DisplayInput input = HologramBlueprintPreview.displayInput(source, null);
                long nanos = System.nanoTime() - started;
                Map<String, Object> row = new LinkedHashMap<>();
                row.put("cells", total);
                row.put("repeat", repeat);
                row.put("encoding", packed ? "existing-compact" : "expanded-legacy");
                row.put("sourceBytes", source.length);
                row.put("displayInputNanos", nanos);
                row.put("compactCells", input.cells != null);
                int count = input.cells == null ? input.snapshot.getTagList("cells", 10)
                    .tagCount() : input.cells.size();
                if (count != total) throw new IllegalStateException("Display admission lost cells");
                for (int i = 0; i < total; i++) {
                    int x, y, z;
                    if (input.cells != null) {
                        x = input.cells.coordinate(i, 0);
                        y = input.cells.coordinate(i, 1);
                        z = input.cells.coordinate(i, 2);
                    } else {
                        var cell = input.snapshot.getTagList("cells", 10)
                            .getCompoundTagAt(i);
                        x = cell.getInteger("dx");
                        y = cell.getInteger("dy");
                        z = cell.getInteger("dz");
                    }
                    if (x != i % 100 || y != i / 10000 || z != i / 100 % 100)
                        throw new IllegalStateException("Display admission changed coordinate " + i);
                }
                row.put("allCoordinatesVerified", true);
                rows.add(row);
            }
        }
        Files.write(
            Paths.get(args[0]),
            new GsonBuilder().setPrettyPrinting()
                .create()
                .toJson(rows)
                .getBytes(StandardCharsets.UTF_8));
        System.out.println("Display admission comparisons: " + rows.size() + "; no GPU or end-to-end claim");
    }
}
