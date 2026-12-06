package com.smartdrive.road;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.UUID;

/**
 * 路网自动几何计算。
 *
 * Phase 1/2 只做：
 * - 矩形重叠交叉口检测
 * - 端点顶到另一条道路侧面的 T 字路口检测
 * - 按道路宽度自动生成直行车道中心线预览
 *
 * 后续会在这里增加入口/出口车道、左/右/掉头连接曲线和车道图。
 */
public final class RoadNetworkEngine {

    private RoadNetworkEngine() {
    }

    public static List<RoadIntersection> intersections(Collection<RoadSegment> roads) {
        List<RoadSegment> list = new ArrayList<>(roads);
        List<RoadIntersection> result = new ArrayList<>();

        for (int i = 0; i < list.size(); i++) {
            RoadSegment a = list.get(i);
            for (int j = i + 1; j < list.size(); j++) {
                RoadSegment b = list.get(j);
                if (a.y() != b.y()) continue;

                double minX = Math.max(a.minX(), b.minX());
                double minZ = Math.max(a.minZ(), b.minZ());
                double maxX = Math.min(a.maxX(), b.maxX());
                double maxZ = Math.min(a.maxZ(), b.maxZ());
                if (maxX - minX > 0.01 && maxZ - minZ > 0.01) {
                    result.add(new RoadIntersection(minX, minZ, maxX, maxZ,
                            a.y(), List.of(a.id(), b.id())));
                    continue;
                }

                // T 字路口：一条路的端点顶到另一条路的侧面。
                if (a.longAxisX() != b.longAxisX()) {
                    addEndpointIntersection(result, a, b);
                    addEndpointIntersection(result, b, a);
                }
            }
        }
        return result;
    }

    private static void addEndpointIntersection(List<RoadIntersection> result,
                                                RoadSegment source, RoadSegment target) {
        double[][] endpoints = source.longAxisX()
                ? new double[][]{{source.minX(), source.centerZ()}, {source.maxX(), source.centerZ()}}
                : new double[][]{{source.centerX(), source.minZ()}, {source.centerX(), source.maxZ()}};
        for (double[] point : endpoints) {
            if (!target.containsXZ(point[0], point[1], 0.35)) continue;
            double half = Math.max(1.0, Math.min(source.width(), target.width()) * 0.5);
            result.add(new RoadIntersection(
                    point[0] - half, point[1] - half,
                    point[0] + half, point[1] + half,
                    source.y(), List.of(source.id(), target.id())));
            return;
        }
    }

    /** 根据道路宽度生成每个方向的车道中心线和默认转向箭头。 */
    public static List<RoadLanePreview> lanes(Collection<RoadSegment> roads) {
        return lanes(roads, java.util.Set.of());
    }

    public static List<RoadLanePreview> lanes(Collection<RoadSegment> roads,
                                               java.util.Set<UUID> connectedRoads) {
        List<RoadLanePreview> result = new ArrayList<>();
        for (RoadSegment road : roads) {
            boolean connected = connectedRoads.contains(road.id());
            double usable = Math.max(0.5, road.width() - road.medianWidth());
            double laneW = Math.max(1.5, road.laneWidth());

            if (road.oneWay()) {
                int count = Math.max(1, (int) Math.floor(usable / laneW));
                double actual = usable / count;
                for (int i = 0; i < count; i++) {
                    double offset = -usable * 0.5 + (i + 0.5) * actual;
                    int side = offset >= 0.0 ? 1 : -1;
                    int auto = maneuversFor(i, count, road.oneWay(), connected);
                    int direction = road.laneDirection(side, i, 1);
                    addLane(result, road, direction, i, side,
                            road.maneuvers(direction, i, auto), offset);
                }
            } else {
                int perDirection = Math.max(1, (int) Math.floor(usable / (2.0 * laneW)));
                double actual = usable / (2.0 * perDirection);
                for (int i = 0; i < perDirection; i++) {
                    double positiveOffset = road.medianWidth() * 0.5 + (i + 0.5) * actual;
                    int auto = maneuversFor(i, perDirection, false, connected);
                    int positiveDirection = road.laneDirection(1, i, 1);
                    addLane(result, road, positiveDirection, i, 1,
                            road.maneuvers(positiveDirection, i, auto), positiveOffset);
                    int negativeDirection = road.laneDirection(-1, i, -1);
                    addLane(result, road, negativeDirection, i, -1,
                            road.maneuvers(negativeDirection, i, auto), -positiveOffset);
                }
            }
        }
        return result;
    }

    /**
     * 自动转向车道分配：
     * 1 条：全部；2 条：内侧左/直行，外侧右/直行；
     * 3 条：内左/掉头，中直行，外右；4 条以上增加掉头/左转专用。
     */
    private static int maneuversFor(int laneIndex, int laneCount,
                                    boolean oneWay, boolean connected) {
        int straight = RoadLanePreview.STRAIGHT;
        if (!connected) return straight;
        if (laneCount <= 1) {
            return straight | RoadLanePreview.LEFT | RoadLanePreview.RIGHT
                    | RoadLanePreview.UTURN;
        }
        if (oneWay) {
            if (laneIndex == 0) return straight | RoadLanePreview.LEFT;
            if (laneIndex == laneCount - 1) return straight | RoadLanePreview.RIGHT;
            return straight;
        }
        if (laneIndex == 0) {
            return laneCount >= 3
                    ? RoadLanePreview.LEFT | RoadLanePreview.UTURN
                    : straight | RoadLanePreview.LEFT;
        }
        if (laneIndex == laneCount - 1) {
            return straight | RoadLanePreview.RIGHT;
        }
        if (laneCount >= 4 && laneIndex == 1) {
            return RoadLanePreview.LEFT;
        }
        return straight;
    }

    private static void addLane(List<RoadLanePreview> result, RoadSegment road,
                                int direction, int laneIndex, int side, int maneuvers,
                                double offset) {
        double x1;
        double z1;
        double x2;
        double z2;
        if (road.longAxisX()) {
            x1 = road.minX();
            x2 = road.maxX();
            z1 = z2 = road.centerZ() + offset;
        } else {
            z1 = road.minZ();
            z2 = road.maxZ();
            x1 = x2 = road.centerX() + offset;
        }
        if (direction < 0) {
            result.add(new RoadLanePreview(road.id(), direction, laneIndex, side, maneuvers,
                    x2, z2, x1, z1));
        } else {
            result.add(new RoadLanePreview(road.id(), direction, laneIndex, side, maneuvers,
                    x1, z1, x2, z2));
        }
    }
}
