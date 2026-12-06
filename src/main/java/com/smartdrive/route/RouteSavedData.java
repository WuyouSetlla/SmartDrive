package com.smartdrive.route;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.world.level.saveddata.SavedData;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * 路线的世界存档（SavedData）。
 * 随世界保存/加载，重进世界路线仍在。
 *
 * M1：每个世界保存一个默认路线（key = "default"），后续可扩展多路线。
 */
public class RouteSavedData extends SavedData {

    private static final String DATA_NAME = "smartdrive_routes";
    private static final String TAG_ROUTES = "routes";
    private static final String TAG_VEHICLES = "vehicles";

    /** 路线集合（name -> route） */
    private final Map<String, Route> routes = new HashMap<>();

    /** 车辆绑定/精确进度（vehicle UUID -> state） */
    private final Map<UUID, VehicleRouteState> vehicleStates = new HashMap<>();

    /** 工厂：加载或新建（Forge/vanilla SavedData 机制自动调用） */
    public static RouteSavedData load(CompoundTag tag) {
        RouteSavedData data = new RouteSavedData();
        ListTag list = tag.getList(TAG_ROUTES, Tag.TAG_COMPOUND);
        for (int i = 0; i < list.size(); i++) {
            CompoundTag routeTag = list.getCompound(i);
            Route route = Route.loadFromNBT(routeTag);
            data.routes.put(route.name(), route);
        }

        ListTag vehicles = tag.getList(TAG_VEHICLES, Tag.TAG_COMPOUND);
        for (int i = 0; i < vehicles.size(); i++) {
            CompoundTag vehicleTag = vehicles.getCompound(i);
            try {
                UUID id = UUID.fromString(vehicleTag.getString("uuid"));
                data.vehicleStates.put(id, VehicleRouteState.load(vehicleTag));
            } catch (IllegalArgumentException ignored) {
                // 跳过损坏的车辆记录
            }
        }
        return data;
    }

    @Override
    public CompoundTag save(CompoundTag tag) {
        ListTag list = new ListTag();
        for (Route route : routes.values()) {
            CompoundTag routeTag = new CompoundTag();
            route.saveToNBT(routeTag);
            list.add(routeTag);
        }
        tag.put(TAG_ROUTES, list);

        ListTag vehicles = new ListTag();
        for (Map.Entry<UUID, VehicleRouteState> entry : vehicleStates.entrySet()) {
            CompoundTag vehicleTag = entry.getValue().save();
            vehicleTag.putString("uuid", entry.getKey().toString());
            vehicles.add(vehicleTag);
        }
        tag.put(TAG_VEHICLES, vehicles);
        return tag;
    }

    public VehicleRouteState getVehicleState(UUID vehicleId) {
        return vehicleStates.get(vehicleId);
    }

    public void putVehicleState(UUID vehicleId, VehicleRouteState state) {
        vehicleStates.put(vehicleId, state);
        setDirty();
    }

    public void removeVehicleState(UUID vehicleId) {
        if (vehicleStates.remove(vehicleId) != null) {
            setDirty();
        }
    }

    public Map<UUID, VehicleRouteState> vehicleStates() {
        return Collections.unmodifiableMap(vehicleStates);
    }

    /** 删除某条路线时清理绑定到它的车辆状态。 */
    public void removeVehicleStatesForRoute(String routeName) {
        boolean changed = vehicleStates.entrySet().removeIf(entry ->
                routeName.equals(entry.getValue().routeName()));
        if (changed) {
            setDirty();
        }
    }

    /** 取得默认路线（没有则创建） */
    public Route getOrCreateDefault() {
        return getOrCreate("default");
    }

    /** 取得指定路线；不存在返回 null。 */
    public Route get(String name) {
        return routes.get(name);
    }

    /** 取得指定路线；不存在则创建。 */
    public Route getOrCreate(String name) {
        return routes.computeIfAbsent(name, Route::new);
    }

    /** 删除路线。 */
    public boolean remove(String name) {
        if (routes.remove(name) != null) {
            setDirty();
            return true;
        }
        return false;
    }

    /** 所有路线名（按字母排序，便于显示）。 */
    public List<String> names() {
        List<String> names = new ArrayList<>(routes.keySet());
        Collections.sort(names);
        return names;
    }

    public boolean contains(String name) {
        return routes.containsKey(name);
    }

    /** 保存一条路线（按 route.name() 作为 key）。 */
    public void save(Route route) {
        routes.put(route.name(), route);
        setDirty();
    }

    /** 兼容旧调用：保存默认路线。 */
    public void saveDefault(Route route) {
        save(route);
    }

    /** 存档标识名（用于 getDataStorage().computeIfAbsent） */
    public static String dataName() {
        return DATA_NAME;
    }
}