# Javanter 开发指南

[使用说明](../README_zh.md) · [English](development.md)

## 本地开发

在仓库根目录使用 JDK 17 或 21 和自带的 Gradle Wrapper。Windows 上用 `gradlew.bat` 替换 `./gradlew`。[构建配置](../build.gradle.kts)以 Java 17 为编译目标，使用 UTF-8 读取源码，并将弃用、未检查转换和原始类型警告视为错误。

| 任务 | 命令 |
| --- | --- |
| 直接运行示例 | `./gradlew -q run --args="scripts/HelloTest.java"` |
| 运行一个测试类 | `./gradlew test --tests '*OperatorContractTest'` |
| 运行全部 JUnit 测试 | `./gradlew test` |
| 用解释器检查 `scripts/` 中的 Java 文件 | `./gradlew lintScripts` |
| 运行测试、示例检查和覆盖率校验 | `./gradlew check` |
| 只生成可执行 JAR | `./gradlew jar` |

## 从问题定位到代码

[主源码](../src/main/java/cn/langlang/javanter/)和[测试](../src/test/java/cn/langlang/javanter/)使用相同的根包 `cn.langlang.javanter`。从最接近外部行为的测试开始，可以直接复现问题。

| 改动范围 | 主要入口 | 相关测试 |
| --- | --- | --- |
| 命令行参数、类路径、退出码 | `Main.run` | `CliContractTest` |
| 会话、输入、返回值、预解析 | `api/JavaSession`、`Prepared`、`Input`、`Execution` | `JavaSessionTest`、`PreparedTest` |
| 词法、语法、节点定义 | `lexer/`、`parser/`、`ast/` | `LexerTest`、`Java17SyntaxTest` |
| 静态分析和诊断 | `analyzer/StaticAnalyzer`、`Diagnostic` | `StaticAnalysisTest`、`BatchAnalysisTest`、`CliContractTest` |
| 类型声明、导入、初始化 | `interpreter/executor/DeclarationExecutor`、`Imports`、`ClassInitializer` | `ImportContractTest`、`InitializationContractTest` |
| 运算符、赋值、短路 | `interpreter/evaluator/ExpressionEvaluator`、`Locations`、`Operators`、`runtime/NumericUtils` | `OperatorContractTest` |
| 循环、异常和资源关闭 | `interpreter/executor/StatementExecutor`、`Loops`、`IntegralLoop`、`TryBlocks` | `EngineContractTest`、`IntegralLoopTest` |
| 脚本方法、宿主重载和回调 | `interpreter/MethodCalls`、`runtime/nativesupport/ReflectionMatcher`、`LambdaSupport` | `DispatchContractTest`、`HostDispatchTest` |

## 测量循环和方法调用性能

用同一份[基准脚本](../scripts/LoopBenchmark.java)比较 Javanter 和 `javac` 编译后的执行时间。默认从 0 累加到 10 亿（含），结果应为 `500000000500000000`。脚本只计量循环耗时，建议分别运行几次取中位数。

```sh
./gradlew jar
java -Xmx256m -jar build/libs/*.jar scripts/LoopBenchmark.java
javac -d build scripts/LoopBenchmark.java
java -Xmx256m -cp build LoopBenchmark
```

[访问性能脚本](../scripts/AccessBenchmark.java) 分别计量脚本方法调用、字段更新、数组下标读写、数组遍历和宿主方法调用。默认每组循环 100 万次，第一组求和应为 `500000500000`，其余各组应为 `499999500000`。

```sh
java -Xmx256m -jar build/libs/*.jar scripts/AccessBenchmark.java
```

`Loops` 在循环运行一段时间后尝试将条件、循环体和更新表达式绑定到本次执行的局部变量。`IntegralLoop` 用基本类型执行支持的整数运算，在退出或抛出异常时写回局部变量。它可以直接读写 `int[]` 和 `long[]` 的元素，也能处理接收对象固定、单独成句的整数实例字段更新。数组和字段写入立即生效。较长的整数数组也支持增强 `for` 循环优化。遇到方法调用、被闭包捕获的局部变量或不支持的控制流时，循环沿用常规解释路径。

