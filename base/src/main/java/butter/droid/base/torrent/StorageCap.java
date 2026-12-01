/*
 * This file is part of Butter.
 *
 * Butter is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * Butter is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with Butter. If not, see <http://www.gnu.org/licenses/>.
 */

package butter.droid.base.torrent;

import android.content.Context;

import androidx.annotation.Nullable;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import butter.droid.base.content.preferences.Prefs;
import butter.droid.base.utils.FileUtils;
import butter.droid.base.utils.PrefUtils;
import timber.log.Timber;

/**
 * Keeps the torrent download directory under a user-configurable size.
 *
 * Each top-level entry of the download directory is one torrent. When the directory (plus whatever the
 * active torrent still has to download) would exceed the limit, or the device is running out of free space,
 * the least recently written torrents are deleted first. The torrent that is currently streaming is never
 * deleted.
 */
public final class StorageCap {

    /** Selectable limits in MB; 0 means unlimited. */
    public static final int[] LIMIT_OPTIONS_MB = {0, 1024, 2048, 4096, 8192, 16384, 32768, 65536};
    public static final int DEFAULT_LIMIT_MB = 4096;

    /** Always try to leave this much free space on the device, whatever the configured limit. */
    static final long MIN_FREE_BYTES = 512L * 1024 * 1024;

    private static final ExecutorService EXECUTOR = Executors.newSingleThreadExecutor();

    private StorageCap() {
    }

    public static int getLimitMb(Context context) {
        return PrefUtils.get(context, Prefs.STORAGE_LIMIT, DEFAULT_LIMIT_MB);
    }

    /** Human readable label for a limit, e.g. "4 GB"; {@code null} for unlimited. */
    @Nullable
    public static String formatLimit(int limitMb) {
        if (limitMb <= 0) {
            return null;
        }
        return (limitMb % 1024 == 0) ? (limitMb / 1024) + " GB" : limitMb + " MB";
    }

    /** Runs {@link #enforce} on a background thread. */
    public static void enforceAsync(final Context context, final File downloadDir, @Nullable final File keep,
                                    final long bytesStillNeeded) {
        final Context appContext = context.getApplicationContext();
        EXECUTOR.execute(new Runnable() {
            @Override
            public void run() {
                try {
                    enforce(appContext, downloadDir, keep, bytesStillNeeded);
                } catch (RuntimeException e) {
                    Timber.w(e, "Could not enforce download storage limit");
                }
            }
        });
    }

    /**
     * Deletes the oldest downloads until the configured limit and the minimum free space are respected.
     *
     * @param downloadDir      directory holding one entry per torrent
     * @param keep             entry that must not be deleted (the active torrent), may be {@code null}
     * @param bytesStillNeeded bytes the active torrent still has to write
     * @return number of bytes freed
     */
    public static long enforce(Context context, File downloadDir, @Nullable File keep, long bytesStillNeeded) {
        long limitBytes = getLimitMb(context) * 1024L * 1024L;
        return enforce(downloadDir, keep, Math.max(0, bytesStillNeeded), limitBytes, MIN_FREE_BYTES);
    }

    static synchronized long enforce(File downloadDir, @Nullable File keep, long bytesStillNeeded,
                                     long limitBytes, long minFreeBytes) {
        File[] children = downloadDir.listFiles();
        if (children == null || children.length == 0) {
            return 0;
        }

        List<Entry> candidates = new ArrayList<>();
        long total = 0;
        for (File child : children) {
            long size = sizeOf(child);
            total += size;
            if (keep != null && isSameOrInside(child, keep)) {
                continue;
            }
            candidates.add(new Entry(child, size, lastModified(child)));
        }

        long usable = downloadDir.getUsableSpace();
        long overLimit = limitBytes > 0 ? (total + bytesStillNeeded) - limitBytes : 0;
        long overFree = minFreeBytes - (usable - bytesStillNeeded);
        long toFree = Math.max(overLimit, overFree);
        if (toFree <= 0) {
            return 0;
        }

        Collections.sort(candidates); // oldest first
        long freed = 0;
        for (Entry entry : candidates) {
            if (freed >= toFree) {
                break;
            }
            Timber.i("Storage limit reached, removing old download %s (%d bytes)", entry.file.getName(), entry.size);
            FileUtils.recursiveDelete(entry.file);
            freed += entry.size;
        }

        if (freed < toFree) {
            Timber.w("Download storage limit exceeded by the active torrent alone (%d bytes over)", toFree - freed);
        }
        return freed;
    }

    private static boolean isSameOrInside(File entry, File keep) {
        String entryPath = entry.getAbsolutePath();
        String keepPath = keep.getAbsolutePath();
        return keepPath.equals(entryPath) || keepPath.startsWith(entryPath + File.separator)
                || entryPath.startsWith(keepPath + File.separator);
    }

    private static long sizeOf(File file) {
        if (file.isDirectory()) {
            long size = 0;
            File[] children = file.listFiles();
            if (children != null) {
                for (File child : children) {
                    size += sizeOf(child);
                }
            }
            return size;
        }
        return file.length();
    }

    private static long lastModified(File file) {
        long newest = file.lastModified();
        if (file.isDirectory()) {
            File[] children = file.listFiles();
            if (children != null) {
                for (File child : children) {
                    newest = Math.max(newest, lastModified(child));
                }
            }
        }
        return newest;
    }

    private static final class Entry implements Comparable<Entry> {
        final File file;
        final long size;
        final long lastModified;

        Entry(File file, long size, long lastModified) {
            this.file = file;
            this.size = size;
            this.lastModified = lastModified;
        }

        @Override
        public int compareTo(Entry other) {
            return Long.compare(lastModified, other.lastModified);
        }
    }
}
