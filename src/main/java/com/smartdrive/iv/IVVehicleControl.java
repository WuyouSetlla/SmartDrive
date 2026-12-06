package com.smartdrive.iv;

import minecrafttransportsimulator.mcinterface.InterfaceManager;
import minecrafttransportsimulator.mcinterface.AWrapperWorld;
import minecrafttransportsimulator.entities.instances.EntityVehicleF_Physics;
import minecrafttransportsimulator.baseclasses.Point3D;
import minecrafttransportsimulator.baseclasses.RotationMatrix;
import mcinterface1201.WrapperWorld;
import net.minecraft.world.level.Level;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ConcurrentLinkedQueue;

/**
 * IV 车辆适配层：桥接 SmartDrive 与 Immersive Vehicles 的车辆。
 *
 * M1 核心结论（来自 IV-API-调研）：
 * - 油门 throttleVar、刹车 brakeVar 是公开 ComputedVariable，可直接控制 ✅
 * - 转向 addToSteeringAngle 是 protected，外部不可调用 ❌
 * - 汽车转向无公开 API（摇杆/键盘为内部私有） ❌
 * - 正确的自动驾驶途径：直接控制位置/朝向（服务端权威）✅
 *   通过 AEntityB_Existing 的 position/orientation/motion 读取状态，
 *   通过 AEntityVehicleD_Moving.addToServerDeltas() 提交移动增量。
 *
 * 世界隔离：通过 WrapperWorld.getWrapperFor(Level) 按 MC 世界获取 IV 世界，
 * 确保每个维度拥有独立的路线与车辆集合（服务端权威）。
 */
public class IVVehicleControl {

    /**
     * 按 MC 世界获取对应的 IV 世界（世界隔离核心）。
     * 服务端/客户端通用：传入哪个 Level 就返回哪个维度的 IV 世界。
     */
    public static AWrapperWorld getIVWorld(Level level) {
        if (level == null) return null;
        return WrapperWorld.getWrapperFor(level);
    }

    /** 兼容旧调用：获取当前客户端 IV 世界（仅客户端可用） */
    public static AWrapperWorld getIVWorld() {
        return InterfaceManager.clientInterface.getClientWorld();
    }

    /**
     * 列出指定 MC 世界里所有 IV 车辆（世界隔离）。
     */
    public static List<EntityVehicleF_Physics> getAllVehicles(Level level) {
        AWrapperWorld world = getIVWorld(level);
        if (world == null) return new ArrayList<>();
        ConcurrentLinkedQueue<EntityVehicleF_Physics> queue =
                world.getEntitiesOfType(EntityVehicleF_Physics.class);
        return new ArrayList<>(queue);
    }

    /** 兼容旧调用：列出当前客户端世界里所有 IV 车辆 */
    public static List<EntityVehicleF_Physics> getAllVehicles() {
        AWrapperWorld world = getIVWorld();
        if (world == null) return new ArrayList<>();
        ConcurrentLinkedQueue<EntityVehicleF_Physics> queue =
                world.getEntitiesOfType(EntityVehicleF_Physics.class);
        return new ArrayList<>(queue);
    }

    /** 设定车辆油门（0.0 ~ 1.0） */
    public static void setThrottle(EntityVehicleF_Physics vehicle, double throttle) {
        vehicle.throttleVar.setTo(throttle, false);
    }

    /** 设定车辆刹车（0.0 ~ 1.0） */
    public static void setBrake(EntityVehicleF_Physics vehicle, double brake) {
        vehicle.brakeVar.setTo(brake, false);
    }

    /**
     * 设置转向灯（服务端/客户端都可用）。
     *
     * 关键：IV 的灯光和转向灯音效读取的是 leftTurnLightVar / rightTurnLightVar，
     * 不是 turningLeft/turningRight 布尔字段。只改布尔字段不会亮灯，也不会出声。
     * 这里同时设置两者，保证渲染、音效与自动回正逻辑一致。
     */
    public static void setTurnSignals(EntityVehicleF_Physics vehicle, boolean left, boolean right) {
        vehicle.turningLeft = left;
        vehicle.turningRight = right;
        // 防止 IV 的自动转向灯逻辑在 rudderInput=0 时立刻把灯关掉
        vehicle.turningCooldown = (left || right) ? (byte) 40 : (byte) 0;
        vehicle.leftTurnLightVar.setTo(left ? 1.0 : 0.0, false);
        vehicle.rightTurnLightVar.setTo(right ? 1.0 : 0.0, false);
    }

