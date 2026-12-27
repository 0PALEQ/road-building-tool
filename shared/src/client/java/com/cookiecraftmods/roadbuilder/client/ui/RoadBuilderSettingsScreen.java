package com.cookiecraftmods.roadbuilder.client.ui;

import com.cookiecraftmods.roadbuilder.RoadBuilder;
import com.cookiecraftmods.roadbuilder.client.config.RoadBuilderClientPreferences;
import com.cookiecraftmods.roadbuilder.client.config.RoadBuilderClientPreferencesLoader;
import com.cookiecraftmods.roadbuilder.client.tool.RoadSnapPriority;
import com.cookiecraftmods.roadbuilder.client.tool.RoadSnapSettings;
import com.cookiecraftmods.roadbuilder.compat.MinecraftIds;
import com.cookiecraftmods.roadbuilder.network.RoadDecorationSpacing;
import com.cookiecraftmods.roadbuilder.preset.RoadMaterialPalette;
import com.cookiecraftmods.roadbuilder.preset.RoadSurfaceRole;
import net.minecraft.Util;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.ConfirmLinkScreen;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.FormattedCharSequence;

import java.io.IOException;
import java.math.BigDecimal;
import java.net.URI;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

import static com.cookiecraftmods.roadbuilder.client.ui.UIStyle.*;

public final class RoadBuilderSettingsScreen extends RoadBuilderScreen {
    private static final String KEY = "screen.roadbuilder.settings.";
    private static final int PADDING = 8;
    private static final int GAP = 4;
    private static final URI KOFI_PAGE = URI.create("https://ko-fi.com/cookiecraftmods");
    private static final ResourceLocation KOFI_LOGO =
            MinecraftIds.id("roadbuilder", "textures/gui/kofi_logo.png");
    private static final int KOFI_LOGO_WIDTH = 984;
    private static final int KOFI_LOGO_HEIGHT = 269;

    private final RoadBuilderClientPreferences initial;
    private final Consumer<RoadBuilderClientPreferences> applyPreferences;
    private final EnumMap<Distance, String> distances = new EnumMap<>(Distance.class);
    private final EnumMap<Distance, EditBox> distanceBoxes = new EnumMap<>(Distance.class);
    private final List<Row> rows = new ArrayList<>();
    private final RoadServerPolicyPanel serverPolicy = new RoadServerPolicyPanel();
    private final RoadPackImportPanel packImport = new RoadPackImportPanel();
    private Section section = Section.CAMERA;
    private Section personalSection = Section.CAMERA;
    private boolean invertMovement;
    private boolean invertHorizontalDrag;
    private boolean invertVerticalDrag;
    private boolean gridEnabled;
    private boolean tangentEnabled;
    private boolean streetLamps;
    private RoadMaterialPalette defaultRoadMaterials;
    private boolean forceDefaultMaterials;
    private boolean editingMaterials;
    private RoadSnapPriority priority;
    private UiRectangle panel;
    private UiRectangle body;
    private RoadTextButton saveButton;
    private RoadTextButton defaultsButton;
    private RoadTextButton sectionButton;
    private RoadTextButton supportButton;
    private boolean rebuildPending;
    private boolean invalidDraft;
    private boolean saveFailed;
    private boolean showPackImport;

    public RoadBuilderSettingsScreen(
            RoadBuilderClientPreferences preferences,
            Consumer<RoadBuilderClientPreferences> applyPreferences
    ) {
        super(text("title"));
        this.initial = preferences;
        this.applyPreferences = applyPreferences;
        populateDraft(preferences);
    }

    @Override
    protected void init() {
        rebuildControls();
    }

