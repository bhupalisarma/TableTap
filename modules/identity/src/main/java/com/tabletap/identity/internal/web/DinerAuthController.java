package com.tabletap.identity.internal.web;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import com.tabletap.common.pii.Emails;
import com.tabletap.common.ratelimit.RateLimiter;
import com.tabletap.common.web.ClientIp;
import com.tabletap.identity.internal.config.IdentityRateLimits;
import com.tabletap.identity.internal.diner.DinerSignInService;
import com.tabletap.identity.internal.web.IdentityDtos.DinerSessionResponse;
import com.tabletap.identity.internal.web.IdentityDtos.OtpRequest;
import com.tabletap.identity.internal.web.IdentityDtos.OtpSentResponse;
import com.tabletap.identity.internal.web.IdentityDtos.OtpVerifyRequest;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;

/** Diner sign-in after scanning a table's QR code. Rate-limited per IP and per email. */
@RestController
@RequestMapping("/api/v1/diner/otp")
@Tag(name = "Diner sign-in")
class DinerAuthController {

    private final DinerSignInService signIn;
    private final RateLimiter rateLimiter;
    private final IdentityRateLimits limits;

    DinerAuthController(DinerSignInService signIn, RateLimiter rateLimiter, IdentityRateLimits limits) {
        this.signIn = signIn;
        this.rateLimiter = rateLimiter;
        this.limits = limits;
    }

    @Operation(summary = "Email a 6-digit sign-in code (valid 5 minutes)")
    @PostMapping
    @ResponseStatus(HttpStatus.ACCEPTED)
    OtpSentResponse request(@Valid @RequestBody OtpRequest request, HttpServletRequest http) {
        rateLimiter.enforce(limits.get(IdentityRateLimits.OTP_REQUEST_PER_IP), ClientIp.of(http));
        rateLimiter.enforce(limits.get(IdentityRateLimits.OTP_REQUEST_PER_EMAIL), Emails.normalize(request.email()));
        var sent = signIn.requestCode(request.tableToken(), request.email());
        return new OtpSentResponse(sent.expiresIn().toSeconds(), sent.resendAfter().toSeconds());
    }

    @Operation(summary = "Verify the code and get a diner token for this table")
    @PostMapping("/verify")
    DinerSessionResponse verify(@Valid @RequestBody OtpVerifyRequest request, HttpServletRequest http) {
        rateLimiter.enforce(limits.get(IdentityRateLimits.OTP_VERIFY_PER_IP), ClientIp.of(http));
        var signedIn = signIn.verify(request.tableToken(), request.email(), request.code());
        return new DinerSessionResponse(signedIn.accessToken().value(), "Bearer", signedIn.accessToken().expiresIn(),
                signedIn.table().restaurantId().value(), signedIn.table().tableId(), signedIn.table().label());
    }
}
