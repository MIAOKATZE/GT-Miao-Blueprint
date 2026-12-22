// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.

package com.miaokatze.gtmb.client.hologram;

import static com.miaokatze.gtmb.client.hologram.HologramUiText.projectorOr;

import java.nio.FloatBuffer;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import net.minecraft.block.Block;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.Tessellator;
import net.minecraft.client.renderer.texture.TextureMap;
import net.minecraft.init.Blocks;
import net.minecraft.item.ItemStack;

import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;

import com.gtnewhorizon.gtnhlib.client.renderer.DirectTessellator;
import com.miaokatze.gtmb.hologram.HologramPreviewPose;
import com.miaokatze.gtmb.hologram.HologramRuntimeMetrics;
import com.miaokatze.miaokatzecore.client.miaovisonlite.MiaoVisonLiteOutline;
import com.miaokatze.miaokatzecore.client.miaovisonlite.MiaoVisonLiteSession;
import com.miaokatze.miaokatzecore.client.miaovisonlite.MiaoVisonLiteTarget;

import gregtech.common.blocks.ItemMachines;

/** Cached schematic geometry sourced from detached projection targets and explicit job receipts. */
final class MiaoVisonLiteRenderer implements AutoCloseable {

    private static final int VOXEL_COORDINATES = 8 * 3;
    private static final int[][] FACES = { { 0, 1, 5, 4 }, { 3, 7, 6, 2 }, { 0, 3, 2, 1 }, { 4, 5, 6, 7 },
        { 0, 4, 7, 3 }, { 1, 2, 6, 5 } };
    private static final int[][] NORMALS = { { 0, -1, 0 }, { 0, 1, 0 }, { 0, 0, -1 }, { 0, 0, 1 }, { -1, 0, 0 },
        { 1, 0, 0 } };
    private static final int[][] EDGES = { { 0, 1 }, { 1, 2 }, { 2, 3 }, { 3, 0 }, { 4, 5 }, { 5, 6 }, { 6, 7 },
        { 7, 4 }, { 0, 4 }, { 1, 5 }, { 2, 6 }, { 3, 7 } };
    private static final double[][] VERTICES = { { -.5, -.5, -.5 }, { .5, -.5, -.5 }, { .5, .5, -.5 }, { -.5, .5, -.5 },
        { -.5, -.5, .5 }, { .5, -.5, .5 }, { .5, .5, .5 }, { -.5, .5, .5 } };

    enum View {
        INTERACTIVE,
        LIBRARY,
        CAPTURE
    }

    private final boolean browseViewport, cleanCapture;
    private final HologramPreviewAssets assets;
    private final MiaoVisonLiteSession<HologramRegionCache.Key, Object> session = new MiaoVisonLiteSession<>();

    MiaoVisonLiteRenderer(HologramPreviewAssets assets, View view) {
        this.assets = assets;
        browseViewport = view == View.LIBRARY;
        cleanCapture = view == View.CAPTURE;
    }

    HologramPreviewAssets assets() {
        return assets;
    }

    MiaoVisonLiteTarget target(int width, int height) {
        return session.target(width, height);
    }

    static int lastWorldGeometry, lastWorldGTGeometry, lastWorldFallback, lastWorldGhosts;
    static int lastWorldPlacementOutlineColor;
    private static WorldRenderWitness worldRenderWitness;
    private static long worldRenderGeneration;
    int lastPreviewRoleMarkers, lastPreviewAnchorMarkers;
    private static HologramState worldState;
    private HologramState previewState;
    private HologramNativeMesh nativeMesh, movingMesh;
    private boolean movingPreviewActive;
    private int movingSelectionVersion = -1;
    private int requestedMoveVersion = Integer.MIN_VALUE;
    private boolean requestedMoveActive;
    private java.util.Iterator<Integer> moveCursor;
    private java.util.BitSet pendingMoveOrdinals;
    net.minecraft.world.gen.structure.StructureBoundingBox rangeBox;
    java.util.BitSet channelCells, sampleConflicts;
    HologramHatchPlacementDraft hatchPlacement;
    java.util.BitSet hatchCompatibility;
    private Set<HologramRegionCache.Key> pendingMoveRegions, pendingMoveHalo;
    private final java.util.BitSet movingOrdinals = new java.util.BitSet();
    private Set<HologramRegionCache.Key> movingRegions = java.util.Collections.emptySet();
    private Set<HologramRegionCache.Key> movingHalo = java.util.Collections.emptySet();
    private HologramRenderGeometry nativeGeometry;
    private boolean nativeReadyReported, nativeFirstReported;
    private long previewRegistryGeneration = -1;
    private NativeHit nativePickResult;
    private PreviewRequest nativePickRequest;
    private int nativePickX, nativePickY;
    private final FloatBuffer nativeMatrix = BufferUtils.createFloatBuffer(16);
    private MaterialPresentation materialPresentation;
    private long materialSerial;
    HologramState controllerSitePickTarget;
    static long previewSliceCaptures, previewSliceHits, previewSliceReplayedQuads, previewSliceUnsupported,
        previewSliceFallbackFrames;
    static long previewSliceCapturedInts;
    static long previewResidentCaptures, previewResidentDraws;
    static long previewDirectMeshUploads, previewDirectMeshDraws;
    static long worldDirectMeshUploads, worldDirectMeshDraws;
    static long previewCameraReprojects, previewCameraOrderReuses, previewCameraOrderSorts;
    static long previewBrowseSurfaceReuses;
    static long previewGeometryPublications, previewWorkerCompletedRuns, previewWorkerSpecialFallbacks;
    static long previewWorkerProjectedCells, previewBoundaryOverlapFrames;
    static long previewHoverScans;
    private static final PreviewTimings PREVIEW_TIMINGS = Boolean.getBoolean("gtmb.testlab.renderParity")
        ? new PreviewTimings()
        : null;

    @com.github.bsideup.jabel.Desugar
    record MaterialPresentation(HologramState state, long serial, long drawnAtNanos, int submittedCells,
        boolean complete, boolean bodyMaterial) {}

    private Object drawnReplacementIdentity;
    private long drawnReplacementRevision;

    boolean replacementTargetPresented(HologramState expected) {
        return drawnReplacementIdentity == expected.controllerPresentationIdentity()
            && drawnReplacementRevision == expected.data.getLong("nativeTargetRevision");
    }

    MaterialPresentation materialPresentation() {
        return materialPresentation;
    }

    private HologramState visibleState;
    private int visibleLayer, visibleView, visibleMode;
    private int visibleCellCount;
    private static final long PREVIEW_BUILD_NANOS = 2_000_000L;
    private static final long LARGE_BROWSE_BUILD_NANOS = 8_000_000L;
    private static final int LARGE_BROWSE_CELLS = 32_768;
    static int lastPreviewBuiltRegions, lastSnapshotDirtyRegions;
    private List<RoleMarker> cachedMarkers = new ArrayList<>();
    private static final MiaoVisonLiteSession<Object, Object> WORLD_SESSION = new MiaoVisonLiteSession<>();

    private HologramState boundsState;
    private HologramDimensionRulers rulers;
    private double boundsX, boundsY, boundsZ, boundsExtent;
    int[] moveOffset = new int[3];

    private boolean moving(HologramState.Cell cell) {
        return (moveOffset[0] != 0 || moveOffset[1] != 0 || moveOffset[2] != 0) && selection != null
            && selection.contains(cell.index);
    }

    boolean showEmptyCells;
    HologramSelection selection;
    String selectedStructureId = "";
    private HologramEditorCameraFrame projectedFrame, presentedFrame;
    private PreviewRequest projectedRequest, presentedRequest;
    private HologramState presentedState;
    private HologramState displayedState;
    private boolean previewSubmitted;
    private final Map<String, double[][]> structureBoxes = new LinkedHashMap<>();
    private final Set<String> missingStructures = new HashSet<>();
    private final Map<String, double[][]> hintBoxes = new LinkedHashMap<>();
    private HologramState structureBoundsState;
    // Borrowed from the current snapshot on the native path; never mutate or copy its spatial index.
    private Map<String, int[]> cachedStructureBounds = java.util.Collections.emptyMap();

    @Override
    public void close() {
        materialPresentation = null;
        releasePreview();
        assets.clear();
    }

    static boolean ownsWorldProjection(HologramState state) {
        return sameWorldProjection(state, worldState);
    }

    static boolean sameWorldProjection(HologramState state, HologramState owner) {
        if (state == null || owner == null) return false;
        if (state == owner) return true;
        if (state.data.getBoolean("localPreview") || owner.data.getBoolean("localPreview")
            || !state.session.equals(owner.session)
            || !state.data.getString("generation")
                .equals(owner.data.getString("generation")))
            return false;
        for (String key : new String[] { "planRevision", "placementReviewNonce", "editorWorkspaceEpoch", "dimension",
            "x", "y", "z" }) if (state.data.getLong(key) != owner.data.getLong(key)) return false;
        return true;
    }

    static final HologramWorldMesh nativeWorldMesh = new HologramWorldMesh();

    static void releaseWorld() {
        nativeWorldMesh.close();
        WORLD_SESSION.close();
        worldRenderWitness = null;
        lastWorldGeometry = lastWorldGTGeometry = lastWorldFallback = lastWorldGhosts = 0;
        lastWorldPlacementOutlineColor = 0;
        worldState = null;
    }

    HologramFormedPresentation lastFormed;

    private static final int MAX_PARKED_CELLS = 5 * LARGE_BROWSE_CELLS;
    private HologramNativeMesh parkedMesh;
    private HologramState parkedDisplay;
    private int parkedLayer, parkedView;

    void rememberFormed(HologramFormedPresentation declaration) {
        discardParked();
        lastFormed = declaration;
    }

    private void discardParked() {
        if (parkedMesh != null) parkedMesh.close();
        parkedMesh = null;
        parkedDisplay = null;
    }

