package io.mohs.core.definition;

import io.mohs.core.job.JobKey;
import io.mohs.core.schedule.IntervalSpec;
import io.mohs.core.schedule.Misfire;
import io.mohs.core.schedule.OnDemandSpec;
import org.junit.jupiter.api.Test;

import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class JobMetadataTest {
    @Test
    void metadataSurvivesPolicyCopiesAndBindingProjection() {
        var options = JobOptions.defaults().withDescription("Conciliação de pagamentos").withOwner("Operações")
                .withName("Conciliar").withRunner("io").withWindow("business").withRateLimit("bank")
                .withRetries(2).withTimeout(Duration.ofSeconds(10)).withRetryPolicy("bank-retry")
                .withMaxConcurrentExecutions(1);
        var definition = JobDefinition.of("billing", new OnDemandSpec(), options, Misfire.IGNORE, false)
                .withExecutableKey(JobKey.of("billing-handler")).withInputContract("billing-v1");
        assertThat(definition.description()).isEqualTo("Conciliação de pagamentos");
        assertThat(definition.owner()).isEqualTo("Operações");
        var newSchedule = new IntervalSpec(Duration.ofMinutes(5), false);
        JobDefinition rescheduled = definition.withSchedule(newSchedule);
        assertThat(rescheduled.schedule()).isEqualTo(newSchedule);
        assertThat(rescheduled)
                .usingRecursiveComparison()
                .ignoringFields("schedule")
                .isEqualTo(definition);
        assertThat(options.withDescription(null).description()).isNull();
        assertThat(options.withOwner(null).owner()).isNull();
    }

    @Test
    void optionalMetadataHasExplicitStorageBounds() {
        assertThat(JobOptions.defaults().description()).isNull();
        assertThat(new JobOptions(null, null, null, null, 1, null, null, 0).owner()).isNull();
        assertThat(JobOptions.defaults().withDescription("á".repeat(2000)).description()).hasSize(2000);
        assertThat(JobOptions.defaults().withOwner("ó".repeat(255)).owner()).hasSize(255);
        for (var value : new String[]{" ", "x".repeat(2001)}) {
            assertThatThrownBy(() -> JobOptions.defaults().withDescription(value))
                    .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("description");
        }
        for (var value : new String[]{" ", "x".repeat(256)}) {
            assertThatThrownBy(() -> JobOptions.defaults().withOwner(value))
                    .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("owner");
        }
        var key = JobKey.of("old");
        assertThat(new JobDefinition(
                key, null, key, new OnDemandSpec(), null, null, null,
                Misfire.IGNORE, false, 0, 1, null, null, DefinitionSource.PROGRAMMATIC, "old"
        ).description()).isNull();
        assertThatThrownBy(() -> new JobDefinition(
                key, null, key, new OnDemandSpec(), null, null, null,
                Misfire.IGNORE, false, 0, 1, null, null, DefinitionSource.PROGRAMMATIC, "old", " ", null
        ))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("description");
    }
}
