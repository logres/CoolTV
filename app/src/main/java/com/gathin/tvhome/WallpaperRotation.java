package com.gathin.tvhome;

import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Random;

final class WallpaperRotation {
    /** Playback orders persisted in config.json (wallpaper_order). */
    static final String ORDER_SEQUENTIAL = "sequential";
    static final String ORDER_SHUFFLE = "shuffle";

    static boolean validOrder(String order) {
        return ORDER_SEQUENTIAL.equals(order) || ORDER_SHUFFLE.equals(order);
    }

    static List<File> images(File directory) {
        List<File> result = new ArrayList<>();
        File[] entries = directory == null ? null : directory.listFiles();
        if (entries == null) return result;
        Arrays.sort(entries, Comparator.comparing(File::getName));
        for (File entry : entries) {
            if (eligible(entry)) {
                result.add(entry);
                if (result.size() == 100) break;
            }
        }
        return result;
    }

    private static boolean eligible(File file) {
        String name = file.getName().toLowerCase(Locale.ROOT);
        if (!(name.endsWith(".jpg") || name.endsWith(".jpeg")
                || name.endsWith(".png") || name.endsWith(".webp")) || !file.isFile()) return false;
        long bytes = file.length();
        return bytes > 0 && bytes <= 10 * 1024 * 1024;
    }

    /** Most OSS selections have no same-named local file. Avoid enumerating the entire
     *  legacy directory on a miss; on a hit keep its exact case, order and 100-file cap. */
    static File findLocal(File directory, String name) {
        if (name == null || !name.equals(new File(name).getName()) || !new File(directory, name).isFile()) {
            return null;
        }
        // Below the limit no sibling can displace this picture. Match spelling even on
        // case-insensitive storage, without sorting and stat-ing every other image per key.
        String[] entries = directory.list();
        if (entries == null) return null;
        if (entries.length <= 100) {
            File chosen = new File(directory,name);
            return Arrays.asList(entries).contains(name) && eligible(chosen) ? chosen : null;
        }
        return find(images(directory), name);
    }

    static File find(List<File> images, String name) {
        for (File image : images) if (image.getName().equals(name)) return image;
        return null;
    }

    static File pick(List<File> images, String previous, Random random) {
        List<File> candidates = new ArrayList<>(images);
        if (candidates.size() > 1) candidates.removeIf(image -> image.getName().equals(previous));
        return candidates.isEmpty() ? null : candidates.get(random.nextInt(candidates.size()));
    }

    /**
     * The next picture in the sorted collection, wrapping to the first at the end. The list from
     * {@link #images(File)} is sorted by filename, so this is a stable order across restarts. A
     * previous name that is no longer in the collection starts again at the first picture.
     */
    static File next(List<File> images, String previous) {
        if (images.isEmpty()) return null;
        for (int i = 0; i < images.size(); i++) {
            if (images.get(i).getName().equals(previous)) {
                return images.get((i + 1) % images.size());
            }
        }
        return images.get(0);
    }

    /** Picks the next picture for {@code order}; an unknown order keeps the historical shuffle. */
    static File pick(List<File> images, String previous, String order, Random random) {
        return ORDER_SEQUENTIAL.equals(order) ? next(images, previous) : pick(images, previous, random);
    }

    static boolean due(long previous, long now, long interval) {
        return interval > 0 && (previous == 0 || now < previous || now - previous >= interval);
    }
}