    /** Only one complete target may wait behind a file editor; never retain a current-world or moving view. */
    private HologramNativeMesh switchMesh(HologramState next, int layer, int view) {
        boolean incoming = lastFormed != null && lastFormed.owns(next);
        if (parkedMesh != null && (lastFormed == null || !lastFormed.owns(parkedDisplay)
            || !incoming && (next.nativeViewport == null || next.cells.size() > MAX_PARKED_CELLS))) discardParked();
        if (nativeMesh != null) {
            if (!incoming && next.nativeViewport != null
                && lastFormed != null
                && lastFormed.owns(visibleState)
                && visibleState.cells.size() <= MAX_PARKED_CELLS
                && next.cells.size() <= MAX_PARKED_CELLS
                && visibleView == 0
                && visibleMode != 2
                && !movingPreviewActive
                && movingMesh == null
                && nativeMesh.complete()
                && nativeMesh.failures()
                    .isEmpty()) {
                discardParked();
                parkedMesh = nativeMesh;
                parkedDisplay = visibleState;
                parkedView = visibleView;
                parkedLayer = visibleLayer;
            } else nativeMesh.close();
        }
        if (incoming && parkedMesh != null) {
            if (view == parkedView && layer == parkedLayer
                && next.data.getInteger("mode") == parkedDisplay.data.getInteger("mode")
                && sameUnchangedGeometry(parkedDisplay, next)
                && !localRenderMetadataChanged(parkedDisplay, next)) {
                var restored = parkedMesh;
                parkedMesh = null;
                parkedDisplay = null;
                return restored;
            }
            discardParked();
        }
        return null;
    }

    private void releasePreview() {
        rememberFormed(null);
        if (nativeMesh != null) nativeMesh.close();
        if (movingMesh != null) movingMesh.close();
        movingMesh = null;
        movingPreviewActive = false;
        movingSelectionVersion = -1;
        requestedMoveVersion = Integer.MIN_VALUE;
        moveCursor = null;
        pendingMoveOrdinals = null;
        pendingMoveRegions = pendingMoveHalo = null;
        movingOrdinals.clear();
        movingRegions = movingHalo = java.util.Collections.emptySet();
        nativeMesh = null;
        nativeGeometry = null;
        projectedFrame = presentedFrame = null;
        projectedRequest = presentedRequest = null;
        previewState = visibleState = presentedState = displayedState = boundsState = null;
        controllerSitePickTarget = null;
        previewSubmitted = false;
        nativePickRequest = null;
        nativePickResult = null;
        materialPresentation = null;
        cachedMarkers.clear();
        structureBoxes.clear();
        hintBoxes.clear();
        missingStructures.clear();
        structureBoundsState = null;
        cachedStructureBounds = java.util.Collections.emptyMap();
        session.close();
    }

    /** Preserve detached geometry across a validated delta; teardown still owns world/session and reload changes. */
    void snapshotChanged(HologramState previous, HologramState next, Set<HologramRegionCache.Key> dirty) {
        snapshotChanged(previous, next, dirty, next.changedPreviousCells);
    }

    private void snapshotChanged(HologramState previous, HologramState next, Set<HologramRegionCache.Key> dirty,
        List<HologramState.Cell> retired) {
        lastSnapshotDirtyRegions = dirty.size();
        if (nativeMesh != null && visibleState == previous) {
            nativeGeometry = new HologramRenderGeometry(next);
            nativeMesh.invalidate(dirty, nativeGeometry);
            visibleState = previewState = next;
            if (presentedState == previous) presentedState = next;
            if (displayedState == previous) displayedState = next;
            if (projectedRequest != null) projectedRequest = projectedRequest.forState(next);
            if (presentedRequest != null) presentedRequest = presentedRequest.forState(next);
            if (!dirty.isEmpty()) {
                previewSubmitted = false;
                nativeReadyReported = false;
            }
        }
        if (boundsState == previous) boundsState = next.topologyChanged ? null : next;
        if (structureBoundsState == previous) structureBoundsState = null;
        advanceAssets(assets, retired);
    }

    static void worldSnapshotChanged(HologramState previous, HologramState next, Set<HologramRegionCache.Key> dirty,
        HologramPreviewAssets assets) {
        nativeWorldMesh.snapshotChanged(previous, next, dirty);
        if (worldState == previous) {
            worldState = next;
            advanceAssets(assets, next.changedPreviousCells);
        }
    }

    private static void advanceAssets(HologramPreviewAssets assets, List<HologramState.Cell> retired) {
        try (HologramPreviewAssets.Scope ignored = assets.enter()) {
            HologramLinkNodePreview.invalidate(retired);
        }
    }

    /** Keep the exact frame and any unfinished render cursors when the local publication only adds editor details. */
    void retainLocalPresentation(HologramState previous, HologramState next) {
        if (visibleState != previous
            || HologramNativeDifference.filter(previous) != HologramNativeDifference.filter(next)) return;
        if (nativeMesh != null) {
            nativeGeometry = new HologramRenderGeometry(next);
            nativeMesh.invalidate(java.util.Collections.emptySet(), nativeGeometry);
        }
        visibleState = previewState = next;
        if (presentedState == previous) presentedState = next;
        if (displayedState == previous) displayedState = next;
        if (projectedRequest != null) projectedRequest = projectedRequest.forState(next);
        if (presentedRequest != null) presentedRequest = presentedRequest.forState(next);
        advanceAssets(assets, next.changedPreviousCells);
    }

    void reopenPreviewPatch(HologramState previous, HologramState published, HologramState patch, int view) {
        if (nativeMesh != null && visibleState != null
            && visibleView == view
            && previewRegistryGeneration == HologramNativeRenderRegistry.generation()
            && !movingPreviewActive
            && movingMesh == null
            && visibleState.cells == previous.cells
            && visibleState.regions == previous.regions
            && published.cells == patch.cells
            && published.regions == patch.regions
            && !localRenderMetadataChanged(visibleState, published))
            snapshotChanged(visibleState, published, HologramRegionCache.affected(patch), patch.changedPreviousCells);
    }

    static boolean renderMetadataChanged(HologramState previous, HologramState next) {
        String[] keys = { "mode", "virtual", "virtualPlacement", "x", "y", "z", "dimension" };
        for (String key : keys) {
            Object before = previous.data.getTag(key), after = next.data.getTag(key);
            if (!java.util.Objects.equals(before, after)) return true;
        }
        return false;
    }

    static boolean localRenderMetadataChanged(HologramState previous, HologramState next) {
        if (renderMetadataChanged(previous, next)
            || HologramNativeDifference.filter(previous) != HologramNativeDifference.filter(next)) return true;
        for (String key : new String[] { "structureProjection", "blueprintEditing", "displayPartial", "localPreview",
            "moving", "hintAreas" }) {
            if (!java.util.Objects.equals(previous.data.getTag(key), next.data.getTag(key))) return true;
        }
        return false;
    }

    private static boolean sameUnchangedGeometry(HologramState before, HologramState after) {
        if (before.cells == after.cells && before.regions == after.regions
            && before.nativeViewport == after.nativeViewport) return true;
        var first = before.nativeViewport;
        var second = after.nativeViewport;
        return first != null && second != null
            && first.geometry == second.geometry
            && first.index == second.index
            && first.currentProviders()
            && second.currentProviders()
            && first.draft.sameMaterialPolicy(second.draft)
            && first.draft.revision()
                .isUnchanged()
            && second.draft.revision()
                .isUnchanged()
            && HologramBlueprintPreview.showMeOutputCapacity(before.data)
                == HologramBlueprintPreview.showMeOutputCapacity(after.data);
    }

    int preview(HologramState state, int x, int y, int width, int height, double yaw, double pitch, double zoom,
        int layer, int view, int selected, int mouseX, int mouseY, double rehearsal) {
        return preview(
            state,
            x,
            y,
            width,
            height,
            yaw,
            pitch,
            zoom,
            0,
            0,
            layer,
            view,
            selected,
            mouseX,
            mouseY,
            rehearsal);
    }

    double previewExtent() {
        return boundsExtent;
    }

    boolean previewMeshReady(HologramState state) {
        return state != null && previewState == state && nativeMesh != null && previewSubmitted;
    }

    String captureFailure(HologramState state) {
        if (previewMeshReady(state)) return "";
        if (nativeMesh != null && !nativeMesh.failures()
            .isEmpty()) return nativeMesh.failures()
                .values()
                .iterator()
                .next();
        return "Native blueprint geometry was not completely submitted";
    }

    HologramState previewDisplayState() {
        return displayedState;
    }

    /** Edit admission compares the live UI request with the complete frame actually drawn, without allocating a key. */
    boolean previewPresented(HologramState state, int x, int y, int width, int height, double yaw, double pitch,
        double zoom, double panX, double panY, double panZ, int layer, int view, boolean empty) {
        return previewMeshReady(state) && presentedState == state
            && presentedRequest != null
            && presentedRequest.matches(
                state,
                x,
                y,
                width,
                height,
                yaw,
                pitch,
                zoom,
                panX,
                panY,
                panZ,
                layer,
                view,
                empty,
                cleanCapture);
    }

    void sceneClosed() {
        displayedState = presentedState = null;
        materialPresentation = null;
        presentedFrame = null;
        presentedRequest = null;
        previewSubmitted = false;
        session.clearPresentation();
    }

    void cancelBrowseTopology(HologramState state) {
        if (visibleState == state) releasePreview();
    }

    void parkBrowsePreview(HologramState state) {
        if (visibleState != state) return;
        if (nativeMesh == null || !nativeMesh.complete()
            || !nativeMesh.failures()
                .isEmpty())
            releasePreview();
        else sceneClosed();
    }

    /** Releases a retired oversized library scene and its exact material/native snapshot. */
    void releaseInactiveBrowse(HologramState state) {
        if (owns(state)) close();
    }

    boolean owns(HologramState state) {
        return state != null && (visibleState == state || previewState == state);
    }

