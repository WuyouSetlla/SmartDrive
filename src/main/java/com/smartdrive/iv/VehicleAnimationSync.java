package com.smartdrive.iv;

import com.mojang.logging.LogUtils;
import minecrafttransportsimulator.entities.instances.EntityVehicleF_Physics;
import minecrafttransportsimulator.entities.instances.PartEngine;
import minecrafttransportsimulator.entities.instances.PartGroundDevice;
import minecrafttransportsimulator.jsondefs.JSONPart;
import minecrafttransportsimulator.mcinterface.InterfaceManager;
import minecrafttransportsimulator.sound.SoundInstance;
import org.slf4j.Logger;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * 客户端状态同步（多车）。
 *
 * 每辆自动驾驶车辆都由服务端通过 UUID 广播状态。客户端只负责：
 * - 引擎运行/转速与声音
 * - 转向灯
 * - 轮子动画
 *
 * 客户端不会接管 IV 的油门/档位/物理，避免客户端自行驾驶导致速度与转向异常。
 */
public class VehicleAnimationSync {

    private static final Logger LOGGER = LogUtils.getLogger();
    private static final double MIN_MOVE_SPEED = 0.05;

    private static int tickCounter = 0;

    /** 正在熄火降速的车辆。 */
    private static final Set<UUID> WINDING_DOWN = new HashSet<>();

    /** 上一 tick 仍在自动驾驶的车辆，用于结束/切换时清理。 */
    private static final Set<UUID> PREVIOUS_ACTIVE = new HashSet<>();

    /** 每辆车上一 tick 请求的引擎运行状态，用于区分“首次点火”和“被 IV 覆盖”。 */
    private static final Map<UUID, Boolean> LAST_REQUESTED_RUNNING = new HashMap<>();

    /** 上一 tick 的转向灯状态，用于触发 pack 的 blinker 音效。 */
    private static final Map<UUID, Integer> LAST_TURN_SIGNAL = new HashMap<>();

    /** 转向灯持续期间的“滴答”计时，每 20 tick（1 秒）补一次声音。 */
    private static final Map<UUID, Integer> TURN_SIGNAL_CLICK_TICKS = new HashMap<>();
    private static final int BLINKER_CLICK_INTERVAL = 20;

    /** 客户端 tick 开始：在 IV 更新实体之前写入引擎/灯光状态。 */
    public static void applyClientState() {
        repairClientVehicleFuels();
        syncActiveVehicles(false);
        tickWinddown();
    }

    /** 客户端 tick 结束：再次写入状态并推进轮子动画。 */
    public static void tickClient() {
        syncActiveVehicles(true);
        tickWinddown();
    }

    /**
     * 客户端燃料修复：旧存档/旧版本可能把汽油写进柴油车。
     * 必须在 MTS 客户端更新引擎之前修正，否则 PartEngine.update 会抛异常。
     */
    private static void repairClientVehicleFuels() {
        try {
            var world = InterfaceManager.clientInterface.getClientWorld();
            if (world == null) return;
            var vehicles = world.getEntitiesOfType(EntityVehicleF_Physics.class);
            if (vehicles == null) return;
            for (EntityVehicleF_Physics vehicle : vehicles) {
                if (vehicle.engines == null || vehicle.engines.isEmpty()) continue;
                String expected = IVVehicleControl.getEngineFuelType(vehicle);
                String current = vehicle.fuelTank.getFluid();
                if (current == null || current.isEmpty() || expected.equalsIgnoreCase(current)) continue;

                if (IVVehicleControl.isHydrocarbonFuel(expected)
                        && IVVehicleControl.isHydrocarbonFuel(current)) {
                    vehicle.fuelTank.manuallySet(expected, "mts", vehicle.fuelTank.getMaxLevel());
                } else if (!IVVehicleControl.isHydrocarbonFuel(expected)
                        && IVVehicleControl.isHydrocarbonFuel(current)) {
                    vehicle.fuelTank.clear();
                }
            }
        } catch (Exception ignored) {
            // 客户端世界未就绪时跳过
        }
    }

