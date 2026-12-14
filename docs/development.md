# Javanter development guide

[Usage](../README.md) · [简体中文](development_zh.md)

## Local development

Run the included Gradle wrapper from the repository root with JDK 17 or 21. On Windows, use `gradlew.bat` in place of `./gradlew`. The [build configuration](../build.gradle.kts) targets Java 17, reads source as UTF-8 and treats deprecation, unchecked and raw type warnings as errors.

| Task | Command |
| --- | --- |
| Run an example directly | `./gradlew -q run --args="scripts/HelloTest.java"` |
| Run one test class | `./gradlew test --tests '*OperatorContractTest'` |
| Run all JUnit tests | `./gradlew test` |
| Analyze the Java files in `scripts/` with Javanter | `./gradlew lintScripts` |
| Run tests, lint examples and verify coverage | `./gradlew check` |
| Build just the executable JAR | `./gradlew jar` |

## Where to start

[Production code](../src/main/java/cn/langlang/javanter/) and [tests](../src/test/java/cn/langlang/javanter/) share the root package `cn.langlang.javanter`. To reproduce a problem, start with the test closest to the behavior you observed.

| Change | Entry points | Related tests |
| --- | --- | --- |
| CLI options, class paths and exit codes | `Main.run` | `CliContractTest` |
| Sessions, inputs, results and prepared code | `api/JavaSession`, `Prepared`, `Input`, `Execution` | `JavaSessionTest`, `PreparedTest` |
| Tokens, syntax and node definitions | `lexer/`, `parser/`, `ast/` | `LexerTest`, `Java17SyntaxTest` |
| Static analysis and diagnostics | `analyzer/StaticAnalyzer`, `Diagnostic` | `StaticAnalysisTest`, `BatchAnalysisTest`, `CliContractTest` |
| Type declarations, imports and initialization | `interpreter/executor/DeclarationExecutor`, `Imports`, `ClassInitializer` | `ImportContractTest`, `InitializationContractTest` |
| Operators, assignments and short-circuiting | `interpreter/evaluator/ExpressionEvaluator`, `Locations`, `Operators`, `runtime/NumericUtils` | `OperatorContractTest` |
| Loops, exceptions and resource cleanup | `interpreter/executor/StatementExecutor`, `Loops`, `IntegralLoop`, `TryBlocks` | `EngineContractTest`, `IntegralLoopTest` |
| Script calls, host overloads and callbacks | `interpreter/MethodCalls`, `runtime/nativesupport/ReflectionMatcher`, `LambdaSupport` | `DispatchContractTest`, `HostDispatchTest` |

## Measure loop and call performance

Run the same [benchmark](../scripts/LoopBenchmark.java) with Javanter and with `javac`-compiled code. The default range is 0 through one billion inclusive. Both runs should print `500000000500000000`. The timer covers the loop only. Run each command several times and compare medians.

```sh
./gradlew jar
java -Xmx256m -jar build/libs/*.jar scripts/LoopBenchmark.java
javac -d build scripts/LoopBenchmark.java
java -Xmx256m -cp build LoopBenchmark
```

The [access benchmark](../scripts/AccessBenchmark.java) times script calls, field updates, indexed array access, array iteration and host calls separately. Each loop runs one million iterations by default. The method sum should be `500000500000` and all other sums `499999500000`.

```sh
java -Xmx256m -jar build/libs/*.jar scripts/AccessBenchmark.java
```

After warmup, `Loops` tries to bind the condition, body and updates to the current invocation's locals. `IntegralLoop` runs supported integer operations on primitives and writes back locals on exit, including exceptional exit. It reads and writes `int[]` and `long[]` elements directly and can bind standalone integer updates on stable instance receivers. Array and field writes take effect immediately. Large integer arrays can also use this path for enhanced `for` loops. Calls, captured locals and unsupported control flow keep using the regular interpreter.

## Trace an assignment

To check the evaluation order of `flags[i++] &= check()`, set breakpoints along this path.

1. [`ExpressionEvaluator.visitAssignmentExpression`](../src/main/java/cn/langlang/javanter/interpreter/evaluator/ExpressionEvaluator.java) calls [`Locations.bind`](../src/main/java/cn/langlang/javanter/interpreter/evaluator/Locations.java) to locate the assignment target. It evaluates the array and index once.
2. The evaluator reads the old value before calling `check()`. The `&=` operator evaluates the right side even when the old value is `false`. The short-circuit logic for `&&` and `||` lives in `visitBinaryExpression`.
3. [`Operators.binary`](../src/main/java/cn/langlang/javanter/interpreter/evaluator/Operators.java) applies `&` to the two booleans. The evaluator writes the result back to the original location.
4. In [`OperatorContractTest`](../src/test/java/cn/langlang/javanter/OperatorContractTest.java), assert the array contents, the final value of `i` and how many times the right side ran. Checking only the boolean result can miss a second evaluation of the index.

## Extend the interpreter

- **Syntax.** Choose the parser entry point first. `Parser.parseSource` distinguishes compilation units from statement snippets. `parseExpression` accepts a single expression. For an executable AST node, add a method to `ASTVisitor`, implement it in the expression, statement or declaration visitor, and check how `StaticAnalyzer` traverses the node.
- **Session behavior.** Bindings, loaded types and static fields belong to the session. Locals belong to one run. `Prepared` can run in different sessions. `Input.constant` prevents reassignment. `Input.typed` converts or checks values on initialization and every write. `Execution.variables()` is a read-only shallow snapshot that shares mutable objects.
- **Scopes.** Use `ExecutionContext.inScope` to restore the caller's environment. Test subsequent execution after normal completion, early returns and exceptions. Runtime code calls the engine through `ExecutionContext` to keep the runtime independent of parser and interpreter implementations.
- **Diagnostics.** Verify that `Source` preserves the file name, line and column. Keep `Diagnostic.Code` identifiers stable. Execution exposes lexical and syntax failures through `SyntaxException.diagnostic()` and preflight failures through `AnalysisException.analysis()`. Check that `JavaSession.lint` reports the same diagnostics without running callbacks or publishing types. Test both file orders and use an observable side effect to verify that preflight runs before linking or evaluating code.

[`ArchitectureGuardTest`](../src/test/java/cn/langlang/javanter/ArchitectureGuardTest.java) checks package dependencies, visitor coverage, static execution state and public API boundaries.

## Verify a full build

[CI](../.github/workflows/ci.yml) runs these commands on JDK 17 and 21. The second command requires Bash.

```sh
./gradlew clean build --no-daemon --console=plain
bash scripts/verify-jar.sh build/libs/*.jar
```

`check` requires at least 70% JaCoCo line coverage overall and 90% for `cn.langlang.javanter.api`. A filtered test run produces coverage for just that selection. Run the full build before reading the overall results.

- Test results are in `build/reports/tests/test/index.html`.
- Coverage results are in `build/reports/jacoco/test/html/index.html`.
- The [JAR verification script](../scripts/verify-jar.sh) checks the version, examples, operators and error exit codes. It combines all fenced `java` blocks in each README into one `Demo.java`, compiles it and compares its output with the expected text. Keep both examples and the script's expected output in sync when editing them.
