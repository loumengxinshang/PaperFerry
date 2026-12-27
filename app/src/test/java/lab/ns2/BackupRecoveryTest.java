package lab.ns2;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import org.json.JSONObject;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import static java.nio.charset.StandardCharsets.UTF_8;
import static lab.ns2.Records.obj;
import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 35)
public class BackupRecoveryTest {
    @Rule public TemporaryFolder folder = new TemporaryFolder();
    private SampleShelf shelf;
    private Library db;
    private File store;

    @Before public void setUp() throws Exception {
        shelf = new SampleShelf(folder.newFolder());
        db = shelf.library;
        shelf.save(6);
        store = new File(db.root, "shelf.json");
    }

    @Test public void corruptShelfIsLockedUntilConfirmedRestoreAndOriginalIsKept() throws Exception {
        JSONObject good = db.backup(false);
        byte[] damaged = "{bad".getBytes(UTF_8);
        Files.write(store.toPath(), damaged);
        Library locked = shelf.reopen();
        assertTrue(locked.requiresDataRecovery());
        assertThrows(IllegalArgumentException.class, () -> locked.change(shelf.book, "favorite", true));
        assertEquals(1, locked.restore(good, false, false));
        locked.verifyFiles(good);
        assertTrue(locked.requiresDataRecovery());
        assertArrayEquals(damaged, Files.readAllBytes(store.toPath()));
        locked.restore(good, false, true);
        assertFalse(locked.requiresDataRecovery());
        assertEquals(6, shelf.reopen().last(shelf.book).getInt("page"));
        File[] originals = db.root.listFiles((dir, name) -> name.startsWith("shelf.json.damaged-"));
        assertNotNull(originals);
        assertEquals(1, originals.length);
        assertArrayEquals(damaged, Files.readAllBytes(originals[0].toPath()));
    }

    @Test public void previewRejectsFractionalPageCounts() throws Exception {
        JSONObject bad = db.backup(false);
        JSONObject row = bad.getJSONObject("books").getJSONObject(shelf.book);
        row.getJSONObject("last").put("total", 20.5);
        row.getJSONObject("positions").getJSONObject(shelf.volume.id).put("total", 20.5);
        assertThrows(IllegalArgumentException.class, () -> db.restore(bad, false, false));
    }

    @Test public void lastCannotReplaceVerifiedPdfCountWithDifferentTotal() throws Exception {
        JSONObject bad = db.backup(false);
        bad.getJSONObject("books").getJSONObject(shelf.book).getJSONObject("last").put("total", 21);
        assertThrows(IllegalArgumentException.class, () -> db.restore(bad, false, false));
        assertThrows(IllegalArgumentException.class, () -> db.restore(bad, false, true));
        assertEquals(20, shelf.reopen().last(shelf.book).getInt("total"));
    }

    @Test public void invalidLateFieldsCannotPartiallyRestoreEarlierProgress() throws Exception {
        JSONObject bad = db.backup(false);
        bad.getJSONObject("books").getJSONObject(shelf.book).put("marks", JSONObject.NULL);
        shelf.save(10);
        long rev = db.revision(shelf.book);
        byte[] before = Files.readAllBytes(store.toPath());
        assertThrows(IllegalArgumentException.class, () -> db.restore(bad, false, true));
        assertEquals(rev, db.revision(shelf.book));
        assertEquals(10, db.last(shelf.book).getInt("page"));
        assertArrayEquals(before, Files.readAllBytes(store.toPath()));
    }

    @Test public void failedWriteDoesNotAcknowledgeAndSameDisplayCanRetry() throws Exception {
        ReaderSession reader = new ReaderSession(db, "ns");
        reader.plan(shelf.plan(1, 12));
        File blocked = new File(db.root, "shelf.json.new");
        assertTrue(blocked.mkdir());
        long rev = db.revision(shelf.book);
        assertThrows(IOException.class, () -> reader.display(shelf.display(1, 12)));
        assertFalse(reader.frame.has("page"));
        assertEquals(rev, db.revision(shelf.book));
        assertEquals(6, shelf.reopen().last(shelf.book).getInt("page"));
        Files.delete(blocked.toPath());
        assertTrue(reader.display(shelf.display(1, 12)).getBoolean("saved"));
        assertEquals(rev + 1, db.revision(shelf.book));
        assertEquals(12, shelf.reopen().last(shelf.book).getInt("page"));
    }

    @Test public void damagedIndexRequiresExplicitRecoveryWithoutLosingProgress() throws Exception {
        File index = new File(db.root, "index.json");
        byte[] unknown = obj("schema", 999).toString().getBytes(UTF_8);
        Files.write(index.toPath(), unknown);
        Library locked = shelf.reopen();
        assertTrue(locked.requiresIndexRecovery());
        assertThrows(IllegalArgumentException.class, () -> locked.update(shelf.volume.source));
        assertArrayEquals(unknown, Files.readAllBytes(index.toPath()));
        locked.startIndexRecovery();
        locked.update(shelf.volume.source);
        Library restored = shelf.reopen();
        assertFalse(restored.requiresIndexRecovery());
        assertEquals(6, restored.last(shelf.book).getInt("page"));
    }
}
