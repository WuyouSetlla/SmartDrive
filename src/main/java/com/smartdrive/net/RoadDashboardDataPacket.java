package com.smartdrive.net;

import com.smartdrive.road.RoadIntersection;
import com.smartdrive.road.RoadLanePreview;
import com.smartdrive.road.RoadPlace;
import com.smartdrive.road.RoadSegment;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.network.NetworkDirection;
import net.minecraftforge.network.NetworkEvent;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;

/** 服务端 → 客户端：路网地图数据。 */
public class RoadDashboardDataPacket {

    public final List<RoadInfo> roads;
    public final List<LaneInfo> lanes;
    public final List<IntersectionInfo> intersections;
    public final List<PlaceInfo> places;
    public final List<RouteInfo> plannedRoutes;
    public final List<Networking.VehicleEntry> vehicles;
    public final UUID selectedRoadId;
    public final UUID startPlaceId;
    public final UUID endPlaceId;
    public final String message;
    public final boolean openScreen;

    public RoadDashboardDataPacket(List<RoadInfo> roads, List<LaneInfo> lanes,
                                   List<IntersectionInfo> intersections,
                                   List<PlaceInfo> places, List<RouteInfo> plannedRoutes,
                                   List<Networking.VehicleEntry> vehicles,
                                   UUID selectedRoadId, UUID startPlaceId, UUID endPlaceId,
                                   String message, boolean openScreen) {
        this.roads = roads;
        this.lanes = lanes;
        this.intersections = intersections;
        this.places = places;
        this.plannedRoutes = plannedRoutes;
        this.vehicles = vehicles;
        this.selectedRoadId = selectedRoadId;
        this.startPlaceId = startPlaceId;
        this.endPlaceId = endPlaceId;
        this.message = message;
        this.openScreen = openScreen;
    }

    public static RoadDashboardDataPacket from(List<RoadSegment> roads,
                                               List<RoadLanePreview> lanes,
                                               List<RoadIntersection> intersections,
                                               List<RoadPlace> places,
                                               List<RouteInfo> plannedRoutes,
                                               List<Networking.VehicleEntry> vehicles,
                                               UUID selectedRoadId, UUID startPlaceId,
                                               UUID endPlaceId, String message,
                                               boolean openScreen) {
        List<RoadInfo> roadInfos = new ArrayList<>();
        for (RoadSegment road : roads) {
            roadInfos.add(new RoadInfo(road.id(), road.name(), road.color(),
                    road.minX(), road.minZ(), road.maxX(), road.maxZ(),
                    road.y(), road.oneWay(), road.laneWidth(), road.medianWidth()));
        }
        List<LaneInfo> laneInfos = new ArrayList<>();
        for (RoadLanePreview lane : lanes) {
            laneInfos.add(new LaneInfo(lane.roadId, lane.direction, lane.laneIndex,
                    lane.side, lane.maneuvers, lane.x1, lane.z1, lane.x2, lane.z2));
        }
        List<IntersectionInfo> intersectionInfos = new ArrayList<>();
        for (RoadIntersection intersection : intersections) {
            intersectionInfos.add(new IntersectionInfo(intersection.minX, intersection.minZ,
                    intersection.maxX, intersection.maxZ));
        }
        List<PlaceInfo> placeInfos = new ArrayList<>();
        for (RoadPlace place : places) {
            placeInfos.add(new PlaceInfo(place.id(), place.name(), place.roadId(),
                    place.x(), place.z(), place.y(), place.direction(), place.laneIndex()));
        }
        return new RoadDashboardDataPacket(roadInfos, laneInfos, intersectionInfos,
                placeInfos, plannedRoutes, vehicles, selectedRoadId, startPlaceId,
                endPlaceId, message, openScreen);
    }

    public static RoadDashboardDataPacket from(List<RoadSegment> roads,
                                               List<RoadLanePreview> lanes,
                                               List<RoadIntersection> intersections,
                                               UUID selectedRoadId, String message,
                                               boolean openScreen) {
        return from(roads, lanes, intersections, List.of(), List.of(), List.of(),
                selectedRoadId, null, null, message, openScreen);
    }

