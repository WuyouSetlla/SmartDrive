package com.smartdrive.autopilot;

import com.mojang.logging.LogUtils;
import com.smartdrive.iv.IVVehicleControl;
import com.smartdrive.route.Route;
import com.smartdrive.route.RouteNode;
import minecrafttransportsimulator.baseclasses.Point3D;
import minecrafttransportsimulator.entities.instances.EntityVehicleF_Physics;
import minecrafttransportsimulator.entities.instances.PartEngine;
import org.slf4j.Logger;

/**
 * 自动驾驶控制器（M2：闭环 + 停靠等待 + 区间限速）。
 *
 * 控制原则：
 * - 车辆移动仍由 IV 物理引擎驱动（油门/刹车），不直接改 position；
 * - 转向通过 orientation + addToServerDeltas 提交旋转增量；
 * - 转向灯同时设置 turningLeft/Right 与 leftTurnLightVar/rightTurnLightVar，
 *   这样 IV 的灯光渲染和转向灯音效都会被激活。
 */
public class Autopilot {

    private static final Logger LOGGER = LogUtils.getLogger();

    private final Route route;
    /** 按路线长度规划出的巡航上限；实际车速仍由 IV 物理引擎决定 */
    private final double cruiseSpeed;
    private boolean approachingStart = true; // 首次驶向路线起点
    private boolean approachingRoute = false; // 未开始：先切入路线最近点
    private RouteNode approachTarget;         // 切入路线的最近投影点
    private int currentIndex = 0;            // 当前目标节点下标
    private int targetTicks = 0;             // 当前目标停留 tick，用于检测绕圈
    private double closestTargetDist = Double.MAX_VALUE;
    private double speed = 0.0;              // 内部规划速度（方块/tick）
    private boolean finished = false;        // 到终点并熄火
    private boolean waiting = false;         // 到站等待中
    private int waitTicks = 0;               // 剩余等待 tick
    private int tickCount = 0;

    // ---- 卡死检测与脱困 ----
    private enum RecoveryPhase { NONE, REVERSING, FORWARDING }
    private RecoveryPhase recoveryPhase = RecoveryPhase.NONE;
    private int recoveryTicks = 0;
    private int recoveryAttempts = 0;
    private int stuckTicks = 0;
    private double recoveryStartX = 0.0;
    private double recoveryStartZ = 0.0;
    private boolean failed = false;

    // ---- 起点大角度对齐：停稳 → 倒车调整 → 前进对准 → 正常跟线 ----
    private enum StartAlignPhase { NONE, HOLD, REVERSE, FORWARD }
    private StartAlignPhase startAlignPhase = StartAlignPhase.NONE;
    private boolean startAlignChecked = false;
    private int startAlignTicks = 0;
    private double startAlignYaw = 0.0;
    private int startAlignStuckTicks = 0;
    private double startAlignLastX = 0.0;
    private double startAlignLastZ = 0.0;
    private static final double START_ALIGN_MAX_ERROR = 110.0; // 超过此角度才需要倒车调整
    private static final double START_ALIGN_RADIUS = 12.0;     // 只在路线起点附近生效

    private static final int STUCK_TICKS = 50;          // 约 2.5 秒无速度判定卡死
    private static final int REVERSE_TICKS = 30;        // 倒车 1.5 秒
    private static final int FORWARD_TICKS = 40;        // 再尝试前进 2 秒
    private static final int MAX_RECOVERY_ATTEMPTS = 3;
    private static final double RECOVERY_SUCCESS_DIST = 1.5;

    // ---- 速度规划参数（梯形加减速）----
    private static final double MAX_SPEED = 4.00;      // 规划上限；IV 车辆实际极速通常低于此值
    private static final double MIN_CRUISE = 0.80;     // 极短路线的最低巡航速度
    private static final double ACCEL = 0.12;
    private static final double DECEL = 0.05;
    private static final double ARRIVE_DIST = 4.0;      // 普通路径点捕获距离（车身较大，留 4 格）
    private static final double STOP_ARRIVE_DIST = 2.5; // 停靠点判定距离
    private static final double FINAL_DIST = 2.5;       // 终点停车距离
    private static final double BRAKE_DIST = 20.0;      // 终点/停靠点减速区
    private static final double STOP_BRAKE_DIST = 12.0; // 停靠点减速区

    // ---- 平滑转向参数（前瞻点 + 比例转向 + 弯道减速）----
    private static final double LOOK_AHEAD_DIST = 4.2;   // 基础前瞻距离（越小越贴线）
    private static final double LOOK_AHEAD_MAX = 6.5;
    private static final double MAX_TURN_RATE = 5.0;     // 低速时每 tick 最大转向角度（度）
    private static final double TURN_PROPORTION = 0.30;
    private static final double SIGNAL_DIST = 25.0;     // 距离路口多远开始打转向灯
    private static final double SIGNAL_DONE_ANGLE = 10.0; // 车头与出弯方向误差小于此值才关灯

    // 转向灯保持状态：灯亮后一直保持，直到真正转过弯、车头对准出弯方向。
    private boolean turnSignalLatchLeft = false;
    private boolean turnSignalLatchRight = false;
    private boolean turnSignalWaitingExit = false;
    private int turnSignalCornerIndex = -1;
    private double turnSignalExitYaw = 0.0;

    public Autopilot(Route route) {
        this.route = route;
        // 用“加速能力 × 路线长度”估算能安全使用的巡航速度：
        // 长路线放开到车辆自身极速，短路线不会无意义地猛加速。
        double length = 0.0;
        for (int i = 1; i < route.size(); i++) {
            length += horizontalDistance(route.get(i - 1), route.get(i));
        }
        if (route.loop() && route.size() > 1) {
            length += horizontalDistance(route.get(route.size() - 1), route.get(0));
        }
        this.cruiseSpeed = Math.min(MAX_SPEED,
                Math.max(MIN_CRUISE, Math.sqrt(2.0 * ACCEL * length * 0.6)));
    }

