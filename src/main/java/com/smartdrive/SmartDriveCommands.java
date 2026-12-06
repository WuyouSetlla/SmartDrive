package com.smartdrive;

import com.mojang.brigadier.arguments.BoolArgumentType;
import com.mojang.logging.LogUtils;
import com.mojang.brigadier.arguments.DoubleArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.suggestion.SuggestionProvider;
import com.smartdrive.autopilot.Autopilot;
import com.smartdrive.iv.IVVehicleControl;
import com.smartdrive.net.Networking;
import com.smartdrive.route.Route;
import com.smartdrive.route.RouteNode;
import com.smartdrive.route.RouteSavedData;
import com.smartdrive.route.VehicleRouteState;
import minecrafttransportsimulator.entities.instances.EntityVehicleF_Physics;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.SharedSuggestionProvider;
import net.minecraft.core.particles.DustParticleOptions;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.event.RegisterCommandsEvent;
import org.joml.Vector3f;
import org.slf4j.Logger;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * /smartdrive 指令：路线管理与自动驾驶入口。
 *
 * M2 支持：
 * - 命名多路线并存
 * - 路线记录仪物品共用同一套路线数据
 * - 闭环、到站等待、区间限速
 */
public class SmartDriveCommands {

    private static final Logger LOGGER = LogUtils.getLogger();

    /** 每个世界的自动驾驶状态（key = 世界维度） */
    private static final Map<ResourceKey<Level>, WorldState> STATES = new HashMap<>();

    /** 每个玩家当前选中的路线名 */
    private static final Map<UUID, String> SELECTED_ROUTES = new HashMap<>();

    /** 路线名自动补全 */
    private static final SuggestionProvider<CommandSourceStack> ROUTE_SUGGESTIONS =
            (context, builder) -> SharedSuggestionProvider.suggest(
                    getState(context.getSource().getLevel()).data.names(), builder);

    /** 单个世界内的路线数据 + 多车自动驾驶状态 */
    private static class WorldState {
        RouteSavedData data;
        ServerLevel level;

        /** 正在自动驾驶的车辆：UUID → 路线/控制器 */
        final Map<UUID, ActiveVehicle> active = new HashMap<>();

        /** 车辆绑定路线、精确进度和状态：UUID → 持久化记录 */
        final Map<UUID, VehicleRouteState> vehicles = new HashMap<>();
    }

    /** 一辆正在自动驾驶的车。 */
    private static class ActiveVehicle {
        final EntityVehicleF_Physics vehicle;
        final Autopilot autopilot;
        final String routeName;
        final VehicleRouteState state;
        int deviationTicks = 0;
        int speedAbnormalTicks = 0;

        ActiveVehicle(EntityVehicleF_Physics vehicle, Autopilot autopilot,
                      String routeName, VehicleRouteState state) {
            this.vehicle = vehicle;
            this.autopilot = autopilot;
            this.routeName = routeName;
            this.state = state;
        }
    }

    /** 取得指定世界的状态（首次访问时加载存档） */
    private static WorldState getState(ServerLevel level) {
        WorldState state = STATES.computeIfAbsent(level.dimension(), k -> new WorldState());
        if (state.level != level) {
            state.level = level;
            state.data = level.getDataStorage()
                    .computeIfAbsent(RouteSavedData::load, RouteSavedData::new, RouteSavedData.dataName());
            state.vehicles.clear();
            state.vehicles.putAll(state.data.vehicleStates());
            // 世界重载后没有活动 Autopilot，行驶中状态归一为未开始；进度仍保留。
            for (Map.Entry<UUID, VehicleRouteState> entry : state.vehicles.entrySet()) {
                if (entry.getValue().status() == VehicleRouteState.STATUS_DRIVING) {
                    entry.getValue().setStatus(VehicleRouteState.STATUS_NOT_STARTED);
                    state.data.putVehicleState(entry.getKey(), entry.getValue());
                }
            }
        }
        return state;
    }

    /** 取得指令来源所在世界的状态 */
    private static WorldState getState(CommandSourceStack source) {
        return getState(source.getLevel());
    }

    /** 当前玩家选中的路线名（不存在时回退到 default）。 */
    public static String selectedRouteName(ServerPlayer player) {
        String name = SELECTED_ROUTES.get(player.getUUID());
        WorldState state = getState(player.serverLevel());
        if (name == null || !state.data.contains(name)) {
            name = "default";
            SELECTED_ROUTES.put(player.getUUID(), name);
        }
        return name;
    }

    /** 当前玩家选中的路线（不存在则创建 default）。 */
    public static Route getSelectedRoute(ServerPlayer player) {
        WorldState state = getState(player.serverLevel());
        return state.data.getOrCreate(selectedRouteName(player));
    }

    /** 路线记录仪：向当前选中路线添加一个路径点。 */
    public static String addRouteNode(ServerPlayer player, Vec3 pos) {
        WorldState state = getState(player.serverLevel());
        Route route = getSelectedRoute(player);
        if (isRouteActive(state, route.name())) {
            return "路线 \"" + route.name() + "\" 正在自动驾驶，请先停止对应车辆再编辑";
        }
        route.addNode(new RouteNode(pos.x, pos.y, pos.z));
        state.data.save(route);
        return String.format("已向路线 \"%s\" 添加路径点 %d：%.1f, %.1f, %.1f",
                route.name(), route.size(), pos.x, pos.y, pos.z);
    }

    /** 路线记录仪：删除当前选中路线的最后一个路径点。 */
    public static String removeLastRouteNode(ServerPlayer player) {
        WorldState state = getState(player.serverLevel());
        Route route = getSelectedRoute(player);
        if (isRouteActive(state, route.name())) {
            return "路线 \"" + route.name() + "\" 正在自动驾驶，请先停止对应车辆再编辑";
        }
        if (route.size() == 0) {
            return "路线 \"" + route.name() + "\" 为空，没有路径点可删除";
        }
        RouteNode removed = route.removeLast();
        state.data.save(route);
        return "已删除路线 \"" + route.name() + "\" 的最后一个路径点（"
                + String.format("%.1f, %.1f, %.1f", removed.x, removed.y, removed.z)
                + "），剩余 " + route.size() + " 个";
    }

    /** 注册指令树（由 SmartDrive 在 RegisterCommandsEvent 里调用） */
    private static boolean isRouteActive(WorldState state, String routeName) {
        return state.active.values().stream()
                .anyMatch(active -> routeName.equals(active.routeName));
    }