    static HologramNativeMesh.Flight retainFlight(HologramState state, WorldTransform position) {
        var lists = nativeWorldMesh.retainFlight(state, Minecraft.getMinecraft().theWorld, position);
        if (lists != null || position.pose != null) return lists;
        var editor = HologramRenderer.editor();
        return editor.previewMeshVisible(state) && editor.visibleLayer == Integer.MAX_VALUE
            && editor.previewRegistryGeneration == HologramNativeRenderRegistry.generation()
            && !editor.movingPreviewActive ? editor.nativeMesh.retainFlight() : null;
    }

    boolean previewMeshVisible(HologramState state) {
        return state != null && previewState == state && nativeMesh != null && nativeMesh.ready();
    }

    int previewMeshCompleted(HologramState state) {
        return state == previewState && nativeMesh != null ? nativeMesh.compiledCells() : 0;
    }

    static int previewMeshTotal(HologramState state) {
        return state == null ? 0 : state.cells.size();
    }

    /** Detached counters from the frame actually presented for this exact snapshot. No native factory or draw. */
    net.minecraft.nbt.NBTTagCompound lessonInspection(HologramState state) {
        var result = new net.minecraft.nbt.NBTTagCompound();
        boolean presented = state != null && presentedState == state && presentedFrame != null;
        result.setBoolean("snapshotPresented", presented);
        result.setInteger("renderedCellCount", presented && nativeMesh != null ? nativeMesh.compiledVisibleCells() : 0);
        result.setInteger("presentedVisibleCellCount", presented ? visibleCellCount : 0);
        result
            .setInteger("nativeModelCellCount", presented && nativeMesh != null ? nativeMesh.compiledNativeCells() : 0);
        result.setInteger("roleMarkerCount", presented ? lastPreviewRoleMarkers : 0);
        result.setInteger("anchorMarkerCount", presented ? lastPreviewAnchorMarkers : 0);
        result.setBoolean("worldMutation", false);
        result.setBoolean("playerMutation", false);
        return result;
    }

    int preview(HologramState state, int x, int y, int width, int height, double yaw, double pitch, double zoom,
        double panX, double panZ, int layer, int view, int selected, int mouseX, int mouseY, double rehearsal) {
        return preview(
            state,
            x,
            y,
            width,
            height,
            yaw,
            pitch,
            zoom,
            panX,
            0,
            panZ,
            layer,
            view,
            selected,
            mouseX,
            mouseY,
            rehearsal);
    }

    int preview(HologramState state, int x, int y, int width, int height, double yaw, double pitch, double zoom,
        double panX, double panY, double panZ, int layer, int view, int selected, int mouseX, int mouseY,
        double rehearsal) {
        return preview(
            state,
            x,
            y,
            width,
            height,
            yaw,
            pitch,
            zoom,
            panX,
            panY,
            panZ,
            layer,
            view,
            selected,
            mouseX,
            mouseY,
            rehearsal,
            true);
    }

    int preview(HologramState state, int x, int y, int width, int height, double yaw, double pitch, double zoom,
        double panX, double panY, double panZ, int layer, int view, int selected, int mouseX, int mouseY,
        double rehearsal, boolean allowCapture) {
        if (session.contextChanged()) close();
        try (HologramPreviewAssets.Scope ignored = assets.enter()) {
            return drawPreview(
                state,
                x,
                y,
                width,
                height,
                yaw,
                pitch,
                zoom,
                panX,
                panY,
                panZ,
                layer,
                view,
                selected,
                mouseX,
                mouseY,
                rehearsal,
                allowCapture);
        }
    }

    private int drawPreview(HologramState state, int x, int y, int width, int height, double yaw, double pitch,
        double zoom, double panX, double panY, double panZ, int layer, int view, int selected, int mouseX, int mouseY,
        double rehearsal, boolean allowCapture) {
        if (width <= 0 || height <= 0 || !Double.isFinite(zoom) || zoom <= 0) return -1;
        boolean current = view == 1 || state.data.getInteger("mode") == 2;
        int difference = HologramNativeDifference.filter(state);
        boolean sameView = nativeMesh != null && visibleLayer == layer
            && visibleView == view
            && visibleMode == state.data.getInteger("mode")
            && HologramNativeDifference.filter(visibleState) == difference
            && previewRegistryGeneration == HologramNativeRenderRegistry.generation();
        if (sameView && visibleState != state
            && visibleState != null
            && !movingPreviewActive
            && movingMesh == null
            && sameUnchangedGeometry(visibleState, state)
            && !localRenderMetadataChanged(visibleState, state)) retainLocalPresentation(visibleState, state);
        if (!sameView || visibleState != state) {
            nativeMesh = switchMesh(state, layer, view);
            visibleState = previewState = state;
            visibleLayer = layer;
            visibleView = view;
            visibleMode = state.data.getInteger("mode");
            previewRegistryGeneration = HologramNativeRenderRegistry.generation();
            nativeGeometry = new HologramRenderGeometry(state);
            if (nativeMesh != null) nativeMesh.invalidate(java.util.Collections.emptySet(), nativeGeometry);
            else nativeMesh = new HologramNativeMesh(
                nativeGeometry,
                current,
                (ordinal, cx, cy, cz, c) -> !(movingPreviewActive && movingOrdinals.get(ordinal))
                    && HologramNativeDifference.visible(difference, c, current)
                    && !c.status.equals("removed")
                    && !(view == 2 && (c.completed() || c.status.equals("satisfied")))
                    && !(current && c.capturedNativeTarget() != null && c.localObservationMissing())
                    && (c.anchor || layer == Integer.MAX_VALUE || cy - state.data.getInteger("y") == layer),
                false);
            if (cleanCapture) nativeMesh.requireCaptureMaterials();
            if (movingMesh != null) movingMesh.close();
            movingMesh = null;
            movingPreviewActive = false;
            movingSelectionVersion = -1;
            requestedMoveVersion = Integer.MIN_VALUE;
            moveCursor = null;
            pendingMoveOrdinals = null;
            pendingMoveRegions = pendingMoveHalo = null;
            movingOrdinals.clear();
            movingRegions = movingHalo = java.util.Collections.emptySet();
            nativeReadyReported = nativeFirstReported = false;
        }
        boolean resized = boundsState != state;
        if (resized) {
            boundsState = state;
            int[] b = nativeGeometry.bounds();
            if (!cleanCapture) rulers = new HologramDimensionRulers(b);
            boundsX = ((double) b[0] + b[3]) / 2 - state.data.getInteger("x");
            boundsY = ((double) b[1] + b[4]) / 2 - state.data.getInteger("y");
            boundsZ = ((double) b[2] + b[5]) / 2 - state.data.getInteger("z");
            boundsExtent = Math.max(
                1,
                Math.max((double) b[3] - b[0] + 1, Math.max((double) b[4] - b[1] + 1, (double) b[5] - b[2] + 1)));
        }
        long budget = cleanCapture ? Long.MAX_VALUE
            : state.cells.size() >= LARGE_BROWSE_CELLS ? LARGE_BROWSE_BUILD_NANOS : PREVIEW_BUILD_NANOS;
        long deadline = budget == Long.MAX_VALUE ? Long.MAX_VALUE : System.nanoTime() + budget;
        updateNativeMove(state, current, deadline);
        if (!nativeMesh.complete() || movingMesh != null && !movingMesh.complete()) {
            // RenderBlocks chooses AO from the client settings before it consults its instance flags.
            // The isolated preview is full-bright. Keep the terrain settings outside this compilation.
            var settings = Minecraft.getMinecraft().gameSettings;
            int ambientOcclusion = settings.ambientOcclusion;
            settings.ambientOcclusion = 0;
            try {
                long append = HologramRuntimeMetrics.start();
                nativeMesh.advance(deadline, Integer.MAX_VALUE);
                HologramRuntimeMetrics.finish(HologramRuntimeMetrics.Activity.EDITOR_MESH_APPEND, append);
                if (movingMesh != null) movingMesh.advance(deadline, Integer.MAX_VALUE);
            } finally {
                settings.ambientOcclusion = ambientOcclusion;
            }
        }
        if (resized || projectedFrame == null
            || projectedRequest == null
            || !projectedRequest.matches(
                state,
                x,
                y,
                width,
                height,
                yaw,
                pitch,
                zoom,
                panX,
                panY,
                panZ,
                layer,
                view,
                showEmptyCells,
                cleanCapture)) {
            projectedFrame = new HologramEditorCameraFrame(
                x,
                y,
                width,
                height,
                yaw,
                pitch,
                cleanCapture ? zoom : zoom * rulers.fit(width, height, boundsExtent),
                boundsX + panX,
                boundsY + panY,
                boundsZ + panZ,
                boundsExtent);
            projectedRequest = new PreviewRequest(
                state,
                x,
                y,
                width,
                height,
                yaw,
                pitch,
                zoom,
                panX,
                panY,
                panZ,
                layer,
                view,
                showEmptyCells,
                cleanCapture);
            if (!cleanCapture)
                rulers.prepare(Minecraft.getMinecraft().fontRenderer, projectedFrame, boundsX, boundsY, boundsZ);
        }
        buildStructureBoxes(state);
        Minecraft mc = Minecraft.getMinecraft();
        GL11.glPushAttrib(GL11.GL_ALL_ATTRIB_BITS);
        try {
            int factor = new net.minecraft.client.gui.ScaledResolution(mc, mc.displayWidth, mc.displayHeight)
                .getScaleFactor();
            if (!GL11.glIsEnabled(GL11.GL_SCISSOR_TEST)) {
                GL11.glEnable(GL11.GL_SCISSOR_TEST);
                GL11.glScissor(x * factor, mc.displayHeight - (y + height) * factor, width * factor, height * factor);
            }
            GL11.glDepthMask(true);
            GL11.glClearDepth(1);
            GL11.glClear(GL11.GL_DEPTH_BUFFER_BIT);
            GL11.glEnable(GL11.GL_DEPTH_TEST);
            GL11.glDepthFunc(GL11.GL_LEQUAL);
            GL11.glDisable(GL11.GL_LIGHTING);
            GL11.glEnable(GL11.GL_TEXTURE_2D);
            GL11.glEnable(GL11.GL_ALPHA_TEST);
            GL11.glAlphaFunc(GL11.GL_GREATER, .01f);
            GL11.glEnable(GL11.GL_BLEND);
            GL11.glBlendFunc(GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA);
            GL11.glDisable(GL11.GL_CULL_FACE);
            mc.getTextureManager()
                .bindTexture(TextureMap.locationBlocksTexture);
            GL11.glPushMatrix();
            try {
                nativeCameraMatrix(state, projectedFrame, x + width / 2.0, y + height / 2.0);
                var basis = projectedFrame.basis;
                double cx = state.data.getInteger("x") + projectedFrame.pose.anchorX()
                    - basis.forwardX() * boundsExtent * 4;
                double cy = state.data.getInteger("y") + projectedFrame.pose.anchorY()
                    - basis.forwardY() * boundsExtent * 4;
                double cz = state.data.getInteger("z") + projectedFrame.pose.anchorZ()
                    - basis.forwardZ() * boundsExtent * 4;
                nativeMesh.draw(0, cx, cy, cz);
                nativeMesh.drawDynamic(0, 0);
                drawNativeMove(0, cx, cy, cz);
                GL11.glDepthMask(false);
                nativeMesh.draw(1, cx, cy, cz);
                nativeMesh.drawDynamic(1, 0);
                drawNativeMove(1, cx, cy, cz);
                GL11.glDepthMask(true);
                if (!cleanCapture) {
                    if (hatchPlacement == null) drawNativeSelection(state, selected, current);
                    else drawHatchPlacement(state);
                }
            } finally {
                GL11.glPopMatrix();
            }
            if (!cleanCapture) rulers.draw(mc.fontRenderer, projectedFrame, factor);
            if (!cleanCapture && hatchPlacement == null) drawNativeMarkers(state, x, y, width, height);
            else cachedMarkers.clear();
        } finally {
            GL11.glDepthMask(true);
            GL11.glClear(GL11.GL_DEPTH_BUFFER_BIT);
            GL11.glPopAttrib();
        }
        visibleCellCount = nativeMesh.compiledVisibleCells();
        displayedState = nativeMesh.ready() ? state : null;
        presentedState = state;
        presentedFrame = projectedFrame;
        presentedRequest = projectedRequest;
        previewSubmitted = moveCursor == null && nativeMesh.complete()
            && nativeMesh.failures()
                .isEmpty()
            && (movingMesh == null || movingMesh.complete() && movingMesh.failures()
                .isEmpty());
        if (!cleanCapture && !current
            && previewSubmitted
            && state.data.getBoolean(com.miaokatze.gtmb.hologram.HologramStockNativeWire.REPLACEMENT_FULL)) {
            drawnReplacementIdentity = state.controllerPresentationIdentity();
            drawnReplacementRevision = state.data.getLong("nativeTargetRevision");
        }
        if (nativeMesh.ready()) {
            materialPresentation = new MaterialPresentation(
                state,
                ++materialSerial,
                System.nanoTime(),
                nativeMesh.compiledCells(),
                previewSubmitted && !state.data.getBoolean("displayPartial"),
                nativeMesh.compiledVisibleCells() > 1);
            previewDirectMeshDraws++;
            if (!nativeFirstReported) {
                nativeFirstReported = true;
                HologramRuntimeMetrics.loadStage(
                    HologramRuntimeMetrics.LoadStage.CLIENT_FIRST_MATERIAL,
                    state.data,
                    -1,
                    nativeMesh.compiledCells());
            }
        }
        if (previewSubmitted && !nativeReadyReported) {
            nativeReadyReported = true;
            HologramRuntimeMetrics.loadStage(
                HologramRuntimeMetrics.LoadStage.CLIENT_RENDER_READY,
                state.data,
                -1,
                nativeMesh.compiledCells());
        }
        return mouseX < x || mouseX >= x + width || mouseY < y || mouseY >= y + height ? -1 : pick(mouseX, mouseY);
    }