    /** 对当前所有自动驾驶车辆应用状态；moveWheels 仅在 tick 结束时为 true。 */
    private static void syncActiveVehicles(boolean moveWheels) {
        Set<UUID> current = new HashSet<>();
        for (AutoPilotVehicleTracker.State state : AutoPilotVehicleTracker.getStates()) {
            current.add(state.vehicleId);
            EntityVehicleF_Physics vehicle = findVehicle(state.vehicleId);
            if (vehicle == null) continue;

            WINDING_DOWN.remove(state.vehicleId);
            applyEngineState(vehicle, state.engineRunning, state.engineRpm);
            IVVehicleControl.setTurnSignals(vehicle, state.turningLeft, state.turningRight);
            playTurnSignalSound(vehicle, state.turningLeft, state.turningRight, moveWheels);
            if (moveWheels) {
                syncWheels(vehicle, state.speed);
            }
            logIfNeeded(vehicle, state);
        }

        // 结束/切换车辆：只清理上一 tick 存在、这一 tick 已不存在的车。
        for (UUID id : new HashSet<>(PREVIOUS_ACTIVE)) {
            if (!current.contains(id)) {
                resetVehicle(id);
            }
        }
        PREVIOUS_ACTIVE.clear();
        PREVIOUS_ACTIVE.addAll(current);
    }

    /**
     * GVP/MTS 的 blinker 音效由车辆包声音定义驱动。
     * 部分自动驾驶场景下 IV 的变量音效不会自动触发，这里直接播放车辆包中的
     * blinker 音效：状态变化时响一次，持续打灯期间每 20 tick（1 秒）补一次，
     * 形成现实里转向灯“滴答、滴答”的节奏。
     */
    private static void playTurnSignalSound(EntityVehicleF_Physics vehicle,
                                             boolean left, boolean right, boolean advanceTick) {
        UUID id = vehicle.uniqueUUID;
        int now = (left ? 1 : 0) | (right ? 2 : 0);
        int previous = LAST_TURN_SIGNAL.getOrDefault(id, 0);
        if (now != previous) {
            LAST_TURN_SIGNAL.put(id, now);
            TURN_SIGNAL_CLICK_TICKS.put(id, 0);
            playBlinker(vehicle, id, now != 0, left, right);
            return;
        }
        if (now == 0) {
            TURN_SIGNAL_CLICK_TICKS.remove(id);
            return;
        }
        // 每个客户端 tick 只推进一次，避免 applyClientState/tickClient 双倍计数。
        if (!advanceTick) return;
        int ticks = TURN_SIGNAL_CLICK_TICKS.getOrDefault(id, 0) + 1;
        if (ticks >= BLINKER_CLICK_INTERVAL) {
            ticks = 0;
            playBlinker(vehicle, id, true, left, right);
        }
        TURN_SIGNAL_CLICK_TICKS.put(id, ticks);
    }

    private static void playBlinker(EntityVehicleF_Physics vehicle, UUID id,
                                    boolean on, boolean left, boolean right) {
        try {
            if (InterfaceManager.soundInterface != null) {
                InterfaceManager.soundInterface.playQuickSound(
                        new SoundInstance(vehicle, on ? "gvp:blinker_on" : "gvp:blinker_off"));
            }
            LOGGER.info("[SmartDrive-client] blinker sound {} id={} left={} right={}",
                    on ? "on" : "off", id.toString().substring(0, 8), left, right);
        } catch (Exception e) {
            // 没有 GVP 车辆包时静默跳过，不影响驾驶
            LOGGER.warn("[SmartDrive-client] blinker sound failed: {}", e.toString());
        }
    }

    private static EntityVehicleF_Physics findVehicle(UUID id) {
        if (id == null) return null;
        try {
            var world = InterfaceManager.clientInterface.getClientWorld();
            if (world == null) return null;
            var vehicles = world.getEntitiesOfType(EntityVehicleF_Physics.class);
            if (vehicles == null) return null;
            for (EntityVehicleF_Physics vehicle : vehicles) {
                if (id.equals(vehicle.uniqueUUID)) {
                    return vehicle;
                }
            }
        } catch (Exception ignored) {
            // 客户端世界尚未加载
        }
        return null;
    }

