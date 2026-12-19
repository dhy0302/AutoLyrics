#!/usr/bin/env sh
# ---------------------------------------------------------------------------
# 在 CI 模拟器上跑 Instrumentation 测试。
#
# ## 为什么这是一个独立脚本，而不是写在 workflow 的 script: 里
#
# `reactivecircus/android-emulator-runner` 会把 `script` 的**每一行**
# 单独交给 `/usr/bin/sh -c` 执行。也就是说：
#
#   · 不支持跨行续行（行尾 `\`）—— 报 "end of file unexpected"
#   · 变量不跨行（每行是独立进程）
#   · `if` / `while` 这类跨行结构全部失效
#   · 单独一行的 `set -e` 对下一行不起作用
#
# 实测踩到过（v1.19.174）：
#   [command]/usr/bin/sh -c XML=$(find ... \
#   /usr/bin/sh: 1: Syntax error: end of file unexpected (expecting ")")
#
# 放进独立 .sh 就绕开了，而且能在本地用 dash 实测。
#
# ## 这个脚本要解决什么（2026-12-19 的完整调查）
#
# 症状：`connectedDebugAndroidTest` 报 BUILD SUCCESSFUL，但产物是
# `tests="0"`、`test-result.pb` 只有 156 字节（正常 16.7KB / 49 个 suite）、
# **一个 logcat 文件都没生成**。同一个任务正常要跑 17.6 秒，出问题时只有 2~3 秒。
#
# 一路查下来的两层原因：
#
# 1. `connectedDebugAndroidTest` 有时**完全不执行安装**就宣告成功。
#    日志里 `packageDebugAndroidTest` 之后直接就是它，中间没有任何 install 任务。
#    UTP 于是在设备上找不到 instrumentation —— 这就是 "0 条"。
#
# 2. 更麻烦的一层：显式 `installDebugAndroidTest` 之后，
#    `pm list instrumentation` 明确列出了我们的 runner，
#    但 11 秒后 `am instrument` 却报
#    `Unable to find instrumentation info`。
#    中间隔着的正是那次 `connectedDebugAndroidTest` —— 它把包弄没了。
#
# 结论：**不要指望这条路能稳定装好再跑**。
# 所以本脚本的主路径是「自己 adb install + am instrument」，
# UTP 只作为快速路径先试一次；它给出的条数为 0 就直接改走直接通道。
#
# ## 判据（必须能区分四种"没跑成"）
#
#   a. 测试 APK 没装上          → INSTRUMENTATION_FAILED
#   b. 进程崩溃 / 没跑完        → 无 INSTRUMENTATION_CODE
#   c. 逐条失败                 → STATUS_CODE -1 / -2
#   d. 一条都没启动             → 无 STATUS_CODE: 1
#
# 真实失败绝不能被兜底吞掉：每一种都单独报错并 exit 1。
#
# ## POSIX 约束
#
# CI 上由 dash 执行（GitHub Ubuntu 的 /usr/bin/sh）。
# 禁用：数组、`[[ ]]`、`${PIPESTATUS[@]}`、`<<<`、`local -n`。
# 已用 dash 在本地验证成功路径与全部失败路径。
# ---------------------------------------------------------------------------
set -eu

RESULT_DIR=app/build/outputs/androidTest-results/connected
AM_LOG=app/build/androidtest-am-instrument.txt
GRADLE_LOG=app/build/androidtest-gradle.txt
INSTALL_LOG=app/build/androidtest-install.txt
TEST_PKG=org.eu.dinghongyu.autolyrics.test
RUNNER=$TEST_PKG/androidx.test.runner.AndroidJUnitRunner

mkdir -p "$RESULT_DIR" app/build

echo "模拟器已就绪，确认设备在线…"
adb devices
adb wait-for-device

# 跑之前先留现场：这是"测试 APK 到底装上没"的唯一直接证据。
echo "=== 已安装 instrumentation（跑测试前）==="
adb shell pm list instrumentation || true

