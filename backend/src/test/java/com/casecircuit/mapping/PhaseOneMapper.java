package com.casecircuit.mapping;

import org.apache.ibatis.annotations.Param;

public interface PhaseOneMapper {
    int sum(@Param("first") int first, @Param("second") int second);
}
