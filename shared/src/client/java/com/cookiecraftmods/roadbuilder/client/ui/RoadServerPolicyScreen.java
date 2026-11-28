package com.cookiecraftmods.roadbuilder.client.ui;

import com.cookiecraftmods.roadbuilder.client.networking.RoadBuilderClientNetworking;
import com.cookiecraftmods.roadbuilder.config.RoadBuilderServerPolicy;
import com.cookiecraftmods.roadbuilder.networking.RoadServerPolicyRequestC2SPacket;
import com.cookiecraftmods.roadbuilder.networking.RoadServerPolicyResultS2CPacket;
import com.cookiecraftmods.roadbuilder.placement.ConstructionLimits;
import com.cookiecraftmods.roadbuilder.preset.TrafficHandedness;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

import static com.cookiecraftmods.roadbuilder.client.ui.UIStyle.*;

public final class RoadServerPolicyScreen extends RoadBuilderScreen {
    private static final String KEY = "screen.roadbuilder.settings.server_policy.";
    private static final int PADDING = 8;
    private static final int GAP = 4;
    private static final int REQUEST_TIMEOUT_TICKS = 200;

    private final Screen parent;
    private final ClientPacketListener connection;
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
    private UiRectangle panel;
    private UiRectangle body;
    private RoadTextButton reloadButton;
    private RoadTextButton saveButton;
    private RoadTextButton trafficButton;
    private RoadTextButton currentTab;

    RoadServerPolicyScreen(Screen parent, ClientPacketListener connection) {
        super(text("title"));
        this.parent = parent;
        this.connection = connection;
    }

    @Override
    protected void init() {
        if (!opened) {
            opened = true;
            reload();
        }
        rebuildControls();
    }

    private void rebuildControls() {
        rebuildPending = false;
        setFocused(null);
        clearWidgets();
        rows.clear();
        inputs.clear();
        trafficButton = null;

        int panelWidth = Math.min(380, Math.max(1, width - PADDING * 2));
        int panelHeight = Math.min(238, Math.max(1, height - PADDING * 2));
        panel = new UiRectangle((width - panelWidth) / 2, (height - panelHeight) / 2, panelWidth, panelHeight);
        int left = panel.x() + PADDING;
        int contentWidth = Math.max(1, panelWidth - PADDING * 2);
        int right = left + contentWidth;
        int tabY = panel.y() + 41;
        int tabWidth = Math.max(1, (contentWidth - GAP) / 2);
        addTab(Page.CONSTRUCTION, new UiRectangle(left, tabY, tabWidth, 20));
        addTab(Page.GENERAL, new UiRectangle(left + tabWidth + GAP, tabY,
                Math.max(1, contentWidth - tabWidth - GAP), 20));
        body = new UiRectangle(left, tabY + 24, contentWidth, Math.max(1, panelHeight - 113));

        if (configured != null) {
            if (page == Page.CONSTRUCTION) {
                addNumber(NumberField.DISTANCE);
                addNumber(NumberField.AFFECTED_BLOCKS);
                addNumber(NumberField.TOUCHED_CHUNKS);
                addNumber(NumberField.PLANNING_CANDIDATES);
                addNumber(NumberField.GRADE);
            } else {
                addNumber(NumberField.TRANSITIONS);
                trafficButton = addRenderableWidget(new RoadTextButton(
                        row("traffic_handedness", false), trafficLabel(), RoadTextButton.Style.NORMAL, button -> {
                            trafficSide = trafficSide == TrafficHandedness.RHT ? TrafficHandedness.LHT : TrafficHandedness.RHT;
                            button.setMessage(trafficLabel());
                            draftChanged();
                        }));
                addReadOnly("force_restore_permission_level",
                        Component.literal(Integer.toString(configured.forceRestorePermissionLevel())));
                addReadOnly("durable_journal_required", configured.durableJournalRequired()
                        ? CommonComponents.OPTION_ON : CommonComponents.OPTION_OFF);
            }
        }

        int buttonY = panel.bottom() - 26;
        int buttonWidth = Math.min(108, Math.max(1, (contentWidth - GAP * 2) / 3));
        reloadButton = addButton(new UiRectangle(left, buttonY, buttonWidth, 20),
                text("reload"), RoadTextButton.Style.NORMAL, this::reload);
        reloadButton.setTooltip(Tooltip.create(text("reload_hint")));
        addButton(new UiRectangle(right - buttonWidth * 2 - GAP, buttonY, buttonWidth, 20),
                CommonComponents.GUI_BACK, RoadTextButton.Style.NORMAL, this::onClose);
        saveButton = addButton(new UiRectangle(right - buttonWidth, buttonY, buttonWidth, 20),
                text("save"), RoadTextButton.Style.PRIMARY, this::save);
        refreshButtons();
    }

