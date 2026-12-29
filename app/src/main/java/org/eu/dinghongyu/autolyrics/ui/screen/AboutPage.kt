/*
 * AutoLyrics — 安卓自动歌词
 * Copyright (C) 2026 丁宏宇
 *
 * 本程序遵循 GNU General Public License v3.0 或更高版本发布。
 * 详见仓库根目录的 LICENSE 文件。
 *
 * 部分歌词格式的解析流程参考了以下开源项目（详见 BUILD.md 的调研记录）：
 *   - lyswhut/lx-music-desktop (Apache-2.0)
 *   - Robotxm/ESLyric-LyricsSource (GPL-3.0)
 *   - jsososo/QQMusicApi (GPL-3.0)
 */

package org.eu.dinghongyu.autolyrics.ui.screen

import androidx.compose.runtime.LaunchedEffect
import org.eu.dinghongyu.autolyrics.i18n.tr
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.eu.dinghongyu.autolyrics.R
import org.eu.dinghongyu.autolyrics.lyric.LyricEngine
import org.eu.dinghongyu.autolyrics.util.AppVersion
import org.eu.dinghongyu.autolyrics.util.CacheCleaner
import org.eu.dinghongyu.autolyrics.util.UpdateResult
import org.eu.dinghongyu.autolyrics.util.checkUpdate
import org.eu.dinghongyu.autolyrics.util.localVersion

/**
 * 「关于」页（v1.11.0）。
 *
 * ## 这一页存在的理由
 * 用户从 v1.10.x 升上来时第一个疑问是「装的是哪一版」——之前版本号藏在
 * 「取词引擎 → 维护」里，要点两层才看得到。把它提到一级目录的「关于」下，
 * 副标题直接显示版本号，不用点进去也能确认。
 *
 * 视觉上没有另起炉灶：GroupHeader / SettingCard / NavigationRow / InfoRow
 * 全部复用现有组件，配色只取MaterialTheme.colorScheme，跟其他设置页天然一致。
 */

/** 联系邮箱。 */
private const val EMAIL = "dhy_0302@foxmail.com"

/**
 * 作者博客。单击用系统浏览器打开，长按复制。
 * v1.19.54：界面显示名从「个人博客」改为「作者博客」（用户指定）。
 */
private const val BLOG_URL = "https://blog.dinghongyu.eu.org/"

/**
 * 软件官网。与作者博客同一交互：单击系统浏览器打开，长按复制。
 * v1.20.13：放在「应用」分组的 GitHub 行下方。
 */
private const val WEBSITE_URL = "https://autolyrics.dinghongyu.eu.org/"

/**
 * 「检测到更新」弹窗里「前往下载」按钮打开的地址（用户指定）。
 *
 * GitHub 会把 `releases/latest` 302 到最新一版 Release 页面，用户直接看到
 * 最新 APK 列表；检测更新用的也是同一路径的 API。不要改成仓库首页
 * （`R.string.repo_url`）—— 那个页面找不到直接下载入口。
 */
private const val LATEST_RELEASE_URL = "https://github.com/dhy0302/AutoLyrics/releases/latest"

/**
 * 读安装包里的版本号，显示为 `versionName(versionCode)`。
 *
 * 例：`1.12.0(29)`。
 *
 * ## 为什么要带 versionCode
 * [android.content.pm.PackageInfo.versionCode] 是 Android 判断「新版本」的依据
 * （安装时系统靠它决定能否覆盖升级），但它在 UI 上默认不可见——而我们发布时
 * 恰恰是靠它区分每次构建的（tag 形如 `v1.12.0-build29`）。把两者一起显示，
 * 用户报问题时能直接对上包，对我们排查也有用。
 *
 * 不用 BuildConfig.VERSION_NAME：AGP 8 默认不生成 BuildConfig，为了一行版本号
 * 去开 buildConfig 开关不划算——PackageManager 读的是 APK 里真实写入的值，
 * 反而更能反映「你手机上装的是哪一版」。
 */
