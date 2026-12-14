/** Time each loop separately. Run this source with either Javanter or javac. */
public class AccessBenchmark {
    long total;

    int addOne(int value) {
        return value + 1;
    }

    public static void main(String[] args) {
        int n = args.length == 0 ? 1_000_000 : Integer.parseInt(args[0]);
        if (n < 0) throw new IllegalArgumentException("Negative array length");
        AccessBenchmark counter = new AccessBenchmark();
        long sum = 0;
        long start = System.nanoTime();
        for (int i = 0; i < n; i++) {
            sum += counter.addOne(i);
        }
        System.out.println("method " + (System.nanoTime() - start) / 1_000_000.0 + " ms, sum = " + sum);
        start = System.nanoTime();
        for (int i = 0; i < n; i++) {
            counter.total += i;
        }
        System.out.println("field " + (System.nanoTime() - start) / 1_000_000.0 + " ms, sum = " + counter.total);
        int[] values = new int[n];
        sum = 0;
        start = System.nanoTime();
        for (int i = 0; i < values.length; i++) {
            values[i] = i;
            sum += values[i];
        }
        System.out.println("array " + (System.nanoTime() - start) / 1_000_000.0 + " ms, sum = " + sum);
        sum = 0;
        start = System.nanoTime();
        for (int value : values) {
            sum += value;
        }
        System.out.println("foreach " + (System.nanoTime() - start) / 1_000_000.0 + " ms, sum = " + sum);
        sum = 0;
        start = System.nanoTime();
        for (int i = 0; i < n; i++) {
            sum += Math.abs(-i);
        }
        System.out.println("host " + (System.nanoTime() - start) / 1_000_000.0 + " ms, sum = " + sum);
    }
}