    public void encode(FriendlyByteBuf buf) {
        buf.writeVarInt(roads.size());
        for (RoadInfo road : roads) {
            buf.writeUUID(road.id);
            buf.writeUtf(road.name);
            buf.writeInt(road.color);
            buf.writeDouble(road.minX);
            buf.writeDouble(road.minZ);
            buf.writeDouble(road.maxX);
            buf.writeDouble(road.maxZ);
            buf.writeInt(road.y);
            buf.writeBoolean(road.oneWay);
            buf.writeDouble(road.laneWidth);
            buf.writeDouble(road.medianWidth);
        }
        buf.writeVarInt(lanes.size());
        for (LaneInfo lane : lanes) {
            buf.writeUUID(lane.roadId);
            buf.writeVarInt(lane.direction + 1);
            buf.writeVarInt(lane.laneIndex);
            buf.writeVarInt(lane.side + 1);
            buf.writeVarInt(lane.maneuvers);
            buf.writeDouble(lane.x1);
            buf.writeDouble(lane.z1);
            buf.writeDouble(lane.x2);
            buf.writeDouble(lane.z2);
        }
        buf.writeVarInt(intersections.size());
        for (IntersectionInfo intersection : intersections) {
            buf.writeDouble(intersection.minX);
            buf.writeDouble(intersection.minZ);
            buf.writeDouble(intersection.maxX);
            buf.writeDouble(intersection.maxZ);
        }
        buf.writeVarInt(places.size());
        for (PlaceInfo place : places) {
            buf.writeUUID(place.id);
            buf.writeUtf(place.name);
            buf.writeUUID(place.roadId == null ? new UUID(0, 0) : place.roadId);
            buf.writeDouble(place.x);
            buf.writeDouble(place.z);
            buf.writeInt(place.y);
            buf.writeVarInt(place.direction + 1);
            buf.writeVarInt(place.laneIndex);
        }
        buf.writeVarInt(plannedRoutes.size());
        for (RouteInfo route : plannedRoutes) {
            buf.writeUtf(route.name);
            buf.writeInt(route.color);
            buf.writeDouble(route.length);
            int count = Math.min(route.points.size(), 512);
            buf.writeVarInt(count);
            for (int i = 0; i < count; i++) {
                PointInfo point = route.points.get(i);
                buf.writeDouble(point.x);
                buf.writeDouble(point.z);
            }
        }
        buf.writeVarInt(vehicles.size());
        for (Networking.VehicleEntry vehicle : vehicles) {
            buf.writeUUID(vehicle.vehicleId);
            buf.writeUtf(vehicle.shortId);
            buf.writeDouble(vehicle.distance);
            buf.writeUtf(vehicle.activeRoute == null ? "" : vehicle.activeRoute);
            buf.writeUtf(vehicle.boundRoute == null ? "" : vehicle.boundRoute);
            buf.writeVarInt(vehicle.status);
            buf.writeVarInt(vehicle.direction);
            buf.writeDouble(vehicle.x);
            buf.writeDouble(vehicle.z);
            buf.writeFloat(vehicle.yaw);
        }
        buf.writeUUID(selectedRoadId == null ? new UUID(0, 0) : selectedRoadId);
        buf.writeUUID(startPlaceId == null ? new UUID(0, 0) : startPlaceId);
        buf.writeUUID(endPlaceId == null ? new UUID(0, 0) : endPlaceId);
        buf.writeUtf(message == null ? "" : message);
        buf.writeBoolean(openScreen);
    }

    public static RoadDashboardDataPacket decode(FriendlyByteBuf buf) {
        int roadCount = buf.readVarInt();
        List<RoadInfo> roads = new ArrayList<>(roadCount);
        for (int i = 0; i < roadCount; i++) {
            roads.add(new RoadInfo(buf.readUUID(), buf.readUtf(), buf.readInt(),
                    buf.readDouble(), buf.readDouble(), buf.readDouble(), buf.readDouble(),
                    buf.readInt(), buf.readBoolean(), buf.readDouble(), buf.readDouble()));
        }
        int laneCount = buf.readVarInt();
        List<LaneInfo> lanes = new ArrayList<>(laneCount);
        for (int i = 0; i < laneCount; i++) {
            lanes.add(new LaneInfo(buf.readUUID(), buf.readVarInt() - 1, buf.readVarInt(),
                    buf.readVarInt() - 1, buf.readVarInt(), buf.readDouble(), buf.readDouble(),
                    buf.readDouble(), buf.readDouble()));
        }
        int intersectionCount = buf.readVarInt();
        List<IntersectionInfo> intersections = new ArrayList<>(intersectionCount);
        for (int i = 0; i < intersectionCount; i++) {
            intersections.add(new IntersectionInfo(buf.readDouble(), buf.readDouble(),
                    buf.readDouble(), buf.readDouble()));
        }
        int placeCount = buf.readVarInt();
        List<PlaceInfo> places = new ArrayList<>(placeCount);
        for (int i = 0; i < placeCount; i++) {
            UUID id = buf.readUUID();
            String name = buf.readUtf();
            UUID roadId = buf.readUUID();
            places.add(new PlaceInfo(id, name,
                    roadId.equals(new UUID(0, 0)) ? null : roadId,
                    buf.readDouble(), buf.readDouble(), buf.readInt(),
                    buf.readVarInt() - 1, buf.readVarInt()));
        }
        int routeCount = buf.readVarInt();
        List<RouteInfo> plannedRoutes = new ArrayList<>(routeCount);
        for (int i = 0; i < routeCount; i++) {
            String name = buf.readUtf();
            int color = buf.readInt();
            double length = buf.readDouble();
            int pointCount = buf.readVarInt();
            List<PointInfo> points = new ArrayList<>(pointCount);
            for (int j = 0; j < pointCount; j++) {
                points.add(new PointInfo(buf.readDouble(), buf.readDouble()));
            }
            plannedRoutes.add(new RouteInfo(name, color, length, points));
        }
        int vehicleCount = buf.readVarInt();
        List<Networking.VehicleEntry> vehicles = new ArrayList<>(vehicleCount);
        for (int i = 0; i < vehicleCount; i++) {
            UUID id = buf.readUUID();
            String shortId = buf.readUtf();
            double distance = buf.readDouble();
            String active = buf.readUtf();
            String bound = buf.readUtf();
            int status = buf.readVarInt();
            int direction = buf.readVarInt();
            double x = buf.readDouble();
            double z = buf.readDouble();
            float yaw = buf.readFloat();
            vehicles.add(new Networking.VehicleEntry(id, shortId, distance,
                    active.isEmpty() ? null : active,
                    bound.isEmpty() ? null : bound, status, direction, x, z, yaw));
        }
        UUID selected = buf.readUUID();
        UUID startPlace = buf.readUUID();
        UUID endPlace = buf.readUUID();
        String message = buf.readUtf();
        boolean open = buf.readBoolean();
        return new RoadDashboardDataPacket(roads, lanes, intersections, places,
                plannedRoutes, vehicles,
                selected.equals(new UUID(0, 0)) ? null : selected,
                startPlace.equals(new UUID(0, 0)) ? null : startPlace,
                endPlace.equals(new UUID(0, 0)) ? null : endPlace,
                message.isEmpty() ? null : message, open);
    }

