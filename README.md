# SmartDrive

<p>
  <img alt="Minecraft" src="https://img.shields.io/badge/Minecraft-1.20.1-62B47A?logo=minecraft&logoColor=white">
  <img alt="Forge" src="https://img.shields.io/badge/Forge-47.x-FF6F00">
  <img alt="Java" src="https://img.shields.io/badge/Java-17-ED8B00?logo=openjdk&logoColor=white">
  <img alt="Version" src="https://img.shields.io/badge/version-v7-2563EB">
  <img alt="Status" src="https://img.shields.io/badge/status-archived-lightgrey">
  <img alt="License" src="https://img.shields.io/badge/license-All%20Rights%20Reserved-red">
</p>

> Minecraft 1.20.1 Forge 的**路网仪表盘 + 自动驾驶**模组，车辆物理由 [Immersive Vehicles (MTS)](https://www.curseforge.com/minecraft/mc-mods/immersive-vehicles) 提供。
>
> **项目状态：已归档。** 最后一个可运行版本为 v7（2026-11），源码、文档与构建产物完整保留，供参考和二次开发。

SmartDrive 把道路抽象成可编辑的矩形路段、**导向车道**和**地点**，在服务端规划路线，再由 `Autopilot` 通过 IV 的油门、刹车和转向接口驾驶车辆。设计目标只有一句话：

> **不逆行、不在路口反向转弯、不原地绕圈，严格沿着导向车道走。**

---

## 目录

- [功能特性](#功能特性)
- [系统架构](#系统架构)
- [路线规划原理](#路线规划原理)
- [快速开始](#快速开始)
- [使用流程](#使用流程)
- [命令](#命令)
- [数据与兼容性](#数据与兼容性)
- [已知问题](#已知问题)
- [开发与调试](#开发与调试)
- [项目结构](#项目结构)
- [变更日志](#变更日志)
- [贡献](#贡献)
- [许可](#许可)

---

## 功能特性

| 模块 | 能力 |
| --- | --- |
| **路网编辑** | 框选创建道路，编辑名称、颜色、单/双向、车道宽、隔离带；自动检测矩形交叉口与 T 字路口 |
| **导向车道** | 每条车道包含 `roadId / direction / laneIndex / side / maneuvers`（直行、左转、右转、掉头）；支持玩家覆盖并写入 NBT |
| **地点** | 地点自动吸附到 24 格内最近的车道中心线，记录所在车道方向与序号 |
| **路线规划** | A→B 与 B→A 分别规划，强制使用对向车道；多候选、按代价排序；拒绝逆行与非法转向 |
| **路口几何** | v7 起按两条矩形道路的**相交区域**生成圆角曲线，曲线严格位于交叉口矩形内 |
| **自动驾驶** | 梯形速度规划、前瞻点跟踪、停靠等待、卡死检测与倒车脱困、终点精准停车 |
| **起点调整** | 车头与路线第一段夹角过大时执行「停稳 → 倒车调整 → 前进对准 → 跟线」 |
| **转向灯** | 提前识别前方转弯并保持转向灯，配合 GVP 车辆包的 blinker 音效 |
| **仪表盘** | 画路、选路、规划、绑定/启动/停止/继续、删除道路与地点、显示所有车辆符号与朝向 |
| **存档** | 路网、路线、车辆绑定与进度全部 NBT 持久化，按维度隔离 |

---

## 系统架构

```
flowchart LR
    subgraph Client[客户端]
        Screen[RoadDashboardScreen<br/>地图 / 编辑 / 车辆符号]
        VM[VehicleManagerScreen]
        Sync[VehicleAnimationSync<br/>灯光 / 音效 / 轮子]
    end

    subgraph Network[网络层]
        Action[RoadDashboardActionPacket]
        Data[RoadDashboardDataPacket]
    end

    subgraph Server[服务端]
        Service[RoadDashboardService]
        Planner[RoadRoutePlanner]
        Engine[RoadNetworkEngine]
        Commands[SmartDriveCommands]
        Auto[Autopilot]
        IV[IVVehicleControl]
    end

    subgraph Storage[存档]
        RoadData[(RoadNetworkSavedData)]
        RouteData[(RouteSavedData)]
        VehicleData[(VehicleRouteState)]
    end

    Screen -->|操作| Action --> Service
    Service --> Planner
    Planner --> Engine
    Service --> RoadData
    Service --> RouteData
    Service -->|数据| Data --> Screen
    VM --> Action
    Data --> VM
    Commands --> Auto
    Auto --> IV
    IV --> Sync
    Commands --> VehicleData
```

### 核心类

| 类 | 职责 |
| --- | --- |
| `RoadDashboardScreen` | 仪表盘 GUI：地图绘制、道路/车道/地点编辑、车辆符号、路线预览 |
| `RoadDashboardService` | 服务端路网操作入口：创建/修改/删除、地点吸附、双向路线规划与保存 |
| `RoadRoutePlanner` | A* 路径搜索（状态 = 道路 + 方向）、车道选择、路口几何、路线点生成 |
| `RoadNetworkEngine` | 交叉口检测（矩形重叠 / T 字端点）、按道路宽度生成车道中心线 |
| `RoadSegment` / `RoadPlace` | 道路与地点模型；车道方向、转向覆盖的 NBT 持久化 |
| `SmartDriveCommands` | 命令注册、车辆绑定、启动/停止/继续、路线状态与反向切换 |
| `Autopilot` | 速度规划、转向、路径点捕获、转向灯、脱困、起点对齐 |
| `VehicleAnimationSync` | 客户端车辆状态同步、转向灯音效、轮子动画 |
| `Networking` | 协议注册与车辆状态广播（`PROTOCOL_VERSION = "16"`） |

---

## 路线规划原理

### 1. 有向状态图

搜索状态不是「道路」，而是 **`(roadId, direction)`**：

- 只有存在对应方向车道的道路才能进入；
- 代价 = 道路长度 + 转向惩罚（换轴 +8），掉头 +30；
- 掉头只能在交叉口内完成，孤立道路不允许凭空掉头；
- 起点地点已吸附到具体车道，**必须沿该车道方向出发**；终点同理，不能从反向车道「倒着」到达。

### 2. 车道选择

起点/终点优先使用地点记录的方向与 `laneIndex`；中间道路根据「将要执行的转向」选择允许该转向的车道（左转优先内侧、右转优先外侧），并再次校验该车道确实允许此转向，否则整条候选路线作废。

### 3. 路口几何（v7）

旧版用固定控制臂的三次 Bézier：入口到出口只有 3.7 格时控制臂却至少 8 格，曲线会先冲出路口再折回，形成 270° 回旋。v7 改为**按交叉口矩形构造圆角**：

![路口圆角几何](docs/images/route-geometry.svg)

- **入口点**：当前车道中心线与交叉口入口边线的交点；
- **出口点**：目标车道中心线与交叉口出口边线的交点；
- **角点**：两条车道中心线的交点，并夹取到交叉口矩形内；
- **左/右转**：以「入口 → 角点 → 出口」为控制多边形的二次 Bézier。曲线完全落在该三角形内，因此不可能超出交叉口；
- **直行**：入口到出口直接连线；
- **掉头**：在路口内画半圆，半径 = 对向车道间距的一半。

所有连接点都会打印一行几何日志，便于现场核对：

```
[SmartDrive-route] left road6(+1)->road5(-1) entry=(-485.25,-226.00)
  exit=(-488.00,-223.50) corner=(-485.25,-223.50)
  box=[-488.0,-477.0]x[-226.0,-216.0] samples=7
```

### 4. 双向路线

规划 A→B 后，用 `directedPlace()` 把 B、A 分别翻到对向车道，再独立规划 B→A。两条路线按编号配对写入 `Route.reverseRouteName`，**绝不把正向点列表倒序**。

### 5. 起点大角度对齐

跑完正向停在终点车道后，返程路线从对向车道出发，车头与路线第一段可能相差约 180°。v7 用状态机处理：

```
HOLD (踩刹车停稳)
  → REVERSE (倒挡，边倒边把车头转向路线方向)
  → FORWARD (前进档，角度大时原地缓转，角度小后给油)
  → ROUTE_FOLLOW (重新切入最近路线点，正常跟线)
```

仅在「从当前位置切入路线」启动、夹角 > 110°、距起点 < 12 格时触发，不影响正常行驶与精确继续。

## 快速开始

### 环境

| 依赖 | 版本 |
| --- | --- |
| Minecraft | 1.20.1 |
| Forge | 47.x（开发时 47.4.26） |
| JDK | 17 |
| Immersive Vehicles (MTS) | 24.0.0 |
| GVP 车辆包 | 2.6.1 |

### 获取第三方 jar

仓库**不包含**第三方模组（GVP 约 178 MB，超过 GitHub 单文件限制）。构建前把以下文件放入 `libs/`：

```
libs/mts-24.0.0.jar
libs/gvp-2.6.1.jar
```

详见 [libs/README.md](libs/README.md)。

### 构建

```
set JAVA_HOME=C:\Program Files\Java\zulu17.68.17-ca-jdk17.0.20-win_x64
set PATH=%JAVA_HOME%\bin;%PATH%
gradlew.bat build --offline --console=plain
```

首次构建需要联网让 ForgeGradle 下载并反编译 Minecraft；依赖缓存就绪后 `--offline` 可用。

产物：`build/libs/smartdrive-0.1.0.jar`（仓库内已附带 `dist/smartdrive-0.1.0.jar`）。

### 安装

把 jar 放进对应版本的 `mods/` 目录：

```
.minecraft/versions/1.20.1-Forge_47.4.26/mods/smartdrive-0.1.0.jar
```

同时确保 MTS 与 GVP 车辆包已安装。

---

## 使用流程

1. **打开仪表盘**：手持「路线仪表盘」物品右键（潜行 + 右键 = 停止最近车辆）。
2. **画路**：在地图上框选两个角点创建道路，编辑名称/颜色/单双向/车道宽/隔离带。
3. **检查交叉口**：道路重叠或端点相接会自动生成交叉口，可在地图与车道图模式查看。
4. **放地点**：点击地图放置起点/终点，地点会自动吸附到最近车道；用「删点」按钮删除。
5. **规划路线**：选择起点与终点，点击规划；系统会同时生成正向与反向路线。
6. **绑定车辆**：在仪表盘选择车辆绑定路线，或使用 `/smartdrive vehicle bind <路线>`。
7. **启动**：点击「启动」或执行 `/smartdrive vehicle start <路线>`；到达终点后点「继续」会自动切换到配对的反向路线。

> ⚠️ v7 的路线带 `plannerVersion = 7` 标记。旧版（<7）的「路网 …」路线会被拒绝，需要在仪表盘**删除后重新规划**。

---

## 命令

所有命令以 `/smartdrive` 开头（需要 OP / 作弊权限）。

| 命令 | 说明 |
| --- | --- |
| `/smartdrive route create <名字>` | 新建空路线 |
| `/smartdrive route delete <名字>` | 删除路线（使用中会拒绝） |
| `/smartdrive route list` | 列出路线 |
| `/smartdrive route select <名字>` | 选择当前路线（记录仪使用） |
| `/smartdrive route info <名字>` | 路线详情 |
| `/smartdrive route show <名字>` | 在游戏中显示路线粒子 |
| `/smartdrive route loop <true\|false>` | 设置闭环 |
| `/smartdrive route speed <kmh>` | 设置路线限速 |
| `/smartdrive route stop <秒>` | 设置到站等待 |
| `/smartdrive route add / remove / clear` | 编辑路径点 |
| `/smartdrive route addroute / removeroute / clearroute` | 编辑多路线变体 |
| `/smartdrive start <名字>` | 启动最近的空闲车辆 |
| `/smartdrive stop` | 停止所有自动驾驶车辆（保留进度） |
| `/smartdrive vehicle list` | 列出附近车辆 |
| `/smartdrive vehicle bind <路线>` | 绑定最近车辆 |
| `/smartdrive vehicle start <路线>` | 启动/继续 |
| `/smartdrive vehicle continue <路线>` | 按精确进度继续 |
| `/smartdrive vehicle startall` | 一键启动所有已绑定车辆 |
| `/smartdrive vehicle unbind` | 解绑 |
| `/smartdrive vehicle stop` | 停止最近车辆 |

---

## 数据与兼容性

| 项目 | 值 |
| --- | --- |
| mod id | `smartdrive` |
| 网络协议 | `16` |
| 路线规划器版本 | `7` |
| 路网存档 | `RoadNetworkSavedData` |
| 路线存档 | `RouteSavedData` |
| 车辆状态 | `VehicleRouteState`（路线名、方向、当前节点、段进度、状态） |

世界隔离：路网、路线和车辆状态都按 Minecraft 维度（`ServerLevel`）分别保存，主世界 / 下界 / 末地互不影响。

---

## 已知问题

- 反向起步的倒车调整与转向灯音效**尚未在游戏内做最终回归验证**；
- 车道方向被翻转后，旧地点仍保留原车道坐标，路线起点会出现一次横向切入，重新放置地点即可消除；
- 仅支持**同一 Y 层**的轴对齐矩形道路，不支持斜路、曲线道路、多层立交；
- 密曲线点使用较小的捕获距离，极高速下仍可能轻微切弯；
- 仪表盘路线预览最多绘制 512 个点，超长路线的预览会被截断（实际路线不受影响）。

---

## 开发与调试

### 日志标记

| 标记 | 含义 |
| --- | --- |
| `[SmartDrive-route]` | 路线规划：道路、方向、入口/出口/角点、采样数 |
| `[SmartDrive]` | Autopilot：`route= target= dist= speed= actual= signals=` |
| `[SmartDrive] start align` | 起点对齐状态机的阶段切换 |
| `[SmartDrive-client]` | 客户端引擎/转向灯/音效同步 |

排查路线问题时，提供这一行即可定位：

```
route=路网 A→B #1 tick=240 pos=(x,y,z) target=29 dist=1.7 speed=0.90 actual=0.93 signals=L
```

### 几何冒烟测试

不启动游戏也能验证规划器：用编译产物 + 真实道路数据构造两个 `RoadSegment` 和两个 `RoadPlace`，调用 `RoadRoutePlanner.plan()`，检查转弯采样点是否都在交叉口矩形内、是否沿行驶方向单调前进。详见 [docs/DEVELOPMENT.md](docs/DEVELOPMENT.md)。

### 改动原则

1. **路线几何问题只改 `RoadRoutePlanner`**，不要为了修路线去全局修改 `Autopilot` 的巡航速度或普通转向；
2. 车道方向/转向覆盖属于存档数据，改动需要兼容旧 NBT；
3. 每次改规划算法都要递增 `plannerVersion`，否则玩家会继续使用旧路线。

---

## 项目结构

```
SmartDrive/
├── src/main/java/com/smartdrive/
│   ├── SmartDrive.java              # 模组入口、事件注册
│   ├── SmartDriveCommands.java      # 命令、车辆绑定与运行时状态
│   ├── autopilot/Autopilot.java     # 自动驾驶控制器
│   ├── client/                      # 仪表盘、车辆管理器、地形图
│   ├── item/                        # 路线记录仪、路线仪表盘物品
│   ├── iv/                          # IV 适配、客户端动画与音效同步
│   ├── net/                         # 网络包与协议
│   ├── road/                        # 道路、车道、交叉口、路线规划
│   └── route/                       # 路线、路径点、存档
├── src/main/resources/              # mods.toml、语言、模型
├── docs/                            # 架构、路线算法、开发说明
├── dist/                            # 已构建的 v7 jar
├── libs/                            # 第三方依赖（不入库）
└── gradle/                          # Gradle wrapper
```

---

## 变更日志

见 [CHANGELOG.md](CHANGELOG.md)。最重要的两个版本：

- **v7**：路口几何改为交叉口矩形内的圆角曲线；起点大角度三阶段对齐；转向灯补音效。
- **v6**：双向路线独立规划、车道方向覆盖、车辆符号、删除地点、协议 16。

---

## 贡献

项目已归档，不再接受常规功能迭代。仍欢迎：

- 通过 Issue 报告可复现的问题（请附日志中的 `route= target= signals= pos=`）；
- Fork 后自行维护，保留 `plannerVersion` 兼容策略；
- 提交文档修正或构建脚本改进。

详见 [CONTRIBUTING.md](CONTRIBUTING.md)。

---

## 许可

**All Rights Reserved**，详见 [LICENSE.txt](LICENSE.txt)。

仓库不包含 MTS / GVP 的 jar，请自行获取并遵守其各自许可。Minecraft、Forge、Immersive Vehicles、GVP 的版权归各自作者所有。
