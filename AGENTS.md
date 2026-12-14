# GT-Miao-Blueprint (GTMB) 约定与能力活地图

## 核心边界
1. 版本与依赖以 `gradle.properties`（`RELEASE_VERSION`、`miaokatzeCoreVersion`）和 `dependencies.gradle` 为准，不硬编码旧版本。
2. `com.miaokatze.gtmb.api.*` 是唯一对外扩展面，严禁暴露 `HologramSession`、`HologramWorkspace`、`HologramEditState` 或客户端/GL 类型。
3. 复用 `MIAOKATZE-Core`，不在 GTMB 另造轮子：`ExtensionCatalog`、`AtomicFilePublisher.publishAtomic`（施工/预付 journal）、`WorldCameras`/`SliceBackend`、`MiaoVisonLite*`、`LabRegistry`/`LabWorldPolicy`、`NativeItemIds`/`Deadline`。
4. 门禁：`python -B -X utf8 tools/verify_gtmb_boundaries.py`（单仓独立检出；CodeGT 全仓工作区加 `--with-mod-lint`）、`python -B -X utf8 -m unittest discover -s tools/tests`、`python -B -X utf8 -m unittest tools/hologram/test_runtime.py` 及 `gradlew check`；实机场景见 [TESTLAB.md](TESTLAB.md) 与 [tools/testlab/profile.py](tools/testlab/profile.py)。

## 内部主入口
- 引擎：`com.miaokatze.gtmb.hologram.{HologramService,HologramWorkspace,HologramWorkspaceScheduler,HologramActionDispatcher}`
- 采集与施工：`HologramControllerCapture`、`HologramBuildPreparation`、`HologramPlacementJobs`、`HologramWorldTransactions`、`HologramBlueprintLimits`
- 社区 API：`com.miaokatze.gtmb.api.*`（速查见 [API.md](API.md)）
