package com.smartdrive.road;

import com.smartdrive.SmartDriveCommands;
import com.smartdrive.net.Networking;
import com.smartdrive.net.RoadDashboardActionPacket;
import com.smartdrive.net.RoadDashboardDataPacket;
import com.smartdrive.route.Route;
import com.smartdrive.route.RouteNode;
import com.smartdrive.route.RouteSavedData;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** 路网地图的服务端入口与编辑操作。 */
public final class RoadDashboardService {

    private record PlanSelection(UUID startPlaceId, UUID endPlaceId) {
    }

    private static final Map<UUID, PlanSelection> PLANS = new HashMap<>();
    private static final Map<UUID, List<String>> PLAN_ROUTES = new HashMap<>();
    private static final int[] PLAN_COLORS = {0x2563EB, 0xEA580C, 0x16A34A};

    private RoadDashboardService() {
    }

    public static RoadNetworkSavedData data(ServerLevel level) {
        return level.getDataStorage().computeIfAbsent(
                RoadNetworkSavedData::load, RoadNetworkSavedData::new,
                RoadNetworkSavedData.dataName());
    }

    public static void open(ServerPlayer player) {
        sendData(player, null, null, true);
    }

    public static void sendData(ServerPlayer player, String message,
                                UUID selectedRoadId, boolean openScreen) {
        ServerLevel level = player.serverLevel();
        RoadNetworkSavedData data = data(level);
        List<RoadSegment> roads = data.allSorted();
        List<RoadIntersection> intersections = RoadNetworkEngine.intersections(roads);
        Set<UUID> connectedRoads = new HashSet<>();
        for (RoadIntersection intersection : intersections) {
            connectedRoads.addAll(intersection.roadIds);
        }
        List<RoadLanePreview> lanes = RoadNetworkEngine.lanes(roads, connectedRoads);
        List<RoadPlace> places = data.placesSorted();
        PlanSelection selection = PLANS.get(player.getUUID());
        UUID startPlaceId = selection == null ? null : selection.startPlaceId();
        UUID endPlaceId = selection == null ? null : selection.endPlaceId();
        List<RoadDashboardDataPacket.RouteInfo> routeInfos =
                plannedRouteInfos(level, player.getUUID());
        Networking.sendToPlayer(player, RoadDashboardDataPacket.from(
                roads, lanes, intersections, places, routeInfos,
                SmartDriveCommands.nearbyVehicles(player),
                selectedRoadId, startPlaceId, endPlaceId, message, openScreen));
    }

