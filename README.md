# Javanter

[简体中文](README_zh.md) · [Development guide](docs/development.md) · [Apache 2.0 license](LICENSE)

Javanter interprets Java source code. Run `.java` files from the command line or embed a `JavaSession` in your application to evaluate expressions, run scripts and call methods defined in source. Javanter runs on Java 17 or later with no third-party runtime dependencies.

**Run trusted code only.** Scripts can access files, the network and Java classes with the host process's permissions. `JavaSession` provides no sandbox or resource limits.

## Run your first script

From the repository root, use JDK 17 or 21 to create the executable JAR and run the [sample program](scripts/HelloTest.java).

```sh
./gradlew jar
java -jar build/libs/*.jar scripts/HelloTest.java
```

```text
Hello from HelloTest
2 + 3 = 5
```

A script can also contain just statements. You can skip the class and `main` method. This script reads a name from `args` and prints `Hello, Ada!`.

```sh
echo 'System.out.println("Hello, " + args[0] + "!");' > greet.java
java -jar build/libs/*.jar greet.java -- Ada
```

## Command line

| Task | Command |
| --- | --- |
| Check all files together without running code | `java -jar build/libs/*.jar --lint scripts/*.java` |
| Load several files and select an entry class | `java -jar build/libs/*.jar --main App Utils.java App.java` |
| Use an external JAR in a script | `java -jar build/libs/*.jar --class-path lib/tools.jar App.java` |
| List all options | `java -jar build/libs/*.jar --help` |

Save source files as UTF-8. Pass related compilation units together. Types can reference declarations in later files. Imports and local variables stay in their own source scopes. Javanter runs the first `static main(String[])` or `static main(String...)` it finds by default and forwards everything after `--` unchanged. A single file containing only type declarations and no entry point loads and exits successfully.

Both execution and `--lint` check the supplied sources before any script statements or enum constructors run. A static error stops execution. Warnings alone allow it. To inspect the diagnostics without loading classes, run `java -jar build/libs/*.jar --lint App.java Helper.java`.

Diagnostics show the file, line, column, severity, code and source line. `LEX` and `SYN` identify lexical and syntax errors, `SYM` covers names and members, `IMP` covers imports, `TYP` covers types and argument counts, and `ACC` identifies invalid static access. Lint sends errors to stderr and warnings (`WRN`) to stdout. Runtime failures (`RUN001`) include the exception type and available script frames.

Exit codes are `0` for success, `1` for a file, analysis or execution error and `2` for invalid command-line arguments.

## Embed in a Java application

Add the JAR to your application's class path. For example, suppose orders of 100 or more qualify for free shipping. Use `bind` to set the threshold, parse the rule once with `Prepared.expression` and pass in a different total for each order. Save this example as `Demo.java`.

```java
import cn.langlang.javanter.api.JavaSession;
import cn.langlang.javanter.api.Prepared;
import java.util.Map;

public class Demo {
    public static void main(String[] args) {
        var session = new JavaSession().bind("threshold", 100);
        var shipping = Prepared.expression("total >= threshold ? 0 : 8");

        for (int total : new int[]{99, 100}) {
            var fee = session.run(shipping, Map.of("total", total));
            System.out.println("total=" + total + ", shipping=" + fee);
        }
    }
}
```

```sh
java -cp "build/libs/*" Demo.java
```

```text
total=99, shipping=8
total=100, shipping=0
```

| Task | Example |
| --- | --- |
| Evaluate one expression | `session.eval("threshold * 2")` |
| Run statements and read the return value | `session.snippet("int x = 3; return x * x;").value()` |
| Register a Java function for scripts to call | `session.function("twice", values -> 2 * (int) values.get(0))` |
| Run a script from a file with arguments | `session.execute(Source.read(path), "Ada")` |
| Load a class and call a static method | `session.load(Source.read(path))` followed by `session.callStatic("HelloTest", "add", 2, 3)` |
| Check multiple sources | `var report = session.lint(List.of(app, helper));` then read `report.errors()` and `report.warnings()` |
| Load multiple compilation units | `var program = session.load(List.of(app, helper));` then `program.run()` |

`Source.read(path)` reads a `java.nio.file.Path` as UTF-8. `Source` is in the same package as `JavaSession`. A session keeps its bindings, loaded classes and static fields across calls. Each snippet gets fresh locals. Create separate sessions for callers that need independent state.

The single-source forms `session.lint(source)` and `session.load(source)` are also available. `Diagnostic.code().id()` returns a stable identifier such as `SYM001`. Execution throws `SyntaxException` for lexical or syntax failures and `AnalysisException` for static errors. Read `diagnostic()` or `analysis()` respectively. Prepared code is checked against the session and input names at each run.

## Language support

Javanter supports a subset of Java, including classes, interfaces, enums, records, lambdas, method references and `switch` expressions. It selects overloads using runtime values. Boxed comparisons and reference equality can differ from Java. Static analysis covers a subset of `javac` checks. Dynamic dispatch, reflection and data-dependent errors such as division by zero can still fail at runtime. Earlier side effects are retained in that case.
