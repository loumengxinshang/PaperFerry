package lab.ns2;

import java.io.IOException;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.BitSet;
import java.util.Random;
import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import static lab.ns2.Records.obj;
import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 35)
public class ReadingRulesTest {
    @Rule public TemporaryFolder folder = new TemporaryFolder();

    @Test public void spreadNavigationKeepsCoverAndLandscapeSeparateAndNeverSkipsTheirNeighbors()
            throws Exception {
        SampleShelf shelf = new SampleShelf(folder.newFolder());
        try (Reading.Document doc = shelf.library.engine.open(shelf.volume)) {
            assertArrayEquals(new int[]{1}, Reading.group(doc, 1, true, 2));
            assertArrayEquals(new int[]{2, 3}, Reading.group(doc, 3, true, 2));
            assertArrayEquals(new int[]{4}, Reading.group(doc, 4, true, 2));
            assertArrayEquals(new int[]{5}, Reading.group(doc, 5, true, 2));
            assertArrayEquals(new int[]{20}, Reading.group(doc, 20, true, 2));
            assertArrayEquals(new int[]{19, 20}, Reading.group(doc, 20, true, 3));
            assertThrows(IllegalArgumentException.class, () -> Reading.group(doc, 0, true, 2));
            assertThrows(IllegalArgumentException.class, () -> Reading.group(doc, 21, true, 2));
        }
        ReaderSession reader = new ReaderSession(shelf.library, "ns");
        assertEquals(4, reader.plan(shelf.plan(1, 2).put("step", 1)).getInt("page"));
        assertEquals(2, reader.plan(shelf.plan(2, 4).put("step", -1)).getInt("page"));
        assertEquals(1, reader.plan(shelf.plan(3, 20).put("step", 1)).getInt("boundary"));
        assertEquals(-1, reader.plan(shelf.plan(4, 1).put("step", -1)).getInt("boundary"));
        assertEquals(0, shelf.library.revision(shelf.book));
    }

    @Test public void stripMetadataClampsAtBothEndsAndCannotSurviveHome() throws Exception {
        SampleShelf shelf = new SampleShelf(folder.newFolder());
        shelf.library.settings("ns", "", obj("layout", 4), false);
        ReaderSession reader = new ReaderSession(shelf.library, "ns");
        JSONObject plan = reader.plan(shelf.plan(1, 1));
        assertTrue(plan.getBoolean("continuous"));
        JSONArray ratios = plan.getJSONArray("ratios");
        assertEquals(1.5, ratios.getDouble(1), 0);
        assertEquals(0, ratios.getDouble(2), 0);
        JSONObject request = shelf.plan(1, 1).put("stamp", shelf.volume.stamp).put("total", 20);
        JSONObject first = reader.dimensions(request);
        assertEquals(1, first.getInt("start"));
        assertEquals(5, first.getJSONArray("sizes").length());
        assertEquals(2.0 / 3, first.getJSONArray("sizes").getDouble(3), 1e-6);
        JSONObject end = reader.dimensions(request.put("page", 20));
        assertEquals(16, end.getInt("start"));
        assertEquals(5, end.getJSONArray("sizes").length());
        reader.home(2);
        assertThrows(IllegalArgumentException.class, () -> reader.dimensions(request));
        assertThrows(IllegalArgumentException.class, () -> reader.display(shelf.display(1, 1)));
        assertEquals(0, shelf.library.revision(shelf.book));
    }

    @Test public void renderBoundsRejectDegenerateRegionsAndRespectRoundedPixelBudget() throws Exception {
        JSONObject prefs = obj("quality", 3, "pixels", 9000, "jpeg", 100);
        Reading.Render detail = new Reading.Render(1, 8192, prefs, 0, 0, 1, 1);
        assertEquals(4096, detail.edge);
        assertEquals(98, detail.compression);
        int[] square = detail.dimensions(5000, 5000, Long.MAX_VALUE);
        assertTrue((long)square[0] * square[1] <= 2_100_000);
        assertTrue(Math.abs(square[0] - square[1]) <= 1);
        assertArrayEquals(new int[]{1, 1}, detail.dimensions(1, 1, 1));
        assertThrows(IOException.class, () -> detail.dimensions(0, 5, 99));
        assertThrows(IOException.class, () -> detail.dimensions(10, 10, 0));
        assertThrows(IllegalArgumentException.class, () -> new Reading.Render(1, 96, prefs, .5, .5));
        assertThrows(IllegalArgumentException.class, () -> new Reading.Render(1, 96, prefs, Double.NaN, 1));
        assertThrows(IllegalArgumentException.class, () -> new Reading.Render(1, 96, prefs, .6, 0, .5, 1));
    }

    @Test public void settingsRejectNullFractionalAndWrongDeviceValuesBeforePersisting() throws Exception {
        Library db = new Library(folder.newFolder(), null);
        db.settings("ns", "", obj("stripZoom", 50, "windowNotice", 3), false);
        long version = db.preferenceVersion;
        for (Object invalid : new Object[]{JSONObject.NULL, "100", 100.5, 49, 401}) {
            assertThrows(IllegalArgumentException.class,
                    () -> db.settings("ns", "", obj("windowNotice", 0, "stripZoom", invalid), false));
        }
        assertThrows(IllegalArgumentException.class, () -> db.settings("phone", "", obj("layout", 4), false));
        assertThrows(IllegalArgumentException.class, () -> db.settings("ns", "", obj("brightness", 50), false));
        assertEquals(version, db.preferenceVersion);
        JSONObject saved = new Library(db.root, null).prefs("ns", "");
        assertEquals(50, saved.getInt("stripZoom"));
        assertEquals(3, saved.getInt("windowNotice"));
    }

    @Test public void outOfOrderOverlappingIntervalsMatchIndependentSecondBySecondCount() {
        LocalDate day = LocalDate.of(2024, 2, 29);
        long midnight = day.atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli();
        String book = Catalog.key("fixture");
        Random random = new Random(220);
        ReadingTime time = new ReadingTime();
        BitSet phone = new BitSet(), ns = new BitSet();
        int samples = Boolean.getBoolean("paperferry.fullTests") ? 20000 : 150;
        for (int i = 0; i < samples; i++) {
            boolean mobile = random.nextBoolean();
            String device = mobile ? "phone" : "ns";
            int start = random.nextInt(3600), length = 1 + random.nextInt(7);
            time.beat(device, device, book, midnight + start * 1000L, true, 0);
            time.beat(device, device, book, midnight + (start + length) * 1000L, false, 0);
            if (length <= 6) (mobile ? phone : ns).set(start, start + length);
        }
        ReadingTime.Summary summary = ReadingTime.parse(time.export()).summary(book, day);
        assertEquals(phone.cardinality(), summary.phone);
        assertEquals(ns.cardinality(), summary.ns);
        phone.or(ns);
        assertEquals(phone.cardinality(), summary.total);
        assertEquals(summary.total, summary.today);
    }
}
