package com.smartdrive.road;

import com.mojang.logging.LogUtils;
import com.smartdrive.route.RouteNode;
import org.slf4j.Logger;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedList;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;
import java.util.Set;
import java.util.UUID;

/**
 * 路网路径搜索与路线生成。
 *
 * 方向约束版本：
 * - 道路按“道路 + 行驶方向”作为状态；
 * - 只有存在对应方向车道的道路才能进入；
 * - 支持在交叉口掉头；
 * - 交叉口连接严格按两条矩形道路的相交范围生成（圆角曲线/半圆掉头）。
 */
public final class RoadRoutePlanner {

    private static final Logger LOGGER = LogUtils.getLogger();

    public static final class Plan {
        public final List<RouteNode> points;
        public final List<UUID> roads;
        public final double length;

        private Plan(List<RouteNode> points, List<UUID> roads, double length) {
            this.points = points;
            this.roads = roads;
            this.length = length;
        }
    }

    private record RoadState(UUID roadId, int direction) {
    }

    private record QueueEntry(RoadState state, double cost) {
    }

    private static final class Connection {
        final RoadSegment other;
        final RoadIntersection intersection;

        Connection(RoadSegment other, RoadIntersection intersection) {
            this.other = other;
            this.intersection = intersection;
        }
    }

    private static final class Edge {
        final RoadState from;
        final RoadIntersection intersection;

        Edge(RoadState from, RoadIntersection intersection) {
            this.from = from;
            this.intersection = intersection;
        }
    }

    private static final class Path {
        final List<RoadState> states;
        final List<RoadIntersection> transitions;
        final double cost;

        Path(List<RoadState> states, List<RoadIntersection> transitions, double cost) {
            this.states = states;
            this.transitions = transitions;
            this.cost = cost;
        }
    }

    private RoadRoutePlanner() {
    }

    public static List<Plan> plan(Collection<RoadSegment> roads,
                                  RoadPlace start, RoadPlace end, int maxPlans) {
        Map<UUID, RoadSegment> byId = new HashMap<>();
        for (RoadSegment road : roads) byId.put(road.id(), road);
        RoadSegment startRoad = byId.get(start.roadId());
        RoadSegment endRoad = byId.get(end.roadId());
        if (startRoad == null || endRoad == null) return List.of();

        List<RoadLanePreview> laneList = RoadNetworkEngine.lanes(roads, connectedRoads(roads));
        Map<UUID, List<RoadLanePreview>> lanesByRoad = new HashMap<>();
        Map<UUID, Set<Integer>> allowedDirections = new HashMap<>();
        for (RoadLanePreview lane : laneList) {
            lanesByRoad.computeIfAbsent(lane.roadId, key -> new ArrayList<>()).add(lane);
            allowedDirections.computeIfAbsent(lane.roadId, key -> new HashSet<>())
                    .add(lane.direction);
        }

        Map<UUID, List<Connection>> graph = graph(roads);
        List<Path> paths = new ArrayList<>();
        Set<String> signatures = new HashSet<>();
        Set<Integer> startDirections = new HashSet<>(
                allowedDirections.getOrDefault(startRoad.id(), Set.of(1, -1)));
        // 起点地点已经吸附到具体车道，必须沿该车道方向出发，不能为了绕近而反向起步。
        if (start.direction() == 1 || start.direction() == -1) {
            if (startDirections.contains(start.direction())) {
                startDirections.clear();
                startDirections.add(start.direction());
            }
        }
        for (int startDirection : startDirections) {
            if (startDirection != 1 && startDirection != -1) continue;
            List<Path> startPaths = shortestPaths(startRoad, startDirection, endRoad, byId, graph,
                    allowedDirections, lanesByRoad);
            for (Path path : startPaths) {
                if (path.states.isEmpty()) continue;
                // 终点地点同样属于一条有方向的导向车道，不能从反向车道“倒着”到达。
                RoadState last = path.states.get(path.states.size() - 1);
                if ((end.direction() == 1 || end.direction() == -1)
                        && last.direction() != end.direction()) {
                    continue;
                }
                String signature = signature(path.states);
                if (signatures.add(signature)) paths.add(path);
            }
        }
        paths.sort(Comparator.comparingDouble(path -> path.cost));
        List<Plan> result = new ArrayList<>();
        for (Path path : paths) {
            Plan plan = buildPlan(path, byId, lanesByRoad, start, end);
            if (plan != null) result.add(plan);
            if (result.size() >= maxPlans) break;
        }
        return result;
    }

