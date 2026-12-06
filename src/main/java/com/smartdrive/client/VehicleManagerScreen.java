package com.smartdrive.client;

import com.smartdrive.net.Networking;
import com.smartdrive.net.RoadDashboardActionPacket;
import com.smartdrive.route.VehicleRouteState;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * 车辆列表 GUI：
 * - 左侧选择车辆
 * - 右侧选择路线
 * - 绑定 / 启动 / 停止 / 显示路线
 */
public class VehicleManagerScreen extends Screen {

    private static final int LIST_X = 16;
    private static final int LIST_Y = 56;
    private static final int LIST_W = 190;
    private static final int LIST_H = 180;
    private static final int ROW_H = 18;
    private static final int ROUTE_X = 222;
    private static final int MAX_ROWS = 9;
    private static final int COLOR_ROW_OFFSET = 76;
    private static final int SWATCH_X = 140;
    private static final int SWATCH_SIZE = 18;
    private static final int SWATCH_GAP = 2;
    private static final int[] PALETTE = {
            0xFFFFFF, 0x000000, 0xFF5555, 0xFF8800, 0xFFFF55,
            0x55FF55, 0x55FFFF, 0x5599FF, 0xAA55FF, 0xFF55FF
    };

    private List<Networking.VehicleEntry> vehicles = new ArrayList<>();
    private List<String> routes = new ArrayList<>();
    private List<Integer> routeColors = new ArrayList<>();
    private String selectedRoute;
    private String message;

    private UUID selectedVehicleId;
    private int selectedRouteIndex = -1;
    private int vehicleScroll = 0;
    private int routeScroll = 0;
    private int selectedColor = 0xFFFFFF;
    private boolean colorExplicit = false;

    private Button bindButton;
    private Button unbindButton;
    private Button startButton;
    private Button continueButton;
    private Button stopButton;
    private Button showButton;
    private Button startAllButton;
    private Button createRouteButton;
    private Button editRouteButton;
    private Button deleteRouteButton;
    private Button applyColorButton;
    private EditBox routeNameBox;
    private EditBox colorBox;

    public VehicleManagerScreen(Networking.VehicleManagerDataPacket packet) {
        super(Component.literal("SmartDrive 车辆管理"));
        updateData(packet);
    }

    public void updateData(Networking.VehicleManagerDataPacket packet) {
        vehicles = new ArrayList<>(packet.vehicles);
        routes = new ArrayList<>(packet.routes);
        routeColors = new ArrayList<>(packet.routeColors);
        while (routeColors.size() < routes.size()) {
            routeColors.add(0xFFFFFF);
        }
        selectedRoute = packet.selectedRoute;
        message = packet.message;

        if (selectedVehicleId == null && !vehicles.isEmpty()) {
            selectedVehicleId = vehicles.get(0).vehicleId;
        } else if (selectedVehicleId != null
                && vehicles.stream().noneMatch(entry -> selectedVehicleId.equals(entry.vehicleId))) {
            selectedVehicleId = vehicles.isEmpty() ? null : vehicles.get(0).vehicleId;
        }

        selectedRouteIndex = selectedRoute == null ? -1 : routes.indexOf(selectedRoute);
        if (selectedRouteIndex < 0 && !routes.isEmpty()) {
            selectedRouteIndex = 0;
        }
        selectedColor = routeColor(selectedRouteIndex);
        colorExplicit = false;
        if (colorBox != null) {
            colorBox.setValue(hexColor(selectedColor));
        }
        vehicleScroll = clamp(vehicleScroll, 0, Math.max(0, vehicles.size() - MAX_ROWS));
        routeScroll = clamp(routeScroll, 0, Math.max(0, routes.size() - MAX_ROWS));
    }

