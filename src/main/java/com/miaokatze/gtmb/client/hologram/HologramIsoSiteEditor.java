// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.

package com.miaokatze.gtmb.client.hologram;

import java.io.IOException;
import java.util.Collections;

import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraftforge.common.util.ForgeDirection;

import com.miaokatze.miaokatzecore.api.camera.ViewportCoordinates;
import com.miaokatze.miaokatzecore.client.camera.CameraOverlay;

/** HUD selections are private pending choices. Apply only rebuilds the native declaration. */
final class HologramIsoSiteEditor implements CameraOverlay {

    private final HologramIsoSite site;
    private HologramState source;
    private final HologramEditHistory<NBTTagCompound> history = new HologramEditHistory<>();
    private NBTTagCompound previous, requested;
    private Boolean traveling;
    private HologramControllerSelection selection;
    private int[] offsets = new int[0];

    void restoreOnLoad(int[] seed) {
        offsets = seed;
        source = null;
    }

    HologramControllerSelection presented(HologramState state) {
        return source == state ? selection : null;
    }

    HologramControllerSelection selection() {
        pull();
        return selection;
    }

    private HologramState.Cell cell;
    private int group, option = -1, candidate = -1, facing = -1, pressX, pressY, oldFacing;
    private long revision;
    private boolean capture, batchSelected;

    HologramIsoSiteEditor(HologramIsoSite site) {
        this.site = site;
    }

    NBTTagCompound capability() {
        if (source == null) return null;
        var caps = source.data.getTagList("capabilities", 10);
        return group >= 0 && group < caps.tagCount() ? caps.getCompoundTagAt(group) : null;
    }

    boolean allowed(NBTTagCompound cap) {
        if (cap == null || !cap.getBoolean("editable")
            || cap.getTagList("options", 10)
                .tagCount() == 0
            || "hatchCandidate".equals(cap.getString("kind"))) return false;
        return !site.screen.ui.config.replacementEditing() || !"presence".equals(cap.getString("kind"));
    }

    private void normalize(int direction) {
        if (source == null) return;
        var caps = source.data.getTagList("capabilities", 10);
        for (int i = 0; i < caps.tagCount(); i++) {
            if (allowed(capability())) {
                option = HologramChannelChoices.selected(capability());
                return;
            }
            group = Math.floorMod(group + direction, caps.tagCount());
        }
        option = -1;
    }

    private void pull() {
        var now = site.displayed();
        if (now == source) return;
        source = now;
        cell = null;
        candidate = facing = -1;
        cancel();
        selection = null;
        if (source != null) {
            if (requested != null) {
                var accepted = site.screen.isoSiteSettings();
                if (accepted != null && HologramScreen.sameControllerTargetInput(accepted, requested)) {
                    if (traveling == null) history.record(previous);
                    else history.travel(traveling, previous);
                }
                requested = previous = null;
                traveling = null;
            }
            normalize(1);
            selection = new HologramControllerSelection(source, site.screen.ui.preview.selection(), offsets);
            try {
                selectionChanged();
            } catch (IOException invalid) {
                cell = null;
            }
        }
    }

    private ItemStack model() {
        return cell != null && candidate >= 0 && candidate < cell.candidates.size() ? cell.candidates.get(candidate)
            : null;
    }

    HologramState.Cell selectedCell() {
        return source != null && source == site.displayed() ? cell : null;
    }

    boolean pending() {
        // Overview/difference may be opened while one tab has an unapplied choice.
        return source != null && site.displayed() == source && (pendingChannel() || pendingHatch());
    }

    private boolean pendingChannel() {
        return allowed(capability()) && option >= 0 && HologramChannelChoices.selected(capability()) != option;
    }

    private boolean pendingHatch() {
        if (selection != null && selection.multi()) return batchSelected && model() != null;
        return model() != null && cell != null
            && (!HologramLocalControllerEdits.matchesCandidate(cell.targetStack, model())
                || facing != cell.hatchFacing);
    }

    int selected(boolean groups) {
        return groups ? group : site.page == HologramIsoSite.Page.HATCH ? candidate : option;
    }

    int facing() {
        return facing;
    }