    /**
     * 未开始状态：先驶向路线上离车辆最近的投影点，
     * 到达后再沿该段继续，不会强制回到 1 号路径点。
     */
    public Autopilot(Route route, Point3D startPosition) {
        this(route);
        approachNearestRoutePoint(startPosition);
    }

    /** 精确恢复：直接沿用停止时保存的目标节点，不重新计算最近段。 */
    public Autopilot(Route route, int currentIndex) {
        this(route);
        this.approachingStart = false;
        this.approachingRoute = false;
        this.speed = 0.0;
        this.waiting = false;
        this.waitTicks = 0;
        if (currentIndex >= 0 && currentIndex < route.size()) {
            this.currentIndex = currentIndex;
        }
        this.targetTicks = 0;
        this.closestTargetDist = Double.MAX_VALUE;
    }

    public boolean isApproachingRoute() {
        return approachingRoute;
    }

    private void approachNearestRoutePoint(Point3D position) {
        if (position == null || route.size() < 2) return;

        int bestTarget = 0;
        double bestDistance = Double.MAX_VALUE;
        RouteNode bestPoint = null;
        int segmentCount = route.loop() ? route.size() : route.size() - 1;

        for (int i = 0; i < segmentCount; i++) {
            RouteNode a = route.get(i);
            RouteNode b = route.get((i + 1) % route.size());
            double dx = b.x - a.x;
            double dy = b.y - a.y;
            double dz = b.z - a.z;
            double length2 = dx * dx + dz * dz;
            double t = length2 < 0.001 ? 0.0
                    : ((position.x - a.x) * dx + (position.z - a.z) * dz) / length2;
            t = Math.max(0.0, Math.min(1.0, t));
            double px = a.x + dx * t;
            double py = a.y + dy * t;
            double pz = a.z + dz * t;
            double ddx = position.x - px;
            double ddz = position.z - pz;
            double distance = ddx * ddx + ddz * ddz;
            if (distance < bestDistance) {
                bestDistance = distance;
                bestTarget = (i + 1) % route.size();
                bestPoint = new RouteNode(px, py, pz);
            }
        }

        approachingStart = false;
        approachingRoute = true;
        approachTarget = bestPoint;
        currentIndex = bestTarget;
        targetTicks = 0;
        closestTargetDist = Double.MAX_VALUE;
        speed = 0.0;
        waiting = false;
        waitTicks = 0;
    }

    /** 车辆到当前路线段的横向偏离距离（格）。 */
    public double getRouteDeviation(Point3D position) {
        if (position == null || route.size() < 2 || approachingRoute || approachingStart) {
            return 0.0;
        }
        int prevIndex = currentIndex - 1;
        if (prevIndex < 0) {
            if (!route.loop()) return 0.0;
            prevIndex = route.size() - 1;
        }
        RouteNode a = route.get(prevIndex);
        RouteNode b = route.get(currentIndex);
        double dx = b.x - a.x;
        double dz = b.z - a.z;
        double length = Math.sqrt(dx * dx + dz * dz);
        if (length < 0.001) return 0.0;
        double relX = position.x - a.x;
        double relZ = position.z - a.z;
        return Math.abs(relX * dz - relZ * dx) / length;
    }

    /** 当前目标节点到车辆所在路线段的进度（0~1，可用于保存/显示）。 */
    public double getProgressT(Point3D position) {
        if (position == null || route.size() < 2 || approachingRoute) return 0.0;
        int prevIndex = currentIndex - 1;
        if (prevIndex < 0) {
            if (!route.loop()) return 0.0;
            prevIndex = route.size() - 1;
        }
        RouteNode a = route.get(prevIndex);
        RouteNode b = route.get(currentIndex);
        double dx = b.x - a.x;
        double dz = b.z - a.z;
        double length2 = dx * dx + dz * dz;
        if (length2 < 0.001) return 0.0;
        double t = ((position.x - a.x) * dx + (position.z - a.z) * dz) / length2;
        return Math.max(0.0, Math.min(1.0, t));
    }

    public boolean isFinished() {
        return finished;
    }

    /** 是否因连续卡死而失败。 */
    public boolean isFailed() {
        return failed;
    }

    public String getFailureMessage() {
        return "自动驾驶失败：车辆连续卡住，已尝试倒车脱困但仍无法移动";
    }

    public int getCurrentIndex() {
        return currentIndex;
    }

