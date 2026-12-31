# OptIcon 项目规范

> Android 通知图标自适应 Xposed 模块（LSPosed / libxposed API 102，仅 hook SystemUI，Material 3 Expressive）。
> 融合 ANIA 规则库（fankes 书面授权）+ PICP 按需下载 + 图标包提取 + 兼容重绘。
> 全局规范见 `~/.zcode/AGENTS.md`；事故过程档见项目记忆（按需召回）。

## 事实源与文档

- **待办唯一事实源 = `MIGRATION_NOTES.md` 第六节**；`project_status.md` 只留版本规则/变更史（避免双源失真）。**两文件为维护者本地私有工作文件，不入公开仓**：公开 clone 中缺失属预期，`scripts/check_doc_sync.sh` 对缺失文件 SKIP；公开贡献者以 Releases 与 git 历史为准。
- **`CHANGELOG.md`（公开仓）= 发布说明唯一事实源**：版本 bump 即建对应条目（KEEP 格式，Unreleased 留给发布后的新变化）；Release 正文从同条目提取，不另行现写（上游§9.7）。`check_doc_sync.sh` 校验其含当前版本号。
- 出包前必跑 `scripts/check_doc_sync.sh`（版本号四处一致性，维护者本机），不绿不 tag。
- 状态变更当场重写待办节；汇报以 git log / build.gradle.kts / 桌面产物为准。

## 流程对齐（2026-10-21 用户指令：对齐上游 `Projects/AGENTS.md`，后续严格遵循）

- **审查/修复/发布流程以上游 `C:/Users/deser/Projects/AGENTS.md`（经全局规范第十一节每会话注入）为准**；本文件只写项目专属补充。优先级：用户最新指令 > 项目既有契约（keystore/命名/真机禁令等）> 上游通用条款；发现冲突记录具体冲突项再议，不擅自改写项目契约。
- **验收条件纪律**：WORKPLAN 每项的验收条件 = 关闭条件。未执行的验收必须列入当轮报告的「未验证项」（含原因与补验条件），「代码完成」不得表述为「验收通过」，不许把局部通过相加成完整验收（上游§六/§七）。
- **版本出包五步（先门禁后提交，先提交后构建）**：① 改版本号（build.gradle.kts 唯一事实源）→ ② check_doc_sync PASS + 测试/lint 绿 → ③ **提交版本 bump** → ④ 从该提交 SHA `assembleRelease`（`--no-configuration-cache`）→ ⑤ 将来 tag 指向该 SHA。构建后任何代码变化 = 新构建：发布前重建直接顶替并记录哈希更替；**发布后**禁止同名覆盖，一律新版本/build。tag/push/Release 由 AI 自主执行（**2026-10-24 用户授权：版本由 AI 管理，发版不需逐次批准**）；发布后逐阶段独立核验（tag SHA/资产 digest/CHANGELOG 同条目）仍为必做。
- **预发布一致性**：alpha/beta/rc 的应用内徽章配色、tag、Release.prerelease、文案四者一致——rc 与 beta 同用预发布配色（secondary），不得用正式色（上游§9.6）。
- **视觉审查模型门槛（2026-10-21 用户指令，上游§五硬性前提）**：视觉审查/读图/截图判读/视觉验收/视觉复审必须由具备**原生视觉能力**的模型执行；纯文本模型不得以 UI dump、像素采样数值或转述充当视觉判断——不具备原生视觉能力的轮次，视觉项一律列未验证。出图纸与派发任务（含子代理）时必须按此分派：代码班不做视觉裁决，视觉段交原生视觉模型。
- **真机走查**：已按用户指令移出发版工作流（2026-10-22）——不作为 rc→正式门禁，真机表现转自然观察（用户自发反馈+朋友机），不设排期、不写"待真机验收"类门禁表述。

## 放行标准（2026-11-24 订立；用户授权 AI 主导开发方向）

