package com.cookiecraftmods.roadbuilder.client.ui;

import com.cookiecraftmods.roadbuilder.client.networking.RoadBuilderClientNetworking;
import com.cookiecraftmods.roadbuilder.config.RoadBuilderServerPolicy;
import com.cookiecraftmods.roadbuilder.networking.RoadServerPolicyRequestC2SPacket;
import com.cookiecraftmods.roadbuilder.networking.RoadServerPolicyResultS2CPacket;
import com.cookiecraftmods.roadbuilder.placement.ConstructionLimits;
import com.cookiecraftmods.roadbuilder.preset.TrafficHandedness;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.function.Consumer;

import static com.cookiecraftmods.roadbuilder.client.ui.UIStyle.*;

final class RoadServerPolicyPanel {
    private static final String KEY = "screen.roadbuilder.settings.server_policy.";
    private static final int PADDING = 8;
    private static final int GAP = 4;
    private static final int REQUEST_TIMEOUT_TICKS = 200;

    private ClientPacketListener connection;
    private final EnumMap<NumberField, String> values = new EnumMap<>(NumberField.class);
    private final EnumMap<NumberField, EditBox> inputs = new EnumMap<>(NumberField.class);
    private final List<Row> rows = new ArrayList<>();
    private RoadBuilderServerPolicy configured;
    private TrafficHandedness trafficSide;
    private Page page = Page.CONSTRUCTION;
    private UUID pending;
    private int requestTicks;
    private boolean opened;
    private boolean stale;
    private boolean rebuildPending;
    private boolean invalidDraft;
    private Component status = Component.empty();
    private boolean error;
    private Font font;
    private UiRectangle fields;
    private RoadTextButton reloadButton;
    private RoadTextButton saveButton;
    private RoadTextButton trafficButton;
    private RoadTextButton currentTab;

    void open(ClientPacketListener currentConnection) {
        if (!opened || connection != currentConnection) {
            resetConnection(currentConnection);
            opened = true;
            reload();
        }
    }

    boolean needsRebuild() {
        return rebuildPending;
    }

    RoadTextButton selectedTab() {
        return currentTab;
    }

    void addControls(UiRectangle body, int footerY, Font font, Consumer<AbstractWidget> addWidget,
                     Runnable back, Runnable openImport) {
        rebuildPending = false;
        this.font = font;
        rows.clear();
        inputs.clear();
        trafficButton = null;

        int left = body.x() + PADDING;
        int contentWidth = Math.max(1, body.width() - PADDING * 2);
        int tabY = body.y() + GAP;
        int tabWidth = Math.max(1, (contentWidth - GAP) / 2);
        addTab(addWidget, Page.CONSTRUCTION, new UiRectangle(left, tabY, tabWidth, 18));
        addTab(addWidget, Page.GENERAL, new UiRectangle(left + tabWidth + GAP, tabY,
                Math.max(1, contentWidth - tabWidth - GAP), 18));
        fields = new UiRectangle(body.x(), tabY + 18 + GAP, body.width(),
                Math.max(1, body.bottom() - tabY - 18 - GAP));

        if (configured != null) {
            if (page == Page.CONSTRUCTION) {
                addNumber(addWidget, NumberField.DISTANCE);
                addNumber(addWidget, NumberField.AFFECTED_BLOCKS);
                addNumber(addWidget, NumberField.TOUCHED_CHUNKS);
                addNumber(addWidget, NumberField.PLANNING_CANDIDATES);
                addNumber(addWidget, NumberField.GRADE);
                addNumber(addWidget, NumberField.MINIMUM_TYPE_LENGTH);
            } else {
                addNumber(addWidget, NumberField.TRANSITIONS);
                trafficButton = new RoadTextButton(
                        row(text("traffic_handedness"), false), trafficLabel(), RoadTextButton.Style.NORMAL, button -> {
                            trafficSide = trafficSide == TrafficHandedness.RHT ? TrafficHandedness.LHT : TrafficHandedness.RHT;
                            button.setMessage(trafficLabel());
                            draftChanged();
                        });
                addWidget.accept(trafficButton);
                addReadOnly(addWidget, "force_restore_permission_level",
                        Component.literal(Integer.toString(configured.forceRestorePermissionLevel())));
                addReadOnly(addWidget, "durable_journal_required", configured.durableJournalRequired()
                        ? CommonComponents.OPTION_ON : CommonComponents.OPTION_OFF);
            }
        }

        if (page == Page.GENERAL) {
            addButton(addWidget, row(text("road_packs"), false), text("open_import"),
                    RoadTextButton.Style.NORMAL, openImport);
        }

        int buttonWidth = Math.min(108, Math.max(1, (body.width() - GAP * 2) / 3));
        int right = body.right();
        reloadButton = addButton(addWidget, new UiRectangle(body.x(), footerY, buttonWidth, 20),
                text("reload"), RoadTextButton.Style.NORMAL, this::reload);
        reloadButton.setTooltip(Tooltip.create(text("reload_hint")));
        addButton(addWidget, new UiRectangle(right - buttonWidth * 2 - GAP, footerY, buttonWidth, 20),
                CommonComponents.GUI_BACK, RoadTextButton.Style.NORMAL, back);
        saveButton = addButton(addWidget, new UiRectangle(right - buttonWidth, footerY, buttonWidth, 20),
                text("save"), RoadTextButton.Style.PRIMARY, this::save);
        saveButton.setTooltip(Tooltip.create(text("restart_hint")));
        refreshButtons();
    }

