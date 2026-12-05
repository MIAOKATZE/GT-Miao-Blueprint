// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.

package com.miaokatze.gtmb.client.hologram;

import static com.miaokatze.gtmb.client.hologram.HologramUiCanvas.*;

import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;

import org.lwjgl.input.Keyboard;

/** Internal processing workflow; composed by the workstation, never part of the mod extension API. */
final class HologramUiProcessing {

    private final HologramUiModules ui;

    HologramUiProcessing(HologramUiModules ui) {
        this.ui = ui;
    }

    private boolean retainNbt = true;

    private boolean retainCovers = true;

    private HologramProcessingFlow processingFlow;

    private boolean processingFullReview;

    private boolean processingPresetSaveReview;

    private HologramMuiTextField processingPresetField;

    private String selectedProcessingPreset = "";

    private long processingPresetLoadSequence = -1;

    private boolean processingResourcesView;

    private boolean reprocessCurrent;

    private long processingReopenSequence = -1;

    private long processingSubmitSequence = -1;

    private boolean processingResultReview;

    private HologramMuiTextField processingBlueprintField;

    boolean processingReady() {
        return processingReady(ui.session.state().data);
    }

    static boolean processingReady(NBTTagCompound state) {
        return !state.getBoolean("blueprintProcessingRequired") || state.getBoolean("blueprintProcessingComplete");
    }

    static boolean processingAcknowledged(NBTTagCompound state, long sequence) {
        return sequence >= 0 && state.getLong("uiSequence") >= sequence
            && !state.getBoolean("pending")
            && "processBlueprint".equals(state.getString("processingPresetOperation"));
    }

    boolean canEditBlueprintNbt() {
        return ui.processing.processingReady() || ui.session.state().data.getBoolean("blueprintSaved");
    }

    NBTTagCompound processingState() {
        return ui.session.state().data.getCompoundTag("processing");
    }

    boolean quantumGroupsConfirmed() {
        return ui.processing.processingState()
            .getTagList("quantumNodes", 10)
            .tagCount() == 0 || ui.processing.processingState()
                .getBoolean("quantumGroupsConfirmed");
    }

    boolean processingChoiceReady() {
        return this.processingFlow != null && this.processingFlow.chosen()
            && (this.processingFlow.stage != 4 || this.processingFlow.resourceChoicesReady(resourceReview()));
    }

    NBTTagList resourceReview() {
        NBTTagCompound data = ui.session.state().data;
        if (data.hasKey("resourceReview", 9)) return data.getTagList("resourceReview", 10);
        if (data.hasKey("resourceBlockers", 9)) return data.getTagList("resourceBlockers", 10);
        NBTTagCompound processing = processingState();
        return processing.hasKey("resourceReview", 9) ? processing.getTagList("resourceReview", 10)
            : processing.getTagList("resourceBlockers", 10);
    }

    NBTTagCompound resourceReport() {
        NBTTagCompound data = ui.session.state().data;
        return data.hasKey("resourceReview", 9) || data.hasKey("resourceBlockers", 9) ? data : processingState();
    }

    void reopenProcessing() {
        if (!ui.session.editable() || processingReopenSequence >= 0) return;
        reprocessCurrent = true;
        ui.session.notice("正在按当前修改准备蓝图流程；已移除的数据不会恢复。");
        ui.session.send("beginBlueprintReprocessing", new NBTTagCompound(), true);
        processingReopenSequence = ui.session.sequence();
    }

    private void openProcessing(boolean resume) {
        processingResultReview = false;
        NBTTagCompound policy = ui.session.state().data.hasKey("processingPolicy")
            ? ui.session.state().data.getCompoundTag("processingPolicy")
            : processingState().getCompoundTag("policy");
        processingFlow = new HologramProcessingFlow(policy, resume, processingFullReview);
        processingFlow.requirements(
            (processingState().hasKey("requiredStages") ? processingState().getInteger("requiredStages") : 63)
                | (resourceReview().tagCount() > 0 ? 16 : 0));
        if (processingFlow.stage > 4 && !processingFlow.resourceChoicesReady(resourceReview())) {
            processingFlow.stage = 4;
            processingFlow.clearChoice();
        }
        processingResourcesView = resourceReview().tagCount() > 0;
        processingPresetField = new HologramMuiTextField(ui.host.parent(), 42, 220, 288, 18);
        processingPresetField.setMaxStringLength(64);
        processingPresetField.setText(
            ui.library.presetNameField()
                .getText()
                .trim() + " · 流程");
    }