    private void updateNativeMove(HologramState state, boolean current, long deadline) {
        boolean active = selection != null && selection.size() != 0
            && (moveOffset[0] != 0 || moveOffset[1] != 0 || moveOffset[2] != 0);
        int version = active ? selection.version() : -1;
        if (active != requestedMoveActive || version != requestedMoveVersion) {
            requestedMoveActive = active;
            requestedMoveVersion = version;
            moveCursor = active ? selection.indexCursor() : null;
            pendingMoveOrdinals = new java.util.BitSet();
            pendingMoveRegions = new HashSet<>();
            pendingMoveHalo = new HashSet<>();
        } else if (moveCursor == null) return;
        if (moveCursor != null) {
            int work = 0;
            while (moveCursor.hasNext() && work++ < 512 && System.nanoTime() < deadline) {
                int ordinal = moveCursor.next();
                if (ordinal < 0 || ordinal >= nativeGeometry.size()) continue;
                pendingMoveOrdinals.set(ordinal);
                int[] p = nativeGeometry.position(ordinal);
                pendingMoveRegions.add(HologramRegionCache.key(p[0], p[1], p[2]));
                for (int rx = (p[0] - 1) >> 4; rx <= (p[0] + 1) >> 4; rx++)
                    for (int ry = (p[1] - 1) >> 4; ry <= (p[1] + 1) >> 4; ry++)
                        for (int rz = (p[2] - 1) >> 4; rz <= (p[2] + 1) >> 4; rz++)
                            pendingMoveHalo.add(new HologramRegionCache.Key(rx, ry, rz));
            }
            if (moveCursor.hasNext()) {
                previewSubmitted = false;
                return;
            }
            moveCursor = null;
        }
        Set<HologramRegionCache.Key> dirty = new HashSet<>(movingHalo);
        if (movingMesh != null) movingMesh.close();
        movingMesh = null;
        movingPreviewActive = active;
        movingSelectionVersion = version;
        movingOrdinals.clear();
        movingOrdinals.or(pendingMoveOrdinals);
        movingRegions = pendingMoveRegions;
        movingHalo = pendingMoveHalo;
        dirty.addAll(movingHalo);
        pendingMoveRegions = pendingMoveHalo = null;
        pendingMoveOrdinals = null;
        nativeMesh.invalidate(dirty, nativeGeometry);
        if (active) movingMesh = new HologramNativeMesh(
            new HologramRenderGeometry(state, movingRegions),
            current,
            (ordinal, x, y, z, descriptor) -> movingOrdinals.get(ordinal),
            false);
        previewSubmitted = false;
        nativePickRequest = null;
    }

    private void drawNativeMove(int pass, double x, double y, double z) {
        if (movingMesh == null) return;
        GL11.glPushMatrix();
        try {
            GL11.glTranslated(moveOffset[0], moveOffset[1], moveOffset[2]);
            movingMesh.draw(pass, x - moveOffset[0], y - moveOffset[1], z - moveOffset[2]);
            movingMesh.drawDynamic(pass, 0);
        } finally {
            GL11.glPopMatrix();
        }
    }

    private void nativeCameraMatrix(HologramState state, HologramEditorCameraFrame frame, double centerX,
        double centerY) {
        var b = frame.basis;
        nativeMatrix.clear();
        nativeMatrix.put(
            new float[] { (float) b.rightX(), (float) b.upX(), (float) -b.forwardX(), 0, 0, (float) b.upY(),
                (float) -b.forwardY(), 0, (float) b.rightZ(), (float) b.upZ(), (float) -b.forwardZ(), 0, 0, 0, 0, 1 });
        nativeMatrix.flip();
        GL11.glTranslated(centerX, centerY, 0);
        GL11.glScaled(frame.scale, -frame.scale, 128 / boundsExtent);
        GL11.glMultMatrix(nativeMatrix);
        GL11.glTranslated(
            -state.data.getInteger("x") - frame.pose.anchorX() - .5,
            -state.data.getInteger("y") - frame.pose.anchorY() - .5,
            -state.data.getInteger("z") - frame.pose.anchorZ() - .5);
    }

    private void drawHatchPlacement(HologramState state) {
        GL11.glDisable(GL11.GL_TEXTURE_2D);
        GL11.glLineWidth(1f);
        GL11.glDepthMask(false);
        Tessellator t = Tessellator.instance;
        int used = 0, limit = previewLineBatchLimit(t);
        var casings = hatchPlacement.casings();
        var staged = hatchPlacement.staged();
        for (int index = casings.nextSetBit(0); index >= 0; index = casings.nextSetBit(index + 1)) {
            var cell = state.cells.get(index);
            if (visibleLayer != Integer.MAX_VALUE && cell.dy != visibleLayer) continue;
            used = reserveOutline(t, used, limit);
            if (staged.get(index)) t.setColorRGBA_F(1f, .79f, .34f, .92f);
            else if (hatchCompatibility.get(index)) t.setColorRGBA_F(.36f, 1f, .88f, .78f);
            else t.setColorRGBA_F(.44f, .73f, .76f, .29f);
            emitWorldOutline(t, cell, null);
        }
        if (used != 0) t.draw();
        GL11.glDepthMask(true);
        GL11.glEnable(GL11.GL_TEXTURE_2D);
    }