    public static void handle(ServerPlayer player, RoadDashboardActionPacket packet) {
        ServerLevel level = player.serverLevel();
        RoadNetworkSavedData data = data(level);

        switch (packet.action) {
            case RoadDashboardActionPacket.REQUEST -> {
                sendData(player, null, packet.roadId, false);
            }
            case RoadDashboardActionPacket.OPEN_VEHICLE_MANAGER -> {
                SmartDriveCommands.sendVehicleManagerData(player, true,
                        "从路网仪表盘进入车辆管理；点“路网”返回地图");
            }
            case RoadDashboardActionPacket.OPEN_DASHBOARD -> {
                open(player);
            }
            case RoadDashboardActionPacket.CREATE -> {
                double minX = Math.min(packet.minX, packet.maxX);
                double maxX = Math.max(packet.minX, packet.maxX);
                double minZ = Math.min(packet.minZ, packet.maxZ);
                double maxZ = Math.max(packet.minZ, packet.maxZ);
                if (maxX - minX < 1.0 || maxZ - minZ < 1.0) {
                    sendData(player, "道路框选太小，至少需要 1×1 格", packet.roadId, false);
                    return;
                }
                String name = packet.name == null || packet.name.isBlank()
                        ? "道路 " + (data.all().size() + 1) : packet.name.trim();
                int color = packet.color < 0 ? com.smartdrive.route.Route.randomColor() : packet.color;
                double laneWidth = clamp(packet.laneWidth, 1.5, Math.max(1.5, Math.min(maxX - minX, maxZ - minZ)));
                double median = clamp(packet.medianWidth, 0.0,
                        Math.max(0.0, Math.min(maxX - minX, maxZ - minZ) - 1.0));
                RoadSegment road = new RoadSegment(UUID.randomUUID(), name, color,
                        minX, minZ, maxX, maxZ, packet.y,
                        packet.oneWay, laneWidth, median);
                data.put(road);
                sendData(player, "已创建道路 \"" + road.name() + "\"", road.id(), false);
            }
            case RoadDashboardActionPacket.UPDATE -> {
                RoadSegment road = data.get(packet.roadId);
                if (road == null) {
                    sendData(player, "道路不存在", null, false);
                    return;
                }
                road.setBounds(packet.minX, packet.minZ, packet.maxX, packet.maxZ);
                road.setName(packet.name);
                road.setColor(packet.color);
                road.setOneWay(packet.oneWay);
                road.setLaneWidth(packet.laneWidth);
                road.setMedianWidth(packet.medianWidth);
                data.put(road);
                clearPlan(player);
                sendData(player, "已保存道路 \"" + road.name() + "\"", road.id(), false);
            }
            case RoadDashboardActionPacket.DELETE -> {
                RoadSegment road = data.get(packet.roadId);
                if (road == null) {
                    sendData(player, "道路不存在", null, false);
                    return;
                }
                data.remove(road.id());
                clearPlan(player);
                sendData(player, "已删除道路 \"" + road.name() + "\"", null, false);
            }
            case RoadDashboardActionPacket.CREATE_PLACE -> {
                List<RoadLanePreview> lanes = allLanes(data);
                RoadLanePreview nearest = nearestLane(lanes, packet.minX, packet.minZ);
                if (nearest == null) {
                    sendData(player, "附近没有道路，请先把地点放在车道 24 格内", packet.roadId, false);
                    return;
                }
                double[] snapped = closestPointOnLane(nearest, packet.minX, packet.minZ);
                RoadSegment road = data.get(nearest.roadId);
                if (road == null) {
                    sendData(player, "地点所在道路不存在", packet.roadId, false);
                    return;
                }
                String name = road.name() + " 地点 " + (data.placesSorted().size() + 1);
                RoadPlace place = new RoadPlace(UUID.randomUUID(), name, road.id(),
                        snapped[0], snapped[1], road.y() + 1,
                        nearest.direction, nearest.laneIndex);
                data.putPlace(place);
                sendData(player, "已添加 \"" + place.name() + "\"（吸附到 " + road.name() + "）",
                        packet.roadId, false);
            }
            case RoadDashboardActionPacket.DELETE_PLACE -> {
                RoadPlace place = data.getPlace(packet.roadId);
                if (place == null) {
                    sendData(player, "地点不存在", packet.roadId, false);
                    return;
                }
                clearPlan(player);
                data.removePlace(place.id());
                sendData(player, "已删除地点 \"" + place.name() + "\"", packet.roadId, false);
            }
            case RoadDashboardActionPacket.PLAN_ROUTE -> {
                RoadPlace start = data.getPlace(packet.startPlaceId);
                RoadPlace end = data.getPlace(packet.endPlaceId);
                if (start == null || end == null) {
                    sendData(player, "请先放置起点和终点", packet.roadId, false);
                    return;
                }
                if (start.id().equals(end.id())) {
                    sendData(player, "起点和终点不能是同一个地点", packet.roadId, false);
                    return;
                }
                List<RoadRoutePlanner.Plan> forwardPlans =
                        RoadRoutePlanner.plan(data.all(), start, end, 3);
                if (forwardPlans.isEmpty()) {
                    clearPlan(player);
                    sendData(player, "没有找到正向连通路线，请检查道路是否交叉/相接",
                            packet.roadId, false);
                    return;
                }

                // 反向路线必须按 B→A 重新规划，使用对向车道；
                // 不能把正向路线点列表倒序，否则会逆行并绕过路口。
                RoadPlace reverseStart = directedPlace(data, end);
                RoadPlace reverseEnd = directedPlace(data, start);
                List<RoadRoutePlanner.Plan> reversePlans = reverseStart == null || reverseEnd == null
                        ? List.of()
                        : RoadRoutePlanner.plan(data.all(), reverseStart, reverseEnd, 3);

                String forwardPrefix = "路网 " + start.name() + "→" + end.name();
                String reversePrefix = "路网 " + end.name() + "→" + start.name();
                List<String> forwardNames = savePlannedRoutes(level, forwardPrefix, forwardPlans);
                List<String> reverseNames = savePlannedRoutes(level, reversePrefix, reversePlans);
                linkDirectionRoutes(level, forwardNames, reverseNames);

                List<String> routeNames = new ArrayList<>(forwardNames);
                routeNames.addAll(reverseNames);
                PLANS.put(player.getUUID(), new PlanSelection(start.id(), end.id()));
                PLAN_ROUTES.put(player.getUUID(), routeNames);
                String directionText = reverseNames.isEmpty()
                        ? "（未找到反向车道，本次只能单向行驶）" : "";
                sendData(player, "已生成 " + forwardNames.size() + " 条正向"
                                + (reverseNames.isEmpty() ? "" : "、" + reverseNames.size() + " 条反向")
                                + "路线" + directionText + "；旧路线请删除后重新绑定",
                        packet.roadId, false);
            }
            case RoadDashboardActionPacket.BIND_ROUTE -> {
                String message = SmartDriveCommands.bindNearestVehicleToRoute(
                        player, packet.name);
                sendData(player, message, packet.roadId, false);
            }
            case RoadDashboardActionPacket.BIND_VEHICLE -> {
                String message = SmartDriveCommands.bindVehicleToRoute(
                        player, packet.roadId, packet.name);
                sendData(player, message, packet.roadId, false);
            }
            case RoadDashboardActionPacket.START_VEHICLE -> {
                String message = SmartDriveCommands.startVehicleFromDashboard(
                        player, packet.roadId, false);
                sendData(player, message, packet.roadId, false);
            }
            case RoadDashboardActionPacket.CONTINUE_VEHICLE -> {
                String message = SmartDriveCommands.startVehicleFromDashboard(
                        player, packet.roadId, true);
                sendData(player, message, packet.roadId, false);
            }
            case RoadDashboardActionPacket.BIND_RANDOM -> {
                List<String> names = PLAN_ROUTES.get(player.getUUID());
                if (names == null || names.isEmpty()) {
                    sendData(player, "请先生成路线", packet.roadId, false);
                    return;
                }
                String message = SmartDriveCommands.bindNearestVehicleToRoute(player, names);
                sendData(player, message, packet.roadId, false);
            }
            case RoadDashboardActionPacket.CLEAR_ROUTE -> {
                clearPlan(player);
                sendData(player, "已清除路线规划", packet.roadId, false);
            }
            case RoadDashboardActionPacket.FLIP_LANE_DIRECTION -> {
                RoadSegment road = data.get(packet.roadId);
                if (road == null) {
                    sendData(player, "道路不存在", packet.roadId, false);
                    return;
                }
                int side = packet.laneSide == 0 ? 1 : packet.laneSide;
                int autoDirection = road.oneWay() ? 1 : (side >= 0 ? 1 : -1);
                if (road.hasLaneDirectionOverride(side, packet.laneIndex)) {
                    road.clearLaneDirection(side, packet.laneIndex);
                } else {
                    road.setLaneDirection(side, packet.laneIndex, -autoDirection);
                }
                data.put(road);
                clearPlan(player);
                sendData(player, "已翻转该导向车道方向（再次 Ctrl+Shift+左键恢复自动）",
                        road.id(), false);
            }
            case RoadDashboardActionPacket.SET_LANE_MANEUVER -> {
                RoadSegment road = data.get(packet.roadId);
                if (road == null) {
                    sendData(player, "道路不存在", packet.roadId, false);
                    return;
                }
                int side = packet.laneSide == 0 ? 1 : packet.laneSide;
                int mask = Math.max(0, Math.min(15, packet.color));
                if (mask == 0) {
                    road.clearManeuvers(packet.laneDirection, packet.laneIndex);
                } else {
                    road.setManeuvers(packet.laneDirection, packet.laneIndex, mask);
                }
                data.put(road);
                clearPlan(player);
                sendData(player, "已更新该导向车道的可通行转向", road.id(), false);
            }
            case RoadDashboardActionPacket.RESET_LANE -> {
                RoadSegment road = data.get(packet.roadId);
                if (road == null) {
                    sendData(player, "道路不存在", packet.roadId, false);
                    return;
                }
                int side = packet.laneSide == 0 ? 1 : packet.laneSide;
                road.clearLaneDirection(side, packet.laneIndex);
                road.clearManeuvers(packet.laneDirection, packet.laneIndex);
                data.put(road);
                clearPlan(player);
                sendData(player, "该导向车道已恢复自动方向与自动转向", road.id(), false);
            }
            case RoadDashboardActionPacket.CYCLE_LANE -> {
                RoadSegment road = data.get(packet.roadId);
                if (road == null) {
                    sendData(player, "道路不存在", packet.roadId, false);
                    return;
                }
                int auto = 0;
                for (RoadLanePreview lane : allLanes(data)) {
                    if (lane.roadId.equals(road.id())
                            && lane.direction == packet.laneDirection
                            && lane.laneIndex == packet.laneIndex) {
                        auto = lane.maneuvers;
                        break;
                    }
                }
                int current = road.hasManeuverOverride(packet.laneDirection, packet.laneIndex)
                        ? road.maneuvers(packet.laneDirection, packet.laneIndex, auto) : auto;
                int[] cycle = {
                        RoadLanePreview.STRAIGHT,
                        RoadLanePreview.STRAIGHT | RoadLanePreview.LEFT,
                        RoadLanePreview.STRAIGHT | RoadLanePreview.RIGHT,
                        RoadLanePreview.LEFT | RoadLanePreview.UTURN,
                        RoadLanePreview.RIGHT | RoadLanePreview.UTURN,
                        RoadLanePreview.STRAIGHT | RoadLanePreview.LEFT
                                | RoadLanePreview.RIGHT | RoadLanePreview.UTURN,
                        RoadLanePreview.UTURN,
                        0
                };
                int next = cycle[0];
                for (int i = 0; i < cycle.length; i++) {
                    if (cycle[i] == current) {
                        next = cycle[(i + 1) % cycle.length];
                        break;
                    }
                }
                if (next == 0) {
                    road.clearManeuvers(packet.laneDirection, packet.laneIndex);
                } else {
                    road.setManeuvers(packet.laneDirection, packet.laneIndex, next);
                }
                data.put(road);
                sendData(player, "车道转向已更新（再次 Shift+左键继续切换）",
                        road.id(), false);
            }
            default -> sendData(player, "未知路网操作", packet.roadId, false);
        }
    }