    private void addTab(Consumer<AbstractWidget> addWidget, Page target, UiRectangle bounds) {
        RoadTextButton button = addButton(addWidget, bounds, text(target.name().toLowerCase(Locale.ROOT)),
                page == target ? RoadTextButton.Style.SELECTED : RoadTextButton.Style.NORMAL, () -> {
                    if (page != target) {
                        page = target;
                        rebuildPending = true;
                    }
                });
        if (page == target) {
            currentTab = button;
        }
    }

    private RoadTextButton addButton(Consumer<AbstractWidget> addWidget, UiRectangle bounds, Component label,
                                     RoadTextButton.Style style, Runnable action) {
        RoadTextButton button = new RoadTextButton(bounds, label, style, action);
        addWidget.accept(button);
        return button;
    }

    private UiRectangle row(Component label, boolean inactive) {
        int rowCount = page == Page.CONSTRUCTION ? 6 : configured == null ? 1 : 5;
        int step = Math.min(25, Math.max(1, (fields.height() - GAP) / rowCount));
        int height = Math.max(1, Math.min(20, step - 2));
        int y = fields.y() + (fields.height() - rowCount * step) / 2
                + rows.size() * step + (step - height) / 2;
        int width = Math.max(1, Math.min(132, (fields.width() - PADDING * 2) * 2 / 5));
        UiRectangle control = new UiRectangle(fields.right() - PADDING - width, y, width, height);
        rows.add(new Row(label, control, inactive));
        return control;
    }

    private void addNumber(Consumer<AbstractWidget> addWidget, NumberField field) {
        UiRectangle bounds = row(text(field.key), false);
        EditBox input = new EditBox(font, bounds.x(), bounds.y(), bounds.width(), bounds.height(), text(field.key));
        input.setMaxLength(32);
        input.setTextColor(TEXT_PRIMARY);
        input.setValue(values.get(field));
        input.setTooltip(Tooltip.create(field.hint()));
        input.setResponder(value -> {
            values.put(field, value);
            draftChanged();
        });
        inputs.put(field, input);
        addWidget.accept(input);
    }

    private void addReadOnly(Consumer<AbstractWidget> addWidget, String key, Component value) {
        Component label = text(key + ".inactive");
        RoadTextButton button = addButton(addWidget, row(label, true),
                value, RoadTextButton.Style.NORMAL, () -> {});
        button.active = false;
        button.setTooltip(Tooltip.create(label));
    }

    private Component trafficLabel() {
        return text(trafficSide == TrafficHandedness.RHT ? "right_hand" : "left_hand");
    }

    private void resetDraft(RoadBuilderServerPolicy policy) {
        configured = policy;
        ConstructionLimits limits = policy.constructionLimits();
        values.put(NumberField.DISTANCE, formatDecimal(limits.maximumDistance()));
        values.put(NumberField.AFFECTED_BLOCKS, Integer.toString(limits.maximumAffectedBlocks()));
        values.put(NumberField.TOUCHED_CHUNKS, Integer.toString(limits.maximumTouchedChunks()));
        values.put(NumberField.PLANNING_CANDIDATES, Integer.toString(limits.maximumPlanningCandidates()));
        values.put(NumberField.GRADE, formatDecimal(limits.maximumGrade()));
        values.put(NumberField.MINIMUM_TYPE_LENGTH, Integer.toString(limits.minimumRoadTypeLength()));
        values.put(NumberField.TRANSITIONS, Integer.toString(policy.transitionsPerTick()));
        trafficSide = policy.trafficHandedness();
        stale = false;
        rebuildPending = true;
    }

