# 贡献指南

> **项目已归档**，不再进行常规功能迭代。本指南适用于 fork 后自行维护，或提交文档/构建修正。

## 报告问题

先确认：

1. 使用的是 v7（`plannerVersion = 7`）；
2. 路线是在 v7 下**重新规划**的，不是旧存档；
3. MTS 24.0.0 与 GVP 2.6.1 已安装。

然后在 Issue 中附上：

- 模组版本与日志片段（`logs/latest.log`）；
- 路线名、正向还是反向；
- 关键日志行：`route= target= dist= speed= actual= signals= pos=`；
- 复现步骤（从哪个地点出发、在哪个路口出问题）。

## 本地开发

```
git clone https://github.com/WuyouSetlla/SmartDrive.git
cd SmartDrive
:: 把 mts-24.0.0.jar 与 gvp-2.6.1.jar 放入 libs/
gradlew.bat build --offline --console=plain
```

环境与调试细节见 [docs/DEVELOPMENT.md](docs/DEVELOPMENT.md)。

## 改动约定

1. **路线几何问题只改 `RoadRoutePlanner`**；不要为了修路线去全局调整 `Autopilot` 的巡航速度或普通转向；
2. 修改规划算法必须递增 `plannerVersion`；
3. 修改网络包结构必须递增 `Networking.PROTOCOL_VERSION`；
4. 存档字段只增不删，保证旧 NBT 可读；
5. Java 17，UTF-8，中文注释可以保留，日志键值对用英文；
6. 提交信息使用祈使句，例如 `fix(route): clamp corner control point`。

## Pull Request

- 一个 PR 只做一件事；
- 说明「改了什么、为什么、怎么验证」；
- 涉及规划器时附上几何日志或冒烟测试结果；
- 涉及 Autopilot 时说明为什么不能只改路线几何。

## 许可

提交代码即表示同意以本仓库的许可（All Rights Reserved）发布。
