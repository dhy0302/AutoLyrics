# APK 签名核验配置指南

> 补充任务四的配套说明。写给"下次要改签名或排查发布失败"的人。

---

## 1. 为什么需要这一步

`apksigner verify` 只能证明「这个 APK 的签名是**自洽的**」——不能被篡改。
但它**不能**证明「这个 APK 是用**我们自己的**密钥签的」。

如果有人拿到签名密钥，签一个包换上去，`apksigner verify` 照样通过。
所以必须额外比对**证书指纹**：期望值固定，实际值从 APK 里读，两者必须一致。

---

## 2. 配置方式（不硬编码）

指纹走 GitHub Secrets，与既有 4 个签名 secret 同一套管理：

| Secret 名 | 用途 | 是否必需 |
| --- | --- | --- |
| `RELEASE_JKS_BASE64` | 签名密钥库（base64） | 是（出正式包） |
| `RELEASE_STORE_PASSWORD` | 密钥库口令 | 是 |
| `RELEASE_KEY_ALIAS` | 密钥别名 | 是 |
| `RELEASE_KEY_PASSWORD` | 密钥口令 | 是 |
| **`RELEASE_CERT_SHA256`** | **证书指纹** | **正式发布时必需** |

**为什么指纹放 secret 而不放仓库**：

指纹本身是公开信息（任何人都能从 APK 算出来）。放 secret 的理由不是保密，而是：

1. 避免随 fork/PR 泄露后被用于伪造"看起来合法"的包；
2. 与既有 4 个 secret 保持同一套配置机制，不引入第二种。

---

## 3. 怎么拿到指纹

### 方式一：从已发布的 APK（推荐）

```bash
# 1. 下载任意一个已发布的 release 包
curl -L -o app.apk \
  https://github.com/dhy0302/AutoLyrics/releases/download/v1.19.69-build147/AutoLyrics-1.19.69-build147-6541250-release.apk

# 2. 让 apksigner 输出证书
#    apksigner 在 Android SDK build-tools 里
$ANDROID_HOME/build-tools/<版本>/apksigner verify --print-certs app.apk
```

输出里会有若干行 `Signer #1 certificate SHA-256 digest: ...`。
**取 `Signer #1`**（`Signer #2` 是旋转密钥链里的下一把，不是当前签名证书）。

### 方式二：从密钥库直接算

```bash
keytool -list -v -keystore release.jks -alias <alias> | grep "SHA256:"
```

两者结果应当一致。

### 格式说明

允许的写法（workflow 会自动归一化：去冒号、转大写）：

```
C4:B5:0D:2E:39:54:03:E7:...      ← 带冒号（apksigner 原样输出）
C4B50D2E395403E7...              ← 不带冒号
```

---

## 4. 缺失时的行为（任务书要求"不得静默跳过"）

| 触发方式 | `IS_RELEASE_BUILD` | 缺 `RELEASE_CERT_SHA256` 时 |
| --- | --- | --- |
| push 到 `master` | `1` | **失败**。发布链阻断，日志给出配置指引 |
| `workflow_dispatch` 手动 | `0` | 降级为 warning，job summary 里明确写「本次未校验证书指纹」 |

**为什么这样分**：

- 正式发布一旦用错证书，用户装不上更新（签名不一致的系统会拒绝安装），
  后果比"发不出包"严重得多 → 必须阻断。
- 手动触发的草稿构建是为了调试/出测试包，此时不该因为少配一个 secret 就完全卡死，
  但**必须留下明确痕迹**，不能让人以为"验过了"。

---

## 5. 工具缺失时的行为

| 情况 | 处理 |
| --- | --- |
| `aapt2` 找不到 | **失败**（无法核验包名/版本） |
| `apksigner` 找不到，且本次应签名 | **失败**（无法验证签名） |
| `apksigner` 找不到，且本次不应签名 | 跳过签名检查（本来就没签） |

任务书原文："aapt2 或 apksigner 缺失时是否会意外绕过必要的发布检查"——
答案是：**修复前会，修复后不会**。

---

## 6. 已知限制

- 只校验 `Signer #1`。若将来启用密钥轮换（v3.1 `0x669` 块，本仓库的 APK
  里已经出现该块），需要同时校验轮换后的新证书。
- 不校验 APK 的**内容完整性**（那由 `apksigner verify` 本身的签名校验保证）。
- 不校验 APK 的**来源可追溯性**（需要 reproducible build，项目未做）。

---

## 7. 排查：发布失败在「核验 APK 内容与版本」

按报错信息定位：

| 报错 | 原因 | 处理 |
| --- | --- | --- |
| `找不到 aapt2` | SDK build-tools 路径变了 | 检查 `$ANDROID_HOME/build-tools/` 是否存在 |
| `找不到 apksigner` | 同上 | 同上 |
| `正式发布缺少 RELEASE_CERT_SHA256` | secret 未配 | 按本文第 3 节配置 |
| `证书指纹不匹配` | 密钥换了 / secret 配错 | 确认密钥没被替换；重新按第 3 节取指纹 |
| `签名验证失败` | APK 未签名或签名损坏 | 检查 `RELEASE_JKS_BASE64` 等 4 个 secret |