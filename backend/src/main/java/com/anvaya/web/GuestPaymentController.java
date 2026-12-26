package com.anvaya.web;

import com.anvaya.links.api.LinkAccess;
import com.anvaya.security.AuthRequestFilter;
import com.anvaya.obligations.api.ObligationReads;
import com.anvaya.security.RateLimits;
import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.time.Duration;
import java.util.Collections;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import static com.anvaya.links.api.LinkAccess.Reason.INVALID_PAYMENT_LINK;
import static com.anvaya.web.ParticipantController.*;

@RestController
class GuestPaymentController {
    private final LinkAccess links;
    private final ObligationReads obligations;
    private final RateLimits limits;
    private final String publicOrigin;
    private final int ipLimit;
    private final Duration ipWindow;
    private final int linkLimit;
    private final Duration linkWindow;

    GuestPaymentController(LinkAccess links, ObligationReads obligations, RateLimits limits,
            @Value("${anvaya.security.public-origin:}") String publicOrigin,
            @Value("${anvaya.security.guest-ip-limit:180}") int ipLimit,
            @Value("${anvaya.security.guest-ip-window:1m}") Duration ipWindow,
            @Value("${anvaya.security.guest-link-limit:60}") int linkLimit,
            @Value("${anvaya.security.guest-link-window:1m}") Duration linkWindow) {
        this.links = links;
        this.obligations = obligations;
        this.limits = limits;
        this.publicOrigin = publicOrigin;
        this.ipLimit = ipLimit;
        this.ipWindow = ipWindow;
        this.linkLimit = linkLimit;
        this.linkWindow = linkWindow;
    }

    @GetMapping("/api/v1/guest/payment-request")
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public ObligationReads.GuestRequest getGuestPaymentRequest(HttpServletRequest request) throws IOException {
        limits.consume("guest-ip:" + request.getRemoteAddr(), ipLimit, ipWindow);
        if ((request.getHeader("Origin") != null || request.getHeader("Sec-Fetch-Site") != null)
                && !AuthRequestFilter.sameOrigin(request, publicOrigin))
            throw new org.springframework.security.access.AccessDeniedException("FORBIDDEN");
        var headers = Collections.list(request.getHeaders("Authorization"));
        if (headers.size() != 1 || !headers.getFirst().matches("PaymentLink [A-Za-z0-9_-]{43}"))
            throw invalidLink();
        String token = headers.getFirst().substring("PaymentLink ".length());
        var scope = links.discover(token).orElseThrow(GuestPaymentController::invalidLink);
        if (!links.matches(scope, token)) throw invalidLink();
        limits.consume("guest-link:" + scope.linkId(), linkLimit, linkWindow);
        noQuery(request);
        emptyBody(request);
        return obligations.guest(scope.collectorId(), scope.obligationId()).orElseThrow(GuestPaymentController::invalidLink);
    }

    private static LinkAccess.Rejection invalidLink() { return new LinkAccess.Rejection(INVALID_PAYMENT_LINK); }
}