# ===========================================================================
# 第一步：先让 UTP 试一次（正常路径，能产出 49 条完整报告）
# ===========================================================================
echo "运行 connectedDebugAndroidTest…"
RC=0
# 全量落文件再整份 cat：既保住完整现场，又能在失败时按关键字判断原因。
# 不用 `| tee`：dash 没有 PIPESTATUS，拿不到 gradle 自己的退出码。
./gradlew connectedDebugAndroidTest --no-daemon --stacktrace > "$GRADLE_LOG" 2>&1 || RC=$?
cat "$GRADLE_LOG"

# gradle 失败且是安装/编译类问题时，直接失败 —— 不能靠后面的通道掩盖。
if [ "$RC" -ne 0 ]; then
  echo "connectedDebugAndroidTest 退出码 $RC，检查失败原因…"
  for kw in 'INSTALL_FAILED' 'INSTALL_PARSE_FAILED' 'Unable to install' \
            'Compilation failed' 'Compilation error' 'Unresolved reference' \
            'Could not resolve'; do
    if grep -qF "$kw" "$GRADLE_LOG" 2>/dev/null; then
      echo "::error::gradle 失败且日志含「$kw」—— 安装/编译问题，不能继续兜底"
      exit "$RC"
    fi
  done
  echo "未命中安装/编译类关键字，按「UTP 未产出结果」继续"
fi

# ---- 读 UTP 报告的条数 ----
#
# ⚠️ `find | head -1` 只取第一个文件再单独 grep：
# 报告名是 `TEST-test(AVD) - 11.xml`，**含空格**。
# 本项目踩过一次（v1.19.117）：`for f in $(find ...)` 会按空白分词，
# 把文件名拆成三段、grep 全部失败、T 恒为 0，
# 于是 49 条全通过却被误报成"零执行"。
RAN=0
XML=$(find "$RESULT_DIR" -name 'TEST-*.xml' 2>/dev/null | head -1)
if [ -n "$XML" ] && [ -f "$XML" ]; then
  T=$(grep -o 'tests="[0-9]*"' "$XML" | head -1 | grep -o '[0-9]*' || true)
  RAN=${T:-0}
fi
echo "UTP 报告条数：$RAN"

if [ "$RAN" -gt 0 ]; then
  # UTP 正常产出 —— 但 gradle 自身若失败（且不是 0 条那种），仍要如实失败。
  if [ "$RC" -ne 0 ]; then
    echo "::error::connectedDebugAndroidTest 失败（退出码 $RC）"
    exit "$RC"
  fi
  echo "UTP 正常产出 $RAN 条，流程结束"
  exit 0
fi

# ===========================================================================
# 第二步：UTP 没产出 → 走直接通道（自己装 + am instrument）
# ===========================================================================
echo ""
echo "=========================================================="
echo "UTP 未产出结果，改走直接通道：自己 adb install + am instrument"
echo "=========================================================="

# 找到两个 APK。找不到就让 gradle 打出来。
find_apks() {
  APK_APP=$(find app/build/outputs/apk/debug -name '*.apk' ! -name '*androidTest*' 2>/dev/null | head -1)
  APK_TEST=$(find app/build/outputs/apk/androidTest -name '*.apk' 2>/dev/null | head -1)
}
find_apks
echo "主 APK  : ${APK_APP:-未找到}"
echo "测试 APK: ${APK_TEST:-未找到}"
if [ -z "${APK_APP:-}" ] || [ -z "${APK_TEST:-}" ]; then
  echo "APK 缺失，先执行 assembleDebug assembleDebugAndroidTest"
  ./gradlew assembleDebug assembleDebugAndroidTest --no-daemon > "$GRADLE_LOG" 2>&1 || true
  find_apks
  echo "重新查找 —— 主: ${APK_APP:-未找到} 测试: ${APK_TEST:-未找到}"