- **beta**：① 四项门禁全绿（单测 `--rerun-tasks` / lint 对基线无新增错误 / 文档同步 / 中英字符串齐平）；② 设备套件 `bash scripts/device/run_suite.sh` 全过——**触碰同步或 hook 的改动必跑**，纯文案改动可免但须在验证范围里写明；③ 发布前经一轮不接触施工记录的独立审查：P1/P2 清零，P3 有处置结论；④ Release 正文与 CHANGELOG 按三栏写明验证范围。
- **正式版**：某个 beta 在用户真机上跑满两周、期间没有 P1/P2，方可转正；转正只改版本号与更新日志，不带新功能。真机走查仍按上节（自然观察，不设排期）。
- **验证范围三栏**（设备上验证过 / 仅 JVM 单测 / 未验证）是报告与 Release 正文的硬格式：没列出的就是没验证，「代码完成」不等于「验收通过」。
- **发版五步走 `python scripts/release.py`**（`preflight → build → tag → publish → verify`；`notes` 起草 Release 正文与三栏验证范围）。工具里写死了硬约束：工作区干净、版本与签名核对、验证范围文件必须存在才允许发布、令牌只经 `git credential fill` 进内存、发布后重新下载比对摘要且不改旧条目；`verify` 不带令牌也能跑。不手工拼发版命令。
- **CI**（`.github/workflows/ci.yml`，检查步骤在 `.github/actions/checks`）跑单测、lint、中英字符串齐平与文档同步；CI 红了不发版。**看结果用 `python scripts/ci_status.py main`**（逐个 job 给结论；`--wait` 等结果、`--logs` 取日志、`--rerun` 重跑失败的任务）：门禁是「首个 job 失败则自动换一台运行器重试一次，两次都失败才判红」，整次运行的 conclusion 只反映重试之后的结果。`.github/workflows/diagnose.yml` 是只手动触发的依赖解析诊断。
- **先等 CI 绿，再构建**（2026-11-27 实证）：并回 main 后先推 main、等 CI 绿，再 preflight → build → tag → publish → verify。CI 的修复算新提交，构建记录随提交作废；顺序反了就得重建（当天为此重建过一次，被顶替的构建从未发布）。

## 版本与构建

- 版本语义 `MAJOR.MINOR.PATCH-stage`（alpha→beta→rc→正式）；版本号唯一事实源 = build.gradle.kts 的 `MODULE_VERSION_NAME`，任何地方不再手写。
- versionCode 逐版 +1 永不复用；APK 命名 `OptIcon-v$VER-YYYYMMDD-HHMMSS.apk`。
- release keystore `~/.android/opticon-release.jks`（SHA-256 指纹记录在 MIGRATION_NOTES）；真机交付一律 assembleRelease（签名混装=INSTALL_FAILED_UPDATE_INCOMPATIBLE）。
- gradle wrapper 可用（`sh ./gradlew`；2026-11-24 核实，此前「wrapper jar 损坏」的记录已过期）；main 常绿 + feat/xxx 分支模型，已合并分支及时清理；产物/apk/archive/密钥不入库。
- **测试门禁固定 `--rerun-tasks`**（UP-TO-DATE≠重跑，外审§2 教训）；**停止条件（路线 B 刹车，2026-10-22 外审§9）**：来源选择/取消/保存失败/重建恢复的任务契约成立且实屏证明有效后，停止为更 Expressive 追加装饰、动画或框架——新方案不能在同任务下改善理解/步骤/维护成本时，保留现有布局。
- 发版工具（`scripts/release.py`）的改动跑 `python -m unittest discover -s scripts/tests`（不在 CI 里）。`build --replace-unpublished`：archive 里有同一版本、另一个提交的构建记录时，只有远端还没有这个版本的 tag 才顶替（查不到远端也拒绝）；被顶替的记录进 `history`、旧产物挪进 `replaced/`。已发布的版本永远不顶替。

## 项目专属教训

