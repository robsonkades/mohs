package io.mohs.engine;

import io.mohs.core.job.JobRef;
import org.springframework.util.ClassUtils;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;

import java.util.Objects;

/**
 * Owns Mohs' JSON format for typed submission, dispatch and HTTP input conversion.
 * Snapshots carry a caller-declared contract, never a persisted Java class name.
 * Unknown fields are rejected; changing the input shape requires an explicit contract decision.
 * The host application's HTTP mapper does not configure this durable format.
 */
public final class InputCodec {
    /**
     * Shared codec for the durable Mohs JSON input format.
     */
    public static final InputCodec JSON = new InputCodec();
    private final JsonMapper mapper = JsonMapper.builder()
            .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES).build();

    private InputCodec() {
    }

    /**
     * Immutable Jackson 3 mapper used by the HTTP adapter; it is not installed as a host bean.
     *
     * @return mapper configured for Mohs input contracts
     */
    public JsonMapper requestMapper() {
        return mapper;
    }

    /**
     * Serializes the typed input and verifies that it can be decoded with the same contract.
     *
     * @param reference executable reference carrying the target Java type and persisted input contract
     * @param value     Java input to validate and serialize
     * @return JSON snapshot tagged with the executable's input contract
     */
    public JobPayload encode(JobRef<?> reference, Object value) {
        Objects.requireNonNull(reference, "reference");
        Objects.requireNonNull(value, "value");
        Class<?> type = ClassUtils.resolvePrimitiveIfNecessary(reference.payloadType());
        if (!type.isInstance(value)) {
            throw new IllegalArgumentException("input does not match " + reference.inputContract());
        }
        var encoded = new JobPayload(mapper.writeValueAsString(value), reference.inputContract());
        decode(encoded, reference); // Refuse inputs that cannot reconstruct their declared contract.
        return encoded;
    }

    /**
     * Checks the contract identifier and deserializes the stored JSON.
     *
     * @param <T>       declared Java input type
     * @param encoded   stored JSON and its input contract identifier
     * @param reference executable reference carrying the target Java type and persisted input contract
     * @return reconstructed input of the declared Java type
     */
    public <T> T decode(JobPayload encoded, JobRef<T> reference) {
        Objects.requireNonNull(encoded, "encoded");
        Objects.requireNonNull(reference, "reference");
        if (!encoded.inputContract().equals(reference.inputContract())) {
            throw new IllegalArgumentException("input contract '" + encoded.inputContract()
                    + "' does not match registered contract '" + reference.inputContract() + "'");
        }
        return Objects.requireNonNull(mapper.readValue(encoded.json(), reference.payloadType()), "decoded input");
    }
}