fi
if [ -z "${APK_APP:-}" ] || [ -z "${APK_TEST:-}" ]; then
  echo "::error::找不到 debug / androidTest APK，无法走直接通道"
  exit 1
fi

: > "$INSTALL_LOG"
echo "--- adb install 主 APK ---"
if ! adb install -r -t "$APK_APP" >> "$INSTALL_LOG" 2>&1; then
  cat "$INSTALL_LOG"
  echo "::error::主 APK 安装失败"
  exit 1
fi
echo "--- adb install 测试 APK ---"
if ! adb install -r -t "$APK_TEST" >> "$INSTALL_LOG" 2>&1; then
  cat "$INSTALL_LOG"
  echo "::error::测试 APK 安装失败"
  exit 1
fi
tail -20 "$INSTALL_LOG"

echo "=== 直接通道：安装后 instrumentation 列表 ==="
adb shell pm list instrumentation || true
if ! adb shell pm list instrumentation 2>/dev/null | grep -q "$TEST_PKG"; then
  echo "::error::adb install 成功后设备上仍无 $TEST_PKG —— 安装被系统拒绝"
  exit 1
fi

echo "=== 直接通道：am instrument ==="
set +e
adb shell am instrument -w -r "$RUNNER" > "$AM_LOG" 2>&1
AM_RC=$?
set -e
cat "$AM_LOG"
echo "am instrument 退出码：$AM_RC"

# 判据 a：测试 APK 没装上。
if grep -q 'INSTRUMENTATION_FAILED' "$AM_LOG"; then
  echo "::error::直接通道找不到 instrumentation（INSTRUMENTATION_FAILED）—— 安装状态被外部改动"
  exit 1
fi

# 判据 b：进程崩溃 / 没跑完。
if ! grep -q 'INSTRUMENTATION_CODE' "$AM_LOG"; then
  echo "::error::am instrument 未正常结束（无 INSTRUMENTATION_CODE），退出码 $AM_RC"
  exit 1
fi

# 判据 c：逐条失败（-1 断言失败 / -2 异常）。
if grep -qE '^INSTRUMENTATION_STATUS_CODE: -[12]' "$AM_LOG"; then
  echo "::error::用例失败（见上方 FAILED 明细）"
  grep -E 'INSTRUMENTATION_STATUS: (class|test|stack)=' "$AM_LOG" || true
  exit 1
fi

# 判据 d：一条都没启动。
#
# 每个用例开始时会发 STATUS_CODE: 1，所以计数即"跑了多少条"。
if ! grep -q 'INSTRUMENTATION_STATUS_CODE: 1' "$AM_LOG"; then
  echo "::error::直接通道也未启动任何测试（无 STATUS_CODE: 1）"
  exit 1
fi

# 整体结论看 -w 的退出码。
#
# ⚠️ 不要用 `INSTRUMENTATION_CODE: -1` 判失败 —— 它是 `RESULT_OK`，
# **全部通过时也会出现**。首版把它当失败，于是每次绿色运行都报错。
if [ "$AM_RC" -ne 0 ]; then
  echo "::error::am instrument 整体失败（退出码 $AM_RC）"
  exit 1
fi

STARTED=$(grep -c 'INSTRUMENTATION_STATUS_CODE: 1' "$AM_LOG" || true)
echo ""
echo "直接通道执行 $STARTED 条，全部通过"

# 合成一份与 UTP 同格式的 XML。
#
# 汇总步骤只认这个格式 —— 不能为了让数字好看而绕过它，
# 那就等于把没测的东西报成测了。这里写的是**真实执行条数**。
cat > "$RESULT_DIR/TEST-direct-channel.xml" <<XML
<?xml version='1.0' encoding='UTF-8' ?>
<testsuites tests="$STARTED" failures="0" errors="0" skipped="0">
  <testsuite name="direct-channel" tests="$STARTED" failures="0" errors="0" skipped="0"/>
</testsuites>
XML
echo "已写入 $RESULT_DIR/TEST-direct-channel.xml（共 $STARTED 条）"