- **视觉承诺=交互兑现（触摸区审计原则，2026-09-24 定档；2026-09-25 R9 波纹审计后升四问）**：每个"看起来能点"的视觉元素（M3 设置行/卡片/chip/带值标签或箭头的行），必须有覆盖其全部视觉边界的点击行为；反之亦然。**审计方法**：不能只 grep modifier 顺序（padding 包不包 clickable）——那只能抓"热区缩水"类，抓不住"整行根本没接 onClick"类（Switch 行事故：四个开关行只有 ~52dp 开关本体响应，行其余 90% 是死区，modifier 顺序完全正确）。正确做法是逐行四问：①这个视觉的样子承诺了什么交互？②代码兑现了吗？③兑现的边界=视觉的边界吗？（③的"视觉"明确指**最外层视觉容器**——卡片/chip 的完整圆角轮廓，不是行内文字块）④触摸目标与波纹 ≥48dp 且覆盖容器全部边界吗？（尾随交互组件禁显式 `size(<48dp)` 覆盖，IconButton/TextButton 默认即 48dp，视觉大小由内部 Icon 控制；卡片内容层"裁剪先行、缩进内移"——Column(clip) 无 padding，行 clickable 先行 + padding(16dp) 内置，波纹才能满幅扫过卡片轮廓）。**验收方法**：打"死区坐标"实测（行最左端/行中央避开尾随控件/卡片边缘），不是看代码绿了就算；**交付门禁加"按压瞬间波纹边界对照"**——静态截图抓不住动画边界的错，需在按压瞬间抓帧对照波纹边界与容器轮廓（SettingsCard padding→clip 顺序事故的教训：代码结构正确≠波纹满幅）。相关：全局规范七.5 的 clickable/padding/clip 顺序语义条目是"怎么把热区做对"，本条是"怎么审计热区做没做"。
- **ViewModel 构造期的协程必须在构造完成之后启动（2026-11-24 设备套件实测）**：`viewModelScope` 用的是 `Main.immediate`，init 块里 `launch` 的协程体会**就地执行**；其中的 `withContext(Dispatchers.IO)` 在后台那段完成得足够快时**不挂起**、就地继续往下跑，此时声明在 init 之后的属性还是 null → 空指针崩溃（`SettingsViewModel` 打开设置页崩溃，栈里 `<init>` 直接压着 `invokeSuspend`）。这是线程调度决定的概率事件，宿主或设备负载高时才撞得上，单次手测抓不到。init 块里启动协程一律用 `launchAfterInit`（不带 immediate 的 `Dispatchers.Main`，先投递再执行）；设备套件报告末尾有「全程被测应用 / 系统界面没有崩溃」总闸。
- **Compose 对话框默认不为软键盘让位（2026-11-25 设备套件实证）**：`Dialog` / `AlertDialog` 默认不指定软键盘模式，系统选的是 `adjustPan`（窗口管理器里看得到 `sim={adjust=pan}`）——窗口不缩小，只在焦点输入框会被键盘盖住时整块上移，焦点在上面的输入框时底部按钮就被键盘盖住。含输入框的对话框要显式 `DialogProperties(decorFitsSystemWindows = false)` + `Modifier.safeDrawingPadding()`（Material 3 1.5.0-alpha22 的 AlertDialog 自己不处理窗口占位）。验证口径：读窗口管理器里输入法的 `type=ime frame=` 上沿，断言按钮都在它上方；「输入法已显示」不够——模拟器挂着实体键盘时输入法可能只是侧边工具条或悬浮键盘，都不占屏幕底部。
- **设备验证套件的三道闸（2026-11-25 实证）**：①**宿主机忙就不跑**——宿主在跑游戏时（CPU 85%、空闲内存 4.6G）整跑，虚拟机被饿到，系统界面进程重启后起不来（启动超时被杀），整轮的失败与被测包无关；套件开跑前和每个场景前各看一次宿主负载（CPU 连续三次采样都 ≥ 60% 就不跑；**可用内存不能当判据**——游戏占满的那晚它反而比平时高；**判游戏看进程名**——游戏主进程，或 Steam 覆盖层 `gameoverlayui64.exe -pid N` 挂着的那个目标进程——不只看 CPU，占用率随游戏内场景起伏，采到 40% 也不代表没在玩）。②**杀系统界面进程 = 框架立即把锁屏置为显示中**（`wm_set_keyguard_shown`），新进程起来才撤；新进程起不来就「没有窗口持有焦点」，之后每一次点击都被输入分发器丢掉（`Dropping event because there is no touchable window`），截图与界面树却可能看着正常。点击集体失效时先查 `dumpsys window` 的 `mCurrentFocus` 与 `KeyguardServiceDelegate.showing`，不要去猜应用卡顿；导航前断言「有窗口持有焦点 + 锁屏没挂着」，不满足就留现场（报告目录 `diag-*/`）并停。③**界面树采集先删旧文件、带超时**——`uiautomator dump` 失败不写新文件，旧文件会让「点击生效」这类判断凭空为真；场景的导航失败即停，否则「没有开始同步」「图标库不变」这类检查会凭空通过。
- **场景里改掉的系统状态要在场景里还原（2026-11-29 整跑实证）**：d8 把字体缩放调到 2.0 倍并切到深色，一直留到整轮结束的 `restore` 才还原；d10 起的规则库场景靠界面树在标题下方一段范围里找状态行，2.0 倍字体下状态行折成四行、读成空串，白等到超时。**单独跑 d10 永远是好的**（没经过 d8），只有整跑才露出来——排查「单跑过、整跑不过」先对比两种跑法的起始状态，不要先怀疑被测代码。规则：场景改了后面场景会读的显示状态（字体 / 深色 / 旋转 / 输入法），就在场景收尾处还原并加检查点；整轮的 `restore` 只是兜底。
- **套件运行期间不改 `scripts/device/` 下的脚本（2026-11-29 自伤）**：bash 按文件偏移读脚本，运行中改 `run_suite.sh`，后面的场景读到错位的半行（`command not found`、`syntax error near unexpected token`），主循环当场中止（EXIT 陷阱的还原照常执行）。要改就等这一轮跑完；等不了就先受控停掉——给场景子进程和主脚本各发一个 TERM，还原会执行，报告里记着「被终止」。停止前用 `ps -W` 把 MSYS 的 pid 对到 Windows pid 再核对命令行，不凭记忆杀。**2026-12-02 又犯一次，对象换成 `tests/up-work/release_smoke.sh`**：它在后台跑着，我去补它的头注释，它读到错位的半行、`syntax error` 退出，那一遍冒烟不算数。规矩对任何正在运行的脚本都成立（冒烟、探针、发版工具都算），要改先看它是不是在跑。
- **等后台任务只等它的 pid，任何地方都不写不带参数的 `wait`（2026-11-30）**：套件里有长命的后台进程（本机测试源、保持亮屏的循环），不带参数的 `wait` 等的是「所有」后台任务——「留现场」的采集命令早按时限返回了，整轮却挂在 `wait` 上 73 / 86 分钟，两次都误判成「采集没时限」。诊断特征：`diag-*/` 里文件都写完了，日志里却没有「设备现场已留在」。写法 `cmd & pids+=($!)`，最后 `wait "${pids[@]}"`。
- **模拟器的屏幕超时「永不」不等于不熄屏（2026-11-30）**：窗口管理器在锁屏相关状态下另设 10 秒活动超时（系统日志 `Going to sleep due to timeout (screenOffTimeout=2147483647, activityTimeoutWM=10000)`）——d6b 设密码重启再解锁之后，自同步慢几秒屏幕就灭了、设备重新上锁，截图是一张十几 KB 的全黑图，后面的场景全跑不了（以前几轮只是步骤快、运气好）。设备没插电源，`svc power stayon` 不起作用。套件运行期间每 4 秒注入 `input keyevent KEYCODE_UNKNOWN`（电源管理算作用户活动、没有界面副作用；亮屏时的 `KEYCODE_WAKEUP` 与鼠标移动都不算）。截图是整屏全黑先查 `mWakefulness` 与锁屏，不要当作采集损坏去重拍。
- **模拟器访问宿主机的测试源走 `adb reverse`，不经模拟器网络（2026-11-30）**：模拟器带着全局代理时，`127.0.0.1` 上的本机源请求被送进代理（本机是 xray）再落回宿主机，这条路在突发大块数据下丢字节——1.8MB 的包在 1440 字节边界处少十来个，应用如实报「下载失败」；限速发送只是压低发生率。代理的排除名单、PAC 脚本在这台镜像上都不生效。`adb reverse tcp:<端口> tcp:<端口>` + `settings put global http_proxy :0`，请求走 adb 自己的通道（连接属主 adb.exe）；套件里是 `local_net_on` / `local_net_off`。**「下载失败」先分清出在哪一侧**：看调试包的诊断日志（`read body after X of Y bytes`）与连接属主（`netstat -ano` 紧循环对进程名），不要先改应用。
- **宿主机饱和时连「只拍几张截图」也会出事（2026-11-30）**：别的会话的无窗口模拟器占到 CPU 85%~93% 时，在实例上 `force-stop` 应用之后的任务快照截取卡住显示线程 61 秒 → `system_server` 被看门狗杀掉、系统界面随之 `DeadSystemException`，framework 自己重启（约一分半，数据无损）。负载闸对取证截图、补拍界面同样适用：先看宿主机，忙就不碰设备。
- **实例经受过框架级重启之后，开跑前先冷启、并手动确认应用首页就绪（2026-11-30）**：看门狗重启之后桌面进程一直卡着，系统的「Pixel Launcher isn't responding」对话框盖在最上面，那一轮每个场景都只写「应用首页没有就绪」（现在会把屏幕上的文字一并记进日志）；`am force-stop` 桌面进程能救一时，接着 uiautomator 又偶发地回一句「null root node」就退出（`dump` 现在对秒退重采，最多三次）。**冷启要两次**：第一次冷启卡在开机——系统界面 `failed to attach … start timeout`，LSPosed 的 verbose 日志里是「Long monitor contention」之后 Broken pipe 洪泛；`adb reboot` 无效，强杀 qemu 后第二次冷启即正常。开机前先把 Magisk 的 bootloop 计数清零（`magisk --sqlite "REPLACE INTO settings (key,value) VALUES('bootloop',0)"`），免得再一次不完整开机就触发模块保护；本实例的 `Twemoji-systemless` 模块带着 `disable` 标记（历史遗留，不影响本套件）。
- **套件的容错只认环境性的结局、每次留痕（2026-11-30）**：上游网络偶发不稳（发布清单超时、整库连接被切）让「起点对齐 / 还原到真实上游」和 d14「恢复后自同步」两处判失败，与被测包无关。改法：对齐与还原只对「下载失败」重试（隔 20 秒、最多三次，每次记进报告），别的结局不重试；「循环活着」认的是发起了同步——`self-sync ok` 或 `self-sync failed (NETWORK)`（记备注），别的失败照旧判红。不要写成「任何失败都重试」，那会把真缺陷洗掉。
- **产品文案改了，套件断言回到原话核对（含不可见字符，2026-11-30）**：状态行里「上游版本 + 日期 +（标签）」用不断行空格（U+00A0）绑成一组，界面树读出来的文本带的是 U+00A0（或 `&#160;`），按普通空格比就对不上——`status_under` 先归一再比；结论词表（`rule_wait`）随文案改（`already up to date` → `up to date`）。改完跑 `tests/up-work/check_suite_patterns.py` 再上设备。

