# GitHub 配置和 APK 发布

## 初始化

从 0.1.5 起默认绑定 KIYIPW/HGTV-for-android-TV，构建时可通过 TV_REPOSITORY 覆盖。APK 匿名读取 https://raw.githubusercontent.com/KIYIPW/HGTV-for-android-TV/config-live/remote-config/manifest.json 及同目录六个文件。android-tv/app/src/main/assets 存放独立的内置基线和公钥，remote-config 保存候选发布版本。更新在线版本无须同步覆盖基线。提升基线时复制七个已验签文件并重新构建 APK。

开发密钥由本机生成。公钥在 android-tv/app/src/main/assets/config.pub，格式为 Base64 X.509 SPKI。开发私钥保存在忽略目录 .local/dev.der，格式为 PKCS#8 DER。首次正式构建前，应准备并备份独立的正式配置密钥，将其公钥写入 config.pub，设置 TV_CONFIG_KEY 为仓库外私钥文件路径，再重新签名。签名使用 SHA256withRSA，签名内容见 Config.kt 的 Manifest.payload。已安装 APK 的信任公钥变更需要发新版。配置私钥只用于本地签署，APK 签名另用 Android keystore。

## 变更及回滚

1. 修改 remote-config 下需要的文件。manifest.json 中递增 version，设置 minClient、maxClient、activeFrom。后者使用 Unix 毫秒，0 表示立即生效。签名脚本重新计算文件摘要和签名。按原始 UTF-8 字节计算，避免编辑器签名后改换行。
2. 在项目根目录运行以下命令。发布预检只执行本地测试。

```powershell
.\scripts\sign-config.ps1
.\scripts\validate-config.ps1
.\scripts\publish-config.ps1
```

3. 审核并合并内容至 main。配置 GitHub production 环境、所需审批人、main 保护及 config-live 写入限制，授权发布工作流更新该分支。发布分支只保存七个 JSON。配置公钥和工作流变更应单独评审。
4. 确认当前提交已推送、gh 已登录且 TV_REPOSITORY 正确，正式发布时执行 `.\scripts\publish-config.ps1 -Publish`。操作触发 publish-config.yml，校对提交、签名、兼容性、版本递增及环境许可后写入分支。也可在 Actions 手动填入 main 当前提交 SHA。核对运行结果及设置页版本。GitHub 缓存引起的短暂文件混版会导致整批拒绝，下一次再检查。
5. 电视本地可逐版回滚。全体回滚时恢复旧文件内容并使用更大的版本号重新签署。不能直接发布较小版本号。

## 发布安装包

版本码取 android-tv/version.txt。包名 tv.hongg 固定，覆盖安装要求与已安装版本使用同一签名。Debug 与正式签名通常不同，正式升级验证请从第一版正式签名包开始。新表结构须先写 Room Migration 和升级测试。保留旧密钥及恢复备份。

在开发机通过安全环境注入 TV_KEYSTORE、TV_KEY_ALIAS、TV_STORE_PASSWORD、TV_KEY_PASSWORD 和 TV_REPOSITORY。执行 `.\scripts\build-release.ps1`，输出 release/HonggTV.apk 和摘要。CI 普通构建归档 Debug 与未签名 Release。正式流程使用 production 环境 Secrets 中的 TV_KEYSTORE_BASE64、TV_KEY_ALIAS、TV_STORE_PASSWORD、TV_KEY_PASSWORD，在 main 手动触发 Signed TV release，经测试、签名和验证后创建草稿。审阅更新日志、标签和资产再发布。

客户端查找最新正式 Release，标签为 v 加十进制版本码，文件名固定 HonggTV.apk。要求 GitHub Releases API 提供 sha256 摘要。缺少摘要、签名不一致、包名不符或版本未提升时停止安装。首次授权安装未知应用后，回到设置重新选择下载并确认安装。安装由 Android 系统确认。