    private void rebuildControls() {
        rebuildPending = false;
        setFocused(null);
        clearWidgets();
        rows.clear();
        distanceBoxes.clear();

        int panelWidth = Math.min(380, Math.max(1, width - 16));
        int panelHeight = Math.min(238, Math.max(1, height - 16));
        panel = new UiRectangle((width - panelWidth) / 2, (height - panelHeight) / 2,
                panelWidth, panelHeight);
        int left = panel.x() + PADDING;
        int contentWidth = Math.max(1, panel.width() - PADDING * 2);
        addSupportButton(left + contentWidth, Math.min(60, Math.max(1, contentWidth / 3)));
        int tabCount = Section.values().length;
        int tabWidth = Math.max(1, (contentWidth - GAP * (tabCount - 1)) / tabCount);
        int tabY = panel.y() + 29;
        for (Section target : Section.values()) {
            RoadTextButton button = addButton(
                    new UiRectangle(left + target.ordinal() * (tabWidth + GAP), tabY,
                            target.ordinal() == tabCount - 1
                                    ? Math.max(1, contentWidth - (tabCount - 1) * (tabWidth + GAP))
                                    : tabWidth, 20),
                    text(target.name().toLowerCase(Locale.ROOT)),
                    section == target ? RoadTextButton.Style.SELECTED : RoadTextButton.Style.NORMAL,
                    () -> selectSection(target));
            if (section == target) {
                sectionButton = button;
            }
        }

        int bodyMargin = section == Section.SERVER ? 100 : 94;
        body = new UiRectangle(left, tabY + 24, contentWidth, Math.max(1, panel.height() - bodyMargin));
        if (section == Section.SERVER) {
            int footerY = panel.bottom() - 26;
            if (showPackImport) {
                packImport.addControls(body, this::addRenderableWidget);
                int backWidth = Math.min(100, contentWidth);
                addButton(new UiRectangle(body.right() - backWidth, footerY, backWidth, 20),
                        CommonComponents.GUI_BACK, RoadTextButton.Style.NORMAL, this::closePackImport);
            } else {
                serverPolicy.open(minecraft.getConnection());
                serverPolicy.addControls(body, footerY, font, this::addRenderableWidget,
                        () -> selectSection(personalSection), this::openPackImport);
            }
            return;
        }

        if (section == Section.CAMERA) {
            addToggle("invert_movement", () -> invertMovement, value -> invertMovement = value);
            addToggle("invert_horizontal_drag", () -> invertHorizontalDrag, value -> invertHorizontalDrag = value);
            addToggle("invert_vertical_drag", () -> invertVerticalDrag, value -> invertVerticalDrag = value);
        } else if (editingMaterials) {
            addButton(row("default_road_materials"), CommonComponents.GUI_BACK,
                    RoadTextButton.Style.NORMAL, () -> editMaterials(false));
            for (RoadSurfaceRole role : RoadSurfaceRole.values()) {
                addMaterial(role);
            }
        } else if (section == Section.CONSTRUCTION) {
            addToggle("street_lamps", () -> streetLamps, value -> streetLamps = value);
            addDistance(Distance.LAMP_SPACING);
            addDistance(Distance.TREE_SPACING);
            addButton(row("default_road_materials"), text("edit_materials"),
                    RoadTextButton.Style.NORMAL, () -> editMaterials(true))
                    .setTooltip(Tooltip.create(text("default_road_materials_hint")));
            addToggle("force_default_materials", () -> forceDefaultMaterials, value -> forceDefaultMaterials = value)
                    .setTooltip(Tooltip.create(text("force_default_materials_hint")));
        } else {
            addDistance(Distance.SNAP_RANGE);
            addDistance(Distance.LANE_PORT_SNAP_RANGE);
            addDistance(Distance.GRID_SPACING);
            addDistance(Distance.GUIDELINE_RANGE);
            addToggle("grid_enabled", () -> gridEnabled, value -> gridEnabled = value);
            addToggle("tangent_enabled", () -> tangentEnabled, value -> tangentEnabled = value);
            RoadTextButton cycle = addRenderableWidget(new RoadTextButton(
                    row("priority"), priorityLabel(), RoadTextButton.Style.NORMAL, this::cyclePriority));
            cycle.setTooltip(Tooltip.create(text("priority_hint")));
        }

        int buttonWidth = Math.min(100, Math.max(1, (contentWidth - GAP * 2) / 3));
        int buttonY = panel.bottom() - 26;
        int right = left + contentWidth;
        defaultsButton = addButton(new UiRectangle(left, buttonY, buttonWidth, 20),
                text("defaults"), RoadTextButton.Style.NORMAL, this::restoreDefaults);
        addButton(new UiRectangle(right - 2 * buttonWidth - GAP, buttonY, buttonWidth, 20),
                CommonComponents.GUI_CANCEL, RoadTextButton.Style.NORMAL, super::onClose);
        saveButton = addButton(new UiRectangle(right - buttonWidth, buttonY, buttonWidth, 20),
                text("save"), RoadTextButton.Style.PRIMARY, this::save);
        refreshButtons();
    }

