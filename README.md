# 手机查单枪

导入 Excel 到货单，用手机扫描商品条码，核对商品是否在单内、数量是否到齐，并查看价格和异常。

支持一次扫描登记多件、共码商品选择、少货与多货清单、撤销、累计纠正、CSV 导出及本地进度保存。

| 版本 | 使用方式 | 当前状态 |
| --- | --- | --- |
| Android | Android 8.0 及以上安装 APK | 0.3.0，支持智能、只按条码、只按编号三种核对方式 |
| 网页 | HTTPS 网页，推荐 iPhone Safari | 静态部署，离线缓存，本地保存任务与未提交草稿 |
| 原生 iOS | 在 Mac 上用 Xcode 构建与签名 | 源码工程，尚未通过 Xcode 编译和 iPhone 真机验收 |

[下载安装包和网页部署包](https://github.com/2973873423/shouji-chadanqi/releases)

## 使用

1. 导入 `.xls` 或 `.xlsx`，选择本次到店的单据范围。
2. 扫码或手输编号，查看品名、价格及应到数量。
3. 输入本次到货数量并确认。扫描本身不会增加已到数量。
4. 在到货清单中核对少货、多货、待确认和单外商品，导出 CSV。

安卓可通过系统文件选择器或微信外部分享入口导入。网页当前通过系统文件选择器导入，微信附件需先存储到系统“文件”中。微信菜单因客户端版本而异。

同码多行会保留各行身份。安卓的严格模式只匹配所选的条码列或商品编号列，零匹配与多行命中会记录为“收银识别异常”。人工归入商品后仍保留异常原因。此功能用于检查单据映射歧义，实际收银系统的覆盖、合并行为需结合具体系统核实。

## 删除不需要的单据

在单据列表点击对应任务的“删除单据”（安卓显示“删除这张单据”），核对名称后确认。该任务的商品、验货记录和网页草稿会一并移除。删除后可以重新导入文件开始新任务。删除前可先导出需要保留的 CSV。

## Android 构建

使用 JDK 17 或以上、Android SDK 35、Build Tools 35.0.0。项目自带 Gradle Wrapper。设置 `ANDROID_HOME`，或在本地创建 `local.properties`，填写 `sdk.dir=/你的/Android/SDK/路径`。随后运行：

    ./gradlew :app:assembleRelease :app:assembleDebugAndroidTest :app:lintRelease

Windows 使用 `gradlew.bat`。APK 输出到 `app/build/outputs/apk/release/`。首次构建需要联网下载依赖。Google Maven 连接困难时可加 `-PchinaMirror=true`。

当前发行 APK 使用开发者的内测签名。本地重新构建会使用构建机器的 debug 签名。升级安装需签名一致，卸载会删除本机验货数据。签名私钥不随源码提供。

## 网页部署

将 `web/` 目录内全部文件上传到 HTTPS 站点的一个目录，例如 `/daohuo/`。也可下载 Release 中的 `daohuo-safari.zip`，直接解压到网站根目录。首次联网打开后，首页会提示离线组件就绪。

若站点将所有请求反向代理给后端，在 HTTPS server 中为静态目录增加以下配置，将 root 换成实际网站根目录：

    location ^~ /daohuo/ {
        root /var/www/example;
        index index.html;
        try_files $uri $uri/ =404;
    }

修改配置后先运行 `nginx -t`，通过后重载 Nginx。JavaScript 文件应返回对应的 JavaScript 内容类型。

iPhone 可通过 Safari 分享菜单添加到主屏幕，建议首次导单前选定日后使用的入口。每笔确认的数据在本机事务成功后显示“已记下”，未提交输入保存为草稿。同一浏览器环境和同一网址重开会恢复任务。

更新网页资源时，同时递增 `web/sw.js` 的缓存版本。关闭该站点所有页面及主屏幕应用后重新打开可应用新版本。继续使用同一网址以保留原有本机数据。

## iOS 工程

工程位于 `ios/Daohuo.xcodeproj`，目标系统为 iOS 16 及以上。开发者需使用自己的 Apple 开发团队签名。[查看 iOS 构建说明](ios/README.md)

## 验证

安卓 JVM 检查在 Windows PowerShell 中运行 `./check.ps1`。其他系统可运行 `./gradlew :app:testDebugUnitTest`。设备测试需连接手机并运行 `./gradlew :app:connectedDebugAndroidTest`。

JavaScript 导入检查直接使用随项目提供的 SheetJS：

    node ios/check-import.cjs

网页端到端检查需要 Node.js、Playwright、Chrome 或 WebKit。以下依赖只用于开发检查：

    npm install --no-save --package-lock=false playwright
    npx playwright install webkit
    node check_web.cjs
    node check_web.cjs --webkit

检查会生成临时虚构单据，验证 XLS/XLSX、多单据、共码不同价、数量修改、撤销、CSV、浏览器关闭后恢复、离线打开和导入。Chrome 检查通过模拟摄像头输入 EAN-13 视频，WebKit 检查通过手输相同条码运行流程。

可选的 Java 原表回归使用环境变量 `DAOHUO_TEST_XLS`、`DAOHUO_TEST_XLSX`，需要符合固定断言的两份回归单据，未配置时跳过该项。实际门店单据未收录。

## 数据和使用边界

- 单据与验货记录存储在当前设备，各设备分别计数。
- 网页普通窗口关闭后可恢复进度。清除网站数据、浏览器回收网站存储或无痕会话结束可能删除记录。建议及时导出结果。
- 输入最多 20 MB，解压后最多 64 MB，最多 50,000 条商品。数量使用整数，按单据单位登记。
- 表格需有商品名称、数量等可识别表头。公式依赖保存的缓存值，复杂排版和数值格式需核对导入结果。
- CSV 用于结果导出，不能恢复整个验货任务。
- iPhone 实物对焦、微信附件分享和 Android 数据库/UI 设备检查仍需使用者真机验证。

## 第三方组件

| 组件 | 用途 | 许可证 |
| --- | --- | --- |
| ZXing core 3.5.4 | Android 条码识别 | Apache-2.0 |
| JExcelAPI 2.6.12 | Android XLS 读取 | LGPL-2.1 |
| ZXing Browser 0.2.1 及内含核心库 | 网页条码识别 | MIT / Apache-2.0 |
| SheetJS CE 0.20.3 | 网页与 iOS Excel 读取 | Apache-2.0 |

许可正文随 `app/src/main/assets/`、`web/vendor/` 和 `ios/Daohuo/NOTICE.txt` 提供。JExcelAPI 未修改源码位于 `third-party/`，可替换 Gradle 依赖并重新构建。

项目自有代码采用 [Apache License 2.0](LICENSE)。第三方组件分别遵循原有许可证，具体见随附许可文件。
