# GTMB 测试入口

共享宿主（CodeGT 工作区 `../tools/testlab/README.md`）管登记、预检、租约和恢复；本仓客户端场景清单见 [profile.py](tools/testlab/profile.py)。双端入口为 [dedicated_construction.py](tools/testlab/dedicated_construction.py)，付费诊断可加 `--motion-trace timing`（录帧改用 `capture`）。诊断包与正式计时分列。

## ISO 自动避挡、蓝图分层与设置

在登记的 `iso-projection` 私有集成客户端上单独设置 `GTMB_TESTLAB_ISO_EDITOR_ONLY=cutaway`，使用当前 GTMB 和 Core 的配对包。要联测工厂模式，另设 `GTMB_TESTLAB_CUTAWAY_FACTORY=1` 并在同一个 bundle 的 `runtimeDependencies` 登记 GTSWN 普通包。不要同时选择现场控制器和 5D 场景。

场景从空地开始，点击齿轮并保存取料回收去向，在同一机位依次比较相邻房间、单层和双层薄屋顶、厚岩层与手动世界切层。固定画面核对木纹、隔壁砖纹与蓝图上层纹理。主视图和小窗分别读回淡化前后的像素、深度副本和场景深度。联测会切换到工厂视角，从齿轮打开「操作」并切换自动避挡。清场后拖动蓝图层尺、滚轮微调、隔离单层并恢复全部，检查定位、点选与模型编译次数。最后前往临时存档的原生下界，在低矮洞道和开阔洞厅分别拍摄同机位开关对照，核对全屏切层高度与脚下地形，再返回原地。查看 `client/receipt.json` 的编辑器记录和 `screenshots/cutaway-*.png`。退出后核对临时方块、物品、配置和运行包恢复记录。

### 连续行走与转向录像

在上述 `cutaway` 私有客户端场景另设 `GTMB_TESTLAB_MOTION=1`。这个分支单独记录原生下界洞口、错层楼梯、天窗与砖阶斜顶、露天进厚岩四段往返，不执行静态图片、设置或工厂模式检查。使用原生步行碰撞与重力，仅由夹具给受控角色水平速度。镜头跟随使用相机平移和旋转接口，探针不改变自动避挡判定。下界两端均有岩层，露天对照另测全屏切层的进入和退出。

- 分段文件为 `motion-{nether,stairs,roofs,mouth}.rgba` 和同名 JSON。1280×720、RGBA8，从底行向上存储，目标 30 帧/秒，每段最多 900 帧。用 `framesNs` 的实际时刻回放，在 `checks.editor.<段名>.samples` 以同一纳秒值查找呈现帧。四段及宿主归档副本通常合计约 16 GiB。
- 记录列依次为纳秒、阶段、沿线路程和相对脚高（千分之一格）、镜头水平与俯角（十分之一度）、不含上限的剥离高度（-1 为未启用）、屋顶范围数量与哈希、头和躯干的视线结果、累计勘测和重建计数、显示修订号、头部方块 Y、插值后的脚高差（千分之一格）。
- 阶段 0–6 依次是起点等待、定角前行、终点转向、转动折返、中点转向、旋转返回和终止等待。视线值 0 表示未命中，正值为实体方块 Y+1，楼梯和半砖的原版碰撞面另加 1000，-1 表示超出切面，-2 表示区段不可用。两条视线同时被遮只表明中心采样受阻，应对照原画面复核。场景通过证明行程完整、人物已返回和现场已清理，误判与反复跳层应另读记录。

## 第一人称侧栏与迷你 ISO（5D 独立专测）

5D 使用登记的 `iso-projection` 私有集成客户端，显式选择 `GTMB_TESTLAB_FIELD_5D=capture` 或 `timing`；不设置时仍走原十段，不与 `GTMB_TESTLAB_ISO_SITE_ONLY=1` 叠加。夹具复用锁定的巴黎圣母院和两台不同朝向的真实电力高炉。此专测直接进入 `fieldTick`，不执行平炉回归，配对 GTMB 和 Core 即可。录像和计时使用同一份 bundle。服务端只核实原玩家、验空、布置和恢复。输入走原生 FML/GuiScreen；遮蔽反例入真实队列由后续客户端 tick 读出。焦点适配仅在拥有该 Testlab 玩家、世界和渲染线程时生效，回执分列系统窗口、模拟焦点和原生鼠标抓获；不替代实体键鼠、系统窗口焦点或听音验证。