    private void addSupportButton(int right, int buttonWidth) {
        UiRectangle bounds = new UiRectangle(right - buttonWidth, panel.y() + 5, buttonWidth, 20);
        Component label = text("support_kofi");
        supportButton = addRenderableWidget(new RoadTextButton(
                bounds, label, RoadTextButton.Style.NORMAL, this::openSupportPage) {
            @Override
            void renderContent(GuiGraphics graphics, int left, int top) {
                int logoWidth = Math.max(1, getWidth() - 8);
                int logoHeight = Math.max(1, Math.round(logoWidth * KOFI_LOGO_HEIGHT / (float) KOFI_LOGO_WIDTH));
                RoadGuiDrawing.texture(graphics, KOFI_LOGO,
                        left + (getWidth() - logoWidth) / 2, top + (getHeight() - logoHeight) / 2,
                        logoWidth, logoHeight, KOFI_LOGO_WIDTH, KOFI_LOGO_HEIGHT);
            }
        });
        supportButton.setTooltip(Tooltip.create(label));
    }

    private void openSupportPage() {
        minecraft.setScreen(new ConfirmLinkScreen(confirmed -> {
            if (confirmed) {
                Util.getPlatform().openUri(KOFI_PAGE);
            }
            minecraft.setScreen(this);
        }, KOFI_PAGE.toString(), false));
    }

    private void selectSection(Section target) {
        if (editingMaterials) {
            editMaterials(false);
        }
        if (section == target) {
            if (target == Section.SERVER && showPackImport) {
                closePackImport();
            }
            return;
        }
        section = target;
        showPackImport = false;
        if (target != Section.SERVER) {
            personalSection = target;
        }
        rebuildPending = true;
    }

    private void openPackImport() {
        packImport.open(minecraft.getConnection());
        showPackImport = true;
        rebuildPending = true;
    }

    private void closePackImport() {
        showPackImport = false;
        rebuildPending = true;
    }

    @Override
    public void onClose() {
        if (editingMaterials) {
            editMaterials(false);
        } else if (section == Section.SERVER && showPackImport) {
            closePackImport();
        } else {
            super.onClose();
        }
    }

    private void editMaterials(boolean editing) {
        editingMaterials = editing;
        rebuildPending = true;
    }

    private void addMaterial(RoadSurfaceRole role) {
        UiRectangle bounds = row("material." + role.serializedName());
        List<ResourceLocation> blocks = defaultRoadMaterials.blockSetFor(role);
        int step = bounds.height() + 2;
        RoadPresetBlockField field = addRenderableWidget(new RoadPresetBlockField(
                new UiRectangle(bounds.x(), bounds.y(), Math.max(1, bounds.width() - 2 * step), bounds.height()),
                this, blocks.get(0), blocks.size(), block -> {
                    List<ResourceLocation> changed = new ArrayList<>(blocks);
                    changed.set(0, block);
                    updateMaterial(role, changed);
                }));
        field.setTooltip(Tooltip.create(Component.literal(String.join("\n",
                blocks.stream().map(ResourceLocation::toString).toList()))));
        RoadTextButton remove = addButton(new UiRectangle(bounds.right() - 2 * step + 2, bounds.y(),
                        bounds.height(), bounds.height()), Component.literal("−"), RoadTextButton.Style.NORMAL,
                () -> updateMaterial(role, blocks.subList(0, blocks.size() - 1)));
        remove.active = blocks.size() > 1;
        if (remove.active) {
            remove.setTooltip(Tooltip.create(text("remove_variation", blocks.get(blocks.size() - 1).toString())));
        }
        RoadTextButton add = addButton(new UiRectangle(bounds.right() - step + 2, bounds.y(),
                        bounds.height(), bounds.height()), Component.literal("+"), RoadTextButton.Style.NORMAL,
                () -> RoadPresetBlockSelectorScreen.open(this, blocks.get(0), block -> {
                    List<ResourceLocation> changed = new ArrayList<>(blocks);
                    changed.add(block);
                    updateMaterial(role, changed);
                }));
        add.active = blocks.size() < RoadMaterialPalette.MAX_BLOCKS;
        add.setTooltip(Tooltip.create(text("add_variation")));
    }