    /** 每 tick 调用：驱动车辆沿路线前进 */
    public void tick(EntityVehicleF_Physics vehicle) {
        tickCount++;
        if (finished) {
            IVVehicleControl.hardStop(vehicle);
            return;
        }
        if (!vehicle.isValid) {
            finished = true;
            return;
        }
        if (route.size() == 0) {
            finished = true;
            return;
        }

        // ---- 到站等待：踩刹车保持，等待结束后继续 ----
        if (waiting) {
            IVVehicleControl.holdAtStop(vehicle);
            IVVehicleControl.setTurnSignals(vehicle, false, false);
            if (waitTicks > 0) waitTicks--;
            if (waitTicks <= 0) {
                waiting = false;
                onNodePassed();
            }
            return;
        }

        // 倒车脱困阶段不需要目标点
        if (recoveryPhase == RecoveryPhase.REVERSING) {
            handleReversing(vehicle);
            return;
        }

        Point3D pos = vehicle.position;

        // 起点与路线第一段方向夹角过大时（例如跑完正向、要沿对向车道返程），
        // 按“停稳 → 倒车调整 → 前进对准 → 正常跟线”处理，避免原地绕圈。
        // 只在“从当前位置切入路线”的启动方式下检查，不影响正常行驶和精确继续。
        if (!startAlignChecked && approachingRoute && route.size() >= 2) {
            startAlignChecked = true;
            RouteNode first = route.get(0);
            RouteNode second = route.get(1);
            double directionYaw = Math.toDegrees(Math.atan2(
                    second.x - first.x, second.z - first.z));
            double headingError = Math.abs(normalizeAngle(
                    directionYaw - vehicle.orientation.angles.y));
            double startDistance = Math.hypot(first.x - pos.x, first.z - pos.z);
            if (headingError > START_ALIGN_MAX_ERROR && startDistance < START_ALIGN_RADIUS) {
                startAlignPhase = StartAlignPhase.HOLD;
                startAlignTicks = 10;
                startAlignYaw = directionYaw;
                startAlignStuckTicks = 0;
                startAlignLastX = pos.x;
                startAlignLastZ = pos.z;
                speed = 0.0;
                IVVehicleControl.setForwardGear(vehicle);
                IVVehicleControl.holdAtStop(vehicle);
                IVVehicleControl.setTurnSignals(vehicle, false, false);
                LOGGER.info(String.format(
                        "[SmartDrive] start align: error=%.0f dist=%.1f -> stop/reverse",
                        headingError, startDistance));
            }
        }
        if (startAlignPhase != StartAlignPhase.NONE) {
            handleStartAlign(vehicle, pos);
            return;
        }

        // ---- 未开始/已完成重启：先切入路线最近点 ----
        if (approachingRoute) {
            if (approachTarget == null) {
                approachingRoute = false;
            } else {
                double dx = approachTarget.x - pos.x;
                double dz = approachTarget.z - pos.z;
                double dist = Math.sqrt(dx * dx + dz * dz);
                if (dist < ARRIVE_DIST) {
                    approachingRoute = false;
                    speed = 0.0;
                    clearTurnSignalLatch();
                    IVVehicleControl.setBrake(vehicle, 1.0);
                    IVVehicleControl.setThrottle(vehicle, 0.0);
                    IVVehicleControl.setTurnSignals(vehicle, false, false);
                    return;
                }
                drive(vehicle, approachTarget, dist, true);
                return;
            }
        }

        // ---- 首次驶向路线起点 ----
        if (approachingStart) {
            RouteNode target = route.get(0);
            double dx = target.x - pos.x;
            double dz = target.z - pos.z;
            double dist = Math.sqrt(dx * dx + dz * dz);
            if (recoveryPhase == RecoveryPhase.FORWARDING) {
                handleForwarding(vehicle, target, dist, true);
                return;
            }
            if (dist < ARRIVE_DIST) {
                approachingStart = false;
                currentIndex = route.size() > 1 ? 1 : 0;
                targetTicks = 0;
                closestTargetDist = Double.MAX_VALUE;
                speed = 0.0;
                IVVehicleControl.setBrake(vehicle, 1.0);
                IVVehicleControl.setThrottle(vehicle, 0.0);
                IVVehicleControl.setTurnSignals(vehicle, false, false);
                return;
            }
            // 接近起点时必须直接瞄准起点，不能使用“越过节点后”的前瞻点，否则会绕圈
            drive(vehicle, target, dist, true);
            return;
        }

        RouteNode target = route.get(currentIndex);
        double dx = target.x - pos.x;
        double dz = target.z - pos.z;
        double dist = Math.sqrt(dx * dx + dz * dz);

        if (recoveryPhase == RecoveryPhase.FORWARDING) {
            handleForwarding(vehicle, target, dist, false);
            return;
        }

        boolean finalNonLoop = !route.loop() && currentIndex == route.size() - 1;
        boolean stopNode = target.hasStop() && !finalNonLoop;

        // ---- 终点：精准停车 + 熄火 ----
        if (finalNonLoop) {
            if (dist < FINAL_DIST) {
                finished = true;
                clearTurnSignalLatch();
                IVVehicleControl.setTurnSignals(vehicle, false, false);
                // 到终点立刻熄火并清掉残余动量，避免滑行
                IVVehicleControl.hardStop(vehicle);
                return;
            }
        } else if (stopNode) {
            // 到站：低速贴近节点后进入等待
            if (dist < STOP_ARRIVE_DIST && vehicle.velocity < 0.10) {
                waiting = true;
                waitTicks = Math.max(1, (int) Math.round(target.stopSeconds * 20.0));
                clearTurnSignalLatch();
                IVVehicleControl.holdAtStop(vehicle);
                IVVehicleControl.setTurnSignals(vehicle, false, false);
                return;
            }
        } else {
            // 普通节点：曲线段点很密，使用适中的捕获距离，避免绕点转圈。
            targetTicks++;
            closestTargetDist = Math.min(closestTargetDist, dist);
            double arrival = arrivalDistance();
            if (dist < arrival || (dist < ARRIVE_DIST && hasPassedWaypoint(pos, target))) {
                onNodePassed();
                return;
            }
            // 已经靠近过目标却开始越绕越远：视为绕点，跳过该密曲线点。
            if (targetTicks > 80 && closestTargetDist < 8.0
                    && dist > closestTargetDist + 1.2) {
                onNodePassed();
                return;
            }
        }

        // 停靠点/终点直接瞄准节点，保证停得准；普通节点用前瞻点平滑过弯
        drive(vehicle, target, dist, stopNode || finalNonLoop);
    }