- **GitHub Actions 的「失败后重试」要用步骤级 continue-on-error（2026-11-27 踩过）**：任务级 `continue-on-error` 会把失败报成成功，`needs.<job>.result` 永远是 success，按它写的重试条件永远不成立——那次整次运行显示绿，实际首个 job 失败、重试被跳过。正确做法：组合动作所在的步骤 `continue-on-error`，后一步把 `steps.<id>.outcome` 写进 job 输出，重试 job 按输出决定是否运行。本地组合动作（`./.github/actions/…`）要先 `actions/checkout` 才找得到；标量里带冒号的 `run:` 要加引号。改完这类接线要在一次性分支上演练「首败 → 重试成功」与「两边都败 → 判红」两条路，并逐个 job 核对结论。另：第三方 `android-actions/setup-android` 替人接受 SDK 许可时只答固定条数，许可一多就失败——直接 `yes | sdkmanager --licenses`；依赖仓库（Maven Central / Plugin Portal，均在 Cloudflare 后）的解析会间歇失败，同一提交重跑即过，命中依赖缓存时不会发生。
- **接线也要有人测（2026-11-28，独立复审 D 的测试灵敏度报告）**：纯函数那一层测得再好，「它被正确调用」没有测试就等于没测——把「不看模块总开关」「没变化也作废缓存」「不删被撤销包的镜像」「不写版本戳」等 17 处接线一并改坏，全套单测照样全绿。凡是改到「调用纯函数的那一段」（线程体、hook 回调、ViewModel 的收尾），把它抽成接受注入依赖的小类并补测试：先例 `SyncRound`（hook 巡检一轮）、`RuleSyncFinisher`（同步收尾四步）、`RulesStampReaction`（版本戳变化后的三步）、`SubscriptionManager` / `HookLibSync` 的渲染器与取字节注入点。**灵敏度靠变异验证**：每批把关键分支逐个改坏，确认有测试变红（不入库的样板 `tests/up-work/mutate_*.py`）。
- **「写到一半才失败」这类路径要用注入点测（2026-11-28）**：磁盘满的典型形态是文件建得起来、写了一半写不进；只测「建不了文件」会漏掉写失败那一支——变异测试当场抓出 4 个漏网（下载写失败、解压写失败、生产通道的归位、建不了暂存目录）。给「打开输出流」留注入点（`NetworkExecutor.openOutput`、`PicpZipScanner.openOutput`），测试里塞一个一写就抛的流；布尔返回值抹得平的失败（存储满 vs 没下到）在适配层单独抽成函数来测。
- **新增「跳过」路径前，先问它替掉的那段工作还兼任什么（2026-11-28 独立盲审）**：把「上游没有新版本」映射成「收尾不用做」时，漏看了收尾还兼任「把共享目录里缺的镜像补齐」——用户按提示「再同步一次」却什么都不会发生。跳过以结果为准：先核实那件事确实成立（`SharedIconStore.mirrorsPresent`），成立才跳过，不成立照做；「做完」同样不看步骤有没有抛异常，看结果（镜像之后核实共享目录，单个文件写失败不会被抛出来）。给 A→B 加保护时顺手查 B→A：旧版规则源那一侧早有「切回来不误报已是最新」的保护（`SubscriptionManager.needsApply` 看来源标记），规则库这一侧漏了对称的一条（`AnipSync` 的 unchanged 判定现在看条数与来源标记）。
- **迁移弃用 API 逐个核对默认参数（2026-11-28 独立盲审）**：`menuAnchor()` 迁到带类型的重载时凭印象选了 `PrimaryEditable`，而旧无参重载的默认是 `PrimaryNotEditable`——只读文本框因此丢了读屏的「点击展开」动作。替换弃用 API 时读被弃用那个的实现（拿不到源码就看字节码里的默认值），提交说明里的「行为不变」要有这一步背书。
- **子代理的发现逐条回到调用路径核实（2026-11-28）**：盲审报「gzip 包裹的 SVG 可绕过 1MB 上限」，依据是 AndroidSVG 的流式入口会自动解压——但生产的渲染器走 `getFromString`，先把字节按 UTF-8 解成字符串，gzip 魔数的第二个字节必被替换，到不了解压那一步：按「现状不可达、加显式拒绝防日后换入口」处置。读第三方库要读到**自己的代码实际走到的那一行**；同一处源码里倒是真查出一条——遇到带实体声明的文档它会切到支持实体展开的解析路径，而且默认开着（`SvgRasterizer` 每次渲染前关掉）。
- **防御性 hook 反转事故（v0.3.1→A17）**：给"空接口"挂的无条件 hook 在新版本填充真实实现后反转为全局破坏——一切 hook 必须带配置守卫；升级目标 API 后重审全部 hook 点（A17 审计报告在 `docs/A17_HOOK_AUDIT.md`）。
- **hook 失效排查顺序**：① LSPosed Manager 查作用域勾选（覆盖安装/重启会掉勾选，第一嫌疑）→ ② `/data/adb/lspd/log/modules_*.log` grep 包名（比 logcat 可靠）→ ③ 才轮到内核/SELinux/代码层。直接 SQL 改 modules_config.db 守护进程不感知，必须 Manager UI 操作。
- **FileObserver 后缀过滤 bug 藏了两个月**：声称生效的功能必须回到代码路径核对（全局规范四.5 的出处）。
- **#12 滚动闪退关账（v0.7.8）**：真因是图标包 appfilter.xml 重复 `<item>` 行 → LazyVerticalGrid key 冲突（IllegalArgumentException），非 OOM；`distinctBy { componentRaw to drawableName }` 二元组去重修复（7437→7141）。压测要超量级：Arcticons 48132 图标 235 次 fling 零崩溃。
- LSPosed 状态检测三要素：`ActivityThread.currentApplication()` 真身上下文（SystemContext 的 opPackageName="android" 会被 provider 拒）+ Provider uid 直比鉴权 + 心跳新鲜度窗口（5min 重报/10min 窗口）。
- `pkill -f` 子串误杀（A17 上连坐壁纸引擎）→ 用 `kill $(pidof)` 精确匹配。
- 通知测试前 adb unroot（uid=0 的 post 通知被 NameNotFoundException 静默拒绝）；App 内 kill 重启 SystemUI 壁纸不丢失，force-stop 会。
- 三方模块交互（用户真机装有 Global Icon Pack）需对照实验定界。

