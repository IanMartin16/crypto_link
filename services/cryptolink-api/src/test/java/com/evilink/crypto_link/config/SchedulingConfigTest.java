package com.evilink.crypto_link.config;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.scheduling.annotation.ScheduledAnnotationBeanPostProcessor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SchedulingConfigTest {

    private final ApplicationContextRunner contextRunner =
            new ApplicationContextRunner()
                    .withUserConfiguration(SchedulingConfig.class)
                    .withBean(ScheduledProbe.class, ScheduledProbe::new);

    @Test
    void shouldEnableSchedulingByDefault() {

        contextRunner.run(context -> {
            var processor = context.getBean(
                    ScheduledAnnotationBeanPostProcessor.class
            );

            assertEquals(
                    1,
                    processor.getScheduledTasks().size()
            );
        });
    }

    @Test
    void shouldEnableSchedulingWhenExplicitlyConfigured() {

        contextRunner
                .withPropertyValues(
                        "cryptolink.scheduling.enabled=true"
                )
                .run(context -> {
                    var processor = context.getBean(
                            ScheduledAnnotationBeanPostProcessor.class
                    );

                    assertEquals(
                            1,
                            processor.getScheduledTasks().size()
                    );
                });
    }

    @Test
    void shouldDisableSchedulingForIsolatedTests() {

        contextRunner
                .withPropertyValues(
                        "cryptolink.scheduling.enabled=false"
                )
                .run(context ->
                        assertTrue(
                                context.getBeansOfType(
                                        ScheduledAnnotationBeanPostProcessor.class
                                ).isEmpty()
                        )
                );
    }

    static class ScheduledProbe {

        @Scheduled(
                initialDelay = 3_600_000,
                fixedDelay = 3_600_000
        )
        public void tick() {
            // Synthetic job: no external dependencies.
        }
    }
}