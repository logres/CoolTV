package com.gathin.tvhome;

import java.util.concurrent.Executor;
import java.util.function.Consumer;
import java.util.function.Supplier;

/** Each UI target owns a request. Try the visible cover first, then promote only its own full frame. */
final class PreviewRequest<T> {
    private final Executor ui;
    private volatile int generation;

    PreviewRequest(Executor ui) { this.ui = ui; }

    void cancel() { generation++; }

    void show(T cover, Executor worker, Supplier<T> load, Consumer<T> render) {
        int id = ++generation;
        if (cover != null) render.accept(cover);
        worker.execute(() -> {
            if (id != generation) return;
            T frame = load.get();
            if (frame != null && id == generation)
                ui.execute(() -> { if (id == generation) render.accept(frame); });
        });
    }
}