    @Override
    protected void init() {
        addRenderableWidget(Button.builder(Component.literal("路网"),
                button -> Networking.sendToServer(RoadDashboardActionPacket.openDashboard()))
                .bounds(width - 56, 8, 56, 20).build());

        int colorY = height - COLOR_ROW_OFFSET;
        colorBox = new EditBox(font, 52, colorY, 80, 18, Component.literal("#RRGGBB"));
        colorBox.setMaxLength(7);
        colorBox.setHint(Component.literal("#RRGGBB"));
        colorBox.setValue(hexColor(selectedColor));
        addRenderableWidget(colorBox);
        applyColorButton = addRenderableWidget(Button.builder(Component.literal("应用颜色"),
                button -> applyRouteColor())
                .bounds(344, colorY, 80, 20).build());

        int routeY = height - 52;
        routeNameBox = new EditBox(font, 16, routeY, 150, 18, Component.literal("新路线名"));
        routeNameBox.setMaxLength(32);
        routeNameBox.setHint(Component.literal("输入新路线名"));
        addRenderableWidget(routeNameBox);

        createRouteButton = addRenderableWidget(Button.builder(Component.literal("新建路线"),
                button -> createRoute())
                .bounds(172, routeY, 80, 20).build());
        editRouteButton = addRenderableWidget(Button.builder(Component.literal("编辑路线"),
                button -> editSelectedRoute())
                .bounds(258, routeY, 80, 20).build());
        deleteRouteButton = addRenderableWidget(Button.builder(Component.literal("删除路线"),
                button -> deleteSelectedRoute())
                .bounds(Math.max(340, width - 86), 36, 70, 18).build());
        startAllButton = addRenderableWidget(Button.builder(Component.literal("一键启动"),
                button -> sendAction(Networking.VehicleManagerActionPacket.START_ALL))
                .bounds(344, routeY, 88, 20).build());

        int y = height - 28;
        bindButton = addRenderableWidget(Button.builder(Component.literal("绑定"),
                button -> sendAction(Networking.VehicleManagerActionPacket.BIND))
                .bounds(16, y, 48, 20).build());
        startButton = addRenderableWidget(Button.builder(Component.literal("启动"),
                button -> sendAction(Networking.VehicleManagerActionPacket.START))
                .bounds(68, y, 48, 20).build());
        continueButton = addRenderableWidget(Button.builder(Component.literal("继续"),
                button -> sendAction(Networking.VehicleManagerActionPacket.CONTINUE))
                .bounds(120, y, 48, 20).build());
        stopButton = addRenderableWidget(Button.builder(Component.literal("停止"),
                button -> sendAction(Networking.VehicleManagerActionPacket.STOP))
                .bounds(172, y, 48, 20).build());
        unbindButton = addRenderableWidget(Button.builder(Component.literal("解绑"),
                button -> sendAction(Networking.VehicleManagerActionPacket.UNBIND))
                .bounds(224, y, 48, 20).build());
        showButton = addRenderableWidget(Button.builder(Component.literal("显示路线"),
                button -> sendAction(Networking.VehicleManagerActionPacket.SHOW_ROUTE))
                .bounds(276, y, 70, 20).build());
        addRenderableWidget(Button.builder(Component.literal("刷新"),
                button -> sendAction(Networking.VehicleManagerActionPacket.REFRESH))
                .bounds(350, y, 48, 20).build());
        addRenderableWidget(Button.builder(Component.literal("关闭"),
                button -> onClose())
                .bounds(width - 56, y, 56, 20).build());
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        super.render(graphics, mouseX, mouseY, partialTick);
        graphics.drawCenteredString(font, title, width / 2, 12, 0xFFFFFF);

        graphics.drawString(font, "车辆", LIST_X, 42, 0xAAAAAA);
        graphics.drawString(font, "路线", ROUTE_X, 42, 0xAAAAAA);
        graphics.fill(LIST_X, LIST_Y, LIST_X + LIST_W, LIST_Y + LIST_H, 0x80000000);
        graphics.fill(ROUTE_X, LIST_Y, width - 16, LIST_Y + LIST_H, 0x80000000);

        int selectedIndex = selectedVehicleIndex();
        for (int row = 0; row < MAX_ROWS; row++) {
            int index = vehicleScroll + row;
            if (index >= vehicles.size()) break;
            Networking.VehicleEntry entry = vehicles.get(index);
            int y = LIST_Y + row * ROW_H;
            if (index == selectedIndex) {
                graphics.fill(LIST_X + 1, y, LIST_X + LIST_W - 1, y + ROW_H - 1, 0x8040A0FF);
            }
            String status = VehicleRouteState.statusLabel(entry.status);
            String route = entry.boundRoute == null ? "未绑定"
                    : entry.boundRoute + (entry.direction == VehicleRouteState.DIRECTION_REVERSE ? " ←" : " →");
            String text = entry.shortId + " " + String.format("%.0fm", entry.distance)
                    + " " + status + " " + route;
            graphics.drawString(font, text, LIST_X + 4, y + 5, statusColor(entry.status));
        }

        for (int row = 0; row < MAX_ROWS; row++) {
            int index = routeScroll + row;
            if (index >= routes.size()) break;
            String route = routes.get(index);
            int y = LIST_Y + row * ROW_H;
            if (index == selectedRouteIndex) {
                graphics.fill(ROUTE_X + 1, y, width - 17, y + ROW_H - 1, 0x8040A0FF);
            }
            int swatchX = ROUTE_X + 4;
            graphics.fill(swatchX - 1, y + 4, swatchX + 11, y + 14, 0xFF888888);
            graphics.fill(swatchX, y + 5, swatchX + 10, y + 13, 0xFF000000 | routeColor(index));
            String prefix = route.equals(selectedRoute) ? "● " : "  ";
            graphics.drawString(font, prefix + route, ROUTE_X + 18, y + 5, 0xFFFFFF);
        }

        int colorY = height - COLOR_ROW_OFFSET;
        graphics.drawString(font, "颜色", 16, colorY + 5, 0xAAAAAA);
        for (int i = 0; i < PALETTE.length; i++) {
            int sx = SWATCH_X + i * (SWATCH_SIZE + SWATCH_GAP);
            graphics.fill(sx - 1, colorY - 1, sx + SWATCH_SIZE + 1, colorY + SWATCH_SIZE + 1, 0xFF888888);
            graphics.fill(sx, colorY, sx + SWATCH_SIZE, colorY + SWATCH_SIZE, 0xFF000000 | PALETTE[i]);
            if ((selectedColor & 0xFFFFFF) == PALETTE[i]) {
                graphics.fill(sx - 2, colorY - 2, sx + SWATCH_SIZE + 2, colorY - 1, 0xFFFFFFFF);
                graphics.fill(sx - 2, colorY + SWATCH_SIZE + 1, sx + SWATCH_SIZE + 2, colorY + SWATCH_SIZE + 2, 0xFFFFFFFF);
                graphics.fill(sx - 2, colorY - 1, sx - 1, colorY + SWATCH_SIZE + 1, 0xFFFFFFFF);
                graphics.fill(sx + SWATCH_SIZE + 1, colorY - 1, sx + SWATCH_SIZE + 2, colorY + SWATCH_SIZE + 1, 0xFFFFFFFF);
            }
        }

        if (message != null && !message.isEmpty()) {
            graphics.drawString(font, message, LIST_X, LIST_Y + LIST_H + 8, 0xFFFF80);
        }
        graphics.drawString(font, "一键启动：启动/继续未完成车辆；已完成车辆不会自动返程", LIST_X,
                LIST_Y + LIST_H + 24, 0xAAAAAA);
        graphics.drawString(font, "启动=切入最近路线点；继续=从保存进度继续；换路线需先解绑", LIST_X,
                LIST_Y + LIST_H + 36, 0xAAAAAA);
    }