    private static List<RoadLanePreview> allLanes(RoadNetworkSavedData data) {
        List<RoadSegment> roads = data.allSorted();
        List<RoadIntersection> intersections = RoadNetworkEngine.intersections(roads);
        Set<UUID> connected = new HashSet<>();
        for (RoadIntersection intersection : intersections) {
            connected.addAll(intersection.roadIds);
        }
        return RoadNetworkEngine.lanes(roads, connected);
    }

    private static RoadLanePreview nearestLane(List<RoadLanePreview> lanes, double x, double z) {
        RoadLanePreview nearest = null;
        double best = 24.0 * 24.0;
        for (RoadLanePreview lane : lanes) {
            double[] point = closestPointOnLane(lane, x, z);
            double dx = point[0] - x;
            double dz = point[1] - z;
            double distance = dx * dx + dz * dz;
            if (distance < best) {
                best = distance;
                nearest = lane;
            }
        }
        return nearest;
    }

    private static double[] closestPointOnLane(RoadLanePreview lane, double x, double z) {
        double dx = lane.x2 - lane.x1;
        double dz = lane.z2 - lane.z1;
        double lengthSq = dx * dx + dz * dz;
        double t = lengthSq < 1.0e-6 ? 0.0
                : ((x - lane.x1) * dx + (z - lane.z1) * dz) / lengthSq;
        t = clamp(t, 0.0, 1.0);
        return new double[]{lane.x1 + dx * t, lane.z1 + dz * t};
    }

