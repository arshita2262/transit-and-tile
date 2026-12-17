package com.transitandtile.config;

import javax.sql.DataSource;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;

@Configuration
@Profile("local")
class LocalFixtures {
    @Bean
    ApplicationRunner seedDemonstrationCatalog(DataSource dataSource) {
        return args -> new ResourceDatabasePopulator(new ClassPathResource("data.sql"), new ClassPathResource("data-phase2.sql")).execute(dataSource);
    }
}
