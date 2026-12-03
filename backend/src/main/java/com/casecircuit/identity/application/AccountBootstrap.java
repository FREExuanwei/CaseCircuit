package com.casecircuit.identity.application;

import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Profile;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

@Component
@Profile("mysql & bootstrap")
class AccountBootstrap implements ApplicationRunner {
    private final IdentityService identities;
    private final Environment environment;

    AccountBootstrap(IdentityService identities, Environment environment) {
        this.identities = identities;
        this.environment = environment;
    }

    @Override
    public void run(ApplicationArguments args) {
        identities.bootstrap(environment.getRequiredProperty("CASECIRCUIT_BOOTSTRAP_EMAIL"),
                environment.getRequiredProperty("CASECIRCUIT_BOOTSTRAP_PASSWORD"),
                environment.getRequiredProperty("CASECIRCUIT_BOOTSTRAP_NAME"),
                environment.getProperty("CASECIRCUIT_BOOTSTRAP_PLATFORM_ADMIN", Boolean.class, false));
    }
}
