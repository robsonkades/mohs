package io.mohs.core;

import java.time.Instant;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.assertj.core.api.Assertions.assertThatNullPointerException;

class ActivityHistoryTest {
    private static final Instant START = Instant.EPOCH;
    private static final Instant END = START.plusSeconds(150);

    @Test
    void emptyAndPartiallyCoveredBucketsRetainTheirCounts() {
        var empty = new ActivityHistory.Bucket(START, END, true, 0, 0);
        var partial = new ActivityHistory.Bucket(START, END, false, 2, 1);

        assertThat(empty.complete()).isTrue();
        assertThat(empty.succeeded()).isZero();
        assertThat(empty.failed()).isZero();
        assertThat(partial.complete()).isFalse();
        assertThat(partial.succeeded()).isEqualTo(2);
        assertThat(partial.failed()).isOne();
    }

    @Test
    void bucketsRequireBothEndpointsInStrictlyIncreasingOrder() {
        assertThatNullPointerException().isThrownBy(() -> new ActivityHistory.Bucket(null, END, true, 0, 0));
        assertThatNullPointerException().isThrownBy(() -> new ActivityHistory.Bucket(START, null, true, 0, 0));
        assertThatIllegalArgumentException().isThrownBy(() -> new ActivityHistory.Bucket(START, START, true, 0, 0));
        assertThatIllegalArgumentException().isThrownBy(() -> new ActivityHistory.Bucket(END, START, true, 0, 0));
    }

    @Test
    void eachCountMustBeNonNegativeEvenWithPartialCoverage() {
        assertThatIllegalArgumentException().isThrownBy(() -> new ActivityHistory.Bucket(START, END, false, -1, 0));
        assertThatIllegalArgumentException().isThrownBy(() -> new ActivityHistory.Bucket(START, END, false, 0, -1));
    }
}
