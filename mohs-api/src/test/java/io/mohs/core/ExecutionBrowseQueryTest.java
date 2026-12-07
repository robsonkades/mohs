/* Copyright 2026 The Mohs Authors. Licensed under the Apache License, Version 2.0. */
package io.mohs.core;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import java.text.Normalizer;
import java.time.Instant;
import java.util.Locale;
import java.util.Random;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatNullPointerException;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ExecutionBrowseQueryTest {
    private static final Pattern REFERENCE_MARKS = Pattern.compile("\\p{M}+");

    @ParameterizedTest
    @MethodSource("normalizationExamples")
    void normalizationPreservesTheSearchContract(String input, String expected) {
        assertThat(ExecutionBrowseQuery.normalize(input)).isEqualTo(expected);
    }

    static Stream<Arguments> normalizationExamples() {
        return Stream.of(
                Arguments.of("", ""),
                Arguments.of("  ASCII %_[  ", "ascii %_["),
                Arguments.of("CONCILIA\u00c7\u00c3O", "conciliacao"),
                Arguments.of("A\u0301B\u093eC\u20dd", "abc"), // Mn, Mc, Me
                Arguments.of("\u0301\u093e\u20dd", ""),
                Arguments.of("A\ud834\udd65B", "ab"), // supplementary combining mark
                Arguments.of("\u039f\u03a3\u0301", "\u03bf\u03c2"), // final sigma after removing marks
                Arguments.of("\u039f\u03a3\u0301\u0391", "\u03bf\u03c3\u03b1"),
                Arguments.of("\u0130 I \u0131", "i i \u0131"),
                Arguments.of("\u00df \ufb03", "\u00df \ufb03"), // NFD, not compatibility decomposition
                Arguments.of("\uac01", "\u1100\u1161\u11a8"),
                Arguments.of("\u2003 A \u2003", "a"),
                Arguments.of("\u00a0A\u00a0", "\u00a0a\u00a0"),
                Arguments.of("\ud83d\ude00\ufe0f\udb40\udd00", "\ud83d\ude00"),
                Arguments.of("\ud800A\udc00", "\ud800a\udc00"),
                Arguments.of("\ud800\u0301\udc00", "\ud800\udc00"),
                Arguments.of("\ud801\udc00", "\ud801\udc28")
        ); // supplementary casing
    }

    @Test
    void everyCodePointRetainsThePreviousNormalizationResult() {
        for (int codePoint = Character.MIN_CODE_POINT; codePoint <= Character.MAX_CODE_POINT; codePoint++) {
            assertReferenceResult(new String(Character.toChars(codePoint)));
        }
    }

    @Test
    void mixedUnicodeSequencesRetainThePreviousNormalizationResult() {
        var random = new Random(0x4d4f4853L);
        int[] boundaries = {'A', ' ', '%', '_', '[', 0x0130, 0x03a3, 0x0301, 0x093e,
                0x20dd, 0xd800, 0xdc00, 0x1d165, 0x1f600, 0xe0100, 0x2003, 0x00a0};
        for (int sample = 0; sample < 10_000; sample++) {
            var input = new StringBuilder();
            int length = random.nextInt(65);
            for (int index = 0; index < length; index++) {
                input.appendCodePoint(random.nextBoolean() ? boundaries[random.nextInt(boundaries.length)]
                        : random.nextInt(Character.MAX_CODE_POINT + 1));
            }
            assertReferenceResult(input.toString());
        }
    }

    @Test
    void normalizationRejectsNull() {
        assertThatNullPointerException().isThrownBy(() -> ExecutionBrowseQuery.normalize(null));
    }

    private static void assertReferenceResult(String input) {
        String expected = REFERENCE_MARKS.matcher(Normalizer.normalize(input, Normalizer.Form.NFD))
                .replaceAll("").toLowerCase(Locale.ROOT).strip();
        String actual = ExecutionBrowseQuery.normalize(input);
        if (!expected.equals(actual)) {
            assertThat(actual).as("UTF-16 input %s", input.chars().mapToObj(c -> "%04X".formatted(c)).toList())
                    .isEqualTo(expected);
        }
    }

    @Test
    void unicodeAccentsAreNormalizedButSearchMetacharactersRemainLiteral() {
        var query = new ExecutionBrowseQuery(
                null,
                null,
                null,
                null,
                "  EXECUC\u0327A\u0303O %_[  ",
                ExecutionBrowseQuery.Order.ASC,
                null,
                8
        );
        assertThat(query.text()).isEqualTo("execucao %_[");
    }

    @Test
    void boundsKeepTheirMeaningAtDatabaseMicrosecondPrecision() {
        var now = Instant.parse("2026-11-17T12:00:00Z");
        var query = new ExecutionBrowseQuery(
                null,
                null,
                now.plusNanos(1),
                now.plusNanos(2),
                "",
                ExecutionBrowseQuery.Order.DESC,
                null,
                8
        );
        assertThat(query.from()).isEqualTo(now.plusNanos(1000));
        assertThat(query.to()).isEqualTo(query.from()); // no representable instant falls in this interval
        assertThatThrownBy(() -> new ExecutionBrowseQuery(
                null,
                null,
                now,
                now,
                "",
                ExecutionBrowseQuery.Order.DESC,
                null,
                8
        ))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void requestSizeSearchAndCursorHaveExplicitLimits() {
        for (int limit : new int[]{0, 101}) {
            assertThatThrownBy(() -> new ExecutionBrowseQuery(
                    null,
                    null,
                    null,
                    null,
                    "",
                    ExecutionBrowseQuery.Order.DESC,
                    null,
                    limit
            ))
                    .isInstanceOf(IllegalArgumentException.class);
        }
        assertThatThrownBy(() -> new ExecutionBrowseQuery(
                null,
                null,
                null,
                null,
                "a".repeat(201),
                ExecutionBrowseQuery.Order.DESC,
                null,
                8
        ))
                .isInstanceOf(IllegalArgumentException.class);
        for (String cursor : new String[]{" ", "a".repeat(1025)}) {
            assertThatThrownBy(() -> new ExecutionBrowseQuery(
                    null,
                    null,
                    null,
                    null,
                    "",
                    ExecutionBrowseQuery.Order.DESC,
                    cursor,
                    8
            ))
                    .isInstanceOf(IllegalArgumentException.class);
        }
    }
}
