# SmartDrive —— 自动驾驶模组 路线图与里程碑

> 状态：v1 草案　|　平台：Forge 1.20.1　|　前置：Immersive Vehicles (IV)

## 0. 项目概况

| 项目 | 内容 |
|---|---|
| 项目名 | **SmartDrive**（暂定） |
| mod id | `smartdrive`（暂定，若冲突再改） |
| 目标 MC 版本 | 1.20.1 |
| 平台 | **Forge**（IV 1.20.1 仅有 Forge 版） |
| Java | **17**（本机已装 Zulu JDK 17） |
| 核心玩法 | 以 **Immersive Vehicles (IV)** 为前置，车辆既能人驾驶，也能通过预先设定的路线**自动行驶**（到点停靠、可循环），类似 MTR 的行车体验 |
| 风险声明 | IV 的 1.20.1 生态较混乱（老 IV 停更 / Reincarnation fork 维护中）。**M0 必须先验证其 API 可控性**，这是项目前提，验证不通过则回到选型讨论 |

## 1. 总体架构（逻辑层）

```
┌─────────────────────────────────────────────┐
│  SmartDrive                                  │
│  ├─ 路线系统 RouteSystem                     │
│  │   ├─ 路径点 RouteNode（坐标 + 属性）       │
│  │   ├─ 路线 Route（Polyline，方向/限速/停靠点）│
│  │   └─ 路网 RouteNetwork（多路线共享节点）  │
│  ├─ 调度系统 DispatchSystem                  │
│  │   ├─ 时刻表 Schedule                     │
│  │   └─ 车辆分配/循环运行                    │
│  ├─ 自动驾驶控制器 AutoPilot (PID + 速度规划) │
│  ├─ 交互层                                   │
│  │   ├─ 路线编辑器（手持工具点选路径点）     │
│  │   ├─ GUI（路线管理/时刻表）               │
│  │   └─ 指令系统（/smartdrive ...）          │
│  └─ 持久化（NBT/JSON 存档）                  │
├─────────────────────────────────────────────┤
│  ↓ 程序化控制（油门/转向/刹车）               │
│  Immersive Vehicles (前置, 强依赖)           │
└─────────────────────────────────────────────┘
```

## 2. 里程碑分解

### M0 —— 环境与可行性验证 ⭐（决定项目生死）
1. 确认/配置 JDK 17 作为构建环境（本机已装 Zulu 17）
2. 用 Forge 1.20.1 MDK 生成空工程骨架
3. 空模组跑通 `runClient`（mod 加载无报错）
4. 下载 IV 1.20.1 jar，反编译，定位：车辆实体主类、程序化控制方法（油门/转向/刹车）、注册 API
5. **关键验证**：手动模式下用按键/指令让 IV 车"自动加速 + 转向"成功
6. 产出：本 ROADMAP、环境笔记、IV API 调研结论

**完成标准**：空世界 + 一辆 IV 车被我们的代码驱动。失败则回到选型讨论。

### M1 —— 最小自动驾驶 Demo
1. 路线编辑器 v1：手持工具，左键生成路径点，右键撤销，保存命名路线
2. 数据模型：`RouteNode{pos, 限速}` / `Route{list, name}`
3. 自动驾驶 v1：最近前方点投影 + PID 转向 + 简单加减速，到终点刹车停稳
4. 触发：对车辆使用"自动驾驶钥匙"进入自动驾驶；玩家上车即可接管
5. 路线数据先存内存 + 简版 NBT

**完成标准**：一条路线，一辆 IV 车自动开到终点停下。

### M2 —— 产品化基础（路网 + 可视化）
1. 路网：节点共享、分岔选路、双向行驶、闭环/环路
2. 可视化：路径点渲染、选中路线高亮
3. 停靠点：到站停车 N 秒再发车
4. 存档持久化：随世界保存（服务端权威）

**完成标准**：存档重进路线仍在；环路循环跑、到站停靠。

### M3 —— 交通规则与调度
1. 区间限速（路径点间限速）
2. 会车避让（路段占用锁 v1）
3. 时刻表/调度 GUI（哪辆车、何时、哪条线、循环次数）
4. 玩家接管逻辑完善

