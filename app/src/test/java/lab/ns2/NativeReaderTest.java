package lab.ns2;

import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Rect;
import android.net.Uri;
import android.view.KeyEvent;
import android.view.View;
import android.view.WindowManager;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.TimeUnit;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;
import org.robolectric.annotation.LooperMode;
import org.robolectric.util.ReflectionHelpers;
import static lab.ns2.Records.obj;
import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 35, qualifiers = "w360dp-h640dp-mdpi")
@LooperMode(LooperMode.Mode.PAUSED)
public class NativeReaderTest {
    private PhoneStore store;
    private Context context;

    @Before public void isolate() {
        ReflectionHelpers.setStaticField(PhoneStore.class, "shared", null);
        context = RuntimeEnvironment.getApplication();
    }

    @After public void close() throws Exception {
        if (store == null) return;
        store.reads.shutdownNow();
        store.scan.shutdownNow();
        store.covers.shutdownNow();
        store.io.shutdown();
        assertTrue(store.io.awaitTermination(10, TimeUnit.SECONDS));
        ReflectionHelpers.setStaticField(PhoneStore.class, "shared", null);
    }

    private Scan.Node page(String name, int color) {
        Bitmap bitmap = Bitmap.createBitmap(120, 180, Bitmap.Config.ARGB_8888);
        bitmap.eraseColor(color);
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, bytes));
        bitmap.recycle();
        Uri uri = Uri.parse("content://lab.ns2.fixture/" + name);
        shadowOf(context.getContentResolver()).registerInputStreamSupplier(uri,
                () -> new ByteArrayInputStream(bytes.toByteArray()));
        return new Scan.Node(Catalog.key(name), uri.toString(), name, false, bytes.size(), 1);
    }

    private Intent comic() throws Exception {
        store = PhoneStore.get(context);
        Library db = store.await();
        List<Scan.Node> pages = Arrays.asList(page("01.png", Color.RED), page("02.png", Color.BLUE));
        Scan.Provider provider = new Scan.Provider() {
            public List<Scan.Node> children(String dir) { return pages; }
            public void bounds(Catalog.Entry entry) { entry.width = 120; entry.height = 180; }
        };
        Scan scan = new Scan(new Catalog.Source("tree", "样书", Catalog.AUTO), provider,
                db.index, false, (files, folders, skipped) -> {});
        db.update(scan.run(new Scan.Node("root", "", "样书", true, 0, 0)));
        db.settings("phone", "", obj("layout", 1), false);
        Catalog.Volume volume = db.index.volumes.values().iterator().next();
        assertEquals(2, volume.pages.size());
        return new Intent(context, ReaderActivity.class).putExtra("vol", volume.id).putExtra("page", 1);
    }

    private void draw(NativeReader reader, int page, int expectedColor) throws Exception {
        ImportTest.await(() -> reader.retry != null || reader.current.optInt("page") == page);
        assertNull(reader.banner.getText().toString(), reader.retry);
        Paper paper = reader.paper;
        Bitmap display = Bitmap.createBitmap(paper.getWidth(), paper.getHeight(), Bitmap.Config.ARGB_8888);
        try {
            paper.draw(new Canvas(display));
            assertEquals(expectedColor, display.getPixel(display.getWidth() / 2, display.getHeight() / 2));
        } finally {
            display.recycle();
        }
        ImportTest.await(() -> reader.session.frame.optInt("page") == page);
    }

    @Test @GraphicsMode(GraphicsMode.Mode.NATIVE)
    public void visibleComicStartsPhoneTimeAndPauseStopsIt() throws Exception {
        try (ActivityController<ReaderActivity> screen = Robolectric.buildActivity(ReaderActivity.class, comic()).setup()) {
            screen.windowFocusChanged(true);
            NativeReader reader = screen.get().reader;
            draw(reader, 1, Color.RED);
            assertTrue(screen.get().hasWindowFocus());
            reader.timePulse(true);
            String session = reader.session.id;
            ReadingTime time = reader.library.time;
            assertTrue("A focused, painted comic must start a phone reading interval",
                    store.io.submit(() -> time.tracking(session)).get(10, TimeUnit.SECONDS));
            screen.pause();
            assertFalse(store.io.submit(() -> time.tracking(session)).get(10, TimeUnit.SECONDS));
            assertEquals(0, screen.get().getWindow().getAttributes().flags
                    & WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        }
    }

    @Test @GraphicsMode(GraphicsMode.Mode.NATIVE)
    public void volumeKeyChangesRenderedPixelsAndSavesTheNewPageOnce() throws Exception {
        try (ActivityController<ReaderActivity> screen = Robolectric.buildActivity(ReaderActivity.class, comic()).setup()) {
            NativeReader reader = screen.get().reader;
            draw(reader, 1, Color.RED);
            String book = reader.current.getString("book");
            assertEquals(1, reader.library.last(book).getInt("page"));
            for (int action : new int[]{KeyEvent.ACTION_DOWN, KeyEvent.ACTION_UP}) {
                assertTrue(screen.get().dispatchKeyEvent(new KeyEvent(action, KeyEvent.KEYCODE_VOLUME_DOWN)));
            }
            draw(reader, 2, Color.BLUE);
            assertFalse(reader.holding);
            assertEquals(2, reader.library.last(book).getInt("page"));
            assertEquals(2, reader.library.revision(book));
        }
    }

    @Test public void bothRotationsMapPhysicalInsetsAndResetTranslation() {
        ReadingStage stage = new ReadingStage(context);
        Rect[] margins = {new Rect(1, 2, 3, 4), new Rect(2, 3, 4, 1), new Rect(4, 1, 2, 3)};
        for (int mode : new int[]{1, 2, 0}) {
            stage.rotateTo(mode);
            stage.measure(View.MeasureSpec.makeMeasureSpec(360, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(640, View.MeasureSpec.EXACTLY));
            stage.layout(0, 0, 360, 640);
            assertEquals(mode == 0 ? 360 : 640, stage.surface.getWidth());
            assertEquals(mode == 0 ? 640 : 360, stage.surface.getHeight());
            assertEquals(mode == 1 ? 360 : 0, stage.surface.getTranslationX(), 0);
            assertEquals(mode == 2 ? 640 : 0, stage.surface.getTranslationY(), 0);
            assertEquals(mode == 1 ? 90 : mode == 2 ? -90 : 0, stage.surface.getRotation(), 0);
            assertEquals(margins[mode], stage.margins(1, 2, 3, 4));
        }
    }
}
