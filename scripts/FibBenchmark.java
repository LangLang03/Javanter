/** Recursive Fibonacci benchmark. Run this source with either Javanter or javac. */
public class FibBenchmark {
    static int fib(int n) {
        if (n < 2) return n;
        return fib(n - 1) + fib(n - 2);
    }

    public static void main(String[] args) {
        int n = args.length == 0 ? 35 : Integer.parseInt(args[0]);
        long start = System.nanoTime();
        int result = fib(n);
        long elapsed = System.nanoTime() - start;
        System.out.println("fib(" + n + ") = " + result);
        System.out.println("time = " + elapsed / 1_000_000.0 + " ms");
    }
}