- **Android 资源里的真换行会被折成空格（2026-12-01 批 W）**：`<string>` 元素里写实际换行，编译后是空格；要换行写 `\n`。内置源的介绍就是这样丢了「最后一行是项目地址」的约定，「⋮」菜单里一直没有「Project page」，到设备套件才抓到——按行取内容的代码，要么资源用转义并有测试守着，要么取法不依赖行结构（`descriptionLink`）。
- **套件读控件的可用状态要看 clickable 的那一层（2026-12-01）**：Compose 按钮里的文字节点永远 `enabled="true"`，不可用记在它外面 `clickable="true"` 的节点上（这台设备的界面树写成 `enable="false"`）；看文字节点会把「不可点」判成「可点」（`scripts/device/uinode.py enabled`）。
- **续行符后面不能跟注释；场景每改一次都重跑离线空跑（2026-12-01）**：`\   # 注释` 让续行失效，下一行的参数被当成命令执行，d19 的配置没注入——那次改完没重跑空跑，整跑里 5 项全红才暴露。离线空跑 `tests/up-work/offline_w_scenarios.sh` 一分半钟（顺利 / 产品坏了 / 导航失败三遍），改完就跑。
- **给原生程序传「key=/data/…」这样的参数要加 `MSYS_NO_PATHCONV=1`**：Git Bash 会把参数里的 POSIX 路径改写成 Windows 路径（`custom_path` 被写成了 `C:/…`）。adb 的调用早就都带了，别的可执行文件（python）也会中。
- **只为广播起来的进程里，单例可能还没初始化**：`PreferenceManager.init` 平时只在 MainActivity 里调，调试接收器的进程读到的是默认值（烘焙报「fankes rules miss」）——测试入口自己先 init（幂等）。
- **输入超时 ANR 先看宿主机上别的模拟器（2026-12-01）**：一下午三次「Input dispatching timed out」，主线程栈都在等渲染线程（`DrawFrameTask::drawFrame` / `nSetStopped`），CPU 时间只有零点几秒到 3 秒——不是应用的死循环；每次都赶上另一个会话的无窗口模拟器占着 1.5 个核。套件的负载闸加了这一项（`scripts/device/other_emu_cpu.ps1`），报告末尾加了 ANR 总闸（`am_anr` 留底）。traces 在 `/data/anr/anr_*`，`Cmd line:` 后面找自己进程的 main 线程。
- **函数在中途改掉了调用方已经算过的输入，结果里要带上改后的值（2026-12-01 盲审 W-1）**：同步中途改了源的登记格式并按新格式做完，结果里只有成功标志；调用方拿着发起前算的旧格式做收尾，把刚同步好的规则库覆盖回旧内容。`SyncResult.usedFormat` 把实际走的格式带回去，「调用方怎么选」抽成能测的纯函数（`RuleSyncFollowUp.followUpFormat`）。