    void choose(boolean groups, int index) {
        if (!site.editable() || source == null || source != site.displayed()) return;
        if (groups) {
            group = index;
            normalize(1);
        } else if (site.page == HologramIsoSite.Page.CHANNEL && allowed(capability())) {
            option = index;
        } else if (site.page == HologramIsoSite.Page.HATCH && cell != null
            && index >= 0
            && index < cell.candidates.size()) {
                var stack = cell.candidates.get(index);
                try {
                    if (!HologramLocalControllerEdits.isNativeHatch(stack)
                        || site.screen.siteFacings(cell, stack).length == 0)
                        throw HologramIsoDeclaration.invalidChoice();
                    batchSelected = selection.multi();
                    candidate = index;
                    facing = HologramLocalControllerEdits.matchesCandidate(cell.targetStack, stack) ? cell.hatchFacing
                        : -1;
                } catch (IOException unavailable) {
                    HologramClient.selectionNotice(HologramIsoSite.tr("recheck", "候选或现场已变化，请重新选择。"));
                }
            }
    }

    boolean dirtyChoice() {
        return site.page == HologramIsoSite.Page.CHANNEL ? pendingChannel()
            : site.page == HologramIsoSite.Page.HATCH && pendingHatch();
    }

    void populate(HologramDockFace face) {
        pull();
        face.beginSitePage(site.page, site.page == HologramIsoSite.Page.DIFFERENCE ? site.impact.extent() : null);
        face.siteLine = site.summary();
        face.siteDetail = site.page == HologramIsoSite.Page.DIFFERENCE ? site.difference.sample()
            : site.screen.nativeStatusCaption();
        if (site.page == HologramIsoSite.Page.DIFFERENCE && site.impact.caption() != null)
            face.siteDetail = site.impact.caption();
        face.siteCanEdit = site.editable();
        face.siteCanApply = dirtyChoice();
        if (face.field && source == null
            && (site.page == HologramIsoSite.Page.CHANNEL || site.page == HologramIsoSite.Page.HATCH)) {
            face.siteAux = site.screen.nativeStatusCaption();
            face.siteNext = HologramClient.text("field.loading", "…");
            return;
        }
        if (site.page == HologramIsoSite.Page.CHANNEL) {
            var cap = capability();
            face.siteAux = allowed(cap) ? site.screen.ui.config.capabilityLabel(cap)
                : HologramIsoSite.tr("none", "无可用项");
            var options = cap == null ? null : cap.getTagList("options", 10);
            face.siteNext = options != null && option >= 0 && option < options.tagCount()
                ? site.screen.ui.config.capabilityOptionLabel(options.getCompoundTagAt(option))
                : HologramIsoSite.tr("option", "候选");
            face.siteDetail = HologramIsoSite.tr("groupEffect", "%1$s · %2$s", face.siteAux, face.siteNext);
        } else if (site.page == HologramIsoSite.Page.HATCH) {
            face.siteAux = cell == null ? HologramIsoSite.tr("select", "点选投影格")
                : cell.dx + "," + cell.dy + "," + cell.dz;
            if (face.field && cell != null && facing >= 0)
                face.siteAux += " · " + site.screen.ui.config.directionName(facing);
            face.siteNext = model() == null ? HologramIsoSite.tr("none", "无可用项") : model().getDisplayName();
            face.siteDetail = selection != null && selection.multi()
                ? HologramUiText.projectorOr("native.palette.batch", "%s 格 · 保留各自朝向", selection.cells.size())
                : HologramIsoSite.tr(
                    "cellEffect",
                    "%1$s · %2$s",
                    face.siteNext,
                    facing < 0 ? HologramIsoSite.tr("natural", "原生") : site.screen.ui.config.directionName(facing));
        }
    }

