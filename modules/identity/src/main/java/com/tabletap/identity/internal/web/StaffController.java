package com.tabletap.identity.internal.web;

import java.time.Clock;
import java.util.UUID;

import jakarta.validation.Valid;

import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.web.PageableDefault;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import com.tabletap.common.security.CurrentUser;
import com.tabletap.common.web.PageResponse;
import com.tabletap.identity.internal.invitation.InvitationService;
import com.tabletap.identity.internal.staff.StaffService;
import com.tabletap.identity.internal.web.IdentityDtos.InvitationView;
import com.tabletap.identity.internal.web.IdentityDtos.InviteRequest;
import com.tabletap.identity.internal.web.IdentityDtos.StaffView;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;

/** Staff management. The restaurant always comes from the caller's token. */
@RestController
@RequestMapping("/api/v1/staff")
@Tag(name = "Staff")
class StaffController {

    private final StaffService staff;
    private final InvitationService invitations;
    private final CurrentUser currentUser;
    private final Clock clock;

    StaffController(StaffService staff, InvitationService invitations, CurrentUser currentUser, Clock clock) {
        this.staff = staff;
        this.invitations = invitations;
        this.currentUser = currentUser;
        this.clock = clock;
    }

    @Operation(summary = "The signed-in staff member")
    @GetMapping("/me")
    @PreAuthorize("hasAnyRole('OWNER', 'KITCHEN', 'WAITER')")
    StaffView me() {
        return StaffView.of(staff.me(currentUser.require()));
    }

    @Operation(summary = "List the restaurant's staff, active and deactivated (see each member's active flag)")
    @GetMapping
    @PreAuthorize("hasRole('OWNER')")
    PageResponse<StaffView> list(@PageableDefault(size = 20, sort = "createdAt", direction = Sort.Direction.ASC)
            Pageable pageable) {
        return PageResponse.of(staff.list(currentUser.requireRestaurantId(), pageable), StaffView::of);
    }

    @Operation(summary = "Deactivate a kitchen or waiter account (signs them out)")
    @PostMapping("/{staffId}/deactivate")
    @PreAuthorize("hasRole('OWNER')")
    StaffView deactivate(@PathVariable UUID staffId) {
        return StaffView.of(staff.deactivate(currentUser.require(), staffId));
    }

    @Operation(summary = "Reactivate a deactivated kitchen or waiter account (they sign in again with their "
            + "existing password; 409 STAFF_ALREADY_ACTIVE if it is active)")
    @PostMapping("/{staffId}/reactivate")
    @PreAuthorize("hasRole('OWNER')")
    StaffView reactivate(@PathVariable UUID staffId) {
        return StaffView.of(staff.reactivate(currentUser.require(), staffId));
    }

    @Operation(summary = "Invite someone as KITCHEN or WAITER (emails them a link)")
    @PostMapping("/invitations")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasRole('OWNER')")
    InvitationView invite(@Valid @RequestBody InviteRequest request) {
        return InvitationView.of(invitations.invite(currentUser.require(), request.email(), request.role()),
                clock.instant());
    }

    @Operation(summary = "List invitations")
    @GetMapping("/invitations")
    @PreAuthorize("hasRole('OWNER')")
    PageResponse<InvitationView> invitations(@PageableDefault(size = 20, sort = "createdAt",
            direction = Sort.Direction.DESC) Pageable pageable) {
        var now = clock.instant();
        return PageResponse.of(invitations.list(currentUser.require(), pageable), i -> InvitationView.of(i, now));
    }

    @Operation(summary = "Revoke a pending invitation")
    @DeleteMapping("/invitations/{invitationId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @PreAuthorize("hasRole('OWNER')")
    void revokeInvitation(@PathVariable UUID invitationId) {
        invitations.revoke(currentUser.require(), invitationId);
    }
}