    private void drawNativeSelection(HologramState state, int selected, boolean current) {
        java.util.Set<Integer> marked = new java.util.LinkedHashSet<>();
        if (selected >= 0) marked.add(selected);
        if (selection != null) for (int index : selection.indices()) marked.add(index);
        for (var marker : nativeMesh.problems()) marked.add(marker.ordinal);
        for (String position : nativeMesh.failures()
            .keySet()) {
            String[] xyz = position.split(":");
            if (xyz.length == 3) {
                int index = nativeGeometry
                    .ordinalAt(Integer.parseInt(xyz[0]), Integer.parseInt(xyz[1]), Integer.parseInt(xyz[2]));
                if (index >= 0) marked.add(index);
            }
        }
        GL11.glDisable(GL11.GL_TEXTURE_2D);
        GL11.glLineWidth(1.5f);
        Tessellator t = Tessellator.instance;
        int used = 0, limit = previewLineBatchLimit(t);
        int difference = HologramNativeDifference.filter(state);
        if (channelCells != null && !channelCells.isEmpty()) {
            // The far side of a coil ring is still part of the visible slice.
            GL11.glDisable(GL11.GL_DEPTH_TEST);
            for (int i = channelCells.nextSetBit(0); i >= 0; i = channelCells.nextSetBit(i + 1)) {
                used = reserveOutline(t, used, limit);
                if (used == 24) t.setColorRGBA_F(.22f, 1f, .91f, .95f);
                emitWorldOutline(t, state.cells.get(i), null);
            }
            if (used != 0) t.draw();
            GL11.glEnable(GL11.GL_DEPTH_TEST);
            used = 0;
        }
        HologramWorldTools.range(rangeBox, 0, 0, 0);
        for (int index : marked) if (index >= 0 && index < state.cells.size()) {
            var cell = state.cells.get(index);
            if (!HologramNativeDifference.visible(difference, cell, visibleView == 1)) continue;
            used = reserveOutline(t, used, limit);
            if (sampleConflicts != null && sampleConflicts.get(index)) t.setColorRGBA_F(1, .25f, .21f, 1);
            else t.setColorRGBA_F(1, .85f, .35f, .95f);
            emitWorldOutline(t, cell, movingPreviewActive && movingOrdinals.get(index) ? moveOffset : null);
        }
        if (used != 0) t.draw();
        GL11.glEnable(GL11.GL_TEXTURE_2D);
    }

    private void drawNativeMarkers(HologramState state, int x, int y, int width, int height) {
        cachedMarkers.clear();
        lastPreviewRoleMarkers = lastPreviewAnchorMarkers = 0;
        Minecraft mc = Minecraft.getMinecraft();
        GL11.glDisable(GL11.GL_DEPTH_TEST);
        for (var nativeMarker : nativeMesh.markers()) {
            if (lastPreviewRoleMarkers >= 64 && !nativeMarker.cell.anchor) continue;
            String label = roleLabel(nativeMarker.cell);
            if (label.isEmpty()) continue;
            var point = projectedFrame.project(
                nativeMarker.x - state.data.getInteger("x"),
                nativeMarker.y - state.data.getInteger("y"),
                nativeMarker.z - state.data.getInteger("z"));
            if (point[0] < x || point[0] >= x + width || point[1] < y || point[1] >= y + height) continue;
            int w = mc.fontRenderer.getStringWidth(label), lx = (int) point[0] - w / 2, ly = (int) point[1] - 4;
            net.minecraft.client.gui.Gui.drawRect(lx - 2, ly - 1, lx + w + 2, ly + 10, 0xda102a34);
            mc.fontRenderer.drawStringWithShadow(label, lx, ly, nativeMarker.cell.anchor ? 0xffffbd : 0x9ceaf3);
            RoleMarker marker = new RoleMarker(state.cells.get(nativeMarker.ordinal), point, label);
            marker.left = lx - 2;
            marker.top = ly - 1;
            marker.right = lx + w + 2;
            marker.bottom = ly + 10;
            cachedMarkers.add(marker);
            lastPreviewRoleMarkers++;
            if (nativeMarker.cell.anchor) lastPreviewAnchorMarkers++;
        }
    }

    static Map<String, Number> previewTiming() {
        return PREVIEW_TIMINGS == null ? java.util.Collections.emptyMap() : PREVIEW_TIMINGS.snapshot();
    }

    /** Render-thread measurements collected only by the opt-in paired client probe. */
    private static final class PreviewTimings {

        private static final String[] STAGES = { "preparation", "glSetup", "hover", "materials", "nativeModels",
            "boundary", "outline", "overlays" };
        private final long[] elapsed = new long[STAGES.length], prefixTotals = new long[STAGES.length];
        private Object source;
        private long clock, prefixFrames, frames;
        private long prefixReplayedOutlineVertices, prefixRecordedOutlineBatches;
        private int outlineVertices, boundaryVertices, streamed;
        private int replayedOutlineVertices, recordedOutlineBatches;
        private long residentOutlineBytes;
        private long boundaryProjectionBytes, peakBoundaryProjectionBytes;
        private float outlineDensity, lineWidth;

        void begin(Object next) {
            if (source != next) {
                source = next;
                prefixFrames = frames = 0;
                prefixReplayedOutlineVertices = prefixRecordedOutlineBatches = 0;
                java.util.Arrays.fill(prefixTotals, 0);
            }
            clock = System.nanoTime();
        }

        void mark(int stage) {
            long now = System.nanoTime();
            elapsed[stage] = now - clock;
            clock = now;
        }

        void outline(float density, float width, int vertices, boolean stream, int boundary,
            MiaoVisonLiteOutline cache) {
            outlineDensity = density;
            lineWidth = width;
            outlineVertices = vertices;
            streamed = stream ? 1 : 0;
            boundaryVertices = boundary;
            replayedOutlineVertices = cache == null ? 0 : cache.replayedVertices();
            recordedOutlineBatches = cache == null ? 0 : cache.recordings();
            residentOutlineBytes = cache == null ? 0 : cache.retainedBytes();
        }

        void end(boolean complete) {
            boundaryProjectionBytes = peakBoundaryProjectionBytes = 0;
            frames++;
            if (complete) return;
            prefixFrames++;
            prefixReplayedOutlineVertices += replayedOutlineVertices;
            prefixRecordedOutlineBatches += recordedOutlineBatches;
            for (int i = 0; i < prefixTotals.length; i++) prefixTotals[i] += elapsed[i];
        }

        Map<String, Number> snapshot() {
            Map<String, Number> result = new LinkedHashMap<>();
            for (int i = 0; i < STAGES.length; i++) {
                result.put(STAGES[i] + "Nanos", elapsed[i]);
                result.put(STAGES[i] + "PrefixCumulativeNanos", prefixTotals[i]);
            }
            result.put("frames", frames);
            result.put("prefixFrames", prefixFrames);
            result.put("outlineDensity", outlineDensity);
            result.put("outlineVertices", outlineVertices);
            result.put("boundaryVertices", boundaryVertices);
            result.put("lineWidth", lineWidth);
            result.put("outlineStreamed", streamed);
            result.put("replayedOutlineVertices", replayedOutlineVertices);
            result.put("recordedOutlineBatches", recordedOutlineBatches);
            result.put("residentOutlineBytes", residentOutlineBytes);
            result.put("boundaryProjectionBytes", boundaryProjectionBytes);
            result.put("peakBoundaryProjectionBytes", peakBoundaryProjectionBytes);
            result.put("prefixReplayedOutlineVertices", prefixReplayedOutlineVertices);
            result.put("prefixRecordedOutlineBatches", prefixRecordedOutlineBatches);
            return result;
        }
    }

    /** A source-switch wait reuses only the already projected occupancy boundary, never the old native/face loops. */
    void waitingPreview(HologramState state) {
        // Retired sources cannot authorize an edit or draw a synthetic full-model wireframe.
        presentedState = displayedState = null;
        presentedFrame = null;
        presentedRequest = null;
    }

    /** Native blocks and linked TE previews consume the exact camera used by face projection and picking. */

    double[] project(double dx, double dy, double dz) {
        return presentedFrame == null ? new double[] { 0, 0 } : presentedFrame.projectScreen(dx, dy, dz);
    }

    double gridScale() {
        return presentedFrame == null ? 0 : presentedFrame.scale;
    }

    /** Use the same visible faces as selection, including the camera-facing placement side. */
    int[] pickAdjacentVoxel(int x, int y) {
        NativeHit hit = nativeHit(x, y);
        if (hit == null) return null;
        int[] normal = NORMALS[hit.side];
        return new int[] { hit.x + normal[0], hit.y + normal[1], hit.z + normal[2] };
    }

    /** Intersect the orthographic view ray with a horizontal plane at an absolute world Y. */
    int[] pickEmptyVoxel(HologramState state, int mx, int my, int planeY) {
        return pickEmptyVoxel(state, mx, my, planeY, true);
    }

    int[] pickEmptyVoxel(HologramState state, int mx, int my, int planeY, boolean adjacentOnly) {
        if (state == null || state != presentedState || presentedFrame == null) return null;
        double[] hit = presentedFrame.horizontalPlane(mx, my, (double) planeY - state.data.getInteger("y"));
        if (hit == null) return null;
        int x = state.data.getInteger("x") + (int) Math.floor(hit[0] + .5);
        int z = state.data.getInteger("z") + (int) Math.floor(hit[2] + .5);
        HologramState.Cell occupied = state.regions.at(x, planeY, z);
        if (occupied != null && !occupied.wantId.equals("minecraft:air")) return null;
        return !adjacentOnly || state.regions.withinMargin(x, planeY, z) ? new int[] { x, planeY, z } : null;
    }