    public static void register(RegisterCommandsEvent event) {
        event.getDispatcher().register(
                Commands.literal("smartdrive")
                        .then(Commands.literal("route")
                                .then(Commands.literal("create")
                                        .then(Commands.argument("name", StringArgumentType.word())
                                                .executes(ctx -> createRoute(ctx.getSource(),
                                                        StringArgumentType.getString(ctx, "name")))))
                                .then(Commands.literal("delete")
                                        .then(Commands.argument("name", StringArgumentType.word())
                                                .suggests(ROUTE_SUGGESTIONS)
                                                .executes(ctx -> deleteRoute(ctx.getSource(),
                                                        StringArgumentType.getString(ctx, "name")))))
                                .then(Commands.literal("list")
                                        .executes(ctx -> listRoutes(ctx.getSource())))
                                .then(Commands.literal("select")
                                        .then(Commands.argument("name", StringArgumentType.word())
                                                .suggests(ROUTE_SUGGESTIONS)
                                                .executes(ctx -> selectRoute(ctx.getSource(),
                                                        StringArgumentType.getString(ctx, "name")))))
                                .then(Commands.literal("info")
                                        .executes(ctx -> infoRoute(ctx.getSource(), null))
                                        .then(Commands.argument("name", StringArgumentType.word())
                                                .suggests(ROUTE_SUGGESTIONS)
                                                .executes(ctx -> infoRoute(ctx.getSource(),
                                                        StringArgumentType.getString(ctx, "name")))))
                                .then(Commands.literal("show")
                                        .executes(ctx -> showRouteAtPlayer(ctx.getSource(), null))
                                        .then(Commands.argument("name", StringArgumentType.word())
                                                .suggests(ROUTE_SUGGESTIONS)
                                                .executes(ctx -> showRouteAtPlayer(ctx.getSource(),
                                                        StringArgumentType.getString(ctx, "name")))))
                                .then(Commands.literal("loop")
                                        .then(Commands.argument("value", BoolArgumentType.bool())
                                                .executes(ctx -> setLoop(ctx.getSource(),
                                                        BoolArgumentType.getBool(ctx, "value")))))
                                .then(Commands.literal("speed")
                                        .then(Commands.argument("kmh", DoubleArgumentType.doubleArg(0.0, 300.0))
                                                .executes(ctx -> setSpeed(ctx.getSource(),
                                                        DoubleArgumentType.getDouble(ctx, "kmh")))))
                                .then(Commands.literal("stop")
                                        .then(Commands.argument("seconds", DoubleArgumentType.doubleArg(0.0, 600.0))
                                                .executes(ctx -> setStop(ctx.getSource(),
                                                        DoubleArgumentType.getDouble(ctx, "seconds")))))
                                .then(Commands.literal("add")
                                        .executes(ctx -> addRouteAtPlayer(ctx.getSource())))
                                .then(Commands.literal("remove")
                                        .executes(ctx -> removeRouteAtPlayer(ctx.getSource())))
                                .then(Commands.literal("clear")
                                        .executes(ctx -> clearRoute(ctx.getSource()))))
                        .then(Commands.literal("addroute")
                                .executes(ctx -> addRouteAtPlayer(ctx.getSource())))
                        .then(Commands.literal("removeroute")
                                .executes(ctx -> removeRouteAtPlayer(ctx.getSource())))
                        .then(Commands.literal("clearroute")
                                .executes(ctx -> clearRoute(ctx.getSource())))
                        .then(Commands.literal("start")
                                .executes(ctx -> start(ctx.getSource(), null))
                                .then(Commands.argument("name", StringArgumentType.word())
                                        .suggests(ROUTE_SUGGESTIONS)
                                        .executes(ctx -> start(ctx.getSource(),
                                                StringArgumentType.getString(ctx, "name")))))
                        .then(Commands.literal("stop")
                                .executes(ctx -> stop(ctx.getSource())))
                        .then(Commands.literal("vehicle")
                                .then(Commands.literal("list")
                                        .executes(ctx -> listVehicles(ctx.getSource())))
                                .then(Commands.literal("bind")
                                        .then(Commands.argument("name", StringArgumentType.word())
                                                .suggests(ROUTE_SUGGESTIONS)
                                                .executes(ctx -> bindNearestVehicle(ctx.getSource(),
                                                        StringArgumentType.getString(ctx, "name")))))
                                .then(Commands.literal("start")
                                        .executes(ctx -> startNearestVehicle(ctx.getSource(), null))
                                        .then(Commands.argument("name", StringArgumentType.word())
                                                .suggests(ROUTE_SUGGESTIONS)
                                                .executes(ctx -> startNearestVehicle(ctx.getSource(),
                                                        StringArgumentType.getString(ctx, "name")))))
                                .then(Commands.literal("continue")
                                        .executes(ctx -> continueNearestVehicle(ctx.getSource(), null))
                                        .then(Commands.argument("name", StringArgumentType.word())
                                                .suggests(ROUTE_SUGGESTIONS)
                                                .executes(ctx -> continueNearestVehicle(ctx.getSource(),
                                                        StringArgumentType.getString(ctx, "name")))))
                                .then(Commands.literal("startall")
                                        .executes(ctx -> startAllCommand(ctx.getSource())))
                                .then(Commands.literal("unbind")
                                        .executes(ctx -> unbindNearestVehicle(ctx.getSource())))
                                .then(Commands.literal("stop")
                                        .executes(ctx -> stopNearestVehicle(ctx.getSource()))))
        );
    }

    // ---- 路线管理指令 ----

    private static int createRoute(CommandSourceStack source, String name) {
        WorldState state = getState(source);
        if (state.data.contains(name)) {
            source.sendFailure(Component.literal("路线 \"" + name + "\" 已存在"));
            return 0;
        }
        Route route = state.data.getOrCreate(name);
        state.data.save(route);
        if (source.getEntity() instanceof ServerPlayer player) {
            SELECTED_ROUTES.put(player.getUUID(), name);
        }
        source.sendSuccess(() -> Component.literal(
                "已创建路线 \"" + name + "\"，并设为当前路线。用路线记录仪右键记录路径点"), false);
        return 1;
    }

    private static int deleteRoute(CommandSourceStack source, String name) {
        WorldState state = getState(source);
        if (!state.data.contains(name)) {
            source.sendFailure(Component.literal("路线 \"" + name + "\" 不存在"));
            return 0;
        }
        boolean inUse = state.active.values().stream()
                .anyMatch(active -> name.equals(active.routeName));
        if (inUse) {
            source.sendFailure(Component.literal("路线 \"" + name + "\" 正在被自动驾驶使用，请先停止对应车辆"));
            return 0;
        }
        state.vehicles.entrySet().removeIf(entry -> name.equals(entry.getValue().routeName()));
        state.data.removeVehicleStatesForRoute(name);
        state.data.remove(name);
        SELECTED_ROUTES.values().removeIf(name::equals);
        source.sendSuccess(() -> Component.literal("已删除路线 \"" + name + "\""), false);
        return 1;
    }

    private static int listRoutes(CommandSourceStack source) {
        WorldState state = getState(source);
        List<String> names = state.data.names();
        if (names.isEmpty()) {
            source.sendSuccess(() -> Component.literal(
                    "当前世界还没有路线。先执行 /smartdrive route create <名字>"), false);
            return 1;
        }
        String selected = source.getEntity() instanceof ServerPlayer player
                ? selectedRouteName(player) : "default";
        StringBuilder builder = new StringBuilder("路线列表：");
        for (String name : names) {
            Route route = state.data.get(name);
            builder.append("\n").append(name.equals(selected) ? "▶ " : "  ")
                    .append(name).append("（").append(route.size()).append(" 点")
                    .append(route.loop() ? "，闭环" : "").append("）");
        }
        source.sendSuccess(() -> Component.literal(builder.toString()), false);
        return 1;
    }

    private static int selectRoute(CommandSourceStack source, String name) {
        WorldState state = getState(source);
        if (!state.data.contains(name)) {
            source.sendFailure(Component.literal("路线 \"" + name + "\" 不存在，先执行 /smartdrive route create " + name));
            return 0;
        }
        if (!(source.getEntity() instanceof ServerPlayer player)) {
            source.sendFailure(Component.literal("只有玩家可以切换当前路线"));
            return 0;
        }
        SELECTED_ROUTES.put(player.getUUID(), name);
        Route route = state.data.get(name);
        source.sendSuccess(() -> Component.literal("当前路线：" + name + "（" + route.size() + " 个路径点）"), false);
        return 1;
    }

    private static int infoRoute(CommandSourceStack source, String name) {
        WorldState state = getState(source);
        String routeName = name;
        if (routeName == null) {
            if (!(source.getEntity() instanceof ServerPlayer player)) {
                source.sendFailure(Component.literal("控制台请指定路线名：/smartdrive route info <名字>"));
                return 0;
            }
            routeName = selectedRouteName(player);
        }
        Route route = state.data.get(routeName);
        if (route == null) {
            source.sendFailure(Component.literal("路线 \"" + routeName + "\" 不存在"));
            return 0;
        }
        source.sendSuccess(() -> Component.literal("路线 \"" + route.name() + "\"："
                + route.size() + " 个路径点，" + (route.loop() ? "闭环" : "单程")), false);
        int limit = Math.min(route.size(), 15);
        for (int i = 0; i < limit; i++) {
            RouteNode node = route.get(i);
            int index = i;
            source.sendSuccess(() -> Component.literal(String.format(
                    "  #%d (%.1f, %.1f, %.1f) 限速=%.0fkm/h 停靠=%.1fs",
                    index + 1, node.x, node.y, node.z,
                    node.hasSpeedLimit() ? node.speedLimitKmh() : 0.0,
                    node.stopSeconds)), false);
        }
        if (route.size() > limit) {
            source.sendSuccess(() -> Component.literal("  ... 其余 " + (route.size() - limit) + " 个路径点省略"), false);
        }
        return 1;
    }

    private static int setLoop(CommandSourceStack source, boolean loop) {
        Route route = getSelectedRoute(source);
        route.setLoop(loop);
        getState(source).data.save(route);
        source.sendSuccess(() -> Component.literal("路线 \"" + route.name() + "\" 已设为"
                + (loop ? "闭环运行" : "单程运行")), false);
        return 1;
    }

