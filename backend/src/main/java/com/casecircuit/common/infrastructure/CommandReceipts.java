package com.casecircuit.common.infrastructure;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.LocalDateTime;
import java.util.UUID;
import java.util.function.Supplier;

import com.casecircuit.common.web.ApiFailure;
import org.apache.ibatis.annotations.*;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

@Component
@Profile(PhaseTwoConfiguration.PROFILE)
public class CommandReceipts {
    private final ReceiptMapper mapper;
    private final JsonMapper json;
    private final Clock clock;

    CommandReceipts(ReceiptMapper mapper, JsonMapper json, Clock clock) {
        this.mapper = mapper;
        this.json = json;
        this.clock = clock;
    }

    /** Caller holds the actor account lock and encloses both operation and receipt in one transaction. */
    public <T> T apply(UUID actor, UUID tenant, String operation, String key, Object input, Class<T> type,
            Supplier<T> execute) {
        if (key == null || !key.matches("[A-Za-z0-9._~:-]{16,80}")) {
            throw ApiFailure.invalid("Provide an Idempotency-Key of 16 to 80 safe ASCII characters.");
        }
        String scope = tenant == null ? "account" : tenant.toString();
        byte[] keyDigest = digest(key);
        byte[] fingerprint = digest(json.writeValueAsString(input));
        var now = Input.utcNow(clock);
        var receipt = mapper.find(actor, scope, operation, keyDigest);
        if (receipt != null) {
            if (receipt.expiresAt().isAfter(now)) {
                if (!MessageDigest.isEqual(fingerprint, receipt.requestHash())) {
                    throw ApiFailure.conflict("IDEMPOTENCY_CONFLICT", "This key is already bound to a different request.");
                }
                return json.readValue(receipt.result(), type);
            }
            mapper.delete(actor, scope, operation, keyDigest);
        }
        var result = execute.get();
        mapper.insert(UUID.randomUUID(), actor, tenant, scope, operation, keyDigest, fingerprint,
                json.writeValueAsString(result), now, now.plusHours(24));
        return result;
    }

    public static byte[] digest(String value) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    @Mapper
    public interface ReceiptMapper {
        record Receipt(byte[] requestHash, String result, LocalDateTime expiresAt) {}

        @Select("SELECT request_hash,result,expires_at FROM idempotency_records "
                + "WHERE actor_user_id=#{actor} AND scope_key=#{scope} AND operation=#{operation} AND key_digest=#{digest}")
        Receipt find(UUID actor, String scope, String operation, byte[] digest);

        @Delete("DELETE FROM idempotency_records "
                + "WHERE actor_user_id=#{actor} AND scope_key=#{scope} AND operation=#{operation} AND key_digest=#{digest}")
        void delete(UUID actor, String scope, String operation, byte[] digest);

        @Insert("""
                INSERT INTO idempotency_records
                (id,actor_user_id,tenant_id,scope_key,operation,key_digest,request_hash,result,created_at,expires_at)
                VALUES (#{id},#{actor},#{tenant,jdbcType=BINARY},#{scope},#{operation},#{digest},#{fingerprint},#{result},#{now},#{expires})
                """)
        void insert(UUID id, UUID actor, UUID tenant, String scope, String operation, byte[] digest, byte[] fingerprint,
                String result, LocalDateTime now, LocalDateTime expires);
    }
}