    private void buildStructureBoxes(HologramState state) {
        structureBoxes.clear();
        // Snapshot geometry is immutable; rotating the camera only projects its cached bounds.
        if (structureBoundsState != state) {
            structureBoundsState = state;
            cachedStructureBounds = structureBounds(state);
            missingStructures.clear();
            if (state.nativeViewport != null) missingStructures.addAll(state.nativeViewport.missingStructures);
            else if (state.compactViewport != null && !state.topologyChanged)
                missingStructures.addAll(state.compactViewport.missingStructures);
            else if (!cachedStructureBounds.isEmpty()) for (HologramState.Cell cell : state.cells)
                if (cell.sourceMissing) missingStructures.addAll(cell.structureIds);
        }
        for (Map.Entry<String, int[]> entry : cachedStructureBounds.entrySet()) {
            int[] b = entry.getValue();
            double[][] box = new double[8][];
            for (int i = 0; i < 8; i++) box[i] = projectedFrame.projectScreen(
                VERTICES[i][0] < 0 ? b[0] - .55 : b[3] + .55,
                VERTICES[i][1] < 0 ? b[1] - .55 : b[4] + .55,
                VERTICES[i][2] < 0 ? b[2] - .55 : b[5] + .55);
            structureBoxes.put(entry.getKey(), box);
        }
        hintBoxes.clear();
        net.minecraft.nbt.NBTTagList hints = state.data.getTagList("hintAreas", 10);
        for (int i = 0; i < hints.tagCount(); i++) {
            net.minecraft.nbt.NBTTagCompound hint = hints.getCompoundTagAt(i);
            int[] b = hint.getIntArray("bounds");
            if (b.length != 6) continue;
            double[][] box = new double[8][];
            for (int v = 0; v < 8; v++) box[v] = projectedFrame.projectScreen(
                VERTICES[v][0] < 0 ? Math.min(b[0], b[3]) - .6 : Math.max(b[0], b[3]) + .6,
                VERTICES[v][1] < 0 ? Math.min(b[1], b[4]) - .6 : Math.max(b[1], b[4]) + .6,
                VERTICES[v][2] < 0 ? Math.min(b[2], b[5]) - .6 : Math.max(b[2], b[5]) + .6);
            hintBoxes.put((i + 1) + " · " + hint.getString("prompt"), box);
        }
    }

    /** Pure shared-wall bounds calculation; one cell can extend several structures without duplicate mesh cells. */
    Map<String, int[]> structureBounds(HologramState state) {
        if (state.nativeViewport != null) return state.nativeViewport.structureBounds;
        if (state.compactViewport != null && !state.topologyChanged) {
            boolean membershipsChanged = false;
            for (var before : state.changedPreviousCells) {
                if (before.index < state.cells.size()
                    && !before.structureIds.equals(state.cells.get(before.index).structureIds)) {
                    membershipsChanged = true;
                    break;
                }
            }
            if (!membershipsChanged) return state.compactViewport.structureBounds;
        }
        if (state.structureMembers.isEmpty()
            || (state.structureMembers.size() == 1 && state.structureMembers.containsKey("")))
            return java.util.Collections.emptyMap();
        Map<String, int[]> bounds = new LinkedHashMap<>();
        for (HologramState.Cell cell : state.cells) for (String structureId : cell.structureIds) {
            int[] b = bounds.get(structureId);
            if (b == null) {
                b = new int[] { cell.dx, cell.dy, cell.dz, cell.dx, cell.dy, cell.dz };
                bounds.put(structureId, b);
            }
            b[0] = Math.min(b[0], cell.dx);
            b[1] = Math.min(b[1], cell.dy);
            b[2] = Math.min(b[2], cell.dz);
            b[3] = Math.max(b[3], cell.dx);
            b[4] = Math.max(b[4], cell.dy);
            b[5] = Math.max(b[5], cell.dz);
        }
        return bounds;
    }

    String hintAt(int mx, int my) {
        if (presentedState == null || presentedFrame == null) return "";
        for (Map.Entry<String, double[][]> entry : hintBoxes.entrySet()) for (int[] edge : EDGES) {
            double[] a = entry.getValue()[edge[0]], b = entry.getValue()[edge[1]];
            if (HologramGizmo.distance(mx, my, a[0], a[1], b[0], b[1]) <= 5) return entry.getKey();
        }
        return "";
    }

    String pickStructure(int mx, int my) {
        if (presentedState == null || presentedFrame == null) return "";
        String result = "";
        double best = 5;
        for (Map.Entry<String, double[][]> entry : structureBoxes.entrySet()) for (int[] edge : EDGES) {
            double[] a = entry.getValue()[edge[0]], b = entry.getValue()[edge[1]];
            double distance = HologramGizmo.distance(mx, my, a[0], a[1], b[0], b[1]);
            if (distance < best) {
                result = entry.getKey();
                best = distance;
            }
        }
        return result;
    }

    /** Exact coordinates also preserve virtual previews outside normal world height. */

    boolean replacementPickReady(HologramState state, int view) {
        String full = com.miaokatze.gtmb.hologram.HologramStockNativeWire.REPLACEMENT_FULL;
        if (!state.data.getBoolean(full) && (presentedState == null || !presentedState.data.getBoolean(full)))
            return true;
        return previewSubmitted && visibleView == view
            && HologramNativeDifference.sameTarget(state, presentedState)
            && HologramNativeDifference.filter(presentedState) == HologramNativeDifference.filter(state);
    }

    int pick(int x, int y) {
        if (presentedState == null || presentedFrame == null) return -1;
        for (RoleMarker marker : cachedMarkers)
            if (x >= marker.left && x < marker.right && y >= marker.top && y < marker.bottom)
                return pickTargetIndex(marker.cell.index);
        NativeHit hit = nativeHit(x, y);
        return hit == null ? -1 : pickTargetIndex(hit.ordinal);
    }

    private static final class NativeHit {

        final int ordinal, x, y, z, side;

        NativeHit(int ordinal, int x, int y, int z, int side) {
            this.ordinal = ordinal;
            this.x = x;
            this.y = y;
            this.z = z;
            this.side = side;
        }
    }

    /** Query only intersected occupied sections. No screen-space Face array or full model projection. */
    private NativeHit nativeHit(int mx, int my) {
        if (presentedFrame == null || presentedState == null
            || nativeGeometry == null
            || !previewSubmitted
            || !presentedFrame.coordinates.contains(mx, my)) return null;
        if (nativePickRequest != null && mx == nativePickX
            && my == nativePickY
            && nativePickRequest.matches(
                presentedState,
                presentedRequest.x,
                presentedRequest.y,
                presentedRequest.width,
                presentedRequest.height,
                presentedRequest.yaw,
                presentedRequest.pitch,
                presentedRequest.zoom,
                presentedRequest.panX,
                presentedRequest.panY,
                presentedRequest.panZ,
                presentedRequest.layer,
                presentedRequest.view,
                presentedRequest.empty,
                presentedRequest.clean))
            return nativePickResult;
        var f = presentedFrame;
        var base = f.basis.ray(f.projection, f.coordinates.ndcX(mx), f.coordinates.ndcY(my));
        var ray = new com.miaokatze.miaokatzecore.api.camera.CameraRay(
            base.originX() + presentedState.data.getInteger("x") + .5,
            base.originY() + presentedState.data.getInteger("y") + .5,
            base.originZ() + presentedState.data.getInteger("z") + .5,
            base.directionX(),
            base.directionY(),
            base.directionZ());
        double[] best = { Double.MAX_VALUE };
        NativeHit[] result = { null };
        int difference = HologramNativeDifference.filter(presentedState);
        for (var section : nativeGeometry.sections()) {
            double sx = (double) section.x * 16, sy = (double) section.y * 16, sz = (double) section.z * 16;
            double sectionHit = com.miaokatze.miaokatzecore.api.camera.CameraIntersections
                .aabb(ray, sx, sy, sz, sx + 16, sy + 16, sz + 16, 0, best[0]);
            if (Double.isNaN(sectionHit)) continue;
            nativeGeometry.visit(section, 0, nativeGeometry.sectionSize(section), (ordinal, x, y, z, c) -> {
                boolean current = visibleView == 1 || presentedState.data.getInteger("mode") == 2;
                if (!HologramNativeDifference.visible(difference, c, current) || c.status.equals("removed")
                    || (visibleView == 2 && (c.completed() || c.status.equals("satisfied")))
                    || !c.anchor && visibleLayer != Integer.MAX_VALUE
                        && y - presentedState.data.getInteger("y") != visibleLayer)
                    return;
                Block block = c.block(HologramNativeDifference.renderActual(c, current));
                if (block == null || block == Blocks.air || HologramNativeRenderRegistry.invisible(c, current)) return;
                double box = com.miaokatze.miaokatzecore.api.camera.CameraIntersections
                    .aabb(ray, x, y, z, x + 1.0, y + 1.0, z + 1.0, 0, best[0]);
                if (Double.isNaN(box)) return;
                double minX = block.getBlockBoundsMinX(), minY = block.getBlockBoundsMinY(),
                    minZ = block.getBlockBoundsMinZ();
                double maxX = block.getBlockBoundsMaxX(), maxY = block.getBlockBoundsMaxY(),
                    maxZ = block.getBlockBoundsMaxZ();
                double hit;
                double[] distances;
                try {
                    block.setBlockBoundsBasedOnState(nativeMesh.access(), x, y, z);
                    hit = com.miaokatze.miaokatzecore.api.camera.CameraIntersections.aabb(
                        ray,
                        x + block.getBlockBoundsMinX(),
                        y + block.getBlockBoundsMinY(),
                        z + block.getBlockBoundsMinZ(),
                        x + block.getBlockBoundsMaxX(),
                        y + block.getBlockBoundsMaxY(),
                        z + block.getBlockBoundsMaxZ(),
                        0,
                        best[0]);
                    if (Double.isNaN(hit) || hit >= best[0]) return;
                    double hx = ray.originX() + hit * ray.directionX() - x;
                    double hy = ray.originY() + hit * ray.directionY() - y;
                    double hz = ray.originZ() + hit * ray.directionZ() - z;
                    distances = new double[] { Math.abs(hy - block.getBlockBoundsMinY()),
                        Math.abs(hy - block.getBlockBoundsMaxY()), Math.abs(hz - block.getBlockBoundsMinZ()),
                        Math.abs(hz - block.getBlockBoundsMaxZ()), Math.abs(hx - block.getBlockBoundsMinX()),
                        Math.abs(hx - block.getBlockBoundsMaxX()) };
                } finally {
                    block.setBlockBounds(
                        (float) minX,
                        (float) minY,
                        (float) minZ,
                        (float) maxX,
                        (float) maxY,
                        (float) maxZ);
                }
                int side = 0;
                for (int i = 1; i < 6; i++) if (distances[i] < distances[side]) side = i;
                best[0] = hit;
                result[0] = new NativeHit(ordinal, x, y, z, side);
            });
        }
        nativePickRequest = presentedRequest;
        nativePickX = mx;
        nativePickY = my;
        nativePickResult = result[0];
        return result[0];
    }