internal fun resolveAppVersionName(ctx: Context): String = try {
    @Suppress("DEPRECATION")
    val pi = ctx.packageManager.getPackageInfo(ctx.packageName, 0)
    val name = pi.versionName?.takeIf { it.isNotBlank() } ?: tr("未知", "Unknown", "未知")
    // longVersionCode 是 API 28+ 的字段；低版本回退到已废弃的 versionCode。
    val code = try {
        @Suppress("DEPRECATION")
        if (android.os.Build.VERSION.SDK_INT >= 28) pi.longVersionCode.toString()
        else pi.versionCode.toString()
    } catch (_: Throwable) {
        null
    }
    if (code != null) "$name($code)" else name
} catch (_: Throwable) {
    tr("未知", "Unknown", "未知")
}

@Composable
fun AboutPage() {
    val ctx = LocalContext.current
    var showLicenses by rememberSaveable { mutableStateOf(false) }

    // v1.13.6：检测更新。
    //
    // checking 是防连点的闸门：请求期间入口置灰，
    // 否则用户会以为没点上而反复点，多打几次 GitHub 接口。
    var checking by remember { mutableStateOf(false) }
    var dialogResult by remember { mutableStateOf<UpdateResult?>(null) }
    val repoUrl = stringResource(R.string.repo_url)
    val scope = rememberCoroutineScope()

    // 许可页是这一页的下级：自己管一份布尔状态而不是塞进 SettingsPage 枚举，
    // 因为它是**从关于页内部**进去的，不在设置一级目录里，
    // 放进枚举会让主页多出一行「开源许可」入口，和用户要求的层级不符。
    if (showLicenses) {
        OssLicensesPage(onBack = { showLicenses = false })
        return
    }

    Column {
        AboutHeader()
        GroupHeader(tr("应用", "App", "應用程式"))
        SettingCard {
            InfoRow(
                tr("应用版本", "App version", "應用程式版本"),
                resolveAppVersionName(ctx),
                trailing = {
                    Text(
                        text = if (checking) tr("检测中…", "Checking…", "偵測中…") else tr("检测更新", "Check for updates", "偵測更新"),
                        style = MaterialTheme.typography.bodyMedium,
                        color = if (checking) {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        } else {
                            MaterialTheme.colorScheme.primary
                        },
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .clickable(enabled = !checking) {
                                val local = localVersion(ctx)
                                if (local == null) {
                                    dialogResult = UpdateResult.Failed(tr("检测失败，无法读取本机版本", "Check failed: cannot read local version", "偵測失敗，無法讀取本機版本"))
                                    return@clickable
                                }
                                checking = true
                                scope.launch {
                                    val r = checkUpdate(repoUrl, local)
                                    checking = false
                                    dialogResult = r
                                }
                            }
                            .padding(horizontal = 6.dp, vertical = 2.dp),
                    )
                },
            )
            SettingDivider()
            NavigationRow(
                title = "GitHub",
                subtitle = repoUrl,
                icon = R.drawable.ic_about_github,
                onClick = { openUrl(ctx, repoUrl) },
            )
            SettingDivider()
            LinkCopyRow(
                icon = R.drawable.ic_about_website,
                title = tr("软件官网", "Official website", "軟體官網"),
                value = WEBSITE_URL,
                onOpen = { openUrl(ctx, WEBSITE_URL) },
                onLongCopy = {
                    copyToClipboard(ctx, tr("Auto Lyrics 官网", "Auto Lyrics website", "Auto Lyrics 官網"), WEBSITE_URL)
                    Toast.makeText(ctx, tr("已复制官网地址", "Website URL copied", "已複製官網網址"), Toast.LENGTH_SHORT).show()
                },
            )
        }

        // v1.19.54：「交流」分组整体删除（QQ 群 + 交流入口，用户指定），
        // 「作者博客」移到「联系」分组、排在联系邮箱下方。

        GroupHeader(tr("法律", "Legal", "法律"))
        SettingCard {
            NavigationRow(
                title = tr("开源许可", "Open-source licenses", "開源授權"),
                subtitle = "${ossLibs().size + ossReferences().size} 个开源项目",
                icon = R.drawable.ic_about_license,
                onClick = { showLicenses = true },
            )
        }

        // 邮箱单独起一个「联系」分组而不是塞进上面的「法律」——
        // 开源许可属于法律声明，联系邮箱属于联系方式，混在一张卡片里语义是错的。
        // 分组顺序放在「法律」之后，位置上正好落在开源许可的下方。
        GroupHeader(tr("联系", "Contact", "聯絡"))
        SettingCard {
            CopyableRow(
                icon = R.drawable.ic_about_email,
                title = tr("联系邮箱", "Email", "聯絡電子郵件"),
                value = EMAIL,
                onCopy = {
                    copyToClipboard(ctx, "Auto Lyrics 邮箱", EMAIL)
                    Toast.makeText(ctx, tr("已复制邮箱地址", "Email copied", "已複製電子郵件地址"), Toast.LENGTH_SHORT).show()
                },
            )
            SettingDivider()
            // 博客是**链接**，不是可复制文本：单击要打开浏览器。
            // 同时保留长按复制 —— 想粘到别处时不必先打开再复制地址栏。
            // v1.19.54：从「交流」移到邮箱下方，显示名「作者博客」。
            LinkCopyRow(
                icon = R.drawable.ic_about_blog,
                title = tr("作者博客", "Author blog", "作者部落格"),
                value = BLOG_URL,
                onOpen = { openUrl(ctx, BLOG_URL) },
                onLongCopy = {
                    copyToClipboard(ctx, tr("Auto Lyrics 博客", "Auto Lyrics blog", "Auto Lyrics 部落格"), BLOG_URL)
                    Toast.makeText(ctx, tr("已复制博客地址", "Blog URL copied", "已複製部落格網址"), Toast.LENGTH_SHORT).show()
                },
            )
        }

        // v1.19.62：「维护」整组移到「设置 → 高级」页底部
        // （用户指定：与缓存有效期/容量上限这些同类操作放在一起）。

        Spacer(Modifier.height(24.dp))
        AppFooter()
    }

    // 放在 Column 之外：对话框是浮层，不参与页面的纵向排版。
    //
    // 注意这里直接用常量 LATEST_RELEASE_URL，而不是在回调里调 stringResource ——
    // 回调 lambda 不是 @Composable 上下文，在里面调 @Composable 函数编译不过。
    dialogResult?.let { result ->
        UpdateResultDialog(
            result = result,
            onOpenReleases = { openUrl(ctx, LATEST_RELEASE_URL) },
            onDismiss = { dialogResult = null },
        )
    }
}