    void action(HologramDockFace.Action action) {
        if (HologramIsoSite.get() != site) return;
        pull();
        try {
            switch (action) {
                case SITE_OVERVIEW -> site.page = HologramIsoSite.Page.OVERVIEW;
                case SITE_DIFFERENCE -> site.page = HologramIsoSite.Page.DIFFERENCE;
                case SITE_CHANNEL -> {
                    site.page = HologramIsoSite.Page.CHANNEL;
                    int index = selection == null ? -1 : selection.uniqueChannel();
                    if (index >= 0 && !pendingChannel()) choose(true, index);
                }
                case SITE_HATCH -> site.page = HologramIsoSite.Page.HATCH;
                case SITE_LEAVE -> HologramIsoSite.clear(false);
                case SITE_REVIEW -> site.openReview();
                case SITE_GROUP, SITE_NEXT, SITE_BACK, SITE_STEP -> {
                    if (!site.editable() || source == null) return;
                    if (site.page == HologramIsoSite.Page.CHANNEL) channelControl(action);
                    if (site.page == HologramIsoSite.Page.HATCH) hatchControl(action);
                }
                case SITE_APPLY -> apply();
                default -> {}
            }
        } catch (IOException rejected) {
            HologramClient.selectionNotice(HologramNativeUiText.reason(rejected.getMessage()));
        } catch (RuntimeException invalid) {
            HologramClient.selectionNotice(HologramIsoSite.tr("recheck", "候选或现场已变化，请重新选择。"));
        }
    }

    private void channelControl(HologramDockFace.Action action) {
        var cap = capability();
        var caps = source.data.getTagList("capabilities", 10);
        if (caps.tagCount() == 0) return;
        if (action == HologramDockFace.Action.SITE_GROUP) {
            group = Math.floorMod(group + 1, caps.tagCount());
            normalize(1);
        } else if (allowed(cap)) {
            int count = cap.getTagList("options", 10)
                .tagCount();
            option = Math.floorMod(option + (action == HologramDockFace.Action.SITE_BACK ? -1 : 1), count);
        }
    }

    private void hatchControl(HologramDockFace.Action action) throws IOException {
        if (cell == null || cell.candidates.isEmpty()) return;
        if (action == HologramDockFace.Action.SITE_GROUP) {
            if (selection.multi()) return;
            int[] legal = site.screen.siteFacings(cell, model());
            if (legal.length == 0) return;
            int rank = -1;
            for (int i = 0; i < legal.length; i++) if (legal[i] == facing) rank = i;
            facing = rank + 1 < legal.length ? legal[rank + 1] : -1;
        } else {
            int step = action == HologramDockFace.Action.SITE_BACK ? -1 : 1;
            for (int i = 0; i < cell.candidates.size(); i++) {
                candidate = Math.floorMod(candidate + step, cell.candidates.size());
                if (HologramLocalControllerEdits.isNativeHatch(model())
                    && site.screen.siteFacings(cell, model()).length > 0) {
                    batchSelected = selection.multi();
                    facing = HologramLocalControllerEdits.matchesCandidate(cell.targetStack, model()) ? cell.hatchFacing
                        : -1;
                    break;
                }
            }
        }
    }

    private void apply() throws IOException {
        if (!site.editable() || !dirtyChoice() || source == null || source != site.displayed()) return;
        var settings = site.screen.isoSiteSettings();
        if (settings == null) return;
        if (site.page == HologramIsoSite.Page.CHANNEL) {
            var cap = capability();
            if (!allowed(cap)) return;
            var choice = cap.getTagList("options", 10)
                .getCompoundTagAt(option);
            if (!choice.getBoolean("present") && site.screen.ui.config.replacementEditing()) {
                if (!source.data.getCompoundTag("siteChannels")
                    .hasKey(cap.getString("id"), 3)) return;
                site.screen.inheritReplacementChannel(settings, cap.getString("id"));
            } else if (!HologramIsoDeclaration.setChannel(settings, cap, option)) return;
        } else if (selection.multi()) {
            HologramHatchBatch.merge(
                settings,
                source,
                selection.cells,
                model(),
                site.screen::nativeDeclarationRow,
                site.screen::siteFacings);
        } else {
            var fresh = site.screen.nativeDeclarationRow(source.cells.get(cell.index));
            if (fresh == null || fresh.index != cell.index
                || fresh.x != cell.x
                || fresh.y != cell.y
                || fresh.z != cell.z
                || !HologramLocalControllerEdits.isNativeHatch(model())
                || fresh.candidateIndex(model()) < 0
                || !HologramLocalControllerEdits.canPinNativeTarget(fresh, model())) return;
            int[] legal = site.screen.siteFacings(fresh, model());
            if (!HologramHatchBatch.compatible(legal, facing)) return;
            var row = HologramLocalControllerEdits.hatchPlacementRow(fresh, model(), facing, legal);
            HologramLocalControllerEdits.mergeNativeChoices(
                settings,
                Collections.singletonList(new HologramState.Cell(fresh.index, row)),
                false);
        }
        submit(settings, null);
    }

