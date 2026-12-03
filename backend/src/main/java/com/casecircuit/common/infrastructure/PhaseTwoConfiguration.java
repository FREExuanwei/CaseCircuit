package com.casecircuit.common.infrastructure;

import javax.sql.DataSource;

import org.apache.ibatis.annotations.Mapper;
import org.mybatis.spring.annotation.MapperScan;
import org.springframework.boot.jdbc.autoconfigure.DataSourceProperties;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.transaction.annotation.EnableTransactionManagement;

import com.zaxxer.hikari.HikariDataSource;

@Configuration(proxyBeanMethods = false)
@Profile(PhaseTwoConfiguration.PROFILE)
@EnableMethodSecurity
@EnableTransactionManagement
@MapperScan(basePackages = "com.casecircuit", annotationClass = Mapper.class)
public class PhaseTwoConfiguration {
    public static final String PROFILE = "mysql | phase2-test";

    @Configuration(proxyBeanMethods = false)
    @Profile("mysql")
    @EnableConfigurationProperties(DataSourceProperties.class)
    static class MySqlDataSource {
        @Bean
        @ConfigurationProperties("spring.datasource.hikari")
        DataSource dataSource(DataSourceProperties properties) {
            if (!properties.getUrl().matches("jdbc:mysql://[^/]+/(casecircuit_dev|casecircuit_test|casecircuit_app)(\\?.*)?")) {
                throw new IllegalArgumentException("Configure a dedicated CaseCircuit schema.");
            }
            return properties.initializeDataSourceBuilder().type(HikariDataSource.class).build();
        }
    }
}
