package cn.langlang.javanter;

import cn.langlang.javanter.api.JavaInterpreter;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * Java 21 pattern matching for {@code switch}: type patterns, record deconstruction,
 * {@code null} labels and {@code when} guards, for both the statement and the
 * expression form.
 */
public class PatternSwitchTest {

    private JavaInterpreter interpreter;
    private ByteArrayOutputStream output;
    private PrintStream originalOut;

    @BeforeEach
    public void setUp() {
        interpreter = new JavaInterpreter();
        output = new ByteArrayOutputStream();
        originalOut = System.out;
        System.setOut(new PrintStream(output));
    }

    @AfterEach
    public void tearDown() {
        System.setOut(originalOut);
    }

    private String run(String body) {
        interpreter.execute("public class Test { public static void main(String[] args) {"
                + body + "} }");
        return output.toString().trim();
    }

    private String runWithTypes(String body, String types) {
        interpreter.execute("public class Test { public static void main(String[] args) {"
                + body + "} }" + types);
        return output.toString().trim();
    }

    @Test
    public void typePatternInSwitchExpression() {
        String out = runWithTypes(
                "Object o = \"hello\";"
                        + "String kind = switch (o) {"
                        + "  case String s -> \"string:\" + s.length();"
                        + "  case Integer i -> \"integer\";"
                        + "  default -> \"other\";"
                        + "}; System.out.println(kind);",
                "");
        assertEquals("string:5", out);
    }

    @Test
    public void sealedHierarchyPatternSwitch() {
        String out = runWithTypes(
                "Shape shape = new Circle(2.5);"
                        + "String d = switch (shape) {"
                        + "  case Circle c -> \"circle:\" + c.r();"
                        + "  case Square s -> \"square:\" + s.s();"
                        + "}; System.out.println(d);",
                " sealed interface Shape permits Circle, Square {}"
                        + " record Circle(double r) implements Shape {}"
                        + " record Square(double s) implements Shape {}");
        assertEquals("circle:2.5", out);
    }

    @Test
    public void guardWhenWithTwoBoundVariables() {
        // Regression: `when x < y ->` used to be parsed as a trailing lambda on `y`,
        // swallowing the case arrow.
        String out = runWithTypes(
                "P a = new P(5, 6); P b = new P(9, 1);"
                        + "System.out.println(switch (a) {"
                        + "  case P(int x, int y) when x < y -> \"ascending\";"
                        + "  case P(int x, int y) -> \"not\";"
                        + "});"
                        + "System.out.println(switch (b) {"
                        + "  case P(int x, int y) when x < y -> \"ascending\";"
                        + "  case P(int x, int y) -> \"not\";"
                        + "});",
                " record P(int x, int y) {}");
        assertEquals("ascending\nnot", out);
    }

    @Test
    public void guardOnTypePattern() {
        String out = run(
                "Object a = 42; Object b = 4;"
                        + "String ra = switch (a) {"
                        + "  case Integer i when i > 10 -> \"big\";"
                        + "  case Integer i -> \"small\";"
                        + "  default -> \"other\";"
                        + "};"
                        + "String rb = switch (b) {"
                        + "  case Integer i when i > 10 -> \"big\";"
                        + "  case Integer i -> \"small\";"
                        + "  default -> \"other\";"
                        + "};"
                        + "System.out.println(ra + \" \" + rb);");
        assertEquals("big small", out);
    }

    @Test
    public void explicitNullCase() {
        String out = run(
                "Object a = null; Object b = \"x\";"
                        + "String ra = switch (a) { case null -> \"null\"; default -> \"value\"; };"
                        + "String rb = switch (b) { case null -> \"null\"; default -> \"value\"; };"
                        + "System.out.println(ra + \" \" + rb);");
        assertEquals("null value", out);
    }

    @Test
    public void recordDeconstructionPattern() {
        String out = runWithTypes(
                "Object o = new Point(3, 4);"
                        + "System.out.println(switch (o) {"
                        + "  case Point(int x, int y) when x + y == 7 -> \"sum7:\" + x + \",\" + y;"
                        + "  case Point(int x, int y) -> \"other\";"
                        + "});",
                " record Point(int x, int y) {}");
        assertEquals("sum7:3,4", out);
    }

    @Test
    public void nestedRecordPattern() {
        String out = runWithTypes(
                "Object o = new Line(new Point(1, 2), new Point(3, 4));"
                        + "System.out.println(switch (o) {"
                        + "  case Line(Point(int x1, int y1), Point(int x2, int y2))"
                        + "      -> \"line \" + x1 + y1 + \"->\" + x2 + y2;"
                        + "});",
                " record Point(int x, int y) {}"
                        + " record Line(Point from, Point to) {}");
        assertEquals("line 12->34", out);
    }

    @Test
    public void patternSwitchStatementWithArrow() {
        String out = runWithTypes(
                "Object[] values = {\"str\", 7, new Circle(1.0)};"
                        + "for (Object v : values) {"
                        + "  switch (v) {"
                        + "    case String s -> System.out.print(\"S \" );"
                        + "    case Integer i when i > 5 -> System.out.print(\"BIG \" );"
                        + "    case Integer i -> System.out.print(\"INT \" );"
                        + "    case Circle c -> System.out.print(\"C \" );"
                        + "    default -> System.out.print(\"? \" );"
                        + "  }"
                        + "}",
                " record Circle(double r) {}");
        assertEquals("S BIG C", out);
    }

