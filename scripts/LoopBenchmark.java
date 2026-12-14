/** Run the same source with Javanter and javac. Time only the loop in each process. */
public class LoopBenchmark {
    public static void main(String[] args) {
        int end = args.length == 0 ? 1_000_000_000 : Integer.parseInt(args[0]);
        if (end < 0 || end == Integer.MAX_VALUE) {
            throw new IllegalArgumentException("The inclusive limit must be between 0 and 2147483646");
        }
        long sum = 0;
        long start = System.nanoTime();
        for (int i = 0; i <= end; i++) {
            sum += i;
        }
        long elapsed = System.nanoTime() - start;
        System.out.println("sum = " + sum);
        System.out.println("loop = " + elapsed / 1_000_000.0 + " ms");
    }
}