    private void addTab(Page target, UiRectangle bounds) {
        RoadTextButton button = addButton(bounds, text(target.name().toLowerCase(Locale.ROOT)),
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

    private RoadTextButton addButton(UiRectangle bounds, Component label,
                                     RoadTextButton.Style style, Runnable action) {
        return addRenderableWidget(new RoadTextButton(bounds, label, style, action));
    }

    private UiRectangle row(String key, boolean inactive) {
        int rowCount = page == Page.CONSTRUCTION ? 5 : 4;
        int step = Math.min(25, Math.max(1, (body.height() - PADDING) / rowCount));
        int height = Math.max(1, Math.min(20, step - 2));
        int y = body.y() + (body.height() - rowCount * step) / 2
                + rows.size() * step + (step - height) / 2;
        int width = Math.max(1, Math.min(132, (body.width() - PADDING * 2) * 2 / 5));
        UiRectangle control = new UiRectangle(body.right() - PADDING - width, y, width, height);
        rows.add(new Row(text(key + (inactive ? ".inactive" : "")), control, inactive));
        return control;
    }

    private void addNumber(NumberField field) {
        UiRectangle bounds = row(field.key, false);
        EditBox input = new EditBox(font, bounds.x(), bounds.y(), bounds.width(), bounds.height(), text(field.key));
        input.setMaxLength(32);
        input.setTextColor(TEXT_PRIMARY);
        input.setValue(values.get(field));
        input.setTooltip(Tooltip.create(field.hint()));
        input.setResponder(value -> {
            values.put(field, value);
            draftChanged();
        });
        inputs.put(field, addRenderableWidget(input));
    }

    private void addReadOnly(String key, Component value) {
        RoadTextButton button = addButton(row(key, true), value, RoadTextButton.Style.NORMAL, () -> {});
        button.active = false;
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
                        number(NumberField.GRADE)),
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
        boolean ready = connection != null && connection == minecraft.getConnection() && pending == null;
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
        if (connection == null || connection != minecraft.getConnection()
                || !RoadBuilderClientNetworking.sendServerPolicyRequest(packet)) {
            showStatus("unavailable", true);
        } else {
            pending = packet.requestId();
            requestTicks = 0;
            showStatus(progress, false);
        }
        refreshButtons();
    }

    @Override
    public void tick() {
        if (connection != minecraft.getConnection() && (configured != null || pending != null)) {
            pending = null;
            configured = null;
            showStatus("unavailable", true);
            rebuildPending = true;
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
        if (rebuildPending) {
            rebuildControls();
            setFocused(currentTab);
        }
        inputs.values().forEach(RoadServerPolicyScreen::tickEditBox);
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

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        renderRoadBackground(graphics);
        graphics.fill(panel.x(), panel.y(), panel.right(), panel.bottom(), BACKGROUND_FRAME);
        graphics.renderOutline(panel.x(), panel.y(), panel.width(), panel.height(), BORDER_FRAME);
        graphics.drawString(font, title, body.x(), panel.y() + 9, TEXT_PRIMARY, false);
        drawLines(graphics, text("restart_hint"), body.x(), panel.y() + 22, body.width(), 2, TEXT_SECONDARY);
        graphics.fill(body.x(), body.y(), body.right(), body.bottom(), BACKGROUND_PANEL);
        graphics.renderOutline(body.x(), body.y(), body.width(), body.height(), BORDER_PANEL);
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
        boolean showInvalid = invalidDraft && status.getString().isEmpty();
        drawLines(graphics, showInvalid ? text("invalid") : status,
                body.x(), panel.bottom() - 45, body.width(), 2, error || showInvalid ? TEXT_ERROR : TEXT_PRIMARY);
        super.render(graphics, mouseX, mouseY, partialTick);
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

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    @Override
    public void onClose() {
        minecraft.setScreen(parent);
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
                default -> text("integer_hint", formatDecimal(maximum));
            };
        }
    }

    private record Row(Component label, UiRectangle control, boolean inactive) {
    }
}
