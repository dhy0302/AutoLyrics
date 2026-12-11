#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""把 Kotlin 源里的中文字面量包成 tr("中文", "English")。

用法：python scripts/i18n_wrap.py [--dry]
- 只处理 ui/ 与 i18n 之外的**已知文件清单**（避免误伤协议字面量、歌词格式标记）。
- 已有 tr(...) 包裹的跳过。
- 未在词典里的字符串原样保留（并在输出里列出来，供人工补译）。
"""
import os
import re
import sys

BASE = os.path.join(os.path.dirname(os.path.abspath(__file__)), '..', 'AutoLyrics', 'app', 'src', 'main', 'java', 'org', 'eu', 'dinghongyu', 'autolyrics')

# 需要处理的文件（界面文案集中在这里）
FILES = [
    'ui/screen/SettingsPages.kt',
    'ui/screen/SettingsScreen.kt',
    'ui/screen/AboutPage.kt',
    'ui/screen/AppearancePage.kt',
    'ui/screen/DebugScreen.kt',
    'ui/screen/ArtistAliasesPage.kt',
    'ui/screen/SettingComponents.kt',
    'ui/screen/HomeScreen.kt',
    'ui/components/PlayerBar.kt',
    'ui/components/ColorWheel.kt',
    'ui/components/LyricText.kt',
    'ui/overlay/OverlayContent.kt',
    'ui/notify/NotifyLyrics.kt',
    'ui/overlay/OverlayActionReceiver.kt',
    'ui/MainActivity.kt',
    'data/PlayerTheme.kt',
]

DRY = '--dry' in sys.argv

# 中文 → 英文词典。键必须是**完整**的中文字面量（不含引号）。
D = {
    # ---- 通用 ----
    '未知': 'Unknown',
    '返回': 'Back',
    '取消': 'Cancel',
    '确定': 'OK',
    '知道了': 'Got it',
    '复制': 'Copy',
    '打开': 'Open',
    '删除': 'Delete',
    '保存': 'Save',
    '添加': 'Add',
    '重置': 'Reset',
    '已开启': 'On',
    '已关闭': 'Off',
    '开': 'On',
    '关': 'Off',
    '计算中…': 'Calculating…',
    '正在清理…': 'Cleaning…',
    '检测中…': 'Checking…',

    # ---- 设置页 ----
    '设置': 'Settings',
    '应用': 'App',
    '应用版本': 'App version',
    '检测更新': 'Check for updates',
    '检测失败，无法读取本机版本': 'Check failed: cannot read local version',
    '你的已经是最新版本啦 (＾▽＾) ': 'You are on the latest version.',
    '检测到新版本，请前往下载更新(•﹏•)': 'A new version is available. Please download it.',
    '貌似你的Auto Lyrics版本已经领先官方发行版本了呢  ⊙ω⊙?': 'Your build is ahead of the official release.',
    '前往下载': 'Download',
    '当前 %s': 'Current %s',
    '法律': 'Legal',
    '联系': 'Contact',
    '联系邮箱': 'Email',
    '作者博客': 'Author blog',
    '开源许可': 'Open-source licenses',
    '%d 个开源项目': '%d open-source projects',
    '本应用': 'This app',
    '本应用使用了以下开源项目': 'Open-source libraries used',
    '歌词解析流程参考了以下开源项目': 'Reference projects for lyric parsing',
    '上述参考仅用于理解协议与格式，各解析器均为本应用独立实现。各库完整许可证文本均在其仓库内：依赖库多为 Apache License 2.0，参考项目含 GPL-3.0 与 Apache-2.0；本应用自身遵循 GPL-3.0，两者互相独立。':
        'References were used only to understand protocols and formats; all parsers are independent implementations. Full license texts live in each repository. Dependencies are mostly Apache-2.0; reference projects include GPL-3.0 and Apache-2.0. This app itself is GPL-3.0.',
    '基于 GNU GPL v3 开源': 'Open source under GNU GPL v3',
    '没有可用的浏览器': 'No browser available',
    '已复制邮箱地址': 'Email copied',
    '已复制博客地址': 'Blog URL copied',
    '维护': 'Maintenance',
    '清理全部缓存': 'Clear all caches',
    '清除缓存并重新获取当前歌词': 'Clear cache and refetch current lyrics',
    '已清理 %s': 'Cleared %s',
    '「清理全部缓存」会删除歌词与封面缓存，不影响设置；「重新获取当前歌词」只绕过缓存重取这一首。':
        '"Clear all caches" removes lyric and cover caches without touching settings; "Refetch" only bypasses the cache for the current song.',
    '删除字体后界面立即恢复默认字体，原字体文件不受影响。':
        'Deleting the font restores the default immediately; your original font file is untouched.',
    '已删除字体，界面已恢复默认字体': 'Font deleted; reverted to the default font',

    # ---- 一级目录 ----
    '外观': 'Appearance',
    '歌词页': 'Lyrics page',
    '桌面悬浮窗': 'Desktop overlay',
    '歌词源': 'Lyric sources',
    '监听范围': 'App scope',
    '歌手别名': 'Artist aliases',
    '取词引擎': 'Lyric engine',
    '关于': 'About',

    # ---- 外观页 ----
    '明暗': 'Appearance mode',
    '跟随系统': 'Follow system',
    '由系统的深色模式开关决定；关闭后可手动选择白天或夜间':
        'Driven by the system dark mode; turn off to pick light or dark manually',
    '夜间模式': 'Dark mode',
    '当前跟随系统，手动切换会自动关闭跟随': 'Following system; toggling disables follow',
    '墨黑底 + 象牙白字': 'Ink-black background with ivory text',
    'OLED 纯黑': 'OLED true black',
    '夜间背景用纯黑替代深灰；OLED 屏幕上黑色像素不发光，更省电':
        'Pure black instead of dark grey; unlit pixels save power on OLED',
    '界面风格': 'Interface style',
    '字体': 'Font',
    '自定义字体': 'Custom font',
    '正在应用…': 'Applying…',
    '选择本地的 ttf / otf 字体文件，替换应用内全部文字（含歌词与桌面悬浮窗）':
        'Pick a local ttf / otf file to replace all text (lyrics and overlay included)',
    '更换字体': 'Change font',
    '选择字体文件': 'Choose font file',
    '已应用字体：%s': 'Font applied: %s',
    '字体文件无法识别，请选择 ttf 或 otf': 'Unrecognized font file; choose a ttf or otf',
    '语言': 'Language',
    '强调色': 'Accent color',
    '动态取色（Material You）': 'Dynamic color (Material You)',
    '强调色与表面色跟随系统壁纸自动生成': 'Accent and surface colors derive from your wallpaper',
    '正在跟随壁纸取色；关闭上面的开关后可自选强调色':
        'Following your wallpaper; turn the switch off to pick an accent',
    '当前使用内置强调色（钢蓝）': 'Using the built-in accent (steel blue)',
    '系统': 'System',
    '预测性返回手势': 'Predictive back gesture',
    '返回时预览目标页面并跟随手指；关闭则立即返回':
        'Preview the destination while swiping back; turn off to return instantly',
    '显示方式': 'Display',
    '桌面悬浮窗歌词': 'Desktop overlay lyrics',
    '在所有应用上方浮一层歌词，可拖动': 'Float lyrics above any app; draggable',
    '关闭后桌面不再浮动歌词；通知栏仍会显示当前歌曲名（不含歌词）。':
        'When off, no floating lyrics; the notification still shows the track name.',
    '详细设置': 'Details',
    '歌词居中显示': 'Center lyrics',
    '每行歌词水平居中；默认居左（与 Salt / Apple Music 一致）':
        'Center each line; off means left-aligned like Salt / Apple Music',
    '主题、字色、字号、译文、背景': 'Theme, color, size, translation, background',
    '字号、行数、颜色、锁定与隐藏': 'Size, lines, color, lock and hide',
    '风格、强调色、显示方式': 'Style, accent, display',
    '颜色、字号、逐字、背景': 'Color, size, word-by-word, background',
    '字号、行数、颜色、行为': 'Size, lines, color, behavior',
    '启用顺序与回退': 'Priority and fallback',
    '不监听的应用': 'Apps excluded',
    '各平台歌手名写法不一': 'Names differ across platforms',
    '精度、偏移、缓存': 'Precision, offset, cache',
    '版本、仓库、许可': 'Version, repo, licenses',
    '简体中文': '简体中文',
    'Miuix 风格': 'Miuix style',

    # ---- 歌词页设置 ----
    '主题与颜色': 'Theme & colors',
    '歌词页主题': 'Lyrics page theme',
    '默认跟随全局白天/夜间切换；歌词颜色按背景自动求解（Salt 同款半透明字色）':
        'Follows the global light/dark switch; lyric color is solved from the background (Salt-style translucent text)',
    '歌词字号': 'Lyric text size',
    '歌词颜色': 'Lyric color',
    '默认按背景自动取色（Salt 同款半透明字色，每首歌随封面变化）。在这里改色会固定成你选的颜色。':
        'Auto-picked from the background (Salt-style translucent text, varies per cover). Picking a color fixes it.',
    '恢复自动取色': 'Restore auto color',
    '保持屏幕常亮': 'Keep screen on',
    '停留在歌词页时不自动熄屏；离开歌词页自动恢复系统设置':
        'Keep the screen awake on the lyrics page; restored when leaving',
    '精简模式': 'Minimal mode',
    '隐藏封面、歌名与进度条，只留歌词（也可直接点封面切换）':
        'Hide cover, title and progress; lyrics only (tap the cover to toggle)',
    '歌词内容': 'Lyric content',
    '逐字染色': 'Word-by-word coloring',
    '拿到逐字歌词时按字擦亮；关闭则整行高亮':
        'Light up word by word when available; off highlights whole lines',
    '显示译文': 'Show translation',
    '在原文下方以小字显示翻译行': 'Show the translation in small text under each line',
    '在歌词页时隐藏悬浮窗': 'Hide overlay on the lyrics page',
    '普通与精简模式都算：看歌词时桌面不再飘同一份内容，离开后自动回来':
        'Both normal and minimal modes; the overlay returns when you leave',
    '背景': 'Background',
    '流动背景': 'Flowing background',
    '以封面驱动的 Salt 式流光（三层旋转 + 模糊合成）；关闭则为静态磨砂封面':
        'Cover-driven Salt-style flowing light (three rotating layers, blurred); off uses a static blurred cover',
    '暂停时冻结背景动画': 'Freeze background while paused',
    '暂停约 2 秒后停止背景运算以省电；切歌间隙不会误冻':
        'Stops rendering about 2s after pausing to save power; song gaps are not frozen',
    '当前生效': 'Currently effective',
    '已唱 / 逐字擦亮色': 'Sung / word-by-word color',
    '未唱部分': 'Unsung part',

    # ---- 悬浮窗设置 ----
    '文字': 'Text',
    '字号': 'Text size',
    '字体颜色': 'Text color',
    '显示内容': 'Content',
    '仅当前句': 'Current line only',
    '当前句 + 下一句': 'Current + next line',
    '悬浮窗空间小，默认关闭（与歌词页独立）':
        'Off by default since the overlay is small (independent of the lyrics page)',
    '开启后按字擦亮；关闭则整行高亮（与歌词页独立）':
        'Light up word by word when on; whole lines when off (independent of the lyrics page)',
    '行为': 'Behavior',
    '锁定位置': 'Lock position',
    '锁定后只显示歌词、不可拖动、点击穿透；可在通知栏或此处解锁':
        'Lyrics only, no dragging, taps pass through; unlock from the notification or here',
    '透明背景': 'Transparent background',
    '不渲染底框，纯文字叠加在任意画面上；悬浮窗标题行也能切':
        'No background panel; text only over any app (also toggleable in the overlay title bar)',
    '暂停时自动隐藏': 'Auto-hide when paused',
    '歌曲暂停或停止时收起悬浮窗': 'Collapse the overlay when playback pauses or stops',

    # ---- 歌词源 ----
    '启用与顺序': 'Enabled & order',
    '手动搜索': 'Manual search',
    '搜索': 'Search',
    '搜索中…': 'Searching…',
    '没有结果': 'No results',
    '上次自动取词过程': 'Last automatic fetch',
    '展开': 'Expand',
    '收起': 'Collapse',
    '全部启用': 'All enabled',
    '全部禁用': 'All disabled',

    # ---- 监听范围 ----
    '不监听的应用': 'Apps excluded',
    '已屏蔽 %d 个': '%d blocked',
    '全部监听': 'All apps',
    '搜索应用': 'Search apps',
    '没有应用': 'No apps',

    # ---- 引擎 ----
    '时间精度': 'Time precision',
    '时间校准': 'Time calibration',
    '全局偏移': 'Global offset',
    '歌词比歌曲快/慢时用它微调。正数=歌词延后出现。':
        'Fine-tune if lyrics run ahead or behind. Positive delays the lyrics.',
    '清理缓存、删除自定义字体等维护操作已移到「关于」页。':
        'Cache clearing and font removal moved to the About page.',

    # ---- 顶栏/按钮 ----
    '上一句': 'Previous line',
    '下一句': 'Next line',
    '极简': 'Minimal',
    '未在播放': 'Not playing',
    '没有正在播放的歌曲': 'Nothing is playing',
    '先授予「通知读取」权限，才能抓取播放信息':
        'Grant notification access first to read playback info',
    '正在获取歌词…': 'Fetching lyrics…',
    '没找到歌词，去「歌词源」页可手动排查':
        'No lyrics found; check the Lyric sources page',
    '取词出错，去「歌词源」页看回退日志':
        'Fetch failed; see the fallback log on the Lyric sources page',
    '纯音乐，请欣赏': 'Instrumental',


    # ---- 补充：播放器主题 / 悬浮窗 / 歌词源 ----
    '深色流光': 'Dark flowing',
    '浅色流光': 'Light flowing',
    '跟随全局': 'Follow global',
    '封面被压暗，歌词按背景取白色系': 'Cover darkened; light lyrics solved from the background',
    '封面被提亮成亮底，歌词按背景取深色系': 'Cover brightened; dark lyrics solved from the background',
    '白天模式用浅色流光，夜间模式用深色流光': 'Light flowing in day mode, dark flowing at night',
    '始终压暗封面，用浅色歌词': 'Always darken the cover and use light lyrics',
    '始终提亮封面，用深色歌词': 'Always brighten the cover and use dark lyrics',
    '✨深色流光✨…': 'Dark flowing…',
    '🍉浅色流光（2021 💕 夏日留念）': 'Light flowing',
    '未找到歌词': 'No lyrics',
    '等待播放…': 'Waiting for playback…',
    '逐字': 'Word',
    '整行': 'Line',
    '颜色': 'Color',
    '透明': 'Clear',
    '锁定': 'Lock',
    '解锁': 'Unlock',
    '全部启用': 'Enable all',
    '全部重试': 'Retry all',
    '重新搜索': 'Search again',
    '手动搜索歌词': 'Search lyrics manually',
    '歌手': 'Artist',
    '歌名': 'Title',
    '选择': 'Select',
    '已选择': 'Selected',
    '启用': 'Enable',
    '停用': 'Disable',
    '上移': 'Move up',
    '下移': 'Move down',
    '添加别名': 'Add alias',
    '别名': 'Alias',
    '原歌手名': 'Original artist',
    '其他写法': 'Other spellings',
    '无匹配': 'No match',
    '精度': 'Precision',
    '毫秒级': 'Millisecond',
    '行级': 'Line',
    '自动': 'Auto',

    # ---- 通知 ----
    '播放信息': 'Now playing',
    '显示当前正在播放的歌曲，并提供桌面歌词开关':
        'Shows the current track and provides the overlay toggle',
    'AutoLyrics 运行中': 'AutoLyrics running',
    '开启桌面歌词': 'Enable overlay',
    '关闭桌面歌词': 'Disable overlay',
    '锁定桌面歌词': 'Lock overlay',
    '解锁桌面歌词': 'Unlock overlay',
    '已锁定桌面歌词': 'Overlay locked',
    '已解锁桌面歌词': 'Overlay unlocked',
}

# 需要 tr() 的 import
IMPORT_LINE = 'import org.eu.dinghongyu.autolyrics.i18n.tr'

STR = re.compile(r'"(?:[^"\\]|\\.)*"')

def translate(src: str, path: str):
    out = []
    i = 0
    changed = 0
    untranslated = []
    for m in STR.finditer(src):
        lit = m.group(0)
        body = lit[1:-1]
        # 纯 ASCII / 无中文 → 跳过
        if not re.search(r'[\u4e00-\u9fff]', body):
            continue
        # 已经在 tr( 里 → 跳过
        before = src[:m.start()].rstrip()
        if before.endswith('tr(') or before.endswith(', '):
            prev_chunk = src[max(0, m.start() - 12):m.start()]
            if 'tr(' in prev_chunk:
                continue
        # 含模板变量 ${...} 的，判断是否有精确词典条目；否则不动（人工处理）
        if '${' in body:
            if body not in D:
                untranslated.append(body)
                continue
        if body not in D:
            untranslated.append(body)
            continue
        en = D[body]
        if en == body:
            continue
        out.append((m.start(), m.end(), f'tr({lit}, "{en}")'))
        changed += 1
    # 从后往前替换，避免偏移错乱
    res = src
    for start, end, rep in reversed(out):
        res = res[:start] + rep + res[end:]
    return res, changed, untranslated

total = 0
all_missing = []
for rel in FILES:
    p = os.path.join(BASE, rel)
    if not os.path.exists(p):
        print('MISSING FILE', rel)
        continue
    src = open(p, encoding='utf-8', newline='').read()
    res, n, missing = translate(src, rel)
    if n and IMPORT_LINE not in res:
        # 插到 package 行之后（不能找 "\nimport "：PlayerTheme.kt 没有其它
        # import，find 返回 -1 会把 import 插到文件最顶部、package 之前，
        # 那样整份文件语法全错 —— v1.19.54 首次 CI 就是这么挂的）。
        m = re.search(r'^package .*$', res, re.M)
        at = m.end() if m else 0
        res = res[:at] + '\n\n' + IMPORT_LINE + res[at:]
    if un := [m for m in missing]:
        all_missing.append((rel, un))
    print(f'{rel}: {n} wrapped')
    total += n
    if n and not DRY:
        open(p, 'w', encoding='utf-8', newline='').write(res)

print('---')
print('total wrapped:', total)
if all_missing:
    print('still untranslated (manual):')
    for rel, ms in all_missing:
        for m in ms:
            print(' ', rel, '|', m[:80])