# GTMB 测试入口

共享宿主（CodeGT 工作区 `../tools/testlab/README.md`）管登记、预检、租约和恢复；本仓客户端场景清单见 [profile.py](tools/testlab/profile.py)。双端入口为 [dedicated_construction.py](tools/testlab/dedicated_construction.py)，付费诊断可加 `--motion-trace timing`（录帧改用 `capture`）。诊断包与正式计时分列。

## 等距镜头与平炉投影

共享宿主使用 `--mod gtmb --lane client --case iso-projection`，配对包使用 `gradle.properties` 指定的 Core 版本（本轮 1.0.14，含投影外缘吸附），运行依赖包含 GTSR 2.2.57。该场景在隔离客户端的集成世界运行，生成独立的中世纪街区。核对新版平炉 1640 格正常投影与控制器渲染异常时的邻格像素，再检查镜头拉升、平移、转向、缩放、反向微调及退出后锁定位置。保留第一人称和默认开启的 `camera.isometricEntry`。

镜头测试使用「巴黎圣母院」的锁定投影，核对取景中心、退出时立即释放相机、平滑返回第一人称、原朝向和投影锁定，以及转向前后的微调方向。另用两组模拟相机和按键事件验证默认键、改键、松键、自动重复、抢占和程序开关。该项只验证 Core 分派，不代表加载了 GTSWN 或 GTMD 整模。宿主将帧缓冲区的连续画面保存到 `iso.rgba`，对应尺寸和纳秒时间戳见 `iso.json`。按时间戳播放，原始画面从下往上排列。第二段 `iso-navigation.rgba` 与 `iso-navigation.json` 记录鼠标定点缩放、拖动、聚焦、标准视图与正俯视、工作面和微调。检查缩放时的指针漂移、平移误差和锁定坐标。另用电高炉检查能源仓点拖定向及原生重放。第三段 `iso-panel.rgba` 与 `iso-panel.json` 复用隔离客户端的合成输入，验证标题栏拖动、收展、俯视、解锁、调层、悬停冻结、锁定、核对原生材料和返回。面板操作经过 Core 原始鼠标路由，返回调用核对窗口的 BACK 动作。第四段 `iso-adjust.rgba` 与 `iso-adjust.json` 继续操作核对返回后的锁定投影。点击「调整」，沿 X、Y、Z 轴依次拖动，第四次拖动在面板上松开取消，撤销和重做 Z 轴移动，复制并在 X 正向 52 格处粘贴，再移除副本，完成调整后检查锁定位置。通过选择模型预选两份，再用 Core 指针事件点击编组、拖动 Y 轴、撤销、解组。回执 `iso.adjust` 记录各步锚点与鼠标轨迹。

第五段 `iso-repeat` 通过侧栏审核单格蓝图。检查施工前后相机、投影收起、再次放置、隔离世界坐标与库存变化。回执 `iso.isoRepeat` 区分真实施工与受控回执，后者只验证交互，不证明施工。

第六段 `iso-editor.rgba` 与 `iso-editor.json` 在已退出镜头的电力高炉工作台里点击左侧工具栏，查看信道、线圈候选并返回，打开 ISO 入门课后前进一页，用 Esc 退出。核对会话、修订号、信道、教程进度与控制器可用性。场景结束时导出 `showcase/portable` 下的 JSON 和 PNG，在隔离的蓝图库转换并逐格回读。

