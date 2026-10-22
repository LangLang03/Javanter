# Javanter

[![Java](https://img.shields.io/badge/Java-17%2B-blue.svg)](https://www.java.com/)
[![License](https://img.shields.io/badge/License-Apache%202.0-green.svg)](LICENSE)

A Java interpreter written in pure Java, supporting Java 17 syntax (records, sealed classes, pattern matching, switch expressions) plus Java 21 pattern matching for `switch` and record patterns.

## Features

- **Java 17 Syntax Support**: Full support for modern Java features including records (compact/explicit constructors, instance methods, varargs components), sealed classes, pattern matching for `instanceof`, switch expressions, text blocks, and var keyword
  (module descriptors - `module-info.java` - are not interpreted)
- **Java 21 Pattern Switch**: Type patterns (`case String s`), record deconstruction patterns (`case Point(int x, int y)`, nested), `when` guards, `case null` / `case null, default`, and multiple constant labels, in both statement and expression form (Java 21 rules: one pattern per label, guards only on patterns)
- **Java 8+ Features**: Lambda expressions (`x -> x * 2`) and method references (`String::compareTo`)
- **Complete Generics System**: Type erasure, bridge method generation, type inference
- **Script Reflection**: `Class`/`Method`/`Field`/`Constructor` reflection over script classes, including
  declared-vs-inherited members, parameter/generic metadata, annotations (dynamic proxies), record/enum/sealed
  metadata and reflective invocation/construction
- **Annotation Processing**: Built-in Lombok-style annotation processor (`@Data` auto-generates getters/setters)
- **Static Analysis**: Pre-execution checks for undefined variables, static context errors, etc.
- **Android Support**: Can run on Android runtime with DEX file scanning
- **Thread Safety**: ThreadLocal-based execution environment isolation

## Quick Start

```java
// Create interpreter
JavaInterpreter interpreter = new JavaInterpreter();

// Execute code
interpreter.execute("int sum = 0; for(int i = 1; i <= 100; i++) { sum += i; } System.out.println(sum);");

// Lambda support
interpreter.execute("List<Integer> nums = Arrays.asList(1, 2, 3); nums.forEach(x -> System.out.println(x));");
```

## Comparison with BeanShell

| Feature | Javanter | BeanShell |
|---------|----------|-----------|
| Java Version | 17 | 7 |
| Lambda `->` | Supported | Not supported |
| Method reference `::` | Supported | Not supported |
| `var` keyword | Supported | Not supported |
| Records | Supported | Not supported |
| Sealed classes | Supported | Not supported |
| Switch expressions | Supported | Not supported |
| Text blocks | Supported | Not supported |
| Pattern matching | Supported | Not supported |
| Private interface methods | Supported | Not supported |
| Generics | Full support | Partial |
| Annotation processing | Built-in | Not built-in |
| Static analysis | Yes | No |

## Core Architecture

```
Javanter
  ├── lexer/          Lexical analysis, token generation
  ├── parser/         Recursive descent parser, Pratt parser
  │     ├── StatementParser / TypeDeclarationParser
  │     ├── ExpressionParser / NewExpressionParser
  │     ├── CaseLabelParser      case/default labels, Java 21 patterns, when guards
  │     └── DeclarationParser
  ├── ast/            Complete AST node definitions
  ├── interpreter/     Core execution engine
  │     ├── evaluator/   Expression evaluation (ExpressionEvaluator + InvocationEvaluator,
  │     │                FieldAccessEvaluator, AnonymousClassFactory, TypeCoercion,
  │     │                ArrayFactory, Operators, SwitchMatcher + PatternMatcher)
  │     ├── executor/    Statement/declaration execution (StatementExecutor,
  │     │                DeclarationExecutor + Enum/Record handlers + DeclarationValidator)
  │     ├── exception/   Control flow exceptions
  │     ├── ClassInitializer.java     Static + instance initialization / main discovery
  │     ├── ClassPathScanner.java     JVM classpath / JAR / Android DEX scanning
  │     ├── ValueConversions.java     Primitive value conversions / declaration-driven widening
  │     ├── AccessController.java     Access control checking
  │     └── TypeConverter.java        Type/array conversion
  ├── runtime/
  │     ├── model/       Runtime objects and model API (ScriptClass + MethodResolver +
  │     │                TypeMatcher + ScriptClassHierarchy + ScriptClassBuilder)
  │     ├── environment/  Scoped environment chain
  │     ├── nativesupport/ Standard library bridge
  │     │     ├── StandardLibrary.java          Method dispatch facade
  │     │     ├── NativeMethodRegistrar.java    Built-in method tables
  │     │     ├── LambdaSupport.java            Lambda / method reference support
  │     │     ├── ThreadFactory.java            Script-driven host threads
  │     │     ├── HostObjectFactory.java        Reflective host object creation
  │     │     ├── ReflectionMemberDispatcher.java  Reflection dispatch router
  │     │     ├── HostClassDispatcher.java      Host Class handles
  │     │     ├── HostMemberDispatcher.java     Host Method/Field/Constructor handles
  │     │     ├── ScriptClassReflector.java     Script Class handles
  │     │     ├── ScriptMemberReflector.java    Script Method/Field handles
  │     │     ├── ReflectionMatcher.java        Overload resolution / scoring
  │     │     ├── ReflectionInvoker.java        Reflection invocation bridge
  │     │     └── MethodBuilder.java            Method registration builder
  │     ├── ClassLoading.java     Context-classloader-aware host class lookup (-cp)
  │     ├── TypeConstants.java    Type constant definitions
  │     ├── ExceptionConstants.java Exception constant definitions
  │     ├── ExceptionMatcher.java     Catch matching (single source of truth)
  │     ├── DeepValues.java       Structural value equality/hashing for script values
  │     └── NumericUtils.java     Numeric operation utilities
  ├── analyzer/       Static code analysis (StaticAnalyzer + AnalyzerState)
  └── annotation/     Annotation processing framework
```

#### Component boundaries

- **No source file exceeds 800 lines**; `ArchitectureGuardTest` fails the build if that regresses.
- The front end (`lexer`, `parser`, `ast`) does not depend on `interpreter` or `runtime`.
- Expression evaluation does not depend on statement execution.
- Extracted components receive explicit callbacks (`MethodDispatcher`, `Function<Expression,Object>`)
  instead of holding back-references to their former God Classes.
- Overload resolution, type matching, catch matching, structural equality, access control and
  numeric/array conversion each have a single implementation.
- Native implementations use an explicit `BiFunction<Object target, Object[] args, Object>`
  contract (no implicit `args[0] = this`).
- The `runtime` package has no dependency on `interpreter`/`parser`; it talks to the engine
  through `ExecutionContext`/`ExecutionEngine` SPI.
- Model collections exposed by `ScriptClass`/`ScriptMethod` are read-only views.


### Lexer

Converts source code strings into token sequences. Supports:
- Keywords, identifiers, literals
- String escaping sequences
- Numeric literals (binary, hex, decimal, scientific notation)
- Single-line and multi-line comments

### Parser

Recursive descent parser implementation:
- `DeclarationParser`: Classes, interfaces, enums, methods, fields
- `ExpressionParser`: Pratt parser for operator precedence
- `StatementParser`: Control flow statements
- `TypeParser`: Type parsing including generics

### Interpreter

Core execution engine coordinating all components:
- Method invocation and dispatch
- Class initialization
- Runtime environment management
- Android runtime detection and DEX file scanning

### Runtime Model

- `RuntimeObject`: Base for all runtime objects
- `ScriptClass`: Metadata for classes (fields, methods, constructors)
- `ScriptMethod`: Method metadata with body
- `ScriptField`: Field metadata
- `LambdaObject`: Closure with captured environment

### Expression Evaluator

Visitor pattern implementation for expression evaluation:
- Binary/unary operators
- Method invocations
- Lambda expressions
- Method references
- Field access

### Statement Executor

Handles all statement types:
- Control flow: if/while/for/do/switch
- Exception handling: try/catch/finally
- Jump statements: break/continue/return

## Building

```bash
./gradlew build
```

## Running

```bash
./gradlew build
java -jar build/libs/Javanter-1.0-SNAPSHOT.jar [options] <file.java>...

# examples
java -jar build/libs/Javanter-1.0-SNAPSHOT.jar Hello.java
java -jar build/libs/Javanter-1.0-SNAPSHOT.jar -lint Hello.java
java -jar build/libs/Javanter-1.0-SNAPSHOT.jar -cp libs/* Hello.java
```

### Options

- `-main <class>`: Specify main class name
- `-lint`: Static analysis only (no execution)
- `-exec <file>`: Add a script file to execute (same as a positional file)
- `-cp <path>`: Additional classpath, repeatable or `:`-separated
- `-v`, `--version`: Print version
- `-h`, `--help`: Print usage

### Programmatic Usage

```java
// Static analysis
JavaInterpreter interpreter = new JavaInterpreter();
StaticAnalyzer.AnalysisResult result = interpreter.lint(source, fileName);
if (result.hasErrors()) {
    result.printReport();
}

// Load and execute
interpreter.load(source, fileName);
Object result = interpreter.runMain();

// Direct execution
Object result = interpreter.execute("System.out.println(\"Hello World\");");
```

### API Example

```java
// Create interpreter
JavaInterpreter interpreter = new JavaInterpreter();

// Define a class
String code = `
public class Hello {
    public String greet(String name) {
        return "Hello, " + name + "!";
    }

    public static void main(String[] args) {
        System.out.println("Javanter works!");
    }
}
`;
interpreter.load(code, "Hello.java");
interpreter.runMain();

// Lambda example
interpreter.execute("List<String> names = Arrays.asList(\"Alice\", \"Bob\");");
interpreter.execute("names.stream().map(x -> x.toUpperCase()).forEach(System.out::println);");
```

## Project Structure

```
src/main/java/cn/langlang/javainterpreter/
├── Main.java              # CLI entry point
├── api/
│   └── JavaInterpreter.java   # Public API
├── lexer/
│   ├── Lexer.java         # Token scanner
│   ├── Token.java         # Token representation
│   └── TokenType.java     # Token type enum
├── parser/
│   ├── Parser.java        # Main parser
│   ├── DeclarationParser.java
│   ├── ExpressionParser.java
│   ├── StatementParser.java
│   ├── TypeParser.java
│   └── TokenReader.java
├── ast/
│   ├── base/              # Base AST classes
│   ├── declaration/       # Declaration nodes
│   ├── expression/        # Expression nodes
│   ├── statement/         # Statement nodes
│   ├── misc/              # Misc nodes
│   └── type/              # Type nodes
├── interpreter/
│   ├── Interpreter.java   # Core engine
│   ├── AccessController.java  # Access control
│   ├── TypeConverter.java     # Type conversion
│   ├── evaluator/         # Expression evaluation
│   ├── executor/          # Statement/declaration execution
│   └── exception/         # Control flow exceptions
├── runtime/
│   ├── environment/       # Scoped environments
│   ├── model/             # Runtime objects
│   ├── nativesupport/     # Java stdlib bridge
│   │   ├── MethodBuilder.java    # Method builder
│   │   └── ReflectionInvoker.java # Reflection invocation
│   ├── TypeConstants.java    # Type constants
│   ├── ExceptionConstants.java # Exception constants
│   └── NumericUtils.java     # Numeric operations
├── analyzer/
│   └── StaticAnalyzer.java
└── annotation/
    └── DataAnnotationProcessor.java
```

## Supported Java Features

| Category | Features |
|----------|----------|
| Types | Classes, interfaces, enums, annotations, generics, records, sealed classes |
| Members | Fields, methods, constructors, static initializers |
| Control | if/else, while, for, do/while, switch, switch expressions |
| Exceptions | try/catch/finally, throw, multi-catch |
| Expressions | Lambda, method reference, ternary, assignments, pattern matching |
| Modifiers | public, private, protected, static, final, synchronized, sealed, non-sealed |
| Advanced | Anonymous classes, local classes, static imports, text blocks |
| Java 10+ | var keyword for local variable type inference |
| Java 14+ | Switch expressions with arrow syntax, yield statement |
| Java 15+ | Text blocks (multi-line strings) |
| Java 16+ | Records, pattern matching for instanceof |
| Java 17+ | Sealed classes and interfaces |
| Java 21 | Pattern matching for switch (type patterns, record patterns, guards, `case null` / `case null, default`) |

## Limitations

- Native method declarations not supported
- Some reflection features limited
- Explicit locks (ReentrantLock) not supported
- Java 21 pattern switch is checked at runtime, not by a full compile-time type checker:
  record-pattern validity/arity and non-exhaustive switch expressions throw at runtime,
  and static errors such as a wrapper pattern over a primitive selector are not rejected
- Reference array type patterns (`case String[] xs`) are matched element-wise, because
  the interpreter represents reference arrays as `Object[]`
- Static initializers of interfaces/enums/records run, but `module-info.java` is not interpreted

## License

Apache License 2.0 - see [LICENSE](LICENSE) for details.
