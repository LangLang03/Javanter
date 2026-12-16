/** Compare several Fibonacci implementations at n = 35. Run with Javanter or javac. */
public class FibMethodsBenchmark {
    static long recursive(int n) {
        if (n < 2) return n;
        return recursive(n - 1) + recursive(n - 2);
    }

    static long tail(int n, long a, long b) {
        if (n == 0) return a;
        return tail(n - 1, b, a + b);
    }

    static long iterative(int n) {
        long a = 0;
        long b = 1;
        for (int i = 0; i < n; i++) {
            long next = a + b;
            a = b;
            b = next;
        }
        return a;
    }

    static long memoRec(int n, long[] cache) {
        if (n < 2) return n;
        if (cache[n] != 0) return cache[n];
        long value = memoRec(n - 1, cache) + memoRec(n - 2, cache);
        cache[n] = value;
        return value;
    }

    static long memo(int n) {
        long[] cache = new long[n + 1];
        return memoRec(n, cache);
    }

    static long[] fibPair(int n) {
        if (n == 0) {
            return new long[]{0, 1};
        }
        long[] p = fibPair(n >> 1);
        long a = p[0];
        long b = p[1];
        long c = a * (2 * b - a);
        long d = a * a + b * b;
        if ((n & 1) == 0) {
            return new long[]{c, d};
        }
        return new long[]{d, c + d};
    }

    static long fastDoubling(int n) {
        return fibPair(n)[0];
    }

    static long matrix(int n) {
        long ra = 1, rb = 0, rc = 0, rd = 1;
        long ba = 1, bb = 1, bc = 1, bd = 0;
        int e = n;
        while (e > 0) {
            if ((e & 1) == 1) {
                long na = ra * ba + rb * bc;
                long nb = ra * bb + rb * bd;
                long nc = rc * ba + rd * bc;
                long nd = rc * bb + rd * bd;
                ra = na;
                rb = nb;
                rc = nc;
                rd = nd;
            }
            long qa = ba * ba + bb * bc;
            long qb = ba * bb + bb * bd;
            long qc = bc * ba + bd * bc;
            long qd = bc * bb + bd * bd;
            ba = qa;
            bb = qb;
            bc = qc;
            bd = qd;
            e >>= 1;
        }
        return rb;
    }

    static long call(int mode, int n) {
        switch (mode) {
            case 0: return iterative(n);
            case 1: return tail(n, 0, 1);
            case 2: return memo(n);
            case 3: return fastDoubling(n);
            case 4: return matrix(n);
            default: throw new IllegalArgumentException("bad mode " + mode);
        }
    }

    static void bench(String name, int mode, int n) {
        long expected = iterative(n);
        long warm = call(mode, n);
        if (warm != expected) {
            throw new IllegalStateException(name + " returned " + warm + ", expected " + expected);
        }
        long batch = 1000;
        long calls = 0;
        long total = 0;
        long start = System.nanoTime();
        long elapsed = 0;
        while (elapsed < 300_000_000L && calls < 200_000_000L) {
            for (int i = 0; i < batch; i++) {
                total += call(mode, n);
            }
            calls += batch;
            elapsed = System.nanoTime() - start;
        }
        System.out.println(name + "(" + n + "): result=" + warm
                + ", calls=" + calls
                + ", total=" + (elapsed / 1_000_000.0) + " ms"
                + ", avg=" + (elapsed / (double) calls) + " ns/call"
                + ", sum=" + total);
    }

    public static void main(String[] args) {
        int n = args.length == 0 ? 35 : Integer.parseInt(args[0]);
        System.out.println("=== recursive ===");
        long start = System.nanoTime();
        long result = recursive(n);
        long elapsed = System.nanoTime() - start;
        System.out.println("recursive(" + n + "): result=" + result
                + ", total=" + (elapsed / 1_000_000.0) + " ms"
                + ", avg=" + (elapsed / 1_000_000.0) + " ms/call");
        System.out.println("=== linear and log-time methods ===");
        bench("iterative", 0, n);
        bench("tail", 1, n);
        bench("memo", 2, n);
        bench("fastDoubling", 3, n);
        bench("matrix", 4, n);
    }
}
