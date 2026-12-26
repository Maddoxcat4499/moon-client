import moon.*;
import java.util.*;

public class PureTest {
    static void check(boolean ok, String what) { if (!ok) throw new AssertionError(what); }

    public static void main(String[] args) {
        Random r = new Random(1);
        for (int size : new int[] {1, 2, 4, 5, 16, 17, 33, 500}) {
            int bits = BitUnpack.bitsFor(size), n = 1000;
            long[] data = new long[(n * bits + 63) / 64];
            int[] values = new int[n];
            for (int i = 0; i < n; i++) {
                values[i] = r.nextInt(size);
                for (int b = 0; b < bits; b++) {
                    long at = (long) i * bits + b;
                    if ((values[i] >> b & 1) != 0) data[(int) (at / 64)] |= 1L << (at % 64);
                }
            }
            for (int i = 0; i < n; i++) check(BitUnpack.get(data, bits, i) == values[i], "unpack " + size);
        }

        // flat floor at y=0 with a two-high wall at x=2, open only at z=5
        PathFinder.Grid grid = new PathFinder.Grid() {
            boolean wall(int x, int y, int z) { return x == 2 && (y == 1 || y == 2) && z != 5; }
            public boolean passable(int x, int y, int z) { return y > 0 && !wall(x, y, z); }
            public boolean solid(int x, int y, int z) { return !passable(x, y, z); }
        };
        var start = new PathFinder.Node(0, 1, 0);
        var goal = new PathFinder.Node(4, 1, 0);
        var walk = PathFinder.find(grid, start, goal, false, 5000);
        check(walk != null && walk.contains(new PathFinder.Node(2, 1, 5)), "walks through gap");
        var fly = PathFinder.find(grid, start, goal, true, 5000);
        check(fly != null && fly.size() < walk.size(), "flies over");

        Humanizer h = new Humanizer();
        for (Humanizer.Style style : Humanizer.Style.values()) {
            h.style = style;
            h.reset();
            float yaw = 0, pitch = 0;
            for (int i = 0; i < 100; i++) { float[] a = h.turn(yaw, pitch, 170, 45); yaw = a[0]; pitch = a[1]; }
            check(Math.abs(Humanizer.wrap(170 - yaw)) < 1 && Math.abs(45 - pitch) < 1, "camera settles " + style);
            for (int i = 0; i < 500; i++) check(h.delay(false, false, false) >= 1, "delay");
        }
        System.out.println("All pure-logic tests passed");
    }
}
