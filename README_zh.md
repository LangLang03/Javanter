# Javanter

[English](README.md) · [开发指南](docs/development_zh.md) · [Apache 2.0 许可证](LICENSE)

Javanter 是用 Java 编写的源码解释器。你可以从命令行直接运行 `.java` 文件，也可以在应用中用 `JavaSession` 计算表达式、执行脚本或调用脚本里的方法。运行需要 Java 17 或更高版本，无第三方运行时依赖。

**只运行可信代码。** 脚本可以使用宿主进程的权限访问文件、网络和 Java 类。`JavaSession` 不提供安全沙箱或资源限制。

## 运行第一个脚本

在仓库根目录用 JDK 17 或 21 生成可执行 JAR，然后运行[示例程序](scripts/HelloTest.java)。

```sh
./gradlew jar
java -jar build/libs/*.jar scripts/HelloTest.java
```

```text
Hello from HelloTest
2 + 3 = 5
```

脚本也可以只写语句，省去类和 `main` 方法。下面的脚本从 `args` 读取名字，打印 `Hello, Ada!`。

```sh
echo 'System.out.println("Hello, " + args[0] + "!");' > greet.java
java -jar build/libs/*.jar greet.java -- Ada
```

## 命令行

| 需求 | 用法 |
| --- | --- |
| 联合检查所有文件，不执行代码 | `java -jar build/libs/*.jar --lint scripts/*.java` |
| 加载多个文件，指定入口类 | `java -jar build/libs/*.jar --main App Utils.java App.java` |
| 让脚本使用外部 JAR | `java -jar build/libs/*.jar --class-path lib/tools.jar App.java` |
| 查看全部选项 | `java -jar build/libs/*.jar --help` |

源文件使用 UTF-8。多文件运行时将相关的编译单元一起传入。类型可以引用后面文件的声明，每个文件的导入和局部变量各自独立。默认运行找到的第一个 `static main(String[])` 或 `static main(String...)`，`--` 后的参数原样传入。单个文件如果只有类型声明且没有入口，加载后就会退出。

执行和 `--lint` 都会在脚本语句或枚举构造器运行前检查本批源码。静态错误会阻止执行，只有警告时仍可运行。只想查看诊断时，可以使用 `java -jar build/libs/*.jar --lint App.java Helper.java`。

诊断包含文件名、行列、严重程度、编号和对应源码。`LEX` 和 `SYN` 分别表示词法和语法错误，`SYM` 表示符号或成员问题，`IMP` 表示导入问题，`TYP` 表示类型或参数数量问题，`ACC` 表示静态访问问题。Lint 将错误写到标准错误流，将警告（`WRN`）写到标准输出。运行时错误（`RUN001`）会显示异常类型和可用的脚本调用栈。

退出码 `0` 表示成功，`1` 表示读取、检查或执行失败，`2` 表示命令行参数有误。

## 在 Java 应用中使用

将 JAR 加入应用的类路径。假设订单满 100 元免运费，可以用 `bind` 设置门槛，用 `Prepared.expression` 解析一次规则，再为每笔订单传入金额。将下面的代码保存为 `Demo.java`。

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

| 任务 | 示例 |
| --- | --- |
| 计算单个表达式 | `session.eval("threshold * 2")` |
| 执行多条语句并取返回值 | `session.snippet("int x = 3; return x * x;").value()` |
| 注册脚本可调用的 Java 函数 | `session.function("twice", values -> 2 * (int) values.get(0))` |
| 从文件运行脚本并传参 | `session.execute(Source.read(path), "Ada")` |
| 加载类后调用静态方法 | `session.load(Source.read(path))`，再调用 `session.callStatic("HelloTest", "add", 2, 3)` |
| 联合检查多个文件 | `var report = session.lint(List.of(app, helper));`，再读取 `report.errors()` 和 `report.warnings()` |
| 加载多个编译单元 | `var program = session.load(List.of(app, helper));`，再调用 `program.run()` |

`Source.read(path)` 按 UTF-8 读取 `java.nio.file.Path` 指向的文件。`Source` 和 `JavaSession` 在同一个包里。会话会保留绑定、已加载的类和静态字段，每次执行片段都会创建新的局部变量。需要隔离状态时，请分别创建会话。

单个文件仍可使用 `session.lint(source)` 和 `session.load(source)`。`Diagnostic.code().id()` 返回稳定的编号，如 `SYM001`。执行入口遇到词法或语法错误会抛出 `SyntaxException`，通过 `diagnostic()` 获取诊断。静态分析错误会抛出 `AnalysisException`，通过 `analysis()` 获取报告。`Prepared` 每次运行都会根据当前会话和输入变量名进行检查。

## 语言支持

Javanter 支持 Java 的一部分语法，包括类、接口、枚举、记录类、Lambda、方法引用和 `switch` 表达式。重载选择依赖运行时值，装箱类型的比较和引用相等判断可能与 Java 不同。静态分析仅覆盖 `javac` 的部分检查。动态调用、反射以及除零等依赖运行时数据的错误仍可能在执行期间发生，之前发生的副作用会保留。