/**
 * v1.13.6：检测更新的结果对话框。
 *
 * ## 为什么用 M3 的 AlertDialog 而不是 salt-ui 的 BottomSheetDialog
 *
 * salt-ui 2.0.10 的 `dialog` 包里**只有 `BottomSheetDialog`**，没有确认对话框
 * （那是把 aar 解包看类清单确认过的）。而这里要的是「告知一个结果 + 至多两个按钮」，
 * 底部弹窗形态不对。
 *
 * 配色仍然全部走项目的主题 token —— 本项目本来就是 M3 + SaltUI 双层共存
 * （见 `Theme.kt` 的说明：Switch / Slider / AlertDialog 都直接吃 M3 token，
 * 砍掉 M3 会全线崩）。所以视觉上与设置页那些卡片完全一致。
 *
 * 按钮不用 M3 默认样式：那是两坨实心彩色圆角矩形，与设置页的描边风格不搭，
 * 也不符合本项目一贯的「去 AI 味」要求（见 `SecondaryButton` 的注释）。
 */
@Composable
private fun UpdateResultDialog(
    result: UpdateResult,
    onOpenReleases: () -> Unit,
    onDismiss: () -> Unit,
) {
    val message = when (result) {
        UpdateResult.UpToDate -> tr("你的已经是最新版本啦 (＾▽＾) ", "You are on the latest version.", "你的已經是最新版本了 (＾▽＾) ")
        is UpdateResult.Newer ->
            tr("检测到新版本，请前往下载更新(•﹏•)", "A new version is available. Please download it.", "偵測到新版本，請前往下載更新(•﹏•)")
        is UpdateResult.Ahead ->
            tr("貌似你的Auto Lyrics版本已经领先官方发行版本了呢  ⊙ω⊙?", "Your build is ahead of the official release.", "看來你的 Auto Lyrics 版本已經領先官方發行版本了 ⊙ω⊙?")
        is UpdateResult.Failed -> result.reason
    }
    // 只有「有新版」才给下载入口：其余情况没什么可下载的，
    // 给一个无意义的按钮只会让人以为该点。
    val showDownload = result is UpdateResult.Newer

    androidx.compose.material3.AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                tr("检测更新", "Check for updates", "偵測更新"),
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )
        },
        text = {
            Column {
                Text(
                    text = message,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                // 有新版时把官方版本号也报出来，用户好判断要不要升。
                //
                // 这里必须用 when 而不能写 `if (x is A || x is B)`：
                // 两个不同类型的分支用 || 连起来时，Kotlin 不会做智能转换，
                // result 被固定成 Any?，取 remote 就报 unresolved。
                when (val r = result) {
                    is UpdateResult.Newer -> RemoteVersionLine(r.remote)
                    is UpdateResult.Ahead -> RemoteVersionLine(r.remote)
                    else -> Unit
                }
            }
        },
        confirmButton = {
            if (showDownload) {
                DialogButton(tr("前往下载", "Download", "前往下載"), primary = true, onClick = {
                    onOpenReleases()
                    onDismiss()
                })
            } else {
                DialogButton(tr("知道了", "Got it", "知道了"), primary = true, onClick = onDismiss)
            }
        },
        dismissButton = {
            if (showDownload) {
                DialogButton(tr("取消", "Cancel", "取消"), primary = false, onClick = onDismiss)
            }
        },
        containerColor = MaterialTheme.colorScheme.surfaceContainer,
    )
}

