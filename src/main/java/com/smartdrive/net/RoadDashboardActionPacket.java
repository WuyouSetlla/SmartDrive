package com.smartdrive.net;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.network.NetworkDirection;
import net.minecraftforge.network.NetworkEvent;

import java.util.UUID;
import java.util.function.Supplier;

/** 客户端 → 服务端：路网仪表盘操作。 */
public class RoadDashboardActionPacket {

    public static final int REQUEST = 0;
    public static final int CREATE = 1;
    public static final int UPDATE = 2;
    public static final int DELETE = 3;
    public static final int OPEN_VEHICLE_MANAGER = 4;
    public static final int OPEN_DASHBOARD = 5;
    public static final int CREATE_PLACE = 6;
    public static final int DELETE_PLACE = 7;
    public static final int PLAN_ROUTE = 8;
    public static final int BIND_ROUTE = 9;
    public static final int BIND_RANDOM = 10;
    public static final int CLEAR_ROUTE = 11;
    public static final int CYCLE_LANE = 12;
    public static final int FLIP_LANE_DIRECTION = 13;
    public static final int BIND_VEHICLE = 14;
    public static final int START_VEHICLE = 15;
    public static final int CONTINUE_VEHICLE = 16;
    public static final int SET_LANE_MANEUVER = 17;
    public static final int RESET_LANE = 18;

    public final int action;
    public final UUID roadId;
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
    public final UUID startPlaceId;
    public final UUID endPlaceId;
    public final int laneDirection;
    public final int laneIndex;
    public final int laneSide;

    public RoadDashboardActionPacket(int action, UUID roadId, String name, int color,
                                     double minX, double minZ, double maxX, double maxZ,
                                     int y, boolean oneWay, double laneWidth, double medianWidth) {
        this(action, roadId, name, color, minX, minZ, maxX, maxZ, y,
                oneWay, laneWidth, medianWidth, null, null, 0, 0, 0);
    }

    public RoadDashboardActionPacket(int action, UUID roadId, String name, int color,
                                     double minX, double minZ, double maxX, double maxZ,
                                     int y, boolean oneWay, double laneWidth, double medianWidth,
                                     UUID startPlaceId, UUID endPlaceId) {
        this(action, roadId, name, color, minX, minZ, maxX, maxZ, y,
                oneWay, laneWidth, medianWidth, startPlaceId, endPlaceId, 0, 0, 0);
    }

    public RoadDashboardActionPacket(int action, UUID roadId, String name, int color,
                                     double minX, double minZ, double maxX, double maxZ,
                                     int y, boolean oneWay, double laneWidth, double medianWidth,
                                     UUID startPlaceId, UUID endPlaceId,
                                     int laneDirection, int laneIndex) {
        this(action, roadId, name, color, minX, minZ, maxX, maxZ, y,
                oneWay, laneWidth, medianWidth, startPlaceId, endPlaceId,
                laneDirection, laneIndex, 0);
    }

    public RoadDashboardActionPacket(int action, UUID roadId, String name, int color,
                                     double minX, double minZ, double maxX, double maxZ,
                                     int y, boolean oneWay, double laneWidth, double medianWidth,
                                     UUID startPlaceId, UUID endPlaceId,
                                     int laneDirection, int laneIndex, int laneSide) {
        this.action = action;
        this.roadId = roadId;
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
        this.startPlaceId = startPlaceId;
        this.endPlaceId = endPlaceId;
        this.laneDirection = laneDirection;
        this.laneIndex = laneIndex;
        this.laneSide = laneSide;
    }

    public static RoadDashboardActionPacket request() {
        return new RoadDashboardActionPacket(REQUEST, null, "", 0,
                0, 0, 0, 0, 0, false, 4, 0);
    }

    public static RoadDashboardActionPacket openVehicleManager() {
        return new RoadDashboardActionPacket(OPEN_VEHICLE_MANAGER, null, "", 0,
                0, 0, 0, 0, 0, false, 4, 0);
    }

    public static RoadDashboardActionPacket openDashboard() {
        return new RoadDashboardActionPacket(OPEN_DASHBOARD, null, "", 0,
                0, 0, 0, 0, 0, false, 4, 0);
    }

    public void encode(FriendlyByteBuf buf) {
        buf.writeVarInt(action);
        buf.writeUUID(roadId == null ? new UUID(0, 0) : roadId);
        buf.writeUtf(name == null ? "" : name);
        buf.writeInt(color);
        buf.writeDouble(minX);
        buf.writeDouble(minZ);
        buf.writeDouble(maxX);
        buf.writeDouble(maxZ);
        buf.writeInt(y);
        buf.writeBoolean(oneWay);
        buf.writeDouble(laneWidth);
        buf.writeDouble(medianWidth);
        buf.writeUUID(startPlaceId == null ? new UUID(0, 0) : startPlaceId);
        buf.writeUUID(endPlaceId == null ? new UUID(0, 0) : endPlaceId);
        buf.writeVarInt(laneDirection + 1);
        buf.writeVarInt(laneIndex);
        buf.writeVarInt(laneSide + 1);
    }

    public static RoadDashboardActionPacket decode(FriendlyByteBuf buf) {
        int action = buf.readVarInt();
        UUID id = buf.readUUID();
        return new RoadDashboardActionPacket(action,
                id.equals(new UUID(0, 0)) ? null : id,
                buf.readUtf(), buf.readInt(),
                buf.readDouble(), buf.readDouble(), buf.readDouble(), buf.readDouble(),
                buf.readInt(), buf.readBoolean(), buf.readDouble(), buf.readDouble(),
                uuidOrNull(buf.readUUID()), uuidOrNull(buf.readUUID()),
                buf.readVarInt() - 1, buf.readVarInt(), buf.readVarInt() - 1);
    }

    private static UUID uuidOrNull(UUID id) {
        return id.equals(new UUID(0, 0)) ? null : id;
    }

    public static void handle(RoadDashboardActionPacket packet, Supplier<NetworkEvent.Context> ctx) {
        NetworkEvent.Context context = ctx.get();
        context.enqueueWork(() -> {
            if (context.getDirection() == NetworkDirection.PLAY_TO_SERVER) {
                ServerPlayer player = context.getSender();
                if (player != null) {
                    com.smartdrive.road.RoadDashboardService.handle(player, packet);
                }
            }
        });
        context.setPacketHandled(true);
    }
}