    private static Set<UUID> connectedRoads(Collection<RoadSegment> roads) {
        Set<UUID> connected = new HashSet<>();
        for (RoadIntersection intersection : RoadNetworkEngine.intersections(roads)) {
            connected.addAll(intersection.roadIds);
        }
        return connected;
    }

    private static Map<UUID, List<Connection>> graph(Collection<RoadSegment> roads) {
        Map<UUID, List<Connection>> graph = new HashMap<>();
        Map<UUID, RoadSegment> byId = new HashMap<>();
        for (RoadSegment road : roads) byId.put(road.id(), road);
        for (RoadIntersection intersection : RoadNetworkEngine.intersections(roads)) {
            if (intersection.roadIds.size() < 2) continue;
            for (int i = 0; i < intersection.roadIds.size(); i++) {
                UUID a = intersection.roadIds.get(i);
                for (int j = 0; j < intersection.roadIds.size(); j++) {
                    if (i == j) continue;
                    RoadSegment other = byId.get(intersection.roadIds.get(j));
                    if (other != null) {
                        graph.computeIfAbsent(a, key -> new ArrayList<>())
                                .add(new Connection(other, intersection));
                    }
                }
            }
        }
        return graph;
    }

    private static List<Path> shortestPaths(RoadSegment startRoad, int startDirection,
                                            RoadSegment endRoad,
                                            Map<UUID, RoadSegment> byId,
                                            Map<UUID, List<Connection>> graph,
                                            Map<UUID, Set<Integer>> allowedDirections,
                                            Map<UUID, List<RoadLanePreview>> lanesByRoad) {
        RoadState startState = new RoadState(startRoad.id(), startDirection);
        Map<RoadState, Double> best = new HashMap<>();
        Map<RoadState, Edge> previous = new HashMap<>();
        PriorityQueue<QueueEntry> queue = new PriorityQueue<>(
                Comparator.comparingDouble(QueueEntry::cost));
        best.put(startState, 0.0);
        queue.add(new QueueEntry(startState, 0.0));

        while (!queue.isEmpty()) {
            QueueEntry entry = queue.poll();
            RoadState state = entry.state();
            if (entry.cost > best.getOrDefault(state, Double.MAX_VALUE) + 1e-6) continue;
            RoadSegment current = byId.get(state.roadId());
            if (current == null) continue;

            for (Connection connection : graph.getOrDefault(state.roadId(), List.of())) {
                RoadSegment next = connection.other;
                Set<Integer> directions = allowedDirections.getOrDefault(next.id(), Set.of(1, -1));
                for (int nextDirection : directions) {
                    if (nextDirection != 1 && nextDirection != -1) continue;
                    RoadState nextState = new RoadState(next.id(), nextDirection);
                    double turn = current.longAxisX() == next.longAxisX() ? 0.0 : 8.0;
                    double cost = entry.cost + next.length() + turn;
                    if (cost + 1e-6 < best.getOrDefault(nextState, Double.MAX_VALUE)) {
                        best.put(nextState, cost);
                        previous.put(nextState, new Edge(state, connection.intersection));
                        queue.add(new QueueEntry(nextState, cost));
                    }
                }
            }

            // 掉头也必须在交叉口内完成；没有交叉口的孤立道路不允许凭空掉头。
            int opposite = -state.direction();
            if (allowedDirections.getOrDefault(current.id(), Set.of()).contains(opposite)) {
                RoadIntersection uturn = firstIntersection(current, graph);
                if (uturn != null) {
                    RoadState nextState = new RoadState(current.id(), opposite);
                    double cost = entry.cost + 30.0;
                    if (cost + 1e-6 < best.getOrDefault(nextState, Double.MAX_VALUE)) {
                        best.put(nextState, cost);
                        previous.put(nextState, new Edge(state, uturn));
                        queue.add(new QueueEntry(nextState, cost));
                    }
                }
            }
        }

        List<Path> result = new ArrayList<>();
        for (Map.Entry<RoadState, Double> entry : best.entrySet()) {
            if (!entry.getKey().roadId().equals(endRoad.id())) continue;
            Path path = reconstruct(startState, entry.getKey(), previous, entry.getValue());
            if (path != null) result.add(path);
        }
        result.sort(Comparator.comparingDouble(path -> path.cost));
        return result;
    }

