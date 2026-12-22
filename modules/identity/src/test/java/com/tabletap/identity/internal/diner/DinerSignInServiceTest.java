package com.tabletap.identity.internal.diner;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

import java.time.Clock;
import java.time.Duration;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.StaticListableBeanFactory;

import com.tabletap.catalog.api.TableDirectory;
import com.tabletap.common.error.ApiException;
import com.tabletap.common.persistence.outbox.ModuleOutbox;
import com.tabletap.identity.internal.config.IdentityProperties;
import com.tabletap.identity.internal.token.AccessTokenIssuer;

class DinerSignInServiceTest {

    @Test
    void answers503UntilTheCatalogProvidesTableLookup() {
        var noDirectory = new StaticListableBeanFactory().getBeanProvider(TableDirectory.class);
        var properties = new IdentityProperties(null, new IdentityProperties.Otp(Duration.ofMinutes(5), 5,
                Duration.ofSeconds(60), null), null, null, 12, false, null);
        var service = new DinerSignInService(noDirectory, mock(DinerOtpRepository.class), mock(DinerIdentities.class),
                new OtpCodes(new byte[32]), mock(AccessTokenIssuer.class), mock(ModuleOutbox.class), properties,
                Clock.systemUTC());

        assertThatThrownBy(() -> service.requestCode("tbl", "d@example.com"))
                .isInstanceOfSatisfying(ApiException.class, e -> {
                    assertThat(e.status().value()).isEqualTo(503);
                    assertThat(e.code()).isEqualTo("DINER_SIGNIN_UNAVAILABLE");
                });
    }
}
