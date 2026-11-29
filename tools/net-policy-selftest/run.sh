#!/usr/bin/env bash
# 退避曲线自测：把 app 里真正的 net/RecoveryPolicy.kt 编到 JVM 上跑，打印实测退避表。
#
# 用法：JAVA_HOME=... bash tools/net-policy-selftest/run.sh
# 依赖：JDK（JAVA_HOME）+ 已经跑过一次 gradle（用缓存里的 kotlin 编译器，避免额外下载）。
# 可选：KOTLIN_VERSION=2.3.21 指定编译器版本（默认取工程用的那个）。
set -euo pipefail
cd "$(dirname "$0")"
REPO="$(cd ../.. && pwd)"
LIB=lib
mkdir -p "$LIB"

JAVA="${JAVA_HOME:+$JAVA_HOME/bin/}java"

newest_jar() {
  find "$HOME/.gradle/caches" -path "*/modules-2/*" -name "$1" -printf '%f\t%p\n' 2>/dev/null \
    | sort -V -t$'\t' -k1,1 | tail -1 | cut -f2-
}

# 默认用工程实际使用的编译器（orbit/build.gradle.kts 里的 kotlin 版本）
KVER="${KOTLIN_VERSION:-2.3.21}"
KC=$(newest_jar "kotlin-compiler-embeddable-$KVER.jar")
if [ -z "$KC" ]; then KC=$(newest_jar "kotlin-compiler-embeddable-*.jar"); fi
STD=$(newest_jar "kotlin-stdlib-[0-9]*.jar")
TROVE=$(find "$HOME/.gradle/caches" -path "*/modules-2/*" -name "trove4j-*.jar" | head -1)
DAEMON=$(find "$HOME/.gradle/caches" -path "*/modules-2/*" -name "kotlin-daemon-embeddable-*.jar" | head -1)
ANN=$(find "$HOME/.gradle/caches" -path "*/modules-2/*" -name "annotations-2[0-9]*.jar" | head -1)
# Kotlin 2.x 编译器启动时自己就要 coroutines（与项目代码无关）
COROUTINES=$(find "$HOME/.gradle/caches" -path "*/modules-2/*" -name "kotlinx-coroutines-core-jvm-*.jar" | head -1)
if [ -z "$KC" ] || [ -z "$STD" ]; then
  echo "找不到 kotlin 编译器，请先在仓库里跑一次 ./gradlew tasks 预热 Gradle 缓存" >&2
  exit 1
fi

KVER=$(basename "$KC" .jar); KVER=${KVER#kotlin-compiler-embeddable-}
REFLECT=$(newest_jar "kotlin-reflect-$KVER.jar")
if [ -z "$REFLECT" ]; then
  # Kotlin 2.x 的 compiler-embeddable 启动时需要同版本 reflect；缓存里没有就下到 lib/
  REFLECT="$LIB/kotlin-reflect-$KVER.jar"
  [ -f "$REFLECT" ] || curl -sSfL -o "$REFLECT" \
    "https://repo1.maven.org/maven2/org/jetbrains/kotlin/kotlin-reflect/$KVER/kotlin-reflect-$KVER.jar"
fi

OUT="$(mktemp -d)"
trap 'rm -rf "$OUT"' EXIT

echo "编译自测源码：Kotlin ${KVER}"
"$JAVA" -cp "$KC:$STD:$REFLECT:$TROVE:$DAEMON:$COROUTINES:$ANN" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler \
  -classpath "$STD" -d "$OUT" -no-reflect -nowarn \
  "$REPO/orbit/src/main/java/com/easytier/net/RecoveryPolicy.kt" \
  SelfTest.kt

"$JAVA" -cp "$OUT:$STD" SelfTestKt
