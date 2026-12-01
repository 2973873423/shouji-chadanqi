# 到货验货 iPhone 试用工程

使用 iOS 16 或更高版本。打开 Daohuo.xcodeproj，选择 Daohuo target，在 Signing & Capabilities 中选自己的开发团队；如果标识不可用，将 com.daohuo.receiving 换成该团队的唯一标识。连接 iPhone 并在 Xcode 选择设备，点 Run。多位店员试用可在签名构建后通过 TestFlight 分发。

可在 Mac 的项目目录运行 `xcodebuild -project Daohuo.xcodeproj -target Daohuo -sdk iphonesimulator -configuration Debug CODE_SIGNING_ALLOWED=NO build` 验证模拟器编译。当前 Windows 环境仅执行了表格兼容性及资源检查，尚待 Xcode 编译、签名及 iPhone 验收。

微信里打开 Excel 后通过“其他应用打开”选择到货验货，或存储到“文件”后在应用内选择。界面列出单号，勾选本次验货范围。扫码或输入商品编号，检查结果，输入本次数量并点确认。共码时选择实际商品；暂时分不清可以先记下，再到“需核对”中分配。结束时查看差异或分享 CSV。

每份单据及范围对应一个本地任务。重新导入相同文件和范围会恢复进度。程序将商品明细和登记记录作为原子快照保存。安卓和 iPhone 的任务分别保存在各自设备上。

手机验收时分别从微信导入两份样本，检查 25 条和 1,256 条（9 张单）。扫描包装条码，分两次登记并核对回执，撤销一次，再重新打开应用检查累计。总单可输入 6975609591713 验证 27 元与 270 元的明细分别计数。检查“需核对”中的分配、单外和 CSV 分享。

表格兼容性回归检查在有 Node.js 的电脑上执行 `node ios/check-import.cjs`（在项目根目录运行，自动生成虚构测试单据）。应用本身使用系统 AVFoundation、SwiftUI、JavaScriptCore 和随包提供的 SheetJS CE 0.20.3；运行时离线。