    long saveQuantumGroups(NBTTagList groups, long sourceRevision) {
        if (sourceRevision != ui.session.revision()) return -1;
        NBTTagCompound request = new NBTTagCompound();
        request.setLong("planRevision", sourceRevision);
        request.setTag("groups", groups.copy());
        ui.session.send("configureBlueprintQuantumGroups", request, true);
        return ui.session.sequence();
    }

    void quantumGroupsSaved() {
        if (this.processingFlow != null && this.processingFlow.stage == 2) this.processingFlow.choose();
        ui.session.notice("本图量子类群已保存");
    }

    NBTTagList processingList(String key, int type) {
        String alias = "relations".equals(key) ? "processingRelations"
            : "nbtKeys".equals(key) ? "processingNbtKeys" : "processingNbtPaths";
        return ui.session.state().data.hasKey(alias) ? ui.session.state().data.getTagList(alias, type)
            : ui.processing.processingState()
                .getTagList(key, type);
    }

    boolean activateProcessing(int id) {
        if (ui.canvas.rejectLocalPlanAction(id)) return true;
        if (id == 297) {
            if (HologramGuidance.authorWorkspace(ui.session.state()) && ui.session.editable()) reopenProcessing();
            return true;
        }
        if (id == 220) {
            if (!HologramGuidance.authorWorkspace(ui.session.state())) return true;
            if (processingReady() || ui.session.state().data.getBoolean("geometryValidationPending")) {
                reopenProcessing();
                return true;
            }
            openProcessing(ui.session.state().data.getBoolean("processingResumeAllowed"));
            reprocessCurrent = false;
            return true;
        }
        if (id == 221) {
            if (!ui.processing.processingReady()) return true;
            this.processingPresetSaveReview = true;
            this.processingPresetField = new HologramMuiTextField(ui.host.parent(), 96, 150, 486, 18);
            this.processingPresetField.setMaxStringLength(64);
            this.processingPresetField.setText(
                ui.library.presetNameField()
                    .getText()
                    .trim() + " · 流程");
            this.processingPresetField.setFocused(true);
            return true;
        }
        if (this.processingFlow == null) return false;
        if (processingResultReview && id != 293 && id != 294 && id != 295) {
            if (id == 234) {
                processingFlow = null;
                processingResultReview = false;
            } else if (id == 140 || id == 132) {
                if (prepareProcessingSave(id)) return true;
                return false; // Continue through the original native save / overwrite workflow.
            }
            return true;
        }
        if (id == 298) {
            processingResourcesView = !processingResourcesView;
            processingFlow.offset = 0;
            return true;
        }
        if (id == 296) {
            this.processingFullReview = !this.processingFlow.fullReview();
            this.processingFlow.fullReview(this.processingFullReview);
            return true;
        }
        NBTTagCompound values = this.processingFlow.values();
        if (id == 234) {
            this.processingFlow = null;
            return true;
        }
        if (id == 230) {
            this.processingFlow.previous();
            return true;
        }
        if (id == 232 || id == 233) {
            this.processingFlow.tendency(id == 233);
            values.setInteger(
                "deidentificationLevel",
                Math.max(
                    values.getInteger("deidentificationLevel"),
                    ui.processing.processingState()
                        .getInteger("minimumLevel")));
            return true;
        }
        if (id == 231) {
            if (!ui.processing.processingChoiceReady()) return true;
            if (this.processingFlow.stage < 5) this.processingFlow.next();
            else {
                this.processingFlow.next();
                if (!this.processingFlow.complete()) return true;
                NBTTagCompound request = new NBTTagCompound();
                request.setTag("policy", this.processingFlow.policy());
                request.setBoolean("reprocessCurrent", reprocessCurrent);
                this.processingFlow = null;
                ui.session.send("processBlueprint", request, true);
                processingSubmitSequence = ui.session.sequence();
            }
            return true;
        }
        if (id == 293 || id == 294 || id == 295) {
            NBTTagCompound request = new NBTTagCompound();
            request.setString("presetId", this.selectedProcessingPreset);
            request.setString(
                "name",
                this.processingPresetField.getText()
                    .trim());
            request.setTag(
                "policy",
                ui.session.state().data.getCompoundTag("processingPolicy")
                    .copy());
            ui.session.send(
                id == 293 ? "saveProcessingPreset" : id == 294 ? "updateProcessingPreset" : "deleteProcessingPreset",
                request,
                true);
            if (id == 295) this.selectedProcessingPreset = "";
            return true;
        }
        if (id == 235) this.processingFlow.choose();
        else if (id >= 70000 && id < 71000) {
            NBTTagCompound row = ui.session.state().data.getTagList("processingPresets", 10)
                .getCompoundTagAt(id - 70000);
            this.processingFlow.preset(row.getCompoundTag("policy"));
            this.selectedProcessingPreset = row.getString("id");
            this.processingPresetField.setText(row.getString("name"));
            NBTTagCompound request = new NBTTagCompound();
            request.setString("presetId", this.selectedProcessingPreset);
            ui.session.send("loadProcessingPreset", request, true);
            this.processingPresetLoadSequence = ui.session.sequence();
        } else if (id >= 71000 && id < 72000) {
            int index = (id - 71000) / 3, mode = (id - 71000) % 3;
            this.processingFlow.coordinate(
                ui.processing.processingList("relations", 10)
                    .getCompoundTagAt(index)
                    .getString("id"),
                new String[] { "clear", "absolute", "relative" }[mode]);
            this.processingFlow.choose();
        } else if (id >= 72000 && id < 73000) {
            this.processingFlow.toggle(
                "ignoredNbtKeys",
                ui.processing.processingList("nbtKeys", 8)
                    .getStringTagAt(id - 72000));
            this.processingFlow.choose();
        } else if (id >= 73000 && id < 100000) {
            int row = (id - 73000) / 3;
            if (row < resourceReview().tagCount()) {
                NBTTagCompound resource = resourceReview().getCompoundTagAt(row);
                int action = (id - 73000) % 3;
                this.processingFlow.resourceDecision(
                    resource,
                    action == 2 && resource.getBoolean("canCancelPreserve") ? "cancel"
                        : new String[] { "remove", "preserve", "migrate" }[action]);
            }
        } else if (id >= 240 && id <= 250) {
            values.setInteger("deidentificationLevel", id - 240);
            this.processingFlow.choose();
        } else if (id == 260 || id == 261 || id == 262) {
            values.setString("quantum", id == 260 ? "rebind" : id == 261 ? "clear" : "preserve");
            this.processingFlow.choose();
        } else if (id == 263) {
            if (ui.session.editable() && ui.processing.processingState()
                .getTagList("quantumNodes", 10)
                .tagCount() > 0) ui.host.parent()
                    .deferAction(
                        () -> ui.host.minecraft()
                            .displayGuiScreen(new HologramQuantumGroupsScreen(ui.host.parent(), ui.session.state())));
        } else if (id >= 270 && id <= 273) {
            values.setString("coordinateDefault", new String[] { "auto", "clear", "absolute", "relative" }[id - 270]);
            this.processingFlow.choose();
        } else if (id == 280 || id == 281) {
            if (id == 280) values.setTag("ignoredNbtKeys", new NBTTagList());
            this.processingFlow.choose();
        } else if (id >= 290 && id <= 292) {
            values.setString("autoHints", new String[] { "light", "full", "none" }[id - 290]);
            this.processingFlow.choose();
        }
        return true;
    }