    private static Path reconstruct(RoadState startState, RoadState endState,
                                    Map<RoadState, Edge> previous, double cost) {
        LinkedList<RoadState> states = new LinkedList<>();
        LinkedList<RoadIntersection> transitions = new LinkedList<>();
        RoadState cursor = endState;
        int guard = 0;
        while (cursor != null && guard++ < 256) {
            states.addFirst(cursor);
            Edge edge = previous.get(cursor);
            if (edge == null) break;
            transitions.addFirst(edge.intersection);
            cursor = edge.from;
        }
        if (cursor == null || !cursor.equals(startState)) return null;
        return new Path(states, transitions, cost);
    }

    private static RoadIntersection firstIntersection(RoadSegment road,
                                                       Map<UUID, List<Connection>> graph) {
        List<Connection> connections = graph.get(road.id());
        if (connections == null || connections.isEmpty()) return null;
        return connections.get(0).intersection;
    }

    private static String signature(List<RoadState> states) {
        StringBuilder builder = new StringBuilder();
        for (RoadState state : states) {
            builder.append(state.roadId()).append(':').append(state.direction()).append(';');
        }
        return builder.toString();
    }


    private static Plan buildPlan(Path path, Map<UUID, RoadSegment> byId,
                                  Map<UUID, List<RoadLanePreview>> lanesByRoad,
                                  RoadPlace start, RoadPlace end) {
        if (path.states.isEmpty()) return null;
        int count = path.states.size();
        double[] offsets = new double[count];

        // 先把每条道路实际使用的车道确定下来。起点/终点使用地点吸附的车道，
        // 中间道路根据“将要转向”选择允许该转向的车道。
        for (int i = 0; i < count; i++) {
            RoadState state = path.states.get(i);
            RoadSegment road = byId.get(state.roadId());
            if (road == null) return null;
            boolean first = i == 0;
            boolean last = i == count - 1;
            double offset;
            if (first && last) {
                offset = laneOffsetForPlace(road, start, lanesByRoad);
            } else if (first) {
                offset = laneOffsetForPlace(road, start, lanesByRoad);
            } else if (last) {
                offset = laneOffsetForPlace(road, end, lanesByRoad);
            } else {
                RoadState nextState = path.states.get(i + 1);
                RoadSegment nextRoad = byId.get(nextState.roadId());
                if (nextRoad == null) return null;
                int nextManeuver = maneuverMask(road, state.direction(),
                        nextRoad, nextState.direction());
                offset = laneOffsetForManeuver(road, state.direction(), lanesByRoad, nextManeuver);
                if (!laneAllowsManeuver(road, state.direction(), offset,
                        lanesByRoad, nextManeuver)) {
                    return null;
                }
            }
            offsets[i] = offset;

            if (!last) {
                RoadState nextState = path.states.get(i + 1);
                RoadSegment nextRoad = byId.get(nextState.roadId());
                if (nextRoad == null) return null;
                int nextManeuver = maneuverMask(road, state.direction(),
                        nextRoad, nextState.direction());
                if (!laneAllowsManeuver(road, state.direction(), offset,
                        lanesByRoad, nextManeuver)) {
                    return null;
                }
            }
        }

        List<RouteNode> points = new ArrayList<>();
        addPoint(points, new RouteNode(start.x(), start.y(), start.z()));

        for (int i = 0; i < count; i++) {
            RoadState state = path.states.get(i);
            RoadSegment road = byId.get(state.roadId());
            if (road == null) return null;
            boolean first = i == 0;
            boolean last = i == count - 1;
            double offset = offsets[i];

            // 转弯不是“沿当前路走到最远边，再从目标路最近边倒回来”。
            // 这样会生成一个绕路口一圈的 270° 曲线。正确门点是：
            // 当前路：从上一路口出口 → 本路口入口；
            // 目标路：从本路口出口 → 下一路口入口。
            double[] entry = first
                    ? new double[]{start.x(), start.z()}
                    : boundaryPoint(road, state.direction(), offset,
                    path.transitions.get(i - 1), false);
            double[] exit = last
                    ? new double[]{end.x(), end.z()}
                    : boundaryPoint(road, state.direction(), offset,
                    path.transitions.get(i), true);

            boolean axisX = road.longAxisX();
            double travel = axisX ? exit[0] - entry[0] : exit[1] - entry[1];
            if (Math.abs(travel) > 0.05 && Math.signum(travel) != state.direction()) {
                return null;
            }

            appendRoadPath(points, road, offset, entry, exit, first, last, start, end);

            if (!last) {
                RoadState nextState = path.states.get(i + 1);
                RoadSegment nextRoad = byId.get(nextState.roadId());
                if (nextRoad == null) return null;
                RoadIntersection intersection = path.transitions.get(i);
                addTurnTransition(points, road, state.direction(), offset,
                        nextRoad, nextState.direction(), offsets[i + 1], intersection);
            }
        }

        if (points.size() < 2) return null;
        double length = 0.0;
        for (int i = 1; i < points.size(); i++) {
            length += horizontalDistance(points.get(i - 1), points.get(i));
        }
        List<UUID> roadIds = new ArrayList<>();
        for (RoadState state : path.states) roadIds.add(state.roadId());
        return new Plan(points, roadIds, length);
    }