    private static RouteSavedData routeData(ServerLevel level) {
        return level.getDataStorage().computeIfAbsent(
                RouteSavedData::load, RouteSavedData::new, RouteSavedData.dataName());
    }

    /**
     * 把原地点转换为对向车道上的同位置地点。
     * 例如 B 原来吸附在西向车道，返程 B→A 必须从东向车道出发。
     */
    private static RoadPlace directedPlace(RoadNetworkSavedData data, RoadPlace place) {
        if (place == null || place.roadId() == null) return null;
        int direction = place.direction() == 0 ? 0 : -place.direction();
        RoadSegment road = data.get(place.roadId());
        if (road == null) return null;

        double x = place.x();
        double z = place.z();
        if (direction == 1 || direction == -1) {
            for (RoadLanePreview lane : allLanes(data)) {
                if (!lane.roadId.equals(place.roadId())
                        || lane.direction != direction
                        || lane.laneIndex != place.laneIndex()) {
                    continue;
                }
                if (road.longAxisX()) {
                    x = clamp(x, road.minX(), road.maxX());
                    z = lane.z1;
                } else {
                    z = clamp(z, road.minZ(), road.maxZ());
                    x = lane.x1;
                }
                break;
            }
        }
        return new RoadPlace(UUID.randomUUID(), place.name(), place.roadId(),
                x, z, place.y(), direction, place.laneIndex());
    }