- **大建筑（capture）**：v7 用真实 FBO 的跨度与独立全图拟合值核对默认 0.5 倍。打开现场面板后中键平移、右键旋转、滚轮缩放、X 开关剖切；分别折叠还原小窗和放大窗。指针移到窗外右拖，使第一人称视角越过一个朝向分区，核对小窗继续呈现且不跟转。短屏按现场选择栏与库存所需空间限制小窗高度。`field-pan-held`、`field-right-held`、`field-xray-on`、`field-unfold-first`、`field-enlarged`、`field-independent` 均可在原片按帧定位。
- **双炉与移动（capture）**：记录六组实际绑定（前后左右、跳跃、潜行）的按下、连续持有和松开；`field-move-*` 标记动作后的帧。A 走原版下一 tick 的 Shift+右键、模式切换和原有隔离/还原检查；B 独立瞄准控制器后同样点入，放大窗按已知顶层格独立正投影，再核对实际悬停、选中、退出。查 `field-b-aim`、`field-b-pick`、`field-b-cell-hover` 和 `field-b-cell-pick`。夹具只布置视线，选炉、点格都须由输入与实际命中证实；不施工，库存和仓室功能不在这轮扩测。
- **无录制计时（timing）**：保留折叠/展开静止、拖动及首次还原的五个窗口，按真实呈现和失效计数验读。只有展开右拖允许相机转动，并须有实际旋转提交；折叠仍不得额外更新。P50/P95/P99 等只取独立 timing 回执，绝不用录制帧率替代。
- **离线门禁**：在 GTMB 根执行 `python -B -X utf8 -m unittest discover -s src/testlab -p test_field_5d.py`；合成数据仅校验读回逻辑。原历史回执按自身版本读取（v6 保留原 +/− 与静止规则）；不能拿旧 v6 或合成夹具冒充 v7。实机结果以授权的 Testlab 隔离客户端回执和原片为准。

在 CodeGT 根目录核对配对包散列。GTMB 与 Core 的普通包、Testlab 包应分别对应 `gradle.properties` 指定的版本。仅用登记的隔离客户端，禁用 Prism 和日用存档。每个模式独立 run-id；已有 `GTMB_TESTLAB_ISO_SITE_ONLY=1` 时改用未设置它的专用终端。

```powershell
$bundle = '<本轮已核对的 bundle.json 绝对路径>'
$previous = $env:GTMB_TESTLAB_FIELD_5D
try {
    $env:GTMB_TESTLAB_FIELD_5D = 'capture'  # 另开独立一轮把值换成 timing
    python -B -X utf8 tools/testlab/host.py run --mod gtmb --lane client --case iso-projection --prepare --bundle "$bundle" --execute
    if ($LASTEXITCODE -ne 0) { throw '5D 宿主未通过；先保留本次失败回执和原帧' }
} finally {
    $env:GTMB_TESTLAB_FIELD_5D = $previous
}
$c = '.artifacts/testlab-system-optimization/host/<本次 run-id>/client'
python -B -X utf8 GT-Miao-Blueprint/src/testlab/verify_field_5d.py "$c"
# 以下一行只在 capture 成功且确认使用同一 run-id 后运行
python -B -X utf8 GT-Miao-Blueprint/src/testlab/encode_iso_film.py "$c/field-5d.json" "$c/field-5d.mp4" --fps 15
```

保留 `receipt.json`；画面轮另保留原始 `field-5d.json`、`field-5d.rgba` 和 `screenshots/iso-field-*.png`。只复用一个 RGBA 读回缓冲（1280×720 为 3.52 MiB），原片最多 900 帧、3.09 GiB；等待与拖动不另开像素读回。验读器按动作后**首幅实录帧**给出帧号和原始秒数，另列返栏实际留帧、两段拖动中间帧、两次重算停顿与小图几何。用 `video_view` 实看 MP4，报告关键帧和时间，核准星、窗内外转动、折叠还原、B 炉与选格高亮、连续移动和松键；由实机执行人核对实际观感。15 fps 复核片可跳过采样间画面；用原始数据查单帧，不把静态或读回通过当作已看片。

