# 卸载保数据（KeepData）

Android 上实现「卸载应用但保留数据」，重装同一包名的应用后数据自动回来 —— 类似 iOS 的「卸载 App」。
权限通过 **Shizuku** 借用（就是 adb shell 的那套权限），不需要 root。界面用 Material 3 Expressive。

## 它是怎么做到的

应用的数据放在 `/data/data/<包名>`（登录状态、设置、数据库、文件）。
`pm uninstall -k` 只删应用本体，不动这个目录：

    pm uninstall -k --user 0 com.example.app

重装同包名应用时，系统会把旧数据接回去。这条命令普通应用没权限跑，
所以本应用用 Shizuku 在 **shell(uid 2000) 身份**的独立进程里执行它
（见 `ShellService`，Shizuku 会把这个类加载到一个 uid=2000 的进程里）。

## 功能

- 列出本机应用，带包名、版本和数据占用（先问 dumpsys diskstats，读不到再退回 StorageStatsManager）
- 卸载时可选「保留数据」或「备份安装包并卸载」
- 「已卸载」页显示每个应用保留的数据大小 + 安装包备份大小，顶部有合计
- 长按应用（或菜单「多选卸载」）进入多选，选中后点「卸载」，给出和单个应用一样的三选：
  保留数据 / 备份安装包再卸载 / 彻底卸载，全部丢进任务队列
- 菜单里能按名称 / 按数据大小排序，还能勾「只看大于 100 MB」，找空间大户一次到位
- 没有安装包备份的记录，可以按名称去 GitHub 搜 releases 直接装回来，搜不到就跳应用商店
- 「已卸载」里被系统清理掉数据的记录会标红「数据已丢失」（见下面「数据还在吗」）
- 已安装列表有缓存（apps.json）：开屏先铺缓存、图标按行懒加载，后台再刷新；
  卸载或安装完成后自动更新缓存，只有列表真的变了才重绘
- 列表加载时显示进度圈，不会先闪一下「没有应用」
- 右上角菜单可打开「显示系统应用 / 显示框架应用」，默认都关，只列用户应用
- Shizuku 连上后状态卡自动收成一行，点一下即可刷新


## 界面

- Material 3 Expressive 主题（`Theme.Material3Expressive.DayNight.NoActionBar`）：按钮、工具栏、弹窗、开关都走 expressive 默认样式
- Material You：Android 12 及以上跟随系统壁纸取色（`DynamicColors`），其余版本用内置蓝色调
- MaterialToolbar、MaterialCardView 状态卡、TextInputLayout 搜索框、TabLayout 切换、BottomSheetDialog 操作面板、MaterialAlertDialogBuilder 确认弹窗、Snackbar 提示
- 加载用 `LoadingIndicator`（expressive 的流体点），队列进度条用 expressive 波浪（Wavy）样式
- 图标统一 Material Symbols Rounded（24dp，fill 0），不再混旧版 Material Icons
- 亮 / 暗色都做了，用的是 M3 的 color role（primary / surface / outline …）

## 使用

