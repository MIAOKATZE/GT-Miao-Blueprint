# GT-Miao-Blueprint (GTMB) 约定与能力活地图

## 核心边界
1. 版本与依赖以 `gradle.properties`（`RELEASE_VERSION`、`miaokatzeCoreVersion`）和 `dependencies.gradle` 为准，不硬编码旧版本。
2. `com.miaokatze.gtmb.api.*` 是唯一对外扩展面，严禁暴露 `HologramSession`、`HologramWorkspace`、`HologramEditState` 或客户端/GL 类型。
3. 复用 `MIAOKATZE-Core`，不在 GTMB 另造轮子：`ExtensionCatalog`、`AtomicFilePublisher.publishAtomic`（施工/预付 journal）、`WorldCameras`/`SliceBackend`、`MiaoVisonLite*`、`NativeItemIds`/`Deadline`。
4. CodeGT 工作区首行加 `--with-mod-lint`，干净构建后再加 `--verify-jar <普通包> --require-clean`。

```bash
python -B -X utf8 tools/verify_gtmb_boundaries.py
python -B -X utf8 -m unittest discover -s tools/tests
./gradlew check
```

5. 实机用 [MiaoTestLab](MiaoTestLab/README.md) 私仓。普通包和 Core 重锁后隔离复验并恢复。脚本支持热重载，无需重启客户端或服务器。探针与场景只进私仓，禁内置测试维度及分类包。

## 内部主入口
- 引擎：`com.miaokatze.gtmb.hologram.{HologramService,HologramWorkspace,HologramWorkspaceScheduler,HologramActionDispatcher}`
- 采集与施工：`HologramControllerCapture`、`HologramBuildPreparation`、`HologramPlacementJobs`、`HologramWorldTransactions`、`HologramBlueprintLimits`
- 社区 API：`com.miaokatze.gtmb.api.*`（速查见 [API.md](API.md)）