    private static List<String> savePlannedRoutes(ServerLevel level, String prefix,
                                                   List<RoadRoutePlanner.Plan> plans) {
        RouteSavedData routeData = routeData(level);
        List<String> names = new ArrayList<>();
        if (plans == null) return names;
        for (int i = 0; i < plans.size(); i++) {
            String name = prefix + " #" + (i + 1);
            Route route = routeData.getOrCreate(name);
            route.clear();
            route.setLoop(false);
            route.setColor(PLAN_COLORS[i % PLAN_COLORS.length]);
            route.setReverseRouteName("");
            // v7：路口连接改为按交叉口矩形生成圆角曲线（v6 的 Bézier 会绕圈）。
            route.setPlannerVersion(7);
            for (RouteNode point : plans.get(i).points) {
                route.addNode(point);
            }
            routeData.save(route);
            names.add(name);
        }
        return names;
    }

    /** 正向/反向路线按编号配对，完成正向路线后自动切到真正重新规划的反向路线。 */
    private static void linkDirectionRoutes(ServerLevel level, List<String> forwardNames,
                                            List<String> reverseNames) {
        RouteSavedData routeData = routeData(level);
        int count = Math.min(forwardNames.size(), reverseNames.size());
        for (int i = 0; i < count; i++) {
            Route forward = routeData.get(forwardNames.get(i));
            Route reverse = routeData.get(reverseNames.get(i));
            if (forward == null || reverse == null) continue;
            forward.setReverseRouteName(reverseNames.get(i));
            reverse.setReverseRouteName(forwardNames.get(i));
            routeData.save(forward);
            routeData.save(reverse);
        }
    }

    private static List<RoadDashboardDataPacket.RouteInfo> plannedRouteInfos(
            ServerLevel level, UUID playerId) {
        List<String> names = PLAN_ROUTES.get(playerId);
        if (names == null || names.isEmpty()) return List.of();
        RouteSavedData routeData = routeData(level);
        List<RoadDashboardDataPacket.RouteInfo> result = new ArrayList<>();
        for (String name : names) {
            Route route = routeData.get(name);
            if (route == null || route.size() < 2) continue;
            List<RoadDashboardDataPacket.PointInfo> points = new ArrayList<>();
            int limit = Math.min(route.size(), 512);
            double length = 0.0;
            RouteNode previous = null;
            for (int i = 0; i < limit; i++) {
                RouteNode node = route.get(i);
                points.add(new RoadDashboardDataPacket.PointInfo(node.x, node.z));
                if (previous != null) {
                    length += Math.sqrt((node.x - previous.x) * (node.x - previous.x)
                            + (node.z - previous.z) * (node.z - previous.z));
                }
                previous = node;
            }
            result.add(new RoadDashboardDataPacket.RouteInfo(
                    name, route.color(), length, points));
        }
        return result;
    }

    private static void clearPlan(ServerPlayer player) {
        PLANS.remove(player.getUUID());
        PLAN_ROUTES.remove(player.getUUID());
    }

    private static double clamp(double value, double min, double max) {
        return Math.max(min, Math.min(max, value));
    }
}
