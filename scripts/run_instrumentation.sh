#!/usr/bin/env sh
# ---------------------------------------------------------------------------
# 在 CI 模拟器上跑 Instrumentation 测试，并处理 UTP "静默发现 0 条" 的情形。
#
# ## 为什么不直接写在 workflow 的 script: 里
#
# `reactivecircus/android-emulator-runner` 会把 `script` 的**每一行**
# 单独交给 `/usr/bin/sh -c` 执行。也就是说：
#
#   · 不支持跨行续行（行尾 `\`）—— 会报 "end of file unexpected"
#   · 变量不跨行（每行是独立进程）
#   · `if` / `while` 这类跨行结构全部失效
#
# 这是实测踩到的（v1.19.174 首次尝试即失败）：
#   [command]/usr/bin/sh -c XML=$(find ... \
#   /usr/bin/sh: 1: Syntax error: end of file unexpected (expecting ")")
#
# 放进独立的 .sh 文件里就完全绕开这个限制，而且能在本地用 dash 实测。
#
# ## 这个脚本解决什么问题
#
# 2026-12-19 15:24 ~ 16:44 连续 5 次构建：模拟器正常启动、`adb devices`
# 显示 `emulator-5554 device`、JVM 单测 567 条全通过，但
# `connectedDebugAndroidTest` 只跑 2~3 秒就 BUILD SUCCESSFUL，产物是
# `tests="0"`、`test-result.pb` 仅 156 字节（正常 16.7KB / 49 个 testsuite）、
# **一个 logcat 文件都没生成**。
#
# 即 UTP 连上了设备、记下设备信息、测试发现返回空集，然后宣告成功。
# 它不是本项目配置错误（runner / 依赖 / 49 个用例 / sourceSets 全部核对过，
# 且成功与失败的两次构建之间 androidTest 源码零改动）。
#
# 所以：当报告条数为 0 时，绕开 UTP，用 `adb shell am instrument -w -r`
# 直接驱动 runner —— 只依赖 adb、跳过发现阶段，能拿到真实结果。
#
# ⚠️ 兜底**不能**掩盖真实失败。真实失败必须让 job 红：
#   未安装 / 缺 INSTRUMENTATION_CODE / 任何 -1|-2 / INSTRUMENTATION_CODE: -1
#   各自以不同信息中止，便于一眼分清是"环境没装好"还是"用例真的挂了"。
#
# ## POSIX 约束
#
# 这个脚本在 CI 上由 dash 执行（GitHub Ubuntu 的 /usr/bin/sh）。
# 因此**禁用**：数组、`[[ ]]`、`${PIPESTATUS[@]}`、`<<<`、`local -n`。
# 已用 dash 在本地逐条验证过成功路径与四种失败路径。
# ---------------------------------------------------------------------------
set -eu

RESULT_DIR=app/build/outputs/androidTest-results/connected
AM_LOG=app/build/androidtest-am-instrument.txt
TEST_PKG=org.eu.dinghongyu.autolyrics.test
RUNNER=$TEST_PKG/androidx.test.runner.AndroidJUnitRunner

echo "模拟器已就绪，确认设备在线…"
adb devices
adb wait-for-device

# 跑之前先留现场：这是"测试 APK 到底装上没"的唯一直接证据。
# 出问题时先看这几行，比猜 UTP 内部状态快得多。
echo "=== 已安装 instrumentation（跑测试前）==="
adb shell pm list instrumentation || true

echo "运行 connectedDebugAndroidTest…"
GRADLE_LOG=app/build/androidtest-gradle.txt
RC=0
# 全量落到文件，事后整份 cat：既保住完整现场（排查用），
# 又能在失败时按关键字判断原因。
# 不用 `| tee`：dash 没有 PIPESTATUS，拿不到 gradle 自己的退出码。
./gradlew connectedDebugAndroidTest --no-daemon --stacktrace > "$GRADLE_LOG" 2>&1 || RC=$?
cat "$GRADLE_LOG"