    /** 速度规划 + 转向 + 油门刹车 + 引擎/灯光 */
    private void drive(EntityVehicleF_Physics vehicle, RouteNode target, double dist, boolean directToTarget) {
        Point3D pos = vehicle.position;
        double actualSpeed = vehicle.velocity;

        // ---- 目标速度：路线长度 / 当前路段长度 / 航向误差 / 弯道 / 停车减速 ----
        double targetSpeed = cruiseSpeed;
        if (target.hasSpeedLimit()) {
            targetSpeed = Math.min(targetSpeed, target.speedLimit);
        }

        // 接近起点不要冲；正常路段按“当前这一段有多长”限速
        if (approachingStart) {
            targetSpeed = Math.min(targetSpeed, 1.20);
        } else {
            targetSpeed = Math.min(targetSpeed, segmentSpeedLimit(currentSegmentLength()));
        }

        // 车头与目标方向差得越多，越要先减速再转，避免高速冲出路線
        double targetYawDeg = Math.toDegrees(Math.atan2(target.x - pos.x, target.z - pos.z));
        double headingError = Math.abs(normalizeAngle(targetYawDeg - vehicle.orientation.angles.y));
        if (headingError > 75.0) {
            targetSpeed = Math.min(targetSpeed, 0.50);
        } else if (headingError > 50.0) {
            targetSpeed = Math.min(targetSpeed, 0.80);
        } else if (headingError > 30.0) {
            targetSpeed = Math.min(targetSpeed, 1.20);
        }

        double corner = getCornerAngle();
        // 高速时提前更远开始减速；过弯速度按角度直接限制，不再只是“巡航 × 比例”
        double cornerBrakeDist = Math.max(35.0, cruiseSpeed * 20.0);
        if (corner > 25.0 && dist < cornerBrakeDist) {
            double slow = Math.max(0.3, 1.0 - (corner - 25.0) / 90.0);
            double cornerSpeed = Math.max(0.45, 1.40 * (1.0 - corner / 180.0));
            targetSpeed = Math.min(targetSpeed, Math.min(cornerSpeed, cruiseSpeed * slow));
        }

        boolean finalNonLoop = !route.loop() && !approachingStart
                && currentIndex == route.size() - 1;
        boolean stopNode = !approachingStart && target.hasStop() && !finalNonLoop;
        double remainingToStop = distanceToNextMandatoryStop(dist);
        if (finalNonLoop || stopNode || remainingToStop < Double.MAX_VALUE) {
            // 高速时预留更长的制动距离
            double brakeDist = Math.max(
                    finalNonLoop ? BRAKE_DIST : (stopNode ? STOP_BRAKE_DIST : BRAKE_DIST),
                    cruiseSpeed * (finalNonLoop ? 18.0 : 12.0));
            if (remainingToStop < brakeDist) {
                targetSpeed = Math.min(targetSpeed, cruiseSpeed * Math.max(0.0, remainingToStop) / brakeDist);
            }
        }

        if (speed < targetSpeed) {
            speed = Math.min(targetSpeed, speed + ACCEL);
        } else if (speed > targetSpeed) {
            speed = Math.max(targetSpeed, speed - DECEL);
        }

        // 有油门需求但长时间完全不动 → 卡死，开始倒车脱困
        if (updateStuck(vehicle, targetSpeed, actualSpeed)) {
            return;
        }

        // ---- 转向：接近起点时直瞄节点；正常行驶用受限前瞻点 ----
        Point3D aimPoint;
        if (directToTarget) {
            aimPoint = new Point3D(target.x, target.y, target.z);
        } else {
            // 前瞻点始终落在“车辆→当前节点”之间，绝不越过当前节点。
            // 这样不会绕圈，也不会为了看下一段而切掉当前路径点。
            double lookAhead = Math.min(LOOK_AHEAD_MAX,
                    Math.min(LOOK_AHEAD_DIST + Math.max(0.0, corner) * 0.03,
                            Math.max(1.0, dist - 0.3)));
            // 密曲线的点间距很小，前瞻不能越过当前节点太多，否则会切弯。
            double segment = currentSegmentLength();
            if (segment > 0.05) {
                lookAhead = Math.min(lookAhead, Math.max(0.55, segment * 0.85));
            }
            aimPoint = getLookAheadPoint(vehicle, lookAhead);
        }

        double targetYaw = Math.toDegrees(Math.atan2(aimPoint.x - pos.x, aimPoint.z - pos.z));
        try {
            double currentYaw = vehicle.orientation.angles.y;
            double delta = normalizeAngle(targetYaw - currentYaw);
            // 速度越高，允许的转向角速度越小，转弯半径更真实
            double maxTurnRate = MAX_TURN_RATE / (1.0 + Math.max(0.0, actualSpeed) * 2.0);
            maxTurnRate = Math.max(1.2, Math.min(MAX_TURN_RATE, maxTurnRate));
            double prop = corner > 30.0 ? TURN_PROPORTION * 1.1 : TURN_PROPORTION;
            double step = clamp(delta * prop, -maxTurnRate, maxTurnRate);
            vehicle.orientation.rotateY(step);
            // 提交旋转增量，保证客户端轮子/接地状态同步
            vehicle.addToServerDeltas(new Point3D(0, 0, 0), new Point3D(0, step, 0), 0);
        } catch (Exception ignored) {
            // 转向失败不致命
        }

        // ---- 转向灯（同时更新布尔字段和灯光变量）----
        updateTurnSignals(vehicle, dist);

        // ---- 引擎：未全部运转时续力点火 ----
        ensureEngineRunning(vehicle);

        // ---- 油门 / 刹车 ----
        if (actualSpeed > targetSpeed + 0.03) {
            IVVehicleControl.setBrake(vehicle, 1.0);
            IVVehicleControl.setThrottle(vehicle, 0.0);
        } else if (actualSpeed < targetSpeed) {
            IVVehicleControl.setBrake(vehicle, 0.0);
            IVVehicleControl.setThrottle(vehicle, 1.0);
        } else {
            IVVehicleControl.setBrake(vehicle, 0.0);
            IVVehicleControl.setThrottle(vehicle, 0.0);
        }

        // ---- 日志（每 40 tick ≈ 2 秒）----
        if (tickCount % 40 == 0) {
            StringBuilder engInfo = new StringBuilder();
            engInfo.append("engCount=").append(vehicle.engines.size());
            for (PartEngine e : vehicle.engines) {
                engInfo.append(" [run=").append(e.running)
                        .append(",rpm=").append(String.format("%.0f", e.rpm))
                        .append(",mag=").append(e.magnetoVar.isActive)
                        .append(",fuel=").append(String.format("%.1f", vehicle.fuelTank.getFluidLevel()))
                        .append("]");
            }
            LOGGER.info(String.format(
                    "[SmartDrive] route=%s tick=%d pos=(%.1f,%.1f,%.1f) target=%d dist=%.1f speed=%.2f actual=%.2f throttle=%.0f brake=%.0f signals=%s %s",
                    route.name(), tickCount, pos.x, pos.y, pos.z, currentIndex, dist, speed, actualSpeed,
                    actualSpeed < targetSpeed ? 1.0 : 0.0,
                    actualSpeed > targetSpeed + 0.03 ? 1.0 : 0.0,
                    vehicle.turningLeft ? "L" : (vehicle.turningRight ? "R" : "-"),
                    engInfo));
        }
    }

