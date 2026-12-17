package com.gathin.tvhome;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import org.junit.Test;
import static org.junit.Assert.*;

public class PreviewRequestTest {
    @Test public void visibleCardAppearsSynchronouslyAndAnOlderResultCannotOverwriteTheNextCard() {
        ArrayDeque<Runnable> work=new ArrayDeque<>(), ui=new ArrayDeque<>();
        List<String> frames=new ArrayList<>();
        PreviewRequest<String> preview=new PreviewRequest<>(ui::add);
        preview.show("Star",work::add,()->"Star HD",frames::add);
        assertEquals(Collections.singletonList("Star"),frames);
        work.remove().run();
        preview.show("Coast",work::add,()->"Coast HD",frames::add);
        ui.remove().run();
        work.remove().run();ui.remove().run();
        assertEquals(Arrays.asList("Star","Coast","Coast HD"),frames);
    }

    @Test public void fastScrollingDecodesOnlyLatestAndAFailedPromotionLeavesCoverIntact() {
        ArrayDeque<Runnable> work=new ArrayDeque<>();
        List<String> frames=new ArrayList<>();
        PreviewRequest<String> p=new PreviewRequest<>(Runnable::run);
        p.show("1",work::add,()->{throw new AssertionError("stale frame");},frames::add);
        p.show("2",work::add,()->{throw new AssertionError("stale frame");},frames::add);
        p.show("3",work::add,()->null,frames::add);
        while(!work.isEmpty()) work.remove().run();
        assertEquals(Arrays.asList("1","2","3"),frames);
    }

    @Test public void closingBeforeOrAfterDecodeSuppressesWorkAndDelivery() {
        ArrayDeque<Runnable> work=new ArrayDeque<>(), ui=new ArrayDeque<>();
        List<String> frames=new ArrayList<>();
        PreviewRequest<String> p=new PreviewRequest<>(ui::add);
        p.show(null,work::add,()->"done",frames::add);
        work.remove().run();p.cancel();ui.remove().run();
        p.show(null,work::add,()->{throw new AssertionError("closed target");},frames::add);
        p.cancel();work.remove().run();
        assertTrue(frames.isEmpty());
    }
}