/** 对话框里那行小字「当前 1.14.0(49)」。 */
@Composable
private fun RemoteVersionLine(remote: AppVersion) {
    Spacer(Modifier.height(10.dp))
    Text(
        // v1.19.58：插值文案也要双语。这里用「中文拼接 / 英文拼接」二选一，
        // 而不是 tr(...).format：$remote 已经是拼好的 "1.2.3(45)" 字符串，
        // 放进 %s 反而多一层转义。
        text = tr("当前 $remote", "Current $remote", "目前 $remote"),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

/**
 * 对话框里的按钮：描边风格，与设置页那些卡片按钮一致。
 *
 * 不写 `fillMaxWidth`（那是 `SecondaryButton` 给整行卡片用的），
 * 对话框按钮按内容宽度即可。
 *
 * 刻意**不**声明成 `RowScope` 扩展：虽然 `confirmButton` / `dismissButton`
 * 槽的接收者确实是 RowScope，但写扩展会多一层解析负担，
 * 而这里并不需要 Row 的任何能力（不占权重、不用 Arrangement）。
 * 之前就是这么写的，结果 `DialogButton` 整个解析不到、连累三处调用点报错。
 */
@Composable
private fun DialogButton(
    text: String,
    primary: Boolean,
    onClick: () -> Unit,
) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelLarge,
        color = if (primary) {
            MaterialTheme.colorScheme.primary
        } else {
            MaterialTheme.colorScheme.onSurfaceVariant
        },
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .background(
                if (primary) {
                    MaterialTheme.colorScheme.primary.copy(alpha = 0.10f)
                } else {
                    Color.Transparent
                },
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 8.dp),
    )
}