    private static int setSpeed(CommandSourceStack source, double kmh) {
        Route route = getSelectedRoute(source);
        if (route.size() == 0) {
            source.sendFailure(Component.literal("路线 \"" + route.name() + "\" 还没有路径点"));
            return 0;
        }
        // 1 方块/tick = 20 m/s = 72 km/h
        double value = Math.max(0.0, kmh / 72.0);
        RouteNode node = route.get(route.size() - 1);
        node.speedLimit = value;
        getState(source).data.save(route);
        source.sendSuccess(() -> Component.literal(kmh <= 0.0
                ? "已清除最后一个路径点的限速"
                : String.format("最后一个路径点限速已设为 %.0f km/h（驶向该点的路段生效）", kmh)), false);
        return 1;
    }

    private static int setStop(CommandSourceStack source, double seconds) {
        Route route = getSelectedRoute(source);
        if (route.size() == 0) {
            source.sendFailure(Component.literal("路线 \"" + route.name() + "\" 还没有路径点"));
            return 0;
        }
        RouteNode node = route.get(route.size() - 1);
        node.stopSeconds = Math.max(0.0, seconds);
        getState(source).data.save(route);
        source.sendSuccess(() -> Component.literal(seconds <= 0.0
                ? "已取消最后一个路径点的停靠等待"
                : String.format("最后一个路径点已设为停靠点：等待 %.1f 秒", seconds)), false);
        return 1;
    }

    private static Route getSelectedRoute(CommandSourceStack source) {
        if (!(source.getEntity() instanceof ServerPlayer player)) {
            // 控制台调用时回退到 default
            return getState(source).data.getOrCreate("default");
        }
        return getSelectedRoute(player);
    }

    private static int addRouteAtPlayer(CommandSourceStack source) {
        if (!(source.getEntity() instanceof ServerPlayer player)) {
            source.sendFailure(Component.literal("必须是玩家才能记录路径点"));
            return 0;
        }
        Vec3 pos = player.position();
        String message = addRouteNode(player, pos);
        source.sendSuccess(() -> Component.literal(message), false);
        return 1;
    }

    private static int removeRouteAtPlayer(CommandSourceStack source) {
        if (!(source.getEntity() instanceof ServerPlayer player)) {
            source.sendFailure(Component.literal("必须是玩家才能删除路径点"));
            return 0;
        }
        String message = removeLastRouteNode(player);
        source.sendSuccess(() -> Component.literal(message), false);
        return 1;
    }

    private static int clearRoute(CommandSourceStack source) {
        WorldState state = getState(source);
        Route route = getSelectedRoute(source);
        if (isRouteActive(state, route.name())) {
            source.sendFailure(Component.literal("路线 \"" + route.name() + "\" 正在自动驾驶，请先停止对应车辆再编辑"));
            return 0;
        }
        if (route.size() == 0) {
            source.sendFailure(Component.literal("路线 \"" + route.name() + "\" 已经是空的"));
            return 0;
        }
        route.clear();
        state.data.save(route);
        source.sendSuccess(() -> Component.literal("已清空路线 \"" + route.name() + "\""), false);
        return 1;
    }

    // ---- 自动驾驶 ----

    // ---- 自动驾驶（多车） ----

    private enum StartMode { START, CONTINUE, AUTO }

    private static final double DEVIATION_DIST = 12.0;
    private static final int DEVIATION_TICKS = 40;

    private static VehicleRouteState stateOf(WorldState state, UUID vehicleId) {
        return state.vehicles.get(vehicleId);
    }

    private static boolean hasProgress(VehicleRouteState record) {
        return record != null && (record.currentIndex() > 0 || record.segmentT() > 0.0);
    }

    private static void saveRecord(WorldState state, UUID vehicleId, VehicleRouteState record) {
        state.vehicles.put(vehicleId, record);
        if (state.data != null) {
            state.data.putVehicleState(vehicleId, record);
        }
    }

    private static void removeRecord(WorldState state, UUID vehicleId) {
        state.vehicles.remove(vehicleId);
        if (state.data != null) {
            state.data.removeVehicleState(vehicleId);
        }
    }

    /** 从活动列表移除并保存状态。 */
    private static void finishActive(WorldState state, ActiveVehicle active, int status) {
        state.active.remove(active.vehicle.uniqueUUID);
        VehicleRouteState record = active.state;
        record.setStatus(status);
        if (status == VehicleRouteState.STATUS_COMPLETED) {
            // 正向完成后切到配对反向路线；反向完成后再切回正向。
            record.toggleDirection();
            record.setCurrentIndex(0);
            record.setSegmentT(0);
        }
        saveRecord(state, active.vehicle.uniqueUUID, record);
        if (active.vehicle.isValid) {
            IVVehicleControl.hardStop(active.vehicle);
            IVVehicleControl.setTurnSignals(active.vehicle, false, false);
        }
    }

    /** /smartdrive start：从路线起点方向启动最近的空闲车辆。 */
    private static int start(CommandSourceStack source, String routeName) {
        WorldState state = getState(source);
        ServerPlayer player = source.getEntity() instanceof ServerPlayer p ? p : null;
        String name = routeName;
        if (name == null) {
            if (player == null) {
                source.sendFailure(Component.literal("控制台请指定路线名：/smartdrive start <名字>"));
                return 0;
            }
            name = selectedRouteName(player);
        }
        Route route = requireUsableRoute(source, state, name);
        if (route == null) return 0;
        if (player != null) SELECTED_ROUTES.put(player.getUUID(), name);

        Vec3 anchor = new Vec3(route.get(0).x, route.get(0).y, route.get(0).z);
        EntityVehicleF_Physics vehicle = findNearestVehicleForRoute(
                state, source.getLevel(), name, anchor, true);
        if (vehicle == null) {
            source.sendFailure(Component.literal("附近没有可用的空闲 IV 车辆，或车辆已绑定其他路线"));
            return 0;
        }
        String message = beginVehicle(state, vehicle, name, StartMode.START);
        source.sendSuccess(() -> Component.literal(message), false);
        return 1;
    }

    /** /smartdrive stop：停止当前世界所有自动驾驶车辆，保留精确进度。 */
    private static int stop(CommandSourceStack source) {
        WorldState state = getState(source);
        int count = state.active.size();
        stopState(state);
        broadcastAll();
        source.sendSuccess(() -> Component.literal(count > 0
                ? "已停止 " + count + " 辆自动驾驶车辆（进度已保存）"
                : "当前世界没有正在运行的自动驾驶"), false);
        return 1;
    }

    /** /smartdrive vehicle stop：停止最近的一辆。 */
    private static int stopNearestVehicle(CommandSourceStack source) {
        WorldState state = getState(source);
        ActiveVehicle nearest = findNearestActive(state, source.getPosition());
        if (nearest == null) {
            source.sendFailure(Component.literal("附近没有正在自动驾驶的车辆"));
            return 0;
        }
        String id = nearest.vehicle.uniqueUUID.toString().substring(0, 8);
        finishActive(state, nearest, VehicleRouteState.STATUS_NOT_STARTED);
        broadcastAll();
        source.sendSuccess(() -> Component.literal("已停止车辆 [" + id + "]，进度已保存"), false);
        return 1;
    }

    private static void stopState(WorldState state) {
        for (ActiveVehicle active : new ArrayList<>(state.active.values())) {
            finishActive(state, active, VehicleRouteState.STATUS_NOT_STARTED);
        }
        state.active.clear();
    }

