package com.tabletap.it.support;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

import org.springframework.context.annotation.Import;

import com.tabletap.testsupport.IntegrationTest;

/** The whole combined app over HTTP, against embedded PostgreSQL, with {@link TestDoubles}. */
@Documented
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.TYPE)
@IntegrationTest
@Import(TestDoubles.class)
public @interface AppIntegrationTest {
}