## 跟踪一次求值

以 `flags[i++] &= check()` 为例。要验证求值顺序，可以在以下位置设置断点。

1. [`ExpressionEvaluator.visitAssignmentExpression`](../src/main/java/cn/langlang/javanter/interpreter/evaluator/ExpressionEvaluator.java) 调用 [`Locations.bind`](../src/main/java/cn/langlang/javanter/interpreter/evaluator/Locations.java) 确定写入位置。数组和下标只计算一次。
2. 求值器读取该位置的旧值，再调用 `check()`。即使旧值为 `false`，`&=` 也要计算右侧。`&&` 和 `||` 的短路逻辑在 `visitBinaryExpression` 中。
3. [`Operators.binary`](../src/main/java/cn/langlang/javanter/interpreter/evaluator/Operators.java) 对两个布尔值执行 `&`。求值器将结果写回先前绑定的位置。
4. 在 [`OperatorContractTest`](../src/test/java/cn/langlang/javanter/OperatorContractTest.java) 中同时断言数组内容、`i` 的最终值和右侧调用次数。单看布尔结果无法发现下标重复计算。

## 扩展解释器

- **增加语法**时，先确定对应的解析入口。`Parser.parseSource` 区分编译单元和语句片段，`parseExpression` 只接受单个表达式。新增可执行 AST 节点时，在 `ASTVisitor` 和对应的表达式、语句或声明访问器中显式处理，并检查 `StaticAnalyzer` 的遍历逻辑。
- **调整会话行为**时，区分会话持有的绑定、类型和静态字段与每次运行的局部变量。`Prepared` 可以跨会话复用。`Input.constant` 限制重新赋值，`Input.typed` 在初始化和写入时转换或检查类型。`Execution.variables()` 是只读浅快照，可变对象仍然共享。
- **引入作用域**时，使用 `ExecutionContext.inScope` 恢复调用方环境。测试正常返回、提前返回和抛出异常后再次执行的行为。运行时通过 `ExecutionContext` 调用引擎，避免直接依赖解析器或解释器实现。
- **调整诊断**时，检查 `Source` 对文件名、行号和列号的保留。保持 `Diagnostic.Code` 编号稳定。执行入口通过 `SyntaxException.diagnostic()` 暴露词法和语法错误，通过 `AnalysisException.analysis()` 暴露静态分析错误。检查 `JavaSession.lint` 的诊断是否一致，并确认检查过程中不会调用脚本回调或注册类型。交换文件顺序进行测试，用可观测的副作用确认检查发生在链接和执行之前。

[`ArchitectureGuardTest`](../src/test/java/cn/langlang/javanter/ArchitectureGuardTest.java) 检查包依赖方向、访问器覆盖、静态执行状态和公共 API 边界。

## 验证完整构建

[CI](../.github/workflows/ci.yml) 在 JDK 17 和 21 上分别运行以下命令。第二条命令需要 Bash。

```sh
./gradlew clean build --no-daemon --console=plain
bash scripts/verify-jar.sh build/libs/*.jar
```

`check` 要求 JaCoCo 行覆盖率整体至少为 70%，`cn.langlang.javanter.api` 包至少为 90%。运行单个测试类后，覆盖率报告只反映该次执行。完整结果可在构建后查看。

- 测试报告位于 `build/reports/tests/test/index.html`。
- 覆盖率报告位于 `build/reports/jacoco/test/html/index.html`。
- [JAR 验证脚本](../scripts/verify-jar.sh) 检查版本、示例、运算符和错误退出码。脚本会把每份 README 中所有标记为 `java` 的代码块拼成一个 `Demo.java`，编译运行并核对输出。修改示例时请同步两种语言的文档和脚本中的预期输出。
