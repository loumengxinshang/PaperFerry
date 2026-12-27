package lab.ns2;

import java.io.File;
import lab.ns2.Catalog.Volume;
import org.json.JSONObject;
import static lab.ns2.Records.obj;

/** Exercise the production scanner, index, JSON store and sessions without reader files. */
final class SampleShelf {
    final Library library;
    final Volume volume;
    final String book;

    SampleShelf(File root) throws Exception {
        library = new Library(root, new Reading.Engine() {
            public Reading.Document open(Volume v) {
                return new Reading.Document() {
                    public int count() { return 20; }
                    public int[] size(int page) {
                        if (page < 1 || page > count()) throw new AssertionError("page " + page);
                        return page == 4 ? new int[]{1200, 800} : new int[]{800, 1200};
                    }
                    public void close() {}
                };
            }
            public byte[] jpeg(Volume v, Reading.Render spec) {
                throw new AssertionError("Metadata or progress read decoded a page");
            }
        });
        library.update(new ImportTest.Files("PDF单页/01.pdf").scan("样书", Catalog.AUTO, library.index));
        volume = library.index.volumes.values().iterator().next();
        book = volume.edition.book.id;
    }

    Library reopen() {
        return new Library(library.root, library.engine);
    }

    JSONObject plan(int seq, int page) {
        return obj("vol", volume.id, "seq", seq, "page", page);
    }

    JSONObject display(int seq, int page) {
        return obj("seq", seq, "order", seq, "page", page);
    }

    void save(int page) throws Exception {
        ReaderSession reader = new ReaderSession(library, "phone");
        try {
            reader.plan(plan(1, page));
            if (!reader.display(display(1, page)).getBoolean("saved")) throw new AssertionError("save");
        } finally {
            reader.close();
        }
    }
}