**电力高炉仓室批改（第七段，同一登记入口）**：前六段完成后，隔离客户端继续录制 `iso-hatch-batch.rgba` 与 `iso-hatch-batch.json`，无需另开场景。探针从真实高炉结构声明找出两个能装两种仓室的格，在每格先保存合法的显式朝向，再找一个不支持新型号的非控制器格。测试夹具设置选区和候选页，仓室操作点击实际 MUI 候选行，不使用系统鼠标。
- 混选一格兼容、一格不兼容，连续两次点同一型号：必须显示冲突；两格选区、全部计划格、原生稀疏配置和修订号均不变。
- 改选兼容的两格：第一次点击只显示确认，第二次才替换；逐坐标核对新型号及各自原朝向，选区外的计划格和稀疏配置不变。最后从实际保存的设置另开一次原生构造模拟，独立回读整张计划，不以 UI 标记代替生效证明。
- `editor.hatchBatch` 回执包含实际两格坐标、前后 GT 型号、朝向、冲突格、原生回读数量。用连续帧和五个关键帧（`batch-selection`、`batch-conflict`、`batch-confirm`、`batch-applied`、`batch-readback`）审片。本段以 15 fps 采集，JSON 里有本段指针和每帧的实际纳秒时间；在有 FFmpeg（含 libx264）的复核环境用 `python -B src/testlab/encode_iso_film.py "<本轮输出>/iso-hatch-batch.json" "<本轮输出>/iso-hatch-batch.mp4" --fps 15` 转码（可用 `--ffmpeg` 指定现有程序），再用 `video_view` 审看该 MP4。导出按原时间戳保留停顿，纠正上下翻转，不改原始帧。源码落盘不等于已在游戏中通过；本段不执行世界放置。

第八段 `iso-world-edit` 沿用重新打开的电力高炉，准备单台投影并指定测试锁点。通过侧栏进入结构编辑，点选可见仓室，切换朝向并应用。核对原锁点、姿态、替换后的投影与新声明中的仓室方向。

另验「放置完成保留 ISO / 再次放置」须使用真正有库存、能构建的隔离场景：在 ISO 里完成第一次放置，观察服务端完成、耗材及落点方块；确认 ISO 仍开、旧轮廓消失；点击「再次放置」在另一空坐标新建投影，并重新审核库存。不能用手动调用 `finish()` 或伪造回执替代。此项与上述高炉仓室批改分别计证。

运行 `python -B -X utf8 tools/testlab/paris_streets.py` 生成街区坐标，随后运行 `python -B -X utf8 tools/testlab/paris_save.py`（需要 NumPy）在 `build/Paris/` 导出独立的 1.7.10 存档。追加 `--verify-only` 可对已有存档再做回读。街区和测试场景使用同一份方块清单。教堂地块 X=160…200、Z=176…254，Y≥7 全部留空。场景额外保存 `iso-empty.png` 与 `iso-empty-aerial.png`，均在安装本地投影之前采集。

私有桌面由测试包模拟渲染焦点，微调使用测试按键。截图和相机数据只证明游戏内的渲染与处理结果，不覆盖系统窗口焦点或实体鼠标输入。

## 巨图夹具

仅用登记隔离客户端。将自备的 `local_<uuid>.json` 与同名 PNG **副本**放在空闲实例的 `MiaoBlueprints`，禁止使用日用实例或原件。记录原件与副本 SHA-256，恢复时只移走本轮创建且散列仍一致的副本。样本不进包。

- 共享宿主 `--lane client --case giant-native-edit`：另用游戏的单图升级发布流程在空白副本中生成同 ID 的原生配对，连同原件副本和目录索引一起暂存。仅旧 JSON 会触发升级确认，不能作为编辑计时。`GTMB_GIANT_JSON` 与 `GTMB_GIANT_NATIVE` 分别指向实例外的原 JSON、发布后 .gtnb 绝对路径，`GTMB_GIANT_CELLS` 为真实格数。复核四份散列、迁移来源、两次打开、20/200 ms 门槛和宿主卸载；探针移交不代表卸载完成。
- 独立探针 `gtmb.testlab.giantNativeEdit` 仍须显式传入 `gtmb.localBlueprint.packedAuthoring` 与 `gtmb.testlab.giantNativeEdit.fixture.` 下的 `id`、`jsonSha256`、`pngSha256`、`cells`；渲染对照大图另需 `gtmb.testlab.renderParityGiantCells`。
