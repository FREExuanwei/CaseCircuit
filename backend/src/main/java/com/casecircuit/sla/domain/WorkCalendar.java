package com.casecircuit.sla.domain;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.zone.ZoneOffsetTransition;
import java.time.zone.ZoneRules;
import java.time.zone.ZoneRulesProvider;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Pattern;

/** A published business calendar, backed by a reproducible slice of the original time zone rules. */
public final class WorkCalendar {
    public record Interval(String start, String end) {}
    public record ExceptionDay(LocalDate date, List<Interval> intervals, String label) {
        public ExceptionDay {
            if (intervals != null) intervals = Collections.unmodifiableList(new ArrayList<>(intervals));
        }
    }
    public record Transition(Instant instant, int beforeSeconds, int afterSeconds) {}
    public record Snapshot(String zoneId, String tzdbVersion, LocalDate rulesFrom, LocalDate rulesUntil,
                           int initialOffsetSeconds, List<Transition> transitions,
                           Map<Integer, List<Interval>> weeklyIntervals, List<ExceptionDay> exceptions) {
        public Snapshot {
            transitions = List.copyOf(transitions);
            var ordered = new TreeMap<Integer, List<Interval>>();
            weeklyIntervals.forEach((day, intervals) -> ordered.put(day, List.copyOf(intervals)));
            weeklyIntervals = Collections.unmodifiableMap(ordered);
            exceptions = List.copyOf(exceptions);
        }
    }

    private record Shift(int start, int end) {}
    private record Window(Instant start, Instant end) {}
    private static final Pattern TIME = Pattern.compile("(?:[01][0-9]|2[0-3]):[0-5][0-9]");
    private static final int MINUTES_PER_DAY = 1440;

    private final Snapshot snapshot;
    private final ZoneRules rules;
    private final Map<Integer, List<Shift>> weekly;
    private final Map<LocalDate, List<Shift>> overrides;
    private final Instant first;
    private final Instant until;

    private WorkCalendar(Snapshot snapshot) {
        this.snapshot = snapshot;
        var initial = ZoneOffset.ofTotalSeconds(snapshot.initialOffsetSeconds());
        var transitions = snapshot.transitions().stream().map(transition -> {
            var before = ZoneOffset.ofTotalSeconds(transition.beforeSeconds());
            var after = ZoneOffset.ofTotalSeconds(transition.afterSeconds());
            return ZoneOffsetTransition.of(LocalDateTime.ofInstant(transition.instant(), before), before, after);
        }).toList();
        rules = ZoneRules.of(initial, initial, List.of(), transitions, List.of());
        weekly = new LinkedHashMap<>();
        snapshot.weeklyIntervals().forEach((day, intervals) -> weekly.put(day, shifts(intervals)));
        overrides = new LinkedHashMap<>();
        snapshot.exceptions().forEach(day -> overrides.put(day.date(), shifts(day.intervals())));
        first = boundary(snapshot.rulesFrom(), 0, false);
        until = boundary(snapshot.rulesUntil(), 0, false);
    }

