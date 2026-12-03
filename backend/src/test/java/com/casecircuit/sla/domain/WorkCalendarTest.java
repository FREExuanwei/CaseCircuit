package com.casecircuit.sla.domain;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;

import static com.casecircuit.sla.domain.WorkCalendar.*;
import static java.time.Instant.parse;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

class WorkCalendarTest {
    private static final Instant NOW = parse("2026-11-30T00:00:00Z");
    private static final List<Interval> WORK = List.of(new Interval("09:00", "12:00"), new Interval("13:00", "17:00"));

    @Test
    void countsSplitShiftsAndSkipsWeekendAndHoliday() {
        var calendar = freeze("Asia/Shanghai", Map.of(1, WORK, 2, WORK, 3, WORK, 4, WORK, 5, WORK),
                List.of(new ExceptionDay(LocalDate.parse("2026-11-30"), List.of(), "Synthetic holiday")), NOW);
        var friday = parse("2026-11-27T08:00:00Z");
        var tuesday = parse("2026-12-01T03:00:00Z");
        assertThat(calendar.isWorking(friday)).isTrue();
        assertThat(calendar.deadline(friday, 3 * 3600)).isEqualTo(tuesday);
        assertThat(calendar.workingSeconds(friday, tuesday)).isEqualTo(3 * 3600);
        assertThat(calendar.nextWorkingStart(parse("2026-12-01T04:00:00Z")))
                .isEqualTo(parse("2026-12-01T05:00:00Z"));
        assertThat(calendar.nextWorkingStart(parse("2026-11-28T00:00:00Z")))
                .isEqualTo(parse("2026-12-01T01:00:00Z"));
        assertThat(calendar.deadline(friday, 3600)).isEqualTo(parse("2026-11-27T09:00:00Z"));
        assertThat(calendar.isWorking(parse("2026-11-27T09:00:00Z"))).isFalse();
    }

    @Test
    void freezesUtcOffsetsAndCountsElapsedTimeThroughGapAndOverlap() {
        var calendar = freeze("America/New_York", Map.of(7, List.of(new Interval("01:15", "03:30"))),
                List.of(new ExceptionDay(LocalDate.parse("2026-11-01"), List.of(new Interval("01:15", "01:45")), null)), NOW);
        var restored = restore(calendar.snapshot());
        var springStart = parse("2026-03-08T06:15:00Z");
        var springEnd = parse("2026-03-08T07:30:00Z");
        assertThat(restored.workingSeconds(springStart, springEnd)).isEqualTo(4500);
        assertThat(restored.deadline(springStart, 4500)).isEqualTo(springEnd);
        var fallStart = parse("2026-11-01T05:15:00Z");
        var fallEnd = parse("2026-11-01T06:45:00Z");
        assertThat(restored.workingSeconds(fallStart, fallEnd)).isEqualTo(5400);
        assertThat(restored.deadline(fallStart, 5400)).isEqualTo(fallEnd);
        assertThat(restored.snapshot().tzdbVersion()).isNotBlank();
        assertThat(restored.snapshot().transitions()).isNotEmpty();
    }

    @Test
    void clipsTimesInsideSpringGapToFirstValidMomentAndSkipsZeroInterval() {
        var calendar = freeze("America/New_York", Map.of(7, List.of(new Interval("02:10", "02:50"),
                new Interval("03:15", "04:00"))), List.of(), NOW);
        assertThat(calendar.nextWorkingStart(parse("2026-03-08T06:00:00Z")))
                .isEqualTo(parse("2026-03-08T07:15:00Z"));
        assertThat(calendar.workingSeconds(parse("2026-03-08T06:00:00Z"), parse("2026-03-08T09:00:00Z")))
                .isEqualTo(2700);
    }

    @Test
    void invalidCalendarAndOutOfArtifactQueriesFailExplicitly() {
        assertThatIllegalArgumentException().isThrownBy(() -> freeze("UTC", Map.of(), List.of(), NOW));
        assertThatIllegalArgumentException().isThrownBy(() -> freeze("+08:00", Map.of(1, WORK), List.of(), NOW));
        assertThatIllegalArgumentException().isThrownBy(() -> freeze("UTC", Map.of(1,
                List.of(new Interval("09:00", "12:00"), new Interval("11:00", "13:00"))), List.of(), NOW));
        assertThatIllegalArgumentException().isThrownBy(() -> freeze("UTC", Map.of(1,
                List.of(new Interval("24:00", "24:00"))), List.of(), NOW));
        var calendar = freeze("UTC", Map.of(1, WORK), List.of(), NOW);
        assertThatIllegalArgumentException().isThrownBy(() -> calendar.deadline(parse("2039-01-01T00:00:00Z"), 60));
        assertThatIllegalArgumentException().isThrownBy(() -> calendar.deadline(NOW, Long.MAX_VALUE));
    }

    @Test
    void rejectsAWeeklyTemplateWithEveryFutureShiftRemovedByExceptions() {
        var monday = LocalDate.parse("2026-11-30");
        var closures = Stream.iterate(monday, date -> date.isBefore(monday.plusYears(5)), date -> date.plusWeeks(1))
                .map(date -> new ExceptionDay(date, List.of(), null)).toList();
        assertThatIllegalArgumentException().isThrownBy(() -> freeze("UTC", Map.of(1, WORK), closures, NOW));
    }

    @Test
    void normalizesChronologicalIntervalsAndTreatsAdjacentMidnightAsAContinuousShift() {
        var calendar = freeze("UTC", Map.of(1, List.of(new Interval("22:00", "24:00")),
                2, List.of(new Interval("02:00", "03:00"), new Interval("00:00", "02:00"))), List.of(), NOW);
        var start = parse("2026-11-30T23:00:00Z");
        assertThat(calendar.deadline(start, 3 * 3600)).isEqualTo(parse("2026-12-01T02:00:00Z"));
        assertThat(calendar.workingSeconds(start, parse("2026-12-01T02:00:00Z"))).isEqualTo(10800);
    }
}