/**
 * 页首：应用图标 + 名称 + 一句话定位。
 *
 * 参考的Android「关于」页都有这块，但系统那张是纯 Material 大标题，插进这个
 * 卡片式列表里会显得突兀；所以压缩成 56dp 图标 + 标题 + 副标题的紧凑版，
 * 高度只占四行，不挤压下面真正的内容。
 */
@Composable
private fun AboutHeader() {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 20.dp, bottom = 4.dp),
    ) {
        Box(
            Modifier
                .size(56.dp)
                .clip(RoundedCornerShape(16.dp)),
            contentAlignment = Alignment.Center,
        ) {
            // 必须用 Image 而不是 Icon：Icon 默认把 painter 染成
            // LocalContentColor（这里就是 onSurface 黑），彩色 PNG 会变成
            // 一整块纯黑方块 —— 用户反馈的那个黑色方块就是它。
            Image(
                painter = painterResource(R.mipmap.ic_launcher_app),
                contentDescription = null,
                modifier = Modifier.size(48.dp),
            )
        }
        Spacer(Modifier.height(10.dp))
        Text(
            text = stringResource(R.string.app_name),
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Medium,
            color = MaterialTheme.colorScheme.onSurface,
        )
        // v1.12.5：删掉名称下面那行「自动滚动 · 逐字歌词 · 桌面悬浮窗」。
        // 这三项在页面上方「功能」分组里已经列过一遍，重复了。
        // 连同它上方的 Spacer 一起去掉，避免留下 3dp 的空隙让标题显得偏下。
    }
}

/**
 * 链接行：单击打开、长按复制。
 *
 * 为什么不用 [NavigationRow]：那个组件只有单击，而这里需要两段手势。
 * `combinedClickable` 同时提供 onClick / onLongClick，且保留水波纹；
 * 用 `pointerInput + detectTapGestures` 虽然不用实验 API，但没有点击反馈。
 *
 * 右端写「打开」而不是「›」：明确告诉用户单击会发生跳转，
 * 长按复制是补充动作（成功后 Toast 会确认，不必在界面上预先说明）。
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun LinkCopyRow(
    icon: Int,
    title: String,
    value: String,
    onOpen: () -> Unit,
    onLongCopy: () -> Unit,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .combinedClickable(onClick = onOpen, onLongClick = onLongCopy)
            .padding(horizontal = 16.dp, vertical = 15.dp),
    ) {
        Box(
            Modifier
                .size(34.dp)
                .clip(RoundedCornerShape(11.dp))
                .background(MaterialTheme.colorScheme.surfaceContainerHighest),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                painter = painterResource(icon),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(18.dp),
            )
        }
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Spacer(Modifier.height(2.dp))
            Text(
                text = value,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Spacer(Modifier.width(10.dp))
        Text(
            text = tr("打开", "Open", "開啟"),
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.primary,
        )
    }
}

/**
 * 可复制行：左图标 + 标题 + 值，右端一枚「复制」。
 *
 * 单独写而不用 [NavigationRow]：那个组件右侧固定带「›」，
 * 暗示「点进去还有一层」；而这两个条目（QQ 群、邮箱）是**原地复制**，
 * 不跳转，带箭头会误导。所以右端换成动作提示，点击后立刻 Toast 反馈。
 *
 * 抽成通用组件而不是复制两份：QQ 群和邮箱的交互完全一致，
 * 两份样式日后必然分叉（改了一处忘了另一处，就是那种最难查的不一致）。
 */