    /** 到站等待：踩住刹车、松油门，但保持引擎运转。 */
    public static void holdAtStop(EntityVehicleF_Physics vehicle) {
        setBrake(vehicle, 1.0);
        setThrottle(vehicle, 0.0);
    }

    /** 设置所有引擎的挡位（-1 倒挡，0 空挡，正数为前进挡）。 */
    public static void setGear(EntityVehicleF_Physics vehicle, int gear) {
        if (vehicle == null || vehicle.engines == null) return;
        for (minecrafttransportsimulator.entities.instances.PartEngine engine : vehicle.engines) {
            try {
                engine.currentGearVar.setTo(gear, false);
            } catch (Exception ignored) {
                // 挡位设置失败不致命
            }
        }
    }

    /** 卡死脱困：挂倒挡并给油。 */
    public static void setReverseGear(EntityVehicleF_Physics vehicle) {
        setGear(vehicle, -1);
        setBrake(vehicle, 0.0);
        setThrottle(vehicle, 1.0);
    }

    /** 脱困后恢复最高前进挡；油门由正常驾驶逻辑设置。 */
    public static void setForwardGear(EntityVehicleF_Physics vehicle) {
        if (vehicle == null || vehicle.engines == null) return;
        for (minecrafttransportsimulator.entities.instances.PartEngine engine : vehicle.engines) {
            try {
                int topGear = engine.forwardsGears;
                if (topGear < 1) topGear = 1;
                engine.currentGearVar.setTo(topGear, false);
            } catch (Exception ignored) {
                // 挡位设置失败不致命
            }
        }
        setBrake(vehicle, 0.0);
    }

