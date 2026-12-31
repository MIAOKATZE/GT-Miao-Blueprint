// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.

package com.miaokatze.gtmb.client.hologram;

import com.cleanroommc.modularui.api.GuiAxis;
import com.cleanroommc.modularui.screen.ModularPanel;
import com.cleanroommc.modularui.utils.Alignment;
import com.cleanroommc.modularui.widget.Widget;
import com.cleanroommc.modularui.widget.sizer.Area;
import com.cleanroommc.modularui.widget.sizer.Box;
import com.cleanroommc.modularui.widget.sizer.StandardResizer;
import com.cleanroommc.modularui.widgets.Expandable;
import com.cleanroommc.modularui.widgets.layout.Flow;
import com.cleanroommc.modularui.widgets.layout.SimpleFlow;
import com.miaokatze.gtmb.testutil.SimpleAssert;

/** Runs actual MUI2 resizers without a Minecraft window or a rendered mockup. */
public final class HologramEditorNativeLayoutRegression {

    private HologramEditorNativeLayoutRegression() {}

    public static void main(String[] args) {
        run();
    }

    private static void verifyToolAnchors() {
        for (int w : new int[] { 90, 120, 136, 178, 196, 200, 201, 264, 265, 640, 1280 }) {
            for (int h : new int[] { 80, 120, 140, 200, 260, 261, 296, 297, 720 }) {
                Area screen = new Area(0, 0, w, h);
                for (int point : new int[] { -1, 0, 1, 72, 80, 321, 2000 }) {
                    for (boolean context : new boolean[] { false, true }) {
                        Area box = HologramEditorNativeTools.toolBounds(screen, point, point, context);
                        int width = context ? Math.max(180, Math.min(248, w - 16))
                            : Math.max(120, Math.min(184, w - 16));
                        int height = Math.max(120, Math.min(context ? 276 : 240, h - 20));
                        SimpleAssert.that(
                            box.width == width && box.height == height
                                && box.x == Math.min(Math.max(0, point), Math.max(0, w - width))
                                && box.y == Math.min(Math.max(0, point), Math.max(0, h - height)),
                            "Tool anchor differs at " + w + "x" + h + ":" + point);
                    }
                }
            }
        }
    }

    public static void run() {
        workspaceSurvivesMinimizeAndRestore();
        documentTitleKeepsSpaceDuringTasks();
        libraryButtonsFitSidebar();
        verifyToolAnchors();
        waitsForParentAxis(GuiAxis.Y, 434, 388);
        waitsForParentAxis(GuiAxis.X, 224, 24);
        ownedDockedPaperTracksTheResizedSlot();
        automaticInspectorLeavesTheNarrowLauncherRailExposed();
        Expandable dock = new Expandable().coverChildrenWidth()
            .disableCoverChildrenHeight()
            .heightRel(1f);
        SimpleAssert.that(
            dock.resizer()
                .dependsOnChildrenX(),
            "dock width still follows its active view");
        SimpleAssert.that(
            !dock.resizer()
                .dependsOnChildrenY(),
            "dock height follows the bounded body instead of its children");
    }

    private static void documentTitleKeepsSpaceDuringTasks() {
        for (int w = 320; w <= 640; w++) {
            for (boolean busy : new boolean[] { false, true }) {
                for (boolean guide : new boolean[] { false, true }) {
                    boolean captions = HologramEditorShell.headerLabelsFit(w, busy, guide);
                    int commands = captions ? 66 + 60 + 44 + 44 : 4 * 16;
                    int fixed = 10 + 12 + 16 + 6 * 4 + commands;
                    if (guide) fixed += 56 + 3 + 16 + 4;
                    if (busy) fixed += HologramEditorShell.progressWidth(w) + 4;
                    SimpleAssert.that(w - fixed >= 16, "document title must not collapse during resize");
                    if (w == 640) SimpleAssert.that(captions, "wide workstations keep header labels");
                }
            }
        }
    }