@Composable
private fun CopyableRow(
    icon: Int,
    title: String,
    value: String,
    onCopy: () -> Unit,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onCopy)
            .padding(horizontal = 16.dp, vertical = 15.dp),
    ) {
        Box(
            Modifier
                .size(34.dp)
                .clip(RoundedCornerShape(11.dp))
                .background(MaterialTheme.colorScheme.surfaceContainerHighest),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                painter = painterResource(icon),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(18.dp),
            )
        }
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Spacer(Modifier.height(2.dp))
            Text(
                text = value,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Spacer(Modifier.width(10.dp))
        Text(
            text = tr("复制", "Copy", "複製"),
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.primary,
        )
    }
}

/**
 * 开源许可列表。
 *
 * 每条都可点击跳到该项目的仓库——只列名字等于让用户自己去搜，
 * 那这份清单就没起到「署名」的作用。
 */
@Composable
fun OssLicensesPage(onBack: () -> Unit) {
    val ctx = LocalContext.current
    val libs = ossLibs()
    // 与上方「应用版本」用同一个来源，避免两处显示不一致。
    // 此前这里硬编码版本号，每次发版都要记得同步改，漏一次就会自相矛盾。
    val selfVersion = resolveAppVersionName(ctx)
    val repoUrl = stringResource(R.string.repo_url)

    Column {
        BackHeader(tr("开源许可", "Open-source licenses", "開源授權"), onBack)
        GroupHeader(tr("本应用", "This app", "本應用程式"))
        SettingCard {
            OssRow(
                lib = OssLib(
                    name = "Auto Lyrics",
                    artifact = "AutoLyrics",
                    version = "v$selfVersion",
                    license = "GNU General Public License v3.0",
                    url = repoUrl,
                    usage = tr("本应用自身采用的协议，同样是 GPL v3", "License used by this app itself — also GPL v3", "本應用程式採用的授權，同樣是 GPL v3"),
                ),
                onClick = { openUrl(ctx, repoUrl) },
            )
        }
        GroupHeader(tr("本应用使用了以下开源项目", "Open-source libraries used", "本應用程式使用了以下開源專案"))
        SettingCard {
            libs.forEachIndexed { index, lib ->
                if (index > 0) SettingDivider()
                OssRow(lib = lib, onClick = { openUrl(ctx, lib.url) })
            }
        }

        // v1.18.11：新增参考项目分组。
        //
        // 此前这三个项目只写在源码头部注释与 README 里，装App 的用户在
        // 这里看不到 —— 而其中两个是 GPL-3.0。GPL-3.0 §5(d) 要求保留
        // 版权标注与声明，只藏在源码注释里对最终用户不构成署名。
        //
        // 不用另一个 GroupHeader 之外的新组件，是因为它和上面那组结构
        // 完全一致，多包一层反而让两组的视觉层级产生无谓差异。
        val refs = ossReferences()
        GroupHeader(tr("歌词解析流程参考了以下开源项目", "Reference projects for lyric parsing", "歌詞解析流程參考了以下開源專案"))
        SettingCard {
            refs.forEachIndexed { index, lib ->
                if (index > 0) SettingDivider()
                OssRow(lib = lib, onClick = { openUrl(ctx, lib.url) })
            }
        }
        HintText(
            tr("上述参考仅用于理解协议与格式，各解析器均为本应用独立实现。", "References were used only to understand protocols and formats; every parser here is an independent implementation. ", "上述參考僅用於理解協定與格式，各解析器皆為本應用程式獨立實作。") +
                tr("各库完整许可证文本均在其仓库内：", "Full license texts live in each repository: ", "各程式庫完整授權條文皆在其儲存庫中：") +
                tr("依赖库多为 Apache License 2.0，参考项目含 GPL-3.0 与 Apache-2.0；", "dependencies are mostly Apache-2.0; reference projects include GPL-3.0 and Apache-2.0. ", "相依程式庫多為 Apache License 2.0，參考專案含 GPL-3.0 與 Apache-2.0；") +
                tr("本应用自身遵循 GPL-3.0，两者互相独立。", "This app itself is GPL-3.0; the two are independent.", "本應用程式遵循 GPL-3.0，兩者互相獨立。")
        )
    }
}