    /**
     * 卡死检测：目标速度不低、引擎在转、但实际速度接近 0。
     * 连续 50 tick（约 2.5 秒）即进入倒车脱困。
     */
    private boolean updateStuck(EntityVehicleF_Physics vehicle, double targetSpeed, double actualSpeed) {
        if (recoveryPhase != RecoveryPhase.NONE || waiting || failed || finished) {
            return false;
        }
        if (targetSpeed > 0.20
                && actualSpeed < 0.05
                && IVVehicleControl.isAnyEngineRunning(vehicle)) {
            stuckTicks++;
            if (stuckTicks >= STUCK_TICKS) {
                return beginRecovery(vehicle);
            }
        } else {
            stuckTicks = 0;
        }
        return false;
    }

    /** 开始一轮倒车；超过最大尝试次数则失败停车。 */
    private boolean beginRecovery(EntityVehicleF_Physics vehicle) {
        recoveryAttempts++;
        if (recoveryAttempts > MAX_RECOVERY_ATTEMPTS) {
            recoveryPhase = RecoveryPhase.NONE;
            failed = true;
            finished = true;
            IVVehicleControl.hardStop(vehicle);
            LOGGER.warn("[SmartDrive] vehicle stuck, recovery failed after {} attempts", MAX_RECOVERY_ATTEMPTS);
            return true;
        }

        recoveryPhase = RecoveryPhase.REVERSING;
        recoveryTicks = REVERSE_TICKS;
        stuckTicks = 0;
        recoveryStartX = vehicle.position.x;
        recoveryStartZ = vehicle.position.z;
        IVVehicleControl.setReverseGear(vehicle);
        LOGGER.warn("[SmartDrive] vehicle stuck, reversing to recover (attempt {}/{})",
                recoveryAttempts, MAX_RECOVERY_ATTEMPTS);
        return true;
    }

    /**
     * 起点大角度对齐状态机：
     * HOLD（踩住刹车停稳）→ REVERSE（倒挡、边倒边把车头转向路线方向）
     * → FORWARD（前进挡，角度还大就原地慢慢转，角度小了再给油）
     * → 回到正常路线跟随。
     *
     * 只影响“起步时车头与路线第一段夹角超过 110°”的情况，
     * 不修改任何正常行驶中的转向或速度参数。
     */
    private void handleStartAlign(EntityVehicleF_Physics vehicle, Point3D pos) {
        // 起步前确保引擎没有在等待期间熄火，否则倒车/前进都不会有动力。
        ensureEngineRunning(vehicle);
        switch (startAlignPhase) {
            case HOLD -> {
                IVVehicleControl.holdAtStop(vehicle);
                IVVehicleControl.setTurnSignals(vehicle, false, false);
                if (--startAlignTicks <= 0) {
                    startAlignPhase = StartAlignPhase.REVERSE;
                    startAlignTicks = 0;
                    startAlignStuckTicks = 0;
                    startAlignLastX = pos.x;
                    startAlignLastZ = pos.z;
                    IVVehicleControl.setGear(vehicle, -1);
                    IVVehicleControl.setBrake(vehicle, 0.0);
                    IVVehicleControl.setThrottle(vehicle, 0.35);
                }
            }
            case REVERSE -> {
                startAlignTicks++;
                IVVehicleControl.setGear(vehicle, -1);
                IVVehicleControl.setBrake(vehicle, 0.0);
                IVVehicleControl.setThrottle(vehicle, 0.35);
                double error = turnTowardRoute(vehicle, 2.0, 0.22);
                // 倒车速度很低，这里只要确认车真的动了；同时限制倒车时间/距离，避免倒出路面
                double moved = Math.hypot(pos.x - startAlignLastX, pos.z - startAlignLastZ);
                startAlignStuckTicks = moved < 0.005 ? startAlignStuckTicks + 1 : 0;
                if (startAlignTicks % 10 == 0) {
                    startAlignLastX = pos.x;
                    startAlignLastZ = pos.z;
                }
                if (Math.abs(error) < 80.0 || startAlignTicks > 60 || startAlignStuckTicks > 25) {
                    startAlignPhase = StartAlignPhase.FORWARD;
                    startAlignTicks = 0;
                    IVVehicleControl.setForwardGear(vehicle);
                    LOGGER.info(String.format(
                            "[SmartDrive] start align: reverse done error=%.0f -> forward",
                            error));
                }
            }
            case FORWARD -> {
                startAlignTicks++;
                IVVehicleControl.setForwardGear(vehicle);
                IVVehicleControl.setTurnSignals(vehicle, false, false);
                double error = turnTowardRoute(vehicle, 4.0, 0.35);
                if (Math.abs(error) > 50.0) {
                    // 角度还很大时先原地缓慢转，别急着开出路口
                    IVVehicleControl.setBrake(vehicle, 1.0);
                    IVVehicleControl.setThrottle(vehicle, 0.0);
                } else {
                    IVVehicleControl.setBrake(vehicle, 0.0);
                    IVVehicleControl.setThrottle(vehicle, 0.45);
                }
                if (Math.abs(error) < 22.0 || startAlignTicks > 80) {
                    startAlignPhase = StartAlignPhase.NONE;
                    speed = 0.0;
                    stuckTicks = 0;
                    targetTicks = 0;
                    closestTargetDist = Double.MAX_VALUE;
                    approachNearestRoutePoint(pos);
                    LOGGER.info(String.format(
                            "[SmartDrive] start align: forward done error=%.0f ticks=%d -> route follow",
                            error, startAlignTicks));
                }
            }
            default -> startAlignPhase = StartAlignPhase.NONE;
        }
    }