    /** 当前导向车道在路口要执行的转向位掩码。 */
    private static int maneuverMask(RoadSegment current, int currentDirection,
                                    RoadSegment next, int nextDirection) {
        double[] a = directionVector(current, currentDirection);
        double[] b = directionVector(next, nextDirection);
        double dot = a[0] * b[0] + a[1] * b[1];
        if (dot > 0.5) return RoadLanePreview.STRAIGHT;
        if (dot < -0.5) return RoadLanePreview.UTURN;
        double cross = a[0] * b[1] - a[1] * b[0];
        return cross > 0 ? RoadLanePreview.LEFT : RoadLanePreview.RIGHT;
    }

    /** 地点吸附的具体车道，优先使用地点记录的方向和 laneIndex。 */
    private static double laneOffsetForPlace(RoadSegment road, RoadPlace place,
                                             Map<UUID, List<RoadLanePreview>> lanesByRoad) {
        for (RoadLanePreview lane : lanesByRoad.getOrDefault(road.id(), List.of())) {
            if (lane.direction == place.direction() && lane.laneIndex == place.laneIndex()) {
                return laneOffset(lane, road);
            }
        }
        return laneOffset(road, place.direction(), lanesByRoad);
    }

    /** 选择一个允许指定转向的车道；左转优先内侧，右转优先外侧。 */
    private static double laneOffsetForManeuver(RoadSegment road, int direction,
                                                Map<UUID, List<RoadLanePreview>> lanesByRoad,
                                                int maneuver) {
        RoadLanePreview best = null;
        double bestScore = -Double.MAX_VALUE;
        for (RoadLanePreview lane : lanesByRoad.getOrDefault(road.id(), List.of())) {
            if (lane.direction != direction || (lane.maneuvers & maneuver) == 0) continue;
            double offset = laneOffset(lane, road);
            double score = maneuver == RoadLanePreview.RIGHT
                    ? Math.abs(offset) : -Math.abs(offset);
            if (score > bestScore) {
                bestScore = score;
                best = lane;
            }
        }
        return best == null ? laneOffset(road, direction, lanesByRoad)
                : laneOffset(best, road);
    }