## 蓝图编辑器

在 `iso-projection` 下单独设置 `GTMB_TESTLAB_ISO_EDITOR_ONLY=1`，从空工作区首次载入工业高炉，检查相机位于机器正面，并录制信道、线圈和教程开关。查看 `iso-editor.json` 与 `screenshots/iso-rail.png` 核对标尺和正面。编辑器实景默认使用 PersonalSpace 常昼道路地块。设置 `GTMB_TESTLAB_ISO_EDITOR_ONLY=hatches` 还会录制批量换仓和世界中点选投影仓室、调整朝向的过程，检查 `iso-hatch-batch.json` 、`iso-world-edit.json` 和 `held-hatch.json`。第一人称阶段由专用快捷栏切换到能源仓，准星命中后走原生右击处理，读回目标仓位的型号与锁定落点。此入口与现场控制器专测、5D 小窗场景互斥。

验证巨型蒸汽轮机机组时，在上述编辑器场景追加 `GTMB_TESTLAB_TURBINE=1`，并将 GTSR、GTSWN 普通运行包纳入测试依赖。用真实控制器比对原生判定、手选列表与可用朝向，再同时替换七种仓室。重载后按控制器相对坐标核对型号与物品标签，查看回执 `checks.editor.turbine`。

## 现场控制器（5C）

`GTMB_TESTLAB_ISO_SITE_ONLY=1` 可让同一登记 `iso-projection` 专测第十段现场电力高炉，仍需真实私有集成世界、专用客户端与恢复。未设置时完整跑十段。专测不是旧 ISO 九段的回归证明。

同时设置 `GTMB_TESTLAB_ISO_HATCH_TRAY=1` 可在双炉还原后加测物品栏与记录栏。最后长按类型、滑到第二项松手，再右击回到全部类型，结果见 `checks.editor.hatchTray.holdMenu`。隐藏桌面仅在 ISO 测试持有鼠标时模拟窗口焦点。用 `python -B -X utf8 src/testlab/verify_iso_hatch_tray.py <client/receipt.json>` 核对拖入、单换、Ctrl 连换、T 同种、Shift 跨选、批换冲突和恢复。连续替换另测五组，每组在同一轮输入内改两格，逐次核对投影代次与目标格，再检查批量撤销和重做。脚本对比每格的方块、型号、朝向，并检查借用物品、账户记录和炉体足迹是否恢复。

测试对象和背包控制器分开：手持投影仪进入 ISO，经画面上的原生鼠标射线分别点两台**已经安放、位置与朝向不同**的电力高炉。先取 B 的初始原位方案和材料核对，退回，再在 A 实际应用整组信道和单格仓室。A 未付款退出，随后点 B；B 两次方案与材料行必须完全相同，服务器两处足迹、控制器和每个背包/护甲栏都不变。确认普通入口的按机型记忆没被 A 创建或覆盖。检查未调整的信道、仓室→差异和已调整后的影响提示；退出时仍待完成的草案不能回写。

最后重新选 A，经真实拖动与材料确认按钮施工。对 A 的固定仓室核对预设世界方向、合法但不同的反例、计划的坐标/型号/朝向与服务端实际落位。一并复查真实扣料、原控制器不重复扣取、镜头保持、失效、取消、重新进入和之前的 5A/B。保存原始帧、两个控制器/库存快照、核价及恢复回执。不把合成回归或旧片算作本版实机。

三个场景单独核对材料窗：现场控制器、保存的单格蓝图、随身原生电力高炉。使用真实侧栏和 MUI 按钮，记录打开、等待报价、退回、重开、连点确认和结算；同时核对镜头、原目标、世界与扣料。每个呈现帧在采样前检查根界面归属，`materialTransitions` 记录界面切换对应帧序号；若出现完整工作台，即使是两帧之间，也保留该帧并判失败。保存蓝图如退回受控回执，只算交互测试，不算真实支付。

同一专用生存玩家会短暂切到原生冒险模式。投影应仍可读，核对按钮不应打开窗口，点击也不能落入世界。恢复原生存模式，再转动临时现场控制器，确认旧草案失效且不会自行重开。两次对照只用这个隔离玩家和临时控制器，不改普通实例的权限或配置。

## 等距镜头与平炉投影