    /** 把车头朝路线第一段方向旋转，返回旋转后的角度误差（度）。 */
    private double turnTowardRoute(EntityVehicleF_Physics vehicle,
                                   double maxStep, double proportion) {
        double currentYaw = vehicle.orientation.angles.y;
        double error = normalizeAngle(startAlignYaw - currentYaw);
        double step = clamp(error * proportion, -maxStep, maxStep);
        try {
            vehicle.orientation.rotateY(step);
            vehicle.addToServerDeltas(new Point3D(0, 0, 0), new Point3D(0, step, 0), 0);
        } catch (Exception ignored) {
            // 转向失败时下一 tick 继续
        }
        return normalizeAngle(error - step);
    }

    private void handleReversing(EntityVehicleF_Physics vehicle) {
        IVVehicleControl.setReverseGear(vehicle);
        if (--recoveryTicks <= 0) {
            recoveryPhase = RecoveryPhase.FORWARDING;
            recoveryTicks = FORWARD_TICKS;
            recoveryStartX = vehicle.position.x;
            recoveryStartZ = vehicle.position.z;
            IVVehicleControl.setForwardGear(vehicle);
        }
    }

    private void handleForwarding(EntityVehicleF_Physics vehicle, RouteNode target,
                                  double dist, boolean directToTarget) {
        double dx = vehicle.position.x - recoveryStartX;
        double dz = vehicle.position.z - recoveryStartZ;
        if (Math.sqrt(dx * dx + dz * dz) > RECOVERY_SUCCESS_DIST) {
            recoveryPhase = RecoveryPhase.NONE;
            recoveryAttempts = 0;
            stuckTicks = 0;
            LOGGER.info("[SmartDrive] vehicle recovered from stuck state");
            return;
        }

        if (--recoveryTicks <= 0) {
            beginRecovery(vehicle);
            return;
        }

        IVVehicleControl.setForwardGear(vehicle);
        drive(vehicle, target, dist, directToTarget);
    }

    /**
     * 是否已经从当前路径点附近实际越过。
     * 要求：投影已经越过节点，横向偏差 < 4 格，且距节点 < 8 格。
     * 这样既不会在十几格外提前跳点，也能处理高速略微冲过节点的情况。
     */
    private boolean hasPassedWaypoint(Point3D pos, RouteNode target) {
        if (route.size() < 2) return false;
        int prevIndex = currentIndex - 1;
        if (prevIndex < 0) {
            if (!route.loop()) return false;
            prevIndex = route.size() - 1;
        }
        RouteNode prev = route.get(prevIndex);
        double segX = target.x - prev.x;
        double segZ = target.z - prev.z;
        double segLen2 = segX * segX + segZ * segZ;
        if (segLen2 < 0.01) return false;

        double relX = pos.x - prev.x;
        double relZ = pos.z - prev.z;
        double t = (relX * segX + relZ * segZ) / segLen2;
        double lateral = Math.abs(relX * segZ - relZ * segX) / Math.sqrt(segLen2);
        double dx = target.x - pos.x;
        double dz = target.z - pos.z;
        double dist = Math.sqrt(dx * dx + dz * dz);

        double segment = currentSegmentLength();
        double lateralLimit = Math.max(1.2, Math.min(2.4, segment * 0.55));
        return t >= 1.0 && lateral < lateralLimit && dist < Math.max(2.5, ARRIVE_DIST * 0.8);
    }

    /** 密曲线使用更小的路径点捕获距离，避免切弯。 */
    private double arrivalDistance() {
        if (route.size() < 2) return ARRIVE_DIST;
        double segment = currentSegmentLength();
        if (segment < 4.0) {
            return clamp(segment * 0.8, 1.5, 3.0);
        }
        return ARRIVE_DIST;
    }

    /** 切换节点；闭环时从终点回到起点 */
    private void onNodePassed() {
        waiting = false;
        waitTicks = 0;
        stuckTicks = 0;
        targetTicks = 0;
        closestTargetDist = Double.MAX_VALUE;
        if (currentIndex >= route.size() - 1) {
            if (route.loop()) {
                currentIndex = 0;
                speed = 0.0;
            } else {
                finished = true;
            }
        } else {
            currentIndex++;
        }
    }