    private int pickTargetIndex(int index) {
        if (!presentedState.data.getBoolean("controllerSiteDisplay")) return index;
        HologramState target = controllerSitePickTarget;
        return target != null && target.controllerView(1) == presentedState
            ? presentedState.matchingIndex(target, index)
            : -1;
    }

    static String roleLabel(HologramState.Cell cell) {
        if (cell.anchor || "controller".equals(cell.role)) return projectorOr("native_common.role.controller", "控制器");
        if (hatchStack(cell.actualStack) || hatchStack(cell.targetStack))
            return projectorOr("native_common.role.hatch", "仓室");
        if (cell.role.contains("interface")) return projectorOr("native_common.role.interface", "接口");
        return "";
    }

    private static boolean hatchStack(ItemStack stack) {
        if (stack == null || !(stack.getItem() instanceof ItemMachines)) return false;
        int id = stack.getItemDamage();
        return id >= 0 && id < gregtech.api.GregTechAPI.METATILEENTITIES.length
            && gregtech.api.GregTechAPI.METATILEENTITIES[id] instanceof gregtech.api.metatileentity.implementations.MTEHatch;
    }

    private boolean previewVisible(HologramState.Cell c, int layer, int view, boolean current) {
        return previewVisible(c, layer, view, current, showEmptyCells);
    }

    static boolean previewVisible(HologramState.Cell c, int layer, int view, boolean current, boolean showEmptyCells) {
        if (c.status.equals("removed") || view == 2 && (c.completed() || c.status.equals("satisfied"))) return false;
        if (current && c.capturedNativeTarget() != null && c.localObservationMissing()) return false;
        if (HologramNativeRenderRegistry.invisible(c, current)) return false;
        boolean empty = !c.anchor && !c.iconOnly && (current ? c.id : c.wantId).equals("minecraft:air");
        return (!empty || showEmptyCells) && (c.anchor || c.dy == layer || layer == Integer.MAX_VALUE);
    }

    /**
     * Immutable input of one projected/presented frame. UI admission reads scalars, never builds another string key.
     */
    private static final class PreviewRequest {

        final HologramState state;
        final int x, y, width, height, layer, view;
        final double yaw, pitch, zoom, panX, panY, panZ;
        final boolean empty, clean;

        PreviewRequest(HologramState state, int x, int y, int width, int height, double yaw, double pitch, double zoom,
            double panX, double panY, double panZ, int layer, int view, boolean empty, boolean clean) {
            this.state = state;
            this.x = x;
            this.y = y;
            this.width = width;
            this.height = height;
            this.yaw = yaw;
            this.pitch = pitch;
            this.zoom = zoom;
            this.panX = panX;
            this.panY = panY;
            this.panZ = panZ;
            this.layer = layer;
            this.view = view;
            this.empty = empty;
            this.clean = clean;
        }

        PreviewRequest forState(HologramState next) {
            return new PreviewRequest(
                next,
                x,
                y,
                width,
                height,
                yaw,
                pitch,
                zoom,
                panX,
                panY,
                panZ,
                layer,
                view,
                empty,
                clean);
        }

        boolean sameGeometry(HologramState state, int layer, int view, boolean empty, boolean clean) {
            return this.state == state && this.layer == layer
                && this.view == view
                && this.empty == empty
                && this.clean == clean;
        }

        boolean sameCamera(int x, int y, int width, int height, double yaw, double pitch, double zoom, double panX,
            double panY, double panZ) {
            return this.x == x && this.y == y
                && this.width == width
                && this.height == height
                && this.yaw == yaw
                && this.pitch == pitch
                && this.zoom == zoom
                && this.panX == panX
                && this.panY == panY
                && this.panZ == panZ;
        }

        boolean matches(HologramState state, int x, int y, int width, int height, double yaw, double pitch, double zoom,
            double panX, double panY, double panZ, int layer, int view, boolean empty, boolean clean) {
            return sameGeometry(state, layer, view, empty, clean)
                && sameCamera(x, y, width, height, yaw, pitch, zoom, panX, panY, panZ);
        }
    }

    /** Only render-thread code resolves an appearance. Lite receives the region view and the resolved flags. */

    /** Client render-thread cursor: each cell invokes the existing native/texture path exactly once. */

    /** Projects only newly prepared cells; camera changes reuse native/material preparation and restart this cursor. */

    /** Pure voxel occupancy; no registry, textures, native tile factory or GL is queried. */

    /**
     * Each of the three edge directions reads the surrounding eight voxels from one plane through the occupied cell.
     */
    static final class BoundaryNeighborhood {

        private static final int[][] OFFSETS = { { -1, 0, 0 }, { 1, 0, 0 }, { 0, -1, 0 }, { 0, 1, 0 }, { 0, 0, -1 },
            { 0, 0, 1 }, { -1, -1, 0 }, { 1, -1, 0 }, { -1, 1, 0 }, { 1, 1, 0 }, { -1, 0, -1 }, { 1, 0, -1 },
            { -1, 0, 1 }, { 1, 0, 1 }, { 0, -1, -1 }, { 0, 1, -1 }, { 0, -1, 1 }, { 0, 1, 1 } };

        // Only the editor's region/BitSet path needs a per-local-position address table.
        private static final class RegionAddresses {

            static final int[] VALUES = buildAddresses();
        }

        private static final class EdgeMasks {

            static final short[][] VALUES = buildEdgeMasks();
        }

        private BoundaryNeighborhood() {}

        static int edges(java.util.BitSet[] regions, int local) {
            int occupied = 0, start = local * OFFSETS.length;
            for (int i = 0; i < OFFSETS.length; i++) {
                int address = RegionAddresses.VALUES[start + i];
                java.util.BitSet region = regions[address >>> 12];
                if (region != null && region.get(address & 4095)) occupied |= 1 << i;
            }
            return edgeMask(occupied);
        }

        /** The world's twelve edges touch only the center and eighteen distinct neighbors. */
        static int worldEdges(int x, int y, int z, HologramSelectionOutline.Occupancy cells) {
            if (!cells.contains(x, y, z)) return 0;
            int occupied = 0;
            for (int i = 0; i < OFFSETS.length; i++) {
                int[] offset = OFFSETS[i];
                if (cells.contains(x + offset[0], y + offset[1], z + offset[2])) occupied |= 1 << i;
            }
            return edgeMask(occupied);
        }

        private static int edgeMask(int occupied) {
            // An isolated block (including a one-block cold projection) needs no lookup table.
            if (occupied == 0) return (1 << EDGES.length) - 1;
            int yz = (occupied >>> 2 & 15) | (occupied >>> 10 & 240);
            int xz = (occupied & 3) | (occupied >>> 2 & 12) | (occupied >>> 6 & 240);
            int xy = (occupied & 15) | (occupied >>> 2 & 240);
            return EdgeMasks.VALUES[0][yz] | EdgeMasks.VALUES[1][xz] | EdgeMasks.VALUES[2][xy];
        }

        private static int[] buildAddresses() {
            int[] addresses = new int[4096 * OFFSETS.length];
            for (int local = 0; local < 4096; local++) {
                for (int i = 0; i < OFFSETS.length; i++) {
                    int[] offset = OFFSETS[i];
                    int x = (local >>> 8) + offset[0], y = (local >>> 4 & 15) + offset[1], z = (local & 15) + offset[2];
                    int region = ((x >> 4) + 1) * 9 + ((y >> 4) + 1) * 3 + (z >> 4) + 1;
                    addresses[local * OFFSETS.length + i] = region << 12
                        | (((x & 15) << 8) | ((y & 15) << 4) | (z & 15));
                }
            }
            return addresses;
        }

        private static short[][] buildEdgeMasks() {
            short[][] masks = new short[3][256];
            for (int edge = 0; edge < EDGES.length; edge++) {
                double[] a = VERTICES[EDGES[edge][0]], b = VERTICES[EDGES[edge][1]];
                int axis = a[0] != b[0] ? 0 : a[1] != b[1] ? 1 : 2;
                int x = (int) (Math.min(a[0], b[0]) + .5), y = (int) (Math.min(a[1], b[1]) + .5),
                    z = (int) (Math.min(a[2], b[2]) + .5);
                for (int mask = 0; mask < 256; mask++) {
                    int occupied = mask;
                    if (HologramSelectionOutline.ownsEdge(
                        0,
                        0,
                        0,
                        x,
                        y,
                        z,
                        axis,
                        (px, py, pz) -> planeContains(axis == 0 ? py : px, axis == 2 ? py : pz, occupied)))
                        masks[axis][mask] |= 1 << edge;
                }
            }
            return masks;
        }

        private static boolean planeContains(int u, int v, int occupied) {
            if (u == 0 && v == 0) return true;
            int bit = v == 0 ? (u > 0 ? 1 : 0) : u == 0 ? (v > 0 ? 3 : 2) : 4 + (u > 0 ? 1 : 0) + (v > 0 ? 2 : 0);
            return (occupied & 1 << bit) != 0;
        }
    }

    static int boundaryEdges(int cellX, int cellY, int cellZ, HologramSelectionOutline.Occupancy cells) {
        int result = 0;
        for (int edge = 0; edge < EDGES.length; edge++) {
            double[] a = VERTICES[EDGES[edge][0]], b = VERTICES[EDGES[edge][1]];
            int axis = a[0] != b[0] ? 0 : a[1] != b[1] ? 1 : 2;
            int x = cellX + (int) (Math.min(a[0], b[0]) + .5), y = cellY + (int) (Math.min(a[1], b[1]) + .5),
                z = cellZ + (int) (Math.min(a[2], b[2]) + .5);
            if (HologramSelectionOutline.ownsEdge(cellX, cellY, cellZ, x, y, z, axis, cells)) result |= 1 << edge;
        }
        return result;
    }