    /** /smartdrive vehicle list */
    private static int listVehicles(CommandSourceStack source) {
        WorldState state = getState(source);
        List<EntityVehicleF_Physics> vehicles = IVVehicleControl.getAllVehicles(source.getLevel());
        if (vehicles.isEmpty()) {
            source.sendSuccess(() -> Component.literal("当前世界没有 IV 车辆"), false);
            return 1;
        }
        Vec3 origin = source.getPosition();
        vehicles.sort((a, b) -> Double.compare(distanceSqr(a, origin), distanceSqr(b, origin)));

        StringBuilder builder = new StringBuilder("附近车辆：");
        int shown = 0;
        for (EntityVehicleF_Physics vehicle : vehicles) {
            if (!vehicle.isValid) continue;
            UUID id = vehicle.uniqueUUID;
            ActiveVehicle active = state.active.get(id);
            VehicleRouteState record = stateOf(state, id);
            builder.append("\n  [").append(id.toString(), 0, 8).append("] 距离 ")
                    .append(String.format("%.1f", Math.sqrt(distanceSqr(vehicle, origin)))).append(" 格  ");
            builder.append("状态=")
                    .append(VehicleRouteState.statusLabel(active != null
                            ? VehicleRouteState.STATUS_DRIVING
                            : record == null ? VehicleRouteState.STATUS_NOT_STARTED : record.status()));
            if (record != null && record.routeName() != null) {
                builder.append("  路线=").append(record.routeName());
                builder.append(record.direction() == VehicleRouteState.DIRECTION_REVERSE ? " ←" : " →");
            } else {
                builder.append("  未绑定");
            }
            shown++;
            if (shown >= 20) break;
        }
        final String text = builder.toString();
        source.sendSuccess(() -> Component.literal(text), false);
        return 1;
    }


    /** /smartdrive vehicle bind <路线>：只绑定最近的未绑定车辆。 */
    private static int bindNearestVehicle(CommandSourceStack source, String routeName) {
        WorldState state = getState(source);
        Route route = requireUsableRoute(source, state, routeName);
        if (route == null) return 0;
        EntityVehicleF_Physics vehicle = findNearestUnboundVehicle(
                state, source.getLevel(), source.getPosition(), true);
        if (vehicle == null) {
            source.sendFailure(Component.literal("附近没有未绑定且空闲的 IV 车辆"));
            return 0;
        }
        VehicleRouteState record = new VehicleRouteState(routeName);
        saveRecord(state, vehicle.uniqueUUID, record);
        if (source.getEntity() instanceof ServerPlayer player) {
            SELECTED_ROUTES.put(player.getUUID(), routeName);
        }
        source.sendSuccess(() -> Component.literal("已绑定车辆 ["
                + vehicle.uniqueUUID.toString().substring(0, 8)
                + "] → 路线 \"" + routeName + "\""), false);
        return 1;
    }

    /** GUI/指令共用：解绑车辆（运行中的车先停止并保存进度）。 */
    public static String unbindVehicle(ServerPlayer player, UUID vehicleId) {
        WorldState state = getState(player.serverLevel());
        EntityVehicleF_Physics vehicle = findVehicleById(state, vehicleId);
        if (vehicle == null) return "车辆不存在或未加载";
        ActiveVehicle active = state.active.get(vehicle.uniqueUUID);
        if (active != null) {
            finishActive(state, active, VehicleRouteState.STATUS_NOT_STARTED);
        }
        VehicleRouteState record = stateOf(state, vehicle.uniqueUUID);
        if (record == null) return "车辆本来就没有绑定路线";
        removeRecord(state, vehicle.uniqueUUID);
        broadcastAll();
        return "已解绑车辆 [" + vehicle.uniqueUUID.toString().substring(0, 8)
                + "]（原路线 \"" + record.routeName() + "\"）";
    }

    /** /smartdrive vehicle start [路线] */
    private static int startNearestVehicle(CommandSourceStack source, String routeName) {
        return startNearestVehicle(source, routeName, StartMode.START);
    }

    /** /smartdrive vehicle continue [路线] */
    private static int continueNearestVehicle(CommandSourceStack source, String routeName) {
        return startNearestVehicle(source, routeName, StartMode.CONTINUE);
    }

    private static int startNearestVehicle(CommandSourceStack source, String routeName, StartMode mode) {
        WorldState state = getState(source);
        String name = routeName;
        if (name == null && source.getEntity() instanceof ServerPlayer player) {
            name = selectedRouteName(player);
        }
        if (name == null) name = "default";
        Route route = requireUsableRoute(source, state, name);
        if (route == null) return 0;

        EntityVehicleF_Physics vehicle = findNearestVehicleForRoute(
                state, source.getLevel(), name, source.getPosition(), true);
        if (vehicle == null) {
            source.sendFailure(Component.literal("附近没有匹配该路线且空闲的 IV 车辆"));
            return 0;
        }
        String message = beginVehicle(state, vehicle, name, mode);
        source.sendSuccess(() -> Component.literal(message), false);
        return 1;
    }

    private static int startAllCommand(CommandSourceStack source) {
        if (!(source.getEntity() instanceof ServerPlayer player)) {
            source.sendFailure(Component.literal("只有玩家可以一键启动"));
            return 0;
        }
        String message = startAllVehicles(player);
        source.sendSuccess(() -> Component.literal(message), false);
        return 1;
    }

    private static int unbindNearestVehicle(CommandSourceStack source) {
        if (!(source.getEntity() instanceof ServerPlayer player)) {
            source.sendFailure(Component.literal("只有玩家可以解绑车辆"));
            return 0;
        }
        WorldState state = getState(player.serverLevel());
        EntityVehicleF_Physics nearest = null;
        double nearestDist = Double.MAX_VALUE;
        for (EntityVehicleF_Physics vehicle : IVVehicleControl.getAllVehicles(source.getLevel())) {
            if (!vehicle.isValid || stateOf(state, vehicle.uniqueUUID) == null) continue;
            double distance = distanceSqr(vehicle, source.getPosition());
            if (distance < nearestDist) {
                nearestDist = distance;
                nearest = vehicle;
            }
        }
        if (nearest == null) {
            source.sendFailure(Component.literal("附近没有已绑定路线的车辆"));
            return 0;
        }
        String message = unbindVehicle(player, nearest.uniqueUUID);
        source.sendSuccess(() -> Component.literal(message), false);
        return 1;
    }

    /** GUI“一键启动”：所有已绑定路线的车辆按自身状态开始/继续/返程。 */
    public static String startAllVehicles(ServerPlayer player) {
        WorldState state = getState(player.serverLevel());
        int started = 0;
        int skipped = 0;
        for (EntityVehicleF_Physics vehicle : IVVehicleControl.getAllVehicles(player.serverLevel())) {
            if (!vehicle.isValid) continue;
            VehicleRouteState record = stateOf(state, vehicle.uniqueUUID);
            if (record == null || record.routeName() == null) {
                skipped++;
                continue;
            }
            if (state.active.containsKey(vehicle.uniqueUUID)) continue;
            // 正向完成后可以自动启动配对反向路线；
            // 反向完成后停在起点附近，不再自动切回正向，避免端点重复掉头。
            if (record.status() == VehicleRouteState.STATUS_COMPLETED
                    && record.direction() == VehicleRouteState.DIRECTION_FORWARD) {
                skipped++;
                continue;
            }
            StartMode mode;
            if (record.status() == VehicleRouteState.STATUS_COMPLETED) {
                mode = StartMode.CONTINUE;
            } else if (record.status() == VehicleRouteState.STATUS_ABNORMAL) {
                mode = StartMode.START;
            } else if (hasProgress(record)) {
                mode = StartMode.CONTINUE;
            } else {
                mode = StartMode.START;
            }
            beginVehicle(state, vehicle, record.routeName(), mode);
            if (state.active.containsKey(vehicle.uniqueUUID)) {
                started++;
            }
        }
        broadcastAll();
        return "一键启动完成：启动/继续 " + started + " 辆，跳过 " + skipped + " 辆（未绑定或已完成）";
    }

    /** 兼容物品潜行右键：停止最近车辆。 */
    public static String manageNearestVehicle(ServerPlayer player, boolean sneak) {
        WorldState state = getState(player.serverLevel());
        if (!sneak) {
            return "请使用车辆管理器界面选择路线和车辆";
        }
        ActiveVehicle nearest = findNearestActive(state, player.position());
        if (nearest == null) {
            return "附近没有正在自动驾驶的车辆";
        }
        String id = nearest.vehicle.uniqueUUID.toString().substring(0, 8);
        finishActive(state, nearest, VehicleRouteState.STATUS_NOT_STARTED);
        broadcastAll();
        return "已停止车辆 [" + id + "]，进度已保存";
    }