    @Override
    public void tick() {
        super.tick();
        boolean hasVehicle = selectedVehicleIndex() >= 0;
        boolean hasRoute = selectedRouteIndex >= 0 && selectedRouteIndex < routes.size();
        if (bindButton != null) bindButton.active = hasVehicle && hasRoute;
        if (startButton != null) startButton.active = hasVehicle && hasRoute;
        if (continueButton != null) continueButton.active = hasVehicle && hasRoute;
        if (stopButton != null) stopButton.active = hasVehicle;
        if (unbindButton != null) {
            Networking.VehicleEntry selected = selectedVehicle();
            unbindButton.active = hasVehicle && selected != null && selected.boundRoute != null;
        }
        if (showButton != null) showButton.active = hasRoute;
        if (startAllButton != null) startAllButton.active = true;
        if (applyColorButton != null) applyColorButton.active = hasRoute;
        if (createRouteButton != null) {
            createRouteButton.active = routeNameBox != null
                    && !routeNameBox.getValue().trim().isEmpty();
        }
        if (editRouteButton != null) editRouteButton.active = hasRoute;
        if (deleteRouteButton != null) deleteRouteButton.active = hasRoute;
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        int colorY = height - COLOR_ROW_OFFSET;
        if (button == 0 && mouseY >= colorY && mouseY < colorY + SWATCH_SIZE) {
            for (int i = 0; i < PALETTE.length; i++) {
                int sx = SWATCH_X + i * (SWATCH_SIZE + SWATCH_GAP);
                if (mouseX >= sx && mouseX < sx + SWATCH_SIZE) {
                    selectedColor = PALETTE[i];
                    colorExplicit = true;
                    if (colorBox != null) colorBox.setValue(hexColor(selectedColor));
                    return true;
                }
            }
        }
        if (button == 0 && mouseY >= LIST_Y && mouseY < LIST_Y + LIST_H) {
            int row = (int) ((mouseY - LIST_Y) / ROW_H);
            if (mouseX >= LIST_X && mouseX < LIST_X + LIST_W) {
                int index = vehicleScroll + row;
                if (index >= 0 && index < vehicles.size()) {
                    selectedVehicleId = vehicles.get(index).vehicleId;
                    return true;
                }
            }
            if (mouseX >= ROUTE_X && mouseX < width - 16) {
                int index = routeScroll + row;
                if (index >= 0 && index < routes.size()) {
                    selectedRouteIndex = index;
                    selectedRoute = routes.get(index);
                    selectedColor = routeColor(index);
                    colorExplicit = false;
                    if (colorBox != null) colorBox.setValue(hexColor(selectedColor));
                    // 立即让服务端切换当前路线，记录仪随后直接作用于这条路线。
                    sendAction(Networking.VehicleManagerActionPacket.SELECT_ROUTE);
                    return true;
                }
            }
        }
        return super.mouseClicked(mouseX, mouseY, button);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double delta) {
        if (mouseX >= LIST_X && mouseX < LIST_X + LIST_W) {
            vehicleScroll = clamp(vehicleScroll - (int) Math.signum(delta),
                    0, Math.max(0, vehicles.size() - MAX_ROWS));
            return true;
        }
        if (mouseX >= ROUTE_X && mouseX < width - 16) {
            routeScroll = clamp(routeScroll - (int) Math.signum(delta),
                    0, Math.max(0, routes.size() - MAX_ROWS));
            return true;
        }
        return super.mouseScrolled(mouseX, mouseY, delta);
    }