/** 许可列表的一行：名称 / 版本·许可证 / 用途。 */
@Composable
private fun OssRow(lib: OssLib, onClick: () -> Unit) {
    Column(
        Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 13.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = lib.name,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.weight(1f),
            )
            // 参考项目没有「本项目用的版本」这回事，版本号传 null。
            // 这里不占位也不留空Spacer，否则右侧会莫名多出一段空白，
            // 看起来像是版本号被漏掉了。
            lib.version?.let { v ->
                Spacer(Modifier.width(8.dp))
                Text(
                    text = v,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
        }
        Spacer(Modifier.height(2.dp))
        Text(
            text = lib.license,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(2.dp))
        Text(
            text = lib.displayUsage,
            style = MaterialTheme.typography.bodySmall,
            fontSize = 11.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.75f),
        )
    }
}

/** 子页返回行。只在「关于」内部使用（许可页不属于设置一级目录）。 */
@Composable
private fun BackHeader(title: String, onBack: () -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onBack)
            .padding(start = 4.dp, top = 12.dp, bottom = 4.dp),
    ) {
        Icon(
            painter = painterResource(R.drawable.ic_back),
            contentDescription = tr("返回", "Back", "返回"),
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(22.dp),
        )
        Spacer(Modifier.width(6.dp))
        Text(
            text = title,
            style = MaterialTheme.typography.titleLarge,
            color = MaterialTheme.colorScheme.primary,
        )
    }
}

/**
 * v1.19.54：维护板块（原在「取词引擎」页，整组搬到这里）。
 *
 * 内容：
 *  - 清理全部缓存（歌词 JSON + 封面 + Coil 临时文件），显示当前占用体积；
 *  - 清除缓存并重新获取当前歌词（只绕过缓存，不清磁盘）；
 *  - 删除自定义字体（仅当用户装过字体时出现，按钮里标注字体名）。
 *
 * 为什么搬到关于页：缓存和自定义字体都是「应用级资产」，不属于
 * 「精度 / 偏移 / 缓存」这类引擎参数；用户找「清缓存」时也更可能去关于。
 */
@Composable
/**
 * 维护板块（清缓存 / 重取歌词 / 删字体）。
 *
 * @param onCacheCleared 「清理全部缓存」**成功完成后**回调（v1.19.79 新增）。
 *   设置页用它刷新自己的缓存统计 —— 修复前 `AdvancedPage` 的注释写着
 *   「由 MaintenanceSection 回调」，但这个函数**没有任何参数**，那句注释是假的，
 *   于是清理完页面仍显示旧的文件数与占用。
 *
 *   只在真正清理完成（`CacheCleaner.clear` 返回、且没有抛异常）后调用，
 *   失败时不假装成功（任务书 P1-C 第 4 条）。
 */
