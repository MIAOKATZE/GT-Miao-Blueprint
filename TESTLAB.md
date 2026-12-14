# GTMB 测试入口

共享宿主（CodeGT 工作区 `../tools/testlab/README.md`）管登记、预检、租约和恢复；本仓客户端场景清单见 [profile.py](tools/testlab/profile.py)。双端入口为 [dedicated_construction.py](tools/testlab/dedicated_construction.py)，付费诊断可加 `--motion-trace timing`（录帧改用 `capture`）。诊断包与正式计时分列。

## 巨图夹具

仅用登记隔离客户端。将自备的 `local_<uuid>.json` 与同名 PNG **副本**放在空闲实例的 `MiaoBlueprints`，禁止使用日用实例或原件。记录原件与副本 SHA-256，恢复时只移走本轮创建且散列仍一致的副本。样本不进包。

- 共享宿主 `--lane client --case giant-native-edit`：另用游戏的单图升级发布流程在空白副本中生成同 ID 的原生配对，连同原件副本和目录索引一起暂存。仅旧 JSON 会触发升级确认，不能作为编辑计时。`GTMB_GIANT_JSON` 与 `GTMB_GIANT_NATIVE` 分别指向实例外的原 JSON、发布后 .gtnb 绝对路径，`GTMB_GIANT_CELLS` 为真实格数。复核四份散列、迁移来源、两次打开、20/200 ms 门槛和宿主卸载；探针移交不代表卸载完成。
- 独立探针 `gtmb.testlab.giantNativeEdit` 仍须显式传入 `gtmb.localBlueprint.packedAuthoring` 与 `gtmb.testlab.giantNativeEdit.fixture.` 下的 `id`、`jsonSha256`、`pngSha256`、`cells`；渲染对照大图另需 `gtmb.testlab.renderParityGiantCells`。