    /**
     * 启动/继续一辆车。
     * START：未开始/手动停止 -> 先切入路线最近点；已完成 -> 反向切入。
     * CONTINUE：有精确进度 -> 直接使用保存的目标节点；已完成 -> 反向切入。
     */
    private static String beginVehicle(WorldState state, EntityVehicleF_Physics vehicle,
                                       String requestedRouteName, StartMode mode) {
        if (vehicle == null || !vehicle.isValid) return "车辆不存在或未加载";
        if (vehicle.engines == null || vehicle.engines.isEmpty()) return "车辆没有引擎";

        UUID vehicleId = vehicle.uniqueUUID;
        VehicleRouteState record = stateOf(state, vehicleId);
        String routeName;
        if (record != null) {
            routeName = record.routeName();
            if (requestedRouteName != null && !requestedRouteName.equals(routeName)) {
                return "车辆已绑定路线 \"" + routeName + "\"，请先解绑后再换路线";
            }
        } else {
            routeName = requestedRouteName;
            if (routeName == null) return "车辆尚未绑定路线";
            record = new VehicleRouteState(routeName);
        }

        // 多路线绑定：每次出发随机选择一条，出发后仍可在车辆页看到本次实际路线。
        if (mode == StartMode.START && !record.routeVariants().isEmpty()) {
            java.util.List<String> variants = record.routeVariants();
            String chosen = variants.get(java.util.concurrent.ThreadLocalRandom.current()
                    .nextInt(variants.size()));
            if (state.data.get(chosen) != null) {
                routeName = chosen;
                record.setRouteName(chosen);
            }
        }

        Route baseRoute = state.data.get(routeName);
        if (baseRoute == null || baseRoute.size() < 2) {
            return "路线 \"" + routeName + "\" 不存在或路径点不足 2 个";
        }
        if (routeName.startsWith("路网 ") && baseRoute.plannerVersion() < 7) {
            return "路线 \"" + routeName
                    + "\" 是旧版路网规划（路口曲线会绕圈），请删除旧路线并在路网仪表盘重新规划";
        }

        ActiveVehicle old = state.active.get(vehicleId);
        if (old != null) {
            finishActive(state, old, VehicleRouteState.STATUS_NOT_STARTED);
        }

        int direction = record.direction();
        String activeRouteName = routeName;
        Route activeRoute = baseRoute;
        if (direction == VehicleRouteState.DIRECTION_REVERSE) {
            String reverseName = baseRoute.reverseRouteName();
            activeRouteName = reverseName;
            activeRoute = reverseName.isBlank() ? null : state.data.get(reverseName);
            if (activeRoute == null || activeRoute.size() < 2) {
                return "路线「" + routeName
                        + "」没有可用的反向路线，请回到路网仪表盘重新规划双向路线";
            }
        }

        boolean completed = record.status() == VehicleRouteState.STATUS_COMPLETED;
        if (completed && record.direction() == VehicleRouteState.DIRECTION_FORWARD) {
            return "路线已完成，反向也已完成；请重新规划或明确选择路线";
        }
        boolean abnormal = record.status() == VehicleRouteState.STATUS_ABNORMAL;
        boolean exact = mode == StartMode.CONTINUE && !completed && !abnormal && hasProgress(record);

        Autopilot autopilot = exact
                ? new Autopilot(activeRoute, record.currentIndex())
                : new Autopilot(activeRoute, vehicle.position);

        record.setStatus(VehicleRouteState.STATUS_DRIVING);
        if (!exact) {
            record.setCurrentIndex(autopilot.getCurrentIndex());
            record.setSegmentT(0.0);
        }
        saveRecord(state, vehicleId, record);
        state.active.put(vehicleId, new ActiveVehicle(vehicle, autopilot, activeRouteName, record));
        IVVehicleControl.refuelAndStart(vehicle);
        broadcastAll();

        String id = vehicleId.toString().substring(0, 8);
        if (completed) {
            return String.format("返程自动驾驶：车辆 [%s] → 路线 \"%s\"（%s，从终点向起点）",
                    id, routeName, direction == VehicleRouteState.DIRECTION_REVERSE ? "反向" : "正向");
        }
        if (exact) {
            return String.format("继续自动驾驶：车辆 [%s] → 路线 \"%s\"（精确进度：节点 %d）",
                    id, routeName, record.currentIndex());
        }
        return String.format("开始自动驾驶：车辆 [%s] → 路线 \"%s\"（先切入最近路线点）",
                id, routeName);
    }


    private static Route requireUsableRoute(CommandSourceStack source, WorldState state, String name) {
        Route route = state.data.get(name);
        if (route == null) {
            source.sendFailure(Component.literal("路线 \"" + name + "\" 不存在"));
            return null;
        }
        if (route.size() < 2) {
            source.sendFailure(Component.literal("路线 \"" + name + "\" 至少需要 2 个路径点"));
            return null;
        }
        return route;
    }

    /** 找最近的、未绑定其他路线的空闲车辆。 */
    private static EntityVehicleF_Physics findNearestVehicleForRoute(WorldState state, ServerLevel level,
                                                                     String routeName, Vec3 anchor,
                                                                     boolean onlyFree) {
        List<EntityVehicleF_Physics> vehicles = IVVehicleControl.getAllVehicles(level);
        EntityVehicleF_Physics nearest = null;
        double nearestDist = Double.MAX_VALUE;
        for (EntityVehicleF_Physics vehicle : vehicles) {
            if (!vehicle.isValid) continue;
            if (vehicle.engines == null || vehicle.engines.isEmpty()) continue;
            if (onlyFree && state.active.containsKey(vehicle.uniqueUUID)) continue;
            VehicleRouteState record = stateOf(state, vehicle.uniqueUUID);
            if (record != null && !routeName.equals(record.routeName())) continue;
            double distance = distanceSqr(vehicle, anchor);
            if (distance < nearestDist) {
                nearestDist = distance;
                nearest = vehicle;
            }
        }
        return nearest;
    }

    private static EntityVehicleF_Physics findNearestUnboundVehicle(WorldState state, ServerLevel level,
                                                                     Vec3 anchor, boolean onlyFree) {
        List<EntityVehicleF_Physics> vehicles = IVVehicleControl.getAllVehicles(level);
        EntityVehicleF_Physics nearest = null;
        double nearestDist = Double.MAX_VALUE;
        for (EntityVehicleF_Physics vehicle : vehicles) {
            if (!vehicle.isValid) continue;
            if (vehicle.engines == null || vehicle.engines.isEmpty()) continue;
            if (stateOf(state, vehicle.uniqueUUID) != null) continue;
            if (onlyFree && state.active.containsKey(vehicle.uniqueUUID)) continue;
            double distance = distanceSqr(vehicle, anchor);
            if (distance < nearestDist) {
                nearestDist = distance;
                nearest = vehicle;
            }
        }
        return nearest;
    }

    private static ActiveVehicle findNearestActive(WorldState state, Vec3 anchor) {
        ActiveVehicle nearest = null;
        double nearestDist = Double.MAX_VALUE;
        for (ActiveVehicle active : state.active.values()) {
            if (active.vehicle == null || !active.vehicle.isValid) continue;
            double distance = distanceSqr(active.vehicle, anchor);
            if (distance < nearestDist) {
                nearestDist = distance;
                nearest = active;
            }
        }
        return nearest;
    }

    private static double distanceSqr(EntityVehicleF_Physics vehicle, Vec3 point) {
        double dx = vehicle.position.x - point.x;
        double dy = vehicle.position.y - point.y;
        double dz = vehicle.position.z - point.z;
        return dx * dx + dy * dy + dz * dz;
    }

    private static void notifyLevel(ServerLevel level, String message) {
        if (level == null || message == null) return;
        for (ServerPlayer player : level.players()) {
            player.displayClientMessage(Component.literal(message), false);
        }
    }

    private static EntityVehicleF_Physics findVehicleById(WorldState state, UUID vehicleId) {
        if (vehicleId == null || state.level == null) return null;
        for (EntityVehicleF_Physics vehicle : IVVehicleControl.getAllVehicles(state.level)) {
            if (vehicleId.equals(vehicle.uniqueUUID)) return vehicle;
        }
        return null;
    }