# ---- v1.19.175：显式安装测试 APK ----
#
# ## 这是"UTP 发现 0 条"的真正根因
#
# 加了兜底之后 `am instrument` 直接报出真话：
#
#   INSTRUMENTATION_FAILED: Unable to find instrumentation info for:
#     ComponentInfo{org.eu.dinghongyu.autolyrics.test/...AndroidJUnitRunner}
#
# 而脚本前面打印的 `adb shell pm list instrumentation` 是**空的**。
# 也就是说：**测试 APK 从来没被装到设备上**。
#
# 日志证据（2026-12-19 17:10）：
#
#   > Task :app:packageDebugAndroidTest      ← 测试 APK 打出来了
#   > Task :app:connectedDebugAndroidTest    ← 0.5 秒后
#   BUILD SUCCESSFUL in 40s                  ← 直接成功，**没有任何 install 任务**
#
# 正常那次（15:13）同一任务是 17.6 秒，期间完成了两个 APK 的安装。
# 所以 AGP 9.x 的 `connectedDebugAndroidTest` 存在这样一条路径：
# 它**不执行安装**、也不报错，直接判定成功 —— 于是 UTP 在设备上找不到
# instrumentation，报告 tests="0"，而我们看到的"0 条"就是它的下游表现。
#
# 修法：不依赖它自动安装，显式装两个 APK。
# 装完再 `pm list instrumentation` 复核 —— 这一步不通就立刻失败，
# 不会再把"没装"伪装成"0 条测试"。
if ! adb shell pm list instrumentation 2>/dev/null | grep -q "$TEST_PKG"; then
  echo "设备上没有 $TEST_PKG —— 显式安装测试 APK"
  INSTALL_LOG=app/build/androidtest-install.txt
  : > "$INSTALL_LOG"
  INSTALL_OK=1
  for task in installDebug installDebugAndroidTest; do
    echo "--- ./gradlew $task ---" >> "$INSTALL_LOG"
    if ./gradlew "$task" --no-daemon >> "$INSTALL_LOG" 2>&1; then
      echo "$task 成功" >> "$INSTALL_LOG"
    else
      echo "$task 失败" >> "$INSTALL_LOG"
      INSTALL_OK=0
      break
    fi
  done
  tail -30 "$INSTALL_LOG"
  if [ "$INSTALL_OK" -ne 1 ]; then
    echo "::error::显式安装测试 APK 失败，见上方输出"
    exit 1
  fi
  # 复核：装完必须能在设备上看到，否则后面任何"0 条"都不可信。
  echo "=== 已安装 instrumentation（显式安装后）==="
  adb shell pm list instrumentation || true
  if ! adb shell pm list instrumentation 2>/dev/null | grep -q "$TEST_PKG"; then
    echo "::error::显式安装后设备上仍无 $TEST_PKG —— 安装未生效"
    exit 1
  fi
  # 装好了就重跑一次 UTP，让它按正常路径产出 49 条报告。
  echo "安装完成，重跑 connectedDebugAndroidTest…"
  RC=0
  ./gradlew connectedDebugAndroidTest --no-daemon --stacktrace > "$GRADLE_LOG" 2>&1 || RC=$?
  cat "$GRADLE_LOG"
fi

# gradle 失败时先看它到底为什么失败 —— 这决定了后面能不能用兜底。
#
# 只有"UTP 发现 0 条"这一种失败可以用 am instrument 兜底；
# 若是安装失败 / 编译失败，兜底即使跑通也只是掩盖问题
#（那意味着我们跑的根本不是这一版代码，或者 APK 没装上）。
if [ "$RC" -ne 0 ]; then
  echo "connectedDebugAndroidTest 退出码 $RC，检查失败原因…"
  for kw in 'INSTALL_FAILED' 'INSTALL_PARSE_FAILED' 'Unable to install' \
            'Compilation failed' 'Compilation error' 'Unresolved reference' \
            'Could not resolve'; do
    if grep -qF "$kw" "$GRADLE_LOG" 2>/dev/null; then
      echo "::error::gradle 失败且日志含「$kw」—— 这是安装/编译问题，不能靠 am instrument 兜底"
      exit "$RC"
    fi
  done
  echo "未命中安装/编译类关键字，按「UTP 发现为空」继续处理"
fi

