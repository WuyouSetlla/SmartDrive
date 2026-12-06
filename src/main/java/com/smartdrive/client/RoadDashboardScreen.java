package com.smartdrive.client;

import com.smartdrive.net.Networking;
import com.smartdrive.net.RoadDashboardActionPacket;
import com.smartdrive.net.RoadDashboardDataPacket;
import com.smartdrive.road.RoadLanePreview;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * 路网仪表盘：白色导航风格地图。
 *
 * Phase 1/2：
 * - 拖拽框选矩形道路
 * - 道路名称/颜色/单双向/车道宽度
 * - 自动交叉口和车道中心线预览
 * - 旧车辆管理入口
 *
 * 车道图术语：
 * - 车道：同一条道路、同一 laneIndex 的正反向车道组；
 * - 导向车道：车道上一个具体行驶方向；
 * - 转向：直行 / 左转 / 右转 / 掉头。
 * 点击车道线查看整条车道，点击方向符号编辑单条导向车道。
 */
public class RoadDashboardScreen extends Screen {

    private static final int MAP_LEFT = 0;
    private static final int MAP_TOP = 0;
    private static final int MAP_RIGHT_MARGIN = 0;
    private static final int MAP_BOTTOM_MARGIN = 0;
    private static final int SHEET_HEIGHT = 46;
    private static final int SHEET_MARGIN = 6;

    private static final int CURB = 0xFF8B4A3A;
    private static final int CURB_LIGHT = 0xFFAF6751;
    private static final int CURB_DARK = 0xFF66362A;
    private static final int SIDEWALK = 0xFFC7D1DB;
    private static final int ASPHALT = 0xFF3C4552;
    private static final int ASPHALT_LIGHT = 0xFF4C5765;
    private static final int LINE_WHITE = 0xE8F7FAFC;
    private static final int LINE_YELLOW = 0xE8F4B84A;
    private static final int CROSSWALK = 0xDDF8FAFC;

    private final List<RoadDashboardDataPacket.RoadInfo> roads = new ArrayList<>();
    private final List<RoadDashboardDataPacket.LaneInfo> lanes = new ArrayList<>();
    private final List<RoadDashboardDataPacket.IntersectionInfo> intersections = new ArrayList<>();
    private final List<RoadDashboardDataPacket.PlaceInfo> places = new ArrayList<>();
    private final List<RoadDashboardDataPacket.RouteInfo> plannedRoutes = new ArrayList<>();
    private final List<Networking.VehicleEntry> nearbyVehicles = new ArrayList<>();
    private final RoadTerrainMap terrainMap = new RoadTerrainMap();

    private UUID selectedRoadId;
    private UUID startPlaceId;
    private UUID endPlaceId;
    private String selectedPlanName;
    private String message;
    private boolean drawMode = false;
    private boolean placeMode = false;
    private boolean laneDiagramMode = true;
    private UUID editedLaneRoadId;
    private UUID overviewLaneRoadId;
    private int overviewLaneIndex;
    private int editedLaneSide;
    private int editedLaneIndex;
    private int laneOverviewX;
    private int laneOverviewY;
    private int laneOverviewW;
    private int laneOverviewH;
    private final List<int[]> laneOverviewRects = new ArrayList<>();
    private final List<Integer> laneOverviewSides = new ArrayList<>();
    private int laneOverviewCloseX;
    private int laneEditorX;
    private int laneEditorY;
    private int laneEditorW;
    private int laneEditorH;
    private int laneDirectionButtonX;
    private int laneAutoButtonX;
    private int laneCloseButtonX;
    private int laneToggleButtonX;
    private int laneToggleButtonY;
    private int laneEditorButtonY;
    private final List<int[]> laneChipRects = new ArrayList<>();
    private final List<Integer> laneChipMasks = new ArrayList<>();

    private int routePanelX;
    private int routePanelY;
    private int routePanelW;
    private int routePanelH;
    private final List<int[]> routeRowRects = new ArrayList<>();
    private final List<String> routeRowNames = new ArrayList<>();
    private int bindButtonX;
    private int bindButtonY;
    private int bindButtonW;
    private int randomButtonX;
    private int clearButtonX;
    private int panelButtonY;
    private int panelButtonH;
    private int vehiclePanelX;
    private int vehiclePanelY;
    private int vehiclePanelW;
    private int vehiclePanelH;
    private int vehicleScroll;
    private int vehicleVisibleRows;
    private int dataRefreshTicks;
    private UUID selectedVehicleId;
    private final List<int[]> vehicleRowRects = new ArrayList<>();
    private final List<UUID> vehicleRowIds = new ArrayList<>();
    private int vehicleBindX;
    private int vehicleStartX;
    private int vehicleContinueX;
    private int vehicleButtonY;
    private int vehicleButtonW = 52;
    private boolean oneWay = false;
    private int selectedColor = 0x3B82F6;
    private double cameraX;
    private double cameraZ;
    private double scale = 3.0;
    private boolean cameraInitialized = false;

    private boolean dragging;
    private double dragStartX;
    private double dragStartZ;
    private double dragEndX;
    private double dragEndZ;
    private boolean panning;
    private double lastPanX;
    private double lastPanY;

    private EditBox nameBox;
    private EditBox colorBox;
    private EditBox laneWidthBox;
    private EditBox medianBox;
    private GlassButton modeButton;
    private GlassButton placeButton;
    private GlassButton deletePlaceButton;
    private GlassButton routeButton;
    private GlassButton laneDiagramButton;
    private GlassButton oneWayButton;
    private GlassButton saveButton;
    private GlassButton deleteButton;
    private GlassButton vehicleButton;
    private GlassButton refreshButton;