共享宿主使用 `--mod gtmb --lane client --case iso-projection`，配对包使用 `gradle.properties` 指定的 Core 版本，完整回归中的平炉由 GTSR 提供，在 bundle 中记录所用普通包版本和 SHA-256。该场景在隔离客户端的集成世界运行，生成独立的中世纪街区。核对新版平炉 1640 格正常投影与控制器渲染异常时的邻格像素，再检查镜头拉升、平移、转向、缩放、反向微调及退出后锁定位置。保留第一人称和默认开启的 `camera.isometricEntry`。

镜头测试使用「巴黎圣母院」的锁定投影，核对取景中心、退出时立即释放相机、平滑返回第一人称、原朝向和投影锁定，以及转向前后的微调方向。另用两组模拟相机和按键事件验证默认键、改键、松键、自动重复、抢占和程序开关。该项只验证 Core 分派，不代表加载了 GTSWN 或 GTMD 整模。宿主将帧缓冲区的连续画面保存到 `iso.rgba`，对应尺寸和纳秒时间戳见 `iso.json`。按时间戳播放，原始画面从下往上排列。第二段 `iso-navigation.rgba` 与 `iso-navigation.json` 记录鼠标定点缩放、拖动、聚焦、标准视图与正俯视、工作面和微调。检查缩放时的指针漂移、平移误差和锁定坐标。另用电高炉检查能源仓点拖定向及原生重放。第三段 `iso-panel.rgba` 与 `iso-panel.json` 复用隔离客户端的合成输入，验证标题栏拖动、收展、俯视、解锁、调层、悬停冻结、锁定、核对原生材料和返回。面板操作经过 Core 原始鼠标路由，返回调用核对窗口的 BACK 动作。第四段 `iso-adjust.rgba` 与 `iso-adjust.json` 继续操作核对返回后的锁定投影。点击「调整」，沿 X、Y、Z 轴依次拖动，第四次拖动在面板上松开取消，撤销和重做 Z 轴移动，复制并在 X 正向 52 格处粘贴，再移除副本，完成调整后检查锁定位置。移除副本后通过面板验证区块居中、交点居中、撤销、十格步长。通过选择模型预选两份，再用 Core 指针事件点击编组、拖动 Y 轴、撤销、解组。回执 `iso.adjust` 记录各步锚点与鼠标轨迹。

第五段 `iso-repeat` 通过侧栏审核单格蓝图。检查施工前后相机、投影收起、再次放置、隔离世界坐标与库存变化。回执 `iso.isoRepeat` 区分真实施工与受控回执，后者只验证交互，不证明施工。

第六段 `iso-editor.rgba` 与 `iso-editor.json` 在已退出镜头的电力高炉工作台里点击左侧工具栏，查看信道、线圈候选并返回，打开 ISO 入门课后前进一页，用 Esc 退出。核对会话、修订号、信道、教程进度与控制器可用性。场景结束时导出 `showcase/portable` 下的 JSON 和 PNG，在隔离的蓝图库转换并逐格回读。

**电力高炉仓室批改（第七段，同一登记入口）**：前六段完成后，隔离客户端继续录制 `iso-hatch-batch.rgba` 与 `iso-hatch-batch.json`，无需另开场景。探针从真实高炉结构声明找出两个能装两种仓室的格，在每格先保存合法的显式朝向，再找一个不支持新型号的非控制器格。测试夹具设置选区和候选页，仓室操作点击实际 MUI 候选行，不使用系统鼠标。
- 混选一格兼容、一格不兼容，连续两次点同一型号：必须显示冲突；两格选区、全部计划格、原生稀疏配置和修订号均不变。
- 改选兼容的两格：第一次点击只显示确认，第二次才替换；逐坐标核对新型号及各自原朝向，选区外的计划格和稀疏配置不变。最后从实际保存的设置另开一次原生构造模拟，独立回读整张计划，不以 UI 标记代替生效证明。
- `editor.hatchBatch` 回执包含实际两格坐标、前后 GT 型号、朝向、冲突格、原生回读数量。用连续帧和五个关键帧（`batch-selection`、`batch-conflict`、`batch-confirm`、`batch-applied`、`batch-readback`）审片。本段以 15 fps 采集，JSON 里有本段指针和每帧的实际纳秒时间；在有 FFmpeg（含 libx264）的复核环境用 `python -B src/testlab/encode_iso_film.py "<本轮输出>/iso-hatch-batch.json" "<本轮输出>/iso-hatch-batch.mp4" --fps 15` 转码（可用 `--ffmpeg` 指定现有程序），再用 `video_view` 审看该 MP4。导出按原时间戳保留停顿，纠正上下翻转，不改原始帧。源码落盘不等于已在游戏中通过；本段不执行世界放置。

