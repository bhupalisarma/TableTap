package com.tabletap.identity.internal.staff;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import java.nio.charset.StandardCharsets;

import jakarta.validation.Constraint;
import jakarta.validation.ConstraintValidator;
import jakarta.validation.ConstraintValidatorContext;
import jakarta.validation.Payload;

/**
 * Password rules: 10 to 64 characters and at most 72 bytes in UTF-8 (BCrypt ignores anything beyond
 * 72 bytes, so longer passwords would be silently truncated).
 */
@Documented
@Constraint(validatedBy = Password.Validator.class)
@Target({ElementType.FIELD, ElementType.PARAMETER, ElementType.RECORD_COMPONENT})
@Retention(RetentionPolicy.RUNTIME)
public @interface Password {

    int MIN_LENGTH = 10;
    int MAX_LENGTH = 64;
    int MAX_BYTES = 72;

    String message() default "must be 10 to 64 characters (at most 72 bytes)";

    Class<?>[] groups() default {};

    Class<? extends Payload>[] payload() default {};

    class Validator implements ConstraintValidator<Password, String> {
        @Override
        public boolean isValid(String value, ConstraintValidatorContext context) {
            if (value == null) {
                return false;
            }
            int length = value.codePointCount(0, value.length());
            return length >= MIN_LENGTH && length <= MAX_LENGTH
                    && value.getBytes(StandardCharsets.UTF_8).length <= MAX_BYTES
                    && !value.isBlank();
        }
    }
}