    public static void handle(RoadDashboardDataPacket packet, Supplier<NetworkEvent.Context> ctx) {
        NetworkEvent.Context context = ctx.get();
        context.enqueueWork(() -> {
            if (context.getDirection() == NetworkDirection.PLAY_TO_CLIENT) {
                DistExecutor.unsafeRunWhenOn(Dist.CLIENT,
                        () -> () -> com.smartdrive.client.ClientRoadDashboard.receive(packet));
            }
        });
        context.setPacketHandled(true);
    }


    public static class RoadInfo {
        public final UUID id;
        public final String name;
        public final int color;
        public final double minX;
        public final double minZ;
        public final double maxX;
        public final double maxZ;
        public final int y;
        public final boolean oneWay;
        public final double laneWidth;
        public final double medianWidth;

        public RoadInfo(UUID id, String name, int color,
                        double minX, double minZ, double maxX, double maxZ,
                        int y, boolean oneWay, double laneWidth, double medianWidth) {
            this.id = id;
            this.name = name;
            this.color = color;
            this.minX = minX;
            this.minZ = minZ;
            this.maxX = maxX;
            this.maxZ = maxZ;
            this.y = y;
            this.oneWay = oneWay;
            this.laneWidth = laneWidth;
            this.medianWidth = medianWidth;
        }

        public double widthX() { return maxX - minX; }
        public double widthZ() { return maxZ - minZ; }
        public double centerX() { return (minX + maxX) * 0.5; }
        public double centerZ() { return (minZ + maxZ) * 0.5; }
        public boolean contains(double x, double z, double margin) {
            return x >= minX - margin && x <= maxX + margin
                    && z >= minZ - margin && z <= maxZ + margin;
        }
    }

    public static class LaneInfo {
        public final UUID roadId;
        public final int direction;
        public final int laneIndex;
        public final int side;
        public final int maneuvers;
        public final double x1;
        public final double z1;
        public final double x2;
        public final double z2;

        public LaneInfo(UUID roadId, int direction, int laneIndex, int side, int maneuvers,
                        double x1, double z1, double x2, double z2) {
            this.roadId = roadId;
            this.direction = direction;
            this.laneIndex = laneIndex;
            this.side = side;
            this.maneuvers = maneuvers;
            this.x1 = x1;
            this.z1 = z1;
            this.x2 = x2;
            this.z2 = z2;
        }
    }

    public static class IntersectionInfo {
        public final double minX;
        public final double minZ;
        public final double maxX;
        public final double maxZ;

        public IntersectionInfo(double minX, double minZ, double maxX, double maxZ) {
            this.minX = minX;
            this.minZ = minZ;
            this.maxX = maxX;
            this.maxZ = maxZ;
        }
    }

    public static class PlaceInfo {
        public final UUID id;
        public final String name;
        public final UUID roadId;
        public final double x;
        public final double z;
        public final int y;
        public final int direction;
        public final int laneIndex;

        public PlaceInfo(UUID id, String name, UUID roadId, double x, double z,
                         int y, int direction, int laneIndex) {
            this.id = id;
            this.name = name;
            this.roadId = roadId;
            this.x = x;
            this.z = z;
            this.y = y;
            this.direction = direction;
            this.laneIndex = laneIndex;
        }
    }

    public static class RouteInfo {
        public final String name;
        public final int color;
        public final double length;
        public final List<PointInfo> points;

        public RouteInfo(String name, int color, double length, List<PointInfo> points) {
            this.name = name;
            this.color = color;
            this.length = length;
            this.points = points;
        }
    }

    public static class PointInfo {
        public final double x;
        public final double z;

        public PointInfo(double x, double z) {
            this.x = x;
            this.z = z;
        }
    }
}

