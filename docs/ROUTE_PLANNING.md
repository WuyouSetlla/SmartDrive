# 路线规划算法

> 对应代码：`src/main/java/com/smartdrive/road/RoadRoutePlanner.java`
> 示意图：[route-geometry.svg](images/route-geometry.svg)

## 1. 输入与硬约束

输入是道路集合、起点 `RoadPlace`、终点 `RoadPlace`。地点不是任意坐标，而是**吸附在某条导向车道上的点**，带有 `roadId / direction / laneIndex / side`。

由此得到四条硬约束：

1. 车辆必须沿起点车道的 `direction` 出发，不能反向起步；
2. 车辆必须从终点车道的 `direction` 到达，不能从对向车道倒着进；
3. 中间每条道路只能走存在对应方向车道的方向；
4. 每次转向必须被当前车道的 `maneuvers` 位掩码允许。

违反任意一条的候选路线直接丢弃，而不是「尽量避开」。

## 2. 状态图与代价

搜索状态：

```
record RoadState(UUID roadId, int direction) {}   // direction ∈ {+1, -1}
```

状态之间只有在**同一个交叉口**内才可能转移。代价：

| 项 | 值 |
| --- | --- |
| 道路长度 | `length(road)` |
| 换轴转向（直行以外的左/右转） | +8 |
| 掉头 | +30 |
| 掉头但不在交叉口内 | 禁止 |

用优先队列按累计代价出队（Dijkstra），对每个起点方向各跑一次，得到多条候选路径；按代价排序后逐条尝试生成几何，最多返回 `maxPlans` 条。

> 注意：这里没有用直线距离启发式。道路数量是几十到几百量级，Dijkstra 足够快，而且能稳定得到「代价最小」而不是「看起来最近」的路径。

## 3. 车道选择

对每条道路，`RoadNetworkEngine.lanes()` 会根据 `laneWidth`、`median`、`oneWay` 和玩家的 `laneDirections` 覆盖生成车道中心线。规划器按以下顺序选道：

1. **起点/终点**：直接使用地点记录的 `laneIndex` 与 `side`，并校验该车道方向与地点方向一致；
2. **中间道路**：根据「进入这条路之后要执行的转向」选择允许该转向的车道，左右转优先内侧/外侧；
3. **二次校验**：如果选中的车道不允许该转向，整条候选路线作废（不会退化成「先直行再强行转」）。

## 4. 路口几何（v7 核心）

### 4.1 入口点与出口点

- 入口点：当前车道中心线与**交叉口入口边线**的交点；
- 出口点：目标车道中心线与**交叉口出口边线**的交点。

边线来自 `RoadIntersection` 的 `minX/maxX/minZ/maxZ`，即两条矩形道路的交集。

### 4.2 左转 / 右转：二次 Bézier

设入口 `P0`、出口 `P2`、两条车道中心线的交点为角点 `P1`（并夹取到交叉口矩形内）：

```
B(t) = (1-t)²·P0 + 2(1-t)t·P1 + t²·P2,   t ∈ (0, 1]
```

二次 Bézier 的凸包性质保证曲线完全落在三角形 `P0-P1-P2` 内，而该三角形又在交叉口矩形内，所以**曲线不可能冲出路口**。

采样数按弦长自适应：

```
int samples = Math.max(6, Math.min(28, (int) Math.round(chord / 0.5)));
```

弦长 3.7 格时约 7 个点，与日志中的 `samples=7` 一致。

### 4.3 直行

入口到出口直接连线，采样：

```
int samples = Math.max(1, Math.min(16, (int) Math.round(length / 2.0)));
```

### 4.4 掉头

在交叉口内画半圆：

- 半径 `R = |P2 - P0| / 2`（两条对向车道中心线距离的一半）；
- 竖直道路按方向从 0° 或 180° 起扫 `±π`；
- 水平道路反之，保证半圆凸向路口内部；
- 固定 24 个采样点。

### 4.5 旧版为什么不行

旧实现的控制臂是 `max(8, min(24, chord * 1.2))`。当入口到出口只有 3.7 格时，控制臂仍有 8 格，三次 Bézier 会把曲线拉出路口 4 格以上，再折回来，表现为车辆「先冲过路口、再绕 270°」。v7 的控制点被限制在两条车道中心线的交点，几何上不可能再出现这种回旋。

## 5. 路线点生成

一条 `Plan` 的生成顺序：

1. 起点车道上的投影点；
2. 沿当前道路行驶到交叉口入口（直线段，按 2 格采样）；
3. 路口几何（直行 / 圆角 / 掉头）；
4. 沿目标道路行驶到下一个路口（直线段）；
5. 重复 2–4，直到终点道路；
6. 终点车道上的投影点与停车点。

所有点带 `y = road.y() + 1`，并做去重（距离小于 0.05 的点丢弃），避免自动驾驶在密集点上来回抖动。

## 6. 双向路线

`RoadDashboardService` 在规划 A→B 后：

```
RoadPlace reversedStart = directedPlace(end, -end.direction());
RoadPlace reversedEnd   = directedPlace(start, -start.direction());
List<Plan> back = RoadRoutePlanner.plan(roads, reversedStart, reversedEnd, 3);
```

即把终点翻到对向车道作为返程起点，重新跑一次完整搜索，**不是**把正向点列表倒序。两条路线按编号配对写入 `Route.reverseRouteName`。

## 7. 版本与兼容

| 版本 | 变化 |
| --- | --- |
| 6 | 双向路线、车道方向覆盖、协议 16 |
| 7 | 交叉口圆角几何、起点三阶段对齐、转向灯补音效 |

`plannerVersion = 7` 写入每条路线。`SmartDriveCommands.beginVehicle()` 会拒绝小于 7 的「路网 …」路线，并提示重新规划，避免玩家用旧几何跑出新问题。

## 8. 调试

每次路口连接都会打印：

```
[SmartDrive-route] left road6(+1)->road5(-1) entry=(-485.25,-226.00) exit=(-488.00,-223.50)
  corner=(-485.25,-223.50) box=[-488.0,-477.0]x[-226.0,-216.0] samples=7
```

检查三件事：

1. `entry` 与 `exit` 是否落在对应道路的车道中心线上；
2. `corner` 是否在 `box` 内；
3. `samples` 是否与弦长匹配（约每 0.5 格一个点）。

不启动游戏也能跑几何冒烟测试，见 [DEVELOPMENT.md](DEVELOPMENT.md)。