    public static WorkCalendar freeze(String zoneId, Map<Integer, List<Interval>> weeklyIntervals,
                                      List<ExceptionDay> exceptions, Instant now) {
        if (zoneId == null || !ZoneId.getAvailableZoneIds().contains(zoneId)) {
            throw new IllegalArgumentException("Use an IANA time zone.");
        }
        if (weeklyIntervals == null || weeklyIntervals.isEmpty() || weeklyIntervals.size() > 7) {
            throw new IllegalArgumentException("Configure at least one weekly work interval.");
        }
        var weekly = new TreeMap<Integer, List<Interval>>();
        weeklyIntervals.forEach((day, intervals) -> {
            if (day == null || day < 1 || day > 7) throw new IllegalArgumentException("Use ISO weekdays 1 to 7.");
            weekly.put(day, normalized(intervals));
        });
        if (weekly.values().stream().allMatch(List::isEmpty)) {
            throw new IllegalArgumentException("Configure at least one weekly work interval.");
        }
        var zone = ZoneId.of(zoneId);
        var localDate = now.atZone(zone).toLocalDate();
        var from = localDate.minusYears(1);
        var until = localDate.plusYears(5);
        var days = new TreeMap<LocalDate, ExceptionDay>();
        if (exceptions != null) {
            if (exceptions.size() > 1000) throw new IllegalArgumentException("Use at most 1000 date exceptions.");
            for (var day : exceptions) {
                if (day == null || day.date() == null || day.date().isBefore(from) || !day.date().isBefore(until)
                        || days.containsKey(day.date())) {
                    throw new IllegalArgumentException("Each exception date must be unique and within the published time range.");
                }
                String label = day.label() == null ? null : day.label().strip();
                if (label != null && label.codePointCount(0, label.length()) > 100) {
                    throw new IllegalArgumentException("Use at most 100 characters for an exception label.");
                }
                days.put(day.date(), new ExceptionDay(day.date(), normalized(day.intervals()), label));
            }
        }
        var nativeRules = zone.getRules();
        // The UTC margin ensures that a transition crossing a local midnight is captured at either boundary.
        var startInstant = from.minusDays(2).atStartOfDay().toInstant(ZoneOffset.UTC);
        var endInstant = until.plusDays(2).atStartOfDay().toInstant(ZoneOffset.UTC);
        var transitions = new ArrayList<Transition>();
        for (var next = nativeRules.nextTransition(startInstant); next != null && next.getInstant().isBefore(endInstant);
             next = nativeRules.nextTransition(next.getInstant())) {
            transitions.add(new Transition(next.getInstant(), next.getOffsetBefore().getTotalSeconds(),
                    next.getOffsetAfter().getTotalSeconds()));
        }
        var calendar = restore(new Snapshot(zoneId, ZoneRulesProvider.getVersions(zoneId).lastKey(), from, until,
                nativeRules.getOffset(startInstant).getTotalSeconds(), List.copyOf(transitions),
                Map.copyOf(weekly), List.copyOf(days.values())));
        calendar.nextWorkingStart(now);
        return calendar;
    }

    public static WorkCalendar restore(Snapshot snapshot) { return new WorkCalendar(snapshot); }

    public Snapshot snapshot() { return snapshot; }

    public boolean isWorking(Instant instant) {
        validate(instant, false);
        var date = localDate(instant);
        for (var day = startingDate(instant); !day.isAfter(date) && day.isBefore(snapshot.rulesUntil()); day = day.plusDays(1)) {
            for (var shift : shifts(day)) {
                var window = window(day, shift);
                if (!instant.isBefore(window.start()) && instant.isBefore(window.end())) return true;
            }
        }
        return false;
    }

    public Instant nextWorkingStart(Instant instant) {
        validate(instant, false);
        for (var day = startingDate(instant); day.isBefore(snapshot.rulesUntil()); day = day.plusDays(1)) {
            for (var shift : shifts(day)) {
                var window = window(day, shift);
                var start = max(window.start(), instant);
                if (start.isBefore(window.end())) return start;
            }
        }
        throw noCoverage();
    }

    public long workingSeconds(Instant start, Instant end) {
        validate(start, true);
        validate(end, true);
        if (end.isBefore(start)) throw new IllegalArgumentException("Work time requires an ordered interval.");
        var lastDay = localDate(end).plusDays(1);
        var cursor = start;
        var total = Duration.ZERO;
        for (var day = startingDate(start); !day.isAfter(lastDay) && day.isBefore(snapshot.rulesUntil()); day = day.plusDays(1)) {
            for (var shift : shifts(day)) {
                var window = window(day, shift);
                var overlapStart = max(window.start(), cursor);
                var overlapEnd = min(window.end(), end);
                if (overlapStart.isBefore(overlapEnd)) {
                    total = total.plus(Duration.between(overlapStart, overlapEnd));
                    cursor = overlapEnd;
                }
            }
            if (!cursor.isBefore(end)) break;
        }
        return total.getSeconds();
    }