    private void updateMaterial(RoadSurfaceRole role, List<ResourceLocation> blocks) {
        defaultRoadMaterials = defaultRoadMaterials.withBlockSet(role, blocks);
        draftChanged();
        rebuildPending = true;
    }

    private UiRectangle row(String key) {
        int rowCount = switch (section) {
            case CAMERA -> 3;
            case CONSTRUCTION -> editingMaterials ? 1 + RoadSurfaceRole.values().length : 5;
            case SNAPPING -> 7;
            case SERVER -> 1;
        };
        int rowPadding = editingMaterials ? GAP : PADDING;
        int rowStep = Math.min(32, Math.max(1, (body.height() - rowPadding) / rowCount));
        int rowHeight = Math.max(1, Math.min(20, rowStep - 2));
        int rowY = body.y() + (body.height() - rowCount * rowStep) / 2
                + rows.size() * rowStep + (rowStep - rowHeight) / 2;
        int right = body.right() - PADDING;
        int controlWidth = editingMaterials && !rows.isEmpty() ? Math.max(1, (body.width() - PADDING * 2) * 3 / 5)
                : Math.max(1, Math.min(146, (body.width() - PADDING * 2) * 2 / 5));
        UiRectangle control = new UiRectangle(right - controlWidth, rowY, controlWidth, rowHeight);
        int labelWidth = Math.max(1, control.x() - body.x() - PADDING - GAP);
        var label = font.split(text(key), labelWidth);
        int lineCount = Math.min(label.size(), Math.max(1, rowHeight / font.lineHeight));
        rows.add(new Row(label.subList(0, lineCount), control));
        return control;
    }

    private RoadTextButton addToggle(String key, BooleanSupplier enabled, Consumer<Boolean> update) {
        RoadTextButton toggle = addRenderableWidget(new RoadTextButton(
                row(key), toggleLabel(enabled.getAsBoolean()), RoadTextButton.Style.NORMAL, button -> {
                    boolean next = !enabled.getAsBoolean();
                    update.accept(next);
                    button.setMessage(toggleLabel(next));
                    draftChanged();
                }));
        toggle.setTooltip(Tooltip.create(text(key)));
        return toggle;
    }

    private static Component toggleLabel(boolean enabled) {
        return enabled ? CommonComponents.OPTION_ON : CommonComponents.OPTION_OFF;
    }

    private void addDistance(Distance distance) {
        UiRectangle bounds = row(distance.key);
        EditBox box = new EditBox(font, bounds.x(), bounds.y(), bounds.width(), bounds.height(),
                text(distance.key));
        box.setMaxLength(32);
        box.setValue(distances.get(distance));
        box.setTextColor(TEXT_PRIMARY);
        box.setTooltip(Tooltip.create(text(distance.wholeBlocks ? "whole_distance_hint" : "distance_hint",
                formatDistance(distance.minimum), formatDistance(distance.maximum))));
        box.setResponder(value -> {
            distances.put(distance, value);
            draftChanged();
        });
        distanceBoxes.put(distance, addRenderableWidget(box));
    }

    private RoadTextButton addButton(UiRectangle bounds, Component label,
                                     RoadTextButton.Style style, Runnable action) {
        return addRenderableWidget(new RoadTextButton(bounds, label, style, action));
    }

    private void cyclePriority(RoadTextButton button) {
        RoadSnapPriority[] values = RoadSnapPriority.values();
        priority = values[(priority.ordinal() + 1) % values.length];
        button.setMessage(priorityLabel());
        draftChanged();
    }

    private Component priorityLabel() {
        return text("priority." + priority.name().toLowerCase(Locale.ROOT));
    }