    /**
     * 终点硬停车：熄火 + 空挡 + 刹车，并清除残余动量。
     * 仅靠刹车时大型车辆会滑行一小段；终点需要立刻停住。
     */
    public static void hardStop(EntityVehicleF_Physics vehicle) {
        stopAll(vehicle);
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
            // 状态清零失败时至少保证刹车/熄火
        }
    }

    /** 是否有任意引擎正在运转。 */
    public static boolean isAnyEngineRunning(EntityVehicleF_Physics vehicle) {
        if (vehicle == null || vehicle.engines == null) return false;
        for (minecrafttransportsimulator.entities.instances.PartEngine engine : vehicle.engines) {
            if (engine.running) return true;
        }
        return vehicle.enginesRunning;
    }

    /** 所有引擎中的最高 RPM（用于客户端音效同步）。 */
    public static double getMaxEngineRpm(EntityVehicleF_Physics vehicle) {
        double rpm = 0.0;
        if (vehicle == null || vehicle.engines == null) return rpm;
        for (minecrafttransportsimulator.entities.instances.PartEngine engine : vehicle.engines) {
            if (engine.rpm > rpm) rpm = engine.rpm;
        }
        return rpm;
    }

    /**
     * 启动/关闭引擎
     */
    public static void setEngine(EntityVehicleF_Physics vehicle, boolean on) {
        vehicle.enginesOn = on;
    }

    /**
     * 彻底停车（挂空挡 + 熄火 + 刹车）。
     * 仅设刹车不够：引擎还在转、D挡还挂着时，车会继续前进。
     */
    public static void stopAll(EntityVehicleF_Physics vehicle) {
        // 1. 挂空挡：currentGearVar 设 0
        try {
            for (minecrafttransportsimulator.entities.instances.PartEngine engine : vehicle.engines) {
                engine.currentGearVar.setTo(0.0, false);
            }
        } catch (Exception e) {
            // 挂挡失败不致命
        }
        // 2. 熄火：引擎 running = false
        try {
            for (minecrafttransportsimulator.entities.instances.PartEngine engine : vehicle.engines) {
                engine.running = false;
            }
        } catch (Exception e) {
            // 熄火失败不致命
        }
        // 3. 引擎标志关
        vehicle.enginesOn = false;
        vehicle.enginesRunning = false;
        // 4. 刹车 + 油门归零
        setBrake(vehicle, 1.0);
        setThrottle(vehicle, 0.0);
    }

    /**
     * 读取车辆引擎实际使用的燃料类型（gasoline / diesel / electricity ...）。
     * 必须按引擎类型加油：柴油巴士加汽油会让 MTS 在下一页 tick 抛异常并崩服。
     */
    public static String getEngineFuelType(EntityVehicleF_Physics vehicle) {
        if (vehicle != null && vehicle.engines != null) {
            for (minecrafttransportsimulator.entities.instances.PartEngine engine : vehicle.engines) {
                try {
                    if (engine.definition != null
                            && engine.definition.engine != null
                            && engine.definition.engine.fuelType != null
                            && !engine.definition.engine.fuelType.isEmpty()) {
                        return engine.definition.engine.fuelType;
                    }
                } catch (Exception ignored) {
                    // 某个引擎读取失败时继续找下一个
                }
            }
        }
        return "gasoline";
    }

    /** 是否为汽油/柴油这类需要真实流体的燃料。 */
    public static boolean isHydrocarbonFuel(String fuelType) {
        return "gasoline".equalsIgnoreCase(fuelType) || "diesel".equalsIgnoreCase(fuelType);
    }

    /**
     * 给车辆加油、挂前进挡并启动引擎（无人自动驾驶必需）。
     * 引擎 run=true 但 fuel=0 时无动力，需要先加满油；
     * 且必须在前进挡（currentGear >= 1），动力才会传到轮子。
     */
    public static void refuelAndStart(EntityVehicleF_Physics vehicle) {
        try {
            // 1. 按引擎燃料类型加满油（汽油车 gasoline / 柴油车 diesel）
            //    电动车等非烃类燃料不强行写油箱，避免写入 MTS 不认可的流体。
            int maxLevel = vehicle.fuelTank.getMaxLevel();
            String fuelType = getEngineFuelType(vehicle);
            if (isHydrocarbonFuel(fuelType)) {
                vehicle.fuelTank.manuallySet(fuelType, "mts", maxLevel);
            }
        } catch (Exception e) {
            // 加油失败不致命，继续尝试启动
        }
        // 2. 挂最高前进挡（最高速挡）：动力才能传到轮子且能跑最快
        try {
            for (minecrafttransportsimulator.entities.instances.PartEngine engine : vehicle.engines) {
                double topGear = engine.forwardsGears;
                if (topGear < 1) topGear = 1;
                engine.currentGearVar.setTo(topGear, false);
            }
        } catch (Exception e) {
            // 挂挡失败不致命
        }
        // 3. 启动引擎
        startEngines(vehicle);
    }

    /**
     * 真正启动引擎（无人驾驶关键）。
     * IV 的引擎需要点火流程（startEngine），仅设 enginesOn 不够。
     * 对每个引擎部件调用 startEngine()，让引擎真正运转产生动力。
     */
    public static void startEngines(EntityVehicleF_Physics vehicle) {
        for (minecrafttransportsimulator.entities.instances.PartEngine engine : vehicle.engines) {
            try {
                // 用 autoStartEngine：会打开磁电机(magnetoVar)+电动启动器，引擎才能持续运行
                // （startEngine 只设 running=true，但 IV 每 tick 检查 magnetoVar，没开就熄火）
                engine.autoStartEngine();
                engine.startEngine();
            } catch (Exception e) {
                // 某个引擎启动失败不影响其他
            }
        }
        vehicle.enginesOn = true;
    }

    // ---- 自动驾驶核心：直接控制位置/朝向（服务端权威）----

    /** 读取车辆当前位置（IV 坐标，可复用） */
    public static Point3D getPosition(EntityVehicleF_Physics vehicle) {
        return vehicle.position;
    }

    /** 读取车辆当前朝向（旋转矩阵） */
    public static RotationMatrix getOrientation(EntityVehicleF_Physics vehicle) {
        return vehicle.orientation;
    }

    /**
     * 同步车辆到 MC 渲染实体（让玩家实时看到车辆移动）。
     * 直接改 position 只更新 IV 逻辑层，MC 渲染实体需要用 getExternalEntity 同步。
     */
    public static void syncPosition(EntityVehicleF_Physics vehicle) {
        try {
            minecrafttransportsimulator.mcinterface.IWrapperEntity external =
                    vehicle.world.getExternalEntity(vehicle.uniqueUUID);
            if (external != null) {
                external.setPosition(vehicle.position, false);
                external.setOrientation(vehicle.orientation);
            }
        } catch (Exception e) {
            // 同步失败不致命，跳过
        }
    }

    /**
     * 提交车辆移动增量（位移 + 旋转 + 速度）。
     * 这是 IV 提供的服务端权威移动接口。
     */
    public static void moveVehicle(EntityVehicleF_Physics vehicle,
                                   Point3D positionDelta,
                                   Point3D rotationDelta,
                                   double speedDelta) {
        vehicle.addToServerDeltas(positionDelta, rotationDelta, speedDelta);
    }
}