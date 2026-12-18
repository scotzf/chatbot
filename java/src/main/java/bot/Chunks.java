package bot;

import java.util.Iterator;
import java.util.List;

/** A reply arriving piece by piece. close() stops it early (Ctrl+C). */
public interface Chunks extends Iterator<String>, AutoCloseable {

    /** Thrown by hasNext() once the reply was stopped with close(). */
    final class Cancelled extends RuntimeException {
        public Cancelled() {
            super("stopped", null, false, false);
        }
    }

    @Override
    void close();

    /** A reply that is already complete. */
    static Chunks of(String... pieces) {
        Iterator<String> it = List.of(pieces).iterator();
        return new Chunks() {
            public boolean hasNext() {
                return it.hasNext();
            }

            public String next() {
                return it.next();
            }

            public void close() {}
        };
    }
}
