// SPDX-License-Identifier: LicenseRef-MIAOKATZE-BSD-3-Clause-Additional-Terms
// See LICENSE in the project root for all seven terms.

package com.miaokatze.gtmb.hologram;

import java.io.IOException;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import com.google.gson.Gson;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

/** Pure content identity; no registry, world, sanitization or full blueprint validation. */
public final class HologramBlueprintContentHash {

    private HologramBlueprintContentHash() {}

    public static String of(byte[] json) throws IOException {
        return of(json, null);
    }

    /** Match the exact public member as well as the descriptive-field-independent content identity. */
    public static String of(byte[] json, String publicId) throws IOException {
        try {
            com.google.gson.JsonObject blueprint = HologramBlueprintCompactCodec
                .documentBlueprint(HologramBlueprintCompactCodec.parse(json));
            if (publicId != null && (!blueprint.has("id") || !publicId.equals(
                blueprint.get("id")
                    .getAsString())))
                throw new IOException("Public blueprint ID differs from the downloaded artwork");
            return ofBlueprint(blueprint);
        } catch (RuntimeException malformed) {
            throw new IOException("Invalid blueprint content JSON", malformed);
        }
    }

    /** Target naming only: the original codec parsed the source and already expanded its dictionary. */
    static String ofExpandedTarget(JsonObject expanded) throws IOException {
        JsonObject wrapper = new JsonObject();
        wrapper.add("blueprint", expanded);
        String normalized = wrapper.toString();
        long bytes = stableUtf8Size(normalized);
        // Java's UTF-8 encoder replaces an unpaired surrogate; reparsing can then merge keys.
        // Do not hash the pre-round-trip tree in that case.
        if (bytes < 0) return of(normalized.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        int limit = HologramBlueprintArtifact.MAX_JSON_BYTES;
        // Preserve the old byte gate before the normalized wrapper's depth and legacy row checks.
        if (bytes > limit) throw new IOException("Blueprint JSON byte budget");
        HologramBlueprintSharing.boundedJson(normalized, limit);
        try {
            HologramBlueprintCompactCodec.validateLegacyRows(expanded);
            return ofBlueprint(expanded);
        } catch (RuntimeException malformed) {
            throw new IOException("Invalid blueprint content JSON", malformed);
        }
    }

    private static long stableUtf8Size(String text) {
        long bytes = text.length();
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c < 0x80) continue;
            if (c < 0x800) bytes++;
            else if (Character.isHighSurrogate(c)) {
                if (++i == text.length() || !Character.isLowSurrogate(text.charAt(i))) return -1;
                bytes += 2; // the two UTF-16 units together contribute four UTF-8 bytes
            } else if (Character.isLowSurrogate(c)) return -1;
            else bytes += 2;
        }
        return bytes;
    }

    /** Already admitted owned DTO; serialization only, without game validation or compression. */
    static String of(HologramPresets.Preset preset) throws IOException {
        com.google.gson.JsonObject metadata = HologramBlueprintCompactCodec.metadata(preset);
        List<String> keys = new ArrayList<>();
        for (java.util.Map.Entry<String, JsonElement> entry : metadata.entrySet())
            if (!descriptive(entry.getKey())) keys.add(entry.getKey());
        if (preset.cells != null) keys.add("cells");
        if (preset.palette != null) keys.add("palette");
        Collections.sort(keys);
        MessageDigest digest = HologramLibraryProtocol.digest();
        token(digest, "gtmb-content-1");
        token(digest, "{");
        Gson gson = new Gson();
        for (String key : keys) {
            token(digest, key);
            if (key.equals("cells") || key.equals("palette")) {
                token(digest, "[");
                for (HologramPresets.Cell cell : key.equals("cells") ? preset.cells : preset.palette)
                    hash(digest, gson.toJsonTree(cell), false);
                token(digest, "]");
            } else hash(digest, metadata.get(key), false);
        }
        token(digest, "}");
        return HologramLibraryProtocol.hex(digest.digest());
    }

    static String ofBlueprint(JsonElement blueprint) {
        MessageDigest digest = HologramLibraryProtocol.digest();
        token(digest, "gtmb-content-1");
        hash(digest, blueprint, true);
        return HologramLibraryProtocol.hex(digest.digest());
    }

    private static void hash(MessageDigest digest, JsonElement value, boolean blueprint) {
        if (value.isJsonObject()) {
            token(digest, "{");
            List<String> keys = new ArrayList<>();
            for (java.util.Map.Entry<String, JsonElement> entry : value.getAsJsonObject()
                .entrySet()) if (!blueprint || !descriptive(entry.getKey())) keys.add(entry.getKey());
            Collections.sort(keys);
            for (String key : keys) {
                token(digest, key);
                hash(
                    digest,
                    value.getAsJsonObject()
                        .get(key),
                    false);
            }
            token(digest, "}");
        } else if (value.isJsonArray()) {
            token(digest, "[");
            for (JsonElement child : value.getAsJsonArray()) hash(digest, child, false);
            token(digest, "]");
        } else token(digest, value.toString());
    }

    private static boolean descriptive(String key) {
        return "id".equals(key) || "name".equals(key)
            || "authorUuid".equals(key)
            || "authorName".equals(key)
            || "createdAt".equals(key);
    }

    private static void token(MessageDigest digest, String text) {
        byte[] bytes = text.getBytes(java.nio.charset.StandardCharsets.UTF_8);
        for (int shift = 24; shift >= 0; shift -= 8) digest.update((byte) (bytes.length >>> shift));
        digest.update(bytes);
    }
}
