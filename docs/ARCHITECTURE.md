# 架构说明

> 面向二次开发者的内部结构说明。用户文档见 [README](../README.md)。

## 1. 分层

```
┌──────────────────────────── 客户端 ────────────────────────────┐
│ RoadDashboardScreen   地图 / 道路 / 车道 / 地点 / 路线 / 车辆符号 │
│ VehicleManagerScreen  车辆列表与快捷操作                          │
│ RoadTerrainMap        地形与道路底图                              │
│ VehicleAnimationSync  灯光、音效、轮子动画（读服务端状态）          │
└───────────────────────────────┬────────────────────────────────┘
                                │ RoadDashboardActionPacket / DataPacket
┌───────────────────────────────┴────────────────────────────────┐
│ RoadDashboardService   服务端唯一入口：校验、修改、规划、回包       │
│ RoadNetworkEngine      交叉口检测 + 车道生成                       │
│ RoadRoutePlanner       A* / Dijkstra 搜索 + 路口几何 + 路线点      │
│ SmartDriveCommands     命令、绑定、运行时状态                      │
│ Autopilot              控制循环（20 tick/s）                      │
│ IVVehicleControl       油门 / 刹车 / 转向 / 档位                   │
└─────────────────────────────────────────────────────────────────┘
```

客户端不直接改路网：所有编辑都以 action 包发给服务端，服务端校验后修改 `SavedData`，再把完整快照（`RoadDashboardDataPacket`）回传。这样多人游戏下不会出现客户端各自为政的存档。

## 2. 数据模型

### RoadSegment

| 字段 | 含义 |
| --- | --- |
| `id` | UUID，路线与地点都引用它 |
| `min` / `max` | 轴对齐包围盒（xz），`y` 单独存 |
| `name` / `color` | 展示 |
| `oneWay` | 单向道路只生成一个方向的车道 |
| `laneWidth` | 车道宽度，决定车道数与中心线偏移 |
| `median` | 隔离带宽度 |
| `laneDirections` | `side:laneIndex -> ±1` 的玩家覆盖 |
| `laneManeuvers` | `direction:laneIndex -> 位掩码` 的转向覆盖 |

### RoadPlace

地点记录 `x, z, roadId, direction, laneIndex, side`。放置时在 24 格内找最近车道中心线，写入该车道的方向与序号。**地点一旦吸附，就代表一条具体的导向车道**，规划器不会为了走近路而换到对向车道。

### Route / RouteNode

`Route` 保存名称、路径点、闭环、限速、到站等待、`reverseRouteName`、`plannerVersion`；`RouteNode` 是带 `roadId` 与 `direction` 的路径点。路线点不是简单的折线：路口段会插入密集采样点。

## 3. 服务端流程

### 编辑路网

1. `RoadDashboardActionPacket` 到达 `RoadDashboardService.handle`；
2. 校验权限与参数（长度、重叠、车道宽范围）；
3. 修改 `RoadNetworkSavedData`，调用 `RoadNetworkEngine.intersections()` 重算交叉口；
4. `setDirty()` 并回发快照。

### 规划路线

1. 取起点/终点地点的车道；
2. `RoadRoutePlanner.plan(roads, start, end, maxPlans)`；
3. 每条 `Plan` 生成正反向两条 `Route`（反向用 `directedPlace()` 翻转地点后重新规划）；
4. 写入 `RouteSavedData`，名字形如 `路网 A→B #1`；
5. 两条路线互相记录 `reverseRouteName`。

## 4. 自动驾驶循环

每 tick：

1. 读取 `VehicleRouteState` 的当前节点与段进度；
2. 取前瞻点（4.2 格起，随转角增大）；
3. 计算目标速度：基础巡航、前方转角、终点距离、到站等待；
4. 输出油门/刹车/转向给 `IVVehicleControl`；
5. 更新转向灯状态并同步到客户端；
6. 捕获路径点（普通 4 格、停靠点 2.5 格），推进进度；
7. 卡死检测：50 tick 无位移进入倒车脱困。

起点对齐是独立状态机，只在「从当前位置切入路线」且夹角 > 110° 时接管，处理完立即回到正常跟线。

## 5. 网络协议

`Networking.PROTOCOL_VERSION = "16"`。协议号参与 `SimpleChannel` 的版本协商：客户端与服务端不一致时直接断开并提示，避免旧客户端解析错位。

| 包 | 方向 | 内容 |
| --- | --- | --- |
| `RoadDashboardActionPacket` | C→S | 创建/编辑/删除道路、地点、规划、绑定、启动等 |
| `RoadDashboardDataPacket` | S→C | 道路、车道、地点、路线、车辆位置与状态快照 |
| `VehicleManagerDataPacket` | S→C | 车辆管理器列表 |

车辆状态（位置、朝向、转向灯、引擎）每 2 tick 广播一次；仪表盘打开时每 20 tick 刷新车辆符号。

## 6. 存档

| 存档 | 键 | 说明 |
| --- | --- | --- |
| `RoadNetworkSavedData` | `smartdrive_roads` | 所有道路与交叉口缓存 |
| `RouteSavedData` | `smartdrive_routes` | 所有路线 |
| `VehicleRouteState` | 运行时 + NBT | 车辆绑定的路线、方向、节点、段进度 |

三者都通过 `level.getDataStorage().computeIfAbsent(...)` 按维度保存。备份世界时一并备份 `data/` 目录。

## 7. 扩展点

- **新增转向类型**：`RoadLanePreview.Maneuver` 位掩码 + `RoadRoutePlanner` 的合法性检查 + 仪表盘按钮；
- **新增车辆平台**：实现 `IVVehicleControl` 的接口适配，`Autopilot` 不直接依赖 IV 类；
- **新增规划策略**：`RoadRoutePlanner.plan` 返回 `List<Plan>`，可在服务端按代价/长度/转弯数重新排序。
