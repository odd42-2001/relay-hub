# 中转站仪表盘（relay-hub）

Android 应用：一个界面看全部中转站（New API / One API 系、OpenAI 兼容网关、OpenRouter、DeepSeek 官方 API）的余额、已用额度、请求数与今日消耗，替代逐个打开网页查。

包名：`com.April.relayhub`。当前版本：1.1.77（versionCode 99）。minSdk 26 / targetSdk 34，Java 手写 UI，无第三方依赖。

## 功能

- **多站点总览**：站点卡片显示余额、今日消耗（站点日口径）、连接状态、延迟与上次检测时间；顶部汇总卡显示总余额（多币种并列显示，不做汇率换算）、今日消耗、在线站数、今日请求。
- **近 7 天消耗**：柱状图，柱顶是当天金额，今天高亮；站点不提供每日用量时不会画成 0。
- **详情面板**：账户信息、今日消耗、可用模型、最近调用记录、原始响应。
- **使用记录**：按天 / 按小时 / 逐条三个页签；按小时与逐条来自网页面板接口（需要面板令牌，可在应用内「登录自动获取」）。
- **站点管理**：添加 / 编辑 / 删除站点，长按菜单，测试连接；凭据必填校验，官方 API 可免面板令牌。
- **刷新**：下拉刷新、自动刷新多档位（含关闭）、手动刷新；换 Key 后旧请求结果自动作废。
- **外观**：深浅色主题（跟随系统 / 浅色 / 深色）、强调色可选。
- **导出 / 导入**：整份配置与数据导出为 JSON，导出前强制设置备份密码（PBKDF2-HMAC-SHA256 + AES-256-GCM 加密），导入时校验密码。

## 凭据与隐私

- 所有地址与凭据只存在本机 App 私有目录，不做任何上传，没有第三方统计。
- API Key、访问令牌、Cookie、面板令牌都用 Android Keystore 里不可导出的 AES-256-GCM 密钥加密后才落盘（`enc:v1:` 前缀）。
- 编辑面板、密码框与登录窗口禁止截屏录屏（FLAG_SECURE）；编辑器里凭据默认掩码显示。
- `allowBackup="false"`，避免 Keystore 加密的数据被系统备份带走后解不开。
- 只读取站点数据，不修改站点数据。

## 支持的站点类型

1. **New API / One API 系**：用 `/api/status` 识别，靠 Cookie 或访问令牌读 `/api/user/self`，能拿余额、已用、累计请求、最近日志。
2. **OpenAI 兼容网关**：`/v1/models` 验证 Key 并读可用模型，`/v1/usage` 读余额、今日消耗、今日请求等。
3. **OpenRouter**：`/api/v1/credits` 与 `/api/v1/key`。
4. **DeepSeek / OpenAI 官方 API**：官方余额接口直达。

## 构建

环境：OpenJDK 17、Android SDK platform 34、build-tools 35.0.0（`aapt2`、`zipalign`、`apksigner.jar`、`d8.jar`）、python3。

```sh
sh ./build.sh
```

产物默认输出到 `dist/relay-hub-1.1.77.apk`，可用 `OUT_DIR`、`BUILD_DIR` 覆盖输出与中间件目录，`ANDROID_SDK_ROOT` 指定 SDK 路径。

脚本默认用 `qemu-x86_64-static` 在 aarch64 主机上运行 x86_64 build-tools（官方 build-tools 只有 x86_64 版本）；在 x86_64 主机构建时脚本会自动不使用 qemu。

`keys/` 不在仓库内：`build.sh` 首次运行会通过 `keytool` 在 `keys/relayhub.jks` 生成一个本地签名密钥（口令写在脚本里，仅用于自建安装包；与发布 APK 的签名不同，无法直接覆盖安装官方包）。

## 目录

- `app/src/main/`：Java 源码、资源、AGSL 着色器与 `AndroidManifest.xml`
- `build.sh`：唯一构建入口，aapt2 + javac + d8 + apksigner，无 gradle

## 说明与限制

- 今日消耗按站点调用日志统计：日志接口受限时显示「部分 / 缺失」，不拿累计或样本冒充今日。
- 未填写协议时默认 HTTPS，不会为了连通静默降级 HTTP；HTTPS 走系统证书校验。
- 只读工具，不承诺所有第三方中转站 fork 都兼容。
