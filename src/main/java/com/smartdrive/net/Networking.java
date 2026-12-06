package com.smartdrive.net;

import com.smartdrive.SmartDrive;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.network.NetworkDirection;
import net.minecraftforge.network.NetworkEvent;
import net.minecraftforge.network.NetworkRegistry;
import net.minecraftforge.network.PacketDistributor;
import net.minecraftforge.network.simple.SimpleChannel;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;

/**
 * 网络通道：服务端 → 客户端批量同步所有自动驾驶车辆状态。
 */
public class Networking {

    private static final String PROTOCOL_VERSION = "16";
    public static final SimpleChannel CHANNEL = NetworkRegistry.newSimpleChannel(
            new ResourceLocation(SmartDrive.MODID, "main"),
            () -> PROTOCOL_VERSION,
            PROTOCOL_VERSION::equals,
            PROTOCOL_VERSION::equals
    );

    private static int id = 0;

    public static void register() {
        CHANNEL.registerMessage(id++, AutoDriveStatePacket.class,
                AutoDriveStatePacket::encode,
                AutoDriveStatePacket::decode,
                AutoDriveStatePacket::handle);
        CHANNEL.registerMessage(id++, VehicleManagerDataPacket.class,
                VehicleManagerDataPacket::encode,
                VehicleManagerDataPacket::decode,
                VehicleManagerDataPacket::handle);
        CHANNEL.registerMessage(id++, VehicleManagerActionPacket.class,
                VehicleManagerActionPacket::encode,
                VehicleManagerActionPacket::decode,
                VehicleManagerActionPacket::handle);
        CHANNEL.registerMessage(id++, RoadDashboardDataPacket.class,
                RoadDashboardDataPacket::encode,
                RoadDashboardDataPacket::decode,
                RoadDashboardDataPacket::handle);
        CHANNEL.registerMessage(id++, RoadDashboardActionPacket.class,
                RoadDashboardActionPacket::encode,
                RoadDashboardActionPacket::decode,
                RoadDashboardActionPacket::handle);
    }

    /** 批量广播所有自动驾驶车辆；空列表表示全部停止。 */
    public static void broadcast(List<VehicleSnapshot> vehicles) {
        CHANNEL.send(PacketDistributor.ALL.noArg(),
                new AutoDriveStatePacket(vehicles == null ? Collections.emptyList() : vehicles));
    }

    /** 向单个玩家发送车辆列表 GUI 数据。 */
    public static void sendToPlayer(ServerPlayer player, VehicleManagerDataPacket packet) {
        CHANNEL.send(PacketDistributor.PLAYER.with(() -> player), packet);
    }

    /** 向单个玩家发送路网仪表盘数据。 */
    public static void sendToPlayer(ServerPlayer player, RoadDashboardDataPacket packet) {
        CHANNEL.send(PacketDistributor.PLAYER.with(() -> player), packet);
    }

    /** 客户端向服务端发送车辆管理动作。 */
    public static void sendToServer(VehicleManagerActionPacket packet) {
        CHANNEL.sendToServer(packet);
    }

    /** 客户端向服务端发送路网仪表盘动作。 */
    public static void sendToServer(RoadDashboardActionPacket packet) {
        CHANNEL.sendToServer(packet);
    }

    /** 单辆车的同步状态。 */
    public static class VehicleSnapshot {
        public final UUID vehicleId;
        public final double speed;
        public final boolean turningLeft;
        public final boolean turningRight;
        public final boolean engineRunning;
        public final double engineRpm;

        public VehicleSnapshot(UUID vehicleId, double speed,
                               boolean turningLeft, boolean turningRight,
                               boolean engineRunning, double engineRpm) {
            this.vehicleId = vehicleId;
            this.speed = speed;
            this.turningLeft = turningLeft;
            this.turningRight = turningRight;
            this.engineRunning = engineRunning;
            this.engineRpm = engineRpm;
        }
    }

    /** 批量状态包。 */
    public static class AutoDriveStatePacket {
        public final List<VehicleSnapshot> vehicles;

        public AutoDriveStatePacket(List<VehicleSnapshot> vehicles) {
            this.vehicles = vehicles;
        }