    private void openProcessingResult() {
        String presetName = processingPresetField == null ? "" : processingPresetField.getText();
        openProcessing(true);
        if (!presetName.trim()
            .isEmpty()) processingPresetField.setText(presetName);
        processingResultReview = true;
        processingBlueprintField = new HologramMuiTextField(ui.host.parent(), 42, 126, 588, 18);
        processingBlueprintField.setMaxStringLength(64);
        String name = ui.library.presetNameField()
            .getText()
            .trim();
        if (name.isEmpty()) name = ui.session.state().data.getString("virtualPresetName");
        processingBlueprintField.setText(name);
    }

    int guidanceAccent(int id) {
        if (processingResultReview) return id == 140 ? HologramUiAccent.NEXT : 0;
        return processingFlow == null ? 0 : processingFlow.guidanceAccent(id);
    }

    /** Preserve the original save and overwrite routes after collecting the result-page name. */
    boolean prepareProcessingSave(int id) {
        if (!processingResultReview || (id != 140 && id != 132)) return false;
        if (!ui.session.editable() || !processingReady()) return true;
        String name = processingBlueprintField.getText()
            .trim();
        if (name.isEmpty()) {
            processingBlueprintField.setFocused(true);
            ui.session.notice("请输入蓝图名称");
            return true;
        }
        ui.library.presetNameField()
            .setText(name);
        processingFlow = null;
        processingResultReview = false;
        return false;
    }