    /** 广播所有世界中所有自动驾驶车辆的最新状态。 */
    private static void broadcastAll() {
        List<Networking.VehicleSnapshot> snapshots = new ArrayList<>();
        for (WorldState state : STATES.values()) {
            for (ActiveVehicle active : state.active.values()) {
                EntityVehicleF_Physics vehicle = active.vehicle;
                if (vehicle == null || !vehicle.isValid) continue;
                snapshots.add(new Networking.VehicleSnapshot(
                        vehicle.uniqueUUID,
                        vehicle.velocity,
                        vehicle.turningLeft,
                        vehicle.turningRight,
                        IVVehicleControl.isAnyEngineRunning(vehicle),
                        IVVehicleControl.getMaxEngineRpm(vehicle)));
            }
        }
        Networking.broadcast(snapshots);
    }


    /**
     * 修复旧版本手动操作导致的燃料错配（最常见：柴油车被加了 gasoline）。
     */
    public static void repairVehicleFuels(ServerLevel level) {
        for (EntityVehicleF_Physics vehicle : IVVehicleControl.getAllVehicles(level)) {
            if (vehicle.engines == null || vehicle.engines.isEmpty()) continue;
            try {
                String expected = IVVehicleControl.getEngineFuelType(vehicle);
                String current = vehicle.fuelTank.getFluid();
                if (current == null || current.isEmpty()) continue;
                if (expected.equalsIgnoreCase(current)) continue;
                if (IVVehicleControl.isHydrocarbonFuel(expected)
                        && IVVehicleControl.isHydrocarbonFuel(current)) {
                    vehicle.fuelTank.manuallySet(expected, "mts", vehicle.fuelTank.getMaxLevel());
                    LOGGER.warn("SmartDrive repaired fuel mismatch for vehicle {}: {} -> {}",
                            vehicle.uniqueUUID, current, expected);
                } else if (!IVVehicleControl.isHydrocarbonFuel(expected)
                        && IVVehicleControl.isHydrocarbonFuel(current)) {
                    vehicle.fuelTank.clear();
                    LOGGER.warn("SmartDrive cleared invalid fuel for vehicle {}: {}",
                            vehicle.uniqueUUID, current);
                }
            } catch (Exception e) {
                LOGGER.warn("SmartDrive fuel repair failed: {}", e.toString());
            }
        }
    }

    /** 每 tick 驱动所有世界中的 Autopilot，并保存精确进度。 */
    private static int broadcastCounter = 0;

    public static void tickAutopilot() {
        boolean changed = false;

        for (WorldState state : STATES.values()) {
            Iterator<Map.Entry<UUID, ActiveVehicle>> iterator = state.active.entrySet().iterator();
            while (iterator.hasNext()) {
                ActiveVehicle active = iterator.next().getValue();
                EntityVehicleF_Physics vehicle = active.vehicle;

                if (vehicle == null || !vehicle.isValid) {
                    iterator.remove();
                    finishActive(state, active, VehicleRouteState.STATUS_ABNORMAL);
                    changed = true;
                    continue;
                }
                if (active.autopilot.isFailed()) {
                    notifyLevel(state.level, active.autopilot.getFailureMessage());
                    iterator.remove();
                    finishActive(state, active, VehicleRouteState.STATUS_ABNORMAL);
                    changed = true;
                    continue;
                }

                active.autopilot.tick(vehicle);

                if (active.autopilot.isFailed()) {
                    notifyLevel(state.level, active.autopilot.getFailureMessage());
                    iterator.remove();
                    finishActive(state, active, VehicleRouteState.STATUS_ABNORMAL);
                    changed = true;
                    continue;
                }
                if (active.autopilot.isFinished()) {
                    iterator.remove();
                    finishActive(state, active, VehicleRouteState.STATUS_COMPLETED);
                    changed = true;
                    continue;
                }

                // 保存精确进度：目标节点 + 当前段进度，不依赖最近段重算。
                active.state.setCurrentIndex(active.autopilot.getCurrentIndex());
                active.state.setSegmentT(active.autopilot.getProgressT(vehicle.position));
                active.state.setStatus(VehicleRouteState.STATUS_DRIVING);
                saveRecord(state, vehicle.uniqueUUID, active.state);

                // 偏离路线异常：连续 2 秒离当前路线段超过 12 格。
                if (active.autopilot.getRouteDeviation(vehicle.position) > DEVIATION_DIST) {
                    active.deviationTicks++;
                } else {
                    active.deviationTicks = 0;
                }
                if (active.deviationTicks > DEVIATION_TICKS) {
                    notifyLevel(state.level, "自动驾驶异常：车辆偏离路线过远，已停止并保存进度");
                    iterator.remove();
                    finishActive(state, active, VehicleRouteState.STATUS_ABNORMAL);
                    changed = true;
                    continue;
                }

                // 速度异常：持续超过规划上限较多，视为异常并停止保存进度。
                if (Math.abs(vehicle.velocity) > 6.0) {
                    active.speedAbnormalTicks++;
                } else {
                    active.speedAbnormalTicks = 0;
                }
                if (active.speedAbnormalTicks > 60) {
                    notifyLevel(state.level, "自动驾驶异常：车辆速度异常，已停止并保存进度");
                    iterator.remove();
                    finishActive(state, active, VehicleRouteState.STATUS_ABNORMAL);
                    changed = true;
                }
            }
        }

        broadcastCounter++;
        if (changed || broadcastCounter % 5 == 0) {
            broadcastAll();
        }
    }

    /** 服务器停止/重载时清空所有世界状态（进度已保存在 RouteSavedData）。 */
    public static void clearAll() {
        for (WorldState state : STATES.values()) {
            stopState(state);
        }
        STATES.clear();
        VISUALIZATIONS.clear();
        Networking.broadcast(new ArrayList<>());
    }

    /** 维度卸载时删除该世界状态；车辆记录已持久化，重进维度可继续。 */
    public static void removeState(Level level) {
        if (level == null) return;
        WorldState state = STATES.remove(level.dimension());
        VISUALIZATIONS.entrySet().removeIf(entry ->
                entry.getValue().level.dimension().equals(level.dimension()));
        if (state != null) {
            stopState(state);
            broadcastAll();
        }
    }

    // ---- 车辆列表 GUI ----

    /** 按距离从近到远返回可用车辆，供车辆页和路网仪表盘共用。 */
    public static List<Networking.VehicleEntry> nearbyVehicles(ServerPlayer player) {
        WorldState state = getState(player.serverLevel());
        Vec3 origin = player.position();
        List<EntityVehicleF_Physics> vehicles = IVVehicleControl.getAllVehicles(player.serverLevel());
        vehicles.sort((a, b) -> Double.compare(distanceSqr(a, origin), distanceSqr(b, origin)));

        List<Networking.VehicleEntry> entries = new ArrayList<>();
        for (EntityVehicleF_Physics vehicle : vehicles) {
            if (!vehicle.isValid) continue;
            UUID id = vehicle.uniqueUUID;
            ActiveVehicle active = state.active.get(id);
            VehicleRouteState record = stateOf(state, id);
            int status = active != null
                    ? VehicleRouteState.STATUS_DRIVING
                    : record == null ? VehicleRouteState.STATUS_NOT_STARTED : record.status();
            entries.add(new Networking.VehicleEntry(
                    id,
                    id.toString().substring(0, 8),
                    Math.sqrt(distanceSqr(vehicle, origin)),
                    active == null ? null : active.routeName,
                    record == null ? null : record.routeName(),
                    status,
                    record == null ? VehicleRouteState.DIRECTION_FORWARD : record.direction(),
                    vehicle.position.x, vehicle.position.z,
                    (float) vehicle.orientation.angles.y));
        }
        return entries;
    }

    /** 构建并发送车辆列表 GUI 数据。 */
    public static void sendVehicleManagerData(ServerPlayer player, boolean openScreen, String message) {
        WorldState state = getState(player.serverLevel());
        Vec3 origin = player.position();
        List<EntityVehicleF_Physics> vehicles = IVVehicleControl.getAllVehicles(player.serverLevel());
        vehicles.sort((a, b) -> Double.compare(distanceSqr(a, origin), distanceSqr(b, origin)));

        List<Networking.VehicleEntry> entries = new ArrayList<>();
        for (EntityVehicleF_Physics vehicle : vehicles) {
            if (!vehicle.isValid) continue;
            UUID id = vehicle.uniqueUUID;
            ActiveVehicle active = state.active.get(id);
            VehicleRouteState record = stateOf(state, id);
            int status = active != null
                    ? VehicleRouteState.STATUS_DRIVING
                    : record == null ? VehicleRouteState.STATUS_NOT_STARTED : record.status();
            entries.add(new Networking.VehicleEntry(
                    id,
                    id.toString().substring(0, 8),
                    Math.sqrt(distanceSqr(vehicle, origin)),
                    active == null ? null : active.routeName,
                    record == null ? null : record.routeName(),
                    status,
                    record == null ? VehicleRouteState.DIRECTION_FORWARD : record.direction(),
                    vehicle.position.x, vehicle.position.z,
                    (float) vehicle.orientation.angles.y));
        }

        List<String> routeNames = state.data.names();
        List<Integer> routeColors = new ArrayList<>();
        for (String name : routeNames) {
            Route route = state.data.get(name);
            routeColors.add(route == null ? 0xFFFFFF : route.color());
        }
        Networking.sendToPlayer(player, new Networking.VehicleManagerDataPacket(
                entries,
                routeNames,
                routeColors,
                selectedRouteName(player),
                message,
                openScreen));
    }

