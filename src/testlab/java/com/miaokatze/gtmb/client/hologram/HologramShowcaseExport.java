// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.

package com.miaokatze.gtmb.client.hologram;

import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;

import javax.imageio.ImageIO;

import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;

import com.miaokatze.gtmb.hologram.HologramBlueprintArtifact;
import com.miaokatze.gtmb.hologram.HologramLocalBlueprintInputs;

/** Export the gallery pair and exercise the player's selected-file conversion in an isolated game directory. */
final class HologramShowcaseExport {

    private static final String NAME = "Notre-Dame de Paris", FILE = "Notre-Dame.json";

    private HologramShowcaseExport() {}

    static void writeAndInstall(NBTTagList rows, Path directory) throws Exception {
        var options = new NBTTagCompound();
        options.setString("title", NAME);
        options.setString("name", NAME);
        var document = HologramLocalBlueprintInputs.controller(options, rows.tagCount(), rows::getCompoundTagAt);
        var id = "local_" + UUID.nameUUIDFromBytes(("gtmb:showcase:" + NAME).getBytes(StandardCharsets.UTF_8));
        var author = UUID.nameUUIDFromBytes("gtmb:showcase".getBytes(StandardCharsets.UTF_8));
        var draft = document.prepareSaveDraft(options, "GTMB", author, id);
        var snapshot = HologramBlueprintPreview.snapshot(draft, () -> true);
        var pair = draft.bindLocalSave(id, render(snapshot));
        Path portable = Files.createDirectories(directory.resolve("portable"))
            .resolve(FILE);
        HologramBlueprintArtifact.writePair(portable, pair.json, pair.png);
        var prepared = snapshot.getTagList("cells", 10);
        if (prepared.tagCount() != rows.tagCount()) throw new IOException("Missing showcase cells in saved preview");
        verifyImport(prepared, portable, directory.resolve("native"));
    }

    private static byte[] render(NBTTagCompound snapshot) throws Exception {
        // Already on the client thread. Use the save renderer directly without consuming another queued capture.
        var request = new HologramBlueprintPreview.Request(
            snapshot,
            "",
            HologramSavePreviewPose.DEFAULT_YAW,
            HologramSavePreviewPose.DEFAULT_PITCH,
            () -> true,
            image -> {},
            failure -> {});
        var method = HologramBlueprintPreview.class.getDeclaredMethod("render", HologramBlueprintPreview.Request.class);
        method.setAccessible(true);
        var image = (BufferedImage) method.invoke(null, request);
        var png = new ByteArrayOutputStream();
        if (!ImageIO.write(image, "png", png)) throw new IOException("Missing PNG encoder");
        return png.toByteArray();
    }

    private static void verifyImport(NBTTagList rows, Path portable, Path gameDirectory) throws IOException {
        Path library = Files.createDirectories(gameDirectory.resolve("MiaoBlueprints"));
        Path copy = Files.copy(portable, library.resolve(FILE));
        Files.copy(HologramBlueprintArtifact.previewPath(portable), HologramBlueprintArtifact.previewPath(copy));
        var client = new HologramClientLibrary(gameDirectory);
        var entry = client.list()
            .stream()
            .filter(e -> NAME.equals(e.name) && e.convertiblePair)
            .findFirst()
            .orElseThrow(() -> new IOException("Portable showcase missing from local gallery"));
        client.commitSelectedNativeUpgrade(entry.id, () -> true);
        var reopened = new HologramClientLibrary(gameDirectory);
        var nativeEntry = reopened.list()
            .stream()
            .filter(e -> e.nativeFile && entry.id.equals(e.id) && e.cells == rows.tagCount())
            .findFirst()
            .orElseThrow(() -> new IOException("Converted showcase failed gallery readback"));
        // Read the exact converted pair through the gallery. The dock can now open a real material review.
        var reader = new HologramLibraryClient();
        var source = reader
            .readSavedDisplaySource(nativeEntry.id, reopened.savedDisplayPath(nativeEntry.id), false, 0, 0);
        var state = source.state;
        try (var definition = state.nativeViewport.geometry.definition()) {
            if (state.nativeViewport.placement == null)
                throw new IOException("Native placement unavailable: " + state.nativeViewport.placementFailure);
            for (int i = 0; i < rows.tagCount(); i++) {
                var row = rows.getCompoundTagAt(i);
                int x = row.getInteger("dx"), y = row.getInteger("dy"), z = row.getInteger("dz");
                var cell = state.nativeViewport.renderAt(x, y, z);
                if (cell == null || !row.getString("wantId")
                    .equals(cell.wantId)
                    || row.getInteger("wantMeta") != cell.wantMeta
                    || !java.util.Objects.equals(
                        row.getCompoundTag("targetDisplay")
                            .getTag("nativeTile"),
                        cell.display(false)
                            .getTag("nativeTile")))
                    throw new IOException("Showcase cell changed during conversion at " + x + "," + y + "," + z);
            }
            // The local placement obtains an independent lease before the isolated reader releases its pin.
            HologramLocalPlacement.INSTANCE.install(reader, source);
        }
    }
}