    public RoadDashboardScreen(RoadDashboardDataPacket packet) {
        super(Component.literal("路线仪表盘"));
        updateData(packet);
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.player != null) {
            cameraX = minecraft.player.getX();
            cameraZ = minecraft.player.getZ();
            scale = 3.0;
        } else if (!roads.isEmpty()) {
            cameraX = roads.get(0).centerX();
            cameraZ = roads.get(0).centerZ();
            scale = 2.0;
        }
        cameraInitialized = true;
    }

    public void updateData(RoadDashboardDataPacket packet) {
        roads.clear();
        roads.addAll(packet.roads);
        lanes.clear();
        lanes.addAll(packet.lanes);
        intersections.clear();
        intersections.addAll(packet.intersections);
        places.clear();
        places.addAll(packet.places);
        plannedRoutes.clear();
        plannedRoutes.addAll(packet.plannedRoutes);
        nearbyVehicles.clear();
        nearbyVehicles.addAll(packet.vehicles);
        if (selectedVehicleId == null
                || nearbyVehicles.stream().noneMatch(entry -> selectedVehicleId.equals(entry.vehicleId))) {
            selectedVehicleId = nearbyVehicles.isEmpty() ? null : nearbyVehicles.get(0).vehicleId;
        }
        if (editedLaneRoadId != null && findLane(editedLaneRoadId,
                editedLaneSide, editedLaneIndex) == null) {
            closeLaneEditor();
        }
        if (overviewLaneRoadId != null && laneGroup(overviewLaneRoadId,
                overviewLaneIndex).isEmpty()) {
            closeLaneEditor();
        }
        int maxVehicleScroll = Math.max(0, nearbyVehicles.size() - vehicleVisibleRows);
        vehicleScroll = Math.max(0, Math.min(vehicleScroll, maxVehicleScroll));
        message = packet.message;

        if (packet.startPlaceId != null || packet.endPlaceId != null) {
            startPlaceId = packet.startPlaceId;
            endPlaceId = packet.endPlaceId;
        } else if (findPlace(startPlaceId) == null) {
            startPlaceId = null;
        } else if (findPlace(endPlaceId) == null) {
            endPlaceId = null;
        }
        if (selectedPlanName == null || findPlan(selectedPlanName) == null) {
            selectedPlanName = plannedRoutes.isEmpty() ? null : plannedRoutes.get(0).name;
        }

        if (packet.selectedRoadId != null && findRoad(packet.selectedRoadId) != null) {
            selectedRoadId = packet.selectedRoadId;
        } else if (selectedRoadId != null && findRoad(selectedRoadId) == null) {
            selectedRoadId = null;
        }
        if (!cameraInitialized && !roads.isEmpty()) {
            cameraX = roads.get(0).centerX();
            cameraZ = roads.get(0).centerZ();
            cameraInitialized = true;
        }
        applySelectedToFields();
    }

    private RoadDashboardDataPacket.RoadInfo findRoad(UUID id) {
        if (id == null) return null;
        for (RoadDashboardDataPacket.RoadInfo road : roads) {
            if (id.equals(road.id)) return road;
        }
        return null;
    }

    private RoadDashboardDataPacket.RoadInfo selectedRoad() {
        return findRoad(selectedRoadId);
    }

    private RoadDashboardDataPacket.PlaceInfo findPlace(UUID id) {
        if (id == null) return null;
        for (RoadDashboardDataPacket.PlaceInfo place : places) {
            if (id.equals(place.id)) return place;
        }
        return null;
    }

    private RoadDashboardDataPacket.RouteInfo findPlan(String name) {
        if (name == null) return null;
        for (RoadDashboardDataPacket.RouteInfo route : plannedRoutes) {
            if (name.equals(route.name)) return route;
        }
        return null;
    }

    private void applySelectedToFields() {
        RoadDashboardDataPacket.RoadInfo road = selectedRoad();
        if (road == null) {
            if (nameBox != null) nameBox.setValue("");
            if (colorBox != null) colorBox.setValue("");
            if (laneWidthBox != null) laneWidthBox.setValue("");
            if (medianBox != null) medianBox.setValue("");
            oneWay = false;
            return;
        }
        if (nameBox != null) nameBox.setValue(road.name);
        if (colorBox != null) colorBox.setValue(hexColor(road.color));
        if (laneWidthBox != null) laneWidthBox.setValue(String.format("%.1f", road.laneWidth));
        if (medianBox != null) medianBox.setValue(String.format("%.1f", road.medianWidth));
        oneWay = road.oneWay;
        selectedColor = road.color;
    }

    @Override
    protected void init() {
        int topY = 5;
        int buttonHeight = 16;
        int gap = 3;
        int buttonWidth = 40;
        int right = width - 8;
        int x = right - buttonWidth;
        refreshButton = addGlassButton("刷新", x, topY, buttonWidth, buttonHeight,
                button -> {
                    terrainMap.clearCache();
                    Networking.sendToServer(RoadDashboardActionPacket.request());
                });
        x -= buttonWidth + gap;
        addGlassButton("定位", x, topY, buttonWidth, buttonHeight,
                button -> centerOnPlayer());
        x -= buttonWidth + gap;
        vehicleButton = addGlassButton("车辆", x, topY, buttonWidth, buttonHeight,
                button -> Networking.sendToServer(RoadDashboardActionPacket.openVehicleManager()));
        x -= buttonWidth + gap;
        routeButton = addGlassButton("清路线", x, topY, buttonWidth, buttonHeight,
                button -> clearPlanLocally());
        x -= buttonWidth + gap;
        placeButton = addGlassButton("地点", x, topY, buttonWidth, buttonHeight,
                button -> {
                    placeMode = !placeMode;
                    if (placeMode) {
                        drawMode = false;
                        dragging = false;
                    }
                });
        x -= buttonWidth + gap;
        deletePlaceButton = addGlassButton("删点", x, topY, buttonWidth, buttonHeight,
                button -> deleteSelectedPlace());
        x -= buttonWidth + gap;
        modeButton = addGlassButton("画路", x, topY, buttonWidth, buttonHeight,
                button -> {
                    drawMode = !drawMode;
                    if (drawMode) placeMode = false;
                    dragging = false;
                });
        x -= buttonWidth + gap;
        laneDiagramButton = addGlassButton("车道图", x, topY, buttonWidth, buttonHeight,
                button -> {
                    laneDiagramMode = !laneDiagramMode;
                    if (!laneDiagramMode) closeLaneEditor();
                    dragging = false;
                });

        int fieldY = height - 39;
        x = 12;

        nameBox = new EditBox(font, x, fieldY, 96, 16, Component.literal("道路名"));
        nameBox.setMaxLength(32);
        nameBox.setHint(Component.literal("道路名"));
        styleEditBox(nameBox);
        addRenderableWidget(nameBox);
        x += 100;

        colorBox = new EditBox(font, x, fieldY, 58, 16, Component.literal("#RRGGBB"));
        colorBox.setMaxLength(7);
        colorBox.setHint(Component.literal("#RRGGBB"));
        styleEditBox(colorBox);
        addRenderableWidget(colorBox);
        x += 62;

        laneWidthBox = new EditBox(font, x, fieldY, 38, 16, Component.literal("车道"));
        laneWidthBox.setMaxLength(5);
        laneWidthBox.setHint(Component.literal("车道宽"));
        styleEditBox(laneWidthBox);
        addRenderableWidget(laneWidthBox);
        x += 42;

        medianBox = new EditBox(font, x, fieldY, 38, 16, Component.literal("隔离"));
        medianBox.setMaxLength(5);
        medianBox.setHint(Component.literal("隔离"));
        styleEditBox(medianBox);
        addRenderableWidget(medianBox);
        x += 42;

        oneWayButton = addGlassButton("双向", x, fieldY, 50, 18,
                button -> oneWay = !oneWay);
        x += 54;

        saveButton = addGlassButton("保存", x, fieldY, 48, 18,
                button -> saveSelectedRoad());
        x += 52;

        deleteButton = addGlassButton("删除", x, fieldY, 52, 18,
                button -> deleteSelectedRoad());

        applySelectedToFields();
    }

    private GlassButton addGlassButton(String text, int x, int y, int w, int h,
                                       Button.OnPress press) {
        GlassButton button = new GlassButton(x, y, w, h, Component.literal(text), press);
        addRenderableWidget(button);
        return button;
    }
    @Override
    public void renderBackground(GuiGraphics graphics) {
        // 地图在 render 中显式绘制，保证它位于所有按钮下方。
    }

    private void drawOverlayCards(GuiGraphics graphics) {
        int cardX = SHEET_MARGIN;
        int cardY = height - SHEET_HEIGHT;
        int cardW = width - SHEET_MARGIN * 2;
        drawGlassPanel(graphics, cardX, cardY, cardW, SHEET_HEIGHT - 2,
                0xB8FFFFFF, 0x660F172A);
        int fieldY = height - 39;
        drawFieldBackground(graphics, 12, fieldY, 96, 16);
        drawFieldBackground(graphics, 112, fieldY, 58, 16);
        drawFieldBackground(graphics, 174, fieldY, 38, 16);
        drawFieldBackground(graphics, 216, fieldY, 38, 16);
        drawGlassPanel(graphics, 8, 4, 106, 19, 0x99FFFFFF, 0x440F172A);
        // 顶部/底部压一层很淡的阴影，让浮层文字在地图上更清楚。
        graphics.fill(0, 0, width, 2, 0x33000000);
        graphics.fill(0, height - 2, width, height, 0x33000000);
    }

    private static void drawGlassPanel(GuiGraphics graphics, int x, int y, int w, int h,
                                       int fill, int border) {
        graphics.fill(x + 2, y, x + w - 2, y + h, fill);
        graphics.fill(x, y + 2, x + 2, y + h - 2, fill);
        graphics.fill(x + w - 2, y + 2, x + w, y + h - 2, fill);
        graphics.fill(x + 2, y, x + w - 2, y + 1, border);
        graphics.fill(x + 2, y + h - 1, x + w - 2, y + h, border);
        graphics.fill(x, y + 2, x + 1, y + h - 2, border);
        graphics.fill(x + w - 1, y + 2, x + w, y + h - 2, border);
    }

    private static void drawFieldBackground(GuiGraphics graphics, int x, int y, int w, int h) {
        graphics.fill(x - 1, y - 1, x + w + 1, y + h + 1, 0x99FFFFFF);
        graphics.fill(x - 1, y - 1, x + w + 1, y, 0x550F172A);
        graphics.fill(x - 1, y + h, x + w + 1, y + h + 1, 0x550F172A);
        graphics.fill(x - 1, y, x, y + h, 0x550F172A);
        graphics.fill(x + w, y, x + w + 1, y + h, 0x550F172A);
    }

    private static void styleEditBox(EditBox box) {
        box.setBordered(false);
        box.setTextColor(0xFF0F172A);
        box.setTextColorUneditable(0xFF64748B);
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        drawMap(graphics);
        drawOverlayCards(graphics);
        super.render(graphics, mouseX, mouseY, partialTick);
        drawChrome(graphics);
        drawRoutePanel(graphics);
        drawVehiclePanel(graphics);
        drawLaneOverview(graphics);
        drawLaneEditor(graphics);
    }


    private void drawMap(GuiGraphics graphics) {
        graphics.enableScissor(0, 0, width, height);
        terrainMap.update(Minecraft.getInstance(), cameraX, cameraZ, scale, width, height);
        graphics.blit(terrainMap.textureId(), 0, 0, width, height,
                0, 0, terrainMap.width(), terrainMap.height(),
                terrainMap.width(), terrainMap.height());

        double minWorldX = screenToWorldX(0);
        double maxWorldX = screenToWorldX(width);
        double minWorldZ = screenToWorldZ(height);
        double maxWorldZ = screenToWorldZ(0);
        int grid = 32;
        int startX = (int) Math.floor(minWorldX / grid) * grid;
        int startZ = (int) Math.floor(minWorldZ / grid) * grid;
        for (int x = startX; x <= maxWorldX; x += grid) {
            int sx = worldToScreenX(x);
            graphics.fill(sx, 0, sx + 1, height, 0x060F172A);
        }
        for (int z = startZ; z <= maxWorldZ; z += grid) {
            int sy = worldToScreenZ(z);
            graphics.fill(0, sy, width, sy + 1, 0x060F172A);
        }

        boolean detailed = scale >= 2.4;
        if (detailed) {
            for (RoadDashboardDataPacket.RoadInfo road : roads) drawRoadShadow(graphics, road);
            for (RoadDashboardDataPacket.IntersectionInfo intersection : intersections) {
                drawIntersectionShadow(graphics, intersection);
            }
            for (RoadDashboardDataPacket.RoadInfo road : roads) drawRoadBase(graphics, road);
            for (RoadDashboardDataPacket.RoadInfo road : roads) drawRoadMarkings(graphics, road);
            for (RoadDashboardDataPacket.LaneInfo lane : lanes) {
                drawLaneSurfaceLine(graphics, lane, laneDiagramMode);
            }
            for (RoadDashboardDataPacket.IntersectionInfo intersection : intersections) {
                drawIntersectionBase(graphics, intersection);
                drawCrosswalks(graphics, intersection);
            }
        } else {
            for (RoadDashboardDataPacket.RoadInfo road : roads) drawSimpleRoad(graphics, road);
            for (RoadDashboardDataPacket.IntersectionInfo intersection : intersections) {
                drawSimpleIntersection(graphics, intersection);
            }
            if (laneDiagramMode) {
                for (RoadDashboardDataPacket.LaneInfo lane : lanes) {
                    drawLaneSurfaceLine(graphics, lane, true);
                }
                drawLaneTurnDiagram(graphics);
            } else {
                drawSimpleDirectionMarks(graphics);
            }
        }

        for (RoadDashboardDataPacket.RoadInfo road : roads) {
            if (road.id.equals(selectedRoadId)) drawRoadSelection(graphics, road);
        }
        if (detailed && laneDiagramMode) drawLaneTurnDiagram(graphics);

        if (editedLaneRoadId == null && overviewLaneRoadId == null) {
            for (RoadDashboardDataPacket.RouteInfo route : plannedRoutes) {
                int color = route.name.equals(selectedPlanName)
                        ? 0xFF000000 | route.color : 0x99000000 | route.color;
                for (int i = 1; i < route.points.size(); i++) {
                    drawRouteLine(graphics, route.points.get(i - 1), route.points.get(i), color);
                }
            }
        }
        for (RoadDashboardDataPacket.PlaceInfo place : places) drawPlaceMarker(graphics, place);
        drawVehicles(graphics);

        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.player != null) {
            drawPlayerMarker(graphics, minecraft.player.getX(), minecraft.player.getZ(),
                    minecraft.player.getYRot());
        }
        if (dragging) {
            int x1 = worldToScreenX(Math.min(dragStartX, dragEndX));
            int x2 = worldToScreenX(Math.max(dragStartX, dragEndX));
            int top = worldToScreenZ(Math.min(dragStartZ, dragEndZ));
            int bottom = worldToScreenZ(Math.max(dragStartZ, dragEndZ));
            graphics.fill(x1, top, x2, bottom, 0x22F97316);
            graphics.fill(x1, top, x2, top + 1, 0xFFF97316);
            graphics.fill(x1, bottom - 1, x2, bottom, 0xFFF97316);
            graphics.fill(x1, top, x1 + 1, bottom, 0xFFF97316);
            graphics.fill(x2 - 1, top, x2, bottom, 0xFFF97316);
        }
        graphics.disableScissor();
    }
    private int[] roadRect(RoadDashboardDataPacket.RoadInfo road) {
        return screenRect(road.minX, road.minZ, road.maxX, road.maxZ);
    }

    private int[] intersectionRect(RoadDashboardDataPacket.IntersectionInfo intersection) {
        return screenRect(intersection.minX, intersection.minZ,
                intersection.maxX, intersection.maxZ);
    }

    private int[] screenRect(double minX, double minZ, double maxX, double maxZ) {
        int x1 = worldToScreenX(minX);
        int x2 = worldToScreenX(maxX);
        int top = worldToScreenZ(minZ);
        int bottom = worldToScreenZ(maxZ);
        if (x2 < x1) {
            int swap = x1;
            x1 = x2;
            x2 = swap;
        }
        if (bottom < top) {
            int swap = top;
            top = bottom;
            bottom = swap;
        }
        return new int[]{x1, top, x2, bottom};
    }

    private static int shortSide(int[] rect) {
        return Math.max(1, Math.min(rect[2] - rect[0], rect[3] - rect[1]));
    }

    private static int borderFor(int[] rect) {
        return (int) clamp(shortSide(rect) / 7.0, 2, 4);
    }

    private static void fillExpanded(GuiGraphics graphics, int[] rect, int expand, int color) {
        graphics.fill(rect[0] - expand, rect[1] - expand,
                rect[2] + expand, rect[3] + expand, color);
    }

    private static void fillInset(GuiGraphics graphics, int[] rect, int inset, int color) {
        int x1 = rect[0] + inset;
        int y1 = rect[1] + inset;
        int x2 = rect[2] - inset;
        int y2 = rect[3] - inset;
        if (x2 <= x1 || y2 <= y1) return;
        graphics.fill(x1, y1, x2, y2, color);
    }

    private void drawSimpleRoad(GuiGraphics graphics, RoadDashboardDataPacket.RoadInfo road) {
        int[] rect = roadRect(road);
        int alpha = scale < 1.2 ? 0x78 : 0x98;
        int fill = withAlpha(blendColor(ASPHALT, road.color, 0.22), alpha);
        fillExpanded(graphics, rect, 1, 0x55FFFFFF);
        graphics.fill(rect[0], rect[1], rect[2], rect[3], fill);
        boolean axisX = road.widthX() >= road.widthZ();
        int centerColor = withAlpha(0xF8FAFC, 0x66);
        if (axisX) {
            drawDashedLine(graphics, rect[0] + 2, (rect[1] + rect[3]) / 2,
                    rect[2] - 2, (rect[1] + rect[3]) / 2, centerColor, 4, 5);
        } else {
            drawDashedLine(graphics, (rect[0] + rect[2]) / 2, rect[1] + 2,
                    (rect[0] + rect[2]) / 2, rect[3] - 2, centerColor, 4, 5);
        }
        if (road.id.equals(selectedRoadId)) {
            drawMapTag(graphics, road.name, (rect[0] + rect[2]) / 2,
                    (rect[1] + rect[3]) / 2 - 4, 0xFF1D4ED8);
        }
    }

    private void drawSimpleIntersection(GuiGraphics graphics,
                                        RoadDashboardDataPacket.IntersectionInfo intersection) {
        int[] rect = intersectionRect(intersection);
        fillExpanded(graphics, rect, 1, 0x55FFFFFF);
        graphics.fill(rect[0], rect[1], rect[2], rect[3],
                withAlpha(ASPHALT, 0x88));
    }

    private void drawSimpleDirectionMarks(GuiGraphics graphics) {
        for (RoadDashboardDataPacket.LaneInfo lane : lanes) {
            int x1 = worldToScreenX(lane.x1);
            int y1 = worldToScreenZ(lane.z1);
            int x2 = worldToScreenX(lane.x2);
            int y2 = worldToScreenZ(lane.z2);
            if (Math.abs(x2 - x1) + Math.abs(y2 - y1) < 14) continue;
            int color = lane.direction > 0 ? 0xFF38BDF8 : 0xFFFBBF24;
            drawLaneChevron(graphics, (x1 + x2) / 2, (y1 + y2) / 2,
                    x2 - x1, y2 - y1, color);
        }
    }

    private static int withAlpha(int color, int alpha) {
        return (alpha & 0xFF) << 24 | (color & 0xFFFFFF);
    }

    private static int blendColor(int a, int b, double amount) {
        double t = clamp(amount, 0.0, 1.0);
        int ar = (a >> 16) & 0xFF;
        int ag = (a >> 8) & 0xFF;
        int ab = a & 0xFF;
        int br = (b >> 16) & 0xFF;
        int bg = (b >> 8) & 0xFF;
        int bb = b & 0xFF;
        int r = (int) Math.round(ar + (br - ar) * t);
        int g = (int) Math.round(ag + (bg - ag) * t);
        int bl = (int) Math.round(ab + (bb - ab) * t);
        return r << 16 | g << 8 | bl;
    }

    private void drawRoadShadow(GuiGraphics graphics, RoadDashboardDataPacket.RoadInfo road) {
        int[] rect = roadRect(road);
        int border = borderFor(rect);
        int offset = Math.max(2, border);
        graphics.fill(rect[0] - border + offset, rect[1] - border + offset,
                rect[2] + border + offset, rect[3] + border + offset, 0x42000000);
    }

    private void drawIntersectionShadow(GuiGraphics graphics,
                                        RoadDashboardDataPacket.IntersectionInfo intersection) {
        int[] rect = intersectionRect(intersection);
        int border = borderFor(rect);
        graphics.fill(rect[0] - border + 3, rect[1] - border + 3,
                rect[2] + border + 3, rect[3] + border + 3, 0x42000000);
    }

    private void drawRoadBase(GuiGraphics graphics, RoadDashboardDataPacket.RoadInfo road) {
        int[] rect = roadRect(road);
        int border = borderFor(rect);
        fillExpanded(graphics, rect, border, CURB);
        fillExpanded(graphics, rect, Math.max(1, border - 1), CURB_LIGHT);
        fillExpanded(graphics, rect, 1, SIDEWALK);
        fillInset(graphics, rect, Math.max(2, border), ASPHALT);

        graphics.fill(rect[0] - border, rect[1] - border,
                rect[2] + border, rect[1] - border + 1, 0xAAFFFFFF);
        graphics.fill(rect[0] - border, rect[3] + border - 1,
                rect[2] + border, rect[3] + border, CURB_DARK);

        int inset = Math.max(2, border);
        int top = rect[1] + inset;
        int left = rect[0] + inset;
        graphics.fill(left, top, rect[2] - inset, top + 1, ASPHALT_LIGHT);
        graphics.fill(left, top, left + 1, rect[3] - inset, 0x44000000);
    }

    private void drawIntersectionBase(GuiGraphics graphics,
                                      RoadDashboardDataPacket.IntersectionInfo intersection) {
        int[] rect = intersectionRect(intersection);
        int border = borderFor(rect);
        fillExpanded(graphics, rect, border, CURB);
        fillExpanded(graphics, rect, Math.max(1, border - 1), CURB_LIGHT);
        fillExpanded(graphics, rect, 1, SIDEWALK);
        fillInset(graphics, rect, Math.max(2, border), ASPHALT);
        graphics.fill(rect[0] - border, rect[1] - border,
                rect[2] + border, rect[1] - border + 1, 0xAAFFFFFF);
        int inset = Math.max(2, border);
        graphics.fill(rect[0] + inset, rect[1] + inset,
                rect[2] - inset, rect[1] + inset + 1, ASPHALT_LIGHT);
    }

    private void drawRoadMarkings(GuiGraphics graphics, RoadDashboardDataPacket.RoadInfo road) {
        int[] rect = roadRect(road);
        int border = borderFor(rect);
        int inset = Math.max(2, border);
        int x1 = rect[0] + inset;
        int x2 = rect[2] - inset;
        int top = rect[1] + inset;
        int bottom = rect[3] - inset;
        if (x2 <= x1 + 2 || bottom <= top + 2) return;
        boolean axisX = road.widthX() >= road.widthZ();

        if (axisX) {
            graphics.fill(x1, top + 1, x2, top + 2, LINE_WHITE);
            graphics.fill(x1, bottom - 2, x2, bottom - 1, LINE_WHITE);
            if (!road.oneWay) {
                int center = (top + bottom) / 2;
                graphics.fill(x1, center - 2, x2, center + 2, 0xCCD5DDE8);
                graphics.fill(x1, center - 3, x2, center - 2, LINE_YELLOW);
                graphics.fill(x1, center + 2, x2, center + 3, LINE_YELLOW);
            }
        } else {
            graphics.fill(x1 + 1, top, x1 + 2, bottom, LINE_WHITE);
            graphics.fill(x2 - 2, top, x2 - 1, bottom, LINE_WHITE);
            if (!road.oneWay) {
                int center = (x1 + x2) / 2;
                graphics.fill(center - 2, top, center + 2, bottom, 0xCCD5DDE8);
                graphics.fill(center - 3, top, center - 2, bottom, LINE_YELLOW);
                graphics.fill(center + 2, top, center + 3, bottom, LINE_YELLOW);
            }
        }
        if (rect[2] - rect[0] > 68 && rect[3] - rect[1] > 12
                && (road.id.equals(selectedRoadId) || scale >= 4.5)) {
            drawMapTag(graphics, road.name, (rect[0] + rect[2]) / 2,
                    (rect[1] + rect[3]) / 2 - 4,
                    road.id.equals(selectedRoadId) ? 0xFF1D4ED8 : 0xFF334155);
        }
    }

    private void drawRoadSelection(GuiGraphics graphics, RoadDashboardDataPacket.RoadInfo road) {
        int[] rect = roadRect(road);
        int border = borderFor(rect) + 2;
        fillExpanded(graphics, rect, border, 0x442563EB);
        graphics.fill(rect[0] - border, rect[1] - border,
                rect[2] + border, rect[1] - border + 1, 0xFF60A5FA);
        graphics.fill(rect[0] - border, rect[3] + border - 1,
                rect[2] + border, rect[3] + border, 0xFF60A5FA);
        graphics.fill(rect[0] - border, rect[1] - border,
                rect[0] - border + 1, rect[3] + border, 0xFF60A5FA);
        graphics.fill(rect[2] + border - 1, rect[1] - border,
                rect[2] + border, rect[3] + border, 0xFF60A5FA);
    }

    private void drawCrosswalks(GuiGraphics graphics,
                                RoadDashboardDataPacket.IntersectionInfo intersection) {
        int[] rect = intersectionRect(intersection);
        int inset = borderFor(rect) + 1;
        int left = rect[0] + inset;
        int right = rect[2] - inset;
        int top = rect[1] + inset;
        int bottom = rect[3] - inset;
        int w = right - left;
        int h = bottom - top;
        if (w < 18 || h < 18) return;
        int band = Math.min(4, Math.max(2, Math.min(w, h) / 10));
        int bar = 2;
        int gap = 3;
        for (int x = left + 3; x < right - 4; x += bar + gap) {
            graphics.fill(x, top, Math.min(x + bar, right - 4), top + band, CROSSWALK);
            graphics.fill(x, bottom - band, Math.min(x + bar, right - 4), bottom, CROSSWALK);
        }
        for (int y = top + 3; y < bottom - 4; y += bar + gap) {
            graphics.fill(left, y, left + band, Math.min(y + bar, bottom - 4), CROSSWALK);
            graphics.fill(right - band, y, right, Math.min(y + bar, bottom - 4), CROSSWALK);
        }
    }

    private void drawMapTag(GuiGraphics graphics, String text, int centerX, int centerY,
                            int color) {
        if (text == null || text.isBlank()) return;
        float textScale = 0.58f;
        int textWidth = (int) (font.width(text) * textScale);
        int left = centerX - textWidth / 2 - 3;
        int top = centerY - 4;
        graphics.fill(left, top, left + textWidth + 6, top + 10, 0xB3FFFFFF);
        drawScaledString(graphics, text, left + 3, top + 2, color, textScale);
    }

    private void drawLaneSurfaceLine(GuiGraphics graphics,
                                     RoadDashboardDataPacket.LaneInfo lane, boolean diagram) {
        if (!laneVisible(lane)) return;
        int x1 = worldToScreenX(lane.x1);
        int y1 = worldToScreenZ(lane.z1);
        int x2 = worldToScreenX(lane.x2);
        int y2 = worldToScreenZ(lane.z2);
        if (Math.abs(x2 - x1) + Math.abs(y2 - y1) < 8) return;
        int color = diagram
                ? (lane.direction > 0 ? 0xCC38BDF8 : 0xCCFBBF24)
                : 0xB8F1F5F9;
        if (diagram) {
            drawScreenLine(graphics, x1, y1, x2, y2, color);
            String label = maneuverLabel(lane);
            if (label.isEmpty()) label = "·";
            int labelColor = lane.direction > 0 ? 0xFF7DD3FC : 0xFFFCD34D;
            drawMapOverlayText(graphics, label, (x1 + x2) / 2 - 3,
                    (y1 + y2) / 2 - 4, labelColor);
        } else {
            drawDashedLine(graphics, x1, y1, x2, y2, color, 4, 4);
            if (scale >= 1.6) {
                int arrowColor = lane.direction > 0 ? 0xFF38BDF8 : 0xFFFBBF24;
                drawLaneChevron(graphics,
                        (int) Math.round(x1 + (x2 - x1) * 0.35),
                        (int) Math.round(y1 + (y2 - y1) * 0.35),
                        x2 - x1, y2 - y1, arrowColor);
                drawLaneChevron(graphics,
                        (int) Math.round(x1 + (x2 - x1) * 0.68),
                        (int) Math.round(y1 + (y2 - y1) * 0.68),
                        x2 - x1, y2 - y1, arrowColor);
            }
        }
    }

    private void drawLaneChevron(GuiGraphics graphics, int x, int y, double dx, double dy,
                                 int color) {
        double length = Math.sqrt(dx * dx + dy * dy);
        if (length < 1.0) return;
        dx /= length;
        dy /= length;
        int tipX = (int) Math.round(x + dx * 3);
        int tipY = (int) Math.round(y + dy * 3);
        int backX = (int) Math.round(x - dx * 2);
        int backY = (int) Math.round(y - dy * 2);
        drawScreenLine(graphics, backX, backY, tipX, tipY, color);
        drawScreenLine(graphics, tipX, tipY,
                (int) Math.round(tipX - dx * 3 - dy * 2),
                (int) Math.round(tipY - dy * 3 + dx * 2), color);
        drawScreenLine(graphics, tipX, tipY,
                (int) Math.round(tipX - dx * 3 + dy * 2),
                (int) Math.round(tipY - dy * 3 - dx * 2), color);
    }

    private void drawLaneTurnDiagram(GuiGraphics graphics) {
        for (RoadDashboardDataPacket.IntersectionInfo intersection : intersections) {
            int[] rect = intersectionRect(intersection);
            if (rect[2] - rect[0] < 12 || rect[3] - rect[1] < 12) continue;
            int left = rect[0];
            int right = rect[2];
            int top = rect[1];
            int bottom = rect[3];
            int centerX = (left + right) / 2;
            int centerY = (top + bottom) / 2;
            for (RoadDashboardDataPacket.LaneInfo lane : lanes) {
                if (!laneVisible(lane)) continue;
                if (!laneCrosses(lane, intersection)) continue;
                boolean horizontal = Math.abs(lane.x2 - lane.x1) >= Math.abs(lane.z2 - lane.z1);
                boolean positive = horizontal ? lane.x2 >= lane.x1 : lane.z2 >= lane.z1;
                int sx;
                int sy;
                if (horizontal) {
                    sx = positive ? left : right;
                    sy = worldToScreenZ(lane.z1);
                } else {
                    sx = worldToScreenX(lane.x1);
                    sy = positive ? top : bottom;
                }

                if (showManeuver(lane, RoadLanePreview.STRAIGHT)) {
                    int ex = horizontal ? (positive ? right : left) : sx;
                    int ey = horizontal ? sy : (positive ? bottom : top);
                    drawTurnCurve(graphics, sx, sy, ex, ey, centerX, centerY, 0x99F8FAFC);
                }
                if (showManeuver(lane, RoadLanePreview.LEFT)) {
                    int ex;
                    int ey;
                    if (horizontal) {
                        ex = centerX;
                        ey = positive ? top : bottom;
                    } else {
                        ex = positive ? right : left;
                        ey = centerY;
                    }
                    drawTurnCurve(graphics, sx, sy, ex, ey, centerX, centerY, 0xCC22C55E);
                }
                if (showManeuver(lane, RoadLanePreview.RIGHT)) {
                    int ex;
                    int ey;
                    if (horizontal) {
                        ex = centerX;
                        ey = positive ? bottom : top;
                    } else {
                        ex = positive ? left : right;
                        ey = centerY;
                    }
                    drawTurnCurve(graphics, sx, sy, ex, ey, centerX, centerY, 0xCCF59E0B);
                }
                if (showManeuver(lane, RoadLanePreview.UTURN)) {
                    int ex = horizontal ? sx + (positive ? 3 : -3) : sx;
                    int ey = horizontal ? sy : sy + (positive ? 3 : -3);
                    drawTurnCurve(graphics, sx, sy, ex, ey, centerX, centerY, 0xCCA855F7);
                }
            }
        }
    }

    private boolean laneCrosses(RoadDashboardDataPacket.LaneInfo lane,
                                RoadDashboardDataPacket.IntersectionInfo intersection) {
        boolean horizontal = Math.abs(lane.x2 - lane.x1) >= Math.abs(lane.z2 - lane.z1);
        if (horizontal) {
            if (lane.z1 < intersection.minZ - 0.1 || lane.z1 > intersection.maxZ + 0.1) {
                return false;
            }
            double min = Math.min(lane.x1, lane.x2);
            double max = Math.max(lane.x1, lane.x2);
            return min <= intersection.maxX + 0.1 && max >= intersection.minX - 0.1;
        }
        if (lane.x1 < intersection.minX - 0.1 || lane.x1 > intersection.maxX + 0.1) {
            return false;
        }
        double min = Math.min(lane.z1, lane.z2);
        double max = Math.max(lane.z1, lane.z2);
        return min <= intersection.maxZ + 0.1 && max >= intersection.minZ - 0.1;
    }

    private void drawTurnCurve(GuiGraphics graphics, int sx, int sy, int ex, int ey,
                               int controlX, int controlY, int color) {
        int previousX = sx;
        int previousY = sy;
        for (int step = 1; step <= 14; step++) {
            double t = step / 14.0;
            double one = 1.0 - t;
            int x = (int) Math.round(one * one * sx + 2 * one * t * controlX + t * t * ex);
            int y = (int) Math.round(one * one * sy + 2 * one * t * controlY + t * t * ey);
            drawScreenLine(graphics, previousX, previousY, x, y, color);
            previousX = x;
            previousY = y;
        }
        drawArrowHead(graphics, ex, ey, ex - controlX, ey - controlY, color);
    }

    private void drawArrowHead(GuiGraphics graphics, int x, int y, double dx, double dy,
                               int color) {
        double length = Math.sqrt(dx * dx + dy * dy);
        if (length < 0.001) return;
        dx /= length;
        dy /= length;
        int size = 4;
        int leftX = (int) Math.round(x - dx * size - dy * size * 0.55);
        int leftY = (int) Math.round(y - dy * size + dx * size * 0.55);
        int rightX = (int) Math.round(x - dx * size + dy * size * 0.55);
        int rightY = (int) Math.round(y - dy * size - dx * size * 0.55);
        drawScreenLine(graphics, x, y, leftX, leftY, color);
        drawScreenLine(graphics, x, y, rightX, rightY, color);
    }

    private void drawScreenLine(GuiGraphics graphics, int x1, int y1, int x2, int y2, int color) {
        int steps = Math.max(1, Math.max(Math.abs(x2 - x1), Math.abs(y2 - y1)));
        for (int i = 0; i <= steps; i++) {
            double t = i / (double) steps;
            int x = (int) Math.round(x1 + (x2 - x1) * t);
            int y = (int) Math.round(y1 + (y2 - y1) * t);
            graphics.fill(x, y, x + 1, y + 1, color);
        }
    }

    private void drawDashedLine(GuiGraphics graphics, int x1, int y1, int x2, int y2,
                                int color, int dash, int gap) {
        int steps = Math.max(1, Math.max(Math.abs(x2 - x1), Math.abs(y2 - y1)));
        int period = Math.max(2, dash + gap);
        for (int i = 0; i <= steps; i++) {
            if ((i % period) >= dash) continue;
            double t = i / (double) steps;
            int x = (int) Math.round(x1 + (x2 - x1) * t);
            int y = (int) Math.round(y1 + (y2 - y1) * t);
            graphics.fill(x, y, x + 1, y + 1, color);
        }
    }

    private void drawPlaceMarker(GuiGraphics graphics, RoadDashboardDataPacket.PlaceInfo place) {
        int px = worldToScreenX(place.x);
        int pz = worldToScreenZ(place.z);
        int color = place.id.equals(startPlaceId) ? 0xFF16A34A
                : place.id.equals(endPlaceId) ? 0xFFDC2626 : 0xFF2563EB;
        graphics.fill(px - 3, pz - 3, px + 4, pz + 4, 0xCCFFFFFF);
        graphics.fill(px - 2, pz - 2, px + 3, pz + 3, color);
        String prefix = place.id.equals(startPlaceId) ? "A "
                : place.id.equals(endPlaceId) ? "B " : "";
        drawMapOverlayText(graphics, prefix + place.name, px + 5, pz - 4, 0xFFF8FAFC);
    }

    private void drawVehicles(GuiGraphics graphics) {
        for (Networking.VehicleEntry vehicle : nearbyVehicles) {
            int px = worldToScreenX(vehicle.x);
            int pz = worldToScreenZ(vehicle.z);
            if (px < -24 || px > width + 24 || pz < -24 || pz > height + 24) continue;

            int color = switch (vehicle.status) {
                case 1 -> vehicle.activeRoute != null ? 0xFFF59E0B : 0xFF22C55E;
                case 2 -> 0xFF16A34A;
                case 3 -> 0xFFDC2626;
                default -> 0xFF64748B;
            };
            double radians = Math.toRadians(vehicle.yaw);
            double dx = -Math.sin(radians);
            double dz = Math.cos(radians);
            double perpendicularX = -dz;
            double perpendicularZ = dx;

            int tipX = (int) Math.round(px + dx * 6.0);
            int tipY = (int) Math.round(pz + dz * 6.0);
            int leftX = (int) Math.round(px - dx * 2.2 + perpendicularX * 3.0);
            int leftY = (int) Math.round(pz - dz * 2.2 + perpendicularZ * 3.0);
            int rightX = (int) Math.round(px - dx * 2.2 - perpendicularX * 3.0);
            int rightY = (int) Math.round(pz - dz * 2.2 - perpendicularZ * 3.0);

            if (vehicle.vehicleId.equals(selectedVehicleId)) {
                graphics.fill(px - 9, pz - 9, px + 10, pz + 10, 0x55FFFFFF);
            }
            fillTriangle(graphics, tipX + 1, tipY + 1, leftX + 1, leftY + 1,
                    rightX + 1, rightY + 1, 0x66000000);
            fillTriangle(graphics, tipX, tipY, leftX, leftY, rightX, rightY, color);
            graphics.fill(px - 1, pz - 1, px + 1, pz + 1, 0xFFFFFFFF);
            drawMapOverlayText(graphics, vehicle.shortId, px + 7, pz - 4, 0xFF0F172A);
        }
    }

    private void drawPlayerMarker(GuiGraphics graphics, double worldX, double worldZ, float yaw) {
        int px = worldToScreenX(worldX);
        int pz = worldToScreenZ(worldZ);
        double radians = Math.toRadians(yaw);
        double dx = -Math.sin(radians);
        double dz = Math.cos(radians);
        double perpendicularX = -dz;
        double perpendicularZ = dx;

        int tipX = (int) Math.round(px + dx * 5.5);
        int tipY = (int) Math.round(pz + dz * 5.5);
        int leftX = (int) Math.round(px - dx * 2.0 + perpendicularX * 2.4);
        int leftY = (int) Math.round(pz - dz * 2.0 + perpendicularZ * 2.4);
        int rightX = (int) Math.round(px - dx * 2.0 - perpendicularX * 2.4);
        int rightY = (int) Math.round(pz - dz * 2.0 - perpendicularZ * 2.4);

        fillTriangle(graphics, tipX + 1, tipY + 1, leftX + 1, leftY + 1,
                rightX + 1, rightY + 1, 0x66000000);
        fillTriangle(graphics, tipX, tipY, leftX, leftY, rightX, rightY, 0xFFE11D48);
        graphics.fill(px - 1, pz - 1, px + 1, pz + 1, 0xFFFFFFFF);
    }

    private static void fillTriangle(GuiGraphics graphics,
                                     int x1, int y1, int x2, int y2, int x3, int y3,
                                     int color) {
        int minX = Math.min(x1, Math.min(x2, x3));
        int maxX = Math.max(x1, Math.max(x2, x3));
        int minY = Math.min(y1, Math.min(y2, y3));
        int maxY = Math.max(y1, Math.max(y2, y3));
        for (int y = minY; y <= maxY; y++) {
            for (int x = minX; x <= maxX; x++) {
                int d1 = (x - x2) * (y1 - y2) - (x1 - x2) * (y - y2);
                int d2 = (x - x3) * (y2 - y3) - (x2 - x3) * (y - y3);
                int d3 = (x - x1) * (y3 - y1) - (x3 - x1) * (y - y1);
                boolean negative = d1 < 0 || d2 < 0 || d3 < 0;
                boolean positive = d1 > 0 || d2 > 0 || d3 > 0;
                if (!(negative && positive)) {
                    graphics.fill(x, y, x + 1, y + 1, color);
                }
            }
        }
    }

    private void drawMapOverlayText(GuiGraphics graphics, String text, int x, int y, int color) {
        drawScaledShadowString(graphics, text, x, y, color, 0.62f);
    }

    private void drawScaledShadowString(GuiGraphics graphics, String text, int x, int y,
                                        int color, float scale) {
        graphics.pose().pushPose();
        graphics.pose().scale(scale, scale, 1.0f);
        graphics.drawString(font, text, (int) (x / scale), (int) (y / scale),
                color, true);
        graphics.pose().popPose();
    }

    private RoadDashboardDataPacket.LaneInfo findLane(UUID roadId, int side, int laneIndex) {
        if (roadId == null) return null;
        for (RoadDashboardDataPacket.LaneInfo lane : lanes) {
            if (roadId.equals(lane.roadId) && lane.side == side
                    && lane.laneIndex == laneIndex) {
                return lane;
            }
        }
        return null;
    }

    private List<RoadDashboardDataPacket.LaneInfo> laneGroup(UUID roadId, int laneIndex) {
        List<RoadDashboardDataPacket.LaneInfo> group = new ArrayList<>();
        if (roadId == null) return group;
        for (RoadDashboardDataPacket.LaneInfo lane : lanes) {
            if (roadId.equals(lane.roadId) && lane.laneIndex == laneIndex) {
                group.add(lane);
            }
        }
        return group;
    }

    private void selectLaneGroup(RoadDashboardDataPacket.LaneInfo lane) {
        overviewLaneRoadId = lane.roadId;
        overviewLaneIndex = lane.laneIndex;
        editedLaneRoadId = null;
        laneEditorW = 0;
        laneEditorH = 0;
        message = "显示该车道全部导向车道；点方向符号或列表行可编辑单条导向车道";
    }

    private void selectLane(RoadDashboardDataPacket.LaneInfo lane) {
        overviewLaneRoadId = null;
        laneOverviewW = 0;
        laneOverviewH = 0;
        editedLaneRoadId = lane.roadId;
        editedLaneSide = lane.side;
        editedLaneIndex = lane.laneIndex;
        message = "已选择导向车道：可翻转整体方向，并切换直行/左转/右转/掉头";
    }

    private void closeLaneEditor() {
        overviewLaneRoadId = null;
        editedLaneRoadId = null;
        laneEditorW = 0;
        laneEditorH = 0;
        laneOverviewW = 0;
        laneOverviewH = 0;
    }

    private boolean laneVisible(RoadDashboardDataPacket.LaneInfo lane) {
        if (editedLaneRoadId != null) {
            return editedLaneRoadId.equals(lane.roadId) && lane.side == editedLaneSide
                    && lane.laneIndex == editedLaneIndex;
        }
        if (overviewLaneRoadId != null) {
            return overviewLaneRoadId.equals(lane.roadId)
                    && lane.laneIndex == overviewLaneIndex;
        }
        return true;
    }

    private RoadDashboardDataPacket.LaneInfo laneSymbolAt(double mouseX, double mouseY) {
        RoadDashboardDataPacket.LaneInfo nearest = null;
        double best = 16.0 * 16.0;
        for (RoadDashboardDataPacket.LaneInfo lane : lanes) {
            if (!laneVisible(lane)) continue;
            int midX = (worldToScreenX(lane.x1) + worldToScreenX(lane.x2)) / 2;
            int midY = (worldToScreenZ(lane.z1) + worldToScreenZ(lane.z2)) / 2;
            double dx = midX - mouseX;
            double dy = midY - mouseY;
            double distance = dx * dx + dy * dy;
            if (distance < best) {
                best = distance;
                nearest = lane;
            }
        }
        return nearest;
    }

    private void drawLaneOverview(GuiGraphics graphics) {
        laneOverviewRects.clear();
        laneOverviewSides.clear();
        if (!laneDiagramMode || overviewLaneRoadId == null || editedLaneRoadId != null) {
            laneOverviewW = 0;
            laneOverviewH = 0;
            return;
        }
        List<RoadDashboardDataPacket.LaneInfo> group = laneGroup(overviewLaneRoadId,
                overviewLaneIndex);
        if (group.isEmpty()) {
            closeLaneEditor();
            return;
        }
        laneOverviewW = Math.min(380, width - 16);
        laneOverviewX = 8;
        laneOverviewH = 54 + group.size() * 18;
        laneOverviewY = height - SHEET_HEIGHT - laneOverviewH - 8;
        graphics.fill(laneOverviewX + 2, laneOverviewY + 3,
                laneOverviewX + laneOverviewW + 2, laneOverviewY + laneOverviewH + 3,
                0x220F172A);
        graphics.fill(laneOverviewX, laneOverviewY, laneOverviewX + laneOverviewW,
                laneOverviewY + laneOverviewH, 0xD9FFFFFF);
        graphics.fill(laneOverviewX, laneOverviewY, laneOverviewX + laneOverviewW,
                laneOverviewY + 1, 0x660F172A);

        String roadName = "车道";
        RoadDashboardDataPacket.RoadInfo road = findRoad(overviewLaneRoadId);
        if (road != null) roadName = road.name;
        drawSmallString(graphics, trim(roadName, 16) + " · 第 "
                        + (overviewLaneIndex + 1) + " 车道总览",
                laneOverviewX + 7, laneOverviewY + 4, 0xFF0F172A);
        int rowY = laneOverviewY + 20;
        for (RoadDashboardDataPacket.LaneInfo lane : group) {
            int rectX = laneOverviewX + 5;
            int rectW = laneOverviewW - 10;
            graphics.fill(rectX, rowY, rectX + rectW, rowY + 16, 0xFFF1F5F9);
            int color = lane.direction > 0 ? 0xFF2563EB : 0xFFEA580C;
            graphics.fill(rectX, rowY + 3, rectX + 4, rowY + 13, color);
            String label = "导向车道 · " + (lane.direction > 0 ? "正向" : "反向")
                    + " · " + maneuverLabelText(lane);
            drawTinyString(graphics, label, rectX + 9, rowY + 5, 0xFF334155);
            laneOverviewRects.add(new int[]{rectX, rowY, rectX + rectW, rowY + 16});
            laneOverviewSides.add(lane.side);
            rowY += 18;
        }
        laneOverviewCloseX = laneOverviewX + laneOverviewW - 52;
        drawPanelButton(graphics, laneOverviewCloseX, laneOverviewY + 3, 46, "关闭",
                0xFF64748B, true);
        drawTinyString(graphics, "点击行编辑该导向车道",
                laneOverviewX + 7, laneOverviewY + laneOverviewH - 12, 0xFF64748B);
    }

    private boolean handleLaneOverviewClick(double mouseX, double mouseY) {
        if (laneOverviewW <= 0 || laneOverviewH <= 0) return false;
        if (mouseX < laneOverviewX || mouseX > laneOverviewX + laneOverviewW
                || mouseY < laneOverviewY || mouseY > laneOverviewY + laneOverviewH) {
            return false;
        }
        if (mouseY >= laneOverviewY + 3 && mouseY <= laneOverviewY + 21
                && mouseX >= laneOverviewCloseX && mouseX <= laneOverviewCloseX + 46) {
            closeLaneEditor();
            return true;
        }
        for (int i = 0; i < laneOverviewRects.size(); i++) {
            int[] rect = laneOverviewRects.get(i);
            if (mouseX >= rect[0] && mouseX <= rect[2]
                    && mouseY >= rect[1] && mouseY <= rect[3]) {
                RoadDashboardDataPacket.LaneInfo lane = findLane(overviewLaneRoadId,
                        laneOverviewSides.get(i), overviewLaneIndex);
                if (lane != null) selectLane(lane);
                return true;
            }
        }
        return true;
    }

    private static String maneuverLabelText(RoadDashboardDataPacket.LaneInfo lane) {
        StringBuilder builder = new StringBuilder();
        if ((lane.maneuvers & RoadLanePreview.STRAIGHT) != 0) builder.append("直行 ");
        if ((lane.maneuvers & RoadLanePreview.LEFT) != 0) builder.append("左转 ");
        if ((lane.maneuvers & RoadLanePreview.RIGHT) != 0) builder.append("右转 ");
        if ((lane.maneuvers & RoadLanePreview.UTURN) != 0) builder.append("掉头");
        String text = builder.toString().trim();
        return text.isEmpty() ? "未配置转向" : text;
    }

    private void drawLaneEditor(GuiGraphics graphics) {
        laneChipRects.clear();
        laneChipMasks.clear();
        if (!laneDiagramMode || editedLaneRoadId == null) {
            laneEditorW = 0;
            laneEditorH = 0;
            return;
        }
        RoadDashboardDataPacket.LaneInfo lane = findLane(editedLaneRoadId,
                editedLaneSide, editedLaneIndex);
        if (lane == null) {
            closeLaneEditor();
            return;
        }
        laneEditorW = Math.min(430, width - 16);
        laneEditorX = 8;
        laneEditorH = 70;
        laneEditorY = height - SHEET_HEIGHT - laneEditorH - 8;
        graphics.fill(laneEditorX + 2, laneEditorY + 3,
                laneEditorX + laneEditorW + 2, laneEditorY + laneEditorH + 3, 0x220F172A);
        graphics.fill(laneEditorX, laneEditorY, laneEditorX + laneEditorW,
                laneEditorY + laneEditorH, 0xD9FFFFFF);
        graphics.fill(laneEditorX, laneEditorY, laneEditorX + laneEditorW,
                laneEditorY + 1, 0x660F172A);

        String roadName = "车道";
        RoadDashboardDataPacket.RoadInfo road = findRoad(lane.roadId);
        if (road != null) roadName = road.name;
        drawSmallString(graphics, "导向车道 · " + trim(roadName, 14) + " · 第 "
                        + (lane.laneIndex + 1) + " 道 · "
                        + (lane.direction > 0 ? "正向" : "反向"),
                laneEditorX + 7, laneEditorY + 4, 0xFF0F172A);

        panelButtonH = 18;
        laneEditorButtonY = laneEditorY + 20;
        laneDirectionButtonX = laneEditorX + 6;
        drawPanelButton(graphics, laneDirectionButtonX, laneEditorButtonY, 72,
                lane.direction > 0 ? "方向：正" : "方向：反",
                lane.direction > 0 ? 0xFF2563EB : 0xFFEA580C, true);

        int[] masks = {RoadLanePreview.STRAIGHT, RoadLanePreview.LEFT,
                RoadLanePreview.RIGHT, RoadLanePreview.UTURN};
        String[] labels = {"直行", "左转", "右转", "掉头"};
        int chipX = laneEditorX + 84;
        for (int i = 0; i < masks.length; i++) {
            int mask = masks[i];
            boolean allowed = (lane.maneuvers & mask) != 0;
            int fill = !allowed ? 0xFFE2E8F0 : 0xFFDCFCE7;
            int text = !allowed ? 0xFF94A3B8 : 0xFF166534;
            graphics.fill(chipX, laneEditorButtonY, chipX + 48, laneEditorButtonY + 18, fill);
            drawScaledString(graphics, labels[i], chipX + 10, laneEditorButtonY + 5,
                    text, 0.68f);
            laneChipRects.add(new int[]{chipX, laneEditorButtonY,
                    chipX + 48, laneEditorButtonY + 18});
            laneChipMasks.add(mask);
            chipX += 51;
        }
        laneAutoButtonX = laneEditorX + laneEditorW - 104;
        laneCloseButtonX = laneEditorX + laneEditorW - 52;
        drawPanelButton(graphics, laneAutoButtonX, laneEditorButtonY, 48, "自动",
                0xFF0F766E, true);
        drawPanelButton(graphics, laneCloseButtonX, laneEditorButtonY, 46, "关闭",
                0xFF64748B, true);
        drawTinyString(graphics, "点击转向开关可启用/停用 · 仅显示该导向车道",
                laneEditorX + 7, laneEditorY + 51, 0xFF64748B);
    }

    private boolean handleLaneEditorClick(double mouseX, double mouseY, int button) {
        if (laneEditorW <= 0 || laneEditorH <= 0) return false;
        if (mouseX < laneEditorX || mouseX > laneEditorX + laneEditorW
                || mouseY < laneEditorY || mouseY > laneEditorY + laneEditorH) {
            return false;
        }
        RoadDashboardDataPacket.LaneInfo lane = findLane(editedLaneRoadId,
                editedLaneSide, editedLaneIndex);
        if (lane == null) {
            closeLaneEditor();
            return true;
        }
        if (mouseY >= laneEditorButtonY && mouseY <= laneEditorButtonY + panelButtonH) {
            if (mouseX >= laneDirectionButtonX && mouseX <= laneDirectionButtonX + 72) {
                Networking.sendToServer(new RoadDashboardActionPacket(
                        RoadDashboardActionPacket.FLIP_LANE_DIRECTION, lane.roadId, "", 0,
                        0, 0, 0, 0, 0, false, 4, 0,
                        null, null, lane.direction, lane.laneIndex, lane.side));
                message = "正在翻转导向车道整体方向…";
                return true;
            }
            if (mouseX >= laneAutoButtonX && mouseX <= laneAutoButtonX + 48) {
                Networking.sendToServer(new RoadDashboardActionPacket(
                        RoadDashboardActionPacket.RESET_LANE, lane.roadId, "", 0,
                        0, 0, 0, 0, 0, false, 4, 0,
                        null, null, lane.direction, lane.laneIndex, lane.side));
                message = "正在恢复该导向车道的自动方向与自动转向…";
                return true;
            }
            if (mouseX >= laneCloseButtonX && mouseX <= laneCloseButtonX + 46) {
                closeLaneEditor();
                return true;
            }
            for (int i = 0; i < laneChipRects.size(); i++) {
                int[] rect = laneChipRects.get(i);
                if (mouseX >= rect[0] && mouseX <= rect[2]
                        && mouseY >= rect[1] && mouseY <= rect[3]) {
                    int mask = laneChipMasks.get(i);
                    int newMask = lane.maneuvers ^ mask;
                    Networking.sendToServer(new RoadDashboardActionPacket(
                            RoadDashboardActionPacket.SET_LANE_MANEUVER, lane.roadId, "", newMask,
                            0, 0, 0, 0, 0, false, 4, 0,
                            null, null, lane.direction, lane.laneIndex, lane.side));
                    message = (newMask & mask) != 0
                            ? "已启用该导向车道的转向" : "已停用该导向车道的转向";
                    return true;
                }
            }
        }
        return true;
    }

    private void drawRoutePanel(GuiGraphics graphics) {
        routeRowRects.clear();
        routeRowNames.clear();
        boolean show = !plannedRoutes.isEmpty() && editedLaneRoadId == null
                && overviewLaneRoadId == null;
        if (!show) {
            routePanelW = 0;
            routePanelH = 0;
            return;
        }

        int mapBottom = height - SHEET_HEIGHT - 2;
        routePanelX = 8;
        routePanelY = 58;
        routePanelW = Math.min(210, width - routePanelX - 16);
        int maxHeight = mapBottom - routePanelY - 6;
        if (maxHeight < 52) return;
        int maxRows = Math.max(0, (maxHeight - 72) / 14);
        int rowCount = Math.min(plannedRoutes.size(), Math.min(3, maxRows));
        routePanelH = Math.min(maxHeight, 72 + rowCount * 14);

        graphics.fill(routePanelX + 2, routePanelY + 3,
                routePanelX + routePanelW + 2, routePanelY + routePanelH + 3, 0x220F172A);
        graphics.fill(routePanelX, routePanelY, routePanelX + routePanelW,
                routePanelY + routePanelH, 0xCCFFFFFF);
        graphics.fill(routePanelX, routePanelY, routePanelX + routePanelW,
                routePanelY + 1, 0xFFCBD5E1);
        graphics.fill(routePanelX, routePanelY + routePanelH - 1,
                routePanelX + routePanelW, routePanelY + routePanelH, 0xFFCBD5E1);

        drawSmallString(graphics, "路线规划", routePanelX + 7, routePanelY + 5, 0xFF0F172A);
        RoadDashboardDataPacket.PlaceInfo start = findPlace(startPlaceId);
        RoadDashboardDataPacket.PlaceInfo end = findPlace(endPlaceId);
        drawTinyString(graphics, "A " + (start == null ? "未选" : start.name),
                routePanelX + 7, routePanelY + 19, 0xFF16A34A);
        drawTinyString(graphics, "B " + (end == null ? "未选" : end.name),
                routePanelX + 7, routePanelY + 31, 0xFFDC2626);

        int rowY = routePanelY + 45;
        for (int i = 0; i < rowCount; i++) {
            RoadDashboardDataPacket.RouteInfo route = plannedRoutes.get(i);
            int rectX = routePanelX + 6;
            int rectW = routePanelW - 12;
            boolean selected = route.name.equals(selectedPlanName);
            if (selected) graphics.fill(rectX, rowY, rectX + rectW, rowY + 13, 0xFFEFF6FF);
            graphics.fill(rectX, rowY + 3, rectX + 4, rowY + 10, 0xFF000000 | route.color);
            drawTinyString(graphics, trim(route.name, 22), rectX + 8, rowY + 3,
                    selected ? 0xFF1D4ED8 : 0xFF334155);
            drawTinyString(graphics, String.format("%.0fm", route.length),
                    rectX + rectW - 30, rowY + 3, 0xFF64748B);
            routeRowRects.add(new int[]{rectX, rowY, rectX + rectW, rowY + 13});
            routeRowNames.add(route.name);
            rowY += 14;
        }

        panelButtonH = 18;
        panelButtonY = routePanelY + routePanelH - panelButtonH - 5;
        bindButtonY = panelButtonY;
        bindButtonW = 56;
        bindButtonX = routePanelX + 6;
        randomButtonX = bindButtonX + bindButtonW + 4;
        clearButtonX = routePanelX + routePanelW - 46;
        drawTinyString(graphics, "右侧选择车辆 →", routePanelX + 7,
                routePanelY + routePanelH - 18, 0xFF64748B);
        drawPanelButton(graphics, clearButtonX, panelButtonY, 40, "清除",
                0xFF64748B, true);
    }

    private void drawVehiclePanel(GuiGraphics graphics) {
        vehicleRowRects.clear();
        vehicleRowIds.clear();
        if (plannedRoutes.isEmpty() || selectedPlanName == null
                || editedLaneRoadId != null || overviewLaneRoadId != null) {
            vehiclePanelW = 0;
            vehiclePanelH = 0;
            return;
        }
        int maxHeight = height - SHEET_HEIGHT - 2 - 58 - 6;
        if (maxHeight < 42) {
            vehiclePanelW = 0;
            vehiclePanelH = 0;
            return;
        }
        vehiclePanelW = 196;
        vehiclePanelX = width - vehiclePanelW - 8;
        vehiclePanelY = 58;
        vehicleVisibleRows = Math.max(1, (maxHeight - 48) / 14);
        int rowCount = Math.min(nearbyVehicles.size(), vehicleVisibleRows);
        vehiclePanelH = Math.min(maxHeight, 48 + Math.max(1, rowCount) * 14);

        graphics.fill(vehiclePanelX + 2, vehiclePanelY + 3,
                vehiclePanelX + vehiclePanelW + 2, vehiclePanelY + vehiclePanelH + 3,
                0x220F172A);
        graphics.fill(vehiclePanelX, vehiclePanelY, vehiclePanelX + vehiclePanelW,
                vehiclePanelY + vehiclePanelH, 0xCCFFFFFF);
        graphics.fill(vehiclePanelX, vehiclePanelY, vehiclePanelX + vehiclePanelW,
                vehiclePanelY + 1, 0x660F172A);
        graphics.fill(vehiclePanelX, vehiclePanelY + vehiclePanelH - 1,
                vehiclePanelX + vehiclePanelW, vehiclePanelY + vehiclePanelH, 0x660F172A);

        drawTinyString(graphics, "车辆 · 近→远 · 点击绑定", vehiclePanelX + 7,
                vehiclePanelY + 5, 0xFF0F172A);
        int maxScroll = Math.max(0, nearbyVehicles.size() - vehicleVisibleRows);
        if (vehicleScroll > maxScroll) vehicleScroll = maxScroll;
        if (nearbyVehicles.isEmpty()) {
            drawTinyString(graphics, "附近没有车辆", vehiclePanelX + 7,
                    vehiclePanelY + 22, 0xFF64748B);
        } else {
            int rowY = vehiclePanelY + 20;
            for (int i = 0; i < rowCount; i++) {
                int index = vehicleScroll + i;
                if (index >= nearbyVehicles.size()) break;
                Networking.VehicleEntry entry = nearbyVehicles.get(index);
                int rectX = vehiclePanelX + 5;
                int rectW = vehiclePanelW - 10;
                boolean boundToSelected = selectedPlanName.equals(entry.boundRoute);
                boolean vehicleSelected = entry.vehicleId.equals(selectedVehicleId);
                if (vehicleSelected) {
                    graphics.fill(rectX, rowY, rectX + rectW, rowY + 13, 0xFFDBEAFE);
                } else if (boundToSelected) {
                    graphics.fill(rectX, rowY, rectX + rectW, rowY + 13, 0xFFDCFCE7);
                }
                int dot = entry.activeRoute != null ? 0xFFDC2626
                        : entry.boundRoute != null ? 0xFF2563EB : 0xFF16A34A;
                graphics.fill(rectX, rowY + 4, rectX + 4, rowY + 11, dot);
                drawTinyString(graphics, entry.shortId, rectX + 8, rowY + 3,
                        0xFF0F172A);
                String distance = String.format("%.0fm", entry.distance);
                drawTinyString(graphics, distance, rectX + 55, rowY + 3, 0xFF64748B);
                String status = entry.activeRoute != null ? "行驶"
                        : entry.boundRoute != null ? "已绑" : "空闲";
                drawTinyString(graphics, status, rectX + 100, rowY + 3,
                        entry.activeRoute != null ? 0xFFDC2626 : 0xFF64748B);
                vehicleRowRects.add(new int[]{rectX, rowY, rectX + rectW, rowY + 13});
                vehicleRowIds.add(entry.vehicleId);
                rowY += 14;
            }
            if (maxScroll > 0) {
                String page = (vehicleScroll + 1) + "-"
                        + Math.min(vehicleScroll + vehicleVisibleRows,
                        nearbyVehicles.size()) + "/" + nearbyVehicles.size();
                drawTinyString(graphics, page,
                        vehiclePanelX + vehiclePanelW - 42,
                        vehiclePanelY + 5, 0xFF94A3B8);
            }
        }

        Networking.VehicleEntry selected = findVehicle(selectedVehicleId);
        boolean bound = selected != null && selected.boundRoute != null;
        panelButtonH = 18;
        vehicleButtonY = vehiclePanelY + vehiclePanelH - 23;
        vehicleBindX = vehiclePanelX + 6;
        vehicleStartX = vehicleBindX + vehicleButtonW + 4;
        vehicleContinueX = vehicleStartX + vehicleButtonW + 4;
        drawPanelButton(graphics, vehicleBindX, vehicleButtonY, vehicleButtonW, "绑定",
                0xFF2563EB, selectedPlanName != null && selected != null);
        drawPanelButton(graphics, vehicleStartX, vehicleButtonY, vehicleButtonW, "启动",
                0xFF16A34A, bound);
        drawPanelButton(graphics, vehicleContinueX, vehicleButtonY, vehicleButtonW, "继续",
                0xFFEA580C, bound);
    }

    private Networking.VehicleEntry findVehicle(UUID id) {
        if (id == null) return null;
        for (Networking.VehicleEntry entry : nearbyVehicles) {
            if (id.equals(entry.vehicleId)) return entry;
        }
        return null;
    }

    private boolean handleVehiclePanelClick(double mouseX, double mouseY) {
        if (vehiclePanelW <= 0 || vehiclePanelH <= 0) return false;
        if (mouseX < vehiclePanelX || mouseX > vehiclePanelX + vehiclePanelW
                || mouseY < vehiclePanelY || mouseY > vehiclePanelY + vehiclePanelH) {
            return false;
        }
        Networking.VehicleEntry selected = findVehicle(selectedVehicleId);
        if (mouseY >= vehicleButtonY && mouseY <= vehicleButtonY + panelButtonH) {
            if (mouseX >= vehicleBindX && mouseX <= vehicleBindX + vehicleButtonW
                    && selected != null && selectedPlanName != null) {
                Networking.sendToServer(new RoadDashboardActionPacket(
                        RoadDashboardActionPacket.BIND_VEHICLE, selectedVehicleId,
                        selectedPlanName, 0, 0, 0, 0, 0, 0, false, 4, 0));
                message = "正在绑定选中车辆…";
                return true;
            }
            if (mouseX >= vehicleStartX && mouseX <= vehicleStartX + vehicleButtonW
                    && selected != null) {
                if (selected.boundRoute == null) {
                    message = "请先给该车辆绑定路线";
                } else {
                    Networking.sendToServer(new RoadDashboardActionPacket(
                            RoadDashboardActionPacket.START_VEHICLE, selectedVehicleId,
                            "", 0, 0, 0, 0, 0, 0, false, 4, 0));
                    message = "正在启动选中车辆…";
                }
                return true;
            }
            if (mouseX >= vehicleContinueX && mouseX <= vehicleContinueX + vehicleButtonW
                    && selected != null) {
                if (selected.boundRoute == null) {
                    message = "请先给该车辆绑定路线";
                } else {
                    Networking.sendToServer(new RoadDashboardActionPacket(
                            RoadDashboardActionPacket.CONTINUE_VEHICLE, selectedVehicleId,
                            "", 0, 0, 0, 0, 0, 0, false, 4, 0));
                    message = "正在继续选中车辆…";
                }
                return true;
            }
        }
        for (int i = 0; i < vehicleRowRects.size(); i++) {
            int[] rect = vehicleRowRects.get(i);
            if (mouseX >= rect[0] && mouseX <= rect[2]
                    && mouseY >= rect[1] && mouseY <= rect[3]) {
                selectedVehicleId = vehicleRowIds.get(i);
                message = "已选择车辆 " + vehicleRowIds.get(i).toString().substring(0, 8);
                return true;
            }
        }
        return true;
    }

    private void drawPanelButton(GuiGraphics graphics, int x, int y, int w,
                                 String label, int color, boolean active) {
        int fill = active ? color : 0xFFCBD5E1;
        graphics.fill(x, y, x + w, y + panelButtonH, fill);
        int textX = x + (w - font.width(label)) / 2;
        drawScaledString(graphics, label, textX, y + 5, 0xFFFFFFFF, 0.7f);
    }

    private boolean handleRoutePanelClick(double mouseX, double mouseY) {
        if (routePanelW <= 0 || routePanelH <= 0) return false;
        if (mouseX < routePanelX || mouseX > routePanelX + routePanelW
                || mouseY < routePanelY || mouseY > routePanelY + routePanelH) {
            return false;
        }
        if (mouseY >= panelButtonY && mouseY <= panelButtonY + panelButtonH) {
            if (mouseX >= clearButtonX && mouseX <= clearButtonX + 40) {
                clearPlanLocally();
                return true;
            }
        }
        for (int i = 0; i < routeRowRects.size(); i++) {
            int[] rect = routeRowRects.get(i);
            if (mouseX >= rect[0] && mouseX <= rect[2]
                    && mouseY >= rect[1] && mouseY <= rect[3]) {
                selectedPlanName = routeRowNames.get(i);
                return true;
            }
        }
        return true;
    }

    private void clearPlanLocally() {
        startPlaceId = null;
        endPlaceId = null;
        selectedPlanName = null;
        plannedRoutes.clear();
        routeRowRects.clear();
        routeRowNames.clear();
        message = "已清除路线规划";
        Networking.sendToServer(new RoadDashboardActionPacket(
                RoadDashboardActionPacket.CLEAR_ROUTE, null, "", 0,
                0, 0, 0, 0, 0, false, 4, 0));
    }

    private void drawRouteLine(GuiGraphics graphics,
                               RoadDashboardDataPacket.PointInfo a,
                               RoadDashboardDataPacket.PointInfo b, int color) {
        int x1 = worldToScreenX(a.x);
        int z1 = worldToScreenZ(a.z);
        int x2 = worldToScreenX(b.x);
        int z2 = worldToScreenZ(b.z);
        int steps = Math.max(1, (int) Math.ceil(Math.max(Math.abs(x2 - x1), Math.abs(z2 - z1))));
        for (int i = 0; i <= steps; i++) {
            double t = i / (double) steps;
            int x = (int) Math.round(x1 + (x2 - x1) * t);
            int z = (int) Math.round(z1 + (z2 - z1) * t);
            graphics.fill(x - 1, z - 1, x + 1, z + 1, color);
        }
    }

    private static String trim(String text, int max) {
        if (text == null) return "";
        return text.length() <= max ? text : text.substring(0, max - 1) + "…";
    }

    private void drawChrome(GuiGraphics graphics) {
        drawSmallString(graphics, "路线仪表盘", 14, 9, 0xFF0F172A);
        String hint = laneDiagramMode
                ? "点车道看总览 · 点方向符号编辑 · 地点优先"
                : placeMode
                ? "点击放地点 · Shift+右键删点"
                : "蓝=正向 橙=反向 · 打开车道图查看/编辑导向车道";
        drawMapOverlayText(graphics, hint, 10, 28, 0xFFF8FAFC);
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.player != null) {
            String coords = String.format("X %d  Z %d",
                    minecraft.player.getBlockX(), minecraft.player.getBlockZ());
            int textWidth = (int) (font.width(coords) * 0.62f);
            drawMapOverlayText(graphics, coords, width - textWidth - 12,
                    height - 57, 0xFFF8FAFC);
        }
        drawMapOverlayText(graphics, String.format("%.1fx", scale),
                width - 34, height - 70, 0xFFF8FAFC);
        if (message != null && !message.isEmpty()) {
            drawMapOverlayText(graphics, message, 10, 41, 0xFFFDE68A);
        }
    }

    private void drawSmallString(GuiGraphics graphics, String text, int x, int y, int color) {
        drawScaledString(graphics, text, x, y, color, 0.8f);
    }

    private void drawTinyString(GuiGraphics graphics, String text, int x, int y, int color) {
        drawScaledString(graphics, text, x, y, color, 0.62f);
    }

    private void drawScaledString(GuiGraphics graphics, String text, int x, int y,
                                  int color, float scale) {
        graphics.pose().pushPose();
        graphics.pose().scale(scale, scale, 1.0f);
        graphics.drawString(font, text, (int) (x / scale), (int) (y / scale), color);
        graphics.pose().popPose();
    }

    private boolean showManeuver(RoadDashboardDataPacket.LaneInfo lane, int maneuver) {
        return (lane.maneuvers & maneuver) != 0;
    }

    private static String maneuverLabel(RoadDashboardDataPacket.LaneInfo lane) {
        boolean horizontal = Math.abs(lane.x2 - lane.x1) >= Math.abs(lane.z2 - lane.z1);
        boolean positive = horizontal ? lane.x2 >= lane.x1 : lane.z2 >= lane.z1;
        String straight;
        String left;
        String right;
        String uTurn;
        if (horizontal) {
            straight = positive ? "→" : "←";
            left = positive ? "↑" : "↓";
            right = positive ? "↓" : "↑";
            uTurn = positive ? "←" : "→";
        } else {
            straight = positive ? "↓" : "↑";
            left = positive ? "→" : "←";
            right = positive ? "←" : "→";
            uTurn = positive ? "↑" : "↓";
        }
        StringBuilder builder = new StringBuilder();
        if ((lane.maneuvers & RoadLanePreview.STRAIGHT) != 0) builder.append(straight);
        if ((lane.maneuvers & RoadLanePreview.LEFT) != 0) builder.append(left);
        if ((lane.maneuvers & RoadLanePreview.RIGHT) != 0) builder.append(right);
        if ((lane.maneuvers & RoadLanePreview.UTURN) != 0) builder.append('U');
        return builder.toString();
    }


    @Override
    public void tick() {
        super.tick();
        // 车辆符号需要实时位置；每 20 tick 刷新一次地图数据。
        if (++dataRefreshTicks >= 20) {
            dataRefreshTicks = 0;
            Networking.sendToServer(RoadDashboardActionPacket.request());
        }
        if (modeButton != null) {
            modeButton.setMessage(Component.literal(drawMode ? "画路" : "选择"));
        }
        if (placeButton != null) {
            placeButton.setMessage(Component.literal(placeMode ? "放点" : "地点"));
        }
        if (deletePlaceButton != null) {
            deletePlaceButton.active = startPlaceId != null || endPlaceId != null;
        }
        if (routeButton != null) {
            routeButton.active = startPlaceId != null || endPlaceId != null
                    || !plannedRoutes.isEmpty();
        }
        if (laneDiagramButton != null) {
            laneDiagramButton.setSelected(laneDiagramMode);
            laneDiagramButton.setMessage(Component.literal(laneDiagramMode ? "车道图" : "车道图"));
        }
        if (oneWayButton != null) {
            oneWayButton.setMessage(Component.literal(oneWay ? "单向" : "双向"));
        }
        boolean hasRoad = selectedRoad() != null;
        if (saveButton != null) saveButton.active = hasRoad;
        if (deleteButton != null) deleteButton.active = hasRoad;
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (handleLaneOverviewClick(mouseX, mouseY)) return true;
        if (handleLaneEditorClick(mouseX, mouseY, button)) return true;
        if (handleRoutePanelClick(mouseX, mouseY)) return true;
        if (handleVehiclePanelClick(mouseX, mouseY)) return true;
        if (super.mouseClicked(mouseX, mouseY, button)) return true;
        if (isOverOverlayUi(mouseX, mouseY)) return false;
        if (isInMap(mouseX, mouseY)) {
            if (button == 1 && hasShiftDown()) {
                RoadDashboardDataPacket.PlaceInfo place = placeAt(mouseX, mouseY);
                if (place != null) {
                    if (place.id.equals(startPlaceId)) startPlaceId = null;
                    if (place.id.equals(endPlaceId)) endPlaceId = null;
                    selectedPlanName = null;
                    plannedRoutes.clear();
                    Networking.sendToServer(new RoadDashboardActionPacket(
                            RoadDashboardActionPacket.DELETE_PLACE, place.id, "", 0,
                            0, 0, 0, 0, 0, false, 4, 0));
                    message = "正在删除地点 " + place.name;
                    return true;
                }
            }
            if (button == 1 || button == 2) {
                panning = true;
                lastPanX = mouseX;
                lastPanY = mouseY;
                return true;
            }
            if (button == 0) {
                RoadDashboardDataPacket.PlaceInfo place = placeAt(mouseX, mouseY);
                if (place != null) {
                    selectPlace(place);
                    return true;
                }
                if (laneDiagramMode && !placeMode) {
                    RoadDashboardDataPacket.LaneInfo symbol = laneSymbolAt(mouseX, mouseY);
                    if (symbol != null) {
                        selectLane(symbol);
                        return true;
                    }
                    RoadDashboardDataPacket.LaneInfo lane = laneAt(mouseX, mouseY);
                    if (lane != null) {
                        selectLaneGroup(lane);
                        return true;
                    }
                }
                if (placeMode) {
                    createPlaceAt(screenToWorldX(mouseX), screenToWorldZ(mouseY));
                } else if (drawMode) {
                    dragging = true;
                    dragStartX = screenToWorldX(mouseX);
                    dragStartZ = screenToWorldZ(mouseY);
                    dragEndX = dragStartX;
                    dragEndZ = dragStartZ;
                } else {
                    selectRoadAt(screenToWorldX(mouseX), screenToWorldZ(mouseY));
                }
                return true;
            }
        }
        return false;
    }

    private boolean isOverOverlayUi(double mouseX, double mouseY) {
        return mouseY < 24 || mouseY > height - SHEET_HEIGHT;
    }

    private void deleteSelectedPlace() {
        UUID placeId = endPlaceId != null ? endPlaceId : startPlaceId;
        if (placeId == null) {
            message = "请先选择起点或终点地点";
            return;
        }
        if (placeId.equals(startPlaceId)) startPlaceId = null;
        if (placeId.equals(endPlaceId)) endPlaceId = null;
        selectedPlanName = null;
        plannedRoutes.clear();
        Networking.sendToServer(new RoadDashboardActionPacket(
                RoadDashboardActionPacket.DELETE_PLACE, placeId, "", 0,
                0, 0, 0, 0, 0, false, 4, 0));
        message = "正在删除地点…";
    }

    private void createPlaceAt(double worldX, double worldZ) {
        int y = Minecraft.getInstance().player == null
                ? 64 : Minecraft.getInstance().player.getBlockY();
        Networking.sendToServer(new RoadDashboardActionPacket(
                RoadDashboardActionPacket.CREATE_PLACE, null, "", 0,
                worldX, worldZ, worldX, worldZ, y, false, 4, 0));
        message = "正在吸附最近车道…";
    }

    private RoadDashboardDataPacket.LaneInfo laneAt(double mouseX, double mouseY) {
        RoadDashboardDataPacket.LaneInfo nearest = null;
        double best = 10.0 * 10.0;
        for (RoadDashboardDataPacket.LaneInfo lane : lanes) {
            if (!laneVisible(lane)) continue;
            double distance = pointSegmentDistanceSq(mouseX, mouseY,
                    worldToScreenX(lane.x1), worldToScreenZ(lane.z1),
                    worldToScreenX(lane.x2), worldToScreenZ(lane.z2));
            if (distance < best) {
                best = distance;
                nearest = lane;
            }
        }
        return nearest;
    }

    private static double pointSegmentDistanceSq(double px, double py,
                                                 double x1, double y1,
                                                 double x2, double y2) {
        double dx = x2 - x1;
        double dy = y2 - y1;
        double lengthSq = dx * dx + dy * dy;
        double t = lengthSq < 1e-6 ? 0.0 : ((px - x1) * dx + (py - y1) * dy) / lengthSq;
        t = clamp(t, 0.0, 1.0);
        double ox = px - (x1 + dx * t);
        double oy = py - (y1 + dy * t);
        return ox * ox + oy * oy;
    }

    private RoadDashboardDataPacket.PlaceInfo placeAt(double mouseX, double mouseY) {
        RoadDashboardDataPacket.PlaceInfo nearest = null;
        double best = 12.0 * 12.0;
        for (RoadDashboardDataPacket.PlaceInfo place : places) {
            double dx = worldToScreenX(place.x) - mouseX;
            double dz = worldToScreenZ(place.z) - mouseY;
            double distance = dx * dx + dz * dz;
            if (distance < best) {
                best = distance;
                nearest = place;
            }
        }
        return nearest;
    }

    private void selectPlace(RoadDashboardDataPacket.PlaceInfo place) {
        closeLaneEditor();
        if (startPlaceId == null) {
            startPlaceId = place.id;
            endPlaceId = null;
            selectedPlanName = null;
            plannedRoutes.clear();
            message = "起点：" + place.name + "，再点一个地点作为终点";
            return;
        }
        if (place.id.equals(startPlaceId)) {
            startPlaceId = null;
            endPlaceId = null;
            selectedPlanName = null;
            plannedRoutes.clear();
            message = "已取消起点";
            return;
        }
        endPlaceId = place.id;
        selectedPlanName = null;
        plannedRoutes.clear();
        message = "正在计算路线…";
        Networking.sendToServer(new RoadDashboardActionPacket(
                RoadDashboardActionPacket.PLAN_ROUTE, null, "", 0,
                0, 0, 0, 0, 0, false, 4, 0,
                startPlaceId, endPlaceId));
    }

    @Override
    public boolean mouseDragged(double mouseX, double mouseY, int button, double dragX, double dragY) {
        if (panning) {
            cameraX -= (mouseX - lastPanX) / scale;
            cameraZ -= (mouseY - lastPanY) / scale;
            lastPanX = mouseX;
            lastPanY = mouseY;
            return true;
        }
        if (dragging) {
            dragEndX = screenToWorldX(mouseX);
            dragEndZ = screenToWorldZ(mouseY);
            return true;
        }
        return super.mouseDragged(mouseX, mouseY, button, dragX, dragY);
    }

    @Override
    public boolean mouseReleased(double mouseX, double mouseY, int button) {
        if (panning && (button == 1 || button == 2)) {
            panning = false;
            return true;
        }
        if (dragging && button == 0) {
            dragging = false;
            createRoadFromSelection();
            return true;
        }
        return super.mouseReleased(mouseX, mouseY, button);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double delta) {
        if (vehiclePanelW > 0 && mouseX >= vehiclePanelX
                && mouseX <= vehiclePanelX + vehiclePanelW
                && mouseY >= vehiclePanelY
                && mouseY <= vehiclePanelY + vehiclePanelH) {
            int maxScroll = Math.max(0, nearbyVehicles.size() - vehicleVisibleRows);
            if (delta != 0) {
                vehicleScroll = (int) clamp(vehicleScroll - Math.signum(delta),
                        0, maxScroll);
            }
            return true;
        }
        if (isInMap(mouseX, mouseY) && delta != 0) {
            double worldX = screenToWorldX(mouseX);
            double worldZ = screenToWorldZ(mouseY);
            double factor = delta > 0 ? 1.2 : 1.0 / 1.2;
            scale = clamp(scale * factor, 0.5, 16.0);
            cameraX = worldX - (mouseX - mapCenterX()) / scale;
            cameraZ = worldZ - (mouseY - mapCenterY()) / scale;
            return true;
        }
        return super.mouseScrolled(mouseX, mouseY, delta);
    }

    private void centerOnPlayer() {
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.player == null) return;
        cameraX = minecraft.player.getX();
        cameraZ = minecraft.player.getZ();
        scale = 3.0;
    }

    private void selectRoadAt(double worldX, double worldZ) {
        closeLaneEditor();
        selectedRoadId = null;
        for (int i = roads.size() - 1; i >= 0; i--) {
            RoadDashboardDataPacket.RoadInfo road = roads.get(i);
            if (road.contains(worldX, worldZ, 0.25)) {
                selectedRoadId = road.id;
                break;
            }
        }
        applySelectedToFields();
    }

    private void createRoadFromSelection() {
        double minX = Math.floor(Math.min(dragStartX, dragEndX));
        double maxX = Math.ceil(Math.max(dragStartX, dragEndX));
        double minZ = Math.floor(Math.min(dragStartZ, dragEndZ));
        double maxZ = Math.ceil(Math.max(dragStartZ, dragEndZ));
        if (maxX - minX < 1.0 || maxZ - minZ < 1.0) return;

        String name = nameBox == null ? "" : nameBox.getValue().trim();
        int color = colorBox == null ? -1 : parseColor(colorBox.getValue());
        double laneWidth = parseDouble(laneWidthBox == null ? "4" : laneWidthBox.getValue(), 4.0);
        double median = parseDouble(medianBox == null ? "0" : medianBox.getValue(), 0.0);
        int y = Minecraft.getInstance().player == null
                ? 0 : Minecraft.getInstance().player.getBlockY();

        Networking.sendToServer(new RoadDashboardActionPacket(
                RoadDashboardActionPacket.CREATE, null, name, color,
                minX, minZ, maxX, maxZ, y, oneWay, laneWidth, median));
        drawMode = false;
        if (colorBox != null) colorBox.setValue("");
    }

    private void saveSelectedRoad() {
        RoadDashboardDataPacket.RoadInfo road = selectedRoad();
        if (road == null) return;
        int color = colorBox == null ? selectedColor : parseColor(colorBox.getValue());
        if (color < 0) {
            message = "颜色格式应为 #RRGGBB";
            return;
        }
        String name = nameBox == null ? road.name : nameBox.getValue().trim();
        double laneWidth = parseDouble(laneWidthBox == null ? "4" : laneWidthBox.getValue(), road.laneWidth);
        double median = parseDouble(medianBox == null ? "0" : medianBox.getValue(), road.medianWidth);
        Networking.sendToServer(new RoadDashboardActionPacket(
                RoadDashboardActionPacket.UPDATE, road.id, name, color,
                road.minX, road.minZ, road.maxX, road.maxZ, road.y,
                oneWay, laneWidth, median));
    }

    private void deleteSelectedRoad() {
        RoadDashboardDataPacket.RoadInfo road = selectedRoad();
        if (road == null) return;
        Networking.sendToServer(new RoadDashboardActionPacket(
                RoadDashboardActionPacket.DELETE, road.id, "", 0,
                road.minX, road.minZ, road.maxX, road.maxZ, road.y,
                road.oneWay, road.laneWidth, road.medianWidth));
        selectedRoadId = null;
    }


    private boolean isInMap(double mouseX, double mouseY) {
        return mouseX >= MAP_LEFT && mouseX <= width - MAP_RIGHT_MARGIN
                && mouseY >= MAP_TOP && mouseY <= height - MAP_BOTTOM_MARGIN;
    }

    private int mapCenterX() {
        return (MAP_LEFT + width - MAP_RIGHT_MARGIN) / 2;
    }

    private int mapCenterY() {
        return (MAP_TOP + height - MAP_BOTTOM_MARGIN) / 2;
    }

    private int worldToScreenX(double worldX) {
        return (int) Math.round(mapCenterX() + (worldX - cameraX) * scale);
    }

    private int worldToScreenZ(double worldZ) {
        return (int) Math.round(mapCenterY() + (worldZ - cameraZ) * scale);
    }

    private double screenToWorldX(double screenX) {
        return cameraX + (screenX - mapCenterX()) / scale;
    }

    private double screenToWorldZ(double screenY) {
        return cameraZ + (screenY - mapCenterY()) / scale;
    }

    private static double parseDouble(String text, double fallback) {
        try {
            return Double.parseDouble(text.trim());
        } catch (Exception ignored) {
            return fallback;
        }
    }

    private static String hexColor(int color) {
        return String.format("#%06X", color & 0xFFFFFF);
    }

    private static int parseColor(String text) {
        if (text == null) return -1;
        String value = text.trim();
        if (value.startsWith("#")) value = value.substring(1);
        if (value.length() != 6) return -1;
        for (int i = 0; i < value.length(); i++) {
            if (Character.digit(value.charAt(i), 16) < 0) return -1;
        }
        return Integer.parseInt(value, 16) & 0xFFFFFF;
    }

    private static double clamp(double value, double min, double max) {
        return Math.max(min, Math.min(max, value));
    }

    @Override
    public void removed() {
        terrainMap.close();
        super.removed();
    }

    @Override
    public void onClose() {
        terrainMap.close();
        super.onClose();
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }
    /** 悬浮在地图上的半透明按钮，不使用原版灰色按钮贴图。 */
    private static class GlassButton extends Button {
        private boolean selected;

        protected GlassButton(int x, int y, int w, int h, Component message,
                              Button.OnPress onPress) {
            super(x, y, w, h, message, onPress, Button.DEFAULT_NARRATION);
        }

        void setSelected(boolean selected) {
            this.selected = selected;
        }

        @Override
        protected void renderWidget(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
            int x = getX();
            int y = getY();
            int w = getWidth();
            int h = getHeight();
            boolean hovered = isMouseOver(mouseX, mouseY);
            int fill;
            if (!active) {
                fill = 0x55FFFFFF;
            } else if (selected) {
                fill = hovered ? 0xE6DBEAFE : 0xCCE0F2FE;
            } else {
                fill = hovered ? 0xD9FFFFFF : 0xA6FFFFFF;
            }
            graphics.fill(x + 1, y, x + w - 1, y + h, fill);
            graphics.fill(x, y + 1, x + 1, y + h - 1, fill);
            graphics.fill(x + w - 1, y + 1, x + w, y + h - 1, fill);
            int border = selected ? 0xAA2563EB : 0x550F172A;
            graphics.fill(x + 1, y, x + w - 1, y + 1, border);
            graphics.fill(x + 1, y + h - 1, x + w - 1, y + h, border);
            graphics.fill(x, y + 1, x + 1, y + h - 1, border);
            graphics.fill(x + w - 1, y + 1, x + w, y + h - 1, border);
            int text = !active ? 0xFF94A3B8 : selected ? 0xFF1D4ED8 : 0xFF0F172A;
            graphics.drawCenteredString(Minecraft.getInstance().font, getMessage(),
                    x + w / 2, y + (h - 8) / 2, text);
        }
    }
}