    private static void libraryButtonsFitSidebar() {
        SimpleAssert.eq(86, HologramEditorLibraryPane.folderWidth(220, 27), "full folder caption");
        SimpleAssert.eq(100, HologramEditorLibraryPane.actionWidth(220, 70), "two equal action columns");
        for (int sidebar = 100; sidebar <= 220; sidebar++) {
            int content = sidebar - 16;
            for (int title : new int[] { 27, 45 }) {
                int folder = HologramEditorLibraryPane.folderWidth(sidebar, title);
                SimpleAssert.eq(content >= title + 22 + 86 ? 86 : 16, folder, "title and collapse stay visible");
            }
            for (int minimum : new int[] { 70, 96 }) {
                int action = HologramEditorLibraryPane.actionWidth(sidebar, minimum);
                if (content < 2 * minimum + 3) {
                    SimpleAssert.eq(content, action, "stack actions when a label would not fit");
                } else {
                    int used = 2 * action + 3;
                    SimpleAssert.that(action >= minimum && used <= content && content - used <= 1, "balanced columns");
                }
            }
        }
    }

    private static void workspaceSurvivesMinimizeAndRestore() {
        Widget<?> screen = new Widget<>();
        screen.resizer()
            .setResized(true);
        ModularPanel panel = new ModularPanel("workstation").sizeRel(1f)
            .pos(0, 0);
        StandardResizer size = panel.resizer();
        size.initialize(screen.resizer(), screen.resizer());
        for (int[] step : new int[][] { { 1, 1, 320, 320 }, { 640, 360, 640, 360 }, { 275, 240, 640, 360 },
            { 640, 99, 640, 360 }, { 1, 1, 640, 360 }, { 320, 240, 427, 320 }, { 1280, 0, 427, 320 },
            { 380, 304, 400, 320 }, { 380, 320, 380, 320 }, { 320, 324, 320, 324 }, { 960, 540, 960, 540 },
            { 0, 720, 960, 540 }, { 800, 450, 800, 450 } }) {
            screen.getArea()
                .setSize(step[0], step[1]);
            HologramScreen.fitWorkspacePanel(panel, step[0], step[1]);
            size.setResized(false);
            SimpleAssert.that(size.resize(false), "workspace dimensions resolve on every transition");
            SimpleAssert.eq(step[2], panel.getArea().width, "workspace layout width");
            SimpleAssert.eq(step[3], panel.getArea().height, "workspace layout height");
            size.onResized();
        }
    }

    private static void ownedDockedPaperTracksTheResizedSlot() {
        Widget<?> overlay = new Widget<>();
        overlay.getArea()
            .setBounds(10, 35, 640, 303);
        overlay.resizer()
            .setResized(true);
        Flow paper = Flow.col()
            .size(184, 250);
        StandardResizer size = paper.resizer();
        size.initialize(overlay.resizer(), overlay.resizer());
        Area slot = new Area(466, 57, 184, 281);
        SimpleAssert.that(
            !HologramEditorShell.layoutDockedInspector(paper, slot, overlay.getArea(), false, false),
            "closed dock is not available even if a prior frame left a nonempty slot");
        SimpleAssert.that(
            !HologramEditorShell.layoutDockedInspector(paper, slot, overlay.getArea(), true, true),
            "opening waits for the actual MUI anchor resize");
        SimpleAssert.that(
            !HologramEditorShell
                .layoutDockedInspector(paper, new Area(650, 57, 0, 281), overlay.getArea(), true, false),
            "zero-width collapsed anchor denied");
        SimpleAssert.that(
            HologramEditorShell.layoutDockedInspector(paper, slot, overlay.getArea(), true, false),
            "owned, open, resolved native dock anchor");
        size.setResized(false);
        size.resize(false);
        size.preApplyPos();
        SimpleAssert.eq(slot.x, paper.getArea().x, "first layout is at the right dock, not the overlay origin");
        SimpleAssert.eq(slot.y, paper.getArea().y, "native dock y");
        SimpleAssert.eq(slot.width, paper.getArea().width, "exact native reserved width");
        SimpleAssert.eq(slot.height, paper.getArea().height, "exact native reserved height");
        size.onResized();
        SimpleAssert.that(
            HologramEditorShell.layoutDockedInspector(paper, slot, overlay.getArea(), true, false)
                && !size.requiresResize(),
            "same settled geometry does not reschedule");

        overlay.getArea()
            .setBounds(35, 40, 540, 303);
        slot.setBounds(391, 62, 184, 281);
        SimpleAssert.that(
            !HologramEditorShell.layoutDockedInspector(paper, slot, overlay.getArea(), true, true)
                && !size.requiresResize(),
            "a pending new generation does not publish or mutate the settled paper");
        SimpleAssert.that(
            HologramEditorShell.layoutDockedInspector(paper, slot, overlay.getArea(), true, false)
                && size.requiresResize(),
            "newly resolved geometry schedules exactly the paper");
        size.setResized(false);
        size.resize(false);
        size.preApplyPos();
        SimpleAssert.eq(slot.x, paper.getArea().x, "new native anchor x after width change");
        SimpleAssert.eq(slot.y, paper.getArea().y, "new native anchor y after origin change");
        System.out
            .println("GTMB native inspector layout PASS: closed/stale fences, owned right slot and no stable resize");
    }