    public Instant deadline(Instant start, long workSeconds) {
        validate(start, workSeconds == 0);
        if (workSeconds < 0) throw new IllegalArgumentException("Work seconds must be non-negative.");
        if (workSeconds == 0) return start;
        var remaining = Duration.ofSeconds(workSeconds);
        var cursor = start;
        for (var day = startingDate(start); day.isBefore(snapshot.rulesUntil()); day = day.plusDays(1)) {
            for (var shift : shifts(day)) {
                var window = window(day, shift);
                var intervalStart = max(window.start(), cursor);
                if (!intervalStart.isBefore(window.end())) continue;
                var available = Duration.between(intervalStart, window.end());
                if (available.compareTo(remaining) >= 0) return intervalStart.plus(remaining);
                remaining = remaining.minus(available);
                cursor = window.end();
            }
        }
        throw noCoverage();
    }

    private LocalDate startingDate(Instant instant) {
        var date = localDate(instant).minusDays(1);
        return date.isBefore(snapshot.rulesFrom()) ? snapshot.rulesFrom() : date;
    }

    private LocalDate localDate(Instant instant) {
        return LocalDateTime.ofInstant(instant, rules.getOffset(instant)).toLocalDate();
    }

    private List<Shift> shifts(LocalDate date) {
        return overrides.getOrDefault(date, weekly.getOrDefault(date.getDayOfWeek().getValue(), List.of()));
    }

    private Window window(LocalDate date, Shift shift) {
        return new Window(boundary(date, shift.start(), false), min(boundary(date, shift.end(), true), until));
    }

    private Instant boundary(LocalDate date, int minute, boolean end) {
        var local = date.atStartOfDay().plusMinutes(minute);
        var offsets = rules.getValidOffsets(local);
        if (offsets.isEmpty()) return rules.getTransition(local).getInstant();
        return local.toInstant(end ? offsets.getLast() : offsets.getFirst());
    }

    private void validate(Instant instant, boolean inclusiveEnd) {
        if (instant.isBefore(first) || instant.isAfter(until) || !inclusiveEnd && instant.equals(until)) throw noCoverage();
    }

    private static IllegalArgumentException noCoverage() {
        return new IllegalArgumentException("The published calendar does not cover the requested work time.");
    }

    private static Instant min(Instant a, Instant b) { return a.compareTo(b) <= 0 ? a : b; }
    private static Instant max(Instant a, Instant b) { return a.compareTo(b) >= 0 ? a : b; }

    private static List<Interval> normalized(List<Interval> intervals) {
        return shifts(intervals).stream().map(shift -> new Interval(format(shift.start()), format(shift.end()))).toList();
    }

    private static List<Shift> shifts(List<Interval> intervals) {
        if (intervals == null || intervals.size() > 24) {
            throw new IllegalArgumentException("Use a list of at most 24 work intervals per day.");
        }
        var sorted = new ArrayList<Shift>();
        for (var interval : intervals) {
            if (interval == null) throw new IllegalArgumentException("Each work interval needs two times.");
            sorted.add(new Shift(minute(interval.start(), false), minute(interval.end(), true)));
        }
        sorted.sort(Comparator.comparingInt(Shift::start));
        int previousEnd = 0;
        for (var shift : sorted) {
            if (shift.start() < previousEnd || shift.end() <= shift.start()) {
                throw new IllegalArgumentException("Daily work intervals must be ordered, positive and non-overlapping.");
            }
            previousEnd = shift.end();
        }
        return List.copyOf(sorted);
    }

    private static int minute(String time, boolean end) {
        if (end && "24:00".equals(time)) return MINUTES_PER_DAY;
        if (time == null || !TIME.matcher(time).matches()) throw new IllegalArgumentException("Use HH:mm work times.");
        return LocalTime.parse(time).toSecondOfDay() / 60;
    }

    private static String format(int minute) {
        return minute == MINUTES_PER_DAY ? "24:00" : LocalTime.ofSecondOfDay(minute * 60L).toString();
    }
}
