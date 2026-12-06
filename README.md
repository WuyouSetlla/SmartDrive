# SmartDrive

Minecraft 1.20.1 Forge 自动驾驶模组，基于 [Immersive Vehicles (MTS)](https://www.curseforge.com/minecraft/mc-mods/immersive-vehicles) 的车辆物理，提供「路网仪表盘 + 路线规划 + 自动驾驶」。

> 状态：**已归档，不再维护**。最后一个可运行版本为 v7（2026-11），见 `dist/smartdrive-0.1.0.jar`。

## 功能

- **路网仪表盘**：框选画路、编辑道路名称/颜色/单双向/车道宽/隔离带，自动检测交叉口，生成车道预览。
- **导向车道**：每条车道有 `roadId + direction + laneIndex + side + maneuvers`（直行/左转/右转/掉头），支持玩家覆盖并持久化到 NBT。
- **双向路线规划**：A→B 与 B→A 分别按真实对向车道规划，不把正向路线点倒序；强制遵守车道方向，不逆行。
- **路口曲线（v7）**：入口/出口取两条矩形道路相交区域的边线，左/右转用「入口→角点→出口」的圆角曲线，掉头用路口内半圆，曲线严格限制在交叉口矩形内。
- **自动驾驶**：油门/刹车/转向闭环，路径点捕获，停靠等待，卡死倒车脱困，转向灯与车辆包音效。
- **起点大角度调整**：跑完正向、要沿对向车道返程时，按「停稳 → 倒车调整 → 前进对准 → 正常跟线」执行。
- **地图车辆符号**：仪表盘显示所有车辆的位置与朝向，可选中、可删除地点。

## 环境

- Minecraft 1.20.1
- Forge 47.x（开发时使用 47.4.26）
- JDK 17
- 依赖：MTS 24.0.0、GVP 2.6.1（放入 `libs/`，见 [libs/README.md](libs/README.md)）

## 构建

```bat
set JAVA_HOME=C:\Program Files\Java\zulu17.68.17-ca-jdk17.0.20-win_x64
set PATH=%JAVA_HOME%\bin;%PATH%
gradlew.bat build --offline --console=plain
```

产物：`build/libs/smartdrive-0.1.0.jar`。

首次构建需要联网让 ForgeGradle 下载并反编译 Minecraft；依赖缓存就绪后 `--offline` 可用。

## 安装

把 `build/libs/smartdrive-0.1.0.jar`（或 `dist/smartdrive-0.1.0.jar`）放进：

```
.minecraft/versions/1.20.1-Forge_47.4.26/mods/
```

## 路线规划版本

- `plannerVersion = 7`：当前版本，路口圆角曲线。
- 旧版（<7）的「路网 …」路线会被 `beginVehicle()` 拒绝，需要在仪表盘删除后重新规划。

## 已知问题

- 反向起步的倒车调整、转向灯音效尚未在游戏内做最终回归验证。
- 车道方向被翻转后，旧地点仍保留原车道坐标；重新放置地点可消除起点横向切入。
- 仅支持同一 Y 层的轴对齐矩形道路。

## 目录

```
src/main/java/com/smartdrive/
  autopilot/   Autopilot 控制器（速度、转向、起点调整、脱困）
  client/      仪表盘 GUI、地图绘制
  iv/          Immersive Vehicles 适配与客户端状态同步
  net/         网络包
  road/        道路/车道/交叉口/路线规划
  route/       路线与车辆状态存档
dist/          已构建的 v7 jar
libs/          第三方依赖（不随仓库分发）
```

## 许可

All Rights Reserved，见 [LICENSE.txt](LICENSE.txt)。仓库不包含 MTS / GVP 的 jar，请自行获取并遵守其许可。
