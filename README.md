# libs

本目录存放构建所需的第三方模组 jar，仓库不包含它们（GVP 约 178 MB，超过 GitHub 单文件限制）。

构建前请放入：

| 文件 | 说明 |
| --- | --- |
| `mts-24.0.0.jar` | Immersive Vehicles / MTS 24.0.0（1.20.1） |
| `gvp-2.6.1.jar` | GVP 车辆包 2.6.1 |

`build.gradle` 通过 `flatDir` 仓库引用：

```groovy
implementation fg.deobf("smartdrive:mts:24.0.0")
runtimeOnly fg.deobf("smartdrive:mts:24.0.0")
runtimeOnly fg.deobf("smartdrive:gvp:2.6.1")
```