    String coordinateDisplayMode(NBTTagCompound relation) {
        String mode = this.processingFlow.coordinate(relation.getString("id"));
        if (!"auto".equals(mode)) return mode;
        return relation.getBoolean("internal") ? "relative"
            : "share".equals(
                this.processingFlow.values()
                    .getString("tendency")) ? "clear" : "absolute";
    }

    boolean confirmPresetSave(int id) {
        if (id == 224 && this.processingPresetSaveReview) {
            if (ui.canvas.rejectLocalPlanAction(id)) return true;
            String name = this.processingPresetField.getText()
                .trim();
            if (name.isEmpty()) return true;
            NBTTagCompound request = new NBTTagCompound();
            request.setString("name", name);
            request.setTag(
                "policy",
                ui.session.state().data.getCompoundTag("processingPolicy")
                    .copy());
            this.processingPresetSaveReview = false;
            ui.session.send("saveProcessingPreset", request, true);
            return true;
        }
        return false;
    }

    boolean activateControl(int id) {
        if (ui.canvas.rejectLocalPlanAction(id)) return true;
        switch (id) {
            case 166:
                if (!ui.processing.canEditBlueprintNbt()) return true;
                ui.nbt.openNbtEditor(false);
                return true;
            case 142:
                this.retainNbt = !this.retainNbt;
                return true;
            case 143:
                this.retainCovers = !this.retainCovers;
                return true;
            case 132:
            case 140:
                if (!ui.session.editable() || !ui.processing.processingReady() || ui.session.state().cells.isEmpty())
                    return true;
                String presetName = ui.library.presetNameField()
                    .getText()
                    .trim();
                if (id == 140 && presetName.isEmpty())
                    presetName = ui.session.state().data.getString("virtualPresetName");
                if (presetName.isEmpty()) {
                    ui.session.notice("请输入预设名称");
                    return true;
                }
                NBTTagCompound savePreset = new NBTTagCompound();
                savePreset.setString("name", presetName);
                savePreset.setBoolean("retainNbt", this.retainNbt);
                savePreset.setBoolean("retainCovers", this.retainCovers);
                savePreset.setBoolean(
                    "retainAllNbt",
                    !ui.session.state().data.hasKey("blueprintNbtAll")
                        || ui.session.state().data.getBoolean("blueprintNbtAll"));
                if (ui.session.state().data.hasKey("blueprintNbtKeys")) savePreset.setTag(
                    "retainedNbtKeys",
                    ui.session.state().data.getTagList("blueprintNbtKeys", 8)
                        .copy());
                ui.identity.deidentificationSaveOptions(savePreset);
                if (ui.session.isTutorial()) {
                    // Tutorial commands use a local simulation sink, not a server or library transfer owner.
                    ui.library.libraryResult(ui.session.notice(id == 140 ? "正在保存" : "正在另存为新蓝图"));
                    ui.session.send("saveBlueprintAs", savePreset, true);
                    ui.library.presetSaveSequence(ui.session.sequence());
                } else ui.library.saveBlueprintLocally(savePreset, id == 140);
                return true;
            default:
                return false;
        }
    }

    boolean consumeAuthoringModalMouse(int mx, int my, int button) {
        if (this.processingFlow != null || ui.library.discardReview()
            || ui.library.overwriteReview()
            || this.processingPresetSaveReview) {
            if (this.processingPresetSaveReview) {
                this.processingPresetField.mouseClicked(mx, my, button);
                if (mx >= 96 && mx < 582 && my >= 150 && my < 168) return true;
            }
            if (this.processingFlow != null && (this.processingFlow.stage == 0 || processingResultReview)
                && !processingPresetSaveReview) {
                this.processingPresetField.mouseClicked(mx, my, button);
                if (mx >= 42 && mx < 330 && my >= 220 && my < 238) return true;
            }
            if (processingResultReview && !processingPresetSaveReview) {
                processingBlueprintField.mouseClicked(mx, my, button);
                if (mx >= 42 && mx < 630 && my >= 126 && my < 144) return true;
            }
            if (button == 0) for (Control control : ui.canvas.controls()) if (control.contains(mx, my)) {
                if (control.enabled) ui.router.activate(control.id);
                return true;
            }
            return true;
        }
        return false;
    }