    void rememberDirect(NBTTagCompound before) {
        if (before != null) history.record(before);
    }

    void travel(boolean forward) {
        if (pending() || !site.editable()) return;
        var next = history.peek(forward);
        if (next != null) submit((NBTTagCompound) next.copy(), forward);
    }

    private void submit(NBTTagCompound settings, Boolean direction) {
        var before = site.screen.isoSiteSettings();
        if (requested != null || before == null || HologramScreen.sameControllerTargetInput(before, settings)) return;
        if (site.screen.applyIsoSiteDraft(settings)) {
            previous = before;
            traveling = direction;
            requested = settings;
            site.impact.begin(source);
            site.dirty = true;
        }
    }

    @Override
    public boolean contains(int x, int y) {
        return site.page == HologramIsoSite.Page.HATCH && HologramIsoSite.get() == site;
    }

    @Override
    public void press(int x, int y, int button) {
        cancel();
        if (button != 0 || !site.editable() || !contains(x, y)) return;
        pull();
        var camera = HologramIsometricCamera.INSTANCE;
        var frame = camera.navigationFrame();
        if (source == null || frame == null) return;
        var pick = HologramWorldTools.hit(frame, x, y, site);
        if (pick == null) return;
        int rank = new HologramRenderGeometry(source).ordinalAt(pick.x, pick.y, pick.z);
        if (rank < 0 || rank >= source.cells.size()) return;
        var target = source.cells.get(rank);
        if (target.x != pick.x || target.y != pick.y || target.z != pick.z) return;
        pickRank(rank, x, y, frame.transformRevision());
    }

    void selectionChanged() throws IOException {
        offsets = selection.offsets();
        site.screen.ui.preview.selected = selection.cells.first();
        var next = selection.primary();
        batchSelected = false;
        cell = null;
        candidate = facing = -1;
        if (next == null) return;
        cell = site.screen.nativeDeclarationRow(next);
        if (cell == null) return;
        candidate = cell.candidateIndex(cell.targetStack);
        facing = cell.hatchFacing;
    }

    void pickRank(int rank, int x, int y, long transform) {
        cancel();
        pull();
        if (!site.editable() || source == null || rank < 0 || rank >= source.cells.size()) return;
        try {
            var next = source.cells.get(rank);
            if (next.anchor) return;
            selection.pick(rank, HologramWorldTools.sameHeld(), HologramClient.controlHeld());
            selectionChanged();
            if (cell == null) return;
            HologramIsoSite.interacted(source);
            oldFacing = facing;
            pressX = x;
            pressY = y;
            revision = transform;
            capture = !selection.multi() && model() != null && HologramLocalControllerEdits.isNativeHatch(model());
        } catch (IOException unavailable) {
            HologramClient.selectionNotice(HologramIsoSite.tr("recheck", "候选或现场已变化，请重新选择。"));
        }
    }

    @Override
    public void drag(int x, int y) {
        if (!capture || !site.editable()) return;
        var frame = HologramIsometricCamera.INSTANCE.navigationFrame();
        if (frame == null || frame.transformRevision() != revision || source != site.displayed()) {
            cancel();
            return;
        }
        try {
            int[] legal = site.screen.siteFacings(cell, model());
            var viewport = new ViewportCoordinates(0, 0, frame.scaledWidth(), frame.scaledHeight());
            var center = frame.project(cell.x + .5, cell.y + .5, cell.z + .5);
            double[] sx = new double[6], sy = new double[6];
            for (int i : legal) if (i >= 0 && i < 6) {
                var d = ForgeDirection.getOrientation(i);
                var tip = frame.project(cell.x + .5 + d.offsetX, cell.y + .5 + d.offsetY, cell.z + .5 + d.offsetZ);
                sx[i] = viewport.screenX(tip.ndcX()) - viewport.screenX(center.ndcX());
                sy[i] = viewport.screenY(tip.ndcY()) - viewport.screenY(center.ndcY());
            }
            int direction = HologramIsoStructure.dragFacing(x - pressX, y - pressY, legal, sx, sy);
            if (direction >= 0) facing = direction;
        } catch (IOException unavailable) {
            cancel();
        }
    }