    private static boolean laneAllowsManeuver(RoadSegment road, int direction, double offset,
                                              Map<UUID, List<RoadLanePreview>> lanesByRoad,
                                              int maneuver) {
        RoadLanePreview nearest = null;
        double best = Double.MAX_VALUE;
        for (RoadLanePreview lane : lanesByRoad.getOrDefault(road.id(), List.of())) {
            if (lane.direction != direction) continue;
            double distance = Math.abs(laneOffset(lane, road) - offset);
            if (distance < best) {
                best = distance;
                nearest = lane;
            }
        }
        return nearest != null && (nearest.maneuvers & maneuver) != 0;
    }

    private static double laneOffset(RoadLanePreview lane, RoadSegment road) {
        return road.longAxisX()
                ? lane.z1 - road.centerZ() : lane.x1 - road.centerX();
    }

    private static void appendRoadPath(List<RouteNode> points, RoadSegment road,
                                       double offset, double[] entry, double[] exit,
                                       boolean first, boolean last,
                                       RoadPlace start, RoadPlace end) {
        boolean axisX = road.longAxisX();
        double laneZ = road.centerZ() + offset;
        double laneX = road.centerX() + offset;
        double y = road.y() + 1.0;
        addPoint(points, new RouteNode(axisX ? entry[0] : laneX, y,
                axisX ? laneZ : entry[1]));

        double from = axisX ? entry[0] : entry[1];
        double to = axisX ? exit[0] : exit[1];
        double sign = Math.signum(to - from);
        if (Math.abs(to - from) < 0.01) {
            addPoint(points, new RouteNode(axisX ? to : laneX, y, axisX ? laneZ : to));
        } else {
            double value = from;
            int guard = 0;
            while ((sign > 0 && value < to) || (sign < 0 && value > to)) {
                if (guard++ > 4096) break;
                addPoint(points, new RouteNode(axisX ? value : laneX, y,
                        axisX ? laneZ : value));
                value += sign * 2.0;
            }
            addPoint(points, new RouteNode(axisX ? to : laneX, y, axisX ? laneZ : to));
        }

        if (last) addPoint(points, new RouteNode(end.x(), y, end.z()));
    }