    boolean consumeProcessingKey(char c, int key) {
        if (this.processingFlow != null) {
            if (key == Keyboard.KEY_ESCAPE) ui.processing.activateProcessing(234);
            else if (processingResultReview && processingBlueprintField.isFocused())
                processingBlueprintField.textboxKeyTyped(c, key);
            else if (processingResultReview && processingPresetField.isFocused())
                processingPresetField.textboxKeyTyped(c, key);
            else if (processingResultReview && (key == Keyboard.KEY_RETURN || key == Keyboard.KEY_NUMPADENTER))
                ui.router.activate(140);
            else if (this.processingFlow.stage == 0 && this.processingPresetField.isFocused())
                this.processingPresetField.textboxKeyTyped(c, key);
            else if (key == Keyboard.KEY_RETURN || key == Keyboard.KEY_NUMPADENTER)
                ui.processing.activateProcessing(231);
            return true;
        }
        return false;
    }

    boolean consumeProcessingWheel(int wheel) {
        if (this.processingFlow != null) {
            int count = this.processingFlow.stage == 0 ? ui.session.state().data.getTagList("processingPresets", 10)
                .tagCount()
                : this.processingFlow.stage == 3 ? ui.processing.processingList("relations", 10)
                    .tagCount()
                    : this.processingFlow.stage == 4
                        ? processingResourcesView ? resourceReview().tagCount()
                            : ui.processing.processingList("nbtKeys", 8)
                                .tagCount()
                        : 0;
            int rows = this.processingFlow.stage == 0 ? 3
                : this.processingFlow.stage == 4 && !processingResourcesView ? 5 : 4;
            this.processingFlow.offset = Math
                .max(0, Math.min(Math.max(0, count - rows), this.processingFlow.offset + (wheel > 0 ? -1 : 1)));
            return true;
        }
        return false;
    }

    void acknowledgePreset(HologramState next) {
        if (processingAcknowledged(next.data, processingSubmitSequence)) {
            processingSubmitSequence = -1;
            if ("processBlueprint".equals(next.data.getString("processingPresetOperation"))
                && next.data.getBoolean("processingPresetOperationSuccess")
                && next.data.getBoolean("blueprintProcessingComplete")) openProcessingResult();
        }
        if (processingReopenSequence >= 0 && next.data.getLong("uiSequence") >= processingReopenSequence) {
            processingReopenSequence = -1;
            if (next.data.getBoolean("processingPresetOperationSuccess")) openProcessing(false);
            else ui.session.notice(next.data.getString("status"));
        }
        if (processingPresetLoadSequence >= 0 && next.data.getLong("uiSequence") >= processingPresetLoadSequence) {
            processingPresetLoadSequence = -1;
            if (processingFlow != null) {
                if (next.data.getBoolean("processingPresetOperationSuccess"))
                    processingFlow.preset(next.data.getCompoundTag("processingPolicy"));
                else processingFlow.clearChoice();
            }
        }
    }

    void rejectCommand(long sequence) {
        if (processingPresetLoadSequence == sequence) processingPresetLoadSequence = -1;
        if (processingReopenSequence == sequence) processingReopenSequence = -1;
        if (processingSubmitSequence == sequence) processingSubmitSequence = -1;
    }

    HologramProcessingFlow processingFlow() {
        return this.processingFlow;
    }

    boolean resultReview() {
        return processingResultReview;
    }

    boolean resourcesView() {
        return processingResourcesView;
    }

    String selectedProcessingPreset() {
        return selectedProcessingPreset;
    }

    HologramMuiTextField processingBlueprintField() {
        return processingBlueprintField;
    }

    HologramMuiTextField processingPresetField() {
        return this.processingPresetField;
    }

    boolean processingPresetSaveReview() {
        return this.processingPresetSaveReview;
    }

    boolean processingPresetSaveReview(boolean value) {
        this.processingPresetSaveReview = value;
        return value;
    }