第八段 `iso-world-edit` 沿用重新打开的电力高炉，准备单台投影并指定测试锁点。通过侧栏进入结构编辑，点选可见仓室，切换朝向并应用。核对原锁点、姿态、替换后的投影与新声明中的仓室方向。

**第九段：真实随身电力高炉施工及再次放置。** `iso-controller-build` 接续第八段改过仓室、朝向的原生高炉声明，不拿第五段的单格回执抵数。测试在同一新建集成存档的空地上做两次生存施工。仅第一处预设测试锁点；第二处必须点侧栏「再次放置」，在 ISO 工作面上瞄准另一处实际预览、点锁定，再通过新的材料窗口点确认。两个窗口都对实际 MUI 按钮发出按下及松开，不能直接提交请求。测试不改玩家的材料来源配置，也不借用已有材料；需要背包能提供两套高炉的空槽。

- 每次以**同一声明、付款意图、坐标和原生请求**关联集成施工结果；独立在服务端读取每座高炉的 34 个实心块、GT 控制器/仓室型号和逐项背包数量，并等待客户端回读一致。两次扣款后控制器数应为 **2 → 1 → 0**。第一次有余量但旧锁和轮廓已收起；第二次耗尽，不能再放置。最后恢复两个原为空气的占位范围。异常时保留现场与失败帧给宿主，仅由宿主按本次唯一存档的所有权清理，不进常用世界。
- 从第一次审核前到耗尽后，在每个实际渲染帧读相机所有者、中心、角度和缩放；本段不逐帧设焦、不回写相机。隔离桌面中原版会跳过关窗时的游戏焦点恢复。宿主仅在指定窗口关闭回到世界且系统窗口未激活时补回游戏焦点，次数记录在 `privateFocusReturns`。不模拟系统切换焦点。普通过程以 15 fps 采集；从可点确认按钮到真实施工结算及回读这段，保留每个已渲染帧（`unthrottledFrames`）。即使不在常规采样时刻，检测到掉相机的失败帧也写入原片。重点审 `ebf-review` 前后的按钮、`ebf-completed` 的旧投影、`ebf-new-lock` 新位置、`ebf-review-again` 的第二个窗口及 `ebf-exhausted`。时间戳保留原始停顿，不能只看几张截图判定无闪屏。
- **另片 `ebf-first-person-quick`**：该版本的真实 Alt+右键属于第一人称，不是 ISO 侧栏快捷键。前片两次 ISO 审核、耗尽与世界复原已经结束才退镜头；从同一份已编辑的高炉设置重新生成声明，单独供应一套，在已回读为空的新一轮场地经真实 Alt+右键和「确认」施工。必须拿到自己的原生 COMPLETE、34 格世界回读和 1 → 0 扣料；不使用永久跳过确认。该片不能证明 ISO 中能 Alt+右键。

**实机验证**，在 CodeGT 根目录用本轮实际配对、经核对散列的宿主 bundle 清单（包含匹配版本的 GTMB 与 Core Testlab 包及依赖）运行下列 PowerShell。不要沿用旧 bundle，不用 Prism。宿主结果落在 `.artifacts/testlab-system-optimization/host/<run-id>/client`；若显式指定 `--evidence`，改从该目录取本轮 run-id。保留原始 JSON、RGBA、receipt 及关键帧，先核对两片与真实宿主回执，再转码逐帧审片。

