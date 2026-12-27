package lab.ns2;

import java.util.concurrent.*;
import org.json.JSONObject;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import static org.junit.Assert.*;
import static java.util.concurrent.TimeUnit.SECONDS;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 35)
public class ReaderConcurrencyTest {
    @Rule public TemporaryFolder folder = new TemporaryFolder();
    private SampleShelf shelf;
    private Library db;

    @Before public void setUp() throws Exception {
        shelf = new SampleShelf(folder.newFolder());
        db = shelf.library;
    }

    private JSONObject[] race(ExecutorService pool, ReaderSession a, int left, ReaderSession b, int right)
            throws Exception {
        CyclicBarrier start = new CyclicBarrier(2);
        Future<JSONObject> first = pool.submit(() -> {
            start.await(10, SECONDS);
            return a.display(shelf.display(1, left));
        });
        Future<JSONObject> second = pool.submit(() -> {
            start.await(10, SECONDS);
            return b.display(shelf.display(1, right));
        });
        return new JSONObject[]{first.get(15, SECONDS), second.get(15, SECONDS)};
    }

    @Test public void competingReadersCommitOnlyOneRevisionAndLoserSeesWinner() throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            int rounds = Boolean.getBoolean("paperferry.fullTests") ? 300 : 4;
            for (int n = 0; n < rounds; n++) {
                // Disjoint pages across consecutive rounds, so neither can be a no-op.
                int left = 1 + n % 8, right = left + 10;
                ReaderSession phone = new ReaderSession(db, "phone");
                ReaderSession ns = new ReaderSession(db, "ns");
                long base = db.revision(shelf.book);
                assertEquals(base, phone.plan(shelf.plan(1, left)).getLong("base"));
                assertEquals(base, ns.plan(shelf.plan(1, right)).getLong("base"));
                JSONObject[] result = race(pool, phone, left, ns, right);
                int winner = result[0].optBoolean("saved") ? 0 : 1;
                JSONObject saved = result[winner], rejected = result[1 - winner];
                assertTrue(saved.getBoolean("saved"));
                assertFalse(saved.optBoolean("conflict"));
                assertTrue(rejected.getBoolean("conflict"));
                assertFalse(rejected.optBoolean("saved"));
                assertEquals(base + 1, saved.getLong("rev"));
                assertEquals(base + 1, rejected.getLong("rev"));
                String writer = winner == 0 ? phone.id : ns.id;
                int page = winner == 0 ? left : right;
                assertEquals(writer, rejected.getJSONObject("last").getString("writer"));
                assertEquals(page, rejected.getJSONObject("last").getInt("page"));
                phone.close();
                ns.close();
                Library reopened = shelf.reopen();
                assertEquals(base + 1, reopened.revision(shelf.book));
                assertEquals(writer, reopened.last(shelf.book).getString("writer"));
                assertEquals(page, reopened.position(shelf.volume).getInt("page"));
            }
        } finally {
            pool.shutdownNow();
            assertTrue(pool.awaitTermination(10, SECONDS));
        }
    }

    @Test public void identicalConcurrentDisplaysShareOneReceiptAndCannotChangeItsPage() throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(2);
        ReaderSession reader = new ReaderSession(db, "ns");
        try {
            reader.plan(shelf.plan(1, 8));
            JSONObject[] result = race(pool, reader, 8, reader, 8);
            for (JSONObject receipt : result) {
                assertTrue(receipt.getBoolean("saved"));
                assertEquals(1, receipt.getLong("rev"));
                assertEquals(8, receipt.getJSONObject("position").getInt("page"));
            }
            assertThrows(IllegalArgumentException.class, () -> reader.display(shelf.display(1, 9)));
            assertEquals(1, shelf.reopen().revision(shelf.book));
        } finally {
            reader.close();
            pool.shutdownNow();
            assertTrue(pool.awaitTermination(10, SECONDS));
        }
    }
}