    @Test
    public void patternSwitchStatementWithColonAndYield() {
        String out = run(
                "Object o = 5;"
                        + "int result = switch (o) {"
                        + "  case Integer i: { int doubled = i * 2; yield doubled; }"
                        + "  default: yield -1;"
                        + "};"
                        + "System.out.println(result);");
        assertEquals("10", out);
    }

    @Test
    public void multiplePatternsInOneLabelAreRejected() {
        // Java 21 allows exactly one pattern per case label (`case A a, B b` is a
        // pattern fall-through and is illegal); the interpreter must not accept it.
        assertThrows(RuntimeException.class, () -> runWithTypes(
                "Object o = new A(1);"
                        + "System.out.println(switch (o) { case A x, B y -> \"both\"; });",
                " sealed interface S permits A, B {}"
                        + " record A(int x) implements S {}"
                        + " record B(int y) implements S {}"));
    }

    @Test
    public void nullSelectorWithoutNullCaseThrows() {
        assertThrows(RuntimeException.class, () -> run(
                "Object o = null;"
                        + "switch (o) { case String s -> System.out.println(\"s\");"
                        + " default -> System.out.println(\"d\"); }"));
        assertThrows(RuntimeException.class, () -> run(
                "Object o = null;"
                        + "Object r = switch (o) { case String s -> \"s\"; default -> \"d\"; };"));
    }

    @Test
    public void nullAndDefaultCombinedLabel() {
        String out = run(
                "Object a = null; Object b = \"x\";"
                        + "System.out.println(switch (a) { case null, default -> \"null-or-default\"; });"
                        + "System.out.println(switch (b) { case null, default -> \"null-or-default\"; });");
        assertEquals("null-or-default\nnull-or-default", out);
    }

    @Test
    public void defaultDoesNotCatchNull() {
        // A plain default must not swallow a null selector.
        assertThrows(RuntimeException.class, () -> run(
                "Object o = null;"
                        + "System.out.println(switch (o) { default -> \"d\"; });"));
    }

    @Test
    public void expressionSwitchDefaultMayAppearBeforeConstants() {
        String out = runWithTypes(
                "Color c = Color.GREEN;"
                        + "System.out.println(switch (c) { default -> \"d\";"
                        + " case RED -> \"r\"; case GREEN -> \"g\"; });",
                " enum Color { RED, GREEN }");
        assertEquals("g", out);
    }

    @Test
    public void expressionSwitchColonFallThrough() {
        String out = runWithTypes(
                "Color c = Color.RED;"
                        + "int n = switch (c) { case RED: case GREEN: yield 7; default: yield 0; };"
                        + "System.out.println(n);",
                " enum Color { RED, GREEN, BLUE }");
        assertEquals("7", out);
    }

    @Test
    public void charAndIntConstantsInterchangeInSwitch() {
        String out = run(
                "int i = 97; int n1 = switch (i) { case 'a' -> 1; default -> 0; };"
                        + "char c = 'a'; int n2 = switch (c) { case 97 -> 2; default -> 0; };"
                        + "System.out.println(n1 + \" \" + n2);");
        assertEquals("1 2", out);
    }

    @Test
    public void unconditionalObjectPatternIsLastAndWorksAlone() {
        String out = run(
                "Object o = 42;"
                        + "System.out.println(switch (o) { case Object x -> \"all:\" + x; });");
        assertEquals("all:42", out);
    }

    @Test
    public void mixingArrowAndColonCasesIsRejected() {
        assertThrows(RuntimeException.class, () -> run(
                "int i = 1; switch (i) { case 1 -> System.out.println(1);"
                        + " case 2: System.out.println(2); }"));
    }

    @Test
    public void guardCanContainLambda() {
        // The guard parser must stop at the case arrow while still allowing lambdas
        // inside the guard's argument lists.
        String out = runWithTypes(
                "Object o = new Box(java.util.Arrays.asList(1, 2, 3));"
                        + "System.out.println(switch (o) {"
                        + "  case Box(java.util.List<Integer> values)"
                        + "      when values.stream().anyMatch(v -> v > 2) -> \"has big\";"
                        + "  case Box(java.util.List<Integer> values) -> \"small\";"
                        + "});",
                " record Box(java.util.List<Integer> values) {}");
        assertEquals("has big", out);
    }

    @Test
    public void constantAndEnumSwitchStillWork() {
        String out = runWithTypes(
                "int n = 2;"
                        + "String number = switch (n) { case 1 -> \"one\"; case 2 -> \"two\"; default -> \"?\"; };"
                        + "String color = switch (Color.GREEN) { case RED -> \"r\"; case GREEN -> \"g\"; };"
                        + "System.out.println(number + \" \" + color);",
                " enum Color { RED, GREEN }");
        assertEquals("two g", out);
    }

    @Test
    public void unaryOperatorLambdaWorks() {
        // Regression surfaced by the guard-with-lambda tests: sub-interfaces of
        // Function (UnaryOperator) must convert to the declared interface type.
        String out = run(
                "java.util.List<Integer> nums = new java.util.ArrayList<>(java.util.Arrays.asList(1, 2));"
                        + "nums.replaceAll(x -> x + 10);"
                        + "System.out.println(nums);");
        assertEquals("[11, 12]", out);
    }
    @Test
    public void nonExhaustiveSwitchExpressionFailsLoudly() {
        assertThrows(RuntimeException.class, () -> run(
                "Object o = 1.5;"
                        + "int r = switch (o) { case Integer i -> i; };"
                        + "System.out.println(r);"));
    }

}