    private void sendAction(int action) {
        Networking.VehicleEntry entry = selectedVehicle();
        UUID vehicleId = entry == null ? null : entry.vehicleId;
        String route = selectedRouteIndex >= 0 && selectedRouteIndex < routes.size()
                ? routes.get(selectedRouteIndex) : null;
        Networking.sendToServer(new Networking.VehicleManagerActionPacket(action, vehicleId, route));
    }

    /** 从输入框创建路线，并把它设为当前路线。 */
    private void createRoute() {
        if (routeNameBox == null) return;
        String name = routeNameBox.getValue().trim();
        if (name.isEmpty()) return;
        Networking.sendToServer(new Networking.VehicleManagerActionPacket(
                Networking.VehicleManagerActionPacket.CREATE_ROUTE, null, name,
                colorExplicit ? selectedColor : -1));
        routeNameBox.setValue("");
        colorExplicit = false;
    }

    private void deleteSelectedRoute() {
        if (selectedRouteIndex < 0 || selectedRouteIndex >= routes.size()) return;
        Networking.sendToServer(new Networking.VehicleManagerActionPacket(
                Networking.VehicleManagerActionPacket.DELETE_ROUTE,
                null, routes.get(selectedRouteIndex)));
    }

    /** 选中当前路线并关闭界面，之后用路线记录仪增删路径点。 */
    private void editSelectedRoute() {
        if (selectedRouteIndex < 0 || selectedRouteIndex >= routes.size()) return;
        String name = routes.get(selectedRouteIndex);
        sendAction(Networking.VehicleManagerActionPacket.SELECT_ROUTE);
        onClose();
        if (minecraft != null && minecraft.player != null) {
            minecraft.player.displayClientMessage(Component.literal(
                    "已进入路线编辑：\"" + name
                            + "\"；手持路线记录仪右键方块添加点，潜行右键删除最后一个点"), false);
        }
    }

    private Networking.VehicleEntry selectedVehicle() {
        int index = selectedVehicleIndex();
        return index >= 0 ? vehicles.get(index) : null;
    }

    private int selectedVehicleIndex() {
        if (selectedVehicleId == null) return -1;
        for (int i = 0; i < vehicles.size(); i++) {
            if (selectedVehicleId.equals(vehicles.get(i).vehicleId)) {
                return i;
            }
        }
        return -1;
    }

    private void applyRouteColor() {
        if (selectedRouteIndex < 0 || selectedRouteIndex >= routes.size() || colorBox == null) {
            return;
        }
        int color = parseColor(colorBox.getValue());
        if (color < 0) {
            message = "颜色格式应为 #RRGGBB";
            return;
        }
        selectedColor = color;
        colorExplicit = true;
        colorBox.setValue(hexColor(color));
        Networking.sendToServer(new Networking.VehicleManagerActionPacket(
                Networking.VehicleManagerActionPacket.SET_ROUTE_COLOR,
                null, routes.get(selectedRouteIndex), color));
    }

    private int routeColor(int index) {
        if (index < 0 || index >= routeColors.size()) return 0xFFFFFF;
        Integer color = routeColors.get(index);
        return color == null ? 0xFFFFFF : color & 0xFFFFFF;
    }

    private static int statusColor(int status) {
        return switch (status) {
            case 1 -> 0xFFFF55; // 行驶中 黄
            case 2 -> 0x55FF55; // 已完成 绿
            case 3 -> 0xFF5555; // 异常 红
            default -> 0xFFFFFF; // 未开始 白
        };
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

    private static int clamp(int value, int min, int max) {
        return Math.max(min, Math.min(max, value));
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }
}