    boolean retainCovers() {
        return this.retainCovers;
    }

    boolean retainCovers(boolean value) {
        this.retainCovers = value;
        return value;
    }

    boolean retainNbt() {
        return this.retainNbt;
    }

    boolean retainNbt(boolean value) {
        this.retainNbt = value;
        return value;
    }

    void tickField() {
        if (processingResultReview && processingBlueprintField != null) processingBlueprintField.updateCursorCounter();
        if (ui.processing.processingPresetField() != null
            && (ui.processing.processingFlow() != null || ui.processing.processingPresetSaveReview()))
            ui.processing.processingPresetField()
                .updateCursorCounter();
    }

    void prepareCommand(String op, NBTTagCompound request) {
        if (!request.hasKey("planRevision") && ("processBlueprint".equals(op) || "beginBlueprintReprocessing".equals(op)
            || "saveProcessingPreset".equals(op)
            || "loadProcessingPreset".equals(op)
            || "updateProcessingPreset".equals(op)
            || "deleteProcessingPreset".equals(op))) request.setLong("planRevision", ui.session.revision());
    }

    void initializeSnapshot(HologramState snapshot) {
        retainNbt = !snapshot.data.hasKey("blueprintRetainNbt") || snapshot.data.getBoolean("blueprintRetainNbt");
        retainCovers = !snapshot.data.hasKey("blueprintRetainCovers")
            || snapshot.data.getBoolean("blueprintRetainCovers");
    }

    NBTTagCompound backgroundUiState() {
        NBTTagCompound state = new NBTTagCompound();
        state.setLong("revision", ui.session.revision());
        state.setBoolean("retainNbt", retainNbt);
        state.setBoolean("retainCovers", retainCovers);
        state.setBoolean("fullReview", processingFullReview);
        state.setBoolean("saveReview", processingPresetSaveReview);
        state.setBoolean("resourcesView", processingResourcesView);
        state.setBoolean("reprocessCurrent", reprocessCurrent);
        state.setLong("reopenSequence", processingReopenSequence);
        state.setLong("submitSequence", processingSubmitSequence);
        state.setBoolean("resultReview", processingResultReview);
        if (processingBlueprintField != null) state.setString("blueprintName", processingBlueprintField.getText());
        state.setString("selectedPreset", selectedProcessingPreset);
        if (processingFlow != null) state.setTag("flow", processingFlow.backgroundUiState());
        if (processingPresetField != null) state.setString("name", processingPresetField.getText());
        return state;
    }

    void restoreBackgroundUiState(NBTTagCompound state) {
        retainNbt = state.getBoolean("retainNbt");
        retainCovers = state.getBoolean("retainCovers");
        processingFullReview = state.getBoolean("fullReview");
        processingResourcesView = state.getBoolean("resourcesView");
        reprocessCurrent = state.getBoolean("reprocessCurrent");
        processingReopenSequence = state.hasKey("reopenSequence", 4) ? state.getLong("reopenSequence") : -1;
        selectedProcessingPreset = state.getString("selectedPreset");
        processingSubmitSequence = state.hasKey("submitSequence", 4) ? state.getLong("submitSequence") : -1;
        if (processingSubmitSequence >= 0
            && ui.session.state().data.getLong("uiSequence") >= processingSubmitSequence) {
            acknowledgePreset(ui.session.state());
            return;
        }
        // Completed processing invalidates an older local flow; reopening must not offer to submit it again.
        if (state.getLong("revision") != ui.session.revision()) return;
        if (state.getBoolean("resultReview") && processingReady()) {
            openProcessingResult();
            processingBlueprintField.setText(state.getString("blueprintName"));
        }
        processingPresetSaveReview = state.getBoolean("saveReview");
        if (state.hasKey("flow", 10))
            processingFlow = HologramProcessingFlow.restoreBackgroundUiState(state.getCompoundTag("flow"));
        if (processingFlow != null || processingPresetSaveReview) {
            processingPresetField = new HologramMuiTextField(
                ui.host.parent(),
                processingPresetSaveReview ? 96 : 42,
                processingPresetSaveReview ? 150 : 220,
                processingPresetSaveReview ? 486 : 288,
                18);
            processingPresetField.setMaxStringLength(64);
            processingPresetField.setText(state.getString("name"));
        }
    }
}