    private static String formatDecimal(double value) {
        BigDecimal decimal = BigDecimal.valueOf(value).stripTrailingZeros();
        return Math.abs(decimal.scale()) > 24 ? decimal.toString() : decimal.toPlainString();
    }

    private double number(NumberField field) {
        try {
            double value = Double.parseDouble(values.get(field).strip().replace(',', '.'));
            if (value >= field.minimum && value <= field.maximum && (!field.whole || value == Math.rint(value))) {
                return value;
            }
        } catch (NumberFormatException ignored) {
            // Keep incomplete text visible while it is being edited.
        }
        return Double.NaN;
    }

    private RoadBuilderServerPolicy draft() {
        if (configured == null) {
            return null;
        }
        for (NumberField field : NumberField.values()) {
            if (Double.isNaN(number(field))) {
                return null;
            }
        }
        return new RoadBuilderServerPolicy(
                configured.schemaVersion(),
                new ConstructionLimits(number(NumberField.DISTANCE), (int) number(NumberField.AFFECTED_BLOCKS),
                        (int) number(NumberField.TOUCHED_CHUNKS), (int) number(NumberField.PLANNING_CANDIDATES),
                        number(NumberField.GRADE), (int) number(NumberField.MINIMUM_TYPE_LENGTH)),
                (int) number(NumberField.TRANSITIONS), configured.forceRestorePermissionLevel(),
                trafficSide, configured.durableJournalRequired()
        );
    }

    private void draftChanged() {
        if (!stale && pending == null) {
            showStatus(null, false);
        }
        refreshButtons();
    }

    private void refreshButtons() {
        if (saveButton == null) {
            return;
        }
        boolean ready = connection != null && connection == Minecraft.getInstance().getConnection() && pending == null;
        RoadBuilderServerPolicy draft = draft();
        invalidDraft = configured != null && draft == null;
        reloadButton.active = ready;
        saveButton.active = ready && !stale && draft != null && !draft.equals(configured);
        inputs.values().forEach(box -> {
            box.active = ready;
            box.setEditable(ready);
        });
        if (trafficButton != null) {
            trafficButton.active = ready;
        }
    }

    private void reload() {
        send(RoadServerPolicyRequestC2SPacket.load(UUID.randomUUID()), "loading");
    }

    private void save() {
        RoadBuilderServerPolicy proposed = draft();
        if (!stale && proposed != null && !proposed.equals(configured)) {
            send(RoadServerPolicyRequestC2SPacket.save(UUID.randomUUID(), configured, proposed), "saving");
        }
    }

    private void send(RoadServerPolicyRequestC2SPacket packet, String progress) {
        if (pending != null) {
            return;
        }
        if (connection == null || connection != Minecraft.getInstance().getConnection()
                || !RoadBuilderClientNetworking.sendServerPolicyRequest(packet)) {
            showStatus("unavailable", true);
        } else {
            pending = packet.requestId();
            requestTicks = 0;
            showStatus(progress, false);
        }
        refreshButtons();
    }

    void tick(ClientPacketListener currentConnection) {
        if (opened && connection != currentConnection) {
            resetConnection(currentConnection);
            opened = false;
        }
        if (pending != null) {
            var result = RoadBuilderClientNetworking.takeServerPolicyResult(pending);
            if (result.isPresent()) {
                pending = null;
                receive(result.orElseThrow());
                refreshButtons();
            } else if (++requestTicks >= REQUEST_TIMEOUT_TICKS) {
                pending = null;
                showStatus("timed_out", true);
                refreshButtons();
            }
        }
        inputs.values().forEach(RoadBuilderScreen::tickEditBox);
    }

    private void resetConnection(ClientPacketListener currentConnection) {
        connection = currentConnection;
        pending = null;
        configured = null;
        stale = false;
        showStatus("unavailable", true);
        rebuildPending = true;
    }