    private void populateDraft(RoadBuilderClientPreferences preferences) {
        invertMovement = preferences.invertHorizontalMovement();
        invertHorizontalDrag = preferences.invertHorizontalMouseDrag();
        invertVerticalDrag = preferences.invertVerticalMouseDrag();
        gridEnabled = preferences.snapGridEnabled();
        tangentEnabled = preferences.snapTangentEnabled();
        streetLamps = preferences.streetLamps();
        defaultRoadMaterials = preferences.defaultRoadMaterials();
        forceDefaultMaterials = preferences.forceDefaultMaterials();
        priority = preferences.snapPriority();
        distances.put(Distance.SNAP_RANGE, formatDistance(preferences.snapRange()));
        distances.put(Distance.LANE_PORT_SNAP_RANGE, formatDistance(preferences.lanePortSnapRange()));
        distances.put(Distance.GRID_SPACING, formatDistance(preferences.snapGridSpacing()));
        distances.put(Distance.GUIDELINE_RANGE, formatDistance(preferences.guidelineRange()));
        distances.put(Distance.LAMP_SPACING, Integer.toString(preferences.decorationSpacing().lamps()));
        distances.put(Distance.TREE_SPACING, Integer.toString(preferences.decorationSpacing().trees()));
    }

    private static String formatDistance(double value) {
        return BigDecimal.valueOf(value).stripTrailingZeros().toPlainString();
    }

    private double readDistance(Distance distance) {
        try {
            String input = distances.get(distance).strip();
            double value = distance.wholeBlocks ? Integer.parseInt(input) : Double.parseDouble(input.replace(',', '.'));
            if (value >= distance.minimum && value <= distance.maximum) {
                return value;
            }
        } catch (NumberFormatException ignored) {
            // Incomplete input stays in the draft while the user edits it.
        }
        return Double.NaN;
    }

    private RoadBuilderClientPreferences draftPreferences() {
        double snapRange = readDistance(Distance.SNAP_RANGE);
        double lanePortSnapRange = readDistance(Distance.LANE_PORT_SNAP_RANGE);
        double gridSpacing = readDistance(Distance.GRID_SPACING);
        double guidelineRange = readDistance(Distance.GUIDELINE_RANGE);
        double lampSpacing = readDistance(Distance.LAMP_SPACING);
        double treeSpacing = readDistance(Distance.TREE_SPACING);
        if (Double.isNaN(snapRange) || Double.isNaN(lanePortSnapRange)
                || Double.isNaN(gridSpacing) || Double.isNaN(guidelineRange)
                || Double.isNaN(lampSpacing) || Double.isNaN(treeSpacing)) {
            return null;
        }
        return new RoadBuilderClientPreferences(
                RoadBuilderClientPreferences.CURRENT_SCHEMA_VERSION,
                invertMovement, invertHorizontalDrag, invertVerticalDrag,
                snapRange, gridSpacing, priority, gridEnabled, tangentEnabled, guidelineRange, streetLamps,
                new RoadDecorationSpacing((int) lampSpacing, (int) treeSpacing), lanePortSnapRange,
                defaultRoadMaterials, forceDefaultMaterials);
    }

    private void draftChanged() {
        saveFailed = false;
        refreshButtons();
    }

    private void refreshButtons() {
        RoadBuilderClientPreferences draft = draftPreferences();
        invalidDraft = draft == null;
        saveButton.active = draft != null && !initial.equals(draft);
        defaultsButton.active = !RoadBuilderClientPreferences.DEFAULTS.equals(draft);
    }

    private void restoreDefaults() {
        populateDraft(RoadBuilderClientPreferences.DEFAULTS);
        saveFailed = false;
        rebuildPending = true;
    }

