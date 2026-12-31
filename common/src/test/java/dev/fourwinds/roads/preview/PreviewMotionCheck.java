package dev.fourwinds.roads.preview;

/** Uses a synthetic clock, including when no new frame is produced after a release. */
public final class PreviewMotionCheck {
    public static void check() {
        var motion = new PreviewMotion();
        assert !motion.seen();
        long now = 4_000_000_000L;
        assert motion.update(-241, 0, 100, 80, false, now);
        assert motion.seen() && motion.remaining(now) == 0;
        assert motion.update(-241.5, 0, 100, 80, true, ++now);
        assert motion.remaining(now) == 200_000_000L;
        assert motion.remaining(now, 4) == 200_000_000L;
        now += 100_000_000L;
        assert !motion.update(-241.5, 0, 100, 80, true, now);
        assert motion.remaining(now) == 100_000_000L;
        assert motion.update(-241.5, 0, 100, 80, false, now);
        assert motion.remaining(now, 4) == 55_000_000L;
        assert motion.remaining(now, 3) == 110_000_000L;
        assert motion.remaining(now, 2) == 200_000_000L;
        assert motion.remaining(now + 199_999_999L) == 1;
        assert motion.remaining(now + 200_000_000L) == 0;
        now += 300_000_000L;
        assert motion.update(-241.5, 0, 99, 80, false, now);
        motion.prioritize();
        assert motion.remaining(now) == 0;
        assert !motion.update(-241.5, 0, 99, 80, false, now);
        assert motion.update(-241.5, 0, 99, 80, true, now);
        assert motion.remaining(now + 300_000_000L) == 0;
    }
}
