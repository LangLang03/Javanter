#!/usr/bin/env bash
set -euo pipefail

if [[ $# != 1 || ! -f $1 ]]; then
    echo 'Usage: bash scripts/verify-jar.sh build/libs/Javanter-VERSION.jar' >&2
    exit 2
fi
jar=$1
work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT

version=${jar##*/Javanter-}
java -jar "$jar" --version | grep -Fx "Javanter ${version%.jar}"
java -jar "$jar" --lint scripts/*.java
java -jar "$jar" scripts/HelloTest.java > "$work/hello"
printf 'Hello from HelloTest\n2 + 3 = 5\n' | diff -u - "$work/hello"
printf '0\n' | java -jar "$jar" scripts/UserManagementSystem.java > "$work/menu"
grep -Fq '感谢使用，再见！' "$work/menu"

cat > "$work/operators.java" <<'JAVA'
assert 10 == 10L;
assert !(1L < Double.NaN);
assert Float.NaN != Float.NaN;
assert -0.0 == 0.0;
boolean flag = false;
flag |= true;
flag &= true;
flag ^= false;
assert flag;
JAVA
java -jar "$jar" "$work/operators.java"

expect_failure() {
    local expected=$1 actual=0
    shift
    java -jar "$jar" "$@" > "$work/out" 2> "$work/err" || actual=$?
    [[ $actual == "$expected" && -s "$work/err" ]]
}
printf 'int x = ;\n' > "$work/invalid.java"
expect_failure 1 --lint "$work/invalid.java"
grep -Fq 'invalid.java:1:' "$work/err"
expect_failure 2 --unknown

printf 'class App extends Base { static void main(String[] a) { System.out.println(value()); } }\n' > "$work/App.java"
printf 'class Base { static int value() { return 42; } }\n' > "$work/Base.java"
java -jar "$jar" --lint "$work/App.java" "$work/Base.java"
java -jar "$jar" "$work/App.java" "$work/Base.java" | grep -qx 42
printf 'System.out.println("ran");\nSystem.out.println(missing);\n' > "$work/partial.java"
expect_failure 1 "$work/partial.java"
[[ ! -s "$work/out" ]]
grep -Fq 'partial.java:2:20: error [SYM001]' "$work/err"

for doc in README.md README_zh.md; do
    awk '/^```java$/ { printing=1; next } /^```$/ { printing=0 } printing' "$doc" > "$work/Demo.java"
    javac -encoding UTF-8 --release 17 -cp "$jar" -d "$work" "$work/Demo.java"
    java -cp "$jar:$work" Demo > "$work/demo"
    printf 'total=99, shipping=8\ntotal=100, shipping=0\n' | diff -u - "$work/demo"
done
echo 'JAR and README checks passed.'
