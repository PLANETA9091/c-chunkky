/*
 * Decompiled with CFR 0.152.
 */
package com.planeta.crussty;

import java.util.concurrent.atomic.AtomicLong;

final class CarverStats {
    static final AtomicLong ACQ = new AtomicLong();
    static final AtomicLong PACK = new AtomicLong();
    static final AtomicLong CARVE = new AtomicLong();
    static final AtomicLong OPS = new AtomicLong();
    static final AtomicLong APPLY = new AtomicLong();
    static final AtomicLong N = new AtomicLong();
    static final AtomicLong OPS_APPLIED = new AtomicLong();
    static final AtomicLong DECLINED = new AtomicLong();
    static final AtomicLong APPLY_FAILED = new AtomicLong();

    static void reset() {
        ACQ.set(0L);
        PACK.set(0L);
        CARVE.set(0L);
        OPS.set(0L);
        APPLY.set(0L);
        N.set(0L);
        OPS_APPLIED.set(0L);
        DECLINED.set(0L);
        APPLY_FAILED.set(0L);
    }

    static String snapshot() {
        boolean bl;
        long l = Math.max(1L, N.get());
        try {
            bl = !"0".equals(System.getenv("CRUS_CARVER_FUSE"));
        }
        catch (Throwable throwable) {
            bl = false;
        }
        return String.format("[carver-phases] n=%d acq=%.2f pack=%.2f carve=%.2f ops=%.2f apply=%.2f (ms/ch) opsApplied=%d declined=%d applyFailed=%d fuse=%s", N.get(), (double)(ACQ.get() / l) / 1000000.0, (double)(PACK.get() / l) / 1000000.0, (double)(CARVE.get() / l) / 1000000.0, (double)(OPS.get() / l) / 1000000.0, (double)(APPLY.get() / l) / 1000000.0, OPS_APPLIED.get(), DECLINED.get(), APPLY_FAILED.get(), bl);
    }

    private CarverStats() {
    }
}