    /** 计算到下一个必须停车节点（停靠点或非闭环终点）的剩余距离。 */
    private double distanceToNextMandatoryStop(double distToTarget) {
        if (approachingStart) return distToTarget;
        double total = distToTarget;
        int idx = currentIndex;
        for (int step = 0; step < route.size(); step++) {
            RouteNode node = route.get(idx);
            if (node.hasStop() || (!route.loop() && idx == route.size() - 1)) {
                return total;
            }
            int next = idx + 1;
            if (next >= route.size()) {
                if (!route.loop()) return total;
                next = 0;
            }
            total += horizontalDistance(node, route.get(next));
            idx = next;
        }
        return Double.MAX_VALUE;
    }

    /** 根据目标节点处的转角点亮/关闭转向灯。 */
    private void updateTurnSignals(EntityVehicleF_Physics vehicle, double distToTarget) {
        // 已点亮转向灯：必须已经越过路口，并且车头对准出弯方向后才熄灭。
        if (turnSignalWaitingExit) {
            boolean passedCorner = turnSignalCornerIndex >= 0
                    && currentIndex != turnSignalCornerIndex;
            double headingError = Math.abs(normalizeAngle(
                    vehicle.orientation.angles.y - turnSignalExitYaw));
            if (passedCorner && headingError < SIGNAL_DONE_ANGLE) {
                clearTurnSignalLatch();
            } else {
                IVVehicleControl.setTurnSignals(vehicle,
                        turnSignalLatchLeft, turnSignalLatchRight);
                return;
            }
        }

        if (!approachingStart && !approachingRoute && distToTarget < SIGNAL_DIST) {
            double angle = getCornerAngle();
            double direction = getCornerDirection();
            int nextIndex = currentIndex + 1;
            double exitYaw = 0.0;
            if (nextIndex >= route.size() && !route.loop()) {
                clearTurnSignalLatch();
                IVVehicleControl.setTurnSignals(vehicle, false, false);
                return;
            }
            if (nextIndex >= route.size()) nextIndex = 0;
            RouteNode corner = route.get(currentIndex);
            RouteNode next = route.get(nextIndex);
            exitYaw = Math.toDegrees(Math.atan2(next.x - corner.x, next.z - corner.z));

            // 曲线被采样成密集小点，单点转角可能只有几度；提前检查前方一段路线，
            // 否则转向灯要到弯道中间才亮，用户会听不到/看不到打灯。
            double[] upcoming = getUpcomingTurn();
            if (upcoming[0] > angle) {
                angle = upcoming[0];
                direction = upcoming[1];
                exitYaw = upcoming[2];
            }
            if (angle > 15.0) {
                // IV 的 yaw 正方向与“右转”相反，这里按实际游戏表现对调左右
                turnSignalLatchLeft = direction > 0;
                turnSignalLatchRight = direction < 0;
                turnSignalExitYaw = exitYaw;
                turnSignalWaitingExit = true;
                turnSignalCornerIndex = currentIndex;
                IVVehicleControl.setTurnSignals(vehicle,
                        turnSignalLatchLeft, turnSignalLatchRight);
                return;
            }
        }
        IVVehicleControl.setTurnSignals(vehicle, false, false);
    }

    private void clearTurnSignalLatch() {
        turnSignalLatchLeft = false;
        turnSignalLatchRight = false;
        turnSignalWaitingExit = false;
        turnSignalCornerIndex = -1;
        turnSignalExitYaw = 0.0;
    }

    /** 确保所有引擎都在运转；未启动时持续加油/点火。 */
    private void ensureEngineRunning(EntityVehicleF_Physics vehicle) {
        try {
            boolean allRunning = !vehicle.engines.isEmpty();
            for (PartEngine engine : vehicle.engines) {
                if (!engine.running) {
                    allRunning = false;
                    break;
                }
            }
            if (!allRunning) {
                IVVehicleControl.refuelAndStart(vehicle);
            }
        } catch (Exception ignored) {
            // 启动失败不致命，下 tick 继续
        }
    }

    /**
     * 前瞻点：从车辆当前位置出发，沿路线往前走，找到距离 lookAhead 远的路线上的点。
     * 闭环路线会从最后一个节点回到第一个节点继续累计。
     */
    private Point3D getLookAheadPoint(EntityVehicleF_Physics vehicle, double lookAhead) {
        double px = vehicle.position.x;
        double pz = vehicle.position.z;

        int index = approachingStart ? 0 : currentIndex;
        if (index >= route.size()) index = 0;
        RouteNode startNode = route.get(index);

        double accumulated = Math.sqrt((startNode.x - px) * (startNode.x - px)
                + (startNode.z - pz) * (startNode.z - pz));

        // 车辆离当前目标还比前瞻距离远时，前瞻点必须落在“车辆 → 当前节点”这段上。
        // 旧逻辑会直接跳到节点之后，导致车辆绕着当前路径点转圈。
        if (accumulated >= lookAhead) {
            if (accumulated < 0.001) {
                return new Point3D(startNode.x, startNode.y, startNode.z);
            }
            double t = lookAhead / accumulated;
            return new Point3D(
                    px + (startNode.x - px) * t,
                    vehicle.position.y + (startNode.y - vehicle.position.y) * t,
                    pz + (startNode.z - pz) * t);
        }

        RouteNode prev = startNode;
        int idx = index;

        for (int step = 0; step < route.size(); step++) {
            int nextIdx = idx + 1;
            if (nextIdx >= route.size()) {
                if (!route.loop()) break;
                nextIdx = 0;
            }
            RouteNode node = route.get(nextIdx);
            double segLen = horizontalDistance(prev, node);
            if (accumulated + segLen >= lookAhead) {
                double t = segLen <= 0.001 ? 0.0 : (lookAhead - accumulated) / segLen;
                return new Point3D(prev.x + (node.x - prev.x) * t,
                        prev.y, prev.z + (node.z - prev.z) * t);
            }
            accumulated += segLen;
            prev = node;
            idx = nextIdx;
        }
        return new Point3D(prev.x, prev.y, prev.z);
    }