    /** 自动驾驶结束/切换车辆时，把上一辆车恢复为“熄火、关灯”。 */
    private static void resetVehicle(UUID id) {
        if (id == null) return;
        EntityVehicleF_Physics vehicle = findVehicle(id);
        LAST_REQUESTED_RUNNING.remove(id);
        LAST_TURN_SIGNAL.remove(id);
        TURN_SIGNAL_CLICK_TICKS.remove(id);
        if (vehicle == null) return;
        applyEngineState(vehicle, false, 0.0);
        IVVehicleControl.setTurnSignals(vehicle, false, false);
        // 终点/手动停止时立即清除客户端剩余动量，避免视觉滑行。
        try {
            vehicle.motion.x = 0.0;
            vehicle.motion.y = 0.0;
            vehicle.motion.z = 0.0;
            vehicle.prevMotion.x = 0.0;
            vehicle.prevMotion.y = 0.0;
            vehicle.prevMotion.z = 0.0;
            vehicle.velocity = 0.0;
            vehicle.groundVelocity = 0.0;
        } catch (Exception ignored) {
            // 清动量失败时至少保证熄火
        }
        // 不要立刻把 rpm 清零：交给 tickWinddown 逐步降速，播放熄火声。
        WINDING_DOWN.add(id);
    }

    /**
     * 客户端引擎状态同步。
     * 不使用 autoStartEngine（客户端油箱为空时它会直接返回），
     * 而是补齐内部燃油/磁电机并调用公开的 startEngine()。
     */
    private static void applyEngineState(EntityVehicleF_Physics vehicle, boolean running, double rpm) {
        UUID vehicleId = vehicle.uniqueUUID;
        boolean lastRequested = LAST_REQUESTED_RUNNING.getOrDefault(vehicleId, false);

        if (!running) {
            WINDING_DOWN.add(vehicleId);
        }
        vehicle.enginesOn = running;
        vehicle.enginesRunning = running;
        vehicle.enginesStarting = false;

        if (vehicle.engines == null) {
            LAST_REQUESTED_RUNNING.put(vehicleId, running);
            return;
        }
        for (PartEngine engine : vehicle.engines) {
            try {
                if (running) {
                    // 客户端油箱通常为空（服务端加油没有同步到客户端）。
                    // 按引擎燃料类型补满油箱，避免缺油熄火或燃料类型不匹配。
                    try {
                        int maxLevel = vehicle.fuelTank.getMaxLevel();
                        String fuelType = getFuelType(engine);
                        if (IVVehicleControl.isHydrocarbonFuel(fuelType)
                                && vehicle.fuelTank.getFluidLevel() < maxLevel) {
                            vehicle.fuelTank.manuallySet(fuelType, "mts", maxLevel);
                        }
                    } catch (Exception ignored) {
                        // 加油失败时继续用 internalFuel 兜底
                    }
                    engine.internalFuel = Math.max(engine.internalFuel, 100);
                    if (!engine.magnetoVar.isActive) {
                        engine.magnetoVar.setTo(1.0, false);
                    }
                    if (!engine.running) {
                        // 只在该车“服务端刚请求启动”时走真正点火流程；
                        // 行驶中若 IV 把 running 置回 false，直接恢复 true，
                        // 避免每 tick 重复点火造成引擎音效断续。
                        if (!lastRequested) {
                            engine.startEngine();
                        } else {
                            engine.running = true;
                        }
                    }
                    // 服务端 RPM 每 0.5 秒更新一次；用较快的低通滤波跟踪。
                    double targetRpm = Math.max(rpm, 800.0);
                    double diff = targetRpm - engine.rpm;
                    double maxStep = Math.max(40.0, Math.abs(diff) * 0.40);
                    if (Math.abs(diff) <= maxStep) {
                        engine.rpm = targetRpm;
                    } else {
                        engine.rpm += Math.signum(diff) * maxStep;
                    }
                } else {
                    // 不清零 rpm/internalFuel：让引擎音效自然降速收尾。
                    engine.running = false;
                    engine.magnetoVar.setTo(0.0, false);
                    engine.electricStarterVar.setTo(0.0, false);
                    if (engine.rpm < 20.0) {
                        engine.rpm = 0.0;
                        engine.internalFuel = 0;
                    } else {
                        engine.internalFuel = Math.max(engine.internalFuel, 100);
                    }
                }
            } catch (Exception e) {
                logError("engine sync failed: " + e);
            }
        }
        LAST_REQUESTED_RUNNING.put(vehicleId, running);
    }


