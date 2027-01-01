// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.

package com.miaokatze.gtmb.client.hologram;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;

import com.cleanroommc.modularui.api.UpOrDown;
import com.cleanroommc.modularui.api.drawable.IDrawable;
import com.cleanroommc.modularui.screen.ModularPanel;
import com.cleanroommc.modularui.utils.Alignment;
import com.cleanroommc.modularui.value.StringValue;
import com.cleanroommc.modularui.widget.Widget;
import com.cleanroommc.modularui.widgets.textfield.TextFieldWidget;
import com.miaokatze.miaoui.core.UiBehaviors;
import com.miaokatze.miaoui.skin.UiSkin;
import com.miaokatze.miaoui.widget.MiaoButton;
import com.miaokatze.miaoui.widget.MiaoDisplay.MiaoCard;

import codegt.mui2.v7.modules.NixieTubeDisplay;
import codegt.mui2.v7.modules.V8ControlSurfaces;

/** Local search and browsing over one complete server catalog. Index always belongs to the source catalog. */
public final class HologramControllerPickerLayout {

    public static final class Row {

        public final int index;
        public final String name, identity;
        public final IDrawable icon;
        public final long available;

        public Row(int index, String name, String identity, IDrawable icon, long available) {
            this.index = index;
            this.name = name;
            this.identity = identity;
            this.icon = icon;
            this.available = available;
        }
    }

    private final UiSkin.Context skin;
    private final Function<String, String> text;
    private final List<Row> rows = new ArrayList<>(), matches = new ArrayList<>();
    private String query = "";
    private int page, perPage;
    private Row selected;
    private String status = "loading";
    private boolean waiting, cancelAvailable = true;
    private final Consumer<Row> load;
    private final Runnable cancel, reload, browse;

    public HologramControllerPickerLayout(UiSkin.Context skin, Function<String, String> text, Consumer<Row> load,
        Runnable cancel, Runnable reload) {
        this(skin, text, load, cancel, reload, null);
    }

    public HologramControllerPickerLayout(UiSkin.Context skin, Function<String, String> text, Consumer<Row> load,
        Runnable cancel, Runnable reload, Runnable browse) {
        this.skin = skin;
        this.text = text;
        this.load = load;
        this.cancel = cancel;
        this.reload = reload;
        this.browse = browse;
    }

    public void catalog(List<Row> complete) {
        rows.clear();
        rows.addAll(complete);
        selected = null;
        page = 0;
        status = "";
        waiting = false;
        filter(query);
    }

    public void status(String key, boolean pending) {
        status = key;
        waiting = pending;
    }

    public void allowCancel(boolean allowed) {
        cancelAvailable = allowed;
    }

    private void filter(String value) {
        query = value;
        String needle = query.trim()
            .toLowerCase(Locale.ROOT);
        page = 0;
        matches.clear();
        for (Row row : rows) {
            if (needle.isEmpty() || row.name.toLowerCase(Locale.ROOT)
                .contains(needle)
                || row.identity.toLowerCase(Locale.ROOT)
                    .contains(needle))
                matches.add(row);
        }
        if (!matches.contains(selected)) selected = matches.isEmpty() ? null : matches.get(0);
    }

