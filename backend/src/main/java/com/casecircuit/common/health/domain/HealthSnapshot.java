package com.casecircuit.common.health.domain;

import java.time.Instant;

public record HealthSnapshot(boolean available, Instant checkedAt) {}
