# GTMB

- 对外扩展仅走[公开 API](API.md)。施工与预付日志用 Core 的 `AtomicFilePublisher.publishAtomic`，不允许回退到普通替换。
- 实机按私仓 `MiaoTestLab/README.md` 重锁普通包和 Core，隔离复验并恢复。探针与场景只进私仓。

在 CodeGT 工作区给第一条命令加 `--with-mod-lint`。干净构建后再用该命令加 `--verify-jar <普通包> --require-clean` 核验产物。

```bash
python -B -X utf8 tools/verify_gtmb_boundaries.py
python -B -X utf8 -m unittest discover -s tools/tests
./gradlew check
```