```powershell
$bundle = '<本轮已核对的 bundle.json 绝对路径>'
python -B -X utf8 tools/testlab/host.py run --mod gtmb --lane client --case iso-projection --prepare --bundle "$bundle" --execute
$c = '.artifacts/testlab-system-optimization/host/<本次 run-id>/client'
python -B -X utf8 GT-Miao-Blueprint/src/testlab/verify_iso_controller.py "$c"
python -B -X utf8 GT-Miao-Blueprint/src/testlab/encode_iso_film.py "$c/iso-controller-build.json" "$c/iso-controller-build.mp4" --fps 15
python -B -X utf8 GT-Miao-Blueprint/src/testlab/encode_iso_film.py "$c/ebf-first-person-quick.json" "$c/ebf-first-person-quick.mp4" --fps 15
```

上面的 MP4 按实时时钟重采样，可能略过不足 1/15 秒的画面。查单帧闪屏时，原始帧另导出一份逐帧慢放，**不丢帧但不保留原播放速度**。下面命令适用于两段（第二段将 `$name` 改为 `ebf-first-person-quick`），帧数必须与 JSON 相符；实际时刻仍以原 `framesNs` 为准。

```powershell
$name = 'iso-controller-build'
$m = Get-Content -LiteralPath "$c/$name.json" -Raw -Encoding utf8 | ConvertFrom-Json
ffmpeg -hide_banner -loglevel error -n -f rawvideo -pixel_format rgba -video_size "$($m.width)x$($m.height)" -framerate 15 -i "$c/$name.rgba" -vf "vflip,pad=ceil(iw/2)*2:ceil(ih/2)*2" -fps_mode passthrough -c:v libx264 -pix_fmt yuv420p "$c/$name-all.mp4"
if ($LASTEXITCODE -ne 0) { throw '逐帧导出失败' }
$n = ffprobe -v error -select_streams v:0 -count_frames -show_entries stream=nb_read_frames -of csv=p=0 "$c/$name-all.mp4"
if ($LASTEXITCODE -ne 0 -or [int]$n -ne $m.framesNs.Count) { throw '逐帧导出数量不符' }
```

核对 `receipt.json → checks.editor.controllerBuild` 的 `nativeFirst/nativeSecond/nativeQuick`、`before/afterFirst/afterSecond`、`quickBefore/quickAfter`。录像时间与按钮坐标见两片同名 JSON。回读器会拒绝时间戳或字节数不符、静止/空白样片、扣料不符、重复落点或不匹配的原生结果；通过后仍须观看两段 MP4 判断短暂异常。这里只描述探针与宿主操作，不表示本版已实机通过。

运行 `python -B -X utf8 tools/testlab/paris_streets.py` 生成街区坐标，随后运行 `python -B -X utf8 tools/testlab/paris_save.py`（需要 NumPy）在 `build/Paris/` 导出独立的 1.7.10 存档。追加 `--verify-only` 可对已有存档再做回读。街区和测试场景使用同一份方块清单。教堂地块 X=160…200、Z=176…254，Y≥7 全部留空。场景额外保存 `iso-empty.png` 与 `iso-empty-aerial.png`，均在安装本地投影之前采集。

私有桌面由测试包模拟渲染焦点，微调使用测试按键。截图和相机数据只证明游戏内的渲染与处理结果，不覆盖系统窗口焦点或实体鼠标输入。

## 巨图夹具

仅用登记隔离客户端。将自备的 `local_<uuid>.json` 与同名 PNG **副本**放在空闲实例的 `MiaoBlueprints`，禁止使用日用实例或原件。记录原件与副本 SHA-256，恢复时只移走本轮创建且散列仍一致的副本。样本不进包。

- 共享宿主 `--lane client --case giant-native-edit`：另用游戏的单图升级发布流程在空白副本中生成同 ID 的原生配对，连同原件副本和目录索引一起暂存。仅旧 JSON 会触发升级确认，不能作为编辑计时。`GTMB_GIANT_JSON` 与 `GTMB_GIANT_NATIVE` 分别指向实例外的原 JSON、发布后 .gtnb 绝对路径，`GTMB_GIANT_CELLS` 为真实格数。复核四份散列、迁移来源、两次打开、20/200 ms 门槛和宿主卸载；探针移交不代表卸载完成。
- 独立探针 `gtmb.testlab.giantNativeEdit` 仍须显式传入 `gtmb.localBlueprint.packedAuthoring` 与 `gtmb.testlab.giantNativeEdit.fixture.` 下的 `id`、`jsonSha256`、`pngSha256`、`cells`；渲染对照大图另需 `gtmb.testlab.renderParityGiantCells`。
