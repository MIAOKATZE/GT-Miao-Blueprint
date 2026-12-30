// SPDX-License-Identifier: LicenseRef-MIAOKATZE-BSD-3-Clause-Additional-Terms
// See LICENSE in the project root for all seven terms.

package com.miaokatze.gtmb.client.hologram;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.Properties;

import com.miaokatze.gtmb.hologram.HologramBlueprintArtifact;
import com.miaokatze.gtmb.hologram.HologramBlueprintFiles;

/** Untimed paired-disk verification; it never writes to the managed slot or the pristine control. */
final class HologramGiantWriteArtifact {

    private static final String MANAGED_INDEX = ".gtmb-blueprint-files.properties";

    private HologramGiantWriteArtifact() {}

    /** Exact logical mapping only: production resolve's unindexed legacy filename fallback is not commit evidence. */
    static Path resolveIndexedPair(Path root, String id) throws IOException {
        require(root.equals(root.toRealPath()), "PAIR_OWNER: noncanonical managed directory");
        require(
            id.matches("local_[a-f0-9]{8}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{12}"),
            "PAIR_OWNER: invalid logical ID");
        Path index = root.resolve(MANAGED_INDEX);
        require(
            Files.isRegularFile(index, LinkOption.NOFOLLOW_LINKS) && index.equals(index.toRealPath())
                && Files.size(index) <= 1024L * 1024L,
            "PAIR_OWNER: missing or invalid managed index");
        Properties mappings = new Properties();
        try (var stream = Files.newInputStream(index, LinkOption.NOFOLLOW_LINKS)) {
            mappings.load(stream);
        } catch (IllegalArgumentException malformed) {
            throw new IOException("PAIR_OWNER: invalid managed index", malformed);
        }
        String leaf = mappings.getProperty(id);
        require(
            leaf != null && leaf.endsWith(".json") && !leaf.contains("/") && !leaf.contains("\\"),
            "PAIR_OWNER: index has no direct member for this logical ID");
        Path target = HologramBlueprintFiles.resolve(root, id);
        require(
            root.equals(target.getParent()) && target.equals(root.resolve(leaf)),
            "PAIR_OWNER: managed index mapping changed during read");
        Path png = HologramBlueprintArtifact.previewPath(target);
        require(
            Files.isRegularFile(target, LinkOption.NOFOLLOW_LINKS) && target.equals(target.toRealPath())
                && Files.isRegularFile(png, LinkOption.NOFOLLOW_LINKS)
                && png.equals(png.toRealPath()),
            "PAIR_OWNER: indexed pair is missing or not a direct owned file");
        return target;
    }

    private static void require(boolean condition, String message) throws IOException {
        if (!condition) throw new IOException(message);
    }
}