# ---- 读 UTP 报告的条数 ----
#
# ⚠️ 必须 `find | head -1` 只取第一个文件后单独 grep：
# 报告名是 `TEST-test(AVD) - 11.xml`，**含空格**。
# 这个坑本项目踩过一次（v1.19.117）：用 `for f in $(find ...)`
# 会按空白分词，把文件名拆成三段，grep 全部失败、T 恒为 0，
# 于是 49 条全通过却被误报成"零执行"。
RAN=0
XML=$(find "$RESULT_DIR" -name 'TEST-*.xml' 2>/dev/null | head -1)
if [ -n "$XML" ] && [ -f "$XML" ]; then
  T=$(grep -o 'tests="[0-9]*"' "$XML" | head -1 | grep -o '[0-9]*' || true)
  RAN=${T:-0}
fi
echo "UTP 报告条数：$RAN"

if [ "$RAN" -eq 0 ]; then
  echo "::warning::UTP 未发现任何测试（tests=0），改用 am instrument 直接执行"
  echo "=== 已安装 instrumentation（重试前）==="
  adb shell pm list instrumentation || true
  echo "=== 直接驱动 AndroidJUnitRunner ==="

  set +e
  adb shell am instrument -w -r "$RUNNER" > "$AM_LOG" 2>&1
  AM_RC=$?
  set -e
  cat "$AM_LOG"
  echo "am instrument 退出码：$AM_RC"

  # 判据一：找不到 instrumentation —— 测试 APK 根本没装上。
  # 这是"安装/配置"问题，与用例无关，必须说清楚。
  if grep -q 'INSTRUMENTATION_FAILED' "$AM_LOG"; then
    echo "::error::测试 APK 未安装到设备（见上方 INSTRUMENTATION_FAILED）—— 检查 packageDebugAndroidTest 与安装步骤"
    exit 1
  fi

  # 判据二：进程崩溃 / 整体没跑完。
  if ! grep -q 'INSTRUMENTATION_CODE' "$AM_LOG"; then
    echo "::error::am instrument 未正常结束（无 INSTRUMENTATION_CODE），退出码 $AM_RC"
    exit 1
  fi

  # 判据三：逐条失败（-1 = 断言失败，-2 = 异常错误）。
  if grep -qE '^INSTRUMENTATION_STATUS_CODE: -[12]' "$AM_LOG"; then
    echo "::error::am instrument 报告用例失败（见上方 FAILED 明细）"
    grep -E 'INSTRUMENTATION_STATUS: (class|test|stack)=' "$AM_LOG" || true
    exit 1
  fi

  # 判据四：`am instrument -w` 的**退出码**才是整体结论。
  #
  # ⚠️ 不要用 `INSTRUMENTATION_CODE: -1` 判失败 —— 它恰恰是
  # `RESULT_OK`（-1 在 Android 里表示 Activity.RESULT_OK），
  # **全部通过时也会出现**。这里踩过：首版把它当失败，
  # 于是兜底跑通后依然报错。
  #
  # 真正的整体失败由 -w 的退出码体现（用例挂了返回非 0），
  # 逐条失败由上面的判据三覆盖。
  if [ "$AM_RC" -ne 0 ]; then
    echo "::error::am instrument 整体失败（退出码 $AM_RC），见上方原始输出"
    exit 1
  fi

  # 判据五：一条都没跑。AM_RC=0 且无逐条失败时，
  # 若连一个 `started:` 都没有，说明 runner 又空转了 ——
  # 这与 UTP 的"发现 0 条"是同一类问题，不能当成功。
  if ! grep -q 'INSTRUMENTATION_STATUS_CODE: 1' "$AM_LOG"; then
    echo "::error::am instrument 未启动任何测试（无 STATUS_CODE: 1）—— 测试发现仍为空"
    exit 1
  fi

  echo "am instrument 直接执行成功"
fi

# 走到这里：要么 UTP 正常跑了，要么 am instrument 兜底跑通了。
# 但若 gradle 自身失败且不是"0 条"那种情况，仍要如实失败 ——
# 不能让兜底把真实的编译/安装失败吞掉。
if [ "$RC" -ne 0 ] && [ "$RAN" -ne 0 ]; then
  echo "::error::connectedDebugAndroidTest 失败（退出码 $RC）"
  exit "$RC"
fi