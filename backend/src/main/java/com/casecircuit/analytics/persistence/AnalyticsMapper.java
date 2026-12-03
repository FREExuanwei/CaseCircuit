package com.casecircuit.analytics.persistence;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

@Mapper
public interface AnalyticsMapper {
    record Range(UUID tenantId, UUID categoryId, LocalDateTime fromUtc, LocalDateTime toUtc, LocalDateTime asOf) {}
    record Day(LocalDate date, LocalDateTime fromUtc, LocalDateTime toUtc) {}
    record StatusTotal(String status, long count) {}
    record PriorityTotal(String priority, long count) {}
    record CategoryTotal(UUID categoryId, String name, long count) {}
    record Volume(long submitted, long cancelled) {}
    record SlaTotals(long eligible, long met, long breached, long completed, BigDecimal averageWorkSeconds,
                     BigDecimal medianWorkSeconds) {}
    record Bucket(LocalDate date, long submitted, long resolved, long closed) {}
    record Workload(UUID membershipId, String displayName, long activeAssigned, long resolvedCycles) {}

    Volume volume(Range range);
    List<StatusTotal> statusTotals(Range range);
    List<PriorityTotal> priorityTotals(Range range);
    List<CategoryTotal> categoryTotals(Range range);
    SlaTotals response(Range range);
    SlaTotals resolution(Range range);
    long resolvedCycles(Range range);
    List<Bucket> trends(@Param("range") Range range, @Param("days") List<Day> days);
    List<Workload> workload(@Param("range") Range range, @Param("afterId") UUID afterId, @Param("size") int size);
}
