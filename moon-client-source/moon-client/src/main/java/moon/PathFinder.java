package moon;

import java.util.*;

/** Small A* over block cells. Walking steps up 1 / drops 3; flying moves in all six directions. */
public final class PathFinder {
    public interface Grid { boolean passable(int x, int y, int z); boolean solid(int x, int y, int z); }
    public record Node(int x, int y, int z) {}
    private record Entry(Node node, double cost, double score) {}

    private static boolean room(Grid g, int x, int y, int z) {
        return g.passable(x, y, z) && g.passable(x, y + 1, z);
    }

    public static boolean standable(Grid g, Node n, boolean fly) {
        return room(g, n.x, n.y, n.z) && (fly || g.solid(n.x, n.y - 1, n.z));
    }

    /** Returns the steps after start, an empty list if already there, or null if unreachable. */
    public static List<Node> find(Grid g, Node start, Node goal, boolean fly, int limit) {
        PriorityQueue<Entry> open = new PriorityQueue<>(Comparator.comparingDouble(Entry::score));
        Map<Node, Double> best = new HashMap<>();
        Map<Node, Node> parent = new HashMap<>();
        open.add(new Entry(start, 0, 0));
        best.put(start, 0.0);
        int expanded = 0;
        while (!open.isEmpty() && expanded++ < limit) {
            Entry e = open.poll();
            Node n = e.node;
            if (e.cost > best.get(n)) continue;
            if (n.equals(goal)) {
                LinkedList<Node> path = new LinkedList<>();
                for (Node at = n; !at.equals(start); at = parent.get(at)) path.addFirst(at);
                return path;
            }
            for (Node next : neighbours(g, n, fly)) {
                double cost = e.cost + Math.abs(next.x - n.x) + Math.abs(next.z - n.z) + 1.3 * Math.abs(next.y - n.y);
                if (cost < best.getOrDefault(next, Double.MAX_VALUE)) {
                    best.put(next, cost);
                    parent.put(next, n);
                    double h = Math.abs(next.x - goal.x) + Math.abs(next.y - goal.y) + Math.abs(next.z - goal.z);
                    open.add(new Entry(next, cost, cost + h));
                }
            }
        }
        return null;
    }

    private static List<Node> neighbours(Grid g, Node n, boolean fly) {
        List<Node> out = new ArrayList<>(6);
        int[][] sides = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};
        for (int[] s : sides) {
            int x = n.x + s[0], z = n.z + s[1];
            if (fly) {
                if (room(g, x, n.y, z)) out.add(new Node(x, n.y, z));
                continue;
            }
            if (room(g, x, n.y, z)) {
                for (int drop = 0; drop <= 3; drop++) {
                    if (g.solid(x, n.y - drop - 1, z)) { out.add(new Node(x, n.y - drop, z)); break; }
                    if (!g.passable(x, n.y - drop - 1, z)) break;
                }
            } else if (g.passable(n.x, n.y + 2, n.z) && room(g, x, n.y + 1, z) && g.solid(x, n.y, z)) {
                out.add(new Node(x, n.y + 1, z));
            }
        }
        if (fly) {
            if (g.passable(n.x, n.y + 2, n.z)) out.add(new Node(n.x, n.y + 1, n.z));
            if (g.passable(n.x, n.y - 1, n.z)) out.add(new Node(n.x, n.y - 1, n.z));
        }
        return out;
    }
}