    /**
     * 当前路径点处的转角（度）：上一段到下一段的方向变化。
     * 闭环时首尾相连计算。
     */
    private double getCornerAngle() {
        if (approachingStart || route.size() < 3) return 0;
        int prevIdx = currentIndex - 1;
        int nextIdx = currentIndex + 1;
        if (prevIdx < 0) {
            if (!route.loop()) return 0;
            prevIdx = route.size() - 1;
        }
        if (nextIdx >= route.size()) {
            if (!route.loop()) return 0;
            nextIdx = 0;
        }
        RouteNode a = route.get(prevIdx);
        RouteNode b = route.get(currentIndex);
        RouteNode c = route.get(nextIdx);
        double dx1 = b.x - a.x, dz1 = b.z - a.z;
        double dx2 = c.x - b.x, dz2 = c.z - b.z;
        double yaw1 = Math.toDegrees(Math.atan2(dx1, dz1));
        double yaw2 = Math.toDegrees(Math.atan2(dx2, dz2));
        double angle = Math.abs(normalizeAngle(yaw2 - yaw1));
        return angle;
    }

    /**
     * 当前路径点处的转弯方向：>0 右转，<0 左转，0 直行。
     */
    private double getCornerDirection() {
        if (approachingStart || route.size() < 3) return 0;
        int prevIdx = currentIndex - 1;
        int nextIdx = currentIndex + 1;
        if (prevIdx < 0) {
            if (!route.loop()) return 0;
            prevIdx = route.size() - 1;
        }
        if (nextIdx >= route.size()) {
            if (!route.loop()) return 0;
            nextIdx = 0;
        }
        RouteNode a = route.get(prevIdx);
        RouteNode b = route.get(currentIndex);
        RouteNode c = route.get(nextIdx);
        double dx1 = b.x - a.x, dz1 = b.z - a.z;
        double dx2 = c.x - b.x, dz2 = c.z - b.z;
        double yaw1 = Math.toDegrees(Math.atan2(dx1, dz1));
        double yaw2 = Math.toDegrees(Math.atan2(dx2, dz2));
        return normalizeAngle(yaw2 - yaw1);
    }

    /**
     * 前方一段路线的最大转角与出弯朝向。
     * 用于提前打转向灯，不使用它修改车辆速度。
     */
    private double[] getUpcomingTurn() {
        if (approachingStart || approachingRoute || route.size() < 3) {
            return new double[]{0.0, 0.0, 0.0};
        }
        int prevIdx = currentIndex - 1;
        if (prevIdx < 0) {
            if (!route.loop()) return new double[]{0.0, 0.0, 0.0};
            prevIdx = route.size() - 1;
        }
        double startYaw = segmentYaw(prevIdx, currentIndex);
        double maxAngle = 0.0;
        double turnDirection = 0.0;
        double exitYaw = startYaw;
        int steps = Math.min(18, route.size() - 1);
        for (int step = 0; step < steps; step++) {
            int from = currentIndex + step;
            int to = from + 1;
            if (to >= route.size()) {
                if (!route.loop()) break;
                to = 0;
            }
            if (from >= route.size()) from = 0;
            double yaw = segmentYaw(from, to);
            double delta = normalizeAngle(yaw - startYaw);
            if (Math.abs(delta) > maxAngle) {
                maxAngle = Math.abs(delta);
                turnDirection = delta;
                exitYaw = yaw;
            }
        }
        return new double[]{maxAngle, turnDirection, exitYaw};
    }

    private double segmentYaw(int fromIndex, int toIndex) {
        RouteNode from = route.get(fromIndex);
        RouteNode to = route.get(toIndex);
        return Math.toDegrees(Math.atan2(to.x - from.x, to.z - from.z));
    }

    /**
     * 当前路段长度决定的速度上限。
     * 只有真正很长的直线段才允许高速；短路段强行高速会来不及转弯。
     */
    private double segmentSpeedLimit(double segmentLength) {
        if (segmentLength >= 200.0) return 4.0;
        if (segmentLength >= 100.0) return 3.0;
        if (segmentLength >= 50.0) return 2.0;
        if (segmentLength >= 30.0) return 1.4;
        return 0.9;
    }

    /** 当前目标点所在路段的长度（闭环时包含最后一点到第一点）。 */
    private double currentSegmentLength() {
        if (route.size() < 2 || approachingStart) return 0.0;
        int prevIndex = currentIndex - 1;
        if (prevIndex < 0) {
            if (!route.loop()) return 0.0;
            prevIndex = route.size() - 1;
        }
        return horizontalDistance(route.get(prevIndex), route.get(currentIndex));
    }

    private static double horizontalDistance(RouteNode a, RouteNode b) {
        double dx = b.x - a.x;
        double dz = b.z - a.z;
        return Math.sqrt(dx * dx + dz * dz);
    }

    /** 把角度归一化到 [-180, 180]。 */
    private static double normalizeAngle(double angle) {
        while (angle > 180.0) angle -= 360.0;
        while (angle < -180.0) angle += 360.0;
        return angle;
    }

    private static double clamp(double value, double min, double max) {
        return Math.max(min, Math.min(max, value));
    }
}


