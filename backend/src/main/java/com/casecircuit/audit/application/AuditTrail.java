package com.casecircuit.audit.application;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.casecircuit.common.infrastructure.Input;
import com.casecircuit.common.infrastructure.PhaseTwoConfiguration;
import org.apache.ibatis.annotations.*;
import org.slf4j.MDC;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;

@Service
@Profile(PhaseTwoConfiguration.PROFILE)
public class AuditTrail {
    public record Entry(UUID id, UUID actor, String action, String targetType, UUID targetId,
                        String outcome, String requestId, Instant occurredAt, Map<String, String> detail) {}

    private final AuditMapper mapper;
    private final Clock clock;

    AuditTrail(AuditMapper mapper, Clock clock) {
        this.mapper = mapper;
        this.clock = clock;
    }

    public void record(UUID tenant, UUID actor, UUID member, String action, String targetType, UUID target, String reason) {
        mapper.insert(UUID.randomUUID(), tenant, actor, member, action, targetType, target,
                MDC.get("requestId"), reason, Input.utcNow(clock));
    }

    public void recordSystem(UUID tenant, String action, String targetType, UUID target, UUID eventId) {
        String requestId = MDC.get("requestId");
        mapper.insert(UUID.randomUUID(), tenant, null, null, action, targetType, target,
                requestId == null ? "sla-" + eventId : requestId, null, Input.utcNow(clock));
    }

    public List<Entry> list(UUID tenant, String action, UUID targetId, String after, int size) {
        LocalDateTime before = null;
        UUID afterId = null;
        if (after != null) {
            var parts = after.split("/", 2);
            before = LocalDateTime.ofInstant(Instant.parse(parts[0]), ZoneOffset.UTC);
            afterId = UUID.fromString(parts[1]);
        }
        return mapper.list(tenant, action, targetId, before, afterId, size).stream().map(row -> new Entry(
                row.id(), row.actorUserId(), row.action(), row.targetType(), row.targetId(), row.outcome(),
                row.requestId(), row.occurredAt().toInstant(ZoneOffset.UTC),
                row.detail() == null ? Map.of() : Map.of("reason", row.detail()))).toList();
    }

    public static String cursor(Entry entry) { return entry.occurredAt() + "/" + entry.id(); }

    @Mapper
    public interface AuditMapper {
        record Row(UUID id, UUID actorUserId, String action, String targetType, UUID targetId, String outcome,
                   String requestId, LocalDateTime occurredAt, String detail) {}

        @Insert("""
                INSERT INTO audit_logs (id,tenant_id,actor_user_id,actor_member_ref,action,target_type,target_id,
                                        outcome,request_id,detail,occurred_at)
                VALUES (#{id},#{tenant,jdbcType=BINARY},#{actor,jdbcType=BINARY},#{member,jdbcType=BINARY},#{action},#{targetType},
                        #{target},'SUCCESS',#{requestId},#{detail,jdbcType=VARCHAR},#{now})
                """)
        void insert(UUID id, UUID tenant, UUID actor, UUID member, String action, String targetType, UUID target,
                    String requestId, String detail, LocalDateTime now);

        @Select("""
                <script>
                SELECT id,actor_user_id,action,target_type,target_id,outcome,request_id,occurred_at,detail FROM audit_logs
                <where>
                    <choose>
                        <when test="tenant != null">tenant_id = #{tenant}</when>
                        <otherwise>tenant_id IS NULL</otherwise>
                    </choose>
                    <if test="action != null">AND action = #{action}</if>
                    <if test="targetId != null">AND target_id = #{targetId}</if>
                    <if test="before != null">
                        AND (occurred_at &lt; #{before} OR (occurred_at = #{before} AND id &lt; #{afterId}))
                    </if>
                </where>
                ORDER BY occurred_at DESC, id DESC LIMIT #{size}
                </script>
                """)
        List<Row> list(UUID tenant, String action, UUID targetId, LocalDateTime before, UUID afterId, int size);
    }
}