- **子智能体的模型与思考强度由类型定义决定，提示词设不了（2026-12-01）**：需要固定档位的步骤（对抗自查用 max）在主会话里做，或先建一个固定模型与档位的类型；在提示词里写「开到最高」不算数，也不能在汇报里说它跑了 max。子智能体的发现仍逐条回代码核实（这一轮 1 P1 + 7 P2 + 5 P3 全部属实）。
- **改完看 diff；没编译过的提交不推（2026-12-01）**：Edit 工具会模糊匹配——old_string 里把 `FILTER_BITMAP_FLAG` 写成 `FLAG_FILTER_BITMAP` 也替换成功，笔误进了提交，到 CI 才抓到。宿主机上有游戏不能跑 Gradle 时宁可等它关，也不要把没编译的改动推上去当门禁；改完 `git diff` 扫一遍动过的标识符。
- **回滚函数的返回值是「这次操作成没成」，不是「补偿成没成」（2026-12-01）**：`PublishCore.publishRollingBack` 第一版在补偿成功时返回 true，发布失败的重做被记成「已重做」；单测当场抓到。先写清返回值的含义再写实现。
- **「只做一次」的缓存，证据看副作用，不看调用次数（2026-12-01）**：数「问上下文要了几次目录」区分不了缓存命中（定位目录每次都要问），变异测试报漏网；改成看读盘的副作用——空闲时的读会清掉遗留归档，再放一个回去，下一次查询后它还在就是没读盘。
- **新断言先拿真产物过一遍再上整跑（2026-12-01）**：归一化把内容边外扩 1px 再画，抗锯齿边也过得了阈值，长边量出来是 87 或 88；容差写成 ±1 是想当然，整跑白跑一轮。量出来的数要先看，再定容差。
- **实例被外部关掉时，没有时限的 adb 调用会把链挂住（2026-12-01 22:02，两台模拟器一起被关、来源不明）**：report 里读日志的几条加了时限。这类「设备中途没了」的失败与被测包无关，但那一轮不算数，要重跑。
- **`input swipe` 在慢的模拟器上滚不到底（2026-12-02 整跑 #7）**：套件里的滑动是每个事件都等上一帧处理完才发下一个，渲染一慢，500ms 的手势只剩四五个移动事件；抬起前最后一段位移不计入滚动，也没有惯性滑动（速度取样隔得太远），一下能滚多少随快慢变——同一条命令六次实测 490~676px。断言「滚到底之后」的状态就要真的滚到底（循环滑到目标进了界面树，次数有上限），不能默认一下就够；单跑过、整跑不过的滚动类失败，先比两轮的滚动位置。d8 的「三个格式选项滚动后仍都可见」就是这样在整跑里挂过一次，录像里内容一跳一跳地停在半路。
- **宿主机空闲时系统进程也会卡死（2026-12-02 05:32）**：宿主 CPU 5%、只有自己这一台实例，单跑 d8 时「Process system isn't responding」（输入分发超时、没有窗口持有焦点）卡了 5 分钟，场景根本没进到应用；被超时终止后字体缩放还停在 2.0，要先复位再冷启。模拟器渲染管线的卡顿与宿主负载没有稳定对应，负载闸过了只说明宿主这一侧没事，设备侧的卡顿另算；这类轮次与被测包无关，不计入验证。
- **声称「照系统原样」的分支必须真的调系统原方法（2026-12-11 Issue #1）**：「应用图标」模式的注释写着「AOSP 默认行为」，代码却恒返回 true，把系统给「没有桌面入口的系统应用」保留的小图标也顶掉了——「Android 系统」的 USB / 热点通知显示成应用图标。系统的规则里有例外时，复述必漏；要「原样」就 `chain.proceed()`，自己只在确有差别的地方顶替。这是同一个方法上的第二次（v0.3.1 的无条件 hook 在 v0.6.9 移除，见 `docs/A17_HOOK_AUDIT.md`）；把移除过的 hook 加回来之前，先读当年的移除原因。
- **只在某个系统版本上存在的功能，套件「跳过」不等于验证过（2026-12-11）**：这个开关只在 Android 17 上存在，A16 套件对它只是跳过——从加回到 Issue #1 之间，它从没在 17 的设备环境里跑过。A17 实例装不了 LSPosed，验证通道是 Frida 替身（libxposed 接口的替身 + 装入模块真实的 hook 代码；装置与踩过的坑在 `archive/issue-1-2026-12-11/a17/`）。只在一个版本上存在的 hook，每次改动都要在那一代镜像上实证。
- **把字段值当参数传进「先刷新、再决策」的函数，取值早于刷新（2026-12-11 Android 17 实测）**：`mode = shadeIconMode` 在闸里刷新之前就已求值，切换模式后的第一条判定用的是旧模式；单测全绿——纯函数层看不出调用方是什么时候取的值。热更新的值一律传取值函数，在刷新之后再读；回调接线抽成可注入的小类来测（先例 `ShadeIconHook`：状态、调系统原方法、读通知上的声明与包信息都是注入点；hook 进程里把运行时状态接到它上面的那一层是 `ShadeIconState`——四个回答逐项对组合断言，宿主接口由编译器按成员名对上，构造时没有可以填错顺序的参数）。
- **包解析不出来时，系统把调用方自己的上下文交回来（2026-12-11 Android 17 实测）**：`StatusBarNotification.getPackageContext` 对不存在的包不抛异常，返回的是调用方（系统界面）的上下文；直接拿它的 `applicationInfo` 下结论，等于在判另一个包。拿到包上下文之后先核对 `packageName` 与通知的包一致，对不上就是「判不出来」。
- **实验脚本的清场步骤要验证生效（2026-12-11）**：`cmd notification remove` 在 Android 17 上不存在，脚本里的清场一直静默无效；同一条通知原样重发被当成更新、行不重新布局，那一轮就少一条判定记录（与全局规范「写入 ≠ 完成」同源）。
- **取证装置要能原样重跑，别靠首跑时的手工步骤（2026-12-11 重跑 Android 17 装置）**：首跑时实例、adb 服务、合成器守卫、「等系统稳了」都是手工做的，写成一个脚本重跑时连踩三坑——Python 接着管道调 PowerShell `Start-Process` 起模拟器，模拟器继承管道句柄，调用方要等到实例退出才返回（没有子进程、不占 CPU，看着像挂死）；合成器补丁打上之前系统一直在死，`boot_completed` 之后马上写文件以一句不相关的话失败；`timeout <秒> <shell 函数>` 起不了函数，等稳定的循环永远答「不稳定」。装置的外部依赖各自单独起、单独核，脚本里只留取证本身；「稳了」的判据是进程 pid 一段时间不变 + 目标服务应答 + 要写的路径可写。
- **界面树里的文字是截断之前的那一句（2026-12-12 视觉审查修复批）**：`Text` 在屏幕上被裁掉时，uiautomator 读到的仍是完整的字符串——旧版顶栏徽章截成「v0.21.」，界面树里读到的是完整的「v0.21.0-beta」，按文字比对的断言对这类缺陷没有牙。能在界面上核对的只有「按宽度选了哪一种」：在已知配置下各钉一个期望值（这台设备默认字体是完整版本、2.0 倍字体是阶段短标签），并在断言的说明与 README 里写明它不核对截没截；截没截靠原生读图（一次性）和结构保证（判断与布局用同一份实测宽度）。
- **审查里标成「既有行为」的发现，先上设备量再决定做不做（2026-12-12）**：「打开已启用的应用时来源行先写一瞬『其他』」原本打算留到下一批，上设备逐帧量出来是 0.48 秒、每次打开都有，和正在修的是同一类问题，当场修了。同一轮里子智能体建议把 `offset(x = (-8).dp)` 换成 `absoluteOffset`，读 foundation-layout 的字节码（`offset` 走 `placeRelative`、`absoluteOffset` 走 `place`）后是反的：模式切换自己的 `padding(start = 8.dp)` 随布局方向翻，负的 `offset` 也翻，两边正好对齐；换了就从右到左时错开。涉及布局方向、相对 / 绝对语义的建议看库的实现再采纳。
- **套件在跑的时候要并回 main：用临时 worktree（2026-12-12）**：`git checkout main` 会改写工作区里的 `run_suite.sh`，它正被运行中的 bash 按文件偏移读着（同上面「运行中不改套件脚本」）。`git worktree add <临时目录> main`，在那里合并、推送，主工作区一个字节都不动，套件报告里记的 HEAD 也还是被测的那个提交；套件跑完再在主工作区 `git checkout main`，用完的 worktree 当场 `git worktree remove`。

