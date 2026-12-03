package com.casecircuit.sla.persistence;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

import org.apache.ibatis.annotations.Mapper;

@Mapper
public interface SlaMapper {
    record Calendar(UUID id, String key, int revision, String zoneId, String tzdbVersion, String zoneRules,
                    LocalDate rulesFrom, LocalDate rulesUntil, String weeklyIntervals, LocalDateTime createdAt) {}
    record ExceptionDay(LocalDate date, String intervals, String label) {}
    record Policy(UUID id, String name, String priority, int revision, UUID calendarId, int responseMinutes,
                  int resolutionMinutes, int warningPct, LocalDateTime effectiveAt, LocalDateTime retiredAt,
                  LocalDateTime createdAt) {}
    record Cycle(UUID id, UUID ticketId, UUID policyId, int cycleNo, LocalDateTime openedAt, LocalDateTime endedAt,
                 String endKind, LocalDateTime responseDueAt, LocalDateTime respondedAt, Long responseWorkSeconds,
                 LocalDateTime responseWarningAt, LocalDateTime responseBreachedAt, LocalDateTime resolutionDueAt,
                 long resolutionWorkSeconds, LocalDateTime resolutionWarningAt, LocalDateTime resolutionBreachedAt,
                 LocalDateTime lastResumedAt, LocalDateTime pausedAt, LocalDateTime nextCheckAt, int failureCount,
                 UUID resolvedBy, long version) {}
    record Candidate(UUID tenantId, UUID ticketId, UUID cycleId, LocalDateTime nextCheckAt, long version,
                     int failureCount) {}
    record Milestone(UUID id, UUID cycleId, String metric, String kind, LocalDateTime effectiveAt,
                     LocalDateTime recordedAt) {}

    Calendar calendar(UUID tenantId, UUID id);
    Calendar latestCalendar(UUID tenantId, String key);
    List<Calendar> calendars(UUID tenantId, String key, boolean latest, UUID after, int size);
    List<ExceptionDay> exceptions(UUID tenantId, UUID calendarId);
    void insertCalendar(UUID tenantId, Calendar calendar);
    void insertException(UUID tenantId, UUID calendarId, ExceptionDay exception);

    Policy policy(UUID tenantId, UUID id);
    Policy activePolicy(UUID tenantId, String priority);
    Policy latestPolicy(UUID tenantId, String priority);
    List<Policy> policies(UUID tenantId, String priority, Boolean active, boolean latest, UUID after, int size);
    void insertPolicy(UUID tenantId, Policy policy);
    int retirePolicy(UUID tenantId, UUID id, LocalDateTime now);

    Cycle cycle(UUID tenantId, UUID ticketId, int cycleNo);
    Cycle lockCycle(UUID tenantId, UUID ticketId, int cycleNo);
    Cycle lockCycleById(UUID tenantId, UUID ticketId, UUID id);
    List<Cycle> cycles(UUID tenantId, UUID ticketId, Integer afterCycleNo, int size);
    void insertCycle(UUID tenantId, Cycle cycle);
    int updateCycle(UUID tenantId, Cycle cycle, long expectedVersion);
    List<Candidate> due(LocalDateTime now, int size);
    int postpone(UUID tenantId, UUID ticketId, UUID cycleId, long expectedVersion, LocalDateTime nextCheckAt);

    List<Milestone> milestones(UUID tenantId, UUID cycleId);
    void insertMilestone(UUID tenantId, Milestone milestone);
    List<UUID> dispatchRecipients(UUID tenantId);
    UUID activeRecipient(UUID tenantId, UUID membershipId);
}
