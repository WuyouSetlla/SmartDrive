# 开发与调试

## 1. 构建环境

| 工具 | 版本 |
| --- | --- |
| JDK | 17（必须，class major 61） |
| Gradle | 8.x（wrapper 自带） |
| ForgeGradle | 6.x |
| Minecraft | 1.20.1 / Forge 47.4.26 |

Windows 下不要依赖系统默认 Java：如果 `java -version` 是 21+，ForgeGradle 会因 class major 65 报错。

```
set JAVA_HOME=C:\Program Files\Java\zulu17.68.17-ca-jdk17.0.20-win_x64
set PATH=%JAVA_HOME%\bin;%PATH%
gradlew.bat build --offline --console=plain
```

首次构建必须联网（ForgeGradle 要下载并反编译 Minecraft）；缓存就绪后 `--offline` 可用。

## 2. 常见构建错误

| 现象 | 原因 | 处理 |
| --- | --- | --- |
| `Unsupported class file major version 65` | 用了 Java 21 编译 | 切回 JDK 17 |
| `Could not find smartdrive:mts:24.0.0` | `libs/` 缺 jar | 放入 mts / gvp 的 jar |
| 构建成功但行为没变 | `.class` 比 `.java` 旧 | 比对时间戳，执行 `clean build` |
| 下载 Forge 超时 | 网络 | 配代理或使用已有缓存 |

判断是否真的重新编译：

```
(Get-Item src\main\java\...\X.java).LastWriteTime
(Get-Item build\classes\java\main\...\X.class).LastWriteTime
```

`.class` 早于 `.java` 说明没有真正编译。

## 3. IDE

- IntelliJ IDEA：导入 `build.gradle`，Gradle JVM 选 JDK 17；
- 运行配置使用 ForgeGradle 的 `runClient` / `runServer`；
- 中文源码为 UTF-8，IDE 文件编码统一设为 UTF-8。

## 4. 日志

| 标记 | 位置 | 用途 |
| --- | --- | --- |
| `[SmartDrive-route]` | RoadRoutePlanner | 路口几何参数 |
| `[SmartDrive]` | Autopilot | `route= target= dist= speed= actual= signals=` |
| `[SmartDrive] start align` | Autopilot | 起点对齐阶段 |
| `[SmartDrive-client]` | VehicleAnimationSync | 音效与灯光同步 |

日志在 `logs/latest.log`。排查路线问题时，至少提供：

```
route=<路线名> tick=<n> pos=<x,y,z> target=<索引>/<总数> dist=<格> speed=<m/t> actual=<m/t> signals=<L/R/->
```

## 5. 几何冒烟测试

不用启动游戏，直接调用规划器验证几何：

1. 构建出 `build/classes/java/main`；
2. 写一个临时 `main`，构造两条相交的 `RoadSegment` 和两个 `RoadPlace`；
3. 调 `RoadRoutePlanner.plan(List.of(a, b), start, end, 3)`；
4. 断言：
   - 所有路口采样点都在 `RoadIntersection` 的包围盒内；
   - 路线沿行驶方向单调前进（相邻点投影递增）；
   - 正向与反向路线长度接近但点序不同。

这套测试在 v7 上跑出的结果是：正向 127 点 / 244.0 格，反向 141 点 / 247.1 格，转弯点全部在交叉口内且无回退。

## 6. 改动规范

1. **只改真正的问题**：路线几何问题改 `RoadRoutePlanner`，不要全局改 `Autopilot` 的巡航速度或普通转向；
2. 改规划算法必须递增 `plannerVersion`，并在 `SmartDriveCommands` 的版本检查里同步；
3. 改网络包结构必须递增 `Networking.PROTOCOL_VERSION`；
4. 存档字段只增不删，旧 NBT 要能读；
5. 中文注释保留，日志用英文键值对便于 grep。

## 7. 发布

```
gradlew.bat clean build --offline --console=plain
copy build\libs\smartdrive-0.1.0.jar dist\smartdrive-0.1.0.jar
```

1. 更新 `CHANGELOG.md`；
2. 递增 `mod_version`（`gradle.properties`）；
3. 打 tag `vX`，在 GitHub Release 附上 jar；
4. 记录 SHA256，方便玩家校验。