## 合规红线

- ANIA 规则库已获 fankes 书面授权（673+ 应用）；PICP 不预制不分发（GitHub 公开 ≠ 开源）；NotificationIconFix 仅定位为灵感参考。
- 致谢四区域保持一致（README 致谢区 / 工作原理 / CREDITS_DRAFT / App 内）。

## 协作

- 2026-09-11 起用户授权 AI 全权维护，用户只提需求与验收；汇报用状态表格。
- **GitHub Issue 的回复与关闭须用户明确授权（2026-12-21 用户令）**：Issue #1 是在用户明令全权处理的前提下回复并关闭的；此后（含 #2）没有明确授权，不代用户回复、关闭或改标签。可以核实、可以记进待办，对外发言等用户点头。
- 用户是 Android 发烧友但不写代码，审美细节敏感（字号/间距/对齐/ripple 裁剪都会抠）；署名体系（澪狼 / Mio Ookami / Ling the Wolp）细节见项目记忆 deserthouse-identity-naming。
- 真机：PixelOS Android 17（PLK110，SukiSU root）；朋友机：一加 OOS / 小米 HyperOS（跨 ROM 测试矩阵）。真机只做白名单只读采集。
- 迁移/备份必带：`.git` 全史 + keystore + `archive/` + `memory/` 工作日志。
