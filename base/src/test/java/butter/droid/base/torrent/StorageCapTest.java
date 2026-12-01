package butter.droid.base.torrent;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;

public class StorageCapTest {

    private static final long MB = 1024 * 1024;

    @Rule
    public TemporaryFolder tmp = new TemporaryFolder();

    private File torrent(String name, long sizeMb, long modified) throws IOException {
        File dir = new File(tmp.getRoot(), name);
        assertTrue(dir.mkdirs());
        File video = new File(dir, "video.mkv");
        try (RandomAccessFile f = new RandomAccessFile(video, "rw")) {
            f.write(new byte[(int) (sizeMb * MB)]);
        }
        assertTrue(video.setLastModified(modified));
        return dir;
    }

    @Test
    public void underLimitDeletesNothing() throws IOException {
        File a = torrent("a", 2, 1000);
        File b = torrent("b", 2, 2000);
        assertEquals(0, StorageCap.enforce(tmp.getRoot(), null, 0, 10 * MB, 0));
        assertTrue(a.exists());
        assertTrue(b.exists());
    }

    @Test
    public void deletesOldestFirstUntilUnderLimit() throws IOException {
        File oldest = torrent("oldest", 3, 1000);
        File middle = torrent("middle", 3, 2000);
        File newest = torrent("newest", 3, 3000);
        // 9 MB stored, limit 7 MB -> removing the oldest 3 MB is enough
        StorageCap.enforce(tmp.getRoot(), null, 0, 7 * MB, 0);
        assertFalse(oldest.exists());
        assertTrue(middle.exists());
        assertTrue(newest.exists());
    }

    @Test
    public void makesRoomForActiveTorrentAndNeverDeletesIt() throws IOException {
        File active = torrent("active", 2, 500); // oldest on disk, but it is streaming
        File old = torrent("old", 3, 1000);
        File recent = torrent("recent", 3, 2000);
        // 8 MB stored + 4 MB still to download, limit 10 MB -> need 2 MB: delete "old" only
        StorageCap.enforce(tmp.getRoot(), active, 4 * MB, 10 * MB, 0);
        assertTrue(active.exists());
        assertFalse(old.exists());
        assertTrue(recent.exists());
    }

    @Test
    public void unlimitedOnlyReactsToLowFreeSpace() throws IOException {
        File a = torrent("a", 1, 1000);
        assertEquals(0, StorageCap.enforce(tmp.getRoot(), null, 0, 0, 0));
        assertTrue(a.exists());
        // Demand more free space than the disk can have -> everything but the active torrent goes
        StorageCap.enforce(tmp.getRoot(), null, 0, 0, Long.MAX_VALUE / 2);
        assertFalse(a.exists());
    }
}