internal fun MaintenanceSection(onCacheCleared: () -> Unit = {}) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var cacheBytes by remember { mutableStateOf(-1L) }
    var clearing by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        cacheBytes = withContext(Dispatchers.IO) { CacheCleaner.sizeBytes(ctx) }
    }

    GroupHeader(tr("维护", "Maintenance", "維護"))
    SettingCard {
        // 真正的「清缓存」：歌词 JSON + 封面 + Coil 临时文件。
        SecondaryButton(
            if (clearing) tr("正在清理…", "Cleaning…", "正在清理…")
            else tr("清理全部缓存", "Clear all caches", "清理全部快取") + if (cacheBytes >= 0) "（${CacheCleaner.format(cacheBytes)}）" else "（计算中…）"
        ) {
            if (clearing) return@SecondaryButton
            clearing = true
            scope.launch {
                val freed = withContext(Dispatchers.IO) { CacheCleaner.clear(ctx) }
                cacheBytes = withContext(Dispatchers.IO) { CacheCleaner.sizeBytes(ctx) }
                clearing = false
                Toast.makeText(
                    ctx,
                    tr(
                        "已清理 ${CacheCleaner.format(freed)}",
                        "Cleared ${CacheCleaner.format(freed)}", "已清理 ${CacheCleaner.format(freed)}",
                    ),
                    Toast.LENGTH_SHORT,
                ).show()
                // ⭐ 只在这里（清理确实完成后）通知外部刷新统计。
                // `CacheCleaner.clear` 内部全部步骤都是 runCatching，
                // 到这行说明清理流程已经走完；页面统计随之重取真实磁盘状态。
                onCacheCleared()
                LyricEngine.refresh(force = true)
            }
        }
        SettingDivider()
        // 只重新联网取当前这首，不动其他缓存。
        SecondaryButton(tr("清除缓存并重新获取当前歌词", "Clear cache and refetch current lyrics", "清除快取並重新取得目前歌詞")) {
            LyricEngine.refresh(force = true)
        }
        // v1.19.180：自定义字体的删除已统一到「设置 → 外观 → 文字与语言」。
        //
        // ## 为什么从维护区搬走
        //
        // 这里是"清缓存"的地盘，用户找字体管理不会想到来这。而新的字体页
        // 有完整的列表（多字体、逐个删除、恢复默认），字体的增删应当都在
        // 同一处完成 —— 两处并存只会让人怀疑"删了这个，那个还在不在"。
    }
    HintText(
        tr("「清理全部缓存」会删除歌词与封面缓存，不影响设置；", "Clear all caches removes lyric and cover caches without touching settings; ", "「清理全部快取」會刪除歌詞與封面快取，不影響設定；") +
            tr("「重新获取当前歌词」只绕过缓存重取这一首。", "Refetch only bypasses the cache for the current song.", "「重新取得目前歌詞」只略過快取重新取得這一首。")
    )
}

/** 页脚：版权 + 再次点明开源。 */
@Composable
private fun AppFooter() {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 24.dp),
    ) {
        Text(
            text = "Auto Lyrics",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f),
        )
        Spacer(Modifier.height(2.dp))
        Text(
            text = tr("基于 GNU GPL v3 开源", "Open source under GNU GPL v3", "以 GNU GPL v3 開源"),
            style = MaterialTheme.typography.bodySmall,
            // v1.21.2：0.45 → 0.75。
            //
            // 0.45 在夜间模式下几乎看不清（onSurfaceVariant 本身已经是次要色，
            // 再乘 0.45 后与背景的对比度不足）。这是**版权说明**，
            // 属于用户会主动去读的合法信息，不该低到不可读。
            // 0.75 仍明显弱于正文，保持层级差别。
            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.75f),
        )
    }
}

/**
 * 用系统浏览器打开链接。
 *
 * 设备上可能压根没有能处理 https 的 Activity（某些定制 ROM 的极简模式），
 * 那种情况下静默失败比崩掉好，所以 catch 住并给一句提示。
 */
private fun openUrl(ctx: Context, url: String) {
    try {
        ctx.startActivity(
            Intent(Intent.ACTION_VIEW, Uri.parse(url))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
    } catch (_: ActivityNotFoundException) {
        Toast.makeText(ctx, tr("没有可用的浏览器", "No browser available", "沒有可用的瀏覽器"), Toast.LENGTH_SHORT).show()
    }
}

/** 写系统剪贴板。 */
private fun copyToClipboard(ctx: Context, label: String, text: String) {
    try {
        val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        cm?.setPrimaryClip(ClipData.newPlainText(label, text))
    } catch (_: Throwable) {
        // 少数 ROM 上剪贴板服务不可用，Toast 已经提示过复制意图了，静默即可
    }
}