    private static String deleteRouteFromGui(WorldState state, ServerPlayer player, String name) {
        if (name == null || !state.data.contains(name)) return "路线不存在";
        boolean inUse = state.active.values().stream()
                .anyMatch(active -> name.equals(active.routeName));
        if (inUse) return "路线正在被自动驾驶使用，请先停止对应车辆";
        state.vehicles.entrySet().removeIf(entry -> name.equals(entry.getValue().routeName()));
        state.data.removeVehicleStatesForRoute(name);
        state.data.remove(name);
        SELECTED_ROUTES.values().removeIf(name::equals);
        return "已删除路线 \"" + name + "\"";
    }

    /** 路网仪表盘：对选中的单车执行启动或继续。 */
    public static String startVehicleFromDashboard(ServerPlayer player, UUID vehicleId,
                                                    boolean continueMode) {
        WorldState state = getState(player.serverLevel());
        EntityVehicleF_Physics vehicle = findVehicleById(state, vehicleId);
        if (vehicle == null || !vehicle.isValid) return "车辆不存在或未加载";
        if (vehicle.engines == null || vehicle.engines.isEmpty()) return "车辆没有引擎";
        VehicleRouteState record = stateOf(state, vehicleId);
        if (record == null || record.routeName() == null) {
            return "车辆还没有绑定路线，请先绑定";
        }
        Route route = state.data.get(record.routeName());
        if (route == null || route.size() < 2) return "车辆绑定的路线不存在或路径点不足";
        SELECTED_ROUTES.put(player.getUUID(), record.routeName());
        StartMode mode = continueMode ? StartMode.CONTINUE : StartMode.START;
        return beginVehicle(state, vehicle, record.routeName(), mode);
    }

    /** 路网仪表盘：把路线绑定到玩家选中的具体车辆。 */
    public static String bindVehicleToRoute(ServerPlayer player, UUID vehicleId, String routeName) {
        WorldState state = getState(player.serverLevel());
        Route route = state.data.get(routeName);
        if (route == null || route.size() < 2) return "路线不存在或路径点不足 2 个";
        EntityVehicleF_Physics vehicle = findVehicleById(state, vehicleId);
        if (vehicle == null || !vehicle.isValid) return "车辆不存在或未加载";
        if (vehicle.engines == null || vehicle.engines.isEmpty()) return "车辆没有引擎";
        if (state.active.containsKey(vehicleId)) return "车辆正在自动驾驶，请先停止";
        VehicleRouteState existing = stateOf(state, vehicleId);
        if (existing != null && routeName.equals(existing.routeName())) {
            return "车辆已经绑定这条路线";
        }
        saveRecord(state, vehicleId, new VehicleRouteState(routeName));
        SELECTED_ROUTES.put(player.getUUID(), routeName);
        String id = vehicleId.toString().substring(0, 8);
        return "已绑定车辆 [" + id + "] → \"" + routeName + "\"";
    }

    /** 路网仪表盘：把生成的路线绑定到玩家附近最近的一辆空闲车辆。 */
    public static String bindNearestVehicleToRoute(ServerPlayer player, String routeName) {
        return bindNearestVehicleToRoute(player, routeName == null
                ? List.of() : List.of(routeName));
    }

    /** 多路线随机绑定：每次出发会从 variants 中随机选择一条。 */
    public static String bindNearestVehicleToRoute(ServerPlayer player, List<String> variants) {
        WorldState state = getState(player.serverLevel());
        List<String> usable = new ArrayList<>();
        for (String name : variants) {
            Route route = state.data.get(name);
            if (route != null && route.size() >= 2 && !usable.contains(name)) {
                usable.add(name);
            }
        }
        if (usable.isEmpty()) return "路线不存在或路径点不足 2 个";
        EntityVehicleF_Physics vehicle = findNearestUnboundVehicle(
                state, player.serverLevel(), player.position(), true);
        if (vehicle == null) return "附近没有未绑定路线且空闲的车辆";
        String first = usable.get(0);
        VehicleRouteState record = new VehicleRouteState(first);
        record.setRouteVariants(usable);
        saveRecord(state, vehicle.uniqueUUID, record);
        SELECTED_ROUTES.put(player.getUUID(), first);
        String id = vehicle.uniqueUUID.toString().substring(0, 8);
        return "已绑定车辆 [" + id + "] → " + usable.size() + " 条路线随机选择";
    }

    /** 处理 GUI 发来的动作。 */
    public static void handleVehicleManagerAction(ServerPlayer player, int action, UUID vehicleId,
                                                   String routeName, int color) {
        WorldState state = getState(player.serverLevel());
        String message = null;
        EntityVehicleF_Physics vehicle = findVehicleById(state, vehicleId);

        switch (action) {
            case Networking.VehicleManagerActionPacket.BIND -> {
                if (vehicle == null) {
                    message = "车辆不存在或未加载";
                    break;
                }
                if (routeName == null || state.data.get(routeName) == null) {
                    message = "路线不存在";
                    break;
                }
                if (state.active.containsKey(vehicle.uniqueUUID)) {
                    message = "车辆正在自动驾驶，请先停止";
                    break;
                }
                VehicleRouteState existing = stateOf(state, vehicle.uniqueUUID);
                if (existing != null && !routeName.equals(existing.routeName())) {
                    message = "车辆已绑定路线 \"" + existing.routeName() + "\"，请先解绑再换绑";
                    break;
                }
                if (existing == null) {
                    saveRecord(state, vehicle.uniqueUUID, new VehicleRouteState(routeName));
                }
                SELECTED_ROUTES.put(player.getUUID(), routeName);
                message = "已绑定车辆 [" + vehicle.uniqueUUID.toString().substring(0, 8)
                        + "] → \"" + routeName + "\"";
            }
            case Networking.VehicleManagerActionPacket.UNBIND -> {
                if (vehicle == null) {
                    message = "车辆不存在或未加载";
                } else {
                    message = unbindVehicle(player, vehicle.uniqueUUID);
                }
            }
            case Networking.VehicleManagerActionPacket.START -> {
                if (vehicle == null) {
                    message = "车辆不存在或未加载";
                    break;
                }
                VehicleRouteState record = stateOf(state, vehicle.uniqueUUID);
                String name = record == null ? routeName : record.routeName();
                if (name == null) name = selectedRouteName(player);
                Route route = state.data.get(name);
                if (route == null || route.size() < 2) {
                    message = "路线 \"" + name + "\" 不存在或路径点不足 2 个";
                    break;
                }
                SELECTED_ROUTES.put(player.getUUID(), name);
                message = beginVehicle(state, vehicle, name, StartMode.START);
            }
            case Networking.VehicleManagerActionPacket.CONTINUE -> {
                if (vehicle == null) {
                    message = "车辆不存在或未加载";
                    break;
                }
                VehicleRouteState record = stateOf(state, vehicle.uniqueUUID);
                String name = record == null ? routeName : record.routeName();
                if (name == null) name = selectedRouteName(player);
                Route route = state.data.get(name);
                if (route == null || route.size() < 2) {
                    message = "路线 \"" + name + "\" 不存在或路径点不足 2 个";
                    break;
                }
                SELECTED_ROUTES.put(player.getUUID(), name);
                message = beginVehicle(state, vehicle, name, StartMode.CONTINUE);
            }
            case Networking.VehicleManagerActionPacket.START_ALL -> message = startAllVehicles(player);
            case Networking.VehicleManagerActionPacket.STOP -> {
                ActiveVehicle active = vehicleId == null
                        ? findNearestActive(state, player.position())
                        : state.active.get(vehicleId);
                if (active == null) {
                    message = "车辆当前没有在自动驾驶";
                    break;
                }
                String id = active.vehicle.uniqueUUID.toString().substring(0, 8);
                finishActive(state, active, VehicleRouteState.STATUS_NOT_STARTED);
                broadcastAll();
                message = "已停止车辆 [" + id + "]，进度已保存";
            }

            case Networking.VehicleManagerActionPacket.SHOW_ROUTE -> {
                String name = routeName == null ? selectedRouteName(player) : routeName;
                if (state.data.get(name) == null) {
                    message = "路线 \"" + name + "\" 不存在";
                    break;
                }
                SELECTED_ROUTES.put(player.getUUID(), name);
                showRoute(player, name, 10);
                message = "正在显示路线 \"" + name + "\"（10 秒）";
            }
            case Networking.VehicleManagerActionPacket.SELECT_ROUTE -> {
                if (routeName == null || state.data.get(routeName) == null) {
                    message = "路线不存在";
                    break;
                }
                SELECTED_ROUTES.put(player.getUUID(), routeName);
                message = "已选中路线 \"" + routeName + "\"，可关闭界面后用记录仪添加/删除点";
            }
            case Networking.VehicleManagerActionPacket.CREATE_ROUTE -> {
                String name = routeName == null ? "" : routeName.trim();
                if (name.isEmpty()) {
                    message = "路线名不能为空";
                    break;
                }
                boolean existed = state.data.contains(name);
                Route route = state.data.getOrCreate(name);
                // color < 0 表示使用随机颜色；0 是合法的黑色。
                if (!existed || color >= 0) {
                    route.setColor(color >= 0 ? color : Route.randomColor());
                }
                state.data.save(route);
                SELECTED_ROUTES.put(player.getUUID(), name);
                message = existed
                        ? "路线 \"" + name + "\" 已存在，已切换为当前路线"
                        : "已创建路线 \"" + name + "\"，关闭界面后用记录仪添加路径点";
            }
            case Networking.VehicleManagerActionPacket.DELETE_ROUTE -> {
                String name = routeName == null ? selectedRouteName(player) : routeName;
                message = deleteRouteFromGui(state, player, name);
            }
            case Networking.VehicleManagerActionPacket.SET_ROUTE_COLOR -> {
                String name = routeName == null ? selectedRouteName(player) : routeName;
                Route route = state.data.get(name);
                if (route == null) {
                    message = "路线 \"" + name + "\" 不存在";
                    break;
                }
                if (color < 0) {
                    message = "颜色格式无效";
                    break;
                }
                route.setColor(color);
                state.data.save(route);
                message = "路线 \"" + name + "\" 颜色已更新";
            }
            case Networking.VehicleManagerActionPacket.REFRESH -> message = "已刷新";
            default -> message = "未知操作";
        }

        if (message != null) {
            player.displayClientMessage(Component.literal(message), false);
        }
        sendVehicleManagerData(player, false, message);
    }

