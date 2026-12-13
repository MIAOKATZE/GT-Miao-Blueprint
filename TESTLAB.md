# GTMB 测试入口

[共享宿主](../tools/testlab/README.md)管登记、预检、租约和恢复；[测试维度指南](plan/测试维度指南.md)列场景。双端入口为 [dedicated_construction.py](tools/testlab/dedicated_construction.py)，付费诊断可加 `--motion-trace timing`（录帧改用 `capture`）。诊断包与正式计时分列。

## 巨图夹具

仅用登记隔离客户端。将自备的 `local_<uuid>.json` 与同名 PNG **副本**放在空闲实例的 `MiaoBlueprints`，禁止使用日用实例或原件。记录原件与副本 SHA-256，恢复时只移走本轮创建且散列仍一致的副本。样本不进包。

- 共享宿主 `--lane client --case giant-native-edit`：设置 `GTMB_GIANT_JSON` 指向实例外的绝对 JSON 路径、`GTMB_GIANT_CELLS` 为真实格数。宿主带入配对摘要，探针只认本轮租约、所有权标记和副本。功能、20/200 ms 门槛和宿主卸载分别验收。
- 独立探针 `gtmb.testlab.giantNativeEdit` 仍须显式传入 `gtmb.localBlueprint.packedAuthoring` 与 `gtmb.testlab.giantNativeEdit.fixture.` 下的 `id`、`jsonSha256`、`pngSha256`、`cells`；渲染对照大图另需 `gtmb.testlab.renderParityGiantCells`。