    private static void automaticInspectorLeavesTheNarrowLauncherRailExposed() {
        Widget<?> overlay = new Widget<>();
        overlay.getArea()
            .setBounds(18, 35, 380, 200);
        overlay.resizer()
            .setResized(true);
        Flow paper = Flow.col()
            .size(184, 250);
        StandardResizer size = paper.resizer();
        size.initialize(overlay.resizer(), overlay.resizer());
        Area slot = new Area(398, 57, 0, 161);
        Area launcher = new Area(378, 57, 20, 161);
        SimpleAssert.that(
            !HologramEditorShell.layoutAutomaticInspector(paper, slot, launcher, overlay.getArea(), true),
            "transitional resize geometry does not place the automatic inspector");
        SimpleAssert.that(
            HologramEditorShell.layoutAutomaticInspector(paper, slot, launcher, overlay.getArea(), false),
            "the stable narrow layout has a full launcher rail and no reserved inspector slot");
        size.setResized(false);
        size.resize(false);
        size.preApplyPos();
        SimpleAssert.eq(
            launcher.x,
            paper.getArea().x + paper.getArea().width,
            "the automatic paper ends before the actual launcher hit area");
        SimpleAssert.eq(184, paper.getArea().width, "the complete inspector remains available");
        SimpleAssert.eq(slot.y, paper.getArea().y, "the paper and the edit body retain their shared top edge");
        SimpleAssert.eq(slot.height, paper.getArea().height, "the paper follows the collapsed dock's height");
        size.onResized();
        SimpleAssert.that(
            HologramEditorShell.layoutAutomaticInspector(paper, slot, launcher, overlay.getArea(), false)
                && !size.requiresResize(),
            "the same stable narrow geometry does not trigger resize again");
        System.out.println("GTMB automatic narrow inspector PASS: attached paper leaves the launcher clickable");
    }

    private static void waitsForParentAxis(GuiAxis axis, int width, int height) {
        Widget<?> parent = new Widget<>();
        parent.getArea()
            .setSize(width, height);
        StandardResizer parentSize = parent.resizer();
        parentSize.setResized(true, true, axis != GuiAxis.X, axis != GuiAxis.Y);

        Widget<?> child = new Widget<>().sizeRel(1f)
            .expanded();
        StandardResizer size = child.resizer();
        size.initialize(parentSize, parentSize);
        size.checkExpanded(axis);
        size.setResized(false);
        // The first traversal occurs before an ancestor Flow has allocated this parent.
        size.resize(true);
        size.resize(true);
        SimpleAssert.that(
            !size.isSizeCalculated(axis),
            "expanded axis remains pending across an unresolved-parent retry: " + axis);

        parentSize.setSizeResized(axis, true);
        SimpleFlow flow = new SimpleFlow();
        flow.widgets.add(child);
        flow.expanderCount = 1;
        int available = axis == GuiAxis.X ? width : height;
        flow.layout(axis, available, Box.ZERO, Alignment.MainAxis.START, 0);
        size.resize(true);
        SimpleAssert.eq(
            available,
            child.getArea()
                .getSize(axis),
            "actual MUI Flow allocates the complete remaining axis: " + axis);
        SimpleAssert.eq(
            axis == GuiAxis.X ? height : width,
            child.getArea()
                .getSize(axis.getOther()),
            "cross axis remains explicitly bounded: " + axis);
    }
}
