package com.gathin.tvhome;

import java.util.concurrent.Executor;
import java.util.function.Consumer;
import java.util.function.Supplier;

/** One screen-sized still. UI-thread requests can claim a finished or running prefetch.
 * Only the selected result is transferred to the view. Nothing here owns preview frames. */
final class WallpaperDecode<T> {
    private final Executor foreground, background, ui;
    private final Consumer<T> discard;
    private volatile Job<T> job;

    private static final class Job<T> {
        final String key;
        Consumer<T> wanted;
        T ready;

        Job(String key, Consumer<T> wanted) {
            this.key = key;
            this.wanted = wanted;
        }
    }

    WallpaperDecode(Executor foreground, Executor background, Executor ui, Consumer<T> discard) {
        this.foreground = foreground;
        this.background = background;
        this.ui = ui;
        this.discard = discard;
    }

    void warm(String key, Supplier<T> read) {
        if (job != null && (job.wanted != null || job.key.equals(key))) return;
        submit(key,read,null,background);
    }

    void select(String key, Supplier<T> read, Consumer<T> ready) {
        Job<T> next = job;
        if (next == null || !next.key.equals(key)) {
            submit(key,read,ready,foreground);
        } else if (next.ready != null) {
            job = null;
            ready.accept(next.ready);
        } else {
            next.wanted = ready;
        }
    }

    void trim() {
        if (job != null && job.wanted == null) cancel();
    }

    void cancel() {
        Job<T> old = job;
        job = null;
        if (old != null && old.ready != null) discard.accept(old.ready);
    }

    private void submit(String key, Supplier<T> read, Consumer<T> wanted, Executor worker) {
        cancel();
        Job<T> next = new Job<>(key,wanted);
        job = next;
        worker.execute(() -> {
            if (next != job) return;
            T result = read.get();
            ui.execute(() -> {
                if (next != job) {
                    if (result != null) discard.accept(result);
                } else if (next.wanted != null) {
                    job = null;
                    next.wanted.accept(result);
                } else if (result != null) {
                    next.ready = result;
                } else {
                    job = null;
                }
            });
        });
    }
}