    private void save() {
        RoadBuilderClientPreferences draft = draftPreferences();
        if (draft == null || initial.equals(draft)) {
            return;
        }
        try {
            RoadBuilderClientPreferencesLoader.save(draft);
        } catch (IOException exception) {
            RoadBuilder.LOGGER.warn("Could not save Road Builder client preferences", exception);
            saveFailed = true;
            return;
        }
        applyPreferences.accept(draft);
        super.onClose();
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    @Override
    public void tick() {
        var connection = minecraft.getConnection();
        serverPolicy.tick(connection);
        packImport.tick(connection);
        boolean policyChanged = section == Section.SERVER && !showPackImport && serverPolicy.needsRebuild();
        if (rebuildPending || policyChanged) {
            rebuildControls();
            setFocused(policyChanged ? serverPolicy.selectedTab() : sectionButton);
        }
        distanceBoxes.values().forEach(RoadBuilderSettingsScreen::tickEditBox);
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        renderRoadBackground(graphics);
        graphics.fill(panel.x(), panel.y(), panel.right(), panel.bottom(), BACKGROUND_FRAME);
        graphics.renderOutline(panel.x(), panel.y(), panel.width(), panel.height(), BORDER_FRAME);
        RoadGuiDrawing.icon(graphics, RoadBuilderToolbarRenderer.SETTINGS_ICON,
                panel.x() + PADDING, panel.y() + 6, 18, 32, TEXT_PRIMARY);
        int titleX = panel.x() + PADDING + 24;
        String headerTitle = font.plainSubstrByWidth(title.getString(),
                Math.max(0, supportButton.getX() - titleX - GAP));
        graphics.drawString(font, headerTitle, titleX, panel.y() + 11, TEXT_PRIMARY, false);
        graphics.fill(body.x(), body.y(), body.right(), body.bottom(), BACKGROUND_PANEL);
        graphics.renderOutline(body.x(), body.y(), body.width(), body.height(), BORDER_PANEL);
        if (section == Section.SERVER) {
            if (!rebuildPending) {
                int statusY = panel.bottom() - 45;
                if (showPackImport) {
                    packImport.render(graphics, font);
                    packImport.renderStatus(graphics, font, statusY, 2);
                } else {
                    serverPolicy.render(graphics, body, statusY);
                }
            }
            super.render(graphics, mouseX, mouseY, partialTick);
            if (!rebuildPending && !showPackImport) {
                serverPolicy.renderFieldOutlines(graphics);
            }
            return;
        }
        int labelX = body.x() + PADDING;
        for (Row row : rows) {
            UiRectangle control = row.control();
            int labelY = control.y() + (control.height() - row.label().size() * font.lineHeight) / 2;
            for (FormattedCharSequence line : row.label()) {
                graphics.drawString(font, line, labelX, labelY, TEXT_PRIMARY, false);
                labelY += font.lineHeight;
            }
        }
        Component error = saveFailed ? text("save_failed")
                : invalidDraft ? text("invalid_distances") : Component.empty();
        if (!error.getString().isEmpty()) {
            graphics.drawString(font, font.plainSubstrByWidth(error.getString(), body.width()),
                    body.x(), panel.bottom() - 37, TEXT_ERROR, false);
        }
        super.render(graphics, mouseX, mouseY, partialTick);
        distanceBoxes.forEach((distance, box) -> {
            if (Double.isNaN(readDistance(distance))) {
                graphics.renderOutline(box.getX(), box.getY(), box.getWidth(), box.getHeight(), TEXT_ERROR);
            }
        });
    }

    private static Component text(String suffix, Object... arguments) {
        return Component.translatable(KEY + suffix, arguments);
    }

    private enum Section {
        CAMERA,
        SNAPPING,
        CONSTRUCTION,
        SERVER
    }

    private enum Distance {
        SNAP_RANGE("snap_range", RoadSnapSettings.MIN_RANGE, RoadSnapSettings.MAX_RANGE),
        LANE_PORT_SNAP_RANGE("lane_port_snap_range", RoadSnapSettings.MIN_RANGE, RoadSnapSettings.MAX_RANGE),
        GRID_SPACING("grid_spacing", RoadSnapSettings.MIN_GRID_SPACING, RoadSnapSettings.MAX_GRID_SPACING),
        GUIDELINE_RANGE("guideline_range", RoadSnapSettings.MIN_GUIDELINE_RANGE, RoadSnapSettings.MAX_GUIDELINE_RANGE),
        LAMP_SPACING("lamp_spacing", RoadDecorationSpacing.MIN_LAMPS, RoadDecorationSpacing.MAX_SPACING, true),
        TREE_SPACING("tree_spacing", RoadDecorationSpacing.MIN_TREES, RoadDecorationSpacing.MAX_SPACING, true);

        private final String key;
        private final double minimum;
        private final double maximum;
        private final boolean wholeBlocks;

        Distance(String key, double minimum, double maximum) {
            this(key, minimum, maximum, false);
        }

        Distance(String key, double minimum, double maximum, boolean wholeBlocks) {
            this.key = key;
            this.minimum = minimum;
            this.maximum = maximum;
            this.wholeBlocks = wholeBlocks;
        }
    }

    private record Row(List<FormattedCharSequence> label, UiRectangle control) {
    }
}
