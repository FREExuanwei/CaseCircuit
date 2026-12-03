package com.casecircuit.identity.persistence;

import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

import org.apache.ibatis.annotations.Mapper;

@Mapper
public interface UserMapper {
    record Account(UUID id, String email, String displayName, String status, boolean platformAdmin, long sessionVersion) {}
    record Credentials(UUID id, String passwordHash) {}

    Account account(UUID id);
    Account lockAccount(UUID id);
    Credentials credentials(String email);
    String passwordHash(UUID id);
    List<Account> list(String status, UUID after, int size);
    int insert(UUID id, String email, String displayName, String passwordHash, boolean platformAdmin, LocalDateTime now);
    int updateProfile(UUID id, String displayName, LocalDateTime now);
    int updatePassword(UUID id, String passwordHash, LocalDateTime now);
    int upgradeHash(UUID id, long sessionVersion, String oldHash, String newHash, LocalDateTime now);
    int updateStatus(UUID id, String status, LocalDateTime now);
    int countActiveAdmins();
    int lockGovernance();
}
