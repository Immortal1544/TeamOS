package com.teamos.auth.config;

import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.bind.PropertySourcesPlaceholdersResolver;
import org.springframework.boot.context.properties.source.ConfigurationPropertySources;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.MutablePropertySources;
import org.springframework.core.io.ClassPathResource;

import java.io.IOException;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class EmailVerificationPropertiesTest {

    @Test
    void defaultsToDisabled() {
        assertFalse(new EmailVerificationProperties().isEnabled());
    }

    @Test
    void applicationConfigurationDefaultsToDisabled() throws IOException {
        assertFalse(bindFromApplicationYaml(Map.of()).isEnabled());
    }

    @Test
    void environmentVariableExplicitlyEnablesVerification() throws IOException {
        assertTrue(bindFromApplicationYaml(Map.of("EMAIL_VERIFICATION_ENABLED", "true")).isEnabled());
    }

    /** Resolves placeholders only against {@code variables}, never the machine's environment. */
    private static EmailVerificationProperties bindFromApplicationYaml(
            Map<String, Object> variables
    ) throws IOException {
        MutablePropertySources sources = new MutablePropertySources();
        sources.addLast(new MapPropertySource("variables", variables));
        new YamlPropertySourceLoader()
                .load("application", new ClassPathResource("application.yml"))
                .forEach(sources::addLast);

        return new Binder(
                ConfigurationPropertySources.from(sources),
                new PropertySourcesPlaceholdersResolver(sources)
        ).bindOrCreate("teamos.email-verification", EmailVerificationProperties.class);
    }
}