    private static final class RoleMarker {

        final HologramState.Cell cell;
        final String label;
        private final double[] points;
        double x, y;
        int left, top, right, bottom;

        RoleMarker(HologramState.Cell cell, double[] points, String label) {
            this.cell = cell;
            this.label = label;
            this.points = points;
            reproject();
        }

        void reproject() {
            double sx = 0, sy = 0;
            for (int at = 0; at < points.length; at += 3) {
                sx += points[at];
                sy += points[at + 1];
            }
            x = sx / (points.length / 3);
            y = sy / (points.length / 3);
        }
    }

    static void world(HologramState state, float partialTicks, int projectionLayer) {
        if (WORLD_SESSION.contextChanged()) releaseWorld();
        worldState = state;
        nativeWorldMesh.draw(state, partialTicks, projectionLayer);
        worldRenderWitness = nativeWorldMesh.witness();
    }

    /** Opt-in observation of the state and translation actually consumed by a submitted world list. */
    static WorldRenderWitness lastWorldRenderWitness() {
        return worldRenderWitness;
    }

    static final class WorldRenderWitness {

        final HologramState state;
        final String session;
        final long revision, generation;
        final int anchorX, anchorY, anchorZ, lists, geometry, ghosts, outlineColor;
        final double offsetX, offsetY, offsetZ;
        final boolean moving;

        WorldRenderWitness(HologramState state, int[] anchor, double offsetX, double offsetY, double offsetZ,
            long generation, int lists) {
            this.state = state;
            session = state.session;
            revision = state.data.getLong("planRevision");
            this.generation = generation;
            this.lists = lists;
            moving = anchor != null;
            anchorX = moving ? anchor[0] : state.data.getInteger("x");
            anchorY = moving ? anchor[1] : state.data.getInteger("y");
            anchorZ = moving ? anchor[2] : state.data.getInteger("z");
            this.offsetX = offsetX;
            this.offsetY = offsetY;
            this.offsetZ = offsetZ;
            geometry = lastWorldGeometry;
            ghosts = lastWorldGhosts;
            outlineColor = lastWorldPlacementOutlineColor;
        }

        int[] anchor() {
            return moving ? new int[] { anchorX, anchorY, anchorZ } : null;
        }
    }

    /** Integer pose and pivot shared by the world projection and its region bounds. */
    static final class WorldTransform {

        final int x, y, z;
        final HologramPreviewPose pose;
        final int[] pivot;

        WorldTransform(int x, int y, int z, HologramPreviewPose pose, int[] pivot) {
            this.x = x;
            this.y = y;
            this.z = z;
            this.pose = pose;
            this.pivot = pivot.clone();
        }

        boolean same(WorldTransform other) {
            return other != null && x == other.x
                && y == other.y
                && z == other.z
                && pose == other.pose
                && java.util.Arrays.equals(pivot, other.pivot);
        }

    }

    static int placementOutlineColor(HologramState state) {
        return HologramClient.positionLocked(state) ? 0x66d9ef : 0x70e69a;
    }

    /** Rebuild only affected cached groups; visual receipts never replace snapshot cells. */
    static void jobVisualChanged(HologramState state, int[] indices) {
        nativeWorldMesh.jobVisualChanged(state, indices);
    }

    void nativeSnapshotChanged() {
        previewState = null;
        visibleState = null;
    }

    /** Seed the small authoritative region directory, not the contents of all regions. */

    /**
     * Prioritize the camera's neighborhood, not the first file row. Drain only a bounded
     * number of remaining directory records per frame, leaving time for actual visible geometry.
     */

    private static int previewBatchLimit(Tessellator tess) {
        if (!(tess instanceof DirectTessellator)) return 4092;
        int bytesPerVertex = ((DirectTessellator) tess).getVertexFormat()
            .getVertexSize();
        return Math.min(4092, ((0x20000 * 4 - 32 * 4) / bytesPerVertex) & ~3);
    }

    static int previewLineBatchLimit(Tessellator tess) {
        // The exact vanilla/Angelica raw layout is eight ints per vertex. 16368 vertices leave 128 ints of headroom
        // below the large-buffer shrink threshold, including addVertex's 32-int reservation. Full boxes still fit.
        return tess.getClass() == Tessellator.class ? 16368 : previewBatchLimit(tess);
    }

    /** Physical framebuffer pixels between adjacent voxel corners; a head-on collapsed axis is ignored. */
    static float previewOutlineDensity(double xPixels, double yPixels, double zPixels) {
        double spacing = Double.POSITIVE_INFINITY;
        if (xPixels > 1e-6) spacing = Math.min(spacing, xPixels);
        if (yPixels > 1e-6) spacing = Math.min(spacing, yPixels);
        if (zPixels > 1e-6) spacing = Math.min(spacing, zPixels);
        return spacing == Double.POSITIVE_INFINITY ? 0 : (float) Math.max(0, Math.min(1, (spacing - 2) / 4));
    }

    static float previewOutlineAlpha(boolean chosen, boolean problem) {
        return chosen ? 1 : problem ? .45f : 0;
    }

    static int previewOutlineVertices(boolean chosen, boolean problem) {
        return chosen || problem ? 24 : 0;
    }

    /** A missing site block is an ordinary unbuilt target; source/resource failures are separate evidence. */
    static boolean problemOutline(HologramState state, HologramState.Cell cell) {
        return problemOutline(state, cell.index, cell, false);
    }

    static boolean problemOutline(HologramState state, int ordinal, HologramState.Cell cell, boolean current) {
        if (current) return HologramJobVisuals.failed(state, ordinal);
        if (cell.sourceMissing || cell.missingBlock) return true;
        String status = HologramJobVisuals.status(state, ordinal, cell);
        return switch (status) {
            case "occupied", "blocked", "failed", "invalid", "conflict" -> true;
            // Unsupported also covers unread chunks and unresolved native candidates. Only a failed
            // execution receipt proves failure; resource/model evidence is checked independently below.
            case "unsupported", "unknown" -> HologramJobVisuals.failed(state, ordinal);
            case "protected" -> !cell.anchor;
            case "missing" -> HologramJobVisuals.failed(state, ordinal) || !"missing".equals(cell.status);
            default -> false;
        };
    }

    private static boolean problemOutline(HologramState state, HologramState.Cell cell, boolean current) {
        // Site rendering describes the actual block. A mismatching/unresolved planned target or
        // unavailable template source cannot turn an otherwise valid installed model into a failure.
        return problemOutline(state, cell.index, cell, current);
    }

    /** Material fallback is not evidence of failure when its actual submitted icon samples are valid. */
    static boolean previewProblemOutline(HologramState state, HologramState.Cell cell, boolean empty,
        Boolean completeMaterial) {
        return previewProblemOutline(state, cell, empty, completeMaterial, false);
    }

    static boolean previewProblemOutline(HologramState state, HologramState.Cell cell, boolean empty,
        Boolean completeMaterial, boolean current) {
        // null means preparation has not supplied a model/material result, not a failed resource lookup.
        return problemOutline(state, cell, current) || !empty && Boolean.FALSE.equals(completeMaterial);
    }

    @FunctionalInterface
    interface OutlineLines {

        void line(double ax, double ay, double az, double bx, double by, double bz);
    }

    /** The actual UI submission boundary, shared by streamed and ordinary tessellation. */
    static int emitPreviewOutline(OutlineLines lines, HologramState state, HologramState.Cell cell, boolean empty,
        Boolean completeMaterial, boolean chosen, double[] points, double depthScale) {
        return emitPreviewOutline(lines, state, cell, empty, completeMaterial, chosen, points, depthScale, false);
    }

    static int emitPreviewOutline(OutlineLines lines, HologramState state, HologramState.Cell cell, boolean empty,
        Boolean completeMaterial, boolean chosen, double[] points, double depthScale, boolean current) {
        if (!chosen && !previewProblemOutline(state, cell, empty, completeMaterial, current)) return 0;
        for (int[] edge : EDGES) {
            int a = edge[0] * 3, b = edge[1] * 3;
            lines.line(
                points[a],
                points[a + 1],
                points[a + 2] * depthScale + .15,
                points[b],
                points[b + 1],
                points[b + 2] * depthScale + .15);
        }
        return 24;
    }

    /** Projected bounds still serve picking even when their ordinary decoration is suppressed. */
    static int emitStructureOutline(Tessellator tess, double[][] box, String id, String selected, Set<String> missing) {
        if (!id.equals(selected) && !missing.contains(id)) return 0;
        for (int[] edge : EDGES) {
            double[] a = box[edge[0]], b = box[edge[1]];
            tess.addVertex(a[0], a[1], 1);
            tess.addVertex(b[0], b[1], 1);
        }
        return 24;
    }

    /** Reserve all twelve edges before adding the first vertex. A restart clears tessellator color. */
    static int reserveOutline(Tessellator tess, int used, int limit) {
        if (used + 24 > limit) {
            tess.draw();
            used = 0;
        }
        if (used == 0) tess.startDrawing(GL11.GL_LINES);
        return used + 24;
    }

    static void emitSelectionEdges(Tessellator tess, int x, int y, int z, int mask) {
        for (int i = 0; i < EDGES.length; i++) {
            if ((mask & 1 << i) == 0) continue;
            for (int v : EDGES[i])
                tess.addVertex(x + .5 + VERTICES[v][0], y + .5 + VERTICES[v][1], z + .5 + VERTICES[v][2]);
        }
    }

    static void emitWorldOutline(Tessellator tess, HologramState.Cell cell, int[] offset) {
        double x = cell.x + .5 + (offset == null ? 0 : offset[0]);
        double y = cell.y + .5 + (offset == null ? 0 : offset[1]);
        double z = cell.z + .5 + (offset == null ? 0 : offset[2]);
        for (int[] edge : EDGES) for (int vertex : edge)
            tess.addVertex(x + VERTICES[vertex][0], y + VERTICES[vertex][1], z + VERTICES[vertex][2]);
    }
}
