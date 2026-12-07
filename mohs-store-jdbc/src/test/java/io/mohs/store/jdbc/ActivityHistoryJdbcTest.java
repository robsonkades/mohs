package io.mohs.store.jdbc;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;

class ActivityHistoryJdbcTest {
    @ParameterizedTest(name = "{0}")
    @MethodSource("io.mohs.store.jdbc.JdbcJobBindingTest#backends")
    void reportsRetainedOutcomesAndMonotonicCoverage(JdbcJobBindingTest.Backend backend) {
        var jdbc = new JdbcTemplate(backend.dataSource());
        var store = new JdbcHistoryStore(backend.dataSource(), backend.delegate());
        jdbc.execute("DROP TABLE mohs_history_coverage");
        var migration = new ResourceDatabasePopulator(new ClassPathResource(
                "schema-changes/activity-history/" + backend.name() + ".sql"));
        migration.execute(backend.dataSource());
        Instant marker = store.activityHistory(1, Instant.now()).coveredSince();
        migration.execute(backend.dataSource());
        Instant end = marker.plusSeconds(86400);
        Instant start = end.minusSeconds(3600);
        var times = new Instant[]{start.minusNanos(1000), start, start.plusSeconds(150),
                end.minusNanos(1000), end, end.minusSeconds(1)};
        var states = new String[]{"SUCCEEDED", "SUCCEEDED", "FAILED", "SUCCEEDED", "FAILED", "CANCELLED"};
        for (int i = 0; i < times.length; i++) {
            var stamp = backend.delegate().splitTimestamp(times[i]);
            jdbc.update(
                    """
                            INSERT INTO mohs_execution (execution_id,job_key,state,scheduled_at,created_at,finished_at,actor,payload,input_contract)
                            VALUES (?, 'history', ?, ?, ?, ?, 'test', '{}', 'test')
                            """, "00000000-0000-7000-8000-%012d".formatted(i), states[i], stamp, stamp, stamp
            );
        }
        var one = store.activityHistory(1, end);
        assertThat(one.coveredSince()).isEqualTo(marker);
        assertThat(one.buckets()).allMatch(bucket -> bucket.complete());
        assertThat(store.activityHistory(24, marker.plusSeconds(3600)).buckets())
                .filteredOn(bucket -> bucket.complete()).hasSize(1);
        assertThat(one.buckets()).hasSize(24);
        assertThat(one.buckets().getFirst().succeeded()).isOne();
        assertThat(one.buckets().get(1).failed()).isOne();
        assertThat(one.buckets().getLast().succeeded()).isOne();
        for (int hours : new int[]{1, 6, 24}) {
            var buckets = store.activityHistory(hours, end).buckets();
            assertThat(buckets.getFirst().start()).isEqualTo(end.minusSeconds(hours * 3600L));
            assertThat(buckets.getLast().end()).isEqualTo(end);
            assertThat(buckets.stream().mapToLong(b -> b.succeeded()).sum()).isEqualTo(hours == 1 ? 2 : 3);
            assertThat(buckets.stream().mapToLong(b -> b.failed()).sum()).isOne();
        }
        jdbc.update("UPDATE mohs_execution SET state='PENDING', finished_at=NULL WHERE state='FAILED'");
        assertThat(store.activityHistory(1, end).buckets().get(1).failed()).isZero();
        store.pruneHistoryBefore(start.plusSeconds(1), 10);
        store.pruneHistoryBefore(start, 10);
        var after = store.activityHistory(1, end);
        assertThat(after.coveredSince()).isEqualTo(start.plusSeconds(1));
        assertThat(after.buckets().getFirst().succeeded()).isZero();
        assertThat(after.buckets().getFirst().complete()).isFalse();
        assertThat(after.buckets().get(1).complete()).isTrue();
    }
}