    @Override
    public void release(int x, int y, int button) {
        if (capture && button == 0) drag(x, y);
        capture = false;
    }

    @Override
    public void cancel() {
        if (capture) facing = oldFacing;
        capture = false;
    }

    boolean palettePresets() {
        return site.editable() && source != null
            && source == site.displayed()
            && !source.data.getBoolean("virtual")
            && site.screen.ui.config.presetEditingMode();
    }

    void paletteDiscard() {
        if (source == null || !site.editable()) return;
        batchSelected = false;
        candidate = cell == null ? -1 : cell.candidateIndex(cell.targetStack);
        facing = cell == null ? -1 : cell.hatchFacing;
    }

    boolean paletteApply(HologramPaletteDetail detail) {
        if (!site.editable() || requested != null || source == null || source != site.displayed()) return false;
        var before = site.screen.isoSiteSettings();
        if (before == null) return false;
        var draft = (NBTTagCompound) before.copy();
        try {
            switch (detail.kind) {
                case BASIC, CUSTOM, CLEAR -> detail.writePreset(draft, source, palettePresets());
                case RESTORE -> {
                    if (selection == null) return false;
                    HologramPaletteChoices.restore(
                        draft,
                        source,
                        selection.cells,
                        site.screen::nativeDeclarationRow,
                        site.screen::paletteDefaultCasing);
                }
                case SAMPLE -> {
                    var stack = detail.verifiedSample(source);
                    if (cell == null) return false;
                    if (!HologramLocalControllerEdits.isNativeHatch(stack)) {
                        HologramPaletteChoices
                            .material(draft, source, selection.cells, stack, site.screen::nativeDeclarationRow);
                    } else if (selection.multi()) {
                        HologramHatchBatch.merge(
                            draft,
                            source,
                            selection.cells,
                            stack,
                            site.screen::nativeDeclarationRow,
                            site.screen::siteFacings);
                    } else {
                        var fresh = site.screen.nativeDeclarationRow(source.cells.get(cell.index));
                        if (fresh == null || fresh.index != cell.index
                            || fresh.dx != cell.dx
                            || fresh.dy != cell.dy
                            || fresh.dz != cell.dz
                            || HologramPaletteDetail.candidate(fresh, stack) < 0)
                            throw HologramIsoDeclaration.invalidChoice();
                        int face = HologramLocalControllerEdits.matchesCandidate(fresh.targetStack, stack)
                            ? fresh.hatchFacing
                            : -1;
                        var legal = site.screen.siteFacings(fresh, stack);
                        if (!HologramHatchBatch.compatible(legal, face)) throw HologramIsoDeclaration.invalidChoice();
                        var row = HologramLocalControllerEdits.hatchPlacementRow(fresh, stack, face, legal);
                        HologramLocalControllerEdits.mergeNativeChoices(
                            draft,
                            Collections.singletonList(new HologramState.Cell(fresh.index, row)),
                            false);
                    }
                }
                default -> {
                    return false;
                }
            }
            if (pendingChannel()) {
                var cap = capability();
                var value = cap.getTagList("options", 10)
                    .getCompoundTagAt(option);
                if (!value.getBoolean("present") && site.screen.ui.config.replacementEditing()) {
                    if (!source.data.getCompoundTag("siteChannels")
                        .hasKey(cap.getString("id"), 3)) return false;
                    site.screen.inheritReplacementChannel(draft, cap.getString("id"));
                } else if (!HologramIsoDeclaration.setChannel(draft, cap, option)) return false;
            }
            if (HologramScreen.sameControllerTargetInput(before, draft)) return true;
            // Same local history and receipt as submit(), without a construction-status notice for a preset.
            if (!site.screen.applyIsoSiteDraft(draft)) return false;
            previous = before;
            traveling = null;
            requested = draft;
            site.impact.begin(source);
            site.dirty = true;
            return true;
        } catch (IOException | RuntimeException | LinkageError rejected) {
            HologramClient.selectionNotice(HologramNativeUiText.reason(rejected.getMessage()));
            return false;
        }
    }
}