    // ---- 路线可视化 ----

    private static final Map<UUID, RouteVisualization> VISUALIZATIONS = new HashMap<>();
    private static int visualTickCounter = 0;

    private static class RouteVisualization {
        final ServerLevel level;
        final String routeName;
        int remainingTicks;

        RouteVisualization(ServerLevel level, String routeName, int remainingTicks) {
            this.level = level;
            this.routeName = routeName;
            this.remainingTicks = remainingTicks;
        }
    }

    private static int showRouteAtPlayer(CommandSourceStack source, String routeName) {
        if (!(source.getEntity() instanceof ServerPlayer player)) {
            source.sendFailure(Component.literal("只有玩家可以显示路线"));
            return 0;
        }
        String name = routeName == null ? selectedRouteName(player) : routeName;
        Route route = getState(source).data.get(name);
        if (route == null) {
            source.sendFailure(Component.literal("路线 \"" + name + "\" 不存在"));
            return 0;
        }
        showRoute(player, name, 10);
        source.sendSuccess(() -> Component.literal(
                "正在显示路线 \"" + name + "\"（10 秒，共 " + route.size() + " 点）"), false);
        return 1;
    }

    /** 让指定玩家看到路线粒子。 */
    public static void showRoute(ServerPlayer player, String routeName, int seconds) {
        RouteVisualization previous = VISUALIZATIONS.put(player.getUUID(),
                new RouteVisualization(player.serverLevel(), routeName,
                        Math.max(20, seconds * 20)));
        // 手持记录仪每秒刷新一次计时器；只在首次/切换路线时立即画一次，
        // 后续由 tickRouteVisualization 每 10 tick 画一次。
        if (previous == null || !routeName.equals(previous.routeName)
                || previous.level != player.serverLevel()) {
            drawRoute(player, player.serverLevel(), routeName);
        }
    }

    /** 每 tick 由 SmartDrive 调用，推进路线粒子显示。 */
    public static void tickRouteVisualization() {
        if (VISUALIZATIONS.isEmpty()) return;
        visualTickCounter++;
        Iterator<Map.Entry<UUID, RouteVisualization>> iterator = VISUALIZATIONS.entrySet().iterator();
        while (iterator.hasNext()) {
            Map.Entry<UUID, RouteVisualization> entry = iterator.next();
            RouteVisualization visualization = entry.getValue();
            if (visualization.level.getServer() == null) {
                iterator.remove();
                continue;
            }
            ServerPlayer player = visualization.level.getServer().getPlayerList().getPlayer(entry.getKey());
            if (player == null || player.level() != visualization.level) {
                iterator.remove();
                continue;
            }
            if (visualTickCounter % 10 == 0) {
                drawRoute(player, visualization.level, visualization.routeName);
            }
            visualization.remainingTicks--;
            if (visualization.remainingTicks <= 0) {
                iterator.remove();
            }
        }
    }


    /**
     * 手持路线记录仪时，持续显示当前维度全部路线（无时间限制）。
     * 每 10 tick 重画一次，避免每 tick 大量粒子包。
     */
    public static void tickHeldRouteVisualization(ServerLevel level) {
        if (level == null || level.getGameTime() % 10 != 0) return;
        WorldState state = getState(level);
        List<String> names = state.data.names();
        if (names.isEmpty()) return;
        for (ServerPlayer player : level.players()) {
            boolean holdingRecorder = player.getMainHandItem().is(SmartDrive.ROUTE_RECORDER.get())
                    || player.getOffhandItem().is(SmartDrive.ROUTE_RECORDER.get());
            if (!holdingRecorder) continue;
            for (String name : names) {
                drawRoute(player, level, name);
            }
        }
    }

    private static void drawRoute(ServerPlayer player, ServerLevel level, String routeName) {
        WorldState state = getState(level);
        Route route = state.data.get(routeName);
        if (route == null || route.size() == 0) return;
        int color = route.color();

        for (int i = 0; i < route.size(); i++) {
            RouteNode node = route.get(i);
            spawnRouteParticle(player, level, node.x, node.y + 0.6, node.z, color);

            boolean hasNext = i + 1 < route.size() || route.loop();
            if (!hasNext) continue;
            RouteNode next = route.get((i + 1) % route.size());
            double dx = next.x - node.x;
            double dy = next.y - node.y;
            double dz = next.z - node.z;
            double length = Math.sqrt(dx * dx + dy * dy + dz * dz);
            int steps = Math.min(64, Math.max(1, (int) Math.ceil(length / 2.0)));
            for (int step = 1; step < steps; step++) {
                double t = step / (double) steps;
                spawnRouteParticle(player, level,
                        node.x + dx * t,
                        node.y + dy * t + 0.6,
                        node.z + dz * t,
                        color);
            }
        }
    }

    private static void spawnRouteParticle(ServerPlayer player, ServerLevel level,
                                            double x, double y, double z, int color) {
        float red = ((color >> 16) & 0xFF) / 255.0f;
        float green = ((color >> 8) & 0xFF) / 255.0f;
        float blue = (color & 0xFF) / 255.0f;
        DustParticleOptions particle = new DustParticleOptions(new Vector3f(red, green, blue), 1.0f);
        level.sendParticles(player, particle, true, x, y, z, 1, 0.0, 0.0, 0.0, 0.0);
    }


}
