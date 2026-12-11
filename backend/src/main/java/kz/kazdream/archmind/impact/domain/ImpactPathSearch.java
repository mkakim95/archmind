package kz.kazdream.archmind.impact.domain;

import java.nio.ByteBuffer;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import kz.kazdream.archmind.impact.domain.ImpactGraph.Edge;
import kz.kazdream.archmind.impact.domain.ImpactGraph.Path;
import kz.kazdream.archmind.impact.domain.ImpactGraph.PathPage;
import kz.kazdream.archmind.impact.domain.ImpactGraph.Position;
import kz.kazdream.archmind.impact.domain.ImpactGraph.Traversal;

/** Per-request, resumable traversal. A cursor stores sibling offsets in the current DFS stack. */
final class ImpactPathSearch {

    private static final class Frame {
        final Position at;
        final List<Edge> options;
        int offset;

        Frame(Position at, List<Edge> options) {
            this.at = at;
            this.options = options;
        }
    }

    private final Traversal traversal;
    private final UUID target;
    private final ArrayDeque<Frame> stack = new ArrayDeque<>();
    private final Set<UUID> services = new HashSet<>();
    private final Set<UUID> resources = new HashSet<>();

    ImpactPathSearch(Traversal traversal, UUID target, String cursor) {
        this.traversal = traversal;
        this.target = target;
        stack.add(new Frame(null, traversal.reverseOptions(null, target)));
        if (cursor != null && !cursor.isEmpty()) {
            restore(cursor);
        }
    }

    PathPage page(int limit, int workLimit) {
        List<Path> paths = new ArrayList<>();
        int work = 0;
        while (!stack.isEmpty()) {
            Frame frame = stack.getLast();
            if (frame.offset == frame.options.size()) {
                stack.removeLast();
                if (frame.at != null) {
                    visited(frame.at).remove(frame.at.vertexId());
                }
                continue;
            }
            if (work++ >= workLimit) {
                return new PathPage(List.copyOf(paths), cursor(), true);
            }
            Position next = traversal.retreat(frame.at, frame.options.get(frame.offset++), target);
            if (next == null || visited(next).contains(next.vertexId())) {
                continue;
            }
            if (traversal.atRoot(next)) {
                if (paths.size() == limit) {
                    frame.offset--; // Leave the first result of the following page unconsumed.
                    return new PathPage(List.copyOf(paths), cursor(), false);
                }
                paths.add(path(next));
            } else {
                push(next);
            }
        }
        return new PathPage(List.copyOf(paths), null, false);
    }

    private Path path(Position end) {
        List<Edge> edges = new ArrayList<>(stack.size());
        List<Integer> gaps = new ArrayList<>();
        edges.add(end.edge());
        var ordered = stack.descendingIterator();
        while (ordered.hasNext()) {
            Frame frame = ordered.next();
            if (frame.at != null) {
                if (frame.at.atService()) {
                    // The index grounds both interactions independently. Their internal
                    // connection at the intermediate service still needs verification.
                    gaps.add(edges.size());
                }
                edges.add(frame.at.edge());
            }
        }
        return new Path(List.copyOf(edges), List.copyOf(gaps));
    }

    private Set<UUID> visited(Position position) {
        return position.atService() ? services : resources;
    }

    private void push(Position position) {
        visited(position).add(position.vertexId());
        stack.addLast(new Frame(position, traversal.reverseOptions(position, target)));
    }

    private String cursor() {
        ByteBuffer offsets = ByteBuffer.allocate(stack.size() * Integer.BYTES);
        for (Frame frame : stack) {
            offsets.putInt(frame.offset);
        }
        return Base64.getUrlEncoder().withoutPadding().encodeToString(offsets.array());
    }

    private void restore(String cursor) {
        ByteBuffer offsets = ByteBuffer.wrap(Base64.getUrlDecoder().decode(cursor));
        if (!offsets.hasRemaining() || offsets.remaining() % Integer.BYTES != 0) {
            throw invalidCursor();
        }
        while (offsets.hasRemaining()) {
            Frame frame = stack.getLast();
            frame.offset = offsets.getInt();
            if (frame.offset < 0 || frame.offset > frame.options.size()) {
                throw invalidCursor();
            }
            if (offsets.hasRemaining()) {
                if (frame.offset == 0) {
                    throw invalidCursor();
                }
                Position next = traversal.retreat(frame.at, frame.options.get(frame.offset - 1), target);
                if (next == null || visited(next).contains(next.vertexId()) || traversal.atRoot(next)) {
                    throw invalidCursor();
                }
                push(next);
            }
        }
    }

    private IllegalArgumentException invalidCursor() {
        return new IllegalArgumentException("Invalid impact path cursor");
    }
}
