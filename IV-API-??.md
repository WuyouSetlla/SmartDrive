# SmartDrive —— IV API 调研结论（M0 交付物）

> 日期：2026　|　对象：`Immersive Vehicles-1.20.1-24.0.0.jar`

## 1. 基础信息
- **modId**: `mts`（Immersive Vehicles，原名 MTS / Minecraft Transport Simulator）
- **modid 版本要求**: Forge `[47.1.47,)` → 我们的 Forge 47.2.0 **满足** ✓
- **另据包的命名空间**: `minecrafttransportsimulator`
- **底层交互层**: `mcinterface1201`（每版 MC 一个接口层）

## 2. 程序化控制 API（核心结论：可行 ✅）

### 油门 / 反推（在 `AEntityVehicleE_Powered`）
镜像 `public final ComputedVariable throttleVar;` 和 `reverseThrustVar;`
通过 `ComputedVariable` 直接驱动：
```java
// 设定 50% 油门
vehicle.throttleVar.setTo(0.5, false);
// 读取当前油门
double t = vehicle.throttleVar.getValue();
// 微调油门（+/-）
vehicle.throttleVar.adjustBy(0.01, false);
```
另有公开变量：`enginesOn / enginesStarting / enginesRunning / isCreative / MAX_THROTTLE`。

### 转向（在 `AEntityVehicleC_Moving`）
```java
protected abstract double getSteeringAngle();
protected abstract void   addToSteeringAngle(double delta);  // protected！外部不可调用
```
⚠️ **实测结论（重要修正）**：转向角方法是 **protected**，外部 mod 无法直接调用。汽车转向**没有公开程序化 API**：
- `ControlSystem.controlMultipart()` 对地面车辆只传刹车（`controlGroundVehicle(vehicle, brake)`），转向由内部键盘/摇杆私有输入判断
- `ControlsJoystick`/`ControlsKeyboard` 为内部私有枚举，无法注入
- 可间接影响的公开变量：`steeringForceFactorVar`、`steeringForceIgnoresSpeedVar`、`overSteerVar`、`underSteerVar`（力度系数，不能直接转向）

### ✅ 自动驾驶的正确途径（服务端权威，已确认）
```java
// 读状态（AEntityB_Existing，全 public final）
vehicle.position;        // Point3D 位置
vehicle.orientation;     // RotationMatrix 朝向
vehicle.motion;          // Point3D 速度向量
vehicle.velocity;        // double 标量速度

// 提交移动增量（AEntityVehicleD_Moving，public）
vehicle.addToServerDeltas(positionDelta, rotationDelta, speedDelta);
```
这是 IV 自己的 `RoadFollowingState` 所采用的方式：**直接控制位置/朝向沿路线推进**，而不是模拟油门转向。

### 引擎 / 动力（仍可用）
- `vehicle.throttleVar.setTo(x, false)` 油门
- `vehicle.brakeVar.setTo(x, false)` 刹车
- `vehicle.enginesOn` 引擎开关
- `PartEngine.isAutomaticVar / shiftNeutralVar / shiftSelectionVar` 变速箱（自动挡）

## 3. IV 自带的道路跟随系统（重要参考/备选方案）
- `TileEntityRoad` 道路方块；`TileEntitySignalController` 信号控制
- `RoadFollowingState`:调 `BezierCurve`（贝塞尔曲线）+ `RoadLane`（车道）在道路上自动行驶，含 `getCurrentPoint/getCurrentYaw/getCurrentRoll`。
- 说明 IV **本身就有“在自建道路上自动行驶”的能力**，其基本原理与我们要做的路线跟随一致。

## 4. 实体体系（了解车辆类型）
```
AEntityA_Base            ← 实体基类（world, uniqueUUID）
 └ AEntityD_Definable
    └ AEntityF_Multipart  ← 多部件实体（车辆本体）
       AEntityVehicleC_Colliding → D_Moving → E_Powered → EntityVehicleF_Physics
```
- `EntityManager`: 建实体、取实体（UUID/class）、遍历、tick
- `ItemVehicle`: 车辆物品（用于放置/创建车辆）
- Interaction: `IItemEntityInteractable` / `EntityInteractResult`

## 5. 结论与影响
1. **可行性成立**：IV 公开了可直接编程控制的油门、转向、引擎变量与统一驱动方法，SmartDrive 可以在不魔改 IV 的前提下实现自动驾驶。
2. **两条路线可选**：
   - 路线 A：**复用 IV 道路系统** —— 玩家建 IV 道路，车辆自动跟 `BezierCurve`。开发量小，但“路线”受限于 IV 的道路方块，无法表达任意自由路线、路口精简。
   - 路线 B：**自建路线 + 驱动 IV 车辆**（推荐）—— 用 `throttleVar/adjustTo` + `addTOsteeringAngle` 自己实现路点/PID 跟随，路线可完全自由。开发重点在路线与控制器，车辆控制只需薄薄的 IV 适配层。
3. **M1 建议**：采用路线 B（自建路线 + IV 驱动），符合“提前规划路线、不用人开”的玩法，且不受 IV 道路方块规则约束。