1. 装 [Shizuku](https://shizuku.rikka.app/download/)（需要 Shizuku 13 及以上）。
2. 启动 Shizuku：
   - Android 11+：开发者选项 → 无线调试 → 配对后，在 Shizuku 里「通过无线调试启动」；
   - 或者用电脑执行 `adb shell sh /storage/emulated/0/Android/data/moe.shizuku.privileged.api/start.sh`。
3. 打开本应用，点「授权」。
4. 点应用 → 底部面板里选「卸载（保留数据）」，或「备份安装包并卸载」。
5. 「已卸载」页能看到记录，有安装包备份的直接点「重新安装」。

## WebDAV 备份（默认关闭）

右上角齿轮进设置，打开「启用 WebDAV 备份」并填地址、账号：

    https://dav.jianguoyun.com/dav/KeepData   坚果云
    https://nas.local:5006/keepdata            自建 NAS（自签证书要开「允许自签名证书」）

- 卸载时选「备份安装包并卸载」，APK 会传到远端 `apk/<包名>/`，并更新远端 `index.json`
- 索引用 JSON：`{"updatedAt": …, "items": [ {"pkg","label","version","time","files":[…]} ]}`
- 默认上传成功后删掉本地那份，省空间；可在设置里关掉
- 「已卸载」里点「重新安装」，本地没有就自动从 WebDAV 下载再装（装完删掉临时文件）
- 设置页有「测试连接」，会写一个探针文件再删掉，验证地址、账号和写权限
- 上传有进度显示，可以取消；卡住时先去 /sdcard/Download/KeepData/keepdata.log 看最后几行
- 「已卸载」列表里已上传的会带个小云朵，标签显示「已上传 / 仅本地 / 无备份」；
  没上传的点进去有「上传到 WebDAV」，传完按设置决定要不要删本地
- 服务器自签证书默认不信任，需要的话在设置里单独打开
- 支持 http:// 局域网地址（清单里开了 cleartext，凭据是明文，别用在公网）

## 任务队列

点「备份安装包并卸载」「上传到 WebDAV」「重新安装」都只是入队，立刻返回，不挡操作；
真正的活在后台线程里一个个跑。普通的「卸载（保留数据）」和「彻底卸载」很快，仍然是当场执行。

- 任务分四类：**上传**（备份传到 WebDAV）、**安装**（本地没有就从 WebDAV 下载再装）、
  **卸载**（备份 → 卸载 → 上传，一次跑完）、**下载**（贴 apk 直链，多线程下载后直接安装）
- 队列页右上角「+」贴链接就能下载安装，线程数 1–200（默认 16）；服务器不支持 Range
  或没有 Content-Length 时自动退回单线程
- 右上角菜单 →「任务队列」看阶段和失败原因；失败的可重试、可移除，菜单里能清理已完成的
- 队列在跑的时候会挂一条常驻通知（前台服务 dataSync 类型），实时显示当前任务和进度条，
  点它直接进队列页；队列空了通知自动消失
- **上传、下载都能取消**：通知栏上有个「取消」，或者进队列页点条目选「取消」；
  排队的任务取消是直接标掉，正在跑的会立刻掐断连接。取消后条目变「已取消」，可以重试或清理
- Android 13+ 第一次进队会申请通知权限，不给的话后台任务照跑，只是看不到进度
- 队列写在数据目录的 queue.json，进程被杀下次打开接着跑
- 设置里打开「自动排队未上传的备份」后（默认开），配好 WebDAV 就会把
  「本地有包、云端没有」的记录自动加进上传队列
- 设置里的「允许后台活动」申请电池优化白名单（REQUEST_IGNORE_BATTERY_OPTIMIZATIONS），
  免得息屏后队列被系统冻结；部分国产 ROM 还需要单独允许自启动

## 应用大小从哪来

1. **dumpsys diskstats**：用 Shizuku 的 shell 跑一条命令，里面所有包的数据大小一次给全，
   还包含已卸载但数据还在的包。
2. **读不到就退回 StorageStatsManager**：公开 API，但系统要求「使用情况访问」授权
   （设置 → 应用 → 特殊访问权限 → 使用情况访问 → 卸载保数据）。

「已卸载」里的数据大小只来自第 1 条 —— 包已经不在了，第 2 条查不到它。
两条都读不到时，列表顶上会写「没读到占用，点这行去授权」，点一下直接跳授权页；
日志里也会留一行 `stats N via dumpsys (xxx ms)`，看得出走的是哪条、花了多久。

## 没有备份怎么装回来

「已卸载」里没有本地/云端安装包时，面板里有两条路：

- **去 GitHub 找安装包**：按当初记下的应用名搜 GitHub，取仓库最新 release 里的 apk。
  应用已经卸载了，读不到清单也读不到签名证书，只能靠打分猜：仓库名和名称对得上、
  owner 和包名某段对得上、星标多少、最新 release 里有没有 apk。最多列 5 个候选，装哪个你自己点。
- **去应用商店**：`market://details?id=<包名>` 打开商店详情页（没有商店就退回 Google Play 网页）。

**安全**：下载完先用 `getPackageArchiveInfo` 读出包名，和记录里的比，对不上直接丢掉 ——
不会因为搜错仓库就装上另一个应用。装好后这条记录自动删掉，数据照常接回去。

**下载走加速**：release 包默认套一层 `https://gh-proxy.com/`（拼成
`https://gh-proxy.com/https://github.com/...`），国内直连 github 的下包地址经常龟速。
搜索用的 api.github.com 不走代理。设置里能改这个前缀，清空就是直连；手动「+」粘贴的
GitHub 直链也会自动套上。

GitHub 未授权每小时只有 60 次请求（一次搜索 1 次 + 每个候选查 release 1 次），
所以结果按包名缓存：搜到存一天，没搜到只存十分钟。不够用的话在设置里填一个只读令牌
（github.com/settings/tokens，不用勾任何权限），上限变成 5000 次/小时。

## 数据还在吗

「已卸载」里每条记录都会去探 `/data/data/<包名>` 这个目录还在不在：
shell 读不进里面的内容，但 `[ -d ]` 判断存在是够用的（目录 0700 归应用 uid，
stat 只看父目录的执行权限）。有些 ROM 的「空间清理」会把已卸载应用留下的数据当垃圾清掉，
早标出来比装回去才发现强。

- 探测前先用本应用自己的包自检；自检不过（Shizuku 没连、或 SELinux 不让 stat）就返回「不知道」，
  界面上什么都不标，不会瞎报「数据已丢失」
- 结果带一份包名快照，之后新加的记录不在快照里，不会被误判

## 备份完整性

上传时把每个文件的大小和 SHA-256 写进 `index.json`：

    {"pkg":"…","files":[{"name":"base.apk","size":12345,"sha256":"…"}]}

从 WebDAV 下回来先核对，对不上就删掉并报「安装包校验失败」，
不会装到半个文件再报「解析包错误」。老版本写的索引（files 是纯文件名数组）照样能读，只是不校验。

## 迁移到新手机

设置页最下面的「迁移」把「已卸载记录 + 设置」打包成 `keepdata-config.json` 放到 WebDAV：

- 「上传记录与设置」：记录整个传上去，设置（含 WebDAV 账号、排序筛选）一起
- 「从云端恢复」：记录按包名合并（已有的跳过），设置整页覆盖，恢复完界面立刻刷新

安装包本来就在云端 `apk/<包名>/` 下，不用重传；恢复后点「重新安装」会自己去下载。
注意账号密码也会跟着存到你自己的 WebDAV 上。

## 签名

仓库**不带**签名钥匙，签名只在本机用。

不配也能编：debug 用 Android Studio 自动生成的调试签名，release 产出
`app-release-unsigned.apk`，要自己再签。

想固定签名（推荐 —— 覆盖安装不会因为签名变了而失败，Shizuku 的授权也不会被重置），
自己生成一把并放在本机：

    mkdir -p keystore
    keytool -genkeypair -v -keystore keystore/keepdata.jks -alias keepdata \
      -keyalg RSA -keysize 2048 -validity 10000

然后在根目录建 `keystore.properties`（已在 .gitignore 里）：

    storeFile=keystore/keepdata.jks
    storePassword=你的密码
    keyAlias=keepdata
    keyPassword=你的密码

构建脚本看到这个文件就会把它用在 debug 和 release 上；没有这个文件就按上面的默认走。

## 数据放在哪

优先放在公开目录，卸载本应用不会删：

    /sdcard/Download/KeepData/
      records.json          已卸载记录
      apk/<包名>/base.apk   安装包备份（含 split）

Android 11+ 需要授予「所有文件访问」（设置 → 应用 → 特殊权限 → 所有文件访问）。
没授权时退回应用私有目录，列表上方会显示「存在应用内」，点那一行可以随时去授权；
授权后记录会自动搬到公开目录。

Android 10 上 targetSdk 34 强制分区存储，公开目录走不通，只能存在应用内，界面会一直有提示。
Android 8/9 走的是 WRITE_EXTERNAL_STORAGE 运行时权限，授权后同样可用。

## 隐私

- 应用不收集、不上传任何统计或设备信息。联网只发生在两处：你自己配置的 WebDAV，
  以及 GitHub 搜索/下载（不用这两个功能时完全离线）
- 记录、安装包备份、日志都在本机 `/sdcard/Download/KeepData/`；
  WebDAV 账号密码存在应用私有 SharedPreferences 里，只有「迁移」才会连同记录发到
  你自己的 WebDAV
- 仓库里不含任何账号、访问令牌、签名钥匙或个人身份信息

## 编译

用 Android Studio（Ladybug 2024.2.1 或更新）打开根目录即可；命令行：

    ./gradlew assembleDebug
    # 产物：app/build/outputs/apk/debug/app-debug.apk

- AGP 8.7.3 / Gradle 8.9 / JDK 17 / compileSdk 35 / minSdk 26
- 依赖：Material 1.14.0、AppCompat 1.7.0、RecyclerView 1.3.2，以及 Shizuku api + provider
- M3 Expressive 的主题从 Material 1.14 开始才有；它要求 compileSdk 35、AGP 至少 8.6，别把 compileSdk 降回去
- 国内网络下载依赖慢，可以把 `settings.gradle` 里注释掉的阿里云镜像打开。

## 注意

- **数据不是绝对安全**：部分系统的「空间清理 / 存储管理」会把已卸载应用留下的数据当垃圾清掉。
  重要的东西请在卸载前自己备份。
- 手机重启后 Shizuku 要重新启动一次，本应用会显示「Shizuku 未运行」。
- 系统应用只能对当前用户卸载，可能只卸掉更新，也可能直接失败，失败时会把 `pm` 的原始输出显示出来。
- 用不同签名重装同名应用也能读到旧数据（Android 不校验），只安装可信来源。
- 卸载后数据目录还在，但「应用信息」里已经看不到它了，需要靠本应用的记录来找回。
- 改了 `ShellService` 的代码后，把 `app/build.gradle` 里的 `versionCode` 加 1，
  否则 Shizuku 可能继续用旧的用户服务进程。
- 本项目按「现状」提供，不附带任何担保；卸载系统应用、改系统框架包可能有风险，请自行评估。

## 备选：不用这个 App，直接命令行

    adb shell pm uninstall -k --user 0 com.example.app

## 许可

MIT，见 [LICENSE](LICENSE)。

## 目录

    app/src/main/java/com/keepdata/app/
      App.java              动态取色（Material You）
      MainActivity.java     界面与流程、多选批量卸载、排序筛选
      ShellClient.java      绑定 Shizuku 用户服务、发命令
      ShellService.java     跑在 shell 进程里的 Binder，执行 pm 命令
      ShizukuBridge.java    状态判断与授权
      AppRepository.java    读取已安装应用
      AppCache.java         已安装列表缓存（apps.json）
      AppEntry.java / AppListAdapter.java / RemovedRecord.java / RemovedAdapter.java
      RecordStore.java      已卸载记录（records.json）
      StorageStats.java     数据大小（dumpsys / StorageStatsManager）与数据目录探测
      ApkBackup.java        安装包（含 split）备份与还原
      TaskQueue.java        上传 / 安装 / 卸载 / 下载的任务队列
      ApkDownloader.java    多线程分段下载
      QueueService.java     队列的常驻通知（前台服务）
      QueueActivity.java / QueueAdapter.java
      WebDavClient.java / WebDavConfig.java / BackupSync.java / BackupIndex.java
      GithubFinder.java     没有备份时按名称搜 GitHub releases
      Hash.java             SHA-256 校验
      Migrate.java          记录 + 设置整体迁移到 WebDAV
      Ui.java / LogFile.java