    /**
     * 交叉口连接。
     *
     * 所有点都被限制在“两个矩形道路相交的区域”内：
     * - 入口点：当前车道中心线在交叉口入口边线上的交点；
     * - 出口点：目标车道中心线在交叉口出口边线上的交点；
     * - 左右转：以两条车道中心线的交点（路口角点）为控制点的二次曲线，
     *   曲线始终位于“入口→角点→出口”三角形内，既不会冲出路口，
     *   也不会像旧版那样用 8~24 格控制臂绕出 270° 的圈；
     * - 掉头：在交叉口内画半圆，半径=两条对向车道间距的一半。
     *
     * 这里只生成路线几何，不修改 Autopilot 的转向和巡航速度。
     */
    private static void addTurnTransition(List<RouteNode> points,
                                          RoadSegment currentRoad, int currentDirection,
                                          double currentOffset,
                                          RoadSegment nextRoad, int nextDirection,
                                          double nextOffset,
                                          RoadIntersection intersection) {
        double[] start = boundaryPoint(currentRoad, currentDirection, currentOffset,
                intersection, true);
        double[] end = boundaryPoint(nextRoad, nextDirection, nextOffset,
                intersection, false);
        double y = currentRoad.y() + 1.0;
        int maneuver = maneuverMask(currentRoad, currentDirection, nextRoad, nextDirection);

        if (maneuver == RoadLanePreview.UTURN && currentRoad.id().equals(nextRoad.id())) {
            int samples = addUTurnArc(points, currentRoad, currentDirection, start, end, y);
            LOGGER.info(String.format(
                    "[SmartDrive-route] uturn %s(%+d)->%s(%+d) entry=(%.2f,%.2f) exit=(%.2f,%.2f) samples=%d",
                    currentRoad.name(), currentDirection, nextRoad.name(), nextDirection,
                    start[0], start[1], end[0], end[1], samples));
            return;
        }

        if (maneuver == RoadLanePreview.STRAIGHT) {
            int samples = addStraightSection(points, start, end, y);
            LOGGER.info(String.format(
                    "[SmartDrive-route] straight %s(%+d)->%s(%+d) entry=(%.2f,%.2f) exit=(%.2f,%.2f) samples=%d",
                    currentRoad.name(), currentDirection, nextRoad.name(), nextDirection,
                    start[0], start[1], end[0], end[1], samples));
            return;
        }

        // 两条车道中心线的交点就是交叉口内的角点。
        double cornerX = currentRoad.longAxisX() ? end[0] : start[0];
        double cornerZ = currentRoad.longAxisX() ? start[1] : end[1];
        // 角点必须落在交叉口矩形内，异常数据也不会把曲线拉到路口外。
        cornerX = clamp(cornerX, intersection.minX, intersection.maxX);
        cornerZ = clamp(cornerZ, intersection.minZ, intersection.maxZ);
        int samples = addCornerCurve(points, start, end, cornerX, cornerZ, y);
        LOGGER.info(String.format(
                "[SmartDrive-route] %s %s(%+d)->%s(%+d) entry=(%.2f,%.2f) exit=(%.2f,%.2f) "
                        + "corner=(%.2f,%.2f) box=[%.1f,%.1f]x[%.1f,%.1f] samples=%d",
                maneuver == RoadLanePreview.LEFT ? "left" : "right",
                currentRoad.name(), currentDirection, nextRoad.name(), nextDirection,
                start[0], start[1], end[0], end[1], cornerX, cornerZ,
                intersection.minX, intersection.maxX, intersection.minZ, intersection.maxZ,
                samples));
    }

    /** 直行通过路口：入口到出口直接连线。 */
    private static int addStraightSection(List<RouteNode> points,
                                          double[] start, double[] end, double y) {
        double length = Math.hypot(end[0] - start[0], end[1] - start[1]);
        if (length < 0.05) return 0;
        int samples = Math.max(1, Math.min(16, (int) Math.round(length / 2.0)));
        for (int step = 1; step <= samples; step++) {
            double t = step / (double) samples;
            addPoint(points, new RouteNode(
                    start[0] + (end[0] - start[0]) * t, y,
                    start[1] + (end[1] - start[1]) * t));
        }
        return samples;
    }

    /**
     * 路口圆角：二次 Bézier，控制点 = 两条车道中心线的交点。
     * 曲线完全落在入口-角点-出口三角形内，因此不会超出交叉口矩形。
     */
    private static int addCornerCurve(List<RouteNode> points,
                                      double[] start, double[] end,
                                      double cornerX, double cornerZ, double y) {
        double chord = Math.hypot(end[0] - start[0], end[1] - start[1]);
        int samples = Math.max(6, Math.min(28, (int) Math.round(chord / 0.5)));
        for (int step = 1; step <= samples; step++) {
            double t = step / (double) samples;
            double one = 1.0 - t;
            double x = one * one * start[0] + 2 * one * t * cornerX + t * t * end[0];
            double z = one * one * start[1] + 2 * one * t * cornerZ + t * t * end[1];
            addPoint(points, new RouteNode(x, y, z));
        }
        return samples;
    }