        public void encode(net.minecraft.network.FriendlyByteBuf buf) {
            buf.writeVarInt(vehicles.size());
            for (VehicleSnapshot vehicle : vehicles) {
                buf.writeUUID(vehicle.vehicleId);
                buf.writeDouble(vehicle.speed);
                buf.writeBoolean(vehicle.turningLeft);
                buf.writeBoolean(vehicle.turningRight);
                buf.writeBoolean(vehicle.engineRunning);
                buf.writeDouble(vehicle.engineRpm);
            }
        }

        public static AutoDriveStatePacket decode(net.minecraft.network.FriendlyByteBuf buf) {
            int size = buf.readVarInt();
            List<VehicleSnapshot> vehicles = new ArrayList<>(size);
            for (int i = 0; i < size; i++) {
                UUID vehicleId = buf.readUUID();
                double speed = buf.readDouble();
                boolean left = buf.readBoolean();
                boolean right = buf.readBoolean();
                boolean engineRunning = buf.readBoolean();
                double engineRpm = buf.readDouble();
                vehicles.add(new VehicleSnapshot(vehicleId, speed, left, right,
                        engineRunning, engineRpm));
            }
            return new AutoDriveStatePacket(vehicles);
        }

        public static void handle(AutoDriveStatePacket packet, Supplier<NetworkEvent.Context> ctx) {
            NetworkEvent.Context context = ctx.get();
            context.enqueueWork(() -> {
                if (context.getDirection() == NetworkDirection.PLAY_TO_CLIENT) {
                    com.smartdrive.iv.AutoPilotVehicleTracker.receiveFromServer(packet.vehicles);
                }
            });
            context.setPacketHandled(true);
        }
    }

    /** 车辆列表 GUI 的单辆车数据。 */
    public static class VehicleEntry {
        public final UUID vehicleId;
        public final String shortId;
        public final double distance;
        public final String activeRoute;
        public final String boundRoute;
        public final int status;
        public final int direction;
        /** 车辆世界坐标与朝向，用于路网地图车辆符号。 */
        public final double x;
        public final double z;
        public final float yaw;

        public VehicleEntry(UUID vehicleId, String shortId, double distance,
                            String activeRoute, String boundRoute,
                            int status, int direction,
                            double x, double z, float yaw) {
            this.vehicleId = vehicleId;
            this.shortId = shortId;
            this.distance = distance;
            this.activeRoute = activeRoute;
            this.boundRoute = boundRoute;
            this.status = status;
            this.direction = direction;
            this.x = x;
            this.z = z;
            this.yaw = yaw;
        }
    }

    /** 服务端 → 客户端：车辆列表 + 路线列表 + GUI 状态。 */
    public static class VehicleManagerDataPacket {
        public final List<VehicleEntry> vehicles;
        public final List<String> routes;
        public final List<Integer> routeColors;
        public final String selectedRoute;
        public final String message;
        public final boolean openScreen;

        public VehicleManagerDataPacket(List<VehicleEntry> vehicles, List<String> routes,
                                        List<Integer> routeColors,
                                        String selectedRoute, String message, boolean openScreen) {
            this.vehicles = vehicles;
            this.routes = routes;
            this.routeColors = routeColors;
            this.selectedRoute = selectedRoute;
            this.message = message;
            this.openScreen = openScreen;
        }

        public void encode(net.minecraft.network.FriendlyByteBuf buf) {
            buf.writeVarInt(vehicles.size());
            for (VehicleEntry entry : vehicles) {
                buf.writeUUID(entry.vehicleId);
                buf.writeUtf(entry.shortId);
                buf.writeDouble(entry.distance);
                buf.writeUtf(entry.activeRoute == null ? "" : entry.activeRoute);
                buf.writeUtf(entry.boundRoute == null ? "" : entry.boundRoute);
                buf.writeVarInt(entry.status);
                buf.writeVarInt(entry.direction);
                buf.writeDouble(entry.x);
                buf.writeDouble(entry.z);
                buf.writeFloat(entry.yaw);
            }
            buf.writeVarInt(routes.size());
            for (String route : routes) {
                buf.writeUtf(route);
            }
            buf.writeVarInt(routeColors.size());
            for (int color : routeColors) {
                buf.writeInt(color);
            }
            buf.writeUtf(selectedRoute == null ? "" : selectedRoute);
            buf.writeUtf(message == null ? "" : message);
            buf.writeBoolean(openScreen);
        }

