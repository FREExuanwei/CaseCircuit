package com.casecircuit.common.infrastructure;

import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Info;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;

@Configuration(proxyBeanMethods = false)
@Profile("dev")
public class DocumentationConfiguration {

    @Bean
    OpenAPI caseCircuitApi() {
        return new OpenAPI().info(new Info()
                .title("CaseCircuit API")
                .description("Multi-Tenant Enterprise Service Request & Workflow Platform")
                .version("v1"));
    }
}
