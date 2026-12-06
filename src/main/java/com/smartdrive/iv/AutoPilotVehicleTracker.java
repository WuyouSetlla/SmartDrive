package com.smartdrive.iv;

import com.smartdrive.net.Networking;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 客户端缓存：服务端广播的所有自动驾驶车辆状态。
 */
public final class AutoPilotVehicleTracker {

    private static final Map<UUID, State> STATES = new ConcurrentHashMap<>();

    private AutoPilotVehicleTracker() {
    }

    /** 由网络包调用，整表替换。 */
    public static void receiveFromServer(List<Networking.VehicleSnapshot> snapshots) {
        Map<UUID, State> next = new ConcurrentHashMap<>();
        if (snapshots != null) {
            for (Networking.VehicleSnapshot snapshot : snapshots) {
                next.put(snapshot.vehicleId, new State(snapshot.vehicleId, snapshot.speed,
                        snapshot.turningLeft, snapshot.turningRight,
                        snapshot.engineRunning, snapshot.engineRpm));
            }
        }
        STATES.clear();
        STATES.putAll(next);
        if (STATES.isEmpty()) {
            State.logEmpty();
        }
    }

    public static List<State> getStates() {
        return new ArrayList<>(STATES.values());
    }

    public static State get(UUID vehicleId) {
        return STATES.get(vehicleId);
    }

    public static boolean isActive(UUID vehicleId) {
        return STATES.containsKey(vehicleId);
    }

    public static boolean hasActive() {
        return !STATES.isEmpty();
    }

    public static void clear() {
        STATES.clear();
    }

    /** 单辆车的客户端状态。 */
    public static class State {
        public final UUID vehicleId;
        public final double speed;
        public final boolean turningLeft;
        public final boolean turningRight;
        public final boolean engineRunning;
        public final double engineRpm;

        public State(UUID vehicleId, double speed, boolean turningLeft, boolean turningRight,
                     boolean engineRunning, double engineRpm) {
            this.vehicleId = vehicleId;
            this.speed = speed;
            this.turningLeft = turningLeft;
            this.turningRight = turningRight;
            this.engineRunning = engineRunning;
            this.engineRpm = engineRpm;
        }

        private static void logEmpty() {
            // 保留空实现，避免热路径产生额外日志。
        }
    }
}