    /** 熄火降速：把 rpm 逐步降下来再清零，让 IV 的引擎循环音自然收尾。 */
    private static void tickWinddown() {
        if (WINDING_DOWN.isEmpty()) return;
        Iterator<UUID> iterator = WINDING_DOWN.iterator();
        while (iterator.hasNext()) {
            UUID id = iterator.next();
            EntityVehicleF_Physics vehicle = findVehicle(id);
            if (vehicle == null) {
                iterator.remove();
                continue;
            }
            vehicle.enginesOn = false;
            vehicle.enginesRunning = false;
            vehicle.enginesStarting = false;
            boolean stillSpinning = false;

            if (vehicle.engines != null) {
                for (PartEngine engine : vehicle.engines) {
                    try {
                        engine.running = false;
                        engine.magnetoVar.setTo(0.0, false);
                        engine.electricStarterVar.setTo(0.0, false);
                        if (engine.rpm > 20.0) {
                            engine.rpm = Math.max(0.0,
                                    engine.rpm - Math.max(30.0, engine.rpm * 0.08));
                            engine.internalFuel = Math.max(engine.internalFuel, 100);
                            stillSpinning = true;
                        } else {
                            engine.rpm = 0.0;
                            engine.internalFuel = 0;
                        }
                    } catch (Exception ignored) {
                        // 单个引擎降速失败不影响其他
                    }
                }
            }
            if (!stillSpinning) {
                iterator.remove();
                LAST_REQUESTED_RUNNING.remove(id);
            }
        }
    }

    /** 读取引擎使用的燃料类型，默认汽油。 */
    private static String getFuelType(PartEngine engine) {
        try {
            JSONPart part = engine.definition;
            if (part.engine != null
                    && part.engine.fuelType != null
                    && !part.engine.fuelType.isEmpty()) {
                return part.engine.fuelType;
            }
        } catch (Exception ignored) {
            // 读取失败时回退汽油
        }
        return "gasoline";
    }


    /** 轮子动画：轮速 = 车速 / (轮径*π)。 */
    private static void syncWheels(EntityVehicleF_Physics vehicle, double speed) {
        boolean moving = speed > MIN_MOVE_SPEED;

        if (vehicle.allParts == null) return;
        for (var part : vehicle.allParts) {
            if (part instanceof PartGroundDevice wheel) {
                double height = wheel.getHeight();
                if (height <= 0.001) height = 0.5;

                double targetAngularVel = 0.0;
                if (moving) {
                    targetAngularVel = speed / (height * Math.PI);
                }
                wheel.angularVelocity += (targetAngularVel - wheel.angularVelocity) * 0.5;
                wheel.prevAngularPosition = wheel.angularPosition;
                if (wheel.isMirrored && !wheel.definition.ground.isTread) {
                    wheel.angularPosition -= wheel.angularVelocity;
                } else {
                    wheel.angularPosition += wheel.angularVelocity;
                }
            }
        }
    }

    private static void logIfNeeded(EntityVehicleF_Physics vehicle, AutoPilotVehicleTracker.State state) {
        tickCounter++;
        if (tickCounter % 80 != 1) return;

        StringBuilder engineInfo = new StringBuilder();
        if (vehicle.engines != null) {
            for (PartEngine engine : vehicle.engines) {
                engineInfo.append(" [run=").append(engine.running)
                        .append(",mag=").append(engine.magnetoVar.isActive)
                        .append(",rpm=").append(String.format("%.0f", engine.rpm))
                        .append("]");
            }
        }
        LOGGER.info(String.format("[SmartDrive-client] id=%s srvSpeed=%.2f engine=%s rpm=%.0f%s",
                state.vehicleId.toString().substring(0, 8),
                state.speed, state.engineRunning, state.engineRpm, engineInfo));
    }

    private static void logError(String msg) {
        tickCounter++;
        if (tickCounter % 80 == 1) {
            LOGGER.warn("[SmartDrive-client] " + msg);
        }
    }
}