    private void receive(RoadServerPolicyResultS2CPacket result) {
        switch (result.code()) {
            case LOADED, SAVED -> {
                resetDraft(result.policy());
                showStatus(result.code() == RoadServerPolicyResultS2CPacket.Code.SAVED ? "saved" : null, false);
            }
            case STALE -> {
                stale = true;
                showStatus("stale", true);
            }
            case NOT_AUTHORIZED -> {
                configured = null;
                rebuildPending = true;
                showStatus("not_authorized", true);
            }
            case READ_FAILED -> showStatus("read_failed", true);
            case SAVE_FAILED -> showStatus("save_failed", true);
        }
    }

    private void showStatus(String key, boolean error) {
        status = key == null ? Component.empty() : text(key);
        this.error = error;
    }

    void render(GuiGraphics graphics, UiRectangle body, int statusY) {
        int x = body.x() + PADDING;
        for (Row row : rows) {
            UiRectangle control = row.control();
            var label = font.split(row.label(), Math.max(1, control.x() - x - GAP));
            int count = Math.min(label.size(), Math.max(1, control.height() / font.lineHeight));
            int y = control.y() + (control.height() - count * font.lineHeight) / 2;
            for (int line = 0; line < count; line++) {
                graphics.drawString(font, label.get(line), x, y + line * font.lineHeight,
                        row.inactive() ? TEXT_SECONDARY : TEXT_PRIMARY, false);
            }
        }
        if (status.getString().isEmpty()) {
            drawLines(graphics, text(invalidDraft ? "invalid" : "restart_hint"),
                    body.x(), statusY, body.width(), 2, invalidDraft ? TEXT_ERROR : TEXT_SECONDARY);
        } else {
            drawLines(graphics, status, body.x(), statusY, body.width(), 2, error ? TEXT_ERROR : TEXT_PRIMARY);
        }
    }

    void renderFieldOutlines(GuiGraphics graphics) {
        inputs.forEach((field, input) -> {
            if (Double.isNaN(number(field))) {
                graphics.renderOutline(input.getX(), input.getY(), input.getWidth(), input.getHeight(), TEXT_ERROR);
            }
        });
    }

    private void drawLines(GuiGraphics graphics, Component label, int x, int y, int width, int maximum, int color) {
        var lines = font.split(label, width);
        for (int i = 0; i < Math.min(lines.size(), maximum); i++) {
            graphics.drawString(font, lines.get(i), x, y + i * font.lineHeight, color, false);
        }
    }

    private static Component text(String suffix, Object... arguments) {
        return Component.translatable(KEY + suffix, arguments);
    }

    private enum Page {
        CONSTRUCTION,
        GENERAL
    }

    private enum NumberField {
        DISTANCE("maximum_distance", Double.MIN_VALUE, ConstructionLimits.MAXIMUM_CONFIGURABLE_DISTANCE, false),
        AFFECTED_BLOCKS("maximum_affected_blocks", 1, Integer.MAX_VALUE, true),
        TOUCHED_CHUNKS("maximum_touched_chunks", 1, ConstructionLimits.MAXIMUM_CONFIGURABLE_TOUCHED_CHUNKS, true),
        PLANNING_CANDIDATES("maximum_planning_candidates", 1, ConstructionLimits.MAXIMUM_CONFIGURABLE_PLANNING_CANDIDATES, true),
        GRADE("maximum_grade", 0, ConstructionLimits.MAXIMUM_CONFIGURABLE_GRADE, false),
        MINIMUM_TYPE_LENGTH("minimum_road_type_length", ConstructionLimits.MINIMUM_CONFIGURABLE_ROAD_TYPE_LENGTH,
                Integer.MAX_VALUE, true),
        TRANSITIONS("transitions_per_tick", 1, RoadBuilderServerPolicy.MAXIMUM_TRANSITIONS_PER_TICK, true);

        private final String key;
        private final double minimum;
        private final double maximum;
        private final boolean whole;

        NumberField(String key, double minimum, double maximum, boolean whole) {
            this.key = key;
            this.minimum = minimum;
            this.maximum = maximum;
            this.whole = whole;
        }

        Component hint() {
            return switch (this) {
                case DISTANCE -> text("distance_hint", formatDecimal(maximum));
                case GRADE -> text("grade_hint");
                case MINIMUM_TYPE_LENGTH -> text("minimum_road_type_length_hint");
                default -> text("integer_hint", formatDecimal(maximum));
            };
        }
    }

    private record Row(Component label, UiRectangle control, boolean inactive) {
    }
}
