# 变更日志

本项目采用 [Keep a Changelog](https://keepachangelog.com/zh-CN/1.1.0/) 风格，版本号对应 `mod_version`。

## [v7] - 2026-11-22

### 修复

- **路口转弯生硬 / 冲出路口**：删除固定控制臂的三次 Bézier，改为按交叉口矩形构造二次 Bézier 圆角。入口点、出口点取车道中心线与路口边线的交点，控制点取两条车道中心线的角点并夹取到路口内。
- **反向路线逆行**：返程重新用 `directedPlace()` 翻转起终点后独立规划，不再把正向点列倒序。
- **大角度起步打转**：`Autopilot` 增加 `HOLD → REVERSE → FORWARD` 三阶段起点对齐，只在夹角 > 110° 且距起点 < 12 格时触发。
- **转向灯没有声音**：持续打灯时每 20 tick 补一次 GVP blinker 音效。

### 变更

- `plannerVersion` 6 → 7；`SmartDriveCommands` 拒绝版本低于 7 的「路网 …」路线并提示重新规划。
- 路口几何新增日志：`[SmartDrive-route] left/right/straight/uturn ... entry= exit= corner= box= samples=`。

### 验证

- 真实道路数据冒烟测试：正向 127 点 / 244.0 格，反向 141 点 / 247.1 格，转弯点全部位于交叉口矩形内，无回退。
- 构建产物 SHA256：`E470FD90578F77BCE1746B3590228F101ED3B52A2B3782CE9C58C13C5339C7A4`。

### 已知未验证

- 反向起步倒车调整的实际手感；
- 转向灯音效是否与 MTS 内置音效重复。

## [v6] - 2026-11

### 新增

- 双向路线：一次规划同时生成 A→B 与 B→A，并互相记录 `reverseRouteName`；
- 车道方向覆盖（`laneDirections`）与车道转向覆盖（`laneManeuvers`），写入 NBT；
- 仪表盘车辆符号：位置、朝向、状态颜色、短 ID、选中外圈；
- 「删点」按钮与 Shift + 右键删除地点；
- 网络协议 16，车辆位置随数据包广播。

### 修复

- 纵向道路 `laneOffset()` 选道方向错误；
- 路口连接使用错误边界导致先冲过路口再绕 270°（v6 缓解，v7 彻底重写几何）。

## [v5] 及更早

- 路网仪表盘：画路、道路属性编辑、道路选择与删除；
- 自动交叉口检测（矩形重叠 + T 字端点）；
- 车道生成与车道图模式；
- 路线记录仪、闭环、限速、到站等待；
- Autopilot 初版：路径点捕获、速度规划、卡死脱困、转向灯；
- 路线与路网 NBT 存档。

[v7]: https://github.com/WuyouSetlla/SmartDrive/releases/tag/v7
[v6]: https://github.com/WuyouSetlla/SmartDrive/commits/main
