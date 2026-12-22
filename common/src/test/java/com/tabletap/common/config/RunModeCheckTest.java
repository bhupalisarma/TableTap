package com.tabletap.common.config;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;
import org.springframework.boot.SpringApplication;
import org.springframework.mock.env.MockEnvironment;

class RunModeCheckTest {

    private final RunModeCheck check = new RunModeCheck();

    @Test
    void missingModeFailsWithInstructions() {
        assertThatThrownBy(() -> check.postProcessEnvironment(new MockEnvironment(), new SpringApplication()))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("SPRING_PROFILES_ACTIVE=combined,local");
    }

    @Test
    void unknownModeIsRejected() {
        MockEnvironment env = new MockEnvironment().withProperty("tabletap.mode", "monolith");
        assertThatThrownBy(() -> check.postProcessEnvironment(env, new SpringApplication()))
                .hasMessageContaining("monolith");
    }

    @Test
    void prodCannotBeCombinedWithDevelopmentProfiles() {
        for (String dev : new String[] {"local", "test"}) {
            MockEnvironment env = new MockEnvironment().withProperty("tabletap.mode", "combined");
            env.setActiveProfiles("combined", "prod", dev);
            assertThatThrownBy(() -> check.postProcessEnvironment(env, new SpringApplication()))
                    .hasMessageContaining("prod profile cannot be combined");
        }
    }

    @Test
    void knownModesPass() {
        for (String mode : new String[] {"combined", "microservices", "COMBINED"}) {
            MockEnvironment env = new MockEnvironment().withProperty("tabletap.mode", mode);
            assertThatCode(() -> check.postProcessEnvironment(env, new SpringApplication())).doesNotThrowAnyException();
        }
    }
}