    /**
     * 交叉口内掉头：以两条对向车道中点为圆心画半圆。
     * 竖直道路向 +Z 方向进入时从 0° 扫到 180°（弯向路口内），
     * 水平道路则反向扫，保证半圆凸向交叉口内部而不是路口外。
     */
    private static int addUTurnArc(List<RouteNode> points, RoadSegment road, int direction,
                                   double[] start, double[] end, double y) {
        double radius = Math.hypot(end[0] - start[0], end[1] - start[1]) * 0.5;
        if (radius < 0.2) return 0;
        int samples = 24;
        boolean horizontal = road.longAxisX();
        double centerX;
        double centerZ;
        double startAngle;
        double sweep;
        if (horizontal) {
            centerX = start[0];
            centerZ = (start[1] + end[1]) * 0.5;
            startAngle = direction > 0 ? Math.PI * 0.5 : -Math.PI * 0.5;
            sweep = -Math.PI;
        } else {
            centerX = (start[0] + end[0]) * 0.5;
            centerZ = start[1];
            startAngle = direction > 0 ? 0.0 : Math.PI;
            sweep = Math.PI;
        }
        for (int step = 1; step <= samples; step++) {
            double angle = startAngle + sweep * (step / (double) samples);
            addPoint(points, new RouteNode(
                    centerX + Math.cos(angle) * radius, y,
                    centerZ + Math.sin(angle) * radius));
        }
        return samples;
    }

    private static double clamp(double value, double min, double max) {
        return Math.max(min, Math.min(max, value));
    }

    private static double[] directionVector(RoadSegment road, int direction) {
        return road.longAxisX() ? new double[]{direction, 0.0}
                : new double[]{0.0, direction};
    }

    private static double[] boundaryPoint(RoadSegment road, int direction, double offset,
                                          RoadIntersection intersection, boolean entering) {
        if (road.longAxisX()) {
            double x = direction > 0
                    ? (entering ? intersection.minX : intersection.maxX)
                    : (entering ? intersection.maxX : intersection.minX);
            return new double[]{x, road.centerZ() + offset};
        }
        double z = direction > 0
                ? (entering ? intersection.minZ : intersection.maxZ)
                : (entering ? intersection.maxZ : intersection.minZ);
        return new double[]{road.centerX() + offset, z};
    }

    private static double laneOffset(RoadSegment road, int direction,
                                     Map<UUID, List<RoadLanePreview>> lanesByRoad) {
        // 车道生成规则：正方向车道位于 offset 的正侧，反方向车道位于负侧。
        // 这里必须与 RoadNetworkEngine.lanes 的顺序完全一致，否则路线会被贴到对向车道。
        double desiredSide = direction;
        double best = 0.0;
        double bestScore = -Double.MAX_VALUE;
        for (RoadLanePreview lane : lanesByRoad.getOrDefault(road.id(), List.of())) {
            if (lane.direction != direction) continue;
            double offset = laneOffset(lane, road);
            double side = Math.signum(offset);
            double score = (Math.abs(side - desiredSide) < 0.01 ? 1000.0 : 0.0)
                    - Math.abs(offset);
            if (score > bestScore) {
                bestScore = score;
                best = offset;
            }
        }
        return best;
    }

    private static double horizontalDistance(RouteNode a, RouteNode b) {
        return Math.hypot(a.x - b.x, a.z - b.z);
    }

    private static void addPoint(List<RouteNode> points, RouteNode point) {
        if (!points.isEmpty()) {
            RouteNode last = points.get(points.size() - 1);
            double dx = last.x - point.x;
            double dz = last.z - point.z;
            if (dx * dx + dz * dz < 0.0025) return;
        }
        if (points.size() < 8192) points.add(point);
    }

}