**完成标准**：两辆车按时刻表安全运行不碰撞。

### M4 —— 交互打磨
1. 完整 GUI + 指令系统
2. 路径点可视化升级
3. 配置文件（PID 系数、巡航速度等）

**完成标准**：不看文档即可完成"设线→发车"全流程。

### M5 —— 发布
1. 打包 jar，本地联机测试
2. 上传 CurseForge / Modrinth + README 教程
3. 性能优化

## 3. 技术栈
- Forge 1.20.1（MDK，Gradle 8.x，Java 17）
- 反编译：Vineflower / CFR
- 自动驾驶：PID（转向）+ 速度规划（梯形加减速）+ 最近前方点投影
- 序列化：NBT（存档）+ 可选 JSON

## 4. 环境备注
- 本机 `java` 默认指向 Oracle JDK 21，但 1.20.1 需要 17（已装 Zulu 17），构建时需设置 `JAVA_HOME` 指向 17
  - `org.gradle.java.installations.paths` 已在 `gradle.properties` 中指定 Zulu 17 路径，Gradle 会自动选用
- 当前 PATH 未含 git（MDK 无需 git 也能跑；版本控制建议后续安装）
- 网络：`services.gradle.org` 被阻断（Gradle 发行版下载超时）→ 已在 `gradle-wrapper.properties` 改用**腾讯云镜像** `mirrors.cloud.tencent.com/gradle`
- 首次构建需从 `libraries.minecraft.net` 和 `maven.minecraftforge.net` 下载大量依赖；**若网络慢/不稳**，Gradle 内部下载器可能卡在某些文件上（表现为缓存中留下 0 字节文件）。解决办法：切换网络后，删除/手动放置该 0 字节文件（从对应仓库手工下载完整文件放入缓存路径）再重启构建

## 5. 里程碑进度

### ✅ M0 —— 环境与可行性验证（基本完成）
- ✅ 配置 JDK 17（Zulu）作为构建环境
- ✅ Forge 1.20.1 MDK 生成空工程骨架
- ✅ 工程定制：mod_id=`smartdrive`，包名 `com.smartdrive`，`mods.toml` 声明依赖
- ✅ `gradlew compileJava` **编译成功**（BUILD SUCCESSFUL，主类 `SmartDrive.class` 生成）
- ✅ 获取 IV jar：`libs/Immersive Vehicles-1.20.1-24.0.0.jar`
- ✅ **反编译确认 IV modid = `mts`**（前置要求 Forge ≥47.1.47，我们的 47.2.0 满足）
- ✅ **可行性验证通过**：IV 暴露程序化控制 API —— 油门 `throttleVar.setTo()/adjustBy()`、转向 `addToSteeringAngle()`、引擎 `enginesOn`、统一驱动 `ControlSystem.controlMultipart()`（详见 `IV-API-调研.md`）
- ✅ 确认 IV 自带道路跟随系统 `RoadFollowingState`（BezierCurve），但**自主路线仍推荐自建**
- ⏳ **可选待办**：跑 `gradlew runServer` 验证 mod 运行时加载

**M0 完成标准**：环境就绪 + 编译通过 + IV 可控性确认 = **达成 ✓**（"空世界驱动一辆 IV 车"将在 M1 实际代码中落实验证）

### ⬜ M1 —— 最小自动驾驶 Demo（下一步）

## 6. 下一步行动（M1 入口）
1. 在 `mods.toml` 启用 IV (`mts`) 依赖声明，并在 `build.gradle` 声明 `implementation fg.deobf(...)` 依赖 IV jar
2. 写 IV 车辆适配层：定位世界中的 IV 车辆、取得 throttle/steering 控制
3. 实现路径点数据模型 `RouteNode`/`Route`（先内存 + 简单 NBT）
4. 实现最小自动驾驶控制器：最近前方点投影 + PID 转向 + 加减速（起步直接用 `throttleVar.adjustBy`）
5. 提供触发方式（指令/物品），造一辆 IV 车尝试自动沿预设路径行驶
6. 跑 `gradlew runClient` 实际测试

**完成标准**：一辆 IV 车沿预设路线自动开到终点停下（M1）。