        public static VehicleManagerDataPacket decode(net.minecraft.network.FriendlyByteBuf buf) {
            int vehicleCount = buf.readVarInt();
            List<VehicleEntry> vehicles = new ArrayList<>(vehicleCount);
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
                vehicles.add(new VehicleEntry(id, shortId, distance,
                        active.isEmpty() ? null : active,
                        bound.isEmpty() ? null : bound,
                        status, direction, x, z, yaw));
            }
            int routeCount = buf.readVarInt();
            List<String> routes = new ArrayList<>(routeCount);
            for (int i = 0; i < routeCount; i++) {
                routes.add(buf.readUtf());
            }
            int colorCount = buf.readVarInt();
            List<Integer> routeColors = new ArrayList<>(colorCount);
            for (int i = 0; i < colorCount; i++) {
                routeColors.add(buf.readInt());
            }
            String selected = buf.readUtf();
            String message = buf.readUtf();
            boolean open = buf.readBoolean();
            return new VehicleManagerDataPacket(vehicles, routes, routeColors,
                    selected.isEmpty() ? null : selected,
                    message.isEmpty() ? null : message, open);
        }

        public static void handle(VehicleManagerDataPacket packet, Supplier<NetworkEvent.Context> ctx) {
            NetworkEvent.Context context = ctx.get();
            context.enqueueWork(() -> {
                if (context.getDirection() == NetworkDirection.PLAY_TO_CLIENT) {
                    DistExecutor.unsafeRunWhenOn(Dist.CLIENT,
                            () -> () -> com.smartdrive.client.ClientVehicleManager.receive(packet));
                }
            });
            context.setPacketHandled(true);
        }
    }


    /** 客户端 → 服务端：车辆管理动作。 */
    public static class VehicleManagerActionPacket {
        public static final int BIND = 0;
        public static final int START = 1;
        public static final int STOP = 2;
        public static final int SHOW_ROUTE = 3;
        public static final int REFRESH = 4;
        public static final int CONTINUE = 5;
        public static final int SELECT_ROUTE = 6;
        public static final int CREATE_ROUTE = 7;
        public static final int START_ALL = 8;
        public static final int UNBIND = 9;
        public static final int SET_ROUTE_COLOR = 10;
        public static final int DELETE_ROUTE = 11;

        public final int action;
        public final UUID vehicleId;
        public final String routeName;
        public final int color;

        public VehicleManagerActionPacket(int action, UUID vehicleId, String routeName) {
            this(action, vehicleId, routeName, -1);
        }

        public VehicleManagerActionPacket(int action, UUID vehicleId, String routeName, int color) {
            this.action = action;
            this.vehicleId = vehicleId;
            this.routeName = routeName;
            this.color = color;
        }

        public void encode(net.minecraft.network.FriendlyByteBuf buf) {
            buf.writeVarInt(action);
            buf.writeUUID(vehicleId == null ? new UUID(0, 0) : vehicleId);
            buf.writeUtf(routeName == null ? "" : routeName);
            buf.writeInt(color);
        }

        public static VehicleManagerActionPacket decode(net.minecraft.network.FriendlyByteBuf buf) {
            int action = buf.readVarInt();
            UUID id = buf.readUUID();
            String route = buf.readUtf();
            int color = buf.readInt();
            return new VehicleManagerActionPacket(action,
                    id.equals(new UUID(0, 0)) ? null : id,
                    route.isEmpty() ? null : route, color);
        }

        public static void handle(VehicleManagerActionPacket packet, Supplier<NetworkEvent.Context> ctx) {
            NetworkEvent.Context context = ctx.get();
            context.enqueueWork(() -> {
                if (context.getDirection() == NetworkDirection.PLAY_TO_SERVER) {
                    ServerPlayer player = context.getSender();
                    if (player != null) {
                        com.smartdrive.SmartDriveCommands.handleVehicleManagerAction(
                                player, packet.action, packet.vehicleId,
                                packet.routeName, packet.color);
                    }
                }
            });
            context.setPacketHandled(true);
        }
    }

}