    public void mount(ModularPanel dialog, int viewportWidth, int viewportHeight) {
        int width = Math.max(230, Math.min(420, viewportWidth - 36));
        int height = Math.max(177, Math.min(258, viewportHeight - 28));
        int inner = width - 20;
        perPage = Math.max(2, (height - 117) / 22);
        dialog.size(width, height)
            .center()
            .background(IDrawable.EMPTY);
        MiaoCard card = new MiaoCard(skin).title(() -> text.apply("choose"))
            .sizeRel(1f);
        dialog.child(card);
        TextFieldWidget search = V8ControlSurfaces.skinInput(skin, new TextFieldWidget())
            .name("picker.search")
            .pos(10, 23)
            .size(inner - 82, 19)
            .value(new StringValue.Dynamic(() -> query, this::filter))
            .setFocusOnGuiOpen(true)
            .setMaxLength(96)
            .hintText(text.apply("search"))
            .autoUpdateOnChange(true);
        card.child(search);
        card.child(
            new MiaoButton(skin).name("picker.nei")
                .label("NEI")
                .availableIf(() -> browse != null)
                .action(browse)
                .tooltipBuilder(t -> t.addLine(text.apply("nei_help")))
                .pos(width - 87, 23)
                .size(30, 19));
        card.child(
            new MiaoButton(skin).name("picker.clear")
                .label(() -> text.apply("clear"))
                .action(() -> {
                    search.setText("");
                    filter("");
                })
                .pos(width - 52, 23)
                .size(42, 19));
        for (int i = 0; i < perPage; i++) {
            final int slot = i;
            MiaoButton button = new MiaoButton(skin) {

                @Override
                public boolean onMouseScroll(UpOrDown direction, int amount) {
                    turn(direction == UpOrDown.UP ? -1 : 1);
                    return true;
                }
            };
            button.variant(MiaoButton.Variant.ROW)
                .name("picker.row." + i)
                .selectedIf(() -> at(slot) != null && at(slot) == selected)
                .action(() -> selected = at(slot))
                .pos(10, 46 + i * 22)
                .size(inner, 21)
                .setEnabledIf(w -> at(slot) != null);
            button.overlay((context, x, y, w, h, theme) -> {
                Row row = at(slot);
                if (row == null) return;
                row.icon.draw(context, x + 4, y + 2, 16, 16, theme);
                String number = "×" + row.available;
                int countWidth = net.minecraft.client.Minecraft.getMinecraft().fontRenderer.getStringWidth(number) + 3;
                int ink = skin.skin()
                    .palette()
                    .textBody();
                UiBehaviors.drawFittedSingleLine(
                    row.name,
                    x + 24,
                    y,
                    w - 32 - countWidth,
                    h,
                    ink,
                    false,
                    Alignment.CenterLeft,
                    false);
                UiBehaviors.drawFittedSingleLine(
                    number,
                    x + w - 5 - countWidth,
                    y,
                    countWidth,
                    h,
                    ink,
                    false,
                    Alignment.CenterRight,
                    false);
            })
                .tooltipBuilder(t -> {
                    Row row = at(slot);
                    if (row != null) {
                        t.addLine(row.name);
                        t.addLine(row.identity);
                    }
                })
                .tooltipAutoUpdate(true);
            card.child(button);
        }
        int controlsY = height - 71;
        card.child(label(() -> {
            if (!status.isEmpty()) return text.apply(status);
            if (matches.isEmpty()) return text.apply(
                query.trim()
                    .isEmpty() ? "empty" : "no_matches");
            return "";
        }).name("picker.status")
            .pos(14, 47)
            .size(inner - 8, 25)
            .setEnabledIf(w -> matches.isEmpty()));
        card.child(
            new MiaoButton(skin).name("picker.prev")
                .label("<")
                .availableIf(() -> page > 0)
                .action(() -> turn(-1))
                .pos(10, controlsY)
                .size(24, 17));
        card.child(
            label(() -> (page + 1) + " / " + pages()).name("picker.page")
                .pos(34, controlsY)
                .size(56, 17));
        card.child(
            new MiaoButton(skin).name("picker.next")
                .label(">")
                .availableIf(() -> page + 1 < pages())
                .action(() -> turn(1))
                .pos(90, controlsY)
                .size(24, 17));
        card.child(
            new MiaoButton(skin).name("picker.refresh")
                .label(() -> text.apply("refresh"))
                .availableIf(() -> !waiting)
                .action(reload)
                .pos(width - 69, controlsY)
                .size(59, 17));
        int meterWidth = Math.min(174, (width - 32) / 2);
        card.child(
            new NixieTubeDisplay(skin, "picker.available").themedHousing()
                .value(() -> selected == null ? "-" : Long.toString(selected.available))
                .caption(() -> text.apply("available"))
                .pos(10, height - 50)
                .size(meterWidth, 42)
                .setEnabledIf(w -> selected != null));
        int rightX = 17 + meterWidth, rightWidth = width - 10 - rightX;
        card.child(
            label(
                () -> status.isEmpty() ? (selected == null ? "" : selected.name)
                    : rows.isEmpty() ? "" : text.apply(status)).name("picker.selection")
                        .pos(rightX, height - 50)
                        .size(rightWidth, 19));
        int cancelWidth = Math.max(45, rightWidth / 3);
        card.child(
            new MiaoButton(skin).name("picker.cancel")
                .label(() -> text.apply("cancel"))
                .availableIf(() -> cancelAvailable)
                .action(cancel)
                .pos(rightX, height - 29)
                .size(cancelWidth, 19));
        card.child(
            new MiaoButton(skin).name("picker.load")
                .variant(MiaoButton.Variant.PRIMARY)
                .label(() -> text.apply("load"))
                .availableIf(() -> selected != null && !waiting && status.isEmpty())
                .action(() -> load.accept(selected))
                .pos(rightX + cancelWidth + 3, height - 29)
                .size(rightWidth - cancelWidth - 3, 19));
    }

    private Widget<?> label(Supplier<String> words) {
        return new Widget<>().background(
            (context, x, y, w, h, theme) -> UiBehaviors.drawFittedSingleLine(
                words.get(),
                x,
                y,
                w,
                h,
                skin.skin()
                    .palette()
                    .textBody(),
                false,
                Alignment.Center,
                false));
    }

    private Row at(int slot) {
        int index = page * perPage + slot;
        return index < matches.size() ? matches.get(index) : null;
    }

    private int pages() {
        return Math.max(1, (matches.size() + perPage - 1) / perPage);
    }

    private void turn(int delta) {
        page = Math.max(0, Math.min(pages() - 1, page + delta));
    }
}
