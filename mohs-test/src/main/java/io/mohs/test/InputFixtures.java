package io.mohs.test;

import io.mohs.core.job.JobKey;
import io.mohs.core.job.JobRef;
import io.mohs.engine.InputCodec;
import io.mohs.engine.JobPayload;

import java.util.Map;

/**
 * Explicit input snapshots for persistence and dispatch test fixtures.
 */
public final class InputFixtures {
    private InputFixtures() {
    }

    /**
     * Encodes fixture input using the same JSON codec as production submissions.
     *
     * @param key   job key used as the fixture input contract
     * @param value input instance to serialize
     * @return fixture payload labeled with the job key as its input contract
     */
    public static JobPayload encode(JobKey key, Object value) {
        Class<?> type = value instanceof Map<?, ?> ? Map.class : value.getClass();
        return InputCodec.JSON.encode(new JobRef<>(key, type, key.value()), value);
    }

    /**
     * Decodes a fixture using its stored contract and the requested Java type.
     *
     * @param <T>   declared Java input type
     * @param value stored fixture input and its contract
     * @param type  Java type to reconstruct
     * @return reconstructed fixture value
     */
    public static <T> T decode(JobPayload value, Class<T> type) {
        return InputCodec.JSON.decode(value, JobRef.of("fixture", type, value.inputContract()));
    }
}
